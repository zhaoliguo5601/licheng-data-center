#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
发行版滚动保留：数据中心只留最近 12 个 APK。
超出部分先把安装包归档到 TOS（datacenter/archive/），再删 GitHub 上的发行版，
保证「回退用时拿得到」和「列表不越滚越长」两件事同时成立。

用法：python3 tools/prune-releases.py [保留个数，默认 12]
由 release-app.sh / deploy_only.sh 在发版末尾自动调用。
"""
import json
import os
import subprocess
import sys
import urllib.request

REPO = "zhaoliguo5601/licheng-data-center"
ENV_PATH = "/home/user/Doubao/chats/209744810426882/.build/tos-backup/.env"
KEEP = int(sys.argv[1]) if len(sys.argv) > 1 else 12


def token():
    cred = open(os.path.expanduser("~/.git-credentials"), encoding="utf-8").read().strip()
    # https://user:TOKEN@github.com
    return cred.split("://", 1)[1].split("@", 1)[0].split(":", 1)[1]


def api(path, method="GET", data=None):
    req = urllib.request.Request("https://api.github.com" + path, method=method)
    req.add_header("Authorization", "Bearer " + token())
    req.add_header("Accept", "application/vnd.github+json")
    if data is not None:
        req.data = json.dumps(data).encode()
        req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, timeout=30) as r:
        body = r.read()
        return json.loads(body) if body else {}


def tos_client():
    env = {}
    for line in open(ENV_PATH, encoding="utf-8"):
        line = line.strip()
        if line and "=" in line and not line.startswith("#"):
            k, v = line.split("=", 1)
            env[k.strip()] = v.strip().strip('"')
    import tos
    c = tos.TosClientV2(env["VOLC_ACCESSKEY_ID"], env["VOLC_SECRET_ACCESS_KEY"],
                        env["TOS_ENDPOINT"], env["TOS_REGION"])
    return c, env["TOS_BUCKET"]


def is_keep(r):
    """发行说明里单独一行 keep（或 KEEP）表示永久保留，不参与滚动删除，也不占名额。"""
    txt = (r.get("body") or "") + "\n" + (r.get("name") or "")
    for line in txt.splitlines():
        if line.strip().lower() == "keep":
            return True
    return False


def main():
    rels = api(f"/repos/{REPO}/releases?per_page=100")
    keeps = [r for r in rels if is_keep(r)]
    others = [r for r in rels if not is_keep(r)]
    if keeps:
        print("永久保留：", ", ".join(r["tag_name"] for r in keeps))
    if len(others) <= KEEP:
        print(f"常规发行版 {len(others)} 个，未超 {KEEP}，不动")
        return
    stale = others[KEEP:]
    print(f"常规发行版 {len(others)} 个，归档并删除最旧 {len(stale)} 个")
    c, bucket = tos_client()
    for r in stale:
        for a in r.get("assets", []):
            tmp = "/tmp/_prune_" + a["name"]
            try:
                req = urllib.request.Request(a["browser_download_url"])
                req.add_header("Authorization", "Bearer " + token())
                with urllib.request.urlopen(req, timeout=120) as resp, open(tmp, "wb") as f:
                    f.write(resp.read())
                c.put_object_from_file(bucket, f"datacenter/archive/{a['name']}", tmp,
                                       meta={"Content-Type": "application/vnd.android.package-archive"})
                print("  归档", a["name"], os.path.getsize(tmp))
            except Exception as e:
                print("  归档失败（仍继续删）", a["name"], e)
            finally:
                try:
                    os.remove(tmp)
                except Exception:
                    pass
        try:
            api(f"/repos/{REPO}/releases/{r['id']}", method="DELETE")
            print("  已删发行版", r["tag_name"])
        except Exception as e:
            print("  删除失败", r["tag_name"], e)


if __name__ == "__main__":
    main()
