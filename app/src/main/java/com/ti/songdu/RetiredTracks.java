package com.ti.songdu;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 从列表移掉的曲目存档（纯逻辑，落盘在 Store 的 retired_tracks.json）。
 *
 * 每天的记录在 records.json／chapter_stats.json 里，删书本来就不动它们；
 * 但「此前已读」偏移和自己改过的名字只挂在曲目条目上，条目一删就没了。
 * 这里在移除时把条目抄一份，同一本书（同 id）或同一个音频文件（同 uri）
 * 再加回来时原样接上。它不是遍数账：只搬运曲目条目上原有的字段。
 */
public final class RetiredTracks {

    public static final class Entry {
        public String id, title, sourceName, uri, kind, group;
        public int baseTotal;
        public long durationMs;
    }

    public final List<Entry> entries = new ArrayList<>();

    /** 移除时存档；同 id 只留最新一份 */
    public void retire(Track t) {
        if (t == null || t.id == null) return;
        forget(t.id);
        Entry e = new Entry();
        e.id = t.id;
        e.title = t.title;
        e.sourceName = t.sourceName;
        e.uri = t.uri;
        e.kind = t.kind;
        e.group = t.group;
        e.baseTotal = t.baseTotal;
        e.durationMs = t.durationMs;
        entries.add(e);
    }

    public Entry byId(String id) {
        for (Entry e : entries) if (e.id.equals(id)) return e;
        return null;
    }

    public void forget(String id) {
        for (Iterator<Entry> it = entries.iterator(); it.hasNext(); ) {
            if (it.next().id.equals(id)) it.remove();
        }
    }

    /**
     * 新建的曲目条目接回旧身份，返回应当加进列表的那个条目：
     * 同 id（书库下载的书）→ 接回偏移与名字；
     * 同 uri（自己添加的同一个音频，新 id 是随机的）→ 沿用旧 id，让历史记录接上。
     * 接回后从存档删掉。occupied＝当前列表里已占用的 id，占用中的不接。
     */
    public Track revive(Track fresh, java.util.Set<String> occupied) {
        Entry hit = byId(fresh.id);
        if (hit == null && fresh.uri != null && !fresh.uri.isEmpty()
                && Track.KIND_CONTENT.equals(fresh.kind)) {
            for (Entry e : entries) {
                if (Track.KIND_CONTENT.equals(e.kind) && fresh.uri.equals(e.uri)) hit = e;
            }
        }
        if (hit == null || occupied.contains(hit.id)) return fresh;
        Track t = new Track(hit.id, fresh.uri,
                hit.title != null && !hit.title.isEmpty() ? hit.title : fresh.title,
                fresh.sourceName, fresh.durationMs, 0, hit.baseTotal, fresh.kind);
        t.group = fresh.group;
        t.contentId = fresh.contentId;
        entries.remove(hit);
        return t;
    }

    public String encode() {
        JSONArray arr = new JSONArray();
        try {
            for (Entry e : entries) {
                JSONObject o = new JSONObject();
                o.put("id", e.id);
                o.put("title", e.title);
                o.put("src", e.sourceName);
                o.put("uri", e.uri);
                o.put("kind", e.kind);
                if (e.group != null) o.put("group", e.group);
                o.put("base", e.baseTotal);
                o.put("dur", e.durationMs);
                arr.put(o);
            }
        } catch (Exception ignored) {
        }
        return arr.toString();
    }

    public static RetiredTracks decode(String json) {
        RetiredTracks r = new RetiredTracks();
        if (json == null || json.isEmpty()) return r;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null || o.optString("id", "").isEmpty()) continue;
                Entry e = new Entry();
                e.id = o.optString("id");
                e.title = o.optString("title", "");
                e.sourceName = o.optString("src", "");
                e.uri = o.optString("uri", "");
                e.kind = o.optString("kind", Track.KIND_CONTENT);
                e.group = o.has("group") ? o.optString("group") : null;
                e.baseTotal = o.optInt("base", 0);
                e.durationMs = o.optLong("dur", 0);
                r.entries.add(e);
            }
        } catch (Exception ignored) {
        }
        return r;
    }
}
