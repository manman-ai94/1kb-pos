// 【v62 真数据层 · 客人端】客人扫桌码进来（不登录）：酒单、本桌已点、呼叫、存酒、下单付款、跨桌赠酒。
import * as Api from '@/api/bar'
import { me } from '@/utils/session'
import { ridKeeper } from '@/utils/rid'
import { state, tmp, fmt, showToast, closeOverlay, openOverlay } from '../core'
import { fail, fen, live, notYet, yuan } from './shared'
import { activeItem, refreshMenu, refreshTables, reshow } from './tables'
import { specsFor } from './orders'
import { refreshBoard } from './board'

// ---------- 客人端（不登录，只认桌码）----------
// 客人扫桌上的码进来：看酒单、看本桌已点、呼叫服务、看这桌熟客名下的存酒并申请取酒。
// 自己下单付款、跨桌赠酒要等接上支付通道（现在没有真的收款码），点了照实提示。
export const G = { t: '', canOrder: false }
export async function enterGuest(token: string) {
  guestRid.done()
  giftGuestRid.done()
  guestCartSig = ''
  giftFormSig = ''
  live.on = true
  live.ready = false
  live.who = 'guest'
  G.t = token
  Object.assign(state, {
    role: 'guest', tab: 'tables', subScreen: null, tables: [], menu: [], menuCats: [], menuCatMeta: {}, orders: [], lockers: [], liveEvents: [], commissions: [],
    expenses: [], creditTabs: [], auditLogs: [], guestCategory: '全部', guestCart: {}, guestPickupRequested: false, lastGuestDrinkId: null, shopName: '', guestTableId: '', guestShopInfo: null, guestOpenNow: true,
  })
  closeOverlay()
  try { await refreshGuest() } catch (e) { fail(e) }
  live.ready = true
}
export async function refreshGuest() {
  const [m, b, ws, ns] = await Promise.all([Api.guestMenu(G.t), Api.guestBill(G.t), Api.guestWines(G.t).catch(() => [] as any[]), Api.guestNeighbors(G.t).catch(() => [] as any[])])
  const catName: Record<number, string> = {}
  const catMeta: Record<string, { id: number; name: string; iconUrl: string; displayMode: number }> = {}
  m.categories.forEach((c) => {
    catName[c.id] = c.name
    const dm = Number((c as any).displayMode || 1)
    catMeta[c.name] = {
      id: c.id,
      name: c.name,
      iconUrl: (c as any).iconUrl || '',
      displayMode: dm >= 1 && dm <= 4 ? dm : 1,
    }
  })
  ;(state as any).menuCatMeta = catMeta
  G.canOrder = !!m.canOrder
  ;(state as any).shopName = m.shopName
  ;(state as any).guestShopInfo = m.shopInfo || null
  ;(state as any).guestOpenNow = m.openNow !== false
  state.guestTableId = m.tableNo
  state.menu = m.products.map((p) => {
    const specs: string[] = []
    ;(p.specs || []).forEach((g) => g.options.forEach((op) => specs.push(op.name + (op.priceDelta ? ` +¥${yuan(op.priceDelta)}` : ''))))
    return {
      id: 'p' + p.id, _id: p.id, cat: catName[p.categoryId] || '', name: p.name, en: p.enName || '', picUrl: (p as any).picUrl || '', picUrls: (p as any).picUrl ? [(p as any).picUrl] : [], price: yuan(p.price),
      soldOut: p.soldOut || (Number((p as any).productType || 0) === 1 && (p as any).comboAvailable === false),
      remainQty: p.remainQty != null ? Number(p.remainQty) : null,
      soldOutReason: p.soldOutReason || null, windowText: p.windowText || null,
      featured: !!p.featured, sales: 0, abv: p.strength || 0, sweet: p.sweetness || 0, fresh: p.freshness || 0,
      desc: p.intro || p.flavor || '', comm: '', specs, isBottle: /瓶/.test(catName[p.categoryId] || ''), isGroupPkg: false,
      productType: Number((p as any).productType || 0),
      isCombo: Number((p as any).productType || 0) === 1,
      _comboGroups: Array.isArray((p as any).comboGroups) ? (p as any).comboGroups : [],
      comboAvailable: (p as any).comboAvailable !== false,
      comboDefaultSoldOut: !!(p as any).comboDefaultSoldOut,
      comboUnavailableReason: (p as any).comboUnavailableReason || '',
      _specs: p.specs || [], _recipes: p.recipes || [], _defaultAvailSkuId: p.defaultAvailSkuId || null,
      _skus: (p.skus || []).map((sk: any) => ({ ...sk, price: yuan(sk.price) })),
    }
  }) as any
  ;(state as any).menuCats = m.categories.map((c) => c.name).filter((n) => state.menu.some((x: any) => x.cat === n))
  state.lastGuestDrinkId = m.lastProductId ? 'p' + m.lastProductId : null as any
  // 本桌已点：照原型的形状放进这张桌里（"本桌已点"弹层读它）
  const items = b.lines.map((l: any, i) => ({ uid: 'b' + i, name: l.crossFrom ? `${l.name}（来自 ${l.crossFrom} 赠饮）` : l.name, spec: l.spec || '', qty: l.quantity, price: l.quantity ? yuan(l.amount) / l.quantity : 0, state: 'served', gifted: l.gift, paidOnline: l.paid && !l.gift, isBottle: false, isGroupPkg: false, rushed: false }))
  ;(state as any).tables = [{ id: m.tableNo, area: '', seats: 0, status: items.length ? 'occupied' : 'empty', guests: 0, staff: m.staffName || '', openedAt: '', minSpend: 0, deposit: 0, linkedTo: null, vipHint: '', _live: true, _total: 0,
    subBills: [{ label: '主单', partialPaid: 0, partialLogs: [], items, _live: true, _unpaid: yuan(b.unpaid) }] },
    // 能送酒的邻桌：只有桌号和人数（"请邻桌喝一杯"弹层读它）
    ...ns.map((n) => ({ id: n.tableNo, area: '邻桌', seats: 0, status: 'occupied', guests: n.guests, staff: '', openedAt: '', minSpend: 0, deposit: 0, linkedTo: null, vipHint: '', _live: true, _total: 0, subBills: [] }))]
  state.lockers = ws.map((w, i) => ({ slot: w.locker || `存酒${i + 1}`, occupied: true, inUseTable: null, guest: w.customerName, phone: '', tail: '', wine: w.productName, remain: Math.round(w.remain / 10), expireDays: w.daysLeft != null ? w.daysLeft : 0, code: '1KB', cardNo: '', takeCode: '', pref: '', _id: w.id, _requested: !!w.requested }))
  state.guestPickupRequested = ws.some((w) => w.requested)
}
// 1.0.0 Batch 1：微信小程序获取登录 code 与拉起原生支付（H5/体验环境优雅降级）
function getMpWxCode(): Promise<string | undefined> {
  return new Promise((resolve) => {
    // #ifdef MP-WEIXIN
    try {
      uni.login({
        provider: 'weixin',
        success: (res: any) => resolve(res && res.code ? String(res.code) : undefined),
        fail: () => resolve(undefined),
      })
      return
    } catch (_) {}
    // #endif
    resolve(undefined)
  })
}

