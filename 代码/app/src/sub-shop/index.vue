<script setup lang="ts">
// 门店后台独立分包宿主页（配合 pages.json preloadRule 后台静默预下载，实现 0 延时切屏与主包 ~365 KB 瘦身）
import { computed, ref, watch } from 'vue'
import { onHide, onLoad, onShow, onUnload } from '@dcloudio/uni-app'
import { state as coreState, ui, closeOverlay, showToast } from '../v62/core'
import { useShellFrame } from '../v62/useShellFrame'
import { shopNav, isShopScreen, isShopOverlay, closeShopScreen, releaseShopNavLock, isShopNavInFlight } from '../v62/shopBridge'
import {
  live,
  shopCan,
  shopCanModule,
  shopIsOwner,
  shopCanPromo,
  shopMemberOn,
  shopPresetReadable,
  loadShopStaff,
  loadShopMenu,
  loadShopCategories,
  loadShopPromoGoods,
  loadShopRecipes,
  loadShopTimeWindows,
  loadShopTables,
  loadShopRules,
  loadShopWaiterFixed,
  loadShopMembers,
  loadShopPromos,
} from './shopLive'
import ShopOverlayHost from './ShopOverlayHost.vue'
import ShopStaffView from './views/ShopStaffView.vue'
import ShopMenuView from './views/ShopMenuView.vue'
import ShopCategoryView from './views/ShopCategoryView.vue'
import ShopPromoGoodsView from './views/ShopPromoGoodsView.vue'
import ShopRecipeView from './views/ShopRecipeView.vue'
import ShopTimeWindowView from './views/ShopTimeWindowView.vue'
import ShopTablesView from './views/ShopTablesView.vue'
import ShopRulesView from './views/ShopRulesView.vue'
import ShopWaiterFixedView from './views/ShopWaiterFixedView.vue'
import ShopMembersView from './views/ShopMembersView.vue'
import ShopPromosView from './views/ShopPromosView.vue'

const top = Number((((uni as any).getWindowInfo ? (uni as any).getWindowInfo() : uni.getSystemInfoSync()).statusBarHeight) || 0)
const { frameCls, headH, toastTop, shellStyle } = useShellFrame({ top: () => top })

// mounted 与 pageActive 分离：选图/切后台触发 onHide 时保持 mounted=true，绝不卸载 ShopDrinkSheet 等弹窗丢失表单草稿
// 实例私有屏名与所有权隔离：绝不让退场/被抢占旧实例跟着全局 shopNav.screen 闪切脏视图或双挂弹层
const mounted = ref(false)
const standaloneOverlay = ref(false)
const myScreen = ref('')
const myOwnerIdRef = ref(0)
let backInFlight = false
let backResetTimer: any = null
let myOwnerId = 0

const isCurrentOwner = computed(() => myOwnerIdRef.value > 0 && shopNav.ownerId === myOwnerIdRef.value)
const isExitingSelf = computed(() => (isCurrentOwner.value && shopNav.exiting) || (myOwnerIdRef.value > 0 && !isCurrentOwner.value))

