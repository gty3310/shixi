package com.ti.songdu;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 导入文档的本机存储（导入阅读器设计定稿 §3.2、§3.3、§2.6）。
 *
 *  - 正文：内容包 JSON，经 v1.8.2 既有入口 {@link ContentRepo#saveUserBook} 存到
 *    files/usercontent/&lt;bookId&gt;.json——ContentRepo.load、笔记、复习、今日一句都能直接用；
 *  - 登记表：files/userdocs.json（{@link DocRegistry}，只存元数据）；
 *  - 原文件不留（导入成功即弃，避免成为第二份真源）；全部只在本机，没有任何上传通道。
 *
 * 章表冻结：内容包一经写入，章与句不再重切；改名只改书名字段，删除只删正文、登记表留墓碑。
 * 删书不删账、不删笔记（同 ChapterStatsStore／NotesStore 先例）。
 */
public final class DocStore {

    private static DocStore instance;

    private final Context app;
    private final File file;
    private DocRegistry reg;

    public static synchronized DocStore get(Context ctx) {
        if (instance == null) instance = new DocStore(ctx.getApplicationContext());
        return instance;
    }

    private DocStore(Context app) {
        this.app = app;
        this.file = new File(app.getFilesDir(), "userdocs.json");
        this.reg = DocRegistry.decode(readFile());
    }

    public synchronized java.util.List<DocRegistry.Entry> live() { return reg.live(); }

    /** 全部条目（含墓碑）：统计聚合用——删书不删账，已删文档的历史遍数仍要计入
     *  全书合计（计划页热力格，拍板 A）。返回拷贝，调用方改动不影响登记表。 */
    public synchronized java.util.List<DocRegistry.Entry> all() {
        return new java.util.ArrayList<>(reg.entries);
    }

    /** 含墓碑 */
    public synchronized DocRegistry.Entry get(String bookId) { return reg.get(bookId); }

    /**
     * 导入文档的伪曲目（DESIGN §3.3）：只在内存里构造、从不进 tracks.json 与书库，
     * 因而不进曲目账（records.json）、不上首页书单。{@code contentId} 必设为 ud_ id——
     * {@link ContentRepo#bookIdFor} 先看 contentId，标题含「大学」的文档才不会被按名猜成《大学》。
     * 已删（墓碑）或不在册返回 null。
     */
    public synchronized Track pseudoTrack(String bookId) {
        return DocRegistry.pseudoTrack(reg.get(bookId));
    }

    /** 同一份文字已在册时返回那一条（导入确认页提示「已导入过」用） */
    public synchronized DocRegistry.Entry findDuplicate(DocModel m) {
        return reg.findLiveByFingerprint(DocPack.fingerprint(m));
    }

    /**
     * 确认导入：生成新 bookId（即便同一份文字已导入过，用户选「仍作新书导入」也走这里，
     * 旧账留在旧书名下不迁移），写内容包，再登记。内容包写成登记失败时撤掉内容包，不留半成品。
     */
    public synchronized DocRegistry.Entry add(DocModel m, DocImporter.Format format) throws DocImportError {
        String bookId = DocRegistry.newBookId();
        DocPack.Result r = DocPack.build(m, bookId);
        if (!ContentRepo.saveUserBook(app, bookId, r.json)) {
            throw new DocImportError(DocImportError.Kind.BROKEN, "存储失败，手机空间可能不够");
        }
        DocRegistry.Entry e = new DocRegistry.Entry();
        e.bookId = bookId;
        e.title = m.title;
        e.format = format == null ? "PASTE" : format.name();
        e.fingerprint = DocPack.fingerprint(m);
        e.importedAt = System.currentTimeMillis();
        e.chapters = r.chapters;
        e.sentences = r.sentences;
        e.chars = r.chars;
        reg.entries.add(e);
        if (!save()) {
            reg.entries.remove(e);
            ContentRepo.deleteUserBook(app, bookId);
            throw new DocImportError(DocImportError.Kind.BROKEN, "存储失败，手机空间可能不够");
        }
        return e;
    }

    /** 改名：登记表与内容包的书名一起改（章表不动） */
    public synchronized boolean rename(String bookId, String title) {
        DocRegistry.Entry e = reg.get(bookId);
        String t = title == null ? "" : title.trim();
        if (e == null || e.deleted() || t.isEmpty()) return false;
        try {
            File f = ContentRepo.userContentFile(app, bookId);
            JSONObject o = new JSONObject(IoUtil.readUtf8(new FileInputStream(f)));
            o.put("title", t);
            if (!ContentRepo.saveUserBook(app, bookId, o.toString())) return false;
        } catch (Exception ex) {
            return false;
        }
        String old = e.title;
        e.title = t;
        if (!save()) { e.title = old; return false; }
        return true;
    }

    /** 删除：删正文、登记表留墓碑（标题快照、删除时间）；账与笔记不动 */
    public synchronized boolean delete(String bookId) {
        DocRegistry.Entry e = reg.get(bookId);
        if (e == null || e.deleted()) return false;
        e.deletedAt = System.currentTimeMillis();
        if (!save()) { e.deletedAt = 0; return false; }
        ContentRepo.deleteUserBook(app, bookId);
        return true;
    }

    // ---------- 落盘（tmp＋rename，同 NotesStore 口径） ----------

    private String readFile() {
        if (!file.exists()) return "";
        try {
            return IoUtil.readUtf8(new FileInputStream(file));
        } catch (Exception e) {
            return "";
        }
    }

    private boolean save() {
        try {
            byte[] bytes = reg.encode().getBytes(StandardCharsets.UTF_8);
            File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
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
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
