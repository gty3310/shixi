package com.ti.songdu;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 读整个流的唯一写法（纯逻辑）。
 * 旧代码到处是 `new byte[in.available()]` 再单次 `read`：available() 只是「不阻塞能读多少」
 * 的估计，单次 read 也不保证读满——小的 assets 文件碰巧没事，导入的书（内容包可达数 MB）
 * 就可能只读进半截、JSON 解析失败、整本书打不开。一律改调这里：读到流结束为止。
 */
public final class IoUtil {

    private IoUtil() {}

    /** 读完并关闭流 */
    public static byte[] readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream(Math.max(8192, in.available()));
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (n > 0) bo.write(buf, 0, n);
            }
            return bo.toByteArray();
        } finally {
            try { in.close(); } catch (IOException ignored) {}
        }
    }

    /** 读完并关闭流，按 UTF-8 解码 */
    public static String readUtf8(InputStream in) throws IOException {
        return new String(readAll(in), StandardCharsets.UTF_8);
    }
}
