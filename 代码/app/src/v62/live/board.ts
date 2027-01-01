// 【v62 真数据层 · 老板看板】看板取数（pulseOf、refreshBoard，连同支出、签单、风控）、翻到别的时间段、销售业绩排行。
import * as Api from '@/api/bar'
import { me, view, sessionGen, noteBizDate } from '@/utils/session'
import { state, fmt, showToast, closeOverlay } from '../core'
import { EXPENSE_NAME, K, LABEL, hhmm, hm, md, yuan } from './shared'
import { loadWakeList } from './wake'
import { refreshApprovalSummary } from './approval'

/** 后端可能还没给的金额字段：有就换成元，没有回空（界面据此决定那一项出不出，不拿 0 冒充） */
export const optYuan = (fen: any): number | null => (fen === null || fen === undefined || fen === '' ? null : yuan(Number(fen) || 0))

// ---------- 0.9.0 #3/#11 看板扩展统计卡片 ----------
export let cardsSeq = 0
export let cardsCfgSeq = 0
/** 0.9.5 #14 单上的时刻：今天的写 22:15，别的天写 12-15 22:15；没有回空 */
function whenOf(ms: any) {
  if (!ms) return ''
  const d = new Date(ms), n = new Date()
  const t = hhmm(ms)
  return d.toDateString() === n.toDateString() ? t : `${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')} ${t}`
}
function mapDashboardCards(raw: any, rangeKey = '') {
  if (!raw) return null
  return {
    rangeKey,
    from: raw.from || '',
    to: raw.to || '',
    categories: raw.categories || [],
    // 0.9.5 #14 区域筛选胶囊用（全部 + 各区域）
    areas: (raw.areas || []).map((a: any) => ({ id: a.id, name: a.name || '' })),
    tableRank: (raw.tableRank || []).map((r: any) => ({
      tableNo: r.tableNo || '',
      totalAmount: yuan(r.totalAmount || 0),
      orderCount: r.orderCount || 0,
      guests: r.guests || 0,
      areaId: r.areaId || 0,
      areaName: r.areaName || '其他',
      // 0.9.5 #14 这张桌这一段的每张单（金额元；时刻今天写 HH:mm，别的天写 MM-DD HH:mm）
      orders: (r.orders || []).map((o: any) => ({
        orderId: o.orderId, orderNo: o.orderNo || '',
        openedAt: whenOf(o.openedAt), closedAt: whenOf(o.closedAt),
        status: o.status || 0, staffName: o.staffName || '',
        totalAmount: yuan(o.totalAmount || 0), paidAmount: yuan(o.paidAmount || 0), payText: o.payText || '',
        items: (o.items || []).map((i: any) => ({ name: i.name || '', quantity: i.quantity || 0, amount: yuan(i.amount || 0), gifted: !!i.gifted, voided: !!i.voided })),
      })),
    })),
    productSalesRank: (raw.productSalesRank || []).map((r: any) => ({
      productId: r.productId,
      name: r.name || '',
      categoryId: r.categoryId || 0,
      categoryName: r.categoryName || '其他',
      soldQty: r.soldQty || 0,
      soldAmount: yuan(r.soldAmount || 0),
    })),
    outputStatus: (raw.outputStatus || []).map((r: any) => ({
      productId: r.productId,
      name: r.name || '',
      categoryId: r.categoryId || 0,
      categoryName: r.categoryName || '其他',
      unitName: r.unitName || '份',
      soldQty: r.soldQty || 0,
      giftQty: r.giftQty || 0,
      outputQty: r.outputQty || 0,
    })),
    staffGifts: (raw.staffGifts || []).map((r: any) => ({
      staffId: r.staffId,
      staffName: r.staffName || '',
      totalAmount: yuan(r.totalAmount || 0),
      totalQty: r.totalQty || 0,
      items: (r.items || []).map((it: any) => ({
        tableNo: it.tableNo || '',
        productName: it.productName || '',
        quantity: it.quantity || 1,
        amount: yuan(it.amount || 0),
        reason: it.reason || '',
        operatedAt: it.operatedAt ? hhmm(it.operatedAt) : '',
      })),
    })),
    waiterOrderRank: (raw.waiterOrderRank || []).map((r: any) => ({
      staffId: r.staffId,
      staffName: r.staffName || '',
      owner: !!r.owner,
      amount: yuan(r.amount || 0),
      itemCount: r.itemCount || 0,
      orderCount: r.orderCount || 0,
      // 0.9.3 #11 + 1.3.0 Slice 4：计提 / 不计提 / 命中阶梯比例 / 阶梯业绩提成 / 单品固定提成 / 总提成
      commissionableAmount: optYuan(r.commissionableAmount),
      nonCommissionableAmount: optYuan(r.nonCommissionableAmount),
      matchedTierRateBp: r.matchedTierRateBp == null ? null : Number(r.matchedTierRateBp),
      tierCommission: optYuan(r.tierCommission),
      fixedCommission: optYuan(r.fixedCommission),
      totalCommission: optYuan(r.totalCommission),
    })),
    topupMethods: Array.isArray(raw.topupMethods)
      ? raw.topupMethods.map((m: any) => ({
          method: m.method || 0,
          label: m.label || '其他',
          amount: yuan(m.amount || 0),
          count: m.count || 0,
        }))
      : null,
    topupLogs: Array.isArray(raw.topupLogs)
      ? raw.topupLogs.map((t: any) => ({
          txnId: t.txnId,
          payMethod: t.payMethod || 0,
          payLabel: t.payLabel || '其他',
          amount: yuan(t.amount || 0),
          undo: !!t.undo,
          undone: !!t.undone,
          tableNo: t.tableNo || '',
          cardName: t.cardName || '',
          phoneTail: t.phoneTail || '',
          staffName: t.staffName || '',
          at: t.at ? hhmm(t.at) : '',
        }))
      : [],
  }
}

