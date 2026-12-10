# 功能梳理的对照图和一份 PDF。由 ia.py 调用（python3 build.py ia 或 ia-boards）。
# 第 3 张"别人怎么分"上写的每一家，出处都在 research_notes/收银系统导航与功能分组/ 和 reports/收银系统导航与功能分组.md；
# 那几条底下的名字照它们自己界面上的原文写，没查到的不写。
import os, re, subprocess
import boards, nav_boards, ia

CSS_MORE = nav_boards.CSS_MORE + '''
/* 底下那一条的示意：只写名字，不画图标。亮着的那一格是进来落在哪 */
.bars { margin-top: 22px; }
.bar { display: flex; align-items: center; gap: 18px; padding: 13px 0; }
.bar + .bar { border-top: 1px solid rgba(255, 255, 255, 0.07); }
.bar-l { flex: none; width: 196px; font-size: 25px; line-height: 33px; color: #d9d9de; }
.bar-l small { display: block; font-size: 20px; line-height: 27px; color: #85858c; }
.bar-p { display: inline-flex; gap: 4px; padding: 6px; border-radius: 34px; background: rgba(38, 38, 42, 0.86); border: 1px solid rgba(255, 255, 255, 0.12); }
.bar-p span { padding: 0 17px; height: 50px; line-height: 50px; border-radius: 25px; font-size: 23px; color: #85858c; white-space: nowrap; }
.bar-p span.on { background: rgba(255, 255, 255, 0.12); color: #fff; font-weight: 600; }
.bar-p span.hot { color: #f2b544; }
.bars.is-wide .bar { display: block; padding: 16px 0 18px; }
.bars.is-wide .bar-l { width: auto; margin-bottom: 10px; display: flex; align-items: baseline; gap: 12px; }
.bars.is-wide .bar-l small { display: inline; }
.bar-n { margin-top: 9px; font-size: 22px; line-height: 32px; color: #85858c; }
/* 别人家的那一条：上面一行是中文意思，下面一行小字是它们界面上的原文 */
.bar-p.is-2 { border-radius: 32px; }
.bar-p.is-2 span { height: auto; padding: 8px 17px 9px; border-radius: 26px; text-align: center; font-size: 24px; line-height: 31px; color: #d9d9de; }
.bar-p.is-2 span em { display: block; font-style: normal; font-size: 17px; line-height: 22px; font-weight: 400; color: #85858c; }
.bar-p.is-2 span.on { color: #fff; }
.bar-p.is-2 span.on em { color: #b9b9c0; }
.bar-t { font-size: 25px; line-height: 37px; color: #b9b9c0; }
.bars.is-wide .bar-l b { font-weight: 600; color: #f3f3f5; }
/* 每个功能放哪：一组一张卡片，标题是以后放的地方，一行一样功能，右边写它现在在哪 */
.map { margin-top: 20px; border-radius: 24px; overflow: hidden; border: 1px solid rgba(255, 255, 255, 0.09); background: linear-gradient(180deg, #1e1e21 0%, #151517 100%); }
.map-h { padding: 18px 24px 14px; display: flex; align-items: baseline; gap: 14px; }
.map-h b { font: 600 32px/42px 'Songti SC', 'STSong', serif; letter-spacing: 0.04em; color: #fff; }
.map-h span { font-size: 22px; color: #85858c; }
.map-r { display: flex; gap: 18px; padding: 13px 24px; border-top: 1px solid rgba(255, 255, 255, 0.07); font-size: 26px; line-height: 37px; }
.map-r .f { flex: 1; min-width: 0; color: #f3f3f5; }
.map-r .w { flex: none; max-width: 310px; text-align: right; color: #85858c; font-size: 23px; white-space: nowrap; }
.map-r.is-moved .w { color: #f2b544; }
.map-key { margin-top: 18px; font-size: 23px; line-height: 34px; color: #85858c; }
.map-key i { font-style: normal; color: #f2b544; }
.pair.is-3 .tag { margin-bottom: 10px; }
.h2 small { font: 400 23px/32px -apple-system, 'PingFang SC', sans-serif; letter-spacing: 0; color: #85858c; margin-left: 12px; }
'''

KICK = '1Kb · 功能梳理 · 2026-12-08'
PDF_NAME = '1Kb-功能梳理.pdf'
PRE = '梳理-'


