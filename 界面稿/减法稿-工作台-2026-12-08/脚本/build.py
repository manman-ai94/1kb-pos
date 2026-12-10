#!/usr/bin/env python3
# 老板工作台减法稿的出图脚本。分三步，都不改应用的任何文件；截图用这台电脑上已有的 Chrome（不开窗口）。
#   python3 build.py long     把"改前"的真截图拼成从头到尾的长图（营业中 B0–B3，打烊以后 C0–C3）
#   python3 build.py mocks    画"改后"的几屏：用应用里现成的样式（App.vue、首页、WorkBoss、DigestCard 的 <style>）拼成静态页，再截成图。
#                             上面的数照 改前/接口回的数-*.json 写（临时测试店的接口原样回的），不自己编
#   python3 build.py boards   把"改前"的真截图和"改后"摆在一起，出对照图和一份 PDF
#   python3 build.py extra    补的一张：现在的店员版和老板版放在一起（都是真截图），见 extra.py
#   python3 build.py nav      导航和两版首页的稿（看板、工作台、底下那一条），见 nav.py、nav_boards.py；nav-mocks、nav-boards 是只跑一半
#   python3 build.py ia       功能梳理的稿（底下放哪几个、每个功能放哪），见 ia.py、ia_boards.py；ia-mocks、ia-boards 是只跑一半
import json, os, re, subprocess, sys, time, urllib.parse

ROOT = '/Users/man/酒吧收银系统'
APP = ROOT + '/代码/app/src'
BASE = ROOT + '/界面稿/减法稿-工作台-2026-12-08'
BEFORE = BASE + '/改前'
AFTER = BASE + '/改后'
SRC = AFTER + '/源文件'
BOARD = BASE + '/对照稿'
BSRC = BOARD + '/源文件'
CHROME = '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'
W, H = 390, 844  # 模拟器的屏幕（点）。真截图是 640×1386 像素，同一个长宽比


def url(p):
    return 'file://' + urllib.parse.quote(p)


def style_of(path):
    s = open(path, encoding='utf8').read()
    return re.search(r'<style[^>]*>(.*?)</style>', s, re.S).group(1)


def app_css():
    css = '\n'.join(style_of(APP + p) for p in ['/App.vue', '/pages/home/index.vue', '/components/WorkBoss.vue', '/components/DigestCard.vue'])
    css = css.replace('env(safe-area-inset-bottom)', '34px')  # 模拟器底下的安全区
    css = re.sub(r'(\d+(?:\.\d+)?)vh', lambda m: f'{float(m.group(1)) * H / 100:.2f}px', css)
    css = re.sub(r'(^|\n)\s*page\s*\{', r'\1.m-page {', css)
    return css


ICON = url(APP + '/static/icons') + '/'
REF = url(BEFORE + '/B0.png')  # 状态栏、微信胶囊从这张真截图上取
ARROW = f'<img class="wk-more-icon" src="{ICON}chevron.svg">'

