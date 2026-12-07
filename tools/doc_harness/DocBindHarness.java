import com.ti.songdu.BookPosition;
import com.ti.songdu.ContentRepo;
import com.ti.songdu.DocRegistry;
import com.ti.songdu.Track;

/**
 * 导入阅读器第 3 步验收点「伪曲目必设 Track.contentId，标题含『大学』的文档不误绑」
 * （DESIGN §3.3）：ContentRepo.bookIdFor 先看 contentId，否则按标题猜书。
 * 本 harness 用真 ContentRepo/BookPosition 直驱（只调静态纯函数，不实例化 Context）。
 *
 * 跑法：ContentRepo 经 Store 牵出 R 与构建期生成的密钥类，须先按工作流编译出整个 app 的
 * classes（构建脚本或编译检查的输出目录，记作 <classes>），再以它与 android-all/android.jar
 * 作 classpath：
 *   javac -encoding UTF-8 -cp <classes>:<android-all.jar> -d /tmp/doc_bind \
 *     tools/doc_harness/DocBindHarness.java
 *   java -cp /tmp/doc_bind:<classes>:<android-all.jar> DocBindHarness
 */
public class DocBindHarness {
    static int pass = 0, fail = 0;

    static void check(String name, boolean cond) {
        if (cond) { pass++; System.out.println("  ok   " + name); }
        else { fail++; System.out.println("  FAIL " + name); }
    }

    static DocRegistry.Entry entry(String title) {
        DocRegistry.Entry e = new DocRegistry.Entry();
        e.bookId = DocRegistry.newBookId();
        e.title = title;
        return e;
    }

    public static void main(String[] args) {
        String[] risky = {"大学章句讲记", "中庸要义", "论语·学而篇札记", "論語 為政 讀書筆記"};
        for (String title : risky) {
            DocRegistry.Entry e = entry(title);
            Track t = DocRegistry.pseudoTrack(e);
            check("「" + title + "」绑到自己的 ud_ 包而不是内置书",
                    e.bookId.equals(ContentRepo.bookIdFor(t)));
            check("「" + title + "」位置键是自己的 ud_ id",
                    e.bookId.equals(BookPosition.keyFor(t)));
            check("「" + title + "」不被当成论语某篇", ContentRepo.lunyuChapterIndex(t) < 0);
        }
        // 反证：同样的标题若没有 contentId，现行按名猜书确实会误绑——正是要堵的坑
        Track naked = new Track("x1", "", "大学章句讲记", "大学章句讲记", 0, 0, 0, Track.KIND_DOC);
        check("反证：无 contentId 时按名会猜成《大学》", "daxue".equals(ContentRepo.bookIdFor(naked)));
        System.out.println("DocBindHarness: " + pass + "/" + (pass + fail));
        if (fail > 0) System.exit(1);
    }
}
