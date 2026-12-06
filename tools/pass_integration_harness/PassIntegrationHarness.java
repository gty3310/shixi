import com.ti.songdu.ChapterTable;
import com.ti.songdu.PassMonitor;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * v1.46.1 遍数集成 harness（Bug 乙取证＋回归）：拿**真实书包**驱动生产代码
 * 「ChapterTable 建表 → PassMonitor 判定 → 去重落账」全程，补上旧 harness
 * 只喂合成章界表、测不出「真机上表到底建没建起来、建得对不对」的盲区。
 *
 * 数据来源（与设备出厂口径一致，2026-12-06 已用 ffprobe 逐个核对）：
 *  - 《论语》：macos/build/web-preview/data/lunyu.json（与书库 content/lunyu.json
 *    md5 一致）；每篇曲目时长＝该篇 durationMs，实测与书库 mp3 时长逐篇相等。
 *  - 《大学》：app 内置 assets/content/daxue.json；《中庸》：书库 zhongyong.json
 *    （缺文件时跳过并注明）；《大学》AI 声：assets/audio_ai/daxue_ai.json。
 *  - scale 口径与 ContentRepo.scaleFor 一致：整本＝曲目时长/包基准时长；
 *    论语单篇＝曲目时长/该篇 durationMs；AI 声恒 1.0。
 *
 * 场景：每篇 1 倍速采样（250ms）、5 倍速采样（1250ms）、只靠整轨播完兜底、
 * 冷启落在章身/章尾区的恢复、曲目时长 ±3% 偏差；整本连播全章事件齐全且
 * 序号正确；合成无时间轴章与末句脏数据的结构守卫。
 *
 * v1.46.1 不变式（Bug 乙主因：dedupKey 碰撞）：去重集合 GLOBAL_SEEN 跨全部
 * 场景、跨 PassMonitor 实例、跨「进程重启」全程保留（模拟真机 pass_events.json
 * 的永久寿命）——旧 harness 每场景新建 seen，恰好测不出键碰撞。新增：
 * ①Claude 报告第 4 节复现场景（同章三听：首听／同进程切篇回来／次日新进程，
 * 须记 3 次）；②随机序列（完整听完×N，中间任意切篇/重启/循环/拖回重听，
 * 断言记账恰为 N）；③全程去重丢弃数必须为 0（同遍不重记、异遍不撞键）。
 *
 * 运行：javac --release 8 -encoding UTF-8 -cp tools/model_harness/lib/json-20231013.jar \
 *   -d /tmp/pass-integration-harness -sourcepath app/src/main/java \
 *   tools/pass_integration_harness/PassIntegrationHarness.java \
 *   && java -cp /tmp/pass-integration-harness:tools/model_harness/lib/json-20231013.jar \
 *   PassIntegrationHarness
 */
public class PassIntegrationHarness {

    static int passed = 0, failed = 0;
    static final List<String> failures = new ArrayList<>();

