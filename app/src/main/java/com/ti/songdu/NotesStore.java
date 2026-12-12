package com.ti.songdu;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * v1.16.0 点句笔记＋颜色标记的本地库（files/notes.json）。
 * 与识读统计 recite_stats.json 分开存储、互不污染；删书/删音频不删笔记
 * （口径同「删书不动 records」）。
 *
 * 一句一条：唯一键（bookId＋sentId）。字段：所在章 id、句在打开书中的 flat
 * （仅呈现参考，定位以 sentId 为准）、整句文本（繁体，复习页展示用）、
 * 标记色（0 无 / 1 浅黄 / 2 浅绿 / 3 浅蓝）、笔记正文（可空）、时间。
 * 标记取消且笔记为空时整条自动删除（不留空条目）。
 *
 * 选句模式（多句笔记）：一条笔记可以挂在连续的一段句子上——仍存在段首句这一条里
 * （键不变），另记段尾句 endSentId/endFlat 与整段文本 rangeText；单句笔记段首＝段尾、
 * 这两项留空，旧数据原样即单句笔记，无需迁移。标色仍逐句存（每句自己的 mark）。
 * 写入分两个口子：setMark 只改标色、setNote 只改笔记与它的段——互不覆盖，
 * 不会因为给段首句换个颜色就把整段笔记的范围冲掉。
 *
 * 笔记标签与可见范围（查询一期）：标签、可见范围都属于笔记本身——随 setNote 写、
 * 笔记删掉时一并清掉。可见范围先只落「自己看」：朋友可见／公开要等云端账号与
 * 好友关系，届时这里只是把存下的值同步上去，存储形态不用再改。
 * 标签词表＝预设＋用户自建＋笔记里已用到的（派生，不另存一份「已用标签」）；
 * 只有「自建了但还没用上」的标签需要单独记下（customTags），否则下次就找不回来了。
 */
public final class NotesStore {

    public static final int MARK_NONE = 0;
    public static final int MARK_YELLOW = 1;
    public static final int MARK_GREEN = 2;
    public static final int MARK_BLUE = 3;

    public static final String[] MARK_NAMES = {"", "浅黄标记", "浅绿标记", "浅蓝标记"};

    /** 笔记可见范围：自己看 / 朋友可见 / 公开（后两档待云端上线） */
    public static final int VIS_PRIVATE = 0;
    public static final int VIS_FRIENDS = 1;
    public static final int VIS_PUBLIC = 2;

    /** 预设标签（用户可另建） */
    public static final String[] PRESET_TAGS = {"疑问", "有待实践", "心得", "要背熟", "存疑待查"};

    /** 标签最长字数（超出截断） */
    public static final int TAG_MAX_LEN = 8;

    /** 规整一个标签：去空白与开头的 #，截长；不合法返回空串 */
    public static String normalizeTag(String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        while (t.startsWith("#") || t.startsWith("＃")) t = t.substring(1).trim();
        t = t.replaceAll("[\\s|,，]+", "");
        if (t.codePointCount(0, t.length()) > TAG_MAX_LEN) {
            t = t.substring(0, t.offsetByCodePoints(0, TAG_MAX_LEN));
        }
        return t;
    }

    /** 规整一组标签：逐个 normalize、去空、去重、保序 */
    public static List<String> normalizeTags(List<String> raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        for (String r : raw) {
            String t = normalizeTag(r);
            if (!t.isEmpty() && !out.contains(t)) out.add(t);
        }
        return out;
    }

    public static final class Item {
        public String bookId, chapterId, sentId, sentText;
        public int flat;
        public int mark = MARK_NONE;
        public String note = "";
        /** 多句笔记的段尾句（空＝单句笔记，段尾即本句） */
        public String endSentId = "";
        public int endFlat = -1;
        /** 多句笔记的整段文本（复习页、今日一句展示用；单句笔记为空） */
        public String rangeText = "";
        /** 笔记标签（随笔记，笔记删掉即清空） */
        public List<String> tags = new ArrayList<>();
        /** 笔记可见范围（VIS_*；随笔记） */
        public int visibility = VIS_PRIVATE;
        public long createdAt, updatedAt;

        /** 笔记是否挂在多句上 */
        public boolean isRange() {
            return endSentId != null && !endSentId.isEmpty() && !endSentId.equals(sentId);
        }

        /** 笔记所挂原文：多句为整段，单句为本句 */
        public String displayText() {
            return isRange() && rangeText != null && !rangeText.isEmpty() ? rangeText
                    : (sentText == null ? "" : sentText);
        }

        boolean hasNote() {
            return note != null && !note.trim().isEmpty();
        }

