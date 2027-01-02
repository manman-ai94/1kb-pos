// @ts-nocheck
// 6.2 终极重画的底子：数据和几样共用的小函数，照 Gemini 原型（界面稿/6.2-终极重画/1kb_pos_redesign_studio.html）原样搬的。
// 现在这一份是原型自己的演示数据；接真数据的时候，把后端取回来的东西换成同样的形状放进 state。
// 原型里"改完数据再整页重画"（renderApp）在这里不需要：state 是响应式的，页面自己跟着变。
import { reactive } from 'vue'
export { fmt } from './fmt'
// #ifndef MP-WEIXIN
import { board63Demo } from './board63.demo'
// #endif

export const uid = () => 'id_' + Math.random().toString(36).slice(2, 8)

export const state = reactive({
  role: 'staff',
  autoClearAfterPay: false,
  tab: 'tables',
  subScreen: null,
  areaFilter: '全部',
  statusFilter: 'all',
  activeTableId: null,
  activeSubBillIdx: 0,
  selectedItemUid: null,
  highlightedItemUid: null,
  orderMenuCat: '特调',
  menuCatMeta: {},
  orderDraft: [],
  orderingMode: 'order',
  orderingAppendBatch: null,
  storeWineScope: 'table',
  tableStoreItems: null,
  giftProductIds: null,
  giftQuota: null,
  approvalSummary: { total: 0, voidCount: 0, swapCount: 0, overGiftCount: 0 },
  dashboardCards: null,
  dashboardVisibleCards: null,

  checkout: {
    discountRate: 1,
    roundZero: false,
    splitMode: false,
    splitSelected: [],
    includeLinked: true,
    waiveMinSpend: false,
    targetBatchId: null,
    targetBatchNo5: '',
    targetBatchPrepay: false,
  },

  bossRange: 'today',
  // 真数据下才用：看板"自定义"选的是按天、按周还是按月，哪一天；翻到别的时间段时下面几块的数（原型没有）
  bossCustom: { mode: 'day', date: '' },
  boardExtra: null,
  pulseTooltipIdx: null,
  dashboardData: {
    today: {
      rev: 5662, orders: 14, fixedDaily: 1170,
      cashRev: 680, wxRev: 3462, aliRev: 1140, groupRev: 380,
      points: [
        { t: '20:00', rev: 620, orders: 2 },
        { t: '21:00', rev: 1640, orders: 5 },
        { t: '22:00', rev: 3180, orders: 9 },
        { t: '23:00', rev: 4820, orders: 12 },
        { t: '现在', rev: 5662, orders: 14 }
      ]
    },
    week: {
      rev: 38420, orders: 96, fixedDaily: 8190,
      cashRev: 3420, wxRev: 24100, aliRev: 7800, groupRev: 3100,
      points: [
        { t: '周一', rev: 3200, orders: 9 },
        { t: '周三', rev: 5100, orders: 14 },
        { t: '周五', rev: 9800, orders: 24 },
        { t: '周六', rev: 12400, orders: 30 },
        { t: '今日', rev: 5662, orders: 14 }
      ]
    },
    month: {
      rev: 142800, orders: 368, fixedDaily: 35100,
      cashRev: 12600, wxRev: 89400, aliRev: 28200, groupRev: 12600,
      points: [
        { t: 'W1', rev: 31200, orders: 82 },
        { t: 'W2', rev: 35600, orders: 91 },
        { t: 'W3', rev: 37580, orders: 99 },
        { t: 'W4', rev: 38420, orders: 96 },
        { t: '本月', rev: 142800, orders: 368 }
      ]
    }
  },
  expenses: [
    { id: 'e1', cat: '冰块水果', amt: 80, note: '老冰球 2 袋', staff: '阿杰', time: '20:40', isCash: true }
  ],
  creditTabs: [
    { id: 'c1', signer: '陈股东', table: 'V1', amt: 1180, time: '12-08 01:15', note: '接待朋友', settled: false },
    { id: 'c2', signer: '王总（协议）', table: 'A3', amt: 680, time: '12-06 23:40', note: '月结挂账', settled: false }
  ],
  auditLogs: [
    { type: 'void', title: 'A3 退品 · 经典莫吉托 ¥68', sub: '原因：客人换口味 · 阿杰 · 22:14' },
    { type: 'gift', title: 'A1 赠酒 · 盐烤坚果 ¥38', sub: '原因：熟客招待 · 阿杰 · 21:45' }
  ],
  shift: {
    name: '12月9日 营业班',
    pettyCash: 500,
    cashRefunds: 0,
    giftQuotaTotal: 300,
    giftQuotaUsed: 38,
    closed: false,
    actualCash: null,
    diff: 0,
    closedAt: null
  },
  staffList: ['阿杰', '林夕', '小陈'],
  currentStaff: '阿杰',

  menu: [
    { id: 'm1', cat: '特调', name: '桂花尼格罗尼', en: 'Osmanthus Negroni', price: 88, soldOut: false, featured: false, sales: 18, abv: 4, sweet: 2, fresh: 3, desc: '金酒与干桂花冷萃，苦甜尾韵悠长', comm: '8%', specs: ['老冰球', '少冰', '加重基酒 +¥20'] },
    { id: 'm2', cat: '特调', name: '迷迭香金汤力', en: 'Rosemary G&T', price: 78, soldOut: false, featured: false, sales: 24, abv: 2, sweet: 2, fresh: 5, desc: '炙烤迷迭香与西柚皮，清爽开场', comm: '8%', specs: ['标准冰', '少冰', '双份金酒 +¥25'] },
    { id: 'm3', cat: '特调', name: '烟熏教父', en: 'Smoked Godfather', price: 98, soldOut: false, featured: false, sales: 12, abv: 5, sweet: 3, fresh: 1, desc: '苏格兰威士忌与杏仁利口酒，苹果木烟熏', comm: '8%', specs: ['老冰球', '不加烟熏'] },
    { id: 'm4', cat: '特调', name: '白桃乌龙费兹', en: 'White Peach Fizz', price: 68, soldOut: false, featured: false, sales: 15, abv: 1, sweet: 4, fresh: 5, desc: '微醺果香，适合第一杯慢饮', comm: '8%', specs: ['微甜', '零酒精版'] },
    { id: 'm5', cat: '整瓶', name: '麦卡伦 12 年双桶', en: 'Macallan 12Y Double Cask', price: 1280, isBottle: true, soldOut: false, featured: false, sales: 3, abv: 5, sweet: 2, fresh: 1, desc: '雪莉橡木桶陈酿 · 赠配饮与冰桶', comm: '固定 ¥80', specs: ['配苏打水×4+冰桶', '配汤力水×4+冰桶', '纯饮+老冰'] },
    { id: 'm6', cat: '小食', name: '黑松露薯条', en: 'Truffle Fries', price: 48, soldOut: false, featured: false, sales: 14, abv: 0, sweet: 0, fresh: 0, desc: '帕玛森芝士碎与黑松露蛋黄酱', comm: '5%', specs: ['现炸即上', '后上'] },
    { id: 'm7', cat: '团购', name: '双人特调套餐', en: 'Duo Cocktail Set', price: 128, isGroupPkg: true, platform: '美团', soldOut: false, featured: false, sales: 5, abv: 2, sweet: 3, fresh: 4, desc: '含任选特调×2 + 盐烤坚果×1（团购专享）', comm: '固定 ¥10', specs: ['美团验券'] }
  ],

  tables: [
    {
      id: 'A1', area: '大厅', seats: 4, status: 'occupied', guests: 3, staff: '阿杰', openedAt: '21:35', minSpend: 1000, deposit: 0, linkedTo: null,
      reservePhone: '13800138842',
      vipHint: '林先生 · 第 6 次来 · 偏爱少糖老冰',
      subBills: [
        {
          label: '主单', partialPaid: 0, partialLogs: [],
          items: [
            { uid: 'i1', name: '麦卡伦 12 年双桶', spec: '配苏打水×4+冰桶', qty: 1, price: 1280, state: 'served', gifted: false, paidOnline: false, isBottle: true, isGroupPkg: false, rushed: false },
            { uid: 'i2', name: '桂花尼格罗尼', spec: '老冰球 · 客人扫码', qty: 1, price: 88, state: 'served', gifted: false, paidOnline: true, isBottle: false, isGroupPkg: false, rushed: false },
            { uid: 'i3', name: '黑松露薯条', spec: '后上 · 待喊出品', qty: 1, price: 48, state: 'held', gifted: false, paidOnline: false, isBottle: false, isGroupPkg: false, rushed: false }
          ]
        }
      ]
    },
    { id: 'A2', area: '大厅', seats: 4, status: 'empty', guests: 0, staff: '', openedAt: '', minSpend: 0, deposit: 0, linkedTo: null, vipHint: '', subBills: [] },
    {
      id: 'A3', area: '大厅', seats: 6, status: 'occupied', guests: 5, staff: '林夕', openedAt: '22:05', minSpend: 800, deposit: 0, linkedTo: null, vipHint: '',
      subBills: [
        {
          label: '拼台 #1', partialPaid: 0, partialLogs: [],
          items: [
            { uid: 'i4', name: '双人特调套餐', spec: '美团验券', qty: 1, price: 128, state: 'served', gifted: false, paidOnline: false, isBottle: false, isGroupPkg: true, rushed: false },
            { uid: 'i5', name: '烟熏教父', spec: '老冰球', qty: 2, price: 98, state: 'served', gifted: false, paidOnline: false, isBottle: false, isGroupPkg: false, rushed: false }
          ]
        },
        {
          label: '拼台 #2', partialPaid: 0, partialLogs: [],
          items: [
            { uid: 'i6', name: '迷迭香金汤力', spec: '少冰', qty: 2, price: 78, state: 'served', gifted: false, paidOnline: false, isBottle: false, isGroupPkg: false, rushed: false }
          ]
        }
      ]
    },
    { id: 'A4', area: '大厅', seats: 6, status: 'reserved', guests: 4, staff: '阿杰', openedAt: '', minSpend: 1000, deposit: 200, reserveName: '陈小姐', reserveTime: '23:30', linkedTo: null, vipHint: '预订留台 · 已预收 ¥200', subBills: [] },
    // 6.3 母本的演示桌台（2026-12-10 对上的）：B1 已开台待点酒、B2 空台（没有"待清台"了）、T1 已付消费中、多一张 T2
    {
      id: 'B1', area: '吧台', seats: 2, status: 'occupied', guests: 2, staff: '阿杰', openedAt: '23:12', minSpend: 0, deposit: 0, linkedTo: null, vipHint: '',
      subBills: [{ label: '主单', partialPaid: 0, partialLogs: [], items: [] }]
    },
    { id: 'B2', area: '吧台', seats: 2, status: 'empty', guests: 0, staff: '', openedAt: '', minSpend: 0, deposit: 0, linkedTo: null, vipHint: '', subBills: [] },
    { id: 'T1', area: '露台', seats: 4, status: 'occupied', guests: 2, staff: '小陈', openedAt: '22:18', minSpend: 0, deposit: 0, linkedTo: null, vipHint: '', subBills: [{ label: '主单', partialPaid: 0, partialLogs: [], items: [{ uid: 't1_i1', name: '桂花尼格罗尼', spec: '老冰球 · 客人扫码', qty: 2, price: 88, state: 'served', gifted: false, paidOnline: true, isBottle: false, isGroupPkg: false, rushed: false }, { uid: 't1_i2', name: '松露薯条', spec: '热食 · 客人扫码', qty: 1, price: 92, state: 'served', gifted: false, paidOnline: true, isBottle: false, isGroupPkg: false, rushed: false }] }] },
    { id: 'V1', area: '包厢', seats: 8, status: 'empty', guests: 0, staff: '', openedAt: '', minSpend: 2000, deposit: 0, linkedTo: null, vipHint: '', subBills: [] },
    { id: 'T2', area: '露台', seats: 4, status: 'empty', guests: 0, staff: '', openedAt: '', minSpend: 0, deposit: 0, linkedTo: null, vipHint: '', subBills: [] }
  ],

  orders: [
    { id: 'o1', table: 'B2', time: '22:48', total: 340, pay: '微信支付', channel: 'wx', staff: '林夕', tag: '', reversed: false, lines: [{ name: '桂花尼格罗尼', qty: 2, price: 88 }, { name: '烟熏教父', qty: 1, price: 98 }, { name: '白桃乌龙费兹', qty: 1, price: 68 }] },
    { id: 'o2', table: 'T1', time: '22:15', total: 196, pay: '支付宝', channel: 'ali', staff: '阿杰', tag: '', reversed: false, lines: [{ name: '烟熏教父', qty: 2, price: 98 }] }
  ],
  histOrders: [],
  histOrdersBizDate: '',
  histOrdersLoading: false,
  orderReportTabs: { bizDate: '', currentBizDate: '', isCurrentBizDay: true, pendingItems: [], paidItems: [], clearedOrders: [] },
  orderReportTabsBizDate: '',
  orderReportTabsLoading: false,

  lockers: [
    { slot: 'A01', occupied: true, inUseTable: null, guest: '林先生', phone: '13800138842', tail: '8842', wine: '麦卡伦 12 年双桶', remain: 6, expireDays: 42, code: '1KB-8842', cardNo: 'JK884201', takeCode: '668842', pref: '偏爱少糖老冰' },
    { slot: 'A02', occupied: true, inUseTable: null, guest: '周女士', phone: '13911225910', tail: '5910', wine: '响 和风醇韵', remain: 3, expireDays: 3, code: '1KB-5910', cardNo: 'JK591002', takeCode: '559910', pref: '加苏打水' },
    { slot: 'A03', occupied: false, inUseTable: null },
    { slot: 'A04', occupied: false, inUseTable: null },
    { slot: 'B01', occupied: true, inUseTable: null, guest: '陆先生', phone: '13688993301', tail: '3301', wine: '拉弗格 10 年', remain: 8, expireDays: 76, code: '1KB-3301', cardNo: 'JK330103', takeCode: '330188', pref: '纯饮' },
    { slot: 'B02', occupied: false, inUseTable: null }
  ],

  commissions: [
    { item: '麦卡伦 12 年双桶 (挂单预估)', table: 'A1', staff: '阿杰', time: '21:38', rule: '整瓶固定', earn: 80 },
    { item: '桂花尼格罗尼 (扫码归属)', table: 'A1', staff: '阿杰', time: '22:50', rule: '8% · 已入账', earn: 7 },
    { item: '烟熏教父 ×2', table: 'T1', staff: '阿杰', time: '22:15', rule: '8% · 已入账', earn: 16 }
  ],

  // 0.6.4 母本的预订演示数据（销售业绩排行里"今日总订台"、每人"订 N 桌"数的就是它）
  reservations: [
    { id: 'r1', table: 'A4', name: '陈小姐', guests: 4, dateLabel: '今晚', time: '23:30', staff: '阿杰', deposit: 200, overdue: false },
    { id: 'r4', table: 'V2', name: '周总', guests: 6, dateLabel: '今晚', time: '21:30', staff: '阿杰', deposit: 500, overdue: false },
    { id: 'r5', table: 'V1', name: '李小姐', guests: 5, dateLabel: '今晚', time: '22:00', staff: '林夕', deposit: 300, overdue: false },
    { id: 'r6', table: 'T4', name: '王先生', guests: 3, dateLabel: '今晚', time: '21:15', staff: '小陈', deposit: 0, overdue: false },
    { id: 'r7', table: 'A6', name: '吴女士', guests: 4, dateLabel: '今晚', time: '22:10', staff: '周周', deposit: 0, overdue: false },
    { id: 'r2', table: 'V1', name: '赵总', guests: 6, dateLabel: '明晚 12-11', time: '21:00', staff: '林夕', deposit: 500, overdue: false },
    { id: 'r3', table: 'A2', name: '许先生', guests: 3, dateLabel: '昨晚 12-09 (已过期)', time: '22:00', staff: '小陈', deposit: 100, overdue: true }
  ],
  liveEvents: [
    { id: 'ev1', kind: 'qr_known', table: 'A1', itemUid: 'i2', title: 'A1 扫码加单 ¥88 · 吧台已出单', sub: '桂花尼格罗尼 ×1 · 提成 +¥7 归阿杰', cta: '查看' },
    { id: 'ev2', kind: 'runner', table: 'A1', lockerSlot: 'A01', title: 'A1 申请取存酒 · A01 麦卡伦', sub: '林先生（尾号 8842 · 余瓶 0.6 支）', cta: '我来取' }
  ],

  guestTableId: 'A1',
  guestCategory: '全部',
  guestCart: {},
  guestPickupRequested: false,
  lastGuestDrinkId: 'm1',
  radarMood: 'fresh',
  radarAbv: 'mid',
  crossGiftForm: { targetTable: null, drinkId: 'm3', anonymous: false, message: '这杯算我的，今晚开心' },

  openForm: { guests: 2, staff: '阿杰', minSpend: 0, includeGift: false, showMore: false, tail: '', matchedLocker: null, takeOutLocker: false }
})

