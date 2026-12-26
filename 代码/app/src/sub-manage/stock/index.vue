<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import {
  getStockOverview,
  getStockLedger,
  restockFromWarn,
  getSimpleCategories,
  batchUpdateProductCosts,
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
const canSeeCost = ref(false)
const canEditCost = ref(false)
const items = ref<StockItemRow[]>([])

// #12b & #12c：商品流水穿透 + 单据类型 & 单据时间筛选
const LEDGER_TYPES = [
  { code: '', label: '全部单据类型' },
  { code: 'CG', label: 'CG · 采购入库' },
  { code: 'TL', label: 'TL · 退领入库' },
  { code: 'BY', label: 'BY · 报溢入库' },
  { code: 'HS', label: 'HS · 回收入库' },
  { code: 'CJ', label: 'CJ · 存酒入库' },
  { code: 'TH', label: 'TH · 退货出库' },
  { code: 'BS', label: 'BS · 报损出库' },
  { code: 'LY', label: 'LY · 领用出库' },
  { code: 'XS', label: 'XS · 销售出库' },
  { code: 'QJ', label: 'QJ · 取酒出库' },
  { code: 'PD', label: 'PD · 库存盘点' },
]
const ledgerTypeLabels = LEDGER_TYPES.map((t) => t.label)
const ledgerModal = ref<StockItemRow | null>(null)
const ledgerLoading = ref(false)
const ledgers = ref<StockLedgerRow[]>([])
const ledgerTypeIdx = ref(0)
const ledgerFromDate = ref('')
const ledgerToDate = ref('')
let ledgerSeq = 0

// #12d：批量设进价弹层
const batchCostOpen = ref(false)
const batchCostSaving = ref(false)
const batchCatId = ref(0)
const batchKeyword = ref('')
const batchUniformYuan = ref('')
const costDraftMap = reactive<Record<number, string>>({})
const costInitMap = reactive<Record<number, string>>({})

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

const visibleCats = computed(() => {
  const counts: Record<number, number> = {}
  items.value.forEach((x) => {
    const cid = Number(x.categoryId || 0)
    counts[cid] = (counts[cid] || 0) + 1
  })
  return cats.value
    .map((c) => ({ ...c, count: counts[c.id] || 0 }))
    .filter((c) => c.count > 0 || c.id === activeCatId.value)
})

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

const batchFilteredItems = computed<StockItemRow[]>(() => {
  const q = batchKeyword.value.trim().toLowerCase()
  return items.value.filter((x) => {
    if (batchCatId.value > 0 && x.categoryId !== batchCatId.value) return false
    if (q && !x.productName.toLowerCase().includes(q)) return false
    return true
  })
})

const batchChangedCount = computed(() => {
  let cnt = 0
  for (const it of items.value) {
    const cur = (costDraftMap[it.productId] ?? '').trim()
    const init = (costInitMap[it.productId] ?? '').trim()
    if (cur !== init) cnt++
  }
  return cnt
})

const hasLedgerFilter = computed(() => ledgerTypeIdx.value > 0 || !!ledgerFromDate.value || !!ledgerToDate.value)

function toast(title: string) {
  uni.showToast({ title, icon: 'none', duration: 2000 })
}
function goBack() { uni.navigateBack() }
function val(e: any) { return String((e && e.detail && e.detail.value) || '') }
function yuanText(fen: number): string {
  return (Math.round(Number(fen || 0)) / 100).toFixed(2)
}
function fmtTime(s?: string | number | null): string {
  if (s == null || s === '') return ''
  const curYear = new Date().getFullYear()
  if (typeof s === 'number' || /^\d{10,13}$/.test(String(s).trim())) {
    const ms = Number(s)
    if (!Number.isFinite(ms) || ms <= 0) return ''
    const d = new Date(ms < 1e12 ? ms * 1000 : ms)
    const pad = (n: number) => (n < 10 ? '0' + n : String(n))
    const yr = d.getFullYear()
    const mdHm = `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
    return yr !== curYear ? `${yr}-${mdHm}` : mdHm
  }
  const str = String(s).replace('T', ' ')
  const yr = Number(str.slice(0, 4))
  return Number.isFinite(yr) && yr !== curYear ? str.slice(0, 16) : str.slice(5, 16)
}

function costBrief(r: StockItemRow): string {
  if (!canSeeCost.value) return r.categoryName
  if (r.costPriceFen > 0) return `进价 ¥${yuanText(r.costPriceFen)}/${r.unitName}`
  if (r.avgCostFen > 0) return `均价 ¥${yuanText(r.avgCostFen)}/${r.unitName}`
  return `未设进价/${r.unitName}`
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
    canSeeCost.value = !!(ov && ov.canSeeCost)
    canEditCost.value = !!(ov && ov.canEditCost)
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

async function fetchLedger() {
  const row = ledgerModal.value
  if (!row) return
  ledgerLoading.value = true
  const seq = ++ledgerSeq
  try {
    const typeOpt = LEDGER_TYPES[ledgerTypeIdx.value]
    const res = await getStockLedger(row.productId, {
      docType: typeOpt && typeOpt.code ? typeOpt.code : undefined,
      fromDate: ledgerFromDate.value || undefined,
      toDate: ledgerToDate.value || undefined,
      pageNo: 1,
      pageSize: 50,
    })
    if (seq === ledgerSeq) ledgers.value = (res && res.list) || []
  } catch (e: any) {
    if (seq === ledgerSeq) toast((e && e.message) || '加载流水失败')
  } finally {
    if (seq === ledgerSeq) ledgerLoading.value = false
  }
}

function openLedger(row: StockItemRow) {
  ledgerModal.value = row
  ledgers.value = []
  ledgerTypeIdx.value = 0
  ledgerFromDate.value = ''
  ledgerToDate.value = ''
  fetchLedger()
}

function onPickLedgerType(e: any) {
  ledgerTypeIdx.value = Number((e && e.detail && e.detail.value) || 0)
  fetchLedger()
}
function onPickLedgerFrom(e: any) {
  ledgerFromDate.value = val(e)
  if (ledgerToDate.value && ledgerFromDate.value > ledgerToDate.value) {
    ledgerToDate.value = ledgerFromDate.value
  }
  fetchLedger()
}
function onPickLedgerTo(e: any) {
  ledgerToDate.value = val(e)
  if (ledgerFromDate.value && ledgerToDate.value < ledgerFromDate.value) {
    ledgerFromDate.value = ledgerToDate.value
  }
  fetchLedger()
}
function resetLedgerFilters() {
  ledgerTypeIdx.value = 0
  ledgerFromDate.value = ''
  ledgerToDate.value = ''
  fetchLedger()
}

// #12d：批量设进价
function openBatchCost() {
  if (!canEditCost.value) return toast('当前岗位无修改进价权限')
  batchCatId.value = activeCatId.value
  batchKeyword.value = ''
  batchUniformYuan.value = ''
  Object.keys(costDraftMap).forEach((k) => { delete costDraftMap[Number(k)] })
  Object.keys(costInitMap).forEach((k) => { delete costInitMap[Number(k)] })
  items.value.forEach((it) => {
    const initStr = it.costPriceFen > 0 ? (Math.round(it.costPriceFen) / 100).toFixed(2) : ''
    costDraftMap[it.productId] = initStr
    costInitMap[it.productId] = initStr
  })
  batchCostOpen.value = true
}

function applyUniformCost() {
  const raw = batchUniformYuan.value.trim()
  if (!/^\d+(\.\d{1,2})?$/.test(raw)) return toast('请输入正确的统一进价（最多 2 位小数）')
  const n = Number(raw)
  if (!(n >= 0 && n <= 1000000)) return toast('进价范围 0–1000000 元')
  const formatted = n.toFixed(2)
  batchFilteredItems.value.forEach((it) => {
    costDraftMap[it.productId] = formatted
  })
  toast(`已应用到当前 ${batchFilteredItems.value.length} 款商品`)
}

async function saveBatchCost() {
  if (batchCostSaving.value) return
  const payload: { productId: number; costPriceFen: number }[] = []
  for (const it of items.value) {
    const cur = (costDraftMap[it.productId] ?? '').trim()
    const init = (costInitMap[it.productId] ?? '').trim()
    if (cur === init) continue
    if (cur === '') {
      payload.push({ productId: it.productId, costPriceFen: 0 })
      continue
    }
    if (!/^\d+(\.\d{1,2})?$/.test(cur)) {
      return toast(`「${it.productName}」进价格式不对`)
    }
    const fenVal = Math.round(Number(cur) * 100)
    if (fenVal < 0 || fenVal > 100000000) {
      return toast(`「${it.productName}」进价须在 0–1000000 元之间`)
    }
    payload.push({ productId: it.productId, costPriceFen: fenVal })
  }
  if (!payload.length) return toast('请先修改至少 1 款商品的进价')
  batchCostSaving.value = true
  let total = 0
  try {
    for (let i = 0; i < payload.length; i += 500) {
      total += await batchUpdateProductCosts(payload.slice(i, i + 500))
    }
    batchCostOpen.value = false
    toast(`已更新 ${total} 款商品进价`)
    await loadData()
  } catch (e: any) {
    if (total > 0) {
      toast(`已保存前 ${total} 款，后续失败：${(e && e.message) || '请重试'}`)
      await loadData()
    } else {
      toast((e && e.message) || '保存进价失败')
    }
  } finally {
    batchCostSaving.value = false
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
          <text class="sk-sub">左分类右商品 · 点击商品查大字结余与流水</text>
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
        <text class="sk-kpi-l">负库存</text>
      </view>
      <view class="sk-kpi" :class="filterMode === 'warn' ? 'sk-kpi-warn' : ''" @click="toggleFilter('warn')">
        <text class="sk-kpi-n sk-mono" :style="warnCount > 0 ? 'color:#FFB86B;' : ''">{{ warnCount }}</text>
        <text class="sk-kpi-l">预警</text>
      </view>
      <view v-if="canSeeCost" class="sk-kpi">
        <text class="sk-kpi-n sk-mono">¥{{ yuanText(totalValueFen) }}</text>
        <text class="sk-kpi-l">成本估值</text>
      </view>
    </view>

    <!-- 待审盘点提示 -->
    <view v-if="pendingCheckCount > 0" class="sk-banner" @click="goCheck">
      <text class="sk-banner-t">有 {{ pendingCheckCount }} 张待审盘点单（未审核前将暂停交班日结）</text>
      <text class="sk-banner-a">去审核 ›</text>
    </view>

    <!-- 搜索 + 快捷动作（含 #12d 批量设进价） -->
    <view class="sk-tool">
      <input class="sk-search" :value="keyword" placeholder="搜索酒水名称…" placeholder-style="color:#5B6172" @input="keyword = val($event)" />
      <view v-if="canEditCost" class="sk-mini-btn" data-qa="stock-batch-cost-btn" @click="openBatchCost">批量设进价</view>
      <view class="sk-mini-red" @click="onRestockWarn">一键进货</view>
    </view>

    <!-- #12a 左分类右商品双栏 -->
    <view class="sk-split">
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="sk-cat-col" style="height:100%;">
        <view class="sk-cat-list">
          <view class="sk-cat-item" :class="activeCatId === 0 ? 'sk-cat-item-on' : ''" @click="activeCatId = 0">
            <text class="sk-cat-name">全部</text>
            <text class="sk-cat-cnt sk-mono">{{ items.length }}</text>
          </view>
          <view
            v-for="c in visibleCats"
            :key="c.id"
            class="sk-cat-item"
            :class="activeCatId === c.id ? 'sk-cat-item-on' : ''"
            @click="activeCatId = c.id"
          >
            <text class="sk-cat-name">{{ c.name }}</text>
            <text class="sk-cat-cnt sk-mono">{{ c.count }}</text>
          </view>
        </view>
      </scroll-view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="sk-prod-col" style="height:100%;">
        <view class="sk-list">
          <view v-if="loading && !items.length" class="sk-empty">加载库存中…</view>
          <view v-else-if="!filteredItems.length" class="sk-empty">当前筛选条件下暂无管库存酒水</view>
          <view v-for="r in filteredItems" :key="r.productId" class="sk-card" @click="openLedger(r)">
            <view class="sk-card-l">
              <view class="sk-name-row">
                <text class="sk-name">{{ r.productName }}</text>
                <text v-if="r.negative" class="sk-tag-red">负库存</text>
                <text v-else-if="r.warning" class="sk-tag-warn">低库存</text>
              </view>
              <text class="sk-meta">
                {{ costBrief(r) }}{{ r.supplierName ? (' · ' + r.supplierName) : '' }}{{ r.stockWarnQty != null ? (' · 预警≤' + r.stockWarnQty) : '' }}
              </text>
            </view>
            <view class="sk-card-r">
              <text class="sk-qty sk-mono" :style="r.negative ? 'color:#FF7B93;' : r.warning ? 'color:#FFB86B;' : ''">{{ r.qty }}</text>
              <text class="sk-unit">{{ r.unitName }} ›</text>
            </view>
          </view>
        </view>
      </scroll-view>
    </view>

    <!-- 底部快捷入口 -->
    <view class="sk-dock">
      <view class="sk-dock-btn" @click="goStockIn">采购入库</view>
      <view class="sk-dock-btn" @click="goStockOut">商品出库</view>
      <view class="sk-dock-btn sk-dock-pri" @click="goCheck">去盘点</view>
    </view>

    <!-- #12b & #12c 流水穿透弹层：大字醒目当前库存 + 单据类型 & 单据时间筛选 -->
    <view v-if="ledgerModal" class="sk-mask" @click="ledgerModal = null">
      <view class="sk-sheet" style="height:86vh;" @click.stop>
        <view class="sk-sh-head">
          <view class="sk-sh-title-box">
            <text class="sk-sh-title">{{ ledgerModal.productName }}</text>
            <text class="sk-sub">{{ ledgerModal.categoryName }}{{ ledgerModal.supplierName ? (' · ' + ledgerModal.supplierName) : '' }}</text>
          </view>
          <view class="sk-sh-close" @click="ledgerModal = null">关闭</view>
        </view>

        <!-- #12b 大字醒目当前库存卡片 -->
        <view class="sk-hero">
          <view class="sk-hero-l">
            <text class="sk-hero-lbl">当前结余库存</text>
            <view class="sk-hero-val-row">
              <text class="sk-hero-qty sk-mono" :style="ledgerModal.negative ? 'color:#FF7B93;' : ledgerModal.warning ? 'color:#FFB86B;' : 'color:#F3F4F8;'">{{ ledgerModal.qty }}</text>
              <text class="sk-hero-unit">{{ ledgerModal.unitName }}</text>
              <text v-if="ledgerModal.negative" class="sk-tag-red">负库存</text>
              <text v-else-if="ledgerModal.warning" class="sk-tag-warn">低于预警</text>
            </view>
          </view>
          <view class="sk-hero-r">
            <text v-if="canSeeCost" class="sk-hero-meta sk-mono">进价 ¥{{ yuanText(ledgerModal.costPriceFen) }}</text>
            <text v-if="canSeeCost" class="sk-hero-meta sk-mono">均价 ¥{{ yuanText(ledgerModal.avgCostFen) }}</text>
            <text v-if="ledgerModal.stockWarnQty != null" class="sk-hero-meta sk-mono">预警 ≤{{ ledgerModal.stockWarnQty }}</text>
          </view>
        </view>

        <!-- #12c 流水单据类型 + 单据时间筛选条 -->
        <view class="sk-lg-filter">
          <view class="sk-lg-frow">
            <picker :range="ledgerTypeLabels" :value="ledgerTypeIdx" @change="onPickLedgerType" style="flex:1;">
              <view class="sk-filter-pill">
                <text class="sk-filter-txt">{{ ledgerTypeLabels[ledgerTypeIdx] }}</text>
                <text class="sk-filter-arrow">▾</text>
              </view>
            </picker>
            <view v-if="hasLedgerFilter" class="sk-filter-reset" @click="resetLedgerFilters">重置</view>
          </view>
          <view class="sk-lg-frow">
            <picker mode="date" :value="ledgerFromDate" @change="onPickLedgerFrom" style="flex:1;">
              <view class="sk-filter-pill">
                <text class="sk-filter-txt sk-mono">{{ ledgerFromDate || '单据开始日期' }}</text>
                <text class="sk-filter-arrow">▾</text>
              </view>
            </picker>
            <text class="sk-filter-sep">至</text>
            <picker mode="date" :value="ledgerToDate" @change="onPickLedgerTo" style="flex:1;">
              <view class="sk-filter-pill">
                <text class="sk-filter-txt sk-mono">{{ ledgerToDate || '单据结束日期' }}</text>
                <text class="sk-filter-arrow">▾</text>
              </view>
            </picker>
          </view>
        </view>

        <scroll-view scroll-y enhanced :show-scrollbar="false" class="sk-scroll" style="height:0;min-height:0;">
          <view class="sk-list">
            <view v-if="ledgerLoading" class="sk-empty">读取流水…</view>
            <view v-else-if="!ledgers.length" class="sk-empty">当前筛选条件下暂无单据增减记录</view>
            <view v-for="lg in ledgers" :key="lg.id" class="sk-lg-card">
              <view class="sk-lg-top">
                <text class="sk-lg-type">{{ lg.docTypeLabel }} · {{ lg.docNo }}</text>
                <text class="sk-lg-delta sk-mono" :style="lg.deltaQty >= 0 ? 'color:#8CE0B0;' : 'color:#FF7B93;'">{{ lg.deltaQty >= 0 ? '+' + lg.deltaQty : lg.deltaQty }}</text>
              </view>
              <text class="sk-meta sk-mono">前 {{ lg.beforeQty }} → 后 {{ lg.afterQty }} · 操作人 {{ lg.operatorName }}</text>
              <text class="sk-meta sk-mono">单据时间 {{ fmtTime(lg.docTime || lg.operatedAt) }} · 操作时间 {{ fmtTime(lg.operatedAt) }}</text>
              <text v-if="lg.remark" class="sk-meta">{{ lg.remark }}</text>
            </view>
          </view>
        </scroll-view>
      </view>
    </view>

    <!-- #12d 批量设进价弹层 -->
    <view v-if="batchCostOpen" class="sk-mask" @click="batchCostOpen = false">
      <view class="sk-sheet" style="height:86vh;" @click.stop>
        <view class="sk-sh-head">
          <view class="sk-sh-title-box">
            <text class="sk-sh-title">批量设进价</text>
            <text class="sk-sub">按左侧分类快速录入各酒水进价（单位：元 / 基准单位）</text>
          </view>
          <view class="sk-sh-close" @click="batchCostOpen = false">关闭</view>
        </view>

        <view class="sk-bc-bar">
          <input class="sk-search" :value="batchKeyword" placeholder="搜商品名…" placeholder-style="color:#5B6172" @input="batchKeyword = val($event)" />
          <input class="sk-bc-uni sk-mono" type="digit" :value="batchUniformYuan" placeholder="统一价(元)" placeholder-style="color:#5B6172" @input="batchUniformYuan = val($event)" />
          <view class="sk-mini-btn" @click="applyUniformCost">填本类</view>
        </view>

        <view class="sk-split">
          <scroll-view scroll-y enhanced :show-scrollbar="false" class="sk-cat-col" style="height:100%;">
            <view class="sk-cat-list">
              <view class="sk-cat-item" :class="batchCatId === 0 ? 'sk-cat-item-on' : ''" @click="batchCatId = 0">
                <text class="sk-cat-name">全部</text>
              </view>
              <view
                v-for="c in visibleCats"
                :key="'bc-' + c.id"
                class="sk-cat-item"
                :class="batchCatId === c.id ? 'sk-cat-item-on' : ''"
                @click="batchCatId = c.id"
              >
                <text class="sk-cat-name">{{ c.name }}</text>
              </view>
            </view>
          </scroll-view>

          <scroll-view scroll-y enhanced :show-scrollbar="false" class="sk-prod-col" style="height:100%;">
            <view class="sk-list">
              <view v-if="!batchFilteredItems.length" class="sk-empty">当前分类下暂无商品</view>
              <view v-for="it in batchFilteredItems" :key="'bci-' + it.productId" class="sk-bc-row">
                <view class="sk-card-l">
                  <text class="sk-name">{{ it.productName }}</text>
                  <text class="sk-meta sk-mono">原进价 ¥{{ yuanText(it.costPriceFen) }} / {{ it.unitName }}</text>
                </view>
                <view class="sk-bc-inp-wrap">
                  <text class="sk-bc-yen">¥</text>
                  <input
                    class="sk-bc-inp sk-mono"
                    :class="(costDraftMap[it.productId] ?? '') !== (costInitMap[it.productId] ?? '') ? 'sk-bc-inp-dirty' : ''"
                    type="digit"
                    :value="costDraftMap[it.productId] || ''"
                    placeholder="0.00"
                    placeholder-style="color:#5B6172"
                    @input="costDraftMap[it.productId] = val($event)"
                  />
                </view>
              </view>
            </view>
          </scroll-view>
        </view>

        <view class="sk-bc-foot">
          <view class="sk-dock-btn" @click="batchCostOpen = false">取消</view>
          <view class="sk-dock-btn sk-dock-pri" style="flex:1.6;" @click="saveBatchCost">
            {{ batchCostSaving ? '保存中…' : ('保存进价' + (batchChangedCount > 0 ? ' (' + batchChangedCount + ')' : '')) }}
          </view>
        </view>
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
.sk-tool { display: flex; align-items: center; gap: 8px; padding: 6px 14px 8px; flex-shrink: 0; border-bottom: 1px solid rgba(255,255,255,0.06); }
.sk-search { flex: 1; min-width: 0; height: 34px; border-radius: 10px; background: #14151D; border: 1px solid rgba(255,255,255,0.08); padding: 0 10px; font-size: 12px; color: #F3F4F8; }
.sk-mini-btn { padding: 0 10px; height: 34px; border-radius: 10px; background: #181A24; border: 1px solid rgba(255,255,255,0.12); color: #CFD6E6; font-size: 11px; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.sk-mini-red { padding: 0 10px; height: 34px; border-radius: 10px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #fff; font-size: 11px; font-weight: 600; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.sk-split { flex: 1; display: flex; height: 0; min-height: 0; overflow: hidden; }
.sk-cat-col { width: 80px; flex-shrink: 0; background: #0B0B10; border-right: 1px solid rgba(255,255,255,0.07); }
.sk-cat-list { padding: 8px 6px 24px; display: flex; flex-direction: column; gap: 4px; }
.sk-cat-item { padding: 9px 6px; border-radius: 10px; display: flex; flex-direction: column; align-items: center; gap: 2px; color: #8E93A4; }
.sk-cat-item-on { background: rgba(207,214,230,0.15); color: #F3F4F8; font-weight: 600; border: 1px solid rgba(207,214,230,0.28); }
.sk-cat-name { font-size: 11px; text-align: center; word-break: break-all; line-height: 1.25; }
.sk-cat-cnt { font-size: 9.5px; color: #6E7487; }
.sk-cat-item-on .sk-cat-cnt { color: #CFD6E6; }
.sk-prod-col { flex: 1; min-width: 0; }
.sk-scroll { flex: 1; width: 100%; }
.sk-list { padding: 8px 10px 24px; display: flex; flex-direction: column; gap: 8px; }
.sk-empty { padding: 48px 0; text-align: center; font-size: 12px; color: #6E7487; }
.sk-card { background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); border-radius: 13px; padding: 10px 11px; display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.sk-card-l { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4px; }
.sk-name-row { display: flex; align-items: center; gap: 5px; flex-wrap: wrap; }
.sk-name { font-size: 13px; font-weight: 600; color: #F3F4F8; }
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
.sk-sheet { background: #101016; border-top: 1px solid rgba(255,255,255,0.12); border-radius: 24px 24px 0 0; display: flex; flex-direction: column; overflow: hidden; padding-bottom: max(12px, env(safe-area-inset-bottom)); }
.sk-sh-head { display: flex; align-items: center; justify-content: space-between; padding: 14px 16px 10px; border-bottom: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.sk-sh-title-box { display: flex; flex-direction: column; min-width: 0; flex: 1; }
.sk-sh-title { font-size: 14.5px; font-weight: 600; color: #F3F4F8; }
.sk-sh-close { font-size: 12px; color: #8E93A4; padding: 4px 8px; flex-shrink: 0; }
.sk-hero { margin: 10px 14px 6px; padding: 12px 14px; border-radius: 14px; background: #161823; border: 1px solid rgba(207,214,230,0.16); display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-shrink: 0; }
.sk-hero-l { display: flex; flex-direction: column; gap: 3px; }
.sk-hero-lbl { font-size: 10px; color: #8E93A4; }
.sk-hero-val-row { display: flex; align-items: baseline; gap: 6px; flex-wrap: wrap; }
.sk-hero-qty { font-size: 32px; font-weight: 700; line-height: 1.08; }
.sk-hero-unit { font-size: 13px; color: #CFD6E6; }
.sk-hero-r { display: flex; flex-direction: column; align-items: flex-end; gap: 3px; flex-shrink: 0; }
.sk-hero-meta { font-size: 10.5px; color: #9DA4B8; }
.sk-lg-filter { padding: 4px 14px 8px; display: flex; flex-direction: column; gap: 6px; border-bottom: 1px solid rgba(255,255,255,0.06); flex-shrink: 0; }
.sk-lg-frow { display: flex; align-items: center; gap: 6px; }
.sk-filter-pill { height: 32px; border-radius: 9px; background: #151620; border: 1px solid rgba(255,255,255,0.1); padding: 0 10px; display: flex; align-items: center; justify-content: space-between; gap: 6px; }
.sk-filter-txt { font-size: 11px; color: #E5E8F0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.sk-filter-arrow { font-size: 10px; color: #8E93A4; flex-shrink: 0; }
.sk-filter-sep { font-size: 10.5px; color: #6E7487; flex-shrink: 0; }
.sk-filter-reset { height: 32px; padding: 0 10px; border-radius: 9px; background: rgba(196,37,61,0.18); border: 1px solid rgba(196,37,61,0.4); color: #FF8DA3; font-size: 11px; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.sk-lg-card { background: #151620; border: 1px solid rgba(255,255,255,0.07); border-radius: 12px; padding: 10px 12px; display: flex; flex-direction: column; gap: 3px; }
.sk-lg-top { display: flex; align-items: center; justify-content: space-between; }
.sk-lg-type { font-size: 12px; font-weight: 600; color: #E5E8F0; }
.sk-lg-delta { font-size: 14px; font-weight: 600; }
.sk-bc-bar { display: flex; align-items: center; gap: 6px; padding: 8px 14px; border-bottom: 1px solid rgba(255,255,255,0.06); flex-shrink: 0; }
.sk-bc-uni { width: 86px; flex-shrink: 0; height: 34px; border-radius: 10px; background: #14151D; border: 1px solid rgba(255,255,255,0.09); padding: 0 8px; font-size: 12px; color: #F3F4F8; text-align: center; }
.sk-bc-row { background: #151620; border: 1px solid rgba(255,255,255,0.08); border-radius: 12px; padding: 9px 10px; display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.sk-bc-inp-wrap { display: flex; align-items: center; gap: 3px; flex-shrink: 0; }
.sk-bc-yen { font-size: 11px; color: #8E93A4; }
.sk-bc-inp { width: 78px; height: 32px; border-radius: 8px; background: #0C0D12; border: 1px solid rgba(255,255,255,0.12); padding: 0 8px; font-size: 12.5px; color: #F3F4F8; text-align: right; }
.sk-bc-inp-dirty { border-color: rgba(207,214,230,0.65); background: rgba(207,214,230,0.08); }
.sk-bc-foot { display: flex; gap: 8px; padding: 10px 14px 4px; border-top: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.sk-mono { font-variant-numeric: tabular-nums; }
</style>
