<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import {
  getStockOverview,
  getSuppliers,
  saveSupplier,
  pageStockDocs,
  createStockDoc,
  approveStockDoc,
  unapproveStockDoc,
  cancelStockDoc,
  type StockItemRow,
  type StockDocRow,
  type SupplierRow,
} from '../api/stock'

const dir = ref<'in' | 'out'>('in')
const loading = ref(false)
const saving = ref(false)
const canApproveStock = ref(false)
const statusFilter = ref<number | null>(null)
const docs = ref<StockDocRow[]>([])
const stockItems = ref<StockItemRow[]>([])
const suppliers = ref<SupplierRow[]>([])

const IN_TYPES = [
  { code: 'CG', label: '采购入库 (CG)' },
  { code: 'TL', label: '退领入库 (TL)' },
  { code: 'BY', label: '报溢入库 (BY)' },
]
const OUT_TYPES = [
  { code: 'TH', label: '退货出库 (TH)' },
  { code: 'BS', label: '报损出库 (BS)' },
  { code: 'LY', label: '领用出库 (LY)' },
]
const typeOptions = computed(() => (dir.value === 'in' ? IN_TYPES : OUT_TYPES))

interface DraftLine {
  productId: number
  productName: string
  skuId?: number
  unitName: string
  unitRatio: number
  units: { skuId?: number; name: string; unitRatio: number }[]
  qtyStr: string
  unitPriceYuan: string
  totalPriceYuan: string
  priceMode: 'unit' | 'total'
}

const createOpen = ref(false)
const prodSearch = ref('')
const draft = reactive({
  docType: 'CG',
  supplierId: 0,
  remark: '',
  lines: [] as DraftLine[],
})
const supModalOpen = ref(false)
const supName = ref('')
const supPhone = ref('')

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

const pickerItems = computed(() => {
  const q = prodSearch.value.trim().toLowerCase()
  return stockItems.value.filter((x) => !q || x.productName.toLowerCase().includes(q))
})

const draftTotalYuan = computed(() => {
  const fen = draft.lines.reduce((s, ln) => s + Math.round((Number(ln.totalPriceYuan) || 0) * 100), 0)
  return (fen / 100).toFixed(2)
})

function toast(title: string) { uni.showToast({ title, icon: 'none', duration: 2000 }) }
function goBack() { uni.navigateBack() }
function val(e: any) { return String((e && e.detail && e.detail.value) || '') }
function yuan(fen: number) { return (Math.round(Number(fen || 0)) / 100).toFixed(2) }
function fmtTime(s?: string | null) { return s ? String(s).replace('T', ' ').slice(5, 16) : '' }

async function loadAll() {
  loading.value = true
  try {
    const dirNum = dir.value === 'in' ? 1 : -1
    const [ov, pg, sups] = await Promise.all([
      getStockOverview(),
      pageStockDocs({ direction: dirNum, status: statusFilter.value != null ? statusFilter.value : undefined, pageNo: 1, pageSize: 40 }),
      getSuppliers(),
    ])
    canApproveStock.value = !!(ov && ov.canApproveStock)
    stockItems.value = (ov && ov.items) || []
    docs.value = (pg && pg.list) || []
    suppliers.value = sups || []
  } catch (e: any) {
    toast((e && e.message) || '加载单据失败')
  } finally {
    loading.value = false
  }
}

function setStatusFilter(st: number | null) {
  statusFilter.value = st
  loadAll()
}

function openCreate() {
  draft.docType = dir.value === 'in' ? 'CG' : 'TH'
  draft.supplierId = 0
  draft.remark = ''
  draft.lines = []
  prodSearch.value = ''
  createOpen.value = true
}

