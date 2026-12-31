// @ts-nocheck
// 6.3 老板看板的逻辑：照母本（界面稿/6.3-全端升级方案/1kb_v63_studio.html）原样搬的。函数名、函数体跟母本一样，
// 只做搬运规矩里列的替换（renderApp 去掉、拼 HTML 的换成 openOverlay、读写页面元素的换成读写 state/tmp）。
// 母本里拼 HTML 的几段在 views/BossDashboard.vue、overlays/V63ReconModal.vue、V63TeamModal.vue、
// LockerExpiringModal.vue、LockerGuestDetailSheet.vue、RenewLockerModal.vue；画脉搏图的在 PulseChart.vue。
//
// 跟母本不一样的只有三处，都写在 6.3-看板数据约定.md 里：
//   1. 存酒到期唤醒读的是 state.wakeLockers（母本读 state.lockers）：6.2 的酒柜页、客人端还在用老的 state.lockers，今晚不动它们
//   2. 真数据下（live.on）每个会改数据的动作先交给 live.ts 里的同名函数；live.ts 还没有这个函数时只提示"后端还在做"，不假做
//   3. 字段缺着（真数据还没填）时一律给默认值，页面不报错
import * as L from '../live'
import { live } from '../live'
import { state, tmp, fmt, showToast, openOverlay, closeOverlay, adjustRevenue, uid, ui } from '../core'

// 真数据下把动作交给 live.ts：有这个函数就调，没有就老实说还没接（不假做）
// （按名字去找，不直接写 L.xxx：那个函数还不存在的时候打包不会报"没有这个导出"）
function liveFn(name) {
  const f = L[name]
  return typeof f === 'function' ? f : null
}
function viaLive(name, what, ...args) {
  const f = liveFn(name)
  if (f) return f(...args)
  showToast(`${what}：后端还在做`, true)
}

// ==================== 四档时间段 ====================
export const V63_RANGES = [{ id: 'today', l: '今日' }, { id: 'yesterday', l: '昨日' }, { id: 'week', l: '本周' }, { id: 'month', l: '本月' }]
const V63_LABEL = { today: '今日', yesterday: '昨日', week: '本周', month: '本月' }
const V63_EMPTY = { rev: 0, orders: 0, wxRev: 0, aliRev: 0, cashRev: 0, groupRev: 0, points: [] }

/** 现在看的这一档的数。字段缺着的给默认值（真数据还没填齐的时候页面不能报错） */
export function v63Data(range = state.bossRange) {
  const d = (state.dashboardData && state.dashboardData[range]) || V63_EMPTY
  return d
}
export function v63Label(d, range = state.bossRange) {
  return (d && d.label) || V63_LABEL[range] || ''
}
/** 母本的 state.bossRange='x';renderApp()。真数据下照旧走 live.ts 的 setBossRange（它去后端取那一段的数） */
export function selectV63Range(id) {
  tmp.pulseScrub = null
  if (live.on) return L.setBossRange(id)
  state.bossRange = id
}

// ==================== 5. Boss Dashboard 6.3 ====================
export function v63ActiveBaseline(d) {
  if (!d || !d.baselines) return null
  if (state.bossRange === 'today') return d.baselines[state.bossBaselineKey] || d.baselines.lastWeekDay || null
  return d.baselines.default || null
}

export function selectV63Baseline(key) {
  if (state.bossRange !== 'today' || state.bossBaselineKey === key) return
  state.bossBaselineKey = key
  const b = v63ActiveBaseline(state.dashboardData.today)
  if (b) showToast(`对比虚线已切换为：${b.tag}`)
}

