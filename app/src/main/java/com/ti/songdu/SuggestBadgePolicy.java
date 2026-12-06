package com.ti.songdu;

import java.time.LocalDate;

/**
 * 悬浮钮建议角标显隐（纯逻辑）：设计稿欠账补做（v1.45.0）——「有备好
 * 的建议时钮角加朱砂角标（白边、内标条数）」。
 *
 * 显隐口径：
 * - AI 记遍数总开关关着 → 不显（钮本身都不显）；
 * - 角标只数**本地**建议（source=local）：在线建议是打开聊天层才问回来
 *   的，回来时人已经在看，不需要角标提醒；
 * - 缓存必须是今天算的（跨日缓存已过期，不拿昨天的建议冒充）；
 * - 今天打开过聊天层＝已看 → 不显（打开聊天层时 AiChatPanel 记下已看
 *   日期）；昨天或更早打开过不影响今天显。
 * 建议的产生沿用 v1.43 惰性口径：宿主页 onResume 经 refreshFab 触发
 * 「缓存过期/标脏时只跑本地结算＋计算并存缓存」（设计稿触发点①每天
 * 首次打开 App 重算的本地部分），不新增后台任务、不为角标单独联网。
 */
public final class SuggestBadgePolicy {

    private SuggestBadgePolicy() {
    }

    public static boolean shouldShow(boolean fabEnabled, LocalDate cacheDate,
                                     int localCount, LocalDate seenDate,
                                     LocalDate today) {
        if (!fabEnabled) return false;
        if (localCount <= 0) return false;
        if (cacheDate == null || today == null || !cacheDate.equals(today)) return false;
        return seenDate == null || seenDate.isBefore(today);
    }

    /** 角标内数字：建议条数（引擎上限 3）；不显时返回空串 */
    public static String badgeText(int localCount) {
        return localCount > 0 ? String.valueOf(localCount) : "";
    }
}
