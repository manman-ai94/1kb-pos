<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 20% 疯狂 #1：黑曜石收工战绩卡（Canvas 2D 真出图 · 双模式：我今夜调的 / 全店脱敏战报）
// 严守红线：金额默认彻底脱敏隐藏；严禁放二维码、外跳链接、客名/手机尾号、虚假“超越同城XX%”；仅留极克制纯文字角标 POWERED BY 1KB。
import { computed, getCurrentInstance, onMounted, onUnmounted, ref, watch } from 'vue'
import { state as coreState, closeOverlay, showToast } from '../core'
import { live, refreshBossBooks, refreshMenu } from '../live'
import { me } from '@/utils/session'
import { tapHaptic } from '@/utils/devicePrefs'

const props = defineProps<{
  defaultMode?: 'mine' | 'shop'
  mineOrders?: number
  mineMonthOrders?: number
}>()

const state = coreState as any
const inst = getCurrentInstance()

const canShopMode = computed(() => state.role === 'boss')
const mode = ref<'mine' | 'shop'>(props.defaultMode === 'shop' && canShopMode.value ? 'shop' : 'mine')
const isMineMode = computed(() => mode.value === 'mine')
const isShopMode = computed(() => mode.value === 'shop')

const W = 900
const H = 1350
const FONT = 'Outfit, -apple-system, "PingFang SC", "HarmonyOS Sans SC", "Noto Sans SC", sans-serif'

const shopName = computed<string>(() => state.shopName || me.shopName || '1Kb 酒馆')
const staffName = computed<string>(() => state.currentStaff || me.nickname || '调酒师')

function nowHHMM(): string {
  const d = new Date()
  const p = (v: number) => (v < 10 ? '0' + v : String(v))
  return `${p(d.getHours())}:${p(d.getMinutes())}`
}

const shiftDateLabel = computed<string>(() => {
  const raw = state.shift && state.shift.name ? String(state.shift.name) : ''
  return raw || '今夜营业班'
})

// 「我今夜调的」纯真实脱敏口径：仅统计酒水销售行（剔除充值与扣回），不曝金额
const mySaleLines = computed<any[]>(() =>
  (state.commissions || []).filter((c: any) => c && (!c._kind || c._kind === 'sale' || c._kind === 'promo_sale') && Number(c.earn) >= 0),
)
const myHeroCount = computed<number>(() => {
  if (props.mineOrders != null && props.mineOrders > 0) return Number(props.mineOrders)
  const saleOnly = mySaleLines.value.filter((c: any) => !c._kind || c._kind === 'sale')
  return saleOnly.length || mySaleLines.value.length
})
const myHeroUnit = computed<string>(() => (props.mineOrders != null && props.mineOrders > 0 ? '单' : '笔'))
const myTopDrink = computed<string>(() => {
  const counts: Record<string, number> = {}
  mySaleLines.value.forEach((c: any) => {
    const clean = String(c.item || '').replace(/^促销\s*·\s*/, '').replace(/\s*×\d+.*$/, '').replace(/\s*\(.*\)$/, '').trim()
    if (!clean || clean.includes('充值')) return
    counts[clean] = (counts[clean] || 0) + 1
  })
  let best = ''
  let max = 0
  Object.keys(counts).forEach((k) => {
    if (counts[k] > max) { max = counts[k]; best = k }
  })
  return best
})

// 「全店脱敏战报」纯真实口径（同 ClosingPosterModal，零编造排行）
const shopCups = computed<number>(() =>
  (state.menu || []).filter((m: any) => m && !m.isGroupPkg).reduce((s: number, m: any) => s + (Number(m.sales) || 0), 0),
)
const shopTopDrink = computed<string>(() => {
  const list = [...(state.menu || [])].filter((m: any) => m && !m.isGroupPkg).sort((a: any, b: any) => (b.sales || 0) - (a.sales || 0))
  const top = list[0]
  if (live.on) return top && top.sales > 0 ? String(top.name) : '今晚刚刚开场'
  return (top && top.name) || '迷迭香金汤力'
})
const shopStoryLine = computed<string>(() => {
  const t = (state.dashboardData && state.dashboardData.today) || {}
  const n = Math.max(1, Number(t.nights) || 1)
  const guests = new Set(
    (state.lockers || []).filter((l: any) => l && l.occupied).map((l: any) => (l.guest || '') + '|' + (l.tail || '')),
  ).size
  if (t.lastSettleAt) return `第 ${n} 个营业夜 · 最晚一桌 ${t.lastSettleAt} 落幕`
  if (guests > 0) return `第 ${n} 个营业夜 · 为 ${guests} 位熟客留住好酒`
  return `第 ${n} 个营业夜 · 今夜顺利打烊，明晚见`
})

