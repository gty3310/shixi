package com.ti.songdu;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 导入阅读器第 2 步：按书位置的存储口（编解码与规则全在 {@link BookPositionTable}）。
 *
 * 全局唯一的位置存量：prefs {@code book_position}、键 {@code v}，一个 JSON 串；
 * 每次写入是一次 apply，书记录与「最近一本」指针同串同落，不会一半新一半旧。
 *
 * 旧位置迁移与冻结：首次访问时若新键不存在，就从旧 {@code last_position/v}
 * 单串建表（局部句号换成整本坐标），写入并读回核对。旧键自此只读不写
 * （留作回退依据），全库没有第二个写入口。
 *
 * 第 2 步行为与旧 LastPosition 1:1：读方只取 {@link #recent}。
 */
public final class BookPosition {

    private static final String PREFS = "book_position";
    private static final String KEY = "v";

    private static BookPositionTable cache;

    private BookPosition() {}

    /** 最近一本的位置；没有时返回 null */
    public static synchronized BookPositionTable.Rec recent(Context ctx) {
        return table(ctx).recent();
    }

    /** 某本书的位置（第 3 步按书续读用）；没有时返回 null */
    public static synchronized BookPositionTable.Rec forKey(Context ctx, String key) {
        return table(ctx).get(key);
    }

    /** 曲目的位置键：有内容包用 bookId，否则 track:<id> */
    public static String keyFor(Track t) {
        return t == null ? null : BookPositionTable.keyFor(ContentRepo.bookIdFor(t), t.id);
    }

    /**
     * 阅读页落盘：chapter/flat 是阅读页 Book 的局部坐标（论语为单篇 Book），
     * 这里换成整本坐标再存。
     */
    public static synchronized void updateReader(Context ctx, Track t, ContentRepo.Book book,
                                                 int localChapter, int localFlat) {
        if (t == null || t.id == null || t.id.isEmpty() || book == null) return;
        String key = BookPositionTable.keyFor(book.bookId, t.id);
        int chapter = localChapter >= 0 ? localChapter + chapterBase(t, book.bookId) : -1;
        int flat = localFlat >= 0 ? localFlat + book.flatBase : -1;
        BookPositionTable tb = table(ctx);
        tb.updateReader(key, book.bookId, t.id, chapter, flat, System.currentTimeMillis());
        save(ctx, tb);
    }

    /** 播放服务落盘：只更新曲目与进度 */
    public static synchronized void touchTrack(Context ctx, Track t, long posMs) {
        if (t == null || t.id == null || t.id.isEmpty()) return;
        String bookId = ContentRepo.bookIdFor(t);
        BookPositionTable tb = table(ctx);
        tb.touchTrack(BookPositionTable.keyFor(bookId, t.id), bookId, t.id, posMs,
                System.currentTimeMillis());
        save(ctx, tb);
    }

    /** 整本句号 → 阅读页 Book 的局部句号；不在本 Book 范围内返回 -1 */
    public static int localFlat(BookPositionTable.Rec r, ContentRepo.Book book) {
        if (r == null || book == null || r.flat < 0) return -1;
        int local = r.flat - book.flatBase;
        return local >= 0 && local < book.flat.size() ? local : -1;
    }

    /** 论语单篇 Book 的篇章号基址＝篇号；其余书整本即 Book，基址 0 */
    private static int chapterBase(Track t, String bookId) {
        if (!"lunyu".equals(bookId)) return 0;
        return Math.max(0, ContentRepo.lunyuChapterIndex(t));
    }

    // ---------- 读写与迁移 ----------

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static BookPositionTable table(Context ctx) {
        if (cache != null) return cache;
        SharedPreferences sp = prefs(ctx);
        if (sp.contains(KEY)) {
            cache = BookPositionTable.decode(sp.getString(KEY, ""));
        } else {
            cache = migrate(ctx);
            save(ctx, cache);
            // 读回核对：编码可逆才算迁移成功；不可逆时保留内存表，下次冷启再迁
            String back = sp.getString(KEY, "");
            if (!BookPositionTable.decode(back).encode().equals(cache.encode())) {
                sp.edit().remove(KEY).apply();
            }
        }
        return cache;
    }

    private static BookPositionTable migrate(Context ctx) {
        long now = System.currentTimeMillis();
        LastPosition.Data old = LastPosition.Data.parse(ctx.getSharedPreferences(
                LastPosition.LEGACY_PREFS, Context.MODE_PRIVATE)
                .getString(LastPosition.LEGACY_KEY, ""));
        if (old == null) return new BookPositionTable();
        Track t = Store.get(ctx).findTrack(old.trackId);
        String bookId = old.bookId != null && !old.bookId.isEmpty() ? old.bookId
                : (t != null ? ContentRepo.bookIdFor(t) : null);
        if (bookId != null) old.bookId = bookId;
        int chapterBase = 0, flatBase = 0;
        if (t != null && bookId != null) {
            chapterBase = chapterBase(t, bookId);
            ContentRepo.Book b = ContentRepo.bookForTrack(ctx, t);
            if (b != null && bookId.equals(b.bookId)) flatBase = b.flatBase;
        }
        return BookPositionTable.fromLegacy(old,
                BookPositionTable.keyFor(bookId, old.trackId), chapterBase, flatBase, now);
    }

    private static void save(Context ctx, BookPositionTable tb) {
        prefs(ctx).edit().putString(KEY, tb.encode()).apply();
    }
}
