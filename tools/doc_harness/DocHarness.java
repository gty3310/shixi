import com.ti.songdu.DocImportError;
import com.ti.songdu.DocImporter;
import com.ti.songdu.DocModel;
import com.ti.songdu.DocPack;
import com.ti.songdu.DocRegistry;
import com.ti.songdu.DocParser;
import com.ti.songdu.DocSegmenter;
import com.ti.songdu.DocSentenceSplitter;
import com.ti.songdu.DocSummary;
import com.ti.songdu.DocText;
import com.ti.songdu.Track;
import com.ti.songdu.TtsSentenceChunker;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 导入阅读器第 2 步（数据层）桌面 harness：分句、编码识别、TXT/Markdown 切章、
 * 长章自动分段、内容包输出、两道闸；第 3 步加导入确认页文案与伪曲目。
 * 全是纯逻辑本体直驱，样本为合成文本。
 *
 * 跑法（仓根目录；org.json 用 tools/model_harness/lib 下的 json-20231013.jar，同 TtsHarness）：
 *   javac -encoding UTF-8 -cp tools/model_harness/lib/json-20231013.jar -d /tmp/doc_harness \
 *     -sourcepath app/src/main/java tools/doc_harness/DocHarness.java
 *   java -Dstdout.encoding=UTF-8 -cp /tmp/doc_harness:tools/model_harness/lib/json-20231013.jar DocHarness
 */
public class DocHarness {

    static int pass = 0, fail = 0;

    static void check(String name, boolean cond) {
        if (cond) { pass++; System.out.println("  ok   " + name); }
        else { fail++; System.out.println("  FAIL " + name); }
    }

    static void eq(String name, Object want, Object got) {
        boolean ok = want == null ? got == null : want.equals(got);
        if (ok) { pass++; System.out.println("  ok   " + name); }
        else { fail++; System.out.println("  FAIL " + name + "  want=" + want + "  got=" + got); }
    }

    static String repeat(String s, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append(s);
        return b.toString();
    }

    static String nonSpace(String s) { return s.replaceAll("[\\s\\u3000]", ""); }

    static String joinAll(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (String s : l) b.append(s);
        return b.toString();
    }

    public static void main(String[] args) throws Exception {
        splitter();
        encoding();
        txt();
        markdown();
        segmenter();
        pack();
        importer();
        registry();
        summary();
        pseudo();
        System.out.println("DocHarness: " + pass + "/" + (pass + fail));
        if (fail > 0) System.exit(1);
    }

    static void splitter() {
        System.out.println("[DocSentenceSplitter]");
        List<String> a = DocSentenceSplitter.split("子曰：「學而時習之，不亦說乎？」有朋自遠方來。", 120);
        eq("收尾引号随本句", "子曰：「學而時習之，不亦說乎？」", a.get(0));
        eq("引号后下一句", "有朋自遠方來。", a.get(1));
        List<String> b = DocSentenceSplitter.split("真的吗？！是的……好。", 120);
        eq("连续句末标点随本句", "[真的吗？！, 是的……, 好。]", b.toString());
        String longS = repeat("甲乙丙丁戊己庚辛，", 30) + "完。";
        List<String> c = DocSentenceSplitter.split(longS, 120);
        boolean fit = true;
        for (String s : c) if (s.length() > 120) fit = false;
        check("超长句逗号切、每段 ≤120", c.size() >= 2 && fit);
        eq("切分不丢字", nonSpace(longS), nonSpace(joinAll(c)));
        String ext = repeat("字", 119) + "𠀀" + "尾";
        List<String> d = DocSentenceSplitter.split(ext, 120);
        check("硬切不切开代理对", d.get(0).length() == 119 && d.get(1).startsWith("𠀀"));
        String sample = "  子曰。 \n 学而时习之，不亦说乎？" + repeat("长", 70);
        eq("合成分块＝同一实现取 60", DocSentenceSplitter.split(sample, 60), TtsSentenceChunker.split(sample));
        eq("null 为空", 0, DocSentenceSplitter.split(null, 120).size());
    }

