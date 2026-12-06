import com.ti.songdu.KokoroConfigPlan;
import com.ti.songdu.KokoroVoices;
import com.ti.songdu.SuggestBadgePolicy;
import com.ti.songdu.TtsModelPlans;
import com.ti.songdu.TtsSentenceChunker;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * v1.45.0 本地 TTS＋角标纯逻辑自检（桌面 JVM，无安卓运行时）：
 * KokoroVoices 官方 sid 表、TtsSentenceChunker 分句、TtsModelPlans 计划
 * 构建（合成清单正反例＋staging 真实 kokoro 清单）、KokoroConfigPlan
 * 文件口径（稀疏 fixture）、SuggestBadgePolicy 显隐矩阵。
 *
 * 跑法（仓根目录）：
 *   javac -encoding UTF-8 -cp tools/model_harness/lib/json-20231013.jar \
 *     -d /tmp/tts_harness_out -sourcepath app/src/main/java \
 *     tools/tts_harness/TtsHarness.java
 *   java -cp /tmp/tts_harness_out:tools/model_harness/lib/json-20231013.jar \
 *     TtsHarness [stagingDir]
 * stagingDir 缺省 ~/workspace/shixi-models-staging（读 kokoro_specs.json）。
 */
public class TtsHarness {

    static int pass = 0, fail = 0;

    static void check(String name, boolean cond) {
        if (cond) { pass++; System.out.println("  ok   " + name); }
        else { fail++; System.out.println("  FAIL " + name); }
    }

    static void checkEq(String name, Object want, Object got) {
        boolean ok = want == null ? got == null : want.equals(got);
        if (ok) { pass++; System.out.println("  ok   " + name); }
        else { fail++; System.out.println("  FAIL " + name + " want=" + want + " got=" + got); }
    }

