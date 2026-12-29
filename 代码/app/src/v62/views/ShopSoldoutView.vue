<script setup lang="ts">
// 1.0.5 Batch 2 商品估清与时段品主屏：
// - 每规格独立 3 键：估清（当日售罄）/ 限量（数量估清防超卖）/ 关闭（恢复在售）
// - 管理层右上角：批量估清 / 一键取消估清；每规格可配「时段品（可售时段）」支持跨午夜
// - 当日估清与限量次日 06:00 自动复原，0 脆弱定时任务
defineOptions({ options: { virtualHost: true } })
import { computed, ref } from 'vue'
import { state, fmt, showToast } from '../core'
import {
  live,
  whoNow,
  shopCanModule,
  shopSetSkuSoldout,
  shopBatchSetSoldout,
  shopClearAllSoldout,
} from '../live'

const s = state as any
const shop = computed(() => (s.shop && s.shop.who === whoNow() ? s.shop : { cats: [], products: [], menuReady: false }))
const isAdmin = computed(() => shopCanModule('soldout'))
const canTimeWindow = computed(() => shopCanModule('time_window'))
const cats = computed<any[]>(() => shop.value.cats || [])

const catId = ref(0)
// 0全部 1已估清 2限量中 3时段品 4正常
const statusTab = ref(0)
const kw = ref('')

// 展平在售商品下的非下架 SKU（多规格分别独立控制估清/限量/时段品）
const allRows = computed<any[]>(() => {
  const prods: any[] = shop.value.products || []
  const out: any[] = []
  for (const p of prods) {
    if (!p || p.off || p.allowSale === false) continue
    const skus: any[] = Array.isArray(p.skus) && p.skus.length ? p.skus : []
    const activeSkus = skus.filter((sk: any) => sk && sk.id && sk.status !== 2)
    for (const sk of activeSkus) {
      out.push({
        skuId: Number(sk.id),
        productId: Number(p.id),
        productName: p.name || '',
        skuName: sk.name || '份',
        multiSku: activeSkus.length > 1,
        catId: Number(p.catId || 0),
        cat: p.cat || '',
        price: sk.price != null ? sk.price : p.price,
        mode: sk.soldOutMode != null ? Number(sk.soldOutMode) : 0,
        remainQty: sk.remainQty != null ? Number(sk.remainQty) : null,
        initQty: sk.initQty != null ? Number(sk.initQty) : null,
        windowMode: sk.windowMode != null ? Number(sk.windowMode) : 0,
        windows: Array.isArray(sk.windows) ? sk.windows : [],
        windowText: sk.windowText || '',
        effectiveSoldOut: !!sk.effectiveSoldOut,
        reason: sk.soldOutReason || '',
      })
    }
  }
  return out
})

const soldoutCnt = computed(() => allRows.value.filter((r) => r.effectiveSoldOut).length)
const qtyCnt = computed(() => allRows.value.filter((r) => r.mode === 2).length)
const windowCnt = computed(() => allRows.value.filter((r) => r.windowMode === 1).length)

const rows = computed<any[]>(() => {
  const q = kw.value.trim().toLowerCase()
  return allRows.value.filter((r) => {
    if (catId.value && r.catId !== catId.value) return false
    if (statusTab.value === 1 && !r.effectiveSoldOut) return false
    if (statusTab.value === 2 && r.mode !== 2) return false
    if (statusTab.value === 3 && r.windowMode !== 1) return false
    if (statusTab.value === 4 && (r.effectiveSoldOut || r.mode !== 0)) return false
    if (q && !(r.productName.toLowerCase().includes(q) || r.skuName.toLowerCase().includes(q))) return false
    return true
  })
})

// ==================== 单品 3 键：估清 / 限量 / 关闭估清 ====================
function markManual(r: any) {
  if (live.busy) return
  shopSetSkuSoldout({ skuId: r.skuId, mode: 1 })
}
function markRestore(r: any) {
  if (live.busy) return
  if (r.mode === 0) return
  shopSetSkuSoldout({ skuId: r.skuId, mode: 0 })
}