def run(b):
    BEFORE, AFTER, BOARD, BSRC = b.BEFORE, b.AFTER, b.BOARD, b.BSRC
    os.makedirs(BSRC, exist_ok=True)
    af = lambda n: b.url(f'{AFTER}/{n}.png')
    L = ia.LAST[0]
    G = ia.GROUPS

    def cq(t):
        out, open_ = '', True
        for ch in t:
            if ch == '"':
                out += '“' if open_ else '”'
                open_ = not open_
            else:
                out += ch
        return out

    def phone(src, label, kind='after'):
        tag = {'': 'tag', 'after': 'tag is-after', 'now': 'tag is-now'}[kind]
        return f'<div><div class="{tag}"><span class="d"></span>{cq(label)}</div><div class="ph"><img src="{src}"></div></div>'

    def notes(items):
        return '<div class="notes">' + ''.join(f'<div class="n"><i>{k + 1}</i><div>{cq(t)}</div></div>' for k, t in enumerate(items)) + '</div>'

    def lis(items):
        return ''.join(f'<div class="li">{cq(t)}</div>' for t in items)

    def bar(label, small, items, on=0, note='', hot=()):
        cells = ''.join(f'<span class="{"on" if k == on else ("hot" if k in hot else "")}">{t}</span>' for k, t in enumerate(items))
        sm = f'<small>{small}</small>' if small else ''
        nt = f'<div class="bar-n">{cq(note)}</div>' if note else ''
        return f'<div class="bar"><div class="bar-l">{label}{sm}</div><div><div class="bar-p">{cells}</div>{nt}</div></div>'

    def map_card(title, sub, rows):
        h = f'<div class="map"><div class="map-h"><b>{title}</b><span>{cq(sub)}</span></div>'
        for f, w, moved in rows:
            h += f'<div class="map-r{" is-moved" if moved else ""}"><div class="f">{cq(f)}</div><div class="w">{cq(w)}</div></div>'
        return h + '</div>'

    def board(title, summary, body, n, total):
        return f'<div class="bd"><div class="kicker">{KICK} · {n} / {total}</div><h1>{cq(title)}</h1><div class="sum">{cq(summary)}</div>{body}</div>'

    B = []

    B.append(('1-底下放哪几个', '底下放哪几个',
              f'底下只放每晚从头用到尾的：<b>桌台</b>、<b>订单</b>。别的都进<b>{L}</b>，里面分组。老板前面多一格<b>看板</b>。',
              '<div class="bars">'
              + bar('老板 · 现在', '五个', ['工作台', '桌台', '存酒', '记账', '业绩'])
              + bar('老板 · 以后', '四个', ['看板', '桌台', '订单', L])
              + bar('店员 · 现在', '三个', ['工作台', '桌台', '存酒'])
              + bar('店员 · 以后', '三个', ['桌台', '订单', L])
              + '</div>'
              + '<div class="h2">老板<small>能看营业数的人</small></div>'
              + '<div class="pair" style="margin-top: 20px">' + phone(af('G0-看板-第一屏'), '看板 · 进来落在这') + phone(af('G1-老板-桌台'), '桌台') + '</div>'
              + '<div class="pair">' + phone(af('G2-老板-订单'), '订单') + phone(af('G5-老板-最后一格'), L) + '</div>'
              + '<div class="h2">店员</div>'
              + '<div class="pair is-3" style="margin-top: 20px">' + phone(af('G3-店员-桌台'), '桌台 · 进来落在这') + phone(af('G4-店员-订单'), '订单') + phone(af('G6-店员-最后一格'), L) + '</div>'
              + notes(['底下的个数定死：店员三个，老板四个。店里开通多少功能、岗位权限怎么配，都不变（现在是两个到五个，跟着变）',
                       '两版只差一格"看板"：老板进来先看钱，店员进来就是桌台，直接干活。"工作台"这个名字不用了',
                       '"订单"就是现在的"今日订单"，从工作台上一行小字挪到底下：查单、退款、反结账都从这里进。列的是结清了的单，没结的还在桌台上',
                       f'"{L}"是现在"我的"那一页长出来的：最上面是自己的名片，下面{G[0]}、{G[1]}、{G[2]}三组，每一行右边写着现在的状态。以后加功能，只在这里多一行',
                       f'右上角的头像不要了，并进"{L}"最上面'])
              + '<div class="h2">依据<small>细的在第 3 张</small></div><div class="lis">'
              + lis(['Lightspeed 餐饮版在 iPhone 上，底下就是 桌位图、订单、设置 三个；专做小酒吧的啤啤掌柜是 桌台、酒单、经营、通知、更多',
                     '"订单"：国外读到的餐饮收银，单子的列表家家摆在最外面一层（查旧单那一半，Lightspeed 在 iPhone 上收了起来）；报表这类看数的，没有一家摆在那一层',
                     '存酒：国内看得到入口的 7 款酒吧系统，放在底下的只有微喵的两款',
                     '规范：苹果说越少越好找，谷歌说 3 到 5 个，微信小程序建议不超过 4 个'])
              + '</div>'
              + f'<div class="strip-note">桌台、订单四张是模拟器里的真截图，只换了底下那一条、去了头像，“订单”另外重画了顶上的标题。看板、{L}是用应用自己的样式拼出来的图，还没做成能点的。</div>'))

    B.append(('2-每个功能放哪', '每个功能放哪',
              '一样一样对过。<b>每一页里面的东西不动</b>，只动它放在哪。',
              map_card('桌台', '底下第一格 · 店员进来落在这', [
                  ('开台点单、加单、出品、结账收款、清台', '没动', False),
                  ('换桌、并台、撤台、退单、赠送', '没动', False),
                  ('待出品的清单（点顶上"待出品"那个数）', '原在店员工作台', True)])
              + map_card('订单', '底下第二格', [
                  ('今晚结清的单，往前能翻 7 天', '原在工作台上一行小字', True),
                  ('退款、反结账（点进那张单）', '没动', False),
                  ('退单、赠送、退款的记录', '没动', False)])
              + map_card('看板', '老板才有 · 进来落在这', [
                  ('今日实收、走势、支出和结余', '原在老板工作台', False),
                  ('待办、每日小结', '原在老板工作台', False),
                  ('收款方式；赠送、退单、退款', '原在老板工作台', False)])
              + map_card(f'{L} · {G[0]}', '每班都要碰的', [
                  ('交班：开班、交班、现金盘点、一键清台', '原在工作台最下面', True),
                  ('沽清', '原在店员工作台的按钮', True),
                  ('记一笔', '原在店员工作台的按钮', True)])
              + map_card(f'{L} · {G[1]}', '以后的会员、预订也放这', [
                  ('存酒：存、取、延期、查历史', '原在底下一格', True)])
              + map_card(f'{L} · {G[2]}', '有权限的人才看得到', [
                  ('记账', '原在底下一格', True),
                  ('业绩和提成', '原在底下一格', True),
                  ('出品统计', '原在老板工作台一行', True)])
              + map_card(f'{L} · 最上面的名片', '我自己的', [
                  ('我的业绩、提成规则', '原在店员工作台', True),
                  ('改密码、退出登录', '原在右上角的头像', True)])
              + '<div class="map-key"><i>黄字</i>是挪了位置的。点单页里的“沽清”、结账页和已结清桌上的“存酒”、记账页里的“记一笔”、看板钱那张卡片点进记账，这几条近路都留着。</div>'
              + '<div class="h2">代价</div>'
              + notes([f'存酒、记账、业绩从点一下变成点两下（{L} → 那一行）。从单上存酒的近路没动，远的是取酒；取酒多的店，可以照酒吧管家、乐点那样在桌台面板上再留一条近路，这一版先不加',
                       f'店员没有"工作台"那一页了：我的业绩从第一屏挪到"{L}"最上面；待出品的清单现在一进来就看得到，以后要在桌台页点一下才出来（桌上的红标照旧）',
                       f'这次动的比前两版大：首页、订单、{L}三处都要改，改完整套重新走查',
                       '挪入口，用熟了的人要重新找（虎斑有用户在应用商店说，更新以后取酒的入口不见了）。现在只有你和何吉在用，这时候挪代价最小'])
              + '<div class="h2">没动的</div><div class="sum" style="margin-top: 10px">每一页里面的东西、钱的规矩、谁能看什么、黑银的样子；平板横屏；电脑上的店铺后台（酒单、桌台、员工、优惠、提成规则、门店设置都还在那边）。</div>'))

    B.append(OTHERS(b, bar, notes, lis))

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


