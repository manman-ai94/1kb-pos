<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 / 0.9.0 #3 / 1.0.6 Batch 2 (#7 & #8)：存取酒全维管理（按单 / 按人 / 按酒 + 权限隔离）+ 存酒状况合并总存酒库统计
import { computed, onMounted, ref, watch } from 'vue'
import * as Api from '@/api/bar'
import { me, bizToday } from '@/utils/session'
import { ridKeeper } from '@/utils/rid'
import { state as coreState, showToast } from '../core'
import { live, refreshLockers } from '../live'
import { openNewLockerModal } from '../logic/lockers'
import { groupExpiringLockerGuests, openLockerExpiringModal, wakeExpired } from '../logic/board63'

const state = coreState as any
const val = (e: any) => String((e && e.detail && e.detail.value) != null ? e.detail.value : '')

type ViewMode = 'order' | 'person' | 'wine' | 'stock'
const mode = ref<ViewMode>('order')

// ---- 存取酒筛选（#7a/b/c/d + 1.0.9 #15 桌号/营销下拉选择）----
const filterOpen = ref(false)
const qPhone = ref('')
const qTableNo = ref('')
const qStaffId = ref<number | null>(null)
const qCustomer = ref('')
const qProduct = ref('')
const qStoredFrom = ref('')
const qStoredTo = ref('')
const qExpireFrom = ref('')
const qExpireTo = ref('')
const qBottleType = ref<'all' | 'whole' | 'partial'>('all')

const tableOpts = ref<string[]>([])
const staffOpts = ref<{ id: number; name: string }[]>([])

const tablePickerLabels = computed<string[]>(() => ['全部桌台', ...tableOpts.value])
const tablePickerIdx = computed<number>(() => {
  if (!qTableNo.value) return 0
  const idx = tableOpts.value.indexOf(qTableNo.value)
  return idx >= 0 ? idx + 1 : 0
})
const staffPickerLabels = computed<string[]>(() => ['全部营销', ...staffOpts.value.map((s) => s.name)])
const staffPickerIdx = computed<number>(() => {
  if (qStaffId.value == null) return 0
  const idx = staffOpts.value.findIndex((s) => s.id === qStaffId.value)
  return idx >= 0 ? idx + 1 : 0
})
const selectedStaffLabel = computed<string>(() => {
  if (qStaffId.value == null) return '全部营销'
  const hit = staffOpts.value.find((s) => s.id === qStaffId.value)
  return hit ? hit.name : '全部营销'
})

const qStaffDropOpen = ref(false)
const qStaffKw = ref('')
const filteredManageStaffs = computed<{ id: number; name: string }[]>(() => {
  const kw = qStaffKw.value.trim().toLowerCase()
  if (!kw) return staffOpts.value
  return staffOpts.value.filter((s) => String(s.name || '').toLowerCase().includes(kw))
})
function pickManageStaffOption(id: number | null) {
  qStaffId.value = id
  qStaffDropOpen.value = false
  qStaffKw.value = ''
}

function onPickManageTable(e: any) {
  const idx = Number(val(e))
  qTableNo.value = idx > 0 && tableOpts.value[idx - 1] ? tableOpts.value[idx - 1] : ''
}
function onPickManageStaff(e: any) {
  const idx = Number(val(e))
  qStaffId.value = idx > 0 && staffOpts.value[idx - 1] ? staffOpts.value[idx - 1].id : null
}

const manageLoading = ref(false)
const manageCanViewAll = ref(true)
const manageNeedPhone = ref(false)
const manageReadonly = ref(false)
const manageRows = ref<Api.Wine[]>([])
const expandedWine = ref<string>('')

// 1.0.9 #13 勾选商品批量取酒 / 延期状态
const selectedIds = ref<Record<number, boolean>>({})
const takeModal = ref<{ title: string; bottles: Api.Wine[]; phone: string; busy: boolean } | null>(null)
const extendModal = ref<{ title: string; bottles: Api.Wine[]; days: number; busy: boolean } | null>(null)
const EXTEND_DAYS_OPTS = [7, 15, 30, 60]
const takeBatchRid = ridKeeper()
const extendBatchRid = ridKeeper()
let lastExtendBatchKey = ''

// 1.0.9 #14 订单 / 人员卡片详情抽屉
const cardDetailModal = ref<{ title: string; bottles: Api.Wine[] } | null>(null)

// ---- 存酒状况合并存酒库（#8a/b/c/d/e + 1.0.9 #16 明细筛选）----
type StockRange = 'today' | 'yesterday' | 'month' | 'custom' | 'all'
const stockRange = ref<StockRange>('today')
const stockStart = ref('')
const stockEnd = ref('')
const stockBottleType = ref<'all' | 'whole' | 'partial'>('all')
const stockLoading = ref(false)
const stockStats = ref<Api.WineStockStats | null>(null)
const stockErr = ref('')

// 下钻明细弹窗（#8e + 1.0.9 #16 电话/姓名/桌台/营销筛选）
const detailModal = ref<{ kind: 'store' | 'take'; productName: string; loading: boolean; rows: Api.WineStockDetailRow[] } | null>(null)
const dPhone = ref('')
const dCustomer = ref('')
const dTableNo = ref('')
const dStaffId = ref<number | null>(null)
const dTablePickerIdx = computed<number>(() => {
  if (!dTableNo.value) return 0
  const idx = tableOpts.value.indexOf(dTableNo.value)
  return idx >= 0 ? idx + 1 : 0
})
const dStaffPickerIdx = computed<number>(() => {
  if (dStaffId.value == null) return 0
  const idx = staffOpts.value.findIndex((s) => s.id === dStaffId.value)
  return idx >= 0 ? idx + 1 : 0
})
const dStaffLabel = computed<string>(() => {
  if (dStaffId.value == null) return '全部营销'
  const hit = staffOpts.value.find((s) => s.id === dStaffId.value)
  return hit ? hit.name : '全部营销'
})
function onPickDetailTable(e: any) {
  const idx = Number(val(e))
  dTableNo.value = idx > 0 && tableOpts.value[idx - 1] ? tableOpts.value[idx - 1] : ''
  reloadStockDetail()
}
function onPickDetailStaff(e: any) {
  const idx = Number(val(e))
  dStaffId.value = idx > 0 && staffOpts.value[idx - 1] ? staffOpts.value[idx - 1].id : null
  reloadStockDetail()
}

const canViewAllPerm = computed(() => !live.on || !!me.owner || ((me.perms as any) && (me.perms as any).canViewAllWine !== false))
const canSeeStockTab = computed(() => canViewAllPerm.value)
const isOwnerUser = computed(() => !live.on || !!me.owner)

const MODE_TABS = computed<{ key: ViewMode; label: string; qa: string }[]>(() => {
  const list: { key: ViewMode; label: string; qa: string }[] = [
    { key: 'order', label: '订单', qa: 'wine-tab-order' },
    { key: 'person', label: '人员', qa: 'wine-tab-person' },
    { key: 'wine', label: '酒水', qa: 'wine-tab-wine' },
  ]
  if (canSeeStockTab.value) list.push({ key: 'stock', label: '库存', qa: 'wine-tab-stock' })
  return list
})

const RANGE_TABS: { key: StockRange; label: string }[] = [
  { key: 'today', label: '今日' },
  { key: 'yesterday', label: '昨日' },
  { key: 'month', label: '本月' },
  { key: 'custom', label: '自定义' },
  { key: 'all', label: '总存酒库' },
]

const BOTTLE_TYPES: { key: 'all' | 'whole' | 'partial'; label: string }[] = [
  { key: 'all', label: '全部' },
  { key: 'whole', label: '整瓶' },
  { key: 'partial', label: '余瓶' },
]

const wake = computed<any>(() => {
  const groups: any[] = groupExpiringLockerGuests()
  const pending = groups.filter((g) => !(state.lockerRemindedGuests || {})[g.tail] && g.minDays <= 7)
  if (!pending.length) return { none: true, count: 0, sub: '本周临期存酒已全部跟进' }
  const urgent = pending.filter((g) => !wakeExpired(g.minDays)).sort((a, b) => a.minDays - b.minDays)
  const first = urgent[0] || pending[0]
  const shortWine = String((first.bottles && first.bottles[0] && first.bottles[0].wine) || '').split(' ')[0]
  const dayStr = wakeExpired(first.minDays) ? '已过期' : live.on && first.minDays === 0 ? '今日到期' : ('剩' + first.minDays + '天')
  return { none: false, count: pending.length, sub: first.guest + '《' + shortWine + '》' + dayStr }
})

const activeFilterCount = computed(() => {
  let n = 0
  if (qPhone.value.trim()) n++
  if (qStaffId.value != null) n++
  if (qTableNo.value.trim()) n++
  if (qCustomer.value.trim()) n++
  if (qProduct.value.trim()) n++
  if (qStoredFrom.value || qStoredTo.value) n++
  if (qExpireFrom.value || qExpireTo.value) n++
  if (qBottleType.value !== 'all') n++
  return n
})

function todayYmd(): string {
  return bizToday()
}

function remainLabel(remainPct: number): string {
  const rv = Number(remainPct || 0)
  if (rv >= 100) return '整瓶 1 支'
  const tenth = Math.max(1, Math.min(9, Math.round(rv / 10)))
  return '余瓶 0.' + tenth + ' 支'
}

