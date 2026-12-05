package com.ti.songdu;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 建议消息的本地规律引擎（DESIGN.md §2A，纯逻辑、无 Android 依赖，
 * harness 直驱）：吃 90 天 ops 日志（只含经聊天确认落账的 ops，是落账
 * 回执留存、不是计数存储——任何统计都不读它，删光不影响账本），按四类
 * 确定性模式预测「今天会说什么」，文案由 AiPhraseTemplate 套用户句式。
 *
 * 模式（§2A 表）：P1 逐日递增／P2 交替 ABAB／P3 固定重复／P4 间隔周期。
 * 通用纪律：置信 ≥0.7 才出、上限 3 条、同书同目标去重留最高、预测的账
 * 今天已落成就不出、样本最后一天距今 >7 天的模式休眠。
 *
 * miss 口径（§2A 失效与降权）：建议被展示后，次日重算时对账结算——
 * 预测在当天落成 → 不记 miss 且计数清零；当天落了别的账 → 不记 miss
 * （以实际账为准，模式按新样本重推）；当天没有任何落账 → 记一次 miss。
 * miss 1 次置信 −0.1、2 次减半、≥3 次丢弃该模式并冷却 14 天（冷却
 * 到期计数自动清零）。在线建议没有本地模式归属，不走 miss 结算。
 */
public final class AiSuggestionEngine {

    // ---------------- 数据形态 ----------------

    /** ops 日志一条：一次确认落账里的一条 op（source 恒为 chat 落账回执）。 */
    public static final class OpEntry {
        public final LocalDate date;
        public final String bookId;
        public final boolean bookScope;
        public final int chapterIndex; // 单篇时有效，整本为 -1
        public final String mode;      // delta / set（落账时的原 mode）
        public final int value;        // delta 时为增减量，set 时为目标值
        public final long batchId;     // 同一次确认同批

        public OpEntry(LocalDate date, String bookId, boolean bookScope, int chapterIndex,
                       String mode, int value, long batchId) {
            this.date = date;
            this.bookId = bookId;
            this.bookScope = bookScope;
            this.chapterIndex = chapterIndex;
            this.mode = mode;
            this.value = value;
            this.batchId = batchId;
        }
    }

    /**
     * 日模板（一天落账 ops 的归一形态）：只有三种「一句话能说清」的干净
     * 形态——单篇、整本、连续篇序等遍数区间；杂烩日（多书、遍数参差、
     * 不连续）归一为 null，不进任何模式（宁缺毋滥）。
     */
    public static final class DayShape {
        public static final int CHAPTER = 0;
        public static final int BOOK = 1;
        public static final int RANGE = 2;

        public int kind;
        public String bookId;
        public int chapterIndex = -1;      // CHAPTER 时
        public int rangeStart = -1, rangeEnd = -1; // RANGE 时（含端点）
        public int value;

        public String sig() {
            switch (kind) {
                case BOOK:
                    return bookId + "|B|" + value;
                case RANGE:
                    return bookId + "|R|" + rangeStart + "-" + rangeEnd + "|" + value;
                default:
                    return bookId + "|C|" + chapterIndex + "|" + value;
            }
        }

        /** 去重键：同一本书的同一目标（篇／整本／区间）只留最高置信一条。 */
        String targetKey() {
            switch (kind) {
                case BOOK:
                    return bookId + "|B";
                case RANGE:
                    return bookId + "|R|" + rangeStart + "-" + rangeEnd;
                default:
                    return bookId + "|C|" + chapterIndex;
            }
        }

        DayShape copy() {
            DayShape s = new DayShape();
            s.kind = kind;
            s.bookId = bookId;
            s.chapterIndex = chapterIndex;
            s.rangeStart = rangeStart;
            s.rangeEnd = rangeEnd;
            s.value = value;
            return s;
        }
    }

    /** 一个模式的失效状态（按模式签名存，落盘在 AiSuggestStore）。 */
    public static final class PatternState {
        public int misses;
        public LocalDate lastMissDate;
        public LocalDate cooldownUntil;
    }

    /** 一条「建议曾被展示」的记录，供次日 miss 结算。 */
    public static final class ShownRecord {
        public LocalDate date;
        public String patternSig;
        public String predictedSig;
        public boolean settled;

        public ShownRecord(LocalDate date, String patternSig, String predictedSig) {
            this.date = date;
            this.patternSig = patternSig;
            this.predictedSig = predictedSig;
        }
    }

    public static final class Suggestion {
        public String text;
        public double confidence;
        public String patternSig;
        public DayShape predicted;
    }

    // ---------------- 归一 ----------------

