package com.ti.songdu;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 「问 AI」解读结果的本地缓存（files/explain_cache.json）。
 * 键见 Explain.cacheKey（书＋段＋快捷项＋问题）；值是和云端响应同形的 JSON。
 * 只是缓存：丢了就重新联网查，不影响任何统计与笔记；最多留 MAX 条，按最近使用淘汰。
 */
public final class ExplainCache {

    public static final int MAX = 120;

    private final File file;
    /** accessOrder=true：get 也算一次使用，最久没用的在最前 */
    private final LinkedHashMap<String, String> map = new LinkedHashMap<>(16, 0.75f, true);

    private static ExplainCache instance;

    public static synchronized ExplainCache get(Context ctx) {
        if (instance == null) instance = new ExplainCache(new File(ctx.getFilesDir(), "explain_cache.json"));
        return instance;
    }

    /** 直接指定落盘文件（桌面 harness 用） */
    ExplainCache(File file) {
        this.file = file;
        load();
    }

    /** 取缓存的解读；没有或坏了返回 null（坏的顺手删掉） */
    public synchronized Explain.Result lookup(String key) {
        String json = map.get(key);
        if (json == null) return null;
        Explain.Result r = Explain.parseResponse(json);
        if (r == null) {
            map.remove(key);
            save();
        }
        return r;
    }

    public synchronized void put(String key, Explain.Result r) {
        String json = Explain.toJson(r);
        if (json == null) return;
        map.put(key, json);
        Iterator<Map.Entry<String, String>> itr = map.entrySet().iterator();
        while (map.size() > MAX && itr.hasNext()) {
            itr.next();
            itr.remove();
        }
        save();
    }

    public synchronized int size() {
        return map.size();
    }

    private void load() {
        if (!file.exists()) return;
        try {
            byte[] buf = new byte[(int) file.length()];
            FileInputStream in = new FileInputStream(file);
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n < 0) break;
                off += n;
            }
            in.close();
            JSONArray arr = new JSONObject(new String(buf, 0, off, StandardCharsets.UTF_8))
                    .optJSONArray("entries");
            if (arr == null) return;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String k = o.optString("key", ""), v = o.optString("value", "");
                if (!k.isEmpty() && !v.isEmpty()) map.put(k, v);
            }
        } catch (Exception ignored) {
            map.clear();
        }
    }

    private void save() {
        try {
            JSONArray arr = new JSONArray();
            for (Map.Entry<String, String> e : map.entrySet()) {
                JSONObject o = new JSONObject();
                o.put("key", e.getKey());
                o.put("value", e.getValue());
                arr.put(o);
            }
            JSONObject root = new JSONObject();
            root.put("entries", arr);
            byte[] bytes = root.toString().getBytes(StandardCharsets.UTF_8);
            File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            out.write(bytes);
            out.close();
            if (!tmp.renameTo(file)) {
                FileOutputStream out2 = new FileOutputStream(file);
                out2.write(bytes);
                out2.close();
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (Exception ignored) {
        }
    }
}
