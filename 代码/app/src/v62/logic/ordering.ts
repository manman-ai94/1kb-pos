// @ts-nocheck
// 6.2 店员点单：照 Gemini 原型（第 1490 到 1610 行）原样搬的。renderOrderingView 在 views/OrderingView.vue，
// 规格面板的 HTML 在 overlays/OrderSpecModal.vue。
import * as L from '../live'
import { live } from '../live'
import { me } from '@/utils/session'
import { state, ui, tmp, uid, showToast, openOverlay, closeOverlay, activeSubBill } from '../core'
import { claimTableResponsibility, openTableDetail } from './tables'
import { startCheckout } from './checkout'
import { canCash, openStaffQrPaySheet } from './tables63'
import { quickBottleCheckInFromTable } from './lockers'

// 0.9.5 #12 同一服务员在未清台桌台下的购物车本地暂存（按 员工 + 桌台 + 订单ID/子单 隔离，清台换单号或换人自动失效）
const CART_STORE_KEY = 'bar_v62_order_carts_v1'
function loadCartMap() {
  if (state._orderDraftCache && typeof state._orderDraftCache === 'object') return state._orderDraftCache
  let map = {}
  try {
    const raw = uni.getStorageSync(CART_STORE_KEY)
    if (raw && typeof raw === 'string') map = JSON.parse(raw) || {}
    else if (raw && typeof raw === 'object') map = raw
  } catch (e) {}
  state._orderDraftCache = map
  return map
}
function persistCartMap(map) {
  state._orderDraftCache = map
  try { uni.setStorageSync(CART_STORE_KEY, JSON.stringify(map)) } catch (e) {}
}
function currentCartKey() {
  const tid = String(state.activeTableId || '')
  if (!tid) return ''
  const t = (state.tables || []).find(x => x.id === tid)
  const sb = t && t.subBills ? (t.subBills[state.activeSubBillIdx] || t.subBills[0]) : null
  const orderKey = sb && sb._orderId ? 'o' + sb._orderId : 's' + (state.activeSubBillIdx || 0)
  const staffKey = live.on ? 'u' + (me.userId || 0) : 'd:' + String(state.currentStaff || 'demo')
  return `${staffKey}|${tid}|${orderKey}`
}
export function saveCurrentOrderDraft() {
  if (state.orderingMode && state.orderingMode !== 'order') return
  const key = currentCartKey()
  if (!key) return
  const map = loadCartMap()
  if (Array.isArray(state.orderDraft) && state.orderDraft.length) {
    map[key] = state.orderDraft.map(d => ({ ...d }))
  } else {
    delete map[key]
  }
  persistCartMap(map)
}
export function dropCurrentOrderDraftCache() {
  const key = currentCartKey()
  if (!key) return
  const map = loadCartMap()
  if (map[key]) {
    delete map[key]
    persistCartMap(map)
  }
}

// ==================== 2. Staff Ordering ====================
// mode: 'order' 普通点单 | 'gift' 赠送点单（0.9.0 #5） | 'store' 存酒选品（0.9.0 #5 / v1.7.0 #5 支持 table/other 双域）
export function startOrdering(mode: 'order' | 'gift' | 'store' = 'order', opts?: { storeScope?: 'table' | 'other' }) {
  state._orderingReturn = {
    overlay: ui.overlay ? { name: ui.overlay.name, props: { ...(ui.overlay.props || {}) } } : null,
    subScreen: state.subScreen || null,
    tab: state.tab || 'tables',
  };
  const t = state.tables.find(x => x.id === state.activeTableId);
  if (t && t.status === 'claim') claimTableResponsibility(t.id);
  closeOverlay();
  state.orderingMode = mode || 'order';
  if (state.orderingMode === 'store') {
    state.storeWineScope = (opts && opts.storeScope === 'other') ? 'other' : 'table';
  } else {
    state.storeWineScope = 'table';
  }
  if (state.orderingMode === 'order') {
    const key = currentCartKey();
    const cached = key ? loadCartMap()[key] : null;
    state.orderDraft = Array.isArray(cached) ? cached.map(d => ({ ...d })) : [];
    if (state.orderDraft.length) {
      const cnt = state.orderDraft.reduce((s, d) => s + (Number(d.qty) || 1), 0);
      showToast(`已恢复上次未落单的 ${cnt} 份，请核对本桌已点`);
    }
  } else {
    state.orderDraft = [];
  }
  if (mode === 'gift' && live.on) L.refreshGiftQuota();
  state.subScreen = 'ordering';
}

