package com.ti.songdu;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import android.util.Base64;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * v1.14.0 在线书库数据层（无 UI；书库页 BookstoreActivity 与主页删书路由共用）。
 *
 * 数据来源：Gitee 私有仓——总目录仓 catalog.json 给书目与每本书的文件清单
 * （path/role/size/md5/durationMs），一本书一个仓。取文件只走 contents API
 * 返回的 base64 content 流式解码落盘（实测 download_url 与 raw 直链对仓库级
 * 令牌一律 403，禁用）；列目录只用于清单，不取文件体。
 *
 * 落盘与注册：整本先下到 files/books_staging/&lt;bookId&gt;/，逐文件验 size
 * 与 md5，全齐才逐文件合并移入 files/books/&lt;bookId&gt;/ 并注册曲目。
 * v1.14.1 起 staging 跨失败保留：单文件失败自动重试（间隔递增），整本最终
 * 失败也不清 staging——用户再点下载时已验过的文件直接复用、只补缺失的，
 * 不从零开始。下载书的曲目 id 沿用预置口径（preset-zhongyong-full /
 * preset-lunyu-NN），records 按 id 绑定、与预置时代无缝衔接。
 *
 * 删书红线：只删本地文件与曲目条目，records.json 一律不动——阅读时长与
 * 历史记录保留，重新下载后按同一 id 自动接回；条目上的「此前已读」与改过的
 * 名字经 Store.removeTracks 存档、下载时接回。
 */
public final class Bookstore {

    private Bookstore() {
    }

    // ---------- 清单模型 ----------
    public static class PackFile {
        public String path;
        public String role;
        public long size;
        public String md5;
        public long durationMs;
    }

    public static class Book {
        public String id;
        public String title;
        public String repo;
        public long totalSize;
        public final List<PackFile> files = new ArrayList<>();
    }

    public static class BookStatus {
        /** 期望曲目数 / 已在列表中的曲目数 */
        public int totalTracks;
        public int presentTracks;
        /** 内容包已在本地（books 目录） */
        public boolean contentOk;

        public boolean isDownloaded() {
            return totalTracks > 0 && presentTracks >= totalTracks && contentOk;
        }

        public boolean isNone() {
            return presentTracks <= 0 && !contentOk;
        }
    }

    public interface ProgressListener {
        void onProgress(long doneBytes, long totalBytes);

        void onDone(boolean ok, String error);

        /** v1.14.1：某文件第 attempt 次尝试（2 起）开始前回调，供界面显示重试提示 */
        void onFileRetry(String path, int attempt, int maxAttempts, String reason);
    }

    /** v1.14.1：单文件下载尝试上限（首次＋3 次重试）与重试间隔（递增） */
    private static final int MAX_FILE_ATTEMPTS = 4;
    private static final long[] RETRY_DELAYS_MS = {2000, 5000, 10000};

    /** 下载串行执行（大文件 base64 解码吃内存，多本同时下只会互相拖慢） */
    private static final ExecutorService DL_EXEC = Executors.newSingleThreadExecutor();
    private static final Set<String> DOWNLOADING = Collections.synchronizedSet(new HashSet<>());

    public static boolean isDownloading(String bookId) {
        return DOWNLOADING.contains(bookId);
    }

    // ---------- 路径 ----------
    public static File booksRoot(Context ctx) {
        return new File(ctx.getFilesDir(), "books");
    }

    public static File bookDir(Context ctx, String bookId) {
        return new File(booksRoot(ctx), bookId);
    }

    public static File stagingDir(Context ctx, String bookId) {
        return new File(ctx.getFilesDir(), "books_staging/" + bookId);
    }

    public static File contentFile(Context ctx, String bookId) {
        return new File(bookDir(ctx, bookId), "content/" + bookId + ".json");
    }

    public static File notesFile(Context ctx, String bookId) {
        return new File(bookDir(ctx, bookId), "notes/" + bookId + "_notes.json");
    }

    // ---------- 目录拉取 ----------
    /** 后台线程调用：经 contents API 取 catalog.json 并解析；失败抛异常（带可读信息） */
    public static List<Book> fetchCatalog(Context ctx) throws Exception {
        File tmp = new File(ctx.getCacheDir(), "catalog_dl.json");
        downloadContentsFile(StoreConfig.CATALOG_REPO, "catalog.json", tmp, null, null);
        String text = readText(tmp);
        tmp.delete();
        return parseCatalog(text);
    }