MOCK_CSS = '''
html, body { margin: 0; background: #000; }
#phone { position: relative; width: 390px; overflow: hidden; transform: translateZ(0); background: #09090a; }
view { display: block; } text { display: inline; } img { display: block; }
/* 状态栏、胶囊：真截图上抠下来盖在上面；底下那条横杠照着画 */
.m-chrome { position: fixed; pointer-events: none; z-index: 999; background-image: url(%(ref)s); background-size: 390px 844px; background-repeat: no-repeat; mix-blend-mode: lighten; filter: contrast(1.6); }
.m-sb { left: 0; top: 0; width: 390px; height: 46px; background-position: 0 0; }
.m-cap { left: 290px; top: 48px; width: 100px; height: 42px; background-position: -290px -48px; }
.m-hi { position: fixed; z-index: 999; left: 137px; bottom: 8px; width: 116px; height: 5px; box-sizing: border-box; border-radius: 3px; background: #0b0b0c; border: 1px solid rgba(255, 255, 255, 0.38); }

/* ======== 改后才有的几样。数值都照现成的样式配（字号、行高、间距、颜色用的是 06 设计规范里的值） ======== */
/* 钱：实收、支出、结余合成一张卡片。大数字照规范放到 56；走势矮一点（56 → 30），第一屏好放下待办 */
.m-money { padding: 18px 20px 0; }
.m-money .wb-income-head { margin-bottom: 6px; }
.m-money .wk-big-num { font-size: 56px; line-height: 60px; }
.m-money .wk-big-yen { font-size: 24px; margin-right: 5px; }
.m-money .wb-bars { margin-top: 12px; height: 30px; }
.m-money .wb-bars-foot { margin-top: 5px; }
.m-ledger { margin-top: 12px; border-top: 0.5px solid var(--hair); padding: 10px 0 12px; display: flex; align-items: flex-start; gap: 12px; }
.m-ledger-cell { flex: 1; min-width: 0; }
.m-ledger .wb-ledger-num { margin-top: 4px; font-size: 20px; line-height: 26px; }
.m-ledger .wk-more-icon { align-self: center; }
/* 小结：平时只露第一句，点开看全文。箭头在小标题那一行的右边，句子占满整行（最多两行） */
.m-dg { margin-top: 12px; padding: 14px 14px 14px 18px; }
.m-dg-head { display: flex; align-items: center; gap: 10px; }
.m-dg-head .wk-more-icon { margin-left: auto; }
.m-dg-line { margin-top: 6px; padding-right: 4px; font-size: 15px; line-height: 22px; color: var(--txt); display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
/* 其余的收成一列，一行一样 */
.m-more { margin-top: 12px; padding: 0 14px 0 18px; }
.m-row { min-height: 56px; display: flex; align-items: center; gap: 10px; }
.m-row + .m-row { border-top: 0.5px solid var(--hair); }
.m-row-name { flex: none; font-size: 16px; color: var(--txt); }
.m-row-val { margin-left: auto; font-size: 15px; color: var(--mute); white-space: nowrap; }
.m-row-bar { margin-left: auto; width: 150px; margin-bottom: 0; height: 6px; border-radius: 3px; }
.m-loss-cell { flex: 1; min-width: 0; display: flex; align-items: center; gap: 6px; white-space: nowrap; }
.m-loss-lab { font-size: 14px; color: var(--txt2); }
.m-loss-num { font-size: 17px; font-weight: 500; color: var(--txt); }
/* 从底下滑出的面板：有多少内容就多高 */
.m-fit { min-height: 0; }
.m-sheet-title { display: block; font-size: 26px; line-height: 34px; font-weight: 600; color: #fff; }
.m-sheet-head { display: flex; align-items: center; }
.m-sheet-sub { display: block; margin-top: 4px; font-size: 13px; color: var(--mute); }
.m-sheet .dg-arrows { margin-right: -8px; }
.m-sheet .dg-line.is-first { margin-top: 14px; }
.m-sheet .wb-ratio { margin-top: 18px; }
.m-sheet .wb-loss-cells { padding-top: 8px; }
''' % {'ref': REF}

MEASURE = '<script>addEventListener("load", () => { document.title = "H=" + Math.ceil(document.querySelector(".bp").getBoundingClientRect().height) })</script>'


def page(body, tall=None, scroll=0):
    """一屏（tall 不给）或者从头到尾的长图（tall 给页面的高度）。scroll：这一屏往下划了多少"""
    h = tall or H
    return ('<!doctype html><html><head><meta charset="utf-8"><style>' + app_css() + MOCK_CSS + '</style></head><body>'
            f'<div id="phone" style="height: {h}px"><div style="margin-top: -{scroll}px">{body}</div>'
            '<div class="m-chrome m-sb"></div><div class="m-chrome m-cap"></div><div class="m-hi"></div></div>' + MEASURE + '</body></html>')


# ---------- 应用里的几样写法，照搬（utils/format.ts、WorkBoss.vue） ----------
def yuan(fen):
    a = abs(int(fen))
    s = f'{a // 100:,}'
    return s if a % 100 == 0 else f'{s}.{a % 100:02d}'


def money(fen):
    return ('−¥' if fen < 0 else '¥') + yuan(fen)


def sign(fen):
    return '−' if fen < 0 else ''


def clock(ms):
    return time.strftime('%H:%M', time.localtime(ms / 1000))


