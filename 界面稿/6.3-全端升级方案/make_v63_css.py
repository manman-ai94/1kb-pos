# -*- coding: utf-8 -*-
# 6.3 的样式只从母本里来：把 1kb_v63_studio.html 里的三段样式转成小程序认的一份 代码/app/src/styles/k63.css，
# 不动 6.2 的 tw62.css（那份由 界面稿/6.2-终极重画/工具/make_tw.py 生成）。两份里都有的规则，k63.css 里不重复出。
#
#   python3 make_v63_css.py            生成 k63.css
#   python3 make_v63_css.py --check    门禁：v62/ 里的页面有没有用到两份样式里都没有的类、内嵌 svg、<Transition>、漏写 virtualHost。
#                                      有就列出来、退出码 1。现在 6.2 页面里本来就有的那些"没有样式的类"记在旁边的 k63-基线.txt 里，不算
#   python3 make_v63_css.py --baseline 把现在的情况记成基线（只在确认这些都不是毛病以后跑）
#
# 类名的换法跟 make_tw.py、vite.config.ts 的 tw62Classes 是同一条：[ ] / . # % : ( ) ! , + * ' " 换成下划线。
import io, os, re, sys

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, '1kb_v63_studio.html')
APP = '/Users/man/酒吧收银系统/代码/app/src/'
OUT = APP + 'styles/k63.css'
TW62 = APP + 'styles/tw62.css'
BASE = os.path.join(HERE, 'k63-基线.txt')
TAGS = ['view', 'text', 'input', 'textarea', 'scroll-view', 'image']

def safe(cls): return re.sub(r'[\[\]/.#%:()!,+*\'"]', '_', cls)

def split_rules(text):
    out, depth, cur = [], 0, ''
    for ch in text:
        cur += ch
        if ch == '{': depth += 1
        elif ch == '}':
            depth -= 1
            if depth == 0: out.append(cur.strip()); cur = ''
    return out

def conv_selector(sel):
    return re.sub(r'\.((?:\\.|[\w-])+)', lambda m: '.' + safe(re.sub(r'\\(.)', r'\1', m.group(1))), sel)

def px(text): return re.sub(r'(-?[\d.]+)rem\b', lambda m: ('%g' % (float(m.group(1)) * 16)) + 'px', text)

def conv_rule(rule, root_vars):
    rule = re.sub(r'/\*.*?\*/', '', rule, flags=re.S).strip()
    if not rule: return ''
    if rule.startswith('@font-face'): return ''          # Outfit 字体 App.vue 里已经有了
    if rule.startswith('@keyframes') or rule.startswith('@-webkit-keyframes'): return rule
    if rule.startswith('@media'):
        head, body = rule.split('{', 1)
        inner = ''.join(filter(None, (conv_rule(r, root_vars) for r in split_rules(body[:-1]))))
        return (head.strip() + '{' + inner + '}') if inner else ''
    if rule.startswith('@'): return ''
    sel, body = rule.split('{', 1)
    sel, body = sel.strip(), body[:-1].strip()
    if sel in (':root', 'html', 'body') or sel.startswith((':root', '*', 'html', 'body', '::')):
        if sel.startswith(':root'): root_vars.append(body)
        return ''
    # 母本按机型分档的规则写成 .phone-frame.dev-narrow / .dev-compact / .dev-tall ……：小程序里"手机框"就是 Shell.vue 里那一层，
    # 档位的类挂在它身上，所以把 .phone-frame.dev-xxx 换成 .dev-xxx；光是 .phone-frame 自己的规则（母本预览用的外框）不要
    sel = re.sub(r'\.phone-frame(?=\.dev-)', '', sel)
    if '::-webkit-scrollbar' in sel or '.phone-frame' in sel: return ''
    # 只要一条条的类：Tailwind 开头那段给标签清零的（h1、a、button、[type=...] 这些）小程序不认，不要
    if any(not x.strip().startswith('.') for x in sel.split(',')): return ''
    if ':not([hidden])' in sel:
        # space-y / space-x / divide-y：小程序不认这个选择器，换成"前面还有兄弟的那些孩子"
        base = '.v62 ' + conv_selector(sel.split('>')[0].strip())
        body = re.sub(r'--tw-(space|divide)-[xy]-reverse:\s*0;?', '', body)
        mt = re.search(r'margin-top:\s*calc\(([\d.]+rem)', body); ml = re.search(r'margin-left:\s*calc\(([\d.]+rem)', body)
        pairs = ', '.join('%s > %s + %s' % (base, x, y) for x in TAGS for y in TAGS)
        if mt: return '%s{margin-top:%s}' % (pairs, px(mt.group(1)))
        if ml: return '%s{margin-left:%s}' % (pairs, px(ml.group(1)))
        return '%s{%s}' % (pairs, px(body)) if body else ''
    if re.search(r'border(-(top|bottom|left|right))?-width', body) and 'border-style' not in body:
        body = 'border-style:solid;' + body
    sel2 = ', '.join('.v62 ' + x.strip() for x in conv_selector(sel).split(','))
    return px(sel2 + '{' + body + '}')

