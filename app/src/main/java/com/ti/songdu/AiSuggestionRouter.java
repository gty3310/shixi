package com.ti.songdu;

/**
 * 建议消息的混合路由（用户 2026-12-05 裁断，纯逻辑）：在线且云端函数
 * 已配置 → 走线上 AI 判断；其余（没网、未配置）→ 本地规律引擎。
 * 线上请求失败或回空结果时，调用方同样回落本地引擎（「函数可用」
 * 以一次真实往返为准，不只看开关状态）。
 */
public final class AiSuggestionRouter {

    public enum Route {ONLINE, LOCAL}

    public static Route decide(boolean online, boolean configured) {
        return online && configured ? Route.ONLINE : Route.LOCAL;
    }

    private AiSuggestionRouter() {
    }
}
