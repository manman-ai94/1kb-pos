// @ts-nocheck
// 6.2 桌台这一块的逻辑：照 Gemini 原型（1kb_pos_redesign_studio.html 第 882 到 1489 行）原样搬的。
// 函数名、函数体不改；只做了搬运规矩里列的替换：renderApp() 去掉、renderOverlay(html) 换成 openOverlay('弹层名', 参数)，
// 那一段 HTML 在 overlays/ 里同名的 .vue 里。
import * as L from '../live'
import { live } from '../live'
import { state, ui, tmp, uid, fmt, showToast, openOverlay, closeOverlay, adjustRevenue, unlinkPartnerSafely, activeSubBill } from '../core'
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
    editMode: false,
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

// 0.7.0 #16 编辑已开台信息：复用精简版开台弹层，回填当前桌台信息
export function openEditTableSheet(tid) {
  const t = state.tables.find(x => x.id === tid);
  if (!t) return;
  // P1-11：搭台多子单场景优先读取当前选中的子单信息，避免第 2 张子单回填主单客人名/备注/人数导致误覆盖
  const sb = (t.subBills && t.subBills[state.activeSubBillIdx]) || null;
  const origStaff = (sb && sb._staff != null ? sb._staff : t.staff) || '自来客';
  const origMin = sb && sb._minSpend != null ? sb._minSpend : (t.minSpend || 0);
  const origGuests = sb && sb._guests != null ? sb._guests : (t.guests || 2);
  const origCname = sb && sb._cname != null ? sb._cname : (t._cname || '');
  const origTail = sb && sb._tail != null ? sb._tail : (t._tail || '');
  const origRemark = sb && sb._remark != null ? sb._remark : (t.remark || '');
  state.openForm = {
    editMode: true,
    _origStaff: origStaff,
    _origMinSpend: origMin,
    guests: origGuests,
    openType: origStaff && origStaff !== '自来客' ? 'marketing' : 'walkin',
    staff: origStaff,
    customerName: origCname,
    minSpend: origMin,
    includeGift: false,
    showMore: false,
    showMinPick: false,
    showReserve: false,
    showStaffDrop: false,
    showTypeCfg: false,
    staffQuery: '',
    // 0.9.5 #8 主单登记了 11 位手机号（店主看得到完整号码）就带完整号，不然带尾号
    phone: (!sb || !state.activeSubBillIdx) && t.reservePhone ? t.reservePhone : origTail,
    tail: origTail,
    matchedLocker: null,
    matchedLockers: [],
    takeOutLocker: false,
    takeOutSlots: [],
    remark: origRemark,
    reserveDate: '',
    reserveTime: '21:00',
    reserveDeposit: '',
    reserveMethod: 'wx',
    reserveName: ''
  };
  openOverlay('EmptyTableSheet', { tid });
}

export function saveOpenTableEdit(tid) {
  if (live.on) return L.saveOpenTableEdit(tid);
  const t = state.tables.find(x => x.id === tid);
  if (!t) return;
  const f = state.openForm;
  const digits = String(f.phone || f.tail || '').replace(/\D/g, '');
  t.guests = Math.max(1, Math.min(99, Number(f.guests) || t.guests || 2));
  t.staff = f.staff || '自来客';
  t._cname = String(f.customerName || '').trim();
  t._tail = digits.length >= 4 ? digits.slice(-4) : '';
  t.minSpend = Math.max(0, Number(f.minSpend) || 0);
  t.remark = String(f.remark || '').trim();
  t.vipHint = t._cname || (t._tail ? '尾号 ' + t._tail : '');
  state.activeTableId = tid;
  openOverlay('TableDetailSheet', {});
  showToast(`${tid} 开台信息已更新`);
}

export async function updateTableStaff(tid, staffName) {
  if (live.on) return L.updateTableStaff(tid, staffName);
  const t = state.tables.find(x => x.id === tid);
  if (!t) return false;
  t.staff = staffName || '自来客';
  showToast(`${tid} 负责服务员已改为「${t.staff}」`);
  return true;
}

export async function updateBatchOrderedBy(tid, batchId, staffId, staffName) {
  if (live.on) return L.updateBatchOrderedBy(tid, batchId, staffId, staffName);
  const t = state.tables.find(x => x.id === tid);
  if (!t) return false;
  const sb = activeSubBill(t);
  if (sb && Array.isArray(sb.items)) {
    sb.items.forEach((it) => {
      if (batchId == null || it._batchId === batchId) {
        it._batchOrderedBy = staffName;
        it._batchOrderedById = staffId;
      }
    });
  }
  showToast(`下单人已改为「${staffName}」`);
  return true;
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
  if (digits.length === 11) t.reservePhone = digits;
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
    items.push({ uid: uid(), name: `取存酒 · ${l.wine}`, spec: `${l.slot} 柜已出库 · ${l.remain >= 10 ? '整瓶 1 支' : '余瓶 0.' + Math.max(1, Math.min(9, Math.round(l.remain))) + ' 支'}`, qty: 1, price: 0, state: 'served', gifted: true, paidOnline: false, isBottle: true, isGroupPkg: false, rushed: false, _wine: true });
  });
  t.subBills = [{ label: '主单', partialPaid: 0, partialLogs: [], items }];
  closeOverlay();
  if (goOrder) { state.activeTableId = tid; state.activeSubBillIdx = 0; startOrdering(); }
  else {
    const takenTip = toTake.length ? ` · 已取 ${toTake.length} 瓶存酒` : '';
    showToast((t.staff === '自来客' ? `${tid} 已开台 · 自来客` : `${tid} 已开台 · 归属 ${t.staff}`) + takenTip);
  }
}

/** 0.9.5 #5 预订手机号：不填、4 位尾号、11 位手机号都行（只看数字） */
export function reservePhoneOk(digits) {
  const d = String(digits || '').replace(/\D/g, '');
  return d === '' || /^\d{4}$/.test(d) || /^1\d{10}$/.test(d);
}

