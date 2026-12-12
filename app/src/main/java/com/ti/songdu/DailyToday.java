package com.ti.songdu;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 今日一句的 Android 侧拼装：读笔记（NotesStore）、读精选（DailyContent）、
 * 交给 DailyPicker 决定今天是哪一句（精选只取书库里已有的书，见 SentenceLocator.booksInLibrary），
 * 再拼成一张四屏卡片要的全部内容。
 * 挑选状态只存 daily_prefs/state 一处。
 */
public final class DailyToday {

    public static final class Card {
        public String kind;          // DailyPicker.NOTE / CURATED
        public String key;
        public String bookId, bookTitle, source;
        public String textS;         // 今日一句正文（简体）
        public String sentId;        // 笔记有；精选在需要时再按 anchor 定位
        public String anchor;
        public final List<String[]> gloss = new ArrayList<>();
        public String trans, insight;
        public String myNote;        // 我的笔记正文（笔记来源时）
        public String question;
        public final List<String> options = new ArrayList<>();
    }

    /** 笔记没有配到精选时用的通用默想题（修身／君子／知行合一／日常） */
    private static final String[][] GENERIC = {
            {"这句话今天能落在哪一件事上？", "对家人说话时", "做手上的工作时", "独处、没人看见时"},
            {"君子会怎样对待这句话？", "先要求自己，不责备别人", "说到就去做", "遇到不顺也不抱怨"},
            {"知道了，今天怎么去行？", "找一件小事立刻做", "改掉一个小习惯", "晚上回想做到了没有"},
            {"这句话照见了你的哪一处？", "急躁", "懈怠", "爱面子"},
    };

    private DailyToday() {}

    /** 今天这一句；笔记与精选都没有时返回 null */
    public static synchronized Card today(Context ctx) {
        NotesStore notes = NotesStore.get(ctx);
        List<NotesStore.Item> items = notesInOrder(notes);
        List<String> noteKeys = new ArrayList<>();
        for (NotesStore.Item it : items) noteKeys.add(it.key());

        BookPositionTable.Rec lp = BookPosition.recentAudio(ctx);
        String poolId = lp != null && lp.bookId != null && !lp.bookId.isEmpty() ? lp.bookId : "all";

        SharedPreferences sp = ctx.getSharedPreferences("daily_prefs", Context.MODE_PRIVATE);
        DailyPicker.State st = loadState(sp.getString("state", null));
        DailyPicker.Pick p = DailyPicker.pick(st, LocalDate.now().toString(), noteKeys, poolId,
                DailyContent.bookOfId(ctx), SentenceLocator.booksInLibrary(ctx));
        if (p == null) return null;
        sp.edit().putString("state", saveState(st)).apply();

        if (DailyPicker.NOTE.equals(p.kind)) {
            for (NotesStore.Item it : items) if (it.key().equals(p.key)) return fromNote(ctx, it);
            return null;
        }
        DailyContent.Line l = DailyContent.byId(ctx, p.key);
        return l == null ? null : fromLine(l);
    }

    /** 参与轮换的笔记：有笔记正文或有颜色标记的句子，按写下先后升序 */
    static List<NotesStore.Item> notesInOrder(NotesStore notes) {
        List<NotesStore.Item> out = new ArrayList<>(notes.allDesc());
        for (Iterator<NotesStore.Item> i = out.iterator(); i.hasNext(); ) {
            if (i.next().isEmpty()) i.remove();
        }
        out.sort((a, b) -> Long.compare(a.createdAt, b.createdAt));
        return out;
    }

    static Card fromNote(Context ctx, NotesStore.Item it) {
        Card c = new Card();
        c.kind = DailyPicker.NOTE;
        c.key = it.key();
        c.bookId = it.bookId;
        PlanBooks.BookInfo bi = PlanBooks.infoOf(it.bookId);
        c.bookTitle = bi != null ? bi.title : Bookstore.bookTitleOf(it.bookId);
        c.sentId = it.sentId;
        c.myNote = it.note == null ? "" : it.note.trim();
        SentenceLocator.Hit h = SentenceLocator.findById(ctx, it.bookId, it.sentId);
        String tS = h != null && h.textS != null && !h.textS.isEmpty() ? h.textS : it.sentText;
        String tT = h != null ? h.textT : it.sentText;
        c.textS = tS == null ? "" : tS;
        // 多句笔记：卡片原文显示整段（笔记挂在哪几句就显示哪几句）
        if (it.isRange() && it.rangeText != null && !it.rangeText.isEmpty()) c.textS = it.rangeText;
        c.source = h != null ? chapterTitle(ctx, it.bookId, h.chapterId) : "";
        DailyContent.Line l = DailyContent.forSentence(ctx, it.bookId, tS, tT);
        if (l != null) {
            c.gloss.addAll(l.gloss);
            c.trans = l.trans;
            c.insight = l.insight;
            c.question = l.question;
            c.options.addAll(l.options);
            if (c.source.isEmpty()) c.source = l.source;
        } else {
            String[] g = GENERIC[Math.floorMod(c.key.hashCode(), GENERIC.length)];
            c.question = g[0];
            for (int i = 1; i < g.length; i++) c.options.add(g[i]);
        }
        return c;
    }

