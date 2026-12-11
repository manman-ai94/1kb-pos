// @ts-nocheck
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
import { reactive, watch, nextTick } from 'vue'
import * as Api from '@/api/bar'
import { me, view } from '@/utils/session'
import { ridKeeper } from '@/utils/rid'
import { state, ui, tmp, fmt, showToast, closeOverlay, openOverlay } from './core'

export const live = reactive({ on: false, ready: false, busy: false, who: '' })
// 现在登录的是谁（哪家店的哪个人）。换了账号，真数据要整个重新来过
export const whoNow = () => `${me.shopId}:${me.userId}`

// 后端的编号不放进界面用的字段里（界面上桌号就是 id），另记在这里
// ordersByNo：一张桌上占着桌的单（搭台时不止一张），顺序跟这张桌的 subBills 一样
const K = { tableByNo: {} as Record<string, any>, ordersByNo: {} as Record<string, any[]>, reserveByNo: {} as Record<string, any>, prefByTail: {} as Record<string, { name: string; pref: string }>, productById: {} as Record<number, any>, staffByName: {} as Record<string, number> }
// 这张桌现在说的是哪张单：正开着的那张桌看选中的子单，别的桌看第一张
const ord = (tid: string) => { const l = K.ordersByNo[tid] || []; return (tid === state.activeTableId ? l[state.activeSubBillIdx] : null) || l[0] }
const yuan = (fen: number | null | undefined) => Math.round(fen || 0) / 100
// 今天的只写几点几分，不是今天的前面带几月几号
const hhmmOn = (ms: number) => { const d = new Date(ms), n = new Date(); const t = String(d.getHours()).padStart(2, '0') + ':' + String(d.getMinutes()).padStart(2, '0'); return d.toDateString() === n.toDateString() ? t : `${d.getMonth() + 1}/${d.getDate()} ${t}` }
const hhmm = (ms: number) => { const d = new Date(ms); return String(d.getHours()).padStart(2, '0') + ':' + String(d.getMinutes()).padStart(2, '0') }
const errText = (e: any) => (e && (e.msg || e.message)) || '没做成，再试一次'
const fail = (e: any) => { showToast(errText(e), true) }
export const notYet = (what: string) => showToast(`${what}：后端还在做`, true)

// 原型的演示数据，模块刚装进来时照一份：对照页（pages/demo62）要用它，从真数据页回到对照页时放回去
const DEMO = JSON.stringify(state)
export function leaveLive() {
  if (!live.on) return
  live.on = false
  live.ready = false
  const o = JSON.parse(DEMO)
  Object.keys(state).forEach((k) => { if (!(k in o)) delete state[k] })
  Object.assign(state, o)
  closeOverlay()
}

// ---------- 进真数据模式 ----------
export async function enterLive() {
  live.on = true
  live.ready = false
  live.busy = false
  live.who = whoNow()
  // 原型的演示数据全部清掉：真数据模式下界面上出现的每一样都得是后端来的
  Object.assign(state, {
    // 这台设备上给看营业数的人是老板版四格、落在看板；别人是店员版三格、落在桌台
    role: view.sales ? 'boss' : 'staff',
    tab: view.sales ? 'dashboard' : 'tables',
    subScreen: null, areaFilter: '全部', statusFilter: 'all',
    activeTableId: null, activeSubBillIdx: 0, selectedItemUid: null, highlightedItemUid: null,
    orderMenuCat: '', orderDraft: [],
    tables: [], menu: [], menuCats: [], orders: [], lockers: [], commissions: [], liveEvents: [],
    expenses: [], creditTabs: [], auditLogs: [],
    teamPerf: [], copilot: [],
    dashboardData: { today: pulseOf({}), week: pulseOf({}), month: pulseOf({}), yesterday: pulseOf({}), lastweek: pulseOf({}), lastmonth: pulseOf({}), custom: pulseOf({}) },
    bossRange: 'today', boardExtra: null,
    staffList: [me.nickname], currentStaff: me.nickname,
    shopName: me.shopName, roleLabel: me.owner ? '店主' : '当班店员',
    // 6.3 现金隔离：这个人能不能经手现金（岗位上的 can_cash；老后端不回这一项时当能）
    canCash: (me.perms as any).canCash !== false,
    teamRank: null,
    reservations: [], // 演示数据里现在带着母本的预订了：真数据进来前先清掉
    // 0.6.1 会员储值：这家店开没开通（没开通的，更多页不出入口、结账页不出"会员卡"）
    memberOn: me.modules.includes('member'),
    // 6.3 看板：对比基线默认看上周同一天；存酒唤醒的名单等取到了再填（不清的话会看到演示店的客人）
    bossBaselineKey: 'lastWeekDay', wakeLockers: [], lockerRemindedGuests: {}, smsAutoFallback: false,
    lockerWakeTab: 'urgent', lockerWakeTone: 'casual', lockerWakeGuestTail: null,
    wakeHidden: !(me.modules.includes('wine') || ((me as any).modulesOff || []).includes('wine')) || !me.perms.canSeeSales,
  })
  const bd = String(me.bizDate || '').split('-')
  state.shift.name = bd.length === 3 ? `${Number(bd[1])}月${Number(bd[2])}日 营业班` : '营业班'
  state.openForm.staff = me.nickname
  closeOverlay()
  try { await Promise.all([refreshTables(), refreshMenu(), refreshStaff()]) } catch (e) { fail(e) }
  if (me.modules.includes('wine')) refreshLockers().catch(() => {}) // 开台填熟客尾号时要拿它对存酒
  if (state.role === 'boss') refreshBoard().catch(fail)
  refreshShift().catch(() => {})
  live.ready = true
}

// ---------- 取数 ----------
const PLATFORM: Record<number, string> = { 1: '美团', 2: '抖音' }
export async function refreshStaff() {
  const list = await Api.getStaffOptions()
  K.staffByName = {}
  list.forEach((x) => { K.staffByName[x.name] = x.id })
  state.staffList = list.map((x) => x.name)
}
function itemsOf(detail: any) {
  const out: any[] = []
  for (const b of detail.batches || []) {
    for (const it of b.items || []) {
      if (it.kind === Api.KIND_IN_SET) continue // 套餐里的一杯：金额 0、只管出品，账单上跟着套餐那一行走
      const left = it.quantity - it.voidQuantity
      const gift = Math.min(it.giftQuantity || 0, left)
      const charged = left - gift
      const isSet = it.kind === Api.KIND_SET
      const setPaid = isSet && (it.couponCount || 0) >= left && left > 0
      const base = { name: it.productName, spec: isSet ? (PLATFORM[it.grouponPlatform] || '团购') + '券核销' + (setPaid ? ' · 券已核' : '') : [it.specText || '', b.selfOrder ? '客人扫码' : '', it.held ? '待喊出品' : ''].filter(Boolean).join(' · '), state: it.held ? 'held' : 'served', paidOnline: !!it.paidMark || setPaid, isBottle: isBottleProduct(it.productId), isGroupPkg: it.kind === Api.KIND_SET, rushed: !!it.rushedAt, _id: it.id, _pid: it.productId, _batch: b.batchNo }
      if (it.crossFrom) {
        // 邻桌送的：这一桌不用出钱（钱是送的人付的，后端已经收在这张单上了），照原型显示成 ¥0 的赠饮一行
        if (left > 0) out.push({ ...base, uid: 'i' + it.id, qty: left, price: 0, gifted: true, paidOnline: false, isCrossGift: true, giftPaidAmt: yuan(it.unitPrice * left), spec: `来自 ${it.crossFrom}：“${it.crossNote || ''}”` })
        continue
      }
      if (charged > 0) out.push({ ...base, uid: 'i' + it.id, qty: charged, price: yuan(it.unitPrice), gifted: false })
      if (gift > 0) out.push({ ...base, uid: 'g' + it.id, qty: gift, price: 0, gifted: true })
    }
  }
  return out.reverse() // 原型里新点的排在上面
}
// 按品分账、客人扫码自付、邻桌送的酒，钱是跟着那几行酒收的（那几行标着"已付"）：不算"分开收"收的那部分。
// 原型里"本单已分开收款 ¥X"只说先收一部分的钱，所以从已收里把这些行的钱拿掉
const markedPaid = (detail: any) => {
  let sum = 0
  for (const b of (detail && detail.batches) || []) for (const it of b.items || []) {
    if (it.paidMark) sum += it.unitPrice * Math.max(0, it.quantity - it.voidQuantity - (it.giftQuantity || 0))
    // 团购套餐收了券的那几份也一样：钱是跟着套餐那一行收的（一张券抵一份），不算分开收（Gemini 第二轮复验查出来的：不扣的话收完券结账页会多出一行"本单已分开实收"）
    else if (it.kind === Api.KIND_SET && (it.couponCount || 0) > 0) sum += it.unitPrice * it.couponCount
  }
  return sum
}
// 开台顺手取的存酒：在这张单的桌上饮用中的，桌台详情里多一行 ¥0 的"取存酒"（只是给人看，不是单上的酒，不能赠、不能退）
const winesAt = (orderId: number) => state.lockers.filter((l: any) => l.occupied && l._inUseOrderId === orderId).map((l: any) => ({
  uid: 'w' + l._id, name: `取存酒 · ${l.wine}`, spec: `${/^未编号/.test(l.slot) ? '' : l.slot + ' '}已出库 · 余${l.remain}成`, qty: 1, price: 0, state: 'served', gifted: true, paidOnline: false, isBottle: true, isGroupPkg: false, rushed: false, _wine: true,
}))
// 原型里"整瓶"是酒单上的一个标记，后端的酒单还没有这一项：先按分类名里带"瓶"字认（等酒单加上这个字段再换）
const isBottleProduct = (pid: number) => { const p = K.productById[pid]; return !!(p && /瓶/.test(p._cat || '')) }

// 防乱序：同一时间可能有好几次刷新在路上（轮询的、刚点完按钮的），慢的那一次回来得晚，不能盖掉新的。
// 每次刷新领一个号，等数回来时发现后面又有人领了号，这一次的就不要了
let tablesSeq = 0, boardSeqAll = 0
const autoCleared = new Set<number>()
export async function refreshTables() {
  const seq = ++tablesSeq
  // 在桌订单的详情一次取齐（/bar/order/open-details）。以前一张单调一次 getOrder，十几桌一刷新就是二十来个请求一起发，
  // 超过小程序同时 10 个请求的上限（Gemini 6.3 体检的第 4 颗雷）。老后端没有这个接口时退回一张张取
  const callsP = Api.getCashCalls().catch(() => [] as Api.CashCall[]) // 待收现金的清单（金额是后端算的该收多少）
  const [areas, tables, orders, reserves, notes, allDetails] = await Promise.all([Api.getAreas(), Api.getTables(), Api.getOpenOrders(), Api.getReservations().catch(() => [] as any[]), Api.getCustomerNotes().catch(() => [] as any[]), Api.getOpenDetails().catch(() => null)])
  const calls = await callsP
  if (seq !== tablesSeq) return
  ;(state as any).cashCalls = calls.map((c: any) => ({ key: c.id, orderId: c.orderId, tid: c.tableNo, sub: c.subNo || 0, amount: yuan(c.amount), by: c.calledBy || '', guests: c.guests || 0, openedAt: c.openedAt ? hhmm(c.openedAt) : '' }))
  // 熟客小抄：按尾号记的称呼和口味，桌台详情顶上、存酒黑卡上带出来
  K.prefByTail = {}
  notes.forEach((n: any) => { K.prefByTail[n.tail] = { name: n.name, pref: n.pref } })
  setReservations(reserves)
  const areaName: Record<number, string> = {}
  areas.forEach((a) => { areaName[a.id] = a.name })
  const onTable = orders.filter((o) => o.onTable)
  let details: any[]
  if (allDetails) {
    const byId: Record<number, any> = {}
    allDetails.forEach((d: any) => { byId[d.id] = d })
    details = onTable.map((o) => (o.settled ? null : byId[o.id] || null))
  } else {
    details = await Promise.all(onTable.map((o) => (o.settled ? Promise.resolve(null) : Api.getOrder(o.id).catch(() => null))))
    if (seq !== tablesSeq) return
  }
  // 一张桌上可能不止一张单（搭台）：按桌号归到一起，主单在前、子单按第几张排
  const byNo: Record<string, any[]> = {}
  onTable.forEach((o, i) => { (byNo[o.tableNo] = byNo[o.tableNo] || []).push({ o, d: details[i] }) })
  Object.values(byNo).forEach((l) => l.sort((a, b) => (a.o.subNo || 0) - (b.o.subNo || 0) || a.o.id - b.o.id))
  K.tableByNo = {}; K.ordersByNo = {}
  state.tables = tables.filter((t) => t.status === 0).map((t) => {
    K.tableByNo[t.no] = t
    const hits = byNo[t.no] || []
    const base = { id: t.no, area: areaName[t.areaId] || '', seats: t.seats, minSpend: 0, deposit: 0, linkedTo: null, vipHint: '', _live: true }
    const who = (o: any) => o.staffName || o.openedByName
    const vip = (o: any) => {
      const note = o.customerTail ? K.prefByTail[o.customerTail] : null
      return o.customerTail ? `${o.customerName || (note && note.name) || '尾号 ' + o.customerTail} · 第 ${o.visitNo || 1} 次来${note && note.pref ? ' · ' + note.pref : ''}` : o.customerName || ''
    }
    if (!hits.length) {
      // 空台上有预订：锁台
      const r = K.reserveByNo[t.no]
      if (r) return { ...base, status: 'reserved', guests: r.guests, staff: r.staffName || '', openedAt: '', minSpend: yuan(r.minSpend), deposit: yuan(r.deposit), reserveName: r.name, reserveTime: r.arriveTime, subBills: [] }
      // 空台：这张桌的默认低消（包厢这类）写在格子上，开台时默认带上
      return { ...base, minSpend: yuan((t as any).minSpend), status: 'empty', guests: 0, staff: '', openedAt: '', subBills: [] }
    }
    const open = hits.filter((h) => !h.o.settled)
    if (!open.length) {
      // 只剩一张结清了没清台的：待清台
      const o = hits[0].o
      K.ordersByNo[t.no] = [o]
      const total = yuan(Api.orderPayable(o))
      return { ...base, status: 'pending_clear', guests: o.guests, staff: who(o), openedAt: hhmm(o.openedAt), subBills: [], vipHint: o.creditAmount ? `已签单 ${fmt(yuan(o.creditAmount))}` : `已结清 ${fmt(total)}`, _total: total }
    }
    K.ordersByNo[t.no] = open.map((h) => h.o)
    const o = open[0].o
    return {
      // 搭过台的：低消和已消费按整桌算（已经结清离桌的子单也算），后端算好的
      ...base, cashCall: open.some((h) => !!(h.o as any).cashCall), minSpend: yuan(o.sitMinSpend != null ? o.sitMinSpend : o.minSpend), deposit: yuan(o.depositAmount), linkedTo: o.linkedTableNo || null, status: o.selfOpened && !o.staffId ? 'claim' : o.precheck || open.some((h) => !!(h.o as any).cashCall) ? 'precheck' : 'occupied', guests: o.guests, staff: o.selfOpened && !o.staffId ? '' : who(o), openedAt: hhmm(o.openedAt), vipHint: vip(o), _tail: o.customerTail || '', _cname: o.customerName || '',
      _total: yuan(o.sitSpend != null ? o.sitSpend : open.reduce((s, h) => s + h.o.amount, 0)),
      // 桌台上写的"未结"是单上的酒还差多少；低消补差是结账时才加的，这里先拿掉（照原型）
      // 预订定金也是结账时才抵的（照原型）：后端的已收里有它，这里加回去
      subBills: open.map((h) => ({ label: h.o.subNo ? `搭台 #${h.o.subNo}` : '主单', partialPaid: Math.max(0, yuan(h.o.paid - markedPaid(h.d) - (h.o.depositAmount || 0))), partialLogs: [], items: [...(h.d ? itemsOf(h.d) : []), ...winesAt(h.o.id)], _live: true, _unpaid: Math.max(0, yuan(h.o.unpaid - (h.o.minDiff || 0) + (h.o.depositAmount || 0))) })),
    }
  })
  refreshLive().catch(() => {}) // 顶部任务跟着桌台一起取
  // 6.3 没有"待清台"：还有已结清没清台的桌（哪条路结清时没顺手清、或者升级以前留下的），刷新到了就替它清掉，再取一遍。
  // 每张单只替它清一次，清不掉（比如别人刚清了）就算了，不来回试
  const stale = state.tables.filter((t: any) => t.status === 'pending_clear').map((t: any) => (K.ordersByNo[t.id] || [])[0]).filter((o: any) => o && !autoCleared.has(o.id))
  if (stale.length) {
    stale.forEach((o: any) => autoCleared.add(o.id))
    await Promise.all(stale.map((o: any) => Api.clearOrder(o.id).catch(() => {})))
    return refreshTables()
  }
  // 选着的子单没了（合并了、结清了）：回到第一张
  const cur = state.tables.find((x: any) => x.id === state.activeTableId)
  if (cur && state.activeSubBillIdx >= Math.max(1, cur.subBills.length)) state.activeSubBillIdx = 0
}

