# -*- coding: utf-8 -*-
# 比两边量出来的结果：工具/收到的/dump-proto.json（原型）和 dump-ours.json（我们）。用法：python3 diff.py [场景名开头] [-v]
import json, sys, io, os, collections
D = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..', '工具', '收到的')
a = json.load(io.open(os.path.join(D, 'dump-proto.json'), encoding='utf-8'))
b = json.load(io.open(os.path.join(D, 'dump-ours.json'), encoding='utf-8'))
want = [x for x in sys.argv[1:] if not x.startswith('-')]
verbose = '-v' in sys.argv
tot = 0
for name in a:
    if want and not any(name.startswith(w) for w in want): continue
    A, B = collections.Counter(a[name]), collections.Counter(b.get(name, []))
    onlyA, onlyB = list((A - B).elements()), list((B - A).elements())
    same = sum((A & B).values())
    tot += len(onlyA) + len(onlyB)
    print('%s  一样 %d  只有原型 %d  只有我们 %d' % (name, same, len(onlyA), len(onlyB)))
    if verbose or want:
        for x in onlyA[:40]: print('   原型:', x[:230])
        for x in onlyB[:40]: print('   我们:', x[:230])
print('合计对不上', tot, '条')
