package com.ti.songdu;

import java.util.Locale;

/**
 * 导入的总入口（纯逻辑、无 Android 依赖，桌面 harness 直驱）：五路输入 → 各格式
 * parser → DocModel → 长章自动分段。不碰存储（{@link DocStore}）与界面。
 *
 * 两道闸（导入阅读器设计定稿 §2.1、§3.7）：
 *  - 原文件：PDF/EPUB ≤ 50 MB，TXT/MD ≤ 10 MB；
 *  - 抽出文字：≤ 300 万字。
 * 超闸、编码认不出、没有正文，都抛 {@link DocImportError}，带给用户看的原因。
 *
 * 本步（数据层）支持 TXT、Markdown 与粘贴；PDF/EPUB 的 parser 在第 7 步接入，
 * 现在明确报「暂不支持」，不装作能导。
 */
public final class DocImporter {

    public enum Format { TXT, MARKDOWN, PDF, EPUB }

    public static final long MAX_TEXT_FILE_BYTES = 10L * 1024 * 1024;
    public static final long MAX_BINARY_FILE_BYTES = 50L * 1024 * 1024;
    public static final int MAX_CHARS = 3_000_000;

    private DocImporter() {}

    /** 按文件名后缀认格式；认不出返回 null */
    public static Format formatOf(String fileName) {
        if (fileName == null) return null;
        String n = fileName.toLowerCase(Locale.ROOT).trim();
        if (n.endsWith(".txt") || n.endsWith(".text")) return Format.TXT;
        if (n.endsWith(".md") || n.endsWith(".markdown") || n.endsWith(".mdown")) return Format.MARKDOWN;
        if (n.endsWith(".pdf")) return Format.PDF;
        if (n.endsWith(".epub")) return Format.EPUB;
        return null;
    }

    /** 文件名去掉后缀作书名的兜底 */
    public static String titleFromFileName(String fileName) {
        if (fileName == null || fileName.trim().isEmpty()) return "未命名文档";
        String n = fileName.trim();
        int slash = Math.max(n.lastIndexOf('/'), n.lastIndexOf('\\'));
        if (slash >= 0) n = n.substring(slash + 1);
        int dot = n.lastIndexOf('.');
        if (dot > 0) n = n.substring(0, dot);
        return n.isEmpty() ? "未命名文档" : n;
    }

    /** 第一道闸：导入前按文件大小拦截（拿到大小即可判，不必先读入内存） */
    public static void checkFileSize(Format f, long bytes) throws DocImportError {
        long cap = (f == Format.PDF || f == Format.EPUB) ? MAX_BINARY_FILE_BYTES : MAX_TEXT_FILE_BYTES;
        if (bytes > cap) {
            throw new DocImportError(DocImportError.Kind.FILE_TOO_LARGE,
                    "文件太大：" + mb(bytes) + "，这种格式最多 " + mb(cap));
        }
    }

    /**
     * 导入一个文件的内容。
     * @param mdLevel Markdown 的切章基准层级（1–6）；≤0 时取文中最浅的标题级别
     */
    public static DocModel importFile(String fileName, byte[] data, int mdLevel) throws DocImportError {
        Format f = formatOf(fileName);
        if (f == null) throw new DocImportError(DocImportError.Kind.UNSUPPORTED, "不认识这种文件，目前支持 TXT 和 Markdown");
        checkFileSize(f, data == null ? 0 : data.length);
        if (f == Format.PDF || f == Format.EPUB) {
            throw new DocImportError(DocImportError.Kind.UNSUPPORTED,
                    (f == Format.PDF ? "PDF" : "EPUB") + " 导入还在做，暂时请先转成 TXT");
        }
        DocText.Decoded d = DocText.decode(data);
        if (d == null) {
            throw new DocImportError(DocImportError.Kind.ENCODING, "认不出这个文件的编码，请转存为 UTF-8 后再导入");
        }
        String title = titleFromFileName(fileName);
        return finish(f == Format.MARKDOWN ? parseMd(d.text, mdLevel, title) : DocParser.parseText(d.text, title));
    }

    /** 粘贴：markdown=true 按 Markdown 收（按标题切章），否则按纯文本收（认章标记行） */
    public static DocModel importPasted(String text, boolean markdown, int mdLevel, String title) throws DocImportError {
        String t = title == null || title.trim().isEmpty() ? "粘贴的文字" : title.trim();
        String body = text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n');
        return finish(markdown ? parseMd(body, mdLevel, t) : DocParser.parseText(body, t));
    }

    private static DocModel parseMd(String text, int level, String title) {
        int lv = level > 0 ? level : DocParser.shallowestHeadingLevel(text);
        return DocParser.parseMarkdown(text, lv <= 0 ? 1 : lv, title);
    }

    /** 第二道闸＋空文档检查＋长章自动分段 */
    private static DocModel finish(DocModel m) throws DocImportError {
        int chars = m.chars();
        if (chars == 0 || m.chapters.isEmpty()) throw new DocImportError(DocImportError.Kind.EMPTY, "没有读到正文");
        if (chars > MAX_CHARS) {
            throw new DocImportError(DocImportError.Kind.TEXT_TOO_LONG,
                    "文字太多：约 " + (chars / 10000) + " 万字，最多 " + (MAX_CHARS / 10000) + " 万字");
        }
        return DocSegmenter.apply(m);
    }

    private static String mb(long bytes) {
        return String.format(Locale.ROOT, "%.1f MB", bytes / 1024.0 / 1024.0);
    }
}
