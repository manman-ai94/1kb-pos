<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.6.7 一桌一码 · 桌贴码海报：母本没有这一块。从"改低消"弹层的「生成桌贴码」进来，店主或有"后台管理"的人。
// 在一块 1080×1620 的画布上画一张竖版桌贴（黑曜石底、铂金细描边、绯烟红点缀、Outfit 大桌号、纯白底的扫码区），屏幕上按 200×300 缩着看，存相册存的是 1080×1620 原图。
// 码里只写这一张桌的静态桌码（pages/guest/index?scene=桌码）：客人扫了只能进这一桌，换不了桌。
// 现在后端还没配微信的小程序码，这张是本机编码的体验码：海报底部和弹层里都标着"体验码 · 正式营业前换成微信小程序码"。
// 二维码的黑白格由 @/utils/qr 的 qrMatrix() 给；它出错（或这张桌没有桌码）时白底里写一行字，页面不崩。
// 画布的拿法跟 PulseChart.vue 一样：小程序是 <canvas type="2d"> 取节点；网页版直接放一个浏览器原生的 canvas。
import { computed, getCurrentInstance, onMounted, onUnmounted, ref } from 'vue'
import { state as coreState, closeOverlay, showToast } from '../core'
import { live } from '../live'
import { me } from '@/utils/session'
import { qrMatrix } from '@/utils/qr'

const props = defineProps<{ tableId: number }>()
const state = coreState as any
const t = computed<any>(() => ((state.shop && state.shop.tables) || []).find((x: any) => x.id === props.tableId) || null)
const shopName = computed<string>(() => state.shopName || (me as any).shopName || '')
const NOTE = '体验码 · 正式营业前换成微信小程序码'
// 导出的像素
const W = 1080, H = 1620
// 数字和英文用项目里已经加载的 Outfit（只有 400、500 两个字重），中文落到系统字体
const FONT = 'Outfit, -apple-system, "PingFang SC", "HarmonyOS Sans SC", "Noto Sans SC", sans-serif'
const inst = getCurrentInstance()
let cvs: any = null
let alive = false
const ready = ref(false)
const saving = ref(false)
// 相册权限被拒了：出一行提示和"去设置"
const needAuth = ref(false)

function roundRect(ctx: any, x: number, y: number, w: number, h: number, r: number) {
  ctx.beginPath()
  ctx.moveTo(x + r, y)
  ctx.arcTo(x + w, y, x + w, y + h, r)
  ctx.arcTo(x + w, y + h, x, y + h, r)
  ctx.arcTo(x, y + h, x, y, r)
  ctx.arcTo(x, y, x + w, y, r)
  ctx.closePath()
}
/** 一行居中的字；太宽就一号一号缩到放得下 */
function centerText(ctx: any, text: string, y: number, size: number, weight: string, color: any, maxW: number) {
  let s = size
  ctx.font = weight + ' ' + s + 'px ' + FONT
  while (s > 20 && ctx.measureText(text).width > maxW) { s -= 4; ctx.font = weight + ' ' + s + 'px ' + FONT }
  ctx.fillStyle = color
  ctx.fillText(text, W / 2, y)
}