// 新建预订：真数据走后端锁台；演示模式同步支持锁台体验
export function createReservation(tid) {
  if (live.on) return L.createReservation(tid);
  const t = state.tables.find(x => x.id === tid);
  const f = state.openForm;
  // 0.9.5 #5 称呼、手机号都选填；手机号填了就得是 11 位或 4 位尾号
  const name = String(f.customerName || f.reserveName || '').trim();
  const digits = String(f.phone || f.tail || '').replace(/\D/g, '');
  if (!reservePhoneOk(digits)) return showToast('手机号请填 11 位或 4 位尾号，也可不填', true);
  const dep = Math.max(0, Number(f.reserveDeposit) || 0);
  t.status = 'reserved';
  t.guests = f.guests;
  t.staff = f.staff === '自来客' ? '' : (f.staff || '');
  t.minSpend = f.minSpend || 0;
  t.deposit = dep;
  t.reserveName = name;
  t.reservePhone = digits;
  t.reserveTime = f.reserveTime || '21:00';
  t.remark = String(f.remark || '').trim();
  t.vipHint = dep > 0 ? `预订留台 · 已预收 ${fmt(dep)}` : '预订留台';
  t.subBills = [];
  closeOverlay();
  showToast(dep > 0 ? `${tid} 已预订锁台 · 定金 ${fmt(dep)}` : `${tid} 已预订锁台`);
}

export function openReservedTableSheet(tid) {
  openOverlay('ReservedTableSheet', { tid });
}

// 0.7.0 #2 修改预订营销与备注
export function updateReservationInfo(tid, staffName, remark) {
  if (live.on) return L.updateReservationInfo(tid, staffName, remark);
  const t = state.tables.find(x => x.id === tid);
  if (!t) return;
  t.staff = !staffName || staffName === '自来客' ? '' : staffName;
  t.remark = String(remark || '').trim();
  showToast(`${tid} 预订信息已保存`);
}

// 0.7.0 #2 转预订：换到另一张空台
export function openReserveMovePicker(tid) {
  state.activeTableId = tid;
  openOverlay('TargetTablePicker', { mode: 'reserve_move', tid });
}

export function moveReservationToTable(tid, targetId) {
  if (live.on) return L.moveReservationToTable(tid, targetId);
  const src = state.tables.find(x => x.id === tid);
  const dst = state.tables.find(x => x.id === targetId);
  if (!src || !dst || dst.status !== 'empty') return showToast('目标桌台不可用', true);
  Object.assign(dst, {
    status: 'reserved',
    guests: src.guests,
    staff: src.staff,
    minSpend: Math.max(src.minSpend || 0, dst.minSpend || 0),
    deposit: src.deposit || 0,
    reserveName: src.reserveName,
    reserveTime: src.reserveTime,
    remark: src.remark || '',
    vipHint: src.vipHint || '',
    subBills: []
  });
  Object.assign(src, { status: 'empty', guests: 0, staff: '', deposit: 0, reserveName: '', reserveTime: '', remark: '', vipHint: '', subBills: [] });
  openOverlay('ReservedTableSheet', { tid: dst.id });
  showToast(`预订已从 ${src.id} 转至 ${dst.id}`);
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
    showToast(`${tid} 已取消预订 · 没收定金 ${fmt(dep)} 计入实收`, true);
  } else {
    showToast(`${tid} 已取消预订 · 定金 ${fmt(dep)} 原路退回`);
  }
  t.status = 'empty'; t.deposit = 0; t.guests = 0; t.reserveName = ''; t.vipHint = '';
  closeOverlay();
}

export function openPendingClearSheet(tid) {
  openOverlay('PendingClearSheet', { tid });
}

// 0.9.1 #4 演示模式同步主桌「拼台中」占位状态：主单离桌仍有拼台子单 → 主桌置 sharing；最后一个子单离桌 → 释放主桌回 empty
function applyDemoTableLeave(t) {
  if (!t) return 'empty';
  if (t.isSubCard) {
    const baseNo = t.parentTableNo || String(t.id).replace(/-拼\d+$/, '');
    const ti = state.tables.findIndex(x => x.id === t.id);
    if (ti >= 0) state.tables.splice(ti, 1);
    const leftSubs = state.tables.filter(x => x.isSubCard && x.parentTableNo === baseNo);
    const parent = state.tables.find(x => x.id === baseNo);
    if (parent && parent.status === 'sharing') {
      if (leftSubs.length > 0) {
        parent.shareCount = leftSubs.length;
        parent.shareSubIds = leftSubs.map(x => x.id);
      } else {
        Object.assign(parent, { status: 'empty', shareCount: 0, shareSubIds: [], guests: 0, staff: '', openedAt: '', deposit: 0, vipHint: '', subBills: [] });
      }
    }
    return 'sub_removed';
  }
  const activeSubs = state.tables.filter(x => x.isSubCard && x.parentTableNo === t.id);
  if (activeSubs.length > 0) {
    Object.assign(t, {
      status: 'sharing',
      shareCount: activeSubs.length,
      shareSubIds: activeSubs.map(x => x.id),
      guests: activeSubs.reduce((s, x) => s + (x.guests || 0), 0),
      staff: activeSubs.map(x => x.staff).filter((v, i, a) => v && a.indexOf(v) === i).join(' / ') || '拼台中',
      subBills: [],
      vipHint: '',
      deposit: 0,
      linkedTo: null,
    });
    return 'sharing';
  }
  Object.assign(t, { status: 'empty', shareCount: 0, shareSubIds: [], guests: 0, staff: '', openedAt: '', subBills: [], vipHint: '', deposit: 0, linkedTo: null });
  return 'empty';
}

export function clearTableNow(tid, reopen) {
  if (live.on) return L.clearTableNow(tid, reopen);
  const t = state.tables.find(x => x.id === tid);
  unlinkPartnerSafely(t);
  state.lockers.forEach(l => { if (l.inUseTable === tid) l.inUseTable = null; });
  const mode = applyDemoTableLeave(t);
  closeOverlay();
  if (mode === 'sharing') {
    showToast(`${tid} 主单已清台 · 当前拼台中（桌台仍占用）`);
  } else if (reopen && mode === 'empty') {
    openEmptyTableSheet(tid);
  } else {
    showToast(`${tid} 已清台为空`);
  }
}

