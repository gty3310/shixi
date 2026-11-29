package com.ti.songdu;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;

/**
 * v1.37.1 篇（章）级统计行派生（纯逻辑、无 Android 依赖，桌面 harness 直驱）。
 *
 * 背景：首页篇行的统计行此前取数走 records 老账（Store.track*），而该行「今日」
 * 步进器与手动改数只写分章账（chapter_stats），两账不一致时出现「今日 5 遍、
 * 总计 3 遍」。自此篇行六档与篇目页同账：全部由分章账的逐日数（自动 a＋手动 m）
 * 经本类派生——窗口边界与 Store 的 track* 口径逐一对齐（周一为周界、月 1 日为
 * 月界），窗口定义只此一处，展示面只负责取数与拼串。
 *
 * 口径对位（与 MainActivity.cardStatCount 的 records 版逐键对应）：
 * today＝当日；yesterday＝前 1 日；daybefore＝前 2 日；week＝本周一..今日；
 * lastweek＝上周一..上周日；month＝本月 1 日..今日；lastmonth＝上月整月；
 * total＝全时段合计（来源的 total()，即 ChapterStatsStore.chapterTotal）；
 * 未知键兜底＝今日（同 cardStatCount 的 default 分支）。
 */
public final class ChapterStatLine {

    /** 某一篇的逐日遍数来源：on(day) 返回该日自动＋手动合计，total() 返回全时段合计。 */
    public interface Counts {
        int on(LocalDate day);
        int total();
    }

    public static int count(String key, Counts c, LocalDate today) {
        if (key == null) key = "today";
        switch (key) {
            case "yesterday":
                return c.on(today.minusDays(1));
            case "daybefore":
                return c.on(today.minusDays(2));
            case "week": {
                LocalDate monday = today.with(DayOfWeek.MONDAY);
                return sumBetween(c, monday, today);
            }
            case "lastweek": {
                LocalDate monday = today.with(DayOfWeek.MONDAY);
                return sumBetween(c, monday.minusWeeks(1), monday.minusDays(1));
            }
            case "month":
                return sumBetween(c, today.withDayOfMonth(1), today);
            case "lastmonth": {
                LocalDate first = today.withDayOfMonth(1);
                return sumBetween(c, first.minusMonths(1), first.minusDays(1));
            }
            case "total":
                return c.total();
            case "today":
            default:
                return c.on(today);
        }
    }

    /** 与 keys 顺序一一对应的派生值（供展示面拼串，标签仍由展示面持有） */
    public static int[] counts(List<String> keys, Counts c, LocalDate today) {
        int[] out = new int[keys.size()];
        for (int i = 0; i < keys.size(); i++) out[i] = count(keys.get(i), c, today);
        return out;
    }

    /**
     * 时段键的显示标签（唯一出处）：与 MainActivity 原 cardStatLabel 逐字一致，
     * 单曲卡（records 口径）与分章账统计行共用——标签规则不许再有第二份。
     */
    public static String label(String key) {
        if (key == null) return "今日";
        switch (key) {
            case "yesterday": return "昨日";
            case "daybefore": return "前日";
            case "week": return "本周";
            case "lastweek": return "上周";
            case "month": return "本月";
            case "lastmonth": return "上月";
            case "total": return "总计";
            default: return "今日";
        }
    }

    /**
     * 篇级统计行拼串（唯一拼串口径）：只拼 keys 里有的时段、按 keys 顺序，
     * 「标签 N 遍」以「 · 」连接——与单曲卡 cardStatText 同式。keys 即设置页
     * 勾选经规范序排好的列表（MainActivity.cardStatKeys 一族），勾几个拼几个；
     * 「今日」在不在行内完全由 keys 决定，与单曲卡镜像。
     */
    public static String text(List<String> keys, Counts c, LocalDate today) {
        StringBuilder sb = new StringBuilder();
        for (String k : keys) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(label(k)).append(' ').append(count(k, c, today)).append(" 遍");
        }
        return sb.toString();
    }

    private static int sumBetween(Counts c, LocalDate from, LocalDate to) {
        int sum = 0;
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) sum += c.on(d);
        return sum;
    }

    private ChapterStatLine() {}
}
