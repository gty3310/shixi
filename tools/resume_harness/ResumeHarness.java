import com.ti.songdu.BookPositionTable;
import com.ti.songdu.LastPosition;
import com.ti.songdu.LoadStartPolicy;
import com.ti.songdu.PositionCheckpoint;

/**
 * v1.40.0 冷启动恢复·纯逻辑桌面 harness：
 *  ① PositionCheckpoint 周期落盘节流判定（间隔/位移双门、落盘后基线对齐、
 *     换曲清零）；
 *  ② LastPosition.Data 编解码（往返、坏串兜底、负进度钳制）——恢复入口
 *     （服务冷启装载、首页定位、阅读页定位）共用同一份数据，编解码坏了
 *     三处一起坏，故在此守住（2026-12-07 起只剩迁移读旧串这一用途）；
 *  ④ BookPositionTable 按书位置表（导入阅读器第 2/3 步）：编解码、换曲重置、
 *     读 B 书不丢 A 书、续播装载留句/从头装载弃句、旧串迁移换整本坐标、坏串兜底、容量淘汰。
 *
 * 运行（org.json 用 tools/model_harness/lib 下的 json jar，与 DocHarness 同）：
 *   javac --release 8 -encoding UTF-8 -cp tools/model_harness/lib/json-20231013.jar \
 *     -d /tmp/resume-harness -sourcepath app/src/main/java \
 *     tools/resume_harness/ResumeHarness.java \
 *   && java -cp /tmp/resume-harness:tools/model_harness/lib/json-20231013.jar ResumeHarness
 */
public class ResumeHarness {

    static int passed = 0, failed = 0;

