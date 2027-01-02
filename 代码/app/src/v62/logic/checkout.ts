// @ts-nocheck
// 6.2 结账：照 Gemini 原型（第 1612 到 1910 行）原样搬的。renderCheckoutView 在 views/CheckoutView.vue，
// 三块弹层的 HTML 在 overlays/SplitTenderModal.vue、WhiteQrPaymentModal.vue、CreditSignerModal.vue。
import * as L from '../live'
import { live } from '../live'
import { state, tmp, uid, fmt, showToast, openOverlay, closeOverlay, adjustRevenue, tableTotalSpend, activeSubBill } from '../core'
import { openTableDetail } from './tables'

// ==================== 3. Checkout ====================
export function startCheckout(splitUids?, batchMeta?) {
  const curT = state.tables.find(x => x.id === state.activeTableId);
  const hasAudit = !!(curT && (curT.pendingVoidCount > 0 || (curT.subBills || []).some(sb => (sb.items || []).some(i => i.pendingVoid))));
  if (hasAudit) {
    showToast('本桌有待审批退品（审），请先审核后再结账', true);
    return;
  }
  if (live.on) return L.startCheckout(splitUids, batchMeta);
  closeOverlay();
  const pick = Array.isArray(splitUids) && splitUids.length ? [...splitUids] : [];
  state.checkout = {
    discountRate: 1,
    roundZero: false,
    wipeAmount: 0,
    splitMode: pick.length > 0,
    splitSelected: pick,
    includeLinked: pick.length === 0,
    waiveMinSpend: false,
    targetBatchId: batchMeta && Number(batchMeta.batchId) > 0 ? Number(batchMeta.batchId) : null,
    targetBatchNo5: batchMeta && batchMeta.orderNo5 ? String(batchMeta.orderNo5) : '',
    targetBatchPrepay: !!(batchMeta && batchMeta.isPrepayPending),
  };
  state.subScreen = 'checkout';
}

// 0.8.0 #7 自定义抹零金额（单位：元，0 表示取消抹零）
export function applyWipeAmount(amountYuan) {
  const v = Math.max(0, Math.round((Number(amountYuan) || 0) * 100) / 100);
  if (live.on) return L.applyWipeAmount(v);
  state.checkout.wipeAmount = v;
  state.checkout.roundZero = false;
  showToast(v > 0 ? `已抹零 ${fmt(v)}` : '已取消抹零');
}

export function calcCheckoutMetrics() {
  if (live.on) return L.calcCheckoutMetrics();
  const t = state.tables.find(x => x.id === state.activeTableId);
  const sb = activeSubBill(t) || { items: [], partialPaid: 0 };
  const isSingleSubBill = t.subBills.length === 1;
  const linkedT = isSingleSubBill && t.linkedTo && state.checkout.includeLinked ? state.tables.find(x => x.id === t.linkedTo) : null;
  const activeItems = [...sb.items, ...(linkedT ? linkedT.subBills.flatMap(x => x.items) : [])].filter(i => !i.gifted && !i.paidOnline && !i.voided);

  let targetItems = activeItems;
  if (state.checkout.splitMode) targetItems = activeItems.filter(i => state.checkout.splitSelected.includes(i.uid));

  const groupItems = targetItems.filter(i => i.isGroupPkg);
  const normalItems = targetItems.filter(i => !i.isGroupPkg);

  const groupDue = groupItems.reduce((s, i) => s + i.price * i.qty, 0);
  const normalRaw = normalItems.reduce((s, i) => s + i.price * i.qty, 0);
  let normalAfter = Math.max(0, Math.round(normalRaw * (state.checkout.discountRate || 1)));
  if (state.checkout.roundZero) normalAfter = Math.floor(normalAfter / 10) * 10;
  const wipeAmt = Math.min(normalAfter, Math.max(0, Number(state.checkout.wipeAmount) || 0));
  normalAfter = Math.max(0, Math.round((normalAfter - wipeAmt) * 100) / 100);

  const totalSpentAll = tableTotalSpend(t);
  const minDiff = (isSingleSubBill && !state.checkout.splitMode && !state.checkout.waiveMinSpend && t.minSpend > totalSpentAll) ? (t.minSpend - totalSpentAll) : 0;
  const depositDeduct = (isSingleSubBill && !state.checkout.splitMode) ? (t.deposit || 0) : 0;
  const persistedPaid = state.checkout.splitMode
    ? (Number(state.checkout.splitPartialPaid) || 0)
    : (sb.partialPaid || 0) + (linkedT ? linkedT.subBills.reduce((s, x) => s + (x.partialPaid || 0), 0) : 0);

  const rawNet = normalAfter + minDiff - depositDeduct - persistedPaid;
  const depositRefund = rawNet < 0 ? Math.abs(rawNet) : 0;
  const normalDue = Math.max(0, rawNet);

  return { t, sb, isSingleSubBill, linkedT, activeItems, groupItems, groupDue, normalRaw, normalDue, minDiff, depositDeduct, persistedPaid, depositRefund, wipeAmount: wipeAmt };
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
  showToast(`已验美团团购券 ${fmt(m.groupDue)} · 已持久落账`);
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
  if (state.checkout.splitMode) {
    state.checkout.splitPartialPaid = Math.round(((Number(state.checkout.splitPartialPaid) || 0) + v) * 100) / 100;
  } else {
    m.sb.partialPaid = (m.sb.partialPaid || 0) + v;
  }
  adjustRevenue(ch, v, 0);
  state.orders.unshift({ id: uid(), table: m.t.id + ' (分次)', time: '刚刚', total: v, pay: label, channel: ch, staff: m.t.staff || state.currentStaff, tag: '分次', reversed: false, lines: [{ name: `${m.t.id} 混合分开收款`, qty: 1, price: v }] });
  closeOverlay();
  showToast(`已落库实收 ${label} ${fmt(v)}`);
}

