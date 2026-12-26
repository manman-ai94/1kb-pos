<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import {
  getStockOverview,
  getSimpleCategories,
  getSuppliers,
  saveSupplier,
  pageStockDocs,
  createStockDoc,
  updateStockDoc,
  approveStockDoc,
  unapproveStockDoc,
  cancelStockDoc,
  batchUpdateProductCosts,
  type StockItemRow,
  type StockDocRow,
  type SupplierRow,
} from '../api/stock'

const dir = ref<'in' | 'out'>('in')
const loading = ref(false)
const saving = ref(false)
const canApproveStock = ref(false)
const canSeeCost = ref(false)
const canEditCost = ref(false)
const statusFilter = ref<number | null>(null)
const docs = ref<StockDocRow[]>([])
const stockItems = ref<StockItemRow[]>([])
const cats = ref<{ id: number; name: string }[]>([])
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
const typePickerLabels = computed(() => typeOptions.value.map((t) => t.label))
const typePickerIdx = computed(() => {
  const i = typeOptions.value.findIndex((t) => t.code === draft.docType)
  return i >= 0 ? i : 0
})
const needSupplier = computed(() => draft.docType === 'CG' || draft.docType === 'TH')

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
const editingDocId = ref(0)
const editingDocNo = ref('')
const prodSearch = ref('')
const pickerCatId = ref(0)
const draft = reactive({
  docType: 'CG',
  supplierId: 0,
  docDate: '',
  docHm: '',
  remark: '',
  lines: [] as DraftLine[],
})
const supModalOpen = ref(false)
const supName = ref('')
const supPhone = ref('')

// #13c：采购入库页批量设进价弹层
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
  stockItems.value.forEach((x) => {
    const cid = Number(x.categoryId || 0)
    counts[cid] = (counts[cid] || 0) + 1
  })
  return cats.value
    .map((c) => ({ ...c, count: counts[c.id] || 0 }))
    .filter((c) => c.count > 0)
})

const pickerItems = computed(() => {
  const q = prodSearch.value.trim().toLowerCase()
  return stockItems.value.filter((x) => {
    if (pickerCatId.value > 0 && x.categoryId !== pickerCatId.value) return false
    if (q && !x.productName.toLowerCase().includes(q)) return false
    return true
  })
})

const draftCountByPid = computed<Record<number, number>>(() => {
  const m: Record<number, number> = {}
  draft.lines.forEach((ln) => {
    m[ln.productId] = (m[ln.productId] || 0) + (Math.max(1, Math.floor(Number(ln.qtyStr) || 1)))
  })
  return m
})

const draftTotalYuan = computed(() => {
  const fen = draft.lines.reduce((s, ln) => s + Math.round((Number(ln.totalPriceYuan) || 0) * 100), 0)
  return (fen / 100).toFixed(2)
})

const batchFilteredItems = computed(() => {
  const q = batchKeyword.value.trim().toLowerCase()
  return stockItems.value.filter((x) => {
    if (batchCatId.value > 0 && x.categoryId !== batchCatId.value) return false
    if (q && !x.productName.toLowerCase().includes(q)) return false
    return true
  })
})

const batchChangedCount = computed(() => {
  let cnt = 0
  for (const it of stockItems.value) {
    const cur = (costDraftMap[it.productId] ?? '').trim()
    const init = (costInitMap[it.productId] ?? '').trim()
    if (cur !== init) cnt++
  }
  return cnt
})

function toast(title: string) { uni.showToast({ title, icon: 'none', duration: 2000 }) }
function goBack() { uni.navigateBack() }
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
function pickerCostTag(p: StockItemRow): string {
  if (!canSeeCost.value) return ''
  if (p.costPriceFen > 0) return ' · 进 ¥' + yuan(p.costPriceFen)
  if (p.avgCostFen > 0) return ' · 均 ¥' + yuan(p.avgCostFen)
  return ''
}
function nowDateHm(): { date: string; hm: string } {
  const d = new Date()
  const pad = (n: number) => (n < 10 ? '0' + n : String(n))
  return {
    date: `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`,
    hm: `${pad(d.getHours())}:${pad(d.getMinutes())}`,
  }
}