// 数量估清弹层（单规格 & 批量复用）
const qtyModalOpen = ref(false)
const qtyTargetRow = ref<any>(null)
const qtyIsBatch = ref(false)
const qtyInput = ref('10')

function openQtyModal(r: any) {
  qtyIsBatch.value = false
  qtyTargetRow.value = r
  qtyInput.value = r.remainQty != null && r.remainQty > 0 ? String(r.remainQty) : '10'
  qtyModalOpen.value = true
}
function openBatchQtyModal() {
  if (!pickedSkuIds.value.length) return showToast('请先选择商品规格', true)
  qtyIsBatch.value = true
  qtyTargetRow.value = null
  qtyInput.value = '10'
  qtyModalOpen.value = true
}
async function confirmQtyModal() {
  const n = Math.floor(Number(qtyInput.value))
  if (!Number.isFinite(n) || n < 1 || n > 99999) {
    return showToast('请输入 1–99999 之间的整数份数', true)
  }
  let ok = false
  if (qtyIsBatch.value) {
    ok = await shopBatchSetSoldout({ skuIds: [...pickedSkuIds.value], mode: 2, qty: n })
    if (ok) {
      batchMode.value = false
      pickedSkuIds.value = []
    }
  } else if (qtyTargetRow.value) {
    ok = await shopSetSkuSoldout({ skuId: qtyTargetRow.value.skuId, mode: 2, qty: n })
  }
  if (ok) qtyModalOpen.value = false
}

// ==================== 时段品（可售时段配置，仅管理层） ====================
const winModalOpen = ref(false)
const winTargetRow = ref<any>(null)
const winEnabled = ref(false)
const winStart = ref('20:00')
const winEnd = ref('02:00')
const winStart2 = ref('')
const winEnd2 = ref('')
const winHasSecond = ref(false)

function openWindowModal(r: any) {
  if (!canTimeWindow.value) return showToast('时段品设置需开通时段品权限', true)
  winTargetRow.value = r
  winEnabled.value = r.windowMode === 1
  const w0 = r.windows && r.windows[0]
  const w1 = r.windows && r.windows[1]
  winStart.value = w0 && w0.start ? w0.start : '20:00'
  winEnd.value = w0 && w0.end ? w0.end : '02:00'
  winHasSecond.value = !!(w1 && w1.start && w1.end)
  winStart2.value = w1 && w1.start ? w1.start : ''
  winEnd2.value = w1 && w1.end ? w1.end : ''
  winModalOpen.value = true
}
function applyWinPreset(s1: string, e1: string) {
  winEnabled.value = true
  winStart.value = s1
  winEnd.value = e1
  winHasSecond.value = false
  winStart2.value = ''
  winEnd2.value = ''
}
function pickWinTime(which: 's1' | 'e1' | 's2' | 'e2', e: any) {
  const v = String((e && e.detail && e.detail.value) || '').trim()
  if (!v) return
  if (which === 's1') winStart.value = v
  else if (which === 'e1') winEnd.value = v
  else if (which === 's2') winStart2.value = v
  else winEnd2.value = v
}
const winPreviewText = computed(() => {
  if (!winEnabled.value) return '未启用时段品（全天按正常/估清规则售卖）'
  const segs = [`${winStart.value || '--:--'}–${winEnd.value || '--:--'}`]
  if (winHasSecond.value && winStart2.value && winEnd2.value) {
    segs.push(`${winStart2.value}–${winEnd2.value}`)
  }
  return `每天 ${segs.join('、')} 可售，其余时间自动估清`
})
async function confirmWindowModal() {
  if (!winTargetRow.value) return
  if (!winEnabled.value) {
    const ok = await shopSetSkuSoldout({ skuId: winTargetRow.value.skuId, windowMode: 0, windows: [] })
    if (ok) winModalOpen.value = false
    return
  }
  const hhmm = /^([01]\d|2[0-3]):([0-5]\d)$/
  const s1 = winStart.value.trim()
  const e1 = winEnd.value.trim()
  if (!hhmm.test(s1) || !hhmm.test(e1) || s1 === e1) {
    return showToast('请选择有效的时段 1 起止时间（且起止不能相同）', true)
  }
  const wins: { start: string; end: string }[] = [{ start: s1, end: e1 }]
  if (winHasSecond.value) {
    const s2 = winStart2.value.trim()
    const e2 = winEnd2.value.trim()
    if (!hhmm.test(s2) || !hhmm.test(e2) || s2 === e2) {
      return showToast('请选择有效的时段 2 起止时间（且起止不能相同）', true)
    }
    wins.push({ start: s2, end: e2 })
  }
  const ok = await shopSetSkuSoldout({ skuId: winTargetRow.value.skuId, windowMode: 1, windows: wins })
  if (ok) winModalOpen.value = false
}