/** 母本 v63UpdatePulseReadout()：手指按在曲线上时右上角那行字、右下角那行字。母本是直接改页面元素，这里算出来交给页面 */
export function v63PulseReadout(scrubRatio) {
  const d = v63Data()
  const base = v63ActiveBaseline(d)
  const baseShort = base ? base.short : ''
  // 口径要写对：今日、昨日的点是到那一刻为止累计收了多少；本周的点是每一天各收多少，本月的点是每一周各收多少（不是累计）
  const unit = state.bossRange === 'week' ? '单日实收' : state.bossRange === 'month' ? '单周实收' : ''
  const idleHint = base ? `虚线：${baseShort}${state.bossRange === 'today' ? '同刻实收' : unit ? ' · ' + unit : ''}` : ''
  const pts = d.points || [], bVals = base && base.points ? base.points : []
  if (scrubRatio === null || scrubRatio === undefined || !pts.length) {
    return { text: '按住曲线滑动查实时', idle: true, down: false, hint: idleHint }
  }
  // 0.9.4 #5 今日 7 刻度里还没到的点（future）不给读数：手指划进未来那一段，停在最后一个已过的刻度上
  let lastReal = pts.length - 1
  while (lastReal > 0 && pts[lastReal] && pts[lastReal].future) lastReal--
  const fIdx = Math.max(0, Math.min(lastReal, scrubRatio * (pts.length - 1)))
  const i0 = Math.floor(fIdx), i1 = Math.min(lastReal, i0 + 1), frac = fIdx - i0
  const rev = Math.round(pts[i0].rev + (pts[i1].rev - pts[i0].rev) * frac)
  const bRev = bVals.length === pts.length ? Math.round(bVals[i0] + (bVals[i1] - bVals[i0]) * frac) : null
  let label = pts[Math.round(fIdx)].t
  // 母本的演示：今日五个点是 20:00 到 23:18，按住的位置换算成几点几分。真数据的点不一定是这个时段，写最近那个点的时刻
  if (!live.on && state.bossRange === 'today' && pts.length === 5) {
    const m = Math.round(20 * 60 + scrubRatio * (3 * 60 + 18))
    label = scrubRatio > 0.97 ? '现在' : `${String(Math.floor(m / 60)).padStart(2, '0')}:${String(m % 60).padStart(2, '0')}`
  }
  if (bRev !== null && bRev > 0) {
    const diff = rev - bRev, pct = Math.round((diff / bRev) * 100), sign = diff >= 0 ? '+' : '−'
    return {
      text: `${label} ${fmt(rev)}（较${baseShort} ${sign}${fmt(Math.abs(diff))} · ${sign}${Math.abs(pct)}%）`,
      idle: false, down: diff < 0,
      hint: `${baseShort}${state.bossRange === 'week' ? '当天' : state.bossRange === 'month' ? '当周' : '此时'} ${fmt(bRev)}`
    }
  }
  return { text: `${label} ${unit || '实收'} ${fmt(rev)}`, idle: false, down: false, hint: idleHint }
}

/** 母本外壳上的"模拟实时进单"按钮（不在手机框里，对照页用 __v62.simulateV63LiveOrder() 调）：脉搏图终点弹一下、冒一个 +¥188 */
export function simulateV63LiveOrder() {
  if (live.on) return
  if (state.role !== 'boss' || state.tab !== 'dashboard') {
    state.role = 'boss'; state.tab = 'dashboard'; state.subScreen = null
  }
  state.bossRange = 'today'
  adjustRevenue('wx', 188, 1)
  v63Surge('+¥188')
  showToast('A3 客人微信扫码已付 +¥188 · 看板实收/脉搏/营销业绩已实时联动')
}
/** 让脉搏图的终点弹一下、冒出一个小标（真数据下 live.ts 收到新的到账时也可以调：v63Surge('+¥188')） */
export function v63Surge(text) {
  tmp.pulseSurge = { n: ((tmp.pulseSurge && tmp.pulseSurge.n) || 0) + 1, text: text || '' }
}

// 0.9.3 #10 看板渠道卡右下角"未结 ¥xxx ›"：切到桌台页，区域放"全部"、状态放"后结"，直接看所有后结未付的桌
export function jumpToPostpayTables() {
  state.tab = 'tables'
  state.subScreen = null
  closeOverlay()
  state.areaFilter = '全部'
  state.statusFilter = 'postpay'
}