    static Card fromLine(DailyContent.Line l) {
        Card c = new Card();
        c.kind = DailyPicker.CURATED;
        c.key = l.id;
        c.bookId = l.bookId;
        c.bookTitle = l.bookTitle;
        c.source = l.source;
        c.textS = l.textS;
        c.anchor = l.anchor;
        c.gloss.addAll(l.gloss);
        c.trans = l.trans;
        c.insight = l.insight;
        c.question = l.question;
        c.options.addAll(l.options);
        return c;
    }

    private static String chapterTitle(Context ctx, String bookId, String chapterId) {
        ContentRepo.Book b = ContentRepo.load(ctx, bookId);
        if (b == null || chapterId == null) return "";
        for (ContentRepo.Chapter ch : b.chapters) if (chapterId.equals(ch.id)) return ch.title == null ? "" : ch.title;
        return "";
    }

    /**
     * 把今天的默想存进我的笔记（唯一写入口仍是 NotesStore.upsert）。
     * 已有笔记：在原笔记后追加一行，保留颜色标记；精选句：按 anchor 找到原句后新建。
     * @return 是否存成（书未下载、找不到原句时 false）
     */
    public static boolean saveReflection(Context ctx, Card c, String reflection) {
        String line = "默想（" + LocalDate.now() + "）：" + reflection.trim();
        NotesStore ns = NotesStore.get(ctx);
        SentenceLocator.Hit h = c.sentId != null
                ? SentenceLocator.findById(ctx, c.bookId, c.sentId)
                : SentenceLocator.findByAnchor(ctx, c.bookId, c.anchor);
        String sentId = h != null ? h.sentId : c.sentId;
        if (sentId == null) return false;
        NotesStore.Item old = ns.getItem(c.bookId, sentId);
        if (old == null && h == null) return false;
        String note = old != null && old.note != null && !old.note.trim().isEmpty()
                ? old.note.trim() + "\n" + line : line;
        String chapterId = h != null ? h.chapterId : old.chapterId;
        int flat = h != null ? h.flat : old.flat;
        String sentText = h != null ? (h.textT != null && !h.textT.isEmpty() ? h.textT : h.textS) : null;
        // 只改笔记：颜色标记原样；原笔记挂在多句上的，追加后仍挂在那一段；标签与可见范围不动
        boolean range = old != null && old.isRange();
        ns.setNote(c.bookId, chapterId, sentId, flat, sentText,
                range ? old.endSentId : "", range ? old.endFlat : -1,
                range ? old.rangeText : "", note, null, -1);
        return true;
    }

    /** 原文所在句 id（打开阅读页用）；找不到返回 null */
    public static String sentIdFor(Context ctx, Card c) {
        if (c.sentId != null) return c.sentId;
        SentenceLocator.Hit h = SentenceLocator.findByAnchor(ctx, c.bookId, c.anchor);
        return h == null ? null : h.sentId;
    }

    // ---------- 状态存取 ----------
    static DailyPicker.State loadState(String json) {
        DailyPicker.State st = new DailyPicker.State();
        if (json == null) return st;
        try {
            JSONObject o = new JSONObject(json);
            st.date = o.optString("date", null);
            st.kind = o.optString("kind", null);
            st.key = o.optString("key", null);
            st.noteCursor = o.optInt("noteCursor", 0);
            st.noteRoundDone = o.optBoolean("noteRoundDone", false);
            JSONObject pc = o.optJSONObject("poolCursor");
            if (pc != null) {
                for (Iterator<String> k = pc.keys(); k.hasNext(); ) {
                    String id = k.next();
                    st.poolCursor.put(id, pc.optInt(id));
                }
            }
        } catch (Exception ignored) {
        }
        return st;
    }

    static String saveState(DailyPicker.State st) {
        try {
            JSONObject o = new JSONObject();
            o.put("date", st.date);
            o.put("kind", st.kind);
            o.put("key", st.key);
            o.put("noteCursor", st.noteCursor);
            o.put("noteRoundDone", st.noteRoundDone);
            o.put("poolCursor", new JSONObject(st.poolCursor));
            return o.toString();
        } catch (Exception e) {
            return null;
        }
    }
}