// 看板上"团队业绩""今夜经营副驾"两块，原型是直接写在页面里的字；这里变成数据（演示数据就是原型的原文），真数据模式换成后端算的
// 店名原型是直接写在页面里的字，这里变成数据（演示数据就是原型的原文）
state.shopName = '夜航船酒馆'
state.teamPerf = [{ name: '阿杰', text: '¥3,480', off: false }, { name: '林夕', text: '¥2,182', off: false }, { name: '小陈', text: '休假', off: true }]
state.copilot = [
  { kind: 'feature', text: '《烟熏教父》高客单高好评，建议置顶客人酒单', menuId: 'm3' },
  { kind: 'copy', text: 'A02 周女士《响》3 天后到期，可发微醺唤醒问候', copy: '' }
]

// 6.3 老板看板的演示数据（四档的数、两条对比基线、营销业绩、存酒到期唤醒的名单）：照 6.3 母本原样，放在 board63.demo.ts
// #ifndef MP-WEIXIN
Object.assign(state, board63Demo())
// #endif
// #ifdef MP-WEIXIN
Object.assign(state, { v63Range: 'today', v63Baseline: 'prev', v63: { today: {}, week: {}, month: {}, custom: {} }, v63Team: [], lockerRemindedGuests: {} })
// #endif

