package com.ti.songdu;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Pattern;

/**
 * 匿名使用人数统计（v1.48.0）的纯逻辑——无 Android 依赖，桌面 harness 直驱本类。
 *
 * 目的只有一个：不登录也能知道「大概有多少台手机在用」。做法是「匿名心跳」：
 * App 首次打开随机生成一个安装编号（UUID，与人、手机、账号都对不上），
 * 每天第一次打开时把「编号＋版本」发给云端函数 shixi-ping 一次。
 * 设计全文：docs/usage-stats/DESIGN.md。
 *
 * 口径要点（与红线一同一思路：只记事件，人数一律现算）：
 * · 云端只存「某编号某天出现过」一行，主键（编号, 日）——同一天重发多少次都只算一行，
 *   幂等，不做任何计数器；日活／月活／总装机量全部由查询从这张表现算。
 * · 「哪一天」以云端时间为准（东八区），客户端这边的日子只用来省流量：
 *   今天已经发成功过就不再发。发失败不记日子，下次打开再试。
 * · 上报内容只有编号、versionCode、versionName 三样；不含遍数、书目、
 *   设备型号、IP（云端不存 IP）。用户可在设置里关掉。
 */
public final class UsagePing {

    /** 小写 UUID（java.util.UUID.toString 的形态）。 */
    private static final Pattern UUID_RE = Pattern.compile(
            "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");

    /** 安装编号是否合法；不合法（空、被篡改）时调用方应重新生成。 */
    public static boolean isValidInstallId(String id) {
        return id != null && UUID_RE.matcher(id).matches();
    }

    /** 本地日子 yyyy-MM-dd（只用于客户端节流，不作统计口径）。 */
    public static String localDay(long nowMs, TimeZone tz) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        f.setTimeZone(tz);
        return f.format(new Date(nowMs));
    }

    /**
     * 今天要不要发：开关开着、云端已配置、今天还没成功发过。
     * lastSentDay 为 null（从没发过）时也要发。
     */
    public static boolean shouldSend(boolean enabled, boolean configured,
                                     String lastSentDay, String today) {
        if (!enabled || !configured) return false;
        return lastSentDay == null || !lastSentDay.equals(today);
    }

    /** 只有 2xx 才算发成功（才记下今天的日子）。 */
    public static boolean isSuccess(int httpCode) {
        return httpCode >= 200 && httpCode < 300;
    }

    /** 请求体 JSON：{"installId":"…","versionCode":72,"versionName":"1.46.1"}。 */
    public static String buildBody(String installId, int versionCode, String versionName) {
        return "{\"installId\":\"" + escape(installId) + "\","
                + "\"versionCode\":" + versionCode + ","
                + "\"versionName\":\"" + escape(versionName) + "\"}";
    }

    static String escape(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') {
                sb.append('\\').append(c);
            } else if (c < 0x20) {
                sb.append(String.format(Locale.US, "\\u%04x", (int) c));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private UsagePing() {
    }
}
