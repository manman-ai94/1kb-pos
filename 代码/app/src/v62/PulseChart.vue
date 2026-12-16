<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.3 老板看板的"实收脉搏"：照母本（界面稿/6.3-全端升级方案/1kb_v63_studio.html）的 drawPulse63Frame()、v63SampleSmooth()、
// mountV63BoardInteractive() 原样搬的 Canvas 2D 动画，画法一笔没改：
//   底下一条带刻度的轨、主线和对比线之间的差值光晕带、主线下面的绯红底光、对比基准的虚线、三层叠起来的主曲线、
//   2.8 秒一圈沿着曲线跑的流光彗星、终点的宝石点和一圈圈散开的脉冲波纹、进新单时的冲击环、手指按住左右划的十字线、横轴的字。
// 搬的时候只换了三样（都是"画在哪块画布上、谁来喊下一帧"，不是画法）：
//   1. 画布：小程序里是 <canvas type="2d">，用 createSelectorQuery 拿到节点再 getContext('2d')，按设备像素比放大；
//      网页版里 uni 自己的 canvas 组件会偷偷把坐标再乘一遍像素比，所以网页版直接放一个浏览器原生的 canvas（跟母本一样）
//   2. 下一帧：小程序用画布节点自己的 requestAnimationFrame，网页版用 window 的
//   3. 手指：母本用 pointer 事件；小程序里是 touchstart / touchmove / touchend（按住时不让页面跟着上下滚，对应母本的 touch-action: none）
// 母本直接改页面上两行字（右上角的读数、右下角的提示），这里把按住的位置（0 到 1，松手是 null）交给看板页，字由它写。
// 组件拿掉、页面藏起来时停掉动画，露出来再接着画。
import { getCurrentInstance, onMounted, onUnmounted, ref, watch } from 'vue'
import { ui as coreUi } from './core'
import { onHide, onShow } from '@dcloudio/uni-app'

const props = defineProps<{
  pts: { t: string; rev: number; future?: boolean }[] // 主线的点（元；0.9.4 #5 future=true 表示今日未到的未来刻度，横轴照画但实线截断）
  baseVals: number[] // 对比基准每个点的数（元），没有就传空数组：不画虚线和光晕带
  introKey: string // 换了时间段、换了对比基准就变：重新从左到右画出来一遍
  surge?: { n: number; text: string } | null // 进了新单：终点弹一下、冒一个小标（n 变了才算一次）
  settled?: boolean // 不要进场动画（截图对比用，对应母本网址上的 settled=1）
  grow?: boolean // 2026-12-17：外面的卡有富余高度时曲线跟着长高（最高 220），老板首页用；不传照旧固定高
}>()
const emit = defineEmits<{ (e: 'scrub', ratio: number | null): void }>()

// ==================== 6.3 Portable Canvas 2D Pulse Engine ====================
const v63Pulse: any = {
  pts: [], baseVals: [], mainSamples: [], baseSamples: [],
  drawProgress: 0, introStart: 0, scrubRatio: null, scrubbing: false,
  tipSpringY: 0, tipSpringV: 0, surgeWave: 0, surgeActive: false, rafId: null
}
// 画布这一头的东西：画布节点、画笔、宽高、像素比、怎么喊下一帧
const cv: any = { canvas: null, ctx: null, W: 325, H: 102, dpr: 2, raf: null, caf: null, wrapEl: null, left: 0, width: 0, alive: false, shown: true }
const T0 = Date.now()
const clock = () => Date.now() - T0
const surgePop = ref(false)
const surgeText = ref('+¥188')
let popTimer: any = null

function v63SampleSmooth(points: any[], keyY: string, steps = 26) {
  const out: any[] = []
  if (points.length < 2) return out
  for (let i = 0; i < points.length - 1; i++) {
    const p0 = points[Math.max(i - 1, 0)], p1 = points[i], p2 = points[i + 1], p3 = points[Math.min(i + 2, points.length - 1)]
    const cp1x = p1.x + (p2.x - p0.x) / 6, cp1y = p1[keyY] + (p2[keyY] - p0[keyY]) / 6
    const cp2x = p2.x - (p3.x - p1.x) / 6, cp2y = p2[keyY] - (p3[keyY] - p1[keyY]) / 6
    for (let s = 0; s <= steps; s++) {
      if (i > 0 && s === 0) continue
      const t = s / steps, mt = 1 - t
      out.push({
        x: mt*mt*mt*p1.x + 3*mt*mt*t*cp1x + 3*mt*t*t*cp2x + t*t*t*p2.x,
        y: mt*mt*mt*p1[keyY] + 3*mt*mt*t*cp1y + 3*mt*t*t*cp2y + t*t*t*p2[keyY]
      })
    }
  }
  return out
}

