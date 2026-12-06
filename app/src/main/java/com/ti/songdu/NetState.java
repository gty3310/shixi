package com.ti.songdu;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

/**
 * 网络状态与失败分档的纯逻辑（无 Android 依赖，桌面 harness 直驱本类）。
 *
 * v1.46.1 系统性修复（Bug 甲：AI 记遍数恒报「没网」）：
 * 旧 isOnline() 用 getActiveNetworkInfo()，而 Manifest 漏写
 * ACCESS_NETWORK_STATE —— 调用抛 SecurityException、被 catch 吞掉，
 * isOnline() 在任何设备任何网络下恒为 false，请求根本没发出去。
 * 本类把两件事从 Android 框架里剥出来单测：
 *
 * 1、在线判定：有活动网络且具备 INTERNET 能力即在线。
 *    **明确不要求 NET_CAPABILITY_VALIDATED**——国内网络连不上 Google 的
 *    验证端点，VALIDATED 几乎恒为假；要求它等于亲手制造假「没网」。
 *    validated 参数收进来只为把这条口径钉死在签名和用例里。
 *
 * 2、失败分档：请求发出后的异常按「发生在哪一段」定性，不再全糊成
 *    「服务暂时不可用」：连接段（建连/写请求）失败＝连不上云端；
 *    传输段（等响应/读响应）超时＝服务太慢；其余才是服务异常。
 */
public final class NetState {

    /** 在线判定：VALIDATED 不参与（见类注）。 */
    public static boolean online(boolean hasActiveNetwork, boolean hasInternetCap,
                                 boolean hasValidatedCap) {
        return hasActiveNetwork && hasInternetCap;
    }

    /** 请求执行的两段：CONNECT＝建连并写出请求，READ＝等响应并读完。 */
    public enum Phase {CONNECT, READ}

    /** 失败定性（AiChatClient 映射到自己的 Failure 与文案）。 */
    public enum FailKind {UNREACHABLE, SLOW, SERVER}

    /**
     * 按段定性：连接段任何失败（DNS 解析不了、连接被拒、连接超时）都是
     * 「连不上」；读段只有超时算「太慢」，其余 IO 异常归服务异常。
     */
    public static FailKind classify(Phase phase, Throwable t) {
        if (phase == Phase.CONNECT) return FailKind.UNREACHABLE;
        if (t instanceof SocketTimeoutException) return FailKind.SLOW;
        if (t instanceof UnknownHostException || t instanceof ConnectException) {
            return FailKind.UNREACHABLE;
        }
        if (t instanceof IOException) return FailKind.SERVER;
        return FailKind.SERVER;
    }

    private NetState() {
    }
}