// ==================== Table Detail Sheet ====================
export function openTableDetail(tid, opts?) {
  // 1.0.1 Helium P1-#4 + 1.0.4 #1：默认打开任意桌台详情一律清空旧返回栈（防止绕过主入口打开他桌后误回跳）
  if (!(opts && opts.keepCashReturn)) tmp.returnToPendingCash = null;
  if (!(opts && opts.keepClearBoardReturn)) tmp.returnToWorkClearBoard = null;
  tmp.returnToOrders = null;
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
    const sbCur = activeSubBill(t);
    const label = sbCur ? sbCur.label : '子单';
    t.subBills.splice(state.activeSubBillIdx, 1);
    state.activeSubBillIdx = 0;
    showToast(`${t.id} · ${label} 已付清结束（其余拼台继续在座）`);
    renderTableDetailSheet();
  } else {
    unlinkPartnerSafely(t);
    state.lockers.forEach(l => { if (l.inUseTable === t.id) l.inUseTable = null; });
    const mode = applyDemoTableLeave(t);
    closeOverlay();
    showToast(mode === 'sharing' ? `${t.id} 主单已清台 · 当前拼台中（桌台仍占用）` : `${t.id} 已结清并恢复空台`);
  }
}

export function removeEmptySubBill(idx) {
  if (live.on) return L.removeEmptySubBill(idx);
  const t = state.tables.find(x => x.id === state.activeTableId);
  if (!t || t.subBills.length <= 1 || t.subBills[idx].items.length > 0) return;
  t.subBills.splice(idx, 1);
  state.activeSubBillIdx = 0;
  showToast('已取消空拼台');
  renderTableDetailSheet();
}

export function reorderOneMore(itemUid) {
  if (live.on) return L.reorderOneMore(itemUid);
  const t = state.tables.find(x => x.id === state.activeTableId);
  if (t.status === 'claim') claimTableResponsibility(t.id);
  const sb = activeSubBill(t);
  if (!sb) return;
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
  const sb = activeSubBill(t);
  const it = sb && sb.items.find(i => i.uid === itemUid);
  if (it) { it.state = 'served'; showToast(`已叫起出品：${it.name}`); }
  state.selectedItemUid = null; renderTableDetailSheet();
}

export function rushItem(itemUid) {
  if (live.on) return L.rushItem(itemUid);
  const t = state.tables.find(x => x.id === state.activeTableId);
  const sb = activeSubBill(t);
  const it = sb && sb.items.find(i => i.uid === itemUid);
  if (it) { it.rushed = true; showToast(`已重打加急催单票：${it.name}`, true); }
  state.selectedItemUid = null; renderTableDetailSheet();
}

export function giftItem(itemUid) {
  if (live.on) return L.giftItem(itemUid);
  const t = state.tables.find(x => x.id === state.activeTableId);
  const sb = activeSubBill(t);
  const it = sb && sb.items.find(i => i.uid === itemUid);
  if (!it) return;
  const cost = it.price * it.qty;
  const remain = state.shift.giftQuotaTotal - state.shift.giftQuotaUsed;
  if (cost > remain) { showToast(`超出本班可赠余额（余 ${fmt(remain)}）`, true); return; }
  it.gifted = true;
  state.shift.giftQuotaUsed += cost;
  state.auditLogs.unshift({ type: 'gift', title: `${t.id} 赠酒 · ${it.name} ${fmt(cost)}`, sub: `赠额已用 ${fmt(state.shift.giftQuotaUsed)}/${fmt(state.shift.giftQuotaTotal)} · ${state.currentStaff} · 刚刚` });
  state.selectedItemUid = null;
  state.tdTargetTab = 2;
  showToast(`已赠送 ${it.name} · 余赠额 ${fmt(state.shift.giftQuotaTotal - state.shift.giftQuotaUsed)}`);
  renderTableDetailSheet();
}

// 0.8.0 #2 支持同时赠送多个勾选商品（原子校验本班赠额）
export function giftItems(itemUids) {
  if (!Array.isArray(itemUids) || !itemUids.length) return;
  if (live.on) return L.giftItems(itemUids);
  const t = state.tables.find(x => x.id === state.activeTableId);
  const sb = activeSubBill(t);
  if (!sb) return;
  const set = new Set(itemUids);
  const targets = sb.items.filter(i => set.has(i.uid) && !i.gifted && !i.paidOnline && !i.isGroupPkg && !i.voided && !i.pendingVoid && !i._wine);
  if (!targets.length) return showToast('所选商品无法赠送', true);
  const totalCost = targets.reduce((s, i) => s + (Number(i.price) || 0) * (Number(i.qty) || 1), 0);
  const remain = state.shift.giftQuotaTotal - state.shift.giftQuotaUsed;
  if (totalCost > remain) { showToast(`超出本班可赠余额（余 ${fmt(remain)}）`, true); return; }
  targets.forEach(it => { it.gifted = true; });
  state.shift.giftQuotaUsed += totalCost;
  state.auditLogs.unshift({
    type: 'gift',
    title: `${t.id} 批量赠酒 ${targets.length} 项 · ${fmt(totalCost)}`,
    sub: `赠额已用 ${fmt(state.shift.giftQuotaUsed)}/${fmt(state.shift.giftQuotaTotal)} · ${state.currentStaff} · 刚刚`,
  });
  state.selectedItemUid = null;
  state.tdTargetTab = 2;
  showToast(targets.length === 1 ? `已赠送 ${targets[0].name}` : `已批量赠送 ${targets.length} 项商品 · 余赠额 ${fmt(state.shift.giftQuotaTotal - state.shift.giftQuotaUsed)}`);
  renderTableDetailSheet();
}

