package com.ti.songdu;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.AudioRecordingConfiguration;
import android.media.MediaMetadata;
import android.content.res.AssetFileDescriptor;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import android.widget.Toast;
import java.time.LocalDate;
import java.util.List;

/**
 * 前台播放服务（关屏续播的实现核心）：
 *  - foregroundServiceType = mediaPlayback，startForeground 常驻通知（带播放/暂停、停止按钮）
 *  - MediaPlayer.setWakeMode(PARTIAL_WAKE_LOCK)：息屏后 CPU 保持唤醒，播放与计数不中断
 *  - 不用 setLooping(true)：在 onCompletion 里先给当天计数 +1，再重播同一首
 *
 * v1.1 修复「第二遍无声」bug 的病因判断与对策：
 *  v1.0 在 onCompletion（PlaybackCompleted 状态）里直接 seekTo(0)+start()。seekTo 是异步的，
 *  在该状态下 start 时机与 seek 完成竞速，在 Pixel 的解码器上表现为进度归零但无声播放；
 *  且 completion 后 PlaybackParams（倍速）与音频焦点都可能已失效，位置落盘定时器也可能
 *  把末尾位置写回。对策：重播改走全量重建路径——reset → 重新设置唤醒模式/音频属性 →
 *  setDataSource → prepareAsync → 在 onPrepared 里重新取音频焦点、重新应用倍速、start；
 *  重播前先把已保存位置清零并置 restarting 标志，期间 ticker 不写位置，杜绝旧位置把播放拉走。
 *
 * v1.4.3 跟读模式（老师读一句、学生跟一句）：
 *  状态机在本服务内（followEnabled 开关 / followPhase 阶段 / followIndex 当前句），
 *  由主线程 Handler 每 50ms 驱动（followTick），不开新线程。开启且当前曲目有内容
 *  时间轴（ContentRepo 匹配、已按时长比缩放，noAudio 句不进轴）时生效：
 *  播当前句到句末 → 自动暂停 gap 毫秒（gap＝本句本段实际播过的媒体时长 / 当前倍速 ×1.5，
 *  即用户刚才听到的真实时长的 1.5 倍——跟读者不熟练、复诵比录音慢，要留更长时间，下限 300ms）→ 自动 seek 下一句开播，如此逐句。
 *  最后一句播完走 finishFollowPass（计数 +1，逻辑与 onCompletion 的旧路径同口径；
 *  循环开则全量重建从头再跟读，关则停在结尾、阶段回 IDLE、开关保持开）。
 *  逐句段的结束由状态机判定；MediaPlayer 自然播完只可能发生在最后一句，
 *  onCompletion 里先认 followFinishGuard / 跟读介入中，防与 watcher 抢处理而重复计数。
 *  用户干预：gap 中暂停＝取消倒计时（followGapPaused），gap 中播放＝跳过等待进下一句；
 *  seek / ±15 秒 / 点句播放统一在 seekToPosition 后按落点重新同步当前句；
 *  切歌复位状态机，新曲无原文则跟读自动关。开关持久化（follow_prefs），
 *  冷启动只恢复开关态，不自动开播——播起来后状态机按当前位置自动接上。
 *
 * v1.8.1 跟读停止点（foStop）：旧行为在段自身 endMs 停、gap 后 seek 到下一段 startMs，
 *  两点之间的音频（大学同节句间平均约 0.5 秒）被整段跳过、切点误差吃掉的字永远听不到。
 *  改为：本段末句与下一段首句同小节 → 实际停止点＝下一段 startMs（完全重合）；
 *  跨小节、最后一段 → 仍停在本段 endMs，小节间停顿保持原样。内容包数据不改，
 *  普通连续播放不走此逻辑。gap 仍按 foStop 口径的实际播过时长推算。
 *  v1.8.4：每段停止点（最后一段除外）再提前 150ms 触发，补偿 50ms 轮询＋位置
 *  上报延迟的过冲（原先段末会吃掉下一段开头一两个字、恢复时又重念一遍）。
 *  v1.8.6：固定 150ms 改为按倍速公式运行时计算——用户真机实测平均过冲 1 倍速
 *  约 25ms、2 倍速约 50ms、3 倍速约 85ms，即过冲在真实时间里恒定约 25ms（50ms
 *  轮询的半个间隔）、换算到音频时间轴才随倍速放大，固定值在低倍速属过度补偿。
 *  提前量＝25ms×当前倍速＋25ms 固定余量，不再烘焙进 foStop（只存未提前原值），
 *  判定与 gap 一律经 effStop() 现算，倍速中途改动下一段自然生效；最后一段不提前。
 *  调试过冲读数改为相对原值采样（可为负＝净提前停了，预期落在约 −25ms 附近）。
 */
public class PlayerService extends Service {
    public static final String ACTION_PLAY_TRACK = "com.ti.songdu.PLAY_TRACK";
    public static final String ACTION_TOGGLE = "com.ti.songdu.TOGGLE";
    public static final String ACTION_PAUSE = "com.ti.songdu.PAUSE";
    public static final String ACTION_RESUME = "com.ti.songdu.RESUME";
    public static final String ACTION_STOP = "com.ti.songdu.STOP";
    public static final String ACTION_PREV = "com.ti.songdu.PREV";
    public static final String ACTION_NEXT = "com.ti.songdu.NEXT";
    public static final String ACTION_PLAY_TRACK_AT = "com.ti.songdu.PLAY_TRACK_AT";
    /** v1.21.0 章级播放：从某章章首播到章尾（去向由 CompletionPolicy.chapterBoundary 定） */
    public static final String ACTION_PLAY_CHAPTER = "com.ti.songdu.PLAY_CHAPTER";
    public static final String EXTRA_CH_BOOK = "ch_book";
    public static final String EXTRA_CH_INDEX = "ch_index";
    public static final String EXTRA_CH_START = "ch_start";
    public static final String EXTRA_CH_END = "ch_end";
    /** 播放列表：从 EXTRA_LIST_INDEX 那一篇起按列表顺序往下播（再点正在播的那篇＝暂停/继续） */
    public static final String ACTION_PLAY_PLAYLIST = "com.ti.songdu.PLAY_PLAYLIST";
    public static final String EXTRA_LIST_ID = "list_id";
    public static final String EXTRA_LIST_INDEX = "list_chapter";
    public static final String ACTION_SEEK_TO = "com.ti.songdu.SEEK_TO";
    public static final String ACTION_SEEK_REL = "com.ti.songdu.SEEK_REL";
    /** v1.10.0：仅要求服务把悬浮播放控件拉起来（MainActivity 打开/授权回来时发），不带播放语义 */
    public static final String ACTION_REFRESH_OVERLAY = "com.ti.songdu.REFRESH_OVERLAY";
    public static final String ACTION_HIDE_OVERLAY = "com.ti.songdu.HIDE_OVERLAY";
    /** 导入阅读器第 4 步：朗读源起读一份导入文档（EXTRA_DOC_ID＋EXTRA_DOC_FLAT 局部句号） */
    public static final String ACTION_PLAY_DOC = "com.ti.songdu.PLAY_DOC";
    public static final String EXTRA_DOC_ID = "doc_id";
    public static final String EXTRA_DOC_FLAT = "doc_flat";
    public static final String EXTRA_TRACK_ID = "track_id";
    public static final String EXTRA_SEEK_POS = "seek_pos";
    public static final String EXTRA_SEEK_DELTA = "seek_delta";

    private static final String CHANNEL_ID = "songdu_player";
    private static final int NOTIF_ID = 1001;

    public interface Listener {
        void onStateChanged();
        void onProgress(String trackId, long posMs, long durMs);
        void onCountChanged();
    }

    public static PlayerService instance;
    public static Listener listener;

    private Store store;
    /** v1.10.0 悬浮播放控件：挂在本服务上（不再起第二个前台服务、不多一个通知）；
     *  其全部窗口操作在 OverlayController 内 try/catch 隔离，异常不影响播放 */
    private OverlayController overlay;
    private MediaPlayer mp;
    private MediaSession session;
    private boolean prepared = false;
    private boolean preparing = false;
    /** 正在走「播完一遍→全量重建重播」流程，期间 ticker 不得把旧位置写回 */
    private boolean restarting = false;
    public Track current;
    public boolean playing = false;
    /** 单曲循环开关的唯一真源（字段＋reader_prefs/loop 持久化）：主界面播放条、
     *  阅读页、总设置页三处显示与修改都必须经本字段/setLoopEnabled，不许另写死
     *  文案——v1.20.6 以前主界面的「单曲循环 开」是写死文字、与真开关脱节，
     *  是「显示开着却播完就停」的根源之一（v1.20.7 修）。
     *  v1.4 阅读页的单曲循环开关：默认 true，与 v1.0–v1.3 的行为完全一致（播完计遍后自动重播）。
     *  v1.14.1：进总设置页（「播放」组）；持久化沿用阅读页既有的
     *  reader_prefs/loop（v1.4 起就在用的键，不另起一份免得两处打架），
     *  读写统一走 setLoopEnabled，onCreate 恢复。关掉时播完计数后自动接
     *  列表顺序的下一本，最后一本读完才停（见 advanceToNextTrack） */
    public boolean loopEnabled = true;
    /** v1.14.1：单曲循环开关的持久化口径（与 ReaderActivity 的 prefs/loop 同一份） */
    private static final String LOOP_PREFS = "reader_prefs";
    private static final String KEY_LOOP_SINGLE = "loop";

    // ---------- v1.21.0 章级计数与循环范围 ----------
    /** 循环范围：false=整书（默认） / true=单章；持久化 reader_prefs/loopScope(book|chapter) */
    public boolean loopScopeChapter = false;
    private static final String KEY_LOOP_SCOPE = "loopScope";
    /** 识读会话期间置真：章监测暂停（识读是用户领读、不是自然整段播放，不触发章计数）。
     *  由 ReaderActivity 在识读开始/停止时设置；跟读则直接看 followEnabled */
    public boolean chapterSuspended = false;
    /** 一遍完成的唯一判定。界面、前后台、循环都不另写账。 */
    private final PassMonitor passMonitor = new PassMonitor();
    /** v1.40.0：播放位置周期落盘的节流判定（落盘本身仍走 saveCurrentPosition） */
    private final PositionCheckpoint positionCheckpoint = new PositionCheckpoint();
    /** v1.40.0：下一次装载是否停在待播（冷启动恢复装载用；playTrack 消费后清零） */
    private boolean holdNextPrepare = false;
    /** 位置口径修正（2026-12-05）：下一次装载是否为冷启恢复装载——唯一允许
     *  回到存量位置的装载；仅 restoreLoad 置位，带曲目 id 守卫防串曲，
     *  onPrepared 消费后清零。起播位置裁决见 LoadStartPolicy */
    private boolean resumeSavedOnLoad = false;
    private String resumeSavedTrackId = null;
    private PassCounter passCounter;
    private static final int ATTACH_NEW = 0;
    private static final int ATTACH_REPLAY = 1;
    private static final int ATTACH_KEEP = 2;
    /** 下一次装载完成后怎么接上监测：新开一条、播完后的重播、切声后续播 */
    private int attachMode = ATTACH_NEW;
    /**
     * 这一遍已经在章采样里记过并做过回绕/停下。紧接着的播完回调只是同一遍的回声，
     * 不能再记一次，也不能再去决定播哪一首。怎么认回声见 BoundaryEcho。
     */
    private final BoundaryEcho boundaryEcho = new BoundaryEcho();
    /** 当前装载的音频已经自然播完、播放器停在末尾。此后再要出声必须重新装载：
     *  播完状态下 seek＋start 有竞速（见文件头 v1.0 的教训），读到的位置也只是末尾。 */
    private boolean mpEnded;
    /** 最近一次确知「在放」的位置：播放器出错后读不到位置，靠它接着放 */
    private long lastGoodPos;
    private int passSavedRev = -1;
    private String chapterBookId = null;
    /** 当前曲目内容包章界（音频轴、已按 scale 缩放）与全局章序号偏移（论语单篇曲目 = 篇序） */
    private long[] chStarts = new long[0];
    private long[] chEnds = new long[0];
    /** v1.40.0：每章最后一句（有声句）的起点（同轴同缩放），供 PassMonitor 末句门 */
    private long[] chLastStarts = new long[0];
    private int chGlobalOffset = 0;
    private String chTrackId = null;
    // ---------- v1.46.1 章监测可观测性（Bug 乙） ----------
    // 旧版这条链坏掉时是哑的：匹配不到包、建表异常、章无时间轴，界面上全无
    // 提示，用户只看到「播完不记」。现把每次建表的结果存成状态（原因码＋
    // 匹配到的书与章数），播放条/播放页明示一行，细节进 PassDiagLog。
    private String monBookTitle = "";
    private int monChapterCount = 0;
    private String monReason = "NO_TRACK";
    private String monDetail = "";
    private boolean monHasUntimed = false;

    /** 章监测是否在工作（表已建、未被识读暂停）。 */
    public boolean monitorActive() {
        return chEnds.length > 0 && chapterBookId != null && !chapterSuspended;
    }

    /** 播放条/播放页上的一行监测状态（大白话口径集中在此一处，两页共用）。
     *  v1.46.1：今日若有自动事件被去重丢弃（>0），一并明示——正常应为 0，
     *  出现非 0 就是键碰撞那类问题的现场（Bug 乙主因的可观测面）。 */
    public String monitorStatusLine() {
        String line = monitorBaseLine();
        try {
            if (passCounter != null) {
                int drops = passCounter.dedupDropsToday();
                if (drops > 0) line += " · 今日去重丢弃 " + drops + " 次";
            }
        } catch (Exception ignored) {}
        return line;
    }

    private String monitorBaseLine() {
        if (chapterSuspended) return "自动记遍：识读中，已暂停";
        if (chEnds.length == 0 || chapterBookId == null) {
            switch (monReason) {
                case "NO_BOOK": return "自动记遍：未匹配内容包，不会自动记遍";
                case "ALL_UNTIMED": return "自动记遍：本书无时间轴，不会自动记遍";
                case "EXCEPTION": return "自动记遍：监测启动失败，不会自动记遍";
                case "EMPTY_BOOK": return "自动记遍：内容包无章节，不会自动记遍";
                case "NO_BOOK_ID": return "自动记遍：定位不到书目，不会自动记遍";
                default: return "自动记遍：未开启";
            }
        }
        String line = "自动记遍：已匹配《" + monBookDisplay() + "》· 共 "
                + monChapterCount + " 章 · 监测中";
        if ("TABLE_BEYOND_DURATION".equals(monReason)) line += "（时间轴偏长，靠播完兜底）";
        if (monHasUntimed) line += "（个别章无时间轴）";
        return line;
    }

    private String monBookDisplay() {
        if ("lunyu".equals(chapterBookId)) return "论语";
        if ("daxue".equals(chapterBookId)) return "大学";
        if ("zhongyong".equals(chapterBookId)) return "中庸";
        return monBookTitle == null || monBookTitle.length() == 0 ? "本书" : monBookTitle;
    }

    /**
     * 手动「听完记一遍」的落点书目：监测没在工作、但章能定位时才给得出，
     * 否则返回 null（界面不显示兜底钮）。落账仍走 PassCounter 唯一入口。
     */
    public String manualFinishBookId() {
        if (current == null || chapterSuspended || monitorActive()) return null;
        if (chapterPlayback && cpChapterGlobal >= 0 && cpBookId != null) return cpBookId;
        if (ContentRepo.lunyuChapterIndex(current) >= 0) return "lunyu";
        if (chapterBookId != null && chStarts.length == 1) return chapterBookId;
        return null;
    }

    /** 与 manualFinishBookId 配对的全局章序号；给不出时返回 -1。 */
    public int manualFinishChapter() {
        if (current == null || chapterSuspended || monitorActive()) return -1;
        if (chapterPlayback && cpChapterGlobal >= 0 && cpBookId != null) return cpChapterGlobal;
        int li = ContentRepo.lunyuChapterIndex(current);
        if (li >= 0) return li;
        if (chapterBookId != null && chStarts.length == 1) return chGlobalOffset;
        return -1;
    }

    private void logMonitorLoad() {
        PassDiagLog.log(this, "LOAD track=" + (current == null ? "-" : current.id)
                + " reason=" + monReason + " chapters=" + monChapterCount
                + (monDetail == null || monDetail.length() == 0 ? "" : " " + monDetail));
    }
    /** 章级播放态：正在播的章（全局序号）与章界（音频轴）；chapterPlayback=true 时生效 */
    public boolean chapterPlayback = false;
    private String cpBookId = null;
    private int cpChapterGlobal = -1;
    private int cpChapterLocal = -1;
    private long cpStartMs = 0;
    private long cpEndMs = 0;
    /** playChapter 经 playTrackAt/playTrack 装载路径时保住章级播放态的一次性标记 */
    private boolean cpSetupArmed = false;
    private boolean chapterLoopPosted = false;
    private final Runnable chapterTick = new Runnable() {
        @Override
        public void run() {
            chapterStep();
            if (chapterLoopPosted) handler.postDelayed(this, 250);
        }
    };

    private void startChapterLoop() {
        if (chapterLoopPosted) return;
        chapterLoopPosted = true;
        handler.post(chapterTick);
    }

    private void stopChapterLoop() {
        chapterLoopPosted = false;
        handler.removeCallbacks(chapterTick);
    }

    public void setLoopScope(boolean chapter) {
        loopScopeChapter = chapter;
        getSharedPreferences(LOOP_PREFS, MODE_PRIVATE)
                .edit().putString(KEY_LOOP_SCOPE, chapter ? "chapter" : "book").apply();
    }

    public boolean isLoopScopeChapter() {
        if (instance == this) return loopScopeChapter;
        return loopScopeChapter;
    }

    /** 为当前曲目重建章界表（装载完成/切歌后调用）；无内容包则清空、监测自动不生效。
     *  v1.46.1：建表走 ChapterTable（纯逻辑、harness 可测）；每次建表结果都记入
     *  监测状态与诊断流水——旧版在这里把异常静默吞掉、表建不起来也无声无息，
     *  是 Bug 乙「播完不记还看不出为什么」的结构性原因之一。 */
    private void setupChapterMonitor() {
        chStarts = new long[0]; chEnds = new long[0]; chLastStarts = new long[0];
        chapterBookId = null; chTrackId = null; chGlobalOffset = 0;
        monBookTitle = ""; monChapterCount = 0; monDetail = ""; monHasUntimed = false;
        monReason = "NO_TRACK";
        if (current == null) {
            attachPassMonitor();
            logMonitorLoad();
            return;
        }
        try {
            ContentRepo.Book b = ContentRepo.bookForVoice(this, current, activeVoice);
            if (b == null) b = ContentRepo.bookForTrack(this, current);
            if (b == null) {
                monReason = "NO_BOOK";
                chTrackId = current.id;
                attachPassMonitor();
                logMonitorLoad();
                return;
            }
            if (b.chapters.isEmpty()) {
                monReason = "EMPTY_BOOK";
                chTrackId = current.id;
                attachPassMonitor();
                logMonitorLoad();
                return;
            }
            String bid = PlanBooks.bookIdOfTrackFull(current);
            if (bid == null) bid = b.bookId;
            if (bid == null) {
                monReason = "NO_BOOK_ID";
                chTrackId = current.id;
                attachPassMonitor();
                logMonitorLoad();
                return;
            }
            double scale = ContentRepo.scaleFor(current, b);
            java.util.List<ChapterTable.ChapterIn> ins = new java.util.ArrayList<>();
            for (ContentRepo.Chapter ch : b.chapters) {
                int m = ch.sentences.size();
                long[] ss = new long[m];
                long[] ee = new long[m];
                boolean[] nn = new boolean[m];
                for (int i = 0; i < m; i++) {
                    ContentRepo.Sentence s = ch.sentences.get(i);
                    ss[i] = s.startMs;
                    ee[i] = s.endMs;
                    nn[i] = s.noAudio;
                }
                ins.add(new ChapterTable.ChapterIn(ss, ee, nn));
            }
            ChapterTable table = ChapterTable.build(ins, scale);
            monBookTitle = b.title == null ? "" : b.title;
            if (table.empty) {
                monReason = "ALL_UNTIMED";
                chTrackId = current.id;
                attachPassMonitor();
                logMonitorLoad();
                return;
            }
            chStarts = table.starts;
            chEnds = table.ends;
            chLastStarts = table.lastStarts;
            chapterBookId = bid;
            chTrackId = current.id;
            int lunyuIdx = ContentRepo.lunyuChapterIndex(current);
            chGlobalOffset = (b.chapters.size() == 1 && lunyuIdx > 0) ? lunyuIdx : 0;
            monChapterCount = table.starts.length;
            monHasUntimed = table.untimedChapters.length > 0;
            if (monHasUntimed) monDetail = "untimed=" + java.util.Arrays.toString(table.untimedChapters);
            if (table.lsFallbackChapters.length > 0) {
                monDetail += (monDetail.length() > 0 ? " " : "")
                        + "lsFallback=" + java.util.Arrays.toString(table.lsFallbackChapters);
            }
            monReason = "OK";
            // 时间轴对真实时长的校验：末章 end 明显超出曲目时长时，采样永远
            // 越不过去（整轨播完的 onTrackEnded 仍兜底记账），只标警告不关监测。
            if (current.durationMs > 0 && chEnds.length > 0
                    && chEnds[chEnds.length - 1] > current.durationMs + 2000) {
                monReason = "TABLE_BEYOND_DURATION";
                monDetail += (monDetail.length() > 0 ? " " : "")
                        + "lastEnd=" + chEnds[chEnds.length - 1] + " dur=" + current.durationMs;
            }
            if (chapterPlayback && cpBookId != null && cpBookId.equals(bid)) {
                // 章级播放装载完成：本地章下标按全局序号换算
                cpChapterLocal = cpChapterGlobal - chGlobalOffset;
            }
        } catch (Exception e) {
            chStarts = new long[0]; chEnds = new long[0]; chLastStarts = new long[0];
            chapterBookId = null;
            monReason = "EXCEPTION";
            monDetail = e.getClass().getSimpleName() + ": " + e.getMessage();
            if (current != null) chTrackId = current.id;
        }
        attachPassMonitor();
        logMonitorLoad();
    }