    public static void main(String[] args) throws Exception {
        String staging = args.length > 0 ? args[0]
                : System.getProperty("user.home") + "/workspace/shixi-models-staging";
        testVoices();
        testChunker();
        testPlansSynthetic();
        testPlansFromStaging(new File(staging, "kokoro_specs.json"));
        testConfigPlan(new File(staging, "kokoro_specs.json"));
        testBadgePolicy();
        System.out.println("TtsHarness: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }

    // ---------- KokoroVoices ----------

    static void testVoices() {
        System.out.println("[KokoroVoices]");
        int[] sids = KokoroVoices.chineseSids();
        checkEq("中文音色共 100", 100, sids.length);
        checkEq("首 sid=3", 3, sids[0]);
        checkEq("女声末 sid=57", 57, sids[54]);
        checkEq("男声首 sid=58", 58, sids[55]);
        checkEq("末 sid=102", 102, sids[99]);
        checkEq("sid57=zf_099", "zf_099", KokoroVoices.nameForSid(57));
        checkEq("sid58=zm_009（官方名号不连续）", "zm_009", KokoroVoices.nameForSid(58));
        checkEq("sid85=zm_061（官方表）", "zm_061", KokoroVoices.nameForSid(85));
        checkEq("sid102=zm_100", "zm_100", KokoroVoices.nameForSid(102));
        checkEq("sid3=zf_001", "zf_001", KokoroVoices.nameForSid(3));
        checkEq("sid2 非中文", null, KokoroVoices.nameForSid(2));
        checkEq("sid103 越界", null, KokoroVoices.nameForSid(103));
        check("57 是女声", KokoroVoices.isFemaleSid(57));
        check("58 非女声", !KokoroVoices.isFemaleSid(58));
        check("2 非中文 sid", !KokoroVoices.isChineseSid(2));
        check("默认 sid 合法中文女声", KokoroVoices.DEFAULT_SID == 57
                && KokoroVoices.isChineseSid(KokoroVoices.DEFAULT_SID)
                && KokoroVoices.isFemaleSid(KokoroVoices.DEFAULT_SID));
        check("displayLabel(57)", KokoroVoices.displayLabel(57).contains("zf_099")
                && KokoroVoices.displayLabel(57).startsWith("女声"));
        check("displayLabel(85)", KokoroVoices.displayLabel(85).contains("zm_061")
                && KokoroVoices.displayLabel(85).startsWith("男声"));
    }

    // ---------- TtsSentenceChunker ----------

    static void testChunker() {
        System.out.println("[TtsSentenceChunker]");
        List<String> c1 = TtsSentenceChunker.split("子曰学而时习之。不亦说乎？好！");
        checkEq("句末断句 3 段", 3, c1.size());
        checkEq("首段", "子曰学而时习之。", c1.get(0));

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 40; i++) sb.append("甲乙丙丁，");
        sb.append("完。");
        List<String> c2 = TtsSentenceChunker.split(sb.toString());
        boolean allFit = true;
        int total = 0;
        for (String s : c2) { if (s.length() > TtsSentenceChunker.MAX_CHUNK) allFit = false; total += s.length(); }
        check("超长段逗号切且每段 ≤60", c2.size() >= 2 && allFit);
        checkEq("切分不丢字", sb.length(), total);

        StringBuilder hard = new StringBuilder();
        for (int i = 0; i < 130; i++) hard.append("字");
        List<String> c3 = TtsSentenceChunker.split(hard.toString());
        checkEq("无标点硬切 3 段", 3, c3.size());
        checkEq("硬切段长 60/60/10", "60/60/10",
                c3.get(0).length() + "/" + c3.get(1).length() + "/" + c3.get(2).length());

        checkEq("纯空白为空", 0, TtsSentenceChunker.split("  \n ").size());
        checkEq("null 为空", 0, TtsSentenceChunker.split(null).size());
        List<String> c4 = TtsSentenceChunker.split("  子曰。 \n 学而时习之。 ");
        checkEq("空白段丢弃＋去首尾空白", 2, c4.size());
        checkEq("去空白后首段", "子曰。", c4.get(0));
        List<String> c5 = TtsSentenceChunker.split("子曰：学而时习之，不亦说乎");
        checkEq("无句末标点整段保留", 1, c5.size());
    }

    // ---------- TtsModelPlans 合成清单 ----------

    static TtsModelPlans.Spec spec(String n, long s, String m, String e) {
        return new TtsModelPlans.Spec(n, s, m, e);
    }

    static JSONObject fileEntry(String name, long size, String md5, String extractTo,
                                JSONArray parts) throws Exception {
        JSONObject f = new JSONObject();
        f.put("name", name);
        f.put("repo_path", "kokoro/" + name);
        f.put("size", size);
        f.put("md5", md5);
        if (extractTo != null) f.put("extract_to", extractTo);
        JSONObject d = new JSONObject();
        if (parts != null) {
            d.put("method", "split_parts_contents_api");
            d.put("parts", parts);
        } else {
            d.put("method", "whole_contents_api");
        }
        f.put("delivery", d);
        return f;
    }

    static JSONObject part(String path, long size, String md5) throws Exception {
        JSONObject p = new JSONObject();
        p.put("path", path);
        p.put("size", size);
        p.put("md5", md5);
        return p;
    }

    static JSONObject manifestOf(JSONObject... files) throws Exception {
        JSONObject seg = new JSONObject();
        JSONArray arr = new JSONArray();
        for (JSONObject f : files) arr.put(f);
        seg.put("files", arr);
        JSONObject m = new JSONObject();
        m.put("kokoro", seg);
        return m;
    }

    static String planError(TtsModelPlans.Spec[] specs, Set<String> ready,
                            JSONObject manifest, Map<String, String> sha) {
        try {
            TtsModelPlans.kokoroPlans(specs, ready, manifest, sha);
            return null;
        } catch (IllegalStateException e) {
            return e.getMessage();
        } catch (Exception e) {
            return "WRONGTYPE:" + e;
        }
    }

    static void testPlansSynthetic() throws Exception {
        System.out.println("[TtsModelPlans synthetic]");
        TtsModelPlans.Spec[] specs = {
                spec("a.bin", 100, "aaaa", null),
                spec("b.bin", 300, "bbbb", null),
                spec("c.zip", 50, "cccc", "cdir"),
        };
        JSONArray parts = new JSONArray();
        parts.put(part("kokoro/b.bin.part000", 120, "p0"));
        parts.put(part("kokoro/b.bin.part001", 180, "p1"));
        JSONObject manifest = manifestOf(
                fileEntry("a.bin", 100, "aaaa", null, null),
                fileEntry("b.bin", 300, "bbbb", null, parts),
                fileEntry("c.zip", 50, "cccc", "cdir", null));
        Map<String, String> sha = new HashMap<>();
        sha.put("kokoro/a.bin", "sha-a");
        sha.put("kokoro/b.bin.part000", "sha-p0");
        sha.put("kokoro/b.bin.part001", "sha-p1");
        sha.put("kokoro/c.zip", "sha-c");

        List<TtsModelPlans.Plan> plans = TtsModelPlans.kokoroPlans(
                specs, new HashSet<>(), manifest, sha);
        checkEq("全对出 3 计划", 3, plans.size());
        checkEq("整件计划 repoPath", "kokoro/a.bin", plans.get(0).repoPath);
        check("分片计划 parts 非空", plans.get(1).parts != null && plans.get(1).parts.length() == 2);
        checkEq("分片 sha 映射", "sha-p1", plans.get(1).shaByPath.get("kokoro/b.bin.part001"));

        Set<String> ready = new HashSet<>();
        ready.add("b.bin");
        List<TtsModelPlans.Plan> plans2 = TtsModelPlans.kokoroPlans(specs, ready, manifest, sha);
        checkEq("已就绪件跳过", 2, plans2.size());

        JSONObject badSize = manifestOf(
                fileEntry("a.bin", 101, "aaaa", null, null),
                fileEntry("b.bin", 300, "bbbb", null, parts),
                fileEntry("c.zip", 50, "cccc", "cdir", null));
        check("size 不符整单拒", planError(specs, new HashSet<>(), badSize, sha) != null);

        JSONObject badMd5 = manifestOf(
                fileEntry("a.bin", 100, "zzzz", null, null),
                fileEntry("b.bin", 300, "bbbb", null, parts),
                fileEntry("c.zip", 50, "cccc", "cdir", null));
        check("md5 不符整单拒", planError(specs, new HashSet<>(), badMd5, sha) != null);

        JSONObject badExtract = manifestOf(
                fileEntry("a.bin", 100, "aaaa", null, null),
                fileEntry("b.bin", 300, "bbbb", null, parts),
                fileEntry("c.zip", 50, "cccc", "other", null));
        check("extract_to 不符整单拒", planError(specs, new HashSet<>(), badExtract, sha) != null);

        Map<String, String> shaMissing = new HashMap<>(sha);
        shaMissing.remove("kokoro/b.bin.part001");
        String err = planError(specs, new HashSet<>(), manifest, shaMissing);
        check("缺分片点名文件", err != null && err.contains("b.bin"));

        JSONArray badParts = new JSONArray();
        badParts.put(part("kokoro/b.bin.part000", 120, "p0"));
        badParts.put(part("kokoro/b.bin.part001", 170, "p1"));
        JSONObject badSum = manifestOf(
                fileEntry("a.bin", 100, "aaaa", null, null),
                fileEntry("b.bin", 300, "bbbb", null, badParts),
                fileEntry("c.zip", 50, "cccc", "cdir", null));
        check("分片合计不符拒", planError(specs, new HashSet<>(), badSum, sha) != null);

        JSONObject noSeg = new JSONObject();
        check("缺 kokoro 段拒", planError(specs, new HashSet<>(), noSeg, sha) != null);
    }

    // ---------- TtsModelPlans 对 staging 真实清单 ----------

    static JSONObject stagingSpecs(File specsFile) throws Exception {
        return new JSONObject(new String(Files.readAllBytes(specsFile.toPath()), "UTF-8"));
    }

    static void testPlansFromStaging(File specsFile) throws Exception {
        System.out.println("[TtsModelPlans staging]");
        JSONObject specs = stagingSpecs(specsFile);
        JSONArray files = specs.getJSONArray("files");
        checkEq("staging 文件数 10", 10, files.length());
        long totalBytes = 0;
        for (int i = 0; i < files.length(); i++) totalBytes += files.getJSONObject(i).getLong("size");
        checkEq("staging 总字节", 190611733L, totalBytes);

        TtsModelPlans.Spec[] specArr = new TtsModelPlans.Spec[files.length()];
        JSONObject manifest = new JSONObject();
        JSONObject seg = new JSONObject();
        JSONArray mFiles = new JSONArray();
        Map<String, String> sha = new HashMap<>();
        for (int i = 0; i < files.length(); i++) {
            JSONObject f = files.getJSONObject(i);
            String extractTo = f.isNull("extract_to") ? null : f.getString("extract_to");
            specArr[i] = spec(f.getString("name"), f.getLong("size"),
                    f.getString("md5"), extractTo);
            JSONObject entry = new JSONObject();
            entry.put("name", f.getString("name"));
            entry.put("repo_path", f.getString("repo_path"));
            entry.put("size", f.getLong("size"));
            entry.put("md5", f.getString("md5"));
            if (extractTo != null) entry.put("extract_to", extractTo);
            JSONObject d = f.getJSONObject("delivery");
            entry.put("delivery", d);
            if (d.isNull("parts")) {
                sha.put(f.getString("repo_path"), "sha-" + f.getString("name"));
            } else {
                JSONArray ps = d.getJSONArray("parts");
                for (int j = 0; j < ps.length(); j++) {
                    sha.put(ps.getJSONObject(j).getString("path"), "sha-p" + j);
                }
            }
            mFiles.put(entry);
        }
        seg.put("files", mFiles);
        manifest.put("kokoro", seg);
        List<TtsModelPlans.Plan> plans = TtsModelPlans.kokoroPlans(
                specArr, new HashSet<>(), manifest, sha);
        checkEq("真实清单出 10 计划", 10, plans.size());
        int splitPlans = 0, totalParts = 0;
        for (TtsModelPlans.Plan p : plans) {
            if (p.parts != null) { splitPlans++; totalParts += p.parts.length(); }
        }
        checkEq("分片计划 6 件", 6, splitPlans);
        checkEq("分片总数 94", 94, totalParts);
    }

    // ---------- KokoroConfigPlan ----------

    static void sparse(File f, long size) throws Exception {
        f.getParentFile().mkdirs();
        RandomAccessFile raf = new RandomAccessFile(f, "rw");
        raf.setLength(size);
        raf.close();
    }

    static void testConfigPlan(File specsFile) throws Exception {
        System.out.println("[KokoroConfigPlan]");
        JSONObject specs = stagingSpecs(specsFile);
        JSONArray files = specs.getJSONArray("files");
        Map<String, Long> plainSizes = new HashMap<>();
        for (int i = 0; i < files.length(); i++) {
            JSONObject f = files.getJSONObject(i);
            if (f.isNull("extract_to")) plainSizes.put(f.getString("name"), f.getLong("size"));
        }
        checkEq("普通件 8 件", 8, plainSizes.size());

        File dir = Files.createTempDirectory("kokoro-fixture").toFile();
        for (Map.Entry<String, Long> e : plainSizes.entrySet()) {
            sparse(new File(dir, e.getKey()), e.getValue());
        }
        check("解压标记未建时 filesReady=false（引擎口径含标记）",
                !KokoroConfigPlan.filesReady(dir, plainSizes));
        check("espeak 未解压时不 ready", !KokoroConfigPlan.espeakReady(dir));
        sparse(new File(dir, "espeak-ng-data/phondata"), 1);
        sparse(new File(dir, "dict/jieba.dict.utf8"), 1);
        check("espeak 标记在则 ready", KokoroConfigPlan.espeakReady(dir));
        check("dict 标记在则 ready", KokoroConfigPlan.dictReady(dir));
        check("全件精确大小＋双标记 filesReady", KokoroConfigPlan.filesReady(dir, plainSizes));

        File one = new File(dir, "tokens.txt");
        sparse(one, 1110);
        check("一件大小不对 filesReady=false", !KokoroConfigPlan.filesReady(dir, plainSizes));

        checkEq("lexicon 逗号串", new File(dir, "lexicon-us-en.txt").getAbsolutePath()
                        + "," + new File(dir, "lexicon-zh.txt").getAbsolutePath(),
                KokoroConfigPlan.lexicon(dir));
        String fsts = KokoroConfigPlan.ruleFsts(dir);
        check("ruleFsts 三件齐", fsts.contains("date-zh.fst") && fsts.contains("number-zh.fst")
                && fsts.contains("phone-zh.fst") && fsts.split(",").length == 3);
        checkEq("espeak 目录名", "espeak-ng-data",
                KokoroConfigPlan.espeakDir(dir).getName());
        checkEq("dict 目录名", "dict", KokoroConfigPlan.dictDir(dir).getName());
    }

    // ---------- SuggestBadgePolicy ----------

    static void testBadgePolicy() {
        System.out.println("[SuggestBadgePolicy]");
        LocalDate today = LocalDate.of(2026, 12, 6);
        LocalDate yesterday = today.minusDays(1);
        check("开关关不显", !SuggestBadgePolicy.shouldShow(false, today, 2, null, today));
        check("无本地建议不显", !SuggestBadgePolicy.shouldShow(true, today, 0, null, today));
        check("缓存非今天不显", !SuggestBadgePolicy.shouldShow(true, yesterday, 2, null, today));
        check("无缓存不显", !SuggestBadgePolicy.shouldShow(true, null, 2, null, today));
        check("今天已看不显", !SuggestBadgePolicy.shouldShow(true, today, 2, today, today));
        check("未看过则显", SuggestBadgePolicy.shouldShow(true, today, 2, null, today));
        check("昨天看过今天显", SuggestBadgePolicy.shouldShow(true, today, 2, yesterday, today));
        checkEq("badgeText(0)", "", SuggestBadgePolicy.badgeText(0));
        checkEq("badgeText(3)", "3", SuggestBadgePolicy.badgeText(3));
    }
}