// ==================== 批量估清 & 一键取消估清（仅管理层） ====================
const batchMode = ref(false)
const pickedSkuIds = ref<number[]>([])

function toggleBatchMode() {
  if (!isAdmin.value) return showToast('批量估清仅店长/老板可用', true)
  batchMode.value = !batchMode.value
  if (!batchMode.value) pickedSkuIds.value = []
}
function isPicked(skuId: number) {
  return pickedSkuIds.value.includes(skuId)
}
function togglePick(skuId: number) {
  const idx = pickedSkuIds.value.indexOf(skuId)
  if (idx >= 0) pickedSkuIds.value.splice(idx, 1)
  else pickedSkuIds.value.push(skuId)
}
function pickAllVisible() {
  const ids = rows.value.map((r) => r.skuId)
  const allIn = ids.length > 0 && ids.every((id) => pickedSkuIds.value.includes(id))
  if (allIn) {
    pickedSkuIds.value = pickedSkuIds.value.filter((id) => !ids.includes(id))
  } else {
    const set = new Set([...pickedSkuIds.value, ...ids])
    pickedSkuIds.value = Array.from(set)
  }
}
function submitBatchManual(targetMode: 0 | 1) {
  if (!pickedSkuIds.value.length) return showToast('请先选择商品规格', true)
  const label = targetMode === 1 ? '批量标为今日估清' : '批量恢复正常在售'
  uni.showModal({
    title: '确认批量操作',
    content: `将对已选 ${pickedSkuIds.value.length} 个商品规格执行「${label}」，确定吗？`,
    confirmText: '确认执行',
    success: async (res) => {
      if (!res.confirm) return
      const ok = await shopBatchSetSoldout({ skuIds: [...pickedSkuIds.value], mode: targetMode })
      if (ok) {
        batchMode.value = false
        pickedSkuIds.value = []
      }
    },
  })
}
function confirmClearAll() {
  if (!isAdmin.value) return showToast('一键取消估清仅店长/老板可用', true)
  uni.showModal({
    title: '一键取消当日估清',
    content: '将清空全店所有当日手动估清与数量限量并恢复在售（时段品规则会保留），确定吗？',
    confirmText: '一键恢复',
    success: async (res) => {
      if (!res.confirm) return
      await shopClearAllSoldout()
    },
  })
}

function reasonBadge(r: any) {
  if (r.reason === 'MANUAL') return '今日已估清'
  if (r.reason === 'QTY_ZERO') return '限量已售罄'
  if (r.reason === 'WINDOW') return '非售卖时段'
  if (r.mode === 2 && r.remainQty != null) {
    return r.initQty != null ? `剩 ${r.remainQty}/${r.initQty} 份` : `仅剩 ${r.remainQty} 份`
  }
  return ''
}
function goBackSoldout() {
  const prev = (state as any)._soldoutReturnTo || null
  ;(state as any)._soldoutReturnTo = null
  state.subScreen = prev
}
</script>

