// @ts-nocheck
// 6.2 结账：照 Gemini 原型（第 1612 到 1910 行）原样搬的。renderCheckoutView 在 views/CheckoutView.vue，
// 三块弹层的 HTML 在 overlays/SplitTenderModal.vue、WhiteQrPaymentModal.vue、CreditSignerModal.vue。
import * as L from '../live'
import { live } from '../live'
import { state, tmp, uid, fmt, showToast, openOverlay, closeOverlay, adjustRevenue, tableTotalSpend } from '../core'
import { openTableDetail } from './tables'

// ==================== 3. Checkout ====================
export function startCheckout() {
  if (live.on) return L.startCheckout();
  closeOverlay();
  state.checkout = { discountRate: 1, roundZero: false, splitMode: false, splitSelected: [], includeLinked: true, waiveMinSpend: false };
  state.subScreen = 'checkout';
}

export function calcCheckoutMetrics() {
  if (live.on) return L.calcCheckoutMetrics();
  const t = state.tables.find(x => x.id === state.activeTableId);
  const sb = t.subBills[state.activeSubBillIdx];
  const isSingleSubBill = t.subBills.length === 1;
  const linkedT = isSingleSubBill && t.linkedTo && state.checkout.includeLinked ? state.tables.find(x => x.id === t.linkedTo) : null;
  const activeItems = [...sb.items, ...(linkedT ? linkedT.subBills.flatMap(x => x.items) : [])].filter(i => !i.gifted && !i.paidOnline);

  let targetItems = activeItems;
  if (state.checkout.splitMode) targetItems = activeItems.filter(i => state.checkout.splitSelected.includes(i.uid));

  const groupItems = targetItems.filter(i => i.isGroupPkg);
  const normalItems = targetItems.filter(i => !i.isGroupPkg);

  const groupDue = groupItems.reduce((s, i) => s + i.price * i.qty, 0);
  const normalRaw = normalItems.reduce((s, i) => s + i.price * i.qty, 0);
  let normalAfter = Math.max(0, Math.round(normalRaw * state.checkout.discountRate));
  if (state.checkout.roundZero) normalAfter = Math.floor(normalAfter / 10) * 10;

  const totalSpentAll = tableTotalSpend(t);
  const minDiff = (isSingleSubBill && !state.checkout.splitMode && !state.checkout.waiveMinSpend && t.minSpend > totalSpentAll) ? (t.minSpend - totalSpentAll) : 0;
  const depositDeduct = (isSingleSubBill && !state.checkout.splitMode) ? (t.deposit || 0) : 0;
  const persistedPaid = state.checkout.splitMode ? 0 : (sb.partialPaid || 0) + (linkedT ? linkedT.subBills.reduce((s, x) => s + (x.partialPaid || 0), 0) : 0);

  const rawNet = normalAfter + minDiff - depositDeduct - persistedPaid;
  const depositRefund = rawNet < 0 ? Math.abs(rawNet) : 0;
  const normalDue = Math.max(0, rawNet);

  return { t, sb, isSingleSubBill, linkedT, activeItems, groupItems, groupDue, normalRaw, normalDue, minDiff, depositDeduct, persistedPaid, depositRefund };
}

export function toggleSplitPick(u) {
  const arr = state.checkout.splitSelected;
  const i = arr.indexOf(u);
  if (i === -1) arr.push(u); else arr.splice(i, 1);
}

export function verifyGroupVouchersNow() {
  if (live.on) return L.verifyGroupVouchersNow();
  const m = calcCheckoutMetrics();
  if (!m.groupItems.length) return;
  m.groupItems.forEach(it => { it.paidOnline = true; it.spec += ' · 券已核'; });
  adjustRevenue('group', m.groupDue, 0);
  state.orders.unshift({ id: uid(), table: m.t.id + ' (团购)', time: '刚刚', total: m.groupDue, pay: '美团团购券', channel: 'group', staff: m.t.staff || state.currentStaff, tag: '团购', reversed: false, lines: m.groupItems.map(i => ({ name: i.name, qty: i.qty, price: i.price })) });
  showToast(`已核销美团团购券 ${fmt(m.groupDue)} · 已持久落账`);
}

export function openSplitTenderModal(maxDue) {
  if (live.on && L.checkoutLost()) return L.leaveLostCheckout();
  tmp.splitTenderVal = Math.min(200, maxDue);
  openOverlay('SplitTenderModal', { maxDue });
}

export function recordPartialTender(label, ch, maxDue) {
  if (live.on) return L.recordPartialTender(label, ch, maxDue);
  const v = Math.min(maxDue, Math.max(0, Number(tmp.splitTenderVal) || 0));
  if (v <= 0) return;
  const m = calcCheckoutMetrics();
  m.sb.partialPaid = (m.sb.partialPaid || 0) + v;
  adjustRevenue(ch, v, 0);
  state.orders.unshift({ id: uid(), table: m.t.id + ' (分次)', time: '刚刚', total: v, pay: label, channel: ch, staff: m.t.staff || state.currentStaff, tag: '分次', reversed: false, lines: [{ name: `${m.t.id} 混合分开收款`, qty: 1, price: v }] });
  closeOverlay();
  showToast(`已落库实收 ${label} ${fmt(v)}`);
}

