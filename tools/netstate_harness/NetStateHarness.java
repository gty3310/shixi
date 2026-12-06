import com.ti.songdu.NetState;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

/**
 * v1.46.1 网络判定桌面 harness：直驱 NetState 纯逻辑。
 *
 * 覆盖 Bug 甲（AI 记遍数恒报「没网」）修复的两条口径：
 *  1、在线判定只看「有活动网络＋INTERNET 能力」——尤其钉死国内场景：
 *     有 INTERNET、无 VALIDATED ⇒ 在线（VALIDATED 连的是 Google 验证端点，
 *     国内恒假，要求它就等于假报没网）；八种能力组合全枚举。
 *  2、失败分档：连接段失败（DNS/拒连/连接超时）＝连不上云端；读段超时＝
 *     服务太慢；读段其余 IO 异常＝服务异常。不许再全糊成一档。
 *
 * 运行：javac --release 8 -encoding UTF-8 -d /tmp/netstate-harness \
 *   -sourcepath app/src/main/java tools/netstate_harness/NetStateHarness.java \
 *   && java -cp /tmp/netstate-harness NetStateHarness
 */
public class NetStateHarness {

    static int passed = 0, failed = 0;

    static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("  PASS " + name); }
        else { failed++; System.out.println("  FAIL " + name); }
    }

    public static void main(String[] args) {
        System.out.println("== 在线判定：能力组合全枚举 ==");
        // (hasNetwork, hasInternet, hasValidated) → 期望
        boolean[][] cases = {
                {true,  true,  true,  true},
                {true,  true,  false, true},   // ★ 国内场景：无 VALIDATED 也在线
                {true,  false, true,  false},
                {true,  false, false, false},
                {false, true,  true,  false},
                {false, true,  false, false},
                {false, false, true,  false},
                {false, false, false, false},
        };
        for (boolean[] c : cases) {
            boolean got = NetState.online(c[0], c[1], c[2]);
            check("online(net=" + c[0] + ",internet=" + c[1] + ",validated=" + c[2]
                    + ") 期望 " + c[3], got == c[3]);
        }
        check("VALIDATED 不改变判定（开/关同结果）",
                NetState.online(true, true, true) == NetState.online(true, true, false)
                        && NetState.online(true, false, true) == NetState.online(true, false, false));

        System.out.println("== 失败分档：连接段 ==");
        check("连接段 DNS 失败 → 连不上",
                NetState.classify(NetState.Phase.CONNECT, new UnknownHostException("x"))
                        == NetState.FailKind.UNREACHABLE);
        check("连接段连接被拒 → 连不上",
                NetState.classify(NetState.Phase.CONNECT, new ConnectException("x"))
                        == NetState.FailKind.UNREACHABLE);
        check("连接段连接超时 → 连不上",
                NetState.classify(NetState.Phase.CONNECT, new SocketTimeoutException("connect timed out"))
                        == NetState.FailKind.UNREACHABLE);
        check("连接段其余 IO → 连不上",
                NetState.classify(NetState.Phase.CONNECT, new IOException("x"))
                        == NetState.FailKind.UNREACHABLE);

        System.out.println("== 失败分档：读段 ==");
        check("读段读超时 → 太慢",
                NetState.classify(NetState.Phase.READ, new SocketTimeoutException("Read timed out"))
                        == NetState.FailKind.SLOW);
        check("读段 DNS 异常 → 连不上",
                NetState.classify(NetState.Phase.READ, new UnknownHostException("x"))
                        == NetState.FailKind.UNREACHABLE);
        check("读段连接被拒 → 连不上",
                NetState.classify(NetState.Phase.READ, new ConnectException("x"))
                        == NetState.FailKind.UNREACHABLE);
        check("读段其余 IO → 服务异常",
                NetState.classify(NetState.Phase.READ, new IOException("x"))
                        == NetState.FailKind.SERVER);
        check("读段非 IO 异常 → 服务异常",
                NetState.classify(NetState.Phase.READ, new IllegalStateException("x"))
                        == NetState.FailKind.SERVER);
        check("null 异常不炸、归服务异常",
                NetState.classify(NetState.Phase.READ, null) == NetState.FailKind.SERVER);

        System.out.println("NetStateHarness: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
