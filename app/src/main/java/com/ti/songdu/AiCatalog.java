package com.ti.songdu;

import android.content.Context;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * AI 记遍数能看见哪些书：经典（本地有内容的）、导入的文档、自己添加的单条音频。
 * 每次现读现建，不缓存——刚下载、刚添加的书下一句话就认得。
 */
public final class AiCatalog {

    /** 云端函数收的上限（超出会被截掉或整单拒收） */
    private static final int MAX_BOOKS = 32;
    private static final int MAX_CHAPTERS_PER_BOOK = 1000;
    private static final int MAX_CHAPTERS_TOTAL = 2000;

    public static AiPassPlanner.Catalog build(Context ctx) {
        AiPassPlanner.Catalog catalog = new AiPassPlanner.Catalog();
        Set<String> titles = new HashSet<>();
        int[] chapters = {0};

        for (PlanBooks.BookInfo info : PlanBooks.KNOWN) {
            ContentRepo.Book b = ContentRepo.load(ctx, info.bookId);
            if (b == null || b.chapters.isEmpty()) continue;
            String title = b.title != null && !b.title.isEmpty() ? b.title : info.title;
            add(catalog, titles, chapters, new AiPassPlanner.Book(
                    info.bookId, title, chapterTitles(b, info.unitName)));
        }

        for (DocRegistry.Entry e : DocStore.get(ctx).live()) {
            ContentRepo.Book b = ContentRepo.load(ctx, e.bookId);
            if (b == null || b.chapters.isEmpty()) continue;
            add(catalog, titles, chapters, new AiPassPlanner.Book(e.bookId,
                    distinct(titles, plain(e.title)), chapterTitles(b, "章"), null, false));
        }

        Store store = Store.get(ctx);
        for (Track t : store.tracks) {
            if (Track.KIND_DOC.equals(t.kind) || "preset-daxue-full".equals(t.id)) continue;
            // 书库下载的经典走分章账，按整本列出（内容包没到也不能改记到曲目账上）
            if (PlanBooks.infoOf(Bookstore.bookIdOfTrack(t)) != null) continue;
            // 名字认成经典、又是这本书唯一一条音频时，首页按这本书显示，不另列
            String named = PlanBooks.bookIdOfTrackFull(t);
            if (named != null && catalog.find(named) != null
                    && PlanBooks.tracksOfBook(store, named).size() == 1) continue;
            add(catalog, titles, chapters,
                    AiPassPlanner.Book.ofTrack(t.id, distinct(titles, plain(t.title))));
        }
        return catalog;
    }

    private static void add(AiPassPlanner.Catalog catalog, Set<String> titles, int[] chapters,
                            AiPassPlanner.Book book) {
        int n = book.chapterCount();
        if (catalog.books.size() >= MAX_BOOKS || n > MAX_CHAPTERS_PER_BOOK
                || chapters[0] + n > MAX_CHAPTERS_TOTAL) return;
        chapters[0] += n;
        titles.add(book.title);
        catalog.books.add(book);
    }

    private static List<String> chapterTitles(ContentRepo.Book b, String unit) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < b.chapters.size(); i++) {
            String t = b.chapters.get(i).title;
            if (t == null || t.trim().isEmpty()) t = "第" + (i + 1) + unit;
            out.add(t.trim());
        }
        return out;
    }

    /** 去掉书名号：界面与云端目录会自己加 */
    private static String plain(String title) {
        String t = title == null ? "" : title.trim();
        if (t.length() > 2 && t.startsWith("《") && t.endsWith("》")) {
            t = t.substring(1, t.length() - 1);
        }
        return t.isEmpty() ? "未命名" : t;
    }

    private static String distinct(Set<String> used, String title) {
        if (!used.contains(title)) return title;
        String t = title + "（自己添加）";
        for (int i = 2; used.contains(t); i++) t = title + "（自己添加" + i + "）";
        return t;
    }

    private AiCatalog() {
    }
}
