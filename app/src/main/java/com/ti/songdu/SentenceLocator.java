package com.ti.songdu;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 「一句话 → 原文位置 → 打开阅读页」的唯一入口（今日一句、复习页「我的笔记」共用）。
 * 原 MainActivity.jumpToSentence 的找曲目逻辑抽到这里，避免两处各写一份。
 *
 * 定位一律以整本书的句 id 为准；精选句没有句 id，用 anchor（原文片段）在整本书里找。
 */
public final class SentenceLocator {

    private SentenceLocator() {}

    public static final class Hit {
        public String bookId, chapterId, sentId, textS, textT;
        public int flat;
    }

    /** 按句 id 在整本书里找；书未下载/句不存在返回 null */
    public static Hit findById(Context ctx, String bookId, String sentId) {
        if (bookId == null || sentId == null) return null;
        ContentRepo.Book b = ContentRepo.load(ctx, bookId);
        if (b == null) return null;
        int i = 0;
        for (ContentRepo.Chapter c : b.chapters) {
            for (ContentRepo.Sentence s : c.sentences) {
                if (sentId.equals(s.id)) return hit(bookId, c, s, i);
                i++;
            }
        }
        return null;
    }

    /** 按原文片段（简体、忽略标点）在整本书里找第一处 */
    public static Hit findByAnchor(Context ctx, String bookId, String anchor) {
        if (bookId == null || anchor == null || anchor.isEmpty()) return null;
        ContentRepo.Book b = ContentRepo.load(ctx, bookId);
        if (b == null) return null;
        List<String> s = new ArrayList<>(), t = new ArrayList<>();
        for (ContentRepo.Sentence x : b.flat) { s.add(x.textS); t.add(x.textT); }
        int idx = DailyAnchor.find(s, t, anchor);
        if (idx < 0) return null;
        int i = 0;
        for (ContentRepo.Chapter c : b.chapters) {
            for (ContentRepo.Sentence x : c.sentences) {
                if (i == idx) return hit(bookId, c, x, i);
                i++;
            }
        }
        return null;
    }

    private static Hit hit(String bookId, ContentRepo.Chapter c, ContentRepo.Sentence s, int flat) {
        Hit h = new Hit();
        h.bookId = bookId;
        h.chapterId = c.id;
        h.sentId = s.id;
        h.textS = s.textS;
        h.textT = s.textT;
        h.flat = flat;
        return h;
    }

    /**
     * 用户书库里已有的书（预置＋已下载＋自加音频绑定了内容的）：曲目列表里能经
     * ContentRepo.bookIdFor 归到某本书的，就算有这本书。与 trackFor 同一判据——
     * 有这本书 ⇔ 能打开它的阅读页。今日一句的精选候选池按它过滤。
     */
    public static Set<String> booksInLibrary(Context ctx) {
        Set<String> out = new LinkedHashSet<>();
        for (Track t : Store.get(ctx).tracks) {
            String id = ContentRepo.bookIdFor(t);
            if (id != null) out.add(id);
        }
        // 导入阅读器第 3 步：在册的导入文档也能打开阅读页（伪曲目），同一判据算「有」
        for (DocRegistry.Entry e : DocStore.get(ctx).live()) out.add(e.bookId);
        return out;
    }

    /** 找含该句的曲目（论语按篇，找含该句的那一篇）；没有返回 null */
    public static Track trackFor(Context ctx, String bookId, String sentId) {
        // 导入文档不在书库曲目里：在册的给伪曲目（已删的给 null，提示无法跳回）
        if (DocRegistry.isUserDoc(bookId)) return DocStore.get(ctx).pseudoTrack(bookId);
        Store store = Store.get(ctx);
        for (Track t : store.tracks) {
            if (!bookId.equals(ContentRepo.bookIdFor(t))) continue;
            if (!"lunyu".equals(bookId)) return t;
            ContentRepo.Book b = ContentRepo.bookForTrack(ctx, t);
            if (b == null) continue;
            for (ContentRepo.Sentence s : b.flat) {
                if (sentId.equals(s.id)) return t;
            }
        }
        return null;
    }

    /** 打开阅读页并滚到该句；找不到曲目时提示并返回 false */
    public static boolean open(Activity act, String bookId, String sentId) {
        Track target = bookId == null || sentId == null ? null : trackFor(act, bookId, sentId);
        if (target == null) {
            Toast.makeText(act, DocRegistry.isUserDoc(bookId) ? "这份文档已删除，无法跳回"
                    : "这本书的音频不在列表里，无法跳回", Toast.LENGTH_SHORT).show();
            return false;
        }
        Intent i = new Intent(act, ReaderActivity.class);
        i.putExtra(ReaderActivity.EXTRA_TRACK_ID, target.id);
        i.putExtra(ReaderActivity.EXTRA_SCROLL_SENT_ID, sentId);
        act.startActivity(i);
        return true;
    }
}
