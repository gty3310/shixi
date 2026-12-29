package com.ti.songdu;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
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

    /** 要建的一个列表 */
    public static final class Draft {
        final List<Playlist.Item> items;
        final int times;
        final Playlist.Order order;

        public Draft(List<Playlist.Item> items, int times, Playlist.Order order) {
            this.items = items;
            this.times = times;
            this.order = order;
        }
    }

    /** 一次建几个：全建或全不建（放不下或任一参数不合法返回 null）。新建的排最前，彼此保持给定顺序。 */
    public static List<Playlist> addAll(Context c, Playlist.Names names, List<Draft> drafts) {
        List<Playlist> lists = all(c);
        if (drafts.isEmpty() || lists.size() + drafts.size() > Playlist.MAX_LISTS) return null;
        List<Playlist> made = new ArrayList<>();
        for (Draft d : drafts) {
            Playlist p = Playlist.create(UUID.randomUUID().toString(), names,
                    d.items, d.times, d.order, totals(c));
            if (p == null) return null;
            made.add(p);
        }
        lists.addAll(0, made);
        save(c, lists);
        return made;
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
