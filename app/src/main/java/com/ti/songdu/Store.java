package com.ti.songdu;

import android.content.Context;
import android.media.MediaMetadataRetriever;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 全部数据用 JSON 文件存内部存储：
 *  tracks.json  —— 曲目列表（顺序即数组顺序）
 *                   v1.2 起每项多三个字段：src（来源文件名）、base（此前已读遍数偏移）
 *                   v1.3 起多 kind 字段：content（content:// URI，缺省值）/ file（内部存储文件，
 *                   uri 字段存绝对路径，供预置完整版音频用）。v1.2 及更早文件无这些字段，
 *                   读取时 optXxx 兜底自动迁移，不丢数据
 *  retired_tracks.json —— 移掉的曲目条目存档（偏移、改过的名字），同书再加回时接上
 *  （大学、中庸、论语的遍数以分章账 chapter_stats.json 为准，见 Classics）
 *  records.json —— { "yyyy-MM-dd": { trackId: {"title":..,"dur":..,"count":..} } }
 *                   记录按 trackId 关联，与显示名称无关，改名不影响历史
 *  settings.json—— {"speed":1.0, "copyDate":true, "copyPeriods":["today","week","month","total"],
 *                   "presetsDone":true（v1.3 预置音频已释放标记，只释放一次）}
 *                   v1.5 起多 group 字段（曲目分组，如论语二十篇同属一组）与
 *                   settings 的 presetsInstalled 数组（已安装过的预置 id 集合，增量补装用）；
 *                   v1.8.3 起多 presetsAudioVersion（预置音频已随应用刷新到的 versionCode）
 */
public class Store {
    private final Context ctx;
    public final List<Track> tracks = new ArrayList<>();
    public JSONObject records = new JSONObject();
    private RetiredTracks retired = new RetiredTracks();
    /** 复制群消息：设置页勾过的行（键见 CopyScope）；没勾过的走默认 */
    public final java.util.Map<String, Boolean> copyChoices = new java.util.LinkedHashMap<>();
    /** 复制群消息：是否带上用户自己添加的音频与导入的文档 */
    public boolean copyPersonal = true;
    /** 经典书的旧曲目账是否已并入分章账（只做一次，见 PassCounter.mergeClassicHistory） */
    public boolean classicHistoryMerged = false;
    public float speed = 1.0f;
    /** v1.33.0 自定义倍速字段；v1.50.0 一把杆后口径更新：customSpeed 仅为
     *  旧 settings.json 兼容保留（不再写入新义，面板已无「回到上次自定义值」）；
     *  speedCustom＝当前 speed 是否不在刻度上（自由值），由 SpeedPanelView
     *  在每次定版时按 SpeedControl.isTickValue 落位 */
    public float customSpeed = 0f;
    public boolean speedCustom = false;

    // ---------- 复制进度设置 ----------
    /** 时段键的固定顺序与中文标签（复制文本、设置页共用） */
    public static final String[] PERIOD_KEYS = {
            "today", "yesterday", "week", "lastweek", "month", "lastmonth", "year", "total"};
    public static final String[] PERIOD_LABELS = {
            "今日", "昨日", "本周", "上周", "本月", "上月", "本年", "总计"};
    public boolean copyIncludeDate = true;
    /** v1.5：复制群消息的自定义标题句（复制文本第一行；trim 后为空则不加）。三个全角下划线是姓名占位 */
    public String copyTitle = "＿＿＿读经的记录";
    /** v1.5：打卡天数——锚点值与锚点日期（yyyy-MM-dd）。手动设置语义＝「以今天为准，
     *  打卡天数就是这个数」；有效天数显示时现算（见 effectiveCheckinDays），不逐日写回。
     *  checkinAnchor 为空＝从未设置过，有效天数恒为 0 */
    public int checkinCount = 0;
    public String checkinAnchor = "";
    /** v1.5：是否在日期行后拼「-打卡第X天」后缀（设置页开关，默认开；仍需日期行开且有效天数 > 0） */
    public boolean checkinShow = true;
    public final java.util.Set<String> copyPeriods = new java.util.LinkedHashSet<>();
    /** v1.3：预置完整版音频是否已释放到内部存储并建过曲目（只允许做一次，见 installPresetsIfNeeded） */
    public boolean presetsDone = false;
    /** v1.5：已安装过的预置曲目 id 集合（持久化在 settings.json）。增量补装只看这个集合：
     *  某 id 一旦装过就永不再装，用户移除后不会被加回；老用户从 v1.3/v1.4 升级时
     *  集合为空但 presetsDone=true，则把大学/中庸两个 id 视为已装、只补论语二十篇 */
    public final java.util.List<String> presetsInstalled = new ArrayList<>();
    /** v1.8.3：预置音频已随应用版本刷新到的 versionCode（持久化在 settings.json 的
     *  presetsAudioVersion，旧文件无此键时默认 0）。覆盖安装只换 APK 本体、内部存储原样
     *  保留，旧版释放到 files/presets/ 的音频不会被新 APK 的资源自动覆盖，故启动时若
     *  此值小于当前 versionCode，要把已有预置曲目的音频强制重新释放一遍
     *  （见 refreshPresetAudioIfUpgraded） */
    public int presetsAudioVersion = 0;
    /** v1.14.0：老用户的中庸/论语预置副本是否已原地转为「已下载的书」（只做一次，
     *  持久化在 settings.json 的 bookstoreMigrated；见 migrateBookstoreIfNeeded） */
    public boolean bookstoreMigrated = false;

    public Store(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        load();
    }

    private static Store instance;