# “别人怎么分”那一张用的资料，照 research_notes/收银系统导航与功能分组/ 里的四份笔记写。
# 一条：(名字, 小字, [(中文意思, 它界面上的原文), ...] 或 None（没有底下那一条的）, 进来落在第几格（笔记里没写明的填 -1）, 下面的小字)
FOOD = [
    ('Lightspeed 餐饮版', 'iPhone', [('桌位图', 'Floor plan'), ('订单', 'Orders'), ('设置', 'Settings')], -1,
     'iPad 上导航条还有 Customers（客人）、Receipts（小票），到手机上收进了 Settings。进来先到哪一屏（点单、桌位图、订单），由经理定。它的新版导航把 Settings 换成了 More'),
    ('Square 餐饮版', 'iPad、柜台机', [('桌位图', 'Floor plans'), ('菜单', 'Menus'), ('账单', 'Checks'), ('更多', 'More')], -1,
     '这几个能在 More 里自己换。手机上用不了餐饮模式，手持点单用专用的手持机，点单从桌位图开始'),
    ('Arryved', '精酿酒馆专用 · 这一条在屏幕顶上', [('挂单', 'TAB'), ('沽清', 'INV'), ('员工', 'STAFF')], 0,
     '交班、当天报表、押金、礼品卡查询都在 STAFF 里'),
    ('Toast', '手持机', None, -1,
     '没有底下那一条。堂食的主屏是桌位图，右上四个按钮：+ New order（开单）、All checks（全部账单）、Lookup（查单）、Switch user（换人）。输完密码先到哪一屏，官方文章没写'),
]
RETAIL = [
    ('Square', '手机', [('收款', 'Checkout'), ('交易记录', 'Transactions'), ('通知', 'Notifications'), ('更多', 'More')], 0,
     '商品、顾客、报表、设置都在 More 里，商家可以自己挑几样钉到底下。这四个是从几篇官方文档拼出来的'),
    ('Shopify POS', '手机', [('主屏', 'Home'), ('订单', 'Orders'), ('商品', 'Products'), ('顾客', 'Customers'), ('更多', 'More')], 0,
     'More 里是看数（Analytics）、班次和钱箱（Register）、员工、设置，按权限出。顺序是从几篇官方更新日志拼出来的'),
    ('SumUp、Zettle、Loyverse', '', None, -1,
     'SumUp 底下查到 Checkout（收款）、Sales（销售记录）、Tools（工具）三个。Zettle、Loyverse 平时停在收款那一屏，其余从左上角的菜单进'),
]
# 国内的几家：照苹果应用商店里各家自己挂的截图读的（国内收银手机商家端.md），括号里是截图上的年份
CN = [
    ('美团管家、银豹', '老板端 · 美团是 2019 年的旧截图，银豹 2024', [('首页', ''), ('报表', ''), ('消息', ''), ('工作台', ''), ('我的', '')], 0,
     '首页看数，功能入口在“工作台”那一格。天财商龙（2025）少一格“消息”；收钱吧（2025）是 首页、工作台、消息、老板圈、我的'),
    ('啤啤掌柜', '精酿小酒吧 · 2026', [('桌台', ''), ('酒单', ''), ('经营', ''), ('通知', ''), ('更多', '')], 0,
     '干活的和看数的在同一条里。没有存酒；售罄在“酒单”里面'),
    ('微喵 · 虎斑', '酒吧 · 2024', [('首页', ''), ('订单', ''), ('业绩', ''), ('接单', ''), ('存取', '')], -1,
     '“接单”“存取”两格都是存酒：客人在小程序上自己申请存酒、取酒，店员要接单。它给小酒馆做的“呵几杯”是 首页、订单、接单、存取'),
    ('酒吧管家', '酒吧、清吧', [('台情', ''), ('记录', ''), ('我的', '')], 0,
     '存酒要先点一张桌才出来'),
    ('星秀魔方', '酒吧 · 2026', [('工作台', ''), ('我的', '')], -1,
     '工作台里分组：收银、团购券、日常服务、存取酒、会员、维客……'),
    ('店员用的那一端', '客如云点餐宝、银豹中餐手机版、歌德点单、乐点', None, -1,
     '没有底下那一条：打开就是桌台图，或者一屏大按钮'),
]
CN_NOTE = '国内这些读的是各家挂在苹果应用商店的截图，是厂商自己挑的几屏，不是全貌，有的是旧图；哪一格亮着是看第一张截图，算推断。一共看了二十几款，哗啦啦、思迅没查到。'
HOT_CN = {'微喵 · 虎斑': (3, 4)}


