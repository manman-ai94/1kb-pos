// 主包 ↔ sub-shop 分包之间的轻量导航与弹窗桥接（零业务重依赖，杜绝主包引入 sub-shop 代码）
import { reactive } from 'vue'
import { ui, openOverlay, closeOverlay } from './core'
import { onLeaveLive } from './live/shared'

export const SUB_SHOP_SCREENS = [
  'shop_staff',
  'shop_menu',
  'shop_category',
  'shop_promo_goods',
  'shop_recipe',
  'shop_time_window',
  'shop_tables',
  'shop_rules',
  'shop_waiter_fixed',
  'shop_members',
  'shop_promos',
] as const

export const SUB_SHOP_OVERLAYS = new Set<string>([
  'ShopStaffSheet',
  'ShopDrinkSheet',
  'ShopTableSheet',
  'ShopTierSheet',
  'ShopCouponSheet',
  'ShopSpecialSheet',
  'ShopTablePosterSheet',
  'ShopOpenGiftSheet',
  'MemberTxnModal',
  'MemberIssueCouponModal',
])

export function isShopScreen(screen?: string | null): boolean {
  return !!(screen && (SUB_SHOP_SCREENS as readonly string[]).includes(screen))
}

export function isShopOverlay(name?: string | null): boolean {
  return !!(name && SUB_SHOP_OVERLAYS.has(name))
}

export const shopNav = reactive({
  /** 当前在 sub-shop/index.vue 中显示的管店屏幕名（'' 表示独立弹窗直达模式） */
  screen: '' as string,
  /** 管店页内二级跳转返回栈（原地切换不叠加微信小程序 10 页栈） */
  history: [] as string[],
  /** sub-shop/index.vue 当前是否处于前台可见状态 */
  pageActive: false,
  /** sub-shop/index.vue 是否存在于当前路由栈（onLoad=true / onUnload=false） */
  pageMounted: false,
  /** 退场锁：防快速连点返回连续触发多次 navigateBack 或在退场窗口原地切屏被 onUnload 抹掉 */
  exiting: false,
  /** 是否有 sub-shop 导航正在进行中（供滞后过期实例监听在途结束后自愈退栈） */
  navInFlight: false,
  /** 单调递增宿主实例令牌：双压栈极端情况下 onUnload 仅清理属于自己的状态，绝不误踩新实例 */
  ownerId: 0,
  /** 每次打开独立弹窗或切屏递增，驱动分包页可靠触发数据加载 */
  seq: 0,
})

let navInFlight = false
let navInFlightOid = 0
let navBatchId = 0
let navFailsafeTimer: any = null

function clearNavLock() {
  navInFlight = false
  shopNav.navInFlight = false
  navInFlightOid = 0
  if (navFailsafeTimer) {
    clearTimeout(navFailsafeTimer)
    navFailsafeTimer = null
  }
}

function armNavLock(oid: number): number {
  clearNavLock()
  navInFlight = true
  shopNav.navInFlight = true
  navInFlightOid = oid
  const batch = ++navBatchId
  navFailsafeTimer = setTimeout(() => {
    if (navBatchId === batch) {
      navInFlight = false
      shopNav.navInFlight = false
      navInFlightOid = 0
    }
    navFailsafeTimer = null
  }, 10000)
  return batch
}

export function isShopNavInFlight(): boolean {
  return navInFlight
}

/** 由 sub-shop/index.vue 的 onLoad 在确认实例归属后调用，彻底堵死 navigateTo.complete → onLoad 之间的双压栈空窗 */
export function releaseShopNavLock(oid: number) {
  if (navInFlight && navInFlightOid === oid) {
    clearNavLock()
  }
}