export function toggleSoldOut(menuId) {
  if (live.on) return L.toggleSoldOut(menuId);
  const m = state.menu.find(x => x.id === menuId);
  if (!m) return;
  m.soldOut = !m.soldOut;
  showToast(m.soldOut ? `${m.name} 已沽清 · 客人端同步售罄` : `${m.name} 已恢复在售`);
}

export function quickAddDraft(menuId, spec?, hold?, qty = 1, skuId?, recipeOptionIds?, comboPicks?, comboSpecText?, promoterId?, promoterName?) {
  if (live.on) return L.quickAddDraft(menuId, spec, hold, qty, skuId, recipeOptionIds, comboPicks, comboSpecText, promoterId, promoterName);
  const m = state.menu.find(x => x.id === menuId);
  if (!m) return;
  const addQty = Math.max(1, Number(qty) || 1);
  const chosenSpec = spec || (m.specs && m.specs[0]) || '标准';
  const st = hold ? 'held' : 'served';
  const exist = state.orderDraft.find(d => d.menuId === m.id && d.spec === chosenSpec && d.state === st);
  if (exist) {
    exist.qty += addQty;
    return;
  }
  const extra = chosenSpec.includes('+¥20') ? 20 : chosenSpec.includes('+¥25') ? 25 : 0;
  state.orderDraft.push({
    uid: uid(), menuId: m.id, name: m.name, spec: chosenSpec, qty: addQty, price: m.price + extra,
    state: st, gifted: false, paidOnline: false, isBottle: !!m.isBottle, isGroupPkg: !!m.isGroupPkg, rushed: false
  });
}

// 0.7.0 #10 点单页卡片内联步进器减一（减掉该商品最后一条草稿）
export function decMenuDraft(menuId) {
  for (let i = state.orderDraft.length - 1; i >= 0; i--) {
    if (state.orderDraft[i].menuId === menuId) {
      if (state.orderDraft[i].qty > 1) state.orderDraft[i].qty -= 1;
      else state.orderDraft.splice(i, 1);
      return;
    }
  }
}

export const MAX_ORDER_QTY = 99999;
export const MAX_STORE_QTY = 99;

function totalStoreDraftBottles(excludeUid?: string): number {
  return (state.orderDraft || []).reduce((s, x) => {
    if (!x || (excludeUid && x.uid === excludeUid) || x._fromTake) return s;
    const ratio = x._isTableStore ? 1 : Math.max(1, Number(x._unitRatio) || 1);
    return s + Math.max(0, Number(x.qty) || 0) * ratio;
  }, 0);
}

// 0.7.0 #10 购物车抽屉里调整单条数量（v1.4.0 #8 放开至 99999，保留估清余量 remainQty 与存酒 99 支封顶约束）
export function changeDraftItemQty(draftUid, delta) {
  const idx = state.orderDraft.findIndex(d => d.uid === draftUid);
  if (idx === -1) return;
  const d = state.orderDraft[idx];
  const next = (Number(d.qty) || 1) + delta;
  if (next <= 0) {
    state.orderDraft.splice(idx, 1);
    return;
  }
  if (delta > 0 && state.orderingMode === 'store') {
    if (d._maxQty != null) {
      const cap = Math.max(1, Number(d._maxQty) || 1);
      if (next > cap) {
        showToast(d._fromTake ? '该瓶原瓶回存最多选 1 瓶' : `本桌该商品最多还可存 ${cap} 支`, true);
        return;
      }
    }
    if (!d._fromTake) {
      const ratio = d._isTableStore ? 1 : Math.max(1, Number(d._unitRatio) || 1);
      if (totalStoreDraftBottles(d.uid) + next * ratio > MAX_STORE_QTY) {
        showToast(`单次批量存酒最多 ${MAX_STORE_QTY} 支`, true);
        return;
      }
    }
  }
  if (delta > 0 && state.orderingMode !== 'store') {
    const m = (state.menu || []).find(x => x.id === d.menuId);
    if (m) {
      const sku = d._skuId && Array.isArray(m._skus) ? m._skus.find(s => Number(s.id) === Number(d._skuId)) : null;
      const skuRem = sku && sku.remainQty != null ? Number(sku.remainQty) : (m.remainQty != null ? Number(m.remainQty) : null);
      if (skuRem != null) {
        const sameSkuSum = (state.orderDraft || [])
          .filter(x => x.menuId === d.menuId && (!d._skuId || Number(x._skuId || 0) === Number(d._skuId)))
          .reduce((s, x) => s + (Number(x.qty) || 0), 0);
        if (sameSkuSum + delta > skuRem) {
          showToast(`「${d.name}」今日仅剩 ${skuRem} 份`, true);
          return;
        }
      }
    }
  }
  d.qty = Math.min(MAX_ORDER_QTY, next);
}