// 0.9.3 #15 & 1.5.1 实收脉搏上的时段文案：今日写今日营业时段，昨日/本周/本月带出对应日期区间，四栏结构统一
export function v63PeriodText(d) {
  if (state.bossRange === 'today') {
    if (d && d.bizPeriodLabel) return '今日营业 ' + d.bizPeriodLabel
    // 后端营业日按早上 06:00 换日（BarBizDayService.CUT_HOUR）
    return '今日营业 ' + (d && d.bizMd ? d.bizMd + ' ' : '') + '06:00–次日06:00'
  }
  const lbl = v63Label(d)
  if (d && d.bizPeriodLabel) {
    const p = String(d.bizPeriodLabel).trim()
    const shortP = state.bossRange === 'yesterday' ? p.split(' ')[0] : p.replace(/\s*\d{2}:\d{2}–次日\d{2}:\d{2}$/, '')
    return shortP ? `${lbl} ${shortP}` : lbl
  }
  return lbl
}

/** 1.5.1 对比胶囊基准汇总：单日走势取最后一个非未来点；周/月走势只加总已过（非未来）周期，防止周一 1 天去比上周 7 天 */
export function v63BaselineCompareTotal(pts, bVals, isDayRange) {
  if (!Array.isArray(bVals) || !bVals.length) return 0
  const pList = Array.isArray(pts) ? pts : []
  let lastReal = pList.length ? pList.length - 1 : bVals.length - 1
  while (lastReal > 0 && pList[lastReal] && pList[lastReal].future) lastReal--
  const endIdx = Math.min(lastReal, bVals.length - 1)
  if (isDayRange) return Number(bVals[endIdx] || 0)
  let sum = 0
  for (let i = 0; i <= endIdx; i++) sum += Number(bVals[i] || 0)
  return sum
}

export function openV63ReconModal() {
  openOverlay('V63ReconModal', {})
}

// ==================== 0.6.4 销售业绩排行（母本 v63CalcStaffPerf / v63ComputeTeam / toggleV63RankStaff / selectV63RankSeat）====================
// 口径：酒水实收 + 会员卡充值本金算业绩；会员卡扣卡消费不算（充卡时已经算过）。
// 一个人的 bills 是按桌号分的明细：kind 是 order（消费，可含本桌充卡）、topup（没有对应消费单的充卡）、member_spend（扣卡消费，不计）
export function v63CalcStaffPerf(p) {
  const bills = p.bills
  if (!bills || !bills.length) {
    // 真数据：后端算好的数原样用，不估；演示数据里没带明细的照母本估一个折前
    const salesAmt = p.salesAmt != null ? p.salesAmt : live.on ? (p.amt || 0) : Math.round((p.amt || 0) * 1.08)
    return { ...p, amt: p.amt || 0, salesAmt, topupAmt: p.topupAmt || 0, cardSpendExcluded: 0, orders: p.orders || 0 }
  }
  if (live.on) return { ...p, cardSpendExcluded: 0 } // 真数据：合计是后端算的，不在前端拿明细再加一遍
  let amt = 0, salesAmt = 0, topupAmt = 0, cardSpendExcluded = 0, orders = 0
  bills.forEach(b => {
    if (b.kind === 'member_spend') {
      cardSpendExcluded += (b.cardPaid || 0)
      return // 会员卡消费不算业绩
    }
    if (b.kind === 'topup') {
      amt += (b.amt || 0)
      salesAmt += (b.amt || 0)
      topupAmt += (b.amt || 0)
      orders += 1
      return
    }
    amt += (b.amt || 0)
    salesAmt += (b.salesAmt || b.amt || 0)
    topupAmt += (b.topupAmt || 0)
    orders += 1
  })
  return { ...p, amt, salesAmt, topupAmt, cardSpendExcluded, orders }
}

