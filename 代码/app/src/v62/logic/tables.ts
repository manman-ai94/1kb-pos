// @ts-nocheck
// 6.2 桌台这一块的逻辑：照 Gemini 原型（1kb_pos_redesign_studio.html 第 882 到 1489 行）原样搬的。
// 函数名、函数体不改；只做了搬运规矩里列的替换：renderApp() 去掉、renderOverlay(html) 换成 openOverlay('弹层名', 参数)，
// 那一段 HTML 在 overlays/ 里同名的 .vue 里。
import * as L from '../live'
import { live } from '../live'
import { state, ui, uid, fmt, showToast, openOverlay, closeOverlay, adjustRevenue, unlinkPartnerSafely } from '../core'
import { startOrdering } from './ordering'
import { openLockerCardModal } from './lockers'
import { buildStaffChoices, loadOpenTypeDefaults, resolveDefaultStaffForType } from './staffSearch'

// ==================== Live Event Routing & Claim ====================
export function claimTableResponsibility(tid) {
  if (live.on) return L.claimTableResponsibility(tid);
  const t = state.tables.find(x => x.id === tid);
  if (!t) return;
  t.status = 'occupied';
  t.staff = state.currentStaff;
  state.liveEvents = state.liveEvents.filter(e => !(e.kind === 'qr_empty' && e.table === tid));
  showToast(`已认领 ${t.id} · 本桌扫码提成归属 ${state.currentStaff}`);
}

export function handleLiveEvent(evId) {
  if (live.on) return L.handleLiveEvent(evId);
  const idx = state.liveEvents.findIndex(e => e.id === evId);
  if (idx === -1) return;
  const ev = state.liveEvents[idx];
  state.liveEvents.splice(idx, 1);

  if (ev.kind === 'qr_known') {
    state.highlightedItemUid = ev.itemUid || null;
    openTableDetail(ev.table);
    return;
  }
  if (ev.kind === 'qr_empty') {
    claimTableResponsibility(ev.table);
    state.highlightedItemUid = ev.itemUid || null;
    openTableDetail(ev.table);
    return;
  }
  if (ev.kind === 'runner') {
    if (ev.lockerSlot) {
      state.guestPickupRequested = false;
      openLockerCardModal(ev.lockerSlot);
      showToast(`已接单 · 正在核验 ${ev.lockerSlot} 取酒`);
    } else if (ev.table) {
      if (ev.crossGiftEarn && !ev.hasSenderStaff) {
        state.commissions.unshift({ item: `送达跨桌赠酒 · ${ev.table}`, table: ev.table, staff: state.currentStaff, time: '刚刚', rule: '8% · 配送归属', earn: ev.crossGiftEarn });
      }
      state.highlightedItemUid = ev.itemUid || null;
      openTableDetail(ev.table);
      showToast(`已接单 · ${ev.title}`);
    }
  }
}

// ==================== Open / Reserved / Pending Clear ====================
export function openEmptyTableSheet(tid) {
  const t = state.tables.find(x => x.id === tid);
  const defaults = loadOpenTypeDefaults();
  const choices = buildStaffChoices(state.staffOptions || [], state.staffList || []);
  const defStaff = resolveDefaultStaffForType('walkin', defaults, state.currentStaff, choices);
  state.openForm = {
    guests: Math.min(2, t.seats),
    openType: 'walkin',
    staff: defStaff,
    customerName: '',
    minSpend: t.minSpend || 0,
    includeGift: false,
    showMore: false,
    showMinPick: false,
    showReserve: false,
    showStaffDrop: false,
    showTypeCfg: false,
    staffQuery: '',
    phone: '',
    tail: '',
    matchedLocker: null,
    matchedLockers: [],
    takeOutLocker: false,
    takeOutSlots: [],
    remark: '',
    reserveDate: '',
    reserveTime: '21:00',
    reserveDeposit: '',
    reserveMethod: 'wx',
    reserveName: ''
  };
  renderEmptyTableSheet(tid);
}