// 0.8.0 #10 & v1.4.0 #8 点单界面手动输入商品数量（0 表示移出购物车，上限 99999）
export function setMenuDraftQty(menuId, targetQty) {
  const n = Math.max(0, Math.min(MAX_ORDER_QTY, Math.floor(Number(targetQty) || 0)));
  if (n === 0) {
    state.orderDraft = state.orderDraft.filter(d => d.menuId !== menuId);
    return;
  }
  const idxs = [];
  state.orderDraft.forEach((d, idx) => { if (d.menuId === menuId) idxs.push(idx); });
  if (!idxs.length) {
    quickAddDraft(menuId, undefined, false, n);
    return;
  }
  // 将该商品数量直接汇总到最后一条（若存在多规格草稿，只调整最后一条使总数为 n 或归并）
  const firstItem = state.orderDraft[idxs[0]];
  let maxStoreCap = (state.orderingMode === 'store' && firstItem && firstItem._maxQty != null) ? Math.max(1, Number(firstItem._maxQty) || 1) : MAX_ORDER_QTY;
  if (state.orderingMode === 'store' && firstItem && !firstItem._fromTake) {
    const ratio = firstItem._isTableStore ? 1 : Math.max(1, Number(firstItem._unitRatio) || 1);
    const otherMenuBottles = (state.orderDraft || []).reduce((s, x) => {
      if (!x || x.menuId === menuId || x._fromTake) return s;
      const r = x._isTableStore ? 1 : Math.max(1, Number(x._unitRatio) || 1);
      return s + Math.max(0, Number(x.qty) || 0) * r;
    }, 0);
    const batchLeftQty = Math.max(0, Math.floor((MAX_STORE_QTY - otherMenuBottles) / ratio));
    maxStoreCap = Math.min(maxStoreCap, batchLeftQty);
  }
  const clampedN = Math.min(maxStoreCap, n);
  if (clampedN <= 0) {
    state.orderDraft = state.orderDraft.filter(d => d.menuId !== menuId);
    return;
  }
  const others = idxs.slice(0, -1).reduce((s, i) => s + (Number(state.orderDraft[i].qty) || 1), 0);
  if (clampedN <= others) {
    // 删掉多余旧条并保留首条设为 clampedN
    const keep = state.orderDraft[idxs[0]];
    keep.qty = clampedN;
    state.orderDraft = state.orderDraft.filter((d, i) => d.menuId !== menuId || i === idxs[0]);
  } else {
    state.orderDraft[idxs[idxs.length - 1]].qty = clampedN - others;
  }
}