/** 排行的名单，业绩高的在前。真数据下用后端排行接口取回来的那一份（state.teamRank，带每桌明细）；还没取到时先用看板上的前几名顶着 */
export function v63ComputeTeam(d = v63Data()) {
  const rank = live.on && state.teamRank && state.teamRank.key === state.bossRange ? state.teamRank : null
  const list = rank ? rank.staff : v63Team(d)
  // 0.9.4 #4 & 1.4.0 #6b：真实员工按有效业绩排（同额按充值业绩），「自来客」(uid===0) 独立排末尾不占真实员工排名位
  const key = (x) => (rank && x.effAmt != null ? x.effAmt : x.amt) || 0
  return (list || []).map(v63CalcStaffPerf).sort((a, b) => {
    const aWalk = a && Number(a.uid) === 0 ? 1 : 0
    const bWalk = b && Number(b.uid) === 0 ? 1 : 0
    if (aWalk !== bWalk) return aWalk - bWalk
    return (key(b) - key(a)) || ((b.topupAmt || 0) - (a.topupAmt || 0))
  })
}

/** 这一段一共订了几桌、每个人订了几桌。真数据是后端排行接口给的；演示数据照母本数今晚的预订 */
export function v63BookedTotal() {
  if (live.on) return state.teamRank && state.teamRank.key === state.bossRange ? state.teamRank.bookedTables || 0 : 0
  return (state.reservations || []).filter(r => !r.dateLabel || r.dateLabel === '今晚').length
}
export function v63BookedOf(p) {
  if (live.on) return p.books || 0
  return (state.reservations || []).filter(r => (!r.dateLabel || r.dateLabel === '今晚') && r.staff === p.name).length
}

/** 提成的写法：整数不带小数，有零头留一位 */
export function fmtComm(v) {
  const n = Number(v || 0)
  if (!n) return '¥0'
  const a = Math.abs(n)
  // 负数（撤回充卡扣回去的提成）：减号放在 ¥ 前面
  return (n < 0 ? '−' : '') + '¥' + (Number.isInteger(a) ? a : a.toFixed(1))
}

/** 排行里认一个人用什么：真数据用后端给的员工编号（同一家店可能有重名的），演示数据用名字 */
export function v63StaffKey(p) {
  return p && p.uid != null ? 'u' + p.uid : p ? p.name : ''
}
/** 这一段的两个合计：真数据读后端算好的，演示数据照母本把每个人的加起来 */
export function v63TeamTotals(list) {
  const rank = live.on && state.teamRank && state.teamRank.key === state.bossRange ? state.teamRank : null
  // 0.9.4 #4 多两个合计：有效业绩 eff、销售金额 orderSales（计提 + 不计提，不含充值）。真数据读后端的，老后端没给退回 amt / sales
  if (rank && rank.totalAmt != null) {
    return { amt: rank.totalAmt, sales: rank.totalSales,
      eff: rank.totalEff != null ? rank.totalEff : rank.totalAmt, orderSales: rank.totalOrderSales != null ? rank.totalOrderSales : rank.totalSales }
  }
  const amt = list.reduce((s, p) => s + p.amt, 0), sales = list.reduce((s, p) => s + p.salesAmt, 0)
  return { amt, sales, eff: amt, orderSales: sales }
}

// 排行弹层里展开的是谁、每个人停在哪个桌号上（母本的 v63RankUi）
export function v63RankUi() {
  if (!tmp.rankUi) tmp.rankUi = { expandedStaff: null, activeBillIdx: {} }
  return tmp.rankUi
}
// name：认人的那个键（v63StaffKey），不一定是名字
export function toggleV63RankStaff(name) {
  const ui2 = v63RankUi()
  ui2.expandedStaff = ui2.expandedStaff === name ? null : name
  if (ui2.expandedStaff && ui2.activeBillIdx[name] == null) ui2.activeBillIdx[name] = 0
}
export function selectV63RankSeat(name, idx) {
  v63RankUi().activeBillIdx[name] = idx
}

export function openV63TeamModal() {
  v63RankUi().expandedStaff = null
  // 真数据：打开时向后端取这一段的排行和每桌明细（live.ts 的 loadTeamRank）
  const load = live.on ? liveFn('loadTeamRank') : null
  if (load) { try { const r = load(); if (r && r.catch) r.catch(() => {}) } catch (e) {} }
  openOverlay('V63TeamModal', {})
}

