// 【v62 真数据层 · 进门】进真数据模式（enterLive）和定时整体刷新：把各块的取数串起来。它用别的块，别的块不用它。
import { watch } from 'vue'
import { getSession, me, sessionGen, view } from '@/utils/session'
import { state, closeOverlay } from '../core'
import { fail, live, resetK, whoNow } from './shared'
import { refreshMenu, refreshStaff, refreshTables, refreshReservations, tablesSeqNow } from './tables'
import { refreshOrders } from './orders'
import { pendingPulse, refreshBoard, resetBoardSeq } from './board'
import { refreshLockers } from './wake'
import { refreshMore, refreshShift } from './more'
import { refreshApprovalSummary } from './approval'
import { loadLeakBrief } from './risk'

let enterSeq = 0

// ---------- 进真数据模式 ----------
export async function enterLive() {
  const seq = ++enterSeq
  const gen = sessionGen()
  const who = whoNow()
  resetK()
  resetBoardSeq()
  const tSeq0 = tablesSeqNow()
  live.on = true
  live.ready = false
  live.busy = false
  live.who = who
  // 原型的演示数据全部清掉：真数据模式下界面上出现的每一样都得是后端来的
  Object.assign(state, {
    // 这台设备上给看营业数的人是老板版四格、落在看板；别人是店员版三格、落在桌台
    role: view.sales ? 'boss' : 'staff',
    tab: view.sales ? 'dashboard' : 'tables',
    subScreen: null, areaFilter: '全部', statusFilter: 'all',
    activeTableId: null, activeSubBillIdx: 0, selectedItemUid: null, highlightedItemUid: null,
    orderMenuCat: '', orderDraft: [],
    tables: [], menu: [], menuCats: [], orders: [], lockers: [], commissions: [], liveEvents: [],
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
    // 0.6.1 会员储值：这家店开没开通（没开通的，更多页不出入口、结账页不出"会员卡"）
    memberOn: me.modules.includes('member'),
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
  // 0.9.9 重新登录秒开改造：状态与占位框架就绪即刻放行首屏渲染（消灭 2~4 秒纯黑「正在进入…」等待），
  // 按当前落点页签分级拉数：首屏所需接口最优先直发，其余模块延后 180ms 走 8 并发队列平滑预热，绝不打爆微信 10 并发上限
  live.ready = true
  const isBoss = state.role === 'boss'
  if (isBoss) {
    refreshBoard().catch(fail)
  } else {
    refreshTables().catch(fail)
  }
  setTimeout(() => {
    if (seq !== enterSeq || !live.on || gen !== sessionGen() || live.who !== who || !getSession()) return
    if (isBoss) {
      if (tablesSeqNow() === tSeq0) refreshTables().catch(() => {})
    } else {
      refreshApprovalSummary().catch(() => {})
    }
    refreshMenu().catch(() => {})
    refreshStaff().catch(() => {})
    refreshShift().catch(() => {})
    if (me.modules.includes('wine')) refreshLockers().catch(() => {})
  }, 180)
}

// 换到哪一格，就把那一格的数取一遍
watch(() => state.tab, (tab) => {
  if (!live.on || !live.ready) return
  if (tab === 'orders') refreshOrders().catch(fail)
  else if (tab === 'workbench') {
    refreshOrders().catch(() => {})
    refreshReservations().catch(() => {})
    if (state.role === 'boss') {
      refreshApprovalSummary().catch(() => {})
      loadLeakBrief()
    }
  }
  else if (tab === 'tables') refreshTables().catch(fail)
  else if (tab === 'dashboard') refreshBoard().catch(fail)
  else if (tab === 'more') { refreshMore().catch(fail); if (state.role === 'boss') refreshBoard().catch(() => {}) } // 0.6.1：老板经营账本（支出、签单未回、风控）挪到更多页了，进来时一起取
})

// 工作台进入二级订单/预订页时主动刷新一次（不与组件 onMounted 重复）
watch(() => state.subScreen, (sub) => {
  if (!live.on || !live.ready) return
  if (sub === 'orders') refreshOrders().catch(fail)
  else if (sub === 'reservations') refreshReservations().catch(() => {})
})