function invokeMpPay(params: Record<string, string>): Promise<boolean> {
  return new Promise((resolve) => {
    // #ifdef MP-WEIXIN
    try {
      ;(uni as any).requestPayment({
        provider: 'wxpay',
        timeStamp: params.timeStamp || '',
        nonceStr: params.nonceStr || '',
        package: params.package || '',
        signType: params.signType || 'RSA',
        paySign: params.paySign || '',
        success: () => resolve(true),
        fail: () => resolve(false),
      })
      return
    } catch (_) {}
    // #endif
    resolve(false)
  })
}

async function pollGuestPayment(target: { paymentId?: number | null; payNo?: string | null }): Promise<'paid' | 'orphan' | 'canceled' | 'pending'> {
  for (let i = 0; i < 8; i++) {
    try {
      const st = await Api.guestPayStatus(G.t, target, i >= 2)
      if (st.paid) return 'paid'
      if (st.orphan) return 'orphan'
      if (st.canceled) return 'canceled'
    } catch (_) {}
    await new Promise((r) => setTimeout(r, 1200))
  }
  return 'pending'
}

function shouldResetPayRid(e: any): boolean {
  const code = e && e.code
  return code === Api.REQUEST_ID_REUSED
    || code === Api.PAYMENT_NOT_PENDING
    || code === Api.PREPAY_CANCEL_INVALID
    || code === Api.PAY_PAYLOAD_MISMATCH
}

