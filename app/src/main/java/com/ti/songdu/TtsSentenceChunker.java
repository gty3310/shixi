package com.ti.songdu;

import java.util.ArrayList;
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
 */
public final class TtsSentenceChunker {

    public static final int MAX_CHUNK = 60;

    private static final String SENTENCE_END = "。！？；…\n";
    private static final String CLAUSE_END = "，、：";

    private TtsSentenceChunker() {
    }

    public static List<String> split(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            cur.append(c);
            if (SENTENCE_END.indexOf(c) >= 0) {
                emit(out, cur);
            }
        }
        emit(out, cur);
        // 超长段二次切分
        List<String> out2 = new ArrayList<>();
        for (String s : out) splitLong(out2, s);
        return out2;
    }

    private static void emit(List<String> out, StringBuilder cur) {
        String s = cur.toString().trim();
        cur.setLength(0);
        if (!s.isEmpty()) out.add(s);
    }

    private static void splitLong(List<String> out, String s) {
        String rest = s;
        while (rest.length() > MAX_CHUNK) {
            int cut = -1;
            int limit = Math.min(MAX_CHUNK, rest.length());
            for (int i = limit - 1; i >= MAX_CHUNK / 3; i--) {
                if (CLAUSE_END.indexOf(rest.charAt(i)) >= 0) {
                    cut = i + 1;
                    break;
                }
            }
            if (cut < 0) cut = MAX_CHUNK;
            out.add(rest.substring(0, cut).trim());
            rest = rest.substring(cut).trim();
        }
        if (!rest.isEmpty()) out.add(rest);
    }
}
