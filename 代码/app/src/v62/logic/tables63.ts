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
import { state, tmp, uid, fmt, showToast, openOverlay, closeOverlay, adjustRevenue, tableTotalSpend, tableUnpaidSpend } from '../core'
import { me } from '@/utils/session'

/** 1.1.0 P3 + Helium P1：该待收款条目是否因后端脱敏或 hideOrderAmount 处于订单金额不可见态（禁止盲确认入箱） */
export function isCashConfirmBlocked(row: any): boolean {
  if (!live.on) return false
  const ext = me.perms && !me.perms.owner ? (me.perms as any).extPerms : null
  if (ext && ext.hideOrderAmount) return true
  if (!row) return false
  if (row._amountMasked) return true
  const oid = Number(row.orderId || 0)
  const cardId = row.sub ? `${row.tid}-拼${row.sub}` : String(row.tid || '')
  const tables = Array.isArray(state.tables) ? state.tables : []
  for (let i = 0; i < tables.length; i++) {
    const t: any = tables[i]
    if (!t) continue
    if (oid > 0) {
      if (Number(t._orderId || 0) === oid && t._amountMasked) return true
      const subs = Array.isArray(t.subBills) ? t.subBills : []
      for (let j = 0; j < subs.length; j++) {
        if (subs[j] && Number(subs[j]._orderId || 0) === oid && (t._amountMasked || subs[j]._amountMasked)) return true
      }
    }
    if (cardId && String(t.id) === cardId && t._amountMasked) return true
  }
  return false
}

/** 1.1.0 P3 + Helium P1：桌台大厅待收款横滑条是否处于金额隐私遮罩（额外叠加门店 showTableAmount 与职位 hideTableCardAmount） */
export function isCashRowMasked(row: any): boolean {
  if (!live.on) return false
  if ((me as any).showTableAmount === false) return true
  const ext = me.perms && !me.perms.owner ? (me.perms as any).extPerms : null
  if (ext && ext.hideTableCardAmount) return true
  return isCashConfirmBlocked(row)
}

// 真数据下调 live.ts 里的同名函数；live.ts 还没接上这一个时不报错、也不假做，只提示一句
function viaLive(name, ...args) {
  const fn = (L as any)[name];
  if (typeof fn === 'function') return fn(...args);
  showToast('这个功能后端还在接，暂时用不了', true);
}

// ==================== 1. Tables View 6.3 (Frameless HUD + 5-Hue High-Contrast Sculpted 3-Col Grid) ====================
// 2026-12-13 老板实测拍板：两排正交二级联动筛选（两排各自带「全部」）：
// - 第一排（管区域）：点任意区域（含「全部」）切换区域，同时把第二排状态自动归到「全部」防切出空白屏
// - 第二排（管状态）：点「全部」或任意状态只在当前区域下筛选，第一排当前选中区域保持高亮不动；再点已选中的状态胶囊同样回到「全部」
export function selectTableStatus(st) {
  if (st === 'all') {
    state.statusFilter = 'all';
    return;
  }
  state.statusFilter = state.statusFilter === st ? 'all' : st;
}

export function selectTableArea(area) {
  state.areaFilter = area;
}

// 开台时长短写：真数据按后端开台时间戳实时算，离线演示版按 23:18 基准算（Outfit 等宽数字极紧凑，零碰撞）
export function formatOpenDuration(t, nowMs) {
  let diffMin = -1;
  if (t && t._openedAtMs > 0) {
    diffMin = Math.max(0, Math.floor(((nowMs || Date.now()) - t._openedAtMs) / 60000));
  } else if (t && typeof t.openedAt === 'string' && /^\d{1,2}:\d{2}$/.test(t.openedAt)) {
    const [hh, mm] = t.openedAt.split(':').map(Number);
    const refMin = 23 * 60 + 18;
    const openMin = hh * 60 + mm;
    diffMin = refMin >= openMin ? refMin - openMin : (24 * 60 - openMin + refMin);
  }
  if (diffMin < 0) return '';
  if (diffMin < 1) return '刚开';
  if (diffMin < 60) return `${diffMin}分`;
  if (diffMin < 1440) {
    const h = Math.floor(diffMin / 60);
    const m = diffMin % 60;
    return m ? `${h}h${String(m).padStart(2, '0')}m` : `${h}h`;
  }
  const d = Math.floor(diffMin / 1440);
  const h = Math.floor((diffMin % 1440) / 60);
  return h ? `${d}天${h}h` : `${d}天`;
}

