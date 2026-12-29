<!--
  1.3.0 Slice 6B 终极登录页（保留 6.3 3D 钛金标志 + 陀螺仪星环动画）：
  - 默认首态：三大按钮「微信登录」「员工注册」「账号密码登录」；
  - 账号密码态：账号框 + 密码框（右侧「获取验证码」点击切 60s 验证码登录态，支持切回密码登录），下方左「微信登录」右「员工注册」；
  - 多店兼职：命中 ACCOUNT_IN_MULTIPLE_SHOPS 时弹出暗黑门店选择弹层（优先渲染脱敏 {shopCode, shopName} 列表，老后端回退填店名）；
  - 右下角「其他 ›」：弹出全暗黑动作弹层选择「新店 30 秒自助开店」或「代理商入口」。
-->
<script setup lang="ts">
import { HOME_URL } from '@/utils/home'
import { getCurrentInstance, nextTick, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { onHide, onLoad, onShareAppMessage, onShow, onUnload } from '@dcloudio/uni-app'
import { getSession } from '@/utils/session'
import {
  ACCOUNT_IN_MULTIPLE_SHOPS,
  BAD_CREDENTIALS,
  login,
  sendSmsLoginCode,
  smsLogin,
  wxPhoneLogin,
  type LoginResult,
  type ShopChoice,
} from '@/api/bar'
import type { ApiError } from '@/utils/request'
import { drawLogin63V2GyroAntigravity, feedAccel, feedOrientation, gyro, gyroStyles, resetParticles, stepGyro } from './gyro63'

const mode = ref<'welcome' | 'account'>('welcome')
const authSubMode = ref<'pwd' | 'sms'>('pwd')
const form = reactive({ username: '', password: '', smsCode: '', shopName: '' })
const needManualShop = ref(false)
const loading = ref(false)
const smsSending = ref(false)
const smsCool = ref(0)
let smsCoolPhone = ''
let smsTimer: ReturnType<typeof setInterval> | null = null

// 正在填哪一栏（小程序原生输入框无法响应 :focus-within）
const on = ref('')
const lastError = ref('')

// 右下角「其他 ›」暗黑弹层
const otherSheetOpen = ref(false)

// 多店选择暗黑弹层（兼容账号密码、手机验证码与微信手机号三路）
const shopPicker = reactive<{
  open: boolean
  via: 'pwd' | 'sms' | 'wx'
  pickToken: string
  shops: ShopChoice[]
}>({
  open: false,
  via: 'pwd',
  pickToken: '',
  shops: [],
})

let remembered = ''
try { remembered = String(uni.getStorageSync('bar:lastUser') || '') } catch (e) {}
form.username = remembered
let redirecting = false
// #ifdef MP-WEIXIN
onLoad(() => {
  try { lastError.value = String(uni.getStorageSync('bar:lastError') || '').slice(0, 160) } catch (e) {}
  if (getSession()) {
    redirecting = true
    uni.reLaunch({
      url: HOME_URL,
      fail: () => { redirecting = false; mount() },
    })
  }
})
// #endif
onShareAppMessage(() => ({
  title: '1Kb 酒吧收银',
  path: '/pages/login/index',
}))

const tipText = ref('')
const tip = (msg: string) => { tipText.value = msg; uni.showToast({ title: msg, icon: 'none', duration: 2400 }) }

let navBusy = false
const safeNav = (url: string) => {
  if (loading.value || navBusy) return
  navBusy = true
  otherSheetOpen.value = false
  stopMotion()
  uni.navigateTo({
    url,
    fail: () => { resumeMotion() },
    complete: () => { setTimeout(() => { navBusy = false }, 500) },
  })
}
const goStaffRegister = () => safeNav('/sub-extra/staff-register/index')
const goOnboarding = () => safeNav('/sub-extra/onboarding/index')
const goAgentPortal = () => safeNav('/sub-extra/agent/index')

function clearSmsTimer() {
  if (smsTimer) {
    clearInterval(smsTimer)
    smsTimer = null
  }
}

function enterAccountMode() {
  mode.value = 'account'
  authSubMode.value = 'pwd'
}

function switchToPwd() {
  authSubMode.value = 'pwd'
  form.smsCode = ''
}

function finishLoginSuccess(r: LoginResult, rememberUser?: string) {
  if (rememberUser) {
    try { uni.setStorageSync('bar:lastUser', rememberUser) } catch (e) {}
  }
  try { uni.removeStorageSync('bar:lastError') } catch (e) {}
  shopPicker.open = false
  mo.alive = false
  stopMotion()
  uni.reLaunch({ url: r.mustChangePassword ? '/pages/password/index?first=1' : HOME_URL })
}

function handleMultiShopError(err: ApiError, via: 'pwd' | 'sms' | 'wx'): boolean {
  if (err.code !== ACCOUNT_IN_MULTIPLE_SHOPS) return false
  const shops = Array.isArray(err.data?.shops) ? (err.data.shops as ShopChoice[]) : []
  if (shops.length > 0) {
    shopPicker.via = via
    shopPicker.pickToken = String(err.data?.pickToken || '')
    shopPicker.shops = shops
    shopPicker.open = true
    return true
  }
  needManualShop.value = true
  mode.value = 'account'
  tip(err.message || '该账号在多家门店存在，请填写店铺名')
  return true
}

async function onRequestSmsCode() {
  if (smsSending.value) return
  const phone = form.username.trim()
  if (smsCool.value > 0 && phone === smsCoolPhone) return
  if (!/^1\d{10}$/.test(phone)) {
    return tip('请先在账号栏输入 11 位手机号')
  }
  smsSending.value = true
  try {
    const res = await sendSmsLoginCode(phone)
    authSubMode.value = 'sms'
    shopPicker.pickToken = ''
    shopPicker.shops = []
    smsCoolPhone = phone
    tip(res && res.mockCode ? '测试验证码：' + res.mockCode : '验证码已发送，请注意查收')
    clearSmsTimer()
    smsCool.value = 60
    smsTimer = setInterval(() => {
      smsCool.value = Math.max(0, smsCool.value - 1)
      if (smsCool.value <= 0) {
        smsCoolPhone = ''
        clearSmsTimer()
      }
    }, 1000)
  } catch (e) {
    const err = e as ApiError
    tip(err.message || '验证码发送失败')
  } finally {
    smsSending.value = false
  }
}

watch(() => form.username, (nv) => {
  if (smsCool.value > 0 && String(nv || '').trim() !== smsCoolPhone) {
    clearSmsTimer()
    smsCool.value = 0
    smsCoolPhone = ''
  }
})

async function submit() {
  if (loading.value) return
  const user = form.username.trim()
  if (!user) return tip(authSubMode.value === 'sms' ? '请填 11 位手机号' : '请填账号或手机号')
  if (authSubMode.value === 'sms') {
    if (!/^1\d{10}$/.test(user)) return tip('请填 11 位手机号')
    if (!/^\d{6}$/.test(form.smsCode.trim())) return tip('请填 6 位短信验证码')
  } else {
    if (!form.password) return tip('请填密码')
  }
  if (needManualShop.value && !form.shopName.trim()) return tip('请填店铺名')

  loading.value = true
  stopMotion()
  try {
    if (authSubMode.value === 'sms') {
      const r = await smsLogin({
        phone: user,
        code: form.smsCode.trim(),
        shopName: needManualShop.value ? form.shopName.trim() : undefined,
      })
      finishLoginSuccess(r, user)
    } else {
      const r = await login(user, form.password, needManualShop.value ? { shopName: form.shopName.trim() } : undefined)
      finishLoginSuccess(r, user)
    }
  } catch (e) {
    const err = e as ApiError
    if (!handleMultiShopError(err, authSubMode.value)) {
      tip(err.code === BAD_CREDENTIALS ? '账号或密码不正确' : (err.message || '登录失败'))
    }
    resumeMotion()
  } finally {
    loading.value = false
  }
}

async function onPickShop(ch: ShopChoice) {
  if (loading.value) return
  loading.value = true
  stopMotion()
  try {
    let r: LoginResult
    if (shopPicker.via === 'pwd') {
      r = await login(form.username.trim(), form.password, { shopCode: ch.shopCode || undefined, shopName: ch.shopName })
      finishLoginSuccess(r, form.username.trim())
      return
    }
    if (shopPicker.via === 'sms') {
      r = await smsLogin({ pickToken: shopPicker.pickToken, shopCode: ch.shopCode || undefined, shopName: ch.shopName })
      finishLoginSuccess(r, form.username.trim())
      return
    }
    r = await wxPhoneLogin({ pickToken: shopPicker.pickToken, shopCode: ch.shopCode || undefined, shopName: ch.shopName })
    finishLoginSuccess(r)
  } catch (e) {
    const err = e as ApiError
    shopPicker.open = false
    tip(err.message || '进入门店失败，请重试')
    resumeMotion()
  } finally {
    loading.value = false
  }
}

function getWxLoginCode(): Promise<string> {
  return new Promise((resolve) => {
    // #ifdef MP-WEIXIN
    uni.login({
      provider: 'weixin',
      success: (res: any) => resolve(String((res && res.code) || '')),
      fail: () => resolve(''),
    })
    // #endif
    // #ifndef MP-WEIXIN
    resolve('')
    // #endif
  })
}

async function onWxGetPhone(e: any) {
  if (loading.value) return
  const detail = (e && e.detail) || {}
  const phoneCode = String(detail.code || '').trim()
  if (!phoneCode) {
    if (detail.errMsg && String(detail.errMsg).includes('deny')) {
      tip('已取消微信手机号授权')
    } else {
      tip('当前小程序暂未开通微信快捷手机号，请改用验证码或账号密码登录')
      enterAccountMode()
    }
    return
  }
  loading.value = true
  stopMotion()
  try {
    const jsCode = await getWxLoginCode()
    const r = await wxPhoneLogin({ code: jsCode || undefined, phoneCode })
    finishLoginSuccess(r)
  } catch (e2) {
    const err = e2 as ApiError
    if (!handleMultiShopError(err, 'wx')) {
      tip(err.message || '微信登录暂不可用，请使用验证码或账号密码登录')
    }
    resumeMotion()
  } finally {
    loading.value = false
  }
}

async function onWxClickH5() {
  if (loading.value) return
  tip('请在微信小程序中使用微信一键登录，网页端请用手机验证码或账号密码登录')
  enterAccountMode()
}

// ==================== "手机框"：照 v62/Shell.vue 的做法量屏幕、分档 ====================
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
const frameStyle = frameVars + `position: relative; height: ${frameH}; overflow: hidden; background: linear-gradient(180deg, #0d090c 0%, #07070a 22%, #060609 100%)`
const FOCUS_ON = 'background: rgba(255, 255, 255, 0.058); border-color: rgba(235, 240, 250, 0.42); box-shadow: inset 0 0.5px 0 rgba(255, 255, 255, 0.16), 0 0 0 3px rgba(229, 232, 240, 0.045);'
const focusStyle = (k: string) => (isMp && on.value === k ? FOCUS_ON : '')

// ==================== 3D 陀螺仪背景：画布、动画帧、传感器 ====================
const TWO_LAYERS = true
let PUSH_MS = 45
// #ifdef H5
PUSH_MS = 0
// #endif
const EASE = PUSH_MS > 0 ? 'transition: transform 0.06s linear;' : ''
const fx = reactive({ stage: '', aura: '', logo: '', slogan: '', glint: '' })

const inst = getCurrentInstance()
const mo: any = {
  alive: false, shown: true, sensing: false,
  back: null, front: null, ctxB: null, ctxF: null,
  W: 393, H: 790, dpr: 2, ex: 0, ey: 0, measured: false,
  raf: null, caf: null, rafId: null, start: 0, lastPush: 0, wrapEl: null, stageEl: null,
}

function frame() {
  mo.rafId = null
  if (!mo.alive || !mo.shown) return
  const now = Date.now()
  const t = (now - mo.start) / 1000
  const g = stepGyro(t)

  if (mo.front) {
    // #ifdef H5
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

    const ex = mo.measured ? mo.ex : W * 0.5
    const ey = mo.measured ? mo.ey : H * 0.25
    let ew = 238, eh = 115
    if (H < 740) { ew = 190; eh = 92 }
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
function stopMotion() {
  stopLoop()
  sensorsOff()
}
function resumeMotion() {
  if (!mo.alive || !mo.shown) return
  sensorsOn()
  startLoop()
}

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
watch([mode, authSubMode, needManualShop], () => { nextTick(() => { setTimeout(measure, 80); setTimeout(measure, 360) }) })

function mount() {
  if (redirecting || mo.alive) return
  mo.alive = true
  mo.start = Date.now()
  resetParticles()
  // #ifdef H5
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
        mo.dpr = Math.min(pr, 2)
        mo.raf = (fn: any) => canvas.requestAnimationFrame(fn)
        mo.caf = (id: any) => canvas.cancelAnimationFrame(id)
        mo.start = Date.now()
        if (!loading.value) resumeMotion()
      } else if (++tries < 12) setTimeout(grab, 120)
      else fallback()
    })
  }
  grab()
  measure()
  setTimeout(measure, 700)
  // #endif
}

