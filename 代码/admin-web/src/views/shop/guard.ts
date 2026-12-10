// 店铺后台的门禁（2026-11-30 整改 B 重写）。
// 1. 店铺账号只进店铺后台：点到不是 /shop 下的页面，一律送回店铺后台。这样店铺的人永远看不到底座自带的那些菜单。
//    平台管理员不受影响（平台后台做好之前，他们还用底座的页面）。
// 2. 每次进店铺后台的页面都重取一次"我是谁"（后台换页不频繁，换来的是：店主改了权限、平台开关了模块，下一次点就对）。
//    取到的放在 shopMe 里，外框（ShopLayout）provide 给各页，各页直接用，不用再等。
// 3. 谁能进哪一页写在 router/modules/remaining.ts 每一页的 meta.need 上，算法只在 allows() 这一处。
//    进不了的页送到第一个能进的页（顺序就是 remaining.ts 里 /shop 下面的顺序，也是导航的顺序）；一个都进不了的送到"没有权限"页。
// 4. 要求改密码的（店主或店长给他建了账号、重设了密码），先送到 /shop/password，改完才能进别的页。
//    /shop/password 是一条单独的路由，不套外框。不送回 /login：底座的守卫（permission.ts，比这里先执行）
//    会把已登录的人从 /login 送回首页，首页又被这里送回店铺后台，来回跳成死循环。
// 5. 平台进店（readOnly）哪一页都能进，各页只显示、不能改。
// 注意：这只是界面上的引导，不是安全边界。真正管"谁能看、谁能改"的是后端。
import { ref } from 'vue'
import type { RouteLocationNormalized } from 'vue-router'
import router from '@/router'
import { getAccessToken } from '@/utils/auth'
import { useUserStoreWithOut } from '@/store/modules/user'
import { getMe, type Me } from '@/api/bar'

/** 记在浏览器里的身份：platform 平台管理员，shop 店铺的人 */
export const KIND_KEY = 'barpos-kind'

/**
 * 一页要什么才能进（写在路由的 meta.need 上）：
 * admin 店主或岗位开了"后台管理"；promo 开通了预设优惠，店主或开了"建优惠"；
 * books 开通了业绩和提成，店主或开了"看账和提成"；owner 只有店主。不写的人人能进。
 */
export type Need = 'admin' | 'promo' | 'books' | 'owner'

export const PASSWORD_PATH = '/shop/password'
export const NONE_PATH = '/shop/none'
/** 改密码那一页的路由名（remaining.ts 里跟 /shop 平级的那一条） */
const PASSWORD_ROUTE = 'ShopPassword'
/** 店铺后台外框那一条路由的名字，各页是它下面的子路由 */
const SHOP_ROUTE = 'Shop'

const emptyMe = (): Me => ({ shopId: 0, shopName: '', userId: 0, nickname: '', owner: false })

/** "我是谁"：门禁每次进店铺后台的页面之前取一次，外框和各页都用这一份 */
export const shopMe = ref<Me>(emptyMe())

// 刚取过的（1 秒以内）直接用，同时发的几次只取一次。
// 为的是一次跳转里连着几下送来送去（底座首次加载完会把同一页再跳一次；进不了的页再送一次）不重复去取；
// 人点下一页总要隔上一会儿，到时候照样重取。
const FRESH_MS = 1000
let loadedAt = 0
let pending: Promise<Me> | undefined
let seq = 0

/** 取"我是谁"，放进 shopMe。force：不管刚取没取过，都重取（比如刚改完密码） */
export const loadShopMe = (force = false): Promise<Me> => {
  if (!force && pending) return pending
  if (!force && shopMe.value.shopId && Date.now() - loadedAt < FRESH_MS)
    return Promise.resolve(shopMe.value)
  const mine = ++seq
  const p = getMe().then(
    (me) => {
      // 只认最后一次发出去的：先发的晚回来，不能盖掉后发的
      if (mine === seq) {
        shopMe.value = me
        loadedAt = Date.now()
        pending = undefined
      }
      return me
    },
    (e) => {
      if (mine === seq) {
        loadedAt = 0
        pending = undefined
      }
      throw e
    }
  )
  pending = p
  return p
}

const clearShopMe = () => {
  seq++
  pending = undefined
  loadedAt = 0
  if (shopMe.value.shopId) shopMe.value = emptyMe()
}

