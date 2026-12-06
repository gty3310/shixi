import com.ti.songdu.UsagePing;

import java.util.TimeZone;
import java.util.UUID;

/**
 * v1.47.0 匿名使用人数统计桌面 harness：直驱 UsagePing 纯逻辑。
 *
 * 运行：javac --release 8 -encoding UTF-8 -d /tmp/usage-harness \
 *   -sourcepath app/src/main/java tools/usage_harness/UsagePingHarness.java \
 *   && java -cp /tmp/usage-harness UsagePingHarness
 */
public class UsagePingHarness {

    static int passed = 0, failed = 0;

    static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("  PASS " + name); }
        else { failed++; System.out.println("  FAIL " + name); }
    }

    public static void main(String[] args) {
        System.out.println("== 安装编号合法性 ==");
        for (int i = 0; i < 20; i++) {
            String id = UUID.randomUUID().toString();
            if (!UsagePing.isValidInstallId(id)) { check("随机 UUID 合法 " + id, false); }
        }
        check("20 个随机 UUID 全部合法", true);
        check("null 不合法", !UsagePing.isValidInstallId(null));
        check("空串不合法", !UsagePing.isValidInstallId(""));
        check("大写不合法（与云端口径一致）",
                !UsagePing.isValidInstallId("3F2B8C1E-9A4D-4E7F-8B21-0C5D6E7F8A9B"));
        check("多一位不合法",
                !UsagePing.isValidInstallId("3f2b8c1e-9a4d-4e7f-8b21-0c5d6e7f8a9b0"));
        check("夹杂引号不合法", !UsagePing.isValidInstallId("3f2b8c1e-9a4d-4e7f-8b21-0c5d6e7f8a9\""));

        System.out.println("== 今天要不要发 ==");
        check("从没发过 → 发", UsagePing.shouldSend(true, true, null, "2026-12-06"));
        check("昨天发过 → 发", UsagePing.shouldSend(true, true, "2026-12-05", "2026-12-06"));
        check("今天发过 → 不发", !UsagePing.shouldSend(true, true, "2026-12-06", "2026-12-06"));
        check("开关关 → 不发", !UsagePing.shouldSend(false, true, null, "2026-12-06"));
        check("云端未配置（无 key）→ 不发", !UsagePing.shouldSend(true, false, null, "2026-12-06"));
        check("改了系统时间回到过去 → 仍发（云端主键兜底幂等）",
                UsagePing.shouldSend(true, true, "2026-12-06", "2026-12-01"));

        System.out.println("== 本地日子 ==");
        TimeZone sh = TimeZone.getTimeZone("Asia/Shanghai");
        long t = 1796572799000L; // 2026-12-06T15:59:59Z
        check("东八区 15:59:59Z 仍是 12-06", UsagePing.localDay(t, sh).equals("2026-12-06"));
        check("东八区 16:00:00Z 是 12-07", UsagePing.localDay(t + 1000, sh).equals("2026-12-07"));
        check("UTC 下同一刻是 12-06",
                UsagePing.localDay(t + 1000, TimeZone.getTimeZone("UTC")).equals("2026-12-06"));

        System.out.println("== 发成功判定 ==");
        check("200 成功", UsagePing.isSuccess(200));
        check("204 成功", UsagePing.isSuccess(204));
        check("400 失败", !UsagePing.isSuccess(400));
        check("404（未部署）失败", !UsagePing.isSuccess(404));
        check("500 失败", !UsagePing.isSuccess(500));
        check("-1 失败", !UsagePing.isSuccess(-1));

        System.out.println("== 请求体 ==");
        String id = "3f2b8c1e-9a4d-4e7f-8b21-0c5d6e7f8a9b";
        String body = UsagePing.buildBody(id, 73, "1.47.0");
        check("请求体逐字",
                body.equals("{\"installId\":\"" + id + "\",\"versionCode\":73,\"versionName\":\"1.47.0\"}"));
        check("只含三个字段（无遍数/书目/设备）",
                body.split("\":").length - 1 == 3);
        check("版本名里的引号与反斜杠被转义",
                UsagePing.buildBody(id, 1, "a\"b\\c").endsWith("\"versionName\":\"a\\\"b\\\\c\"}"));
        check("控制字符被转义",
                UsagePing.buildBody(id, 1, "a\nb").contains("a\\u000ab"));

        System.out.println();
        System.out.println("UsagePingHarness: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
