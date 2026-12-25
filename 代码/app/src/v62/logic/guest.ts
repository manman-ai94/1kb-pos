// @ts-nocheck
// 6.2 客人端小程序的逻辑：照 Gemini 原型（界面稿/6.2-终极重画/1kb_pos_redesign_studio.html，"7. Guest Mini-Program"那一段）原样搬的。
// 函数名、函数体跟原型一样；改的只有搬运规矩里列的那几样：renderApp() 去掉、window._xxx 换成 tmp.xxx、
// 拼 HTML 再 renderOverlay 的那一段换成 openOverlay('弹层名', 参数)，HTML 搬进 overlays/ 里同名的 .vue。
import * as L from '../live'
import { live } from '../live'
import { state, tmp, uid, fmt, showToast, openOverlay, closeOverlay, adjustRevenue } from '../core'

// ==================== 7. Guest Mini-Program ====================
export function guestCartTotals() {
  const entries = Object.values(state.guestCart).filter(e => e.qty > 0);
  const cnt = entries.reduce((s, e) => s + e.qty, 0);
  const sum = entries.reduce((s, e) => {
    const m = state.menu.find(x => x.id === e.menuId);
    return s + ((m ? m.price : 0) + (e.extra || 0)) * e.qty;
  }, 0);
  return { entries, cnt, sum };
}

export function guestMenuQty(menuId) {
  return Object.values(state.guestCart).filter(e => e.menuId === menuId).reduce((s, e) => s + e.qty, 0);
}

// 弹层 overlays/GuestDrinkDetail.vue。原型里 window._gSpec、window._redrawGSpec（自己重画自己）换成 tmp.gSpec，改了页面自己变
export function openGuestDrinkDetailModal(menuId) {
  const m = state.menu.find(x => x.id === menuId);
  if (!m) return;
  tmp.gSpec = m.specs[0] || '标准';
  openOverlay('GuestDrinkDetail', { menuId });
}

