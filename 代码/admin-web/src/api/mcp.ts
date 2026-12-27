import request from '@/api/http'

export type McpRiskCap = 'read' | 'medium' | 'high' | 'critical'

export interface McpTokenItemVO {
  id: number
  tenantId: number
  name: string
  tokenPrefix: string
  scope: 'platform' | 'shop'
  riskCap: McpRiskCap
  dailyQuota: number
  webhookUrl: string | null
  hasWebhookSecret: boolean
  webhookEvents: string[]
  status: number
  lastUsedAt: string | null
  expiresAt: string | null
  createTime: string | null
}

export interface CreateMcpTokenReq {
  name: string
  riskCap?: McpRiskCap
  dailyQuota?: number
  expireDays?: number | null
  webhookUrl?: string
  webhookEvents?: string[]
}

export interface CreateMcpTokenResp {
  id: number
  name: string
  rawToken: string
  tokenPrefix: string
  scope: 'platform' | 'shop'
  riskCap: McpRiskCap
  webhookUrl: string | null
  webhookSecret: string | null
  expiresAt: string | null
}

export interface UpdateMcpWebhookReq {
  id: number
  webhookUrl?: string
  webhookEvents?: string[]
  rotateSecret?: boolean
}

export interface UpdateMcpWebhookResp {
  id: number
  webhookUrl: string | null
  webhookEvents: string[]
  webhookSecret?: string
}

export interface TestWebhookResp {
  ok: boolean
  httpStatus: number
  eventId?: string
  error?: string
}

export const listMcpTokensApi = () =>
  request.get<McpTokenItemVO[]>('/bar/mcp/tokens', undefined, { skipVisitTenant: true })

export const createMcpTokenApi = (data: CreateMcpTokenReq) =>
  request.post<CreateMcpTokenResp>('/bar/mcp/tokens/create', data, { skipVisitTenant: true })

export const revokeMcpTokenApi = (id: number) =>
  request.post<boolean>('/bar/mcp/tokens/revoke', { id }, { skipVisitTenant: true })

export const updateMcpWebhookApi = (data: UpdateMcpWebhookReq) =>
  request.post<UpdateMcpWebhookResp>('/bar/mcp/tokens/webhook', data, { skipVisitTenant: true })

export const testMcpWebhookApi = (id: number) =>
  request.post<TestWebhookResp>('/bar/mcp/tokens/webhook-test', { id }, { skipVisitTenant: true })
