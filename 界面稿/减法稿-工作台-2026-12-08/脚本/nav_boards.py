# 导航和两版首页的对照图（四张）和一份 PDF。由 nav.py 调用（python3 build.py nav 或 nav-boards）。
# 图上写的"几屏"是从 改前/量的结果.json、改后/量的结果.json、改后/量的结果-导航.json 里读的，不是手打的。
import json, os, re, subprocess
import boards

CSS_MORE = '''
/* 点进去的那两页只截了上面一段：底下淡出去，不画成一整屏 */
.ph.is-cut { border-bottom: 0; border-radius: 44px 44px 0 0; -webkit-mask-image: linear-gradient(180deg, #000 84%, transparent 100%); mask-image: linear-gradient(180deg, #000 84%, transparent 100%); }
.ph.is-cut img { aspect-ratio: 390 / 700; }
/* 底下那一条放大一倍看：每张图只取最下面 200 点 */
.zwrap { margin-top: 22px; }
.zwrap .tag { margin: 0 16px 12px; }
.zoom { width: 780px; height: 400px; margin: 0 auto; border-radius: 30px 30px 88px 88px; overflow: hidden; border: 1px solid #2c2c30; background-color: #000; background-repeat: no-repeat; background-size: 780px auto; background-position: 0 100%; }
.h2 + .zwrap { margin-top: 16px; }
.pair + .pair { margin-top: 30px; }
.li { margin-top: 10px; font-size: 28px; line-height: 43px; color: #b9b9c0; padding-left: 26px; position: relative; }
.li::before { content: ''; position: absolute; left: 4px; top: 18px; width: 8px; height: 8px; border-radius: 4px; background: #55575e; }
.n.is-mark i { background: #f2b544; color: #141416; }
.notes + .lis { margin-top: 6px; }
.lis .li { font-size: 29px; color: #d9d9de; }
'''

KICK = '1Kb · 减法稿 · 导航和两版首页 · 2026-12-08'
PDF_NAME = '1Kb-减法稿-导航和两版首页.pdf'
PRE = '导航-'


