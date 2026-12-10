#!/usr/bin/env python3
# 新导航的完整一版稿（2026-12-08 深夜，接在"功能梳理"后面）。只出图，不改应用的任何文件。
# 起因：功能梳理那三张图发过去，问"照这个分法重画一版完整的稿吗"，用户回"照这个画"。
# 这里把看板、桌台、订单、更多，和从它们点进去的每一屏都画出来：店员底下三格，能看营业数的人四格。
#
# 用法（在这个文件夹里跑）：
#   python3 full.py           全部
#   python3 full.py mocks     只画"改后"的每一屏
#   python3 full.py boards    只拼对照图和 PDF（见 full_boards.py）
#
# 零件借上一版的（界面稿/减法稿-工作台-2026-12-08/脚本/ 里的 build.py、nav.py、ia.py），
# "改前"的真截图、临时测试店接口回的数也用那边 改前/ 里的，不拷贝；出的图都放在这个文件夹的 改后/、对照稿/，不碰那边的任何文件。
# 截图用这台电脑上已有的 Chrome（不开窗口）。
#
# 每一屏是怎么来的（哪些是真的）：
#   Z*  桌台        模拟器里的真截图（改前/T1、T7），只换了底下那一条、盖掉右上角的头像、"待出品"那个数后面加了一个小箭头
#   Z2  待出品的清单  真截图上盖一层、画一块从底下滑出的面板（行的样式照店员工作台上待办那几行）
#   D*  订单        用应用自己的样式拼的（今日订单页的样式）；行照真截图 改前/P3、T3 上看得到的抄
#   K*  看板        用应用自己的样式拼的；数照 改前/接口回的数-*.json（临时测试店的接口原样回的）
#   M*  更多、我的、我的业绩   用应用自己的样式拼的；右边的字只写有出处的（接口回的数、真截图上的数）
#   E*  存酒、记账、业绩点进去   真截图（改前/T8、P2、P1）上只重画了顶上（返回、标题）；记账、业绩只截到现在的导航上面为止
#   V*  几种权限、几种店看到的"更多"   用应用自己的样式拼的，示意
import json, os, sys

HERE = os.path.dirname(os.path.abspath(__file__))
BASE = os.path.dirname(HERE)
OLD = '/Users/man/酒吧收银系统/界面稿/减法稿-工作台-2026-12-08'
sys.path.insert(0, OLD + '/脚本')
import build as b       # noqa: E402
import nav as navmod    # noqa: E402
import ia               # noqa: E402

# 出的图放这个文件夹；"改前"（b.BEFORE）还是指着上一版那边
b.AFTER = BASE + '/改后'
b.SRC = b.AFTER + '/源文件'
b.BOARD = BASE + '/对照稿'
b.BSRC = b.BOARD + '/源文件'

L = ia.LAST[0]      # 最后一格叫什么
G = ia.GROUPS       # 里面三组
STAFF_NAV, BOSS_NAV = ia.STAFF_NAV, ia.BOSS_NAV
WINE = 2            # 存酒即将到期 2 瓶：照真截图（上一版 改前/拍的记录.txt）

