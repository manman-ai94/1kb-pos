# 功能梳理的稿（2026-12-08 晚上，接在导航那一版后面）。由 build.py ia 调用，只出图，不改应用的任何文件。
# 起因：导航那一版稿子发出去的同一分钟，用户说"存酒"不该占底下的位置、要换一个更要紧的入口，
#       要先把各种功能梳理清楚、放在相对应的条目里，去看国外的收银系统怎么做，样子要简洁、明了、大气。
# 调研在 research_notes/收银系统导航与功能分组/、reports/收银系统导航与功能分组.md。这里画的是照调研给的推荐：
#   底下只放每晚从头用到尾的：桌台、订单；别的都进最后一格（LAST），里面分组；能看营业数的人前面多一格看板。
#   每一页里面的东西不动，只动它们放在哪。
# 出的图：
#   改后/G1…        真截图（改前/T*、P3）上只换了底下那一条、盖掉右上角的头像；"订单"那两张另外重画了顶上的标题
#   改后/G5、G6      最后一格那一页（用应用里"我的"那一页现成的样式拼的；右边的字照临时店接口回的数和真截图上的数写）
#   改后/G0          看板（照上一版稿子，少了挪走的几行）
#   对照稿/梳理-*.png、1Kb-功能梳理.pdf        见 ia_boards.py
import json, os
import nav as navmod

LAST = ('更多', 'more')          # 最后一格叫什么、用哪个图标
GROUPS = ('当班', '客人', '经营')  # 最后一格里面的三组

# 稿子里才有的图标（24 格、线宽 1.6，跟应用里现成的图标一个画法）。应用里已经有的几个照抄它的路径
PATHS = {
    'tables': ['M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z'],
    'order': ['M6 3h12a1 1 0 0 1 1 1v17l-3-2-2 2-2-2-2 2-2-2-3 2V4a1 1 0 0 1 1-1zM9 8h6M9 12h6'],
    'board': ['M4 20h16M6 15.5l4-5 3.5 3L19 6.5'],
    'more': ['M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18z', ('M8 12h.01M12 12h.01M16 12h.01', 2.3)],
    'shift': ['M4 8h13M14 5l3 3-3 3M20 16H7M10 13l-3 3 3 3'],
    'soldout': ['M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM5.7 5.7l12.6 12.6'],
    'expense': ['M5 19l.8-3.6L16.2 5a1.4 1.4 0 0 1 2 0l.8.8a1.4 1.4 0 0 1 0 2L8.6 18.2 5 19zM14.4 6.8l2.8 2.8'],
    'wine': ['M10 3h4v4.5l2.2 2.6a3 3 0 0 1 .8 2V19a2 2 0 0 1-2 2H9a2 2 0 0 1-2-2v-6.9a3 3 0 0 1 .8-2L10 7.5zM7 15h10'],
    'ledger': ['M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM9 8l3 4 3-4M12 12v5M9.5 13.6h5'],
    'perf': ['M5 20v-8M12 20V4M19 20v-11'],
    'output': ['M5 4h14l-7 8zM12 12v8M8.5 20h7'],
}
TONE = {'on': '#FFFFFF', 'off': '#85858C', 'row': '#B9B9C0'}


def icon_dir(b):
    return b.SRC + '/图标'


def write_icons(b):
    os.makedirs(icon_dir(b), exist_ok=True)
    for name, parts in PATHS.items():
        for kind, color in TONE.items():
            body = ''
            for p in parts:
                d, w = (p, 1.6) if isinstance(p, str) else p
                body += f'<path d="{d}" stroke-width="{w}"/>'
            svg = (f'<svg xmlns="http://www.w3.org/2000/svg" width="48" height="48" viewBox="0 0 24 24" fill="none" stroke="{color}" '
                   f'stroke-linecap="round" stroke-linejoin="round">{body}</svg>')
            open(f'{icon_dir(b)}/{name}-{kind}.svg', 'w', encoding='utf8').write(svg)


def ico(b, name, kind):
    return b.url(f'{icon_dir(b)}/{name}-{kind}.svg')


