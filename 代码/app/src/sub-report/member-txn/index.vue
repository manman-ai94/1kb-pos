<script setup lang="ts">
// 1.4.0 Slice 4 · #9 会员交易记录独立页（sub-report 分包，0 占主包体积）
// 支持类型分栏（全部/充值/消费/退撤）、金额区间 |principalDelta+giftDelta|、多维筛选、
// 充值卡片直显赠金与积分、点击消费/充值卡片看交易后总余额/本金/赠金(/积分)快照及历史桌单明细、undoStatus=1 显「撤回退款中」
import { computed, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import { getSession, me, view } from '@/utils/session'
import { isMoneyMasked, enforceColdStartPublicLock } from '@/utils/devicePrefs'
import { loadMe } from '@/api/bar/auth'
import { queryMemberTxns, memberTopupUndo, type MemberTxnQueryRow } from '@/api/bar/member'
import { getOrder, getStaffOptions, getTables } from '@/api/bar/tables'
import { fmtFen, shiftYmd, bizTodayYmd, diffDaysYmd } from '../api/report'

type TxnTypeFilter = 'all' | 'topup' | 'spend' | 'revoke'
type DatePreset = 'today' | 'yesterday' | 'week7' | 'month30' | 'custom'

const TYPE_TABS: { id: TxnTypeFilter; label: string }[] = [
  { id: 'all', label: '全部' },
  { id: 'topup', label: '充值' },
  { id: 'spend', label: '消费' },
  { id: 'revoke', label: '退/撤' },
]

const DATE_PRESETS: { id: DatePreset; label: string }[] = [
  { id: 'today', label: '今日' },
  { id: 'yesterday', label: '昨日' },
  { id: 'week7', label: '近7天' },
  { id: 'month30', label: '近30天' },
]

const loading = ref(false)
const errMsg = ref('')
const rows = ref<MemberTxnQueryRow[]>([])
const filterOpen = ref(false)

const txnType = ref<TxnTypeFilter>('all')
const datePreset = ref<DatePreset>('week7')
const startDate = ref(shiftYmd(bizTodayYmd(), -6))
const endDate = ref(bizTodayYmd())
const appliedStartDate = ref(startDate.value)
const appliedEndDate = ref(endDate.value)
const minAmountStr = ref('')
const maxAmountStr = ref('')
const customerName = ref('')
const phone = ref('')
const tableNo = ref('')
const staffId = ref(0)
const waiterName = ref('')
const productName = ref('')

const tableList = ref<string[]>([])
const staffList = ref<{ id: number; name: string }[]>([])

// 交易详情弹层（覆盖消费、充值、退回卡、撤回充值、积分调整、期初迁入）
const detailRow = ref<MemberTxnQueryRow | null>(null)
const detailOrder = ref<any>(null)
const detailOrderLoading = ref(false)
const detailOrderErr = ref('')
const continuingUndo = ref(false)

const canContinueMemberUndo = computed<boolean>(() =>
  me.loaded && !me.readOnly && (me.owner || !!(me.perms && me.perms.canRefund && me.perms.canCash)),
)

async function onContinueUndoingDetail() {
  const row = detailRow.value
  if (!row || !row.id || continuingUndo.value) return
  if (!canContinueMemberUndo.value) {
    toast('需店主或具备退款与收银权限')
    return
  }
  continuingUndo.value = true
  try {
    await memberTopupUndo(row.id, '会员流水页继续通道退款', `mtxn-undo-${row.id}`)
    toast('通道原路退款已完成')
    detailRow.value = null
    await doQuery()
  } catch (e: any) {
    toast((e && e.message) || '继续退款失败，请稍后重试')
    await doQuery()
  } finally {
    continuingUndo.value = false
  }
}

let querySeq = 0
let detailSeq = 0
let skipNextShow = false
let metaLoaded = false
let explicitDateLocked = false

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

function hasMemberTxnAccess(): boolean {
  if (!me.loaded) return true
  // Helium L3 P1-1：严守公用平板 view.ownOrPhone 锁屏红线，防止公用平板未解锁泄露全店会员手机号与流水快照
  if (!view.ownOrPhone) return false
  const memberOn = me.modules.includes('member') || me.modulesOff.includes('member')
  if (!memberOn) return false
  if (me.owner || me.readOnly) return true
  if (!me.perms || !me.perms.canCash) return false
  const wb = me.perms.extPerms && Array.isArray(me.perms.extPerms.workbenchModules)
    ? me.perms.extPerms.workbenchModules
    : null
  if (wb !== null && !wb.includes('member_txn')) return false
  return true
}

const accessDenied = computed(() => me.loaded && !hasMemberTxnAccess())
const hideTopupAmt = computed<boolean>(() => !me.owner && !!(me.perms && me.perms.extPerms && me.perms.extPerms.hideTopupAmount))
const hideOrderAmt = computed<boolean>(() => !me.owner && !!(me.perms && me.perms.extPerms && me.perms.extPerms.hideOrderAmount))
const hideAnyAmt = computed<boolean>(() => hideTopupAmt.value || hideOrderAmt.value)
const effectiveToday = computed(() => (me.bizDate && /^\d{4}-\d{2}-\d{2}$/.test(me.bizDate) ? me.bizDate : bizTodayYmd()))

const tableOptions = computed<string[]>(() => ['全部桌台', ...tableList.value])
const tablePickIdx = computed<number>(() => {
  if (!tableNo.value) return 0
  const i = tableOptions.value.indexOf(tableNo.value)
  return i >= 0 ? i : 0
})
const staffOptions = computed<{ id: number; label: string }[]>(() => [
  { id: 0, label: '全部营销' },
  ...staffList.value.map((s) => ({ id: s.id, label: s.name })),
])
const staffLabels = computed<string[]>(() => staffOptions.value.map((s) => s.label))
const staffPickIdx = computed<number>(() => {
  const i = staffOptions.value.findIndex((s) => s.id === staffId.value)
  return i >= 0 ? i : 0
})

const activeFilterCount = computed<number>(() => {
  let n = 0
  if (!hideAnyAmt.value && minAmountStr.value.trim()) n++
  if (!hideAnyAmt.value && maxAmountStr.value.trim()) n++
  if (customerName.value.trim()) n++
  if (phone.value.trim()) n++
  if (tableNo.value) n++
  if (staffId.value > 0) n++
  if (waiterName.value.trim()) n++
  if (productName.value.trim()) n++
  return n
})

function goBack() {
  const pages = typeof getCurrentPages === 'function' ? getCurrentPages() : []
  if (pages.length > 1) {
    uni.navigateBack({ fail: () => uni.reLaunch({ url: '/pages/live62/index' }) })
    return
  }
  uni.reLaunch({ url: '/pages/live62/index' })
}

function toast(title: string) {
  uni.showToast({ title, icon: 'none', duration: 2200 })
}

function money(fen: number | null | undefined, signed = false): string {
  if (isMoneyMasked.value) return '••••'
  return fmtFen(fen, signed)
}

function val(e: any): string {
  return String((e && e.detail && e.detail.value) || '')
}

function onPickTable(e: any) {
  const idx = Number((e && e.detail && e.detail.value) || 0)
  tableNo.value = idx > 0 ? (tableOptions.value[idx] || '') : ''
}

function onPickStaff(e: any) {
  const idx = Number((e && e.detail && e.detail.value) || 0)
  const hit = staffOptions.value[idx]
  staffId.value = hit ? hit.id : 0
}

function txnTypeLabel(t: number): string {
  if (t === 1) return '充值'
  if (t === 2) return '消费'
  if (t === 3) return '退回卡'
  if (t === 4) return '撤回充值'
  if (t === 5) return '积分调整'
  if (t === 6) return '期初迁入'
  return '记录'
}

function payMethodLabel(m: number | null, name?: string | null): string {
  if (name && String(name).trim()) return String(name).trim()
  if (m === 1) return '微信'
  if (m === 2) return '支付宝'
  if (m === 3) return '现金'
  if (m === 4) return '团购'
  if (m === 5) return '会员卡'
  if (m === 90) return '自定义支付'
  return ''
}

function fmtTime(raw: any): string {
  if (!raw) return ''
  const p = (n: number) => String(n).padStart(2, '0')
  if (Array.isArray(raw) && raw.length >= 5) {
    return `${p(Number(raw[1]))}-${p(Number(raw[2]))} ${p(Number(raw[3]))}:${p(Number(raw[4]))}`
  }
  if (typeof raw === 'string' && raw.length >= 16) return raw.slice(5, 16).replace('T', ' ')
  const d = new Date(Number(raw))
  if (Number.isNaN(d.getTime())) return ''
  return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

function isRowAmountMasked(r: MemberTxnQueryRow): boolean {
  if (r.amountMasked) return true
  if (hideTopupAmt.value && (r.type === 1 || r.type === 4 || r.type === 6)) return true
  if (hideOrderAmt.value && (r.type === 2 || r.type === 3)) return true
  return false
}

function isRowBalanceMasked(r: MemberTxnQueryRow): boolean {
  return !!r.balanceMasked || hideAnyAmt.value
}

function isDetailOrderMasked(): boolean {
  return hideOrderAmt.value || !!(detailOrder.value && detailOrder.value.amountMasked)
}

function deltaText(r: MemberTxnQueryRow): string {
  if (r.type === 5) {
    const pd = Number(r.pointsDelta || 0)
    return `${pd >= 0 ? '+' : ''}${pd} 积分`
  }
  if (isRowAmountMasked(r)) return '--'
  const sum = Number(r.principalDelta || 0) + Number(r.giftDelta || 0)
  return money(sum, true)
}

function isNeg(r: MemberTxnQueryRow): boolean {
  if (r.type === 5) return Number(r.pointsDelta || 0) < 0
  return r.type === 2 || r.type === 4
}

function isUndoing(r: MemberTxnQueryRow): boolean {
  return Number(r.undoStatus || 0) === 1
}

function isUndone(r: MemberTxnQueryRow): boolean {
  return Number(r.undoStatus || 0) === 2 || !!r.undone
}

function showPointsInDetail(r: MemberTxnQueryRow): boolean {
  return r.type === 1 || r.type === 4 || r.type === 5 || r.type === 6
}

// Helium L3 P1-2 & Carbon P2-2：纯字符串精确元转分（最多 2 位小数、禁科学计数法与负数、严守 32 位整分上界防溢出）
const MAX_FILTER_FEN = 2147483647
function parseYuanToFen(raw: string): number | null {
  const s = raw.trim()
  if (!s) return null
  const m = /^(\d{1,8})(?:\.(\d{1,2}))?$/.exec(s)
  if (!m) return -1
  const intPart = parseInt(m[1], 10)
  const decPart = m[2] ? parseInt(m[2].padEnd(2, '0'), 10) : 0
  const fen = intPart * 100 + decPart
  if (!Number.isSafeInteger(fen) || fen < 0 || fen > MAX_FILTER_FEN) return -1
  return fen
}

async function ensureReady(): Promise<'ok' | 'denied' | 'redirect' | 'error'> {
  if (!getSession()) {
    uni.reLaunch({ url: '/pages/login/index' })
    return 'redirect'
  }
  if (!me.loaded) {
    try {
      await loadMe()
    } catch (_) {
      return 'error'
    }
    if (!me.loaded) return 'error'
    enforceColdStartPublicLock(me.shopId, me.userId)
    if (me.mustChangePassword) {
      uni.reLaunch({ url: '/pages/password/index?first=1' })
      return 'redirect'
    }
  }
  return hasMemberTxnAccess() ? 'ok' : 'denied'
}

async function loadFilterOptions() {
  if (metaLoaded) return
  metaLoaded = true
  try {
    const [tbls, staffs] = await Promise.all([
      getTables().catch(() => []),
      getStaffOptions().catch(() => []),
    ])
    const tSet = new Set<string>()
    ;(Array.isArray(tbls) ? tbls : []).forEach((t: any) => {
      const no = String((t && (t.tableNo || t.no)) || '').trim()
      if (no) tSet.add(no)
    })
    tableList.value = Array.from(tSet)
    const sOut: { id: number; name: string }[] = []
    const seen = new Set<number>()
    ;(Array.isArray(staffs) ? staffs : []).forEach((s: any) => {
      const id = Number(s && (s.id || s.userId))
      const nm = String((s && (s.name || s.nickname)) || '').trim()
      if (id > 0 && nm && !seen.has(id)) {
        seen.add(id)
        sOut.push({ id, name: nm })
      }
    })
    staffList.value = sOut
  } catch (_) {}
}

function pickDatePreset(p: DatePreset) {
  datePreset.value = p
  const t = effectiveToday.value
  if (p === 'today') {
    startDate.value = t
    endDate.value = t
  } else if (p === 'yesterday') {
    const y = shiftYmd(t, -1)
    startDate.value = y
    endDate.value = y
  } else if (p === 'week7') {
    startDate.value = shiftYmd(t, -6)
    endDate.value = t
  } else if (p === 'month30') {
    startDate.value = shiftYmd(t, -29)
    endDate.value = t
  }
  doQuery()
}

function onPickStart(e: any) {
  const v = val(e).trim()
  if (!v) return
  const nextEnd = !endDate.value || endDate.value < v ? v : endDate.value
  if (diffDaysYmd(v, nextEnd) > 31) {
    toast('单次查询时间跨度最多 31 天')
    return
  }
  datePreset.value = 'custom'
  startDate.value = v
  endDate.value = nextEnd
}

function onPickEnd(e: any) {
  const v = val(e).trim()
  if (!v) return
  const nextStart = startDate.value || v
  if (v < nextStart) {
    toast('结束日期不能早于开始日期')
    return
  }
  if (diffDaysYmd(nextStart, v) > 31) {
    toast('单次查询时间跨度最多 31 天')
    return
  }
  datePreset.value = 'custom'
  startDate.value = nextStart
  endDate.value = v
}

function selectType(next: TxnTypeFilter) {
  if (txnType.value === next) return
  txnType.value = next
  doQuery()
}

async function doQuery() {
  const minFen = hideAnyAmt.value ? null : parseYuanToFen(minAmountStr.value)
  const maxFen = hideAnyAmt.value ? null : parseYuanToFen(maxAmountStr.value)
  if (minFen === -1 || maxFen === -1) {
    toast('请输入有效非负金额（最多2位小数，上限2147万元）')
    return
  }
  if (minFen !== null && maxFen !== null && minFen > maxFen) {
    toast('最小金额不能大于最大金额')
    return
  }
  if (startDate.value && endDate.value && diffDaysYmd(startDate.value, endDate.value) > 31) {
    toast('单次查询时间跨度最多 31 天')
    return
  }

  const seq = ++querySeq
  loading.value = true
  errMsg.value = ''
  const ready = await ensureReady()
  if (seq !== querySeq) return
  if (ready === 'redirect' || ready === 'denied') {
    loading.value = false
    return
  }
  if (ready === 'error') {
    loading.value = false
    errMsg.value = '账号权限同步失败，请点击重试'
    return
  }
  // 1.5.0 #11：冷启动 loadMe 回来后，若用户未显式指定日期，自动将默认近 7 天上限对齐至后端 me.bizDate
  if (!explicitDateLocked && datePreset.value === 'week7') {
    const t = effectiveToday.value
    if (t && endDate.value !== t) {
      startDate.value = shiftYmd(t, -6)
      endDate.value = t
    }
  }
  loadFilterOptions()

  const reqStart = startDate.value
  const reqEnd = endDate.value
  try {
    const params: Record<string, any> = { txnType: txnType.value }
    if (reqStart) params.startDate = reqStart
    if (reqEnd) params.endDate = reqEnd
    if (!hideAnyAmt.value && minFen !== null) params.minAmountFen = minFen
    if (!hideAnyAmt.value && maxFen !== null) params.maxAmountFen = maxFen
    if (customerName.value.trim()) params.customerName = customerName.value.trim()
    if (phone.value.trim()) params.phone = phone.value.trim()
    if (tableNo.value) params.tableNo = tableNo.value
    if (staffId.value > 0) params.staffId = staffId.value
    if (waiterName.value.trim()) params.waiterName = waiterName.value.trim()
    if (productName.value.trim()) params.productName = productName.value.trim()
    const list = await queryMemberTxns(params)
    if (seq !== querySeq) return
    appliedStartDate.value = reqStart
    appliedEndDate.value = reqEnd
    rows.value = Array.isArray(list) ? list : []
  } catch (e: any) {
    if (seq !== querySeq) return
    const msg = (e && (e.msg || e.message)) || '会员交易记录加载失败，请重试'
    errMsg.value = msg
    if (rows.value.length) toast(msg)
  } finally {
    if (seq === querySeq) loading.value = false
  }
}

function resetFilters() {
  const t = effectiveToday.value
  txnType.value = 'all'
  datePreset.value = 'week7'
  startDate.value = shiftYmd(t, -6)
  endDate.value = t
  minAmountStr.value = ''
  maxAmountStr.value = ''
  customerName.value = ''
  phone.value = ''
  tableNo.value = ''
  staffId.value = 0
  waiterName.value = ''
  productName.value = ''
  doQuery()
}

async function openDetail(r: MemberTxnQueryRow) {
  detailRow.value = r
  detailOrder.value = null
  detailOrderErr.value = ''
  const seq = ++detailSeq
  if (!r.orderId) {
    detailOrderLoading.value = false
    return
  }
  detailOrderLoading.value = true
  try {
    const ord = await getOrder(r.orderId)
    if (seq !== detailSeq) return
    detailOrder.value = ord
  } catch (e: any) {
    if (seq !== detailSeq) return
    detailOrder.value = null
    detailOrderErr.value = (e && (e.msg || e.message)) || '订单明细加载失败'
  } finally {
    if (seq === detailSeq) detailOrderLoading.value = false
  }
}

// 1.5.0 #5：关联消费桌单明细仅展示含有效消费的批次与消费商品行（剔除套餐子杯、赠品、例送、会员券、邻桌赠酒、全退品；按品刷卡仅展示对应商品）
function itemChargedQty(it: any): number {
  if (!it) return 0
  if (Number(it.kind || 0) !== 0) return 0
  if (it.openGift || it.memberCoupon) return 0
  if (it.crossFrom && String(it.crossFrom).trim()) return 0
  const qty = Number(it.quantity) || 0
  const voidQty = Number(it.voidQuantity) || 0
  const left = Math.max(0, qty - voidQty)
  if (left <= 0) return 0
  const giftQty = Math.min(Number(it.giftQuantity) || 0, left)
  return Math.max(0, left - giftQty)
}

function itemConsumeNetFen(it: any): number {
  const charged = itemChargedQty(it)
  if (charged <= 0) return 0
  const gross = it.amount != null ? Number(it.amount) : (Number(it.unitPrice) || 0) * charged
  return Math.max(0, gross - (Number(it.promoOff) || 0) - (Number(it.memberPriceOff) || 0))
}

const detailBatches = computed<any[]>(() => {
  const d = detailOrder.value
  const row = detailRow.value
  if (!d || !Array.isArray(d.batches)) return []
  const paidIds = row && (row.type === 2 || row.type === 3) && Array.isArray(row.paidItemIds)
    ? new Set(row.paidItemIds.map((x: any) => Number(x)))
    : null
  const out: any[] = []
  for (const b of d.batches) {
    if (!b || b.prepayCanceled) continue
    const consumeItems = (b.items || [])
      .map((it: any) => {
        const cq = itemChargedQty(it)
        if (cq <= 0) return null
        if (paidIds && !paidIds.has(Number(it.id))) return null
        return {
          ...it,
          _chargedQty: cq,
          _consumeAmount: itemConsumeNetFen(it),
        }
      })
      .filter(Boolean)
    if (consumeItems.length > 0) {
      out.push({ ...b, _consumeItems: consumeItems })
    }
  }
  return out
})

onLoad((opts: any) => {
  const t = effectiveToday.value
  explicitDateLocked = !!(opts && (opts.startDate || opts.endDate))
  startDate.value = (opts && opts.startDate) ? String(opts.startDate).trim() : shiftYmd(t, -6)
  endDate.value = (opts && opts.endDate) ? String(opts.endDate).trim() : t
  appliedStartDate.value = startDate.value
  appliedEndDate.value = endDate.value
  if (opts && (opts.txnType === 'topup' || opts.txnType === 'spend' || opts.txnType === 'revoke')) {
    txnType.value = opts.txnType
  }
  if (opts && opts.phone) phone.value = String(opts.phone).trim()
  skipNextShow = true
  doQuery()
})

onShow(() => {
  if (skipNextShow) {
    skipNextShow = false
    return
  }
  doQuery()
})
</script>

<template>
  <view class="mt-page" data-qa="report-member-txn-page">
    <!-- 顶部栏 -->
    <view class="mt-head" :style="'padding-top:' + headPad + 'px;padding-right:' + Math.max(16, capRight) + 'px;'">
      <view class="mt-head-row">
        <view class="mt-head-l">
          <view class="mt-back" data-qa="member-txn-back" @click="goBack">‹</view>
          <view class="mt-title-wrap">
            <text class="mt-title">会员交易记录</text>
            <text class="mt-sub mt-mono">{{ rows.length >= 200 ? '已达单页上限 200 条 · 建议缩小条件' : ('共 ' + rows.length + ' 条 · 点卡片看余额快照与详情') }}</text>
          </view>
        </view>
        <view
          v-if="!accessDenied"
          class="mt-filter-btn"
          :class="filterOpen || activeFilterCount > 0 ? 'mt-filter-btn-on' : ''"
          data-qa="member-txn-filter-toggle"
          @click="filterOpen = !filterOpen"
        >
          <text>{{ filterOpen ? '收起筛选 ▴' : (activeFilterCount > 0 ? '筛选 (' + activeFilterCount + ') ▾' : '多维筛选 ▾') }}</text>
        </view>
      </view>
    </view>

    <!-- 无权拦截 -->
    <view v-if="accessDenied" class="mt-denied" data-qa="member-txn-denied">
      <text class="mt-denied-t">暂无会员交易记录查看权限</text>
      <text class="mt-denied-d">请确认门店已开通会员储值、当前职位已开启收银与交易记录权限，且公用平板已解锁</text>
      <view class="mt-denied-btn" @click="goBack">返回上一页</view>
    </view>

    <template v-else>
      <!-- 类型快切 + 日期范围摘要 -->
      <view class="mt-tabs-bar">
        <view class="mt-type-pills">
          <view
            v-for="tb in TYPE_TABS"
            :key="tb.id"
            class="mt-type-pill"
            :class="txnType === tb.id ? 'mt-type-on' : ''"
            :data-qa="'member-txn-type-' + tb.id"
            @click="selectType(tb.id)"
          >{{ tb.label }}</view>
        </view>
        <text class="mt-range-lbl mt-mono">{{ appliedStartDate === appliedEndDate ? appliedStartDate : (appliedStartDate.slice(5) + ' ~ ' + appliedEndDate.slice(5)) }}</text>
      </view>

      <!-- 可折叠多维筛选面板（含金额区间 #9a） -->
      <view v-if="filterOpen" class="mt-panel" data-qa="member-txn-filter-panel">
        <view class="mt-presets">
          <view
            v-for="p in DATE_PRESETS"
            :key="p.id"
            class="mt-preset"
            :class="datePreset === p.id ? 'mt-preset-on' : ''"
            :data-qa="'member-txn-date-' + p.id"
            @click="pickDatePreset(p.id)"
          >{{ p.label }}</view>
        </view>

        <view class="mt-grid-2">
          <picker mode="date" :value="startDate" :end="effectiveToday" @change="onPickStart">
            <view class="mt-field mt-mono">
              <text class="mt-field-k">起</text>
              <text class="mt-field-v">{{ startDate }}</text>
            </view>
          </picker>
          <picker mode="date" :value="endDate" :start="startDate" :end="effectiveToday" @change="onPickEnd">
            <view class="mt-field mt-mono">
              <text class="mt-field-k">止</text>
              <text class="mt-field-v">{{ endDate }}</text>
            </view>
          </picker>
        </view>

        <view v-if="!hideAnyAmt" class="mt-grid-2">
          <input
            :value="minAmountStr"
            type="digit"
            placeholder="最小金额 (元)"
            placeholder-style="color:#6A6E80"
            class="mt-input mt-mono"
            data-qa="member-txn-min-amt"
            @input="minAmountStr = val($event)"
          />
          <input
            :value="maxAmountStr"
            type="digit"
            placeholder="最大金额 (元)"
            placeholder-style="color:#6A6E80"
            class="mt-input mt-mono"
            data-qa="member-txn-max-amt"
            @input="maxAmountStr = val($event)"
          />
        </view>
        <view v-else class="mt-mask-hint">当前职位已隐藏金额，不支持按金额区间筛选</view>

        <view class="mt-grid-2">
          <input
            :value="customerName"
            placeholder="会员姓名"
            placeholder-style="color:#6A6E80"
            class="mt-input"
            @input="customerName = val($event)"
          />
          <input
            :value="phone"
            type="number"
            :maxlength="11"
            placeholder="手机号 / 尾号"
            placeholder-style="color:#6A6E80"
            class="mt-input mt-mono"
            @input="phone = val($event)"
          />
        </view>

        <view class="mt-grid-2">
          <picker mode="selector" :range="tableOptions" :value="tablePickIdx" @change="onPickTable">
            <view class="mt-field">
              <text class="mt-field-v" :class="tableNo ? '' : 'mt-field-ph'">{{ tableNo ? (tableNo + ' 桌') : '桌台：全部' }}</text>
              <text class="mt-field-arr">▾</text>
            </view>
          </picker>
          <picker mode="selector" :range="staffLabels" :value="staffPickIdx" @change="onPickStaff">
            <view class="mt-field">
              <text class="mt-field-v" :class="staffId > 0 ? '' : 'mt-field-ph'">{{ staffId > 0 ? staffLabels[staffPickIdx] : '营销：全部' }}</text>
              <text class="mt-field-arr">▾</text>
            </view>
          </picker>
        </view>

        <view class="mt-grid-2">
          <input
            :value="waiterName"
            placeholder="经手人 / 开台人"
            placeholder-style="color:#6A6E80"
            class="mt-input"
            @input="waiterName = val($event)"
          />
          <input
            :value="productName"
            placeholder="酒水商品名称"
            placeholder-style="color:#6A6E80"
            class="mt-input"
            @input="productName = val($event)"
          />
        </view>

        <view class="mt-panel-act">
          <view class="mt-btn-reset" data-qa="member-txn-reset" @click="resetFilters">重置</view>
          <view class="mt-btn-go" data-qa="member-txn-search" @click="doQuery">查询交易记录</view>
        </view>
      </view>

      <!-- 记录列表 -->
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="mt-scroll" style="height:0;min-height:0;">
        <view class="mt-list">
          <view v-if="loading && !rows.length" class="mt-empty">正在查询会员交易记录…</view>
          <view v-else-if="errMsg && !rows.length" class="mt-empty mt-empty-err" @click="doQuery">
            <text>{{ errMsg }}</text>
            <text class="mt-retry">点击重试</text>
          </view>
          <view v-else-if="!rows.length" class="mt-empty" data-qa="member-txn-empty">当前筛选条件下暂无会员交易记录</view>
          <template v-else>
            <view v-if="errMsg" class="mt-err-bar" @click="doQuery">{{ errMsg }} · 点击重试</view>
            <view
              v-for="r in rows"
              :key="r.id"
              class="mt-card"
              :data-qa="'member-txn-row-' + r.id"
              @click="openDetail(r)"
            >
              <view class="mt-card-top">
                <view class="mt-card-tl">
                  <text class="mt-tno-big mt-mono" :class="r.tableNo ? '' : 'mt-tno-muted'" :data-qa="'member-txn-card-table-' + r.id">{{ r.tableNo ? (r.tableNo + ' 桌') : '后台' }}</text>
                  <text class="mt-badge" :class="isNeg(r) ? 'mt-badge-red' : 'mt-badge-hi'">{{ txnTypeLabel(r.type) }}</text>
                  <text v-if="isUndoing(r)" class="mt-badge mt-badge-undoing" :data-qa="'member-txn-undoing-' + r.id">撤回退款中</text>
                  <text v-else-if="isUndone(r)" class="mt-badge mt-badge-muted">已撤回</text>
                </view>
                <text class="mt-delta mt-mono" :class="isNeg(r) ? 'mt-val-red' : 'mt-val-hi'">{{ deltaText(r) }}</text>
              </view>

              <view class="mt-card-who">
                <text class="mt-name">{{ r.customerName || '会员' }}</text>
                <text class="mt-phone mt-mono">{{ r.phoneDisplay || '' }}</text>
              </view>

              <!-- #9b：充值卡片直接显本金、赠金与积分 -->
              <view v-if="r.type === 1" class="mt-topup-strip mt-mono" :data-qa="'member-txn-topup-meta-' + r.id">
                <text class="mt-chip">本金 {{ isRowAmountMasked(r) ? '--' : money(r.principalDelta) }}</text>
                <text class="mt-chip" :class="!isRowAmountMasked(r) && (r.giftDelta || 0) > 0 ? 'mt-chip-hi' : ''">赠金 {{ isRowAmountMasked(r) ? '--' : money(r.giftDelta || 0) }}</text>
                <text class="mt-chip" :class="(r.pointsDelta || 0) > 0 ? 'mt-chip-hi' : ''">积分 +{{ r.pointsDelta || 0 }}</text>
              </view>

              <view class="mt-card-meta">
                <text class="mt-meta-txt">{{ [r.marketingName ? ('营销:' + r.marketingName) : '', r.waiterName ? ('经手:' + r.waiterName) : '', payMethodLabel(r.payMethod, r.payMethodName)].filter(Boolean).join(' · ') || '—' }}</text>
                <text class="mt-time mt-mono">{{ fmtTime(r.operatedAt) }}</text>
              </view>

              <view v-if="r.type === 2 && r.itemsSummary" class="mt-items-sum" :data-qa="'member-txn-items-sum-' + r.id">消费：{{ r.itemsSummary }}</view>

              <view class="mt-card-foot mt-mono">
                <text class="mt-foot-l">{{ isRowBalanceMasked(r) ? '交易后余额 --' : (r.afterBalance != null ? ('交易后余额 ' + money(r.afterBalance)) : (r.note || '')) }}</text>
                <text class="mt-foot-go">{{ r.orderId ? '余额与桌单 ›' : '余额快照 ›' }}</text>
              </view>
            </view>
            <view v-if="rows.length >= 200" class="mt-cap-tip" data-qa="member-txn-cap-tip">当前仅展示最近 200 条，请缩小日期或补充筛选条件</view>
          </template>
        </view>
      </scroll-view>
    </template>

    <!-- 交易详情与余额快照弹层（#9c：消费/充值均展示交易后总余额、本金、赠金；充值加显积分；undoStatus=1 显撤回退款中） -->
    <view v-if="!accessDenied && detailRow" class="mt-mask">
      <view class="mt-backdrop" @click="detailRow = null" @touchmove.stop.prevent></view>
      <view class="mt-sheet" data-qa="member-txn-detail-modal">
        <view class="mt-sheet-head">
          <view class="mt-sheet-hl">
            <view class="mt-sheet-title-row">
              <text v-if="detailRow.tableNo" class="mt-detail-tno mt-mono" data-qa="member-txn-detail-table">{{ detailRow.tableNo }} 桌</text>
              <text class="mt-badge" :class="isNeg(detailRow) ? 'mt-badge-red' : 'mt-badge-hi'">{{ txnTypeLabel(detailRow.type) }}</text>
              <text class="mt-sheet-title">{{ detailRow.customerName || '会员' }}</text>
              <text v-if="isUndoing(detailRow)" class="mt-badge mt-badge-undoing">撤回退款中</text>
              <text v-else-if="isUndone(detailRow)" class="mt-badge mt-badge-muted">已撤回</text>
            </view>
            <text class="mt-sheet-sub mt-mono">{{ [detailRow.phoneDisplay || '', detailRow.cardNo ? ('卡号 ' + detailRow.cardNo) : '', fmtTime(detailRow.operatedAt)].filter(Boolean).join(' · ') }}</text>
          </view>
          <view class="mt-sheet-close" data-qa="member-txn-detail-close" @click="detailRow = null">✕</view>
        </view>

        <scroll-view scroll-y enhanced :show-scrollbar="false" class="mt-sheet-scroll" style="height:0;min-height:0;">
          <view class="mt-sheet-body">
            <!-- 通道退款中提示（1.5.0 Helium P1-3 + Carbon P1-3：支持跨营业日直接发起原路续退解阻日结） -->
            <view v-if="isUndoing(detailRow)" class="mt-undoing-box" data-qa="member-txn-detail-undoing">
              <text class="mt-undoing-t">撤回退款中</text>
              <text class="mt-undoing-d">该笔扫码充值正处于支付通道原路退回处理中，卡内对应余额已预扣冻结防双花。</text>
              <view
                v-if="canContinueMemberUndo"
                class="mt-tag-mini mt-tag-red"
                style="align-self:flex-start;margin-top:6px;padding:5px 12px;font-size:11px;border-radius:999px;"
                data-qa="member-txn-continue-undo"
                @click="onContinueUndoingDetail()"
              >{{ continuingUndo ? '续退处理中…' : '继续原路退款' }}</view>
            </view>

            <!-- 本次交易变动 -->
            <view class="mt-box">
              <view class="mt-box-head">
                <text class="mt-box-t">本次交易变动</text>
                <text class="mt-box-amt mt-mono" :class="isNeg(detailRow) ? 'mt-val-red' : 'mt-val-hi'">{{ deltaText(detailRow) }}</text>
              </view>
              <view class="mt-kv-grid mt-mono">
                <view class="mt-kv">
                  <text class="mt-kv-k">本金变动</text>
                  <text class="mt-kv-v">{{ isRowAmountMasked(detailRow) ? '--' : money(detailRow.principalDelta || 0, true) }}</text>
                </view>
                <view class="mt-kv">
                  <text class="mt-kv-k">赠金变动</text>
                  <text class="mt-kv-v">{{ isRowAmountMasked(detailRow) ? '--' : money(detailRow.giftDelta || 0, true) }}</text>
                </view>
                <view v-if="showPointsInDetail(detailRow)" class="mt-kv">
                  <text class="mt-kv-k">积分变动</text>
                  <text class="mt-kv-v">{{ (detailRow.pointsDelta || 0) >= 0 ? ('+' + (detailRow.pointsDelta || 0)) : detailRow.pointsDelta }} 分</text>
                </view>
                <view v-if="payMethodLabel(detailRow.payMethod, detailRow.payMethodName)" class="mt-kv">
                  <text class="mt-kv-k">支付方式</text>
                  <text class="mt-kv-v">{{ payMethodLabel(detailRow.payMethod, detailRow.payMethodName) }}</text>
                </view>
                <view class="mt-kv">
                  <text class="mt-kv-k">发生位置</text>
                  <text class="mt-kv-v">{{ detailRow.tableNo ? (detailRow.tableNo + ' 桌') : '后台/散充' }}</text>
                </view>
                <view class="mt-kv">
                  <text class="mt-kv-k">营销 / 经手</text>
                  <text class="mt-kv-v">{{ [detailRow.marketingName || '—', detailRow.waiterName || '—'].join(' / ') }}</text>
                </view>
              </view>
              <view v-if="detailRow.note" class="mt-note-line">备注：{{ detailRow.note }}</view>
            </view>

            <!-- #9c 核心：交易后余额快照 -->
            <view class="mt-box mt-snap-box" data-qa="member-txn-balance-snapshot">
              <view class="mt-box-head">
                <text class="mt-box-t">交易后卡内余额快照</text>
                <text class="mt-snap-total mt-mono" data-qa="member-txn-after-balance">{{ isRowBalanceMasked(detailRow) ? '--' : (detailRow.afterBalance != null ? money(detailRow.afterBalance) : '—') }}</text>
              </view>
              <view class="mt-snap-grid mt-mono" :class="showPointsInDetail(detailRow) ? 'mt-snap-grid-3' : 'mt-snap-grid-2'">
                <view class="mt-snap-cell">
                  <text class="mt-kv-k">交易后本金</text>
                  <text class="mt-snap-v" data-qa="member-txn-after-principal">{{ isRowBalanceMasked(detailRow) ? '--' : (detailRow.afterPrincipal != null ? money(detailRow.afterPrincipal) : '—') }}</text>
                </view>
                <view class="mt-snap-cell">
                  <text class="mt-kv-k">交易后赠金</text>
                  <text class="mt-snap-v" data-qa="member-txn-after-gift">{{ isRowBalanceMasked(detailRow) ? '--' : (detailRow.afterGift != null ? money(detailRow.afterGift) : '—') }}</text>
                </view>
                <view v-if="showPointsInDetail(detailRow)" class="mt-snap-cell">
                  <text class="mt-kv-k">交易后积分</text>
                  <text class="mt-snap-v" data-qa="member-txn-after-points">{{ detailRow.afterPoints != null ? (detailRow.afterPoints + ' 分') : '—' }}</text>
                </view>
              </view>
            </view>

            <!-- 关联消费桌单明细（1.5.0 #5：仅展示含有效消费商品的消费批次，彻底屏蔽赠品/例送/会员券/退品） -->
            <view v-if="detailRow.orderId && (detailRow.type === 2 || detailRow.type === 3)" class="mt-box" data-qa="member-txn-order-box">
              <view class="mt-box-head">
                <text class="mt-box-t">关联消费订单明细</text>
                <text v-if="detailOrder && detailOrder.tableNo" class="mt-ord-tno mt-mono">{{ detailOrder.tableNo }} 桌</text>
              </view>
              <view v-if="detailOrderLoading" class="mt-ord-empty">加载订单明细中…</view>
              <view v-else-if="detailOrderErr" class="mt-ord-err" @click="openDetail(detailRow!)">{{ detailOrderErr }} · 点击重试</view>
              <view v-else-if="!detailOrder" class="mt-ord-empty">未查到关联订单明细</view>
              <template v-else>
                <view class="mt-ord-sum mt-mono">
                  <view class="mt-ord-sc">
                    <text class="mt-kv-k">营销</text>
                    <text class="mt-ord-sv">{{ detailOrder.staffName || '自来客' }}</text>
                  </view>
                  <view class="mt-ord-sc">
                    <text class="mt-kv-k">应收</text>
                    <text class="mt-ord-sv">{{ isDetailOrderMasked() ? '--' : money(detailOrder.payable != null ? detailOrder.payable : (detailOrder.amount || 0)) }}</text>
                  </view>
                  <view class="mt-ord-sc">
                    <text class="mt-kv-k">状态</text>
                    <text class="mt-ord-sv">{{ detailOrder.status === 1 ? '已结清' : detailOrder.status === 2 ? '已撤台' : detailOrder.status === 3 ? '已并台' : '进行中' }}</text>
                  </view>
                </view>
                <view v-if="!detailBatches.length" class="mt-ord-empty">暂无有效消费商品明细</view>
                <view v-for="b in detailBatches" :key="b.id" class="mt-batch">
                  <view class="mt-batch-h mt-mono">
                    <text>第 {{ b.batchNo }} 轮 · {{ b.selfOrder ? '客人扫码' : (b.orderedByName || '吧台') }}</text>
                    <text>{{ fmtTime(b.orderedAt) }}</text>
                  </view>
                  <view
                    v-for="it in b._consumeItems"
                    :key="it.id"
                    class="mt-bitem"
                  >
                    <view class="mt-bitem-l">
                      <text class="mt-bitem-n">{{ it.productName }}</text>
                    </view>
                    <text class="mt-bitem-r mt-mono">×{{ it._chargedQty }} · {{ isDetailOrderMasked() ? '--' : money(it._consumeAmount) }}</text>
                  </view>
                </view>
              </template>
            </view>
          </view>
        </scroll-view>

        <view class="mt-sheet-foot">
          <view class="mt-sheet-back-btn" @click="detailRow = null">返回交易记录</view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.mt-page {
  width: 100%;
  height: 100vh;
  background: #060609;
  color: #F4F6FA;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  box-sizing: border-box;
}
.mt-mono {
  font-family: "Outfit", -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif;
  font-variant-numeric: tabular-nums;
}
.mt-head {
  padding: 14px 16px 10px;
  background: #0B0B10;
  border-bottom: 1px solid rgba(255, 255, 255, 0.07);
  flex-shrink: 0;
}
.mt-head-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.mt-head-l {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.mt-back {
  width: 34px;
  height: 34px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.07);
  border: 1px solid rgba(255, 255, 255, 0.1);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 20px;
  color: #F4F6FA;
  flex-shrink: 0;
}
.mt-title-wrap {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.mt-title {
  font-size: 16px;
  font-weight: 600;
  color: #F4F6FA;
}
.mt-sub {
  font-size: 11px;
  color: #8E95A8;
}
.mt-filter-btn {
  padding: 5px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.06);
  border: 1px solid rgba(255, 255, 255, 0.1);
  font-size: 11px;
  color: #CFD6E6;
  flex-shrink: 0;
}
.mt-filter-btn-on {
  background: rgba(196, 37, 61, 0.18);
  border-color: rgba(196, 37, 61, 0.42);
  color: #F08093;
}
.mt-tabs-bar {
  padding: 8px 14px;
  background: #0A0A0F;
  border-bottom: 1px solid rgba(255, 255, 255, 0.06);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-shrink: 0;
}
.mt-type-pills {
  display: flex;
  align-items: center;
  gap: 6px;
}
.mt-type-pill {
  padding: 5px 11px;
  border-radius: 999px;
  font-size: 11.5px;
  color: #9DA4B8;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.08);
}
.mt-type-on {
  background: #E5E8F0;
  color: #0B0B10;
  border-color: #E5E8F0;
  font-weight: 600;
}
.mt-range-lbl {
  font-size: 10.5px;
  color: #7D8498;
  flex-shrink: 0;
}
.mt-panel {
  padding: 10px 14px 12px;
  background: #0B0B10;
  border-bottom: 1px solid rgba(255, 255, 255, 0.08);
  display: flex;
  flex-direction: column;
  gap: 8px;
  flex-shrink: 0;
}
.mt-presets {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.mt-preset {
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 11px;
  color: #9DA4B8;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.08);
}
.mt-preset-on {
  background: rgba(229, 232, 240, 0.16);
  border-color: rgba(229, 232, 240, 0.34);
  color: #F4F6FA;
  font-weight: 600;
}
.mt-grid-2 {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.mt-field {
  height: 34px;
  padding: 0 10px;
  border-radius: 10px;
  background: #08080C;
  border: 1px solid rgba(255, 255, 255, 0.1);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  box-sizing: border-box;
}
.mt-field-k {
  font-size: 10.5px;
  color: #7D8498;
}
.mt-field-v {
  font-size: 12px;
  color: #F4F6FA;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.mt-field-ph {
  color: #8E95A8;
}
.mt-field-arr {
  font-size: 10px;
  color: #7D8498;
}
.mt-input {
  height: 34px;
  padding: 0 10px;
  border-radius: 10px;
  background: #08080C;
  border: 1px solid rgba(255, 255, 255, 0.1);
  font-size: 12px;
  color: #F4F6FA;
  box-sizing: border-box;
}
.mt-panel-act {
  display: flex;
  align-items: center;
  gap: 8px;
  padding-top: 2px;
}
.mt-btn-reset {
  padding: 8px 16px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.06);
  border: 1px solid rgba(255, 255, 255, 0.1);
  font-size: 12px;
  color: #9DA4B8;
}
.mt-btn-go {
  flex: 1;
  padding: 8px 14px;
  border-radius: 999px;
  background: #C4253D;
  font-size: 12.5px;
  font-weight: 600;
  color: #FFFFFF;
  text-align: center;
}
.mt-scroll {
  flex: 1;
  width: 100%;
}
.mt-list {
  padding: 10px 14px 36px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.mt-empty {
  padding: 52px 16px;
  text-align: center;
  font-size: 12.5px;
  color: #7D8498;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.mt-empty-err {
  color: #E06478;
}
.mt-retry {
  font-size: 12px;
  color: #CFD6E6;
}
.mt-err-bar {
  padding: 8px 10px;
  border-radius: 10px;
  background: rgba(196, 37, 61, 0.16);
  border: 1px solid rgba(196, 37, 61, 0.36);
  font-size: 11px;
  color: #F08093;
}
.mt-card {
  padding: 11px 12px;
  border-radius: 14px;
  background: #0F0F14;
  border: 1px solid rgba(255, 255, 255, 0.08);
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.mt-card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.mt-card-tl {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  flex: 1;
  flex-wrap: wrap;
}
.mt-badge {
  padding: 1px 7px;
  border-radius: 999px;
  font-size: 10px;
  font-weight: 600;
  flex-shrink: 0;
}
.mt-badge-hi {
  background: rgba(229, 232, 240, 0.14);
  color: #F4F6FA;
}
.mt-badge-red {
  background: rgba(196, 37, 61, 0.2);
  color: #F08093;
}
.mt-badge-undoing {
  background: rgba(196, 37, 61, 0.3);
  border: 1px solid rgba(240, 128, 147, 0.45);
  color: #FF95A6;
}
.mt-badge-muted {
  background: rgba(255, 255, 255, 0.06);
  color: #7D8498;
}
.mt-name {
  font-size: 13px;
  font-weight: 600;
  color: #F4F6FA;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.mt-phone {
  font-size: 10.5px;
  color: #8E95A8;
  flex-shrink: 0;
}
.mt-delta {
  font-size: 15px;
  font-weight: 700;
  flex-shrink: 0;
}
.mt-val-hi {
  color: #F4F6FA;
}
.mt-val-red {
  color: #E5687D;
}
.mt-topup-strip {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.mt-chip {
  padding: 2px 7px;
  border-radius: 6px;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.07);
  font-size: 10.5px;
  color: #9DA4B8;
}
.mt-chip-hi {
  background: rgba(207, 214, 230, 0.1);
  border-color: rgba(207, 214, 230, 0.22);
  color: #E5E8F0;
}
.mt-card-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 10.5px;
  color: #8E95A8;
}
.mt-meta-txt {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.mt-time {
  flex-shrink: 0;
  color: #7D8498;
}
.mt-items-sum {
  font-size: 11px;
  color: #CFD6E6;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.mt-card-foot {
  padding-top: 5px;
  border-top: 1px solid rgba(255, 255, 255, 0.05);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 10.5px;
}
.mt-foot-l {
  color: #8E95A8;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.mt-foot-go {
  color: #CFD6E6;
  flex-shrink: 0;
}
.mt-denied {
  flex: 1;
  padding: 72px 24px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  text-align: center;
}
.mt-denied-t {
  font-size: 15px;
  font-weight: 600;
  color: #F4F6FA;
}
.mt-denied-d {
  font-size: 12px;
  color: #8E95A8;
  line-height: 1.5;
}
.mt-denied-btn {
  margin-top: 8px;
  padding: 8px 20px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.08);
  border: 1px solid rgba(255, 255, 255, 0.14);
  font-size: 12.5px;
  color: #E5E8F0;
}
.mt-mask {
  position: fixed;
  inset: 0;
  z-index: 90;
  display: flex;
  flex-direction: column;
  justify-content: flex-end;
}
.mt-backdrop {
  position: absolute;
  inset: 0;
  background: rgba(0, 0, 0, 0.78);
}
.mt-sheet {
  position: relative;
  z-index: 1;
  height: 82vh;
  background: #101016;
  border-top: 1px solid rgba(255, 255, 255, 0.12);
  border-radius: 22px 22px 0 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.mt-sheet-head {
  padding: 14px 16px 12px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.07);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-shrink: 0;
}
.mt-sheet-hl {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.mt-sheet-title-row {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.mt-sheet-title {
  font-size: 15px;
  font-weight: 600;
  color: #F4F6FA;
}
.mt-sheet-sub {
  font-size: 11px;
  color: #8E95A8;
}
.mt-sheet-close {
  width: 30px;
  height: 30px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.07);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 13px;
  color: #CFD6E6;
  flex-shrink: 0;
}
.mt-sheet-scroll {
  flex: 1;
  width: 100%;
  min-height: 220px;
}
.mt-sheet-body {
  padding: 12px 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.mt-undoing-box {
  padding: 10px 12px;
  border-radius: 12px;
  background: rgba(196, 37, 61, 0.16);
  border: 1px solid rgba(196, 37, 61, 0.38);
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.mt-undoing-t {
  font-size: 12px;
  font-weight: 600;
  color: #FF95A6;
}
.mt-undoing-d {
  font-size: 11px;
  color: #E5B4BE;
  line-height: 1.45;
}
.mt-box {
  padding: 12px;
  border-radius: 14px;
  background: #0A0A0F;
  border: 1px solid rgba(255, 255, 255, 0.07);
  display: flex;
  flex-direction: column;
  gap: 9px;
}
.mt-snap-box {
  background: linear-gradient(155deg, #161622 0%, #0D0D14 100%);
  border-color: rgba(229, 232, 240, 0.16);
}
.mt-box-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.mt-box-t {
  font-size: 12.5px;
  font-weight: 600;
  color: #E5E8F0;
}
.mt-box-amt {
  font-size: 16px;
  font-weight: 700;
}
.mt-snap-total {
  font-size: 18px;
  font-weight: 700;
  color: #F4F6FA;
}
.mt-kv-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.mt-kv {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.mt-kv-k {
  font-size: 10px;
  color: #7D8498;
}
.mt-kv-v {
  font-size: 12px;
  color: #E5E8F0;
  font-weight: 500;
}
.mt-note-line {
  padding-top: 7px;
  border-top: 1px solid rgba(255, 255, 255, 0.05);
  font-size: 11px;
  color: #9DA4B8;
}
.mt-snap-grid {
  display: grid;
  gap: 8px;
}
.mt-snap-grid-2 {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}
.mt-snap-grid-3 {
  grid-template-columns: repeat(3, minmax(0, 1fr));
}
.mt-snap-cell {
  padding: 8px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.07);
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.mt-snap-v {
  font-size: 13.5px;
  font-weight: 600;
  color: #F4F6FA;
}
.mt-ord-empty {
  padding: 18px 8px;
  text-align: center;
  font-size: 11.5px;
  color: #7D8498;
}
.mt-ord-sum {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 6px;
  padding: 8px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.03);
  text-align: center;
}
.mt-ord-sc {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.mt-ord-sv {
  font-size: 12px;
  font-weight: 600;
  color: #F4F6FA;
}
.mt-batch {
  padding: 8px 10px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.025);
  border: 1px solid rgba(255, 255, 255, 0.06);
  display: flex;
  flex-direction: column;
  gap: 5px;
}
.mt-batch-h {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 10.5px;
  color: #8E95A8;
}
.mt-bitem {
  padding-top: 5px;
  border-top: 1px solid rgba(255, 255, 255, 0.05);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 12px;
}
.mt-bitem-sub {
  padding-left: 12px;
  opacity: 0.78;
}
.mt-bitem-l {
  display: flex;
  align-items: center;
  gap: 5px;
  min-width: 0;
}
.mt-bitem-n {
  color: #E5E8F0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.mt-strike {
  text-decoration: line-through;
  opacity: 0.5;
}
.mt-tag-mini {
  padding: 1px 4px;
  border-radius: 4px;
  background: rgba(255, 255, 255, 0.08);
  color: #9DA4B8;
  font-size: 9.5px;
  flex-shrink: 0;
}
.mt-tag-red {
  background: rgba(196, 37, 61, 0.2);
  color: #F08093;
}
.mt-bitem-r {
  color: #CFD6E6;
  font-size: 11.5px;
  flex-shrink: 0;
}
.mt-sheet-foot {
  padding: 10px 14px max(18px, env(safe-area-inset-bottom));
  border-top: 1px solid rgba(255, 255, 255, 0.07);
  flex-shrink: 0;
}
.mt-sheet-back-btn {
  padding: 10px 0;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.08);
  font-size: 12.5px;
  color: #E5E8F0;
  text-align: center;
}
.mt-mask-hint {
  padding: 7px 10px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.07);
  font-size: 11px;
  color: #8A91A6;
  text-align: center;
}
.mt-cap-tip {
  padding: 10px 12px 14px;
  text-align: center;
  font-size: 11px;
  color: #8A91A6;
}
.mt-ord-err {
  padding: 12px 10px;
  border-radius: 8px;
  background: rgba(196, 37, 61, 0.14);
  color: #F08093;
  font-size: 12px;
  text-align: center;
}
.mt-tno-big {
  font-size: 19px;
  font-weight: 700;
  color: #F4F6FA;
  line-height: 1.1;
  letter-spacing: -0.01em;
  flex-shrink: 0;
}
.mt-tno-muted {
  font-size: 14px;
  font-weight: 600;
  color: #8E95A8;
}
.mt-card-who {
  display: flex;
  align-items: baseline;
  gap: 6px;
  min-width: 0;
}
.mt-detail-tno {
  font-size: 21px;
  font-weight: 700;
  color: #F4F6FA;
  line-height: 1.05;
  flex-shrink: 0;
}
.mt-ord-tno {
  font-size: 18px;
  font-weight: 700;
  color: #F4F6FA;
  line-height: 1.1;
}
</style>
