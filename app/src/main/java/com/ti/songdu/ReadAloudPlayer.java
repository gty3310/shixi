package com.ti.songdu;

/**
 * 导入文档的朗读源：两种实现（系统朗读 {@link SystemReadAloudSource}、本地模型
 * {@link ReadAloudSource}），服务层只认这一套。坐标是句序号；都不记遍、不写位置。
 */
public interface ReadAloudPlayer {

    /** 回调都在主线程 */
    interface Listener {
        /** 某句开始出声 */
        void onSentenceStart(int flat);
        /** 某句读完，去向 next（-1＝书末读完） */
        void onSentenceDone(int flat, int next);
        /** 合成或播放失败；源已停 */
        void onError(String message);
    }

    SentenceCoord coord();

    ContentRepo.Book book();

    /** 从 startFlat 起读 */
    void start(int startFlat, float speed);

    boolean isActive();

    boolean isPlaying();

    /** 当前句（局部句号） */
    int currentFlat();

    /** 当前句读到几成（0–1；未开始出声为 0） */
    double currentFrac();

    void pause();

    void resume();

    /** 跳到某句：手上那一句立刻放下 */
    void jumpTo(int target);

    void setSpeed(float s);

    void stop();
}
