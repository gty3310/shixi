package com.ti.songdu;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.List;
import java.util.Locale;

/**
 * 用手机自带的系统朗读读导入文档（v1.53.0，默认）：点了就出声、倍速由系统引擎处理。
 *
 * 一句按 {@link TtsSentenceChunker} 分成几段依次排给系统引擎。系统引擎没有
 * 「暂停」，暂停＝停掉，继续时从当前这一段的开头接着读。所有状态只在主线程改；
 * 引擎回调带着代号投回主线程，过期的（跳句、暂停、改速之前排的）一律丢弃。
 */
public final class SystemReadAloudSource implements ReadAloudPlayer {

    /** 排给引擎后这么久还没开口，算没起来 */
    private static final long START_TIMEOUT_MS = 8000;
    /** 拖倍速滑杆时停手这么久才按新速重读当前段 */
    private static final long SPEED_SETTLE_MS = 250;

    private final Context ctx;
    private final ContentRepo.Book book;
    private final SentenceCoord coord;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());

    private TextToSpeech tts;
    private boolean ready;
    private boolean alive;
    private boolean paused;
    private float speed = 1f;
    private int gen;
    private int flat = -1;
    private List<String> chunks;
    private int chunk;
    /** 当前段里读到第几个字（引擎报得出时） */
    private int charInChunk;
    /** 这一句的「开始出声」报过没有 */
    private boolean announced;

    private final Runnable startTimeout = () -> fail("系统朗读没有出声，请再点一次播放");
    private final Runnable applySpeed = () -> {
        if (alive && !paused && ready) speakFromChunk();
    };

    public SystemReadAloudSource(Context ctx, ContentRepo.Book book, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.book = book;
        int[] counts = new int[book.chapters.size()];
        for (int i = 0; i < counts.length; i++) counts[i] = book.chapters.get(i).sentences.size();
        this.coord = new SentenceCoord(counts);
        this.listener = listener;
    }

    @Override public SentenceCoord coord() { return coord; }

    @Override public ContentRepo.Book book() { return book; }

    @Override public boolean isActive() { return alive; }

    @Override public boolean isPlaying() { return alive && !paused; }

    @Override public int currentFlat() { return flat; }

    @Override
    public double currentFrac() {
        if (chunks == null || !announced) return 0;
        int total = 0, before = 0;
        for (int i = 0; i < chunks.size(); i++) {
            if (i < chunk) before += chunks.get(i).length();
            total += chunks.get(i).length();
        }
        return total == 0 ? 0 : Math.min(0.9999, (before + charInChunk) / (double) total);
    }

    @Override
    public void start(int startFlat, float s) {
        if (alive) return;
        speed = SpeedControl.clamp(s);
        alive = true;
        paused = false;
        moveTo(Math.max(0, Math.min(startFlat, coord.total() - 1)));
        tts = new TextToSpeech(ctx, status -> main.post(() -> onInit(status)));
        main.postDelayed(startTimeout, START_TIMEOUT_MS);
    }

    private void onInit(int status) {
        if (!alive || tts == null) return;
        if (status != TextToSpeech.SUCCESS) {
            fail("这台手机的系统朗读用不了，可在「设置」里把导入文章朗读改成本地模型");
            return;
        }
        int r = tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            fail("系统朗读没有中文声音：请到手机「文字转语音」设置里下载中文");
            return;
        }
        tts.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build());
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) {
                main.post(() -> onChunkStart(id));
            }

            @Override public void onRangeStart(String id, int start, int end, int frame) {
                main.post(() -> {
                    if (indexOf(id) == chunk) charInChunk = start;
                });
            }

            @Override public void onDone(String id) {
                main.post(() -> onChunkDone(id));
            }

            @Override public void onError(String id) {
                main.post(() -> {
                    if (indexOf(id) >= 0) fail("系统朗读出错了，请再点一次播放");
                });
            }
        });
        ready = true;
        if (!paused) speakFromChunk();
    }

    /** 回调属于当前这一代时返回段号，否则 -1 */
    private int indexOf(String id) {
        if (!alive || id == null) return -1;
        int colon = id.indexOf(':');
        if (colon < 0 || !id.substring(0, colon).equals(String.valueOf(gen))) return -1;
        return Integer.parseInt(id.substring(colon + 1));
    }

    private void moveTo(int target) {
        flat = target;
        String text = target >= 0 && target < book.flat.size() ? book.flat.get(target).textS : "";
        chunks = TtsSentenceChunker.split(text == null ? "" : text);
        chunk = 0;
        charInChunk = 0;
        announced = false;
    }

    /** 从当前段起排给引擎（代号换新，之前排的作废） */
    private void speakFromChunk() {
        gen++;
        charInChunk = 0;
        main.removeCallbacks(startTimeout);
        if (!ready) return;
        tts.stop();
        if (chunks.isEmpty()) { // 没有可读的字：直接当读完
            final int g = gen;
            main.post(() -> {
                if (alive && !paused && g == gen) {
                    announce();
                    finishSentence();
                }
            });
            return;
        }
        tts.setSpeechRate(speed);
        for (int i = chunk; i < chunks.size(); i++) {
            int r = tts.speak(chunks.get(i),
                    i == chunk ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD,
                    null, gen + ":" + i);
            if (r != TextToSpeech.SUCCESS) {
                fail("系统朗读出错了，请再点一次播放");
                return;
            }
        }
        main.postDelayed(startTimeout, START_TIMEOUT_MS);
    }

    private void announce() {
        if (announced) return;
        announced = true;
        listener.onSentenceStart(flat);
    }

    private void onChunkStart(String id) {
        int i = indexOf(id);
        if (i < 0) return;
        main.removeCallbacks(startTimeout);
        chunk = i;
        charInChunk = 0;
        announce();
    }

    private void onChunkDone(String id) {
        int i = indexOf(id);
        if (i >= 0 && i == chunks.size() - 1) finishSentence();
    }

    private void finishSentence() {
        int done = flat;
        int next = ReadAloudCursor.next(coord, done, LoopSettings.mode(ctx));
        if (next < 0) {
            alive = false;
            listener.onSentenceDone(done, next); // 服务在回调里会调 stop
            release();
            return;
        }
        final int g = gen;
        listener.onSentenceDone(done, next);
        if (!alive || g != gen) return; // 回调里跳了句或停了
        moveTo(next);
        if (!paused) speakFromChunk();
    }

    @Override
    public void pause() {
        if (!alive || paused) return;
        paused = true;
        gen++;
        main.removeCallbacks(startTimeout);
        main.removeCallbacks(applySpeed);
        if (ready) tts.stop();
    }

    @Override
    public void resume() {
        if (!alive || !paused) return;
        paused = false;
        speakFromChunk();
    }

    @Override
    public void jumpTo(int target) {
        if (!alive) return;
        moveTo(Math.max(0, Math.min(target, coord.total() - 1)));
        gen++;
        if (!ready) return;
        if (paused) tts.stop();
        else speakFromChunk();
    }

    @Override
    public void setSpeed(float s) {
        float v = SpeedControl.clamp(s);
        if (v == speed) return;
        speed = v;
        main.removeCallbacks(applySpeed);
        main.postDelayed(applySpeed, SPEED_SETTLE_MS);
    }

    @Override
    public void stop() {
        alive = false;
        release();
    }

    private void release() {
        gen++;
        main.removeCallbacks(startTimeout);
        main.removeCallbacks(applySpeed);
        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
        }
        ready = false;
    }

    private void fail(String message) {
        if (!alive) return;
        alive = false;
        release();
        listener.onError(message);
    }
}
