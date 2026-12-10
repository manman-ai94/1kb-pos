# 把这一次走查的结果跟上一次的（基线）一条条对：只看"对/不对"和这一条查的是什么，
# 冒号后面的具体数（时间、单号）不比。
import sys, re, collections

def parse(path):
    out = []
    sec = ''
    for raw in open(path, encoding='utf-8'):
        line = raw.rstrip('\n')
        m = re.match(r'^== (.*) ==$', line.strip())
        if m:
            sec = m.group(1)
            continue
        m = re.match(r'^(对|不对)\s+(.*)$', line)
        if not m:
            continue
        st, rest = m.group(1), m.group(2)
        name = rest.split('：', 1)[0].strip()
        out.append((sec, name, st, rest))
    return out

# 新导航（2026-12-08）以后有三段换了名字（店员没有工作台了，店主的工作台叫看板）：
# 对的时候把这一次的段名换回基线里的段名，同一件事（查的那一句一字不差的）才对得上
ALIAS = {
    '店员：待出品清单、更多里的记一笔和沽清、订单、交班': '店员工作台：出品、快捷入口、记一笔',
    '店员：我的业绩、提成规则、我的': '店员工作台：今日订单、提成规则、本班',
    '看板（店主）：各个入口': '店主工作台：各个入口',
}

def keyed(rows):
    seen = collections.Counter()
    d = collections.OrderedDict()
    for sec, name, st, rest in rows:
        sec = ALIAS.get(sec, sec)
        k0 = (sec, name)
        seen[k0] += 1
        d[(sec, name, seen[k0])] = (st, rest)
    return d

base = keyed(parse(sys.argv[1]))
now = keyed(parse(sys.argv[2]))

def count(d, st):
    return sum(1 for v in d.values() if v[0] == st)

print('基线（上一次）：对 %d 条，不对 %d 条，共 %d 条' % (count(base, '对'), count(base, '不对'), len(base)))
print('这一次      ：对 %d 条，不对 %d 条，共 %d 条' % (count(now, '对'), count(now, '不对'), len(now)))

worse, better, same_bad, only_base, only_now = [], [], [], [], []
for k, (st, rest) in now.items():
    if k not in base:
        only_now.append((k, st, rest))
        continue
    bst, brest = base[k]
    if bst == '对' and st == '不对':
        worse.append((k, rest, brest))
    elif bst == '不对' and st == '对':
        better.append((k, rest, brest))
    elif bst == '不对' and st == '不对':
        same_bad.append((k, rest, brest))
for k, (st, rest) in base.items():
    if k not in now:
        only_base.append((k, st, rest))

def show(title, rows, f):
    print()
    print('%s：%d 条' % (title, len(rows)))
    for r in rows:
        print('  ' + f(r))

show('基线对、这次不对（要查）', worse, lambda r: '[%s] 这次：%s ｜基线：%s' % (r[0][0], r[1], r[2]))
show('基线不对、这次也不对（上次就复核过是脚本的问题）', same_bad, lambda r: '[%s] %s' % (r[0][0], r[1]))
show('基线不对、这次对了', better, lambda r: '[%s] %s' % (r[0][0], r[1]))
show('只有这次有的', only_now, lambda r: '[%s] %s  %s' % (r[0][0], r[1], r[2]))
show('只有基线有的', only_base, lambda r: '[%s] %s  %s' % (r[0][0], r[1], r[2]))