/** 营销业绩的名单。母本是 d.team（name、short、amt、orders）；真数据还没填 team 时拿老的 teamPerf 顶一下（只有名字和金额） */
export function v63Team(d = v63Data()) {
  if (d && Array.isArray(d.team)) return d.team
  if (!live.on) return []
  const old = state.bossRange !== 'today' && state.boardExtra && state.boardExtra.key === state.bossRange ? state.boardExtra.team : state.teamPerf
  return (old || []).filter(p => !p.off).map(p => ({
    name: p.name, short: String(p.name || '').slice(-1),
    amt: Number(String(p.text || '').replace(/[^\d.]/g, '')) || 0, orders: p.orders || 0
  }))
}

// ==================== SevenRooms x Linear Locker Wake-Up Queue ====================
export function fmtPhone(p) {
  const s = String(p || '').replace(/\D/g, '')
  if (s.length === 11) return `${s.slice(0, 3)} ${s.slice(3, 7)} ${s.slice(7)}`
  return s || '未留手机号'
}

// 算不算"已过期"。母本（演示数据）是剩 0 天及以下都算；真数据跟后端一个口径：今天到期的客人今天还能取酒，不算过期，
// 归在"3 天内"、写"今日到期"；过了今天才算过期（Gemini 0.6.0 验收定的）
export function wakeExpired(days) {
  return live.on ? days < 0 : days <= 0
}
/** 还剩几天的写法：过期 N 天 / 今日到期 / 剩 N 天。sp 是数字前后要不要空一格（列表里空、瓶子小标里不空） */
export function wakeDaysText(days, sp = '') {
  if (wakeExpired(days)) return `过期${sp}${Math.abs(days)}天`
  if (live.on && days === 0) return '今日到期'
  return `剩${sp}${days}天`
}

export function callGuestPhone(phone, guest) {
  const clean = String(phone || '').replace(/\D/g, '')
  if (!clean) { showToast('该客人暂未留存手机号', true); return }
  // #ifdef H5
  // 网页版的对照页（演示数据，号码是编的）：照母本只出提示，不真拨
  if (!live.on) { showToast(`已唤起系统拨号：${fmtPhone(clean)}（${guest} · 小程序走 uni.makePhoneCall 直拨）`); return }
  // #endif
  uni.makePhoneCall({ phoneNumber: clean, fail: () => {} })
  // 真数据：打过电话也算联系过一次（后端记一条，3 天之内这位客人归到"已唤醒"，不重复打扰）
  const mark = live.on ? liveFn('markGuestWake') : null
  const g = mark ? groupExpiringLockerGuests().find(x => String(x.phone || '').replace(/\D/g, '') === clean) : null
  if (g) mark(g.tail, 'call')
}

export function groupExpiringLockerGuests() {
  const map = {}
  ;(state.wakeLockers || []).filter(l => l.occupied && l.expireDays <= 7).forEach(l => {
    if (!map[l.tail]) {
      map[l.tail] = {
        tail: l.tail, phone: l.phone || '', guest: l.guest, short: String(l.guest || '').slice(0, 1),
        // 负责的人、上次消费：演示数据照母本给默认的；真数据没有来源就空着，不编（面板上没有就不显示）
        staff: l.staff || (live.on ? '' : '阿杰'), lastSpend: l.lastSpend || (live.on ? 0 : 1000), pref: l.pref || '',
        bottles: [], minDays: l.expireDays, extended: false
      }
    }
    map[l.tail].bottles.push(l)
    map[l.tail].minDays = Math.min(map[l.tail].minDays, l.expireDays)
  })
  return Object.values(map).sort((a, b) => a.minDays - b.minDays)
}

/** 唤醒面板四个分段各是哪些客人（母本 openLockerExpiringModal、batchSmsLockerTab 里的那四个 filter） */
export function wakeLists() {
  const groups = groupExpiringLockerGuests()
  const done = state.lockerRemindedGuests || {}
  return {
    urgent: groups.filter(g => !done[g.tail] && !wakeExpired(g.minDays) && g.minDays <= 3),
    week: groups.filter(g => !done[g.tail] && g.minDays > 3 && g.minDays <= 7),
    expired: groups.filter(g => !done[g.tail] && wakeExpired(g.minDays)),
    done: groups.filter(g => !!done[g.tail])
  }
}

