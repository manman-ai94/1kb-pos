// @ts-nocheck
// 6.2 数字酒柜的逻辑：照 Gemini 原型（1kb_pos_redesign_studio.html 第 2372 到 2463 行）原样搬的。
// 弹层的 HTML 在 overlays/NewLockerModal.vue、overlays/LockerCardModal.vue。
import * as L from '../live'
import { live } from '../live'
import { state, tmp, showToast, openOverlay, closeOverlay } from '../core'

export function quickBottleCheckInFromTable(tid) {
  if (live.on) return L.quickBottleCheckInFromTable(tid);
  const empty = state.lockers.find(l => !l.occupied);
  if (!empty) { showToast('酒柜已满', true); return; }
  openNewLockerModal(empty.slot, tid);
}

// fromTable 后面的问号：酒柜页点空柜时只传柜号（原型也是只传一个），不加类型检查会报少传
export function openNewLockerModal(slot, fromTable?) {
  if (live.on) return L.openNewLockerModal(slot, fromTable);
  tmp.nlGuest = '张先生'; tmp.nlPhone = '13800139900'; tmp.nlWine = '麦卡伦 12 年双桶'; tmp.nlRemain = 5;
  openOverlay('NewLockerModal', { slot, fromTable });
}

export function commitNewLocker(slot) {
  if (live.on) return L.commitNewLocker(slot);
  const l = state.lockers.find(x => x.slot === slot);
  const ph = String(tmp.nlPhone || '13800139900');
  Object.assign(l, { occupied: true, inUseTable: null, guest: tmp.nlGuest || '张先生', phone: ph, tail: ph.slice(-4), wine: tmp.nlWine || '自带威士忌', remain: tmp.nlRemain || 5, expireDays: 90, code: '1KB-' + ph.slice(-4), pref: '常规' });
  closeOverlay();
  showToast(`已存入 ${slot} 柜 · 有效期 90 天`);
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
    showToast(`${slot} 已取酒 · 余 ${l.remain} 成继续存柜`);
  }
  closeOverlay();
}
