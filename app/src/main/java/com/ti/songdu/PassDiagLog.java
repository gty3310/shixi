package com.ti.songdu;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 播放监测的最小本地诊断流水（v1.46.1，Bug 乙配套）。
 *
 * 只记三类事：每次装载的建表结果（匹配到哪本书/几章/什么原因码）、
 * 每次章事件与曲目事件的产生、整轨结束时章事件被扣下的可疑现场。
 * 只存本机 files/pass_diag.log，不上网、不含录音与笔记内容；超 64KB 时
 * 保留后半截（滚动）。设置页可查看尾部。存在的原因只有一个：以前这条链
 * 坏掉时是哑的——匹配失败、建表异常、识读暂停残留，界面上全一个样。
 */
final class PassDiagLog {

    private static final String FILE_NAME = "pass_diag.log";
    private static final long MAX_BYTES = 64 * 1024;

    static synchronized void log(Context ctx, String line) {
        try {
            File f = file(ctx);
            String ts = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
                    .format(new Date());
            byte[] bytes = (ts + " " + line + "\n").getBytes(StandardCharsets.UTF_8);
            if (f.length() > MAX_BYTES) {
                // 滚动：读回后半截再写，避免日志无限长
                byte[] all = readAll(f);
                int keep = all.length / 2;
                try (FileOutputStream out = new FileOutputStream(f, false)) {
                    out.write(all, all.length - keep, keep);
                }
            }
            try (FileOutputStream out = new FileOutputStream(f, true)) {
                out.write(bytes);
            }
        } catch (Exception ignored) {
            // 诊断写不进去绝不能影响播放与记账
        }
    }

    static File file(Context ctx) {
        return new File(ctx.getApplicationContext().getFilesDir(), FILE_NAME);
    }

    /** 尾部文本（设置页查看用）；无日志时返回空串。 */
    static synchronized String tail(Context ctx, int maxChars) {
        try {
            File f = file(ctx);
            if (!f.exists() || f.length() == 0) return "";
            byte[] all = readAll(f);
            String s = new String(all, StandardCharsets.UTF_8);
            return s.length() <= maxChars ? s : s.substring(s.length() - maxChars);
        } catch (Exception e) {
            return "";
        }
    }

    private static byte[] readAll(File f) throws Exception {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int off = 0, n;
            while ((n = in.read(buf, off, buf.length - off)) > 0) off += n;
            return buf;
        }
    }

    private PassDiagLog() {
    }
}
