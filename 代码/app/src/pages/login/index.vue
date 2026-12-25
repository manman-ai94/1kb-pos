<!--
  登录（0.6.6 起是 6.3 的终极登录页）：只填账号和密码。同一个账号名在不止一家店里有时，才多出一栏门店。
  要先改密码的（店主或管后台的人刚建的账号、刚给他重设过密码的），登录完先进改密码页（设置新密码），改好才进主页；
  刚填的密码 login() 记在内存里，改密码页拿它当原密码，不用再填一遍。

  样子照母本（界面稿/6.3-全端升级方案/1kb_v63_studio.html 的 renderLoginView()，定稿图 preview_login_fused.png）：
  3D 钛金 1Kb 标志 + 口号 + 一条地平光丝 + 无框烟熏玻璃输入框 + 绯烟红主按钮，背景是跟着手机倾斜转的 3D 星环。
  样式全在 styles/k63.css（生成的，.k63-lg-*），这一页不另写样式；类名照母本原样写。
  母本里有、这里故意不画的：「账号密码 / 微信 · 扫码入职」切换栏、微信一键登录、扫码入职卡——后端还没有这两个接口，不放假按钮。
  背景怎么算、怎么画在 gyro63.ts（照母本原样搬的）；这一页管画布、动画帧、传感器的开和关。
