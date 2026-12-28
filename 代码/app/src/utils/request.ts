// 跟后端说话的唯一入口：自动带上登录凭证和店铺编号；凭证过期时自动换新的，换不了就回登录页。
// 碰到业务错误（权限被关、模块被关、折扣深度被调……）顺手让"我是谁"过一会儿重取（session.ts 的 markStale），
// 界面在下一次碰壁后自己跟着变。
// 传照片（utils/upload.ts）走 uni.uploadFile，不走这里，但用这里导出的三样：请求头（authHeader）、换凭证（refresh）、
// 把后端回的包换成数据或报错（unwrap），所以登录、续期、退回登录页、碰壁重取"我是谁"这几件事两边一个样。
import { API_BASE } from './config'
import { clearSession, getSession, markStale, sessionGen, setTokens } from './session'
import { recordDiagError } from './devicePrefs'
import { markRequestNetworkFailure, markRequestSuccess, netState } from './network'

export class ApiError extends Error {
  code: number
  data?: any
  constructor(code: number, message: string, data?: any) {
    super(message)
    this.code = code
    this.data = data
  }
}

type Method = 'GET' | 'POST' | 'PUT' | 'DELETE'

/** "我是谁"自己的接口：它出错不再去重取"我是谁"，免得来回取 */
const ME_PATH = '/bar/shop/me'

/** 带登录凭证和店铺编号的请求头。没登录是空的。传照片也用它（不带 Content-Type：上传要用自己的） */
export function authHeader(): Record<string, string> {
  const session = getSession()
  if (!session) return {}
  return { Authorization: 'Bearer ' + session.accessToken, 'tenant-id': String(session.tenantId) }
}

/** 现在存着的登录凭证（没登录是空）。请求发出去时记一下用的是哪个，回来 401 时好知道别人是不是已经换过新的了 */
export const tokenNow = () => { const s = getSession(); return s ? s.accessToken : '' }

// 微信小程序单域同时仅允许 10 个并发请求：客户端统一控在 8 并发以内并设 15s 超时，
// 双严格 FIFO 队列（高优写操作/首屏关键接口优先，低优后台预热接口保底防饥饿），杜绝重新登录瞬间打爆并发池
const MAX_INFLIGHT = 8
let inflight = 0
let highStreak = 0
const highQueue: Array<() => void> = []
const lowQueue: Array<() => void> = []

function pumpQueue() {
  while (inflight < MAX_INFLIGHT && (highQueue.length > 0 || lowQueue.length > 0)) {
    let next: (() => void) | undefined
    if (highQueue.length > 0 && (lowQueue.length === 0 || highStreak < 6)) {
      next = highQueue.shift()
      highStreak++
    } else {
      next = lowQueue.shift()
      highStreak = 0
    }
    if (next) next()
  }
}

function isPriorityReq(method: Method, path: string): boolean {
  if (method !== 'GET') return true
  const qIdx = path.indexOf('?')
  const p = qIdx >= 0 ? path.slice(0, qIdx) : path
  const qs = qIdx >= 0 ? path.slice(qIdx + 1) : ''
  if (p === '/bar/work/pulse') {
    const isToday = qs === '' || /(?:^|&)range=today(?:&|$)/.test(qs)
    const isHistory = /(?:^|&)(?:date|back)=/.test(qs)
    return isToday && !isHistory
  }
  return p === '/bar/shop/me' || p === '/bar/work/boss'
    || p === '/bar/order/open-list' || p === '/bar/order/open-details' || p === '/bar/table/list'
}

