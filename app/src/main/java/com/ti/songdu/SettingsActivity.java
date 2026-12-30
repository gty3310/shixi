package com.ti.songdu;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.ti.songdu.recite.AsrModelStore;
import com.ti.songdu.recite.ModelDownloadUi;
import com.ti.songdu.recite.RecitePrefs;

/**
 * v1.11.0 总设置页：集中管理每项功能的「默认状态」与「阅读页按钮显示与否」，
 * 以及悬浮字幕的显示意愿、启动行为、透明度与权限。
 * v1.12.0 增「卡片阅读数」组（单选时段）。
 * v1.14.1：增「播放」组（单曲循环开关，沿用 reader_prefs/loop，与阅读页开关
 * 同一份；默认开；关时读完自动接下一本）；「卡片阅读数」改多选（键
 * reader_prefs/cardStats 字符串集合，选项今日/昨日/前日/本周/上周/本月/
 * 上月/总计，默认今日、昨日、上周、本月、上月；旧单选值自动迁移为单项集合）。
 *
 * 口径（用户定）：
 *  - 与阅读页/主页共用同一份偏好：阅读默认与显隐写 reader_prefs、跟读分段写
 *    follow_prefs、悬浮写 overlay_prefs（键见 OverlayController），不另存一份；
 *    阅读页在 onCreate 读默认、onCreate/onResume 按显隐键设按钮 visibility。
 *  - 切换类控件不写「开/关」：分段钮当前项朱砂填充；状态钮靠样式表状态
 *    （朱砂实心＝显示，灰描边＝隐藏），文字只用「显示/隐藏」。
 * 入口：主页顶栏「帮助」之后的「设置」。
 */
public class SettingsActivity extends BaseActivity {

    private SharedPreferences readerPrefs;
    private SharedPreferences followPrefs;
    private SharedPreferences overlayPrefs;