def js_round(x):
    return int(x + 0.5) if x >= 0 else -int(-x + 0.5)


METHOD_NAMES = ['', '微信', '支付宝', '现金', '团购券']
METHOD_TONES = ['', 'green', 'blue', 'amber', 'violet']


def load(name):
    return json.load(open(f'{BEFORE}/接口回的数-{name}.json', encoding='utf8'))


# ---------- 零件：现在就有的几块（照 WorkBoss.vue 的模板写） ----------
def nav(on='work', items=('work', 'tables', 'wine', 'ledger', 'perf')):
    names = {'work': '工作台', 'tables': '桌台', 'wine': '存酒', 'ledger': '记账', 'perf': '业绩'}
    cls = {5: ' is-five', 6: ' is-six'}.get(len(items), '')
    h = f'<view class="nav glass{cls}">'
    for k in items:
        h += f'<view class="nav-item{" is-on" if k == on else ""}"><img class="nav-icon" src="{ICON}{k}-{"on" if k == on else "off"}.svg"><text>{names[k]}</text></view>'
    return h + '</view>'


def home(inner, extra=''):
    """登录后的第一屏：标题区、内容面板、底部导航。顶上让的位置照模拟器（状态栏 47 + 14；头像往下挪 3，躲开胶囊）"""
    return f'''<view class="bp home">
  <view class="band is-full" style="padding-top: 61px">
    <text class="band-small" style="padding-right: 82px">二楼小酒馆 · 12月7日 周一</text>
    <view class="band-row"><text class="band-title serif">工作台</text><view class="band-me" style="transform: translateY(3px)"><view class="band-avatar serif">小</view></view></view>
  </view>
  <view class="panel is-full"><view class="wk">{inner}</view></view>
  {nav()}
  {extra}
</view>'''


def income_head():
    return ('<view class="wb-income-head"><text class="lab">实收</text><view class="wb-periods">'
            '<view class="wb-period is-on">今天</view><view class="wb-period">本周</view><view class="wb-period">本月</view></view></view>')


def big(b):
    return f'<view class="serif wk-big">{sign(b["today"])}<text class="wk-big-yen">¥</text><text class="silver-text wk-big-num">{yuan(b["today"])}</text></view>'


def compare(b):
    last = b['lastWeekSameTime']
    if last <= 0 or b['today'] < 0:
        return f'<text class="wb-compare">{b["orderCount"]} 单</text>'
    pct = js_round((b['today'] - last) / last * 100)
    day = '一二三四五六日'[b['weekday'] - 1]
    return f'<text class="wb-compare{" is-up" if pct >= 0 else ""}">较上周{day} {"+" if pct >= 0 else "−"}{abs(pct)}%</text>'


def bars(b, top=56):
    hourly = b['hourly']
    n = max(12, len(hourly))
    lst = [0] * (n - len(hourly)) + hourly
    mx = max(lst + [1])
    start = (time.localtime(b['dayStart'] / 1000).tm_hour + len(hourly) - n) % 24
    h = ''.join(f'<view class="wb-bar{" is-last" if i == n - 1 else ""}" style="height: {max(3, js_round(max(0, v) / mx * top))}px"></view>' for i, v in enumerate(lst))
    return f'<view class="wb-bars">{h}</view><view class="wb-bars-foot"><text>{start:02d}:00</text><text>现在</text></view>'


def todo(dot, title, sub, amt=''):
    return (f'<view class="wk-todo"><view class="dot dot-{dot}"></view><view class="wk-todo-info"><text class="wk-todo-title">{title}</text>'
            f'<text class="wk-todo-sub">{sub}</text></view>{amt}{ARROW}</view>')


