#!/usr/bin/env python3
# 减法稿的出图脚本。分两步：
#   python3 build.py mocks   画"改后"的几屏：用应用里现成的样式（App.vue 和几页自己的 <style>）拼成静态页，再截成图
#   python3 build.py boards  把"改前"的真截图和"改后"摆在一起，出对照图和一份 PDF
# 不改应用的任何文件；截图用这台电脑上已有的 Chrome（不开窗口）。
import os, re, subprocess, sys, urllib.parse

ROOT = '/Users/man/酒吧收银系统'
APP = ROOT + '/代码/app/src'
BASE = ROOT + '/界面稿/减法稿-2026-12-08'
BEFORE = BASE + '/改前'
AFTER = BASE + '/改后'
SRC = AFTER + '/源文件'
BOARD = BASE + '/对照稿'
BSRC = BOARD + '/源文件'
CHROME = '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'


def url(p):
    return 'file://' + urllib.parse.quote(p)


def style_of(path):
    s = open(path, encoding='utf8').read()
    return re.search(r'<style[^>]*>(.*?)</style>', s, re.S).group(1)


def app_css():
    css = '\n'.join(style_of(APP + p) for p in ['/App.vue', '/pages/home/index.vue', '/components/TableDetail.vue', '/pages/pay/index.vue'])
    css = css.replace('env(safe-area-inset-bottom)', '34px')  # 模拟器（iPhone X 那一类）底下的安全区
    css = re.sub(r'(\d+(?:\.\d+)?)vh', lambda m: f'{float(m.group(1)) * 8.12:.2f}px', css)  # 屏高 812
    css = re.sub(r'(^|\n)\s*page\s*\{', r'\1.m-page {', css)
    return css


ICON = url(APP + '/static/icons') + '/'
DEMO = url(APP + '/static/demo') + '/'
REF = url(BEFORE + '/08-结账页.png')  # 状态栏、微信胶囊、底下那条横杠从这张真截图上取

MOCK_CSS = '''
html, body { margin: 0; background: #000; }
#phone { position: relative; width: 375px; height: 812px; overflow: hidden; transform: translateZ(0); background: #09090a; }
view { display: block; } text { display: inline; } img { display: block; }
.bp { min-height: 812px; }
.pp-pic, .td-pic { object-fit: cover; }
/* 状态栏、胶囊、底下的横杠：真截图上抠下来盖在上面 */
.m-chrome { position: fixed; pointer-events: none; z-index: 999; background-image: url(%(ref)s); background-size: 375px 812px; background-repeat: no-repeat; mix-blend-mode: lighten; filter: contrast(1.6); }
.m-sb { left: 0; top: 0; width: 375px; height: 46px; background-position: 0 0; }
.m-cap { left: 279px; top: 47px; width: 96px; height: 38px; background-position: -279px -47px; }
.m-hi { position: fixed; z-index: 999; left: 120px; top: 797px; width: 134px; height: 5px; box-sizing: border-box; border-radius: 3px; background: #0b0b0c; border: 1px solid rgba(255, 255, 255, 0.38); }
/* ---- 改后才有的几样，都照现成的样式配 ---- */
.m-avatar { margin-left: auto; align-self: flex-end; width: 34px; height: 34px; border-radius: 17px; background: rgba(255, 255, 255, 0.08); border: 0.5px solid var(--hair); display: flex; align-items: center; justify-content: center; font-size: 15px; font-weight: 600; color: var(--txt); }
.m-opts { margin-top: 12px; padding: 0 18px; }
.m-row { min-height: 54px; display: flex; align-items: center; gap: 10px; }
.m-row + .m-row { border-top: 0.5px solid var(--hair); }
.m-row-name { flex: 1; min-width: 0; font-size: 16px; color: var(--txt); }
.m-row-val { font-size: 15px; color: var(--mute); }
.m-row-val.is-on { color: var(--txt); }
.m-row-off { font-size: 15px; color: var(--txt2); }
.m-row-arrow { width: 14px; height: 14px; flex: none; }
.m-dock { position: fixed; left: 12px; right: 12px; bottom: 46px; border-radius: 32px; padding: 12px 12px 12px; z-index: 5; }
.m-dock-top { height: 50px; padding: 0 10px; display: flex; align-items: center; }
.m-dock-amt { margin-left: auto; display: flex; align-items: flex-end; font-weight: 600; }
.m-dock-yen { font-size: 17px; line-height: 36px; margin-right: 4px; color: var(--txt2); }
.m-dock-num { font-size: 38px; line-height: 44px; }
.m-dock-was { margin-right: 12px; font-size: 15px; line-height: 34px; font-weight: 400; color: var(--mute); text-decoration: line-through; }
.m-dock-btns { margin-top: 8px; display: flex; gap: 8px; }
.m-dock-btns .pp-method { width: 84px; }
.m-sheet-title { display: block; font-size: 26px; line-height: 34px; font-weight: 600; color: #fff; }
.m-disc { margin-top: 6px; }
.m-disc .pp-chips.is-left { justify-content: flex-start; }
''' % {'ref': REF}