function isSelfOnTop(): boolean {
  const pages = typeof getCurrentPages === 'function' ? getCurrentPages() : []
  const topPage: any = pages.length ? pages[pages.length - 1] : null
  const topRoute = String((topPage && (topPage.route || (topPage.$page && topPage.$page.fullPath))) || '').replace(/^\//, '').split('?')[0]
  const topOid = Number(
    (topPage && topPage.options && topPage.options.oid) ||
    (topPage && topPage.$page && topPage.$page.options && topPage.$page.options.oid) ||
    0,
  )
  return topRoute === 'sub-shop/index' && topOid === myOwnerId
}

function clearBackLock() {
  backInFlight = false
  if (backResetTimer) {
    clearTimeout(backResetTimer)
    backResetTimer = null
  }
}

function leaveBack() {
  if (backInFlight || (shopNav.ownerId === myOwnerId && shopNav.exiting)) return
  backInFlight = true
  if (backResetTimer) clearTimeout(backResetTimer)
  backResetTimer = setTimeout(() => { backInFlight = false; backResetTimer = null }, 2000)
  mounted.value = false
  if (shopNav.ownerId === myOwnerId) shopNav.exiting = true
  const pages = typeof getCurrentPages === 'function' ? getCurrentPages() : []
  if (pages.length > 1) {
    uni.navigateBack({
      delta: 1,
      fail: () => {
        if (shopNav.ownerId === myOwnerId || !isShopNavInFlight()) {
          uni.reLaunch({
            url: '/pages/live62/index',
            fail: () => {
              clearBackLock()
              if (shopNav.ownerId === myOwnerId) shopNav.exiting = false
            },
          })
        } else {
          clearBackLock()
        }
      },
    })
  } else {
    if (shopNav.ownerId === myOwnerId || !isShopNavInFlight()) {
      uni.reLaunch({
        url: '/pages/live62/index',
        fail: () => {
          clearBackLock()
          if (shopNav.ownerId === myOwnerId) shopNav.exiting = false
        },
      })
    } else {
      clearBackLock()
    }
  }
}

function canReadMember(): boolean {
  return shopIsOwner() || shopPresetReadable()
}

function checkPermForScreen(sc: string): boolean {
  if (!live.on) {
    showToast('请先登录门店账号', true)
    return false
  }
  if (sc === 'shop_members') {
    if ((coreState as any)._shopMembersTab === 'levels') {
      if (!shopMemberOn() || !shopCanModule('member_card')) {
        ;(coreState as any)._shopMembersTab = 'list'
        showToast('当前职位无权查看会员等级设置', true)
        return false
      }
      return true
    }
    if (!canReadMember()) { showToast('无权限查看会员列表或未开通会员储值', true); return false }
    return true
  }
  if (sc === 'shop_promos') {
    if (!shopCanPromo()) { showToast('活动折扣需要店主或建优惠权限', true); return false }
    return true
  }
  if (sc === 'shop_waiter_fixed') {
    if (!shopIsOwner()) { showToast('提成规则仅店主可管理', true); return false }
    return true
  }
  if (sc === 'shop_rules') {
    const mode = (coreState as any)._shopRulesMode || 'all'
    if (mode === 'comm') {
      if (!shopIsOwner()) { showToast('提成规则仅店主可管理', true); return false }
      return true
    }
    if (!shopCanModule('voucher', 'topup')) { showToast('当前职位暂无此模块权限', true); return false }
    return true
  }
  const modMap: Record<string, string[]> = {
    shop_staff: ['staff_mgr'],
    shop_menu: ['goods'],
    shop_category: ['category'],
    shop_promo_goods: ['promo_goods'],
    shop_recipe: ['recipe'],
    shop_time_window: ['time_window'],
    shop_tables: ['table_mgr', 'qr_order'],
  }
  const mods = modMap[sc]
  const allowed = mods ? shopCanModule(...mods) : shopCan()
  if (!allowed) {
    showToast('当前职位暂无此模块权限', true)
    return false
  }
  return true
}

function checkPermForOverlay(ovName: string): boolean {
  if (!live.on) {
    showToast('请先登录门店账号', true)
    return false
  }
  if (ovName === 'MemberIssueCouponModal') {
    if (!shopMemberOn() || !shopCanModule('member_coupon')) { showToast('当前职位暂无会员发券权限', true); return false }
    return true
  }
  if (ovName === 'ShopTierSheet' || ovName === 'ShopSpecialSheet') {
    if (!shopIsOwner()) { showToast('该设置仅店主可管理', true); return false }
    return true
  }
  if (ovName === 'ShopCouponSheet') {
    if (!shopCanModule('voucher')) { showToast('当前职位暂无礼券设置权限', true); return false }
    return true
  }
  if (ovName === 'ShopOpenGiftSheet') {
    if (!shopCanModule('table_mgr', 'open_gift')) { showToast('当前职位暂无开台例送管理权限', true); return false }
    return true
  }
  if (ovName === 'ShopDrinkSheet') {
    if (!shopCanModule('goods')) { showToast('当前职位暂无商品管理权限', true); return false }
    return true
  }
  if (ovName === 'ShopTableSheet') {
    if (!shopCanModule('table_mgr')) { showToast('当前职位暂无桌台管理权限', true); return false }
    return true
  }
  if (ovName === 'ShopTablePosterSheet') {
    if (!shopCanModule('qr_order', 'table_mgr')) { showToast('当前职位暂无桌台码权限', true); return false }
    return true
  }
  if (ovName === 'ShopStaffSheet') {
    if (!shopCanModule('staff_mgr')) { showToast('当前职位暂无员工管理权限', true); return false }
    return true
  }
  if (!shopCan()) {
    showToast('当前职位暂无此模块权限', true)
    return false
  }
  return true
}

function triggerLoadForScreen(sc: string) {
  if (sc === 'shop_staff') loadShopStaff()
  else if (sc === 'shop_menu') loadShopMenu()
  else if (sc === 'shop_category') loadShopCategories()
  else if (sc === 'shop_promo_goods') loadShopPromoGoods()
  else if (sc === 'shop_recipe') loadShopRecipes()
  else if (sc === 'shop_time_window') loadShopTimeWindows()
  else if (sc === 'shop_tables') loadShopTables()
  else if (sc === 'shop_rules') loadShopRules()
  else if (sc === 'shop_waiter_fixed') loadShopWaiterFixed()
  else if (sc === 'shop_members') loadShopMembers()
  else if (sc === 'shop_promos') loadShopPromos()
}

onLoad((q: any) => {
  clearBackLock()
  const qOid = Number(q && q.oid)
  // 拦截过期旧实例：绝不触碰新实例共享状态/弹窗；仅在无新导航在途且栈顶精确为自身 oid 时退栈，否则待 onShow 自愈退场
  if (qOid > 0 && qOid < shopNav.ownerId) {
    myOwnerId = qOid
    myOwnerIdRef.value = qOid
    mounted.value = false
    if (!isShopNavInFlight() && isSelfOnTop()) leaveBack()
    return
  }
  myOwnerId = qOid > 0 ? qOid : ++shopNav.ownerId
  myOwnerIdRef.value = myOwnerId
  if (shopNav.ownerId < myOwnerId) shopNav.ownerId = myOwnerId
  releaseShopNavLock(myOwnerId)
  shopNav.pageMounted = true
  shopNav.exiting = false
  const qOverlay = String((q && q.overlay) || '')
  const qScreen = qOverlay ? '' : String((q && q.screen) || shopNav.screen || '')

  if (qScreen && isShopScreen(qScreen)) {
    standaloneOverlay.value = false
    // 清理上一轮侧滑返回可能残留的分包弹层，彻底杜绝幽灵弹窗盖在新管店页顶部
    const staleOv: any = (ui as any).overlay
    if (staleOv && isShopOverlay(staleOv.name)) closeOverlay()
    if (!checkPermForScreen(qScreen)) {
      shopNav.screen = ''
      myScreen.value = ''
      leaveBack()
      return
    }
    shopNav.screen = qScreen
    myScreen.value = qScreen
    mounted.value = true
    shopNav.pageActive = true
    triggerLoadForScreen(qScreen)
    return
  }

  if (qOverlay && isShopOverlay(qOverlay)) {
    standaloneOverlay.value = true
    const ov: any = (ui as any).overlay
    // H5 刷新或内存桥未就绪导致无目标弹窗时直接安全退回，杜绝空黑屏死局
    if (!ov || ov.name !== qOverlay || !checkPermForOverlay(qOverlay)) {
      if (ov && isShopOverlay(ov.name)) closeOverlay()
      leaveBack()
      return
    }
    shopNav.screen = ''
    myScreen.value = ''
    mounted.value = true
    shopNav.pageActive = true
    return
  }

  leaveBack()
})

onShow(() => {
  if (backInFlight || (shopNav.ownerId === myOwnerId && shopNav.exiting)) return
  if (shopNav.ownerId !== myOwnerId) {
    if (!isShopNavInFlight()) leaveBack()
    return
  }
  if (!live.on) {
    leaveBack()
    return
  }
  if (shopNav.screen) {
    if (!isShopScreen(shopNav.screen) || !checkPermForScreen(shopNav.screen)) {
      shopNav.screen = ''
      leaveBack()
      return
    }
  } else if (standaloneOverlay.value) {
    const ov: any = (ui as any).overlay
    if (!ov || !isShopOverlay(ov.name) || !checkPermForOverlay(ov.name)) {
      if (ov && isShopOverlay(ov.name)) closeOverlay()
      leaveBack()
      return
    }
  } else {
    leaveBack()
    return
  }
  const wasMounted = mounted.value
  mounted.value = true
  shopNav.pageMounted = true
  shopNav.pageActive = true
  if (wasMounted && myScreen.value === 'shop_menu') {
    loadShopMenu()
  }
})

onHide(() => {
  // 仅更新前台态，严禁把 mounted 置 false 卸载分包内编辑弹层（防选图/切微信丢表单）
  if (shopNav.ownerId === myOwnerId) shopNav.pageActive = false
})

onUnload(() => {
  clearBackLock()
  mounted.value = false
  // 仅清理属于本宿主实例的共享状态，防极端双压栈时误踩另一实例
  if (shopNav.ownerId === myOwnerId) {
    shopNav.pageActive = false
    shopNav.pageMounted = false
    shopNav.exiting = false
    shopNav.screen = ''
    shopNav.history = []
    const ov: any = (ui as any).overlay
    if (ov && isShopOverlay(ov.name)) closeOverlay()
  }
})

// 分包内原地切换屏时白名单与权限复核并自动拉取目标屏数据
watch(
  () => shopNav.seq,
  () => {
    if (!mounted.value || backInFlight || shopNav.ownerId !== myOwnerId || shopNav.exiting) return
    if (shopNav.screen) {
      if (!isShopScreen(shopNav.screen)) {
        closeShopScreen()
        return
      }
      standaloneOverlay.value = false
      if (!checkPermForScreen(shopNav.screen)) {
        if (myScreen.value && isShopScreen(myScreen.value)) {
          if (shopNav.history.length > 0 && shopNav.history[shopNav.history.length - 1] === myScreen.value) {
            shopNav.history.pop()
          }
          shopNav.screen = myScreen.value
        } else {
          closeShopScreen()
        }
        return
      }
      myScreen.value = shopNav.screen
      triggerLoadForScreen(shopNav.screen)
    }
  },
)

// 滞后过期实例自愈：等待新导航在途结束后，若自身仍卡在栈顶且已过期（无论是否已 mounted）立即自动退栈
watch(
  () => shopNav.navInFlight,
  (inFlight) => {
    if (inFlight || backInFlight) return
    if (myOwnerId > 0 && myOwnerId !== shopNav.ownerId && isSelfOnTop()) {
      leaveBack()
    }
  },
)

// 独立弹窗直达模式（工作台直接打开 MemberIssueCouponModal）：仅在前台活跃态响应关闭退回 live62（后台态留待 onShow 接管）
watch(
  () => (ui as any).overlay,
  (val) => {
    if (!mounted.value || backInFlight || shopNav.ownerId !== myOwnerId || shopNav.exiting || !shopNav.pageActive) return
    if (standaloneOverlay.value && !shopNav.screen && (!val || !isShopOverlay(val.name))) {
      leaveBack()
    }
  },
)
</script>

<template>
  <view class="v62">
    <view class="flex flex-col" :class="frameCls" :style="shellStyle">
      <view class="vapor-horizon"></view>
      <view class="k63-side-glow-left"></view>
      <view class="k63-side-glow-right"></view>
      <view class="shrink-0" :style="`height: ${headH}px`"></view>

      <view v-if="mounted" class="relative z-10 flex-1 flex flex-col overflow-hidden" :class="isExitingSelf ? 'pointer-events-none' : ''">
        <ShopStaffView v-if="myScreen === 'shop_staff'" />
        <ShopMenuView v-else-if="myScreen === 'shop_menu'" />
        <ShopCategoryView v-else-if="myScreen === 'shop_category'" />
        <ShopPromoGoodsView v-else-if="myScreen === 'shop_promo_goods'" />
        <ShopRecipeView v-else-if="myScreen === 'shop_recipe'" />
        <ShopTimeWindowView v-else-if="myScreen === 'shop_time_window'" />
        <ShopTablesView v-else-if="myScreen === 'shop_tables'" />
        <ShopRulesView v-else-if="myScreen === 'shop_rules'" />
        <ShopWaiterFixedView v-else-if="myScreen === 'shop_waiter_fixed'" />
        <ShopMembersView v-else-if="myScreen === 'shop_members'" />
        <ShopPromosView v-else-if="myScreen === 'shop_promos'" />
      </view>
      <!-- 与 Shell.vue 保持一致的底部常驻安全区占位，防全面屏手势条顶贴底部操作钮 -->
      <view class="relative z-20 shrink-0 k64-nav-pad"></view>

      <view class="absolute inset-0 z-40 pointer-events-none">
        <ShopOverlayHost :active="mounted && isCurrentOwner && !isExitingSelf" />
      </view>

      <view
        id="toast-bar"
        class="absolute top-12 left-1/2 -translate-x-1/2 z-50 px-3.5 py-2 rounded-2xl bg-[#181820]/95 border border-white/[0.14] shadow-2xl text-[11px] text-[#F3F4F8] pointer-events-none transition-all duration-200 flex items-center gap-2"
        :style="`top: ${toastTop}px;width: max-content; max-width: 88%; white-space: normal; word-break: break-word; line-height: 1.35;` + (ui.toast.on ? 'opacity: 1; transform: translate(-50%, 0)' : ui.toast.ever ? 'opacity: 0; transform: translate(-50%, -6px)' : 'opacity: 0')"
      >
        <view class="w-1.5 h-1.5 rounded-full shrink-0" :class="ui.toast.alert ? 'bg-[#C4253D]' : 'bg-[#E5E8F0]'"></view>
        <text>{{ ui.toast.msg }}</text>
      </view>
    </view>
  </view>
</template>