X_CSS = '''
/* ======== 这一版才有的几样 ======== */
/* 真截图上加的小箭头（"待出品"那个数后面）、图上的记号（琥珀色的框，不是界面上的东西） */
.x-go { position: absolute; width: 14px; height: 14px; }
.x-ring { position: absolute; border: 2px solid #f2b544; border-radius: 14px; pointer-events: none; z-index: 6; }
/* 待出品的清单：一行一轮。桌号、酒、等了多久、"出品"按钮（按钮照现在工作台上那一个） */
.x-prow { min-height: 68px; padding: 8px 0; display: flex; align-items: center; gap: 14px; }
.x-prow + .x-prow { border-top: 0.5px solid var(--hair); }
.x-pno { width: 52px; flex: none; font-size: 22px; font-weight: 600; color: #fff; }
.x-pinfo { flex: 1; min-width: 0; }
.x-pname { display: block; font-size: 16px; line-height: 22px; color: var(--txt); }
.x-psub { display: block; margin-top: 2px; font-size: 13px; line-height: 18px; color: var(--mute); }
.x-plist { margin-top: 8px; }
/* 订单那一格：今日订单页里面的东西搬进首页的面板里 */
.x-od .od-days { margin-top: -4px; }
.x-od .od-list { margin-top: 12px; }
/* 更多：店员名片下面那一行"本班业绩"，点得动，右边带箭头 */
.i-me-stat.x-me-stat { margin: 0 14px 0 18px; align-items: center; gap: 10px; min-height: 52px; padding: 0; }
.x-me-stat .i-me-stat-sub { margin-left: auto; }
.x-me-stat .mine-row-arrow { margin-left: 2px; }
/* 点进去的页（我的、我的业绩）：黑底，顶上返回加标题，下面直接是卡片（照交班页、今日订单页的排法） */
.x-in { padding: 0 16px 40px; }
.x-in > .card:first-child { margin-top: 22px; }
.x-in .wk-mine { margin-top: 22px; }
/* 存酒点进去：真截图只取到列表那张卡片的下沿，往下补面板自己的底色 */
.x-fill { position: absolute; left: 0; right: 0; bottom: 0; background: var(--surf); }
/* 往下划时，状态栏后面垫一层页面的底色（现在内容会从时间、电量底下穿过去）。没划的时候它上面什么都没有，看不出来 */
.x-top { position: fixed; left: 0; right: 0; top: 0; height: 60px; z-index: 4; pointer-events: none;
  background: linear-gradient(180deg, #09090a 0, #09090a 46px, rgba(9, 9, 10, 0) 60px); }
/* 真截图上的状态栏（时间那一条）盖掉，换成跟别的几屏同一张真截图上的，免得几屏并排时间不一样 */
.x-sb { position: absolute; left: 0; top: 0; width: 390px; height: 46px; background: var(--bg); }
'''

CHROME = '<div class="m-chrome m-sb"></div><div class="m-chrome m-cap"></div>'
HI = '<div class="m-hi"></div>'


def head():
    extra = '\n'.join(b.style_of(b.APP + p) for p in ['/components/WorkStaff.vue', '/pages/orders/index.vue'])
    return ('<!doctype html><html><head><meta charset="utf-8"><style>' + b.app_css() + extra + b.MOCK_CSS + navmod.NAV_CSS + ia.IA_CSS + X_CSS
            + '</style></head><body>')


# 上一版的零件里也用这一个头（多了店员工作台、今日订单页的样式和上面这几样）
ia.head = lambda _b: head()
navmod.head = lambda _b: head()

ARROW = f'<img class="mine-row-arrow" src="{b.ICON}chevron.svg">'


def page(body, tall=None, scroll=0):
    return ia.page(b, body, tall, scroll)


def home(inner, title, items, on, small=None, right='', extra='', cls='wk'):
    """首页里的一格：标题区、内容面板、底下那一条（后面垫一层渐隐）。extra：盖在上面的东西（从底下滑出的面板）"""
    return (f'<view class="bp home m-nav3">{ia.band(small or (ia.SHOP + " · " + ia.DAY), title, right)}'
            f'<view class="panel is-full"><view class="{cls}">{inner}</view></view><view class="x-top"></view>{navmod.scrim()}{ia.nav_n(b, items, on)}{extra}</view>')


def ring(left, top, w, h):
    return f'<view class="x-ring" style="left: {left}px; top: {top}px; width: {w}px; height: {h}px"></view>'


# ---------- 桌台：真截图上改 ----------
GO = f'<img class="x-go" src="{b.ICON}chevron.svg" style="left: 159px; top: 200px">'   # "待出品"那个数（2）后面的小箭头