IA_CSS = '''
/* 最后一格那一页：一张名片，下面几组，一行一样。名片、行照"我的"那一页现成的样式（profile、mine-list、mine-row） */
.i-me { display: flex; align-items: center; gap: 14px; padding: 18px 14px 18px 18px; }
.i-me-info { flex: 1; min-width: 0; }
.i-me-stat { margin: 0 18px; padding: 12px 0 14px; border-top: 0.5px solid var(--hair); display: flex; align-items: baseline; gap: 10px; }
.i-me-stat-lab { font-size: 13px; color: var(--mute); }
.i-me-stat-num { font-size: 20px; line-height: 26px; font-weight: 500; color: var(--txt); }
.i-me-stat-sub { margin-left: auto; font-size: 13px; color: var(--mute); }
.i-glab { display: block; margin: 22px 6px 9px; font-size: 13px; line-height: 18px; letter-spacing: 0.08em; color: var(--mute); }
.i-list { margin-top: 0; padding: 0 14px 0 16px; }
.i-ico { width: 22px; height: 22px; flex: none; }
.i-val { flex: none; display: flex; align-items: center; gap: 7px; font-size: 14px; color: var(--mute); white-space: nowrap; }
/* 真截图上盖东西：一块跟页面底色一样的 */
.i-cover { position: absolute; background: var(--bg); }
.i-top { position: absolute; left: 0; top: 0; width: 390px; background: var(--bg); }
.i-sum { margin-left: auto; align-self: flex-end; padding-bottom: 6px; font-size: 14px; color: var(--mute); }
'''

STAFF_NAV = [('tables', '桌台', 'tables'), ('orders', '订单', 'order'), ('more', LAST[0], LAST[1])]
BOSS_NAV = [('board', '看板', 'board')] + STAFF_NAV
SHOP = '二楼小酒馆'
DAY = '12月7日 周一'


def head(b):
    return '<!doctype html><html><head><meta charset="utf-8"><style>' + b.app_css() + b.MOCK_CSS + navmod.NAV_CSS + IA_CSS + '</style></head><body>'


def nav_n(b, items, on):
    h = '<view class="nav glass">'
    for key, name, icon in items:
        k = 'on' if key == on else 'off'
        h += f'<view class="nav-item{" is-on" if key == on else ""}"><img class="nav-icon" src="{ico(b, icon, k)}"><text>{name}</text></view>'
    return h + '</view>'


def band(small, title, right=''):
    return (f'<view class="band is-full" style="padding-top: 61px"><text class="band-small" style="padding-right: 82px">{small}</text>'
            f'<view class="band-row"><text class="band-title serif">{title}</text>{right}</view></view>')


def page(b, body, tall=None, scroll=0):
    h = tall or b.H
    return (head(b) + f'<div id="phone" style="height: {h}px"><div style="margin-top: -{scroll}px">{body}</div>'
            '<div class="m-chrome m-sb"></div><div class="m-chrome m-cap"></div><div class="m-hi"></div></div>' + b.MEASURE + '</body></html>')


def home_n(b, inner, title, items, on, small=None):
    return (f'<view class="bp home m-nav3">{band(small or (SHOP + " · " + DAY), title)}'
            f'<view class="panel is-full"><view class="wk">{inner}</view></view>{navmod.scrim()}{nav_n(b, items, on)}</view>')


