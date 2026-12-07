package com.ti.songdu;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * 导入文本文件的编码识别与解码（纯逻辑、无 Android 依赖，桌面 harness 直驱）。
 * 导入阅读器设计定稿 §3.7：
 *  1. 有 BOM 按 BOM（UTF-8 / UTF-16LE / UTF-16BE）；
 *  2. 无 BOM 先试 UTF-8 严格解码（遇非法字节报错，不替换）；
 *  3. UTF-8 不成立，再试 GB18030（GBK 超集）与 Big5（台湾繁体书）。这两种几乎
 *     什么字节都能「解码成功」，严格解码区分不开，必须靠**常用字频**判别：解出的
 *     汉字里常用字（简繁两套常用字表）占比高的那个胜出；两者都低于门槛则判为
 *     「编码无法识别」，请用户转存 UTF-8 再导，不猜、不产出乱码书。
 * 解码结果统一换行为 \n、去掉 BOM。
 */
public final class DocText {

    public static final class Decoded {
        public final String text;
        public final String charset; // UTF-8 / UTF-16LE / UTF-16BE / GB18030 / Big5
        Decoded(String text, String charset) { this.text = text; this.charset = charset; }
    }

    /** 常用字占比门槛：低于此值视为乱码 */
    static final double MIN_COMMON_RATIO = 0.30;
    /** 参与判别的汉字样本上限（够判别即可，不必扫全书） */
    private static final int SAMPLE_HAN = 4000;

    /** 常用字（简体约 480 个高频字＋其繁体异形；文言高频虚词一并在内） */
    private static final String COMMON =
            "的一是不了人我在有他这中大来上国个到说们为子和你地出道也时年得就那要下以生会自着去之过家学对可她里后小么心多天而能好都然没日于起还发成事只作当想看文无开手十用主行方又如前所本见经头面公同三已老从动两长知民样现分将外但身些与高意进把法此实回二理美点月明其种声全工己话儿者向情部正名定女问力机给等几很业最间新什打便位因重被走电四第门相次东政海口使教西再平真听世气信北少关并内加化由却代军产入先山五太水万市眼体别处总才场师书比住员九笑性通目华报立马命张活难神数件安表原车白应路期叫死常提感金何更反合放做系计或司利受光王果亲界及今京务制解各任至清物台象记边共风战干接它许八特觉望直服毛林题建南度统色字请交爱让认算论百吃义科怎元社术结六功指思非流每青管夫连远资队跟带花快条院变联言权往展该领传近留红治决周保达办运武半候七必城父强步完革深区即求品士转量空甚众技轻程告江语英基派满式李息写呢识极令黄德收脸钱党倒未持取设始版双历越史商千片容研像找友孩站广改议形委早房音火际则首单据导影失拿网香似斯专石若兵弟谁校读志飞观争究包组造落视济喜离虽坏兴切团曰君乎矣焉哉亦善仁礼智孝圣贤"
            + "並來個們傳兒內兩別則動務區卻員問單國團報場壞學實寫將專對導師帶幹幾廣張強後從愛應戰據數於時書會東條業極樣機權歷氣決沒滿濟無爭爲為現產當發禮種紅組結給統經網總義聖聯聲聽臉臺與興華萬處衆眾術裏裡見視親覺觀計記設許話該認語說誰請論識議讀變讓資賢車軍輕轉辦這連進運過達遠還邊錢長門開間關隊際雖雙離難電領頭題風飛馬體麼黃點黨";

    private DocText() {}

    /** @return 解码结果；编码无法识别返回 null */
    public static Decoded decode(byte[] b) {
        if (b == null) return null;
        if (b.length >= 3 && (b[0] & 0xFF) == 0xEF && (b[1] & 0xFF) == 0xBB && (b[2] & 0xFF) == 0xBF) {
            return done(new String(b, 3, b.length - 3, StandardCharsets.UTF_8), "UTF-8");
        }
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xFE) {
            return done(new String(b, 2, b.length - 2, StandardCharsets.UTF_16LE), "UTF-16LE");
        }
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFE && (b[1] & 0xFF) == 0xFF) {
            return done(new String(b, 2, b.length - 2, StandardCharsets.UTF_16BE), "UTF-16BE");
        }
        String u8 = strict(b, StandardCharsets.UTF_8);
        if (u8 != null) return done(u8, "UTF-8");
        String gb = strict(b, charset("GB18030"));
        String big5 = strict(b, charset("Big5"));
        double rGb = commonRatio(gb), rBig5 = commonRatio(big5);
        if (rGb < MIN_COMMON_RATIO && rBig5 < MIN_COMMON_RATIO) return null;
        return rGb >= rBig5 ? done(gb, "GB18030") : done(big5, "Big5");
    }

    /** 解出的汉字中常用字的占比（取样前 SAMPLE_HAN 个汉字）；无汉字或 null 为 0 */
    static double commonRatio(String s) {
        if (s == null) return 0;
        int han = 0, common = 0;
        for (int i = 0; i < s.length() && han < SAMPLE_HAN; ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.UnicodeScript.of(cp) != Character.UnicodeScript.HAN) continue;
            han++;
            if (cp < 0x10000 && COMMON.indexOf((char) cp) >= 0) common++;
        }
        return han == 0 ? 0 : (double) common / han;
    }

    private static Decoded done(String s, String cs) {
        if (!s.isEmpty() && s.charAt(0) == '﻿') s = s.substring(1);
        return new Decoded(s.replace("\r\n", "\n").replace('\r', '\n'), cs);
    }

    private static String strict(byte[] b, Charset cs) {
        if (cs == null) return null;
        CharsetDecoder d = cs.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            return d.decode(ByteBuffer.wrap(b)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    private static Charset charset(String name) {
        try { return Charset.forName(name); } catch (Exception e) { return null; }
    }
}
