<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 的外壳：照 Gemini 原型的"手机框"里面那一层搬的（顶上一抹绯烟、内容区、底部导航、弹层、提示条），
// 哪一屏在前面照原型的 renderApp() 分。fake 为真时把原型画的假状态栏、假胶囊也画上（只给对照页用，真页面里是系统和微信自己的）。
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { state, ui, switchTab } from './core'
import { live } from './live'
import { devicePrefs } from '@/utils/devicePrefs'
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
// 0.6.6 手机管店四件套（更多 → 门店管理）
import ShopStaffView from './views/ShopStaffView.vue'
import ShopMenuView from './views/ShopMenuView.vue'
import ShopRecipeView from './views/ShopRecipeView.vue'
import ShopSoldoutView from './views/ShopSoldoutView.vue'
import ShopTimeWindowView from './views/ShopTimeWindowView.vue'
import ShopTablesView from './views/ShopTablesView.vue'
import ShopRulesView from './views/ShopRulesView.vue'
import ShopMembersView from './views/ShopMembersView.vue'
import ShopPromosView from './views/ShopPromosView.vue'
// 0.9.0 #4 统一管理审批中心
import ApprovalsView from './views/ApprovalsView.vue'

const props = defineProps<{ fake?: boolean; top?: number }>()
// 提示条：原型里在假状态栏（高 34）下面 14 的地方（top-12）；真机上状态栏高不一样，跟着它走
const s = state as any
// #ifdef H5
const origFrame = typeof window !== 'undefined' && window.name === 'boss-orig'
// #endif
const isQuickOrderMode = computed(() => devicePrefs.tableOrderMode === 'order_only')
const tabs = computed(() => {
  const tblLabel = isQuickOrderMode.value ? '点单' : '桌台'
  return s.role === 'boss'
    ? [{ id: 'dashboard', label: '看板' }, { id: 'tables', label: tblLabel }, { id: 'workbench', label: '工作台' }, { id: 'more', label: '我的' }]
    : [{ id: 'tables', label: tblLabel }, { id: 'workbench', label: '工作台' }, { id: 'more', label: '我的' }]
})
// 照 renderApp()：客人端、点单、结账、存酒柜、提成、二级订单页这几屏不出底部导航
const screen = computed(() => {
  if (s.role === 'guest') return 'guest'
  if (['ordering', 'checkout', 'orders', 'lockers', 'commissions', 'reservations', 'approvals', 'shop_staff', 'shop_menu', 'shop_recipe', 'shop_soldout', 'shop_time_window', 'shop_tables', 'shop_rules', 'shop_members', 'shop_promos'].includes(s.subScreen)) return s.subScreen
  if (s.tab === 'dashboard' && s.role === 'boss') return 'dashboard'
  if (s.tab === 'dashboard') return isQuickOrderMode.value ? 'quick_ordering' : 'tables'
  if (s.tab === 'tables') return isQuickOrderMode.value ? 'quick_ordering' : 'tables'
  if (s.tab === 'workbench') return 'workbench'
  if (s.tab === 'orders') return 'orders'
  return 'more'
})
// 0.6.4 全机型适配：右上角微信胶囊在哪、多高，底部安全区多高，屏幕算窄、算矮还是算长，在这里量一次，
// 写成"手机框"身上的几个变量和类名，各页的顶行、底部留白、按机型分档的样式都认它们（样式在 k63.css，母本的 .phone-frame.dev-xxx）：
//   --cap-top  胶囊顶边离内容区顶边多远（固定 5：内容区的起点就是按胶囊顶边往上 5 定的，见 headH）
//   --cap-h 胶囊多高    --cap-right 顶行右边要让出多宽（胶囊左边再留 8）
//   --safe-b   底部安全区（最少 12）
//   dev-narrow 宽不到 376（三星 S25 的 360、iPhone SE）  dev-compact 高不到 740  dev-tall 高 850 以上
// 对照页（fake）和量不到的时候什么都不写，样式里各有默认值
let frameVars = ''
const frameCls = ref('')
// 内容区上面空多高。量到胶囊就按胶囊的顶边定（往上 5）：安卓上胶囊顶边会比状态栏底边还高一两个像素，按状态栏算会差 2 像素；量不到才按状态栏的高
let fixedHeadH: number | null = null
let capBottom = 0
// #ifdef MP-WEIXIN
if (!props.fake) {
  try {
    const w: any = (uni as any).getWindowInfo ? (uni as any).getWindowInfo() : uni.getSystemInfoSync()
    const r: any = uni.getMenuButtonBoundingClientRect()
    if (r && r.width > 0 && r.height > 0 && w.windowWidth > 0) {
      fixedHeadH = Math.max(0, Math.round(r.top) - 5)
      capBottom = Math.round(r.bottom)
      frameVars += `--cap-top:5px;--cap-h:${Math.round(r.height)}px;--cap-right:${Math.round(w.windowWidth - r.left + 8)}px;`
    }
    const safeB = w.safeArea && w.screenHeight ? Math.max(0, Math.round(w.screenHeight - w.safeArea.bottom)) : 0
    frameVars += `--safe-b:${Math.max(12, safeB)}px;`
  } catch (e) {}
}
// #endif
let isH5 = false
// #ifdef H5
// 真·小程序同源网页评审台（studio-live.html iframe 内）：与微信真机保持一致的状态栏与右上胶囊安全区
isH5 = true
if (!props.fake && typeof window !== 'undefined' && window.self !== window.top) {
  fixedHeadH = 40
  capBottom = 75
  frameVars += '--cap-top:5px;--cap-h:30px;--cap-right:104px;--safe-b:16px;'
}
// #endif
const headH = computed(() => (fixedHeadH !== null ? fixedHeadH : props.top || 0))
const toastTop = computed(() => (capBottom > 0 ? capBottom + 8 : headH.value + 14))
// 手机浏览器（H5）里 100vh 会把浏览器顶部地址栏算进去，导致底部导航栏被顶出屏外；优先读取实时可视高度（含软键盘 visualViewport），拿不到才用 100dvh 兜底，小程序保持 100vh 不动
const shellH = ref(isH5 ? '100dvh' : '100vh')
// 按屏幕分档：哪个端都分（网页版的对照页拿浏览器窗口当屏幕）
const syncFrameCls = () => {
  try {
    const w: any = (uni as any).getWindowInfo ? (uni as any).getWindowInfo() : uni.getSystemInfoSync()
    const ww = typeof window !== 'undefined' && window.innerWidth ? window.innerWidth : w.windowWidth
    const wh = typeof window !== 'undefined' && window.innerHeight ? window.innerHeight : w.windowHeight
    // #ifdef H5
    if (typeof window !== 'undefined') {
      const vh = window.visualViewport && window.visualViewport.height > 0 ? window.visualViewport.height : window.innerHeight
      shellH.value = vh > 0 ? Math.round(vh) + 'px' : '100dvh'
    }
    // #endif
    frameCls.value = [ww <= 375 ? 'dev-narrow' : '', wh < 740 ? 'dev-compact' : '', wh >= 850 ? 'dev-tall' : ''].filter(Boolean).join(' ')
  } catch (e) {}
}
syncFrameCls()
// #ifdef H5
onMounted(() => {
  if (typeof window === 'undefined') return
  window.addEventListener('resize', syncFrameCls)
  if (window.visualViewport) window.visualViewport.addEventListener('resize', syncFrameCls)
})
onUnmounted(() => {
  if (typeof window === 'undefined') return
  window.removeEventListener('resize', syncFrameCls)
  if (window.visualViewport) window.visualViewport.removeEventListener('resize', syncFrameCls)
})
// #endif
const shellStyle = computed(() =>
  frameVars +
  `position: relative; height: ${shellH.value}; overflow: hidden; background: linear-gradient(180deg, #0d090c 0%, #07070a 22%, #060609 100%)`
)
const hasNav = computed(() => ['dashboard', 'tables', 'quick_ordering', 'workbench', 'more'].includes(screen.value))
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

    <view class="relative z-10 flex-1 flex flex-col overflow-hidden">
      <GuestView v-if="screen === 'guest'" />
      <OrderingView v-else-if="screen === 'ordering' || screen === 'quick_ordering'" :quick-mode="screen === 'quick_ordering'" />
      <CheckoutView v-else-if="screen === 'checkout'" />
      <LockersView v-else-if="screen === 'lockers'" />
      <CommissionsView v-else-if="screen === 'commissions'" />
      <ReservationsView v-else-if="screen === 'reservations'" />
      <ShopStaffView v-else-if="screen === 'shop_staff'" />
      <ShopMenuView v-else-if="screen === 'shop_menu'" />
      <ShopRecipeView v-else-if="screen === 'shop_recipe'" />
      <ShopSoldoutView v-else-if="screen === 'shop_soldout'" />
      <ShopTimeWindowView v-else-if="screen === 'shop_time_window'" />
      <ShopTablesView v-else-if="screen === 'shop_tables'" />
      <ShopRulesView v-else-if="screen === 'shop_rules'" />
      <ShopMembersView v-else-if="screen === 'shop_members'" />
      <ShopPromosView v-else-if="screen === 'shop_promos'" />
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
