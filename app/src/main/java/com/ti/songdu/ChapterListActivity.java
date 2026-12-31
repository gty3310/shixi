package com.ti.songdu;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.time.LocalDate;
import java.util.List;

/**
 * v1.21.0 章即小书：一本书展开为章卡片列表（设计方案三之补）。
 * 每章：自动编号 + 章题、累计/今日遍数、上次日期、约时长；
 * 动作：▶ 章级播放（章首到章尾）、读（进阅读页落到该章首句）、手动补记 +1 遍、
 * 循环范围切换（整书/单章，reader_prefs/loopScope 持久化，与阅读页同源）。
 */
public class ChapterListActivity extends Activity {

    public static final String EXTRA_BOOK_ID = "chapter_book_id";

    private String bookId;
    private String unitName = "章";
    private Store store;
    private ContentRepo.Book book;
    private LinearLayout list;
    private TextView loopScopeBtn, hint, wholeCount;
    // v1.39.0 AI 记遍数：本页同挂悬浮钮＋对话层，粘性书＝本页这本书
    private AiChatPanel aiPanel;
    private ImageView fabAi;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_chapter_list);
        bookId = getIntent() != null ? getIntent().getStringExtra(EXTRA_BOOK_ID) : null;
        store = Store.get(this);
        list = findViewById(R.id.chList);
        loopScopeBtn = findViewById(R.id.chLoopScope);
        hint = findViewById(R.id.chHint);
        wholeCount = findViewById(R.id.chWholeCount);
        findViewById(R.id.chWholeMinus).setOnClickListener(v -> adjustWhole(-1));
        findViewById(R.id.chWholePlus).setOnClickListener(v -> adjustWhole(1));
        scroll = findViewById(R.id.chScroll);
        wholeStats = findViewById(R.id.chWholeStats);
        findViewById(R.id.chWholeRead).setOnClickListener(v -> openWholeReader());
        findViewById(R.id.chWholePlay).setOnClickListener(v -> playWhole());
        TextView toggle = findViewById(R.id.chToggleList);
        toggle.setOnClickListener(v -> {
            listExpanded = !listExpanded;
            if (scroll != null) scroll.setVisibility(listExpanded ? android.view.View.VISIBLE
                    : android.view.View.GONE);
            toggle.setText(listExpanded ? "收起篇目" : "展开篇目");
        });
        findViewById(R.id.chBack).setOnClickListener(v -> finish());
        PlanBooks.BookInfo info = PlanBooks.infoOf(bookId);
        if (info != null) unitName = info.unitName;
        TextView title = findViewById(R.id.chTitle);
        book = bookId != null ? ContentRepo.load(this, bookId) : null;
        // 双声音书已选 AI 声音时，章界与起播位置走该声音时间轴（与 PlayerService 同口径）
        // v1.25.0：泛化到正音版 aizz
        if (book != null && VoicePref.isAssetVoice(VoicePref.getVoice(this, bookId))) {
            ContentRepo.Book vb = ContentRepo.loadVoice(this, bookId,
                    VoicePref.getVoice(this, bookId));
            if (vb != null) book = vb;
        }
        String t = info != null ? info.title : (book != null ? book.title : bookId);
        if (DocRegistry.isUserDoc(bookId)) {
            // 导入文档的统计页书名以登记表快照为准：已删（墓碑）显示「（已删）书名」
            // （DESIGN §2.6），不让裸 bookId（ud_…）漏到标题上
            DocRegistry.Entry de = DocStore.get(this).get(bookId);
            if (de != null) t = de.displayTitle();
        }
        title.setText("《" + t + "》 · " + unitName);
        hint.setText("播到章尾自动记一遍 · 今日遍数可用 − / + 手动改");
        loopScopeBtn.setOnClickListener(v -> {
            boolean nowChapter = !isScopeChapter();
            LoopSettings.setScopeChapter(this, nowChapter); // v1.46.0 循环读写唯一入口
            refreshScopeBtn();
            Toast.makeText(this, nowChapter ? "单章循环" : "整书循环", Toast.LENGTH_SHORT).show();
        });
        refreshScopeBtn();
        buildList();
        // v1.39.0 AI 记遍数挂载（落账后回调 buildList 刷新本页数字）
        aiPanel = new AiChatPanel(this, bookId, this::buildList);
        fabAi = findViewById(R.id.fabAiChat);
        aiPanel.bindFab(fabAi);
    }

    @Override
    protected void onResume() {
        super.onResume();
        buildList();
        if (aiPanel != null) aiPanel.refreshFab(fabAi);
    }

    private boolean isScopeChapter() {
        return LoopSettings.scopeChapter(this);
    }

    private void refreshScopeBtn() {
        loopScopeBtn.setText(isScopeChapter() ? "循环范围 单章" : "循环范围 整书");
    }

    private android.widget.ScrollView scroll;
    private TextView wholeStats;
    private boolean listExpanded = true;

    private Track trackForChapter(int chapterIndex) {
        if ("lunyu".equals(bookId)) {
            String id = String.format(java.util.Locale.ROOT, "preset-lunyu-%02d", chapterIndex + 1);
            Track t = store.findTrack(id);
            if (t != null) return t;
        }
        java.util.List<Track> ts = PlanBooks.tracksOfBook(store, bookId);
        return ts.isEmpty() ? null : ts.get(0);
    }

    /** v1.26.0 整本增减：对每一章各增减 1 遍今日（逐章下限 0），随后整表刷新。
     *  v1.37.0：写入收口到 PassCounter 手动入口（红线：遍数写入只经 PassCounter）。 */
    private void adjustWhole(int delta) {
        if (book == null) return;
        PassCounter.get(this).manualStepWholeBook(bookId, book.chapters.size(), delta);
        buildList();
    }

    /** v1.37.0 整本阅读：进整本第一篇；若上次位置就在本书，阅读页会自行恢复到上次那一篇。 */
    private void openWholeReader() {
        if (book == null || book.chapters.isEmpty()) return;
        String sentId = null;
        for (ContentRepo.Sentence sn : book.chapters.get(0).sentences) {
            sentId = sn.id;
            break;
        }
        openReader(0, sentId);
    }

    /** v1.37.0 整本播放：顺序播整本——当前正播本书任一篇时切换暂停/继续，
     *  否则从第一篇起播（单曲书从第一章章首播到书末）。 */
    private void playWhole() {
        if (book == null) return;
        PlayerService svc = PlayerService.instance;
        Track first = trackForChapter(0);
        if (first == null) {
            Toast.makeText(this, "这本书不在列表里", Toast.LENGTH_SHORT).show();
            return;
        }
        if (svc != null && svc.current != null) {
            java.util.List<Track> ts = PlanBooks.tracksOfBook(store, bookId);
            for (Track t : ts) {
                if (t.id.equals(svc.current.id)) {
                    startService(new android.content.Intent(this, PlayerService.class)
                            .setAction(PlayerService.ACTION_TOGGLE));
                    return;
                }
            }
        }
        if ("lunyu".equals(bookId)) {
            startService(new android.content.Intent(this, PlayerService.class)
                    .setAction(PlayerService.ACTION_PLAY_TRACK)
                    // 第 3 步按书续播：从本书上次那一篇续（服务端再按位置续到那一句）
                    .putExtra(PlayerService.EXTRA_TRACK_ID,
                            BookPosition.bookResumeTrack(this, store, first).id));
        } else {
            long start = -1, end = -1;
            double scale = ContentRepo.scaleFor(first, book);
            for (ContentRepo.Chapter ch : book.chapters) {
                for (ContentRepo.Sentence sn : ch.sentences) {
                    if (sn.noAudio || sn.startMs < 0) continue;
                    if (start < 0) start = sn.startMs;
                    if (sn.endMs > end) end = sn.endMs;
                }
            }
            if (start < 0 || end <= start) {
                Toast.makeText(this, "这本书还没有音频", Toast.LENGTH_SHORT).show();
                return;
            }
            playChapter(0, start, end, scale);
        }
    }

    private void buildList() {
        list.removeAllViews();
        if (book == null) {
            if (wholeCount != null) wholeCount.setText("0.0");
            TextView tv = new TextView(this);
            tv.setText("这本书还没下载");
            tv.setTextSize(15);
            tv.setTextColor(getColor(R.color.muted));
            list.addView(tv);
            return;
        }
        ChapterStatsStore stats = ChapterStatsStore.get(this);
        LocalDate today = LocalDate.now();
        // v1.26.0 页顶整本今日遍数：Σ各章今日 ÷ 章数（BookCountFormat 折算）
        int sumToday = 0;
        for (int i = 0; i < book.chapters.size(); i++) {
            sumToday += stats.chapterToday(bookId, i, today);
        }
        if (wholeCount != null) {
            wholeCount.setText(BookCountFormat.wholeBookToday(sumToday, book.chapters.size()));
        }
        // v1.41.0：整本统计行先拼遍数部分，整本总时长在章循环收集完各章
        // 时长后统一追加（见循环末尾），故此处暂存 StringBuilder 不落字。
        StringBuilder wholeSb = null;
        if (wholeStats != null) {
            int n = book.chapters.size();
            // v1.37.1：整本统计行与单曲卡同一规则——只显设置勾选的时段（经
            // MainActivity.orderedCardStatKeys 唯一读取口，顺序/兜底/「今日」
            // 在不在行内全部镜像单曲卡）；数值走分章账整本派生（ChapterStatLine
            // 同一窗口派生＋BookCountFormat 整本折算），与首页组头统计行同式。
            ChapterStatLine.Counts bookCounts = new ChapterStatLine.Counts() {
                @Override public int on(LocalDate d) { return stats.bookTotalOn(bookId, d); }
                @Override public int total() {
                    return stats.bookTotal(bookId)
                            + Store.get(ChapterListActivity.this).classicBaseSum(bookId, n);
                }
            };
            List<String> keys = MainActivity.orderedCardStatKeys(
                    getSharedPreferences("reader_prefs", MODE_PRIVATE));
            wholeSb = new StringBuilder();
            for (String k : keys) {
                if (wholeSb.length() > 0) wholeSb.append(" · ");
                wholeSb.append(MainActivity.cardStatLabel(k)).append(' ')
                        .append(BookCountFormat.wholeBook(ChapterStatLine.count(k, bookCounts, today), n))
                        .append(" 遍");
            }
        }
        Track wholeTrack = trackForChapter(0);
        double scale = wholeTrack != null ? ContentRepo.scaleFor(wholeTrack, book) : 1.0;
        // v1.41.0 整本总时长聚合素材（循环内逐章填）：与首页同源——论语
        // 各章＝各篇 Track.durationMs；单轨书各章＝句时间轴范围×内容
        // scale（与首页节行 chDurMs 同值）。
        final long[] chDurMs = new long[book.chapters.size()];
        for (int i = 0; i < book.chapters.size(); i++) {
            ContentRepo.Chapter ch = book.chapters.get(i);
            long startMs = -1, endMs = -1;
            String firstSentId = null;
            for (ContentRepo.Sentence s : ch.sentences) {
                if (firstSentId == null) firstSentId = s.id;
                if (s.noAudio || s.startMs < 0) continue;
                if (startMs < 0) startMs = s.startMs;
                if (s.endMs > endMs) endMs = s.endMs;
            }
            final int idx = i;
            final long rawStart = startMs, rawEnd = endMs;
            final String sentId = firstSentId;
            if ("lunyu".equals(bookId)) {
                Track ct = trackForChapter(idx);
                chDurMs[idx] = ct != null ? ct.durationMs : 0;
            } else {
                chDurMs[idx] = (rawStart >= 0 && rawEnd > rawStart)
                        ? Math.round((rawEnd - rawStart) * scale) : 0;
            }
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundResource(R.drawable.card_bg);
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.bottomMargin = dp(10);
            card.setLayoutParams(clp);

            LinearLayout line1 = new LinearLayout(this);
            line1.setOrientation(LinearLayout.HORIZONTAL);
            line1.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = new TextView(this);
            String chTitle = ch.title != null && !ch.title.trim().isEmpty() ? " · " + ch.title.trim() : "";
            name.setText("第 " + (i + 1) + " " + unitName + chTitle);
            name.setTextSize(16);
            name.setTypeface(null, Typeface.BOLD);
            name.setTextColor(getColor(R.color.ink));
            name.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            line1.addView(name);
            int total = stats.chapterTotal(bookId, i)
                    + Store.get(this).classicBase(bookId, i);
            TextView cnt = new TextView(this);
            cnt.setText("已读 " + total + " 遍");
            cnt.setTextSize(14);
            cnt.setTextColor(getColor(R.color.accent));
            line1.addView(cnt);
            card.addView(line1);

            // v1.37.0 篇行步进器：「今日 − N + 遍」字形无框，±1 走 PassCounter
            // 手动入口；原「补记 +1 遍」与 pill −/＋ 即此步进器，合并删去。
            int todayCnt = stats.chapterToday(bookId, i, today);
            LinearLayout stepRow = new LinearLayout(this);
            stepRow.setOrientation(LinearLayout.HORIZONTAL);
            stepRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            stlp.topMargin = dp(2);
            stepRow.setLayoutParams(stlp);
            TextView labT = new TextView(this);
            labT.setText("今日");
            labT.setTextSize(12.5f);
            labT.setTextColor(getColor(R.color.muted));
            stepRow.addView(labT);
            TextView gMinus = stepGlyph("−");
            gMinus.setOnClickListener(v -> {
                PassCounter.get(this).manualAdjustChapterToday(bookId, idx, -1);
                buildList();
            });
            stepRow.addView(gMinus);
            TextView num = new TextView(this);
            num.setText(String.valueOf(todayCnt));
            num.setTextSize(16);
            num.setTypeface(null, Typeface.BOLD);
            num.setTextColor(getColor(R.color.accent));
            num.setPadding(dp(2), dp(6), dp(2), dp(6));
            stepRow.addView(num);
            TextView gPlus = stepGlyph("＋");
            gPlus.setOnClickListener(v -> {
                PassCounter.get(this).manualAdjustChapterToday(bookId, idx, 1);
                buildList();
            });
            stepRow.addView(gPlus);
            TextView labB = new TextView(this);
            labB.setText("遍");
            labB.setTextSize(12.5f);
            labB.setTextColor(getColor(R.color.muted));
            stepRow.addView(labB);
            card.addView(stepRow);

            TextView sub = new TextView(this);
            LocalDate last = stats.chapterLastDate(bookId, i);
            StringBuilder sb = new StringBuilder();
            if (rawStart >= 0 && rawEnd > rawStart) {
                long mins = Math.round((rawEnd - rawStart) / 60000.0);
                if (sb.length() > 0) sb.append(" · ");
                sb.append("约 ").append(Math.max(1, mins)).append(" 分钟");
            }
            sub.setText(sb.toString());
            sub.setTextSize(12.5f);
            sub.setTextColor(getColor(R.color.muted));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(4);
            sub.setLayoutParams(slp);
            card.addView(sub);

            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            alp.topMargin = dp(8);
            actions.setLayoutParams(alp);
            TextView btnPlay = actionBtn("▶ 播本" + unitName);
            btnPlay.setOnClickListener(v -> playChapter(idx, rawStart, rawEnd, scale));
            actions.addView(btnPlay);
            TextView btnRead = actionBtn("读");
            btnRead.setOnClickListener(v -> openReader(idx, sentId));
            actions.addView(btnRead);
            card.addView(actions);
            list.addView(card);
        }
        // v1.41.0 整本总时长落字：BookDurationLine 聚合各章时长、按当前
        // 倍速换算，追加在整本统计行末尾（与首页两处同口径）。本行随
        // buildList 重建，改速后重进本页/触发重建即是新值，不另起刷新
        // 机制。归一化衔接点：此处传入的 store.speed 是唯一系数来源，
        // 归一化上线后只换这个值的来源，显示层不动。
        if (wholeStats != null && wholeSb != null) {
            String dur = BookDurationLine.text(chDurMs, store.speed);
            if (!dur.isEmpty()) wholeSb.append(" · ").append(dur);
            wholeStats.setText(wholeSb.toString());
        }
    }

    /** v1.37.0 步进器字形：纯字形 − / ＋，无框无底色，内边距撑大点按区。 */
    private TextView stepGlyph(String g) {
        TextView tv = new TextView(this);
        tv.setText(g);
        tv.setTextSize(20);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(getColor(R.color.accent));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(11), dp(4), dp(11), dp(4));
        return tv;
    }

    private TextView actionBtn(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13.5f);
        tv.setTextColor(getColor(R.color.ink));
        tv.setBackgroundResource(R.drawable.pill_outline);
        tv.setPadding(dp(12), dp(6), dp(12), dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void playChapter(int idx, long rawStart, long rawEnd, double scale) {
        Track t = trackForChapter(idx);
        if (t == null || rawStart < 0 || rawEnd <= rawStart) {
            Toast.makeText(this, "这一" + unitName + "还没有音频", Toast.LENGTH_SHORT).show();
            return;
        }
        long start = Math.round(rawStart * scale);
        long end = Math.round(rawEnd * scale);
        Intent i = new Intent(this, PlayerService.class)
                .setAction(PlayerService.ACTION_PLAY_CHAPTER)
                .putExtra(PlayerService.EXTRA_TRACK_ID, t.id)
                .putExtra(PlayerService.EXTRA_CH_BOOK, bookId)
                .putExtra(PlayerService.EXTRA_CH_INDEX, idx)
                .putExtra(PlayerService.EXTRA_CH_START, start)
                .putExtra(PlayerService.EXTRA_CH_END, end);
        startService(i);
        Toast.makeText(this, "播第 " + (idx + 1) + " " + unitName, Toast.LENGTH_SHORT).show();
    }

    private void openReader(int idx, String sentId) {
        Track t = trackForChapter(idx);
        if (t == null) {
            Toast.makeText(this, "这本书不在列表里", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(this, ReaderActivity.class)
                .putExtra(ReaderActivity.EXTRA_TRACK_ID, t.id);
        if (sentId != null) i.putExtra(ReaderActivity.EXTRA_SCROLL_SENT_ID, sentId);
        startActivity(i);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