// 0.7.2 #4/#5 & 0.9.2 #6 权限分离：canVoidDirect 免审直接退品/换品；canRefundDirect 退品确认后直接一步退款
export function canVoidDirect() {
  if (live.on) return !!state.canVoid;
  return state.role === 'boss';
}

export function canRefundDirect() {
  if (live.on) return !!state.canRefund;
  return state.role === 'boss';
}

export function promptVoidOrRefund(itemUid, isRefund, itemUids?) {
  openOverlay('VoidRefundPrompt', { itemUid: itemUid || '', isRefund: !!isRefund, itemUids: Array.isArray(itemUids) ? itemUids : [] });
}

// 0.9.2 #6 退品按权限分流：无退品权挂「审」；有退品权直接退标「退」；有退款权确认后直接退品并原路退款
export function confirmBatchVoidOrRefund(itemUids, reason, opts?: any) {
  if (!Array.isArray(itemUids) || !itemUids.length) return;
  if (live.on) return L.confirmBatchVoidOrRefund(itemUids, reason, opts);
  const t = state.tables.find(x => x.id === state.activeTableId);
  const sb = activeSubBill(t);
  if (!sb) return;
  const set = new Set(itemUids);
  const direct = canVoidDirect();
  const autoRef = direct && canRefundDirect() && !!(opts && opts.autoRefund);
  let cnt = 0;
  let paidSum = 0;
  sb.items.forEach(it => {
    if (!set.has(it.uid) || it._wine || it.voided) return;
    if (direct) {
      it.voided = true;
      it.pendingVoid = false;
      if (it.paidOnline && !it.gifted) paidSum += (Number(it.price) || 0) * (Number(it.qty) || 1);
    } else {
      it.pendingVoid = true;
      it.pendingVoidRequestId = Date.now() + cnt;
      it.pendingVoidReason = reason;
      it.pendingVoidByName = state.currentStaff || '店员';
    }
    cnt++;
  });
  if (direct && paidSum > 0 && !autoRef) {
    sb._overpaid = Math.round(((Number(sb._overpaid) || 0) + paidSum) * 100) / 100;
  }
  state.selectedItemUid = null;
  if (!direct) showToast(`已提交 ${cnt} 项退品审批（标「审」，待审核同意）`, true);
  else if (autoRef && paidSum > 0) showToast(`已直接退品 ${cnt} 项并原路退款 ${fmt(paidSum)}`);
  else showToast(`已直接退品 ${cnt} 项（已标「退」）`);
  renderTableDetailSheet();
}

export function confirmVoidOrRefund(itemUid, reason, isRefund, opts?: any) {
  if (live.on) return L.confirmVoidOrRefund(itemUid, reason, isRefund, opts);
  const t = state.tables.find(x => x.id === state.activeTableId);
  const sb = activeSubBill(t);
  if (!sb) return;
  const it = sb.items.find(i => i.uid === itemUid);
  if (!it || it.voided) return;
  const direct = canVoidDirect();
  const autoRef = direct && canRefundDirect() && !!(opts && opts.autoRefund);
  if (direct) {
    it.voided = true;
    it.pendingVoid = false;
    const paidAmt = it.paidOnline && !it.gifted ? (Number(it.price) || 0) * (Number(it.qty) || 1) : 0;
    if (paidAmt > 0 && !autoRef) {
      sb._overpaid = Math.round(((Number(sb._overpaid) || 0) + paidAmt) * 100) / 100;
    }
    state.selectedItemUid = null;
    if (autoRef && paidAmt > 0) showToast(`已退品「${it.name}」并原路退款 ${fmt(paidAmt)}`);
    else showToast(`已直接退品：${it.name}（已标「退」）`);
    renderTableDetailSheet();
    return;
  }
  it.pendingVoid = true;
  it.pendingVoidRequestId = Date.now();
  it.pendingVoidReason = reason;
  it.pendingVoidByName = state.currentStaff || '店员';
  state.selectedItemUid = null;
  showToast(`已提交退品审批：${it.name}（标「审」，待审核同意）`, true);
  renderTableDetailSheet();
}

// 0.8.0 #5 审核挂审退品（通过变「退」不自动退款；已付商品计入待退金额 _overpaid，交由手工原路退款面板处理）
export function reviewVoidItem(it, approve) {
  if (!it) return;
  if (!canVoidDirect()) return showToast('需要管理员或具备退品权限的人员审批', true);
  if (live.on) return L.reviewVoidItem(it.pendingVoidRequestId, approve, !!(it.isGroupPkg && it.paidOnline));
  const t = state.tables.find(x => x.id === state.activeTableId);
  const sb = activeSubBill(t);
  if (!approve) {
    it.pendingVoid = false;
    it.pendingVoidRequestId = null;
    it.pendingVoidReason = '';
    showToast(`已驳回「${it.name}」退品申请 · 恢复可结账`);
    renderTableDetailSheet();
    return;
  }
  const amt = it.price * it.qty;
  const wasPaid = !!it.paidOnline;
  it.pendingVoid = false;
  it.pendingVoidRequestId = null;
  it.voided = true;
  it.paidOnline = false;
  if (wasPaid && sb) {
    sb._overpaid = Math.round(((Number(sb._overpaid) || 0) + amt) * 100) / 100;
  }
  state.auditLogs.unshift({ type: 'void', title: `${t ? t.id : ''} 退品审批通过 · ${it.name} ${fmt(amt)}`, sub: `原因：${it.pendingVoidReason || '审批退品'} · ${state.currentStaff}` });
  showToast(wasPaid ? `审批通过 · ${it.name} 已退，请点击「去退款」手动原路退回 ${fmt(amt)}` : `审批已通过 · ${it.name} 已退（标「退」）`);
  renderTableDetailSheet();
}

// 0.8.0 #5 打开手动分渠道原路退款面板
export function openManualRefundModal(tid) {
  openOverlay('ManualRefundModal', { tid });
}

