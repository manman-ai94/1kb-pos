import sys, io
P = sys.argv[1]
src = io.open(P + "/R3_Menu.dc.html", encoding="utf-8").read()

CSS = """@keyframes mPress{0%,10%{transform:scale(1)}12%{transform:scale(.9)}14.5%,100%{transform:scale(1)}}
.m-press{animation:mPress 8s infinite}
@keyframes mDim{0%,12.5%{opacity:0}17.5%,37.5%{opacity:1}42%,100%{opacity:0}}
.m-dim{animation:mDim 8s infinite}
@keyframes mSheet{0%,12.5%{transform:translateY(102%)}17.5%,37.5%{transform:translateY(0)}42%,100%{transform:translateY(102%)}}
.m-sheet{animation:mSheet 8s infinite cubic-bezier(.2,.8,.2,1)}
@keyframes mAdd{0%,34.5%{transform:scale(1)}36%{transform:scale(.94)}37.5%,100%{transform:scale(1)}}
.m-add{animation:mAdd 8s infinite}
@keyframes mDotX{0%,38.5%{transform:translateX(0);opacity:0}38.6%{transform:translateX(0);opacity:1}46%{transform:translateX(-274px);opacity:1}46.1%,100%{transform:translateX(-274px);opacity:0}}
.m-dotx{animation:mDotX 8s infinite linear}
@keyframes mDotY{0%,38.6%{transform:translateY(0);animation-timing-function:cubic-bezier(.2,.7,.4,1)}41.6%{transform:translateY(-104px);animation-timing-function:cubic-bezier(.6,0,.9,.5)}46%,100%{transform:translateY(2px)}}
.m-doty{animation:mDotY 8s infinite}
@keyframes mBadge{0%,46%{transform:scale(1)}47.6%{transform:scale(1.5)}49.8%,100%{transform:scale(1)}}
.m-badge{animation:mBadge 8s infinite}
@keyframes mBadgeRoll{0%,46%{transform:translateY(0)}47.6%,95%{transform:translateY(-16px)}98%,100%{transform:translateY(0)}}
.m-badge-roll{animation:mBadgeRoll 8s infinite}
@keyframes mTotalRoll{0%,46%{transform:translateY(0)}50%,95%{transform:translateY(-30px)}98%,100%{transform:translateY(0)}}
.m-total-roll{animation:mTotalRoll 8s infinite cubic-bezier(.2,.8,.2,1)}
@media (prefers-reduced-motion:reduce){.m-press,.m-dim,.m-sheet,.m-add,.m-dotx,.m-doty,.m-badge,.m-badge-roll,.m-total-roll{animation:none}}"""

SERIF = "font-family: 'Noto Serif SC', 'Songti SC', 'STSong', serif"
LAYER = """<div aria-hidden="true" class="m-dim" style="position: absolute; left: 0; top: 0; width: 390px; height: 844px; background: rgba(0, 0, 0, 0.5); opacity: 0; pointer-events: none"></div>

<section aria-hidden="true" class="m-sheet" style="position: absolute; left: 0; right: 0; bottom: 0; height: 468px; background: #FFFFFF; border-radius: 10px 10px 0 0; overflow: hidden; transform: translateY(102%); pointer-events: none">
<img src="/_blob/cd34f9f8689d2212a3d2738508d8db19" alt="" style="width: 390px; height: 236px; object-fit: cover; object-position: 50% 58%; display: block; background: #111111">
<div style="padding: 22px 22px 0">
<div style="SERIF; font-size: 26px; line-height: 34px; font-weight: 600; letter-spacing: 0.06em">古典</div>
<div style="margin-top: 6px; font-size: 11px; line-height: 14px; letter-spacing: 0.22em; color: #6B6B6B">OLD FASHIONED</div>
<div style="margin-top: 12px; font-size: 14px; line-height: 22px; color: #4A4A4A">波本威士忌，苦精，一片橙皮。</div>
</div>
<div style="position: absolute; left: 0; right: 0; bottom: 0; height: 88px; box-sizing: border-box; background: #FFFFFF; border-top: 1px solid #EDEDED">
<div style="height: 66px; box-sizing: border-box; padding: 0 16px 0 22px; display: flex; align-items: center">
<div style="display: flex; align-items: flex-end; SERIF; font-weight: 600"><span style="font-size: 14px; line-height: 28px; margin-right: 2px">¥</span><span style="font-size: 28px; line-height: 34px">78</span></div>
<div class="m-add" style="margin-left: auto; width: 128px; height: 46px; border-radius: 3px; background: #111111; color: #FFFFFF; font-size: 15px; line-height: 46px; font-weight: 500; letter-spacing: 0.06em; text-align: center">加入购物车</div>
</div>
</div>
</section>

<div aria-hidden="true" class="m-dotx" style="position: absolute; left: 304px; top: 783px; width: 12px; height: 12px; opacity: 0; pointer-events: none"><div class="m-doty" style="width: 12px; height: 12px; border-radius: 6px; background: #B5402E"></div></div>""".replace("SERIF", SERIF)

assert "/*MOTION_CSS*/" in src and "<!--MOTION_LAYER-->" in src
out = src.replace("<title>第三轮：客人端酒单页</title>", "<title>第三轮：加购动效</title>")
out = out.replace("/*MOTION_CSS*/", CSS).replace("<!--MOTION_LAYER-->", LAYER)
io.open(P + "/R3_Motion.dc.html", "w", encoding="utf-8").write(out)
print("ok", len(out))
