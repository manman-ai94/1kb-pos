// 这台设备：是手机还是平板、要不要排成平板的样子、顶上给状态栏留多高；还有"这台是我自己的"。
// 三端一份代码：认平板只看 uni.getSystemInfoSync() 里三端都有的屏幕、窗口尺寸，不用某一端才有的设备类型字段。
// 认出是平板只决定界面上先给店员版还是老板版（utils/session.ts 的 view），后端不认设备，照样按人给数。
import { reactive } from 'vue'

/** 屏幕短边到这么宽算平板（安卓的惯例）。手机横过来短边还是手机的宽度，不算；电脑浏览器打开网页版算 */
export const PAD_SHORT_SIDE = 600
/** 平板的窗口横着、而且宽到这么多，才排成平板的样子（左边竖导航、右边一整栏） */
export const WIDE_WIDTH = 900

export const device = reactive({
  /** 是不是平板：屏幕短边 ≥ 600。平板上一律先给店员版（吧台公用的），点了"这台是我自己的"才按权限给老板版 */
  pad: false,
  /** 排成平板的样子：平板，而且窗口横着、宽 ≥ 900。只管排版 */
  wide: false,
  /** 手机顶上给状态栏留的高度 */
  top: 14,
  /**
   * 小程序右上角有微信自己的胶囊按钮（⋯ 和关闭），标题那一行右边要让出这么宽，不然字和按钮会被它盖住、点不到
   * （2026-12-06 第一次在小程序里跑时，点单页右上角的"沽清"就被盖住了）。网页版、App 没有胶囊，是 0
   */
  capRight: 0,
  /**
   * 微信胶囊按钮的底边离屏幕顶多远。首页手机上标题右边的头像（"我的"）靠它躲开胶囊：离得太近就往下挪一点。
   * 网页版、App 没有胶囊，是 0
   */
  capBottom: 0
})

// 窗口尺寸变了（平板转屏、电脑上拉窗口）自己重算。挂的是单独一个函数，页面 offWindowResize(measure) 摘不掉它
const onResize = () => measure()
let watching = false

/** 量一下这台设备。页面在 onShow 里调一次就行；窗口尺寸变了这里自己会重算，页面不用再挂 onWindowResize */
export function measure() {
  try {
    const sys = uni.getSystemInfoSync()
    let short = Math.min(sys.screenWidth || 0, sys.screenHeight || 0)
    // #ifdef H5
    // 手机壳同源评审台（studio-live.html iframe 内）：按 iframe 视口宽高判手机，不拿 Mac/PC 显示器 screenWidth 误判成吧台公用平板
    if (typeof window !== 'undefined' && window.self !== window.top) {
      short = Math.min(window.innerWidth || sys.windowWidth || 0, window.innerHeight || sys.windowHeight || 0)
    }
    // #endif
    device.pad = short >= PAD_SHORT_SIDE
    device.wide = device.pad && sys.windowWidth > sys.windowHeight && sys.windowWidth >= WIDE_WIDTH
    device.top = (sys.statusBarHeight || 0) + 14
    let cap = 0
    let capBottom = 0
    // #ifdef MP
    try {
      const r = uni.getMenuButtonBoundingClientRect()
      if (r && r.left > 0 && sys.windowWidth > r.left) {
        cap = Math.ceil(sys.windowWidth - r.left) + 8
        capBottom = r.bottom > 0 ? Math.ceil(r.bottom) : 0
      }
    } catch {
      cap = 0
      capBottom = 0
    }
    // #endif
    device.capRight = cap
    device.capBottom = capBottom
  } catch {
    // 取不到尺寸：照手机排
  }
  if (!watching) {
    watching = true
    uni.onWindowResize?.(onResize)
  }
}
measure()

// ---------- 这台是我自己的 ----------
// 老板在自己的平板上点一下"这台是我自己的"，这台平板就按他的权限给老板版。
// 记在这台设备的本地存储里：{"店铺编号:账号编号": true}。按账号分开记，换一个人登录不沿用；退出登录不清（这是这台设备的事）。
// 清掉应用数据、微信清缓存之后要重新点一次。
// 内存里留一份跟存储一样的（own），界面读它，点了开关马上换版。

const OWN_KEY = 'barpos-own-device'
const ownKey = (shopId: number, userId: number) => `${shopId}:${userId}`

function readOwn(): Record<string, boolean> {
  try {
    const v = uni.getStorageSync(OWN_KEY)
    return v && typeof v === 'object' ? (v as Record<string, boolean>) : {}
  } catch {
    return {}
  }
}
const own = reactive<Record<string, boolean>>(readOwn())

/** 这个人有没有在这台设备上点过"这台是我自己的" */
export function isOwnDevice(shopId: number, userId: number): boolean {
  if (!shopId || !userId) return false
  return own[ownKey(shopId, userId)] === true
}

/** 记下或者去掉"这台是我自己的"，马上换版。现在登录的这个人也可以直接写 me.ownDevice = on（utils/session.ts），是同一件事 */
export function setOwnDevice(shopId: number, userId: number, on: boolean) {
  if (!shopId || !userId) return
  const k = ownKey(shopId, userId)
  if (on) own[k] = true
  else delete own[k]
  try {
    uni.setStorageSync(OWN_KEY, { ...own })
  } catch {
    // 存不进去：这一次照样换版，下次打开应用回到店员版
  }
}