export function buildGuestWakeCopy(g, tone) {
  const names = g.bottles.map(b => `《${b.wine.split(' ')[0]}》`).join('和')
  const multi = g.bottles.length > 1 ? `那 ${g.bottles.length} 瓶${names}` : `那瓶${names}`
  const surname = g.guest.slice(0, 1)
  const title = g.guest.includes('女') || g.guest.includes('姐') ? `${surname}姐` : `${surname}哥`
  // 店名：母本写死"夜航船"（演示店叫夜航船酒馆）；真数据下用这家店自己的名字
  const shop = live.on ? (state.shopName || '店里') : '夜航船'
  if (g.extended) {
    const d = g.extendedDays || 30
    return `${title}，你存在店里的${multi}本来刚到期，我刚帮你手动免费续了 ${d} 天！这周有空过来喝呀，提前告诉我给你留个安静卡座～`
  }
  if (live.on && g.minDays === 0) {
    return `${title}，你存的${multi}今天到期啦～今晚有空过来喝一杯吗？告诉我一声，我给你留位；来不了我也可以帮你延期。`
  }
  if (wakeExpired(g.minDays)) {
    return `${title}，你存在${shop}的${multi}刚过期 ${Math.abs(g.minDays)} 天，我先帮你留着呢！要不这周过来喝，或者我帮你延期 30 天？`
  }
  if (tone === 'polite') {
    return `${g.guest}您好，${shop}轻声提醒：您存在店里的${names}还有 ${g.minDays} 天到期。近期方便过来的话随时微信我，提前为您留位并备好${g.pref || '冰块'}。`
  }
  return `${title}，你存的${multi}还剩 ${g.minDays} 天到期啦～这周末有空过来微醺一下吗？告诉我一声，我给你留个安静卡座！`
}

export function openLockerExpiringModal(guestTail = null) {
  state.lockerWakeGuestTail = guestTail
  const groups = groupExpiringLockerGuests()
  if (guestTail) {
    const g = groups.find(x => x.tail === guestTail)
    if (g) { renderLockerGuestDetailSheet(g); return }
  }
  // 从外面打开列表（不是从详情、续期退回来）：分段回到"3 天内"，不沿用上一次停的那一段
  if (!(ui.overlay && /^(Locker|RenewLocker)/.test(ui.overlay.name || ''))) state.lockerWakeTab = 'urgent'
  // 真数据：每次打开列表顺手让 live.ts 重新取一遍名单（有这个函数才调）
  const reload = live.on ? liveFn('loadWakeList') : null
  if (reload) { try { const r = reload(); if (r && r.catch) r.catch(() => {}) } catch (e) {} }
  openOverlay('LockerExpiringModal', {})
}

export function renderLockerGuestDetailSheet(g) {
  openOverlay('LockerGuestDetailSheet', { g })
}

/** 母本：state.smsAutoFallback=!state.smsAutoFallback;openLockerExpiringModal();showToast(...) */
export function toggleSmsAutoFallback() {
  if (live.on) return viaLive('setSmsAutoFallback', '自动短信兜底', !state.smsAutoFallback)
  state.smsAutoFallback = !state.smsAutoFallback
  showToast(state.smsAutoFallback ? '已开启：到期前3天自动短信兜底' : '已关闭自动短信兜底')
}

// g：详情面板手上的那位客人。母本只按 tail 去临期名单里找；刚续过期的客人已经不在临期名单里了（母本这时点"复制话术"没反应），
// 所以找不到时用面板手上的这一位，话术照样复制得出来
export function copyGuestWakeWechat(tail, g0) {
  const g = groupExpiringLockerGuests().find(x => x.tail === tail) || (g0 && g0.tail === tail ? g0 : null)
  if (!g) return
  const txt = buildGuestWakeCopy(g, state.lockerWakeTone || 'casual')
  uni.setClipboardData({ data: txt, showToast: false, fail: () => {} })
  // 真数据：记一条"已提醒"（3 天防打扰靠它），live.ts 有这个函数才调；没有也不拦复制
  const mark = live.on ? liveFn('markGuestWake') : null
  if (mark) mark(tail, 'wx'); else state.lockerRemindedGuests[tail] = 'wx'
  showToast(`已复制 ${g.guest} 微信人话，3天内防重复提醒已开启`)
}