    /** 章界表装好之后，把「这一遍听到哪」接到唯一判定上。 */
    private void attachPassMonitor() {
        if (passCounter == null) return;
        int mode = attachMode;
        attachMode = ATTACH_NEW;
        String tid = current == null ? "" : current.id;
        String bid = chapterBookId == null ? "" : chapterBookId;
        // 用已经写进曲目的目标位置，不用播放器此刻的读数：seekTo 是异步的，
        // 刚准备好时读出来常常还是 0，会把续播误当成从头听。
        long pos = current == null ? 0 : current.positionMs;
        if (mode == ATTACH_REPLAY && passMonitor.sameTrack(tid)) {
            passMonitor.rewindTo(0, pos);
        } else if (mode == ATTACH_KEEP && passMonitor.sameTrack(tid)) {
            passMonitor.retarget(pos);
        } else if (passMonitor.sameTrack(tid) && passMonitor.isLive()) {
            passMonitor.onSeek(pos);
        } else {
            passMonitor.loadTrack(tid, bid, chGlobalOffset, chStarts, chEnds, chLastStarts);
            if (chEnds.length > 0) passMonitor.onSeek(pos);
        }
        String sealTrack = passCounter.peekSealedTrack();
        int sealChapter = passCounter.peekSealedChapter();
        if (sealTrack.length() > 0 && sealTrack.equals(tid)) {
            // 只有续播还停在章尾区才封住这一遍。从头再听是新的一遍，照常记。
            if (passMonitor.positionInOpenTail(pos, sealChapter)) {
                passMonitor.sealChapter(sealChapter);
            }
            passCounter.clearSeal();
        }
        persistPass();
    }

    private void persistPass() {
        if (passCounter == null) return;
        passMonitor.stampDate(LocalDate.now().toString());
        if (passMonitor.revision() == passSavedRev) return;
        passSavedRev = passMonitor.revision();
        passCounter.saveSnapshot(passMonitor.snapshot());
    }

    private void commitPass(java.util.List<PassMonitor.Event> ev) {
        if (passCounter == null || ev == null || ev.isEmpty()) {
            persistPass();
            return;
        }
        // v1.46.1：事件产生留痕（诊断流水）——以前账没动时无从知道判定层
        // 到底有没有报过事件，修 Bug 乙只能靠猜。
        for (PassMonitor.Event e : ev) {
            PassDiagLog.log(this, e.chapter
                    ? "EVENT chapter book=" + e.bookId + " idx=" + e.chapterIndex + " key=" + e.dedupKey
                    : "EVENT track id=" + e.trackId + " key=" + e.dedupKey);
        }
        int n = passCounter.commitAll(ev);
        PassDiagLog.log(this, "COMMIT n=" + n + " of " + ev.size());
        persistPass();
        if (n > 0) {
            if (listener != null) listener.onCountChanged();
            updateNotification();
        }
    }

    // ===== v1.37.0 章界推进门（阅读页自动跟随翻章）=====
    // 阅读页在前台且正显示当前曲时置 chapterGateArmed。跨章/跨篇去向在真正
    // 执行前先经本门：暂停在章尾、存 pendingAdvance，阅读页弹框让用户选
    // （重读本章/暂停于此），约 1.5 秒无操作由阅读页调 confirm 续行。
    // 记账一律在进门之前已完成（各调用点原有口径），本门只押后去向、不碰账。
    // 单章循环回绕、章级播放停章、跨书接播不经本门（不是「下一章」语义）。
    public static final int ADV_NONE = 0;
    /** 同一曲内跨章（大学/中庸）：确认＝seek 到下一章首续播 */
    public static final int ADV_WITHIN_NEXT_CHAPTER = 1;
    /** 跨曲接下一篇（论语）：确认＝playTrack 目标曲 */
    public static final int ADV_NEXT_TRACK = 2;
    /** 整书循环书末回绕首篇：确认＝playTrack 首曲 */
    public static final int ADV_FIRST_TRACK = 3;
    public boolean chapterGateArmed = false;
    public int pendingAdvanceKind = ADV_NONE;
    public String pendingAdvanceFromTrackId = null;
    public String pendingAdvanceTargetTrackId = null;
    public int pendingAdvanceChapterLocal = -1;
    private Track pendingAdvanceTarget = null;

    /** 去向进门：存 pending 并暂停在章尾/曲尾。门未武装或已有 pending 时返回 false（调用方照旧直行）。 */
    private boolean gateAdvance(int kind, Track target, int chapterLocal) {
        if (!chapterGateArmed || pendingAdvanceKind != ADV_NONE || current == null) return false;
        pendingAdvanceKind = kind;
        pendingAdvanceFromTrackId = current.id;
        pendingAdvanceTarget = target;
        pendingAdvanceTargetTrackId = target != null ? target.id : null;
        pendingAdvanceChapterLocal = chapterLocal;
        pauseMain();
        playing = false;
        saveCurrentPosition();
        updateNotification();
        notifyState();
        return true;
    }

    private void clearPendingAdvance() {
        pendingAdvanceKind = ADV_NONE;
        pendingAdvanceFromTrackId = null;
        pendingAdvanceTargetTrackId = null;
        pendingAdvanceTarget = null;
        pendingAdvanceChapterLocal = -1;
    }

    /** 弹框超时/确认：执行存下的去向 */
    public void confirmChapterAdvance() {
        int kind = pendingAdvanceKind;
        Track target = pendingAdvanceTarget;
        int local = pendingAdvanceChapterLocal;
        clearPendingAdvance();
        if (kind == ADV_WITHIN_NEXT_CHAPTER) {
            if (mp != null && prepared && local >= 0 && local + 1 < chStarts.length) {
                long start = chStarts[local + 1];
                try { mp.seekTo((int) start, MediaPlayer.SEEK_CLOSEST_SYNC); } catch (Exception ignored) {
                }
                if (current != null) current.positionMs = start;
                resyncNoteCues(start);
                resumeMainAfterNote(); // 复用「取焦点＋定速＋start」起播原语
            }
        } else if ((kind == ADV_NEXT_TRACK || kind == ADV_FIRST_TRACK) && target != null) {
            playTrack(target);
        }
        updateNotification();
        notifyState();
    }

    /** 「重读本章」：篇内回本章首续播；整曲已播完的回整曲开头重播本篇 */
    public void rereadChapter() {
        int kind = pendingAdvanceKind;
        int local = pendingAdvanceChapterLocal;
        clearPendingAdvance();
        if (kind == ADV_WITHIN_NEXT_CHAPTER && mp != null && prepared
                && local >= 0 && local < chStarts.length) {
            long start = chStarts[local];
            try { mp.seekTo((int) start, MediaPlayer.SEEK_CLOSEST_SYNC); } catch (Exception ignored) {
            }
            if (current != null) current.positionMs = start;
            passMonitor.rewindTo(local, start); // 与回绕同口径：明确的下一遍
            persistPass();
            resyncNoteCues(start);
            resumeMainAfterNote();
        } else {
            replayFromStart();
        }
        updateNotification();
        notifyState();
    }

    /** 「暂停于此」：清门、保持暂停（位置已停在章尾/曲尾） */
    public void holdChapterAdvance() {
        clearPendingAdvance();
        updateNotification();
        notifyState();
    }

    /**
     * 章监测一拍（250ms）。记不记只问 PassMonitor；这里只在「已经记上」之后
     * 决定回绕还是停。跟读也喂位置（否则跟读听完的章不会进分章账），
     * 但不在这里回绕。识读是用户领读，不喂。
     */
    private void chapterStep() {
        if (mp == null || !prepared || preparing || restarting || mpEnded) return;
        if (speedRestarter.isRestarting() || starter.isWarming()) return;
        if (current == null || !current.id.equals(chTrackId)) {
            if (current != null) setupChapterMonitor();
            if (chEnds.length == 0) return;
        }
        long pos;
        try { pos = mp.getCurrentPosition(); } catch (Exception e) { return; }
        if (playing) {
            lastGoodPos = pos;
            boundaryEcho.onSample(pos);
        }
        // v1.40.0 周期落盘：播放中每 ≥5s（且位置确有前进）把待播位置存一次，
        // 进程被杀/重启手机最多丢 5 秒；节流判定在 PositionCheckpoint，
        // 落盘走 saveCurrentPosition 唯一写路径。暂停支路由 pausePlayer 等
        // 既有路径落盘，不在这里重复。
        if (playing && positionCheckpoint.shouldSave(pos, System.currentTimeMillis())) {
            saveCurrentPosition();
        }
        if (chapterSuspended || !playing) {
            // 暂停、念注、识读：只记住位置，不记遍，也不把「已经越尾」写死
            passMonitor.onSample(pos, false);
            persistPass();
            return;
        }
        if (chEnds.length == 0 || chapterBookId == null) return;
        java.util.List<PassMonitor.Event> ev = passMonitor.onSample(pos, true);
        int earnedGlobal = -1;
        for (PassMonitor.Event e : ev) if (e.chapter) earnedGlobal = e.chapterIndex;
        commitPass(ev);
        if (followEnabled || earnedGlobal < 0) return;
        int localIdx = earnedGlobal - chGlobalOffset;
        CompletionPolicy.ChapterAction act = CompletionPolicy.chapterBoundary(
                loopEnabled, loopScopeChapter, chapterPlayback);
        boolean isCpChapter = chapterPlayback && localIdx == cpChapterLocal;
        if (chapterPlayback && !isCpChapter && !loopScopeChapter && localIdx > cpChapterLocal) {
            isCpChapter = true;
        }
        if (isCpChapter) {
            // 遍数已经落账。念注只押后回绕/停下，取消念注也不会把账撤掉。
            boundaryEcho.held();
            if (deferChapterForNote(localIdx, true, pos)) return;
            if (advanceList() != LIST_OFF) return;
            if (act == CompletionPolicy.ChapterAction.WRAP_CHAPTER) wrapToChapterStart(localIdx);
            else stopAtChapterEnd();
            return;
        }
        if (!chapterPlayback && act == CompletionPolicy.ChapterAction.WRAP_CHAPTER) {
            boundaryEcho.held();
            if (deferChapterForNote(localIdx, false, pos)) return;
            wrapToChapterStart(localIdx);
        }
        if (!chapterPlayback && act == CompletionPolicy.ChapterAction.CONTINUE
                && chapterGateArmed && pendingAdvanceKind == ADV_NONE
                && localIdx >= 0 && localIdx < chEnds.length - 1) {
            // v1.37.0 普通续播跨章（非末章）：账已在上方记完。先问念注——
            // 有注到点则先念注（注后正文续进下一章、本门让行这一次）；
            // 无注则停回章尾、进推进门等阅读页弹框裁决。
            if (deferChapterForNote(localIdx, false, pos)) return;
            try { mp.seekTo((int) chEnds[localIdx], MediaPlayer.SEEK_CLOSEST_SYNC); } catch (Exception ignored) {
            }
            if (current != null) current.positionMs = chEnds[localIdx];
            gateAdvance(ADV_WITHIN_NEXT_CHAPTER, null, localIdx);
        }
    }

    private void wrapToChapterStart(int localIdx) {
        if (localIdx < 0 || localIdx >= chStarts.length || mp == null) return;
        long start = chStarts[localIdx];
        boolean ended = playing && !rawPlaying(); // 须在 seek 之前看：播完的播放器 seek 后不会自己响
        try {
            mp.seekTo((int) start, MediaPlayer.SEEK_CLOSEST_SYNC);
        } catch (Exception ignored) {
        }
        if (current != null) current.positionMs = start;
        lastGoodPos = start;
        passMonitor.rewindTo(localIdx, start); // 回绕是明确的下一遍
        persistPass();
        boundaryEcho.wrapped(start, chEnds[localIdx]);
        if (ended) loadCurrentAt(start, false);
        else if (playing) watchMain(start);
        resyncNoteCues(start); // v1.31.0：回绕后念注指针按新落点重定（本章注重新待发）
        updateNotification();
        notifyState();
    }

    private void stopAtChapterEnd() {
        pauseMain();
        playing = false;
        if (current != null && cpEndMs > 0) current.positionMs = cpEndMs;
        chapterPlayback = false;
        saveCurrentPosition();
        updateNotification();
        notifyState();
    }

    // ---------- 播放列表：章级播放之上的一层「播完这篇接哪篇」 ----------
    private static final int LIST_OFF = 0;
    private static final int LIST_NEXT = 1;
    private static final int LIST_END = 2;
    private Playlist listRun;
    private int listStep;
    /** 接着读（跳过已读够的步）还是从头重播（列表本已读完） */
    private boolean listSkipDone;

    /** 此刻是否还在按列表播：别的入口换了曲目或章节、开了跟读，这里自然失效，不用逐处取消 */
    private boolean listRunActive() {
        return listRun != null && chapterPlayback && !followEnabled
                && listRun.itemAt(listStep).equals(new Playlist.Item(
                        cpBookId == null ? "" : cpBookId, cpChapterGlobal));
    }

    public String playingListId() {
        return listRunActive() ? listRun.id : null;
    }

    /** 正在播列表里的第几篇；没在按列表播返回 -1 */
    public int playingListIndex() {
        return listRunActive() ? listRun.indexAt(listStep) : -1;
    }

    private void playList(String listId, int index) {
        if (listRunActive() && listRun.id.equals(listId) && listRun.indexAt(listStep) == index) {
            toggle();
            return;
        }
        Playlist p = PlaylistStore.find(this, listId);
        if (p == null) return;
        Playlist.Totals totals = PlaylistStore.totals(this);
        int step = p.startStep(index, totals);
        if (step < 0) return;
        Playlist.Item item = p.item(index);
        ChapterTarget target = ChapterTarget.find(this, store, item.bookId, item.chapter);
        if (target == null) {
            Toast.makeText(this, "这一篇还没有音频", Toast.LENGTH_SHORT).show();
            return;
        }
        if (followEnabled) {
            setFollowEnabled(false);
            Toast.makeText(this, "列表播放不带跟读，已把跟读关掉", Toast.LENGTH_SHORT).show();
        }
        listRun = p;
        listStep = step;
        listSkipDone = !p.finished(totals);
        playChapter(target.track, item.bookId, item.chapter, target.startMs, target.endMs);
    }

    /**
     * 列表里的这一篇播完了（遍数此前已经记过账，这里只决定接哪篇，不记账）。
     * LIST_OFF＝没在按列表播；LIST_NEXT＝已接上下一步；LIST_END＝列表到头、已停在章尾。
     */
    private int advanceList() {
        if (!listRunActive()) return LIST_OFF;
        if (PlaylistStore.find(this, listRun.id) == null) { // 播着的时候被删了
            listRun = null;
            return LIST_OFF;
        }
        Playlist.Totals totals = PlaylistStore.totals(this);
        ChapterTarget target = null;
        int next = listStep;
        while ((next = listRun.nextStep(next, listSkipDone, totals)) >= 0) {
            target = ChapterTarget.find(this, store,
                    listRun.itemAt(next).bookId, listRun.itemAt(next).chapter);
            if (target != null) break; // 没音频的篇跳过
        }
        if (next < 0 || target == null) {
            listRun = null;
            boundaryEcho.held();
            stopAtChapterEnd();
            return LIST_END;
        }
        listStep = next;
        Playlist.Item item = listRun.itemAt(next);
        int chapter = item.chapter;
        boundaryEcho.held();
        if (current != null && current.id.equals(target.track.id) && prepared && mp != null) {
            cpChapterGlobal = chapter;
            cpChapterLocal = chapter - chGlobalOffset;
            cpStartMs = target.startMs;
            cpEndMs = target.endMs;
            wrapToChapterStart(cpChapterLocal);
        } else {
            playChapter(target.track, item.bookId, chapter, target.startMs, target.endMs);
        }
        return LIST_NEXT;
    }

    /** 章级播放入口：从章首播本章；去向（回绕/停）由 chapterBoundary 在章尾判定 */
    public void playChapter(Track t, String bookId, int chapterGlobal, long startMs, long endMs) {
        if (t == null) return;
        cpBookId = bookId;
        cpChapterGlobal = chapterGlobal;
        cpStartMs = startMs;
        cpEndMs = endMs;
        chapterPlayback = true;
        if (current != null && current.id.equals(t.id) && prepared && mp != null) {
            cpChapterLocal = chapterGlobal - chGlobalOffset;
            seekToPosition(startMs);
            if (!playing) resume();
            updateNotification();
            notifyState();
            return;
        }
        cpSetupArmed = true;
        playTrackAt(t, startMs);
    }

    /** v1.4 点句播放的待执行 seek：playTrackAt 在 prepare 完成前先记下，onPrepared 时消费；
     *  带 trackId 校验，防止中途切歌后把旧位置 seek 到新曲目上 */
    private long pendingSeekMs = -1;
    private String pendingSeekTrackId = null;

    // ---------- v1.17.0 双声音（《大学》法师原声 / AI 朗读） ----------
    /** 当前已加载音频的声音（双声音曲目才有意义）：playTrack/switchVoice 装载时定，
     *  onPrepared 据此与 pos_voice 对账做跨时间轴位置映射 */
    private String activeVoice = VoicePref.VOICE_ORIG;
    /** 切声重载后保持暂停（切声前是暂停态时置真）：onPrepared 消费一次，不自动开播 */
    private boolean holdAfterPrepare = false;