def todo_block(d, wine_soon):
    orders = d['orders']
    nos = lambda lst: '、'.join(dict.fromkeys(o['tableNo'] for o in lst))
    unpaid = [o for o in orders if o['status'] == 0 and not o['reopened'] and o['unpaid'] > 0]
    pending = [o for o in orders if o['onTable'] and o['pendingBatchCount'] > 0]
    rows = []
    if unpaid:
        rows.append(todo('amber', f'未结 {len(unpaid)} 桌', nos(unpaid), f'<text class="wb-todo-amt serif"><text class="money-sign">¥</text>{yuan(sum(o["unpaid"] for o in unpaid))}</text>'))
    if pending:
        rows.append(todo('red', f'待出品 {len(set(o["tableNo"] for o in pending))} 桌', nos(pending)))
    if wine_soon:
        rows.append(todo('red', f'存酒即将到期 {wine_soon} 瓶', '7 天内到期或已经过期'))
    count = f'<text class="wk-count">{len(rows)}</text>' if rows else ''
    body = ''.join(rows) if rows else '<text class="wk-empty">没有待办</text>'
    return f'<view class="wk-head"><text class="wk-title serif">待办</text>{count}</view><view class="card wk-list">{body}</view>'


def methods_of(b):
    lst = [m for m in b['methods'] if m['amount'] > 0]
    total = sum(m['amount'] for m in lst)
    return [(METHOD_NAMES[m['method']], METHOD_TONES[m['method']], yuan(m['amount']), max(1, js_round(m['amount'] / total * 1000))) for m in lst]


def ratio(b, cls=''):
    return f'<view class="wb-ratio{cls}">' + ''.join(f'<view class="wb-ratio-seg tone-{t}" style="flex-grow: {g}"></view>' for _, t, _, g in methods_of(b)) + '</view>'


def method_rows(b):
    return ''.join(f'<view class="wb-method"><view class="dot tone-{t}"></view><text class="wb-method-name">{n}</text><text class="wb-method-amt serif"><text class="money-sign">¥</text>{m}</text></view>' for n, t, m, _ in methods_of(b))


def loss_inner(b):
    """今天送了、退了多少那张卡片里面的东西：三格、出品后退一人一行、优惠一行"""
    made = f'<text class="wb-loss-sub">出品后 {b["voidMadeCount"]} 份</text>' if b['voidMadeCount'] else ''
    cell = lambda lab, amt, sub, more='': (f'<view class="wb-loss-cell"><text class="lab">{lab}</text><text class="wb-loss-num serif">{sign(amt)}<text class="money-sign">¥</text>{yuan(amt)}</text>'
                                           f'<text class="wb-loss-sub">{sub}</text>{more}</view>')
    h = ('<view class="wb-loss-cells">' + cell('赠送', b['giftAmount'], f'{b["giftCount"]} 份') + cell('退单', b['voidAmount'], f'{b["voidCount"]} 份', made)
         + cell('退款', b['refundAmount'], f'{b["refundCount"]} 笔') + '</view>')
    for v in b['voidMadeBy']:
        h += (f'<view class="wb-loss-row"><view class="dot dot-red"></view><text class="wb-loss-row-name">出品后退 · {v["name"]}</text><text class="wb-loss-row-note">{v["count"]} 份</text>'
              f'<text class="wb-loss-row-amt serif">{money(v["amount"])}</text>{ARROW}</view>')
    if b['promoCount'] or b['promoAmount']:
        h += f'<view class="wb-loss-row"><text class="wb-loss-row-name">优惠</text><text class="wb-loss-row-note">{b["promoCount"]} 次</text><text class="wb-loss-row-amt serif">{money(b["promoAmount"])}</text>{ARROW}</view>'
    return h


def digest_title(g):
    return '今日小结' if g['daysAgo'] == 0 else '昨日小结' if g['daysAgo'] == 1 else '小结'