export function sendGuestWakeSms(tail, g0) {
  const g = groupExpiringLockerGuests().find(x => x.tail === tail) || (g0 && g0.tail === tail ? g0 : null)
  if (!g) return
  if (live.on) return viaLive('sendGuestWakeSms', '发提醒短信', tail)
  state.lockerRemindedGuests[tail] = 'sms'
  openLockerExpiringModal(null)
  showToast(`已向 ${g.guest}（尾号 ${g.tail}）发送到期提醒短信`)
}

// 母本里留着、界面上已经没有入口的（"派给营销"拿掉了）：原样搬过来，不接界面
export function assignGuestWakeStaff(tail) {
  if (live.on) return
  const g = groupExpiringLockerGuests().find(x => x.tail === tail)
  if (!g) return
  state.lockerRemindedGuests[tail] = 'assign'
  state.liveEvents.unshift({ id: uid(), kind: 'runner', table: '酒柜', title: `唤醒熟客 · ${g.guest}（归属 ${g.staff}）`, sub: `${g.bottles.length}瓶存酒临期 · 老板已转派微信跟进`, cta: '我来跟' })
  openLockerExpiringModal(null)
  showToast(`已派给 ${g.staff}，对方顶栏立刻收到唤醒任务`)
}

export function openRenewLockerModal(tail) {
  const g = groupExpiringLockerGuests().find(x => x.tail === tail)
  if (!g) return
  openOverlay('RenewLockerModal', { tail })
}

export function extendGuestLockers(tail, days = 30) {
  if (live.on) return viaLive('extendGuestLockers', '存酒续期', tail, days)
  const matched = (state.wakeLockers || []).filter(l => l.occupied && l.tail === tail && l.expireDays <= 0)
  if (!matched.length) return
  matched.forEach(l => { l.expireDays = days })
  const first = matched[0]
  const g = {
    tail, phone: first.phone || '', guest: first.guest, short: first.guest.slice(0, 1),
    staff: first.staff || '林夕', lastSpend: first.lastSpend || 1480, pref: first.pref || '',
    bottles: matched, minDays: days, extended: true, extendedDays: days
  }
  renderLockerGuestDetailSheet(g)
  showToast(`已为 ${g.guest} 续期 ${days} 天，可顺手复制微信人话通知 TA`)
}

export function batchRenewExpired(days = 30) {
  if (live.on) return viaLive('batchRenewExpired', '一键全续', days)
  const expired = (state.wakeLockers || []).filter(l => l.occupied && l.expireDays <= 0)
  const guests = new Set(expired.map(l => l.tail))
  expired.forEach(l => { l.expireDays = days })
  openLockerExpiringModal(null)
  showToast(`已为 ${guests.size} 位熟客（${expired.length} 瓶过期酒）统一续期 ${days} 天`)
}

export function batchSmsLockerTab(tab) {
  const lists = wakeLists()
  const targets = tab === 'urgent' ? lists.urgent : tab === 'week' ? lists.week : lists.expired
  if (live.on) return viaLive('batchSmsLockerTab', '批量发短信', tab, targets.map(g => g.tail))
  targets.forEach(g => { state.lockerRemindedGuests[g.tail] = 'sms' })
  openLockerExpiringModal(null)
  showToast(`已批量向 ${targets.length} 位熟客发出到期提醒短信（自动跳过近期已提醒）`)
}

// 同上：母本里留着、界面上没有入口
export function batchAssignLockerTab(tab) {
  if (live.on) return
  const lists = wakeLists()
  const targets = tab === 'urgent' ? lists.urgent : tab === 'week' ? lists.week : lists.expired
  targets.forEach(g => { state.lockerRemindedGuests[g.tail] = 'assign' })
  openLockerExpiringModal(null)
  showToast(`已将 ${targets.length} 位熟客按归属一键派给各自营销员微信跟进`)
}
