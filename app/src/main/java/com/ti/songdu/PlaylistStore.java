package com.ti.songdu;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.List;
import java.util.UUID;

/** 播放列表的落盘与账本接线。只存「列什么、按什么顺序」，进度永远现算（见 Playlist）。 */
public final class PlaylistStore {
    private static final String PREFS = "playlists";
    private static final String KEY = "lists";

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static List<Playlist> all(Context c) {
        return Playlist.parseAll(prefs(c).getString(KEY, ""));
    }

    public static Playlist find(Context c, String id) {
        for (Playlist p : all(c)) if (p.id.equals(id)) return p;
        return null;
    }

    public static Playlist.Totals totals(Context c) {
        ChapterStatsStore stats = ChapterStatsStore.get(c);
        return stats::chapterTotal;
    }

    /** 建一个列表；已满 5 个或参数不合法返回 null。新建的排最前。 */
    public static Playlist add(Context c, String bookTitle, String unit, String bookId,
                               int first, int last, int times, Playlist.Order order) {
        List<Playlist> lists = all(c);
        if (lists.size() >= Playlist.MAX_LISTS) return null;
        Playlist p = Playlist.create(UUID.randomUUID().toString(), bookTitle, unit, bookId,
                first, last, times, order, totals(c));
        if (p == null) return null;
        lists.add(0, p);
        save(c, lists);
        return p;
    }

    /** 只删列表本身，遍数记录不动 */
    public static void remove(Context c, String id) {
        List<Playlist> lists = all(c);
        lists.removeIf(p -> p.id.equals(id));
        save(c, lists);
    }

    private static void save(Context c, List<Playlist> lists) {
        prefs(c).edit().putString(KEY, Playlist.toJsonAll(lists)).apply();
    }
}
