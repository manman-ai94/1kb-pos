<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import { me, view, noteBizDate } from '@/utils/session'
import { isMoneyMasked } from '@/utils/devicePrefs'
import { ridKeeper } from '@/utils/rid'
import { memberTopupUndo } from '@/api/bar/member'
import {
  getBizReport,
  getBizLedgerFixed,
  saveBizLedgerFixed,
  addBizShiftExpense,
  addBizLedgerExpense,
  getEodCheck,
  commitEodClose,
  closePendingChannelTopup,
  hasReportPerm,
  ensureReportReady,
  fmtFen,
  shiftYmd,
  monthStartYmd,
  bizTodayYmd,
  diffDaysYmd,
  EOD_BLOCKED_CODE,
  EOD_CASH_REQUIRED_CODE,
  EOD_ALREADY_ADVANCED_CODE,
  EOD_SHIFT_CHANGED_CODE,
  EOD_REQUEST_ID_REUSED_CODE,
  EXPENSE_REQUEST_ID_REUSED_CODE,
  type BizReportResp,
  type BizExpenseRow,
  type EodCheckResp,
  type EodCloseResp,
  type EodUnsettledTable,
  type EodPendingTopup,
} from '../api/report'

const MODULE_IDS = ['rpt_biz']

type PresetId = 'today' | 'yesterday' | 'week7' | 'month' | 'custom'

const BIZ_PRESETS: { id: PresetId; label: string }[] = [
  { id: 'today', label: '今日' },
  { id: 'yesterday', label: '昨日' },
  { id: 'week7', label: '近7天' },
  { id: 'month', label: '本月' },
  { id: 'custom', label: '自定义' },
]

const loading = ref(false)
const errMsg = ref('')
const data = ref<BizReportResp | null>(null)
const preset = ref<PresetId>('today')
const todayStr = ref('')
const fromDate = ref('')
const toDate = ref('')
const customOpen = ref(false)

// 1.4.0 Slice 6（#22/#23）收银日结状态
const eodMode = ref(false)
const eodChecking = ref(false)
const eodSubmitting = ref(false)
const eodCheck = ref<EodCheckResp | null>(null)
const eodBlockerOpen = ref(false)
const eodPreAdvOpen = ref(false)
const eodCashOpen = ref(false)
const eodCashInput = ref('')
const eodResult = ref<EodCloseResp | null>(null)
const eodClosingTxnId = ref<number | null>(null)
const eodUndoingTxnId = ref<number | null>(null)
const eodRid = ridKeeper()

// v1.7.0 #7：营业报表支出与净结余模块（今日原地编辑固定日摊 + 记一笔零散开销暗黑弹窗）
const EXP_CATS: { v: number; label: string }[] = [
  { v: 1, label: '进货' },
  { v: 2, label: '冰块水果' },
  { v: 3, label: '维修' },
  { v: 4, label: '其他' },
]
const fixedDailyInput = ref('')
const fixedSaving = ref(false)
const addExpOpen = ref(false)
const addExpSubmitting = ref(false)
const expAmtInput = ref('')
const expNoteInput = ref('')
const expCat = ref(4)
const expSource = ref<'cash' | 'ledger'>('cash')
const expIsCash = computed(() => expSource.value === 'cash')
const expRid = ridKeeper()

const isTodayView = computed(() =>
  !!(data.value && data.value.today && data.value.fromDate === data.value.today && data.value.toDate === data.value.today),
)
const canAddCashExpense = computed(() =>
  me.loaded && !me.readOnly && (me.owner || !!(me.perms && me.perms.canCash !== false)),
)
const canAddLedgerExpense = computed(() =>
  me.loaded && !me.readOnly && !!(data.value && data.value.canSeeBooks && data.value.ledgerModuleOn),
)
const canAddAnyExpense = computed(() => canAddCashExpense.value || canAddLedgerExpense.value)
const expenseItemsList = computed<BizExpenseRow[]>(() =>
  (data.value && Array.isArray(data.value.expenseItems)) ? data.value.expenseItems : [],
)

function formatFenInput(fen: number | null | undefined): string {
  if (fen == null || !Number.isFinite(Number(fen))) return ''
  const v = Math.round(Number(fen)) / 100
  return String(v)
}

/** Helium P1-1：按最大余数法（Hamilton）比例分摊月固定开销，保证四项均 >= 0 且总和恒等于 want */
function allocateFixedMonthFen(
  cur: { rent?: number; salary?: number; utility?: number; other?: number },
  want: number,
): { rent: number; salary: number; utility: number; other: number } {
  const safeWant = Math.max(0, Math.round(want))
  const orig = [
    Math.max(0, Math.round(Number(cur.rent) || 0)),
    Math.max(0, Math.round(Number(cur.salary) || 0)),
    Math.max(0, Math.round(Number(cur.utility) || 0)),
    Math.max(0, Math.round(Number(cur.other) || 0)),
  ]
  const had = orig[0] + orig[1] + orig[2] + orig[3]
  if (had <= 0) return { rent: safeWant, salary: 0, utility: 0, other: 0 }
  const floors = orig.map((v) => Math.floor((v * safeWant) / had))
  const rem = safeWant - (floors[0] + floors[1] + floors[2] + floors[3])
  const order = orig
    .map((v, i) => ({ i, v, frac: (v * safeWant) % had }))
    .filter((x) => x.v > 0)
    .sort((a, b) => (b.frac - a.frac) || (b.v - a.v) || (a.i - b.i))
  for (let j = 0; j < rem && j < order.length; j++) {
    floors[order[j].i] += 1
  }
  return { rent: floors[0], salary: floors[1], utility: floors[2], other: floors[3] }
}

watch(isMoneyMasked, (masked) => {
  if (masked) {
    fixedDailyInput.value = ''
  } else if (data.value && data.value.canSeeBooks && data.value.ledgerModuleOn && !fixedSaving.value) {
    fixedDailyInput.value = formatFenInput(data.value.fixedDailyFen)
  }
})

function formatExpTime(spentAt: number | string | null | undefined, bizDate?: string): string {
  const multiDay = !!(data.value && data.value.fromDate !== data.value.toDate)
  const dayPrefix = multiDay && bizDate ? `${bizDate.slice(5)} ` : ''
  if (!spentAt) return dayPrefix.trim()
  const d = typeof spentAt === 'number' ? new Date(spentAt) : new Date(String(spentAt).replace(' ', 'T'))
  if (isNaN(d.getTime())) return dayPrefix.trim()
  const hh = String(d.getHours()).padStart(2, '0')
  const mm = String(d.getMinutes()).padStart(2, '0')
  return `${dayPrefix}${hh}:${mm}`
}

async function saveFixedDailyNow() {
  if (fixedSaving.value || !data.value || !data.value.canEditFixed || !isTodayView.value) return
  const raw = fixedDailyInput.value.trim()
  if (raw === '') {
    toast('请输入固定开销日摊金额（元）')
    return
  }
  const dailyFen = parseYuanStrictToFen(raw)
  if (dailyFen == null) {
    toast('固定开销日摊须为非负数字，最多两位小数')
    return
  }
  // Helium P2-5：锁定当前报表回传的 data.today 月键，避免停留跨 06:00 换月漂移
  const month = String(data.value.today || effectiveToday.value).slice(0, 7)
  const mMatch = /^(\d{4})-(\d{2})$/.exec(month)
  if (!mMatch) {
    toast('当前营业日异常，请刷新后重试')
    return
  }
  const days = new Date(Number(mMatch[1]), Number(mMatch[2]), 0).getDate()
  const want = dailyFen * days
  if (want > 1000000000) {
    toast('月度固定开销超出系统上限（1000 万元），请核对')
    return
  }
  fixedSaving.value = true
  try {
    const cur = await getBizLedgerFixed(month)
    const alloc = allocateFixedMonthFen(cur, want)
    await saveBizLedgerFixed({ month, ...alloc })
    toast(isMoneyMasked.value ? '固定开销日摊已更新' : `固定开销日摊已更新为 ${fmtFen(dailyFen)}/天`)
    await fetchReport(fromDate.value || undefined, toDate.value || undefined)
  } catch (e: any) {
    toast((e && (e.msg || e.message)) || '更新固定开销失败，请重试')
  } finally {
    fixedSaving.value = false
  }
}

function openAddExpModal() {
  if (!isTodayView.value || !canAddAnyExpense.value) return
  expAmtInput.value = ''
  expNoteInput.value = ''
  expCat.value = 4
  expSource.value = canAddCashExpense.value ? 'cash' : 'ledger'
  expRid.done()
  addExpOpen.value = true
}

function closeAddExpModal() {
  if (addExpSubmitting.value) return
  addExpOpen.value = false
  expRid.done()
}

async function submitAddExp() {
  if (addExpSubmitting.value) return
  const raw = expAmtInput.value.trim()
  const amountFen = parseYuanStrictToFen(raw)
  if (amountFen == null || amountFen <= 0 || amountFen > 1000000000) {
    toast('请输入大于 0 的支出金额（最多两位小数）')
    return
  }
  const src = expSource.value === 'ledger' && canAddLedgerExpense.value
    ? 'ledger'
    : (canAddCashExpense.value ? 'cash' : 'ledger')
  const cat = EXP_CATS.some((c) => c.v === expCat.value) ? expCat.value : 4
  const note = expNoteInput.value.trim().slice(0, 50)
  const sig = `${src}:${cat}:${amountFen}:${note}`
  const requestId = expRid.get(sig)
  addExpSubmitting.value = true
  try {
    if (src === 'cash') {
      await addBizShiftExpense({ amount: amountFen, category: cat, note: note || undefined, requestId })
    } else {
      await addBizLedgerExpense({ amount: amountFen, category: cat, note: note || undefined, requestId })
    }
    expRid.done()
    addExpOpen.value = false
    expAmtInput.value = ''
    expNoteInput.value = ''
    const kindLbl = src === 'cash' ? '现金支出' : '零散开销'
    toast(isMoneyMasked.value ? `已记${kindLbl}` : `已记${kindLbl} ${fmtFen(amountFen)}`)
    await fetchReport(fromDate.value || undefined, toDate.value || undefined)
  } catch (e: any) {
    if (e && e.code === EXPENSE_REQUEST_ID_REUSED_CODE) expRid.done()
    toast((e && (e.msg || e.message)) || '保存支出失败，请重试')
  } finally {
    addExpSubmitting.value = false
  }
}

const canContinueMemberUndo = computed(() =>
  me.loaded && !me.readOnly && (me.owner || !!(me.perms && me.perms.canRefund && me.perms.canCash)),
)

async function onContinueMemberUndo(txnId: number) {
  if (!txnId || eodUndoingTxnId.value) return
  if (!canContinueMemberUndo.value) {
    toast('需店主或具备退款与收银权限人员发起继续退款')
    return
  }
  eodUndoingTxnId.value = txnId
  try {
    await memberTopupUndo(txnId, '日结前继续通道退款', `eod-undo-${txnId}`)
    toast('通道原路退款已完成，正在复核日结体检')
    await runEodCheck(true)
  } catch (e: any) {
    toast((e && e.message) || '继续退款失败，请稍后重试')
    await runEodCheck(true)
  } finally {
    eodUndoingTxnId.value = null
  }
}