    static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("  PASS " + name); }
        else { failed++; System.out.println("  FAIL " + name); }
    }

    public static void main(String[] args) {
        // ---------- 1. PositionCheckpoint 节流 ----------
        {
            PositionCheckpoint cp = new PositionCheckpoint();
            check("checkpoint: first sample saves", cp.shouldSave(10000, 0));
            cp.markSaved(10000, 0);
            check("checkpoint: within interval does not save",
                    !cp.shouldSave(13000, 3000));
            check("checkpoint: interval met but no real progress does not save",
                    !cp.shouldSave(10500, 6000));
            check("checkpoint: interval + progress saves",
                    cp.shouldSave(12000, 6000));
            cp.markSaved(12000, 6000);
            check("checkpoint: baseline aligned after save",
                    !cp.shouldSave(12000, 12000));
            check("checkpoint: backward seek beyond delta also saves",
                    cp.shouldSave(5000, 12000));
            cp.reset();
            check("checkpoint: after reset the next sample saves",
                    cp.shouldSave(5000, 12100));
        }

        // ---------- 2. LastPosition.Data 编解码 ----------
        {
            LastPosition.Data d = new LastPosition.Data();
            d.trackId = "preset-lunyu-5";
            d.bookId = "lunyu";
            d.chapter = 4;
            d.flat = 37;
            d.posMs = 125000;
            LastPosition.Data back = LastPosition.Data.parse(d.encode());
            check("lastpos: roundtrip keeps every field",
                    back != null && back.trackId.equals("preset-lunyu-5")
                            && back.bookId.equals("lunyu") && back.chapter == 4
                            && back.flat == 37 && back.posMs == 125000);
            check("lastpos: null/empty/garbage parses to null",
                    LastPosition.Data.parse(null) == null
                            && LastPosition.Data.parse("") == null
                            && LastPosition.Data.parse("a|b|c") == null
                            && LastPosition.Data.parse("|lunyu|4|37|100") == null
                            && LastPosition.Data.parse("t|lunyu|x|37|100") == null);
            LastPosition.Data neg = LastPosition.Data.parse("t|lunyu|4|37|-50");
            check("lastpos: negative position clamps to 0",
                    neg != null && neg.posMs == 0);
            LastPosition.Data pipe = new LastPosition.Data();
            pipe.trackId = "a|b";
            check("lastpos: separator inside trackId is stripped on encode",
                    "ab||-1|-1|0".equals(pipe.encode()));
        }

        // ---------- 3. LoadStartPolicy 装载起播裁决（2026-12-05 位置口径修正） ----------
        // 口径：只记全局一个位置；除冷启恢复外，任何一章点开/连播进入都从头。
        {
            long dur = 600_000; // 一章 10 分钟
            long savedMid = 300_000; // 这一章上次听到一半的存量（旧每章记忆）

            // ① 曾听一半的章，从篇目页点开（章级播放显式给章首）→ 章首，
            //    且即便手里还有这一章的旧存量，也不许被它带走
            check("loadstart: chapter tap starts at chapter head, saved mid ignored",
                    LoadStartPolicy.decide(true, 0, false, savedMid, dur) == 0);
            // ①' 首页点播/整本播放（无显式、无恢复）→ 从头，旧存量不算数
            check("loadstart: plain load starts at 0 despite saved mid position",
                    LoadStartPolicy.decide(false, 0, false, savedMid, dur) == 0);
            // ② 连播自动进下一章/下一曲（无显式、无恢复）→ 从头
            check("loadstart: auto-advance into next chapter starts at 0",
                    LoadStartPolicy.decide(false, 0, false, savedMid, dur) == 0);
            // ③ 冷启恢复 → 回到全局最后位置
            check("loadstart: cold-start restore lands on the global last position",
                    LoadStartPolicy.decide(false, 0, true, savedMid, dur) == savedMid);
            // ③' 恢复位置已在结尾 1 秒内（上次其实听完了）→ 回落从头
            check("loadstart: restore near the end falls back to 0",
                    LoadStartPolicy.decide(false, 0, true, dur - 500, dur) == 0);
            // 显式优先于恢复：点句/切声给了位置时按显式走
            check("loadstart: explicit seek wins over restore",
                    LoadStartPolicy.decide(true, 120_000, true, savedMid, dur) == 120_000);
            // 显式位置的尾部钳制：留 500ms 余量，防一装载就播完
            check("loadstart: explicit seek clamps to duration-500",
                    LoadStartPolicy.decide(true, dur - 100, false, 0, dur) == dur - 500);
            // 时长未知（<=0）不钳制：显式与恢复都原样通过、负值钳到 0
            check("loadstart: unknown duration passes positions through",
                    LoadStartPolicy.decide(true, 5_000, false, 0, 0) == 5_000
                            && LoadStartPolicy.decide(false, 0, true, 5_000, 0) == 5_000
                            && LoadStartPolicy.decide(true, -10, false, 0, dur) == 0);
        }

        // ---------- 4. BookPositionTable 按书位置（导入阅读器第 2 步） ----------
        {
            BookPositionTable t = new BookPositionTable();
            check("bookpos: empty table has no recent", t.recent() == null && t.isEmpty());
            check("bookpos: key falls back to track:<id>",
                    "daxue".equals(BookPositionTable.keyFor("daxue", "x"))
                            && "track:abc".equals(BookPositionTable.keyFor("", "abc"))
                            && "track:abc".equals(BookPositionTable.keyFor(null, "abc"))
                            && BookPositionTable.keyFor(null, "") == null);

            // 播放先落进度，阅读页再落句：同一本同一曲是延续，两边字段并存
            t.touchTrack("lunyu", "lunyu", "preset-lunyu-5", 125000, 1000);
            t.updateReader("lunyu", "lunyu", "preset-lunyu-5", 4, 300, 2000);
            BookPositionTable.Rec r = t.recent();
            check("bookpos: reader + player merge on the same track",
                    r != null && "lunyu".equals(r.key) && r.chapter == 4 && r.flat == 300
                            && r.posMs == 125000 && r.updatedAt == 2000);
            t.touchTrack("lunyu", "lunyu", "preset-lunyu-5", 130000, 3000);
            r = t.recent();
            check("bookpos: progress update keeps sentence",
                    r.flat == 300 && r.posMs == 130000);

            // 同一本换篇（论语换曲）：旧口径换曲即重置
            t.touchTrack("lunyu", "lunyu", "preset-lunyu-6", 0, 4000);
            r = t.recent();
            check("bookpos: other track in same book starts fresh",
                    "preset-lunyu-6".equals(r.trackId) && r.flat == -1 && r.chapter == -1
                            && r.posMs == 0 && t.size() == 1);

            // 换书：最近指针跟走，前一本的记录按书留存
            t.updateReader("daxue", "daxue", "preset-daxue-full", 0, 12, 5000);
            r = t.recent();
            check("bookpos: switching book moves recent and resets progress",
                    "daxue".equals(r.key) && r.posMs == 0 && r.flat == 12);
            BookPositionTable.Rec ly = t.get("lunyu");
            check("bookpos: previous book record is kept per book",
                    ly != null && "preset-lunyu-6".equals(ly.trackId) && t.size() == 2);

            // 第 3 步：读 B 书不丢 A 书——回到 A 的同一曲，阅读页写句是延续
            t.updateReader("lunyu", "lunyu", "preset-lunyu-6", 5, 210, 5500);
            t.touchTrack("lunyu", "lunyu", "preset-lunyu-6", 42000, 5600);
            t.updateReader("daxue", "daxue", "preset-daxue-full", 0, 20, 5700);
            r = t.forTrack("lunyu", "preset-lunyu-6");
            check("bookpos: reading book B keeps book A's sentence and progress",
                    r != null && r.flat == 210 && r.posMs == 42000
                            && "daxue".equals(t.recent().key));
            check("bookpos: forTrack misses another track of the same book",
                    t.forTrack("lunyu", "preset-lunyu-5") == null
                            && t.forTrack("nobook", "x") == null);

            // 续播装载（按书续播/冷启恢复）保留句；从头/点句/章级装载起新记录
            t.startTrack("lunyu", "lunyu", "preset-lunyu-6", 42000, true, 6000);
            r = t.recent();
            check("bookpos: resumed load keeps sentence",
                    "lunyu".equals(r.key) && r.flat == 210 && r.posMs == 42000);
            t.startTrack("lunyu", "lunyu", "preset-lunyu-6", 0, false, 6100);
            r = t.recent();
            check("bookpos: fresh load drops stale sentence",
                    r.flat == -1 && r.chapter == -1 && r.posMs == 0);
            t.startTrack("daxue", "daxue", "preset-daxue-full", 0, true, 6200);
            check("bookpos: resumed load of the same track keeps its sentence",
                    t.recent().flat == 20);
            t.startTrack("daxue", "daxue", "user-daxue-3x", 0, true, 6300);
            check("bookpos: resumed flag with another audio of the book starts fresh",
                    t.recent().flat == -1 && "user-daxue-3x".equals(t.recent().trackId));

            // byRecency 从新到旧
            java.util.List<BookPositionTable.Rec> order = t.byRecency();
            check("bookpos: byRecency newest first",
                    order.size() == 2 && "daxue".equals(order.get(0).key)
                            && "lunyu".equals(order.get(1).key));

            // 返回的是副本，改它不影响表
            r = t.recent();
            r.flat = 999;
            check("bookpos: recent() returns a copy", t.recent().flat == -1);

            // 编解码往返
            BookPositionTable back = BookPositionTable.decode(t.encode());
            check("bookpos: encode/decode roundtrip",
                    back.encode().equals(t.encode()) && back.size() == 2
                            && "daxue".equals(back.recent().key)
                            && back.get("lunyu").flat == -1);

            // 无原文曲目走 track: 键
            t.touchTrack(BookPositionTable.keyFor(null, "u-1"), null, "u-1", 5000, 7000);
            r = t.recent();
            check("bookpos: track without book uses track: key",
                    "track:u-1".equals(r.key) && "".equals(r.bookId) && r.posMs == 5000);

            // 非法写入被忽略
            int n = t.size();
            t.touchTrack(null, "x", "x", 1, 8000);
            t.updateReader("k", "k", "", 0, 0, 8000);
            check("bookpos: null key / empty track ignored", t.size() == n);
            t.touchTrack("track:u-1", null, "u-1", -40, 9000);
            check("bookpos: negative progress clamps to 0", t.recent().posMs == 0);
        }
        {
            check("bookpos: garbage decodes to empty",
                    BookPositionTable.decode(null).isEmpty()
                            && BookPositionTable.decode("").isEmpty()
                            && BookPositionTable.decode("not json").isEmpty()
                            && BookPositionTable.decode("[]").isEmpty());
            BookPositionTable d = BookPositionTable.decode(
                    "{\"recent\":\"gone\",\"books\":{\"a\":{\"t\":\"ta\",\"f\":3,\"p\":-5},"
                            + "\"b\":{\"f\":1},\"c\":\"bad\"}}");
            check("bookpos: bad records skipped, dangling recent cleared",
                    d.size() == 1 && d.recent() == null && d.get("a").flat == 3
                            && d.get("a").posMs == 0 && d.get("a").chapter == -1);
        }
        {
            // 旧串迁移：论语第 5 篇的单篇局部句号 37 → 整本 = 37 + flatBase
            LastPosition.Data old = LastPosition.Data.parse("preset-lunyu-5|lunyu|0|37|125000");
            BookPositionTable m = BookPositionTable.fromLegacy(old, "lunyu", 4, 120, 1);
            BookPositionTable.Rec r = m.recent();
            check("bookpos: legacy migrates to global coordinates",
                    r != null && "lunyu".equals(r.key) && "preset-lunyu-5".equals(r.trackId)
                            && r.chapter == 4 && r.flat == 157 && r.posMs == 125000);
            LastPosition.Data noSent = LastPosition.Data.parse("u-9||-1|-1|800");
            BookPositionTable.Rec r2 = BookPositionTable.fromLegacy(noSent, "track:u-9", 0, 0, 1).recent();
            check("bookpos: legacy without sentence keeps -1, not the base",
                    r2 != null && r2.flat == -1 && r2.chapter == -1 && r2.posMs == 800
                            && "track:u-9".equals(r2.key));
            check("bookpos: absent/invalid legacy migrates to empty table",
                    BookPositionTable.fromLegacy(null, "x", 0, 0, 1).isEmpty()
                            && BookPositionTable.fromLegacy(old, null, 0, 0, 1).isEmpty());
        }
        {
            // 容量淘汰：最旧的先走，最近一本永不淘汰
            BookPositionTable c = new BookPositionTable();
            c.touchTrack("first", "first", "t0", 1, 0);
            for (int i = 1; i <= BookPositionTable.MAX_BOOKS; i++) {
                c.touchTrack("b" + i, "b" + i, "t" + i, 1, i);
            }
            check("bookpos: table capped, oldest evicted, recent kept",
                    c.size() == BookPositionTable.MAX_BOOKS && c.get("first") == null
                            && ("b" + BookPositionTable.MAX_BOOKS).equals(c.recent().key));
        }

        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
