<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 的外壳：照 Gemini 原型的"手机框"里面那一层搬的（顶上一抹绯烟、内容区、底部导航、弹层、提示条），
// 哪一屏在前面照原型的 renderApp() 分。fake 为真时把原型画的假状态栏、假胶囊也画上（只给对照页用，真页面里是系统和微信自己的）。
import { computed } from 'vue'
import { state, ui, switchTab } from './core'
import { useShellFrame } from './useShellFrame'
import {
  live,
  refreshBoard,
  refreshCommissions,
  refreshGuest,
  refreshLive,
  refreshLockers,
  refreshMore,
  refreshOrders,
  refreshReservations,
  refreshShopHome,
  refreshTables,
} from './live'
import { view } from '@/utils/session'
import { devicePrefs } from '@/utils/devicePrefs'
import { initNetworkMonitor, netState } from '@/utils/network'
import BottomNav from './BottomNav.vue'
import OverlayHost from './OverlayHost.vue'
import TablesView from './views/TablesView.vue'
import OrderingView from './views/OrderingView.vue'
import CheckoutView from './views/CheckoutView.vue'
import OrdersView from './views/OrdersView.vue'
import WorkbenchView from './views/WorkbenchView.vue'
import BossDashboard from './views/BossDashboard.vue'
// #ifdef H5
// 老板首页冻结的原样副本：只在本机网页对比页（/compare-boss.html）左边那台手机里用（框名叫 boss-orig，或者演示页里 state.bossOrig 为真），不进小程序包
import BossDashboardOrig from './views/BossDashboardOrig.vue'
// #endif
import MoreView from './views/MoreView.vue'
import LockersView from './views/LockersView.vue'
import CommissionsView from './views/CommissionsView.vue'
import ReservationsView from './views/ReservationsView.vue'
import GuestView from './views/GuestView.vue'
// 前台高频商品估清留主包瞬开；其余 8 个低频管店页已迁入独立分包 sub-shop/index.vue
import ShopSoldoutView from './views/ShopSoldoutView.vue'
// 0.9.0 #4 统一管理审批中心
import ApprovalsView from './views/ApprovalsView.vue'

const props = defineProps<{ fake?: boolean; top?: number }>()
// 提示条：原型里在假状态栏（高 34）下面 14 的地方（top-12）；真机上状态栏高不一样，跟着它走
const s = state as any
// #ifdef H5
const origFrame = typeof window !== 'undefined' && window.name === 'boss-orig'
// #endif
const isQuickOrderMode = computed(() => devicePrefs.tableOrderMode === 'order_only')
const canSeeBoardTab = computed(() => live.on ? view.boardEntry : s.role === 'boss')
const tabs = computed(() => {
  const tblLabel = isQuickOrderMode.value ? '点单' : '桌台'
  return canSeeBoardTab.value
    ? [{ id: 'dashboard', label: '看板' }, { id: 'tables', label: tblLabel }, { id: 'workbench', label: '工作台' }, { id: 'more', label: '我的' }]
    : [{ id: 'tables', label: tblLabel }, { id: 'workbench', label: '工作台' }, { id: 'more', label: '我的' }]
})
// 照 renderApp()：客人端、点单、结账、存酒柜、提成、二级订单页这几屏不出底部导航
const screen = computed(() => {
  if (s.role === 'guest') return 'guest'
  if (['ordering', 'checkout', 'orders', 'lockers', 'commissions', 'reservations', 'approvals', 'shop_soldout'].includes(s.subScreen)) return s.subScreen
  if (s.tab === 'dashboard' && canSeeBoardTab.value) return 'dashboard'
  if (s.tab === 'dashboard') return isQuickOrderMode.value ? 'quick_ordering' : 'tables'
  if (s.tab === 'tables') return isQuickOrderMode.value ? 'quick_ordering' : 'tables'
  if (s.tab === 'workbench') return 'workbench'
  if (s.tab === 'orders') return 'orders'
  return 'more'
})
const { frameCls, headH, toastTop, shellStyle } = useShellFrame({ fake: () => !!props.fake, top: () => props.top || 0 })
const hasNav = computed(() => ['dashboard', 'tables', 'quick_ordering', 'workbench', 'more'].includes(screen.value))
initNetworkMonitor()
function onManualNetRetry() {
  if (!live.on) return
  const sc = screen.value
  // 客人端免登录（无员工 token），严禁调用需鉴权的 refreshLive() 触发 401 踢去员工登录页
  if (sc === 'guest') {
    refreshGuest().catch(() => {})
    return
  }
  if (sc === 'tables') {
    refreshTables().catch(() => {})
  } else if (sc === 'dashboard') {
    if (view.boardData) refreshBoard().catch(() => {})
    refreshLive().catch(() => {})
  } else if (sc === 'orders') {
    refreshOrders().catch(() => {})
    refreshLive().catch(() => {})
  } else if (sc === 'lockers') {
    refreshLockers().catch(() => {})
    refreshLive().catch(() => {})
  } else if (sc === 'commissions') {
    refreshCommissions().catch(() => {})
    refreshLive().catch(() => {})
  } else if (sc === 'reservations') {
    refreshReservations().catch(() => {})
    refreshLive().catch(() => {})
  } else if (sc === 'workbench') {
    refreshMore().catch(() => {})
    refreshShopHome().catch(() => {})
    refreshLive().catch(() => {})
  } else if (sc === 'more') {
    refreshMore().catch(() => {})
    refreshLive().catch(() => {})
  } else {
    refreshLive().catch(() => {})
  }
}
</script>