    /** 一批（同日同批或整日）ops 归一为干净形态；不干净返回 null。 */
    public static DayShape batchShapeOf(List<OpEntry> ops) {
        if (ops == null || ops.isEmpty()) return null;
        String bookId = ops.get(0).bookId;
        int value = ops.get(0).value;
        for (OpEntry o : ops) {
            if (!bookId.equals(o.bookId)) return null;
        }
        if (ops.size() == 1 && ops.get(0).bookScope) {
            if (value < 1) return null;
            DayShape s = new DayShape();
            s.kind = DayShape.BOOK;
            s.bookId = bookId;
            s.value = value;
            return s;
        }
        // 其余必须是同书单篇 ops（整本 op 不许与单篇 op 同批出现）
        List<Integer> idx = new ArrayList<>();
        for (OpEntry o : ops) {
            if (o.bookScope) return null;
            if (o.value != value) return null;
            if (o.chapterIndex < 0) return null;
            idx.add(o.chapterIndex);
        }
        if (value < 1) return null;
        Collections.sort(idx);
        for (int i = 1; i < idx.size(); i++) {
            if (idx.get(i) == idx.get(i - 1)) return null; // 同篇同批两条，不归一
        }
        DayShape s = new DayShape();
        s.bookId = bookId;
        s.value = value;
        if (idx.size() == 1) {
            s.kind = DayShape.CHAPTER;
            s.chapterIndex = idx.get(0);
            return s;
        }
        for (int i = 1; i < idx.size(); i++) {
            if (idx.get(i) != idx.get(i - 1) + 1) return null; // 不连续
        }
        s.kind = DayShape.RANGE;
        s.rangeStart = idx.get(0);
        s.rangeEnd = idx.get(idx.size() - 1);
        return s;
    }

    /** 整日 ops → 日模板（按 §2A：日模板看整日的集合）。 */
    public static DayShape dayShapeOf(List<OpEntry> dayOps) {
        return batchShapeOf(dayOps);
    }

    // ---------------- miss 结算 ----------------

    /**
     * 冷却到期的状态归一化：misses 清零、冷却标记摘除。结算与计算两处
     * 入口都先做——否则冷却期满后若当天没有候选，残留的 misses>=3 会
     * 让模式复活后仍被置信调整永久压死。
     */
    static void normalizeStates(Map<String, PatternState> states, LocalDate today) {
        if (states == null) return;
        for (PatternState st : states.values()) {
            if (st.cooldownUntil != null && !today.isBefore(st.cooldownUntil)) {
                st.misses = 0;
                st.cooldownUntil = null;
            }
        }
    }

    /**
     * 结算所有「展示日 < 今天」的未结算记录（规则见类头）。states 与
     * shown 原地更新，调用方负责落盘。
     */
    public static void settleMisses(List<OpEntry> log, Map<String, PatternState> states,
                                    List<ShownRecord> shown, LocalDate today) {
        normalizeStates(states, today);
        if (shown == null || shown.isEmpty()) return;
        Map<LocalDate, DayShape> shapes = dayShapes(log);
        Set<LocalDate> daysWithOps = new HashSet<>();
        if (log != null) {
            for (OpEntry o : log) daysWithOps.add(o.date);
        }
        for (ShownRecord r : shown) {
            if (r.settled || !r.date.isBefore(today)) continue;
            r.settled = true;
            DayShape actual = shapes.get(r.date);
            PatternState st = states.computeIfAbsent(r.patternSig, k -> new PatternState());
            if (actual != null && actual.sig().equals(r.predictedSig)) {
                st.misses = 0; // 预测落成：不记 miss，计数清零
                st.cooldownUntil = null;
            } else if (daysWithOps.contains(r.date)) {
                // 当天落了别的账：不记 miss，以实际账为准
            } else {
                st.misses++;
                st.lastMissDate = r.date;
                if (st.misses >= 3) {
                    st.cooldownUntil = r.date.plusDays(14);
                }
            }
        }
    }

    // ---------------- 模式检测与出建议 ----------------

    private static final class Cand {
        String patternSig;
        DayShape predicted;
        double baseConf;
    }

