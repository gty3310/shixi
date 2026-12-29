package com.ti.songdu;

import android.content.Context;

import java.util.List;

/** 「某书第几篇」落到哪条曲目的哪一段音频（口径同篇目页与首页节行）。 */
public final class ChapterTarget {
    public final Track track;
    public final long startMs;
    public final long endMs;

    private ChapterTarget(Track track, long startMs, long endMs) {
        this.track = track;
        this.startMs = startMs;
        this.endMs = endMs;
    }

    /** 书没下载、曲目不在、或这一篇没有音频返回 null */
    public static ChapterTarget find(Context c, Store store, String bookId, int chapterIndex) {
        ContentRepo.Book book = ContentRepo.load(c, bookId);
        if (book != null && VoicePref.isAssetVoice(VoicePref.getVoice(c, bookId))) {
            ContentRepo.Book voiced = ContentRepo.loadVoice(c, bookId, VoicePref.getVoice(c, bookId));
            if (voiced != null) book = voiced;
        }
        if (book == null || chapterIndex < 0 || chapterIndex >= book.chapters.size()) return null;
        Track t = null;
        if ("lunyu".equals(bookId)) {
            t = store.findTrack(String.format(java.util.Locale.ROOT, "preset-lunyu-%02d", chapterIndex + 1));
        }
        if (t == null) {
            List<Track> ts = PlanBooks.tracksOfBook(store, bookId);
            if (ts.isEmpty()) return null;
            t = ts.get(0);
        }
        long start = -1, end = -1;
        for (ContentRepo.Sentence sn : book.chapters.get(chapterIndex).sentences) {
            if (sn.noAudio || sn.startMs < 0) continue;
            if (start < 0) start = sn.startMs;
            if (sn.endMs > end) end = sn.endMs;
        }
        if (start < 0 || end <= start) return null;
        double scale = ContentRepo.scaleFor(t, book);
        return new ChapterTarget(t, Math.round(start * scale), Math.round(end * scale));
    }
}
