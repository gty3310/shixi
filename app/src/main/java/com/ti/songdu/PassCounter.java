package com.ti.songdu;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 遍数的唯一记账入口。自动听完（普通播完、跟读收尾、单章回绕、切章时已听进章尾）
 * 和阅读页「已读到末尾」都只走这里。
 *
 * 同一遍的 dedupKey 只落一次：先写入两本既有账（曲目账、分章账——屏幕现在还读它们），
 * 再把键写进 pass_events.json。键文件只用来防重复，不另算一套今日/本周数字。
 * pass_session.json 不是账，只记「这一遍听到哪、记过没有」，进程被杀掉后用来补记。
 */
public final class PassCounter {

    private static PassCounter instance;

    private final Context app;
    private final File eventFile;
    private final File sessionFile;
    private final Set<String> seen = new HashSet<>();
    private String sessionId = UUID.randomUUID().toString();
    private String sealTrack = "";
    private int sealChapter = -1;
    private boolean sealLoaded;

    public static synchronized PassCounter get(Context ctx) {
        if (instance == null) instance = new PassCounter(ctx.getApplicationContext());
        return instance;
    }

    private PassCounter(Context app) {
        this.app = app;
        File dir = app.getFilesDir();
        eventFile = new File(dir, "pass_events.json");
        sessionFile = new File(dir, "pass_session.json");
        loadSeen();
        PassMonitor.Snapshot s = readSession();
        if (s != null && s.sessionId != null && s.sessionId.length() > 0) {
            sessionId = s.sessionId;
        }
    }

    public String sessionId() { return sessionId; }

    /** 把播放监测报出的完成逐条落账。已经记过的键直接跳过。 */
    public int commitAll(List<PassMonitor.Event> events) {
        if (events == null || events.isEmpty()) return 0;
        int n = 0;
        for (PassMonitor.Event e : events) {
            if (commit(e, LocalDate.now())) n++;
        }
        return n;
    }

    public boolean commit(PassMonitor.Event e, LocalDate day) {
        if (e == null || e.dedupKey == null || e.dedupKey.length() == 0) return false;
        if (!seen.add(e.dedupKey)) {
            noteDedupDrop(e);
            return false;
        }
        if (e.chapter) {
            if (e.bookId != null && e.chapterIndex >= 0) writeChapter(e.bookId, e.chapterIndex, day);
        } else {
            Track t = findTrack(e.trackId);
            if (t != null) writeTrack(t, day);
            // 经典书文字包还没到时监测报不出章事件，分章账在这里补上（首页读它）
            Classics.Ref r = t == null ? null : Classics.of(t.id);
            if (r != null && ContentRepo.load(app, r.bookId) == null) {
                for (int c = 0; c < r.chapterCount; c++) {
                    if (r.chapter < 0 || r.chapter == c) writeChapter(r.bookId, c, day);
                }
            }
        }
        appendEvent(e, day);
        return true;
    }

    // ---------- v1.46.1 去重丢弃可观测 ----------
    // 丢弃本身是幂等的正常工作（同一遍重复上报就该丢）；但「不同遍被误当
    // 同一遍丢掉」正是 Bug 乙 主因的症状——丢弃必须看得见：计数（按日存
    // 诊断偏好，不是遍数账）＋诊断流水一行。正常运行这个数应≈0（同一遍的
    // 重复上报在 PassMonitor 内部已拦下，到这里的丢弃几乎都值得看一眼）。

    private static final String DIAG_PREFS = "pass_diag";

    private void noteDedupDrop(PassMonitor.Event e) {
        String dayKey = "drops_" + LocalDate.now();
        android.content.SharedPreferences p =
                app.getSharedPreferences(DIAG_PREFS, Context.MODE_PRIVATE);
        int n = p.getInt(dayKey, 0) + 1;
        p.edit().putInt(dayKey, n).apply();
        PassDiagLog.log(app, "DEDUP_DROP key=" + e.dedupKey
                + " kind=" + (e.chapter ? "chapter" : "track")
                + " book=" + e.bookId + " ch=" + e.chapterIndex
                + " todayDrops=" + n);
    }