def classes_in_css(text):
    return set(re.findall(r'\.(-?[A-Za-z_][\w-]*)', re.sub(r'\{[^{}]*\}', '{}', text)))

def classes_in_page(html):
    # 母本 <script> 里拼页面的那些 class="..."：${...} 外面的词全要；${...} 里面只要引号里像 Tailwind 类的词（带 - 或 [ 的）
    m = re.search(r'<script>(.*)</script>', html, re.S)
    js, words = (m.group(1) if m else ''), set()
    for v in re.findall(r'class="((?:[^"$]|\$\{[^}]*\}|\$)*)"', js):
        for q in re.findall(r'\$\{([^}]*)\}', v):
            for s in re.findall(r"'([^']*)'", q):
                words.update(w for w in s.split() if ('-' in w or '[' in w))
        words.update(re.sub(r'\$\{[^}]*\}', ' ', v).split())
    return set(w for w in words if re.match(r'^-?[a-z][\w\-\[\]#/.%:!]*$', w) and not w.endswith(('-', ':')))

# 真机调校：母本的数在真手机（三星 S25 的 AMOLED 屏）上红雾看不出来、看板一屏装不下前三名。
# 老板和 Gemini 2026-12-11 定的数写在这里，排在母本规则后面盖住它们；重新生成不会丢。要改只改这一段。
TUNING = '''
/* ---- 真机调校（盖住上面母本的数；在 make_v63_css.py 的 TUNING 里改） ---- */
/* 0.6.2 调的红雾、卡片透明度、看板收紧，0.6.4 的母本已经自己带上了，这里不再重复（重复了反而会盖住母本按机型分档的数） */
/* 0.6.4 矮屏（iPhone SE 667 高）：母本给脉搏卡的最小高度（182）比它里面的东西还矮，卡被压扁、最下面那行字让底卡盖住。
   改成不许压到内容以下（flex-basis 按内容、不收缩），有富余照样伸展；矮屏放不下就整页滚 */
.v62 .k63-pulse-card{flex: 1 0 auto;}
/* 0.6.4 长屏（高 850 以上，iPhone Pro Max 932）：母本给脉搏卡封顶 265，再长的屏在它和底卡之间会空出一截。长屏把封顶放到 340 */
.v62 .dev-tall .k63-pulse-card{max-height: 340px;}
/* 0.6.6（Gemini 验收）：母本的 dev-narrow 把登录页上下内边距也一起收了，窄而不矮的屏（安卓 361×804）按钮会沉到底。窄屏只收左右；又窄又矮的（SE）照母本不变 */
.v62 .dev-narrow .k63-lg-wrap{padding-top: 0; padding-bottom: 62px;}
.v62 .dev-narrow.dev-compact .k63-lg-wrap{padding-top: 0; padding-bottom: 14px;}
/* 0.6.4 全面屏底部安全区：底部导航、底部抽屉、自带按钮栏的面板，底下最少留 12，再让出 Home 横条 / 手势条 */
/* 安全区有两个来源，取大的：env(safe-area-inset-bottom)，和 Shell.vue 用 getWindowInfo().safeArea 量出来的 --safe-b
   （有的安卓手势条机型 env() 回 0、量出来的才对；--safe-b 最少是 12） */
.v62 .k64-nav-pad{padding-bottom: max(var(--safe-b, 12px), env(safe-area-inset-bottom));}
.v62 .k64-safe-b{padding-bottom: max(16px, calc(var(--safe-b, 12px) + 6px), calc(env(safe-area-inset-bottom) + 6px));}
/* 底部抽屉：留白写在抽屉自己身上的（sheet-up.pb-7 / pb-6），和外层是 scroll-view、留白写在里面那一层的（k64-sheet-pad：开台、风控、跨桌赠酒） */
.v62 .sheet-up.pb-7, .v62 .sheet-up.pb-6, .v62 .k64-sheet-pad{padding-bottom: max(28px, calc(var(--safe-b, 12px) + 14px), calc(env(safe-area-inset-bottom) + 14px));}
/* 数字字体：Outfit 里只有数字、字母和几个符号，别的字（中文）落到后面的系统字体 */
.v62 .font-mono-num, .v62 .font-display{font-family: "Outfit", -apple-system, BlinkMacSystemFont, "PingFang SC", "HarmonyOS Sans SC", "MiSans", "Noto Sans SC", "Microsoft YaHei", sans-serif;}
/* 2026-12-13 老板看板 5 渠道小圆点与光谱条配色定调：微信绯烟红 / 支付宝冰川蓝 / 现金铂金银 / 团购暮光紫 / 会员消费琥珀金 */
.v62 .k63-ch-seg-wx{background: linear-gradient(90deg, rgba(196, 37, 61, 0.78), #FF4D6D);}
.v62 .k63-ch-seg-ali{background: #5C9BFF;}
.v62 .k63-ch-seg-cash{background: #CFD6E6;}
.v62 .k63-ch-seg-grp{background: #B088FF;}
.v62 .k63-ch-seg-card{background: #E8A85A;}
.v62 .k63-ch-dot-wx{background: #FF4D6D; box-shadow: 0 0 7px rgba(255, 77, 109, 0.8);}
.v62 .k63-ch-dot-ali{background: #5C9BFF; box-shadow: 0 0 7px rgba(92, 155, 255, 0.78);}
.v62 .k63-ch-dot-cash{background: #CFD6E6; box-shadow: 0 0 5px rgba(207, 214, 230, 0.55);}
.v62 .k63-ch-dot-grp{background: #B088FF; box-shadow: 0 0 6px rgba(176, 136, 255, 0.65);}
.v62 .k63-ch-dot-card{background: #E8A85A; box-shadow: 0 0 6px rgba(232, 168, 90, 0.65);}
.v62 .k63-ch-fill-wx{background: linear-gradient(90deg, rgba(196, 37, 61, 0.58) 0%, #FF4D6D 100%); box-shadow: 0 0 8px rgba(255, 77, 109, 0.45);}
.v62 .k63-ch-fill-ali{background: linear-gradient(90deg, rgba(92, 155, 255, 0.52) 0%, #8CB8FF 100%); box-shadow: 0 0 8px rgba(92, 155, 255, 0.42);}
/* 2026-12-13 桌台第二排：全部 + 6 态（彻底去绿，团购用烟熏玫粉），393px 一屏全露 */
.v62 .k63-status-row{margin: 0 12px; padding: 8px 0 9px; justify-content: space-between; gap: 2px; overflow-x: auto;}
.v62 .k63-dot-btn{gap: 2.5px; padding: 3px 4.5px; font-size: 10.5px;}
.v62 .k63-dot-btn-on{background: rgba(255, 255, 255, 0.12); color: #FFFFFF; font-weight: 500;}
.v62 .dev-narrow .k63-status-row{margin: 0 10px; justify-content: flex-start; gap: 2px;}
.v62 .dev-narrow .k63-dot-btn{font-size: 10px; padding: 3px 4px; gap: 2px;}
.v62 .k63-dot-rose{background: #EC5CC2; box-shadow: 0 0 7px rgba(236, 92, 194, 0.78);}
.v62 .k63-tbl-group{background: linear-gradient(165deg, rgba(232, 86, 188, 0.28) 0%, rgba(24, 11, 22, 0.97) 74%);
    border: 0.5px solid rgba(242, 118, 206, 0.52);
    box-shadow: inset 0 2.5px 0 #F06ECA, 0 8px 20px rgba(224, 72, 180, 0.16);}
/* 2026-12-13 桌台页「方向 ① 精奢账本 · 瑞士私行左右对位 + 经典暗玻璃全卡色彩区分」（彻底零绿色） */
.v62 .k63-tbl-grid{padding: 12px 14px 18px; gap: 9px;}
.v62 .k63-tbl-card{height: 176px; padding: 10px 10px 11px; border-radius: 16px;}
.v62 .k63-d3-top{display: flex; flex-direction: column; gap: 2px; width: 100%;}
.v62 .k63-d3-head{display: flex; align-items: center; justify-content: space-between; gap: 4px; width: 100%;}
.v62 .k63-d3-sub{display: flex; align-items: center; justify-content: space-between; gap: 4px; width: 100%; min-height: 12px;}
.v62 .k63-d3-time{font-size: 9px; letter-spacing: 0.03em; color: rgba(212, 220, 236, 0.52); line-height: 1.2; white-space: nowrap; flex-shrink: 0;}
.v62 .k63-d3-tags{display: inline-flex; align-items: center; gap: 3px; flex-shrink: 0;}
.v62 .k63-d1-stamp{font-size: 8px; line-height: 1; padding: 2px 4px; border-radius: 3px; border: 0.5px solid rgba(229, 235, 247, 0.28); color: rgba(235, 240, 250, 0.86); letter-spacing: 0.02em; white-space: nowrap;}
.v62 .k63-d1-stamp-wine{border-color: rgba(244, 198, 114, 0.55); color: #F6D89B; background: rgba(244, 198, 114, 0.08);}
.v62 .k63-d3-member{font-size: 10px; line-height: 1.25; color: rgba(228, 234, 246, 0.72); white-space: nowrap; overflow: hidden; text-overflow: ellipsis;}
.v62 .k63-d3-id{font-size: 16px; font-weight: 600; color: #FFFFFF; letter-spacing: -0.01em; line-height: 1.1;}
.v62 .k63-d3-id-dim{color: #A6B0C4; font-weight: 500;}
.v62 .k63-d3-dur{font-size: 9px; letter-spacing: 0.03em; color: rgba(212, 220, 236, 0.52); white-space: nowrap; flex-shrink: 0;}
.v62 .k63-d3-dur-res{font-size: 9.5px; color: #D7C2FF;}
.v62 .k63-d3-body{display: flex; flex-direction: column; width: 100%; margin-top: auto; margin-bottom: 8px;}
.v62 .k63-d1-amt{display: flex; align-items: baseline; gap: 2px; color: #FFFFFF; line-height: 1;}
.v62 .k63-d1-cur{font-size: 11px; font-weight: 400; color: rgba(220, 227, 242, 0.58); flex-shrink: 0;}
.v62 .k63-d1-val{font-size: 20px; font-weight: 500; letter-spacing: -0.025em; color: #FFFFFF;}
.v62 .k63-d1-ledger{margin-top: 6px; padding-top: 5px; border-top: 0.5px solid rgba(255, 255, 255, 0.1); display: flex; flex-direction: column; gap: 2.5px; width: 100%;}
.v62 .k63-d1-row{display: flex; align-items: baseline; justify-content: space-between; gap: 4px; font-size: 9.5px; line-height: 1.2; width: 100%;}
.v62 .k63-d1-k{font-size: 9px; color: rgba(186, 196, 218, 0.52); flex-shrink: 0;}
.v62 .k63-d1-v{color: rgba(236, 241, 250, 0.9); text-align: right; white-space: nowrap; overflow: hidden; text-overflow: ellipsis;}
.v62 .k63-d1-v-soft{color: rgba(218, 226, 242, 0.78);}
.v62 .k63-d1-v-post{color: #B8D4FF;}
.v62 .k63-d1-empty-min{font-size: 9.5px; color: rgba(184, 194, 216, 0.56);}
.v62 .k63-d3-res-name{font-size: 14.5px; font-weight: 500; color: #F4F6FA; line-height: 1.2;}
.v62 .k63-d3-cue{font-size: 9.5px; line-height: 1.25; color: rgba(214, 194, 255, 0.78); margin-top: 3px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis;}
.v62 .k63-d3-cue-res{color: #C9B2FF;}
.v62 .k63-d3-foot{display: flex; align-items: center; justify-content: space-between; gap: 4px; width: 100%; font-size: 10px; color: #8A92A6;}
.v62 .k63-d3-who{display: inline-flex; align-items: center; gap: 4px; color: #DCE2EE; min-width: 0; overflow: hidden;}
.v62 .k63-tbl-walkin{color: #A6AEBF;}
.v62 .k63-d3-dot{width: 5px; height: 5px; border-radius: 50%; flex-shrink: 0;}
.v62 .k63-d3-dot-blue{background: #5C9BFF;}
.v62 .k63-d3-dot-amber{background: #F0B44C;}
.v62 .k63-d3-dot-rose{background: #F06ECA;}
.v62 .k63-d3-dot-red{background: #FF4D6D;}
.v62 .k63-d3-dot-purple{background: #B088FF;}
.v62 .k63-d3-guests{color: #9DA5B8; white-space: nowrap; flex-shrink: 0;}
.v62 .k63-min-abs{position: absolute; left: 10px; right: 10px; bottom: 5px; width: auto; margin-top: 0; height: 2px; background: rgba(255, 255, 255, 0.1);}
.v62 .k63-min-fill{height: 100%; border-radius: 99px;}
.v62 .k63-min-blue{background: #7AAEFF;}
.v62 .k63-min-rose{background: #F28AD4;}
.v62 .k63-min-red{background: #FF6B86;}
'''

