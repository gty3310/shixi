import com.ti.songdu.LastPosition;
import com.ti.songdu.PositionCheckpoint;

/**
 * v1.40.0 冷启动恢复·纯逻辑桌面 harness：
 *  ① PositionCheckpoint 周期落盘节流判定（间隔/位移双门、落盘后基线对齐、
 *     换曲清零）；
 *  ② LastPosition.Data 编解码（往返、坏串兜底、负进度钳制）——恢复入口
 *     （服务冷启装载、首页定位、阅读页定位）共用同一份数据，编解码坏了
 *     三处一起坏，故在此守住。
 *
 * 运行：javac --release 8 -encoding UTF-8 -cp <android.jar> -d /tmp/resume-harness \
 *   -sourcepath app/src/main/java tools/resume_harness/ResumeHarness.java \
 *   && java -cp /tmp/resume-harness ResumeHarness
 * （LastPosition 引用 android.content.Context，故编译期需要 android.jar；
 *  本 harness 只驱动其纯逻辑内部类 Data，不实例化 Context。）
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

        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
