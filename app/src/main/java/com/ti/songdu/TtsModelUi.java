package com.ti.songdu;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/**
 * 本地语音模型 UI（v1.45.0，设置页「本地语音」行专用）：单对话框状态机
 * ——确认下载 → 进度（订阅 {@link TtsModelStore} 的 DlState）→ 失败
 * （原因＋重试）/完成；已下载时是管理面（当前音色、选音色＋试听、
 * 删除模型）。形态照识读 {@code ModelDownloadUi} 的 v1.20.1 教训版：
 * 自定义视图、真实按钮、确定型字节进度、前置阶段不确定型进度。
 *
 * 界面口径：普通设置行与本对话框不出现模型真名（真名只许在 ⓘ 说明与
 * 帮助页，本版未设 ⓘ 入口）；大小按实际下载量写约 190 MB。
 */
public final class TtsModelUi {

    /** 试听样例：中英混读一句，验的正是混读这条主线 */
    static final String SAMPLE_TEXT = "子曰：学而时习之，不亦说乎。Learning makes us better.";

    private TtsModelUi() {
    }

    public static String fmtBytes(long bytes) {
        double mb = bytes / 1_000_000.0;
        if (mb >= 100) return String.format(Locale.US, "%.0f MB", mb);
        return String.format(Locale.US, "%.1f MB", mb);
    }

    /** 设置行入口：下载中挂进度、已下载开管理面、未下载开下载确认。 */
    public static void show(Activity act, Runnable onChanged) {
        if (TtsModelStore.isDownloading()) {
            new Dialog(act, onChanged).showProgressState();
        } else if (TtsModelStore.isReady(act)) {
            showManage(act, onChanged);
        } else {
            new Dialog(act, onChanged).showConfirmState();
        }
    }

    // ---------- 已下载：管理面 ----------

    private static void showManage(Activity act, Runnable onChanged) {
        int sid = TtsModelStore.voiceSid(act);
        long used = TtsModelStore.dirBytes(act);
        new AlertDialog.Builder(act)
                .setTitle("本地语音")
                .setMessage("已下载（占 " + fmtBytes(used) + "）。\n当前音色："
                        + KokoroVoices.displayLabel(sid))
                .setPositiveButton("选音色", (d, w) -> showVoicePicker(act, onChanged))
                .setNeutralButton("删除模型", (d, w) -> confirmDelete(act, onChanged))
                .setNegativeButton("关闭", null)
                .show();
    }

