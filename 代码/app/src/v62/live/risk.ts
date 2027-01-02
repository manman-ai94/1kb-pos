// 【v62 真数据层 · 漏水体检】0.6.8 老板端「更多 → 老板经营账本 → 漏水体检」：取后端的经营简报（/bar/ai/brief），
// 把六样漏水、四样待办各摆成界面上的一行。只读，不改任何数据；只用共用那一块（shared），别的块不用它。
// 规矩：
// 1. 数都是后端算好的，这里只做"分换成元、拼成一句短话"，不自己加总、不自己估。
// 2. 后端回 null 的那一样照实写"算不出"（带上后端给的原因），不写 0。
// 3. 哪一行"要看"只照下面这六条定，不另设阈值：
//    退单笔数 > 0；免低消桌数 > 0；赠酒占比不是空且 ≥ 0.8；改收款方式次数 > 0；挂起超 20 分钟条数 > 0；空坐桌数 > 0。
import { reactive } from 'vue'
import { view } from '@/utils/session'
import { getLeakBrief } from '@/api/bar'
import type { LeakBrief, LeakTodos } from '@/api/bar'
import { state as coreState, fmt } from '../core'
import { fail, live, onLeaveLive, onPurgeBossSensitive, yuan } from './shared'

/** 简报存在 state.leakBrief 上（没取到、取失败是 null）。core.ts 的 state 没写这一栏的类型，这里单给它一个 */
interface RiskState { leakBrief: LeakBrief | null }
const S = coreState as unknown as RiskState

/** 取数的情况：busy 正在取；failed 上一次没取到（弹层上出"重试"） */
export const leakLoad = reactive({ busy: false, failed: false })
// 这份简报是谁（哪家店的哪个人）取的：换了账号以后，上一个人的简报不能再拿出来看
let briefWho = ''
// 连着取了几次：只认最后一次回来的
let seq = 0

/** Helium P1-2：公用平板锁屏/切人/退登时立即递增 seq 并清空简报缓存，彻底阻断在途回包回填 */
export function resetLeakBriefState() {
  seq++
  briefWho = ''
  S.leakBrief = null
  leakLoad.busy = false
  leakLoad.failed = false
}
onPurgeBossSensitive(resetLeakBriefState)
onLeaveLive(resetLeakBriefState)

/** 现在能看的简报：公用平板未解锁、没取到、或者是上一个账号取的，都回 null */
export function leakBriefNow(): LeakBrief | null {
  const b = S.leakBrief
  return live.on && view.ownOrPhone && b && briefWho === live.who ? b : null
}

/** 取一次经营简报放到 state.leakBrief。取不到：提示后端说的原因，并把这一栏清空 */
export async function loadLeakBrief(): Promise<LeakBrief | null> {
  if (!live.on || !view.ownOrPhone) {
    resetLeakBriefState()
    return null
  }
  const mine = ++seq
  const who = live.who
  leakLoad.busy = true
  try {
    const b = await getLeakBrief()
    // 回来的时候已经又取了一次、换了人、或公用平板已切回锁屏态：这一份不要
    if (mine !== seq || who !== live.who || !live.on || !view.ownOrPhone) return leakBriefNow()
    if (!b || !b.leaks) throw new Error('体检的数没取到，再试一次')
    const noTodos: LeakTodos = { wineWake: null, creditUnpaid: null, unpaidTables: null, shiftsToVerify: null }
    briefWho = who
    S.leakBrief = { ...b, todos: b.todos || noTodos, conclusions: b.conclusions || [] }
    leakLoad.failed = false
    return S.leakBrief
  } catch (e) {
    if (mine === seq && view.ownOrPhone) {
      S.leakBrief = null
      leakLoad.failed = true
      fail(e)
    }
    return null
  } finally {
    if (mine === seq) leakLoad.busy = false
  }
}

// ---------- 摆成界面上的行 ----------
/** 看今日的数，还是本班的数 */
export type LeakRange = 'day' | 'shift'
export type LeakKey = 'voids' | 'waived' | 'gifts' | 'paychange' | 'held' | 'idle'
export interface LeakLine { key: string; text: string }
/** 一样漏水在界面上的一行 */
export interface LeakRow {
  key: LeakKey
  name: string
  /** 关键数（笔数、金额）。算不出时是空字 */
  value: string
  /** 关键数下面的一行小字，可空 */
  sub: string
  /** 算不出的原因（灰字），可空 */
  na: string
  /** 要看（标红） */
  bad: boolean
  /** 点开看的明细，可空 */
  details: LeakLine[]
}