<template>
  <view v-if="live.on" class="flex-1 flex flex-col overflow-hidden fade-in" data-qa="shop-soldout-view">
    <!-- 顶栏 -->
    <view class="k63-sub-head" style="padding-right:var(--cap-right, 112px);">
      <view class="flex items-center justify-between gap-2 w-full">
        <view class="flex items-center gap-2 min-w-0 flex-1">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" data-qa="soldout-back" @click="goBackSoldout()">‹</view>
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA] truncate">商品估清</view>
            <view class="text-[10px] text-[#8E95A8]">估清 {{ soldoutCnt }} · 限量 {{ qtyCnt }} · 时段品 {{ windowCnt }}</view>
          </view>
        </view>
        <view v-if="isAdmin" class="flex items-center gap-1.5 shrink-0">
          <view
            class="as-btn so-top-btn"
            :class="batchMode ? 'so-top-btn-on' : ''"
            data-qa="soldout-batch-toggle"
            @click="toggleBatchMode()"
          >{{ batchMode ? '退出批量' : '批量' }}</view>
          <view
            v-if="!batchMode"
            class="as-btn so-top-btn"
            data-qa="soldout-clear-all"
            @click="confirmClearAll()"
          >一键取消</view>
        </view>
      </view>
    </view>

    <!-- 搜索 + 状态筛选（1.1.2 #5：分类移至下方左侧竖列，右列展示商品） -->
    <view class="px-[18px] pb-2 space-y-2 shrink-0">
      <view class="flex items-center gap-2">
        <view class="flex-1 so-search-box">
          <input
            v-model="kw"
            class="w-full text-xs text-[#F4F6FA]"
            placeholder="搜酒名 / 规格"
            placeholder-style="color:#6E7488"
          />
        </view>
        <view v-if="batchMode" class="as-btn so-pick-all" @click="pickAllVisible()">全选本页</view>
      </view>

      <view class="k63-sm-chip-row no-scrollbar">
        <view class="k63-sm-chip" :class="statusTab === 0 ? 'k63-sm-chip-on' : ''" @click="statusTab = 0">全部 {{ allRows.length }}</view>
        <view class="k63-sm-chip" :class="statusTab === 1 ? 'k63-sm-chip-on' : ''" @click="statusTab = 1">已估清 {{ soldoutCnt }}</view>
        <view class="k63-sm-chip" :class="statusTab === 2 ? 'k63-sm-chip-on' : ''" @click="statusTab = 2">限量中 {{ qtyCnt }}</view>
        <view class="k63-sm-chip" :class="statusTab === 3 ? 'k63-sm-chip-on' : ''" @click="statusTab = 3">时段品 {{ windowCnt }}</view>
        <view class="k63-sm-chip" :class="statusTab === 4 ? 'k63-sm-chip-on' : ''" @click="statusTab = 4">正常</view>
      </view>

      <view class="text-[10px] so-muted">当日估清与限量次日 06:00 自动复原 · 长期停卖请去商品管理下架</view>
    </view>

    <!-- 1.1.2 #5：左分类竖列 + 右商品/SKU 列表（零嵌套滚动） -->
    <view class="flex-1 flex overflow-hidden border-t border-white/[0.06]" style="min-height:0;" data-qa="soldout-split-body">
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="no-scrollbar shrink-0" style="width:76px;height:100%;border-right:1px solid rgba(255,255,255,0.07);">
        <view class="space-y-1" style="padding:6px 6px 96px 8px;">
          <view
            class="px-1.5 py-2.5 rounded-lg text-[11px] truncate text-center"
            :class="catId === 0 ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'"
            data-qa="soldout-cat-all"
            @click="catId = 0"
          >全部</view>
          <view
            v-for="c in cats"
            :key="c.id"
            class="px-1.5 py-2.5 rounded-lg text-[11px] truncate text-center"
            :class="catId === c.id ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'"
            :data-qa="'soldout-cat-' + c.id"
            @click="catId = c.id"
          >{{ c.name }}</view>
        </view>
      </scroll-view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:100%;min-width:0;">
        <view class="px-3 py-2 space-y-2" style="padding-bottom:96px;">
        <view
          v-for="r in rows"
          :key="r.skuId"
          class="k63-sm-card"
          :class="r.effectiveSoldOut ? 'k63-sm-card-off' : ''"
          :data-qa="'soldout-row-' + r.skuId"
          @click="batchMode ? togglePick(r.skuId) : null"
        >
          <view class="flex items-start justify-between gap-2">
            <view class="flex items-start gap-2 min-w-0 flex-1">
              <view v-if="batchMode" class="so-check" :class="isPicked(r.skuId) ? 'so-check-on' : ''">{{ isPicked(r.skuId) ? '✓' : '' }}</view>
              <view class="min-w-0 flex-1">
                <view class="flex items-center gap-1.5 flex-wrap">
                  <text class="text-[13.5px] font-medium text-[#F4F6FA] truncate">{{ r.productName }}</text>
                  <text v-if="r.multiSku || r.skuName !== '份'" class="so-sku-tag">{{ r.skuName }}</text>
                  <text
                    v-if="reasonBadge(r)"
                    class="k63-sm-perm"
                    :class="r.effectiveSoldOut ? 'k63-sm-perm-red' : 'k63-sm-perm-amber'"
                  >{{ reasonBadge(r) }}</text>
                </view>
                <view class="text-[10.5px] text-[#7D8498] mt-0.5 flex items-center gap-1.5 flex-wrap">
                  <text>{{ r.cat }}</text>
                  <text>·</text>
                  <text class="font-mono-num text-[#CFD6E6]">{{ fmt(r.price) }}</text>
                  <text v-if="r.windowText" class="so-win-text">· {{ r.windowText }}</text>
                </view>
              </view>
            </view>

            <view
              v-if="!batchMode && canTimeWindow"
              class="as-btn so-win-pill shrink-0"
              :class="r.windowMode === 1 ? 'so-win-pill-on' : ''"
              :data-qa="'soldout-win-' + r.skuId"
              @click.stop="openWindowModal(r)"
            >{{ r.windowMode === 1 ? '改时段' : '时段品' }}</view>
          </view>

          <!-- 3 核心操作键：估清 / 数量估清 / 关闭估清 -->
          <view v-if="!batchMode" class="flex items-center gap-2 mt-2.5">
            <view
              class="as-btn flex-1 text-center so-act-btn"
              :class="r.mode === 1 ? 'so-act-red' : ''"
              :data-qa="'soldout-manual-' + r.skuId"
              @click.stop="markManual(r)"
            >{{ r.mode === 1 ? '已估清' : '商品估清' }}</view>
            <view
              class="as-btn flex-1 text-center so-act-btn"
              :class="r.mode === 2 ? 'so-act-silver' : ''"
              :data-qa="'soldout-qty-' + r.skuId"
              @click.stop="openQtyModal(r)"
            >{{ r.mode === 2 && r.remainQty != null ? `限量(${r.remainQty})` : '数量估清' }}</view>
            <view
              class="as-btn flex-1 text-center so-act-btn"
              :class="r.mode === 0 ? 'so-act-dim' : 'so-act-restore'"
              :data-qa="'soldout-close-' + r.skuId"
              @click.stop="markRestore(r)"
            >关闭估清</view>
          </view>
        </view>

        <view v-if="!rows.length" class="py-12 text-center text-xs so-muted">
          {{ shop.menuReady ? '当前筛选下没有商品' : '正在加载酒单…' }}
        </view>
      </view>
      </scroll-view>
    </view>

    <!-- 批量底部浮动条 -->
    <view v-if="batchMode" class="so-batch-bar k64-safe-b" data-qa="soldout-batch-bar">
      <view class="text-xs text-[#CFD6E6]">已选 <text class="font-mono-num font-semibold text-white">{{ pickedSkuIds.length }}</text> 项</view>
      <view class="flex items-center gap-1.5">
        <view class="as-btn px-3 py-2 rounded-full btn-vapor text-[11px] font-semibold" @click="submitBatchManual(1)">批量估清</view>
        <view class="as-btn px-3 py-2 rounded-full btn-silver text-[11px] font-semibold" @click="openBatchQtyModal()">批量限量</view>
        <view class="as-btn px-3 py-2 rounded-full btn-dark text-[11px]" @click="submitBatchManual(0)">批量恢复</view>
      </view>
    </view>

    <!-- 数量估清弹层（1.0.12 统一高卡片 k63-td-tall） -->
    <view v-if="qtyModalOpen" class="so-mask">
      <view class="so-backdrop" @touchmove.stop.prevent @click="qtyModalOpen = false"></view>
      <view class="so-sheet k63-td-tall flex flex-col overflow-hidden k64-safe-b">
        <view class="flex items-center justify-between mb-3 shrink-0">
          <view class="text-sm font-semibold text-[#F4F6FA]">
            {{ qtyIsBatch ? `批量数量估清（${pickedSkuIds.length} 项）` : `数量估清 · ${qtyTargetRow ? qtyTargetRow.productName : ''}` }}
          </view>
          <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-xs text-center" @click="qtyModalOpen = false">✕</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
          <view class="space-y-3 pb-4">
            <view class="text-[11px] text-[#8E95A8]">设置今日可售份数，点单并发原子扣减、售完自动估清，次日 06:00 自动恢复</view>
            <view class="flex items-center gap-2">
              <view
                v-for="p in [3, 5, 10, 20, 50]"
                :key="p"
                class="as-btn flex-1 text-center py-2 rounded-xl text-xs font-mono-num"
                :class="qtyInput === String(p) ? 'btn-silver font-semibold' : 'btn-dark'"
                @click="qtyInput = String(p)"
              >{{ p }}</view>
            </view>
            <view class="so-input-box">
              <input
                v-model="qtyInput"
                type="number"
                class="w-full text-sm font-mono-num text-[#F4F6FA]"
                placeholder="输入今日可售份数（1–99999）"
                placeholder-style="color:#6E7488"
              />
            </view>
          </view>
        </scroll-view>
        <view class="flex items-center gap-2 pt-3 border-t border-white/[0.06] shrink-0">
          <view class="as-btn flex-1 text-center py-2.5 rounded-full btn-dark text-xs" @click="qtyModalOpen = false">取消</view>
          <view class="as-btn flex-1 text-center py-2.5 rounded-full btn-vapor text-xs font-semibold" @click="confirmQtyModal()">确认限量</view>
        </view>
      </view>
    </view>

    <!-- 1.0.12 新增#4 & 1.0.13 #15：时段品可售时段配置弹层（硬锁 82vh 统一高卡片，时间纯筛选框零手输） -->
    <view v-if="winModalOpen" class="so-mask" data-qa="soldout-win-modal">
      <view class="so-backdrop" @touchmove.stop.prevent @click="winModalOpen = false"></view>
      <view class="so-sheet so-sheet-tall k63-td-tall flex flex-col overflow-hidden k64-safe-b">
        <view class="flex items-center justify-between mb-3 shrink-0">
          <view class="text-sm font-semibold text-[#F4F6FA]">
            时段品 · {{ winTargetRow ? winTargetRow.productName : '' }}
          </view>
          <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-xs text-center" @click="winModalOpen = false">✕</view>
        </view>

        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
          <view class="space-y-3 pb-4">
            <view class="flex items-center justify-between py-2.5 px-3 rounded-xl" style="background:rgba(255,255,255,0.03);border:1px solid rgba(255,255,255,0.08);">
              <view>
                <view class="text-xs font-medium text-[#F4F6FA]">按可售时段自动估清</view>
                <view class="text-[10px] text-[#7D8498] mt-0.5">仅所设时段可点单，其余时间自动估清</view>
              </view>
              <view
                class="as-btn px-3 py-1 rounded-full text-[11px] font-semibold"
                :class="winEnabled ? 'btn-silver' : 'btn-dark'"
                @click="winEnabled = !winEnabled"
              >{{ winEnabled ? '已开启' : '未开启' }}</view>
            </view>

            <view v-if="winEnabled" class="space-y-3">
              <view class="flex items-center gap-1.5 flex-wrap">
                <view class="as-btn so-preset-pill" @click="applyWinPreset('18:00', '22:00')">早场 18:00–22:00</view>
                <view class="as-btn so-preset-pill" @click="applyWinPreset('20:00', '02:00')">晚市 20:00–02:00</view>
                <view class="as-btn so-preset-pill" @click="applyWinPreset('22:00', '04:00')">午夜 22:00–04:00</view>
              </view>

              <view class="space-y-1">
                <view class="text-[10.5px] text-[#8E95A8]">可售时段 1（点击选择时间，支持跨午夜）</view>
                <view class="flex items-center gap-2">
                  <picker mode="time" :value="winStart || '20:00'" class="flex-1" @change="pickWinTime('s1', $event)">
                    <view class="so-input-box flex items-center justify-between">
                      <text class="text-xs font-mono-num text-[#F4F6FA]">{{ winStart || '20:00' }}</text>
                      <text class="text-[10px] text-[#8E95A8]">▾</text>
                    </view>
                  </picker>
                  <text class="text-xs text-[#7D8498]">至</text>
                  <picker mode="time" :value="winEnd || '02:00'" class="flex-1" @change="pickWinTime('e1', $event)">
                    <view class="so-input-box flex items-center justify-between">
                      <text class="text-xs font-mono-num text-[#F4F6FA]">{{ winEnd || '02:00' }}</text>
                      <text class="text-[10px] text-[#8E95A8]">▾</text>
                    </view>
                  </picker>
                </view>
              </view>

              <view v-if="winHasSecond" class="space-y-1">
                <view class="flex items-center justify-between">
                  <text class="text-[10.5px] text-[#8E95A8]">可售时段 2</text>
                  <view class="as-btn text-[11px] so-red-text px-1" @click="winHasSecond = false">删除时段 2</view>
                </view>
                <view class="flex items-center gap-2">
                  <picker mode="time" :value="winStart2 || '14:00'" class="flex-1" @change="pickWinTime('s2', $event)">
                    <view class="so-input-box flex items-center justify-between">
                      <text class="text-xs font-mono-num text-[#F4F6FA]">{{ winStart2 || '14:00' }}</text>
                      <text class="text-[10px] text-[#8E95A8]">▾</text>
                    </view>
                  </picker>
                  <text class="text-xs text-[#7D8498]">至</text>
                  <picker mode="time" :value="winEnd2 || '17:00'" class="flex-1" @change="pickWinTime('e2', $event)">
                    <view class="so-input-box flex items-center justify-between">
                      <text class="text-xs font-mono-num text-[#F4F6FA]">{{ winEnd2 || '17:00' }}</text>
                      <text class="text-[10px] text-[#8E95A8]">▾</text>
                    </view>
                  </picker>
                </view>
              </view>
              <view v-else class="text-[11px] so-link-text" @click="winHasSecond = true; winStart2 = '14:00'; winEnd2 = '17:00'">+ 加第二段可售时段</view>
            </view>

            <view class="text-[11px] text-[#CFD6E6] px-3 py-2.5 rounded-xl" style="background:rgba(207,214,230,0.06);border:1px solid rgba(207,214,230,0.12);">
              {{ winPreviewText }}
            </view>
          </view>
        </scroll-view>

        <view class="flex items-center gap-2 pt-3 border-t border-white/[0.06] shrink-0">
          <view class="as-btn flex-1 text-center py-2.5 rounded-full btn-dark text-xs" @click="winModalOpen = false">取消</view>
          <view class="as-btn flex-1 text-center py-2.5 rounded-full btn-silver text-xs font-semibold" @click="confirmWindowModal()">保存时段</view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.so-top-btn {
  padding: 6px 11px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 500;
  color: #CFD6E6;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(255, 255, 255, 0.12);
}
.so-top-btn-on {
  color: #09090D;
  background: #CFD6E6;
  border-color: #CFD6E6;
}
.so-search-box {
  padding: 7px 12px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.09);
}
.so-pick-all {
  padding: 7px 12px;
  border-radius: 12px;
  font-size: 11px;
  color: #CFD6E6;
  background: rgba(207, 214, 230, 0.1);
  border: 1px solid rgba(207, 214, 230, 0.22);
}
.so-check {
  width: 18px;
  height: 18px;
  border-radius: 6px;
  border: 1px solid rgba(255, 255, 255, 0.25);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 11px;
  color: #09090D;
  margin-top: 2px;
  flex-shrink: 0;
}
.so-check-on {
  background: #CFD6E6;
  border-color: #CFD6E6;
}
.so-sku-tag {
  font-size: 10px;
  padding: 1px 6px;
  border-radius: 6px;
  color: #CFD6E6;
  background: rgba(207, 214, 230, 0.1);
  border: 1px solid rgba(207, 214, 230, 0.18);
}
.so-win-pill {
  padding: 4px 9px;
  border-radius: 999px;
  font-size: 10.5px;
  color: #8E95A8;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.1);
}
.so-win-pill-on {
  color: #E5E8F0;
  background: rgba(207, 214, 230, 0.14);
  border-color: rgba(207, 214, 230, 0.32);
}
.so-act-btn {
  padding: 7px 4px;
  border-radius: 10px;
  font-size: 11.5px;
  font-weight: 500;
  color: #CFD6E6;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.09);
}
.so-act-red {
  color: #FFFFFF;
  background: linear-gradient(135deg, #C4253D, #8C1327);
  border-color: rgba(196, 37, 61, 0.65);
}
.so-act-silver {
  color: #09090D;
  background: #CFD6E6;
  border-color: #CFD6E6;
  font-weight: 600;
}
.so-act-restore {
  color: #E5E8F0;
  background: rgba(207, 214, 230, 0.12);
  border-color: rgba(207, 214, 230, 0.25);
}
.so-act-dim {
  color: #5C6275;
  background: rgba(255, 255, 255, 0.02);
  border-color: rgba(255, 255, 255, 0.05);
}
.so-batch-bar {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  z-index: 35;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 16px;
  background: rgba(12, 12, 18, 0.96);
  border-top: 1px solid rgba(255, 255, 255, 0.1);
}
.so-mask {
  position: absolute;
  inset: 0;
  z-index: 50;
  display: flex;
  align-items: flex-end;
}
.so-backdrop {
  position: absolute;
  inset: 0;
  background: rgba(0, 0, 0, 0.72);
}
.so-sheet {
  position: relative;
  z-index: 1;
  width: 100%;
  background: #101016;
  border-top-left-radius: 22px;
  border-top-right-radius: 22px;
  border-top: 1px solid rgba(255, 255, 255, 0.12);
  padding: 18px 18px 20px;
}
.so-sheet-tall {
  height: 82vh;
  max-height: calc(100vh - 96px);
  box-sizing: border-box;
}
.so-input-box {
  padding: 9px 12px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(255, 255, 255, 0.12);
}
.so-preset-pill {
  padding: 5px 10px;
  border-radius: 999px;
  font-size: 10.5px;
  color: #CFD6E6;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(255, 255, 255, 0.11);
}
.so-muted {
  color: #6E7488;
}
.so-win-text {
  color: #B8C1D9;
}
.so-red-text {
  color: #C4253D;
}
.so-link-text {
  color: #9BA3B8;
}
</style>