// 原型里挂在 window 上的那些临时值（window._specChosen 这类），统一放这里：window._xxx → tmp.xxx
export const tmp = reactive({})

// 界面上的东西：现在开着哪一块弹层、提示条
export const ui = reactive({ overlay: null, toast: { msg: '', alert: false, on: false, ever: false } })
export function openOverlay(name, props = {}) { ui.overlay = { name, props } }
export function closeOverlay() { ui.overlay = null }
export function renderApp() {}

let toastTimer = null
export function showToast(msg, isAlert = false) {
  ui.toast.msg = msg
  ui.toast.alert = !!isAlert
  ui.toast.on = true
  ui.toast.ever = true
  clearTimeout(toastTimer)
  toastTimer = setTimeout(() => { ui.toast.on = false }, 2600)
}

// ==================== Core Ledger Helper ====================
export function adjustRevenue(channel, delta, orderDelta = 0) {
  ['today', 'week', 'month'].forEach(k => {
    const d = state.dashboardData[k];
    d.rev = Math.max(0, d.rev + delta);
    d.orders = Math.max(0, d.orders + orderDelta);
    if (channel === 'cash') d.cashRev = Math.max(0, d.cashRev + delta);
    else if (channel === 'ali') d.aliRev = Math.max(0, d.aliRev + delta);
    else if (channel === 'group') d.groupRev = Math.max(0, d.groupRev + delta);
    else d.wxRev = Math.max(0, d.wxRev + delta);
    d.points[d.points.length - 1].rev = d.rev;
    d.points[d.points.length - 1].orders = d.orders;
    // 6.3 母本多的两句：近几晚的小柱子、营销业绩第一名跟着动
    if (d.recent7 && d.recent7.length) d.recent7[d.recent7.length - 1] = d.rev;
    if (d.team && d.team.length) { d.team[0].amt = Math.max(0, d.team[0].amt + delta); d.team[0].orders = Math.max(0, d.team[0].orders + orderDelta); }
  });
}
export function activeSubBill(t) {
  const list = t && Array.isArray(t.subBills) ? t.subBills : []
  if (!list.length) return null
  const idx = Number(state.activeSubBillIdx) || 0
  return idx >= 0 && idx < list.length ? list[idx] : list[0]
}

