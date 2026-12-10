#!/usr/bin/env python3
"""
画 1Kb 的 logo。全部是用几何图形一笔一笔搭出来的，没有用任何现成字体，
所以不存在字体授权的问题，标志完全是我们自己的。

用户 2026-11-29 选定方向 B（细线字，琥珀色圆点放在 b 的肚子里）。方向 A（衬线字）留着备查，不再用。

用法：python3 gen_logo.py
产出（都在本文件夹的 out/ 里）：
  logo.svg          正式的标志（方向 B）
  logo-small.svg    小尺寸版：线加粗了，缩到很小也看得清
  mark.svg          方的小图标（浏览器标签、以后的应用图标用）：一个 b，肚子里一个圆点
  logo-a.svg 等     方向 A，备查
  noise.png         登录页背景上那层很淡的颗粒
  lab.html          放在一起对比的页面

改了之后要把文件拷到两个地方：
  代码/app/src/static/brand/        logo.svg、logo-small.svg、noise.png
  代码/admin-web/public/brand/      logo.svg、logo-small.svg、noise.png；mark.svg 拷成 代码/admin-web/public/favicon.svg
登录页里写着标志的长宽比（见两个登录页样式里的注释），标志的外框变了要跟着改。
"""
import math
import os
import random
import struct
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, 'out')

SILVER_TOP = '#FFFFFF'
SILVER_MID = '#D6D8DE'
SILVER_LOW = '#A9ACB6'
# 2026-12-09 用户定 6.2 终极重画"标志和界面零黄色"：b 肚子里的圆点从琥珀色（#F2B544）改成绯红（原型主按钮的那个红）。
# 变量名没改（下面几处都在用），值是绯红。店铺后台（admin-web）用的那一份还是琥珀色的旧文件，等后台跟着 6.2 改的时候再换。
AMBER = '#C4253D'


def n(v):
    s = f'{v:.2f}'.rstrip('0').rstrip('.')
    return s if s != '-0' else '0'


def rect(x0, y0, x1, y1):
    return f'M{n(x0)} {n(y0)}H{n(x1)}V{n(y1)}H{n(x0)}Z'


def poly(pts):
    return 'M' + 'L'.join(f'{n(x)} {n(y)}' for x, y in pts) + 'Z'


def superellipse(cx, cy, rx, ry, power=2.0, steps=144):
    """超椭圆。power=2 是普通椭圆，越大越方。"""
    pts = []
    e = 2.0 / power
    for i in range(steps):
        t = 2 * math.pi * i / steps
        c, s = math.cos(t), math.sin(t)
        pts.append((cx + rx * math.copysign(abs(c) ** e, c), cy + ry * math.copysign(abs(s) ** e, s)))
    return pts


def line_x(p, k, y):
    """过点 p、斜率 dx/dy = k 的直线，在高度 y 处的 x。"""
    return p[0] + k * (y - p[1])


def cross(p1, k1, p2, k2):
    """两条直线（都用 dx/dy 表示斜率）的交点。"""
    y = (p2[0] - p1[0] + k1 * p1[1] - k2 * p2[1]) / (k1 - k2)
    return (line_x(p1, k1, y), y)


def silver(y0, y1):
    return (f'<linearGradient id="s" gradientUnits="userSpaceOnUse" x1="0" y1="{n(y0)}" x2="0" y2="{n(y1)}">'
            f'<stop offset="0" stop-color="{SILVER_TOP}"/><stop offset="0.55" stop-color="{SILVER_MID}"/>'
            f'<stop offset="1" stop-color="{SILVER_LOW}"/></linearGradient>')


# ---------------------------------------------------------------- 方向 A：衬线
# 字高按 100 算。T 是粗笔的粗细，H 是细笔的粗细。每个字从 ox 开始往右画，返回（图形，右边界）。
# 相邻的图形都互相压住一点，不留对缝，免得缩小以后露出细白线。

def glyph_1(ox, T, H):
    stem_l, stem_r = ox + 22, ox + 22 + T
    return [
        rect(stem_l, 0, stem_r, 100),
        # 左上角那一撇
        poly([(stem_l + 1, 0), (stem_l, 0), (ox + 1.5, 17.4), (ox + 1.5 + H * 0.75, 17.4 + H * 0.88), (stem_l, H * 1.56), (stem_l + 1, H * 1.56)]),
        # 底下的横脚
        rect(ox + 9, 100 - H, stem_r + 13, 100),
    ], stem_r + 13


