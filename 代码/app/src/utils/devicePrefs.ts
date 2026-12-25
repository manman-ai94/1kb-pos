// 本机偏好、金额隐身白名单、暗场手感（常亮/震动/前台提醒音）、白名单清缓存与脱敏诊断包
// 所有配置严格仅存本机，绝不同步云端，避免老板手机设置影响吧台公用机。
import { computed, reactive } from 'vue'
import { me, view } from './session'
import { device, setOwnDevice } from './device'
import { fmt } from '@/v62/fmt'

export type DefaultTabPref = 'auto' | 'tables' | 'dashboard' | 'workbench'
export type LongPressTableAction = 'order' | 'gift' | 'checkout'
export type TableOrderModePref = 'table_only' | 'order_only'

const PREFS_KEY = 'bar_device_prefs_v1'
const LAST_PHONE_KEY = 'bar_last_login_phone'
const ERR_LOG_KEY = 'bar_recent_errors_v1'

interface StoredPrefs {
  defaultTab: DefaultTabPref
  keepScreenOn: boolean
  haptic: boolean
  newOrderSound: boolean
  autoLockOnColdStart: boolean
  hideMoney: boolean
  longPressTableEnabled: boolean
  longPressTableAction: LongPressTableAction
  tableOrderMode: TableOrderModePref
}

function readStoredPrefs(): StoredPrefs {
  const def: StoredPrefs = {
    defaultTab: 'auto',
    keepScreenOn: false,
    haptic: true,
    newOrderSound: false,
    autoLockOnColdStart: true,
    hideMoney: false,
    longPressTableEnabled: false,
    longPressTableAction: 'order',
    tableOrderMode: 'table_only',
  }
  try {
    const raw = uni.getStorageSync(PREFS_KEY)
    if (raw && typeof raw === 'object') {
      return {
        defaultTab: ['auto', 'tables', 'dashboard', 'workbench'].includes(raw.defaultTab) ? raw.defaultTab : 'auto',
        keepScreenOn: !!raw.keepScreenOn,
        haptic: raw.haptic !== false,
        newOrderSound: !!raw.newOrderSound,
        autoLockOnColdStart: raw.autoLockOnColdStart !== false,
        hideMoney: !!raw.hideMoney,
        longPressTableEnabled: !!raw.longPressTableEnabled,
        longPressTableAction: ['order', 'gift', 'checkout'].includes(raw.longPressTableAction) ? raw.longPressTableAction : 'order',
        tableOrderMode: raw.tableOrderMode === 'order_only' ? 'order_only' : 'table_only',
      }
    }
  } catch (_) {}
  return def
}

export const devicePrefs = reactive<StoredPrefs>(readStoredPrefs())

function savePrefs() {
  try {
    uni.setStorageSync(PREFS_KEY, {
      defaultTab: devicePrefs.defaultTab,
      keepScreenOn: devicePrefs.keepScreenOn,
      haptic: devicePrefs.haptic,
      newOrderSound: devicePrefs.newOrderSound,
      autoLockOnColdStart: devicePrefs.autoLockOnColdStart,
      hideMoney: devicePrefs.hideMoney,
      longPressTableEnabled: devicePrefs.longPressTableEnabled,
      longPressTableAction: devicePrefs.longPressTableAction,
      tableOrderMode: devicePrefs.tableOrderMode,
    })
  } catch (_) {}
}

export function setTableOrderModePref(mode: TableOrderModePref) {
  devicePrefs.tableOrderMode = mode === 'order_only' ? 'order_only' : 'table_only'
  savePrefs()
}

export function setLongPressTablePref(enabled: boolean, action?: LongPressTableAction) {
  devicePrefs.longPressTableEnabled = !!enabled
  if (action && ['order', 'gift', 'checkout'].includes(action)) {
    devicePrefs.longPressTableAction = action
  }
  savePrefs()
}

export function setDefaultTabPref(tab: DefaultTabPref) {
  devicePrefs.defaultTab = tab
  savePrefs()
}

export function applyKeepScreenOn() {
  try {
    uni.setKeepScreenOn({ keepScreenOn: !!devicePrefs.keepScreenOn })
  } catch (_) {}
}

export function setKeepScreenOnPref(on: boolean) {
  devicePrefs.keepScreenOn = !!on
  savePrefs()
  applyKeepScreenOn()
}

export function setHapticPref(on: boolean) {
  devicePrefs.haptic = !!on
  savePrefs()
  if (on) tapHaptic()
}