// 0.8.0 #4 / 1.5.0 #6a 撤销选中的充值订单
export async function undoTableTopups(txnIds, reason = '') {
  if (!Array.isArray(txnIds) || !txnIds.length) return false;
  if (live.on) return L.undoTableTopups(txnIds, reason || undefined);
  const t = state.tables.find(x => x.id === state.activeTableId);
  if (t && Array.isArray(t.topupOrders)) {
    const idSet = new Set(txnIds.map(String));
    t.topupOrders = t.topupOrders.map(tp => idSet.has(String(tp._id || tp.id)) ? { ...tp, undone: true, undoStatus: 2 } : tp);
    t.topupAmount = t.topupOrders.filter(x => !x.undone).reduce((s, x) => s + (Number(x.amount) || 0), 0);
  }
  showToast(`已撤销 ${txnIds.length} 笔充值订单`);
  renderTableDetailSheet();
  return true;
}

// 1.5.0 #6b 打开充值单转单目标桌选择器
export function openTopupTransferPicker(tid, txnId, orderNo5 = '') {
  openOverlay('TargetTablePicker', { mode: 'topup_transfer', tid, txnId, orderNo5 });
}

// 1.5.0 #6b 执行充值单转单
export async function transferTopupToTable(srcTid, txnId, targetId, orderNo5 = '') {
  if (live.on) return L.transferTopupToTable(srcTid, txnId, targetId, orderNo5);
  const src = state.tables.find(x => x.id === srcTid);
  const dst = state.tables.find(x => x.id === targetId);
  if (!src || !dst || !Array.isArray(src.topupOrders)) return false;
  const idx = src.topupOrders.findIndex(tp => Number(tp._id || tp.id) === Number(txnId) || String(tp.id) === String(txnId));
  if (idx < 0) return false;
  const [moved] = src.topupOrders.splice(idx, 1);
  if (!Array.isArray(dst.topupOrders)) dst.topupOrders = [];
  dst.topupOrders.unshift(moved);
  src.topupAmount = src.topupOrders.filter(x => !x.undone).reduce((s, x) => s + (Number(x.amount) || 0), 0);
  dst.topupAmount = dst.topupOrders.filter(x => !x.undone).reduce((s, x) => s + (Number(x.amount) || 0), 0);
  state.activeTableId = src.id;
  state.tdTargetTab = 1;
  renderTableDetailSheet();
  showToast(`已将充值单 ${orderNo5 || ''} 转至 ${dst.id}`);
  return true;
}

// 1.5.0 #6c/#6d 修改充值单下单人或业绩归属
export async function updateTopupStaffNow(tid, txnId, payload: { operatorId?: number; operatorName?: string; staffId?: number; staffName?: string }) {
  if (live.on) {
    const req: { operatorId?: number; staffId?: number } = {};
    if (payload.operatorId != null) req.operatorId = payload.operatorId;
    if (payload.staffId != null) req.staffId = payload.staffId;
    return L.updateTopupStaffNow(txnId, req);
  }
  const t = state.tables.find(x => x.id === tid);
  if (t && Array.isArray(t.topupOrders)) {
    const hit = t.topupOrders.find(tp => Number(tp._id || tp.id) === Number(txnId) || String(tp.id) === String(txnId));
    if (hit) {
      if (payload.operatorId != null) {
        hit.operatorId = payload.operatorId;
        hit.operatorName = payload.operatorName || hit.operatorName;
      }
      if (payload.staffId != null) {
        hit.staffId = payload.staffId;
        hit.staff = payload.staffName || hit.staff;
      }
    }
  }
  showToast(payload.staffId != null ? '已更新充值单业绩归属' : '已更新充值单下单人');
  return true;
}

// 0.7.2 #6 / 0.9.6 #16 / 0.9.11 Bug#1 团购扫码核销弹窗（支持从结账页传入目标已点团购行、预选团购或待抵扣团购列表）
export function openGrouponScanModal(tid, extra?: { fromCheckout?: boolean; targetItem?: any; preselectedItem?: any; pendingGrouponItems?: any[]; orderId?: number }) {
  openOverlay('GrouponScanModal', { tid, ...(extra || {}) });
}

export async function scanVerifyGrouponNow(tid, code, grouponId?, targetItemId?, fromCheckout = false, keepOverlay = false, opts?) {
  const clean = String(code || '').trim();
  if (clean.length < 4) { showToast('请输入有效的券码（至少 4 位）', true); return false; }
  if (live.on) return L.scanVerifyGrouponNow(tid, clean, grouponId, targetItemId, fromCheckout, keepOverlay, opts);
  const t = state.tables.find(x => x.id === tid);
  const sb = t && t.subBills[state.activeSubBillIdx];
  if (!sb) return false;
  if (/^1K/i.test(clean)) {
    const list = Array.isArray(state._demoCoupons) ? state._demoCoupons : [];
    const found = list.find(c => String(c.code || '').toUpperCase() === clean.toUpperCase());
    if (!found) {
      showToast('未找到该系统商品券，请核对券码', true);
      return false;
    }
    if (Number(found.status) !== 0) {
      showToast('该系统商品券已核销或已作废', true);
      return false;
    }
    const prodName = found.productName || '招牌精酿';
    found.status = 1;
    sb.items.unshift({
      uid: uid(), name: prodName, spec: '系统商品券核销', qty: 1, price: 0,
      state: 'served', gifted: true, paidOnline: false, isBottle: false, isGroupPkg: false, rushed: false,
      _batch: 99, _batchTime: '刚刚 · 系统赠券', _couponCode: clean.toUpperCase()
    });
    state.activeTableId = tid;
    if (fromCheckout) closeOverlay();
    else openOverlay('TableDetailSheet', {});
    showToast(`系统商品券核销成功：${prodName} 已自动挂入本桌`);
    return true;
  }
  if (!Array.isArray(state._usedGrouponCodes)) state._usedGrouponCodes = [];
  if (state._usedGrouponCodes.includes(clean)) { showToast('该团购码已核销过，请勿重复核销', true); return false; }
  if (targetItemId) {
    const hit = sb.items.find(i => i.isGroupPkg && !i.paidOnline && (i._id === targetItemId || i.uid === targetItemId));
    if (hit) {
      state._usedGrouponCodes.push(clean);
      hit.paidOnline = true;
      hit._prepayPending = false;
      hit._unpaidOrder = false;
      hit._couponCodes = [...(hit._couponCodes || []), clean];
      adjustRevenue('group', hit.price * (hit.qty || 1), 0);
      if (fromCheckout) closeOverlay();
      else { state.activeTableId = tid; openOverlay('TableDetailSheet', {}); }
      showToast(`团购抵扣成功：${hit.name}（券码 ${clean}）`);
      return true;
    }
  }
  const sets = (state.menu || []).filter(m => m.isGroupPkg);
  const pkg = (grouponId && sets.find(m => m.id === grouponId || m._gid === grouponId)) || sets[0] || { id: 'g_demo', name: '美团双人微醺套餐', price: 198 };
  state._usedGrouponCodes.push(clean);
  sb.items.unshift({
    uid: uid(), menuId: pkg.id, name: pkg.name, spec: '美团券核销 · 券已核', qty: 1, price: pkg.price,
    state: 'served', gifted: false, paidOnline: true, isBottle: false, isGroupPkg: true, rushed: false,
    _batch: 99, _batchTime: '刚刚 · 扫码核销', _couponCodes: [clean]
  });
  adjustRevenue('group', pkg.price, 0);
  if (fromCheckout) {
    closeOverlay();
    showToast(`团购验券成功：${pkg.name}（券码 ${clean}）`);
    return true;
  }
  state.activeTableId = tid;
  openOverlay('TableDetailSheet', {});
  showToast(`团购验券成功：${pkg.name} 已加入消费（券码 ${clean}）`);
  return true;
}