function drawPulse63Frame(now: number) {
  const canvas = cv.canvas
  if (!canvas) return
  // #ifdef H5
  // 网页版：跟母本一样每一帧量一下框有多大（窗口变了跟着变）
  if (cv.wrapEl) { cv.W = cv.wrapEl.clientWidth || 325; cv.H = cv.wrapEl.clientHeight || 102 }
  // #endif
  const dpr = cv.dpr
  const W = cv.W, H = cv.H
  if (canvas.width !== Math.round(W * dpr) || canvas.height !== Math.round(H * dpr)) {
    canvas.width = Math.round(W * dpr); canvas.height = Math.round(H * dpr)
  }
  const ctx = cv.ctx || (cv.ctx = canvas.getContext('2d'))
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
  ctx.clearRect(0, 0, W, H)
  const pts = v63Pulse.pts, bVals = v63Pulse.baseVals
  if (pts.length < 2) return

  v63Pulse.tipSpringV = (v63Pulse.tipSpringV + (-0.18 * v63Pulse.tipSpringY)) * 0.78
  v63Pulse.tipSpringY += v63Pulse.tipSpringV

  const padL = 14, padR = 14, padT = 13, padB = 20
  const bottomY = H - padB, usableW = W - padL - padR, usableH = H - padT - padB
  // 0.9.4 #5 今日 7 刻度（06:00–次日06:00）：最后一个非未来点为实线终点，未来点只画横轴不画实线
  let lastReal = pts.length - 1
  while (lastReal > 0 && pts[lastReal] && pts[lastReal].future) lastReal--
  const realPts = pts.slice(0, lastReal + 1)
  const maxV = Math.max(...realPts.map((p: any) => p.rev), ...bVals, 100) * 1.1

  const cs = pts.map((p: any, i: number) => {
    const isActiveEnd = i === lastReal
    const x = padL + (i * usableW) / Math.max(pts.length - 1, 1)
    const y = padT + usableH - (p.rev / maxV) * usableH + (isActiveEnd ? v63Pulse.tipSpringY : 0)
    const bRev = bVals[i] != null ? bVals[i] : null
    const bY = bRev !== null ? padT + usableH - (bRev / maxV) * usableH : null
    return { x, y, rev: p.rev, t: p.t, baseY: bY, future: !!p.future }
  })

  const rawP = Math.min(1, Math.max(0, (now - v63Pulse.introStart) / 1000))
  v63Pulse.drawProgress = 1 - Math.pow(1 - rawP, 4)
  // 0.6.1：平滑以后的曲线在陡升前会往下鼓一下、掉穿底轴（本周那条线）。取样完把 y 夹在图的上沿和底轴之间（Gemini 定的）
  const clampY = (list: any[]) => { list.forEach((q: any) => { q.y = Math.min(bottomY, Math.max(padT, q.y)) }); return list }
  const realCs = cs.slice(0, lastReal + 1)
  // 0.9.5 #11 25 整点逐小时数据适当降采样步数保持 60fps 丝滑；刚开张仅 1 点保留单点画发光光珠
  const smoothSteps = pts.length > 10 ? 8 : 26
  const mainSamples = realCs.length >= 2
    ? clampY(v63SampleSmooth(realCs, 'y', smoothSteps))
    : clampY([{ x: realCs[0].x, y: realCs[0].y }])
  const hasBase = cs.every((c: any) => c.baseY !== null)
  const baseSamples = hasBase ? clampY(v63SampleSmooth(cs, 'baseY', smoothSteps)) : []
  v63Pulse.mainSamples = mainSamples; v63Pulse.baseSamples = baseSamples

  // Swiss Watch Bottom Rail Ticks
  ctx.save()
  ctx.strokeStyle = 'rgba(255,255,255,0.06)'; ctx.lineWidth = 0.65
  ctx.beginPath(); ctx.moveTo(padL, bottomY); ctx.lineTo(W - padR, bottomY); ctx.stroke()
  for (let i = 0; i <= 32; i++) {
    const tx = padL + (i / 32) * usableW, maj = i % 8 === 0
    ctx.strokeStyle = maj ? 'rgba(207,214,230,0.16)' : 'rgba(255,255,255,0.05)'
    ctx.beginPath(); ctx.moveTo(tx, bottomY); ctx.lineTo(tx, bottomY - (maj ? 4 : 2)); ctx.stroke()
  }
  ctx.restore()

  const visCount = mainSamples.length === 1 ? 1 : Math.max(2, Math.floor(mainSamples.length * v63Pulse.drawProgress))
  const visMain = mainSamples.slice(0, visCount)
  const visBaseFullCount = hasBase ? Math.max(2, Math.floor(baseSamples.length * v63Pulse.drawProgress)) : 0
  const visBaseFull = hasBase ? baseSamples.slice(0, visBaseFullCount) : []
  const visBaseRibbon = hasBase && visMain.length >= 2 ? baseSamples.slice(0, Math.min(visMain.length, baseSamples.length)) : []

  // Delta Ribbon（仅画到实线已到达的刻度，不盖到未来空白时段）
  if (hasBase && visMain.length >= 2 && visBaseRibbon.length === visMain.length) {
    ctx.save(); ctx.beginPath()
    ctx.moveTo(visMain[0].x, visMain[0].y)
    for (let i = 1; i < visMain.length; i++) ctx.lineTo(visMain[i].x, visMain[i].y)
    for (let i = visBaseRibbon.length - 1; i >= 0; i--) ctx.lineTo(visBaseRibbon[i].x, visBaseRibbon[i].y)
    ctx.closePath()
    const lastAhead = visMain[visMain.length - 1].y <= visBaseRibbon[visBaseRibbon.length - 1].y
    const dg = ctx.createLinearGradient(0, padT, 0, bottomY)
    dg.addColorStop(0, lastAhead ? 'rgba(196,37,61,0.22)' : 'rgba(207,214,230,0.12)')
    dg.addColorStop(1, 'rgba(196,37,61,0.02)')
    ctx.fillStyle = dg; ctx.fill(); ctx.restore()
  }

  // Crimson Under-Glow
  if (visMain.length >= 2) {
    ctx.save(); ctx.beginPath()
    ctx.moveTo(visMain[0].x, bottomY)
    visMain.forEach((p: any) => ctx.lineTo(p.x, p.y))
    ctx.lineTo(visMain[visMain.length - 1].x, bottomY); ctx.closePath()
    const ag = ctx.createLinearGradient(0, padT, 0, bottomY)
    ag.addColorStop(0, 'rgba(196,37,61,0.16)'); ag.addColorStop(1, 'rgba(196,37,61,0)')
    ctx.fillStyle = ag; ctx.fill(); ctx.restore()
  }

  // Ghost Baseline Dashed Curve（对比虚线画满全营业日 06:00–06:00，方便对照整夜走势）
  if (hasBase && visBaseFull.length > 1) {
    ctx.save(); ctx.setLineDash([2.5, 3.5]); ctx.strokeStyle = 'rgba(207,214,230,0.34)'; ctx.lineWidth = 1.1
    ctx.beginPath(); ctx.moveTo(visBaseFull[0].x, visBaseFull[0].y)
    for (let i = 1; i < visBaseFull.length; i++) ctx.lineTo(visBaseFull[i].x, visBaseFull[i].y)
    ctx.stroke(); ctx.restore()
  }

  // 3-Layer Optical-Fiber Crimson Curve
  if (visMain.length >= 2) {
    const strokeCurve = () => { ctx.beginPath(); ctx.moveTo(visMain[0].x, visMain[0].y); for (let i = 1; i < visMain.length; i++) ctx.lineTo(visMain[i].x, visMain[i].y) }
    ctx.save(); ctx.lineCap = 'round'; ctx.lineJoin = 'round'
    ctx.strokeStyle = 'rgba(196,37,61,0.24)'; ctx.lineWidth = 6.8; strokeCurve(); ctx.stroke()
    const lg = ctx.createLinearGradient(padL, 0, W - padR, 0)
    lg.addColorStop(0, '#8A1529'); lg.addColorStop(0.55, '#C82841'); lg.addColorStop(1, '#F25E79')
    ctx.strokeStyle = lg; ctx.lineWidth = 2.2; strokeCurve(); ctx.stroke()
    ctx.strokeStyle = 'rgba(255,225,232,0.52)'; ctx.lineWidth = 0.75; strokeCurve(); ctx.stroke()
    ctx.restore()
  }

  // Continuous 60fps Optical-Fiber Comet Streamer (流光动效 along the curve!)
  const cycleMs = 2800
  const rawC = (now % cycleMs) / cycleMs
  let arrivalFlare = 0
  if (v63Pulse.drawProgress > 0.92 && visMain.length > 10 && v63Pulse.scrubRatio === null) {
    // 0.00..0.72: comet travels smoothly left -> right; 0.72..1.00: beacon resonance flare
    if (rawC < 0.74) {
      const u = rawC / 0.74
      const eased = u < 0.5 ? 2 * u * u : 1 - Math.pow(-2 * u + 2, 2) / 2
      const headIdx = Math.min(visMain.length - 1, Math.floor(eased * (visMain.length - 1)))
      const tailLen = Math.min(26, headIdx)
      if (tailLen >= 2) {
        ctx.save()
        ctx.lineCap = 'round'; ctx.lineJoin = 'round'
        // Outer plasma glow trail
        for (let k = 0; k < tailLen; k++) {
          const iA = headIdx - tailLen + k
          const iB = iA + 1
          const f = (k + 1) / tailLen // 0 at tail -> 1 at head
          const alpha = f * f
          ctx.strokeStyle = `rgba(255, 94, 128, ${(alpha * 0.58).toFixed(3)})`
          ctx.lineWidth = 2 + f * 5.2
          ctx.beginPath(); ctx.moveTo(visMain[iA].x, visMain[iA].y); ctx.lineTo(visMain[iB].x, visMain[iB].y); ctx.stroke()
          ctx.strokeStyle = `rgba(255, 244, 247, ${(alpha * 0.95).toFixed(3)})`
          ctx.lineWidth = 0.6 + f * 1.9
          ctx.beginPath(); ctx.moveTo(visMain[iA].x, visMain[iA].y); ctx.lineTo(visMain[iB].x, visMain[iB].y); ctx.stroke()
        }
        // Luminous comet head spark
        const hp = visMain[headIdx]
        const cg = ctx.createRadialGradient(hp.x, hp.y, 0.5, hp.x, hp.y, 13)
        cg.addColorStop(0, 'rgba(255, 255, 255, 0.95)')
        cg.addColorStop(0.32, 'rgba(255, 118, 148, 0.65)')
        cg.addColorStop(1, 'rgba(196, 37, 61, 0)')
        ctx.fillStyle = cg
        ctx.beginPath(); ctx.arc(hp.x, hp.y, 13, 0, Math.PI * 2); ctx.fill()
        ctx.fillStyle = '#FFFFFF'
        ctx.beginPath(); ctx.arc(hp.x, hp.y, 2.3, 0, Math.PI * 2); ctx.fill()
        ctx.restore()
      }
      if (u > 0.88) arrivalFlare = (u - 0.88) / 0.12
    } else {
      arrivalFlare = Math.max(0, 1 - (rawC - 0.74) / 0.26)
    }
  }

  // Live Jewel Beacon at rightmost point (resonates when comet arrives!)
  const last = visMain[visMain.length - 1]
  if (v63Pulse.scrubRatio === null) {
    ctx.save()
    const glowR = 15 + arrivalFlare * 9
    const bg = ctx.createRadialGradient(last.x, last.y, 1, last.x, last.y, glowR)
    bg.addColorStop(0, `rgba(255,112,142,${(0.48 + arrivalFlare * 0.36).toFixed(3)})`)
    bg.addColorStop(1, 'rgba(196,37,61,0)')
    ctx.fillStyle = bg; ctx.beginPath(); ctx.arc(last.x, last.y, glowR, 0, Math.PI * 2); ctx.fill()
    const rp = ((now + 700) % cycleMs) / cycleMs
    ctx.strokeStyle = `rgba(255,224,232,${(Math.pow(1 - rp, 1.45) * (0.58 + arrivalFlare * 0.28)).toFixed(3)})`
    ctx.lineWidth = 0.95; ctx.beginPath(); ctx.arc(last.x, last.y, 4.5 + rp * 14, 0, Math.PI * 2); ctx.stroke()
    ctx.fillStyle = '#FFFFFF'; ctx.strokeStyle = '#E53955'; ctx.lineWidth = 2
    ctx.beginPath(); ctx.arc(last.x, last.y, 3.6 + arrivalFlare * 0.7, 0, Math.PI * 2); ctx.fill(); ctx.stroke()
    ctx.restore()
  }

  // Surge Shock Ring
  if (v63Pulse.surgeActive) {
    v63Pulse.surgeWave += 0.036
    if (v63Pulse.surgeWave >= 1) { v63Pulse.surgeActive = false; v63Pulse.surgeWave = 0 }
    else {
      ctx.save()
      ctx.strokeStyle = `rgba(255,240,245,${(Math.pow(1 - v63Pulse.surgeWave, 1.4) * 0.85).toFixed(3)})`
      ctx.lineWidth = 1.5; ctx.beginPath(); ctx.arc(last.x, last.y, 5 + v63Pulse.surgeWave * 22, 0, Math.PI * 2); ctx.stroke()
      ctx.restore()
    }
  }

  // Laser Scrubbing Crosshair（按全轴比例映射，划进未来时段夹紧到最后一个非未来点，与 v63PulseReadout 完全同步）
  if (v63Pulse.scrubRatio !== null && mainSamples.length) {
    const sIdx = lastReal <= 0
      ? 0
      : Math.min(mainSamples.length - 1, Math.max(0, Math.round((Math.min(lastReal, v63Pulse.scrubRatio * (pts.length - 1)) / lastReal) * (mainSamples.length - 1))))
    const mp = mainSamples[sIdx], bp = hasBase && baseSamples[sIdx] ? baseSamples[sIdx] : null
    ctx.save()
    ctx.strokeStyle = 'rgba(229,232,240,0.38)'; ctx.lineWidth = 0.9
    ctx.beginPath(); ctx.moveTo(mp.x, padT - 3); ctx.lineTo(mp.x, bottomY); ctx.stroke()
    if (bp) {
      ctx.strokeStyle = mp.y <= bp.y ? 'rgba(255,118,142,0.85)' : 'rgba(207,214,230,0.65)'
      ctx.lineWidth = 2; ctx.beginPath(); ctx.moveTo(mp.x, mp.y); ctx.lineTo(bp.x, bp.y); ctx.stroke()
      ctx.fillStyle = '#CFD6E6'; ctx.beginPath(); ctx.arc(bp.x, bp.y, 2.6, 0, Math.PI * 2); ctx.fill()
    }
    ctx.fillStyle = '#FFFFFF'; ctx.strokeStyle = '#C4253D'; ctx.lineWidth = 2.1
    ctx.beginPath(); ctx.arc(mp.x, mp.y, 4.4, 0, Math.PI * 2); ctx.fill(); ctx.stroke()
    ctx.restore()
  }

  // X-axis Labels（0.9.5 #11 25 个整点逐小时数据时，横轴每 4 小时均匀标 7 个刻度防 375px 屏叠字；滑动仍精确到每小时）
  const dense = cs.length > 9
  const activeMajorIdx = dense ? Math.floor(lastReal / 4) * 4 : lastReal
  cs.forEach((c: any, i: number) => {
    if (dense && i % 4 !== 0 && i !== cs.length - 1) return
    const isActiveEnd = i === lastReal || (dense && i === activeMajorIdx)
    ctx.font = `${isActiveEnd ? '500' : '400'} 9.5px Outfit, -apple-system, sans-serif`
    ctx.fillStyle = isActiveEnd ? '#CFD6E6' : c.future ? '#454A5B' : '#7D8498'
    ctx.textAlign = 'center'
    ctx.fillText(c.t, c.x, H - 5)
  })
}