// 原型里这个函数每次都把整块开台面板重拼一遍；这里面板是 overlays/EmptyTableSheet.vue，跟着 state.openForm 自己变，
// 所以已经开着同一张桌的面板时什么都不做，没开着（或开着别的）才打开。
export function renderEmptyTableSheet(tid) {
  if (ui.overlay && ui.overlay.name === 'EmptyTableSheet' && ui.overlay.props && ui.overlay.props.tid === tid) return;
  openOverlay('EmptyTableSheet', { tid });
}

export function lockerKeyOf(l) {
  return String((l && (l._id || l.slot)) || '');
}

export function matchOpenTail(tid, val) {
  const digits = String(val || '').replace(/\D/g, '').slice(0, 11);
  state.openForm.phone = digits;
  state.openForm.tail = digits.length >= 4 ? digits.slice(-4) : digits;
  let hits = [];
  if (digits.length >= 4) {
    const tail4 = digits.slice(-4);
    hits = (state.lockers || []).filter(l => {
      if (!l || !l.occupied) return false;
      const p = String(l.phone || '').replace(/\D/g, '');
      const t4 = String(l.tail || '');
      if (digits.length === 11 && p) return p === digits || t4 === tail4;
      if (p && p.includes(digits)) return true;
      return t4 === tail4;
    });
  }
  state.openForm.matchedLockers = hits;
  state.openForm.matchedLocker = hits[0] || null;
  const validKeys = new Set(hits.filter(l => !l.inUseTable).map(lockerKeyOf));
  state.openForm.takeOutSlots = (state.openForm.takeOutSlots || []).filter(k => validKeys.has(k));
  state.openForm.takeOutLocker = state.openForm.takeOutSlots.length > 0;
  if (hits.length && hits[0].guest && !String(state.openForm.customerName || '').trim()) {
    state.openForm.customerName = hits[0].guest;
  }
  renderEmptyTableSheet(tid);
}

export function confirmOpenTable(tid, goOrder) {
  if (live.on) return L.confirmOpenTable(tid, goOrder);
  const t = state.tables.find(x => x.id === tid);
  const f = state.openForm;
  const firstHit = (f.matchedLockers && f.matchedLockers[0]) || f.matchedLocker;
  const cname = String(f.customerName || '').trim() || (firstHit ? firstHit.guest : '');
  const remark = String(f.remark || '').trim();
  const digits = String(f.phone || f.tail || '').replace(/\D/g, '');
  const now = new Date();
  const hhmm = `${String(now.getHours()).padStart(2, '0')}:${String(now.getMinutes()).padStart(2, '0')}`;
  t.status = 'occupied'; t.guests = f.guests; t.staff = f.staff || '自来客'; t.openedAt = hhmm; t._openedAtMs = Date.now(); t.minSpend = f.minSpend;
  t._cname = cname;
  t._tail = digits.length >= 4 ? digits.slice(-4) : '';
  t.remark = remark;
  t.vipHint = firstHit ? `${cname || firstHit.guest}${firstHit.pref ? ' · ' + firstHit.pref : ''}` : cname;
  const items = [];
  if (f.includeGift) {
    items.push({ uid: uid(), name: '盐烤坚果（例送）', spec: '开台迎宾', qty: 1, price: 0, state: 'served', gifted: true, paidOnline: false, isBottle: false, isGroupPkg: false, rushed: false });
  }
  const slotSet = new Set(f.takeOutSlots || []);
  const toTake = (f.matchedLockers && f.matchedLockers.length
    ? f.matchedLockers.filter(l => l && !l.inUseTable && slotSet.has(lockerKeyOf(l)))
    : (f.matchedLocker && f.takeOutLocker && !f.matchedLocker.inUseTable ? [f.matchedLocker] : []));
  toTake.forEach(l => {
    l.inUseTable = tid;
    items.push({ uid: uid(), name: `取存酒 · ${l.wine}`, spec: `${l.slot} 柜已出库 · 余${l.remain}成`, qty: 1, price: 0, state: 'served', gifted: true, paidOnline: false, isBottle: true, isGroupPkg: false, rushed: false, _wine: true });
  });
  t.subBills = [{ label: '主单', partialPaid: 0, partialLogs: [], items }];
  closeOverlay();
  if (goOrder) { state.activeTableId = tid; state.activeSubBillIdx = 0; startOrdering(); }
  else {
    const takenTip = toTake.length ? ` · 已取 ${toTake.length} 瓶存酒` : '';
    showToast((t.staff === '自来客' ? `${tid} 已开台 · 自来客` : `${tid} 已开台 · 归属 ${t.staff}`) + takenTip);
  }
}

