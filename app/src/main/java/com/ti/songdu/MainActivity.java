package com.ti.songdu;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ClipDescription;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.InputType;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;

import com.ti.songdu.recite.ReciteStatsV2;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity implements PlayerService.Listener {

    private static final String[] WEEKDAYS = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};
    // v1.33.0：倍速口径收口至 SpeedControl＋SpeedPanelView（与阅读页共用），
    // 本类旧 SPEEDS/SPEED_LABELS 双份常量已删，勿再本地另存一份

    private Store store;

    /** v1.14.0：书库页「我愿意自己上传」回跳标记——带此 extra 回到主页时打开本地导入弹窗 */
    public static final String EXTRA_OPEN_ADD = "open_add_dialog";

    private TextView tvDate, tvEmpty;
    // v1.39.0 AI 记遍数：悬浮钮＋对话层（篇目页同挂一份，阅读页不放）
    private AiChatPanel aiPanel;
    private ImageView fabAi;
    private TextView nowTitle, nowPos, nowDur, btnBarToggle, nowLoop;
    /** v1.46.1：播放卡上的章监测状态行与手动记遍兜底钮（Bug 乙可观测性） */
    private TextView txtMonitorState, btnManualFinish;
    /** v1.11.0 播放器栏「悬浮字幕」钮（状态靠样式，见 refreshOverlayBtn） */
    private TextView btnOverlaySub;
    /** UI 简化 v1.46.0：播放器上的倍速数字，点它展开/收起倍速面板（speedRow） */
    private TextView btnSpeed;
    private SeekBar playerSeek;
    /** 用户正在拖播放条时置真，期间 ticker 的进度刷新不许覆盖拖动位置 */
    private boolean userSeeking = false;
    /** 哪些卡片展开了今日遍数 −/＋ 步进器（按音频 id，列表重建后保持展开） */
    private final Set<String> expandedSteppers = new HashSet<>();
    private LinearLayout speedRow, dayList, listContainer;
    private GridLayout calGrid;
    private TextView calMonthTitle, calMonthTotal;
    private View pagePlay;
    /** v1.21.0 底部三栏改定案：0 听读 / 1 复习 / 2 阅读计划（原历史记录整块迁入计划页作诵读日历） */
    private ScrollView pagePlan;
    private LinearLayout planContainer, todayPlanBand;
    private Button navPlay, navPlan;
    private android.webkit.WebView pageReview;
    private View pageReviewWrap;
    private TextView tabBtnNotes, tabBtnWeak;
    /** v1.23.0 复习页双页签：false=笔记 / true=待熟。落回上次页签（ui_prefs/review_tab）；
     *  识读流程结束跳来时 reviewForceWeak 强制待熟一次，不覆盖持久化记忆 */
    private boolean reviewForceWeak = false;
    /** v1.23.0：带此 extra 回到主页时打开复习页并强制落「待熟」 */
    public static final String EXTRA_OPEN_REVIEW_WEAK = "open_review_weak";
    private Button navReview;
    private int curPage = 0;
    private SpeedPanelView speedPanel;
    /** v1.33.0 倍速面板落地口：定版走服务 setSpeed（含内部重启的干净改速）或
     *  服务不在时直写 Store；拖动预览走 applySpeedLive。定版后 refreshAll
     *  让卡片时长与播放条时长当下按新倍速重渲（承 v1.12.0 口径） */
    private final SpeedPanelView.Applier speedApplier = new SpeedPanelView.Applier() {
        @Override
        public void commitSpeed(float v) {
            if (PlayerService.instance != null) {
                PlayerService.instance.setSpeed(v);
            } else {
                store.speed = v;
                store.saveSettings();
            }
            refreshAll();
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
    private final Map<String, View> cardViews = new HashMap<>();
    /** v1.5 分组：已展开的组名集合（持久化在 SharedPreferences；不在集合里＝折叠，默认折叠） */
    private final Set<String> expandedGroups = new HashSet<>();
    /** 组名 → 组头行视图（拖动重排时按 store.tracks 顺序重排子视图用） */
    private final Map<String, View> groupHeaderViews = new HashMap<>();
    /** 组名 → 当前可见的组内行（篇行＋可能的提示行，按显示顺序；重排子视图用） */
    private final Map<String, java.util.List<View>> groupRowViews = new HashMap<>();
    /** v1.38.0 单轨分章书（大学/中庸）：已展开的 bookId 集合（持久化 ui_prefs/expandedBooks） */
    private final Set<String> expandedBooks = new HashSet<>();
    /** v1.38.0 单轨分章书：轨 id → 当前可见的节行（＋可能的提示行；重排子视图用） */
    private final Map<String, java.util.List<View>> bookRowViews = new HashMap<>();
    /** v1.14.1：拖拽中已投递待执行的视图重排（合并多次 ENTERED 只排一次，见 postRebuildChildOrder） */
    private boolean dragRebuildPosted = false;
    private boolean showingCalendar = false;

    // 文件选择用经典 startActivityForResult（零第三方依赖）
    private static final int REQ_PICK = 1007;
    private static final int REQ_PICK_SRT_S = 1008;
    private static final int REQ_PICK_SRT_T = 1009;

    // v1.10.0 悬浮控件权限指引：进程内至多弹一次（冷启动口径）；pendingOverlayGrant
    // 标记「正从本页跳去系统设置授权」，onResume 回来时据此立即拉起悬浮件
    private static boolean overlayHintShownThisProcess = false;
    private boolean pendingOverlayGrant = false;

    // v1.8.2「添加书籍」弹窗的待选文件（选完点「添加」才真正导入）
    private Uri pendingAudioUri, pendingSrtSUri, pendingSrtTUri;
    private String pendingAudioName, pendingSrtSName, pendingSrtTName;
    private TextView lblAudioFile, lblSrtSFile, lblSrtTFile;
    private Button btnConfirmAdd;
    private Dialog addBookDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        store = Store.get(this);
        store.installPresetsIfNeeded(); // v1.3：首次启动释放两个预置完整版音频（只做一次）
        store.migrateBookstoreIfNeeded(); // v1.14.0：老用户的中庸/论语预置副本原地转为「已下载的书」（只做一次）
        PassCounter.get(this).mergeClassicHistory(); // 经典书旧曲目账并入分章账（只做一次）
        // v1.14.0：从书库页「我愿意自己上传」回跳时直接打开本地导入弹窗
        if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_OPEN_ADD, false)) {
            getIntent().removeExtra(EXTRA_OPEN_ADD);
            showAddBookDialog();
        }

        tvDate = findViewById(R.id.tvDate);
        tvEmpty = findViewById(R.id.tvEmpty);
        nowTitle = findViewById(R.id.nowTitle);
        nowPos = findViewById(R.id.nowPos);
        nowDur = findViewById(R.id.nowDur);
        btnBarToggle = findViewById(R.id.btnBarToggle);
        nowLoop = findViewById(R.id.nowLoop);
        playerSeek = findViewById(R.id.playerSeek);
        txtMonitorState = findViewById(R.id.txtMonitorState);
        btnManualFinish = findViewById(R.id.btnManualFinish);
        btnManualFinish.setOnClickListener(v -> {
            // v1.46.1：监测没在工作时的兜底——落点由服务判定（章能定位才显示
            // 此钮），落账走 PassCounter 唯一入口，与阅读页「已读到末尾」同口径
            PlayerService svc = PlayerService.instance;
            if (svc == null || svc.current == null) return;
            String bid = svc.manualFinishBookId();
            int ch = svc.manualFinishChapter();
            if (bid == null || ch < 0) return;
            PassCounter.get(this).recordManualFinish(svc.current, bid, ch);
            Toast.makeText(this, "已记一遍", Toast.LENGTH_SHORT).show();
            refreshAll();
        });
        speedRow = findViewById(R.id.speedRow);
        dayList = findViewById(R.id.dayList);
        listContainer = findViewById(R.id.listContainer);
        calGrid = findViewById(R.id.calGrid);
        calMonthTitle = findViewById(R.id.calMonthTitle);
        calMonthTotal = findViewById(R.id.calMonthTotal);
        pagePlay = findViewById(R.id.pagePlay);
        pagePlan = findViewById(R.id.pagePlan);
        planContainer = findViewById(R.id.planContainer);
        todayPlanBand = findViewById(R.id.todayPlanBand);
        navPlay = findViewById(R.id.navPlay);
        navPlan = findViewById(R.id.navPlan);
        pageReview = findViewById(R.id.pageReview);
        pageReviewWrap = findViewById(R.id.pageReviewWrap);
        tabBtnNotes = findViewById(R.id.tabBtnNotes);
        tabBtnWeak = findViewById(R.id.tabBtnWeak);
        navReview = findViewById(R.id.navReview);
        pageReview.getSettings().setJavaScriptEnabled(true);
        pageReview.addJavascriptInterface(new ReviewBridge(), "Bridge");
        tabBtnNotes.setOnClickListener(v -> setReviewTab(false));
        tabBtnWeak.setOnClickListener(v -> setReviewTab(true));
        if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_OPEN_REVIEW_WEAK, false)) {
            getIntent().removeExtra(EXTRA_OPEN_REVIEW_WEAK);
            reviewForceWeak = true;
            postShowReviewWeak();
        }

        expandedGroups.addAll(getSharedPreferences("ui_prefs", MODE_PRIVATE)
                .getStringSet("expandedGroups", new HashSet<>()));
        expandedBooks.addAll(getSharedPreferences("ui_prefs", MODE_PRIVATE)
                .getStringSet("expandedBooks", new HashSet<>()));

        LocalDate today = LocalDate.now();
        tvDate.setText(String.format("%d年%d月%d日 · %s",
                today.getYear(), today.getMonthValue(), today.getDayOfMonth(),
                WEEKDAYS[today.getDayOfWeek().getValue() - 1]));

        // v1.14.0：「添加书籍」改开书库页（线上目录下载＋自传入口）；本地导入弹窗由书库页回调用
        WhatsNew.maybeShowOnLaunch(this); // v1.18.0 新版首次打开弹更新日志
        AppUpdater.maybeAutoCheck(this); // v1.22.0 应用内更新自检（24h 节流、失败静默）
        UsageReporter.maybeReport(this); // v1.48.0 匿名使用人数心跳（每天一次、失败静默、设置可关）

        findViewById(R.id.btnAdd).setOnClickListener(
                v -> startActivity(new Intent(this, BookstoreActivity.class)));
        // UI 简化 v1.46.0：帮助／设置／复制群消息收进「⋯」菜单（入口与去向不变）
        findViewById(R.id.btnMore).setOnClickListener(this::showMoreMenu);
        btnSpeed = findViewById(R.id.btnSpeed);
        btnSpeed.setOnClickListener(v -> toggleSpeedRow());
        btnOverlaySub = findViewById(R.id.btnOverlaySub);
        btnOverlaySub.setOnClickListener(v -> toggleOverlayWanted());
        refreshOverlayBtn();

        // v1.39.0 AI 记遍数挂载：悬浮钮浮在迷你播放条上方，播放条高度变化时跟随让位
        aiPanel = new AiChatPanel(this, null, this::refreshAll);
        fabAi = findViewById(R.id.fabAiChat);
        aiPanel.bindFab(fabAi);
        findViewById(R.id.playerBar).addOnLayoutChangeListener(
                (v, l, t, r, b, ol, ot, orr, ob) -> placeAiFab());
        placeAiFab();

        speedPanel = new SpeedPanelView(this, store, speedApplier);
        speedRow.addView(speedPanel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 播放条进度可拖动：拖动时只更新时间显示，松手才 seek（并同步当前卡片进度）
        playerSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onStartTrackingTouch(SeekBar sb) {
                userSeeking = true;
            }

            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (!fromUser) return;
                PlayerService svc = PlayerService.instance;
                if (svc != null && svc.current != null && svc.effDurationMs() > 0) {
                    nowPos.setText(Store.fmtTimeAt(svc.effDurationMs() * progress / 1000, svc.playingSpeed()));
                }
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                userSeeking = false;
                PlayerService svc = PlayerService.instance;
                if (svc != null && svc.current != null && svc.effDurationMs() > 0) {
                    long target = svc.effDurationMs() * sb.getProgress() / 1000;
                    Intent i = new Intent(MainActivity.this, PlayerService.class)
                            .setAction(PlayerService.ACTION_SEEK_TO)
                            .putExtra(PlayerService.EXTRA_SEEK_POS, target);
                    startService(i);
                }
            }
        });

        // 播放条「进入阅读界面」把手：点按与上滑都打开当前播放音频的阅读页，
        // 判定走纯逻辑类 HandleGesture；与卡片/篇行上的「阅读」钮最终都汇到
        // openReader（同一函数、同一参数），落点与跟随口径完全一致。
        // 手势在检测器里消费掉，不叠加 click——避免打开两次阅读页，也避免
        // 冒泡到播放条本体的播放/暂停点击。onDown 回 true 是手势检测器的
        // 既定要求：不回 true，后续的 fling 可能根本不送达。
        // （沿革：把手原为「上拉展开字幕」，字幕展开层早已取消；v1.14.1 曾摘除
        //   上滑手势只留点按；v1.20.6 按用户批准方案文案改「进入阅读界面」、
        //   点按与上滑并回同一入口，此处再无旧展开层残留。）
        View expandHandle = findViewById(R.id.btnExpandReader);
        final android.view.GestureDetector gd = new android.view.GestureDetector(this,
                new android.view.GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDown(android.view.MotionEvent e) {
                        return true;
                    }

                    @Override
                    public boolean onSingleTapUp(android.view.MotionEvent e) {
                        if (HandleGesture.onTap() == HandleGesture.Action.OPEN_READER) {
                            openReaderForCurrent();
                        }
                        return true;
                    }

                    @Override
                    public boolean onFling(android.view.MotionEvent e1, android.view.MotionEvent e2,
                                           float velocityX, float velocityY) {
                        if (e1 == null || e2 == null) return false;
                        HandleGesture.Action a = HandleGesture.onFling(
                                e2.getX() - e1.getX(), e2.getY() - e1.getY(),
                                velocityX, velocityY);
                        if (a == HandleGesture.Action.OPEN_READER) {
                            openReaderForCurrent();
                            return true;
                        }
                        return false;
                    }
                });
        expandHandle.setOnTouchListener((v, ev) -> gd.onTouchEvent(ev));

        View.OnClickListener toggleClick = v -> {
            if (PlayerService.instance != null && PlayerService.instance.current != null) {
                sendService(PlayerService.ACTION_TOGGLE, null);
            }
        };
        btnBarToggle.setOnClickListener(toggleClick);
        // v1.20.7 起播放条上的循环钮就是开关本人；UI 简化 v1.46.0 改三态钮
        // （关→整书→单章），读写一律经 LoopSettings（与阅读页、篇目页同一入口）
        nowLoop.setOnClickListener(v -> {
            LoopMode m = LoopSettings.cycle(this);
            refreshPlayerBar();
            Toast.makeText(this, m.toast(), Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.btnBack15).setOnClickListener(v -> sendSeekRel(-15000));
        findViewById(R.id.btnFwd15).setOnClickListener(v -> sendSeekRel(15000));

        // UI 简化 v1.46.0：播放卡空白处不再充当播放/暂停（原深色条整条可点，易误触）；
        // 播放/暂停只认中间的圆钮，篇名行点按/上滑进阅读页。
        navPlay.setOnClickListener(v -> showPage(0));
        navReview.setOnClickListener(v -> showPage(1));
        navPlan.setOnClickListener(v -> showPage(2));

        // Android 13+ 通知权限（前台服务媒体通知需要）
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 42);
        }

        showPage(0);
        restoreLastPositionScroll(); // v1.37.0 冷启动回到上次的书与篇
        if (savedInstanceState == null) notifyIfLastPositionStale(); // v1.40.0 失效明示
        // 上次听到章尾时进程被杀掉的那一遍，先补进账再画列表，打开就能看见
        PassCounter.get(this).settleSavedSession();
        refreshAll();

        // v1.11.0 悬浮字幕冷启动口径（状态在 overlay_prefs，与设置页/播放器钮同一份）：
        // 「打开软件时自动显示」＝自动 → 把显示意愿置真并拉起服务（手动藏过的这次
        // 也回来，沿用旧版每次冷启动重新出现的行为）；＝不自动 → 不拉起，用户手动
        // 点播放器「悬浮字幕」钮或去设置里打开。未授权且意愿为显示时给一次性指引。
        if (savedInstanceState == null) {
            if (OverlayController.autoShow(this)) {
                OverlayController.setShowWanted(this, true);
            }
            if (OverlayController.showWanted(this)) {
                if (OverlayController.canDraw(this)) {
                    ensureOverlayService();
                } else if (!overlayHintShownThisProcess) {
                    overlayHintShownThisProcess = true;
                    showOverlayPermissionHint();
                }
            }
        }
    }

    /** 「悬浮字幕」钮呈现：名字固定四字、不用开/关字样——朱砂填充白字＝显示中，
     *  灰描边灰字＝已隐藏（与设置页状态钮同一口径，只是底色在深色播放条上） */
    private void refreshOverlayBtn() {
        // UI 简化 v1.46.0：只留图标，亮起＝显示中（ToggleChip 统一口径）
        ToggleChip.apply(btnOverlaySub, OverlayController.showWanted(this));
    }

    /** UI 简化 v1.46.0：顶栏「⋯」菜单——帮助／设置／复制群消息（原三颗胶囊，去向不变） */
    private void showMoreMenu(View anchor) {
        android.widget.PopupMenu pm = new android.widget.PopupMenu(this, anchor);
        pm.getMenu().add(0, 1, 0, "帮助");
        pm.getMenu().add(0, 2, 1, "设置");
        pm.getMenu().add(0, 3, 2, "复制群消息");
        pm.getMenu().add(0, 4, 3, "我的文档"); // 导入阅读器第 3 步
        pm.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: startActivity(new Intent(this, HelpActivity.class)); return true;
                case 2: startActivity(new Intent(this, SettingsActivity.class)); return true;
                case 3: showCopyDialog(); return true;
                case 4: startActivity(new Intent(this, DocListActivity.class)); return true;
                default: return false;
            }
        });
        pm.show();
    }

    /** UI 简化 v1.46.0：倍速面板默认收起，点播放器上的倍速数字展开/收起 */
    private void toggleSpeedRow() {
        boolean show = speedRow.getVisibility() != View.VISIBLE;
        if (!show && speedPanel != null) speedPanel.collapse();
        speedRow.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show && speedPanel != null) speedPanel.refresh();
    }

    /** 点「悬浮字幕」钮：翻转显示意愿。显示→拉起服务（无权限走既有指引弹窗，
     *  其「去授权」回程在 onResume 处理）；隐藏→摘窗，本会话内 REFRESH 路径
     *  再拉服务时 tryShow 也按意愿为关不挂，不会自己回来 */
    private void toggleOverlayWanted() {
        boolean next = !OverlayController.showWanted(this);
        OverlayController.setShowWanted(this, next);
        refreshOverlayBtn();
        if (next) {
            if (OverlayController.canDraw(this)) {
                ensureOverlayService();
            } else {
                pendingOverlayGrant = false; // 由弹窗的「去授权」置真
                showOverlayPermissionHint();
            }
        } else if (PlayerService.instance != null) {
            startService(new Intent(this, PlayerService.class)
                    .setAction(PlayerService.ACTION_HIDE_OVERLAY));
        }
    }

    /** 拉起 PlayerService 并让它把悬浮件显示出来（服务已在跑时只是一次幂等 intent） */
    private void ensureOverlayService() {
        Intent i = new Intent(this, PlayerService.class)
                .setAction(PlayerService.ACTION_REFRESH_OVERLAY);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(i);
        } else {
            startService(i);
        }
    }

    /** 悬浮窗权限一次性指引（每次冷启动至多一次，可取消；去授权跳系统设置页） */
    private void showOverlayPermissionHint() {
        new AlertDialog.Builder(this)
                .setTitle("悬浮播放按钮")
                .setMessage("弦歌可以在屏幕侧边留一个半透明的半圆按钮：轻点播放/暂停，"
                        + "长按打开正在读的阅读页，在别的 App 上面也能用。\n\n"
                        + "这需要系统里的「显示在其他应用上层」权限，授权一次即可；"
                        + "不授权也不影响在 App 里正常使用。")
                .setNegativeButton("下次再说", null)
                .setPositiveButton("去授权", (d, w) -> {
                    pendingOverlayGrant = true;
                    try {
                        startActivity(new Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + getPackageName())));
                    } catch (Exception e) {
                        pendingOverlayGrant = false;
                        try {
                            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
                        } catch (Exception ignored) {
                        }
                    }
                })
                .show();
    }

    // ---------- 文件选择与添加 ----------
    private void openPicker() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("audio/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/*", "audio/mpeg"});
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(i, REQ_PICK);
    }

    private void openSrtPicker(int requestCode) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES,
                new String[]{"application/x-subrip", "text/plain", "text/x-subrip"});
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(i, requestCode);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_PICK) {
            takeReadPermission(uri);
            pendingAudioUri = uri;
            pendingAudioName = queryDisplayName(uri);
            updateAddDialog();
        } else if (requestCode == REQ_PICK_SRT_S || requestCode == REQ_PICK_SRT_T) {
            String name = queryDisplayName(uri);
            if (name == null || !name.toLowerCase(java.util.Locale.ROOT).endsWith(".srt")) {
                Toast.makeText(this, "这个文件不是字幕文件，请选以 .srt 结尾的字幕文件",
                        Toast.LENGTH_LONG).show();
                return;
            }
            takeReadPermission(uri);
            if (requestCode == REQ_PICK_SRT_S) {
                pendingSrtSUri = uri;
                pendingSrtSName = name;
            } else {
                pendingSrtTUri = uri;
                pendingSrtTName = name;
            }
            updateAddDialog();
        }
    }

    private void takeReadPermission(Uri uri) {
        try {
            getContentResolver().takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
        }
    }

    private Track addTrackFromUri(Uri uri) {
        takeReadPermission(uri);
        String fileName = queryDisplayName(uri);
        String title = deriveTitle(fileName, uri);
        long dur = queryDuration(uri);
        Track t = new Track(String.valueOf(System.currentTimeMillis()),
                uri.toString(), title,
                fileName != null && !fileName.isEmpty() ? fileName : title,
                dur, 0, 0);
        t = store.revive(t); // 同一个音频以前移掉过：接回旧记录
        store.tracks.add(t);
        store.saveTracks();
        refreshAll();
        return t;
    }

    // ---------- v1.8.2 添加书籍弹窗 ----------
    /**
     * 顶部「添加书籍」弹窗：三个选文件按钮（音频／简体字幕／繁体字幕）纵向排列，
     * 每行右侧显示已选文件名（未选显示「未选择」）；只有音频也能加（与旧行为一致），
     * 带字幕则把每个字幕 cue 建成一句、生成用户内容包，这本书就有文字可读。
     */
    private void showAddBookDialog() {
        pendingAudioUri = pendingSrtSUri = pendingSrtTUri = null;
        pendingAudioName = pendingSrtSName = pendingSrtTName = null;

        final Dialog dialog = new Dialog(this);
        addBookDialog = dialog;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18);
        root.setPadding(pad, pad, pad, dp(14));

        TextView title = new TextView(this);
        title.setText("添加书籍");
        title.setTextSize(19);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(getColor(R.color.ink));
        root.addView(title);

        lblAudioFile = addPickRow(root, "上传音频", v -> openPicker());
        lblSrtSFile = addPickRow(root, "上传简体字幕", v -> openSrtPicker(REQ_PICK_SRT_S));
        lblSrtTFile = addPickRow(root, "上传繁体字幕", v -> openSrtPicker(REQ_PICK_SRT_T));

        TextView note = new TextView(this);
        note.setText("只有音频也能加，可以先听；字幕齐了，文字才能跟着声音走。");
        note.setTextSize(12);
        note.setTextColor(getColor(R.color.muted));
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noteLp.topMargin = dp(12);
        note.setLayoutParams(noteLp);
        root.addView(note);

        Button btnHelp = pillButton("查看帮助", false);
        LinearLayout.LayoutParams helpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        helpLp.topMargin = dp(12);
        btnHelp.setLayoutParams(helpLp);
        btnHelp.setOnClickListener(v -> startActivity(
                new Intent(this, HelpActivity.class)
                        .putExtra(HelpActivity.EXTRA_ANCHOR, "add")));
        root.addView(btnHelp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(16);
        row.setLayoutParams(rowLp);
        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1));
        row.addView(spacer);
        Button btnCancel = pillButton("取消", false);
        btnCancel.setOnClickListener(v -> dialog.dismiss());
        row.addView(btnCancel);
        btnConfirmAdd = pillButton("添加", true);
        LinearLayout.LayoutParams addLp = (LinearLayout.LayoutParams) btnConfirmAdd.getLayoutParams();
        addLp.leftMargin = dp(10);
        btnConfirmAdd.setLayoutParams(addLp);
        btnConfirmAdd.setOnClickListener(v -> confirmAddBook());
        row.addView(btnConfirmAdd);
        root.addView(row);

        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> {
            if (addBookDialog == d) addBookDialog = null;
        });
        dialog.show();
        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawableResource(R.drawable.dialog_bg);
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            win.setLayout((int) (dm.widthPixels * 0.94), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        updateAddDialog();
    }

    /** 弹窗里的一行：左侧选文件按钮＋右侧文件名（未选显示「未选择」），返回文件名标签 */
    private TextView addPickRow(LinearLayout root, String btnText, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(12);
        row.setLayoutParams(rowLp);
        Button b = pillButton(btnText, false);
        b.setOnClickListener(click);
        row.addView(b);
        TextView name = new TextView(this);
        name.setText("未选择");
        name.setTextSize(13);
        name.setTextColor(getColor(R.color.muted));
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        nameLp.leftMargin = dp(10);
        name.setLayoutParams(nameLp);
        row.addView(name);
        root.addView(row);
        return name;
    }

    private void updateAddDialog() {
        if (lblAudioFile != null) {
            lblAudioFile.setText(pendingAudioName != null ? pendingAudioName : "未选择");
            lblSrtSFile.setText(pendingSrtSName != null ? pendingSrtSName : "未选择");
            lblSrtTFile.setText(pendingSrtTName != null ? pendingSrtTName : "未选择");
        }
        if (btnConfirmAdd != null) {
            boolean ok = pendingAudioUri != null;
            btnConfirmAdd.setEnabled(ok);
            btnConfirmAdd.setAlpha(ok ? 1.0f : 0.4f);
        }
    }

    /** 点「添加」：无字幕＝旧行为；有字幕＝先解析，读不出来就提示且不留半成品 */
    private void confirmAddBook() {
        if (pendingAudioUri == null) return;
        java.util.List<SrtParser.Cue> cuesS = null, cuesT = null;
        if (pendingSrtSUri != null) {
            cuesS = SrtParser.parse(readTextUri(pendingSrtSUri));
            if (cuesS.isEmpty()) {
                Toast.makeText(this, "这个字幕文件没读出来", Toast.LENGTH_LONG).show();
                return;
            }
        }
        if (pendingSrtTUri != null) {
            cuesT = SrtParser.parse(readTextUri(pendingSrtTUri));
            if (cuesT.isEmpty()) {
                Toast.makeText(this, "这个字幕文件没读出来", Toast.LENGTH_LONG).show();
                return;
            }
        }
        Track t = addTrackFromUri(pendingAudioUri);
        if (cuesS != null || cuesT != null) {
            String bookId = "user-" + t.id;
            try {
                String json = buildUserBookJson(bookId, t, cuesS, cuesT);
                if (ContentRepo.saveUserBook(this, bookId, json)) {
                    t.contentId = bookId;
                    store.saveTracks();
                    refreshAll();
                }
            } catch (Exception ignored) {
            }
        }
        if (addBookDialog != null) addBookDialog.dismiss();
    }

    /** 读用户选的文本文件（字幕等）：编码识别统一走 DocText（与导入文档同一套口径） */
    private String readTextUri(Uri uri) {
        try {
            java.io.InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) return null;
            byte[] bytes = IoUtil.readAll(in);
            DocText.Decoded d = DocText.decode(bytes);
            return d != null ? d.text : new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 把字幕 cue 建成内容包：每个 cue 即一句（无 breaks、无拼音）；简繁按开始时间
     * 就近配对（差 2 秒内），只给一份字幕时简繁两面都显示这份的文本（App 无繁简
     * 转换引擎，不做自动转换）。
     */
    private String buildUserBookJson(String bookId, Track t,
                                     java.util.List<SrtParser.Cue> cuesS,
                                     java.util.List<SrtParser.Cue> cuesT) throws Exception {
        java.util.List<SrtParser.Cue> primary = cuesS != null ? cuesS : cuesT;
        org.json.JSONArray ss = new org.json.JSONArray();
        for (int i = 0; i < primary.size(); i++) {
            SrtParser.Cue cue = primary.get(i);
            String textS, textT;
            if (cuesS != null && cuesT != null) {
                if (primary == cuesS) {
                    textS = cue.text;
                    SrtParser.Cue m = nearestCue(cuesT, cue.startMs);
                    textT = m != null ? m.text : cue.text;
                } else {
                    textT = cue.text;
                    SrtParser.Cue m = nearestCue(cuesS, cue.startMs);
                    textS = m != null ? m.text : cue.text;
                }
            } else {
                textS = cue.text;
                textT = cue.text;
            }
            JSONObject so = new JSONObject();
            so.put("id", "u" + (i + 1));
            so.put("startMs", cue.startMs);
            so.put("endMs", cue.endMs);
            so.put("textS", textS);
            so.put("textT", textT);
            so.put("pinyin", new org.json.JSONArray());
            ss.put(so);
        }
        JSONObject ch = new JSONObject();
        ch.put("id", "c1");
        ch.put("title", t.title);
        ch.put("sentences", ss);
        org.json.JSONArray chs = new org.json.JSONArray();
        chs.put(ch);
        JSONObject doc = new JSONObject();
        doc.put("bookId", bookId);
        doc.put("title", t.title);
        doc.put("audioDurationMs", t.durationMs);
        doc.put("chapters", chs);
        return doc.toString();
    }

    private SrtParser.Cue nearestCue(java.util.List<SrtParser.Cue> cues, long startMs) {
        SrtParser.Cue best = null;
        long bestDiff = Long.MAX_VALUE;
        for (SrtParser.Cue c : cues) {
            long d = Math.abs(c.startMs - startMs);
            if (d < bestDiff) {
                bestDiff = d;
                best = c;
            }
        }
        return bestDiff <= 2000 ? best : null;
    }

    private String queryDisplayName(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, null, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return null;
    }

    static String deriveTitle(String fileName, Uri uri) {
        String name = fileName;
        if (name == null || name.isEmpty()) {
            String seg = uri.getLastPathSegment();
            name = seg != null ? Uri.decode(seg) : "未命名音频";
            int slash = name.lastIndexOf('/');
            if (slash >= 0) name = name.substring(slash + 1);
        }
        int a = name.indexOf('《');
        int b = name.indexOf('》');
        if (a >= 0 && b > a) return name.substring(a, b + 1);
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        return name;
    }

    private long queryDuration(Uri uri) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(this, uri);
            String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (d != null) return Long.parseLong(d);
        } catch (Exception ignored) {
        } finally {
            try {
                r.release();
            } catch (Exception ignored) {
            }
        }
        return 0;
    }

    // ---------- 播放命令 ----------
    private void sendService(String action, String trackId) {
        Intent i = new Intent(this, PlayerService.class).setAction(action);
        if (trackId != null) i.putExtra(PlayerService.EXTRA_TRACK_ID, trackId);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(i);
        } else {
            startService(i);
        }
    }

    private void sendSeekRel(long deltaMs) {
        if (PlayerService.instance != null && PlayerService.instance.current != null) {
            Intent i = new Intent(this, PlayerService.class)
                    .setAction(PlayerService.ACTION_SEEK_REL)
                    .putExtra(PlayerService.EXTRA_SEEK_DELTA, deltaMs);
            startService(i);
        }
    }

    // ---------- 复制群消息 ----------
    /**
     * v1.4.2 弹窗重做（原 AlertDialog 小窗有横线压字 bug，已弃用）：
     * 接近全屏的 Dialog（宽 94% × 高 92%）：自绘标题＋说明，下面是 ScrollView 包裹的
     * 多行编辑区（EditText 用 edit_bg 白底圆角背景、不用默认下划线样式，行距/内边距充足，
     * 文本再长也能上下滑着看和改），底部一行固定按钮：设置／取消／复制。
     * 文本仍由 store.buildProgressText() 生成，可编辑，点「复制」才写剪贴板。
     */
    private void showCopyDialog() {
        final Dialog dialog = new Dialog(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18);
        root.setPadding(pad, pad, pad, dp(14));

        TextView title = new TextView(this);
        title.setText("复制群消息");
        title.setTextSize(19);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(getColor(R.color.ink));
        root.addView(title);

        TextView hint = new TextView(this);
        hint.setText("自动生成的进度，可上下滑动查看、直接修改；点「复制」后粘贴到群里或发给 AI。要带哪些书，点左下角「设置」。");
        hint.setTextSize(12);
        hint.setTextColor(getColor(R.color.muted));
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = dp(6);
        hint.setLayoutParams(hintLp);
        root.addView(hint);

        // 编辑区：ScrollView 负责滚动，EditText 只管显示与编辑（高度随内容、背景无横线）
        EditText et = new EditText(this);
        et.setText(store.buildProgressText());
        et.setTextSize(15);
        et.setTextColor(getColor(R.color.ink));
        et.setGravity(Gravity.TOP | Gravity.START);
        et.setBackgroundResource(R.drawable.edit_bg);
        et.setPadding(dp(14), dp(12), dp(14), dp(12));
        et.setLineSpacing(dp(4), 1.0f);
        et.setHorizontallyScrolling(false);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        scrollLp.topMargin = dp(12);
        scroll.setLayoutParams(scrollLp);
        scroll.addView(et, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll);

        // 底部固定按钮行：设置（左）／取消／复制（右）
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(12);
        row.setLayoutParams(rowLp);

        Button btnSettings = pillButton("设置", false);
        btnSettings.setOnClickListener(v -> {
            dialog.dismiss();
            startActivity(new Intent(this, CopySettingsActivity.class));
        });
        row.addView(btnSettings);

        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1));
        row.addView(spacer);

        Button btnCancel = pillButton("取消", false);
        btnCancel.setOnClickListener(v -> dialog.dismiss());
        row.addView(btnCancel);

        Button btnCopy = pillButton("复制", true);
        LinearLayout.LayoutParams copyLp = (LinearLayout.LayoutParams) btnCopy.getLayoutParams();
        copyLp.leftMargin = dp(10);
        btnCopy.setLayoutParams(copyLp);
        btnCopy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("弦歌进度", et.getText().toString()));
                Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show();
            }
            dialog.dismiss();
        });
        row.addView(btnCopy);
        root.addView(row);

        dialog.setContentView(root);
        dialog.show();
        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawableResource(R.drawable.dialog_bg);
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            win.setLayout((int) (dm.widthPixels * 0.94), (int) (dm.heightPixels * 0.92));
        }
    }

    /** 弹窗底部按钮：与顶栏同款胶囊（描边＝次要、墨色实心＝主要） */
    private Button pillButton(String text, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(14);
        b.setBackgroundResource(primary ? R.drawable.pill_ink : R.drawable.pill_outline);
        b.setTextColor(primary ? 0xFFFFFFFF : getColor(R.color.ink));
        b.setPadding(dp(18), 0, dp(18), 0);
        b.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));
        return b;
    }

    /** 手动改今日遍数后：卡片、通知统计串全部立即刷新到一致 */
    private void afterCountsChanged() {
        refreshAll();
        if (PlayerService.instance != null) PlayerService.instance.refreshStats();
    }

    private void adjustToday(Track t, int delta) {
        int cur = store.trackToday(t);
        int next = Math.max(0, cur + delta);
        if (next == cur) return;
        PassCounter.get(this).manualSetTrack(t, LocalDate.now(), next);
        afterCountsChanged();
    }

    /**
     * v1.30.0 篇行「今日 X 遍」编辑弹框：− ＋ 步进与直接输数都先落到输入框，
     * 点「存」才写回分章账（目标值与今日现值之差走 PassCounter 手动入口——
     * v1.37.0 起手动改数收口，不再直写 ChapterStatsStore；口径不变、下限 0）；
     * 非法输入（空/非数字/负数/超 int 上限，ChapterTodayEdit.parseInput 判定）
     * 拦截不写、弹框不关。写回后 refreshAll，组头整本数与篇行即时刷新。
     */
    private void showChapterTodayEditor(String bookId, int chapterIndex, String rowTitle) {
        ChapterStatsStore stats = ChapterStatsStore.get(this);
        int cur = stats.chapterToday(bookId, chapterIndex, LocalDate.now());
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(2));
        TextView minus = new TextView(this);
        minus.setText("−");
        minus.setTextSize(20);
        minus.setTypeface(null, Typeface.BOLD);
        minus.setTextColor(getColor(R.color.accent));
        minus.setGravity(Gravity.CENTER);
        minus.setBackgroundResource(R.drawable.circle_outline);
        minus.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(cur));
        input.setTextSize(18);
        input.setGravity(Gravity.CENTER);
        input.setSelectAllOnFocus(true);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        ilp.leftMargin = dp(10);
        ilp.rightMargin = dp(10);
        input.setLayoutParams(ilp);
        TextView plus = new TextView(this);
        plus.setText("＋");
        plus.setTextSize(19);
        plus.setTypeface(null, Typeface.BOLD);
        plus.setTextColor(getColor(R.color.accent));
        plus.setGravity(Gravity.CENTER);
        plus.setBackgroundResource(R.drawable.circle_outline);
        plus.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38)));
        minus.setOnClickListener(v -> {
            Integer now = ChapterTodayEdit.parseInput(input.getText().toString());
            int base = now != null ? now : cur;
            input.setText(String.valueOf(ChapterTodayEdit.stepped(base, -1)));
            input.setSelection(input.getText().length());
        });
        plus.setOnClickListener(v -> {
            Integer now = ChapterTodayEdit.parseInput(input.getText().toString());
            int base = now != null ? now : cur;
            input.setText(String.valueOf(ChapterTodayEdit.stepped(base, 1)));
            input.setSelection(input.getText().length());
        });
        box.addView(minus);
        box.addView(input);
        box.addView(plus);
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(rowTitle + " · 今日遍数")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("存", null)
                .create();
        dlg.setOnShowListener(d -> dlg.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    Integer target = ChapterTodayEdit.parseInput(input.getText().toString());
                    if (target == null) {
                        Toast.makeText(this, "请输入 0 或正整数", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    LocalDate today = LocalDate.now();
                    int delta = target - stats.chapterToday(bookId, chapterIndex, today);
                    if (delta != 0) PassCounter.get(this).manualAdjustChapterToday(
                            bookId, chapterIndex, delta);
                    dlg.dismiss();
                    refreshAll();
                }));
        dlg.show();
    }

    /** v1.4 打开某音频的阅读页（内容包匹配在 ContentRepo；无原文的音频不会走到这里） */
    private void openReader(Track t) {
        startActivity(new Intent(this, ReaderActivity.class)
                .putExtra(ReaderActivity.EXTRA_TRACK_ID, t.id));
    }

    /** 播放条手柄：打开「当前播放」音频的阅读页；未在播放/无原文时给提示 */
    private void openReaderForCurrent() {
        PlayerService svc = PlayerService.instance;
        if (svc == null || svc.current == null) {
            Toast.makeText(this, "先选一个音频开始播放，再打开阅读页", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!ContentRepo.hasContent(svc.current)) {
            Toast.makeText(this, "该音频暂无原文", Toast.LENGTH_SHORT).show();
            return;
        }
        openReader(svc.current);
    }

    public void onPlayToggle(Track t) {
        PlayerService svc = PlayerService.instance;
        if (svc != null && svc.current != null && svc.current.id.equals(t.id)) {
            sendService(PlayerService.ACTION_TOGGLE, null);
        } else {
            sendService(PlayerService.ACTION_PLAY_TRACK, t.id);
        }
    }

    public void onDelete(Track t) {
        // v1.14.0：书库下载的书按整本删（确认框为定案文案：只删文件、记录保留）
        String storeBookId = Bookstore.bookIdOfTrack(t);
        if (storeBookId != null) {
            Bookstore.confirmDeleteBook(this, storeBookId, this::refreshAll);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("移除音频")
                .setMessage("把" + t.title + "从列表移除？\n它过去的播放记录会保留在日历统计里。")
                .setNegativeButton("取消", null)
                .setPositiveButton("移除", (d, w) -> {
                    PlayerService svc = PlayerService.instance;
                    if (svc != null && svc.current != null && svc.current.id.equals(t.id)) {
                        sendService(PlayerService.ACTION_STOP, null);
                    }
                    // v1.8.2：导入字幕生成的自有内容包一并删除，不留孤儿文件
                    if (t.contentId != null) ContentRepo.deleteUserBook(this, t.contentId);
                    store.removeTracks(java.util.Collections.singletonList(t));
                    refreshAll();
                })
                .show();
    }

    // ---------- 音频列表（纯框架：ScrollView + 卡片，长按拖动排序） ----------
    /**
     * v1.5 分组渲染：store.tracks 里连续同 group 的曲目收拢为一组——
     * 先放一行组头（书名＋篇数＋今日合计＋展开/收起箭头），展开时才逐篇放缩进小卡。
     * 无组曲目与旧版完全一致。拖动排序以「组」为整体（见拖拽辅助方法）。
     */
    // ---------- 播放列表卡 ----------
    /** 用户手动点开／收起过的列表；没点过的：只有一张或正在播的展开，其余收起 */
    private final java.util.Map<String, Boolean> listFold = new java.util.HashMap<>();

    private void buildPlaylists() {
        LinearLayout box = findViewById(R.id.playlistContainer);
        box.removeAllViews();
        java.util.List<Playlist> lists = PlaylistStore.all(this);
        box.setVisibility(lists.isEmpty() ? View.GONE : View.VISIBLE);
        for (Playlist p : lists) box.addView(buildPlaylistCard(p, lists.size() == 1));
    }

    private View buildPlaylistCard(Playlist p, boolean only) {
        Playlist.Totals totals = PlaylistStore.totals(this);
        PlayerService svc = PlayerService.instance;
        int playing = svc != null && p.id.equals(svc.playingListId())
                && svc.isSessionPlaying() ? svc.playingListIndex() : -1;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.card_bg);
        card.setPadding(dp(14), dp(10), dp(10), dp(10));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = dp(8);
        card.setLayoutParams(clp);

        Boolean chosen = listFold.get(p.id);
        boolean folded = chosen != null ? chosen : !(only || playing >= 0);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView name = new TextView(this);
        name.setText((folded ? "▼ " : "▲ ") + p.name + "\n" + p.order.label()
                + (p.finished(totals) ? " · 已读完" : ""));
        name.setTextSize(15);
        name.setTextColor(getColor(R.color.ink));
        head.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView del = headerActionBtn("删除");
        del.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("删除这个播放列表？")
                .setMessage(p.name + "\n只删列表，遍数记录不受影响。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (d, w) -> {
                    PlaylistStore.remove(this, p.id);
                    buildPlaylists();
                })
                .show());
        head.addView(del);
        head.setOnClickListener(v -> {
            listFold.put(p.id, !folded);
            buildPlaylists();
        });
        card.addView(head);
        if (folded) return card;

        boolean mixed = p.mixed();
        for (int i = 0; i < p.size(); i++) {
            final int index = i;
            Playlist.Item item = p.item(i);
            int c = item.chapter;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(6), 0, 0);
            ContentRepo.Book book = ContentRepo.load(this, item.bookId);
            PlanBooks.BookInfo info = PlanBooks.infoOf(item.bookId);
            String unit = info != null ? info.unitName : "篇";
            String title = book != null && c < book.chapters.size() ? book.chapters.get(c).title : null;
            if (title == null || title.trim().isEmpty()) title = "第" + (c + 1) + unit;
            // 混着几本书时，每行带书名
            if (mixed && book != null) title = "《" + book.title + "》" + title.trim();
            int done = p.done(i, totals);
            TextView label = new TextView(this);
            label.setText(title.trim() + "　" + done + "/" + p.times + (done >= p.times ? " ✓" : ""));
            label.setTextSize(14);
            label.setTextColor(getColor(playing == index ? R.color.accent : R.color.ink));
            row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView play = headerActionBtn(playing == index ? "暂停" : "播放");
            play.setOnClickListener(v -> startService(new Intent(this, PlayerService.class)
                    .setAction(PlayerService.ACTION_PLAY_PLAYLIST)
                    .putExtra(PlayerService.EXTRA_LIST_ID, p.id)
                    .putExtra(PlayerService.EXTRA_LIST_INDEX, index)));
            row.addView(play);
            card.addView(row);
        }
        return card;
    }

    private void buildTrackList() {
        buildPlaylists();
        listContainer.removeAllViews();
        cardViews.clear();
        groupHeaderViews.clear();
        groupRowViews.clear();
        bookRowViews.clear();
        LayoutInflater inflater = LayoutInflater.from(this);
        int n = store.tracks.size();
        int i = 0;
        while (i < n) {
            Track t = store.tracks.get(i);
            if (t.group == null) {
                SingleBook sb = chapteredSingleBook(t);
                if (sb == null) {
                    View card = inflater.inflate(R.layout.item_track, listContainer, false);
                    bindCard(card, t);
                    cardViews.put(t.id, card);
                    listContainer.addView(card);
                } else {
                    // v1.38.0 单轨分章书（大学/中庸）：与论语组同式的主卡＋节行，
                    // 不再走单曲卡（带圈步进器/老账统计随之退场）
                    View header = buildBookHeader(t, sb);
                    cardViews.put(t.id, header);
                    listContainer.addView(header);
                    java.util.List<View> rows = new ArrayList<>();
                    int nCh = sb.book.chapters.size();
                    if (expandedBooks.contains(sb.bookId)) {
                        for (int c = 0; c < nCh; c++) rows.add(buildBookChapterRow(t, sb, c));
                    } else {
                        int shown = 0;
                        for (int c = 0; c < nCh; c++) {
                            if (ChapterStatsStore.get(this).chapterToday(sb.bookId, c, LocalDate.now()) > 0) {
                                rows.add(buildBookChapterRow(t, sb, c));
                                shown++;
                            }
                        }
                        int hidden = nCh - shown;
                        if (hidden > 0) rows.add(buildBookHintRow(t, sb, hidden));
                    }
                    bookRowViews.put(t.id, rows);
                    for (View r : rows) listContainer.addView(r);
                }
                i++;
            } else {
                int j = i + 1;
                while (j < n && t.group.equals(store.tracks.get(j).group)) j++;
                String gBookId = groupBookId(t.group);
                View header = buildGroupHeader(t.group, i, j, gBookId);
                groupHeaderViews.put(t.group, header);
                listContainer.addView(header);
                java.util.List<View> rows = new ArrayList<>();
                if (expandedGroups.contains(t.group)) {
                    // 展开态：全部篇目按篇序，今天读过的在原位带「今日」标
                    for (int k = i; k < j; k++) rows.add(buildPianRow(store.tracks.get(k), gBookId, k - i));
                } else {
                    // 收起态（默认）：只露今天有遍数的篇（按篇序），其余收起
                    int shown = 0;
                    for (int k = i; k < j; k++) {
                        Track ct = store.tracks.get(k);
                        // v1.37.1：分章账书目的「今天读过」改按分章账判定（与篇行
                        // 统计同账）——手动遍数只写分章账，读 records 会把只手动
                        // 记过的篇误判为没读而藏起；无分章账的组仍走曲目账。
                        boolean readToday = gBookId != null
                                ? ChapterStatsStore.get(this).chapterToday(gBookId, k - i, LocalDate.now()) > 0
                                : store.trackToday(ct) > 0;
                        if (readToday) {
                            rows.add(buildPianRow(ct, gBookId, k - i));
                            shown++;
                        }
                    }
                    int hidden = (j - i) - shown;
                    if (hidden > 0) rows.add(buildGroupHintRow(t.group, hidden));
                }
                groupRowViews.put(t.group, rows);
                for (View r : rows) listContainer.addView(r);
                i = j;
            }
        }
        tvEmpty.setVisibility(store.tracks.isEmpty() ? View.VISIBLE : View.GONE);
    }

    /**
     * 组头行（mockup v2 定稿）：左朱砂竖条＋米色底；第一行《书名》＋「全N篇」；
     * 右上角三角（收起 ▽／展开 △）。整行可点切换展开/收起（持久化），长按整组拖动。
     * 汇总数字在每次 buildTrackList 时现算（计数变化会触发重建，见 onCountChanged）。
     * v1.30.0：组名对得上分章账书目（如《论语》）时，第二行起改与整本书卡同
     * 式样（今日整本大字＋五档统计行，数字走分章账）；对不上的组保留旧式样
     * （第二行汇总「今日读了 X 篇 · 共 Y 遍」与「本月进度 N / 总篇数 篇」，走曲目账）。
     */
    /** 组名（书名）→ 分章账书 id（PlanBooks 已知书目按书名对位）；无对应返回 null */
    private static String groupBookId(String group) {
        if (group == null) return null;
        for (PlanBooks.BookInfo b : PlanBooks.KNOWN) {
            if (b.title.equals(group)) return b.bookId;
        }
        return null;
    }

    private View buildGroupHeader(String group, int from, int to, String bookId) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFF3ECDC);
        bg.setCornerRadius(dp(14));
        row.setBackground(bg);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(12);
        row.setLayoutParams(rlp);
        row.setTag("group:" + group);

        View bar = new View(this);
        bar.setBackgroundColor(getColor(R.color.accent));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp(5),
                ViewGroup.LayoutParams.MATCH_PARENT);
        barLp.topMargin = dp(10);
        barLp.bottomMargin = dp(10);
        barLp.leftMargin = dp(8);
        bar.setLayoutParams(barLp);
        row.addView(bar);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), dp(11), dp(6), dp(11));
        col.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(col);

        // v1.37.0：分章书判定提前到第一行——整本步进器要挂在第一行右上角
        final PlanBooks.BookInfo hdrInfo = bookId != null ? PlanBooks.infoOf(bookId) : null;
        final boolean hdrChaptered = hdrInfo != null && hdrInfo.chapterCount == to - from;
        final int hdrSumToday = hdrChaptered
                ? ChapterStatsStore.get(this).bookTotalOn(bookId, LocalDate.now()) : 0;

        LinearLayout line1 = new LinearLayout(this);
        line1.setOrientation(LinearLayout.HORIZONTAL);
        line1.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = new TextView(this);
        name.setText("《" + group + "》");
        name.setTextSize(18);
        name.setTypeface(null, Typeface.BOLD);
        name.setTextColor(getColor(R.color.ink));
        line1.addView(name);
        TextView all = new TextView(this);
        all.setText("  全" + cnNum(to - from) + "篇");
        all.setTextSize(13);
        all.setTextColor(getColor(R.color.muted));
        line1.addView(all);
        if ("论语".equals(group)) {
            // v1.21.0 章即小书：组头进入论语章（篇）卡片列表
            TextView chEntry = new TextView(this);
            chEntry.setText("  章列表 ›");
            chEntry.setTextSize(13);
            chEntry.setTextColor(getColor(R.color.accent));
            chEntry.setOnClickListener(v -> startActivity(new Intent(this, ChapterListActivity.class)
                    .putExtra(ChapterListActivity.EXTRA_BOOK_ID, "lunyu")));
            line1.addView(chEntry);
        }
        if (hdrChaptered) {
            // v1.37.0 整本步进器（用户定稿版式）：第一行右上角「今日 − N + 遍」，
            // 左上只留书名＋全书篇数（不另写「今日遍数」字样）；−/+ 字形无框，
            // 整本 + ＝每一篇今日 +1、− ＝每一篇 −1（单篇下限 0），走
            // PassCounter.manualStepWholeBook；数字仍是分章账派生平均。
            View sp = new View(this);
            sp.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1));
            line1.addView(sp);
            final String hbid = bookId;
            final int hnCh = hdrInfo.chapterCount;
            TextView labT = new TextView(this);
            labT.setText("今日");
            labT.setTextSize(13);
            labT.setTextColor(getColor(R.color.muted));
            line1.addView(labT);
            TextView gMinus = stepGlyph("−");
            gMinus.setOnClickListener(v -> {
                PassCounter.get(this).manualStepWholeBook(hbid, hnCh, -1);
                refreshAll();
            });
            line1.addView(gMinus);
            TextView num = new TextView(this);
            num.setText(BookCountFormat.wholeBookToday(hdrSumToday, hnCh));
            num.setTextSize(22);
            num.setTypeface(null, Typeface.BOLD);
            num.setTextColor(getColor(R.color.accent));
            num.setPadding(dp(2), dp(4), dp(2), dp(4));
            line1.addView(num);
            TextView gPlus = stepGlyph("＋");
            gPlus.setOnClickListener(v -> {
                PassCounter.get(this).manualStepWholeBook(hbid, hnCh, 1);
                refreshAll();
            });
            line1.addView(gPlus);
            TextView labB = new TextView(this);
            labB.setText("遍");
            labB.setTextSize(13);
            labB.setTextColor(getColor(R.color.muted));
            line1.addView(labB);
        }
        col.addView(line1);

        PlanBooks.BookInfo gInfo = hdrInfo;
        if (gInfo != null && gInfo.chapterCount == to - from) {
            // v1.30.0 分章书组头与整本书卡同式样：今日整本大字＋五档统计行，
            // 数字全走分章账（ChapterStatsStore，与章列表页同一本账）：今日＝
            // Σ各篇今日÷篇数（v1.26 口径、一位小数）；本周/上周/本月此前没有
            // 整本聚合，按同一口径聚合（Σ各篇该档÷篇数），日期边界与 Store 的
            // 卡片口径一致（本周一至今日、上周一至上周日、本月 1 日至今日）；
            // 总计＝Σ各篇累计÷篇数。「本月进度」缩为次要信息，放今日行右端。
            ChapterStatsStore stats = ChapterStatsStore.get(this);
            LocalDate today = LocalDate.now();
            int nCh = gInfo.chapterCount;
            int monthPian = 0;
            for (int c = 0; c < nCh; c++) {
                if (stats.chapterSumBetween(bookId, c, Store.monthFirst(), today) > 0) monthPian++;
            }
            // v1.37.0：今日大字行撤销——今日数已并入第一行步进器（定稿版式），
            // 这里只留整行统计＋本月进度小行。
            // v1.37.1：统计行不再硬编码六档——与单曲卡同一规则，只显设置勾选的
            // 时段（cardStatKeys 唯一读取口、「今日」在不在行内完全镜像单曲卡）；
            // 数值仍走分章账：整本逐日数经 ChapterStatLine 同一窗口派生求和，
            // 再按整本口径 ÷篇数（BookCountFormat.wholeBook）。
            TextView statsLine = new TextView(this);
            ChapterStatLine.Counts bookCounts = new ChapterStatLine.Counts() {
                @Override public int on(LocalDate d) { return stats.bookTotalOn(bookId, d); }
                @Override public int total() {
                    return stats.bookTotal(bookId) + store.classicBaseSum(bookId, nCh);
                }
            };
            StringBuilder gsb = new StringBuilder();
            for (String k : cardStatKeys()) {
                if (gsb.length() > 0) gsb.append(" · ");
                gsb.append(cardStatLabel(k)).append(' ')
                        .append(BookCountFormat.wholeBook(ChapterStatLine.count(k, bookCounts, today), nCh))
                        .append(" 遍");
            }
            // v1.41.0 整本总时长：Σ各篇时长（各篇 Track.durationMs，与篇行
            // 时长同源）经 BookDurationLine 聚合、按当前倍速换算，拼在统计
            // 行末尾。整本时长只活在本行这类随 buildTrackList 重建的视图
            // 里——改速走既有 refreshAll 重渲即当下变，不另起刷新机制。
            // 归一化衔接点：此处传入的 store.speed 是唯一系数来源，归一化
            // 上线后只换这个值的来源（用户倍速×归一化系数），显示层不动。
            long[] gChMs = new long[to - from];
            for (int k = from; k < to; k++) gChMs[k - from] = store.tracks.get(k).durationMs;
            String gDur = BookDurationLine.text(gChMs, store.speed);
            if (!gDur.isEmpty()) gsb.append(" · ").append(gDur);
            statsLine.setText(gsb.toString());
            statsLine.setTextSize(12);
            statsLine.setTextColor(getColor(R.color.muted));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(4);
            statsLine.setLayoutParams(slp);
            col.addView(statsLine);

            TextView progLine = new TextView(this);
            progLine.setText("本月进度 " + monthPian + " / " + nCh + " " + gInfo.unitName);
            progLine.setTextSize(12);
            progLine.setTextColor(getColor(R.color.muted));
            LinearLayout.LayoutParams pglp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pglp.topMargin = dp(2);
            progLine.setLayoutParams(pglp);
            col.addView(progLine);

            // v1.37.0 主卡内整本「阅读」「播放」钮：阅读进整本第一篇（阅读页会按
            // 上次位置恢复到上次那一篇那一句）；播放＝整本顺序播（当前正在播
            // 本组任一篇时改为暂停/继续切换，否则从第一篇起播）。
            LinearLayout btnRow = new LinearLayout(this);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            brlp.topMargin = dp(8);
            btnRow.setLayoutParams(brlp);
            final Track firstTrack = store.tracks.get(from);
            TextView btnRead = headerActionBtn("阅读");
            btnRead.setOnClickListener(v -> openReader(firstTrack));
            btnRow.addView(btnRead);
            TextView btnPlay = headerActionBtn("播放");
            final int gFrom = from, gTo = to;
            btnPlay.setOnClickListener(v -> {
                PlayerService svc = PlayerService.instance;
                boolean inGroup = false;
                if (svc != null && svc.current != null) {
                    for (int k = gFrom; k < gTo; k++) {
                        if (store.tracks.get(k).id.equals(svc.current.id)) { inGroup = true; break; }
                    }
                }
                if (inGroup) sendService(PlayerService.ACTION_TOGGLE, null);
                // 第 3 步按书续播：整组播放从本书上次那一篇续（论语一书一条位置）
                else sendService(PlayerService.ACTION_PLAY_TRACK,
                        BookPosition.bookResumeTrack(this, store, firstTrack).id);
            });
            btnRow.addView(btnPlay);
            col.addView(btnRow);
        } else {
            int todayPian = 0, todaySum = 0, monthPian = 0;
            for (int k = from; k < to; k++) {
                Track tk = store.tracks.get(k);
                int td = store.trackToday(tk);
                if (td > 0) { todayPian++; todaySum += td; }
                if (store.trackThisMonth(tk) > 0) monthPian++;
            }
            LinearLayout line2 = new LinearLayout(this);
            line2.setOrientation(LinearLayout.HORIZONTAL);
            TextView sum = new TextView(this);
            sum.setText("今日读了 " + todayPian + " 篇 · 共 " + todaySum + " 遍");
            sum.setTextSize(13);
            sum.setTextColor(getColor(R.color.ink));
            sum.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            line2.addView(sum);
            TextView prog = new TextView(this);
            prog.setText("本月进度 " + monthPian + " / " + (to - from) + " 篇");
            prog.setTextSize(13);
            prog.setTextColor(getColor(R.color.muted));
            line2.addView(prog);
            LinearLayout.LayoutParams l2lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            l2lp.topMargin = dp(5);
            line2.setLayoutParams(l2lp);
            col.addView(line2);
        }

        TextView tri = new TextView(this);
        tri.setText(expandedGroups.contains(group) ? "▲" : "▼");
        tri.setTextSize(15);
        tri.setTextColor(getColor(R.color.accent));
        tri.setPadding(dp(6), dp(10), dp(12), 0);
        row.addView(tri);

        row.setOnClickListener(v -> toggleGroup(group));
        // 长按组头：整组作为一个条目拖动（组内篇序固定，不单独拖）
        row.setOnLongClickListener(v -> {
            ClipData.Item item = new ClipData.Item("group:" + group);
            ClipData data = new ClipData("track", new String[]{ClipDescription.MIMETYPE_TEXT_PLAIN}, item);
            v.startDragAndDrop(data, new View.DragShadowBuilder(v), v, 0);
            v.setVisibility(View.INVISIBLE);
            return true;
        });
        row.setOnDragListener(trackDragListener);
        return row;
    }

    /** v1.37.0 组头动作钮（描边 pill，与章列表页同式样） */
    private TextView headerActionBtn(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13.5f);
        tv.setTextColor(getColor(R.color.ink));
        tv.setBackgroundResource(R.drawable.pill_outline);
        tv.setPadding(dp(14), dp(6), dp(14), dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(8);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void toggleGroup(String group) {
        if (expandedGroups.contains(group)) expandedGroups.remove(group);
        else expandedGroups.add(group);
        getSharedPreferences("ui_prefs", MODE_PRIVATE).edit()
                .putStringSet("expandedGroups", new HashSet<>(expandedGroups)).apply();
        buildTrackList();
    }

    // ---------- v1.38.0 单轨分章书（大学/中庸）主卡：与论语组头同式 ----------
    /**
     * 单轨分章书的识别：整本书在列表里只有一轨（group==null 的整轨）、对得上
     * PlanBooks 分章口径（chapterCount>1）、内容包章数与 PlanBooks 一致——四条
     * 全合才按组头卡渲染。大学（12 节）/中庸（24 小节）即此形态；其余单曲书
     * （自加音频、无内容包、章数对不上）维持单曲卡原样。
     */
    private static final class SingleBook {
        final String bookId;
        final PlanBooks.BookInfo info;
        final ContentRepo.Book book;
        SingleBook(String bookId, PlanBooks.BookInfo info, ContentRepo.Book book) {
            this.bookId = bookId; this.info = info; this.book = book;
        }
    }

    private SingleBook chapteredSingleBook(Track t) {
        String bid = PlanBooks.bookIdOfTrackFull(t);
        if (bid == null) return null;
        PlanBooks.BookInfo info = PlanBooks.infoOf(bid);
        if (info == null || info.chapterCount <= 1) return null;
        // 内置／书库的大学、中庸永远按整本显示；同名的自加音频只有独此一条时才按整本
        Classics.Ref preset = Classics.of(t.id);
        if (preset == null || preset.chapter >= 0) {
            java.util.List<Track> ts = PlanBooks.tracksOfBook(store, bid);
            if (ts.size() != 1 || !ts.get(0).id.equals(t.id)) return null;
        }
        ContentRepo.Book book = homeBook(bid);
        if (book == null || book.chapters.size() != info.chapterCount) return null;
        return new SingleBook(bid, info, book);
    }

    /** 首页用内容包：与篇目页同口径——已选 AI 声音时章界走该声音的时间轴 */
    private ContentRepo.Book homeBook(String bookId) {
        ContentRepo.Book b = ContentRepo.load(this, bookId);
        if (b != null && VoicePref.isAssetVoice(VoicePref.getVoice(this, bookId))) {
            ContentRepo.Book vb = ContentRepo.loadVoice(this, bookId,
                    VoicePref.getVoice(this, bookId));
            if (vb != null) b = vb;
        }
        return b;
    }

    /** 本版首页主卡内的单位词：中庸按用户定稿口径称「小节」，余用 PlanBooks 口径 */
    private static String displayUnit(PlanBooks.BookInfo info) {
        return "zhongyong".equals(info.bookId) ? "小节" : info.unitName;
    }

    private void toggleBook(String bookId) {
        if (expandedBooks.contains(bookId)) expandedBooks.remove(bookId);
        else expandedBooks.add(bookId);
        getSharedPreferences("ui_prefs", MODE_PRIVATE).edit()
                .putStringSet("expandedBooks", new HashSet<>(expandedBooks)).apply();
        buildTrackList();
    }

    private View buildBookHintRow(Track t, SingleBook sb, int hidden) {
        TextView tv = buildHintRow(displayUnit(sb.info), hidden, v -> toggleBook(sb.bookId));
        tv.setTag(t.id);
        return tv;
    }

    /**
     * 单轨分章书组头（与 buildGroupHeader 的分章账分支同式）：朱砂竖条＋米色底；
     * 第一行书名＋「全X节/小节」＋章列表入口，右上角整本步进器；其下整本统计行
     * （分章账派生＋设置勾选，拼法与组头逐字一致）、本月进度、整本阅读/播放钮；
     * 右端展开三角，整卡点击切换展开、长按按轨拖动。
     */
    private View buildBookHeader(Track t, final SingleBook sb) {
        final PlanBooks.BookInfo info = sb.info;
        final String bookId = sb.bookId;
        final int nCh = info.chapterCount;
        final String unit = displayUnit(info);
        ChapterStatsStore stats = ChapterStatsStore.get(this);
        LocalDate today = LocalDate.now();

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFF3ECDC);
        bg.setCornerRadius(dp(14));
        row.setBackground(bg);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(12);
        row.setLayoutParams(rlp);
        row.setTag(t.id);

        View bar = new View(this);
        bar.setBackgroundColor(getColor(R.color.accent));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp(5),
                ViewGroup.LayoutParams.MATCH_PARENT);
        barLp.topMargin = dp(10);
        barLp.bottomMargin = dp(10);
        barLp.leftMargin = dp(8);
        bar.setLayoutParams(barLp);
        row.addView(bar);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), dp(11), dp(6), dp(11));
        col.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(col);

        LinearLayout line1 = new LinearLayout(this);
        line1.setOrientation(LinearLayout.HORIZONTAL);
        line1.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = new TextView(this);
        name.setText("《" + info.title + "》");
        name.setTextSize(18);
        name.setTypeface(null, Typeface.BOLD);
        name.setTextColor(getColor(R.color.ink));
        line1.addView(name);
        TextView all = new TextView(this);
        all.setText("  全" + cnNum(nCh) + unit);
        all.setTextSize(13);
        all.setTextColor(getColor(R.color.muted));
        line1.addView(all);
        TextView chEntry = new TextView(this);
        chEntry.setText("  章列表 ›");
        chEntry.setTextSize(13);
        chEntry.setTextColor(getColor(R.color.accent));
        chEntry.setOnClickListener(v -> startActivity(new Intent(this, ChapterListActivity.class)
                .putExtra(ChapterListActivity.EXTRA_BOOK_ID, bookId)));
        line1.addView(chEntry);
        // 整本步进器（与组头定稿版式一致）：字形 −/＋ 无框，整本 + ＝每一节
        // 今日 +1，走 PassCounter.manualStepWholeBook；数字为分章账派生平均
        View sp = new View(this);
        sp.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1));
        line1.addView(sp);
        TextView labT = new TextView(this);
        labT.setText("今日");
        labT.setTextSize(13);
        labT.setTextColor(getColor(R.color.muted));
        line1.addView(labT);
        TextView gMinus = stepGlyph("−");
        gMinus.setOnClickListener(v -> {
            PassCounter.get(this).manualStepWholeBook(bookId, nCh, -1);
            refreshAll();
        });
        line1.addView(gMinus);
        TextView num = new TextView(this);
        num.setText(BookCountFormat.wholeBookToday(stats.bookTotalOn(bookId, today), nCh));
        num.setTextSize(22);
        num.setTypeface(null, Typeface.BOLD);
        num.setTextColor(getColor(R.color.accent));
        num.setPadding(dp(2), dp(4), dp(2), dp(4));
        line1.addView(num);
        TextView gPlus = stepGlyph("＋");
        gPlus.setOnClickListener(v -> {
            PassCounter.get(this).manualStepWholeBook(bookId, nCh, 1);
            refreshAll();
        });
        line1.addView(gPlus);
        TextView labB = new TextView(this);
        labB.setText("遍");
        labB.setTextSize(13);
        labB.setTextColor(getColor(R.color.muted));
        line1.addView(labB);
        col.addView(line1);

        // 整本统计行：与组头同一拼法——ChapterStatLine 整本窗口派生＋cardStatKeys
        // 勾选＋BookCountFormat.wholeBook 折算，不另写第二套派生/拼串
        TextView statsLine = new TextView(this);
        ChapterStatLine.Counts bookCounts = new ChapterStatLine.Counts() {
            @Override public int on(LocalDate d) { return stats.bookTotalOn(bookId, d); }
            @Override public int total() {
                return stats.bookTotal(bookId) + store.classicBaseSum(bookId, nCh);
            }
        };
        StringBuilder bsb = new StringBuilder();
        for (String k : cardStatKeys()) {
            if (bsb.length() > 0) bsb.append(" · ");
            bsb.append(cardStatLabel(k)).append(' ')
                    .append(BookCountFormat.wholeBook(ChapterStatLine.count(k, bookCounts, today), nCh))
                    .append(" 遍");
        }
        // v1.41.0 整本总时长：Σ各节时长（节音频范围×内容 scale，与节行
        // chDurMs 逐节同源同值）经 BookDurationLine 聚合、按当前倍速换算，
        // 拼在统计行末尾；改速经 refreshAll→buildTrackList 重渲即变，不另
        // 起刷新机制。归一化衔接点：此处传入的 store.speed 是唯一系数
        // 来源，归一化上线后只换这个值的来源，显示层不动。
        double durScale = ContentRepo.scaleFor(t, sb.book);
        long[] bChMs = new long[nCh];
        for (int c = 0; c < nCh; c++) {
            long[] r = chapterRange(sb.book, c);
            bChMs[c] = r != null ? Math.round((r[1] - r[0]) * durScale) : 0;
        }
        String bDur = BookDurationLine.text(bChMs, store.speed);
        if (!bDur.isEmpty()) bsb.append(" · ").append(bDur);
        statsLine.setText(bsb.toString());
        statsLine.setTextSize(12);
        statsLine.setTextColor(getColor(R.color.muted));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(4);
        statsLine.setLayoutParams(slp);
        col.addView(statsLine);

        int monthPian = 0;
        for (int c = 0; c < nCh; c++) {
            if (stats.chapterSumBetween(bookId, c, Store.monthFirst(), today) > 0) monthPian++;
        }
        TextView progLine = new TextView(this);
        progLine.setText("本月进度 " + monthPian + " / " + nCh + " " + unit);
        progLine.setTextSize(12);
        progLine.setTextColor(getColor(R.color.muted));
        LinearLayout.LayoutParams pglp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pglp.topMargin = dp(2);
        progLine.setLayoutParams(pglp);
        col.addView(progLine);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brlp.topMargin = dp(8);
        btnRow.setLayoutParams(brlp);
        TextView btnRead = headerActionBtn("阅读");
        btnRead.setOnClickListener(v -> openReader(t));
        btnRow.addView(btnRead);
        TextView btnPlay = headerActionBtn("播放");
        btnPlay.setOnClickListener(v -> playWholeBook(t, sb));
        btnRow.addView(btnPlay);
        col.addView(btnRow);

        TextView tri = new TextView(this);
        tri.setText(expandedBooks.contains(bookId) ? "▲" : "▼");
        tri.setTextSize(15);
        tri.setTextColor(getColor(R.color.accent));
        tri.setPadding(dp(6), dp(10), dp(12), 0);
        row.addView(tri);

        row.setOnClickListener(v -> toggleBook(bookId));
        // 长按拖动排序：与单曲卡同一手势（整轨一个条目，节序固定不单独拖）
        row.setOnLongClickListener(v -> {
            ClipData.Item item = new ClipData.Item(t.id);
            ClipData data = new ClipData("track", new String[]{ClipDescription.MIMETYPE_TEXT_PLAIN}, item);
            v.startDragAndDrop(data, new View.DragShadowBuilder(v), v, 0);
            v.setVisibility(View.INVISIBLE);
            return true;
        });
        row.setOnDragListener(trackDragListener);
        return row;
    }

    /** 某节在整本原始时间轴上的 [起, 止)（未缩放）；无可播句子返回 null（与篇目页同口径） */
    private static long[] chapterRange(ContentRepo.Book book, int idx) {
        long start = -1, end = -1;
        for (ContentRepo.Sentence sn : book.chapters.get(idx).sentences) {
            if (sn.noAudio || sn.startMs < 0) continue;
            if (start < 0) start = sn.startMs;
            if (sn.endMs > end) end = sn.endMs;
        }
        return (start < 0 || end <= start) ? null : new long[]{start, end};
    }

    private void playBookChapter(Track t, SingleBook sb, int idx, long start, long end) {
        Intent i = new Intent(this, PlayerService.class)
                .setAction(PlayerService.ACTION_PLAY_CHAPTER)
                .putExtra(PlayerService.EXTRA_TRACK_ID, t.id)
                .putExtra(PlayerService.EXTRA_CH_BOOK, sb.bookId)
                .putExtra(PlayerService.EXTRA_CH_INDEX, idx)
                .putExtra(PlayerService.EXTRA_CH_START, start)
                .putExtra(PlayerService.EXTRA_CH_END, end);
        startService(i);
    }

    /**
     * 整本播放（镜像篇目页 playWhole 的单轨书分支）：正播本书则暂停/继续切换，
     * 否则以全书音频范围从头播——逐节遍数由播放服务的分章监测照常记账。
     */
    private void playWholeBook(Track t, SingleBook sb) {
        PlayerService svc = PlayerService.instance;
        if (svc != null && svc.current != null && svc.current.id.equals(t.id)) {
            sendService(PlayerService.ACTION_TOGGLE, null);
            return;
        }
        double scale = ContentRepo.scaleFor(t, sb.book);
        long start = -1, end = -1;
        for (int c = 0; c < sb.book.chapters.size(); c++) {
            long[] r = chapterRange(sb.book, c);
            if (r == null) continue;
            if (start < 0) start = r[0];
            if (r[1] > end) end = r[1];
        }
        if (start < 0 || end <= start) {
            Toast.makeText(this, "这本书还没有音频", Toast.LENGTH_SHORT).show();
            return;
        }
        playBookChapter(t, sb, 0, Math.round(start * scale), Math.round(end * scale));
    }

    /**
     * 单轨分章书的节行（与 buildPianRow 同式）：节题＋今日小标、今日步进器
     * （PassCounter 手动入口，点数字开改数弹框）、统计行（章时长＋分章账派生，
     * 与篇目页同账）、金色阅读钮、圆形播放钮。与篇行的不得已差异（单轨书本质）：
     * 播放播的是整轨内的本节范围（ACTION_PLAY_CHAPTER）、阅读落本节首句、
     * 时长为本节音频范围、「正在播本节」按播放位置落在该节范围内判定（播放
     * 服务未公开当前章序号）；节题用内容包章题（如「第一節」），不用篇目页的
     * 「第 N 节 · 章题」拼接，避免同义重复。
     */
    private View buildBookChapterRow(Track t, final SingleBook sb, final int chapterIndex) {
        final String bookId = sb.bookId;
        final String unit = displayUnit(sb.info);
        ContentRepo.Chapter ch = sb.book.chapters.get(chapterIndex);
        ChapterStatsStore stats = ChapterStatsStore.get(this);
        double scale = ContentRepo.scaleFor(t, sb.book);
        long[] range = chapterRange(sb.book, chapterIndex);
        long chDurMs = range != null ? Math.round((range[1] - range[0]) * scale) : 0;

        PlayerService svc = PlayerService.instance;
        boolean isCurrent = false, isPlaying = false;
        if (svc != null && svc.current != null && svc.current.id.equals(t.id) && range != null) {
            try {
                long pos = svc.currentPosition();
                isCurrent = pos >= Math.round(range[0] * scale) && pos < Math.round(range[1] * scale);
            } catch (Exception e) {
                isCurrent = false;
            }
            isPlaying = isCurrent && svc.isSessionPlaying();
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setTag(t.id);
        root.setBackgroundResource(isCurrent ? R.drawable.card_bg_playing : R.drawable.card_bg);
        root.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.leftMargin = dp(16);
        rlp.bottomMargin = dp(10);
        root.setLayoutParams(rlp);

        LinearLayout line1 = new LinearLayout(this);
        line1.setOrientation(LinearLayout.HORIZONTAL);
        line1.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        final String rowTitle = ch.title != null && !ch.title.trim().isEmpty()
                ? ch.title.trim() : "第 " + (chapterIndex + 1) + " " + unit;
        title.setText(rowTitle);
        title.setTextSize(16);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(getColor(R.color.ink));
        line1.addView(title);
        int chToday = stats.chapterToday(bookId, chapterIndex, LocalDate.now());
        if (chToday > 0) {
            TextView tag = new TextView(this);
            tag.setText("今日");
            tag.setTextSize(10);
            tag.setTypeface(null, Typeface.BOLD);
            tag.setTextColor(0xFFFFFFFF);
            tag.setPadding(dp(8), dp(2), dp(8), dp(2));
            GradientDrawable gb = new GradientDrawable();
            gb.setColor(getColor(R.color.accent));
            gb.setCornerRadius(dp(999));
            tag.setBackground(gb);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.leftMargin = dp(8);
            tag.setLayoutParams(tlp);
            line1.addView(tag);
        }
        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1));
        line1.addView(spacer);
        TextView labT = new TextView(this);
        labT.setText("今日");
        labT.setTextSize(12.5f);
        labT.setTextColor(getColor(R.color.muted));
        line1.addView(labT);
        TextView gMinus = stepGlyph("−");
        gMinus.setOnClickListener(v -> {
            PassCounter.get(this).manualAdjustChapterToday(bookId, chapterIndex, -1);
            refreshAll();
        });
        line1.addView(gMinus);
        TextView num = new TextView(this);
        num.setText(String.valueOf(chToday));
        num.setTextSize(16);
        num.setTypeface(null, Typeface.BOLD);
        num.setTextColor(getColor(R.color.accent));
        num.setPadding(dp(2), dp(6), dp(2), dp(6));
        num.setOnClickListener(v -> showChapterTodayEditor(bookId, chapterIndex, rowTitle));
        line1.addView(num);
        TextView gPlus = stepGlyph("＋");
        gPlus.setOnClickListener(v -> {
            PassCounter.get(this).manualAdjustChapterToday(bookId, chapterIndex, 1);
            refreshAll();
        });
        line1.addView(gPlus);
        TextView labB = new TextView(this);
        labB.setText("遍");
        labB.setTextSize(12.5f);
        labB.setTextColor(getColor(R.color.muted));
        line1.addView(labB);
        root.addView(line1);

        LinearLayout line2 = new LinearLayout(this);
        line2.setOrientation(LinearLayout.HORIZONTAL);
        line2.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        l2.topMargin = dp(5);
        line2.setLayoutParams(l2);
        TextView statsTv = new TextView(this);
        String statText = chapterCardStatText(bookId, chapterIndex);
        statsTv.setText(chDurMs > 0
                ? String.format("%s · %s", Store.fmtDurationAt(chDurMs, store.speed), statText)
                : statText);
        statsTv.setTextSize(12.5f);
        statsTv.setTextColor(getColor(R.color.muted));
        statsTv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        line2.addView(statsTv);

        if (ContentRepo.hasContent(t)) {
            String firstSentId = null;
            for (ContentRepo.Sentence sn : ch.sentences) { firstSentId = sn.id; break; }
            final String sentId = firstSentId;
            Button btnRead = new Button(this);
            btnRead.setText("阅读");
            btnRead.setTextSize(13);
            btnRead.setTextColor(getColor(R.color.gold));
            btnRead.setPadding(dp(13), 0, dp(13), 0);
            GradientDrawable rb = new GradientDrawable();
            rb.setColor(0x00000000);
            rb.setStroke(dp(1), getColor(R.color.gold));
            rb.setCornerRadius(dp(999));
            btnRead.setBackground(rb);
            btnRead.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
            btnRead.setOnClickListener(v -> {
                Intent i = new Intent(this, ReaderActivity.class)
                        .putExtra(ReaderActivity.EXTRA_TRACK_ID, t.id);
                if (sentId != null) i.putExtra(ReaderActivity.EXTRA_SCROLL_SENT_ID, sentId);
                startActivity(i);
            });
            line2.addView(btnRead);
        }
        Button btnPlay = new Button(this);
        btnPlay.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        ((LinearLayout.LayoutParams) btnPlay.getLayoutParams()).leftMargin = dp(10);
        if (isCurrent) {
            btnPlay.setBackgroundResource(R.drawable.circle_red);
            btnPlay.setTextColor(0xFFFFFFFF);
            btnPlay.setText(isPlaying ? "❚❚" : "▶");
        } else {
            btnPlay.setBackgroundResource(R.drawable.circle_outline);
            btnPlay.setTextColor(getColor(R.color.accent));
            btnPlay.setText("▶");
        }
        btnPlay.setTextSize(16);
        final long[] fRange = range;
        final double fScale = scale;
        final boolean fIsCurrent = isCurrent;
        btnPlay.setOnClickListener(v -> {
            if (fIsCurrent) {
                sendService(PlayerService.ACTION_TOGGLE, null);
            } else if (fRange == null) {
                Toast.makeText(this, "这一" + unit + "还没有音频", Toast.LENGTH_SHORT).show();
            } else {
                playBookChapter(t, sb, chapterIndex,
                        Math.round(fRange[0] * fScale), Math.round(fRange[1] * fScale));
            }
        });
        line2.addView(btnPlay);
        root.addView(line2);

        root.setOnDragListener(trackDragListener);
        return root;
    }

    /** 收起态底部提示行（有未露出的篇时才加）：浅色小字，点它也展开 */
    private View buildGroupHintRow(String group, int hidden) {
        TextView tv = buildHintRow("篇", hidden, v -> toggleGroup(group));
        tv.setTag("group:" + group);
        return tv;
    }

    /** v1.38.0 收起态提示行（单位词参数化：组内篇行用「篇」、单轨分章书用节/小节） */
    private TextView buildHintRow(String unitWord, int hidden, View.OnClickListener onClick) {
        TextView tv = new TextView(this);
        tv.setText("其余 " + hidden + " " + unitWord + "先收着 · 点右上角 ▽ 看全部");
        tv.setTextSize(12.5f);
        tv.setTextColor(getColor(R.color.muted));
        tv.setPadding(dp(14), dp(9), dp(14), dp(9));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFF7F2E7);
        bg.setCornerRadius(dp(10));
        tv.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(16);
        lp.bottomMargin = dp(10);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(onClick);
        tv.setOnDragListener(trackDragListener);
        return tv;
    }

    /** v1.37.0 步进器字形：纯字形 − / ＋，无按钮框无底色，靠内边距撑大点按区。 */
    private TextView stepGlyph(String g) {
        TextView tv = new TextView(this);
        tv.setText(g);
        tv.setTextSize(20);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(getColor(R.color.accent));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(11), dp(4), dp(11), dp(4));
        return tv;
    }

    /**
     * 组内篇行（mockup v2 定稿紧凑版式）：篇名（＋今日朱砂小标）、单行五数统计、
     * 圆形播放钮、金色「阅读」钮。不带齿轮/删除（篇目设置不在此行），不单独拖动
     * （只作拖放目标）。正在播放的篇沿用普通卡的高亮口径。
     * v1.30.0：组名对得上分章账书目时，行首行右端加「今日 X 遍」chip（数出
     * 分章账），点它弹框改本篇今日遍数，不必进章列表页（见 showChapterTodayEditor）。
     */
    private View buildPianRow(Track ct, String groupBookId, int chapterIndex) {
        boolean isCurrent = PlayerService.instance != null
                && PlayerService.instance.current != null
                && PlayerService.instance.current.id.equals(ct.id);
        boolean isPlaying = isCurrent && PlayerService.instance.isSessionPlaying(); // v1.37.0 会话态

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setTag(ct.id);
        root.setBackgroundResource(isCurrent ? R.drawable.card_bg_playing : R.drawable.card_bg);
        root.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.leftMargin = dp(16);
        rlp.bottomMargin = dp(10);
        root.setLayoutParams(rlp);

        LinearLayout line1 = new LinearLayout(this);
        line1.setOrientation(LinearLayout.HORIZONTAL);
        line1.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        String t = ct.title;
        int dot = t.indexOf('·');
        if (t.startsWith("《") && dot > 0) t = t.substring(dot + 1); // 只显示篇名
        title.setText(t);
        title.setTextSize(16);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(getColor(R.color.ink));
        line1.addView(title);
        // v1.37.1：「今日」小标与步进器/统计行同账——分章账书目按分章账判定，
        // 只有手动遍数时也照亮；无分章账的组仍走曲目账。
        boolean readToday = groupBookId != null
                ? ChapterStatsStore.get(this).chapterToday(groupBookId, chapterIndex, LocalDate.now()) > 0
                : store.trackToday(ct) > 0;
        if (readToday) {
            TextView tag = new TextView(this);
            tag.setText("今日");
            tag.setTextSize(10);
            tag.setTypeface(null, Typeface.BOLD);
            tag.setTextColor(0xFFFFFFFF);
            tag.setPadding(dp(8), dp(2), dp(8), dp(2));
            GradientDrawable gb = new GradientDrawable();
            gb.setColor(getColor(R.color.accent));
            gb.setCornerRadius(dp(999));
            tag.setBackground(gb);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.leftMargin = dp(8);
            tag.setLayoutParams(tlp);
            line1.addView(tag);
        }
        if (groupBookId != null) {
            // v1.37.0 篇行步进器（用户看示意稿定稿）：「今日 − N + 遍」，−/+ 是
            // 纯字形（无框无底色、点按区放大），点按 ±1 走 PassCounter 手动入口；
            // 点数字本身仍开 v1.30 的改数弹框。数出分章账，与组头/章列表页同账。
            View spacer = new View(this);
            spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1));
            line1.addView(spacer);
            final String bid = groupBookId;
            final int chIdx = chapterIndex;
            final String rowTitle = t;
            int chToday = ChapterStatsStore.get(this)
                    .chapterToday(groupBookId, chapterIndex, LocalDate.now());
            TextView labT = new TextView(this);
            labT.setText("今日");
            labT.setTextSize(12.5f);
            labT.setTextColor(getColor(R.color.muted));
            line1.addView(labT);
            TextView gMinus = stepGlyph("−");
            gMinus.setOnClickListener(v -> {
                PassCounter.get(this).manualAdjustChapterToday(bid, chIdx, -1);
                refreshAll();
            });
            line1.addView(gMinus);
            TextView num = new TextView(this);
            num.setText(String.valueOf(chToday));
            num.setTextSize(16);
            num.setTypeface(null, Typeface.BOLD);
            num.setTextColor(getColor(R.color.accent));
            num.setPadding(dp(2), dp(6), dp(2), dp(6));
            num.setOnClickListener(v -> showChapterTodayEditor(bid, chIdx, rowTitle));
            line1.addView(num);
            TextView gPlus = stepGlyph("＋");
            gPlus.setOnClickListener(v -> {
                PassCounter.get(this).manualAdjustChapterToday(bid, chIdx, 1);
                refreshAll();
            });
            line1.addView(gPlus);
            TextView labB = new TextView(this);
            labB.setText("遍");
            labB.setTextSize(12.5f);
            labB.setTextColor(getColor(R.color.muted));
            line1.addView(labB);
        }
        root.addView(line1);

        LinearLayout line2 = new LinearLayout(this);
        line2.setOrientation(LinearLayout.HORIZONTAL);
        line2.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        l2.topMargin = dp(5);
        line2.setLayoutParams(l2);
        TextView stats = new TextView(this);
        stats.setText(String.format("%s · %s",
                Store.fmtDurationAt(ct.durationMs, store.speed),
                groupBookId != null ? chapterCardStatText(groupBookId, chapterIndex) : cardStatText(ct)));
        stats.setTextSize(12.5f);
        stats.setTextColor(getColor(R.color.muted));
        stats.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        line2.addView(stats);

        if (ContentRepo.hasContent(ct)) {
            Button btnRead = new Button(this);
            btnRead.setText("阅读");
            btnRead.setTextSize(13);
            btnRead.setTextColor(getColor(R.color.gold));
            btnRead.setPadding(dp(13), 0, dp(13), 0);
            GradientDrawable rb = new GradientDrawable();
            rb.setColor(0x00000000);
            rb.setStroke(dp(1), getColor(R.color.gold));
            rb.setCornerRadius(dp(999));
            btnRead.setBackground(rb);
            btnRead.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
            btnRead.setOnClickListener(v -> openReader(ct));
            line2.addView(btnRead);
        }
        Button btnPlay = new Button(this);
        btnPlay.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        ((LinearLayout.LayoutParams) btnPlay.getLayoutParams()).leftMargin = dp(10);
        if (isCurrent) {
            btnPlay.setBackgroundResource(R.drawable.circle_red);
            btnPlay.setTextColor(0xFFFFFFFF);
            btnPlay.setText(isPlaying ? "❚❚" : "▶");
        } else {
            btnPlay.setBackgroundResource(R.drawable.circle_outline);
            btnPlay.setTextColor(getColor(R.color.accent));
            btnPlay.setText("▶");
        }
        btnPlay.setTextSize(16);
        btnPlay.setOnClickListener(v -> onPlayToggle(ct));
        line2.addView(btnPlay);
        root.addView(line2);

        root.setOnDragListener(trackDragListener);
        return root;
    }

    private static String cnNum(int n) {
        String[] d = {"零", "一", "二", "三", "四", "五", "六", "七", "八", "九"};
        if (n < 10) return d[n];
        if (n < 20) return "十" + (n % 10 == 0 ? "" : d[n % 10]);
        return d[n / 10] + "十" + (n % 10 == 0 ? "" : d[n % 10]);
    }

    // ---------- 拖拽排序（v1.5 改为按曲目区间移动，组整体成块） ----------
    /** 视图 → 它代表的曲目区间 [start, end)：组头＝整组区间，卡片＝[i, i+1)；找不到返回 null */
    private int[] unitOfView(View v) {
        Object tag = v.getTag();
        if (tag instanceof String) {
            String s = (String) tag;
            if (s.startsWith("group:")) {
                String g = s.substring("group:".length());
                int start = -1, end = -1;
                for (int i = 0; i < store.tracks.size(); i++) {
                    if (g.equals(store.tracks.get(i).group)) {
                        if (start < 0) start = i;
                        end = i + 1;
                    } else if (start >= 0) break;
                }
                return start >= 0 ? new int[]{start, end} : null;
            }
            for (int i = 0; i < store.tracks.size(); i++) {
                if (s.equals(store.tracks.get(i).id)) return new int[]{i, i + 1};
            }
        }
        return null;
    }

    /** 把区间 [insertPos) 吸附到组边界：不允许把别的曲目插进一组中间（会把组拆成两截） */
    private int snapInsertPos(List<Track> list, int pos, int[] moving) {
        int i = 0;
        while (i < list.size()) {
            Track t = list.get(i);
            if (t.group == null) { i++; continue; }
            int j = i + 1;
            while (j < list.size() && t.group.equals(list.get(j).group)) j++;
            if (pos > i && pos < j) {
                // 落点在组内部：吸到较近的一端；若移动的正是这一组，回到原位
                if (moving != null && moving[0] == i && moving[1] == j) return i;
                return (pos - i <= j - pos) ? i : j;
            }
            i = j;
        }
        return pos;
    }

    /** 按当前 store.tracks 顺序把已建好的视图重新排进容器（不重建视图，拖拽中不断链） */
    private void rebuildChildOrder() {
        List<View> ordered = new ArrayList<>();
        int n = store.tracks.size();
        int i = 0;
        while (i < n) {
            Track t = store.tracks.get(i);
            if (t.group == null) {
                View c = cardViews.get(t.id);
                if (c != null) ordered.add(c);
                // v1.38.0 单轨分章书的节行跟在主卡之后（与组内篇行同理）
                java.util.List<View> brows = bookRowViews.get(t.id);
                if (brows != null) ordered.addAll(brows);
                i++;
            } else {
                int j = i + 1;
                while (j < n && t.group.equals(store.tracks.get(j).group)) j++;
                View h = groupHeaderViews.get(t.group);
                if (h != null) ordered.add(h);
                java.util.List<View> rows = groupRowViews.get(t.group);
                if (rows != null) ordered.addAll(rows);
                i = j;
            }
        }
        listContainer.removeAllViews();
        java.util.Set<View> seen = java.util.Collections.newSetFromMap(
                new java.util.IdentityHashMap<>());
        for (View v : ordered) {
            // v1.14.1 防护：同一个视图对象只许加一次。万一数据异常（如一组被
            // 拆成两截、两截共用同一组头/行视图），宁可少显示一行，也不要让
            // addView 抛「child already has a parent」直接闪退
            if (seen.add(v)) listContainer.addView(v);
        }
    }

    /**
     * v1.14.1 闪退修复（用户报「每次改变不同经典的顺序时直接闪退」）：
     * 旧版在 ACTION_DRAG_ENTERED 回调里同步 rebuildChildOrder——removeAllViews
     * 再逐个 addView。可是这个回调正跑在框架的拖拽分发调用栈里
     * （ViewGroup.dispatchDragEvent 正在遍历子视图分发同一次拖拽事件），
     * 分发途中增删子视图会让框架的分发状态失效，新版 Android 上必崩；
     * 而不改变顺序的拖动走的是提前返回分支、根本不重排，所以现象恰好是
     * 「一改变顺序就闪退」。数据层逻辑本身没有问题（下标计算与组边界吸附
     * 已经桌面模糊测试 2 万余次事件验证：不越界、不拆组、不重复）。
     * 修法：回调里只改数据顺序（后续 ENTERED 的目标判定只看 tag 与数据、
     * 不看视图位置，立即改是安全的），视图重排 post 到消息队列——当前
     * 分发一结束就执行，用户无感知。
     */
    private void postRebuildChildOrder() {
        if (dragRebuildPosted) return;
        dragRebuildPosted = true;
        listContainer.post(() -> {
            dragRebuildPosted = false;
            rebuildChildOrder();
        });
    }

    /** 卡片与组头共用的拖拽监听：进入某个条目时，把被拖单元整块挪到它之前/之后 */
    private final View.OnDragListener trackDragListener = (v, event) -> {
        View dragged = (View) event.getLocalState();
        switch (event.getAction()) {
            case DragEvent.ACTION_DRAG_STARTED:
                return event.getClipDescription() != null
                        && event.getClipDescription().hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN);
            case DragEvent.ACTION_DRAG_ENTERED: {
                if (dragged == null || dragged == v) return true;
                int[] block = unitOfView(dragged);
                int[] target = unitOfView(v);
                if (block == null || target == null) return true;
                if (target[0] >= block[0] && target[1] <= block[1]) return true; // 在自己块内
                int blockSize = block[1] - block[0];
                // 先在副本上算落点：向下拖放到目标之后、向上拖放到目标之前
                List<Track> copy = new ArrayList<>(store.tracks);
                List<Track> moving = new ArrayList<>(copy.subList(block[0], block[1]));
                copy.subList(block[0], block[1]).clear();
                int insertPos = (block[1] <= target[0])
                        ? target[1] - blockSize : target[0] - (target[0] > block[0] ? blockSize : 0);
                if (block[1] > target[0] && target[0] > block[0]) insertPos = target[0] - blockSize;
                else if (target[0] < block[0]) insertPos = target[0];
                if (block[1] <= target[0]) insertPos = target[1] - blockSize;
                insertPos = Math.max(0, Math.min(insertPos, copy.size()));
                int snapped = snapInsertPos(copy, insertPos, null);
                if (snapped == block[0]) return true; // 位置没变
                copy.addAll(snapped, moving);
                store.tracks.clear();
                store.tracks.addAll(copy);
                // v1.14.1：不在拖拽分发回调里同步重排视图（闪退根因，见
                // postRebuildChildOrder 的说明），延迟到分发结束执行
                postRebuildChildOrder();
                return true;
            }
            case DragEvent.ACTION_DRAG_ENDED:
                if (dragged != null) {
                    dragged.setVisibility(View.VISIBLE);
                    store.saveTracks(); // 顺序落盘
                }
                return true;
            default:
                return true;
        }
    };

    // ---------- 卡片阅读数（v1.12.0 单选 → v1.14.1 多选，总设置页勾选） ----------
    /** 时段键的规范顺序（设置页勾选与卡面显示共用此序） */
    static final String[] CARD_STAT_KEYS = {
            "today", "yesterday", "daybefore", "week", "lastweek", "month", "lastmonth", "total"};

    /** v1.14.1 默认勾选：今日、昨日、上周、本月、上月 */
    private static boolean isDefaultCardStat(String k) {
        return "today".equals(k) || "yesterday".equals(k) || "lastweek".equals(k)
                || "month".equals(k) || "lastmonth".equals(k);
    }

    /**
     * 当前生效的勾选集合（设置页与卡面共用同一口径）：
     * 新键 reader_prefs/cardStats（字符串集合）优先；老用户只有 v1.12.0 的
     * 单选键 cardStat 时，迁移为只含该项的集合（不丢已有设置）；都没有时
     * 用默认五项。返回的是可安全读取的副本。
     */
    static Set<String> cardStatSelection(SharedPreferences p) {
        Set<String> out = new HashSet<>();
        if (p.contains("cardStats")) {
            Set<String> s = p.getStringSet("cardStats", null);
            if (s != null) out.addAll(s);
            return out;
        }
        if (p.contains("cardStat")) {
            out.add(p.getString("cardStat", "today"));
            return out;
        }
        for (String k : CARD_STAT_KEYS) if (isDefaultCardStat(k)) out.add(k);
        return out;
    }

    /** 勾选的时段键按规范顺序排成列表；全不勾时兜底只显示今日（卡面不留空白） */
    private List<String> cardStatKeys() {
        return orderedCardStatKeys(getSharedPreferences("reader_prefs", MODE_PRIVATE));
    }

    /**
     * v1.37.1 勾选时段的规范序列表（唯一读取口）：首页单曲卡、首页篇行、组头与
     * 篇目页整本统计行全部经此取键——勾几个显示几个、顺序一致，不许各页面再
     * 自行拼一份时段清单。
     */
    static List<String> orderedCardStatKeys(SharedPreferences p) {
        Set<String> sel = cardStatSelection(p);
        List<String> out = new ArrayList<>();
        for (String k : CARD_STAT_KEYS) if (sel.contains(k)) out.add(k);
        if (out.isEmpty()) out.add("today");
        return out;
    }

    static String cardStatLabel(String key) {
        // v1.37.1：标签唯一出处收口到 ChapterStatLine.label，单曲卡与分章账统计行共用
        return ChapterStatLine.label(key);
    }

    /** 取数全部走 Store 既有分书分时段口径（前日＝trackCountOn 的前天，与昨日同一原语；
     *  上周/上月用 Store 既有的 trackLastWeek/trackLastMonth，与复制文本同口径） */
    private int cardStatCount(Track t, String key) {
        switch (key) {
            case "yesterday": return store.trackYesterday(t);
            case "daybefore": return store.trackCountOn(t.id, Store.today().minusDays(2));
            case "week": return store.trackThisWeek(t);
            case "lastweek": return store.trackLastWeek(t);
            case "month": return store.trackThisMonth(t);
            case "lastmonth": return store.trackLastMonth(t);
            case "total": return store.trackTotal(t);
            default: return store.trackToday(t);
        }
    }

    /** 小字行：所有勾选时段按规范顺序以「 · 」连接，如「今日 2 遍 · 昨日 1 遍 · 上周 0 遍」。
     *  卡片小字行与篇行统计的 TextView 都不设单行限制，长串自动换行显示、不截断 */
    private String cardStatText(Track t) {
        StringBuilder sb = new StringBuilder();
        for (String k : cardStatKeys()) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(cardStatLabel(k)).append(' ').append(cardStatCount(t, k)).append(" 遍");
        }
        return sb.toString();
    }

    /**
     * v1.37.1 首页篇行统计（分章账口径，与篇目页同账同源）：勾选时段与标签沿用
     * 卡片口径（cardStatKeys/cardStatLabel），数值全部由 ChapterStatsStore 的
     * 逐日数经 ChapterStatLine 派生——手动改数只写分章账，本周/本月/总计随之
     * 增减，不再读 records 老账（此前出现「今日 5 遍、总计 3 遍」即两账之差）。
     */
    private String chapterCardStatText(String bookId, int chapterIndex) {
        ChapterStatsStore stats = ChapterStatsStore.get(this);
        ChapterStatLine.Counts counts = new ChapterStatLine.Counts() {
            @Override public int on(LocalDate d) {
                return stats.chapterSumBetween(bookId, chapterIndex, d, d);
            }
            @Override public int total() {
                return stats.chapterTotal(bookId, chapterIndex)
                        + store.classicBase(bookId, chapterIndex);
            }
        };
        // 拼串与单曲卡同一份逻辑（ChapterStatLine.text）：只显勾选时段
        return ChapterStatLine.text(cardStatKeys(), counts, Store.today());
    }

    private void bindCard(View card, Track t) {
        card.setTag(t.id); // 拖拽排序按 tag 定位曲目区间（见 unitOfView）
        TextView title = card.findViewById(R.id.tvTitle);
        TextView duration = card.findViewById(R.id.tvDuration);
        TextView todayCount = card.findViewById(R.id.tvTodayCount);
        TextView subCounts = card.findViewById(R.id.tvSubCounts);
        TextView lastPos = card.findViewById(R.id.tvLastPos);
        ProgressBar progress = card.findViewById(R.id.progress);
        Button btnPlay = card.findViewById(R.id.btnPlay);
        TextView btnDelete = card.findViewById(R.id.btnDelete);
        TextView btnSettings = card.findViewById(R.id.btnSettings);
        View todayRow = card.findViewById(R.id.todayRow);
        TextView btnMinus = card.findViewById(R.id.btnMinus);
        TextView btnPlus = card.findViewById(R.id.btnPlus);

        title.setText(t.title);
        duration.setText(Store.fmtDurationAt(t.durationMs, store.speed));
        todayCount.setText(String.valueOf(store.trackToday(t)));
        // v1.14.1：小字行显示总设置页勾选的全部时段（带口径标签，如「今日 3 遍 · 上周 1 遍」）
        subCounts.setText(cardStatText(t));
        updateCardProgress(card, t);

        boolean isCurrent = PlayerService.instance != null
                && PlayerService.instance.current != null
                && PlayerService.instance.current.id.equals(t.id);
        boolean isPlaying = isCurrent && PlayerService.instance.isSessionPlaying(); // v1.37.0 会话态
        View root = card.findViewById(R.id.cardRoot);
        if (isCurrent) {
            root.setBackgroundResource(R.drawable.card_bg_playing);
            btnPlay.setBackgroundResource(R.drawable.circle_red);
            btnPlay.setTextColor(0xFFFFFFFF);
            btnPlay.setText(isPlaying ? "❚❚" : "▶");
        } else {
            root.setBackgroundResource(R.drawable.card_bg);
            btnPlay.setBackgroundResource(R.drawable.circle_outline);
            btnPlay.setTextColor(getColor(R.color.accent));
            btnPlay.setText("▶");
        }

        // v1.4 阅读钮：只有配了原文内容包的音频才显示（金色书本），点开阅读页
        Button btnRead = card.findViewById(R.id.btnRead);
        if (ContentRepo.hasContent(t)) {
            btnRead.setVisibility(View.VISIBLE);
            btnRead.setOnClickListener(v -> openReader(t));
        } else {
            btnRead.setVisibility(View.GONE);
        }

        // v1.21.0 章列表入口：有内容包且章数 > 1 的书，卡上进章卡片列表（章即小书）
        Button btnChapters = card.findViewById(R.id.btnChapters);
        String cardBookId = PlanBooks.bookIdOfTrackFull(t);
        ContentRepo.Book cardBook = cardBookId != null ? ContentRepo.load(this, cardBookId) : null;
        if (cardBook != null && cardBook.chapters.size() > 1) {
            btnChapters.setVisibility(View.VISIBLE);
            final String bid = cardBookId;
            btnChapters.setOnClickListener(v -> startActivity(new Intent(this, ChapterListActivity.class)
                    .putExtra(ChapterListActivity.EXTRA_BOOK_ID, bid)));
        } else {
            btnChapters.setVisibility(View.GONE);
        }

        btnPlay.setOnClickListener(v -> onPlayToggle(t));
        btnDelete.setOnClickListener(v -> onDelete(t));
        btnSettings.setOnClickListener(v -> startActivity(
                new Intent(this, TrackSettingsActivity.class)
                        .putExtra(TrackSettingsActivity.EXTRA_TRACK_ID, t.id)));

        // 点「今日 X 遍」区域展开/收起 − ＋ 步进器，手动增减今日遍数（最低 0）
        boolean expanded = expandedSteppers.contains(t.id);
        btnMinus.setVisibility(expanded ? View.VISIBLE : View.GONE);
        btnPlus.setVisibility(expanded ? View.VISIBLE : View.GONE);
        todayRow.setOnClickListener(v -> {
            if (expandedSteppers.contains(t.id)) expandedSteppers.remove(t.id);
            else expandedSteppers.add(t.id);
            buildTrackList();
        });
        btnMinus.setOnClickListener(v -> adjustToday(t, -1));
        btnPlus.setOnClickListener(v -> adjustToday(t, 1));

        // 长按拖动排序：无组曲目可单独拖；组内篇目不单独拖（整组由组头拖动，篇序固定）
        if (t.group == null) {
            card.setOnLongClickListener(v -> {
                ClipData.Item item = new ClipData.Item(t.id);
                ClipData data = new ClipData("track", new String[]{ClipDescription.MIMETYPE_TEXT_PLAIN}, item);
                v.startDragAndDrop(data, new View.DragShadowBuilder(v), v, 0);
                v.setVisibility(View.INVISIBLE);
                return true;
            });
        }
        card.setOnDragListener(trackDragListener);
    }

    private void updateCardProgress(View card, Track t) {
        ProgressBar progress = card.findViewById(R.id.progress);
        TextView lastPos = card.findViewById(R.id.tvLastPos);
        // 位置口径（导入阅读器第 3 步，按书一份）：正在装载的曲目用其实时镜像；
        // 其余曲目查本书位置——正是这条音频产生的才显「上次听到」（论语一书一条，
        // 只有上次听的那一篇显示），点它会从这里续播（PlayerService.playFromUser）。
        long pos = 0;
        boolean hasPos = false;
        PlayerService svc = PlayerService.instance;
        if (svc != null && svc.current != null && svc.current.id.equals(t.id)) {
            pos = t.positionMs;
            hasPos = true;
        } else {
            BookPositionTable.Rec lp = BookPosition.forTrack(this, t);
            if (lp != null) {
                pos = lp.posMs;
                hasPos = true;
            }
        }
        if (t.durationMs > 0) {
            progress.setProgress((int) Math.min(1000, pos * 1000 / t.durationMs));
        } else {
            progress.setProgress(0);
        }
        lastPos.setText(hasPos ? "上次听到 " + Store.fmtTimeAt(pos, store.speed) : "");
    }

    // ---------- 页面切换（v1.21.0 底部三栏：0 听读 / 1 复习 / 2 阅读计划） ----------
    private void showPage(int page) {
        if (speedPanel != null) speedPanel.collapse(); // v1.33.0 切页收起倍速滑杆（状态表 5）
        if (speedRow != null) speedRow.setVisibility(View.GONE); // v1.46.0 倍速面板随切页收起
        curPage = page;
        showingCalendar = page == 2;
        if (page != 1) reviewForceWeak = false;
        pagePlay.setVisibility(page == 0 ? View.VISIBLE : View.GONE);
        pageReviewWrap.setVisibility(page == 1 ? View.VISIBLE : View.GONE);
        pagePlan.setVisibility(page == 2 ? View.VISIBLE : View.GONE);
        Button[] navs = {navPlay, navReview, navPlan};
        for (int i = 0; i < navs.length; i++) {
            boolean on = i == page;
            navs[i].setTextColor(getColor(on ? R.color.accent : R.color.muted));
            navs[i].setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
            navs[i].setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(
                    getColor(on ? R.color.accent : R.color.muted)));
        }
        if (page == 1) { styleReviewTabs(); loadReviewPage(); }
        if (page == 2) {
            buildPlanPage();
            buildCalendar();
        }
    }

    // ---------- v1.21.0 阅读计划页 ----------

    private TextView planText(String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setTextColor(getColor(color));
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        return tv;
    }

    private TextView planTextLp(String text, float sp, int color, boolean bold, int topMargin) {
        TextView tv = planText(text, sp, color, bold);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topMargin);
        tv.setLayoutParams(lp);
        return tv;
    }

    private View planCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.card_bg);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        card.setLayoutParams(lp);
        return card;
    }

    /** 阅读计划页上半（下半诵读日历在布局里、由 buildCalendar 填充，口径不改） */
    private void buildPlanPage() {
        if (planContainer == null) return;
        planContainer.removeAllViews();
        PlanStore ps = PlanStore.get(this);
        PlanData plan = ps.plan();
        LocalDate today = LocalDate.now();
        if (plan == null || PlanData.STATUS_FINISHED.equals(plan.status)) {
            if (plan != null) {
                planContainer.addView(planTextLp("上一个计划已结束", 13, R.color.muted, false, 2));
            }
            LinearLayout card = (LinearLayout) planCard();
            card.addView(planText("9621 读经大挑战", 19, R.color.ink, true));
            card.addView(planTextLp("九个月内读完 · 六本书 · 每本 21 遍", 13.5f, R.color.muted, false, 6));
            card.addView(planTextLp("大学 · 中庸 · 论语 · 孟子 · 坛经 · 道德经", 13.5f, R.color.muted, false, 2));
            TextView use = planTextLp("选用这个计划", 15, R.color.accent, true, 12);
            use.setGravity(Gravity.CENTER);
            use.setOnClickListener(v -> startActivity(new Intent(this, PlanEditActivity.class)
                    .putExtra(PlanEditActivity.EXTRA_MODE, PlanEditActivity.MODE_PRESET)));
            card.addView(use);
            planContainer.addView(card);

            LinearLayout custom = (LinearLayout) planCard();
            custom.addView(planText("自定计划", 17, R.color.ink, true));
            custom.addView(planTextLp("按自己的书目、遍数与期限排", 13.5f, R.color.muted, false, 4));
            custom.setOnClickListener(v -> startActivity(new Intent(this, PlanEditActivity.class)
                    .putExtra(PlanEditActivity.EXTRA_MODE, PlanEditActivity.MODE_CUSTOM)));
            planContainer.addView(custom);
            return;
        }

        PlanEngine.Result res = ps.compute(today);
        ps.persistDerived(res);
        boolean paused = PlanData.STATUS_PAUSED.equals(plan.status);

        // 头部
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = planText(plan.name, 20, R.color.ink, true);
        name.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        head.addView(name);
        TextView settings = planText("设置", 13.5f, R.color.muted, false);
        settings.setBackgroundResource(R.drawable.pill_outline);
        settings.setPadding(dp(12), dp(6), dp(12), dp(6));
        settings.setOnClickListener(v -> startActivity(new Intent(this, PlanEditActivity.class)
                .putExtra(PlanEditActivity.EXTRA_MODE, PlanEditActivity.MODE_SETTINGS)));
        head.addView(settings);
        planContainer.addView(head);

        LocalDate dl = LocalDate.parse(plan.deadline);
        planContainer.addView(planTextLp("截止 " + dl.getYear() + " 年 " + dl.getMonthValue()
                + " 月 " + dl.getDayOfMonth() + " 日 · 还剩 " + Math.max(0, res.remainingDays) + " 天",
                13.5f, R.color.muted, false, 6));
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(res.totalProgressPct);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(getColor(R.color.accent)));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
        blp.topMargin = dp(10);
        bar.setLayoutParams(blp);
        planContainer.addView(bar);
        planContainer.addView(planTextLp("总进度 " + res.totalProgressPct + "%", 13, R.color.muted, false, 4));
        String statusLine;
        if (paused) {
            statusLine = "已暂停";
        } else if (res.finished) {
            statusLine = "已读完";
        } else if (res.pace == PlanEngine.Pace.SLOW) {
            statusLine = "慢于节奏 · 预计晚 " + res.lateDays + " 天";
        } else {
            String verb = res.pace == PlanEngine.Pace.FAST ? "比节奏快" : "正好在节奏上";
            LocalDate pf = res.predictedFinish;
            statusLine = verb + (pf != null ? " · 预计 " + pf.getYear() + " 年 " + pf.getMonthValue()
                    + " 月 " + pf.getDayOfMonth() + " 日读毕" : "");
        }
        planContainer.addView(planTextLp(statusLine, 14.5f, R.color.ink, false, 6));

        // 今日块
        planContainer.addView(planTextLp("今 日", 13, R.color.accent, true, 20));
        if (paused) {
            planContainer.addView(planTextLp("计划暂停中 · 到设置里恢复", 15, R.color.muted, false, 6));
        } else if (res.currentStage < 0) {
            planContainer.addView(planTextLp("六本书都读完了", 15, R.color.ink, false, 6));
        } else {
            buildPlanTodayBlock(ps, plan, res, today);
        }

        // 阶段表
        planContainer.addView(planTextLp("阶 段", 13, R.color.accent, true, 20));
        ChapterStatsStore stats = ChapterStatsStore.get(this);
        for (int i = 0; i < plan.stages.size(); i++) {
            PlanData.Stage st = plan.stages.get(i);
            int done = res.donePerStage.get(i);
            boolean completed = res.completedPerStage.get(i);
            boolean avail = PlanBooks.isAvailable(this, st.bookId);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(8);
            row.setLayoutParams(rlp);
            TextView nm = planText("《" + st.bookTitle + "》", 15.5f, R.color.ink, false);
            nm.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            row.addView(nm);
            String right;
            if (completed) right = "已完成 ✓";
            else if (i == res.currentStage) {
                int curPass = st.totalUnits > 0
                        ? Math.min(st.totalPasses, done * st.totalPasses / st.totalUnits + 1) : 1;
                right = st.isZhang() ? "进行中 · 第 " + curPass + " 遍" : "第 " + curPass + " 遍 · 进行中";
            } else if (!avail) right = "还没下载 · 手动记录 ›";
            else right = "0 / " + st.totalPasses + " 遍";
            row.addView(planText(right, 13.5f, completed ? R.color.accent : R.color.muted, false));
            if (!completed) {
                final int stageIdx = i;
                if (!avail) {
                    // v1.23.0：未下载阶段整行可点 → 手动记录弹层（v1.21.0 时只有文字、点不动）
                    row.setOnClickListener(v -> showManualRecordDialog(ps, plan, res, stageIdx, today));
                } else {
                    // 已下载阶段行 → 章卡片（与书卡「章」入口同一去处）
                    row.setOnClickListener(v -> startActivity(new Intent(this, ChapterListActivity.class)
                            .putExtra(ChapterListActivity.EXTRA_BOOK_ID, st.bookId)));
                }
            }
            planContainer.addView(row);
            if (st.isZhang()) {
                planContainer.addView(planTextLp("细账 " + done + " / " + st.totalUnits + " "
                        + st.unitName + "·遍（见章卡片）", 12, R.color.muted, false, 1));
            }
        }
        if ("preset9621".equals(plan.source)) {
            planContainer.addView(planTextLp("原表建议节奏  大学 5 遍/天 · 中庸 3 遍/天 · 论语 5 遍/章/天"
                    + " · 孟子 3 遍/章/天 · 坛经 5 遍/章/天 · 道德经 10 遍/5 章/天", 11.5f, R.color.muted, false, 12));
        }
        planContainer.addView(planTextLp("整轨自然播完才计一遍 · 跟读遍也算 · 章级播到章尾记一遍",
                11.5f, R.color.muted, false, 4));

        // 近况热力格
        planContainer.addView(planTextLp("近 况", 13, R.color.accent, true, 20));
        GridLayout heat = new GridLayout(this);
        heat.setColumnCount(14);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(8);
        heat.setLayoutParams(hlp);
        int cellW = (getResources().getDisplayMetrics().widthPixels - dp(32) - dp(26)) / 14;
        for (int back = 97; back >= 0; back--) {
            LocalDate d = today.minusDays(back);
            int total = store.totalCountOn(d) + manualUnitsOn(ps, d) + docUnitsOn(d);
            TextView cell = new TextView(this);
            GridLayout.LayoutParams clp = new GridLayout.LayoutParams();
            clp.width = cellW - dp(2);
            clp.height = cellW - dp(2);
            clp.setMargins(0, 0, dp(2), dp(2));
            cell.setLayoutParams(clp);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(2));
            int color = total <= 0 ? 0xFFECE7DB : total <= 2 ? 0xFFDCE3D0
                    : total <= 4 ? 0xFFB9C9A4 : total <= 8 ? 0xFF8FAE7E : 0xFF6E9463;
            g.setColor(color);
            if (d.equals(today)) g.setStroke(dp(2), getColor(R.color.accent));
            cell.setBackground(g);
            heat.addView(cell);
        }
        planContainer.addView(heat);
    }

    private int manualUnitsOn(PlanStore ps, LocalDate date) {
        PlanData plan = ps.plan();
        if (plan == null) return 0;
        Map<Integer, Integer> m = plan.manualEntries.get(date.toString());
        if (m == null) return 0;
        int sum = 0;
        for (int v : m.values()) sum += v;
        return sum;
    }

    /**
     * 导入文档某日的遍数（计划页热力格的第三个加数，第 5 步，拍板 A）：文档遍数只落
     * chapter_stats 章账、不进 records 曲目账，热力格的曲目合计天然漏掉它们，这里按
     * 登记表（含墓碑——删书不删账）逐本补上。只补 ud_ 文档，不动内置书口径：
     * 内置书的章账与曲目账是同一遍的两面，掺进来会重复计。
     */
    private int docUnitsOn(LocalDate date) {
        ChapterStatsStore stats = ChapterStatsStore.get(this);
        int sum = 0;
        for (DocRegistry.Entry e : DocStore.get(this).all()) {
            sum += stats.bookTotalOn(e.bookId, date);
        }
        return sum;
    }

    /** 导入文档在日期区间内的遍数合计（日历页「本月共听」用，口径同 docUnitsOn） */
    private int docUnitsBetween(LocalDate from, LocalDate to) {
        ChapterStatsStore stats = ChapterStatsStore.get(this);
        int sum = 0;
        for (DocRegistry.Entry e : DocStore.get(this).all()) {
            sum += stats.bookSumBetween(e.bookId, from, to);
        }
        return sum;
    }

    private void buildPlanTodayBlock(PlanStore ps, PlanData plan, PlanEngine.Result res, LocalDate today) {
        final int ci = res.currentStage;
        PlanData.Stage st = plan.stages.get(ci);
        boolean avail = PlanBooks.isAvailable(this, st.bookId);
        int target = res.todaySuggestionUnits;
        int done = res.todayDone;
        if (target > 0 && done >= target) {
            planContainer.addView(planTextLp("今日建议已完成", 16, R.color.ink, true, 6));
        } else if (st.isZhang()) {
            planContainer.addView(planTextLp("《" + st.bookTitle + "》 建议 读 " + res.todayK + " "
                    + st.unitName + " · 每" + st.unitName + " " + res.todayN + " 遍", 16, R.color.ink, false, 6));
            String zhangLine = "已记 " + done + " " + st.unitName + "·遍"
                    + (target > done ? " · 还差 " + (target - done) + " " + st.unitName + "·遍" : "");
            long passMsZ = PlanBooks.bookPassDurationMs(store, st.bookId);
            if (target > done && passMsZ > 0 && st.totalUnits > 0 && store.speed > 0) {
                long mins = Math.round((double) passMsZ / st.totalUnits * (target - done)
                        / 60000.0 / store.speed);
                zhangLine += " · 约 " + Math.max(1, mins) + " 分钟";
            }
            planContainer.addView(planTextLp(zhangLine, 13.5f, R.color.muted, false, 2));
        } else {
            planContainer.addView(planTextLp("《" + st.bookTitle + "》 建议 " + target + " 遍 · 已读 "
                    + done + " 遍", 16, R.color.ink, false, 6));
            if (target > done) {
                String extra = "还差 " + (target - done) + " 遍";
                long passMs = PlanBooks.bookPassDurationMs(store, st.bookId);
                if (passMs > 0 && store.speed > 0) {
                    long mins = Math.round(passMs * (target - done) / 60000.0 / store.speed);
                    extra += " · 约 " + Math.max(1, mins) + " 分钟";
                }
                planContainer.addView(planTextLp(extra, 13.5f, R.color.muted, false, 2));
            }
            // 每单位一圆，满者朱砂（建议量过大时只画到达标线所需，封顶 30 枚防版面失控）
            if (target > 0 && target <= 30) {
                LinearLayout dots = new LinearLayout(this);
                dots.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                dlp.topMargin = dp(8);
                dots.setLayoutParams(dlp);
                for (int i = 0; i < target; i++) {
                    TextView dot = new TextView(this);
                    GradientDrawable g = new GradientDrawable();
                    g.setShape(GradientDrawable.OVAL);
                    if (i < done) g.setColor(getColor(R.color.accent));
                    else { g.setColor(0x00000000); g.setStroke(dp(1), 0xFFB9B1A2); }
                    dot.setBackground(g);
                    LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(dp(13), dp(13));
                    lp2.rightMargin = dp(6);
                    dot.setLayoutParams(lp2);
                    dots.addView(dot);
                }
                planContainer.addView(dots);
            }
        }
        // 覆盖提示：阶段将满且有未读章（只提示不拦截；仅章账可查的书）
        if (st.isZhang() && avail && st.totalUnits > 0
                && res.donePerStage.get(ci) * 5 >= st.totalUnits * 4) {
            ChapterStatsStore stats = ChapterStatsStore.get(this);
            int unread = 0;
            for (int c = 0; c < st.chapterCount; c++) {
                if (stats.chapterTotal(st.bookId, c) <= 0) unread++;
            }
            if (unread > 0) {
                planContainer.addView(planTextLp("还有 " + unread + " " + st.unitName + "未读过",
                        12.5f, R.color.muted, false, 6));
            }
        }
        // 手动入账入口
        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(10);
        btns.setLayoutParams(blp);
        if (!avail) {
            TextView doneBtn = planText("今日已按建议读完", 13.5f, R.color.ink, false);
            doneBtn.setBackgroundResource(R.drawable.pill_outline);
            doneBtn.setPadding(dp(12), dp(7), dp(12), dp(7));
            doneBtn.setOnClickListener(v -> {
                ps.addManualToday(ci, target, today);
                buildPlanPage();
                buildPlanBand();
            });
            btns.addView(doneBtn);
        }
        TextView noteBtn = planText("记一笔", 13.5f, R.color.ink, false);
        noteBtn.setBackgroundResource(R.drawable.pill_outline);
        noteBtn.setPadding(dp(12), dp(7), dp(12), dp(7));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.leftMargin = dp(8);
        noteBtn.setLayoutParams(nlp);
        noteBtn.setOnClickListener(v -> showPlanNoteDialog(ps, st, ci, today));
        btns.addView(noteBtn);
        planContainer.addView(btns);
    }

    /**
     * v1.23.0 未下载书手动记录弹层：现状一行＋「今日已按建议读完」整额入账＋
     * 自定义一笔＋最近记录（可删最近一笔）。入账全走 PlanStore.addManualOn →
     * plan.json manualEntries（与 v1.21.0 今日块同一账本），记完即重建计划页。
     * 「今日已按建议读完」的量：该阶段是当前阶段时用引擎今日建议；非当前阶段
     * 引擎不给今日建议，按 PlanEngine.stageDailySuggestion 每日基准量整额入账。
     */
    private void showManualRecordDialog(PlanStore ps, PlanData plan, PlanEngine.Result res,
                                        int stageIdx, LocalDate today) {
        PlanData.Stage st = plan.stages.get(stageIdx);
        int done = res.donePerStage.get(stageIdx);
        String unitLabel = st.isZhang() ? st.unitName + "·遍" : "遍";
        long shareSum = 0;
        for (int i = 0; i < plan.stages.size(); i++)
            if (!res.completedPerStage.get(i)) shareSum += Math.max(0, plan.stages.get(i).shareDays);
        final int sugg = stageIdx == res.currentStage
                ? res.todaySuggestionUnits
                : PlanEngine.stageDailySuggestion(st, done, shareSum, res.remainingDays);
        // 整额入账（与 v1.21.0 今日块旧钮同口径）：点一次记满今日建议量，不做差额补足
        final boolean suggDone = sugg <= 0
                || (stageIdx == res.currentStage && res.todayDone >= sugg);

        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(10), dp(20), dp(4));
        String status;
        if (st.isZhang()) {
            status = "《" + st.bookTitle + "》共 " + st.chapterCount + " " + st.unitName
                    + " · 已记 " + done + " / " + st.totalUnits + " " + unitLabel;
        } else {
            status = "《" + st.bookTitle + "》· 已记 " + done + " / " + st.totalUnits + " " + unitLabel;
        }
        form.addView(planText(status, 14.5f, R.color.ink, false));
        form.addView(planTextLp("今日建议 " + sugg + " " + unitLabel, 13, R.color.muted, false, 6));

        final android.app.AlertDialog[] dlg = new android.app.AlertDialog[1];
        TextView doneBtn = planText("今日已按建议读完", 15, R.color.ink, true);
        doneBtn.setGravity(Gravity.CENTER);
        doneBtn.setBackgroundResource(R.drawable.pill_outline);
        doneBtn.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams dblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dblp.topMargin = dp(10);
        doneBtn.setLayoutParams(dblp);
        if (suggDone) {
            doneBtn.setText("今日建议已记完");
            doneBtn.setTextColor(getColor(R.color.muted));
        } else {
            doneBtn.setOnClickListener(v -> {
                ps.addManualOn(stageIdx, sugg, today);
                Toast.makeText(this, "已记 " + sugg + " " + unitLabel, Toast.LENGTH_SHORT).show();
                if (dlg[0] != null) dlg[0].dismiss();
                buildPlanPage();
                buildPlanBand();
            });
        }
        form.addView(doneBtn);

        // 自定义一笔
        final EditText first = new EditText(this);
        first.setInputType(InputType.TYPE_CLASS_NUMBER);
        first.setTextSize(16);
        final EditText second = new EditText(this);
        second.setInputType(InputType.TYPE_CLASS_NUMBER);
        second.setTextSize(16);
        if (st.isZhang()) {
            first.setHint("读了几" + st.unitName + "（如 1）");
            second.setHint("每" + st.unitName + "几遍（如 " + Math.max(1, st.passesPerChapter) + "）");
            form.addView(first);
            form.addView(second);
        } else {
            first.setHint("读了几遍");
            form.addView(first);
        }
        TextView noteBtn = planText("记一笔", 14.5f, R.color.ink, false);
        noteBtn.setGravity(Gravity.CENTER);
        noteBtn.setBackgroundResource(R.drawable.pill_outline);
        noteBtn.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams nlp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp2.topMargin = dp(8);
        noteBtn.setLayoutParams(nlp2);
        noteBtn.setOnClickListener(v -> {
            int a = parsePlanInt(first.getText().toString(), 0);
            int units = st.isZhang() ? a * parsePlanInt(second.getText().toString(), 0) : a;
            if (units <= 0) {
                Toast.makeText(this, "没有填数量", Toast.LENGTH_SHORT).show();
                return;
            }
            ps.addManualOn(stageIdx, units, today);
            Toast.makeText(this, "已记 " + units + " " + unitLabel, Toast.LENGTH_SHORT).show();
            if (dlg[0] != null) dlg[0].dismiss();
            buildPlanPage();
            buildPlanBand();
        });
        form.addView(noteBtn);

        // 最近记录（手动账，日期倒序，最多 5 条）＋删最近一笔
        List<Map.Entry<String, Integer>> recent = manualEntriesForStage(plan, stageIdx);
        if (!recent.isEmpty()) {
            form.addView(planTextLp("最近记录", 13, R.color.accent, true, 14));
            int shown = 0;
            for (Map.Entry<String, Integer> e : recent) {
                if (shown++ >= 5) break;
                LocalDate d = LocalDate.parse(e.getKey());
                form.addView(planTextLp(d.getMonthValue() + "月" + d.getDayOfMonth() + "日 · "
                        + e.getValue() + " " + unitLabel + " · 手动", 13.5f, R.color.muted, false, 2));
            }
            Map.Entry<String, Integer> last = recent.get(0);
            TextView delBtn = planText("删最近一笔", 13.5f, R.color.accent, false);
            LinearLayout.LayoutParams dlp2 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp2.topMargin = dp(8);
            delBtn.setLayoutParams(dlp2);
            delBtn.setOnClickListener(v -> {
                ps.addManualOn(stageIdx, -last.getValue(), LocalDate.parse(last.getKey()));
                Toast.makeText(this, "已删最近一笔", Toast.LENGTH_SHORT).show();
                if (dlg[0] != null) dlg[0].dismiss();
                buildPlanPage();
                buildPlanBand();
            });
            form.addView(delBtn);
        }

        dlg[0] = new AlertDialog.Builder(this)
                .setTitle("手动记录 · 《" + st.bookTitle + "》")
                .setView(form)
                .setNegativeButton("关闭", null)
                .create();
        dlg[0].show();
    }

    /** 某阶段的手动入账明细（日期倒序） */
    private List<Map.Entry<String, Integer>> manualEntriesForStage(PlanData plan, int stageIdx) {
        List<Map.Entry<String, Integer>> out = new ArrayList<>();
        for (Map.Entry<String, Map<Integer, Integer>> e : plan.manualEntries.entrySet()) {
            Integer v = e.getValue().get(stageIdx);
            if (v != null && v != 0) out.add(new java.util.AbstractMap.SimpleEntry<>(e.getKey(), v));
        }
        out.sort((a, b) -> b.getKey().compareTo(a.getKey()));
        return out;
    }

    private void showPlanNoteDialog(PlanStore ps, PlanData.Stage st, int stageIdx, LocalDate today) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), 0);
        final EditText first = new EditText(this);
        first.setInputType(InputType.TYPE_CLASS_NUMBER);
        first.setTextSize(16);
        final EditText second = new EditText(this);
        second.setInputType(InputType.TYPE_CLASS_NUMBER);
        second.setTextSize(16);
        if (st.isZhang()) {
            first.setHint("读了几" + st.unitName + "（如 1）");
            second.setHint("每" + st.unitName + "几遍（如 " + Math.max(1, st.passesPerChapter) + "）");
            form.addView(first);
            form.addView(second);
        } else {
            first.setHint("读了几遍");
            form.addView(first);
        }
        new AlertDialog.Builder(this)
                .setTitle("记一笔 · 《" + st.bookTitle + "》")
                .setView(form)
                .setNegativeButton("取消", null)
                .setPositiveButton("记下", (d, w) -> {
                    int a = parsePlanInt(first.getText().toString(), 0);
                    int units;
                    if (st.isZhang()) {
                        int b = parsePlanInt(second.getText().toString(), 0);
                        units = a * b;
                    } else units = a;
                    if (units <= 0) {
                        Toast.makeText(this, "没有填数量", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    ps.addManualToday(stageIdx, units, today);
                    Toast.makeText(this, "已记 " + units + (st.isZhang() ? " " + st.unitName + "·遍" : " 遍"),
                            Toast.LENGTH_SHORT).show();
                    buildPlanPage();
                    buildPlanBand();
                })
                .show();
    }

    private int parsePlanInt(String s, int fallback) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return fallback; }
    }

    /** 首页今日进度带（候选 A）：仅 active 计划时渲染，点按跳阅读计划页 */
    private void buildPlanBand() {
        if (todayPlanBand == null) return;
        todayPlanBand.removeAllViews();
        PlanStore ps = PlanStore.get(this);
        PlanData plan = ps.plan();
        if (plan == null || !PlanData.STATUS_ACTIVE.equals(plan.status)) {
            todayPlanBand.setVisibility(View.GONE);
            return;
        }
        PlanEngine.Result res = ps.compute(LocalDate.now());
        if (res == null || res.currentStage < 0) {
            todayPlanBand.setVisibility(View.GONE);
            return;
        }
        PlanData.Stage st = plan.stages.get(res.currentStage);
        int target = res.todaySuggestionUnits;
        int done = res.todayDone;
        boolean finishedToday = target > 0 && done >= target;
        TextView line = new TextView(this);
        line.setTextSize(14);
        line.setTextColor(getColor(R.color.ink));
        String txt;
        if (st.isZhang()) {
            txt = "今日 《" + st.bookTitle + "》 建议 读 " + res.todayK + " " + st.unitName
                    + " · 每" + st.unitName + " " + res.todayN + " 遍 · 已记 " + done + " "
                    + st.unitName + "·遍" + (finishedToday ? "" : " · 还差 " + Math.max(0, target - done)
                    + " " + st.unitName + "·遍");
        } else {
            txt = "今日 《" + st.bookTitle + "》 建议 " + target + " 遍 · 已读 " + done + " 遍"
                    + (finishedToday ? "" : " · 还差 " + Math.max(0, target - done) + " 遍");
        }
        line.setText(txt);
        todayPlanBand.addView(line);
        if (finishedToday) {
            TextView check = new TextView(this);
            check.setText("✓");
            check.setTextSize(13);
            check.setTextColor(0xFF8FAE7E);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.leftMargin = dp(6);
            // 放在同一行：重组为横行
            todayPlanBand.removeAllViews();
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            line.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            row.addView(line);
            row.addView(check);
            todayPlanBand.addView(row);
        }
        // 极细进度线：朱砂只走已完成段
        LinearLayout lineBar = new LinearLayout(this);
        lineBar.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
        llp.topMargin = dp(6);
        lineBar.setLayoutParams(llp);
        int totalW = Math.max(1, target);
        View fill = new View(this);
        fill.setBackgroundColor(getColor(R.color.accent));
        fill.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT,
                Math.min(done, totalW)));
        lineBar.addView(fill);
        View rest = new View(this);
        rest.setBackgroundColor(0xFFE9E2D6);
        rest.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(0, totalW - Math.min(done, totalW))));
        lineBar.addView(rest);
        todayPlanBand.addView(lineBar);
        todayPlanBand.setVisibility(View.VISIBLE);
        todayPlanBand.setOnClickListener(v -> showPage(2));
    }

    // ---------- v1.16.0 复习页 ----------

    /** 书名展示：内容包 title 若没带书名号则补上 */
    private static String bookTitleOf(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        return raw.startsWith("《") ? raw : "《" + raw + "》";
    }

    /** 组装复习页数据：识读统计（书→字→小句行）＋笔记（倒序） */
    private JSONObject buildReviewJson() {
        JSONObject root = new JSONObject();
        try {
            // —— 不熟练的字 ——
            // v1.18.0 复习页分档：主列表＝确定错＋四类高权重字中被报过的；
            // dual 单列人工确认区；doubt（低先验单引擎）折叠；DEL 单列折叠。
            Map<String, Map<String, List<ReciteStatsV2.Record>>> byBook = new HashMap<>();
            JSONArray dualArr = new JSONArray();
            JSONArray doubtArr = new JSONArray();
            for (ReciteStatsV2.Record r : ReciteStatsV2.get(this).allRecords()) {
                boolean highCat = com.ti.songdu.recite.PriorTable.isHighCategory(r.category);
                if ("confirmed".equals(r.tier) || highCat && !"dual".equals(r.tier)
                        && !"doubt".equals(r.tier)) {
                    byBook.computeIfAbsent(r.bookId, k -> new HashMap<>())
                            .computeIfAbsent(r.hanzi, k -> new ArrayList<>())
                            .add(r);
                } else if ("dual".equals(r.tier)) {
                    JSONObject dobj = new JSONObject();
                    dobj.put("key", r.key());
                    dobj.put("bookId", r.bookId);
                    dobj.put("hanzi", r.hanzi);
                    dobj.put("pyToned", r.pyToned);
                    dobj.put("heardMain", r.heardMain);
                    dobj.put("clauseText", r.clauseText);
                    dobj.put("posInClause", Math.max(0, r.ci - r.clauseHanziStart));
                    dobj.put("sentId", r.sentId);
                    dobj.put("count", r.count);
                    dobj.put("score", r.score);
                    dualArr.put(dobj);
                } else if ("doubtHigh".equals(r.tier)) {
                    // 存疑·高（非高权重字）：不进主列表，与存疑一同折叠
                    JSONObject dobj = new JSONObject();
                    dobj.put("bookId", r.bookId);
                    dobj.put("hanzi", r.hanzi);
                    dobj.put("pyToned", r.pyToned);
                    dobj.put("heardMain", r.heardMain);
                    dobj.put("clauseText", r.clauseText);
                    dobj.put("posInClause", Math.max(0, r.ci - r.clauseHanziStart));
                    dobj.put("sentId", r.sentId);
                    dobj.put("count", r.count);
                    doubtArr.put(dobj);
                } else {
                    JSONObject dobj = new JSONObject();
                    dobj.put("bookId", r.bookId);
                    dobj.put("hanzi", r.hanzi);
                    dobj.put("pyToned", r.pyToned);
                    dobj.put("heardMain", r.heardMain);
                    dobj.put("clauseText", r.clauseText);
                    dobj.put("posInClause", Math.max(0, r.ci - r.clauseHanziStart));
                    dobj.put("sentId", r.sentId);
                    dobj.put("count", r.count);
                    doubtArr.put(dobj);
                }
            }
            root.put("dual", dualArr);
            root.put("doubt", doubtArr);
            JSONArray delArr = new JSONArray();
            for (ReciteStatsV2.Del d : ReciteStatsV2.get(this).allDels()) {
                JSONObject dobj = new JSONObject();
                dobj.put("bookId", d.bookId);
                dobj.put("hanzi", d.hanzi);
                dobj.put("pyToned", d.pyToned);
                dobj.put("clauseText", d.clauseText);
                dobj.put("sentId", d.sentId);
                dobj.put("count", d.count);
                delArr.put(dobj);
            }
            root.put("dels", delArr);
            List<String> bookIds = new ArrayList<>(byBook.keySet());
            // 书序：大学、中庸、论语在前，其余按最近出错时间倒序
            Map<String, Long> bookLast = new HashMap<>();
            for (String bid : bookIds) {
                long mx = 0;
                for (List<ReciteStatsV2.Record> rs : byBook.get(bid).values()) {
                    for (ReciteStatsV2.Record r : rs) mx = Math.max(mx, r.lastTs);
                }
                bookLast.put(bid, mx);
            }
            List<String> canon = new ArrayList<>();
            for (String c : new String[]{"daxue", "zhongyong", "lunyu"}) {
                if (bookIds.contains(c)) canon.add(c);
            }
            bookIds.removeAll(canon);
            bookIds.sort((a, b) -> Long.compare(bookLast.get(b), bookLast.get(a)));
            canon.addAll(bookIds);

            JSONArray booksArr = new JSONArray();
            for (String bid : canon) {
                ContentRepo.Book bk = ContentRepo.load(this, bid);
                JSONObject bo = new JSONObject();
                bo.put("bookId", bid);
                bo.put("title", bookTitleOf(bk != null ? bk.title : bid));
                Map<String, List<ReciteStatsV2.Record>> byChar = byBook.get(bid);
                List<String> chars = new ArrayList<>(byChar.keySet());
                Map<String, Integer> charTotal = new HashMap<>();
                int bookTotal = 0;
                for (String hz : chars) {
                    int t = 0;
                    for (ReciteStatsV2.Record r : byChar.get(hz)) t += r.count;
                    charTotal.put(hz, t);
                    bookTotal += t;
                }
                chars.sort((a, b) -> Integer.compare(charTotal.get(b), charTotal.get(a)));
                bo.put("total", bookTotal);
                JSONArray charsArr = new JSONArray();
                for (String hz : chars) {
                    JSONObject co = new JSONObject();
                    co.put("hanzi", hz);
                    co.put("total", charTotal.get(hz));
                    List<ReciteStatsV2.Record> rs = new ArrayList<>(byChar.get(hz));
                    rs.sort((a, b) -> Long.compare(b.lastTs, a.lastTs));
                    JSONArray rowsArr = new JSONArray();
                    for (ReciteStatsV2.Record r : rs) {
                        JSONObject ro = new JSONObject();
                        ro.put("clauseText", r.clauseText);
                        ro.put("posInClause", Math.max(0, r.ci - r.clauseHanziStart));
                        ro.put("pyToned", r.pyToned);
                        ro.put("sentId", r.sentId);
                        ro.put("count", r.count);
                        rowsArr.put(ro);
                    }
                    co.put("rows", rowsArr);
                    charsArr.put(co);
                }
                bo.put("chars", charsArr);
                booksArr.put(bo);
            }
            root.put("books", booksArr);

            // —— 我的笔记（v1.23.0：独立「笔记」页签，聚合口径在 NotesDigest） ——
            // 只汇 note 正文非空者；按书分组、组内按 flat 句序；位置标签在此补齐
            root.put("tab", reviewTabWeak() ? "weak" : "notes");
            java.text.SimpleDateFormat df = new java.text.SimpleDateFormat(
                    "M月d日", java.util.Locale.CHINA);
            List<NotesDigest.Entry> entries = new ArrayList<>();
            for (NotesStore.Item it : NotesStore.get(this).allDesc()) {
                NotesDigest.Entry e = new NotesDigest.Entry();
                e.bookId = it.bookId;
                e.chapterId = it.chapterId;
                e.sentId = it.sentId;
                e.sentText = it.displayText(); // 多句笔记显示整段
                e.flat = it.flat;
                e.mark = it.mark;
                e.note = it.note == null ? "" : it.note;
                e.tags = new ArrayList<>(it.tags);
                e.updatedAt = it.updatedAt;
                ContentRepo.Book bk = ContentRepo.load(this, it.bookId);
                PlanBooks.BookInfo info = PlanBooks.infoOf(it.bookId);
                e.bookTitle = bookTitleOf(bk != null ? bk.title
                        : (info != null ? info.title : it.bookId));
                String unit = info != null && info.unitName != null && !info.unitName.isEmpty()
                        ? info.unitName : "章";
                String pos = "";
                if (bk != null && it.chapterId != null && !it.chapterId.isEmpty()) {
                    for (int ci2 = 0; ci2 < bk.chapters.size(); ci2++) {
                        ContentRepo.Chapter ch = bk.chapters.get(ci2);
                        if (it.chapterId.equals(ch.id)) {
                            pos = ch.title != null && !ch.title.isEmpty()
                                    ? ch.title : "第 " + (ci2 + 1) + " " + unit;
                            break;
                        }
                    }
                }
                e.posLabel = pos;
                entries.add(e);
            }
            JSONArray groupsArr = new JSONArray();
            for (NotesDigest.Group g : NotesDigest.group(entries)) {
                JSONObject go = new JSONObject();
                go.put("bookId", g.bookId);
                go.put("title", g.bookTitle);
                JSONArray itemsArr = new JSONArray();
                for (NotesDigest.Entry e : g.items) {
                    JSONObject io = new JSONObject();
                    io.put("sentId", e.sentId);
                    io.put("sentText", e.sentText);
                    io.put("note", e.note);
                    io.put("tags", new JSONArray(e.tags));
                    io.put("mark", e.mark);
                    io.put("markName", e.mark >= 0 && e.mark < NotesStore.MARK_NAMES.length
                            ? NotesStore.MARK_NAMES[e.mark] : "");
                    io.put("posLabel", e.posLabel == null ? "" : e.posLabel);
                    io.put("flat", e.flat);
                    io.put("dateStr", df.format(new java.util.Date(e.updatedAt)));
                    itemsArr.put(io);
                }
                go.put("items", itemsArr);
                groupsArr.put(go);
            }
            root.put("notesGroups", groupsArr);
        } catch (Exception ignored) {
        }
        return root;
    }

    /** 当前复习页签：强制待熟优先，其次持久化记忆（默认待熟，沿用旧版落点） */
    private boolean reviewTabWeak() {
        if (reviewForceWeak) return true;
        return getSharedPreferences("ui_prefs", MODE_PRIVATE).getBoolean("review_tab_weak", true);
    }

    private void setReviewTab(boolean weak) {
        reviewForceWeak = false;
        getSharedPreferences("ui_prefs", MODE_PRIVATE).edit()
                .putBoolean("review_tab_weak", weak).apply();
        styleReviewTabs();
        loadReviewPage();
    }

    /** 分段切换样式与设置页状态钮同口径：朱砂实心白字＝选中，透明描边灰字＝未选 */
    private void styleReviewTabs() {
        if (tabBtnNotes == null || tabBtnWeak == null) return;
        styleSegBtn(tabBtnNotes, !reviewTabWeak());
        styleSegBtn(tabBtnWeak, reviewTabWeak());
    }

    private void styleSegBtn(TextView t, boolean on) {
        float density = getResources().getDisplayMetrics().density;
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(999 * density);
        if (on) {
            g.setColor(getColor(R.color.accent));
            t.setTextColor(0xFFFFFFFF);
            t.setTypeface(null, Typeface.BOLD);
        } else {
            g.setColor(0x00000000);
            g.setStroke(Math.max(1, (int) density), getColor(R.color.border));
            t.setTextColor(getColor(R.color.muted));
            t.setTypeface(null, Typeface.NORMAL);
        }
        t.setBackground(g);
    }

    /** v1.40.0：上次位置指向的曲目已不在书库时，冷启明示一次，不再静默回落 */
    private void notifyIfLastPositionStale() {
        BookPositionTable.Rec d = BookPosition.recentAudio(this);
        if (d == null || d.trackId == null || d.trackId.isEmpty()) return;
        for (Track t : store.tracks) {
            if (t.id.equals(d.trackId)) return;
        }
        Toast.makeText(this, "上次听的那一首已不在列表里，已回到书架",
                Toast.LENGTH_LONG).show();
    }

    /** v1.37.0 冷启动恢复：展开上次所在书组、滚到上次那一篇/曲（只定位、不出声） */
    private void restoreLastPositionScroll() {
        BookPositionTable.Rec d = BookPosition.recentAudio(this);
        if (d == null || listContainer == null) return;
        Track target = null;
        for (Track t : store.tracks) {
            if (t.id.equals(d.trackId)) { target = t; break; }
        }
        if (target == null) return;
        if (target.group != null && !target.group.isEmpty()
                && !expandedGroups.contains(target.group)) {
            expandedGroups.add(target.group);
            getSharedPreferences("ui_prefs", MODE_PRIVATE).edit()
                    .putStringSet("expandedGroups", new HashSet<>(expandedGroups)).apply();
            buildTrackList();
        }
        final String tid = d.trackId;
        ScrollView sv = findViewById(R.id.listScroll);
        if (sv == null) return;
        sv.post(() -> {
            View row = listContainer.findViewWithTag(tid);
            // 书单外层还有「今日一句」卡片：行的 top 相对 listContainer，需加上 listContainer 自身偏移
            if (row != null) sv.scrollTo(0, Math.max(0, listContainer.getTop() + row.getTop() - dp(8)));
        });
    }

    private void postShowReviewWeak() {
        // onCreate 时机 showPage 依赖的视图尚未全绑定完，延到首帧后落页
        if (pageReviewWrap != null) pageReviewWrap.post(() -> showPage(1));
    }

    private String reviewTemplate;

    private void loadReviewPage() {
        try {
            if (reviewTemplate == null) {
                reviewTemplate = IoUtil.readUtf8(getAssets().open("review.html"));
            }
            String html = reviewTemplate.replace("__REVIEW_JSON__",
                    buildReviewJson().toString());
            pageReview.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
        } catch (Exception ignored) {
        }
    }

    /** 首页「今日一句」卡片：挑句可能要读内容包，放后台；顺带按 24 小时节流拉线上精选 */
    private void refreshDailyCard() {
        final View cardV = findViewById(R.id.dailyCard);
        if (cardV == null) return;
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            DailyContent.maybeRefreshOnline(app);
            final DailyToday.Card c = DailyToday.today(app);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (c == null) { cardV.setVisibility(View.GONE); return; }
                boolean done = java.time.LocalDate.now().toString().equals(
                        getSharedPreferences("daily_prefs", MODE_PRIVATE).getString("doneDate", ""));
                String label = "今日一句";
                if (DailyPicker.NOTE.equals(c.kind)) label += " · 来自我的笔记";
                if (done) label += " · 已默想";
                ((TextView) findViewById(R.id.tvDailyLabel)).setText(label);
                ((TextView) findViewById(R.id.tvDailyText)).setText(c.textS);
                String src = c.source == null || c.source.isEmpty() ? "" : "·" + c.source;
                ((TextView) findViewById(R.id.tvDailySrc)).setText("《" + c.bookTitle + src + "》");
                cardV.setOnClickListener(v -> startActivity(new Intent(this, DailyActivity.class)));
                cardV.setVisibility(View.VISIBLE);
            });
        }, "daily-card").start();
    }

    /** 复习页点条目跳回原句（找曲目、开阅读页统一走 SentenceLocator） */
    private void jumpToSentence(String bookId, String sentId) {
        SentenceLocator.open(this, bookId, sentId);
    }

    public class ReviewBridge {
        @android.webkit.JavascriptInterface
        public void jump(final String bookId, final String sentId) {
            runOnUiThread(() -> jumpToSentence(bookId, sentId));
        }

        @android.webkit.JavascriptInterface
        public void delChar(final String bookId, final String hanzi) {
            runOnUiThread(() -> {
                ReciteStatsV2.get(MainActivity.this).deleteBookChar(bookId, hanzi);
                loadReviewPage();
            });
        }

        /** v1.18.0 人工确认区：存疑·双报转正为确定错 */
        @android.webkit.JavascriptInterface
        public void confirmDual(final String recordKey) {
            runOnUiThread(() -> {
                ReciteStatsV2.get(MainActivity.this).confirmDual(recordKey);
                loadReviewPage();
            });
        }

        /** v1.18.0 人工确认区：勾销该（字,音）组合，此后不再报 */
        @android.webkit.JavascriptInterface
        public void dismissCombo(final String bookId, final String hanzi, final String heard) {
            runOnUiThread(() -> {
                ReciteStatsV2.get(MainActivity.this).dismissCombo(bookId, hanzi, heard);
                loadReviewPage();
            });
        }
    }

    // ---------- 刷新 ----------
    private void refreshAll() {
        // v1.4.2：顶部红色三数条已删除，这里不再刷新它（统计仍供卡片/日历/复制文本使用）
        buildTrackList();
        refreshPlayerBar();
        if (speedPanel != null) speedPanel.refresh();
        buildPlanBand();
        if (showingCalendar) {
            buildPlanPage();
            buildCalendar();
        }
    }

    private void refreshPlayerBar() {
        PlayerService svc = PlayerService.instance;
        // v1.20.7：循环显示只认真源（服务字段；服务不在时读同一份持久化），
        // 不再写死「开」——显示什么就是什么，标题的「正在循环播放」同理
        LoopMode loopMode = LoopSettings.mode(this);
        boolean loopOn = loopMode.loopOn();
        ToggleChip.apply(nowLoop, loopMode.chipLabel(), loopOn);
        nowLoop.setContentDescription(loopMode.toast());
        // 实际在放的速度：手机收不下、退了档时写退到的那一档（与播放条时间同一口径）
        float barSpeed = svc == null ? store.speed : svc.playingSpeed();
        btnSpeed.setText(SpeedControl.labelOf(barSpeed));
        // v1.46.1：章监测状态行（服务不在时只留一行「未开启」，兜底钮收起）
        if (txtMonitorState != null) {
            txtMonitorState.setText(svc == null ? "自动记遍：未开启" : svc.monitorStatusLine());
            boolean showManual = svc != null && svc.current != null
                    && svc.manualFinishBookId() != null && svc.manualFinishChapter() >= 0;
            btnManualFinish.setVisibility(showManual ? View.VISIBLE : View.GONE);
        }
        if (svc != null && svc.current == null && svc.readAloudActive()) {
            // 朗读源在读导入文档：没有音频曲目（current 为空），播放栏显示文档名与
            // 当前章，播停钮读会话态（第 5 步补齐；第 4 步时这里只会显示「未在播放」）
            nowTitle.setText(svc.readAloudTitle());
            nowPos.setText(svc.readAloudStatusLine());
            nowDur.setText("");
            btnBarToggle.setText(svc.isSessionPlaying() ? "❚❚" : "▶");
            if (!userSeeking) playerSeek.setProgress(0);
            return;
        }
        if (svc == null || svc.current == null) {
            nowTitle.setText("未在播放");
            nowPos.setText("0:00");
            nowDur.setText("0:00");
            btnBarToggle.setText("▶");
            if (!userSeeking) playerSeek.setProgress(0);
            return;
        }
        Track cur = svc.current;
        // v1.4.3：跟读开启时状态文字要能一眼看出模式与阶段（gap 中显示「请复诵」）
        if (svc.followEnabled && svc.followPhase == PlayerService.FOLLOW_GAP) {
            nowTitle.setText("请复诵 · " + cur.title);
        } else if (svc.followEnabled && svc.playing) {
            nowTitle.setText("正在跟读 · " + cur.title);
        } else if (svc.followEnabled && svc.followPhase == PlayerService.FOLLOW_PLAYING) {
            nowTitle.setText("跟读已暂停 · " + cur.title);
        } else {
            // v1.37.0：标题与钮都读会话态——念注期间正文播放器停着，会话没停，
            // 不许显示「已暂停」、钮不许翻 ▶（跟读 gap 有上方专属分支，不走这里）
            // UI 简化 v1.46.0：标题只写篇名——播放/暂停看圆钮、循环看循环钮，
            // 不再在标题里重复「正在循环播放／已暂停」字样
            nowTitle.setText(cur.title);
        }
        btnBarToggle.setText(svc.isSessionPlaying() ? "❚❚" : "▶");
        // v1.17.0：总时长/进度按当前声音口径（AI 音轨时长与原声不同）
        long effDur = svc.effDurationMs();
        nowDur.setText(Store.fmtTimeAt(effDur, barSpeed));
        long pos = svc.currentPosition();
        if (!userSeeking) {
            nowPos.setText(Store.fmtTimeAt(pos, barSpeed));
            if (effDur > 0)
                playerSeek.setProgress((int) Math.min(1000, pos * 1000 / effDur));
        }
    }

    // ---------- 日历页 ----------
    private void buildCalendar() {
        expandedGroups.addAll(getSharedPreferences("ui_prefs", MODE_PRIVATE)
                .getStringSet("expandedGroups", new HashSet<>()));

        LocalDate today = LocalDate.now();
        YearMonth ym = YearMonth.from(today);
        calMonthTitle.setText(ym.getYear() + " 年 " + ym.getMonthValue() + " 月");
        // 本月实际总遍数（无目标数）
        calMonthTotal.setText("本月共听 " + (store.totalCountBetween(Store.monthFirst(), today)
                + docUnitsBetween(Store.monthFirst(), today)) + " 遍");

        calGrid.removeAllViews();
        int cellW = (getResources().getDisplayMetrics().widthPixels - dp(32) - dp(28)) / 7;
        for (String w : WEEKDAYS) {
            TextView tv = new TextView(this);
            tv.setText(w.substring(1));
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(11);
            tv.setTextColor(getColor(R.color.muted));
            setCellSize(tv, cellW, dp(24));
            calGrid.addView(tv);
        }
        int offset = ym.atDay(1).getDayOfWeek().getValue() - 1; // 周一起始
        for (int i = 0; i < offset; i++) {
            TextView tv = new TextView(this);
            setCellSize(tv, cellW, dp(44));
            calGrid.addView(tv);
        }
        for (int day = 1; day <= ym.lengthOfMonth(); day++) {
            LocalDate date = ym.atDay(day);
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            setCellSize(cell, cellW, dp(44));

            TextView dTv = new TextView(this);
            dTv.setText(String.valueOf(day));
            dTv.setGravity(Gravity.CENTER);
            dTv.setTextSize(14);
            boolean isToday = date.equals(today);
            // 个人视图口径（2026-12-07 Ti 拍板）：日历小点计入导入文档遍数；
            // 打卡天数不计（在 Store.effectiveCheckinDays，只算曲目账）
            boolean has = store.totalCountOn(date) + docUnitsOn(date) > 0;
            if (isToday) {
                GradientDrawable g = new GradientDrawable();
                g.setShape(GradientDrawable.OVAL);
                g.setColor(getColor(R.color.accent));
                dTv.setBackground(g);
                dTv.setTextColor(0xFFFFFFFF);
                dTv.setTypeface(null, Typeface.BOLD);
                dTv.setLayoutParams(new LinearLayout.LayoutParams(dp(34), dp(34)));
            } else if (date.isAfter(today)) {
                dTv.setTextColor(0xFFB9B1A2);
            } else {
                dTv.setTextColor(getColor(R.color.ink));
                if (has) dTv.setTypeface(null, Typeface.BOLD);
            }
            cell.addView(dTv);
            TextView dot = new TextView(this);
            dot.setText("•");
            dot.setGravity(Gravity.CENTER);
            dot.setTextSize(10);
            dot.setTextColor(getColor(R.color.gold));
            dot.setVisibility(has && !isToday ? View.VISIBLE : View.INVISIBLE);
            cell.addView(dot);
            calGrid.addView(cell);
        }

        buildDayList();
    }

    private void setCellSize(View v, int w, int h) {
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = w;
        lp.height = h;
        v.setLayoutParams(lp);
    }

    private void buildDayList() {
        dayList.removeAllViews();
        List<LocalDate> dates = new ArrayList<>();
        Iterator<String> it = store.records.keys();
        while (it.hasNext()) {
            try {
                dates.add(LocalDate.parse(it.next()));
            } catch (Exception ignored) {
            }
        }
        // 个人视图口径（2026-12-07 Ti 拍板）：历史列表并入导入文档有遍数的日期
        // （含已删文档——删书不删账）；打卡天数不走这里、仍只算曲目账
        ChapterStatsStore chStats = ChapterStatsStore.get(this);
        for (DocRegistry.Entry e : DocStore.get(this).all()) {
            for (LocalDate d : chStats.bookActiveDates(e.bookId)) {
                if (!dates.contains(d)) dates.add(d);
            }
        }
        Collections.sort(dates, Collections.reverseOrder());
        expandedGroups.addAll(getSharedPreferences("ui_prefs", MODE_PRIVATE)
                .getStringSet("expandedGroups", new HashSet<>()));

        LocalDate today = LocalDate.now();
        boolean anyShown = false;
        for (LocalDate date : dates) {
            int total = store.totalCountOn(date) + docUnitsOn(date);
            if (total == 0) continue;
            JSONObject dayObj = store.records.optJSONObject(Store.dateKey(date));
            anyShown = true;

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundResource(R.drawable.card_bg);
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.bottomMargin = dp(10);
            card.setLayoutParams(clp);

            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            TextView dTv = new TextView(this);
            String label = date.getMonthValue() + "月" + date.getDayOfMonth() + "日";
            String wk = WEEKDAYS[date.getDayOfWeek().getValue() - 1];
            dTv.setText(label + (date.equals(today) ? " · 今天" : " · " + wk));
            dTv.setTextSize(16);
            dTv.setTypeface(null, Typeface.BOLD);
            dTv.setTextColor(getColor(R.color.ink));
            dTv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            head.addView(dTv);
            TextView tTv = new TextView(this);
            tTv.setText("共 " + total + " 遍");
            tTv.setTextSize(16);
            tTv.setTypeface(null, Typeface.BOLD);
            tTv.setTextColor(getColor(R.color.accent));
            head.addView(tTv);
            card.addView(head);

            LinearLayout detail = new LinearLayout(this);
            detail.setOrientation(LinearLayout.VERTICAL);
            detail.setVisibility(date.equals(today) ? View.VISIBLE : View.GONE);
            Iterator<String> kit = dayObj == null
                    ? java.util.Collections.<String>emptyIterator() : dayObj.keys();
            while (kit.hasNext()) {
                JSONObject e = dayObj.optJSONObject(kit.next());
                if (e == null) continue;
                int cnt = e.optInt("count", 0);
                long dur = e.optLong("dur", 0);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(0, dp(6), 0, 0);
                TextView name = new TextView(this);
                name.setText(e.optString("title", "未知音频"));
                name.setTextSize(14);
                name.setTextColor(getColor(R.color.ink));
                name.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                row.addView(name);
                TextView val = new TextView(this);
                String s = cnt + " 遍";
                if (dur > 0) {
                    long mins = Math.round(cnt * dur / 60000.0);
                    s += " · 约 " + mins + " 分钟";
                }
                val.setText(s);
                val.setTextSize(14);
                val.setTextColor(getColor(R.color.muted));
                row.addView(val);
                detail.addView(row);
            }
            // 导入文档行：书名走登记表（含墓碑的「（已删）」），遍数读章账当日合计
            for (DocRegistry.Entry de : DocStore.get(this).all()) {
                int dc = chStats.bookTotalOn(de.bookId, date);
                if (dc <= 0) continue;
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(0, dp(6), 0, 0);
                TextView name = new TextView(this);
                name.setText(de.displayTitle());
                name.setTextSize(14);
                name.setTextColor(getColor(R.color.ink));
                name.setLayoutParams(new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                row.addView(name);
                TextView val = new TextView(this);
                val.setText(dc + " 遍");
                val.setTextSize(14);
                val.setTextColor(getColor(R.color.muted));
                row.addView(val);
                detail.addView(row);
            }
            card.addView(detail);
            card.setOnClickListener(v ->
                    detail.setVisibility(detail.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
            dayList.addView(card);
        }
        if (!anyShown) {
            TextView tv = new TextView(this);
            tv.setText("还没有播放记录");
            tv.setTextColor(getColor(R.color.muted));
            tv.setTextSize(14);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(0, dp(20), 0, 0);
            dayList.addView(tv);
        }
    }

    // ---------- Service 回调 ----------
    @Override
    public void onStateChanged() {
        runOnUiThread(() -> {
            buildTrackList();
            refreshPlayerBar();
            if (speedPanel != null) speedPanel.refresh(); // 退档时调速板上要写明
        });
    }

    @Override
    public void onProgress(String trackId, long posMs, long durMs) {
        runOnUiThread(() -> {
            refreshPlayerBar();
            View card = cardViews.get(trackId);
            Track t = store.findTrack(trackId);
            if (card != null && t != null) updateCardProgress(card, t);
        });
    }

    @Override
    public void onCountChanged() {
        runOnUiThread(this::refreshAll);
    }

    /** v1.14.0：主页是 singleTop——从书库页带 EXTRA_OPEN_ADD 回跳时走这里 */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra(EXTRA_OPEN_ADD, false)) {
            intent.removeExtra(EXTRA_OPEN_ADD);
            showAddBookDialog();
        }
        if (intent != null && intent.getBooleanExtra(EXTRA_OPEN_REVIEW_WEAK, false)) {
            intent.removeExtra(EXTRA_OPEN_REVIEW_WEAK);
            reviewForceWeak = true;
            showPage(1);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // v1.23.0：识读流程结束（ReaderActivity.stopRecite 打的标记）→ 回来落复习页「待熟」
        if (getSharedPreferences("ui_prefs", MODE_PRIVATE)
                .getBoolean("force_review_weak_once", false)) {
            getSharedPreferences("ui_prefs", MODE_PRIVATE).edit()
                    .putBoolean("force_review_weak_once", false).apply();
            reviewForceWeak = true;
            showPage(1);
        }
        PlayerService.listener = this;
        refreshAll();
        refreshDailyCard();
        if (aiPanel != null) aiPanel.refreshFab(fabAi); // 设置页可能刚关掉 AI 记遍数开关
        placeAiFab();
        refreshOverlayBtn(); // 设置页可能刚改过显示意愿，回来同步钮的样式
        // v1.10.0：从系统设置授权页回来——权限已给就立即把悬浮件拉起来，不等下次冷启动
        if (pendingOverlayGrant) {
            pendingOverlayGrant = false;
            if (OverlayController.canDraw(this)) ensureOverlayService();
        }
    }

    @Override
    protected void onPause() {
        if (speedPanel != null) speedPanel.collapse(); // v1.33.0 锁屏/切走收起倍速滑杆（状态表 5）
        if (PlayerService.listener == this) PlayerService.listener = null;
        super.onPause();
    }

    /** v1.39.0 悬浮钮定位：底边落在迷你播放条上沿再高 16dp（播放条高度随内容变，量实高不写死）。 */
    private void placeAiFab() {
        if (fabAi == null) return;
        View bar = findViewById(R.id.playerBar);
        View overlay = findViewById(R.id.aiOverlay);
        if (bar == null || overlay == null || overlay.getHeight() == 0) return;
        int[] bl = new int[2];
        int[] ol = new int[2];
        bar.getLocationOnScreen(bl);
        overlay.getLocationOnScreen(ol);
        int margin = (ol[1] + overlay.getHeight()) - bl[1] + dp(16);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) fabAi.getLayoutParams();
        if (lp.bottomMargin != margin) {
            lp.bottomMargin = margin;
            fabAi.setLayoutParams(lp);
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