    /**
     * 出建议：先用 settleMisses 结算过的 states 调用本方法。log 为空或
     * 样本不足时返回空表（冷启动不显示建议区）。
     */
    public static List<Suggestion> compute(List<OpEntry> log,
                                           AiPhraseTemplate.Library lib,
                                           Map<String, PatternState> states,
                                           AiPassPlanner.Catalog catalog,
                                           Map<String, String> units,
                                           LocalDate today) {
        List<Suggestion> out = new ArrayList<>();
        if (log == null || log.isEmpty() || catalog == null) return out;
        normalizeStates(states, today);
        Map<LocalDate, DayShape> shapes = dayShapes(log);
        DayShape todayShape = shapes.get(today);
        LocalDate yesterday = today.minusDays(1);

        List<Cand> cands = new ArrayList<>();
        detectP1(shapes, catalog, yesterday, cands);
        detectP2(shapes, yesterday, cands);
        detectP3(shapes, today, yesterday, cands);
        detectP4(shapes, today, cands);

        // 今日已落成的不出；miss 降权与冷却；门槛过滤
        List<Suggestion> kept = new ArrayList<>();
        for (Cand c : cands) {
            if (todayShape != null && todayShape.sig().equals(c.predicted.sig())) continue;
            // P1 的下一篇是按昨天的进度推的：今天这本书已记了别的篇，
            // 窗口按实际账滚动，这条预测已过时（§2A 通用规则 4 的滚动口径）
            if (todayShape != null && c.patternSig.startsWith("P1|")
                    && todayShape.kind == DayShape.CHAPTER
                    && todayShape.bookId.equals(c.predicted.bookId)) continue;
            PatternState st = states == null ? null : states.get(c.patternSig);
            double conf = c.baseConf;
            if (st != null) {
                if (st.cooldownUntil != null) {
                    if (!today.isAfter(st.cooldownUntil)) continue;
                    st.misses = 0; // 冷却到期，计数清零（状态由调用方落盘）
                    st.cooldownUntil = null;
                }
                if (st.misses >= 3) continue;
                if (st.misses == 1) conf -= 0.1;
                else if (st.misses == 2) conf *= 0.5;
            }
            if (conf < 0.7 - 1e-9) continue;
            Suggestion s = new Suggestion();
            s.confidence = conf;
            s.patternSig = c.patternSig;
            s.predicted = c.predicted;
            kept.add(s);
        }
        // 同书同目标去重（留最高），按置信降序，上限 3 条
        kept.sort(Comparator.comparingDouble((Suggestion s) -> s.confidence).reversed());
        Set<String> seenTargets = new HashSet<>();
        for (Suggestion s : kept) {
            if (!seenTargets.add(s.predicted.targetKey())) continue;
            s.text = AiPhraseTemplate.render(s.predicted, lib, catalog, units);
            out.add(s);
            if (out.size() >= 3) break;
        }
        return out;
    }

    /** P1 逐日递增：同书单篇、篇序连日 +1、遍数相同，≥3 天且跑道止于昨天。 */
    private static void detectP1(Map<LocalDate, DayShape> shapes,
                                 AiPassPlanner.Catalog catalog,
                                 LocalDate yesterday, List<Cand> cands) {
        DayShape last = shapes.get(yesterday);
        if (last == null || last.kind != DayShape.CHAPTER) return;
        AiPassPlanner.Book book = catalog.find(last.bookId);
        if (book == null) return;
        int len = 1;
        LocalDate d = yesterday;
        while (true) {
            LocalDate prev = d.minusDays(1);
            DayShape p = shapes.get(prev);
            if (p == null || p.kind != DayShape.CHAPTER || !p.bookId.equals(last.bookId)
                    || p.value != last.value) break;
            DayShape cur = shapes.get(d);
            if (cur == null || p.chapterIndex != cur.chapterIndex - 1) break;
            len++;
            d = prev;
        }
        if (len < 3) return;
        if (last.chapterIndex + 1 >= book.chapterCount()) return; // 下一篇超出目录
        DayShape pred = last.copy();
        pred.chapterIndex = last.chapterIndex + 1;
        Cand c = new Cand();
        c.patternSig = "P1|" + last.bookId + "|" + last.value;
        c.predicted = pred;
        c.baseConf = Math.min(0.95, 0.7 + 0.1 * (len - 3));
        cands.add(c);
    }

    /** P2 交替：两个日模板严格隔日交替 ≥4 天，跑道止于昨天，建议轮到的另一组。 */
    private static void detectP2(Map<LocalDate, DayShape> shapes,
                                 LocalDate yesterday, List<Cand> cands) {
        DayShape last = shapes.get(yesterday);
        if (last == null) return;
        // 从昨天往回数：偶数位必须是 A（昨天的模板）、奇数位必须是 B
        String sigA = last.sig();
        String sigB = null;
        DayShape shapeB = null;
        int len = 1;
        for (int i = 1; ; i++) {
            DayShape p = shapes.get(yesterday.minusDays(i));
            if (p == null) break;
            if (i % 2 == 1) {
                if (sigB == null) {
                    if (p.sig().equals(sigA)) break; // 连排同模板，不是交替
                    sigB = p.sig();
                    shapeB = p;
                } else if (!p.sig().equals(sigB)) {
                    break;
                }
            } else if (!p.sig().equals(sigA)) {
                break;
            }
            len++;
        }
        if (sigB == null || len < 4) return;
        Cand c = new Cand();
        String lo = sigA.compareTo(sigB) < 0 ? sigA : sigB;
        String hi = sigA.compareTo(sigB) < 0 ? sigB : sigA;
        c.patternSig = "P2|" + lo + "|" + hi;
        c.predicted = shapeB.copy(); // 昨天是 A，今天轮到 B
        int cycles = len / 2;
        c.baseConf = cycles >= 3 ? 0.95 : 0.85;
        cands.add(c);
    }

