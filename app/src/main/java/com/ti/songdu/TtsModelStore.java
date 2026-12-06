package com.ti.songdu;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 本地语音模型仓（v1.45.0）：Kokoro 多语版 int8（kokoro-int8-multi-lang
 * -v1_1，中英混读，Apache-2.0），十件共约 190.6MB，不进 APK，按需下载
 * 到 files/tts-model/。
 *
 * 机制照识读 {@code AsrModelStore} 同一套（同仓 shixi-models、同令牌、
 * git trees 索引＋git blobs 通道、清单 kokoro 段与内置校验值逐项核对、
 * 2MiB 分片落盘续传、逐片验 md5、拼合验整件 size＋md5、前置阶段 90 秒
 * 总时长上限）。与识读侧的差异只有两处：①只有一个文件集，无 HF 兜底
 * （上游是整包 tar.bz2、无逐文件直链，失败就如实报错重试）；②两件是
 * zip 包（espeak-ng-data／dict），落盘后解压到同名子目录、验标记文件
 * 后删 zip 省空间——就绪判定对 zip 件看解压标记，不看 zip 本体。
 *
 * 下载量口径：上游 tar.bz2 本身约 147MB（bzip2 压得狠）；走本仓分片
 * 通道按原文件逐件传（onnx/voices 近乎不可压），实际下载约 190.6MB，
 * 设置与文案按 190.6MB 的实数写，不拿上游压缩包大小冒充。
 */
public final class TtsModelStore {

    public static final class ModelFile {
        public final String name;
        public final long size;
        public final String md5;
        public final String extractTo;

        ModelFile(String name, long size, String md5, String extractTo) {
            this.name = name;
            this.size = size;
            this.md5 = md5;
            this.extractTo = extractTo;
        }
    }

    public static final ModelFile[] FILES = {
            new ModelFile("model.int8.onnx", 114299010L, "a21ff1c0248269580698be8735272f9e", null),
            new ModelFile("voices.bin", 53790720L, "e8ce4d88460a380e48ddb5e4263a49e2", null),
            new ModelFile("lexicon-us-en.txt", 5956885L, "2a81179a24887b3e69006c34aea7c2be", null),
            new ModelFile("lexicon-zh.txt", 2119465L, "0bd249482642dc036f0fc1f36be3e239", null),
            new ModelFile("tokens.txt", 1111L, "0ed710184a1ece5a4fd565e28f5062bb", null),
            new ModelFile("date-zh.fst", 59154L, "890614d590edb97bd4d8f5d1bc1f5716", null),
            new ModelFile("number-zh.fst", 64482L, "dae4cf36435bf851298fa4e45120575b", null),
            new ModelFile("phone-zh.fst", 88630L, "8060ff7b81c8726bae4dadeb431212f0", null),
            new ModelFile("espeak-ng-data.zip", 9014002L, "2a93db18eddc1bda988b158baef86896",
                    KokoroConfigPlan.ESPEAK_DIR),
            new ModelFile("dict.zip", 5218274L, "be79a8a86bb0f8052c954e65b1eaf128",
                    KokoroConfigPlan.DICT_DIR),
    };

    public static final long TOTAL_BYTES;

    static {
        long t = 0;
        for (ModelFile f : FILES) t += f.size;
        TOTAL_BYTES = t;
    }

    private static final String MODELS_REPO = "shixi-models";
    private static final String MANIFEST_PATH = "model-manifest.json";
    private static final int GITEE_ATTEMPTS = 3;
    private static final long[] GITEE_RETRY_DELAYS_MS = {2000, 5000};
    private static final String TAG = "TtsModelStore";
    private static final long STAGE_TIMEOUT_MS = 90_000;

    public interface Callback {
        void onProgress(long done, long total);

        void onDone();

        void onError(String message);
    }

    // ---------- 活动下载状态（UI 订阅，与 AsrModelStore 同形态） ----------

    public static final class DlState {
        public volatile boolean running;
        public volatile long done, total;
        public volatile boolean failed, cancelled;
        public volatile String error;
        public volatile boolean preparing;
    }

    public static volatile DlState active;
    private static volatile boolean cancelRequested;

    public interface StateListener {
        void onState(DlState s);
    }

    private static final CopyOnWriteArrayList<StateListener> STATE_LISTENERS =
            new CopyOnWriteArrayList<>();

