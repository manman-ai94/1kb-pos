<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import {
  getStockOverview,
  getSimpleCategories,
  pageStockDocs,
  createStockDoc,
  approveStockDoc,
  unapproveStockDoc,
  cancelStockDoc,
  getCheckVariance,
  type StockItemRow,
  type StockDocRow,
  type CheckVarianceReport,
} from '../api/stock'

const activeTab = ref<'entry' | 'docs' | 'variance'>('entry')
const loading = ref(false)
const saving = ref(false)
const canApproveStock = ref(false)
const canSeeCost = ref(false)
const cats = ref<{ id: number; name: string }[]>([])
const activeCatId = ref<number>(0)
const entrySearch = ref('')
const stockItems = ref<StockItemRow[]>([])
const actualMap = reactive<Record<number, string>>({})
const checkRemark = ref('')
const checkDocDate = ref('')
const checkDocHm = ref('')
const docs = ref<StockDocRow[]>([])

// #13d：盈亏分析（支持盘亏/盘盈切换 + 左侧商品分类筛选）
const variance = ref<CheckVarianceReport | null>(null)
const varianceType = ref<'all' | 'loss' | 'gain'>('all')
const varianceCatId = ref<number>(0)
const varianceLoading = ref(false)
let varianceSeq = 0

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

const entryCats = computed(() => {
  const counts: Record<number, number> = {}
  const filledByCat: Record<number, number> = {}
  stockItems.value.forEach((x) => {
    const cid = Number(x.categoryId || 0)
    counts[cid] = (counts[cid] || 0) + 1
    const raw = actualMap[x.productId]
    if (raw !== undefined && String(raw).trim() !== '') {
      filledByCat[cid] = (filledByCat[cid] || 0) + 1
    }
  })
  return cats.value
    .map((c) => ({ ...c, count: counts[c.id] || 0, filled: filledByCat[c.id] || 0 }))
    .filter((c) => c.count > 0 || c.id === activeCatId.value)
})

const visibleItems = computed(() => {
  const q = entrySearch.value.trim().toLowerCase()
  return stockItems.value.filter((x) => {
    if (activeCatId.value > 0 && x.categoryId !== activeCatId.value) return false
    if (q && !x.productName.toLowerCase().includes(q)) return false
    return true
  })
})

const filledCount = computed(() =>
  Object.keys(actualMap).filter((k) => actualMap[Number(k)] !== undefined && String(actualMap[Number(k)]).trim() !== '').length,
)