        public String key() {
            return bookId + "|" + sentId;
        }

        public boolean isEmpty() {
            return mark == MARK_NONE && (note == null || note.trim().isEmpty());
        }
    }

    private final File file;
    private final Map<String, Item> items = new LinkedHashMap<>();
    /** 用户自建的标签（含尚未用在任何笔记上的） */
    private final List<String> customTags = new ArrayList<>();

    private static NotesStore instance;

    public static synchronized NotesStore get(Context ctx) {
        if (instance == null) instance = new NotesStore(ctx);
        return instance;
    }

    private NotesStore(Context ctx) {
        this(new File(ctx.getFilesDir(), "notes.json"));
    }

    /** 直接指定落盘文件（桌面 harness 用；App 内一律走 get(ctx) 单例） */
    NotesStore(File file) {
        this.file = file;
        load();
    }

    public synchronized Item getItem(String bookId, String sentId) {
        if (bookId == null || sentId == null) return null;
        return items.get(bookId + "|" + sentId);
    }

    /** 取得或新建一句的条目（不落盘） */
    private Item touch(String bookId, String chapterId, String sentId, int flat,
                       String sentText, long now) {
        String key = bookId + "|" + sentId;
        Item it = items.get(key);
        if (it == null) {
            it = new Item();
            it.bookId = bookId;
            it.sentId = sentId;
            it.createdAt = now;
            items.put(key, it);
        }
        if (chapterId != null) it.chapterId = chapterId;
        if (flat >= 0) it.flat = flat;
        if (sentText != null) it.sentText = sentText;
        it.updatedAt = now;
        return it;
    }

    /** 变空（无标记＋无笔记）则整条删除；否则落盘 */
    private void settle(Item it) {
        if (it.isEmpty()) items.remove(it.key());
        save();
    }

    /** 只改一句的标色（笔记与它的段原样不动） */
    public synchronized void setMark(String bookId, String chapterId, String sentId,
                                     int flat, String sentText, int mark) {
        if (bookId == null || sentId == null) return;
        Item it = touch(bookId, chapterId, sentId, flat, sentText, System.currentTimeMillis());
        it.mark = mark;
        settle(it);
    }

    /**
     * 只改一条笔记与它所挂的段（标色原样不动）。段首句即这条笔记的键；
     * endSentId 为空或等于段首＝单句笔记。note 为空＝删笔记（段、标签、可见范围一并清掉）。
     * tags 为 null＝标签不动（如今日一句只改正文）；visibility 小于 0＝可见范围不动。
     */
    public synchronized void setNote(String bookId, String chapterId, String sentId, int flat,
                                     String sentText, String endSentId, int endFlat,
                                     String rangeText, String note,
                                     List<String> tags, int visibility) {
        if (bookId == null || sentId == null) return;
        Item it = touch(bookId, chapterId, sentId, flat, sentText, System.currentTimeMillis());
        it.note = note == null ? "" : note;
        boolean has = it.hasNote();
        boolean range = has && endSentId != null && !endSentId.isEmpty()
                && !endSentId.equals(sentId);
        it.endSentId = range ? endSentId : "";
        it.endFlat = range ? endFlat : -1;
        it.rangeText = range && rangeText != null ? rangeText : "";
        if (!has) {
            it.tags = new ArrayList<>();
            it.visibility = VIS_PRIVATE;
        } else {
            if (tags != null) it.tags = normalizeTags(tags);
            if (visibility >= VIS_PRIVATE && visibility <= VIS_PUBLIC) it.visibility = visibility;
        }
        settle(it);
    }

    /**
     * 标签词表：预设 → 用户自建 → 笔记里用到的其他标签（派生），去重保序。
     * 选标签的界面只认这一处。
     */
    public synchronized List<String> tagVocabulary() {
        List<String> out = new ArrayList<>();
        for (String t : PRESET_TAGS) if (!out.contains(t)) out.add(t);
        for (String t : customTags) if (!out.contains(t)) out.add(t);
        for (Item it : items.values()) {
            if (!it.hasNote()) continue;
            for (String t : it.tags) if (!out.contains(t)) out.add(t);
        }
        return out;
    }

    /** 新建一个标签（下次写别的笔记也能选）；返回规整后的标签，不合法返回空串 */
    public synchronized String addCustomTag(String raw) {
        String t = normalizeTag(raw);
        if (t.isEmpty()) return "";
        boolean preset = false;
        for (String p : PRESET_TAGS) if (p.equals(t)) preset = true;
        if (!preset && !customTags.contains(t)) {
            customTags.add(t);
            save();
        }
        return t;
    }

    public synchronized void remove(String bookId, String sentId) {
        if (items.remove(bookId + "|" + sentId) != null) save();
    }