const canDoEod = computed(() =>
  me.loaded && !me.readOnly && !(me.owner && !view.ownOrPhone)
  && (me.owner || !!(me.perms && me.perms.canShift && me.perms.canCash !== false)),
)
const hasBizPerm = computed(() => hasReportPerm(MODULE_IDS))
const accessDenied = computed(() => me.loaded && !hasBizPerm.value)
const eodOnlyFallback = computed(() => accessDenied.value && canDoEod.value && eodMode.value)
const effectiveToday = computed(() =>
  todayStr.value
  || (data.value && data.value.today)
  || (eodCheck.value && eodCheck.value.bizDate)
  || (me.bizDate && /^\d{4}-\d{2}-\d{2}$/.test(me.bizDate) ? me.bizDate : '')
  || bizTodayYmd(),
)
const canViewStockCheck = computed(() => {
  if (!me.loaded) return false
  if (me.owner || me.readOnly) return true
  const wb = me.perms && me.perms.extPerms && Array.isArray(me.perms.extPerms.workbenchModules)
    ? me.perms.extPerms.workbenchModules
    : null
  if (wb !== null) return wb.includes('stock_check')
  return !!(me.perms && (me.perms.canShift || me.perms.canAdmin || me.perms.canSeeBooks || (me.perms.extPerms && me.perms.extPerms.approveStock)))
})
const canViewMemberTxn = computed(() => {
  if (!me.loaded || !view.ownOrPhone) return false
  const memberOn = me.modules.includes('member') || me.modulesOff.includes('member')
  if (!memberOn) return false
  if (me.owner || me.readOnly) return true
  if (!me.perms || !me.perms.canCash) return false
  const wb = me.perms.extPerms && Array.isArray(me.perms.extPerms.workbenchModules)
    ? me.perms.extPerms.workbenchModules
    : null
  if (wb !== null && !wb.includes('member_txn')) return false
  return true
})
const canRefundOrphan = computed(() => me.owner || !!(me.perms && me.perms.canRefund))
const canViewOrphan = computed(() => canRefundOrphan.value || !!(me.perms && me.perms.canAdmin))
const hasMixedUnsettled = computed(() => {
  const list = (eodCheck.value && eodCheck.value.unsettledTables) || []
  let hasPhys = false
  let hasOff = false
  for (let i = 0; i < list.length; i++) {
    const it = list[i]
    if (it.onTable) hasPhys = true
    else if (!it.source || it.source === 'order') hasOff = true
  }
  return hasPhys && hasOff
})

let reqSeq = 0
let skipNextShow = false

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

function goBack() {
  const pages = typeof getCurrentPages === 'function' ? getCurrentPages() : []
  if (pages.length > 1) {
    uni.navigateBack({ fail: () => uni.reLaunch({ url: '/pages/live62/index' }) })
    return
  }
  uni.reLaunch({ url: '/pages/live62/index' })
}

function money(fen: number | null | undefined, signed = false): string {
  if (isMoneyMasked.value) return '••••'
  return fmtFen(fen, signed)
}

function toast(title: string) {
  uni.showToast({ title, icon: 'none', duration: 2200 })
}

function inputVal(e: any): string {
  return String((e && e.detail && e.detail.value) || '')
}

