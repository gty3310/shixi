package com.ti.songdu;

/**
 * v1.37.0 「上次位置」：上次所在曲目/书/篇、阅读页停在哪一句、播放进度。
 * 走既有 SharedPreferences 口径单串存储（prefs 名 last_position、键 v），
 * 编解码是纯逻辑（桌面 harness 直驱），存储层只是它的读写口。
 *
 * 串格式：trackId|bookId|chapterIndex|flat|posMs（trackId/bookId 不含 |）。
 * 写入分工：阅读页写全量（句变化/退出时）；播放服务在暂停/切曲时只更新
 * trackId+posMs（touchTrack——换曲时旧书/篇/句作废，阅读页下次进入会重写）。
 * 2026-12-05 位置口径修正：每曲一份的 per-track positionMs 已整套摘除。
 *
 * 2026-12-07 导入阅读器第 2 步：位置存量迁到按书的 {@link BookPosition}。
 * 本类降为「旧串编解码」，只供迁移读一次；旧键冻结，不再有任何写入口。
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

    /** 旧存储位置：只读（迁移用），全库不得再写 */
    public static final String LEGACY_PREFS = "last_position";
    public static final String LEGACY_KEY = "v";

    private LastPosition() {}
}
