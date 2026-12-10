# 给 Gemini 第二轮复验用的（2026-12-10）：把改动清单、两张补图、这一轮改过的代码放进桌面的"发给Gemini/第二轮复验"。
# 用法：python3 合并复验材料.py <改动清单的底稿> <放拼图的文件夹>
# 已经有同名的不覆盖；放完把整个文件夹查一遍有没有密码（只报位置不显示值）。
import io, os, sys, shutil
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import pack_for_gemini as pk

draft, pics = sys.argv[1], sys.argv[2]
ROOT = '/Users/man/酒吧收银系统'
OUT = os.path.expanduser('~/Desktop/发给Gemini/第二轮复验')
os.makedirs(OUT, exist_ok=True)

VERIFY = ('本机自动测试 558 条全过（上一轮是 551 条）；微信开发者工具的模拟器里用临时测试店把整套真点了一遍、每点一步去后端核对数，113 条全对；'
          '演示模式跟原型逐项量的比对还是 132 条对不上，跟改之前一样、没有新增；前端类型检查 0 错。没在真手机上验。')
NOTE = ('说明两点：\n'
        '- 模拟器里能滚动的列表右边会画一条细滚动条（13 那张压到了金额的最后一位）。代码里是关了滚动条的，真手机上是不是还有没验。\n'
        '- 同一个文件夹里的《复验代码-第二轮.txt》是这一轮改过的代码原文（前端真数据层、接口定义、后端 10 个服务、4 个建表脚本、新加的两个页面），想对着代码核的话看它。\n')

def put(name, text):
    p = os.path.join(OUT, name)
    if os.path.exists(p): sys.exit('已经有同名的文件，不覆盖：' + p)
    io.open(p, 'w', encoding='utf-8').write(text)
    print('写了', name, len(text.encode('utf-8')), '字节')

s = io.open(draft, encoding='utf-8').read()
assert s.count('@@VERIFY@@') == 1 and s.count('@@NOTE@@') == 1
put('本轮改动清单.txt', s.replace('@@VERIFY@@', VERIFY).replace('@@NOTE@@', NOTE))

B = ROOT + '/代码/backend/yudao-module-bar/src/main/java/cn/iocoder/yudao/module/bar/service/'
A = ROOT + '/代码/app/src/'
Q = ROOT + '/代码/backend/sql/bar/'
ITEMS = [
    (A + 'v62/live.ts', '前端的真数据层（P0-1 结账页的钱、P0-3 回款方式、P0-4 原路退、P0-6 支出明细、P0-7 留余量，都在这里）'),
    (A + 'api/bar.ts', '前端调的全部接口和数据的形状'),
    (A + 'v62/views/ReservationsView.vue', '新页面：订台管理（P0-5）'),
    (A + 'v62/overlays/CustomerNoteModal.vue', '新弹层：熟客小抄'),
    (B + 'BarShiftService.java', '后端·交班：盲盘交班、验收只签字不卡营业（P0-2）'),
    (B + 'BarShiftLock.java', '后端·记到哪一班：去掉了"待验收就不许开班"（P0-2）'),
    (B + 'BarSettleService.java', '后端·结清记录：签单没回款的带 credit_pending，统计时不算（P0-3）'),
    (B + 'BarPayService.java', '后端·收款：签单回款时补记结清记录、回款方式、定金（P0-1、P0-3）'),
    (B + 'BarStatsService.java', '后端·看板：单数业绩不算没回款的签单；脉搏图跨天未交班、本月不带累计点'),
    (B + 'BarGuestService.java', '后端·客人端：本桌已点里的赠饮 ¥0、已付的酒原路退、giftDelivered（P0-4、P0-8）'),
    (B + 'BarReservationService.java', '后端·预订：带日期，只锁今晚（P0-5）'),
    (B + 'BarOrderService.java', '后端·订单：lockFreeTable（今晚锁着的桌开不了台）、搭台记同一拨（P0-5、P0-7）'),
    (B + 'BarMinSpendService.java', '后端·低消：搭台按整桌合计（P0-7）'),
    (B + 'BarCustomerService.java', '后端·熟客小抄'),
    (Q + '074_sit.sql', '建表脚本：搭台的"同一拨"'),
    (Q + '075_reserve_date.sql', '建表脚本：预订日期'),
    (Q + '076_credit_pending.sql', '建表脚本：签单没回款的结清记录'),
    (Q + '077_customer_note.sql', '建表脚本：熟客小抄'),
]
parts, toc = [], []
for i, (path, what) in enumerate(ITEMS, 1):
    text = io.open(path, encoding='utf-8').read()
    rel = os.path.relpath(path, ROOT)
    n = text.count('\n') + 1
    toc.append('%2d. %s（%d 行）：%s' % (i, rel, n, what))
    parts.append('\n\n' + '=' * 100 + '\n第 %d 份 / 共 %d 份　%s\n%s\n%d 行\n' % (i, len(ITEMS), rel, what, n) + '=' * 100 + '\n\n' + text)
head = ('1Kb 酒吧收银 · 6.2 第二轮复验 · 这一轮改过的代码原文（2026-12-10）\n'
        '都是项目里现在的原文，没删没改。先看同一个文件夹里的《本轮改动清单.txt》，它按 P0 一条条写了改在哪。\n\n目录：\n' + '\n'.join(toc) + '\n')
put('复验代码-第二轮.txt', head + ''.join(parts))

for f in sorted(os.listdir(pics)):
    if not f.endswith('.png'): continue
    dst = os.path.join(OUT, f)
    if os.path.exists(dst): sys.exit('已经有同名的文件，不覆盖：' + dst)
    shutil.copyfile(os.path.join(pics, f), dst)
    print('拷了', f, os.path.getsize(dst), '字节')

n, hits, k = pk.scan(sorted(os.listdir(OUT)), OUT)
print('查密码：看了 %d 个文本文件，对着 %d 个密码和 3 种样子查，%s' % (n, k, '一处都没有' if not hits else '有 %d 处！' % len(hits)))
for label, rel, c in hits: print('  ', label, '在', rel, c, '处')
