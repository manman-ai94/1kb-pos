# -*- coding: utf-8 -*-
# 从 Gemini 原型里把演示数据（state）原样取出来，生成 代码/app/src/v62/core.ts 的开头那一段。只在第一次搭底子时用。
import io, os
HERE = os.path.dirname(os.path.abspath(__file__))
L = io.open(os.path.join(HERE, '..', '1kb_pos_redesign_studio.html'), encoding='utf-8').read().split('\n')
state_src = '\n'.join(L[425:599])  # 426..599 行：const state = { ... };
assert state_src.startswith('const state = {') and state_src.rstrip().endswith('};')
body = state_src[len('const state = '):].rstrip().rstrip(';')
out = '''// @ts-nocheck
// 6.2 终极重画的底子：数据和几样共用的小函数，照 Gemini 原型（界面稿/6.2-终极重画/1kb_pos_redesign_studio.html）原样搬的。
// 现在这一份是原型自己的演示数据；接真数据的时候，把后端取回来的东西换成同样的形状放进 state。
// 原型里"改完数据再整页重画"（renderApp）在这里不需要：state 是响应式的，页面自己跟着变。
import { reactive } from 'vue'
export { fmt } from './fmt'

export const uid = () => 'id_' + Math.random().toString(36).slice(2, 8)

export const state = reactive(%s)

// 原型里挂在 window 上的那些临时值（window._specChosen 这类），统一放这里：window._xxx → tmp.xxx
export const tmp = reactive({})

// 界面上的东西：现在开着哪一块弹层、提示条
export const ui = reactive({ overlay: null, toast: { msg: '', alert: false, on: false } })
export function openOverlay(name, props = {}) { ui.overlay = { name, props } }
export function closeOverlay() { ui.overlay = null }
export function renderApp() {}

let toastTimer = null
export function showToast(msg, isAlert = false) {
  ui.toast.msg = msg
  ui.toast.alert = !!isAlert
  ui.toast.on = true
  clearTimeout(toastTimer)
  toastTimer = setTimeout(() => { ui.toast.on = false }, 2600)
}

// ==================== Core Ledger Helper ====================
export function adjustRevenue(channel, delta, orderDelta = 0) {
  ['today', 'week', 'month'].forEach(k => {
    const d = state.dashboardData[k];
    d.rev = Math.max(0, d.rev + delta);
    d.orders = Math.max(0, d.orders + orderDelta);
    if (channel === 'cash') d.cashRev = Math.max(0, d.cashRev + delta);
    else if (channel === 'ali') d.aliRev = Math.max(0, d.aliRev + delta);
    else if (channel === 'group') d.groupRev = Math.max(0, d.groupRev + delta);
    else d.wxRev = Math.max(0, d.wxRev + delta);
    d.points[d.points.length - 1].rev = d.rev;
    d.points[d.points.length - 1].orders = d.orders;
  });
}
export function tableTotalSpend(t) {
  return t.subBills.reduce((s, sb) => s + sb.items.reduce((a, it) => a + (it.gifted ? 0 : it.price * it.qty), 0), 0);
}
export function subBillUnpaid(sb) {
  const itemsUnpaid = sb.items.reduce((a, it) => a + (it.gifted || it.paidOnline ? 0 : it.price * it.qty), 0);
  return Math.max(0, itemsUnpaid - (sb.partialPaid || 0));
}
export function tableUnpaidSpend(t) {
  return t.subBills.reduce((s, sb) => s + subBillUnpaid(sb), 0);
}
export function totalActiveUnpaid() {
  return state.tables.reduce((s, t) => s + (['occupied', 'precheck', 'claim'].includes(t.status) ? tableUnpaidSpend(t) : 0), 0);
}
export function unlinkPartnerSafely(t) {
  if (t && t.linkedTo) {
    const p = state.tables.find(x => x.id === t.linkedTo);
    if (p && p.linkedTo === t.id) p.linkedTo = null;
    t.linkedTo = null;
  }
}

// ==================== 外壳：换身份、换格 ====================
export function setSimGuestTable(tid) {
  state.guestTableId = tid;
  showToast(`模拟器已切为扫描 ${tid} 桌码`);
}
export function switchRole(role) {
  state.role = role;
  state.subScreen = null;
  state.activeTableId = null;
  closeOverlay();
  if (role === 'boss') {
    state.tab = 'dashboard';
    state.pulseTooltipIdx = null;
  } else if (role === 'staff') {
    state.tab = 'tables';
  }
}
export function switchTab(tab) {
  state.tab = tab;
  state.subScreen = null;
  closeOverlay();
}
''' % body
io.open('/Users/man/酒吧收银系统/代码/app/src/v62/core.ts', 'w', encoding='utf-8').write(out)
print('ok', len(out))