// 0.8.0 #10 & v1.4.0 #8 购物车抽屉里直接设定某一条的数量（上限 99999；本桌存酒受 _maxQty 与单批 99 支封顶约束）
export function setDraftItemQty(draftUid, targetQty) {
  const idx = state.orderDraft.findIndex(d => d.uid === draftUid);
  if (idx === -1) return;
  const row = state.orderDraft[idx];
  let cap = (state.orderingMode === 'store' && row && row._maxQty != null) ? Math.max(1, Number(row._maxQty) || 1) : MAX_ORDER_QTY;
  if (state.orderingMode === 'store' && row && !row._fromTake) {
    const ratio = row._isTableStore ? 1 : Math.max(1, Number(row._unitRatio) || 1);
    const batchLeftQty = Math.max(0, Math.floor((MAX_STORE_QTY - totalStoreDraftBottles(row.uid)) / ratio));
    cap = Math.min(cap, batchLeftQty);
  }
  const n = Math.max(0, Math.min(cap, Math.floor(Number(targetQty) || 0)));
  if (n <= 0) state.orderDraft.splice(idx, 1);
  else state.orderDraft[idx].qty = n;
}

export function clearOrderDraft() {
  state.orderDraft = [];
  if (!state.orderingMode || state.orderingMode === 'order') dropCurrentOrderDraftCache();
}

export function openOrderSpecModal(menuId) {
  const m = state.menu.find(x => x.id === menuId);
  const skus = (m && Array.isArray(m._skus)) ? m._skus : [];
  const defSku = skus.find(s => s.isDefault && !s.soldOut) || skus.find(s => !s.soldOut) || skus[0];
  tmp.specSkuId = defSku && defSku.id ? Number(defSku.id) : 0;
  tmp.specChosen = (m && m.specs && m.specs[0]) || '标准';
  tmp.specHold = false;
  tmp.specQty = 1;
  openOverlay('OrderSpecModal', { menuId: m.id });
}

export function submitOrderDraft() {
  if (!state.orderDraft.length) {
    showToast('请先选择商品', true);
    return;
  }
  if (live.on) return L.submitOrderDraft(false);
  const t = state.tables.find(x => x.id === state.activeTableId);
  state.orderDraft.forEach(d => {
    const m = state.menu.find(x => x.id === d.menuId);
    if (m) m.sales = (m.sales || 0) + d.qty;
  });
  const sbOrd = activeSubBill(t);
  if (!sbOrd) return;
  sbOrd.items.unshift(...state.orderDraft);
  const cnt = state.orderDraft.reduce((s, d) => s + (Number(d.qty) || 1), 0);
  state.orderDraft = [];
  dropCurrentOrderDraftCache();
  state.subScreen = null;
  openTableDetail(t.id);
  showToast(`已落单 ${cnt} 份 · 吧台自动出票`);
}

// v1.7.0 #1.2：结账页「继续点单」提交追加商品并返回结账页
export function submitAppendBatchDraft() {
  if (!state.orderDraft.length) {
    showToast('请先选择商品', true);
    return;
  }
  if (live.on) return L.submitAppendBatchDraft();
  const ctx = state.orderingAppendBatch || {};
  const t = state.tables.find(x => x.id === (ctx.tid || state.activeTableId));
  const sbOrd = activeSubBill(t);
  if (!sbOrd) return;
  const added = state.orderDraft.map(d => ({
    ...d,
    _batchId: ctx.batchId || d._batchId || null,
  }));
  sbOrd.items.unshift(...added);
  if (ctx.hadTargetBatch && state.checkout.splitMode) {
    added.forEach(it => {
      if (!state.checkout.splitSelected.includes(it.uid)) state.checkout.splitSelected.push(it.uid);
    });
  }
  const cnt = state.orderDraft.reduce((s, d) => s + (Number(d.qty) || 1), 0);
  state.orderDraft = [];
  state.orderingAppendBatch = null;
  state.subScreen = 'checkout';
  showToast(`已追加 ${cnt} 份 · 应收已刷新`);
}

