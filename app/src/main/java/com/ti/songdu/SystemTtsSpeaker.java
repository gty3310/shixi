package com.ti.songdu;

import android.content.Context;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.widget.Toast;

import java.util.Locale;

/**
 * {@link ReplySpeaker} 的本版实现：安卓系统 TTS（v1.44.0）。
 *
 * 口径：懒初始化（第一次点播放才建引擎）；语言中文优先、缺数据退系统默认；
 * 语速不干预（系统默认，用户定不为此加设置项）；QUEUE_FLUSH 保证新读打断旧读；
 * utterance 进度回调负责把「读完/出错」报回面板复位图标。初始化失败明示
 * 「朗读不可用」，不静默装作在读。
 */
public final class SystemTtsSpeaker implements ReplySpeaker {

    private final Context ctx;
    private TextToSpeech tts;
    private boolean ready;
    private boolean initFailed;
    private Listener listener;
    private String currentKey;
    private String pendingKey;
    private String pendingText;

    public SystemTtsSpeaker(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    @Override
    public void setListener(Listener listener) {
        this.listener = listener;
    }

    @Override
    public void speak(String key, String text) {
        stop();
        if (initFailed) {
            Toast.makeText(ctx, "朗读不可用", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!ready) {
            pendingKey = key;
            pendingText = text;
            if (tts == null) init();
            return;
        }
        doSpeak(key, text);
    }

    @Override
    public void stop() {
        pendingKey = null;
        pendingText = null;
        if (tts != null && ready) tts.stop();
        if (currentKey != null) {
            String key = currentKey;
            currentKey = null;
            notifyChanged(key, false);
        }
    }

    @Override
    public boolean isSpeaking(String key) {
        return key != null && key.equals(currentKey);
    }

    private void init() {
        tts = new TextToSpeech(ctx, status -> {
            if (status != TextToSpeech.SUCCESS) {
                initFailed = true;
                String key = pendingKey;
                pendingKey = null;
                pendingText = null;
                if (key != null) notifyChanged(key, false);
                Toast.makeText(ctx, "朗读不可用", Toast.LENGTH_SHORT).show();
                return;
            }
            int r = tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.setLanguage(Locale.getDefault());
            }
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String utteranceId) {}

                @Override public void onDone(String utteranceId) {
                    finish(utteranceId);
                }

                @Override public void onError(String utteranceId) {
                    finish(utteranceId);
                }
            });
            ready = true;
            if (pendingKey != null) {
                String key = pendingKey;
                String text = pendingText;
                pendingKey = null;
                pendingText = null;
                doSpeak(key, text);
            }
        });
    }

    private void doSpeak(String key, String text) {
        currentKey = key;
        int r = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, key);
        if (r == TextToSpeech.SUCCESS) {
            notifyChanged(key, true);
        } else {
            currentKey = null;
            notifyChanged(key, false);
            Toast.makeText(ctx, "朗读不可用", Toast.LENGTH_SHORT).show();
        }
    }

    private void finish(String utteranceId) {
        if (utteranceId != null && utteranceId.equals(currentKey)) {
            currentKey = null;
            notifyChanged(utteranceId, false);
        }
    }

    private void notifyChanged(String key, boolean speaking) {
        if (listener != null) listener.onSpeakingChanged(key, speaking);
    }
}