export async function refreshMenu() {
  const [cats, products] = await Promise.all([Api.getCategories(), Api.getProducts()])
  const catName: Record<number, string> = {}
  cats.forEach((c) => { catName[c.id] = c.name })
  K.productById = {}
  const list = products.filter((p) => p.status !== 2).map((p) => {
    const specs: string[] = []
    ;(p.specs || []).forEach((g) => g.options.forEach((op) => specs.push(op.name + (op.priceDelta ? ` +¥${yuan(op.priceDelta)}` : ''))))
    const m = { id: 'p' + p.id, _id: p.id, _cat: catName[p.categoryId] || '', cat: catName[p.categoryId] || '', name: p.name, en: p.enName || '', price: yuan(p.price), soldOut: p.status === 1, featured: !!(p as any).featured, sales: 0, abv: (p as any).strength || 0, sweet: (p as any).sweetness || 0, fresh: (p as any).freshness || 0, desc: p.flavor || '', comm: '', specs, isBottle: /瓶/.test(catName[p.categoryId] || ''), isGroupPkg: false, _specs: p.specs || [] }
    K.productById[p.id] = m
    return m
  })
  // 团购套餐：原型里是酒单上"团购"那一类（只有套餐；代金券是结账时记的，原型里没有）
  const sets = (await Api.getGroupons().catch(() => [] as any[])).filter((g: any) => g.type === 1 && g.enabled)
  sets.forEach((g: any) => list.push({ id: 'g' + g.id, _gid: g.id, _cat: '团购', cat: '团购', name: g.name, en: '', price: yuan(g.price), soldOut: false, featured: false, sales: 0, abv: 0, sweet: 0, fresh: 0, desc: g.text || '', comm: '', specs: [PLATFORM[g.platform] + '券核销'], isBottle: false, isGroupPkg: true, _specs: [], _contents: g.contents || [] }))
  // 点单页酒名下面的"提成 8%""提成 固定 ¥80"（照原型）：开通了业绩提成才有，照现在的规则写
  const rule: any = me.modules.includes('perf') ? await Api.getPerfRule().catch(() => null) : null
  if (rule) {
    const pct = rule.rateBp ? (rule.rateBp % 100 ? (rule.rateBp / 100).toFixed(1) : String(rule.rateBp / 100)) + '%' : ''
    const fixedP: Record<number, number> = {}, fixedG: Record<number, number> = {}
    ;(rule.products || []).forEach((f: any) => { fixedP[f.productId] = f.amount })
    ;(rule.groupons || []).forEach((f: any) => { fixedG[f.grouponId] = f.amount })
    list.forEach((m: any) => {
      const fx = m._gid ? fixedG[m._gid] : fixedP[m._id]
      m.comm = fx != null ? '固定 ' + fmt(yuan(fx)) : m._gid ? '' : pct
    })
  }
  state.menu = list
  state.menuCats = [...cats.map((c) => c.name).filter((n) => list.some((m) => m.cat === n)), ...(sets.length ? ['团购'] : [])]
  if (!state.menuCats.includes(state.orderMenuCat)) state.orderMenuCat = state.menuCats[0] || ''
}

