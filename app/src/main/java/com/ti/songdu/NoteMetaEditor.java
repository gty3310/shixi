package com.ti.songdu;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * 写笔记时的「标签」与「谁能看到」（笔记编辑区底部工具条上的两颗钮，各开一张底部面板）。
 * 标签：词表来自 NotesStore.tagVocabulary（预设＋自建＋已用），可多选；「＋ 新标签」
 * 弹框输入，建好即选上、以后也能用（NotesStore.addCustomTag）。
 * 可见范围：仅自己可见 / 朋友可见 / 公开三档；后两档等云端账号与好友关系上线，现在置灰、
 * 点了只提示「即将开放」。保存按钮的字跟着档位变（保存 / 发布给朋友 / 公开发布）。
 * 这里只管界面上的选择；真正落盘仍走 NotesStore.setNote 这一个口子（由阅读页调用）。
 */
final class NoteMetaEditor {

    static final String[] VIS_LABELS = {"仅自己可见", "朋友可见", "公开"};
    static final String[] VIS_SAVE = {"保存", "发布给朋友", "公开发布"};
    static final String[] VIS_HINT = {"只存在你自己这里", "你的朋友读到这几句时能看到",
            "所有读到这几句的人都能看到，随时可改回"};
    private static final String[] VIS_WAIT = {"", "要等账号和好友功能", "要等账号功能"};
    private static final int[] VIS_ICONS = {R.drawable.ic_lock, R.drawable.ic_friends, R.drawable.ic_globe};
    /** 已开放的档位（朋友可见、公开要等云端） */
    static final boolean[] VIS_OPEN = {true, false, false};

    private static final int INK = 0xFF26221C, ACCENT = 0xFF9E3B2B, SUB = 0xFF6B6358,
            LINE = 0xFFE5DED0, LINE_STRONG = 0xFFCFC6B4;

    private final Context ctx;
    private final TextView tagBtn, visBtn, saveBtn;
    /** 面板收起后回到输入框（键盘重新出来） */
    private final Runnable onSheetClosed;
    private final List<String> picked = new ArrayList<>();
    private int vis = NotesStore.VIS_PRIVATE;
    private Dialog sheet;

    NoteMetaEditor(Context ctx, TextView tagBtn, TextView visBtn, TextView saveBtn,
                   Runnable onSheetClosed) {
        this.ctx = ctx;
        this.tagBtn = tagBtn;
        this.visBtn = visBtn;
        this.saveBtn = saveBtn;
        this.onSheetClosed = onSheetClosed;
        tagBtn.setOnClickListener(v -> openTagSheet());
        visBtn.setOnClickListener(v -> openVisSheet());
    }

