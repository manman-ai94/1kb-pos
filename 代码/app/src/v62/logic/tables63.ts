// @ts-nocheck
// 6.3 桌台这一块新加的逻辑：照母本（界面稿/6.3-全端升级方案/1kb_v63_studio.html）原样搬的。
// 搬的函数：selectTableStatus、selectTableArea、getTableVisualState、openStaffQrPaySheet、simulateGuestQrSettle、
// requestCashierForCash、openPendingCashSheet、confirmCashDrawerIn。函数名、函数体不改，只做了搬运规矩里列的替换
// （renderApp() 去掉、renderOverlay(html) 换成 openOverlay('弹层名', 参数)，那段 HTML 在 overlays/ 里同名的 .vue 里）。
//
// 真数据那一层（live.ts）不归这个文件管：6.3 新加的动作在真数据下一律写成"live.ts 里有同名函数就调、没有就只提示"，
// 要 live.ts 提供什么、state 上要多出哪些字段，写在 ../6.3-桌台数据约定.md。
import * as L from '../live'
import { live } from '../live'
import { openTableDetail } from './tables'
import { state, uid, fmt, showToast, openOverlay, closeOverlay, adjustRevenue, tableTotalSpend, tableUnpaidSpend } from '../core'

// 真数据下调 live.ts 里的同名函数；live.ts 还没接上这一个时不报错、也不假做，只提示一句
function viaLive(name, ...args) {
  const fn = (L as any)[name];
  if (typeof fn === 'function') return fn(...args);
  showToast('这个功能后端还在接，暂时用不了', true);
}

// ==================== 1. Tables View 6.3 (Frameless HUD + 5-Hue High-Contrast Sculpted 3-Col Grid) ====================
export function selectTableStatus(st) {
  if (state.statusFilter === st) {
    state.statusFilter = 'all';
  } else {
    state.statusFilter = st;
    state.areaFilter = '全部';
  }
}

export function selectTableArea(area) {
  state.areaFilter = area;
  state.statusFilter = 'all';
}

// Automatic 5-State Table Classifier (Zero pending_clear step: settle directly frees table to 空台!):
// 1. empty = 空台
// 2. reserved = 预订 (紫)
// 3. opened = 开台 (琥珀: 已开台未点酒 spend===0)
// 4. paid = 消费 (红: spend>0 && unpaid===0, 已付消费中)
// 5. postpay = 后结 (冰川蓝: unpaid>0, 未结)
// 真数据下还有"已结清没清台"的桌（status 是 pending_clear）：母本把它归到空台，照母本
export function getTableVisualState(t) {
  if (t.status === 'empty' || t.status === 'pending_clear') return 'empty';
  if (t.status === 'reserved') return 'reserved';
  const spend = tableTotalSpend(t);
  const unpaid = tableUnpaidSpend(t);
  if (spend === 0) return 'opened';
  if (unpaid === 0) return 'paid';
  return 'postpay';
}

// 母本 renderTablesView()、openPendingCashSheet() 里各算了一遍的那张名单：呼了吧台、还没收到现金的桌
export function cashCallTables() {
  return state.tables.filter(t => t.cashCall && ['precheck', 'occupied'].includes(t.status) && tableUnpaidSpend(t) > 0);
}

// 待收现金面板和桌台页那一条红条上的每一行。演示数据下照母本按桌算（一桌一行、金额是这桌没付的）；
// 真数据下一行是一张单（搭了台的各算各的），金额是后端算的该收多少（含低消补差），确认入箱也按这一行来
export function cashCallRows() {
  if (live.on) return (state.cashCalls || []).map(c => ({ key: c.key, orderId: c.orderId, tid: c.tid, name: c.tid + ' 桌' + (c.sub ? ' · 搭台 #' + c.sub : ''), staff: c.by, guests: c.guests, openedAt: c.openedAt, amount: c.amount }));
  return cashCallTables().map(t => ({ key: t.id, tid: t.id, name: t.id + ' 桌', staff: t.staff, guests: t.guests, openedAt: t.openedAt, amount: tableUnpaidSpend(t) }));
}