def page(body):
    return ('<!doctype html><html><head><meta charset="utf-8"><style>' + app_css() + MOCK_CSS + '</style></head><body><div id="phone">' + body
            + '<div class="m-chrome m-sb"></div><div class="m-chrome m-cap"></div><div class="m-hi"></div></div></body></html>')


# ---------- 零件 ----------
def nav(on, items):
    names = {'work': '工作台', 'tables': '桌台', 'wine': '存酒', 'ledger': '记账', 'perf': '业绩', 'mine': '我的'}
    cls = {5: ' is-five', 6: ' is-six'}.get(len(items), '')
    h = f'<view class="nav glass{cls}">'
    for k in items:
        h += f'<view class="nav-item{" is-on" if k == on else ""}"><img class="nav-icon" src="{ICON}{k}-{"on" if k == on else "off"}.svg"><text>{names[k]}</text></view>'
    return h + '</view>'


def tables_page(opened=None, avatar=True, items=('work', 'tables', 'wine', 'ledger', 'perf')):
    """桌台页。opened: {'A1': ('2 人 · 刚刚', '72', True)} 开着的桌：小字、应收、有没有待出品"""
    opened = opened or {}
    unpaid = sum(int(v[1]) for v in opened.values())
    pend = sum(1 for v in opened.values() if v[2])
    tiles = ''
    for no in [f'A{i}' for i in range(1, 7)] + [f'B{i}' for i in range(1, 7)] + [f'C{i}' for i in range(1, 5)]:
        if no in opened:
            sub, amt, p = opened[no]
            tiles += (f'<view class="tile is-open"><text class="tile-no serif">{no}</text>' + ('<text class="tile-tag">待出品</text>' if p else '')
                      + f'<text class="tile-sub">{sub}</text><text class="tile-amt serif"><text class="money-sign">¥</text>{amt}</text></view>')
        else:
            tiles += f'<view class="tile"><text class="tile-no serif">{no}</text><text class="tile-free">空闲</text></view>'
    av = '<view class="m-avatar serif">周</view>' if avatar else ''
    return f'''<view class="bp home">
  <view class="band" style="padding-top: 58px">
    <text class="band-small" style="padding-right: 82px">二楼小酒馆 · 12月7日 周一</text>
    <view class="band-row"><text class="band-title serif">桌台</text>{av}</view>
  </view>
  <view class="panel">
    <view class="card stats">
      <view class="stat"><view class="stat-lab"><view class="dot dot-amber"></view><text>已开台</text></view><text class="stat-num serif">{len(opened)}</text></view>
      <view class="stat"><view class="stat-lab"><view class="dot dot-red"></view><text>待出品</text></view><text class="stat-num serif">{pend}</text></view>
      <view class="stat"><view class="stat-lab"><text>未结</text></view><text class="stat-num serif"><text class="money-sign">¥</text>{unpaid}</text></view>
    </view>
    <view class="tabs">
      <view class="tab is-on"><text>全部</text><view class="tab-line"></view></view>
      <view class="tab"><text>大厅</text><view class="tab-line"></view></view>
      <view class="tab"><text>吧台</text><view class="tab-line"></view></view>
      <view class="tab"><text>露台</text><view class="tab-line"></view></view>
    </view>
    <view class="grid">{tiles}</view>
  </view>
  {nav('tables', list(items))}
  <!--SHEET-->
</view>'''


def pay_page(table, name, pic, spec, amount, rows, dock, extra=''):
    return f'''<view class="bp pp">
  <view class="pp-main">
    <view class="pp-head" style="padding-top: 58px; padding-right: 86px">
      <view class="pp-back"><img class="pp-back-icon" src="{ICON}back.svg"></view>
      <text class="pp-title serif">{table} 结账</text>
    </view>
    <view class="card pp-bill">
      <view class="pp-line">
        <img class="pp-pic" src="{DEMO}{pic}">
        <view class="pp-line-info"><text class="pp-line-name serif">{name}</text>{f'<text class="pp-line-spec">{spec}</text>' if spec else ''}</view>
        <text class="pp-line-qty">× 1</text>
        <text class="pp-line-amt serif"><text class="money-sign">¥</text>{amount}</text>
      </view>
    </view>
    <view class="card m-opts">{rows}</view>
  </view>
  {dock}
  {extra}
</view>'''