let lastCardsKey = ''
let cardsInflight: { key: string; gen: number; p: Promise<void> } | null = null

export async function loadDashboardCards(range: 'today' | 'week' | 'month' = 'today', opt: { date?: string; back?: number } = {}) {
  if (!view.boardData) return
  const gen = sessionGen()
  const reqKey = `${range}|${opt.date || ''}|${opt.back || 0}`
  // 0.9.10 同键同账号在途去重：消灭 BossDashboard.onMounted 与 refreshBoard() 并发双发
  if (cardsInflight && cardsInflight.key === reqKey && cardsInflight.gen === gen) {
    return cardsInflight.p
  }
  const seq = ++cardsSeq
  const cfgAtStart = cardsCfgSeq
  // Opus 5.5 P1-1：切换时段/日期时立即清掉旧时段排行榜与充值明细，杜绝新旧时段混显
  if (reqKey !== lastCardsKey) {
    ;(state as any).dashboardCards = null
    lastCardsKey = reqKey
  }
  ;(state as any).dashboardCardsLoading = true
  ;(state as any).dashboardCardsError = false
  const job = (async () => {
    let raw: any = null
    let lastErr: any = null
    try {
      raw = await Api.getDashboardCards(range, opt)
    } catch (e) {
      lastErr = e
    }
    if (seq !== cardsSeq || gen !== sessionGen() || reqKey !== currentBoardRangeKey()) return
    ;(state as any).dashboardCardsLoading = false
    if (lastErr || !raw) {
      ;(state as any).dashboardCardsError = true
      return
    }
    ;(state as any).dashboardCards = mapDashboardCards(raw, reqKey)
    // 只有期间没新保存过模块配置，才同步后端返回的 visibleCards，防止覆盖刚保存的勾选
    if (cfgAtStart === cardsCfgSeq && raw.visibleCards !== undefined) {
      ;(state as any).dashboardVisibleCards = Array.isArray(raw.visibleCards) ? raw.visibleCards.slice() : null
    }
  })()
  cardsInflight = { key: reqKey, gen, p: job }
  try {
    await job
  } finally {
    if (cardsInflight && cardsInflight.p === job) cardsInflight = null
  }
}

export function currentBoardRangeKey(): string {
  const id = state.bossRange || 'today'
  if (id === 'today') return 'today||0'
  if (id === 'custom') {
    const c = state.bossCustom || {}
    if (!c.date) return 'today||0'
    const r = c.mode === 'day' ? 'today' : c.mode
    return `${r}|${c.date}|0`
  }
  const q = BOARD_Q[id]
  if (q) return `${q.range}|${q.date || ''}|${q.back || 0}`
  return 'today||0'
}

