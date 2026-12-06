package com.ti.songdu;

import java.io.File;

/**
 * Kokoro 引擎配置组装（纯逻辑，仅 java.io）：给定模型目录，算出
 * OfflineTts Kokoro 配置的全部路径并校验文件齐备。Android 侧
 * {@code KokoroEngine} 按本类的结果填 vendored sherpa-onnx 的
 * OfflineTtsKokoroModelConfig；桌面 harness 以同一份实现对着真实包
 * 布局做自检（JNI 冒烟的纯 JVM 部分：路径存在性与大小口径）。
 *
 * 配置口径（sherpa-onnx 官方该模型示例＋父级调研实测配置）：
 * lexicon 取 us-en＋zh 两份（英文生词靠 espeak 拼读兜底，故 dataDir
 * 指向 espeak-ng-data；中文分词词典 dictDir 指向 dict）；ruleFsts 为
 * 包内三份中文规则（日期/数字/电话）。
 */
public final class KokoroConfigPlan {

    public static final String MODEL_FILE = "model.int8.onnx";
    public static final String VOICES_FILE = "voices.bin";
    public static final String TOKENS_FILE = "tokens.txt";
    public static final String LEXICON_US = "lexicon-us-en.txt";
    public static final String LEXICON_ZH = "lexicon-zh.txt";
    public static final String ESPEAK_DIR = "espeak-ng-data";
    public static final String DICT_DIR = "dict";
    public static final String[] RULE_FSTS = {"date-zh.fst", "number-zh.fst", "phone-zh.fst"};

    /** 解压完成标记：这两个文件存在才算 espeak/dict 两包真解开了 */
    public static final String ESPEAK_MARKER = "phondata";
    public static final String DICT_MARKER = "jieba.dict.utf8";

    private KokoroConfigPlan() {
    }

    public static File model(File dir) {
        return new File(dir, MODEL_FILE);
    }

    public static File voices(File dir) {
        return new File(dir, VOICES_FILE);
    }

    public static File tokens(File dir) {
        return new File(dir, TOKENS_FILE);
    }

    /** lexicon 配置串：两份词典的绝对路径以逗号连接（sherpa 口径） */
    public static String lexicon(File dir) {
        return new File(dir, LEXICON_US).getAbsolutePath() + ","
                + new File(dir, LEXICON_ZH).getAbsolutePath();
    }

    public static File espeakDir(File dir) {
        return new File(dir, ESPEAK_DIR);
    }

    public static File dictDir(File dir) {
        return new File(dir, DICT_DIR);
    }

    /** ruleFsts 配置串：三份规则文件的绝对路径以逗号连接 */
    public static String ruleFsts(File dir) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < RULE_FSTS.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(new File(dir, RULE_FSTS[i]).getAbsolutePath());
        }
        return sb.toString();
    }

    /** espeak-ng-data 是否已解压就位 */
    public static boolean espeakReady(File dir) {
        return new File(espeakDir(dir), ESPEAK_MARKER).isFile();
    }

    /** jieba 词典是否已解压就位 */
    public static boolean dictReady(File dir) {
        return new File(dictDir(dir), DICT_MARKER).isFile();
    }

    /**
     * 引擎可创建的最低文件集是否齐备：主文件按期望大小核（大小表由
     * 调用方从 TtsModelStore.FILES 折算传入，本类不复制一份校验值）。
     */
    public static boolean filesReady(File dir, java.util.Map<String, Long> expectedSizes) {
        for (java.util.Map.Entry<String, Long> e : expectedSizes.entrySet()) {
            File f = new File(dir, e.getKey());
            if (!f.isFile() || f.length() != e.getValue()) return false;
        }
        return espeakReady(dir) && dictReady(dir);
    }
}