    /** 今日被去重丢弃的自动事件数（诊断口径；播放页状态行在 >0 时明示）。 */
    public int dedupDropsToday() {
        return app.getSharedPreferences(DIAG_PREFS, Context.MODE_PRIVATE)
                .getInt("drops_" + LocalDate.now(), 0);
    }

    /**
     * 阅读页「已读到末尾」。每一次点按都是一次真的完成（键用新的随机号，不与听读合并）。
     * 论语一篇同时是一条音频和一章，两本账一起记；整本一条音频的书只记曲目账。
     */
    public void recordManualFinish(Track t, String bookId, int chapterIndex) {
        if (t == null) return;
        String id = UUID.randomUUID().toString();
        LocalDate day = LocalDate.now();
        PassMonitor.Event trackEv = new PassMonitor.Event(
                false, -1, "manual|" + id + "|track", bookId, t.id);
        // 手动完成不走 seen 去重（每次点按都算），但仍从这里写账，避免再开一条旁路
        writeTrack(t, day);
        // 整本经典读到末尾＝每节各一遍，分章账也要有（首页与群消息读它）
        Classics.Ref r = Classics.of(t.id);
        if (chapterIndex < 0 && r != null && r.chapter < 0) {
            for (int i = 0; i < r.chapterCount; i++) writeChapter(r.bookId, i, day);
        }
        appendEvent(trackEv, day);
        if (bookId != null && chapterIndex >= 0) {
            PassMonitor.Event chEv = new PassMonitor.Event(
                    true, chapterIndex, "manual|" + id + "|chapter", bookId, t.id);
            writeChapter(bookId, chapterIndex, day);
            appendEvent(chEv, day);
        }
    }

    /**
     * 无曲目版「读完一章」（导入阅读器第 5 步，DESIGN §3.5 评审定案）：导入文档没有
     * 曲目，纯阅读读完一章只能手动记——按 bookId＋章序号记章账一条，不进 records.json
     * 曲目账（拍板 A）。与带曲目版同一入口、同一账本：每次点按都是一次真的完成
     * （键用新的随机号，不与自动记遍合并、不走 seen 去重），仍从这里写账，不开旁路。
     */
    public void recordManualFinish(String bookId, int chapterIndex) {
        if (bookId == null || bookId.length() == 0 || chapterIndex < 0) return;
        String id = UUID.randomUUID().toString();
        LocalDate day = LocalDate.now();
        PassMonitor.Event chEv = new PassMonitor.Event(
                true, chapterIndex, "manual|" + id + "|chapter", bookId, "");
        writeChapter(bookId, chapterIndex, day);
        appendEvent(chEv, day);
    }

    /**
     * 上次听到章尾区却没来得及落账（进程被系统杀掉）时补记一次。
     * 重复调用无效果。补记之后记住是哪一章，续播还停在章尾就不要再记。
     */
    public boolean settleSavedSession() {
        PassMonitor.Snapshot s = readSession();
        List<PassMonitor.Event> due = PassMonitor.eventsDue(s);
        if (s == null || due.isEmpty()) {
            loadSealFrom(s);
            return false;
        }
        LocalDate day = LocalDate.now();
        if (s.date != null && s.date.length() > 0) {
            try { day = LocalDate.parse(s.date); } catch (Exception ignored) {}
        }
        boolean any = false;
        for (PassMonitor.Event e : due) {
            if (commit(e, day)) any = true;
        }
        s.chapterEmitted = true;
        s.armed = false;
        s.tail = false;
        s.chapterKey = "";
        if (s.trackDue() || s.single) s.trackEmitted = true;
        sealTrack = s.trackId == null ? "" : s.trackId;
        sealChapter = s.chapter;
        s.sealedTrack = sealTrack;
        s.sealedChapter = sealChapter;
        writeSession(s);
        sealLoaded = true;
        return any;
    }