let cvs: any = null
let alive = false
const ready = ref(false)
const saving = ref(false)
const needAuth = ref(false)
// H5 端导出 dataURL 供长按直接保存
const h5PreviewUrl = ref('')

function roundRect(ctx: any, x: number, y: number, w: number, h: number, r: number) {
  ctx.beginPath()
  ctx.moveTo(x + r, y)
  ctx.arcTo(x + w, y, x + w, y + h, r)
  ctx.arcTo(x + w, y + h, x, y + h, r)
  ctx.arcTo(x, y + h, x, y, r)
  ctx.arcTo(x, y, x + w, y, r)
  ctx.closePath()
}

function fitText(ctx: any, text: string, x: number, y: number, size: number, weight: string, color: any, maxW: number) {
  let s = size
  ctx.font = `${weight} ${s}px ${FONT}`
  while (s > 18 && ctx.measureText(text).width > maxW) {
    s -= 3
    ctx.font = `${weight} ${s}px ${FONT}`
  }
  let out = text
  while (out.length > 2 && ctx.measureText(out).width > maxW) {
    out = out.slice(0, -2) + '…'
  }
  ctx.fillStyle = color
  ctx.fillText(out, x, y)
}

function drawPoster(canvas: any) {
  canvas.width = W
  canvas.height = H
  const ctx = canvas.getContext('2d')
  ctx.setTransform(1, 0, 0, 1, 0, 0)
  ctx.textAlign = 'center'
  ctx.textBaseline = 'alphabetic'

  // 1) 90% 哑光黑曜石底 + 极克制顶部绯烟暗晕
  let g = ctx.createLinearGradient(0, 0, 0, H)
  g.addColorStop(0, '#13131C')
  g.addColorStop(0.5, '#0A0A0F')
  g.addColorStop(1, '#060609')
  ctx.fillStyle = g
  ctx.fillRect(0, 0, W, H)

  g = ctx.createRadialGradient(W / 2, 120, 0, W / 2, 120, 620)
  g.addColorStop(0, 'rgba(196, 37, 61, 0.22)')
  g.addColorStop(0.55, 'rgba(196, 37, 61, 0.05)')
  g.addColorStop(1, 'rgba(196, 37, 61, 0)')
  ctx.fillStyle = g
  ctx.fillRect(0, 0, W, 760)

  // 2) 8% 拉丝铂金外框 + 发丝内框
  g = ctx.createLinearGradient(0, 0, W, H)
  g.addColorStop(0, '#E8ECF6')
  g.addColorStop(0.4, '#6E7588')
  g.addColorStop(0.7, '#CFD6E6')
  g.addColorStop(1, '#4C5263')
  ctx.strokeStyle = g
  ctx.lineWidth = 2.5
  roundRect(ctx, 36, 36, W - 72, H - 72, 48)
  ctx.stroke()

  ctx.strokeStyle = 'rgba(255, 255, 255, 0.07)'
  ctx.lineWidth = 1.5
  roundRect(ctx, 54, 54, W - 108, H - 108, 36)
  ctx.stroke()

  // 3) 顶部店名 & 场景副标
  const kicker = mode.value === 'shop' ? 'CLOSING BRIEF · 今夜打烊战报' : 'NIGHT SHIFT · 凌晨收工战绩'
  fitText(ctx, shopName.value, W / 2, 178, 42, '500', '#E5E8F0', 700)
  fitText(ctx, kicker, W / 2, 232, 22, '400', '#8E93A4', 700)

  // 2% 绯烟激光细线
  g = ctx.createLinearGradient(W / 2 - 140, 0, W / 2 + 140, 0)
  g.addColorStop(0, 'rgba(196, 37, 61, 0)')
  g.addColorStop(0.5, '#C4253D')
  g.addColorStop(1, 'rgba(196, 37, 61, 0)')
  ctx.fillStyle = g
  ctx.fillRect(W / 2 - 140, 276, 280, 3)

  // 4) 核心大数字（纯脱敏，无金额）
  const heroNum = mode.value === 'shop' ? `${shopCups.value} 份` : `${myHeroCount.value} ${myHeroUnit.value}`
  g = ctx.createLinearGradient(0, 360, 0, 560)
  g.addColorStop(0, '#FFFFFF')
  g.addColorStop(1, '#B3BBCB')
  fitText(ctx, heroNum, W / 2, 520, 148, '500', g, 720)

  const heroSub = mode.value === 'shop'
    ? '今夜送出微醺 · 金额已自动脱敏'
    : `${staffName.value} · ${nowHHMM()} 收工打卡`
  fitText(ctx, heroSub, W / 2, 594, 30, '400', '#CFD6E6', 720)

  // 5) 底部磨砂战绩卡块
  ctx.fillStyle = 'rgba(255, 255, 255, 0.035)'
  roundRect(ctx, 96, 680, W - 192, 340, 32)
  ctx.fill()
  ctx.strokeStyle = 'rgba(255, 255, 255, 0.08)'
  ctx.lineWidth = 1.5
  roundRect(ctx, 96, 680, W - 192, 340, 32)
  ctx.stroke()

  if (mode.value === 'shop') {
    fitText(ctx, '今晚最受欢迎', W / 2, 764, 24, '400', '#8E93A4', 640)
    fitText(ctx, shopTopDrink.value, W / 2, 836, 42, '500', '#F3F4F8', 640)
    ctx.fillStyle = 'rgba(255, 255, 255, 0.07)'
    ctx.fillRect(180, 886, W - 360, 1.5)
    fitText(ctx, shopStoryLine.value, W / 2, 954, 26, '400', '#AEB5C5', 640)
  } else {
    fitText(ctx, myTopDrink.value ? '今夜最顺手的一款' : shiftDateLabel.value, W / 2, 764, 24, '400', '#8E93A4', 640)
    fitText(ctx, myTopDrink.value || '稳稳落桌 · 不负微醺', W / 2, 836, 42, '500', '#F3F4F8', 640)
    ctx.fillStyle = 'rgba(255, 255, 255, 0.07)'
    ctx.fillRect(180, 886, W - 360, 1.5)
    const monthLine = props.mineMonthOrders && props.mineMonthOrders > 0
      ? `本月累计护航 ${props.mineMonthOrders} 单 · 金额已脱敏`
      : `${shiftDateLabel.value} · 金额已自动脱敏`
    fitText(ctx, monthLine, W / 2, 954, 26, '400', '#AEB5C5', 640)
  }

  // 6) 极克制品牌尾注（零二维码、零网址）
  ctx.fillStyle = '#C4253D'
  ctx.beginPath()
  ctx.arc(W / 2 - 118, 1206, 5, 0, Math.PI * 2)
  ctx.fill()
  fitText(ctx, 'POWERED BY 1KB', W / 2 + 12, 1214, 22, '500', '#63697B', 500)

  ready.value = true
  // #ifdef H5
  try {
    h5PreviewUrl.value = canvas.toDataURL('image/png')
  } catch (_) {}
  // #endif
}