def kanban(b, d, wine_soon):
    """看板：钱、待办、小结照上一版稿子；"其余"那一列只留钱的两行（赠送退单退款、收款方式），订单、业绩、出品、本班挪走了"""
    bd, l, g = d['board'], d['ledger']['today'], d['digest']
    A = b.ARROW
    fixed = f'<text class="wb-ledger-sub">含固定开销 {b.money(l["fixed"])}</text>' if l['fixed'] > 0 else ''
    h = (f'<view class="card wb-income m-money">{b.income_head()}{b.big(bd)}{b.compare(bd)}{b.bars(bd, 30)}'
         f'<view class="m-ledger"><view class="m-ledger-cell"><view class="wb-ledger-lab"><view class="dot dot-red"></view><text>今日支出</text></view>'
         f'<text class="wb-ledger-num serif">{b.sign(l["expense"])}<text class="money-sign">¥</text>{b.yuan(l["expense"])}</text></view>'
         f'<view class="m-ledger-cell is-wide"><view class="wb-ledger-lab"><view class="dot dot-green"></view><text>今日结余</text></view>'
         f'<text class="wb-ledger-num serif">{b.sign(l["balance"])}<text class="money-sign">¥</text>{b.yuan(l["balance"])}</text>{fixed}</view>'
         f'<view class="wk-more m-go"><text>记账</text>{A}</view></view></view>')
    h += b.todo_block(d, wine_soon)
    h += (f'<view class="card m-dg"><view class="m-dg-head"><text class="lab">{b.digest_title(g)}</text><text class="dg-date">{g["dateText"]}</text>{A}</view>'
          f'<text class="m-dg-line">{g["lines"][0]}</text></view>')
    red = '<view class="dot dot-red"></view>'
    lc = lambda lab, amt, dot=False: (f'<view class="m-loss-cell">{red if dot else ""}<text class="m-loss-lab">{lab}</text>'
                                      f'<text class="m-loss-num serif">{b.sign(amt)}<text class="money-sign">¥</text>{b.yuan(amt)}</text></view>')
    h += '<view class="card m-more">'
    h += f'<view class="m-row">{lc("赠送", bd["giftAmount"])}{lc("退单", bd["voidAmount"], bool(bd["voidMadeCount"]))}{lc("退款", bd["refundAmount"])}{A}</view>'
    h += f'<view class="m-row"><text class="m-row-name">收款方式</text>{b.ratio(bd, " m-row-bar")}{A}</view>'
    h += '</view>'
    return h


def more_inner(b, who, groups):
    A = f'<img class="mine-row-arrow" src="{b.ICON}chevron.svg">'

    def row(icon, name, val='', dot=''):
        dd = f'<view class="dot dot-{dot}"></view>' if dot else ''
        v = f'<view class="i-val">{dd}<text>{val}</text></view>' if val else ''
        return f'<view class="mine-row"><img class="i-ico" src="{ico(b, icon, "row")}"><text class="mine-row-name">{name}</text>{v}{A}</view>'

    stat = ''
    if who.get('stat'):
        lab, num, sub = who['stat']
        stat = (f'<view class="i-me-stat"><text class="i-me-stat-lab">{lab}</text><text class="i-me-stat-num serif"><text class="money-sign">¥</text>{num}</text>'
                f'<text class="i-me-stat-sub">{sub}</text></view>')
    h = (f'<view class="card"><view class="i-me"><view class="profile-avatar serif">{who["name"][0]}</view><view class="i-me-info">'
         f'<text class="profile-name serif">{who["name"]}</text><text class="profile-sub">{who["sub"]}</text></view>{A}</view>{stat}</view>')
    for label, rows in groups:
        h += f'<text class="i-glab">{label}</text><view class="card mine-list i-list">{"".join(row(*r) for r in rows)}</view>'
    return h


def more_data(b, d, role):
    """最后一格那一页写什么：右边的字只写手里有出处的（临时店接口回的数、真截图上的数），没有出处的那一行右边空着"""
    s, l, bd, o = d['shift'], d['ledger'], d['board'], d['output']
    shift = f'{b.clock(s["openedAt"])} 开班 · {s["openedByName"]}' if s else '未开班'
    staff = [x for x in bd['staff'] if x['amount'] > 0]
    top = max(staff, key=lambda x: x['amount'])['name'] + '最多' if staff else ''
    on_shift = (GROUPS[0], [('shift', '交班', shift), ('soldout', '沽清'), ('expense', '记一笔')])
    if role == 'boss':
        who = {'name': '小周', 'sub': SHOP + ' · 合伙人'}
        groups = [on_shift,
                  (GROUPS[1], [('wine', '存酒', '在存 4 瓶 · 2 瓶快到期', 'red')]),   # 4、2：真截图 改前/T8-老板-存酒.png
                  (GROUPS[2], [('ledger', '记账', '本月结余 ' + b.money(l['balance'])), ('perf', '业绩', top), ('output', '出品', f'今天 {o["quantity"]} 份')])]
    else:
        # 服务员阿杰：本班业绩 952.60、5 单、提成 0，照真截图 改前/S1.png；没有"看账和提成""看营业数"，所以没有第三组
        who = {'name': '阿杰', 'sub': SHOP + ' · 服务员', 'stat': ('本班业绩', '952.60', '5 单 · 提成 ¥0')}
        groups = [on_shift, (GROUPS[1], [('wine', '存酒', '在存 4 瓶 · 2 瓶快到期', 'red')])]
    return who, groups