    public String peekSealedTrack() {
        ensureSeal();
        return sealTrack == null ? "" : sealTrack;
    }

    public int peekSealedChapter() {
        ensureSeal();
        return sealChapter;
    }

    public void clearSeal() {
        ensureSeal();
        if ((sealTrack == null || sealTrack.length() == 0) && sealChapter < 0) return;
        sealTrack = "";
        sealChapter = -1;
        PassMonitor.Snapshot s = readSession();
        if (s != null) {
            s.sealedTrack = "";
            s.sealedChapter = -1;
            writeSession(s);
        }
    }

    public void saveSnapshot(PassMonitor.Snapshot s) {
        if (s == null) return;
        ensureSeal();
        if (s.sessionId == null || s.sessionId.length() == 0) s.sessionId = sessionId;
        if (sealTrack != null && sealTrack.length() > 0) {
            s.sealedTrack = sealTrack;
            s.sealedChapter = sealChapter;
        }
        writeSession(s);
    }

    private void loadSealFrom(PassMonitor.Snapshot s) {
        if (sealLoaded) return;
        sealLoaded = true;
        if (s == null) return;
        sealTrack = s.sealedTrack == null ? "" : s.sealedTrack;
        sealChapter = s.sealedChapter;
    }

    private void ensureSeal() {
        if (sealLoaded) return;
        loadSealFrom(readSession());
    }

    // ---------- 手动改数入口（v1.37.0 收口）----------
    // 红线（AGENTS.md）：遍数写入只能经本类。v1.35 时手动改数暂留各页面直写
    // ChapterStatsStore（基线注记「手动改数的写入点不动」）；本版步进器落地时
    // 一并收口：主页弹框、章列表页与新步进器全部改走下面两个方法，语义与
    // ChapterStatsStore 既有口径完全一致（以今日合计为口径、下限 0、增入 m 路）。

    /** 手动增减某篇今日遍数（±1 步进器、改数弹框的差值都走这里）。 */
    public void manualAdjustChapterToday(String bookId, int chapterIndex, int delta) {
        manualAdjustChapter(bookId, chapterIndex, LocalDate.now(), delta);
    }

    /**
     * v1.39.0 手动增减某篇指定日期的遍数（AI 记遍数的昨天/前天补记走这里）。
     * 与今日版同一入口、同一账本口径（合计为口径、下限 0、增入 m 路），
     * 只是日期由调用方给——写入口仍只此一家，红线不破。
     */
    public void manualAdjustChapter(String bookId, int chapterIndex, LocalDate day, int delta) {
        if (bookId == null || chapterIndex < 0 || day == null || delta == 0) return;
        ChapterStatsStore.get(app).adjustChapterToday(bookId, chapterIndex, day, delta);
    }

    /** 手动整本步进：每一篇今日同增减 delta（单篇下限 0，由账本口径保证）。 */
    public void manualStepWholeBook(String bookId, int chapterCount, int delta) {
        manualStepWholeBookOn(bookId, chapterCount, LocalDate.now(), delta);
    }

    /** v1.39.0 手动整本步进·指定日期版（AI 记遍数的昨天/前天整本补记走这里）。 */
    public void manualStepWholeBookOn(String bookId, int chapterCount, LocalDate day, int delta) {
        if (bookId == null || chapterCount <= 0 || day == null || delta == 0) return;
        ChapterStatsStore cs = ChapterStatsStore.get(app);
        for (int i = 0; i < chapterCount; i++) {
            cs.adjustChapterToday(bookId, i, day, delta);
        }
    }

    /** 手动把某条音频某天的遍数设为指定值（曲目账；下限 0）。步进器、设置页、AI 记遍数共用 */
    public void manualSetTrack(Track t, LocalDate day, int count) {
        if (t == null || day == null) return;
        Store store = Store.get(app);
        int delta = Math.max(0, count) - store.trackCountOn(t.id, day);
        store.setTrackCountOn(t, day, Math.max(0, count));
        adjustClassic(Classics.of(t.id), day, delta);
    }

