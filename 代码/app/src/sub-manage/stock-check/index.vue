<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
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
const cats = ref<{ id: number; name: string }[]>([])
const activeCatId = ref<number>(0)
const stockItems = ref<StockItemRow[]>([])
const actualMap = reactive<Record<number, string>>({})
const checkRemark = ref('')
const docs = ref<StockDocRow[]>([])
const variance = ref<CheckVarianceReport | null>(null)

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

const visibleItems = computed(() =>
  stockItems.value.filter((x) => activeCatId.value === 0 || x.categoryId === activeCatId.value),
)
const filledCount = computed(() =>
  Object.keys(actualMap).filter((k) => actualMap[Number(k)] !== undefined && String(actualMap[Number(k)]).trim() !== '').length,
)

function toast(title: string) { uni.showToast({ title, icon: 'none', duration: 2000 }) }
function goBack() { uni.navigateBack() }
function val(e: any) { return String((e && e.detail && e.detail.value) || '') }
function yuan(fen: number) { return (Math.round(Number(fen || 0)) / 100).toFixed(2) }
function fmtTime(s?: string | null) { return s ? String(s).replace('T', ' ').slice(5, 16) : '' }

async function loadAll() {
  loading.value = true
  try {
    const [ov, cs, pg, vr] = await Promise.all([
      getStockOverview(),
      getSimpleCategories(),
      pageStockDocs({ docType: 'PD', pageNo: 1, pageSize: 40 }),
      getCheckVariance(),
    ])
    canApproveStock.value = !!(ov && ov.canApproveStock)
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
  saving.value = true
  try {
    const res = await createStockDoc({
      docType: 'PD',
      remark: checkRemark.value.trim() || undefined,
      requestId: 'pd_' + Date.now() + '_' + Math.random().toString(36).slice(2, 7),
      approveImmediately: approveNow,
      items: payloadItems,
    })
    Object.keys(actualMap).forEach((k) => { delete actualMap[Number(k)] })
    checkRemark.value = ''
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
onMounted(() => { mounted = true; loadAll() })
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

    <!-- Tab 1：按分类录入实盘 -->
    <template v-if="activeTab === 'entry'">
      <view class="sc-tool">
        <scroll-view scroll-x enhanced :show-scrollbar="false" class="sc-cat-bar">
          <view class="sc-cat-row">
            <view class="sc-cat" :class="activeCatId === 0 ? 'sc-cat-on' : ''" @click="activeCatId = 0">全部</view>
            <view v-for="c in cats" :key="c.id" class="sc-cat" :class="activeCatId === c.id ? 'sc-cat-on' : ''" @click="activeCatId = c.id">{{ c.name }}</view>
          </view>
        </scroll-view>
        <view class="sc-fill-btn" @click="fillBookQtyForCategory">抄账面</view>
      </view>
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="sc-scroll" style="height:0;min-height:0;">
        <view class="sc-list">
          <view v-if="loading && !stockItems.length" class="sc-empty">加载盘点酒单中…</view>
          <view v-else-if="!visibleItems.length" class="sc-empty">当前分类下暂无管库存酒水</view>
          <view v-for="it in visibleItems" :key="it.productId" class="sc-entry-card">
            <view class="sc-entry-l">
              <text class="sc-name">{{ it.productName }}</text>
              <text class="sc-meta sc-mono">账面 {{ it.qty }} {{ it.unitName }} · {{ it.categoryName }}</text>
            </view>
            <view class="sc-entry-r">
              <input
                class="sc-num-inp sc-mono"
                type="number"
                :value="actualMap[it.productId] || ''"
                placeholder="实盘数"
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
      <view class="sc-foot">
        <view v-if="canApproveStock" class="sc-foot-row">
          <view class="sc-sec-btn" @click="submitCheck(false)">{{ saving ? '提交中…' : '存待审' }}</view>
          <view class="sc-primary-btn sc-foot-main" @click="submitCheck(true)">{{ saving ? '提交中…' : ('提交并审核 (' + filledCount + ')') }}</view>
        </view>
        <view v-else class="sc-primary-btn" @click="submitCheck(false)">{{ saving ? '提交中…' : ('提交待审（已录 ' + filledCount + ' 款）') }}</view>
      </view>
    </template>

    <!-- Tab 2：盘点单据列表 -->
    <scroll-view v-else-if="activeTab === 'docs'" scroll-y enhanced :show-scrollbar="false" class="sc-scroll" style="height:0;min-height:0;">
      <view class="sc-list">
        <view v-if="!docs.length" class="sc-empty">暂无盘点单记录</view>
        <view v-for="d in docs" :key="d.id" class="sc-doc-card">
          <view class="sc-row-bt">
            <text class="sc-name sc-mono">{{ d.docNo }}</text>
            <text class="sc-st" :class="d.status === 1 ? 'sc-st-ok' : d.status === 0 ? 'sc-st-wait' : 'sc-st-off'">{{ d.status === 1 ? '已审核' : d.status === 0 ? '待审核' : '已取消' }}</text>
          </view>
          <text class="sc-meta">盘点人 {{ d.createdByName }} · {{ fmtTime(d.createTime) }}{{ d.remark ? (' · ' + d.remark) : '' }}</text>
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

    <!-- Tab 3：盘亏盘盈自动分析查询表 -->
    <scroll-view v-else scroll-y enhanced :show-scrollbar="false" class="sc-scroll" style="height:0;min-height:0;">
      <view class="sc-list">
        <view v-if="variance" class="sc-kpi-row">
          <view class="sc-kpi">
            <text class="sc-kpi-n sc-mono" style="color:#8CE0B0;">+{{ variance.totalGainQty }}</text>
            <text class="sc-kpi-l">累计盘盈数</text>
          </view>
          <view class="sc-kpi">
            <text class="sc-kpi-n sc-mono" style="color:#FF7B93;">-{{ variance.totalLossQty }}</text>
            <text class="sc-kpi-l">累计盘亏数</text>
          </view>
          <view class="sc-kpi">
            <text class="sc-kpi-n sc-mono">{{ variance.netCostDiffFen >= 0 ? '+¥' + yuan(variance.netCostDiffFen) : '-¥' + yuan(Math.abs(variance.netCostDiffFen)) }}</text>
            <text class="sc-kpi-l">成本盈亏差额</text>
          </view>
        </view>
        <view v-if="!variance || !variance.rows.length" class="sc-empty">暂无已审核盘点盈亏数据</view>
        <view v-for="(r, idx) in (variance ? variance.rows : [])" :key="idx" class="sc-var-card">
          <view class="sc-row-bt">
            <text class="sc-name">{{ r.productName }}</text>
            <text class="sc-var-diff sc-mono" :style="r.diffQty > 0 ? 'color:#8CE0B0;' : r.diffQty < 0 ? 'color:#FF7B93;' : 'color:#8E93A4;'">{{ r.diffQty > 0 ? ('盘盈 +' + r.diffQty) : r.diffQty < 0 ? ('盘亏 ' + r.diffQty) : '账实相符' }}</text>
          </view>
          <view class="sc-row-bt">
            <text class="sc-meta sc-mono">账面 {{ r.bookQty }} → 实盘 {{ r.actualQty }} {{ r.unitName }}</text>
            <text class="sc-meta sc-mono">成本差 {{ r.costDiffFen >= 0 ? '+¥' + yuan(r.costDiffFen) : '-¥' + yuan(Math.abs(r.costDiffFen)) }}</text>
          </view>
          <text class="sc-meta sc-mono">{{ r.docNo }} · {{ r.bizDate }}</text>
        </view>
      </view>
    </scroll-view>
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
.sc-tool { display: flex; align-items: center; gap: 8px; padding: 4px 14px 8px; flex-shrink: 0; }
.sc-cat-bar { flex: 1; min-width: 0; white-space: nowrap; }
.sc-cat-row { display: inline-flex; gap: 6px; }
.sc-cat { padding: 5px 10px; border-radius: 999px; font-size: 11px; color: #8E93A4; background: #12131B; border: 1px solid rgba(255,255,255,0.07); }
.sc-cat-on { color: #060609; background: #CFD6E6; font-weight: 600; }
.sc-fill-btn { padding: 5px 10px; border-radius: 999px; font-size: 11px; color: #CFD6E6; background: #181A24; border: 1px solid rgba(255,255,255,0.12); flex-shrink: 0; }
.sc-scroll { flex: 1; width: 100%; }
.sc-list { padding: 4px 14px max(24px, calc(16px + env(safe-area-inset-bottom))); display: flex; flex-direction: column; gap: 8px; }
.sc-empty { padding: 48px 0; text-align: center; font-size: 12px; color: #6E7487; }
.sc-entry-card { background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); border-radius: 13px; padding: 10px 12px; display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.sc-entry-l { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 3px; }
.sc-entry-r { display: flex; align-items: center; gap: 6px; flex-shrink: 0; }
.sc-num-inp { width: 76px; height: 34px; border-radius: 9px; background: #161822; border: 1px solid rgba(255,255,255,0.12); text-align: center; font-size: 13px; color: #F3F4F8; }
.sc-unit { font-size: 11px; color: #8E93A4; }
.sc-remark-wrap { padding-top: 6px; }
.sc-remark-inp { height: 38px; border-radius: 10px; background: #0F0F14; border: 1px solid rgba(255,255,255,0.09); padding: 0 12px; font-size: 12px; color: #F3F4F8; }
.sc-foot { padding: 10px 14px max(16px, env(safe-area-inset-bottom)); background: #0B0B10; border-top: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.sc-foot-row { display: flex; align-items: center; gap: 10px; }
.sc-sec-btn { flex: 1; height: 42px; border-radius: 999px; background: #181A24; border: 1px solid rgba(255,255,255,0.14); color: #CFD6E6; font-size: 13px; font-weight: 600; display: flex; align-items: center; justify-content: center; }
.sc-foot-main { flex: 1.5; }
.sc-primary-btn { height: 42px; border-radius: 999px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #fff; font-size: 13.5px; font-weight: 600; display: flex; align-items: center; justify-content: center; }
.sc-doc-card, .sc-var-card { background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); border-radius: 14px; padding: 12px; display: flex; flex-direction: column; gap: 6px; }
.sc-row-bt { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.sc-name { font-size: 13.5px; font-weight: 600; color: #F3F4F8; }
.sc-item-n { font-size: 12px; color: #E5E8F0; }
.sc-meta { font-size: 10.5px; color: #8E93A4; }
.sc-st { font-size: 10.5px; padding: 2px 8px; border-radius: 999px; }
.sc-st-ok { background: rgba(140,224,176,0.15); color: #8CE0B0; }
.sc-st-wait { background: rgba(255,184,107,0.16); color: #FFB86B; }
.sc-st-off { background: rgba(255,255,255,0.07); color: #7C8296; }
.sc-items { border-top: 1px solid rgba(255,255,255,0.05); padding-top: 6px; display: flex; flex-direction: column; gap: 4px; }
.sc-acts { display: flex; justify-content: flex-end; gap: 8px; padding-top: 4px; }
.sc-btn-ghost { padding: 5px 12px; border-radius: 999px; background: #181A24; border: 1px solid rgba(255,255,255,0.12); color: #CFD6E6; font-size: 11px; }
.sc-btn-red { padding: 5px 12px; border-radius: 999px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #fff; font-size: 11px; font-weight: 600; }
.sc-kpi-row { display: flex; gap: 8px; margin-bottom: 4px; }
.sc-kpi { flex: 1; background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); border-radius: 12px; padding: 10px 6px; display: flex; flex-direction: column; align-items: center; gap: 2px; }
.sc-kpi-n { font-size: 14px; font-weight: 600; color: #F3F4F8; }
.sc-kpi-l { font-size: 10px; color: #8E93A4; }
.sc-var-diff { font-size: 12.5px; font-weight: 600; }
.sc-mono { font-variant-numeric: tabular-nums; }
</style>
