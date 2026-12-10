# 导航和两版首页的稿（2026-12-08 晚上）。由 build.py nav 调用，只出图，不改应用的任何文件。
# 起因：用户看了工作台的八张对照图，说"底部的导航条好像还有点杂乱，服务员端跟老板端我们还有点分不清楚"；
#       Claude 提了三条，用户回"可以，出稿"。这里画的就是那三条：
#   一、底下导航所有人一样，最多三个（首页、桌台、存酒）；记账、业绩收进老板的首页
#   二、两版的首页叫开：店员的还叫"工作台"，老板的改叫"看板"
#   三、导航后面垫一层渐隐，内容到它跟前就淡掉；悬浮的样子不变
# 出的图：
#   改后/N0…N9      看板（用应用自己的样式拼的，数照 改前/接口回的数-营业中.json）
#   改后/N2          店员的工作台：真截图 改前/S0.png 上只改了底下那一条（垫一层、重画导航）
#   改后/N3、N4      记账、业绩点进去的样子：真截图 改前/P2、P1 上只重画了顶上（返回、标题），底下截到导航上面为止
#   对照稿/导航-*.png、1Kb-减法稿-导航和两版首页.pdf
import json, os, re, subprocess
import boards

NAV_GAP = 116  # 导航的上沿离屏幕底：安全区 34 + 留的 18 + 导航自己高 64
FADE = 32      # 从导航上面多高的地方开始淡
CUT = 700      # 点进去的那两页只截到这么高：再往下是现在的导航盖着的地方，真截图上看不到底下是什么
SEAM = 128     # 点进去的那两页：这条线以上是重画的（返回、标题），以下是真截图

NAV_CSS = '''
/* 导航后面垫的一层：面板自己的底色。从导航上面 %(fade)d 点开始淡，到导航的上沿全盖住；导航两边和下面不再露出内容 */
.m-scrim { position: fixed; left: 0; right: 0; bottom: 0; height: %(scrim)dpx; z-index: 4; pointer-events: none;
  background: linear-gradient(180deg, rgba(20, 20, 22, 0) 0, rgba(20, 20, 22, 0.08) 8px, rgba(20, 20, 22, 0.3) 16px, rgba(20, 20, 22, 0.66) 24px, #141416 %(fade)dpx); }
/* 页面最下面多留一点空：划到底时最后一张卡片停在渐隐的上面（现在留的是 130，导航上沿的上面只有 14） */
.m-nav3 .panel { padding-bottom: %(pad)dpx; }
/* 钱那张卡片最下面一行：箭头前面写上去哪（上一版稿子只有一个箭头） */
.m-ledger-cell.is-wide { flex: 1.3; }
.m-go { margin-left: 0; align-self: center; flex: none; }
/* 图上的记号（不是界面上的东西）：琥珀色的框和编号 */
.m-mark { position: relative; }
.m-mark::after { content: ''; position: absolute; left: -10px; right: -10px; top: 4px; bottom: 4px; border: 2px solid #f2b544; border-radius: 14px; pointer-events: none; }
.m-badge { position: absolute; z-index: 3; left: -22px; top: -8px; width: 26px; height: 26px; border-radius: 13px; background: #f2b544; color: #141416; font: 700 15px/26px -apple-system, sans-serif; text-align: center; }
/* 点进去的那一页：顶上一个返回、标题（照今日订单页 od-head、od-back、od-title 的数值） */
.m-ohead { padding: 61px 16px 0; display: flex; align-items: center; gap: 12px; }
.m-oback { width: 40px; height: 40px; flex: none; border-radius: 20px; background: rgba(255, 255, 255, 0.07); border: 0.5px solid var(--hair); display: flex; align-items: center; justify-content: center; }
.m-oback img { width: 20px; height: 20px; }
.m-otitle { font-size: 30px; line-height: 38px; font-weight: 600; letter-spacing: 0.04em; color: #fff; }
''' % {'fade': FADE, 'scrim': NAV_GAP + FADE, 'pad': NAV_GAP + FADE}