// 二维码真画出来了才算画好：没有桌码、编码出错时白块里只有报错的字，这种图不许存进相册
let drawOk = false
function draw(canvas: any) {
  canvas.width = W; canvas.height = H
  const ctx = canvas.getContext('2d')
  ctx.setTransform(1, 0, 0, 1, 0, 0)
  ctx.textAlign = 'center'
  ctx.textBaseline = 'alphabetic'

  // 1) 黑曜石暗场底：上下的深色渐变，顶上一团绯烟红的光，腰上一团很淡的银光
  let g = ctx.createLinearGradient(0, 0, 0, H)
  g.addColorStop(0, '#12121A'); g.addColorStop(0.45, '#0B0B10'); g.addColorStop(1, '#060609')
  ctx.fillStyle = g
  ctx.fillRect(0, 0, W, H)
  g = ctx.createRadialGradient(W / 2, 80, 0, W / 2, 80, 760)
  g.addColorStop(0, 'rgba(224, 100, 120, 0.20)'); g.addColorStop(1, 'rgba(224, 100, 120, 0)')
  ctx.fillStyle = g
  ctx.fillRect(0, 0, W, 900)
  g = ctx.createRadialGradient(W / 2, 1000, 0, W / 2, 1000, 700)
  g.addColorStop(0, 'rgba(207, 214, 230, 0.07)'); g.addColorStop(1, 'rgba(207, 214, 230, 0)')
  ctx.fillStyle = g
  ctx.fillRect(0, 300, W, 1320)

  // 2) 铂金细描边：外面一圈金属渐变的线，里面再一圈很淡的发丝线
  g = ctx.createLinearGradient(0, 0, W, H)
  g.addColorStop(0, '#F1F4FA'); g.addColorStop(0.35, '#7A8192'); g.addColorStop(0.65, '#CFD6E6'); g.addColorStop(1, '#5C6272')
  ctx.strokeStyle = g
  ctx.lineWidth = 3
  roundRect(ctx, 36, 36, W - 72, H - 72, 56)
  ctx.stroke()
  ctx.strokeStyle = 'rgba(255, 255, 255, 0.08)'
  ctx.lineWidth = 2
  roundRect(ctx, 54, 54, W - 108, H - 108, 42)
  ctx.stroke()

  // 3) 店名、小标、大桌号
  centerText(ctx, shopName.value || '1Kb', 190, 46, '500', '#CFD6E6', 860)
  centerText(ctx, '桌 号 · TABLE', 268, 28, '400', '#8E95A8', 860)
  g = ctx.createLinearGradient(0, 320, 0, 560)
  g.addColorStop(0, '#FFFFFF'); g.addColorStop(1, '#AEB6C8')
  centerText(ctx, t.value ? String(t.value.no) : '', 540, 290, '500', g, 820)
  // 桌号下面一小段绯烟红的线
  ctx.fillStyle = '#E06478'
  roundRect(ctx, W / 2 - 60, 596, 120, 6, 3)
  ctx.fill()

  // 4) 扫码区：纯白底的圆角方块（640×640），码画在正中间，四周留够静区
  const BX = 220, BY = 670, BS = 640
  ctx.fillStyle = '#FFFFFF'
  roundRect(ctx, BX, BY, BS, BS, 48)
  ctx.fill()
  const token = t.value ? String(t.value.qrToken || '') : ''
  let failText = ''
  if (!token) failText = '这张桌还没有桌码'
  else {
    try {
      // 只编这一张桌的桌码，客人换不了桌
      const m = qrMatrix('pages/guest/index?scene=' + encodeURIComponent(token))
      const n = m ? m.length : 0
      if (!n || !m[0] || m[0].length !== n) throw new Error('bad matrix')
      // 一格占几个像素：白块的边长 ÷（码的格数 + 两边各 4 格静区），往下取整（整数像素，边缘不发虚）；剩下的余数匀到四周，静区只多不少
      const cell = Math.floor(BS / (n + 8))
      if (cell < 2) throw new Error('too dense')
      const size = cell * n
      const ox = BX + Math.round((BS - size) / 2), oy = BY + Math.round((BS - size) / 2)
      ctx.fillStyle = '#000000'
      for (let r = 0; r < n; r++) for (let c = 0; c < n; c++) if (m[r][c]) ctx.fillRect(ox + c * cell, oy + r * cell, cell, cell)
    } catch (e) { failText = '二维码生成失败' }
  }
  if (failText) centerText(ctx, failText, BY + BS / 2 + 14, 40, '400', '#3A3D48', BS - 80)
  drawOk = !failText

  // 5) 引导文案、落款、体验码的说明
  centerText(ctx, '微信扫一扫 · 点酒买单', 1408, 54, '500', '#F4F6FA', 900)
  centerText(ctx, '1Kb', 1486, 40, '500', '#CFD6E6', 400)
  centerText(ctx, NOTE, 1540, 26, '400', '#9DA4B8', 900)
}

