// 【接口 · 30秒AI零人工开店与支付进件】1.0.0 Batch 4（7A + 8A）
import { API_BASE } from '@/utils/config'
import { ApiError, authHeader, request, unwrap } from '@/utils/request'
import { sessionGen, setSession } from '@/utils/session'

export interface OnboardRegisterResp {
  draftNo: string
  tenantId: number
  shopName: string
  userId: number
  username: string
  accessToken: string
  refreshToken: string
  expiresTime?: number | string
  trialEndAt?: number | string
  agentBound: boolean
}

export interface MenuPreviewItem {
  categoryName: string
  name: string
  priceRaw: string
  priceFen: number | null
  spec: string
  canStore: boolean
  anomaly: boolean
  anomalyReason?: string | null
}

export interface MenuPreviewResult {
  engine: string
  totalCount: number
  anomalyCount: number
  items: MenuPreviewItem[]
}

export interface TablePreviewItem {
  areaName: string
  tableNo: string
  seats: number
  minSpendFen: number
  anomaly?: boolean
  anomalyReason?: string | null
  minSpendRaw?: string
}

export interface TablePreviewResult {
  totalCount: number
  tables: TablePreviewItem[]
}

export interface KycUploadResult {
  fileId: number
  bizType: string
  mime: string
  sizeBytes: number
  signedViewUrl: string
}

export interface KycCheckItem {
  field: string
  status: 'PASS' | 'WARN' | 'FAIL'
  message: string
}

export interface KycPrecheckResult {
  applyId: number
  passed: boolean
  precheckStatus: number
  checks: KycCheckItem[]
}

export interface KycApplyDetail {
  id: number
  tenantId: number
  applyNo: string
  channelCode: string
  configKey: string
  licenseFileId?: number | null
  idFrontFileId?: number | null
  idBackFileId?: number | null
  bankCardFileId?: number | null
  storeFrontFileId?: number | null
  merchantName?: string | null
  creditCodeMask?: string | null
  legalNameMask?: string | null
  legalIdMask?: string | null
  bankNoMask?: string | null
  bankName?: string | null
  precheckStatus: number
  precheckJson?: string | null
  channelApplyNo?: string | null
  status: number
  signUrl?: string | null
  rejectReason?: string | null
  subMchId?: string | null
}

export const sendOnboardSms = (phone: string) =>
  request<{ expiresIn: number; mockCode?: string }>('POST', '/bar/onboarding/sms-send', { phone }, { auth: false })

export async function registerShop30s(body: {
  phone: string
  smsCode: string
  shopName: string
  bossName?: string
  password: string
  inviteCode?: string
  requestId?: string
}): Promise<OnboardRegisterResp> {
  const res = await request<OnboardRegisterResp>('POST', '/bar/onboarding/register', body, { auth: false })
  if (res && res.accessToken && res.tenantId) {
    setSession({ accessToken: res.accessToken, refreshToken: res.refreshToken || '', tenantId: res.tenantId })
  }
  return res
}

export const previewAiMenu = (rawText?: string, imageBase64?: string) =>
  request<MenuPreviewResult>('POST', '/bar/onboarding/menu-preview', { rawText, imageBase64 })

export const confirmAiMenu = (items: Array<{ categoryName: string; name: string; priceFen: number; canStore: boolean }>) =>
  request<{ createdCategories: number; createdProducts: number; skippedDuplicates: number }>('POST', '/bar/onboarding/menu-confirm', { items })

export const previewAiTables = (rawText: string) =>
  request<TablePreviewResult>('POST', '/bar/onboarding/tables-preview', { rawText })

export const confirmAiTables = (tables: TablePreviewItem[]) =>
  request<{ createdAreas: number; createdTables: number; skippedDuplicates: number }>('POST', '/bar/onboarding/tables-confirm', { tables })

export function uploadKycSensitiveFile(bizType: string, filePath: string): Promise<KycUploadResult> {
  const gen = sessionGen()
  return new Promise((resolve, reject) => {
    uni.uploadFile({
      url: API_BASE + '/bar/kyc/file-upload?bizType=' + encodeURIComponent(bizType),
      filePath,
      name: 'file',
      fileType: 'image',
      header: authHeader(),
      success: (res) => {
        try {
          const json = typeof res.data === 'string' ? JSON.parse(res.data) : res.data
          resolve(unwrap<KycUploadResult>(json, '/bar/kyc/file-upload', gen))
        } catch (e: any) {
          reject(e instanceof ApiError ? e : new ApiError(-1, '证照上传失败，请重拍'))
        }
      },
      fail: () => reject(new ApiError(-1, '连不上服务器')),
    })
  })
}

export const getKycApplyDetail = () => request<KycApplyDetail | null>('GET', '/bar/kyc/apply-detail')
export const saveKycApply = (body: Record<string, any>) => request<KycApplyDetail>('POST', '/bar/kyc/apply-save', body)
export const precheckKycApply = () => request<KycPrecheckResult>('POST', '/bar/kyc/apply-precheck', {})
export const submitKycApply = () => request<KycApplyDetail>('POST', '/bar/kyc/apply-submit', {})
export const syncKycApply = () => request<KycApplyDetail>('POST', '/bar/kyc/apply-sync', {})
