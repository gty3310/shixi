package com.ti.songdu;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.PlaybackParams;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.OfflineTts;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 导入阅读器第 4 步（DESIGN §3.4）：本地模型朗读源——Kokoro 端侧合成、边算边放。坐标是句序号。
 *
 * 只由 PlayerService 持有。v1.53.0 起不是默认（默认 {@link SystemReadAloudSource}），
 * 并按用户实测「点一句等 20 秒」改了三处：
 *  - 一句按短段合成，头一段出来就开始放，不等整句；
 *  - 合成线程每算完一段就回头看现在要哪句，跳句后旧句剩下的段立刻放下；
 *  - 一律按 1 倍合成，倍速在播放端做（AudioTrack 变速不变调），改速即时生效、缓存不作废。
 */
public final class ReadAloudSource implements ReadAloudPlayer {

    private static final int CHUNK = 2048;
    /** 一次合成的字数上限：越短，出声越快、放下旧句越快 */
    private static final int SYNTH_CHARS = 30;

    /** 一句的合成现场 */
    private static final class Sentence {
        final List<String> texts;
        final List<float[]> parts = new ArrayList<>();
        int samples;
        int chars;
        final int totalChars;

        Sentence(List<String> texts) {
            this.texts = texts;
            int n = 0;
            for (String t : texts) n += t.length();
            totalChars = n;
        }

        boolean complete() {
            return parts.size() >= texts.size();
        }

        /** 整句大约多少采样（没算完时按已算部分推） */
        long estimate() {
            return complete() || chars == 0 ? samples : (long) samples * totalChars / chars;
        }
    }

    private final Context ctx;
    private final ContentRepo.Book book;
    private final SentenceCoord coord;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final KokoroEngine engine;

    private final Object lock = new Object();
    /** 合成缓存：句号 → 已算出的段（一律 1 倍速） */
    private final Map<Integer, Sentence> cache = new HashMap<>();
    /** 想要的句（当前句在前，其后是预合成） */
    private final List<Integer> want = new ArrayList<>();
    private volatile float speed;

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
    private volatile Sentence playingSentence;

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
        this.speed = SpeedControl.clamp(speed);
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
        Sentence cur = playingSentence;
        long len = cur == null ? 0 : cur.estimate();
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
            applySpeed(t);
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

