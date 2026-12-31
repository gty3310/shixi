package com.ti.songdu;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Outline;
import android.graphics.PorterDuff;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * v1.39.0 AI 记遍数对话层（首页/篇目页共用，DESIGN.md §2）：
 * 底部升起面板——消息流、输入与草稿、确认卡、落账与回执都在这里。
 *
 * 纪律（与设计稿逐条对位）：
 * - 解析走 AiChatClient → shixi-chat；校验/换算走 AiPassPlanner；
 *   落账只经 PassCounter，确认卡点「确认记账」才落，取消整卡作废。
 * - 确认卡文案由本地结构化字段拼装，不用模型原话；落账回执的数值
 *   落账后再读一次账本回显，不拿预览值冒充结果。
 * - 草稿存 reader_prefs（aiChatDraft），进程被杀/无网/误关都不丢；
 *   对话上下文只存本机最近 10 轮（aiChatContext），供解析消指代。
 * - 无网/失败：明示原因，原话留在对话里并回填草稿，绝不假装已记。
 * - v2（v1.42.0，DESIGN-V2.md）：tool 调用按 action 渲染——record 出
 *   确认卡（点 op 行可改数）、show_list 出清单卡（点选成句重走解析）；
 *   未决卡至多一张：新一句话到来即作废旧卡；清单卡的 pending 只活在
 *   内存里，对话层关掉即作废（Claude 评审 Q3 口径）。
 * - v1.44.0 形态（用户 2026-12-05 定版、12-06 晨纠正）：对话层改底部
 *   悬浮小框（布局在 panel_ai_chat.xml）；每条 AI 回复气泡下带一行小
 *   操作钮——播放（经 ReplySpeaker 发声）、复制、点赞、点踩（互斥可
 *   取消）；点赞/点踩随聊天记录存本机（上下文 JSON 的 fb 字段），不
 *   回传云端；用户自己的气泡不带这行。
 * - v1.45.0：播放默认走本地 Kokoro 模型（{@link KokoroSpeaker}，离线
 *   中英混读）；模型未下载时回退系统 TTS 并明示（本场首次播放时提示
 *   去设置下载）。悬浮钮补建议角标（设计稿欠账）：有未看的本地建议时
 *   钮角右上加朱砂角标（内标条数），打开对话层即已看、角标清除；显隐
 *   口径在 {@link SuggestBadgePolicy}，建议的本地重算由 refreshFab 在
 *   缓存过期/标脏时顺带做（设计稿触发点①的本地部分，不联网）。
 */
public final class AiChatPanel {

    /** 落账成功后通知宿主刷新它自己的统计显示。 */
    public interface Host {
        void onAiPassRecorded();
    }

    static final String PREF = "reader_prefs";
    static final String KEY_ENABLED = "aiChatEnabled";
    static final String KEY_DRAFT = "aiChatDraft";
    static final String KEY_CONTEXT = "aiChatContext";
    static final String KEY_HINT_SHOWN = "aiChatHintShown";
    private static final int MAX_CONTEXT_MSGS = 20; // 10 轮＝用户+助手各 10 条

    private final Activity activity;
    private final Context ctx;
    private final String stickyBookId;
    private final Host host;
    private final SharedPreferences prefs;

    private final View root;
    private final View sheet;
    private final LinearLayout messages;
    private final ScrollView scroll;
    private final EditText input;
    private final Button sendBtn;
    private final View chipScroll;
    private final LinearLayout chipRow;

    // 本轮用的目录：发话与打开面板时重建，刚下载的书马上认得
    private AiPassPlanner.Catalog catalog;
    private boolean sending;

    // 回复朗读（v1.44.0 接口、v1.45.0 双实现）：发声只经 ReplySpeaker
    // 接口，面板只管播放钮状态与声源路由——本地模型在走 KokoroSpeaker，
    // 不在回退 SystemTtsSpeaker 并明示
    private final ReplySpeaker speaker;
    private final KokoroSpeaker kokoroSpeaker;
    private boolean modelHintShown;
    private ImageButton speakingBtn;
    private String speakingKey;

    // 建议角标（v1.45.0）：宿主布局里的角标视图（fabAiBadge），可缺失
    private final TextView badgeView;
    private ImageView fabView;

    // 未决卡（至多一张）：确认卡记按钮行，清单卡记行区＋按钮行，作废时摘掉并留状态行
    private LinearLayout pendingConfirmCard;
    private LinearLayout pendingConfirmBtnRow;
    private LinearLayout pendingListCard;
    private List<View> pendingListRemovables;