function paint() {
  if (!alive || !cvs) return
  try {
    drawPoster(cvs)
  } catch (_) {}
}

function switchMode(next: 'mine' | 'shop') {
  if (mode.value === next) return
  tapHaptic()
  mode.value = next
}

function mountCanvas() {
  alive = true
  // #ifdef H5
  const wrapEl = document.getElementById('shiftPosterWrap')
  if (!wrapEl) return
  const canvas = document.createElement('canvas')
  canvas.style.cssText = 'position:absolute;left:0;top:0;width:100%;height:100%;display:block;border-radius:16px;'
  wrapEl.appendChild(canvas)
  cvs = canvas
  paint()
  // #endif
  // #ifndef H5
  let tries = 0
  const grab = () => {
    if (!alive || cvs) return
    uni.createSelectorQuery()
      .in(inst && inst.proxy)
      .select('#shiftPosterCanvas')
      .fields({ node: true, size: true } as any, (res: any) => {
        if (!alive || cvs) return
        if (res && res.node) {
          cvs = res.node
          paint()
        } else if (++tries < 12) {
          setTimeout(grab, 120)
        }
      })
      .exec()
  }
  grab()
  // #endif
}

onMounted(() => {
  mountCanvas()
  // 从「我的」直开战绩卡时主动补齐今日经营销量与酒单，数据回来后自动重绘
  if (live.on && canShopMode.value) {
    refreshBossBooks().catch(() => {})
    if (!state.menu || !state.menu.length) refreshMenu().catch(() => {})
  }
})
onUnmounted(() => {
  alive = false
  // #ifdef H5
  if (cvs && cvs.parentNode) cvs.parentNode.removeChild(cvs)
  // #endif
  cvs = null
})

watch([mode, shopCups, shopTopDrink, shopStoryLine, myHeroCount, myTopDrink], () => paint())

