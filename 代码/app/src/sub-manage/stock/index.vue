<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import {
  getStockOverview,
  getStockLedger,
  restockFromWarn,
  getSimpleCategories,
  type StockItemRow,
  type StockLedgerRow,
} from '../api/stock'

const loading = ref(false)
const acting = ref(false)
const cats = ref<{ id: number; name: string }[]>([])
const activeCatId = ref<number>(0)
const keyword = ref('')
const filterMode = ref<'all' | 'neg' | 'warn'>('all')

const totalSku = ref(0)
const negCount = ref(0)
const warnCount = ref(0)
const totalValueFen = ref(0)
const pendingCheckCount = ref(0)
const items = ref<StockItemRow[]>([])

const ledgerModal = ref<StockItemRow | null>(null)
const ledgerLoading = ref(false)
const ledgers = ref<StockLedgerRow[]>([])
let ledgerSeq = 0

let headPad = 14
let capRight = 0
// #ifdef MP-WEIXIN
try {
  const w: any = (uni as any).getWindowInfo ? (uni as any).getWindowInfo() : uni.getSystemInfoSync()
  const r: any = uni.getMenuButtonBoundingClientRect()
  if (r && r.top > 0) headPad = Math.max(14, Math.round(r.top))
  if (r && r.left > 0 && w && w.windowWidth > 0) capRight = Math.max(96, Math.round(w.windowWidth - r.left + 8))
} catch (_) { capRight = 104 }
// #endif

const filteredItems = computed<StockItemRow[]>(() => {
  const q = keyword.value.trim().toLowerCase()
  return items.value.filter((x) => {
    if (activeCatId.value > 0 && x.categoryId !== activeCatId.value) return false
    if (filterMode.value === 'neg' && !x.negative) return false
    if (filterMode.value === 'warn' && !x.warning) return false
    if (q && !x.productName.toLowerCase().includes(q)) return false
    return true
  })
})

function toast(title: string) {
  uni.showToast({ title, icon: 'none', duration: 2000 })
}
function goBack() { uni.navigateBack() }
function val(e: any) { return String((e && e.detail && e.detail.value) || '') }
function yuanText(fen: number): string {
  return (Math.round(Number(fen || 0)) / 100).toFixed(2)
}
function fmtTime(s?: string) {
  if (!s) return ''
  return String(s).replace('T', ' ').slice(5, 16)
}

async function loadData() {
  loading.value = true
  try {
    const [ov, cs] = await Promise.all([getStockOverview(), getSimpleCategories()])
    cats.value = cs || []
    totalSku.value = (ov && ov.totalSkuCount) || 0
    negCount.value = (ov && ov.negativeCount) || 0
    warnCount.value = (ov && ov.warningCount) || 0
    totalValueFen.value = (ov && ov.totalValueFen) || 0
    pendingCheckCount.value = (ov && ov.pendingCheckCount) || 0
    items.value = (ov && ov.items) || []
  } catch (e: any) {
    toast((e && e.message) || '加载库存失败')
  } finally {
    loading.value = false
  }
}

function toggleFilter(m: 'all' | 'neg' | 'warn') {
  filterMode.value = filterMode.value === m ? 'all' : m
}

async function openLedger(row: StockItemRow) {
  ledgerModal.value = row
  ledgers.value = []
  ledgerLoading.value = true
  const seq = ++ledgerSeq
  try {
    const res = await getStockLedger(row.productId, 1, 40)
    if (seq === ledgerSeq) ledgers.value = (res && res.list) || []
  } catch (e: any) {
    if (seq === ledgerSeq) toast((e && e.message) || '加载流水失败')
  } finally {
    if (seq === ledgerSeq) ledgerLoading.value = false
  }
}

function goCheck() {
  uni.navigateTo({ url: '/sub-manage/stock-check/index' })
}
function goStockIn() {
  uni.navigateTo({ url: '/sub-manage/stock-doc/index?dir=in' })
}
function goStockOut() {
  uni.navigateTo({ url: '/sub-manage/stock-doc/index?dir=out' })
}

