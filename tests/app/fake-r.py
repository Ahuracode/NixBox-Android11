#!/usr/bin/env python3
"""tests/app/fake-r.py RES_DIR OUT_DIR PACKAGE...: writes an R.java per package from the resource folder (file names and @+id/ names),
so the app's Java compiles on a plain JVM without aapt2. The numbers are made up; tests never look resources up."""
import os, re, sys
res, out, pkgs = sys.argv[1], sys.argv[2], sys.argv[3:]
kinds = {}
def add(k, n): kinds.setdefault(k, set()).add(n.replace('.', '_'))
for d in sorted(os.listdir(res)):
    kind = d.split('-')[0]
    for f in sorted(os.listdir(os.path.join(res, d))):
        p = os.path.join(res, d, f); text = open(p, encoding='utf-8', errors='replace').read()
        for i in re.findall(r'@\+id/([A-Za-z0-9_]+)', text): add('id', i)
        if kind == 'values':
            for t, n in re.findall(r'<(string|style|color|dimen|bool|integer)\s+name="([^"]+)"', text): add(t, n)
        else: add(kind, os.path.splitext(f)[0])
n = 0x7f000001
for pkg in pkgs:
    d = os.path.join(out, *pkg.split('.')); os.makedirs(d, exist_ok=True)
    with open(os.path.join(d, 'R.java'), 'w') as w:
        w.write('package %s;\npublic final class R {\n' % pkg)
        for k in sorted(kinds):
            w.write(' public static final class %s { %s }\n' % (k, ' '.join('public static final int %s = %d;' % (x, n + i) for i, x in enumerate(sorted(kinds[k])))))
        w.write('}\n')