// ==================== 母本的 mountV63BoardInteractive()、stopV63BoardLoops() ====================
function stopLoop() {
  if (v63Pulse.rafId != null && cv.caf) { try { cv.caf(v63Pulse.rafId) } catch (e) {} }
  v63Pulse.rafId = null
}
function startLoop() {
  if (!cv.alive || !cv.shown || !cv.canvas || !cv.raf || v63Pulse.rafId != null) return
  const tick = () => {
    v63Pulse.rafId = null
    if (!cv.alive || !cv.shown || !cv.canvas) return
    try { drawPulse63Frame(clock()) } catch (e) { /* 这一帧画坏了不连累下一帧 */ }
    v63Pulse.rafId = cv.raf(tick)
  }
  v63Pulse.rafId = cv.raf(tick)
}
// 把页面给的数放进引擎。replay：重新从左到右画一遍（换了时间段、换了对比基准）
function feed(replay: boolean) {
  v63Pulse.pts = props.pts || []
  v63Pulse.baseVals = props.baseVals || []
  if (replay) {
    setScrub(null, true)
    v63Pulse.introStart = props.settled ? clock() - 5000 : clock()
    v63Pulse.drawProgress = props.settled ? 1 : 0
  }
}
function setScrub(r: number | null, quiet = false) {
  v63Pulse.scrubRatio = r
  if (!quiet || r === null) emit('scrub', r)
}
const scrubAt = (cx: number) => {
  setScrub(Math.max(0, Math.min(1, (cx - cv.left - 14) / Math.max(cv.width - 28, 1))))
}
const scrubEnd = () => {
  if (v63Pulse.scrubbing) { v63Pulse.scrubbing = false; setScrub(null) }
}

