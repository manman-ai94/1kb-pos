// 屏幕方向，只管 App（安卓、苹果）。2026-12-01 用户定：手机锁竖屏；平板横竖都行，横过来就是定稿平板稿的样子。
// 横过来怎么排归 utils/device.ts 管（device.wide），这里只管转不转。
// 认平板跟界面是同一个规矩：屏幕短边 ≥ PAD_SHORT_SIDE，算法照 utils/device.ts 的 measure()，改一边要想着另一边。
// 小程序不横、网页版不管，都照原来：App.vue 只在 APP-PLUS 下才引这个文件，这里调 plus 的地方也包了条件编译。
//
// 做法（官方文档，2026-12-01 查）：
//   1. manifest.json 的 app-plus.screenOrientation 写了四个方向，那是"应用最多能转到哪些方向"。
//      https://uniapp.dcloud.net.cn/collocation/manifest-app.html
//   2. App 启动、回到前台时（App.vue 的 onLaunch、onShow）量一下屏幕短边：
//      手机调 plus.screen.lockOrientation('portrait-primary')，锁成正着的竖屏，关掉页面也一直有效；
//      平板调 plus.screen.unlockOrientation()，放开，回到 manifest 里写的四个方向。
//      https://www.html5plus.org/doc/zh_cn/device.html（plus.screen 那一节）
//   uni-app 自己没有锁方向的接口。pages.json 的 pageOrientation 在 App 上只在 manifest 没写 screenOrientation 时才拿来用，
//   而且分不出手机和平板，所以不用它。plus 只有安卓、苹果的 App 有，鸿蒙版没有，所以条件编译用 APP-PLUS，不用 APP。
//
// 窗口尺寸变了（折叠屏打开、合上）重新认一次：手机变平板就放开，平板变手机就锁竖。
// 手机上屏幕要是横过来了（锁被别处放开了），再锁一次。量不到屏幕尺寸就不动（照 manifest 的四个方向），免得把平板锁死在竖屏。
// 平板本来就不该锁：安卓 16 起，目标版本 36 的应用在短边 ≥ 600dp 的屏上，系统不理应用锁的方向
//   （https://developer.android.com/about/versions/16/behavior-changes-16）；iPad 分屏、台前调度、iPadOS 26 的窗口模式下，
//   窗口大小由系统定，可能比屏幕窄（排版照 device.wide 走）。手机（短边 < 600）不受这些影响，照样锁得住。
//
// 真机还没试过，这台电脑只编译过。上线前拿安卓平板、iPad、安卓手机、苹果手机各试一遍转屏。
// 估计会有的小毛病：手机横着拿启动，可能先横一下再转回竖（manifest 的四个方向对手机也算数，锁是启动以后才上的）。
//   苹果手机上要是在意，照 https://uniapp.dcloud.net.cn/tutorial/app-nativeresource-ios.html#orientation 加一个 Info.plist：
//   UISupportedInterfaceOrientations~iphone 只写竖屏，~ipad 写四个方向（云打包以后才生效）。

import { PAD_SHORT_SIDE } from './device'

/** 上一次设成了什么：phone 是锁了竖屏，pad 是放开了；空的是还没设过，或者上次没设成 */
let lockedAs: '' | 'phone' | 'pad' = ''
let listening = false

/** App 启动、回到前台时调。重复调没关系：没变就不动 */
export function followScreen() {
  // #ifdef APP-PLUS
  apply()
  if (!listening) {
    listening = true
    uni.onWindowResize(() => apply())
  }
  // #endif
}

// #ifdef APP-PLUS
function apply() {
  let w = 0
  let h = 0
  try {
    const sys = uni.getSystemInfoSync()
    w = sys.screenWidth || 0
    h = sys.screenHeight || 0
  } catch {
    // 量不到：跟下面没量到一样，不动
  }
  if (!w || !h) return
  const pad = Math.min(w, h) >= PAD_SHORT_SIDE
  try {
    if (pad) {
      if (lockedAs !== 'pad') plus.screen.unlockOrientation()
      lockedAs = 'pad'
    } else {
      // 手机：头一回、刚从平板变回手机、或者屏幕横过来了（锁被别处放开了），都锁一次
      if (lockedAs !== 'phone' || w > h) plus.screen.lockOrientation('portrait-primary')
      lockedAs = 'phone'
    }
  } catch {
    lockedAs = '' // 没调成，下次窗口变了、回到前台时再试
  }
}
// #endif