export function reloadCurrentDashboardCards() {
  const id = state.bossRange || 'today'
  if (id === 'today') return loadDashboardCards('today')
  if (id === 'custom') {
    const c = state.bossCustom || {}
    if (!c.date) return loadDashboardCards('today')
    return loadDashboardCards((c.mode === 'day' ? 'today' : c.mode) as 'today' | 'week' | 'month', { date: c.date })
  }
  const q = BOARD_Q[id]
  if (q) return loadDashboardCards(q.range, { date: q.date, back: q.back })
  return loadDashboardCards('today')
}

export async function saveDashboardCardConfig(cards: string[]) {
  const cfgSeq = ++cardsCfgSeq
  try {
    await Api.saveDashboardCards(cards)
    if (cfgSeq === cardsCfgSeq) {
      ;(state as any).dashboardVisibleCards = cards.slice()
    }
    showToast('看板模块配置已保存')
    // 勾开新模块后如当前榜单数据为空或上次超时，立刻自动补拉一次
    if (!(state as any).dashboardCards || (state as any).dashboardCardsError) {
      reloadCurrentDashboardCards().catch(() => {})
    }
    return true
  } catch (e: any) {
    showToast((e && e.msg) || '保存失败，请重试', true)
    return false
  }
}

// ---------- 0.6.4 销售业绩排行：打开"完整排行"时向后端取这一段的排行和每人每桌的明细 ----------
export let rankSeq = 0
export async function loadTeamRank() {
  const key = state.bossRange
  const seq = ++rankSeq
  const r = await Api.getTeamRank(key === 'week' || key === 'month' ? key : 'today', key === 'yesterday' ? { back: 1 } : {})
  if (seq !== rankSeq || state.bossRange !== key) return
  ;(state as any).teamRank = {
    key, bookedTables: r.bookedTables || 0,
    // 两个合计用后端算好的（钱只认后端的数，不在前端拿每个人的再加一遍）
    totalAmt: yuan(r.totalAmount), totalSales: yuan(r.totalSales),
    // 0.9.4 #4 有效业绩合计、销售金额合计（计提 + 不计提，不含充值）：老后端没给是空
    totalEff: optYuan(r.totalEffective), totalOrderSales: optYuan(r.totalOrderSales),
    staff: (r.staff || []).map((p) => ({
      uid: p.userId, name: p.name, short: String(p.name || '').slice(-1), amt: yuan(p.amount), salesAmt: yuan(p.salesAmount), orders: p.orderCount || 0,
      topupAmt: yuan(p.topupAmount), books: p.bookedTables || 0,
      orderSalesAmt: optYuan(p.orderSalesAmount),
      // 0.9.3 #12 五项业绩（后端算好的，前端不自己加减）：没给的是空，弹层里那一行就不出
      commAmt: optYuan(p.commissionableAmount), nonCommAmt: optYuan(p.nonCommissionableAmount), deductAmt: optYuan(p.deductAmount), effAmt: optYuan(p.effectiveAmount), effComm: optYuan(p.effectiveCommission), topupComm: optYuan(p.topupCommission),
      bills: (p.bills || []).map((b) => ({
        kind: b.kind, table: b.tableNo, time: b.at ? hhmm(b.at) : '', pay: b.payText || '', qr: !!b.selfOrder,
        amt: yuan(b.amount), salesAmt: yuan(b.salesAmount), topupAmt: yuan(b.topupAmount), cardPaid: yuan(b.cardPaid), diffNote: b.note || '', comm: b.commission == null ? null : yuan(b.commission),
        // 每行写的是折前的价（后端的 salesAmount；充卡那一行就是充的本金）；扣卡消费那一条写这一样扣了多少卡。提成：没有"看账和提成"权限的人后端回空，这里保留空（界面上就不出提成那一列）
        items: (b.items || []).map((i: any) => ({ name: i.name, qty: i.quantity, price: yuan(i.tag === '赠' ? 0 : b.kind === 'member_spend' ? (i.cardPaid != null ? i.cardPaid : i.salesAmount) : (i.salesAmount != null ? i.salesAmount : i.amount)), /* 送的那一行照母本写 ¥0 */ comm: i.commission == null ? null : yuan(i.commission), isTopup: !!i.topup, tag: i.tag || '', commissionable: i.commissionable === undefined ? null : i.commissionable })),
        // 0.9.4 #4 这张单按收款方式拆开（标签、金额、计不计提都是后端给的）
        payMethods: (b.payMethods || []).map((pm: any) => ({ method: pm.method, label: pm.label, amt: yuan(pm.amount), commissionable: !!pm.commissionable })),
      })),
    })),
  }
}