export async function cancelPrepayBatchNow(batchId, tid, batchNo?) {
  if (live.on) return L.cancelPrepayBatchNow(batchId, tid);
  const t = state.tables.find(x => x.id === tid);
  const sb = t && t.subBills[state.activeSubBillIdx];
  if (!sb) return false;
  sb.items = sb.items.filter(i => !(i._prepayPending && (batchNo == null || i._batch === batchNo)));
  showToast('已取消该未结订单');
  return true;
}

// 0.7.2 #11/#12 复台入口（空台右上 & 已开台并台右方）
export async function openReopenTableModal(tid) {
  let candidates = [];
  if (live.on) {
    candidates = await L.loadReopenCandidates(tid);
  } else {
    const baseNo = String(tid || '').replace(/-复\d+$/, '');
    candidates = (state.orders || [])
      .filter(o => o && o.table === baseNo && !o.reversed && o.status !== 'credit_pending')
      .map((o, idx) => ({
        orderId: o.id || (9000 + idx),
        orderNo5: String(o.orderNo || o.id || (4800 + idx)).replace(/\D/g, '').slice(-5).padStart(5, '0'),
        tableNo: baseNo,
        openedAt: o.openedAt || '21:10',
        closedAt: o.time || '22:45',
        staffName: o.staff || '阿杰',
        customerName: o.customerName || '林先生',
        guests: o.guests || 3,
        amount: Number(o.total) || 0,
        remark: o.remark || '',
        itemsSummary: Array.isArray(o.lines) ? o.lines.map(l => `${l.name}×${l.qty || 1}`) : [],
        _rawOrder: o,
      }));
  }
  if (!candidates.length) {
    const srcTbl = (state.tables || []).find(x => x.id === tid);
    const isOcc = !!(srcTbl && srcTbl.status !== 'empty');
    showToast(`${tid} 当营业日没有可${isOcc ? '复台' : '反结账'}账单`, true);
    return;
  }
  openOverlay('ReopenTableModal', { tid, candidates });
}

export async function commitReopenTable(candidate, tid) {
  if (!candidate) return;
  if (live.on) return L.commitReopenTable(candidate.orderId, tid);
  const src = state.tables.find(x => x.id === tid);
  if (!src) return;
  const baseNo = String(tid).replace(/-复\d+$/, '');
  const isBusy = src.status !== 'empty';
  let targetId = src.id;
  let targetTable = src;
  if (isBusy) {
    let n = 1;
    while (state.tables.some(x => x.id === `${baseNo}-复${n}`)) n++;
    targetId = `${baseNo}-复${n}`;
    targetTable = {
      id: targetId, area: src.area, seats: src.seats || 4, status: 'occupied',
      guests: candidate.guests || 2, staff: candidate.staffName || '阿杰',
      openedAt: candidate.openedAt || '21:30', _openedAtMs: Date.now() - 3600000,
      minSpend: 0, deposit: 0, linkedTo: null, vipHint: candidate.customerName || '',
      remark: candidate.remark || '复台账单', subBills: [], _tempReopen: true
    };
    const idx = state.tables.findIndex(x => x.id === src.id);
    state.tables.splice(idx + 1, 0, targetTable);
  } else {
    Object.assign(targetTable, {
      status: 'occupied', guests: candidate.guests || 2, staff: candidate.staffName || '阿杰',
      openedAt: candidate.openedAt || '21:30', _openedAtMs: Date.now() - 3600000,
      vipHint: candidate.customerName || '', remark: candidate.remark || '复台账单'
    });
  }
  const raw = candidate._rawOrder;
  const items = (raw && Array.isArray(raw.lines) && raw.lines.length)
    ? raw.lines.map(l => ({ uid: uid(), name: l.name, spec: '复台原单', qty: l.qty || 1, price: l.price || 0, state: 'served', gifted: false, paidOnline: false, isBottle: false, isGroupPkg: false, rushed: false }))
    : [{ uid: uid(), name: '历史复台酒水', spec: '复台原单', qty: 1, price: candidate.amount || 0, state: 'served', gifted: false, paidOnline: false, isBottle: false, isGroupPkg: false, rushed: false }];
  targetTable.subBills = [{ label: '复台原单', partialPaid: 0, partialLogs: [], items }];
  if (raw) raw.reversed = true;
  state.activeTableId = targetId;
  state.activeSubBillIdx = 0;
  openOverlay('TableDetailSheet', {});
  showToast(isBusy ? `原桌已占 · 已反结账至临时桌「${targetId}」` : `${targetId} 反结账成功`);
}

