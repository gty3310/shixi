package com.ti.songdu;

/**
 * 回复朗读的发声引擎接口（v1.44.0）：聊天面板只依赖本接口，不关心声音从哪来。
 *
 * 本版实现是 {@link SystemTtsSpeaker}（安卓系统 TTS）。用户已定方向（2026-12-06）：
 * 后续排专门版本换端侧本地 TTS 模型（中英双语、离线）——届时只换实现，
 * 面板的 UI、播放状态与点赞点踩等逻辑一概不动，故发声能力一律收在本接口后，
 * 不许把 TextToSpeech 之类的实现细节漏进面板。
 */
public interface ReplySpeaker {

    /** 播放状态回调：key 是发起朗读时给的那条的标识；回调线程不保证是主线程。 */
    interface Listener {
        void onSpeakingChanged(String key, boolean speaking);
    }

    void setListener(Listener listener);

    /** 朗读 text 并以 key 标识这一条；已有朗读先停，再读这一条。 */
    void speak(String key, String text);

    /** 停掉当前朗读（没有在读时调用无副作用）。 */
    void stop();

    /** key 标识的那条是否正在读。 */
    boolean isSpeaking(String key);
}