def run(b):
    BEFORE, AFTER, BOARD, BSRC = b.BEFORE, b.AFTER, b.BOARD, b.BSRC
    os.makedirs(BSRC, exist_ok=True)
    bf = lambda n: b.url(f'{BEFORE}/{n}.png')
    af = lambda n: b.url(f'{AFTER}/{n}.png')
    H = b.H
    now_h = json.load(open(f'{BEFORE}/量的结果.json', encoding='utf8'))[0]['pageH']
    first_h = json.load(open(f'{AFTER}/量的结果.json', encoding='utf8'))['heights']['A9-整页']
    this = json.load(open(f'{AFTER}/量的结果-导航.json', encoding='utf8'))
    this_h, fade = this['heights']['N9-看板-整页'], this['fade']
    scr = lambda h: f'{h / H:.2f}'

    def cq(t):
        out, open_ = '', True
        for ch in t:
            if ch == '"':
                out += '“' if open_ else '”'
                open_ = not open_
            else:
                out += ch
        return out

    def phone(src, label, kind='', cut=False):
        tag = {'': 'tag', 'after': 'tag is-after', 'now': 'tag is-now'}[kind]
        return f'<div><div class="{tag}"><span class="d"></span>{cq(label)}</div><div class="ph{" is-cut" if cut else ""}"><img src="{src}"></div></div>'

    def zoom(src, label, kind=''):
        tag = {'': 'tag', 'after': 'tag is-after'}[kind]
        return f'<div class="zwrap"><div class="{tag}"><span class="d"></span>{cq(label)}</div><div class="zoom" style="background-image: url({src})"></div></div>'

    def notes(items):
        return '<div class="notes">' + ''.join(f'<div class="n"><i>{k + 1}</i><div>{cq(t)}</div></div>' for k, t in enumerate(items)) + '</div>'

    def lis(items):
        return ''.join(f'<div class="li">{cq(t)}</div>' for t in items)

    def marks(items):
        # 对着图上琥珀色记号说的几句：编号也用琥珀色
        return '<div class="notes">' + ''.join(f'<div class="n is-mark"><i>{k + 1}</i><div>{cq(t)}</div></div>' for k, t in enumerate(items)) + '</div>'

    def board(title, summary, body, n, total):
        return f'<div class="bd"><div class="kicker">{KICK} · {n} / {total}</div><h1>{cq(title)}</h1><div class="sum">{cq(summary)}</div>{body}</div>'

    B = []
    B.append(('1-工作台和看板', '工作台和看板',
              '同一个应用，两种首页：店员进来是<b>工作台</b>，老板进来是<b>看板</b>。底下那一条所有人一样，<b>最多三个</b>。',
              '<div class="pair">' + phone(bf('S0'), '现在 · 店员版') + phone(bf('B0'), '现在 · 老板版') + '</div>'
              + '<div class="pair">' + phone(af('N2-工作台-第一屏'), '改后 · 店员的工作台', 'after') + phone(af('N0-看板-第一屏'), '改后 · 老板的看板', 'after') + '</div>'
              + notes(['底下所有人一样：首页、桌台、存酒。没开存酒的店是两个，不会再多',
                       '首页叫开：店员的还叫"工作台"，放要干的活；老板的叫"看板"，放店里的钱和账。大标题、底下第一格的名字和图标都跟着换',
                       '记账、业绩不占底下的位置了，从看板点进去（第 3 张）。以后再加功能也一样：首页多一行，底下不变',
                       '导航后面垫了一层渐隐：上面不压字，下面不露字（第 2 张）',
                       '工作台里面的东西一样没动。看板里面照上一版稿子（钱、待办、小结、其余一列），多一行"业绩"'])
              + '<div class="strip-note">“现在”两张是模拟器里的真截图。“改后”的工作台是在真截图上只改了底下那一条；看板是用应用自己的样式拼出来的图，还没做成能点的。</div>'))

    B.append(('2-底下那一条', '底下那一条',
              '个数从两个到五个不等，变成<b>最多三个</b>；内容到它跟前就淡掉。导航自己的样子没动。',
              '<div class="h2">店员</div>' + zoom(bf('S0'), '现在') + zoom(af('N2-工作台-第一屏'), '改后', 'after')
              + '<div class="h2">老板</div>' + zoom(bf('B0'), '现在 · 五个') + zoom(af('N5-看板-划一下'), '改后 · 三个', 'after')
              + notes(['垫的是这一页自己的底色：从导航上面一小段开始淡，到导航的上沿全盖住；两边和下面不再露出内容',
                       '页面最下面多留了一点空：划到底的时候，最后一张卡片停在渐隐的上面，不会被盖住',
                       '导航的毛玻璃、圆角、阴影、选中的那一格，照原来'])
              + f'<div class="cost">代价：导航上面那一小段（屏幕高的 {round(fade / H * 100)}% 左右）原来看得清字，现在是淡的。</div>'
              + '<div class="strip-note">四张都是放大一倍的屏幕最下面一段。</div>'))

    B.append(('3-记账和业绩', '记账和业绩在哪',
              '不占底下的位置了，从看板点进去。里面跟现在一样。',
              '<div class="pair">' + phone(af('N6-看板-第一屏-记号'), '看板 · 第一屏', 'after') + phone(af('N7-看板-划到底-记号'), '看板 · 划到底', 'after') + '</div>'
              + '<div class="pair">' + phone(af('N3-记账-点进去'), '点 1 · 记账', 'after', True) + phone(af('N4-业绩-点进去'), '点 2 · 业绩', 'after', True) + '</div>'
              + marks(['钱那张卡片最下面一行：今日支出、今日结余，右边写着"记账"。点了进记账页',
                       '"业绩"这一行，写着今天谁卖得最多。点了进业绩页，排行、提成都在里面'])
              + '<div class="lis">' + lis(['点进去顶上多一个返回，底下没有导航，别的跟现在一样',
                                           '上一版稿子第 6 张"店员业绩放不放"，落在这一行上：看板上留一行，不放整张排行']) + '</div>'
              + '<div class="cost">代价：在桌台、存酒页上想看记账、业绩，要先点回看板，多点一下。“业绩”那一行在看板的第二屏，要划一下才看到。</div>'
              + '<div class="strip-note">琥珀色的框和编号是图上的记号，不是界面上的东西。下面两张是示意：顶上的返回和标题是画的，往下是这两页现在的真截图。</div>'))

    B.append(('4-代价和没动的', '代价和没动的',
              '底下清爽了，换来的是记账、业绩远了一步。列在这里，你们看值不值。',
              '<div class="h2">代价</div>'
              + notes(['在桌台、存酒页上想看记账、业绩：先点回看板，多点一下',
                       '"业绩"那一行在看板的第二屏，要划一下才看到；记账在第一屏',
                       '导航上面那一小段原来看得清字，现在是淡的',
                       f'看板比上一版稿子多一行、底下多留了一点空：从头到尾 {scr(this_h)} 屏（上一版 {scr(first_h)} 屏，现在的工作台 {scr(now_h)} 屏）'])
              + '<div class="h2">没动的</div><div class="sum" style="margin-top: 10px">黑银的样子、导航悬浮的样子、每个数怎么算、谁能看什么；工作台、桌台、存酒三页里面的东西；平板横屏。</div>'
              + '<div class="h2">跟上一版八张图对不上的，以这一版为准</div>'
              + lis(['大标题"工作台"改叫"看板"', '底下五个变三个', '"其余"那一列多一行"业绩"；钱那张卡片的箭头前面写上"记账"', '第 6 张要你定的那一件，不用再定'])
              + '<div class="h2">没画的</div>'
              + lis(['只开了"看账和提成"、没开"看营业数"的岗位：他进来是工作台，记账的入口要放在工作台上',
                     '页面往下划的时候，内容从顶上的状态栏和微信胶囊底下穿过去（现在就这样）。要的话，照底下的办法也垫一层',
                     '平板横屏左边那一条导航'])
              + '<div class="h2">点头以后</div><div class="sum" style="margin-top: 10px">跟上次一样：只改手机上的排法，平板照原来；改完在模拟器里走一遍、截图给你看，再问要不要传到体验版。</div>'))

    total = len(B)
    head = lambda extra='': '<!doctype html><html><head><meta charset="utf-8"><style>' + boards.CSS + CSS_MORE + extra + '</style></head>'
    measure = '<script>addEventListener("load", () => { document.title = "H=" + Math.ceil(document.querySelector(".bd").getBoundingClientRect().height) })</script>'
    heights = []
    for k, (name, title, summary, body) in enumerate(B):
        one = board(title, summary, body, k + 1, total)
        html = f'{BSRC}/{PRE}{name}.html'
        open(html, 'w', encoding='utf8').write(head() + '<body>' + one + measure + '</body></html>')
        r = subprocess.run([b.CHROME, '--headless=new', '--disable-gpu', '--hide-scrollbars', '--window-size=900,1200', '--virtual-time-budget=3000', '--allow-file-access-from-files', '--dump-dom', b.url(html)], capture_output=True, text=True)
        m = re.search(r'<title>H=(\d+)</title>', r.stdout)
        if not m:
            raise SystemExit('量不到高度：' + name + ' ' + r.stderr[-300:])
        h = int(m.group(1))
        heights.append(h)
        b.shot(html, f'{BOARD}/{PRE}{name}.png', 900, h)
        print('出图', PRE + name, h)
    pages = ''.join(f'@page p{k} {{ size: 900px {h}px; margin: 0; }} .pdf .bd.p{k} {{ page: p{k}; height: {h}px; }}\n' for k, h in enumerate(heights))
    all_html = ''.join(board(title, summary, body, k + 1, total).replace('<div class="bd">', f'<div class="bd p{k}">', 1) for k, (name, title, summary, body) in enumerate(B))
    html = f'{BSRC}/{PRE}全部.html'
    open(html, 'w', encoding='utf8').write(head(pages) + '<body class="pdf">' + all_html + '</body></html>')
    pdf = f'{BOARD}/{PDF_NAME}'
    if os.path.exists(pdf):
        os.remove(pdf)
    r = subprocess.run([b.CHROME, '--headless=new', '--disable-gpu', '--no-pdf-header-footer', '--virtual-time-budget=4000', '--allow-file-access-from-files', f'--print-to-pdf={pdf}', b.url(html)], capture_output=True, text=True)
    print('PDF', '出了' if os.path.exists(pdf) else '没出来：' + r.stderr[-300:])