// 桌台卡客情短称（有录称呼/尾号时才显，如「林先生」「尾号 8842」，无则留空）
export function tableCustomerLabel(t) {
  if (!t) return '';
  if (t._cname && String(t._cname).trim()) return String(t._cname).trim();
  const hint = String(t.vipHint || '').trim();
  if (hint && !/^(预订|已签单|已结清)/.test(hint)) {
    const first = hint.split(' · ')[0].trim();
    if (first) return first;
  }
  if (t._tail && String(t._tail).trim()) return '尾号 ' + String(t._tail).trim();
  return '';
}

// 桌台赠送原价合计（元，排除开台例送与取存酒行，帮老板一眼揪出哪桌赠酒多）
export function tableGiftAmount(t) {
  const items = ((t && t.subBills) || []).flatMap(sb => sb.items || []);
  let sum = 0;
  items.forEach(i => {
    if (!i || !i.gifted || i.openGift || i._wine || i.isCrossGift) return;
    if (i._giftVal != null) sum += Number(i._giftVal) || 0;
    else sum += (Number(i.price) || 0) * (Number(i.qty) || 1);
  });
  return Math.round(sum * 100) / 100;
}

// 桌台本场会员充值额（元；后端 open-list 补齐 topupAmount 后自动真数亮起）
export function tableTopupAmount(t) {
  return Number((t && t.topupAmount) || 0);
}

// 小格子紧凑金额写法（如 ¥280、¥2000、¥1.5w），确保 91px 宽永不截断
export function compactYuan(v) {
  const n = Math.round(Number(v) || 0);
  if (n >= 10000) {
    const w = n / 10000;
    return '¥' + (Number.isInteger(w) ? w : w.toFixed(1).replace(/\.0$/, '')) + 'w';
  }
  return '¥' + n;
}

// 桌台赠送的物品简称（不写赠送金额，直接显示赠送的东西，如「赠 桂花尼格」「赠 精酿试饮」；排除开台例送与取存酒）
export function tableGiftItemsText(t) {
  const items = ((t && t.subBills) || []).flatMap(sb => sb.items || []);
  const names = [];
  items.forEach(i => {
    if (!i || !i.gifted || i.openGift || i._wine || i.isCrossGift) return;
    const raw = String(i.name || '').trim();
    if (!raw) return;
    if (!names.includes(raw)) names.push(raw);
  });
  if (!names.length) return '';
  const first = names[0].length > 5 ? names[0].slice(0, 5) : names[0];
  return names.length > 1 ? `赠 ${first}等${names.length}样` : `赠 ${first}`;
}

// 桌台卡精简行为标签（去掉「待取酒」红点杂音，颜色统一由卡片内部拉丝铂金银承接；仅保留实用桌态：收现/呼叫/送赠/待认领/取酒/团购/挂起）
export function tableBehaviorTags(t, liveEvents) {
  if (!t || t.status === 'empty' || t.status === 'reserved' || t.status === 'pending_clear') return [];
  const tags = [];
  if (t.cashCall) tags.push('收现');
  const evs = (liveEvents || []).filter(e => e && e.table === t.id);
  if (evs.some(e => e._kind === 'call' || (!e._kind && e.kind === 'runner' && /呼叫/.test(e.title || '')))) {
    tags.push('呼叫');
  }
  if (evs.some(e => e._kind === 'gift' || (!e._kind && e.kind === 'runner' && /赠酒/.test(e.title || '')))) {
    tags.push('送赠');
  }
  if (t.status === 'claim' || evs.some(e => e._kind === 'qr_empty' || e.kind === 'qr_empty')) {
    tags.push('待认领');
  }
  const items = ((t.subBills) || []).flatMap(sb => sb.items || []);
  if (items.some(i => i._wine || (i.name && String(i.name).startsWith('取存酒')))) {
    tags.push('取酒');
  }
  if (items.some(i => i.isGroupPkg)) {
    tags.push('团购');
  }
  if (items.some(i => i.state === 'held')) {
    tags.push('挂起');
  }
  return tags.slice(0, 2);
}

