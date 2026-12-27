// 1.3.0 Slice 6A：云打印机中心 API（独立分包 sub-manage，0 占主包）
import { request } from '@/utils/request'
import { loadMe } from '@/api/bar/auth'
import { getSession, me } from '@/utils/session'
import { enforceColdStartPublicLock } from '@/utils/devicePrefs'

export type PrinterReadyState = 'ok' | 'denied' | 'redirect' | 'error'

export function hasPrinterAdminPerm(): boolean {
  if (!me.loaded) return true
  if (me.owner || me.readOnly) return true
  const canAdmin = !!(me.perms && me.perms.canAdmin)
  if (!canAdmin) return false
  const wb = me.perms && me.perms.extPerms && Array.isArray(me.perms.extPerms.workbenchModules)
    ? me.perms.extPerms.workbenchModules
    : null
  return !wb || wb.includes('printer')
}

export async function ensurePrinterAdminReady(): Promise<PrinterReadyState> {
  if (!getSession()) {
    uni.reLaunch({ url: '/pages/login/index' })
    return 'redirect'
  }
  if (!me.loaded) {
    try {
      await loadMe()
    } catch (_) {
      return 'error'
    }
    if (!me.loaded) return 'error'
    enforceColdStartPublicLock(me.shopId, me.userId)
  }
  if (me.mustChangePassword) {
    uni.reLaunch({ url: '/pages/password/index?first=1' })
    return 'redirect'
  }
  return hasPrinterAdminPerm() ? 'ok' : 'denied'
}

export interface PrinterVendorItem {
  code: 'xpyun' | 'hprt' | 'gpcloud' | string
  name: string
  liveConfigured: boolean
}

export interface PrinterRow {
  id: number
  name: string
  enabled: boolean
  paperWidth: 58 | 80 | number
  vendor: 'xpyun' | 'hprt' | 'gpcloud' | string
  vendorName: string
  vendorLiveConfigured: boolean
  sn: string
  hasSecretKey: boolean
  secretKeyMask: string
  copies: number
  sceneOutput: boolean
  sceneRunner: boolean
  sceneCashier: boolean
  sceneWine: boolean
  outputDeptIds: number[]
  outputDeptNames: string[]
  registered: boolean
  lastStatus: string
  lastError: string
}

export interface PrinterSavePayload {
  id?: number
  name: string
  enabled: boolean
  paperWidth: 58 | 80
  vendor: string
  sn: string
  secretKey?: string
  copies: number
  sceneOutput: boolean
  sceneRunner: boolean
  sceneCashier: boolean
  sceneWine: boolean
  outputDeptIds: number[]
}

export interface PrintJobRow {
  id: number
  printerId: number
  printerName: string
  vendor: string
  vendorName: string
  bizType: string
  bizTypeLabel: string
  bizId: number | null
  requestId: string
  status: number
  retryCount: number
  canRetry: boolean
  lastError: string
  externalJobId: string
  createTime: string
  title: string
  tableNo: string
  renderedText: string
}

export interface PrinterActionResult {
  ok: boolean
  mock: boolean
  registered?: boolean
  jobId?: number
  externalJobId?: string
  message: string
  renderedText?: string
}

export const getPrinterVendors = () => request<PrinterVendorItem[]>('GET', '/bar/printer/vendors')

export const getPrinterList = () => request<PrinterRow[]>('GET', '/bar/printer/list')

export const createPrinter = (body: PrinterSavePayload) => request<number>('POST', '/bar/printer/create', body)

export const updatePrinter = (body: PrinterSavePayload) => request<boolean>('POST', '/bar/printer/update', body)

export const togglePrinter = (id: number, enabled: boolean) =>
  request<boolean>('POST', '/bar/printer/toggle', { id, enabled })

export const deletePrinter = (id: number) => request<boolean>('POST', '/bar/printer/delete', { id })

export const registerPrinter = (id: number) =>
  request<PrinterActionResult>('POST', '/bar/printer/register', { id })

export const testPrintPrinter = (id: number) =>
  request<PrinterActionResult>('POST', '/bar/printer/test-print', { id })

export const getPrintJobs = (params: { printerId?: number; status?: number; pageNo?: number; pageSize?: number }) =>
  request<{ list: PrintJobRow[]; total: number }>('GET', '/bar/printer/jobs', params)

export const retryPrintJob = (id: number) =>
  request<PrinterActionResult>('POST', '/bar/printer/job/retry', { id })

const VALID_SN_RE = /^[A-Za-z0-9._-]{2,64}$/

