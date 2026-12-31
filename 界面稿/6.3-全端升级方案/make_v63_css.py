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
    # 小程序真机（安卓 XWeb / iOS WKWebView）里，view 带 cursor: pointer 会在点击瞬间闪出 0.2s 蓝色高亮框
    body2 = re.sub(r'\bcursor\s*:\s*pointer\s*;?', '', body).strip()
    body = body2 if body2 else '-webkit-tap-highlight-color:rgba(0,0,0,0)'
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
/* 彻底消除小程序真机点击瞬间弹出的系统淡蓝高亮框（tap-highlight）与聚焦蓝框 */
.v62, .v62 view, .v62 text, .v62 button, .v62 scroll-view, .v62 image, .v62 canvas{-webkit-tap-highlight-color: rgba(0, 0, 0, 0); outline: none;}
/* 0.6.2 调的红雾、卡片透明度、看板收紧，0.6.4 的母本已经自己带上了，这里不再重复（重复了反而会盖住母本按机型分档的数） */
/* 0.6.4 矮屏（iPhone SE 667 高）：母本给脉搏卡的最小高度（182）比它里面的东西还矮，卡被压扁、最下面那行字让底卡盖住。
   改成不许压到内容以下（flex-basis 按内容、不收缩），有富余照样伸展；矮屏放不下就整页滚 */