function addProductLine(p: StockItemRow) {
  const defU = (p.units && p.units[0]) || { name: p.unitName, unitRatio: 1 }
  const defCost = p.avgCostFen > 0 ? (p.avgCostFen * defU.unitRatio / 100).toFixed(2) : ''
  draft.lines.push({
    productId: p.productId,
    productName: p.productName,
    skuId: defU.skuId,
    unitName: defU.name,
    unitRatio: defU.unitRatio,
    units: p.units && p.units.length ? p.units : [{ name: p.unitName, unitRatio: 1 }],
    qtyStr: '1',
    unitPriceYuan: defCost,
    totalPriceYuan: defCost,
    priceMode: 'unit',
  })
}

function removeLine(idx: number) {
  draft.lines.splice(idx, 1)
}

function cycleLineUnit(ln: DraftLine) {
  if (!ln.units || ln.units.length <= 1) return
  const oldRatio = Math.max(1, Number(ln.unitRatio) || 1)
  const curIdx = ln.units.findIndex((u) => u.name === ln.unitName && u.unitRatio === ln.unitRatio)
  const next = ln.units[(curIdx + 1) % ln.units.length]
  const nextRatio = Math.max(1, Number(next.unitRatio) || 1)
  ln.skuId = next.skuId
  ln.unitName = next.name
  ln.unitRatio = nextRatio
  const curUp = Number(ln.unitPriceYuan)
  if (Number.isFinite(curUp) && curUp > 0) {
    const scaled = (curUp * nextRatio) / oldRatio
    ln.unitPriceYuan = scaled.toFixed(2)
    const q = Number(ln.qtyStr)
    if (Number.isFinite(q) && q > 0) ln.totalPriceYuan = (q * scaled).toFixed(2)
    ln.priceMode = 'unit'
  }
}

function onLineQtyInput(ln: DraftLine, raw: string) {
  ln.qtyStr = raw
  const q = Number(raw)
  if (!(q > 0)) return
  if (ln.priceMode === 'total') {
    const tot = Number(ln.totalPriceYuan)
    if (tot >= 0 && ln.totalPriceYuan.trim() !== '') ln.unitPriceYuan = (tot / q).toFixed(2)
  } else {
    const up = Number(ln.unitPriceYuan)
    if (up > 0) ln.totalPriceYuan = (q * up).toFixed(2)
  }
}

function onLineUnitPriceInput(ln: DraftLine, raw: string) {
  ln.unitPriceYuan = raw
  ln.priceMode = 'unit'
  const q = Number(ln.qtyStr)
  const up = Number(raw)
  if (q > 0 && up >= 0) ln.totalPriceYuan = (q * up).toFixed(2)
}

function onLineTotalPriceInput(ln: DraftLine, raw: string) {
  ln.totalPriceYuan = raw
  ln.priceMode = 'total'
  const q = Number(ln.qtyStr)
  const tot = Number(raw)
  if (q > 0 && tot >= 0) ln.unitPriceYuan = (tot / q).toFixed(2)
}

function pickSupplier(e: any) {
  const idx = Number((e && e.detail && e.detail.value) || 0)
  if (idx === 0) draft.supplierId = 0
  else if (suppliers.value[idx - 1]) draft.supplierId = suppliers.value[idx - 1].id
}

const supplierPickerNames = computed(() => ['不选供应商', ...suppliers.value.map((s) => s.name)])
const supplierPickerIdx = computed(() => {
  if (!draft.supplierId) return 0
  const i = suppliers.value.findIndex((s) => s.id === draft.supplierId)
  return i >= 0 ? i + 1 : 0
})