onMounted(mount)
onHide(() => { mo.shown = false; stopMotion() })
onShow(() => { mo.shown = true; resumeMotion() })
onUnload(() => { mo.alive = false; clearSmsTimer(); stopMotion() })
onUnmounted(() => {
  mo.alive = false
  clearSmsTimer()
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
  <view class="v62">
    <view class="flex flex-col" :class="frameCls" :style="frameStyle">
      <view class="vapor-horizon"></view>
      <view class="k63-side-glow-left"></view>
      <view class="k63-side-glow-right"></view>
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

          <view id="lgLower" class="k63-lg-lower">
            <view class="k63-lg-horizon"><view class="k63-lg-horizon-glint" :style="fx.glint"></view></view>

            <!-- 默认首态：三大按钮（微信登录 / 员工注册 / 账号密码登录） -->
            <view v-if="mode === 'welcome'" class="k63-lg-card k63-lg-stack" data-qa="login-welcome">
              <!-- #ifdef MP-WEIXIN -->
              <button class="k63-lg-btn-plat" open-type="getPhoneNumber" data-qa="login-wx-btn" @getphonenumber="onWxGetPhone">
                <text>微信登录</text>
              </button>
              <!-- #endif -->
              <!-- #ifndef MP-WEIXIN -->
              <view class="k63-lg-btn-plat" data-qa="login-wx-btn" @click="onWxClickH5">
                <text>微信登录</text>
              </view>
              <!-- #endif -->

              <view class="k63-lg-btn-glass" data-qa="login-register-btn" @click="goStaffRegister">
                <text>员工注册</text>
              </view>

              <view class="k63-lg-cta" style="margin-top: 0;" data-qa="login-account-entry" @click="enterAccountMode">
                <text>账号密码登录</text>
              </view>
            </view>

            <!-- 账号密码 / 手机验证码态 -->
            <view v-else class="k63-lg-card" data-qa="login-account-card">
              <view class="k63-lg-field" :style="focusStyle('u')">
                <text class="k63-lg-flbl">{{ authSubMode === 'sms' ? '手机' : '账号' }}</text>
                <view class="k63-lg-fsep"></view>
                <input
                  v-model="form.username"
                  class="k63-lg-input font-mono-num"
                  :type="authSubMode === 'sms' ? 'number' : 'text'"
                  :placeholder="authSubMode === 'sms' ? '输入 11 位手机号' : '输入账号或手机号'"
                  placeholder-style="color: #545A6C"
                  confirm-type="next"
                  :cursor-spacing="24"
                  data-qa="login-user"
                  @focus="on = 'u'"
                  @blur="on = ''"
                />
                <text v-if="remembered && form.username === remembered && authSubMode === 'pwd'" class="k63-lg-pill-mini">上次登录</text>
              </view>

              <view v-if="authSubMode === 'pwd'" class="k63-lg-field" :style="focusStyle('p')">
                <text class="k63-lg-flbl">密码</text>
                <view class="k63-lg-fsep"></view>
                <input
                  v-model="form.password"
                  class="k63-lg-input font-mono-num"
                  type="text"
                  :password="true"
                  placeholder="输入密码"
                  placeholder-style="color: #545A6C"
                  confirm-type="done"
                  :cursor-spacing="needManualShop ? 160 : 96"
                  data-qa="login-pass"
                  @focus="on = 'p'"
                  @blur="on = ''"
                  @confirm="submit"
                />
                <text
                  class="k63-lg-code-btn"
                  :class="smsCool > 0 || smsSending ? 'k63-lg-code-btn-off' : ''"
                  data-qa="login-get-sms"
                  @click="onRequestSmsCode"
                >{{ smsCool > 0 ? smsCool + 's' : (smsSending ? '发送中' : '获取验证码') }}</text>
              </view>

              <view v-else class="k63-lg-field" :style="focusStyle('c')">
                <text class="k63-lg-flbl">验证码</text>
                <view class="k63-lg-fsep"></view>
                <input
                  v-model="form.smsCode"
                  class="k63-lg-input font-mono-num"
                  type="number"
                  :maxlength="6"
                  placeholder="输入 6 位验证码"
                  placeholder-style="color: #545A6C"
                  confirm-type="done"
                  :cursor-spacing="96"
                  data-qa="login-sms-input"
                  @focus="on = 'c'"
                  @blur="on = ''"
                  @confirm="submit"
                />
                <text
                  class="k63-lg-code-btn"
                  :class="smsCool > 0 || smsSending ? 'k63-lg-code-btn-off' : ''"
                  data-qa="login-resend-sms"
                  @click="onRequestSmsCode"
                >{{ smsCool > 0 ? smsCool + 's' : (smsSending ? '发送中' : '重新获取') }}</text>
              </view>

              <view v-if="needManualShop" class="k63-lg-field" :style="focusStyle('s')" data-qa="login-shop">
                <text class="k63-lg-flbl">门店</text>
                <view class="k63-lg-fsep"></view>
                <input
                  v-model="form.shopName"
                  class="k63-lg-input"
                  type="text"
                  placeholder="同账号多店时填店铺名"
                  placeholder-style="color: #545A6C"
                  confirm-type="done"
                  :cursor-spacing="96"
                  data-qa="login-shop-input"
                  @focus="on = 's'"
                  @blur="on = ''"
                  @confirm="submit"
                />
              </view>

              <!-- 密码框下方：左侧微信登录，中间可选切回密码，最右侧员工注册 -->
              <view class="k63-lg-sub-row">
                <!-- #ifdef MP-WEIXIN -->
                <button class="k63-lg-sub-link" open-type="getPhoneNumber" data-qa="login-sub-wx" @getphonenumber="onWxGetPhone">微信登录</button>
                <!-- #endif -->
                <!-- #ifndef MP-WEIXIN -->
                <text class="k63-lg-sub-link" data-qa="login-sub-wx" @click="onWxClickH5">微信登录</text>
                <!-- #endif -->
                <text v-if="authSubMode === 'sms'" class="k63-lg-sub-mid" data-qa="login-back-pwd" @click="switchToPwd">密码登录</text>
                <text class="k63-lg-sub-link" data-qa="login-sub-register" @click="goStaffRegister">员工注册</text>
              </view>

              <view class="k63-lg-cta" style="margin-top: 4px;" data-qa="login-submit" @click="submit">
                <template v-if="loading"><view class="k63-lg-spinner"></view><text>正在进入门店…</text></template>
                <text v-else>进入门店 ›</text>
              </view>
              <view
                v-if="!shopPicker.open && shopPicker.shops.length > 0 && shopPicker.pickToken"
                class="k63-lg-repick"
                data-qa="login-repick-shop"
                @click="shopPicker.open = true"
              >继续选择已验证的门店（{{ shopPicker.shops.length }} 家）›</view>
            </view>
          </view>
        </view>
      </view>

      <!-- 右下角「其他 ›」入口 -->
      <view class="relative z-20 px-5 pt-1 shrink-0 k64-nav-pad k63-lg-foot-bar">
        <view class="k63-lg-other-btn" data-qa="login-other-btn" @click="otherSheetOpen = true">其他 ›</view>
      </view>

      <!-- 暗黑弹层：「其他」入口菜单 -->
      <view v-if="otherSheetOpen" class="k63-lg-sheet-mask" data-qa="login-other-sheet" @click="otherSheetOpen = false">
        <view class="k63-lg-sheet k64-safe-b" @click.stop>
          <view class="k63-lg-sheet-grab"></view>
          <text class="k63-lg-sheet-title">更多入口</text>
          <text class="k63-lg-sheet-sub">选择开店或渠道服务入口</text>
          <view class="k63-lg-sheet-list">
            <view class="k63-lg-sheet-opt" data-qa="login-go-onboarding" @click="goOnboarding">
              <view class="k63-lg-sheet-opt-main">
                <text class="k63-lg-sheet-opt-t">新店 30 秒自助开店</text>
                <text class="k63-lg-sheet-opt-d">免费收银 · 5 天全功能试用 · AI 拍酒单建库</text>
              </view>
              <text class="k63-lg-sheet-opt-arr">›</text>
            </view>
            <view class="k63-lg-sheet-opt" data-qa="login-go-agent" @click="goAgentPortal">
              <view class="k63-lg-sheet-opt-main">
                <text class="k63-lg-sheet-opt-t">代理商入口</text>
                <text class="k63-lg-sheet-opt-d">推广绑定门店查看与分润看板</text>
              </view>
              <text class="k63-lg-sheet-opt-arr">›</text>
            </view>
          </view>
          <view class="k63-lg-sheet-cancel" @click="otherSheetOpen = false">取消</view>
        </view>
      </view>

      <!-- 暗黑弹层：多店兼职选择门店 -->
      <view v-if="shopPicker.open" class="k63-lg-sheet-mask" data-qa="login-shop-picker" @click="shopPicker.open = false">
        <view class="k63-lg-sheet k64-safe-b" @click.stop>
          <view class="k63-lg-sheet-grab"></view>
          <text class="k63-lg-sheet-title">选择要进入的门店</text>
          <text class="k63-lg-sheet-sub">您的手机号在多家门店有在职账号，请点选目标门店</text>
          <scroll-view scroll-y enhanced :show-scrollbar="false" class="k63-lg-sheet-scroll">
            <view class="k63-lg-sheet-list">
              <view
                v-for="ch in shopPicker.shops"
                :key="ch.shopCode || ch.shopName"
                class="k63-lg-sheet-opt k63-lg-shop-opt"
                :data-qa="'login-pick-' + (ch.shopCode || ch.shopName)"
                @click="onPickShop(ch)"
              >
                <view class="k63-lg-sheet-opt-main">
                  <text class="k63-lg-sheet-opt-t">{{ ch.shopName }}</text>
                  <text v-if="ch.shopCode" class="k63-lg-sheet-opt-d font-mono-num">企业号 {{ ch.shopCode }}</text>
                </view>
                <text class="k63-lg-sheet-opt-arr">›</text>
              </view>
            </view>
          </scroll-view>
          <view class="k63-lg-sheet-cancel" @click="shopPicker.open = false">取消</view>
        </view>
      </view>

      <view class="lg-tip-qa" data-qa="login-tip" style="position: absolute; width: 0; height: 0; overflow: hidden;">{{ tipText }}</view>
      <view v-if="lastError" style="position: absolute; left: 16px; right: 16px; bottom: 6px; z-index: 30; pointer-events: none; font-size: 9px; line-height: 1.35; color: rgba(120, 127, 149, 0.42); word-break: break-all;">上次出错：{{ lastError }}</view>
    </view>
  </view>
</template>