    public static void addStateListener(StateListener l) {
        if (!STATE_LISTENERS.contains(l)) STATE_LISTENERS.add(l);
        DlState s = active;
        if (s != null) l.onState(s);
    }

    public static void removeStateListener(StateListener l) {
        STATE_LISTENERS.remove(l);
    }

    private static void publishState() {
        DlState s = active;
        if (s == null) return;
        for (StateListener l : STATE_LISTENERS) l.onState(s);
    }

    public static boolean isDownloading() {
        DlState s = active;
        return s != null && s.running;
    }

    public static void cancelActiveDownload() {
        if (isDownloading()) cancelRequested = true;
    }

    private static final class Cancelled extends Exception {
    }

    private static void checkCancelled() throws Cancelled {
        if (cancelRequested) throw new Cancelled();
    }

    private static volatile long stageDeadlineMs;

    private static final class StageTimeout extends Exception {
        StageTimeout() {
            super("获取文件清单超时，请检查网络后重试");
        }
    }

    private static void checkStageDeadline() throws StageTimeout {
        if (stageDeadlineMs > 0 && System.currentTimeMillis() > stageDeadlineMs) {
            throw new StageTimeout();
        }
    }

    // ---------- 就绪判定与目录 ----------

    public static File dir(Context ctx) {
        return new File(ctx.getFilesDir(), "tts-model");
    }

    public static File file(Context ctx, String name) {
        return new File(dir(ctx), name);
    }

    private static boolean plainReady(Context ctx, ModelFile f) {
        File pf = file(ctx, f.name);
        return pf.exists() && pf.length() == f.size;
    }

    private static boolean extractedReady(Context ctx, ModelFile f) {
        if (KokoroConfigPlan.ESPEAK_DIR.equals(f.extractTo)) {
            return KokoroConfigPlan.espeakReady(dir(ctx));
        }
        if (KokoroConfigPlan.DICT_DIR.equals(f.extractTo)) {
            return KokoroConfigPlan.dictReady(dir(ctx));
        }
        return false;
    }

    /** 单件就绪：普通件看本体大小；zip 件看解压标记（zip 解压后即删） */
    public static boolean fileReady(Context ctx, ModelFile f) {
        return f.extractTo == null ? plainReady(ctx, f) : extractedReady(ctx, f);
    }

    public static boolean isReady(Context ctx) {
        for (ModelFile f : FILES) if (!fileReady(ctx, f)) return false;
        return true;
    }

    /** 已落盘可计入进度的字节（zip 件以解压完成计全额） */
    public static long presentBytes(Context ctx) {
        long done = 0;
        for (ModelFile f : FILES) if (fileReady(ctx, f)) done += f.size;
        return done;
    }

    /** 模型目录实际占用（设置页删除提示用） */
    public static long dirBytes(Context ctx) {
        return dirBytes(dir(ctx));
    }

