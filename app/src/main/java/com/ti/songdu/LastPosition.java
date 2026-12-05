package com.ti.songdu;

import android.content.Context;

/**
 * v1.37.0 「上次位置」：上次所在曲目/书/篇、阅读页停在哪一句、播放进度。
 * 走既有 SharedPreferences 口径单串存储（prefs 名 last_position、键 v），
 * 编解码是纯逻辑（桌面 harness 直驱），存储层只是它的读写口。
 *
 * 串格式：trackId|bookId|chapterIndex|flat|posMs（trackId/bookId 不含 |）。
 * 写入分工：阅读页写全量（句变化/退出时）；播放服务在暂停/切曲时只更新
 * trackId+posMs（touchTrack——换曲时旧书/篇/句作废，阅读页下次进入会重写）。
 * 2026-12-05 位置口径修正：本类是全局唯一的存量位置——冷启恢复装载的
 * 落点、首页/阅读页恢复定位都只认这一份；每曲一份的 per-track positionMs
 * 已整套摘除（tracks.json 不再存 pos），不存在第二份位置真源。
 */
public final class LastPosition {

    public static final class Data {
        public String trackId = "";
        public String bookId = "";
        public int chapter = -1;
        public int flat = -1;
        public long posMs = 0;

        public String encode() {
            return safe(trackId) + "|" + safe(bookId) + "|" + chapter + "|" + flat + "|" + posMs;
        }

        public static Data parse(String raw) {
            if (raw == null || raw.isEmpty()) return null;
            String[] p = raw.split("\\|", -1);
            if (p.length != 5 || p[0].isEmpty()) return null;
            Data d = new Data();
            d.trackId = p[0];
            d.bookId = p[1];
            try {
                d.chapter = Integer.parseInt(p[2]);
                d.flat = Integer.parseInt(p[3]);
                d.posMs = Long.parseLong(p[4]);
            } catch (NumberFormatException e) {
                return null;
            }
            if (d.posMs < 0) d.posMs = 0;
            return d;
        }

        private static String safe(String s) {
            return s == null ? "" : s.replace("|", "");
        }
    }

    private static final String PREFS = "last_position";
    private static final String KEY = "v";

    public static Data load(Context ctx) {
        String raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "");
        return Data.parse(raw);
    }

    public static void save(Context ctx, Data d) {
        if (d == null || d.trackId == null || d.trackId.isEmpty()) return;
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY, d.encode()).apply();
    }

    /** 阅读页落盘：全量（曲目/书/篇/句），posMs 保留既有值（播放进度归服务管） */
    public static void updateReader(Context ctx, String trackId, String bookId,
                                    int chapter, int flat) {
        Data d = load(ctx);
        if (d == null || !trackId.equals(d.trackId)) {
            d = new Data();
            d.trackId = trackId;
            d.posMs = 0;
        }
        d.bookId = bookId == null ? "" : bookId;
        d.chapter = chapter;
        d.flat = flat;
        save(ctx, d);
    }

    /** 播放服务落盘：只更新曲目与进度；换曲时书/篇/句清掉，等阅读页重写 */
    public static void touchTrack(Context ctx, String trackId, long posMs) {
        if (trackId == null || trackId.isEmpty()) return;
        Data d = load(ctx);
        if (d == null || !trackId.equals(d.trackId)) {
            d = new Data();
            d.trackId = trackId;
        }
        d.posMs = Math.max(0, posMs);
        save(ctx, d);
    }

    private LastPosition() {}
}
