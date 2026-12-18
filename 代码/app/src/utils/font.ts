// 小程序的数字字体 Outfit（0.6.2）。
// 以前是把一份可变字重的 Outfit 内嵌在样式表里，安卓上（三星 S25 实测）渲染不对。现在换成 400、500 两个静态文件，启动时加载：
//   先从后端取（/bar/font/…，带跨域头）；取不到（域名没放行、断网）就用包里自带的同一份（utils/outfit-data.ts），两条路都不成才用系统字体。
// 结果记在 bar:fontFrom 里（remote / local / none），出了问题好查。只管小程序；网页版、App 还是 App.vue 里的 @font-face。
import { API_BASE } from './config'
import { OUTFIT_400, OUTFIT_500 } from './outfit-data'

let fontStarted = false

export function loadNumberFont() {
  // #ifdef MP-WEIXIN
  if (fontStarted) return
  fontStarted = true
  const from: Record<string, string> = {}
  const note = () => { try { uni.setStorageSync('bar:fontFrom', (from['400'] || '…') + '/' + (from['500'] || '…')) } catch (e) {} }
  const one = (weight: string, file: string, data: string) => {
    const load = (source: string, tag: string, next?: () => void) => {
      try {
        ;(uni as any).loadFontFace({
          family: 'Outfit', global: true, source, desc: { style: 'normal', weight },
          success: () => { from[weight] = tag; note() },
          fail: () => { if (next) next(); else { from[weight] = 'none'; note() } },
        })
      } catch (e) { if (next) next(); else { from[weight] = 'none'; note() } }
    }
    load(`url("${API_BASE}/bar/font/${file}")`, 'remote', () => load(`url("data:font/woff2;charset=utf-8;base64,${data}")`, 'local'))
  }
  one('400', 'Outfit-Regular.woff2', OUTFIT_400)
  one('500', 'Outfit-Medium.woff2', OUTFIT_500)
  // #endif
}