// 客人自己点单（1.0.0 Batch 1：同时支持模拟到账与真支付通道异步闭环；按购物车指纹自动换 rid 防改单错付）
export const guestRid = ridKeeper()
let guestCartSig = ''
export async function guestPayCart() {
  if ((state as any).guestOpenNow === false) return notYet('门店当前非营业时段，暂不接受扫码点单')
  if (!G.canOrder) return notYet('扫码付款要等支付通道开通，先请店员点单')
  if (live.busy) return
  const items: any[] = []
  Object.keys(state.guestCart || {}).sort().forEach((k) => {
    const e = (state.guestCart as any)[k]
    const m: any = state.menu.find((x: any) => x.id === e.menuId)
    if (!m || !e.qty) return
    items.push({
      productId: m._id,
      skuId: m._defaultAvailSkuId || undefined,
      quantity: e.qty,
      specs: specsFor(m, e.spec).map((x: any) => ({ group: x.group, option: x.option })),
      recipeOptionIds: Array.isArray(e.recipeOptionIds) ? e.recipeOptionIds : undefined,
      comboPicks: Array.isArray(e.comboPicks) && e.comboPicks.length ? e.comboPicks : undefined,
    })
  })
  if (!items.length) return
  const cartSig = JSON.stringify(items)
  if (cartSig !== guestCartSig) {
    guestRid.done()
    guestCartSig = cartSig
  }
  live.busy = true
  try {
    const wxCode = await getMpWxCode()
    const r = await Api.guestOrder(G.t, items, guestRid.get(), wxCode)
    if (r.paid === false && (r.paymentId || r.payNo)) {
      if (r.payKind === 'mp' && r.payParams && Object.keys(r.payParams).length > 0) {
        const okPay = await invokeMpPay(r.payParams)
        if (!okPay) {
          showToast('已取消支付，未出单', true)
          return
        }
      } else if (r.payKind === 'qr') {
        showToast('请使用微信扫桌码在小程序内完成支付', true)
        return
      }
      const st = await pollGuestPayment({ paymentId: r.paymentId, payNo: r.payNo })
      if (st === 'paid') {
        guestRid.done(); guestCartSig = ''
        state.guestCart = {}
        await refreshGuest().catch(() => {})
        openOverlay('GuestPayTicket', { tableId: r.tableNo, names: r.names, sum: yuan(r.amount) })
      } else if (st === 'orphan') {
        guestRid.done(); guestCartSig = ''
        showToast('支付已扣款但本桌已结账，系统已通知门店原路退回', true)
      } else if (st === 'canceled') {
        guestRid.done(); guestCartSig = ''
        showToast('订单支付已取消', true)
      } else {
        showToast('支付确认中，请稍后刷新查看已点清单', true)
      }
      return
    }
    guestRid.done(); guestCartSig = ''
    state.guestCart = {}
    await refreshGuest().catch(() => {})
    openOverlay('GuestPayTicket', { tableId: r.tableNo, names: r.names, sum: yuan(r.amount) })
  } catch (e: any) { if (shouldResetPayRid(e)) { guestRid.done(); guestCartSig = '' } fail(e) } finally { live.busy = false }
}
// 请邻桌喝一杯：先付后出（1.0.0 Batch 1：支持真通道异步支付；按赠酒参数指纹自动换 rid 防改桌改酒错付）
export const giftGuestRid = ridKeeper()
let giftFormSig = ''
export async function commitCrossTableGift() {
  if (!G.canOrder) return notYet('请邻桌喝一杯要等支付通道开通')
  if (live.busy) return
  const f = state.crossGiftForm
  const drink: any = state.menu.find((x: any) => x.id === f.drinkId)
  if (!f.targetTable || !drink) return
  const formSig = `${f.targetTable}|${drink._id}|${!!f.anonymous}|${f.message || ''}`
  if (formSig !== giftFormSig) {
    giftGuestRid.done()
    giftFormSig = formSig
  }
  live.busy = true
  try {
    const wxCode = await getMpWxCode()
    const r = await Api.guestGift(G.t, f.targetTable, drink._id, !!f.anonymous, f.message || '', giftGuestRid.get(), wxCode)
    if (r.paid === false && (r.paymentId || r.payNo)) {
      if (r.payKind === 'mp' && r.payParams && Object.keys(r.payParams).length > 0) {
        const okPay = await invokeMpPay(r.payParams)
        if (!okPay) {
          showToast('已取消支付，未送出', true)
          return
        }
      } else if (r.payKind === 'qr') {
        showToast('请使用微信扫桌码在小程序内完成支付', true)
        return
      }
      const st = await pollGuestPayment({ paymentId: r.paymentId, payNo: r.payNo })
      if (st === 'paid') {
        giftGuestRid.done(); giftFormSig = ''
        openOverlay('CrossGiftSuccess', { targetId: r.targetNo, drinkName: r.drinkName, drinkPrice: yuan(r.price), fromLabel: r.fromLabel, message: r.message })
      } else if (st === 'orphan') {
        giftGuestRid.done(); giftFormSig = ''
        showToast('邻桌刚已结账离场，已通知门店原路退回您的付款', true)
      } else if (st === 'canceled') {
        giftGuestRid.done(); giftFormSig = ''
        showToast('赠酒支付已取消', true)
      } else {
        showToast('支付确认中，确认后将自动送达邻桌', true)
      }
      return
    }
    giftGuestRid.done(); giftFormSig = ''
    openOverlay('CrossGiftSuccess', { targetId: r.targetNo, drinkName: r.drinkName, drinkPrice: yuan(r.price), fromLabel: r.fromLabel, message: r.message })
  } catch (e: any) { if (shouldResetPayRid(e)) { giftGuestRid.done(); giftFormSig = '' } fail(e) } finally { live.busy = false }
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
  const l: any = state.lockers.find((x: any) => x._id === key) || state.lockers.find((x: any) => x.slot === key)
  if (!l) return
  try { await Api.guestWinePickup(G.t, l._id); l._requested = true; state.guestPickupRequested = true; closeOverlay(); showToast('已通知服务员前往酒柜取酒') } catch (e) { fail(e) }
}
export async function openGuestTableBillModal() {
  await refreshGuest().catch(() => {})
  openOverlay('GuestTableBill')
}

// 一键置顶：置顶的酒在客人酒单里排最前、标"主理人推荐"
export async function toggleBossFeatureWine(mid: string) {
  const m: any = state.menu.find((x: any) => x.id === mid)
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
  const v = Math.max(0, Number((tmp as any).fixedDailyEdit) || 0)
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