const inst = getCurrentInstance()
// 小程序：量一下框在屏幕上的左边和宽（手指的位置要靠它换算）。页面只会上下滚，左右不变，量一次就够，按下时再量一次保险
function measure() {
  // #ifndef H5
  uni.createSelectorQuery().in(inst && inst.proxy).select('#v63PulseWrap').boundingClientRect((r: any) => {
    if (r && r.width) { cv.left = r.left; cv.width = r.width }
    // 曲线会跟着卡片长高（grow）：高宽变了就按新的画，不然画布被拉伸、线会变形（画的那一帧发现尺寸不对会自己重设画布）
    if (r && r.width && r.height && cv.canvas) { cv.W = r.width; cv.H = r.height }
  }).exec()
  // #endif
}
// 手指（小程序、App）。网页版用下面挂的 pointer 事件，这三个在网页版里什么都不做
function onTouchStart(e: any) {
  // #ifndef H5
  const t = e.touches && e.touches[0]
  if (!t) return
  measure()
  v63Pulse.scrubbing = true
  if (cv.width) scrubAt(t.clientX != null ? t.clientX : t.pageX)
  // #endif
}
function onTouchMove(e: any) {
  // #ifndef H5
  const t = e.touches && e.touches[0]
  if (t && v63Pulse.scrubbing && cv.width) scrubAt(t.clientX != null ? t.clientX : t.pageX)
  // #endif
}
function onTouchEnd() {
  // #ifndef H5
  scrubEnd()
  // #endif
}