function pageRouteOf(p: any): string {
  return String((p && (p.route || (p.$page && p.$page.fullPath))) || '').replace(/^\//, '').split('?')[0]
}

function hasSubShopInStack(): boolean {
  if (typeof getCurrentPages !== 'function') return shopNav.pageMounted
  const pages = getCurrentPages()
  return !!(pages && pages.some((p: any) => pageRouteOf(p) === 'sub-shop/index'))
}

function isSubShopOnTop(): boolean {
  if (!shopNav.pageMounted || shopNav.exiting) return false
  if (typeof getCurrentPages !== 'function') return shopNav.pageActive
  const pages = getCurrentPages()
  if (!pages || !pages.length) return false
  return pageRouteOf(pages[pages.length - 1]) === 'sub-shop/index'
}

function closeShopOverlayIfAny() {
  const ov: any = (ui as any).overlay
  if (ov && isShopOverlay(ov.name)) closeOverlay()
}

function rollbackNavFail(
  prevScreen: string,
  prevHistory: string[],
  prevExiting: boolean,
  prevOwnerId: number,
  failedOid: number,
  failedOverlay?: string,
  undoBeforeNav?: (() => void) | void,
) {
  if (typeof undoBeforeNav === 'function') undoBeforeNav()
  if (failedOverlay) {
    const ov: any = (ui as any).overlay
    if (ov && ov.name === failedOverlay) closeOverlay()
  }
  if (prevExiting || !shopNav.pageMounted || !hasSubShopInStack()) {
    shopNav.pageMounted = false
    shopNav.pageActive = false
    shopNav.exiting = false
    shopNav.screen = ''
    shopNav.history = []
    closeShopOverlayIfAny()
    clearNavLock()
    return
  }
  shopNav.screen = prevScreen
  shopNav.history = prevHistory
  shopNav.exiting = prevExiting
  if (shopNav.ownerId === failedOid) shopNav.ownerId = prevOwnerId
  clearNavLock()
}

export function resetShopNav() {
  clearNavLock()
  navBatchId++
  shopNav.screen = ''
  shopNav.history = []
  shopNav.pageActive = false
  shopNav.pageMounted = false
  shopNav.exiting = false
  shopNav.ownerId++
  closeShopOverlayIfAny()
}

onLeaveLive(resetShopNav)

/** 进入 sub-shop 分包中的某一管店页：白名单校验 + 在途锁防弱网双压栈 + 接受导航后才执行 beforeNav + 预分配 ownerId 防退场旧页误清 */
export function openSubShopScreen(screen: string, beforeNav?: () => (() => void) | void) {
  if (!isShopScreen(screen)) return
  if (isSubShopOnTop()) {
    closeShopOverlayIfAny()
    if (beforeNav) beforeNav()
    if (shopNav.screen && shopNav.screen !== screen) {
      shopNav.history.push(shopNav.screen)
    }
    shopNav.screen = screen
    shopNav.seq++
    return
  }
  if (navInFlight) return
  if (!hasSubShopInStack()) closeShopOverlayIfAny()
  const undoBeforeNav = beforeNav ? beforeNav() : undefined
  const prevScreen = shopNav.screen
  const prevHistory = shopNav.history.slice()
  const prevExiting = shopNav.exiting
  const prevOwnerId = shopNav.ownerId
  const oid = ++shopNav.ownerId
  const batch = armNavLock(oid)
  shopNav.screen = screen
  shopNav.history = []
  shopNav.exiting = false
  shopNav.seq++
  uni.navigateTo({
    url: '/sub-shop/index?screen=' + encodeURIComponent(screen) + '&oid=' + oid,
    fail: () => {
      if (navBatchId === batch) {
        rollbackNavFail(prevScreen, prevHistory, prevExiting, prevOwnerId, oid, undefined, undoBeforeNav)
      }
    },
  })
}

/** 从工作台直接打开归属于 sub-shop 的全屏弹窗（如 MemberTxnModal / MemberIssueCouponModal），内存桥直传 props 零 URL 截断 */
export function openSubShopOverlay(name: string, props: Record<string, any> = {}) {
  if (!isShopOverlay(name)) return
  if (isSubShopOnTop()) {
    openOverlay(name, props)
    return
  }
  if (navInFlight) return
  const prevScreen = shopNav.screen
  const prevHistory = shopNav.history.slice()
  const prevExiting = shopNav.exiting
  const prevOwnerId = shopNav.ownerId
  const oid = ++shopNav.ownerId
  const batch = armNavLock(oid)
  shopNav.screen = ''
  shopNav.history = []
  shopNav.exiting = false
  shopNav.seq++
  openOverlay(name, props)
  uni.navigateTo({
    url: '/sub-shop/index?overlay=' + encodeURIComponent(name) + '&oid=' + oid,
    fail: () => {
      if (navBatchId === batch) {
        rollbackNavFail(prevScreen, prevHistory, prevExiting, prevOwnerId, oid, name)
      }
    },
  })
}

/** sub-shop 内各管店页统一返回动作：有内部栈则清弹层并弹出，否则加退场锁原生返回（按 exitOid 守卫 fail 防误切新页） */
export function closeShopScreen() {
  closeShopOverlayIfAny()
  if (shopNav.history.length > 0) {
    shopNav.screen = shopNav.history.pop() || ''
    shopNav.seq++
    return
  }
  if (shopNav.exiting) return
  if (shopNav.pageMounted) {
    const exitOid = shopNav.ownerId
    shopNav.exiting = true
    setTimeout(() => {
      if (shopNav.ownerId === exitOid && shopNav.exiting) shopNav.exiting = false
    }, 2000)
    const pages = typeof getCurrentPages === 'function' ? getCurrentPages() : []
    if (pages.length > 1) {
      uni.navigateBack({
        delta: 1,
        fail: () => {
          if (shopNav.ownerId !== exitOid) return
          uni.reLaunch({
            url: '/pages/live62/index',
            fail: () => { if (shopNav.ownerId === exitOid) shopNav.exiting = false },
          })
        },
      })
    } else {
      uni.reLaunch({
        url: '/pages/live62/index',
        fail: () => { if (shopNav.ownerId === exitOid) shopNav.exiting = false },
      })
    }
  } else {
    shopNav.screen = ''
  }
}