    /** 改速：播放端变速，正在读的这句当场生效 */
    public void setSpeed(float s) {
        speed = SpeedControl.clamp(s);
        AudioTrack t = track;
        if (t != null) applySpeed(t);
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

    /** 变速不变调；手机不收的高倍速按刻度往下退 */
    private void applySpeed(AudioTrack t) {
        float v = speed;
        while (true) {
            try {
                t.setPlaybackParams(new PlaybackParams().setSpeed(v).setPitch(1f)
                        .allowDefaults());
                return;
            } catch (Exception e) {
                if (v <= 1f) return;
                v = Math.max(1f, SpeedControl.stepTarget(v, -1));
            }
        }
    }

    // ---------- 合成线程 ----------

    private void synthLoop() {
        try {
            while (alive) {
                Sentence target = null;
                synchronized (lock) {
                    for (int f : want) {
                        Sentence s = cache.get(f);
                        if (s == null) {
                            s = new Sentence(chunksOf(f));
                            cache.put(f, s);
                        }
                        if (!s.complete()) { target = s; break; }
                    }
                    if (target == null) {
                        lock.wait(500);
                        continue;
                    }
                }
                // 只算一段就回头看 want：跳句后不再替旧句干活
                float[] pcm = synthesize(target.texts.get(target.parts.size()));
                synchronized (lock) {
                    target.chars += target.texts.get(target.parts.size()).length();
                    target.samples += pcm.length;
                    target.parts.add(pcm);
                    lock.notifyAll();
                }
            }
        } catch (InterruptedException ignored) {
        } catch (Exception e) {
            fail("本地朗读不可用：" + (e.getMessage() == null ? "合成失败" : e.getMessage()));
        }
    }

    private List<String> chunksOf(int f) {
        String text = f >= 0 && f < book.flat.size() ? book.flat.get(f).textS : "";
        List<String> out = DocSentenceSplitter.split(text == null ? "" : text, SYNTH_CHARS);
        // 无字可读的句也占一段（合成时给静音），流程照走
        if (out.isEmpty()) out = java.util.Collections.singletonList("");
        return out;
    }

    private float[] synthesize(String text) {
        OfflineTts tts = engine.tts(); // 模型不全抛异常 → 走失败口径
        if (!text.isEmpty()) {
            synchronized (engine) { // 与 AI 面板朗读串行，同 KokoroSpeaker 口径
                GeneratedAudio a = tts.generate(text, TtsModelStore.voiceSid(ctx), 1f);
                if (a == null) throw new IllegalStateException("合成失败");
                float[] s = a.getSamples();
                if (s != null && s.length > 0) return s;
            }
        }
        return new float[Math.max(1, tts.getSampleRate() / 5)];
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
                Sentence sentence = null;
                boolean whole = true;
                for (int i = 0; ; i++) {
                    float[] pcm = await(f, i, myGen);
                    if (pcm == null) {
                        whole = i > 0 && alive && myGen == gen; // null＝这句没有下一段了
                        break;
                    }
                    if (i == 0) {
                        synchronized (lock) { sentence = cache.get(f); }
                        sentStart = written;
                        playingSentence = sentence;
                        final int started = f;
                        // 回调按代过滤：跳句/停止（gen++）之后到达的旧句事件作废
                        main.post(() -> {
                            if (alive && myGen == gen) listener.onSentenceStart(started);
                        });
                    }
                    if (!writeAll(pcm, myGen)) { whole = false; break; }
                }
                if (!whole) continue; // 跳句或停止
                padIfShort(myGen);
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

    /** 第 f 句的第 i 段；这句没有第 i 段、跳句或停止时返回 null */
    private float[] await(int f, int i, int myGen) throws InterruptedException {
        synchronized (lock) {
            while (alive && myGen == gen) {
                Sentence s = cache.get(f);
                if (s != null) {
                    if (i < s.parts.size()) return s.parts.get(i);
                    if (s.complete()) return null;
                }
                lock.wait(200);
            }
            return null;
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

    /** 这么久播放头一动不动（没暂停）＝声音通道没起来：报失败，不无声地等下去 */
    private static final long STUCK_MS = 5000;

    /** 等这一句真正放完（播放头追上写入量） */
    private boolean drain(int myGen) throws InterruptedException {
        long lastHead = -1;
        long movedAt = SystemClock.uptimeMillis();
        while (true) {
            boolean wasPaused = paused;
            if (!waitWhilePaused(myGen)) return false;
            if (wasPaused) movedAt = SystemClock.uptimeMillis(); // 暂停的那段不算卡住
            AudioTrack t = track;
            if (t == null) return false;
            long head = t.getPlaybackHeadPosition() & 0xffffffffL;
            if (head >= written) return true;
            long now = SystemClock.uptimeMillis();
            // 变速器可能扣着最后一点尾巴不放：停住不动且只差半秒以内，就算放完
            if (now - movedAt > 400 && written - head < t.getSampleRate() / 2) return true;
            if (head != lastHead) {
                lastHead = head;
                movedAt = now;
            } else if (now - movedAt > STUCK_MS) {
                throw new IllegalStateException("没有声音输出，请重新播放");
            }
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
        playingSentence = null;
        track = newTrack(rate);
        if (!paused) track.play();
    }

    private AudioTrack newTrack(int rate) {
        int minBuf = AudioTrack.getMinBufferSize(rate,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT);
        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                // 变速要求缓冲不小于「倍速×最小缓冲」
                // 安卓 12 以前要写满整个缓冲才出声（padIfShort 补静音），缓冲只能小
                .setBufferSizeInBytes(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                        ? Math.max(minBuf * 12, rate * 4) : Math.max(minBuf, rate * 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        // 新建的流默认要写满整个缓冲（约半秒）才开始出声，而本类是一句放完才写下一句：
        // 高倍速下短句合成出来不到半秒，写不满就永远不响、也永远等不到放完。
        // 门槛降到 50ms，短句也能响。更早的系统没有这个开关，改为句尾补静音写满（padIfShort）。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try { t.setStartThresholdInFrames(Math.max(1, rate / 20)); } catch (Exception ignored) { }
        }
        applySpeed(t);
        return t;
    }

    /** 安卓 12 以前：这条流还没响起来、写入量又不满缓冲时，补静音把它推起来 */
    private void padIfShort(int myGen) throws InterruptedException {
        AudioTrack t = track;
        if (t == null || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return;
        long lack = t.getBufferSizeInFrames() - written;
        if (lack > 0) writeAll(new float[(int) lack], myGen);
    }

    private void fail(String msg) {
        boolean wasAlive = alive;
        alive = false;
        gen++;
        synchronized (lock) { lock.notifyAll(); }
        if (wasAlive) main.post(() -> listener.onError(msg));
    }
}