# 母本里只给脚本找元素用的记号类（没有样式，母本拿它们 querySelectorAll）：小程序模板里不写它们，这里也不出
MARKERS = {'sm-ar-btn', 'sm-cat-btn'}

def tailwind_rule(w):
    """母本漏编的 Tailwind 工具类，按 Tailwind 的标准写法出样式；不认识的回空"""
    m = re.match(r'^grid-cols-(\d+)$', w)
    if m: return 'grid-template-columns:repeat(%s, minmax(0, 1fr))' % m.group(1)
    m = re.match(r'^text-\[(\d+(?:\.\d+)?)px\]$', w)
    if m: return 'font-size:%spx' % m.group(1)
    m = re.match(r'^text-\[(#[0-9A-Fa-f]{3,8})\]$', w)
    if m: return 'color:%s' % m.group(1)
    m = re.match(r'^bg-black/(\d+)$', w)
    if m: return 'background-color:rgb(0 0 0 / %s)' % (int(m.group(1)) / 100.0)
    m = re.match(r'^p([xytblr]?)-\[(\d+(?:\.\d+)?)px\]$', w)
    if m:
        sides = {'': ['padding'], 'x': ['padding-left', 'padding-right'], 'y': ['padding-top', 'padding-bottom'], 't': ['padding-top'], 'b': ['padding-bottom'], 'l': ['padding-left'], 'r': ['padding-right']}[m.group(1)]
        return ';'.join('%s:%spx' % (k, m.group(2)) for k in sides)
    m = re.match(r'^p([xytblr]?)-(\d+(?:\.\d+)?)$', w)
    if m:
        v = '%gpx' % (float(m.group(2)) * 4)
        sides = {'': ['padding'], 'x': ['padding-left', 'padding-right'], 'y': ['padding-top', 'padding-bottom'], 't': ['padding-top'], 'b': ['padding-bottom'], 'l': ['padding-left'], 'r': ['padding-right']}[m.group(1)]
        return ';'.join('%s:%s' % (k, v) for k in sides)
    if w == 'tracking-tight': return 'letter-spacing:-0.025em'
    m = re.match(r'^min-w-\[(\d+(?:\.\d+)?)px\]$', w)
    if m: return 'min-width:%spx' % m.group(1)
    return ''