async function doSubmitDoc(approveNow: boolean) {
  if (saving.value) return
  if (!draft.lines.length) return toast('请至少添加 1 款商品')
  const reqItems: { productId: number; skuId?: number; qty: number; unitPriceFen?: number; totalPriceFen?: number }[] = []
  for (const ln of draft.lines) {
    const q = Math.floor(Number(ln.qtyStr))
    if (!Number.isFinite(q) || q <= 0) return toast(`请填写「${ln.productName}」有效数量`)
    const upFen = Math.max(0, Math.round((Number(ln.unitPriceYuan) || 0) * 100))
    const totFen = Math.max(0, Math.round((Number(ln.totalPriceYuan) || 0) * 100))
    const sendUnitFen = ln.priceMode === 'total' && totFen > 0 ? undefined : (upFen > 0 ? upFen : undefined)
    reqItems.push({
      productId: ln.productId,
      skuId: ln.skuId || undefined,
      qty: q,
      unitPriceFen: sendUnitFen,
      totalPriceFen: totFen > 0 ? totFen : undefined,
    })
  }
  saving.value = true
  try {
    const res = await createStockDoc({
      docType: draft.docType,
      supplierId: draft.supplierId > 0 ? draft.supplierId : undefined,
      remark: draft.remark.trim() || undefined,
      requestId: 'doc_' + Date.now() + '_' + Math.random().toString(36).slice(2, 7),
      approveImmediately: approveNow,
      items: reqItems,
    })
    createOpen.value = false
    toast(res && res.status === 1 ? `已审核入账 ${res.docNo}` : `已存待审单 ${res && res.docNo ? res.docNo : ''}`)
    await loadAll()
  } catch (e: any) {
    toast((e && e.message) || '提交失败')
  } finally {
    saving.value = false
  }
}