export function openWhiteQrPaymentModal(due, initChannel?: 'wx' | 'ali') {
  if (live.on && L.checkoutLost()) return L.leaveLostCheckout();
  const m = calcCheckoutMetrics();
  if (state.checkout.splitMode && !state.checkout.splitSelected.length) { showToast('请先勾选要分账结账的酒水', true); return; }
  if (m.groupDue > 0) { showToast('请先验团购套餐券', true); return; }
  const label = initChannel === 'ali' ? '支付宝' : '微信支付';
  const chKey = initChannel === 'ali' ? 'ali' : 'wx';
  tmp.pendingMixedScan = null;
  tmp.pendingCashCall = null;
  tmp.pendingSplitQr = null;
  tmp.qrChannel = label;
  tmp.qrKey = chKey;
  // 1.0.8 P1-1：¥0 结清/定金退余款直接走后端结清；正式真支付通道（!fakePay）必先调后端建待付单再开 WhiteQrPaymentModal
  if (live.on && (due <= 0 || !L.isFakePayEnabled())) {
    L.payNormal(label, chKey, due);
    return;
  }
  openOverlay('WhiteQrPaymentModal', { due, tableId: m.t.id });
}

// 0.8.0 #6 白底收款码确认入口（支持普通整单/按单扫码、分开收扫码与组合付余款扫码；统一由内部 await 成功后关窗）
export async function confirmQrPayment(chLabel, chKey, due) {
  if (live.on && tmp.pendingMixedScan) {
    return L.confirmPendingMixedScan();
  }
  if (live.on && tmp.pendingSplitQr) {
    return L.confirmSplitQr(chLabel, chKey, due);
  }
  // 0.9.3 #8 没有现金权限的人组合付：扫码那一部分到账后，把剩下的现金推给吧台
  if (tmp.pendingCashCall) {
    if (live.on) return L.confirmScanThenCallCash();
    const pc = tmp.pendingCashCall;
    tmp.pendingCashCall = null;
    const t = state.tables.find(x => x.id === pc.tid);
    adjustRevenue(pc.chKey, pc.scanYuan, 0);
    if (t) { t.cashCall = true; t.status = 'precheck'; }
    closeOverlay();
    state.subScreen = null;
    state.tab = 'tables';
    showToast(`${pc.tid} ${pc.chLabel} ${fmt(pc.scanYuan)} 已到账 · 剩余现金 ${fmt(pc.cashYuan)} 已推给吧台收`);
    return;
  }
  const r = await payNormal(chLabel, chKey, due);
  if (!live.on) closeOverlay();
  return r;
}

// 0.9.3 #8 没有"经手现金"权限的人在结账页点现金：不收钱，推一条待收现金给吧台（金额 = 本次应付现金）
export function requestCashierFromCheckout(cashAmt) {
  const m = calcCheckoutMetrics();
  if (m.linkedT) { showToast('联台合并结账请先取消合并，再逐桌呼吧台', true); return; }
  if (live.on) {
    if (L.checkoutLost()) return L.leaveLostCheckout();
    return L.requestCashierForCash(m.t.id, cashAmt, L.checkoutOrderId());
  }
  m.t.cashCall = true;
  m.t.status = 'precheck';
  state.subScreen = null;
  state.tab = 'tables';
  showToast(`已推给吧台收现金 ${m.t.id} ${fmt(cashAmt)}（不算实收，吧台确认入箱才算）`, true);
}

// 0.9.3 #8 没有"经手现金"权限的人：现金 + 微信/支付宝组合付，先扫码，到账后再推剩下的现金
export function payScanThenCallCash(cashAmt, chLabel, chKey, scanAmt) {
  const cash = Math.max(0, Number(cashAmt) || 0);
  const scan = Math.max(0, Number(scanAmt) || 0);
  if (live.on) return L.payScanThenCallCash(cash, chLabel, chKey, scan);
  const m = calcCheckoutMetrics();
  if (m.groupDue > 0) { showToast('请先验团购套餐券', true); return; }
  tmp.pendingMixedScan = null;
  tmp.pendingCashCall = { tid: m.t.id, cashYuan: cash, scanYuan: scan, chKey, chLabel };
  tmp.qrChannel = chKey === 'ali' ? '支付宝' : '微信支付';
  tmp.qrKey = chKey === 'ali' ? 'ali' : 'wx';
  openOverlay('WhiteQrPaymentModal', { due: scan, tableId: m.t.id });
}