def over_real(png, items, on, marks='', after='', avatar=True):
    """真截图上只换底下那一条（垫一层、重画导航）。avatar：把右上角的头像盖掉；marks：画在页面上的；after：盖在最上面的（面板）"""
    cover = '<view class="i-cover" style="left: 328px; top: 84px; width: 52px; height: 50px"></view>' if avatar else ''
    body = (f'<view class="bp" style="position: relative; min-height: 0; height: {b.H}px; background: url({b.url(png)}) 0 0 / {b.W}px {b.H}px no-repeat">'
            + '<view class="x-sb"></view>' + cover + marks + navmod.scrim() + ia.nav_n(b, items, on) + after + '</view>')
    return head() + f'<div id="phone" style="height: {b.H}px">{body}{CHROME}{HI}</div></body></html>'


def real_marked(png, marks):
    """真截图原样，只在上面画记号（琥珀色的框）"""
    body = f'<view class="bp" style="position: relative; min-height: 0; height: {b.H}px; background: url({b.url(png)}) 0 0 / {b.W}px {b.H}px no-repeat">{marks}</view>'
    return head() + f'<div id="phone" style="height: {b.H}px">{body}</div></body></html>'


def pending_sheet(rows):
    """待出品的清单：从底下滑出，有多少行就多高"""
    body = ''.join(f'<view class="x-prow"><text class="x-pno serif">{no}</text><view class="x-pinfo"><text class="x-pname">{name}</text>'
                   f'<text class="x-psub">{sub}</text></view><view class="wk-made">出品</view></view>' for no, name, sub in rows)
    return b.MASK + (f'<view class="sheet card is-open m-fit m-sheet"><view class="sheet-bar"></view>'
                     f'<text class="m-sheet-title serif">待出品</text><view class="x-plist">{body}</view></view>')


# ---------- 订单：用应用自己的样式拼 ----------
# 行照真截图 改前/P3-今日订单.png、T3-店员-今日订单.png 上看得清的几行抄的（两张是同一份单）
ORDERS = [
    ('B6', '02:10 结清', '1 人 · 小林', '已退 ¥20', '52'),
    ('C3', '01:30 结清', '3 人 · 阿杰', '', '136'),
    ('A5', '00:50 结清', '4 人 · 小周', '', '174'),
    ('B4', '00:15 结清', '1 人 · 小林', '', '78'),
    ('A3', '23:40 结清', '4 人 · 阿杰', '', '241.20'),
    ('B2', '23:05 结清', '2 人 · 小林', '', '156'),
    ('C1', '22:35 结清', '4 人 · 小周', '', '1,280'),
    ('A6', '22:10 结清', '4 人 · 阿杰', '', '272'),
    ('B5', '21:47 结清', '2 人 · 小林', '', '144'),
]


def orders_tab(items, seg, summary=''):
    """订单那一格。seg：有没有"订单 退单 赠送 退款"那一排（有交班权限或能看营业数的人才有）；summary：右上角的今晚几单多少钱（能看营业数的人才有）"""
    chev = f'{b.ICON}chevron.svg'
    days = (f'<view class="od-days"><view class="od-day-btn"><img class="od-day-icon od-day-prev" src="{chev}"></view>'
            f'<text class="od-day">{ia.DAY}</text><view class="od-day-btn is-off"><img class="od-day-icon" src="{chev}"></view></view>')
    segs = ''
    if seg:
        segs = '<view class="seg od-seg">' + ''.join(f'<view class="seg-item{" is-on" if k == 0 else ""}">{t}</view>' for k, t in enumerate(['订单', '退单', '赠送', '退款'])) + '</view>'
    rows = ''
    for no, main, who, tag, amt in ORDERS:
        tg = f'<text class="tg tg-red">{tag}</text>' if tag else ''
        rows += (f'<view class="od-row"><text class="od-no serif">{no}</text><view class="od-info"><text class="od-time">{main}</text>'
                 f'<view class="od-foot"><text class="od-who">{who}</text>{tg}</view></view>'
                 f'<view class="od-right"><text class="od-amt serif"><text class="money-sign">¥</text>{amt}</text></view><img class="od-arrow" src="{chev}"></view>')
    right = f'<text class="i-sum">{summary}</text>' if summary else ''
    return home(f'{days}{segs}<view class="card od-list">{rows}</view>', '订单', items, 'orders', small=ia.SHOP, right=right, cls='x-od')