# ---------- 照现在的排法拼一遍（只用来跟真截图对一对：拼出来的跟真的一样，才说明"改后"用的是同一套样式） ----------
def now_layout(d, wine_soon):
    b, l, g, o, s = d['board'], d['ledger']['today'], d['digest'], d['output'], d['shift']
    h = f'<view class="card wb-income">{income_head()}{big(b)}{compare(b)}{bars(b)}</view>'
    fixed = f'<text class="wb-ledger-sub">含固定开销 {money(l["fixed"])}</text>' if l['fixed'] > 0 else ''
    h += (f'<view class="wb-ledger"><view class="card wb-ledger-cell"><view class="wb-ledger-lab"><view class="dot dot-red"></view><text>今日支出</text></view>'
          f'<text class="wb-ledger-num serif">{sign(l["expense"])}<text class="money-sign">¥</text>{yuan(l["expense"])}</text></view>'
          f'<view class="card wb-ledger-cell"><view class="wb-ledger-lab"><view class="dot dot-green"></view><text>今日结余</text></view>'
          f'<text class="wb-ledger-num serif">{sign(l["balance"])}<text class="money-sign">¥</text>{yuan(l["balance"])}</text>{fixed}</view></view>')
    h += (f'<view class="card dg"><view class="dg-head"><text class="lab">{digest_title(g)}</text><text class="dg-date">{g["dateText"]}</text>'
          f'<view class="dg-arrows"><text class="dg-arrow">‹</text><text class="dg-arrow{" is-off" if g["daysAgo"] == 0 else ""}">›</text></view></view>'
          + ''.join(f'<text class="dg-line{" is-first" if i == 0 else ""}">{t}</text>' for i, t in enumerate(g['lines'])) + '</view>')
    h += f'<view class="wk-head"><text class="wk-title serif">收款方式</text></view><view class="card wb-methods">{ratio(b)}{method_rows(b)}</view>'
    h += todo_block(d, wine_soon)
    h += f'<view class="wk-head"><text class="wk-title serif">店员业绩</text><view class="wk-more"><text>今日订单</text>{ARROW}</view></view><view class="card wk-list">'
    for x in b['staff']:
        h += (f'<view class="wb-staff"><view class="wb-avatar serif">{x["name"][:1]}</view><view class="wk-todo-info"><text class="wk-todo-title">{x["name"]}</text>'
              f'<text class="wk-todo-sub">{x["orderCount"]} 单</text></view><text class="wb-staff-amt serif"><text class="money-sign">¥</text>{yuan(x["amount"])}</text></view>')
    h += f'</view><view class="card wb-loss">{loss_inner(b)}</view>'
    sub = f'{o["products"][0]["name"]}最多' + (f' · 赠送 {o["giftQuantity"]} 份' if o['giftQuantity'] else '')
    h += (f'<view class="wk-head"><text class="wk-title serif">出品</text></view><view class="card wk-shift"><view class="wk-todo-info"><text class="wk-todo-title">今天 {o["quantity"]} 份</text>'
          f'<text class="wk-todo-sub">{sub}</text></view>{ARROW}</view>')
    info = f'<text class="wk-todo-title">{clock(s["openedAt"])} 开班</text><text class="wk-todo-sub">{s["openedByName"]}</text>' if s else '<text class="wk-todo-sub">未开班</text>'
    h += f'<view class="wk-head"><text class="wk-title serif">本班</text></view><view class="card wk-shift"><view class="wk-todo-info">{info}</view><view class="btn btn-ghost wk-shift-btn">{"交班" if s else "开班"}</view></view>'
    return h