    public static List<Book> parseCatalog(String json) throws Exception {
        JSONObject root = new JSONObject(json);
        JSONArray arr = root.getJSONArray("books");
        List<Book> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            Book b = new Book();
            b.id = o.getString("id");
            b.title = o.optString("title", b.id);
            b.repo = o.getString("repo");
            b.totalSize = o.optLong("totalSize", 0);
            JSONArray fs = o.getJSONArray("files");
            for (int k = 0; k < fs.length(); k++) {
                JSONObject fo = fs.getJSONObject(k);
                PackFile pf = new PackFile();
                pf.path = fo.getString("path");
                pf.role = fo.optString("role", "");
                pf.size = fo.optLong("size", 0);
                pf.md5 = fo.isNull("md5") ? null : fo.optString("md5", null);
                pf.durationMs = fo.isNull("durationMs") ? 0 : fo.optLong("durationMs", 0);
                b.files.add(pf);
            }
            out.add(b);
        }
        return out;
    }

    // ---------- 曲目规格（书 → 期望曲目） ----------
    /** 《论语》二十篇篇名（与预置时代一致：繁体篇名＋第几） */
    private static final String[] LUNYU_TITLES = {
            "學而第一", "為政第二", "八佾第三", "里仁第四", "公冶長第五",
            "雍也第六", "述而第七", "泰伯第八", "子罕第九", "鄉黨第十",
            "先進第十一", "顏淵第十二", "子路第十三", "憲問第十四", "衛靈公第十五",
            "季氏第十六", "陽貨第十七", "微子第十八", "子張第十九", "堯曰第二十"};

    public static class TrackSpec {
        public String trackId;
        public String title;
        public String group;
        public String audioPath;
        public long durationMs;
    }

    public static List<TrackSpec> trackSpecs(Book b) {
        List<PackFile> audios = new ArrayList<>();
        for (PackFile pf : b.files) if ("audio".equals(pf.role)) audios.add(pf);
        Collections.sort(audios, new Comparator<PackFile>() {
            @Override
            public int compare(PackFile a, PackFile c) {
                return a.path.compareTo(c.path);
            }
        });
        List<TrackSpec> out = new ArrayList<>();
        if ("zhongyong".equals(b.id) && audios.size() == 1) {
            TrackSpec s = new TrackSpec();
            s.trackId = "preset-zhongyong-full";
            s.title = "《中庸》";
            s.group = null;
            s.audioPath = audios.get(0).path;
            s.durationMs = audios.get(0).durationMs;
            out.add(s);
            return out;
        }
        if ("lunyu".equals(b.id) && !audios.isEmpty()) {
            for (PackFile pf : audios) {
                int n = lunyuNumber(pf.path);
                if (n < 1 || n > 20) continue;
                TrackSpec s = new TrackSpec();
                s.trackId = String.format(Locale.ROOT, "preset-lunyu-%02d", n);
                s.title = LUNYU_TITLES[n - 1];
                s.group = "论语";
                s.audioPath = pf.path;
                s.durationMs = pf.durationMs;
                out.add(s);
            }
            return out;
        }
        // 通用书（未来新增经典）：每段音频一曲，contentId 绑定内容包
        for (int i = 0; i < audios.size(); i++) {
            TrackSpec s = new TrackSpec();
            s.trackId = "store-" + b.id + "-" + (i + 1);
            s.title = audios.size() > 1 ? "《" + b.title + "》" + (i + 1) : "《" + b.title + "》";
            s.group = audios.size() > 1 ? b.title : null;
            s.audioPath = audios.get(i).path;
            s.durationMs = audios.get(i).durationMs;
            out.add(s);
        }
        return out;
    }

    private static int lunyuNumber(String path) {
        try {
            int a = path.lastIndexOf('_');
            int d = path.lastIndexOf('.');
            return Integer.parseInt(path.substring(a + 1, d));
        } catch (Exception e) {
            return -1;
        }
    }

    /** 曲目 → 所属书库 bookId；不属于任何书库书（内置《大学》、用户自加）时返回 null */
    public static String bookIdOfTrack(Track t) {
        if (t == null) return null;
        if ("preset-zhongyong-full".equals(t.id)) return "zhongyong";
        if (t.id != null && t.id.startsWith("preset-lunyu-")) return "lunyu";
        if (t.id != null && t.id.startsWith("store-")) {
            String rest = t.id.substring("store-".length());
            int dash = rest.lastIndexOf('-');
            return dash > 0 ? rest.substring(0, dash) : rest;
        }
        if (t.uri != null) {
            String marker = "/books/";
            int i = t.uri.indexOf(marker);
            if (i >= 0) {
                int j = t.uri.indexOf('/', i + marker.length());
                if (j > i) return t.uri.substring(i + marker.length(), j);
            }
        }
        return null;
    }

    public static String bookTitleOf(String bookId) {
        if ("zhongyong".equals(bookId)) return "《中庸》";
        if ("lunyu".equals(bookId)) return "《论语》";
        return "《" + bookId + "》";
    }

    // ---------- 状态 ----------
    public static BookStatus status(Context ctx, Store store, Book b) {
        BookStatus st = new BookStatus();
        List<TrackSpec> specs = trackSpecs(b);
        st.totalTracks = specs.size();
        int present = 0;
        for (TrackSpec s : specs) if (store.findTrack(s.trackId) != null) present++;
        st.presentTracks = present;
        File cf = contentFile(ctx, b.id);
        st.contentOk = cf.exists() && cf.length() > 0;
        return st;
    }

    // ---------- 下载 ----------
    /**
     * 在下载线程池里执行整本下载（串行排队）。流程：staging 落盘（单文件失败
     * 自动重试、已验过的文件跨次复用）→ 逐文件验 size+md5 → 逐文件合并装入
     * books 目录 → 注册缺失曲目。已在列表里的曲目若其音频文件大小与清单一致
     * （老用户预置副本迁移来的同一母带），音频跳过不重下、只补文字侧文件。
     * 失败时不注册、不动 books 目录与旧数据，staging 保留供下次续下。
     */
    public static void downloadBookAsync(final Context ctx, final Book book,
                                         final ProgressListener pl) {
        final Context app = ctx.getApplicationContext();
        if (!DOWNLOADING.add(book.id)) {
            if (pl != null) pl.onDone(false, "这本书正在下载中");
            return;
        }
        DL_EXEC.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    downloadBook(app, book, pl);
                    if (pl != null) pl.onDone(true, null);
                } catch (Exception e) {
                    if (pl != null) pl.onDone(false, readableError(e));
                } finally {
                    DOWNLOADING.remove(book.id);
                }
            }
        });
    }

    private static void downloadBook(Context ctx, Book book, ProgressListener pl) throws Exception {
        Store store = Store.get(ctx);
        List<TrackSpec> specs = trackSpecs(book);
        File staging = stagingDir(ctx, book.id);
        // v1.14.1：不再一上来就删 staging（旧版开头与失败时都整目录删除——任何
        // 一次中途断流＝整本作废、下次从零开始；十几 MB 的单个响应经 VPN 绕路
        // 反复中途死，正是「总是下到一半停」的成因）。跨失败保留，靠下面的
        // size+md5 复查区分「已下好」与「半截」，半截文件不会误当成品。
        if (!staging.exists() && !staging.mkdirs() && !staging.exists()) {
            throw new Exception("无法创建下载目录");
        }

        // 分拣：音频若已有同尺寸的曲目文件（迁移副本）在，不重下；在 staging
        // 里已验过（size+md5）的文件计入进度基线、直接复用；其余排队下载。
        // 总字节口径＝本次要落盘的全部文件（复用＋待下），进度不从 0 起。
        List<PackFile> toFetch = new ArrayList<>();
        long total = 0;
        final long[] done = {0};
        for (PackFile pf : book.files) {
            if ("audio".equals(pf.role) && existingAudioMatches(store, specs, pf)) continue;
            total += pf.size;
            if (verifyStagedFile(pf, new File(staging, pf.path))) {
                done[0] += pf.size;
            } else {
                toFetch.add(pf);
            }
        }
        final long totalBytes = total;
        if (pl != null) pl.onProgress(Math.min(done[0], totalBytes), totalBytes);
        // chunkPl 收到的是每段解码字节数（增量），累加即整本进度；本次尝试的
        // 增量单独记账，尝试失败时从总进度回退（那截随重下作废，不重复计）
        final long[] attemptDelta = {0};
        ProgressListener chunkPl = pl == null ? null : new ProgressListener() {
            @Override
            public void onProgress(long d, long t) {
                done[0] += d;
                attemptDelta[0] += d;
                pl.onProgress(Math.min(done[0], totalBytes), totalBytes);
            }

            @Override
            public void onDone(boolean ok, String error) {
            }

            @Override
            public void onFileRetry(String path, int attempt, int maxAttempts, String reason) {
            }
        };

        for (PackFile pf : toFetch) {
            File dest = new File(staging, pf.path);
            if (dest.getParentFile() != null) dest.getParentFile().mkdirs();
            Exception last = null;
            for (int attempt = 1; attempt <= MAX_FILE_ATTEMPTS; attempt++) {
                if (attempt > 1) {
                    if (pl != null) {
                        pl.onFileRetry(pf.path, attempt, MAX_FILE_ATTEMPTS, readableError(last));
                    }
                    sleepRetry(RETRY_DELAYS_MS[attempt - 2]);
                }
                attemptDelta[0] = 0;
                try {
                    MessageDigest md = MessageDigest.getInstance("MD5");
                    long written = downloadContentsFile(book.repo, pf.path, dest, md, chunkPl);
                    if (written != pf.size) {
                        throw new Exception(pf.path + " 大小不对（" + written + "/" + pf.size + "）");
                    }
                    if (pf.md5 != null && !pf.md5.equalsIgnoreCase(hex(md.digest()))) {
                        throw new Exception(pf.path + " 校验失败（md5 不符）");
                    }
                    last = null;
                    break;
                } catch (Exception e) {
                    last = e;
                    done[0] = Math.max(0, done[0] - attemptDelta[0]);
                    if (pl != null) pl.onProgress(Math.min(done[0], totalBytes), totalBytes);
                }
            }
            if (last != null) {
                // staging 原样保留：已验过的文件不删，用户再点下载从本文件续起
                throw new Exception(pf.path + " 下载失败（已重试 " + MAX_FILE_ATTEMPTS
                        + " 次）：" + readableError(last));
            }
        }

        // 装入：逐文件合并移入 books/<bookId>。旧版是整目录替换——staging 里没有
        // 被 existingAudioMatches 跳过的音频（迁移副本在 books 目录外另存）；当
        // 一本书有部分曲目被用户从列表删过时，仍在列表中的曲目音频会被整目录
        // 替换连带删掉而条目保留，书静默损坏。合并装入只覆盖 staging 里有的文件。
        File target = bookDir(ctx, book.id);
        if (!target.exists() && !target.mkdirs() && !target.exists()) {
            throw new Exception("无法创建书籍目录");
        }
        moveRecursive(staging, target);
        deleteRecursive(staging);

        // 注册缺失曲目（已在列表的一律不动：位置、进度、改过的名字都保留）
        int insertAt = -1;
        for (int i = 0; i < store.tracks.size(); i++) {
            Track t = store.tracks.get(i);
            if ("preset-daxue-full".equals(t.id) || bookIdOfTrack(t) != null) {
                insertAt = Math.max(insertAt, i + 1);
            }
        }
        if (insertAt < 0) insertAt = store.tracks.size();
        boolean changed = false;
        for (TrackSpec s : specs) {
            if (store.findTrack(s.trackId) != null) continue;
            File audio = new File(target, s.audioPath);
            long dur = s.durationMs > 0 ? s.durationMs : fileDurationMs(audio.getAbsolutePath());
            Track t = new Track(s.trackId, audio.getAbsolutePath(), s.title,
                    "在线书库", dur, 0, 0, Track.KIND_FILE);
            t.group = s.group;
            t.contentId = book.id;
            store.tracks.add(insertAt++, store.revive(t));
            changed = true;
        }
        if (changed) store.saveTracks();
        ContentRepo.invalidate(book.id);
    }

    /** v1.14.1：staging 里的文件是否已完整下好（大小对得上且 md5 对得上；
     *  清单无 md5 时只看大小）。半截/损坏文件一律判否、排队重下 */
    private static boolean verifyStagedFile(PackFile pf, File f) {
        try {
            if (f == null || !f.isFile() || f.length() != pf.size) return false;
            if (pf.md5 == null) return true;
            return pf.md5.equalsIgnoreCase(md5OfFile(f));
        } catch (Exception e) {
            return false;
        }
    }

    private static String md5OfFile(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("MD5");
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        } finally {
            in.close();
        }
        return hex(md.digest());
    }

    /** v1.14.1：把 src 逐文件移入 dst（同卷 rename，失败退化为拷贝＋删源）；
     *  dst 里 staging 没有的文件原样保留（合并装入，见 downloadBook 装入段） */
    private static void moveRecursive(File src, File dst) throws Exception {
        if (src.isDirectory()) {
            if (!dst.exists() && !dst.mkdirs() && !dst.exists()) {
                throw new Exception("无法创建目录 " + dst.getName());
            }
            File[] kids = src.listFiles();
            if (kids != null) for (File k : kids) moveRecursive(k, new File(dst, k.getName()));
            return;
        }
        if (dst.getParentFile() != null && !dst.getParentFile().exists()) {
            dst.getParentFile().mkdirs();
        }
        if (dst.exists() && !dst.delete()) throw new Exception("无法替换旧文件 " + dst.getName());
        if (!src.renameTo(dst)) {
            copyRecursive(src, dst);
            src.delete();
        }
    }

    private static void sleepRetry(long ms) throws Exception {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Exception("下载被中断");
        }
    }

    /** 已有曲目（按规格 id）的文件大小与清单一致 → 这段音频不用重下 */
    private static boolean existingAudioMatches(Store store, List<TrackSpec> specs, PackFile pf) {
        for (TrackSpec s : specs) {
            if (!s.audioPath.equals(pf.path)) continue;
            Track t = store.findTrack(s.trackId);
            if (t == null || t.uri == null) return false;
            File f = new File(t.uri);
            return f.exists() && f.length() == pf.size;
        }
        return false;
    }

    // ---------- 删书（只删文件与条目，绝不动 records） ----------
    public static void deleteBook(Context ctx, Store store, String bookId) {
        PlayerService svc = PlayerService.instance;
        if (svc != null && svc.current != null && bookId.equals(bookIdOfTrack(svc.current))) {
            Intent i = new Intent(ctx, PlayerService.class).setAction(PlayerService.ACTION_STOP);
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i);
                else ctx.startService(i);
            } catch (Exception ignored) {
            }
        }
        File dir = bookDir(ctx, bookId);
        List<File> extra = new ArrayList<>();
        List<Track> gone = new ArrayList<>();
        for (Track t : store.tracks) {
            if (!bookId.equals(bookIdOfTrack(t))) continue;
            gone.add(t);
            if (t.isFile() && t.uri != null) {
                File f = new File(t.uri);
                // 迁移来的预置副本音频不在 books 目录里，一并删（它就是这本书的本地文件）
                if (!isUnder(f, dir)) extra.add(f);
            }
        }
        store.removeTracks(gone);
        deleteRecursive(dir);
        deleteRecursive(stagingDir(ctx, bookId));
        for (File f : extra) {
            try {
                if (f.exists()) f.delete();
            } catch (Exception ignored) {
            }
        }
        ContentRepo.invalidate(bookId);
    }

    /** 删书确认框（书库页与主页共用；文案为定案口径，不许改动核心句） */
    public static void confirmDeleteBook(final Activity act, final String bookId,
                                         final Runnable onDone) {
        new AlertDialog.Builder(act)
                .setTitle("删除" + bookTitleOf(bookId) + "？")
                .setMessage("只删除本地文件，阅读时长和历史记录不会删除，需要时随时可以重新下载。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (d, w) -> {
                    deleteBook(act, Store.get(act), bookId);
                    Toast.makeText(act, "已删除" + bookTitleOf(bookId) + "（记录保留）",
                            Toast.LENGTH_SHORT).show();
                    if (onDone != null) onDone.run();
                })
                .show();
    }

    // ---------- contents API 取文件（流式 base64 解码） ----------
    private static final String B64_ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/=";

    /**
     * 经 Gitee contents API 取一个文件：响应是约文件 4/3 大小的 JSON，content
     * 字段为 base64。本方法流式扫描响应、边读边解码写盘，不整表解析、不留
     * 多份大拷贝（13MB 级响应实测可完整取回并 md5 对上母本）。
     * 返回写入字节数；md 不为 null 时同步喂入摘要；chunkPl 不为 null 时按解码
     * 字节数回调进度（t 参数无意义，调用方按整本口径换算）。
     */
    public static long downloadContentsFile(String repo, String path, File dest,
                                              MessageDigest md, ProgressListener chunkPl) throws Exception {
        String token = StoreConfig.TOKEN;
        if (token == null || token.isEmpty()) throw new Exception("缺少书库令牌（构建时未注入）");
        String url = StoreConfig.API_BASE + "/repos/" + StoreConfig.OWNER + "/" + repo
                + "/contents/" + encodePath(path)
                + "?access_token=" + URLEncoder.encode(token, "UTF-8") + "&ref=master";
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        // v1.14.1：读超时 120s → 30s，兼作「看门狗」——HttpURLConnection 的读
        // 超时按每次 read 调用计：连续 30 秒没有任何新字节到达即抛
        // SocketTimeoutException 断开当前文件（由 downloadBook 的单文件重试
        // 接住重下）。旧版 120s 下细流假活/中途死连接要干等两分钟才失败，
        // 且失败即整本作废，用户看到的就是「下到一半停住不动」。
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "Shixi-Android");
        return streamBase64Content(c, path, dest, md, chunkPl);
    }

    /**
     * 经 Gitee git blobs API 按 sha 取一个文件：响应 JSON 的 content 同样是
     * base64，解码逻辑与 contents 路线共用。
     * v1.20.1 新增，专供识读模型下载：contents 路线实测会对个别 2MiB 分片
     * 定点截断（如 part007 三次都少 187,678 字节、重试永假），blob 路线同片
     * 完整通过——模型这种上百分片的大文件改走 blob，书库小文件仍走 contents。
     */
    public static long downloadBlobFile(String repo, String sha, File dest,
                                        MessageDigest md, ProgressListener chunkPl) throws Exception {
        String token = StoreConfig.TOKEN;
        if (token == null || token.isEmpty()) throw new Exception("缺少书库令牌（构建时未注入）");
        String url = StoreConfig.API_BASE + "/repos/" + StoreConfig.OWNER + "/" + repo
                + "/git/blobs/" + sha
                + "?access_token=" + URLEncoder.encode(token, "UTF-8");
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "Shixi-Android");
        return streamBase64Content(c, "blob " + sha, dest, md, chunkPl);
    }

    /** contents/blob 两路共用的响应流式 base64 解码写盘（原 downloadContentsFile 主体） */
    private static long streamBase64Content(HttpURLConnection c, String label, File dest,
                                            MessageDigest md, ProgressListener chunkPl) throws Exception {
        int code = c.getResponseCode();
        if (code != 200) {
            String err = readText(c.getErrorStream());
            c.disconnect();
            throw new Exception("下载 " + label + " 失败（HTTP " + code + "）"
                    + (err != null && !err.isEmpty() ? "：" + trimMsg(err) : ""));
        }
        InputStream in = c.getInputStream();
        FileOutputStream out = new FileOutputStream(dest);
        long written = 0;
        try {
            ByteReader br = new ByteReader(in);
            // 阶段 0：找到 "content" 键；阶段 1：跳到值的起始引号后
            if (!seekContentValue(br)) throw new Exception("响应里没有 content 字段（" + label + "）");
            byte[] acc = new byte[70000];
            int accLen = 0;
            boolean end = false;
            while (!end) {
                int ch = br.read();
                if (ch < 0) throw new Exception("响应中途断开（" + label + "）");
                if (ch == '\\') { // JSON 转义（如 \n）：两字节都跳过
                    br.read();
                    continue;
                }
                if (ch == '"') break;
                if (B64_ALPHABET.indexOf(ch) < 0) continue;
                acc[accLen++] = (byte) ch;
                if (accLen >= 65536) { // 65536 是 4 的倍数，整段解码
                    byte[] dec = Base64.decode(acc, 0, 65536, Base64.NO_WRAP);
                    out.write(dec);
                    if (md != null) md.update(dec);
                    written += dec.length;
                    if (chunkPl != null) chunkPl.onProgress(dec.length, 0);
                    int rem = accLen - 65536;
                    System.arraycopy(acc, 65536, acc, 0, rem);
                    accLen = rem;
                }
            }
            if (accLen > 0) {
                byte[] dec = Base64.decode(acc, 0, accLen, Base64.DEFAULT);
                out.write(dec);
                if (md != null) md.update(dec);
                written += dec.length;
                if (chunkPl != null) chunkPl.onProgress(dec.length, 0);
            }
        } finally {
            try {
                out.close();
            } catch (Exception ignored) {
            }
            try {
                in.close();
            } catch (Exception ignored) {
            }
            c.disconnect();
        }
        return written;
    }

    /** 在 JSON 字节流里定位 "content" 的值起始引号之后；成功返回 true */
    private static boolean seekContentValue(ByteReader br) throws Exception {
        String key = "\"content\"";
        int matched = 0;
        int ch;
        while ((ch = br.read()) >= 0) {
            if (ch == key.charAt(matched)) {
                matched++;
                if (matched == key.length()) break;
            } else {
                matched = ch == '"' ? 1 : 0;
            }
        }
        if (matched < key.length()) return false;
        // 跳过冒号与空白，停在值引号之后
        while ((ch = br.read()) >= 0) {
            if (ch == '"') return true;
        }
        return false;
    }

    /** 带缓冲的逐字节读取（只用于 JSON 头部定位与 base64 串扫描，吞吐足够） */
    private static class ByteReader {
        private final InputStream in;
        private final byte[] buf = new byte[32768];
        private int pos = 0;
        private int len = 0;

        ByteReader(InputStream in) {
            this.in = in;
        }

        int read() throws Exception {
            if (pos >= len) {
                len = in.read(buf);
                pos = 0;
                if (len < 0) return -1;
            }
            return buf[pos++] & 0xFF;
        }
    }

    private static String encodePath(String path) throws Exception {
        String[] parts = path.split("/");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append('/');
            sb.append(URLEncoder.encode(parts[i], "UTF-8").replace("+", "%20"));
        }
        return sb.toString();
    }

    // ---------- 小工具 ----------
    static String readText(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[(int) f.length()];
            int n = 0;
            while (n < buf.length) {
                int r = in.read(buf, n, buf.length - n);
                if (r < 0) break;
                n += r;
            }
            return new String(buf, 0, n, "UTF-8");
        } finally {
            in.close();
        }
    }

    private static String readText(InputStream in) {
        if (in == null) return null;
        try {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            return new String(bos.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return null;
        }
    }

    private static String trimMsg(String s) {
        String t = s.replaceAll("\\s+", " ").trim();
        return t.length() > 120 ? t.substring(0, 120) : t;
    }

    private static String readableError(Exception e) {
        String m = e.getMessage();
        return m != null && !m.isEmpty() ? m : "网络或服务器异常，请重试";
    }

    static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) sb.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
        return sb.toString();
    }

    static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursive(k);
        }
        f.delete();
    }

    private static void copyRecursive(File src, File dst) throws Exception {
        if (src.isDirectory()) {
            if (!dst.exists()) dst.mkdirs();
            File[] kids = src.listFiles();
            if (kids != null) for (File k : kids) copyRecursive(k, new File(dst, k.getName()));
            return;
        }
        FileInputStream in = new FileInputStream(src);
        FileOutputStream out = new FileOutputStream(dst);
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        out.close();
        in.close();
    }

    private static boolean isUnder(File f, File dir) {
        String fp = f.getAbsolutePath();
        String dp = dir.getAbsolutePath();
        return fp.equals(dp) || fp.startsWith(dp + File.separator);
    }

    private static long fileDurationMs(String path) {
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
}