// 新建预订：真数据走后端锁台；演示模式同步支持锁台体验
export function createReservation(tid) {
  if (live.on) return L.createReservation(tid);
  const t = state.tables.find(x => x.id === tid);
  const f = state.openForm;
  const name = String(f.customerName || f.reserveName || '').trim();
  if (!name) return showToast('请先填客人名字再预订', true);
  const dep = Math.max(0, Number(f.reserveDeposit) || 0);
  t.status = 'reserved';
  t.guests = f.guests;
  t.staff = f.staff === '自来客' ? '' : (f.staff || '');
  t.minSpend = f.minSpend || 0;
  t.deposit = dep;
  t.reserveName = name;
  t.reserveTime = f.reserveTime || '21:00';
  t.vipHint = dep > 0 ? `预订留台 · 已预收 ${fmt(dep)}` : '预订留台';
  t.subBills = [];
  closeOverlay();
  showToast(dep > 0 ? `${tid} 已预订锁台 · 定金 ${fmt(dep)}` : `${tid} 已预订锁台`);
}

export function openReservedTableSheet(tid) {
  openOverlay('ReservedTableSheet', { tid });
}

export function arriveReservedTable(tid) {
  if (live.on) return L.arriveReservedTable(tid);
  const t = state.tables.find(x => x.id === tid);
  t.status = 'occupied'; t.openedAt = '23:18';
  t.subBills = [{ label: '主单', partialPaid: 0, partialLogs: [], items: [] }];
  closeOverlay(); openTableDetail(tid);
  showToast(`${tid} 已到店开台 · 含预收 ${fmt(t.deposit)}`);
}

export function cancelReservation(tid, mode) {
  if (live.on) return L.cancelReservation(tid, mode);
  const t = state.tables.find(x => x.id === tid);
  const dep = t.deposit || 0;
  if (mode === 'forfeit' && dep > 0) {
    adjustRevenue('wx', dep, 0);
    state.auditLogs.unshift({ type: 'void', title: `${tid} 预订爽约 · 没收定金 ${fmt(dep)}`, sub: `${t.reserveName} · 已并入实收 · 刚刚` });
    showToast(`${tid} 已释台 · 没收定金 ${fmt(dep)} 计入实收`, true);
  } else {
    showToast(`${tid} 已释台 · 定金 ${fmt(dep)} 原路退回`);
  }
  t.status = 'empty'; t.deposit = 0; t.guests = 0; t.reserveName = ''; t.vipHint = '';
  closeOverlay();
}

export function openPendingClearSheet(tid) {
  openOverlay('PendingClearSheet', { tid });
}

export function clearTableNow(tid, reopen) {
  if (live.on) return L.clearTableNow(tid, reopen);
  const t = state.tables.find(x => x.id === tid);
  unlinkPartnerSafely(t);
  state.lockers.forEach(l => { if (l.inUseTable === tid) l.inUseTable = null; });
  Object.assign(t, { status: 'empty', guests: 0, staff: '', subBills: [], vipHint: '', deposit: 0 });
  closeOverlay();
  if (reopen) openEmptyTableSheet(tid);
  else { showToast(`${tid} 已清台为空`); }
}

// ==================== Table Detail Sheet ====================
export function openTableDetail(tid) {
  state.activeTableId = tid;
  state.activeSubBillIdx = 0;
  state.selectedItemUid = null;
  renderTableDetailSheet();
}