    // ---------- v1.4.3 跟读模式 ----------
    public static final int FOLLOW_IDLE = 0;
    public static final int FOLLOW_PLAYING = 1;
    public static final int FOLLOW_GAP = 2;
    private static final String FOLLOW_PREFS = "follow_prefs";
    /** 跟读开关（持久化在 follow_prefs/enabled；冷启动只恢复开关态，不自动开播） */
    public boolean followEnabled = false;
    /** v1.7 每段字数上限（持久化在 follow_prefs/chunkChars，默认 15；0＝整句不分段）。
     *  分段由 FollowChunker 按内容包 breaks（标点级时间戳）生成，状态机按「段」推进 */
    public int followChunkChars = 15;
    /** 跟读阶段：IDLE＝未介入 / PLAYING＝正在播当前句 / GAP＝已暂停留时间给用户复诵 */
    public int followPhase = FOLLOW_IDLE;
    /** 当前跟读句在时间轴数组（foStart/foEnd）中的下标 */
    public int followIndex = -1;
    /** gap 阶段被用户暂停：倒计时取消，停在 gap 等用户点播放直接进下一句 */
    private boolean followGapPaused = false;
    /** gap 倒计时截止时刻（SystemClock.uptimeMillis 口径） */
    private long followGapEndsAt = 0;
    /** v1.6.1：gap 时长倍数——停顿留本句真实时长的 1.5 倍（跟读者复诵比录音慢） */
    private static final double FOLLOW_GAP_FACTOR = 1.5;
    /** v1.8.6：跟读停止点提前量按倍速公式运行时计算（v1.8.4 的固定 150ms 已废除）。
     *  依据用户真机实测（v1.8.5 读数）：平均过冲 1 倍速约 25ms、2 倍速约 50ms、3 倍速
     *  约 85ms——过冲在真实时间里恒定约 25ms（50ms 轮询的半个间隔），换算到音频
     *  时间轴才随倍速放大。提前量＝基数（每倍速）25ms × 当前倍速 ＋ 固定余量 25ms
     *  （补 App 测不到的输出延迟），公式在 FollowTiming。foStop 只存未提前的原值，
     *  判定经 effStop() 现算 */
    /** 当前句这一段是从哪个媒体位置开始播的；gap＝(句末−段始)/倍速，即实际听到的时长 */
    private long followSegFrom = 0;
    /** watcher 已接管最后一句的完成处理时置真，防 onCompletion 再走旧路径重复计数 */
    private boolean followFinishGuard = false;
    // 当前曲目的跟读时间轴（v1.7 起为「段」轴：FollowChunker 按 followChunkChars 生成；
    // 缩放后毫秒；与曲目 id 绑定，切歌或改字数失效重建）
    private String foTrackId = null;
    private long[] foStart = null;
    private long[] foEnd = null;
    /** v1.8.1 每段的实际停止点（未提前的原值）：与下一段同小节时＝下一段 startMs（切点
     *  与下一句起点完全重合，句间音频一帧不跳）；跨小节或最后一段时＝本段自身 endMs
     *  （小节间停顿保持原样）。与 foStart/foEnd 同建同废。
     *  v1.8.6 起提前量不再烘焙进本数组：状态机判定段末与算 gap 都改经 effStop() 现算 */
    private long[] foStop = null;
    /** 每段的起止句在拉平句表中的下标（高亮联动：播放中报段首句、gap 报段末句） */
    private int[] foFirst = null;
    private int[] foLast = null;
    /** v1.13.0 每段的字范围（textT 的 UTF-16 下标：start 相对段首句、end 相对段末句），
     *  只供悬浮播放卡拼段文本，与 foFirst/foLast 同建同废，不参与状态机判定 */
    private int[] foStartU16 = null;
    private int[] foEndU16 = null;
    // ---------- v1.8.5 跟读调试读数（纯旁路采样：只读不写判定量，不参与任何跟读判定） ----------
    /** 停止过冲统计：followStep 判定段末的那一刻采样（ms）。v1.8.6 起判定点已前移
     *  到 effStop，读数口径改为相对**未提前的原始停止点**：over＝触发位置−foStop，
     *  可为负（负＝净提前停了，即提前量＋余量盖过了过冲；预期均值约 −25ms）。
     *  last 最近一次 / sum 累计和（平均＝sum/count）/ max 最大值 / count 样本数（段数） */
    public long foDbgOverLast = 0;
    public long foDbgOverSum = 0;
    public long foDbgOverMax = 0;
    public int foDbgOverCount = 0;
    /** 恢复落点误差：advanceFollowSentence seek+start 后，followStep 首个位置样本
     *  pos−foStart[next]（ms，可负＝落点偏早）。读数含最多一拍轮询（50ms×倍速）的
     *  播放前进量，是落点误差的上限估计。last 最近一次 / sum+count 供平均 */
    public long foDbgSeekLast = 0;
    public long foDbgSeekSum = 0;
    public int foDbgSeekCount = 0;
    /** 待采的恢复落点目标（advance 设置、followStep 首样本消费后置 -1）；-1＝无待采 */
    private long foDbgSeekTarget = -1;
    private boolean followLoopPosted = false;
    private final Runnable followTick = new Runnable() {
        @Override
        public void run() {
            followStep();
            if (followEnabled) {
                handler.postDelayed(this, FollowTiming.TICK_MS);
            } else {
                followLoopPosted = false;
            }
        }
    };

    // ---------- v1.31.0 念注（听法「正文＋注释」） ----------
    // 框架与引擎解耦：触发表由纯逻辑 NoteCuePlan 按「选定版本优先、缺则回退」
    // （与阅读页 displayNote 同口径）从内容包现算，指针由 NoteCueTracker 管；
    // 注音频经 NoteTtsEngine 接口取得——引擎已拍板为云端预生成音频包
    // （PackNoteTtsEngine＋TtsPackStore，本地 TTS 取消）；包未下载时框架
    // 停发触发、正文播放与现行版分毫不差。状态机仿跟读：
    // watcher 50ms 一拍，播到带注句（注块末句）句末 → 暂停正文 → 短停顿
    // 区分 → 念注 → 按 noteAfter 续行。跟读开 / 识读会话中不介入。
    /** 听法开关：true＝正文＋注释（持久化 reader_prefs/listenNotes，默认关＝只听正文） */
    public boolean noteCuesEnabled = false;
    private static final String KEY_LISTEN_NOTES = "listenNotes";
    private static final int NOTE_IDLE = 0;
    /** 已暂停正文、等音频就绪且前导停顿满 */
    private static final int NOTE_LEADIN = 1;
    /** 正在念注 */
    private static final int NOTE_SPEAKING = 2;
    private int noteState = NOTE_IDLE;
    /** 念完这条注后正文的去向：直接续播 / 先办押后的章界动作 / 先办押后的整轨完成 */
    private static final int NOTE_AFTER_RESUME = 0;
    private static final int NOTE_AFTER_CHAPTER = 1;
    private static final int NOTE_AFTER_COMPLETION = 2;
    private int noteAfter = NOTE_AFTER_RESUME;
    /** 正在处理（前导/念诵中）的 cue 下标与其触发句 flat；无时 -1 */
    private int noteCueIdx = -1;
    private int noteCueFlat = -1;
    /** 触发瞬间正文是否在播（注后是否续播的依据） */
    private boolean noteWasPlaying = false;
    /** 本条注的音频是否就绪（缓存命中或引擎回调成功）/ 是否已失败（跳过本条） */
    private boolean noteAudioReady = false;
    private boolean noteAudioFailed = false;
    private java.io.File noteAudioFile = null;
    /** 前导停顿的起止（uptimeMillis）：正文与注之间留一拍静默区分；音频迟迟
     *  不就绪时以前导上限为界放弃本条，绝不把正文无限期挂住 */
    private long noteLeadInEndsAt = 0;
    private long noteLeadInStartedAt = 0;
    private static final long NOTE_LEAD_IN_MS = 600;
    private static final long NOTE_LEAD_IN_MAX_MS = 20_000;
    /** 预取窗口：下一条注在正文 90 秒内将触发时提前向引擎备音频，藏合成时延 */
    private static final long NOTE_PREFETCH_AHEAD_MS = 90_000;
    /** 念注专用播放器（与正文 mp 分开，互不抢状态） */
    private MediaPlayer noteMp = null;
    /** v1.34.0 念注唤醒锁（缺陷 2）：正文 mp 的锁只在正文播放时持有，而一条
     *  注的在途窗口（前导→念诵）里正文恰被暂停放锁、noteMp 在前导期又尚未
     *  创建——息屏后 CPU 一睡，靠 uptimeMillis 的状态机就冻住、注永远不开
     *  口。故服务层自持一把锁罩住整条在途窗口：startNoteCue（唯一入口）
     *  在暂停正文之前取得，concludeNote / cancelNoteCue（唯二出口）释放，
     *  无真空期；noteMp 本体另经 configurePlayer 与正文同纪律设
     *  setWakeMode（双保险）。acquire 带 10 分钟硬上限防万一漏放电。 */
    private PowerManager.WakeLock noteWakeLock = null;
    private static final long NOTE_WAKE_LOCK_MAX_MS = 10 * 60 * 1000L;