    private TextView permStatus;
    private Button permButton;
    private TextView autoNote;
    /** v1.17.0 「朗读声音」行右侧的当前所选（无双声音书时为 null）：
     *  voiceValue＝《大学》、voiceValueZy＝《中庸》（v1.20.0） */
    private TextView voiceValue;
    private TextView voiceValueZy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        readerPrefs = getSharedPreferences("reader_prefs", MODE_PRIVATE);
        followPrefs = getSharedPreferences("follow_prefs", MODE_PRIVATE);
        overlayPrefs = OverlayController.prefsOf(this); // 含旧 closed 一次性迁移

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(getColor(R.color.paper));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(20), dp(20), dp(28));
        scroll.addView(root);
        setContentView(scroll);

        TextView title = new TextView(this);
        title.setText("设置");
        title.setTextSize(22);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(getColor(R.color.ink));
        root.addView(title);

        TextView hint = new TextView(this);
        hint.setText("在这里定每项功能的默认状态，和阅读页上哪些按钮显示；改完即存，"
                + "下次打开阅读页就按这个来。悬浮字幕的开关也在这里，和主页播放器里的"
                + "「悬浮字幕」钮是同一个。");
        hint.setTextSize(13);
        hint.setTextColor(getColor(R.color.muted));
        hint.setPadding(0, dp(8), 0, dp(6));
        root.addView(hint);

        // ---------- 播放组（v1.14.1） ----------
        addGroupTitle(root, "播放");
        addSegRow(root, "单曲循环", new String[]{"开", "关"},
                loopSingleNow() ? 0 : 1,
                idx -> setLoopSingle(idx == 0));
        TextView loopHint = new TextView(this);
        loopHint.setText("开：一本书读完自动从头再读（一直以来的行为）。关：读完自动接列表里的下一本，最后一本读完停。");
        loopHint.setTextSize(12);
        loopHint.setTextColor(getColor(R.color.muted));
        loopHint.setPadding(dp(2), dp(2), 0, dp(4));
        root.addView(loopHint);

        // v1.17.0 朗读声音（仅对有双声音的书显示）：按书一行，
        // 行内显示当前所选，点开进选声页重选（可试听）。
        // v1.20.0：《中庸》接通双声音——其预置曲目由书库下载产生，
        // 未下载《中庸》的用户不出现这一行（无意义入口不给）。
        if (VoicePref.hasDualVoice(this, "daxue")) {
            voiceValue = buildVoiceRow(root, "daxue", "《大学》 ›", true);
        }
        if (VoicePref.hasDualVoice(this, "zhongyong")
                && Store.get(this).findTrack(
                        VoicePref.presetTrackIdFor("zhongyong")) != null) {
            voiceValueZy = buildVoiceRow(root, "zhongyong", "《中庸》 ›", false);
        }
        if (voiceValue != null || voiceValueZy != null) refreshVoiceRow();

        addDivider(root);

        // ---------- 阅读组 ----------
        addGroupTitle(root, "阅读");

        addSegRow(root, "繁简", new String[]{"简体", "繁体"},
                readerPrefs.getBoolean("trad", true) ? 1 : 0,
                idx -> readerPrefs.edit().putBoolean("trad", idx == 1).apply());
        addShowRow(root, "繁简", "showTradBtn", true);

        addSegRow(root, "排版", new String[]{"横排", "竖排"},
                readerPrefs.getBoolean("vertical", false) ? 1 : 0,
                idx -> readerPrefs.edit().putBoolean("vertical", idx == 1).apply());
        addShowRow(root, "横竖排", "showVertBtn", true);

        addSegRow(root, "注音", new String[]{"有注音", "无注音"},
                readerPrefs.getBoolean("pinyin", true) ? 0 : 1,
                idx -> readerPrefs.edit().putBoolean("pinyin", idx == 0).apply());
        addShowRow(root, "注音", "showPinyinBtn", true);

        // v1.27.0 古读标红：默认开；与阅读页共用 reader_prefs/gdRed，阅读页打开时读取
        addSegRow(root, "古读标红", new String[]{"开", "关"},
                readerPrefs.getBoolean("gdRed", true) ? 0 : 1,
                idx -> readerPrefs.edit().putBoolean("gdRed", idx == 0).apply());
        TextView gdHint = new TextView(this);
        gdHint.setText("开：阅读时把读音不是现代常用音的字（古读、破读，如「好」读 hào、"
                + "「恶」读 wù）的拼音标成朱砂红，提醒这一处读音和平时不一样；字本身不变色。"
                + "清单按正音词典逐字核定，《大学》《中庸》《论语》三本都有。跟读时同样标。");
        gdHint.setTextSize(12);
        gdHint.setTextColor(getColor(R.color.muted));
        gdHint.setPadding(dp(2), dp(2), 0, dp(4));
        root.addView(gdHint);

        addSegRow(root, "字号", new String[]{"小", "中", "大", "特大"},
                clamp(readerPrefs.getInt("font", 1), 0, 3),
                idx -> readerPrefs.edit().putInt("font", idx).apply());
        addShowRow(root, "字号", "showFontBtn", true);

        final int[] chunkVals = {10, 15, 20, 25, 0};
        int curChunk = chunkCharsNow();
        int chunkIdx = 1;
        for (int i = 0; i < chunkVals.length; i++) {
            if (chunkVals[i] == curChunk) chunkIdx = i;
        }
        addSegRow(root, "跟读分段", new String[]{"10字", "15字", "20字", "25字", "整句"},
                chunkIdx, idx -> setChunkChars(chunkVals[idx]));
        addShowRow(root, "跟读", "showFollowBtn");

        addShowRow(root, "识读", "showReciteBtn");

        addSegRow(root, "注释版本", new String[]{"张居正", "朱熹", "耕夫", "白话导读"},
                "jizhu".equals(readerPrefs.getString("notesVer", "zhijie")) ? 1
                        : "gengfu".equals(readerPrefs.getString("notesVer", "zhijie")) ? 2
                        : "daodu".equals(readerPrefs.getString("notesVer", "zhijie")) ? 3 : 0,
                idx -> readerPrefs.edit()
                        .putString("notesVer",
                                idx == 1 ? "jizhu" : idx == 2 ? "gengfu"
                                        : idx == 3 ? "daodu" : "zhijie").apply());
        addShowRow(root, "注释", "showNotesBtn");

        addShowRow(root, "念注", "showListenNotesBtn");

        addDivider(root);

        // ---------- 卡片阅读数组（v1.12.0 单选 → v1.14.1 多选） ----------
        addGroupTitle(root, "卡片阅读数");
        TextView statHint = new TextView(this);
        statHint.setText("主页每本书卡片上显示哪些时段的阅读数，就在这里勾（可多选）。");
        statHint.setTextSize(13);
        statHint.setTextColor(getColor(R.color.muted));
        statHint.setPadding(0, dp(2), 0, dp(2));
        root.addView(statHint);
        final String[] statKeys = MainActivity.CARD_STAT_KEYS;
        final String[] statLabels = {"今日", "昨日", "前日", "本周", "上周", "本月", "上月", "总计"};
        // 生效勾选与 MainActivity 同口径（旧单选 cardStat 自动算作单项集合）
        final java.util.Set<String> statSel =
                new java.util.HashSet<>(MainActivity.cardStatSelection(readerPrefs));
        // 八个选项分两行放（一行八个太挤，标签会挤变形）
        for (int r = 0; r < 2; r++) {
            LinearLayout statRow = rowLine();
            for (int c = 0; c < 4; c++) {
                final int idx = r * 4 + c;
                final TextView chip = new TextView(this);
                chip.setText(statLabels[idx]);
                chip.setTextSize(13);
                chip.setGravity(Gravity.CENTER);
                chip.setPadding(dp(4), dp(6), dp(4), dp(6));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                if (c > 0) lp.leftMargin = dp(6);
                chip.setLayoutParams(lp);
                styleMultiChip(chip, statSel.contains(statKeys[idx]));
                chip.setOnClickListener(v -> {
                    boolean on = !statSel.contains(statKeys[idx]);
                    if (on) statSel.add(statKeys[idx]);
                    else statSel.remove(statKeys[idx]);
                    styleMultiChip(chip, on);
                    readerPrefs.edit()
                            .putStringSet("cardStats", new java.util.HashSet<>(statSel))
                            .apply();
                });
                statRow.addView(chip);
            }
            root.addView(statRow);
        }

        addDivider(root);

        // ---------- 悬浮字幕组 ----------
        addGroupTitle(root, "悬浮字幕");

        // 显示意愿状态钮（与主页播放器钮同一份 showWanted）
        LinearLayout rowShow = rowLine();
        TextView labShow = rowLabel("悬浮字幕");
        rowShow.addView(labShow);
        final TextView pillShow = statePill(OverlayController.showWanted(this));
        pillShow.setOnClickListener(v -> {
            boolean next = !OverlayController.showWanted(this);
            OverlayController.setShowWanted(this, next);
            styleStatePill(pillShow, next);
            if (next) {
                if (OverlayController.canDraw(this)) {
                    ensureOverlayService();
                } else {
                    Toast.makeText(this, "还差一步：请先在下方授予悬浮窗权限",
                            Toast.LENGTH_LONG).show();
                }
            } else {
                hideOverlayService();
            }
        });
        rowShow.addView(pillShow);
        root.addView(rowShow);

        // 打开软件时自动显示
        addSegRow(root, "打开软件时", new String[]{"自动", "不自动"},
                overlayPrefs.getBoolean(OverlayController.KEY_AUTO_SHOW, true) ? 0 : 1,
                idx -> {
                    boolean auto = idx == 0;
                    overlayPrefs.edit()
                            .putBoolean(OverlayController.KEY_AUTO_SHOW, auto).apply();
                    if (autoNote != null) {
                        autoNote.setVisibility(auto ? View.GONE : View.VISIBLE);
                    }
                });
        autoNote = new TextView(this);
        autoNote.setText("想再打开时：到「设置」里打开，或用主页下方播放器里的「悬浮字幕」按钮。");
        autoNote.setTextSize(12);
        autoNote.setTextColor(getColor(R.color.muted));
        autoNote.setPadding(dp(2), dp(2), 0, dp(6));
        autoNote.setVisibility(overlayPrefs.getBoolean(
                OverlayController.KEY_AUTO_SHOW, true) ? View.GONE : View.VISIBLE);
        root.addView(autoNote);

        // 透明度滑杆（25%–100%，拖动写 prefs；悬浮件在跑时其轮询 ≤500ms 内同步）
        LinearLayout rowAlpha = rowLine();
        rowAlpha.addView(rowLabel("透明度"));
        final TextView alphaVal = new TextView(this);
        alphaVal.setTextSize(14);
        alphaVal.setTextColor(getColor(R.color.muted));
        SeekBar sb = new SeekBar(this);
        sb.setMax(75); // 25..100
        int curPct = Math.round(OverlayController.alphaOf(this) * 100);
        sb.setProgress(curPct - 25);
        alphaVal.setText(curPct + "%");
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) return;
                int pct = progress + 25;
                alphaVal.setText(pct + "%");
                overlayPrefs.edit()
                        .putFloat(OverlayController.KEY_ALPHA, pct / 100f).apply();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        sbLp.leftMargin = dp(8);
        sbLp.rightMargin = dp(8);
        sb.setLayoutParams(sbLp);
        rowAlpha.addView(sb);
        rowAlpha.addView(alphaVal);
        root.addView(rowAlpha);

        // 权限行
        LinearLayout rowPerm = rowLine();
        rowPerm.addView(rowLabel("悬浮窗权限"));
        permStatus = new TextView(this);
        permStatus.setTextSize(14);
        permStatus.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        rowPerm.addView(permStatus);
        permButton = new Button(this);
        permButton.setText("去授权");
        permButton.setTextSize(13);
        permButton.setBackgroundResource(R.drawable.pill_outline);
        permButton.setTextColor(getColor(R.color.ink));
        permButton.setPadding(dp(14), 0, dp(14), 0);
        permButton.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
        permButton.setOnClickListener(v -> openOverlayPermission());
        rowPerm.addView(permButton);
        root.addView(rowPerm);
        refreshPermRow();

        addDivider(root);

        // ---------- 识读组（v1.18.0 双引擎） ----------
        {
            LinearLayout titleRow = rowLine();
            TextView gt = new TextView(this);
            gt.setText("识读");
            gt.setTextSize(17);
            gt.setTypeface(null, Typeface.BOLD);
            gt.setTextColor(getColor(R.color.ink));
            gt.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            titleRow.addView(gt);
            // 小圆形 ⓘ：真实模型名只许出现在说明弹窗与帮助页
            TextView info = new TextView(this);
            info.setText("ⓘ");
            info.setTextSize(17);
            info.setTextColor(getColor(R.color.muted));
            info.setPadding(dp(10), 0, dp(2), 0);
            info.setOnClickListener(v -> ModelDownloadUi.showEngineInfo(this));
            titleRow.addView(info);
            root.addView(titleRow);
        }
        final TextView[] engineState = new TextView[1];
        engineChips = addSegRow(root, "识读引擎", new String[]{
                        RecitePrefs.LABEL_BASIC, RecitePrefs.LABEL_ADVANCED},
                RecitePrefs.isAdvanced(this) ? 1 : 0,
                idx -> {
                    RecitePrefs.setEngine(this,
                            idx == 1 ? RecitePrefs.ENGINE_ADVANCED : RecitePrefs.ENGINE_BASIC);
                    refreshEngineState(engineState[0]);
                    boolean adv = idx == 1;
                    boolean ready = adv ? AsrModelStore.isSenseVoiceReady(this)
                            : AsrModelStore.isReady(this);
                    if (!ready) {
                        ModelDownloadUi.showChoice(this, adv, () -> refreshEngineState(engineState[0]));
                    }
                });
        TextView engHint = new TextView(this);
        engHint.setText(RecitePrefs.LABEL_BASIC + "（" + RecitePrefs.SIZE_BASIC + "）跟随快；"
                + RecitePrefs.LABEL_ADVANCED + "（" + RecitePrefs.SIZE_ADVANCED + "）准得多。"
                + "两个都下载时，另一个会复核每一句。");
        engHint.setTextSize(12);
        engHint.setTextColor(getColor(R.color.muted));
        engHint.setPadding(dp(2), dp(2), 0, dp(2));
        root.addView(engHint);
        LinearLayout rowEngState = rowLine();
        TextView labEngState = new TextView(this);
        labEngState.setText("模型状态");
        labEngState.setTextSize(13);
        labEngState.setTextColor(getColor(R.color.muted));
        labEngState.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        rowEngState.addView(labEngState);
        engineState[0] = new TextView(this);
        engineState[0].setTextSize(13);
        engineState[0].setTextColor(getColor(R.color.accent));
        rowEngState.addView(engineState[0]);
        rowEngState.setOnClickListener(v -> {
            boolean adv = RecitePrefs.isAdvanced(this);
            boolean ready = adv ? AsrModelStore.isSenseVoiceReady(this)
                    : AsrModelStore.isReady(this);
            if (!ready) {
                ModelDownloadUi.showChoice(this, adv,
                        () -> refreshEngineState(engineState[0]));
            } else if (!adv && !AsrModelStore.isSenseVoiceReady(this)) {
                // 基础版已就绪、高级版未下载：保留日后自取高级版的入口
                // （对话框含「下载高级版」；拒绝过也不是永久封死）
                ModelDownloadUi.showChoice(this, true,
                        () -> refreshEngineState(engineState[0]));
            }
        });
        root.addView(rowEngState);
        refreshEngineState(engineState[0]);

        addDivider(root);

        // ---------- 应用更新组（v1.22.0） ----------
        addGroupTitle(root, "应用更新");
        LinearLayout rowCheck = rowLine();
        TextView labCheck = rowLabel("检查更新");
        labCheck.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        rowCheck.addView(labCheck);
        TextView checkVal = new TextView(this);
        checkVal.setText("v" + BuildInfo.VERSION_NAME + " · " + BuildInfo.GIT_SHORT + " · 检查 ›");
        checkVal.setTextSize(14);
        checkVal.setTextColor(getColor(R.color.accent));
        rowCheck.addView(checkVal);
        rowCheck.setOnClickListener(v -> AppUpdater.manualCheck(this));
        root.addView(rowCheck);
        addSegRow(root, "仅 Wi-Fi 下载更新", new String[]{"开", "关"},
                AppUpdater.isWifiOnly(this) ? 0 : 1,
                idx -> AppUpdater.setWifiOnly(this, idx == 0));
        addSegRow(root, "自动检查更新", new String[]{"开", "关"},
                AppUpdater.isAutoCheck(this) ? 0 : 1,
                idx -> AppUpdater.setAutoCheck(this, idx == 0));
        addSegRow(root, "自动下载更新", new String[]{"开", "关"},
                AppUpdater.isAutoDownload(this) ? 0 : 1,
                idx -> AppUpdater.setAutoDownload(this, idx == 0));

        addDivider(root);

        // ---------- AI 记遍数组（v1.39.0） ----------
        addGroupTitle(root, "AI 记遍数");
        TextView aiHint = new TextView(this);
        aiHint.setText("首页和篇目页右下角的朱砂圈点钮：点开说一句读了什么，解析成遍数、"
                + "你确认了才记账。解析经云端进行，钥匙（OpenRouter key）只在云端、"
                + "不在手机里；这里只适合记诵读遍数，别说敏感私事。");
        aiHint.setTextSize(13);
        aiHint.setTextColor(getColor(R.color.muted));
        aiHint.setPadding(0, dp(2), 0, dp(2));
        root.addView(aiHint);
        addSegRow(root, "AI 记遍数", new String[]{"开", "关"},
                AiChatPanel.enabled(this) ? 0 : 1,
                idx -> getSharedPreferences("reader_prefs", MODE_PRIVATE).edit()
                        .putBoolean(AiChatPanel.KEY_ENABLED, idx == 0).apply());
        // 建议消息隐私开关（v1.43.0，用户 2026-12-05 批准设立）：默认关——
        // 关时在线预测只发阅读记录，聊天记录一字不外发；开时才一并发送
        addSegRow(root, "在线预测用聊天记录", new String[]{"开", "关"},
                AiSuggestStore.useChat(this) ? 0 : 1,
                idx -> AiSuggestStore.setUseChat(this, idx == 0));
        TextView sugHint = new TextView(this);
        sugHint.setText("打开后，近几天的聊天记录会随阅读记录一起发给云端 AI，"
                + "帮它猜你今天会说什么；关着时只发阅读记录，聊天记录不出手机");
        sugHint.setTextSize(13);
        sugHint.setTextColor(getColor(R.color.muted));
        sugHint.setPadding(0, dp(2), 0, dp(2));
        root.addView(sugHint);
        addSegRow(root, "界面大小", UiScale.LABELS, UiScale.index(this), idx -> {
            UiScale.set(this, idx);
            recreate();
        });
        // 导入文章用哪种声音读（v1.53.0）：默认系统朗读
        addSegRow(root, "导入文章朗读", new String[]{"系统", "本地模型"},
                ReadAloudChoice.useLocal(this) ? 1 : 0,
                idx -> ReadAloudChoice.setUseLocal(this, idx == 1));
        TextView readHint = new TextView(this);
        readHint.setText("系统朗读点了就读、倍速顺；本地模型声音更自然，但点句后要等。下次点播放起生效");
        readHint.setTextSize(13);
        readHint.setTextColor(getColor(R.color.muted));
        readHint.setPadding(0, dp(2), 0, dp(2));
        root.addView(readHint);
        // 本地语音（v1.45.0）：AI 回复的本地朗读——下载/删除/音色都在这一行进；
        // 普通设置行不出现模型真名（界面口径，与识读组一致）
        LinearLayout rowTts = rowLine();
        TextView labTts = rowLabel("本地语音");
        labTts.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        rowTts.addView(labTts);
        ttsStateView = new TextView(this);
        ttsStateView.setTextSize(14);
        ttsStateView.setTextColor(getColor(R.color.muted));
        rowTts.addView(ttsStateView);
        rowTts.setOnClickListener(v -> TtsModelUi.show(this, this::refreshTtsState));
        root.addView(rowTts);
        TextView ttsHint = new TextView(this);
        ttsHint.setText("点开 AI 回复的播放钮时用它朗读：离线、中英混读；"
                + "没下载时先用系统朗读顶替");
        ttsHint.setTextSize(13);
        ttsHint.setTextColor(getColor(R.color.muted));
        ttsHint.setPadding(0, dp(2), 0, dp(2));
        root.addView(ttsHint);
        refreshTtsState();
        LinearLayout rowAiClear = rowLine();
        TextView labAiClear = rowLabel("清空 AI 记录");
        labAiClear.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        rowAiClear.addView(labAiClear);
        TextView aiClearGo = new TextView(this);
        aiClearGo.setText("清 ›");
        aiClearGo.setTextSize(14);
        aiClearGo.setTextColor(getColor(R.color.accent));
        rowAiClear.addView(aiClearGo);
        rowAiClear.setOnClickListener(v -> {
            AiChatPanel.clearLocalData(this);
            Toast.makeText(this, "AI 对话、草稿与建议记录已清空（账本没动）", Toast.LENGTH_SHORT).show();
        });
        root.addView(rowAiClear);

        addDivider(root);

        // ---------- 关于组（v1.18.0：更新日志常驻入口＋版本显示） ----------
        addGroupTitle(root, "关于");
        LinearLayout rowVer = rowLine();
        TextView labVer = rowLabel("版本");
        labVer.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        rowVer.addView(labVer);
        TextView verVal = new TextView(this);
        verVal.setText("v" + BuildInfo.VERSION_NAME + " · " + BuildInfo.GIT_SHORT);
        verVal.setTextSize(14);
        verVal.setTextColor(getColor(R.color.muted));
        rowVer.addView(verVal);
        root.addView(rowVer);
        LinearLayout rowLog = rowLine();
        TextView labLog = rowLabel("更新日志");
        labLog.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        rowLog.addView(labLog);
        TextView logGo = new TextView(this);
        logGo.setText("看 ›");
        logGo.setTextSize(14);
        logGo.setTextColor(getColor(R.color.accent));
        rowLog.addView(logGo);
        rowLog.setOnClickListener(v -> WhatsNew.show(this));
        root.addView(rowLog);
        // 匿名使用人数统计（v1.48.0，用户 2026-12-06 批准）：默认开，关掉即不再发送
        addSegRow(root, "匿名统计使用人数", new String[]{"开", "关"},
                UsageReporter.isEnabled(this) ? 0 : 1,
                idx -> UsageReporter.setEnabled(this, idx == 0));
        TextView usageHint = new TextView(this);
        usageHint.setText("每天第一次打开时，向作者的云端发一个随机编号和版本号，"
                + "只用来知道大概有多少人在用；不含姓名、手机信息、遍数和读了什么");
        usageHint.setTextSize(13);
        usageHint.setTextColor(getColor(R.color.muted));
        usageHint.setPadding(0, dp(2), 0, dp(2));
        root.addView(usageHint);
        // v1.46.1：播放监测诊断（Bug 乙）——章监测为什么没记上，看本机流水尾部
        LinearLayout rowDiag = rowLine();
        TextView labDiag = rowLabel("播放监测诊断");
        labDiag.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        rowDiag.addView(labDiag);
        TextView diagGo = new TextView(this);
        diagGo.setText("看 ›");
        diagGo.setTextSize(14);
        diagGo.setTextColor(getColor(R.color.accent));
        rowDiag.addView(diagGo);
        rowDiag.setOnClickListener(v -> showPassDiag());
        root.addView(rowDiag);

        addDivider(root);

        TextView back = new TextView(this);
        back.setText("← 返回");
        back.setTextSize(15);
        back.setTextColor(getColor(R.color.accent));
        back.setPadding(0, dp(20), 0, 0);
        back.setOnClickListener(v -> finish());
        root.addView(back);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshPermRow(); // 可能刚从系统授权页回来
        refreshVoiceRow(); // 可能刚在选声页改过声音
        // v1.20.1：识读模型下载中回到设置页，状态行继续转进度
        enginePollHandler.removeCallbacks(enginePoll);
        enginePoll.run();
        // v1.45.0：本地语音下载中同理
        enginePollHandler.removeCallbacks(ttsPoll);
        ttsPoll.run();
    }

    @Override
    protected void onPause() {
        enginePollHandler.removeCallbacks(enginePoll);
        enginePollHandler.removeCallbacks(ttsPoll);
        super.onPause();
    }

    /** v1.46.1：播放监测诊断——本机流水尾部只读查看（不上传、不外发）。 */
    private void showPassDiag() {
        String text = PassDiagLog.tail(this, 6000);
        if (text.length() == 0) text = "（暂无记录：还没装载过带内容包的曲目）";
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(11);
        tv.setTextColor(getColor(R.color.ink));
        tv.setPadding(dp(16), dp(12), dp(16), dp(12));
        tv.setTextIsSelectable(true);
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle("播放监测诊断（最近记录）")
                .setView(sv)
                .setPositiveButton("关", null)
                .show();
    }

    /** v1.18.0 识读模型状态行：当前引擎已下载／去下载
     *  v1.20.1：有下载在跑时同步显示进度（与下载对话框同一份状态）
     *  v1.20.4：刷新时一并按当前偏好回刷引擎分段控件（对话框里选了「只用
     *  基础版」出口切回基础版时，控件须与持久化偏好一致） */
    private TextView engineStateView;
    private TextView ttsStateView;
    private TextView[] engineChips;
    private final Runnable ttsPoll = new Runnable() {
        @Override
        public void run() {
            refreshTtsState();
            if (TtsModelStore.isDownloading()) {
                enginePollHandler.postDelayed(this, 700);
            }
        }
    };

    /** 本地语音状态行（v1.45.0）：未下载／下载中／已下载＋当前音色 */
    private void refreshTtsState() {
        TextView tv = ttsStateView;
        if (tv == null) return;
        if (TtsModelStore.isDownloading()) {
            TtsModelStore.DlState s = TtsModelStore.active;
            int pct = s != null && s.total > 0 ? (int) (s.done * 100 / s.total) : 0;
            tv.setText("下载中 · " + pct + "% ›");
            return;
        }
        if (TtsModelStore.isReady(this)) {
            tv.setText("已下载 · " + KokoroVoices.displayLabel(TtsModelStore.voiceSid(this)) + " ›");
        } else if (TtsModelStore.presentBytes(this) > 0) {
            tv.setText("未下完 · 继续下载 ›");
        } else {
            tv.setText("未下载（约 " + TtsModelUi.fmtBytes(TtsModelStore.TOTAL_BYTES) + "）· 去下载 ›");
        }
    }
    private final android.os.Handler enginePollHandler = new android.os.Handler();
    private final Runnable enginePoll = new Runnable() {
        @Override
        public void run() {
            refreshEngineState(engineStateView);
            if (AsrModelStore.isDownloading()) {
                enginePollHandler.postDelayed(this, 700);
            }
        }
    };

    private void refreshEngineState(TextView tv) {
        if (tv == null) return;
        engineStateView = tv;
        if (engineChips != null) {
            styleChips(engineChips, RecitePrefs.isAdvanced(this) ? 1 : 0);
        }
        if (AsrModelStore.isDownloading()) {
            AsrModelStore.DlState s = AsrModelStore.active;
            int pct = s != null && s.total > 0 ? (int) (s.done * 100 / s.total) : 0;
            tv.setText("下载中 · " + pct + "% ›");
            return;
        }
        boolean adv = RecitePrefs.isAdvanced(this);
        boolean ready = adv ? AsrModelStore.isSenseVoiceReady(this)
                : AsrModelStore.isReady(this);
        boolean other = adv ? AsrModelStore.isReady(this)
                : AsrModelStore.isSenseVoiceReady(this);
        if (!ready) {
            tv.setText("未下载 · 去下载 ›");
        } else if (other) {
            tv.setText("已下载（双引擎）");
        } else if (!adv) {
            // 基础版在用、高级版未下载：点行可日后自取高级版
            tv.setText("已下载 · 高级版未下载 ›");
        } else {
            tv.setText("已下载");
        }
    }

    /** v1.20.0 朗读声音一行（按书）：左标签（组内首行带「朗读声音」，续行留空
     *  对齐）、当前所选、右侧书名入口；点整行进该书选声页。返回该行的值视图 */
    private TextView buildVoiceRow(LinearLayout root, final String bookId,
                                   String goText, boolean withLabel) {
        LinearLayout rowVoice = rowLine();
        TextView labVoice = rowLabel(withLabel ? "朗读声音" : "");
        labVoice.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        rowVoice.addView(labVoice);
        TextView val = new TextView(this);
        val.setTextSize(14);
        val.setTextColor(getColor(R.color.muted));
        rowVoice.addView(val);
        TextView voiceGo = new TextView(this);
        voiceGo.setText(goText);
        voiceGo.setTextSize(14);
        voiceGo.setTextColor(getColor(R.color.accent));
        voiceGo.setPadding(dp(10), 0, 0, 0);
        rowVoice.addView(voiceGo);
        rowVoice.setOnClickListener(v ->
                startActivity(VoiceChoiceActivity.forSettings(this, bookId)));
        root.addView(rowVoice);
        return val;
    }

    /** v1.17.0 朗读声音行：显示各双声音书当前所选（未选过时明说） */
    private void refreshVoiceRow() {
        if (voiceValue != null) {
            String v = VoicePref.getVoice(this, "daxue");
            voiceValue.setText(v == null ? "未选择" : VoicePref.voiceName(v));
        }
        if (voiceValueZy != null) {
            String v = VoicePref.getVoice(this, "zhongyong");
            voiceValueZy.setText(v == null ? "未选择" : VoicePref.voiceName(v));
        }
    }

    private void refreshPermRow() {
        if (permStatus == null) return;
        boolean ok = OverlayController.canDraw(this);
        permStatus.setText(ok ? "已授权" : "未授权");
        permStatus.setTextColor(getColor(ok ? R.color.muted : R.color.accent));
        permButton.setVisibility(ok ? View.GONE : View.VISIBLE);
    }

    /** 去授权：与 MainActivity 既有写法一致（带包名直达，失败回退总页） */
    private void openOverlayPermission() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
            } catch (Exception ignored) {
            }
        }
    }

    /** 拉起服务显示悬浮件（与 MainActivity.ensureOverlayService 同口径） */
    private void ensureOverlayService() {
        Intent i = new Intent(this, PlayerService.class)
                .setAction(PlayerService.ACTION_REFRESH_OVERLAY);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i);
        else startService(i);
    }

    /** 摘窗：服务没在跑就没什么可摘（下次它起来时 tryShow 也会按 showWanted 不挂） */
    private void hideOverlayService() {
        if (PlayerService.instance == null) return;
        Intent i = new Intent(this, PlayerService.class)
                .setAction(PlayerService.ACTION_HIDE_OVERLAY);
        startService(i);
    }

    // ---------- 单曲循环（真源在 PlayerService，持久化沿用 reader_prefs/loop） ----------

    // v1.46.0：循环读写收归 LoopSettings（首页、阅读页、篇目页、本页同一入口）
    private boolean loopSingleNow() {
        return LoopSettings.loopOn(this);
    }

    private void setLoopSingle(boolean on) {
        LoopSettings.setLoopOn(this, on);
    }

    /** 多选钮样式（与 styleChips 同一套视觉：朱砂填充＝已勾选，描边＝未勾选） */
    private void styleMultiChip(TextView chip, boolean sel) {
        float density = getResources().getDisplayMetrics().density;
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(999 * density);
        if (sel) {
            g.setColor(getColor(R.color.accent));
            chip.setTextColor(0xFFFFFFFF);
            chip.setTypeface(null, Typeface.BOLD);
        } else {
            g.setColor(0x00000000);
            g.setStroke(Math.max(1, (int) density), getColor(R.color.border));
            chip.setTextColor(getColor(R.color.ink));
            chip.setTypeface(null, Typeface.NORMAL);
        }
        chip.setBackground(g);
    }

    // ---------- 跟读分段（真源在 PlayerService/follow_prefs，与阅读页同口径） ----------

    private int chunkCharsNow() {
        PlayerService svc = PlayerService.instance;
        if (svc != null) return svc.followChunkChars;
        return followPrefs.getInt("chunkChars", 15);
    }

    private void setChunkChars(int v) {
        PlayerService svc = PlayerService.instance;
        if (svc != null) svc.setFollowChunkChars(v); // 服务内部同步写 follow_prefs
        else followPrefs.edit().putInt("chunkChars", v).apply();
    }

    // ---------- 通用小控件 ----------

    private interface OnPick {
        void pick(int idx);
    }

    private void addGroupTitle(LinearLayout root, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(getColor(R.color.ink));
        t.setPadding(0, dp(14), 0, dp(2));
        root.addView(t);
    }

    private LinearLayout rowLine() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(7), 0, dp(7));
        return row;
    }

    private TextView rowLabel(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(15);
        t.setTextColor(getColor(R.color.ink));
        t.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return t;
    }

    /** 一行「标签＋分段钮」：标签占剩余宽，右侧是一排小钮，当前项朱砂填充 */
    private TextView[] addSegRow(LinearLayout root, String label, String[] options,
                                 int selected, OnPick onPick) {
        LinearLayout row = rowLine();
        TextView lab = rowLabel(label);
        lab.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(lab);
        final TextView[] chips = new TextView[options.length];
        for (int i = 0; i < options.length; i++) {
            final int idx = i;
            TextView chip = new TextView(this);
            chip.setText(options[i]);
            chip.setTextSize(13);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(12), dp(6), dp(12), dp(6));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(6);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                styleChips(chips, idx);
                onPick.pick(idx);
            });
            chips[i] = chip;
            row.addView(chip);
        }
        styleChips(chips, selected);
        root.addView(row);
        return chips;
    }

    private void styleChips(TextView[] chips, int selected) {
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < chips.length; i++) {
            boolean sel = i == selected;
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(999 * density);
            if (sel) {
                g.setColor(getColor(R.color.accent));
                chips[i].setTextColor(0xFFFFFFFF);
                chips[i].setTypeface(null, Typeface.BOLD);
            } else {
                g.setColor(0x00000000);
                g.setStroke(Math.max(1, (int) density), getColor(R.color.border));
                chips[i].setTextColor(getColor(R.color.ink));
                chips[i].setTypeface(null, Typeface.NORMAL);
            }
            chips[i].setBackground(g);
        }
    }

    /** 一行「『X』按钮＋显示/隐藏状态钮」，状态写 reader_prefs 的显隐键（默认显示） */
    private void addShowRow(LinearLayout root, String btnName, String key) {
        addShowRow(root, btnName, key, false);
    }

    /** v1.46.0：inAaMenu＝该项已收进阅读页右上「Aa」菜单，文案改称菜单项 */
    private void addShowRow(LinearLayout root, String btnName, String key, boolean inAaMenu) {
        LinearLayout row = rowLine();
        TextView lab = new TextView(this);
        lab.setText(inAaMenu ? "「Aa」菜单里的「" + btnName + "」" : "「" + btnName + "」按钮");
        lab.setTextSize(13);
        lab.setTextColor(getColor(R.color.muted));
        lab.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(lab);
        final TextView pill = statePill(readerPrefs.getBoolean(key, true));
        pill.setOnClickListener(v -> {
            boolean next = !readerPrefs.getBoolean(key, true);
            readerPrefs.edit().putBoolean(key, next).apply();
            styleStatePill(pill, next);
        });
        row.addView(pill);
        root.addView(row);
    }

    /** 状态钮：不写开/关——朱砂实心白字＝显示，灰描边灰字＝隐藏 */
    private TextView statePill(boolean on) {
        TextView t = new TextView(this);
        t.setTextSize(13);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(14), dp(6), dp(14), dp(6));
        styleStatePill(t, on);
        return t;
    }

    private void styleStatePill(TextView t, boolean on) {
        float density = getResources().getDisplayMetrics().density;
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(999 * density);
        if (on) {
            g.setColor(getColor(R.color.accent));
            t.setTextColor(0xFFFFFFFF);
            t.setTypeface(null, Typeface.BOLD);
            t.setText("显示");
        } else {
            g.setColor(0x00000000);
            g.setStroke(Math.max(1, (int) density), getColor(R.color.border));
            t.setTextColor(getColor(R.color.muted));
            t.setTypeface(null, Typeface.NORMAL);
            t.setText("隐藏");
        }
        t.setBackground(g);
    }

    private void addDivider(LinearLayout root) {
        View div = new View(this);
        div.setBackgroundColor(getColor(R.color.border));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lp.topMargin = dp(10);
        div.setLayoutParams(lp);
        root.addView(div);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