// chosenSpec 可以不传（原型里就是 guestAddCart('m1') 这么调的）；这个问号只是给类型检查看的
export function guestAddCart(menuId, chosenSpec?, chosenRecipeIds?, chosenRecipeExtra?, chosenComboPicks?, chosenComboLabel?) {
  const m = state.menu.find(x => x.id === menuId);
  if (!m) return false;
  if (live.on && m.isCombo) {
    if (m.soldOut || m.comboAvailable === false) {
      showToast(m.comboUnavailableReason || '该套餐暂不可售', true);
      return false;
    }
    if (!chosenComboPicks && m.comboDefaultSoldOut) {
      openGuestDrinkDetailModal(menuId);
      return false;
    }
    const cPicks = Array.isArray(chosenComboPicks) && chosenComboPicks.length ? chosenComboPicks : undefined;
    const defSwapKey = (m._comboGroups || [])
      .filter(g => Number(g.groupType) === 2 || Number(g.groupType) === 3)
      .slice()
      .sort((a, b) => Number(a.id) - Number(b.id))
      .map(g => {
        const isPick = Number(g.groupType) === 3;
        const defIts = (g.items || []).filter(x => isPick ? (x.isDefault && Number(x.qty || 0) > 0) : Number(x.qty || 0) > 0);
        return Number(g.id) + '=' + defIts.sort((a, b) => Number(a.skuId) - Number(b.skuId)).map(x => `${Number(x.skuId)}:${Number(x.qty)}`).join(',');
      })
      .join(';');
    const pickedKey = cPicks
      ? [...cPicks]
          .sort((a, b) => a.groupId - b.groupId)
          .map(g => g.groupId + '=' + (g.items || []).filter(x => x.qty > 0).sort((a, b) => a.skuId - b.skuId).map(x => `${x.skuId}:${x.qty}`).join(','))
          .join(';')
      : '';
    const cKey = (!pickedKey || (defSwapKey && pickedKey === defSwapKey)) ? 'def' : pickedKey;
    const key = menuId + '__combo:' + cKey;
    let displaySpec = chosenComboLabel || '';
    if (!displaySpec) {
      const parts = [];
      (m._comboGroups || []).forEach(g => {
        const isPick = Number(g.groupType) === 3;
        (g.items || []).forEach(it => {
          if (isPick ? (it.isDefault && Number(it.qty || 0) > 0) : Number(it.qty || 0) > 0) {
            const sk = it.skuName && it.skuName !== '份' ? `(${it.skuName})` : '';
            parts.push(`${it.productName}${sk}×${it.qty}`);
          }
        });
      });
      displaySpec = parts.length > 4 ? parts.slice(0, 4).join(' + ') + ' 等' : (parts.join(' + ') || '标准套餐');
    }
    if (!state.guestCart[key]) {
      state.guestCart[key] = { menuId, spec: displaySpec, displaySpec, extra: 0, qty: 0, comboPicks: cPicks };
    }
    state.guestCart[key].qty += 1;
    return true;
  }
  let recipeIds = chosenRecipeIds;
  let recipeExtra = Number(chosenRecipeExtra || 0);
  let recipeLabel = '';
  if (live.on && Array.isArray(m._recipes) && m._recipes.length) {
    if (recipeIds === undefined) {
      const missingReq = m._recipes.some(g => g.required && !(g.options || []).some(o => o.isDefault));
      if (missingReq) {
        openGuestDrinkDetailModal(menuId);
        return false;
      }
      recipeIds = [];
      let extraFen = 0;
      const names = [];
      m._recipes.forEach(g => {
        const defs = (g.options || []).filter(o => o.isDefault);
        const list = g.multiSelect ? defs : (defs.length ? [defs[0]] : []);
        list.forEach(o => {
          recipeIds.push(Number(o.id));
          extraFen += Number(o.extraPrice || 0);
          names.push(o.name);
        });
      });
      recipeExtra = Math.round(extraFen) / 100;
      recipeLabel = names.join('/');
    } else {
      const names = [];
      const pickedSet = new Set((recipeIds || []).map(x => Number(x)));
      m._recipes.forEach(g => {
        (g.options || []).forEach(o => {
          if (pickedSet.has(Number(o.id))) names.push(o.name);
        });
      });
      recipeLabel = names.join('/');
    }
  }
  const spec = chosenSpec || m.specs[0] || '标准';
  const specExtra = (/\+¥(\d+(\.\d+)?)/.exec(spec) ? Number(/\+¥(\d+(\.\d+)?)/.exec(spec)[1]) : 0);
  const extra = Math.round((specExtra + recipeExtra) * 100) / 100;
  const rKey = Array.isArray(recipeIds) && recipeIds.length ? [...recipeIds].sort((a, b) => a - b).join(',') : '';
  const key = rKey ? (menuId + '__' + spec + '__r:' + rKey) : (menuId + '__' + spec);
  const displaySpec = recipeLabel ? (spec && spec !== '标准' ? `${spec} · ${recipeLabel}` : recipeLabel) : spec;
  if (!state.guestCart[key]) {
    state.guestCart[key] = { menuId, spec, displaySpec, extra, qty: 0, recipeOptionIds: Array.isArray(recipeIds) ? recipeIds : undefined };
  }
  state.guestCart[key].qty += 1;
  return true;
}

export function guestSubCartDefault(menuId) {
  const keys = Object.keys(state.guestCart).filter(k => state.guestCart[k].menuId === menuId && state.guestCart[k].qty > 0);
  if (!keys.length) return;
  const lastKey = keys[keys.length - 1];
  state.guestCart[lastKey].qty -= 1;
  if (state.guestCart[lastKey].qty <= 0) delete state.guestCart[lastKey];
}

