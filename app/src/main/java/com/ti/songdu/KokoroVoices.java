package com.ti.songdu;

/**
 * Kokoro 多语版（kokoro-int8-multi-lang-v1_1）音色表（纯逻辑，无 Android
 * 依赖，桌面 harness 可直驱）。
 *
 * sid 分段（sherpa-onnx 官方文档该模型页的 sid→name 对照表，2026-12-06
 * 核对）：0–2 英文（af_maple／af_sol／bf_vale，读中文不行，不进选择
 * 列表）、3–57 中文女声 zf_*（55 个）、58–102 中文男声 zm_*（45 个）。
 * 混读必须选中文音色：英文单词由中文音色读（带口音但可懂），英文音色
 * 读中文则不行——故选择列表只含 3–102 的中文音色。
 *
 * 默认音色 sid 57（zf_099）：父级选型调研（2026-12-06）试听定版候选之
 * 一（与 zm_061 并列的两个终选候选中的女声）。仅为初始默认，设置里可
 * 换；默认是否合用户口味待其真机试听后定。
 */
public final class KokoroVoices {

    public static final int FIRST_ZH_SID = 3;
    public static final int LAST_FEMALE_SID = 57;
    public static final int LAST_ZH_SID = 102;
    public static final int DEFAULT_SID = 57; // zf_099

    private static final String[] FEMALE = {
            "zf_001", "zf_002", "zf_003", "zf_004", "zf_005", "zf_006", "zf_007",
            "zf_008", "zf_017", "zf_018", "zf_019", "zf_021", "zf_022", "zf_023",
            "zf_024", "zf_026", "zf_027", "zf_028", "zf_032", "zf_036", "zf_038",
            "zf_039", "zf_040", "zf_042", "zf_043", "zf_044", "zf_046", "zf_047",
            "zf_048", "zf_049", "zf_051", "zf_059", "zf_060", "zf_067", "zf_070",
            "zf_071", "zf_072", "zf_073", "zf_074", "zf_075", "zf_076", "zf_077",
            "zf_078", "zf_079", "zf_083", "zf_084", "zf_085", "zf_086", "zf_087",
            "zf_088", "zf_090", "zf_092", "zf_093", "zf_094", "zf_099",
    };

    private static final String[] MALE = {
            "zm_009", "zm_010", "zm_011", "zm_012", "zm_013", "zm_014", "zm_015",
            "zm_016", "zm_020", "zm_025", "zm_029", "zm_030", "zm_031", "zm_033",
            "zm_034", "zm_035", "zm_037", "zm_041", "zm_045", "zm_050", "zm_052",
            "zm_053", "zm_054", "zm_055", "zm_056", "zm_057", "zm_058", "zm_061",
            "zm_062", "zm_063", "zm_064", "zm_065", "zm_066", "zm_068", "zm_069",
            "zm_080", "zm_081", "zm_082", "zm_089", "zm_091", "zm_095", "zm_096",
            "zm_097", "zm_098", "zm_100",
    };

    private KokoroVoices() {
    }

    public static boolean isChineseSid(int sid) {
        return sid >= FIRST_ZH_SID && sid <= LAST_ZH_SID;
    }

    public static boolean isFemaleSid(int sid) {
        return sid >= FIRST_ZH_SID && sid <= LAST_FEMALE_SID;
    }

    /** sid → 官方音色名；非中文 sid 返回 null */
    public static String nameForSid(int sid) {
        if (sid >= FIRST_ZH_SID && sid <= LAST_FEMALE_SID) return FEMALE[sid - FIRST_ZH_SID];
        if (sid > LAST_FEMALE_SID && sid <= LAST_ZH_SID) return MALE[sid - LAST_FEMALE_SID - 1];
        return null;
    }

    /** 全部中文音色 sid（女声在前、各自按 sid 升序），供设置页列表用 */
    public static int[] chineseSids() {
        int[] out = new int[LAST_ZH_SID - FIRST_ZH_SID + 1];
        for (int i = 0; i < out.length; i++) out[i] = FIRST_ZH_SID + i;
        return out;
    }

    /** 设置页显示名：「女声 12 · zf_023」式（序号为该性别内的第几个） */
    public static String displayLabel(int sid) {
        String name = nameForSid(sid);
        if (name == null) return "音色 " + sid;
        if (isFemaleSid(sid)) return "女声 " + (sid - FIRST_ZH_SID + 1) + " · " + name;
        return "男声 " + (sid - LAST_FEMALE_SID) + " · " + name;
    }
}