function toast(title: string) { uni.showToast({ title, icon: 'none', duration: 2000 }) }
function goBack() {
  const pages = typeof getCurrentPages === 'function' ? getCurrentPages() : []
  if (pages.length > 1) {
    uni.navigateBack({ fail: () => uni.reLaunch({ url: '/pages/live62/index' }) })
    return
  }
  uni.reLaunch({ url: '/pages/live62/index' })
}
function val(e: any) { return String((e && e.detail && e.detail.value) || '') }
function yuan(fen: number) { return (Math.round(Number(fen || 0)) / 100).toFixed(2) }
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
function resetCheckTimeNow() {
  const d = new Date()
  const pad = (n: number) => (n < 10 ? '0' + n : String(n))
  checkDocDate.value = `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
  checkDocHm.value = `${pad(d.getHours())}:${pad(d.getMinutes())}`
}

async function loadVariance() {
  varianceLoading.value = true
  const seq = ++varianceSeq
  try {
    const vr = await getCheckVariance({
      varianceType: varianceType.value,
      categoryId: varianceCatId.value > 0 ? varianceCatId.value : undefined,
    })
    if (seq === varianceSeq) variance.value = vr || null
  } catch (e: any) {
    if (seq === varianceSeq) toast((e && e.message) || '加载盈亏分析失败')
  } finally {
    if (seq === varianceSeq) varianceLoading.value = false
  }
}

async function loadAll() {
  loading.value = true
  try {
    const [ov, cs, pg, vr] = await Promise.all([
      getStockOverview(),
      getSimpleCategories(),
      pageStockDocs({ docType: 'PD', pageNo: 1, pageSize: 40 }),
      getCheckVariance({
        varianceType: varianceType.value,
        categoryId: varianceCatId.value > 0 ? varianceCatId.value : undefined,
      }),
    ])
    canApproveStock.value = !!(ov && ov.canApproveStock)
    canSeeCost.value = !!(ov && ov.canSeeCost)
    stockItems.value = (ov && ov.items) || []
    cats.value = cs || []
    docs.value = (pg && pg.list) || []
    variance.value = vr || null
  } catch (e: any) {
    toast((e && e.message) || '加载盘点数据失败')
  } finally {
    loading.value = false
  }
}

function setVarianceType(t: 'all' | 'loss' | 'gain') {
  if (varianceType.value === t) return
  varianceType.value = t
  loadVariance()
}

function setVarianceCat(cid: number) {
  if (varianceCatId.value === cid) return
  varianceCatId.value = cid
  loadVariance()
}

function setActual(pid: number, raw: string) {
  actualMap[pid] = raw
}

function fillBookQtyForCategory() {
  visibleItems.value.forEach((it) => {
    actualMap[it.productId] = String(Math.max(0, it.qty))
  })
  toast('已按当前账面数预填本类')
}

async function submitCheck(approveNow: boolean) {
  if (saving.value) return
  const payloadItems: { productId: number; qty: number }[] = []
  for (const it of stockItems.value) {
    const raw = actualMap[it.productId]
    if (raw === undefined || String(raw).trim() === '') continue
    const q = Math.floor(Number(raw))
    if (!Number.isFinite(q) || q < 0) return toast(`「${it.productName}」实盘数不能为负`)
    payloadItems.push({ productId: it.productId, qty: q })
  }
  if (!payloadItems.length) return toast('请至少录入 1 款商品实盘数')
  const sendDocTime = checkDocDate.value ? `${checkDocDate.value} ${checkDocHm.value || '00:00'}:00` : undefined
  saving.value = true
  try {
    const res = await createStockDoc({
      docType: 'PD',
      docTime: sendDocTime,
      remark: checkRemark.value.trim() || undefined,
      requestId: 'pd_' + Date.now() + '_' + Math.random().toString(36).slice(2, 7),
      approveImmediately: approveNow,
      items: payloadItems,
    })
    Object.keys(actualMap).forEach((k) => { delete actualMap[Number(k)] })
    checkRemark.value = ''
    resetCheckTimeNow()
    toast(res && res.status === 1 ? `盘点已审核校准 ${res.docNo}` : `已存待审盘点单 ${res && res.docNo ? res.docNo : ''}`)
    activeTab.value = 'docs'
    await loadAll()
  } catch (e: any) {
    toast((e && e.message) || '提交盘点失败')
  } finally {
    saving.value = false
  }
}

function onApprove(d: StockDocRow) {
  if (saving.value) return
  uni.showModal({
    title: '审核盘点单',
    content: `审核「${d.docNo}」后库存将按实盘数校准并记录盈亏流水，确认审核？`,
    confirmText: '立即审核',
    cancelText: '取消',
    success: async (res) => {
      if (!res.confirm || saving.value) return
      saving.value = true
      try {
        await approveStockDoc(d.id)
        toast('盘点校准完成')
        await loadAll()
      } catch (e: any) {
        toast((e && e.message) || '审核失败')
      } finally {
        saving.value = false
      }
    },
  })
}

function onUnapprove(d: StockDocRow) {
  if (saving.value) return
  uni.showModal({
    title: '撤销盘点审核',
    content: `反审「${d.docNo}」将还原盘点盈亏差量并退回待审态，确认操作？`,
    confirmText: '确认反审',
    cancelText: '取消',
    success: async (res) => {
      if (!res.confirm || saving.value) return
      saving.value = true
      try {
        await unapproveStockDoc(d.id)
        toast('已撤销盘点审核')
        await loadAll()
      } catch (e: any) {
        toast((e && e.message) || '反审失败')
      } finally {
        saving.value = false
      }
    },
  })
}

function onCancel(d: StockDocRow) {
  if (saving.value) return
  uni.showModal({
    title: '取消盘点单',
    content: `确认取消待审盘点单「${d.docNo}」？`,
    confirmText: '确认取消',
    cancelText: '返回',
    success: async (res) => {
      if (!res.confirm || saving.value) return
      saving.value = true
      try {
        await cancelStockDoc(d.id)
        toast('盘点已取消')
        await loadAll()
      } catch (e: any) {
        toast((e && e.message) || '取消失败')
      } finally {
        saving.value = false
      }
    },
  })
}

let mounted = false
onLoad((opts: any) => {
  const t = opts && opts.tab ? String(opts.tab).trim() : ''
  if (t === 'docs' || t === 'variance' || t === 'entry') {
    activeTab.value = t
  }
})
onMounted(() => {
  mounted = true
  resetCheckTimeNow()
  loadAll()
})
onShow(() => { if (mounted) loadAll() })
</script>

<template>
  <view class="sc-page">
    <view class="sc-head" :style="{ paddingTop: headPad + 'px', paddingRight: (capRight > 0 ? capRight : 16) + 'px' }">
      <view class="sc-head-l">
        <view class="sc-back" @click="goBack">‹</view>
        <view class="sc-title-wrap">
          <text class="sc-title">库存盘点 (PD)</text>
          <text class="sc-sub">待审盘点单未审核/取消前自动拦截交班日结</text>
        </view>
      </view>
    </view>

    <view class="sc-tabs">
      <view class="sc-tab" :class="activeTab === 'entry' ? 'sc-tab-on' : ''" @click="activeTab = 'entry'">录入实盘</view>
      <view class="sc-tab" :class="activeTab === 'docs' ? 'sc-tab-on' : ''" @click="activeTab = 'docs'">盘点单 ({{ docs.length }})</view>
      <view class="sc-tab" :class="activeTab === 'variance' ? 'sc-tab-on' : ''" @click="activeTab = 'variance'">盈亏分析</view>
    </view>

    <!-- #13a Tab 1：左分类右商品录入实盘 + 单据时间 -->
    <template v-if="activeTab === 'entry'">
      <view class="sc-entry-top">
        <view class="sc-tool-row">
          <input class="sc-search" :value="entrySearch" placeholder="搜酒水名…" placeholder-style="color:#5B6172" @input="entrySearch = val($event)" />
          <view class="sc-fill-btn" @click="fillBookQtyForCategory">抄账面</view>
        </view>
        <view class="sc-tool-row">
          <text class="sc-meta" style="flex-shrink:0;">单据时间</text>
          <picker mode="date" :value="checkDocDate" @change="checkDocDate = val($event)" style="flex:1.1;">
            <view class="sc-dt-pill sc-mono">{{ checkDocDate || '日期' }} ▾</view>
          </picker>
          <picker mode="time" :value="checkDocHm" @change="checkDocHm = val($event)" style="flex:0.8;">
            <view class="sc-dt-pill sc-mono">{{ checkDocHm || '00:00' }} ▾</view>
          </picker>
        </view>
      </view>

      <view class="sc-split">
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="sc-cat-col" style="height:100%;">
          <view class="sc-cat-list">
            <view class="sc-cat-item" :class="activeCatId === 0 ? 'sc-cat-item-on' : ''" @click="activeCatId = 0">
              <text class="sc-cat-name">全部</text>
              <text class="sc-cat-cnt sc-mono">{{ filledCount }}/{{ stockItems.length }}</text>
            </view>
            <view
              v-for="c in entryCats"
              :key="c.id"
              class="sc-cat-item"
              :class="activeCatId === c.id ? 'sc-cat-item-on' : ''"
              @click="activeCatId = c.id"
            >
              <text class="sc-cat-name">{{ c.name }}</text>
              <text class="sc-cat-cnt sc-mono">{{ c.filled }}/{{ c.count }}</text>
            </view>
          </view>
        </scroll-view>

        <scroll-view scroll-y enhanced :show-scrollbar="false" class="sc-prod-col" style="height:100%;">
          <view class="sc-list">
            <view v-if="loading && !stockItems.length" class="sc-empty">加载盘点酒单中…</view>
            <view v-else-if="!visibleItems.length" class="sc-empty">当前分类下暂无管库存酒水</view>
            <view v-for="it in visibleItems" :key="it.productId" class="sc-entry-card">
              <view class="sc-entry-l">
                <text class="sc-name">{{ it.productName }}</text>
                <text class="sc-meta sc-mono">账面 {{ it.qty }} {{ it.unitName }}</text>
              </view>
              <view class="sc-entry-r">
                <input
                  class="sc-num-inp sc-mono"
                  type="number"
                  :value="actualMap[it.productId] || ''"
                  placeholder="实盘"
                  placeholder-style="color:#5B6172"
                  @input="setActual(it.productId, val($event))"
                />
                <text class="sc-unit">{{ it.unitName }}</text>
              </view>
            </view>
            <view class="sc-remark-wrap">
              <input class="sc-remark-inp" :value="checkRemark" placeholder="盘点备注（选填，如：周五大班抽盘）" placeholder-style="color:#5B6172" @input="checkRemark = val($event)" />
            </view>
          </view>
        </scroll-view>
      </view>

      <view class="sc-foot">
        <view v-if="canApproveStock" class="sc-foot-row">
          <view class="sc-sec-btn" @click="submitCheck(false)">{{ saving ? '提交中…' : '存待审' }}</view>
          <view class="sc-primary-btn sc-foot-main" @click="submitCheck(true)">{{ saving ? '提交中…' : ('提交并审核 (' + filledCount + ')') }}</view>
        </view>
        <view v-else class="sc-primary-btn" @click="submitCheck(false)">{{ saving ? '提交中…' : ('提交待审（已录 ' + filledCount + ' 款）') }}</view>
      </view>
    </template>

    <!-- #13b Tab 2：盘点单据列表（展示单据时间与操作时间） -->
    <scroll-view v-else-if="activeTab === 'docs'" scroll-y enhanced :show-scrollbar="false" class="sc-scroll" style="height:0;min-height:0;">
      <view class="sc-list">
        <view v-if="!docs.length" class="sc-empty">暂无盘点单记录</view>
        <view v-for="d in docs" :key="d.id" class="sc-doc-card">
          <view class="sc-row-bt">
            <text class="sc-name sc-mono">{{ d.docNo }}</text>
            <text class="sc-st" :class="d.status === 1 ? 'sc-st-ok' : d.status === 0 ? 'sc-st-wait' : 'sc-st-off'">{{ d.status === 1 ? '已审核' : d.status === 0 ? '待审核' : '已取消' }}</text>
          </view>
          <text class="sc-meta">盘点人 {{ d.createdByName }}{{ d.remark ? (' · ' + d.remark) : '' }}</text>
          <text class="sc-meta sc-mono">单据时间 {{ fmtTime(d.docTime || d.createTime) }} · 操作时间 {{ fmtTime(d.createTime) }}{{ d.auditedAt ? (' · 审核 ' + fmtTime(d.auditedAt)) : '' }}</text>
          <view class="sc-items">
            <view v-for="it in d.items" :key="it.id" class="sc-row-bt">
              <text class="sc-item-n">{{ it.productName }}</text>
              <text class="sc-meta sc-mono">实盘 {{ it.baseQty }}{{ it.unitName }}{{ it.diffQty != null ? (' · 差 ' + (it.diffQty >= 0 ? '+' + it.diffQty : it.diffQty)) : '' }}</text>
            </view>
          </view>
          <view class="sc-acts">
            <view v-if="d.status === 0" class="sc-btn-ghost" @click="onCancel(d)">取消盘点</view>
            <view v-if="d.status === 0 && canApproveStock" class="sc-btn-red" @click="onApprove(d)">审核校准</view>
            <view v-if="d.status === 1 && canApproveStock" class="sc-btn-ghost" @click="onUnapprove(d)">撤销审核</view>
          </view>
        </view>
      </view>
    </scroll-view>

    <!-- #13d Tab 3：盈亏分析（支持盘亏/盘盈切换 + 左侧商品分类筛选） -->
    <template v-else>
      <view class="sc-var-bar">
        <view class="sc-vchip" :class="varianceType === 'all' ? 'sc-vchip-on' : ''" data-qa="variance-type-all" @click="setVarianceType('all')">全部盈亏</view>
        <view class="sc-vchip" :class="varianceType === 'loss' ? 'sc-vchip-loss' : ''" data-qa="variance-type-loss" @click="setVarianceType('loss')">只看盘亏</view>
        <view class="sc-vchip" :class="varianceType === 'gain' ? 'sc-vchip-gain' : ''" data-qa="variance-type-gain" @click="setVarianceType('gain')">只看盘盈</view>
      </view>

      <view class="sc-split">
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="sc-cat-col" style="height:100%;">
          <view class="sc-cat-list">
            <view class="sc-cat-item" :class="varianceCatId === 0 ? 'sc-cat-item-on' : ''" @click="setVarianceCat(0)">
              <text class="sc-cat-name">全部分类</text>
            </view>
            <view
              v-for="c in cats"
              :key="'vc-' + c.id"
              class="sc-cat-item"
              :class="varianceCatId === c.id ? 'sc-cat-item-on' : ''"
              @click="setVarianceCat(c.id)"
            >
              <text class="sc-cat-name">{{ c.name }}</text>
            </view>
          </view>
        </scroll-view>

        <scroll-view scroll-y enhanced :show-scrollbar="false" class="sc-prod-col" style="height:100%;">
          <view class="sc-list">
            <view v-if="variance" class="sc-kpi-row">
              <view class="sc-kpi">
                <text class="sc-kpi-n sc-mono" style="color:#8CE0B0;">+{{ variance.totalGainQty }}</text>
                <text class="sc-kpi-l">盘盈数</text>
              </view>
              <view class="sc-kpi">
                <text class="sc-kpi-n sc-mono" style="color:#FF7B93;">-{{ variance.totalLossQty }}</text>
                <text class="sc-kpi-l">盘亏数</text>
              </view>
              <view v-if="canSeeCost" class="sc-kpi">
                <text class="sc-kpi-n sc-mono">{{ variance.netCostDiffFen >= 0 ? '+¥' + yuan(variance.netCostDiffFen) : '-¥' + yuan(Math.abs(variance.netCostDiffFen)) }}</text>
                <text class="sc-kpi-l">成本盈亏</text>
              </view>
            </view>
            <view v-if="varianceLoading" class="sc-empty">筛选分析中…</view>
            <view v-else-if="!variance || !variance.rows.length" class="sc-empty">当前筛选条件下暂无盘点盈亏记录</view>
            <view v-for="(r, idx) in (variance ? variance.rows : [])" :key="idx" class="sc-var-card">
              <view class="sc-row-bt">
                <text class="sc-name">{{ r.productName }}</text>
                <text class="sc-var-diff sc-mono" :style="r.diffQty > 0 ? 'color:#8CE0B0;' : r.diffQty < 0 ? 'color:#FF7B93;' : 'color:#8E93A4;'">{{ r.diffQty > 0 ? ('盘盈 +' + r.diffQty) : r.diffQty < 0 ? ('盘亏 ' + r.diffQty) : '账实相符' }}</text>
              </view>
              <view class="sc-row-bt">
                <text class="sc-meta sc-mono">账面 {{ r.bookQty }} → 实盘 {{ r.actualQty }} {{ r.unitName }}</text>
                <text v-if="canSeeCost" class="sc-meta sc-mono">成本差 {{ r.costDiffFen >= 0 ? '+¥' + yuan(r.costDiffFen) : '-¥' + yuan(Math.abs(r.costDiffFen)) }}</text>
              </view>
              <text class="sc-meta sc-mono">{{ r.categoryName ? (r.categoryName + ' · ') : '' }}{{ r.docNo }} · {{ r.bizDate }}</text>
            </view>
          </view>
        </scroll-view>
      </view>
    </template>
  </view>
</template>

<style scoped>
.sc-page { display: flex; flex-direction: column; width: 100%; height: 100vh; background: #060609; color: #F3F4F8; overflow: hidden; }
.sc-head { display: flex; align-items: center; padding: 14px 16px 10px; border-bottom: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.sc-head-l { display: flex; align-items: center; gap: 10px; }
.sc-back { width: 32px; height: 32px; border-radius: 999px; background: #14151D; border: 1px solid rgba(255,255,255,0.1); display: flex; align-items: center; justify-content: center; font-size: 18px; color: #CFD6E6; }
.sc-title-wrap { display: flex; flex-direction: column; }
.sc-title { font-size: 15px; font-weight: 600; color: #F3F4F8; }
.sc-sub { font-size: 10px; color: #8E93A4; margin-top: 1px; }
.sc-tabs { display: flex; gap: 8px; padding: 10px 14px 6px; flex-shrink: 0; }
.sc-tab { flex: 1; text-align: center; padding: 8px 0; border-radius: 10px; background: #0F0F14; border: 1px solid rgba(255,255,255,0.07); font-size: 12px; color: #8E93A4; }
.sc-tab-on { background: rgba(207,214,230,0.14); border-color: rgba(207,214,230,0.38); color: #F3F4F8; font-weight: 600; }
.sc-entry-top { padding: 4px 14px 8px; display: flex; flex-direction: column; gap: 6px; border-bottom: 1px solid rgba(255,255,255,0.06); flex-shrink: 0; }
.sc-tool-row { display: flex; align-items: center; gap: 8px; }
.sc-search { flex: 1; min-width: 0; height: 32px; border-radius: 9px; background: #14151D; border: 1px solid rgba(255,255,255,0.08); padding: 0 10px; font-size: 12px; color: #F3F4F8; }
.sc-fill-btn { padding: 0 11px; height: 32px; border-radius: 9px; font-size: 11px; color: #CFD6E6; background: #181A24; border: 1px solid rgba(255,255,255,0.12); display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.sc-dt-pill { height: 30px; border-radius: 8px; background: #14151D; border: 1px solid rgba(255,255,255,0.09); padding: 0 9px; font-size: 11px; color: #E5E8F0; display: flex; align-items: center; justify-content: center; }
.sc-var-bar { display: flex; gap: 6px; padding: 4px 14px 8px; border-bottom: 1px solid rgba(255,255,255,0.06); flex-shrink: 0; }
.sc-vchip { flex: 1; height: 32px; border-radius: 9px; background: #12131B; border: 1px solid rgba(255,255,255,0.08); font-size: 11.5px; color: #8E93A4; display: flex; align-items: center; justify-content: center; }
.sc-vchip-on { background: rgba(207,214,230,0.16); border-color: rgba(207,214,230,0.4); color: #F3F4F8; font-weight: 600; }
.sc-vchip-loss { background: rgba(196,37,61,0.18); border-color: rgba(196,37,61,0.55); color: #FF8DA3; font-weight: 600; }
.sc-vchip-gain { background: rgba(140,224,176,0.14); border-color: rgba(140,224,176,0.45); color: #8CE0B0; font-weight: 600; }
.sc-split { flex: 1; display: flex; height: 0; min-height: 0; overflow: hidden; }
.sc-cat-col { width: 78px; flex-shrink: 0; background: #0B0B10; border-right: 1px solid rgba(255,255,255,0.07); }
.sc-cat-list { padding: 8px 6px 24px; display: flex; flex-direction: column; gap: 4px; }
.sc-cat-item { padding: 8px 5px; border-radius: 10px; display: flex; flex-direction: column; align-items: center; gap: 2px; color: #8E93A4; }
.sc-cat-item-on { background: rgba(207,214,230,0.15); color: #F3F4F8; font-weight: 600; border: 1px solid rgba(207,214,230,0.28); }
.sc-cat-name { font-size: 11px; text-align: center; word-break: break-all; line-height: 1.25; }
.sc-cat-cnt { font-size: 9px; color: #6E7487; }
.sc-cat-item-on .sc-cat-cnt { color: #CFD6E6; }
.sc-prod-col { flex: 1; min-width: 0; }
.sc-scroll { flex: 1; width: 100%; }
.sc-list { padding: 8px 10px max(24px, calc(16px + env(safe-area-inset-bottom))); display: flex; flex-direction: column; gap: 8px; }
.sc-empty { padding: 48px 0; text-align: center; font-size: 12px; color: #6E7487; }
.sc-entry-card { background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); border-radius: 12px; padding: 9px 10px; display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.sc-entry-l { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 3px; }
.sc-entry-r { display: flex; align-items: center; gap: 5px; flex-shrink: 0; }
.sc-num-inp { width: 66px; height: 32px; border-radius: 8px; background: #161822; border: 1px solid rgba(255,255,255,0.12); text-align: center; font-size: 13px; color: #F3F4F8; }
.sc-unit { font-size: 10.5px; color: #8E93A4; }
.sc-remark-wrap { padding-top: 4px; }
.sc-remark-inp { height: 36px; border-radius: 10px; background: #0F0F14; border: 1px solid rgba(255,255,255,0.09); padding: 0 10px; font-size: 12px; color: #F3F4F8; }
.sc-foot { padding: 10px 14px max(16px, env(safe-area-inset-bottom)); background: #0B0B10; border-top: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.sc-foot-row { display: flex; align-items: center; gap: 10px; }
.sc-sec-btn { flex: 1; height: 42px; border-radius: 999px; background: #181A24; border: 1px solid rgba(255,255,255,0.14); color: #CFD6E6; font-size: 13px; font-weight: 600; display: flex; align-items: center; justify-content: center; }
.sc-foot-main { flex: 1.5; }
.sc-primary-btn { height: 42px; border-radius: 999px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #fff; font-size: 13.5px; font-weight: 600; display: flex; align-items: center; justify-content: center; }
.sc-doc-card, .sc-var-card { background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); border-radius: 13px; padding: 11px; display: flex; flex-direction: column; gap: 5px; }
.sc-row-bt { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.sc-name { font-size: 13px; font-weight: 600; color: #F3F4F8; }
.sc-item-n { font-size: 12px; color: #E5E8F0; }
.sc-meta { font-size: 10.5px; color: #8E93A4; }
.sc-st { font-size: 10.5px; padding: 2px 8px; border-radius: 999px; }
.sc-st-ok { background: rgba(140,224,176,0.15); color: #8CE0B0; }
.sc-st-wait { background: rgba(196,37,61,0.18); color: #E06478; }
.sc-st-off { background: rgba(255,255,255,0.07); color: #7C8296; }
.sc-items { border-top: 1px solid rgba(255,255,255,0.05); padding-top: 6px; display: flex; flex-direction: column; gap: 4px; }
.sc-acts { display: flex; justify-content: flex-end; gap: 8px; padding-top: 4px; }
.sc-btn-ghost { padding: 5px 12px; border-radius: 999px; background: #181A24; border: 1px solid rgba(255,255,255,0.12); color: #CFD6E6; font-size: 11px; }
.sc-btn-red { padding: 5px 12px; border-radius: 999px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #fff; font-size: 11px; font-weight: 600; }
.sc-kpi-row { display: flex; gap: 6px; margin-bottom: 2px; }
.sc-kpi { flex: 1; background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); border-radius: 11px; padding: 8px 4px; display: flex; flex-direction: column; align-items: center; gap: 2px; }
.sc-kpi-n { font-size: 13.5px; font-weight: 600; color: #F3F4F8; }
.sc-kpi-l { font-size: 9.5px; color: #8E93A4; }
.sc-var-diff { font-size: 12px; font-weight: 600; flex-shrink: 0; }
.sc-mono { font-variant-numeric: tabular-nums; }
</style>