function saveFail(err: any) {
  saving.value = false
  const msg = String((err && err.errMsg) || '')
  if (/cancel/i.test(msg)) return
  if (/auth/i.test(msg)) {
    needAuth.value = true
    showToast('没有相册权限：请在设置中开启"添加到相册"', true)
    return
  }
  showToast('保存失败，请重试', true)
}

function savePoster() {
  if (saving.value) return
  tapHaptic()
  // #ifdef MP-WEIXIN
  if (!ready.value || !cvs) {
    showToast('战绩卡生成中…', true)
    return
  }
  saving.value = true
  needAuth.value = false
  ;(uni as any).canvasToTempFilePath(
    {
      canvas: cvs,
      destWidth: W,
      destHeight: H,
      fileType: 'png',
      success: (r: any) => {
        uni.saveImageToPhotosAlbum({
          filePath: r.tempFilePath,
          success: () => {
            saving.value = false
            showToast('黑曜石战绩卡已存至相册')
          },
          fail: saveFail,
        })
      },
      fail: saveFail,
    },
    inst && inst.proxy,
  )
  // #endif
  // #ifdef H5
  if (h5PreviewUrl.value) {
    try {
      const a = document.createElement('a')
      a.href = h5PreviewUrl.value
      a.download = `1kb-shift-${mode.value}.png`
      document.body.appendChild(a)
      a.click()
      document.body.removeChild(a)
      showToast('已开始下载，手机端也可长按图片保存')
    } catch (_) {
      showToast('请长按上方战绩卡保存至相册')
    }
  } else {
    showToast('请长按上方战绩卡保存至相册')
  }
  // #endif
}

function openSetting() {
  ;(uni as any).openSetting({})
}
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end" data-qa="shift-poster-modal">
    <view class="absolute inset-0 bg-black/85 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3.5 k64-safe-b">
      <view class="flex items-center justify-between">
        <view>
          <view class="text-sm font-semibold text-[#F4F6FA]">黑曜石收工战绩卡</view>
          <view class="text-[10px] text-[#8E93A4] mt-0.5">金额已默认脱敏 · 适合凌晨发朋友圈留念</view>
        </view>
        <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center" @click="closeOverlay()">✕</view>
      </view>

      <!-- 双切胶囊（老板/店长可切“我今夜调的”或“全店脱敏战报”；普通店员直出“我今夜调的”） -->
      <view v-if="canShopMode" class="sp-seg">
        <view class="sp-seg-btn" :class="isMineMode ? 'sp-seg-on' : ''" data-qa="sp-mode-mine" @click="switchMode('mine')">我今夜调的</view>
        <view class="sp-seg-btn" :class="isShopMode ? 'sp-seg-on' : ''" data-qa="sp-mode-shop" @click="switchMode('shop')">全店脱敏战报</view>
      </view>

      <view class="flex items-center justify-center">
        <view id="shiftPosterWrap" style="position:relative;width:220px;height:330px;border-radius:16px;overflow:hidden;">
          <!-- #ifndef H5 -->
          <canvas type="2d" id="shiftPosterCanvas" style="width:220px;height:330px;display:block;"></canvas>
          <!-- #endif -->
          <!-- #ifdef H5 -->
          <image v-if="h5PreviewUrl" :src="h5PreviewUrl" mode="aspectFit" style="position:relative;z-index:2;width:220px;height:330px;display:block;border-radius:16px;" />
          <!-- #endif -->
        </view>
      </view>

      <view v-if="needAuth" class="flex items-center justify-between gap-2">
        <text class="text-[10px] text-[#E06478] min-w-0">未开启相册权限，点击去设置打开"添加到相册"</text>
        <view class="px-3.5 py-2 rounded-full btn-silver text-[11px] shrink-0" @click="openSetting()">去设置</view>
      </view>

      <view
        class="as-btn w-full py-3 rounded-full text-xs text-center font-medium"
        :class="ready && !saving ? 'btn-silver' : 'btn-dark text-[#8E93A4]'"
        data-qa="sp-save-btn"
        @click="savePoster()"
      >{{ saving ? '保存中…' : '保存黑曜石战绩卡至相册' }}</view>
    </view>
  </view>
</template>

<style scoped>
.sp-seg {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 6px;
  padding: 4px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.04);
  border: 0.5px solid rgba(255, 255, 255, 0.07);
}
.sp-seg-btn {
  height: 30px;
  line-height: 30px;
  text-align: center;
  border-radius: 999px;
  font-size: 11px;
  color: #8E93A4;
}
.sp-seg-on {
  background: #E5E8F0;
  color: #060609;
  font-weight: 600;
}
</style>