    /** 清掉某条曲目的全部记录；经典书连同它在分章账上的数（用户在设置页明确点了重置） */
    public void manualResetTrack(Track t) {
        if (t == null) return;
        Store.get(app).resetTrackRecords(t);
        Classics.Ref r = Classics.of(t.id);
        if (r == null) return;
        ChapterStatsStore cs = ChapterStatsStore.get(app);
        for (LocalDate d : cs.bookActiveDates(r.bookId)) {
            for (int c = 0; c < r.chapterCount; c++) {
                if (r.chapter >= 0 && c != r.chapter) continue;
                cs.adjustChapterToday(r.bookId, c, d, -cs.chapterToday(r.bookId, c, d));
            }
        }
    }

    /**
     * 经典书的旧曲目账并入分章账（只做一次）：分章账上线前、或只记了曲目账的遍数，
     * 首页看不到、群消息却发过。并入后两处读同一本账。动手前留一份原文件。
     */
    public void mergeClassicHistory() {
        Store store = Store.get(app);
        if (store.classicHistoryMerged) return;
        final ChapterStatsStore cs = ChapterStatsStore.get(app);
        java.util.Map<String, Classics.Ref> named = new java.util.HashMap<>();
        for (Track t : store.tracks) {
            Classics.Ref r = store.ledgerRef(t);
            if (r != null) named.put(t.id, r);
        }
        List<Classics.Top> tops = Classics.missing(store.records, named, cs::chapterToday);
        if (!tops.isEmpty()) {
            File src = new File(app.getFilesDir(), "chapter_stats.json");
            File keep = new File(app.getFilesDir(), "chapter_stats.json.before-merge");
            if (src.exists() && !keep.exists()) {
                try {
                    java.nio.file.Files.copy(src.toPath(), keep.toPath());
                } catch (Exception e) {
                    return; // 留不下原件就先不并，下次启动再试
                }
            }
        }
        for (Classics.Top t : tops) cs.addManual(t.bookId, t.chapter, t.day, t.add);
        store.classicHistoryMerged = true;
        store.saveSettings();
    }

    private void adjustClassic(Classics.Ref r, LocalDate day, int delta) {
        if (r == null || delta == 0) return;
        if (r.chapter >= 0) manualAdjustChapter(r.bookId, r.chapter, day, delta);
        else manualStepWholeBookOn(r.bookId, r.chapterCount, day, delta);
    }

    private void writeChapter(String bookId, int idx, LocalDate day) {
        ChapterStatsStore.get(app).addAuto(bookId, idx, day, 1);
    }

    private void writeTrack(Track t, LocalDate day) {
        Store.get(app).increment(t, day);
    }

    private Track findTrack(String id) {
        if (id == null || id.length() == 0) return null;
        Store store = Store.get(app);
        for (int i = 0; i < store.tracks.size(); i++) {
            Track t = store.tracks.get(i);
            if (t != null && id.equals(t.id)) return t;
        }
        return null;
    }