function onApprove(d: StockDocRow) {
  if (saving.value) return
  uni.showModal({
    title: '审核单据',
    content: `审核「${d.docNo}」后将立即变动库存余量，确认审核？`,
    confirmText: '立即审核',
    cancelText: '取消',
    success: async (res) => {
      if (!res.confirm || saving.value) return
      saving.value = true
      try {
        await approveStockDoc(d.id)
        toast('已审核生效')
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
    title: '撤销审核',
    content: `反审「${d.docNo}」将反向冲回对应库存并退回待审核态，确认操作？`,
    confirmText: '确认反审',
    cancelText: '取消',
    success: async (res) => {
      if (!res.confirm || saving.value) return
      saving.value = true
      try {
        await unapproveStockDoc(d.id)
        toast('已反审冲回')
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
    title: '作废单据',
    content: `确认作废待审单据「${d.docNo}」？`,
    confirmText: '确认作废',
    cancelText: '取消',
    success: async (res) => {
      if (!res.confirm || saving.value) return
      saving.value = true
      try {
        await cancelStockDoc(d.id)
        toast('已作废')
        await loadAll()
      } catch (e: any) {
        toast((e && e.message) || '作废失败')
      } finally {
        saving.value = false
      }
    },
  })
}

async function onAddSupplier() {
  if (saving.value) return
  const nm = supName.value.trim()
  if (!nm) return toast('请填写供应商名称')
  saving.value = true
  try {
    const id = await saveSupplier({ name: nm, phone: supPhone.value.trim() || undefined })
    supName.value = ''
    supPhone.value = ''
    supModalOpen.value = false
    suppliers.value = await getSuppliers()
    if (id) draft.supplierId = id
    toast('供应商已添加')
  } catch (e: any) {
    toast((e && e.message) || '保存失败')
  } finally {
    saving.value = false
  }
}

function canUnapproveDoc(d: StockDocRow): boolean {
  return d.status === 1 && canApproveStock.value && !d.systemAuto && d.docType !== 'XS' && d.docType !== 'CJ' && d.docType !== 'QJ'
}

let mounted = false
onLoad((opts: any) => {
  if (opts && opts.dir === 'out') dir.value = 'out'
  else dir.value = 'in'
})
onMounted(() => { mounted = true; loadAll() })
onShow(() => { if (mounted) loadAll() })
</script>

<template>
  <view class="sd-page">
    <view class="sd-head" :style="{ paddingTop: headPad + 'px', paddingRight: (capRight > 0 ? capRight : 16) + 'px' }">
      <view class="sd-head-l">
        <view class="sd-back" @click="goBack">‹</view>
        <view class="sd-title-wrap">
          <text class="sd-title">{{ dir === 'in' ? '采购入库' : '商品出库' }}</text>
          <text class="sd-sub">{{ dir === 'in' ? 'CG采购 · TL退领 · BY报溢 · HS回收 · CJ存酒' : 'TH退货 · BS报损 · LY领用 · XS销售 · QJ取酒' }}</text>
        </view>
      </view>
    </view>

    <view class="sd-bar">
      <view class="sd-chips">
        <view class="sd-chip" :class="statusFilter === null ? 'sd-chip-on' : ''" @click="setStatusFilter(null)">全部</view>
        <view class="sd-chip" :class="statusFilter === 0 ? 'sd-chip-on' : ''" @click="setStatusFilter(0)">待审核</view>
        <view class="sd-chip" :class="statusFilter === 1 ? 'sd-chip-on' : ''" @click="setStatusFilter(1)">已审核</view>
        <view class="sd-chip" :class="statusFilter === 2 ? 'sd-chip-on' : ''" @click="setStatusFilter(2)">已作废</view>
      </view>
      <view class="sd-new-btn" @click="openCreate">+ 新建{{ dir === 'in' ? '入库' : '出库' }}</view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="sd-scroll" style="height:0;min-height:0;">
      <view class="sd-list">
        <view v-if="loading && !docs.length" class="sd-empty">加载单据中…</view>
        <view v-else-if="!docs.length" class="sd-empty">暂无单据，点击右上角新建</view>
        <view v-for="d in docs" :key="d.id" class="sd-card">
          <view class="sd-card-top">
            <view class="sd-no-row">
              <text class="sd-type-pill">{{ d.docType }}</text>
              <text class="sd-no sd-mono">{{ d.docNo }}</text>
            </view>
            <text class="sd-st" :class="d.status === 1 ? 'sd-st-ok' : d.status === 0 ? 'sd-st-wait' : 'sd-st-off'">{{ d.status === 1 ? '已审核' : d.status === 0 ? '待审核' : '已作废' }}</text>
          </view>
          <text class="sd-meta">{{ d.docTypeLabel }}{{ d.supplierName ? (' · ' + d.supplierName) : '' }} · 制单 {{ d.createdByName }} · {{ fmtTime(d.createTime) }}</text>
          <view class="sd-items">
            <view v-for="it in d.items" :key="it.id" class="sd-item-row">
              <text class="sd-item-n">{{ it.productName }}</text>
              <text class="sd-item-q sd-mono">{{ it.qty }}{{ it.unitName }}{{ it.unitRatio > 1 ? (' (=' + it.baseQty + '基准)') : '' }}{{ it.totalPriceFen > 0 ? (' · ¥' + yuan(it.totalPriceFen)) : '' }}</text>
            </view>
          </view>
          <view class="sd-card-foot">
            <text class="sd-amt sd-mono">{{ d.totalAmountFen > 0 ? ('合计 ¥' + yuan(d.totalAmountFen)) : (d.remark || '无金额单据') }}</text>
            <view class="sd-acts">
              <view v-if="d.status === 0" class="sd-btn-ghost" @click="onCancel(d)">作废</view>
              <view v-if="d.status === 0 && canApproveStock" class="sd-btn-red" @click="onApprove(d)">审核</view>
              <view v-if="canUnapproveDoc(d)" class="sd-btn-ghost" @click="onUnapprove(d)">反审</view>
            </view>
          </view>
        </view>
      </view>
    </scroll-view>

    <!-- 新建出入库单弹层 -->
    <view v-if="createOpen" class="sd-mask" @click="createOpen = false">
      <view class="sd-sheet" style="height:88vh;" @click.stop>
        <view class="sd-sh-head">
          <text class="sd-sh-title">新建{{ dir === 'in' ? '入库单' : '出库单' }}</text>
          <view class="sd-sh-close" @click="createOpen = false">关闭</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="sd-scroll" style="height:0;min-height:0;">
          <view class="sd-sh-body">
            <view class="sd-field">
              <text class="sd-lbl">单据类型（严格区分前缀）</text>
              <view class="sd-chips">
                <view v-for="t in typeOptions" :key="t.code" class="sd-chip" :class="draft.docType === t.code ? 'sd-chip-on' : ''" @click="draft.docType = t.code">{{ t.label }}</view>
              </view>
            </view>

            <view v-if="draft.docType === 'CG' || draft.docType === 'TH'" class="sd-field">
              <view class="sd-row-bt">
                <text class="sd-lbl">供应商（选填）</text>
                <text class="sd-link" @click="supModalOpen = true">+ 新增供应商</text>
              </view>
              <picker :range="supplierPickerNames" :value="supplierPickerIdx" @change="pickSupplier">
                <view class="sd-picker">{{ supplierPickerNames[supplierPickerIdx] }}</view>
              </picker>
            </view>

            <view class="sd-field">
              <text class="sd-lbl">已选商品明细（共 {{ draft.lines.length }} 款 · 合计 ¥{{ draftTotalYuan }}）</text>
              <view v-for="(ln, idx) in draft.lines" :key="idx + '-' + ln.productId" class="sd-line-box">
                <view class="sd-row-bt">
                  <text class="sd-item-n">{{ ln.productName }}</text>
                  <view class="sd-acts">
                    <text v-if="ln.units.length > 1" class="sd-unit-tag" @click="cycleLineUnit(ln)">{{ ln.unitName }}(×{{ ln.unitRatio }}) ⇄</text>
                    <text v-else class="sd-unit-tag">{{ ln.unitName }}</text>
                    <text class="sd-del" @click="removeLine(idx)">删</text>
                  </view>
                </view>
                <view class="sd-grid3">
                  <view class="sd-inp-g">
                    <text class="sd-mini-l">数量</text>
                    <input class="sd-inp sd-mono" type="number" :value="ln.qtyStr" @input="onLineQtyInput(ln, val($event))" />
                  </view>
                  <view class="sd-inp-g">
                    <text class="sd-mini-l">单价(元)</text>
                    <input class="sd-inp sd-mono" type="digit" :value="ln.unitPriceYuan" placeholder="0" placeholder-style="color:#5B6172" @input="onLineUnitPriceInput(ln, val($event))" />
                  </view>
                  <view class="sd-inp-g">
                    <text class="sd-mini-l">总价(元)</text>
                    <input class="sd-inp sd-mono" type="digit" :value="ln.totalPriceYuan" placeholder="0" placeholder-style="color:#5B6172" @input="onLineTotalPriceInput(ln, val($event))" />
                  </view>
                </view>
              </view>
            </view>

            <view class="sd-field">
              <text class="sd-lbl">添加管库存酒水（点击加入明细）</text>
              <input class="sd-inp" :value="prodSearch" placeholder="输入酒名快速筛选…" placeholder-style="color:#5B6172" @input="prodSearch = val($event)" />
              <view class="sd-pick-list">
                <view v-for="p in pickerItems" :key="p.productId" class="sd-pick-chip" @click="addProductLine(p)">+ {{ p.productName }} (余{{ p.qty }})</view>
              </view>
            </view>

            <view class="sd-field">
              <text class="sd-lbl">备注（选填）</text>
              <input class="sd-inp" :value="draft.remark" placeholder="如：进货单号 / 破损说明" placeholder-style="color:#5B6172" @input="draft.remark = val($event)" />
            </view>
          </view>
        </scroll-view>
        <view class="sd-foot">
          <view v-if="canApproveStock" class="sd-foot-row">
            <view class="sd-sec-btn" @click="doSubmitDoc(false)">{{ saving ? '提交中…' : '存待审' }}</view>
            <view class="sd-primary-btn sd-foot-main" @click="doSubmitDoc(true)">{{ saving ? '提交中…' : '立即审核' }}</view>
          </view>
          <view v-else class="sd-primary-btn" @click="doSubmitDoc(false)">{{ saving ? '提交中…' : '提交待审' }}</view>
        </view>
      </view>
    </view>

    <!-- 快捷新增供应商 -->
    <view v-if="supModalOpen" class="sd-mask" style="align-items:center;justify-content:center;padding:24px;" @click="supModalOpen = false">
      <view class="sd-sup-box" @click.stop>
        <text class="sd-sh-title">新增供应商</text>
        <input class="sd-inp" :value="supName" placeholder="供应商名称（必填）" placeholder-style="color:#5B6172" @input="supName = val($event)" />
        <input class="sd-inp" :value="supPhone" placeholder="联系电话（选填）" placeholder-style="color:#5B6172" @input="supPhone = val($event)" />
        <view class="sd-acts" style="justify-content:flex-end;">
          <view class="sd-btn-ghost" @click="supModalOpen = false">取消</view>
          <view class="sd-btn-red" @click="onAddSupplier">保存</view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.sd-page { display: flex; flex-direction: column; width: 100%; height: 100vh; background: #060609; color: #F3F4F8; overflow: hidden; }
.sd-head { display: flex; align-items: center; padding: 14px 16px 10px; border-bottom: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.sd-head-l { display: flex; align-items: center; gap: 10px; }
.sd-back { width: 32px; height: 32px; border-radius: 999px; background: #14151D; border: 1px solid rgba(255,255,255,0.1); display: flex; align-items: center; justify-content: center; font-size: 18px; color: #CFD6E6; }
.sd-title-wrap { display: flex; flex-direction: column; }
.sd-title { font-size: 15px; font-weight: 600; color: #F3F4F8; }
.sd-sub { font-size: 10px; color: #8E93A4; margin-top: 1px; }
.sd-bar { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 10px 14px; flex-shrink: 0; }
.sd-chips { display: flex; flex-wrap: wrap; gap: 6px; }
.sd-chip { padding: 5px 10px; border-radius: 999px; font-size: 11px; color: #8E93A4; background: #14151D; border: 1px solid rgba(255,255,255,0.08); }
.sd-chip-on { color: #060609; background: #CFD6E6; font-weight: 600; }
.sd-new-btn { padding: 0 12px; height: 32px; border-radius: 999px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #fff; font-size: 11.5px; font-weight: 600; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.sd-scroll { flex: 1; width: 100%; }
.sd-list { padding: 4px 14px max(24px, calc(16px + env(safe-area-inset-bottom))); display: flex; flex-direction: column; gap: 10px; }
.sd-empty { padding: 48px 0; text-align: center; font-size: 12px; color: #6E7487; }
.sd-card { background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); border-radius: 14px; padding: 12px; display: flex; flex-direction: column; gap: 6px; }
.sd-card-top { display: flex; align-items: center; justify-content: space-between; }
.sd-no-row { display: flex; align-items: center; gap: 6px; }
.sd-type-pill { font-size: 10px; font-weight: 600; padding: 1px 6px; border-radius: 5px; background: rgba(207,214,230,0.14); color: #CFD6E6; }
.sd-no { font-size: 12.5px; font-weight: 600; color: #F3F4F8; }
.sd-st { font-size: 10.5px; padding: 2px 8px; border-radius: 999px; }
.sd-st-ok { background: rgba(140,224,176,0.15); color: #8CE0B0; }
.sd-st-wait { background: rgba(255,184,107,0.16); color: #FFB86B; }
.sd-st-off { background: rgba(255,255,255,0.07); color: #7C8296; }
.sd-meta { font-size: 10.5px; color: #8E93A4; }
.sd-items { border-top: 1px solid rgba(255,255,255,0.05); padding-top: 6px; display: flex; flex-direction: column; gap: 4px; }
.sd-item-row { display: flex; justify-content: space-between; gap: 8px; font-size: 11.5px; }
.sd-item-n { color: #E5E8F0; font-weight: 500; }
.sd-item-q { color: #9DA4B8; }
.sd-card-foot { border-top: 1px solid rgba(255,255,255,0.05); padding-top: 8px; display: flex; align-items: center; justify-content: space-between; }
.sd-amt { font-size: 12px; color: #CFD6E6; }
.sd-acts { display: flex; align-items: center; gap: 8px; }
.sd-btn-ghost { padding: 5px 12px; border-radius: 999px; background: #181A24; border: 1px solid rgba(255,255,255,0.12); color: #CFD6E6; font-size: 11px; }
.sd-btn-red { padding: 5px 12px; border-radius: 999px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #fff; font-size: 11px; font-weight: 600; }
.sd-mask { position: fixed; inset: 0; z-index: 60; background: rgba(0,0,0,0.78); display: flex; flex-direction: column; justify-content: flex-end; }
.sd-sheet { background: #101016; border-top: 1px solid rgba(255,255,255,0.12); border-radius: 24px 24px 0 0; display: flex; flex-direction: column; overflow: hidden; }
.sd-sh-head { display: flex; align-items: center; justify-content: space-between; padding: 14px 16px; border-bottom: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.sd-sh-title { font-size: 14.5px; font-weight: 600; color: #F3F4F8; }
.sd-sh-close { font-size: 12px; color: #8E93A4; padding: 4px 8px; }
.sd-sh-body { padding: 14px 16px 24px; display: flex; flex-direction: column; gap: 12px; }
.sd-field { display: flex; flex-direction: column; gap: 6px; }
.sd-row-bt { display: flex; align-items: center; justify-content: space-between; }
.sd-lbl { font-size: 11px; color: #8E93A4; }
.sd-link { font-size: 11px; color: #FF8DA3; }
.sd-picker { height: 38px; border-radius: 10px; background: #171822; border: 1px solid rgba(255,255,255,0.1); padding: 0 12px; display: flex; align-items: center; font-size: 12.5px; color: #F3F4F8; }
.sd-line-box { background: #151620; border: 1px solid rgba(255,255,255,0.08); border-radius: 12px; padding: 10px; display: flex; flex-direction: column; gap: 8px; }
.sd-unit-tag { font-size: 10.5px; color: #CFD6E6; padding: 2px 7px; border-radius: 6px; background: rgba(207,214,230,0.12); }
.sd-del { font-size: 11px; color: #FF8DA3; padding: 2px 6px; }
.sd-grid3 { display: flex; gap: 6px; }
.sd-inp-g { flex: 1; display: flex; flex-direction: column; gap: 3px; }
.sd-mini-l { font-size: 9.5px; color: #7C8296; }
.sd-inp { height: 36px; border-radius: 9px; background: #0C0D12; border: 1px solid rgba(255,255,255,0.1); padding: 0 9px; font-size: 12px; color: #F3F4F8; }
.sd-pick-list { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 4px; }
.sd-pick-chip { padding: 6px 10px; border-radius: 10px; background: #161722; border: 1px solid rgba(255,255,255,0.09); font-size: 11px; color: #CFD6E6; }
.sd-foot { padding: 10px 16px max(18px, env(safe-area-inset-bottom)); border-top: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.sd-foot-row { display: flex; align-items: center; gap: 10px; }
.sd-sec-btn { flex: 1; height: 42px; border-radius: 999px; background: #181A24; border: 1px solid rgba(255,255,255,0.14); color: #CFD6E6; font-size: 13px; font-weight: 600; display: flex; align-items: center; justify-content: center; }
.sd-foot-main { flex: 1.5; }
.sd-primary-btn { height: 42px; border-radius: 999px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #fff; font-size: 13.5px; font-weight: 600; display: flex; align-items: center; justify-content: center; }
.sd-sup-box { width: 100%; background: #14151E; border: 1px solid rgba(255,255,255,0.12); border-radius: 18px; padding: 16px; display: flex; flex-direction: column; gap: 10px; }
.sd-mono { font-variant-numeric: tabular-nums; }
</style>
