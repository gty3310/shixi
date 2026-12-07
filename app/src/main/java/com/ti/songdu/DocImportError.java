package com.ti.songdu;

/**
 * 导入失败（导入阅读器设计定稿 §3.2、§3.7）：每种失败都要有具体原因告诉用户，
 * 不许静默吞掉、不许产出空书。message 即给用户看的话。
 */
public final class DocImportError extends Exception {

    public enum Kind { EMPTY, ENCODING, FILE_TOO_LARGE, TEXT_TOO_LONG, UNSUPPORTED, BROKEN }

    public final Kind kind;

    public DocImportError(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }
}