    public static synchronized Store get(Context ctx) {
        if (instance == null) instance = new Store(ctx);
        return instance;
    }

    // ---------- 基础读写 ----------
    private String readFile(String name) {
        try {
            File f = new File(ctx.getFilesDir(), name);
            if (!f.exists()) return null;
            // 单次 read 不保证读满（IoUtil 注），读到 EOF 为止
            String txt = IoUtil.readUtf8(new FileInputStream(f));
            return txt.isEmpty() ? null : txt;
        } catch (Exception e) {
            return null;
        }
    }

    /** 先写临时文件、落盘后改名：写到一半被杀掉也不会留下半截的记录文件 */
    private void writeFile(String name, String content) {
        File tmp = new File(ctx.getFilesDir(), name + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.getFD().sync();
        } catch (Exception e) {
            return; // 写不成就保留原文件
        }
        //noinspection ResultOfMethodCallIgnored
        tmp.renameTo(new File(ctx.getFilesDir(), name));
    }

    /** 读不懂的账本先另存一份，免得下一次保存把它盖掉 */
    private void keepUnreadable(String name, String content) {
        writeFile(name + ".unreadable-" + System.currentTimeMillis(), content);
    }

    public void load() {
        tracks.clear();
        try {
            String s = readFile("tracks.json");
            if (s != null) {
                JSONArray arr = new JSONArray(s);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    String title = o.getString("title");
                    Track t = new Track(
                            o.getString("id"),
                            o.getString("uri"),
                            title,
                            // v1.2 迁移：旧 tracks.json 无 src/base 字段 → 来源名默认=标题、偏移默认 0
                            o.optString("src", title),
                            o.optLong("dur", 0),
                            // 位置口径修正（2026-12-05）：每曲位置不再落盘，
                            // 存量 tracks.json 里的 pos 自此忽略（每章记忆作废）；
                            // 全局只剩 BookPosition 一份。positionMs 传 0，
                            // 运行时由播放服务作当前装载曲目的实时镜像。
                            0,
                            o.optInt("base", 0),
                            // v1.3 迁移：旧文件无 kind 字段 → 默认 content（content:// URI）
                            o.optString("kind", Track.KIND_CONTENT));
                    // v1.5 迁移：旧文件无 group 字段 → null（不分组）
                    if (o.has("group") && !o.isNull("group")) t.group = o.getString("group");
                    // v1.8.2 迁移：旧文件无 content 字段 → null（无导入字幕内容包）
                    if (o.has("content") && !o.isNull("content")) t.contentId = o.getString("content");
                    tracks.add(t);
                }
            }
        } catch (Exception ignored) {
        }
        // v1.5 改名迁移：预置曲目若仍是旧默认名（《大学》（完整版）/《中庸》（完整版））
        // 自动换成新名《大学》/《中庸》；用户自己改过的任何名字一律不动
        boolean renamed = false;
        for (Track t : tracks) {
            if ("preset-daxue-full".equals(t.id) && "《大学》（完整版）".equals(t.title)) {
                t.title = "《大学》"; renamed = true;
            } else if ("preset-zhongyong-full".equals(t.id) && "《中庸》（完整版）".equals(t.title)) {
                t.title = "《中庸》"; renamed = true;
            }
        }
        if (renamed) saveTracks();
        String raw = readFile("records.json");
        try {
            if (raw != null) records = new JSONObject(raw);
        } catch (Exception e) {
            keepUnreadable("records.json", raw);
        }
        retired = RetiredTracks.decode(readFile("retired_tracks.json"));
        try {
            String s = readFile("settings.json");
            copyPeriods.clear();
            if (s != null) {
                JSONObject o = new JSONObject(s);
                speed = (float) o.optDouble("speed", 1.0);
                customSpeed = (float) o.optDouble("customSpeed", 0);
                speedCustom = o.optBoolean("speedCustom", false);
                copyIncludeDate = o.optBoolean("copyDate", true);
                // v1.5 迁移：旧 settings 无 copyTitle → 用默认标题句
                copyTitle = o.optString("copyTitle", "＿＿＿读经的记录");
                checkinCount = o.optInt("checkinCount", 0);
                checkinAnchor = o.optString("checkinAnchor", "");
                checkinShow = o.optBoolean("checkinShow", true);
                presetsDone = o.optBoolean("presetsDone", false);
                presetsInstalled.clear();
                JSONArray pi = o.optJSONArray("presetsInstalled");
                if (pi != null) {
                    for (int i = 0; i < pi.length(); i++) presetsInstalled.add(pi.getString(i));
                } else if (presetsDone) {
                    // v1.3/v1.4 老用户：大学/中庸当年已装过（标记在）→ 视为已装，只补新预置
                    presetsInstalled.add("preset-daxue-full");
                    presetsInstalled.add("preset-zhongyong-full");
                }
                // v1.8.3 迁移：旧 settings 无 presetsAudioVersion → 默认 0，下次启动必然触发一次刷新
                presetsAudioVersion = o.optInt("presetsAudioVersion", 0);
                // v1.14.0 迁移：旧 settings 无 bookstoreMigrated → 默认 false，启动时补做一次
                bookstoreMigrated = o.optBoolean("bookstoreMigrated", false);
                copyPersonal = o.optBoolean("copyPersonal", true);
                classicHistoryMerged = o.optBoolean("classicHistoryMerged", false);
                copyChoices.clear();
                JSONObject cc = o.optJSONObject("copyChoices");
                if (cc != null) {
                    for (Iterator<String> it = cc.keys(); it.hasNext(); ) {
                        String k = it.next();
                        copyChoices.put(k, cc.optBoolean(k, true));
                    }
                }
                JSONArray p = o.optJSONArray("copyPeriods");
                if (p != null) {
                    for (int i = 0; i < p.length(); i++) copyPeriods.add(p.getString(i));
                }
            }
            if (copyPeriods.isEmpty()) {
                // 默认勾选：今天、本周、本月、自始至今
                copyPeriods.add("today");
                copyPeriods.add("week");
                copyPeriods.add("month");
                copyPeriods.add("total");
            }
        } catch (Exception ignored) {
        }
    }

    public synchronized void saveTracks() {
        try {
            JSONArray arr = new JSONArray();
            for (Track t : tracks) {
                JSONObject o = new JSONObject();
                o.put("id", t.id);
                o.put("uri", t.uri);
                o.put("title", t.title);
                o.put("src", t.sourceName);
                o.put("base", t.baseTotal);
                o.put("kind", t.kind);
                if (t.group != null) o.put("group", t.group);
                if (t.contentId != null) o.put("content", t.contentId);
                o.put("dur", t.durationMs);
                // 不再写 pos：每曲位置不落盘（见 loadTracks 的口径注记）
                arr.put(o);
            }
            writeFile("tracks.json", arr.toString());
        } catch (Exception ignored) {
        }
    }

    public synchronized void saveRecords() {
        writeFile("records.json", records.toString());
    }

    public synchronized void saveSettings() {
        try {
            JSONObject o = new JSONObject();
            o.put("speed", speed);
            o.put("customSpeed", customSpeed);
            o.put("speedCustom", speedCustom);
            o.put("copyDate", copyIncludeDate);
            o.put("copyTitle", copyTitle);
            o.put("checkinCount", checkinCount);
            o.put("checkinAnchor", checkinAnchor);
            o.put("checkinShow", checkinShow);
            o.put("presetsDone", presetsDone);
            JSONArray piArr = new JSONArray();
            for (String id : presetsInstalled) piArr.put(id);
            o.put("presetsInstalled", piArr);
            o.put("presetsAudioVersion", presetsAudioVersion);
            o.put("bookstoreMigrated", bookstoreMigrated);
            JSONArray p = new JSONArray();
            for (String k : PERIOD_KEYS) if (copyPeriods.contains(k)) p.put(k);
            o.put("copyPeriods", p);
            o.put("copyPersonal", copyPersonal);
            o.put("classicHistoryMerged", classicHistoryMerged);
            JSONObject cc = new JSONObject();
            for (java.util.Map.Entry<String, Boolean> e : copyChoices.entrySet()) {
                cc.put(e.getKey(), (boolean) e.getValue());
            }
            o.put("copyChoices", cc);
            writeFile("settings.json", o.toString());
        } catch (Exception ignored) {
        }
    }

    public Track findTrack(String id) {
        if (id == null) return null;
        for (Track t : tracks) if (t.id.equals(id)) return t;
        return null;
    }

    // ---------- 移除与接回（唯一移除口） ----------
    /** 从列表移掉曲目：先存档再删条目。每天的记录与分章账一概不动 */
    public synchronized void removeTracks(List<Track> gone) {
        if (gone.isEmpty()) return;
        for (Track t : gone) retired.retire(t);
        writeFile("retired_tracks.json", retired.encode());
        tracks.removeAll(gone);
        saveTracks();
    }

    /** 新建条目加进列表前接回旧身份（见 RetiredTracks.revive） */
    public synchronized Track revive(Track fresh) {
        java.util.Set<String> occupied = new java.util.HashSet<>();
        for (Track t : tracks) occupied.add(t.id);
        int before = retired.entries.size();
        Track t = retired.revive(fresh, occupied);
        if (retired.entries.size() != before) {
            writeFile("retired_tracks.json", retired.encode());
        }
        return t;
    }

    /** 复制群消息的候选行（现有的书和文档＋移掉但还有记录的） */
    public synchronized List<CopyScope.Item> copyItems() {
        List<Track> docs = new ArrayList<>();
        List<Track> gone = new ArrayList<>();
        for (DocRegistry.Entry e : DocStore.get(ctx).all()) {
            if (ChapterStatsStore.get(ctx).bookTotal(e.bookId) <= 0) continue;
            Track t = new Track(e.bookId, "", e.title, e.title, 0, 0, 0, Track.KIND_DOC);
            (e.deleted() ? gone : docs).add(t);
        }
        // 某本经典此刻由一条同名的自加音频代表（首页就这样显示）时，不再另列一行
        java.util.Set<String> shown = new java.util.HashSet<>();
        for (Track t : tracks) {
            Classics.Ref r = ledgerRef(t);
            if (r != null && Classics.of(t.id) == null) shown.add(r.bookId);
        }
        ChapterStatsStore stats = ChapterStatsStore.get(ctx);
        for (String bookId : new String[]{"daxue", "zhongyong"}) {
            if (shown.contains(bookId) || stats.bookTotal(bookId) <= 0) continue;
            String id = "preset-" + bookId + "-full";
            gone.add(classicRow(id, Bookstore.bookTitleOf(bookId), null));
        }
        for (int i = 0; i < 20; i++) {
            if (stats.chapterTotal("lunyu", i) <= 0) continue;
            String id = String.format(java.util.Locale.ROOT, "preset-lunyu-%02d", i + 1);
            gone.add(classicRow(id, Bookstore.LUNYU_TITLES[i], "论语"));
        }
        List<CopyScope.Item> items = CopyScope.items(tracks, retired, records, docs, gone);
        for (java.util.Iterator<CopyScope.Item> it = items.iterator(); it.hasNext(); ) {
            CopyScope.Item item = it.next();
            Classics.Ref r = Classics.of(item.tracks.get(0).id);
            if (item.removed && r != null && shown.contains(r.bookId)) it.remove();
        }
        return items;
    }

    private static Track classicRow(String id, String title, String group) {
        Track t = new Track(id, "", title, title, 0, 0, 0, Track.KIND_FILE);
        t.group = group;
        return t;
    }

    // ---------- 经典书的遍数口径（首页、篇目页、群消息同一处） ----------
    /** 这条曲目的遍数看分章账时返回对应关系；看曲目账返回 null */
    public Classics.Ref ledgerRef(Track t) {
        Classics.Ref r = Classics.of(t.id);
        if (r != null) return r;
        // 名字认成大学／中庸、又是这本书唯一一条音频：首页按这本书的分章账显示
        if (Track.KIND_DOC.equals(t.kind)) return null;
        String bookId = PlanBooks.bookIdOfTrackFull(t);
        r = Classics.whole(bookId);
        if (r == null || PlanBooks.tracksOfBook(this, bookId).size() != 1
                || !tracks.contains(t)) return null;
        ContentRepo.Book book = ContentRepo.load(ctx, bookId);
        return book != null && book.chapters.size() == r.chapterCount ? r : null;
    }

    /** 某本经典某篇的「此前已读」（挂在对应曲目上，删掉的从存档取）；别的书是 0 */
    public synchronized int classicBase(String bookId, int chapter) {
        if (!"daxue".equals(bookId) && !"zhongyong".equals(bookId) && !"lunyu".equals(bookId)) {
            return 0;
        }
        String id = "lunyu".equals(bookId)
                ? String.format(java.util.Locale.ROOT, "preset-lunyu-%02d", chapter + 1)
                : "preset-" + bookId + "-full";
        Track t = findTrack(id);
        if (t != null) return t.baseTotal;
        RetiredTracks.Entry e = retired.byId(id);
        return e == null ? 0 : e.baseTotal;
    }

    /** 全书各篇「此前已读」之和（加在全书累计上，再按篇数折算） */
    public int classicBaseSum(String bookId, int chapterCount) {
        int sum = 0;
        for (int i = 0; i < chapterCount; i++) sum += classicBase(bookId, i);
        return sum;
    }

    /** 群消息一行的今日与累计 */
    private static final class Tally {
        String today; // null＝今天没记
        String total;
        boolean any;
    }

    private Tally tally(Track t) {
        Tally out = new Tally();
        ChapterStatsStore stats = ChapterStatsStore.get(ctx);
        Classics.Ref r = Track.KIND_DOC.equals(t.kind) ? null : ledgerRef(t);
        String wholeId = null;
        int n = 0;
        if (Track.KIND_DOC.equals(t.kind)) {
            DocRegistry.Entry e = DocStore.get(ctx).get(t.id);
            wholeId = t.id;
            n = e == null ? 0 : e.chapters;
        } else if (r != null && r.chapter < 0) {
            wholeId = r.bookId;
            n = r.chapterCount;
        }
        if (wholeId != null) {
            int today = stats.bookTotalOn(wholeId, today());
            // 「此前已读」是整本的遍数：折算前按篇数摊到每篇
            int base = r != null ? classicBaseSum(wholeId, n) : 0;
            int total = stats.bookTotal(wholeId) + base;
            String td = Classics.wholeText(today, n);
            out.today = today > 0 && !"0".equals(td) ? td : null;
            out.total = Classics.wholeText(total, n);
            out.any = total > 0;
        } else if (r != null) {
            int today = stats.chapterToday(r.bookId, r.chapter, today());
            int total = stats.chapterTotal(r.bookId, r.chapter) + classicBase(r.bookId, r.chapter);
            out.today = today > 0 ? String.valueOf(today) : null;
            out.total = String.valueOf(total);
            out.any = total > 0;
        } else {
            int today = trackToday(t);
            int total = trackTotal(t);
            out.today = today > 0 ? String.valueOf(today) : null;
            out.total = String.valueOf(total);
            out.any = total > 0;
        }
        return out;
    }

    // ---------- 预置音频（v1.3 完整版 / v1.5 论语按篇 / v1.14.0 只剩《大学》） ----------
    /** 预置曲目规格：{稳定 id, 显示名称, res/raw 资源, 内部存储文件名, 分组(可为 null)}
     *  v1.14.0 瘦身：APK 只内置《大学》；《中庸》《论语》改为在线书库下载（Bookstore），
     *  它们的曲目 id（preset-zhongyong-full / preset-lunyu-NN）由书库沿用，records
     *  按 id 绑定不受影响。本表只剩大学一条：增量补装与随版本刷新都不会再碰中庸/论语，
     *  更不会把它们以预置身份加回。老设备上已有的中庸/论语预置副本经
     *  migrateBookstoreIfNeeded() 原地转为「已下载的书」（分类变更，文件与记录不动）。 */
    private static final Object[][] PRESETS = {
            {"preset-daxue-full", "《大学》", R.raw.preset_daxue_full, "daxue-full.mp3", null}
    };

    /**
     * 预置音频的释放与建目（v1.5 改为按 id 增量补装，替代 v1.3 的 presetsDone 一次性逻辑）：
     *  - 待装集合 = PRESETS 中 id 不在 presetsInstalled 里的条目；装过的 id 永不再装，
     *    所以用户移除过的预置曲目不会被加回（包括大学/中庸），老用户升级只补新出现的论语二十篇；
     *  - 待装条目整体成块插入：位置在「现有最后一个预置曲目」之后（老用户即中庸之后），
     *    列表里一个预置都没有时插到最前；块内顺序即 PRESETS 顺序（大学、中庸、论语一至二十篇）；
     *  - 音频文件释放到内部存储 files/presets/，已存在且非空则不重复释放；
     *  - 额外再按稳定 id 查一遍，列表中已存在同 id 时只登记已装、不重复插入（双保险）。
     *  - v1.8.3：进入补装前先做一次「随版本刷新」（refreshPresetAudioIfUpgraded），
     *    把已有预置曲目的音频按当前 APK 资源强制重新释放，修覆盖安装后仍播旧音频的 bug；
     *    刷新不新建条目、不改变本方法的补装集合与顺序。
     * 预置曲目 kind=file、来源记「内置音频」，与普通曲目完全同权。
     */
    public synchronized void installPresetsIfNeeded() {
        refreshPresetAudioIfUpgraded();
        java.util.List<Object[]> todo = new ArrayList<>();
        for (Object[] spec : PRESETS) {
            if (!presetsInstalled.contains((String) spec[0])) todo.add(spec);
        }
        if (todo.isEmpty()) return;
        File dir = new File(ctx.getFilesDir(), "presets");
        if (!dir.exists()) dir.mkdirs();
        // 插入点：现有最后一个预置曲目之后；没有预置曲目则在最前
        int insertAt = 0;
        for (Object[] spec : PRESETS) {
            Track t = findTrack((String) spec[0]);
            if (t != null) insertAt = Math.max(insertAt, tracks.indexOf(t) + 1);
        }
        boolean changed = false;
        for (Object[] spec : todo) {
            String id = (String) spec[0];
            String title = (String) spec[1];
            int rawRes = (Integer) spec[2];
            String fileName = (String) spec[3];
            String group = (String) spec[4];
            File dest = new File(dir, fileName);
            try {
                if (!dest.exists() || dest.length() == 0) {
                    InputStream in = ctx.getResources().openRawResource(rawRes);
                    FileOutputStream out = new FileOutputStream(dest);
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    out.close();
                    in.close();
                }
            } catch (Exception ignored) {
            }
            if (findTrack(id) == null && dest.exists() && dest.length() > 0) {
                long dur = fileDurationMs(dest.getAbsolutePath());
                Track t = new Track(
                        id, dest.getAbsolutePath(), title, "内置音频",
                        dur, 0, 0, Track.KIND_FILE);
                t.group = group;
                tracks.add(insertAt++, t);
                changed = true;
            }
            if (!presetsInstalled.contains(id)) presetsInstalled.add(id);
        }
        presetsDone = true; // 旧标记继续维护（已无实际作用，仅保持 settings 兼容）
        saveSettings();
        if (changed) saveTracks();
    }

    /** 当前应用的 versionCode；取不到（异常）时返回 0，刷新逻辑据此不触发 */
    private int appVersionCode() {
        try {
            android.content.pm.PackageInfo pi =
                    ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            if (android.os.Build.VERSION.SDK_INT >= 28) return (int) pi.getLongVersionCode();
            return pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * v1.8.3 预置音频随版本刷新（installPresetsIfNeeded 的前置步骤）：
     * 覆盖安装只替换 APK 本体，files/presets/ 里旧版释放的音频原样保留，而补装逻辑
     * 按 presetsInstalled「装过永不再装」——于是新 APK 里的新音频永远没机会覆盖旧文件
     * （v1.8.2 实测踩到：《中庸》包内音频已切除章节名念白，装机后播的仍是旧音频，
     * 且内容包是新时间轴，声画越走越岔）。规则：
     *  - 仅当 presetsAudioVersion < 当前 versionCode 时才跑，跑过后同版本再启动直接跳过；
     *  - 只刷新「已有曲目条目」的预置 id：逐个用当前 res/raw 强制覆盖重释放对应文件，
     *    重算时长、有变化才回写 Track.durationMs 并保存。没有条目的 id 一律跳过——
     *    用户已删除的预置曲目绝不复活、绝不新建文件；未装的 id 仍由后面的增量补装处理；
     *  - 用户自加曲目与导入书（usercontent）不在 PRESETS 里，天然不碰；
     *  - 首次安装时没有任何预置条目，刷新集合为空，只记版本号、无重复释放，
     *    随后原有增量补装照常走一遍；
     *  - 任一条目释放失败只跳过该条且不推进 presetsAudioVersion，下次启动整体重试，
     *    避免失败条目永远失去刷新机会；本方法自身不抛异常，不影响启动。
     */
    private void refreshPresetAudioIfUpgraded() {
        int vc = appVersionCode();
        if (vc <= 0 || presetsAudioVersion >= vc) return;
        File dir = new File(ctx.getFilesDir(), "presets");
        boolean anyFailed = false;
        boolean tracksChanged = false;
        for (Object[] spec : PRESETS) {
            String id = (String) spec[0];
            Track t = findTrack(id);
            if (t == null) continue; // 无条目：已删除或未装，跳过（不复活、不代劳补装）
            int rawRes = (Integer) spec[2];
            String fileName = (String) spec[3];
            if (!dir.exists()) dir.mkdirs();
            File dest = new File(dir, fileName);
            boolean ok = false;
            try {
                InputStream in = ctx.getResources().openRawResource(rawRes);
                FileOutputStream out = new FileOutputStream(dest);
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                out.close();
                in.close();
                ok = dest.exists() && dest.length() > 0;
            } catch (Exception ignored) {
            }
            if (!ok) {
                anyFailed = true;
                continue;
            }
            long dur = fileDurationMs(dest.getAbsolutePath());
            if (dur > 0 && dur != t.durationMs) {
                t.durationMs = dur;
                tracksChanged = true;
            }
        }
        if (tracksChanged) saveTracks();
        if (!anyFailed) {
            presetsAudioVersion = vc;
            saveSettings();
        }
    }

    /**
     * v1.14.0 老用户迁移（只做一次，MainActivity 启动时在 installPresetsIfNeeded 后调用）：
     * 设备上已有的《中庸》《论语》预置副本（曲目在、来源还是「内置音频」）原地转为
     * 「已下载的书」——文件不删、不移、不改内容，只把来源标记改成「在线书库」，
     * 归类就此与书库下载的书一致：书库页显示已下载、删书走书库的删法。records.json
     * 一律不动（遍数按曲目 id 绑定，本来也不受分类影响）。新装用户没有这些曲目，
     * 本方法只置标记。注意：迁移副本的文字包原本只在旧 APK 的 assets 里、新版已
     * 不带——书库页会显示「还缺文字包」，点「补全」即可只补文字侧小文件（音频与
     * 清单同尺寸、同母带，不重下）。 */
    public synchronized void migrateBookstoreIfNeeded() {
        if (bookstoreMigrated) return;
        boolean changed = false;
        for (Track t : tracks) {
            if (t == null || t.id == null) continue;
            if (!"preset-zhongyong-full".equals(t.id) && !t.id.startsWith("preset-lunyu-")) continue;
            if (!"内置音频".equals(t.sourceName)) continue;
            t.sourceName = "在线书库";
            changed = true;
        }
        bookstoreMigrated = true;
        saveSettings();
        if (changed) saveTracks();
    }

    /** 本地文件的时长（预置音频释放后读取；content:// 曲目的时长读取在 MainActivity 里） */
    private long fileDurationMs(String path) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(path);
            String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (d != null) return Long.parseLong(d);
        } catch (Exception ignored) {
        } finally {
            try {
                r.release();
            } catch (Exception ignored) {
            }
        }
        return 0;
    }

    // ---------- 计数 ----------
    public static String dateKey(LocalDate d) {
        return d.toString(); // yyyy-MM-dd
    }

    /** 某音频在某天完整播完一遍：+1，并快照标题/时长（音频删掉后历史仍可读） */
    public synchronized void increment(Track t, LocalDate day) {
        try {
            String key = dateKey(day);
            JSONObject dayObj = records.optJSONObject(key);
            if (dayObj == null) {
                dayObj = new JSONObject();
                records.put(key, dayObj);
            }
            JSONObject e = dayObj.optJSONObject(t.id);
            if (e == null) e = new JSONObject();
            e.put("title", t.title);
            e.put("dur", t.durationMs);
            e.put("count", e.optInt("count", 0) + 1);
            dayObj.put(t.id, e);
            saveRecords();
        } catch (Exception ignored) {
        }
    }

    /** 把某音频某天的遍数直接设为指定值（手动 +/− 与设置页修正用）；设为 0 则删掉该日条目 */
    public synchronized void setTrackCountOn(Track t, LocalDate day, int count) {
        try {
            String key = dateKey(day);
            JSONObject dayObj = records.optJSONObject(key);
            if (count <= 0) {
                if (dayObj != null) {
                    dayObj.remove(t.id);
                    if (dayObj.length() == 0) records.remove(key);
                }
            } else {
                if (dayObj == null) {
                    dayObj = new JSONObject();
                    records.put(key, dayObj);
                }
                JSONObject e = dayObj.optJSONObject(t.id);
                if (e == null) e = new JSONObject();
                e.put("title", t.title);
                e.put("dur", t.durationMs);
                e.put("count", count);
                dayObj.put(t.id, e);
            }
            saveRecords();
        } catch (Exception ignored) {
        }
    }

    /** 清空某音频的全部按天记录（该音频在各日期的条目全删，空日期一并删） */
    public synchronized void resetTrackRecords(Track t) {
        try {
            Iterator<String> it = records.keys();
            List<String> emptyDays = new ArrayList<>();
            while (it.hasNext()) {
                String key = it.next();
                JSONObject dayObj = records.optJSONObject(key);
                if (dayObj != null && dayObj.has(t.id)) {
                    dayObj.remove(t.id);
                    if (dayObj.length() == 0) emptyDays.add(key);
                }
            }
            for (String k : emptyDays) records.remove(k);
            saveRecords();
        } catch (Exception ignored) {
        }
    }

    public int trackCountOn(String trackId, LocalDate day) {
        JSONObject dayObj = records.optJSONObject(dateKey(day));
        if (dayObj == null) return 0;
        JSONObject e = dayObj.optJSONObject(trackId);
        return e == null ? 0 : e.optInt("count", 0);
    }

    /** 某音频在日期区间 [from, to] 内的总遍数 */
    public int trackCountBetween(String trackId, LocalDate from, LocalDate to) {
        int sum = 0;
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            sum += trackCountOn(trackId, d);
        }
        return sum;
    }

    /** 全部音频在某天的总遍数 */
    public int totalCountOn(LocalDate day) {
        JSONObject dayObj = records.optJSONObject(dateKey(day));
        if (dayObj == null) return 0;
        int sum = 0;
        Iterator<String> it = dayObj.keys();
        while (it.hasNext()) {
            JSONObject e = dayObj.optJSONObject(it.next());
            if (e != null) sum += e.optInt("count", 0);
        }
        return sum;
    }

    /**
     * v1.5 打卡天数（有效值，现算不写回）＝锚点值
     *   ＋（锚点日期之后、到今天为止，任一曲目当天遍数 > 0 的天数）。
     * 锚点就是今天时即锚点值本身（哪怕今天已读也不 +1）；未设置（锚点为空）时为锚点值（默认 0，
     * 但此后读过的日子照常累计）。今天若已读且晚于锚点，也计入那 +N。
     * 口径（2026-12-07 Ti 拍板，第 5 步评审第 1 条）：打卡天数只算曲目账——导入文档
     * 遍数不计入，因为这个数会印进「复制群消息」（群消息只报四书作业，拍板 A）；
     * 日历小点、历史列表、热力格等个人视图则计入文档遍数（在 MainActivity 侧聚合）。
     */
    public int effectiveCheckinDays() {
        if (checkinAnchor == null || checkinAnchor.isEmpty()) {
            // 从未手动设置过：仍按「有记录的日子」累计（锚点视为远古，锚点值默认 0）
            int extra = 0;
            java.util.Set<LocalDate> days = new java.util.HashSet<>();
            Iterator<String> keys = records.keys();
            while (keys.hasNext()) {
                try {
                    LocalDate d = LocalDate.parse(keys.next());
                    if (!d.isAfter(today())) days.add(d);
                } catch (Exception ignored) { }
            }
            for (String bookId : new String[]{"daxue", "zhongyong", "lunyu"}) {
                for (LocalDate d : ChapterStatsStore.get(ctx).bookActiveDates(bookId)) {
                    if (!d.isAfter(today())) days.add(d);
                }
            }
            for (LocalDate d : days) if (readOn(d)) extra++;
            return checkinCount + extra;
        }
        LocalDate anchor;
        try {
            anchor = LocalDate.parse(checkinAnchor);
        } catch (Exception e) {
            return checkinCount;
        }
        LocalDate t = today();
        if (!anchor.isBefore(t)) return checkinCount; // 锚点是今天（或异常地在未来）
        int extra = 0;
        for (LocalDate d = anchor.plusDays(1); !d.isAfter(t); d = d.plusDays(1)) {
            if (readOn(d)) extra++;
        }
        return checkinCount + extra;
    }

    /** 打卡口径：那天在曲目账或经典书分章账上记过（导入文档不算，2026-12-07 定） */
    private boolean readOn(LocalDate d) {
        if (totalCountOn(d) > 0) return true;
        ChapterStatsStore stats = ChapterStatsStore.get(ctx);
        return stats.bookTotalOn("daxue", d) > 0 || stats.bookTotalOn("zhongyong", d) > 0
                || stats.bookTotalOn("lunyu", d) > 0;
    }

    public int totalCountBetween(LocalDate from, LocalDate to) {
        int sum = 0;
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) sum += totalCountOn(d);
        return sum;
    }

    // ---------- 日期口径 ----------
    public static LocalDate today() {
        return LocalDate.now();
    }

    /** 本周一 */
    public static LocalDate thisMonday() {
        return today().with(DayOfWeek.MONDAY);
    }

    /** 上周一 / 上周日（上一自然周） */
    public static LocalDate lastMonday() {
        return thisMonday().minusWeeks(1);
    }

    public static LocalDate lastSunday() {
        return thisMonday().minusDays(1);
    }

    public static LocalDate monthFirst() {
        return today().withDayOfMonth(1);
    }

    // ---------- 每张卡上的五个数字：今日 / 昨日 / 本周 / 上周 / 本月 ----------
    public int trackToday(Track t) {
        return trackCountOn(t.id, today());
    }

    public int trackYesterday(Track t) {
        return trackCountOn(t.id, today().minusDays(1));
    }

    /** 本周：本周一 00:00 至今天合计 */
    public int trackThisWeek(Track t) {
        return trackCountBetween(t.id, thisMonday(), today());
    }

    public int trackLastWeek(Track t) {
        return trackCountBetween(t.id, lastMonday(), lastSunday());
    }

    public int trackThisMonth(Track t) {
        return trackCountBetween(t.id, monthFirst(), today());
    }

    /** 上月：上月 1 日至上月最后一日 */
    public int trackLastMonth(Track t) {
        LocalDate first = monthFirst().minusMonths(1);
        return trackCountBetween(t.id, first, monthFirst().minusDays(1));
    }

    /** 本年：本年 1 月 1 日至今天 */
    public int trackThisYear(Track t) {
        return trackCountBetween(t.id, today().withDayOfYear(1), today());
    }

    /** 本软件内全部按天记录合计（不含 baseTotal 偏移） */
    public int trackRecordedTotal(Track t) {
        int sum = 0;
        Iterator<String> it = records.keys();
        while (it.hasNext()) {
            JSONObject dayObj = records.optJSONObject(it.next());
            if (dayObj == null) continue;
            JSONObject e = dayObj.optJSONObject(t.id);
            if (e != null) sum += e.optInt("count", 0);
        }
        return sum;
    }

    /** 自始至今总计 = 按天记录合计 + 此前已读偏移 baseTotal（口径：卡片、复制文本一致） */
    public int trackTotal(Track t) {
        return trackRecordedTotal(t) + t.baseTotal;
    }

    /** 复制进度：按时段键取某音频的遍数 */
    public int trackCountForPeriod(Track t, String periodKey) {
        switch (periodKey) {
            case "today": return trackToday(t);
            case "yesterday": return trackYesterday(t);
            case "week": return trackThisWeek(t);
            case "lastweek": return trackLastWeek(t);
            case "month": return trackThisMonth(t);
            case "lastmonth": return trackLastMonth(t);
            case "year": return trackThisYear(t);
            case "total": return trackTotal(t);
            default: return 0;
        }
    }

    /**
     * 生成「复制群消息」文本（v1.5 改为打卡模板句式，取代旧时段多选格式）：
     *  标题行（标题句非空才有）→ 日期行（开关开才有；打卡显示开且有效天数 > 0 时
     *  拼「-打卡第X天」后缀）→ 正文按首页列表顺序逐条：
     *   普通曲目一行：今日=0 →「读《名》 共 Y遍」；今日>0 →「读《名》 今天 X 遍，共 Y遍」
     *   （Y＝总计＝records 累计＋baseTotal；名已带《》时不重复包书名号）；
     *   分组（如论语）：全组总计皆 0 → 单行「读《组名》 共 0遍」；否则先一行
     *   「读《组名》」，其下总计 > 0 的篇按篇序编号「1.篇名 …」（行文同普通规则，
     *   今日=0 时为「N.篇名 Y遍」）。
     * 这是唯一的生成入口：复制弹窗预览与实际复制都调这里，弹窗里的临时编辑不回写设置。
     */
    public String buildProgressText() {
        StringBuilder sb = new StringBuilder();
        String ttl = copyTitle == null ? "" : copyTitle.trim();
        if (!ttl.isEmpty()) sb.append(ttl);
        if (copyIncludeDate) {
            if (sb.length() > 0) sb.append("\n");
            LocalDate d = today();
            sb.append(d.getYear()).append("年").append(d.getMonthValue())
                    .append("月").append(d.getDayOfMonth()).append("日");
            if (checkinShow) {
                int cd = effectiveCheckinDays();
                if (cd > 0) sb.append("-打卡第").append(cd).append("天");
            }
        }
        // 带哪些行由设置页决定（含已移掉、还有记录的书）
        List<Track> rows = CopyScope.selected(copyItems(), copyChoices, copyPersonal);
        int i = 0;
        while (i < rows.size()) {
            Track t = rows.get(i);
            if (t.group == null) {
                appendCopyLine(sb, normalTrackLine(t));
                i++;
            } else {
                int j = i + 1;
                while (j < rows.size() && t.group.equals(rows.get(j).group)) j++;
                boolean allZero = true;
                for (int k = i; k < j; k++) {
                    if (tally(rows.get(k)).any) { allZero = false; break; }
                }
                if (allZero) {
                    appendCopyLine(sb, "读《" + t.group + "》 共 0遍");
                } else {
                    appendCopyLine(sb, "读《" + t.group + "》");
                    int seq = 0;
                    for (int k = i; k < j; k++) {
                        Track pt = rows.get(k);
                        Tally c = tally(pt);
                        if (!c.any) continue;
                        seq++;
                        appendCopyLine(sb, seq + "." + pianDisplayName(pt)
                                + (c.today != null ? " 今天 " + c.today + " 遍，共 " + c.total + "遍"
                                                   : " " + c.total + "遍"));
                    }
                }
                i = j;
            }
        }
        return sb.toString();
    }

    private static void appendCopyLine(StringBuilder sb, String line) {
        if (sb.length() > 0) sb.append("\n");
        sb.append(line);
    }

    /** 普通曲目行：读《名》 共 Y遍 ／ 读《名》 今天 X 遍，共 Y遍 */
    private String normalTrackLine(Track t) {
        Tally c = tally(t);
        String name = t.title != null && t.title.startsWith("《") ? t.title : "《" + t.title + "》";
        return "读" + name + (c.today != null
                ? " 今天 " + c.today + " 遍，共 " + c.total + "遍" : " 共 " + c.total + "遍");
    }

    /** 组内篇行用的篇名：篇目显示名本身（v1.5 起预置篇名即篇名）；兼容旧式「《论语》·篇名」前缀则剥掉 */
    private static String pianDisplayName(Track t) {
        String title = t.title == null ? "" : t.title;
        int dot = title.indexOf('·');
        if ((title.startsWith("《论语》") || title.startsWith("《論語》")) && dot > 0) {
            return title.substring(dot + 1);
        }
        return title;
    }

    /** 单行统计串：卡面小字行与下拉通知/锁屏媒体信息共用，保证两处数字一致 */
    public String statsLine(Track t) {
        return String.format("今日 %d · 昨日 %d · 本周 %d · 上周 %d · 本月 %d 遍",
                trackToday(t), trackYesterday(t), trackThisWeek(t),
                trackLastWeek(t), trackThisMonth(t));
    }

    // v1.41.0：时长换算/格式化的实现已下沉到纯逻辑类 DurationFmt（桌面
    // harness 可直驱、全仓仍只有一套换算口径）；以下五个方法只转调，
    // 签名与行为逐字不变。换算口径原文见 DurationFmt.scaledMs。
    public static String fmtTime(long ms) {
        return DurationFmt.fmtTime(ms);
    }

    public static String fmtDuration(long ms) {
        return DurationFmt.fmtDuration(ms);
    }

    public static long scaledMs(long ms, float speed) {
        return DurationFmt.scaledMs(ms, speed);
    }

    /** 按倍速换算后的位置/总时长文本（格式同 fmtTime） */
    public static String fmtTimeAt(long ms, float speed) {
        return DurationFmt.fmtTimeAt(ms, speed);
    }

    /** 按倍速换算后的时长文本（格式同 fmtDuration） */
    public static String fmtDurationAt(long ms, float speed) {
        return DurationFmt.fmtDurationAt(ms, speed);
    }
}
