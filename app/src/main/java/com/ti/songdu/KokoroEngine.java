package com.ti.songdu;

import android.content.Context;

import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/**
 * Kokoro 引擎单例（v1.45.0）：OfflineTts 的创建是重活（加载 114MB 模型），
 * 全 App 只建一份——聊天面板的 {@link KokoroSpeaker} 与设置页试听共用；
 * 模型被删除时经 {@link #releaseShared()} 释放，避免删完还握着旧句柄。
 *
 * 配置路径一律经 {@link KokoroConfigPlan} 组装（纯逻辑、harness 已验），
 * 本类只负责把路径填进 vendored sherpa-onnx 的 Config 并持有原生对象。
 * generate 同步在本实例上：同一时刻只允许一条合成在跑（面板与设置页
 * 不会同时活跃，串行化防原生层并发未验的风险）。
 */
public final class KokoroEngine {

    private static KokoroEngine shared;

    private final Context ctx;
    private OfflineTts tts;

    private KokoroEngine(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    public static synchronized KokoroEngine shared(Context ctx) {
        if (shared == null) shared = new KokoroEngine(ctx);
        return shared;
    }

    public static synchronized void releaseShared() {
        if (shared != null) {
            shared.release();
            shared = null;
        }
    }

    public synchronized void release() {
        if (tts != null) {
            tts.release();
            tts = null;
        }
    }

    /** 模型文件是否齐备（不触发引擎创建） */
    public boolean modelReady() {
        Map<String, Long> sizes = new HashMap<>();
        for (TtsModelStore.ModelFile f : TtsModelStore.FILES) {
            if (f.extractTo == null) sizes.put(f.name, f.size);
        }
        return KokoroConfigPlan.filesReady(TtsModelStore.dir(ctx), sizes);
    }

    /**
     * 取引擎（未建则建，阻塞——请在后台线程调用）。模型不齐或原生创建
     * 失败抛异常，调用方据此走失败口径，不许假装在播。
     */
    public synchronized OfflineTts tts() {
        if (tts == null) {
            if (!modelReady()) throw new IllegalStateException("本地语音模型未下载完整");
            File dir = TtsModelStore.dir(ctx);
            OfflineTtsKokoroModelConfig kokoro = OfflineTtsKokoroModelConfig.builder()
                    .setModel(KokoroConfigPlan.model(dir).getAbsolutePath())
                    .setVoices(KokoroConfigPlan.voices(dir).getAbsolutePath())
                    .setTokens(KokoroConfigPlan.tokens(dir).getAbsolutePath())
                    .setLexicon(KokoroConfigPlan.lexicon(dir))
                    .setDataDir(KokoroConfigPlan.espeakDir(dir).getAbsolutePath())
                    .setDictDir(KokoroConfigPlan.dictDir(dir).getAbsolutePath())
                    .build();
            OfflineTtsModelConfig model = OfflineTtsModelConfig.builder()
                    .setKokoro(kokoro)
                    .setNumThreads(Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)))
                    .setProvider("cpu")
                    .build();
            OfflineTtsConfig config = OfflineTtsConfig.builder()
                    .setModel(model)
                    .setRuleFsts(KokoroConfigPlan.ruleFsts(dir))
                    .build();
            tts = new OfflineTts(config);
        }
        return tts;
    }

    public int sampleRate() {
        return tts().getSampleRate();
    }
}
