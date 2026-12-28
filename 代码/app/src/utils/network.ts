// v1.3.3 P1-3：酒吧暗场/地下室弱网与断网全端监测（MP-WEIXIN + H5 + APP 通用）
// - 监听系统网络状态变化，实时维护响应式 online / weak / networkType 状态
// - 连续底层网络或超时失败 >= 2 次自动标为弱网；任意请求成功立刻自动恢复，绝不因系统事件漏发导致假离线死锁
// - 网络从断网恢复在线时触发已注册的回调，驱动当前前台页签自动回血刷新
import { reactive } from 'vue'

export const netState = reactive({
  online: true,
  networkType: 'unknown',
  weak: false,
  consecutiveFails: 0,
  lastFailAt: 0,
  recoveredAt: 0,
})

let initialized = false
let lastEmitRecoveredAt = 0
const RECOVERED_COOLDOWN_MS = 5000
const recoveredHooks = new Set<() => void>()

function emitRecovered(showToast: boolean) {
  const now = Date.now()
  netState.recoveredAt = now
  // 暗场/地下室 Wi-Fi 边缘频繁抖动时 5 秒防抖，避免弹幕式提示与重复 boot() 风暴
  if (now - lastEmitRecoveredAt < RECOVERED_COOLDOWN_MS) return
  lastEmitRecoveredAt = now
  if (showToast) {
    try {
      uni.showToast({ title: '网络已恢复', icon: 'none', duration: 1800 })
    } catch (_) {}
  }
  recoveredHooks.forEach((fn) => {
    try {
      fn()
    } catch (_) {}
  })
}

function applyConnectivity(isConnected: boolean, type: string) {
  const wasOffline = !netState.online
  netState.online = !!isConnected
  if (type) netState.networkType = type
  if (isConnected) {
    netState.consecutiveFails = 0
    netState.weak = false
    if (wasOffline) emitRecovered(true)
  } else {
    netState.weak = true
    netState.lastFailAt = Date.now()
  }
}

export function initNetworkMonitor() {
  if (initialized) return
  initialized = true
  try {
    if (typeof uni !== 'undefined' && typeof uni.getNetworkType === 'function') {
      uni.getNetworkType({
        success: (res: any) => {
          const nt = String(res?.networkType || 'unknown')
          applyConnectivity(nt !== 'none', nt)
        },
      })
    }
    if (typeof uni !== 'undefined' && typeof uni.onNetworkStatusChange === 'function') {
      uni.onNetworkStatusChange((res: any) => {
        const nt = String(res?.networkType || (res?.isConnected ? 'unknown' : 'none'))
        applyConnectivity(!!res?.isConnected && nt !== 'none', nt)
      })
    }
  } catch (_) {}

  // #ifdef H5
  try {
    if (typeof window !== 'undefined') {
      if (typeof navigator !== 'undefined' && typeof navigator.onLine === 'boolean') {
        applyConnectivity(navigator.onLine, navigator.onLine ? 'wifi' : 'none')
      }
      window.addEventListener('online', () => applyConnectivity(true, 'wifi'))
      window.addEventListener('offline', () => applyConnectivity(false, 'none'))
    }
  } catch (_) {}
  // #endif
}

/** 任意请求拿到 HTTP 响应即刻复位弱网与误报离线态，防止假离线锁死；从离线态自愈时同样触发恢复回调 */
export function markRequestSuccess() {
  const wasOffline = !netState.online
  const wasWeak = netState.weak
  netState.online = true
  netState.consecutiveFails = 0
  netState.weak = false
  if (wasOffline) {
    emitRecovered(false)
  } else if (wasWeak) {
    netState.recoveredAt = Date.now()
  }
}

/** 底层无响应网络抖动或超时计入连续失败；>=2 次亮起顶部弱网保护提示 */
export function markRequestNetworkFailure() {
  const now = Date.now()
  // 距离上次失败超过 45 秒则重新计数，避免偶发单次抖动误判持续弱网
  if (now - netState.lastFailAt > 45_000) {
    netState.consecutiveFails = 1
  } else {
    netState.consecutiveFails++
  }
  netState.lastFailAt = now
  if (!netState.online || netState.consecutiveFails >= 2) {
    netState.weak = true
  }
}

/** 订阅网络恢复回调（返回取消订阅函数，页面 onHide/onUnload 务必注销防泄漏） */
export function onNetworkRecovered(fn: () => void): () => void {
  recoveredHooks.add(fn)
  return () => {
    recoveredHooks.delete(fn)
  }
}