def over_real(b, png, items, on, avatar=True, top=None):
    """真截图上只换底下那一条（垫一层、重画导航）；avatar：把右上角的头像盖掉；top=(多高, 里面画什么)：顶上重画一段"""
    extra = ''
    if avatar:
        extra += '<view class="i-cover" style="left: 328px; top: 84px; width: 52px; height: 50px"></view>'
    if top:
        extra += f'<view class="i-top" style="height: {top[0]}px">{top[1]}</view>'
    body = (f'<view class="bp" style="position: relative; min-height: 0; height: {b.H}px; background: url({b.url(png)}) 0 0 / {b.W}px {b.H}px no-repeat">'
            + extra + navmod.scrim() + nav_n(b, items, on) + '</view>')
    chrome = '<div class="m-chrome m-sb"></div><div class="m-chrome m-cap"></div>' if top else ''
    return head(b) + f'<div id="phone" style="height: {b.H}px">{body}{chrome}<div class="m-hi"></div></div></body></html>'


def orders_top(seam, summary=''):
    right = f'<text class="i-sum">{summary}</text>' if summary else ''
    return (seam, band(SHOP, '订单', right))


def mocks(b):
    os.makedirs(b.SRC, exist_ok=True)
    write_icons(b)
    d = b.load('营业中')
    WINE = 2
    heights = {}

    def put(name, html, h=None):
        path = f'{b.SRC}/{name}.html'
        open(path, 'w', encoding='utf8').write(html)
        b.shot(path, f'{b.AFTER}/{name}.png', b.W, h or b.H)
        print('出图', name)

    def whole(name, body):
        path = f'{b.SRC}/{name}.html'
        open(path, 'w', encoding='utf8').write(page(b, body, 4000))
        h = b.height_of(path)
        heights[name] = h
        open(path, 'w', encoding='utf8').write(page(b, body, h))
        b.shot(path, f'{b.AFTER}/{name}.png', b.W, h)
        print('出图', name, f'整页高 {h}，{h / b.H:.2f} 屏')
        return h

    BF = b.BEFORE
    # 老板：看板、桌台、订单、最后一格
    k = home_n(b, kanban(b, d, WINE), '看板', BOSS_NAV, 'board')
    whole('G0-看板-整页', k)
    put('G0-看板-第一屏', page(b, k))
    put('G1-老板-桌台', over_real(b, BF + '/T7-老板-桌台.png', BOSS_NAV, 'tables'))
    put('G2-老板-订单', over_real(b, BF + '/P3-今日订单.png', BOSS_NAV, 'orders', avatar=False, top=orders_top(146, '15 单 · ¥3,252.60')))
    who, groups = more_data(b, d, 'boss')
    m = home_n(b, more_inner(b, who, groups), LAST[0], BOSS_NAV, 'more')
    whole('G5-老板-最后一格-整页', m)
    put('G5-老板-最后一格', page(b, m))
    # 店员：桌台、订单、最后一格
    put('G3-店员-桌台', over_real(b, BF + '/T1-店员-桌台.png', STAFF_NAV, 'tables'))
    put('G4-店员-订单', over_real(b, BF + '/T3-店员-今日订单.png', STAFF_NAV, 'orders', avatar=False, top=orders_top(124)))
    who, groups = more_data(b, d, 'staff')
    m = home_n(b, more_inner(b, who, groups), LAST[0], STAFF_NAV, 'more')
    whole('G6-店员-最后一格-整页', m)
    put('G6-店员-最后一格', page(b, m))
    json.dump({'screen': [b.W, b.H], 'heights': heights}, open(f'{b.AFTER}/量的结果-梳理.json', 'w', encoding='utf8'), ensure_ascii=False, indent=1)


def run(b, what='all'):
    if what in ('all', 'mocks'):
        mocks(b)
    if what in ('all', 'boards'):
        import ia_boards
        ia_boards.run(b)
