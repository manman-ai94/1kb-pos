# -*- coding: utf-8 -*-
# 把从 Gemini 原型里取出来的 Tailwind 样式（工具/收到的/tailwind-generated.css）和原型自己写的那段样式，
# 转成小程序也认的一份样式文件：代码/app/src/styles/tw62.css。
# 小程序的类名不能带 [ ] / . # % : ( ) ! , 这些字符，一律换成下划线；商家端这边 vite.config.ts 里有同一条换法（tw62Classes）。
# 用法：python3 make_tw.py
import re, io, os
HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, '收到的', 'tailwind-generated.css')
PROTO = os.path.join(HERE, '..', '1kb_pos_redesign_studio.html')
OUT = '/Users/man/酒吧收银系统/代码/app/src/styles/tw62.css'

def safe(cls):
    return re.sub(r'[\[\]/.#%:()!,+*\'"]', '_', cls)

css = io.open(SRC, encoding='utf-8').read()
# 去掉 Tailwind 的"全局清零"那一大段（小程序不认 * 和标签选择器），只留一条条的类
i = css.find('*/', css.find('tailwindcss v3'))
j = css.find('.', i)
# 清零那段以后第一条以 . 开头的规则
m = re.search(r'\}\s*(\.[a-zA-Z\\-])', css[i:])
utilities = css[i + m.start() + 1:]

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
    # .a\:b-\[1px\]:hover  →  .a_b-_1px_:hover
    def one(mm):
        raw = mm.group(1)
        return '.' + safe(re.sub(r'\\(.)', r'\1', raw))
    return re.sub(r'\.((?:\\.|[\w-])+)', one, sel)

SPACE = {}
def conv_rule(rule):
    if rule.startswith('@media'):
        head, body = rule.split('{', 1)
        inner = split_rules(body[:-1])
        return head + '{' + ''.join(filter(None, (conv_rule(r) for r in inner))) + '}'
    sel, body = rule.split('{', 1)
    body = body[:-1]
    if ':not([hidden])' in sel:
        # space-y-N / space-x-N：小程序不认这个选择器，改成"除了第一个孩子都加上边距"
        base = '.v62 ' + conv_selector(sel.split('>')[0].strip())
        body = re.sub(r'--tw-space-[xy]-reverse:\s*0;?', '', body)
        mt = re.search(r'margin-top:\s*calc\(([\d.]+rem)', body); ml = re.search(r'margin-left:\s*calc\(([\d.]+rem)', body)
        # 小程序不认 * ，把可能当孩子的几种标签两两配一遍（相当于原来的"前面还有兄弟的那些孩子"）
        TAGS = ['view', 'text', 'input', 'textarea', 'scroll-view', 'image']
        pairs = ', '.join('%s > %s + %s' % (base, x, y) for x in TAGS for y in TAGS)
        if mt: return '%s{margin-top:%s}' % (pairs, mt.group(1))
        if ml: return '%s{margin-left:%s}' % (pairs, ml.group(1))
        return ''
    if sel.strip().startswith(('::', '*')): return ''
    sel2 = conv_selector(sel)
    # 没有全局清零：凡是设了边线宽度的，顺手把线型设成实线（原型靠清零那段给的）
    if re.search(r'border(-(top|bottom|left|right))?-width', body) and 'border-style' not in body:
        body = 'border-style:solid;' + body
    # 每条都套在 .v62 里面：比上面那条".v62 view 边线清零"优先，也不会碰到老页面
    sel2 = ', '.join('.v62 ' + x.strip() for x in sel2.split(','))
    return sel2 + '{' + body + '}'

rules = [conv_rule(r) for r in split_rules(utilities)]
rules = [r for r in rules if r]
# rem 换成 px（原型的根字号是 16）：小程序里 rem 靠不住
def px(mm):
    v = float(mm.group(1)) * 16
    return ('%g' % v) + 'px'
rules = [re.sub(r'(-?[\d.]+)rem\b', px, r) for r in rules]

# 原型自己写的那段样式（.card-metal、.btn-vapor 这些），原样拿来；只去掉对 * 和 body 的那两条
html = io.open(PROTO, encoding='utf-8').read()
own = re.search(r'<style id="app-custom-style">(.*?)</style>', html, re.S).group(1)
own_rules = []
for r in split_rules(own):
    sel = r.split('{', 1)[0].strip()
    if sel.startswith((':root', '*', 'body', '.phone-frame', '@media (max-width: 440px)')): continue
    if '::-webkit-scrollbar' in sel: continue
    if not sel.startswith('@'):
        r = ', '.join('.v62 ' + x.strip() for x in sel.split(',')) + '{' + r.split('{', 1)[1]
    own_rules.append(r)

