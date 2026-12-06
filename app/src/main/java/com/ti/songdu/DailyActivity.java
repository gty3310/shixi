package com.ti.songdu;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 今日一句：四屏默想（上滑或点 ↓ 进入下一屏，下滑回上一屏）。
 *  1. 这一句 —— 只有原文，留白，静读；
 *  2. 注解 —— 我的笔记（若是笔记来源）、字词、译文、体会；
 *  3. 默想 —— 一个落到今天的问题，三个选项，也可以自己写；
 *  4. 完成 —— 分享（可改可复制的文字）、存入我的笔记、到原文去读。
 * 内容全部来自 DailyToday（笔记 + 精选），本页只负责呈现，不自己存挑选状态。
 */
public class DailyActivity extends Activity {

    private static final int INK = 0xFF26221C, MUTED = 0xFF8A8174, ACCENT = 0xFF9E3B2B,
            PAPER = 0xFFF8F5EF, BORDER = 0xFFE5DED0;
    private static final int STEPS = 4;

    private DailyToday.Card card;
    private int step;
    private FrameLayout body;
    private LinearLayout dots;
    private TextView btnNext, btnPrev;
    private ScrollView curScroll;
    private GestureDetector gd;
    private String chosen;          // 选中的选项
    private EditText ownInput;
    private boolean saved;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        card = DailyToday.today(this);
        if (card == null) {
            Toast.makeText(this, "还没有可推荐的句子", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(PAPER);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(16), dp(10), dp(8), dp(4));
        TextView title = text("今日一句", 15, MUTED, false);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView close = text("✕", 20, MUTED, false);
        close.setPadding(dp(12), dp(6), dp(12), dp(6));
        close.setContentDescription("关闭");
        close.setOnClickListener(v -> finish());
        top.addView(close);
        root.addView(top);

        body = new FrameLayout(this);
        root.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(dp(16), dp(6), dp(16), dp(14));
        btnPrev = text("↑", 22, MUTED, false);
        btnPrev.setPadding(dp(14), dp(6), dp(14), dp(6));
        btnPrev.setContentDescription("上一屏");
        btnPrev.setOnClickListener(v -> go(step - 1));
        bottom.addView(btnPrev);
        dots = new LinearLayout(this);
        dots.setGravity(Gravity.CENTER);
        bottom.addView(dots, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        btnNext = text("↓", 22, ACCENT, true);
        btnNext.setPadding(dp(14), dp(6), dp(14), dp(6));
        btnNext.setContentDescription("下一屏");
        btnNext.setOnClickListener(v -> go(step + 1));
        bottom.addView(btnNext);
        root.addView(bottom);

        setContentView(root);
        gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null || Math.abs(vy) < 800 || Math.abs(vy) < Math.abs(vx) * 1.5f) return false;
                if (vy < 0 && (curScroll == null || !curScroll.canScrollVertically(1))) { go(step + 1); return true; }
                if (vy > 0 && (curScroll == null || !curScroll.canScrollVertically(-1))) { go(step - 1); return true; }
                return false;
            }
        });
        go(0);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (gd != null) gd.onTouchEvent(ev);
        return super.dispatchTouchEvent(ev);
    }

    private void go(int s) {
        if (s < 0 || s >= STEPS) return;
        if (step == 2 && s == 3) captureReflection();
        step = s;
        body.removeAllViews();
        View v;
        switch (s) {
            case 0: v = stepLine(); break;
            case 1: v = stepNotes(); break;
            case 2: v = stepReflect(); break;
            default: v = stepDone(); break;
        }
        body.addView(v);
        btnPrev.setVisibility(s == 0 ? View.INVISIBLE : View.VISIBLE);
        btnNext.setVisibility(s == STEPS - 1 ? View.INVISIBLE : View.VISIBLE);
        dots.removeAllViews();
        for (int i = 0; i < STEPS; i++) {
            View d = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(i == s ? ACCENT : BORDER);
            d.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(7), dp(7));
            lp.setMargins(dp(4), 0, dp(4), 0);
            dots.addView(d, lp);
        }
    }

    private String sourceLabel() {
        String s = card.source == null || card.source.isEmpty() ? "" : "·" + card.source;
        return "《" + card.bookTitle + s + "》";
    }

    // ---------- 1. 这一句 ----------
    private View stepLine() {
        LinearLayout col = column();
        col.setGravity(Gravity.CENTER);
        col.setPadding(dp(32), dp(24), dp(32), dp(24));
        TextView line = text(card.textS, 26, INK, false);
        line.setTypeface(Typeface.SERIF);
        line.setLineSpacing(dp(8), 1f);
        line.setGravity(Gravity.CENTER);
        col.addView(line);
        TextView src = text(sourceLabel(), 14, MUTED, false);
        src.setGravity(Gravity.CENTER);
        src.setPadding(0, dp(20), 0, 0);
        col.addView(src);
        if (DailyPicker.NOTE.equals(card.kind)) {
            TextView tag = text("来自我的笔记", 12, ACCENT, false);
            tag.setGravity(Gravity.CENTER);
            tag.setPadding(0, dp(8), 0, 0);
            col.addView(tag);
        }
        return scroll(col, true);
    }

    // ---------- 2. 注解 / 我的笔记 ----------
    private View stepNotes() {
        LinearLayout col = column();
        col.setPadding(dp(24), dp(12), dp(24), dp(24));
        TextView line = text(card.textS, 19, INK, false);
        line.setTypeface(Typeface.SERIF);
        line.setLineSpacing(dp(5), 1f);
        col.addView(line);
        col.addView(text(sourceLabel(), 13, MUTED, false));
        if (card.myNote != null && !card.myNote.isEmpty()) {
            section(col, "我的笔记");
            TextView n = text(card.myNote, 16, INK, false);
            n.setLineSpacing(dp(4), 1f);
            col.addView(n);
        }
        if (!card.gloss.isEmpty()) {
            section(col, "字词");
            for (String[] g : card.gloss) {
                TextView t = text(g[0] + "　" + g[1], 15, INK, false);
                t.setPadding(0, dp(2), 0, dp(2));
                col.addView(t);
            }
        }
        if (card.trans != null && !card.trans.isEmpty()) {
            section(col, "译文");
            TextView t = text(card.trans, 16, INK, false);
            t.setLineSpacing(dp(4), 1f);
            col.addView(t);
        }
        if (card.insight != null && !card.insight.isEmpty()) {
            section(col, "体会");
            TextView t = text(card.insight, 16, INK, false);
            t.setLineSpacing(dp(4), 1f);
            col.addView(t);
        }
        return scroll(col, false);
    }

    // ---------- 3. 默想 ----------
    private View stepReflect() {
        LinearLayout col = column();
        col.setPadding(dp(24), dp(20), dp(24), dp(24));
        col.addView(text("默想", 13, MUTED, false));
        TextView q = text(card.question, 21, INK, true);
        q.setPadding(0, dp(8), 0, dp(16));
        q.setLineSpacing(dp(4), 1f);
        col.addView(q);
        final List<TextView> chips = new ArrayList<>();
        for (final String op : card.options) {
            final TextView c = text(op, 16, INK, false);
            c.setPadding(dp(18), dp(12), dp(18), dp(12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, 0, dp(10));
            col.addView(c, lp);
            chips.add(c);
            ToggleChip.apply(c, op.equals(chosen));
            c.setOnClickListener(v -> {
                chosen = op.equals(chosen) ? null : op;
                for (TextView x : chips) ToggleChip.apply(x, x.getText().toString().equals(chosen));
            });
        }
        String prev = ownInput != null ? ownInput.getText().toString() : "";
        ownInput = new EditText(this);
        ownInput.setHint("写下你自己的回应…");
        ownInput.setText(prev);
        ownInput.setTextSize(16);
        ownInput.setTextColor(INK);
        ownInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        ownInput.setMinLines(2);
        ownInput.setBackgroundResource(R.drawable.edit_bg);
        ownInput.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(6), 0, 0);
        col.addView(ownInput, lp);
        return scroll(col, false);
    }

    /** 我的回应：自己写的优先，否则用选中的选项 */
    private String reflection() {
        String own = ownInput != null ? ownInput.getText().toString().trim() : "";
        if (!own.isEmpty()) return chosen != null ? chosen + "；" + own : own;
        return chosen == null ? "" : chosen;
    }

    private void captureReflection() {
        getSharedPreferences("daily_prefs", MODE_PRIVATE).edit()
                .putString("doneDate", LocalDate.now().toString()).apply();
    }

    // ---------- 4. 完成 ----------
    private View stepDone() {
        LinearLayout col = column();
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(28), dp(36), dp(28), dp(24));
        TextView ok = text("今日已默想", 22, ACCENT, true);
        ok.setGravity(Gravity.CENTER);
        col.addView(ok);
        String r = reflection();
        if (!r.isEmpty()) {
            TextView rv = text("「" + r + "」", 16, INK, false);
            rv.setGravity(Gravity.CENTER);
            rv.setPadding(0, dp(14), 0, 0);
            col.addView(rv);
        }
        col.addView(spacer(dp(28)));
        col.addView(action("分享", v -> showShare()));
        final TextView save = action(saved ? "已存入笔记" : "存入我的笔记", null);
        save.setOnClickListener(v -> {
            if (saved) return;
            String rr = reflection();
            if (rr.isEmpty()) {
                Toast.makeText(this, "先在上一屏选一个或写一句", Toast.LENGTH_SHORT).show();
                return;
            }
            if (DailyToday.saveReflection(this, card, rr)) {
                saved = true;
                save.setText("已存入笔记");
                Toast.makeText(this, "已存入，复习页「我的笔记」里可以看到", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "这本书还没下载，暂时存不进笔记", Toast.LENGTH_SHORT).show();
            }
        });
        col.addView(save);
        col.addView(action("到原文去读", v -> {
            String sid = DailyToday.sentIdFor(this, card);
            if (sid == null) {
                Toast.makeText(this, "这本书还没下载，先去「＋」添加", Toast.LENGTH_SHORT).show();
                return;
            }
            if (SentenceLocator.open(this, card.bookId, sid)) finish();
        }));
        return scroll(col, false);
    }

    private String shareText() {
        StringBuilder sb = new StringBuilder();
        sb.append(card.textS).append("\n——").append(sourceLabel());
        if (card.trans != null && !card.trans.isEmpty()) sb.append("\n\n").append(card.trans);
        String r = reflection();
        if (!r.isEmpty()) sb.append("\n\n").append(card.question).append("\n").append(r);
        return sb.toString();
    }

    private void showShare() {
        final EditText et = new EditText(this);
        et.setText(shareText());
        et.setTextSize(15);
        et.setTextColor(INK);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        et.setPadding(dp(20), dp(12), dp(20), dp(12));
        new AlertDialog.Builder(this)
                .setTitle("分享（可修改）")
                .setView(et)
                .setPositiveButton("复制", (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("今日一句", et.getText().toString()));
                    Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton("发送…", (d, w) -> {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType("text/plain");
                    i.putExtra(Intent.EXTRA_TEXT, et.getText().toString());
                    startActivity(Intent.createChooser(i, "分享今日一句"));
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------- 小工具 ----------
    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private ScrollView scroll(LinearLayout col, boolean fill) {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(fill);
        sv.addView(col, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                fill ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT));
        curScroll = sv;
        return sv;
    }

    private void section(LinearLayout col, String name) {
        TextView t = text(name, 13, ACCENT, true);
        t.setPadding(0, dp(20), 0, dp(6));
        col.addView(t);
    }

    private TextView action(String label, View.OnClickListener l) {
        TextView t = text(label, 16, INK, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), dp(12), dp(16), dp(12));
        t.setBackgroundResource(R.drawable.pill_outline);
        if (l != null) t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(220), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(12));
        t.setLayoutParams(lp);
        return t;
    }

    private View spacer(int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, h));
        return v;
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s == null ? "" : s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(null, Typeface.BOLD);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