    private static void confirmDelete(Activity act, Runnable onChanged) {
        long used = TtsModelStore.dirBytes(act);
        new AlertDialog.Builder(act)
                .setTitle("删除本地语音模型？")
                .setMessage("删掉可腾出约 " + fmtBytes(used)
                        + "；之后 AI 回复改用系统朗读，需要时可随时重新下载。")
                .setPositiveButton("删除", (d, w) -> {
                    new Thread(() -> {
                        TtsModelStore.deleteAll(act.getApplicationContext());
                        act.runOnUiThread(() -> {
                            Toast.makeText(act, "本地语音模型已删除", Toast.LENGTH_SHORT).show();
                            if (onChanged != null) onChanged.run();
                        });
                    }).start();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------- 音色选择＋试听 ----------

    private static void showVoicePicker(Activity act, Runnable onChanged) {
        final int[] sids = KokoroVoices.chineseSids();
        String[] labels = new String[sids.length];
        int current = TtsModelStore.voiceSid(act);
        int checked = 0;
        for (int i = 0; i < sids.length; i++) {
            labels[i] = KokoroVoices.displayLabel(sids[i]);
            if (sids[i] == current) checked = i;
        }
        final KokoroSpeaker[] preview = {null};
        AlertDialog dialog = new AlertDialog.Builder(act)
                .setTitle("选音色（点一行即保存并试听）")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    TtsModelStore.setVoiceSid(act, sids[which]);
                    if (onChanged != null) onChanged.run();
                    if (preview[0] == null) preview[0] = new KokoroSpeaker(act);
                    preview[0].speak("tts-preview", SAMPLE_TEXT);
                })
                .setNegativeButton("完成", null)
                .create();
        dialog.setOnDismissListener(d -> {
            if (preview[0] != null) preview[0].stop();
        });
        dialog.show();
    }

    // ---------- 下载对话框：确认 → 进度 → 失败/完成 ----------

    private static final class Dialog {
        private final Activity act;
        private final Runnable onChanged;
        private AlertDialog dialog;
        private LinearLayout confirmBox, progressBox, failedBox;
        private ProgressBar bar;
        private TextView progressText, failedText;
        private TtsModelStore.DlState watched;
        private boolean finished;
        private final TtsModelStore.StateListener listener;

        Dialog(Activity act, Runnable onChanged) {
            this.act = act;
            this.onChanged = onChanged;
            this.listener = s -> {
                if (watched == null) {
                    if (s != TtsModelStore.active) return;
                    watched = s;
                }
                if (s != watched) return;
                act.runOnUiThread(() -> onState(s));
            };
        }

        private int dp(int v) {
            return (int) (v * act.getResources().getDisplayMetrics().density + 0.5f);
        }

        private void build() {
            LinearLayout root = new LinearLayout(act);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(dp(24), dp(8), dp(24), dp(8));

            confirmBox = new LinearLayout(act);
            confirmBox.setOrientation(LinearLayout.VERTICAL);
            TextView msg = new TextView(act);
            msg.setText("约 " + fmtBytes(TtsModelStore.TOTAL_BYTES)
                    + "，只下一次，之后断网也能朗读 AI 回复（中英混读）。"
                    + "下载中可取消，已下的部分会保留、续下不重来。");
            msg.setTextSize(14);
            confirmBox.addView(msg);
            Button go = new Button(act);
            go.setText("下载");
            go.setAllCaps(false);
            go.setTypeface(null, Typeface.BOLD);
            LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            goLp.topMargin = dp(12);
            go.setLayoutParams(goLp);
            go.setOnClickListener(v -> startDownload());
            confirmBox.addView(go);
            Button cancelChoice = new Button(act);
            cancelChoice.setText("取消");
            cancelChoice.setAllCaps(false);
            cancelChoice.setOnClickListener(v -> close());
            confirmBox.addView(cancelChoice);
            root.addView(confirmBox);

            progressBox = new LinearLayout(act);
            progressBox.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pbLp.topMargin = dp(16);
            progressBox.setLayoutParams(pbLp);
            bar = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(1000);
            progressBox.addView(bar);
            progressText = new TextView(act);
            progressText.setTextSize(13);
            progressText.setPadding(0, dp(8), 0, 0);
            progressBox.addView(progressText);
            Button cancel = new Button(act);
            cancel.setText("取消下载");
            cancel.setAllCaps(false);
            cancel.setOnClickListener(v -> {
                TtsModelStore.cancelActiveDownload();
                close();
            });
            progressBox.addView(cancel);
            progressBox.setVisibility(View.GONE);
            root.addView(progressBox);

            failedBox = new LinearLayout(act);
            failedBox.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams fbLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            fbLp.topMargin = dp(16);
            failedBox.setLayoutParams(fbLp);
            failedText = new TextView(act);
            failedText.setTextSize(14);
            failedBox.addView(failedText);
            TextView resumeHint = new TextView(act);
            resumeHint.setText("已下载的部分会保留，重试时接着下，不会从头再来。");
            resumeHint.setTextSize(12);
            resumeHint.setPadding(0, dp(6), 0, 0);
            failedBox.addView(resumeHint);
            LinearLayout btnRow = new LinearLayout(act);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            Button retry = new Button(act);
            retry.setText("重试");
            retry.setAllCaps(false);
            retry.setTypeface(null, Typeface.BOLD);
            retry.setOnClickListener(v -> startDownload());
            btnRow.addView(retry);
            Button closeBtn = new Button(act);
            closeBtn.setText("关闭");
            closeBtn.setAllCaps(false);
            closeBtn.setOnClickListener(v -> close());
            btnRow.addView(closeBtn);
            failedBox.addView(btnRow);
            failedBox.setVisibility(View.GONE);
            root.addView(failedBox);

            dialog = new AlertDialog.Builder(act)
                    .setTitle("本地语音")
                    .setView(root)
                    .create();
            dialog.setOnDismissListener(d -> TtsModelStore.removeStateListener(listener));
        }

        void showConfirmState() {
            build();
            dialog.show();
        }

        void showProgressState() {
            build();
            confirmBox.setVisibility(View.GONE);
            progressBox.setVisibility(View.VISIBLE);
            bar.setIndeterminate(true);
            progressText.setText("正在获取文件清单…");
            watched = TtsModelStore.active;
            TtsModelStore.addStateListener(listener);
            dialog.show();
        }

        void startDownload() {
            if (dialog == null) build();
            finished = false;
            confirmBox.setVisibility(View.GONE);
            failedBox.setVisibility(View.GONE);
            progressBox.setVisibility(View.VISIBLE);
            bar.setIndeterminate(true);
            progressText.setText("正在获取文件清单…");
            if (!dialog.isShowing()) dialog.show();
            watched = null;
            final android.content.Context appCtx = act.getApplicationContext();
            new Thread(() -> TtsModelStore.ensureDownload(appCtx, null)).start();
            TtsModelStore.addStateListener(listener);
        }

        private void onState(TtsModelStore.DlState s) {
            if (finished) return;
            if (s.running) {
                if (s.preparing) {
                    bar.setIndeterminate(true);
                    progressText.setText("正在获取文件清单…");
                } else {
                    bar.setIndeterminate(false);
                    int permille = s.total > 0 ? (int) (s.done * 1000 / s.total) : 0;
                    bar.setProgress(permille);
                    int pct = s.total > 0 ? (int) (s.done * 100 / s.total) : 0;
                    progressText.setText("已下载 " + fmtBytes(s.done) + " / " + fmtBytes(s.total)
                            + " · " + pct + "%");
                }
            } else if (s.cancelled) {
                finished = true;
                close();
            } else if (s.failed) {
                finished = true;
                progressBox.setVisibility(View.GONE);
                failedBox.setVisibility(View.VISIBLE);
                failedText.setText("下载失败：" + (s.error == null ? "未知错误" : s.error));
                TtsModelStore.removeStateListener(listener);
            } else {
                finished = true;
                TtsModelStore.removeStateListener(listener);
                close();
                Toast.makeText(act, "本地语音已下载，可在「本地语音」里选音色试听",
                        Toast.LENGTH_SHORT).show();
                if (onChanged != null) onChanged.run();
            }
        }

        private void close() {
            TtsModelStore.removeStateListener(listener);
            if (dialog != null && dialog.isShowing()) dialog.dismiss();
        }
    }
}
