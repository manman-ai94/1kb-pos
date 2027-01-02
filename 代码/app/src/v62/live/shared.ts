// 【v62 真数据层 · 共用】真数据开关（live）、后端编号的对照（K）、几个小工具（yuan、hhmm、fail……）、回到演示数据。别的几块都从这里拿。
import { reactive } from 'vue'
import { me } from '@/utils/session'
import { onSessionCleared } from '@/utils/request'
import { state, tmp, ui, showToast, closeOverlay } from '../core'

// 6.2 接真数据的那一层。原型的界面（views、overlays）只认 core.ts 里 state 的那个形状；
// 这里把后端的真数据取回来、转成那个形状放进 state，界面一个字不用改。
// 原型里改数据的函数（logic/ 里的 confirmOpenTable、submitOrderDraft 这些）在真数据模式下不许直接改 state：
// 各函数开头一句 `if (live.on) return L.xxx(...)` 转到这里，这里调后端、调完重新取数。
//
// 三条规矩：
// 1. 钱只认后端算的。金额在 state 里照原型用"元"（后端是分，除以 100），但未结、合计、应收都直接用后端回的数
//    （放在 _unpaid、_total 上，core.ts 的 subBillUnpaid、tableTotalSpend 看到 _live 就用它们），不在前端拿明细自己加。
// 2. 后端还没有的功能（负责员工、低消、例送、熟客尾号、挂起、搭台、联台、锁台、签单……）在真数据模式下点了只提示"后端还在做"，
//    不在本地假装做成了。做好一件，从 NOT_YET 里拿掉一件。
// 3. 写操作带操作编号（ridKeeper），做成或者后端说"编号重复了"才换；做完一律重新取数，不自己改 state 里的钱。

export const live = reactive({ on: false, ready: false, busy: false, who: '' })
// 现在登录的是谁（哪家店的哪个人）。换了账号，真数据要整个重新来过
export const whoNow = () => `${me.shopId}:${me.userId}`

// 后端的编号不放进界面用的字段里（界面上桌号就是 id），另记在这里
// ordersByNo：一张桌上占着桌的单（搭台时不止一张），顺序跟这张桌的 subBills 一样
export const K = { tableByNo: {} as Record<string, any>, ordersByNo: {} as Record<string, any[]>, reserveByNo: {} as Record<string, any>, prefByTail: {} as Record<string, { name: string; pref: string }>, productById: {} as Record<number, any>, staffByName: {} as Record<string, number>, soldByPid: {} as Record<number, number> }
export function resetK() {
  K.tableByNo = {}
  K.ordersByNo = {}
  K.reserveByNo = {}
  K.prefByTail = {}
  K.productById = {}
  K.staffByName = {}
  K.soldByPid = {}
}
// 这张桌现在说的是哪张单：正开着的那张桌看选中的子单，别的桌看第一张
export const ord = (tid: string) => { const l = K.ordersByNo[tid] || []; return (tid === state.activeTableId ? l[state.activeSubBillIdx] : null) || l[0] }
export const yuan = (fen: number | null | undefined) => Math.round(fen || 0) / 100
// 今天的只写几点几分，不是今天的前面带几月几号
export const hhmmOn = (ms: number) => { const d = new Date(ms), n = new Date(); const t = String(d.getHours()).padStart(2, '0') + ':' + String(d.getMinutes()).padStart(2, '0'); return d.toDateString() === n.toDateString() ? t : `${d.getMonth() + 1}/${d.getDate()} ${t}` }
export const hhmm = (ms: number) => { const d = new Date(ms); return String(d.getHours()).padStart(2, '0') + ':' + String(d.getMinutes()).padStart(2, '0') }
export const errText = (e: any) => (e && (e.msg || e.message)) || '没做成，再试一次'
export const fail = (e: any) => { showToast(errText(e), true) }
export const notYet = (what: string) => showToast(`${what}：后端还在做`, true)