// #ifdef H5
let h5Move: any = null, h5Up: any = null
// #endif
function mount() {
  cv.alive = true
  feed(true)
  // #ifdef H5
  const wrapEl = document.getElementById('v63PulseWrap')
  if (!wrapEl) return
  const canvas = document.createElement('canvas')
  canvas.id = 'v63PulseCanvas'
  canvas.style.cssText = 'position:absolute;left:0;top:0;width:100%;height:100%;display:block;' // 0.6.4：画布不占地方（不然它自带的 150 高会把弹性高度的卡撑大）
  wrapEl.insertBefore(canvas, wrapEl.firstChild)
  cv.wrapEl = wrapEl; cv.canvas = canvas; cv.ctx = null
  cv.dpr = window.devicePixelRatio || 2
  cv.raf = (f: any) => window.requestAnimationFrame(f)
  cv.caf = (id: any) => window.cancelAnimationFrame(id)
  const at = (cx: number) => { const r = wrapEl.getBoundingClientRect(); cv.left = r.left; cv.width = r.width; scrubAt(cx) }
  wrapEl.onpointerdown = (e: any) => { v63Pulse.scrubbing = true; at(e.clientX) }
  h5Move = (e: any) => { if (v63Pulse.scrubbing) at(e.clientX) }
  h5Up = () => scrubEnd()
  window.addEventListener('pointermove', h5Move)
  window.addEventListener('pointerup', h5Up)
  window.addEventListener('pointercancel', h5Up)
  startLoop()
  // #endif
  // #ifndef H5
  // 小程序：拿画布节点。组件用了 virtualHost，先在组件里找；找不到（个别基础库在虚拟节点的组件里查不到）就再试几次
  let tries = 0
  const grab = () => {
    if (!cv.alive || cv.canvas) return
    uni.createSelectorQuery().in(inst && inst.proxy).select('#v63PulseCanvas').fields({ node: true, size: true } as any, (res: any) => {
      if (!cv.alive || cv.canvas) return
      if (res && res.node) {
        const canvas = res.node
        cv.canvas = canvas; cv.ctx = null
        cv.W = res.width || 325; cv.H = res.height || 102
        cv.dpr = Math.min(uni.getSystemInfoSync().pixelRatio || 2, 3) // 高分屏（三星 S25 是 3 以上）按 3 画：够清楚，不白白多画
        cv.raf = (f: any) => canvas.requestAnimationFrame(f)
        cv.caf = (id: any) => canvas.cancelAnimationFrame(id)
        feed(true) // 画布到手才算开始：进场动画从这一刻起
        startLoop()
      } else if (++tries < 12) setTimeout(grab, 120)
    }).exec()
  }
  grab()
  measure()
  // #endif
}