    static void encoding() throws Exception {
        System.out.println("[DocText 编码识别]");
        String simp = "大学之道，在明明德，在亲民，在止于至善。知止而后有定，定而后能静。我们今天学习的是这一章的内容，他说这个道理很重要。";
        String trad = "大學之道，在明明德，在親民，在止於至善。知止而後有定，定而後能靜。我們今天學習的是這一章的內容，他說這個道理很重要。";
        DocText.Decoded u = DocText.decode(simp.getBytes(StandardCharsets.UTF_8));
        eq("UTF-8", "UTF-8", u.charset);
        byte[] bom = ("﻿" + simp).getBytes(StandardCharsets.UTF_8);
        DocText.Decoded ub = DocText.decode(bom);
        check("UTF-8 BOM 去掉", "UTF-8".equals(ub.charset) && ub.text.equals(simp));
        byte[] le = ("﻿" + simp).getBytes(StandardCharsets.UTF_16LE);
        eq("UTF-16LE BOM", "UTF-16LE", DocText.decode(le).charset);
        DocText.Decoded g = DocText.decode(simp.getBytes(Charset.forName("GB18030")));
        check("GBK/GB18030 简体书", g != null && "GB18030".equals(g.charset) && g.text.equals(simp));
        DocText.Decoded b5 = DocText.decode(trad.getBytes(Charset.forName("Big5")));
        check("Big5 繁体书", b5 != null && "Big5".equals(b5.charset) && b5.text.equals(trad));
        DocText.Decoded gt = DocText.decode(trad.getBytes(Charset.forName("GB18030")));
        check("GB18030 编码的繁体书", gt != null && "GB18030".equals(gt.charset) && gt.text.equals(trad));
        byte[] junk = new byte[600];
        java.util.Random r = new java.util.Random(7);
        for (int i = 0; i < junk.length; i++) junk[i] = (byte) (0xA1 + r.nextInt(0x5E));
        eq("乱码字节→认不出（null）", null, DocText.decode(junk));
        eq("CRLF 统一成 \\n", "甲\n乙\n丙", DocText.decode("甲\r\n乙\r丙".getBytes(StandardCharsets.UTF_8)).text);
    }

    static void txt() {
        System.out.println("[TXT 切章]");
        String t = "入行论\n寂天菩萨 著\n\n第一章　菩提心利益\n暇满人身极难得，既得能办人生利。\n\n第二回 忏悔罪业\n以此清净心。\n卷三\n正文三。\n";
        DocModel m = DocParser.parseText(t, "入行论");
        eq("章数（卷首＋三章）", 4, m.chapters.size());
        eq("第一个标记前的正文成「卷首」", "卷首", m.chapters.get(0).title);
        eq("标记行带标题", "第一章　菩提心利益", m.chapters.get(1).title);
        eq("第X回", "第二回 忏悔罪业", m.chapters.get(2).title);
        eq("卷X", "卷三", m.chapters.get(3).title);
        DocModel one = DocParser.parseText("没有任何章标记的一段文字。\n第二段。", "随笔");
        check("认不出章→整篇一章、标题用书名", one.chapters.size() == 1 && "随笔".equals(one.chapters.get(0).title)
                && one.chapters.get(0).paragraphs.size() == 2);
        DocModel fake = DocParser.parseText("第一章\n第一章讲的是菩提心的利益，这句话很长很长很长很长很长很长很长很长很长。\n", "书");
        check("正文里以「第一章」开头的长句不当标题", fake.chapters.size() == 1
                && fake.chapters.get(0).paragraphs.get(0).startsWith("第一章讲的是"));
        DocModel stack = DocParser.parseText("第一卷\n第一章 开端\n正文。\n第二章 继续\n正文二。", "书");
        eq("连续标题并成一章标题", "第一卷 第一章 开端", stack.chapters.get(0).title);
        eq("连续标题不多出空章", 2, stack.chapters.size());
        DocModel solo = DocParser.parseText("序\n这是序言。\n第一章\n正文。\n后记\n写在最后。", "书");
        eq("序/后记 独立标题行", "[序, 第一章, 后记]", titles(solo));
        String wrapped = "　　这是一段从ＰＤＦ转出来的文字，每一行都被硬生生折断在\n"
                + "差不多一样长的位置上，句子还没有说完就换了行，读起来\n"
                + "很不连贯。这一段到这里才真正结束。\n"
                + "　　第二段也是一样的情形，行长整整齐齐，句子被拦腰截\n"
                + "断，需要接回去才能正确地分句和朗读给用户听才好。\n";
        DocModel w = DocParser.parseText(wrapped, "书");
        eq("硬折行接回成两段", 2, w.chapters.get(0).paragraphs.size());
        check("接回后不丢字", nonSpace(String.join("", w.chapters.get(0).paragraphs)).equals(nonSpace(wrapped)));
        String poem = "床前明月光\n疑是地上霜\n举头望明月\n低头思故乡\n";
        eq("短行（诗偈）不接，一行一段", 4, DocParser.parseText(poem, "诗").chapters.get(0).paragraphs.size());
    }

