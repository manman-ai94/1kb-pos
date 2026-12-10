# 改前（old-）改后（new-）每一屏的元素清单逐行比：一样的不说，不一样的列出来
import os, difflib, sys
names = sorted(f[4:-4] for f in os.listdir('.') if f.startswith('old-') and f.endswith('.txt'))
same = 0; total = 0
for n in names:
    a = open('old-%s.txt' % n, encoding='utf-8').read().split('\n')
    if not os.path.exists('new-%s.txt' % n):
        print('%s：改后没有这一屏' % n); continue
    b = open('new-%s.txt' % n, encoding='utf-8').read().split('\n')
    total += 1
    if a == b:
        same += 1
        print('%s：%d 个元素，一个不差' % (n, len(a)))
        continue
    print('%s：改前 %d 个、改后 %d 个，不一样的：' % (n, len(a), len(b)))
    for line in difflib.unified_diff(a, b, lineterm='', n=0):
        if line.startswith(('---', '+++', '@@')): continue
        print('    ' + line[:330])
print()
print('一共 %d 屏，其中 %d 屏一个不差' % (total, same))
