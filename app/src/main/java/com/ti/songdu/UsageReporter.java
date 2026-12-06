package com.ti.songdu;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.TimeZone;
import java.util.UUID;

/**
 * 匿名使用人数统计（v1.48.0）的 Android 侧：安装编号的保管与每日一次的上报。
 * 判定逻辑都在 {@link UsagePing}（纯逻辑、有 harness），本类只管存取与发请求。
 *
 * · 安装编号：首次需要时用 UUID 随机生成，存本机偏好；与人、设备都对不上。
 * · 上报：每天第一次打开 App 时发一次，后台线程、失败静默、绝不打扰用户；
 *   只有云端回 2xx 才记下「今天发过了」。
 * · 开关：设置 → 关于 →「匿名统计使用人数」，默认开；关掉即不再发送。
 * · 云端：与 AI 记遍数同一个 Supabase 项目、同一把公开 publishable key
 *   （访客牌，见 AiChatConfig）；key 缺失时整个功能静默不工作。
 */
public final class UsageReporter {

    /** shixi-ping Edge Function 地址（与 shixi-chat 同一项目） */
    static final String FUNCTION_URL =
            "https://hkylcjpgxaqjefqrpmht.supabase.co/functions/v1/shixi-ping";

    static final String PREF = "usage_stats";
    static final String KEY_INSTALL_ID = "install_id";
    static final String KEY_LAST_SENT_DAY = "last_sent_day";
    static final String KEY_ENABLED = "enabled";

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_ENABLED, true);
    }

    public static void setEnabled(Context ctx, boolean on) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, on).apply();
    }

    /** 取安装编号；没有或不合法时生成一个新的并存下。 */
    static synchronized String installId(Context ctx) {
        SharedPreferences sp = prefs(ctx);
        String id = sp.getString(KEY_INSTALL_ID, null);
        if (!UsagePing.isValidInstallId(id)) {
            id = UUID.randomUUID().toString();
            sp.edit().putString(KEY_INSTALL_ID, id).apply();
        }
        return id;
    }

    /** App 启动时调用：今天该发就在后台发一次，否则什么都不做。 */
    public static void maybeReport(Context ctx) {
        final Context app = ctx.getApplicationContext();
        final SharedPreferences sp = prefs(app);
        final String today = UsagePing.localDay(System.currentTimeMillis(), TimeZone.getDefault());
        if (!UsagePing.shouldSend(isEnabled(app), AiChatConfig.configured(),
                sp.getString(KEY_LAST_SENT_DAY, null), today)) {
            return;
        }
        final String body = UsagePing.buildBody(installId(app),
                BuildInfo.VERSION_CODE, BuildInfo.VERSION_NAME);
        new Thread(() -> {
            HttpURLConnection con = null;
            try {
                con = (HttpURLConnection) new URL(FUNCTION_URL).openConnection();
                con.setRequestMethod("POST");
                con.setConnectTimeout(10000);
                con.setReadTimeout(10000);
                con.setDoOutput(true);
                con.setRequestProperty("Content-Type", "application/json");
                con.setRequestProperty("apikey", AiChatConfig.ANON_KEY);
                con.setRequestProperty("Authorization", "Bearer " + AiChatConfig.ANON_KEY);
                OutputStream os = con.getOutputStream();
                os.write(body.getBytes(StandardCharsets.UTF_8));
                os.close();
                if (UsagePing.isSuccess(con.getResponseCode())) {
                    sp.edit().putString(KEY_LAST_SENT_DAY, today).apply();
                }
            } catch (Exception ignored) {
                // 失败静默：没网、云端没部署都不打扰用户，下次打开再试
            } finally {
                if (con != null) con.disconnect();
            }
        }, "usage-ping").start();
    }

    private UsageReporter() {
    }
}
