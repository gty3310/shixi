package com.ti.songdu;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;

import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.OfflineTts;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 导入阅读器第 4 步（DESIGN §3.4）：朗读源——Kokoro 端侧逐句合成、逐句播放。坐标是句序号。
 *
 * 只由 PlayerService 持有（前台服务、通知、音频焦点都在服务那一层），不挂在 AI 面板式的
 * 临时朗读上。本类只管「把这本书从第几句起读出来」：
 *  - 逐句：一句 ≤120 字（DocSentenceSplitter 的硬上限），合成单次输入再经
 *    {@link TtsSentenceChunker} 分成 60 字一块拼起来——断点粒度仍是句，与分块无关；
 *  - 预合成：当前句之外沿 {@link ReadAloudCursor} 的去向再合成 {@link ReadAloudCursor#PREFETCH} 句，
 *    句间不卡；
 *  - 语速：合成时取调用方给的全局倍速（sherpa 的 speed 参数），改速从下一句起生效，
 *    已预合成的按旧速的句子作废重合成；
 *  - 音色：每句合成时现读 {@link TtsModelStore#voiceSid}，与 AI 面板同一份设置；
 *  - 下一句去向由 {@link ReadAloudCursor} 按循环设置（LoopSettings）决定。
 *
 * 线程：一个合成线程、一个播放线程；回调一律投递到主线程。
 * 本类不记遍、不写位置——那些由服务经 ReadAloudPassFeed 与 BookPosition 做。
 */
public final class ReadAloudSource {

    /** 回调都在主线程 */
    public interface Listener {
        /** 某句开始出声 */
        void onSentenceStart(int flat);
        /** 某句读完，去向 next（-1＝书末读完） */
        void onSentenceDone(int flat, int next);
        /** 合成或播放失败（模型不全、原生层出错）；源已停 */
        void onError(String message);
    }

    private static final int CHUNK = 2048;

    private final Context ctx;
    private final ContentRepo.Book book;
    private final SentenceCoord coord;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final KokoroEngine engine;

    private final Object lock = new Object();
    /** 合成缓存：句号 → PCM（按 cacheSpeed 合成） */
    private final Map<Integer, float[]> cache = new HashMap<>();
    /** 想要的句（当前句在前，其后是预合成） */
    private final List<Integer> want = new ArrayList<>();
    private float speed;
    private float cacheSpeed;

    private volatile boolean alive;
    private volatile boolean paused;
    /** 每次跳句/停止加一：播放线程据此放弃手上那一句 */
    private volatile int gen;
    private volatile int flat = -1;
    private volatile int pendingJump = -1;

    private Thread synthThread, playThread;
    private volatile AudioTrack track;
    /** 已写入 AudioTrack 的采样总数；当前句在写入空间里的起点与长度（算句内进度） */
    private volatile long written;
    private volatile long sentStart;
    private volatile long sentLen;

    public ReadAloudSource(Context ctx, ContentRepo.Book book, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.book = book;
        int[] counts = new int[book.chapters.size()];
        for (int i = 0; i < counts.length; i++) counts[i] = book.chapters.get(i).sentences.size();
        this.coord = new SentenceCoord(counts);
        this.listener = listener;
        this.engine = KokoroEngine.shared(ctx);
    }

    public SentenceCoord coord() { return coord; }

    public ContentRepo.Book book() { return book; }

    /** 从 startFlat 起读 */
    public void start(int startFlat, float speed) {
        if (alive) return;
        this.speed = clampSpeed(speed);
        this.cacheSpeed = this.speed;
        this.flat = Math.max(0, Math.min(startFlat, coord.total() - 1));
        alive = true;
        paused = false;
        synthThread = new Thread(this::synthLoop, "readaloud-synth");
        playThread = new Thread(this::playLoop, "readaloud-play");
        synthThread.start();
        playThread.start();
    }

    public boolean isActive() { return alive; }

    public boolean isPlaying() { return alive && !paused; }

    /** 当前句（局部句号） */
    public int currentFlat() { return flat; }

    /** 当前句读到几成（0–1；未开始出声为 0） */
    public double currentFrac() {
        AudioTrack t = track;
        long len = sentLen;
        if (t == null || len <= 0) return 0;
        try {
            long head = t.getPlaybackHeadPosition() & 0xffffffffL;
            double f = (head - sentStart) / (double) len;
            return f < 0 ? 0 : Math.min(f, 0.9999);
        } catch (Exception e) {
            return 0;
        }
    }

    public void pause() {
        if (!alive || paused) return;
        paused = true;
        AudioTrack t = track;
        if (t != null) {
            try { t.pause(); } catch (Exception ignored) { }
        }
    }

    public void resume() {
        if (!alive || !paused) return;
        paused = false;
        AudioTrack t = track;
        if (t != null) {
            try { t.play(); } catch (Exception ignored) { }
        }
        synchronized (lock) { lock.notifyAll(); }
    }

    /** 跳到某句（点句、跳章）：手上那一句作废，从目标句句首读起 */
    public void jumpTo(int target) {
        if (!alive) return;
        int f = Math.max(0, Math.min(target, coord.total() - 1));
        pendingJump = f;
        gen++;
        AudioTrack t = track;
        if (t != null) {
            try { t.pause(); t.flush(); } catch (Exception ignored) { }
        }
        synchronized (lock) { lock.notifyAll(); }
    }

    /** 改速：下一句起生效；预合成的旧速句作废 */
    public void setSpeed(float s) {
        synchronized (lock) {
            speed = clampSpeed(s);
            if (speed != cacheSpeed) {
                float[] cur = cache.get(flat);
                cache.clear();
                if (cur != null) cache.put(flat, cur); // 正在读的这句不打断
                cacheSpeed = speed;
            }
            lock.notifyAll();
        }
    }

    public void stop() {
        if (!alive) return;
        alive = false;
        gen++;
        AudioTrack t = track;
        if (t != null) {
            try { t.pause(); t.flush(); } catch (Exception ignored) { }
        }
        synchronized (lock) { lock.notifyAll(); }
    }

    private static float clampSpeed(float s) {
        // v1.50.0：倍速口径单一出处——与滑杆同一范围（SpeedControl 0.5–8×），
        // 不再自立 3× 上限；旧版朗读源到 3× 就夹住、与播放源口径分叉
        if (Float.isNaN(s) || s <= 0) return 1f;
        return SpeedControl.clamp(s);
    }

    // ---------- 合成线程 ----------

    private void synthLoop() {
        try {
            while (alive) {
                int target = -1;
                float sp;
                synchronized (lock) {
                    for (int f : want) {
                        if (!cache.containsKey(f)) { target = f; break; }
                    }
                    sp = cacheSpeed;
                    if (target < 0) {
                        lock.wait(500);
                        continue;
                    }
                }
                float[] pcm = synthesize(target, sp);
                synchronized (lock) {
                    if (sp == cacheSpeed && want.contains(target)) cache.put(target, pcm);
                    lock.notifyAll();
                }
            }
        } catch (InterruptedException ignored) {
        } catch (Exception e) {
            fail("本地朗读不可用：" + (e.getMessage() == null ? "合成失败" : e.getMessage()));
        }
    }

    private float[] synthesize(int f, float sp) {
        OfflineTts tts = engine.tts(); // 模型不全抛异常 → 走失败口径
        String text = f >= 0 && f < book.flat.size() ? book.flat.get(f).textS : "";
        List<String> chunks = TtsSentenceChunker.split(text == null ? "" : text);
        int sid = TtsModelStore.voiceSid(ctx);
        List<float[]> parts = new ArrayList<>();
        int total = 0;
        synchronized (engine) { // 与 AI 面板朗读串行，同 KokoroSpeaker 口径
            for (String c : chunks) {
                if (!alive) break;
                GeneratedAudio a = tts.generate(c, sid, sp);
                if (a == null) throw new IllegalStateException("合成失败");
                float[] s = a.getSamples();
                if (s != null && s.length > 0) { parts.add(s); total += s.length; }
            }
        }
        if (total == 0) {
            // 无字可读的句（纯符号）：给 0.2 秒静音，流程照走、不卡住
            return new float[Math.max(1, tts.getSampleRate() / 5)];
        }
        float[] out = new float[total];
        int off = 0;
        for (float[] p : parts) { System.arraycopy(p, 0, out, off, p.length); off += p.length; }
        return out;
    }

    // ---------- 播放线程 ----------

    private void playLoop() {
        try {
            OfflineTts tts = engine.tts();
            int rate = tts.getSampleRate();
            track = newTrack(rate);
            track.play();
            int f = flat;
            while (alive) {
                int jump = pendingJump;
                if (jump >= 0) {
                    pendingJump = -1;
                    f = jump;
                    resetTrack(rate);
                }
                final int myGen = gen;
                flat = f;
                planWant(f);
                float[] pcm = await(f, myGen);
                if (pcm == null) continue; // 跳句或停止
                sentStart = written;
                sentLen = pcm.length;
                final int started = f;
                // 回调按代过滤：跳句/停止（gen++，同在主线程）之后到达的旧句事件作废，
                // 不让作废的那一句再喂判定（否则旧句「读完」会被当成顺读越过）
                main.post(() -> { if (alive && myGen == gen) listener.onSentenceStart(started); });
                if (!writeAll(pcm, myGen)) continue;
                if (!drain(myGen)) continue;
                int next = ReadAloudCursor.next(coord, f, LoopSettings.mode(ctx));
                final int done = f;
                // 书末读完时 alive 随即置否但 gen 不变，这条仍送达；stop 之后则作废
                main.post(() -> { if (myGen == gen) listener.onSentenceDone(done, next); });
                if (next < 0) {
                    alive = false;
                    break;
                }
                synchronized (lock) { if (next != f) cache.remove(f); }
                f = next;
            }
        } catch (Exception e) {
            fail("本地朗读不可用：" + (e.getMessage() == null ? "播放失败" : e.getMessage()));
        } finally {
            AudioTrack t = track;
            track = null;
            if (t != null) {
                try { t.stop(); } catch (Exception ignored) { }
                t.release();
            }
            synchronized (lock) { lock.notifyAll(); }
        }
    }

    private void planWant(int f) {
        synchronized (lock) {
            want.clear();
            want.add(f);
            want.addAll(ReadAloudCursor.prefetch(coord, f, LoopSettings.mode(ctx),
                    ReadAloudCursor.PREFETCH));
            cache.keySet().retainAll(want);
            lock.notifyAll();
        }
    }

    private float[] await(int f, int myGen) throws InterruptedException {
        synchronized (lock) {
            while (alive && myGen == gen && !cache.containsKey(f)) lock.wait(200);
            return alive && myGen == gen ? cache.get(f) : null;
        }
    }

    /** 分块写入；暂停时停在块间等，跳句/停止即放弃 */
    private boolean writeAll(float[] pcm, int myGen) throws InterruptedException {
        int off = 0;
        while (off < pcm.length) {
            if (!waitWhilePaused(myGen)) return false;
            int n = Math.min(CHUNK, pcm.length - off);
            AudioTrack t = track;
            if (t == null) return false;
            int w = t.write(pcm, off, n, AudioTrack.WRITE_BLOCKING);
            if (w < 0) throw new IllegalStateException("播放失败");
            if (myGen != gen || !alive) return false;
            off += w;
            written += w;
        }
        return true;
    }

    /** 等这一句真正放完（播放头追上写入量）。
     *  v1.50.1：加停滞兜底——短句写不满起播门槛时播放头永远不动，旧写法
     *  会在这里无限等、一直不出声。播放头停滞超过 800ms 就补一段静音把
     *  缓冲写满逼它开播；总等待超过 5 秒按读完处理，绝不死等。 */
    private boolean drain(int myGen) throws InterruptedException {
        long lastHead = -1;
        long lastProgressAt = System.currentTimeMillis();
        long startedAt = lastProgressAt;
        boolean padded = false;
        while (true) {
            if (!waitWhilePaused(myGen)) return false;
            AudioTrack t = track;
            if (t == null) return false;
            long head = t.getPlaybackHeadPosition() & 0xffffffffL;
            if (head >= written) return true;
            long now = System.currentTimeMillis();
            if (head != lastHead) {
                lastHead = head;
                lastProgressAt = now;
            } else if (!padded && now - lastProgressAt > 800 && written > head) {
                padded = true;
                // 补静音写满缓冲（帧数按当前写入量与一整个缓冲之差估算）
                float[] silence = new float[CHUNK];
                long need = written - head + CHUNK;
                for (long left = need; left > 0 && alive && myGen == gen; ) {
                    int n = (int) Math.min(CHUNK, left);
                    int w = t.write(silence, 0, n, AudioTrack.WRITE_NON_BLOCKING);
                    if (w <= 0) break;
                    written += w;
                    left -= w;
                }
            }
            if (now - startedAt > 5000) return true;
            Thread.sleep(30);
        }
    }

    private boolean waitWhilePaused(int myGen) throws InterruptedException {
        synchronized (lock) {
            while (alive && paused && myGen == gen) lock.wait(200);
        }
        return alive && myGen == gen;
    }

    private void resetTrack(int rate) {
        AudioTrack old = track;
        track = null;
        if (old != null) {
            try { old.stop(); } catch (Exception ignored) { }
            old.release();
        }
        written = 0;
        sentStart = 0;
        sentLen = 0;
        track = newTrackWithLowThreshold(rate);
        if (!paused) track.play();
    }

    private AudioTrack newTrack(int rate) {
        int minBuf = AudioTrack.getMinBufferSize(rate,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT);
        return new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                .setBufferSizeInBytes(Math.max(minBuf, rate * 4 / 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
    }

    /** v1.50.1：建轨后把起播门槛降到 1 帧（安卓 12+）——默认门槛是写满
     *  整个缓冲才出声，短句永远写不满、高倍速下短句占比更高（Guild #20）。 */
    private AudioTrack newTrackWithLowThreshold(int rate) {
        AudioTrack t = newTrack(rate);
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            try { t.setStartThresholdInFrames(1); } catch (Exception ignored) { }
        }
        return t;
    }

    private void fail(String msg) {
        boolean wasAlive = alive;
        alive = false;
        gen++;
        synchronized (lock) { lock.notifyAll(); }
        if (wasAlive) main.post(() -> listener.onError(msg));
    }
}