// ---------- 开台、清台 ----------
export async function confirmOpenTable(tid: string, goOrder: boolean) {
  if (live.busy) return
  const f = state.openForm
  const t = K.tableByNo[tid]
  if (!t) return
  const skipped: string[] = []
  if (f.includeGift) skipped.push('开台例送')
  const tail = /^\d{4}$/.test(String(f.tail || '')) ? String(f.tail) : undefined
  const extra = { staffId: K.staffByName[f.staff] || undefined, customerTail: tail, customerName: tail && f.matchedLocker ? f.matchedLocker.guest : undefined, minSpend: f.minSpend ? fen(f.minSpend) : undefined }
  live.busy = true
  try {
    const newId = await Api.openTable(t.id, f.guests, extra)
    // 开台顺手取酒：把熟客存的那瓶标成在这桌饮用中
    if (f.matchedLocker && f.takeOutLocker && f.matchedLocker._id) await Api.useWineAt(f.matchedLocker._id, newId).then(() => refreshLockers()).catch(fail)
    await refreshTables()
    closeOverlay()
    if (goOrder) { state.activeTableId = tid; state.activeSubBillIdx = 0; state.orderDraft = []; state.subScreen = 'ordering' }
    if (skipped.length) notYet(skipped.join('、'))
    else if (!goOrder) showToast(`${tid} 已开台 · 归属 ${f.staff || me.nickname}`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}

// ---------- 6.3 现金隔离：外场呼吧台收现、吧台确认入箱、亮码模拟到账（界面在 logic/tables63.ts、overlays/StaffQrPaySheet、PendingCashSheet）----------
// 都只管现在选中的那一张单（搭了台的桌子，主单和各张子单各结各的，不能替别的客人结）；金额一律用后端算的"该收多少"
// （含低消补差），面板上写多少、实际就收多少。Gemini 0.6.0 验收定的
// qrDue：扫码该收多少；qrSetDue：这张单上没核销的团购套餐值多少（要交吧台核券，扫码不收）。
// 桌台详情底下的按钮和亮码面板用的是同一份，两处的数一定一样。带序号：切得快时，慢回来的旧结果不盖新的
let qrSeq = 0
export async function loadQrDue(tid: string) {
  const o = ord(tid)
  const seq = ++qrSeq
  ;(state as any).qrDue = null; (state as any).qrSetDue = 0
  if (!o) return
  try {
    const info: any = await Api.getPayInfo(o.id)
    if (seq !== qrSeq) return
    ;(state as any).qrDue = yuan(info.normalDue); (state as any).qrSetDue = yuan(info.setDue || 0)
  } catch (e) { fail(e) }
}
export async function requestCashierForCash(tid: string) {
  if (live.busy) return
  const o = ord(tid)
  if (!o || o.settled) return showToast(`${tid} 现在没有要收的钱`, true)
  live.busy = true
  try {
    await Api.callCashier(o.id)
    await refreshTables()
    closeOverlay()
    showToast(`已呼叫吧台收银处理 ${tid} 现金买单（外场无手工收现权限）`, true)
  } catch (e) { fail(e) } finally { live.busy = false }
}
const cashRid = ridKeeper()
// key 是待收现金那一条的编号（state.cashCalls 里每行的 key）：一条对一张单，逐条确认
export async function confirmCashDrawerIn(key: number) {
  if (live.busy) return
  const row = ((state as any).cashCalls || []).find((c: any) => c.key === key)
  const tid = row ? row.tid : ''
  live.busy = true
  try {
    const got = await Api.cashConfirm(key, cashRid.get()); cashRid.done()
    await refreshTables()
    refreshBoard().catch(() => {})
    closeOverlay()
    const t = state.tables.find((x: any) => x.id === tid)
    showToast(`${tid} 现金 ${fmt(yuan(got))} 已确认入本班钱箱${t && t.status === 'empty' ? '，桌台恢复空台' : ''}`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}
// 亮码面板上的"模拟客人已扫码付款"：现在没有真的支付通道，只有开着"模拟到账"的本机和体验环境能做成（后端拦着）；
// 接上通道以后这个按钮拿掉，换成等通道的到账通知
const qrRid = ridKeeper()
export async function simulateGuestQrSettle(tid: string) {
  if (live.busy) return
  const o = ord(tid)
  if (!o || o.settled) return showToast(`${tid} 现在没有要收的钱`, true)
  if ((state as any).qrDue === 0) return showToast((state as any).qrSetDue > 0 ? '这张单只剩团购套餐没核销，请交吧台核券' : `${tid} 现在没有要扫码付的钱`, true)
  live.busy = true
  try {
    // 该收多少由后端说了算：取一遍账，收这张单现在该收的
    const info: any = await Api.getPayInfo(o.id)
    const got = info.normalDue || 0
    if (got <= 0) { showToast(info.setDue > 0 ? '这张单只剩团购套餐没核销，请交吧台核券' : `${tid} 现在没有要扫码付的钱`, true); return }
    if (got > 0) {
      const id = await Api.pay(o.id, METHOD.wx, got, true, qrRid.get()); qrRid.done()
      await Api.fakeConfirm(id, METHOD.wx)
    }
    const after: any = await Api.getPayInfo(o.id)
    if (after.status !== 1 && after.remaining === 0) await Api.settle(o.id, true)
    await refreshTables()
    closeOverlay()
    const t = state.tables.find((x: any) => x.id === tid)
    showToast(`${tid} 客人已扫码付清 ${fmt(yuan(got))}，业绩已归属${t && t.status === 'empty' ? '，桌台恢复空台' : ''}`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}

export async function clearTableNow(tid: string, reopen: boolean) {
  if (live.busy) return
  const o = ord(tid)
  if (!o) return
  live.busy = true
  try {
    await Api.clearOrder(o.id)
    await refreshTables()
    closeOverlay()
    if (reopen) { state.openForm = { guests: 2, staff: me.nickname, minSpend: 0, includeGift: false, showMore: false, tail: '', matchedLocker: null, takeOutLocker: false }; openOverlay('EmptyTableSheet', { tid }) }
    else showToast(`${tid} 已清台为空`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}

// 没点过单的桌撤台（原型的 cancelActiveTable）
export async function cancelActiveTable() {
  if (live.busy) return
  const tid = state.activeTableId
  const o = ord(tid)
  if (!o) return
  live.busy = true
  try {
    await Api.cancelOrder(o.id)
    await refreshTables()
    closeOverlay()
    showToast(`${tid} 已撤台`)
  } catch (e) { fail(e) } finally { live.busy = false }
}

// ---------- 点单 ----------
// 原型的规格是一串可选的字（"老冰球""少冰""加重基酒 +¥20"），只选一个；后端的规格分组、每组选一个。
// 选了哪一个字就在它那一组里用它，别的组用第一个（默认）。
function specsFor(m: any, chosen?: string) {
  return (m._specs || []).map((g: any) => {
    const hit = g.options.find((op: any) => chosen && (chosen === op.name || chosen.startsWith(op.name + ' +¥')))
    return { group: g.name, option: (hit || g.options[0]).name, _delta: (hit || g.options[0]).priceDelta || 0 }
  })
}
export function quickAddDraft(menuId: string, spec?: string, hold?: boolean) {
  const m = state.menu.find((x: any) => x.id === menuId)
  if (!m || m.soldOut) return
  if (m.isGroupPkg) {
    // 团购套餐：里面任选的组，原型没有挑酒的面板，先一律用这一组的第一款（要挑别的款等界面定）
    const setPicks: any[] = []
    ;(m._contents || []).forEach((g: any, line: number) => { if ((g.productIds || []).length > 1) setPicks.push({ line, productId: g.productIds[0], quantity: g.qty }) })
    state.orderDraft.push({ uid: 'd' + Date.now() + Math.random().toString(36).slice(2, 6), menuId: m.id, name: m.name, spec: m.specs[0], qty: 1, price: m.price, state: 'served', gifted: false, paidOnline: false, isBottle: false, isGroupPkg: true, rushed: false, _gid: m._gid, _picks: setPicks })
    return showToast(`已加：${m.name}`)
  }
  const picks = specsFor(m, spec)
  const text = picks.map((x: any) => x.option).join(' · ')
  state.orderDraft.push({
    uid: 'd' + Date.now() + Math.random().toString(36).slice(2, 6), menuId: m.id, name: m.name, spec: text, qty: 1,
    price: m.price + yuan(picks.reduce((s: number, x: any) => s + x._delta, 0)),
    state: hold ? 'held' : 'served', gifted: false, paidOnline: false, isBottle: !!m.isBottle, isGroupPkg: false, rushed: false,
    _pid: m._id, _specs: picks.map((x: any) => ({ group: x.group, option: x.option })),
  })
  showToast(`已加：${m.name}`)
}

const placeRid = ridKeeper()
export async function submitOrderDraft() {
  if (!state.orderDraft.length || live.busy) return
  const tid = state.activeTableId
  const o = ord(tid)
  if (!o) return
  // 同一样酒同一种规格的并成一行再下
  const merged: Record<string, any> = {}
  state.orderDraft.forEach((d: any) => {
    if (d._gid) { const k = 'g' + d._gid; if (merged[k]) merged[k].quantity += d.qty; else merged[k] = { grouponId: d._gid, quantity: d.qty, picks: d._picks && d._picks.length ? d._picks : undefined }; return }
    const hold = d.state === 'held'
    const key = d._pid + '|' + d._specs.map((s: any) => s.option).join('|') + (hold ? '|hold' : '')
    if (merged[key]) merged[key].quantity += d.qty
    else merged[key] = { productId: d._pid, quantity: d.qty, specs: d._specs, hold: hold || undefined }
  })
  const cnt = state.orderDraft.length
  live.busy = true
  try {
    await Api.placeOrder(o.id, Object.values(merged), undefined, placeRid.get())
    placeRid.done()
    state.orderDraft = []
    await refreshTables()
    state.subScreen = null
    state.activeTableId = tid; state.selectedItemUid = null
    openOverlay('TableDetailSheet')
    showToast(`已落单 ${cnt} 份`)
  } catch (e) {
    if (e && e.code === Api.REQUEST_ID_REUSED) placeRid.done()
    fail(e)
    refreshMenu().catch(() => {})
  } finally { live.busy = false }
}

export async function toggleSoldOut(menuId: string) {
  const m = state.menu.find((x: any) => x.id === menuId)
  if (!m) return
  if (m.isGroupPkg) return showToast('团购套餐要停售，到店铺后台把这个团购项目停用', true)
  const to = !m.soldOut
  try {
    await Api.soldOut(m._id, to)
    await refreshMenu()
    showToast(to ? `${m.name} 已沽清` : `${m.name} 已恢复在售`)
  } catch (e) { fail(e) }
}

// ---------- 结账 ----------
// 原型的结账页自己拿明细算应收；真数据下应收只认后端的 /bar/pay/info（P.info），界面要的那几个数从它转。
// 页面上"无 / 9折 / 85折 / 抹零"是直接改 state.checkout 的：这里盯着它（watch），一变就告诉后端、再取一遍账；
// 后端不答应（没权限、超了"最多优惠到"）就改回去。
// link：联着的那张单的账（联台、而且选了"已合并"一起结时用）；linkId 是它的单号
const P = reactive({ info: null as any, orderId: 0, syncing: false, link: null as any, linkId: 0 })
const METHOD = { wx: 1, ali: 2, cash: 3 } as Record<string, number>
const fen = (y: number) => Math.round(y * 100)

async function loadPay() {
  P.info = await Api.getPayInfo(P.orderId)
  // 联着的那一桌：它的账也取来（它可能刚被结掉、清掉，取不到就当没联）
  const t = state.tables.find((x: any) => x.id === state.activeTableId)
  const lo = t && t.linkedTo && t.subBills.length === 1 ? ord(t.linkedTo) : null
  P.linkId = lo && !lo.settled ? lo.id : 0
  P.link = P.linkId ? await Api.getPayInfo(P.linkId).catch(() => null) : null
  if (!P.link || P.link.status === 1) { P.link = null; P.linkId = 0 }
  P.syncing = true
  state.checkout.discountRate = (P.info.discountRate || 100) / 100
  state.checkout.roundZero = !!P.info.wipeZero
  state.checkout.waiveMinSpend = !!P.info.minWaived
  await nextTick()
  P.syncing = false
}

export async function startCheckout() {
  const o = ord(state.activeTableId)
  if (!o || live.busy) return
  live.busy = true
  try {
    P.orderId = o.id
    state.checkout = { discountRate: 1, roundZero: false, splitMode: false, splitSelected: [], includeLinked: true, waiveMinSpend: false }
    await loadPay()
    closeOverlay()
    state.subScreen = 'checkout'
  } catch (e) { fail(e) } finally { live.busy = false }
}

export function calcCheckoutMetrics() {
  const t = state.tables.find((x: any) => x.id === state.activeTableId)
  const sb = t.subBills[state.activeSubBillIdx]
  const info = P.info || {}
  const activeItems = sb.items.filter((i: any) => !i.gifted && !i.paidOnline)
  const groupItems = activeItems.filter((i: any) => i.isGroupPkg)
  // 联台一起结：两桌的酒放在一起看，应收是两张单各自还差的加起来（钱还是各记各的单）
  const withLink = !!P.link && state.checkout.includeLinked && !state.checkout.splitMode && t.subBills.length === 1
  const linkedT = withLink ? state.tables.find((x: any) => x.id === t.linkedTo) : null
  if (linkedT) {
    const more = linkedT.subBills.flatMap((x: any) => x.items).filter((i: any) => !i.gifted && !i.paidOnline)
    return {
      t, sb, isSingleSubBill: true, linkedT, activeItems: [...activeItems, ...more], groupItems: [...groupItems, ...more.filter((i: any) => i.isGroupPkg)],
      groupDue: yuan(info.setDue + P.link.setDue), normalRaw: yuan((info.total || 0) - (info.grouponAmount || 0) + (P.link.total || 0) - (P.link.grouponAmount || 0)),
      normalDue: Math.max(0, yuan(info.normalDue)) + Math.max(0, yuan(P.link.normalDue)), minDiff: yuan((info.minDiff || 0) + (P.link.minDiff || 0)),
      // 两桌的定金合起来抵；"已分开实收"只说先收一部分的钱（按品付掉的、扫码自付的、定金都不在里面），跟桌台上算的是同一个数
      depositDeduct: yuan((info.deposit || 0) + (P.link.deposit || 0)),
      persistedPaid: (sb.partialPaid || 0) + linkedT.subBills.reduce((s: number, x: any) => s + (x.partialPaid || 0), 0),
      depositRefund: yuan(overDeposit(info) + overDeposit(P.link)),
    }
  }
  if (state.checkout.splitMode) {
    // 按品分账：只算勾了的那几样；比单点还差的多就只收还差的（后端也是这么算的）
    const picked = activeItems.filter((i: any) => !i.isGroupPkg && state.checkout.splitSelected.includes(i.uid))
    const raw = picked.reduce((s: number, i: any) => s + i.price * i.qty, 0)
    return { t, sb, isSingleSubBill: t.subBills.length === 1, linkedT: null, activeItems, groupItems: [], groupDue: 0, normalRaw: raw, normalDue: Math.max(0, Math.min(raw, yuan(info.normalDue))), minDiff: 0, depositDeduct: 0, persistedPaid: 0, depositRefund: 0 }
  }
  return {
    t, sb, isSingleSubBill: t.subBills.length === 1, linkedT: null, activeItems, groupItems,
    groupDue: yuan(info.setDue), normalRaw: yuan((info.total || 0) - (info.grouponAmount || 0)), normalDue: Math.max(0, yuan(info.normalDue)),
    // 预订定金：到店时已经记成这张单的一笔收款，这里单列成"定金抵消"；比消费多的那一截结清时退回去
    // "本单已分开实收"只说先收一部分的钱：按品付掉的、客人扫码自付的那几行已经不在未付明细里了，不能在这里再减一遍
    // （Gemini 验收第 1 项：A1 未付 ¥1,328、中间又扣一行 −¥88、底下还是 ¥1,328）。跟桌台上算的是同一个数
    minDiff: yuan(info.minDiff), depositDeduct: yuan(info.deposit), persistedPaid: sb.partialPaid || 0, depositRefund: yuan(overDeposit(info)),
  }
}

// 定金比这张单的消费还多出来的那一截（分）：结清时退回去
function overDeposit(info: any) { return info && info.deposit > 0 && info.normalDue < 0 ? -info.normalDue : 0 }

watch(() => [state.checkout.discountRate, state.checkout.roundZero, state.checkout.waiveMinSpend], async ([rate, wipe, waive]) => {
  if (!live.on || P.syncing || state.subScreen !== 'checkout' || !P.info) return
  try {
    const want = Math.round(rate * 100)
    const both = P.link && state.checkout.includeLinked ? [P.orderId, P.linkId] : [P.orderId]
    if (want !== P.info.discountRate) { for (const id of both) await Api.setDiscount(id, want, 0, true) }
    else if (!!wipe !== !!P.info.wipeZero) { for (const id of both) await Api.setWipe(id, !!wipe) }
    else if (!!waive !== !!P.info.minWaived) { for (const id of both) await Api.waiveMinSpend(id, !!waive) }
    else return
  } catch (e) { fail(e) }
  try { await loadPay(); await refreshTables() } catch (e) { fail(e) }
})

const payRid = ridKeeper()
// 收一笔。扫码的：后端先记一笔"等待支付"，现在没有真通道，紧跟着点"模拟顾客已付"（接上何吉的通道以后，这一步换成等通道的到账通知）
async function collect(ch: string, amountYuan: number) {
  const method = METHOD[ch]
  if (!method) throw new Error('这种收款方式后端还在做')
  // 第四个参数是"收齐了顺手清台"：6.3 没有待清台，一律带上（没收齐的不受影响）
  const id = await Api.pay(P.orderId, method, fen(amountYuan), true, payRid.get())
  payRid.done()
  if (method !== METHOD.cash) await Api.fakeConfirm(id, method)
}
const linkRid = ridKeeper()
async function collectFor(orderId: number, ch: string, amountYuan: number) {
  const method = METHOD[ch]
  const id = await Api.pay(orderId, method, fen(amountYuan), true, linkRid.get())
  linkRid.done()
  if (method !== METHOD.cash) await Api.fakeConfirm(id, method)
}
async function afterMoney(tid: string, label: string, amount: number) {
  await loadPay()
  // 6.3 没有"待清台"：结清的时候顺手清台，桌子直接空出来（搭台的别的子单还在，后端会让它们顶上）
  if (P.info.status !== 1 && P.info.remaining === 0) { await Api.settle(P.orderId, true); await loadPay() }
  await refreshTables()
  const still = state.tables.find((x: any) => x.id === tid)
  if (P.info.status === 1 && still && still.status !== 'pending_clear' && still.status !== 'empty' && still.subBills.length) {
    // 搭台：结清的是其中一张子单，别的还在座，回桌台详情接着看（不清整桌）
    closeOverlay()
    state.subScreen = null
    state.activeTableId = tid; state.activeSubBillIdx = 0; state.selectedItemUid = null
    openOverlay('TableDetailSheet', {})
    showToast(`${tid} 这一张子单已结清 · ${label} ${fmt(amount)}（其余搭台继续在座）`)
  } else if (P.info.status === 1) {
    closeOverlay()
    state.subScreen = null
    state.tab = 'tables'
    showToast(`${tid} 结清成功 · ${label} ${fmt(amount)}`)
  } else {
    closeOverlay()
    showToast(`已落库实收 ${label} ${fmt(amount)}`)
  }
}
// ---------- 0.6.4 销售业绩排行：打开"完整排行"时向后端取这一段的排行和每人每桌的明细 ----------
let rankSeq = 0
export async function loadTeamRank() {
  const key = state.bossRange
  const seq = ++rankSeq
  const r = await Api.getTeamRank(key === 'week' || key === 'month' ? key : 'today', key === 'yesterday' ? { back: 1 } : {})
  if (seq !== rankSeq || state.bossRange !== key) return
  ;(state as any).teamRank = {
    key, bookedTables: r.bookedTables || 0,
    // 两个合计用后端算好的（钱只认后端的数，不在前端拿每个人的再加一遍）
    totalAmt: yuan(r.totalAmount), totalSales: yuan(r.totalSales),
    staff: (r.staff || []).map((p) => ({
      uid: p.userId, name: p.name, short: String(p.name || '').slice(-1), amt: yuan(p.amount), salesAmt: yuan(p.salesAmount), orders: p.orderCount || 0,
      topupAmt: yuan(p.topupAmount), books: p.bookedTables || 0,
      bills: (p.bills || []).map((b) => ({
        kind: b.kind, table: b.tableNo, time: b.at ? hhmm(b.at) : '', pay: b.payText || '', qr: !!b.selfOrder,
        amt: yuan(b.amount), salesAmt: yuan(b.salesAmount), topupAmt: yuan(b.topupAmount), cardPaid: yuan(b.cardPaid), diffNote: b.note || '', comm: b.commission == null ? null : yuan(b.commission),
        // 每行写的是折前的价（后端的 salesAmount；充卡那一行就是充的本金）；扣卡消费那一条写这一样扣了多少卡。提成：没有"看账和提成"权限的人后端回空，这里保留空（界面上就不出提成那一列）
        items: (b.items || []).map((i: any) => ({ name: i.name, qty: i.quantity, price: yuan(i.tag === '赠' ? 0 : b.kind === 'member_spend' ? (i.cardPaid != null ? i.cardPaid : i.salesAmount) : (i.salesAmount != null ? i.salesAmount : i.amount)), /* 送的那一行照母本写 ¥0 */ comm: i.commission == null ? null : yuan(i.commission), isTopup: !!i.topup, tag: i.tag || '' })),
      })),
    })),
  }
}

// ---------- 0.6.1 会员储值（界面在 overlays/MemberSheet.vue、logic/member63.ts）----------
const cardOf = (c: any) => ({ id: c.id, phone: c.phone, name: c.name || '', principal: yuan(c.principalBalance), gift: yuan(c.giftBalance), balance: yuan(c.balance), totalTopup: yuan(c.totalTopup) })
export function memberReady() {
  if (!me.modules.includes('member')) { showToast('这家店还没开通会员储值', true); return false }
  if ((me.perms as any).canCash === false) { showToast('会员储值要能经手现金，请交给吧台', true); return false }
  return true
}
// 结账页能不能直接扣卡：有没核销的团购套餐、联台一起结、定金比消费多这三种先照原来的路办
export function memberPayAllowed() {
  if (P.info && P.info.setDue > 0) { showToast('请先核销团购套餐券', true); return false }
  if (P.link && state.checkout.includeLinked) { showToast('联台一起结的，先用别的方式收；要扣卡请改成"仅结本桌"', true); return false }
  if (state.checkout.splitMode) { showToast('按品分账先用别的方式收', true); return false }
  if (!P.info || yuan(P.info.normalDue) <= 0) { showToast('这张单现在没有要收的钱', true); return false }
  return true
}
export async function memberSearch(q: string) {
  try { return (await Api.getMemberCards(q)).filter((c) => c.status === 0 || c.status == null).map(cardOf) } catch (e) { fail(e); return [] }
}
const topupRid = ridKeeper()
export async function memberTopupNow(f: { phone: string; name: string; principal: number; gift: number; method: string; staff?: string; table?: string }) {
  if (live.busy) return null
  if (!/^1\d{10}$/.test(f.phone)) { showToast('请填完整的 11 位手机号', true); return null }
  if (!(f.principal >= 1)) { showToast('充值金额至少 1 元', true); return null }
  live.busy = true
  try {
    await Api.memberTopup({ phone: f.phone, name: f.name || undefined, principal: fen(f.principal), gift: f.gift > 0 ? fen(f.gift) : undefined, payMethod: METHOD[f.method],
      // 0.6.4：充值算业绩。算给谁（选的那位员工，没选是操作的人）、在哪一桌充的（没有就是无桌散充）
      staffId: (f.staff && K.staffByName[f.staff]) || undefined, tableNo: f.table || undefined, requestId: topupRid.get() })
    topupRid.done()
    const c = await Api.findMemberCard(f.phone)
    if (state.role === 'boss') refreshBoard().catch(() => {})
    showToast(`充值成功 ${fmt(f.principal)}${f.gift > 0 ? ' · 送 ' + fmt(f.gift) : ''}${c ? ' · 余额 ' + fmt(yuan(c.balance)) : ''}`)
    return c ? cardOf(c) : null
  } catch (e: any) { if (e && e.code === Api.REQUEST_ID_REUSED) topupRid.done(); fail(e); return null } finally { live.busy = false }
}
// 充值流水（只列充值和撤回这两种，会员面板"充值流水"用）
export async function memberTxns(cardId: number) {
  try {
    return (await Api.getMemberTxns(cardId)).filter((t) => t.type === 1 || t.type === 4).map((t) => ({
      id: t.id, undo: t.type === 4, undone: !!t.undone, principal: yuan(t.principalDelta), gift: yuan(t.giftDelta), method: LABEL[t.payMethod as number] || '',
      at: t.operatedAt ? hhmmOn(t.operatedAt) : '', staff: t.staffName || t.who || '', table: t.tableNo || '',
    }))
  } catch (e) { fail(e); return [] }
}
// 能不能撤回充值：跟后端一个口径——能经手现金，并且有退款权限
export const memberCanUndo = () => (me.perms as any).canCash !== false && !!me.perms.canRefund
const undoRid = ridKeeper()
// 撤回一笔充值。成了回这张卡最新的样子（余额变了）；看板上的今日充值、业绩排行跟着重取
export async function memberUndoNow(txnId: number, phone: string) {
  if (live.busy) return null
  live.busy = true
  try {
    await Api.memberTopupUndo(txnId, '前台撤回', undoRid.get()); undoRid.done()
    const c = await Api.findMemberCard(phone)
    if (state.role === 'boss') { refreshBoard().catch(() => {}); if ((state as any).teamRank) loadTeamRank().catch(() => {}) }
    showToast('这笔充值已撤回，业绩和提成已冲回')
    return c ? cardOf(c) : null
  } catch (e: any) { if (e && e.code === Api.REQUEST_ID_REUSED) undoRid.done(); fail(e); return null } finally { live.busy = false }
}
// 现在在座的桌号（会员充值"关联桌号"的选项）
export const seatedTableNos = () => state.tables.filter((t: any) => t.subBills && t.subBills.length && t.status !== 'empty' && t.status !== 'reserved' && t.status !== 'pending_clear').map((t: any) => t.id)
// 这张单是这张桌上的第几张（待收现金"看账单"要切到对应的搭台子单）
export const subIdxOfOrder = (tid: string, orderId: number) => Math.max(0, (K.ordersByNo[tid] || []).findIndex((o: any) => o.id === orderId))

const memberRid = ridKeeper()
export async function memberPayNow(cardId: number, amountYuan: number) {
  if (live.busy) return
  const tid = state.activeTableId
  live.busy = true
  try {
    await Api.memberPay(P.orderId, cardId, fen(amountYuan), true, memberRid.get()); memberRid.done()
    await afterMoney(tid, '会员卡', amountYuan)
  } catch (e: any) { if (e && e.code === Api.REQUEST_ID_REUSED) memberRid.done(); fail(e); loadPay().catch(() => {}) } finally { live.busy = false }
}

const splitRid = ridKeeper()
// 按品分账：勾的那几样付掉，付完回桌台详情（还有没付的）或者结清
async function paySplit(label: string, ch: string) {
  const tid = state.activeTableId
  const t = state.tables.find((x: any) => x.id === tid)
  const picked = t.subBills[state.activeSubBillIdx].items.filter((i: any) => state.checkout.splitSelected.includes(i.uid) && !i.gifted && !i.paidOnline && !i.isGroupPkg)
  if (!picked.length) return showToast('请先勾选要分账结算的酒水', true)
  live.busy = true
  try {
    const method = METHOD[ch]
    const id = await Api.payItems(P.orderId, method, picked.map((i: any) => i._id), splitRid.get())
    splitRid.done()
    if (method !== METHOD.cash) await Api.fakeConfirm(id, method)
    const got = picked.reduce((s: number, i: any) => s + i.price * i.qty, 0)
    state.checkout.splitMode = false; state.checkout.splitSelected = []
    await loadPay()
    await refreshTables()
    closeOverlay()
    state.subScreen = null
    if (P.info.status === 1) { state.tab = 'tables'; showToast(`${tid} 结清成功 · ${label}`) }
    else { state.activeTableId = tid; state.selectedItemUid = null; openOverlay('TableDetailSheet', {}); showToast(`已分账收款 ${label} ${fmt(Math.min(got, yuan(P.info.paid)))}`) }
  } catch (e) {
    if (e && e.code === Api.REQUEST_ID_REUSED) splitRid.done()
    fail(e)
    loadPay().catch(() => {})
  } finally { live.busy = false }
}
export async function payNormal(label: string, ch: string, due: number) {
  if (live.busy) return
  if (state.checkout.splitMode) return paySplit(label, ch)
  const tid = state.activeTableId
  if (P.info && P.info.setDue > 0) return showToast('请先核销团购套餐券', true)
  live.busy = true
  try {
    if (P.link && state.checkout.includeLinked) {
      // 联台一起结：两张单各收各还差的（两笔，各记各的单）。先收联着的那一桌，再收这一桌
      const other = Math.max(0, yuan(P.link.normalDue)), mine = Math.max(0, yuan(P.info.normalDue))
      if (P.link.setDue > 0) { live.busy = false; return showToast('联着的那一桌有团购套餐没核销，先到那一桌处理', true) }
      let back = 0
      if (overDeposit(P.link) > 0) back += yuan(await Api.settleDeposit(P.linkId, true))
      else if (other > 0) await collectFor(P.linkId, ch, other)
      else if (P.link.remaining === 0) await Api.settle(P.linkId, true).catch(() => {})
      if (overDeposit(P.info) > 0) back += yuan(await Api.settleDeposit(P.orderId, true))
      else if (mine > 0) await collect(ch, mine)
      if (back > 0) showToast(`定金多出的 ${fmt(back)} 退还客人`)
    } else if (P.info.deposit > 0 && P.info.remaining < 0) {
      // 定金比消费多：结清，多的那一截退回去
      const back = yuan(await Api.settleDeposit(P.orderId, true))
      await loadPay(); await refreshTables()
      closeOverlay(); state.subScreen = null; state.tab = 'tables'
      live.busy = false
      return showToast(`${tid} 结清成功 · 定金多出的 ${fmt(back)} 退还客人`)
    } else if (due > 0) await collect(ch, due)
    await afterMoney(tid, label, due)
  } catch (e) {
    if (e && e.code === Api.REQUEST_ID_REUSED) payRid.done()
    fail(e)
    loadPay().catch(() => {})
  } finally { live.busy = false }
}
// 分开收：先收一部分，落在后端这张单上
export async function recordPartialTender(label: string, ch: string, maxDue: number) {
  if (live.busy) return
  const v = Math.min(maxDue, Math.max(0, Number(tmp.splitTenderVal) || 0))
  if (v <= 0) return
  const tid = state.activeTableId
  live.busy = true
  try {
    await collect(ch === 'cash' ? 'cash' : 'wx', v)
    await afterMoney(tid, label, v)
  } catch (e) {
    if (e && e.code === Api.REQUEST_ID_REUSED) payRid.done()
    fail(e)
    loadPay().catch(() => {})
  } finally { live.busy = false }
}

// ---------- 桌台详情里对一样酒做的事 ----------
const activeItem = (itemUid: string) => {
  const t = state.tables.find((x: any) => x.id === state.activeTableId)
  const sb = t && t.subBills[state.activeSubBillIdx]
  const it = sb && sb.items.find((i: any) => i.uid === itemUid)
  // "取存酒"那一行不是单上的酒：对它做不了再来一杯、退品这些事，喝完到酒柜黑卡上登记
  if (it && it._wine) { showToast('这是存酒：喝完剩多少，到"更多 → 数字酒柜"里登记', true); return { t, it: null } }
  return { t, it }
}
const reshow = () => { state.selectedItemUid = null; if (!ui.overlay || ui.overlay.name !== 'TableDetailSheet') openOverlay('TableDetailSheet', {}) }

// +1 再来一杯：同一款、沿用原来的规格，下成新的一轮
const againRid = ridKeeper()
export async function reorderOneMore(itemUid: string) {
  if (live.busy) return
  const { t, it } = activeItem(itemUid)
  const o = t && ord(t.id)
  if (!it || !o) return
  const m = K.productById[it._pid]
  if (!m) return showToast('这款酒已经不在酒单上了', true)
  const had = String(it.spec || '').split(' · ')
  const specs = (m._specs || []).map((g: any) => ({ group: g.name, option: (g.options.find((op: any) => had.includes(op.name)) || g.options[0]).name }))
  live.busy = true
  try {
    await Api.placeOrder(o.id, [{ productId: it._pid, quantity: 1, specs }], undefined, againRid.get())
    againRid.done()
    await refreshTables()
    reshow()
    showToast(`已续单：${it.name} ×1`)
  } catch (e) { if (e && e.code === Api.REQUEST_ID_REUSED) againRid.done(); fail(e) } finally { live.busy = false }
}

// 赠酒：整行送掉。超了本班额度、没有赠送权限，后端会拦，照后端的话提示
const giftRid = ridKeeper()
export async function giftItem(itemUid: string) {
  if (live.busy) return
  const { it } = activeItem(itemUid)
  if (!it || it.gifted) return
  live.busy = true
  try {
    await Api.giftItem(it._id, it.qty, '赠酒', giftRid.get())
    giftRid.done()
    await refreshTables()
    reshow()
    const q = await Api.getGiftQuota().catch(() => null)
    showToast(q && q.left != null ? `已赠送 ${it.name} · 余赠额 ${fmt(yuan(q.left))}` : `已赠送 ${it.name}`)
  } catch (e) { if (e && e.code === Api.REQUEST_ID_REUSED) giftRid.done(); fail(e) } finally { live.busy = false }
}

// 退品：整行退掉，原因照面板上选的。已经付掉的那一行走原路退款（钱退回去、这一行退掉）
const voidRid = ridKeeper()
export async function confirmVoidOrRefund(itemUid: string, reason: string, isRefund: boolean) {
  if (live.busy) return
  const { it } = activeItem(itemUid)
  if (!it) return
  live.busy = true
  try {
    if (isRefund) {
      // 已经付掉的一行（客人扫码自付、按品分账付掉的）：钱原路退、这一行退掉
      const back = yuan(await Api.refundPaidItem(it._id, reason))
      await refreshTables()
      reshow()
      live.busy = false
      return showToast(`已原路退款 ${fmt(back)} · ${it.name} 已退 · 已记风控`, true)
    }
    await Api.voidItem(it._id, it.qty, reason, voidRid.get(), it.gifted ? 'gift' : 'charged')
    voidRid.done()
    await refreshTables()
    reshow()
    showToast(`已退品 ${it.name} · 已记风控`, true)
  } catch (e) { if (e && e.code === Api.REQUEST_ID_REUSED) voidRid.done(); fail(e) } finally { live.busy = false }
}

// 转台、并台、联台
export async function executeTableRelation(mode: string, targetId: string) {
  if (live.busy) return
  const srcId = state.activeTableId
  const o = ord(srcId)
  if (!o) return
  live.busy = true
  try {
    if (mode === 'transfer') {
      const dst = K.tableByNo[targetId]
      if (!dst) return
      await Api.moveOrder(o.id, dst.id)
    } else {
      const to = ord(targetId)
      if (!to) return
      if (mode === 'link') await Api.linkOrders(o.id, to.id)
      else await Api.mergeOrder(o.id, to.id)
    }
    await refreshTables()
    if (mode !== 'link') { state.activeTableId = targetId; state.activeSubBillIdx = 0 }
    reshow()
    showToast(mode === 'transfer' ? `已从 ${srcId} 转台至 ${targetId}` : mode === 'link' ? `${srcId} 与 ${targetId} 已建立双向联台` : `${srcId} 已并入 ${targetId}`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}

// ---------- 订单页 ----------
const LABEL: Record<number, string> = { 1: '微信支付', 2: '支付宝', 3: '现金', 4: '团购券', 5: '签单挂账' }
const CH: Record<number, string> = { 1: 'wx', 2: 'ali', 3: 'cash', 4: 'group', 5: 'credit' }
export async function refreshOrders() {
  const list = await Api.getClosedOrders()
  state.orders = list.filter((r) => r.kind === 'settle' && !r.reopened).map((r) => {
    const ms = r.methods || []
    const reversed = r.payAmount > 0 && r.refundAmount >= r.payAmount
    const credit = r.credit || 0
    if (credit) ms.push(5)
    const forfeit = r.reserveKind === 2
    return {
      id: 's' + r.settleId, _orderId: r.id, table: r.tableNo, time: hhmm(r.closedAt), staff: r.openedByName, tag: credit ? ((r as any).creditRepaid ? '签单已回' : '签单') : forfeit ? '没收定金' : '', reversed, _got: reversed ? 0 : yuan(r.amount - credit),
      total: yuan(reversed ? r.payAmount : r.amount),
      pay: ms.length > 1 ? '混合支付' : LABEL[ms[0]] || '未收款', channel: ms.length > 1 ? 'mix' : CH[ms[0]] || '',
      lines: forfeit ? [{ name: '预订爽约 · 没收定金', qty: 1, price: yuan(r.payAmount) }] : (r.lines || []).filter((l) => l.quantity > 0).map((l) => ({ name: l.name, qty: l.quantity, price: yuan(l.amount) / l.quantity })),
      // 明细加起来跟实结金额差多少：多出来的是优惠和抹零，少的是低消补差（订单详情里各补一行，让明细之和等于实结）
      _gap: forfeit ? 0 : yuan((r.lines || []).filter((l) => l.quantity > 0).reduce((s, l) => s + l.amount, 0) - r.payAmount),
    }
  })
}

const methodRid = ridKeeper()
export async function changeOrderChannel(oid: string, newCh: string, newLabel: string) {
  const o = state.orders.find((x: any) => x.id === oid)
  if (!o || o.reversed || o.channel === newCh || live.busy) return
  live.busy = true
  try {
    const info = await Api.getPayInfo(o._orderId)
    const got = (info.payments || []).filter((p: any) => p.status === 1 && p.method !== 4)
    if (got.length !== 1) return showToast('这张单分了几笔收，不能整单改收款方式', true)
    await Api.changePayMethod(got[0].id, METHOD[newCh], methodRid.get())
    methodRid.done()
    await refreshOrders()
    showToast(`已改为 ${newLabel} · 渠道与现金账同步修正`)
  } catch (e) { if (e && e.code === Api.REQUEST_ID_REUSED) methodRid.done(); fail(e) } finally { live.busy = false }
}

const reverseRid = ridKeeper()
export async function reverseOrderInPlace(oid: string) {
  const o = state.orders.find((x: any) => x.id === oid)
  if (!o || o.reversed || live.busy) return
  live.busy = true
  try {
    const back = await Api.refundAll(o._orderId, '原位全退冲回', reverseRid.get())
    reverseRid.done()
    await refreshOrders()
    closeOverlay()
    showToast(`已原位冲回 ${fmt(yuan(back))} · 渠道实收已扣减`, true)
  } catch (e) { if (e && e.code === Api.REQUEST_ID_REUSED) reverseRid.done(); fail(e) } finally { live.busy = false }
}

// ---------- 签单挂账 ----------
const md = (ms: number) => { const d = new Date(ms); return String(d.getMonth() + 1).padStart(2, '0') + '-' + String(d.getDate()).padStart(2, '0') + ' ' + hhmm(ms) }
export async function refreshCredit() {
  const list = await Api.getCreditList()
  state.creditTabs = list.map((c) => ({ id: 'c' + c.id, _id: c.id, signer: c.signer, table: c.tableNo, amt: yuan(c.amount), time: md(c.signedAt), note: c.note || '台面签单挂账', settled: c.settled }))
}
export async function openCreditSignerModal(due: number) {
  if (state.checkout.splitMode) return showToast('按品分账的不能签单：先退出分账', true)
  if (P.info && P.info.setDue > 0) return showToast('团购套餐不可签单，请先核销团购券', true)
  if (P.link && state.checkout.includeLinked) return showToast('联台合并结账时不能签单：先点"已合并"取消合并，逐桌签单', true)
  if (due <= 0) return showToast('这张单没有要签的钱', true)
  // 谁签的：以前签过单的人，加上"老板本人"。（签单人的名单以后放到门店设置里维护）
  const had = await Api.getCreditSigners().catch(() => [] as string[])
  const signers = [...had.filter((x) => x !== '老板本人'), '老板本人']
  openOverlay('CreditSignerModal', { due, signers })
}
const creditRid = ridKeeper()
export async function commitCreditTab(signer: string) {
  if (live.busy) return
  const tid = state.activeTableId
  live.busy = true
  try {
    await Api.signCredit(P.orderId, signer, '台面签单挂账', creditRid.get(), true)
    creditRid.done()
    await refreshTables()
    closeOverlay()
    state.subScreen = null
    state.tab = 'tables'
    showToast(`${tid} 已挂账至 ${signer} · 不计入今日实收`)
  } catch (e) { if (e && e.code === Api.REQUEST_ID_REUSED) creditRid.done(); fail(e); loadPay().catch(() => {}) } finally { live.busy = false }
}
const repayRid = ridKeeper()
export async function settleCreditTab(cid: string) {
  const c = state.creditTabs.find((x: any) => x.id === cid)
  if (!c || c.settled || live.busy) return
  live.busy = true
  try {
    // 回款用什么收的：账本上选的（微信、支付宝、现金），默认微信
    const how = ['wx', 'ali', 'cash'].includes(state.creditRepayCh) ? state.creditRepayCh : 'wx'
    await Api.repayCredit(c._id, (METHOD as any)[how], repayRid.get())
    repayRid.done()
    await Promise.all([refreshCredit(), refreshBoard()])
    showToast(`${c.signer} 签单 ${fmt(c.amt)} 已回款（${how === 'cash' ? '现金' : how === 'ali' ? '支付宝' : '微信'}）· 并入今日实收和业绩`)
  } catch (e) { if (e && e.code === Api.REQUEST_ID_REUSED) repayRid.done(); fail(e) } finally { live.busy = false }
}

// 换到哪一格，就把那一格的数取一遍
watch(() => state.tab, (tab) => {
  if (!live.on || !live.ready) return
  if (tab === 'orders') refreshOrders().catch(fail)
  else if (tab === 'tables') refreshTables().catch(fail)
  else if (tab === 'dashboard') refreshBoard().catch(fail)
  else if (tab === 'more') { refreshMore().catch(fail); if (state.role === 'boss') refreshBoard().catch(() => {}) } // 0.6.1：老板经营账本（支出、签单未回、风控）挪到更多页了，进来时一起取
})

// ---------- 老板看板 ----------
// 实收、单数、各渠道、走势：/bar/work/pulse（今晚、本周、本月各取一次）；团队业绩、赠送：老板工作台；
// 风控：今天的退单、赠送、退款；热销前三：出品统计；副驾的两条提醒是照规则算的（不是大模型）。
const hm = (ms: number) => hhmm(ms)
// 小柱子右边那一句：照近几期的数实话实说（母本那几句"月度新高"是演示用的写死的话）
function streakOf(r: number[]) {
  if (!r || r.length < 2) return ''
  const unit = r.length === 7 ? '晚' : r.length === 5 ? '周' : '月'
  let up = 0, down = 0
  for (let i = r.length - 1; i > 0 && r[i] > r[i - 1]; i--) up++
  for (let i = r.length - 1; i > 0 && r[i] < r[i - 1]; i--) down++
  const head = `近 ${r.length} ${unit}`
  if (up >= 2) return `${head}：连续 ${up} ${unit}走高`
  if (down >= 2) return `${head}：连续 ${down} ${unit}回落`
  if (r[r.length - 1] >= Math.max(...r) && r[r.length - 1] > 0) return `${head}：这一${unit}最高`
  return `${head}：有起有落`
}
function pulseOf(p: any) {
  const ms = p.methods || {}
  let points = (p.points || []).map((x: any) => ({ t: x.label, rev: yuan(x.rev), orders: x.orders }))
  if (points.length === 1) points = [{ t: '', rev: 0, orders: 0 }, ...points] // 一个点画不成线：前面垫一个 0
  // 后端一天的走势现在最少给 5 个点（没营业也给）；这里只是万一没有点时垫两个 0，不写"现在"（看的不一定是今天）
  if (!points.length) points = [{ t: '', rev: 0, orders: 0 }, { t: '', rev: 0, orders: 0 }]
  // 6.3：母本的"实收"是微信、支付宝、现金、团购四路落袋的钱，会员扣卡单算一路（钱是充值那天进来的）。
  // 后端 pulse 的 rev、走势的点、基线、近几期都已经不含会员扣卡（一个口径）；营业额 = 实收 + 赠送 + 优惠 + 会员消费，页面自己加
  const cardSpend = yuan(p.memberSpend || 0)
  const bl: any = {}
  ;(p.baselines || []).forEach((b: any) => { bl[b.key] = { short: b.shortName, tag: b.tag, points: (b.points || []).map((x: number) => yuan(x)) } })
  const recent7 = (p.recent || []).map((x: number) => yuan(x))
  return {
    rev: yuan(p.rev), orders: p.orders, fixedDaily: yuan(p.fixed), expTotal: yuan(p.expense),
    cardSpend, cardTopup: yuan(p.memberTopup || 0), gift: yuan(p.giftAmount || 0), giftCnt: p.giftCount || 0, disc: yuan(p.discountAmount || 0),
    baselines: Object.keys(bl).length ? bl : undefined, recent7: recent7.length ? recent7 : undefined, streakText: streakOf(recent7),
    team: p.staff ? p.staff.map((x: any) => ({ name: x.name, short: String(x.name || '').slice(-1), amt: yuan(x.amount), orders: x.orderCount || 0 })) : undefined,
    // 今晚这一段才有：这一班跨了几天没交、营业过几个晚上、今晚最晚一张单几点结的（打烊战报用）
    staleDays: p.staleDays || 0, nights: p.nights || 0, lastSettleAt: p.lastSettleAt ? hhmm(p.lastSettleAt) : '',
    wxRev: yuan(ms['1']), aliRev: yuan(ms['2']), cashRev: yuan(ms['3']), groupRev: yuan(ms['4']), points,
  }
}
// 风控日志的每一行：退单、赠送、退款（log），加上改收款方式、签单、预订取消、盲盘交班（audit）。tm 是怎么写时刻：
// 今天的只写几点，翻到一周、一个月的前面带上几月几号
function riskLogs(log: any, audit: any[], tm: (ms: number) => string) {
  const logs: any[] = []
  if (log) {
    Api.mergeAdjusts(log.adjusts || []).forEach((a: any) => logs.push({
      at: a.operatedAt, type: a.type === Api.ADJUST_GIFT ? 'gift' : 'void',
      title: `${a.tableNo} ${a.type === Api.ADJUST_GIFT ? '赠酒' : '退品'} · ${a.productName}${a.quantity > 1 ? ' ×' + a.quantity : ''} ${fmt(yuan(a.amount))}`,
      sub: `原因：${a.reason || '没写'} · ${a.operatorName} · ${tm(a.operatedAt)}`,
    }))
    ;(log.refunds || []).forEach((r: any) => logs.push({
      at: r.refundedAt, type: 'void',
      title: `${r.tableNo} 退款 · ${LABEL[r.method] || ''} ${fmt(yuan(r.amount))}`,
      sub: `原因：${r.reason || '没写'} · ${r.refundedByName} · ${tm(r.refundedAt)}`,
    }))
  }
  ;(audit || []).forEach((a: any) => {
    const at = a.at || 0, t = at ? tm(at) : ''
    if (a.kind === 'method') logs.push({ at, type: 'void', title: `改收款方式 · ${fmt(yuan(a.amount))}`, sub: `${LABEL[a.fromMethod] || ''} → ${LABEL[a.toMethod] || ''} · ${a.who || ''} · ${t}` })
    else if (a.kind === 'credit') logs.push({ at, type: 'void', title: `${a.tableNo || ''} 签单挂账 · ${a.signer} ${fmt(yuan(a.amount))}`, sub: `${a.status === 1 ? '已回款' : a.status === 2 ? '已作废' : '未回款'} · 经手 ${a.who || ''} · ${t}` })
    else if (a.kind === 'reserve') logs.push({ at, type: 'void', title: `${a.tableNo || ''} 预订${a.status === 3 ? '爽约 · 没收定金' : '取消 · 退回定金'} ${fmt(yuan(a.amount))}`, sub: `${a.signer || ''} · ${a.who || ''} · ${t}` })
    else if (a.kind === 'topupUndo') logs.push({ at, type: 'void', title: `撤回会员充值 · ${a.signer || ''} ${fmt(yuan(a.amount))}`, sub: `${LABEL[a.fromMethod] || ''} · ${a.who || ''} · ${t}` })
    else if (a.kind === 'shift') logs.push({ at, type: 'shift', title: `交班盲盘${a.pending ? '（待验收）' : ''} · 现金差额 ${fmt(yuan(a.amount))}`, sub: `实点 ${fmt(yuan(a.cashCounted))} · ${a.who || ''} · ${t}` })
  })
  return logs.sort((a, b) => b.at - a.at)
}

// ---------- 看板翻到别的时间段（2026-12-10 用户要的：今日、昨日、本周、上周、本月、上月、自定义按天按周按月）----------
// 原型只有今晚、本周、本月三段，而且切了以后下面几块还是今晚的。真数据下改成：选了哪一段，实收、走势、支出、热销前三、
// 团队业绩、风控日志都是那一段的；说"现在"的几样（经营副驾、打烊战报）只在今日出。
// 今日照旧走 refreshBoard；别的段的数放在 state.dashboardData[段] 和 state.boardExtra 里。
const BOARD_Q: Record<string, { range: 'today' | 'week' | 'month'; back?: number; date?: string }> = {
  yesterday: { range: 'today', back: 1 }, week: { range: 'week' }, lastweek: { range: 'week', back: 1 }, month: { range: 'month' }, lastmonth: { range: 'month', back: 1 },
}
const dayStr = (a: any) => (Array.isArray(a) ? `${a[0]}-${String(a[1]).padStart(2, '0')}-${String(a[2]).padStart(2, '0')}` : String(a || '').slice(0, 10))
const mdOf = (d: string) => { const a = d.split('-'); return `${Number(a[1])}月${Number(a[2])}日` }
let boardSeq = 0
export async function setBossRange(id: string) {
  const prev = state.bossRange
  state.bossRange = id
  state.pulseTooltipIdx = null
  // 切回今日：先把手上今天的数摆出来，同时重新取一遍（看别的段的这一会儿可能又收了钱）
  if (id === 'today') { state.boardExtra = null; refreshBoard().catch(() => {}); return }
  // 取不到：退回刚才看的那一段，别停在"正在取数…"上
  try { await loadBoardRange() } catch (e: any) {
    showToast((e && e.message) || '这一段的数取不到', true)
    if (state.bossRange === id && !(state.boardExtra && state.boardExtra.key === id)) { state.bossRange = prev === id ? 'today' : prev; if (state.bossRange === 'today') state.boardExtra = null }
  }
}
/** "自定义"面板点了查看：mode 是 day、week、month，date 是那一段里的任意一天 */
export async function applyBoardCustom(mode: string, date: string) {
  state.bossCustom = { mode, date }
  closeOverlay()
  await setBossRange('custom')
}
async function loadBoardRange() {
  const id = state.bossRange
  if (id === 'today') return
  const c = state.bossCustom
  const q = id === 'custom' ? { range: (c.mode === 'day' ? 'today' : c.mode) as 'today' | 'week' | 'month', date: c.date } : BOARD_Q[id]
  if (!q || (id === 'custom' && !c.date)) return
  const seq = ++boardSeq
  const stale = () => seq !== boardSeq || state.bossRange !== id // 等数的时候又切到别的段了：这一次的不要了
  const p: any = await Api.getPulse(q.range, { date: q.date, back: q.back })
  if (stale()) return
  const from = dayStr(p.from), to = dayStr(p.to)
  const kind = q.range === 'today' ? 'day' : q.range
  const label = kind === 'day' ? mdOf(from) : kind === 'week' ? `${mdOf(from)} – ${mdOf(to)}` : `${Number(from.slice(0, 4))}年${Number(from.slice(5, 7))}月`
  const months = from.slice(0, 7) === to.slice(0, 7) ? [from.slice(0, 7)] : [from.slice(0, 7), to.slice(0, 7)]
  const books = me.modules.includes('ledger') && me.perms.canSeeBooks
  const [out, log, audit, ...ents] = await Promise.all([
    me.modules.includes('output') ? Api.getOutputBoard(kind === 'month' ? { range: 'month', month: from.slice(0, 7) } : { range: kind, date: from }).catch(() => null) : null,
    Api.getRangeLog(from, to).catch(() => null),
    Api.getAudit(from, to).catch(() => [] as any[]),
    ...(books ? months.map((m) => Api.getLedgerEntries(m).catch(() => [] as any[])) : []),
  ])
  if (stale()) return
  const many = from !== to
  const tm = (ms: number) => { if (!many) return hm(ms); const d = new Date(ms); return `${d.getMonth() + 1}/${d.getDate()} ${hm(ms)}` }
  state.dashboardData = { ...state.dashboardData, [id]: pulseOf(p) }
  state.boardExtra = {
    key: id, label, from, to,
    hot: ((out && (out as any).products) || []).filter((r: any) => r.quantity > 0).slice(0, 3).map((r: any) => ({ id: r.id, name: r.name, sales: r.quantity })),
    team: (p.staff || []).slice(0, 3).map((x: any) => ({ name: x.name, text: fmt(yuan(x.amount)), off: false })),
    logs: riskLogs(log, audit as any[], tm),
    gift: yuan((log && (log as any).giftAmount) || 0),
    fixed: yuan(p.fixed || 0),
    expenses: ([] as any[]).concat(...(ents as any[])).filter((e: any) => !e.removed && e.date >= from && e.date <= to)
      .sort((a: any, b: any) => (b.spentAt || 0) - (a.spentAt || 0))
      .map((e: any) => ({ id: e.source + e.id, cat: EXPENSE_NAME[e.key] || e.key, amt: yuan(e.amount), note: e.note || '', staff: e.spentByName || '', day: many ? mdOf(e.date) : '', isCash: e.source === 'cash' })),
  }
}

// ---------- 6.3 存酒到期唤醒（界面在 logic/board63.ts 和 overlays/Locker*）----------
// 后端按手机号一位客人一行（/bar/wine/wake-list）；页面要的是一瓶一行、按 tail 合并，这里摊开。
// tail 用的是整个手机号（同一位客人一样、不同客人不一样），动作都拿它找人
const WAKE: { byTail: Record<string, Api.WakeGuest> } = { byTail: {} }
export async function loadWakeList() {
  if (state.wakeHidden) return
  const list = await Api.getWakeList()
  WAKE.byTail = {}
  const rows: any[] = [], reminded: Record<string, string> = {}
  list.forEach((g) => {
    WAKE.byTail[g.phone] = g
    if (g.segment === 'woke') reminded[g.phone] = 'wx'
    const note = K.prefByTail[g.phone.slice(-4)]
    g.wines.forEach((w) => rows.push({
      slot: w.locker || '未编号', occupied: true, guest: g.name || '客人', phone: g.phone, tail: g.phone, wine: w.productName,
      remain: Math.max(1, Math.round((w.remain || 0) / 10)), expireDays: w.daysLeft, pref: (note && note.pref) || '', staff: '', _id: w.id,
    }))
  })
  state.wakeLockers = rows
  state.lockerRemindedGuests = reminded
}
const wakeBusy = async (fn: () => Promise<void>) => { if (live.busy) return; live.busy = true; try { await fn() } catch (e) { fail(e) } finally { live.busy = false } }
// 续期：这位客人过期的那几瓶各延 days 天（后端只许店主延，别人点会照后端的话报错）
export function extendGuestLockers(tail: string, days: number) {
  return wakeBusy(async () => {
    const g = WAKE.byTail[tail]
    // 过了今天才算过期（跟后端一个口径：今天到期的不算）
    const ids = g ? g.wines.filter((w) => w.daysLeft < 0).map((w) => w.id) : []
    if (!ids.length) { showToast('这位客人没有过期的酒了', true); return }
    // 续之前先把这几瓶记下来：续完它们就不在临期名单里了，详情面板要拿着它们写"已续 N 天"的话术
    const bottles = (state.wakeLockers || []).filter((l: any) => l.tail === tail && ids.includes(l._id)).map((l: any) => ({ ...l, expireDays: days }))
    await Api.extendWineBatch(ids, days)
    await loadWakeList()
    const name = (g && g.name) || '客人'
    // 换到这位客人的详情（续期小弹层跟着关掉），话术变成"刚帮你续了 N 天"
    if (bottles.length) openOverlay('LockerGuestDetailSheet', { g: { tail, phone: tail, guest: name, short: String(name).slice(0, 1), staff: '', lastSpend: 0, pref: bottles[0].pref || '', bottles, minDays: days, extended: true, extendedDays: days } })
    showToast(`已为 ${name} 续期 ${days} 天，可顺手复制微信人话通知 TA`)
  })
}
export function batchRenewExpired(days: number) {
  return wakeBusy(async () => {
    const ids = Object.values(WAKE.byTail).flatMap((g) => g.wines.filter((w) => w.daysLeft < 0).map((w) => w.id))
    if (!ids.length) { showToast('没有过期的酒', true); return }
    await Api.extendWineBatch(ids, days)
    await loadWakeList()
    showToast(`过期的 ${ids.length} 瓶都续了 ${days} 天`)
  })
}
// 复制了话术去微信发：记一条，3 天之内这位客人归到"已唤醒"
// how：'wx' 复制了微信话术（后端的渠道 3），'call' 打了电话（渠道 1）
export function markGuestWake(tail: string, how: string) {
  return wakeBusy(async () => {
    await Api.wakeMark(tail, how === 'call' ? 1 : 3)
    state.lockerRemindedGuests = { ...state.lockerRemindedGuests, [tail]: how === 'call' ? 'call' : 'wx' }
  })
}
// 发短信：短信通道还没开通（要买通道、要花钱），后端会回"短信还没开通"，照它的话提示，不假装发了
export function sendGuestWakeSms(tail: string) {
  return wakeBusy(async () => { await Api.wakeMark(tail, 2); state.lockerRemindedGuests = { ...state.lockerRemindedGuests, [tail]: 'sms' } })
}
export function batchSmsLockerTab(_tab: string, tails: string[]) {
  return wakeBusy(async () => { for (const t of tails || []) await Api.wakeMark(t, 2); await loadWakeList() })
}
export function setSmsAutoFallback(_on: boolean) {
  state.smsAutoFallback = false
  showToast('短信还没开通，自动短信先开不了', true)
}

export async function refreshBoard() {
  // 本周、本月哪一段取不到，那一段先空着，不连累今晚的数
  const none = { rev: 0, orders: 0, methods: {}, points: [], expense: 0, fixed: 0 } as any
  const seq = ++boardSeqAll
  const [t, w, m, boss] = await Promise.all([Api.getPulse('today'), Api.getPulse('week').catch(() => none), Api.getPulse('month').catch(() => none), Api.getWorkBoss()])
  if (seq !== boardSeqAll) return
  state.dashboardData = { ...state.dashboardData, today: pulseOf(t), week: pulseOf(w), month: pulseOf(m) }
  state.pulseTooltipIdx = null
  // 团队业绩：只列今晚真有业绩的人，卖得多的在前，最多三个（Gemini 拍板：不列没开张的，"休假"不要，不做排班）
  state.teamPerf = (boss.staff || []).filter((s: any) => s.amount > 0 && s.userId !== 0).sort((a: any, b: any) => b.amount - a.amount).slice(0, 3).map((s: any) => ({ name: s.name, text: fmt(yuan(s.amount)), off: false }))
  state.shift.giftQuotaUsed = yuan(boss.giftAmount)
  // 下面几样各取各的，哪样取不到（没开通、没权限）就空着，不连累别的
  const [log, out, wines, entries, audit] = await Promise.all([
    Api.getDayLog().catch(() => null),
    me.modules.includes('output') ? Api.getOutputBoard('today').catch(() => null) : null,
    me.modules.includes('wine') ? Api.getWineList().catch(() => null) : null,
    me.modules.includes('ledger') && me.perms.canSeeBooks ? Api.getLedgerEntries().catch(() => null) : null,
    Api.getAudit().catch(() => [] as any[]),
  ])
  if (seq !== boardSeqAll) return
  state.auditLogs = riskLogs(log, audit, hm)
  const sold: Record<number, number> = {}
  if (out) (out.products || []).forEach((r: any) => { sold[r.id] = r.quantity })
  state.menu.forEach((x: any) => { x.sales = sold[x._id] || 0 })
  if (entries) {
    // 营业日后端回的是 [年, 月, 日]，记账明细里的日期是 '2026-12-09' 这样的字：先换成同一种再比
    // （Gemini 验收第 6 项：以前两样对不上，今天的零散支出一笔都不显示）
    const bd: any = t.bizDate
    const today = Array.isArray(bd) ? `${bd[0]}-${String(bd[1]).padStart(2, '0')}-${String(bd[2]).padStart(2, '0')}` : String(bd || '')
    state.expenses = entries.filter((e: any) => !e.removed && e.date === today).map((e: any) => ({
      id: e.source + e.id, cat: EXPENSE_NAME[e.key] || e.key, amt: yuan(e.amount), note: e.note || '', staff: e.spentByName || '', time: hm(e.spentAt), isCash: e.source === 'cash',
    }))
  }
  // 副驾：照规则出的两条提醒
  const tips: any[] = []
  const best = [...state.menu].filter((x: any) => x.sales > 0).sort((a: any, b: any) => b.sales - a.sales)[0]
  if (best) tips.push({ kind: 'feature', text: `《${best.name}》今晚卖得最好（${best.sales} 份），建议置顶客人酒单`, menuId: best.id })
  const soon = wines ? (wines.list || []).filter((x: any) => !x.expired && x.daysLeft <= 7).sort((a: any, b: any) => a.daysLeft - b.daysLeft)[0] : null
  if (soon) tips.push({
    kind: 'copy', text: `${soon.locker ? soon.locker + ' ' : ''}${soon.customerName}《${soon.productName}》${soon.daysLeft} 天后到期，可发微醺唤醒问候`,
    copy: `${soon.customerName}您好，您存在${me.shopName}的《${soon.productName}》还有 ${soon.daysLeft} 天到期，这几天有空过来喝一杯呀～`,
  })
  state.copilot = tips
  refreshCredit().catch(() => { state.creditTabs = [] })
  if (state.bossRange !== 'today') loadBoardRange().catch(() => {})
  loadWakeList().catch(() => {})
}
const EXPENSE_NAME: Record<string, string> = { stock: '进货', fresh: '冰块水果', repair: '维修', other: '其他', rent: '房租', salary: '工资', utility: '水电', fixedOther: '其他固定', fee: '手续费' }

// ---------- 更多：交班盲盘、记一笔、存酒柜、提成 ----------
const SH = { id: 0, pendingId: 0, cashExpense: 0 }
const dayName = (bizDate: string) => { const a = String(bizDate || '').split('-'); return a.length === 3 ? `${Number(a[1])}月${Number(a[2])}日 营业班` : '营业班' }
export async function refreshShift() {
  const info = await Api.getBlindInfo()
  SH.id = info.shiftId || 0
  SH.pendingId = info.pendingId || 0
  SH.cashExpense = yuan(info.cashExpense)
  state.shift.name = dayName(info.bizDate || info.pendingBizDate || me.bizDate)
  state.shift.pettyCash = yuan(info.floatAmount)
  state.shift.cashRefunds = yuan(info.cashRefund)
  // 交了班不卡营业（Gemini 验收第 2 项）：这一班交了就结束，下一班收第一笔钱时自动开。
  // 原型的 shift.closed 是"交了、等验收、全店停着"，真数据下没有这个状态了，一直是假；
  // 等老板验收的交班单另记在 pendingAccept 上（看板上的红点、风控里的验收卡片看它）
  state.shift.closed = false
  state.shift.pendingAccept = !!info.pendingId
  state.shift.pendingCount = (info as any).pendingCount || (info.pendingId ? 1 : 0)
  // 等验收的那一张（最早的）：有交班权限的人看得到实点和差额
  if (state.shift.pendingAccept && me.perms.canShift) {
    const p = await Api.getPendingAccept().catch(() => null)
    if (p) { state.shift.actualCash = yuan(p.cashCounted); state.shift.diff = yuan(p.cashDiff); state.shift.closedAt = (p.bizDate ? dayName(p.bizDate).replace(' 营业班', '') + ' ' : '') + (p.closedAt ? hhmm(p.closedAt) : '') }
  }
}
export async function refreshMore() {
  await refreshShift()
  const jobs: Promise<any>[] = []
  // 本班现金支出：自己记的（有交班权限的是全班的）
  jobs.push(Api.getShiftCurrent().then((s: any) => {
    state.expenses = ((s && s.expenses) || []).filter((e: any) => !e.removedAt).map((e: any) => ({
      id: 'c' + e.id, cat: CASH_CAT[e.category] || '其他', amt: yuan(e.amount), note: e.note || '', staff: e.spentByName, time: hhmm(e.spentAt), isCash: true,
    }))
  }).catch(() => { state.expenses = [] }))
  if (me.modules.includes('wine') || me.modulesOff.includes('wine')) jobs.push(refreshLockers().catch(() => {}))
  if (me.modules.includes('perf')) jobs.push(refreshCommissions().catch(() => {}))
  jobs.push(refreshReservations().catch(() => {}))
  await Promise.all(jobs)
}
const CASH_CAT: Record<number, string> = { 1: '进货', 2: '冰块水果', 3: '维修', 4: '其他' }

export function openShiftCloseModal() {
  if (!SH.id) return showToast('现在没有开着的班（收下一笔钱时会自动开班）', true)
  const activeCnt = state.tables.filter((t: any) => ['occupied', 'precheck', 'claim'].includes(t.status)).length
  const clearCnt = state.tables.filter((t: any) => t.status === 'pending_clear').length
  tmp.blindCashInput = ''
  // 盲盘：应有现金不取、不给（后端也不回给店员）
  openOverlay('ShiftCloseModal', { activeCnt, clearCnt, cashExp: SH.cashExpense, expectedCash: 0 })
}
export async function commitBlindShift() {
  const actual = Number(tmp.blindCashInput)
  if (isNaN(actual) || tmp.blindCashInput === '' || actual < 0) return showToast('请输入实点现金金额', true)
  if (live.busy) return
  live.busy = true
  try {
    const diff = yuan(await Api.blindCloseShift(SH.id, fen(actual)))
    await refreshShift()
    closeOverlay()
    showToast(`交班完成 · 现金差额 ${fmt(diff)} · 交班单已留给老板验收`, diff !== 0)
  } catch (e) { fail(e); refreshShift().catch(() => {}) } finally { live.busy = false }
}
export async function acceptShiftAndOpenNew() {
  if (!SH.pendingId || live.busy) return
  live.busy = true
  try {
    // 验收只是老板签字留痕、消红点，不开班也不卡开班
    await Api.acceptShift(SH.pendingId)
    await refreshShift()
    if (!state.shift.pendingAccept) closeOverlay()
    showToast(state.shift.pendingAccept ? `已验收 · 还有 ${state.shift.pendingCount} 张交班单待验收` : '已验收交班单')
  } catch (e) { fail(e) } finally { live.busy = false }
}

const expRid = ridKeeper()
export async function commitAddExpense() {
  const amt = Number(tmp.expAmt) || 0
  if (amt <= 0 || live.busy) return
  live.busy = true
  try {
    // 类别：1 进货 2 冰块水果 3 维修 4 其他（面板上选的，默认其他）
    const cat = [1, 2, 3, 4].includes(Number(tmp.expCat)) ? Number(tmp.expCat) : 4
    await Api.addShiftExpense(fen(amt), cat, String(tmp.expNote || '').slice(0, 50) || undefined, expRid.get())
    expRid.done()
    await refreshMore()
    if (state.role === 'boss') refreshBoard().catch(() => {}) // 看板上的支出跟着变
    closeOverlay()
    showToast(`已记现金支出 ${fmt(amt)}`)
  } catch (e) { if (e && e.code === Api.REQUEST_ID_REUSED) expRid.done(); fail(e) } finally { live.busy = false }
}

// 存酒柜：原型是一格一格固定的柜子；后端的存酒是一瓶一条、柜号是随手填的字。存着的每一瓶是一格，最后留一格"新存"
export async function refreshLockers() {
  const [res, notes] = await Promise.all([Api.getWineList(), Api.getCustomerNotes().catch(() => null)])
  // 熟客小抄（口味）：黑卡上带出来。这里自己取一遍，不指望桌台那边先取过
  if (notes) { K.prefByTail = {}; notes.forEach((n: any) => { K.prefByTail[n.tail] = { name: n.name, pref: n.pref } }) }
  const seen: Record<string, number> = {}
  const list = (res.list || []).filter((w: any) => w.status === Api.WINE_STORED).map((w: any, i: number) => {
    let slot = w.locker || '未编号'
    seen[slot] = (seen[slot] || 0) + 1
    if (seen[slot] > 1) slot = `${slot}·${seen[slot]}`
    return {
      slot, occupied: true, inUseTable: w.inUseTableNo || null, _inUseOrderId: w.inUseOrderId || null, guest: w.customerName, phone: w.customerPhone || '', tail: w.phoneTail, wine: w.productName,
      remain: Math.round(w.remain / 10), expireDays: w.daysLeft, code: '1KB-' + (w.phoneTail || ''), pref: (K.prefByTail[w.phoneTail] || { pref: '' }).pref, _id: w.id, _remain: w.remain, _expireAt: w.expireAt, _expired: w.expired,
    }
  })
  if (!res.readonly) list.push({ slot: '新存', occupied: false, inUseTable: null })
  state.lockers = list
}
export function openNewLockerModal(slot: string, fromTable?: string) {
  tmp.nlGuest = ''; tmp.nlPhone = ''; tmp.nlWine = ''; tmp.nlRemain = 9; tmp.nlPref = ''
  if (fromTable) {
    // 从桌上顺手存：把这桌单上的整瓶酒名先填上
    const t = state.tables.find((x: any) => x.id === fromTable)
    const bottle = t && (t.subBills || []).flatMap((sb: any) => sb.items).find((i: any) => i.isBottle)
    if (bottle) tmp.nlWine = bottle.name
  }
  openOverlay('NewLockerModal', { slot, fromTable })
}
const storeRid = ridKeeper()
export async function commitNewLocker(slot: string) {
  if (live.busy) return
  const name = String(tmp.nlWine || '').trim(), guest = String(tmp.nlGuest || '').trim(), phone = String(tmp.nlPhone || '').trim()
  if (!name) return showToast('请填存的是什么酒', true)
  if (!guest) return showToast('请填客人怎么称呼', true)
  if (!/^1\d{10}$/.test(phone)) return showToast('请填 11 位手机号（取酒时核对）', true)
  const cheng = Math.min(10, Math.max(1, Math.round(Number(tmp.nlRemain) || 10)))
  live.busy = true
  try {
    await Api.storeWine({ productName: name, customerName: guest, customerPhone: phone, remain: cheng >= 10 ? 100 : cheng * 10, count: 1, locker: slot === '新存' || slot === '未编号' ? undefined : slot, requestId: storeRid.get() })
    storeRid.done()
    // 口味备注（选填）：记进这位客人的熟客小抄，下次开台填尾号、看黑卡都带出来
    const pref = String(tmp.nlPref || '').trim().slice(0, 60)
    if (pref) {
      await Api.saveCustomerNote({ tail: phone.slice(-4), name: guest, pref }).catch(() => {})
      K.prefByTail[phone.slice(-4)] = { name: guest, pref }
    }
    await refreshLockers()
    closeOverlay()
    showToast('已登记存酒')
  } catch (e) { if (e && e.code === Api.REQUEST_ID_REUSED) storeRid.done(); fail(e) } finally { live.busy = false }
}
export function openLockerCardModal(slot: string) {
  const l = state.lockers.find((x: any) => x.slot === slot)
  if (!l || !l.occupied) return
  tmp.verifyPhone = '' // 手机号要客人现报，不预填（后端核对）
  tmp.keepRemain = Math.max(1, l.remain - 2) // 取完还剩几成：先选上"少 2 成"（原型的做法），店员可以改
  openOverlay('LockerCardModal', { slot })
}
const takeRid = ridKeeper()
export async function pickUpLocker(slot: string, full: boolean) {
  const l = state.lockers.find((x: any) => x.slot === slot)
  if (!l || live.busy) return
  const phone = String(tmp.verifyPhone || '').trim()
  if (!/^1\d{10}$/.test(phone)) return showToast('请输入客人报的 11 位手机号', true)
  // 取酒留余量：取完以后还剩几成，店员在黑卡上点选（1 成到比现在少 1 成）；没选的照原型少 2 成、最少留 1 成
  const keep = Number(tmp.keepRemain)
  const after = full ? 0 : (keep >= 1 && keep < l.remain ? keep : Math.max(1, l.remain - 2)) * 10
  if (!full && after >= l._remain) return showToast('只剩 1 成了，请点"全部取完"', true)
  live.busy = true
  try {
    await Api.takeWine(l._id, after, phone, undefined, takeRid.get())
    takeRid.done()
    await refreshLockers()
    closeOverlay()
    showToast(full ? `${slot} 已核验全部取完` : `${slot} 已取酒 · 余 ${after / 10} 成继续存柜`)
  } catch (e) { if (e && e.code === Api.REQUEST_ID_REUSED) takeRid.done(); fail(e) } finally { live.busy = false }
}
export async function l_extend(slot: string) {
  const l = state.lockers.find((x: any) => x.slot === slot)
  if (!l || live.busy) return
  live.busy = true
  try {
    await Api.extendWine(l._id, 30, l._expireAt)
    await refreshLockers()
    showToast(`${slot} 已延期 30 天`)
  } catch (e) { fail(e) } finally { live.busy = false }
}
export function quickBottleCheckInFromTable(tid: string) {
  if (!me.modules.includes('wine')) return showToast('这家店没开通存酒', true)
  openNewLockerModal('新存', tid)
}

// 提成：一行一行（每次结清里记在我名下的每一样酒），退款扣回、反结账冲回各是一行负数
export async function refreshCommissions() {
  const lines = await Api.getPerfMineLines()
  state.commissions = lines.map((l) => ({
    item: l.kind === 'sale' ? `${l.name}${l.quantity > 1 ? ' ×' + l.quantity : ''}` : l.kind === 'refund' ? `退款扣回 · ${l.name || ''}` : '反结账冲回',
    table: l.tableNo, staff: me.nickname, time: l.at ? hhmm(l.at) : '',
    rule: l.kind !== 'sale' ? '扣回' : l.fixed ? '按份固定 · 已入账' : `${l.rateBp / 100}% · 已入账`,
    earn: yuan(l.commission),
  }))
}

export async function unlinkActiveTable() {
  const o = ord(state.activeTableId)
  if (!o || live.busy) return
  live.busy = true
  try { await Api.unlinkOrder(o.id); await refreshTables(); reshow(); showToast('已解除联台') } catch (e) { fail(e) } finally { live.busy = false }
}

// ---------- 搭台 ----------
async function tableOp(run: () => Promise<any>, done: string, after?: () => void) {
  if (live.busy) return
  live.busy = true
  try { await run(); await refreshTables(); if (after) after(); reshow(); showToast(done) } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}
export function addSubBill() {
  const tid = state.activeTableId, o = (K.ordersByNo[tid] || [])[0]
  if (!o) return
  return tableOp(() => Api.openSub(o.id), '已新增搭台子单', () => { const t = state.tables.find((x: any) => x.id === tid); state.activeSubBillIdx = t ? t.subBills.length - 1 : 0 })
}
export function mergeSubBills() {
  const tid = state.activeTableId, l = K.ordersByNo[tid] || []
  if (l.length < 2) return showToast('这桌没有搭台子单', true)
  return tableOp(() => Api.mergeSubs(l[0].id), '已合并全部搭台子单', () => { state.activeSubBillIdx = 0 })
}
export function removeEmptySubBill(idx: number) {
  const o = (K.ordersByNo[state.activeTableId] || [])[idx]
  if (!o) return
  return tableOp(() => Api.cancelOrder(o.id), '已撤除空搭台子单', () => { state.activeSubBillIdx = 0 })
}
// 单上的酒都付过了（按品分账、扫码已付、全送掉），应收是 0：直接结清，不用走一遍 ¥0 的结账
export async function finishAlreadyPaidSubBill() {
  const tid = state.activeTableId, o = ord(tid)
  if (!o || live.busy) return
  live.busy = true
  try {
    await Api.settle(o.id, true)
    await refreshTables()
    const t = state.tables.find((x: any) => x.id === tid)
    if (t && t.status !== 'pending_clear' && t.status !== 'empty' && t.subBills.length) { state.activeSubBillIdx = 0; reshow(); showToast(`${tid} 这一张子单已付清结束（其余搭台继续在座）`) }
    else { closeOverlay(); showToast(`${tid} 已结束，桌台恢复空台`) }
  } catch (e) { fail(e) } finally { live.busy = false }
}

// ---------- 叫起、催单、待买单、认领 ----------
async function itemOp(itemUid: string, run: (it: any) => Promise<any>, done: (it: any) => string, alert = false) {
  if (live.busy) return
  const { it } = activeItem(itemUid)
  if (!it) return
  live.busy = true
  try { await run(it); await refreshTables(); reshow(); showToast(done(it), alert) } catch (e) { fail(e) } finally { live.busy = false }
}
export const fireHeldItem = (itemUid: string) => itemOp(itemUid, (it) => Api.fireItem(it._id), (it) => `已叫起出品：${it.name}`)
export const rushItem = (itemUid: string) => itemOp(itemUid, (it) => Api.rushItem(it._id), (it) => `已催单：${it.name}`, true)
export async function markPrecheck() {
  const tid = state.activeTableId
  const o = ord(tid)
  if (!o || live.busy) return
  live.busy = true
  try { await Api.setPrecheck(o.id, true); await refreshTables(); closeOverlay(); showToast(`${tid} 已标记待买单`) } catch (e) { fail(e) } finally { live.busy = false }
}
export async function claimTableResponsibility(tid: string) {
  const o = ord(tid)
  if (!o || live.busy) return
  live.busy = true
  try { await Api.claimOrder(o.id); await refreshTables(); showToast(`已认领 ${tid} · 本桌业绩归属 ${me.nickname}`) } catch (e) { fail(e) } finally { live.busy = false }
}

// ---------- 团购券 ----------
// 系统只是把这张券记下来（记成这份套餐收到了券），不会去美团、抖音核销：提示里照实写"记得去平台后台核销"
const couponRid = ridKeeper()
export async function verifyGroupVouchersNow() {
  if (live.busy || !P.info) return
  const todo = (P.info.sets || []).filter((x: any) => x.couponCount < x.liveQty)
  if (!todo.length) return
  const tid = state.activeTableId
  const sum = yuan(P.info.setDue)
  live.busy = true
  try {
    for (const x of todo) {
      await Api.payGroupon({ orderId: P.orderId, type: 1, itemId: x.itemId, count: x.liveQty - x.couponCount, clearTable: true, requestId: couponRid.get() } as any)
      couponRid.done()
    }
    await loadPay()
    await refreshTables()
    if (P.info.status === 1) { closeOverlay(); state.subScreen = null; state.tab = 'tables'; showToast(`${tid} 结清成功 · 团购券 ${fmt(sum)}`) }
    else showToast(`已记团购券 ${fmt(sum)} · 记得去平台后台核销`)
  } catch (e) { if (e && e.code === Api.REQUEST_ID_REUSED) couponRid.done(); fail(e); loadPay().catch(() => {}) } finally { live.busy = false }
}

// ---------- 顶部实时任务（店员）----------
const CTA: Record<string, string> = { call: '我来送', wine: '我来取', gift: '我来送', qr_known: '查看', qr_empty: '认领本桌' }
const seenKnown = new Set<number>()
export async function refreshLive() {
  const list = await Api.getLiveList()
  // 原型里只分两种样子：qr_known（银色，只提示）和别的（绯红，要人去办）
  // 熟桌扫码加单只是个提示（酒已经出了、钱已经付了）：0.6.1 起不在桌台页顶上占地方，取到就替它划掉（每条只划一次），不进任务列表
  list.filter((e) => e.kind === 'qr_known' && !seenKnown.has(e.id)).forEach((e) => { seenKnown.add(e.id); Api.handleLive(e.id).catch(() => {}) })
  state.liveEvents = list.filter((e) => e.kind !== 'qr_known').map((e) => ({ id: 'e' + e.id, _id: e.id, _kind: e.kind, _ref: e.refId, kind: e.kind === 'qr_known' ? 'qr_known' : e.kind === 'qr_empty' ? 'qr_empty' : 'runner', table: e.tableNo, title: e.title, sub: e.sub || '', cta: CTA[e.kind] || '查看' }))
}
export async function handleLiveEvent(evId: string) {
  const ev = state.liveEvents.find((e: any) => e.id === evId)
  if (!ev || live.busy) return
  live.busy = true
  try {
    const mine = await Api.handleLive(ev._id)
    await refreshLive()
    if (!mine) return showToast('同事已经接了这一条', true)
    if (ev._kind === 'wine') {
      // 申请取存酒：直达那一瓶的酒柜黑卡
      await refreshLockers()
      const l = state.lockers.find((x: any) => x._id === ev._ref)
      if (l) { tmp.verifyPhone = ''; tmp.keepRemain = Math.max(1, l.remain - 2); openOverlay('LockerCardModal', { slot: l.slot }); showToast(`已接单 · 正在核验 ${l.slot} 取酒`) }
      else showToast('这瓶酒已经取走或者作废了', true)
    } else if (state.tables.some((t: any) => t.id === ev.table && t.subBills.length)) {
      // 呼叫服务、扫码加单：直达那张桌
      state.activeTableId = ev.table; state.activeSubBillIdx = 0; state.selectedItemUid = null
      state.highlightedItemUid = ev._ref && ev._kind !== 'call' ? 'i' + ev._ref : null // 扫码加单、赠酒：把那一行标出来
      openOverlay('TableDetailSheet', {})
      if (ev._kind !== 'qr_known') showToast(`已接单 · ${ev.title}`)
    } else showToast(`已接单 · ${ev.title}`)
  } catch (e) { fail(e) } finally { live.busy = false }
}

// ---------- 客人端（不登录，只认桌码）----------
// 客人扫桌上的码进来：看酒单、看本桌已点、呼叫服务、看这桌熟客名下的存酒并申请取酒。
// 自己下单付款、跨桌赠酒要等接上支付通道（现在没有真的收款码），点了照实提示。
const G = { t: '', canOrder: false }
export async function enterGuest(token: string) {
  live.on = true
  live.ready = false
  live.who = 'guest'
  G.t = token
  Object.assign(state, {
    role: 'guest', tab: 'tables', subScreen: null, tables: [], menu: [], menuCats: [], orders: [], lockers: [], liveEvents: [], commissions: [],
    expenses: [], creditTabs: [], auditLogs: [], guestCategory: '全部', guestCart: {}, guestPickupRequested: false, lastGuestDrinkId: null, shopName: '', guestTableId: '',
  })
  closeOverlay()
  try { await refreshGuest() } catch (e) { fail(e) }
  live.ready = true
}
export async function refreshGuest() {
  const [m, b, ws, ns] = await Promise.all([Api.guestMenu(G.t), Api.guestBill(G.t), Api.guestWines(G.t).catch(() => [] as any[]), Api.guestNeighbors(G.t).catch(() => [] as any[])])
  const catName: Record<number, string> = {}
  m.categories.forEach((c) => { catName[c.id] = c.name })
  G.canOrder = !!m.canOrder
  state.shopName = m.shopName
  state.guestTableId = m.tableNo
  state.menu = m.products.map((p) => {
    const specs: string[] = []
    ;(p.specs || []).forEach((g) => g.options.forEach((op) => specs.push(op.name + (op.priceDelta ? ` +¥${yuan(op.priceDelta)}` : ''))))
    return { id: 'p' + p.id, _id: p.id, cat: catName[p.categoryId] || '', name: p.name, en: p.enName || '', price: yuan(p.price), soldOut: p.soldOut, featured: !!p.featured, sales: 0, abv: p.strength || 0, sweet: p.sweetness || 0, fresh: p.freshness || 0, desc: p.flavor || '', comm: '', specs, isBottle: /瓶/.test(catName[p.categoryId] || ''), isGroupPkg: false, _specs: p.specs || [] }
  })
  state.menuCats = m.categories.map((c) => c.name).filter((n) => state.menu.some((x: any) => x.cat === n))
  state.lastGuestDrinkId = m.lastProductId ? 'p' + m.lastProductId : null
  // 本桌已点：照原型的形状放进这张桌里（"本桌已点"弹层读它）
  const items = b.lines.map((l: any, i) => ({ uid: 'b' + i, name: l.crossFrom ? `${l.name}（来自 ${l.crossFrom} 赠饮）` : l.name, spec: l.spec || '', qty: l.quantity, price: l.quantity ? yuan(l.amount) / l.quantity : 0, state: 'served', gifted: l.gift, paidOnline: l.paid && !l.gift, isBottle: false, isGroupPkg: false, rushed: false }))
  state.tables = [{ id: m.tableNo, area: '', seats: 0, status: items.length ? 'occupied' : 'empty', guests: 0, staff: m.staffName || '', openedAt: '', minSpend: 0, deposit: 0, linkedTo: null, vipHint: '', _live: true, _total: 0,
    subBills: [{ label: '主单', partialPaid: 0, partialLogs: [], items, _live: true, _unpaid: yuan(b.unpaid) }] },
    // 能送酒的邻桌：只有桌号和人数（"请邻桌喝一杯"弹层读它）
    ...ns.map((n) => ({ id: n.tableNo, area: '邻桌', seats: 0, status: 'occupied', guests: n.guests, staff: '', openedAt: '', minSpend: 0, deposit: 0, linkedTo: null, vipHint: '', _live: true, _total: 0, subBills: [] }))]
  state.lockers = ws.map((w, i) => ({ slot: w.locker || `存酒${i + 1}`, occupied: true, inUseTable: null, guest: w.customerName, phone: '', tail: '', wine: w.productName, remain: Math.round(w.remain / 10), expireDays: w.daysLeft ?? 0, code: '1KB', pref: '', _id: w.id, _requested: !!w.requested }))
  state.guestPickupRequested = ws.some((w) => w.requested)
}
// 客人自己点单：现在只有开着"模拟到账"的环境能点（没有真的支付通道），点了当场算付了
const guestRid = ridKeeper()
export async function guestPayCart() {
  if (!G.canOrder) return notYet('扫码付款要等支付通道开通，先请店员点单')
  if (live.busy) return
  const items: any[] = []
  Object.keys(state.guestCart || {}).forEach((k) => {
    const e = state.guestCart[k]
    const m = state.menu.find((x: any) => x.id === e.menuId)
    if (!m || !e.qty) return
    items.push({ productId: m._id, quantity: e.qty, specs: specsFor(m, e.spec).map((x: any) => ({ group: x.group, option: x.option })) })
  })
  if (!items.length) return
  live.busy = true
  try {
    const r = await Api.guestOrder(G.t, items, guestRid.get())
    guestRid.done()
    state.guestCart = {}
    await refreshGuest().catch(() => {})
    openOverlay('GuestPayTicket', { tableId: r.tableNo, names: r.names, sum: yuan(r.amount) })
  } catch (e) { if (e && e.code === Api.REQUEST_ID_REUSED) guestRid.done(); fail(e) } finally { live.busy = false }
}
// 请邻桌喝一杯：先付后出（现在只有开着"模拟到账"的环境能点）
const giftGuestRid = ridKeeper()
export async function commitCrossTableGift() {
  if (!G.canOrder) return notYet('请邻桌喝一杯要等支付通道开通')
  if (live.busy) return
  const f = state.crossGiftForm
  const drink = state.menu.find((x: any) => x.id === f.drinkId)
  if (!f.targetTable || !drink) return
  live.busy = true
  try {
    const r = await Api.guestGift(G.t, f.targetTable, drink._id, !!f.anonymous, f.message || '', giftGuestRid.get())
    giftGuestRid.done()
    openOverlay('CrossGiftSuccess', { targetId: r.targetNo, drinkName: r.drinkName, drinkPrice: yuan(r.price), fromLabel: r.fromLabel, message: r.message })
  } catch (e) { if (e && e.code === Api.REQUEST_ID_REUSED) giftGuestRid.done(); fail(e) } finally { live.busy = false }
}
// 邻桌婉拒（店员在桌台详情里点）
export async function declineCrossTableGift(itemUid: string) {
  if (live.busy) return
  const { it } = activeItem(itemUid)
  if (!it) return
  live.busy = true
  try {
    const back = await Api.declineGift(it._id)
    await refreshTables()
    reshow()
    showToast(`邻桌婉拒 · ${fmt(yuan(back))} 已原路退回赠酒人微信`, true)
  } catch (e) { fail(e) } finally { live.busy = false }
}
export async function guestSendCall(txt: string) {
  try { await Api.guestCall(G.t, txt); closeOverlay(); showToast(`已通知服务员：${txt}`) } catch (e) { fail(e) }
}
// key 是这一瓶的编号（名下有几瓶、柜号又一样时，按柜号找会找错瓶：Gemini 0.5.5 复验查出来的）；老的按柜号传也认
export async function guestRequestBottlePickup(key: string | number) {
  const l = state.lockers.find((x: any) => x._id === key) || state.lockers.find((x: any) => x.slot === key)
  if (!l) return
  try { await Api.guestWinePickup(G.t, l._id); l._requested = true; state.guestPickupRequested = true; closeOverlay(); showToast('已通知服务员前往酒柜取酒') } catch (e) { fail(e) }
}
export async function openGuestTableBillModal() {
  await refreshGuest().catch(() => {})
  openOverlay('GuestTableBill')
}

// 一键置顶：置顶的酒在客人酒单里排最前、标"主理人推荐"
export async function toggleBossFeatureWine(mid: string) {
  const m = state.menu.find((x: any) => x.id === mid)
  if (!m || live.busy) return
  if (m.isGroupPkg) return showToast('团购套餐不能置顶', true)
  live.busy = true
  const to = !m.featured
  try {
    await Api.featureProduct(m._id, to)
    const sales = m.sales
    await refreshMenu()
    const again = state.menu.find((x: any) => x.id === mid)
    if (again) again.sales = sales
    showToast(to ? `${m.name} 已置顶至客人端首位` : '已取消置顶')
  } catch (e) { fail(e) } finally { live.busy = false }
}

// 看板"支出构成"里改固定开销日摊：原型只有一个"每天摊多少"的数；后端记的是这个月房租、工资、水电、其他固定四样的月数。
// 改成每天 v：这个月四样加起来 = v × 这个月的天数。原来填过的按原来的比例一起放大缩小；一样都没填过的，全记在"房租"上。只有店主能改
export async function saveFixedDaily() {
  const v = Math.max(0, Number(tmp.fixedDailyEdit) || 0)
  if (live.busy) return
  if (!me.modules.includes('ledger')) return showToast('这家店没开通记账', true)
  live.busy = true
  try {
    const now = new Date(me.bizDate ? me.bizDate + 'T12:00:00' : Date.now())
    const month = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`
    const days = new Date(now.getFullYear(), now.getMonth() + 1, 0).getDate()
    const want = fen(v) * days
    const cur = await Api.getLedgerFixed(month)
    const had = cur.rent + cur.salary + cur.utility + cur.other
    let next = { month, rent: want, salary: 0, utility: 0, other: 0 }
    if (had > 0) {
      const salary = Math.round((cur.salary * want) / had), utility = Math.round((cur.utility * want) / had), other = Math.round((cur.other * want) / had)
      next = { month, salary, utility, other, rent: want - salary - utility - other }
    }
    await Api.saveLedgerFixed(next)
    await refreshBoard()
    closeOverlay()
    showToast(`固定开销日摊已更新为 ${fmt(v)}/天`)
  } catch (e) { fail(e) } finally { live.busy = false }
}

// ---------- 预订锁台和定金 ----------
// 今晚是哪个营业日：现在往前推 6 小时的日期（过了零点、早上 6 点以前还算前一天），跟后端同一个算法
export function todayStr() {
  const d = new Date(Date.now() - 6 * 3600 * 1000)
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}
const dayLabel = (date: string, today?: boolean, overdue?: boolean) => {
  if (today) return '今晚'
  const a = String(date || '').split('-')
  const md = a.length === 3 ? `${Number(a[1])}月${Number(a[2])}日` : ''
  return overdue ? `${md}（已过期未处理）` : md
}
// 取回来的预订分两处用：今晚的记在 K.reserveByNo 上（桌台那一格画成锁台），全部的放进 state.reservations（"订台管理"那一页）
function setReservations(list: any[]) {
  K.reserveByNo = {}
  ;(list || []).forEach((r) => { if (r.today !== false) K.reserveByNo[r.tableNo] = r })
  state.reservations = (list || []).map((r) => ({
    id: r.id, table: r.tableNo, name: r.name, guests: r.guests, time: r.arriveTime, date: r.reserveDate || '', dateLabel: dayLabel(r.reserveDate, r.today !== false, !!r.overdue),
    today: r.today !== false, overdue: !!r.overdue, deposit: yuan(r.deposit), staff: r.staffName || '',
  }))
}
export async function refreshReservations() {
  setReservations(await Api.getReservations().catch(() => [] as any[]))
}
// 新建预订的入口在空台面板里（原型没有这个入口，用户 2026-12-09 定的放这）：人数、负责员工、低消用面板上面选的，另填称呼、到店时间、定金
const reserveRid = ridKeeper()
export async function createReservation(tid: string) {
  if (live.busy) return
  const f = state.openForm, t = K.tableByNo[tid]
  if (!t) return
  const name = String(f.reserveName || '').trim()
  if (!name) return showToast('请填客人怎么称呼', true)
  if (!f.reserveTime) return showToast('请选预计几点到店', true)
  const deposit = Math.max(0, Number(f.reserveDeposit) || 0)
  live.busy = true
  try {
    const date = f.reserveDate && f.reserveDate >= todayStr() ? f.reserveDate : todayStr()
    const tonight = date === todayStr()
    await Api.createReservation({ tableId: t.id, name, guests: f.guests, arriveTime: f.reserveTime, reserveDate: date, deposit: fen(deposit), method: deposit > 0 ? (f.reserveMethod === 'ali' ? 2 : 1) : undefined, staffId: K.staffByName[f.staff] || undefined, minSpend: f.minSpend ? fen(f.minSpend) : undefined, requestId: reserveRid.get() })
    reserveRid.done()
    await refreshTables()
    closeOverlay()
    if (tonight) showToast(deposit > 0 ? `${tid} 已锁台 · 预收定金 ${fmt(deposit)}` : `${tid} 已锁台`)
    else showToast(`已记下 ${tid} ${dayLabel(date)}的预订${deposit > 0 ? ' · 预收定金 ' + fmt(deposit) : ''} · 当天才锁台`)
  } catch (e) { if (e && e.code === Api.REQUEST_ID_REUSED) reserveRid.done(); fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}
export async function arriveReservedTable(tid: string) {
  const r = K.reserveByNo[tid]
  if (!r || live.busy) return
  live.busy = true
  try {
    await Api.arriveReservation(r.id)
    await refreshTables()
    closeOverlay()
    state.activeTableId = tid; state.activeSubBillIdx = 0; state.selectedItemUid = null
    openOverlay('TableDetailSheet', {})
    showToast(`${tid} 已到店开台 · 含预收 ${fmt(yuan(r.deposit))}`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}
export async function cancelReservation(tid: string, mode: string) {
  const r = K.reserveByNo[tid]
  if (!r || live.busy) return
  const forfeit = mode === 'forfeit'
  live.busy = true
  try {
    await Api.cancelReservation(r.id, forfeit)
    await refreshTables()
    closeOverlay()
    if (forfeit && r.deposit > 0) showToast(`${tid} 已释台 · 没收定金 ${fmt(yuan(r.deposit))} 计入实收`, true)
    else showToast(r.deposit > 0 ? `${tid} 已释台 · 定金 ${fmt(yuan(r.deposit))} 请原路退回客人` : `${tid} 已释台`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}

// 订台管理那一页：按预订的编号处理（今晚的、以后的、过了期的都能点）
export async function arriveReservation(rid: number) {
  const r = (state.reservations || []).find((x: any) => x.id === rid)
  if (!r || live.busy) return
  live.busy = true
  try {
    await Api.arriveReservation(rid)
    await refreshTables()
    state.subScreen = null; state.tab = 'tables'
    state.activeTableId = r.table; state.activeSubBillIdx = 0; state.selectedItemUid = null
    openOverlay('TableDetailSheet', {})
    showToast(`${r.table} 已到店开台${r.deposit > 0 ? ' · 含预收 ' + fmt(r.deposit) : ''}`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}
export async function cancelReservationById(rid: number, mode: string) {
  const r = (state.reservations || []).find((x: any) => x.id === rid)
  if (!r || live.busy) return
  const forfeit = mode === 'forfeit'
  live.busy = true
  try {
    await Api.cancelReservation(rid, forfeit)
    await refreshTables()
    if (forfeit && r.deposit > 0) showToast(`${r.table} 的预订已取消 · 没收定金 ${fmt(r.deposit)} 计入实收`, true)
    else showToast(r.deposit > 0 ? `${r.table} 的预订已取消 · 定金 ${fmt(r.deposit)} 请原路退回客人` : `${r.table} 的预订已取消`)
  } catch (e) { fail(e); refreshTables().catch(() => {}) } finally { live.busy = false }
}

// ---------- 熟客小抄 ----------
// 从桌台详情顶上的熟客那一行点进来：填过熟客的桌改口味；没填的先填尾号和称呼
export function openCustomerNote(tid: string) {
  const t = state.tables.find((x: any) => x.id === tid)
  if (!t) return
  const note = t._tail ? K.prefByTail[t._tail] : null
  const parts = String((note && note.pref) || '').split(' · ').map((x) => x.trim()).filter(Boolean)
  const TAGS = ['少糖', '老冰球', '少冰', '泥煤党', '零酒精']
  tmp.cnTail = t._tail || ''
  tmp.cnName = t._cname || (note && note.name) || ''
  tmp.cnTags = parts.filter((x) => TAGS.includes(x))
  tmp.cnNote = parts.filter((x) => !TAGS.includes(x)).join(' ').slice(0, 15)
  openOverlay('CustomerNoteModal', { tid, bound: !!t._tail })
}
export async function saveCustomerNote(tid: string) {
  if (live.busy) return
  const tail = String(tmp.cnTail || '').trim()
  if (!/^\d{4}$/.test(tail)) return showToast('请填手机尾号 4 位', true)
  const name = String(tmp.cnName || '').trim()
  const pref = [...(tmp.cnTags || []), String(tmp.cnNote || '').trim().slice(0, 15)].filter(Boolean).join(' · ')
  const o = ord(tid)
  live.busy = true
  try {
    await Api.saveCustomerNote({ tail, name: name || undefined, pref, orderId: o ? o.id : undefined })
    await refreshTables()
    state.activeTableId = tid
    openOverlay('TableDetailSheet', {})
    showToast(pref ? `已记下：${name || '尾号 ' + tail} · ${pref}` : `已记下熟客 ${name || '尾号 ' + tail}`)
  } catch (e) { fail(e) } finally { live.busy = false }
}

