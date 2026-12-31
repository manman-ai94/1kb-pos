// 【v62 真数据层 · 进门】进真数据模式（enterLive）和定时整体刷新：把各块的取数串起来。它用别的块，别的块不用它。
import { watch } from 'vue'
import { getSession, me, sessionGen, view } from '@/utils/session'
import { enforceColdStartPublicLock, resolveInitialTab } from '@/utils/devicePrefs'
import { state, ui, closeOverlay } from '../core'
import { fail, live, resetK, whoNow } from './shared'
import { refreshMenu, refreshStaff, refreshTables, refreshReservations, tablesSeqNow } from './tables'
import { refreshOrders } from './orders'
import { pendingPulse, refreshBoard, refreshBossBooks, resetBoardSeq } from './board'
import { refreshMore, refreshShift, resetShiftState } from './more'
import { refreshApprovalSummary } from './approval'
import { loadLeakBrief } from './risk'

let enterSeq = 0
let warmTimer1: any = null
let warmTimer2: any = null

// ---------- 进真数据模式 ----------
export async function enterLive() {
  const seq = ++enterSeq
  const gen = sessionGen()
  const who = whoNow()
  resetK()
  resetBoardSeq()
  resetShiftState()
  const tSeq0 = tablesSeqNow()
  // 1A 公用机冷启自动回锁：平板开启冷启保护时默认落回公用店员视图，防老板忘锁泄露账本
  enforceColdStartPublicLock(me.shopId, me.userId)
  live.on = true
  live.ready = false
  live.busy = false
  live.who = who
  const initBoss = !!view.sales
  const initTab = resolveInitialTab(initBoss)
  // 原型的演示数据全部清掉：真数据模式下界面上出现的每一样都得是后端来的
  Object.assign(state, {
    // 这台设备上给看营业数的人是老板版四格，按本机偏好落屏（公用态自动兜底回桌台）
    role: initBoss ? 'boss' : 'staff',
    tab: initTab,
    subScreen: null, areaFilter: '全部', statusFilter: 'all',
    activeTableId: null, activeSubBillIdx: 0, selectedItemUid: null, highlightedItemUid: null,
    orderMenuCat: '', orderDraft: [],
    tables: [], menu: [], menuCats: [], menuCatMeta: {}, orders: [], lockers: [], commissions: [], liveEvents: [],
    expenses: [], creditTabs: [], auditLogs: [],
    teamPerf: [], copilot: [],
    // 2026-12-17：刚进来时每一段先放一份"还在取"的空数（_pending），看板认到它就画灰色占位，不闪 ¥0；后端回来后换成真的
    dashboardData: { today: pendingPulse(), week: pendingPulse(), month: pendingPulse(), yesterday: pendingPulse(), lastweek: pendingPulse(), lastmonth: pendingPulse(), custom: pendingPulse() },
    bossRange: 'today', boardExtra: null,
    staffList: [me.nickname], currentStaff: me.nickname,
    shopName: me.shopName, roleLabel: me.owner ? '店主' : '当班店员',
    // 6.3 现金隔离：这个人能不能经手现金（岗位上的 can_cash；老后端不回这一项时当能）
    canCash: (me.perms as any).canCash !== false,
    // 0.7.2 #4/#5 & 0.9.2 #6 退品权限与退款权限分离控制：canVoid 免审直退，canRefund 支持退品确认一步原路退款
    canVoid: !!me.owner || !!(me.perms as any).canVoid,
    canRefund: !!me.owner || !!(me.perms as any).canRefund,
    // 0.9.0 #5 岗位可赠送商品白名单（null=全店可赠；数组=仅限列表内商品）；点单模式与本班赠额
    giftProductIds: me.owner ? null : ((me.perms as any).giftProductIds ?? null),
    giftQuota: null,
    orderingMode: 'order',
    approvalSummary: { total: 0, voidCount: 0, swapCount: 0, overGiftCount: 0 },
    dashboardCards: null,
    dashboardVisibleCards: null,
    teamRank: null,
    reservations: [], // 演示数据里现在带着母本的预订了：真数据进来前先清掉
    // 0.6.1 会员储值：这家店开没开通（1.0.0 Batch 2 3A：订阅到期且有正余额老卡时保持入口可见，仅允许查/扣卡/退卡）
    memberOn: me.modules.includes('member') || !!(me as any).memberBalanceGrace,
    // 0.8.0 #14 付款后是否默认自动清台（默认 false：付完留桌变消费红卡，不自动清台）
    autoClearAfterPay: !!(me as any).autoClearAfterPay,
    // 0.9.6 #4 未结订单超时自动取消分钟数（默认 10 分钟，0=关闭）
    unpaidCancelMinutes: (me as any).unpaidCancelMinutes != null ? Number((me as any).unpaidCancelMinutes) : 10,
    // 6.3 看板：对比基线默认看上周同一天；存酒唤醒的名单等取到了再填（不清的话会看到演示店的客人）
    bossBaselineKey: 'lastWeekDay', wakeLockers: [], lockerRemindedGuests: {}, smsAutoFallback: false,
    lockerWakeTab: 'urgent', lockerWakeTone: 'casual', lockerWakeGuestTail: null,
    wakeHidden: !(me.modules.includes('wine') || ((me as any).modulesOff || []).includes('wine')) || !me.perms.canSeeSales,
  })
  const bd = String(me.bizDate || '').split('-')
  state.shift.name = bd.length === 3 ? `${Number(bd[1])}月${Number(bd[2])}日 营业班` : '营业班'
  state.openForm.staff = me.nickname
  closeOverlay()
  // 0.9.10 首屏防掉帧改造：彻底取消 180ms 抢跑洪峰，首屏只发当前页签真需要的轻接口；
  // 其余页面（桌台/酒单/员工）等用户首屏稳住 2 秒后再错峰低并发静默预热，绝不和刚进页的前 2 秒滑屏抢主线程
  clearTimeout(warmTimer1); clearTimeout(warmTimer2)
  live.ready = true
  const isBoss = state.role === 'boss'
  if (!view.boardEntry && state.tab === 'dashboard') {
    state.tab = 'tables'
  }
  if (state.tab === 'dashboard' && isBoss && view.boardData) {
    refreshBoard().catch(fail)
  } else if (state.tab === 'tables') {
    refreshTables().catch(fail)
  }
  const alive = () => seq === enterSeq && live.on && gen === sessionGen() && live.who === who && !!getSession()
  warmTimer1 = setTimeout(() => {
    if (!alive() || ui.overlay) return
    if (isBoss) {
      if (view.boardData && state.tab !== 'dashboard') refreshBoard().catch(() => {})
      if (tablesSeqNow() === tSeq0) refreshTables().catch(() => {})
    } else {
      if (tablesSeqNow() === tSeq0) refreshTables().catch(() => {})
      if (!state.menu.length) refreshMenu().catch(() => {})
      if (state.staffList.length <= 1) refreshStaff().catch(() => {})
    }
    warmTimer2 = setTimeout(() => {
      if (!alive() || ui.overlay) return
      if (isBoss) {
        if (!state.menu.length) refreshMenu().catch(() => {})
        if (state.staffList.length <= 1) refreshStaff().catch(() => {})
        refreshShift().catch(() => {})
      } else {
        refreshApprovalSummary().catch(() => {})
        refreshShift().catch(() => {})
      }
    }, 650)
  }, isBoss ? 2200 : 1500)
}