onMounted(() => { mount(); remeasure() })
onUnmounted(() => {
  cv.alive = false
  stopLoop()
  clearTimeout(popTimer)
  // #ifdef H5
  if (h5Move) window.removeEventListener('pointermove', h5Move)
  if (h5Up) { window.removeEventListener('pointerup', h5Up); window.removeEventListener('pointercancel', h5Up) }
  if (cv.canvas && cv.canvas.parentNode) cv.canvas.parentNode.removeChild(cv.canvas)
  // #endif
  cv.canvas = null; cv.ctx = null
})
// 页面藏起来（跳到别的页、小程序退到后台）不画，露出来接着画
onHide(() => { cv.shown = false; stopLoop(); scrubEnd() })
onShow(() => { cv.shown = true; startLoop() })

watch(() => props.introKey, () => { feed(true); remeasure() })
watch(() => [props.pts, props.baseVals], () => { feed(false); remeasure() }, { deep: true })
// 数据回来、别的卡片出现以后版面会变，等它排好再量一次（小程序里画布尺寸只在这里更新）
function remeasure() { setTimeout(measure, 300); setTimeout(measure, 1200) }
// 进了新单：终点往上弹一下（阻尼弹簧过冲）、一圈冲击环、冒一个小标（母本 simulateV63LiveOrder 里对画布做的那几样）
watch(() => props.surge && props.surge.n, (n) => {
  if (!n) return
  v63Pulse.tipSpringV = -3.8; v63Pulse.surgeActive = true; v63Pulse.surgeWave = 0
  v63Pulse.introStart = clock() - 5000
  surgeText.value = (props.surge && props.surge.text) || surgeText.value
  surgePop.value = true
  clearTimeout(popTimer)
  popTimer = setTimeout(() => { surgePop.value = false }, 1500)
})
</script>

<template>
  <view class="k63-canvas-wrap" id="v63PulseWrap" :style="grow ? 'flex:1 1 auto;max-height:220px;' : ''" data-qa="boss-pulse" @touchstart="onTouchStart" @touchmove.stop.prevent="onTouchMove" @touchend="onTouchEnd" @touchcancel="onTouchEnd">
    <!-- #ifndef H5 -->
    <!-- 开着弹层时把画布藏起来：小程序的画布是原生的一层，在开发者工具（和个别机型）上会浮在弹层上面，线画到面板上去 -->
    <canvas type="2d" id="v63PulseCanvas" data-qa="boss-pulse-canvas" :style="'position:absolute;left:0;top:0;width:100%;height:100%;display:' + (coreUi.overlay ? 'none' : 'block') + ';'"></canvas>
    <!-- #endif -->
    <view class="k63-surge-tag font-mono-num" :class="surgePop ? 'k63-surge-pop' : ''" id="v63SurgeTag">{{ surgeText }}</view>
  </view>
</template>
