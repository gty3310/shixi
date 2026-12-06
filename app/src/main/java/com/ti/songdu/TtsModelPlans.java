package com.ti.songdu;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 本地语音（Kokoro）模型下载计划构建（纯逻辑，无 Android 依赖）：
 * {@link TtsModelStore} 与桌面 harness（tools/tts_harness）共用同一份
 * 实现，禁止在 harness 里另写一份枚举逻辑冒充 App 逻辑。
 *
 * 与识读 {@code ModelPlans} 同构：清单 model-manifest.json 的 kokoro 段
 * 逐件与内置校验值（size＋md5）核对，对不上整单拒绝；先读 delivery 判
 * 定整件/分片——分片文件逐片校验 path 全部命中 git trees 索引、片大小
 * 合计＝内置整件大小；整件文件才查整文件 sha（v1.20.4 识读侧踩过的
 * 顺序坑，口径照抄）。zip 条目（espeak-ng-data.zip／dict.zip）多一个
 * extractTo：下载落盘后由 TtsModelStore 解压到该子目录。
 */
public final class TtsModelPlans {

    private TtsModelPlans() {
    }

    /** 与 TtsModelStore.ModelFile 同构的最小校验三元组（＋解压目标） */
    public static final class Spec {
        public final String name;
        public final long size;
        public final String md5;
        /** 非 null＝该文件是 zip 包，落盘后解压到 dir 下的同名子目录 */
        public final String extractTo;

        public Spec(String name, long size, String md5, String extractTo) {
            this.name = name;
            this.size = size;
            this.md5 = md5;
            this.extractTo = extractTo;
        }
    }

    public static final class Plan {
        public Spec f;
        public String repoPath;
        public String sha; // 整文件 git blob sha；分片文件为 null（逐片查 shaByPath）
        public Map<String, String> shaByPath;
        public JSONArray parts; // null＝整文件
    }

    /**
     * kokoro 段计划：readyNames 里的文件跳过（zip 条目的「就绪」由调用方
     * 按解压标记折算成本名是否 ready，与普通文件同口径处理）。
     */
    public static List<Plan> kokoroPlans(Spec[] files, Set<String> readyNames,
                                         JSONObject manifest,
                                         Map<String, String> shaByPath) throws Exception {
        JSONObject sec = manifest.optJSONObject("kokoro");
        if (sec == null) throw new IllegalStateException("模型清单缺少本地语音条目");
        Map<String, JSONObject> byName = new HashMap<>();
        JSONArray arr = sec.getJSONArray("files");
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            byName.put(o.getString("name"), o);
        }
        List<Plan> out = new ArrayList<>();
        for (Spec f : files) {
            if (readyNames.contains(f.name)) continue;
            JSONObject fe = byName.get(f.name);
            if (fe == null || fe.getLong("size") != f.size
                    || !f.md5.equalsIgnoreCase(fe.optString("md5", ""))) {
                throw new IllegalStateException("模型清单与内置校验值不一致：" + f.name);
            }
            String extract = fe.optString("extract_to", "");
            if (f.extractTo == null ? !extract.isEmpty()
                    : !f.extractTo.equals(extract)) {
                throw new IllegalStateException("模型清单与内置校验值不一致（解压目标）：" + f.name);
            }
            out.add(buildPlan(f, fe.getString("repo_path"),
                    fe.optJSONObject("delivery"), shaByPath));
        }
        return out;
    }

    private static Plan buildPlan(Spec f, String repoPath, JSONObject delivery,
                                  Map<String, String> shaByPath) throws Exception {
        Plan p = new Plan();
        p.f = f;
        p.repoPath = repoPath;
        p.shaByPath = shaByPath;
        if (delivery != null
                && "split_parts_contents_api".equals(delivery.optString("method"))) {
            JSONArray parts = delivery.getJSONArray("parts");
            long sum = 0;
            for (int i = 0; i < parts.length(); i++) {
                JSONObject part = parts.getJSONObject(i);
                String partPath = part.getString("path");
                if (shaByPath.get(partPath) == null) {
                    throw new IllegalStateException("仓内找不到分片：" + partPath);
                }
                sum += part.getLong("size");
            }
            if (sum != f.size) {
                throw new IllegalStateException(
                        "模型清单与内置校验值不一致（分片大小合计）：" + f.name);
            }
            p.parts = parts;
        } else {
            p.sha = shaByPath.get(repoPath);
            if (p.sha == null) {
                throw new IllegalStateException("仓内找不到文件：" + repoPath);
            }
        }
        return p;
    }
}