    static String titles(DocModel m) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < m.chapters.size(); i++) b.append(i > 0 ? ", " : "").append(m.chapters.get(i).title);
        return b.append("]").toString();
    }

    static void markdown() {
        System.out.println("[Markdown 切章]");
        String md = "---\ntitle: 讲义\n---\n前言一句。\n\n# 第一讲 发心\n\n**发心**是*一切*的根本，见[经文](http://x)。\n"
                + "第二行接上。\n\n## 小节标题\n\n- 列表一\n- 列表二\n\n```\ncode block 不收\n```\n\n"
                + "> 引用的话\n\n| 甲 | 乙 |\n|---|---|\n| 一 | 二 |\n\n![图](a.png)\n\n第二讲 持戒\n=====\n\n正文二。<br>完\n";
        DocModel m = DocParser.parseMarkdown(md, 1, "讲义");
        eq("章：卷首＋两讲（setext 一级标题也算）", "[卷首, 第一讲 发心, 第二讲 持戒]", titles(m));
        List<String> p = m.chapters.get(1).paragraphs;
        eq("强调/链接去标记、段内接行", "发心是一切的根本，见经文。第二行接上。", p.get(0));
        eq("更深的标题当正文一段", "小节标题", p.get(1));
        eq("列表项各成一段", "列表一", p.get(2));
        check("代码块不收", !String.join("", p).contains("code"));
        check("引用去前缀", p.contains("引用的话"));
        check("表格每行一段、单元格以全角空格隔开、分隔行跳过", p.contains("甲　乙") && p.contains("一　二")
                && !String.join("", p).contains("---"));
        check("图片去掉", !String.join("", p).contains("png"));
        eq("HTML 标签去掉", "正文二。完", m.chapters.get(2).paragraphs.get(0));
        check("YAML 头不进正文", !m.chapters.get(0).paragraphs.get(0).contains("title"));
        eq("最浅标题级别", 1, DocParser.shallowestHeadingLevel(md));
        eq("无标题→0", 0, DocParser.shallowestHeadingLevel("只有正文\n\n```\n# 代码里的井号\n```"));
        DocModel lv2 = DocParser.parseMarkdown("# 书名\n\n## 一\n\n甲。\n\n## 二\n\n乙。", 2, "书");
        eq("基准二级：一级与二级都开章，空章标题并入", "[书名 一, 二]", titles(lv2));
        DocModel en = DocParser.parseMarkdown("Hello\nworld.", 1, "E");
        eq("西文接行补空格", "Hello world.", en.chapters.get(0).paragraphs.get(0));
    }

    static void segmenter() {
        System.out.println("[长章自动分段（拍板 B）]");
        DocModel m = new DocModel("长书");
        DocModel.Chapter c = new DocModel.Chapter("长书");
        String para = repeat("修身齐家治国平天下。", 100); // 1000 字
        for (int i = 0; i < 70; i++) c.paragraphs.add(para); // 70000 字
        m.chapters.add(c);
        DocModel.Chapter small = new DocModel.Chapter("短章");
        small.paragraphs.add("短。");
        m.chapters.add(small);
        DocModel s = DocSegmenter.apply(m);
        eq("7 万字切成 3 部分＋短章不动", 4, s.chapters.size());
        boolean fit = true;
        int total = 0;
        for (int i = 0; i < 3; i++) { int n = s.chapters.get(i).chars(); total += n; if (n > DocSegmenter.MAX_CHAPTER_CHARS) fit = false; }
        check("每部分 ≤3 万字", fit);
        eq("分段不丢字", 70000, total);
        check("各部分大致等长（差 ≤ 一段）", Math.abs(s.chapters.get(0).chars() - s.chapters.get(2).chars()) <= 1000);
        eq("占位章名→「第 k 部分」", "第 1 部分", s.chapters.get(0).title);
        eq("注记", "自动分段 1/3", s.chapters.get(0).note);
        eq("短章原样", "短章", s.chapters.get(3).title);
        DocModel named = new DocModel("书");
        DocModel.Chapter nc = new DocModel.Chapter("第一章");
        nc.paragraphs.add(repeat("无换行的一整本。", 5000)); // 4 万字单段
        named.chapters.add(nc);
        DocModel ns = DocSegmenter.apply(named);
        check("单段超长先按句拆再分段", ns.chapters.size() == 2 && ns.chapters.get(0).chars() <= DocSegmenter.MAX_CHAPTER_CHARS);
        eq("有名章→「章名·第 k 部分」", "第一章·第 2 部分", ns.chapters.get(1).title);
        eq("分段不丢字（单段）", 40000, ns.chapters.get(0).chars() + ns.chapters.get(1).chars());
    }

    static void pack() throws Exception {
        System.out.println("[DocPack 内容包]");
        DocModel m = DocParser.parseText("第一章\n甲句。乙句！\n第二章\n丙句？", "测试书");
        DocPack.Result r = DocPack.build(m, "ud_abc");
        JSONObject o = new JSONObject(r.json);
        eq("bookId", "ud_abc", o.getString("bookId"));
        eq("audioDurationMs=0", 0L, o.getLong("audioDurationMs"));
        JSONArray chs = o.getJSONArray("chapters");
        eq("章 id c1/c2", "c1,c2", chs.getJSONObject(0).getString("id") + "," + chs.getJSONObject(1).getString("id"));
        JSONObject s3 = chs.getJSONObject(1).getJSONArray("sentences").getJSONObject(0);
        eq("句 id 全书连续", "s3", s3.getString("id"));
        check("noAudio、textS=textT、pinyin 空", s3.getBoolean("noAudio") && s3.getString("textS").equals(s3.getString("textT"))
                && s3.getJSONArray("pinyin").length() == 0);
        check("统计", r.chapters == 2 && r.sentences == 3 && r.chars == 9);
        try {
            DocPack.build(new DocModel("空"), "ud_x");
            check("空文档报错", false);
        } catch (DocImportError e) {
            eq("空文档报错", DocImportError.Kind.EMPTY, e.kind);
        }
        String fp1 = DocPack.fingerprint(DocParser.parseText("第一章\n甲句。乙句！", "书"));
        String fp2 = DocPack.fingerprint(DocParser.parseText("第一章\n\n甲句。\n乙句！\n", "另一个名字"));
        check("指纹不受换行与书名影响", fp1.length() == 64 && fp1.equals(fp2));
        check("改一个字指纹就变", !fp1.equals(DocPack.fingerprint(DocParser.parseText("第一章\n甲句。丙句！", "书"))));
    }

    static void importer() throws Exception {
        System.out.println("[DocImporter 入口与两道闸]");
        eq("后缀认格式", "TXT,MARKDOWN,PDF,EPUB,null",
                DocImporter.formatOf("a.TXT") + "," + DocImporter.formatOf("b.md") + "," + DocImporter.formatOf("c.pdf")
                        + "," + DocImporter.formatOf("d.epub") + "," + DocImporter.formatOf("e.doc"));
        eq("书名取文件名", "入行论", DocImporter.titleFromFileName("/sdcard/Download/入行论.txt"));
        expect("TXT 超 10MB 拦截", DocImportError.Kind.FILE_TOO_LARGE, () -> DocImporter.checkFileSize(DocImporter.Format.TXT, 10L * 1024 * 1024 + 1));
        try { DocImporter.checkFileSize(DocImporter.Format.EPUB, 40L * 1024 * 1024); check("EPUB 40MB 放行", true); }
        catch (DocImportError e) { check("EPUB 40MB 放行", false); }
        expect("PDF 暂不支持（明说）", DocImportError.Kind.UNSUPPORTED, () -> DocImporter.importFile("x.pdf", new byte[10], 0));
        expect("不认识的格式", DocImportError.Kind.UNSUPPORTED, () -> DocImporter.importFile("x.doc", new byte[10], 0));
        byte[] junk = new byte[600];
        java.util.Random r = new java.util.Random(7);
        for (int i = 0; i < junk.length; i++) junk[i] = (byte) (0xA1 + r.nextInt(0x5E));
        expect("编码认不出", DocImportError.Kind.ENCODING, () -> DocImporter.importFile("x.txt", junk, 0));
        expect("空文档", DocImportError.Kind.EMPTY, () -> DocImporter.importFile("x.txt", "  \n　\n".getBytes(StandardCharsets.UTF_8), 0));
        String big = repeat(repeat("字", 999) + "。\n", 3001);
        expect("超 300 万字拦截", DocImportError.Kind.TEXT_TOO_LONG, () -> DocImporter.importPasted(big, false, 0, null));
        DocModel md = DocImporter.importFile("讲义.md", "## 一\n甲。\n## 二\n乙。".getBytes(StandardCharsets.UTF_8), 0);
        eq("MD 基准层级缺省取最浅标题", "[一, 二]", titles(md));
        DocModel pasted = DocImporter.importPasted("第一章\n正文。", false, 0, "");
        check("粘贴纯文本认章标记、缺省书名", pasted.chapters.size() == 1 && "粘贴的文字".equals(pasted.title));
        DocModel gbk = DocImporter.importFile("旧文.txt", "第一章\n这是用国标码保存的中文文档，我们要能读出来。".getBytes(Charset.forName("GBK")), 0);
        check("GBK 文件导入", gbk.chapters.get(0).paragraphs.get(0).startsWith("这是用国标码"));
        String longTxt = repeat(repeat("长", 999) + "。\n", 35);
        DocModel seg = DocImporter.importFile("长.txt", longTxt.getBytes(StandardCharsets.UTF_8), 0);
        eq("导入即自动分段（3.5 万字→2 部分）", 2, seg.chapters.size());
    }

    static void registry() throws Exception {
        System.out.println("[DocRegistry 登记表]");
        String id = DocRegistry.newBookId();
        check("bookId 形如 ud_＋32 位十六进制、无冒号竖线", id.matches("ud_[0-9a-f]{32}"));
        check("两次生成不重复", !id.equals(DocRegistry.newBookId()));
        check("isUserDoc", DocRegistry.isUserDoc(id) && !DocRegistry.isUserDoc("daxue") && !DocRegistry.isUserDoc(null));
        DocRegistry r = new DocRegistry();
        DocRegistry.Entry a = new DocRegistry.Entry();
        a.bookId = id; a.title = "入行论"; a.format = "TXT"; a.fingerprint = "fp1"; a.importedAt = 100; a.chapters = 10; a.sentences = 900; a.chars = 30000;
        DocRegistry.Entry b = new DocRegistry.Entry();
        b.bookId = DocRegistry.newBookId(); b.title = "讲义"; b.format = "MARKDOWN"; b.fingerprint = "fp2"; b.importedAt = 200; b.deletedAt = 300;
        r.entries.add(a); r.entries.add(b);
        DocRegistry back = DocRegistry.decode(r.encode());
        check("编解码往返", back.entries.size() == 2 && back.get(id).chars == 30000 && "fp1".equals(back.get(id).fingerprint)
                && back.get(b.bookId).deletedAt == 300);
        eq("在册只含未删", 1, back.live().size());
        eq("墓碑显示名", "（已删）讲义", back.get(b.bookId).displayTitle());
        check("指纹查重只看在册", back.findLiveByFingerprint("fp1") != null && back.findLiveByFingerprint("fp2") == null);
        check("没有任何遍数/进度字段", !r.encode().contains("pass") && !r.encode().contains("position") && !r.encode().contains("count"));
        eq("坏文件→空表", 0, DocRegistry.decode("{坏").entries.size());
        eq("非 ud_ 条目丢弃", 0, DocRegistry.decode("{\"docs\":[{\"bookId\":\"daxue\"}]}").entries.size());
    }

    static void summary() throws Exception {
        System.out.println("[summary 确认页/列表文案]");
        eq("不足一万照写", "9999", DocSummary.chars(9999));
        eq("万字一位小数", "8.6 万", DocSummary.chars(86000));
        eq("整万去 .0", "3 万", DocSummary.chars(30000));
        eq("百万级不带小数", "300 万", DocSummary.chars(3_000_000));

        DocModel m = new DocModel("长书");
        DocModel.Chapter c1 = new DocModel.Chapter("第一章 开端");
        c1.paragraphs.add(repeat("天地玄黄宇宙洪荒。", 500));
        m.chapters.add(c1);
        DocModel.Chapter big = new DocModel.Chapter("第二章 长河");
        for (int i = 0; i < 80; i++) big.paragraphs.add(repeat("日月盈昃辰宿列张。", 50));
        m.chapters.add(big);
        DocModel seg = com.ti.songdu.DocSegmenter.apply(m);
        String head = DocSummary.header(seg);
        check("抬头含章数与字数", head.startsWith("共 " + seg.chapters.size() + " 章 · "));
        check("有分段时说明来由", head.contains("自动分成的「部分」"));
        List<String> lines = DocSummary.chapterLines(seg);
        eq("逐章一行", seg.chapters.size(), lines.size());
        check("首行序号标题字数", lines.get(0).startsWith("1. 第一章 开端（4,500 字"));
        boolean noted = false;
        for (String l : lines) if (l.contains("自动分段 1/")) noted = true;
        check("分段章注明自动分段 k/n", noted);
        DocModel plain = new DocModel("短");
        plain.chapters.add(c1);
        check("无分段不加说明", !DocSummary.header(plain).contains("部分"));

        eq("列表行·未读", "12 章 · 8.6 万字 · 还没读", DocSummary.rowLine(12, 86000, -1, 0));
        eq("列表行·读到与遍数", "12 章 · 8.6 万字 · 读到第 3 章 · 累计 2 遍", DocSummary.rowLine(12, 86000, 2, 2));
        eq("列表行·越界章当没读", "2 章 · 100字 · 还没读", DocSummary.rowLine(2, 100, 5, 0));
    }

    static void pseudo() {
        System.out.println("[pseudo 伪曲目]");
        DocRegistry.Entry e = new DocRegistry.Entry();
        e.bookId = DocRegistry.newBookId();
        e.title = "大学章句讲记";
        Track t = DocRegistry.pseudoTrack(e);
        check("伪曲目 id 与 contentId 都是 ud_ id", t != null && e.bookId.equals(t.id) && e.bookId.equals(t.contentId));
        eq("伪曲目类型", Track.KIND_DOC, t.kind);
        eq("伪曲目无时长", 0L, t.durationMs);
        e.deletedAt = 5;
        check("墓碑不给伪曲目", DocRegistry.pseudoTrack(e) == null);
        check("空条目不给伪曲目", DocRegistry.pseudoTrack(null) == null);
        DocRegistry.Entry bad = new DocRegistry.Entry();
        bad.bookId = "daxue"; bad.title = "x";
        check("非 ud_ id 不给伪曲目", DocRegistry.pseudoTrack(bad) == null);
    }

    interface Thrower { void run() throws Exception; }

    static void expect(String name, DocImportError.Kind kind, Thrower t) {
        try {
            t.run();
            check(name + "（应报错未报）", false);
        } catch (DocImportError e) {
            eq(name, kind, e.kind);
        } catch (Exception e) {
            check(name + "（异常类型不对：" + e + "）", false);
        }
    }
}