// 现在这个人能不能经手现金。母本里是 state.role === 'boss'（老板 / 吧台收银）；
// 真数据下看 state.canCash（live.ts 从 me.perms.canCash 放上来，见数据约定），还没放上来时照母本看 role
export function canCash() {
  if (live.on && typeof state.canCash === 'boolean') return state.canCash;
  return state.role === 'boss';
}

// ==================== 6.3 Role-Isolated Cash Control (Waiter = QR Only + Call Cashier; Boss/Cashier = Cash Drawer Confirm) ====================
export function openStaffQrPaySheet(tid) {
  const t = state.tables.find(x => x.id === tid);
  if (!t) return;
  // 真数据：码上的金额是后端算的（当前这张单该收多少）。桌台详情打开时已经取过（state.qrDue），这里没有才取
  if (live.on && state.qrDue == null) viaLive('loadQrDue', tid);
  openOverlay('StaffQrPaySheet', { tid });
}

export function simulateGuestQrSettle(tid) {
  if (live.on) return viaLive('simulateGuestQrSettle', tid);
  const t = state.tables.find(x => x.id === tid);
  if (!t) return;
  const amt = tableUnpaidSpend(t);
  adjustRevenue('wx', amt, 1);
  state.orders.unshift({ id: uid(), table: t.id, time: '刚刚', total: amt, pay: '客人扫码 · 微信', channel: 'wx', staff: t.staff || state.currentStaff, tag: '通道直付', reversed: false, lines: t.subBills.flatMap(sb => sb.items.map(i => ({ name: i.name, qty: i.qty, price: i.price }))) });
  t.status = 'empty';
  t.cashCall = false;
  t.guests = 0; t.staff = ''; t.openedAt = ''; t.vipHint = '';
  t.subBills = [];
  closeOverlay();
  showToast(`${t.id} 客人已扫码付清 ${fmt(amt)}，业绩已归属，桌台恢复空台`);
}

export function requestCashierForCash(tid) {
  if (live.on) return viaLive('requestCashierForCash', tid);
  const t = state.tables.find(x => x.id === tid);
  if (!t) return;
  t.status = 'precheck';
  t.cashCall = true;
  closeOverlay();
  showToast(`已呼叫吧台收银处理 ${t.id} 现金买单（外场无手工收现权限）`, true);
}

// 待收现金面板点"看账单"：打开那张桌的详情，并切到呼吧台的那一张单（搭了台的桌子，不一定是主单）
export function openCashBill(row) {
  openTableDetail(row.tid);
  if (live.on && row.orderId) { const f = (L as any).subIdxOfOrder; if (typeof f === 'function') state.activeSubBillIdx = f(row.tid, row.orderId); }
}

export function openPendingCashSheet() {
  openOverlay('PendingCashSheet', {});
}

export function confirmCashDrawerIn(tid) {
  if (live.on) return viaLive('confirmCashDrawerIn', tid);
  const t = state.tables.find(x => x.id === tid);
  if (!t) return;
  const amt = tableUnpaidSpend(t);
  adjustRevenue('cash', amt, 1);
  state.orders.unshift({ id: uid(), table: t.id, time: '刚刚', total: amt, pay: '现金（吧台入箱）', channel: 'cash', staff: t.staff || '吧台', tag: '现金已入箱', reversed: false, lines: t.subBills.flatMap(sb => sb.items.map(i => ({ name: i.name, qty: i.qty, price: i.price }))) });
  t.status = 'empty';
  t.cashCall = false;
  t.guests = 0; t.staff = ''; t.openedAt = ''; t.vipHint = '';
  t.subBills = [];
  closeOverlay();
  showToast(`${t.id} 现金 ${fmt(amt)} 已确认入本班钱箱，桌台恢复空台`);
}