def glyph_k(ox, T, H):
    shapes = [rect(ox + 10, 0, ox + 10 + T, 100), rect(ox, 0, ox + 20 + T, H), rect(ox, 100 - H, ox + 20 + T, 100)]
    # 细的那一笔：从右上到竖笔中间
    a_top = (ox + 65.5 + T, H * 0.44)
    a_bot = (ox + 9.0 + T, 63.0)
    ka = (a_bot[0] - a_top[0]) / (a_bot[1] - a_top[1])
    length = math.hypot(a_bot[0] - a_top[0], a_bot[1] - a_top[1])
    nx, ny = (a_bot[1] - a_top[1]) / length, -(a_bot[0] - a_top[0]) / length
    w = H * 1.16 / 2
    shapes.append(poly([
        (a_top[0] + nx * w, a_top[1] + ny * w), (a_top[0] - nx * w, a_top[1] - ny * w),
        (a_bot[0] - nx * w, a_bot[1] - ny * w), (a_bot[0] + nx * w, a_bot[1] + ny * w)]))
    shapes.append(rect(a_top[0] - 13.5, 0, a_top[0] + 14.5, H))
    # 粗的那条腿：从细笔上分出来，落到底线
    kl = 0.64
    leg_l = (a_top[0] - 13.5, 100)
    leg_r = (leg_l[0] + T * 1.2, 100)
    shapes.append(poly([cross(leg_l, kl, a_top, ka), cross(leg_r, kl, a_top, ka), leg_r, leg_l]))
    shapes.append(rect(leg_l[0] - 10, 100 - H, leg_r[0] + 11, 100))
    return shapes, leg_r[0] + 11


def glyph_b(ox, T, H, asc=-5):
    stem_r = ox + 8 + T
    shapes = [rect(ox + 8, asc, stem_r, 100), rect(ox, asc, ox + 9, asc + H)]
    o_cx, o_rx = stem_r + 20, 36
    right = o_cx + o_rx
    i_l, i_r = stem_r - 9, right - T * 1.1
    outer = superellipse(o_cx, 68, o_rx, 33.6, 2.18)
    inner = superellipse((i_l + i_r) / 2, 68, (i_r - i_l) / 2, 33.6 - H * 1.06, 2.3)
    return shapes, poly(outer) + poly(list(reversed(inner))), right


def logo_a(T=17.0, H=2.9, dot=True):
    asc = -5
    s1, right = glyph_1(0, T, H)
    sk, right = glyph_k(right + 9, T, H)
    sb, bowl, right = glyph_b(right + 8, T, H, asc)
    extra = ''
    if dot:
        r = 6.2
        cx = right + 10 + r
        extra = f'<circle cx="{n(cx)}" cy="{n(100 - r)}" r="{n(r)}" fill="{AMBER}"/>'
        right = cx + r
    pad = 2
    vb = (-pad, asc - pad, right + pad * 2, 100 - asc + 1.8 + pad * 2)
    body = ''.join(f'<path d="{d}"/>' for d in s1 + sk + sb) + f'<path fill-rule="evenodd" d="{bowl}"/>'
    return wrap(vb, f'<defs>{silver(asc - pad, 104)}</defs><g fill="url(#s)">{body}</g>{extra}')


# ---------------------------------------------------------------- 方向 B：圆头线条字（正式的标志）
# 字高按 100 算。W 是线的粗细，线头是圆的。1、K、b 三个字各由几根线搭成，b 的肚子是一个正圆，里面一个琥珀色圆点。
# 用户先选了细线（W=5.6），后来说太瘦弱、要有强壮感和饱满感，所以加粗了；10、14、18 三档里他定了 14。线越粗，字就排得越开一点、b 的肚子也大一点。

def logo_b(W=14.0, r=None, dot_r=None, gap_1k=None, gap_kb=None):
    half = W / 2
    r = r if r is not None else 30 + W * 0.12           # b 的肚子（圆心到线中心）
    dot_r = dot_r if dot_r is not None else 5.2 + W * 0.3
    gap_1k = gap_1k if gap_1k is not None else 19 + W   # 1 的竖和 K 的竖，两根线中心的距离
    gap_kb = gap_kb if gap_kb is not None else 13 + W   # K 的右脚和 b 的竖
    flag = 15 + W * 0.22                                 # 1 左上那一小撇，45 度
    x1 = flag + half
    d = f'M{n(x1)} 0V100M{n(x1)} 0L{n(x1 - flag)} {n(flag)}'
    kx = x1 + gap_1k
    arm = 50 + W * 0.25                                  # K 上面那根斜线往右伸多远
    arm_y = 57                                           # 它落在竖线的什么高度
    leg_y = 37                                           # 下面那根斜线从上面那根的什么高度分出来
    leg_x = arm * (1 - leg_y / arm_y)
    leg_end = arm + 5
    d += f'M{n(kx)} 0V100M{n(kx + arm)} 0L{n(kx)} {arm_y}M{n(kx + leg_x)} {leg_y}L{n(kx + leg_end)} 100'
    bx = kx + leg_end + gap_kb
    d += f'M{n(bx)} 0V100'
    pad = 1.2
    x0, xr = -pad, bx + 2 * r + half + pad
    y0, yb = -half - pad, 100 + half + pad
    body = (f'<defs>{silver(y0, yb)}</defs>'
            f'<g fill="none" stroke="url(#s)" stroke-width="{n(W)}" stroke-linecap="round" stroke-linejoin="round">'
            f'<path d="{d}"/><circle cx="{n(bx + r)}" cy="{n(100 - r)}" r="{n(r)}"/></g>'
            f'<circle cx="{n(bx + r)}" cy="{n(100 - r)}" r="{n(dot_r)}" fill="{AMBER}"/>')
    return wrap((x0, y0, xr - x0, yb - y0), body)