function fmtDateTime(ms?: number | null): string {
  if (!ms) return ''
  const d = new Date(ms)
  if (Number.isNaN(d.getTime())) return ''
  const p = (n: number) => String(n).padStart(2, '0')
  return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

function fmtFullDateTime(ms?: number | null): string {
  if (!ms) return '—'
  const d = new Date(ms)
  if (Number.isNaN(d.getTime())) return '—'
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`
}

function uniqText(arr: (string | null | undefined)[], fallback = '—'): string {
  const seen: string[] = []
  arr.forEach((v) => {
    const s = String(v || '').trim()
    if (s && !seen.includes(s)) seen.push(s)
  })
  return seen.length ? seen.join('、') : fallback
}

function detailSummary(bottles: Api.Wine[]) {
  const first = bottles[0]
  const tableNo = uniqText(bottles.map((b) => b.tableNo || b.inUseTableNo), '吧台直存')
  const marketingName = uniqText(bottles.map((b) => b.marketingName), '—')
  const customerName = uniqText(bottles.map((b) => b.customerName), '客人')
  const phoneDisplay = isOwnerUser.value
    ? uniqText(bottles.map((b) => b.customerPhone || (b.phoneTail ? '尾号 ' + b.phoneTail : '')), '—')
    : uniqText(bottles.map((b) => (b.phoneTail ? '尾号 ' + b.phoneTail : '')), '—')
  const cardNo = uniqText(bottles.map((b) => b.cardNo), '—')
  const waiterName = uniqText(bottles.map((b) => b.storedByName), '—')
  const storedAt = first ? fmtFullDateTime(first.storedAt) : '—'
  // 1.0.11 #1：到期时间以该订单最长到期酒水为准
  const expireAt = bottles
    .map((b) => String(b.expireAt || '').trim())
    .filter(Boolean)
    .sort()
    .slice(-1)[0] || '—'
  const reviewerName = uniqText(bottles.map((b) => b.reviewerName), '免审直入')
  return { tableNo, marketingName, customerName, phoneDisplay, cardNo, waiterName, storedAt, expireAt, reviewerName }
}

function demoWines(): Api.Wine[] {
  return (state.lockers || [])
    .filter((l: any) => l && l.occupied)
    .map((l: any, idx: number) => ({
      id: Number(l._id || (idx + 1)),
      customerName: l.guest || '客人',
      customerPhone: l.phone || null,
      phoneTail: l.tail || '',
      productName: l.wine || '存酒',
      tableNo: l.inUseTable || null,
      inUseTableNo: l.inUseTable || null,
      remain: Number(l._remain != null ? l._remain : (Number(l.remain || 10) * 10)),
      locker: l.slot || '',
      cardNo: l.cardNo || l.code || '',
      takeCode: l.takeCode || '',
      orderKey: 'D' + (l._id || (idx + 1)),
      status: 0,
      storedAt: Date.now() - idx * 3600000,
      storedDate: todayYmd(),
      storedByName: '吧台',
      expireAt: l._expireAt || todayYmd(),
      daysLeft: Number(l.expireDays || 0),
      expired: Number(l.expireDays || 0) < 0,
      phoneLocked: false,
      canTake: true,
      canUndo: false,
    }))
}

const displayedWines = computed<Api.Wine[]>(() => {
  if (live.on) return manageRows.value
  const ph = qPhone.value.trim()
  const tn = qTableNo.value.trim().toLowerCase()
  const cu = qCustomer.value.trim().toLowerCase()
  const pr = qProduct.value.trim().toLowerCase()
  const bt = qBottleType.value
  return demoWines().filter((w) => {
    if (ph && !String(w.phoneTail || '').includes(ph.slice(-4))) return false
    if (tn && String(w.tableNo || '').toLowerCase() !== tn) return false
    if (cu && !String(w.customerName || '').toLowerCase().includes(cu)) return false
    if (pr && !String(w.productName || '').toLowerCase().includes(pr)) return false
    if (bt === 'whole' && w.remain < 100) return false
    if (bt === 'partial' && !(w.remain > 0 && w.remain < 100)) return false
    return true
  })
})

// 按存酒单分组（#7b + 1.0.11 #1：一个存酒订单一个存酒订单号，到期时间取该订单最长到期酒水）
const orderGroups = computed(() => {
  const map: Record<string, { key: string; cardNo: string; customerName: string; phoneTail: string; tableNo: string; storedDate: string; storedAt: number; maxExpireAt: string; bottles: Api.Wine[] }> = {}
  const order: string[] = []
  displayedWines.value.forEach((w) => {
    const k = String(w.orderKey || ('W' + w.id))
    if (!map[k]) {
      map[k] = {
        key: k,
        cardNo: w.cardNo || '',
        customerName: w.customerName || '客人',
        phoneTail: w.phoneTail || '',
        tableNo: w.tableNo || '',
        storedDate: w.storedDate || fmtDateTime(w.storedAt),
        storedAt: Number(w.storedAt || 0),
        maxExpireAt: w.expireAt || '',
        bottles: [],
      }
      order.push(k)
    }
    if (!map[k].cardNo && w.cardNo) map[k].cardNo = w.cardNo
    if (w.expireAt && (!map[k].maxExpireAt || w.expireAt > map[k].maxExpireAt)) map[k].maxExpireAt = w.expireAt
    map[k].bottles.push(w)
  })
  return order.map((k) => map[k]).sort((a, b) => b.storedAt - a.storedAt)
})

// 按人分组（#7d：从最近到过去）
const personGroups = computed(() => {
  const map: Record<string, { key: string; customerName: string; phoneTail: string; latestAt: number; bottles: Api.Wine[] }> = {}
  const order: string[] = []
  displayedWines.value.forEach((w) => {
    const k = (w.customerPhone || w.phoneTail || '') + '::' + (w.customerName || '')
    if (!map[k]) {
      map[k] = {
        key: k,
        customerName: w.customerName || '客人',
        phoneTail: w.phoneTail || '',
        latestAt: Number(w.storedAt || 0),
        bottles: [],
      }
      order.push(k)
    }
    if (Number(w.storedAt || 0) > map[k].latestAt) map[k].latestAt = Number(w.storedAt || 0)
    map[k].bottles.push(w)
  })
  return order.map((k) => map[k]).sort((a, b) => b.latestAt - a.latestAt)
})

// 按酒分组（#7c：选酒看哪些存酒人有，点人订单去取）
const wineGroups = computed(() => {
  const map: Record<string, { productName: string; wholeCount: number; partialCount: number; guestKeys: Record<string, boolean>; bottles: Api.Wine[] }> = {}
  displayedWines.value.forEach((w) => {
    const pn = w.productName || '未命名酒水'
    if (!map[pn]) {
      map[pn] = { productName: pn, wholeCount: 0, partialCount: 0, guestKeys: {}, bottles: [] }
    }
    if (w.remain >= 100) map[pn].wholeCount++
    else map[pn].partialCount++
    map[pn].guestKeys[(w.phoneTail || '') + '_' + (w.customerName || '')] = true
    map[pn].bottles.push(w)
  })
  return Object.values(map)
    .map((g) => ({ ...g, guestCount: Object.keys(g.guestKeys).length }))
    .sort((a, b) => b.bottles.length - a.bottles.length)
})

let manageSeq = 0
async function fetchManage() {
  if (!live.on) return
  const seq = ++manageSeq
  manageLoading.value = true
  try {
    const res = await Api.getWineManage({
      phone: qPhone.value.trim() || undefined,
      tableNo: qTableNo.value.trim() || undefined,
      staffId: qStaffId.value != null ? qStaffId.value : undefined,
      customerName: qCustomer.value.trim() || undefined,
      productName: qProduct.value.trim() || undefined,
      storedFrom: qStoredFrom.value || undefined,
      storedTo: qStoredTo.value || undefined,
      expireFrom: qExpireFrom.value || undefined,
      expireTo: qExpireTo.value || undefined,
      bottleType: qBottleType.value,
      status: 'stored',
    })
    if (seq !== manageSeq) return
    manageCanViewAll.value = res.canViewAll !== false
    manageNeedPhone.value = !!res.needPhoneSearch
    manageReadonly.value = !!res.readonly
    manageRows.value = Array.isArray(res.list) ? res.list : []
    // 清理已不在列表中的勾选
    const alive: Record<number, boolean> = {}
    manageRows.value.forEach((w) => { if (selectedIds.value[w.id]) alive[w.id] = true })
    selectedIds.value = alive
  } catch (e: any) {
    if (seq === manageSeq) showToast((e && e.msg) || '加载存酒列表失败', true)
  } finally {
    if (seq === manageSeq) manageLoading.value = false
  }
}

let stockSeq = 0
async function fetchStock() {
  if (!live.on) {
    const list = demoWines()
    const total = list.length
    const whole = list.filter((x) => x.remain >= 100).length
    const partial = list.filter((x) => x.remain > 0 && x.remain < 100).length
    const expired = list.filter((x) => x.expired).length
    const byProd: Record<string, Api.WineStockRow> = {}
    list.forEach((w) => {
      if (stockBottleType.value === 'whole' && w.remain < 100) return
      if (stockBottleType.value === 'partial' && !(w.remain > 0 && w.remain < 100)) return
      const r = byProd[w.productName] || (byProd[w.productName] = {
        productId: 0, productName: w.productName, inStockCount: 0, wholeInStock: 0, partialInStock: 0,
        storedCount: 0, takenCount: 0, expiredCount: 0, netDelta: 0,
      })
      r.inStockCount++
      if (w.remain >= 100) r.wholeInStock++
      else r.partialInStock++
      r.storedCount++
      if (w.expired) r.expiredCount++
      r.netDelta = r.storedCount - r.takenCount - r.expiredCount
    })
    const items = Object.values(byProd)
    stockStats.value = {
      range: stockRange.value,
      bottleType: stockBottleType.value,
      totalStock: { total, whole, partial, expired },
      rangeSummary: {
        storedCount: items.reduce((s, x) => s + x.storedCount, 0),
        takenCount: 0,
        expiredCount: items.reduce((s, x) => s + x.expiredCount, 0),
        netDelta: items.reduce((s, x) => s + x.netDelta, 0),
      },
      items,
    }
    return
  }
  const seq = ++stockSeq
  stockLoading.value = true
  stockErr.value = ''
  try {
    const res = await Api.getWineStockStats({
      range: stockRange.value,
      startDate: stockRange.value === 'custom' ? (stockStart.value || todayYmd()) : undefined,
      endDate: stockRange.value === 'custom' ? (stockEnd.value || stockStart.value || todayYmd()) : undefined,
      bottleType: stockBottleType.value,
    })
    if (seq !== stockSeq) return
    stockStats.value = res
  } catch (e: any) {
    if (seq === stockSeq) stockErr.value = (e && e.msg) || '加载存酒库统计失败'
  } finally {
    if (seq === stockSeq) stockLoading.value = false
  }
}

let detailSeq = 0
async function openStockDetail(kind: 'store' | 'take', productName: string) {
  if (!live.on) {
    showToast('真数据模式下可查看单品存取明细')
    return
  }
  if (kind === 'take' && !isOwnerUser.value) {
    showToast('已取完酒水明细仅店主可查看', true)
    return
  }
  dPhone.value = ''
  dCustomer.value = ''
  dTableNo.value = ''
  dStaffId.value = null
  detailModal.value = { kind, productName, loading: true, rows: [] }
  await reloadStockDetail()
}

async function reloadStockDetail() {
  if (!detailModal.value || !live.on) return
  const { kind, productName } = detailModal.value
  const seq = ++detailSeq
  detailModal.value = { ...detailModal.value, loading: true }
  try {
    const rows = await Api.getWineStockDetail({
      kind,
      productName,
      range: stockRange.value,
      startDate: stockRange.value === 'custom' ? (stockStart.value || todayYmd()) : undefined,
      endDate: stockRange.value === 'custom' ? (stockEnd.value || stockStart.value || todayYmd()) : undefined,
      bottleType: stockBottleType.value,
      phone: dPhone.value.trim() || undefined,
      customerName: dCustomer.value.trim() || undefined,
      tableNo: dTableNo.value.trim() || undefined,
      staffId: dStaffId.value != null ? dStaffId.value : undefined,
    })
    if (seq !== detailSeq) return
    if (detailModal.value && detailModal.value.productName === productName && detailModal.value.kind === kind) {
      detailModal.value = { kind, productName, loading: false, rows: rows || [] }
    }
  } catch (e: any) {
    if (seq !== detailSeq) return
    if (detailModal.value) detailModal.value = { ...detailModal.value, loading: false }
    showToast((e && (e.msg || e.message)) || '加载明细失败', true)
  }
}

function resetDetailFilters() {
  dPhone.value = ''
  dCustomer.value = ''
  dTableNo.value = ''
  dStaffId.value = null
  reloadStockDetail()
}

function resetManageFilters() {
  qPhone.value = ''
  qTableNo.value = ''
  qStaffId.value = null
  qStaffDropOpen.value = false
  qStaffKw.value = ''
  qCustomer.value = ''
  qProduct.value = ''
  qStoredFrom.value = ''
  qStoredTo.value = ''
  qExpireFrom.value = ''
  qExpireTo.value = ''
  qBottleType.value = 'all'
  fetchManage()
}

// 1.0.10 今日-8（6A 老板拍板）：同订单/同客人下同酒合并展示，整瓶与余瓶（如 0.5 支）严格分离不混数
interface MergedWineRow {
  key: string
  productName: string
  remain: number
  isWhole: boolean
  count: number
  ids: number[]
  bottles: Api.Wine[]
  cardNo: string
  locker: string
  inUseTableNo: string
  storedDate: string
  expireAt: string
  daysLeft: number
  expired: boolean
}

function mergeWineRows(bottles: Api.Wine[]): MergedWineRow[] {
  const map: Record<string, MergedWineRow> = {}
  const keys: string[] = []
  bottles.forEach((b) => {
    const rv = Number(b.remain || 0)
    const isWhole = rv >= 100
    const remainKey = isWhole ? 100 : rv
    // Helium P1-5：合并键纳入 specText、精确余量与 expired 状态，严禁过期瓶连带阻塞未过期瓶取酒，且保留老数据精确余量
    const k = `${b.productName || ''}::${b.specText || ''}::${remainKey}::${b.inUseTableNo || ''}::${b.expired ? 1 : 0}`
    if (!map[k]) {
      map[k] = {
        key: k,
        productName: b.productName || '存酒',
        remain: remainKey,
        isWhole,
        count: 0,
        ids: [],
        bottles: [],
        cardNo: b.cardNo || '',
        locker: b.locker || '',
        inUseTableNo: b.inUseTableNo || '',
        storedDate: b.storedDate || fmtDateTime(b.storedAt),
        expireAt: b.expireAt || '',
        daysLeft: Number(b.daysLeft || 0),
        expired: !!b.expired,
      }
      keys.push(k)
    }
    const row = map[k]
    row.count += 1
    row.ids.push(b.id)
    row.bottles.push(b)
    if (Number(b.daysLeft || 0) < row.daysLeft) row.daysLeft = Number(b.daysLeft || 0)
    if (b.expireAt && (!row.expireAt || b.expireAt > row.expireAt)) row.expireAt = b.expireAt
  })
  return keys.map((k) => map[k])
}

// 1.0.11 #12：存酒管理「酒水」里按人员合并展示（整/余分离、到期时间显示最长那个）
interface MergedWineGuestRow {
  key: string
  customerName: string
  phoneTail: string
  remain: number
  count: number
  ids: number[]
  bottles: Api.Wine[]
  storedDate: string
  expireAt: string
  expired: boolean
}
function mergeWineByGuest(bottles: Api.Wine[]): MergedWineGuestRow[] {
  const map: Record<string, MergedWineGuestRow> = {}
  const keys: string[] = []
  bottles.forEach((b) => {
    const rv = Number(b.remain || 0)
    const remainKey = rv >= 100 ? 100 : rv
    const k = `${b.customerPhone || b.phoneTail || ''}::${b.customerName || ''}::${remainKey}::${b.expired ? 1 : 0}`
    if (!map[k]) {
      map[k] = {
        key: k,
        customerName: b.customerName || '客人',
        phoneTail: b.phoneTail || '',
        remain: remainKey,
        count: 0,
        ids: [],
        bottles: [],
        storedDate: b.storedDate || fmtDateTime(b.storedAt),
        expireAt: b.expireAt || '',
        expired: !!b.expired,
      }
      keys.push(k)
    }
    const row = map[k]
    row.count += 1
    row.ids.push(b.id)
    row.bottles.push(b)
    if (b.expireAt && (!row.expireAt || b.expireAt > row.expireAt)) row.expireAt = b.expireAt
  })
  return keys.map((k) => map[k])
}
function isMergedGuestSelected(row: MergedWineGuestRow): boolean {
  return row.ids.length > 0 && row.ids.every((id) => !!selectedIds.value[id])
}
function toggleSelectMergedGuest(row: MergedWineGuestRow) {
  const next = { ...selectedIds.value }
  const allOn = isMergedGuestSelected(row)
  row.ids.forEach((id) => {
    if (allOn) delete next[id]
    else next[id] = true
  })
  selectedIds.value = next
}

function isMergedSelected(row: MergedWineRow): boolean {
  return row.ids.length > 0 && row.ids.every((id) => !!selectedIds.value[id])
}

function toggleSelectMerged(row: MergedWineRow) {
  const next = { ...selectedIds.value }
  const allOn = isMergedSelected(row)
  row.ids.forEach((id) => {
    if (allOn) delete next[id]
    else next[id] = true
  })
  selectedIds.value = next
}

// 1.0.10 今日-8 + Helium P2-9：库存下钻存酒数/取酒数明细按（卡号/客人/桌台/格口/经办/营业日/精确余量）合并精简展示
const mergedDetailRows = computed(() => {
  const m = detailModal.value
  if (!m || !Array.isArray(m.rows)) return []
  const map: Record<string, Api.WineStockDetailRow & { mergeCount: number }> = {}
  const keys: string[] = []
  m.rows.forEach((d) => {
    const rv = d.remain == null ? 100 : Number(d.remain)
    const remainKey = rv >= 100 ? 100 : rv
    const k = `${d.cardNo || ''}::${d.customerName || ''}::${d.phoneTail || ''}::${d.tableNo || ''}::${d.locker || ''}::${d.operatedByName || ''}::${d.bizDate || ''}::${remainKey}`
    if (!map[k]) {
      map[k] = { ...d, remain: remainKey, mergeCount: 0 }
      keys.push(k)
    }
    map[k].mergeCount += 1
  })
  return keys.map((k) => map[k])
})

// 1.0.10 今日-9 + 1.0.11 #13：库存左栏分类筛选 + 右侧商品输入搜索
const stockCat = ref<string>('全部')
const stockQuery = ref<string>('')
const stockCats = computed<string[]>(() => {
  const items = (stockStats.value && stockStats.value.items) || []
  const set: string[] = []
  items.forEach((it) => {
    const cn = String(it.categoryName || '其他')
    if (!set.includes(cn)) set.push(cn)
  })
  return ['全部', ...set]
})
watch(stockCats, (cats) => {
  if (!cats.includes(stockCat.value)) stockCat.value = '全部'
})
const filteredStockItems = computed<Api.WineStockRow[]>(() => {
  const items = (stockStats.value && stockStats.value.items) || []
  const kw = stockQuery.value.trim().toLowerCase()
  return items.filter((it) => {
    if (stockCat.value !== '全部' && String(it.categoryName || '其他') !== stockCat.value) return false
    if (kw && !String(it.productName || '').toLowerCase().includes(kw)) return false
    return true
  })
})

function toggleSelectBottle(id: number) {
  const next = { ...selectedIds.value }
  if (next[id]) delete next[id]
  else next[id] = true
  selectedIds.value = next
}

function groupSelected(bottles: Api.Wine[]): Api.Wine[] {
  return bottles.filter((b) => !!selectedIds.value[b.id])
}

function openGroupTake(title: string, bottles: Api.Wine[]) {
  const picked = groupSelected(bottles)
  const targets = picked.length ? picked : bottles
  if (!targets.length) return showToast('没有可取的酒水', true)
  const expiredBottle = targets.find((b) => b.expired)
  if (expiredBottle) return showToast(`「${expiredBottle.productName}」已过期，请先由店主延期后再取`, true)
  // 校验是否全部属于同一位客人（尤其在「酒水」视图下可能包含多位客人）
  const guestKeys = new Set(targets.map((b) => b.customerPhone || (b.phoneTail + '::' + b.customerName)))
  if (guestKeys.size > 1) {
    return showToast('所选酒水归属多位客人，请勾选同一位客人的酒水一起取', true)
  }
  takeBatchRid.done()
  takeModal.value = { title, bottles: targets, phone: '', busy: false }
}

async function confirmGroupTake() {
  const m = takeModal.value
  if (!m || m.busy) return
  const ph = m.phone.trim()
  if (!/^1\d{10}$/.test(ph)) return showToast('请输入客人完整的 11 位手机号', true)
  if (!live.on) {
    showToast(`演示模式已取出 ${m.bottles.length} 支存酒`)
    takeModal.value = null
    selectedIds.value = {}
    return
  }
  m.busy = true
  try {
    const ids = m.bottles.map((b) => b.id)
    await Api.takeWineBatch(ids, ph, takeBatchRid.get())
    takeBatchRid.done()
    takeModal.value = null
    const nextSel = { ...selectedIds.value }
    ids.forEach((id) => { delete nextSel[id] })
    selectedIds.value = nextSel
    state._wineDirtySeq = (state._wineDirtySeq || 0) + 1
    showToast(`已核验取出 ${ids.length} 支存酒`)
    await Promise.all([fetchManage(), refreshLockers().catch(() => {})])
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) takeBatchRid.done()
    showToast((e && (e.msg || e.message)) || '取酒失败', true)
  } finally {
    if (takeModal.value) takeModal.value.busy = false
  }
}

function openGroupExtend(title: string, bottles: Api.Wine[]) {
  if (!isOwnerUser.value) return showToast('仅店主可操作存酒延期', true)
  const picked = groupSelected(bottles)
  const targets = picked.length ? picked : bottles
  if (!targets.length) return showToast('没有可延期的酒水', true)
  extendBatchRid.done()
  lastExtendBatchKey = ''
  extendModal.value = { title, bottles: targets, days: 30, busy: false }
}

async function confirmGroupExtend() {
  const m = extendModal.value
  if (!m || m.busy) return
  if (!live.on) {
    showToast(`演示模式已延期 ${m.bottles.length} 支（+${m.days} 天）`)
    extendModal.value = null
    selectedIds.value = {}
    return
  }
  const ids = m.bottles.map((b) => b.id)
  const extKey = ids.slice().sort((a, b) => a - b).join(',') + ':' + m.days
  if (extKey !== lastExtendBatchKey) {
    extendBatchRid.done()
    lastExtendBatchKey = extKey
  }
  m.busy = true
  try {
    await Api.extendWineBatch(ids, m.days, extendBatchRid.get())
    extendBatchRid.done()
    lastExtendBatchKey = ''
    extendModal.value = null
    const nextSel = { ...selectedIds.value }
    ids.forEach((id) => { delete nextSel[id] })
    selectedIds.value = nextSel
    state._wineDirtySeq = (state._wineDirtySeq || 0) + 1
    showToast(`已为 ${ids.length} 支存酒延期 ${m.days} 天`)
    await Promise.all([fetchManage(), refreshLockers().catch(() => {})])
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) {
      extendBatchRid.done()
      lastExtendBatchKey = ''
    }
    showToast((e && (e.msg || e.message)) || '延期失败', true)
  } finally {
    if (extendModal.value) extendModal.value.busy = false
  }
}

function openCardDetail(title: string, bottles: Api.Wine[]) {
  if (!bottles.length) return
  cardDetailModal.value = { title, bottles }
}

function onReprintReceipt() {
  const m = cardDetailModal.value
  const cnt = m && Array.isArray(m.bottles) ? m.bottles.length : 0
  showToast(cnt > 0 ? `【补打存酒单】当前实存 ${cnt} 支 · 待对接云打印机` : '补打存酒单功能待对接云打印机')
}

async function loadFilterOptions() {
  if (!live.on) {
    tableOpts.value = Array.from(new Set((state.tables || []).map((t: any) => String(t.no || t.name || '').trim()).filter(Boolean)))
    staffOpts.value = (state.staffs || []).map((s: any, i: number) => ({ id: Number(s.id || i + 1), name: String(s.name || s.nickname || '') })).filter((s: any) => s.name)
    return
  }
  const [tbls, staffs] = await Promise.all([
    Api.getTables().catch(() => []),
    Api.getStaffOptions().catch(() => []),
  ])
  const seenT: string[] = []
  ;(tbls || []).forEach((t: any) => {
    const no = String(t.tableNo || t.no || t.name || '').trim()
    if (no && !seenT.includes(no)) seenT.push(no)
  })
  if (!seenT.length && Array.isArray(state.tables)) {
    state.tables.forEach((t: any) => {
      const no = String(t.no || t.name || '').trim()
      if (no && !seenT.includes(no)) seenT.push(no)
    })
  }
  tableOpts.value = seenT
  staffOpts.value = (staffs || []).map((s: any) => ({ id: Number(s.id), name: String(s.name || '') })).filter((s) => s.id && s.name)
}

function onPickRange(r: StockRange) {
  stockRange.value = r
  if (r === 'custom') {
    if (!stockStart.value) stockStart.value = todayYmd()
    if (!stockEnd.value) stockEnd.value = stockStart.value
  }
  fetchStock()
}

function onPickStockBt(bt: 'all' | 'whole' | 'partial') {
  stockBottleType.value = bt
  fetchStock()
}

watch(mode, (next) => {
  selectedIds.value = {}
  if (next === 'stock') fetchStock()
  else fetchManage()
})

// 取酒 / 延期 / 新存成功后通过显式版本号刷新，避免监听 state.lockers.length 产生多余请求或漏刷延期
watch(() => state._wineDirtySeq, () => {
  if (!live.on) return
  if (mode.value === 'stock') fetchStock()
  else if (manageCanViewAll.value || qPhone.value.trim().length >= 4) fetchManage()
})

onMounted(() => {
  stockStart.value = todayYmd()
  stockEnd.value = stockStart.value
  loadFilterOptions()
  fetchManage()
})
</script>

<template>
  <view class="flex-1 flex flex-col overflow-hidden fade-in bg-[#09090D]" data-qa="lockers-view">
    <view class="px-5 pt-1 pb-2.5 flex items-center justify-between gap-2 border-b border-white/[0.07]" style="padding-right:var(--cap-right, 112px)">
      <view class="flex items-center gap-2 min-w-0">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" data-qa="lockers-back" @click="state.subScreen = null">‹</view>
        <view class="min-w-0">
          <view class="text-sm font-semibold text-[#F4F6FA] truncate">存酒管理</view>
          <view class="text-[10px] text-[#8E93A4] truncate">订单 / 人员 / 酒水 · 批量取酒延期 · 库存明细</view>
        </view>
      </view>
      <view v-if="!manageReadonly" class="lk-add-btn shrink-0" data-qa="lockers-add-btn" @click="openNewLockerModal('新存')">+ 存酒</view>
    </view>

    <!-- 0.9.0 #3 存酒到期唤醒条（有权查看全店存酒时展示） -->
    <view v-if="canViewAllPerm" class="px-4 pt-2.5 shrink-0">
      <view
        class="p-2.5 rounded-2xl flex items-center justify-between gap-2 border"
        :class="wake.none ? 'bg-white/[0.03] border-white/[0.07]' : 'bg-[#C4253D]/15 border-[#C4253D]/40'"
        data-qa="lockers-wake-banner"
        @click="openLockerExpiringModal()"
      >
        <view class="min-w-0 flex-1">
          <view class="flex items-center gap-1.5">
            <view v-if="!wake.none" class="w-1.5 h-1.5 rounded-full bg-[#C4253D] shrink-0"></view>
            <text class="text-xs font-semibold text-[#F4F6FA]">存酒到期唤醒</text>
            <text class="text-[11px] font-mono-num" :class="wake.none ? 'text-[#8E93A4]' : 'text-[#E06478]'">{{ wake.count }} 位待唤醒</text>
          </view>
          <view class="text-[10.5px] text-[#8E93A4] truncate mt-0.5">{{ wake.sub }}</view>
        </view>
        <text class="text-xs shrink-0" :class="wake.none ? 'text-[#9298AA]' : 'text-[#F07D92]'">{{ wake.none ? '查看 ›' : '去唤醒 ›' }}</text>
      </view>
    </view>

    <!-- 顶部分段：按单看 / 按人看 / 按酒看 / 存酒库 -->
    <view class="px-4 py-2 border-b border-white/[0.06] shrink-0 space-y-2">
      <view class="flex items-center gap-1.5">
        <view
          v-for="tb in MODE_TABS"
          :key="tb.key"
          class="lk-tab flex-1 text-center"
          :class="mode === tb.key ? 'lk-tab-on' : ''"
          :data-qa="tb.qa"
          @click="mode = tb.key"
        >{{ tb.label }}</view>
      </view>

      <!-- 模式 A：存取酒查询栏（#7a/d） -->
      <view v-if="mode !== 'stock'" class="space-y-2">
        <view class="flex items-center gap-2">
          <view class="lk-search-box flex-1">
            <text class="lk-search-ico">⌕</text>
            <input
              :value="qPhone"
              type="number"
              maxlength="11"
              class="lk-search-inp font-mono-num"
              :placeholder="manageCanViewAll ? '输客人手机号或后4位' : '输入手机号或后4位查询（必填）'"
              placeholder-style="color:#6E7588;"
              data-qa="wine-phone-input"
              @input="qPhone = val($event)"
              @confirm="fetchManage()"
            />
            <view v-if="qPhone" class="lk-search-clr" @click="qPhone = ''; fetchManage()">✕</view>
          </view>
          <view class="lk-tool-btn lk-tool-btn-red" data-qa="wine-search-btn" @click="fetchManage()">查询</view>
          <view v-if="manageCanViewAll" class="lk-tool-btn" :class="filterOpen || activeFilterCount > 0 ? 'lk-tool-btn-on' : ''" data-qa="wine-filter-toggle" @click="filterOpen = !filterOpen">
            筛选{{ activeFilterCount > 0 ? ' (' + activeFilterCount + ')' : '' }}
          </view>
        </view>

        <!-- 展开全维筛选（#7a + 1.0.9 #15 桌号/营销下拉选择） -->
        <view v-if="filterOpen && manageCanViewAll" class="lk-filter-panel space-y-2" data-qa="wine-filter-panel">
          <view class="grid grid-cols-2 gap-2">
            <input :value="qCustomer" class="lk-finp" placeholder="客户姓名" placeholder-style="color:#6E7588;" @input="qCustomer = val($event)" />
            <input :value="qProduct" class="lk-finp" placeholder="酒水名称" placeholder-style="color:#6E7588;" @input="qProduct = val($event)" />
            <picker mode="selector" :range="tablePickerLabels" :value="tablePickerIdx" @change="onPickManageTable">
              <view class="lk-date-pick font-mono-num" data-qa="wine-filter-table-picker">桌号：{{ qTableNo || '全部桌台' }} ▾</view>
            </picker>
            <view class="lk-date-pick flex items-center justify-between gap-1" data-qa="wine-filter-staff-picker" @click="qStaffDropOpen = !qStaffDropOpen">
              <text class="truncate">营销：{{ selectedStaffLabel }}</text>
              <text class="shrink-0">{{ qStaffDropOpen ? '▴' : '▾' }}</text>
            </view>
          </view>
          <view v-if="qStaffDropOpen" class="p-2 rounded-xl bg-[#09090D] border border-white/[0.1] space-y-1.5" data-qa="wine-filter-staff-drop">
            <view class="flex items-center gap-1.5">
              <input :value="qStaffKw" class="lk-finp flex-1" placeholder="输入营销姓名搜索..." placeholder-style="color:#6E7588;" @input="qStaffKw = val($event)" />
              <view v-if="qStaffId != null || qStaffKw" class="lk-chip" @click="pickManageStaffOption(null)">清空</view>
            </view>
            <view class="flex flex-wrap gap-1.5" style="max-height:110px;overflow-y:auto;">
              <view class="lk-chip" :class="qStaffId == null ? 'lk-chip-on' : ''" @click="pickManageStaffOption(null)">全部营销</view>
              <view v-for="st in filteredManageStaffs" :key="'ms-' + st.id" class="lk-chip" :class="qStaffId === st.id ? 'lk-chip-on' : ''" @click="pickManageStaffOption(st.id)">{{ st.name }}</view>
              <view v-if="!filteredManageStaffs.length" class="text-[10.5px] text-[#6A6E80] py-1">未找到匹配营销</view>
            </view>
          </view>
          <view class="grid grid-cols-2 gap-2 text-[11px]">
            <picker mode="date" :value="qStoredFrom || todayYmd()" @change="qStoredFrom = val($event)">
              <view class="lk-date-pick font-mono-num">存酒起：{{ qStoredFrom || '不限' }}</view>
            </picker>
            <picker mode="date" :value="qStoredTo || todayYmd()" @change="qStoredTo = val($event)">
              <view class="lk-date-pick font-mono-num">存酒止：{{ qStoredTo || '不限' }}</view>
            </picker>
            <picker mode="date" :value="qExpireFrom || todayYmd()" @change="qExpireFrom = val($event)">
              <view class="lk-date-pick font-mono-num">到期起：{{ qExpireFrom || '不限' }}</view>
            </picker>
            <picker mode="date" :value="qExpireTo || todayYmd()" @change="qExpireTo = val($event)">
              <view class="lk-date-pick font-mono-num">到期止：{{ qExpireTo || '不限' }}</view>
            </picker>
          </view>
          <view class="flex items-center justify-between gap-2 pt-1">
            <view class="flex items-center gap-1.5">
              <view
                v-for="bt in BOTTLE_TYPES"
                :key="'mbt-' + bt.key"
                class="lk-chip"
                :class="qBottleType === bt.key ? 'lk-chip-on' : ''"
                @click="qBottleType = bt.key"
              >{{ bt.label }}</view>
            </view>
            <view class="flex items-center gap-1.5">
              <view class="lk-chip" @click="resetManageFilters()">重置</view>
              <view class="lk-chip lk-chip-on" @click="filterOpen = false; fetchManage()">应用</view>
            </view>
          </view>
        </view>
      </view>

      <!-- 模式 B：存酒库时间与整瓶/余瓶筛选（#8a/b/d） -->
      <view v-else class="space-y-2">
        <view class="flex items-center gap-1.5 flex-wrap">
          <view
            v-for="rg in RANGE_TABS"
            :key="rg.key"
            class="lk-chip"
            :class="stockRange === rg.key ? 'lk-chip-on' : ''"
            :data-qa="'wine-stock-range-' + rg.key"
            @click="onPickRange(rg.key)"
          >{{ rg.label }}</view>
        </view>
        <view v-if="stockRange === 'custom'" class="flex items-center gap-2">
          <picker mode="date" :value="stockStart || todayYmd()" class="flex-1" @change="stockStart = val($event); fetchStock()">
            <view class="lk-date-pick font-mono-num">起：{{ stockStart || todayYmd() }}</view>
          </picker>
          <picker mode="date" :value="stockEnd || todayYmd()" class="flex-1" @change="stockEnd = val($event); fetchStock()">
            <view class="lk-date-pick font-mono-num">止：{{ stockEnd || todayYmd() }}</view>
          </picker>
        </view>
        <view class="flex items-center justify-between gap-2">
          <view class="flex items-center gap-1.5">
            <view
              v-for="bt in BOTTLE_TYPES"
              :key="'sbt-' + bt.key"
              class="lk-chip"
              :class="stockBottleType === bt.key ? 'lk-chip-on' : ''"
              :data-qa="'wine-stock-bt-' + bt.key"
              @click="onPickStockBt(bt.key)"
            >{{ bt.label }}</view>
          </view>
          <text v-if="stockStats && stockStats.startDate" class="text-[10px] text-[#7D8498] font-mono-num">
            {{ stockStats.startDate === stockStats.endDate ? stockStats.startDate : (stockStats.startDate + ' ~ ' + stockStats.endDate) }}
          </text>
          <text v-else class="text-[10px] text-[#7D8498]">全历史总存酒库</text>
        </view>
      </view>
    </view>

    <!-- 主内容区 -->
    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
      <view class="px-4 py-3 pb-8 k64-safe-b space-y-2.5">
        <!-- 存取酒管理列表（按单 / 按人 / 按酒） -->
        <template v-if="mode !== 'stock'">
          <view v-if="manageLoading" class="py-10 text-center text-xs text-[#7D8498]">加载中...</view>
          <view v-else-if="manageNeedPhone" class="py-10 text-center space-y-1.5" data-qa="wine-need-phone">
            <view class="text-sm font-medium text-[#CFD6E6]">请输入客人手机号或后 4 位查询</view>
            <view class="text-[11px] text-[#7D8498]">当前岗位未开启「查看全部存酒订单」，仅支持按手机号精确查找取酒</view>
          </view>
          <view v-else-if="!displayedWines.length" class="py-10 text-center text-xs text-[#7D8498]">暂无符合条件的在存酒水</view>

          <!-- 1) 订单（#7b + 1.0.9 #12/#13/#14：点卡片看详情，勾选支持整单或分别取酒/延期） -->
          <template v-else-if="mode === 'order'">
            <view v-for="og in orderGroups" :key="og.key" class="p-3.5 rounded-2xl card-metal space-y-2.5" :data-qa="'wine-order-' + og.key">
              <view class="flex items-center justify-between gap-2 pb-2 border-b border-white/[0.06]" :data-qa="'wine-order-head-' + og.key" @click="openCardDetail(og.customerName + ' · 存酒订单', og.bottles)">
                <view class="min-w-0 flex-1">
                  <view class="flex items-center gap-1.5">
                    <text class="text-[13px] font-semibold text-[#F4F6FA] truncate">{{ og.customerName }}</text>
                    <text class="text-[11px] text-[#9DA4B8] font-mono-num">尾号 {{ og.phoneTail }}</text>
                    <text v-if="og.tableNo" class="lk-badge-silver font-mono-num">{{ og.tableNo }}</text>
                  </view>
                  <view class="text-[10px] text-[#7D8498] font-mono-num mt-0.5">
                    {{ og.cardNo ? ('订单号 ' + og.cardNo + ' · ') : '' }}存入 {{ og.storedDate }} · 共 {{ og.bottles.length }} 支{{ og.maxExpireAt ? (' · 到期 ' + og.maxExpireAt) : '' }}
                  </view>
                </view>
                <text class="text-[10.5px] text-[#8E95A8] shrink-0">详情 ›</text>
              </view>
              <view class="space-y-1.5">
                <view
                  v-for="mr in mergeWineRows(og.bottles)"
                  :key="mr.key"
                  class="lk-bottle-row"
                  :class="isMergedSelected(mr) ? 'lk-bottle-row-on' : ''"
                  :data-qa="'wine-bottle-' + mr.ids[0]"
                  @click.stop="toggleSelectMerged(mr)"
                >
                  <view class="lk-chk" :class="isMergedSelected(mr) ? 'lk-chk-on' : ''">{{ isMergedSelected(mr) ? '✓' : '' }}</view>
                  <view class="min-w-0 flex-1">
                    <view class="flex items-center gap-1.5">
                      <text class="text-xs font-medium text-[#F4F6FA] truncate">{{ mr.productName }}</text>
                      <text class="lk-badge-remain font-mono-num">{{ remainLabel(mr.remain) }}{{ mr.count > 1 ? (' ×' + mr.count) : '' }}</text>
                    </view>
                    <view class="text-[10px] text-[#8E95A8] font-mono-num mt-0.5">
                      {{ mr.locker ? ('格口 ' + mr.locker + ' · ') : '' }}{{ mr.inUseTableNo ? ('在 ' + mr.inUseTableNo + ' 饮用') : (mr.expired ? '已过期' : ('到期 ' + mr.expireAt)) }}
                    </view>
                  </view>
                </view>
              </view>
              <view class="grid grid-cols-2 gap-2 pt-1.5 border-t border-white/[0.06]">
                <view class="lk-act-btn lk-act-btn-primary text-center" :data-qa="'wine-order-take-' + og.key" @click.stop="openGroupTake(og.customerName + ' · 取酒', og.bottles)">
                  {{ groupSelected(og.bottles).length ? ('取酒 (' + groupSelected(og.bottles).length + '支)') : '取酒' }}
                </view>
                <view class="lk-act-btn text-center" :data-qa="'wine-order-extend-' + og.key" @click.stop="openGroupExtend(og.customerName + ' · 延期', og.bottles)">
                  {{ groupSelected(og.bottles).length ? ('延期 (' + groupSelected(og.bottles).length + '支)') : '延期' }}
                </view>
              </view>
            </view>
          </template>

          <!-- 2) 人员（#7d + 1.0.9 #12/#13/#14：点卡片看详情，勾选支持整单或分别取酒/延期） -->
          <template v-else-if="mode === 'person'">
            <view v-for="pg in personGroups" :key="pg.key" class="p-3.5 rounded-2xl card-metal space-y-2.5" :data-qa="'wine-person-' + pg.phoneTail">
              <view class="flex items-center justify-between gap-2 pb-2 border-b border-white/[0.06]" :data-qa="'wine-person-head-' + pg.phoneTail" @click="openCardDetail(pg.customerName + ' · 存酒详情', pg.bottles)">
                <view class="flex items-center gap-2 min-w-0">
                  <text class="text-[13.5px] font-semibold text-[#F4F6FA] truncate">{{ pg.customerName }}</text>
                  <text class="text-[11px] text-[#9DA4B8] font-mono-num">尾号 {{ pg.phoneTail }}</text>
                </view>
                <view class="flex items-center gap-1.5 shrink-0">
                  <text class="text-[11px] text-[#CFD6E6] font-mono-num">共 {{ pg.bottles.length }} 支</text>
                  <text class="text-[10.5px] text-[#8E95A8]">详情 ›</text>
                </view>
              </view>
              <view class="space-y-1.5">
                <view
                  v-for="mr in mergeWineRows(pg.bottles)"
                  :key="mr.key"
                  class="lk-bottle-row"
                  :class="isMergedSelected(mr) ? 'lk-bottle-row-on' : ''"
                  @click.stop="toggleSelectMerged(mr)"
                >
                  <view class="lk-chk" :class="isMergedSelected(mr) ? 'lk-chk-on' : ''">{{ isMergedSelected(mr) ? '✓' : '' }}</view>
                  <view class="min-w-0 flex-1">
                    <view class="flex items-center gap-1.5">
                      <text class="text-xs font-medium text-[#F4F6FA] truncate">{{ mr.productName }}</text>
                      <text class="lk-badge-remain font-mono-num">{{ remainLabel(mr.remain) }}{{ mr.count > 1 ? (' ×' + mr.count) : '' }}</text>
                    </view>
                    <view class="text-[10px] text-[#8E95A8] font-mono-num mt-0.5">
                      存入 {{ mr.storedDate }}{{ mr.locker ? (' · 格口 ' + mr.locker) : '' }}{{ mr.expired ? ' · 已过期' : (' · 剩' + mr.daysLeft + '天') }}
                    </view>
                  </view>
                </view>
              </view>
              <view class="grid grid-cols-2 gap-2 pt-1.5 border-t border-white/[0.06]">
                <view class="lk-act-btn lk-act-btn-primary text-center" @click.stop="openGroupTake(pg.customerName + ' · 取酒', pg.bottles)">
                  {{ groupSelected(pg.bottles).length ? ('取酒 (' + groupSelected(pg.bottles).length + '支)') : '取酒' }}
                </view>
                <view class="lk-act-btn text-center" @click.stop="openGroupExtend(pg.customerName + ' · 延期', pg.bottles)">
                  {{ groupSelected(pg.bottles).length ? ('延期 (' + groupSelected(pg.bottles).length + '支)') : '延期' }}
                </view>
              </view>
            </view>
          </template>

          <!-- 3) 酒水（#7c + 1.0.9 #12/#13：展开勾选支持整组或分别取酒/延期） -->
          <template v-else-if="mode === 'wine'">
            <view v-for="wg in wineGroups" :key="wg.productName" class="rounded-2xl card-metal overflow-hidden" :data-qa="'wine-prod-' + wg.productName">
              <view class="p-3.5 flex items-center justify-between gap-2" @click="expandedWine = expandedWine === wg.productName ? '' : wg.productName">
                <view class="min-w-0 flex-1">
                  <view class="text-[13.5px] font-semibold text-[#F4F6FA] truncate">{{ wg.productName }}</view>
                  <view class="text-[10.5px] text-[#8E95A8] font-mono-num mt-0.5">
                    {{ wg.guestCount }} 位客人 · 整瓶 {{ wg.wholeCount }} · 余瓶 {{ wg.partialCount }}
                  </view>
                </view>
                <view class="flex items-center gap-2 shrink-0">
                  <text class="font-mono-num text-[16px] font-semibold text-[#CFD6E6]">{{ wg.bottles.length }} 支</text>
                  <text class="text-xs text-[#7D8498]">{{ expandedWine === wg.productName ? '▴' : '▾' }}</text>
                </view>
              </view>
              <view v-if="expandedWine === wg.productName" class="px-3.5 pb-3 pt-2 border-t border-white/[0.06] space-y-2">
                <view class="space-y-1.5">
                  <view
                    v-for="gr in mergeWineByGuest(wg.bottles)"
                    :key="gr.key"
                    class="lk-bottle-row"
                    :class="isMergedGuestSelected(gr) ? 'lk-bottle-row-on' : ''"
                    @click.stop="toggleSelectMergedGuest(gr)"
                  >
                    <view class="lk-chk" :class="isMergedGuestSelected(gr) ? 'lk-chk-on' : ''">{{ isMergedGuestSelected(gr) ? '✓' : '' }}</view>
                    <view class="min-w-0 flex-1">
                      <view class="flex items-center gap-1.5">
                        <text class="text-xs font-medium text-[#F4F6FA] truncate">{{ gr.customerName }}</text>
                        <text class="text-[10.5px] text-[#9DA4B8] font-mono-num">尾号 {{ gr.phoneTail }}</text>
                        <text class="lk-badge-remain font-mono-num">{{ remainLabel(gr.remain) }}{{ gr.count > 1 ? (' ×' + gr.count) : '' }}</text>
                      </view>
                      <view class="text-[10px] text-[#8E95A8] font-mono-num mt-0.5">
                        存入 {{ gr.storedDate }} · {{ gr.expired ? '已过期' : ('最长到期 ' + gr.expireAt) }}
                      </view>
                    </view>
                  </view>
                </view>
                <view class="grid grid-cols-2 gap-2 pt-1 border-t border-white/[0.06]">
                  <view class="lk-act-btn lk-act-btn-primary text-center" @click.stop="openGroupTake(wg.productName + ' · 取酒', wg.bottles)">
                    {{ groupSelected(wg.bottles).length ? ('取酒 (' + groupSelected(wg.bottles).length + '支)') : '取酒' }}
                  </view>
                  <view class="lk-act-btn text-center" @click.stop="openGroupExtend(wg.productName + ' · 延期', wg.bottles)">
                    {{ groupSelected(wg.bottles).length ? ('延期 (' + groupSelected(wg.bottles).length + '支)') : '延期' }}
                  </view>
                </view>
              </view>
            </view>
          </template>
        </template>

        <!-- 库存（1.0.10 今日-9：左边竖列分类查询 + 右侧单品存酒状况下钻） -->
        <template v-else>
          <view v-if="stockLoading" class="py-10 text-center text-xs text-[#7D8498]">加载库存统计中...</view>
          <view v-else-if="stockErr" class="py-10 text-center text-xs text-[#E06478]">{{ stockErr }}</view>
          <template v-else-if="stockStats">
            <view v-if="!stockStats.items.length" class="py-8 text-center text-xs text-[#7D8498]">当前筛选条件下无酒水存酒统计</view>
            <view v-else class="flex gap-2.5 items-start">
              <!-- 左列竖排分类 -->
              <view class="shrink-0 space-y-1" style="width:68px;padding-right:8px;border-right:1px solid rgba(255,255,255,0.07);" data-qa="wine-stock-cat-col">
                <view
                  v-for="cn in stockCats"
                  :key="'sc-' + cn"
                  class="px-1.5 py-2 rounded-lg text-[11px] truncate text-center"
                  :class="stockCat === cn ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'"
                  @click="stockCat = cn"
                >{{ cn }}</view>
              </view>
              <!-- 右列单品库存卡（1.0.11 #13 支持输入查找商品） -->
              <view class="flex-1 min-w-0 space-y-2.5">
                <view class="flex items-center gap-1.5">
                  <input :value="stockQuery" class="lk-finp flex-1" placeholder="输入酒水名称查找..." placeholder-style="color:#6E7588;" data-qa="wine-stock-search" @input="stockQuery = val($event)" />
                  <view v-if="stockQuery" class="lk-chip shrink-0" @click="stockQuery = ''">清空</view>
                </view>
                <view v-if="!filteredStockItems.length" class="py-8 text-center text-xs text-[#7D8498]">暂无匹配的存酒商品</view>
                <view v-for="row in filteredStockItems" :key="row.productName" class="p-3 rounded-2xl card-metal space-y-2" :data-qa="'wine-stock-row-' + row.productName">
                  <view class="flex items-center justify-between gap-2">
                    <text class="text-[13px] font-semibold text-[#F4F6FA] truncate">{{ row.productName }}</text>
                    <text class="text-[10.5px] font-mono-num text-[#CFD6E6] shrink-0">在库 {{ row.inStockCount }}（整{{ row.wholeInStock }}/余{{ row.partialInStock }}）</text>
                  </view>
                  <view class="grid grid-cols-4 gap-1.5 text-center font-mono-num">
                    <view class="lk-stat-btn" :data-qa="'wine-drill-store-' + row.productName" @click="openStockDetail('store', row.productName)">
                      <view class="text-[9.5px] text-[#8E95A8]">存酒数 ›</view>
                      <view class="text-xs font-semibold text-[#F4F6FA] mt-0.5">{{ row.storedCount }}</view>
                    </view>
                    <view class="lk-stat-btn" :data-qa="'wine-drill-take-' + row.productName" @click="openStockDetail('take', row.productName)">
                      <view class="text-[9.5px] text-[#8E95A8]">{{ isOwnerUser ? '取酒数 ›' : '取酒数' }}</view>
                      <view class="text-xs font-semibold text-[#CFD6E6] mt-0.5">{{ row.takenCount }}</view>
                    </view>
                    <view class="lk-stat-cell">
                      <view class="text-[9.5px] text-[#8E95A8]">过期受理</view>
                      <view class="text-xs font-semibold text-[#E06478] mt-0.5">{{ row.expiredCount }}</view>
                    </view>
                    <view class="lk-stat-cell">
                      <view class="text-[9.5px] text-[#8E95A8]">可用净增</view>
                      <view class="text-xs font-semibold mt-0.5" :style="row.netDelta >= 0 ? 'color:#CFD6E6;' : 'color:#E06478;'">{{ row.netDelta > 0 ? ('+' + row.netDelta) : row.netDelta }}</view>
                    </view>
                  </view>
                </view>
              </view>
            </view>
          </template>
        </template>
      </view>
    </scroll-view>

    <!-- #8e + 1.0.9 #16 单品存酒/取酒订单明细下钻弹层（含电话/姓名/桌台/营销筛选与取酒桌台号展示） -->
    <view v-if="detailModal" class="lk-modal-mask" data-qa="wine-stock-detail-modal">
      <view class="lk-modal-bg" @touchmove.stop.prevent @click="detailModal = null"></view>
      <view class="relative z-10 w-full sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden">
        <view class="px-5 pt-3 pb-3 flex items-center justify-between border-b border-white/[0.08] shrink-0">
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA] truncate">{{ detailModal.productName }} · {{ detailModal.kind === 'store' ? '存酒明细' : '取酒明细' }}</view>
            <view class="text-[10.5px] text-[#8E95A8] font-mono-num mt-0.5">共 {{ detailModal.rows.length }} 支{{ mergedDetailRows.length < detailModal.rows.length ? ('（合并显示 ' + mergedDetailRows.length + ' 行）') : '' }}</view>
          </view>
          <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-xs text-center shrink-0" @click="detailModal = null">✕</view>
        </view>
        <!-- #16 筛选栏：存酒电话、客人姓名、桌台号（下拉）、营销（下拉） -->
        <view class="px-4 py-2.5 border-b border-white/[0.07] shrink-0 space-y-2" data-qa="wine-stock-detail-filters">
          <view class="grid grid-cols-2 gap-2">
            <input :value="dPhone" type="number" maxlength="11" class="lk-finp font-mono-num" placeholder="存酒电话/后4位" placeholder-style="color:#6E7588;" @input="dPhone = val($event)" @confirm="reloadStockDetail()" />
            <input :value="dCustomer" class="lk-finp" placeholder="客人姓名" placeholder-style="color:#6E7588;" @input="dCustomer = val($event)" @confirm="reloadStockDetail()" />
            <picker mode="selector" :range="tablePickerLabels" :value="dTablePickerIdx" @change="onPickDetailTable">
              <view class="lk-date-pick font-mono-num">桌台：{{ dTableNo || '全部桌台' }} ▾</view>
            </picker>
            <picker mode="selector" :range="staffPickerLabels" :value="dStaffPickerIdx" @change="onPickDetailStaff">
              <view class="lk-date-pick">营销：{{ dStaffLabel }} ▾</view>
            </picker>
          </view>
          <view class="flex items-center justify-end gap-1.5">
            <view class="lk-chip" @click="resetDetailFilters()">重置</view>
            <view class="lk-chip lk-chip-on" @click="reloadStockDetail()">筛选</view>
          </view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
          <view class="p-4 space-y-2 pb-6 k64-safe-b">
            <view v-if="detailModal.loading" class="py-10 text-center text-xs text-[#7D8498]">加载明细中...</view>
            <view v-else-if="!detailModal.rows.length" class="py-10 text-center text-xs text-[#7D8498]">当前条件下暂无{{ detailModal.kind === 'store' ? '存酒' : '取酒' }}记录</view>
            <view v-for="d in mergedDetailRows" :key="d.logId" class="p-3 rounded-xl bg-white/[0.035] border border-white/[0.07] space-y-1">
              <view class="flex items-center justify-between gap-2">
                <view class="flex items-center gap-1.5 min-w-0">
                  <text class="text-xs font-semibold text-[#F4F6FA] truncate">{{ d.customerName || '客人' }}</text>
                  <text class="text-[10.5px] text-[#9DA4B8] font-mono-num">{{ isOwnerUser && d.customerPhone ? d.customerPhone : ('尾号 ' + d.phoneTail) }}</text>
                  <text class="lk-badge-remain font-mono-num">{{ remainLabel(d.remain) }}{{ d.mergeCount > 1 ? (' ×' + d.mergeCount) : '' }}</text>
                </view>
                <text class="text-[10px] text-[#8E95A8] font-mono-num shrink-0">{{ fmtDateTime(d.operatedAt) }}</text>
              </view>
              <view class="text-[10.5px] text-[#9DA4B8] font-mono-num">
                桌台 {{ d.tableNo || '吧台' }}{{ d.marketingName ? (' · 营销 ' + d.marketingName) : '' }}{{ d.cardNo ? (' · 卡号 ' + d.cardNo) : '' }}
              </view>
              <view class="text-[10px] text-[#7D8498] font-mono-num">
                {{ d.locker ? ('格口 ' + d.locker + ' · ') : '' }}经办 {{ d.operatedByName || '—' }}
              </view>
            </view>
          </view>
        </scroll-view>
      </view>
    </view>

    <!-- 1.0.9 #14 存酒订单 / 人员卡片详情抽屉（固定高度 k63-td-tall） -->
    <view v-if="cardDetailModal" class="lk-modal-mask" data-qa="wine-card-detail-modal">
      <view class="lk-modal-bg" @touchmove.stop.prevent @click="cardDetailModal = null"></view>
      <view class="relative z-10 w-full sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden">
        <view class="px-5 pt-3 pb-3 flex items-center justify-between border-b border-white/[0.08] shrink-0">
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA] truncate">{{ cardDetailModal.title }}</view>
            <view class="text-[10.5px] text-[#8E95A8] font-mono-num mt-0.5">共 {{ cardDetailModal.bottles.length }} 支存酒</view>
          </view>
          <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-xs text-center shrink-0" @click="cardDetailModal = null">✕</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
          <view class="p-4 space-y-3 pb-6">
            <view class="p-3.5 rounded-2xl bg-white/[0.035] border border-white/[0.08] space-y-2 text-xs">
              <view class="lk-kv-row"><text class="lk-kv-k">操作台号</text><text class="lk-kv-v font-mono-num">{{ detailSummary(cardDetailModal.bottles).tableNo }}</text></view>
              <view class="lk-kv-row"><text class="lk-kv-k">营销姓名</text><text class="lk-kv-v">{{ detailSummary(cardDetailModal.bottles).marketingName }}</text></view>
              <view class="lk-kv-row"><text class="lk-kv-k">客人姓名</text><text class="lk-kv-v">{{ detailSummary(cardDetailModal.bottles).customerName }}</text></view>
              <view class="lk-kv-row"><text class="lk-kv-k">客人手机号</text><text class="lk-kv-v font-mono-num">{{ detailSummary(cardDetailModal.bottles).phoneDisplay }}</text></view>
              <view class="lk-kv-row"><text class="lk-kv-k">存酒订单号</text><text class="lk-kv-v font-mono-num">{{ detailSummary(cardDetailModal.bottles).cardNo }}</text></view>
              <view class="lk-kv-row"><text class="lk-kv-k">服务员</text><text class="lk-kv-v">{{ detailSummary(cardDetailModal.bottles).waiterName }}</text></view>
              <view class="lk-kv-row"><text class="lk-kv-k">具体存入时间</text><text class="lk-kv-v font-mono-num">{{ detailSummary(cardDetailModal.bottles).storedAt }}</text></view>
              <view class="lk-kv-row"><text class="lk-kv-k">到期时间</text><text class="lk-kv-v font-mono-num">{{ detailSummary(cardDetailModal.bottles).expireAt }}</text></view>
              <view class="lk-kv-row"><text class="lk-kv-k">审核人员</text><text class="lk-kv-v">{{ detailSummary(cardDetailModal.bottles).reviewerName }}</text></view>
            </view>
            <view class="space-y-1.5">
              <view class="text-[11px] text-[#8E95A8] px-1">存酒明细</view>
              <view v-for="mr in mergeWineRows(cardDetailModal.bottles)" :key="'cd-' + mr.key" class="p-3 rounded-xl bg-white/[0.03] border border-white/[0.07] space-y-1">
                <view class="flex items-center justify-between gap-2">
                  <text class="text-xs font-medium text-[#F4F6FA] truncate">{{ mr.productName }}</text>
                  <text class="lk-badge-remain font-mono-num">{{ remainLabel(mr.remain) }}{{ mr.count > 1 ? (' ×' + mr.count) : '' }}</text>
                </view>
                <view class="text-[10px] text-[#8E95A8] font-mono-num">
                  {{ mr.locker ? ('格口 ' + mr.locker + ' · ') : '' }}到期 {{ mr.expireAt }}
                </view>
              </view>
            </view>
          </view>
        </scroll-view>
        <view class="px-5 py-3 border-t border-white/[0.08] shrink-0 k64-safe-b">
          <view class="as-btn w-full py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" data-qa="wine-reprint-btn" @click="onReprintReceipt()">补打存酒单</view>
        </view>
      </view>
    </view>

    <!-- 1.0.9 #13 统一批量/整单取酒抽屉（固定高度 k63-td-tall） -->
    <view v-if="takeModal" class="lk-modal-mask" data-qa="wine-take-batch-modal">
      <view class="lk-modal-bg" @touchmove.stop.prevent @click="!takeModal.busy && (takeModal = null)"></view>
      <view class="relative z-10 w-full sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden">
        <view class="px-5 pt-3 pb-3 flex items-center justify-between border-b border-white/[0.08] shrink-0">
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA] truncate">{{ takeModal.title }}</view>
            <view class="text-[10.5px] text-[#8E95A8] font-mono-num mt-0.5">
              {{ (takeModal.bottles[0] && takeModal.bottles[0].customerName) || '客人' }} · 尾号 {{ (takeModal.bottles[0] && takeModal.bottles[0].phoneTail) || '' }} · 共 {{ takeModal.bottles.length }} 支
            </view>
          </view>
          <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-xs text-center shrink-0" @click="!takeModal.busy && (takeModal = null)">✕</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
          <view class="p-4 space-y-3 pb-6">
            <view class="space-y-1.5">
              <view class="text-[11px] text-[#8E95A8]">核验完整 11 位手机号（防冒领 · 整支取出）</view>
              <view v-if="isOwnerUser && takeModal.bottles[0] && takeModal.bottles[0].customerPhone" class="text-[10.5px] text-[#9DA4B8] font-mono-num">
                店主参考号：{{ takeModal.bottles[0].customerPhone }}
              </view>
              <input
                :value="takeModal.phone"
                type="number"
                maxlength="11"
                placeholder="请输入客人完整 11 位手机号"
                placeholder-style="color:#6E7588;"
                class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.12] font-mono-num text-xs text-[#F3F4F8]"
                data-qa="wine-take-phone-input"
                @input="takeModal.phone = val($event)"
              />
            </view>
            <view class="space-y-1.5">
              <view class="text-[11px] text-[#8E95A8]">本次取出酒水（共 {{ takeModal.bottles.length }} 支）</view>
              <view v-for="b in takeModal.bottles" :key="'tb-' + b.id" class="p-3 rounded-xl bg-white/[0.03] border border-white/[0.07] flex items-center justify-between gap-2">
                <view class="min-w-0 flex-1">
                  <view class="text-xs font-medium text-[#F4F6FA] truncate">{{ b.productName }}</view>
                  <view class="text-[10px] text-[#8E95A8] font-mono-num mt-0.5">{{ b.cardNo ? ('卡号 ' + b.cardNo + ' · ') : '' }}到期 {{ b.expireAt }}</view>
                </view>
                <text class="lk-badge-remain font-mono-num">{{ remainLabel(b.remain) }}</text>
              </view>
            </view>
          </view>
        </scroll-view>
        <view class="px-5 py-3 border-t border-white/[0.08] shrink-0 k64-safe-b">
          <view class="as-btn w-full py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" data-qa="wine-take-confirm-btn" @click="confirmGroupTake()">
            {{ takeModal.busy ? '取酒处理中...' : ('确认取出 ' + takeModal.bottles.length + ' 支') }}
          </view>
        </view>
      </view>
    </view>

    <!-- 1.0.9 #13 统一批量/整单延期抽屉（固定高度 k63-td-tall） -->
    <view v-if="extendModal" class="lk-modal-mask" data-qa="wine-extend-batch-modal">
      <view class="lk-modal-bg" @touchmove.stop.prevent @click="!extendModal.busy && (extendModal = null)"></view>
      <view class="relative z-10 w-full sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden">
        <view class="px-5 pt-3 pb-3 flex items-center justify-between border-b border-white/[0.08] shrink-0">
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA] truncate">{{ extendModal.title }}</view>
            <view class="text-[10.5px] text-[#8E95A8] font-mono-num mt-0.5">共 {{ extendModal.bottles.length }} 支待延期</view>
          </view>
          <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-xs text-center shrink-0" @click="!extendModal.busy && (extendModal = null)">✕</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
          <view class="p-4 space-y-3 pb-6">
            <view class="space-y-1.5">
              <view class="text-[11px] text-[#8E95A8]">选择延期天数（过期瓶从今日营业日起算）</view>
              <view class="grid grid-cols-4 gap-2">
                <view
                  v-for="d in EXTEND_DAYS_OPTS"
                  :key="'ext-' + d"
                  class="as-btn py-2.5 rounded-xl text-xs font-mono-num text-center"
                  :class="extendModal.days === d ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'"
                  @click="extendModal.days = d"
                >+{{ d }}天</view>
              </view>
            </view>
            <view class="space-y-1.5">
              <view class="text-[11px] text-[#8E95A8]">本次延期酒水（共 {{ extendModal.bottles.length }} 支）</view>
              <view v-for="b in extendModal.bottles" :key="'eb-' + b.id" class="p-3 rounded-xl bg-white/[0.03] border border-white/[0.07] flex items-center justify-between gap-2">
                <view class="min-w-0 flex-1">
                  <view class="text-xs font-medium text-[#F4F6FA] truncate">{{ b.productName }}</view>
                  <view class="text-[10px] text-[#8E95A8] font-mono-num mt-0.5">当前到期 {{ b.expireAt }}{{ b.expired ? '（已过期）' : '' }}</view>
                </view>
                <text class="lk-badge-remain font-mono-num">{{ remainLabel(b.remain) }}</text>
              </view>
            </view>
          </view>
        </scroll-view>
        <view class="px-5 py-3 border-t border-white/[0.08] shrink-0 k64-safe-b">
          <view class="as-btn w-full py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" data-qa="wine-extend-confirm-btn" @click="confirmGroupExtend()">
            {{ extendModal.busy ? '延期处理中...' : ('确认延期 +' + extendModal.days + ' 天') }}
          </view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.lk-add-btn {
  padding: 6px 12px;
  border-radius: 999px;
  background: linear-gradient(135deg, #C4253D 0%, #8C1327 100%);
  color: #FFFFFF;
  font-size: 11.5px;
  font-weight: 600;
}
.lk-tab {
  padding: 6px 8px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.045);
  border: 0.5px solid rgba(255, 255, 255, 0.08);
  color: #9DA4B8;
  font-size: 11.5px;
}
.lk-tab-on {
  background: rgba(196, 37, 61, 0.24);
  border-color: rgba(224, 100, 120, 0.55);
  color: #FFF5F7;
  font-weight: 600;
}
.lk-search-box {
  height: 34px;
  padding: 0 10px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.055);
  border: 0.5px solid rgba(255, 255, 255, 0.10);
  display: flex;
  align-items: center;
  gap: 6px;
}
.lk-search-ico {
  font-size: 13px;
  color: #7D8498;
  flex-shrink: 0;
}
.lk-search-inp {
  flex: 1;
  min-width: 0;
  font-size: 12px;
  color: #F4F6FA;
}
.lk-search-clr {
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.12);
  color: #CFD6E6;
  font-size: 9px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.lk-tool-btn {
  height: 34px;
  padding: 0 11px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.055);
  border: 0.5px solid rgba(255, 255, 255, 0.10);
  color: #CFD6E6;
  font-size: 11px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.lk-tool-btn-on {
  background: rgba(196, 37, 61, 0.22);
  border-color: rgba(224, 100, 120, 0.48);
  color: #FFF5F7;
}
.lk-tool-btn-red {
  background: rgba(207, 214, 230, 0.14);
  border-color: rgba(207, 214, 230, 0.24);
  color: #F4F6FA;
  font-weight: 500;
}
.lk-filter-panel {
  padding: 10px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.035);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
}
.lk-finp {
  height: 32px;
  padding: 0 9px;
  border-radius: 9px;
  background: rgba(255, 255, 255, 0.055);
  border: 0.5px solid rgba(255, 255, 255, 0.10);
  font-size: 11.5px;
  color: #F4F6FA;
}
.lk-date-pick {
  height: 30px;
  padding: 0 9px;
  border-radius: 9px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
  color: #CFD6E6;
  display: flex;
  align-items: center;
  font-size: 10.5px;
}
.lk-chip {
  padding: 4px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
  color: #CFD6E6;
  font-size: 11px;
}
.lk-chip-on {
  background: rgba(196, 37, 61, 0.24);
  border-color: rgba(224, 100, 120, 0.55);
  color: #FFF5F7;
  font-weight: 600;
}
.lk-badge-silver {
  font-size: 9.5px;
  padding: 1px 6px;
  border-radius: 5px;
  background: rgba(255, 255, 255, 0.09);
  color: #CFD6E6;
}
.lk-badge-remain {
  font-size: 9.5px;
  padding: 1px 6px;
  border-radius: 5px;
  background: rgba(166, 208, 255, 0.14);
  color: #A6D0FF;
  flex-shrink: 0;
}
.lk-bottle-row {
  padding: 9px 10px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.03);
  border: 0.5px solid rgba(255, 255, 255, 0.06);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.lk-bottle-row-on {
  background: rgba(196, 37, 61, 0.12);
  border-color: rgba(224, 100, 120, 0.42);
}
.lk-chk {
  width: 18px;
  height: 18px;
  border-radius: 5px;
  border: 1px solid rgba(207, 214, 230, 0.35);
  background: rgba(255, 255, 255, 0.04);
  color: #FFFFFF;
  font-size: 11px;
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.lk-chk-on {
  background: #C4253D;
  border-color: #E06478;
}
.lk-act-btn {
  padding: 8px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.06);
  border: 0.5px solid rgba(255, 255, 255, 0.12);
  color: #CFD6E6;
  font-size: 11.5px;
  font-weight: 500;
}
.lk-act-btn-primary {
  background: linear-gradient(135deg, #C4253D 0%, #8C1327 100%);
  border-color: rgba(224, 100, 120, 0.55);
  color: #FFFFFF;
  font-weight: 600;
}
.lk-kv-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding-bottom: 6px;
  border-bottom: 0.5px solid rgba(255, 255, 255, 0.05);
}
.lk-kv-row:last-child {
  padding-bottom: 0;
  border-bottom: none;
}
.lk-kv-k {
  color: #8E95A8;
  font-size: 11px;
  flex-shrink: 0;
}
.lk-kv-v {
  color: #F4F6FA;
  font-size: 11.5px;
  text-align: right;
  word-break: break-all;
}
.lk-take-pill {
  padding: 4px 11px;
  border-radius: 999px;
  background: rgba(196, 37, 61, 0.20);
  border: 0.5px solid rgba(224, 100, 120, 0.45);
  color: #FFF5F7;
  font-size: 11px;
  font-weight: 500;
  flex-shrink: 0;
}
.lk-stat-btn {
  padding: 7px 4px;
  border-radius: 10px;
  background: rgba(207, 214, 230, 0.08);
  border: 0.5px solid rgba(207, 214, 230, 0.22);
}
.lk-stat-cell {
  padding: 7px 4px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.025);
  border: 0.5px solid rgba(255, 255, 255, 0.06);
}
.lk-modal-mask {
  position: fixed;
  inset: 0;
  z-index: 70;
  display: flex;
  flex-direction: column;
  justify-content: flex-end;
}
.lk-modal-bg {
  position: absolute;
  inset: 0;
  background: rgba(0, 0, 0, 0.80);
}
</style>