    private int dp(int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private GradientDrawable pill(int fill, int stroke, boolean dashed) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(24));
        g.setColor(fill);
        if (dashed) g.setStroke(dp(1), stroke, dp(3), dp(2));
        else g.setStroke(dp(1), stroke);
        return g;
    }

    /** 打开编辑区时调用：带出这条笔记现有的标签与范围（新笔记传空表与 VIS_PRIVATE） */
    void load(List<String> tags, int visibility) {
        picked.clear();
        if (tags != null) picked.addAll(NotesStore.normalizeTags(tags));
        // 已存的档位原样带出（哪怕那档眼下还没开放），不在打开编辑时悄悄改掉它
        vis = visibility >= 0 && visibility < VIS_LABELS.length ? visibility : NotesStore.VIS_PRIVATE;
        render();
    }

    List<String> tags() {
        return new ArrayList<>(picked);
    }

    int visibility() {
        return vis;
    }

    /** 收起打开着的面板（退出编辑、页面销毁时） */
    void dismiss() {
        if (sheet != null) {
            sheet.setOnDismissListener(null);
            sheet.dismiss();
            sheet = null;
        }
    }

    private void render() {
        String label = picked.isEmpty() ? "标签"
                : picked.size() == 1 ? picked.get(0)
                : picked.get(0) + " 等 " + picked.size() + " 个";
        tagBtn.setText(label);
        tagBtn.setContentDescription("标签：" + (picked.isEmpty() ? "未选" : String.join("、", picked)));
        visBtn.setText(VIS_LABELS[vis]);
        visBtn.setCompoundDrawablesWithIntrinsicBounds(VIS_ICONS[vis], 0, 0, 0);
        visBtn.setContentDescription("谁能看到：" + VIS_LABELS[vis]);
        saveBtn.setText(VIS_SAVE[vis]);
    }

    // ---------- 底部面板 ----------

    /** 一张从底部弹出的面板：标题＋「好了」＋内容（内容太高时可滚动） */
    private void showSheet(String title, View body) {
        dismiss();
        final Dialog d = new Dialog(ctx);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFFFFFF);
        bg.setCornerRadii(new float[]{dp(20), dp(20), dp(20), dp(20), 0, 0, 0, 0});
        root.setBackground(bg);
        root.setPadding(dp(20), dp(8), dp(20), dp(20));

        LinearLayout head = new LinearLayout(ctx);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView h = new TextView(ctx);
        h.setText(title);
        h.setTextSize(17);
        h.setTypeface(null, android.graphics.Typeface.BOLD);
        h.setTextColor(INK);
        head.addView(h, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView done = new TextView(ctx);
        done.setText("好了");
        done.setTextSize(15);
        done.setTypeface(null, android.graphics.Typeface.BOLD);
        done.setTextColor(ACCENT);
        done.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        done.setMinWidth(dp(56));
        done.setMinHeight(dp(48));
        done.setOnClickListener(v -> d.dismiss());
        head.addView(done);
        root.addView(head);

        ScrollView scroll = new ScrollView(ctx);
        scroll.addView(body);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        root.addView(scroll, lp);

        d.setContentView(root);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.38f);
        }
        d.setOnDismissListener(x -> {
            sheet = null;
            onSheetClosed.run();
        });
        sheet = d;
        d.show();
    }

    private void openTagSheet() {
        FlowLayout flow = new FlowLayout(ctx, dp(8), dp(12));
        fillTags(flow);
        showSheet("标签（可多选）", flow);
    }

    private void fillTags(FlowLayout flow) {
        flow.removeAllViews();
        List<String> vocab = NotesStore.get(ctx).tagVocabulary();
        for (String t : picked) if (!vocab.contains(t)) vocab.add(t);
        for (String t : vocab) {
            final String tag = t;
            boolean on = picked.contains(t);
            TextView chip = chip(on ? "✓ " + t : t);
            chip.setTextColor(on ? 0xFFFFFFFF : INK);
            chip.setBackground(on ? pill(ACCENT, ACCENT, false) : pill(0xFFFFFFFF, LINE_STRONG, false));
            chip.setContentDescription((on ? "已选标签 " : "标签 ") + t);
            chip.setOnClickListener(v -> {
                if (picked.contains(tag)) picked.remove(tag);
                else picked.add(tag);
                render();
                fillTags(flow);
            });
            flow.addView(chip);
        }
        TextView add = chip("＋ 新标签");
        add.setTextColor(SUB);
        add.setBackground(pill(0xFFFFFFFF, LINE_STRONG, true));
        add.setOnClickListener(v -> askNewTag(flow));
        flow.addView(add);
    }

    private TextView chip(String text) {
        TextView c = new TextView(ctx);
        c.setText(text);
        c.setTextSize(15);
        c.setGravity(Gravity.CENTER);
        c.setMinWidth(dp(72));
        c.setMinHeight(dp(48));
        c.setPadding(dp(18), 0, dp(18), 0);
        return c;
    }

    private void askNewTag(FlowLayout flow) {
        final EditText in = new EditText(ctx);
        in.setHint("比如：问老师");
        in.setSingleLine(true);
        in.setFilters(new InputFilter[]{new InputFilter.LengthFilter(NotesStore.TAG_MAX_LEN + 2)});
        LinearLayout wrap = new LinearLayout(ctx);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(in, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(ctx)
                .setTitle("新标签")
                .setMessage("最多 " + NotesStore.TAG_MAX_LEN + " 个字；建好以后写别的笔记也能选")
                .setView(wrap)
                .setPositiveButton("添加", (d, w) -> {
                    String t = NotesStore.get(ctx).addCustomTag(in.getText().toString());
                    if (t.isEmpty()) {
                        Toast.makeText(ctx, "标签是空的", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (!picked.contains(t)) picked.add(t);
                    render();
                    fillTags(flow);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void openVisSheet() {
        LinearLayout list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < VIS_LABELS.length; i++) list.addView(visRow(i));
        showSheet("谁能看到", list);
    }

    private View visRow(final int k) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.VERTICAL);
        View line = new View(ctx);
        line.setBackgroundColor(LINE);
        row.addView(line, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));

        LinearLayout in = new LinearLayout(ctx);
        in.setGravity(Gravity.CENTER_VERTICAL);
        in.setMinimumHeight(dp(64));
        ImageView icon = new ImageView(ctx);
        icon.setImageResource(VIS_ICONS[k]);
        if (!VIS_OPEN[k]) icon.setAlpha(0.6f);
        in.addView(icon);

        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(ctx);
        name.setText(VIS_LABELS[k]);
        name.setTextSize(17);
        name.setTextColor(VIS_OPEN[k] ? INK : SUB);
        texts.addView(name);
        TextView note = new TextView(ctx);
        note.setText(VIS_OPEN[k] ? VIS_HINT[k] : VIS_WAIT[k]);
        note.setTextSize(13);
        note.setTextColor(SUB);
        texts.addView(note);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(14);
        in.addView(texts, tlp);

        if (k == vis) {
            ImageView ok = new ImageView(ctx);
            ok.setImageResource(R.drawable.ic_check);
            in.addView(ok);
        } else if (!VIS_OPEN[k]) {
            TextView soon = new TextView(ctx);
            soon.setText("即将开放");
            soon.setTextSize(13);
            soon.setTextColor(SUB);
            in.addView(soon);
        }
        row.addView(in);
        row.setContentDescription(VIS_LABELS[k] + (VIS_OPEN[k] ? "" : "，即将开放")
                + (k == vis ? "，已选" : ""));
        row.setOnClickListener(v -> {
            if (!VIS_OPEN[k]) {
                Toast.makeText(ctx, "「" + VIS_LABELS[k] + "」要等账号和好友功能上线，先存成自己看",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            vis = k;
            render();
            if (sheet != null) sheet.dismiss();
        });
        return row;
    }
}
