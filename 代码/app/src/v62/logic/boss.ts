// @ts-nocheck
// 6.2 老板看板的逻辑：照 Gemini 原型（界面稿/6.2-终极重画/1kb_pos_redesign_studio.html 第 2114 到 2240 行）原样搬的。
// 原型里拼 HTML 的那几段在 overlays/ExpenseDetailModal.vue、CreditTabsModal.vue、AuditModal.vue、ClosingPosterModal.vue。
import * as L from '../live'
import { live } from '../live'
import { sessionGen } from '@/utils/session'
import { state, tmp, ui, fmt, showToast, openOverlay, closeOverlay, adjustRevenue } from '../core'

export function toggleBossFeatureWine(mid) {
  if (live.on) return L.toggleBossFeatureWine(mid);
  const m = state.menu.find(x => x.id === mid);
  if (!m) return;
  m.featured = !m.featured;
  showToast(m.featured ? `${m.name} 已置顶至客人端首位` : '已取消置顶');
}

export function openExpenseDetailModal() {
  if (live.on) L.refreshBossBooks().catch(() => {});
  const d = state.dashboardData.today;
  tmp.fixedDailyEdit = d.fixedDaily;
  openOverlay('ExpenseDetailModal', {});
}

export function saveFixedDaily() {
  if (live.on) return L.saveFixedDaily();
  const v = Math.max(0, Number(tmp.fixedDailyEdit) || 0);
  state.dashboardData.today.fixedDaily = v;
  state.dashboardData.week.fixedDaily = v * 7;
  state.dashboardData.month.fixedDaily = v * 30;
  closeOverlay();
  showToast(`固定开销日摊已更新为 ${fmt(v)}/天`);
}

export function openCreditTabsModal() {
  if (live.on) L.refreshCredit().catch(() => {});
  openOverlay('CreditTabsModal', {});
}

export function settleCreditTab(cid) {
  if (live.on) return L.settleCreditTab(cid);
  const c = state.creditTabs.find(x => x.id === cid);
  if (!c || c.settled) return;
  c.settled = true;
  adjustRevenue('wx', c.amt, 0);
  showToast(`${c.signer} 签单 ${fmt(c.amt)} 已回款并入今日实收`);
  // 原型这里是 openCreditTabsModal(); renderApp(); 只为把开着的弹层再画一遍，这里弹层自己跟着变
}

export function openAuditModal() {
  if (live.on) {
    L.refreshBossBooks().catch(() => {});
    L.refreshShift().catch(() => {});
  }
  openOverlay('AuditModal', {});
}

export async function acceptShiftAndOpenNew(keepOpen = false): Promise<boolean> {
  if (live.on) return L.acceptShiftAndOpenNew(keepOpen);
  state.shift.closed = false;
  state.shift.name = '12月10日 营业班';
  state.shift.actualCash = null;
  state.shift.diff = 0;
  if (!keepOpen) closeOverlay();
  showToast('已验收交班单 · 已开启 12月10日 营业班');
  return true;
}

let openingPoster = false;
export async function openClosingPosterModal(fromAudit = false) {
  if (live.on) {
    if (openingPoster) return;
    openingPoster = true;
    const gen = sessionGen();
    try {
      await Promise.all([
        L.refreshBossBooks().catch(() => {}),
        !state.menu.length ? L.refreshMenu().catch(() => {}) : Promise.resolve(),
      ]);
      if (gen !== sessionGen() || !live.on) return;
      if (fromAudit && (!ui.overlay || ui.overlay.name !== 'AuditModal')) return;
    } finally {
      openingPoster = false;
    }
  }
  const totalCups = state.menu.filter(m => !m.isGroupPkg).reduce((s, m) => s + (m.sales || 0), 0);
  const top = [...state.menu].filter(m => !m.isGroupPkg).sort((a, b) => (b.sales || 0) - (a.sales || 0))[0];
  openOverlay('ClosingPosterModal', { totalCups, top });
}