# ---------- 更多 ----------
def more_inner(who, groups):
    def row(icon, name, val='', dot=''):
        dd = f'<view class="dot dot-{dot}"></view>' if dot else ''
        v = f'<view class="i-val">{dd}<text>{val}</text></view>' if val else ''
        return f'<view class="mine-row"><img class="i-ico" src="{ia.ico(b, icon, "row")}"><text class="mine-row-name">{name}</text>{v}{ARROW}</view>'

    stat = ''
    if who.get('stat'):
        lab, num, sub = who['stat']
        stat = (f'<view class="i-me-stat x-me-stat"><text class="i-me-stat-lab">{lab}</text><text class="i-me-stat-num serif"><text class="money-sign">¥</text>{num}</text>'
                f'<text class="i-me-stat-sub">{sub}</text>{ARROW}</view>')
    h = (f'<view class="card"><view class="i-me"><view class="profile-avatar serif">{who["name"][0]}</view><view class="i-me-info">'
         f'<text class="profile-name serif">{who["name"]}</text><text class="profile-sub">{who["sub"]}</text></view>{ARROW}</view>{stat}</view>')
    for label, rows in groups:
        h += f'<text class="i-glab">{label}</text><view class="card mine-list i-list">{"".join(row(*r) for r in rows)}</view>'
    return h


def more_rows(d):
    """更多里每一行右边写什么：只写手里有出处的（临时店接口回的数、真截图上的数）"""
    s, l, bd, o = d['shift'], d['ledger'], d['board'], d['output']
    staff = [x for x in bd['staff'] if x['amount'] > 0]
    return {
        'shift': ('shift', '交班', f'{b.clock(s["openedAt"])} 开班 · {s["openedByName"]}' if s else '未开班'),
        'soldout': ('soldout', '沽清'),
        'expense': ('expense', '记一笔'),
        'wine': ('wine', '存酒', '在存 4 瓶 · 2 瓶快到期', 'red'),     # 4、2：真截图 改前/T8-老板-存酒.png
        'ledger': ('ledger', '记账', '本月结余 ' + b.money(l['balance'])),
        'perf': ('perf', '业绩', max(staff, key=lambda x: x['amount'])['name'] + '最多' if staff else ''),
        'output': ('output', '出品', f'今天 {o["quantity"]} 份'),
    }


MINE_STAT = ('本班业绩', '952.60', '5 单 · 提成 ¥0')   # 服务员阿杰本班的数：照真截图 改前/S1.png


def more_page(d, who, keys, items):
    """keys：三组里各放哪几行，空的那一组不出"""
    R = more_rows(d)
    groups = [(G[k], [R[x] for x in ks]) for k, ks in enumerate(keys) if ks]
    return home(more_inner(who, groups), L, items, 'more')


# ---------- 点进去的页 ----------
def pushed(title, inner):
    body = (f'<view class="bp" style="min-height: {b.H}px"><view class="m-ohead"><view class="m-oback"><img src="{b.ICON}back.svg"></view>'
            f'<text class="m-otitle serif">{title}</text></view><view class="x-in">{inner}</view></view>')
    return head() + f'<div id="phone" style="height: {b.H}px">{body}{CHROME}{HI}</div></body></html>'


def me_page(who):
    logo = b.url(b.APP + '/static/brand/logo-small.svg')
    return pushed('我的', f'<view class="card profile"><view class="profile-avatar serif">{who["name"][0]}</view><view><text class="profile-name serif">{who["name"]}</text>'
                        f'<text class="profile-sub">{who["sub"]}</text></view></view>'
                        f'<view class="card mine-list"><view class="mine-row"><text class="mine-row-name">修改密码</text>{ARROW}</view></view>'
                        '<view class="btn btn-ghost logout">退出登录</view>'
                        f'<view class="brand-foot"><img class="brand-foot-logo" src="{logo}"><text class="brand-foot-slogan">每一杯 都算数</text></view>')


