// 【接口 · 代理商只读分润看板】1.0.0 Batch 3（6A）
// 严格物理隔离：仅使用独立存储 bar:agentToken + 请求头 X-Agent-Token，绝不读取或覆盖门店 Authorization 会话。
import { API_BASE } from '@/utils/config'
import { ApiError } from '@/utils/request'

const AGENT_TOKEN_KEY = 'bar:agentToken'

export function getAgentToken(): string {
  try {
    return String(uni.getStorageSync(AGENT_TOKEN_KEY) || '')
  } catch (_) {
    return ''
  }
}

export function setAgentToken(token: string) {
  try {
    uni.setStorageSync(AGENT_TOKEN_KEY, token || '')
  } catch (_) {}
}

export function clearAgentToken() {
  try {
    uni.removeStorageSync(AGENT_TOKEN_KEY)
  } catch (_) {}
}

function agentReq<T>(method: 'GET' | 'POST', path: string, data?: any, withToken = true): Promise<T> {
  return new Promise((resolve, reject) => {
    const header: Record<string, string> = { 'Content-Type': 'application/json' }
    if (withToken) {
      const tk = getAgentToken()
      if (tk) header['X-Agent-Token'] = tk
    }
    uni.request({
      url: API_BASE + path,
      method,
      data,
      header,
      timeout: 15000,
      success: (res) => {
        const body: any = res.data
        if (!body || typeof body !== 'object') {
          reject(new ApiError(-1, '服务器返回格式异常'))
          return
        }
        if (body.code === 0) {
          resolve(body.data as T)
          return
        }
        if (body.code === 401) {
          clearAgentToken()
        }
        reject(new ApiError(Number(body.code || -1), String(body.msg || '请求失败')))
      },
      fail: () => reject(new ApiError(-1, '连不上服务器')),
    })
  })
}

export interface AgentLoginResult {
  agentToken: string
  expiresIn: number
  agentId: number
  name: string
  inviteCode: string
  rateBp: number
}

export interface AgentDashboard {
  agentId: number
  name: string
  inviteCode: string
  rateBp: number
  settleFreezeDays: number
  carryBalanceFen: number
  shopCount: number
  activeShopCount: number
  inactive3dShopCount: number
  todayBizDate?: string | number[]
  todayEstimateNetFen: number
  todayEstimateCommissionFen: number
  currentMonth: string
  monthNetFen: number
  monthCommissionFen: number
  unsettledCommissionFen: number
  settleableCommissionFen: number
  pendingPayoutFen: number
  paidCommissionFen: number
}

export interface AgentShopRow {
  shopMaskName: string
  boundAt?: number | string | null
  rateBp: number
  payRouteReady: boolean
  active3d: boolean
  activityTag: string
  monthNetFen: number
  monthCommissionFen: number
}

export interface AgentLedgerRow {
  id: number
  bizDate: string | number[]
  shopMaskName: string
  channelGrossFen: number
  channelRefundFen: number
  channelNetFen: number
  rateBp: number
  commissionFen: number
  status: number
}

export interface AgentPayoutRow {
  id: number
  payoutNo: string
  settleMonth: string
  freezeCutoffDate: string | number[]
  grossCommissionFen: number
  carryInFen: number
  payableFen: number
  carryOutFen: number
  status: number
  paidAt?: number | string | null
  bankVoucher?: string | null
  remark?: string | null
}

export const agentSendSms = (phone: string) =>
  agentReq<{ expiresIn: number; mockCode?: string }>('POST', '/bar/agent/sms-send', { phone }, false)

export const agentLogin = (phone: string, password?: string, smsCode?: string) =>
  agentReq<AgentLoginResult>('POST', '/bar/agent/login', { phone, password, smsCode }, false)

export const agentLogout = () =>
  agentReq<boolean>('POST', '/bar/agent/logout', {}, true).finally(() => clearAgentToken())

export const getAgentDashboard = () => agentReq<AgentDashboard>('GET', '/bar/agent/dashboard')
export const getAgentShops = () => agentReq<AgentShopRow[]>('GET', '/bar/agent/shops')
export const getAgentLedger = (month?: string) =>
  agentReq<AgentLedgerRow[]>('GET', month ? '/bar/agent/ledger?month=' + encodeURIComponent(month) : '/bar/agent/ledger')
export const getAgentPayouts = () => agentReq<AgentPayoutRow[]>('GET', '/bar/agent/payouts')