export function declineCrossTableGift(itemUid) {
  if (live.on) return L.declineCrossTableGift(itemUid);
  const t = state.tables.find(x => x.id === state.activeTableId);
  const sb = activeSubBill(t);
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

export function openTargetTablePicker(mode, extra = {}) {
  openOverlay('TargetTablePicker', { mode, ...extra });
}

// 0.9.1 #25 打开单笔转单目标桌选择器
export function openBatchTransferPicker(tid, batchId, batchNo, orderNo5, batchKey = '') {
  openOverlay('TargetTablePicker', { mode: 'batch_transfer', tid, batchId, batchNo, orderNo5, batchKey });
}

// 0.9.1 #25 执行单笔转单（真数据调后端 /bar/order/transfer-batch，演示模式本地迁移该轮商品）
export function transferOrderBatch(srcTid, batchId, batchNo, orderNo5, targetId, batchKey = '') {
  if (live.on) return L.transferOrderBatch(srcTid, batchId, batchNo, orderNo5, targetId);
  const src = state.tables.find(x => x.id === srcTid);
  const dst = state.tables.find(x => x.id === targetId);
  if (!src || !dst) return;
  const sb = activeSubBill(src);
  if (!sb) return;
  const matchFn = (it) => {
    if (it._wine || (it.name && String(it.name).startsWith('取存酒'))) return false;
    if (batchNo != null && it._batch != null) return String(it._batch) === String(batchNo);
    if (batchKey === 'demo_paid') return !!it.paidOnline && !it.gifted;
    if (batchKey === 'demo_unpaid') return !it.paidOnline && !it.gifted;
    if (batchKey && batchKey.startsWith('g_')) return !!it.gifted;
    return !it.paidOnline;
  };
  const moving = (sb.items || []).filter(matchFn);
  if (!moving.length) {
    showToast('未找到可转单的商品明细', true);
    return;
  }
  if (moving.some(i => i.isCrossGift)) {
    showToast('邻桌赠酒订单暂不支持单笔转单', true);
    return;
  }
  sb.items = (sb.items || []).filter(it => !moving.includes(it));
  if (dst.status === 'empty') {
    const now = new Date();
    const hm = `${String(now.getHours()).padStart(2, '0')}:${String(now.getMinutes()).padStart(2, '0')}`;
    Object.assign(dst, {
      status: 'occupied',
      guests: src.guests || 2,
      staff: src.staff || state.currentStaff || '自来客',
      openedAt: hm,
      _openedAtMs: Date.now(),
      subBills: [{ label: '主单', partialPaid: 0, partialLogs: [], items: [] }],
    });
  }
  if (!dst.subBills || !dst.subBills.length) {
    dst.subBills = [{ label: '主单', partialPaid: 0, partialLogs: [], items: [] }];
  }
  const tagged = moving.map(it => ({ ...it, _mergedFrom: it._mergedFrom || src.id }));
  dst.subBills[0].items.unshift(...tagged);
  state.activeTableId = src.id;
  renderTableDetailSheet();
  showToast(`已将单号 ${orderNo5 || ''} 转至 ${dst.id}`);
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
    if (src.isSubCard) {
      const si = state.tables.findIndex(x => x.id === src.id);
      if (si >= 0) state.tables.splice(si, 1);
    } else {
      const subIdx = state.tables.findIndex(x => x.isSubCard && x.parentTableNo === src.id);
      if (subIdx >= 0) {
        const sub = state.tables[subIdx];
        Object.assign(src, { status: sub.status, guests: sub.guests, staff: sub.staff, openedAt: sub.openedAt, deposit: sub.deposit, vipHint: sub.vipHint, subBills: sub.subBills, linkedTo: sub.linkedTo });
        state.tables.splice(subIdx, 1);
      } else {
        Object.assign(src, { status: 'empty', guests: 0, staff: '', openedAt: '', deposit: 0, vipHint: '', subBills: [], linkedTo: null });
      }
    }
    state.activeTableId = dst.id;
    closeOverlay();
    state.subScreen = null;
    state.tab = 'tables';
    showToast(`已从 ${src.id} 转台至 ${dst.id}`);
    return;
  } else if (mode === 'merge') {
    unlinkPartnerSafely(src);
    dst.guests += src.guests;
    dst.deposit += src.deposit;
    src.subBills.forEach(sb => {
      const tagged = (sb.items || []).map(it => ({ ...it, _mergedFrom: it._mergedFrom || src.id }));
      dst.subBills[0].items.push(...tagged);
      dst.subBills[0].partialPaid = (dst.subBills[0].partialPaid || 0) + (sb.partialPaid || 0);
    });
    state.lockers.forEach(l => { if (l.inUseTable === src.id) l.inUseTable = dst.id; });
    if (src.isSubCard) {
      const si = state.tables.findIndex(x => x.id === src.id);
      if (si >= 0) state.tables.splice(si, 1);
      state.activeTableId = dst.id;
    } else if (dst.isSubCard && dst.parentTableNo === src.id) {
      Object.assign(src, { status: dst.status, guests: dst.guests, staff: dst.staff, openedAt: dst.openedAt, deposit: dst.deposit, vipHint: dst.vipHint, subBills: dst.subBills, linkedTo: dst.linkedTo });
      const di = state.tables.findIndex(x => x.id === dst.id);
      if (di >= 0) state.tables.splice(di, 1);
      state.activeTableId = src.id;
    } else {
      const subIdx = state.tables.findIndex(x => x.isSubCard && x.parentTableNo === src.id);
      if (subIdx >= 0) {
        const sub = state.tables[subIdx];
        Object.assign(src, { status: sub.status, guests: sub.guests, staff: sub.staff, openedAt: sub.openedAt, deposit: sub.deposit, vipHint: sub.vipHint, subBills: sub.subBills, linkedTo: sub.linkedTo });
        state.tables.splice(subIdx, 1);
      } else {
        Object.assign(src, { status: 'empty', guests: 0, staff: '', openedAt: '', deposit: 0, vipHint: '', subBills: [], linkedTo: null });
      }
      state.activeTableId = dst.id;
    }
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

// 0.8.0 #12 拼台等同开台：弹出开台表单重新确认营销、客人信息、存酒、低消与备注
export function openSubOpenSheet(tid) {
  const t = state.tables.find(x => x.id === (tid || state.activeTableId));
  if (!t) return;
  const openType = 'walkin';
  state.openForm = {
    editMode: false,
    subMode: true,
    guests: 2,
    openType,
    staff: '自来客',
    staffQuery: '',
    showStaffDrop: false,
    showTypeCfg: false,
    customerName: '',
    remark: '',
    minSpend: 0,
    includeGift: false,
    showMore: false,
    phone: '',
    tail: '',
    matchedLocker: null,
    matchedLockers: [],
    takeOutLocker: false,
    takeOutSlots: [],
    showReserve: false,
    reserveDate: '',
    reserveTime: '21:00',
    reserveDeposit: '',
    reserveMethod: 'wx',
  };
  openOverlay('EmptyTableSheet', { tid: t.id });
}

// 0.8.0 #8 & #12 确认拼台开单：生成主界面独立桌卡（如 A3-拼1），支持独立转台/并台/点单/结账
export function confirmSubOpenTable(tid, goOrder = false) {
  if (live.on) return L.confirmSubOpenTable(tid, goOrder);
  const src = state.tables.find(x => x.id === tid);
  if (!src) return;
  const f = state.openForm;
  const baseNo = src.parentTableNo || String(src.id).replace(/-拼\d+$/, '');
  let n = 1;
  while (state.tables.some(x => x.id === `${baseNo}-拼${n}`)) n++;
  const newId = `${baseNo}-拼${n}`;
  const staff = f.staff === '自来客' ? '自来客' : (f.staff || '自来客');
  const cname = String(f.customerName || '').trim();
  const remark = String(f.remark || '').trim();
  const digits = String(f.phone || f.tail || '').replace(/\D/g, '');
  const now = new Date();
  const hm = `${String(now.getHours()).padStart(2, '0')}:${String(now.getMinutes()).padStart(2, '0')}`;
  const items = [];
  const slotSet = new Set(f.takeOutSlots || []);
  const toTake = (f.matchedLockers || []).filter(l => l && !l.inUseTable && slotSet.has(lockerKeyOf(l)));
  toTake.forEach(l => {
    l.inUseTable = newId;
    items.push({ uid: uid(), name: `取存酒 · ${l.wine}`, spec: `${l.slot} 柜已出库 · ${l.remain >= 10 ? '整瓶 1 支' : '余瓶 0.' + Math.max(1, Math.min(9, Math.round(l.remain))) + ' 支'}`, qty: 1, price: 0, state: 'served', gifted: true, paidOnline: false, isBottle: true, isGroupPkg: false, rushed: false, _wine: true });
  });
  const card = {
    id: newId,
    isSubCard: true,
    parentTableNo: baseNo,
    subNo: n,
    area: src.area,
    seats: src.seats || 4,
    status: 'occupied',
    guests: f.guests || 2,
    staff,
    openedAt: hm,
    _openedAtMs: Date.now(),
    minSpend: Number(f.minSpend) || 0,
    deposit: 0,
    linkedTo: null,
    vipHint: cname || (digits.length >= 4 ? `尾号 ${digits.slice(-4)}` : ''),
    remark,
    reservePhone: digits.length === 11 ? digits : '',
    _cname: cname,
    _tail: digits.length >= 4 ? digits.slice(-4) : '',
    subBills: [{ label: `拼台 #${n}`, partialPaid: 0, partialLogs: [], items }],
  };
  const idx = state.tables.findIndex(x => x.id === src.id);
  state.tables.splice(idx + 1, 0, card);
  closeOverlay();
  state.activeTableId = newId;
  state.activeSubBillIdx = 0;
  if (goOrder) startOrdering();
  else {
    state.subScreen = null;
    state.tab = 'tables';
  }
  showToast(`已生成拼台 ${newId} · 营销 ${staff}`);
}

export function addSubBill() {
  return openSubOpenSheet(state.activeTableId);
}

export function mergeSubBills() {
  if (live.on) return L.mergeSubBills();
  const t = state.tables.find(x => x.id === state.activeTableId);
  const allItems = t.subBills.flatMap(sb => sb.items);
  const sumPartial = t.subBills.reduce((s, sb) => s + (sb.partialPaid || 0), 0);
  t.subBills = [{ label: '主单', partialPaid: sumPartial, partialLogs: [], items: allItems }];
  state.activeSubBillIdx = 0;
  showToast('已合并全部拼台账单');
  renderTableDetailSheet();
}

export function markPrecheck() {
  if (live.on) return L.markPrecheck();
  const t = state.tables.find(x => x.id === state.activeTableId);
  t.status = 'precheck'; closeOverlay();
  showToast(`${t.id} 已打预结单`);
}

export function cancelActiveTable() {
  if (live.on) return L.cancelActiveTable();
  const t = state.tables.find(x => x.id === state.activeTableId);
  const hasPaidOrItems = t.subBills.some(sb => sb.items.some(i => !i.gifted) || sb.partialPaid > 0);
  if (hasPaidOrItems) { showToast('单上仍有酒水或已收款，请先处理后再撤台', true); return; }
  unlinkPartnerSafely(t);
  state.lockers.forEach(l => { if (l.inUseTable === t.id) l.inUseTable = null; });
  const mode = applyDemoTableLeave(t);
  closeOverlay();
  showToast(mode === 'sharing' ? `${t.id} 主单已撤台 · 当前拼台中（桌台仍占用）` : `${t.id} 已撤台`);
}