// 付完弹出的"今夜微醺纪念票"：弹层 overlays/GuestPayTicket.vue
export function guestPayCart() {
  if (live.on) return L.guestPayCart();
  const { entries, sum } = guestCartTotals();
  if (!entries.length) return;
  const t = state.tables.find(x => x.id === state.guestTableId);
  let firstUid = null, names = [];
  const wasEmpty = t.status === 'empty';

  if (wasEmpty) {
    t.status = 'claim'; t.guests = 2; t.openedAt = '23:19'; t.staff = '';
    t.subBills = [{ label: '主单', partialPaid: 0, partialLogs: [], items: [] }];
  }
  entries.forEach(e => {
    const m = state.menu.find(x => x.id === e.menuId);
    const unitPrice = m.price + (e.extra || 0);
    m.sales = (m.sales || 0) + e.qty;
    names.push(`${m.name}(${e.spec})×${e.qty}`);
    const u = uid();
    if (!firstUid) firstUid = u;
    t.subBills[0].items.unshift({ uid: u, name: m.name, spec: `${e.spec} · 客人扫码`, qty: e.qty, price: unitPrice, state: 'served', gifted: false, paidOnline: true, isBottle: !!m.isBottle, isGroupPkg: false, rushed: false });
    state.lastGuestDrinkId = m.id;
  });

  adjustRevenue('wx', sum, 1);

  if (wasEmpty) {
    state.liveEvents.unshift({ id: uid(), kind: 'qr_empty', table: t.id, itemUid: firstUid, title: `${t.id} 空台扫码新单 ${fmt(sum)}`, sub: `${names.join('、')} · 吧台已出单，请认领本桌`, cta: '认领本桌' });
  } else {
    const comm = Math.round(sum * 0.08);
    state.commissions.unshift({ item: `${names[0]} (扫码归属)`, table: t.id, staff: t.staff || state.currentStaff, time: '刚刚', rule: '8% · 已入账', earn: comm });
    state.liveEvents.unshift({ id: uid(), kind: 'qr_known', table: t.id, itemUid: firstUid, title: `${t.id} 扫码加单 ${fmt(sum)} · 吧台已出单`, sub: `${names.join('、')} · 提成 +${fmt(comm)} 归 ${t.staff}`, cta: '查看' });
  }
  state.guestCart = {};

  openOverlay('GuestPayTicket', { tableId: t.id, names, sum });
}

// 弹层 overlays/GuestTableBill.vue（原型在这里算的 all、paidSum、unpaidSum 搬进了弹层的 computed）
export function openGuestTableBillModal() {
  if (live.on) return L.openGuestTableBillModal();
  openOverlay('GuestTableBill');
}

// 弹层 overlays/GuestLocker.vue（原型在这里找的那一格 A01 搬进了弹层的 computed）
export function openGuestLockerModal() {
  openOverlay('GuestLocker');
}

export function guestRequestBottlePickup(slot) {
  if (live.on) return L.guestRequestBottlePickup(slot);
  const l = state.lockers.find(x => x.slot === slot);
  state.guestPickupRequested = true;
  state.liveEvents.unshift({ id: uid(), kind: 'runner', table: state.guestTableId, lockerSlot: slot, title: `${state.guestTableId} 申请取存酒 · ${slot} ${l.wine}`, sub: `${l.guest}（${l.remain >= 10 ? '整瓶 1 支' : '余瓶 0.' + Math.max(1, Math.min(9, Math.round(l.remain))) + ' 支'}）`, cta: '我来取' });
  closeOverlay(); showToast('已通知服务员前往酒柜取酒');
}

// 弹层 overlays/GuestCall.vue
export function openGuestCallModal() {
  openOverlay('GuestCall');
}

export function guestSendCall(txt) {
  if (live.on) return L.guestSendCall(txt);
  state.liveEvents.unshift({ id: uid(), kind: 'runner', table: state.guestTableId, title: `${state.guestTableId} 呼叫服务 · ${txt}`, sub: '客人端实时呼叫', cta: '我来送' });
  closeOverlay(); showToast(`已通知服务员：${txt}`);
}

// 弹层 overlays/FlavorRadar.vue（原型里点一下选项就重新调一遍自己来重画；这里改 state 页面自己变，匹配哪一杯在弹层的 computed 里算）
export function openFlavorRadarModal() {
  openOverlay('FlavorRadar');
}