// 原型里这个函数先把数据理顺（没有子单就补一张主单、选中的子单号越界就回到 0），再把整块桌台详情重拼一遍。
// 理数据的那几句照抄；面板是 overlays/TableDetailSheet.vue，自己跟着 state 变，已经开着就不再开一次。
export function renderTableDetailSheet() {
  const t = state.tables.find(x => x.id === state.activeTableId);
  if (!t) return;
  if (!t.subBills.length) t.subBills = [{ label: '主单', partialPaid: 0, partialLogs: [], items: [] }];
  if (state.activeSubBillIdx >= t.subBills.length) state.activeSubBillIdx = 0;
  if (ui.overlay && ui.overlay.name === 'TableDetailSheet') return;
  openOverlay('TableDetailSheet', {});
}

export function finishAlreadyPaidSubBill() {
  if (live.on) return L.finishAlreadyPaidSubBill();
  const t = state.tables.find(x => x.id === state.activeTableId);
  if (t.subBills.length > 1) {
    const label = t.subBills[state.activeSubBillIdx].label;
    t.subBills.splice(state.activeSubBillIdx, 1);
    state.activeSubBillIdx = 0;
    showToast(`${t.id} · ${label} 已付清结束（其余搭台继续在座）`);
    renderTableDetailSheet();
  } else {
    // 6.3 母本：结清直接回空台，没有"待清台"这一步
    t.status = 'empty';
    t.guests = 0; t.staff = ''; t.openedAt = ''; t.vipHint = '';
    t.subBills = [];
    closeOverlay();
    showToast(`${t.id} 已结清并恢复空台`);
  }
}

export function removeEmptySubBill(idx) {
  if (live.on) return L.removeEmptySubBill(idx);
  const t = state.tables.find(x => x.id === state.activeTableId);
  if (!t || t.subBills.length <= 1 || t.subBills[idx].items.length > 0) return;
  t.subBills.splice(idx, 1);
  state.activeSubBillIdx = 0;
  showToast('已撤除空搭台子单');
  renderTableDetailSheet();
}

export function reorderOneMore(itemUid) {
  if (live.on) return L.reorderOneMore(itemUid);
  const t = state.tables.find(x => x.id === state.activeTableId);
  if (t.status === 'claim') claimTableResponsibility(t.id);
  const sb = t.subBills[state.activeSubBillIdx];
  const orig = sb.items.find(i => i.uid === itemUid);
  if (!orig) return;
  sb.items.unshift({ ...orig, uid: uid(), qty: 1, paidOnline: false, gifted: false, state: 'served', rushed: false, spec: orig.spec.replace(' · 客人扫码', '') + ' · 续杯' });
  state.selectedItemUid = null;
  showToast(`已续单：${orig.name} ×1 · 吧台自动出单`);
  renderTableDetailSheet();
}

export function fireHeldItem(itemUid) {
  if (live.on) return L.fireHeldItem(itemUid);
  const t = state.tables.find(x => x.id === state.activeTableId);
  const it = t.subBills[state.activeSubBillIdx].items.find(i => i.uid === itemUid);
  if (it) { it.state = 'served'; showToast(`已叫起出品：${it.name}`); }
  state.selectedItemUid = null; renderTableDetailSheet();
}

export function rushItem(itemUid) {
  if (live.on) return L.rushItem(itemUid);
  const t = state.tables.find(x => x.id === state.activeTableId);
  const it = t.subBills[state.activeSubBillIdx].items.find(i => i.uid === itemUid);
  if (it) { it.rushed = true; showToast(`已重打加急催单票：${it.name}`, true); }
  state.selectedItemUid = null; renderTableDetailSheet();
}

export function giftItem(itemUid) {
  if (live.on) return L.giftItem(itemUid);
  const t = state.tables.find(x => x.id === state.activeTableId);
  const it = t.subBills[state.activeSubBillIdx].items.find(i => i.uid === itemUid);
  if (!it) return;
  const cost = it.price * it.qty;
  const remain = state.shift.giftQuotaTotal - state.shift.giftQuotaUsed;
  if (cost > remain) { showToast(`超出本班可赠余额（余 ${fmt(remain)}）`, true); return; }
  it.gifted = true;
  state.shift.giftQuotaUsed += cost;
  state.auditLogs.unshift({ type: 'gift', title: `${t.id} 赠酒 · ${it.name} ${fmt(cost)}`, sub: `赠额已用 ${fmt(state.shift.giftQuotaUsed)}/${fmt(state.shift.giftQuotaTotal)} · ${state.currentStaff} · 刚刚` });
  state.selectedItemUid = null;
  showToast(`已赠送 ${it.name} · 余赠额 ${fmt(state.shift.giftQuotaTotal - state.shift.giftQuotaUsed)}`);
  renderTableDetailSheet();
}