    private void acquireNoteWakeLock() {
        try {
            if (noteWakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                if (pm == null) return;
                noteWakeLock = pm.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK, "songdu:noteCue");
                noteWakeLock.setReferenceCounted(false);
            }
            if (!noteWakeLock.isHeld()) {
                noteWakeLock.acquire(NOTE_WAKE_LOCK_MAX_MS);
            }
        } catch (Exception ignored) {
        }
    }

    private void releaseNoteWakeLock() {
        try {
            if (noteWakeLock != null && noteWakeLock.isHeld()) noteWakeLock.release();
        } catch (Exception ignored) {
        }
    }
    /** 触发表与绑定键（曲目 id＋选定注释版本＋当前声音；切歌/切版本/切声失效重建） */
    private java.util.List<NoteCuePlan.Cue> ncCues = null;
    private final NoteCueTracker ncTracker = new NoteCueTracker();
    private String ncTrackId = null;
    private String ncVerKey = null;
    private String ncVoiceKey = null;
    private String ncBookId = null;
    /** 逐 cue 的音频就绪/备制中标记（与 ncCues 同建同废） */
    private boolean[] ncReady = null;
    private boolean[] ncPreparing = null;
    /** 当前绑定（书＋版本）的音频包未下载：引擎回报一次后置真，停发后续
     *  触发（不逐条重试、不连串停顿）；触发表重建/重新开启听法时清零 */
    private boolean ncPackMissing = false;
    /** 念注引擎（云端预生成音频包实现；接口为 null 时框架整体不触发） */
    private final NoteTtsEngine noteEngine = NoteTtsEngineFactory.create();
    /** 章界动作被念注押后的落点（章下标＋是否章级播放的目标章）；-1＝无押后 */
    private int deferredChapterLocalIdx = -1;
    private boolean deferredChapterWasCp = false;
    private boolean noteLoopPosted = false;
    private final Runnable noteTick = new Runnable() {
        @Override
        public void run() {
            noteStep();
            if (noteCuesEnabled) {
                handler.postDelayed(this, FollowTiming.TICK_MS);
            } else {
                noteLoopPosted = false;
            }
        }
    };

    // 音频焦点：v1.0 全程未申请，现补上——开始/恢复/重播前先取焦点，被抢时暂停
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private boolean pausedByFocusLoss = false;
    private final AudioManager.OnAudioFocusChangeListener focusListener = focusChange -> {
        switch (focusChange) {
            case AudioManager.AUDIOFOCUS_LOSS:
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                if (playing || readAloudPlaying()) {
                    pausedByFocusLoss = true;
                    pause();
                }
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                if (pausedByFocusLoss) {
                    pausedByFocusLoss = false;
                    maybeResumeAfterInterruption();
                }
                break;
            default:
                break;
        }
    };

    private boolean requestFocus() {
        if (audioManager == null) audioManager = getSystemService(AudioManager.class);
        if (audioManager == null) return true;
        if (focusRequest == null) {
            focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build())
                    .setOnAudioFocusChangeListener(focusListener)
                    .build();
        }
        return audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private void abandonFocus() {
        if (audioManager != null && focusRequest != null) {
            try {
                audioManager.abandonAudioFocusRequest(focusRequest);
            } catch (Exception ignored) {
            }
        }
        pausedByFocusLoss = false;
        pausedByMicUse = false;
    }

    // 麦克风占用监视（2026-12-08 用户亲定铁律）：别的 App 开始用麦克风 → 立即停播
    // （音频源与朗读源都停，走与焦点丢失同一条 pause 路）；麦克风空出来 → 自动续播。
    // 音频焦点管不到这一路：不少录音/语音输入并不申请焦点，只能靠录音配置回调盯。
    // 与焦点暂停各记一面旗，两个打断都解除才续播；用户手动暂停不置旗、永不自动续。
    private boolean pausedByMicUse = false;
    private final AudioManager.AudioRecordingCallback recordingCallback =
            new AudioManager.AudioRecordingCallback() {
                @Override
                public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs) {
                    // 有任何录音活动即按打断处理，不区分是谁的：公开 API 拿不到录音方
                    // UID（getClientUid 是系统 API）；而自家录音只有识读一路，开录前
                    // startRecite 已先停播，回调只在播放中才置旗，不会自伤
                    boolean foreign = configs != null && !configs.isEmpty();
                    if (foreign) {
                        if (playing || readAloudPlaying()) {
                            pausedByMicUse = true;
                            pause();
                        }
                    } else if (pausedByMicUse) {
                        pausedByMicUse = false;
                        maybeResumeAfterInterruption();
                    }
                }
            };

    /** 打断全部解除才续播（焦点与麦克风两路共用这一道门） */
    private void maybeResumeAfterInterruption() {
        if (!pausedByFocusLoss && !pausedByMicUse) resume();
    }

    private void startMicWatch() {
        try {
            if (audioManager == null) audioManager = getSystemService(AudioManager.class);
            if (audioManager != null) {
                audioManager.registerAudioRecordingCallback(recordingCallback, handler);
            }
        } catch (Exception ignored) {
        }
    }

    private void stopMicWatch() {
        try {
            if (audioManager != null) {
                audioManager.unregisterAudioRecordingCallback(recordingCallback);
            }
        } catch (Exception ignored) {
        }
        pausedByMicUse = false;
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            tick();
            handler.postDelayed(this, 2000);
        }
    };

    private void tick() {
        // 重播重建中（restarting）或准备中不写位置：防止把上一遍末尾位置写回，
        // 与重播竞速（这也是 v1.0 的隐患之一）
        if (restarting || preparing || mpEnded || starter.isWarming()) return;
        if (mp != null && prepared && current != null) {
            try {
                long pos = mp.getCurrentPosition();
                current.positionMs = pos;
                store.saveTracks();
                if (listener != null)
                    listener.onProgress(current.id, pos, effDurationMs());
            } catch (Exception ignored) {
            }
        }
    }

    // ---------- v1.4.3 跟读状态机 ----------
    private void startFollowLoop() {
        if (followLoopPosted) return;
        followLoopPosted = true;
        handler.post(followTick);
    }

    private void stopFollowLoop() {
        handler.removeCallbacks(followTick);
        followLoopPosted = false;
    }

    /** 跟读开关：写持久化；开时只置 IDLE（播起来后状态机按当前位置接上），关时立即复位阶段 */
    public void setFollowEnabled(boolean on) {
        followEnabled = on;
        getSharedPreferences(FOLLOW_PREFS, MODE_PRIVATE)
                .edit().putBoolean("enabled", on).apply();
        followPhase = FOLLOW_IDLE;
        followIndex = -1;
        followGapPaused = false;
        followFinishGuard = false;
        resetFollowDebugStats(); // v1.8.5：开关一动，调试读数清零重测
        if (on) startFollowLoop();
        else stopFollowLoop();
        updateNotification();
        notifyState();
    }

    /** v1.8.5 调试读数清零（跟读开关打开时调用，见 setFollowEnabled） */
    private void resetFollowDebugStats() {
        foDbgOverLast = 0;
        foDbgOverSum = 0;
        foDbgOverMax = 0;
        foDbgOverCount = 0;
        foDbgSeekLast = 0;
        foDbgSeekSum = 0;
        foDbgSeekCount = 0;
        foDbgSeekTarget = -1;
    }

    // v1.33：调试读数行已从界面删除（用户亲点），followDebugText 显示文案随之移除；
    // foDbg* 过冲/落点采样字段与采样点保留（纯旁路统计，日后排查仍可用）

    /** 阅读页高亮联动用：当前跟读段的代表句在全书拉平顺序中的下标，无则 -1。
     *  gap 阶段报段末句（与旧版 gap 高亮语义一致：高亮停在刚播完的那句） */
    public int followFlatIndex() {
        if (followIndex < 0 || foFirst == null || followIndex >= foFirst.length) return -1;
        return followPhase == FOLLOW_GAP ? foLast[followIndex] : foFirst[followIndex];
    }

    /** v1.13.0 悬浮播放卡只读接口：当前跟读段的 {首句拉平下标, 末句拉平下标,
     *  首字在首句 textT 中的 UTF-16 下标, 末字（不含）在末句 textT 中的 UTF-16 下标}；
     *  跟读未开、段轴未建或当前无段时返回 null。纯读，不影响状态机 */
    public int[] followSegment() {
        if (!followEnabled || followIndex < 0 || foFirst == null
                || followIndex >= foFirst.length || foStartU16 == null
                || followIndex >= foStartU16.length) return null;
        return new int[]{foFirst[followIndex], foLast[followIndex],
                foStartU16[followIndex], foEndU16[followIndex]};
    }

    /**
     * v1.7 改每段字数：持久化＋作废段轴；正在跟读时立即按新字数重算——
     * 播放中不打断声音，阶段回 IDLE 由状态机按当前位置以新段接上；
     * gap 中按落点所在段重同步（未暂停则直接播该段，已暂停只重同步等用户点播）。
     */
    public void setFollowChunkChars(int chars) {
        followChunkChars = chars;
        getSharedPreferences(FOLLOW_PREFS, MODE_PRIVATE)
                .edit().putInt("chunkChars", chars).apply();
        foTrackId = null;
        foStart = null;
        foEnd = null;
        foStop = null;
        foFirst = null;
        foLast = null;
        foStartU16 = null;
        foEndU16 = null;
        if (!followEnabled) {
            notifyState();
            return;
        }
        if (followPhase == FOLLOW_GAP) {
            if (!ensureFollowTimeline()) {
                setFollowEnabled(false);
                return;
            }
            long pos = (mp != null && prepared) ? currentPosition() : 0;
            int idx = followIndexForPosition(pos);
            if (idx < 0) {
                followPhase = FOLLOW_IDLE;
                followIndex = -1;
                followGapPaused = false;
            } else {
                // advanceFollowSentence 从 followIndex+1 播起：置为落点段的前一段，
                // 于是接下来播的正是包含当前停顿位置的那一段（按新字数）
                followIndex = idx - 1;
                if (!followGapPaused) advanceFollowSentence();
            }
            updateNotification();
            notifyState();
            return;
        }
        followPhase = FOLLOW_IDLE;
        followIndex = -1;
        notifyState();
    }

    /** 当前曲目的跟读段轴（缩放后）：按曲目 id 缓存，无内容包/无可播句返回 false。
     *  v1.7：句子先缩放，再由 FollowChunker 按 followChunkChars 与 breaks 分段 */
    private boolean ensureFollowTimeline() {
        if (current == null) return false;
        if (foStart != null && current.id.equals(foTrackId)) return foStart.length > 0;
        foTrackId = current.id;
        foStart = null;
        foEnd = null;
        foStop = null;
        foFirst = null;
        foLast = null;
        foStartU16 = null;
        foEndU16 = null;
        // v1.5：统一走 bookForTrack（论语返回单篇 Book，跟读轴即该篇篇内时间轴）
        ContentRepo.Book b = ContentRepo.bookForTrack(getApplicationContext(), current);
        if (b == null) return false;
        // v1.8.1 拉平下标 → 小节号映射（flat 与 chapters 内顺序一致）；对不上账则
        // chapterMapOk=false，foStop 全部退回本段 endMs（即 v1.8.0 以前的行为），不冒险跨节延长
        int[] flatChapter = new int[b.flat.size()];
        int flatSeen = 0;
        for (int ci = 0; ci < b.chapters.size(); ci++) {
            for (int k = 0; k < b.chapters.get(ci).sentences.size(); k++) {
                if (flatSeen < flatChapter.length) flatChapter[flatSeen] = ci;
                flatSeen++;
            }
        }
        boolean chapterMapOk = flatSeen == b.flat.size();
        double scale = ContentRepo.scaleFor(current, b);
        java.util.List<FollowChunker.SIn> sins = new java.util.ArrayList<>();
        for (int i = 0; i < b.flat.size(); i++) {
            ContentRepo.Sentence s = b.flat.get(i);
            if (s.noAudio || s.startMs < 0) continue; // 录音未诵的句子不播也不停
            long[] bms = null;
            if (s.breakMs != null) {
                bms = new long[s.breakMs.length];
                for (int k = 0; k < bms.length; k++) bms[k] = Math.round(s.breakMs[k] * scale);
            }
            sins.add(new FollowChunker.SIn(Math.round(s.startMs * scale),
                    Math.round(s.endMs * scale), i, s.textT, s.breakPos, bms));
        }
        if (sins.isEmpty()) return false;
        java.util.List<FollowChunker.Chunk> chunks = FollowChunker.chunk(sins, followChunkChars);
        if (chunks.isEmpty()) return false;
        foStart = new long[chunks.size()];
        foEnd = new long[chunks.size()];
        foStop = new long[chunks.size()];
        foFirst = new int[chunks.size()];
        foLast = new int[chunks.size()];
        foStartU16 = new int[chunks.size()];
        foEndU16 = new int[chunks.size()];
        for (int i = 0; i < chunks.size(); i++) {
            foStart[i] = chunks.get(i).startMs;
            foEnd[i] = chunks.get(i).endMs;
            foFirst[i] = chunks.get(i).firstFlat;
            foLast[i] = chunks.get(i).lastFlat;
            foStartU16[i] = chunks.get(i).startU16;
            foEndU16[i] = chunks.get(i).endU16;
        }
        // v1.8.1 实际停止点（未提前的原值）：本段末句与下一段首句同小节 → 停到下一段
        // 起点（重合）；跨小节、最后一段 → 停在本段自身句末。
        // v1.8.6：提前量不再烘焙进 foStop（v1.8.4 曾在此减固定 150ms，已废除）——
        // 判定与 gap 一律经 effStop() 按当前倍速现算，倍速中途改动时下一段自然生效
        for (int i = 0; i < chunks.size(); i++) {
            boolean sameChapter = false;
            if (i + 1 < chunks.size() && chapterMapOk) {
                int lastF = foLast[i], firstN = foFirst[i + 1];
                if (lastF >= 0 && lastF < flatChapter.length
                        && firstN >= 0 && firstN < flatChapter.length) {
                    sameChapter = flatChapter[lastF] == flatChapter[firstN];
                }
            }
            foStop[i] = sameChapter ? foStart[i + 1] : foEnd[i];
        }
        return true;
    }

    /** v1.8.6 有效停止点（运行时现算、不缓存进数组）：最后一段恒为未提前的原值
     *  （靠自然播完走完成计数，不提前防切书末）；其余段＝原值 −（基数 25ms × 当前
     *  倍速 ＋ 固定余量 25ms），下限钳到本段起点（极短段防有效停止点 < 起点倒挂）。
     *  倍速取实际在放的 playingSpeed()，每次调用现算——倍速中途改动，下一段即按新值 */
    private long effStop(int i) {
        if (foStop == null || i < 0 || i >= foStop.length) return Long.MAX_VALUE;
        if (i >= foStop.length - 1) return foStop[i];
        return Math.max(foStart[i], foStop[i] - FollowTiming.earlyMs(playingSpeed()));
    }

    /** 位置 → 当前句：最后一个 start<=pos 的句子；已过其句末（句间停顿/章题秒数）归下一句，
     *  没有下一句返回 -1；还没到第一句返回第一句 */
    private int followIndexForPosition(long pos) {
        if (foStart == null || foStart.length == 0) return -1;
        int lo = 0, hi = foStart.length - 1, ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) / 2;
            if (foStart[mid] <= pos) {
                ans = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        if (ans < 0) return 0;
        if (pos >= foEnd[ans]) {
            return ans + 1 < foStart.length ? ans + 1 : -1;
        }
        return ans;
    }

    /** 状态机每 50ms 一步：gap 倒计时、播放中介入/监控当前句 */
    private void followStep() {
        if (!followEnabled) return;
        if (followPhase == FOLLOW_GAP) {
            if (!followGapPaused && SystemClock.uptimeMillis() >= followGapEndsAt) {
                advanceFollowSentence();
            }
            return;
        }
        if (current == null || mp == null || !playing || !prepared || preparing || restarting) return;
        if (mpEnded || starter.isWarming()) return;
        if (!ensureFollowTimeline()) {
            // 正在播的曲目没有原文时间轴：跟读不可用，自动关（切到无内容曲目同理）
            setFollowEnabled(false);
            return;
        }
        long pos = currentPosition();
        // v1.8.5 调试采样（旁路）：advance 恢复后的首个位置样本 → 落点误差，采完即清，
        // 不重复采；纯记录，不影响下面任何判定
        if (foDbgSeekTarget >= 0) {
            long dbgTarget = foDbgSeekTarget;
            foDbgSeekTarget = -1;
            try {
                long err = pos - dbgTarget;
                foDbgSeekLast = err;
                foDbgSeekSum += err;
                foDbgSeekCount++;
            } catch (Exception ignored) {
            }
        }
        if (followPhase == FOLLOW_IDLE) {
            int idx = followIndexForPosition(pos);
            if (idx >= 0) {
                // 新一段开播：上一遍 watcher 接管完成时设的 guard 到此失效清除，
                // 防它误吞以后自然播完的 completion
                followFinishGuard = false;
                followIndex = idx;
                followSegFrom = pos;
                followPhase = FOLLOW_PLAYING;
                notifyState();
            }
            return;
        }
        // FOLLOW_PLAYING
        if (followIndex < 0 || followIndex >= foStart.length) {
            followPhase = FOLLOW_IDLE;
            followIndex = -1;
            return;
        }
        // v1.8.1 容差与段末判定都按实际停止点（同节内已延长到下一段起点）：
        // 若还按 foEnd+300 判越界，同节句间停顿 >300ms 时会在延长区被误判 seek 而跳段。
        // v1.8.6 判定点改经 effStop() 现算（原值 −按倍速公式的提前量），容差基准同步
        long stop = effStop(followIndex);
        // 越过停止点多少才算被拖走：随倍速放宽（FollowTiming），写死 300ms 在 7、8 倍会漏停
        if (pos < foStart[followIndex] - 300
                || pos > stop + FollowTiming.toleranceMs(playingSpeed())) {
            // 位置被外部 seek 拉出当前句范围（seek 入口已同步过，这里是兜底）：重新同步
            int idx = followIndexForPosition(pos);
            if (idx < 0) {
                followPhase = FOLLOW_IDLE;
                followIndex = -1;
                notifyState();
                return;
            }
            followIndex = idx;
            followSegFrom = pos;
            stop = effStop(followIndex); // 重同步后按新段重算（与旧版读新段 foStop 同义）
        }
        if (pos >= stop) {
            // 调试采样（旁路）：就在这个判定点记过冲，是全工程唯一采样点
            // （onFollowSentenceEnd 的其他调用路径不经此处、不误记）。
            // v1.8.6 口径：相对未提前的原始停止点 foStop——over＝pos−foStop，
            // 判定点已前移到 effStop，故可为负（负＝净提前停了）
            try {
                long over = pos - foStop[followIndex];
                foDbgOverLast = over;
                foDbgOverSum += over;
                if (foDbgOverCount == 0 || over > foDbgOverMax) foDbgOverMax = over;
                foDbgOverCount++;
            } catch (Exception ignored) {
            }
            onFollowSentenceEnd();
        }
    }

    /** 当前段播完：最后一段走整曲完成；否则暂停并进入 gap（时长＝本段实际播过/倍速 ×1.5）。
     *  v1.8.1「实际播过」按停止点口径：同节内播满到下一段起点才停，延长的那截
     *  句间音频用户确实听到了，计入时长才与「gap＝刚才听到的真实时长×1.5」自洽。
     *  v1.8.6 起 stopAt 取 effStop（与 followStep 判定同一 helper）：gap 公式不变，
     *  只是把「实际播过」按提前后的停止点算，与真实听到的时长更贴 */
    private void onFollowSentenceEnd() {
        int idx = followIndex;
        if (idx < 0 || foEnd == null || idx >= foEnd.length) {
            followPhase = FOLLOW_IDLE;
            followIndex = -1;
            return;
        }
        if (idx >= foStart.length - 1) {
            // 最后一段：先暂停封住 MediaPlayer 自己的 completion，再接管完成处理
            followFinishGuard = true;
            pausePlayer();
            finishFollowPass();
            return;
        }
        long stopAt = (foStop != null && idx < foStop.length) ? effStop(idx) : foEnd[idx];
        long gapMs = (long) ((stopAt - followSegFrom) / playingSpeed() * FOLLOW_GAP_FACTOR);
        if (gapMs < 300) gapMs = 300;
        pausePlayer();
        followPhase = FOLLOW_GAP;
        followGapPaused = false;
        followGapEndsAt = SystemClock.uptimeMillis() + gapMs;
        updateNotification();
        notifyState();
    }

    /** gap 到点 / gap 中点播放：跳过等待，从下一句开头继续 */
    private void advanceFollowSentence() {
        int next = followIndex + 1;
        if (foStart == null || next >= foStart.length) {
            followPhase = FOLLOW_IDLE;
            followIndex = -1;
            notifyState();
            return;
        }
        followPhase = FOLLOW_PLAYING;
        followGapPaused = false;
        followIndex = next;
        followSegFrom = foStart[next];
        if (mp != null && prepared) {
            seekToPosition(foStart[next]); // 内部会按落点再同步一次（结果与此处一致）
            if (!playing) startMain();
            // v1.8.5 调试采样（旁路）：记下本次恢复的目标起点，followStep 的
            // 首个位置样本与它作差得落点误差（只记目标，不改 seek/start 行为）
            foDbgSeekTarget = foStart[next];
        }
        updateNotification();
        notifyState();
    }

    /**
     * 跟读下的一遍播完：计数 +1（与 onCompletion 旧路径同口径），位置清零；
     * 循环开 → 全量重建从头播，播起来后状态机自动从第一句重新跟读；
     * 循环关 → v1.14.1 起自动接列表顺序的下一本（没有下一本才停在结尾），
     * 阶段回 IDLE，跟读开关保持开。
     */
    private void finishFollowPass() {
        // 跟读听完与普通播完同一笔账（章 + 曲目），不在这里另写。
        commitPass(passMonitor.onTrackEnded());
        if (current != null) {
            current.positionMs = 0;
            store.saveTracks();
        }
        followPhase = FOLLOW_IDLE;
        followIndex = -1;
        followGapPaused = false;
        // v1.20.7：与 onCompletion 同一判定（CompletionPolicy）：循环开→从头重播；
        // 循环关→自动接可接的下一本（playTrack 内部已复位跟读状态机、无原文则
        // 自动关跟读）；没有可接的才停，跟读开关保持开
        replayRetryUsed = false;
        if (loopEnabled) {
            // v1.26.0：循环开走 loopTarget 整本口径（单章范围回本曲、整书范围接
            // 本书下一曲、书末回书首、单曲目书回本曲）；计数已在上方完成
            Track nextInBook = nextTrackInBook();
            switch (CompletionPolicy.loopTarget(loopScopeChapter, nextInBook != null, currentBookMultiTrack())) {
                case NEXT_IN_BOOK:
                    // v1.37.0：跟读跨篇同样过推进门（跟读状态已在上方复位，
                    // 确认后 playTrack 会在新篇重建跟读）
                    if (!gateAdvance(ADV_NEXT_TRACK, nextInBook, -1)) playTrack(nextInBook);
                    break;
                case FIRST_OF_BOOK: {
                    Track first = firstTrackOfBook();
                    if (first != null) {
                        if (!gateAdvance(ADV_FIRST_TRACK, first, -1)) playTrack(first);
                    }
                    else replayFromStart();
                    break;
                }
                default: // RESTART_SELF
                    replayFromStart();
                    break;
            }
        } else {
            Track nextPlayable = nextPlayableTrack();
            switch (CompletionPolicy.decide(loopEnabled, nextPlayable != null)) {
                case ADVANCE: {
                    Track nib = nextTrackInBook();
                    if (nib != null && nib.id.equals(nextPlayable.id)) {
                        if (!gateAdvance(ADV_NEXT_TRACK, nib, -1)) advanceToNextTrack();
                    } else {
                        advanceToNextTrack();
                    }
                    break;
                }
                case STOP:
                    playing = false;
                    break;
                default: // RESTART
                    replayFromStart();
                    break;
            }
        }
        updateNotification();
        notifyState();
    }

    /** 切歌后复位跟读状态机；新曲无原文则跟读自动关 */
    private void resetFollowForNewTrack() {
        followPhase = FOLLOW_IDLE;
        followIndex = -1;
        followGapPaused = false;
        followFinishGuard = false;
        foDbgSeekTarget = -1; // v1.8.5：切歌作废待采的落点样本，防采到新曲位置
        foTrackId = null;
        foStart = null;
        foEnd = null;
        foStop = null;
        foFirst = null;
        foLast = null;
        foStartU16 = null;
        foEndU16 = null;
        if (followEnabled && current != null && ContentRepo.bookIdFor(current) == null) {
            setFollowEnabled(false);
        }
    }

    /** seek（进度条/±15 秒/点句）后：按落点重新同步当前句，阶段回 PLAYING（gap 被取消） */
    private void resyncFollowAfterSeek(long pos) {
        if (!followEnabled || current == null) return;
        if (!ensureFollowTimeline()) return;
        foDbgSeekTarget = -1; // v1.8.5：人工 seek 作废待采的落点样本（落点已被人工改写）
        int idx = followIndexForPosition(pos);
        followGapPaused = false;
        if (idx < 0) {
            followPhase = FOLLOW_IDLE;
            followIndex = -1;
        } else {
            followIndex = idx;
            followSegFrom = pos;
            followPhase = FOLLOW_PLAYING;
        }
        notifyState();
    }

    // ---------- v1.31.0 念注状态机（引擎无关的衔接框架） ----------

    private void startNoteLoop() {
        if (noteLoopPosted) return;
        noteLoopPosted = true;
        handler.post(noteTick);
    }

    private void stopNoteLoop() {
        handler.removeCallbacks(noteTick);
        noteLoopPosted = false;
    }

    /** 听法开关：写持久化（reader_prefs/listenNotes，与阅读页同一个键）；
     *  开时只置态（播起来后 watcher 按当前位置接上），关时立即中止正在念的注 */
    public void setNoteCuesEnabled(boolean on) {
        noteCuesEnabled = on;
        getSharedPreferences(LOOP_PREFS, MODE_PRIVATE)
                .edit().putBoolean(KEY_LISTEN_NOTES, on).apply();
        if (on) {
            ncPackMissing = false; // 重新开启时给包一次重新命中的机会（下载引导在阅读页）
            startNoteLoop();
        } else {
            cancelNoteCue();
            stopNoteLoop();
        }
    }

    /** 引擎是否已接入且就绪（未就绪时框架不触发；阅读页据此给开启提示） */
    public boolean noteEngineReady() {
        if (noteEngine == null) return false;
        try {
            return noteEngine.isReady(this);
        } catch (Exception e) {
            return false;
        }
    }

    /** 正在前导/念诵的注的触发句 flat（阅读页视觉标出用）；无返回 -1 */
    public int noteSpeakingFlat() {
        return noteState != NOTE_IDLE ? noteCueFlat : -1;
    }

    /** 注释版本被改动后由阅读页调用：触发表按新版本重建（下次 ensure 时生效） */
    public void invalidateNoteCues() {
        ncTrackId = null;
        ncCues = null;
    }

    /**
     * 全书空间 NoteRef → 触发表空间 RefIn 的唯一适配点（v1.34.0）：NoteRef
     * 是全书空间、NoteCuePlan 只认入参列表自身空间（见 NoteCuePlan 空间
     * 契约），中间只许经 NoteCuePlan.rebase 按 Book.flatBase 重定基——
     * v1.33 前本方法原样透传全书坐标，致《论语》第二篇起建表恒空（缺陷 1）。
     */
    private static NoteCuePlan.RefIn refIn(ContentRepo.NoteRef r, int base, int size) {
        return r == null ? null : NoteCuePlan.rebase(
                new NoteCuePlan.RefIn(r.text, r.startFlat, r.endFlat), base, size);
    }

    /**
     * 触发表重建（与跟读时间轴同款绑定：曲目 id＋选定注释版本；切歌/切版本
     * 后失效重建）。数据走 bookForVoice/bookForTrack（与章监测同一份 Book：
     * 当前声音的时间轴），解析与触发点计算全在纯逻辑 NoteCuePlan，本方法
     * 只做数据适配。重建后按当前播放位置 resync 指针：身后 cue 视为已消费
     * （中途开启听法/切版本不补念旧注），身前 cue 待发。
     */
    private boolean ensureNoteCues() {
        if (current == null) return false;
        String ver = getSharedPreferences(LOOP_PREFS, MODE_PRIVATE)
                .getString("notesVer", "zhijie");
        if (ncCues != null && current.id.equals(ncTrackId) && ver.equals(ncVerKey)
                && activeVoice.equals(ncVoiceKey)) {
            return !ncCues.isEmpty();
        }
        ncTrackId = current.id;
        ncVerKey = ver;
        ncVoiceKey = activeVoice;
        ncCues = null;
        ncBookId = null;
        ncReady = null;
        ncPreparing = null;
        ncPackMissing = false;
        ncTracker.setCues(new long[0]);
        try {
            ContentRepo.Book b = ContentRepo.bookForVoice(this, current, activeVoice);
            if (b == null) b = ContentRepo.bookForTrack(this, current);
            if (b == null || b.flat.isEmpty()) return false;
            String bid = PlanBooks.bookIdOfTrackFull(current);
            if (bid == null) bid = b.bookId;
            if (bid == null) return false;
            double scale = ContentRepo.scaleFor(current, b);
            java.util.List<NoteCuePlan.SentIn> sins = new java.util.ArrayList<>();
            for (ContentRepo.Sentence s : b.flat) {
                NoteCuePlan.SentIn in = new NoteCuePlan.SentIn();
                in.startMs = s.startMs;
                in.endMs = s.endMs;
                in.noAudio = s.noAudio;
                in.id = s.id;
                in.zj = refIn(s.noteZj, b.flatBase, b.flat.size());
                in.jz = refIn(s.noteJz, b.flatBase, b.flat.size());
                in.gf = refIn(s.noteGf, b.flatBase, b.flat.size());
                in.dd = refIn(s.noteDd, b.flatBase, b.flat.size());
                sins.add(in);
            }
            java.util.List<NoteCuePlan.Cue> cues = NoteCuePlan.build(sins, ver, scale);
            if (cues.isEmpty()) return false;
            ncCues = cues;
            ncBookId = bid;
            ncReady = new boolean[cues.size()];
            ncPreparing = new boolean[cues.size()];
            long[] fires = new long[cues.size()];
            for (int i = 0; i < cues.size(); i++) fires[i] = cues.get(i).fireMs;
            ncTracker.setCues(fires);
            if (prepared) ncTracker.resync(currentPosition());
            return true;
        } catch (Exception ignored) {
            ncCues = null;
            return false;
        }
    }

    /** seek/回绕后按落点重定念注指针（身后不补念、身前重新待发） */
    private void resyncNoteCues(long pos) {
        if (ncCues != null) ncTracker.resync(pos);
    }

    /** 念注触发提前量：与跟读停止点同公式（25ms×倍速＋25ms 余量），按当前倍速现算 */
    private long noteEarlyMs() {
        return FollowTiming.earlyMs(playingSpeed());
    }

    /** 念注 watcher 一拍（50ms）：前导推进、触发判定、下一条预取。
     *  跟读开 / 识读会话中不介入；引擎未就绪整体不触发（正文零停顿）。 */
    private void noteStep() {
        if (!noteCuesEnabled) return;
        if (noteState == NOTE_LEADIN) {
            if (noteAudioFailed
                    || SystemClock.uptimeMillis() - noteLeadInStartedAt > NOTE_LEAD_IN_MAX_MS) {
                concludeNote(); // 音频失败/超时：跳过本条，按原去向续行，不挂住正文
                return;
            }
            if (noteAudioReady && SystemClock.uptimeMillis() >= noteLeadInEndsAt) {
                beginNotePlayback();
            }
            return;
        }
        if (noteState != NOTE_IDLE) return; // SPEAKING 由 noteMp 自己的完成回调收尾
        if (current == null || mp == null || !playing || !prepared || preparing || restarting) return;
        if (mpEnded || starter.isWarming()) return;
        if (followEnabled || chapterSuspended) return;
        if (!noteEngineReady()) return;
        if (!ensureNoteCues()) return;
        if (ncPackMissing) return; // 本书＋本版本的包未下：整体不触发（下载引导在阅读页）
        long pos = currentPosition();
        int due = ncTracker.dueIndex(pos, noteEarlyMs());
        if (due >= 0) {
            startNoteCue(due, NOTE_AFTER_RESUME);
            return;
        }
        maybePrefetchNote(pos);
    }

    /** 下一条注将近（正文 90 秒内触发）时提前查包：命中先标就绪（触发时
     *  零等待），包未下载则提前置 ncPackMissing、连第一条的空停顿也免了 */
    private void maybePrefetchNote(long pos) {
        int ni = ncTracker.nextIndex();
        if (ni < 0 || ncCues == null || ni >= ncCues.size()) return;
        if (ncReady[ni] || ncPreparing[ni]) return;
        if (ncTracker.nextFireMs() - pos > NOTE_PREFETCH_AHEAD_MS) return;
        prepareNoteAudio(ni);
    }

    /**
     * 为第 idx 条 cue 备音频：经引擎按「书＋实际版本＋注块键」查本地音频包
     * （纯本地查包、瞬时返回）。回调一律回主线程落标记；该 cue 正在前导
     * 等待时顺带点亮 noteAudioReady。包未下载（ERR_NOT_DOWNLOADED）置
     * ncPackMissing 停发后续触发；包在但本条不在包内只跳过本条。
     */
    private void prepareNoteAudio(final int idx) {
        if (ncCues == null || idx < 0 || idx >= ncCues.size() || ncBookId == null) return;
        if (noteEngine == null || ncPreparing[idx]) return;
        final NoteCuePlan.Cue cue = ncCues.get(idx);
        ncPreparing[idx] = true;
        try {
            noteEngine.prepare(this, ncBookId, cue.ver, cue.keySentId, new NoteTtsEngine.Callback() {
                @Override
                public void onReady(final java.io.File audioFile) {
                    handler.post(() -> {
                        if (ncPreparing == null || idx >= ncPreparing.length) return;
                        ncPreparing[idx] = false;
                        if (audioFile == null || !audioFile.exists()) {
                            if (noteState == NOTE_LEADIN && noteCueIdx == idx) noteAudioFailed = true;
                            return;
                        }
                        if (ncReady != null && idx < ncReady.length) ncReady[idx] = true;
                        if (noteState == NOTE_LEADIN && noteCueIdx == idx) {
                            noteAudioFile = audioFile;
                            noteAudioReady = true;
                        }
                    });
                }

                @Override
                public void onError(final String message) {
                    handler.post(() -> {
                        if (ncPreparing != null && idx < ncPreparing.length) ncPreparing[idx] = false;
                        if (TtsPackStore.ERR_NOT_DOWNLOADED.equals(message)) {
                            ncPackMissing = true; // 停发后续触发，免连串空停顿
                        }
                        if (noteState == NOTE_LEADIN && noteCueIdx == idx) noteAudioFailed = true;
                    });
                }
            });
        } catch (Exception e) {
            ncPreparing[idx] = false;
            if (noteState == NOTE_LEADIN && noteCueIdx == idx) noteAudioFailed = true;
        }
    }

    /**
     * 触发第 idx 条 cue：消费指针 → 暂停正文 → 进前导（等停顿满＋音频就绪）。
     * after 记念完的去向。启动失败返回 false，调用方按原路继续——念注坏掉
     * 绝不许拖垮正文流程。
     */
    private boolean startNoteCue(int idx, int after) {
        if (ncCues == null || idx < 0 || idx >= ncCues.size()) return false;
        NoteCuePlan.Cue cue = ncCues.get(idx);
        if (cue.text == null || cue.text.isEmpty()) return false;
        // 占用这一条只发生一次。已经在念、或这一遍念过，begin 返回 false，不再开第二遍。
        if (!ncTracker.begin(idx)) return false;
        noteState = NOTE_LEADIN;
        noteCueIdx = idx;
        noteCueFlat = cue.flat;
        noteAfter = after;
        noteWasPlaying = playing;
        noteAudioReady = false;
        noteAudioFailed = false;
        noteAudioFile = null;
        acquireNoteWakeLock(); // v1.34.0：先取锁再暂停正文，锁覆盖无真空（缺陷 2）
        pausePlayer(); // 正文暂停（playing=false、位置落盘、状态通知，与用户暂停同路）
        noteLeadInStartedAt = SystemClock.uptimeMillis();
        noteLeadInEndsAt = noteLeadInStartedAt + NOTE_LEAD_IN_MS;
        prepareNoteAudio(idx); // 缓存命中即刻就绪；未命中等引擎回调（前导随之延长）
        notifyState();
        return true;
    }

    /** 前导满且音频就绪：念注专用播放器开念。倍速以 PlaybackParams 施加
     *  （引擎产自然语速音频，与正文录音同口径；缓存因此与倍速无关） */
    private void beginNotePlayback() {
        if (noteAudioFile == null) {
            concludeNote();
            return;
        }
        // 前导的 50ms 轮询会反复走到这里。播放器只建一次，
        // 否则准备稍慢就会把已经开口的那一遍停掉、再从头念一遍。
        if (!ncTracker.claimPlayer()) return;
        try {
            releaseNotePlayer();
            noteMp = new MediaPlayer();
            // v1.34.0：与正文同一套纪律——configurePlayer 含 setWakeMode
            // (PARTIAL_WAKE_LOCK)＋音频属性（与此处原手写属性逐项相同）。
            // 此前 noteMp 独缺唤醒模式，息屏念注无锁可依（缺陷 2）。
            configurePlayer(noteMp);
            noteMp.setDataSource(noteAudioFile.getAbsolutePath());
            noteStarter.onLoad();
            noteMp.setOnPreparedListener(p -> {
                noteState = NOTE_SPEAKING;
                ncTracker.markSpeaking();
                // 与正文同一条起播路；速度取正文实际在放的，正文退到几倍注也跟着几倍
                noteStarter.begin(playingSpeed(), 0, SystemClock.uptimeMillis());
                postStarterTick();
                notifyState();
            });
            noteMp.setOnCompletionListener(p -> handler.post(this::concludeNote));
            noteMp.setOnErrorListener((p, what, extra) -> {
                PassDiagLog.log(this, "NOTE_ERROR what=" + what + " extra=" + extra
                        + " speed=" + playingSpeed());
                noteStarter.onError(true, SystemClock.uptimeMillis()); // 下一条注换低一些的速度开
                handler.post(this::concludeNote);
                return true;
            });
            noteMp.prepareAsync();
        } catch (Exception e) {
            concludeNote();
        }
    }

    private void releaseNotePlayer() {
        noteStarter.onLoad();
        if (noteMp != null) {
            try {
                noteMp.stop();
            } catch (Exception ignored) {
            }
            try {
                noteMp.release();
            } catch (Exception ignored) {
            }
            noteMp = null;
        }
    }

    /** 念注后把正文接上：起播走 startMain，不走 resume() 本身——那里有跟读 gap 与「念注中跳过」的分支，会绕回来 */
    private void resumeMainAfterNote() {
        if (mp != null && prepared && current != null) {
            startMain();
        } else if (current != null && !preparing) {
            loadCurrentAt(current.positionMs, false); // 正文在念注期间出过错：重装再接上
        }
    }

    /**
     * 一条注处理完毕（念完 / 被跳过 / 音频失败）：清念注态，按触发时记下的
     * 去向续行——押后的章界动作先办、押后的整轨完成其次、否则续播正文。
     * 用户主动暂停的中止不走这里（走 cancelNoteCue，那是「就此停住」语义）。
     */
    private void concludeNote() {
        if (noteState == NOTE_IDLE) return;
        ncTracker.finish(); // 这一条保持已念过，接回正文不会因为还没过触发点再念一遍
        releaseNoteWakeLock(); // v1.34.0：在途窗口结束（去向由下方分支接管正文/章界/整轨）
        int after = noteAfter;
        boolean wasPlaying = noteWasPlaying;
        releaseNotePlayer();
        noteState = NOTE_IDLE;
        noteCueIdx = -1;
        noteCueFlat = -1;
        noteAudioReady = false;
        noteAudioFailed = false;
        noteAudioFile = null;
        if (after == NOTE_AFTER_CHAPTER && deferredChapterLocalIdx >= 0) {
            int idx = deferredChapterLocalIdx;
            boolean wasCp = deferredChapterWasCp;
            deferredChapterLocalIdx = -1;
            CompletionPolicy.ChapterAction act = CompletionPolicy.chapterBoundary(
                    loopEnabled, loopScopeChapter, chapterPlayback);
            int list = wasCp ? advanceList() : LIST_OFF;
            if (list != LIST_OFF) {
                if (list == LIST_NEXT) resumeMainAfterNote();
            } else if (wasCp) {
                if (act == CompletionPolicy.ChapterAction.WRAP_CHAPTER) {
                    wrapToChapterStart(idx);
                    resumeMainAfterNote();
                } else {
                    stopAtChapterEnd();
                }
            } else if (act == CompletionPolicy.ChapterAction.WRAP_CHAPTER) {
                wrapToChapterStart(idx);
                resumeMainAfterNote();
            } else if (wasPlaying) {
                resumeMainAfterNote();
            }
            updateNotification();
            notifyState();
            return;
        }
        if (after == NOTE_AFTER_COMPLETION) {
            // 账在进入念注之前已经记过，这里只续行去向
            navigateAfterTrackEnd();
            return;
        }
        if (wasPlaying) resumeMainAfterNote();
        updateNotification();
        notifyState();
    }

    /**
     * 中止正在处理的一条注（用户暂停、切歌、停止、关听法开关）：停念注播放
     * 器、清状态与押后动作；正文的播停态不动——用户暂停＝就此停住，切歌/
     * 停止由调用方自己的流程接管正文。
     */
    private void cancelNoteCue() {
        ncTracker.finish(); // 用户停掉也算这一遍已经处理过，松手不会自动再念
        releaseNotePlayer();
        releaseNoteWakeLock(); // v1.34.0：与 concludeNote 并列的唯二出口之一
        noteState = NOTE_IDLE;
        noteCueIdx = -1;
        noteCueFlat = -1;
        noteAudioReady = false;
        noteAudioFailed = false;
        noteAudioFile = null;
        deferredChapterLocalIdx = -1;
        notifyState();
    }

    /**
     * 章界动作（回绕/停章）执行前先问念注：下一条未发 cue 是否已到点。
     * 到点则押后章界、先念注，返回 true（调用方直接 return）；注念完由
     * concludeNote 按押后记录把章界动作办掉。计数本身已在调用方完成
     * （遍数口径不变，押后的只是回绕/停的动作）。
     */
    private boolean deferChapterForNote(int localIdx, boolean wasCp, long pos) {
        if (!noteCuesEnabled || noteState != NOTE_IDLE) return false;
        if (followEnabled || chapterSuspended) return false;
        if (!noteEngineReady()) return false;
        if (!ensureNoteCues()) return false;
        if (ncPackMissing) return false;
        int due = ncTracker.dueIndex(pos, noteEarlyMs());
        if (due < 0) return false;
        deferredChapterLocalIdx = localIdx;
        deferredChapterWasCp = wasCp;
        if (!startNoteCue(due, NOTE_AFTER_CHAPTER)) {
            deferredChapterLocalIdx = -1;
            return false;
        }
        return true;
    }

    /**
     * 整轨自然播完时先问念注：末句（或末段无录音句）的注还没念则先念，
     * 去向押后到注后（concludeNote 续行 navigateAfterTrackEnd）。
     * 遍数不在这里押后：调用方必须已经记过账。接管成功返回 true。
     */
    private boolean tryNoteCueAtTrackEnd() {
        if (!noteCuesEnabled || noteState != NOTE_IDLE) return false;
        if (followEnabled || chapterSuspended) return false;
        if (!noteEngineReady()) return false;
        if (!ensureNoteCues()) return false;
        if (ncPackMissing) return false;
        long dur = effDurationMs();
        // 只认贴在轨尾的最后一条未发 cue：触发表若是中途才建好（引擎刚
        // 就绪），前面的 cue 多半已错过、不补念，只捞轨尾这条
        int ni = -1;
        for (int i = ncCues.size() - 1; i >= 0; i--) {
            if (ncCues.get(i).fireMs <= (dur > 0 ? dur + 250 : Long.MAX_VALUE)) {
                ni = i;
                break;
            }
        }
        if (ni < 0 || ni < ncTracker.nextIndex()) return false;
        return startNoteCue(ni, NOTE_AFTER_COMPLETION);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        store = Store.get(this);
        store.installPresetsIfNeeded(); // 与 MainActivity 双入口，靠 presetsDone 标记保证只做一次
        passCounter = PassCounter.get(this);
        passCounter.settleSavedSession(); // 上次死在章尾区的那一遍，打开就补上
        passMonitor.setSession(passCounter.sessionId());
        try {
            audioManager = getSystemService(AudioManager.class);
            if (audioManager != null) audioManager.registerAudioDeviceCallback(deviceCallback, handler);
        } catch (Exception ignored) {
        }
        startMicWatch(); // 麦克风占用监视：别的 App 用麦克风即停播、空出即续播（2026-12-08 定）
        // v1.4.3：恢复跟读开关态（只恢复开关，冷启动不自动开播、不进 gap）
        followEnabled = getSharedPreferences(FOLLOW_PREFS, MODE_PRIVATE)
                .getBoolean("enabled", false);
        // v1.7：恢复每段字数（默认 15；0＝整句）
        followChunkChars = getSharedPreferences(FOLLOW_PREFS, MODE_PRIVATE)
                .getInt("chunkChars", 15);
        // v1.14.1：恢复单曲循环开关（默认开＝v1.4 以来的现行行为）
        loopEnabled = getSharedPreferences(LOOP_PREFS, MODE_PRIVATE)
                .getBoolean(KEY_LOOP_SINGLE, true);
        loopScopeChapter = "chapter".equals(getSharedPreferences(LOOP_PREFS, MODE_PRIVATE)
                .getString(KEY_LOOP_SCOPE, "book"));
        // v1.31.0：恢复念注听法开关（只恢复开关，冷启动不自动开播）
        noteCuesEnabled = getSharedPreferences(LOOP_PREFS, MODE_PRIVATE)
                .getBoolean(KEY_LISTEN_NOTES, false);
        if (noteCuesEnabled) startNoteLoop();
        if (followEnabled) startFollowLoop();
        startChapterLoop();
        createChannel();
        initSession();
        // 先进入前台，避免 startForegroundService 超时被杀
        startForegroundWith(buildNotification());
        handler.post(ticker);
        // v1.10.0：前台站稳后再挂悬浮件（权限/关闭标记在 OverlayController 内判）
        try {
            overlay = new OverlayController(this);
            overlay.tryShow();
        } catch (Exception ignored) {
            overlay = null;
        }
        // v1.40.0：冷启动恢复——前台站稳后把上次曲目装回待播（不出声）
        restoreLastTrackOnColdStart();
    }

    /** MediaSession：让下拉通知栏 / 锁屏 / 快捷设置里的系统媒体控制能直接播放、暂停、切歌 */
    private void initSession() {
        session = new MediaSession(getApplicationContext(), "SongduSession");
        session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                if (current != null || readAloudActive()) resume();
                else if (!store.tracks.isEmpty()) playTrack(store.tracks.get(0));
            }

            @Override
            public void onPause() {
                pause();
            }

            @Override
            public void onStop() {
                stopAll();
            }

            @Override
            public void onSkipToNext() {
                skip(1);
            }

            @Override
            public void onSkipToPrevious() {
                skip(-1);
            }

            @Override
            public void onSeekTo(long pos) {
                seekToPosition(pos);
            }
        });
        session.setActive(true);
    }

    /** v1.14.1：单曲循环开关（总设置页／阅读页共用）：改字段＋持久化，下次冷启动恢复 */
    public void setLoopEnabled(boolean on) {
        loopEnabled = on;
        getSharedPreferences(LOOP_PREFS, MODE_PRIVATE)
                .edit().putBoolean(KEY_LOOP_SINGLE, on).apply();
    }

    /**
     * v1.20.7：循环关时可自动接播的下一曲——列表顺序的下一曲，且不是「未选声」
     * 的双声音书。那种书 playTrack 会先拉选声页、并不出声（首播选声门），自动
     * 接播撞上它会出现「报了已接、实际没声」的静默停播；息屏续播时选声页还会被
     * 系统的后台启动限制拦下，连页面都看不到。故不算可接、返回 null，播完停下，
     * 等用户手动点开那本时再选声。当前已是最后一曲（或找不到当前曲）同样为 null。
     */
    private Track nextPlayableTrack() {
        if (current == null) return null;
        for (int i = 0; i < store.tracks.size(); i++) {
            if (store.tracks.get(i).id.equals(current.id)) {
                if (i + 1 >= store.tracks.size()) return null;
                Track next = store.tracks.get(i + 1);
                if (VoicePref.needsChoice(this, next)) return null;
                return next;
            }
        }
        return null;
    }

    // ---------- v1.26.0 整本循环：本书内去向 ----------

    /** 当前曲目在所属书内的下一曲；无书／书末／下一曲未选声时返回 null（口径同 nextPlayableTrack） */
    private Track nextTrackInBook() {
        if (current == null || store == null) return null;
        String bid = PlanBooks.bookIdOfTrackFull(current);
        if (bid == null) return null;
        java.util.List<Track> ts = PlanBooks.tracksOfBook(store, bid);
        for (int i = 0; i < ts.size(); i++) {
            if (ts.get(i).id.equals(current.id)) {
                if (i + 1 >= ts.size()) return null;
                Track next = ts.get(i + 1);
                if (VoicePref.needsChoice(this, next)) return null;
                return next;
            }
        }
        return null;
    }

    /** 当前曲目所属书的首曲；无书／无曲目／首曲未选声时返回 null */
    private Track firstTrackOfBook() {
        if (current == null || store == null) return null;
        String bid = PlanBooks.bookIdOfTrackFull(current);
        if (bid == null) return null;
        java.util.List<Track> ts = PlanBooks.tracksOfBook(store, bid);
        if (ts.isEmpty()) return null;
        Track first = ts.get(0);
        if (VoicePref.needsChoice(this, first)) return null;
        return first;
    }

    /** 当前曲目所属书是否多曲目（无书为 false） */
    private boolean currentBookMultiTrack() {
        if (current == null || store == null) return false;
        String bid = PlanBooks.bookIdOfTrackFull(current);
        if (bid == null) return false;
        return PlanBooks.tracksOfBook(store, bid).size() > 1;
    }

    /**
     * v1.14.1：循环关时一本读完自动接下一本——按列表顺序取下一曲并播放，
     * 成功返回 true；没有可接的下一曲返回 false，调用方停下。
     * 与手动 skip 的区别：不绕回开头。计数在调用前已完成，本方法只管切歌；
     * 新曲按位置新口径从头播（每章位置已不记，见 LoadStartPolicy）。
     */
    private boolean advanceToNextTrack() {
        Track next = nextPlayableTrack();
        if (next == null) return false;
        playTrack(next);
        return true;
    }

    /** 上一首/下一首：按列表顺序切歌（单曲循环仍是默认，切歌只来自用户手动操作） */
    public void skip(int delta) {
        // 朗读中：上一首/下一首按章走（ReadAloudCursor.jumpChapter）
        if (readAloudActive()) {
            readAloudJumpChapter(delta);
            return;
        }
        if (store.tracks.isEmpty()) return;
        int idx = 0;
        if (current != null) {
            for (int i = 0; i < store.tracks.size(); i++) {
                if (store.tracks.get(i).id.equals(current.id)) {
                    idx = i;
                    break;
                }
            }
        }
        int next = (idx + delta + store.tracks.size()) % store.tracks.size();
        playTrack(store.tracks.get(next));
    }

    private void syncSession() {
        if (session == null) return;
        if (readAloudActive()) {
            String line = readAloudLine();
            session.setMetadata(new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, readAloudTrack.title)
                    .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, readAloudTrack.title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, line)
                    .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, line)
                    .build());
        } else if (current != null) {
            // 统计串写进 ARTIST / DISPLAY_SUBTITLE：快捷设置媒体面板与锁屏展示
            // 的正是标题+这两位文本，数字因此与首页卡片同步可见
            String stats = store.statsLine(current);
            session.setMetadata(new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, current.title)
                    .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, current.title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, stats)
                    .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, stats)
                    .putString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION, stats)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, effDurationMs())
                    .build());
        }
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP
                | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                | PlaybackState.ACTION_SEEK_TO;
        int state = isSessionPlaying() ? PlaybackState.STATE_PLAYING
                : (current != null || readAloudActive()
                        ? PlaybackState.STATE_PAUSED : PlaybackState.STATE_STOPPED);
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(actions)
                .setState(state, currentPosition(), playingSpeed())
                .build());
    }

    private void createChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "播放", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("弦歌播放状态");
            nm.createNotificationChannel(ch);
        }
    }

    /** reset 之后必须重设：唤醒模式与音频属性都会随 reset 丢失，漏设会导致息屏断播/无声 */
    private void configurePlayer(MediaPlayer p) {
        p.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
        p.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build());
    }

    /** 每次重新装载前的唯一一处 reset：连同起播编排一起归零。
     *  reset 后重新设置唤醒模式与音频属性，保证息屏续播不失效 */
    private void resetPlayer() {
        loadGen++;
        starter.onLoad();
        try {
            mp.reset();
            configurePlayer(mp);
        } catch (Exception ignored) {
        }
    }

    /** 每次装载加一：出错后排队的自动重装据此发现「用户已经换了别的」 */
    private int loadGen;

    private void ensurePlayer() {
        if (mp != null) return;
        mp = new MediaPlayer();
        configurePlayer(mp);
        mp.setOnPreparedListener(p -> {
            prepared = true;
            preparing = false;
            mpEnded = false;
            boundaryEcho.clear();
            starter.onLoad();
            boolean wasRestart = restarting;
            restarting = false;
            // v1.17.0：存量位置若属于另一声音的时间轴（切过声、或换声后冷启），
            // 先按句映射到本次装载声音的轴上再续播，并把位置归属改记为本轴
            if (current != null && !wasRestart && VoicePref.appliesTo(this, current)) {
                String bid = ContentRepo.bookIdFor(current);
                String pv = VoicePref.getPosVoice(this, bid);
                if (!pv.equals(activeVoice)) {
                    ContentRepo.Book fromB = ContentRepo.bookForVoice(this, current, pv);
                    ContentRepo.Book toB = ContentRepo.bookForVoice(this, current, activeVoice);
                    current.positionMs = ContentRepo.mapPosition(
                            fromB, toB, current.positionMs);
                    store.saveTracks();
                }
                VoicePref.setPosVoice(this, bid, activeVoice);
            }
            long effDur = effDurationMs();
            if (current != null && !wasRestart) {
                // 起播位置唯一裁决（LoadStartPolicy）：显式指定（点句/章级/
                // 切声的 pendingSeek）＞冷启恢复存量＞从头。普通装载不再回到
                // 每曲存量位置——每章位置记忆已整套摘除，全局只剩 BookPosition
                // 一份；重播（restarting）不走裁决，位置已清零、从头播。
                boolean hasSeek = pendingSeekMs >= 0
                        && current.id.equals(pendingSeekTrackId);
                boolean resume = resumeSavedOnLoad
                        && current.id.equals(resumeSavedTrackId);
                long start = LoadStartPolicy.decide(
                        hasSeek, hasSeek ? pendingSeekMs : 0,
                        resume, current.positionMs, effDur);
                current.positionMs = start;
                if (start > 0) p.seekTo((int) start);
            }
            resumeSavedOnLoad = false;
            resumeSavedTrackId = null;
            pendingSeekMs = -1;
            pendingSeekTrackId = null;
            setupChapterMonitor(); // 装载完成：章界表 + 把这一遍接到 PassMonitor
            if (chapterPlayback && cpSetupArmed) cpSetupArmed = false;
            lastGoodPos = current == null ? 0 : current.positionMs;
            if (holdAfterPrepare) {
                // v1.17.0：切声前是暂停态——装载就位但不开播，位置停在映射后的句首
                holdAfterPrepare = false;
                playing = false;
                updateNotification();
                notifyState();
                return;
            }
            startMain();
            updateNotification();
            notifyState();
        });
        mp.setOnCompletionListener(p -> {
            mpEnded = true;
            starter.cancel();
            // v1.4.3 跟读介入时，整曲完成归状态机：watcher 已接管（guard）则直接忽略；
            // 自然播完先到（只可能在最后一句）则由 finishFollowPass 统一计数，
            // 两条路只会走一条，不重复计数、也不漏计。
            if (followFinishGuard) {
                followFinishGuard = false;
                return;
            }
            if (followEnabled && followPhase != FOLLOW_IDLE) {
                finishFollowPass();
                return;
            }
            // 章采样已经记过并回绕/停下时，这声播完是同一遍的回声。
            BoundaryEcho.Verdict echo = boundaryEcho.onCompletion();
            if (echo != BoundaryEcho.Verdict.REAL) {
                PassDiagLog.log(this, "TRACK_END echo=" + echo + " speed=" + playingSpeed());
                // 回绕了却已经播完：播放器停了，不重新装载就再也不响（1200ms 旧窗的病灶）
                if (echo == BoundaryEcho.Verdict.REPLAY && playing && current != null) {
                    loadCurrentAt(current.positionMs, false);
                }
                return;
            }
            // 先落账，再问念注。注可以押后「接下来播哪」，不能押后「这一遍算不算」。
            handleTrackCompletion();
        });
        mp.setOnErrorListener((p, what, extra) -> {
            onMainPlayerDead("what=" + what + " extra=" + extra,
                    what != MediaPlayer.MEDIA_ERROR_SERVER_DIED);
            return true;
        });
    }

    // ---------- 起播、定速、出错恢复：正文播放器只有这一条路 ----------
    // 编排在纯逻辑类 PlaybackStarter（倍速怎么开、收不下怎么找也写在那里）。各入口只管
    // 把播放器就位到 current.positionMs，然后调 startMain()；不许再自己 setPlaybackParams
    // 或 start。播放器死了一律走 onMainPlayerDead：记下现场、存好位置、换更稳的走法重装。

    /** 播放器原语：正文与念注两只播放器共用同一套落地 */
    private abstract class PlayerOps implements PlaybackStarter.Ops {
        abstract MediaPlayer player();

        @Override
        public boolean start() {
            try {
                player().start();
                return true;
            } catch (Exception e) {
                PassDiagLog.log(PlayerService.this, "START_FAIL ex=" + e.getClass().getSimpleName());
                return false;
            }
        }

        @Override
        public float applySpeed(float v) {
            String why;
            try {
                MediaPlayer p = player();
                p.setPlaybackParams(p.getPlaybackParams().setSpeed(v));
                float got = p.getPlaybackParams().getSpeed();
                if (Math.abs(got - v) <= 0.02f * v) return v;
                why = "readback=" + got;
            } catch (Exception e) {
                why = "ex=" + e.getClass().getSimpleName();
            }
            PassDiagLog.log(PlayerService.this, "SPEED_REJECT speed=" + v + " " + why
                    + " out=" + outputKind());
            return -1;
        }

        @Override
        public void setMuted(boolean muted) {
            try {
                float g = muted ? 0f : 1f;
                player().setVolume(g, g);
            } catch (Exception ignored) {
            }
        }

        @Override
        public long positionMs() {
            try {
                return player().getCurrentPosition();
            } catch (Exception e) {
                return -1;
            }
        }

        @Override
        public void seekTo(long posMs) {
            try {
                player().seekTo(posMs, MediaPlayer.SEEK_CLOSEST_SYNC);
            } catch (Exception ignored) {
            }
        }
    }

    private final PlaybackStarter starter = new PlaybackStarter(new PlayerOps() {
        @Override
        MediaPlayer player() {
            return mp;
        }
    }, new PlaybackStarter.Listener() {
        @Override
        public void onSettled(float want, float got) {
            // 每次装载、每种落定只记一行：跟读逐段起播不刷屏
            String key = loadGen + "|" + want + "|" + got;
            if (!key.equals(settledLogged)) {
                settledLogged = key;
                PassDiagLog.log(PlayerService.this, "PLAY_SPEED want=" + want + " got=" + got
                        + " out=" + outputKind() + " track=" + (current == null ? "-" : current.id));
            }
            noticeSpeed(want, got);
        }

        @Override
        public boolean onReopen(long posMs) {
            if (current == null || mp == null || !prepared) return false;
            final int gen = loadGen;
            holdAwakeForReload();
            // 调用方还在用这只播放器，别在里面 reset 它
            handler.post(() -> {
                if (gen == loadGen && current != null && playing) {
                    current.positionMs = posMs;
                    loadCurrentAt(posMs, false);
                }
            });
            return true;
        }

        @Override
        public void onFailed(String why) {
            onMainPlayerDead(why, true);
        }
    });

    private final PlaybackStarter noteStarter = new PlaybackStarter(new PlayerOps() {
        @Override
        MediaPlayer player() {
            return noteMp;
        }
    }, new PlaybackStarter.Listener() {
        @Override
        public void onSettled(float want, float got) {
        }

        @Override
        public boolean onReopen(long posMs) {
            return false; // 念注只念一遍，按开成的速度念
        }

        @Override
        public void onFailed(String why) {
            handler.post(PlayerService.this::concludeNote); // 念注坏掉不许拖住正文
        }
    });

    private boolean starterTickPosted = false;
    private final Runnable starterTick = new Runnable() {
        @Override
        public void run() {
            starterTickPosted = false;
            long now = SystemClock.uptimeMillis();
            starter.tick(now);
            noteStarter.tick(now);
            postStarterTick();
        }
    };

    private void postStarterTick() {
        if (starterTickPosted || !(starter.isActive() || noteStarter.isActive())) return;
        starterTickPosted = true;
        handler.postDelayed(starterTick, PlaybackStarter.TICK_MS);
    }

    /** 正文开播的唯一入口：从 current.positionMs 起放。调用前播放器须已装载。 */
    private void startMain() {
        if (mp == null || !prepared || current == null) return;
        requestFocus();
        if (mpEnded) {
            // 上一遍已自然播完：重新装载。回到开头的是新的一遍，拖到中间的接着这一遍
            if (current.positionMs <= 0) attachMode = ATTACH_REPLAY;
            loadCurrentAt(current.positionMs, false);
            return;
        }
        playing = true;
        boundaryEcho.clear();
        lastGoodPos = current.positionMs;
        starter.begin(store.speed, current.positionMs, SystemClock.uptimeMillis());
        postStarterTick();
    }

    /** 正文没停、但动过位置或速度（回绕、改速重启）：确认它真的还在走 */
    private void watchMain(long pos) {
        starter.watch(pos, SystemClock.uptimeMillis());
        postStarterTick();
    }

    private void pauseMain() {
        starter.cancel();
        if (mp == null || !prepared) return;
        try {
            mp.pause();
        } catch (Exception ignored) {
        }
    }

    private boolean rawPlaying() {
        try {
            return mp != null && mp.isPlaying();
        } catch (Exception e) {
            return false;
        }
    }

    /** 实际在放的倍速：平时就是用户选的；手机收不下、退了档时是退到的那一档。
     *  凡是按「真实时间」换算的（跟读停顿、播放条时间、通知）都用它 */
    public float playingSpeed() {
        return readAloudActive() ? store.speed : starter.effective(store.speed);
    }

    private String speedNoticed = "";
    private String settledLogged = "";

    /** 退了档就说一声；同一个退法只说一次，不每篇都弹 */
    private void noticeSpeed(float want, float got) {
        if (got >= want) {
            speedNoticed = "";
            return;
        }
        String key = want + ">" + got;
        if (key.equals(speedNoticed)) return;
        speedNoticed = key;
        PassDiagLog.log(this, "SPEED_DOWN want=" + want + " got=" + got + " out=" + outputKind());
        Toast.makeText(this, "手机现在放不了 " + SpeedControl.format(want) + "，先按 "
                + SpeedControl.format(got) + " 播", Toast.LENGTH_LONG).show();
        if (listener != null) listener.onStateChanged();
    }

    /** 正文播放器不能用了（系统报错，或开播后一直不走） */
    private void onMainPlayerDead(String why, boolean speedRelated) {
        boolean wasPrepared = prepared;
        boolean wasPlaying = playing;
        PassDiagLog.log(this, "MP_ERROR " + why + " speed=" + playingSpeed()
                + " want=" + store.speed + " pos=" + lastGoodPos + " prepared=" + wasPrepared
                + " out=" + outputKind());
        starter.onLoad();
        prepared = false;
        preparing = false;
        restarting = false;
        playing = false;
        if (wasPrepared && current != null) {
            // 位置先存好：之后不管是自动重装还是用户再点播放，都从这里接着
            if (wasPlaying && !mpEnded) current.positionMs = lastGoodPos;
            store.saveTracks();
            BookPosition.touchTrack(this, current, current.positionMs);
            if (wasPlaying) {
                final int gen = loadGen;
                if (starter.onError(speedRelated, SystemClock.uptimeMillis())) {
                    holdAwakeForReload();
                    // 出错回调还没返回，别在里面 reset 它自己
                    preparing = true;
                    handler.post(() -> {
                        if (gen == loadGen && current != null) {
                            loadCurrentAt(current.positionMs, false);
                        }
                    });
                } else {
                    Toast.makeText(this, "这一篇放不出声音，已停在原处。可以把倍速调低再试",
                            Toast.LENGTH_LONG).show();
                }
            }
        } else if (current != null && !holdAfterPrepare) {
            Toast.makeText(this, "这一篇打不开，已停下", Toast.LENGTH_LONG).show();
        }
        updateNotification();
        notifyState();
    }

    /** 出错会让播放器放掉唤醒锁；息屏时撑住重装这几秒，否则重装到一半 CPU 就睡了 */
    private void holdAwakeForReload() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "songdu:reload").acquire(8_000);
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * 把当前曲目重新装载、停到 posMs：切声、出错恢复、播完后再起播共用。
     * 不新开一遍（除非 attachMode 已指明是重播），不动听法、跟读与章级播放的状态。
     */
    private void loadCurrentAt(long posMs, boolean hold) {
        if (current == null) return;
        if (attachMode != ATTACH_REPLAY) attachMode = ATTACH_KEEP;
        pendingSeekMs = Math.max(0, posMs);
        pendingSeekTrackId = current.id;
        holdAfterPrepare = hold;
        ensurePlayer();
        restarting = false;
        resetPlayer();
        prepared = false;
        preparing = true;
        playing = false;
        try {
            setDataSourceFor(mp, current);
            mp.prepareAsync();
        } catch (Exception e) {
            preparing = false;
            holdAfterPrepare = false;
            PassDiagLog.log(this, "LOAD_FAIL ex=" + e.getClass().getSimpleName());
        }
        updateNotification();
        notifyState();
    }

    /** 声音从哪儿出（只记类别，不记设备名）：倍速收不收得下与它有关 */
    private String outputKind() {
        try {
            if (Build.VERSION.SDK_INT >= 28 && mp != null) {
                AudioDeviceInfo d = mp.getRoutedDevice();
                if (d != null) return outputKind(d.getType());
            }
        } catch (Exception ignored) {
        }
        return "?";
    }

    private static String outputKind(int type) {
        switch (type) {
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER: return "speaker";
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO: return "bluetooth";
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:
            case AudioDeviceInfo.TYPE_USB_HEADSET: return "wired";
            default: return "type" + type;
        }
    }

    /** 换了出声设备：每种输出收得下的倍速不同，忘掉旧上限，下次起播按用户选的重试 */
    private final AudioDeviceCallback deviceCallback = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
            starter.forgetLimit();
            noteStarter.forgetLimit();
        }

        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
            starter.forgetLimit();
            noteStarter.forgetLimit();
        }
    };

    /**
     * 整轨自然播完。记账在最前面，而且只做一次；念注最多押后「接下来播哪」。
     * 用户在念注时暂停、切章或进程被杀，已经记下的这一遍不会被撤掉。
     */
    private void handleTrackCompletion() {
        if (!chapterSuspended) {
            // v1.46.1：章事件被扣的可疑现场留痕——从章身听进来、已进章尾区，
            // 整轨播完却没产生章事件，只可能是末句门没放行（或判定状态异常）；
            // 以前这种情况静默消失，现在把门的状态记进诊断流水供定案。
            PassMonitor.Snapshot before = passMonitor.snapshot();
            java.util.List<PassMonitor.Event> ev = passMonitor.onTrackEnded();
            boolean hasChapter = false;
            for (PassMonitor.Event e : ev) if (e.chapter) hasChapter = true;
            if (!hasChapter && before.chapter >= 0 && before.armed && before.tail
                    && !before.chapterEmitted) {
                PassDiagLog.log(this, "CHAPTER_SUSPECT chapter=" + before.chapter
                        + " lsKnown=" + before.lsKnown + " lsPlayed=" + before.lsPlayed);
            }
            commitPass(ev);
        } else {
            PassDiagLog.log(this, "TRACK_END suspended=recite (chapter not counted by design)");
            commitPass(trackOnlyEnd());
        }
        if (current != null) {
            current.positionMs = 0;
            store.saveTracks();
        }
        if (tryNoteCueAtTrackEnd()) return;
        navigateAfterTrackEnd();
    }

    /** 识读会话里整轨结束：不补章（不是在听），曲目一遍仍按原口径记。 */
    private java.util.List<PassMonitor.Event> trackOnlyEnd() {
        java.util.List<PassMonitor.Event> all = passMonitor.onTrackEnded();
        java.util.List<PassMonitor.Event> tracks = new java.util.ArrayList<>();
        for (PassMonitor.Event e : all) if (!e.chapter) tracks.add(e);
        return tracks;
    }

    /**
     * 单章循环、多章曲目，末章是随整轨一起播完的：回末章章首，与章采样抓到章尾时同一去向。
     * 采样抓不抓得到只看末章之后剩的那点尾巴够不够一拍（250ms×倍速）：《大学》原声剩 340ms，
     * 1 倍总能抓到，8 倍六次里五次抓不到——旧版那时会从整本开头放起。
     */
    private boolean wrapChapterAfterTrackEnd() {
        if (current == null || chEnds.length < 2 || CompletionPolicy.chapterBoundary(
                loopEnabled, loopScopeChapter, chapterPlayback)
                != CompletionPolicy.ChapterAction.WRAP_CHAPTER) return false;
        int idx = chEnds.length - 1;
        while (idx > 0 && chEnds[idx] <= chStarts[idx]) idx--; // 无时间轴的占位章
        long start = chStarts[idx];
        current.positionMs = start;
        passMonitor.rewindTo(idx, start); // 回绕是明确的下一遍（账在播完时已记）
        persistPass();
        resyncNoteCues(start);
        loadCurrentAt(start, false);
        return true;
    }

    /** 整轨结束之后的去向（章级播放 / 循环 / 接下一首）。调用前遍数已经落账。 */
    private void navigateAfterTrackEnd() {
        if (advanceList() != LIST_OFF) {
            updateNotification();
            notifyState();
            return;
        }
        if (wrapChapterAfterTrackEnd()) return;
        if (chapterPlayback) {
            CompletionPolicy.ChapterAction act = CompletionPolicy.chapterBoundary(
                    loopEnabled, loopScopeChapter, true);
            if (act == CompletionPolicy.ChapterAction.WRAP_CHAPTER) {
                chapterPlayback = true; // replayFromStart 内部 playTrack 会按标记保住章态
                cpSetupArmed = true;
                attachMode = ATTACH_REPLAY;
                replayFromStart();
            } else {
                playing = false;
                chapterPlayback = false;
            }
            updateNotification();
            notifyState();
            return;
        }
        // v1.20.7：播完去向统一走 CompletionPolicy（与跟读 finishFollowPass
        // 同一判定）：循环开→计数后从头重播；循环关→自动接可接的下一本
        // （v1.14.1 口径，接不上才停）。计数已在上方完成，不与去向互相牺牲。
        replayRetryUsed = false;
        if (loopEnabled) {
            // v1.26.0：循环开走 loopTarget 整本口径（单章范围回本曲、整书范围
            // 接本书下一曲、书末回书首、单曲目书回本曲）；计数已在上方完成
            Track nextInBook = nextTrackInBook();
            switch (CompletionPolicy.loopTarget(loopScopeChapter, nextInBook != null, currentBookMultiTrack())) {
                case NEXT_IN_BOOK:
                    // v1.37.0：跨篇先过推进门（阅读页开着时弹框裁决）
                    if (!gateAdvance(ADV_NEXT_TRACK, nextInBook, -1)) playTrack(nextInBook);
                    break;
                case FIRST_OF_BOOK: {
                    Track first = firstTrackOfBook();
                    if (first != null) {
                        if (!gateAdvance(ADV_FIRST_TRACK, first, -1)) playTrack(first);
                    }
                    else replayFromStart();
                    break;
                }
                default: // RESTART_SELF
                    replayFromStart();
                    break;
            }
        } else {
            Track nextPlayable = nextPlayableTrack();
            switch (CompletionPolicy.decide(loopEnabled, nextPlayable != null)) {
                case ADVANCE: {
                    // v1.37.0：接播目标就在本书内（论语下一篇）才算「下一章」过门；
                    // 跨书接播照旧直行（阅读页是本书的页，不替别书弹框）
                    Track nib = nextTrackInBook();
                    if (nib != null && nib.id.equals(nextPlayable.id)) {
                        if (!gateAdvance(ADV_NEXT_TRACK, nib, -1)) advanceToNextTrack();
                    } else {
                        advanceToNextTrack();
                    }
                    break;
                }
                case STOP:
                    playing = false;
                    break;
                default: // RESTART
                    replayFromStart();
                    break;
            }
        }
        updateNotification();
        notifyState();
    }

    /** 按曲目来源类型设置数据源：file（预置音频）走内部存储绝对路径，content 走 content:// URI；
     *  v1.17.0：双声音曲目已选 AI 朗读时改播 assets 里的 AI 音轨（openFd 偏移直读，
     *  不落盘复制；该 mp3 在 APK 内未压缩存储，构建后已核） */
    private void setDataSourceFor(MediaPlayer p, Track t) throws Exception {
        if (useAiAudio(t)) {
            String bid = ContentRepo.bookIdFor(t);
            AssetFileDescriptor afd = getAssets().openFd(
                    VoicePref.voiceAudioAsset(bid, VoicePref.getVoice(this, bid)));
            try {
                p.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            } finally {
                afd.close();
            }
            return;
        }
        if (t.isFile()) {
            p.setDataSource(t.uri);
        } else {
            p.setDataSource(getApplicationContext(), Uri.parse(t.uri));
        }
    }

    /** v1.17.0 这条曲目当下应播 AI 音轨否：双声音预置曲目且偏好已选 AI
     *  v1.25.0：泛化——偏好为任一 assets 声音（ai / aizz 正音版）都走 assets 音轨 */
    private boolean useAiAudio(Track t) {
        return t != null && VoicePref.appliesTo(this, t)
                && VoicePref.isAssetVoice(
                        VoicePref.getVoice(this, ContentRepo.bookIdFor(t)));
    }

    /** v1.25.0 这条曲目当下应播的 assets 声音（非 assets 声音返回 orig） */
    private String assetVoiceFor(Track t) {
        if (!useAiAudio(t)) return VoicePref.VOICE_ORIG;
        return VoicePref.getVoice(this, ContentRepo.bookIdFor(t));
    }

    /** v1.17.0 当前播放口径的总时长：播 AI 音轨时是 AI 书的基准时长，
     *  其余即曲目自身时长。进度条/会话元数据/seek 钳制都用它，别用错轴 */
    public long effDurationMs() {
        if (current == null) return 0;
        if (useAiAudio(current)) {
            ContentRepo.Book b = ContentRepo.loadVoice(this, ContentRepo.bookIdFor(current),
                    assetVoiceFor(current));
            if (b != null && b.audioDurationMs > 0) return b.audioDurationMs;
        }
        return current.durationMs;
    }

    /**
     * v1.17.0 切换某本书的朗读声音（选声页/设置页调用）：写偏好；若正装载的正是
     * 这本书的预置曲目且声音有变——按句把当前位置映射到新时间轴、换音轨重载，
     * 保持原播放/暂停态；跟读段轴作废重建（新轴由 bookForTrack 按新偏好生成）。
     * 服务没在播这本书时只写偏好，下次播放自然生效。
     */
    public void switchVoice(String bookId, String voice) {
        if (bookId == null || voice == null) return;
        VoicePref.setVoice(this, bookId, voice);
        if (current == null || !bookId.equals(ContentRepo.bookIdFor(current))
                || !VoicePref.appliesTo(this, current)) return;
        if (voice.equals(activeVoice)) return;
        Track t = current;
        ContentRepo.Book oldBook = ContentRepo.bookForVoice(this, t, activeVoice);
        ContentRepo.Book newBook = ContentRepo.bookForVoice(this, t, voice);
        long newPos = ContentRepo.mapPosition(oldBook, newBook, currentPosition());
        boolean wasPlaying = playing;
        activeVoice = voice;
        VoicePref.setPosVoice(this, bookId, voice);
        current.positionMs = newPos;
        attachMode = ATTACH_KEEP; // 同一遍换时间轴，不新开一遍（loadCurrentAt 同口径）
        // 跟读段轴失效（保留开关态），状态机下个 tick 按新时间轴重建并接上
        foTrackId = null;
        foStart = null;
        foEnd = null;
        foStop = null;
        foFirst = null;
        foLast = null;
        foStartU16 = null;
        foEndU16 = null;
        followPhase = FOLLOW_IDLE;
        followIndex = -1;
        followGapPaused = false;
        followFinishGuard = false;
        // v1.31.0：念注触发表同理失效（新时间轴重建）＋中止正在念的注
        cancelNoteCue();
        ncTrackId = null;
        ncCues = null;
        loadCurrentAt(newPos, !wasPlaying);
        store.saveTracks();
    }

    /** v1.20.7：播完重播的一次性兜底标记——重播装载失败时只许再走一次完整
     *  playTrack 装载，防失败重试成死循环；每次播完判定前与切歌时清零 */
    private boolean replayRetryUsed = false;

    /** 播完一遍后的重播：reset → 重设唤醒/属性 → setDataSource → prepareAsync，
     *  后续 start 统一在 onPrepared 里完成（取焦点＋重应用倍速），路径明确、无竞速。
     *  v1.20.7 加固：旧版 catch 把异常全吞——装载一失败就无声无息停在结尾，
     *  界面还照旧显示在播。现失败时兜底走一次 playTrack(current) 的完整装载
     *  路径（此刻 prepared 已置假、不会走同曲早退分支）；再失败才如实停下，
     *  调用方的 notifyState 会把状态落回暂停，不假装还在播。 */
    private void replayFromStart() {
        if (current == null) return;
        attachMode = ATTACH_REPLAY;
        ensurePlayer();
        restarting = true;
        prepared = false;
        preparing = true;
        playing = false;
        current.positionMs = 0; // 起播以它为准，不能留着上一遍的停点
        try {
            resetPlayer();
            setDataSourceFor(mp, current);
            mp.prepareAsync();
        } catch (Exception e) {
            restarting = false;
            preparing = false;
            if (!replayRetryUsed) {
                replayRetryUsed = true;
                playTrack(current);
            }
        }
    }

    public void playTrack(Track t) {
        if (t == null) return;
        stopReadAloud(); // 导入阅读器第 4 步：装载音频即卸下朗读源（一次一个源）
        clearPendingAdvance(); // v1.37.0：手动切曲作废待裁决的推进门
        // 全局上次位置改记本次装载的实际起点（与 LoadStartPolicy 同口径）：
        // 显式指定用其值、冷启恢复用存量、同曲续播用现值，其余一律 0——
        // 不再把目标曲目的旧存量位置写进来冒充「上次停点」
        long startPos;
        if (pendingSeekMs >= 0 && t.id.equals(pendingSeekTrackId)) {
            startPos = pendingSeekMs;
        } else if (resumeSavedOnLoad && t.id.equals(resumeSavedTrackId)) {
            startPos = t.positionMs;
        } else if (current != null && current.id.equals(t.id) && prepared) {
            startPos = t.positionMs;
        } else {
            startPos = 0;
        }
        // v1.37.0 上次位置（第 3 步按书存量）：续播（按书续播/冷启恢复/同曲重装）
        // 保留本书记录里的句；从头、点句、章级、连播起新记录
        boolean resumed = (resumeSavedOnLoad && t.id.equals(resumeSavedTrackId))
                || (current != null && current.id.equals(t.id) && prepared);
        BookPosition.startTrack(this, t, startPos, resumed);
        if (!cpSetupArmed) chapterPlayback = false; // v1.21.0：普通播放退出章级播放态
        replayRetryUsed = false; // v1.20.7：新装载起，播完重播的兜底次数重新计
        // v1.17.0 首播选声门：双声音书尚未选过 → 任何入口都先拉选声页，
        // 选定后由选声页重新发起播放，本次不装载、不出声（不许绕过）
        if (VoicePref.needsChoice(this, t)) {
            VoiceChoiceActivity.openForPlay(this, t, -1);
            return;
        }
        if (current != null && current.id.equals(t.id) && prepared) {
            if (!playing) startMain();
            updateNotification();
            notifyState();
            return;
        }
        // 切到别的音频：已经听进章尾的那一章在这里补记，听到一半的不记
        if (current != null && !current.id.equals(t.id)) commitPass(passMonitor.onLeave());
        // 切换音频前，先保存旧音频的位置
        saveCurrentPosition();
        attachMode = ATTACH_NEW;
        ensurePlayer();
        restarting = false;
        resetPlayer();
        prepared = false;
        preparing = true;
        current = t;
        playing = false;
        positionCheckpoint.reset(); // v1.40.0：新曲目从零开始计周期落盘基线
        // v1.17.0：本次装载的声音定下来（数据源与 onPrepared 的位置对账都看它）
        activeVoice = assetVoiceFor(t);
        // v1.40.0：默认 false（照旧装载即播）；冷启动恢复装载经 restoreLoad 置真
        holdAfterPrepare = holdNextPrepare;
        holdNextPrepare = false;
        // v1.4.3：切歌复位跟读（新曲有原文则播起来后自动接上，无原文自动关）
        resetFollowForNewTrack();
        // v1.31.0：切歌中止正在念的注、作废旧曲触发表（新曲装载后 watcher 按需重建）
        cancelNoteCue();
        ncTrackId = null;
        ncCues = null;
        try {
            setDataSourceFor(mp, t);
            mp.prepareAsync();
        } catch (Exception e) {
            preparing = false;
        }
        updateNotification();
        notifyState();
    }

    /**
     * v1.40.0 冷启动恢复装载：把上次的曲目装回播放器、停在上次位置待播，不出声
     * （复用切声的 holdAfterPrepare 机制，经 holdNextPrepare 传递，playTrack 的
     * 默认行为不变）。只在服务里没有当前曲目时可用；需先选声的书跳过——冷启动
     * 不弹窗打扰，留待用户自己点播。装载确实发起才返回 true。
     */
    public boolean restoreLoad(Track t, long posMs) {
        if (t == null || current != null) return false;
        if (VoicePref.needsChoice(this, t)) return false;
        // 恢复位置由 BookPosition 显式传入并预置：onPrepared 的切声对账映射
        // 与 LoadStartPolicy 的恢复路读的都是这一份（全局唯一存量）
        t.positionMs = Math.max(0, posMs);
        resumeSavedOnLoad = true;
        resumeSavedTrackId = t.id;
        holdNextPrepare = true;
        playTrack(t);
        if (current != t) {
            holdNextPrepare = false;
            resumeSavedOnLoad = false;
            resumeSavedTrackId = null;
            return false;
        }
        return true;
    }

    /**
     * v1.40.0：服务冷启走与首页/阅读页同一份上次位置（BookPosition 最近一本）恢复——
     * 把上次曲目装回待播，播放条与通知不再是「未在播放」的空白。
     * 曲目已不在书库时不装载（首页恢复定位会明示并回落书架）。
     */
    private void restoreLastTrackOnColdStart() {
        if (current != null) return;
        BookPositionTable.Rec d = BookPosition.recentAudio(this);
        if (d == null || d.trackId == null || d.trackId.length() == 0) return;
        Track t = store.findTrack(d.trackId);
        if (t == null) return;
        restoreLoad(t, d.posMs);
    }

    /**
     * 导入阅读器第 3 步「每部书一个读到哪了」（DESIGN §2.5/§3.6）：用户点播一条音频
     * （首页行、整组/整本播放、阅读页播放钮、选声后起播）时，若本书位置正是这条
     * 音频产生的，就从那里续播——复用冷启恢复的同一条路（resumeSavedOnLoad →
     * LoadStartPolicy 恢复路：切声对账、近结尾回落从头都照旧）。
     * 连播进下一曲、skip、章级/点句播放不走这里，仍按 LoadStartPolicy 从头或按显式位置。
     */
    public void playFromUser(Track t) {
        if (t == null) return;
        boolean already = current != null && current.id.equals(t.id) && prepared;
        BookPositionTable.Rec r = already ? null : BookPosition.forTrack(this, t);
        if (r == null || r.posMs <= 0) {
            playTrack(t);
            return;
        }
        t.positionMs = r.posMs;
        resumeSavedOnLoad = true;
        resumeSavedTrackId = t.id;
        playTrack(t);
        if (current != t) {
            // 未真正装载（如先去选声）：撤掉续播标记，不留给之后的装载误用
            resumeSavedOnLoad = false;
            resumeSavedTrackId = null;
        }
    }

    /**
     * v1.4 阅读页点句播放：从指定位置播某曲目。
     * 已在播同一首且已 prepare → 直接 seek 并确保播放中；否则记下 pendingSeek，走 playTrack
     * 的全量准备路径，onPrepared 里跳到该位置（不被「上次听到」位置覆盖）。
     */
    public void playTrackAt(Track t, long posMs) {
        if (t == null) return;
        // v1.17.0 首播选声门（点句起读同理）：未选过先去选声页，选定后按原句位续播
        if (VoicePref.needsChoice(this, t)) {
            VoiceChoiceActivity.openForPlay(this, t, posMs);
            return;
        }
        if (current != null && current.id.equals(t.id) && prepared) {
            if (mp != null) {
                if (!cpSetupArmed) chapterPlayback = false; // v1.21.0 点句起读退出章级播放态
                seekToPosition(posMs);
                if (!playing) startMain();
                updateNotification();
                notifyState();
            }
            return;
        }
        pendingSeekMs = Math.max(0, posMs);
        pendingSeekTrackId = t.id;
        playTrack(t);
    }

    public void pause() {
        if (readAloudActive()) {
            readAloud.pause();
            feedReadAloud(readAloudFeed.onProgress(readAloud.currentFlat(),
                    readAloud.currentFrac(), false));
            updateNotification();
            notifyState();
            return;
        }
        if (pendingAdvanceKind != ADV_NONE) {
            // v1.37.0：推进门待裁决时点暂停＝「暂停于此」
            holdChapterAdvance();
            return;
        }
        if (noteState != NOTE_IDLE) {
            // 念注中点暂停＝中止本条注、不去自动跳下一首。已经记下的那一遍不撤回。
            cancelNoteCue();
            updateNotification();
            notifyState();
            return;
        }
        if (followPhase == FOLLOW_GAP) {
            // v1.4.3：gap 中点暂停＝真暂停，取消倒计时（播放器本就停着），
            // 停在 gap 等用户点播放直接进下一句
            followGapPaused = true;
            updateNotification();
            notifyState();
            return;
        }
        pausePlayer();
    }

    /** 真正暂停播放器（用户暂停与跟读状态机内部暂停共用，本身不带跟读语义） */
    private void pausePlayer() {
        if (mp != null && prepared && playing) {
            pauseMain();
            playing = false;
        }
        saveCurrentPosition();
        persistPass();
        updateNotification();
        notifyState();
    }

    public void resume() {
        if (readAloudActive()) {
            requestFocus();
            readAloud.resume();
            updateNotification();
            notifyState();
            return;
        }
        if (current == null) return;
        if (pendingAdvanceKind != ADV_NONE) {
            // v1.37.0：推进门待裁决时点播放＝确认跳转
            confirmChapterAdvance();
            return;
        }
        if (noteState == NOTE_SPEAKING) {
            // v1.31.0：念注中点播放＝跳过本条注，按触发时记下的去向续行
            concludeNote();
            return;
        }
        if (noteState == NOTE_LEADIN) {
            // v1.31.0：前导中点播放：音频已就绪立即开念，未就绪跳过本条
            if (noteAudioReady) {
                noteLeadInEndsAt = 0;
                beginNotePlayback();
            } else {
                concludeNote();
            }
            return;
        }
        if (followPhase == FOLLOW_GAP) {
            // v1.4.3：gap 中点播放＝跳过等待，立即从下一句开头继续
            advanceFollowSentence();
            return;
        }
        if (mp != null && prepared && !playing) {
            startMain();
            updateNotification();
            notifyState();
        } else if (!prepared && !preparing) {
            // 出过错的曲目从停下的地方接着放。旧版走 playTrack，会从头放并把上次位置写成 0
            loadCurrentAt(current.positionMs, false);
        }
    }

    /**
     * v1.37.0 会话级播放状态（单一出处）：正文在播，或念注在途且触发时正文
     * 在播，或跟读句间停顿中且未被用户暂停——对用户都是「正在播放」。
     * UI（阅读页底栏、主页播放条/卡片、悬浮窗图标、MediaSession）一律读它，
     * 不再直读 playing：playing 只表示正文播放器本身的态，念注/gap 期间它
     * 为 false 是内部实现，不是用户眼里的暂停。焦点被抢的真暂停走
     * pausePlayer（playing=false 且无念注/gap 在途），会话态自然为假、
     * 照常翻暂停态，pausedByFocusLoss 口径不变。
     */
    public boolean isSessionPlaying() {
        if (playing || readAloudPlaying()) return true;
        if (noteState != NOTE_IDLE && noteWasPlaying) return true;
        return followPhase == FOLLOW_GAP && !followGapPaused;
    }

    public void toggle() {
        if (isSessionPlaying()) pause();
        else resume();
    }

    public void stopAll() {
        listRun = null;
        stopReadAloud(); // 导入阅读器第 4 步：朗读源一并停（切走补记口径同音频）
        releaseAudioSource();
        abandonFocus();
        stopForeground(true);
        stopSelf();
        notifyState();
    }

    /**
     * 卸下音频源（停止、或切到朗读源时共用；一次只有一个源在出声）：
     * 先问 PassMonitor 切走补记、摘念注、落盘位置，再释放播放器、清当前曲目。
     * 焦点、前台与服务存续由调用方决定。
     */
    private void releaseAudioSource() {
        clearPendingAdvance(); // v1.37.0
        commitPass(passMonitor.onLeave());
        cancelNoteCue(); // v1.31.0：停止时先把念注播放器摘掉，别留孤儿声音
        saveCurrentPosition();
        playing = false;
        prepared = false;
        preparing = false;
        restarting = false;
        starter.onLoad();
        boundaryEcho.clear();
        // v1.4.3：停止播放只复位跟读阶段，开关态保留（下次开播仍可跟读）
        followPhase = FOLLOW_IDLE;
        followIndex = -1;
        followGapPaused = false;
        if (mp != null) {
            try {
                mp.stop();
            } catch (Exception ignored) {
            }
            mp.release();
            mp = null;
        }
        current = null;
    }

    /** 拖动进度条 seek 到绝对位置：clamp 到 [0, 时长-1]，拖到末尾不触发计遍（只有自然播完才计） */
    public void seekToPosition(long posMs) {
        if (mp == null || !prepared || current == null) return;
        long dur = effDurationMs() > 0 ? effDurationMs() : Long.MAX_VALUE;
        long target = Math.max(0, Math.min(posMs, dur == Long.MAX_VALUE ? posMs : dur - 1));
        try {
            mp.seekTo((int) target);
            current.positionMs = target;
            lastGoodPos = target;
            boundaryEcho.clear();
            starter.onSeek(target, SystemClock.uptimeMillis());
            passMonitor.onSeek(target);
            persistPass();
            store.saveTracks();
            if (listener != null) listener.onProgress(current.id, target, effDurationMs());
            syncSession();
            // v1.4.3：跟读中 seek 后按落点重新同步当前句（gap 中的 seek 亦取消等待）
            resyncFollowAfterSeek(target);
            // v1.31.0：念注中 seek＝中止本条注（按触发前播停态决定是否接上
            // 正文）；未在念注时只按落点重定指针（身后不补念、身前重新待发）
            if (noteState != NOTE_IDLE) {
                boolean wp = noteWasPlaying;
                cancelNoteCue();
                if (wp && !playing) resumeMainAfterNote();
            }
            resyncNoteCues(target);
        } catch (Exception ignored) {
        }
    }

    /** 快进/后退（±15 秒）：相对当前进度 seek，同样 clamp 且末尾留 1ms，不计遍 */
    public void seekRelative(long deltaMs) {
        if (mp == null || !prepared || current == null) return;
        try {
            seekToPosition(mp.getCurrentPosition() + deltaMs);
        } catch (Exception ignored) {
        }
    }

    /** 外部（首页手动 +/−、设置页改名/改数）改了记录或标题后，刷新通知与 MediaSession 统计 */
    public void refreshStats() {
        updateNotification();
        notifyState();
    }

    public void setSpeed(float s) {
        store.speed = s;
        store.saveSettings();
        starter.forgetLimit(); // 用户重新选了速度：之前退过的档不作数，按新选的再试
        noteStarter.forgetLimit();
        if (readAloudActive()) readAloud.setSpeed(s); // 朗读源：下一句起按新速合成
        if (starter.isWarming()) {
            starter.changeSpeed(s); // 正在静音找速度：按新选的重开
            return;
        }
        // v1.20.2：播放中改速走内部重启（暂停→定速→回原位→重播），治中途改
        // PlaybackParams 的毛刺（用户真机定位：暂停后以同样速度重播则干净，
        // 素材高频丰富只是让毛刺更明显）。暂停/未就绪时 SpeedRestarter 只放行
        // 记录参数——起播走 startMain，那时再定速。
        // 重播有没有真正起来由 watchMain 盯：一直不走就按出错处理，不假装还在播。
        if (speedRestarter.onSpeedChanged(speedOps)) watchMain(current.positionMs);
    }

    public float getSpeed() {
        return store.speed;
    }

    /** v1.33.0 自定义滑杆拖动预览：只改播放参数与 store.speed 现行值，不落盘、
     *  不走改速内部重启（拖动中逐格重启会抖）；松手定版由 setSpeed 正式提交
     *  （落盘＋内部重启的干净改速）。跟读判定等一律读 playingSpeed() 现行值，
     *  拖动中自然跟随，无需额外同步 */
    public void applySpeedLive(float s) {
        store.speed = s;
        if (readAloudActive()) readAloud.setSpeed(s);
        // 只在真的在播时预览：暂停中给播放器设倍速等于开播（官方文档），会自己响起来。
        // 拖动中收不下就先不变，松手定版时再逐档退并提示
        if (mp != null && prepared && playing && !mpEnded && !starter.isWarming()) {
            starter.forgetLimit();
            liveOps.applySpeed(s);
        }
    }

    private final PlayerOps liveOps = new PlayerOps() {
        @Override
        MediaPlayer player() {
            return mp;
        }
    };

    // v1.20.2 改速内部重启的播放器落地（编排在纯逻辑类 SpeedRestarter）：
    // 全程只碰播放器原语——不翻转 playing 字段、不走 pausePlayer/resume 的
    // 语义包装，对通知、悬浮窗、ReaderActivity 轮询而言播放从未中断；
    // 跟随当前句锚点（位置原样恢复）、暂停语义、跟读状态机均不受扰动。
    private final SpeedRestarter speedRestarter = new SpeedRestarter();
    private final SpeedRestarter.Ops speedOps = new SpeedRestarter.Ops() {
        @Override
        public boolean isPrepared() {
            return mp != null && prepared;
        }

        @Override
        public boolean isPlaying() {
            return playing;
        }

        @Override
        public long positionMs() {
            try {
                return mp.getCurrentPosition();
            } catch (Exception e) {
                return current != null ? current.positionMs : 0;
            }
        }

        @Override
        public void pauseRaw() {
            try {
                mp.pause();
            } catch (Exception ignored) {
            }
        }

        @Override
        public void applyParams() {
            starter.changeSpeed(store.speed);
        }

        @Override
        public void seekBackTo(long posMs) {
            // SEEK_CLOSEST_SYNC（minSdk 26 起可用）取最近同步帧回原位：
            // MP3 帧长约 26ms，偏差在一帧内、同句无跳感
            try {
                mp.seekTo(posMs, MediaPlayer.SEEK_CLOSEST_SYNC);
                if (current != null) current.positionMs = posMs;
            } catch (Exception ignored) {
            }
        }

        @Override
        public void startRaw() {
            try {
                mp.start();
            } catch (Exception ignored) {
            }
        }
    };

    /** v1.20.2：改速内部重启进行中（供 ReaderActivity 的 FollowGate 边沿检测隔离判定） */
    public boolean isSpeedRestarting() {
        return speedRestarter.isRestarting();
    }

    private void saveCurrentPosition() {
        if (mp != null && prepared && current != null) {
            try {
                // 播完之后播放器读数是末尾、预热中是静音那一小段，都不是待播位置
                if (!mpEnded && !starter.isWarming()) current.positionMs = mp.getCurrentPosition();
                store.saveTracks();
                // v1.37.0 上次位置：进度随暂停/切曲落盘（只更新曲目+进度，
                // 书/篇/句由阅读页维护）
                BookPosition.touchTrack(this, current, current.positionMs);
                // v1.40.0：一切落盘都经此处，顺手对齐周期落盘的节流基线
                positionCheckpoint.markSaved(current.positionMs, System.currentTimeMillis());
            } catch (Exception ignored) {
            }
        }
    }

    public long currentPosition() {
        if (mp != null && prepared) {
            try {
                return mp.getCurrentPosition();
            } catch (Exception ignored) {
            }
        }
        return current != null ? current.positionMs : 0;
    }

    // ---------- 导入阅读器第 4 步：朗读源（DESIGN §3.4 播放源抽象） ----------
    //
    // 服务里两种播放源：音频源（MediaPlayer，坐标毫秒，即上面的全部既有路径）与
    // 朗读源（ReadAloudSource，Kokoro 逐句合成，坐标句序号）。一次只有一个源在出声：
    // 起读文档先卸下音频源（releaseAudioSource，切走补记照旧），装载音频先卸下朗读源。
    // 播停、停止、上一首/下一首、倍速、音频焦点、通知与 MediaSession 都按「当前源」分派。
    // 朗读源的位置写同一个 BookPosition（单写组件），判定喂同一套 PassMonitor 逻辑
    // （ReadAloudPassFeed 只换坐标）。第 5 步起判定事件经 feedReadAloud 走 PassCounter
    // 章分支正式入账（不进 records.json，拍板 A）。

    private ReadAloudSource readAloud;
    private ReadAloudPassFeed readAloudFeed;
    /** 朗读中的文档伪曲目（只在内存，contentId＝ud_ id） */
    private Track readAloudTrack;
    private int readAloudChapter = -1;

    private final Runnable readAloudTicker = new Runnable() {
        @Override
        public void run() {
            if (!readAloudActive()) return;
            feedReadAloud(readAloudFeed.onProgress(readAloud.currentFlat(),
                    readAloud.currentFrac(), readAloud.isPlaying()));
            handler.postDelayed(this, 250);
        }
    };

    private final ReadAloudSource.Listener readAloudListener = new ReadAloudSource.Listener() {
        @Override
        public void onSentenceStart(int flat) {
            if (!readAloudActive()) return;
            feedReadAloud(readAloudFeed.onProgress(flat, 0, readAloud.isPlaying()));
            ContentRepo.Book b = readAloud.book();
            int ch = readAloud.coord().chapterOf(flat);
            // 位置单写组件：朗读到哪一句就记到哪一句（DESIGN §3.6：朗读源只有句，正好统一）
            BookPosition.updateReader(PlayerService.this, readAloudTrack, b, ch, flat);
            if (ch != readAloudChapter) {
                readAloudChapter = ch;
                updateNotification(); // 副文本显示当前章
            }
            notifyState();
        }

        @Override
        public void onSentenceDone(int flat, int next) {
            if (readAloudFeed == null) return;
            feedReadAloud(readAloudFeed.onSentenceDone(flat, next));
            if (next < 0) {
                // 书末读完（循环关）：末章事件已在上面喂出落账，此处把本书位置写回
                // 开头（第 5 步，拍板 C 的整本读完口径）。整书循环的回绕走 feed 的
                // next<=flat 分支、位置由回绕后首句的 onSentenceStart 自然写回 0，
                // 不在这里重复写——回开头只此一处。
                if (readAloudTrack != null && readAloud != null) {
                    ContentRepo.Book b = readAloud.book();
                    if (b != null) {
                        BookPosition.updateReader(PlayerService.this, readAloudTrack, b, 0, 0);
                    }
                }
                stopReadAloudQuiet();
                abandonFocus();
                updateNotification();
                notifyState();
            }
        }

        @Override
        public void onError(String message) {
            Toast.makeText(PlayerService.this, message, Toast.LENGTH_LONG).show();
            stopReadAloud();
            abandonFocus();
            updateNotification();
            notifyState();
        }
    };

    /** 起读一份导入文档：startFlat 为局部句号；同一份正在读则跳到该句 */
    public void playDoc(String bookId, int startFlat) {
        Track pt = bookId == null ? null : DocStore.get(this).pseudoTrack(bookId);
        if (pt == null) {
            Toast.makeText(this, "这份文档已删除", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!TtsModelStore.isReady(this)) {
            Toast.makeText(this, "朗读要用本地语音模型：请先在「设置」里下载", Toast.LENGTH_LONG).show();
            return;
        }
        if (readAloudActive() && bookId.equals(readAloudFeed.bookId())) {
            readAloudJump(startFlat);
            if (!readAloud.isPlaying()) resume();
            return;
        }
        ContentRepo.Book b = ContentRepo.bookForTrack(this, pt);
        if (b == null || b.flat.isEmpty()) {
            Toast.makeText(this, "这份文档打不开了", Toast.LENGTH_SHORT).show();
            return;
        }
        stopReadAloud();
        if (current != null) releaseAudioSource(); // 一次一个源：音频切走补记照旧
        requestFocus();
        readAloudTrack = pt;
        readAloudChapter = -1;
        readAloudFeed = new ReadAloudPassFeed();
        readAloudFeed.setSession(passMonitor.sessionId());
        readAloud = new ReadAloudSource(this, b, readAloudListener);
        readAloudFeed.load(bookId, readAloud.coord());
        readAloud.start(startFlat, store.speed);
        handler.removeCallbacks(readAloudTicker);
        handler.postDelayed(readAloudTicker, 250);
        updateNotification();
        notifyState();
    }

    /** 朗读中跳到某句（阅读页点句） */
    public void readAloudJump(int flat) {
        if (!readAloudActive()) return;
        readAloudFeed.onJump(flat);
        readAloud.jumpTo(flat);
    }

    private void readAloudJumpChapter(int dir) {
        int target = ReadAloudCursor.jumpChapter(readAloud.coord(), readAloud.currentFlat(), dir);
        if (target >= 0) readAloudJump(target);
    }

    public boolean readAloudActive() {
        return readAloud != null && readAloud.isActive() && readAloudFeed != null
                && readAloudTrack != null;
    }

    public boolean readAloudPlaying() {
        return readAloudActive() && readAloud.isPlaying();
    }

    /** 正在朗读的文档 bookId；没有返回 null（阅读页据此决定跟随高亮） */
    public String readAloudBookId() {
        return readAloudActive() ? readAloudFeed.bookId() : null;
    }

    /** 正在读的句（局部句号）；没有返回 -1 */
    public int readAloudFlat() {
        return readAloudActive() ? readAloud.currentFlat() : -1;
    }

    private String readAloudLine() {
        if (!readAloudActive()) return "";
        ContentRepo.Book b = readAloud.book();
        int ch = readAloud.coord().chapterOf(readAloud.currentFlat());
        String t = ch >= 0 && ch < b.chapters.size() ? b.chapters.get(ch).title : "";
        return "朗读 · " + (t == null ? "" : t);
    }

    /** 正在朗读的文档名（首页播放栏用）；没有在读返回空串 */
    public String readAloudTitle() {
        return readAloudActive() && readAloudTrack.title != null ? readAloudTrack.title : "";
    }

    /** 朗读状态行「朗读 · 当前章」（首页播放栏用，与通知副文本同口径） */
    public String readAloudStatusLine() {
        return readAloudLine();
    }

    /**
     * 删除文档时的联动（第 5 步）：删的正是朗读中的那本时，先按切走口径停掉朗读源
     * （已读进章尾区的章照常补记，账不随书删——删书不删账），免得源还攥着已删的正文。
     */
    public void stopReadAloudIfBook(String bookId) {
        if (bookId == null || !readAloudActive()) return;
        if (!bookId.equals(readAloudFeed.bookId())) return;
        stopReadAloud();
        abandonFocus();
        updateNotification();
        notifyState();
    }

    /** 停朗读源：切走补记口径同音频（已读进章尾区的那一章补记，走 feedReadAloud 入账） */
    private void stopReadAloud() {
        if (readAloudFeed != null) feedReadAloud(readAloudFeed.onLeave());
        stopReadAloudQuiet();
    }

    private void stopReadAloudQuiet() {
        handler.removeCallbacks(readAloudTicker);
        if (readAloud != null) readAloud.stop();
        readAloud = null;
        readAloudFeed = null;
        readAloudTrack = null;
        readAloudChapter = -1;
    }

    /**
     * 朗读源的判定事件出口（第 5 步接通）：与音频源的 commitPass 同一条路——
     * 事件逐条留痕后经 PassCounter 唯一入口落账。朗读事件全是章事件（chapter=true、
     * trackId 空），commit 只走章分支写 chapter_stats，不进 records.json（拍板 A）；
     * 幂等由 dedupKey＋pass_events 去重保证（同遍重触发只入账一次）。
     * 朗读源的监视快照不落盘：进程被杀时未读完的那一章不补记（与音频源的
     * settleSavedSession 不对齐，是已知口径，见 PR 说明）。
     */
    private void feedReadAloud(List<PassMonitor.Event> events) {
        if (events == null || events.isEmpty()) return;
        for (PassMonitor.Event e : events) {
            PassDiagLog.log(this, "READALOUD_EVENT book=" + e.bookId + " ch=" + e.chapterIndex
                    + " key=" + e.dedupKey);
        }
        if (passCounter == null) return;
        int n = passCounter.commitAll(events);
        PassDiagLog.log(this, "READALOUD_COMMIT n=" + n + " of " + events.size());
        if (n > 0) {
            if (listener != null) listener.onCountChanged();
            updateNotification();
        }
    }

    // ---------- 通知 ----------
    private Notification buildNotification() {
        String title = current != null ? current.title : "弦歌";
        // 副文本位放当前音频的统计串（今日/昨日/本周/上周/本月），与首页卡片同口径；
        // 每次计数变化、切歌、播放/暂停都会重建通知刷新这串数字
        String text = current == null ? "打开应用选择音频开始播放"
                : store.statsLine(current);
        if (readAloudActive()) {
            // 朗读源：标题是文档名，副文本是「朗读 · 当前章」
            title = readAloudTrack.title;
            text = readAloudLine();
        }
        boolean playing = isSessionPlaying(); // 通知的播停态按会话（含朗读源）
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText(text)
                .setSubText(current != null || readAloudActive() ? text : null)
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                // MediaStyle：下拉面板与锁屏显示标准媒体控件，并与 MediaSession 双向同步
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(session != null ? session.getSessionToken() : null)
                        .setShowActionsInCompactView(0, 1, 2));

        Intent prev = new Intent(this, PlayerService.class).setAction(ACTION_PREV);
        b.addAction(android.R.drawable.ic_media_previous, "上一首",
                PendingIntent.getService(this, 3, prev,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

        Intent toggle = new Intent(this, PlayerService.class).setAction(ACTION_TOGGLE);
        PendingIntent piToggle = PendingIntent.getService(
                this, 1, toggle, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        b.addAction(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                playing ? "暂停" : "播放", piToggle);

        Intent next = new Intent(this, PlayerService.class).setAction(ACTION_NEXT);
        b.addAction(android.R.drawable.ic_media_next, "下一首",
                PendingIntent.getService(this, 4, next,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

        Intent stop = new Intent(this, PlayerService.class).setAction(ACTION_STOP);
        PendingIntent piStop = PendingIntent.getService(
                this, 2, stop, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        b.addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", piStop);
        return b.build();
    }

    private void startForegroundWith(Notification n) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private void updateNotification() {
        syncSession();
        startForegroundWith(buildNotification());
    }

    private void notifyState() {
        if (listener != null) listener.onStateChanged();
    }

    // ---------- 生命周期 ----------
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            switch (intent.getAction()) {
                case ACTION_PLAY_TRACK: {
                    String id = intent.getStringExtra(EXTRA_TRACK_ID);
                    Track t = store.findTrack(id);
                    if (t != null) playFromUser(t);
                    break;
                }
                case ACTION_PLAY_DOC:
                    playDoc(intent.getStringExtra(EXTRA_DOC_ID),
                            intent.getIntExtra(EXTRA_DOC_FLAT, 0));
                    break;
                case ACTION_PLAY_PLAYLIST:
                    playList(intent.getStringExtra(EXTRA_LIST_ID),
                            intent.getIntExtra(EXTRA_LIST_INDEX, -1));
                    break;
                case ACTION_PLAY_CHAPTER: {
                    listRun = null; // 单点某一篇＝退出列表播放
                    String id = intent.getStringExtra(EXTRA_TRACK_ID);
                    Track t = store.findTrack(id);
                    if (t != null) playChapter(t,
                            intent.getStringExtra(EXTRA_CH_BOOK),
                            intent.getIntExtra(EXTRA_CH_INDEX, 0),
                            intent.getLongExtra(EXTRA_CH_START, 0),
                            intent.getLongExtra(EXTRA_CH_END, 0));
                    break;
                }
                case ACTION_PLAY_TRACK_AT: {
                    String id = intent.getStringExtra(EXTRA_TRACK_ID);
                    Track t = store.findTrack(id);
                    if (t != null)
                        playTrackAt(t, intent.getLongExtra(EXTRA_SEEK_POS, 0));
                    break;
                }
                case ACTION_TOGGLE:
                    toggle();
                    break;
                case ACTION_PAUSE:
                    pause();
                    break;
                case ACTION_RESUME:
                    resume();
                    break;
                case ACTION_STOP:
                    stopAll();
                    break;
                case ACTION_PREV:
                    skip(-1);
                    break;
                case ACTION_NEXT:
                    skip(1);
                    break;
                case ACTION_SEEK_TO:
                    seekToPosition(intent.getLongExtra(EXTRA_SEEK_POS, 0));
                    break;
                case ACTION_SEEK_REL:
                    seekRelative(intent.getLongExtra(EXTRA_SEEK_DELTA, 0));
                    break;
                case ACTION_REFRESH_OVERLAY:
                    // v1.10.0：只拉悬浮件，不动播放状态（v1.11.0 起内部按 showWanted 判）
                    if (overlay != null) overlay.tryShow();
                    break;
                case ACTION_HIDE_OVERLAY:
                    // v1.11.0：用户在主页/设置里关掉「悬浮字幕」——只摘窗，不动播放状态
                    if (overlay != null) overlay.hide();
                    break;
                default:
                    break;
            }
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        // v1.10.0：服务销毁先摘悬浮件，别留孤儿窗口
        if (overlay != null) {
            overlay.hide();
            overlay = null;
        }
        handler.removeCallbacks(ticker);
        handler.removeCallbacks(starterTick);
        try {
            if (audioManager != null) audioManager.unregisterAudioDeviceCallback(deviceCallback);
        } catch (Exception ignored) {
        }
        stopMicWatch();
        stopReadAloud();
        persistPass();
        stopFollowLoop();
        stopChapterLoop();
        stopNoteLoop(); // v1.31.0
        cancelNoteCue();
        if (noteEngine != null) {
            try {
                noteEngine.release();
            } catch (Exception ignored) {
            }
        }
        abandonFocus();
        saveCurrentPosition();
        if (mp != null) {
            mp.release();
            mp = null;
        }
        if (session != null) {
            session.setActive(false);
            session.release();
            session = null;
        }
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
