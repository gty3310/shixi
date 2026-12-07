package com.ti.songdu;

import java.util.List;

/**
 * 朗读文本分句（纯逻辑）：Kokoro 合成按句进行——整段长回复若一次喂给
 * 模型，要等全段合成完才出声；按句切分后逐句合成逐句播，第一句很快
 * 就能出声，后面的边播边合成。
 *
 * 切分口径：先按句末标点（。！？；…及换行）断句；单句仍超长（>
 * {@link #MAX_CHUNK} 字）时再按逗号类标点（，、：）切；最后的超长残段
 * 按字数硬切。纯空白段丢弃。切分只影响合成批次，不改朗读内容（标点
 * 保留在段尾，模型靠它定语气停顿）。
 * 导入阅读器起分句实现收为一处：{@link DocSentenceSplitter}，本类只定合成批次上限。
 */
public final class TtsSentenceChunker {

    public static final int MAX_CHUNK = 60;

    private TtsSentenceChunker() {
    }

    /** 实现收在 DocSentenceSplitter（导入分句与合成分块共用一处，只差上限） */
    public static List<String> split(String text) {
        return DocSentenceSplitter.split(text, MAX_CHUNK);
    }
}
