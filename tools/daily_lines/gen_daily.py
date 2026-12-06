#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
每日一句：由 lines_src.py 生成 assets/daily/<bookId>_daily.json 并做校验。
这份文件既随 APK 内置，也是推 Gitee 的唯一来源（push_gitee.py 直接读它，不另存副本）。
用法：python3 tools/daily_lines/gen_daily.py（无第三方依赖）
口径（用户 2026-12-06）：内容一律只存简体；繁体日后由 App 内统一的繁简转换库现转，不在数据里存。
校验：
  · id 全局唯一；options 恰 3 项；必填字段非空
  · anchor（去标点）必须是 textS（去标点）的子串
  · 《大学》（内容包在仓内）：anchor 必须能在 assets/content/daxue.json 里命中句子，
    且命中句与本条首句一致——中庸/论语的内容包在 Gitee 上，由 App 运行时匹配
"""
import json, os, re, sys, hashlib
sys.path.insert(0, os.path.dirname(__file__))
from lines_src import BOOKS

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
ASSET_DIR = os.path.join(ROOT, "app/src/main/assets/daily")
PUNCT = re.compile(r"[，。、；：？！「」『』“”‘’（）《》〈〉…—\s,.;:?!'\"()]")

def norm(s):
    return PUNCT.sub("", s)

def check_daxue(lines):
    d = json.load(open(os.path.join(ROOT, "app/src/main/assets/content/daxue.json"), encoding="utf-8"))
    sents = [s for ch in d["chapters"] for s in ch["sentences"]]
    for ln in lines:
        hit = [s for s in sents if norm(ln["anchor"]) in norm(s["textS"])]
        assert hit, "daxue anchor 未命中: " + ln["id"]
        first = re.split(r"[。！？；]", ln["textS"])[0]
        assert norm(first) in norm(hit[0]["textS"]) or norm(hit[0]["textS"]) in norm(ln["textS"]), \
            "daxue 命中句与原文不一致: %s → %s" % (ln["id"], hit[0]["textS"])

def main():
    os.makedirs(ASSET_DIR, exist_ok=True)
    seen = set()
    for book_id, b in BOOKS.items():
        out_lines = []
        for ln in b["lines"]:
            for k in ("id", "source", "textS", "anchor", "trans", "insight", "question"):
                assert ln.get(k), (ln.get("id"), k)
            assert ln["id"] not in seen, "重复 id " + ln["id"]
            seen.add(ln["id"])
            assert len(ln["options"]) == 3, ln["id"]
            assert norm(ln["anchor"]) in norm(ln["textS"]), "anchor 不在原文里: " + ln["id"]
            o = dict(ln)
            o["gloss"] = [{"w": w, "d": dd} for w, dd in ln.get("gloss", [])]
            out_lines.append(o)
        if book_id == "daxue":
            check_daxue(b["lines"])
        doc = {"bookId": book_id, "title": b["title"], "version": 1, "lines": out_lines}
        text = json.dumps(doc, ensure_ascii=False, indent=1) + "\n"
        p1 = os.path.join(ASSET_DIR, book_id + "_daily.json")
        open(p1, "w", encoding="utf-8").write(text)
        print("%-10s %2d 句  md5=%s" % (book_id, len(out_lines), hashlib.md5(text.encode()).hexdigest()))

if __name__ == "__main__":
    main()