def opt_rows(promo_val='<text class="m-row-val">无</text>'):
    arrow = f'<img class="m-row-arrow" src="{ICON}chevron.svg">'
    return (f'<view class="m-row"><text class="m-row-name">优惠</text>{promo_val}{arrow}</view>'
            f'<view class="m-row"><text class="m-row-name">分开收</text>{arrow}</view>'
            f'<view class="m-row"><text class="m-row-name">存酒</text>{arrow}</view>')


def dock(amount, was=''):
    w = f'<text class="m-dock-was">¥{was}</text>' if was else ''
    return f'''<view class="m-dock glass">
    <view class="m-dock-top"><text class="lab">应收</text><view class="serif m-dock-amt">{w}<text class="m-dock-yen">¥</text><text class="silver-text m-dock-num">{amount}</text></view></view>
    <view class="m-dock-btns">
      <view class="btn btn-ghost pp-method">现金</view>
      <view class="btn btn-ghost pp-method">团购券</view>
      <view class="btn btn-silver pp-flex">收款码</view>
    </view>
  </view>'''


MASK = '<view class="mask is-open"></view>'

SCREENS = {}

# 一、桌台页：底部导航 5 个，"我的"挪到标题右边的头像
SCREENS['S0-桌台'] = tables_page()

# 二、空桌面板：一个按钮"开台点单"，点了直接进点单页
SCREENS['S1-空桌面板'] = tables_page().replace('<!--SHEET-->', MASK + f'''<view class="sheet card is-open">
  <view class="sheet-bar"></view>
  <view class="td">
    <view class="td-head"><text class="td-no serif">A1</text><text class="td-sub">大厅 · 4 人</text></view>
    <view class="td-state"><view class="dot"></view><text class="mute">空闲</text></view>
    <view class="td-guests"><text class="lab">人数</text>
      <view class="stepper stepper-lg" style="margin-left: auto">
        <view class="st-btn"><img class="st-icon" src="{ICON}minus.svg"></view><text class="st-num serif">2</text><view class="st-btn st-plus"><img class="st-icon" src="{ICON}plus-dark.svg"></view>
      </view>
    </view>
    <view class="td-actions" style="margin-top: auto"><view class="btn btn-silver td-main-btn">开台点单</view></view>
  </view>
</view>''')

# 三、下单以后的桌台面板：状态那一行不重复写时间和人，金额只在"结账"按钮上写一次；面板有多少内容就多高
SCREENS['S3-桌台面板'] = tables_page({'A1': ('2 人 · 刚刚', '72', True)}).replace('<!--SHEET-->', MASK + f'''<view class="sheet card is-open" style="min-height: 0">
  <view class="sheet-bar"></view>
  <view class="td">
    <view class="td-head"><text class="td-no serif">A1</text><text class="td-sub">大厅 · 4 人</text><text class="td-link">换桌 · 并台</text></view>
    <view class="td-state"><view class="dot dot-amber"></view><text style="color: var(--amber)">已开台 · 刚刚</text><text class="mute">· 2 人</text></view>
    <view class="td-scroll">
      <view class="td-batch">
        <view class="td-batch-head"><text class="lab">第 1 轮 · 22:47 · 小周</text><view class="td-made">出品</view></view>
        <view class="td-item">
          <img class="td-pic" src="{DEMO}clover.jpg">
          <view class="td-item-info"><text class="td-item-name serif">三叶草俱乐部</text></view>
          <text class="td-item-qty">× 1</text>
          <text class="td-item-amt serif"><text class="money-sign">¥</text>72</text>
        </view>
      </view>
    </view>
    <view class="td-actions"><view class="btn btn-ghost td-side-btn">加单</view><view class="btn btn-silver td-main-btn">结账 ¥72</view></view>
  </view>
</view>''')

# 四、结账页：优惠收成一行；应收只写一次，在底下；现金、团购券、收款码直接摆出来
SCREENS['S4-结账页'] = pay_page('A2', '金汤力', 'gt.jpg', '正常冰 · 哥顿', '68', opt_rows(), dock('68'))

# 四（二）、用上"熟客 9 折"以后
SCREENS['S4c-结账页-打了折'] = pay_page('A2', '金汤力', 'gt.jpg', '正常冰 · 哥顿', '68',
                                   opt_rows('<text class="m-row-val is-on">熟客 9 折</text><text class="m-row-off">−¥6.80</text>'), dock('61.20', '68'))