// 方向 ③ 极简 3 列卡片的「单行精要提示」：每张卡最多呈现 1 条最有价值的信息，绝不堆叠拥挤
export function tableMatteCue(t, opts) {
  const { showUnpaidGap, unpaid, customer, topupAmt, giftText, tags } = opts || {};
  const shortTopup = (v) => {
    const n = Math.round(Number(v) || 0);
    if (n >= 10000) {
      const w = n / 10000;
      return (Number.isInteger(w) ? w : w.toFixed(1).replace(/\.0$/, '')) + '万';
    }
    if (n >= 1000 && n % 1000 === 0) return (n / 1000) + '千';
    return '¥' + n;
  };
  if (showUnpaidGap) {
    const extra = tags && tags.length ? ' · ' + tags[0] : '';
    return `欠${compactYuan(unpaid)}${extra}`;
  }
  if (customer && topupAmt > 0) return `${customer} · 充${shortTopup(topupAmt)}`;
  if (customer && tags && tags.length) return `${customer} · ${tags[0]}`;
  if (giftText) return giftText;
  if (topupAmt > 0) return `充${shortTopup(topupAmt)}`;
  if (customer) return customer;
  if (tags && tags.length) return tags.join(' · ');
  return '';
}

// 桌号旁的存酒 / 取酒小标识（取 = 本桌已出库饮用存酒或申请取酒；存 = 本桌客人有存酒）
export function tableWineFlags(t, lockers, liveEvents) {
  if (!t || t.status === 'empty' || t.status === 'reserved' || t.status === 'pending_clear') {
    return { hasTake: false, hasStore: false };
  }
  const items = ((t.subBills) || []).flatMap(sb => sb.items || []);
  const ls = lockers || [];
  const evs = (liveEvents || []).filter(e => e && e.table === t.id);
  const hasTake =
    items.some(i => i && (i._wine || (i.name && String(i.name).startsWith('取存酒')))) ||
    ls.some(l => l && l.occupied && l.inUseTable === t.id) ||
    evs.some(e => e._kind === 'wine' || !!e.lockerSlot || /取存酒/.test(e.title || ''));
  const tail = t._tail ? String(t._tail).trim() : '';
  const cname = t._cname ? String(t._cname).trim() : '';
  const hasStore =
    !!t._hasStoredWine ||
    ls.some(l => l && l.occupied && !l.inUseTable && (
      (tail && l.tail && String(l.tail) === tail) ||
      (cname && l.guest && String(l.guest) === cname)
    ));
  return { hasTake, hasStore };
}

// 兼容旧单标引用
export function tableLiveBadge(t, liveEvents) {
  const list = tableBehaviorTags(t, liveEvents);
  return list.length ? { label: list[0], urgent: false, cls: '' } : null;
}

// 团购台识别：桌上含团购套餐（美团/抖音套餐）时返回详情，供桌台 6 态分类与卡片角标共用
export function tableGrouponMeta(t) {
  const items = ((t && t.subBills) || []).flatMap(sb => sb.items || []);
  const groups = items.filter(i => i.isGroupPkg);
  if (!groups.length) return { hasGroup: false, unverified: false, hasExtraSpend: false, hasExtraPaid: false, hasExtraUnpaid: false };
  const unverified = groups.some(i => !i.paidOnline);
  const extraItems = items.filter(i => !i.isGroupPkg && !i.gifted && (Number(i.price) || 0) > 0);
  const hasExtraSpend = extraItems.length > 0;
  const hasExtraPaid = extraItems.some(i => i.paidOnline);
  const hasExtraUnpaid = extraItems.some(i => !i.paidOnline);
  return { hasGroup: true, unverified, hasExtraSpend, hasExtraPaid, hasExtraUnpaid };
}