# ---------- 改后的排法 ----------
def new_layout(d, wine_soon):
    b, l, g, o, s = d['board'], d['ledger']['today'], d['digest'], d['output'], d['shift']
    # 一、钱：实收、支出、结余一张卡片
    fixed = f'<text class="wb-ledger-sub">含固定开销 {money(l["fixed"])}</text>' if l['fixed'] > 0 else ''
    h = (f'<view class="card wb-income m-money">{income_head()}{big(b)}{compare(b)}{bars(b, 30)}'
         f'<view class="m-ledger"><view class="m-ledger-cell"><view class="wb-ledger-lab"><view class="dot dot-red"></view><text>今日支出</text></view>'
         f'<text class="wb-ledger-num serif">{sign(l["expense"])}<text class="money-sign">¥</text>{yuan(l["expense"])}</text></view>'
         f'<view class="m-ledger-cell"><view class="wb-ledger-lab"><view class="dot dot-green"></view><text>今日结余</text></view>'
         f'<text class="wb-ledger-num serif">{sign(l["balance"])}<text class="money-sign">¥</text>{yuan(l["balance"])}</text>{fixed}</view>{ARROW}</view></view>')
    # 二、待办：提到第二位，行照现在
    h += todo_block(d, wine_soon)
    # 三、小结：只露第一句
    h += (f'<view class="card m-dg"><view class="m-dg-head"><text class="lab">{digest_title(g)}</text><text class="dg-date">{g["dateText"]}</text>{ARROW}</view>'
          f'<text class="m-dg-line">{g["lines"][0]}</text></view>')
    # 四、其余的收成一列
    row = lambda name, val: f'<view class="m-row"><text class="m-row-name">{name}</text>{val}{ARROW}</view>'
    val = lambda t: f'<text class="m-row-val">{t}</text>'
    red = '<view class="dot dot-red"></view>'
    lc = lambda lab, amt, dot=False: (f'<view class="m-loss-cell">{red if dot else ""}<text class="m-loss-lab">{lab}</text>'
                                      f'<text class="m-loss-num serif">{sign(amt)}<text class="money-sign">¥</text>{yuan(amt)}</text></view>')
    h += '<view class="card m-more">'
    h += row('今日订单', val(f'{b["orderCount"]} 单'))
    h += f'<view class="m-row">{lc("赠送", b["giftAmount"])}{lc("退单", b["voidAmount"], bool(b["voidMadeCount"]))}{lc("退款", b["refundAmount"])}{ARROW}</view>'
    h += row('收款方式', ratio(b, ' m-row-bar'))
    h += row('出品', val(f'{o["quantity"]} 份'))
    h += row('本班', val(f'{clock(s["openedAt"])} 开班 · {s["openedByName"]}' if s else '未开班'))
    h += '</view>'
    return h


MASK = '<view class="mask is-open"></view>'


def sheet(inner):
    return MASK + f'<view class="sheet card is-open m-fit m-sheet"><view class="sheet-bar"></view>{inner}</view>'


def digest_sheet(g):
    return sheet(f'<view class="m-sheet-head"><text class="m-sheet-title serif">{digest_title(g)}</text>'
                 f'<view class="dg-arrows"><text class="dg-arrow">‹</text><text class="dg-arrow{" is-off" if g["daysAgo"] == 0 else ""}">›</text></view></view>'
                 f'<text class="m-sheet-sub">{g["dateText"]}</text>'
                 + ''.join(f'<text class="dg-line{" is-first" if i == 0 else ""}">{t}</text>' for i, t in enumerate(g['lines'])))


def methods_sheet(b):
    return sheet(f'<text class="m-sheet-title serif">收款方式</text>{ratio(b)}{method_rows(b)}')


def loss_sheet(b):
    return sheet(loss_inner(b))


def shot(html, png, w, h):
    if os.path.exists(png):
        os.remove(png)
    r = subprocess.run([CHROME, '--headless=new', '--disable-gpu', '--hide-scrollbars', '--force-device-scale-factor=2', f'--window-size={w},{h}',
                        '--virtual-time-budget=3000', '--allow-file-access-from-files', f'--screenshot={png}', url(html)], capture_output=True, text=True)
    if not os.path.exists(png):
        raise SystemExit('截图没出来：' + r.stderr[-400:])


def height_of(html):
    r = subprocess.run([CHROME, '--headless=new', '--disable-gpu', '--hide-scrollbars', f'--window-size={W},{H}', '--virtual-time-budget=3000', '--allow-file-access-from-files', '--dump-dom', url(html)],
                       capture_output=True, text=True)
    m = re.search(r'<title>H=(\d+)</title>', r.stdout)
    if not m:
        raise SystemExit('量不到高度：' + html + ' ' + r.stderr[-300:])
    return int(m.group(1))