function send(method: Method, path: string, data: any, withAuth: boolean, gen?: number): Promise<any> {
  return new Promise((resolve, reject) => {
    const run = () => {
      // 排队期间若已退出或切换账号，直接丢弃旧账号挂起请求，绝不拿新账号凭证替旧账号发包
      if (withAuth && gen != null && gen !== sessionGen()) {
        reject(new ApiError(401, '请重新登录'))
        return
      }
      let released = false
      const release = () => {
        if (released) return
        released = true
        inflight = Math.max(0, inflight - 1)
        pumpQueue()
      }
      inflight++
      try {
        const header: Record<string, string> = { 'Content-Type': 'application/json', ...(withAuth ? authHeader() : {}) }
        let reqPath = path
        let cleanData = data
        // 1.0.11 #14：微信小程序 GET 请求会直接把值为 undefined/null 的字段拼成 ?staffId=undefined 导致后端参数解析 400，统一过滤
        if (method === 'GET' && data && typeof data === 'object' && !Array.isArray(data)) {
          cleanData = {}
          Object.keys(data).forEach((k) => {
            if (data[k] !== undefined && data[k] !== null) cleanData[k] = data[k]
          })
        } else if (method === 'DELETE' && data && typeof data === 'object' && !Array.isArray(data)) {
          // 1.1.3 #3：uni.request 对 DELETE 传对象会走 JSON Body 而非 URL Query，导致 Spring @RequestParam 报 400 缺参；统一拼入查询串
          const pairs: string[] = []
          Object.keys(data).forEach((k) => {
            const v = data[k]
            if (v !== undefined && v !== null) {
              pairs.push(`${encodeURIComponent(k)}=${encodeURIComponent(String(v))}`)
            }
          })
          if (pairs.length) {
            reqPath += (reqPath.includes('?') ? '&' : '?') + pairs.join('&')
          }
          cleanData = undefined
        }
        uni.request({
          url: API_BASE + reqPath,
          method,
          data: cleanData,
          header,
          timeout: 15000,
          success: (res) => {
            markRequestSuccess()
            resolve(res.data)
          },
          fail: (err: any) => {
            markRequestNetworkFailure()
            const raw = String(err?.errMsg || '').toLowerCase()
            const msg = !netState.online
              ? '当前网络已断开，请检查店内 Wi-Fi 或切换流量'
              : raw.includes('timeout')
                ? '网络信号较弱，请求超时，请稍后重试'
                : '连不上服务器，请检查网络后重试'
            reject(new ApiError(-1, msg))
          },
          complete: release,
        })
      } catch (e) {
        release()
        markRequestNetworkFailure()
        reject(new ApiError(-1, '连不上服务器，请检查网络后重试'))
      }
    }
    if (inflight < MAX_INFLIGHT) {
      run()
    } else if (isPriorityReq(method, path)) {
      highQueue.push(run)
    } else {
      lowQueue.push(run)
    }
  })
}

/**
 * 凭证过期了，用续期凭证换一对新的。只换存着的凭证，"我是谁"不动。换上了回 true，调的人拿新凭证再发一次。
 * gen：发这个请求时是第几个登录的人（sessionGen()）。已经换了人就不换、不重发（不能拿新登录的人的凭证去做上一个人的事）
 */
export function refresh(gen: number): Promise<boolean> {
  // 单飞：一进页面好几个接口一起发，凭证过期时它们同时回 401。以前各换各的——第一个换成功以后续期凭证就作废了，
  // 后面几个拿着作废的去换、换不了，就把人踢回登录页。现在同一时刻只换一次，其余的等这一次的结果，再拿新凭证重发（0.6.3）
  if (refreshing && refreshing.gen === gen) return refreshing.p
  const p = doRefresh(gen).finally(() => { if (refreshing && refreshing.p === p) refreshing = null })
  refreshing = { gen, p }
  return p
}
let refreshing: { gen: number; p: Promise<boolean> } | null = null

/**
 * 真去换一次。回 true 是换上了；回 false 是后端明说换不了（续期凭证也过期了、被作废了）或者已经换了人。
 * 连不上服务器（断网、后端正在重启）不是"换不了"：照样抛出"连不上服务器"，调的人不会因此把登录清掉
 */
async function doRefresh(gen: number): Promise<boolean> {
  const session = getSession()
  if (gen !== sessionGen() || !session?.refreshToken) return false
  const json = await send('POST', '/system/auth/refresh-token?refreshToken=' + encodeURIComponent(session.refreshToken), undefined, true, gen)
  // 回来的不是后端正常的包（网关的报错页、空的），或者后端自己出了错（5xx）：算"连不上"，不算"换不了"，登录不清
  if (!json || typeof json.code !== 'number' || (json.code >= 500 && json.code < 600)) throw new ApiError(-1, '连不上服务器')
  if (json.code !== 0) return false
  // 换的这一会儿已经换了人（退出、重新登录）：这对凭证是上一个人的，不要
  if (gen !== sessionGen()) return false
  setTokens(json.data.accessToken, json.data.refreshToken)
  return true
}

/**
 * 后端回的包（{ code, data, msg }）换成数据；不是 0 就抛 ApiError。凭证换过一次（refresh）还是 401 才交给这里：
 * - 401：退回登录页（请求在路上时已经换了人就不退：不能把新登录的人退回去）
 * - 别的业务错误（后端回了错误码）：权限、开通情况可能变了，"我是谁"过一会儿重取
 * gen：发请求时是第几个登录的人；path：接口地址（认出是不是"我是谁"自己）；withAuth：是不是带了登录凭证
 */
const sessionClearedHooks: (() => void)[] = []
export function onSessionCleared(fn: () => void) {
  if (!sessionClearedHooks.includes(fn)) sessionClearedHooks.push(fn)
}

const PASSWORD_MUST_CHANGE = 1100007036
let lastMustChangeRedirectAt = 0

