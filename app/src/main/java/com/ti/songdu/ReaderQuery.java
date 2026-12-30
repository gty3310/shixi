package com.ti.songdu;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.telephony.TelephonyManager;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;

/**
 * 阅读页选句模式里的「查询」（查询一期）：选句 → 查询 → 查网页 / 问 AI。
 *
 * 三种状态（mode）：
 * - COMPOSE：操作条下方换成查询面板（现成问法可多选、问题框、查网页 / 问 AI）；
 * - EXPLAIN：全屏「网上找到的」——原文在最顶上，按问法分节，每一点底下标出处、可「摘入笔记」；
 *   写笔记时下半屏变成平铺的笔记区、上半屏照样能滑。
 *   同一页还有「研究」形态（从写笔记页点「问 AI」进来）：上面查资料、接着问，下面接着写；
 * - WEB：半屏应用内网页（百度 / 谷歌按所在地自动选，可切换，可交给系统浏览器）。
 * 选区、笔记的读写都还在阅读页（Host）；这里只管查询相关的界面与网络。
 * 笔记编辑区只有一份（sentNoteEditRow），全屏解读时挪进解读页下半屏、用完挪回原处。
 */
final class ReaderQuery {

    /** 阅读页提供的能力 */
    interface Host {
        /** 当前选区 [首, 末]；不在选句模式返回 null */
        int[] range();

        /** 一段原文（按当前简繁、不含拼音） */
        String shownText(int a, int b);

        /** 同一段原文的另一种字形（显示繁体时给简体，反之亦然）：服务端拿两种字形去网页里找原文 */
        String otherScriptText(int a, int b);

        String bookId();

        String bookTitle();

        String chapterTitle(int flat);

        String sentId(int flat);

        /** 开始写这段的笔记（已在写则什么也不做） */
        void startNoteEdit(int a, int b);

        boolean isEditingNote();

        /** 往正在写的笔记末尾追加一段 */
        void appendToNote(String text);

        /** 选句界面按当前状态重画（顶栏、操作条、面板） */
        void renderSelection();

        /** 选区附近的阅读区高度（半屏网页按它算） */
        int rootHeight();

        /** 光标回到笔记输入框并弹出键盘 */
        void focusNote();
    }

    enum Mode {NONE, COMPOSE, EXPLAIN, WEB}

    private static final int INK = 0xFF26221C, ACCENT = 0xFF9E3B2B, SUB = 0xFF6B6358,
            LINE = 0xFFE5DED0, LINE_STRONG = 0xFFCFC6B4;
    private static final String PREF_CHIPS = "query_chips";
    private static final String PREF_ENGINE = "search_engine_pref";

    private final Activity act;
    private final Host host;
    private final SharedPreferences prefs;
    private Mode mode = Mode.NONE;

    // 查询面板
    private final View queryRow;
    private final LinearLayout queryChips;
    private final EditText queryAsk;
    private final TextView txtQueryTitle;
    private final List<String> chips = new ArrayList<>();

    // 全屏结果页（兼「研究」）
    private final View explainView, explainActions;
    private final LinearLayout explainNoteHost, explainSections, researchChips;
    private final ScrollView explainScroll;
    private final TextView explainQuote, explainMeta, explainStatus, txtExplainTitle;
    private final View btnExplainBack, btnExplainMore, btnExplainClose, btnExplainNote, btnFollowSend;
    private final EditText explainFollowEdit;
    private Explain.Result result;
    private String resultKey;
    private int ra = -1, rb = -1;
    private boolean loading;
    /** 从写笔记页点「问 AI」进来的：收起后回到整页写 */
    private boolean research;
    /** 请求序号：关掉或换了一次查询后，晚到的旧响应直接丢掉 */
    private int reqSeq;
    private final Set<String> taken = new HashSet<>();
    private String openSource = "";

    // 笔记编辑区挪进结果页时记住原位
    private View editorRow;
    private ViewGroup editorHome;
    private int editorHomeIndex = -1;

    // 半屏网页
    private final View webSheet;
    private final FrameLayout webSheetHost;
    private final TextView btnWebEngine, txtWebWhy;
    private WebView webView;
    private String webUrl = "";