def OTHERS(b, bar, notes, lis):
    """第 3 张：别人怎么分（依据）"""
    def their(name, small, items, on, note):
        sm = f'<small>{small}</small>' if small else ''
        if items is None:
            return f'<div class="bar"><div class="bar-l"><b>{name}</b>{sm}</div><div class="bar-t">{note}</div></div>'
        two = any(en for zh, en in items)
        hot = HOT_CN.get(name, ())
        cell = lambda k, zh, en: f'<span class="{"on" if k == on else ("hot" if k in hot else "")}">{zh}' + (f'<em>{en}</em>' if en else '') + '</span>'
        cells = ''.join(cell(k, zh, en) for k, (zh, en) in enumerate(items))
        nt = f'<div class="bar-n">{note}</div>' if note else ''
        return f'<div class="bar"><div class="bar-l"><b>{name}</b>{sm}</div><div><div class="bar-p{" is-2" if two else ""}">{cells}</div>{nt}</div></div>'

    def group(rows):
        return '<div class="bars is-wide">' + ''.join(their(*r) for r in rows) + '</div>'

    body = ('<div class="h2">国外 · 餐饮、酒吧收银<small>店员手里那一台</small></div>' + group(FOOD)
            + '<div class="h2">国外 · 通用的手机收银<small>零售、小店用的</small></div>' + group(RETAIL)
            + '<div class="h2">国内<small>商家手机上用的那一端</small></div>' + group(CN)
            + f'<div class="strip-note">{CN_NOTE}</div>'
            + '<div class="h2">共同点</div>'
            + notes(['底下只放卖东西时来回切的地方：桌位图（或收款）、单子，加一个装其余东西的口袋。店员那一台顶层只有 2 到 4 个；国内的店员端多数连这一条都不要，打开就是桌台',
                     '"单子"摆在最外面一层：国外读到的餐饮收银，单子的列表家家都在；查旧单、重打、退款多数也从它进（Lightspeed 在 iPhone 上例外，查历史的 Receipts 收进了 Settings）。Square、Shopify、SumUp 的记录也在底下，Zettle、Loyverse 收在菜单里。国内微喵两款底下有"订单"，酒吧管家有一格"记录"（里面是什么没看到）',
                     '看数的（报表这些）在国外不占最外面一层：收进口袋，或者老板另用一个 App。国内不一样：大厂的老板端第一格就是看数的"首页"；酒吧 App 里啤啤掌柜有"经营"、零点点单有"营业"，跟干活的并排在底下',
                     '交班跟着"人"走（Toast 在"我的账户"里，Lightspeed 在打卡按钮里）。沽清是在酒水上长按，或者单独一页。退单、赠送、折扣在单子上点，靠权限管',
                     '存酒：国内看得到入口的 7 款酒吧系统，放在底下的只有微喵的两款，另外 5 款在工作台的图标里，或者点了桌以后才出来。国外读到的产品里没看到这个功能',
                     '给小店用的在往一个 App 里合（美团管家轻享版、啤啤掌柜、零点点单），按岗位权限出入口。没看到哪一家让人手动"切换成老板 / 店员"'])
            + '<div class="h2">设计规范怎么说</div><div class="lis">'
            + lis(['苹果：底下放的是"去哪儿"，不放"做什么"；越少越好找',
                   '谷歌：3 到 5 个，要同等重要、每一屏都在',
                   '微信小程序：2 到 5 个，建议不超过 4 个',
                   'NN/g（做可用性研究的机构，2016 年测的是网站）：手机上导航全收起来，用到它的人是 57%；露一部分，是 86%。4 个以内全露出来；多了就露几个、其余收起来，并在页面里留近路'])
            + '</div>'
            + '<div class="strip-note">要留意的一条：苹果不赞成拿“更多”装放不下的入口（收起来的不好找）。收银厂商用“更多”用得很普遍，办法是给收起来的功能留近路，第 2 张写了我们留哪几条。没查到的：哪种分法更好的公开数据（各家讲的都是道理，没有数）；Square、Shopify 现在手机底下完整的几项和顺序；交班在国内各家手机端放哪。每一条的出处在调研报告里。</div>')
    return ('3-别人怎么分', '别人怎么分',
            '看了国外十几款、国内二十几款收银在手机上怎么分入口（只看公开资料）。各家放得差不多：<b>干活的地方</b>两三个，加一个<b>装其余东西的口袋</b>。',
            body)