    private static long dirBytes(File f) {
        if (!f.exists()) return 0;
        if (f.isFile()) return f.length();
        long sum = 0;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) sum += dirBytes(k);
        return sum;
    }

    /** 删除整个本地语音模型（先释放引擎，避免删到一半引擎还在读） */
    public static void deleteAll(Context ctx) {
        KokoroEngine.releaseShared();
        deleteRecursive(dir(ctx));
    }

    private static void deleteRecursive(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursive(k);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    // ---------- 音色偏好（reader_prefs，与 AI 侧同卷） ----------

    private static final String KEY_SID = "ttsKokoroSid";

    public static int voiceSid(Context ctx) {
        int sid = ctx.getSharedPreferences(AiChatPanel.PREF, Context.MODE_PRIVATE)
                .getInt(KEY_SID, KokoroVoices.DEFAULT_SID);
        return KokoroVoices.isChineseSid(sid) ? sid : KokoroVoices.DEFAULT_SID;
    }

    public static void setVoiceSid(Context ctx, int sid) {
        ctx.getSharedPreferences(AiChatPanel.PREF, Context.MODE_PRIVATE)
                .edit().putInt(KEY_SID, sid).apply();
    }

    // ---------- 进度跟踪 ----------

    private static final class Tracker {
        final Callback cb;
        final DlState state;
        final long total;
        long done;
        long attemptDelta;

        Tracker(long credited, long total, Callback cb, DlState state) {
            this.done = credited;
            this.total = total;
            this.cb = cb;
            this.state = state;
        }

        synchronized void addDelta(long d) {
            done += d;
            attemptDelta += d;
            fire();
        }

        synchronized void rollbackAttempt() {
            done = Math.max(0, done - attemptDelta);
            attemptDelta = 0;
            fire();
        }

        synchronized void resetAttempt() {
            attemptDelta = 0;
        }

        synchronized void complete() {
            done = total;
            fire();
        }

        void fire() {
            long d, t;
            synchronized (this) {
                d = Math.min(done, total);
                t = total;
            }
            if (state != null) {
                state.done = d;
                state.total = t;
                publishState();
            }
            if (cb != null) cb.onProgress(d, t);
        }
    }

    private static Bookstore.ProgressListener chunkTo(final Tracker tr) {
        return new Bookstore.ProgressListener() {
            @Override
            public void onProgress(long d, long t) {
                tr.addDelta(d);
            }

            @Override
            public void onDone(boolean ok, String error) {
            }

            @Override
            public void onFileRetry(String path, int attempt, int maxAttempts, String reason) {
            }
        };
    }

    // ---------- 下载主流程（阻塞，后台线程调用） ----------

    public static void ensureDownload(Context ctx, Callback cb) {
        DlState st = new DlState();
        st.running = true;
        st.preparing = true;
        active = st;
        cancelRequested = false;
        stageDeadlineMs = System.currentTimeMillis() + STAGE_TIMEOUT_MS;
        publishState();
        try {
            //noinspection ResultOfMethodCallIgnored
            dir(ctx).mkdirs();
            Map<String, String> shaByPath = fetchTreeMap();
            JSONObject manifest = fetchManifest(ctx, shaByPath);
            List<TtsModelPlans.Plan> plans = TtsModelPlans.kokoroPlans(
                    toSpecs(), readyNames(ctx), manifest, shaByPath);
            long total = 0, credited = 0;
            for (TtsModelPlans.Plan p : plans) {
                total += p.f.size;
                credited += creditedBytes(ctx, p);
            }
            Tracker tr = new Tracker(credited, total, cb, st);
            st.preparing = false;
            stageDeadlineMs = 0;
            tr.fire();
            for (TtsModelPlans.Plan p : plans) executePlan(ctx, p, tr);
            extractZips(ctx);
            if (!isReady(ctx)) throw new IllegalStateException("本地语音模型不完整");
            tr.complete();
            st.running = false;
            publishState();
            if (cb != null) cb.onDone();
        } catch (Cancelled c) {
            st.running = false;
            st.preparing = false;
            stageDeadlineMs = 0;
            st.cancelled = true;
            publishState();
            if (cb != null) cb.onError("已取消");
        } catch (Exception e) {
            st.running = false;
            st.preparing = false;
            stageDeadlineMs = 0;
            st.failed = true;
            st.error = e.getMessage() == null ? "下载失败" : e.getMessage();
            Log.w(TAG, "下载失败：" + st.error);
            publishState();
            if (cb != null) cb.onError(st.error);
        }
    }

    private static TtsModelPlans.Spec[] toSpecs() {
        TtsModelPlans.Spec[] out = new TtsModelPlans.Spec[FILES.length];
        for (int i = 0; i < FILES.length; i++) {
            out[i] = new TtsModelPlans.Spec(FILES[i].name, FILES[i].size,
                    FILES[i].md5, FILES[i].extractTo);
        }
        return out;
    }

    private static Set<String> readyNames(Context ctx) {
        Set<String> ready = new HashSet<>();
        for (ModelFile f : FILES) if (fileReady(ctx, f)) ready.add(f.name);
        return ready;
    }

    private static void executePlan(Context ctx, TtsModelPlans.Plan p, Tracker tr)
            throws Exception {
        checkCancelled();
        if (p.parts != null) fetchSplit(ctx, p, tr);
        else fetchWhole(ctx, p, tr);
    }

    /** zip 件落盘后的解压：解到模型目录（条目自带顶层目录名），验标记后删 zip */
    private static void extractZips(Context ctx) throws Exception {
        for (ModelFile f : FILES) {
            if (f.extractTo == null || extractedReady(ctx, f)) continue;
            File zip = file(ctx, f.name);
            if (!zip.exists() || zip.length() != f.size) {
                throw new IllegalStateException("本地语音模型不完整：" + f.name);
            }
            ZipExtract.extract(zip, dir(ctx));
            if (!extractedReady(ctx, f)) {
                throw new IllegalStateException("解压后文件不齐：" + f.name);
            }
            //noinspection ResultOfMethodCallIgnored
            zip.delete();
        }
    }

    // ---------- 分片落盘与续传（与 AsrModelStore 同实现） ----------

    private static File partsDir(Context ctx, String name) {
        return new File(dir(ctx), "parts-" + name);
    }

    private static File partFile(Context ctx, String name, int idx) {
        return new File(partsDir(ctx, name),
                String.format(java.util.Locale.US, "part%03d", idx));
    }

    private static boolean partValid(File pf, long size, String md5) {
        return pf.exists() && pf.length() == size
                && (md5 == null || md5.equalsIgnoreCase(md5Of(pf)));
    }

    private static long creditedBytes(Context ctx, TtsModelPlans.Plan p) throws Exception {
        if (p.parts == null) return 0;
        long sum = 0;
        for (int i = 0; i < p.parts.length(); i++) {
            JSONObject part = p.parts.getJSONObject(i);
            if (partValid(partFile(ctx, p.f.name, i), part.getLong("size"),
                    part.optString("md5", null))) {
                sum += part.getLong("size");
            }
        }
        return sum;
    }

    private static void fetchWhole(Context ctx, TtsModelPlans.Plan p, Tracker tr)
            throws Exception {
        File tmp = new File(dir(ctx), p.f.name + ".dl");
        fetchVerifiedBlob(p.sha, p.repoPath, tmp, p.f.size, p.f.md5, tr);
        renameInto(tmp, file(ctx, p.f.name));
    }

    private static void fetchSplit(Context ctx, TtsModelPlans.Plan p, Tracker tr)
            throws Exception {
        //noinspection ResultOfMethodCallIgnored
        partsDir(ctx, p.f.name).mkdirs();
        for (int i = 0; i < p.parts.length(); i++) {
            checkCancelled();
            JSONObject part = p.parts.getJSONObject(i);
            long size = part.getLong("size");
            String md5 = part.optString("md5", null);
            File pf = partFile(ctx, p.f.name, i);
            if (partValid(pf, size, md5)) continue;
            String partPath = part.getString("path");
            fetchVerifiedBlob(p.shaByPath.get(partPath), partPath, pf, size, md5, tr);
        }
        File assembly = new File(dir(ctx), p.f.name + ".part");
        FileOutputStream out = new FileOutputStream(assembly, false);
        try {
            byte[] buf = new byte[65536];
            for (int i = 0; i < p.parts.length(); i++) {
                FileInputStream in = new FileInputStream(partFile(ctx, p.f.name, i));
                int n;
                while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
                in.close();
            }
        } finally {
            out.close();
        }
        if (assembly.length() != p.f.size) {
            //noinspection ResultOfMethodCallIgnored
            assembly.delete();
            throw new IllegalStateException("拼合大小不对：" + p.f.name);
        }
        if (!p.f.md5.equalsIgnoreCase(md5Of(assembly))) {
            //noinspection ResultOfMethodCallIgnored
            assembly.delete();
            throw new IllegalStateException("拼合校验失败：" + p.f.name);
        }
        renameInto(assembly, file(ctx, p.f.name));
        deleteRecursive(partsDir(ctx, p.f.name));
    }

    private static void fetchVerifiedBlob(String sha, String repoPath, File tmp, long size,
                                          String md5, Tracker tr) throws Exception {
        if (sha == null) {
            throw new IllegalStateException("仓内找不到文件：" + repoPath);
        }
        Exception last = null;
        for (int attempt = 1; attempt <= GITEE_ATTEMPTS; attempt++) {
            checkCancelled();
            if (attempt > 1) sleepGitee(GITEE_RETRY_DELAYS_MS[attempt - 2]);
            tr.resetAttempt();
            try {
                MessageDigest md = MessageDigest.getInstance("MD5");
                long written = Bookstore.downloadBlobFile(
                        MODELS_REPO, sha, tmp, md, chunkTo(tr));
                if (written != size) {
                    throw new IllegalStateException(
                            "大小不对：" + repoPath + " " + written + "/" + size);
                }
                if (md5 != null && !toHex(md.digest()).equalsIgnoreCase(md5)) {
                    throw new IllegalStateException("校验失败：" + repoPath);
                }
                tr.resetAttempt();
                return;
            } catch (Cancelled c) {
                tr.rollbackAttempt();
                throw c;
            } catch (Exception e) {
                last = e;
                tr.rollbackAttempt();
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
        throw last != null ? last : new IllegalStateException("下载失败：" + repoPath);
    }

    // ---------- Gitee 索引与清单（与 AsrModelStore 同实现） ----------

    private static Map<String, String> fetchTreeMap() throws Exception {
        Exception last = null;
        for (int attempt = 1; attempt <= GITEE_ATTEMPTS; attempt++) {
            checkCancelled();
            checkStageDeadline();
            if (attempt > 1) sleepGitee(GITEE_RETRY_DELAYS_MS[attempt - 2]);
            try {
                Map<String, String> map = new HashMap<>();
                JSONObject root = fetchTreeJson("master");
                collectTree(root, "", map, true);
                return map;
            } catch (Cancelled | StageTimeout c) {
                throw c;
            } catch (Exception e) {
                checkStageDeadline();
                last = e;
            }
        }
        throw last != null ? last : new IllegalStateException("仓内文件索引获取失败");
    }

    private static void collectTree(JSONObject tree, String prefix,
                                    Map<String, String> map, boolean top) throws Exception {
        checkStageDeadline();
        JSONArray arr = tree.getJSONArray("tree");
        for (int i = 0; i < arr.length(); i++) {
            JSONObject e = arr.getJSONObject(i);
            String path = prefix + e.getString("path");
            String type = e.optString("type", "blob");
            if ("tree".equals(type)) {
                if (top) collectTree(fetchTreeJson(e.getString("sha")), path + "/", map, false);
            } else {
                map.put(path, e.getString("sha"));
            }
        }
    }

    private static JSONObject fetchTreeJson(String ref) throws Exception {
        String token = StoreConfig.TOKEN;
        if (token == null || token.isEmpty()) throw new Exception("缺少书库令牌（构建时未注入）");
        String url = StoreConfig.API_BASE + "/repos/" + StoreConfig.OWNER + "/" + MODELS_REPO
                + "/git/trees/" + ref
                + "?access_token=" + java.net.URLEncoder.encode(token, "UTF-8");
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "Shixi-Android");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new IllegalStateException("文件索引获取失败（HTTP " + code + "）");
            InputStream in = c.getInputStream();
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) bos.write(buf, 0, n);
            in.close();
            return new JSONObject(new String(bos.toByteArray(), "UTF-8"));
        } finally {
            c.disconnect();
        }
    }

    private static JSONObject fetchManifest(Context ctx, Map<String, String> shaByPath)
            throws Exception {
        String sha = shaByPath.get(MANIFEST_PATH);
        if (sha == null) throw new IllegalStateException("仓内找不到模型清单");
        File tmp = new File(ctx.getCacheDir(), "tts_model_manifest.json");
        Exception last = null;
        for (int attempt = 1; attempt <= GITEE_ATTEMPTS; attempt++) {
            checkCancelled();
            checkStageDeadline();
            if (attempt > 1) sleepGitee(GITEE_RETRY_DELAYS_MS[attempt - 2]);
            try {
                Bookstore.downloadBlobFile(MODELS_REPO, sha, tmp, null, null);
                return new JSONObject(readTextFile(tmp));
            } catch (Cancelled | StageTimeout c) {
                throw c;
            } catch (Exception e) {
                checkStageDeadline();
                last = e;
            } finally {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
        throw last != null ? last : new IllegalStateException("模型清单下载失败");
    }

    private static void renameInto(File tmp, File dest) throws Exception {
        if (dest.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dest.delete();
        }
        if (!tmp.renameTo(dest)) {
            throw new IllegalStateException("落盘失败：" + dest.getName());
        }
    }

    private static void sleepGitee(long ms) throws Exception {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("下载被中断");
        }
    }

    private static String readTextFile(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), "UTF-8");
        } finally {
            in.close();
        }
    }

    static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xf, 16));
            sb.append(Character.forDigit(b & 0xf, 16));
        }
        return sb.toString();
    }

    public static String md5Of(File f) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            FileInputStream in = new FileInputStream(f);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) >= 0) md.update(buf, 0, n);
            in.close();
            return toHex(md.digest());
        } catch (Exception e) {
            return "";
        }
    }

    private TtsModelStore() {
    }
}