    private void loadSeen() {
        JSONObject root = readJson(eventFile);
        if (root == null) return;
        JSONArray arr = root.optJSONArray("events");
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject e = arr.optJSONObject(i);
            if (e == null) continue;
            String k = e.optString("dedupKey", "");
            if (k.length() > 0) seen.add(k);
        }
    }

    private void appendEvent(PassMonitor.Event e, LocalDate day) {
        JSONObject root = readJson(eventFile);
        if (root == null) root = new JSONObject();
        JSONArray arr = root.optJSONArray("events");
        if (arr == null) {
            arr = new JSONArray();
            try { root.put("events", arr); } catch (Exception ignored) { return; }
        }
        try {
            JSONObject o = new JSONObject();
            o.put("dedupKey", e.dedupKey);
            o.put("date", day.toString());
            o.put("kind", e.chapter ? "chapter" : "track");
            o.put("bookId", e.bookId == null ? "" : e.bookId);
            o.put("chapter", e.chapterIndex);
            o.put("trackId", e.trackId == null ? "" : e.trackId);
            arr.put(o);
        } catch (Exception ignored) {
            return;
        }
        writeJson(eventFile, root);
    }

    private PassMonitor.Snapshot readSession() {
        JSONObject o = readJson(sessionFile);
        if (o == null) return null;
        PassMonitor.Snapshot s = new PassMonitor.Snapshot();
        s.sessionId = o.optString("sessionId", "");
        s.trackId = o.optString("trackId", "");
        s.bookId = o.optString("bookId", "");
        s.globalOffset = o.optInt("globalOffset", 0);
        s.chapter = o.optInt("chapter", -1);
        s.attempt = o.optInt("attempt", 1);
        s.playId = o.optInt("playId", 1);
        s.passId = o.optString("passId", "");
        s.armed = o.optBoolean("armed", false);
        s.tail = o.optBoolean("tail", false);
        // v1.40.0 末句门现场。旧版快照没有这两项：lsKnown 缺省 false＝按旧口径
        // 补记（升级不丢账），lsPlayed 缺省 false 在 lsKnown=false 时不参与判定。
        s.lsPlayed = o.optBoolean("lsPlayed", false);
        s.lsKnown = o.optBoolean("lsKnown", false);
        s.chapterEmitted = o.optBoolean("chapterEmitted", false);
        s.trackEmitted = o.optBoolean("trackEmitted", false);
        s.single = o.optBoolean("single", false);
        s.pos = o.optLong("pos", -1);
        s.date = o.optString("date", "");
        s.chapterKey = o.optString("chapterKey", "");
        s.trackKey = o.optString("trackKey", "");
        s.sealedTrack = o.optString("sealedTrack", "");
        s.sealedChapter = o.optInt("sealedChapter", -1);
        return s;
    }

    private void writeSession(PassMonitor.Snapshot s) {
        JSONObject o = new JSONObject();
        try {
            o.put("sessionId", s.sessionId == null ? "" : s.sessionId);
            o.put("trackId", s.trackId == null ? "" : s.trackId);
            o.put("bookId", s.bookId == null ? "" : s.bookId);
            o.put("globalOffset", s.globalOffset);
            o.put("chapter", s.chapter);
            o.put("attempt", s.attempt);
            o.put("playId", s.playId);
            o.put("passId", s.passId == null ? "" : s.passId);
            o.put("armed", s.armed);
            o.put("tail", s.tail);
            o.put("lsPlayed", s.lsPlayed);
            o.put("lsKnown", s.lsKnown);
            o.put("chapterEmitted", s.chapterEmitted);
            o.put("trackEmitted", s.trackEmitted);
            o.put("single", s.single);
            o.put("pos", s.pos);
            o.put("date", s.date == null ? "" : s.date);
            o.put("chapterKey", s.chapterKey == null ? "" : s.chapterKey);
            o.put("trackKey", s.trackKey == null ? "" : s.trackKey);
            o.put("sealedTrack", s.sealedTrack == null ? "" : s.sealedTrack);
            o.put("sealedChapter", s.sealedChapter);
        } catch (Exception ignored) {
            return;
        }
        writeJson(sessionFile, o);
    }

    private JSONObject readJson(File file) {
        if (file == null || !file.exists()) return null;
        try {
            FileInputStream in = new FileInputStream(file);
            byte[] buf = new byte[(int) file.length()];
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n < 0) break;
                off += n;
            }
            in.close();
            if (off <= 0) return null;
            return new JSONObject(new String(buf, 0, off, StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            return null;
        }
    }

    private void writeJson(File file, JSONObject o) {
        try {
            byte[] bytes = o.toString().getBytes(StandardCharsets.UTF_8);
            File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            out.write(bytes);
            out.close();
            if (!tmp.renameTo(file)) {
                FileOutputStream out2 = new FileOutputStream(file);
                out2.write(bytes);
                out2.close();
                tmp.delete();
            }
        } catch (Exception ignored) {
        }
    }
}