/**
 * 解析云打印机机身二维码（兼容芯烨云/汉印/佳博云常见格式，严格拦截非打印机码如桌码 URL / 付款码 / Wi-Fi 码）：
 * - JSON: {"sn":"...","key":"..."} / {"deviceID":"...","devKey":"..."}
 * - URL Query: https://...?sn=xxx&key=yyy（剥离 #hash，仅认明确 sn/deviceID 等键）
 * - 键值串: SN:xxx;KEY:yyy / sn=xxx&secret=yyy
 * - 分隔串: SN|KEY 或 SN,KEY（首段须严格匹配合法 SN 字符集）
 * - 纯合法 SN 字符串
 */
export function parsePrinterQr(raw: string): { sn?: string; secretKey?: string; vendor?: string } {
  const txt = String(raw || '').trim()
  if (!txt) return {}
  let vendor: string | undefined
  const lower = txt.toLowerCase()
  if (lower.includes('xpyun') || lower.includes('xprinter')) vendor = 'xpyun'
  else if (lower.includes('hprt') || lower.includes('hmprinter')) vendor = 'hprt'
  else if (lower.includes('poscom') || lower.includes('gpcloud') || lower.includes('gprinter')) vendor = 'gpcloud'

  // 1) JSON
  if (txt.startsWith('{') && txt.endsWith('}')) {
    try {
      const obj = JSON.parse(txt)
      const sn = cleanValidSn(pickStr(obj, ['sn', 'SN', 'deviceNo', 'deviceID', 'deviceId', 'code', 'printerSn', 'printerno']))
      const secretKey = pickStr(obj, ['key', 'KEY', 'secretKey', 'secret', 'devKey', 'apiKey', 'password', 'pwd', 'printerkey'])
      if (sn) return { sn, secretKey, vendor }
    } catch (_) {}
    return {}
  }

  // 2) URL query 或 k=v&k=v（剥离 #hash 防止把路由片段拼进 secretKey）
  const isUrlLike = /^(?:https?|wxp|weixin|alipays?):/i.test(txt)
  const isWifiLike = /^wifi:/i.test(txt)
  if (isWifiLike) return {}

  const noHash = txt.split('#')[0]
  const qIdx = noHash.indexOf('?')
  const qs = qIdx >= 0 ? noHash.slice(qIdx + 1) : (!isUrlLike && noHash.includes('=') ? noHash : '')
  if (qs) {
    const map: Record<string, string> = {}
    for (const part of qs.split(/[&;\n]/)) {
      const eq = part.indexOf('=')
      if (eq > 0) {
        const k = part.slice(0, eq).trim().toLowerCase()
        const v = decodeSafe(part.slice(eq + 1).trim())
        if (k && v) map[k] = v
      }
    }
    const sn = cleanValidSn(map.sn || map.deviceno || map.deviceid || map.printersn || map.printerno)
    const secretKey = map.key || map.secretkey || map.secret || map.devkey || map.pwd || map.password || map.printerkey
    if (sn) return { sn, secretKey, vendor }
  }
  if (isUrlLike) return {}

  // 3) 显式键值串：SN:xxx;KEY:yyy
  const snMatch = txt.match(/(?:^|[\s;,|])(?:sn|deviceid|deviceno|printerno)\s*[:=]\s*([A-Za-z0-9._-]{2,64})/i)
  const keyMatch = txt.match(/(?:^|[\s;,|])(?:key|secret|secretkey|devkey|pwd|printerkey)\s*[:=]\s*([A-Za-z0-9._-]{2,128})/i)
  if (snMatch) {
    const sn = cleanValidSn(snMatch[1])
    if (sn) {
      return {
        sn,
        secretKey: keyMatch ? keyMatch[1].trim() : undefined,
        vendor,
      }
    }
  }

  // 4) 分隔串：SN|KEY 或 SN,KEY（严禁包含协议冒号，首段须合法 SN）
  if (!txt.includes(':')) {
    for (const sep of ['|', ',', ';', '\n']) {
      if (txt.includes(sep)) {
        const parts = txt.split(sep).map((x) => x.trim()).filter(Boolean)
        const sn = cleanValidSn(parts[0])
        if (sn && parts.length >= 2 && parts[1].length <= 128 && !/\s/.test(parts[1])) {
          return { sn, secretKey: parts[1], vendor }
        }
      }
    }
  }

  // 5) 纯机身 SN（严格校验合法字符集，拒收任意中文/网址/乱码）
  const pureSn = cleanValidSn(txt)
  if (pureSn) {
    return { sn: pureSn, vendor }
  }
  return {}
}

function cleanValidSn(raw?: string): string | undefined {
  if (!raw) return undefined
  const s = raw.trim()
  return VALID_SN_RE.test(s) ? s : undefined
}

function pickStr(obj: Record<string, any>, keys: string[]): string | undefined {
  for (const k of keys) {
    if (obj && obj[k] != null && String(obj[k]).trim()) {
      return String(obj[k]).trim()
    }
  }
  return undefined
}

function decodeSafe(v: string): string {
  try {
    return decodeURIComponent(v)
  } catch (_) {
    return v
  }
}
