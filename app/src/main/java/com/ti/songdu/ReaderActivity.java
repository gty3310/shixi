package com.ti.songdu;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.PopupWindow;
import android.widget.Toast;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.ti.songdu.recite.AsrModelStore;
import com.ti.songdu.recite.ReciteData;
import com.ti.songdu.recite.ReciteSession;
import com.ti.songdu.recite.ModelDownloadUi;
import com.ti.songdu.recite.RecitePrefs;
import com.ti.songdu.recite.ReciteStatsV2;

/**
 * v1.4 阅读页：正文在 WebView 里用本地模板（assets/reader.html）＋内容包 JSON 渲染，
 * 无任何网络请求。渲染口径（已确认的 mockup）：
 *  - 按章分段：每章一个大段落、章题单独呈现（横排段首行、竖排另起一列），章内连排不断行；
 *  - 默认繁体＋字顶拼音（ruby），可切简体，拼音可关；字号四档；横排/竖排可切；
 *    四种设置（繁简、拼音、字号、横竖）独立组合，各自存 SharedPreferences 持久化。
 * 播放仍走同一个 PlayerService（与主页、通知栏同一状态源）：
 *  - 点有时间的句子 → playTrackAt 到该句 startMs−150ms（缩放后的时间）；
 *  - 每 150ms 轮询位置、对有时间的句子二分查找当前句 → JS 高亮＋翻页式跟随
 *    （v1.4.2：当前句在可视区内不滚动，超出才整页翻到页首，实现在 reader.html 的
 *    pageToSentence；不再用居中跟随）；
 *    跟随规则 v1.19.0（用户定稿，状态机在 FollowGate）：进入跟随只有两路——
 *    点顶栏「⇓ 跟随」钮、或播放器由暂停变为播放；退出只有手滑动一路，脱离后
 *    绝不自动恢复；暂停且不跟随时绝不自动跳转。（旧口径「手动滚动后暂停跟随、
 *    6 秒后自动恢复」只保留给跟读模式，普通播放不再适用。）
 *  - 轻点正文非句子区域 → 沉浸模式（隐藏顶栏与播放栏），再点任意处恢复；
 *  - 纯读计数：全文末尾有「已读到末尾 · 点此记一遍」按钮（在文档最末端，必须真正
 *    滚到结尾才点得到，防误触），点击才走 Store.increment 给今日 +1，与听读共用一本账，
 *    随后弹「已读完一遍」对话框（回到第一页 / 再读一遍）。
 * 朱子补传等 noAudio 句子：照常显示，不可点播、不参与高亮。
 * v1.4.3 跟读模式：底部栏第二行加「跟读」开关钮（状态机与持久化都在 PlayerService，
 * 本页只切换与呈现：开启态朱砂实心 pill＋白字）。跟读的播放/暂停节奏由服务驱动，
 * 本页高亮仍按位置走（gap 中位置停在句末，高亮天然不跳走），另经 setGap 给当前句
 * 加一层区别（底色转金黄＋下划线变虚线），提示用户「现在轮到你复诵」。
 */
public class ReaderActivity extends Activity implements PlayerService.Listener {

    public static final String EXTRA_TRACK_ID = "reader_track_id";
    /** v1.16.0 复习页跳回原句：带内容包句子 id，打开后定位到该句 */
    public static final String EXTRA_SCROLL_SENT_ID = "reader_scroll_sent_id";

    // v1.33.0：倍速口径收口至 SpeedControl＋SpeedPanelView（与主页共用），
    // 本类旧 SPEEDS/SPEED_LABELS 双份常量与点钮轮换 cycleSpeed 已删
    private static final String[] FONT_LABELS = {"小", "中", "大", "特大"};

    private Store store;
    private Track track;
    private ContentRepo.Book book;
    private double scale = 1.0;

    // 有时间句子的缩放后时间轴（与 flat 下标的映射），供二分查找当前句
    private long[] tStart = new long[0];
    private long[] tEnd = new long[0];
    private int[] tFlat = new int[0];

    private WebView web;
    private View topBar, bottomBar;
    private TextView btnRToggle, btnRSpeed, btnRLoop, btnFollow;
    /** UI 简化 v1.46.0：显示设置入口（字号／简繁／注音／横竖排收成一个菜单） */
    private TextView btnRAa;
    private SpeedPanelView speedPanel;
    private View speedPanelWrap;
    /** v1.33.0 倍速面板落地口：与主页同口径——定版走服务 setSpeed 或直写
     *  Store，拖动预览走 applySpeedLive；定版后 refreshBarLabels 强制轮询
     *  刷新底栏速度数字 */
    private final SpeedPanelView.Applier speedApplier = new SpeedPanelView.Applier() {
        @Override
        public void commitSpeed(float v) {
            if (PlayerService.instance != null) {
                PlayerService.instance.setSpeed(v);
            } else {
                store.speed = v;
                store.saveSettings();
            }
            refreshBarLabels();
        }

        @Override
        public void liveSpeed(float v) {
            if (PlayerService.instance != null) {
                PlayerService.instance.applySpeedLive(v);
            } else {
                store.speed = v;
            }
        }
    };
    /** v1.21.0 循环范围钮（整书/单章）：reader_prefs/loopScope，与章卡片、PlayerService 同源 */
    private TextView btnRFollow;
    /** v1.16.0 识读：开关钮、会话、数据（懒构建）与待启动标记（等权限/模型时置位） */
    private TextView btnRRecite;
    private boolean reciteOn = false;
    private boolean recitePending = false;
    private ReciteSession reciteSession;
    private ReciteData reciteData;
    /** v1.16.0 点句面板与跳转定位 */
    private View sentPanel, sentNoteEditRow, noteView;
    /** 写笔记页：原句下的注释预览 */
    private TextView sentNoteMeta, btnNotePeek, sentNotePeekText, btnNotePlay;
    private View sentNotePeek;
    /** 打开编辑区时的原样（用来判断有没有没保存的改动） */
    private String loadedNoteText = "";
    private java.util.List<String> loadedNoteTags = new java.util.ArrayList<>();
    private int loadedNoteVis = NotesStore.VIS_PRIVATE;
    private android.widget.EditText sentNoteEdit;
    private TextView btnSentNote, btnMark1, btnMark2, btnMark3;
    /** 选句模式的选区（长按进入；规则见 SentenceSelection） */
    private final SentenceSelection selection = new SentenceSelection();
    private View selTopBar, selActionRow, noteCard;
    private TextView txtSelCount, btnSelPlay, sentNoteQuote;
    private TextView noteCardTitle, noteCardQuote, noteCardText;
    /** 选句「查询」（查询面板、全屏解读、半屏网页；查询一期） */
    private ReaderQuery query;
    /** 写笔记时的标签与可见范围 */
    private NoteMetaEditor noteMeta;
    private View queryRow;
    /** 笔记卡片正在显示的那条笔记的段首句（-1＝没开） */
    private int cardFlat = -1;
    /** 正在编辑的笔记段 [editFirst, editLast]（-1＝没在写） */
    private int editFirst = -1, editLast = -1;
    private int jumpFlat = -1;
    private int jumpTries = 0;

    /** v1.9.0 注释开关钮与竖排固定注栏（注文/页脚/滚动容器） */
    private TextView btnRNotes;
    private View readerNoteBar;
    private TextView readerNoteText, readerNoteFooter;
    private android.widget.ScrollView readerNoteScroll;
    /** 竖排注栏上次内容键（句号＋版本＋块首），变化才重设文本，避免轮询里反复刷 */
    private String noteBarKey = null;
    /** v1.7 跟读字数小钮（跟读开时显示，如「15字」） */
    private TextView btnRFollowChars;
    /** v1.33 跟读说明浮层（点开跟读时浮出 3 秒自动消失，不占版面） */
    private PopupWindow followHintPopup;
    private final Runnable followHintDismiss = () -> dismissFollowHintBubble();
    private TextView readerPageInfo;
    private Boolean lastFollowOn = null;
    private Integer lastChunkChars = null;
    private boolean lastGapOn = false;

