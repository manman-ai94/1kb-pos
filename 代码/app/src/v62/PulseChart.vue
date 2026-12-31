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
import { computed, getCurrentInstance, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { ui as coreUi } from './core'
import { onHide, onShow } from '@dcloudio/uni-app'

const props = defineProps<{
  pts: { t: string; rev: number; future?: boolean }[] // 主线的点（元；0.9.4 #5 future=true 表示未到的未来刻度，横轴照画但实线截断）
  baseVals: number[] // 对比基准每个点的数（元），没有就传空数组：不画虚线和光晕带
  introKey: string // 换了时间段、换了对比基准就变：重新从左到右画出来一遍
  surge?: { n: number; text: string } | null // 进了新单：终点弹一下、冒一个小标（n 变了才算一次）
  settled?: boolean // 不要进场动画（截图对比用，对应母本网址上的 settled=1）
  grow?: boolean // 2026-12-17：外面的卡有富余高度时曲线跟着长高（最高 220），老板首页用；不传照旧固定高
  loading?: boolean // 1.5.1：加载骨架态（隐藏画布并暂停 rAF，避免画出无刻度的裸红线）
  layoutKey?: string // 1.5.1：同页其它卡片高度变化时变更，驱动小程序即时复量画布防拉伸压缩
}>()
const emit = defineEmits<{ (e: 'scrub', ratio: number | null): void }>()

const PAD_L = 16
const PAD_R = 16
const PAD_T = 13
const PAD_B = 12

// 1.5.1 原生 DOM 横轴刻度（与画布 PAD_L/PAD_R 逐像素对齐，彻底免受 Canvas 位图拉伸变形与小数像素模糊影响）
const axisLabels = computed(() => {
  if (props.loading) return []
  const pts = props.pts || []
  if (!pts.length) return []
  let lastReal = pts.length - 1
  while (lastReal > 0 && pts[lastReal] && pts[lastReal].future) lastReal--
  const dense = pts.length > 9
  const activeMajorIdx = dense ? Math.floor(lastReal / 4) * 4 : lastReal
  const denom = Math.max(pts.length - 1, 1)
  const out: { idx: number; t: string; left: string; active: boolean; future: boolean }[] = []
  for (let i = 0; i < pts.length; i++) {
    if (dense && i % 4 !== 0 && i !== pts.length - 1) continue
    const p = pts[i]
    const t = String((p && p.t) || '').trim()
    if (!t) continue
    const active = i === lastReal || (dense && i === activeMajorIdx)
    out.push({
      idx: i,
      t,
      left: `${((i / denom) * 100).toFixed(4)}%`,
      active,
      future: !!(p && p.future),
    })
  }
  return out
})

// ==================== 6.3 Portable Canvas 2D Pulse Engine ====================
const v63Pulse: any = {
  pts: [], baseVals: [], mainSamples: [], baseSamples: [],
  drawProgress: 0, introStart: 0, scrubRatio: null, scrubbing: false,
  tipSpringY: 0, tipSpringV: 0, surgeWave: 0, surgeActive: false, rafId: null,
  lastDrawMs: 0,
  // 0.9.10 几何与样条缓存：尺寸/数据不变时零重算、零对象分配，彻底消灭每秒 2.3 万对象 GC
  cacheKey: '', cache: null as any,
}
// 画布这一头的东西：画布节点、画笔、宽高、像素比、怎么喊下一帧
const cv: any = { canvas: null, ctx: null, W: 325, H: 102, dpr: 2, raf: null, caf: null, wrapEl: null, left: 0, width: 0, alive: false, shown: true, gradKey: '', grads: null as any }
const T0 = Date.now()
const clock = () => Date.now() - T0
const surgePop = ref(false)
const surgeText = ref('+¥188')
let popTimer: any = null
let remeasureTimer: any = null
let remeasureTimer2: any = null
let tickMeasureQueued = false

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

function buildPulseCache(W: number, H: number, tipSpringY: number) {
  const pts = v63Pulse.pts, bVals = v63Pulse.baseVals
  const padL = PAD_L, padR = PAD_R, padT = PAD_T, padB = PAD_B
  const bottomY = H - padB, usableW = Math.max(1, W - padL - padR), usableH = Math.max(1, H - padT - padB)
  let lastReal = pts.length - 1
  while (lastReal > 0 && pts[lastReal] && pts[lastReal].future) lastReal--
  let maxV = 100
  for (let i = 0; i <= lastReal; i++) {
    const r = Number(pts[i] && pts[i].rev) || 0
    if (r > maxV) maxV = r
  }
  const hasFullBase = pts.length >= 2 && bVals.length === pts.length
  if (hasFullBase) {
    for (let i = 0; i < bVals.length; i++) {
      const r = Number(bVals[i]) || 0
      if (r > maxV) maxV = r
    }
  }
  maxV *= 1.1
  const denom = Math.max(pts.length - 1, 1)
  const cs = pts.map((p: any, i: number) => {
    const isActiveEnd = i === lastReal
    const rev = Number(p && p.rev) || 0
    const x = padL + (i * usableW) / denom
    const y = padT + usableH - (rev / maxV) * usableH + (isActiveEnd ? tipSpringY : 0)
    const bRev = hasFullBase && bVals[i] != null ? (Number(bVals[i]) || 0) : null
    const bY = bRev !== null ? padT + usableH - (bRev / maxV) * usableH : null
    return { x, y, rev, t: p && p.t, baseY: bY, future: !!(p && p.future) }
  })
  const clampY = (list: any[]) => {
    for (let i = 0; i < list.length; i++) list[i].y = Math.min(bottomY, Math.max(padT, list[i].y))
    return list
  }
  const realCs = cs.slice(0, lastReal + 1)
  const smoothSteps = pts.length > 10 ? 8 : 26
  const mainSamples = realCs.length >= 2
    ? clampY(v63SampleSmooth(realCs, 'y', smoothSteps))
    : clampY([{ x: realCs[0].x, y: realCs[0].y }])
  const hasBase = hasFullBase && cs.every((c: any) => c.baseY !== null)
  const baseSamples = hasBase ? clampY(v63SampleSmooth(cs, 'baseY', smoothSteps)) : []
  v63Pulse.mainSamples = mainSamples
  v63Pulse.baseSamples = baseSamples
  return { padL, padR, padT, padB, bottomY, usableW, usableH, lastReal, cs, mainSamples, hasBase, baseSamples }
}

function getGrads(ctx: any, W: number, H: number, padL: number, padR: number, padT: number, bottomY: number) {
  const gk = `${W}|${H}`
  if (cv.gradKey === gk && cv.grads) return cv.grads
  const dgAhead = ctx.createLinearGradient(0, padT, 0, bottomY)
  dgAhead.addColorStop(0, 'rgba(196,37,61,0.22)')
  dgAhead.addColorStop(1, 'rgba(196,37,61,0.02)')
  const dgBehind = ctx.createLinearGradient(0, padT, 0, bottomY)
  dgBehind.addColorStop(0, 'rgba(207,214,230,0.12)')
  dgBehind.addColorStop(1, 'rgba(196,37,61,0.02)')
  const ag = ctx.createLinearGradient(0, padT, 0, bottomY)
  ag.addColorStop(0, 'rgba(196,37,61,0.16)')
  ag.addColorStop(1, 'rgba(196,37,61,0)')
  const lg = ctx.createLinearGradient(padL, 0, W - padR, 0)
  lg.addColorStop(0, '#8A1529')
  lg.addColorStop(0.55, '#C82841')
  lg.addColorStop(1, '#F25E79')
  cv.gradKey = gk
  cv.grads = { dgAhead, dgBehind, ag, lg }
  return cv.grads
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
  const rw = Math.round(W * dpr), rh = Math.round(H * dpr)
  if (canvas.width !== rw || canvas.height !== rh) {
    canvas.width = rw; canvas.height = rh
    cv.gradKey = ''
  }
  const ctx = cv.ctx || (cv.ctx = canvas.getContext('2d'))
  if (!ctx) return
  const pts = v63Pulse.pts
  if (props.loading || pts.length < 1) {
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
    ctx.clearRect(0, 0, W, H)
    return
  }

  const springActive = Math.abs(v63Pulse.tipSpringY) > 0.04 || Math.abs(v63Pulse.tipSpringV) > 0.04
  if (springActive) {
    v63Pulse.tipSpringV = (v63Pulse.tipSpringV + (-0.18 * v63Pulse.tipSpringY)) * 0.78
    v63Pulse.tipSpringY += v63Pulse.tipSpringV
  } else {
    v63Pulse.tipSpringY = 0
    v63Pulse.tipSpringV = 0
  }

  const rawP = Math.min(1, Math.max(0, (now - v63Pulse.introStart) / 1000))
  v63Pulse.drawProgress = 1 - Math.pow(1 - rawP, 4)

  // 稳态（入场已走完、无新单弹跳、无手指拖动）降频到 ~30fps，把逻辑线程让给真机滚动与点击
  const need60 = v63Pulse.drawProgress < 0.999 || v63Pulse.scrubRatio !== null || springActive || v63Pulse.surgeActive
  if (!need60 && now - v63Pulse.lastDrawMs < 32) return
  v63Pulse.lastDrawMs = now

  ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
  ctx.clearRect(0, 0, W, H)

  const ck = `${W}|${H}|${springActive ? v63Pulse.tipSpringY.toFixed(2) : '0'}`
  if (!v63Pulse.cache || v63Pulse.cacheKey !== ck) {
    v63Pulse.cache = buildPulseCache(W, H, v63Pulse.tipSpringY)
    v63Pulse.cacheKey = ck
  }
  const { padL, padR, padT, bottomY, usableW, lastReal, mainSamples, hasBase, baseSamples } = v63Pulse.cache
  const grads = getGrads(ctx, W, H, padL, padR, padT, bottomY)

  // Swiss Watch Bottom Rail Ticks（33 次独立 stroke 合并为 2 次批处理，视觉完全一致）
  ctx.save()
  ctx.lineWidth = 0.65
  ctx.strokeStyle = 'rgba(255,255,255,0.06)'
  ctx.beginPath()
  ctx.moveTo(padL, bottomY); ctx.lineTo(W - padR, bottomY)
  for (let i = 0; i <= 32; i++) {
    if (i % 8 === 0) continue
    const tx = padL + (i / 32) * usableW
    ctx.moveTo(tx, bottomY); ctx.lineTo(tx, bottomY - 2)
  }
  ctx.stroke()
  ctx.strokeStyle = 'rgba(207,214,230,0.16)'
  ctx.beginPath()
  for (let i = 0; i <= 32; i += 8) {
    const tx = padL + (i / 32) * usableW
    ctx.moveTo(tx, bottomY); ctx.lineTo(tx, bottomY - 4)
  }
  ctx.stroke()
  ctx.restore()

  const visCount = mainSamples.length === 1 ? 1 : Math.max(2, Math.floor(mainSamples.length * v63Pulse.drawProgress))
  const visBaseFullCount = hasBase ? Math.max(2, Math.floor(baseSamples.length * v63Pulse.drawProgress)) : 0
  const visBaseRibbonCount = hasBase && visCount >= 2 ? Math.min(visCount, baseSamples.length) : 0

  // Delta Ribbon（仅画到实线已到达的刻度，不盖到未来空白时段）
  if (hasBase && visCount >= 2 && visBaseRibbonCount === visCount) {
    ctx.save(); ctx.beginPath()
    ctx.moveTo(mainSamples[0].x, mainSamples[0].y)
    for (let i = 1; i < visCount; i++) ctx.lineTo(mainSamples[i].x, mainSamples[i].y)
    for (let i = visBaseRibbonCount - 1; i >= 0; i--) ctx.lineTo(baseSamples[i].x, baseSamples[i].y)
    ctx.closePath()
    const lastAhead = mainSamples[visCount - 1].y <= baseSamples[visBaseRibbonCount - 1].y
    ctx.fillStyle = lastAhead ? grads.dgAhead : grads.dgBehind
    ctx.fill(); ctx.restore()
  }

  // Crimson Under-Glow
  if (visCount >= 2) {
    ctx.save(); ctx.beginPath()
    ctx.moveTo(mainSamples[0].x, bottomY)
    for (let i = 0; i < visCount; i++) ctx.lineTo(mainSamples[i].x, mainSamples[i].y)
    ctx.lineTo(mainSamples[visCount - 1].x, bottomY); ctx.closePath()
    ctx.fillStyle = grads.ag; ctx.fill(); ctx.restore()
  }

  // Ghost Baseline Dashed Curve（对比虚线画满全营业日 06:00–06:00，方便对照整夜走势）
  if (hasBase && visBaseFullCount > 1) {
    ctx.save(); ctx.setLineDash([2.5, 3.5]); ctx.strokeStyle = 'rgba(207,214,230,0.34)'; ctx.lineWidth = 1.1
    ctx.beginPath(); ctx.moveTo(baseSamples[0].x, baseSamples[0].y)
    for (let i = 1; i < visBaseFullCount; i++) ctx.lineTo(baseSamples[i].x, baseSamples[i].y)
    ctx.stroke(); ctx.restore()
  }

  // 3-Layer Optical-Fiber Crimson Curve
  if (visCount >= 2) {
    const strokeCurve = () => {
      ctx.beginPath()
      ctx.moveTo(mainSamples[0].x, mainSamples[0].y)
      for (let i = 1; i < visCount; i++) ctx.lineTo(mainSamples[i].x, mainSamples[i].y)
    }
    ctx.save(); ctx.lineCap = 'round'; ctx.lineJoin = 'round'
    ctx.strokeStyle = 'rgba(196,37,61,0.24)'; ctx.lineWidth = 6.8; strokeCurve(); ctx.stroke()
    ctx.strokeStyle = grads.lg; ctx.lineWidth = 2.2; strokeCurve(); ctx.stroke()
    ctx.strokeStyle = 'rgba(255,225,232,0.52)'; ctx.lineWidth = 0.75; strokeCurve(); ctx.stroke()
    ctx.restore()
  }

  // Optical-Fiber Comet Streamer（入场完 1.3s 避开刚进页滚动高峰再启；52 次分段 stroke 合并为 2 次渐变绘制，更顺滑且省 95% 桥接）
  const cycleMs = 2800
  const rawC = (now % cycleMs) / cycleMs
  let arrivalFlare = 0
  if (now - v63Pulse.introStart > 1300 && v63Pulse.drawProgress > 0.92 && visCount > 10 && v63Pulse.scrubRatio === null) {
    if (rawC < 0.74) {
      const u = rawC / 0.74
      const eased = u < 0.5 ? 2 * u * u : 1 - Math.pow(-2 * u + 2, 2) / 2
      const headIdx = Math.min(visCount - 1, Math.floor(eased * (visCount - 1)))
      const tailLen = Math.min(26, headIdx)
      if (tailLen >= 2) {
        const startIdx = headIdx - tailLen
        const tp = mainSamples[startIdx]
        const hp = mainSamples[headIdx]
        ctx.save()
        ctx.lineCap = 'round'; ctx.lineJoin = 'round'
        const traceTail = () => {
          ctx.beginPath()
          ctx.moveTo(tp.x, tp.y)
          for (let i = startIdx + 1; i <= headIdx; i++) ctx.lineTo(mainSamples[i].x, mainSamples[i].y)
        }
        const og = ctx.createLinearGradient(tp.x, tp.y, hp.x, hp.y)
        og.addColorStop(0, 'rgba(255, 94, 128, 0)')
        og.addColorStop(0.55, 'rgba(255, 94, 128, 0.28)')
        og.addColorStop(1, 'rgba(255, 94, 128, 0.62)')
        ctx.strokeStyle = og; ctx.lineWidth = 5.4; traceTail(); ctx.stroke()
        const wg = ctx.createLinearGradient(tp.x, tp.y, hp.x, hp.y)
        wg.addColorStop(0, 'rgba(255, 244, 247, 0)')
        wg.addColorStop(0.55, 'rgba(255, 244, 247, 0.42)')
        wg.addColorStop(1, 'rgba(255, 244, 247, 0.96)')
        ctx.strokeStyle = wg; ctx.lineWidth = 2.0; traceTail(); ctx.stroke()
        // Luminous comet head spark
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
  const last = mainSamples[visCount - 1]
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
}

// ==================== 母本的 mountV63BoardInteractive()、stopV63BoardLoops() ====================
function stopLoop() {
  if (v63Pulse.rafId != null && cv.caf) { try { cv.caf(v63Pulse.rafId) } catch (e) {} }
  v63Pulse.rafId = null
}
function startLoop() {
  if (!cv.alive || !cv.shown || !cv.canvas || !cv.raf || v63Pulse.rafId != null || (coreUi as any).overlay || props.loading) return
  const tick = () => {
    v63Pulse.rafId = null
    if (!cv.alive || !cv.shown || !cv.canvas || (coreUi as any).overlay || props.loading) return
    try { drawPulse63Frame(clock()) } catch (e) { /* 这一帧画坏了不连累下一帧 */ }
    v63Pulse.rafId = cv.raf(tick)
  }
  v63Pulse.rafId = cv.raf(tick)
}
// 把页面给的数放进引擎。replay：重新从左到右画一遍（换了时间段、换了对比基准）
function feed(replay: boolean) {
  const hadPts = v63Pulse.pts.length >= 1
  const nextPts = props.pts || []
  v63Pulse.pts = nextPts
  v63Pulse.baseVals = props.baseVals || []
  v63Pulse.cache = null
  v63Pulse.cacheKey = ''
  v63Pulse.lastDrawMs = 0
  if (replay || (!hadPts && nextPts.length >= 1)) {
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
  setScrub(Math.max(0, Math.min(1, (cx - cv.left - PAD_L) / Math.max(cv.width - PAD_L - PAD_R, 1))))
}
const scrubEnd = () => {
  if (v63Pulse.scrubbing) { v63Pulse.scrubbing = false; setScrub(null) }
}

const inst = getCurrentInstance()
// 小程序：量一下框在屏幕上的左边和宽（手指的位置要靠它换算），并同步画布宽高防拉伸/压缩
function measure(forceRedraw = false) {
  // #ifndef H5
  if (!cv.alive) return
  uni.createSelectorQuery().in(inst && inst.proxy).select('#v63PulseWrap').boundingClientRect((r: any) => {
    if (!cv.alive || !r || !(r.width > 10) || !(r.height > 10)) return
    cv.left = r.left
    cv.width = r.width
    if (cv.canvas) {
      const changed = Math.abs(cv.W - r.width) >= 0.5 || Math.abs(cv.H - r.height) >= 0.5
      if (changed) {
        cv.W = r.width
        cv.H = r.height
        v63Pulse.cache = null
        v63Pulse.cacheKey = ''
        v63Pulse.lastDrawMs = 0
        if (forceRedraw && !props.loading && !(coreUi as any).overlay && cv.shown) {
          try { drawPulse63Frame(clock()) } catch (e) {}
        }
      }
    }
  }).exec()
  // #endif
}
// 手指（小程序、App）。网页版用下面挂的 pointer 事件，这三个在网页版里什么都不做
function onTouchStart(e: any) {
  // #ifndef H5
  if (props.loading) return
  const t = e.touches && e.touches[0]
  if (!t) return
  measure(true)
  v63Pulse.scrubbing = true
  if (cv.width) scrubAt(t.clientX != null ? t.clientX : t.pageX)
  // #endif
}
function onTouchMove(e: any) {
  // #ifndef H5
  if (props.loading) return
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
// #ifndef H5
let grabTimer: any = null
let grabTries = 0
function ensureCanvasNode() {
  if (!cv.alive || cv.canvas) return
  clearTimeout(grabTimer)
  uni.createSelectorQuery().in(inst && inst.proxy).select('#v63PulseCanvas').fields({ node: true, size: true } as any, (res: any) => {
    if (!cv.alive || cv.canvas) return
    if (res && res.node) {
      const canvas = res.node
      cv.canvas = canvas; cv.ctx = null
      if (res.width > 10 && res.height > 10) { cv.W = res.width; cv.H = res.height }
      let pr = 2
      try { const wi: any = (uni as any).getWindowInfo ? (uni as any).getWindowInfo() : uni.getSystemInfoSync(); pr = wi.pixelRatio || 2 } catch (e) {}
      cv.dpr = Math.min(pr, 2) // 0.9.10 封顶 2 倍像素比（直降 55.6% 填充像素，高端机一样锐利且零掉帧）
      cv.raf = (f: any) => canvas.requestAnimationFrame(f)
      cv.caf = (id: any) => canvas.cancelAnimationFrame(id)
      feed(true) // 画布到手才算开始：进场动画从这一刻起
      startLoop()
      scheduleMeasure(true, 260)
    } else if (++grabTries < 16) {
      grabTimer = setTimeout(ensureCanvasNode, 120)
    }
  }).exec()
}
// #endif
function mount() {
  cv.alive = true
  feed(true)
  // #ifdef H5
  const wrapEl = document.getElementById('v63PulseWrap')
  if (!wrapEl) return
  const canvas = document.createElement('canvas')
  canvas.id = 'v63PulseCanvas'
  canvas.style.cssText = 'position:absolute;left:0;top:0;width:100%;height:100%;display:block;opacity:' + (props.loading ? '0' : '1') + ';' // 0.6.4：画布不占地方（不然它自带的 150 高会把弹性高度的卡撑大）
  wrapEl.insertBefore(canvas, wrapEl.firstChild)
  cv.wrapEl = wrapEl; cv.canvas = canvas; cv.ctx = null
  cv.dpr = window.devicePixelRatio || 2
  cv.raf = (f: any) => window.requestAnimationFrame(f)
  cv.caf = (id: any) => window.cancelAnimationFrame(id)
  const at = (cx: number) => { const r = wrapEl.getBoundingClientRect(); cv.left = r.left; cv.width = r.width; scrubAt(cx) }
  wrapEl.onpointerdown = (e: any) => { if (props.loading) return; v63Pulse.scrubbing = true; at(e.clientX) }
  h5Move = (e: any) => { if (v63Pulse.scrubbing && !props.loading) at(e.clientX) }
  h5Up = () => scrubEnd()
  window.addEventListener('pointermove', h5Move)
  window.addEventListener('pointerup', h5Up)
  window.addEventListener('pointercancel', h5Up)
  startLoop()
  // #endif
  // #ifndef H5
  // 小程序：拿画布节点。组件用了 virtualHost，先在组件里找；找不到（个别基础库在虚拟节点的组件里查不到）就再试几次
  grabTries = 0
  ensureCanvasNode()
  measure(false)
  // #endif
}

onMounted(() => { mount() })
onUnmounted(() => {
  cv.alive = false
  stopLoop()
  clearTimeout(popTimer)
  clearTimeout(remeasureTimer)
  clearTimeout(remeasureTimer2)
  // #ifndef H5
  clearTimeout(grabTimer)
  // #endif
  // #ifdef H5
  if (h5Move) window.removeEventListener('pointermove', h5Move)
  if (h5Up) { window.removeEventListener('pointerup', h5Up); window.removeEventListener('pointercancel', h5Up) }
  if (cv.canvas && cv.canvas.parentNode) cv.canvas.parentNode.removeChild(cv.canvas)
  // #endif
  cv.canvas = null; cv.ctx = null; cv.grads = null; cv.gradKey = ''
})
// 页面藏起来（跳到别的页、小程序退到后台）或上方盖着弹层时直接停掉 rAF，避免后台白吃 JS 线程
onHide(() => { cv.shown = false; stopLoop(); scrubEnd() })
onShow(() => {
  cv.shown = true
  // #ifndef H5
  if (!cv.canvas) { grabTries = 0; ensureCanvasNode() }
  // #endif
  startLoop()
  scheduleMeasure(true, 220)
})
watch(() => !!(coreUi as any).overlay, (open) => {
  if (open) { stopLoop(); scrubEnd() }
  else {
    v63Pulse.lastDrawMs = 0
    // #ifndef H5
    if (!cv.canvas) { grabTries = 0; ensureCanvasNode() }
    // #endif
    startLoop()
    scheduleMeasure(true, 220)
  }
})
watch(() => !!props.loading, (isLoading) => {
  // #ifdef H5
  if (cv.canvas) cv.canvas.style.opacity = isLoading ? '0' : '1'
  // #endif
  if (isLoading) {
    stopLoop()
    scrubEnd()
    if (cv.canvas && cv.ctx) {
      try { cv.ctx.setTransform(cv.dpr, 0, 0, cv.dpr, 0, 0); cv.ctx.clearRect(0, 0, cv.W, cv.H) } catch (e) {}
    }
  } else {
    // #ifndef H5
    if (!cv.canvas) { grabTries = 0; ensureCanvasNode() }
    // #endif
    feed(true)
    startLoop()
    scheduleMeasure(true, 220)
  }
})

function scheduleMeasure(immediate = false, delay = 220) {
  // #ifndef H5
  if (immediate && !tickMeasureQueued) {
    tickMeasureQueued = true
    nextTick(() => {
      tickMeasureQueued = false
      if (cv.alive && !props.loading) measure(true)
    })
  }
  clearTimeout(remeasureTimer)
  clearTimeout(remeasureTimer2)
  remeasureTimer = setTimeout(() => { if (cv.alive && !props.loading) measure(true) }, delay)
  remeasureTimer2 = setTimeout(() => { if (cv.alive && !props.loading) measure(true) }, 650)
  // #endif
}
watch(() => props.introKey, () => { feed(true); scheduleMeasure(true, 220) })
watch(() => props.layoutKey, () => { scheduleMeasure(true, 220) })
// 带位置滚动整数哈希替代 deep: true（零对象分配、区分 null 与 0、防同和抵消漏刷），数据落定后防抖复量一次尺寸防 grow 拉伸
watch(() => {
  const p = props.pts || []
  const b = props.baseVals || []
  let h = (p.length * 131 + b.length * 17) | 0
  for (let i = 0; i < p.length; i++) {
    const it = p[i]
    const v = Math.round((Number(it && it.rev) || 0) * 100)
    const t = String((it && it.t) || '')
    const tc = t.length ? (t.charCodeAt(0) * 31 + t.charCodeAt(t.length - 1)) : 0
    h = (Math.imul(h, 31) + v + (it && it.future ? 17 : 3) + tc) | 0
  }
  for (let i = 0; i < b.length; i++) {
    const bv = b[i] == null ? -999991 : Math.round((Number(b[i]) || 0) * 100)
    h = (Math.imul(h, 31) + bv) | 0
  }
  return `${p.length}|${b.length}|${h}`
}, () => { feed(false); scheduleMeasure(true, 260) })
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
  <view
    class="k63-pulse-stage"
    :class="grow ? 'k63-pulse-stage-grow' : ''"
    data-qa="boss-pulse"
    @touchstart="onTouchStart"
    @touchmove.stop.prevent="onTouchMove"
    @touchend="onTouchEnd"
    @touchcancel="onTouchEnd"
  >
    <view class="k63-canvas-wrap" id="v63PulseWrap">
      <!-- #ifndef H5 -->
      <!-- 开着弹层时 display:none 隐藏防浮在弹层上；加载骨架态时仅清画布+opacity:0 保持节点存活，确保首屏 grab() 拿得到节点与宽高 -->
      <canvas
        type="2d"
        id="v63PulseCanvas"
        data-qa="boss-pulse-canvas"
        :style="'position:absolute;left:0;top:0;width:100%;height:100%;display:' + (coreUi.overlay ? 'none' : 'block') + ';opacity:' + (loading ? '0' : '1') + ';'"
      ></canvas>
      <!-- #endif -->
      <view class="k63-surge-tag font-mono-num" :class="surgePop ? 'k63-surge-pop' : ''" id="v63SurgeTag">{{ surgeText }}</view>
    </view>
    <view v-if="!loading && axisLabels.length" class="k63-pulse-axis font-mono-num" data-qa="boss-pulse-axis">
      <view
        v-for="item in axisLabels"
        :key="item.idx"
        class="k63-pulse-axis-lbl"
        :class="item.active ? 'k63-pulse-axis-lbl-on' : (item.future ? 'k63-pulse-axis-lbl-fut' : '')"
        :style="'left:' + item.left + ';'"
      >{{ item.t }}</view>
    </view>
    <view v-if="loading" class="k63-pulse-skel" data-qa="boss-pulse-loading">
      <view class="k63-pulse-skel-rail"></view>
      <view class="k63-pulse-skel-ticks">
        <view v-for="i in 6" :key="i" class="k63-pulse-skel-tick"></view>
      </view>
    </view>
  </view>
</template>