function jumpBackLive62WithIntent(type: string) {
  try {
    uni.setStorageSync('bar_eod_jump_intent', { type, ts: Date.now() })
  } catch (_) {}
  eodBlockerOpen.value = false
  eodCashOpen.value = false
  eodResult.value = null
  const pages = typeof getCurrentPages === 'function' ? getCurrentPages() : []
  let delta = 0
  for (let i = pages.length - 1; i >= 0; i--) {
    const p: any = pages[i]
    const route = String((p && (p.route || (p.$page && p.$page.fullPath))) || '').replace(/^\//, '').split('?')[0]
    if (route === 'pages/live62/index') {
      delta = pages.length - 1 - i
      break
    }
  }
  if (delta > 0) {
    uni.navigateBack({ delta, fail: () => uni.reLaunch({ url: '/pages/live62/index' }) })
    return
  }
  uni.reLaunch({ url: '/pages/live62/index' })
}

async function runEodCheck(openModal = true) {
  if (eodChecking.value || eodSubmitting.value) return
  if (!canDoEod.value) {
    toast('当前岗位无收银日结权限，请联系店主')
    return
  }
  eodChecking.value = true
  try {
    const res = await getEodCheck()
    eodCheck.value = res
    if (res && res.bizDate) {
      todayStr.value = res.bizDate
      noteBizDate(res.bizDate)
    }
    if (!openModal) return
    if (res.preAdvanced && res.totalBlockerCount === 0) {
      eodCashOpen.value = false
      eodBlockerOpen.value = false
      eodPreAdvOpen.value = true
    } else if (!res.canDailyClose && res.totalBlockerCount === 0 && res.dailyCloseBlockReason) {
      eodCashOpen.value = false
      eodBlockerOpen.value = false
      eodPreAdvOpen.value = false
      toast(res.dailyCloseBlockReason)
    } else if (!res.canDailyClose) {
      eodCashOpen.value = false
      eodPreAdvOpen.value = false
      eodBlockerOpen.value = true
    } else {
      eodBlockerOpen.value = false
      eodPreAdvOpen.value = false
      eodCashInput.value = ''
      eodRid.done()
      eodCashOpen.value = true
    }
  } catch (e: any) {
    toast((e && (e.msg || e.message)) || '日结体检失败，请重试')
  } finally {
    eodChecking.value = false
  }
}

function parseYuanStrictToFen(raw: string): number | null {
  const s = String(raw || '').trim()
  const m = /^(0|[1-9]\d{0,6})(?:\.(\d{1,2}))?$/.exec(s)
  if (!m) return null
  const yuanInt = Number(m[1])
  const dec = m[2] ? Number(m[2].padEnd(2, '0')) : 0
  return yuanInt * 100 + dec
}

function onFixApprovals() {
  jumpBackLive62WithIntent('approvals')
}

function onFixStockChecks() {
  if (!canViewStockCheck.value) {
    toast('当前岗位未开通盘点权限，请联系店主或库管处理')
    return
  }
  uni.navigateTo({ url: '/sub-manage/stock-check/index?tab=docs' })
}

async function onCloseChannelIntent(txnId: number) {
  if (!txnId || eodClosingTxnId.value != null || eodChecking.value || eodSubmitting.value) return
  eodClosingTxnId.value = txnId
  try {
    const res = await closePendingChannelTopup(txnId)
    const st = res && Number(res.status)
    if (st === 1) {
      toast('通道确认已到账，已自动入账')
    } else if (st === 2) {
      toast('已关闭未付扫码单')
    } else {
      toast('已同步通道状态')
    }
    await runEodCheck(true)
  } catch (e: any) {
    toast((e && (e.msg || e.message)) || '同步/关单失败，请稍后重试')
  } finally {
    eodClosingTxnId.value = null
  }
}

function onFixUnsettledRow(u: EodUnsettledTable) {
  if (u.source === 'channel_gift' && u.canClose && u.txnId) {
    onCloseChannelIntent(u.txnId)
    return
  }
  if (u.source === 'channel_orphan') {
    if (!canViewOrphan.value) {
      toast('已付款未入账订单需店主或具备退款权限人员在工作台原路退回')
      return
    }
    jumpBackLive62WithIntent('workbench')
    return
  }
  if (u.source === 'channel_refund') {
    toast('通道退款对账中，请稍候点击「重新体检」')
    return
  }
  if (!u.onTable || u.quickOrder || u.reopened) {
    jumpBackLive62WithIntent('orders')
    return
  }
  jumpBackLive62WithIntent('clear_board')
}

function onFixUnsettled() {
  const list = (eodCheck.value && eodCheck.value.unsettledTables) || []
  if (list.some((it) => it.onTable)) {
    jumpBackLive62WithIntent('clear_board')
    return
  }
  if (list.some((it) => !it.source || it.source === 'order')) {
    jumpBackLive62WithIntent('orders')
    return
  }
  if (list.some((it) => it.source === 'channel_orphan')) {
    if (!canViewOrphan.value) {
      toast('已付款未入账订单需店主或具备退款权限人员在工作台原路退回')
      return
    }
    jumpBackLive62WithIntent('workbench')
    return
  }
  const closableGift = list.find((it) => it.source === 'channel_gift' && it.canClose && it.txnId)
  if (closableGift && closableGift.txnId) {
    onCloseChannelIntent(closableGift.txnId)
    return
  }
  toast('通道退款对账中，请稍候点击「重新体检」')
}

function onFixPendingClear() {
  jumpBackLive62WithIntent('clear_board')
}

function onFixTopupRow(tp: EodPendingTopup) {
  if (tp.source === 'channel_topup' && tp.canClose) {
    onCloseChannelIntent(tp.id)
    return
  }
  if (tp.source === 'channel_orphan') {
    if (!canViewOrphan.value) {
      toast('已付款未入账储值需店主或具备退款权限人员在工作台原路退回')
      return
    }
    jumpBackLive62WithIntent('workbench')
    return
  }
  if (tp.source === 'channel_refund') {
    toast('通道退款对账中，请稍候点击「重新体检」')
    return
  }
  if (canViewMemberTxn.value) {
    uni.navigateTo({ url: '/sub-report/member-txn/index' })
    return
  }
  jumpBackLive62WithIntent('member_list')
}

function onFixPendingTopups() {
  const list = (eodCheck.value && eodCheck.value.pendingTopups) || []
  if (list.some((tp) => tp.source === 'channel_orphan')) {
    if (!canViewOrphan.value) {
      toast('已付款未入账储值需店主或具备退款权限人员在工作台原路退回')
      return
    }
    jumpBackLive62WithIntent('workbench')
    return
  }
  const closable = list.find((tp) => tp.source === 'channel_topup' && tp.canClose)
  if (closable) {
    onCloseChannelIntent(closable.id)
    return
  }
  if (list.some((tp) => tp.source === 'member_undo')) {
    if (canViewMemberTxn.value) {
      uni.navigateTo({ url: '/sub-report/member-txn/index' })
      return
    }
    jumpBackLive62WithIntent('member_list')
    return
  }
  toast('通道退款对账中，请稍候点击「重新体检」')
}

function closeEodCashModal() {
  if (eodSubmitting.value) return
  eodCashOpen.value = false
  eodCashInput.value = ''
  eodRid.done()
}

async function confirmEodClose() {
  if (eodSubmitting.value) return
  const chk = eodCheck.value
  if (!chk) return
  let cashCountedFen: number | undefined = undefined
  let expectedShiftId: number | undefined = undefined
  if (chk.hasOpenShift) {
    const raw = eodCashInput.value.trim()
    if (raw === '') {
      toast('请先清点钱箱并输入实点现金金额')
      return
    }
    const parsedFen = parseYuanStrictToFen(raw)
    if (parsedFen == null) {
      toast('实点现金最多两位小数且须为非负数字')
      return
    }
    cashCountedFen = parsedFen
    if (cashCountedFen > 100000000) {
      toast('实点现金金额过大，请核对')
      return
    }
    expectedShiftId = chk.openShiftId || undefined
  }
  const sig = `${expectedShiftId || 0}:${cashCountedFen != null ? cashCountedFen : 'none'}`
  const requestId = eodRid.get(sig)
  eodSubmitting.value = true
  try {
    const res = await commitEodClose({ cashCountedFen, expectedShiftId, requestId })
    eodRid.done()
    eodCashOpen.value = false
    eodCashInput.value = ''
    eodResult.value = res
    if (res && res.nextBizDate) {
      noteBizDate(res.nextBizDate)
      todayStr.value = res.nextBizDate
    }
    try { uni.setStorageSync('bar_eod_shift_dirty', Date.now()) } catch (_) {}
    if (hasBizPerm.value) {
      fetchReport(fromDate.value || undefined, toDate.value || undefined)
    }
  } catch (e: any) {
    const code = e && e.code
    const msg = (e && (e.msg || e.message)) || '收银日结失败，请重试'
    if (code === EOD_REQUEST_ID_REUSED_CODE || code === EOD_ALREADY_ADVANCED_CODE) {
      eodRid.done()
      eodCashOpen.value = false
      toast(msg)
    } else if (code === EOD_BLOCKED_CODE || code === EOD_CASH_REQUIRED_CODE || code === EOD_SHIFT_CHANGED_CODE) {
      eodRid.done()
      eodCashOpen.value = false
      toast(msg)
      setTimeout(() => { runEodCheck(true) }, 300)
    } else {
      toast(msg)
    }
  } finally {
    eodSubmitting.value = false
  }
}

function closeEodResult(backToTables: boolean) {
  eodResult.value = null
  if (backToTables) {
    jumpBackLive62WithIntent('tables')
  }
}

function alignPreset(t: string, f: string, to: string) {
  if (!t || !f || !to) return
  if (f === t && to === t) {
    preset.value = 'today'
    customOpen.value = false
  } else if (f === shiftYmd(t, -1) && to === f) {
    preset.value = 'yesterday'
    customOpen.value = false
  } else if (f === shiftYmd(t, -6) && to === t) {
    preset.value = 'week7'
    customOpen.value = false
  } else if (f === monthStartYmd(t) && to === t) {
    preset.value = 'month'
    customOpen.value = false
  } else {
    preset.value = 'custom'
    customOpen.value = true
  }
}

async function fetchReport(qFrom?: string, qTo?: string) {
  const seq = ++reqSeq
  loading.value = true
  errMsg.value = ''
  const ready = await ensureReportReady(MODULE_IDS)
  if (seq !== reqSeq) return
  if (ready === 'redirect' || ready === 'denied') {
    loading.value = false
    if (ready === 'denied' && eodMode.value && canDoEod.value && !eodCheck.value) {
      runEodCheck(false)
    }
    return
  }
  if (ready === 'error') {
    loading.value = false
    const msg = '账号权限同步失败，请点击重试'
    errMsg.value = msg
    if (data.value) toast(msg)
    return
  }
  try {
    const res = await getBizReport(qFrom || qTo ? { fromDate: qFrom, toDate: qTo } : undefined)
    if (seq !== reqSeq) return
    data.value = res
    if (res && res.canSeeBooks && res.ledgerModuleOn && !fixedSaving.value) {
      fixedDailyInput.value = isMoneyMasked.value ? '' : formatFenInput(res.fixedDailyFen)
    }
    if (res && res.today) {
      todayStr.value = res.today
      noteBizDate(res.today)
    }
    if (res && res.fromDate) fromDate.value = res.fromDate
    if (res && res.toDate) toDate.value = res.toDate
    if (res && res.today && res.fromDate && res.toDate) {
      alignPreset(res.today, res.fromDate, res.toDate)
    }
  } catch (e: any) {
    if (seq !== reqSeq) return
    const msg = (e && (e.msg || e.message)) || '营业报表加载失败，请重试'
    errMsg.value = msg
    if (data.value) toast(msg)
  } finally {
    if (seq === reqSeq) loading.value = false
  }
}

function selectPreset(id: PresetId) {
  preset.value = id
  const t = effectiveToday.value
  if (id === 'custom') {
    customOpen.value = true
    return
  }
  customOpen.value = false
  if (id === 'today') {
    fetchReport()
  } else if (id === 'yesterday') {
    const y = t ? shiftYmd(t, -1) : ''
    fetchReport(y, y)
  } else if (id === 'week7') {
    const s = t ? shiftYmd(t, -6) : ''
    fetchReport(s, t)
  } else if (id === 'month') {
    const m = t ? monthStartYmd(t) : ''
    fetchReport(m, t)
  }
}

function onFromPick(e: any) {
  const v = String((e && e.detail && e.detail.value) || '').trim()
  if (!v) return
  const nextTo = !toDate.value || toDate.value < v ? v : toDate.value
  if (diffDaysYmd(v, nextTo) > 366) {
    toast('查询区间最长支持 366 天')
    return
  }
  preset.value = 'custom'
  customOpen.value = true
  fromDate.value = v
  toDate.value = nextTo
  fetchReport(fromDate.value, toDate.value)
}

function onToPick(e: any) {
  const v = String((e && e.detail && e.detail.value) || '').trim()
  if (!v) return
  const nextFrom = fromDate.value || v
  if (v < nextFrom) {
    toast('结束日期不能早于开始日期')
    return
  }
  if (diffDaysYmd(nextFrom, v) > 366) {
    toast('查询区间最长支持 366 天')
    return
  }
  preset.value = 'custom'
  customOpen.value = true
  fromDate.value = nextFrom
  toDate.value = v
  fetchReport(nextFrom, v)
}

const channelPctList = computed(() => {
  const d = data.value
  if (!d) return []
  const denom = Math.max(
    Math.abs(d.wxRev || 0)
      + Math.abs(d.aliRev || 0)
      + Math.abs(d.cashRev || 0)
      + Math.abs(d.meituanRev || 0)
      + Math.abs(d.douyinRev || 0)
      + Math.abs(d.grouponOtherRev || 0)
      + Math.abs(d.otherRev || 0),
    1,
  )
  const rows: { key: string; name: string; amount: number; pct: number; dotCls: string }[] = [
    { key: 'wx', name: '微信支付', amount: d.wxRev || 0, pct: Math.round((Math.max(0, d.wxRev || 0) / denom) * 100), dotCls: 'dot-wx' },
    { key: 'ali', name: '支付宝', amount: d.aliRev || 0, pct: Math.round((Math.max(0, d.aliRev || 0) / denom) * 100), dotCls: 'dot-ali' },
    { key: 'cash', name: '现金', amount: d.cashRev || 0, pct: Math.round((Math.max(0, d.cashRev || 0) / denom) * 100), dotCls: 'dot-cash' },
    { key: 'meituan', name: '美团券', amount: d.meituanRev || 0, pct: Math.round((Math.max(0, d.meituanRev || 0) / denom) * 100), dotCls: 'dot-mt' },
    { key: 'douyin', name: '抖音券', amount: d.douyinRev || 0, pct: Math.round((Math.max(0, d.douyinRev || 0) / denom) * 100), dotCls: 'dot-dy' },
  ]
  if ((d.grouponOtherRev || 0) !== 0) {
    rows.push({
      key: 'grp_other',
      name: '其他团购券',
      amount: d.grouponOtherRev || 0,
      pct: Math.round((Math.max(0, d.grouponOtherRev || 0) / denom) * 100),
      dotCls: 'dot-dy',
    })
  }
  if ((d.otherRev || 0) !== 0 || (d.customRevItems && d.customRevItems.length > 0)) {
    rows.push({
      key: 'other',
      name: '其他实收',
      amount: d.otherRev || 0,
      pct: Math.round((Math.max(0, d.otherRev || 0) / denom) * 100),
      dotCls: 'dot-other',
    })
  }
  return rows
})

const discountParts = computed(() => {
  const d = data.value
  if (!d) return []
  const arr: { label: string; amount: number }[] = []
  if (d.rateOff) arr.push({ label: '手动折扣', amount: d.rateOff })
  if (d.reduceOff) arr.push({ label: '手动减免', amount: d.reduceOff })
  if (d.voucherOff) arr.push({ label: '门店代金券', amount: d.voucherOff })
  if (d.promoOff) arr.push({ label: '活动优惠', amount: d.promoOff })
  if (d.memberPriceOff) arr.push({ label: '会员价', amount: d.memberPriceOff })
  if (d.wipeOff) arr.push({ label: '抹零', amount: d.wipeOff })
  if (d.grouponOff) arr.push({ label: '团购差价', amount: d.grouponOff })
  return arr
})

onLoad((opts: any) => {
  eodMode.value = String((opts && opts.eod) || '') === '1'
  const qFrom = opts && opts.fromDate ? String(opts.fromDate).trim() : ''
  const qTo = opts && opts.toDate ? String(opts.toDate).trim() : ''
  if (qFrom) fromDate.value = qFrom
  if (qTo) toDate.value = qTo
  if (qFrom || qTo) {
    preset.value = 'custom'
    customOpen.value = true
  }
  skipNextShow = true
  fetchReport(qFrom || undefined, qTo || undefined)
})

onShow(() => {
  if (skipNextShow) {
    skipNextShow = false
    return
  }
  fetchReport(fromDate.value || undefined, toDate.value || undefined)
  if (eodBlockerOpen.value && canDoEod.value) {
    runEodCheck(true)
  }
})
</script>

<template>
  <view class="rp-page" data-qa="report-biz-page">
    <!-- 顶部栏 -->
    <view class="rp-head" :style="'padding-top:' + headPad + 'px;padding-right:' + Math.max(16, capRight) + 'px;'">
      <view class="rp-head-l">
        <view class="rp-back" data-qa="biz-back" @click="goBack">‹</view>
        <view class="rp-title-wrap">
          <text class="rp-title">营业报表</text>
          <text class="rp-sub rp-mono">{{ (data && data.bizPeriodLabel) || '营业日统计' }} · {{ (data && data.orderCount) || 0 }} 单</text>
        </view>
      </view>
    </view>

    <!-- 营业日筛选栏 -->
    <view v-if="!accessDenied" class="rp-filter">
      <view class="rp-pills">
        <view
          v-for="p in BIZ_PRESETS"
          :key="p.id"
          class="rp-pill"
          :class="preset === p.id ? 'rp-pill-on' : ''"
          :data-qa="'biz-range-' + p.id"
          @click="selectPreset(p.id)"
        >{{ p.label }}</view>
      </view>
      <view v-if="customOpen" class="rp-date-row">
        <picker mode="date" :value="fromDate || effectiveToday" :end="effectiveToday" @change="onFromPick">
          <view class="rp-date-chip rp-mono" data-qa="biz-pick-from">{{ fromDate || '开始日期' }}</view>
        </picker>
        <text class="rp-date-sep">至</text>
        <picker mode="date" :value="toDate || effectiveToday" :start="fromDate || undefined" :end="effectiveToday" @change="onToPick">
          <view class="rp-date-chip rp-mono" data-qa="biz-pick-to">{{ toDate || '结束日期' }}</view>
        </picker>
      </view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="rp-scroll" style="height:0;min-height:0;">
      <view class="rp-body">
        <view v-if="eodOnlyFallback" class="rp-card rp-eod-guide" data-qa="biz-eod-only-card">
          <text class="rp-card-t">收银日结模式</text>
          <text class="rp-denied-d">当前账号未开启营业报表看数权限，您可以直接点击下方「收银日结」核对未完成项并完成日结。</text>
        </view>
        <view v-else-if="accessDenied" class="rp-denied" data-qa="biz-denied">
          <text class="rp-denied-t">暂无营业报表查看权限</text>
          <text class="rp-denied-d">当前职位未开启经营数据查看权限，或当前设备处于公共收银锁屏态</text>
          <view class="rp-denied-btn" @click="goBack">返回上一页</view>
        </view>
        <view v-else-if="loading && !data" class="rp-state">正在核算营业报表…</view>
        <view v-else-if="errMsg && !data" class="rp-state rp-state-err" @click="fetchReport(fromDate || undefined, toDate || undefined)">
          <text>{{ errMsg }}</text>
          <text class="rp-retry">点击重试</text>
        </view>

        <template v-else-if="data">
          <view v-if="errMsg" class="rp-err-bar" data-qa="biz-err-banner" @click="fetchReport(fromDate || undefined, toDate || undefined)">
            <text>{{ errMsg }}（当前仍展示 {{ data.fromDate === data.toDate ? data.fromDate : data.fromDate + ' ~ ' + data.toDate }} 数据）· 点击重试</text>
          </view>
          <!-- 核心三指标 Hero 卡 -->
          <view class="rp-hero" data-qa="biz-hero-card">
            <view class="rp-hero-top">
              <view class="rp-hero-l">
                <text class="rp-kicker">营业额（折后）</text>
                <text class="rp-big rp-mono" data-qa="biz-turnover">{{ money(data.turnover) }}</text>
              </view>
              <view class="rp-hero-r">
                <text class="rp-kicker">结清 / 单均</text>
                <text class="rp-hero-meta rp-mono">{{ data.orderCount }} 单 · {{ money(data.avgOrderAmount) }}</text>
              </view>
            </view>
            <view class="rp-hero-grid">
              <view class="rp-hero-cell">
                <text class="rp-cell-k">营业实收（落袋）</text>
                <text class="rp-cell-v rp-mono" data-qa="biz-actual-rev">{{ money(data.actualRev) }}</text>
              </view>
              <view class="rp-hero-sep"></view>
              <view class="rp-hero-cell">
                <text class="rp-cell-k">收款总额（含充值）</text>
                <text class="rp-cell-v rp-mono rp-val-hi" data-qa="biz-total-received">{{ money(data.totalReceived) }}</text>
              </view>
            </view>
          </view>

          <!-- 账目恒等核对卡 -->
          <view class="rp-card" data-qa="biz-recon-card">
            <view class="rp-card-head">
              <text class="rp-card-t">营业额与实收对账</text>
              <text class="rp-card-sub">全整数分算 · 0 分尾差</text>
            </view>
            <view class="rp-ledger">
              <view class="rp-row">
                <view class="rp-row-l">
                  <text class="rp-row-k">营业额（折后）</text>
                  <text class="rp-row-d">各实收渠道 + 会员本金 + 会员赠送</text>
                </view>
                <text class="rp-row-v rp-mono">{{ money(data.turnover) }}</text>
              </view>
              <view class="rp-row">
                <view class="rp-row-l">
                  <text class="rp-row-k">− 会员本金扣卡</text>
                  <text class="rp-row-d">消耗储值卡本金（充值当日已计入进账）</text>
                </view>
                <text class="rp-row-v rp-mono rp-val-crimson" data-qa="biz-member-principal">{{ money(-data.memberPrincipalSpend, true) }}</text>
              </view>
              <view class="rp-row">
                <view class="rp-row-l">
                  <text class="rp-row-k">− 会员赠送扣卡</text>
                  <text class="rp-row-d">消耗储值卡赠金，无新进账</text>
                </view>
                <text class="rp-row-v rp-mono rp-val-crimson" data-qa="biz-member-gift">{{ money(-data.memberGiftSpend, true) }}</text>
              </view>
              <view class="rp-row rp-row-em">
                <view class="rp-row-l">
                  <text class="rp-row-k-em">= 营业实收（各渠道落袋）</text>
                  <text class="rp-row-d">所有开启「计入实收」渠道净额之和</text>
                </view>
                <text class="rp-row-v-em rp-mono">{{ money(data.actualRev) }}</text>
              </view>
              <view class="rp-row">
                <view class="rp-row-l">
                  <text class="rp-row-k">+ 会员充值（净本金）</text>
                  <text class="rp-row-d">已扣除撤回充值，不含赠金与迁店期初</text>
                  <view v-if="data.topupMethods && data.topupMethods.length" class="rp-inline-tags">
                    <text v-for="(tm, idx) in data.topupMethods" :key="idx" class="rp-mini-tag rp-mono">{{ tm.label }} {{ money(tm.amount) }}</text>
                  </view>
                </view>
                <text class="rp-row-v rp-mono" data-qa="biz-card-topup">{{ money(data.cardTopup, true) }}</text>
              </view>
              <view class="rp-row rp-row-em">
                <view class="rp-row-l">
                  <text class="rp-row-k-em">= 收款总额</text>
                  <text class="rp-row-d">营业实收 + 会员充值 = 营业额 + 充值 − 扣卡</text>
                </view>
                <text class="rp-row-v-big rp-mono">{{ money(data.totalReceived) }}</text>
              </view>
            </view>
          </view>

          <!-- 各支付方式实收明细 -->
          <view class="rp-card" data-qa="biz-channels-card">
            <view class="rp-card-head">
              <text class="rp-card-t">各支付方式实收</text>
              <text class="rp-card-sub rp-mono">合计 {{ money(data.actualRev) }}</text>
            </view>
            <view class="rp-ch-list">
              <view v-for="ch in channelPctList" :key="ch.key" class="rp-ch-row">
                <view class="rp-ch-l">
                  <view class="rp-dot" :class="ch.dotCls"></view>
                  <text class="rp-ch-name">{{ ch.name }}</text>
                  <text v-if="ch.amount < 0" class="rp-ch-neg">净退</text>
                  <text v-else class="rp-ch-pct rp-mono">{{ ch.pct }}%</text>
                </view>
                <text class="rp-ch-val rp-mono">{{ money(ch.amount) }}</text>
              </view>
            </view>

            <!-- 自定义计入实收明细 -->
            <view v-if="data.customRevItems && data.customRevItems.length" class="rp-sub-box" data-qa="biz-custom-rev-box">
              <text class="rp-sub-title">其他自定义实收明细</text>
              <view v-for="(it, idx) in data.customRevItems" :key="idx" class="rp-sub-row">
                <text class="rp-sub-k">{{ it.name }}</text>
                <text class="rp-sub-v rp-mono">{{ money(it.amount) }}</text>
              </view>
            </view>

            <!-- 非实收单列 -->
            <view v-if="data.nonRevAmount !== 0 || (data.nonRevItems && data.nonRevItems.length)" class="rp-sub-box rp-sub-box-muted" data-qa="biz-non-rev-box">
              <view class="rp-sub-head">
                <text class="rp-sub-title">非实收方式（单列不计实收）</text>
                <text class="rp-sub-v rp-mono">{{ money(data.nonRevAmount) }}</text>
              </view>
              <view v-for="(it, idx) in data.nonRevItems" :key="idx" class="rp-sub-row">
                <text class="rp-sub-k">{{ it.name }}</text>
                <text class="rp-sub-v rp-mono">{{ money(it.amount) }}</text>
              </view>
            </view>
          </view>

          <!-- 优惠让利与赠退 -->
          <view class="rp-card" data-qa="biz-discount-card">
            <view class="rp-card-head">
              <text class="rp-card-t">优惠让利与赠退</text>
              <text class="rp-card-sub">已在折后营业额中扣减</text>
            </view>
            <view class="rp-stat-grid">
              <view class="rp-stat-cell">
                <text class="rp-cell-k">优惠让利</text>
                <text class="rp-stat-v rp-mono" data-qa="biz-discount-amt">{{ money(data.discountAmount) }}</text>
              </view>
              <view class="rp-stat-cell">
                <text class="rp-cell-k">赠酒（{{ data.giftCount }} 份）</text>
                <text class="rp-stat-v rp-mono">{{ money(data.giftAmount) }}</text>
              </view>
              <view class="rp-stat-cell">
                <text class="rp-cell-k">退单（{{ data.voidCount }} 份）</text>
                <text class="rp-stat-v rp-mono">{{ money(data.voidAmount) }}</text>
              </view>
              <view class="rp-stat-cell">
                <text class="rp-cell-k">退款（{{ data.refundCount }} 笔）</text>
                <text class="rp-stat-v rp-mono">{{ money(data.refundAmount) }}</text>
              </view>
            </view>
            <view v-if="discountParts.length" class="rp-inline-tags rp-tags-pad">
              <text v-for="(dp, idx) in discountParts" :key="idx" class="rp-mini-tag rp-mono">{{ dp.label }} {{ money(dp.amount) }}</text>
            </view>
          </view>

          <!-- v1.7.0 #7：支出与净结余（优惠模块正下方，随营业日区间动态统计；固定开销日摊与净结余仅店主/账本权限可见） -->
          <view class="rp-card" data-qa="biz-expense-card">
            <view class="rp-card-head">
              <text class="rp-card-t">{{ data.canSeeBooks ? '支出与净结余' : '当期现金支出' }}</text>
              <text class="rp-card-sub">{{ isTodayView ? '今日营业日' : '随区间动态统计' }}</text>
            </view>

            <!-- 汇总指标：有账本权限显示总支出与净结余；普通授权员工仅展示当期现金支出 -->
            <view v-if="data.canSeeBooks" class="rp-snap-grid">
              <view class="rp-snap-cell">
                <text class="rp-cell-k">当期总支出</text>
                <text class="rp-snap-v rp-mono" data-qa="biz-total-expense">{{ money(data.totalExpense || 0) }}</text>
                <text class="rp-exp-sub rp-mono">
                  固定 {{ money(data.fixedExpense || 0) }} · 零散 {{ money(data.manualExpense || 0) }}{{ (data.feeExpense || 0) !== 0 ? ' · 手续费 ' + money(data.feeExpense || 0) : '' }}
                </text>
              </view>
              <view class="rp-snap-cell">
                <text class="rp-cell-k">当期净结余</text>
                <text
                  class="rp-snap-v rp-mono"
                  :class="(data.netBalance || 0) < 0 ? 'rp-val-crimson' : 'rp-val-hi'"
                  data-qa="biz-net-balance"
                >{{ money(data.netBalance || 0) }}</text>
                <text class="rp-exp-sub">营业实收 − 总支出</text>
              </view>
            </view>
            <view v-else class="rp-exp-staff-sum" data-qa="biz-manual-expense">
              <text class="rp-row-k">当期现金支出合计（{{ data.expenseItemCount || 0 }} 笔）</text>
              <text class="rp-snap-v rp-mono">{{ money(data.manualExpense || 0) }}</text>
            </view>

            <!-- 固定开销日摊（仅店主/账本权限可见；今日态店主支持原地编辑） -->
            <view v-if="data.canSeeBooks && data.ledgerModuleOn" class="rp-exp-fixed" data-qa="biz-fixed-row">
              <view class="rp-exp-fixed-l">
                <text class="rp-row-k">{{ isTodayView ? '固定开销日摊（房租/工资等）' : '固定开销区间分摊（房租/工资等）' }}</text>
                <text v-if="isTodayView && (data.fixedExpense || 0) === 0 && (data.fixedDailyFen || 0) > 0" class="rp-row-d">
                  已设日摊 {{ money(data.fixedDailyFen) }}/天 · 门店首笔收款后自动按天分摊
                </text>
                <text v-else-if="isTodayView && data.canEditFixed" class="rp-row-d">
                  今日已分摊 {{ money(data.fixedExpense || 0) }} · 修改日摊自动按本月天数同步
                </text>
              </view>
              <view v-if="isTodayView && data.canEditFixed && !isMoneyMasked" class="rp-exp-fixed-edit">
                <input
                  type="digit"
                  :value="fixedDailyInput"
                  placeholder="元/天"
                  placeholder-style="color:#6F768A"
                  class="rp-exp-fixed-in rp-mono"
                  data-qa="biz-fixed-input"
                  @input="fixedDailyInput = inputVal($event)"
                />
                <view
                  class="rp-exp-fixed-btn"
                  :class="fixedSaving ? 'rp-eod-btn-busy' : ''"
                  data-qa="biz-fixed-save-btn"
                  @click="saveFixedDailyNow()"
                >{{ fixedSaving ? '保存…' : '更新' }}</view>
              </view>
              <text v-else class="rp-row-v rp-mono" data-qa="biz-fixed-amt">{{ money(data.fixedExpense || 0) }}</text>
            </view>
            <view v-else-if="data.canSeeBooks && !data.ledgerModuleOn" class="rp-exp-note">
              门店未开通记账模块，当前仅统计当班现金支出
            </view>

            <!-- 当期零散支出明细 -->
            <view class="rp-sub-box" data-qa="biz-expense-list">
              <view class="rp-sub-head">
                <text class="rp-sub-title">{{ data.canSeeBooks ? '当期零散支出明细' : '当期现金支出明细' }}（{{ data.expenseItemCount || 0 }} 笔）</text>
                <text class="rp-sub-v rp-mono">{{ money(data.manualExpense || 0) }}</text>
              </view>
              <view v-if="!expenseItemsList.length" class="rp-exp-empty">当前区间暂无零散支出记录</view>
              <view v-else class="rp-exp-list">
                <view v-for="(ex, idx) in expenseItemsList" :key="ex.source + '-' + ex.id + '-' + idx" class="rp-exp-item">
                  <view class="rp-exp-item-l">
                    <view class="rp-exp-item-top">
                      <text class="rp-exp-cat">{{ ex.categoryName }}</text>
                      <text class="rp-exp-src">{{ ex.source === 'cash' ? '钱箱现金' : '记账零散' }}</text>
                      <text v-if="ex.note" class="rp-exp-memo">{{ ex.note }}</text>
                    </view>
                    <text class="rp-exp-meta rp-mono">{{ ex.spentByName || '员工' }} · {{ formatExpTime(ex.spentAt, ex.bizDate) }}</text>
                  </view>
                  <text class="rp-exp-amt rp-mono">{{ money(ex.amount) }}</text>
                </view>
                <text v-if="(data.expenseItemCount || 0) > expenseItemsList.length" class="rp-exp-more">
                  仅展示最近 {{ expenseItemsList.length }} 笔（共 {{ data.expenseItemCount }} 笔）
                </text>
              </view>
            </view>

            <!-- 今日态原地记一笔零散开销 -->
            <view
              v-if="isTodayView && canAddAnyExpense"
              class="rp-exp-add-btn"
              data-qa="biz-add-expense-btn"
              @click="openAddExpModal()"
            >+ 记一笔零散开销</view>
          </view>

          <!-- 实时未结与累计签单 -->
          <view class="rp-card" data-qa="biz-snapshot-card">
            <view class="rp-card-head">
              <text class="rp-card-t">实时在桌未结与挂账</text>
              <text class="rp-card-sub">门店实时快照 · 不随日期回溯</text>
            </view>
            <view class="rp-snap-grid">
              <view class="rp-snap-cell">
                <text class="rp-cell-k">当前在桌未结（{{ data.activeUnpaidCount }} 单）</text>
                <text class="rp-snap-v rp-mono" :class="data.activeUnpaidAmount > 0 ? 'rp-val-blue' : ''" data-qa="biz-active-unpaid">{{ money(data.activeUnpaidAmount) }}</text>
              </view>
              <view class="rp-snap-cell">
                <text class="rp-cell-k">累计签单未回（{{ data.unpaidCreditCount }} 笔）</text>
                <text class="rp-snap-v rp-mono" :class="data.unpaidCreditAmount > 0 ? 'rp-val-crimson' : ''" data-qa="biz-unpaid-credit">{{ money(data.unpaidCreditAmount) }}</text>
              </view>
            </view>
          </view>
        </template>
      </view>
    </scroll-view>

    <!-- 1.4.0 Slice 6（#22/#23）最底部收银日结动作栏 -->
    <view v-if="canDoEod" class="rp-eod-dock" data-qa="biz-eod-dock">
      <view class="rp-eod-dock-l">
        <text class="rp-eod-dock-t">收银日结</text>
        <text class="rp-eod-dock-s rp-mono">营业日 {{ effectiveToday }} · 核对未完成项并结班日结</text>
      </view>
      <view
        class="rp-eod-btn"
        :class="eodChecking ? 'rp-eod-btn-busy' : ''"
        data-qa="biz-eod-btn"
        @click="runEodCheck(true)"
      >{{ eodChecking ? '体检中…' : '收银日结' }}</view>
    </view>

    <!-- 暗黑自绘：未完成项阻断弹窗（4 类 + 待清台，排除员工入职审批） -->
    <view v-if="eodBlockerOpen && eodCheck" class="rp-modal-mask" data-qa="eod-blocker-modal">
      <view class="rp-modal-bg" @click="eodBlockerOpen = false"></view>
      <view class="rp-modal-sheet">
        <view class="rp-modal-head">
          <view class="rp-modal-head-l">
            <text class="rp-modal-title">还有 {{ eodCheck.totalBlockerCount }} 项未完成，暂不能日结</text>
            <text class="rp-modal-sub rp-mono">营业日 {{ eodCheck.bizDate }} · 请先逐项处理完成（员工入职审批不阻断日结）</text>
          </view>
          <view class="rp-modal-close" @click="eodBlockerOpen = false">✕</view>
        </view>

        <scroll-view scroll-y enhanced :show-scrollbar="false" class="rp-modal-scroll" style="height:0;min-height:0;">
          <view class="rp-blk-list">
            <!-- 1. 待处理审批 -->
            <view v-if="eodCheck.pendingApprovals.length > 0" class="rp-blk-card" data-qa="eod-blk-approvals">
              <view class="rp-blk-top">
                <view class="rp-blk-title-row">
                  <view class="rp-blk-dot"></view>
                  <text class="rp-blk-name">待处理审批</text>
                  <text class="rp-blk-badge rp-mono">{{ eodCheck.pendingApprovals.length }} 项</text>
                </view>
                <view class="rp-blk-go" data-qa="eod-fix-approvals" @click="onFixApprovals()">去完成 ›</view>
              </view>
              <view class="rp-blk-items">
                <view v-for="it in eodCheck.pendingApprovals.slice(0, 3)" :key="'ap-' + it.reqType + '-' + it.id" class="rp-blk-row">
                  <text class="rp-blk-row-l">{{ it.tableNo ? it.tableNo + ' · ' : '' }}{{ it.reqTypeLabel }}</text>
                  <text class="rp-blk-row-r">{{ it.applicantName || it.reason || '待审核' }}</text>
                </view>
                <text v-if="eodCheck.pendingApprovals.length > 3" class="rp-blk-more">另有 {{ eodCheck.pendingApprovals.length - 3 }} 项待审核</text>
              </view>
            </view>

            <!-- 2. 待审核盘点单 -->
            <view v-if="eodCheck.pendingStockChecks.length > 0" class="rp-blk-card" data-qa="eod-blk-stock">
              <view class="rp-blk-top">
                <view class="rp-blk-title-row">
                  <view class="rp-blk-dot"></view>
                  <text class="rp-blk-name">待审核盘点单</text>
                  <text class="rp-blk-badge rp-mono">{{ eodCheck.pendingStockChecks.length }} 张</text>
                </view>
                <view class="rp-blk-go" data-qa="eod-fix-stock" @click="onFixStockChecks()">去完成 ›</view>
              </view>
              <view class="rp-blk-items">
                <view v-for="doc in eodCheck.pendingStockChecks.slice(0, 3)" :key="'pd-' + doc.id" class="rp-blk-row">
                  <text class="rp-blk-row-l rp-mono">{{ doc.docNo }}</text>
                  <text class="rp-blk-row-r">{{ doc.createdByName || '待审核' }}</text>
                </view>
                <text v-if="eodCheck.pendingStockChecks.length > 3" class="rp-blk-more">另有 {{ eodCheck.pendingStockChecks.length - 3 }} 张待审核</text>
              </view>
            </view>

            <!-- 3. 未结 / 处理中订单 -->
            <view v-if="eodCheck.unsettledTables.length > 0" class="rp-blk-card" data-qa="eod-blk-unsettled">
              <view class="rp-blk-top">
                <view class="rp-blk-title-row">
                  <view class="rp-blk-dot"></view>
                  <text class="rp-blk-name">未结 / 处理中订单</text>
                  <text class="rp-blk-badge rp-mono">{{ eodCheck.unsettledTables.length }} 项</text>
                </view>
                <view class="rp-blk-go" data-qa="eod-fix-unsettled" @click="onFixUnsettled()">去完成 ›</view>
              </view>
              <view class="rp-blk-items">
                <view
                  v-for="u in eodCheck.unsettledTables.slice(0, 5)"
                  :key="(u.source || 'order') + '-' + (u.txnId || u.orderId)"
                  class="rp-blk-row rp-blk-row-tap"
                  @click="onFixUnsettledRow(u)"
                >
                  <text class="rp-blk-row-l">{{ u.tableNo }} · {{ u.reason }}</text>
                  <view
                    v-if="u.source === 'channel_gift' && u.canClose && u.txnId"
                    class="rp-blk-act-btn"
                    data-qa="eod-close-gift"
                    @click.stop="onCloseChannelIntent(u.txnId)"
                  >{{ eodClosingTxnId === u.txnId ? '同步中…' : '同步/关单' }}</view>
                  <text v-else-if="u.source === 'channel_orphan'" class="rp-blk-row-r rp-val-crimson">{{ canRefundOrphan ? '去工作台退回 ›' : (canViewOrphan ? '去工作台查看 ›' : '需退款权限') }}</text>
                  <text v-else-if="!u.amountMasked && u.unpaidAmountFen > 0" class="rp-blk-row-r rp-mono rp-val-crimson">欠 {{ money(u.unpaidAmountFen) }} ›</text>
                  <text v-else class="rp-blk-row-r">去处理 ›</text>
                </view>
                <text v-if="hasMixedUnsettled" class="rp-blk-tip">同时存在在桌单与离桌/直点单，可直接点击上方具体行分别直达处理</text>
                <text v-if="eodCheck.unsettledTables.length > 5" class="rp-blk-more">另有 {{ eodCheck.unsettledTables.length - 5 }} 项未结订单</text>
              </view>
            </view>

            <!-- 4. 已付清待清台物理桌 -->
            <view v-if="eodCheck.pendingClearTables.length > 0" class="rp-blk-card" data-qa="eod-blk-clear">
              <view class="rp-blk-top">
                <view class="rp-blk-title-row">
                  <view class="rp-blk-dot rp-blk-dot-silver"></view>
                  <text class="rp-blk-name">已付清待清台</text>
                  <text class="rp-blk-badge rp-blk-badge-silver rp-mono">{{ eodCheck.pendingClearTables.length }} 桌</text>
                </view>
                <view class="rp-blk-go" data-qa="eod-fix-clear" @click="onFixPendingClear()">去完成 ›</view>
              </view>
              <view class="rp-blk-items">
                <view v-for="pc in eodCheck.pendingClearTables.slice(0, 4)" :key="'pc-' + pc.tableId" class="rp-blk-row">
                  <text class="rp-blk-row-l">{{ pc.tableNo }}{{ pc.areaName ? ' · ' + pc.areaName : '' }}</text>
                  <text class="rp-blk-row-r">{{ pc.reason }}</text>
                </view>
                <text v-if="eodCheck.pendingClearTables.length > 4" class="rp-blk-more">另有 {{ eodCheck.pendingClearTables.length - 4 }} 桌待清台</text>
              </view>
            </view>

            <!-- 5. 未完成会员充值 / 退款 -->
            <view v-if="eodCheck.pendingTopups.length > 0" class="rp-blk-card" data-qa="eod-blk-topups">
              <view class="rp-blk-top">
                <view class="rp-blk-title-row">
                  <view class="rp-blk-dot"></view>
                  <text class="rp-blk-name">未完成会员充值 / 退款</text>
                  <text class="rp-blk-badge rp-mono">{{ eodCheck.pendingTopups.length }} 笔</text>
                </view>
                <view class="rp-blk-go" data-qa="eod-fix-topup" @click="onFixPendingTopups()">去完成 ›</view>
              </view>
              <view class="rp-blk-items">
                <view
                  v-for="tp in eodCheck.pendingTopups.slice(0, 4)"
                  :key="tp.source + '-' + tp.id"
                  class="rp-blk-row rp-blk-row-tap"
                  @click="onFixTopupRow(tp)"
                >
                  <text class="rp-blk-row-l">{{ tp.statusText }}{{ tp.customerName ? ' · ' + tp.customerName : '' }}{{ !tp.amountMasked && tp.amountFen > 0 ? ' · ' + money(tp.amountFen) : '' }}</text>
                  <view
                    v-if="tp.source === 'channel_topup' && tp.canClose"
                    class="rp-blk-act-btn"
                    data-qa="eod-close-topup"
                    @click.stop="onCloseChannelIntent(tp.id)"
                  >{{ eodClosingTxnId === tp.id ? '同步中…' : '同步/关单' }}</view>
                  <view
                    v-else-if="tp.source === 'member_undo' && canContinueMemberUndo"
                    class="rp-blk-act-btn"
                    data-qa="eod-continue-member-undo"
                    @click.stop="onContinueMemberUndo(tp.id)"
                  >{{ eodUndoingTxnId === tp.id ? '续退中…' : '继续退款' }}</view>
                  <text v-else-if="tp.source === 'channel_orphan'" class="rp-blk-row-r rp-val-crimson">{{ canRefundOrphan ? '去工作台退回 ›' : (canViewOrphan ? '去工作台查看 ›' : '需退款权限') }}</text>
                  <text v-else-if="tp.source === 'channel_refund'" class="rp-blk-row-r">对账中</text>
                  <text v-else class="rp-blk-row-r">查看 ›</text>
                </view>
                <text v-if="eodCheck.pendingTopups.length > 4" class="rp-blk-more">另有 {{ eodCheck.pendingTopups.length - 4 }} 笔待处理</text>
              </view>
            </view>
          </view>
        </scroll-view>

        <view class="rp-modal-foot">
          <view class="rp-btn-ghost" @click="runEodCheck(true)">{{ eodChecking ? '复核中…' : '重新体检' }}</view>
          <view class="rp-btn-silver" @click="eodBlockerOpen = false">我知道了</view>
        </view>
      </view>
    </view>

    <!-- 暗黑自绘：实点现金录入与日结确认窗（盲盘模式：提交前绝不显示应有现金） -->
    <view v-if="eodCashOpen && eodCheck" class="rp-modal-mask" data-qa="eod-cash-modal">
      <view class="rp-modal-bg" @click="closeEodCashModal()"></view>
      <view class="rp-modal-sheet rp-modal-sheet-compact">
        <view class="rp-modal-head">
          <view class="rp-modal-head-l">
            <text class="rp-modal-title">{{ eodCheck.hasOpenShift ? '收银日结 · 录入实点现金' : '确认收银日结' }}</text>
            <text class="rp-modal-sub">{{ eodCheck.hasOpenShift ? '先点现金再核账 · 自动交班推老板验收 + 日结库存单 + 打日结小票' : '当前无进行中班次 · 记录今日收银日结台账（不锁死半夜继续营业）' }}</text>
          </view>
          <view class="rp-modal-close" @click="closeEodCashModal()">✕</view>
        </view>

        <view class="rp-eod-summary">
          <view class="rp-eod-srow">
            <text class="rp-eod-sk">营业日</text>
            <text class="rp-eod-sv rp-mono">{{ eodCheck.closeBizDate || eodCheck.bizDate }}</text>
          </view>
          <view v-if="eodCheck.closeBizDate && eodCheck.closeBizDate !== eodCheck.bizDate" class="rp-eod-srow">
            <text class="rp-eod-sk">补结说明</text>
            <text class="rp-eod-sv">补结昨日未日结营业日（不影响今日 {{ eodCheck.bizDate }} 正常营业）</text>
          </view>
          <view class="rp-eod-srow">
            <text class="rp-eod-sk">未完成项体检</text>
            <text class="rp-eod-sv rp-eod-ok">全部清零 ✓</text>
          </view>
          <view v-if="eodCheck.hasOpenShift" class="rp-eod-srow">
            <text class="rp-eod-sk">待结班次 / 备用金</text>
            <text class="rp-eod-sv rp-mono">#{{ eodCheck.openShiftId }} · {{ money(eodCheck.openShiftFloatFen) }}</text>
          </view>
        </view>

        <view v-if="eodCheck.hasOpenShift" class="rp-eod-input-box">
          <text class="rp-eod-label">请清点钱箱输入实点现金（元）</text>
          <input
            type="digit"
            :value="eodCashInput"
            placeholder="输入钱箱实点现金金额"
            class="rp-eod-input rp-mono"
            data-qa="eod-cash-input"
            @input="eodCashInput = inputVal($event)"
          />
          <text class="rp-eod-hint">日结后营业日将立即推进至下一天（不锁死半夜继续营业，新客到店自动开启下一营业日新班；次日 06:00 前再次交班请走普通交班对账）</text>
        </view>

        <view class="rp-modal-foot">
          <view class="rp-btn-ghost" @click="closeEodCashModal()">取消</view>
          <view
            class="rp-btn-crimson"
            :class="eodSubmitting ? 'rp-eod-btn-busy' : ''"
            data-qa="eod-confirm-btn"
            @click="confirmEodClose()"
          >{{ eodSubmitting ? '日结执行中…' : '确认收银日结' }}</view>
        </view>
      </view>
    </view>

        <!-- 1.5.0 #11 暗黑自绘：营业日已提前推进至次日提示窗 -->
    <view v-if="eodPreAdvOpen && eodCheck" class="rp-modal-mask" data-qa="eod-preadv-modal">
      <view class="rp-modal-bg" @click="eodPreAdvOpen = false"></view>
      <view class="rp-modal-sheet rp-modal-sheet-compact">
        <view class="rp-modal-head">
          <view class="rp-modal-head-l">
            <text class="rp-modal-title">当前营业日已预推进至次日</text>
            <text class="rp-modal-sub rp-mono">当前营业日 {{ eodCheck.bizDate }} · 自然营业日 {{ eodCheck.naturalBizDate || '' }}</text>
          </view>
          <view class="rp-modal-close" @click="eodPreAdvOpen = false">✕</view>
        </view>
        <view class="rp-eod-summary">
          <view class="rp-eod-srow">
            <text class="rp-eod-sk">状态说明</text>
            <text class="rp-eod-sv">已完成本日收银日结，次日 06:00 前不可重复日结</text>
          </view>
          <view class="rp-eod-srow">
            <text class="rp-eod-sk">凌晨续营业交班</text>
            <text class="rp-eod-sv">如有新开班次，请前往工作台走「交班对账」</text>
          </view>
        </view>
        <view class="rp-modal-foot">
          <view class="rp-btn-silver" @click="eodPreAdvOpen = false">我知道了</view>
        </view>
      </view>
    </view>

    <!-- 暗黑自绘：收银日结完成回执弹窗 -->
    <view v-if="eodResult" class="rp-modal-mask" data-qa="eod-result-modal">
      <view class="rp-modal-bg" @click="closeEodResult(false)"></view>
      <view class="rp-modal-sheet rp-modal-sheet-compact">
        <view class="rp-modal-head">
          <view class="rp-modal-head-l">
            <text class="rp-modal-title">收银日结已完成</text>
            <text class="rp-modal-sub rp-mono">已结营业日 {{ eodResult.bizDate }}{{ eodResult.alreadyDone ? '（幂等回执）' : '' }}</text>
          </view>
          <view class="rp-modal-close" @click="closeEodResult(false)">✕</view>
        </view>

        <view class="rp-eod-summary">
          <view v-if="eodResult.nextBizDate" class="rp-eod-srow">
            <text class="rp-eod-sk">当前营业日已推进至</text>
            <text class="rp-eod-sv rp-eod-ok rp-mono">{{ eodResult.nextBizDate }}</text>
          </view>
          <view class="rp-eod-srow">
            <text class="rp-eod-sk">交班状态</text>
            <text class="rp-eod-sv">{{ eodResult.shiftClosed ? ('交班对账 #' + eodResult.shiftId + '（已推老板验收）') : '无开放班次，已归档日结台账' }}</text>
          </view>
          <view v-if="eodResult.shiftClosed" class="rp-eod-srow">
            <text class="rp-eod-sk">实点现金</text>
            <text class="rp-eod-sv rp-mono">{{ money(eodResult.cashCountedFen) }}</text>
          </view>
          <view v-if="eodResult.shiftClosed && eodResult.cashDiffFen != null" class="rp-eod-srow">
            <text class="rp-eod-sk">现金差额</text>
            <text class="rp-eod-sv rp-mono" :class="eodResult.cashDiffFen !== 0 ? 'rp-val-crimson' : ''">{{ money(eodResult.cashDiffFen, true) }}</text>
          </view>
          <view v-if="eodResult.shiftClosed" class="rp-eod-srow">
            <text class="rp-eod-sk">自动化联动</text>
            <text class="rp-eod-sv">已生成日结库存单 · 已推送小票打印</text>
          </view>
        </view>

        <view class="rp-modal-foot">
          <view class="rp-btn-ghost" @click="closeEodResult(false)">留在报表</view>
          <view class="rp-btn-silver" @click="closeEodResult(true)">返回桌台</view>
        </view>
      </view>
    </view>

    <!-- v1.7.0 #7 暗黑自绘：记一笔零散开销弹窗（支持钱箱现金 / 非钱箱记账双通道，禁 uni.showModal） -->
    <view v-if="addExpOpen" class="rp-modal-mask" data-qa="biz-add-expense-modal">
      <view class="rp-modal-bg" @click="closeAddExpModal()"></view>
      <view class="rp-modal-sheet rp-modal-sheet-compact">
        <view class="rp-modal-head">
          <view class="rp-modal-head-l">
            <text class="rp-modal-title">记一笔零散开销</text>
            <text class="rp-modal-sub">{{ expSource === 'cash' ? '从钱箱支出的现金开销，自动计入当前营业班盲盘扣减' : '非钱箱途径（微信/转账等）零散开销，计入今日营业支出' }}</text>
          </view>
          <view class="rp-modal-close" @click="closeAddExpModal()">✕</view>
        </view>

        <view class="rp-exp-form">
          <view v-if="canAddCashExpense && canAddLedgerExpense" class="rp-exp-src-row">
            <view
              class="rp-exp-src-pill"
              :class="expIsCash ? 'rp-pill-on' : ''"
              data-qa="biz-exp-src-cash"
              @click="expSource = 'cash'"
            >钱箱现金支出</view>
            <view
              class="rp-exp-src-pill"
              :class="!expIsCash ? 'rp-pill-on' : ''"
              data-qa="biz-exp-src-ledger"
              @click="expSource = 'ledger'"
            >非钱箱零散开销</view>
          </view>

          <view class="rp-exp-field">
            <text class="rp-eod-label">支出金额（元）</text>
            <input
              type="digit"
              :value="expAmtInput"
              placeholder="输入金额（如 50 或 38.5）"
              placeholder-style="color:#6F768A"
              class="rp-eod-input rp-mono"
              data-qa="biz-exp-amt-input"
              @input="expAmtInput = inputVal($event)"
            />
          </view>

          <view class="rp-exp-field">
            <text class="rp-eod-label">支出类别</text>
            <view class="rp-exp-cats">
              <view
                v-for="c in EXP_CATS"
                :key="c.v"
                class="rp-exp-cat-pill"
                :class="expCat === c.v ? 'rp-pill-on' : ''"
                :data-qa="'biz-exp-cat-' + c.v"
                @click="expCat = c.v"
              >{{ c.label }}</view>
            </view>
          </view>

          <view class="rp-exp-field">
            <text class="rp-eod-label">支出说明（选填）</text>
            <input
              :value="expNoteInput"
              :maxlength="50"
              placeholder="花在哪（如 买冰块 / 采购水果）"
              placeholder-style="color:#6F768A"
              class="rp-exp-note-in"
              data-qa="biz-exp-note-input"
              @input="expNoteInput = inputVal($event)"
            />
          </view>
        </view>

        <view class="rp-modal-foot">
          <view class="rp-btn-ghost" @click="closeAddExpModal()">取消</view>
          <view
            class="rp-btn-silver"
            :class="addExpSubmitting ? 'rp-eod-btn-busy' : ''"
            data-qa="biz-exp-submit-btn"
            @click="submitAddExp()"
          >{{ addExpSubmitting ? '保存中…' : '保存支出' }}</view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.rp-page {
  width: 100%;
  height: 100vh;
  background: #060609;
  color: #F4F6FA;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  box-sizing: border-box;
}
.rp-mono {
  font-family: "Outfit", -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif;
  font-variant-numeric: tabular-nums;
}
.rp-head {
  padding: 14px 16px 10px;
  background: #0B0B10;
  border-bottom: 1px solid rgba(255, 255, 255, 0.07);
  flex-shrink: 0;
}
.rp-head-l {
  display: flex;
  align-items: center;
  gap: 10px;
}
.rp-back {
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
.rp-title-wrap {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.rp-title {
  font-size: 16px;
  font-weight: 600;
  color: #F4F6FA;
}
.rp-sub {
  font-size: 11px;
  color: #8E95A8;
}
.rp-filter {
  padding: 10px 14px;
  background: #0A0A0F;
  border-bottom: 1px solid rgba(255, 255, 255, 0.06);
  display: flex;
  flex-direction: column;
  gap: 8px;
  flex-shrink: 0;
}
.rp-pills {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.rp-pill {
  padding: 5px 12px;
  border-radius: 999px;
  font-size: 12px;
  color: #9DA4B8;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.08);
}
.rp-pill-on {
  background: #E5E8F0;
  color: #0B0B10;
  border-color: #E5E8F0;
  font-weight: 600;
}
.rp-date-row {
  display: flex;
  align-items: center;
  gap: 8px;
}
.rp-date-chip {
  padding: 6px 12px;
  border-radius: 10px;
  background: #13131A;
  border: 1px solid rgba(255, 255, 255, 0.12);
  font-size: 12px;
  color: #E5E8F0;
}
.rp-date-sep {
  font-size: 11px;
  color: #6F768A;
}
.rp-scroll {
  flex: 1;
  width: 100%;
}
.rp-body {
  padding: 12px 14px 36px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.rp-state {
  padding: 48px 16px;
  text-align: center;
  font-size: 13px;
  color: #8E95A8;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.rp-state-err {
  color: #E06478;
}
.rp-retry {
  font-size: 12px;
  color: #CFD6E6;
}
.rp-hero {
  background: linear-gradient(155deg, #161621 0%, #0E0E14 100%);
  border: 1px solid rgba(255, 255, 255, 0.1);
  border-radius: 18px;
  padding: 16px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.rp-hero-top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}
.rp-hero-l {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.rp-hero-r {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 4px;
}
.rp-kicker {
  font-size: 11px;
  color: #8E95A8;
}
.rp-big {
  font-size: 28px;
  font-weight: 700;
  color: #F4F6FA;
  line-height: 1.1;
}
.rp-hero-meta {
  font-size: 12px;
  color: #CFD6E6;
}
.rp-hero-grid {
  display: flex;
  align-items: center;
  padding-top: 12px;
  border-top: 1px solid rgba(255, 255, 255, 0.08);
}
.rp-hero-cell {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.rp-hero-sep {
  width: 1px;
  height: 30px;
  background: rgba(255, 255, 255, 0.08);
  margin: 0 12px;
}
.rp-cell-k {
  font-size: 11px;
  color: #8E95A8;
}
.rp-cell-v {
  font-size: 16px;
  font-weight: 600;
  color: #E5E8F0;
}
.rp-val-hi {
  color: #F4F6FA;
}
.rp-val-crimson {
  color: #E06478;
}
.rp-val-blue {
  color: #8AB8FF;
}
.rp-card {
  background: #0F0F14;
  border: 1px solid rgba(255, 255, 255, 0.08);
  border-radius: 16px;
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.rp-card-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
}
.rp-card-t {
  font-size: 13.5px;
  font-weight: 600;
  color: #F4F6FA;
}
.rp-card-sub {
  font-size: 11px;
  color: #7D8498;
}
.rp-ledger {
  display: flex;
  flex-direction: column;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.02);
  border: 1px solid rgba(255, 255, 255, 0.06);
  overflow: hidden;
}
.rp-row {
  padding: 11px 12px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.05);
}
.rp-row:last-child {
  border-bottom: none;
}
.rp-row-em {
  background: rgba(255, 255, 255, 0.035);
}
.rp-row-l {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  flex: 1;
}
.rp-row-k {
  font-size: 12.5px;
  color: #D2D8E8;
}
.rp-row-k-em {
  font-size: 13px;
  font-weight: 600;
  color: #F4F6FA;
}
.rp-row-d {
  font-size: 10.5px;
  color: #6F768A;
}
.rp-row-v {
  font-size: 13.5px;
  font-weight: 500;
  color: #E5E8F0;
  flex-shrink: 0;
}
.rp-row-v-em {
  font-size: 14.5px;
  font-weight: 600;
  color: #F4F6FA;
  flex-shrink: 0;
}
.rp-row-v-big {
  font-size: 16px;
  font-weight: 700;
  color: #F4F6FA;
  flex-shrink: 0;
}
.rp-inline-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 4px;
}
.rp-tags-pad {
  padding-top: 4px;
}
.rp-mini-tag {
  padding: 2px 7px;
  border-radius: 6px;
  background: rgba(255, 255, 255, 0.05);
  border: 1px solid rgba(255, 255, 255, 0.07);
  font-size: 10.5px;
  color: #B4BCCF;
}
.rp-ch-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.rp-ch-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 8px 10px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.025);
  border: 1px solid rgba(255, 255, 255, 0.05);
}
.rp-ch-l {
  display: flex;
  align-items: center;
  gap: 8px;
}
.rp-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
}
.dot-wx { background: #FF4D6D; }
.dot-ali { background: #5C9BFF; }
.dot-cash { background: #CFD6E6; }
.dot-mt { background: #9C7BFF; }
.dot-dy { background: #E06478; }
.dot-other { background: #7D8498; }
.rp-ch-name {
  font-size: 12.5px;
  color: #E5E8F0;
}
.rp-ch-pct {
  font-size: 11px;
  color: #7D8498;
}
.rp-ch-val {
  font-size: 13.5px;
  font-weight: 600;
  color: #F4F6FA;
}
.rp-sub-box {
  padding: 10px 12px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.03);
  border: 1px solid rgba(255, 255, 255, 0.07);
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.rp-sub-box-muted {
  background: rgba(196, 37, 61, 0.06);
  border-color: rgba(196, 37, 61, 0.2);
}
.rp-sub-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.rp-sub-title {
  font-size: 11.5px;
  color: #B4BCCF;
  font-weight: 500;
}
.rp-sub-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
}
.rp-sub-k {
  color: #9DA4B8;
}
.rp-sub-v {
  color: #E5E8F0;
  font-weight: 500;
}
.rp-stat-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.rp-stat-cell {
  padding: 10px 11px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.025);
  border: 1px solid rgba(255, 255, 255, 0.05);
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.rp-stat-v {
  font-size: 14px;
  font-weight: 600;
  color: #E5E8F0;
}
.rp-snap-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
.rp-snap-cell {
  padding: 12px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.03);
  border: 1px solid rgba(255, 255, 255, 0.07);
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.rp-snap-v {
  font-size: 16px;
  font-weight: 700;
  color: #E5E8F0;
}
.rp-denied {
  padding: 72px 24px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  text-align: center;
}
.rp-denied-t {
  font-size: 15px;
  font-weight: 600;
  color: #F4F6FA;
}
.rp-denied-d {
  font-size: 12px;
  color: #8E95A8;
  line-height: 1.5;
}
.rp-denied-btn {
  margin-top: 8px;
  padding: 8px 20px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.08);
  border: 1px solid rgba(255, 255, 255, 0.14);
  font-size: 12.5px;
  color: #E5E8F0;
}
.rp-err-bar {
  padding: 9px 12px;
  border-radius: 10px;
  background: rgba(196, 37, 61, 0.16);
  border: 1px solid rgba(196, 37, 61, 0.36);
  font-size: 11.5px;
  color: #F08093;
  line-height: 1.45;
}
.rp-ch-neg {
  padding: 1px 5px;
  border-radius: 4px;
  background: rgba(196, 37, 61, 0.2);
  color: #E06478;
  font-size: 10px;
}
.rp-eod-guide {
  margin-top: 24px;
  gap: 8px;
}
.rp-eod-dock {
  flex-shrink: 0;
  padding: 10px 14px calc(12px + env(safe-area-inset-bottom, 0px));
  background: #0B0B11;
  border-top: 1px solid rgba(255, 255, 255, 0.1);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.rp-eod-dock-l {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  flex: 1;
}
.rp-eod-dock-t {
  font-size: 13px;
  font-weight: 600;
  color: #F4F6FA;
}
.rp-eod-dock-s {
  font-size: 10.5px;
  color: #8E95A8;
}
.rp-eod-btn {
  padding: 10px 22px;
  border-radius: 999px;
  background: linear-gradient(180deg, #C4253D 0%, #8C1327 100%);
  border: 1px solid rgba(255, 160, 175, 0.34);
  color: #FFF5F7;
  font-size: 13px;
  font-weight: 600;
  flex-shrink: 0;
}
.rp-eod-btn-busy {
  opacity: 0.6;
}
.rp-modal-mask {
  position: fixed;
  inset: 0;
  z-index: 90;
  display: flex;
  flex-direction: column;
  justify-content: flex-end;
}
.rp-modal-bg {
  position: absolute;
  inset: 0;
  background: rgba(0, 0, 0, 0.78);
}
.rp-modal-sheet {
  position: relative;
  max-height: 82vh;
  height: 76vh;
  border-radius: 24px 24px 0 0;
  background: linear-gradient(180deg, #14141C 0%, #0A0A0F 100%);
  border-top: 1px solid rgba(255, 255, 255, 0.14);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  padding-bottom: env(safe-area-inset-bottom, 0px);
}
.rp-modal-sheet-compact {
  height: auto;
  max-height: 80vh;
}
.rp-modal-head {
  padding: 16px 16px 12px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.08);
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  flex-shrink: 0;
}
.rp-modal-head-l {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  flex: 1;
}
.rp-modal-title {
  font-size: 15px;
  font-weight: 600;
  color: #F4F6FA;
}
.rp-modal-sub {
  font-size: 11px;
  color: #8E95A8;
  line-height: 1.45;
}
.rp-modal-close {
  width: 30px;
  height: 30px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.07);
  border: 1px solid rgba(255, 255, 255, 0.12);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 12px;
  color: #CFD6E6;
  flex-shrink: 0;
}
.rp-modal-scroll {
  flex: 1;
  width: 100%;
}
.rp-blk-list {
  padding: 12px 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.rp-blk-card {
  padding: 12px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.03);
  border: 1px solid rgba(255, 255, 255, 0.09);
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.rp-blk-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.rp-blk-title-row {
  display: flex;
  align-items: center;
  gap: 7px;
  min-width: 0;
}
.rp-blk-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #E06478;
  flex-shrink: 0;
}
.rp-blk-dot-silver {
  background: #CFD6E6;
}
.rp-blk-name {
  font-size: 13px;
  font-weight: 600;
  color: #F4F6FA;
}
.rp-blk-badge {
  padding: 1px 7px;
  border-radius: 999px;
  background: rgba(196, 37, 61, 0.22);
  color: #F08093;
  font-size: 11px;
  font-weight: 600;
}
.rp-blk-badge-silver {
  background: rgba(207, 214, 230, 0.16);
  color: #E5E8F0;
}
.rp-blk-go {
  padding: 5px 12px;
  border-radius: 999px;
  background: rgba(229, 232, 240, 0.14);
  border: 1px solid rgba(229, 232, 240, 0.3);
  color: #F4F6FA;
  font-size: 11.5px;
  font-weight: 600;
  flex-shrink: 0;
}
.rp-blk-items {
  display: flex;
  flex-direction: column;
  gap: 5px;
  padding-top: 6px;
  border-top: 1px solid rgba(255, 255, 255, 0.06);
}
.rp-blk-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  font-size: 12px;
}
.rp-blk-row-tap {
  padding: 4px 0;
}
.rp-blk-act-btn {
  padding: 3px 10px;
  border-radius: 999px;
  background: rgba(196, 37, 61, 0.22);
  border: 1px solid rgba(224, 100, 120, 0.45);
  color: #FFE4E9;
  font-size: 11px;
  font-weight: 600;
  flex-shrink: 0;
}
.rp-blk-tip {
  font-size: 10.5px;
  color: #8E95A8;
  line-height: 1.4;
}
.rp-blk-row-l {
  color: #D2D8E8;
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.rp-blk-row-r {
  color: #8E95A8;
  flex-shrink: 0;
}
.rp-blk-more {
  font-size: 11px;
  color: #7D8498;
}
.rp-eod-summary {
  margin: 12px 16px 0;
  padding: 12px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.03);
  border: 1px solid rgba(255, 255, 255, 0.08);
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.rp-eod-srow {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  font-size: 12px;
}
.rp-eod-sk {
  color: #8E95A8;
}
.rp-eod-sv {
  color: #F4F6FA;
  font-weight: 500;
  text-align: right;
}
.rp-eod-ok {
  color: #E5E8F0;
  font-weight: 600;
}
.rp-eod-input-box {
  margin: 14px 16px 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.rp-eod-label {
  font-size: 12px;
  color: #CFD6E6;
  font-weight: 500;
}
.rp-eod-input {
  width: 100%;
  height: 46px;
  padding: 0 14px;
  border-radius: 12px;
  background: #07070B;
  border: 1px solid rgba(255, 255, 255, 0.14);
  font-size: 16px;
  color: #F4F6FA;
  box-sizing: border-box;
}
.rp-eod-hint {
  font-size: 11px;
  color: #7D8498;
  line-height: 1.45;
}
.rp-modal-foot {
  padding: 14px 16px 18px;
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
.rp-btn-ghost {
  flex: 1;
  padding: 11px 0;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.07);
  border: 1px solid rgba(255, 255, 255, 0.12);
  color: #D2D8E8;
  font-size: 13px;
  font-weight: 500;
  text-align: center;
}
.rp-btn-silver {
  flex: 1;
  padding: 11px 0;
  border-radius: 999px;
  background: #E5E8F0;
  color: #09090D;
  font-size: 13px;
  font-weight: 600;
  text-align: center;
}
.rp-btn-crimson {
  flex: 1.4;
  padding: 11px 0;
  border-radius: 999px;
  background: linear-gradient(180deg, #C4253D 0%, #8C1327 100%);
  border: 1px solid rgba(255, 160, 175, 0.34);
  color: #FFF5F7;
  font-size: 13px;
  font-weight: 600;
  text-align: center;
}
.rp-exp-sub {
  font-size: 10px;
  color: #7D8498;
  line-height: 1.35;
}
.rp-exp-staff-sum {
  padding: 10px 12px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.03);
  border: 1px solid rgba(255, 255, 255, 0.07);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.rp-exp-fixed {
  padding: 10px 12px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.025);
  border: 1px solid rgba(255, 255, 255, 0.07);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.rp-exp-fixed-l {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.rp-exp-fixed-edit {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}
.rp-exp-fixed-in {
  width: 82px;
  height: 32px;
  padding: 0 8px;
  border-radius: 8px;
  background: #07070B;
  border: 1px solid rgba(255, 255, 255, 0.14);
  font-size: 12.5px;
  color: #F4F6FA;
  text-align: right;
  box-sizing: border-box;
}
.rp-exp-fixed-btn {
  padding: 0 11px;
  height: 32px;
  border-radius: 8px;
  background: rgba(229, 232, 240, 0.14);
  border: 1px solid rgba(229, 232, 240, 0.28);
  color: #F4F6FA;
  font-size: 11.5px;
  font-weight: 600;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.rp-exp-note {
  font-size: 11px;
  color: #7D8498;
  padding: 2px 2px;
}
.rp-exp-empty {
  padding: 8px 0 2px;
  font-size: 11.5px;
  color: #6F768A;
}
.rp-exp-list {
  display: flex;
  flex-direction: column;
  gap: 7px;
  margin-top: 2px;
}
.rp-exp-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding-top: 7px;
  border-top: 1px solid rgba(255, 255, 255, 0.05);
}
.rp-exp-item-l {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.rp-exp-item-top {
  display: flex;
  align-items: center;
  gap: 5px;
  min-width: 0;
}
.rp-exp-cat {
  font-size: 12px;
  font-weight: 500;
  color: #E5E8F0;
  flex-shrink: 0;
}
.rp-exp-src {
  padding: 1px 5px;
  border-radius: 5px;
  background: rgba(207, 214, 230, 0.1);
  color: #9DA4B8;
  font-size: 9.5px;
  flex-shrink: 0;
}
.rp-exp-memo {
  font-size: 11.5px;
  color: #B4BCCF;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  min-width: 0;
}
.rp-exp-meta {
  font-size: 10px;
  color: #6F768A;
}
.rp-exp-amt {
  font-size: 13px;
  font-weight: 600;
  color: #F4F6FA;
  flex-shrink: 0;
}
.rp-exp-more {
  font-size: 10.5px;
  color: #7D8498;
  padding-top: 4px;
}
.rp-exp-add-btn {
  width: 100%;
  padding: 10px 0;
  border-radius: 999px;
  background: #E5E8F0;
  color: #09090D;
  font-size: 12.5px;
  font-weight: 600;
  text-align: center;
}
.rp-exp-form {
  padding: 14px 16px 4px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.rp-exp-src-row {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.rp-exp-src-pill {
  padding: 8px 0;
  border-radius: 10px;
  font-size: 12px;
  color: #9DA4B8;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.08);
  text-align: center;
}
.rp-exp-field {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.rp-exp-cats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 6px;
}
.rp-exp-cat-pill {
  padding: 7px 0;
  border-radius: 999px;
  font-size: 11.5px;
  color: #9DA4B8;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.08);
  text-align: center;
}
.rp-exp-note-in {
  width: 100%;
  height: 40px;
  padding: 0 12px;
  border-radius: 12px;
  background: #07070B;
  border: 1px solid rgba(255, 255, 255, 0.14);
  font-size: 13px;
  color: #F4F6FA;
  box-sizing: border-box;
}
</style>