export function tapHaptic() {
  if (!devicePrefs.haptic) return
  try {
    ;(uni as any).vibrateShort({ type: 'light' })
  } catch (_) {}
}

// 前台新单轻提醒音：全局单例防 iOS 泄漏变哑，严格遵循 iOS 静音拨片（obeyMuteSwitch: true）
let sharedAudio: any = null
let lastSoundAt = 0

export function playNewOrderChime(forcePreview = false) {
  if (!forcePreview && !devicePrefs.newOrderSound) return
  const now = Date.now()
  if (!forcePreview && now - lastSoundAt < 1800) return
  lastSoundAt = now
  try {
    if (!sharedAudio && typeof uni.createInnerAudioContext === 'function') {
      sharedAudio = uni.createInnerAudioContext()
      sharedAudio.obeyMuteSwitch = true
      sharedAudio.volume = 0.55
      sharedAudio.src = '/static/audio/chime.wav'
    }
    if (sharedAudio) {
      try { sharedAudio.stop() } catch (_) {}
      sharedAudio.play()
    }
  } catch (_) {}
}

export function setNewOrderSoundPref(on: boolean) {
  devicePrefs.newOrderSound = !!on
  savePrefs()
  if (on) playNewOrderChime(true)
}

export function setAutoLockOnColdStartPref(on: boolean) {
  devicePrefs.autoLockOnColdStart = !!on
  savePrefs()
}

/** 公用机冷启动自动回锁：仅在平板公用设备且开启保护时将 ownDevice 置回 false，防止忘锁泄露账本 */
let coldLockApplied = false
export function resetColdStartLock() {
  coldLockApplied = false
}
export function enforceColdStartPublicLock(shopId: number, userId: number) {
  if (coldLockApplied || !shopId || !userId) return
  coldLockApplied = true
  if (device.pad && devicePrefs.autoLockOnColdStart) {
    setOwnDevice(shopId, userId, false)
  }
}

/** 3A 白名单金额隐身：仅限有看营业数/账本权限的个人手机（店主/店长个人态）开放；公用店员态永不遮挡 */
export const canUseMoneyMask = computed(() => {
  if (!me.loaded) return false
  if (view.ownSwitch && !me.ownDevice) return false
  return !!(me.owner || (me.perms && (me.perms.canSeeSales || me.perms.canSeeBooks)))
})

export const isMoneyMasked = computed(() => canUseMoneyMask.value && !!devicePrefs.hideMoney)

export function toggleMoneyMask(): boolean {
  if (!canUseMoneyMask.value) return false
  devicePrefs.hideMoney = !devicePrefs.hideMoney
  savePrefs()
  tapHaptic()
  return devicePrefs.hideMoney
}

/** 宏观经营金额格式化（白名单显式调用：看板/账本/提成汇总/H5 进度；结账台/找零/退款/盲盘严禁调用） */
export function fmtMacro(n: number): string {
  if (isMoneyMasked.value) return '¥••••'
  return fmt(n)
}

/** 根据用户本机「默认打开屏」偏好与当前角色返回安全落点（公用态/无权限自动兜底回桌台） */
export function resolveInitialTab(isBoss: boolean): 'dashboard' | 'tables' | 'workbench' {
  const pref = devicePrefs.defaultTab
  if (pref === 'tables') return 'tables'
  if (pref === 'workbench') return 'workbench'
  if (pref === 'dashboard') return isBoss ? 'dashboard' : 'tables'
  return isBoss ? 'dashboard' : 'tables'
}

/** 记录最近登录账号名（仅手机号/用户名，绝不存密码，方便「切换账号/门店」回填） */
export function saveLastLoginAccount(account: string) {
  if (!account) return
  try { uni.setStorageSync(LAST_PHONE_KEY, account.trim().slice(0, 32)) } catch (_) {}
}

export function getLastLoginAccount(): string {
  try {
    const v = uni.getStorageSync(LAST_PHONE_KEY)
    return typeof v === 'string' ? v : ''
  } catch (_) {
    return ''
  }
}

// ---------- 白名单清缓存（死保登录态、续期幂等单号、草稿、手感偏好、公用机锁） ----------
const PROTECTED_PREFIXES = [
  'barpos-session',
  'barpos-own-device',
  PREFS_KEY,
  LAST_PHONE_KEY,
  ERR_LOG_KEY,
  'bar:lastUser',
  'bar:orderRemarks:v1',
  'bar_sub_rid_v2_',
  'bar_sub_rid_v1_',
  'bar_v62_wb_pins_v1_',
  'bar:draft',
  'bar_draft',
]