# ---------------------------------------------------------------- 方的小图标：一个 b，肚子里一个圆点
def mark():
    W, r, dot_r = 17.0, 31, 11
    scale = 0.40
    w, h = 2 * r + W, 100 + W
    x0 = (64 - w * scale) / 2 + W / 2 * scale
    y0 = (64 - h * scale) / 2 + W / 2 * scale
    inner = (f'<defs>{silver(0, 100)}</defs><rect width="64" height="64" rx="15" fill="#0E0E10"/>'
             f'<g transform="translate({n(x0)} {n(y0)}) scale({scale})">'
             f'<g fill="none" stroke="url(#s)" stroke-width="{n(W)}" stroke-linecap="round">'
             f'<path d="M0 0V100"/><circle cx="{r}" cy="{100 - r}" r="{r}"/></g>'
             f'<circle cx="{r}" cy="{100 - r}" r="{n(dot_r)}" fill="{AMBER}"/></g>')
    return wrap((0, 0, 64, 64), inner)


def wrap(vb, inner):
    x, y, w, h = vb
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{n(x)} {n(y)} {n(w)} {n(h)}" '
            f'width="{n(w)}" height="{n(h)}">{inner}</svg>\n')


# ---------------------------------------------------------------- 背景颗粒
def noise_png(path, size=128, levels=22, seed=7):
    """一小块可以平铺的颗粒图：白点，透明度随机，很淡。纯 Python 写 PNG，不用装任何库。"""
    rnd = random.Random(seed)
    raw = bytearray()
    for _ in range(size):
        raw.append(0)  # 每行开头的滤镜类型
        for _ in range(size):
            raw += bytes((255, rnd.randrange(levels)))  # 灰度 + 透明度

    def chunk(tag, data):
        body = tag + data
        return struct.pack('>I', len(data)) + body + struct.pack('>I', zlib.crc32(body) & 0xFFFFFFFF)

    png = b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', size, size, 8, 4, 0, 0, 0))
    png += chunk(b'IDAT', zlib.compress(bytes(raw), 9)) + chunk(b'IEND', b'')
    with open(path, 'wb') as f:
        f.write(png)


LAB = '''<!doctype html><meta charset="utf-8"><title>1Kb logo</title>
<style>
body{margin:0;background:#09090a;color:#85858c;font:13px/1.4 -apple-system,"PingFang SC",sans-serif}
.row{display:flex;align-items:center;gap:56px;padding:44px 56px;border-bottom:.5px solid rgba(255,255,255,.08)}
.row b{width:120px;color:#b9b9c0;font-weight:500}
.big img{height:150px;width:auto;display:block}.mid img{height:56px;width:auto;display:block}.sm img{height:24px;width:auto;display:block}
.white{background:#f3f3f5;padding:18px 22px;border-radius:14px}.white img{height:44px;width:auto;display:block;filter:brightness(0)}
</style>
%s
'''


def main():
    os.makedirs(OUT, exist_ok=True)
    items = [('logo', '正式', logo_b()), ('logo-small', '小尺寸用', logo_b(W=16)), ('mark', '小图标', mark()),
             ('logo-w10', '加粗一档', logo_b(W=10)), ('logo-w14', '粗', logo_b(W=14)), ('logo-w18', '特粗', logo_b(W=18))]
    rows = []
    for key, label, s in items:
        with open(os.path.join(OUT, f'{key}.svg'), 'w') as f:
            f.write(s)
        img = f'<img src="{key}.svg">'
        rows.append(f'<div class="row"><b>{label}</b><div class="big">{img}</div><div class="mid">{img}</div>'
                    f'<div class="sm">{img}</div><div class="white">{img}</div></div>')
    with open(os.path.join(OUT, 'lab.html'), 'w') as f:
        f.write(LAB % '\n'.join(rows))
    noise_png(os.path.join(OUT, 'noise.png'))
    print('ok', [k for k, _, _ in items], 'noise.png', os.path.getsize(os.path.join(OUT, 'noise.png')), 'bytes')


if __name__ == '__main__':
    main()
