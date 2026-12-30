"""没有 aapt2 时，从 res/ 扫出一份占位 R.java，只供编译检查（数值无意义，绝不进安装包）。"""
import os
import re
import sys

res, out = sys.argv[1], sys.argv[2]
kinds = {'raw': {'preset_daxue_full'}}  # 音频不入库，占位


def add(kind, name):
    kinds.setdefault(kind, set()).add(name.replace('.', '_'))


for d in sorted(os.listdir(res)):
    base = d.split('-')[0]
    for f in sorted(os.listdir(os.path.join(res, d))):
        if base in ('drawable', 'layout', 'mipmap', 'xml', 'raw', 'anim', 'menu'):
            add(base, f.split('.')[0])
        if not f.endswith('.xml'):
            continue
        with open(os.path.join(res, d, f), encoding='utf-8') as fh:
            txt = fh.read()
        for m in re.finditer(r'@\+id/([\w.]+)', txt):
            add('id', m.group(1))
        if base == 'values':
            for m in re.finditer(r'<(color|string|dimen|style|bool|integer)\s+name="([\w.]+)"', txt):
                add(m.group(1), m.group(2))

i = 0x7f010000
lines = ['package com.ti.songdu;', 'public final class R {']
for kind, names in sorted(kinds.items()):
    lines.append(f' public static final class {kind} {{')
    for n in sorted(names):
        i += 1
        lines.append(f'  public static final int {n}=0x{i:x};')
    lines.append(' }')
lines.append('}')
with open(out, 'w', encoding='utf-8') as fh:
    fh.write('\n'.join(lines))