// Automatic 6-State Table Classifier (Zero pending_clear step: settle directly frees table to 空台!):
// 1. empty    = 空台 (暗灰)
// 2. reserved = 预订 (暮光紫)
// 3. opened   = 开台 (琥珀金: 已开台未点酒 spend===0)
// 4. groupon  = 团购 (烟熏玫粉: 纯团购台，桌上只有团购套餐无额外付费消费)
// 5. paid     = 消费 (绯烟红: 已付消费中；含「团购台有额外已付消费」也变红，台号旁挂「团」标)
// 6. postpay  = 后结 (冰川蓝: 存在未付尾款；团购台加点未付或呼叫收现时留在此处防漏收，台号旁挂「团」标)
// 0.8.0 #14 已结清未清台（pending_clear）保持消费红卡外观，绝不伪装成空台，点入可继续点单或手动清台
export function getTableVisualState(t) {
  if (t.status === 'empty') return 'empty';
  if (t.status === 'sharing') return 'sharing';
  if (t.status === 'pending_clear') return 'paid';
  if (t.status === 'reserved') return 'reserved';
  const spend = tableTotalSpend(t);
  const unpaid = tableUnpaidSpend(t);
  if (spend === 0) return 'opened';
  const g = tableGrouponMeta(t);
  if (g.hasGroup) {
    if ((t.cashCall && unpaid > 0) || g.hasExtraUnpaid) return 'postpay';
    if (g.hasExtraPaid) return 'paid';
    return 'groupon';
  }
  if (unpaid === 0) return 'paid';
  return 'postpay';
}

// 母本 renderTablesView()、openPendingCashSheet() 里各算了一遍的那张名单：呼了吧台、还没收到现金的桌
export function cashCallTables() {
  return state.tables.filter(t => t.cashCall && ['precheck', 'occupied'].includes(t.status) && tableUnpaidSpend(t) > 0);
}