.v62 .k63-pulse-card{flex: 0 0 auto;}
.v62 .dev-tall .k63-pulse-card{max-height: none;}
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
/* 1.0.1 PM-Bug#2 + Helium P2-#6 待收现金横滑小框宽度与下方 3 列桌台卡片像素对齐；小程序 scroll-x 用官方稳健 nowrap + inline-block 防第 4+ 卡裁切 */
.v62 .k63-cash-strip{margin: 8px 14px 4px; padding-bottom: 8px; border-bottom: 0.5px solid rgba(255, 255, 255, 0.06);}
.v62 .k63-cash-scroll{width: 100%; white-space: nowrap;}
.v62 .k63-cash-track{display: block; white-space: nowrap; font-size: 0;}
.v62 .k63-cash-card{display: inline-block; vertical-align: top; box-sizing: border-box; width: calc((100% - 18px) / 3); margin-right: 9px; padding: 8px 10px; border-radius: 16px; white-space: normal; font-size: 12px;}
.v62 .k63-cash-card:last-child{margin-right: 0;}
.v62 .dev-narrow .k63-cash-strip{margin: 8px 13px 4px;}
.v62 .dev-narrow .k63-cash-card{width: calc((100% - 16px) / 3); margin-right: 8px;}
.v62 .dev-narrow .k63-cash-card:last-child{margin-right: 0;}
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
.v62 .k63-d3-dot-amber{background: #F5A855;}
.v62 .k63-d3-dot-rose{background: #F06ECA;}
.v62 .k63-d3-dot-red{background: #FF4D6D;}
.v62 .k63-d3-dot-purple{background: #B088FF;}
.v62 .k63-d3-guests{color: #9DA5B8; white-space: nowrap; flex-shrink: 0;}
.v62 .k63-d3-min{font-size: 9px; white-space: nowrap; flex-shrink: 0;}
.v62 .k63-d3-min-none{color: rgba(154, 164, 186, 0.56);}
.v62 .k63-d3-min-has{color: #B8C2D8;}
.v62 .k63-d3-min-met{color: #F4F6FA; font-weight: 500;}
.v62 .k63-min-abs{position: absolute; left: 10px; right: 10px; bottom: 5px; width: auto; margin-top: 0; height: 2px; background: rgba(255, 255, 255, 0.1);}
.v62 .k63-min-fill{height: 100%; border-radius: 99px;}
.v62 .k63-min-blue{background: #7AAEFF;}
.v62 .k63-min-rose{background: #F28AD4;}
.v62 .k63-min-red{background: #FF6B86;}
/* 2026-12-13 空台开台面板（版本 ② 瑞士账本 · 0.5px 发丝线精奢表单：工号首拼下拉 + 开台类型默认营销 + 客人名字 + 左预订右开台） */
.v62 .k63-op-sheet{background: linear-gradient(180deg, #13141C 0%, #0C0D13 100%); border-top: 0.5px solid rgba(255, 255, 255, 0.14); border-radius: 28px 28px 0 0; box-shadow: 0 -16px 48px rgba(0, 0, 0, 0.65);}
.v62 .k63-op-compact{max-height: 76%;}
.v62 .k63-ord-body{min-height: 0;}
.v62 .k63-op-top-pin{padding: 8px 16px 0; flex-shrink: 0;}
.v62 .k63-op-body-scroll{flex: 1 1 auto; height: 0; min-height: 0; overflow-y: auto;}
.v62 .k63-op-body-in{padding: 0 16px 6px;}
.v62 .k63-op-foot-pin{padding: 9px 16px 14px; flex-shrink: 0; border-top: 0.5px solid rgba(255, 255, 255, 0.06); background: rgba(12, 13, 19, 0.96);}
.v62 .k63-op-grabber{width: 34px; height: 3.5px; border-radius: 99px; background: rgba(255, 255, 255, 0.16); margin: 0 auto 8px;}
.v62 .k63-op-head{display: flex; align-items: center; justify-content: space-between; gap: 10px; padding-bottom: 9px; border-bottom: 0.5px solid rgba(255, 255, 255, 0.08);}
.v62 .k63-op-head-l{display: flex; align-items: center; gap: 10px; min-width: 0;}
.v62 .k63-op-back{width: 30px; height: 30px; border-radius: 50%; background: rgba(255, 255, 255, 0.07); border: 0.5px solid rgba(255, 255, 255, 0.12); color: #E5EBF7; font-size: 16px; line-height: 1; display: flex; align-items: center; justify-content: center; flex-shrink: 0;}
.v62 .k63-op-tid{font-size: 19px; font-weight: 600; color: #FFFFFF; line-height: 1.1;}
.v62 .k63-op-sub{font-size: 10.5px; color: #8A93A8; margin-top: 2px;}
.v62 .k63-op-close{width: 28px; height: 28px; border-radius: 50%; background: rgba(255, 255, 255, 0.06); border: 0.5px solid rgba(255, 255, 255, 0.1); color: #9DA5B8; font-size: 12px; display: flex; align-items: center; justify-content: center; flex-shrink: 0;}
.v62 .k63-op-row{display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 9px 2px; border-bottom: 0.5px solid rgba(255, 255, 255, 0.07);}
.v62 .k63-op-row-col{padding: 8.5px 2px; border-bottom: 0.5px solid rgba(255, 255, 255, 0.07);}
.v62 .k63-op-row-main{display: flex; align-items: center; justify-content: space-between; gap: 10px;}
.v62 .k63-op-k{font-size: 12px; color: #8F97AB; flex-shrink: 0;}
.v62 .k63-op-link{font-size: 10px; color: #CFD6E6; text-decoration: underline; text-underline-offset: 2px;}
.v62 .k63-op-types{display: flex; align-items: center; gap: 5px;}
.v62 .k63-op-type-btn{font-size: 10.5px; padding: 4px 9px; border-radius: 99px; background: rgba(255, 255, 255, 0.05); border: 0.5px solid rgba(255, 255, 255, 0.09); color: #9DA5B8; white-space: nowrap;}
.v62 .k63-op-type-on{background: #E5EBF7; color: #0B0C10; font-weight: 600; border-color: transparent;}
.v62 .k63-op-cfg-box{margin-top: 9px; padding: 8px 10px; border-radius: 12px; background: rgba(255, 255, 255, 0.03); border: 0.5px solid rgba(255, 255, 255, 0.08);}
.v62 .k63-op-cfg-tip{font-size: 10px; color: #7C8499; margin-bottom: 5px;}
.v62 .k63-op-cfg-row{display: flex; align-items: center; justify-content: space-between; padding: 6px 2px; border-top: 0.5px solid rgba(255, 255, 255, 0.05);}
.v62 .k63-op-cfg-k{font-size: 11px; color: #B8C0D2;}
.v62 .k63-op-cfg-v{font-size: 11px; color: #F4F6FA;}
.v62 .k63-op-select{display: flex; align-items: center; gap: 6px; padding: 5px 10px; border-radius: 9px; background: rgba(255, 255, 255, 0.05); border: 0.5px solid rgba(229, 235, 247, 0.14); max-width: 215px; flex: 1; justify-content: flex-end;}
.v62 .k63-op-sico{font-size: 11px; color: #7C8499; flex-shrink: 0;}
.v62 .k63-op-sinput{flex: 1; min-width: 0; font-size: 12.5px; color: #F4F6FA; text-align: right; background: transparent; height: 22px;}
.v62 .k63-op-caret{font-size: 10px; color: #8A93A8; padding-left: 2px; flex-shrink: 0;}
.v62 .k63-op-dd{margin-top: 8px; border-radius: 12px; background: #171923; border: 0.5px solid rgba(255, 255, 255, 0.13); box-shadow: 0 12px 28px rgba(0, 0, 0, 0.55); overflow: hidden;}
.v62 .k63-op-dd-scroll{max-height: 154px; overflow-y: auto;}
.v62 .k63-op-dd-empty{padding: 12px; text-align: center; font-size: 11px; color: #6E768A;}
.v62 .k63-op-dd-item{padding: 9px 12px; display: flex; align-items: center; justify-content: space-between; font-size: 12px; color: #DCE2EE; border-bottom: 0.5px solid rgba(255, 255, 255, 0.05);}
.v62 .k63-op-dd-sel{background: rgba(196, 37, 61, 0.18); color: #FFFFFF;}
.v62 .k63-op-dd-left{display: flex; align-items: center; gap: 8px;}
.v62 .k63-op-dd-code{font-size: 10px; color: #9DA5B8; background: rgba(255, 255, 255, 0.07); padding: 1.5px 6px; border-radius: 4px;}
.v62 .k63-op-dd-py{font-size: 10px; color: #757D92; letter-spacing: 0.04em;}
.v62 .k63-op-in{flex: 1; min-width: 0; text-align: right; color: #F4F6FA; font-size: 13px; background: transparent; height: 24px;}
.v62 .k63-op-row-last{border-bottom: none;}
.v62 .k63-op-wine-box{margin-top: 9px; border-radius: 12px; background: linear-gradient(155deg, rgba(196, 37, 61, 0.14), rgba(18, 16, 22, 0.94)); border: 0.5px solid rgba(255, 92, 122, 0.32); overflow: hidden;}
.v62 .k63-op-wine-head{padding: 8px 11px; display: flex; align-items: center; justify-content: space-between; border-bottom: 0.5px solid rgba(255, 255, 255, 0.08); background: rgba(255, 255, 255, 0.03);}
.v62 .k63-op-wine-htitle{font-size: 11px; font-weight: 500; color: #F5D6DD;}
.v62 .k63-op-wine-all{font-size: 10px; padding: 3.5px 10px; border-radius: 99px; background: rgba(255, 255, 255, 0.1); border: 0.5px solid rgba(255, 255, 255, 0.16); color: #F4F6FA; white-space: nowrap;}
.v62 .k63-op-wine-all-on{background: linear-gradient(135deg, #C4253D, #8C1327); border-color: transparent; color: #FFFFFF; font-weight: 500;}
.v62 .k63-op-wine-list{max-height: 152px; overflow-y: auto;}
.v62 .k63-op-wine-item{height: 38px; padding: 0 11px; display: flex; align-items: center; justify-content: space-between; gap: 8px; border-bottom: 0.5px solid rgba(255, 255, 255, 0.05);}
.v62 .k63-op-wine-main{display: flex; align-items: baseline; gap: 6px; min-width: 0; flex: 1;}
.v62 .k63-op-wine-qty{font-size: 10.5px; color: #A6AEBF; white-space: nowrap; flex-shrink: 0;}
.v62 .k63-op-wstep{display: flex; align-items: center; gap: 6px; flex-shrink: 0;}
.v62 .k63-op-wstep-btn{width: 22px; height: 22px; border-radius: 50%; background: rgba(255, 255, 255, 0.08); border: 0.5px solid rgba(255, 255, 255, 0.14); color: #E5EBF7; font-size: 13px; display: flex; align-items: center; justify-content: center;}
.v62 .k63-op-wstep-plus{background: rgba(196, 37, 61, 0.24); border-color: rgba(255, 92, 122, 0.45); color: #FFFFFF;}
.v62 .k63-op-wstep-dim{opacity: 0.34;}
.v62 .k63-op-wstep-val{min-width: 16px; text-align: center; font-size: 12.5px; color: #8A93A8;}
.v62 .k63-op-wstep-on{color: #FFFFFF; font-weight: 600;}
.v62 .k63-op-wine-used{font-size: 10px; color: #7C8499; flex-shrink: 0; white-space: nowrap;}
.v62 .k63-op-locker{margin-top: 9px; padding: 9px 11px; border-radius: 12px; background: linear-gradient(135deg, rgba(196, 37, 61, 0.16), rgba(20, 16, 22, 0.92)); border: 0.5px solid rgba(255, 92, 122, 0.34); display: flex; align-items: center; justify-content: space-between; gap: 8px;}
.v62 .k63-op-locker-title{font-size: 11.5px; font-weight: 500; color: #F5F7FC;}
.v62 .k63-op-locker-sub{font-size: 10px; color: #A6AEBF; margin-top: 2px;}
.v62 .k63-op-locker-btn{font-size: 10px; padding: 5px 10px; border-radius: 99px; white-space: nowrap; flex-shrink: 0; background: rgba(255, 255, 255, 0.08); color: #E5EBF7;}
.v62 .k63-op-locker-on{background: linear-gradient(135deg, #C4253D, #8C1327); color: #FFFFFF; font-weight: 500;}
.v62 .k63-op-split{display: grid; grid-template-columns: 1fr 1fr; gap: 12px; align-items: center;}
.v62 .k63-op-split-cell{display: flex; align-items: center; justify-content: space-between;}
.v62 .k63-op-split-r{border-left: 0.5px solid rgba(255, 255, 255, 0.08); padding-left: 12px;}
.v62 .k63-op-stepper{display: flex; align-items: center; gap: 10px;}
.v62 .k63-op-step-btn{width: 24px; height: 24px; border-radius: 50%; background: rgba(255, 255, 255, 0.08); color: #E5EBF7; display: flex; align-items: center; justify-content: center; font-size: 13px;}
.v62 .k63-op-step-val{font-size: 13.5px; font-weight: 500; color: #FFFFFF; min-width: 18px; text-align: center;}
.v62 .k63-op-min-val{font-size: 12.5px; color: #F4F6FA; font-weight: 500;}
.v62 .k63-op-min-bar{display: grid; grid-template-columns: repeat(4, 1fr); gap: 6px; margin-top: 9px;}
.v62 .k63-op-min-pill{font-size: 10.5px; padding: 5px 0; border-radius: 99px; text-align: center; background: rgba(255, 255, 255, 0.05); border: 0.5px solid rgba(255, 255, 255, 0.08); color: #9DA5B8;}
.v62 .k63-op-res-box{margin-top: 11px; padding: 10px 11px; border-radius: 14px; background: rgba(176, 136, 255, 0.08); border: 0.5px solid rgba(176, 136, 255, 0.3);}
.v62 .k63-op-res-title{font-size: 10.5px; color: #DFCEFF;}
.v62 .k63-op-res-fold{font-size: 10px; color: #9E8CC4;}
.v62 .k63-op-res-pay{display: flex; align-items: center; justify-content: space-between; margin-top: 10px; padding-top: 8px; border-top: 0.5px solid rgba(255, 255, 255, 0.08);}
.v62 .k63-op-res-pay-k{font-size: 10.5px; color: #B8AED0;}
.v62 .k63-op-res-grid{display: grid; grid-template-columns: 1fr 1fr 1fr; gap: 6px; margin-top: 7px;}
.v62 .k63-op-res-cell{background: rgba(10, 10, 16, 0.82); border: 0.5px solid rgba(255, 255, 255, 0.1); border-radius: 9px; padding: 6px 6px; text-align: center;}
.v62 .k63-op-res-k{font-size: 9px; color: #A696C8; margin-bottom: 2px;}
.v62 .k63-op-res-v{font-size: 11.5px; color: #F4F6FA; font-weight: 500;}
.v62 .k63-op-res-in{font-size: 11.5px; color: #F4F6FA; text-align: center; width: 100%; height: 18px; background: transparent;}
.v62 .k63-op-actions{display: grid; grid-template-columns: 1fr 1.55fr; gap: 10px;}
.v62 .k63-op-btn-res{height: 45px; border-radius: 999px; background: rgba(255, 255, 255, 0.05); border: 0.5px solid rgba(229, 235, 247, 0.22); color: #E5EBF7; font-size: 13.5px; font-weight: 500; display: flex; align-items: center; justify-content: center;}
.v62 .k63-op-btn-res-on{background: rgba(176, 136, 255, 0.18); border-color: rgba(176, 136, 255, 0.55); color: #EFE6FF; font-weight: 600;}
.v62 .k63-op-btn-open{height: 45px; border-radius: 999px; background: linear-gradient(135deg, #C4253D 0%, #8C1327 100%); color: #FFFFFF; font-size: 14px; font-weight: 600; display: flex; align-items: center; justify-content: center; box-shadow: 0 8px 22px rgba(196, 37, 61, 0.36);}
/* 2026-12-13 已开台桌台详情 · 版本② 黑曜石极简光丝卡 + 暗房绯红微雾 + 纯圆高定胶囊 + 放大点单主钮 */
.v62 .k63-td-sheet{background: radial-gradient(300px 180px at 85% 0%, rgba(196, 37, 61, 0.13) 0%, transparent 68%), radial-gradient(260px 220px at 10% 100%, rgba(196, 37, 61, 0.08) 0%, transparent 65%), linear-gradient(180deg, rgba(16, 16, 22, 0.97) 0%, rgba(8, 8, 12, 0.99) 100%); border-top: 0.5px solid rgba(255, 255, 255, 0.14); border-radius: 28px 28px 0 0; box-shadow: 0 -16px 48px rgba(0, 0, 0, 0.72);}
.v62 .k63-td-tall{height: 82%; max-height: calc(100% - 96px); box-sizing: border-box;}
.v62 .k63-td-head{padding: 0 18px 9px; border-bottom: 0.5px solid rgba(255, 255, 255, 0.06); flex-shrink: 0;}
.v62 .k63-td-top{display: flex; align-items: center; justify-content: space-between; gap: 6px;}
.v62 .k63-td-id-group{display: flex; align-items: center; gap: 7px; min-width: 0;}
.v62 .k63-td-id{font-size: 22px; font-weight: 600; color: #FFFFFF; line-height: 1.1; letter-spacing: -0.02em;}
.v62 .k63-td-top-acts{display: flex; align-items: center; gap: 6px; flex-shrink: 0;}
.v62 .k63-td-top-btn{height: 27px; padding: 0 10px; border-radius: 99px; background: rgba(255, 255, 255, 0.045); border: 0.5px solid rgba(255, 255, 255, 0.12); color: #DCE2EE; font-size: 11px; display: flex; align-items: center; justify-content: center; white-space: nowrap;}
.v62 .k63-td-top-gift{border-color: rgba(196, 170, 255, 0.48); color: #F0E6FF; background: rgba(176, 136, 255, 0.12); font-weight: 500; box-shadow: 0 0 12px rgba(176, 136, 255, 0.3);}
.v62 .k63-td-top-gift-on{border-color: rgba(226, 206, 255, 0.78); background: linear-gradient(135deg, rgba(176, 136, 255, 0.32) 0%, rgba(240, 110, 202, 0.22) 100%); color: #FFFFFF; font-weight: 600; box-shadow: 0 0 16px rgba(196, 150, 255, 0.5);}
.v62 .k63-td-seg{margin-top: 11px; display: grid; grid-template-columns: repeat(3, 1fr); gap: 8px;}
.v62 .k63-td-seg-i{position: relative; overflow: hidden; padding: 9px 10px 8.5px; border-radius: 13px; background: rgba(255, 255, 255, 0.03); border: 0.5px solid rgba(255, 255, 255, 0.09); display: flex; flex-direction: column; align-items: flex-start; justify-content: center; gap: 3px;}
.v62 .k63-td-wire{position: absolute; left: 14%; right: 14%; top: 0; height: 2px; border-radius: 0 0 4px 4px;}
.v62 .k63-td-wire-red{background: #FF4D6D; box-shadow: 0 0 10px #FF4D6D;}
.v62 .k63-td-wire-gold{background: #F0B44C; box-shadow: 0 0 10px #F0B44C;}
.v62 .k63-td-wire-glow{background: linear-gradient(90deg, #8CBAFF, #E6D8FF, #F06ECA); box-shadow: 0 0 12px rgba(200, 170, 255, 0.95);}
.v62 .k63-td-seg-krow{display: flex; align-items: center; gap: 5px; font-size: 10px; color: #8F97AB; line-height: 1.15;}
.v62 .k63-td-seg-v{font-size: 14px; font-weight: 600; line-height: 1.15; letter-spacing: -0.02em; color: #F4F6FA;}
.v62 .k63-td-sdot{width: 5px; height: 5px; border-radius: 50%; flex-shrink: 0;}
.v62 .k63-td-sdot-r{background: #FF4D6D; box-shadow: 0 0 6px rgba(255, 77, 109, 0.78);}
.v62 .k63-td-sdot-g{background: #F0B44C; box-shadow: 0 0 6px rgba(240, 180, 76, 0.78);}
.v62 .k63-td-sdot-p{background: #D9C2FF; box-shadow: 0 0 8px #D9C2FF;}
.v62 .k63-td-seg-red{border-color: rgba(255, 77, 109, 0.2);}
.v62 .k63-td-seg-red-on{border-color: rgba(255, 77, 109, 0.45); background: linear-gradient(180deg, rgba(255, 77, 109, 0.16) 0%, rgba(14, 14, 19, 0.92) 70%); box-shadow: 0 6px 18px rgba(255, 77, 109, 0.16);}
.v62 .k63-td-seg-gold{border-color: rgba(240, 180, 76, 0.18);}
.v62 .k63-td-seg-gold .k63-td-seg-v{color: #F5DCAA;}
.v62 .k63-td-seg-gold-on{border-color: rgba(240, 180, 76, 0.48); background: linear-gradient(180deg, rgba(240, 180, 76, 0.16) 0%, rgba(18, 15, 10, 0.92) 70%); box-shadow: 0 6px 18px rgba(240, 180, 76, 0.15);}
.v62 .k63-td-seg-gold-on .k63-td-seg-v{color: #FCE9BE;}
.v62 .k63-td-seg-glow{border-color: rgba(214, 228, 255, 0.32); background: linear-gradient(180deg, rgba(186, 156, 255, 0.12) 0%, rgba(14, 14, 22, 0.92) 72%); box-shadow: 0 0 15px rgba(176, 136, 255, 0.2);}
.v62 .k63-td-seg-glow .k63-td-seg-v{color: #FFFFFF; text-shadow: 0 0 10px rgba(208, 184, 255, 0.65);}
.v62 .k63-td-seg-glow-on{border-color: rgba(226, 212, 255, 0.6); background: linear-gradient(180deg, rgba(196, 162, 255, 0.24) 0%, rgba(16, 14, 26, 0.94) 72%); box-shadow: 0 0 22px rgba(186, 146, 255, 0.42);}
.v62 .k63-td-seg-glow-on .k63-td-seg-v{color: #FFFFFF; text-shadow: 0 0 12px rgba(224, 202, 255, 0.85);}
.v62 .k63-td-turn-row{margin-top: 8px; display: flex; align-items: center; justify-content: space-between; gap: 8px; font-size: 10.5px; color: #7C8499;}
.v62 .k63-td-bills-bar{display: flex; align-items: center; gap: 6px; overflow-x: auto; min-width: 0;}
.v62 .k63-td-bill-chip{display: inline-flex; align-items: center; gap: 4px; padding: 2.5px 8px; border-radius: 99px; background: rgba(255, 255, 255, 0.05); border: 0.5px solid rgba(255, 255, 255, 0.09); color: #9DA5B8; font-size: 10px; white-space: nowrap; flex-shrink: 0;}
.v62 .k63-td-bill-turn{background: transparent; border-style: dashed; border-color: rgba(255, 255, 255, 0.18);}
.v62 .k63-td-bill-on{background: rgba(229, 235, 247, 0.14); border-style: solid; border-color: rgba(229, 235, 247, 0.42); color: #FFFFFF; font-weight: 500;}
.v62 .k63-td-bill-amt{font-size: 10px; opacity: 0.88;}
.v62 .k63-td-turn-tip{padding: 8px 11px; border-radius: 10px; background: rgba(255, 255, 255, 0.035); border: 0.5px solid rgba(255, 255, 255, 0.09); font-size: 10.5px; color: #9DA5B8;}
.v62 .k63-td-wcard{position: relative; border-radius: 14px; overflow: hidden;}
.v62 .k63-td-wcard-take{background: linear-gradient(168deg, rgba(92, 155, 255, 0.1) 0%, rgba(14, 16, 24, 0.86) 65%); border: 0.5px solid rgba(92, 155, 255, 0.32);}
.v62 .k63-td-wcard-store{background: linear-gradient(168deg, rgba(229, 235, 247, 0.08) 0%, rgba(14, 15, 22, 0.86) 65%); border: 0.5px solid rgba(229, 235, 247, 0.26);}
.v62 .k63-td-whead{padding: 6.5px 12px 6.5px 15px; display: flex; align-items: center; justify-content: space-between; border-bottom: 0.5px solid rgba(255, 255, 255, 0.06);}
.v62 .k63-td-wbadge{font-size: 10px; font-weight: 700; padding: 1.5px 8px; border-radius: 99px; letter-spacing: 0.04em;}
.v62 .k63-td-wbadge-take{background: #8CBAFF; color: #091324;}
.v62 .k63-td-wbadge-store{background: #E5EBF7; color: #0B0C10;}
.v62 .k63-td-wtime{font-size: 10px; color: #A6AEBF;}
.v62 .k63-td-wtake-pill{font-size: 9px; font-weight: 700; padding: 1px 4.5px; border-radius: 4px; background: rgba(92, 155, 255, 0.18); border: 0.5px solid rgba(92, 155, 255, 0.45); color: #9FC5FF; flex-shrink: 0;}
.v62 .k63-td-wstore-pill{font-size: 9px; font-weight: 700; padding: 1px 4.5px; border-radius: 4px; background: rgba(229, 235, 247, 0.16); border: 0.5px solid rgba(229, 235, 247, 0.38); color: #F4F6FA; flex-shrink: 0;}
.v62 .k63-td-sub-row{display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-top: 8px;}
.v62 .k63-td-meta{font-size: 10.5px; color: #7C8499;}
.v62 .k63-td-vip-inline{font-size: 10.5px; color: #CFD6E6; flex-shrink: 0; max-width: 120px;}
.v62 .k63-td-remark{font-size: 10px; color: #7F879B; margin-top: 3px;}
.v62 .k63-td-scroll-tall{flex: 1 1 auto; height: 0; min-height: 0; overflow-y: auto;}
.v62 .k63-td-batches{padding: 10px 16px 12px; display: flex; flex-direction: column; gap: 8px;}
.v62 .k63-td-bcard{position: relative; border-radius: 14px; background: rgba(255, 255, 255, 0.028); border: 0.5px solid rgba(255, 255, 255, 0.085); overflow: hidden;}
.v62 .k63-td-bar{position: absolute; left: 0; top: 9px; bottom: 9px; width: 3px; border-radius: 0 3px 3px 0;}
.v62 .k63-td-bar-red{background: #FF4D6D; box-shadow: 0 0 8px rgba(255, 77, 109, 0.72);}
.v62 .k63-td-bar-post{background: #5C9BFF; box-shadow: 0 0 8px rgba(92, 155, 255, 0.72);}
.v62 .k63-td-bar-grp{background: #F06ECA; box-shadow: 0 0 8px rgba(240, 110, 202, 0.72);}
.v62 .k63-td-bar-gold{background: #F0B44C; box-shadow: 0 0 8px rgba(240, 180, 76, 0.72);}
.v62 .k63-td-bar-gift{background: linear-gradient(180deg, #8CBAFF 0%, #D9C2FF 55%, #F06ECA 100%); box-shadow: 0 0 9px rgba(196, 162, 255, 0.8);}
.v62 .k63-td-bar-silver{background: #CFD6E6; box-shadow: 0 0 6px rgba(207, 214, 230, 0.45);}
.v62 .k63-td-bcard-post{background: linear-gradient(168deg, rgba(48, 118, 245, 0.09) 0%, rgba(14, 16, 24, 0.86) 65%); border-color: rgba(92, 155, 255, 0.3);}
.v62 .k63-td-bcard-unpaid{background: linear-gradient(168deg, rgba(224, 42, 74, 0.1) 0%, rgba(18, 12, 16, 0.86) 65%); border-color: rgba(255, 92, 122, 0.32);}
.v62 .k63-td-bhead{padding: 6px 12px 6px 15px; display: flex; align-items: center; justify-content: space-between; border-bottom: 0.5px solid rgba(255, 255, 255, 0.05); font-size: 10px;}
.v62 .k63-td-btime{color: #6E768A; letter-spacing: 0.02em;}
.v62 .k63-td-bono{color: #8A93A8; font-weight: 500; letter-spacing: 0.02em;}
.v62 .k63-td-bbody{padding: 0 12px 0 15px;}
.v62 .k63-td-bitem{padding: 8px 0; border-bottom: 0.5px solid rgba(255, 255, 255, 0.04);}
.v62 .k63-td-bitem-hi{background: rgba(196, 37, 61, 0.12); margin: 0 -8px; padding: 8px; border-radius: 8px;}
.v62 .k63-td-bitem-row{display: grid; grid-template-columns: 20px 1fr auto auto; align-items: center; gap: 6px;}
.v62 .k63-td-bitem-nochk{grid-template-columns: 1fr auto auto;}
.v62 .k63-td-chk{width: 15px; height: 15px; border-radius: 50%; border: 1px solid rgba(207, 214, 230, 0.3); display: flex; align-items: center; justify-content: center; font-size: 9px; color: transparent; flex-shrink: 0;}
.v62 .k63-td-chk-on{background: #F0F3FA; border-color: #F0F3FA; color: #09090D; font-weight: 700;}
.v62 .k63-td-bname-wrap{display: flex; align-items: center; gap: 4px; min-width: 0; overflow: hidden;}
.v62 .k63-td-bname{font-size: 13px; font-weight: 500; color: #F5F7FC; white-space: nowrap; overflow: hidden; text-overflow: ellipsis;}
.v62 .k63-td-bname-dim{color: #8A93A8;}
.v62 .k63-td-mini-tag{font-size: 8.5px; padding: 1px 4px; border-radius: 3px; border: 0.5px solid rgba(229, 235, 247, 0.22); color: #CFD6E6; flex-shrink: 0;}
.v62 .k63-td-mini-grp{border-color: rgba(240, 110, 202, 0.45); color: #F4A6DF;}
.v62 .k63-td-mini-red{border-color: rgba(255, 92, 122, 0.45); color: #FF8DA3;}
.v62 .k63-td-bunit{font-size: 11px; color: #7C8499; padding-right: 4px; white-space: nowrap;}
.v62 .k63-td-bprice{font-size: 13px; color: #F5F7FC; font-weight: 500; text-align: right; min-width: 54px;}
.v62 .k63-td-bprice-zero{color: #7C8499; font-weight: 400;}
.v62 .k63-td-cross-bar{display: flex; align-items: center; gap: 6px; margin-top: 6px; padding-left: 26px;}
.v62 .k63-td-staff-tap{display: inline-flex; align-items: center; gap: 3px; font-size: 10.5px; color: #7C8499;}
.v62 .k63-td-comm-who{color: #CFD6E6; font-weight: 500;}
.v62 .k63-td-staff-arr{color: #6E768A; font-size: 11px;}
.v62 .k63-td-mod-btn{font-size: 10px; color: #E5EBF7; padding: 2px 8px; border-radius: 99px; background: rgba(255, 255, 255, 0.06); border: 0.5px solid rgba(255, 255, 255, 0.12);}
.v62 .k63-td-mod-red{background: rgba(196, 37, 61, 0.18); border-color: rgba(255, 92, 122, 0.42); color: #FF8DA3;}
.v62 .k63-td-comm-pick{padding: 6px 12px 8px; display: flex; gap: 5px; overflow-x: auto; border-top: 0.5px solid rgba(255, 255, 255, 0.04);}
.v62 .k63-td-bfoot{padding: 6.5px 12px 6.5px 15px; border-top: 0.5px solid rgba(255, 255, 255, 0.05); background: rgba(0, 0, 0, 0.22); display: flex; align-items: center; justify-content: space-between; gap: 8px; font-size: 10.5px; color: #7C8499;}
.v62 .k63-td-bsum{display: flex; align-items: center; gap: 5px;}
.v62 .k63-td-pay-tap{display: flex; align-items: center; gap: 5px; padding: 2.5px 9px; border-radius: 99px; background: rgba(92, 155, 255, 0.14); border: 0.5px solid rgba(92, 155, 255, 0.4);}
.v62 .k63-td-pay-tap-red{display: flex; align-items: center; gap: 5px; padding: 2.5px 9px; border-radius: 99px; background: rgba(224, 42, 74, 0.16); border: 0.5px solid rgba(255, 92, 122, 0.45);}
.v62 .k63-td-post-txt{font-size: 11px; font-weight: 600; color: #9FC5FF;}
.v62 .k63-td-unpaid-txt{font-size: 11px; font-weight: 600; color: #FF9EB0;}
.v62 .k63-td-chdot{width: 5.5px; height: 5.5px; border-radius: 50%;}
.v62 .k63-td-ch-wx{background: #FF4D6D; box-shadow: 0 0 6px rgba(255, 77, 109, 0.75);}
.v62 .k63-td-ch-ali{background: #5C9BFF; box-shadow: 0 0 6px rgba(92, 155, 255, 0.75);}
.v62 .k63-td-ch-cash{background: #CFD6E6;}
.v62 .k63-td-ch-card{background: #F0B44C;}
.v62 .k63-td-ch-grp{background: #F06ECA;}
.v62 .k63-td-ch-post{background: #5C9BFF; box-shadow: 0 0 6px rgba(92, 155, 255, 0.75);}
.v62 .k63-td-chtag{font-size: 10.5px; color: #959DB2;}
.v62 .k63-td-chamt{font-size: 11.5px; font-weight: 500; color: #E5EBF7;}
.v62 .k63-td-dock{flex-shrink: 0; background: linear-gradient(180deg, rgba(10, 10, 14, 0.92) 0%, #07070B 100%); border-top: 0.5px solid rgba(255, 255, 255, 0.08); padding: 10px 16px 18px; display: flex; flex-direction: column; gap: 7px;}
.v62 .k63-td-prim{display: grid; grid-template-columns: 1fr 1fr; gap: 8px;}
.v62 .k63-td-btn-add{height: 44px; border-radius: 999px; background: rgba(255, 255, 255, 0.075); border: 0.5px solid rgba(229, 235, 247, 0.28); color: #FFFFFF; font-size: 14px; font-weight: 600; display: flex; align-items: center; justify-content: center; letter-spacing: 0.04em;}
.v62 .k63-td-btn-finish{height: 44px; border-radius: 999px; background: #EDEFF5; color: #0B0C10; font-size: 14px; font-weight: 600; display: flex; align-items: center; justify-content: center;}
.v62 .k63-td-btn-pay{height: 44px; border-radius: 999px; background: linear-gradient(135deg, #D92644 0%, #921228 100%); color: #FFFFFF; font-size: 14px; font-weight: 600; display: flex; align-items: center; justify-content: center; box-shadow: 0 8px 22px rgba(204, 34, 62, 0.34), inset 0 1px 0 rgba(255, 255, 255, 0.22);}
.v62 .k63-td-qr-note{font-size: 10px; color: #8E93A4; text-align: center;}
.v62 .k63-td-row3{display: grid; grid-template-columns: repeat(3, 1fr); gap: 7px;}
.v62 .k63-td-row4{display: grid; grid-template-columns: repeat(4, 1fr); gap: 6px;}
.v62 .k63-td-act-void{height: 32px; border-radius: 999px; background: rgba(196, 37, 61, 0.1); border: 0.5px solid rgba(255, 92, 122, 0.34); color: #FF8DA3; font-size: 11px; font-weight: 400; display: flex; align-items: center; justify-content: center; white-space: nowrap;}
.v62 .k63-td-act-void-on{background: rgba(196, 37, 61, 0.26); border-color: rgba(255, 92, 122, 0.65); color: #FFFFFF; font-weight: 600;}
.v62 .k63-td-act-swap{height: 32px; border-radius: 999px; background: rgba(255, 255, 255, 0.065); border: 0.5px solid rgba(229, 235, 247, 0.24); color: #F4F6FA; font-size: 11px; font-weight: 400; display: flex; align-items: center; justify-content: center; white-space: nowrap;}
.v62 .k63-td-act-swap-on{background: rgba(229, 235, 247, 0.2); border-color: rgba(229, 235, 247, 0.52); color: #FFFFFF; font-weight: 600;}
.v62 .k63-td-act-gift{height: 32px; border-radius: 999px; background: rgba(176, 136, 255, 0.11); border: 0.5px solid rgba(196, 170, 255, 0.44); color: #F0E6FF; font-size: 11px; font-weight: 500; display: flex; align-items: center; justify-content: center; white-space: nowrap; box-shadow: 0 0 11px rgba(176, 136, 255, 0.24);}
.v62 .k63-td-act-gift-on{background: linear-gradient(135deg, rgba(176, 136, 255, 0.32) 0%, rgba(240, 110, 202, 0.22) 100%); border-color: rgba(226, 206, 255, 0.78); color: #FFFFFF; font-weight: 600; box-shadow: 0 0 16px rgba(196, 150, 255, 0.46);}
.v62 .k63-td-sub-btn{height: 32px; border-radius: 999px; background: rgba(255, 255, 255, 0.035); border: 0.5px solid rgba(255, 255, 255, 0.11); color: #D2D9E8; font-size: 11px; display: flex; align-items: center; justify-content: center; white-space: nowrap;}
/* 2026-12-14 0.7.0 Phase 1（方向 ① 老板终定）：焦糖古铜橙开台卡 + 纯净星云紫预订卡（零斜纹） + 协调暖黑曜石背景 */
.v62 .k63-tbl-bg{background: radial-gradient(300px 180px at 88% 4%, rgba(235, 138, 62, 0.11) 0%, transparent 66%), radial-gradient(260px 180px at 10% 100%, rgba(168, 120, 255, 0.09) 0%, transparent 65%), #09090D;}
.v62 .k63-dot-amber{background: #F5A855; box-shadow: 0 0 7px rgba(245, 168, 85, 0.78);}
.v62 .k63-tbl-empty{background: #13141B; border: 0.5px solid rgba(255, 255, 255, 0.085); box-shadow: none;}
.v62 .k63-tbl-opened{background: linear-gradient(162deg, rgba(214, 122, 52, 0.52) 0%, rgba(62, 34, 16, 0.94) 74%); border: 0.5px solid rgba(242, 164, 88, 0.72); box-shadow: inset 0 2.5px 0 #F5A855, 0 8px 20px rgba(214, 122, 52, 0.2);}
.v62 .k63-tbl-res{background: linear-gradient(162deg, rgba(164, 114, 255, 0.36) 0%, rgba(30, 21, 52, 0.95) 75%); border: 0.5px solid rgba(188, 148, 255, 0.58); box-shadow: inset 0 2.5px 0 #C49BFF, 0 8px 20px rgba(154, 102, 255, 0.18);}
/* 0.7.0 #2 预订锁台面板（无定金，展示顾客/可改营销/低消/备注 + 转预订） */
.v62 .k63-res-card{border-radius: 16px; background: rgba(255, 255, 255, 0.035); border: 0.5px solid rgba(255, 255, 255, 0.09); padding: 4px 12px;}
.v62 .k63-res-row{display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 10px 0; border-bottom: 0.5px solid rgba(255, 255, 255, 0.06);}
.v62 .k63-res-row-last{border-bottom: none;}
.v62 .k63-res-k{font-size: 11.5px; color: #8A93A8; flex-shrink: 0;}
.v62 .k63-res-v{font-size: 12.5px; color: #F4F6FA; text-align: right; min-width: 0;}
.v62 .k63-res-in{flex: 1; min-width: 0; text-align: right; font-size: 12.5px; color: #F4F6FA; background: transparent; height: 22px;}
.v62 .k63-res-btn-move{height: 38px; border-radius: 999px; background: rgba(176, 136, 255, 0.15); border: 0.5px solid rgba(196, 166, 255, 0.45); color: #EFE6FF; font-size: 12px; font-weight: 500; display: flex; align-items: center; justify-content: center;}
.v62 .k63-res-btn-save{height: 38px; border-radius: 999px; background: rgba(255, 255, 255, 0.07); border: 0.5px solid rgba(229, 235, 247, 0.24); color: #F4F6FA; font-size: 12px; font-weight: 500; display: flex; align-items: center; justify-content: center;}
/* 0.7.0 #16 桌台详情编辑按钮 + #13 服务员搜索筛选弹窗 */
.v62 .k63-td-edit-btn{height: 22px; padding: 0 8px; border-radius: 99px; background: rgba(255, 255, 255, 0.07); border: 0.5px solid rgba(229, 235, 247, 0.22); color: #DCE2EE; font-size: 10px; display: inline-flex; align-items: center; justify-content: center; flex-shrink: 0;}
.v62 .k63-staff-mask{position: absolute; inset: 0; z-index: 40; display: flex; align-items: flex-end; justify-content: center;}
.v62 .k63-staff-sheet{position: relative; width: 100%; border-radius: 24px 24px 0 0; background: #13141C; border-top: 0.5px solid rgba(255, 255, 255, 0.14); padding: 14px 16px 22px; max-height: 62vh; display: flex; flex-direction: column; gap: 10px;}
.v62 .k63-staff-search{display: flex; align-items: center; gap: 8px; padding: 7px 11px; border-radius: 12px; background: rgba(255, 255, 255, 0.06); border: 0.5px solid rgba(255, 255, 255, 0.12);}
.v62 .k63-staff-in{flex: 1; min-width: 0; font-size: 12.5px; color: #F4F6FA; background: transparent; height: 22px;}
.v62 .k63-staff-list{max-height: 240px; overflow-y: auto; border-radius: 12px; background: rgba(255, 255, 255, 0.025); border: 0.5px solid rgba(255, 255, 255, 0.07);}
/* 0.7.0 #10 & #17 点单界面（方向 ①：左侧竖分类 + 右侧双列暗奢大图卡 + 内联 − N + 步进器 + 左下购物车抽屉 + 落单/结账付款双主钮） */
.v62 .k63-ord-head{padding: 6px 14px 10px; display: flex; align-items: center; gap: 10px; border-bottom: 0.5px solid rgba(255, 255, 255, 0.07); background: #09090D; flex-shrink: 0;}
.v62 .k63-ord-back{width: 30px; height: 30px; border-radius: 50%; background: rgba(255, 255, 255, 0.07); border: 0.5px solid rgba(255, 255, 255, 0.12); color: #F4F6FA; font-size: 16px; display: flex; align-items: center; justify-content: center; flex-shrink: 0;}
.v62 .k63-ord-title{font-size: 15px; font-weight: 600; color: #FFFFFF; line-height: 1.2;}
.v62 .k63-ord-sub{font-size: 10px; color: #8A93A8; margin-top: 2px;}
.v62 .k63-ord-cats{width: 72px; background: #0B0B10; border-right: 0.5px solid rgba(255, 255, 255, 0.06); padding: 8px 0; flex-shrink: 0; overflow-y: auto;}
.v62 .k63-ord-cat{position: relative; padding: 13px 6px; text-align: center; font-size: 11.5px; color: #757D92;}
.v62 .k63-ord-cat-on{color: #FFFFFF; font-weight: 600; background: rgba(255, 255, 255, 0.055);}
.v62 .k63-ord-cat-bar{position: absolute; left: 0; top: 10px; bottom: 10px; width: 3px; border-radius: 0 3px 3px 0; background: #FF4D6D; box-shadow: 0 0 8px rgba(255, 77, 109, 0.8);}
.v62 .k63-ord-sec{display:block;}
.v62 .k63-ord-grid{padding: 10px 10px 26px; display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 9px;}
.v62 .k63-ord-card{border-radius: 15px; background: #13141C; border: 0.5px solid rgba(255, 255, 255, 0.085); overflow: hidden; display: flex; flex-direction: column;}
.v62 .k63-ord-card-dim{opacity: 0.45;}
.v62 .k63-ord-img-box{position: relative; height: 92px; overflow: hidden; display: flex; align-items: center; justify-content: center;}
.v62 .k63-ord-img{width: 100%; height: 100%; display: block;}
.v62 .k63-ord-art-0{background: radial-gradient(circle at 50% 35%, rgba(235, 138, 62, 0.36) 0%, #151118 76%);}
.v62 .k63-ord-art-1{background: radial-gradient(circle at 50% 35%, rgba(196, 37, 61, 0.38) 0%, #151018 76%);}
.v62 .k63-ord-art-2{background: radial-gradient(circle at 50% 35%, rgba(92, 155, 255, 0.34) 0%, #101420 76%);}
.v62 .k63-ord-art-3{background: radial-gradient(circle at 50% 35%, rgba(176, 136, 255, 0.36) 0%, #151120 76%);}
.v62 .k63-ord-art-4{background: radial-gradient(circle at 50% 35%, rgba(207, 214, 230, 0.24) 0%, #12141B 76%);}
.v62 .k63-ord-art-emblem{width: 44px; height: 44px; border-radius: 50%; border: 0.5px solid rgba(255, 255, 255, 0.18); background: rgba(0, 0, 0, 0.3); display: flex; align-items: center; justify-content: center; box-shadow: 0 4px 14px rgba(0, 0, 0, 0.35);}
.v62 .k63-ord-art-ch{font-size: 18px; color: rgba(244, 246, 250, 0.9); font-weight: 500; line-height: 1;}
.v62 .k63-ord-art-en{position: absolute; bottom: 7px; left: 8px; right: 8px; text-align: center; font-size: 8px; color: rgba(207, 214, 230, 0.42); letter-spacing: 0.12em; white-space: nowrap; overflow: hidden; text-overflow: ellipsis;}
.v62 .k63-ord-spec-tag{position: absolute; right: 6px; top: 6px; font-size: 8.5px; padding: 2px 6px; border-radius: 99px; background: rgba(9, 9, 13, 0.72); border: 0.5px solid rgba(255, 255, 255, 0.18); color: #DCE2EE;}
.v62 .k63-ord-grp-tag{position: absolute; left: 6px; top: 6px; font-size: 8.5px; padding: 2px 6px; border-radius: 99px; background: rgba(240, 110, 202, 0.24); border: 0.5px solid rgba(240, 110, 202, 0.55); color: #FFD0F1;}
.v62 .k63-ord-info{padding: 8px 9px 9px; display: flex; flex-direction: column; flex: 1; justify-content: space-between; gap: 6px;}
.v62 .k63-ord-name{font-size: 12.5px; font-weight: 500; color: #F5F7FC; line-height: 1.25;}
.v62 .k63-ord-desc{font-size: 9.5px; color: #7C8499; margin-top: 2px;}
.v62 .k63-ord-foot{display: flex; align-items: center; justify-content: space-between; gap: 4px;}
.v62 .k63-ord-price{font-size: 13.5px; font-weight: 600; color: #F4F6FA;}
.v62 .k63-ord-plus{width: 24px; height: 24px; border-radius: 50%; background: #E8ECF6; color: #0B0C10; font-size: 15px; font-weight: 600; display: flex; align-items: center; justify-content: center; flex-shrink: 0;}
.v62 .k63-ord-step{display: inline-flex; align-items: center; gap: 5px; flex-shrink: 0;}
.v62 .k63-ord-sbtn{width: 22px; height: 22px; border-radius: 50%; background: rgba(255, 255, 255, 0.1); border: 0.5px solid rgba(255, 255, 255, 0.18); color: #F4F6FA; font-size: 13px; display: flex; align-items: center; justify-content: center;}
.v62 .k63-ord-sbtn-p{background: linear-gradient(135deg, #D92644 0%, #921228 100%); border-color: transparent; color: #FFFFFF;}
.v62 .k63-ord-sqty{min-width: 14px; text-align: center; font-size: 12px; font-weight: 600; color: #FFFFFF;}
.v62 .k63-ord-dock{flex-shrink: 0; padding: 9px 12px 14px; border-top: 0.5px solid rgba(255, 255, 255, 0.09); background: rgba(11, 11, 16, 0.98); display: flex; align-items: center; gap: 8px;}
.v62 .k63-ord-cart-btn{position: relative; display: flex; align-items: center; gap: 6px; padding: 0 11px; height: 42px; border-radius: 999px; background: rgba(255, 255, 255, 0.065); border: 0.5px solid rgba(255, 255, 255, 0.14); flex-shrink: 0;}
.v62 .k63-ord-cart-ico{font-size: 14px; color: #E5EBF7;}
.v62 .k63-ord-badge{position: absolute; left: 20px; top: -4px; min-width: 16px; height: 16px; padding: 0 4px; border-radius: 99px; background: #E02A4A; color: #FFFFFF; font-size: 9.5px; font-weight: 700; display: flex; align-items: center; justify-content: center;}
.v62 .k63-ord-cart-amt{font-size: 13px; font-weight: 600; color: #F4F6FA; white-space: nowrap;}
.v62 .k63-ord-cta-row{flex: 1; display: grid; grid-template-columns: 1fr 1fr; gap: 7px; min-width: 0;}
.v62 .k63-ord-btn-place{height: 42px; border-radius: 999px; background: rgba(255, 255, 255, 0.09); border: 0.5px solid rgba(229, 235, 247, 0.28); color: #F4F6FA; font-size: 11.5px; font-weight: 600; display: flex; align-items: center; justify-content: center; white-space: nowrap; padding: 0 6px;}
.v62 .k63-ord-btn-pay{height: 42px; border-radius: 999px; background: linear-gradient(135deg, #D92644 0%, #921228 100%); color: #FFFFFF; font-size: 12px; font-weight: 600; display: flex; align-items: center; justify-content: center; white-space: nowrap; box-shadow: 0 6px 18px rgba(204, 34, 62, 0.34); padding: 0 6px;}
.v62 .k63-ord-btn-dim{opacity: 0.42;}
.v62 .k63-cart-sheet{position: relative; width: 100%; border-radius: 24px 24px 0 0; background: #12131B; border-top: 0.5px solid rgba(255, 255, 255, 0.13); padding: 14px 16px 20px; max-height: 58vh; display: flex; flex-direction: column; gap: 10px;}
.v62 .k63-cart-list{max-height: 240px; overflow-y: auto;}
.v62 .k63-cart-row{display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 9px 0; border-bottom: 0.5px solid rgba(255, 255, 255, 0.06);}
.v62 .k63-spec-hero{position: relative; height: 136px; border-radius: 16px; overflow: hidden; display: flex; align-items: center; justify-content: center;}
.v62 .k63-spec-qty-row{display: flex; align-items: center; justify-content: space-between; padding: 10px 0 2px; border-top: 0.5px solid rgba(255, 255, 255, 0.07);}
/* 0.7.1 Phase 2：#14 结账页现金输入联动 + 微信/支付宝/会员卡验证码 */
.v62 .k63-pay-cash-row{display: flex; align-items: center; gap: 8px;}
.v62 .k63-pay-cash-btn{height: 40px; padding: 0 16px; border-radius: 999px; background: rgba(255, 255, 255, 0.08); border: 0.5px solid rgba(229, 235, 247, 0.24); color: #F4F6FA; font-size: 12.5px; font-weight: 500; display: flex; align-items: center; justify-content: center; flex-shrink: 0;}
.v62 .k63-pay-cash-box{flex: 1; height: 40px; padding: 0 12px; border-radius: 999px; background: #08080C; border: 0.5px solid rgba(255, 255, 255, 0.14); display: flex; align-items: center; gap: 6px; min-width: 0;}
.v62 .k63-pay-cash-pre{font-size: 12px; color: #8E93A4; flex-shrink: 0;}
.v62 .k63-pay-cash-in{flex: 1; min-width: 0; font-size: 13px; color: #F4F6FA; background: transparent; height: 24px;}
.v62 .k63-pay-cash-clr{font-size: 11px; color: #8E93A4; padding: 2px 4px; flex-shrink: 0;}
.v62 .k63-pay-grid2{display: grid; grid-template-columns: 1fr 1fr; gap: 8px;}
.v62 .k63-pay-wx{height: 42px; border-radius: 999px; background: linear-gradient(135deg, #D92644 0%, #921228 100%); color: #FFFFFF; font-size: 12.5px; font-weight: 600; display: flex; align-items: center; justify-content: center; box-shadow: 0 6px 18px rgba(204, 34, 62, 0.3);}
.v62 .k63-pay-ali{height: 42px; border-radius: 999px; background: rgba(92, 155, 255, 0.16); border: 0.5px solid rgba(92, 155, 255, 0.5); color: #B8D4FF; font-size: 12.5px; font-weight: 600; display: flex; align-items: center; justify-content: center;}
.v62 .k63-pay-sub{height: 38px; border-radius: 999px; background: rgba(255, 255, 255, 0.055); border: 0.5px solid rgba(255, 255, 255, 0.14); color: #E5EBF7; font-size: 12px; font-weight: 500; display: flex; align-items: center; justify-content: center;}
.v62 .k63-pay-mem{background: rgba(240, 180, 76, 0.12); border-color: rgba(240, 180, 76, 0.42); color: #FCE2AC;}
.v62 .k63-sms-row{display: flex; align-items: center; gap: 8px;}
.v62 .k63-sms-tip{padding: 6px 10px; border-radius: 10px; background: rgba(240, 180, 76, 0.12); border: 0.5px solid rgba(240, 180, 76, 0.35); color: #FCE2AC; font-size: 11px; display: flex; align-items: center; justify-content: space-between; gap: 8px;}
.v62 .k63-cfm-mask{position: fixed; inset: 0; z-index: 60; display: flex; align-items: center; justify-content: center; padding: 20px;}
.v62 .k63-coupon-cfm-mask{position: fixed; inset: 0; z-index: 80; display: flex; align-items: flex-end; justify-content: center;}
.v62 .k63-credit-sheet{min-height: 60vh; max-height: 75vh; display: flex; flex-direction: column; overflow: hidden; box-sizing: border-box;}
.v62 .k63-cfm-card{position: relative; width: 100%; max-width: 310px; border-radius: 22px; background: #14151E; border: 0.5px solid rgba(255, 255, 255, 0.14); padding: 18px; display: flex; flex-direction: column; gap: 12px; box-shadow: 0 20px 50px rgba(0, 0, 0, 0.72);}
/* 0.7.2 Phase 3：#4/#5 审/退徽章与审批条 + #6 扫码核销 + #11/#12 复台 */
.v62 .k63-tag-audit{font-size: 9px; font-weight: 700; padding: 1px 5px; border-radius: 4px; background: rgba(245, 168, 85, 0.22); border: 0.5px solid rgba(245, 168, 85, 0.72); color: #FFD18C; flex-shrink: 0;}
.v62 .k63-tag-void{font-size: 9px; font-weight: 700; padding: 1px 5px; border-radius: 4px; background: rgba(255, 77, 109, 0.2); border: 0.5px solid rgba(255, 92, 122, 0.65); color: #FF8DA3; flex-shrink: 0;}
.v62 .k63-bname-void{color: #6E768A; text-decoration: line-through;}
.v62 .k63-audit-bar{margin-top: 6px; padding: 6px 9px; border-radius: 9px; background: rgba(245, 168, 85, 0.1); border: 0.5px solid rgba(245, 168, 85, 0.35); display: flex; align-items: center; justify-content: space-between; gap: 8px; font-size: 10px; color: #FFD9A0;}
.v62 .k63-audit-acts{display: flex; align-items: center; gap: 6px; flex-shrink: 0;}
.v62 .k63-audit-ok{padding: 2.5px 9px; border-radius: 99px; background: linear-gradient(180deg, #E5EAF5 0%, #BCC4D6 100%); color: #09090D; font-size: 10px; font-weight: 600;}
.v62 .k63-audit-no{padding: 2.5px 8px; border-radius: 99px; background: rgba(196, 37, 61, 0.16); border: 0.5px solid rgba(196, 37, 61, 0.45); color: #F07D92; font-size: 10px;}
.v62 .k63-void-tip{padding: 7px 10px; border-radius: 10px; background: rgba(245, 168, 85, 0.12); border: 0.5px solid rgba(245, 168, 85, 0.42); color: #FFD18C; font-size: 11px;}
.v62 .k63-scan-row{display: flex; align-items: center; gap: 8px;}
.v62 .k63-scan-btn{height: 40px; padding: 0 14px; border-radius: 12px; background: rgba(240, 110, 202, 0.18); border: 0.5px solid rgba(240, 110, 202, 0.55); color: #FFD0F1; font-size: 12px; font-weight: 600; display: flex; align-items: center; justify-content: center; flex-shrink: 0;}
.v62 .k63-reopen-card{padding: 10px 12px; border-radius: 14px; background: rgba(255, 255, 255, 0.035); border: 0.5px solid rgba(255, 255, 255, 0.09); display: flex; flex-direction: column; gap: 4px;}
.v62 .k63-reopen-on{background: rgba(196, 37, 61, 0.14); border-color: rgba(255, 92, 122, 0.55);}
.v62 .k63-reopen-detail{padding: 11px 12px; border-radius: 14px; background: rgba(255, 255, 255, 0.04); border: 0.5px solid rgba(255, 255, 255, 0.1); display: flex; flex-direction: column; gap: 6px; font-size: 11.5px;}
/* 0.7.3 Phase 4：#9 智能取酒（预订/充值号快捷切换 + 手机号验证码 / 酒卡号取酒号） */
.v62 .k63-tw-tabs{display: grid; grid-template-columns: 1fr 1fr; gap: 6px; padding: 3px; border-radius: 12px; background: rgba(255, 255, 255, 0.04); border: 0.5px solid rgba(255, 255, 255, 0.09);}
.v62 .k63-tw-tab{height: 34px; border-radius: 9px; font-size: 12px; font-weight: 500; color: #8E93A4; display: flex; align-items: center; justify-content: center;}
.v62 .k63-tw-tab-on{background: rgba(229, 235, 247, 0.13); border: 0.5px solid rgba(229, 235, 247, 0.28); color: #F5F7FC; font-weight: 600;}
.v62 .k63-tw-qbox{display: flex; flex-wrap: wrap; gap: 6px;}
.v62 .k63-tw-qpill{padding: 5px 10px; border-radius: 99px; background: rgba(255, 255, 255, 0.05); border: 0.5px solid rgba(255, 255, 255, 0.14); color: #DCE2EE; font-size: 11px; display: inline-flex; align-items: center; gap: 5px;}
.v62 .k63-tw-qpill-on{background: rgba(196, 37, 61, 0.18); border-color: rgba(255, 92, 122, 0.65); color: #FFFFFF;}
.v62 .k63-tw-qtag{font-size: 9.5px; padding: 1px 5px; border-radius: 4px; background: rgba(255, 255, 255, 0.1); color: #CFD6E6;}
.v62 .k63-tw-in{flex: 1; min-width: 0; height: 38px; padding: 0 11px; border-radius: 11px; background: #08080C; border: 0.5px solid rgba(255, 255, 255, 0.14); color: #F5F7FC; font-size: 12.5px;}
.v62 .k63-tw-qbtn{height: 38px; padding: 0 13px; border-radius: 11px; background: rgba(255, 255, 255, 0.08); border: 0.5px solid rgba(229, 235, 247, 0.22); color: #F5F7FC; font-size: 11.5px; font-weight: 500; display: flex; align-items: center; justify-content: center; flex-shrink: 0; white-space: nowrap;}
.v62 .k63-tw-wlist{display: flex; flex-direction: column; gap: 7px;}
.v62 .k63-tw-wcard{padding: 10px 11px; border-radius: 13px; background: rgba(255, 255, 255, 0.035); border: 0.5px solid rgba(255, 255, 255, 0.09); display: flex; align-items: center; gap: 10px;}
.v62 .k63-tw-wcard-on{background: rgba(196, 37, 61, 0.13); border-color: rgba(255, 92, 122, 0.52);}
.v62 .k63-tw-chk{width: 18px; height: 18px; border-radius: 50%; border: 1px solid rgba(255, 255, 255, 0.3); display: flex; align-items: center; justify-content: center; font-size: 10px; color: transparent; flex-shrink: 0;}
.v62 .k63-tw-chk-on{background: #D92644; border-color: #FF5C7A; color: #FFFFFF;}
.v62 .k63-tw-mode{display: grid; grid-template-columns: 1fr 1fr; gap: 7px;}
.v62 .k63-tw-mbtn{height: 34px; border-radius: 10px; background: rgba(255, 255, 255, 0.045); border: 0.5px solid rgba(255, 255, 255, 0.1); color: #9AA2B5; font-size: 11.5px; display: flex; align-items: center; justify-content: center;}
.v62 .k63-tw-mbtn-on{background: rgba(229, 235, 247, 0.13); border-color: rgba(229, 235, 247, 0.36); color: #F5F7FC; font-weight: 600;}
.v62 .k63-tw-empty{padding: 18px 12px; border-radius: 13px; background: rgba(255, 255, 255, 0.025); border: 0.5px dashed rgba(255, 255, 255, 0.1); text-align: center; font-size: 11.5px; color: #7C8499;}
/* 2026-12-17 老板首页优化 2：能点的卡片按下时微微变暗、缩一点点（小程序 hover-class，按下才生效、松手复原；苹果和 Google 的做法） */
.v62 .k63-press{opacity: 0.72; transform: scale(0.985); transition: opacity 0.08s ease, transform 0.08s ease;}
/* 2026-12-17 老板首页字号统一成 5 级：46 大数（营业额）/ 22 二级数（充值、存酒人数）/ 15 正文数（渠道金额、营销第一名金额）/
   12 标签（标题、渠道名、人名、时间段按钮、第 2、3 名金额）/ 11 注释（百分比、对比胶囊、小字说明）；¥ 和排名小徽章当图标不算。
   只作用在根上带 k63-tidy 的看板（BossDashboard.vue），冻结的原样副本不带，所以不受影响 */
.v62 .k63-tidy .k63-hero-kicker, .v62 .k63-tidy .k63-topup-kicker{font-size: 12px; line-height: 16px; height: 16px;}
.v62 .k63-tidy .k63-range-pill{font-size: 12px;}
.v62 .k63-tidy .k63-ch-pri-name, .v62 .k63-tidy .k63-ch-sec-name{font-size: 12px;}
.v62 .k63-tidy .k63-ch-pri-pct{font-size: 11px;}
.v62 .k63-tidy .k63-ch-pri-val, .v62 .k63-tidy .k63-ch-sec-val{font-size: 15px;}
.v62 .k63-tidy .k63-pulse-head, .v62 .k63-tidy .k63-split-head{font-size: 12px;}
.v62 .k63-tidy .k63-pulse-readout, .v62 .k63-tidy .k63-cmp-chip, .v62 .k63-tidy .k63-cmp-val, .v62 .k63-tidy .k63-pulse-foot, .v62 .k63-tidy .k63-wake-sub, .v62 .k63-tidy .k63-wake-unit, .v62 .k63-tidy .k63-surge-tag{font-size: 11px;}
.v62 .k63-tidy .k63-wake-num{font-size: 22px;}
.v62 .k63-tidy .k63-rank-name-1, .v62 .k63-tidy .k63-rank-name, .v62 .k63-tidy .k63-rank-amt{font-size: 12px;}
.v62 .k63-tidy .k63-rank-amt-1{font-size: 15px;}
/* 2026-12-17 老板首页圆角统一 16（渠道卡、脉搏卡、审批条本来就是 16，底部双拼卡 18 → 16），卡片里左右边距统一 12
   （渠道卡下排 11、底部双拼卡 11 / 12 混用 → 12；审批条的 14 在模板里改）。胶囊、按钮、小徽章本来就是全圆，不动。同样只作用在 k63-tidy 上 */
.v62 .k63-tidy .k63-bottom-split{border-radius: 16px;}
.v62 .k63-tidy .k63-ch-sec-cell{padding-left: 12px; padding-right: 12px;}
.v62 .k63-tidy .k63-split-left, .v62 .k63-tidy .k63-split-right{padding-left: 12px; padding-right: 12px;}
/* 0.9.7 Step 1：新版工作台（WorkbenchView.vue，同源 k63-ch-card 丝绒半透 + Bento 4 微卡 + Apple 设置风 8 行目录 + 底部大白话抽屉） */
.v62 .k63-wb-page{flex: 1; display: flex; flex-direction: column; overflow: hidden; min-height: 0;}
.v62 .k63-wb-top{flex-shrink: 0; padding: var(--cap-top, 5px) var(--cap-right, 104px) 6px var(--k63-px, 16px); display: flex; align-items: center;}
.v62 .k63-wb-search{flex: 1; height: max(32px, var(--cap-h, 30px)); border-radius: 999px; background: rgba(255, 255, 255, 0.05); border: 0.5px solid rgba(255, 255, 255, 0.10); box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.12); padding: 0 11px; display: flex; align-items: center; gap: 7px;}
.v62 .k63-wb-search-ico{width: 14px; height: 14px; flex-shrink: 0; opacity: 0.72;}
.v62 .k63-wb-search-in{flex: 1; min-width: 0; font-size: 12px; color: #F4F6FA;}
.v62 .k63-wb-search-clr{width: 18px; height: 18px; border-radius: 999px; background: rgba(255, 255, 255, 0.12); color: #CFD6E6; font-size: 10px; display: flex; align-items: center; justify-content: center; flex-shrink: 0;}
.v62 .k63-wb-scroll{flex: 1; min-height: 0; overflow-y: auto;}
.v62 .k63-wb-body{padding: 4px var(--k63-px, 16px) 18px; display: flex; flex-direction: column; gap: 10px;}
.v62 .k63-wb-bento-grid{display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 9px;}
.v62 .k63-wb-bento-card{position: relative; overflow: hidden; border-radius: 16px; padding: 13px 14px 12px; background: radial-gradient(ellipse 55% 80% at 12% 0%, rgba(244, 246, 250, 0.065), transparent 65%), radial-gradient(ellipse 45% 70% at 92% 100%, rgba(196, 37, 61, 0.075), transparent 65%), linear-gradient(180deg, rgba(22, 23, 31, 0.84) 0%, rgba(12, 12, 18, 0.90) 100%); border: 0.5px solid rgba(255, 255, 255, 0.095); box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.10), 0 8px 22px rgba(0, 0, 0, 0.28); display: flex; flex-direction: column; justify-content: space-between; gap: 10px;}
.v62 .k63-wb-spectrum{position: absolute; top: 0; left: 0; right: 0; height: 1.5px; background: linear-gradient(90deg, rgba(196, 37, 61, 0.90) 0%, rgba(229, 104, 125, 0.55) 48%, transparent 100%);}
.v62 .k63-wb-bento-top{display: flex; align-items: center; justify-content: space-between; gap: 6px;}
.v62 .k63-wb-bento-lbl{display: inline-flex; align-items: center; gap: 6px; font-size: 11.5px; color: #B4BCCF;}
.v62 .k63-wb-dot-red{width: 5.5px; height: 5.5px; border-radius: 50%; background: #E55A74; box-shadow: 0 0 7px rgba(229, 90, 116, 0.72); animation: k63DotBreathe 3.2s ease-in-out infinite; flex-shrink: 0;}
.v62 .k63-wb-chev{font-size: 13px; line-height: 1; color: rgba(255, 255, 255, 0.24); flex-shrink: 0;}
.v62 .k63-wb-bento-bot{display: flex; align-items: flex-end; justify-content: space-between; gap: 6px;}
.v62 .k63-wb-val-wrap{display: flex; align-items: baseline; gap: 3px; min-width: 0;}
.v62 .k63-wb-num{font-size: 28px; line-height: 0.98; font-weight: 500; letter-spacing: -0.025em; background: linear-gradient(180deg, #FFFFFF 0%, #D6DDEA 100%); -webkit-background-clip: text; -webkit-text-fill-color: transparent;}
.v62 .k63-wb-unit{font-size: 11px; color: #6E7588;}
.v62 .k63-wb-sub{font-size: 10.5px; color: #7D8498; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; padding-bottom: 2px;}
.v62 .k63-wb-spark{display: inline-flex; align-items: flex-end; gap: 3px; height: 16px; padding-bottom: 2px; flex-shrink: 0;}
.v62 .k63-wb-spark-bar{width: 3px; border-radius: 2px; background: rgba(207, 214, 230, 0.42);}
.v62 .k63-wb-spark-bar-last{width: 3px; border-radius: 2px; background: #F4F6FA; box-shadow: 0 0 6px rgba(244, 246, 250, 0.65);}
.v62 .k63-wb-pips{display: inline-flex; align-items: center; gap: 4px; padding-bottom: 4px; flex-shrink: 0;}
.v62 .k63-wb-pip{width: 5px; height: 5px; border-radius: 50%; border: 1px solid rgba(207, 214, 230, 0.40);}
.v62 .k63-wb-pip-on{width: 5px; height: 5px; border-radius: 50%; background: #E5E8F0; box-shadow: 0 0 6px rgba(229, 232, 240, 0.65);}
.v62 .k63-wb-insight{height: 44px; padding: 0 14px; border-radius: 14px; background: radial-gradient(ellipse 55% 80% at 12% 0%, rgba(244, 246, 250, 0.065), transparent 65%), radial-gradient(ellipse 45% 70% at 92% 100%, rgba(196, 37, 61, 0.075), transparent 65%), linear-gradient(180deg, rgba(22, 23, 31, 0.84) 0%, rgba(12, 12, 18, 0.90) 100%); border: 0.5px solid rgba(255, 255, 255, 0.095); box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.10), 0 8px 22px rgba(0, 0, 0, 0.28); display: flex; align-items: center; justify-content: space-between; gap: 10px;}
.v62 .k63-wb-insight-l{min-width: 0; flex: 1; display: flex; align-items: center; gap: 10px;}
.v62 .k63-wb-insight-ico{width: 22px; height: 22px; border-radius: 50%; background: rgba(255, 255, 255, 0.05); border: 0.5px solid rgba(255, 255, 255, 0.10); box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.14); display: flex; align-items: center; justify-content: center; flex-shrink: 0;}
.v62 .k63-wb-insight-img{width: 13px; height: 13px;}
.v62 .k63-wb-insight-txt{font-size: 12.5px; color: #DCE1EC; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;}
.v62 .k63-wb-panel{border-radius: 16px; padding: 14px 8px 12px; background: radial-gradient(ellipse 55% 80% at 12% 0%, rgba(244, 246, 250, 0.065), transparent 65%), radial-gradient(ellipse 45% 70% at 92% 100%, rgba(196, 37, 61, 0.075), transparent 65%), linear-gradient(180deg, rgba(22, 23, 31, 0.84) 0%, rgba(12, 12, 18, 0.90) 100%); border: 0.5px solid rgba(255, 255, 255, 0.095); box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.10), 0 8px 22px rgba(0, 0, 0, 0.28);}
.v62 .k63-wb-panel-head{display: flex; align-items: center; justify-content: space-between; padding: 0 9px 12px;}
.v62 .k63-wb-title-wrap{display: inline-flex; align-items: center; gap: 7px;}
.v62 .k63-wb-tick{width: 2px; height: 10px; border-radius: 999px; background: rgba(207, 214, 230, 0.45);}
.v62 .k63-wb-title{font-size: 12.5px; font-weight: 500; letter-spacing: 0.08em; color: #E9EDF5;}
.v62 .k63-wb-edit{font-size: 11.5px; color: #8E93A4; padding: 2px 6px;}
.v62 .k63-wb-grid{display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); row-gap: 12px; column-gap: 2px;}
.v62 .k63-wb-tile{height: 76px; border-radius: 13px; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 8px;}
.v62 .k63-wb-tile-dim{opacity: 0.42;}
.v62 .k63-wb-ico-box{position: relative; width: 42px; height: 42px; border-radius: 13px; background: rgba(255, 255, 255, 0.05); border: 0.5px solid rgba(255, 255, 255, 0.10); box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.14), 0 4px 10px rgba(0, 0, 0, 0.26); display: flex; align-items: center; justify-content: center; flex-shrink: 0;}
.v62 .k63-wb-ico-ruby{background: radial-gradient(circle at 84% 16%, rgba(196, 37, 61, 0.16) 0%, transparent 58%), rgba(255, 255, 255, 0.055); border-color: rgba(229, 232, 240, 0.13);}
.v62 .k63-wb-ico{width: 22px; height: 22px;}
.v62 .k63-wb-tag-todo{background: rgba(18, 19, 27, 0.92); border: 0.5px solid rgba(207, 214, 230, 0.22); color: #A6ADBF; border-radius: 999px; font-size: 9px; line-height: 1; padding: 2px 5px; white-space: nowrap; flex-shrink: 0;}
.v62 .k63-wb-tag-pin{position: absolute; top: -5px; right: -8px; z-index: 2;}
.v62 .k63-wb-fname-row{display: flex; align-items: center; gap: 6px; min-width: 0;}
.v62 .k63-wb-fpick-sub{font-size: 9px; color: #7D8498; margin-top: 2px;}
.v62 .k63-wb-tile-lbl{font-size: 11.5px; color: #DCE1EC; line-height: 1.15; text-align: center; white-space: nowrap;}
.v62 .k63-wb-dir-panel{border-radius: 16px; overflow: hidden; background: radial-gradient(ellipse 55% 80% at 12% 0%, rgba(244, 246, 250, 0.065), transparent 65%), radial-gradient(ellipse 45% 70% at 92% 100%, rgba(196, 37, 61, 0.075), transparent 65%), linear-gradient(180deg, rgba(22, 23, 31, 0.84) 0%, rgba(12, 12, 18, 0.90) 100%); border: 0.5px solid rgba(255, 255, 255, 0.095); box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.10), 0 8px 22px rgba(0, 0, 0, 0.28);}
.v62 .k63-wb-dir-row{height: 52px; padding: 0 14px; display: flex; align-items: center; justify-content: space-between; gap: 12px; position: relative;}
.v62 .k63-wb-dir-sep{border-top: 0.5px solid rgba(255, 255, 255, 0.07);}
.v62 .k63-wb-dir-l{display: flex; align-items: center; gap: 12px; flex-shrink: 0;}
.v62 .k63-wb-dir-ico{width: 28px; height: 28px; border-radius: 8.5px; background: rgba(255, 255, 255, 0.05); border: 0.5px solid rgba(255, 255, 255, 0.10); box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.14); display: flex; align-items: center; justify-content: center; flex-shrink: 0;}
.v62 .k63-wb-dir-img{width: 16px; height: 16px;}
.v62 .k63-wb-dir-name{font-size: 14px; font-weight: 500; color: #EEF1F7;}
.v62 .k63-wb-dir-r{min-width: 0; flex: 1; display: flex; align-items: center; justify-content: flex-end; gap: 7px;}
.v62 .k63-wb-dir-sum{font-size: 11.5px; color: #6E7588; white-space: nowrap; overflow: hidden; text-overflow: ellipsis;}
.v62 .k63-wb-mask{position: fixed; inset: 0; z-index: 60; display: flex; flex-direction: column; justify-content: flex-end;}
.v62 .k63-wb-backdrop{position: absolute; inset: 0; background: rgba(0, 0, 0, 0.78);}
.v62 .k63-wb-sheet{position: relative; z-index: 1; max-height: 82vh; border-radius: 22px 22px 0 0; overflow: hidden; display: flex; flex-direction: column; background: radial-gradient(ellipse 75% 40% at 18% 0%, rgba(196, 37, 61, 0.18), transparent 68%), linear-gradient(180deg, #13131B 0%, #0B0B10 100%); border-top: 0.5px solid rgba(255, 255, 255, 0.13); box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.14);}
.v62 .k63-wb-sheet-fixed{height: 76vh; max-height: 76vh; box-sizing: border-box;}
.v62 .k63-wb-handle{width: 34px; height: 3.5px; border-radius: 999px; background: rgba(255, 255, 255, 0.18); margin: 8px auto 0; flex-shrink: 0;}
.v62 .k63-wb-shead{padding: 12px 16px; border-bottom: 0.5px solid rgba(255, 255, 255, 0.07); display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-shrink: 0;}
.v62 .k63-wb-shead-l{display: flex; align-items: center; gap: 10px;}
.v62 .k63-wb-stitle{font-size: 15px; font-weight: 500; color: #F4F6FA;}
.v62 .k63-wb-sclose{width: 26px; height: 26px; border-radius: 999px; background: rgba(255, 255, 255, 0.08); color: #CFD6E6; font-size: 12px; display: flex; align-items: center; justify-content: center; flex-shrink: 0;}
.v62 .k63-wb-sscroll{min-height: 0; max-height: 66vh; flex: 1;}
.v62 .k63-wb-sheet-fixed .k63-wb-sscroll{height: 0; max-height: none; flex: 1;}
.v62 .k63-wb-sbody{padding: 14px 16px 20px; display: flex; flex-direction: column; gap: 10px;}
.v62 .k63-wb-sfoot{padding: 10px 16px calc(12px + var(--safe-b, 12px)); border-top: 0.5px solid rgba(255, 255, 255, 0.08); background: rgba(11, 11, 16, 0.96); flex-shrink: 0;}
.v62 .k63-wb-fsec-head{display: flex; align-items: center; justify-content: space-between; margin: 12px 0 7px;}
.v62 .k63-wb-fsec-first{margin-top: 2px;}
.v62 .k63-wb-fsec-l{display: flex; align-items: center; gap: 7px;}
.v62 .k63-wb-fsec-name{font-size: 12px; font-weight: 500; color: #DCE1EC;}
.v62 .k63-wb-fsec-cnt{font-size: 10.5px; color: #7D8498;}
.v62 .k63-appr-tab{padding: 8px 4px; border-radius: 12px; text-align: center; font-size: 11.5px; font-weight: 500; background: rgba(255, 255, 255, 0.055); border: 0.5px solid rgba(255, 255, 255, 0.11); color: #CFD6E6; white-space: nowrap;}
.v62 .k63-appr-tab-on{background: linear-gradient(180deg, rgba(196, 37, 61, 0.28) 0%, rgba(140, 19, 39, 0.22) 100%); border: 0.5px solid rgba(224, 100, 120, 0.58); color: #FFF5F7; font-weight: 600;}
.v62 .k63-appr-badge-void{padding: 2px 6px; border-radius: 6px; font-size: 10px; font-weight: 500; background: rgba(255, 255, 255, 0.08); color: #CFD6E6;}
.v62 .k63-appr-badge-swap{padding: 2px 6px; border-radius: 6px; font-size: 10px; font-weight: 500; background: rgba(207, 214, 230, 0.14); color: #EEF1F7;}
.v62 .k63-appr-badge-gift{padding: 2px 6px; border-radius: 6px; font-size: 10px; font-weight: 500; background: rgba(196, 37, 61, 0.22); color: #F08093;}
.v62 .k63-appr-badge-wine{padding: 2px 6px; border-radius: 6px; font-size: 10px; font-weight: 500; background: rgba(108, 175, 255, 0.16); color: #A6D0FF;}
.v62 .k63-appr-btn-no{flex: 1; padding: 9px 10px; border-radius: 999px; background: rgba(255, 255, 255, 0.07); border: 0.5px solid rgba(255, 255, 255, 0.16); color: #DCE1EC; font-size: 12px; font-weight: 500; text-align: center;}
.v62 .k63-appr-btn-ok{flex: 1; padding: 9px 10px; border-radius: 999px; background: linear-gradient(180deg, #C4253D 0%, #8C1327 100%); border: 0.5px solid rgba(255, 160, 175, 0.32); color: #FFF5F7; font-size: 12px; font-weight: 600; text-align: center;}
.v62 .k63-appr-btn-dis{opacity: 0.5;}
.v62 .k63-wb-slist{border-radius: 15px; overflow: hidden; background: rgba(255, 255, 255, 0.035); border: 0.5px solid rgba(255, 255, 255, 0.085);}
.v62 .k63-wb-frow{min-height: 62px; padding: 10px 12px; display: flex; align-items: center; gap: 12px;}
.v62 .k63-wb-frow-sep{border-top: 0.5px solid rgba(255, 255, 255, 0.065);}
.v62 .k63-wb-fmain{flex: 1; min-width: 0;}
.v62 .k63-wb-fname{font-size: 14px; font-weight: 500; color: #F1F3F8; line-height: 1.25;}
.v62 .k63-wb-fdesc{font-size: 11.5px; color: #7E859A; margin-top: 3px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis;}
.v62 .k63-wb-pin{width: 30px; height: 30px; border-radius: 9px; border: 0.5px solid rgba(255, 255, 255, 0.10); background: rgba(255, 255, 255, 0.04); display: flex; align-items: center; justify-content: center; flex-shrink: 0;}
.v62 .k63-wb-pin-on{background: rgba(244, 246, 250, 0.13); border-color: rgba(244, 246, 250, 0.26);}
.v62 .k63-wb-pin-img{width: 14px; height: 14px;}
.v62 .k63-wb-fgrid{display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 8px;}
.v62 .k63-wb-fpick{padding: 9px 6px; border-radius: 11px; background: rgba(255, 255, 255, 0.04); border: 0.5px solid rgba(255, 255, 255, 0.08); color: #8E93A4; font-size: 11.5px; text-align: center;}
.v62 .k63-wb-fpick-on{background: rgba(244, 246, 250, 0.12); border-color: rgba(244, 246, 250, 0.34); color: #F4F6FA; font-weight: 500;}
.v62 .k63-wb-btn-plat{width: 100%; padding: 10px 14px; border-radius: 12px; background: linear-gradient(180deg, #F6F8FC 0%, #D8DEE9 100%); color: #060609; font-size: 13px; font-weight: 500; text-align: center;}
.v62 .k63-wb-empty{padding: 26px 14px; border-radius: 15px; background: rgba(255, 255, 255, 0.03); border: 0.5px solid rgba(255, 255, 255, 0.07); text-align: center; font-size: 12.5px; color: #6E7588;}
.v62 .k63-wb-pr-row{padding: 12px 14px; display: flex; align-items: center; justify-content: space-between; gap: 12px;}
.v62 .k63-wb-pr-chips{display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 7px; padding: 0 14px 12px;}
.v62 .k63-wb-pr-chip{padding: 8px 6px; border-radius: 10px; background: rgba(255, 255, 255, 0.05); border: 0.5px solid rgba(255, 255, 255, 0.09); color: #CFD6E6; font-size: 11.5px; text-align: center;}
.v62 .k63-wb-pr-chip-on{background: linear-gradient(180deg, #F6F8FC 0%, #D8DEE9 100%); color: #060609; font-weight: 500; border-color: transparent;}
.v62 .k63-wb-tog{width: 40px; height: 22px; border-radius: 999px; background: rgba(255, 255, 255, 0.16); padding: 2px; display: flex; align-items: center; justify-content: flex-start; flex-shrink: 0;}
.v62 .k63-wb-tog-on{background: #CFD6E6; justify-content: flex-end;}
.v62 .k63-wb-tog-knob{width: 18px; height: 18px; border-radius: 50%; background: #FFFFFF;}
.v62 .k63-wb-tog-knob-on{width: 18px; height: 18px; border-radius: 50%; background: #060609;}
.v62 .dev-narrow .k63-wb-bento-card{padding: 10px 11px; gap: 8px;}
.v62 .dev-narrow .k63-wb-num{font-size: 24px;}
.v62 .dev-narrow .k63-wb-dir-row{height: 46px;}
.v62 .dev-narrow .k63-wb-tile{height: 68px; gap: 6px;}
.v62 .dev-narrow .k63-wb-ico-box{width: 38px; height: 38px; border-radius: 12px;}
.v62 .dev-narrow .k63-wb-ico{width: 20px; height: 20px;}
.v62 .dev-compact .k63-wb-bento-card{padding: 10px 12px; gap: 7px;}
.v62 .dev-compact .k63-wb-tile{height: 66px; gap: 6px;}
/* 1.3.0 Slice 6B：登录页首态三按钮 + 验证码切换 + 右下角「其他」与多店选择全暗黑弹层（90/8/2，零黄色） */
.v62 .k63-lg-stack{display: flex; flex-direction: column; gap: 11px;}
.v62 .k63-lg-btn-plat{width: 100%; height: 50px; border-radius: 999px; background: linear-gradient(180deg, #F6F8FC 0%, #D8DEE9 100%); color: #060609; font-size: 14.5px; font-weight: 600; letter-spacing: 0.04em; display: flex; align-items: center; justify-content: center; border: none; padding: 0; margin: 0; line-height: 50px; box-shadow: 0 8px 24px rgba(229, 232, 240, 0.14);}
.v62 .k63-lg-btn-plat::after{border: none;}
.v62 .k63-lg-btn-plat:active{transform: scale(0.985);}
.v62 .k63-lg-btn-glass{width: 100%; height: 50px; border-radius: 999px; background: rgba(255, 255, 255, 0.055); border: 0.5px solid rgba(229, 232, 240, 0.18); color: #E5E8F0; font-size: 14px; font-weight: 500; letter-spacing: 0.04em; display: flex; align-items: center; justify-content: center; box-sizing: border-box;}
.v62 .k63-lg-btn-glass:active{transform: scale(0.985); background: rgba(255, 255, 255, 0.09);}
.v62 .k63-lg-code-btn{font-size: 11.5px; color: #CFD6E6; padding: 5px 10px; border-radius: 999px; background: rgba(255, 255, 255, 0.08); border: 0.5px solid rgba(229, 232, 240, 0.18); flex-shrink: 0; white-space: nowrap;}
.v62 .k63-lg-code-btn-off{color: #6B7287; background: rgba(255, 255, 255, 0.04); border-color: rgba(255, 255, 255, 0.08);}
.v62 .k63-lg-sub-row{display: flex; align-items: center; justify-content: space-between; padding: 2px 6px 6px;}
.v62 .k63-lg-sub-link{font-size: 12px; color: #9DA4B8; padding: 4px 2px; background: transparent; border: none; line-height: 1.4; margin: 0;}
.v62 .k63-lg-sub-link::after{border: none;}
.v62 .k63-lg-sub-mid{font-size: 11.5px; color: #CFD6E6; padding: 4px 6px;}
.v62 .k63-lg-foot-bar{display: flex; align-items: center; justify-content: flex-end;}
.v62 .k63-lg-other-btn{font-size: 11.5px; color: #9DA4B8; padding: 6px 12px; border-radius: 999px; background: rgba(255, 255, 255, 0.04); border: 0.5px solid rgba(255, 255, 255, 0.1);}
.v62 .k63-lg-sheet-mask{position: fixed; inset: 0; z-index: 60; background: rgba(0, 0, 0, 0.72); display: flex; align-items: flex-end;}
.v62 .k63-lg-sheet{width: 100%; background: linear-gradient(180deg, #14151D 0%, #0A0B10 100%); border-top: 0.5px solid rgba(229, 232, 240, 0.16); border-radius: 24px 24px 0 0; padding: 14px 18px 20px; box-sizing: border-box;}
.v62 .k63-lg-sheet-grab{width: 34px; height: 3.5px; border-radius: 999px; background: rgba(255, 255, 255, 0.18); margin: 0 auto 12px;}
.v62 .k63-lg-sheet-title{font-size: 15px; font-weight: 600; color: #F4F6FA; margin-bottom: 4px;}
.v62 .k63-lg-sheet-sub{font-size: 11.5px; color: #8E93A4; margin-bottom: 14px; display: block;}
.v62 .k63-lg-sheet-list{display: flex; flex-direction: column; gap: 10px;}
.v62 .k63-lg-sheet-scroll{max-height: 62vh; width: 100%;}
.v62 .k63-lg-repick{margin-top: 8px; padding: 9px 14px; border-radius: 12px; background: rgba(207, 214, 230, 0.08); border: 0.5px solid rgba(207, 214, 230, 0.24); color: #E5E8F0; font-size: 12px; text-align: center;}
.v62 .k63-lg-sheet-opt{padding: 14px 16px; border-radius: 14px; background: rgba(255, 255, 255, 0.045); border: 0.5px solid rgba(229, 232, 240, 0.14); display: flex; align-items: center; justify-content: space-between; gap: 10px;}
.v62 .k63-lg-shop-opt{min-height: 76px; padding: 18px 16px; box-sizing: border-box;}
.v62 .k63-lg-sheet-opt-main{display: flex; flex-direction: column; gap: 3px; min-width: 0; flex: 1;}
.v62 .k63-lg-sheet-opt-t{font-size: 14px; font-weight: 500; color: #F4F6FA;}
.v62 .k63-lg-sheet-opt-d{font-size: 11px; color: #8E93A4;}
.v62 .k63-lg-sheet-opt-arr{font-size: 16px; color: #CFD6E6; flex-shrink: 0;}
.v62 .k63-lg-sheet-cancel{margin-top: 12px; height: 44px; border-radius: 999px; background: rgba(255, 255, 255, 0.05); border: 0.5px solid rgba(255, 255, 255, 0.08); color: #9DA4B8; font-size: 13px; display: flex; align-items: center; justify-content: center;}
.v62 .dev-compact .k63-lg-btn-plat, .v62 .dev-compact .k63-lg-btn-glass{height: 44px; line-height: 44px; font-size: 13.5px;}
.v62 .dev-compact .k63-lg-stack{gap: 8px;}
/* 1.5.0 Slice 6 (#14/#15)：分类图标图片 + 店员端/客人端分类商品 4 种布局模式（1=小图 2=商品大图 3=两列图 4=无图） */
.v62 .k63-ord-cat-inner{display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 4px;}
.v62 .k63-ord-cat-ico{width: 24px; height: 24px; border-radius: 7px; border: 0.5px solid rgba(255, 255, 255, 0.14); background: rgba(255, 255, 255, 0.04); display: block; flex-shrink: 0;}
.v62 .k63-ord-cat-txt{line-height: 1.25; word-break: break-all;}
.v62 .k63-ord-sec-head{padding: 10px 12px 4px; display: flex; align-items: center; justify-content: space-between; gap: 8px;}
.v62 .k63-ord-sec-l{display: flex; align-items: center; gap: 6px; min-width: 0;}
.v62 .k63-ord-sec-ico{width: 18px; height: 18px; border-radius: 5px; border: 0.5px solid rgba(255, 255, 255, 0.14); display: block; flex-shrink: 0;}
.v62 .k63-ord-list-sm{padding: 6px 10px 16px; display: flex; flex-direction: column; gap: 8px;}
.v62 .k63-ord-card-sm{border-radius: 14px; background: #13141C; border: 0.5px solid rgba(255, 255, 255, 0.085); padding: 8px; display: flex; align-items: stretch; gap: 10px;}
.v62 .k63-ord-thumb-sm{position: relative; width: 64px; height: 64px; border-radius: 11px; overflow: hidden; display: flex; align-items: center; justify-content: center; flex-shrink: 0;}
.v62 .k63-ord-emblem-sm{width: 32px; height: 32px; border-radius: 50%; border: 0.5px solid rgba(255, 255, 255, 0.18); background: rgba(0, 0, 0, 0.3); display: flex; align-items: center; justify-content: center;}
.v62 .k63-ord-emblem-ch-sm{font-size: 14px; color: rgba(244, 246, 250, 0.9); font-weight: 500; line-height: 1;}
.v62 .k63-ord-info-sm{flex: 1; min-width: 0; display: flex; flex-direction: column; justify-content: space-between; gap: 4px;}
.v62 .k63-ord-tags-row{display: flex; align-items: center; flex-wrap: wrap; gap: 4px; margin-top: 2px;}
.v62 .k63-ord-tag-grp{font-size: 8.5px; line-height: 1.2; padding: 1.5px 5px; border-radius: 99px; background: rgba(240, 110, 202, 0.2); border: 0.5px solid rgba(240, 110, 202, 0.48); color: #FFD0F1;}
.v62 .k63-ord-tag-spec{font-size: 8.5px; line-height: 1.2; padding: 1.5px 5px; border-radius: 99px; background: rgba(255, 255, 255, 0.06); border: 0.5px solid rgba(255, 255, 255, 0.14); color: #CFD6E6;}
.v62 .k63-ord-tag-dim{font-size: 8.5px; line-height: 1.2; padding: 1.5px 5px; border-radius: 99px; background: rgba(196, 37, 61, 0.18); border: 0.5px solid rgba(196, 37, 61, 0.42); color: #FF8DA3;}
.v62 .k63-ord-spec-tag-dim{background: rgba(196, 37, 61, 0.82); border-color: rgba(255, 141, 163, 0.45); color: #FFFFFF;}
.v62 .k63-ord-list-lg{padding: 6px 10px 18px; display: flex; flex-direction: column; gap: 10px;}
.v62 .k63-ord-card-lg{border-radius: 16px; background: #13141C; border: 0.5px solid rgba(255, 255, 255, 0.09); overflow: hidden; display: flex; flex-direction: column;}
.v62 .k63-ord-img-lg{position: relative; height: 152px; overflow: hidden; display: flex; align-items: center; justify-content: center;}
.v62 .k63-ord-info-lg{padding: 10px 12px 11px; display: flex; flex-direction: column; gap: 6px;}
.v62 .k63-ord-name-lg{font-size: 14px; font-weight: 600; color: #F5F7FC; line-height: 1.3;}
.v62 .k63-ord-list-noimg{padding: 4px 10px 14px; display: flex; flex-direction: column; gap: 6px;}
.v62 .k63-ord-card-noimg{border-radius: 12px; background: #13141C; border: 0.5px solid rgba(255, 255, 255, 0.075); padding: 9px 11px; display: flex; align-items: center; justify-content: space-between; gap: 10px;}
.v62 .k63-ord-noimg-main{flex: 1; min-width: 0;}
.v62 .k63-ord-noimg-r{display: flex; align-items: center; gap: 8px; flex-shrink: 0;}
.v62 .k63-guest-cat-tab{display: inline-flex; align-items: center; gap: 5px; padding-bottom: 6px; font-size: 12px; flex-shrink: 0;}
.v62 .k63-guest-cat-ico{width: 18px; height: 18px; border-radius: 5px; border: 0.5px solid rgba(255, 255, 255, 0.16); display: block; flex-shrink: 0;}
.v62 .k63-guest-sec{display: block;}
.v62 .k63-guest-sec-head{display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 2px 0 8px;}
.v62 .k63-guest-sec-l{display: flex; align-items: center; gap: 6px; min-width: 0;}
.v62 .k63-guest-sec-ico{width: 20px; height: 20px; border-radius: 6px; border: 0.5px solid rgba(255, 255, 255, 0.15); display: block; flex-shrink: 0;}
.v62 .k63-guest-sec-title{font-size: 13px; font-weight: 600; color: #E5E8F0; letter-spacing: 0.02em;}
.v62 .k63-guest-sec-cnt{font-size: 10px; color: #6A6E80;}
.v62 .k63-guest-list-sm{display: flex; flex-direction: column; gap: 10px;}
.v62 .k63-guest-card-sm{padding: 10px; border-radius: 16px; background: #12131B; border: 0.5px solid rgba(255, 255, 255, 0.08); display: flex; align-items: stretch; gap: 11px;}
.v62 .k63-guest-thumb-sm{position: relative; width: 68px; height: 68px; border-radius: 12px; overflow: hidden; display: flex; align-items: center; justify-content: center; flex-shrink: 0;}
.v62 .k63-guest-img{width: 100%; height: 100%; display: block;}
.v62 .k63-guest-list-lg{display: flex; flex-direction: column; gap: 12px;}
.v62 .k63-guest-card-lg{border-radius: 18px; background: #12131B; border: 0.5px solid rgba(255, 255, 255, 0.085); overflow: hidden; display: flex; flex-direction: column;}
.v62 .k63-guest-hero-lg{position: relative; height: 168px; overflow: hidden; display: flex; align-items: center; justify-content: center;}
.v62 .k63-guest-body-lg{padding: 11px 13px 12px; display: flex; flex-direction: column; gap: 6px;}
.v62 .k63-guest-grid-2{display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px;}
.v62 .k63-guest-card-2{border-radius: 16px; background: #12131B; border: 0.5px solid rgba(255, 255, 255, 0.085); overflow: hidden; display: flex; flex-direction: column;}
.v62 .k63-guest-hero-2{position: relative; height: 104px; overflow: hidden; display: flex; align-items: center; justify-content: center;}
.v62 .k63-guest-body-2{padding: 9px 10px 10px; display: flex; flex-direction: column; flex: 1; justify-content: space-between; gap: 6px;}
.v62 .k63-guest-list-noimg{display: flex; flex-direction: column; gap: 12px;}
.v62 .k63-guest-row-noimg{padding-bottom: 12px; border-bottom: 0.5px solid rgba(255, 255, 255, 0.06); display: flex; align-items: center; justify-content: space-between; gap: 12px;}
.v62 .k63-guest-badge-l{position: absolute; left: 7px; top: 7px; font-size: 9px; line-height: 1.2; padding: 2px 6px; border-radius: 99px; background: rgba(196, 37, 61, 0.85); color: #FFFFFF;}
.v62 .k63-guest-badge-r{position: absolute; right: 7px; top: 7px; font-size: 9px; line-height: 1.2; padding: 2px 6px; border-radius: 99px; background: rgba(9, 9, 13, 0.76); border: 0.5px solid rgba(255, 255, 255, 0.18); color: #DCE2EE;}
/* 1.5.1 看板实收脉搏：横轴刻度迁出 Canvas 改原生 DOM 渲染（防小程序拉伸压缩/小数号模糊）+ 骨架加载态 + 胶囊行定高防抖 */
.v62 .k63-cmp-row{min-height: 24px;}
.v62 .k63-pulse-stage{position: relative; width: 100%; display: flex; flex-direction: column; touch-action: none;}
.v62 .k63-pulse-stage-grow{flex: 1 1 auto; max-height: 220px; min-height: 88px;}
.v62 .dev-compact .k63-pulse-stage-grow{min-height: 74px;}
.v62 .dev-tall .k63-pulse-stage-grow{min-height: 98px;}
.v62 .k63-pulse-stage .k63-canvas-wrap{height: 60px; min-height: 60px;}
.v62 .dev-compact .k63-pulse-stage .k63-canvas-wrap{height: 54px; min-height: 54px;}
.v62 .dev-tall .k63-pulse-stage .k63-canvas-wrap{height: 72px; min-height: 72px;}
.v62 .k63-pulse-stage.k63-pulse-stage-grow .k63-canvas-wrap, .v62 .dev-compact .k63-pulse-stage-grow .k63-canvas-wrap, .v62 .dev-tall .k63-pulse-stage-grow .k63-canvas-wrap{flex: 1 1 auto; height: auto;}
.v62 .k63-pulse-axis{position: relative; flex-shrink: 0; height: 16px; margin: 2px 16px 0;}
.v62 .k63-pulse-axis-lbl{position: absolute; top: 0; transform: translateX(-50%); font-size: 10.5px; line-height: 16px; font-weight: 400; color: #7D8498; white-space: nowrap; font-variant-numeric: tabular-nums; pointer-events: none;}
.v62 .dev-narrow .k63-pulse-axis-lbl{font-size: 10px;}
.v62 .k63-pulse-axis-lbl-on{color: #CFD6E6; font-weight: 500;}
.v62 .k63-pulse-axis-lbl-fut{color: #454A5B;}
.v62 .k63-pulse-skel{position: absolute; left: 0; right: 0; top: 0; bottom: 0; display: flex; flex-direction: column; justify-content: flex-end; padding: 12px 16px 2px; gap: 10px; pointer-events: none; z-index: 4;}
.v62 .k63-pulse-skel-rail{width: 100%; height: 2px; border-radius: 99px; background: rgba(255, 255, 255, 0.08);}
.v62 .k63-pulse-skel-ticks{display: flex; align-items: center; justify-content: space-between; height: 14px;}
.v62 .k63-pulse-skel-tick{width: 28px; height: 8px; border-radius: 4px; background: rgba(255, 255, 255, 0.07);}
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


# ---- 0.9.1 以后直接改在 k63.css 里、没回填到上面的母本和 TUNING 的那些规则（2026-12-17 收回脚本）----
# 0.9.0 / 0.9.1（看板焕新）时看板的间距、字号、对比胶囊、脉搏卡、底卡双拼等是直接改在 k63.css 里的，母本没改，
# 以后谁一跑本脚本就会把它们冲回母本的老样子。这里照线上在用的 k63.css 逐段换回去：左边是母本生成的，右边是线上的。
# 每一段必须在生成结果里正好出现一次，对不上就报错、不写文件（说明母本或 TUNING 动过，要先看清楚再改这张表）。
# 母本（1kb_v63_studio.html）已退为历史参考，不再改它；看板以后要调，直接改这张表或 TUNING，再重新生成。
LIVE_FIXES = [
    # 1
    ('''    pointer-events: none; z-index: 0;}
.v62 .k63-board{flex: 1; overflow-y: auto; padding: 4px var(--k63-px, 20px) 10px; display: flex; flex-direction: column;}
.v62 .k63-board-foot{margin-top: auto; padding-top: 0; flex-shrink: 0;}
.v62 .k63-hero{margin-bottom: 11px; flex-shrink: 0;}''',
     '''    pointer-events: none; z-index: 0;}
.v62 .k63-board{flex: 1; overflow-y: auto; padding: 4px var(--k63-px, 20px) 12px; display: flex; flex-direction: column; gap: 9px;}
.v62 .k63-board-foot{margin-top: 0; padding-top: 0; flex-shrink: 0;}
.v62 .k63-hero{margin-bottom: 0; flex-shrink: 0;}'''),
    # 2
    ('''.v62 .k63-range-pill-on{background: var(--k63-platinum); color: var(--k63-obsidian); font-weight: 600;}
.v62 .k63-hero-main{display: flex; align-items: stretch; justify-content: space-between; margin-top: 12px; gap: 12px;}''',
     '''.v62 .k63-range-pill-on{background: var(--k63-platinum); color: var(--k63-obsidian); font-weight: 600;}
.v62 .k63-hero-main{display: flex; align-items: stretch; justify-content: space-between; margin-top: 6px; gap: 12px;}'''),
    # 3
    ('''    display: flex; flex-direction: column; justify-content: space-between;}
.v62 .k63-hero-kicker{display: inline-flex; align-items: center; gap: 4px; font-size: 12px; line-height: 16px; height: 16px; letter-spacing: 0.02em; color: var(--k63-muted); margin-bottom: 6px;}''',
     '''    display: flex; flex-direction: column; justify-content: space-between;}
.v62 .k63-hero-kicker{display: inline-flex; align-items: center; gap: 4px; font-size: 11.5px; line-height: 15px; height: 15px; letter-spacing: 0.02em; color: var(--k63-muted); margin-bottom: 4px;}'''),
    # 4
    ('''.v62 .dev-narrow .k63-runner-amt{font-size: 14.5px;}
.v62 .dev-narrow .k63-cmp-chip{padding: 5.5px 7px; font-size: 10px;}
.v62 .dev-narrow .k63-cmp-val{font-size: 11px;}
.v62 .dev-compact .k63-hero{margin-bottom: 8px;}
.v62 .dev-compact .k63-hero-main{margin-top: 8px;}
.v62 .dev-compact .k63-ch-card{margin-top: 9px;}
.v62 .dev-compact .k63-canvas-wrap{height: 92px;}
.v62 .dev-tall .k63-canvas-wrap{height: 132px;}
.v62 .dev-tall .k63-hero{margin-bottom: 14px;}
.v62 .dev-tall .k63-ch-card{margin-top: 14px;}''',
     '''.v62 .dev-narrow .k63-runner-amt{font-size: 14.5px;}
.v62 .dev-narrow .k63-cmp-chip{padding: 3px 7px; font-size: 9.5px;}
.v62 .dev-narrow .k63-cmp-val{font-size: 10px;}
.v62 .dev-compact .k63-hero{margin-bottom: 0;}
.v62 .dev-compact .k63-hero-main{margin-top: 4px;}
.v62 .dev-compact .k63-ch-card{margin-top: 4px;}
.v62 .dev-compact .k63-canvas-wrap{height: 68px; min-height: 68px;}
.v62 .dev-tall .k63-canvas-wrap{height: 88px; min-height: 88px;}
.v62 .dev-tall .k63-hero{margin-bottom: 0;}
.v62 .dev-tall .k63-ch-card{margin-top: 6px;}'''),
    # 5
    ('''    display: flex; flex-direction: column; justify-content: space-between; align-items: flex-end;}
.v62 .k63-topup-kicker{display: inline-flex; align-items: center; gap: 3px; font-size: 12px; line-height: 16px; height: 16px; color: var(--k63-muted);}''',
     '''    display: flex; flex-direction: column; justify-content: space-between; align-items: flex-end;}
.v62 .k63-topup-kicker{display: inline-flex; align-items: center; gap: 3px; font-size: 11.5px; line-height: 15px; height: 15px; color: var(--k63-muted); margin-bottom: 4px;}'''),
    # 6
    ('''  }
.v62 .k63-ch-card{margin-top: 12px; border-radius: 18px; position: relative;''',
     '''  }
.v62 .k63-ch-card{margin-top: 5px; border-radius: 16px; position: relative;'''),
    # 7
    ('''.v62 .k63-ch-pri{display: grid; grid-template-columns: repeat(2, 1fr);}
.v62 .k63-ch-pri-cell{padding: 11px 14px 10.5px; position: relative; transition: background 0.18s ease;}''',
     '''.v62 .k63-ch-pri{display: grid; grid-template-columns: repeat(2, 1fr);}
.v62 .k63-ch-pri-cell{padding: 8px 12px 7px; position: relative; transition: background 0.18s ease;}'''),
    # 8
    ('''.v62 .k63-ch-pri-pct{font-size: 10.5px; color: var(--k63-dim);}
.v62 .k63-ch-pri-val{margin-top: 4px; font-size: 19.5px; line-height: 1.12; font-weight: 500; letter-spacing: -0.02em;''',
     '''.v62 .k63-ch-pri-pct{font-size: 10.5px; color: var(--k63-dim);}
.v62 .k63-ch-pri-val{margin-top: 2px; font-size: 17px; line-height: 1.1; font-weight: 500; letter-spacing: -0.02em;'''),
    # 9
    ('''    -webkit-background-clip: text; -webkit-text-fill-color: transparent;}
.v62 .k63-ch-track{margin-top: 8px; height: 2.5px; border-radius: 99px; background: rgba(255, 255, 255, 0.065); overflow: hidden; position: relative;}''',
     '''    -webkit-background-clip: text; -webkit-text-fill-color: transparent;}
.v62 .k63-ch-track{margin-top: 5px; height: 2px; border-radius: 99px; background: rgba(255, 255, 255, 0.065); overflow: hidden; position: relative;}'''),
    # 10
    ('''.v62 .k63-ch-sec{display: grid; grid-template-columns: repeat(3, 1fr); border-top: 0.5px solid var(--k63-border-hair); background: rgba(255, 255, 255, 0.018);}
.v62 .k63-ch-sec-cell{padding: 9px 13px 9.5px; display: flex; flex-direction: column; gap: 3px; transition: background 0.18s ease;}''',
     '''.v62 .k63-ch-sec{display: grid; grid-template-columns: repeat(3, 1fr); border-top: 0.5px solid var(--k63-border-hair); background: rgba(255, 255, 255, 0.018);}
.v62 .k63-ch-sec-cell{padding: 7px 11px 7px; display: flex; flex-direction: column; gap: 2px; transition: background 0.18s ease;}'''),
    # 11
    ('''.v62 .k63-ch-sec-cell:hover{background: rgba(255, 255, 255, 0.025);}
.v62 .k63-ch-sec-name{font-size: 10.5px; color: #9EA6BA; white-space: nowrap;}
.v62 .k63-ch-sec-val{font-size: 14.5px; font-weight: 500; color: #E5E9F2; letter-spacing: -0.015em;}''',
     '''.v62 .k63-ch-sec-cell:hover{background: rgba(255, 255, 255, 0.025);}
.v62 .k63-ch-sec-name{font-size: 10px; color: #9EA6BA; white-space: nowrap;}
.v62 .k63-ch-sec-val{font-size: 13.5px; font-weight: 500; color: #E5E9F2; letter-spacing: -0.015em;}'''),
    # 12
    ('''.v62 .k63-ch-mini-fill{height: 100%; border-radius: 99px; transition: width 0.65s cubic-bezier(0.22, 1, 0.36, 1);}
.v62 .k63-pulse-card{position: relative; padding: 12px 14px 10px; border-radius: 18px;''',
     '''.v62 .k63-ch-mini-fill{height: 100%; border-radius: 99px; transition: width 0.65s cubic-bezier(0.22, 1, 0.36, 1);}
.v62 .k63-pulse-card{position: relative; padding: 9px 12px 8px; border-radius: 16px;'''),
    # 13
    ('''    box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.09);
    margin-bottom: 11px;
    flex: 1; min-height: 182px; max-height: 265px;''',
     '''    box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.09);
    margin-bottom: 0;
    flex: 0 0 auto;'''),
    # 14
    ('''    display: flex; flex-direction: column;}
.v62 .k63-pulse-head{display: flex; align-items: center; justify-content: space-between; font-size: 12px; color: var(--k63-muted); margin-bottom: 8px; gap: 6px;}''',
     '''    display: flex; flex-direction: column;}
.v62 .k63-pulse-head{display: flex; align-items: center; justify-content: space-between; font-size: 11.5px; color: var(--k63-muted); margin-bottom: 5px; gap: 6px;}'''),
    # 15
    ('''.v62 .k63-pulse-readout-down{color: var(--k63-crimson-soft);}
.v62 .k63-cmp-row{display: flex; align-items: center; gap: 7px; margin-bottom: 8px;}
.v62 .k63-cmp-chip{flex: 1; display: inline-flex; align-items: center; justify-content: space-between; gap: 4px;
    padding: 6px 10px; border-radius: 10px; border: 0.5px solid rgba(255, 255, 255, 0.06);
    background: rgba(255, 255, 255, 0.02); color: var(--k63-muted); font-size: 10.5px;''',
     '''.v62 .k63-pulse-readout-down{color: var(--k63-crimson-soft);}
.v62 .k63-cmp-row{display: flex; align-items: center; flex-wrap: wrap; gap: 6px; margin-bottom: 7px;}
.v62 .k63-cmp-chip{flex: 0 0 auto; display: inline-flex; align-items: center; justify-content: space-between; gap: 5px;
    padding: 3.5px 8px; border-radius: 999px; border: 0.5px solid rgba(255, 255, 255, 0.07);
    background: rgba(255, 255, 255, 0.025); color: var(--k63-muted); font-size: 10px;'''),
    # 16
    ('''     font-family: inherit; white-space: nowrap; transition: all 0.16s ease;}
.v62 .k63-cmp-chip-on{border-color: rgba(229, 232, 240, 0.22); background: rgba(255, 255, 255, 0.055); color: var(--k63-silver);}
.v62 .k63-cmp-dash{display: inline-block; width: 8px; height: 0; border-top: 1.2px dashed rgba(207, 214, 230, 0.25); margin-right: 4px; vertical-align: middle;}''',
     '''     font-family: inherit; white-space: nowrap; transition: all 0.16s ease;}
.v62 .k63-cmp-chip-on{border-color: rgba(229, 232, 240, 0.22); background: rgba(255, 255, 255, 0.06); color: var(--k63-silver);}
.v62 .k63-cmp-dash{display: inline-block; width: 7px; height: 0; border-top: 1.2px dashed rgba(207, 214, 230, 0.25); margin-right: 4px; vertical-align: middle;}'''),
    # 17
    ('''.v62 .k63-cmp-chip-on .k63-cmp-dash{border-top-color: rgba(229, 232, 240, 0.85);}
.v62 .k63-cmp-val{font-size: 11.5px; font-weight: 500; color: var(--k63-platinum);}''',
     '''.v62 .k63-cmp-chip-on .k63-cmp-dash{border-top-color: rgba(229, 232, 240, 0.85);}
.v62 .k63-cmp-val{font-size: 10.5px; font-weight: 600; color: var(--k63-platinum);}'''),
    # 18
    ('''.v62 .k63-cmp-pct{font-size: 9.5px; color: var(--k63-muted); margin-left: 3px;}
.v62 .k63-canvas-wrap{position: relative; width: 100%; flex: 1; min-height: 92px; cursor: crosshair; touch-action: none;}''',
     '''.v62 .k63-cmp-pct{font-size: 9.5px; color: var(--k63-muted); margin-left: 3px;}
.v62 .k63-canvas-wrap{position: relative; width: 100%; height: 74px; min-height: 74px; cursor: crosshair; touch-action: none;}'''),
    # 19
    ('''.v62 .k63-pulse-foot{display: flex; align-items: center; justify-content: space-between;
    margin-top: 6px; padding-top: 8px; border-top: 0.5px solid rgba(255, 255, 255, 0.055);
    font-size: 10.5px; color: var(--k63-dim);}''',
     '''.v62 .k63-pulse-foot{display: flex; align-items: center; justify-content: space-between;
    margin-top: 4px; padding-top: 6px; border-top: 0.5px solid rgba(255, 255, 255, 0.055);
    font-size: 10px; color: var(--k63-dim);}'''),
    # 20
    ('''    box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.095), 0 8px 22px rgba(0, 0, 0, 0.24);
    overflow: hidden;}''',
     '''    box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.095), 0 8px 22px rgba(0, 0, 0, 0.24);
    overflow: hidden;}
.v62 .k63-bottom-split-50{grid-template-columns: minmax(0, 1fr) 1px minmax(0, 1fr);}
.v62 .k63-bottom-split-1{grid-template-columns: minmax(0, 1fr);}'''),
    # 21
    ('''    background: linear-gradient(180deg, rgba(255, 255, 255, 0.04) 0%, rgba(229, 232, 240, 0.28) 28%, rgba(229, 232, 240, 0.22) 72%, rgba(255, 255, 255, 0.04) 100%);}
.v62 .k63-split-left{padding: 12px 12px 12px 13px;  text-align: left; font-family: inherit;''',
     '''    background: linear-gradient(180deg, rgba(255, 255, 255, 0.04) 0%, rgba(229, 232, 240, 0.28) 28%, rgba(229, 232, 240, 0.22) 72%, rgba(255, 255, 255, 0.04) 100%);}
.v62 .k63-split-left{padding: 10px 11px 10px 12px;  text-align: left; font-family: inherit;'''),
    # 22
    ('''.v62 .k63-split-left-clear{background: transparent;}
.v62 .k63-split-right{padding: 12px 13px 12px 12px;  text-align: left; font-family: inherit;''',
     '''.v62 .k63-split-left-clear{background: transparent;}
.v62 .k63-split-right{padding: 10px 12px 10px 11px;  text-align: left; font-family: inherit;'''),
]

def build(write=True):
    """生成 k63.css。write=False 只在内存里生成、回文字（给 --check 比对用）；出了问题回 None"""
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
        print('这些类母本用了、样式里没有、也不会按 Tailwind 补：', ' '.join(bad))
        if not write: return None
        sys.exit(1)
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
    text = head + '\n' + '\n\n'.join(out) + '\n'
    for k, (old, new) in enumerate(LIVE_FIXES, 1):
        if text.count(old) != 1:
            print('0.9.1 后改表第 %d 段在生成结果里出现了 %d 次（应该正好 1 次），不写文件：' % (k, text.count(old)), old[:80])
            if not write: return None
            sys.exit(1)
        text = text.replace(old, new)
    if not write: return text
    io.open(OUT, 'w', encoding='utf-8').write(text)
    print('写好了', OUT, '：母本里', n_in, '条规则，去掉已有的和小程序不认的，留下', sum(len(o.split('\n')) - 1 for o in out), '条')

def scan():
    css = io.open(TW62, encoding='utf-8').read() + (io.open(OUT, encoding='utf-8').read() if os.path.exists(OUT) else '') + io.open(APP + 'App.vue', encoding='utf-8').read()
    known = classes_in_css(css)
    problems = []
    linked = 'styles/k63.css' in io.open(APP + 'App.vue', encoding='utf-8').read()
    used_k63 = False
    scan_roots = [APP + 'v62', APP + 'sub-shop', APP + 'sub-report']
    for scan_root in scan_roots:
        if not os.path.isdir(scan_root): continue
        for dp, _, fs in os.walk(scan_root):
            for f in sorted(fs):
                if not f.endswith('.vue'): continue
                p = os.path.join(dp, f); rel = os.path.relpath(p, APP)
                s = io.open(p, encoding='utf-8').read()
                i, j = s.find('<template>'), s.rfind('</template>')
                tpl = s[i:j] if i >= 0 else ''
                if re.search(r'<svg[\s>]', tpl): problems.append('%s｜内嵌了 svg（小程序不认）' % rel)
                if re.search(r'<Transition[\s>]|<transition[\s>]', tpl): problems.append('%s｜用了 Transition（小程序不认）' % rel)
                if rel.startswith('sub-report/') and re.search(r'\buni\.showModal\s*\(', s):
                    problems.append('%s｜新分包禁止调用系统白底 uni.showModal（须用全暗黑自绘弹层）' % rel)
                is_sub_page = rel == 'sub-shop/index.vue' or (rel.startswith('sub-report/') and rel.endswith('/index.vue'))
                if not is_sub_page and 'virtualHost: true' not in s: problems.append('%s｜没写 virtualHost: true' % rel)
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
        k63_txt = io.open(OUT, encoding='utf-8').read()
        new += ['k63.css｜空规则 ' + x for x in re.findall(r'[^{}\n]+\{\s*\}', k63_txt)]
        # 永久防回归门禁：严禁残留 cursor: pointer，且 App.vue 必须保持清零 tap-highlight（根除小程序点击闪蓝框）
        if re.search(r'\bcursor\s*:\s*pointer\b', k63_txt):
            new.append('k63.css｜残留 cursor: pointer（会导致小程序真机点击闪蓝框）')
        if '-webkit-tap-highlight-color' not in io.open(APP + 'App.vue', encoding='utf-8').read():
            new.append('App.vue｜缺少 -webkit-tap-highlight-color 清零规则')
        # 1.0.3 永久防漏导门禁：扫描 v62、sub-shop 与 sub-report 下全部带 @ts-nocheck 的 .ts 文件，严防使用 state/ui/tmp/live 等核心符号却漏写 import
        core_syms = ('state', 'ui', 'tmp', 'live', 'uid', 'fmt', 'showToast', 'openOverlay', 'closeOverlay')
        for ts_root in (APP + 'v62', APP + 'sub-shop', APP + 'sub-report'):
            if not os.path.isdir(ts_root): continue
            for dp, _, fs in os.walk(ts_root):
                for fn in sorted(fs):
                    if not fn.endswith('.ts'): continue
                    fp = os.path.join(dp, fn)
                    src = io.open(fp, encoding='utf-8').read()
                    if '@ts-nocheck' not in src[:240]: continue
                    body = re.sub(r'//.*', '', src)
                    body = re.sub(r'/\*.*?\*/', '', body, flags=re.S)
                    for sym in core_syms:
                        if re.search(r'(?<![.\w\$])' + sym + r'\s*(?:\.|\()', body):
                            has_decl = bool(re.search(r'\bimport\b[^;\n]*\b' + sym + r'\b', body)) or bool(re.search(r'\b(?:const|let|var|function)\s+' + sym + r'\b', body))
                            if not has_decl:
                                new.append('%s｜带 @ts-nocheck 但使用了 %s 却未 import/声明（运行必报 is not defined）' % (os.path.relpath(fp, APP), sym))
        # 2026-12-17：k63.css 必须跟本脚本生成的一字不差（0.9.0、0.9.1 直接改 k63.css、没回填脚本，攒了 80 多行对不上）。
        # 要改样式：改上面的 TUNING 或 LIVE_FIXES，再跑 python3 界面稿/6.3-全端升级方案/make_v63_css.py 生成
        gen = build(write=False)
        if gen is None:
            new.append('k63.css｜生成脚本自己跑不通（看上面那句），没法比对')
        elif gen != k63_txt:
            a_, b_ = gen.split('\n'), k63_txt.split('\n')
            k = next((i for i in range(min(len(a_), len(b_))) if a_[i] != b_[i]), min(len(a_), len(b_)))
            la, lb = (a_[k] if k < len(a_) else ''), (b_[k] if k < len(b_) else '')
            c = next((i for i in range(min(len(la), len(lb))) if la[i] != lb[i]), min(len(la), len(lb)))
            cut = lambda t: ('…' if c > 25 else '') + t[max(0, c - 25):c + 35] if t else '（没了）'
            new.append('k63.css｜跟生成脚本对不上：第 %d 行起不一样（样式表里是「%s」，脚本生成的是「%s」）。'
                       '改样式请改 make_v63_css.py 的 TUNING 或 LIVE_FIXES 再重新生成；已经直接改了 k63.css 的，把改动补进脚本'
                       % (k + 1, cut(lb), cut(la)))
        for p in new: print('不过：', p)
        print('门禁：新冒出来的问题 %d 条（基线里原有的 %d 条不算）' % (len(new), len(base) - 1 if base else 0))
        sys.exit(1 if new else 0)
    else:
        build()