// 下面几样是各块都要用的小常量、小工具（收款方式的编号和叫法、元转分、几月几号几点、支出种类的叫法）
export const METHOD = { wx: 1, ali: 2, cash: 3, custom: 90 } as Record<string, number>
export const fen = (y: number) => Math.round(y * 100)
export const LABEL: Record<number, string> = { 1: '微信支付', 2: '支付宝', 3: '现金', 4: '团购券', 5: '会员卡', 90: '自定义支付' }
export const md = (ms: number) => { const d = new Date(ms); return String(d.getMonth() + 1).padStart(2, '0') + '-' + String(d.getDate()).padStart(2, '0') + ' ' + hhmm(ms) }
export const EXPENSE_NAME: Record<string, string> = { stock: '进货', fresh: '冰块水果', repair: '维修', other: '其他', rent: '房租', salary: '工资', utility: '水电', fixedOther: '其他固定', fee: '手续费' }
export const hm = (ms: number) => hhmm(ms)

import { resetColdStartLock } from '@/utils/devicePrefs'
// 原型的演示数据，模块刚装进来时照一份：对照页（pages/demo62）要用它，从真数据页回到对照页时放回去
export const DEMO = JSON.stringify(state)
const purgeBossHooks: Array<() => void> = []
export function onPurgeBossSensitive(fn: () => void) {
  if (!purgeBossHooks.includes(fn)) purgeBossHooks.push(fn)
}
export function purgeBossSensitiveCache() {
  if (!live.on) return
  const s = state as any
  s.role = 'staff'
  if (s.tab === 'dashboard') s.tab = 'tables'
  s.dashboardData = { today: {}, week: {}, month: {}, yesterday: {}, lastweek: {}, lastmonth: {}, custom: {} }
  s.dashboardCards = null
  s.creditTabs = []
  s.auditLogs = []
  s.boardExtra = null
  s.teamPerf = []
  s.teamRank = null
  s.expenses = []
  s.commissions = []
  s.creditRepayOpt = null
  s.creditRepayCh = ''
  s.leakBrief = null
  const ov: any = (ui as any).overlay
  if (ov && ov.name === 'LeakCheckSheet') closeOverlay()
  purgeBossHooks.forEach((fn) => { try { fn() } catch (_) {} })
}
const leaveHooks: Array<() => void> = []
export function onLeaveLive(fn: () => void) {
  if (!leaveHooks.includes(fn)) leaveHooks.push(fn)
}
export const quickCheckoutHooks: { getOrderId?: () => number; reset?: () => void } = {}

export function leaveLive() {
  resetColdStartLock()
  leaveHooks.forEach((fn) => { try { fn() } catch (_) {} })
  ;(tmp as any).returnToPendingCash = null
  ;(tmp as any).returnToWorkClearBoard = null
  ;(tmp as any).returnToOrders = null
  ;(tmp as any).activeLockerCard = null
  ;(tmp as any).blindCashInput = ''
  ;(tmp as any).pendingCashCall = null
  ;(tmp as any).pendingMixedScan = null
  ;(tmp as any).pendingSplitQr = null
  ;(tmp as any).splitTenderVal = ''
  ;(tmp as any).qrChannel = ''
  ;(tmp as any).qrKey = ''
  ;(tmp as any).nlPhone = ''
  ;(tmp as any).nlGuest = ''
  ;(tmp as any).nlItems = []
  ;(tmp as any).nlWine = ''
  ;(tmp as any)._lastVerifyPhone = null
  ;(state as any).clearBoardClearable = null
  ;(state as any).creditRepayOpt = null
  ;(state as any).creditRepayCh = ''
  if (!live.on) return
  live.on = false
  live.ready = false
  resetK()
  const o = JSON.parse(DEMO)
  Object.keys(state).forEach((k) => { if (!(k in o)) delete (state as any)[k] })
  Object.assign(state, o)
  closeOverlay()
}
onSessionCleared(leaveLive)
