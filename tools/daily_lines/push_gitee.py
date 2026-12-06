#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
把 app/src/main/assets/daily/<bookId>_daily.json 推到各书的 Gitee 仓：daily/<bookId>_daily.json。

  书仓怎么找：读目录仓 shixi-catalog 的 catalog.json，按 bookId 取 repo；
  catalog 里还没登记的书按一书一仓的命名约定用 shixi-<bookId>（如 shixi-daxue）。
  App 端 DailyContent.maybeRefreshOnline 用同一规则去拉，两边口径一致。
  只动 daily/ 这一个文件，不碰 index.json、README 与书包文件。

用法（令牌走 Authorization 请求头，不进 URL；只从环境变量读，绝不写进仓库）：
  GITEE_TOKEN=… python3 tools/daily_lines/push_gitee.py          # 只看计划，不改任何东西
  GITEE_TOKEN=… python3 tools/daily_lines/push_gitee.py --push   # 真推，推完逐个读回比对 md5
内容未变的文件自动跳过。无第三方依赖。
"""
import base64, hashlib, json, os, sys, urllib.error, urllib.parse, urllib.request

OWNER = "gty3310"
CATALOG_REPO = "shixi-catalog"
BRANCH = "master"
API = "https://gitee.com/api/v5/repos/%s/%s/contents/%s"
ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
ASSET_DIR = os.path.join(ROOT, "app/src/main/assets/daily")


def repo_for(book_id, repo_of):
    return repo_of.get(book_id) or "shixi-" + book_id


def call(method, repo, path, token, data=None):
    url = API % (OWNER, repo, urllib.parse.quote(path))
    if method == "GET":
        url += "?" + urllib.parse.urlencode({"ref": BRANCH})
        body = None
    else:
        body = urllib.parse.urlencode(dict(data, branch=BRANCH)).encode()
    req = urllib.request.Request(url, data=body, method=method)
    if token:  # 未设置时交给网络代理注入（云端会话）
        req.add_header("Authorization", "token " + token)
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return json.loads(r.read().decode() or "null")
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return None
        raise SystemExit("%s %s/%s 失败：HTTP %d %s" % (method, repo, path, e.code, e.read()[:200]))


def remote(repo, path, token):
    """返回 (sha, bytes)；不存在返回 (None, None)"""
    o = call("GET", repo, path, token)
    if not o or isinstance(o, list) or "sha" not in o:
        return None, None
    return o["sha"], base64.b64decode(o.get("content") or "")


def main():
    token = os.environ.get("GITEE_TOKEN", "").strip()
    push = "--push" in sys.argv[1:]
    _, cat = remote(CATALOG_REPO, "catalog.json", token)
    repo_of = {b["id"]: b["repo"] for b in json.loads(cat.decode())["books"]} if cat else {}
    for name in sorted(os.listdir(ASSET_DIR)):
        if not name.endswith("_daily.json"):
            continue
        book_id = name[:-len("_daily.json")]
        repo = repo_for(book_id, repo_of)
        path = "daily/" + name
        local = open(os.path.join(ASSET_DIR, name), "rb").read()
        sha, cur = remote(repo, path, token)
        md5 = hashlib.md5(local).hexdigest()
        if cur == local:
            print("= %-10s %s/%s 已是最新" % (book_id, repo, path))
            continue
        act = "更新" if sha else "新建"
        print("%s %-10s %s/%s  %s  md5=%s" % ("→" if push else "?", book_id, repo, path, act, md5))
        if not push:
            continue
        data = {"content": base64.b64encode(local).decode(), "message": "今日一句：%s 精选句（%s）" % (book_id, act)}
        if sha:
            data["sha"] = sha
            call("PUT", repo, path, token, data)
        else:
            call("POST", repo, path, token, data)
        _, back = remote(repo, path, token)
        ok = back is not None and hashlib.md5(back).hexdigest() == md5
        print("  读回核对：%s" % ("一致" if ok else "不一致！"))
        if not ok:
            sys.exit(1)
    if not push:
        print("（以上为计划；加 --push 真推）")


if __name__ == "__main__":
    main()