# Tailwind 的变量默认值：原型靠 * 给每个元素；这里给到页面根上（变量会往下传）
var_defaults = re.search(r'\*, ::before, ::after\{(.*?)\}', css, re.S).group(1)

head = '''/*
 * 6.2 终极重画：Gemini 原型自己的样式，原样搬过来的（不要手改，重新生成：python3 界面稿/6.2-终极重画/工具/make_tw.py）。
 * 来源：原型页面里 Tailwind 现场生成的样式（v3.4.17，MIT 许可）加原型自己写的那一段。
 * 类名里的 [ ] / . # % : ( ) ! , 换成了下划线（小程序不认这些字符）；模板里照原型的类名写，编译时由 vite.config.ts 里的 tw62Classes 换。
 */
page, .v62 {
VARDEFAULTS
}
.v62 {
  --bg-void: #060609; --bg-surface: #0F0F14; --silver: #E5E8F0; --platinum: #CFD6E6; --muted: #8E93A4; --crimson: #C4253D; --crimson-soft: #E06478;
  color: #F3F4F8;
  font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", "Noto Sans SC", sans-serif;
  font-size: 16px;
  line-height: 1.5;
  -webkit-font-smoothing: auto;
}
.v62 view, .v62 text, .v62 button, .v62 image, .v62 input, .v62 scroll-view { box-sizing: border-box; border-width: 0; border-style: solid; border-color: #e5e7eb; }
.v62 button { margin: 0; padding: 0; background: transparent; color: inherit; font: inherit; line-height: inherit; border-radius: 0; text-align: center; }
.v62 button::after { border: 0; }
/* 原型里的 <button> 换成了 view：补上按钮本来的排法（跟着内容宽、字上下左右居中）。带 flex / grid / block 这类排法类的，后面的规则会盖过它 */
/* 看板那条营收脉搏线（v62/PulseChart.vue）：进来时从左到右画出来，照原型 0.8 秒 ease-out */
.v62 .pulse-reveal { width: 328px; animation: pulseReveal 0.8s ease-out both; }
@keyframes pulseReveal { from { width: 0; } to { width: 328px; } }
/* 小程序的 scroll-view 里面还有两层，百分比的最大高度会被一层层再乘一遍（85% 变成 61%，底下一截画不出来）。
   这几个弹层的上一层就是整屏，百分比换成同样大小的 vh，里面那两层拿到的就是同一个数 */
.v62 scroll-view.max-h-_82__ { max-height: 82vh; }
.v62 scroll-view.max-h-_85__ { max-height: 85vh; }
.v62 scroll-view.max-h-_86__ { max-height: 86vh; }
/* 输入框：uni 的 input 自带固定的高和 16 号字，这里放开，让它像原型里的原生输入框一样跟着字号、行高和内边距走 */
.v62 input, .v62 textarea { height: auto; min-height: 0; line-height: inherit; font-size: inherit; color: inherit; }
.v62 .uni-input-placeholder, .v62 .input-placeholder { color: #9ca3af; }
/* 网页版：uni 的 input 里面那层真正的输入框，高度跟着行高走（原生输入框就是这样） */
.v62 .uni-input-input { height: 1lh; }
/* as-btn：原型的按钮被拉高时里面的内容是上下居中的，所以用"竖着排的弹性盒、居中"（里面的块照常一行行往下排） */
.v62 .as-btn { display: inline-flex; flex-direction: column; justify-content: center; text-align: center; }
.v62 .as-btn-c { display: inline-flex; align-items: center; justify-content: center; text-align: center; }
'''.replace('VARDEFAULTS', ';'.join('  ' + x.strip() for x in var_defaults.split(';') if x.strip()))

os.makedirs(os.path.dirname(OUT), exist_ok=True)
io.open(OUT, 'w', encoding='utf-8').write(head + '\n/* ---- 原型自己写的 ---- */\n' + '\n'.join(own_rules) + '\n\n/* ---- Tailwind 生成的 ---- */\n' + '\n'.join(rules) + '\n')
print('写好了', OUT, len(rules), '条 Tailwind 规则，', len(own_rules), '条原型自己的')