function onRestockWarn() {
  if (acting.value) return
  if (warnCount.value <= 0) return toast('当前没有低于预警的商品')
  uni.showModal({
    title: '一键进货草稿',
    content: `将按当前 ${warnCount.value} 款预警商品缺口自动生成待审核 CG 采购入库单，确认继续？`,
    confirmText: '生成草稿',
    cancelText: '取消',
    success: async (res) => {
      if (!res.confirm || acting.value) return
      acting.value = true
      try {
        const r = await restockFromWarn('rst_' + Date.now() + '_' + Math.random().toString(36).slice(2, 7))
        toast('已生成待审采购单 ' + (r && r.docNo ? r.docNo : ''))
        uni.navigateTo({ url: '/sub-manage/stock-doc/index?dir=in' })
      } catch (e: any) {
        toast((e && e.message) || '生成失败')
      } finally {
        acting.value = false
      }
    },
  })
}

let mounted = false
onMounted(() => { mounted = true; loadData() })
onShow(() => { if (mounted) loadData() })
</script>

<template>
  <view class="sk-page">
    <view class="sk-head" :style="{ paddingTop: headPad + 'px', paddingRight: (capRight > 0 ? capRight : 16) + 'px' }">
      <view class="sk-head-l">
        <view class="sk-back" @click="goBack">‹</view>
        <view class="sk-title-wrap">
          <text class="sk-title">库存总览</text>
          <text class="sk-sub">仅含管库存酒水 · 点击商品查结余由来</text>
        </view>
      </view>
    </view>

    <!-- 顶部统计卡 + 一键看负库存/预警 -->
    <view class="sk-kpi-bar">
      <view class="sk-kpi" :class="filterMode === 'all' ? 'sk-kpi-on' : ''" @click="toggleFilter('all')">
        <text class="sk-kpi-n sk-mono">{{ totalSku }}</text>
        <text class="sk-kpi-l">在管酒水</text>
      </view>
      <view class="sk-kpi" :class="filterMode === 'neg' ? 'sk-kpi-red' : ''" @click="toggleFilter('neg')">
        <text class="sk-kpi-n sk-mono" :style="negCount > 0 ? 'color:#FF7B93;' : ''">{{ negCount }}</text>
        <text class="sk-kpi-l">负库存一键看</text>
      </view>
      <view class="sk-kpi" :class="filterMode === 'warn' ? 'sk-kpi-warn' : ''" @click="toggleFilter('warn')">
        <text class="sk-kpi-n sk-mono" :style="warnCount > 0 ? 'color:#FFB86B;' : ''">{{ warnCount }}</text>
        <text class="sk-kpi-l">预警一键看</text>
      </view>
      <view class="sk-kpi">
        <text class="sk-kpi-n sk-mono">¥{{ yuanText(totalValueFen) }}</text>
        <text class="sk-kpi-l">成本估值</text>
      </view>
    </view>

    <!-- 待审盘点提示 -->
    <view v-if="pendingCheckCount > 0" class="sk-banner" @click="goCheck">
      <text class="sk-banner-t">有 {{ pendingCheckCount }} 张待审盘点单（未审核前将暂停交班日结）</text>
      <text class="sk-banner-a">去审核 ›</text>
    </view>

    <!-- 搜索 + 快捷动作 -->
    <view class="sk-tool">
      <input class="sk-search" :value="keyword" placeholder="搜索酒水名称…" placeholder-style="color:#5B6172" @input="keyword = val($event)" />
      <view class="sk-mini-btn" @click="goCheck">一键盘点</view>
      <view class="sk-mini-red" @click="onRestockWarn">一键进货</view>
    </view>

    <!-- 分类横滑 Tab -->
    <scroll-view scroll-x enhanced :show-scrollbar="false" class="sk-cat-bar">
      <view class="sk-cat-row">
        <view class="sk-cat" :class="activeCatId === 0 ? 'sk-cat-on' : ''" @click="activeCatId = 0">全部分类</view>
        <view v-for="c in cats" :key="c.id" class="sk-cat" :class="activeCatId === c.id ? 'sk-cat-on' : ''" @click="activeCatId = c.id">{{ c.name }}</view>
      </view>
    </scroll-view>

    <!-- 商品余量列表 -->
    <scroll-view scroll-y enhanced :show-scrollbar="false" class="sk-scroll" style="height:0;min-height:0;">
      <view class="sk-list">
        <view v-if="loading && !items.length" class="sk-empty">加载库存中…</view>
        <view v-else-if="!filteredItems.length" class="sk-empty">当前筛选条件下暂无管库存酒水</view>
        <view v-for="r in filteredItems" :key="r.productId" class="sk-card" @click="openLedger(r)">
          <view class="sk-card-l">
            <view class="sk-name-row">
              <text class="sk-name">{{ r.productName }}</text>
              <text v-if="r.negative" class="sk-tag-red">负库存</text>
              <text v-else-if="r.warning" class="sk-tag-warn">低库存预警</text>
            </view>
            <text class="sk-meta">{{ r.categoryName }} · 均价 ¥{{ yuanText(r.avgCostFen) }}/{{ r.unitName }}{{ r.stockWarnQty != null ? (' · 预警 ≤' + r.stockWarnQty) : '' }}</text>
          </view>
          <view class="sk-card-r">
            <text class="sk-qty sk-mono" :style="r.negative ? 'color:#FF7B93;' : r.warning ? 'color:#FFB86B;' : ''">{{ r.qty }}</text>
            <text class="sk-unit">{{ r.unitName }} · 流水 ›</text>
          </view>
        </view>
      </view>
    </scroll-view>

    <!-- 底部快捷入口 -->
    <view class="sk-dock">
      <view class="sk-dock-btn" @click="goStockIn">采购入库</view>
      <view class="sk-dock-btn" @click="goStockOut">商品出库</view>
      <view class="sk-dock-btn sk-dock-pri" @click="goCheck">去盘点</view>
    </view>

    <!-- 流水穿透弹层 -->
    <view v-if="ledgerModal" class="sk-mask" @click="ledgerModal = null">
      <view class="sk-sheet" style="height:82vh;" @click.stop>
        <view class="sk-sh-head">
          <view>
            <text class="sk-sh-title">{{ ledgerModal.productName }} · 结余流水</text>
            <text class="sk-sub">当前库存 {{ ledgerModal.qty }} {{ ledgerModal.unitName }}</text>
          </view>
          <view class="sk-sh-close" @click="ledgerModal = null">关闭</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="sk-scroll" style="height:0;min-height:0;">
          <view class="sk-list">
            <view v-if="ledgerLoading" class="sk-empty">读取流水…</view>
            <view v-else-if="!ledgers.length" class="sk-empty">暂无单据增减记录</view>
            <view v-for="lg in ledgers" :key="lg.id" class="sk-lg-card">
              <view class="sk-lg-top">
                <text class="sk-lg-type">{{ lg.docTypeLabel }} · {{ lg.docNo }}</text>
                <text class="sk-lg-delta sk-mono" :style="lg.deltaQty >= 0 ? 'color:#8CE0B0;' : 'color:#FF7B93;'">{{ lg.deltaQty >= 0 ? '+' + lg.deltaQty : lg.deltaQty }}</text>
              </view>
              <text class="sk-meta sk-mono">前 {{ lg.beforeQty }} → 后 {{ lg.afterQty }} · {{ lg.operatorName }} · {{ fmtTime(lg.operatedAt) }}</text>
              <text v-if="lg.remark" class="sk-meta">{{ lg.remark }}</text>
            </view>
          </view>
        </scroll-view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.sk-page { display: flex; flex-direction: column; width: 100%; height: 100vh; background: #060609; color: #F3F4F8; overflow: hidden; }
.sk-head { display: flex; align-items: center; padding: 14px 16px 10px; border-bottom: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.sk-head-l { display: flex; align-items: center; gap: 10px; }
.sk-back { width: 32px; height: 32px; border-radius: 999px; background: #14151D; border: 1px solid rgba(255,255,255,0.1); display: flex; align-items: center; justify-content: center; font-size: 18px; color: #CFD6E6; }
.sk-title-wrap { display: flex; flex-direction: column; }
.sk-title { font-size: 15px; font-weight: 600; color: #F3F4F8; }
.sk-sub { font-size: 10px; color: #8E93A4; margin-top: 1px; }
.sk-kpi-bar { display: flex; gap: 8px; padding: 10px 14px 6px; flex-shrink: 0; }
.sk-kpi { flex: 1; background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); border-radius: 12px; padding: 8px 6px; display: flex; flex-direction: column; align-items: center; gap: 2px; }
.sk-kpi-on { border-color: rgba(207,214,230,0.4); }
.sk-kpi-red { border-color: rgba(196,37,61,0.65); background: rgba(196,37,61,0.14); }
.sk-kpi-warn { border-color: rgba(255,184,107,0.55); background: rgba(255,184,107,0.12); }
.sk-kpi-n { font-size: 14px; font-weight: 600; color: #F3F4F8; }
.sk-kpi-l { font-size: 9.5px; color: #8E93A4; }
.sk-banner { margin: 4px 14px 2px; padding: 8px 12px; border-radius: 10px; background: rgba(196,37,61,0.16); border: 1px solid rgba(196,37,61,0.45); display: flex; align-items: center; justify-content: space-between; flex-shrink: 0; }
.sk-banner-t { font-size: 11px; color: #F3F4F8; }
.sk-banner-a { font-size: 11px; font-weight: 600; color: #FF8DA3; }
.sk-tool { display: flex; align-items: center; gap: 8px; padding: 6px 14px; flex-shrink: 0; }
.sk-search { flex: 1; height: 34px; border-radius: 10px; background: #14151D; border: 1px solid rgba(255,255,255,0.08); padding: 0 10px; font-size: 12px; color: #F3F4F8; }
.sk-mini-btn { padding: 0 10px; height: 34px; border-radius: 10px; background: #181A24; border: 1px solid rgba(255,255,255,0.12); color: #CFD6E6; font-size: 11px; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.sk-mini-red { padding: 0 10px; height: 34px; border-radius: 10px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #fff; font-size: 11px; font-weight: 600; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.sk-cat-bar { white-space: nowrap; flex-shrink: 0; padding: 2px 14px 8px; }
.sk-cat-row { display: inline-flex; gap: 6px; }
.sk-cat { padding: 5px 11px; border-radius: 999px; font-size: 11px; color: #8E93A4; background: #12131B; border: 1px solid rgba(255,255,255,0.07); }
.sk-cat-on { color: #060609; background: #CFD6E6; font-weight: 600; }
.sk-scroll { flex: 1; width: 100%; }
.sk-list { padding: 6px 14px 20px; display: flex; flex-direction: column; gap: 8px; }
.sk-empty { padding: 48px 0; text-align: center; font-size: 12px; color: #6E7487; }
.sk-card { background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); border-radius: 14px; padding: 11px 13px; display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.sk-card-l { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4px; }
.sk-name-row { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.sk-name { font-size: 13.5px; font-weight: 600; color: #F3F4F8; }
.sk-tag-red { font-size: 9.5px; padding: 1px 6px; border-radius: 5px; background: rgba(196,37,61,0.22); color: #FF8DA3; }
.sk-tag-warn { font-size: 9.5px; padding: 1px 6px; border-radius: 5px; background: rgba(255,184,107,0.18); color: #FFB86B; }
.sk-meta { font-size: 10.5px; color: #8E93A4; }
.sk-card-r { display: flex; flex-direction: column; align-items: flex-end; gap: 2px; flex-shrink: 0; }
.sk-qty { font-size: 18px; font-weight: 600; color: #E5E8F0; }
.sk-unit { font-size: 10px; color: #7C8296; }
.sk-dock { display: flex; gap: 8px; padding: 10px 14px max(16px, env(safe-area-inset-bottom)); background: #0B0B10; border-top: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.sk-dock-btn { flex: 1; height: 40px; border-radius: 999px; background: #181A24; border: 1px solid rgba(255,255,255,0.12); color: #CFD6E6; font-size: 12.5px; display: flex; align-items: center; justify-content: center; }
.sk-dock-pri { background: linear-gradient(135deg, #C4253D, #8C1327); border: none; color: #fff; font-weight: 600; }
.sk-mask { position: fixed; inset: 0; z-index: 60; background: rgba(0,0,0,0.78); display: flex; flex-direction: column; justify-content: flex-end; }
.sk-sheet { background: #101016; border-top: 1px solid rgba(255,255,255,0.12); border-radius: 24px 24px 0 0; display: flex; flex-direction: column; overflow: hidden; padding-bottom: env(safe-area-inset-bottom); }
.sk-sh-head { display: flex; align-items: center; justify-content: space-between; padding: 14px 16px; border-bottom: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.sk-sh-title { font-size: 14px; font-weight: 600; color: #F3F4F8; }
.sk-sh-close { font-size: 12px; color: #8E93A4; padding: 4px 8px; }
.sk-lg-card { background: #151620; border: 1px solid rgba(255,255,255,0.07); border-radius: 12px; padding: 10px 12px; display: flex; flex-direction: column; gap: 3px; }
.sk-lg-top { display: flex; align-items: center; justify-content: space-between; }
.sk-lg-type { font-size: 12px; font-weight: 600; color: #E5E8F0; }
.sk-lg-delta { font-size: 14px; font-weight: 600; }
.sk-mono { font-variant-numeric: tabular-nums; }
</style>
