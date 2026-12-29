package com.ti.songdu;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * 倍速面板（主页播放条与阅读页播放条共用同一实现、同一口径）。
 *
 * v1.50.0 一把杆版（用户 2026-12-26 定版，UI 小样逐项核过）：
 *  - 点宿主的「速度」钮一次，整块面板弹出：当前速度大字＋刻度一溜＋
 *    滑杆＋－/＋，没有预设按钮排、没有「自定义」钮，不用点第二次。
 *  - 映射真源在 SpeedControl（分段对数、锚点、刻度、弱磁吸）。
 *  - 拖动即时生效：拖动中走 live 通道直改播放参数、不落盘、不走改速
 *    内部重启（逐格重启会抖）；松手定版走 commit 通道（干净改速）。
 *  - －/＋ 按刻度逐格跳（SpeedControl.stepTarget），点下即定版。
 *  - 面板收起由宿主控制（点速度钮再收、切页/锁屏时宿主调 collapse）；
 *    本面板不再有 3 秒自动收起——杆一直都在，收起是宿主的显隐。
 *  - Store.speedCustom 标记新义：当前值不在刻度上＝true（自由值），
 *    落在刻度上＝false；commit 时统一落位，持久化随 settings.json。
 *  - 不显示任何字/分换算数字（用户亲否）。
 */
public final class SpeedPanelView extends LinearLayout {

    /** 宿主落地口：commit＝定版提交；live＝拖动预览（不落盘） */
    public interface Applier {
        void commitSpeed(float v);

        void liveSpeed(float v);
    }

    private static final int ACCENT = 0xFFF0CDA0;
    private static final int TEXT = 0xFFDDD6CB;
    private static final int FAINT = 0xFF9A927F;

    private final Store store;
    private final Applier applier;
    private TextView valueLabel;
    private TickLabelsView tickLabels;
    private SeekBar seek;
    private boolean dragging = false;
    private float dragValue;

    public SpeedPanelView(Context ctx, Store store, Applier applier) {
        super(ctx);
        this.store = store;
        this.applier = applier;
        setOrientation(VERTICAL);
        build(ctx);
        refresh();
    }

    // ---------- 构建 ----------

    private void build(Context ctx) {
        valueLabel = new TextView(ctx);
        valueLabel.setTextSize(17);
        valueLabel.setTextColor(ACCENT);
        valueLabel.setTypeface(null, Typeface.BOLD);
        valueLabel.setGravity(Gravity.CENTER);
        addView(valueLabel, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        tickLabels = new TickLabelsView(ctx);
        LayoutParams tickLp = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(18));
        tickLp.topMargin = dp(6);
        // 刻度与滑杆同宽对齐：滑杆行有 －/＋ 两钮，刻度行左右留出同样的边距
        tickLp.leftMargin = dp(44);
        tickLp.rightMargin = dp(44);
        tickLabels.setLayoutParams(tickLp);
        addView(tickLabels);

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams rowLp = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(2);
        row.setLayoutParams(rowLp);

        TextView minus = stepButton(ctx, "−");
        minus.setOnClickListener(v -> stepBy(-1));
        row.addView(minus);

        seek = new SeekBar(ctx);
        seek.setMax(SpeedControl.SLIDER_STEPS);
        LayoutParams seekLp = new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        seekLp.leftMargin = dp(4);
        seekLp.rightMargin = dp(4);
        seek.setLayoutParams(seekLp);
        seek.setProgressTintList(ColorStateList.valueOf(ACCENT));
        seek.setThumbTintList(ColorStateList.valueOf(ACCENT));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (!fromUser) return;
                dragValue = SpeedControl.fromProgress(progress);
                applier.liveSpeed(dragValue);
                showValue(dragValue);
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
                dragging = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                dragging = false;
                commit(dragValue);
            }
        });
        row.addView(seek);

        TextView plus = stepButton(ctx, "＋");
        plus.setOnClickListener(v -> stepBy(1));
        row.addView(plus);

        addView(row);
    }

    private TextView stepButton(Context ctx, String text) {
        TextView b = new TextView(ctx);
        b.setText(text);
        b.setTextSize(18);
        b.setTextColor(TEXT);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(10), dp(4), dp(10), dp(4));
        // 与刻度行边距（dp44）对齐：钮宽 36＋左右内边距≈44 的近似由固定宽承担
        b.setLayoutParams(new LayoutParams(dp(36), ViewGroup.LayoutParams.WRAP_CONTENT));
        return b;
    }

    // ---------- 状态与动作 ----------

    /** 按 Store 现行值重渲（宿主展开面板/外部改速后调用） */
    public void refresh() {
        if (dragging) return;
        seek.setProgress(SpeedControl.toProgress(store.speed));
        showValue(store.speed);
    }

    /** 宿主收起面板时调用：结束未定版的拖动态（宿主负责自身容器显隐） */
    public void collapse() {
        dragging = false;
        refresh();
    }

    private void showValue(float v) {
        // 选的和实际在放的不一样（手机收不下、退了档）时两个都写出来
        PlayerService svc = PlayerService.instance;
        float real = svc == null || dragging ? v : svc.playingSpeed();
        valueLabel.setText(real < v
                ? SpeedControl.format(v) + "（手机放不了，现在是 " + SpeedControl.format(real) + "）"
                : SpeedControl.format(v));
        tickLabels.setActive(v);
    }

    private void commit(float v) {
        // 标记先落位，commit 内部的 saveSettings 才会把标记一并存下
        store.speedCustom = !SpeedControl.isTickValue(v);
        applier.commitSpeed(v);
        refresh();
    }

    private void stepBy(int dir) {
        float base = SpeedControl.fromProgress(seek.getProgress());
        float v = SpeedControl.stepTarget(base, dir);
        seek.setProgress(SpeedControl.toProgress(v));
        dragValue = v;
        commit(v);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 刻度标注一溜：按 SpeedControl 的刻度格位把数字印在杆上方，
     *  首刻度左对齐、末刻度右对齐防出界；当前值正落在某刻度时该刻度亮起 */
    private final class TickLabelsView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float active = Float.NaN;

        TickLabelsView(Context ctx) {
            super(ctx);
            paint.setTextSize(dp(11));
            paint.setTypeface(Typeface.DEFAULT);
        }

        void setActive(float v) {
            active = v;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0) return;
            float baseline = h * 0.78f;
            for (int i = 0; i < SpeedControl.TICKS.length; i++) {
                float t = SpeedControl.TICKS[i];
                String s = SpeedControl.TICK_LABELS[i];
                boolean hot = !Float.isNaN(active) && Math.abs(active - t) < 0.001f;
                paint.setColor(hot ? ACCENT : FAINT);
                paint.setTypeface(hot ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                float tw = paint.measureText(s);
                float cx = SpeedControl.tickProgress(t)
                        / (float) SpeedControl.SLIDER_STEPS * w;
                float x = cx - tw / 2f;
                if (i == 0) x = 0;
                if (i == SpeedControl.TICKS.length - 1) x = w - tw;
                x = Math.max(0, Math.min(x, w - tw));
                canvas.drawText(s, x, baseline, paint);
            }
        }
    }
}