def build():
    html = io.open(SRC, encoding='utf-8').read()
    have = io.open(TW62, encoding='utf-8').read()
    norm = lambda r: re.sub(r';\}', '}', re.sub(r'\s+', '', r))   # 空白、末尾分号不算差别
    have_rules = set(norm(r) for r in split_rules(re.sub(r'/\*.*?\*/', '', have, flags=re.S)))
    root_vars, out, n_in = [], [], 0
    for bid in ['tw-local-inline', 'app-custom-style', 'v63-styles']:
        m = re.search(r'<style id="%s">(.*?)</style>' % bid, html, re.S)
        if not m: print('母本里没有这一段样式：', bid); continue
        part = []
        for r in split_rules(m.group(1)):
            n_in += 1
            c = conv_rule(r, root_vars)
            if not c or norm(c) in have_rules: continue
            part.append(c)
        if part: out.append('/* ---- 来自 %s ---- */\n' % bid + '\n'.join(part))
    # 母本的页面里写了、可母本自己三段样式里一条规则都没有的类（比如 grid-cols-4、text-[16px]、bg-black/82、py-12）：
    # 母本的本地 Tailwind 那一段漏编了它们。0.6.0 照母本出成空规则，结果续期四个按钮竖着排；
    # Gemini 0.6.1 定的：一律按 Tailwind 的标准写法补成真的样式，不许出空规则；补不出来的直接报错，不生成。
    made = classes_in_css(have + '\n'.join(out))
    # hover: 开头的是鼠标悬停才有的样子，手机上没有悬停，模板里不写这些类，这里也不出
    missing = sorted(w for w in classes_in_page(html) if safe(w) not in made and not w.startswith('hover:'))
    fill, bad = [], []
    for w in missing:
        body = tailwind_rule(w)
        if body: fill.append('.v62 .%s{%s}' % (safe(w), body))
        elif any(c.startswith(safe(w)) and c != safe(w) for c in made): pass   # 拼类名时的前半截（k63-ratio-s 后面接 1、2），不是一个类
        elif w in MARKERS: pass
        else: bad.append(w)
    if bad:
        print('这些类母本用了、样式里没有、也不会按 Tailwind 补：', ' '.join(bad)); sys.exit(1)
    if fill: out.append('/* ---- 母本页面里用了、母本本地 Tailwind 漏编的类：按 Tailwind 的标准写法补上 ---- */\n' + '\n'.join(fill))
    out.append(TUNING.strip())
    vars_ = ';'.join(x.strip().rstrip(';') for x in root_vars if x.strip())
    vars_ = ';\n  '.join(v.strip() for v in re.sub(r'/\*.*?\*/', '', vars_, flags=re.S).split(';') if v.strip().startswith('--k63'))
    head = '''/*
 * 6.3 的样式：从母本 界面稿/6.3-全端升级方案/1kb_v63_studio.html 自动取出来的，不要手改。
 * 重新生成：python3 界面稿/6.3-全端升级方案/make_v63_css.py
 * 只放 tw62.css 里没有的规则；类名里的特殊字符照 tw62 的换法换成了下划线。
 */
page, .v62 {
  %s;
}
''' % vars_
    io.open(OUT, 'w', encoding='utf-8').write(head + '\n' + '\n\n'.join(out) + '\n')
    print('写好了', OUT, '：母本里', n_in, '条规则，去掉已有的和小程序不认的，留下', sum(len(o.split('\n')) - 1 for o in out), '条')

