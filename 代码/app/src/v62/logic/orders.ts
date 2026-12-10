// @ts-nocheck
// 6.2 订单页的逻辑：照 Gemini 原型（界面稿/6.2-终极重画/1kb_pos_redesign_studio.html 第 1944 到 2001 行）原样搬的。
// 原型里拼 HTML 的那一段在 overlays/OrderDetailModal.vue。
import * as L from '../live'
import { live } from '../live'
import { state, fmt, showToast, openOverlay, closeOverlay, adjustRevenue } from '../core'

export function openOrderDetailModal(oid) {
  const o = state.orders.find(x => x.id === oid);
  if (!o) return;
  // canSwitchChannel 跟着单子变，放在弹层自己的 computed 里算
  openOverlay('OrderDetailModal', { oid });
}

export function changeOrderChannel(oid, newCh, newLabel) {
  if (live.on) return L.changeOrderChannel(oid, newCh, newLabel);
  const o = state.orders.find(x => x.id === oid);
  if (!o || o.reversed || o.channel === newCh) return;
  const oldCh = o.channel;
  const oldLabel = o.pay;
  adjustRevenue(oldCh, -o.total, 0);
  adjustRevenue(newCh, o.total, 0);
  o.channel = newCh; o.pay = newLabel;
  state.auditLogs.unshift({ type: 'void', title: `改收款方式 · ${o.table} ${fmt(o.total)}`, sub: `${oldLabel} → ${newLabel} · ${state.currentStaff} · 刚刚` });
  // 原型这里是 openOrderDetailModal(oid); renderApp(); 只为把开着的弹层再画一遍，这里弹层自己跟着变
  showToast(`已改为 ${newLabel} · 渠道与现金账同步修正`);
}

export function reverseOrderInPlace(oid) {
  if (live.on) return L.reverseOrderInPlace(oid);
  const o = state.orders.find(x => x.id === oid);
  if (!o || o.reversed) return;
  o.reversed = true;
  if (o.tag !== '签单') {
    adjustRevenue(o.channel || 'wx', -o.total, -1);
    if (o.channel === 'cash') state.shift.cashRefunds += o.total;
  }
  state.auditLogs.unshift({ type: 'void', title: `原位反结账冲回 · ${o.table} −${fmt(o.total)}`, sub: `原渠道 ${o.pay} 已同步扣减 · ${state.currentStaff} · 刚刚` });
  closeOverlay();
  showToast(`已原位冲回 ${fmt(o.total)} · 渠道实收已扣减`, true);
}