export function promptVoidOrRefund(itemUid, isRefund) {
  openOverlay('VoidRefundPrompt', { itemUid, isRefund });
}

export function confirmVoidOrRefund(itemUid, reason, isRefund) {
  if (live.on) return L.confirmVoidOrRefund(itemUid, reason, isRefund);
  const t = state.tables.find(x => x.id === state.activeTableId);
  const sb = t.subBills[state.activeSubBillIdx];
  const idx = sb.items.findIndex(i => i.uid === itemUid);
  if (idx === -1) return;
  const it = sb.items[idx];
  const amt = it.price * it.qty;
  sb.items.splice(idx, 1);

  if (isRefund) {
    adjustRevenue('wx', -amt, 0);
    const claw = Math.round(amt * 0.08);
    if (claw > 0) state.commissions.unshift({ item: `扫码退款扣回 · ${it.name}`, table: t.id, staff: t.staff || state.currentStaff, time: '刚刚', rule: '退款扣回', earn: -claw });
    state.auditLogs.unshift({ type: 'void', title: `${t.id} 原路退款 · ${it.name} ${fmt(amt)}`, sub: `原因：${reason} · 提成已扣回 · ${state.currentStaff}` });
    showToast(`已原路退回微信 ${fmt(amt)} · 提成同步扣回`, true);
  } else {
    state.auditLogs.unshift({ type: 'void', title: `${t.id} 退品 · ${it.name} ${fmt(amt)}`, sub: `原因：${reason} · ${state.currentStaff} · 刚刚` });
    showToast(`已退品 ${it.name} · 已记风控`, true);
  }
  state.selectedItemUid = null; renderTableDetailSheet();
}

export function declineCrossTableGift(itemUid) {
  if (live.on) return L.declineCrossTableGift(itemUid);
  const t = state.tables.find(x => x.id === state.activeTableId);
  const sb = t?.subBills[state.activeSubBillIdx];
  if (!sb) return;
  const idx = sb.items.findIndex(i => i.uid === itemUid);
  if (idx === -1) return;
  const it = sb.items[idx];
  const amt = it.giftPaidAmt || 0;
  sb.items.splice(idx, 1);

  if (amt > 0) {
    adjustRevenue('wx', -amt, 0);
    const clawback = Math.round(amt * 0.08);
    if (clawback > 0) state.commissions.unshift({ item: `邻桌拒收扣回 · ${it.name}`, table: it.giftFromTable || t.id, staff: it.giftSenderStaff || state.currentStaff, time: '刚刚', rule: '拒收原路退', earn: -clawback });
    state.auditLogs.unshift({ type: 'void', title: `${t.id} 婉拒赠酒 · 原路退回 ${it.giftFromTable || '赠酒方'} ${fmt(amt)}`, sub: `${it.name} · 提成同步扣回 · 刚刚` });
  }
  state.selectedItemUid = null;
  showToast(`邻桌婉拒 · ${fmt(amt)} 已原路退回赠酒人微信`, true);
  renderTableDetailSheet();
}

// ==================== Table Actions ====================
export function openTableActionsMenu() {
  openOverlay('TableActionsMenu', {});
}

export function openTargetTablePicker(mode) {
  openOverlay('TargetTablePicker', { mode });
}