export function clearSafeCache(): number {
  let removed = 0
  try {
    const info = uni.getStorageInfoSync()
    const keys: string[] = (info && Array.isArray(info.keys) ? info.keys : [])
    for (const k of keys) {
      const keep = PROTECTED_PREFIXES.some((p) => k === p || k.startsWith(p))
      if (!keep) {
        try {
          uni.removeStorageSync(k)
          removed++
        } catch (_) {}
      }
    }
  } catch (_) {}
  return removed
}

// ---------- 脱敏诊断包（严禁含 token / 手机号 / 密码 / 完整商户号 / 客名 / 金额） ----------
export interface DiagErrorItem {
  ts: string
  code: string
  path: string
}

export function recordDiagError(code: string | number, path?: string) {
  try {
    const raw = uni.getStorageSync(ERR_LOG_KEY)
    const list: DiagErrorItem[] = Array.isArray(raw) ? raw.slice(0, 4) : []
    const d = new Date()
    const pad = (v: number) => (v < 10 ? '0' + v : String(v))
    const ts = `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
    const safePath = String(path || '').split('?')[0].slice(0, 48)
    list.unshift({ ts, code: String(code || 'ERR').slice(0, 24), path: safePath })
    uni.setStorageSync(ERR_LOG_KEY, list.slice(0, 5))
  } catch (_) {}
}

export function getAppVersionLabel(): string {
  // #ifdef MP-WEIXIN
  try {
    const acc: any = uni.getAccountInfoSync && uni.getAccountInfoSync()
    const mp = acc && acc.miniProgram
    if (mp) {
      const ver = mp.version || ''
      const env = mp.envVersion === 'trial' ? '体验版' : mp.envVersion === 'develop' ? '开发版' : ''
      if (ver) return `v${ver}${env ? ' (' + env + ')' : ''}`
      if (env) return `v1.0.1 (${env})`
    }
  } catch (_) {}
  // #endif
  return 'v1.0.1'
}

export function buildDiagnosticBundle(latencyMs: number | null, netOk: boolean): string {
  let sysText = 'unknown'
  try {
    const sys: any = uni.getSystemInfoSync()
    const brand = sys.brand || sys.osName || ''
    const model = sys.model || ''
    const sdk = sys.SDKVersion || sys.uniRuntimeVersion || ''
    sysText = `${brand} ${model}`.trim() + (sdk ? ` / SDK ${sdk}` : '')
  } catch (_) {}
  let errs: DiagErrorItem[] = []
  try {
    const raw = uni.getStorageSync(ERR_LOG_KEY)
    if (Array.isArray(raw)) errs = raw.slice(0, 5)
  } catch (_) {}
  const nowD = new Date()
  const p2 = (v: number) => (v < 10 ? '0' + v : String(v))
  const tzMin = -nowD.getTimezoneOffset()
  const tzSign = tzMin >= 0 ? '+' : '-'
  const tzAbs = Math.abs(tzMin)
  const tzStr = `UTC${tzSign}${Math.floor(tzAbs / 60)}${tzAbs % 60 ? ':' + p2(tzAbs % 60) : ''}`
  const localTs = `${nowD.getFullYear()}-${p2(nowD.getMonth() + 1)}-${p2(nowD.getDate())} ${p2(nowD.getHours())}:${p2(nowD.getMinutes())}:${p2(nowD.getSeconds())} (${tzStr})`
  const roleText = me.owner ? (view.ownSwitch && !me.ownDevice ? 'owner(public-lock)' : 'owner') : (me.perms && me.perms.positionName) || 'staff'
  const lines = [
    '【1Kb 脱敏运行诊断】',
    `版本: ${getAppVersionLabel()}`,
    `门店短号: S#${me.shopId || 0} | 角色: ${roleText}${me.readOnly ? ' (只读)' : ''}`,
    `设备: ${sysText} (${device.pad ? '平板' : '手机'})`,
    `网络: ${netOk ? '正常' : '异常'}${latencyMs != null ? ' · ' + latencyMs + 'ms' : ''}`,
    `时间: ${localTs}`,
  ]
  if (errs.length) {
    lines.push('最近报错码:')
    errs.forEach((e) => lines.push(`- [${e.ts}] ${e.code} ${e.path}`))
  } else {
    lines.push('最近报错码: 无')
  }
  return lines.join('\n')
}