async function loadAll() {
  loading.value = true
  try {
    const dirNum = dir.value === 'in' ? 1 : -1
    const [ov, cs, pg, sups] = await Promise.all([
      getStockOverview(),
      getSimpleCategories(),
      pageStockDocs({ direction: dirNum, status: statusFilter.value != null ? statusFilter.value : undefined, pageNo: 1, pageSize: 40 }),
      getSuppliers(),
    ])
    canApproveStock.value = !!(ov && ov.canApproveStock)
    canSeeCost.value = !!(ov && ov.canSeeCost)
    canEditCost.value = !!(ov && ov.canEditCost)
    stockItems.value = (ov && ov.items) || []
    cats.value = cs || []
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
  const now = nowDateHm()
  editingDocId.value = 0
  editingDocNo.value = ''
  draft.docType = dir.value === 'in' ? 'CG' : 'TH'
  draft.supplierId = 0
  draft.docDate = now.date
  draft.docHm = now.hm
  draft.remark = ''
  draft.lines = []
  prodSearch.value = ''
  pickerCatId.value = 0
  createOpen.value = true
}

function parseDocDateHm(raw?: string | number | null): { date: string; hm: string } {
  if (raw == null || raw === '') return nowDateHm()
  if (typeof raw === 'number' || /^\d{10,13}$/.test(String(raw).trim())) {
    const ms = Number(raw)
    if (Number.isFinite(ms) && ms > 0) {
      const d = new Date(ms < 1e12 ? ms * 1000 : ms)
      const pad = (n: number) => (n < 10 ? '0' + n : String(n))
      return {
        date: `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`,
        hm: `${pad(d.getHours())}:${pad(d.getMinutes())}`,
      }
    }
  }
  const str = String(raw).replace('T', ' ').trim()
  const m = str.match(/^(\d{4}-\d{2}-\d{2})(?:\s+(\d{2}:\d{2}))?/)
  if (m) return { date: m[1], hm: m[2] || '00:00' }
  return nowDateHm()
}

function canEditDoc(d: StockDocRow): boolean {
  return d.status === 0 && !d.systemAuto && d.docType !== 'XS' && d.docType !== 'CJ' && d.docType !== 'QJ'
}

/** 1.1.3 #9：待审核手工出入库单回到商品数量/单价编辑界面 */
function openEditDoc(d: StockDocRow) {
  if (!canEditDoc(d)) return
  const dt = parseDocDateHm(d.docTime || d.createTime)
  editingDocId.value = d.id
  editingDocNo.value = d.docNo
  draft.docType = d.docType
  draft.supplierId = d.supplierId ? Number(d.supplierId) : 0
  draft.docDate = dt.date
  draft.docHm = dt.hm
  draft.remark = d.remark || ''
  const byPid: Record<number, StockItemRow> = {}
  stockItems.value.forEach((x) => { byPid[x.productId] = x })
  draft.lines = (d.items || []).map((it) => {
    const meta = byPid[it.productId]
    const units = meta && meta.units && meta.units.length
      ? meta.units
      : [{ skuId: it.skuId || undefined, name: it.unitName || '份', unitRatio: Math.max(1, Number(it.unitRatio) || 1) }]
    const upStr = it.unitPriceFen > 0 ? yuan(it.unitPriceFen) : ''
    const totStr = it.totalPriceFen > 0 ? yuan(it.totalPriceFen) : ''
    const qNum = Math.max(1, Number(it.qty) || 1)
    const isTotalMode = it.totalPriceFen > 0 && it.unitPriceFen * qNum !== it.totalPriceFen
    return {
      productId: it.productId,
      productName: it.productName,
      skuId: it.skuId || undefined,
      unitName: it.unitName || '份',
      unitRatio: Math.max(1, Number(it.unitRatio) || 1),
      units,
      qtyStr: String(qNum),
      unitPriceYuan: upStr,
      totalPriceYuan: totStr,
      priceMode: isTotalMode ? 'total' : 'unit',
    }
  })
  prodSearch.value = ''
  pickerCatId.value = 0
  createOpen.value = true
}

function pickDocType(e: any) {
  const idx = Number((e && e.detail && e.detail.value) || 0)
  const hit = typeOptions.value[idx]
  if (hit) {
    draft.docType = hit.code
    if (hit.code !== 'CG' && hit.code !== 'TH') {
      draft.supplierId = 0
    }
  }
}

function addProductLine(p: StockItemRow) {
  const defU = (p.units && p.units[0]) || { name: p.unitName, unitRatio: 1 }
  const baseFen = canSeeCost.value ? (p.costPriceFen > 0 ? p.costPriceFen : p.avgCostFen) : 0
  const defCost = baseFen > 0 ? ((baseFen * defU.unitRatio) / 100).toFixed(2) : ''
  if (needSupplier.value && !draft.supplierId && p.supplierId && suppliers.value.some((s) => Number(s.id) === Number(p.supplierId))) {
    draft.supplierId = Number(p.supplierId)
  }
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
  const sendDocTime = draft.docDate ? `${draft.docDate} ${draft.docHm || '00:00'}:00` : undefined
  saving.value = true
  try {
    const isEdit = editingDocId.value > 0
    const res = isEdit
      ? await updateStockDoc({
          id: editingDocId.value,
          docType: draft.docType,
          supplierId: needSupplier.value && draft.supplierId > 0 ? draft.supplierId : undefined,
          clearSupplier: !needSupplier.value || draft.supplierId <= 0,
          docTime: sendDocTime,
          remark: draft.remark.trim(),
          approveImmediately: approveNow,
          items: reqItems,
        })
      : await createStockDoc({
          docType: draft.docType,
          supplierId: needSupplier.value && draft.supplierId > 0 ? draft.supplierId : undefined,
          docTime: sendDocTime,
          remark: draft.remark.trim() || undefined,
          requestId: 'doc_' + Date.now() + '_' + Math.random().toString(36).slice(2, 7),
          approveImmediately: approveNow,
          items: reqItems,
        })
    createOpen.value = false
    editingDocId.value = 0
    editingDocNo.value = ''
    toast(
      res && res.status === 1
        ? `已审核入账 ${res.docNo}`
        : isEdit
          ? `已保存待审单修改 ${res && res.docNo ? res.docNo : ''}`
          : `已存待审单 ${res && res.docNo ? res.docNo : ''}`,
    )
    await loadAll()
  } catch (e: any) {
    toast((e && e.message) || '提交失败')
  } finally {
    saving.value = false
  }
}

// #13c：批量设进价
function openBatchCost() {
  if (!canEditCost.value) return toast('当前岗位无修改进价权限')
  batchCatId.value = 0
  batchKeyword.value = ''
  batchUniformYuan.value = ''
  Object.keys(costDraftMap).forEach((k) => { delete costDraftMap[Number(k)] })
  Object.keys(costInitMap).forEach((k) => { delete costInitMap[Number(k)] })
  stockItems.value.forEach((it) => {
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
  for (const it of stockItems.value) {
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
    await loadAll()
  } catch (e: any) {
    if (total > 0) {
      toast(`已保存前 ${total} 款，后续失败：${(e && e.message) || '请重试'}`)
      await loadAll()
    } else {
      toast((e && e.message) || '保存进价失败')
    }
  } finally {
    batchCostSaving.value = false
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
      <view class="sd-bar-acts">
        <view v-if="dir === 'in' && canEditCost" class="sd-cost-btn" data-qa="stock-doc-batch-cost-btn" @click="openBatchCost">批量设进价</view>
        <view class="sd-new-btn" @click="openCreate">+ 新建{{ dir === 'in' ? '入库' : '出库' }}</view>
      </view>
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
          <text class="sd-meta">{{ d.docTypeLabel }}{{ d.supplierName ? (' · ' + d.supplierName) : '' }} · 制单 {{ d.createdByName }}</text>
          <!-- #13b 展示单据时间与操作时间 -->
          <text class="sd-meta sd-mono">单据时间 {{ fmtTime(d.docTime || d.createTime) }} · 操作时间 {{ fmtTime(d.createTime) }}{{ d.auditedAt ? (' · 审核 ' + fmtTime(d.auditedAt)) : '' }}</text>
          <view class="sd-items" @click="canEditDoc(d) && openEditDoc(d)">
            <view v-for="it in d.items" :key="it.id" class="sd-item-row">
              <text class="sd-item-n">{{ it.productName }}</text>
              <text class="sd-item-q sd-mono">{{ it.qty }}{{ it.unitName }}{{ it.unitRatio > 1 ? (' (=' + it.baseQty + '基准)') : '' }}{{ it.totalPriceFen > 0 ? (' · ¥' + yuan(it.totalPriceFen)) : '' }}</text>
            </view>
          </view>
          <view class="sd-card-foot">
            <text class="sd-amt sd-mono">{{ d.totalAmountFen > 0 ? ('合计 ¥' + yuan(d.totalAmountFen)) : (d.remark || '无金额单据') }}</text>
            <view class="sd-acts">
              <view v-if="canEditDoc(d)" class="sd-btn-ghost" data-qa="stock-doc-edit-btn" @click="openEditDoc(d)">编辑</view>
              <view v-if="d.status === 0" class="sd-btn-ghost" @click="onCancel(d)">作废</view>
              <view v-if="d.status === 0 && canApproveStock" class="sd-btn-red" @click="onApprove(d)">审核</view>
              <view v-if="canUnapproveDoc(d)" class="sd-btn-ghost" @click="onUnapprove(d)">反审</view>
            </view>
          </view>
        </view>
      </view>
    </scroll-view>

    <!-- #13a 新建出入库单弹层：单据类型下拉与供应商下拉同一行并排 + 单据时间 + 左分类右商品选择 -->
    <view v-if="createOpen" class="sd-mask" @click="createOpen = false">
      <view class="sd-sheet" style="height:90vh;" @click.stop>
        <view class="sd-sh-head">
          <view class="sd-sh-close" data-qa="stock-doc-sheet-close" @click="createOpen = false; editingDocId = 0; editingDocNo = ''">‹ 关闭</view>
          <text class="sd-sh-title">{{ editingDocId ? ('编辑待审单 · ' + editingDocNo) : ('新建' + (dir === 'in' ? '入库单' : '出库单')) }}</text>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="sd-scroll" style="height:0;min-height:0;">
          <view class="sd-sh-body">
            <!-- #13a 同行左右并排：单据类型下拉框 | 供应商下拉框 -->
            <view class="sd-two-col">
              <view class="sd-col-half">
                <text class="sd-lbl">单据类型</text>
                <picker :range="typePickerLabels" :value="typePickerIdx" @change="pickDocType">
                  <view class="sd-picker">
                    <text class="sd-picker-txt">{{ typePickerLabels[typePickerIdx] }}</text>
                    <text class="sd-picker-arrow">▾</text>
                  </view>
                </picker>
              </view>
              <view class="sd-col-half">
                <view class="sd-row-bt">
                  <text class="sd-lbl">供应商</text>
                  <text v-if="needSupplier && canApproveStock" class="sd-link" @click="supModalOpen = true">+ 新增</text>
                </view>
                <picker v-if="needSupplier" :range="supplierPickerNames" :value="supplierPickerIdx" @change="pickSupplier">
                  <view class="sd-picker">
                    <text class="sd-picker-txt">{{ supplierPickerNames[supplierPickerIdx] }}</text>
                    <text class="sd-picker-arrow">▾</text>
                  </view>
                </picker>
                <view v-else class="sd-picker sd-picker-dim">
                  <text class="sd-picker-txt">该类型无需供应商</text>
                </view>
              </view>
            </view>

            <!-- #13b 单据时间选择 -->
            <view class="sd-field">
              <text class="sd-lbl">单据时间（默认当前，支持补录调整）</text>
              <view class="sd-two-col">
                <picker mode="date" :value="draft.docDate" @change="draft.docDate = val($event)" style="flex:1.2;">
                  <view class="sd-picker sd-mono">
                    <text class="sd-picker-txt">{{ draft.docDate || '选择日期' }}</text>
                    <text class="sd-picker-arrow">▾</text>
                  </view>
                </picker>
                <picker mode="time" :value="draft.docHm" @change="draft.docHm = val($event)" style="flex:0.8;">
                  <view class="sd-picker sd-mono">
                    <text class="sd-picker-txt">{{ draft.docHm || '00:00' }}</text>
                    <text class="sd-picker-arrow">▾</text>
                  </view>
                </picker>
              </view>
            </view>

            <!-- #13a 左分类右商品选择器 -->
            <view class="sd-field">
              <view class="sd-row-bt">
                <text class="sd-lbl">选择酒水（左分类右商品，点击加入明细）</text>
                <text class="sd-meta sd-mono">已选 {{ draft.lines.length }} 行</text>
              </view>
              <input class="sd-inp" :value="prodSearch" placeholder="输入酒名快速筛选…" placeholder-style="color:#5B6172" @input="prodSearch = val($event)" />
              <view class="sd-pick-split">
                <scroll-view scroll-y enhanced :show-scrollbar="false" class="sd-pick-cats" style="height:100%;">
                  <view class="sd-pick-cat-list">
                    <view class="sd-pick-cat" :class="pickerCatId === 0 ? 'sd-pick-cat-on' : ''" @click="pickerCatId = 0">全部</view>
                    <view
                      v-for="c in visibleCats"
                      :key="'pc-' + c.id"
                      class="sd-pick-cat"
                      :class="pickerCatId === c.id ? 'sd-pick-cat-on' : ''"
                      @click="pickerCatId = c.id"
                    >{{ c.name }}</view>
                  </view>
                </scroll-view>
                <scroll-view scroll-y enhanced :show-scrollbar="false" class="sd-pick-prods" style="height:100%;">
                  <view class="sd-pick-prod-list">
                    <view v-if="!pickerItems.length" class="sd-pick-empty">当前分类下无管库存酒水</view>
                    <view v-for="p in pickerItems" :key="p.productId" class="sd-pick-row" @click="addProductLine(p)">
                      <view class="sd-pick-row-l">
                        <text class="sd-pick-name">{{ p.productName }}</text>
                        <text class="sd-meta sd-mono">余 {{ p.qty }}{{ p.unitName }}{{ pickerCostTag(p) }}</text>
                      </view>
                      <view class="sd-pick-add">
                        {{ draftCountByPid[p.productId] ? ('已+' + draftCountByPid[p.productId]) : '+ 加入' }}
                      </view>
                    </view>
                  </view>
                </scroll-view>
              </view>
            </view>

            <!-- 已选商品明细 -->
            <view class="sd-field">
              <text class="sd-lbl">已选商品明细（共 {{ draft.lines.length }} 行 · 合计 ¥{{ draftTotalYuan }}）</text>
              <view v-if="!draft.lines.length" class="sd-empty-mini">点上方商品列表快速加入明细</view>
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
              <text class="sd-lbl">备注（选填）</text>
              <input class="sd-inp" :value="draft.remark" placeholder="如：进货单号 / 破损说明" placeholder-style="color:#5B6172" @input="draft.remark = val($event)" />
            </view>
          </view>
        </scroll-view>
        <view class="sd-foot">
          <view v-if="canApproveStock" class="sd-foot-row">
            <view class="sd-sec-btn" @click="doSubmitDoc(false)">{{ saving ? '提交中…' : (editingDocId ? '保存修改' : '存待审') }}</view>
            <view class="sd-primary-btn sd-foot-main" @click="doSubmitDoc(true)">{{ saving ? '提交中…' : (editingDocId ? '保存并审核' : '立即审核') }}</view>
          </view>
          <view v-else class="sd-primary-btn" @click="doSubmitDoc(false)">{{ saving ? '提交中…' : (editingDocId ? '保存修改' : '提交待审') }}</view>
        </view>
      </view>
    </view>

    <!-- #13c 批量设进价弹层 -->
    <view v-if="batchCostOpen" class="sd-mask" @click="batchCostOpen = false">
      <view class="sd-sheet" style="height:86vh;" @click.stop>
        <view class="sd-sh-head">
          <view class="sd-sh-close" data-qa="stock-doc-batch-cost-close" @click="batchCostOpen = false">‹ 关闭</view>
          <view style="display:flex;flex-direction:column;min-width:0;flex:1;">
            <text class="sd-sh-title">批量设进价</text>
            <text class="sd-sub">修改后新开采购单自动带出最新进价</text>
          </view>
        </view>
        <view class="sd-bc-bar">
          <input class="sd-inp" style="flex:1;min-width:0;height:34px;" :value="batchKeyword" placeholder="搜商品名…" placeholder-style="color:#5B6172" @input="batchKeyword = val($event)" />
          <input class="sd-inp sd-mono" style="width:84px;flex-shrink:0;height:34px;text-align:center;" type="digit" :value="batchUniformYuan" placeholder="统一价(元)" placeholder-style="color:#5B6172" @input="batchUniformYuan = val($event)" />
          <view class="sd-cost-btn" @click="applyUniformCost">填本类</view>
        </view>
        <view class="sd-bc-split">
          <scroll-view scroll-y enhanced :show-scrollbar="false" class="sd-pick-cats" style="height:100%;">
            <view class="sd-pick-cat-list">
              <view class="sd-pick-cat" :class="batchCatId === 0 ? 'sd-pick-cat-on' : ''" @click="batchCatId = 0">全部</view>
              <view
                v-for="c in visibleCats"
                :key="'bc-' + c.id"
                class="sd-pick-cat"
                :class="batchCatId === c.id ? 'sd-pick-cat-on' : ''"
                @click="batchCatId = c.id"
              >{{ c.name }}</view>
            </view>
          </scroll-view>
          <scroll-view scroll-y enhanced :show-scrollbar="false" class="sd-pick-prods" style="height:100%;">
            <view class="sd-pick-prod-list">
              <view v-if="!batchFilteredItems.length" class="sd-pick-empty">当前分类下无商品</view>
              <view v-for="it in batchFilteredItems" :key="'bci-' + it.productId" class="sd-bc-row">
                <view class="sd-pick-row-l">
                  <text class="sd-pick-name">{{ it.productName }}</text>
                  <text class="sd-meta sd-mono">原 ¥{{ yuan(it.costPriceFen) }} / {{ it.unitName }}</text>
                </view>
                <view style="display:flex;align-items:center;gap:4px;flex-shrink:0;">
                  <text class="sd-meta">¥</text>
                  <input
                    class="sd-bc-inp sd-mono"
                    :class="(costDraftMap[it.productId] ?? '') !== (costInitMap[it.productId] ?? '') ? 'sd-bc-inp-dirty' : ''"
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
        <view class="sd-foot">
          <view class="sd-foot-row">
            <view class="sd-sec-btn" @click="batchCostOpen = false">取消</view>
            <view class="sd-primary-btn sd-foot-main" @click="saveBatchCost">
              {{ batchCostSaving ? '保存中…' : ('保存进价' + (batchChangedCount > 0 ? ' (' + batchChangedCount + ')' : '')) }}
            </view>
          </view>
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
.sd-bar { display: flex; align-items: center; justify-content: space-between; gap: 6px; padding: 10px 14px; flex-shrink: 0; flex-wrap: wrap; }
.sd-chips { display: flex; flex-wrap: wrap; gap: 5px; }
.sd-chip { padding: 5px 9px; border-radius: 999px; font-size: 11px; color: #8E93A4; background: #14151D; border: 1px solid rgba(255,255,255,0.08); }
.sd-chip-on { color: #060609; background: #CFD6E6; font-weight: 600; }
.sd-bar-acts { display: flex; align-items: center; gap: 6px; flex-shrink: 0; }
.sd-cost-btn { padding: 0 10px; height: 32px; border-radius: 999px; background: #181A24; border: 1px solid rgba(255,255,255,0.14); color: #CFD6E6; font-size: 11px; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.sd-new-btn { padding: 0 11px; height: 32px; border-radius: 999px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #fff; font-size: 11.5px; font-weight: 600; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.sd-scroll { flex: 1; width: 100%; }
.sd-list { padding: 4px 14px max(24px, calc(16px + env(safe-area-inset-bottom))); display: flex; flex-direction: column; gap: 10px; }
.sd-empty { padding: 48px 0; text-align: center; font-size: 12px; color: #6E7487; }
.sd-empty-mini { padding: 14px 0; text-align: center; font-size: 11px; color: #6E7487; background: #14151D; border-radius: 10px; }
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
.sd-sh-head { display: flex; align-items: center; justify-content: flex-start; gap: 10px; padding: 14px 16px; border-bottom: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.sd-sh-title { font-size: 14.5px; font-weight: 600; color: #F3F4F8; }
.sd-sh-close { font-size: 12px; color: #CFD6E6; padding: 5px 10px; border-radius: 999px; background: #181A24; border: 1px solid rgba(255,255,255,0.12); flex-shrink: 0; }
.sd-sh-body { padding: 12px 14px 24px; display: flex; flex-direction: column; gap: 12px; }
.sd-two-col { display: flex; gap: 8px; }
.sd-col-half { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 5px; }
.sd-field { display: flex; flex-direction: column; gap: 6px; }
.sd-row-bt { display: flex; align-items: center; justify-content: space-between; gap: 6px; }
.sd-lbl { font-size: 11px; color: #8E93A4; }
.sd-link { font-size: 11px; color: #FF8DA3; }
.sd-picker { height: 36px; border-radius: 10px; background: #171822; border: 1px solid rgba(255,255,255,0.1); padding: 0 10px; display: flex; align-items: center; justify-content: space-between; gap: 4px; font-size: 12px; color: #F3F4F8; }
.sd-picker-dim { opacity: 0.55; }
.sd-picker-txt { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; flex: 1; min-width: 0; }
.sd-picker-arrow { font-size: 10px; color: #8E93A4; flex-shrink: 0; }
.sd-pick-split { height: 224px; display: flex; border: 1px solid rgba(255,255,255,0.09); border-radius: 12px; overflow: hidden; background: #0C0D12; }
.sd-pick-cats { width: 76px; flex-shrink: 0; background: #11121A; border-right: 1px solid rgba(255,255,255,0.07); }
.sd-pick-cat-list { padding: 6px 4px 16px; display: flex; flex-direction: column; gap: 3px; }
.sd-pick-cat { padding: 7px 5px; border-radius: 8px; font-size: 11px; color: #8E93A4; text-align: center; word-break: break-all; line-height: 1.2; }
.sd-pick-cat-on { background: rgba(207,214,230,0.16); color: #F3F4F8; font-weight: 600; }
.sd-pick-prods { flex: 1; min-width: 0; }
.sd-pick-prod-list { padding: 6px 8px 16px; display: flex; flex-direction: column; gap: 6px; }
.sd-pick-empty { padding: 36px 0; text-align: center; font-size: 11px; color: #6E7487; }
.sd-pick-row { background: #151620; border: 1px solid rgba(255,255,255,0.07); border-radius: 10px; padding: 7px 9px; display: flex; align-items: center; justify-content: space-between; gap: 6px; }
.sd-pick-row-l { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.sd-pick-name { font-size: 12px; font-weight: 600; color: #F3F4F8; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.sd-pick-add { padding: 3px 8px; border-radius: 999px; background: rgba(207,214,230,0.14); color: #E5E8F0; font-size: 10.5px; flex-shrink: 0; }
.sd-line-box { background: #151620; border: 1px solid rgba(255,255,255,0.08); border-radius: 12px; padding: 10px; display: flex; flex-direction: column; gap: 8px; }
.sd-unit-tag { font-size: 10.5px; color: #CFD6E6; padding: 2px 7px; border-radius: 6px; background: rgba(207,214,230,0.12); }
.sd-del { font-size: 11px; color: #FF8DA3; padding: 2px 6px; }
.sd-grid3 { display: flex; gap: 6px; }
.sd-inp-g { flex: 1; display: flex; flex-direction: column; gap: 3px; }
.sd-mini-l { font-size: 9.5px; color: #7C8296; }
.sd-inp { height: 36px; border-radius: 9px; background: #0C0D12; border: 1px solid rgba(255,255,255,0.1); padding: 0 9px; font-size: 12px; color: #F3F4F8; }
.sd-bc-bar { display: flex; align-items: center; gap: 6px; padding: 8px 14px; border-bottom: 1px solid rgba(255,255,255,0.06); flex-shrink: 0; }
.sd-bc-split { flex: 1; display: flex; height: 0; min-height: 0; overflow: hidden; }
.sd-bc-row { background: #151620; border: 1px solid rgba(255,255,255,0.08); border-radius: 11px; padding: 8px 10px; display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.sd-bc-inp { width: 76px; height: 32px; border-radius: 8px; background: #0C0D12; border: 1px solid rgba(255,255,255,0.12); padding: 0 8px; font-size: 12.5px; color: #F3F4F8; text-align: right; }
.sd-bc-inp-dirty { border-color: rgba(207,214,230,0.65); background: rgba(207,214,230,0.08); }
.sd-foot { padding: 10px 16px max(18px, env(safe-area-inset-bottom)); border-top: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.sd-foot-row { display: flex; align-items: center; gap: 10px; }
.sd-sec-btn { flex: 1; height: 42px; border-radius: 999px; background: #181A24; border: 1px solid rgba(255,255,255,0.14); color: #CFD6E6; font-size: 13px; font-weight: 600; display: flex; align-items: center; justify-content: center; }
.sd-foot-main { flex: 1.5; }
.sd-primary-btn { height: 42px; border-radius: 999px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #fff; font-size: 13.5px; font-weight: 600; display: flex; align-items: center; justify-content: center; }
.sd-sup-box { width: 100%; background: #14151E; border: 1px solid rgba(255,255,255,0.12); border-radius: 18px; padding: 16px; display: flex; flex-direction: column; gap: 10px; }
.sd-mono { font-variant-numeric: tabular-nums; }
</style>