    /** 全部条目，按更新时间倒序（复习页「我的笔记」用） */
    public synchronized List<Item> allDesc() {
        List<Item> out = new ArrayList<>(items.values());
        out.sort((a, b) -> Long.compare(b.updatedAt, a.updatedAt));
        return out;
    }

    /** 某书有笔记正文的条目（阅读页画「笔记挂在哪几句」用） */
    public synchronized List<Item> notesForBook(String bookId) {
        List<Item> out = new ArrayList<>();
        for (Item it : items.values()) {
            if (it.bookId.equals(bookId) && it.hasNote()) out.add(it);
        }
        return out;
    }

    /** 某书的标记映射 sentId → mark（阅读页渲染时注入） */
    public synchronized Map<String, Integer> marksForBook(String bookId) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Item it : items.values()) {
            if (it.bookId.equals(bookId) && it.mark != MARK_NONE) {
                out.put(it.sentId, it.mark);
            }
        }
        return out;
    }

    // ---------- 落盘（tmp＋rename，同 ReciteStats 口径） ----------

    private void load() {
        if (!file.exists()) return;
        try {
            byte[] buf = new byte[(int) file.length()];
            FileInputStream in = new FileInputStream(file);
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n < 0) break;
                off += n;
            }
            in.close();
            JSONObject root = new JSONObject(new String(buf, 0, off, StandardCharsets.UTF_8));
            JSONArray ct = root.optJSONArray("customTags");
            if (ct != null) {
                List<String> raw = new ArrayList<>();
                for (int k = 0; k < ct.length(); k++) raw.add(ct.optString(k, ""));
                customTags.addAll(normalizeTags(raw));
            }
            JSONArray arr = root.optJSONArray("items");
            if (arr == null) return;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Item it = new Item();
                it.bookId = o.getString("bookId");
                it.sentId = o.getString("sentId");
                it.chapterId = o.optString("chapterId", "");
                it.flat = o.optInt("flat");
                it.sentText = o.optString("sentText", "");
                it.mark = o.optInt("mark", MARK_NONE);
                it.note = o.optString("note", "");
                it.endSentId = o.optString("endSentId", "");
                it.endFlat = o.optInt("endFlat", -1);
                it.rangeText = o.optString("rangeText", "");
                JSONArray tg = o.optJSONArray("tags");
                if (tg != null) {
                    List<String> raw = new ArrayList<>();
                    for (int k = 0; k < tg.length(); k++) raw.add(tg.optString(k, ""));
                    it.tags = normalizeTags(raw);
                }
                int vis = o.optInt("visibility", VIS_PRIVATE);
                it.visibility = vis >= VIS_PRIVATE && vis <= VIS_PUBLIC ? vis : VIS_PRIVATE;
                it.createdAt = o.optLong("createdAt");
                it.updatedAt = o.optLong("updatedAt");
                items.put(it.key(), it);
            }
        } catch (Exception ignored) {
            items.clear();
            customTags.clear();
        }
    }

    private void save() {
        try {
            JSONObject root = new JSONObject();
            JSONArray arr = new JSONArray();
            for (Item it : items.values()) {
                JSONObject o = new JSONObject();
                o.put("bookId", it.bookId);
                o.put("sentId", it.sentId);
                o.put("chapterId", it.chapterId == null ? "" : it.chapterId);
                o.put("flat", it.flat);
                o.put("sentText", it.sentText == null ? "" : it.sentText);
                o.put("mark", it.mark);
                o.put("note", it.note == null ? "" : it.note);
                if (it.isRange()) {
                    o.put("endSentId", it.endSentId);
                    o.put("endFlat", it.endFlat);
                    o.put("rangeText", it.rangeText == null ? "" : it.rangeText);
                }
                if (it.hasNote() && it.tags != null && !it.tags.isEmpty()) {
                    o.put("tags", new JSONArray(it.tags));
                }
                if (it.hasNote() && it.visibility != VIS_PRIVATE) o.put("visibility", it.visibility);
                o.put("createdAt", it.createdAt);
                o.put("updatedAt", it.updatedAt);
                arr.put(o);
            }
            root.put("items", arr);
            if (!customTags.isEmpty()) root.put("customTags", new JSONArray(customTags));
            byte[] bytes = root.toString().getBytes(StandardCharsets.UTF_8);
            File tmp = new File(file.getParentFile(), "notes.json.tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            out.write(bytes);
            out.close();
            if (!tmp.renameTo(file)) {
                FileOutputStream out2 = new FileOutputStream(file);
                out2.write(bytes);
                out2.close();
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (Exception ignored) {
        }
    }
}
