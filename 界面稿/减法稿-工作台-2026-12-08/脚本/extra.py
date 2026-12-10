# 补的一张图：现在的店员版和老板版放在一起（两张都是模拟器里的真截图，没有画新的）。由 build.py extra 调用。
# 起因：用户看了八张对照图，说"底部的导航条好像还有点杂乱，服务员端跟老板端我们还有点分不清楚"。
# 这张图只摆现状和建议的三条，建议的样子还没画（用户点头了再出图）。
import os, re, subprocess
import boards

CSS_MORE = '''
.q-li { display: flex; gap: 14px; margin-top: 14px; font-size: 28px; line-height: 42px; color: #f3f3f5; }
.q-li i { flex: none; width: 36px; height: 36px; margin-top: 3px; border-radius: 18px; background: rgba(61, 214, 140, 0.16); font: normal 600 20px/36px -apple-system, sans-serif; text-align: center; color: #3dd68c; }
.q-li span { color: #85858c; }
'''

NAME = '补-现在的店员版和老板版'


def cq(t):
    # 直引号成对换成中文引号
    out, open_ = '', True
    for ch in t:
        if ch == '"':
            out += '“' if open_ else '”'
            open_ = not open_
        else:
            out += ch
    return out


def run(b):
    BEFORE, BOARD, BSRC = b.BEFORE, b.BOARD, b.BSRC
    os.makedirs(BSRC, exist_ok=True)
    bf = lambda n: b.url(f'{BEFORE}/{n}.png')

    def phone(src, label):
        return f'<div><div class="tag"><span class="d"></span>{cq(label)}</div><div class="ph"><img src="{src}"></div></div>'

    def notes(items):
        return '<div class="notes">' + ''.join(f'<div class="n"><i>{k + 1}</i><div>{cq(t)}</div></div>' for k, t in enumerate(items)) + '</div>'

    body = (
        '<div class="pair">' + phone(bf('S0'), '店员版 · 普通店员看到的') + phone(bf('B0'), '老板版 · 你和何吉看到的') + '</div>'
        + notes([
            '手机上给哪一版只看一个开关：岗位上开没开"看营业数"。你和何吉的账号权限全开，所以一直是右边这一版，左边这一版你们在手机上还没见过',
            '两版顶上一模一样，都叫"工作台"，屏幕上没有一处写着这是哪一版',
            '老板版底下五个：桌台、存酒是干活用的，工作台、记账、业绩是看数用的，混在一排。底下有几个，还跟着店里开通了哪些功能变，两个到五个不等',
            '底下那条浮在内容上：上面压着字，下面还露出半行字',
        ])
        + '<div class="q"><div class="q-t">建议（还没画，你点头了再出图）</div>'
        + ''.join(f'<div class="q-li"><i>{k + 1}</i><div>{cq(t)}</div></div>' for k, t in enumerate([
            '底下所有人一样，最多三个：首页、桌台、存酒。记账、业绩收进老板的首页：钱那张卡片点进记账，加一行"业绩"。<span>以后再加功能，也只是首页多一行</span>',
            '两版的首页叫开：店员的还叫"工作台"，放我要干的活；老板的改叫"看板"，放店里的钱和账',
            '导航条后面垫一层渐隐，内容到它跟前就淡掉，上下都不露字。<span>悬浮的样子不变</span>',
        ]))
        + '</div>'
    )
    one = (f'<div class="bd"><div class="kicker">{boards.KICK} · 补</div><h1>现在的两版</h1>'
           f'<div class="sum">{cq("同一个应用，照权限给两种首页。分不清，是因为它们现在确实长得太像；底下乱，一半是个数多，一半是内容从导航条上下露出来。")}</div>{body}</div>')
    html = f'{BSRC}/{NAME}.html'
    measure = '<script>addEventListener("load", () => { document.title = "H=" + Math.ceil(document.querySelector(".bd").getBoundingClientRect().height) })</script>'
    open(html, 'w', encoding='utf8').write('<!doctype html><html><head><meta charset="utf-8"><style>' + boards.CSS + CSS_MORE + '</style></head><body>' + one + measure + '</body></html>')
    r = subprocess.run([b.CHROME, '--headless=new', '--disable-gpu', '--hide-scrollbars', '--window-size=900,1200', '--virtual-time-budget=3000', '--allow-file-access-from-files', '--dump-dom', b.url(html)], capture_output=True, text=True)
    m = re.search(r'<title>H=(\d+)</title>', r.stdout)
    if not m:
        raise SystemExit('量不到高度：' + r.stderr[-300:])
    h = int(m.group(1))
    b.shot(html, f'{BOARD}/{NAME}.png', 900, h)
    print('出图', NAME, h)
