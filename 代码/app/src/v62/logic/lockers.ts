// @ts-nocheck
// 6.2 数字酒柜的逻辑：照 Gemini 原型（1kb_pos_redesign_studio.html 第 2372 到 2463 行）原样搬的。
// 弹层的 HTML 在 overlays/NewLockerModal.vue、overlays/LockerCardModal.vue。
import * as L from '../live'
import { live } from '../live'
import { state, tmp, showToast, openOverlay, closeOverlay } from '../core'

export function quickBottleCheckInFromTable(tid, presetWines?) {
  if (live.on) return L.quickBottleCheckInFromTable(tid, presetWines);
  const empty = state.lockers.find(l => !l.occupied);
  if (!empty) { showToast('酒柜已满', true); return; }
  openNewLockerModal(empty.slot, tid, presetWines);
}

// fromTable 后面的问号：酒柜页点空柜时只传柜号（原型也是只传一个），不加类型检查会报少传
export function openNewLockerModal(slot, fromTable?, presetWines?) {
  if (live.on) return L.openNewLockerModal(slot, fromTable, presetWines);
  const t = fromTable ? state.tables.find(x => x.id === fromTable) : null;
  tmp.nlGuest = (t && t._cname) || '';
  tmp.nlPhone = (t && t.reservePhone) || '';
  tmp.nlPref = '';
  const list = [];
  if (Array.isArray(presetWines) && presetWines.length) {
    presetWines.forEach(w => {
      if (!w || !w.name) return;
      const ex = list.find(x => x.name === w.name);
      if (ex) ex.qty = Math.min(20, ex.qty + Math.max(1, Number(w.qty) || 1));
      else list.push({ productId: w.productId || undefined, name: String(w.name), qty: Math.min(20, Math.max(1, Number(w.qty) || 1)) });
    });
  } else if (typeof presetWines === 'string' && presetWines.trim()) {
    list.push({ name: presetWines.trim(), qty: 1 });
  }
  tmp.nlItems = list;
  tmp.nlWine = list.map(x => x.name).join('、');
  openOverlay('NewLockerModal', { slot, fromTable });
}

export function commitNewLocker(slot) {
  if (live.on) return L.commitNewLocker(slot);
  const items = Array.isArray(tmp.nlItems) ? tmp.nlItems.filter(x => x && x.name && (Number(x.qty) || 0) > 0) : [];
  if (!items.length) { showToast('请先从酒水单选择要存的酒水', true); return; }
  const ph = String(tmp.nlPhone || '').trim();
  if (!/^1\d{10}$/.test(ph)) { showToast('请先输入 11 位手机号（必填）', true); return; }
  const guest = String(tmp.nlGuest || '').trim() || ('尾号' + ph.slice(-4));
  const pref = String(tmp.nlPref || '').trim() || '常规';
  let placed = 0;
  items.forEach(item => {
    const empty = state.lockers.find(l => !l.occupied);
    if (empty) {
      Object.assign(empty, { occupied: true, inUseTable: null, guest, phone: ph, tail: ph.slice(-4), wine: `${item.name}${item.qty > 1 ? ' ×' + item.qty : ''}`, remain: 10, expireDays: 90, code: '1KB-' + ph.slice(-4), pref });
      placed++;
    }
  });
  closeOverlay();
  showToast(`已存入 ${placed || items.length} 款酒水 · 有效期 90 天`);
}

export function openLockerCardModal(slot) {
  if (live.on) return L.openLockerCardModal(slot);
  const l = state.lockers.find(x => x.slot === slot);
  if (!l || !l.occupied) return;
  tmp.verifyPhone = l.phone;
  openOverlay('LockerCardModal', { slot });
}

export function l_extend(slot) {
  if (live.on) return L.l_extend(slot);
  const l = state.lockers.find(x => x.slot === slot);
  l.expireDays += 30; openLockerCardModal(slot);
  showToast(`${slot} 已延期 30 天`);
}

export function pickUpLocker(slot, full) {
  if (live.on) return L.pickUpLocker(slot, full);
  const l = state.lockers.find(x => x.slot === slot);
  if (String(tmp.verifyPhone).trim() !== l.phone) { showToast('手机号核验不通过，禁止取酒', true); return; }
  if (full) {
    Object.assign(l, { occupied: false, inUseTable: null, guest: '', phone: '', tail: '', wine: '', remain: 0 });
    showToast(`${slot} 已核验全部取完并空出酒柜`);
  } else {
    l.remain = Math.max(1, l.remain - 2);
    l.inUseTable = null;
    showToast(`${slot} 已取酒 · ${l.remain >= 10 ? '整瓶 1 支' : '余瓶 0.' + Math.max(1, Math.min(9, Math.round(l.remain))) + ' 支'}继续存柜`);
  }
  closeOverlay();
}