/** 这个人能不能进要 need 的那一页 */
export const allows = (me: Me, need?: Need): boolean => {
  if (!need) return true
  const p = me.perms
  const ro = !!me.readOnly
  const on = (module: string) => !!me.modules?.includes(module)
  switch (need) {
    case 'admin':
      return ro || me.owner || !!p?.canAdmin
    case 'promo':
      return on('promo') && (ro || me.owner || !!p?.canPromo)
    case 'books':
      return on('perf') && (ro || me.owner || !!p?.canSeeBooks)
    case 'owner':
      return ro || me.owner
    default:
      return false
  }
}

/** 这一页上能不能改：不是平台进店，而且这一页他能进。酒单、桌台用 'admin'，门店设置、提成规则用 'owner' */
export const canEdit = (me: Me, need: Need): boolean => !me.readOnly && allows(me, need)

export interface ShopPage {
  path: string
  /** 导航上的名字 */
  title: string
  need: Need
}

/** 店铺后台的各页（不含"没有权限"页），按导航的顺序：就是 remaining.ts 里 /shop 下面的顺序 */
export const shopPages = (): ShopPage[] => {
  const shop = router.options.routes.find((r) => r.name === SHOP_ROUTE)
  return (shop?.children || []).flatMap((c) =>
    c.meta?.need
      ? [{ path: `/shop/${c.path}`, title: String(c.meta.title || ''), need: c.meta.need as Need }]
      : []
  )
}

/** 第一个能进的页；一个都进不了，就是"没有权限"页 */
export const firstAllowed = (me: Me): string =>
  shopPages().find((p) => allows(me, p.need))?.path ?? NONE_PATH

/** 退出登录，回登录页。退出接口失败也照样清掉本地的登录状态（loginOut 自己会清） */
export const logoutShop = async () => {
  localStorage.removeItem(KIND_KEY)
  try {
    await useUserStoreWithOut().loginOut()
  } catch {
    // 照样回登录页
  }
  window.location.href = '/login'
}

const inShop = (path: string) => path === '/shop' || path.startsWith('/shop/')

/**
 * 按"我是谁"定店铺后台的这一页能不能进：能进回 true，不能进回该去的地址。门禁用它，外框补取到"我是谁"之后也用它
 * 1. 改密码那一页谁都能进；2. 要求改密码的，先去改密码；3. "没有权限"页：有能进的页就去那一页；
 * 4. /shop 下没有这一页（地址打错）：去第一个能进的页，不给他看底座的 404；5. 平台进店哪一页都能进；6. 按 meta.need 算
 */
export const decide = (
  me: Me,
  to: Pick<RouteLocationNormalized, 'name' | 'path' | 'matched' | 'meta'>
): true | string => {
  if (to.name === PASSWORD_ROUTE) return true
  if (me.mustChangePassword) return PASSWORD_PATH
  const first = firstAllowed(me)
  if (to.path === NONE_PATH) return first === NONE_PATH ? true : first
  if (!to.matched.some((r) => r.name === SHOP_ROUTE)) return first
  return me.readOnly || allows(me, to.meta.need as Need | undefined) ? true : first
}

router.beforeEach(async (to) => {
  if (!getAccessToken()) {
    localStorage.removeItem(KIND_KEY)
    clearShopMe()
    return true // 没登录的，交给模板自己的守卫送去登录页
  }
  if (to.path === '/login') return true

  // 不是店铺后台的页面：平台账号照常，店铺账号送回店铺后台（落到哪一页，下面再定）
  if (!inShop(to.path)) {
    let kind = localStorage.getItem(KIND_KEY)
    if (!kind) {
      try {
        kind = (await loadShopMe()).platform ? 'platform' : 'shop'
        localStorage.setItem(KIND_KEY, kind)
      } catch {
        return true
      }
    }
    return kind === 'shop' ? { path: '/shop', replace: true } : true
  }

  // 店铺后台的页面：先重取"我是谁"
  let me: Me
  try {
    me = await loadShopMe()
  } catch {
    // 取不到（断网、服务停了，接口那边已经弹过错）：取到过就照上一次的算；一次都没取到就先放行，外框挂上以后会再取
    if (!shopMe.value.shopId) return true
    me = shopMe.value
  }
  if (!localStorage.getItem(KIND_KEY))
    localStorage.setItem(KIND_KEY, me.platform ? 'platform' : 'shop')
  const go = decide(me, to)
  return go === true ? true : { path: go, replace: true }
})