// 待收款面板和桌台页顶部横滑条上的每一行：
// 1.0.11 #19 合并「呼叫吧台待收现金（KIND_CASH）」与「有权限直接下单的先结待收款（prepayPending）订单」
export function cashCallRows() {
  if (live.on) {
    const rows: any[] = (state.cashCalls || []).map((c: any) => ({
      key: c.key,
      isPrepay: false,
      orderId: c.orderId,
      tid: c.tid,
      sub: c.sub || 0,
      name: c.tid + ' 桌' + (c.sub ? ' · 搭台 #' + c.sub : ''),
      staff: c.by,
      guests: c.guests,
      openedAt: c.openedAt,
      calledAt: c.calledAt || '',
      amount: c.amount,
      _amountMasked: !!c._amountMasked,
    }));
    const seenOrders = new Set(rows.map((r) => Number(r.orderId || 0)).filter((n) => n > 0));
    ;(state.tables || []).forEach((t: any) => {
      if (!t || !Array.isArray(t.subBills) || ['empty', 'reserved', 'pending_clear', 'sharing'].includes(t.status)) return;
      t.subBills.forEach((sb: any, sbIdx: number) => {
        const oid = Number((sb && sb._orderId) || 0);
        if (!oid || seenOrders.has(oid)) return;
        const prepItems = (sb.items || []).filter((i: any) => i && i._prepayPending && !i.voided && !i.paidOnline && !i.gifted);
        if (!prepItems.length) return;
        const isMasked = !!(t._amountMasked || (sb && sb._amountMasked));
        let amt = 0;
        if (isMasked) {
          // 1.1.0 Helium P1-2：金额脱敏下 unpaid 为 0，改凭 _hasUnpaid 判断，防先结待收款卡被 amt<=0 误吞
          if (t._hasUnpaid === false) return;
        } else {
          // 1.0.13 #1 & Helium F9：按批混合聚合——有后端 _batchUnpaidAmt 的批次按 batchId 去重累加，缺失该字段的批次按行折后兜底一并计入
          const batchUnpaidByBid: Record<string, number> = {};
          let fallbackLinesSum = 0;
          prepItems.forEach((i: any) => {
            const bk = String(i._batchId || i._batch || i.uid);
            if (i._batchUnpaidAmt != null) {
              if (!(bk in batchUnpaidByBid)) {
                batchUnpaidByBid[bk] = Math.max(0, Number(i._batchUnpaidAmt) || 0);
              }
            } else if (!(bk in batchUnpaidByBid)) {
              fallbackLinesSum += Math.max(0, (Number(i.price) || 0) * Math.max(1, Number(i.qty) || 1) - (Number(i._promoOff) || 0) / 100 - (Number(i._memberPriceOff) || 0) / 100);
            }
          });
          amt = Math.round((Object.values(batchUnpaidByBid).reduce((s, v) => s + v, 0) + fallbackLinesSum) * 100) / 100;
          if (t._unpaid != null && Number(t._unpaid) >= 0 && Number(t._unpaid) < amt) {
            amt = Math.round(Number(t._unpaid) * 100) / 100;
          }
          if (amt <= 0) return;
        }
        seenOrders.add(oid);
        rows.push({
          key: 'pp_' + oid,
          isPrepay: true,
          orderId: oid,
          tid: t.id,
          sub: sbIdx > 0 ? sbIdx : 0,
          name: t.id + ' 桌' + (sbIdx > 0 ? ' · 搭台 #' + sbIdx : ''),
          staff: t.staff || '值班',
          guests: t.guests || 2,
          openedAt: t.openedAt || '',
          calledAt: '待收款',
          amount: amt,
          _amountMasked: isMasked,
        });
      });
    });
    return rows;
  }
  return cashCallTables().map(t => ({ key: t.id, isPrepay: false, tid: t.id, sub: 0, name: t.id + ' 桌', staff: t.staff, guests: t.guests, openedAt: t.openedAt, calledAt: '', amount: tableUnpaidSpend(t) }));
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
// 1.0.1 PM-Bug#2 + Helium P1-#4/P2-#8：拼台子单路由到「桌号-拼N」卡片，并在 openTableDetail 后记录精确来源返回栈
export function openCashBill(row, backCtx?) {
  let targetTid = row.tid;
  if (live.on && row && row.sub > 0) {
    const subCardId = `${row.tid}-拼${row.sub}`;
    if ((state.tables || []).some((x: any) => x && x.id === subCardId)) targetTid = subCardId;
  }
  // 1.0.14-rc2 L3 P1-1 & 1.1.0 Helium P2：吧台直点单不在 state.tables 物理桌内，由 startQuickCheckout 校验通过后统一 closeOverlay()，防拦截误关抽屉
  if (live.on && row && row.orderId && !(state.tables || []).some((x: any) => x && x.id === targetTid)) {
    L.startQuickCheckout(Number(row.orderId), false);
    return;
  }
  openTableDetail(targetTid);
  tmp.returnToPendingCash = {
    tid: targetTid,
    only: backCtx && backCtx.only != null ? backCtx.only : null,
    initKey: row && row.key != null ? row.key : null,
  };
  if (live.on && row.orderId && targetTid === row.tid) {
    const f = (L as any).subIdxOfOrder;
    if (typeof f === 'function') state.activeSubBillIdx = f(targetTid, row.orderId);
  }
}

// only：0.9.3 #9 从桌台页上方横滑卡点进来时只看那一条（直接核对金额、确认收现）；initKey：从看账单返回时保持原选中桌
export function openPendingCashSheet(only?, initKey?) {
  tmp.returnToPendingCash = null;
  const props: any = {};
  if (only != null) props.only = only;
  if (initKey != null) props.initKey = initKey;
  openOverlay('PendingCashSheet', props);
}

// 1.0.1 PM-Bug#4：吧台撤回误呼的待收现金条目
export function cancelCashCall(key) {
  if (live.on) return viaLive('cancelCashCall', key);
  const t = state.tables.find(x => x.id === key);
  if (t) { t.cashCall = false; if (t.status === 'precheck') t.status = 'occupied'; }
  showToast('已撤回该条待收现金呼叫');
}

// 0.9.3 #9 & 1.0.11 #19 桌台页上方待收款横滑卡点一下：待收款单与现金呼叫统一弹出「待收款」抽屉处理
export function tapCashCallCard(row) {
  if (!row) return;
  if (!row.isPrepay && !canCash()) {
    const amtPart = isCashRowMasked(row) ? '' : (' ' + fmt(row.amount));
    showToast(`${row.tid} 待吧台收款${amtPart}（你没有收现金权限）`, true);
    return;
  }
  openPendingCashSheet(row.key);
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