WORK = ('工作台', 'work')   # 店员的首页：名字、图标照现在
BOARD = ('看板', 'perf')    # 老板的首页：图标用现在"业绩"那个（业绩不占导航了）


def head(b):
    return '<!doctype html><html><head><meta charset="utf-8"><style>' + b.app_css() + b.MOCK_CSS + NAV_CSS + '</style></head><body>'


def scrim():
    return '<view class="m-scrim"></view>'


def nav3(b, first, on='home'):
    """改后的导航：最多三个。第一个是首页，名字和图标跟着是哪一版"""
    items = [('home', first[0], first[1]), ('tables', '桌台', 'tables'), ('wine', '存酒', 'wine')]
    h = '<view class="nav glass">'
    for k, name, icon in items:
        h += f'<view class="nav-item{" is-on" if k == on else ""}"><img class="nav-icon" src="{b.ICON}{icon}-{"on" if k == on else "off"}.svg"><text>{name}</text></view>'
    return h + '</view>'


def page(b, body, tall=None, scroll=0):
    h = tall or b.H
    return (head(b) + f'<div id="phone" style="height: {h}px"><div style="margin-top: -{scroll}px">{body}</div>'
            '<div class="m-chrome m-sb"></div><div class="m-chrome m-cap"></div><div class="m-hi"></div></div>' + b.MEASURE + '</body></html>')


def home3(b, inner, title, avatar, first):
    return f'''<view class="bp home m-nav3">
  <view class="band is-full" style="padding-top: 61px">
    <text class="band-small" style="padding-right: 82px">二楼小酒馆 · 12月7日 周一</text>
    <view class="band-row"><text class="band-title serif">{title}</text><view class="band-me" style="transform: translateY(3px)"><view class="band-avatar serif">{avatar}</view></view></view>
  </view>
  <view class="panel is-full"><view class="wk">{inner}</view></view>
  {scrim()}{nav3(b, first)}
</view>'''


def kanban(b, d, wine_soon, mark=False):
    """看板：钱、待办、小结、其余一列照上一版稿子（build.py 的 new_layout）。多的两样：钱那张卡片最下面一行写上"记账"；其余那一列加一行"业绩" """
    bd, l, g, o, s = d['board'], d['ledger']['today'], d['digest'], d['output'], d['shift']
    A = b.ARROW
    badge = lambda n: f'<view class="m-badge">{n}</view>' if mark else ''
    mk = ' m-mark' if mark else ''
    fixed = f'<text class="wb-ledger-sub">含固定开销 {b.money(l["fixed"])}</text>' if l['fixed'] > 0 else ''
    h = (f'<view class="card wb-income m-money">{b.income_head()}{b.big(bd)}{b.compare(bd)}{b.bars(bd, 30)}'
         f'<view class="m-ledger{mk}">{badge(1)}<view class="m-ledger-cell"><view class="wb-ledger-lab"><view class="dot dot-red"></view><text>今日支出</text></view>'
         f'<text class="wb-ledger-num serif">{b.sign(l["expense"])}<text class="money-sign">¥</text>{b.yuan(l["expense"])}</text></view>'
         f'<view class="m-ledger-cell is-wide"><view class="wb-ledger-lab"><view class="dot dot-green"></view><text>今日结余</text></view>'
         f'<text class="wb-ledger-num serif">{b.sign(l["balance"])}<text class="money-sign">¥</text>{b.yuan(l["balance"])}</text>{fixed}</view>'
         f'<view class="wk-more m-go"><text>记账</text>{A}</view></view></view>')
    h += b.todo_block(d, wine_soon)
    h += (f'<view class="card m-dg"><view class="m-dg-head"><text class="lab">{b.digest_title(g)}</text><text class="dg-date">{g["dateText"]}</text>{A}</view>'
          f'<text class="m-dg-line">{g["lines"][0]}</text></view>')
    row = lambda name, val, cls='', pre='': f'<view class="m-row{cls}">{pre}<text class="m-row-name">{name}</text>{val}{A}</view>'
    val = lambda t: f'<text class="m-row-val">{t}</text>'
    red = '<view class="dot dot-red"></view>'
    lc = lambda lab, amt, dot=False: (f'<view class="m-loss-cell">{red if dot else ""}<text class="m-loss-lab">{lab}</text>'
                                      f'<text class="m-loss-num serif">{b.sign(amt)}<text class="money-sign">¥</text>{b.yuan(amt)}</text></view>')
    staff = [x for x in bd['staff'] if x['amount'] > 0]
    top = max(staff, key=lambda x: x['amount'])['name'] + '最多' if staff else '还没有'
    h += '<view class="card m-more">'
    h += row('今日订单', val(f'{bd["orderCount"]} 单'))
    h += row('业绩', val(top), mk, badge(2))
    h += f'<view class="m-row">{lc("赠送", bd["giftAmount"])}{lc("退单", bd["voidAmount"], bool(bd["voidMadeCount"]))}{lc("退款", bd["refundAmount"])}{A}</view>'
    h += row('收款方式', b.ratio(bd, ' m-row-bar'))
    h += row('出品', val(f'{o["quantity"]} 份'))
    h += row('本班', val(f'{b.clock(s["openedAt"])} 开班 · {s["openedByName"]}' if s else '未开班'))
    h += '</view>'
    return h