// 1.5.3 #1：监听 me.autoClearAfterPay / unpaidCancelMinutes 变化，实时同步至 state（防门店设置页切换后未同步导致签单/验券误清台）
watch(() => (me as any).autoClearAfterPay, (v) => {
  if (live.on) (state as any).autoClearAfterPay = !!v
})
watch(() => (me as any).unpaidCancelMinutes, (v) => {
  if (live.on && v != null) (state as any).unpaidCancelMinutes = Number(v)
})

// 换到哪一格，就把那一格的数取一遍
watch(() => state.tab, (tab) => {
  if (!live.on || !live.ready) return
  if (tab === 'orders') refreshOrders().catch(fail)
  else if (tab === 'workbench') {
    // 由 WorkbenchView.onMounted 统一拉取，避免双触发突破微信小程序 10 并发上限
  }
  else if (tab === 'tables') {
    refreshTables().catch(fail)
    if (!state.menu.length) refreshMenu().catch(() => {})
    if (state.staffList.length <= 1) refreshStaff().catch(() => {})
  }
  else if (tab === 'dashboard') {
    if (view.boardData) refreshBoard().catch(fail)
  }
  else if (tab === 'more') {
    refreshMore().catch(fail)
  }
})

// 工作台进入二级订单/预订/点单页时主动补数（不与组件 onMounted 重复）
watch(() => state.subScreen, (sub) => {
  if (!live.on || !live.ready) return
  if (sub === 'orders') refreshOrders().catch(fail)
  else if (sub === 'reservations') refreshReservations().catch(() => {})
  else if (sub === 'ordering' && !state.menu.length) refreshMenu().catch(() => {})
})