function mount() {
  alive = true
  // #ifdef H5
  const wrapEl = document.getElementById('shopPosterWrap')
  if (!wrapEl) return
  const canvas = document.createElement('canvas')
  canvas.style.cssText = 'position:absolute;left:0;top:0;width:100%;height:100%;display:block;border-radius:10px;'
  wrapEl.appendChild(canvas)
  cvs = canvas
  try { draw(canvas); ready.value = drawOk } catch (e) { showToast('海报没画出来，再试一次', true) }
  // #endif
  // #ifndef H5
  // 小程序：拿画布节点。组件用了 virtualHost，个别基础库头一下查不到，多试几次
  let tries = 0
  const grab = () => {
    if (!alive || cvs) return
    uni.createSelectorQuery().in(inst && inst.proxy).select('#shopPosterCanvas').fields({ node: true, size: true } as any, (res: any) => {
      if (!alive || cvs) return
      if (res && res.node) {
        cvs = res.node
        try { draw(cvs); ready.value = drawOk } catch (e) { showToast('海报没画出来，再试一次', true) }
      } else if (++tries < 12) setTimeout(grab, 120)
    }).exec()
  }
  grab()
  // #endif
}
onMounted(mount)
onUnmounted(() => {
  alive = false
  // #ifdef H5
  if (cvs && cvs.parentNode) cvs.parentNode.removeChild(cvs)
  // #endif
  cvs = null
})

function saveFail(err: any) {
  saving.value = false
  const msg = String((err && err.errMsg) || '')
  if (/cancel/i.test(msg)) return
  if (/auth/i.test(msg)) { needAuth.value = true; showToast('没有相册权限：在小程序右上角 ··· → 设置 里打开"添加到相册"', true); return }
  showToast('保存失败：' + (msg || '再试一次'), true)
}
function save() {
  if (saving.value) return
  // #ifdef MP-WEIXIN
  if (!ready.value || !cvs) { showToast('海报还没画好', true); return }
  saving.value = true
  needAuth.value = false
  // 不写截哪一块：整张画布原样导出成 1080×1620 的 PNG
  ;(uni as any).canvasToTempFilePath({
    canvas: cvs, destWidth: W, destHeight: H, fileType: 'png',
    success: (r: any) => {
      uni.saveImageToPhotosAlbum({
        filePath: r.tempFilePath,
        success: () => { saving.value = false; showToast((t.value ? t.value.no + ' ' : '') + '桌贴码已存到相册') },
        fail: saveFail,
      })
    },
    fail: saveFail,
  }, inst && inst.proxy)
  // #endif
  // #ifndef MP-WEIXIN
  showToast('请在小程序里保存', true)
  // #endif
}
function openSet() { (uni as any).openSetting({}) }
</script>

<template>
  <view v-if="live.on" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/82 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3" data-qa="shop-poster-sheet">
      <view class="flex items-center justify-between">
        <view>
          <view class="text-sm font-semibold text-[#F4F6FA]">{{ t ? t.no + ' · ' : '' }}桌贴码</view>
          <view class="text-[10px] text-[#8E95A8] mt-0.5" data-qa="shop-poster-note">{{ NOTE }}</view>
        </view>
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" data-qa="shop-poster-close" @click="closeOverlay()">✕</view>
      </view>
      <view class="flex items-center justify-center">
        <view id="shopPosterWrap" style="position:relative;width:200px;height:300px;" data-qa="shop-poster-canvas">
          <!-- #ifndef H5 -->
          <canvas type="2d" id="shopPosterCanvas" style="width:200px;height:300px;display:block;"></canvas>
          <!-- #endif -->
        </view>
      </view>
      <view class="text-[10px] text-[#8E95A8] text-center">只含本桌桌码 · 导出 1080×1620</view>
      <view v-if="needAuth" class="flex items-center justify-between gap-2" data-qa="shop-poster-auth">
        <text class="text-[10px] text-[#E5687D] min-w-0">没有相册权限：在小程序右上角 ··· → 设置 里打开"添加到相册"</text>
        <view class="as-btn px-4 py-2.5 rounded-full btn-silver text-xs text-center shrink-0" data-qa="shop-poster-setting" @click="openSet()">去设置</view>
      </view>
      <view class="as-btn w-full py-3 rounded-full text-xs text-center" :class="ready && !saving ? 'btn-vapor' : 'btn-dark'" data-qa="shop-poster-save" @click="save()">{{ saving ? '保存中…' : '保存到相册' }}</view>
    </view>
  </view>
</template>