def staff_after(b):
    """店员的工作台：真截图上只改底下那一条（垫一层、重画导航和底下那条横杠），别的一个像素不动"""
    body = (f'<view class="bp" style="min-height: 0; height: {b.H}px; background: url({b.url(b.BEFORE + "/S0.png")}) 0 0 / {b.W}px {b.H}px no-repeat">'
            + scrim() + nav3(b, WORK) + '</view>')
    return head(b) + f'<div id="phone" style="height: {b.H}px">{body}<div class="m-hi"></div></div></body></html>'


def entered(b, png, title):
    """记账、业绩点进去的样子（示意）：顶上重画成返回加标题，下面是这一页现在的真截图，截到导航上面为止"""
    body = (f'<view class="bp" style="min-height: 0; height: {CUT}px; position: relative">'
            f'<view class="m-ohead"><view class="m-oback"><img src="{b.ICON}back.svg"></view><text class="m-otitle serif">{title}</text></view>'
            f'<view style="position: absolute; left: 0; top: {SEAM}px; width: {b.W}px; height: {CUT - SEAM}px; background: url({b.url(png)}) 0 -{SEAM}px / {b.W}px {b.H}px no-repeat"></view>'
            '</view>')
    return head(b) + f'<div id="phone" style="height: {CUT}px">{body}<div class="m-chrome m-sb"></div><div class="m-chrome m-cap"></div></div></body></html>'


def mocks(b):
    os.makedirs(b.SRC, exist_ok=True)
    busy = b.load('营业中')
    WINE = 2  # 存酒即将到期 2 瓶：照真截图（拍的记录.txt）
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

    k = home3(b, kanban(b, busy, WINE), '看板', '小', BOARD)
    km = home3(b, kanban(b, busy, WINE, mark=True), '看板', '小', BOARD)
    hk = whole('N9-看板-整页', k)
    put('N0-看板-第一屏', page(b, k))
    put('N1-看板-划到底', page(b, k, scroll=max(0, hk - b.H)))
    put('N5-看板-划一下', page(b, k, scroll=170))
    put('N6-看板-第一屏-记号', page(b, km))
    put('N7-看板-划到底-记号', page(b, km, scroll=max(0, hk - b.H)))
    put('N2-工作台-第一屏', staff_after(b))
    put('N3-记账-点进去', entered(b, b.BEFORE + '/P2-记账.png', '记账'), CUT)
    put('N4-业绩-点进去', entered(b, b.BEFORE + '/P1-业绩.png', '业绩'), CUT)
    json.dump({'screen': [b.W, b.H], 'heights': heights, 'fade': FADE, 'navTop': b.H - NAV_GAP, 'cut': CUT},
              open(f'{b.AFTER}/量的结果-导航.json', 'w', encoding='utf8'), ensure_ascii=False, indent=1)


def run(b, what='all'):
    if what in ('all', 'mocks'):
        mocks(b)
    if what in ('all', 'boards'):
        import nav_boards
        nav_boards.run(b)
