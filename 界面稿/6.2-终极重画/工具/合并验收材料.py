# 把给 Gemini 验收用的几份文字材料合并成一个 txt：导读、这一轮的详细说明、真数据层 live.ts、接口定义 api/bar.ts、
# 后端带规则注释的几个核心服务。每一份前面有分隔行，写着它是什么、原来在哪、多少行。
# 用法：python3 合并验收材料.py <输出的 txt>
import io, os, sys, glob

out = sys.argv[1]
if os.path.exists(out): sys.exit('已经有同名的文件，不覆盖：' + out)

cands = glob.glob(os.path.expanduser('~/Library/CloudStorage/GoogleDrive-*/我的云端硬盘/1Kb酒吧收银-给Gemini-2026-12-10'))
if len(cands) != 1: sys.exit('没找到云盘里那个文件夹')
D = cands[0]
ROOT = '/Users/man/酒吧收银系统'
SRC = D + '/2-新界面的源码'
SVC = SRC + '/后端的几个服务'

# （放进去的名字，云盘里那一份，项目里的原件，一句话说它是什么）
ITEMS = [
    ('先看我.md', D + '/先看我.md', ROOT + '/文档/给Gemini-先看我-2026-12-10.md', '一页导读：现状、从哪看起'),
    ('这一轮改了什么-详细.md', D + '/这一轮改了什么-详细.md', ROOT + '/文档/给Gemini-6.2这一轮改了什么-2026-12-10.md', '这一轮的详细说明：做成了什么样、每个功能怎么落到后端、跟原型还不一样的地方、想请你看的 8 个问题'),
    ('live.ts', SRC + '/v62/live.ts', ROOT + '/代码/app/src/v62/live.ts', '前端的真数据层：把后端的数据转成原型 state 的形状，原型的每个函数在真数据下走这里的同名函数'),
    ('api/bar.ts', SRC + '/api/bar.ts', ROOT + '/代码/app/src/api/bar.ts', '前端调的全部接口和数据的形状，注释里写着每个接口干什么、有什么规矩'),
    ('BarOrderService.java', SVC + '/BarOrderService.java', None, '后端·订单：开台、点单、挂起叫起催单、转台并台联台搭台、待买单、认领、清台。规矩在类开头的注释里'),
    ('BarPayService.java', SVC + '/BarPayService.java', None, '后端·收款：应收怎么算、折扣抹零、低消补差、按品分账、签单挂账和回款、原位全退、改收款方式、预订定金。规矩在类开头的注释里'),
    ('BarReservationService.java', SVC + '/BarReservationService.java', None, '后端·预订锁台和定金：新建、到店开台、退定金、爽约没收'),
    ('BarShiftService.java', SVC + '/BarShiftService.java', None, '后端·交班：盲盘交班、老板验收后才开下一班'),
    ('BarGuestService.java', SVC + '/BarGuestService.java', None, '后端·客人端：扫桌码看酒单、本桌已点、呼叫服务、申请取存酒、自己点单、请邻桌喝一杯'),
    ('BarLiveService.java', SVC + '/BarLiveService.java', None, '后端·顶部实时任务：扫码加单、呼叫服务、取存酒、邻桌赠酒，谁先点谁认领'),
    ('BarStatsService.java', SVC + '/BarStatsService.java', None, '后端·看板：今晚、本周、本月的实收、单数、各渠道、走势'),
]
B = ROOT + '/代码/backend/yudao-module-bar/src/main/java/cn/iocoder/yudao/module/bar/service/'

parts, toc, notes = [], [], []
for i, (name, path, orig, what) in enumerate(ITEMS, 1):
    text = io.open(path, encoding='utf-8').read()
    orig = orig or (B + name)
    # 云盘里那一份跟项目里现在的是不是一样（不一样就用项目里现在的，并记一笔）
    cur = io.open(orig, encoding='utf-8').read()
    if cur != text:
        notes.append(name)
        text = cur
    lines = text.count('\n') + (0 if text.endswith('\n') else 1)
    toc.append(f'  {i:>2}. {name}（{lines} 行）—— {what}')
    bar = '=' * 100
    parts.append(f'\n\n{bar}\n【第 {i} 份 / 共 {len(ITEMS)} 份】{name}\n是什么：{what}\n行数：{lines}\n{bar}\n\n{text.rstrip()}\n\n{"-" * 40} 【{name} 到这里结束】 {"-" * 40}\n')

head = f'''1Kb 酒吧收银 · 6.2 这一轮 · 验收材料（合并版）
生成时间：2026-12-10

这一个文件里合并了 {len(ITEMS)} 份材料，按下面的顺序排。每一份前面有一行等号的分隔，写着它是第几份、是什么。
建议的看法：先看第 1、2 份（说明），再带着问题去第 3、4 份（前端）和后面几份（后端的规矩）里找对应的代码。
对照图另外放在同一个文件夹里（镜像店对照图-第 N 张，每张里 4 屏，屏的上面写着原来的文件名）。

目录：
''' + '\n'.join(toc) + '\n'
io.open(out, 'w', encoding='utf-8').write(head + ''.join(parts))
print('写好了：', out)
print('一共', len(ITEMS), '份，', (head + ''.join(parts)).count('\n'), '行，', round(os.path.getsize(out) / 1024), 'KB')
print('跟云盘里那一份不一样、用了项目里现在的：', '、'.join(notes) if notes else '没有，全都一样')