/** 后端给的数：是数就用，不是（空、认不出）就当没有 */
const numOf = (v: unknown): number | null => {
  if (v === null || v === undefined || v === '') return null
  const x = Number(v)
  return isNaN(x) ? null : x
}
const n0 = (v: unknown): number => { const x = numOf(v); return x === null ? 0 : x }
/** 分 → "¥12" 这样的写法 */
const money = (fenAmount: unknown): string => fmt(yuan(n0(fenAmount)))
/** "算不出"那一行字：后端的原因里自己带了"算不出"就原样用，不重复写 */
const naText = (reason: unknown): string => {
  const r = reason ? String(reason) : ''
  if (!r) return '算不出'
  return r.indexOf('算不出') >= 0 ? r : '算不出：' + r
}
const NO_SHIFT = '没有开着的班'
const blank = (key: LeakKey, name: string): LeakRow => ({ key, name, value: '', sub: '', na: '', bad: false, details: [] })

/** 六样漏水各一行。range 是 shift 时用各项里本班的数（挂起、空坐是"现在"的数，不分今日本班） */
export function leakRows(b: LeakBrief | null, range: LeakRange): LeakRow[] {
  if (!b || !b.leaks) return []
  const shift = range === 'shift'
  const rows: LeakRow[] = []

  // 1) 退单：几笔、几份、多少钱；整单作废的另写一行小字
  const r1 = blank('voids', '退单')
  const v = b.leaks.voids
  const vn = v ? (shift ? v.shift : v) : null
  if (!v) r1.na = naText('')
  else if (!vn) r1.na = naText(NO_SHIFT)
  else {
    r1.value = n0(vn.count) + ' 笔 · ' + n0(vn.quantity) + ' 份 · ' + money(vn.amount)
    if (n0(vn.canceledOrders) > 0) r1.sub = '整单作废 ' + n0(vn.canceledOrders) + ' 张'
    r1.bad = n0(vn.count) > 0
  }
  rows.push(r1)

  // 2) 免低消：几桌、免了多少；点开看是哪几桌
  const r2 = blank('waived', '免低消')
  const w = b.leaks.waivedMinSpend
  const wn = w ? (shift ? w.shift : w) : null
  if (!w) r2.na = naText('')
  else if (!wn) r2.na = naText(NO_SHIFT)
  else {
    r2.value = n0(wn.count) + ' 桌 · 免 ' + money(wn.amount)
    r2.bad = n0(wn.count) > 0
    const list = wn.tables || []
    r2.details = list.map((t, i) => ({ key: 'w' + i, text: t.tableNo + ' · 低消 ' + money(t.minSpend) + ' · 已消费 ' + money(t.spend) + ' · 免 ' + money(t.amount) }))
    if (n0(wn.count) > list.length && list.length) r2.details.push({ key: 'w-more', text: '另有 ' + (n0(wn.count) - list.length) + ' 桌未列' })
  }
  rows.push(r2)

  // 3) 赠酒：已赠 / 每班上限加起来、占比。没人设上限时占比算不出，照实写
  const r3 = blank('gifts', '赠酒')
  const g = b.leaks.gifts
  if (!g) r3.na = naText('')
  else if (shift && !g.shift) r3.na = naText(NO_SHIFT)
  else {
    const used = shift && g.shift ? g.shift.usedAmount : g.usedAmount
    const ratio = numOf(shift && g.shift ? g.shift.ratio : g.ratio)
    const cap = numOf(g.capAmount)
    if (ratio === null) {
      r3.value = '已赠 ' + money(used)
      r3.na = naText(g.reason)
    } else {
      r3.value = '已赠 ' + money(used) + (cap === null ? '' : ' / 上限 ' + money(cap)) + ' · ' + Math.round(ratio * 100) + '%'
      r3.bad = ratio >= 0.8
    }
    if (n0(g.uncappedStaff) > 0) r3.sub = '另有 ' + n0(g.uncappedStaff) + ' 人不限额'
  }
  rows.push(r3)

  // 4) 改收款方式：几次、涉及多少钱（本班后端只给次数）
  const r4 = blank('paychange', '改收款方式')
  const p = b.leaks.payMethodChanges
  if (!p) r4.na = naText('')
  else if (shift && !p.shift) r4.na = naText(NO_SHIFT)
  else {
    const cnt = shift && p.shift ? n0(p.shift.count) : n0(p.count)
    r4.value = shift ? cnt + ' 次' : cnt + ' 次 · ' + money(p.amount)
    r4.bad = cnt > 0
  }
  rows.push(r4)

  // 5) 挂起超 20 分钟还没叫起的酒：点开看是哪桌哪样
  const r5 = blank('held', '挂起超 20 分钟')
  const h = b.leaks.heldOver20m
  if (!h) r5.na = naText('')
  else {
    const items = h.items || []
    r5.value = n0(h.count) + ' 条'
    r5.bad = n0(h.count) > 0
    r5.details = items.map((x, i) => ({ key: 'h' + i, text: x.tableNo + ' · ' + x.name + ' ×' + n0(x.quantity) + ' · 已挂 ' + n0(x.minutes) + ' 分钟' }))
    if (n0(h.count) > items.length && items.length) r5.details.push({ key: 'h-more', text: '另有 ' + (n0(h.count) - items.length) + ' 条未列' })
  }
  rows.push(r5)

  // 6) 空坐：开台很久、一样没点的桌
  const r6 = blank('idle', '空坐桌')
  const idle = b.leaks.idleTables
  if (!idle) r6.na = naText('')
  else {
    r6.value = idle.length + ' 桌'
    r6.bad = idle.length > 0
    r6.details = idle.map((x, i) => ({ key: 'i' + i, text: x.tableNo + ' · 已坐 ' + n0(x.minutes) + ' 分钟 · 未点单' }))
  }
  rows.push(r6)
  return rows
}