export function openWhiteQrPaymentModal(due) {
  if (live.on && L.checkoutLost()) return L.leaveLostCheckout();
  const m = calcCheckoutMetrics();
  if (state.checkout.splitMode && !state.checkout.splitSelected.length) { showToast('请先勾选要分账结算的酒水', true); return; }
  if (m.groupDue > 0) { showToast('请先核销团购套餐券', true); return; }
  tmp.qrChannel = '微信支付';
  tmp.qrKey = 'wx';
  openOverlay('WhiteQrPaymentModal', { due, tableId: m.t.id });
}

export function openCreditSignerModal(due) {
  if (live.on) return L.openCreditSignerModal(due);
  const m = calcCheckoutMetrics();
  if (state.checkout.splitMode && !state.checkout.splitSelected.length) { showToast('请先勾选要分账的酒水', true); return; }
  if (m.groupDue > 0) { showToast('团购套餐不可签单，请先核销团购券', true); return; }
  const signers = ['陈股东', '老板本人', '王总（协议）'];
  openOverlay('CreditSignerModal', { due, signers });
}

export function commitCreditTab(signer, due) {
  if (live.on) return L.commitCreditTab(signer);
  const m = calcCheckoutMetrics();
  state.creditTabs.unshift({ id: uid(), signer, table: m.t.id, amt: due, time: '刚刚', note: '台面签单挂账', settled: false });
  finalizeTableAfterPay(m, '签单挂账 · ' + signer, 'credit', due, true);
  closeOverlay();
  showToast(`${m.t.id} 已挂账至 ${signer} · 不计入今日实收`);
}

export function payNormal(label, ch, due) {
  if (live.on) return L.payNormal(label, ch, due);
  const m = calcCheckoutMetrics();
  if (state.checkout.splitMode && !state.checkout.splitSelected.length) { showToast('请先勾选要分账结算的酒水', true); return; }
  if (m.groupDue > 0) { showToast('请先核销团购套餐券', true); return; }
  if (due > 0) adjustRevenue(ch, due, 1);
  else state.dashboardData.today.orders += 1;

  if (due > 0) {
    const commEarn = Math.round(due * 0.08);
    if (commEarn > 0) state.commissions.unshift({ item: `${m.t.id} 结账提成`, table: m.t.id, staff: m.t.staff || state.currentStaff, time: '刚刚', rule: '8% · 已入账', earn: commEarn });
  }
  finalizeTableAfterPay(m, label, ch, due, false);
  showToast(`${m.t.id} 结清成功 · ${label} ${fmt(due)}`);
}

export function finalizeTableAfterPay(m, method, ch, paidNow, isCredit) {
  const c = state.checkout;
  if (c.splitMode) {
    m.activeItems.forEach(it => { if (c.splitSelected.includes(it.uid)) it.paidOnline = true; });
    state.orders.unshift({ id: uid(), table: m.t.id + ' (分账)', time: '刚刚', total: paidNow, pay: method, channel: ch, staff: m.t.staff || state.currentStaff, tag: isCredit ? '签单' : '分账', reversed: false, lines: m.activeItems.filter(i => c.splitSelected.includes(i.uid)).map(i => ({ name: i.name, qty: i.qty, price: i.price })) });
    state.subScreen = null;
    openTableDetail(m.t.id);
    return;
  }

  state.orders.unshift({
    id: uid(), table: m.linkedT ? `${m.t.id}+${m.linkedT.id}` : !m.isSingleSubBill ? `${m.t.id} (${m.sb.label})` : m.t.id,
    time: '刚刚', total: paidNow, pay: method, channel: ch, staff: m.t.staff || state.currentStaff, tag: isCredit ? '签单' : '', reversed: false,
    lines: m.activeItems.map(i => ({ name: i.name, qty: i.qty, price: i.price }))
  });

  if (!m.isSingleSubBill) {
    m.t.subBills.splice(state.activeSubBillIdx, 1);
    state.activeSubBillIdx = 0;
    state.subScreen = null;
    openTableDetail(m.t.id);
    return;
  }

  // 6.3 母本：结清直接回空台，没有"待清台"这一步（联台的那一张也一样）
  m.t.status = 'empty'; m.t.guests = 0; m.t.staff = ''; m.t.openedAt = '';
  m.t.vipHint = isCredit ? `已签单 ${fmt(paidNow)}` : `已结清 ${fmt(paidNow + m.persistedPaid)}`;
  m.t.subBills = []; m.t.deposit = 0;
  if (m.linkedT) {
    m.linkedT.status = 'empty'; m.linkedT.guests = 0; m.linkedT.staff = ''; m.linkedT.openedAt = '';
    m.linkedT.vipHint = `随 ${m.t.id} 联台结清`;
    m.linkedT.subBills = []; m.linkedT.linkedTo = null;
    m.t.linkedTo = null;
  }
  state.subScreen = null;
  state.tab = 'tables';
}
