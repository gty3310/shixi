import com.ti.songdu.LoopMode;

/**
 * UI 简化 v1.46.0 循环三态钮判定桌面 harness：直接驱动 App 的 LoopMode 本体。
 * 断言口径：两份底层偏好（loop、loopScope）↔ 三态一一对应；点一下 关→整书→单章→关；
 * 关态不改范围偏好；钮上字样不含「开/关」。
 * 运行：javac -d <out> -sourcepath app/src/main/java tools/loopmode_harness/LoopModeHarness.java
 *       java -cp <out> LoopModeHarness
 */
public class LoopModeHarness {

    static int passed = 0, failed = 0;

    static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("  PASS " + name); }
        else { failed++; System.out.println("  FAIL " + name); }
    }

    public static void main(String[] args) {
        // 偏好 → 三态
        check("loop=false,scope=book -> OFF", LoopMode.of(false, false) == LoopMode.OFF);
        check("loop=false,scope=chapter -> OFF（关态不看范围）", LoopMode.of(false, true) == LoopMode.OFF);
        check("loop=true,scope=book -> BOOK", LoopMode.of(true, false) == LoopMode.BOOK);
        check("loop=true,scope=chapter -> CHAPTER", LoopMode.of(true, true) == LoopMode.CHAPTER);

        // 轮换
        check("OFF.next -> BOOK", LoopMode.OFF.next() == LoopMode.BOOK);
        check("BOOK.next -> CHAPTER", LoopMode.BOOK.next() == LoopMode.CHAPTER);
        check("CHAPTER.next -> OFF", LoopMode.CHAPTER.next() == LoopMode.OFF);
        LoopMode m = LoopMode.OFF;
        for (int i = 0; i < 3; i++) m = m.next();
        check("点三下回到原态", m == LoopMode.OFF);

        // 三态 → 偏好（往返一致）
        for (LoopMode x : LoopMode.values()) {
            Boolean sc = x.scopeChapterOrNull();
            boolean scope = sc != null ? sc : false;
            check(x + " 写回再读一致", LoopMode.of(x.loopOn(), scope) == x);
        }
        check("OFF 不改范围偏好", LoopMode.OFF.scopeChapterOrNull() == null);
        check("BOOK 写范围=整书", Boolean.FALSE.equals(LoopMode.BOOK.scopeChapterOrNull()));
        check("CHAPTER 写范围=单章", Boolean.TRUE.equals(LoopMode.CHAPTER.scopeChapterOrNull()));
        check("loopOn 口径", !LoopMode.OFF.loopOn() && LoopMode.BOOK.loopOn() && LoopMode.CHAPTER.loopOn());

        // 字样：不写开/关，单章有区分
        for (LoopMode x : LoopMode.values()) {
            String l = x.chipLabel();
            check(x + " 钮字不含开/关", !l.contains("开") && !l.contains("关"));
            check(x + " 钮字极简（≤2 字）", l.length() <= 2);
        }
        check("单章与整书钮字可区分", !LoopMode.CHAPTER.chipLabel().equals(LoopMode.BOOK.chipLabel()));
        check("提示语三态各异", !LoopMode.OFF.toast().equals(LoopMode.BOOK.toast())
                && !LoopMode.BOOK.toast().equals(LoopMode.CHAPTER.toast()));

        System.out.println("LoopModeHarness: " + passed + "/" + (passed + failed));
        if (failed > 0) System.exit(1);
    }
}
