package com.ti.songdu;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * 选句「查询 · 查网页」用哪个搜索引擎。设置里三档：自动 / 百度 / 谷歌。
 * 自动：按当前所在地判断——移动网络的国家码优先（真实在哪儿），其次 SIM 国家码，
 * 都拿不到（Wi-Fi 平板等）再看系统时区；判为中国大陆用百度，其余用谷歌。
 * 纯逻辑，桌面 harness 覆盖；取国家码/时区在 ReaderActivity。
 */
public final class SearchEngine {

    public static final int PREF_AUTO = 0;
    public static final int PREF_BAIDU = 1;
    public static final int PREF_GOOGLE = 2;

    public static final int BAIDU = 1;
    public static final int GOOGLE = 2;

    /** 设置项的显示名（下标即 PREF_*） */
    public static final String[] PREF_NAMES = {"自动", "百度", "谷歌"};

    /** 时区判为中国大陆的口径（港澳台不算：那边谷歌可用） */
    static boolean mainlandTz(String tzId) {
        if (tzId == null) return false;
        return tzId.equals("Asia/Shanghai") || tzId.equals("Asia/Chongqing")
                || tzId.equals("Asia/Chungking") || tzId.equals("Asia/Harbin")
                || tzId.equals("Asia/Urumqi") || tzId.equals("Asia/Kashgar")
                || tzId.equals("PRC");
    }

    /** 自动判断出的引擎（不看设置） */
    public static int auto(String networkCountry, String simCountry, String tzId) {
        String c = networkCountry != null && !networkCountry.trim().isEmpty() ? networkCountry
                : simCountry;
        if (c != null && !c.trim().isEmpty()) {
            return c.trim().equalsIgnoreCase("cn") ? BAIDU : GOOGLE;
        }
        return mainlandTz(tzId) ? BAIDU : GOOGLE;
    }

    /** 最终用哪个：设置优先，自动再看所在地 */
    public static int pick(int pref, String networkCountry, String simCountry, String tzId) {
        if (pref == PREF_BAIDU) return BAIDU;
        if (pref == PREF_GOOGLE) return GOOGLE;
        return auto(networkCountry, simCountry, tzId);
    }

    public static String name(int engine) {
        return engine == BAIDU ? "百度" : "谷歌";
    }

    /** 自动判断的说明文字（界面小字） */
    public static String why(int pref, int engine) {
        if (pref == PREF_AUTO) return "自动：" + (engine == BAIDU ? "当前在国内网络" : "当前在海外网络");
        return "设置里选了" + name(engine);
    }

    /** 搜索词：原文＋所选快捷项＋问题，空白折叠 */
    public static String query(String text, java.util.List<String> chips, String ask) {
        StringBuilder sb = new StringBuilder();
        if (text != null) sb.append(text.trim());
        if (chips != null) for (String c : chips) sb.append(' ').append(c);
        if (ask != null && !ask.trim().isEmpty()) sb.append(' ').append(ask.trim());
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    public static String url(int engine, String query) {
        String q;
        try {
            q = URLEncoder.encode(query == null ? "" : query, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            q = "";
        }
        return engine == BAIDU ? "https://www.baidu.com/s?wd=" + q
                : "https://www.google.com/search?q=" + q;
    }

    private SearchEngine() {
    }
}