// 0.7.0 #17 & 0.9.6 #4 & 1.0.4 #6 点单界面「结账付款」：未选任何商品时明确提示先选择商品，绝不空跳结账页
export async function submitAndCheckout() {
  if (!state.orderDraft.length) {
    showToast('请先选择商品', true);
    return;
  }
  const tid = state.activeTableId;
  if (live.on) {
    if (!canCash()) {
      if (state.orderDraft.length) {
        const ok = await L.submitOrderDraft(false, true);
        if (!ok) return;
      }
      state.subScreen = null;
      openStaffQrPaySheet(tid);
      return;
    }
    return L.submitOrderDraft(true, true);
  }
  const t = state.tables.find(x => x.id === tid);
  if (!t) return;
  if (state.orderDraft.length) {
    const bNo = Date.now() % 10000;
    state.orderDraft.forEach(d => {
      const m = state.menu.find(x => x.id === d.menuId);
      if (m) m.sales = (m.sales || 0) + d.qty;
      d._batch = bNo;
      d._unpaidOrder = true;
      d._prepayPending = true;
    });
    const sbChk = activeSubBill(t);
    if (sbChk) sbChk.items.unshift(...state.orderDraft);
    state.orderDraft = [];
    dropCurrentOrderDraftCache();
  }
  if (!canCash()) {
    state.subScreen = null;
    openStaffQrPaySheet(tid);
    return;
  }
  startCheckout();
}

// 0.9.0 #5 赠送点单页提交
export function submitGiftDraft() {
  if (live.on) return L.submitGiftDraft();
  if (!state.orderDraft.length) return showToast('请先选择要赠送的酒水', true);
  const t = state.tables.find(x => x.id === state.activeTableId);
  if (!t) return;
  const totalVal = state.orderDraft.reduce((s, d) => s + (Number(d.price) || 0) * (Number(d.qty) || 1), 0);
  const left = Math.max(0, (state.shift.giftQuotaTotal || 0) - (state.shift.giftQuotaUsed || 0));
  if (state.role !== 'boss' && totalVal > left) {
    return showToast(`超出本班剩余赠额（剩余 ¥${left}）`, true);
  }
  const giftedItems = state.orderDraft.map(d => ({
    ...d,
    uid: uid(),
    gifted: true,
    _giftVal: (Number(d.price) || 0) * (Number(d.qty) || 1),
    price: 0,
    spec: `${d.spec || '标准'} · 赠送`,
  }));
  const sbGift = activeSubBill(t);
  if (sbGift) sbGift.items.unshift(...giftedItems);
  state.shift.giftQuotaUsed = (state.shift.giftQuotaUsed || 0) + totalVal;
  const cnt = state.orderDraft.reduce((s, d) => s + (Number(d.qty) || 1), 0);
  state.orderDraft = [];
  state.orderingMode = 'order';
  state.subScreen = null;
  state.tdTargetTab = 2;
  openTableDetail(t.id);
  showToast(`已赠送 ${cnt} 份`);
}

// 0.9.0 #5 & v1.7.0 #5 存酒选品页提交：本桌可存模式带 fromOrder=true 与 maxQty/specText/取酒原瓶回存；其他存酒模式带 fromOrder=false
export function submitStoreDraft() {
  if (!state.orderDraft.length) return showToast('请先选择要存的酒水', true);
  const tid = state.activeTableId;
  const isTableScope = state.storeWineScope !== 'other';
  const presetWines = state.orderDraft.map(d => {
    if (d._fromTake && Number(d._lockerId) > 0) {
      return {
        productId: d._pid || undefined,
        name: d.name,
        qty: 1,
        maxQty: 1,
        fromOrder: false,
        fromTake: true,
        lockerId: Number(d._lockerId),
        remain: d._remain != null ? Number(d._remain) : 100,
        origSlot: d._origSlot || undefined,
        storagePolicy: d._storagePolicy != null ? Number(d._storagePolicy) : undefined,
      };
    }
    const ratio = isTableScope ? 1 : Math.max(1, Number(d._unitRatio) || 1);
    const maxCap = d._maxQty != null ? Math.min(99, Math.max(1, Number(d._maxQty) || 1)) : 99;
    return {
      productId: d._pid || undefined,
      name: d.name,
      specText: d._specText || undefined,
      qty: Math.min(maxCap, Math.max(1, Number(d.qty) || 1) * ratio),
      maxQty: isTableScope && d._maxQty != null ? maxCap : undefined,
      fromOrder: isTableScope && !!d._isTableStore,
      storagePolicy: d._storagePolicy != null ? Number(d._storagePolicy) : undefined,
    };
  });
  state.orderDraft = [];
  state.orderingMode = 'order';
  state.storeWineScope = 'table';
  state.subScreen = null;
  quickBottleCheckInFromTable(tid, presetWines);
}