export function unwrap<T>(json: any, path: string, gen: number, withAuth = true): T {
  if (withAuth && json?.code === 401) {
    if (gen === sessionGen()) {
      clearSession()
      sessionClearedHooks.forEach((fn) => { try { fn() } catch (_) {} })
      uni.reLaunch({ url: '/pages/login/index' })
    }
    throw new ApiError(401, '请重新登录')
  }
  if (withAuth && json?.code === PASSWORD_MUST_CHANGE) {
    if (gen === sessionGen()) {
      const now = Date.now()
      const pages = typeof getCurrentPages === 'function' ? getCurrentPages() : []
      const topRoute = pages.length ? String((pages[pages.length - 1] as any)?.route || '') : ''
      if (!topRoute.includes('pages/password/index') && now - lastMustChangeRedirectAt > 1500) {
        lastMustChangeRedirectAt = now
        uni.reLaunch({ url: '/pages/password/index?first=1' })
      }
    }
    throw new ApiError(PASSWORD_MUST_CHANGE, json?.msg || '首次登录请先修改密码')
  }
  if (!json || json.code !== 0) {
    if (withAuth && typeof json?.code === 'number' && path.split('?')[0] !== ME_PATH) markStale()
    recordDiagError(json?.code ?? -1, path)
    throw new ApiError(json?.code ?? -1, json?.msg || '出错了', json?.data)
  }
  return json.data as T
}

/**
 * 后台高频轮询接口自带定时循环，严禁底层再自动重试（避免 5s 轮询 × 30s 超时打满微信 8 并发池）
 */
const NO_AUTO_RETRY_GET_PATHS = new Set(['/bar/live/list', '/bar/guest/pay-status'])

/**
 * 含非纯幂等或消耗一次性外部凭证（短信码已消耗等）的写接口，严禁客户端无感盲重发
 */
const NO_AUTO_RETRY_WRITE_PATHS = new Set(['/bar/onboarding/register'])

/**
 * 判断底层无响应失败（ApiError code === -1）时是否可以安全自动重试：
 * 1. 纯只读 GET（排除高频轮询 /bar/live/list 与 /bar/guest/pay-status）：安全重试 1 次；
 * 2. 携带显式幂等键 requestId（长度 >= 8）的 POST/PUT（点单/结账/存酒等）：安全以同一 requestId 重试 1 次；
 *    但显式排除：
 *    - /bar/onboarding/register（重试可能撞已建店手机号且短信码已作废）
 *    - 携带一次性微信 wxCode 的请求（jscode2session 一用即废，重放报 40163）
 *    - /bar/order/void-submit 且 autoRefund=true（避免遮蔽在途通道退款结果）
 * 3. 无 requestId 的普通写请求：严禁自动重发，杜绝重复建档或双扣。
 */
function canSafeNetworkRetry(method: Method, path: string, data: any): boolean {
  if (!netState.online) return false
  const cleanPath = path.split('?')[0]
  if (method === 'GET') {
    return !NO_AUTO_RETRY_GET_PATHS.has(cleanPath)
  }
  if ((method === 'POST' || method === 'PUT') && data && typeof data === 'object' && !Array.isArray(data)) {
    if (NO_AUTO_RETRY_WRITE_PATHS.has(cleanPath)) return false
    if ((data as any).wxCode) return false
    if (cleanPath === '/bar/order/void-submit' && Boolean((data as any).autoRefund)) return false
    const rid = (data as any).requestId
    return typeof rid === 'string' && rid.trim().length >= 8
  }
  return false
}

async function sendSafe(method: Method, path: string, data: any, withAuth: boolean, gen: number): Promise<any> {
  try {
    return await send(method, path, data, withAuth, gen)
  } catch (e: any) {
    if (e instanceof ApiError && e.code === -1 && canSafeNetworkRetry(method, path, data)) {
      if (withAuth && gen !== sessionGen()) throw e
      await new Promise((r) => setTimeout(r, method === 'GET' ? 450 : 650))
      if (withAuth && gen !== sessionGen()) throw e
      return await send(method, path, data, withAuth, gen)
    }
    throw e
  }
}

export async function request<T = any>(method: Method, path: string, data?: any, opts: { auth?: boolean } = {}): Promise<T> {
  const withAuth = opts.auth !== false
  const gen = sessionGen()
  const used = withAuth ? tokenNow() : ''
  let json = await sendSafe(method, path, data, withAuth, gen)
  if (withAuth && json?.code === 401) {
    // 这个请求在路上的时候，别的请求已经把凭证换成新的了：不用再换，直接拿新的重发
    const swapped = gen === sessionGen() && !!tokenNow() && tokenNow() !== used
    if (swapped || (await refresh(gen))) json = await sendSafe(method, path, data, true, gen)
  }
  return unwrap<T>(json, path, gen, withAuth)
}
