package com.ti.songdu;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.telephony.TelephonyManager;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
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
import java.util.List;
import java.util.TimeZone;

/**
 * 阅读页选句模式里的「查询」（查询一期）：选句 → 查询 → 查网页 / 问 AI。
 *
 * 三种状态（mode）：
 * - COMPOSE：操作条下方换成查询面板（快捷项可多选、问题框、查网页 / 问 AI）；
 * - EXPLAIN：全屏「解读」——原文在最顶上，按快捷项分节，每一点后面标出处
 *   （核实过的名家出处红字可点、没核实的灰字注明、没有出处的灰字「AI 概括」）；
 *   每节「摘入笔记」把这一节带进笔记；写笔记时下半屏变成平铺的笔记区、上半屏照样能滑；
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
    }

    enum Mode {NONE, COMPOSE, EXPLAIN, WEB}

    private static final int INK = 0xFF26221C, ACCENT = 0xFF9E3B2B, MUTED = 0xFF8A8174,
            QUIET = 0xFFA39A8C;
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
    private final TextView txtQueryHint;
    private final List<String> chips = new ArrayList<>();

    // 全屏解读
    private final View explainView, explainActions;
    private final LinearLayout explainNoteHost, explainSections, explainFollowRow;
    private final ScrollView explainScroll;
    private final TextView explainQuote, explainMeta, explainStatus, txtExplainTag;
    private final EditText explainFollowEdit;
    private Explain.Result result;
    private String resultKey;
    private int ra = -1, rb = -1;
    private boolean loading;
    /** 请求序号：关掉或换了一次查询后，晚到的旧响应直接丢掉 */
    private int reqSeq;
    private final List<Integer> takenSections = new ArrayList<>();
    private String openSource = "";

    // 笔记编辑区挪进解读页时记住原位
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
        txtQueryHint = act.findViewById(R.id.txtQueryHint);
        explainView = act.findViewById(R.id.explainView);
        explainActions = act.findViewById(R.id.explainActions);
        explainNoteHost = act.findViewById(R.id.explainNoteHost);
        explainSections = act.findViewById(R.id.explainSections);
        explainFollowRow = act.findViewById(R.id.explainFollowRow);
        explainScroll = act.findViewById(R.id.explainScroll);
        explainQuote = act.findViewById(R.id.explainQuote);
        explainMeta = act.findViewById(R.id.explainMeta);
        explainStatus = act.findViewById(R.id.explainStatus);
        txtExplainTag = act.findViewById(R.id.txtExplainTag);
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
        act.findViewById(R.id.btnExplainBack).setOnClickListener(v -> closeExplain());
        act.findViewById(R.id.btnExplainNote).setOnClickListener(v -> noteFromHere());
        act.findViewById(R.id.btnExplainFollow).setOnClickListener(v -> toggleFollow());
        act.findViewById(R.id.btnExplainCopy).setOnClickListener(v -> copyResult());
        act.findViewById(R.id.btnExplainRetry).setOnClickListener(v -> backToCompose());
        act.findViewById(R.id.btnExplainFollowSend).setOnClickListener(v -> sendFollow());
        act.findViewById(R.id.btnWebClose).setOnClickListener(v -> close());
        act.findViewById(R.id.btnWebBrowser).setOnClickListener(v -> openInBrowser(webUrl));
        act.findViewById(R.id.btnWebNote).setOnClickListener(v -> noteFromHere());
        act.findViewById(R.id.btnWebAi).setOnClickListener(v -> askAi());
        btnWebEngine.setOnClickListener(this::pickEngine);
        explainStatus.setOnClickListener(v -> {
            if (!loading && result == null && ra >= 0) runAi(false);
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
        if (host.range() == null) return;
        mode = Mode.COMPOSE;
        renderChips();
        int engine = engine();
        txtQueryHint.setText("问 AI：所选原文和问题会发到云端模型，它会联网查资料。查网页："
                + (enginePref() == SearchEngine.PREF_AUTO ? "自动用" + SearchEngine.name(engine)
                + "（按当前网络），网页左上角可换" : "用" + SearchEngine.name(engine)));
        host.renderSelection();
    }

    private void renderChips() {
        queryChips.removeAllViews();
        for (int i = 0; i < Explain.CHIPS.length; i++) {
            final String c = Explain.CHIPS[i];
            boolean on = chips.contains(c);
            TextView t = new TextView(act);
            t.setText(c);
            t.setTextSize(13);
            t.setGravity(Gravity.CENTER);
            t.setTextColor(on ? 0xFFF7F3EA : INK);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(18));
            g.setColor(on ? 0xFF2B2620 : 0xFFFFFFFF);
            g.setStroke(dp(1), on ? 0xFF2B2620 : 0xFFD8CEBC);
            t.setBackground(g);
            t.setContentDescription(c + (on ? "，已选" : "，未选"));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
            if (i > 0) lp.leftMargin = dp(6);
            t.setLayoutParams(lp);
            t.setOnClickListener(v -> {
                if (chips.contains(c)) chips.remove(c);
                else chips.add(c);
                List<String> n = Explain.normalizeChips(chips);
                chips.clear();
                chips.addAll(n);
                prefs.edit().putString(PREF_CHIPS, String.join(",", chips)).apply();
                renderChips();
            });
            queryChips.addView(t);
        }
    }

    private String ask() {
        return queryAsk.getText().toString().trim();
    }

    /** 收起查询（面板、网页、解读都关），回到选句操作条 */
    void close() {
        reqSeq++;
        loading = false;
        boolean wasExplain = mode == Mode.EXPLAIN;
        mode = Mode.NONE;
        if (wasExplain || explainView.getVisibility() == View.VISIBLE) {
            detachEditor();
            explainView.setVisibility(View.GONE);
        }
        webSheet.setVisibility(View.GONE);
        hideKeyboard(queryAsk);
        host.renderSelection();
    }

    /** 选区变了、退出选句、换内容：查询整个作废（问题框清空，快捷项记着） */
    void reset() {
        close();
        queryAsk.setText("");
        result = null;
        resultKey = null;
        ra = rb = -1;
    }

    /** 返回键：一层层退（追问框 → 解读/网页 → 查询面板）；没有可退的返回 false */
    boolean onBack() {
        if (mode == Mode.EXPLAIN && explainFollowRow.getVisibility() == View.VISIBLE) {
            explainFollowRow.setVisibility(View.GONE);
            hideKeyboard(explainFollowEdit);
            return true;
        }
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
        detachEditor();
        explainView.setVisibility(View.GONE);
        webSheet.setVisibility(View.GONE);
        openCompose();
    }

    private void closeExplain() {
        if (host.isEditingNote()) return;
        backToCompose();
    }

    // ---------- 问 AI ----------

    private void askAi() {
        if (host.range() == null) return;
        if (!Explain.canAsk(chips, ask())) {
            Toast.makeText(act, "选一个快捷项，或写下想问的", Toast.LENGTH_SHORT).show();
            return;
        }
        hideKeyboard(queryAsk);
        webSheet.setVisibility(View.GONE);
        runAi(true);
    }

    private void runAi(boolean useCache) {
        int[] r = host.range();
        if (r == null) return;
        ra = r[0];
        rb = r[1];
        mode = Mode.EXPLAIN;
        takenSections.clear();
        openSource = "";
        explainFollowRow.setVisibility(View.GONE);
        explainQuote.setText(host.shownText(ra, rb));
        String ch = host.chapterTitle(ra);
        explainMeta.setText((host.bookTitle() + (ch.isEmpty() ? "" : " · " + ch))
                + " · " + (rb - ra + 1) + " 句");
        explainView.setVisibility(View.VISIBLE);
        explainActions.setVisibility(View.VISIBLE);
        explainScroll.scrollTo(0, 0);
        host.renderSelection();

        final List<String> c = new ArrayList<>(chips);
        final String q = ask();
        resultKey = Explain.cacheKey(host.bookId(), host.sentId(ra), host.sentId(rb), c, q);
        Explain.Result cached = useCache ? ExplainCache.get(act).lookup(resultKey) : null;
        if (cached != null) {
            result = cached;
            loading = false;
            txtExplainTag.setText("已存 · 没有重新联网");
            renderResult();
            return;
        }
        result = null;
        loading = true;
        txtExplainTag.setText("AI 联网解读");
        renderPending(c, q);
        final int seq = ++reqSeq;
        final String key = resultKey;
        String body = Explain.buildRequestJson(host.shownText(ra, rb), host.otherScriptText(ra, rb),
                host.bookTitle(), ch, c, q, null, null);
        AiChatClient.explain(act, body, new AiChatClient.Callback() {
            @Override
            public void onResponse(String json) {
                if (seq != reqSeq || act.isFinishing()) return;
                loading = false;
                Explain.Result res = Explain.parseResponse(json);
                if (res == null) {
                    showError(reasonText(json));
                    return;
                }
                result = res;
                ExplainCache.get(act).put(key, res);
                renderResult();
            }

            @Override
            public void onFailure(AiChatClient.Failure f, String msg) {
                if (seq != reqSeq || act.isFinishing()) return;
                loading = false;
                showError(AiChatClient.friendlyExplain(f));
            }
        });
    }

    private static String reasonText(String json) {
        try {
            String reason = new JSONObject(json).optString("reason", "");
            if ("daily_limit".equals(reason)) return "今天问得有点多了，明天再来；也可以先「查网页」。";
        } catch (Exception ignored) {
        }
        return "这次没能得到像样的解读（AI 交回的内容不合格式），点这里再试一次，或者先「查网页」。";
    }

    private void showError(String msg) {
        explainSections.removeAllViews();
        explainStatus.setVisibility(View.VISIBLE);
        explainStatus.setTextColor(ACCENT);
        explainStatus.setText(msg + "\n（点这里重试）");
    }

    private void renderPending(List<String> c, String q) {
        explainSections.removeAllViews();
        explainStatus.setVisibility(View.GONE);
        List<String> titles = new ArrayList<>(c);
        if (!q.isEmpty()) titles.add("你问：" + q);
        for (String t : titles) {
            LinearLayout card = card();
            TextView h = new TextView(act);
            h.setText(t);
            h.setTextSize(15);
            h.setTypeface(null, Typeface.BOLD);
            h.setTextColor(INK);
            card.addView(h);
            TextView w = new TextView(act);
            w.setText("正在联网查…");
            w.setTextSize(12);
            w.setTextColor(MUTED);
            w.setPadding(0, dp(10), 0, 0);
            card.addView(w);
            explainSections.addView(card);
        }
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        g.setColor(0xFFFFFFFF);
        g.setStroke(dp(1), 0xFFEDE5D5);
        card.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16);
        card.setLayoutParams(lp);
        return card;
    }

    private void renderResult() {
        explainSections.removeAllViews();
        if (result == null) return;
        for (int k = 0; k < result.sections.size(); k++) {
            explainSections.addView(sectionView(k, result.sections.get(k)));
        }
        explainStatus.setVisibility(View.VISIBLE);
        explainStatus.setTextColor(MUTED);
        explainStatus.setText("出处说明：红字「——名家《书》」已在原网页核对到引文，可以点开看；"
                + "灰字「未核实」表示没能核对到，请谨慎采用；「AI 概括」表示没有找到出处。"
                + "AI 也会出错，重要的地方请以原书为准。");
    }

    private View sectionView(final int k, final Explain.Section sec) {
        LinearLayout card = card();
        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(act);
        title.setText(sec.title);
        title.setTextSize(15);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(INK);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView take = new TextView(act);
        boolean taken = takenSections.contains(k);
        take.setText(taken ? "✓ 已摘入" : "摘入笔记");
        take.setTextSize(13);
        take.setTextColor(ACCENT);
        take.setGravity(Gravity.CENTER);
        take.setPadding(dp(12), 0, dp(12), 0);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(16));
        g.setColor(0xFFFBF4F2);
        g.setStroke(dp(1), 0xFFE2C9C3);
        take.setBackground(g);
        take.setOnClickListener(v -> takeSection(k));
        head.addView(take, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        card.addView(head);
        for (int j = 0; j < sec.points.size(); j++) {
            card.addView(pointView(k + "-" + j, sec.points.get(j)));
        }
        return card;
    }

    private View pointView(final String id, final Explain.Point p) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(8), 0, 0);
        TextView t = new TextView(act);
        t.setTextSize(16);
        t.setTextColor(INK);
        t.setLineSpacing(0, 1.35f);
        SpannableStringBuilder sb = new SpannableStringBuilder(p.text);
        if (p.source == null) {
            int s = sb.length();
            sb.append(" —— AI 概括");
            sb.setSpan(new ForegroundColorSpan(QUIET), s, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new RelativeSizeSpan(0.75f), s, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        } else {
            final boolean ok = p.source.verified;
            int s = sb.length();
            sb.append(" ——").append(p.source.label()).append(ok ? "" : "（未核实）");
            final int color = ok ? ACCENT : QUIET;
            sb.setSpan(new ClickableSpan() {
                @Override
                public void onClick(View widget) {
                    openSource = id.equals(openSource) ? "" : id;
                    renderResultKeepScroll();
                }

                @Override
                public void updateDrawState(TextPaint ds) {
                    ds.setColor(color);
                    ds.setUnderlineText(ok);
                }
            }, s, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new RelativeSizeSpan(0.88f), s, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            t.setMovementMethod(LinkMovementMethod.getInstance());
        }
        t.setText(sb);
        box.addView(t);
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
        st.setTextColor(src.verified ? 0xFF3F7A52 : QUIET);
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

    private void takeSection(int k) {
        if (result == null || k >= result.sections.size() || ra < 0) return;
        String piece = Explain.sectionExcerpt(result.sections.get(k));
        if (!host.isEditingNote()) host.startNoteEdit(ra, rb);
        if (!host.isEditingNote()) return;
        host.appendToNote(piece);
        if (!takenSections.contains(k)) takenSections.add(k);
        renderResultKeepScroll();
        Toast.makeText(act, "已摘入笔记，可以再改", Toast.LENGTH_SHORT).show();
    }

    /** 解读页、网页里的「写笔记」 */
    private void noteFromHere() {
        int[] r = host.range();
        if (r == null) return;
        if (mode == Mode.WEB) webSheet.setVisibility(View.GONE);
        host.startNoteEdit(r[0], r[1]);
    }

    private void copyResult() {
        if (result == null) {
            Toast.makeText(act, loading ? "还在查，稍等" : "没有可复制的解读", Toast.LENGTH_SHORT).show();
            return;
        }
        String text = host.shownText(ra, rb) + "\n\n" + Explain.fullText(result);
        android.content.ClipboardManager cm = (android.content.ClipboardManager)
                act.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("explain", text));
        Toast.makeText(act, "已复制解读全文", Toast.LENGTH_SHORT).show();
    }

    private void toggleFollow() {
        if (result == null) {
            Toast.makeText(act, loading ? "还在查，稍等" : "先得到解读再追问", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean show = explainFollowRow.getVisibility() != View.VISIBLE;
        explainFollowRow.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            explainFollowEdit.requestFocus();
            explainScroll.post(() -> explainScroll.fullScroll(View.FOCUS_DOWN));
        } else {
            hideKeyboard(explainFollowEdit);
        }
    }

    private void sendFollow() {
        final String f = explainFollowEdit.getText().toString().trim();
        if (f.isEmpty() || result == null || loading) return;
        hideKeyboard(explainFollowEdit);
        loading = true;
        explainStatus.setVisibility(View.VISIBLE);
        explainStatus.setTextColor(MUTED);
        explainStatus.setText("追问：" + f + "\n正在联网查…");
        final int seq = ++reqSeq;
        final Explain.Result base = result;
        final String key = resultKey;
        String body = Explain.buildRequestJson(host.shownText(ra, rb), host.otherScriptText(ra, rb),
                host.bookTitle(), host.chapterTitle(ra), chips, "", f, Explain.fullText(base));
        AiChatClient.explain(act, body, new AiChatClient.Callback() {
            @Override
            public void onResponse(String json) {
                if (seq != reqSeq || act.isFinishing()) return;
                loading = false;
                Explain.Result more = Explain.parseResponse(json);
                if (more == null) {
                    explainStatus.setTextColor(ACCENT);
                    explainStatus.setText("追问没有得到像样的回答，换个说法再问一次");
                    return;
                }
                result = Explain.append(base, more, f);
                if (key != null) ExplainCache.get(act).put(key, result);
                explainFollowEdit.setText("");
                explainFollowRow.setVisibility(View.GONE);
                renderResultKeepScroll();
                explainScroll.post(() -> explainScroll.fullScroll(View.FOCUS_DOWN));
            }

            @Override
            public void onFailure(AiChatClient.Failure fl, String msg) {
                if (seq != reqSeq || act.isFinishing()) return;
                loading = false;
                explainStatus.setTextColor(ACCENT);
                explainStatus.setText(AiChatClient.friendlyExplain(fl));
            }
        });
    }

    // ---------- 笔记编辑区：全屏解读时挪到下半屏 ----------

    /** 阅读页开始写笔记时调用：在解读页里就把编辑区挪进来，下半屏平铺 */
    void onNoteEditStarted(View row) {
        if (mode != Mode.EXPLAIN) return;
        if (editorRow == null) {
            editorRow = row;
            editorHome = (ViewGroup) row.getParent();
            editorHomeIndex = editorHome.indexOfChild(row);
            editorHome.removeView(row);
            explainNoteHost.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            // 原文已在解读页顶上，笔记区里不再重复；下半屏按内容给高度
            View quote = row.findViewById(R.id.sentNoteQuoteBlock);
            if (quote != null) quote.setVisibility(View.GONE);
            sizeNoteEdit(row, false);
        }
        row.setVisibility(View.VISIBLE);
        explainActions.setVisibility(View.GONE);
        explainFollowRow.setVisibility(View.GONE);
        explainNoteHost.setVisibility(View.VISIBLE);
    }

    /** 整页时输入框占满剩下的高度；解读页下半屏里按内容长高（2–5 行） */
    private void sizeNoteEdit(View row, boolean fill) {
        android.widget.EditText e = row.findViewById(R.id.sentNoteEdit);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) e.getLayoutParams();
        lp.height = fill ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT;
        lp.weight = fill ? 1f : 0f;
        e.setLayoutParams(lp);
        e.setMinLines(fill ? 1 : 2);
        e.setMaxLines(fill ? Integer.MAX_VALUE : 5);
    }

    /** 阅读页结束写笔记（取消或保存）时调用 */
    void onNoteEditEnded(boolean saved) {
        if (saved) {
            reset();
            return;
        }
        if (mode == Mode.EXPLAIN) {
            explainNoteHost.setVisibility(View.GONE);
            explainActions.setVisibility(View.VISIBLE);
            takenSections.clear();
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
        sizeNoteEdit(editorRow, true);
        editorHome.addView(editorRow, Math.min(editorHomeIndex, editorHome.getChildCount()),
                new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
        editorRow = null;
        explainNoteHost.setVisibility(View.GONE);
        explainActions.setVisibility(View.VISIBLE);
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