    static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("  PASS " + name); }
        else { failed++; failures.add(name); System.out.println("  FAIL " + name); }
    }

    /** 全程共享的去重集合：模拟真机 pass_events.json 的永久寿命（跨场景、
     *  跨实例、跨「进程」不清空）。每个 Ledger 都往这里查/写，丢弃计数全局累计。 */
    static final Set<String> GLOBAL_SEEN = new HashSet<>();
    static int globalDrops = 0;

    /** 模拟 PassCounter 的去重落账：同一 dedupKey 只算一次（集合全程共享）。 */
    static final class Ledger {
        int chapters, tracks;
        final List<Integer> chapterIdx = new ArrayList<>();
        final java.util.Map<String, Integer> chCount = new java.util.HashMap<>();
        final java.util.Map<String, Integer> trCount = new java.util.HashMap<>();

        int apply(List<PassMonitor.Event> ev) {
            if (ev == null) return 0;
            int n = 0;
            for (PassMonitor.Event e : ev) {
                if (e == null || e.dedupKey == null || e.dedupKey.length() == 0) continue;
                if (!GLOBAL_SEEN.add(e.dedupKey)) { globalDrops++; continue; }
                n++;
                if (e.chapter) {
                    chapters++; chapterIdx.add(e.chapterIndex);
                    String k = e.bookId + "|" + e.chapterIndex;
                    chCount.put(k, chCount.getOrDefault(k, 0) + 1);
                } else {
                    tracks++;
                    trCount.put(e.trackId, trCount.getOrDefault(e.trackId, 0) + 1);
                }
            }
            return n;
        }

        int ch(String bookId, int idx) { return chCount.getOrDefault(bookId + "|" + idx, 0); }
        int tr(String trackId) { return trCount.getOrDefault(trackId, 0); }
    }

    static final class Pack {
        String bookId;
        long audioDurationMs;
        final List<ChapterTable.ChapterIn> chapters = new ArrayList<>();
        final List<Long> chapterDurations = new ArrayList<>();
        final List<String> chapterTitles = new ArrayList<>();
    }

    /** 按 ContentRepo.parseBook 的字段口径解析书包（noAudio ⇒ start/end 为 -1）。 */
    static Pack loadPack(String path) throws Exception {
        String raw = new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
        JSONObject o = new JSONObject(raw);
        Pack p = new Pack();
        p.bookId = o.getString("bookId");
        p.audioDurationMs = o.getLong("audioDurationMs");
        JSONArray chs = o.getJSONArray("chapters");
        for (int i = 0; i < chs.length(); i++) {
            JSONObject co = chs.getJSONObject(i);
            p.chapterTitles.add(co.optString("title", ""));
            p.chapterDurations.add(co.optLong("durationMs", 0));
            JSONArray ss = co.getJSONArray("sentences");
            long[] st = new long[ss.length()];
            long[] en = new long[ss.length()];
            boolean[] nn = new boolean[ss.length()];
            for (int k = 0; k < ss.length(); k++) {
                JSONObject so = ss.getJSONObject(k);
                nn[k] = so.optBoolean("noAudio", false);
                st[k] = so.isNull("startMs") ? -1 : so.getLong("startMs");
                en[k] = so.isNull("endMs") ? -1 : so.getLong("endMs");
                if (nn[k]) { st[k] = -1; en[k] = -1; }
            }
            p.chapters.add(new ChapterTable.ChapterIn(st, en, nn));
        }
        return p;
    }

    static PassMonitor newMonitor(String session, String trackId, String bookId,
                                  int offset, ChapterTable t) {
        PassMonitor m = new PassMonitor();
        m.setSession(session);
        m.loadTrack(trackId, bookId, offset, t.starts, t.ends, t.lastStarts);
        return m;
    }

    /** 从 from 播到 to（步长 step），每拍喂采样，最后可选整轨播完。 */
    static void play(PassMonitor m, Ledger led, long from, long to, long step, boolean endTrack) {
        for (long pos = from; pos < to; pos += step) led.apply(m.onSample(pos, true));
        led.apply(m.onSample(to, true));
        if (endTrack) led.apply(m.onTrackEnded());
    }

    // ---------------- 论语逐篇 ----------------

    static void lunyuChapter(Pack pack, int idx) {
        String title = pack.chapterTitles.get(idx);
        long chDur = pack.chapterDurations.get(idx);
        List<ChapterTable.ChapterIn> one = new ArrayList<>();
        one.add(pack.chapters.get(idx));
        String tid = "preset-lunyu-" + (idx + 1);

        for (String mode : new String[]{"1x", "5x", "endOnly", "short97", "long103"}) {
            double scale;
            long trackDur;
            long step;
            boolean endOnly = false;
            switch (mode) {
                case "5x": scale = 1.0; trackDur = chDur; step = 1250; break;
                case "endOnly": scale = 1.0; trackDur = chDur; step = 250; endOnly = true; break;
                case "short97": scale = 0.97; trackDur = Math.round(chDur * 0.97); step = 250; break;
                case "long103": scale = 1.03; trackDur = Math.round(chDur * 1.03); step = 250; break;
                default: scale = 1.0; trackDur = chDur; step = 250;
            }
            ChapterTable t = ChapterTable.build(one, scale);
            Ledger led = new Ledger();
            PassMonitor m = newMonitor("sess-int", tid, "lunyu", idx, t);
            m.onSeek(0);
            if (endOnly) {
                // 采样只到章尾前 3 秒（章尾贴着轨尾、采样越不过去的老形状），靠播完兜底
                play(m, led, 0, Math.max(0, t.ends[0] - 3000), step, false);
                led.apply(m.onTrackEnded());
            } else {
                play(m, led, 0, trackDur, step, true);
            }
            check("论语·" + title + " [" + mode + "] 章事件恰 1 且序号=" + idx,
                    led.chapters == 1 && led.chapterIdx.size() == 1 && led.chapterIdx.get(0) == idx);
            check("论语·" + title + " [" + mode + "] 曲目事件恰 1", led.tracks == 1);
        }

        // 冷启恢复（章身）：播到 40% 被杀，重启后续播到尾，全程只记一遍
        {
            ChapterTable t = ChapterTable.build(one, 1.0);
            Ledger led = new Ledger();
            PassMonitor m1 = newMonitor("sess-int", tid, "lunyu", idx, t);
            m1.onSeek(0);
            long mid = Math.round(t.ends[0] * 0.4);
            play(m1, led, 0, mid, 250, false);
            PassMonitor.Snapshot snap = m1.snapshot();
            check("论语·" + title + " [冷启章身] 快照不应到期", !snap.chapterDue() && !snap.trackDue());
            PassMonitor m2 = newMonitor("sess-int", tid, "lunyu", idx, t);
            m2.onSeek(snap.pos);
            play(m2, led, snap.pos, chDur, 250, true);
            check("论语·" + title + " [冷启章身] 全程章事件恰 1", led.chapters == 1);
            check("论语·" + title + " [冷启章身] 全程曲目事件恰 1", led.tracks == 1);
        }
        // 冷启恢复（章尾区）：播进章尾被杀，启动补记＋封章，续播不再重记
        {
            ChapterTable t = ChapterTable.build(one, 1.0);
            Ledger led = new Ledger();
            PassMonitor m1 = newMonitor("sess-int", tid, "lunyu", idx, t);
            m1.onSeek(0);
            long tailPos = t.ends[0] - 1000;
            play(m1, led, 0, tailPos, 250, false);
            PassMonitor.Snapshot snap = m1.snapshot();
            led.apply(PassMonitor.eventsDue(snap));
            check("论语·" + title + " [冷启章尾] 补记章事件 1", led.chapters == 1);
            PassMonitor m2 = newMonitor("sess-int", tid, "lunyu", idx, t);
            m2.onSeek(snap.pos);
            if (m2.positionInOpenTail(snap.pos, idx)) m2.sealChapter(idx);
            play(m2, led, snap.pos, chDur, 250, true);
            check("论语·" + title + " [冷启章尾] 续播不重记章", led.chapters == 1);
            check("论语·" + title + " [冷启章尾] 曲目事件恰 1", led.tracks == 1);
        }
    }

    // ---------------- 整本连播 ----------------

    static void wholeBook(Pack pack, String label, double scale, long trackDur) {
        ChapterTable t = ChapterTable.build(pack.chapters, scale);
        check(label + " 建表非空且章数=" + pack.chapters.size(),
                !t.empty && t.starts.length == pack.chapters.size());
        check(label + " 无无时间轴章、无末句回落",
                t.untimedChapters.length == 0 && t.lsFallbackChapters.length == 0);
        Ledger led = new Ledger();
        PassMonitor m = newMonitor("sess-int", "track-" + pack.bookId, pack.bookId, 0, t);
        m.onSeek(0);
        play(m, led, 0, trackDur, 1000, true);
        boolean orderOk = led.chapterIdx.size() == pack.chapters.size();
        for (int i = 0; i < led.chapterIdx.size() && orderOk; i++) {
            if (led.chapterIdx.get(i) != i) orderOk = false;
        }
        check(label + " 连播章事件齐全且序号 0.." + (pack.chapters.size() - 1),
                led.chapters == pack.chapters.size() && orderOk);
        check(label + " 连播曲目事件恰 1", led.tracks == 1);
    }

    // ---------------- 去重键不变式（v1.46.1 Bug 乙主因） ----------------

    /** Claude 报告第 4 节复现：同章三听（首听／同进程切篇回来／次日新进程）。
     *  旧键下三次只有第 1 次记上；passId 键下必须记满 3 次（章、曲各 3）。 */
    static void dedupRepro(Pack lunyu) {
        int idx = 16; // 陽貨第十七
        List<ChapterTable.ChapterIn> one = new ArrayList<>();
        one.add(lunyu.chapters.get(idx));
        ChapterTable t = ChapterTable.build(one, 1.0);
        long dur = lunyu.chapterDurations.get(idx);
        String tid = "preset-lunyu-17";
        Ledger led = new Ledger();

        // 第 1 天·进程 A：首听
        PassMonitor a = newMonitor("S-persist", tid, "lunyu", idx, t);
        a.onSeek(0);
        play(a, led, 0, dur, 250, true);
        check("碰撞复现：首听后章=1、曲=1", led.ch("lunyu", idx) == 1 && led.tr(tid) == 1);

        // 同进程：切到别篇（只装载不听）再回来听
        List<ChapterTable.ChapterIn> other = new ArrayList<>();
        other.add(lunyu.chapters.get(17));
        a.loadTrack("preset-lunyu-18", "lunyu", 17,
                ChapterTable.build(other, 1.0).starts, ChapterTable.build(other, 1.0).ends,
                ChapterTable.build(other, 1.0).lastStarts);
        a.loadTrack(tid, "lunyu", idx, t.starts, t.ends, t.lastStarts);
        a.onSeek(0);
        play(a, led, 0, dur, 250, true);
        check("碰撞复现：同进程切篇回来再听，章=2、曲=2",
                led.ch("lunyu", idx) == 2 && led.tr(tid) == 2);

        // 第 2 天·进程 B：新实例、同一 sessionId（旧口径下仍沿用）
        PassMonitor b = newMonitor("S-persist", tid, "lunyu", idx, t);
        b.onSeek(0);
        play(b, led, 0, dur, 250, true);
        check("碰撞复现：次日新进程再听，章=3、曲=3",
                led.ch("lunyu", idx) == 3 && led.tr(tid) == 3);
    }

    /** 随机序列不变式：N 次完整听完（中间任意切篇/重启/单章回绕/拖回重听/
     *  听到一半切走），记账次数必须恰为 N，去重丢弃必须为 0。 */
    static void randomSequence(Pack lunyu) {
        java.util.Random rnd = new java.util.Random(20261206L);
        Ledger led = new Ledger();
        int dropsBefore = globalDrops;
        int[] expectedCh = new int[lunyu.chapters.size()];
        int expectedTr = 0;

        // 预建每篇单章表
        List<ChapterTable> tables = new ArrayList<>();
        for (int i = 0; i < lunyu.chapters.size(); i++) {
            List<ChapterTable.ChapterIn> one = new ArrayList<>();
            one.add(lunyu.chapters.get(i));
            tables.add(ChapterTable.build(one, 1.0));
        }

        for (int iter = 0; iter < 90; iter++) {
            int ch = rnd.nextInt(lunyu.chapters.size());
            long dur = lunyu.chapterDurations.get(ch);
            ChapterTable t = tables.get(ch);
            String tid = "preset-lunyu-" + (ch + 1);
            int op = rnd.nextInt(6);
            PassMonitor m = newMonitor("S-rand", tid, "lunyu", ch, t);
            switch (op) {
                case 0: { // 完整听完（新装载）
                    m.onSeek(0);
                    play(m, led, 0, dur, 250, true);
                    expectedCh[ch]++; expectedTr++;
                    break;
                }
                case 1: { // 同一监测器切到别篇再切回来听完
                    m.onSeek(0);
                    play(m, led, 0, dur, 250, true);
                    expectedCh[ch]++; expectedTr++;
                    int other = (ch + 1 + rnd.nextInt(lunyu.chapters.size() - 1))
                            % lunyu.chapters.size();
                    ChapterTable to = tables.get(other);
                    m.loadTrack("preset-lunyu-" + (other + 1), "lunyu", other,
                            to.starts, to.ends, to.lastStarts);
                    m.loadTrack(tid, "lunyu", ch, t.starts, t.ends, t.lastStarts);
                    m.onSeek(0);
                    play(m, led, 0, dur, 250, true);
                    expectedCh[ch]++; expectedTr++;
                    break;
                }
                case 2: { // 「进程重启」：换新实例再听完
                    PassMonitor m2 = newMonitor("S-rand", tid, "lunyu", ch, t);
                    m2.onSeek(0);
                    play(m2, led, 0, dur, 250, true);
                    expectedCh[ch]++; expectedTr++;
                    break;
                }
                case 3: { // 单章回绕再听一遍
                    m.onSeek(0);
                    play(m, led, 0, dur, 250, true);
                    expectedCh[ch]++; expectedTr++;
                    m.rewindTo(0, 0);
                    play(m, led, 0, dur, 250, true);
                    expectedCh[ch]++; expectedTr++;
                    break;
                }
                case 4: { // 记过后拖回章身重听
                    m.onSeek(0);
                    play(m, led, 0, dur, 250, true);
                    expectedCh[ch]++; expectedTr++;
                    m.onSeek(Math.round(dur * 0.03));
                    play(m, led, Math.round(dur * 0.03), dur, 250, true);
                    expectedCh[ch]++; expectedTr++;
                    break;
                }
                default: { // 听到三成切走：不记
                    m.onSeek(0);
                    play(m, led, 0, Math.round(dur * 0.3), 250, false);
                    led.apply(m.onLeave());
                    break;
                }
            }
        }
        boolean chOk = true;
        for (int i = 0; i < expectedCh.length; i++) {
            if (led.ch("lunyu", i) != expectedCh[i]) chOk = false;
        }
        check("随机序列：各篇记账与期望逐篇一致（共 " + led.chapters + " 章次）", chOk);
        check("随机序列：曲目记账恰为完整听完次数 " + expectedTr, led.tracks == expectedTr);
        check("随机序列：去重丢弃为 0", globalDrops == dropsBefore);
    }

    // ---------------- 结构守卫（合成数据） ----------------

    static void structural() {
        // 中间一章整章无时间轴：不丢章、序号不错位、空章不记、后续章照记
        List<ChapterTable.ChapterIn> chs = new ArrayList<>();
        chs.add(new ChapterTable.ChapterIn(new long[]{0, 5000}, new long[]{5000, 10000}, new boolean[]{false, false}));
        chs.add(new ChapterTable.ChapterIn(new long[]{-1}, new long[]{-1}, new boolean[]{true}));
        chs.add(new ChapterTable.ChapterIn(new long[]{10000, 15000}, new long[]{15000, 20000}, new boolean[]{false, false}));
        ChapterTable t = ChapterTable.build(chs, 1.0);
        check("守卫：无时间轴章保留占位（表长 3）", t.starts.length == 3 && !t.empty);
        check("守卫：无时间轴章记入 untimed[1]", t.untimedChapters.length == 1 && t.untimedChapters[0] == 1);
        Ledger led = new Ledger();
        PassMonitor m = newMonitor("sess-int", "t", "b", 0, t);
        m.onSeek(0);
        play(m, led, 0, 20000, 250, true);
        check("守卫：空章不记、其余两章序号 0/2 不错位",
                led.chapters == 2 && led.chapterIdx.contains(0) && led.chapterIdx.contains(2));

        // 已记章拖回重播越尾后，空章不驻留、下一章照常进入（PassMonitor 空章跳过）
        Ledger led2 = new Ledger();
        PassMonitor m2 = newMonitor("sess-int", "t", "b", 0, t);
        m2.onSeek(0);
        play(m2, led2, 0, 10000, 250, false);           // 记下第 0 章
        m2.onSeek(1000);                                 // 拖回第 0 章重听
        play(m2, led2, 1000, 20000, 250, true);          // 再越尾、穿空章、播完第 2 章
        check("守卫：重播越尾穿空章，第 2 章照记（序号集含 2）",
                led2.chapterIdx.contains(2));

        // 末句脏数据（末句起点越出章界）：回落 -1、该章按旧口径仍可记
        List<ChapterTable.ChapterIn> dirty = new ArrayList<>();
        dirty.add(new ChapterTable.ChapterIn(new long[]{0, 9000}, new long[]{4000, 8000}, new boolean[]{false, false}));
        ChapterTable dt = ChapterTable.build(dirty, 1.0);
        check("守卫：末句起点越界 → lsFallback[0] 且 lastStarts=-1",
                dt.lsFallbackChapters.length == 1 && dt.lsFallbackChapters[0] == 0 && dt.lastStarts[0] == -1);
        Ledger led3 = new Ledger();
        PassMonitor m3 = newMonitor("sess-int", "t", "b", 0, dt);
        m3.onSeek(0);
        play(m3, led3, 0, 8000, 250, true);
        check("守卫：末句回落章仍记一遍", led3.chapters == 1);

        // 全章无时间轴：empty=true（调用方按无表处理）
        List<ChapterTable.ChapterIn> none = new ArrayList<>();
        none.add(new ChapterTable.ChapterIn(new long[]{-1}, new long[]{-1}, new boolean[]{true}));
        check("守卫：全无时间轴 → empty", ChapterTable.build(none, 1.0).empty);
    }

    public static void main(String[] args) throws Exception {
        String lunyuPath = args.length > 0 ? args[0] : "macos/build/web-preview/data/lunyu.json";
        String zhongyongPath = args.length > 1 ? args[1] : "../bookstore/repos/zhongyong/content/zhongyong.json";

        System.out.println("== 论语逐篇（真实书包） ==");
        Pack lunyu = loadPack(lunyuPath);
        for (int i = 0; i < lunyu.chapters.size(); i++) lunyuChapter(lunyu, i);

        System.out.println("== 整本连播（真实书包） ==");
        Pack daxue = loadPack("app/src/main/assets/content/daxue.json");
        wholeBook(daxue, "大学（原声）", 1.0, daxue.audioDurationMs);
        Pack daxueAi = loadPack("app/src/main/assets/audio_ai/daxue_ai.json");
        wholeBook(daxueAi, "大学（AI 声）", 1.0, daxueAi.audioDurationMs);
        if (new File(zhongyongPath).exists()) {
            Pack zhongyong = loadPack(zhongyongPath);
            wholeBook(zhongyong, "中庸（原声）", 1.0, zhongyong.audioDurationMs);
        } else {
            System.out.println("  SKIP 中庸书包不在 " + zhongyongPath);
        }

        System.out.println("== 结构守卫（合成数据） ==");
        structural();

        System.out.println("== 去重键不变式（共享永久去重集合） ==");
        dedupRepro(lunyu);
        randomSequence(lunyu);
        check("全程去重丢弃为 0（同遍不重记、异遍不撞键）", globalDrops == 0);

        System.out.println("PassIntegrationHarness: " + passed + " passed, " + failed + " failed");
        for (String f : failures) System.out.println("  FAILED: " + f);
        if (failed > 0) System.exit(1);
    }
}
