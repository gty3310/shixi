package com.ti.songdu;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 「复制群消息」里带哪些记录（纯逻辑，无 Android 依赖）。
 *
 * 候选＝列表里现有的书和音频，加上已经移掉、但手机里还有记录的。移掉的从两处认：
 * 移除时的存档（{@link RetiredTracks}），以及更早删掉、只在 records.json 里留着
 * id 和标题的；分章账上有数但列表里没有的经典也算。导入的文档跟自加音频同类。默认：现有的都带；移掉的经典照带；移掉的自加音频不带。
 * 用户在设置页点过的按他点的来；「带上我自己添加的」关掉时，自加的一律不带。
 */
public final class CopyScope {

    public static final class Item {
        /** 选择记在这个键上：分组书 "group:论语"，单条 "track:<id>" */
        public String key;
        public String label;
        public boolean removed;
        public boolean personal;
        /** 这一行背后的曲目（分组书是各篇） */
        public final List<Track> tracks = new ArrayList<>();

        public boolean included(Map<String, Boolean> choices, boolean withPersonal) {
            if (personal && !withPersonal) return false;
            Boolean c = choices.get(key);
            return c != null ? c : !(removed && personal);
        }
    }

    /** 经典书（内置或书库下载）；其余算用户自己添加的 */
    public static boolean isClassic(String id, String uri) {
        if (id == null) return false;
        return id.equals("preset-daxue-full") || id.equals("preset-zhongyong-full")
                || id.startsWith("preset-lunyu-") || id.startsWith("store-")
                || (uri != null && uri.contains("/books/"));
    }

    public static String keyOf(Track t) {
        return t.group != null ? "group:" + t.group : "track:" + t.id;
    }

    /**
     * @param present 当前列表（顺序即首页顺序）
     * @param records records.json 的内容（只读）
     * @param extra     列表之外、仍算「在」的行（导入的文档）
     * @param extraGone 列表之外、别处账上有数的行（分章账上的经典、删掉的文档）
     * 返回顺序：现有的按列表顺序，移掉的经典接在经典后面，移掉的自加音频排最后。
     */
    public static List<Item> items(List<Track> present, RetiredTracks retired, JSONObject records) {
        return items(present, retired, records, new ArrayList<>(), new ArrayList<>());
    }

    public static List<Item> items(List<Track> present, RetiredTracks retired, JSONObject records,
                                   List<Track> extra, List<Track> extraGone) {
        Map<String, Item> byKey = new LinkedHashMap<>();
        Set<String> presentIds = new java.util.HashSet<>();
        for (Track t : present) {
            presentIds.add(t.id);
            add(byKey, t, false);
        }

        for (Track t : extra) {
            if (presentIds.add(t.id)) add(byKey, t, false);
        }

        Map<String, Track> gone = new LinkedHashMap<>();
        for (RetiredTracks.Entry e : retired.entries) {
            if (presentIds.contains(e.id)) continue;
            Track t = new Track(e.id, e.uri, e.title, e.sourceName, e.durationMs, 0,
                    e.baseTotal, e.kind);
            t.group = e.group;
            gone.put(e.id, t);
        }
        // 存档功能之前删掉的：只能从记录里认回 id 与最后一次的标题
        TreeSet<String> days = new TreeSet<>();
        for (Iterator<String> it = records.keys(); it.hasNext(); ) days.add(it.next());
        Map<String, String> orphanTitles = new LinkedHashMap<>();
        for (String day : days) {
            JSONObject d = records.optJSONObject(day);
            if (d == null) continue;
            for (Iterator<String> it = d.keys(); it.hasNext(); ) {
                String id = it.next();
                if (presentIds.contains(id) || gone.containsKey(id)) continue;
                JSONObject e = d.optJSONObject(id);
                if (e != null) orphanTitles.put(id, e.optString("title", id));
            }
        }
        for (Map.Entry<String, String> o : orphanTitles.entrySet()) {
            Track t = new Track(o.getKey(), "", o.getValue(), o.getValue(), 0, 0, 0,
                    Track.KIND_FILE);
            if (o.getKey().startsWith("preset-lunyu-")) t.group = "论语";
            gone.put(t.id, t);
        }

        Set<String> counted = new java.util.HashSet<>();
        for (Track t : extraGone) {
            if (presentIds.contains(t.id)) continue;
            counted.add(t.id);
            if (!gone.containsKey(t.id)) gone.put(t.id, t);
        }

        List<Track> goneList = new ArrayList<>(gone.values());
        goneList.sort((a, b) -> a.id.compareTo(b.id));
        for (Track t : goneList) {
            if (t.baseTotal <= 0 && !counted.contains(t.id) && !hasRecord(records, t.id)) continue;
            add(byKey, t, true);
        }

        List<Item> shown = new ArrayList<>();
        List<Item> goneClassics = new ArrayList<>();
        List<Item> gonePersonal = new ArrayList<>();
        for (Item it : byKey.values()) {
            if (!it.removed) shown.add(it);
            else if (it.personal) gonePersonal.add(it);
            else goneClassics.add(it);
        }
        int at = 0;
        for (int i = 0; i < shown.size(); i++) if (!shown.get(i).personal) at = i + 1;
        shown.addAll(at, goneClassics);
        shown.addAll(gonePersonal);
        return shown;
    }

    /** 生成群消息用的曲目序列：只留勾上的行 */
    public static List<Track> selected(List<Item> items, Map<String, Boolean> choices,
                                       boolean withPersonal) {
        List<Track> out = new ArrayList<>();
        for (Item it : items) {
            if (it.included(choices, withPersonal)) out.addAll(it.tracks);
        }
        return out;
    }

    private static void add(Map<String, Item> byKey, Track t, boolean removed) {
        String key = keyOf(t);
        Item item = byKey.get(key);
        if (item == null) {
            item = new Item();
            item.key = key;
            item.label = t.group != null ? "《" + t.group + "》"
                    : t.title.startsWith("《") ? t.title : "《" + t.title + "》";
            item.removed = removed;
            item.personal = !isClassic(t.id, t.uri);
            byKey.put(key, item);
        }
        if (removed && !item.removed) {
            // 分组书里只删了几篇：按篇序插回原组
            int at = 0;
            while (at < item.tracks.size() && item.tracks.get(at).id.compareTo(t.id) < 0) at++;
            item.tracks.add(at, t);
        } else {
            item.tracks.add(t);
        }
    }

    private static boolean hasRecord(JSONObject records, String id) {
        for (Iterator<String> it = records.keys(); it.hasNext(); ) {
            JSONObject d = records.optJSONObject(it.next());
            if (d == null) continue;
            JSONObject e = d.optJSONObject(id);
            if (e != null && e.optInt("count", 0) > 0) return true;
        }
        return false;
    }

    private CopyScope() {
    }
}