<template>
  <!-- 最外面一层只管挂 .v62（样式都写成 .v62 里面的…，所以 .v62 自己身上的类不生效），真正的"手机框"是里面这一层 -->
  <view class="v62">
  <view class="flex flex-col" :class="frameCls" :style="shellStyle">
    <view class="vapor-horizon"></view>
    <!-- 左右两团红雾：母本有、样式表里也有，0.6.1 以前这里漏挂了（Gemini 0.6.2） -->
    <view class="k63-side-glow-left"></view>
    <view class="k63-side-glow-right"></view>

    <template v-if="fake">
      <view class="relative z-20 flex items-center justify-between px-6 pt-3 pb-1 shrink-0 select-none">
        <text class="font-mono-num text-[12px] font-medium text-[#F3F4F8]">23:18</text>
        <view class="w-24 h-5 bg-black rounded-full border border-white/[0.06]"></view>
        <view class="flex items-center gap-1.5 text-[11px] text-[#CFD2DC]">
          <text>5G</text>
          <view class="w-5 h-2.5 rounded-[3px] border border-white/40 p-[1px] flex items-center">
            <view class="w-3/4 h-full bg-[#E5E8F0] rounded-[1px]"></view>
          </view>
        </view>
      </view>
      <view class="absolute top-10 right-4 z-30 flex items-center h-7 px-2.5 rounded-full bg-black/55 border border-white/[0.14] backdrop-blur-md pointer-events-none">
        <text class="text-[11px] tracking-widest text-white/90 mr-2">•••</text>
        <view class="w-[1px] h-3 bg-white/20 mr-2"></view>
        <view class="w-3.5 h-3.5 rounded-full border border-white/85 flex items-center justify-center">
          <view class="w-1.5 h-1.5 rounded-full bg-white"></view>
        </view>
      </view>
    </template>
    <view v-else class="shrink-0" :style="`height: ${headH}px`"></view>

    <!-- v1.3.3 P1-3：酒吧暗场/地下室断网与弱网顶部高对比提示条（正常在线时 0 占位） -->
    <view
      v-if="!fake && live.on && (!netState.online || netState.weak)"
      class="relative z-30 flex items-center justify-between gap-2 shrink-0"
      :style="'margin:0 12px 6px;padding:6px 12px;border-radius:12px;' + (netState.online
        ? 'background:rgba(28,30,38,0.94);border:1px solid rgba(255,255,255,0.16);'
        : 'background:rgba(196,37,61,0.24);border:1px solid rgba(242,85,107,0.48);')"
      data-qa="net-banner"
    >
      <view class="flex items-center gap-2 min-w-0">
        <view
          class="w-1.5 h-1.5 rounded-full shrink-0"
          :style="netState.online ? 'background:#CFD2DC;' : 'background:#F2556B;'"
        ></view>
        <text class="text-[11px] text-[#F3F4F8] truncate">
          {{ netState.online ? '当前信号较弱 · 已开启自动安全重试保护' : '网络已断开 · 请检查店内 Wi-Fi 或切流量' }}
        </text>
      </view>
      <text
        class="text-[11px] font-semibold rounded-full shrink-0"
        style="padding:2px 8px;background:rgba(243,244,248,0.14);color:#F3F4F8;"
        @click="onManualNetRetry()"
      >{{ netState.online ? '刷新' : '重连' }}</text>
    </view>

    <view class="relative z-10 flex-1 flex flex-col overflow-hidden">
      <GuestView v-if="screen === 'guest'" />
      <OrderingView v-else-if="screen === 'ordering' || screen === 'quick_ordering'" :quick-mode="screen === 'quick_ordering'" />
      <CheckoutView v-else-if="screen === 'checkout'" />
      <LockersView v-else-if="screen === 'lockers'" />
      <CommissionsView v-else-if="screen === 'commissions'" />
      <ReservationsView v-else-if="screen === 'reservations'" />
      <ShopSoldoutView v-else-if="screen === 'shop_soldout'" />
      <ApprovalsView v-else-if="screen === 'approvals'" />
      <!-- #ifdef H5 -->
      <BossDashboardOrig v-else-if="screen === 'dashboard' && (s.bossOrig || origFrame)" />
      <!-- #endif -->
      <BossDashboard v-else-if="screen === 'dashboard'" />
      <TablesView v-else-if="screen === 'tables'" />
      <WorkbenchView v-else-if="screen === 'workbench'" />
      <OrdersView v-else-if="screen === 'orders'" />
      <MoreView v-else />
    </view>
    <!-- 原型里这一层一直在（没有导航的那几屏它是空的，但上下的留白还占着），照原样 -->
    <!-- 底部留白：最少 12，全面屏让出 Home 横条 / 手势条（0.6.4） -->
    <view class="relative z-20 px-5 pt-1 shrink-0 k64-nav-pad">
      <BottomNav v-if="hasNav" :tabs="tabs" :active="s.tab" :dot="live.on && s.liveEvents && s.liveEvents.length ? 'tables' : ''" @go="switchTab" />
    </view>

    <view class="absolute inset-0 z-40 pointer-events-none">
      <OverlayHost />
    </view>

    <view
      id="toast-bar"
      class="absolute top-12 left-1/2 -translate-x-1/2 z-50 px-3.5 py-2 rounded-2xl bg-[#181820]/95 border border-white/[0.14] shadow-2xl text-[11px] text-[#F3F4F8] pointer-events-none transition-all duration-200 flex items-center gap-2"
      :style="(fake ? '' : `top: ${toastTop}px;`) + 'width: max-content; max-width: 88%; white-space: normal; word-break: break-word; line-height: 1.35;' + (ui.toast.on ? 'opacity: 1; transform: translate(-50%, 0)' : ui.toast.ever ? 'opacity: 0; transform: translate(-50%, -6px)' : 'opacity: 0')"
    >
      <view class="w-1.5 h-1.5 rounded-full shrink-0" :class="ui.toast.alert ? 'bg-[#C4253D]' : 'bg-[#E5E8F0]'"></view>
      <text>{{ ui.toast.msg }}</text>
    </view>
  </view>
  </view>
</template>
