// @ts-nocheck
// 6.2 更多页的逻辑：照 Gemini 原型（1kb_pos_redesign_studio.html 第 2285 到 2344 行）原样搬的。
// 弹层的 HTML 在 overlays/AddExpenseModal.vue、overlays/ShiftCloseModal.vue。
import * as L from '../live'
import { live } from '../live'
import { state, tmp, uid, fmt, showToast, openOverlay, closeOverlay } from '../core'

export function openAddExpenseModal() {
  if (live.on) { tmp.expAmt = ''; tmp.expNote = ''; tmp.expCat = 4; return openOverlay('AddExpenseModal'); } // 真数据：不预填演示的数；类别默认"其他"
  tmp.expAmt = 50; tmp.expNote = '买柠檬与薄荷';
  openOverlay('AddExpenseModal');
}

export function commitAddExpense() {
  if (live.on) return L.commitAddExpense();
  const amt = Number(tmp.expAmt) || 0;
  if (amt <= 0) return;
  state.expenses.unshift({ id: uid(), cat: '零散采买', amt, note: tmp.expNote || '临时支出', staff: state.currentStaff, time: '刚刚', isCash: true });
  closeOverlay();
  showToast(`已记现金支出 ${fmt(amt)}`);
}

export function openShiftCloseModal() {
  if (live.on) return L.openShiftCloseModal();
  const activeCnt = state.tables.filter(t => ['occupied', 'precheck', 'claim'].includes(t.status)).length;
  const clearCnt = state.tables.filter(t => t.status === 'pending_clear').length;
  const cashExp = state.expenses.filter(e => e.isCash).reduce((s, e) => s + e.amt, 0);
  const expectedCash = state.shift.pettyCash + state.dashboardData.today.cashRev - state.shift.cashRefunds - cashExp;
  tmp.blindCashInput = '';

  openOverlay('ShiftCloseModal', { activeCnt, clearCnt, cashExp, expectedCash });
}

export function commitBlindShift(expected) {
  if (live.on) return L.commitBlindShift();
  const actual = Number(tmp.blindCashInput);
  if (isNaN(actual) || tmp.blindCashInput === '') { showToast('请输入实点现金金额', true); return; }
  const diff = actual - expected;
  state.shift.closed = true; state.shift.actualCash = actual; state.shift.diff = diff; state.shift.closedAt = '23:19';
  state.auditLogs.unshift({ type: 'shift', title: `交班盲盘完成 · 现金差额 ${fmt(diff)}`, sub: `实点 ${fmt(actual)} / 应有 ${fmt(expected)} · ${state.currentStaff}` });
  closeOverlay();
  showToast(`交班完成 · 现金差额 ${fmt(diff)} 已推老板验收`, diff !== 0);
}
