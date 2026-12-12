package com.ti.songdu;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * 写笔记时的「标签」与「谁能看到」两行（阅读页笔记编辑区里，查询一期）。
 * 标签：词表来自 NotesStore.tagVocabulary（预设＋自建＋已用），可多选；「＋ 新标签」
 * 弹框输入，建好即选上、以后也能用（NotesStore.addCustomTag）。
 * 可见范围：自己看 / 朋友可见 / 公开三档；后两档等云端账号与好友关系上线，现在置灰、
 * 点了只提示「即将开放」。保存按钮的字跟着档位变（保存 / 发布给朋友 / 公开发布）。
 * 这里只管界面上的选择；真正落盘仍走 NotesStore.setNote 这一个口子（由阅读页调用）。
 */
final class NoteMetaEditor {

    static final String[] VIS_LABELS = {"🔒 自己看", "👥 朋友可见", "🌐 公开"};
    static final String[] VIS_SAVE = {"保存", "发布给朋友", "公开发布"};
    static final String[] VIS_HINT = {"只存在你自己这里", "你的朋友读到这几句时能看到",
            "所有读到这几句的人都能看到，随时可改回"};
    /** 已开放的档位（朋友可见、公开要等云端） */
    static final boolean[] VIS_OPEN = {true, false, false};

    private static final int INK = 0xFF26221C, ACCENT = 0xFF9E3B2B, MUTED = 0xFF8A8174;

    private final Context ctx;
    private final LinearLayout tagRow, visRow;
    private final TextView visHint, saveBtn;
    private final List<String> picked = new ArrayList<>();
    private int vis = NotesStore.VIS_PRIVATE;

    NoteMetaEditor(Context ctx, LinearLayout tagRow, LinearLayout visRow, TextView visHint,
                   TextView saveBtn) {
        this.ctx = ctx;
        this.tagRow = tagRow;
        this.visRow = visRow;
        this.visHint = visHint;
        this.saveBtn = saveBtn;
    }

    private int dp(int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private static GradientDrawable pill(int fill, int stroke, int radius, int strokeW, boolean dashed) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(radius);
        g.setColor(fill);
        if (dashed) g.setStroke(strokeW, stroke, strokeW * 3f, strokeW * 2f);
        else g.setStroke(strokeW, stroke);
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

    void render() {
        renderTags();
        renderVis();
    }

    private void renderTags() {
        tagRow.removeAllViews();
        List<String> vocab = NotesStore.get(ctx).tagVocabulary();
        for (String t : picked) if (!vocab.contains(t)) vocab.add(t);
        for (String t : vocab) {
            final String tag = t;
            boolean on = picked.contains(t);
            TextView chip = chip(on ? "✓ " + t : t, on);
            chip.setContentDescription((on ? "已选标签 " : "标签 ") + t);
            chip.setOnClickListener(v -> {
                if (picked.contains(tag)) picked.remove(tag);
                else picked.add(tag);
                renderTags();
            });
            tagRow.addView(chip);
        }
        TextView add = new TextView(ctx);
        add.setText("＋ 新标签");
        add.setTextSize(13);
        add.setTextColor(0xFF6B6358);
        add.setGravity(Gravity.CENTER);
        add.setPadding(dp(12), 0, dp(12), 0);
        add.setBackground(pill(0xFFFFFFFF, 0xFFB5AB9B, dp(16), dp(1), true));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(34));
        add.setLayoutParams(lp);
        add.setOnClickListener(v -> askNewTag());
        tagRow.addView(add);
    }

    private TextView chip(String text, boolean on) {
        TextView c = new TextView(ctx);
        c.setText(text);
        c.setTextSize(13);
        c.setGravity(Gravity.CENTER);
        c.setPadding(dp(12), 0, dp(12), 0);
        c.setTextColor(on ? 0xFFFFFFFF : INK);
        c.setBackground(pill(on ? ACCENT : 0xFFFFFFFF, on ? ACCENT : 0xFFD8CEBC, dp(16), dp(1), false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(34));
        lp.rightMargin = dp(6);
        c.setLayoutParams(lp);
        return c;
    }

    private void askNewTag() {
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
                    renderTags();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void renderVis() {
        visRow.removeAllViews();
        for (int i = 0; i < VIS_LABELS.length; i++) {
            final int k = i;
            boolean on = i == vis;
            TextView t = new TextView(ctx);
            t.setText(VIS_OPEN[i] ? VIS_LABELS[i] : VIS_LABELS[i] + "\n即将开放");
            t.setTextSize(VIS_OPEN[i] ? 13 : 11);
            t.setGravity(Gravity.CENTER);
            t.setTextColor(on ? INK : (VIS_OPEN[i] ? 0xFF6B6358 : 0xFFB0A797));
            t.setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
            t.setBackground(on ? pill(0xFFFFFFFF, 0xFFFFFFFF, dp(16), 0, false) : null);
            t.setContentDescription(VIS_LABELS[i].substring(2) + (VIS_OPEN[i] ? "" : "，即将开放")
                    + (on ? "，已选" : ""));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
            t.setLayoutParams(lp);
            t.setOnClickListener(v -> {
                if (!VIS_OPEN[k]) {
                    Toast.makeText(ctx, "「" + VIS_LABELS[k].substring(2)
                            + "」要等账号和好友功能上线，先存成自己看", Toast.LENGTH_SHORT).show();
                    return;
                }
                vis = k;
                renderVis();
            });
            visRow.addView(t);
        }
        visHint.setText(VIS_HINT[vis]);
        saveBtn.setText(VIS_SAVE[vis]);
        saveBtn.setVisibility(View.VISIBLE);
    }
}