    /** P3 固定重复：同日模板连排 ≥3 天止于昨天，或最近 5 天里 ≥4 天相同。 */
    private static void detectP3(Map<LocalDate, DayShape> shapes,
                                 LocalDate today, LocalDate yesterday, List<Cand> cands) {
        DayShape last = shapes.get(yesterday);
        if (last != null) {
            int len = 0;
            LocalDate d = yesterday;
            while (true) {
                DayShape s = shapes.get(d);
                if (s == null || !s.sig().equals(last.sig())) break;
                len++;
                d = d.minusDays(1);
            }
            if (len >= 3) {
                Cand c = new Cand();
                c.patternSig = "P3|" + last.sig();
                c.predicted = last.copy();
                c.baseConf = len >= 5 ? 0.9 : 0.8;
                cands.add(c);
                return;
            }
        }
        // 最近 5 天（含昨天往回 5 天）里同一模板 ≥4 天
        Map<String, Integer> counts = new HashMap<>();
        Map<String, DayShape> bySig = new HashMap<>();
        Map<String, LocalDate> lastSeen = new HashMap<>();
        for (int i = 1; i <= 5; i++) {
            DayShape s = shapes.get(today.minusDays(i));
            if (s == null) continue;
            counts.merge(s.sig(), 1, Integer::sum);
            bySig.put(s.sig(), s);
            lastSeen.put(s.sig(), today.minusDays(i));
        }
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (e.getValue() >= 4) {
                // 样本最后一天距今 >7 天不可能（窗口只有 5 天），休眠不另判
                Cand c = new Cand();
                c.patternSig = "P3|" + e.getKey();
                c.predicted = bySig.get(e.getKey()).copy();
                c.baseConf = 0.8;
                cands.add(c);
            }
        }
    }

    /** P4 间隔周期：同日模板以固定间隔 g（2–7 天）出现 ≥3 次，只在到期日出。 */
    private static void detectP4(Map<LocalDate, DayShape> shapes,
                                 LocalDate today, List<Cand> cands) {
        Map<String, List<LocalDate>> occ = new TreeMap<>();
        Map<String, DayShape> bySig = new HashMap<>();
        for (Map.Entry<LocalDate, DayShape> e : shapes.entrySet()) {
            occ.computeIfAbsent(e.getValue().sig(), k -> new ArrayList<>()).add(e.getKey());
            bySig.put(e.getValue().sig(), e.getValue());
        }
        for (Map.Entry<String, List<LocalDate>> e : occ.entrySet()) {
            List<LocalDate> dates = e.getValue();
            Collections.sort(dates);
            if (dates.size() < 3) continue;
            // 取尾部等距段：从最后一次往回，间隔恒定的最长段
            long g = -1;
            int run = 1;
            for (int i = dates.size() - 1; i > 0; i--) {
                long gap = dates.get(i).toEpochDay() - dates.get(i - 1).toEpochDay();
                if (g == -1) {
                    if (gap < 2 || gap > 7) { run = 1; break; }
                    g = gap;
                    run = 2;
                } else if (gap == g) {
                    run++;
                } else {
                    break;
                }
            }
            if (g < 2 || run < 3) continue;
            LocalDate lastDate = dates.get(dates.size() - 1);
            if (!lastDate.plusDays(g).equals(today)) continue; // 只在到期日
            Cand c = new Cand();
            c.patternSig = "P4|" + e.getKey() + "|" + g;
            c.predicted = bySig.get(e.getKey()).copy();
            c.baseConf = run >= 4 ? 0.85 : 0.75;
            cands.add(c);
        }
    }

    // ---------------- 工具 ----------------

    private static Map<LocalDate, DayShape> dayShapes(List<OpEntry> log) {
        Map<LocalDate, List<OpEntry>> byDay = new TreeMap<>();
        if (log != null) {
            for (OpEntry o : log) {
                byDay.computeIfAbsent(o.date, k -> new ArrayList<>()).add(o);
            }
        }
        Map<LocalDate, DayShape> out = new HashMap<>();
        for (Map.Entry<LocalDate, List<OpEntry>> e : byDay.entrySet()) {
            DayShape s = dayShapeOf(e.getValue());
            if (s != null) out.put(e.getKey(), s);
        }
        return out;
    }

    private AiSuggestionEngine() {
    }
}
