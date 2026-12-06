package com.ti.songdu;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 今日一句的精选名句库（简体为准）。
 *
 * 来源两层，按书覆盖：
 *  1. 线上：各书 Gitee 仓（catalog 登记的，或 shixi-<bookId>）的 daily/<bookId>_daily.json，拉下后缓存到 files/daily_online/；
 *  2. 内置：assets/daily/<bookId>_daily.json（离线兜底，随 APK 发）。
 * 同一本书有线上缓存就用线上的，否则用内置的。线上文件与书库 catalog 的 files 清单解耦，
 * 不参与下载书时的 md5 校验。
 */
public final class DailyContent {

    public static final class Line {
        public String id, bookId, bookTitle, source, textS, anchor, trans, insight, question;
        public final List<String[]> gloss = new ArrayList<>();
        public final List<String> options = new ArrayList<>();
    }

    private static final String ASSET_DIR = "daily";
    private static final long REFRESH_GAP_MS = 24L * 3600 * 1000;
    private static List<Line> cache;

    private DailyContent() {}

    public static File onlineDir(Context ctx) {
        return new File(ctx.getFilesDir(), "daily_online");
    }

    /** 全部精选（按书在 PlanBooks.KNOWN 里的顺序，书内按文件顺序） */
    public static synchronized List<Line> all(Context ctx) {
        if (cache != null) return cache;
        Map<String, String> byBook = new LinkedHashMap<>();
        try {
            String[] names = ctx.getAssets().list(ASSET_DIR);
            if (names != null) for (String n : names) {
                if (!n.endsWith("_daily.json")) continue;
                InputStream in = ctx.getAssets().open(ASSET_DIR + "/" + n);
                byBook.put(n.substring(0, n.length() - "_daily.json".length()), readAll(in));
            }
        } catch (Exception ignored) {
        }
        File[] online = onlineDir(ctx).listFiles();
        if (online != null) for (File f : online) {
            String n = f.getName();
            if (!n.endsWith("_daily.json")) continue;
            try {
                String txt = readAll(new FileInputStream(f));
                if (!parse(txt).isEmpty()) byBook.put(n.substring(0, n.length() - "_daily.json".length()), txt);
            } catch (Exception ignored) {
            }
        }
        List<Line> out = new ArrayList<>();
        for (PlanBooks.BookInfo b : PlanBooks.KNOWN) {
            String txt = byBook.remove(b.bookId);
            if (txt != null) out.addAll(parseQuiet(txt));
        }
        for (String txt : byBook.values()) out.addAll(parseQuiet(txt));
        cache = out;
        return out;
    }

    public static Line byId(Context ctx, String id) {
        for (Line l : all(ctx)) if (l.id.equals(id)) return l;
        return null;
    }

    public static List<String> idsOfBook(Context ctx, String bookId) {
        List<String> out = new ArrayList<>();
        for (Line l : all(ctx)) if (l.bookId.equals(bookId)) out.add(l.id);
        return out;
    }

    public static List<String> allIds(Context ctx) {
        List<String> out = new ArrayList<>();
        for (Line l : all(ctx)) out.add(l.id);
        return out;
    }

    /** 精选句在笔记里对应的那条（同书、anchor 命中笔记句）；用于把笔记配上注解与问题 */
    public static Line forSentence(Context ctx, String bookId, String sentTextS, String sentTextT) {
        for (Line l : all(ctx)) {
            if (!l.bookId.equals(bookId)) continue;
            String a = DailyAnchor.norm(l.anchor);
            if (a.isEmpty()) continue;
            if (DailyAnchor.norm(sentTextS).contains(a) || DailyAnchor.norm(sentTextT).contains(a)) return l;
        }
        return null;
    }

    static List<Line> parseQuiet(String txt) {
        try { return parse(txt); } catch (Exception e) { return new ArrayList<>(); }
    }

    static List<Line> parse(String txt) throws Exception {
        JSONObject root = new JSONObject(txt);
        String bookId = root.getString("bookId");
        String title = root.optString("title", bookId);
        JSONArray arr = root.getJSONArray("lines");
        List<Line> out = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            Line l = new Line();
            l.id = o.getString("id");
            l.bookId = bookId;
            l.bookTitle = title;
            l.source = o.optString("source", "");
            l.textS = o.getString("textS");
            l.anchor = o.optString("anchor", "");
            l.trans = o.optString("trans", "");
            l.insight = o.optString("insight", "");
            l.question = o.optString("question", "");
            JSONArray g = o.optJSONArray("gloss");
            if (g != null) for (int k = 0; k < g.length(); k++) {
                JSONObject go = g.getJSONObject(k);
                l.gloss.add(new String[]{go.optString("w"), go.optString("d")});
            }
            JSONArray op = o.optJSONArray("options");
            if (op != null) for (int k = 0; k < op.length(); k++) l.options.add(op.getString(k));
            out.add(l);
        }
        return out;
    }

    /**
     * 后台线程调用：每 24 小时最多一次，从各书 Gitee 仓拉 daily/<id>_daily.json。
     * 书仓按 catalog 找；catalog 里还没登记的书按一书一仓约定用 shixi-<bookId>
     * （与 tools/daily_lines/push_gitee.py 同一规则）。
     * 任何一本失败都不影响其它本，也不影响内置兜底。
     */
    public static void maybeRefreshOnline(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences("daily_prefs", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        if (now - sp.getLong("onlineAt", 0) < REFRESH_GAP_MS) return;
        if (StoreConfig.TOKEN == null || StoreConfig.TOKEN.isEmpty()) return;
        sp.edit().putLong("onlineAt", now).apply();
        Map<String, String> repoOf = new LinkedHashMap<>();
        try {
            for (Bookstore.Book b : Bookstore.fetchCatalog(ctx)) repoOf.put(b.id, b.repo);
        } catch (Exception ignored) {
        }
        File dir = onlineDir(ctx);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        boolean changed = false;
        for (PlanBooks.BookInfo b : PlanBooks.KNOWN) {
            String repo = repoOf.containsKey(b.bookId) ? repoOf.get(b.bookId) : "shixi-" + b.bookId;
            String path = "daily/" + b.bookId + "_daily.json";
            File tmp = new File(ctx.getCacheDir(), b.bookId + "_daily.dl");
            try {
                Bookstore.downloadContentsFile(repo, path, tmp, null, null);
                String txt = readAll(new FileInputStream(tmp));
                List<Line> ls = parse(txt);
                if (ls.isEmpty() || !b.bookId.equals(ls.get(0).bookId)) continue;
                File dest = new File(dir, b.bookId + "_daily.json");
                if (!tmp.renameTo(dest)) continue;
                changed = true;
            } catch (Exception ignored) {
            } finally {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
        if (changed) synchronized (DailyContent.class) { cache = null; }
    }

    private static String readAll(InputStream in) throws Exception {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }
}