def scan():
    css = io.open(TW62, encoding='utf-8').read() + (io.open(OUT, encoding='utf-8').read() if os.path.exists(OUT) else '') + io.open(APP + 'App.vue', encoding='utf-8').read()
    known = classes_in_css(css)
    problems = []
    linked = 'styles/k63.css' in io.open(APP + 'App.vue', encoding='utf-8').read()
    used_k63 = False
    for dp, _, fs in os.walk(APP + 'v62'):
        for f in sorted(fs):
            if not f.endswith('.vue'): continue
            p = os.path.join(dp, f); rel = os.path.relpath(p, APP)
            s = io.open(p, encoding='utf-8').read()
            i, j = s.find('<template>'), s.rfind('</template>')
            tpl = s[i:j] if i >= 0 else ''
            if re.search(r'<svg[\s>]', tpl): problems.append('%s｜内嵌了 svg（小程序不认）' % rel)
            if re.search(r'<Transition[\s>]|<transition[\s>]', tpl): problems.append('%s｜用了 Transition（小程序不认）' % rel)
            if 'virtualHost: true' not in s: problems.append('%s｜没写 virtualHost: true' % rel)
            words = set()
            for v in re.findall(r'\sclass="([^"]*)"', tpl): words.update(v.split())
            for v in re.findall(r'\s:class="([^"]*)"', tpl):
                for q in re.findall(r"'([^']*)'", v): words.update(q.split())
            local = classes_in_css(s[j:]) if j >= 0 else set()
            used_k63 = used_k63 or any(w.startswith('k63-') for w in words)
            for w in sorted(words):
                if safe(w) not in known and w not in local: problems.append('%s｜类 %s 在样式里找不到' % (rel, w))
    if used_k63 and not linked: problems.append('App.vue｜页面里用了 k63- 的类，可 App.vue 还没引入 styles/k63.css')
    return problems

if __name__ == '__main__':
    if '--baseline' in sys.argv:
        ps = scan(); io.open(BASE, 'w', encoding='utf-8').write('\n'.join(ps) + '\n'); print('基线记了', len(ps), '条')
    elif '--check' in sys.argv:
        base = set(io.open(BASE, encoding='utf-8').read().split('\n')) if os.path.exists(BASE) else set()
        new = [p for p in scan() if p not in base]
        # 生成出来的样式里不许有空规则（类名在、样式是空的，页面上等于没写）
        new += ['k63.css｜空规则 ' + x for x in re.findall(r'[^{}\n]+\{\s*\}', io.open(OUT, encoding='utf-8').read())]
        for p in new: print('不过：', p)
        print('门禁：新冒出来的问题 %d 条（基线里原有的 %d 条不算）' % (len(new), len(base) - 1 if base else 0))
        sys.exit(1 if new else 0)
    else:
        build()