export function tableTotalSpend(t) {
  if (t._live) return t._total || 0; // 真数据：合计用后端算的（见 live.ts）
  return t.subBills.reduce((s, sb) => s + sb.items.reduce((a, it) => a + (it.gifted || it.voided ? 0 : it.price * it.qty), 0), 0);
}
export function subBillUnpaid(sb) {
  if (sb._live) return sb._unpaid || 0; // 真数据：还差多少用后端算的
  const itemsUnpaid = sb.items.reduce((a, it) => a + (it.gifted || it.paidOnline || it.voided ? 0 : it.price * it.qty), 0);
  return Math.max(0, itemsUnpaid - (sb.partialPaid || 0));
}
export function tableUnpaidSpend(t) {
  return t.subBills.reduce((s, sb) => s + subBillUnpaid(sb), 0);
}
export function totalActiveUnpaid() {
  return state.tables.reduce((s, t) => s + (['occupied', 'precheck', 'claim'].includes(t.status) ? tableUnpaidSpend(t) : 0), 0);
}
export function unlinkPartnerSafely(t) {
  if (t && t.linkedTo) {
    const p = state.tables.find(x => x.id === t.linkedTo);
    if (p && p.linkedTo === t.id) p.linkedTo = null;
    t.linkedTo = null;
  }
}

// ==================== 外壳：换身份、换格 ====================
export function setSimGuestTable(tid) {
  state.guestTableId = tid;
  showToast(`模拟器已切为扫描 ${tid} 桌码`);
}
export function switchRole(role) {
  state.role = role;
  state.subScreen = null;
  state.activeTableId = null;
  closeOverlay();
  if (role === 'boss') {
    state.tab = 'dashboard';
    state.pulseTooltipIdx = null;
  } else if (role === 'staff') {
    state.tab = 'tables';
  }
}
export function switchTab(tab) {
  tmp.returnToPendingCash = null;
  tmp.returnToWorkClearBoard = null;
  if (tab === 'orders') {
    state.tab = 'workbench';
    state.subScreen = 'orders';
    closeOverlay();
    return;
  }
  state.tab = tab;
  state.subScreen = null;
  closeOverlay();
}
