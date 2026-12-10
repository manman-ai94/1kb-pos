// @ts-nocheck
// 6.2 店员点单：照 Gemini 原型（第 1490 到 1610 行）原样搬的。renderOrderingView 在 views/OrderingView.vue，
// 规格面板的 HTML 在 overlays/OrderSpecModal.vue。
import * as L from '../live'
import { live } from '../live'
import { state, tmp, uid, showToast, openOverlay, closeOverlay } from '../core'
import { claimTableResponsibility, openTableDetail } from './tables'

// ==================== 2. Staff Ordering ====================
export function startOrdering() {
  const t = state.tables.find(x => x.id === state.activeTableId);
  if (t && t.status === 'claim') claimTableResponsibility(t.id);
  closeOverlay();
  state.orderDraft = [];
  state.subScreen = 'ordering';
}

export function toggleSoldOut(menuId) {
  if (live.on) return L.toggleSoldOut(menuId);
  const m = state.menu.find(x => x.id === menuId);
  if (!m) return;
  m.soldOut = !m.soldOut;
  showToast(m.soldOut ? `${m.name} 已沽清 · 客人端同步售罄` : `${m.name} 已恢复在售`);
}

export function quickAddDraft(menuId, spec?, hold?) {
  if (live.on) return L.quickAddDraft(menuId, spec, hold);
  const m = state.menu.find(x => x.id === menuId);
  if (!m) return;
  const chosenSpec = spec || m.specs[0] || '标准';
  const extra = chosenSpec.includes('+¥20') ? 20 : chosenSpec.includes('+¥25') ? 25 : 0;
  state.orderDraft.push({
    uid: uid(), menuId: m.id, name: m.name, spec: chosenSpec, qty: 1, price: m.price + extra,
    state: hold ? 'held' : 'served', gifted: false, paidOnline: false, isBottle: !!m.isBottle, isGroupPkg: !!m.isGroupPkg, rushed: false
  });
  showToast(`已加：${m.name}`);
}

export function openOrderSpecModal(menuId) {
  const m = state.menu.find(x => x.id === menuId);
  tmp.specChosen = m.specs[0] || '标准';
  tmp.specHold = false;
  openOverlay('OrderSpecModal', { menuId: m.id });
}

export function submitOrderDraft() {
  if (live.on) return L.submitOrderDraft();
  if (!state.orderDraft.length) return;
  const t = state.tables.find(x => x.id === state.activeTableId);
  state.orderDraft.forEach(d => {
    const m = state.menu.find(x => x.id === d.menuId);
    if (m) m.sales = (m.sales || 0) + d.qty;
  });
  t.subBills[state.activeSubBillIdx].items.unshift(...state.orderDraft);
  const cnt = state.orderDraft.length;
  state.orderDraft = [];
  state.subScreen = null;
  openTableDetail(t.id);
  showToast(`已落单 ${cnt} 份 · 吧台自动出票`);
}
