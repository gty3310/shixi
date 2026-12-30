package com.ti.songdu;

import org.json.JSONObject;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

/**
 * 查询一期纯逻辑 harness：Explain（请求/响应/缓存键/摘入文本）、ExplainCache（LRU 落盘）、
 * SearchEngine（引擎判定与网址）。在 com.ti.songdu 包里跑，便于构造包内类。
 * 编译：javac -cp android-all.jar:json.jar -sourcepath app/src/main/java tools/explain_harness/ExplainHarness.java
 */
public class ExplainHarness {
    static int pass, total;

    static void check(String name, boolean cond) {
        total++;
        if (cond) pass++;
        System.out.println((cond ? "  PASS " : "  FAIL ") + name);
    }

    static final String GOOD = "{\"ok\":true,\"kind\":\"explain\",\"model\":\"m\",\"sections\":["
            + "{\"chip\":\"字词解释\",\"title\":\"字词解释\",\"points\":["
            + "{\"text\":\"兹：此，孔子自指。\",\"source\":{\"author\":\"朱熹\",\"work\":\"论语集注\",\"locator\":\"子罕第九\","
            + "\"quote\":\"兹，此也，孔子自谓。\",\"url\":\"https://ctext.org/x\",\"verified\":true}},"
            + "{\"text\":\"与：参与。\",\"source\":null},"
            + "{\"text\":\"斯文：礼乐制度。\",\"source\":{\"author\":\"朱熹\",\"work\":\"《论语集注》\",\"quote\":\"道之显者谓之文\",\"url\":\"\",\"verified\":true}},"
            + "{\"text\":\"畏：受困。\",\"source\":{\"author\":\"\",\"work\":\"\",\"url\":\"https://a\"}}"
            + "]},"
            + "{\"chip\":\"白话翻译\",\"title\":\"白话翻译\",\"points\":[{\"text\":\"孔子在匡地被围困……\"}]}"
            + "]}";