// 0.7.1 / 0.7.4 / 0.8.0 #6 #14 现金确认后记账
export function confirmCashCheckout(cashAmt, maxDue) {
  if (maxDue <= 0) {
    return payNormal('现金', 'cash', 0);
  }
  const v = Math.min(maxDue, Math.max(0, Number(cashAmt) || 0));
  if (v <= 0) { showToast('请填写大于 0 的现金金额', true); return; }
  if (v >= maxDue - 0.001) {
    return payNormal('现金', 'cash', maxDue);
  }
  if (state.checkout.splitMode) {
    showToast('按单组合支付请填完现金后，点击下方「微信」或「支付宝」付余款', true);
    return;
  }
  tmp.splitTenderVal = v;
  return recordPartialTender('现金', 'cash', maxDue);
}

// 0.7.1 #14 混合收款：输入现金金额后点击剩余的微信/支付宝，一键记入现金+微信/支付宝
export function payCashPlusChannel(cashAmt, chLabel, chKey, remAmt) {
  const cash = Math.max(0, Number(cashAmt) || 0);
  const rem = Math.max(0, Number(remAmt) || 0);
  if (live.on) return L.payCashPlusChannel(cash, chLabel, chKey, rem);
  const m = calcCheckoutMetrics();
  if (state.checkout.splitMode && !state.checkout.splitSelected.length) { showToast('请先勾选要分账结账的酒水', true); return; }
  if (m.groupDue > 0) { showToast('请先验团购套餐券', true); return; }
  if (cash > 0) adjustRevenue('cash', cash, 0);
  if (rem > 0) adjustRevenue(chKey, rem, 1);
  else state.dashboardData.today.orders += 1;
  const total = cash + rem;
  if (total > 0) {
    const commEarn = Math.round(total * 0.08);
    if (commEarn > 0) state.commissions.unshift({ item: `${m.t.id} 结账提成`, table: m.t.id, staff: m.t.staff || state.currentStaff, time: '刚刚', rule: '8% · 已入账', earn: commEarn });
  }
  finalizeTableAfterPay(m, cash > 0 ? `现金 ¥${cash} + ${chLabel} ¥${rem}` : chLabel, cash > 0 ? `cash+${chKey}` : chKey, total, false);
  showToast(`${m.t.id} 结清成功 · 现金 ${fmt(cash)} + ${chLabel} ${fmt(rem)}`);
}

export function openCreditSignerModal(due) {
  if (live.on) return L.openCreditSignerModal(due);
  const m = calcCheckoutMetrics();
  if (state.checkout.splitMode && !state.checkout.splitSelected.length) { showToast('请先勾选要挂账的酒水', true); return; }
  if (m.groupDue > 0) { showToast('团购套餐不可挂账，请先验团购券', true); return; }
  const staffList = [
    { userId: 1, name: '店主', staffNo: '001', owner: true, unlimited: true, creditSignCap: null, creditInFlight: 0, creditLeft: null },
    { userId: 2, name: '阿杰', staffNo: '002', owner: false, unlimited: false, creditSignCap: 500000, creditInFlight: 0, creditLeft: 500000 },
  ];
  openOverlay('CreditSignerModal', { due, staffList });
}

export function commitCreditTab(creditStaffUserId, signerName, due) {
  if (live.on) return L.commitCreditTab(creditStaffUserId, signerName);
  const m = calcCheckoutMetrics();
  state.creditTabs.unshift({ id: uid(), signer: signerName, table: m.t.id, amt: due, time: '刚刚', note: '台面挂账', settled: false });
  finalizeTableAfterPay(m, '挂账 · ' + signerName, 'credit', due, true);
  closeOverlay();
  showToast(`${m.t.id} 已挂账至 ${signerName}（留桌不清台）· 不计入今日实收`);
}

export function payNormal(label, ch, due) {
  if (live.on) return L.payNormal(label, ch, due);
  const m = calcCheckoutMetrics();
  if (state.checkout.splitMode && !state.checkout.splitSelected.length) { showToast('请先勾选要分账结账的酒水', true); return; }
  if (m.groupDue > 0) { showToast('请先验团购套餐券', true); return; }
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
    m.activeItems.forEach(it => {
      if (c.splitSelected.includes(it.uid)) {
        it.paidOnline = true;
        it._payMethod = (Number(c.splitPartialPaid) || 0) > 0 ? 'mix' : (ch || 'wx');
      }
    });
    c.splitPartialPaid = 0;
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

  // 0.8.0 #14 & v1.7.0 #6：挂账永不自动清台；普通收款关闭自动清台时也标已付留桌
  if ((isCredit || !state.autoClearAfterPay) && !m.linkedT) {
    m.activeItems.forEach(it => {
      it.paidOnline = true;
      it._payMethod = isCredit ? 'credit' : (ch || 'wx');
    });
    state.subScreen = null;
    openTableDetail(m.t.id);
    return;
  }

  // 6.3 母本：开启自动清台 / 签单 / 联台结清时直接回空台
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