/** 今日有几样要看（更多页入口上的小结用）。还没取到数回 null：入口上先不写数 */
export function leakBadCount(b: LeakBrief | null): number | null {
  if (!b || !b.leaks) return null
  return leakRows(b, 'day').filter((r) => r.bad).length
}

// ---------- 四样待办 ----------
export type LeakTodoKey = 'wine' | 'credit' | 'unpaid' | 'verify'
export interface LeakTodoRow {
  key: LeakTodoKey
  name: string
  value: string
  sub: string
  /** 没开通、算不出的原因（灰字），可空 */
  na: string
}
export function leakTodoRows(b: LeakBrief | null): LeakTodoRow[] {
  if (!b) return []
  const t = b.todos
  const row = (key: LeakTodoKey, name: string): LeakTodoRow => ({ key, name, value: '', sub: '', na: '' })

  // 存酒待唤醒：还没联系过的客人、他们名下临期和过期的酒。没开通存酒模块时后端回空
  const a = row('wine', '存酒待唤醒')
  const w = t ? t.wineWake : null
  if (!w) a.na = naText('')
  else if (numOf(w.customers) === null) {
    const why = w.reason ? String(w.reason) : ''
    a.na = !why || why.indexOf('没开通') >= 0 ? '未开通' : naText(why)
  } else {
    a.value = n0(w.customers) + ' 位 · ' + n0(w.bottles) + ' 瓶'
    if (n0(w.expiredCustomers) > 0) a.sub = '已过期 ' + n0(w.expiredCustomers) + ' 位'
  }

  // 签单未回
  const c = row('credit', '签单未回')
  const cu = t ? t.creditUnpaid : null
  if (!cu) c.na = naText('')
  else c.value = n0(cu.count) + ' 笔 · ' + money(cu.amount)

  // 在座待收：没结的单、还差多少；其中几桌在等吧台收现金
  const u = row('unpaid', '在座待收')
  const ut = t ? t.unpaidTables : null
  if (!ut) u.na = naText('')
  else {
    u.value = n0(ut.count) + ' 单 · ' + money(ut.amount)
    if (n0(ut.cashCalls) > 0) u.sub = n0(ut.cashCalls) + ' 桌等吧台收现'
  }

  // 交班待验收
  const s = row('verify', '交班待验收')
  const sv = t ? t.shiftsToVerify : null
  if (!sv) s.na = naText('')
  else s.value = n0(sv.count) + ' 张'

  return [a, c, u, s]
}