    public static void main(String[] args) throws Exception {
        System.out.println("== 请求 ==");
        String req = Explain.buildRequestJson("  子畏于匡。 ", " 子畏於匡。", "论语", "子罕第九",
                Arrays.asList("历代怎么讲", "字词解释", "瞎写", "字词解释"), " 固和必的区别？ ", null, null);
        JSONObject r = new JSONObject(req);
        check("kind=explain", "explain".equals(r.getString("kind")));
        check("原文去首尾空白", "子畏于匡。".equals(r.getString("text")));
        check("快捷项只认四个、去重、按固定顺序", r.getJSONArray("chips").toString().equals("[\"字词解释\",\"历代怎么讲\"]"));
        check("问题去空白", "固和必的区别？".equals(r.getString("ask")));
        check("带另一种字形 alt", "子畏於匡。".equals(r.optString("alt")));
        check("不是追问时不带 followup", !r.has("followup") && !r.has("prior"));
        StringBuilder longAsk = new StringBuilder();
        for (int i = 0; i < 400; i++) longAsk.append('问');
        JSONObject r2 = new JSONObject(Explain.buildRequestJson("x", "x", "b", "c", null, longAsk.toString(), "再问一句", "上文"));
        check("问题截到 300 字", r2.getString("ask").length() == 300);
        check("字形相同就不带 alt", !r2.has("alt"));
        check("追问带 followup 与上文", "再问一句".equals(r2.getString("followup")) && "上文".equals(r2.getString("prior")));
        check("能发：勾了快捷项", Explain.canAsk(Arrays.asList("白话翻译"), ""));
        check("能发：只写了问题", Explain.canAsk(null, "问"));
        check("不能发：都空", !Explain.canAsk(Arrays.asList("瞎写"), "  "));

        System.out.println("== 响应 ==");
        Explain.Result res = Explain.parseResponse(GOOD);
        check("合法响应解析成功", res != null && res.sections.size() == 2);
        Explain.Section s0 = res.sections.get(0);
        check("每节的点都在", s0.points.size() == 4);
        Explain.Source a = s0.points.get(0).source;
        check("核实的出处：verified", a != null && a.verified && "朱熹《论语集注》".equals(a.label())
                && "朱熹《论语集注》 · 子罕第九".equals(a.where()));
        check("没有出处：source=null", s0.points.get(1).source == null);
        Explain.Source c = s0.points.get(2).source;
        check("书名已带书名号不重复加；没网址不算核实", c != null && "朱熹《论语集注》".equals(c.label()) && !c.verified);
        check("出处既无作者也无书名：当没有出处", s0.points.get(3).source == null);
        check("坏 JSON 失败", Explain.parseResponse("{") == null);
        check("ok=false 失败", Explain.parseResponse("{\"ok\":false,\"reason\":\"x\"}") == null);
        check("空 sections 失败", Explain.parseResponse("{\"ok\":true,\"sections\":[]}") == null);
        check("某节没有点：整体失败", Explain.parseResponse("{\"ok\":true,\"sections\":[{\"title\":\"a\",\"points\":[]}]}") == null);
        check("某点没正文：整体失败", Explain.parseResponse("{\"ok\":true,\"sections\":[{\"title\":\"a\",\"points\":[{\"text\":\"\"}]}]}") == null);
        check("非 http 网址丢掉", Explain.parseResponse("{\"ok\":true,\"sections\":[{\"title\":\"a\",\"points\":[{\"text\":\"t\",\"source\":{\"author\":\"x\",\"quote\":\"q\",\"url\":\"javascript:alert(1)\",\"verified\":true}}]}]}")
                .sections.get(0).points.get(0).source.url.isEmpty());

        System.out.println("== 呈现、摘入与复制 ==");
        Explain.Point p0 = s0.points.get(0);
        check("讲解：不加引号，出处写「参考…见站名」", "兹：此，孔子自指。".equals(Explain.shownPoint(p0))
                && "参考朱熹《论语集注》 · 见中国哲学书电子化计划".equals(Explain.sourceLine(p0)));
        Explain.Point dq = new Explain.Point();
        dq.text = "弘，廓而大之也";
        dq.source = new Explain.Source();
        dq.source.author = "朱熹";
        dq.source.quote = "弘，廓而大之也。";
        dq.source.url = "https://www.rujiazg.com/article/30638";
        dq.source.verified = true;
        check("原话：用「」引出、不写「参考」", Explain.isDirectQuote(dq) && "「弘，廓而大之也。」".equals(Explain.shownPoint(dq))
                && "朱熹 · 见儒家网".equals(Explain.sourceLine(dq)));
        check("原话摘入：正文＋出处", "「弘，廓而大之也。」（朱熹 · 见儒家网）".equals(Explain.pointText(dq)));
        dq.source.verified = false;
        check("没核实的不当原话，出处注明", !Explain.isDirectQuote(dq)
                && "参考朱熹 · 见儒家网（没核对到原文）".equals(Explain.sourceLine(dq)));
        check("没有出处：明说", "与：参与。（没有查到出处）".equals(Explain.pointText(s0.points.get(1))));
        check("不再出现「AI 概括」", !Explain.fullText(res).contains("AI 概括"));
        check("站名：不认识的用域名", "example.org".equals(Explain.siteName("https://www.example.org:8080/a?b=1"))
                && "维基文库".equals(Explain.siteName("https://zh.wikisource.org/wiki/x")) && "".equals(Explain.siteName("")));
        check("摘一节的文本带标题", Explain.sectionExcerpt(s0).startsWith("【字词解释】兹：此，孔子自指。（参考朱熹"));
        check("整卡文本两节", Explain.fullText(res).contains("\n\n【白话翻译】"));
        check("有出处才值得存", Explain.hasAnySource(res)
                && !Explain.hasAnySource(Explain.parseResponse("{\"ok\":true,\"sections\":[{\"title\":\"a\",\"points\":[{\"text\":\"t\"}]}]}")));
        Explain.Result later = Explain.parseResponse("{\"ok\":true,\"sections\":[{\"chip\":\"出处背景\",\"title\":\"出处背景\",\"points\":[{\"text\":\"背景\"}]}]}");
        Explain.Result asked = Explain.parseResponse("{\"ok\":true,\"sections\":[{\"chip\":\"你问\",\"title\":\"你问：为什么？\",\"points\":[{\"text\":\"因为\"}]}]}");
        Explain.Result merged = Explain.merge(Explain.merge(res, asked), later);
        check("并节：快捷项按固定顺序、问题排最后、原卡不动", merged.sections.size() == 4 && res.sections.size() == 2
                && "出处背景".equals(merged.sections.get(2).chip) && "为什么？".equals(Explain.questionOf(merged.sections.get(3))));
        check("回答问题的摘入带上问题", Explain.excerpt(merged.sections.get(3), merged.sections.get(3).points.get(0))
                .startsWith("问：为什么？\n因为"));
        Explain.Result more = Explain.parseResponse("{\"ok\":true,\"sections\":[{\"chip\":\"追问\",\"title\":\"x\",\"points\":[{\"text\":\"答\"}]},{\"title\":\"y\",\"points\":[{\"text\":\"多余\"}]}]}");
        Explain.Result joined = Explain.append(res, more, "固和必？");
        check("追问只接一节，标题带问题，原卡不动", joined.sections.size() == 3 && res.sections.size() == 2
                && "追问：固和必？".equals(joined.sections.get(2).title));
        Explain.Result round = Explain.parseResponse(Explain.toJson(joined));
        check("toJson 往返不丢", round != null && round.sections.size() == 3
                && round.sections.get(0).points.get(0).source.verified
                && round.sections.get(0).points.get(1).source == null);

        System.out.println("== 缓存键 ==");
        String k1 = Explain.cacheKey("lunyu", "s2", "s5", Arrays.asList("白话翻译", "字词解释"), " 问 ");
        String k2 = Explain.cacheKey("lunyu", "s2", "s5", Arrays.asList("字词解释", "白话翻译"), "问");
        check("快捷项顺序、问题首尾空白不影响键", k1.equals(k2));
        check("换段换键", !k1.equals(Explain.cacheKey("lunyu", "s2", "s4", Arrays.asList("字词解释", "白话翻译"), "问")));
        check("换快捷项换键", !k1.equals(Explain.cacheKey("lunyu", "s2", "s5", Arrays.asList("字词解释"), "问")));

        System.out.println("== 缓存落盘 ==");
        File dir = Files.createTempDirectory("explain_h").toFile();
        File f = new File(dir, "explain_cache.json");
        ExplainCache cache = new ExplainCache(f);
        check("空缓存查不到", cache.lookup(k1) == null);
        cache.put(k1, res);
        check("存进去查得到", cache.lookup(k1) != null && cache.lookup(k1).sections.size() == 2);
        ExplainCache reload = new ExplainCache(f);
        check("重载仍在", reload.lookup(k1) != null);
        for (int i = 0; i < ExplainCache.MAX + 5; i++) reload.put("k" + i, res);
        check("超过上限按最久没用淘汰", reload.size() == ExplainCache.MAX && reload.lookup(k1) == null
                && reload.lookup("k0") == null && reload.lookup("k" + (ExplainCache.MAX + 4)) != null);
        ExplainCache lru = new ExplainCache(new File(dir, "lru.json"));
        lru.put("a", res);
        lru.put("b", res);
        lru.lookup("a");
        for (int i = 0; i < ExplainCache.MAX - 1; i++) lru.put("x" + i, res);
        check("最近查过的不先被淘汰", lru.lookup("a") != null && lru.lookup("b") == null);
        Files.write(new File(dir, "bad.json").toPath(), "{\"entries\":[{\"key\":\"z\",\"value\":\"{bad\"}]}".getBytes("UTF-8"));
        ExplainCache bad = new ExplainCache(new File(dir, "bad.json"));
        check("坏条目查不到并被删掉", bad.lookup("z") == null && bad.size() == 0);

        System.out.println("== 搜索引擎 ==");
        check("设置百度就百度", SearchEngine.pick(SearchEngine.PREF_BAIDU, "us", "us", "America/New_York") == SearchEngine.BAIDU);
        check("设置谷歌就谷歌", SearchEngine.pick(SearchEngine.PREF_GOOGLE, "cn", "cn", "Asia/Shanghai") == SearchEngine.GOOGLE);
        check("自动：网络在国内→百度", SearchEngine.pick(0, "CN", "us", "America/New_York") == SearchEngine.BAIDU);
        check("自动：网络在海外→谷歌（即便 SIM 是国内）", SearchEngine.pick(0, "us", "cn", "Asia/Shanghai") == SearchEngine.GOOGLE);
        check("自动：没网络国家码看 SIM", SearchEngine.pick(0, "", "cn", "America/New_York") == SearchEngine.BAIDU);
        check("自动：都没有看时区（上海→百度）", SearchEngine.pick(0, null, " ", "Asia/Shanghai") == SearchEngine.BAIDU);
        check("自动：香港时区→谷歌", SearchEngine.pick(0, null, null, "Asia/Hong_Kong") == SearchEngine.GOOGLE);
        String q = SearchEngine.query(" 子畏于匡。\n", Arrays.asList("字词解释", "白话翻译"), " 什么意思 ");
        check("搜索词：原文＋快捷项＋问题", "子畏于匡。 字词解释 白话翻译 什么意思".equals(q));
        check("百度网址", SearchEngine.url(SearchEngine.BAIDU, "子 曰").startsWith("https://www.baidu.com/s?wd=%E5%AD%90+%E6%9B%B0"));
        check("谷歌网址", SearchEngine.url(SearchEngine.GOOGLE, "a&b").equals("https://www.google.com/search?q=a%26b"));
        check("说明文字", SearchEngine.why(0, SearchEngine.BAIDU).equals("自动：当前在国内网络")
                && SearchEngine.why(2, SearchEngine.GOOGLE).equals("设置里选了谷歌"));

        System.out.println("ExplainHarness: " + pass + "/" + total);
        if (pass != total) System.exit(1);
    }
}
