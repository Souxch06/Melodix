#!/usr/bin/env python3
"""Lists, from decoded smali, every place that looks a view up by a numeric id and casts it to a type.

For each `const vN, 0x7f......` followed (within a few lines) by `findViewById(I)` and a `check-cast` of the result, prints
`<id name>\t<cast class (dotted)>\t<smali file>`. The names come from res/values/public.xml of the same tree. A test then
checks that the real inflated layout holds a view of that type under that id: a mismatch is a ClassCastException at launch.

Usage: extract_view_casts.py DECODED_DIR [OUT.tsv]
"""
import glob
import os
import re
import sys


def main(root, out):
    pub = open(os.path.join(root, 'res/values/public.xml'), encoding='utf-8').read()
    names = {i: n for n, i in re.findall(r'<public type="id" name="([^"]+)" id="(0x[0-9a-f]+)"', pub)}
    rows = set()
    files = glob.glob(os.path.join(root, 'smali*', '**', '*.smali'), recursive=True)
    for path in files:
        lines = open(path, encoding='utf-8', errors='replace').read().split('\n')
        for k, line in enumerate(lines):
            m = re.match(r'\s*const(?:/16)?\s+(\w+),\s*(0x7f[0-9a-f]{6})\b', line)
            if not m or m.group(2) not in names:
                continue
            window = lines[k + 1:k + 30]
            for j, l2 in enumerate(window):
                if 'findViewById' in l2 and m.group(1) in l2:
                    result = None
                    for l3 in window[j + 1:j + 18]:
                        s3 = l3.strip()
                        if s3.startswith('invoke-') or s3.startswith(':') or s3.startswith('.catch'):
                            break   # another call or a new block: the register no longer holds the looked-up view
                        r = re.match(r'\s*move-result-object\s+(\w+)', l3)
                        if r:
                            result = r.group(1)
                        c = re.match(r'\s*check-cast\s+(\w+),\s*L([^;]+);', l3)
                        if c and result and c.group(1) == result:
                            rows.add((names[m.group(2)], c.group(2).replace('/', '.'), os.path.basename(path)))
                            break
                    break
    text = ''.join('%s\t%s\t%s\n' % r for r in sorted(rows))
    if out:
        open(out, 'w', encoding='utf-8').write(text)
    else:
        sys.stdout.write(text)
    return len(rows)


if __name__ == '__main__':
    if len(sys.argv) < 2:
        raise SystemExit('usage: extract_view_casts.py DECODED_DIR [OUT.tsv]')
    main(sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else None)