# 四（三）、点开"优惠"：还是现在那三排，一样没少
SCREENS['S4b-优惠面板'] = pay_page('A2', '金汤力', 'gt.jpg', '正常冰 · 哥顿', '68', opt_rows(), dock('68'), MASK + '''<view class="sheet card is-open">
  <view class="sheet-bar"></view>
  <text class="m-sheet-title serif">优惠</text>
  <view class="m-disc">
    <view class="pp-discount-row">
      <view class="pp-chips is-left">
        <view class="chip is-two pp-promo is-off"><text>欢乐时光</text><text class="chip-sub">招牌 8 折 · 19:00–21:00</text></view>
        <view class="chip is-two pp-promo"><text>金汤力特价</text><text class="chip-sub">金汤力 8.5 折</text></view>
        <view class="chip is-two pp-promo"><text>熟客 9 折</text><text class="chip-sub">9 折</text></view>
        <view class="chip is-two pp-promo is-off"><text>满 300 减 30</text></view>
        <view class="chip is-two pp-promo"><text>生日赠饮</text><text class="chip-sub">送金汤力 1 杯</text></view>
      </view>
    </view>
    <view class="pp-discount-row">
      <view class="pp-lab"><text class="lab">折扣</text></view>
      <view class="pp-chips"><view class="chip is-on">无</view><view class="chip">9 折</view><view class="chip">8 折</view><view class="chip">其他</view></view>
    </view>
    <view class="pp-discount-row">
      <view class="pp-lab"><text class="lab">减免</text></view>
      <view class="pp-chips"><view class="pp-reduce"><text class="pp-reduce-yen">¥</text><text class="pp-reduce-ph">0</text></view><view class="chip">抹零</view></view>
    </view>
  </view>
</view>''')

# 五、收款码：从结账页一下就到；少一行字
SCREENS['S5-收款码'] = pay_page('A1', '三叶草俱乐部', 'clover.jpg', '', '72', opt_rows(), dock('72'), MASK + f'''<view class="pp-collect card sheet is-open">
  <view class="sheet-bar"></view>
  <view class="seg">
    <view class="seg-item is-on"><view class="dot tone-green"></view><text>微信</text></view>
    <view class="seg-item"><view class="dot tone-blue"></view><text>支付宝</text></view>
  </view>
  <text class="lab pp-center pp-qr-lab">A1 · 本次收</text>
  <view class="serif pp-big pp-center-row"><text class="pp-big-yen">¥</text><text class="silver-text pp-big-num">72</text></view>
  <view class="pp-qr"><img class="pp-qr-img" src="{url(APP + '/static/fake-qr.svg')}"></view>
  <view class="pp-wait-row"><view class="pp-waiting"><view class="dot dot-amber"></view><text>等待支付</text></view><view class="chip">结清并清台</view></view>
  <view class="pp-actions"><view class="btn btn-ghost pp-cancel">取消</view><view class="btn btn-silver pp-flex">模拟顾客已付</view></view>
</view>''')

# 六、现金：从结账页一下就到；只有一层面板
SCREENS['S6-现金确认'] = pay_page('A2', '金汤力', 'gt.jpg', '正常冰 · 哥顿', '68', opt_rows(), dock('68'), MASK + '''<view class="sheet card is-open">
  <view class="sheet-bar"></view>
  <text class="cf-title">现金收款</text>
  <view class="cf-big"><text class="cf-big-yen">¥</text><text class="silver-text cf-big-num">68</text></view>
  <text class="cf-sub">A2</text>
  <view class="cf-actions"><view class="btn btn-ghost">结清并清台</view><view class="btn btn-silver">确认收款</view></view>
</view>''')


def shot(html, png, w, h):
    r = subprocess.run([CHROME, '--headless=new', '--disable-gpu', '--hide-scrollbars', '--force-device-scale-factor=2', f'--window-size={w},{h}',
                        '--virtual-time-budget=3000', '--allow-file-access-from-files', f'--screenshot={png}', url(html)], capture_output=True, text=True)
    if not os.path.exists(png):
        raise SystemExit('截图没出来：' + r.stderr[-400:])


def mocks():
    os.makedirs(SRC, exist_ok=True)
    for name, body in SCREENS.items():
        html = f'{SRC}/{name}.html'
        open(html, 'w', encoding='utf8').write(page(body))
        shot(html, f'{AFTER}/{name}.png', 375, 812)
        print('出图', name)


if __name__ == '__main__':
    what = sys.argv[1] if len(sys.argv) > 1 else ''
    if what == 'mocks':
        mocks()
    elif what == 'boards':
        import boards
        boards.run(sys.modules[__name__])
    else:
        print('用法：python3 build.py mocks | boards')