def mine_perf_page():
    """我的业绩：现在店员工作台上那一块，原样搬到点进去的一页。数照真截图 改前/S1.png"""
    cell = lambda lab, num: f'<view class="wk-month-cell"><text class="lab">{lab}</text><text class="wk-month-num serif"><text class="money-sign">¥</text>{num}</text></view>'
    return pushed('我的业绩', '<view class="card wk-mine"><view class="serif wk-big"><text class="wk-big-yen">¥</text><text class="silver-text wk-big-num">952.60</text></view>'
                          '<text class="wk-mine-sub">本班 · 5 单 · 提成 ¥0</text>'
                          f'<view class="wk-month">{cell("本月业绩", "9,022.60")}{cell("本月提成", "0")}</view></view>'
                          f'<view class="card mine-list"><view class="mine-row"><text class="mine-row-name">提成规则</text>{ARROW}</view></view>')


def entered_full(png, title, upto):
    """存酒点进去：顶上重画成返回加标题；下面是这一页现在的真截图，取到 upto（列表那张卡片的下沿）；再往下补面板的底色"""
    S = navmod.SEAM
    body = (f'<view class="bp" style="min-height: 0; height: {b.H}px; position: relative">'
            f'<view class="m-ohead"><view class="m-oback"><img src="{b.ICON}back.svg"></view><text class="m-otitle serif">{title}</text></view>'
            f'<view style="position: absolute; left: 0; top: {S}px; width: {b.W}px; height: {upto - S}px; background: url({b.url(png)}) 0 -{S}px / {b.W}px {b.H}px no-repeat"></view>'
            f'<view class="x-fill" style="top: {upto}px"></view></view>')
    return head() + f'<div id="phone" style="height: {b.H}px">{body}{CHROME}{HI}</div></body></html>'