// ---------- 老板看板 ----------
// 实收、单数、各渠道、走势：/bar/work/pulse（今晚、本周、本月各取一次）；团队业绩、赠送：老板工作台；
// 风控：今天的退单、赠送、退款；热销前三：出品统计；副驾的两条提醒是照规则算的（不是大模型）。
// 小柱子右边那一句：照近几期的数实话实说（母本那几句"月度新高"是演示用的写死的话）
export function streakOf(r: number[]) {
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
// 营业日写成 12-16（后端回 [年, 月, 日] 或 '2026-12-16'）；没有回空
function bizMdOf(bd: any) {
  if (Array.isArray(bd) && bd.length >= 3) return `${String(bd[1]).padStart(2, '0')}-${String(bd[2]).padStart(2, '0')}`
  const t = String(bd || '')
  return /^\d{4}-\d{2}-\d{2}/.test(t) ? t.slice(5, 10) : ''
}
/**
 * 2026-12-17：一段"还在取"的看板数（全是 0，带 _pending）。看板认到 _pending 就画灰色占位、不写 ¥0；
 * 后端回来后被 pulseOf(真数) 换掉（没有 _pending）。今日那一下取失败时换成 _failed（写"—"），等下一次刷新成功
 */
export function pendingPulse() {
  return { ...pulseOf({}), _pending: true }
}
export function pulseOf(p: any) {
  const ms = p.methods || {}
  // 0.9.4 #5 & 1.5.1：今日/昨日 25 整点、本周 7 天、本月全周段均由后端对齐返回（未到刻度带 future=true）；不再前端垫空标签假点破坏基线对齐
  const points = (p.points || []).map((x: any) => ({ t: x.label, rev: yuan(x.rev), orders: x.orders, future: !!x.future }))
  // 6.3：母本的"实收"是微信、支付宝、现金、团购四路落袋的钱，会员扣卡单算一路（钱是充值那天进来的）。
  // 后端 pulse 的 rev、走势的点、基线、近几期都已经不含会员扣卡（一个口径）；营业额 = 实收 + 赠送 + 优惠 + 会员消费，页面自己加
  const cardSpend = yuan(p.memberSpend || 0)
  // 0.9.3 #17 #18 #15：会员本金 / 会员赠送、收款总额、营业额、营业时段文案都是后端算好的；老后端没给就是空，界面上那一项不出
  const memberPrincipalSpend = optYuan(p.memberPrincipalSpend), memberGiftSpend = optYuan(p.memberGiftSpend)
  const bl: any = {}
  ;(p.baselines || []).forEach((b: any) => { bl[b.key] = { short: b.shortName, tag: b.tag, points: (b.points || []).map((x: number) => yuan(x)) } })
  const recent7 = (p.recent || []).map((x: number) => yuan(x))
  return {
    rev: yuan(p.rev), orders: p.orders, fixedDaily: yuan(p.fixed), expTotal: yuan(p.expense),
    cardSpend, cardTopup: yuan(p.memberTopup || 0),
    memberPrincipalSpend, memberGiftSpend, totalReceived: optYuan(p.totalReceived), turnover: optYuan(p.turnover), bizPeriodLabel: p.bizPeriodLabel ? String(p.bizPeriodLabel) : '', bizDate: dayStr(p.bizDate), naturalBizDate: dayStr(p.naturalBizDate), bizLagDays: Number(p.bizLagDays || 0), preAdvanced: !!p.preAdvanced, bizMd: bizMdOf(p.bizDate), gift: yuan(p.giftAmount || 0), giftCnt: p.giftCount || 0, disc: yuan(p.discountAmount || 0),
    baselines: Object.keys(bl).length ? bl : undefined, recent7: recent7.length ? recent7 : undefined, streakText: streakOf(recent7),
    // 0.9.4 #4 后端已按有效业绩排好；effAmt 是有效业绩（老后端没给是空）
    team: p.staff ? p.staff.map((x: any) => ({ name: x.name, short: String(x.name || '').slice(-1), amt: yuan(x.amount), effAmt: optYuan(x.effectiveAmount), orders: x.orderCount || 0 })) : undefined,
    // 今晚这一段才有：这一班跨了几天没交、营业过几个晚上、今晚最晚一张单几点结的（打烊战报用）
    staleDays: p.staleDays || 0, nights: p.nights || 0, lastSettleAt: p.lastSettleAt ? hhmm(p.lastSettleAt) : '',
    wxRev: yuan(ms['1']), aliRev: yuan(ms['2']), cashRev: yuan(ms['3']), groupRev: yuan(ms['4']),
    otherRev: yuan(p.otherRev || 0),
    nonRevAmount: yuan(p.nonRevAmount || 0),
    methodItems: Array.isArray(p.methodItems)
      ? p.methodItems.map((it: any) => ({
          payMethodId: it.payMethodId != null ? Number(it.payMethodId) : null,
          legacyMethod: Number(it.legacyMethod || 0),
          name: String(it.name || ''),
          countInRev: it.countInRev !== false,
          amount: yuan(it.amount || 0),
        }))
      : [],
    points,
  }
}
// 风控日志的每一行：退单、赠送、退款（log），加上改收款方式、签单、预订取消、盲盘交班（audit）。tm 是怎么写时刻：
// 今天的只写几点，翻到一周、一个月的前面带上几月几号
export function riskLogs(log: any, audit: any[], tm: (ms: number) => string) {
  const logs: any[] = []
  if (log) {
    Api.mergeAdjusts(log.adjusts || []).forEach((a: any) => logs.push({
      at: a.operatedAt, type: a.type === Api.ADJUST_GIFT ? 'gift' : 'void',
      title: `${a.tableNo} ${a.type === Api.ADJUST_GIFT ? '赠酒' : '退品'} · ${a.productName}${a.quantity > 1 ? ' ×' + a.quantity : ''} ${fmt(yuan(a.amount))}`,
      sub: `原因：${a.reason || '没写'} · ${a.operatorName} · ${tm(a.operatedAt)}`,
    }))
    ;(log.refunds || []).forEach((r: any) => logs.push({
      at: r.refundedAt, type: 'void',
      title: `${r.tableNo} 退款 · ${r.payMethodName || LABEL[r.method] || ''} ${fmt(yuan(r.amount))}`,
      sub: `原因：${r.reason || '没写'} · ${r.refundedByName} · ${tm(r.refundedAt)}`,
    }))
  }
  ;(audit || []).forEach((a: any) => {
    const at = a.at || 0, t = at ? tm(at) : ''
    if (a.kind === 'method') logs.push({ at, type: 'void', title: `改收款方式 · ${fmt(yuan(a.amount))}`, sub: `${a.fromPayMethodName || LABEL[a.fromMethod] || ''} → ${a.toPayMethodName || LABEL[a.toMethod] || ''} · ${a.who || ''} · ${t}` })
    else if (a.kind === 'credit') logs.push({ at, type: 'void', title: `${a.tableNo || ''} 签单 · ${a.signer} ${fmt(yuan(a.amount))}`, sub: `${a.status === 1 ? '已回款' : a.status === 2 ? '已作废' : '未回款'} · 经手 ${a.who || ''} · ${t}` })
    else if (a.kind === 'reserve') logs.push({ at, type: 'void', title: `${a.tableNo || ''} 预订${a.status === 3 ? '爽约 · 没收定金' : '取消 · 退回定金'} ${fmt(yuan(a.amount))}`, sub: `${a.signer || ''} · ${a.who || ''} · ${t}` })
    else if (a.kind === 'topupUndo') logs.push({ at, type: 'void', title: `撤回会员充值 · ${a.signer || ''} ${fmt(yuan(a.amount))}`, sub: `${a.fromPayMethodName || LABEL[a.fromMethod] || ''} · ${a.who || ''} · ${t}` })
    else if (a.kind === 'topupGift') logs.push({ at, type: 'gift', title: `${a.tableNo ? a.tableNo + ' ' : ''}会员充卡赠金 · 送 ${fmt(yuan(a.amount))}`, sub: `充 ${fmt(yuan(a.cashCounted))}（${a.fromPayMethodName || LABEL[a.fromMethod] || ''}）· ${a.signer || ''} · ${a.who || ''} · ${t}` })
    else if (a.kind === 'manualGroupon') logs.push({ at, type: 'void', title: `${a.tableNo || ''} 手填团购券 · ${fmt(yuan(a.amount))}`, sub: `${a.signer || '未填券码'} · 经手 ${a.who || ''} · ${t}` })
    else if (a.kind === 'floatChange') logs.push({ at, type: 'shift', title: `开班备用金异动 · ${fmt(yuan(a.cashCounted))} → ${fmt(yuan(a.amount))}`, sub: `开班人 ${a.who || ''} · ${t}` })
    else if (a.kind === 'shift') logs.push({ at, type: 'shift', title: `交班对账${a.pending ? '（待验收）' : ''} · 现金差额 ${fmt(yuan(a.amount))}`, sub: `实点 ${fmt(yuan(a.cashCounted))} · ${a.who || ''} · ${t}` })
  })
  return logs.sort((a, b) => b.at - a.at)
}

// ---------- 看板翻到别的时间段（2026-12-10 用户要的：今日、昨日、本周、上周、本月、上月、自定义按天按周按月）----------
// 原型只有今晚、本周、本月三段，而且切了以后下面几块还是今晚的。真数据下改成：选了哪一段，实收、走势、支出、热销前三、
// 团队业绩、风控日志都是那一段的；说"现在"的几样（经营副驾、打烊战报）只在今日出。
// 今日照旧走 refreshBoard；别的段的数放在 state.dashboardData[段] 和 state.boardExtra 里。
export const BOARD_Q: Record<string, { range: 'today' | 'week' | 'month'; back?: number; date?: string }> = {
  yesterday: { range: 'today', back: 1 }, week: { range: 'week' }, lastweek: { range: 'week', back: 1 }, month: { range: 'month' }, lastmonth: { range: 'month', back: 1 },
}
export const dayStr = (a: any) => (Array.isArray(a) ? `${a[0]}-${String(a[1]).padStart(2, '0')}-${String(a[2]).padStart(2, '0')}` : String(a || '').slice(0, 10))
export const mdOf = (d: string) => { const a = d.split('-'); return `${Number(a[1])}月${Number(a[2])}日` }
export let boardSeq = 0
export async function setBossRange(id: string) {
  const prev = state.bossRange
  state.bossRange = id
  state.pulseTooltipIdx = null
  // P1-6 & 1.5.1：切换时间段立即递增 cardsSeq 并作废在途扩展卡请求，彻底防 week -> today 竞态串数
  cardsSeq++
  cardsInflight = null
  lastCardsKey = ''
  ;(state as any).dashboardCards = null
  ;(state as any).dashboardCardsLoading = false
  // 切回今日：先把手上今天的数摆出来，同时重新取一遍（看别的段的这一会儿可能又收了钱）
  if (id === 'today') { state.boardExtra = null; refreshBoard().catch(() => {}); return }
  // 取不到：退回刚才看的那一段，别停在"正在取数…"上
  try { await loadBoardRange() } catch (e: any) {
    showToast((e && e.message) || '这一段的数取不到', true)
    if (state.bossRange === id && !(state.boardExtra && (state.boardExtra as any).key === id)) { state.bossRange = prev === id ? 'today' : prev; if (state.bossRange === 'today') state.boardExtra = null }
  }
}
/** "自定义"面板点了查看：mode 是 day、week、month，date 是那一段里的任意一天 */
export async function applyBoardCustom(mode: string, date: string) {
  state.bossCustom = { mode, date }
  closeOverlay()
  await setBossRange('custom')
}
export async function loadBoardRange() {
  const id = state.bossRange
  if (id === 'today') return
  const c = state.bossCustom
  const q = id === 'custom' ? { range: (c.mode === 'day' ? 'today' : c.mode) as 'today' | 'week' | 'month', date: c.date } : BOARD_Q[id]
  if (!q || (id === 'custom' && !c.date)) return
  const seq = ++boardSeq
  const gen = sessionGen()
  const stale = () => seq !== boardSeq || gen !== sessionGen() || state.bossRange !== id // 等数的时候又切到别的段或换账号了：这一次的不要了
  const p: any = await Api.getPulse(q.range, { date: q.date, back: q.back })
  if (stale()) return
  const from = dayStr(p.from), to = dayStr(p.to)
  const kind = q.range === 'today' ? 'day' : q.range
  const label = kind === 'day' ? mdOf(from) : kind === 'week' ? `${mdOf(from)} – ${mdOf(to)}` : `${Number(from.slice(0, 4))}年${Number(from.slice(5, 7))}月`
  // 1.5.1：脉搏接口一回包立刻渲染看板主数与曲线并并行拉取扩展榜单，不再被后面 4 个账本/日志接口阻塞在骨架态
  state.dashboardData = { ...state.dashboardData, [id]: pulseOf(p) }
  loadDashboardCards(q.range, { date: q.date, back: q.back }).catch(() => {})
  refreshApprovalSummary().catch(() => {})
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
  ;(state as any).boardExtra = {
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

// ---------- 老板看板：整块重拿（今晚、本周、本月的看板，连同支出、签单、风控一起）----------
let creditSeq = 0
export async function refreshCredit() {
  const seq = ++creditSeq
  const gen = sessionGen()
  const list = await Api.getCreditList()
  if (seq !== creditSeq || gen !== sessionGen()) return
  state.creditTabs = list.map((c) => ({
    id: 'c' + c.id,
    _id: c.id,
    signer: c.signer,
    table: c.tableNo,
    amt: yuan(c.amount),
    repaidAmt: yuan(c.repaidAmount != null ? c.repaidAmount : (c.settled ? c.amount : 0)),
    repaidMethodName: c.repaidPayMethodName || '',
    auditStatus: c.auditStatus || 0,
    time: md(c.signedAt),
    note: c.note || '台面签单',
    settled: c.settled,
  }))
}
export let boardSeqAll = 0
let booksSeq = 0
export function resetBoardSeq() {
  boardSeqAll++
  boardSeq++
  cardsSeq++
  cardsCfgSeq++
  booksSeq++
  creditSeq++
  cardsInflight = null
  lastCardsKey = ''
}

/** 0.9.10 老板经营账本（风控日志、今日支出构成、出品销量、签单未回）：挪到「更多」页及对应弹窗按需拉取，各子项独立回写不互等 */
export async function refreshBossBooks() {
  const seq = ++booksSeq
  const gen = sessionGen()
  const bSeq0 = boardSeqAll
  const stale = () => seq !== booksSeq || gen !== sessionGen()
  const wb = !me.owner && !me.readOnly && me.perms && me.perms.extPerms && Array.isArray(me.perms.extPerms.workbenchModules)
    ? me.perms.extPerms.workbenchModules : null
  const hasWbMod = (...ids: string[]) => wb !== null && ids.some((id) => wb.includes(id))
  const canCredit = view.boardData || (view.ownOrPhone && (me.owner || me.readOnly || (wb !== null ? (hasWbMod('credit_tabs') || (me.perms.canShift && hasWbMod('shift_close'))) : (me.perms.canShift || me.perms.canSeeSales))))
  const canAudit = view.boardData || (view.ownOrPhone && (me.owner || me.readOnly || (wb !== null ? (hasWbMod('audit_log', 'rpt_order') || (me.perms.canShift && hasWbMod('shift_close'))) : (me.perms.canShift || me.perms.canSeeSales))))
  const canOut = view.boardData || (view.ownOrPhone && (me.owner || me.readOnly || hasWbMod('rpt_goods', 'rpt_output', 'closing_poster')))
  const canClosingMeta = !view.boardData && view.ownOrPhone && hasWbMod('closing_poster')

  const creditP = canCredit ? refreshCredit().catch(() => {}) : Promise.resolve()
  const todayReq = view.boardData ? Api.getPulse('today').then((tp) => {
    if (stale()) return null
    if (tp && tp.bizDate) noteBizDate(dayStr(tp.bizDate))
    if (tp && boardSeqAll === bSeq0) state.dashboardData = { ...state.dashboardData, today: pulseOf(tp) }
    return tp
  }).catch(() => null) : (canClosingMeta ? Api.getClosingMeta().then((cm) => {
    if (stale() || !cm) return null
    const cur: any = (state.dashboardData && state.dashboardData.today) || {}
    ;(state as any).dashboardData = {
      ...state.dashboardData,
      today: { ...cur, nights: cm.nights || cur.nights || 1, lastSettleAt: cm.lastSettleAt ? hm(cm.lastSettleAt) : (cur.lastSettleAt || '') },
    }
    return cm
  }).catch(() => null) : Promise.resolve(null))
  const auditP = canAudit ? Promise.all([
    Api.getDayLog().catch(() => null),
    Api.getAudit().catch(() => [] as any[]),
  ]).then(([log, audit]) => {
    if (stale()) return
    state.auditLogs = riskLogs(log, audit, hm)
  }) : Promise.resolve()
  const outP = (canOut && me.modules.includes('output') ? Api.getOutputBoard('today').catch(() => null) : Promise.resolve(null)).then((out) => {
    if (stale() || !out) return
    const sold: Record<number, number> = {}
    if (out) (out.products || []).forEach((r: any) => { sold[r.id] = r.quantity })
    K.soldByPid = sold
    if (state.menu && state.menu.length) {
      state.menu = state.menu.map((x: any) => {
        const nextSales = sold[x._id] || 0
        return x.sales === nextSales ? x : { ...x, sales: nextSales }
      }) as any
    }
  })
  const expP = (me.modules.includes('ledger') && me.perms.canSeeBooks ? Api.getLedgerEntries().catch(() => null) : Promise.resolve(null)).then(async (entries) => {
    const tp = await todayReq
    if (stale() || !entries) return
    const today = dayStr((tp && tp.bizDate) || me.bizDate)
    state.expenses = today
      ? entries.filter((e: any) => !e.removed && e.date === today).map((e: any) => ({
          id: e.source + e.id, cat: EXPENSE_NAME[e.key] || e.key, amt: yuan(e.amount), note: e.note || '', staff: e.spentByName || '', time: hm(e.spentAt), isCash: e.source === 'cash',
        }))
      : []
  })
  await Promise.all([creditP, todayReq, auditP, outP, expP])
}

export async function refreshBoard() {
  if (!view.boardData) return
  // 0.9.10 首屏极简拉数：进看板只拉首屏真看得到的 5 个轻接口（今日脉搏+核心数、去重扩展卡、审批角标、存酒唤醒），
  // 本周/本月改切段按需拉取，账本/风控/签单挪进 refreshBossBooks()，彻底消除首屏 20+ 请求与连续 setData 风暴
  const seq = ++boardSeqAll
  const gen = sessionGen()
  const staleAll = () => seq !== boardSeqAll || gen !== sessionGen()
  let t: any, boss: any
  try {
    ;[t, boss] = await Promise.all([Api.getPulse('today'), Api.getWorkBoss()])
  } catch (e) {
    if (!staleAll() && state.dashboardData) {
      const dd: any = { ...state.dashboardData }
      if (dd.today && dd.today._pending) dd.today = { ...dd.today, _pending: false, _failed: true }
      state.dashboardData = dd
    }
    throw e
  }
  if (staleAll()) return
  if (t && t.bizDate) noteBizDate(dayStr(t.bizDate))
  state.dashboardData = { ...state.dashboardData, today: pulseOf(t) }
  state.pulseTooltipIdx = null
  // 团队业绩：只列今晚真有业绩的人，卖得多的在前，最多三个（Gemini 拍板：不列没开张的，"休假"不要，不做排班）
  ;(state as any).teamPerf = (boss.staff || []).filter((s: any) => s.amount > 0 && s.userId !== 0).sort((a: any, b: any) => b.amount - a.amount).slice(0, 3).map((s: any) => ({ name: s.name, text: fmt(yuan(s.amount)), off: false }))
  state.shift.giftQuotaUsed = yuan(boss.giftAmount)
  if (state.bossRange !== 'today') loadBoardRange().catch(() => {})
  else reloadCurrentDashboardCards().catch(() => {})
  refreshApprovalSummary().catch(() => {})
  if (!(state as any).wakeHidden && (me.owner || (me.perms && me.perms.canViewAllWine !== false))) loadWakeList().catch(() => {})
}