    ReaderQuery(Activity act, Host host, SharedPreferences prefs) {
        this.act = act;
        this.host = host;
        this.prefs = prefs;
        queryRow = act.findViewById(R.id.queryRow);
        queryChips = act.findViewById(R.id.queryChips);
        queryAsk = act.findViewById(R.id.queryAsk);
        txtQueryTitle = act.findViewById(R.id.txtQueryTitle);
        explainView = act.findViewById(R.id.explainView);
        explainActions = act.findViewById(R.id.explainActions);
        explainNoteHost = act.findViewById(R.id.explainNoteHost);
        explainSections = act.findViewById(R.id.explainSections);
        researchChips = act.findViewById(R.id.researchChips);
        explainScroll = act.findViewById(R.id.explainScroll);
        explainQuote = act.findViewById(R.id.explainQuote);
        explainMeta = act.findViewById(R.id.explainMeta);
        explainStatus = act.findViewById(R.id.explainStatus);
        txtExplainTitle = act.findViewById(R.id.txtExplainTitle);
        btnExplainBack = act.findViewById(R.id.btnExplainBack);
        btnExplainMore = act.findViewById(R.id.btnExplainMore);
        btnExplainClose = act.findViewById(R.id.btnExplainClose);
        btnExplainNote = act.findViewById(R.id.btnExplainNote);
        btnFollowSend = act.findViewById(R.id.btnExplainFollowSend);
        explainFollowEdit = act.findViewById(R.id.explainFollowEdit);
        webSheet = act.findViewById(R.id.webSheet);
        webSheetHost = act.findViewById(R.id.webSheetHost);
        btnWebEngine = act.findViewById(R.id.btnWebEngine);
        txtWebWhy = act.findViewById(R.id.txtWebWhy);

        String saved = prefs.getString(PREF_CHIPS, null);
        chips.addAll(Explain.normalizeChips(saved != null
                ? Arrays.asList(saved.split(",")) : Arrays.asList(Explain.DEFAULT_CHIPS)));

        act.findViewById(R.id.btnQueryAi).setOnClickListener(v -> askAi());
        act.findViewById(R.id.btnQueryWeb).setOnClickListener(v -> openWeb());
        act.findViewById(R.id.btnQueryClose).setOnClickListener(v -> close());
        btnExplainBack.setOnClickListener(v -> closeExplain());
        btnExplainClose.setOnClickListener(v -> closeResearch());
        btnExplainMore.setOnClickListener(this::showMore);
        btnExplainNote.setOnClickListener(v -> noteFromHere());
        btnFollowSend.setOnClickListener(v -> sendFollow());
        explainFollowEdit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence c, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence c, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                renderSend();
            }
        });
        act.findViewById(R.id.btnWebClose).setOnClickListener(v -> close());
        act.findViewById(R.id.btnWebBrowser).setOnClickListener(v -> openInBrowser(webUrl));
        act.findViewById(R.id.btnWebNote).setOnClickListener(v -> noteFromHere());
        act.findViewById(R.id.btnWebAi).setOnClickListener(v -> askAi());
        btnWebEngine.setOnClickListener(this::pickEngine);
        explainStatus.setOnClickListener(v -> {
            if (!loading && result == null && ra >= 0) runAi(false, research ? "" : ask());
        });
    }

    private int dp(int v) {
        return Math.round(v * act.getResources().getDisplayMetrics().density);
    }

    Mode mode() {
        return mode;
    }

    boolean isComposing() {
        return mode == Mode.COMPOSE;
    }

    boolean isWeb() {
        return mode == Mode.WEB;
    }

    boolean isExplain() {
        return mode == Mode.EXPLAIN;
    }

    // ---------- 查询面板 ----------

    void openCompose() {
        int[] r = host.range();
        if (r == null) return;
        mode = Mode.COMPOSE;
        txtQueryTitle.setText(r[1] > r[0] ? "查这 " + (r[1] - r[0] + 1) + " 句" : "查这一句");
        renderChips();
        host.renderSelection();
    }

    private void renderChips() {
        // 查询面板里两个一排
        queryChips.removeAllViews();
        LinearLayout row = null;
        for (int i = 0; i < Explain.CHIPS.length; i++) {
            final String c = Explain.CHIPS[i];
            if (i % 2 == 0) {
                row = new LinearLayout(act);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rp.topMargin = dp(8);
                queryChips.addView(row, rp);
            }
            boolean on = chips.contains(c);
            TextView t = chip(c, on, on ? "✓ " + c : c, 15);
            t.setOnClickListener(v -> {
                toggleChip(c);
                renderChips();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1f);
            if (i % 2 == 1) lp.leftMargin = dp(8);
            row.addView(t, lp);
        }
        // 研究形态里一排四个
        researchChips.removeAllViews();
        for (int i = 0; i < Explain.CHIPS.length; i++) {
            final String c = Explain.CHIPS[i];
            TextView t = chip(c, chips.contains(c), c, 13);
            t.setOnClickListener(v -> toggleResearchChip(c));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1f);
            if (i > 0) lp.leftMargin = dp(8);
            researchChips.addView(t, lp);
        }
    }

    private TextView chip(String name, boolean on, String label, int sp) {
        TextView t = new TextView(act);
        t.setText(label);
        t.setTextSize(sp);
        t.setMaxLines(1);
        t.setGravity(Gravity.CENTER);
        t.setTextColor(on ? 0xFFFFFFFF : INK);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(24));
        g.setColor(on ? INK : 0xFFFFFFFF);
        g.setStroke(dp(1), on ? INK : LINE_STRONG);
        t.setBackground(g);
        t.setContentDescription(name + (on ? "，已选" : "，未选"));
        return t;
    }

    private void toggleChip(String c) {
        if (chips.contains(c)) chips.remove(c);
        else chips.add(c);
        List<String> n = Explain.normalizeChips(chips);
        chips.clear();
        chips.addAll(n);
        prefs.edit().putString(PREF_CHIPS, String.join(",", chips)).apply();
    }

    private String ask() {
        return queryAsk.getText().toString().trim();
    }

    /** 收起查询（面板、网页、结果页都关），回到选句操作条 */
    void close() {
        reqSeq++;
        loading = false;
        boolean wasExplain = mode == Mode.EXPLAIN;
        mode = Mode.NONE;
        research = false;
        if (wasExplain || explainView.getVisibility() == View.VISIBLE) {
            detachEditor();
            explainView.setVisibility(View.GONE);
        }
        webSheet.setVisibility(View.GONE);
        hideKeyboard(queryAsk);
        host.renderSelection();
    }

    /** 选区变了、退出选句、换内容：查询整个作废（问题框清空，问法记着） */
    void reset() {
        close();
        queryAsk.setText("");
        explainFollowEdit.setText("");
        result = null;
        resultKey = null;
        ra = rb = -1;
    }

    /** 返回键：一层层退（结果页/网页 → 查询面板）；没有可退的返回 false */
    boolean onBack() {
        if (closeResearch()) return true;
        if (mode == Mode.EXPLAIN || mode == Mode.WEB) {
            backToCompose();
            return true;
        }
        if (mode == Mode.COMPOSE) {
            close();
            return true;
        }
        return false;
    }

    private void backToCompose() {
        reqSeq++;
        loading = false;
        research = false;
        detachEditor();
        explainView.setVisibility(View.GONE);
        webSheet.setVisibility(View.GONE);
        openCompose();
    }

    private void closeExplain() {
        if (host.isEditingNote()) return;
        backToCompose();
    }

    private void showMore(View anchor) {
        PopupMenu m = new PopupMenu(act, anchor);
        m.getMenu().add(0, 1, 1, "复制");
        if (!host.isEditingNote()) m.getMenu().add(0, 2, 2, "改问题");
        m.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) copyResult();
            else backToCompose();
            return true;
        });
        m.show();
    }

    // ---------- 问 AI ----------

    private void askAi() {
        if (host.range() == null) return;
        if (!Explain.canAsk(chips, ask())) {
            Toast.makeText(act, "选一个问法，或写下想问的", Toast.LENGTH_SHORT).show();
            return;
        }
        hideKeyboard(queryAsk);
        webSheet.setVisibility(View.GONE);
        research = false;
        explainFollowEdit.setText("");
        runAi(true, ask());
    }

    /** 写笔记页点「问 AI」：上面研究、下面接着写 */
    void openResearch(View editor) {
        if (!host.isEditingNote() || host.range() == null) return;
        mode = Mode.EXPLAIN;
        research = true;
        webSheet.setVisibility(View.GONE);
        explainFollowEdit.setText("");
        renderChips();
        hideKeyboard(editor);
        onNoteEditStarted(editor);
        runAi(true, "");
    }

    /** 收起研究回到整页写；不在研究形态返回 false */
    boolean closeResearch() {
        if (mode != Mode.EXPLAIN || !research) return false;
        reqSeq++;
        loading = false;
        research = false;
        hideKeyboard(explainFollowEdit);
        detachEditor();
        explainView.setVisibility(View.GONE);
        mode = Mode.NONE;
        host.renderSelection();
        host.focusNote();
        return true;
    }

    private void applyHeader() {
        boolean editing = host.isEditingNote();
        txtExplainTitle.setText(research ? "和 AI 研究这一句" : "网上找到的");
        txtExplainTitle.setGravity(research ? Gravity.CENTER_VERTICAL : Gravity.CENTER);
        txtExplainTitle.setPadding(research ? dp(12) : 0, 0, 0, 0);
        btnExplainBack.setVisibility(research ? View.GONE : View.VISIBLE);
        btnExplainMore.setVisibility(research ? View.GONE : View.VISIBLE);
        btnExplainClose.setVisibility(research ? View.VISIBLE : View.GONE);
        researchChips.setVisibility(research ? View.VISIBLE : View.GONE);
        explainActions.setVisibility(research || !editing ? View.VISIBLE : View.GONE);
        btnExplainNote.setVisibility(editing ? View.GONE : View.VISIBLE);
        explainFollowEdit.setHint(research ? "想接着问什么…" : "接着问一句…");
        explainQuote.setTextSize(research ? 17 : 20);
        explainMeta.setVisibility(research ? View.GONE : View.VISIBLE);
        renderSend();
    }

    private void renderSend() {
        btnFollowSend.setVisibility(research
                || explainFollowEdit.getText().toString().trim().length() > 0 ? View.VISIBLE : View.GONE);
    }

    private String metaLine() {
        String ch = host.chapterTitle(ra);
        return host.bookTitle() + (ch.isEmpty() ? "" : " · " + ch) + " · " + (rb - ra + 1) + " 句";
    }

    private String cacheKey(List<String> c, String q) {
        return Explain.cacheKey(host.bookId(), host.sentId(ra), host.sentId(rb), c, q);
    }

    private void runAi(boolean useCache, String q) {
        int[] r = host.range();
        if (r == null) return;
        ra = r[0];
        rb = r[1];
        mode = Mode.EXPLAIN;
        reqSeq++;
        loading = false;
        taken.clear();
        openSource = "";
        explainQuote.setText(host.shownText(ra, rb));
        explainMeta.setText(metaLine());
        explainView.setVisibility(View.VISIBLE);
        applyHeader();
        explainScroll.scrollTo(0, 0);
        host.renderSelection();

        final List<String> c = new ArrayList<>(chips);
        resultKey = cacheKey(c, q);
        result = null;
        if (!Explain.canAsk(c, q)) {
            explainSections.removeAllViews();
            note("想弄清什么？点下面一项，或者直接问。", SUB);
            return;
        }
        Explain.Result cached = useCache ? ExplainCache.get(act).lookup(resultKey) : null;
        if (cached != null) {
            result = cached;
            explainMeta.setText(metaLine() + " · 上次查到的");
            renderResult();
            return;
        }
        renderPending(c, q);
        final String key = resultKey;
        request(c, q, "", res -> {
            result = res;
            keep(key, res);
            renderResult();
        }, msg -> showError(msg));
    }

    private interface Got {
        void got(Explain.Result res);
    }

    private interface Failed {
        void failed(String message);
    }

    /** 发一次请求；f 非空是追问（带上现有内容） */
    private void request(List<String> c, String q, String f, final Got ok, final Failed bad) {
        loading = true;
        final int seq = ++reqSeq;
        String body = Explain.buildRequestJson(host.shownText(ra, rb), host.otherScriptText(ra, rb),
                host.bookTitle(), host.chapterTitle(ra), c, q, f,
                f.isEmpty() || result == null ? null : Explain.fullText(result));
        AiChatClient.explain(act, body, new AiChatClient.Callback() {
            @Override
            public void onResponse(String json) {
                if (seq != reqSeq || act.isFinishing()) return;
                loading = false;
                Explain.Result res = Explain.parseResponse(json);
                if (res == null) bad.failed(reasonText(json));
                else ok.got(res);
            }

            @Override
            public void onFailure(AiChatClient.Failure fl, String msg) {
                if (seq != reqSeq || act.isFinishing()) return;
                loading = false;
                bad.failed(AiChatClient.friendlyExplain(fl));
            }
        });
    }

    /** 一个出处都没有的结果不存，下次重新查 */
    private void keep(String key, Explain.Result res) {
        if (key != null && Explain.hasAnySource(res)) ExplainCache.get(act).put(key, res);
    }

    private static String reasonText(String json) {
        try {
            String reason = new JSONObject(json).optString("reason", "");
            if ("daily_limit".equals(reason)) return "今天问得有点多了，明天再来；也可以先「查网页」。";
            if ("no_sources".equals(reason)) return "这次没在网上查到相关资料，可以换个问法，或者先「查网页」。";
        } catch (Exception ignored) {
        }
        return "这次没能得到像样的回答（AI 交回的内容不合格式），可以再试一次，或者先「查网页」。";
    }

    /** 研究时点问法：选上就查这一项（查过的直接显示），取消就收起这一节 */
    private void toggleResearchChip(String c) {
        boolean adding = !chips.contains(c);
        boolean need = adding && Explain.sectionFor(result, c) == null;
        if (need && loading) {
            Toast.makeText(act, "还在查，稍等", Toast.LENGTH_SHORT).show();
            return;
        }
        toggleChip(c);
        renderChips();
        if (!need) {
            if (result != null) renderResultKeepScroll();
            return;
        }
        final List<String> one = new ArrayList<>();
        one.add(c);
        final String key = cacheKey(one, "");
        Explain.Result cached = ExplainCache.get(act).lookup(key);
        if (cached != null) {
            result = Explain.merge(result, cached);
            renderResultKeepScroll();
            return;
        }
        note("「" + c + "」正在网上找…", SUB);
        request(one, "", "", res -> {
            keep(key, res);
            result = Explain.merge(result, res);
            renderResultKeepScroll();
        }, msg -> {
            toggleChip(c);
            renderChips();
            note(msg, ACCENT);
        });
    }

    private void note(String text, int color) {
        explainStatus.setVisibility(View.VISIBLE);
        explainStatus.setTextColor(color);
        explainStatus.setText(text);
    }

    private void showError(String msg) {
        explainSections.removeAllViews();
        note(msg + "\n（点这里重试）", ACCENT);
    }

    private void renderPending(List<String> c, String q) {
        explainSections.removeAllViews();
        explainStatus.setVisibility(View.GONE);
        List<String> titles = new ArrayList<>(c);
        if (!q.isEmpty()) titles.add(q);
        for (String t : titles) {
            LinearLayout box = sectionBox(t);
            TextView w = new TextView(act);
            w.setText("正在网上找…");
            w.setTextSize(13);
            w.setTextColor(SUB);
            w.setPadding(0, dp(4), 0, dp(12));
            box.addView(w);
            explainSections.addView(box);
        }
    }

    /** 一节：一道细线＋小标题 */
    private LinearLayout sectionBox(String title) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        View line = new View(act);
        line.setBackgroundColor(LINE);
        box.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        TextView h = new TextView(act);
        h.setText(title);
        h.setTextSize(15);
        h.setTypeface(null, Typeface.BOLD);
        h.setTextColor(INK);
        h.setPadding(0, dp(12), 0, 0);
        box.addView(h);
        return box;
    }

    private void renderResult() {
        explainSections.removeAllViews();
        if (result == null) return;
        int shown = 0;
        for (Explain.Section sec : result.sections) {
            String q = Explain.questionOf(sec);
            // 研究时取消掉的问法收起来
            if (research && q.isEmpty() && !chips.contains(sec.chip)) continue;
            LinearLayout box = sectionBox(q.isEmpty() ? sec.title : q);
            for (int j = 0; j < sec.points.size(); j++) box.addView(pointView(sec, j));
            explainSections.addView(box);
            shown++;
        }
        if (shown == 0) note("想弄清什么？点下面一项，或者直接问。", SUB);
        else note("「」里是网上原话，点出处看原网页。", SUB);
    }

    private View pointView(final Explain.Section sec, final int j) {
        final Explain.Point p = sec.points.get(j);
        final String id = sec.title + "#" + j;
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(8), 0, 0);
        TextView t = new TextView(act);
        t.setText(Explain.shownPoint(p));
        t.setTextSize(17);
        t.setTypeface(Typeface.SERIF);
        t.setTextColor(INK);
        t.setLineSpacing(0, 1.45f);
        t.setTextIsSelectable(true);
        box.addView(t);

        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView where = new TextView(act);
        final boolean hasLink = p.source != null && !p.source.url.isEmpty();
        where.setText(Explain.sourceLine(p) + (hasLink ? " ›" : ""));
        where.setTextSize(13);
        where.setTextColor(SUB);
        where.setGravity(Gravity.CENTER_VERTICAL);
        where.setMinHeight(dp(48));
        if (p.source != null) {
            where.setOnClickListener(v -> {
                // 原话直接看原网页；讲解先摊开它依据的那句，再从那里进网页
                if (hasLink && Explain.isDirectQuote(p)) {
                    openInBrowser(p.source.url);
                    return;
                }
                openSource = id.equals(openSource) ? "" : id;
                renderResultKeepScroll();
            });
        }
        row.addView(where, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        boolean done = taken.contains(id);
        TextView take = new TextView(act);
        take.setText(done ? "已摘入" : "摘入笔记");
        take.setTextSize(15);
        take.setTextColor(done ? SUB : ACCENT);
        take.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        take.setMinWidth(dp(80));
        take.setOnClickListener(v -> takePoint(sec, j, id));
        row.addView(take, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
        box.addView(row);
        if (p.source != null && id.equals(openSource)) box.addView(sourceBox(p.source));
        return box;
    }

    private View sourceBox(final Explain.Source src) {
        LinearLayout b = new LinearLayout(act);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(10));
        g.setColor(0xFFF7F3EA);
        b.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        b.setLayoutParams(lp);
        TextView where = new TextView(act);
        where.setText("出处 · " + src.where());
        where.setTextSize(12);
        where.setTextColor(0xFF6B6358);
        b.addView(where);
        if (!src.quote.isEmpty()) {
            TextView q = new TextView(act);
            q.setText("「" + src.quote + "」");
            q.setTextSize(15);
            q.setTextColor(INK);
            q.setLineSpacing(0, 1.3f);
            q.setTextIsSelectable(true);
            q.setPadding(0, dp(4), 0, 0);
            b.addView(q);
        }
        TextView st = new TextView(act);
        st.setText(src.verified ? "已在原网页核对到这句引文" : "没能在网页里核对到这句引文，请谨慎采用");
        st.setTextSize(11);
        st.setTextColor(src.verified ? 0xFF3F7A52 : SUB);
        st.setPadding(0, dp(6), 0, 0);
        b.addView(st);
        if (!src.url.isEmpty()) {
            TextView open = new TextView(act);
            open.setText("看原文网页 ›");
            open.setTextSize(13);
            open.setTextColor(ACCENT);
            open.setPadding(0, dp(6), 0, dp(2));
            open.setOnClickListener(v -> openInBrowser(src.url));
            b.addView(open);
        }
        return b;
    }

    private void renderResultKeepScroll() {
        int y = explainScroll.getScrollY();
        renderResult();
        explainScroll.post(() -> explainScroll.scrollTo(0, y));
    }

    private void takePoint(Explain.Section sec, int j, String id) {
        if (ra < 0 || j >= sec.points.size()) return;
        String piece = Explain.excerpt(sec, sec.points.get(j));
        if (!host.isEditingNote()) host.startNoteEdit(ra, rb);
        if (!host.isEditingNote()) return;
        host.appendToNote(piece);
        taken.add(id);
        renderResultKeepScroll();
        Toast.makeText(act, "已摘入笔记，可以再改", Toast.LENGTH_SHORT).show();
    }

    /** 结果页、网页里的「写笔记」 */
    private void noteFromHere() {
        int[] r = host.range();
        if (r == null) return;
        if (mode == Mode.WEB) webSheet.setVisibility(View.GONE);
        host.startNoteEdit(r[0], r[1]);
    }

    private void copyResult() {
        if (result == null) {
            Toast.makeText(act, loading ? "还在查，稍等" : "没有可复制的内容", Toast.LENGTH_SHORT).show();
            return;
        }
        String text = host.shownText(ra, rb) + "\n\n" + Explain.fullText(result);
        android.content.ClipboardManager cm = (android.content.ClipboardManager)
                act.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("explain", text));
        Toast.makeText(act, "已复制", Toast.LENGTH_SHORT).show();
    }

    private void sendFollow() {
        final String f = explainFollowEdit.getText().toString().trim();
        if (f.isEmpty() || ra < 0) return;
        if (loading) {
            Toast.makeText(act, "还在查，稍等", Toast.LENGTH_SHORT).show();
            return;
        }
        hideKeyboard(explainFollowEdit);
        note(f + "\n正在网上找…", SUB);
        explainScroll.post(() -> explainScroll.fullScroll(View.FOCUS_DOWN));
        final Explain.Result base = result;
        final String key = research ? null : resultKey;
        Got got = more -> {
            result = base == null ? more : Explain.append(base, more, f);
            keep(key, result);
            explainFollowEdit.setText("");
            renderResultKeepScroll();
            explainScroll.post(() -> explainScroll.fullScroll(View.FOCUS_DOWN));
        };
        Failed failed = msg -> note(msg, ACCENT);
        // 还没有内容时，这一句就是第一个问题
        if (base == null) request(new ArrayList<>(), f, "", got, failed);
        else request(new ArrayList<>(chips), "", f, got, failed);
    }

    // ---------- 笔记编辑区：结果页里写时挪到下半屏 ----------

    /** 阅读页开始写笔记时调用：在结果页里就把编辑区挪进来，下半屏平铺 */
    void onNoteEditStarted(View row) {
        if (mode != Mode.EXPLAIN) return;
        if (editorRow == null) {
            editorRow = row;
            editorHome = (ViewGroup) row.getParent();
            editorHomeIndex = editorHome.indexOfChild(row);
            editorHome.removeView(row);
            explainNoteHost.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            // 原文已在结果页顶上，笔记区里不再重复；下半屏按内容给高度
            View quote = row.findViewById(R.id.sentNoteQuoteBlock);
            if (quote != null) quote.setVisibility(View.GONE);
            sizeNoteEdit(row, false);
        }
        // 研究时下半屏只留标题栏和输入框，给资料让地方
        row.findViewById(R.id.sentNoteToolbar).setVisibility(research ? View.GONE : View.VISIBLE);
        row.findViewById(R.id.btnNoteAsk).setVisibility(View.GONE);
        row.setVisibility(View.VISIBLE);
        explainNoteHost.setVisibility(View.VISIBLE);
        applyHeader();
    }

    /** 整页时输入框占满剩下的高度；结果页下半屏里按内容长高 */
    private void sizeNoteEdit(View row, boolean fill) {
        android.widget.EditText e = row.findViewById(R.id.sentNoteEdit);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) e.getLayoutParams();
        lp.height = fill ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT;
        lp.weight = fill ? 1f : 0f;
        e.setLayoutParams(lp);
        e.setMinLines(fill ? 1 : 2);
        e.setMaxLines(fill ? Integer.MAX_VALUE : research ? 3 : 5);
    }

    /** 阅读页结束写笔记（取消或保存）时调用 */
    void onNoteEditEnded(boolean saved) {
        if (saved) {
            reset();
            return;
        }
        if (mode == Mode.EXPLAIN && research) {
            close();
        } else if (mode == Mode.EXPLAIN) {
            explainNoteHost.setVisibility(View.GONE);
            applyHeader();
            taken.clear();
            renderResultKeepScroll();
        } else if (mode == Mode.WEB) {
            showWebSheet();
        }
    }

    private void detachEditor() {
        if (editorRow == null) return;
        explainNoteHost.removeView(editorRow);
        View quote = editorRow.findViewById(R.id.sentNoteQuoteBlock);
        if (quote != null) quote.setVisibility(View.VISIBLE);
        editorRow.findViewById(R.id.sentNoteToolbar).setVisibility(View.VISIBLE);
        editorRow.findViewById(R.id.btnNoteAsk).setVisibility(View.VISIBLE);
        sizeNoteEdit(editorRow, true);
        editorHome.addView(editorRow, Math.min(editorHomeIndex, editorHome.getChildCount()),
                new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
        editorRow = null;
        explainNoteHost.setVisibility(View.GONE);
    }

    // ---------- 查网页 ----------

    private int enginePref() {
        int p = prefs.getInt(PREF_ENGINE, SearchEngine.PREF_AUTO);
        return p >= 0 && p <= 2 ? p : SearchEngine.PREF_AUTO;
    }

    private int engine() {
        String net = "", sim = "";
        try {
            TelephonyManager tm = (TelephonyManager) act.getSystemService(Activity.TELEPHONY_SERVICE);
            if (tm != null) {
                net = tm.getNetworkCountryIso();
                sim = tm.getSimCountryIso();
            }
        } catch (Exception ignored) {
        }
        return SearchEngine.pick(enginePref(), net, sim, TimeZone.getDefault().getID());
    }

    private void openWeb() {
        if (host.range() == null) return;
        hideKeyboard(queryAsk);
        mode = Mode.WEB;
        loadWeb();
        showWebSheet();
    }

    private void loadWeb() {
        int[] r = host.range();
        if (r == null) return;
        int e = engine();
        btnWebEngine.setText(SearchEngine.name(e) + " ▾");
        txtWebWhy.setText(SearchEngine.why(enginePref(), e));
        webUrl = SearchEngine.url(e, SearchEngine.query(host.shownText(r[0], r[1]), chips, ask()));
        if (webView == null) {
            webView = new WebView(act);
            WebSettings ws = webView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            webView.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                    String s = req.getUrl().getScheme();
                    if ("http".equals(s) || "https".equals(s)) {
                        webUrl = req.getUrl().toString();
                        return false;
                    }
                    return true; // 其他协议（拉起应用等）一律不跳
                }
            });
            webSheetHost.addView(webView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        webView.loadUrl(webUrl);
    }

    private void showWebSheet() {
        ViewGroup.LayoutParams lp = webSheet.getLayoutParams();
        lp.height = Math.round(host.rootHeight() * 0.58f);
        webSheet.setLayoutParams(lp);
        webSheet.setVisibility(View.VISIBLE);
        host.renderSelection();
    }

    private void pickEngine(View anchor) {
        PopupMenu m = new PopupMenu(act, anchor);
        for (int i = 0; i < SearchEngine.PREF_NAMES.length; i++) {
            m.getMenu().add(0, i, i, (i == enginePref() ? "✓ " : "") + SearchEngine.PREF_NAMES[i]
                    + (i == SearchEngine.PREF_AUTO ? "（按所在地）" : ""));
        }
        m.setOnMenuItemClickListener(item -> {
            prefs.edit().putInt(PREF_ENGINE, item.getItemId()).apply();
            loadWeb();
            return true;
        });
        m.show();
    }

    private void openInBrowser(String url) {
        if (url == null || url.isEmpty()) return;
        try {
            act.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(act, "没有可用的浏览器", Toast.LENGTH_SHORT).show();
        }
    }

    void onDestroy() {
        reqSeq++;
        if (webView != null) {
            webSheetHost.removeView(webView);
            webView.destroy();
            webView = null;
        }
    }

    private void hideKeyboard(View v) {
        android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager)
                        act.getSystemService(Activity.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }
}