def mocks():
    os.makedirs(b.SRC, exist_ok=True)
    ia.write_icons(b)
    busy, closed = b.load('营业中'), b.load('打烊以后')
    BF = b.BEFORE
    heights = {}

    def put(name, html, h=None):
        path = f'{b.SRC}/{name}.html'
        open(path, 'w', encoding='utf8').write(html)
        b.shot(path, f'{b.AFTER}/{name}.png', b.W, h or b.H)
        print('出图', name)

    def whole(name, body):
        path = f'{b.SRC}/{name}.html'
        open(path, 'w', encoding='utf8').write(page(body, 4000))
        h = b.height_of(path)
        heights[name] = h
        open(path, 'w', encoding='utf8').write(page(body, h))
        b.shot(path, f'{b.AFTER}/{name}.png', b.W, h)
        print('出图', name, f'整页高 {h}，{h / b.H:.2f} 屏')
        return h

    # ===== 看板（能看营业数的人进来落在这） =====
    kb = lambda d, extra='': home(ia.kanban(b, d, WINE), '看板', BOSS_NAV, 'board', extra=extra)
    hk = whole('K9-看板-整页', kb(busy))
    put('K0-看板-第一屏', page(kb(busy)))
    put('K1-看板-划到底', page(kb(busy), scroll=max(0, hk - b.H)))
    put('K2-看板-点开小结', page(kb(busy, b.digest_sheet(busy['digest']))))
    put('K3-看板-点开收款方式', page(kb(busy, b.methods_sheet(busy['board'])), scroll=max(0, hk - b.H)))
    put('K4-看板-点开赠送退单退款', page(kb(busy, b.loss_sheet(busy['board'])), scroll=max(0, hk - b.H)))
    whole('K8-看板-打烊以后-整页', kb(closed))
    put('K5-看板-打烊以后', page(kb(closed)))

    # ===== 桌台 =====
    put('Z0-老板-桌台', over_real(BF + '/T7-老板-桌台.png', BOSS_NAV, 'tables', marks=GO))
    put('Z1-店员-桌台', over_real(BF + '/T1-店员-桌台.png', STAFF_NAV, 'tables', marks=GO))
    put('Z1-店员-桌台-记号', over_real(BF + '/T1-店员-桌台.png', STAFF_NAV, 'tables', marks=GO + ring(126, 168, 84, 58)))
    # 待出品的两轮：B2 金汤力 × 1、C4 莫吉托 × 2（真截图 改前/S0.png 上工作台待办里的两行；T1 是刚下的单，所以写"刚刚"）
    put('Z2-店员-桌台-待出品', over_real(BF + '/T1-店员-桌台.png', STAFF_NAV, 'tables', marks=GO,
                                    after=pending_sheet([('B2', '金汤力 × 1', '刚刚'), ('C4', '莫吉托 × 2', '刚刚')])))

    # "改前"上画个记号：现在"今日订单"的入口是店员工作台上的一行小字
    put('X1-改前-今日订单的入口', real_marked(BF + '/S1.png', ring(298, 343, 82, 30)))

    # ===== 订单 =====
    put('D0-老板-订单', page(orders_tab(BOSS_NAV, True, '15 单 · ¥3,252.60')))    # 15 单、3,252.60：真截图 改前/P3-今日订单.png
    put('D1-店员-订单', page(orders_tab(STAFF_NAV, False)))

    # ===== 更多 =====
    boss = {'name': '小周', 'sub': ia.SHOP + ' · 合伙人'}
    staff = {'name': '阿杰', 'sub': ia.SHOP + ' · 服务员', 'stat': MINE_STAT}
    ALL = [['shift', 'soldout', 'expense'], ['wine'], ['ledger', 'perf', 'output']]
    m = more_page(busy, boss, ALL, BOSS_NAV)
    whole('M9-老板-更多-整页', m)
    put('M0-老板-更多', page(m))
    m = more_page(busy, staff, [ALL[0], ALL[1], []], STAFF_NAV)
    whole('M8-店员-更多-整页', m)
    put('M1-店员-更多', page(m))
    put('M2-我的', me_page(staff))
    put('M3-我的业绩', mine_perf_page())

    # ===== 从更多点进去 =====
    put('E1-存酒-点进去', entered_full(BF + '/T8-老板-存酒.png', '存酒', 704))
    put('E2-记账-点进去', navmod.entered(b, BF + '/P2-记账.png', '记账'), navmod.CUT)
    put('E3-业绩-点进去', navmod.entered(b, BF + '/P1-业绩.png', '业绩'), navmod.CUT)

    # ===== 几种权限、几种店看到的"更多"（示意） =====
    # 一样增值功能都没开的店：店员只有交班、沽清；名片下面没有"本班业绩"（那一行要开通了业绩和提成才有）
    put('V1-更多-没开增值功能的店', page(more_page(busy, {'name': '阿杰', 'sub': ia.SHOP + ' · 服务员'}, [['shift', 'soldout'], [], []], STAFF_NAV)))
    # 岗位只开了"看账和提成"：底下三格；经营那一组只有记账
    put('V2-更多-只能看账的人', page(more_page(busy, {'name': '小林', 'sub': ia.SHOP + ' · 收银', 'stat': ('本班业绩', '566', '6 单 · 提成 ¥0')},
                                           [ALL[0], ALL[1], ['ledger']], STAFF_NAV)))
    # 岗位开了"看营业数"、没开"看账和提成"：底下四格；经营那一组没有记账
    put('V3-更多-能看营业数看不了账', page(more_page(busy, {'name': '老王', 'sub': ia.SHOP + ' · 店长'}, [ALL[0], ALL[1], ['perf', 'output']], BOSS_NAV)))

    json.dump({'screen': [b.W, b.H], 'heights': heights}, open(f'{b.AFTER}/量的结果.json', 'w', encoding='utf8'), ensure_ascii=False, indent=1)


if __name__ == '__main__':
    what = sys.argv[1] if len(sys.argv) > 1 else 'all'
    if what in ('all', 'mocks'):
        mocks()
    if what in ('all', 'boards'):
        import full_boards
        full_boards.run(b)