// 弹层 overlays/CrossTableGift.vue
export function openCrossTableGiftModal() {
  const neighbors = state.tables.filter(t => (t.status === 'occupied' || t.status === 'precheck') && t.id !== state.guestTableId);
  const giftMenu = state.menu.filter(m => !m.isGroupPkg && !m.isCombo && !m.isBottle && !m.soldOut && m.cat !== '小食'
    && !(live.on && Array.isArray(m._recipes) && m._recipes.some(g => g.required && !(g.options || []).some(o => o.isDefault))));
  const f = state.crossGiftForm;

  if (!neighbors.length) { showToast('当前场内暂无其他在座邻桌', true); return; }
  if (!f.targetTable || !neighbors.some(n => n.id === f.targetTable)) f.targetTable = neighbors[0].id;
  if (!giftMenu.some(m => m.id === f.drinkId)) f.drinkId = giftMenu[0]?.id || 'm1';
  const chosenDrink = giftMenu.find(m => m.id === f.drinkId) || giftMenu[0];
  // 原型里没有能送的酒款时（特调全沽清），拼 HTML 那一步读 chosenDrink.price 会出错，弹层打不开；这里照这个结果直接不开
  if (!chosenDrink) return;

  openOverlay('CrossTableGift');
}

// 付完弹出的"跨桌赠酒已出单"：弹层 overlays/CrossGiftSuccess.vue
export function commitCrossTableGift() {
  if (live.on) return L.commitCrossTableGift();
  const f = state.crossGiftForm;
  const target = state.tables.find(t => t.id === f.targetTable);
  const senderTable = state.tables.find(t => t.id === state.guestTableId);
  const drink = state.menu.find(m => m.id === f.drinkId);
  if (!target || !drink) return;

  const fromLabel = f.anonymous ? '神秘邻桌' : `${state.guestTableId} 桌`;
  const hasSenderStaff = !!(senderTable && senderTable.staff);
  const senderStaff = hasSenderStaff ? senderTable.staff : '';
  const giftUid = uid();
  const earn = Math.round(drink.price * 0.08);

  drink.sales = (drink.sales || 0) + 1;
  adjustRevenue('wx', drink.price, 1);
  state.orders.unshift({
    id: uid(), table: `${state.guestTableId}→${target.id}`, time: '刚刚', total: drink.price,
    pay: '微信 · 跨桌赠酒', channel: 'wx', staff: senderStaff || '待配送归属', tag: '', reversed: false,
    lines: [{ name: `${drink.name}（赠 ${target.id}）`, qty: 1, price: drink.price }]
  });

  if (hasSenderStaff) {
    state.commissions.unshift({ item: `${drink.name} (跨桌赠 ${target.id})`, table: state.guestTableId, staff: senderStaff, time: '刚刚', rule: '8% · 赠酒实收', earn });
  }

  if (!target.subBills.length) target.subBills.push({ label: '主单', partialPaid: 0, partialLogs: [], items: [] });
  target.subBills[0].items.unshift({
    uid: giftUid, name: drink.name, spec: `来自 ${fromLabel}：“${f.message || '今晚开心'}”`,
    qty: 1, price: 0, state: 'served', gifted: true, paidOnline: false, isBottle: false, isGroupPkg: false, rushed: false,
    isCrossGift: true, giftPaidAmt: drink.price, giftFromTable: state.guestTableId, giftSenderStaff: senderStaff
  });

  state.liveEvents.unshift({
    id: uid(), kind: 'runner', table: target.id, itemUid: giftUid, hasSenderStaff, crossGiftEarn: earn,
    title: `跨桌赠酒 · ${fromLabel} → ${target.id}`,
    sub: `${drink.name} ×1（已付 ${fmt(drink.price)} · 附言：${f.message}）`,
    cta: '我来送'
  });

  openOverlay('CrossGiftSuccess', { targetId: target.id, drinkName: drink.name, drinkPrice: drink.price, fromLabel, message: f.message });
}
