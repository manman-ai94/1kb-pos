// 共享全机型安全区与外框适配（Shell.vue 与 sub-shop/index.vue 同源复用，确保胶囊避让、底部安全区、暗场渐变与吐司高度 100% 一致）
import { computed, onMounted, onUnmounted, ref } from 'vue'

export function useShellFrame(opts: { fake?: () => boolean; top?: () => number } = {}) {
  const isFake = () => !!(opts.fake && opts.fake())
  const propTop = () => (opts.top ? Number(opts.top() || 0) : 0)

  let frameVars = ''
  const frameCls = ref('')
  let fixedHeadH: number | null = null
  let capBottom = 0

  // #ifdef MP-WEIXIN
  if (!isFake()) {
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
  isH5 = true
  if (!isFake() && typeof window !== 'undefined' && window.self !== window.top) {
    fixedHeadH = 40
    capBottom = 75
    frameVars += '--cap-top:5px;--cap-h:30px;--cap-right:104px;--safe-b:16px;'
  }
  // #endif

  const headH = computed(() => (fixedHeadH !== null ? fixedHeadH : propTop()))
  const toastTop = computed(() => (capBottom > 0 ? capBottom + 8 : headH.value + 14))
  const shellH = ref(isH5 ? '100dvh' : '100vh')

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

  return { frameCls, headH, toastTop, shellStyle }
}