    // 阅读设置（各自独立持久化）
    private SharedPreferences prefs;
    private boolean useTrad, pinyinOn, vertical, gdRedOn;
    private int fontIdx;
    /** v1.9.0 注释开关与选定版本（"zhijie" 张居正（默认） / "jizhu" 朱熹 / "gengfu" 耕夫讲经典（v1.20.5）），独立持久化 */
    private boolean notesOn;
    private String notesVer = "zhijie";
    /** v1.31.0 念注听法（reader_prefs/listenNotes，与 PlayerService 同一个键、服务为真源） */
    private TextView btnRListenNotes;
    private Boolean lastListenNotes = null;
    /** 上次推给 JS 的「正在念注」触发句（去重）；-2＝还没推过 */
    private int lastNoteSpeakingFlat = -2;
    /** 本书是否有注数据（仅《大学》《中庸》内容包在 ContentRepo 挂得上注） */
    private boolean hasNotes;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private int curSentence = -1;
    /** v1.8.2 小句高亮：当前句内小句序号（与 JS wantClause 同步）与跟读模式推送去重 */
    private int curClause = -1;
    private Boolean followModePushed = null;
    /** 跟读模式的手动滚动闩锁（旧口径：暂停跟随 6 秒后自动恢复）——v1.19.0 起
     *  只服务于跟读模式；普通播放改走下面的 FollowGate 状态机 */
    private boolean followPaused = false;
    private long followResumeAt = 0;
    /** v1.19.0 阅读跟随状态机（普通播放）：进跟随只有点「跟随」钮／暂停变播放
     *  两路，退出只有手滑一路；初始不跟随，进阅读页不自动进入 */
    private final FollowGate followGate = new FollowGate();
    /** 上一轮轮询时「本曲目正在播放」的状态，用于捕捉暂停→播放边沿 */
    private boolean prevPlayingMine = false;
    private boolean followBtnShown = false;
    private Boolean followGatePushed = null;
    private boolean finishDialogShowing = false;
    private String lastToggleLabel = null;
    private String lastSpeedLabel = null;
    /** v1.46.1：章监测状态行（与主页播放卡同口径，轮询里变更才刷） */
    private TextView txtReaderMonitorState;
    private String lastMonitorLine = null;

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            pollOnce();
            handler.postDelayed(this, 150);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_reader);
        store = Store.get(this);

        String trackId = getIntent().getStringExtra(EXTRA_TRACK_ID);
        track = store.findTrack(trackId);
        // 导入阅读器第 3 步：导入文档没有音频曲目，经伪曲目（contentId＝ud_ id、
        // 不入书库）进同一个阅读页，不另开渲染分叉（DESIGN §3.3）
        if (track == null && DocRegistry.isUserDoc(trackId)) {
            track = DocStore.get(this).pseudoTrack(trackId);
            docMode = track != null;
        }
        if (track == null) {
            finish();
            return;
        }
        // v1.5：论语按篇打开——bookForTrack 对论语曲目返回只含该篇的 Book（篇内时间轴）
        book = ContentRepo.bookForTrack(this, track);
        if (book == null) {
            Toast.makeText(this, "该音频暂无原文", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        scale = ContentRepo.scaleFor(track, book);
        buildTimeline();
        for (ContentRepo.Sentence s : book.flat) {
            if (s.noteZj != null || s.noteJz != null || s.noteGf != null || s.noteDd != null) { hasNotes = true; break; }
        }

        prefs = getSharedPreferences("reader_prefs", MODE_PRIVATE);
        useTrad = prefs.getBoolean("trad", true);
        pinyinOn = prefs.getBoolean("pinyin", true);
        gdRedOn = prefs.getBoolean("gdRed", true);
        vertical = prefs.getBoolean("vertical", false);
        fontIdx = prefs.getInt("font", 1);
        notesOn = prefs.getBoolean("notes", false);
        notesVer = prefs.getString("notesVer", "zhijie");

        topBar = findViewById(R.id.readerTopBar);
        bottomBar = findViewById(R.id.readerBottomBar);
        btnRToggle = findViewById(R.id.btnRToggle);
        btnRSpeed = findViewById(R.id.btnRSpeed);
        btnRLoop = findViewById(R.id.btnRLoop);
        btnRFollow = findViewById(R.id.btnRFollow);
        btnRFollowChars = findViewById(R.id.btnRFollowChars);
        btnRRecite = findViewById(R.id.btnRRecite);
        txtReaderMonitorState = findViewById(R.id.txtReaderMonitorState);
        sentPanel = findViewById(R.id.sentPanel);
        sentNoteEditRow = findViewById(R.id.sentNoteEditRow);
        selTopBar = findViewById(R.id.selTopBar);
        selActionRow = findViewById(R.id.selActionRow);
        txtSelCount = findViewById(R.id.txtSelCount);
        btnSelPlay = findViewById(R.id.btnSelPlay);
        noteView = findViewById(R.id.noteView);
        sentNoteMeta = findViewById(R.id.sentNoteMeta);
        btnNotePeek = findViewById(R.id.btnNotePeek);
        sentNotePeek = findViewById(R.id.sentNotePeek);
        sentNotePeekText = findViewById(R.id.sentNotePeekText);
        btnNotePlay = findViewById(R.id.btnNotePlay);
        sentNoteQuote = findViewById(R.id.sentNoteQuote);
        noteCard = findViewById(R.id.noteCard);
        noteCardTitle = findViewById(R.id.noteCardTitle);
        noteCardQuote = findViewById(R.id.noteCardQuote);
        noteCardText = findViewById(R.id.noteCardText);
        sentNoteEdit = findViewById(R.id.sentNoteEdit);
        btnSentNote = findViewById(R.id.btnSentNote);
        btnMark1 = findViewById(R.id.btnMark1);
        btnMark2 = findViewById(R.id.btnMark2);
        btnMark3 = findViewById(R.id.btnMark3);
        btnRNotes = findViewById(R.id.btnRNotes);
        btnRListenNotes = findViewById(R.id.btnRListenNotes);
        readerNoteBar = findViewById(R.id.readerNoteBar);
        readerNoteText = findViewById(R.id.readerNoteText);
        readerNoteFooter = findViewById(R.id.readerNoteFooter);
        readerNoteScroll = findViewById(R.id.readerNoteScroll);
        readerPageInfo = findViewById(R.id.readerPageInfo);
        btnRAa = findViewById(R.id.btnRAa);
        btnFollow = findViewById(R.id.btnFollow);
        TextView title = findViewById(R.id.readerTitle);
        title.setText(track.title);
        if (docMode) applyDocMode();

        web = findViewById(R.id.readerWeb);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setTextZoom(100);
        ws.setBuiltInZoomControls(false);
        ws.setDisplayZoomControls(false);
        web.addJavascriptInterface(new Bridge(), "Bridge");
        web.setWebViewClient(new android.webkit.WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                // 轮询可能早于页面渲染完成：加载完后把当前句高亮补发一次，避免错过
                if (curSentence >= 0) {
                    web.evaluateJavascript("setCur(" + curSentence + ",false)", null);
                }
                // v1.19.0：页面（重）加载后把跟随态补推给 JS（竖排重分页锚点要用）
                followGatePushed = followGate.isFollowing();
                web.evaluateJavascript("setFollowGate(" + followGate.isFollowing() + ")", null);
                // v1.16.0：注入本书的句子标记（render 分批完成时 JS 会再重放一次）
                pushMarksToWeb();
                pushNotesToWeb();
                // v1.16.0 复习页跳转：目标句可能在分批渲染的后段，等它出现再定位
                if (jumpFlat >= 0) {
                    jumpTries = 0;
                    handler.postDelayed(jumpAttempt, 350);
                }
            }
        });
        web.loadDataWithBaseURL(null, buildHtml(), "text/html", "UTF-8", null);

        findViewById(R.id.btnReaderBack).setOnClickListener(v -> finish());
        btnFollow.setOnClickListener(v -> onFollowButtonTap());
        btnRToggle.setOnClickListener(v -> onToggleThisTrack());
        findViewById(R.id.btnRBack15).setOnClickListener(v -> sendSeekRel(-15000));
        findViewById(R.id.btnRFwd15).setOnClickListener(v -> sendSeekRel(15000));
        speedPanelWrap = findViewById(R.id.speedPanelWrap);
        speedPanel = new SpeedPanelView(this, store, speedApplier);
        ((LinearLayout) speedPanelWrap).addView(speedPanel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        btnRSpeed.setOnClickListener(v -> toggleSpeedPanel());
        // UI 简化 v1.46.0：原「循环 开/关」＋「整书/单章循环」两钮合成三态钮，
        // 点一下 关→整书→单章；读写经 LoopSettings（与首页、篇目页同一入口）
        btnRLoop.setOnClickListener(v -> {
            LoopMode m = LoopSettings.cycle(this);
            refreshBarLabels();
            Toast.makeText(this, m.toast(), Toast.LENGTH_SHORT).show();
        });
        btnRFollow.setOnClickListener(v -> {
            // 跟读开关的真源在 PlayerService（follow_prefs 持久化）；
            // 服务未启动时直接写同一份 prefs，服务起来后 onCreate 会读到
            PlayerService svc = PlayerService.instance;
            boolean now;
            if (svc != null) {
                now = !svc.followEnabled;
                svc.setFollowEnabled(now);
            } else {
                SharedPreferences fp = getSharedPreferences("follow_prefs", MODE_PRIVATE);
                now = !fp.getBoolean("enabled", false);
                fp.edit().putBoolean("enabled", now).apply();
            }
            lastFollowOn = now;
            refreshFollowButton(now);
            if (now) {
                // v1.33：开启时把跟读说明以浮层浮出 3 秒（原常驻说明行已删）；
                // 浮层文案已含原「跟读已开启」短 toast 的信息，不再叠加 toast
                showFollowHintBubble();
            } else {
                dismissFollowHintBubble();
                Toast.makeText(this, "跟读已关闭", Toast.LENGTH_SHORT).show();
            }
        });
        btnRFollowChars.setOnClickListener(v -> showChunkCharsDialog());
        btnRRecite.setOnClickListener(v -> toggleRecite());
        // 选句模式（长按进入）：顶栏 ✕＋播放钮、操作条三色＋写笔记＋查询＋更多
        // ✕：开着查询（面板/网页/解读）时只收起查询，否则退出选句
        findViewById(R.id.btnSelExit).setOnClickListener(v -> {
            if (query.mode() != ReaderQuery.Mode.NONE) query.close();
            else exitSelection();
        });
        btnSentNote.setOnClickListener(v -> startNoteEdit(selection.first(), selection.last()));
        findViewById(R.id.btnSentNoteCancel).setOnClickListener(v -> cancelNoteEdit());
        findViewById(R.id.btnSentNoteSave).setOnClickListener(v -> saveNoteEdit());
        btnMark1.setOnClickListener(v -> markSelection(NotesStore.MARK_YELLOW));
        btnMark2.setOnClickListener(v -> markSelection(NotesStore.MARK_GREEN));
        btnMark3.setOnClickListener(v -> markSelection(NotesStore.MARK_BLUE));
        queryRow = findViewById(R.id.queryRow);
        noteMeta = new NoteMetaEditor(this, findViewById(R.id.btnNoteTags),
                findViewById(R.id.btnNoteVis), findViewById(R.id.btnSentNoteSave),
                this::showNoteKeyboard);
        btnNotePlay.setOnClickListener(v -> onToggleThisTrack());
        findViewById(R.id.btnNoteAsk).setOnClickListener(v -> {
            noteMeta.dismiss();
            query.openResearch(sentNoteEditRow);
        });
        btnNotePeek.setOnClickListener(v -> setNotePeek(sentNotePeek.getVisibility() != View.VISIBLE));
        query = new ReaderQuery(this, new ReaderQuery.Host() {
            @Override
            public int[] range() {
                return selection.active() || editFirst >= 0
                        ? new int[]{editFirst >= 0 ? editFirst : selection.first(),
                        editFirst >= 0 ? editLast : selection.last()} : null;
            }

            @Override
            public String shownText(int a, int b) {
                return rangeShownText(a, b);
            }

            @Override
            public String otherScriptText(int a, int b) {
                return rangeScriptText(a, b, !useTrad);
            }

            @Override
            public String bookId() {
                return book != null && book.bookId != null ? book.bookId : String.valueOf(track.title);
            }

            @Override
            public String bookTitle() {
                return book != null && book.title != null ? book.title
                        : (track.title == null ? "" : track.title);
            }

            @Override
            public String chapterTitle(int flat) {
                return chapterTitleOf(flat);
            }

            @Override
            public String sentId(int flat) {
                return book.flat.get(flat).id;
            }

            @Override
            public void startNoteEdit(int a, int b) {
                if (editFirst < 0) ReaderActivity.this.startNoteEdit(a, b);
            }

            @Override
            public boolean isEditingNote() {
                return editFirst >= 0;
            }

            @Override
            public void appendToNote(String text) {
                String cur = sentNoteEdit.getText().toString();
                String next = cur.trim().isEmpty() ? text : cur.replaceAll("\\s+$", "") + "\n" + text;
                sentNoteEdit.setText(next);
                sentNoteEdit.setSelection(next.length());
            }

            @Override
            public void renderSelection() {
                ReaderActivity.this.renderSelection();
            }

            @Override
            public int rootHeight() {
                return findViewById(R.id.readerRoot).getHeight();
            }

            @Override
            public void focusNote() {
                showNoteKeyboard();
            }
        }, prefs);
        findViewById(R.id.btnSelQuery).setOnClickListener(v -> query.openCompose());
        findViewById(R.id.btnSelMore).setOnClickListener(this::showSelectionMore);
        btnSelPlay.setOnClickListener(v -> onToggleThisTrack());
        findViewById(R.id.btnNoteClose).setOnClickListener(v -> closeNoteCard());
        findViewById(R.id.btnNoteEdit).setOnClickListener(v -> {
            NotesStore.Item it = cardItem();
            if (it == null) return;
            int a = cardFlat;
            int b = endFlatOf(it, a);
            closeNoteCard();
            startNoteEdit(a, b);
        });
        findViewById(R.id.btnNoteDelete).setOnClickListener(v -> deleteCardNote());
        noteCardText.setMovementMethod(new android.text.method.ScrollingMovementMethod());
        sentNoteQuote.setMovementMethod(new android.text.method.ScrollingMovementMethod());
        // 正文不走系统选字：长按交给阅读页的选句模式（否则系统会弹「复制/全选/分享」浮层盖字）
        web.setLongClickable(false);
        web.setHapticFeedbackEnabled(false);
        web.setOnLongClickListener(v -> true);
        // v1.16.0 复习页跳回原句：按句子 id 在本（篇）书里定位
        String jumpSentId = getIntent().getStringExtra(EXTRA_SCROLL_SENT_ID);
        if (jumpSentId != null) {
            for (int i = 0; i < book.flat.size(); i++) {
                if (jumpSentId.equals(book.flat.get(i).id)) {
                    jumpFlat = i;
                    curSentence = i;
                    break;
                }
            }
        }
        if (jumpFlat < 0) {
            // v1.37.0 恢复上次位置：无显式跳句时，若上次停的就是本曲，
            // 定位到上次那一句（待播定位、不自动出声——播放与否仍归用户/服务）
            // v1.40.0 进度优先：flat（句）只由阅读页维护，在家听不打开阅读页时
            // posMs 已前进、flat 停在旧值——以 posMs 经时间轴推得的句为准，
            // 两处恢复从此同源；flat 只作 posMs 缺失/无时间轴时的兜底。
            // 导入阅读器第 3 步：查本书的位置（读 B 书不丢 A 书）。posMs 只对产生它的
            // 那条音频有效；句是整本坐标，换回本 Book 的局部句号（论语换篇自然落空）
            BookPositionTable.Rec lp = BookPosition.forKey(this, BookPosition.keyFor(track));
            if (lp != null) {
                int flat = -1;
                if (track.id.equals(lp.trackId) && lp.posMs > 0
                        && tStart != null && tStart.length > 0) {
                    int ti = findTimedIndex(lp.posMs);
                    if (ti >= 0) flat = tFlat[ti];
                }
                if (flat < 0) flat = BookPosition.localFlat(lp, book);
                if (flat >= 0) {
                    jumpFlat = flat;
                    curSentence = flat;
                }
            }
        }
        refreshReciteButton();
        btnRNotes.setOnClickListener(v -> {
            if (notesOn) {
                // 点关：直接关、不弹窗
                notesOn = false;
                prefs.edit().putBoolean("notes", false).apply();
                web.evaluateJavascript("setNotesOn(false)", null);
                refreshNotesButton();
                refreshNoteBar();
                return;
            }
            // 点开：无注书目不弹选版窗，提示后保持关闭
            if (!hasNotes) {
                Toast.makeText(this, "本书暂无注释数据", Toast.LENGTH_SHORT).show();
                return;
            }
            // 点开：先弹选版小窗，选定后才开启（取消则保持关闭）
            showNoteVerChooser();
        });
        btnRListenNotes.setOnClickListener(v -> {
            PlayerService svc = PlayerService.instance;
            boolean now = svc != null ? svc.noteCuesEnabled
                    : prefs.getBoolean("listenNotes", false);
            if (now) {
                setListenNotes(false);
                return;
            }
            if (!hasNotes) {
                Toast.makeText(this, "本书暂无注释数据", Toast.LENGTH_SHORT).show();
                return;
            }
            // 开之前先保本书＋当前版本的注音频包就绪：就绪直接开，未就绪走下载引导
            if (TtsPackStore.isReady(this, book.bookId, notesVer)) {
                setListenNotes(true);
            } else {
                ensureNotePackThenEnable();
            }
        });
        btnRAa.setOnClickListener(this::showDisplayMenu);
        refreshBarLabels();
        boolean fOn = PlayerService.instance != null
                ? PlayerService.instance.followEnabled
                : getSharedPreferences("follow_prefs", MODE_PRIVATE).getBoolean("enabled", false);
        lastFollowOn = fOn;
        refreshFollowButton(fOn);
        refreshNotesButton();
        refreshNoteBar();
        applyButtonVisibility();
    }

    /**
     * v1.11.0 按总设置页的显隐键（reader_prefs show*Btn，默认全显示）设第二排
     * 按钮 visibility。藏钮只藏入口：功能状态本身照常生效（如默认竖排仍是竖排、
     * 注释开着仍开着），用户回设置把钮打开即可继续操作。例外是跟读与识读——
     * 正在进行时把钮藏掉会让用户无处退出，故先退出该模式再藏钮
     * （防困死）。onCreate 与 onResume 各调一次，设置改完回来即生效。
     */
    private void applyButtonVisibility() {
        if (prefs == null) return;
        // UI 简化 v1.46.0：四个显示设置收进「Aa」菜单，菜单里按各自显隐键出项；
        // 四项全藏时「Aa」本身也藏
        btnRAa.setVisibility(anyDisplayItemShown() ? View.VISIBLE : View.GONE);
        btnRNotes.setVisibility(prefs.getBoolean("showNotesBtn", true)
                ? View.VISIBLE : View.GONE);
        boolean showFollow = prefs.getBoolean("showFollowBtn", true);
        if (!showFollow) {
            PlayerService svc = PlayerService.instance;
            boolean fOn = svc != null ? svc.followEnabled
                    : getSharedPreferences("follow_prefs", MODE_PRIVATE)
                            .getBoolean("enabled", false);
            if (fOn) {
                if (svc != null) svc.setFollowEnabled(false);
                else getSharedPreferences("follow_prefs", MODE_PRIVATE)
                        .edit().putBoolean("enabled", false).apply();
                lastFollowOn = false;
                refreshFollowButton(false); // 连带藏起字数小钮
            }
        }
        btnRFollow.setVisibility(showFollow ? View.VISIBLE : View.GONE);
        boolean showRecite = prefs.getBoolean("showReciteBtn", true);
        if (!showRecite && reciteOn) stopRecite(); // 防困死：同跟读，藏钮前先停识读
        btnRRecite.setVisibility(showRecite ? View.VISIBLE : View.GONE);
        boolean showListenNotes = prefs.getBoolean("showListenNotesBtn", true);
        if (!showListenNotes) {
            // 防困死：同跟读，藏钮前先把听法关掉，别让念注开着却无处关
            PlayerService svc = PlayerService.instance;
            boolean lnOn = svc != null ? svc.noteCuesEnabled
                    : prefs.getBoolean("listenNotes", false);
            if (lnOn) {
                if (svc != null) svc.setNoteCuesEnabled(false);
                else prefs.edit().putBoolean("listenNotes", false).apply();
                lastListenNotes = false;
                refreshListenNotesButton(false);
            }
        }
        btnRListenNotes.setVisibility(showListenNotes ? View.VISIBLE : View.GONE);
    }

    /** v1.9.0 注释开关钮呈现：与跟读钮同口径（开＝朱砂实心 pill＋白字加粗，关＝无底浅字） */
    private void refreshNotesButton() {
        ToggleChip.apply(btnRNotes, "注", notesOn); // v1.46.0：不写「开/关」，亮起＝开
    }

    /**
     * v1.10.2 选版小窗：只在用户亲手点开「注释」时弹（页面重建恢复开态不走这里）。
     * 四个版本各一块（v1.29.0 加入 lunyu.ai 白话导读）：标题＋一小行说明；上次所选带 ✓ 并高亮。点某一块即
     * 选定＋关窗＋开启注释（一步完成）；「取消」或点外关闭则保持关闭、什么都不改。
     */
    private void showNoteVerChooser() {
        float density = getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int padH = (int) (20 * density), padTop = (int) (14 * density), padBot = (int) (6 * density);
        root.setPadding(padH, padTop, padH, padBot);
        root.addView(noteVerOption(density, "zhijie",
                "张居正《四书直解》",
                "明朝首辅给十岁小皇帝讲课的讲稿，近乎白话，讲得细。适合第一次读、想轻松读懂的人。"));
        View gap = new View(this);
        root.addView(gap, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (int) (10 * density)));
        root.addView(noteVerOption(density, "jizhu",
                "朱熹《四书章句集注》",
                "南宋朱熹的注本，八百年读书人的标准，文言短注、义理最全。适合文言有底子、想看原汁原味的人。"));
        View gap2 = new View(this);
        root.addView(gap2, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (int) (10 * density)));
        root.addView(noteVerOption(density, "gengfu",
                "耕夫讲经典",
                "把《大学》逐句讲透的讲录整理，白话细密、处处落到修身做人。适合想听人把经文讲活、再对照自己日子的人。"));
        View gap3 = new View(this);
        root.addView(gap3, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (int) (10 * density)));
        root.addView(noteVerOption(density, "daodu",
                "lunyu.ai 白话导读",
                "《论语》专用：逐章译成现代白话，只讲大意、几乎不绕，适合先求顺畅读懂的同学。少数长章站方只给了前半段导读。导读来源：lunyu.ai。"));
        final AlertDialog[] dlg = new AlertDialog[1];
        for (int i = 0; i < root.getChildCount(); i++) {
            final View child = root.getChildAt(i);
            Object tag = child.getTag();
            if (tag instanceof String) {
                final String ver = (String) tag;
                child.setOnClickListener(v -> {
                    applyNoteVerAndEnable(ver);
                    if (dlg[0] != null) dlg[0].dismiss();
                });
            }
        }
        dlg[0] = new AlertDialog.Builder(this)
                .setTitle("选择注释版本")
                .setView(root)
                .setNegativeButton("取消", null)
                .show();
    }

    /** 选版窗里的一块选项：整块可点；是上次所选时带 ✓ 且底色高亮 */
    private View noteVerOption(float density, String ver, String title, String desc) {
        boolean selected = ver.equals(notesVer);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setTag(ver);
        int pad = (int) (12 * density);
        box.setPadding(pad, (int) (10 * density), pad, (int) (10 * density));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(10 * density);
        bg.setColor(selected ? 0xFFF1E2C4 : 0xFFF7F2E9);
        bg.setStroke((int) density, selected ? 0xFFA97C2C : 0xFFD8CDB4);
        box.setBackground(bg);
        TextView t = new TextView(this);
        t.setText((selected ? "✓ " : "") + title);
        t.setTextSize(16);
        t.setTextColor(0xFF26221C);
        t.setTypeface(null, Typeface.BOLD);
        box.addView(t);
        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextSize(12);
        d.setTextColor(0xFF6E6455);
        d.setLineSpacing(0, 1.3f);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = (int) (4 * density);
        d.setLayoutParams(dlp);
        box.addView(d);
        return box;
    }

    /** 选版确定：持久化版本＋开态，回推 JS 按新版本重填注块并显示，再刷新钮与竖排注栏 */
    private void applyNoteVerAndEnable(String ver) {
        notesVer = ver;
        notesOn = true;
        prefs.edit().putString("notesVer", ver).putBoolean("notes", true).apply();
        web.evaluateJavascript("setNotesVer('" + ver + "')", null);
        web.evaluateJavascript("setNotesOn(true)", null);
        noteBarKey = null;
        // v1.31.0：念注触发表按选定版本建，版本变了让服务作废重建
        if (PlayerService.instance != null) PlayerService.instance.invalidateNoteCues();
        // 念注开着时换了版本：新版本的音频包没下就走下载引导（取消/失败会关掉听法）
        boolean listenOn = PlayerService.instance != null
                ? PlayerService.instance.noteCuesEnabled
                : prefs.getBoolean("listenNotes", false);
        if (listenOn && !TtsPackStore.isReady(this, book.bookId, ver)) {
            ensureNotePackThenEnable();
        }
        refreshNotesButton();
        refreshNoteBar();
    }

    /** v1.31.0 念注听法开关的唯一落点：服务在场走服务（服务落盘 prefs），否则直写 prefs */
    private void setListenNotes(boolean on) {
        PlayerService svc = PlayerService.instance;
        if (svc != null) svc.setNoteCuesEnabled(on);
        else prefs.edit().putBoolean("listenNotes", on).apply();
        lastListenNotes = on;
        refreshListenNotesButton(on);
        if (on && svc != null) svc.invalidateNoteCues(); // 包刚下好：重建触发表重新命中
    }

    private String noteVerDisplayName(String ver) {
        switch (ver) {
            case "zhijie":
                return "张居正《四书直解》";
            case "jizhu":
                return "朱熹《四书章句集注》";
            case "gengfu":
                return "耕夫讲经典";
            case "daodu":
                return "lunyu.ai 白话导读";
            default:
                return ver;
        }
    }

    private static String fmtPackSize(long bytes) {
        if (bytes >= 1024 * 1024) {
            return String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0);
        }
        return Math.max(1, bytes / 1024) + " KB";
    }

    /**
     * v1.31.0 开念注前的音频包引导：查包索引（shixi-models 仓，与识读模型
     * 同仓）→ 确认框（写明书名/版本/大小）→ 带进度下载 → 成功才真正打开
     * 听法。包未上架、用户取消、下载失败都保持关闭（已开着换版本时则
     * 关掉）并如实提示；失败给「重试」。包只存 App 私有目录，下好离线可听。
     */
    private void ensureNotePackThenEnable() {
        final String bookId = book.bookId;
        final String ver = notesVer;
        final android.app.ProgressDialog wait = new android.app.ProgressDialog(this);
        wait.setMessage("正在查询注释音频包…");
        wait.setCancelable(false);
        wait.show();
        new Thread(() -> {
            TtsPackStore.Index idx = null;
            String err = null;
            try {
                idx = TtsPackStore.fetchIndex(this);
            } catch (Exception e) {
                err = e.getMessage();
            }
            final TtsPackStore.Index fIdx = idx;
            final String fErr = err;
            runOnUiThread(() -> {
                wait.dismiss();
                if (isFinishing()) return;
                if (fIdx == null) {
                    new AlertDialog.Builder(this).setTitle("没查到音频包")
                            .setMessage("查询注释音频包失败" + (fErr != null ? "：" + fErr : "")
                                    + "。网络好了再试一次。")
                            .setPositiveButton("重试", (d, w) -> ensureNotePackThenEnable())
                            .setNegativeButton("先不开了", (d, w) -> setListenNotes(false))
                            .show();
                    return;
                }
                TtsPackStore.PackEntry e = fIdx.find(bookId, ver);
                if (e == null) {
                    Toast.makeText(this, "《" + book.title + "》的「" + noteVerDisplayName(ver)
                            + "」注释音频包还没备好，过几天再试", Toast.LENGTH_LONG).show();
                    setListenNotes(false);
                    return;
                }
                new AlertDialog.Builder(this).setTitle("下载注释音频包")
                        .setMessage("听「正文＋注释」，要先把这本书的注释音频下载到手机：\n《"
                                + book.title + "》· " + noteVerDisplayName(ver)
                                + "，约 " + fmtPackSize(e.size)
                                + "\n下好后存在手机本地，之后离线也能听。")
                        .setPositiveButton("下载", (d, w) -> downloadNotePack(fIdx, e))
                        .setNegativeButton("先不开了", (d, w) -> setListenNotes(false))
                        .show();
            });
        }).start();
    }

    private void downloadNotePack(final TtsPackStore.Index idx, final TtsPackStore.PackEntry e) {
        final android.app.ProgressDialog pd = new android.app.ProgressDialog(this);
        pd.setTitle("下载注释音频包");
        pd.setMessage("《" + book.title + "》· " + noteVerDisplayName(e.version));
        pd.setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL);
        pd.setMax(100);
        pd.setCancelable(false);
        pd.show();
        new Thread(() -> {
            String err = null;
            try {
                TtsPackStore.downloadPack(this, e, idx.tree, (done, total) ->
                        runOnUiThread(() -> {
                            if (total > 0) pd.setProgress((int) (done * 100 / total));
                        }));
            } catch (Exception ex) {
                err = ex.getMessage();
            }
            final String fErr = err;
            runOnUiThread(() -> {
                pd.dismiss();
                if (isFinishing()) return;
                if (fErr == null) {
                    setListenNotes(true);
                    Toast.makeText(this, "音频包下好了，播放时会把注释念出来",
                            Toast.LENGTH_SHORT).show();
                } else {
                    new AlertDialog.Builder(this).setTitle("下载失败")
                            .setMessage(String.valueOf(fErr))
                            .setPositiveButton("重试", (d, w) -> downloadNotePack(idx, e))
                            .setNegativeButton("先不开了", (d, w) -> setListenNotes(false))
                            .show();
                }
            });
        }).start();
    }

    /** v1.31.0 念注听法钮呈现：与注释钮同口径（开＝朱砂实心 pill＋白字加粗，关＝无底浅字） */
    private void refreshListenNotesButton(boolean on) {
        ToggleChip.apply(btnRListenNotes, "念注", on);
    }

    /** 本句要显示的注：优先选定版本，无块覆盖才按固定次序回退其他家；
     *  usedVer[0] 回报实际用的哪家（"zhijie"/"jizhu"/"gengfu"/"daodu"） */
    private ContentRepo.NoteRef displayNote(ContentRepo.Sentence s, String[] usedVer) {
        String[] all = {"zhijie", "jizhu", "gengfu", "daodu"};
        java.util.List<String> order = new java.util.ArrayList<>();
        order.add(notesVer);
        for (String v : all) {
            if (!v.equals(notesVer)) order.add(v);
        }
        for (String v : order) {
            ContentRepo.NoteRef r = "zhijie".equals(v) ? s.noteZj
                    : "jizhu".equals(v) ? s.noteJz
                    : "gengfu".equals(v) ? s.noteGf : s.noteDd;
            if (r != null) {
                usedVer[0] = v;
                return r;
            }
        }
        return null;
    }

    /** 注栏页脚的版本名（实际显示的那家）；v1.30.0 起导读一家不出页脚行
     *  （返回空串，注栏页脚整行隐藏；出处只在选版窗的版本名与说明里出现） */
    private static String noteVerLabel(String ver) {
        if ("jizhu".equals(ver)) return "朱熹的版本";
        if ("gengfu".equals(ver)) return "耕夫讲经典";
        if ("daodu".equals(ver)) return "";
        return "张居正的版本";
    }

    /** 注栏页脚落字：空文案整行隐藏（导读一家无页脚），非空才显示 */
    private void setNoteFooter(String lab) {
        readerNoteFooter.setText(lab);
        readerNoteFooter.setVisibility(
                lab == null || lab.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /**
     * v1.9.0 竖排固定注栏刷新：仅「竖排＋注释开＋本书有注」时可见（横排注在页内）。
     * 内容＝当前句的注（与页内同口径：选定版本优先、缺则回退、页脚标实际版本与块范围）；
     * 无当前句时给占位说明。内容键（句号/版本/块首）不变则不重设文本，轮询里可每拍调用。
     */
    private void refreshNoteBar() {
        if (readerNoteBar == null) return;
        // v1.31.0：正在念注时注栏钉在被念的那块上——正文位置停在块末句尾，
        // 当前句判定可能已滑到下一句，注栏跟着滑就与耳朵里听到的对不上；
        // 且竖排下即使注释显示关着也临时亮出注栏（在听的注要能对上眼）
        PlayerService svc0 = PlayerService.instance;
        int speakFlat = -1;
        if (svc0 != null && svc0.current != null && svc0.current.id.equals(track.id)) {
            speakFlat = svc0.noteSpeakingFlat();
        }
        boolean speaking = speakFlat >= 0 && speakFlat < book.flat.size();
        boolean show = vertical && hasNotes && (notesOn || speaking);
        readerNoteBar.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) {
            noteBarKey = null;
            return;
        }
        int effSentence = speaking ? speakFlat : curSentence;
        String defLab = noteVerLabel(notesVer);
        if (effSentence < 0 || effSentence >= book.flat.size()) {
            String key = "ph|" + notesVer;
            if (!key.equals(noteBarKey)) {
                noteBarKey = key;
                readerNoteText.setText("播放或点按一句，这里显示这一句的注释。");
                setNoteFooter(defLab);
                readerNoteScroll.scrollTo(0, 0);
            }
            return;
        }
        String[] usedVer = new String[1];
        ContentRepo.NoteRef ref = displayNote(book.flat.get(effSentence), usedVer);
        if (ref == null) {
            String key = "none|" + effSentence;
            if (!key.equals(noteBarKey)) {
                noteBarKey = key;
                readerNoteText.setText("本句暂无注释。");
                setNoteFooter(defLab);
                readerNoteScroll.scrollTo(0, 0);
            }
            return;
        }
        String key = effSentence + "|" + notesVer + "|" + ref.startFlat + (speaking ? "|spk" : "");
        if (!key.equals(noteBarKey)) {
            noteBarKey = key;
            readerNoteText.setText(ref.text);
            String lab = noteVerLabel(usedVer[0]);
            if (!lab.isEmpty() && ref.endFlat > ref.startFlat) {
                lab += " · 本注管第 " + (ref.startFlat + 1) + "–" + (ref.endFlat + 1) + " 句";
            }
            if (speaking) {
                lab = lab.isEmpty() ? "正在朗读注释" : lab + " · 正在朗读注释";
            }
            setNoteFooter(lab);
            readerNoteScroll.scrollTo(0, 0);
        }
    }

    /** 跟读开关钮呈现：开＝朱砂实心 pill＋白字加粗（与速度/循环的浅金文字明显区分），关＝无底浅金字 */
    private void refreshFollowButton(boolean on) {
        ToggleChip.apply(btnRFollow, "跟读", on);
        refreshFollowExtras(on);
    }

    /** 当前每段字数：服务在场以服务为准，否则读 follow_prefs（默认 15，0＝整句） */
    private int chunkCharsNow() {
        PlayerService svc = PlayerService.instance;
        if (svc != null) return svc.followChunkChars;
        return getSharedPreferences("follow_prefs", MODE_PRIVATE).getInt("chunkChars", 15);
    }

    private static String chunkLabel(int chars) {
        return chars <= 0 ? "整句" : chars + "字";
    }

    /** v1.7：字数小钮只在跟读开启时出现（v1.33 起底部说明行已删，说明改走浮层） */
    private void refreshFollowExtras(boolean on) {
        int chars = chunkCharsNow();
        lastChunkChars = chars;
        if (btnRFollowChars != null) {
            btnRFollowChars.setVisibility(on ? View.VISIBLE : View.GONE);
            btnRFollowChars.setText(chunkLabel(chars));
        }
    }

    /** v1.33 跟读说明浮层：用户点开跟读开关时，在播放栏上方浮出这段说明，
     *  3 秒后自动消失；不占版面、不常驻。文案与旧常驻说明行一致（档位字样随当前字数走） */
    private void showFollowHintBubble() {
        dismissFollowHintBubble();
        if (btnRFollow == null) return;
        float density = getResources().getDisplayMetrics().density;
        TextView tv = new TextView(this);
        tv.setText("跟读：播一段、停一段（停顿是所播时长的 1.5 倍），"
                + "到段末自动停下等你复诵；点『" + chunkLabel(chunkCharsNow())
                + "』可改每段字数，短句会自动合并、长句会按标点拆开。");
        tv.setTextSize(12);
        tv.setTextColor(0xFFF3ECDC);
        tv.setLineSpacing(0, 1.3f);
        int padH = (int) (14 * density), padV = (int) (10 * density);
        tv.setPadding(padH, padV, padH, padV);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xE63B342A);
        bg.setCornerRadius(10 * density);
        tv.setBackground(bg);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int maxW = screenW - (int) (32 * density);
        tv.setMaxWidth(maxW);
        PopupWindow pw = new PopupWindow(tv, ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, false);
        pw.setOutsideTouchable(true);
        tv.measure(View.MeasureSpec.makeMeasureSpec(maxW, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int[] loc = new int[2];
        btnRFollow.getLocationInWindow(loc);
        int x = Math.max((int) (16 * density), (screenW - tv.getMeasuredWidth()) / 2);
        int y = Math.max(0, loc[1] - tv.getMeasuredHeight() - (int) (10 * density));
        pw.showAtLocation(btnRFollow, Gravity.NO_GRAVITY, x, y);
        followHintPopup = pw;
        handler.postDelayed(followHintDismiss, 3000);
    }

    /** 收起跟读说明浮层（3 秒到时、关跟读、页面销毁时调用） */
    private void dismissFollowHintBubble() {
        handler.removeCallbacks(followHintDismiss);
        if (followHintPopup != null) {
            followHintPopup.dismiss();
            followHintPopup = null;
        }
    }

    /** 每段字数选择：10/15/20/25 字或整句（不分段）；选中即由服务重算分段继续 */
    private void showChunkCharsDialog() {
        final int[] values = {10, 15, 20, 25, 0};
        String[] labels = {"10字", "15字", "20字", "25字", "整句（不分段）"};
        int cur = chunkCharsNow();
        int checked = 1;
        for (int i = 0; i < values.length; i++) if (values[i] == cur) checked = i;
        new AlertDialog.Builder(this)
                .setTitle("每段字数")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    int v = values[which];
                    PlayerService svc = PlayerService.instance;
                    if (svc != null) svc.setFollowChunkChars(v);
                    else getSharedPreferences("follow_prefs", MODE_PRIVATE)
                            .edit().putInt("chunkChars", v).apply();
                    lastChunkChars = v;
                    boolean on = PlayerService.instance != null
                            ? PlayerService.instance.followEnabled
                            : getSharedPreferences("follow_prefs", MODE_PRIVATE)
                                    .getBoolean("enabled", false);
                    refreshFollowButton(on);
                    d.dismiss();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 有时间句子拉成数组：缩放后时间天然随阅读顺序递增（内容包已校验单调） */
    private void buildTimeline() {
        List<Long> starts = new ArrayList<>();
        List<Long> ends = new ArrayList<>();
        List<Integer> flats = new ArrayList<>();
        for (int i = 0; i < book.flat.size(); i++) {
            ContentRepo.Sentence s = book.flat.get(i);
            if (s.noAudio || s.startMs < 0) continue;
            starts.add(Math.round(s.startMs * scale));
            ends.add(Math.round(s.endMs * scale));
            flats.add(i);
        }
        tStart = new long[starts.size()];
        tEnd = new long[starts.size()];
        tFlat = new int[starts.size()];
        for (int i = 0; i < starts.size(); i++) {
            tStart[i] = starts.get(i);
            tEnd[i] = ends.get(i);
            tFlat[i] = flats.get(i);
        }
    }

    private String buildHtml() {
        try {
            InputStream in = getAssets().open("reader.html");
            String tpl = IoUtil.readUtf8(in);
            StringBuilder cls = new StringBuilder("fs").append(fontIdx);
            if (!pinyinOn) cls.append(" nopy");
            if (gdRedOn) cls.append(" gdon");
            if (vertical) cls.append(" vert");
            if (notesOn) cls.append(" noteson");
            return tpl.replace("__CLASSES__", cls.toString())
                    .replace("__TRAD__", String.valueOf(useTrad))
                    .replace("__NOTES_VER__", notesVer)
                    .replace("__DOC_MODE__", String.valueOf(docMode))
                    .replace("__BOOK_JSON__", book.rawJson);
        } catch (Exception e) {
            return "<html><body>原文加载失败</body></html>";
        }
    }

    // ---------- 播放控制 ----------
    private void sendService(String action, String trackId, long seekPos) {
        Intent i = new Intent(this, PlayerService.class).setAction(action);
        if (trackId != null) i.putExtra(PlayerService.EXTRA_TRACK_ID, trackId);
        if (action.equals(PlayerService.ACTION_PLAY_TRACK_AT))
            i.putExtra(PlayerService.EXTRA_SEEK_POS, seekPos);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i);
        else startService(i);
    }

    private void playAtSentence(int flatIdx) {
        ContentRepo.Sentence s = book.flat.get(flatIdx);
        long pos = Math.max(0, Math.round(s.startMs * scale) - 150);
        PlayerService svc = PlayerService.instance;
        if (svc != null) svc.playTrackAt(track, pos);
        else sendService(PlayerService.ACTION_PLAY_TRACK_AT, track.id, pos);
    }

    private void onToggleThisTrack() {
        if (docMode) {
            onToggleDoc();
            return;
        }
        PlayerService svc = PlayerService.instance;
        if (svc != null && svc.current != null && svc.current.id.equals(track.id)) {
            sendService(PlayerService.ACTION_TOGGLE, null, 0);
        } else {
            sendService(PlayerService.ACTION_PLAY_TRACK, track.id, 0);
        }
    }

    private void sendSeekRel(long deltaMs) {
        PlayerService svc = PlayerService.instance;
        if (svc != null && svc.current != null && svc.current.id.equals(track.id)) {
            Intent i = new Intent(this, PlayerService.class)
                    .setAction(PlayerService.ACTION_SEEK_REL)
                    .putExtra(PlayerService.EXTRA_SEEK_DELTA, deltaMs);
            startService(i);
        }
    }

    /** v1.33.0：点底栏速度数字＝展开/收起倍速面板（与主页同一 SpeedPanelView）；
     *  旧「点一下轮换到下一档」已废——预设与自定义都在面板里一次选定 */
    private void toggleSpeedPanel() {
        if (speedPanelWrap.getVisibility() == View.VISIBLE) {
            speedPanel.collapse();
            speedPanelWrap.setVisibility(View.GONE);
        } else {
            speedPanel.refresh();
            speedPanelWrap.setVisibility(View.VISIBLE);
        }
    }

    // ---------- 轮询：当前句高亮/跟随 + 播放栏状态 ----------
    /** 导入文档模式：伪曲目、无音频 */
    private boolean docMode = false;
    /** 导入文档已落盘的读到哪（局部句号），去重用 */
    private int docReadFlat = -1;

    /**
     * 导入文档模式的界面：播放行只留「倍速 / 朗读 ▶ / 循环」（第 4 步：Kokoro 朗读源，
     * 倍速与循环和音频共用全局设置）；±15 秒以毫秒为前提，朗读源按句走，藏起。
     * 听读工具行（注释/念注/跟读/识读）整行藏起，章监测状态行也藏——这些都以音频
     * 曲目为前提，听读与识读接入分别在第 5、6 步。保留「Aa」显示设置与竖排页码。
     */
    private void applyDocMode() {
        View back15 = findViewById(R.id.btnRBack15);
        if (back15 != null) back15.setVisibility(View.GONE);
        View fwd15 = findViewById(R.id.btnRFwd15);
        if (fwd15 != null) fwd15.setVisibility(View.GONE);
        View toolRow = (View) btnRNotes.getParent();
        if (toolRow != null) toolRow.setVisibility(View.GONE);
        if (txtReaderMonitorState != null) txtReaderMonitorState.setVisibility(View.GONE);
        btnFollow.setVisibility(View.GONE);
    }

    /** 本页文档正在被朗读源读（读到哪由服务落盘、本页跟句高亮） */
    private boolean docReadAloudHere(PlayerService svc) {
        return docMode && svc != null && track.contentId != null
                && track.contentId.equals(svc.readAloudBookId());
    }

    /** 文档模式的朗读钮：本书在读就播停切换，否则从读到哪起读 */
    private void onToggleDoc() {
        PlayerService svc = PlayerService.instance;
        if (docReadAloudHere(svc)) {
            sendService(PlayerService.ACTION_TOGGLE, null, 0);
            return;
        }
        int start = docReadFlat >= 0 ? docReadFlat : (jumpFlat >= 0 ? jumpFlat : 0);
        Intent i = new Intent(this, PlayerService.class)
                .setAction(PlayerService.ACTION_PLAY_DOC)
                .putExtra(PlayerService.EXTRA_DOC_ID, track.contentId)
                .putExtra(PlayerService.EXTRA_DOC_FLAT, start);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i);
        else startService(i);
    }

    /** 文档模式轮询：朗读中跟句高亮，朗读钮与倍速标签同步 */
    private int lastDocAloudFlat = -1;

    private void pollDoc() {
        PlayerService svc = PlayerService.instance;
        boolean here = docReadAloudHere(svc);
        if (here) {
            int f = svc.readAloudFlat();
            if (f >= 0 && f != lastDocAloudFlat && book != null && f < book.flat.size()) {
                lastDocAloudFlat = f;
                curSentence = f;
                docReadFlat = f; // 服务已按句落盘；本页去重键跟上，免得滚动回报重复写
                web.evaluateJavascript("setCur(" + f + ",true)", null);
            }
        } else {
            lastDocAloudFlat = -1;
        }
        String toggleLabel = (here && svc.isSessionPlaying()) ? "❚❚" : "▶";
        if (!toggleLabel.equals(lastToggleLabel)) {
            lastToggleLabel = toggleLabel;
            btnRToggle.setText(toggleLabel);
            if (inSelectionMode() || editFirst >= 0) refreshSelectionButtons();
        }
        String speedLabel = speedLabelOf(store.speed);
        if (!speedLabel.equals(lastSpeedLabel)) {
            lastSpeedLabel = speedLabel;
            btnRSpeed.setText(speedLabel);
        }
    }

    private void pollOnce() {
        // 导入文档没有音频：不武装推进门；朗读源在读时跟句高亮（第 4 步），
        // 不读时读到哪由 JS 按滚动回报（docPos）
        if (docMode) {
            pollDoc();
            return;
        }
        PlayerService svc = PlayerService.instance;
        boolean mine = svc != null && svc.current != null && svc.current.id.equals(track.id);
        // v1.37.0 推进门：本页在前台且显示的就是当前曲才武装；pending 出现即弹框
        if (svc != null) {
            svc.chapterGateArmed = mine && !isFinishing();
            checkChapterAdvancePopup(svc, mine);
        }
        // v1.46.1：章监测状态行（仅本页曲目是当前曲时显示服务口径，否则提示未开启）
        if (txtReaderMonitorState != null) {
            String line = mine ? svc.monitorStatusLine() : "自动记遍：未开启";
            if (!line.equals(lastMonitorLine)) {
                lastMonitorLine = line;
                txtReaderMonitorState.setText(line);
            }
        }
        // v1.37.0：读会话级状态——念注/跟读停顿期间正文播放器虽停，会话仍在播，钮不翻态
        String toggleLabel = (mine && svc.isSessionPlaying()) ? "❚❚" : "▶";
        if (!toggleLabel.equals(lastToggleLabel)) {
            lastToggleLabel = toggleLabel;
            btnRToggle.setText(toggleLabel);
            if (inSelectionMode() || editFirst >= 0) refreshSelectionButtons();
        }
        // 实际在放的速度：手机收不下、退了档时写退到的那一档
        String speedLabel = speedLabelOf(svc == null ? store.speed : svc.playingSpeed());
        // v1.33.0：变更键带上来源标记——数值没变、来源变了（如预设 1.5 改成
        // 自定义 1.5）也要刷新面板的亮钮归属（状态表 4：只认来源）
        String speedKey = speedLabel + (store.speedCustom ? "|c" : "|p");
        if (!speedKey.equals(lastSpeedLabel)) {
            lastSpeedLabel = speedKey;
            btnRSpeed.setText(speedLabel);
            if (speedPanel != null && speedPanelWrap != null
                    && speedPanelWrap.getVisibility() == View.VISIBLE) {
                speedPanel.refresh();
            }
        }
        // 跟读开关态与服务同步（可能被切歌自动关、或服务重启后恢复）
        boolean fOn = svc != null ? svc.followEnabled
                : getSharedPreferences("follow_prefs", MODE_PRIVATE).getBoolean("enabled", false);
        if (lastFollowOn == null || lastFollowOn != fOn) {
            lastFollowOn = fOn;
            refreshFollowButton(fOn);
        }
        // v1.31.0 念注听法钮与服务同步（真源在服务，prefs 为同键备份）
        boolean lnOn = svc != null ? svc.noteCuesEnabled
                : prefs.getBoolean("listenNotes", false);
        if (lastListenNotes == null || lastListenNotes != lnOn) {
            lastListenNotes = lnOn;
            refreshListenNotesButton(lnOn);
        }
        // v1.31.0 念注视觉标出：正在念的注块触发句变化才推 JS（-1＝清除标出）
        int speakFlat = (svc != null && mine) ? svc.noteSpeakingFlat() : -1;
        if (speakFlat != lastNoteSpeakingFlat) {
            lastNoteSpeakingFlat = speakFlat;
            web.evaluateJavascript("setNoteCue(" + speakFlat + ")", null);
        }
        // 每段字数与服务同步（字数小钮文案与说明行随之刷新）
        int cc = chunkCharsNow();
        if (lastChunkChars == null || lastChunkChars != cc) {
            lastChunkChars = cc;
            refreshFollowButton(fOn);
        }
        // v1.8.2：跟读开关态推给 JS——跟读时不拆小句（整句高亮＋gap 不变），
        // 普通播放时当前句才按 breaks 拆小句高亮
        if (followModePushed == null || followModePushed != fOn) {
            followModePushed = fOn;
            web.evaluateJavascript("setFollowMode(" + fOn + ")", null);
            if (fOn) curClause = -1;
        }
        // v1.33：跟读调试读数行已删（用户亲点）——过冲/落点采样仍在 PlayerService
        // 内旁路记录，只是不再上屏
        // gap 阶段标记：当前句保持高亮，只换一层底色/线型提示「轮到你复诵」
        boolean gapOn = mine && svc.followEnabled
                && svc.followPhase == PlayerService.FOLLOW_GAP;
        if (gapOn != lastGapOn) {
            lastGapOn = gapOn;
            web.evaluateJavascript("setGap(" + gapOn + ")", null);
        }
        // v1.19.0 阅读跟随状态机（普通播放；跟读仍走旧闩锁、识读不经此处）：
        // 暂停→播放边沿是「进入跟随」的第二条路（第一条是点「跟随」钮，在
        // onFollowButtonTap）；切句/进页/恢复都不许自动进入。跟随态同步推给
        // JS，竖排重分页按它选锚点。「跟随」钮显隐也在这里统一管：普通模式下
        // 不跟随且本曲目有当前句时显示（暂停时点它＝跳到暂停句）。
        if (!reciteOn) {
            boolean nowPlayingMine = mine && svc.playing;
            // v1.20.2：改速内部重启（暂停→定速→原地重播）不是用户的暂停→播放，
            // 标记期间不判边沿（prevPlayingMine 在下方照常同步），绝不误进跟随
            if (!svc.isSpeedRestarting() && !fOn && nowPlayingMine && !prevPlayingMine) {
                followGate.onPlayStarted();
                if (curSentence >= 0) {
                    web.evaluateJavascript("setCur(" + curSentence + ",true)", null);
                }
            }
            prevPlayingMine = nowPlayingMine;
            if (followGatePushed == null || followGatePushed != followGate.isFollowing()) {
                followGatePushed = followGate.isFollowing();
                web.evaluateJavascript("setFollowGate(" + followGate.isFollowing() + ")", null);
            }
            updateFollowButtonVisibility(mine, fOn);
        }
        // v1.16.0 识读中：当前句由识读会话驱动，播放轮询不再抢高亮
        if (reciteOn) {
            refreshNoteBar();
            return;
        }
        if (!mine || tStart.length == 0) {
            refreshNoteBar();
            return;
        }

        long pos = svc.currentPosition();
        int ti = findTimedIndex(pos);
        int flatIdx = ti >= 0 ? tFlat[ti] : -1;
        boolean sentChanged = false;
        if (flatIdx != curSentence) {
            curSentence = flatIdx;
            sentChanged = true;
            // v1.37.0 上次位置：当前句变化即落盘（书/篇/句全量口径）
            if (flatIdx >= 0 && book != null) {
                BookPosition.updateReader(this, track, book,
                        chapterIndexOfFlat(flatIdx), flatIdx);
            }
            // v1.19.0：普通播放滚不滚只看跟随状态机；跟读模式沿用旧闩锁口径
            boolean scroll = fOn ? !followPaused : followGate.isFollowing();
            web.evaluateJavascript("setCur(" + flatIdx + "," + scroll + ")", null);
        } else if (fOn && followPaused && System.currentTimeMillis() >= followResumeAt) {
            resumeFollow(true);
        }
        // v1.8.2 小句高亮：仅普通播放——按 breaks（缩放后时间轴，与 tStart 同口径）
        // 算当前小句序号，只在（句, 小句）变化时推给 JS；JS 侧负责拆 span 与挪 class。
        // 当前句判定/跟随/seek 仍以整句为单位（上面 setCur 的逻辑不动）。
        if (!fOn && flatIdx >= 0) {
            int cl = clauseIndexAt(flatIdx, pos);
            if (sentChanged || cl != curClause) {
                curClause = cl;
                web.evaluateJavascript("setClause(" + cl + ")", null);
            }
        }
        // v1.9.0 竖排注栏跟随当前句（内部按内容键去重，未变不刷）
        refreshNoteBar();
    }

    /** 当前位置在该句内的小句序号：breakMs 缩放后 <= pos 的个数；无 breaks 时 0（整句一个小句） */
    private int clauseIndexAt(int flatIdx, long pos) {
        ContentRepo.Sentence s = book.flat.get(flatIdx);
        if (s.breakMs == null) return 0;
        int cl = 0;
        for (long t : s.breakMs) {
            if (Math.round(t * scale) <= pos) cl++;
            else break;
        }
        return cl;
    }

    /** 二分查找：最后一个 startMs <= pos 的有时间句子（句间停顿/章题时间也归前一句高亮） */
    private int findTimedIndex(long pos) {
        int lo = 0, hi = tStart.length - 1, ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) / 2;
            if (tStart[mid] <= pos) {
                ans = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return ans;
    }

    private void resumeFollow(boolean scrollToCur) {
        followPaused = false;
        followBtnShown = false;
        btnFollow.setVisibility(View.GONE);
        if (scrollToCur && curSentence >= 0) {
            web.evaluateJavascript("setCur(" + curSentence + ",true)", null);
        }
    }

    /** 「跟随」钮点击＝进入跟随的第一条路（v1.19.0）：普通模式走状态机并立即
     *  跳到当前句（暂停时即暂停句）；跟读模式沿用旧口径（清闩锁＋跳回当前句） */
    private void onFollowButtonTap() {
        PlayerService svc = PlayerService.instance;
        boolean fOn = svc != null ? svc.followEnabled
                : getSharedPreferences("follow_prefs", MODE_PRIVATE).getBoolean("enabled", false);
        if (fOn) {
            resumeFollow(true);
            return;
        }
        followGate.onFollowButtonTap();
        followBtnShown = false;
        btnFollow.setVisibility(View.GONE);
        if (followGatePushed == null || !followGatePushed) {
            followGatePushed = true;
            web.evaluateJavascript("setFollowGate(true)", null);
        }
        if (curSentence >= 0) {
            web.evaluateJavascript("setCur(" + curSentence + ",true)", null);
        }
    }

    /** 「跟随」钮显隐统一出口（轮询驱动）：普通模式＝不跟随、本曲目在服务里、
     *  且已有当前句时显示；跟读模式＝旧闩锁暂停跟随时显示（与旧版一致） */
    private void updateFollowButtonVisibility(boolean mine, boolean followReadMode) {
        boolean want = followReadMode
                ? followPaused
                : (!followGate.isFollowing() && mine && curSentence >= 0);
        if (want != followBtnShown) {
            followBtnShown = want;
            btnFollow.setVisibility(want ? View.VISIBLE : View.GONE);
        }
    }

    private String speedLabelOf(float speed) {
        return SpeedControl.labelOf(speed);
    }

    /** v1.46.0：四个显示设置里至少一项在设置页里是「显示」 */
    private boolean anyDisplayItemShown() {
        return prefs.getBoolean("showFontBtn", true) || prefs.getBoolean("showTradBtn", true)
                || prefs.getBoolean("showPinyinBtn", true) || prefs.getBoolean("showVertBtn", true);
    }

    /**
     * UI 简化 v1.46.0：「Aa」显示设置菜单——原底栏「Aa 字号／简体·繁體／注音 开关／横排·竖排」
     * 四颗钮的动作原样搬进来（同一偏好键、同一 JS 调用），只是入口合一；
     * 每项按设置页显隐键决定出不出现。
     */
    private void showDisplayMenu(View anchor) {
        android.widget.PopupMenu pm = new android.widget.PopupMenu(this, anchor);
        android.view.Menu m = pm.getMenu();
        if (prefs.getBoolean("showFontBtn", true)) m.add(0, 1, 0, "字号");
        if (prefs.getBoolean("showTradBtn", true))
            m.add(0, 2, 1, "繁體").setCheckable(true).setChecked(useTrad);
        if (prefs.getBoolean("showPinyinBtn", true))
            m.add(0, 3, 2, "注音").setCheckable(true).setChecked(pinyinOn);
        if (prefs.getBoolean("showVertBtn", true))
            m.add(0, 4, 3, "竖排").setCheckable(true).setChecked(vertical);
        pm.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1:
                    showFontPanel();
                    return true;
                case 2:
                    useTrad = !useTrad;
                    prefs.edit().putBoolean("trad", useTrad).apply();
                    web.evaluateJavascript("setTrad(" + useTrad + ")", null);
                    return true;
                case 3:
                    pinyinOn = !pinyinOn;
                    prefs.edit().putBoolean("pinyin", pinyinOn).apply();
                    web.evaluateJavascript("setPinyin(" + pinyinOn + ")", null);
                    return true;
                case 4:
                    vertical = !vertical;
                    prefs.edit().putBoolean("vertical", vertical).apply();
                    web.evaluateJavascript("setVert(" + vertical + ")", null);
                    refreshNoteBar();
                    return true;
                default:
                    return false;
            }
        });
        pm.show();
    }

    private void refreshBarLabels() {
        LoopMode m = LoopSettings.mode(this);
        ToggleChip.apply(btnRLoop, m.chipLabel(), m.loopOn());
        btnRLoop.setContentDescription(m.toast());
        lastSpeedLabel = null; // 强制下一轮轮询刷新速度显示
    }

    // ---------- 字号面板：四档滑杆，拖动即时生效 ----------
    private void showFontPanel() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        TextView label = new TextView(this);
        label.setTextSize(16);
        label.setText("字号：" + FONT_LABELS[fontIdx]);
        box.addView(label);
        SeekBar sb = new SeekBar(this);
        sb.setMax(3);
        sb.setProgress(fontIdx);
        box.addView(sb);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                fontIdx = progress;
                label.setText("字号：" + FONT_LABELS[fontIdx]);
                prefs.edit().putInt("font", fontIdx).apply();
                web.evaluateJavascript("setFont(" + fontIdx + ")", null);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        new AlertDialog.Builder(this)
                .setTitle("字号")
                .setView(box)
                .setPositiveButton("完成", null)
                .show();
    }

    // ---------- v1.16.0 识读 ----------

    private final Runnable jumpAttempt = new Runnable() {
        @Override
        public void run() {
            if (jumpFlat < 0 || jumpTries++ > 12) return;
            web.evaluateJavascript("!!document.getElementById('si" + jumpFlat + "')",
                    v -> {
                        if ("true".equals(v)) {
                            // 导入文档只滚到那一句、不标当前句（没有在播的句）
                            web.evaluateJavascript((docMode ? "scrollToSent(" : "setCur(")
                                    + jumpFlat + (docMode ? ")" : ",true)"), null);
                        } else {
                            handler.postDelayed(jumpAttempt, 400);
                        }
                    });
        }
    };

    private ReciteData buildReciteData() {
        if (reciteData != null) return reciteData;
        List<ReciteData.SentIn> ins = new ArrayList<>();
        for (ContentRepo.Sentence s : book.flat) {
            ReciteData.SentIn in = new ReciteData.SentIn();
            in.id = s.id;
            in.textT = s.textT;
            in.textS = s.textS;
            in.pinyin = s.pinyin;
            in.breakPos = s.breakPos;
            ins.add(in);
        }
        reciteData = ReciteData.build(book.bookId, ins);
        return reciteData;
    }

    private void toggleRecite() {
        if (reciteOn) {
            stopRecite();
            return;
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            recitePending = true;
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 9021);
            return;
        }
        if (!RecitePrefs.primaryReady(this)) {
            askDownloadModel();
            return;
        }
        startRecite();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 9021 && recitePending) {
            recitePending = false;
            if (grantResults.length > 0
                    && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                if (RecitePrefs.primaryReady(this)) startRecite();
                else askDownloadModel();
            } else {
                Toast.makeText(this, "识读需要麦克风权限", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void askDownloadModel() {
        ModelDownloadUi.ensureForEngine(this, RecitePrefs.isAdvanced(this), this::startRecite);
    }

    private void startRecite() {
        PlayerService svc = PlayerService.instance;
        if (svc != null) {
            if (svc.followEnabled) svc.setFollowEnabled(false);
            if (svc.isSessionPlaying()) svc.pause();
        }
        // 识读接管高亮期间「跟随」钮不掺和（轮询在识读中不刷新它的显隐）
        followBtnShown = false;
        btnFollow.setVisibility(View.GONE);
        if (reciteSession == null) {
            reciteSession = new ReciteSession(this, buildReciteData(),
                    ReciteStatsV2.get(this), new ReciteSession.Listener() {
                        @Override
                        public void onDisplaySentence(int flat) {
                            if (!reciteOn) return;
                            curSentence = flat;
                            web.evaluateJavascript("setCur(" + flat + ",true)", null);
                        }

                        @Override
                        public void onErrorChar(int flat, int ci) {
                            if (!reciteOn) return;
                            web.evaluateJavascript(
                                    "setReciteErr(" + flat + "," + ci + ")", null);
                        }

                        @Override
                        public void onState(boolean running, String error) {
                            if (!running && error != null) {
                                reciteOn = false;
                                // v1.46.1：旧版这条出错退出路径漏了复位章监测暂停
                                // 标志——标志一残留，服务进程不重启，首页与阅读页的
                                // 章监测就双双停摆（Bug 乙代码实锤的泄漏路径之一）。
                                // 与 stopRecite/onDestroy 的复位口径对齐。
                                if (PlayerService.instance != null) {
                                    PlayerService.instance.chapterSuspended = false;
                                }
                                refreshReciteButton();
                                Toast.makeText(ReaderActivity.this,
                                        "识读已停止：" + error, Toast.LENGTH_LONG).show();
                            }
                        }
                    });
        }
        reciteOn = true;
        // v1.21.0：识读是用户领读、不是自然整段播放——会话期间暂停章监测，不触发章计数
        if (PlayerService.instance != null) PlayerService.instance.chapterSuspended = true;
        reciteSession.start(curSentence >= 0 ? curSentence : 0);
        refreshReciteButton();
        Toast.makeText(this, "识读已开启：你领读，我跟着听", Toast.LENGTH_SHORT).show();
    }

    private void stopRecite() {
        // v1.23.0：识读流程结束 → 给主页打标记，回去落复习页「待熟」（仅此入口强制）
        if (reciteSession != null) {
            getSharedPreferences("ui_prefs", MODE_PRIVATE).edit()
                    .putBoolean("force_review_weak_once", true).apply();
        }
        reciteOn = false;
        if (PlayerService.instance != null) PlayerService.instance.chapterSuspended = false;
        if (reciteSession != null) reciteSession.stop();
        refreshReciteButton();
    }

    /** 识读开关钮呈现：与跟读钮同口径（开＝朱砂实心 pill＋白字加粗） */
    private void refreshReciteButton() {
        ToggleChip.apply(btnRRecite, "识读", reciteOn);
    }

    // ---------- v1.16.0 点句面板（笔记＋标记） ----------

    private String chapterIdOf(int flat) {
        int acc = 0;
        for (ContentRepo.Chapter ch : book.chapters) {
            if (flat < acc + ch.sentences.size()) return ch.id;
            acc += ch.sentences.size();
        }
        return "";
    }

    /** 句所在章的标题（查询请求帮 AI 定位出处用） */
    private String chapterTitleOf(int flat) {
        int acc = 0;
        for (ContentRepo.Chapter ch : book.chapters) {
            if (flat < acc + ch.sentences.size()) return ch.title == null ? "" : ch.title;
            acc += ch.sentences.size();
        }
        return "";
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /**
     * 导入文档章末手动记遍的落账＋结果框（Bridge.finishReadChapter 的执行体）。
     * 结果框带「撤销这一遍」：撤销走 PassCounter 既有手动改数入口
     * （manualAdjustChapterToday，合计口径 −1、下限 0）——与全 App 手动改数同
     * 一条路，不新开写入路径、不在页面里直接减数（评审第 3 条）。
     */
    private void doDocManualFinish(final int chapterIndex) {
        String bookId = track.contentId;
        PassCounter.get(this).recordManualFinish(bookId, chapterIndex);
        if (PlayerService.instance != null) PlayerService.instance.refreshStats();
        finishDialogShowing = true;
        int today = ChapterStatsStore.get(this)
                .chapterToday(bookId, chapterIndex, LocalDate.now());
        String chTitle = book.chapters.get(chapterIndex).title;
        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        float density = getResources().getDisplayMetrics().density;
        titleBox.setPadding((int) (24 * density), (int) (20 * density),
                (int) (24 * density), (int) (4 * density));
        TextView titleMain = new TextView(this);
        titleMain.setText("已读完一遍");
        titleMain.setTextSize(20);
        titleMain.setTextColor(0xFF212121);
        TextView titleSub = new TextView(this);
        titleSub.setText(track.title + (chTitle == null || chTitle.isEmpty()
                ? "" : " · " + chTitle)
                + " 今日 +1 遍（今日共 " + today + " 遍）");
        titleSub.setTextSize(14);
        titleSub.setTextColor(0xFF757575);
        titleBox.addView(titleMain);
        titleBox.addView(titleSub);
        new AlertDialog.Builder(this)
                .setCustomTitle(titleBox)
                .setItems(new String[]{"回到本章开头", "撤销这一遍", "留在本页"}, (d, w) -> {
                    finishDialogShowing = false;
                    if (w == 0) {
                        web.evaluateJavascript(
                                "scrollToSent(" + flatOfChapterStart(chapterIndex) + ")", null);
                    } else if (w == 1) {
                        PassCounter.get(this).manualAdjustChapterToday(
                                bookId, chapterIndex, -1);
                        if (PlayerService.instance != null) {
                            PlayerService.instance.refreshStats();
                        }
                        Toast.makeText(this, "已撤销这一遍", Toast.LENGTH_SHORT).show();
                    }
                })
                .setOnCancelListener(d -> finishDialogShowing = false)
                .show();
    }

    /** 篇序 → 该章首句的 flat（0 起）；越界钳到全文末尾 */
    private int flatOfChapterStart(int chapterIndex) {
        if (book == null) return 0;
        int acc = 0;
        for (int i = 0; i < chapterIndex && i < book.chapters.size(); i++) {
            acc += book.chapters.get(i).sentences.size();
        }
        return acc;
    }

    /** flat → 篇序（0 起）；找不到返回 -1 */
    private int chapterIndexOfFlat(int flat) {
        if (book == null) return -1;
        int acc = 0;
        for (int i = 0; i < book.chapters.size(); i++) {
            acc += book.chapters.get(i).sentences.size();
            if (flat < acc) return i;
        }
        return -1;
    }

    // ===== v1.37.0 章末弹框（推进门的用户裁决口）=====
    private PopupWindow advancePopup;
    private final Runnable advanceAutoConfirm = new Runnable() {
        @Override
        public void run() {
            PlayerService svc = PlayerService.instance;
            if (svc == null || svc.pendingAdvanceKind == PlayerService.ADV_NONE) {
                dismissAdvancePopup();
                return;
            }
            String targetId = svc.pendingAdvanceTargetTrackId;
            svc.confirmChapterAdvance();
            dismissAdvancePopup();
            // 跨篇：阅读页跟着换到下一篇（篇内跨章由轮询 setCur 自然跟随）
            if (targetId != null && !targetId.equals(track.id)) {
                Track nt = store.findTrack(targetId);
                if (nt != null) {
                    startActivity(new Intent(ReaderActivity.this, ReaderActivity.class)
                            .putExtra(ReaderActivity.EXTRA_TRACK_ID, nt.id));
                    finish();
                }
            }
        }
    };

    private void checkChapterAdvancePopup(PlayerService svc, boolean mine) {
        boolean pendingMine = mine && svc.pendingAdvanceKind != PlayerService.ADV_NONE
                && track.id.equals(svc.pendingAdvanceFromTrackId);
        if (!pendingMine) {
            if (advancePopup != null && advancePopup.isShowing()
                    && svc.pendingAdvanceKind == PlayerService.ADV_NONE) {
                dismissAdvancePopup();
            }
            return;
        }
        if (advancePopup != null && advancePopup.isShowing()) return;
        showAdvancePopup();
    }

    private void showAdvancePopup() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(14), dp(18), dp(14));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(getColor(R.color.paper));
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), getColor(R.color.border));
        box.setBackground(bg);
        TextView msg = new TextView(this);
        msg.setText("本章阅读完毕，正在跳转下一章");
        msg.setTextSize(15);
        msg.setTextColor(getColor(R.color.ink));
        box.addView(msg);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(10);
        row.setLayoutParams(rlp);
        TextView btnReread = advancePopupBtn("重读本章");
        btnReread.setOnClickListener(v -> {
            handler.removeCallbacks(advanceAutoConfirm);
            if (PlayerService.instance != null) PlayerService.instance.rereadChapter();
            dismissAdvancePopup();
        });
        row.addView(btnReread);
        TextView btnHold = advancePopupBtn("暂停于此");
        btnHold.setOnClickListener(v -> {
            handler.removeCallbacks(advanceAutoConfirm);
            if (PlayerService.instance != null) PlayerService.instance.holdChapterAdvance();
            dismissAdvancePopup();
        });
        row.addView(btnHold);
        box.addView(row);
        advancePopup = new PopupWindow(box, ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, true);
        advancePopup.setOutsideTouchable(false);
        advancePopup.showAtLocation(web, android.view.Gravity.BOTTOM
                | android.view.Gravity.CENTER_HORIZONTAL, 0, dp(96));
        // 约 1.5 秒不点＝自动确认跳转
        handler.removeCallbacks(advanceAutoConfirm);
        handler.postDelayed(advanceAutoConfirm, 1500);
    }

    private TextView advancePopupBtn(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(14);
        tv.setTextColor(getColor(R.color.accent));
        tv.setBackgroundResource(R.drawable.pill_outline);
        tv.setPadding(dp(14), dp(7), dp(14), dp(7));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(10);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void dismissAdvancePopup() {
        handler.removeCallbacks(advanceAutoConfirm);
        if (advancePopup != null && advancePopup.isShowing()) advancePopup.dismiss();
        advancePopup = null;
    }

    // ---------- 选句模式（长按进入；原型「弦歌 · 选句模式 UI 实例」定版） ----------
    //
    // 取代 v1.16.0 点句面板与 v1.37.0 系统选字范围面板：
    //  - 点一句＝从这句播放（不再顺带弹面板盖住正文）；长按一句＝进入选句模式；
    //  - 选句模式里点句不跳播放、只改选区（SentenceSelection 的规则），音频照常；
    //  - 一条笔记挂在选中的整段上（NotesStore.setNote 存段首＋段尾），标色逐句；
    //  - 不用系统选字：没有系统浮层盖字，拼音层不会被选上，复制/分享只取正文。
    // 选句栏与操作条都占自己的位置（不浮在正文上），正文区变矮时阅读页把当前句滚回可见处。

    private boolean notesUsable() {
        return book != null && book.bookId != null;
    }

    private String sentText(int f) {
        ContentRepo.Sentence s = book.flat.get(f);
        return s.textT != null ? s.textT : s.textS;
    }

    /** 一段原文（存笔记用：与单句 sentText 同口径，繁体优先） */
    private String rangeStoreText(int a, int b) {
        StringBuilder sb = new StringBuilder();
        for (int f = a; f <= b && f < book.flat.size(); f++) sb.append(sentText(f));
        return sb.toString();
    }

    /** 一段原文（显示、复制、分享用：按当前简繁，不含拼音） */
    private String rangeShownText(int a, int b) {
        return rangeScriptText(a, b, useTrad);
    }

    /** 一段原文按指定简繁取（没有繁体文本的句子用简体） */
    private String rangeScriptText(int a, int b, boolean trad) {
        StringBuilder sb = new StringBuilder();
        for (int f = a; f <= b && f < book.flat.size(); f++) {
            ContentRepo.Sentence s = book.flat.get(f);
            String t = trad && s.textT != null ? s.textT : s.textS;
            sb.append(t == null ? "" : t);
        }
        return sb.toString();
    }

    private boolean inSelectionMode() {
        return selection.active();
    }

    /** 长按一句：进入选句模式（已在选句模式按点按处理） */
    private void onSentenceLongPress(int flat) {
        if (book == null || flat < 0 || flat >= book.flat.size()) return;
        if (editFirst >= 0) return;
        boolean entering = !selection.active();
        if (!selection.longPress(flat)) return;
        if (entering) closeNoteCard();
        renderSelection();
    }

    /** 选句模式里点一句：只改选区，不跳播放 */
    private void onSelectionTap(int flat) {
        if (editFirst >= 0 || query.isExplain()) return;
        if (selection.tap(flat)) {
            // 选区变了：之前填的查询不再对应这段，收起重来
            if (query.mode() != ReaderQuery.Mode.NONE) query.reset();
            renderSelection();
        }
    }

    private void exitSelection() {
        if (editFirst >= 0) {
            hideKeyboard();
            noteMeta.dismiss();
        }
        selection.clear();
        editFirst = editLast = -1;
        query.reset();
        renderSelection();
    }

    /** 选区与界面同步：顶栏、操作条、播放栏、阅读页高亮 */
    private void renderSelection() {
        if (selTopBar == null || query == null) return;
        boolean editing = editFirst >= 0;
        boolean on = selection.active() || editing;
        if (on) {
            if (topBar != null) topBar.setVisibility(View.GONE);
            selTopBar.setVisibility(View.VISIBLE);
            if (bottomBar != null) bottomBar.setVisibility(View.GONE);
            boolean composing = query.isComposing() && !editing;
            boolean webOn = query.isWeb() && !editing;
            // 半屏网页占操作面板的位置；查询面板在操作面板里；写笔记是单独的整页
            sentPanel.setVisibility(webOn || editing ? View.GONE : View.VISIBLE);
            int a = editing ? editFirst : selection.first();
            int b = editing ? editLast : selection.last();
            txtSelCount.setText(editing ? "写笔记 · " + (b - a + 1) + " 句"
                    : composing || webOn ? "查询这 " + (b - a + 1) + " 句"
                    : "已选 " + selection.count() + " 句");
            selActionRow.setVisibility(editing || composing ? View.GONE : View.VISIBLE);
            queryRow.setVisibility(composing ? View.VISIBLE : View.GONE);
            sentNoteEditRow.setVisibility(editing ? View.VISIBLE : View.GONE);
            // 解读页里写笔记时编辑区挪到解读页下半屏，不盖整页
            noteView.setVisibility(editing && !query.isExplain() ? View.VISIBLE : View.GONE);
            refreshSelectionButtons();
            web.evaluateJavascript("setSel(" + a + "," + b + ")", null);
        } else {
            selTopBar.setVisibility(View.GONE);
            sentPanel.setVisibility(View.GONE);
            sentNoteEditRow.setVisibility(View.GONE);
            noteView.setVisibility(View.GONE);
            queryRow.setVisibility(View.GONE);
            if (topBar != null) topBar.setVisibility(View.VISIBLE);
            if (bottomBar != null) bottomBar.setVisibility(View.VISIBLE);
            web.evaluateJavascript("setSel(-1,-1)", null);
        }
    }

    /** 三色钮的勾＝选区首句现色（点同色＝整段取消，MarkRange 口径）；笔记钮文案；小播放钮 */
    private void refreshSelectionButtons() {
        int mark = NotesStore.MARK_NONE;
        NotesStore.Item first = null;
        if (notesUsable() && selection.active()) {
            first = NotesStore.get(this).getItem(book.bookId, book.flat.get(selection.first()).id);
            if (first != null) mark = first.mark;
        }
        TextView[] btns = {btnMark1, btnMark2, btnMark3};
        for (int i = 0; i < btns.length; i++) {
            boolean on = mark == i + 1;
            btns[i].setText(on ? "✓" : "");
            btns[i].setTextColor(0xFF26221C);
            btns[i].setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
            btns[i].setSelected(on);
        }
        btnSentNote.setText(first != null && first.note != null && !first.note.trim().isEmpty()
                ? "改笔记" : "写笔记");
        String label = lastToggleLabel != null ? lastToggleLabel : "▶";
        btnSelPlay.setText(label);
        btnNotePlay.setText(label);
    }

    /** 整段标色：范围内每一句一起改色（各句笔记原样）；首句现色即所点色则整段取消 */
    private void markSelection(int mark) {
        if (!selection.active()) return;
        if (!notesUsable()) {
            Toast.makeText(this, "这份内容不支持标色", Toast.LENGTH_SHORT).show();
            return;
        }
        NotesStore ns = NotesStore.get(this);
        int a = selection.first(), b = selection.last();
        NotesStore.Item anchor = ns.getItem(book.bookId, book.flat.get(a).id);
        int next = MarkRange.targetMark(anchor != null ? anchor.mark : NotesStore.MARK_NONE, mark);
        for (int f = a; f <= b; f++) {
            ns.setMark(book.bookId, chapterIdOf(f), book.flat.get(f).id, f, sentText(f), next);
        }
        web.evaluateJavascript("setMarkRange(" + a + "," + b + "," + next + ")", null);
        Toast.makeText(this, next == NotesStore.MARK_NONE ? "已取消标色"
                : "已标色 " + (b - a + 1) + " 句", Toast.LENGTH_SHORT).show();
        // 用户 2026-12-14 定：标色后不退出选句模式，留在原地可接着写笔记；点「完成」或 ✕ 才退出
    }

    /** 开始写／改一段的笔记：段首句已有笔记则带出原文（保存后改挂到这一段） */
    private void startNoteEdit(int a, int b) {
        if (a < 0 || b < a || book == null || b >= book.flat.size()) return;
        if (!notesUsable()) {
            Toast.makeText(this, "这份内容不支持笔记", Toast.LENGTH_SHORT).show();
            return;
        }
        NotesStore.Item it = NotesStore.get(this).getItem(book.bookId, book.flat.get(a).id);
        editFirst = a;
        editLast = b;
        sentNoteQuote.setText(rangeShownText(a, b));
        sentNoteQuote.scrollTo(0, 0);
        sentNoteEdit.setText(it != null && it.note != null ? it.note : "");
        sentNoteEdit.setSelection(sentNoteEdit.getText().length());
        boolean hasNote = it != null && it.note != null && !it.note.trim().isEmpty();
        noteMeta.load(hasNote ? it.tags : null, hasNote ? it.visibility : NotesStore.VIS_PRIVATE);
        loadedNoteText = sentNoteEdit.getText().toString();
        loadedNoteTags = noteMeta.tags();
        loadedNoteVis = noteMeta.visibility();
        String chapter = chapterTitleOf(a);
        sentNoteMeta.setText((chapter.isEmpty() ? "" : chapter + " · ") + (b - a + 1) + " 句");
        String peek = rangeNoteText(a, b);
        sentNotePeekText.setText(peek);
        btnNotePeek.setVisibility(peek.isEmpty() ? View.GONE : View.VISIBLE);
        setNotePeek(false);
        renderSelection();
        query.onNoteEditStarted(sentNoteEditRow);
        showNoteKeyboard();
    }

    /** 光标回到输入框并弹出键盘（整页刚显示出来时要等布局完成） */
    private void showNoteKeyboard() {
        if (editFirst < 0) return;
        sentNoteEdit.requestFocus();
        sentNoteEdit.post(() -> {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null && editFirst >= 0) imm.showSoftInput(sentNoteEdit, 0);
        });
    }

    /** 这几句在本书里的注释（按选定的版本，同一块注只取一次）；没有注返回空串 */
    private String rangeNoteText(int a, int b) {
        StringBuilder sb = new StringBuilder();
        java.util.Set<String> seen = new java.util.HashSet<>();
        String[] used = new String[1];
        for (int f = a; f <= b && f < book.flat.size(); f++) {
            ContentRepo.NoteRef r = displayNote(book.flat.get(f), used);
            if (r == null || r.text == null || !seen.add(used[0] + "|" + r.startFlat)) continue;
            if (sb.length() > 0) sb.append("\n\n");
            sb.append(r.text.trim());
        }
        return sb.toString();
    }

    private void setNotePeek(boolean open) {
        sentNotePeek.setVisibility(open ? View.VISIBLE : View.GONE);
        sentNotePeek.scrollTo(0, 0);
        btnNotePeek.setText(open ? "收起注释" : "看注释");
    }

    /** 写的字、标签、可见范围和打开时比有没有变 */
    private boolean hasUnsavedNote() {
        return editFirst >= 0 && (!sentNoteEdit.getText().toString().equals(loadedNoteText)
                || !noteMeta.tags().equals(loadedNoteTags)
                || noteMeta.visibility() != loadedNoteVis);
    }

    /** 离开编辑区：有没保存的改动先问一句，免得手一点字就没了 */
    private void cancelNoteEdit() {
        if (!hasUnsavedNote()) {
            discardNoteEdit();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("这条笔记还没保存")
                .setMessage("现在离开，刚写的字就没了。")
                .setPositiveButton("继续写", null)
                .setNegativeButton("不要了", (d, w) -> discardNoteEdit())
                .show();
    }

    private void discardNoteEdit() {
        hideKeyboard();
        noteMeta.dismiss();
        editFirst = editLast = -1;
        query.onNoteEditEnded(false);
        renderSelection();
    }

    private void hideKeyboard() {
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(sentNoteEdit.getWindowToken(), 0);
    }

    /** 保存笔记：挂在 [editFirst, editLast] 整段上（存段首句，记段尾与整段文本） */
    private void saveNoteEdit() {
        if (editFirst < 0 || !notesUsable()) return;
        int a = editFirst, b = editLast;
        String text = sentNoteEdit.getText().toString();
        ContentRepo.Sentence first = book.flat.get(a);
        ContentRepo.Sentence last = book.flat.get(b);
        NotesStore.get(this).setNote(book.bookId, chapterIdOf(a), first.id, a, sentText(a),
                b > a ? last.id : "", b > a ? b : -1, b > a ? rangeStoreText(a, b) : "", text,
                noteMeta.tags(), noteMeta.visibility());
        pushNotesToWeb();
        boolean empty = text.trim().isEmpty();
        Toast.makeText(this, empty ? "笔记已删除"
                : "笔记已挂在 " + (b - a + 1) + " 句上"
                        + (noteMeta.visibility() == NotesStore.VIS_PRIVATE ? "（只有自己能看到）" : "")
                        + "，「复习 · 我的笔记」里也能看到",
                Toast.LENGTH_SHORT).show();
        hideKeyboard();
        noteMeta.dismiss();
        editFirst = editLast = -1;
        selection.clear();
        query.onNoteEditEnded(true);
        renderSelection();
        if (!empty) openNoteCard(a);
    }

    private void copySelection() {
        if (!selection.active()) return;
        String text = rangeShownText(selection.first(), selection.last());
        android.content.ClipboardManager cm = (android.content.ClipboardManager)
                getSystemService(android.content.Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("reader", text));
        Toast.makeText(this, "已复制 " + selection.count() + " 句（不含拼音）", Toast.LENGTH_SHORT).show();
        exitSelection();
    }

    private void shareSelection() {
        if (!selection.active()) return;
        String text = rangeShownText(selection.first(), selection.last());
        String title = track != null && track.title != null ? track.title : "";
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, title.isEmpty() ? text : text + "\n——《" + title + "》");
        try {
            startActivity(Intent.createChooser(send, "分享"));
        } catch (Exception ignored) {
            Toast.makeText(this, "没有可分享的应用", Toast.LENGTH_SHORT).show();
        }
    }

    /** 操作条「⋯」：复制原文、分享（不常用，收在这里） */
    private void showSelectionMore(View anchor) {
        android.widget.PopupMenu m = new android.widget.PopupMenu(this, anchor);
        m.getMenu().add(0, 1, 1, "复制原文");
        m.getMenu().add(0, 2, 2, "分享");
        m.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) copySelection();
            else shareSelection();
            return true;
        });
        m.show();
    }

    /** 笔记段尾的句号（单句笔记、段尾句不在本书时按单句） */
    private int endFlatOf(NotesStore.Item it, int a) {
        if (!it.isRange()) return a;
        for (int f = a; f < book.flat.size(); f++) {
            if (it.endSentId.equals(book.flat.get(f).id)) return f;
        }
        return a;
    }

    private NotesStore.Item cardItem() {
        if (cardFlat < 0 || !notesUsable() || cardFlat >= book.flat.size()) return null;
        return NotesStore.get(this).getItem(book.bookId, book.flat.get(cardFlat).id);
    }

    /** 点正文里的笔记标记：在播放栏上方打开这条笔记 */
    private void openNoteCard(int a) {
        cardFlat = a;
        NotesStore.Item it = cardItem();
        if (it == null || it.note == null || it.note.trim().isEmpty()) {
            closeNoteCard();
            return;
        }
        int b = endFlatOf(it, a);
        StringBuilder tagLine = new StringBuilder();
        for (String t : it.tags) tagLine.append(" · ").append(t);
        noteCardTitle.setText("笔记 · " + (b - a + 1) + " 句" + tagLine);
        noteCardQuote.setText(rangeShownText(a, b));
        noteCardText.setText(it.note.trim());
        noteCardText.scrollTo(0, 0);
        noteCard.setVisibility(View.VISIBLE);
    }

    private void closeNoteCard() {
        cardFlat = -1;
        if (noteCard != null) noteCard.setVisibility(View.GONE);
    }

    private void deleteCardNote() {
        NotesStore.Item it = cardItem();
        if (it == null) return;
        final int a = cardFlat;
        new AlertDialog.Builder(this)
                .setMessage("删除这条笔记？（标色保留）")
                .setPositiveButton("删除", (d, w) -> {
                    ContentRepo.Sentence s = book.flat.get(a);
                    NotesStore.get(this).setNote(book.bookId, chapterIdOf(a), s.id, a, sentText(a),
                            "", -1, "", "", null, -1);
                    pushNotesToWeb();
                    closeNoteCard();
                    Toast.makeText(this, "笔记已删除", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 本书的笔记段注入阅读页：[段首, 段尾]，阅读页据此画虚线下划与段尾笔记标记 */
    private void pushNotesToWeb() {
        if (!notesUsable()) return;
        java.util.Map<String, Integer> idx = new java.util.HashMap<>();
        for (int i = 0; i < book.flat.size(); i++) idx.put(book.flat.get(i).id, i);
        StringBuilder sb = new StringBuilder("setNoteRanges([");
        boolean firstOut = true;
        for (NotesStore.Item it : NotesStore.get(this).notesForBook(book.bookId)) {
            Integer a = idx.get(it.sentId);
            if (a == null) continue;
            Integer b = it.isRange() ? idx.get(it.endSentId) : a;
            if (b == null || b < a) b = a;
            if (!firstOut) sb.append(',');
            firstOut = false;
            sb.append('[').append(a).append(',').append(b).append(']');
        }
        sb.append("])");
        web.evaluateJavascript(sb.toString(), null);
    }

    @Override
    public void onBackPressed() {
        // 写笔记时开着「问 AI」：返回键先收起研究，笔记还在
        if (query.closeResearch()) return;
        if (editFirst >= 0) { cancelNoteEdit(); return; }
        if (query.onBack()) return;
        if (selection.active()) { exitSelection(); return; }
        if (cardFlat >= 0) { closeNoteCard(); return; }
        super.onBackPressed();
    }

    /** 本书的标记注入阅读页（sentId → flat 换算后按 flat 下发） */
    private void pushMarksToWeb() {
        if (book.bookId == null) return;
        java.util.Map<String, Integer> bySent = NotesStore.get(this).marksForBook(book.bookId);
        if (bySent.isEmpty()) {
            web.evaluateJavascript("setMarks({})", null);
            return;
        }
        StringBuilder sb = new StringBuilder("setMarks({");
        boolean first = true;
        for (int i = 0; i < book.flat.size(); i++) {
            Integer m = bySent.get(book.flat.get(i).id);
            if (m == null) continue;
            if (!first) sb.append(',');
            first = false;
            sb.append(i).append(':').append(m);
        }
        sb.append("})");
        web.evaluateJavascript(sb.toString(), null);
    }

    // ---------- JS 桥 ----------
    public class Bridge {
        @JavascriptInterface
        public void sentence(int flatIdx) {
            runOnUiThread(() -> {
                if (flatIdx < 0 || flatIdx >= book.flat.size()) return;
                // 正在写笔记时点句不跳播放（用户 2026-12-14 批准随 v1.49.0 修：从笔记卡片进编辑态、选区未激活时原先会漏到播放）
                if (editFirst >= 0) return;
                // 选句模式里点句只改选区，不跳播放
                if (inSelectionMode()) {
                    onSelectionTap(flatIdx);
                    return;
                }
                if (docMode) {
                    // 导入文档：朗读中点句＝从该句读起（不读时点句无动作；标色/笔记长按进选句）
                    PlayerService svc = PlayerService.instance;
                    if (docReadAloudHere(svc)) svc.playDoc(track.contentId, flatIdx);
                    return;
                }
                // v1.16.0 点句：识读中点句＝把识读起点挪到该句；否则照旧从该句起读。
                // 标色/笔记不再随点句弹面板（会盖住正文）：长按一句进选句模式。
                if (reciteOn && reciteSession != null) {
                    reciteSession.startAtSentence(flatIdx);
                    curSentence = flatIdx;
                    web.evaluateJavascript("setCur(" + flatIdx + ",true)", null);
                } else if (!book.flat.get(flatIdx).noAudio) {
                    playAtSentence(flatIdx);
                }
            });
        }

        /** 长按一句：进入选句模式（阅读页已吞掉随后的点按） */
        @JavascriptInterface
        public void sentenceLong(final int flatIdx) {
            runOnUiThread(() -> onSentenceLongPress(flatIdx));
        }

        /** 点正文里的笔记标记：打开挂在 [段首, …] 的那条笔记 */
        @JavascriptInterface
        public void openNote(final int firstFlat) {
            runOnUiThread(() -> {
                if (inSelectionMode() || editFirst >= 0) return;
                if (book == null || firstFlat < 0 || firstFlat >= book.flat.size()) return;
                openNoteCard(firstFlat);
            });
        }

        /** v1.37.0 复制兜底：JS 已剥拼音的正文文本，原生侧再落一次剪贴板 */
        @JavascriptInterface
        public void copyText(final String text) {
            runOnUiThread(() -> {
                if (text == null || text.isEmpty()) return;
                android.content.ClipboardManager cm = (android.content.ClipboardManager)
                        getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(
                        android.content.ClipData.newPlainText("reader", text));
            });
        }

        @JavascriptInterface
        public void naTap() {
            runOnUiThread(() ->
                    Toast.makeText(ReaderActivity.this, "这一句录音中未诵读", Toast.LENGTH_SHORT).show());
        }

        @JavascriptInterface
        public void setImmersive(boolean on) {
            runOnUiThread(() -> {
                // 选句模式／写笔记时顶栏与播放栏由 renderSelection 管，沉浸不插手
                if (inSelectionMode() || editFirst >= 0) return;
                topBar.setVisibility(on ? View.GONE : View.VISIBLE);
                bottomBar.setVisibility(on ? View.GONE : View.VISIBLE);
            });
        }

        @JavascriptInterface
        public void userScrolled() {
            runOnUiThread(() -> {
                PlayerService svc = PlayerService.instance;
                // 跟读模式：沿用旧闩锁口径（暂停跟随 6 秒后自动恢复），本版不改
                if (svc != null && svc.followEnabled) {
                    if (svc.current != null && svc.current.id.equals(track.id)
                            && !followPaused) {
                        followPaused = true;
                        followResumeAt = System.currentTimeMillis() + 6000;
                        followBtnShown = true;
                        btnFollow.setVisibility(View.VISIBLE);
                    }
                    return;
                }
                // 识读自己驱动高亮，不经跟随状态机
                if (reciteOn) return;
                // v1.19.0：手滑动是退出跟随的唯一一路（暂停、播放皆然）；
                // 「跟随」钮的重新出现由轮询的显隐统一出口负责
                followGate.onUserSwipe();
            });
        }

        /** 竖版分页页码（v1.8.0）：JS 分页引擎回报「第 X 页 / 共 Y 页」；
         *  横版时 JS 传 (0, 0)，此处隐藏。显示在底部状态区，不遮正文。 */
        @JavascriptInterface
        public void pageInfo(final int curPage, final int totalPages) {
            runOnUiThread(() -> {
                if (readerPageInfo == null) return;
                if (totalPages > 0 && curPage > 0) {
                    readerPageInfo.setText("第 " + curPage + " 页 / 共 " + totalPages + " 页");
                    readerPageInfo.setVisibility(View.VISIBLE);
                } else {
                    readerPageInfo.setVisibility(View.GONE);
                }
            });
        }

        /** 导入文档读到哪：JS 在滚动停下后回报视口起始句（局部句号），按书落盘 */
        @JavascriptInterface
        public void docPos(final int flatIdx) {
            runOnUiThread(() -> {
                if (!docMode || book == null || flatIdx < 0 || flatIdx >= book.flat.size()) return;
                if (flatIdx == docReadFlat) return;
                // 朗读源在读本书时，位置由服务按句落盘（单写），滚动不抢写
                if (docReadAloudHere(PlayerService.instance)) return;
                docReadFlat = flatIdx;
                BookPosition.updateReader(ReaderActivity.this, track, book,
                        chapterIndexOfFlat(flatIdx), flatIdx);
            });
        }

        /**
         * 导入文档纯读完一章（第 5 步）：章末钮点按才落账，走 PassCounter 无曲目版
         * 入口按 bookId＋章记章账，不进 records.json（拍板 A、DESIGN §3.5 触发口径）。
         * 本书正在朗读时先确认（朗读读完的章已自动记遍，防重复记，评审第 2 条）；
         * 记完的弹框带「撤销这一遍」（评审第 3 条）。
         */
        @JavascriptInterface
        public void finishReadChapter(final int chapterIndex) {
            runOnUiThread(() -> {
                if (!docMode || book == null || track == null) return;
                if (chapterIndex < 0 || chapterIndex >= book.chapters.size()) return;
                if (finishDialogShowing) return;
                String bookId = track.contentId;
                if (bookId == null) return;
                PlayerService svc = PlayerService.instance;
                if (svc != null && bookId.equals(svc.readAloudBookId())) {
                    finishDialogShowing = true;
                    new AlertDialog.Builder(ReaderActivity.this)
                            .setTitle("这一章不用手动记")
                            .setMessage("本书正在朗读，读完的章会自动记一遍。"
                                    + "如果这一章是你自己默读完的，也可以手动记一遍。")
                            .setPositiveButton("还是记一遍", (d, w) -> {
                                finishDialogShowing = false;
                                doDocManualFinish(chapterIndex);
                            })
                            .setNegativeButton("不记了", (d, w) -> finishDialogShowing = false)
                            .setOnCancelListener(d -> finishDialogShowing = false)
                            .show();
                    return;
                }
                doDocManualFinish(chapterIndex);
            });
        }

        /** 纯读计数：按钮在文档最末端，滚到结尾才点得到（防误触）；点击才落账 */
        @JavascriptInterface
        public void finishRead() {
            runOnUiThread(() -> {
                // 导入文档不走这条：整本末尾钮在 DOC 模式不渲染，章末钮走 finishReadChapter
                if (docMode) return;
                if (finishDialogShowing) return;
                int lunyuChapter = ContentRepo.lunyuChapterIndex(track);
                PassCounter.get(ReaderActivity.this).recordManualFinish(track,
                        lunyuChapter >= 0 ? "lunyu" : null, lunyuChapter);
                if (PlayerService.instance != null) PlayerService.instance.refreshStats();
                finishDialogShowing = true;
                int today = store.trackToday(track);
                // v1.26.0：下一章目标——所属书内下一曲存在且有原文才算有；单曲目书
                // （大学/中庸整书即一曲）与全书最后一篇均无目标，弹框只显示三项
                Track nextTrack = null;
                String bid = PlanBooks.bookIdOfTrackFull(track);
                if (bid != null) {
                    java.util.List<Track> ts = PlanBooks.tracksOfBook(store, bid);
                    for (int i = 0; i < ts.size(); i++) {
                        if (ts.get(i).id.equals(track.id)) {
                            if (i + 1 < ts.size() && ContentRepo.hasContent(ts.get(i + 1))) {
                                nextTrack = ts.get(i + 1);
                            }
                            break;
                        }
                    }
                }
                final Track next = nextTrack;
                String[] options = next != null
                        ? new String[]{"再读一遍", "回到第一页", "留在本页", "下一章"}
                        : new String[]{"再读一遍", "回到第一页", "留在本页"};
                // v1.28.0：计数行改走 setCustomTitle 承载——setMessage 与 setItems 同设时
                // AlertController 只渲染正文、永不挂载选项列表（四选项自 v1.26 起从未显示的根因）
                LinearLayout titleBox = new LinearLayout(ReaderActivity.this);
                titleBox.setOrientation(LinearLayout.VERTICAL);
                float density = getResources().getDisplayMetrics().density;
                titleBox.setPadding((int) (24 * density), (int) (20 * density),
                        (int) (24 * density), (int) (4 * density));
                TextView titleMain = new TextView(ReaderActivity.this);
                titleMain.setText("已读完一遍");
                titleMain.setTextSize(20);
                titleMain.setTextColor(0xFF212121);
                TextView titleSub = new TextView(ReaderActivity.this);
                titleSub.setText(track.title + " 今日 +1 遍（今日共 " + today + " 遍）");
                titleSub.setTextSize(14);
                titleSub.setTextColor(0xFF757575);
                titleBox.addView(titleMain);
                titleBox.addView(titleSub);
                new AlertDialog.Builder(ReaderActivity.this)
                        .setCustomTitle(titleBox)
                        .setItems(options, (d, w) -> {
                            finishDialogShowing = false;
                            if (w == 0 || w == 1) {
                                web.evaluateJavascript("goTop()", null);
                            } else if (w == 3 && next != null) {
                                startActivity(new Intent(ReaderActivity.this, ReaderActivity.class)
                                        .putExtra(EXTRA_TRACK_ID, next.id));
                                ReaderActivity.this.finish();
                            }
                            // w == 2 留在本页：仅关框
                        })
                        .setOnCancelListener(d -> finishDialogShowing = false)
                        .show();
            });
        }
    }

    // ---------- PlayerService.Listener（与 MainActivity 同一套注册口径） ----------
    @Override
    public void onStateChanged() {
        runOnUiThread(() -> lastToggleLabel = null);
    }

    @Override
    public void onProgress(String trackId, long posMs, long durMs) {
        // 进度高亮走本页 150ms 轮询，这里不处理
    }

    @Override
    public void onCountChanged() {
        // 计数变化（播完一遍/纯读 +1）不需要阅读页做额外刷新
    }

    @Override
    protected void onResume() {
        super.onResume();
        PlayerService.listener = this;
        // v1.19.0：边沿基线按当前实际状态起算——进阅读页本身不是进入跟随的
        // 路径，本来就在播的书不得被误判成「由暂停变为播放」
        PlayerService svc0 = PlayerService.instance;
        prevPlayingMine = svc0 != null && svc0.current != null
                && svc0.current.id.equals(track.id) && svc0.playing;
        // v1.46.0：原 applyLoop() 会把本页 onCreate 时读下的旧循环值推回服务，
        // 首页/设置页在此期间改过的循环会被悄悄覆盖；现循环只经 LoopSettings
        // 读写，这里只刷新钮态
        refreshBarLabels();
        applyButtonVisibility(); // 设置页可能刚改过显隐，回来即生效
        refreshBookForVoice();
        handler.post(poll);
    }

    /** v1.17.0：朗读声音可能刚在选声页/设置里切换过——解析到的 Book 声音与
     *  本页装载的不同就整页换轴（时间轴、缩放、高亮基线全部重建），
     *  免得页面停在旧声音的时间表上与正在播的音轨对不上 */
    private void refreshBookForVoice() {
        if (track == null || book == null) return;
        ContentRepo.Book nb = ContentRepo.bookForTrack(this, track);
        if (nb == null || nb.voice.equals(book.voice)) return;
        book = nb;
        scale = ContentRepo.scaleFor(track, book);
        buildTimeline();
        hasNotes = false;
        for (ContentRepo.Sentence s : book.flat) {
            if (s.noteZj != null || s.noteJz != null || s.noteGf != null || s.noteDd != null) { hasNotes = true; break; }
        }
        curSentence = -1;
        curClause = -1;
        web.loadDataWithBaseURL(null, buildHtml(), "text/html", "UTF-8", null);
        // 内容重载（换简繁之外的整页重建）：选句、写笔记、笔记卡片一并收起
        selection.clear();
        editFirst = editLast = -1;
        query.reset();
        closeNoteCard();
        renderSelection();
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(poll);
        // v1.37.0：退出/切走时落盘上次位置并撤下推进门武装与弹框
        // （导入文档的位置在 docPos 回报时已落盘，这里不拿恢复句覆盖它）
        if (!docMode && curSentence >= 0 && book != null) {
            BookPosition.updateReader(this, track, book,
                    chapterIndexOfFlat(curSentence), curSentence);
        }
        if (PlayerService.instance != null) PlayerService.instance.chapterGateArmed = false;
        dismissAdvancePopup();
        // v1.33.0 切篇/锁屏回来倍速滑杆一律收起、面板藏回（状态表 5）
        if (speedPanel != null) speedPanel.collapse();
        if (speedPanelWrap != null) speedPanelWrap.setVisibility(View.GONE);
        if (PlayerService.listener == this) PlayerService.listener = null;
        super.onPause();
    }

    @Override
    protected void onStart() {
        super.onStart();
        // 阅读页在眼前时悬浮钮收起（它会盖住经文和按钮），离开后照旧出现
        OverlayController.readerShown(true);
    }

    @Override
    protected void onStop() {
        OverlayController.readerShown(false);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (noteMeta != null) noteMeta.dismiss();
        dismissFollowHintBubble();
        if (query != null) query.onDestroy();
        // 识读会话持有麦克风与识别器，页面销毁必须停干净
        if (reciteSession != null) {
            reciteOn = false;
            if (PlayerService.instance != null) PlayerService.instance.chapterSuspended = false;
            reciteSession.stop();
            reciteSession = null;
        }
        super.onDestroy();
    }
}