export function executeTableRelation(mode, targetId) {
  if (live.on) return L.executeTableRelation(mode, targetId);
  const src = state.tables.find(x => x.id === state.activeTableId);
  const dst = state.tables.find(x => x.id === targetId);
  if (!src || !dst) return;

  if (mode === 'transfer') {
    const partnerId = src.linkedTo;
    Object.assign(dst, { status: src.status, guests: src.guests, staff: src.staff, openedAt: src.openedAt, deposit: src.deposit, vipHint: src.vipHint, subBills: src.subBills, linkedTo: partnerId });
    if (partnerId) {
      const partner = state.tables.find(x => x.id === partnerId);
      if (partner) partner.linkedTo = dst.id;
    }
    state.lockers.forEach(l => { if (l.inUseTable === src.id) l.inUseTable = dst.id; });
    Object.assign(src, { status: 'empty', guests: 0, staff: '', openedAt: '', deposit: 0, vipHint: '', subBills: [], linkedTo: null });
    state.activeTableId = dst.id;
    showToast(`已从 ${src.id} 转台至 ${dst.id}`);
  } else if (mode === 'merge') {
    unlinkPartnerSafely(src);
    dst.guests += src.guests;
    dst.deposit += src.deposit;
    src.subBills.forEach(sb => {
      dst.subBills[0].items.push(...sb.items);
      dst.subBills[0].partialPaid = (dst.subBills[0].partialPaid || 0) + (sb.partialPaid || 0);
    });
    state.lockers.forEach(l => { if (l.inUseTable === src.id) l.inUseTable = dst.id; });
    Object.assign(src, { status: 'empty', guests: 0, staff: '', openedAt: '', deposit: 0, vipHint: '', subBills: [], linkedTo: null });
    state.activeTableId = dst.id;
    showToast(`${src.id} 已并入 ${dst.id}`);
  } else if (mode === 'link') {
    unlinkPartnerSafely(src);
    unlinkPartnerSafely(dst);
    src.linkedTo = dst.id;
    dst.linkedTo = src.id;
    showToast(`${src.id} 与 ${dst.id} 已建立双向联台`);
  }
  renderTableDetailSheet();
}

export function unlinkActiveTable() {
  if (live.on) return L.unlinkActiveTable();
  const src = state.tables.find(x => x.id === state.activeTableId);
  unlinkPartnerSafely(src);
  showToast('已解除联台');
  renderTableDetailSheet();
}

export function addSubBill() {
  if (live.on) return L.addSubBill();
  const t = state.tables.find(x => x.id === state.activeTableId);
  t.subBills.push({ label: `搭台 #${t.subBills.length + 1}`, partialPaid: 0, partialLogs: [], items: [] });
  state.activeSubBillIdx = t.subBills.length - 1;
  showToast('已新增搭台子单');
  renderTableDetailSheet();
}

export function mergeSubBills() {
  if (live.on) return L.mergeSubBills();
  const t = state.tables.find(x => x.id === state.activeTableId);
  const allItems = t.subBills.flatMap(sb => sb.items);
  const sumPartial = t.subBills.reduce((s, sb) => s + (sb.partialPaid || 0), 0);
  t.subBills = [{ label: '主单', partialPaid: sumPartial, partialLogs: [], items: allItems }];
  state.activeSubBillIdx = 0;
  showToast('已合并全部搭台子单');
  renderTableDetailSheet();
}

export function markPrecheck() {
  if (live.on) return L.markPrecheck();
  const t = state.tables.find(x => x.id === state.activeTableId);
  t.status = 'precheck'; closeOverlay();
  showToast(`${t.id} 已标记待买单`);
}

export function cancelActiveTable() {
  if (live.on) return L.cancelActiveTable();
  const t = state.tables.find(x => x.id === state.activeTableId);
  const hasPaidOrItems = t.subBills.some(sb => sb.items.some(i => !i.gifted) || sb.partialPaid > 0);
  if (hasPaidOrItems) { showToast('单上仍有酒水或已收款，请先处理后再撤台', true); return; }
  unlinkPartnerSafely(t);
  state.lockers.forEach(l => { if (l.inUseTable === t.id) l.inUseTable = null; });
  Object.assign(t, { status: 'empty', guests: 0, staff: '', openedAt: '', deposit: 0, vipHint: '', subBills: [] });
  closeOverlay();
  showToast(`${t.id} 已撤台`);
}