    public AiChatPanel(Activity activity, String stickyBookId, Host host) {
        this.activity = activity;
        this.ctx = activity;
        this.stickyBookId = stickyBookId;
        this.host = host;
        this.prefs = activity.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        this.root = activity.findViewById(R.id.aiChatRoot);
        this.sheet = activity.findViewById(R.id.aiChatSheet);
        this.messages = activity.findViewById(R.id.aiChatMessages);
        this.scroll = activity.findViewById(R.id.aiChatScroll);
        this.input = activity.findViewById(R.id.aiChatInput);
        this.sendBtn = activity.findViewById(R.id.aiChatSend);
        this.chipScroll = activity.findViewById(R.id.aiChatChipScroll);
        this.chipRow = activity.findViewById(R.id.aiChatChipRow);

        this.speaker = new SystemTtsSpeaker(ctx);
        this.kokoroSpeaker = new KokoroSpeaker(ctx);
        ReplySpeaker.Listener speakListener = (key, speaking) -> {
            if (!speaking) root.post(() -> clearSpeakingUi(key));
        };
        this.speaker.setListener(speakListener);
        this.kokoroSpeaker.setListener(speakListener);
        this.badgeView = activity.findViewById(R.id.fabAiBadge);

        activity.findViewById(R.id.aiChatScrim).setOnClickListener(v -> hide());
        activity.findViewById(R.id.aiChatClose).setOnClickListener(v -> hide());
        sendBtn.setOnClickListener(v -> sendCurrent());
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                prefs.edit().putString(KEY_DRAFT, s.toString()).apply();
            }
        });
        restoreHistory();
    }

    public static boolean enabled(Context ctx) {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getBoolean(KEY_ENABLED, true);
    }

    /** 设置页「一键清空」：对话上下文＋输入草稿＋建议相关存储（账本不受影响）。 */
    public static void clearLocalData(Context ctx) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .remove(KEY_DRAFT).remove(KEY_CONTEXT).apply();
        AiSuggestStore.clearAll(ctx);
    }

    // ---------------- 悬浮钮 ----------------

    /** 给悬浮钮装圆形裁切与点击行为；显隐听设置开关，由宿主在 onResume 调 refreshFab。 */
    public void bindFab(ImageView fab) {
        fabView = fab;
        fab.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        fab.setClipToOutline(true);
        fab.setOnClickListener(v -> show());
        // 角标是覆盖层里的兄弟视图：悬浮钮位置会被宿主动态调整（首页按
        // 播放条实高定位），角标须随钮的布局变化贴到钮角，不能写死边距
        fab.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> positionBadge());
        refreshFab(fab);
    }

    public void refreshFab(ImageView fab) {
        if (fab != null) fab.setVisibility(enabled(ctx) ? View.VISIBLE : View.GONE);
        refreshBadge();
    }

    // ---------------- 建议角标（v1.45.0） ----------------

    /**
     * 角标刷新（宿主 onResume 经 refreshFab 触发）：缓存过期/标脏时先只
     * 跑本地结算＋计算并存缓存（惰性口径的设计稿触发点①，不联网、不
     * 渲染 chip），再按 {@link SuggestBadgePolicy} 决定显隐与条数。
     */
    private void refreshBadge() {
        if (badgeView == null) return;
        LocalDate today = LocalDate.now();
        AiSuggestStore.Cache cache = AiSuggestStore.loadCache(ctx);
        if (cache == null || !today.equals(cache.date) || cache.dirty) {
            computeLocalCache(today);
            cache = AiSuggestStore.loadCache(ctx);
        }
        int local = 0;
        if (cache != null && today.equals(cache.date)) {
            for (AiSuggestStore.CacheItem it : cache.items) {
                if ("local".equals(it.source)) local++;
            }
        }
        boolean show = SuggestBadgePolicy.shouldShow(enabled(ctx),
                cache == null ? null : cache.date, local,
                AiSuggestStore.badgeSeenDate(ctx), today);
        badgeView.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            badgeView.setText(SuggestBadgePolicy.badgeText(local));
            positionBadge();
        }
    }

    /** 角标贴悬浮钮右上角（圆心压在钮角上）；钮未布局时跳过，等布局回调再贴。 */
    private void positionBadge() {
        if (badgeView == null || fabView == null) return;
        if (badgeView.getVisibility() != View.VISIBLE) return;
        int w = fabView.getWidth();
        if (w == 0) return;
        int bw = badgeView.getWidth();
        if (bw == 0) bw = dp(18);
        ViewGroup.LayoutParams lp = badgeView.getLayoutParams();
        if (lp instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
            int left = fabView.getLeft() + w - bw / 2;
            int top = fabView.getTop() - bw / 2;
            if (mlp.leftMargin != left || mlp.topMargin != top) {
                mlp.leftMargin = left;
                mlp.topMargin = top;
                badgeView.setLayoutParams(mlp);
            }
        }
    }

    // ---------------- 开关面板 ----------------

    public void show() {
        if (!enabled(ctx)) return;
        int h = activity.getResources().getDisplayMetrics().heightPixels;
        ViewGroup.LayoutParams lp = sheet.getLayoutParams();
        lp.height = h * 3 / 5; // v1.44.0 悬浮小框：高约六成屏，四边留白
        sheet.setLayoutParams(lp);
        root.setVisibility(View.VISIBLE);
        catalog = null;
        String draft = prefs.getString(KEY_DRAFT, "");
        if (draft != null && draft.length() > 0 && input.getText().length() == 0) {
            input.setText(draft);
            input.setSelection(draft.length());
        }
        if (!prefs.getBoolean(KEY_HINT_SHOWN, false)) {
            addSystemNote("这里的话会经云端解析，只适合记诵读遍数，别说敏感私事。");
            prefs.edit().putBoolean(KEY_HINT_SHOWN, true).apply();
        }
        // 打开对话层即视为已看：角标当天清除（建议本身照常在 chip 行里）
        AiSuggestStore.markBadgeSeen(ctx, LocalDate.now());
        if (badgeView != null) badgeView.setVisibility(View.GONE);
        refreshSuggestions();
        scrollToBottom();
    }

    public void hide() {
        // 收起即停朗读（用户口径）；清单卡的 pending 随对话层关闭即弃；
        // 确认卡留在对话流里、重开仍可决定
        speaker.stop();
        kokoroSpeaker.stop();
        clearSpeakingUi(speakingKey);
        voidListCard("已作废");
        root.setVisibility(View.GONE);
    }

    public boolean isShown() {
        return root.getVisibility() == View.VISIBLE;
    }

    // ---------------- 发送与响应 ----------------

    private void sendCurrent() {
        if (sending) return;
        String text = input.getText().toString().trim();
        if (text.length() == 0) return;
        input.setText("");
        prefs.edit().remove(KEY_DRAFT).apply();
        sendText(text);
    }

    /** 产生当前未决确认卡的那句用户原话（落账后写进建议的原文样本）。 */
    private String pendingUtterance;

    /** 发送一句话走解析（输入框、清单点选与建议 chip 共用）：新一句话即打断未决卡。 */
    private void sendText(String text) {
        if (sending) return;
        hideChips();
        pendingUtterance = text;
        voidConfirmCard("已作废");
        voidListCard("已作废");
        addUserBubble(text);
        appendContext("user", text);
        final TextView pending = addSystemNote("正在解析…");
        sending = true;
        sendBtn.setEnabled(false);
        // 目录在发话时现建；回话按同一份目录对序号
        catalog = null;
        final AiPassPlanner.Catalog sent = catalog();
        AiChatClient.parse(ctx, text, LocalDate.now(), sent, contextTurns(),
                stickyBookId, new AiChatClient.Callback() {
                    @Override public void onResponse(String responseJson) {
                        sending = false;
                        sendBtn.setEnabled(true);
                        removeView(pending);
                        catalog = sent;
                        handleResponse(responseJson);
                    }

                    @Override public void onFailure(AiChatClient.Failure f, String friendly) {
                        sending = false;
                        sendBtn.setEnabled(true);
                        removeView(pending);
                        addAssistantBubble(friendly);
                        // 原话回填草稿，连上网/服务恢复后改一下就能重发
                        prefs.edit().putString(KEY_DRAFT, text).apply();
                        if (input.getText().length() == 0) {
                            input.setText(text);
                            input.setSelection(text.length());
                        }
                    }
                });
    }

    private void handleResponse(String responseJson) {
        AiPassPlanner.Result r = AiPassPlanner.plan(
                responseJson, catalog(), LocalDate.now(), counts());
        switch (r.kind) {
            case OK:
                appendContext("assistant", "已解析出 " + r.ops.size() + " 条记账操作，请核对确认卡");
                addConfirmCard(r.ops);
                break;
            case CLARIFY: {
                String[] e = appendContext("assistant", r.question);
                addAssistantBubble(r.question, e);
                break;
            }
            case PLAYLIST:
                // 把卡上的内容记进上下文：下一句「改成30遍」「再加第7篇」才接得上
                appendContext("assistant", "已给出播放列表确认卡（还没建）：" + playlistNames(r.playlists));
                addPlaylistCard(r.playlists);
                break;
            case LIST:
                appendContext("assistant", "已摆出清单，请点选");
                addListCard(r);
                break;
            case UNPARSABLE: {
                String msg = r.message != null && r.message.length() > 0 ? r.message
                        : "这句我没听出要记哪本书哪一篇，可以像这样说：《论语》陽貨加两遍";
                String[] e = appendContext("assistant", msg);
                addAssistantBubble(msg, e);
                break;
            }
            default: // INVALID：函数回的东西不合契约，整单丢弃
                addAssistantBubble(AiChatClient.friendly(AiChatClient.Failure.BAD_RESPONSE));
                break;
        }
        scrollToBottom();
    }

    // ---------------- 确认卡 ----------------

    private void addConfirmCard(List<AiPassPlanner.PlannedOp> ops) {
        final String utterance = pendingUtterance;
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.card_bg);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(8);
        clp.bottomMargin = dp(4);
        card.setLayoutParams(clp);

        TextView head = new TextView(ctx);
        head.setText("记账确认");
        head.setTextSize(15);
        head.setTextColor(ctx.getColor(R.color.ink));
        head.setTypeface(head.getTypeface(), android.graphics.Typeface.BOLD);
        card.addView(head);

        for (AiPassPlanner.PlannedOp op : ops) {
            TextView line = new TextView(ctx);
            line.setText(opLine(op));
            line.setTextSize(14);
            line.setTextColor(ctx.getColor(R.color.ink));
            line.setPadding(0, dp(5), 0, 0);
            // 点任意一行改这一条的遍数（改完经 AiPassPlanner.revalue 重算预览）
            line.setOnClickListener(v -> showRevalueDialog(op, line));
            card.addView(line);
        }

        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, dp(12), 0, 0);
        Button confirm = new Button(ctx);
        confirm.setText("确认记账");
        confirm.setTextSize(14);
        confirm.setTextColor(0xFFFFFFFF);
        confirm.setBackgroundResource(R.drawable.pill_ink);
        confirm.setMinWidth(0);
        confirm.setPadding(dp(18), dp(8), dp(18), dp(8));
        Button cancel = new Button(ctx);
        cancel.setText("取消");
        cancel.setTextSize(14);
        cancel.setTextColor(ctx.getColor(R.color.ink));
        cancel.setBackgroundResource(R.drawable.pill_outline);
        cancel.setMinWidth(0);
        cancel.setPadding(dp(18), dp(8), dp(18), dp(8));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.leftMargin = dp(10);
        btnRow.addView(confirm);
        btnRow.addView(cancel, blp);
        card.addView(btnRow);

        // 减到没得减时确认钮不可点；改数之后跟着重判
        final Runnable syncConfirm = () -> {
            boolean any = AiPassPlanner.changesAnything(ops);
            confirm.setEnabled(any);
            confirm.setAlpha(any ? 1f : 0.4f);
        };
        card.setTag(syncConfirm);
        syncConfirm.run();
        confirm.setOnClickListener(v -> {
            // 防重复点击：落账前先把两个钮置灰，同一张卡只落一次
            confirm.setEnabled(false);
            cancel.setEnabled(false);
            if (pendingConfirmCard == card) {
                pendingConfirmCard = null;
                pendingConfirmBtnRow = null;
            }
            applyOps(ops);
            recordLandingForSuggest(ops, utterance);
            card.removeView(btnRow);
            TextView receipt = new TextView(ctx);
            receipt.setText(receiptText(ops));
            receipt.setTextSize(13.5f);
            receipt.setTextColor(ctx.getColor(R.color.muted));
            receipt.setPadding(0, dp(10), 0, 0);
            card.addView(receipt);
            appendContext("assistant", "已记上账");
            if (host != null) host.onAiPassRecorded();
            scrollToBottom();
        });
        cancel.setOnClickListener(v -> {
            if (pendingConfirmCard == card) {
                pendingConfirmCard = null;
                pendingConfirmBtnRow = null;
            }
            card.removeView(btnRow);
            TextView receipt = new TextView(ctx);
            receipt.setText("已取消，没记");
            receipt.setTextSize(13.5f);
            receipt.setTextColor(ctx.getColor(R.color.muted));
            receipt.setPadding(0, dp(10), 0, 0);
            card.addView(receipt);
            scrollToBottom();
        });

        messages.addView(card);
        pendingConfirmCard = card;
        pendingConfirmBtnRow = btnRow;
        scrollToBottom();
    }

    // ---------------- 播放列表确认卡 ----------------

    private Playlist.Names playlistWords() {
        return new Playlist.Names() {
            @Override
            public String title(String bookId) {
                return bookTitle(bookId);
            }

            @Override
            public String unit(String bookId) {
                PlanBooks.BookInfo info = PlanBooks.infoOf(bookId);
                return info != null ? info.unitName : "篇";
            }
        };
    }

    private String playlistName(AiPassPlanner.PlannedList p) {
        return Playlist.autoName(playlistWords(), p.items, p.times);
    }

    private String playlistNames(List<AiPassPlanner.PlannedList> lists) {
        StringBuilder sb = new StringBuilder();
        for (AiPassPlanner.PlannedList p : lists) {
            if (sb.length() > 0) sb.append('；');
            sb.append(playlistName(p));
        }
        return sb.toString();
    }

    /** 与记账确认卡共用「未决卡」位：新一句话会把它作废；点「确认创建」才建（几个一起建）。 */
    private void addPlaylistCard(List<AiPassPlanner.PlannedList> planned) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.card_bg);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(8);
        clp.bottomMargin = dp(4);
        card.setLayoutParams(clp);

        TextView head = new TextView(ctx);
        head.setText(planned.size() == 1 ? "建播放列表" : "建 " + planned.size() + " 个播放列表");
        head.setTextSize(15);
        head.setTextColor(ctx.getColor(R.color.ink));
        head.setTypeface(head.getTypeface(), android.graphics.Typeface.BOLD);
        card.addView(head);

        // 每个列表一段：名字、篇数遍数、自己的顺序钮
        final Playlist.Order[] order = new Playlist.Order[planned.size()];
        final Playlist.Order[] choices = Playlist.Order.values();
        for (int n = 0; n < planned.size(); n++) {
            final int index = n;
            AiPassPlanner.PlannedList p = planned.get(n);
            order[n] = p.order;

            TextView line = new TextView(ctx);
            line.setText(playlistName(p)
                    + "\n共 " + p.items.size() + " 篇，每篇 " + p.times + " 遍");
            line.setTextSize(14);
            line.setTextColor(ctx.getColor(R.color.ink));
            line.setPadding(0, dp(n == 0 ? 5 : 14), 0, 0);
            card.addView(line);

            LinearLayout orderRow = new LinearLayout(ctx);
            orderRow.setOrientation(LinearLayout.HORIZONTAL);
            orderRow.setPadding(0, dp(8), 0, 0);
            final Button[] pills = new Button[choices.length];
            Runnable paint = () -> {
                for (int i = 0; i < choices.length; i++) {
                    boolean on = choices[i] == order[index];
                    pills[i].setBackgroundResource(on ? R.drawable.pill_ink : R.drawable.pill_outline);
                    pills[i].setTextColor(on ? 0xFFFFFFFF : ctx.getColor(R.color.ink));
                }
            };
            for (int i = 0; i < choices.length; i++) {
                final Playlist.Order choice = choices[i];
                Button b = cardButton(choice.label());
                b.setOnClickListener(v -> {
                    order[index] = choice;
                    paint.run();
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) lp.leftMargin = dp(8);
                pills[i] = b;
                orderRow.addView(b, lp);
            }
            paint.run();
            orderRow.setTag(CARD_CONTROL);
            card.addView(orderRow);
        }

        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, dp(12), 0, 0);
        Button confirm = cardButton("确认创建");
        confirm.setBackgroundResource(R.drawable.pill_ink);
        confirm.setTextColor(0xFFFFFFFF);
        Button cancel = cardButton("取消");
        cancel.setBackgroundResource(R.drawable.pill_outline);
        cancel.setTextColor(ctx.getColor(R.color.ink));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.leftMargin = dp(10);
        btnRow.addView(confirm);
        btnRow.addView(cancel, blp);

        LinearLayout actions = new LinearLayout(ctx);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.addView(btnRow);
        card.addView(actions);

        java.util.function.Consumer<String> close = status -> {
            if (pendingConfirmCard == card) {
                pendingConfirmCard = null;
                pendingConfirmBtnRow = null;
            }
            card.removeView(actions);
            removeControls(card);
            card.addView(statusLine(status));
            scrollToBottom();
        };
        confirm.setOnClickListener(v -> {
            confirm.setEnabled(false);
            List<PlaylistStore.Draft> drafts = new ArrayList<>();
            for (int i = 0; i < planned.size(); i++) {
                AiPassPlanner.PlannedList p = planned.get(i);
                drafts.add(new PlaylistStore.Draft(p.items, p.times, order[i]));
            }
            List<Playlist> made = PlaylistStore.addAll(ctx, playlistWords(), drafts);
            if (made == null) {
                close.accept("没建成：播放列表最多 " + Playlist.MAX_LISTS + " 个，先在首页删一些");
                return;
            }
            StringBuilder names = new StringBuilder();
            for (Playlist pl : made) names.append(names.length() > 0 ? "；" : "").append(pl.name);
            appendContext("assistant", "已建播放列表：" + names);
            close.accept("建好了" + (made.size() > 1 ? " " + made.size() + " 个" : "") + "，在首页书目上方");
            if (host != null) host.onAiPassRecorded(); // 宿主重画页面
        });
        cancel.setOnClickListener(v -> close.accept("已取消，没建"));

        messages.addView(card);
        pendingConfirmCard = card;
        pendingConfirmBtnRow = actions;
        scrollToBottom();
    }

    private Button cardButton(String text) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setTextSize(14);
        b.setMinWidth(0);
        b.setPadding(dp(18), dp(8), dp(18), dp(8));
        return b;
    }

    // ---------------- 未决卡作废 ----------------

    private void voidConfirmCard(String status) {
        if (pendingConfirmCard == null) return;
        LinearLayout card = pendingConfirmCard;
        LinearLayout btnRow = pendingConfirmBtnRow;
        pendingConfirmCard = null;
        pendingConfirmBtnRow = null;
        if (btnRow != null) card.removeView(btnRow);
        removeControls(card);
        card.addView(statusLine(status));
    }

    /** 卡身里夹着的控件（列表卡每段下面的顺序钮）：确认、取消、作废都要一起收走 */
    private static final String CARD_CONTROL = "cardControl";

    private static void removeControls(LinearLayout card) {
        for (int i = card.getChildCount() - 1; i >= 0; i--) {
            if (CARD_CONTROL.equals(card.getChildAt(i).getTag())) card.removeViewAt(i);
        }
    }

    private void voidListCard(String status) {
        if (pendingListCard == null) return;
        LinearLayout card = pendingListCard;
        List<View> removables = pendingListRemovables;
        pendingListCard = null;
        pendingListRemovables = null;
        if (removables != null) {
            for (View v : removables) card.removeView(v);
        }
        card.addView(statusLine(status));
    }

    private TextView statusLine(String text) {
        TextView st = new TextView(ctx);
        st.setText(text);
        st.setTextSize(13.5f);
        st.setTextColor(ctx.getColor(R.color.muted));
        st.setPadding(0, dp(10), 0, 0);
        return st;
    }

    // ---------------- 清单卡（show_list） ----------------

    /**
     * 清单卡：行内容全由本地目录与账本拼装（书名/篇数、篇名/今日遍数），
     * 模型只决定摆哪一本、摆书还是摆篇。点选＝把选择说成一句话重走解析
     * （pending 只存「有一张未决清单卡」这个状态本身，不存账本数值）。
     */
    private void addListCard(AiPassPlanner.Result r) {
        voidConfirmCard("已作废");
        voidListCard("已作废");
        boolean bookKind = "book".equals(r.listKind);
        AiPassPlanner.Book chapterBook = bookKind ? null : catalog().find(r.listBookId);
        if (!bookKind && chapterBook == null) {
            addAssistantBubble(AiChatClient.friendly(AiChatClient.Failure.BAD_RESPONSE));
            return;
        }
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.card_bg);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(8);
        clp.bottomMargin = dp(4);
        card.setLayoutParams(clp);

        TextView head = new TextView(ctx);
        head.setText(bookKind ? "是哪一本？" : "《" + chapterBook.title + "》是哪一篇？");
        head.setTextSize(15);
        head.setTextColor(ctx.getColor(R.color.ink));
        head.setTypeface(head.getTypeface(), android.graphics.Typeface.BOLD);
        card.addView(head);

        LinearLayout rows = new LinearLayout(ctx);
        rows.setOrientation(LinearLayout.VERTICAL);
        if (bookKind) {
            for (AiPassPlanner.Book b : catalog().books) {
                PlanBooks.BookInfo info = PlanBooks.infoOf(b.bookId);
                String unit = info != null ? info.unitName : "篇";
                TextView row = listRow("《" + b.title + "》 · "
                        + (b.trackId != null ? "单条音频" : b.chapterCount() + " " + unit));
                String label = "《" + b.title + "》";
                row.setOnClickListener(v -> onListPicked(b.bookId, -1, label));
                rows.addView(row);
            }
        } else {
            LocalDate today = LocalDate.now();
            for (int i = 0; i < chapterBook.chapterCount(); i++) {
                final int idx = i;
                String label = chapterLabel(chapterBook.bookId, idx);
                int todayCount = counts().chapterOn(chapterBook.bookId, idx, today);
                TextView row = listRow(label + " · 今日 " + todayCount + " 遍");
                String pickLabel = "《" + chapterBook.title + "》" + label;
                row.setOnClickListener(v -> onListPicked(chapterBook.bookId, idx, pickLabel));
                rows.addView(row);
            }
        }
        card.addView(rows);

        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, dp(12), 0, 0);
        Button cancel = new Button(ctx);
        cancel.setText("取消");
        cancel.setTextSize(14);
        cancel.setTextColor(ctx.getColor(R.color.ink));
        cancel.setBackgroundResource(R.drawable.pill_outline);
        cancel.setMinWidth(0);
        cancel.setPadding(dp(18), dp(8), dp(18), dp(8));
        cancel.setOnClickListener(v -> voidListCard("已取消"));
        btnRow.addView(cancel);
        card.addView(btnRow);

        List<View> removables = new ArrayList<>();
        removables.add(rows);
        removables.add(btnRow);
        messages.addView(card);
        pendingListCard = card;
        pendingListRemovables = removables;
        scrollToBottom();
    }

    private TextView listRow(String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(14.5f);
        tv.setTextColor(ctx.getColor(R.color.ink));
        tv.setBackgroundResource(R.drawable.pill_outline);
        tv.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        tv.setLayoutParams(lp);
        return tv;
    }

    /** 点选清单一行：先在卡上留「已选」状态，再把选择说成一句话重走解析。 */
    private void onListPicked(String bookId, int chapterIndex, String label) {
        if (sending) return;
        voidListCard("已选：" + label);
        sendText("我选的是" + label);
    }

    /** 篇名标签（与确认卡 chapterName 同口径的独立入参版）。 */
    private String chapterLabel(String bookId, int idx) {
        AiPassPlanner.Book b = catalog().find(bookId);
        PlanBooks.BookInfo info = PlanBooks.infoOf(bookId);
        String unit = info != null ? info.unitName : "篇";
        if (b == null || idx < 0 || idx >= b.chapterCount()) return "第" + (idx + 1) + unit;
        String t = b.chapterTitles.get(idx);
        if (info == null || t.startsWith("第")) return t;
        return t + unit;
    }

    // ---------------- 确认卡改数 ----------------

    private void showRevalueDialog(AiPassPlanner.PlannedOp op, TextView line) {
        EditText et = new EditText(ctx);
        et.setInputType(InputType.TYPE_CLASS_NUMBER
                | (op.set ? 0 : InputType.TYPE_NUMBER_FLAG_SIGNED));
        et.setText(String.valueOf(op.value));
        et.setSelection(et.getText().length());
        et.setPadding(dp(20), dp(12), dp(20), dp(4));
        new AlertDialog.Builder(activity)
                .setTitle(op.set ? "改成几遍" : "遍数增减（负数是减）")
                .setView(et)
                .setPositiveButton("改", (d, w) -> {
                    final int v;
                    try {
                        v = Integer.parseInt(et.getText().toString().trim());
                    } catch (Exception e) {
                        Toast.makeText(ctx, "数字没填对，这条没改", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (AiPassPlanner.revalue(op, v, counts())) {
                        line.setText(opLine(op));
                        Object sync = ((View) line.getParent()).getTag();
                        if (sync instanceof Runnable) ((Runnable) sync).run();
                    } else {
                        Toast.makeText(ctx, op.set
                                        ? "改成 N 遍要在 0 到 999 之间，这条没改"
                                        : "增减要在 −999 到 999 之间、不能是 0，这条没改",
                                Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 确认卡一行：书/篇 · 日期 · 动作（现值 → 落账后），全由本地结构化字段拼。 */
    private String opLine(AiPassPlanner.PlannedOp op) {
        StringBuilder sb = new StringBuilder();
        sb.append("《").append(bookTitle(op.bookId)).append("》");
        if (op.bookScope) {
            sb.append("全书 ").append(op.chapterCount).append(" 篇");
        } else if (!isTrack(op)) {
            sb.append(chapterName(op));
        }
        sb.append(" · ").append(dateLabel(op.date));
        sb.append(" · ");
        if (op.set) sb.append("改为 ").append(op.value).append(" 遍");
        else if (op.value > 0) sb.append("+").append(op.value).append(" 遍");
        else sb.append("−").append(-op.value).append(" 遍");
        sb.append("（");
        if (op.bookScope) {
            sb.append(BookCountFormat.wholeBook(op.before, op.chapterCount))
                    .append(" → ")
                    .append(BookCountFormat.wholeBook(op.after, op.chapterCount))
                    .append(" 遍");
        } else {
            sb.append(op.before).append(" → ").append(op.after).append(" 遍");
        }
        sb.append("）");
        String note = AiPassPlanner.shortfallNote(op);
        if (!note.isEmpty()) sb.append("\n").append(note);
        return sb.toString();
    }

    private void applyOps(List<AiPassPlanner.PlannedOp> ops) {
        PassCounter pc = PassCounter.get(ctx);
        for (AiPassPlanner.PlannedOp op : ops) {
            if (isTrack(op)) {
                Track t = trackOf(op);
                if (t == null) continue; // 出卡之后这条音频被移掉了
                int cur = Store.get(ctx).trackCountOn(t.id, op.date);
                pc.manualSetTrack(t, op.date, cur + op.delta);
                if (PlayerService.instance != null) PlayerService.instance.refreshStats();
            } else if (op.bookScope) {
                pc.manualStepWholeBookOn(op.bookId, op.chapterCount, op.date, op.delta);
            } else {
                pc.manualAdjustChapter(op.bookId, op.chapterIndex, op.date, op.delta);
            }
        }
    }

    // ---------------- 建议消息（v1.43.0） ----------------

    /**
     * 落账成功后把这一批写进建议的本机样本（ops 日志＋原话＋模板库）：
     * 只记经确认卡落账的批，取消/作废的不记。mode/value 按响应原义存
     * （set 存目标值、delta 存增减量），与账本的 delta 口径分开——建议
     * 引擎看的是「用户说了什么」，不是账本怎么落。
     */
    private void recordLandingForSuggest(List<AiPassPlanner.PlannedOp> ops, String utterance) {
        List<AiSuggestionEngine.OpEntry> entries = new ArrayList<>();
        for (AiPassPlanner.PlannedOp op : ops) {
            if (isTrack(op)) continue; // 单条音频不分篇，不进建议样本
            entries.add(new AiSuggestionEngine.OpEntry(op.date, op.bookId, op.bookScope,
                    op.bookScope ? -1 : op.chapterIndex, op.set ? "set" : "delta", op.value, 0));
        }
        if (entries.isEmpty()) return;
        AiSuggestStore.recordLanding(ctx, entries, utterance != null ? utterance : "", catalog());
    }

    /**
     * 惰性刷新建议 chip（show 时调用）：当天缓存有效且未脏就直接渲染；
     * 否则先结算 miss、跑本地引擎出本地建议并立即渲染，路由判 ONLINE
     * 再异步问云端——回来非空才换掉本地条目，失败/空结果静默回落，
     * 建议通道的故障绝不打扰用户（与记账通道的明示失败口径不同）。
     */
    /**
     * 本地建议的结算＋计算＋存缓存（不渲染、不联网）：refreshSuggestions
     * 与角标刷新（refreshBadge）共用同一条本地路径——角标只消费缓存，
     * 不另起计算口径。缓存有效时原样返回。
     */
    private AiSuggestStore.Cache computeLocalCache(LocalDate today) {
        AiSuggestStore.Cache cache = AiSuggestStore.loadCache(ctx);
        if (cache != null && today.equals(cache.date) && !cache.dirty) return cache;
        List<AiSuggestionEngine.OpEntry> log = AiSuggestStore.loadLog(ctx);
        Map<String, AiSuggestionEngine.PatternState> states = AiSuggestStore.loadStates(ctx);
        List<AiSuggestionEngine.ShownRecord> shown = AiSuggestStore.loadShown(ctx);
        AiSuggestionEngine.settleMisses(log, states, shown, today);
        List<AiSuggestionEngine.Suggestion> local = AiSuggestionEngine.compute(
                log, AiSuggestStore.loadLibrary(ctx), states, catalog(), unitMap(), today);
        AiSuggestStore.saveStates(ctx, states);
        AiSuggestStore.saveShown(ctx, shown);

        AiSuggestStore.Cache fresh = new AiSuggestStore.Cache();
        fresh.date = today;
        fresh.dirty = false;
        for (AiSuggestionEngine.Suggestion s : local) {
            AiSuggestStore.CacheItem it = new AiSuggestStore.CacheItem();
            it.text = s.text;
            it.patternSig = s.patternSig;
            it.predictedSig = s.predicted != null ? s.predicted.sig() : null;
            it.source = "local";
            fresh.items.add(it);
        }
        // 本地条目记展示（供日后 miss 结算；同日同模式只记一次）
        boolean shownChanged = false;
        for (AiSuggestStore.CacheItem it : fresh.items) {
            if (it.patternSig == null) continue;
            boolean dup = false;
            for (AiSuggestionEngine.ShownRecord r : shown) {
                if (!r.settled && today.equals(r.date) && it.patternSig.equals(r.patternSig)) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                shown.add(new AiSuggestionEngine.ShownRecord(today, it.patternSig, it.predictedSig));
                shownChanged = true;
            }
        }
        if (shownChanged) AiSuggestStore.saveShown(ctx, shown);
        AiSuggestStore.saveCache(ctx, fresh);
        return fresh;
    }

    private void refreshSuggestions() {
        if (chipScroll == null || chipRow == null) return;
        final LocalDate today = LocalDate.now();
        AiSuggestStore.Cache cache = AiSuggestStore.loadCache(ctx);
        if (cache != null && today.equals(cache.date) && !cache.dirty) {
            renderChips(cache.items);
            return;
        }
        AiSuggestStore.Cache fresh = computeLocalCache(today);
        renderChips(fresh.items);
        List<AiSuggestionEngine.OpEntry> log = AiSuggestStore.loadLog(ctx);

        if (log.isEmpty()) return; // 冷启动无样本：不问云端，建议区保持不显示
        if (AiSuggestionRouter.decide(AiChatClient.isOnline(ctx), AiChatConfig.configured())
                != AiSuggestionRouter.Route.ONLINE) return;
        String body = AiSuggestPlanner.buildRequestJson(log, catalog(), today,
                AiSuggestStore.useChat(ctx), AiSuggestStore.recentOriginalTexts(ctx, 12));
        if (body == null) return;
        AiChatClient.suggest(ctx, body, new AiChatClient.Callback() {
            @Override public void onResponse(String responseJson) {
                List<String> texts = AiSuggestPlanner.parseResponse(responseJson);
                if (texts.isEmpty() || !isShown()) return;
                AiSuggestStore.Cache c2 = new AiSuggestStore.Cache();
                c2.date = today;
                c2.dirty = false;
                for (String t : texts) {
                    AiSuggestStore.CacheItem it = new AiSuggestStore.CacheItem();
                    it.text = t;
                    it.source = "online";
                    c2.items.add(it);
                }
                AiSuggestStore.saveCache(ctx, c2);
                renderChips(c2.items);
            }

            @Override public void onFailure(AiChatClient.Failure f, String friendly) {
                // 静默回落：本地建议已渲染，不提示
            }
        });
    }

    private void renderChips(List<AiSuggestStore.CacheItem> items) {
        if (chipScroll == null || chipRow == null) return;
        chipRow.removeAllViews();
        if (items == null || items.isEmpty()) {
            chipScroll.setVisibility(View.GONE);
            return;
        }
        for (AiSuggestStore.CacheItem it : items) {
            TextView chip = new TextView(ctx);
            chip.setText(it.text);
            chip.setTextSize(13.5f);
            chip.setTextColor(ctx.getColor(R.color.ink));
            chip.setBackgroundResource(R.drawable.pill_outline);
            chip.setPadding(dp(12), dp(7), dp(12), dp(7));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(8);
            chip.setLayoutParams(lp);
            // 点建议＝以用户消息发出，走解析＋确认卡，绝不直落账
            chip.setOnClickListener(v -> sendText(it.text));
            chipRow.addView(chip);
        }
        chipScroll.setVisibility(View.VISIBLE);
    }

    private void hideChips() {
        if (chipScroll != null) chipScroll.setVisibility(View.GONE);
        if (chipRow != null) chipRow.removeAllViews();
    }

    private Map<String, String> unitMap() {
        Map<String, String> u = new HashMap<>();
        for (PlanBooks.BookInfo info : PlanBooks.KNOWN) u.put(info.bookId, info.unitName);
        return u;
    }

    /** 回执：落账后再读一次账本的真实值，不拿预览冒充结果（§2）。 */
    private String receiptText(List<AiPassPlanner.PlannedOp> ops) {
        StringBuilder sb = new StringBuilder("已记上：");
        ChapterStatsStore cs = ChapterStatsStore.get(ctx);
        for (int i = 0; i < ops.size(); i++) {
            AiPassPlanner.PlannedOp op = ops.get(i);
            if (i > 0) sb.append("；");
            sb.append("《").append(bookTitle(op.bookId)).append("》");
            if (isTrack(op)) {
                if (trackOf(op) == null) {
                    sb.append("已经从列表里移掉了，这条没记");
                } else {
                    sb.append(dateLabel(op.date)).append(" ")
                            .append(Store.get(ctx).trackCountOn(trackOf(op).id, op.date))
                            .append(" 遍");
                }
            } else if (op.bookScope) {
                int sum = 0;
                for (int c = 0; c < op.chapterCount; c++) {
                    sum += cs.chapterToday(op.bookId, c, op.date);
                }
                sb.append("全书").append(dateLabel(op.date)).append(" ")
                        .append(BookCountFormat.wholeBook(sum, op.chapterCount)).append(" 遍");
            } else {
                sb.append(chapterName(op)).append(dateLabel(op.date)).append(" ")
                        .append(cs.chapterToday(op.bookId, op.chapterIndex, op.date)).append(" 遍");
            }
        }
        sb.append("\n记错了可用首页步进器改");
        return sb.toString();
    }

    // ---------------- 消息气泡 ----------------

    private void addUserBubble(String text) {
        LinearLayout row = row(Gravity.END);
        TextView tv = bubble(text, true);
        row.addView(tv);
        messages.addView(row);
        scrollToBottom();
    }

    private void addAssistantBubble(String text) {
        addAssistantBubble(text, null);
    }

    /**
     * AI 回复气泡＋其下操作行（v1.44.0）：播放/复制/点赞/点踩。
     * entry 是这条回复在上下文里的条目（点赞点踩写回它的 fb 字段持久化）；
     * 失败提示等不在上下文里的临时气泡传 null，反馈只记内存——它们本就
     * 不进回放，重启即不在。用户自己的气泡不带操作行（addUserBubble）。
     */
    private void addAssistantBubble(String text, String[] entry) {
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(8);
        col.setLayoutParams(clp);
        col.addView(bubble(text, false));
        col.addView(actionRow(text, entry));
        messages.addView(col);
        scrollToBottom();
    }

    // ---------------- 回复操作行（v1.44.0） ----------------

    private LinearLayout actionRow(final String text, final String[] entry) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(2);
        lp.leftMargin = dp(2);
        row.setLayoutParams(lp);

        final String[] fb = {entry != null && entry.length > 2 && entry[2] != null ? entry[2] : ""};
        final ImageButton speakBtn = actionBtn(R.drawable.ic_reply_speak, "朗读这条回复");
        ImageButton copyBtn = actionBtn(R.drawable.ic_reply_copy, "复制这条回复");
        final ImageButton upBtn = actionBtn(R.drawable.ic_reply_thumb_up, "点赞");
        final ImageButton downBtn = actionBtn(R.drawable.ic_reply_thumb_down, "点踩");
        refreshFbBtns(upBtn, downBtn, fb[0]);

        final String speakKey = "reply-" + System.identityHashCode(speakBtn);
        speakBtn.setOnClickListener(v -> onSpeakClicked(speakBtn, speakKey, text));
        copyBtn.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("AI 回复", text));
            Toast.makeText(ctx, "已复制", Toast.LENGTH_SHORT).show();
        });
        upBtn.setOnClickListener(v -> {
            fb[0] = "up".equals(fb[0]) ? "" : "up";
            saveFb(entry, fb[0]);
            refreshFbBtns(upBtn, downBtn, fb[0]);
        });
        downBtn.setOnClickListener(v -> {
            fb[0] = "down".equals(fb[0]) ? "" : "down";
            saveFb(entry, fb[0]);
            refreshFbBtns(upBtn, downBtn, fb[0]);
        });

        row.addView(speakBtn);
        row.addView(copyBtn);
        row.addView(upBtn);
        row.addView(downBtn);
        return row;
    }

    private ImageButton actionBtn(int iconRes, String desc) {
        ImageButton b = new ImageButton(ctx);
        b.setImageResource(iconRes);
        b.setContentDescription(desc);
        b.setBackgroundColor(0);
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        b.setPadding(dp(6), dp(6), dp(6), dp(6));
        b.setColorFilter(ctx.getColor(R.color.muted), PorterDuff.Mode.SRC_IN);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(30), dp(30)));
        return b;
    }

    /** 点赞/点踩的选中态：选中者墨色、未选 muted 灰（低调灰调，ChatGPT 式排法）。 */
    private void refreshFbBtns(ImageButton upBtn, ImageButton downBtn, String fb) {
        upBtn.setColorFilter(ctx.getColor("up".equals(fb) ? R.color.ink : R.color.muted),
                PorterDuff.Mode.SRC_IN);
        downBtn.setColorFilter(ctx.getColor("down".equals(fb) ? R.color.ink : R.color.muted),
                PorterDuff.Mode.SRC_IN);
    }

    private void saveFb(String[] entry, String fb) {
        if (entry == null) return;
        entry[2] = fb;
        persistContext();
    }

    private void onSpeakClicked(ImageButton btn, String key, String text) {
        if (key.equals(speakingKey)) {
            speaker.stop(); // 再点一次＝停；状态回调负责复位图标
            kokoroSpeaker.stop();
            return;
        }
        clearSpeakingUi(speakingKey);
        speakingBtn = btn;
        speakingKey = key;
        setSpeakBtnPlaying(btn, true);
        // 声源路由（v1.45.0）：本地模型在走本地，离线可读；不在回退系统
        // TTS 并明示（本场首次），不静默失败、更不假装在用本地模型
        if (TtsModelStore.isReady(ctx)) {
            kokoroSpeaker.speak(key, text);
        } else {
            if (!modelHintShown) {
                modelHintShown = true;
                Toast.makeText(ctx, "本地语音未下载，先用系统朗读顶替；"
                        + "到设置「AI 记遍数 → 本地语音」下载后可离线朗读",
                        Toast.LENGTH_LONG).show();
            }
            speaker.speak(key, text);
        }
    }

    private void setSpeakBtnPlaying(ImageButton btn, boolean playing) {
        btn.setImageResource(playing ? R.drawable.ic_reply_stop : R.drawable.ic_reply_speak);
        btn.setColorFilter(ctx.getColor(playing ? R.color.ink : R.color.muted),
                PorterDuff.Mode.SRC_IN);
    }

    /** 复位正在播放那条的图标；key 对不上（已换条）不动。 */
    private void clearSpeakingUi(String key) {
        if (speakingBtn == null) return;
        if (key != null && speakingKey != null && !key.equals(speakingKey)) return;
        setSpeakBtnPlaying(speakingBtn, false);
        speakingBtn = null;
        speakingKey = null;
    }

    private TextView addSystemNote(String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(ctx.getColor(R.color.muted));
        tv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(2);
        tv.setLayoutParams(lp);
        messages.addView(tv);
        scrollToBottom();
        return tv;
    }

    private LinearLayout row(int gravity) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(gravity);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        row.setLayoutParams(lp);
        return row;
    }

    private TextView bubble(String text, boolean user) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(14.5f);
        tv.setPadding(dp(12), dp(8), dp(12), dp(8));
        tv.setMaxWidth(dp(280));
        if (user) {
            tv.setBackgroundResource(R.drawable.chat_bubble_user);
            tv.setTextColor(0xFFFFFFFF);
        } else {
            tv.setBackgroundResource(R.drawable.card_bg);
            tv.setTextColor(ctx.getColor(R.color.ink));
        }
        return tv;
    }

    private void removeView(View v) {
        if (v != null && v.getParent() instanceof ViewGroup) {
            ((ViewGroup) v.getParent()).removeView(v);
        }
    }

    private void scrollToBottom() {
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    // ---------------- 目录与现值 ----------------

    private AiPassPlanner.Catalog catalog() {
        if (catalog == null) catalog = AiCatalog.build(ctx);
        return catalog;
    }

    private AiPassPlanner.CurrentCounts counts() {
        return (bookId, idx, date) -> bookId.startsWith(AiPassPlanner.TRACK_PREFIX)
                ? Store.get(ctx).trackCountOn(
                        bookId.substring(AiPassPlanner.TRACK_PREFIX.length()), date)
                : ChapterStatsStore.get(ctx).chapterToday(bookId, idx, date);
    }

    private static boolean isTrack(AiPassPlanner.PlannedOp op) {
        return op.bookId.startsWith(AiPassPlanner.TRACK_PREFIX);
    }

    private Track trackOf(AiPassPlanner.PlannedOp op) {
        return Store.get(ctx).findTrack(
                op.bookId.substring(AiPassPlanner.TRACK_PREFIX.length()));
    }

    private String bookTitle(String bookId) {
        AiPassPlanner.Book b = catalog().find(bookId);
        return b != null ? b.title : bookId;
    }

    private String chapterName(AiPassPlanner.PlannedOp op) {
        AiPassPlanner.Book b = catalog().find(op.bookId);
        if (b == null || op.chapterIndex < 0 || op.chapterIndex >= b.chapterCount()) {
            return "第" + (op.chapterIndex + 1) + "篇";
        }
        String t = b.chapterTitles.get(op.chapterIndex);
        PlanBooks.BookInfo info = PlanBooks.infoOf(op.bookId);
        if (info == null || t.startsWith("第")) return t; // 导入文档的章名原样用
        return t + info.unitName;
    }

    private String dateLabel(LocalDate date) {
        LocalDate today = LocalDate.now();
        if (date.equals(today)) return "今日";
        String md = "（" + date.getMonthValue() + "月" + date.getDayOfMonth() + "日）";
        if (date.equals(today.minusDays(1))) return "昨日" + md;
        if (date.equals(today.minusDays(2))) return "前日" + md;
        return date.toString();
    }

    // ---------------- 上下文（只存本机最近 10 轮） ----------------

    private final List<String[]> context = new ArrayList<>();

    private void restoreHistory() {
        String raw = prefs.getString(KEY_CONTEXT, "");
        if (raw == null || raw.isEmpty()) return;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String role = o.optString("role", "");
                String text = o.optString("text", "");
                // 条目三元组：{role, text, fb}；fb 是 v1.44.0 的点赞/点踩（旧存档无此字段）
                String[] entry = new String[]{role, text, o.optString("fb", "")};
                context.add(entry);
                // 历史回放：只回放对话气泡，确认卡不重建（账以账本为准）
                if ("user".equals(role)) addUserBubble(text);
                else if (!text.startsWith("已解析出")) addAssistantBubble(text, entry);
            }
        } catch (Exception ignored) {
        }
    }

    /** 追加一条上下文并落盘；返回新建的条目（气泡的点赞/点踩往它上面写 fb）。 */
    private String[] appendContext(String role, String text) {
        String[] entry = new String[]{role, text, ""};
        context.add(entry);
        while (context.size() > MAX_CONTEXT_MSGS) context.remove(0);
        persistContext();
        return entry;
    }

    /** 上下文落盘：fb 非空才写字段（旧格式兼容）；发往云端的组装只读 role/text 两元。 */
    private void persistContext() {
        try {
            JSONArray arr = new JSONArray();
            for (String[] t : context) {
                JSONObject o = new JSONObject();
                o.put("role", t[0]);
                o.put("text", t[1]);
                if (t.length > 2 && t[2] != null && !t[2].isEmpty()) o.put("fb", t[2]);
                arr.put(o);
            }
            prefs.edit().putString(KEY_CONTEXT, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private List<String[]> contextTurns() {
        return new ArrayList<>(context);
    }

    private int dp(int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
