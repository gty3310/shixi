package com.ti.songdu;

/**
 * v1.39.0 AI 记遍数（shixi-chat 云端函数）的连接配置。
 *
 * 这里只有两样公开信息：函数 URL 与 Supabase 的 publishable key（访客牌，
 * 设计上可公开——与知行 Supa 同口径）。真正的 OpenRouter key 只存在
 * Supabase 函数 Secrets 里，App、仓库、安装包里都没有（开源红线，
 * 见 docs/ai-chat-bubble/DESIGN.md §3、§6）。
 *
 * publishable key 的值不进源码：构建时 build-manual.sh 从仓库根目录的
 * ai_chat_key.txt（.gitignore 已忽略）生成 AiChatSecrets.java 到 build
 * 目录（与 StoreSecrets 同办法）。key 文件缺失时构建出空串，AI 记遍数
 * 显示「尚未开通」，其余功能不受影响。
 */
public final class AiChatConfig {

    /** shixi-chat Edge Function 地址（knowdo 项目，新加坡）；云端改名部署完成前，URL 暂留旧 slug */
    public static final String FUNCTION_URL =
            "https://xkksqsxdluokehdhisau.supabase.co/functions/v1/xiange-chat";

    /** Supabase publishable key（访客牌）；ai_chat_key.txt 缺失时为空串 */
    public static final String ANON_KEY = AiChatSecrets.SUPABASE_PUBLISHABLE_KEY;

    /** 是否已配置（key 非空）。函数本身是否已部署，要等真正调用才知道。 */
    public static boolean configured() {
        return ANON_KEY != null && ANON_KEY.length() > 0;
    }

    private AiChatConfig() {
    }
}