-->
<script setup lang="ts">
import { HOME_URL } from '@/utils/home'
import { getCurrentInstance, nextTick, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { onHide, onLoad, onShareAppMessage, onShow, onUnload } from '@dcloudio/uni-app'
import { getSession } from '@/utils/session'
import { ACCOUNT_IN_MULTIPLE_SHOPS, BAD_CREDENTIALS, login } from '@/api/bar'
import type { ApiError } from '@/utils/request'
import { drawLogin63V2GyroAntigravity, feedAccel, feedOrientation, gyro, gyroStyles, resetParticles, stepGyro } from './gyro63'

const form = reactive({ username: '', password: '', shopName: '' })
const needShop = ref(false)
const loading = ref(false)
// 正在填哪一栏（小程序的输入框是原生的，样式里的 :focus-within 认不到，要自己记）
const on = ref('')

// 小程序一打开先到这一页：已经登着的转去主页（等这一页先画出来再转，转不成就留在这儿重新登录，不会卡成黑屏）
// 上一次出过的错（App.vue 记的）在最底角写一行极淡的小字，方便截图给开发看
const lastError = ref('')
// 密码是不是明文显示（点右边的"显示 / 隐藏"切换）
const showPwd = ref(false)
// 上次登录成功的账号名记在这台设备上，下次自动填好（只记账号名，不记密码）；填的还是它时右边静静标一句"上次登录"
let remembered = ''
try { remembered = String(uni.getStorageSync('bar:lastUser') || '') } catch (e) {}
form.username = remembered
let redirecting = false
// #ifdef MP-WEIXIN
onLoad(() => {
  try { lastError.value = String(uni.getStorageSync('bar:lastError') || '').slice(0, 160) } catch (e) {}
  if (getSession()) {
    // 已有登录态直接秒跳主页，绝不初始化双 Canvas 陀螺仪动画与传感器拖慢冷启
    redirecting = true
    uni.reLaunch({
      url: HOME_URL,
      fail: () => { redirecting = false; mount() },
    })
  }
})
// #endif
// 开启小程序右上角「转发给朋友」（仅分享登录入口，不带当前登录态）
onShareAppMessage(() => ({
  title: '1Kb 酒吧收银',
  path: '/pages/login/index',
}))

// 报错：母本用顶上的提示条，这里用系统的轻提示（不占版面，不用 showModal）
// 最近一次提示的字也留一份在页面上（看不见、不占地方）：上传体验版前的自动自查要读它，toast 读不到
const tipText = ref('')
const tip = (msg: string) => { tipText.value = msg; uni.showToast({ title: msg, icon: 'none', duration: 2200 }) }
let navBusy = false
const safeNav = (url: string) => {
  if (loading.value || navBusy) return
  navBusy = true
  stopMotion()
  uni.navigateTo({
    url,
    fail: () => { resumeMotion() },
    complete: () => { setTimeout(() => { navBusy = false }, 500) },
  })
}
const goOnboarding = () => safeNav('/sub-extra/onboarding/index')
const goAgentPortal = () => safeNav('/sub-extra/agent/index')

const submit = async () => {
  if (loading.value) return
  if (!form.username.trim()) return tip('请填账号')
  if (!form.password) return tip('请填密码')
  if (needShop.value && !form.shopName.trim()) return tip('请填店铺名')
  loading.value = true
  stopMotion() // 请求期间先暂停 60fps 动画与传感器，把主线程算力全让给登录与跳转
  try {
    const r = await login(form.username.trim(), form.password, needShop.value ? form.shopName.trim() : undefined)
    try { uni.setStorageSync('bar:lastUser', form.username.trim()) } catch (e) {}
    try { uni.removeStorageSync('bar:lastError') } catch (e) {} // 登录成功了：上一次的错不再挂在登录页底下
    mo.alive = false; stopMotion() // 跳走之前先把传感器和动画停掉，并且不许再被重新叫起来
    uni.reLaunch({ url: r.mustChangePassword ? '/pages/password/index?first=1' : HOME_URL })
  } catch (e) {
    const err = e as ApiError
    if (err.code === ACCOUNT_IN_MULTIPLE_SHOPS) needShop.value = true
    tip(err.code === BAD_CREDENTIALS ? '账号或密码不正确' : err.message)
    resumeMotion()
  } finally {
    loading.value = false
  }
}

// ==================== "手机框"：照 v62/Shell.vue 的做法量屏幕、分档 ====================
// dev-narrow 宽不到 376、dev-compact 高不到 740、dev-tall 高 850 以上；--cap-* 是右上角微信胶囊的位置，--safe-b 是底部安全区
let frameVars = ''
let frameCls = ''
let headH = 0
let frameH = '100vh'
let isMp = false
// #ifdef MP-WEIXIN
isMp = true
try {
  const w: any = (uni as any).getWindowInfo ? (uni as any).getWindowInfo() : uni.getSystemInfoSync()
  const r: any = uni.getMenuButtonBoundingClientRect()
  if (r && r.width > 0 && r.height > 0 && w.windowWidth > 0) {
    headH = Math.max(0, Math.round(r.top) - 5)
    frameVars += `--cap-top:5px;--cap-h:${Math.round(r.height)}px;--cap-right:${Math.round(w.windowWidth - r.left + 8)}px;`
  }
  const safeB = w.safeArea && w.screenHeight ? Math.max(0, Math.round(w.screenHeight - w.safeArea.bottom)) : 0
  frameVars += `--safe-b:${Math.max(12, safeB)}px;`
  // 高度按进页面时量到的写死：键盘弹起来时个别机型会把可视区压矮，写 100vh 版面会被挤乱
  if (w.windowHeight > 0) frameH = Math.round(w.windowHeight) + 'px'
} catch (e) {}
// #endif
// #ifdef H5
if (typeof window !== 'undefined' && window.self !== window.top) {
  headH = 40
  frameVars += '--cap-top:5px;--cap-h:30px;--cap-right:104px;--safe-b:16px;'
}
// #endif
try {
  const w: any = (uni as any).getWindowInfo ? (uni as any).getWindowInfo() : uni.getSystemInfoSync()
  frameCls = [w.windowWidth <= 375 ? 'dev-narrow' : '', w.windowHeight < 740 ? 'dev-compact' : '', w.windowHeight >= 850 ? 'dev-tall' : ''].filter(Boolean).join(' ')
} catch (e) {}
// 外框的底色、定位跟 Shell.vue 那一层一样
const frameStyle = frameVars + `position: relative; height: ${frameH}; overflow: hidden; background: linear-gradient(180deg, #0d090c 0%, #07070a 22%, #060609 100%)`
// 输入框选中时的样子：就是样式里 .k63-lg-field:focus-within 那三样，小程序认不到才在这里补
const FOCUS_ON = 'background: rgba(255, 255, 255, 0.058); border-color: rgba(235, 240, 250, 0.42); box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.16), 0 0 0 3px rgba(229, 232, 240, 0.045);'
const focusStyle = (k: string) => (isMp && on.value === k ? FOCUS_ON : '')

// ==================== 3D 陀螺仪背景：画布、动画帧、传感器 ====================
// 母本是两块画布：一块在标志后面（后半圈星环、远处的线、红光核），一块在标志前面（前半圈、近处的线、两颗微星）。
// 这里照母本也是两块。想省成一块就把 TWO_LAYERS 改成 false：后层的东西也画到前面那块上（红光核会盖在标志上面一点点）。
const TWO_LAYERS = true
// 标志、口号这些跟着倾斜动的 style：画布每帧都画，这几条隔 PUSH_MS 才往模板上更新一次（小程序里每次更新都要过一道桥，太勤会卡）
let PUSH_MS = 45
// #ifdef H5
PUSH_MS = 0
// #endif
// 两次更新之间用一小段过渡补上，看起来不跳（只有小程序、App 加）
const EASE = PUSH_MS > 0 ? 'transition: transform 0.06s linear;' : ''
const fx = reactive({ stage: '', aura: '', logo: '', slogan: '', glint: '' })

const inst = getCurrentInstance()
const mo: any = {
  alive: false, shown: true, sensing: false,
  back: null, front: null, ctxB: null, ctxF: null,
  W: 393, H: 790, dpr: 2, ex: 0, ey: 0, measured: false,
  raf: null, caf: null, rafId: null, start: 0, lastPush: 0, wrapEl: null, stageEl: null
}

function frame() {
  mo.rafId = null
  if (!mo.alive || !mo.shown) return
  const now = Date.now()
  const t = (now - mo.start) / 1000
  const g = stepGyro(t)

  if (mo.front) {
    // #ifdef H5
    // 网页版：跟母本一样每帧量一遍（窗口大小会变）
    if (mo.wrapEl) {
      mo.W = mo.wrapEl.clientWidth || 393; mo.H = mo.wrapEl.clientHeight || 790
      const wr = mo.wrapEl.getBoundingClientRect()
      if (mo.stageEl && wr.width > 0) {
        const sr = mo.stageEl.getBoundingClientRect()
        mo.ex = sr.left - wr.left + sr.width * 0.5
        mo.ey = sr.top - wr.top + sr.height * 0.47
        mo.measured = true
      }
    }
    // #endif
    const W = mo.W, H = mo.H, dpr = mo.dpr
    const rw = Math.round(W * dpr), rh = Math.round(H * dpr)
    if (mo.front.width !== rw || mo.front.height !== rh) {
      mo.front.width = rw; mo.front.height = rh
      if (mo.back) { mo.back.width = rw; mo.back.height = rh }
      resetParticles()
    }
    const ctxF = mo.ctxF || (mo.ctxF = mo.front.getContext('2d'))
    const ctxB = mo.back ? (mo.ctxB || (mo.ctxB = mo.back.getContext('2d'))) : ctxF
    ctxF.setTransform(dpr, 0, 0, dpr, 0, 0)
    ctxF.clearRect(0, 0, W, H)
    if (ctxB !== ctxF) { ctxB.setTransform(dpr, 0, 0, dpr, 0, 0); ctxB.clearRect(0, 0, W, H) }

    // 星环的圆心定在舞台（不跟着歪的那一层）的中间偏上一点，母本的算法
    const ex = mo.measured ? mo.ex : W * 0.5
    const ey = mo.measured ? mo.ey : H * 0.25
    let ew = 238, eh = 115
    if (H < 740) { ew = 190; eh = 92 } // 跟样式里 dev-compact（高不到 740）缩标志是同一个口径
    const rubyX = ex + ew * 0.302
    const rubyY = ey - 10 + eh * 0.042
    drawLogin63V2GyroAntigravity(ctxB, ctxF, W, H, ex, ey + 6, rubyX, rubyY, t, g.gx, g.gy)
  }

  if (now - mo.lastPush >= PUSH_MS) {
    mo.lastPush = now
    const s = gyroStyles(g.gx, g.gy, t)
    fx.stage = s.stage + EASE; fx.aura = s.aura + EASE; fx.logo = s.logo; fx.slogan = s.slogan + EASE; fx.glint = s.glint + EASE
  }
  mo.rafId = mo.raf(frame)
}
function startLoop() {
  if (!mo.alive || !mo.shown || !mo.raf || mo.rafId != null) return
  mo.rafId = mo.raf(frame)
}
function stopLoop() {
  if (mo.rafId != null && mo.caf) mo.caf(mo.rafId)
  mo.rafId = null
}

// 传感器。小程序、App：加速度计（不用用户授权）；网页版：浏览器的 deviceorientation，再加鼠标 / 手指位置兜底（母本的做法）
const onAccel = (res: any) => { if (res && mo.sensing) feedAccel(res.x, res.y, res.z) }
// #ifdef H5
const onOri = (ev: any) => feedOrientation(ev.gamma, ev.beta)
// #endif
let accelBound = false
function sensorsOn() {
  if (mo.sensing) return
  mo.sensing = true
  // #ifndef H5
  try {
    // 监听只挂一次：有的端没有 offAccelerometerChange，来回切前后台不能越挂越多。关着的时候回调自己不干活
    if (!accelBound) { uni.onAccelerometerChange(onAccel); accelBound = true }
    uni.startAccelerometer({ interval: 'ui', fail: () => {} } as any)
  } catch (e) {}
  // #endif
  // #ifdef H5
  window.addEventListener('deviceorientation', onOri)
  // #endif
}
function sensorsOff() {
  if (!mo.sensing) return
  mo.sensing = false
  // #ifndef H5
  try { (uni as any).offAccelerometerChange(onAccel); accelBound = false } catch (e) {}
  try { uni.stopAccelerometer({ fail: () => {} } as any) } catch (e) {}
  // #endif
  // #ifdef H5
  window.removeEventListener('deviceorientation', onOri)
  // #endif
  gyro.hasHardware = false
  gyro.ptrActive = false
}
// 整个停掉：页面藏起来、拿掉、登录成功要跳走之前都走这里
function stopMotion() {
  stopLoop()
  sensorsOff()
}
function resumeMotion() {
  if (!mo.alive || !mo.shown) return
  sensorsOn()
  startLoop()
}

// 小程序：量一下舞台在哪（星环的圆心要用）。多了"门店"一栏以后舞台会矮一点，要重量
function measure() {
  if (!mo.alive) return
  // #ifndef H5
  uni.createSelectorQuery().in(inst && inst.proxy).select('#lgWrap').boundingClientRect().select('#lgStage').boundingClientRect().exec((res: any) => {
    const wr = res && res[0], sr = res && res[1]
    if (wr && sr && wr.width > 0 && sr.height > 0) {
      mo.ex = sr.left - wr.left + sr.width * 0.5
      mo.ey = sr.top - wr.top + sr.height * 0.47
      mo.measured = true
    }
  })
  // #endif
}
watch(needShop, () => { nextTick(() => { setTimeout(measure, 80); setTimeout(measure, 400) }) })

function mount() {
  if (redirecting || mo.alive) return
  mo.alive = true
  mo.start = Date.now()
  resetParticles()
  // #ifdef H5
  // 网页版：uni 自己的 canvas 组件会把坐标再乘一遍像素比，所以直接放浏览器原生的 canvas（跟 v62/PulseChart.vue 一个做法）
  const wrap = document.getElementById('lgWrap')
  const stage = document.getElementById('lgStage')
  const lower = document.getElementById('lgLower')
  if (wrap && stage && lower) {
    const mk = (cls: string, qa: string, before: any) => {
      const c = document.createElement('canvas')
      c.className = 'k63-lg-canvas ' + cls
      c.setAttribute('data-qa', qa)
      wrap.insertBefore(c, before)
      return c
    }
    if (TWO_LAYERS) mo.back = mk('k63-lg-canvas-back', 'login-canvas-back', stage)
    mo.front = mk('k63-lg-canvas-front', 'login-canvas', lower)
    mo.wrapEl = wrap; mo.stageEl = stage
    mo.dpr = Math.min(window.devicePixelRatio || 2, 2)
    // 鼠标 / 手指滑过画面也能歪（没有陀螺仪的电脑上靠它）
    const upd = (cx: number, cy: number) => {
      const r = wrap.getBoundingClientRect()
      if (!r.width || !r.height) return
      gyro.tx = Math.max(-1, Math.min(1, ((cx - r.left) / r.width - 0.5) * 2))
      gyro.ty = Math.max(-1, Math.min(1, ((cy - r.top) / r.height - 0.36) * 2))
      gyro.ptrActive = true
    }
    wrap.onpointermove = (e: any) => upd(e.clientX, e.clientY)
    wrap.onpointerleave = () => { gyro.ptrActive = false }
    wrap.ontouchmove = (e: any) => { if (e.touches && e.touches[0]) upd(e.touches[0].clientX, e.touches[0].clientY) }
    wrap.ontouchend = () => { gyro.ptrActive = false }
  }
  mo.raf = (f: any) => window.requestAnimationFrame(f)
  mo.caf = (id: any) => window.cancelAnimationFrame(id)
  resumeMotion()
  // #endif
  // #ifndef H5
  // 小程序：拿画布节点；一时拿不到就再试几次。实在拿不到（比如 App 不支持这种画布）就不画背景，标志照样跟着倾斜动
  let tries = 0
  const fallback = () => {
    if (!mo.alive || mo.raf) return
    mo.raf = (f: any) => setTimeout(f, 33)
    mo.caf = (id: any) => clearTimeout(id)
    if (!loading.value) resumeMotion()
  }
  const grab = () => {
    if (!mo.alive || mo.front) return
    const q = uni.createSelectorQuery().in(inst && inst.proxy)
    q.select('#lgCanvasFront').fields({ node: true, size: true } as any, () => {})
    if (TWO_LAYERS) q.select('#lgCanvasBack').fields({ node: true, size: true } as any, () => {})
    q.exec((res: any) => {
      if (!mo.alive || mo.front) return
      const f = res && res[0], b = res && res[1]
      if (f && f.node && (!TWO_LAYERS || (b && b.node))) {
        const canvas = f.node
        mo.front = canvas; mo.back = TWO_LAYERS ? b.node : null
        mo.ctxF = null; mo.ctxB = null
        mo.W = f.width || 393; mo.H = f.height || 790
        let pr = 2
        try { const w: any = (uni as any).getWindowInfo ? (uni as any).getWindowInfo() : uni.getSystemInfoSync(); pr = w.pixelRatio || 2 } catch (e) {}
        mo.dpr = Math.min(pr, 2) // 全屏画布按 2 倍画就够清楚，再高白费电
        mo.raf = (fn: any) => canvas.requestAnimationFrame(fn)
        mo.caf = (id: any) => canvas.cancelAnimationFrame(id)
        mo.start = Date.now() // 画布到手才算开始：开场的"星环收拢"从这一刻起
        if (!loading.value) resumeMotion()
      } else if (++tries < 12) setTimeout(grab, 120)
      else fallback()
    })
  }
  grab()
  measure()
  setTimeout(measure, 700) // 进场动画（舞台从 0.95 放大到 1）走完再量一次
  // #endif
}

onMounted(mount)
// 页面藏起来（跳到别的页、小程序退到后台）：停画、关传感器；露出来再开
onHide(() => { mo.shown = false; stopMotion() })
onShow(() => { mo.shown = true; resumeMotion() })
onUnload(() => { mo.alive = false; stopMotion() })
onUnmounted(() => {
  mo.alive = false
  stopMotion()
  // #ifdef H5
  if (mo.wrapEl) { mo.wrapEl.onpointermove = null; mo.wrapEl.onpointerleave = null; mo.wrapEl.ontouchmove = null; mo.wrapEl.ontouchend = null }
  if (mo.back && mo.back.parentNode) mo.back.parentNode.removeChild(mo.back)
  if (mo.front && mo.front.parentNode) mo.front.parentNode.removeChild(mo.front)
  // #endif
  mo.front = null; mo.back = null; mo.ctxF = null; mo.ctxB = null
})
</script>

<template>
  <!-- 最外面一层只管挂 .v62（样式都写成 .v62 里面的…），里面这一层是"手机框"（跟 v62/Shell.vue 一样） -->
  <view class="v62">
    <view class="flex flex-col" :class="frameCls" :style="frameStyle">
      <view class="vapor-horizon"></view>
      <view class="k63-side-glow-left"></view>
      <view class="k63-side-glow-right"></view>
      <!-- 让出状态栏 -->
      <view class="shrink-0" :style="`height: ${headH}px`"></view>

      <view class="relative z-10 flex-1 flex flex-col overflow-hidden">
        <view id="lgWrap" class="k63-lg-wrap">
          <!-- #ifndef H5 -->
          <canvas v-if="TWO_LAYERS" type="2d" id="lgCanvasBack" class="k63-lg-canvas k63-lg-canvas-back" style="left: 0; top: 0;" data-qa="login-canvas-back"></canvas>
          <!-- #endif -->

          <view id="lgStage" class="k63-lg-stage">
            <view class="k63-lg-stage-3d" :style="fx.stage">
              <view class="k63-lg-emblem-wrap">
                <view class="k63-lg-emblem-aura" :style="fx.aura"></view>
                <image class="k63-lg-logo-img" src="/static/brand/logo-v63-3d.svg" mode="aspectFit" :style="fx.logo" />
              </view>
              <view class="k63-lg-slogan" :style="fx.slogan">
                <view class="k63-lg-slogan-wing"></view>
                <text class="k63-lg-slogan-txt">每一杯</text>
                <view class="k63-lg-slogan-dot"></view>
                <text class="k63-lg-slogan-txt">都算数</text>
                <view class="k63-lg-slogan-wing k63-lg-slogan-wing-r"></view>
              </view>
            </view>
          </view>

          <!-- #ifndef H5 -->
          <canvas type="2d" id="lgCanvasFront" class="k63-lg-canvas k63-lg-canvas-front" style="left: 0; top: 0;" data-qa="login-canvas"></canvas>
          <!-- #endif -->

          <!-- 母本这里（地平光丝下面）有一条「账号密码 / 微信 · 扫码入职」切换栏，现在不画（没有假按钮）。
               但它占的那一截高度留着（看不见、点不到的空位，高度就用它自己的样式算，矮屏跟着变）：
               这样标志、输入框、按钮的位置跟定稿图一模一样，只是光丝往下挪到了输入框正上方 -->
          <view class="k63-lg-mode-bar" style="visibility: hidden; pointer-events: none; flex-shrink: 0;"><view class="k63-lg-mode-btn">·</view></view>

          <view id="lgLower" class="k63-lg-lower">
            <view class="k63-lg-horizon"><view class="k63-lg-horizon-glint" :style="fx.glint"></view></view>
            <view class="k63-lg-card">
              <view class="k63-lg-field" :style="focusStyle('u')">
                <text class="k63-lg-flbl">账号</text>
                <view class="k63-lg-fsep"></view>
                <input v-model="form.username" class="k63-lg-input font-mono-num" type="text" placeholder="输入账号" placeholder-style="color: #545A6C" confirm-type="next" :cursor-spacing="24" data-qa="login-user" @focus="on = 'u'" @blur="on = ''" />
                <text v-if="remembered && form.username === remembered" class="k63-lg-pill-mini">上次登录</text>
              </view>
              <view class="k63-lg-field" :style="focusStyle('p')">
                <text class="k63-lg-flbl">密码</text>
                <view class="k63-lg-fsep"></view>
                <input v-model="form.password" class="k63-lg-input font-mono-num" type="text" :password="!showPwd" placeholder="输入密码" placeholder-style="color: #545A6C" confirm-type="done" :cursor-spacing="needShop ? 160 : 96" data-qa="login-pass" @focus="on = 'p'" @blur="on = ''" @confirm="submit" />
                <text class="k63-lg-eye" data-qa="login-eye" @click="showPwd = !showPwd">{{ showPwd ? '隐藏' : '显示' }}</text>
              </view>
              <view v-if="needShop" class="k63-lg-field" :style="focusStyle('s')" data-qa="login-shop">
                <text class="k63-lg-flbl">门店</text>
                <view class="k63-lg-fsep"></view>
                <input v-model="form.shopName" class="k63-lg-input" type="text" placeholder="同账号多店时填店铺名" placeholder-style="color: #545A6C" confirm-type="done" :cursor-spacing="96" data-qa="login-shop-input" @focus="on = 's'" @blur="on = ''" @confirm="submit" />
              </view>
              <view class="k63-lg-cta" data-qa="login-submit" @click="submit">
                <template v-if="loading"><view class="k63-lg-spinner"></view><text>正在进入门店…</text></template>
                <text v-else>进入门店 ›</text>
              </view>
            </view>
          </view>
        </view>
      </view>

      <!-- 母本里底部导航那一层登录时是空的，但留白还占着；放入低打扰极简文字入口（30秒自助开店 / 代理商看板），不挤压陀螺仪与登录卡 -->
      <view class="relative z-20 px-5 pt-1 shrink-0 k64-nav-pad flex items-center justify-center gap-4">
        <text class="text-[11px] text-[#8E93A4]" data-qa="login-go-onboarding" @click="goOnboarding">新店 30 秒自助开店 ›</text>
        <text class="text-[11px] text-[#545A6C]">|</text>
        <text class="text-[11px] text-[#8E93A4]" data-qa="login-go-agent" @click="goAgentPortal">代理商入口 ›</text>
      </view>

      <!-- 上次出过的错：只有有的时候才在最底角极淡地写一行 -->
      <view class="lg-tip-qa" data-qa="login-tip" style="position: absolute; width: 0; height: 0; overflow: hidden;">{{ tipText }}</view>
      <view v-if="lastError" style="position: absolute; left: 16px; right: 16px; bottom: 6px; z-index: 30; pointer-events: none; font-size: 9px; line-height: 1.35; color: rgba(120, 127, 149, 0.42); word-break: break-all;">上次出错：{{ lastError }}</view>
    </view>
  </view>
</template>
