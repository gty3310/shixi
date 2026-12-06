package com.ti.songdu;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.widget.Toast;

import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsCallback;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * {@link ReplySpeaker} 的本地模型实现（v1.45.0）：Kokoro int8 端侧合成，
 * 离线、中英混读。发声语义与 {@link SystemTtsSpeaker} 对齐（speak 先停
 * 旧的、stop 无副作用、失败明示不假装在播），差异只在声源：
 *
 * - 合成按句进行（{@link TtsSentenceChunker}）：逐句 generateWithCallback
 *   流式写 AudioTrack，第一句合成完即出声，长回复不等整段；
 * - sid 在每次 speak 时现读设置（{@link TtsModelStore#voiceSid}），设置
 *   页换音色即刻生效，不必重建；
 * - 语速 1.0（本版口径，不新增设置项）；
 * - 引擎创建/合成失败 → 回调 speaking=false ＋ Toast「本地朗读不可用」，
 *   面板据此复位图标；是否回退系统朗读由面板决定，本类不自作主张。
 */
public final class KokoroSpeaker implements ReplySpeaker {

    private final Context ctx;
    private final KokoroEngine engine;
    private Listener listener;
    private volatile String currentKey;
    private final AtomicInteger session = new AtomicInteger();
    private final AtomicBoolean stopRequested = new AtomicBoolean();
    private volatile AudioTrack track;
    private Thread worker;

    public KokoroSpeaker(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.engine = KokoroEngine.shared(ctx);
    }

    @Override
    public void setListener(Listener listener) {
        this.listener = listener;
    }

    @Override
    public void speak(String key, String text) {
        stop();
        final int my = session.incrementAndGet();
        stopRequested.set(false);
        currentKey = key;
        final int sid = TtsModelStore.voiceSid(ctx);
        final List<String> chunks = TtsSentenceChunker.split(text);
        if (chunks.isEmpty()) {
            currentKey = null;
            notifyChanged(key, false);
            return;
        }
        worker = new Thread(() -> runSession(my, key, chunks, sid), "kokoro-speaker");
        worker.start();
    }

    @Override
    public void stop() {
        session.incrementAndGet();
        stopRequested.set(true);
        AudioTrack t = track;
        if (t != null) {
            try {
                t.pause();
                t.flush();
            } catch (Exception ignored) {
            }
        }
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

    private void runSession(int my, String key, List<String> chunks, int sid) {
        AudioTrack at = null;
        try {
            OfflineTts tts = engine.tts();
            int sampleRate = tts.getSampleRate();
            int minBuf = AudioTrack.getMinBufferSize(sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT);
            at = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build())
                    .setBufferSizeInBytes(Math.max(minBuf, sampleRate * 4 * 2))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
            track = at;
            at.play();
            final AudioTrack playing = at;
            final AtomicLong written = new AtomicLong();
            final AtomicBoolean started = new AtomicBoolean();
            synchronized (engine) {
                for (String chunk : chunks) {
                    if (my != session.get() || stopRequested.get()) break;
                    OfflineTtsCallback cb = samples -> {
                        if (my != session.get() || stopRequested.get()) return 0;
                        if (samples.length > 0) {
                            playing.write(samples, 0, samples.length,
                                    AudioTrack.WRITE_BLOCKING);
                            written.addAndGet(samples.length);
                            if (started.compareAndSet(false, true)) {
                                notifyChanged(key, true);
                            }
                        }
                        return 1;
                    };
                    GeneratedAudio audio = tts.generateWithCallback(chunk, sid, 1.0f, cb);
                    if (audio == null) throw new IllegalStateException("合成失败");
                }
            }
            // 等播完再报停（stop/新会话会把 session 推走，循环自然退出）
            while (my == session.get() && !stopRequested.get()
                    && at.getPlaybackHeadPosition() < written.get()) {
                Thread.sleep(50);
            }
        } catch (Exception e) {
            if (my == session.get() && !stopRequested.get()) {
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                        Toast.makeText(ctx, "本地朗读不可用", Toast.LENGTH_SHORT).show());
            }
        } finally {
            if (at != null) {
                try {
                    at.stop();
                } catch (Exception ignored) {
                }
                at.release();
                if (track == at) track = null;
            }
            if (my == session.get()) {
                if (key.equals(currentKey)) currentKey = null;
                notifyChanged(key, false);
            }
        }
    }

    private void notifyChanged(String key, boolean speaking) {
        if (listener != null) listener.onSpeakingChanged(key, speaking);
    }
}