def mocks():
    os.makedirs(SRC, exist_ok=True)
    busy, closed = load('营业中'), load('打烊以后')
    WINE = 2  # 存酒即将到期 2 瓶：照真截图（拍的记录.txt）
    heights = {}

    def one(name, body, scroll=0, tall=None):
        html = f'{SRC}/{name}.html'
        open(html, 'w', encoding='utf8').write(page(body, tall, scroll))
        shot(html, f'{AFTER}/{name}.png', W, tall or H)
        print('出图', name)

    def whole(name, body):
        # 从头到尾：先量这一页有多高，再照这个高度截
        html = f'{SRC}/{name}.html'
        open(html, 'w', encoding='utf8').write(page(body, 4000))
        h = height_of(html)
        heights[name] = h
        open(html, 'w', encoding='utf8').write(page(body, h))
        shot(html, f'{AFTER}/{name}.png', W, h)
        print('出图', name, f'整页高 {h}，{h / H:.2f} 屏')
        return h

    # 校对用：照现在的排法拼一遍，跟真截图 B0 比
    one('校对-照现在排', home(now_layout(busy, WINE)))
    h0 = whole('校对-照现在排-整页', home(now_layout(busy, WINE)))

    a = home(new_layout(busy, WINE))
    ha = whole('A9-整页', a)
    one('A0-第一屏', a)
    one('A1-划到底', a, scroll=max(0, ha - H))
    one('A2-点开小结', home(new_layout(busy, WINE), digest_sheet(busy['digest'])))
    one('A3-点开收款方式', home(new_layout(busy, WINE), methods_sheet(busy['board'])), scroll=max(0, ha - H))
    one('A4-点开赠送退单退款', home(new_layout(busy, WINE), loss_sheet(busy['board'])), scroll=max(0, ha - H))

    c = home(new_layout(closed, WINE))
    hc = whole('C9-打烊以后-整页', c)
    one('C0-打烊以后-第一屏', c)
    one('C2-打烊以后-点开小结', home(new_layout(closed, WINE), digest_sheet(closed['digest'])))
    json.dump({'screen': [W, H], 'heights': heights}, open(f'{AFTER}/量的结果.json', 'w', encoding='utf8'), ensure_ascii=False, indent=1)


# ---------- "改前"的长图：几张真截图各取中间一段，接起来 ----------
def long_before():
    os.makedirs(SRC, exist_ok=True)
    for tag, name in [('B', '营业中'), ('C', '打烊以后')]:
        rec = json.load(open(f'{BEFORE}/量的结果{"" if tag == "B" else "-打烊以后"}.json', encoding='utf8'))[0]
        page_h, shots = rec['pageH'], rec['shots']
        # 每张截图上，状态栏、胶囊（上面 100 点以内）和底部导航（700 点以下）是盖在上面的，不取；第一张从头取，最后一张取到底
        cuts = [0] + [s['scrollTop'] + 100 for s in shots[1:]] + [page_h]
        segs = ''
        for i, s in enumerate(shots):
            a, b_ = cuts[i], cuts[i + 1]
            assert a - s['scrollTop'] >= (0 if i == 0 else 100) and (b_ - s['scrollTop'] <= 700 or i == len(shots) - 1), (tag, i, a, b_)
            segs += f'<div style="height: {b_ - a}px; background: url({url(BEFORE + "/" + s["name"] + ".png")}) 0 -{a - s["scrollTop"]}px / {W}px {H}px no-repeat"></div>'
        html = f'{SRC}/改前-整页-{name}.html'
        open(html, 'w', encoding='utf8').write(f'<!doctype html><html><head><meta charset="utf-8"><style>html, body {{ margin: 0; background: #000; }} body {{ width: {W}px; }}</style></head><body>{segs}</body></html>')
        shot(html, f'{BEFORE}/整页-{name}.png', W, page_h)
        print('拼好', name, f'整页高 {page_h}，{page_h / H:.2f} 屏，用了 {len(shots)} 张')


if __name__ == '__main__':
    what = sys.argv[1] if len(sys.argv) > 1 else ''
    if what == 'long':
        long_before()
    elif what == 'mocks':
        mocks()
    elif what == 'boards':
        import boards
        boards.run(sys.modules[__name__])
    elif what == 'extra':
        import extra
        extra.run(sys.modules[__name__])
    elif what in ('nav', 'nav-mocks', 'nav-boards'):
        import nav
        nav.run(sys.modules[__name__], {'nav': 'all', 'nav-mocks': 'mocks', 'nav-boards': 'boards'}[what])
    elif what in ('ia', 'ia-mocks', 'ia-boards'):
        import ia
        ia.run(sys.modules[__name__], {'ia': 'all', 'ia-mocks': 'mocks', 'ia-boards': 'boards'}[what])
    else:
        print('用法：python3 build.py long | mocks | boards | extra | nav | ia')
