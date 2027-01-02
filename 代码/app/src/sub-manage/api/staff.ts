// 1.1.0 Batch 2：多级部门 + 职位 6 区精细权限 + 员工工号/月赠额/操作日志 API（独立分包，0 占主包）
import { request } from '@/utils/request'

export interface DeptNode {
  id: number
  name: string
  parentId: number
  sort: number
  canBook: boolean
  commissionEnabled: boolean
  isDefault?: boolean
  depth?: number
  staffCount?: number
  children?: DeptNode[]
}

export interface ExtPermsDTO {
  boardVisible?: boolean
  boardShowBizData?: boolean
  tableReserve?: boolean
  tableOpen?: boolean
  tableEdit?: boolean
  tableOrder?: boolean
  tablePostpay?: boolean
  tableVerifyCoupon?: boolean
  tableTopup?: boolean
  tableWineStore?: boolean
  tableWineStoreOther?: boolean
  tableWineTake?: boolean
  tableCheckout?: boolean
  tableOps?: boolean
  tableChangeWaiter?: boolean
  tableTransferOrder?: boolean
  tableViewTurnover?: boolean
  tableCreditSign?: boolean
  tableWipe?: boolean
  tableDiscount?: boolean
  hideTableCardAmount?: boolean
  hideOrderAmount?: boolean
  hideTopupAmount?: boolean
  hideGiftAmount?: boolean
  workbenchModules?: string[] | null
  approveVoid?: boolean
  approveSwap?: boolean
  approveOverGift?: boolean
  approveWine?: boolean
  approveViewLogs?: boolean
  approveStock?: boolean
  approveRecycle?: boolean
}

export interface PositionRow {
  id: number
  name: string
  canVoid: boolean
  canGift: boolean
  giftLimited: boolean
  giftCap: number | null
  giftProductIds?: number[] | null
  discountFloor: number
  canRefund: boolean
  canShift: boolean
  canCash: boolean
  canStoreWineDirect: boolean
  canAuditWine: boolean
  canViewAllWine: boolean
  canSeeSales: boolean
  canSeeBooks: boolean
  canPromo: boolean
  canAdmin: boolean
  staffCount?: number
  editable?: boolean
  assignable?: boolean
  monthlyGiftCap?: number | null
  monthlyCapProvided?: boolean
  extPerms?: ExtPermsDTO | null
}

export interface StaffRow {
  userId: number
  username: string
  nickname: string
  mobile: string | null
  status: number
  owner: boolean
  positionId: number | null
  positionName: string
  deptId?: number | null
  deptName?: string
  staffNo?: string | null
  viewDeptIds?: number[] | null
  viewCategoryIds?: number[] | null
  giftProductIdsOverride?: number[] | null
  customGiftCap?: boolean
  monthlyGiftCap?: number | null
  monthlyGiftUsed?: number
  monthlyGiftLeft?: number | null
  creditSignEnabled?: boolean
  creditSignCap?: number | null
  creditInFlight?: number
  creditLeft?: number | null
  monthAmount?: number | null
  editable: boolean
  /** 1.4.0 #19：非店主编辑平级/上级非店主员工时为 true（仅允许修改姓名/工号/部门） */
  basicProfileEditable?: boolean
}

export interface StaffOpLogRow {
  id: number
  operatorId: number
  operatorName: string
  actionType: string
  targetId?: number | null
  summary: string
  operatedAt?: any
}

export interface StaffApplyRow {
  id: number
  shopCode: string
  nickname: string
  mobile: string
  hasWxBound?: boolean
  /** 1.4.0 #15：是否已通过短信验证（true=已验短信，false=免短信不可绑微信） */
  smsVerified?: boolean
  deptId?: number | null
  deptName?: string
  positionId?: number | null
  positionName?: string
  status: number
  reviewedBy?: number | null
  reviewedByName?: string | null
  reviewedAt?: any
  rejectReason?: string | null
  createdUserId?: number | null
  createTime?: any
  editable?: boolean
}

export interface StaffApplyListResp {
  list: StaffApplyRow[]
  pendingCount: number
  rejectedCount: number
}

export interface StaffApplyApproveResp {
  userId: number
  username: string
  mobile: string
  staffNo: string
  initPassword?: string | null
}

export interface StaffApplyOptionsResp {
  depts: { id: number; name: string }[]
  positions: { id: number; name: string }[]
}

export interface StaffApplyBatchApproveItem {
  applyId: number
  userId: number
  nickname: string
  username: string
  mobile: string
  staffNo: string
  initPassword: string
}

export interface StaffApplyBatchFailItem {
  applyId: number
  nickname: string
  reason: string
}

export interface StaffApplyBatchApproveResp {
  succeeded: StaffApplyBatchApproveItem[]
  failed: StaffApplyBatchFailItem[]
}

export interface StaffApplyBatchActionResp {
  succeeded: number[]
  failed: StaffApplyBatchFailItem[]
}

export const getDeptTree = () => request<DeptNode[]>('GET', '/bar/dept/tree')
export const getDeptList = () => request<DeptNode[]>('GET', '/bar/dept/list')
export const createDept = (body: { name: string; parentId?: number; sort?: number; canBook?: boolean; commissionEnabled?: boolean }) =>
  request<number>('POST', '/bar/dept/create', body)
export const updateDept = (body: { id: number; name: string; parentId?: number; sort?: number; canBook?: boolean; commissionEnabled?: boolean }) =>
  request<boolean>('POST', '/bar/dept/update', body)
export const deleteDept = (id: number) => request<boolean>('POST', '/bar/dept/delete', { id })

export interface PositionRegisterQrResp {
  shopCode: string
  shopName: string
  positionId: number
  positionName: string
  deptId?: number | null
  deptName?: string | null
  posSig: string
  scene: string
  registerPath: string
  wxacode?: {
    mode: string
    base64: string | null
    reason: string | null
  } | null
}

export const getStaffList = () => request<StaffRow[]>('GET', '/bar/staff/list')
export const getPositionList = () => request<PositionRow[]>('GET', '/bar/staff/position-list')
export const getPositionRegisterQr = (positionId: number) =>
  request<PositionRegisterQrResp>('GET', '/bar/staff/position-register-qr', { positionId })
export const createPosition = (body: Partial<PositionRow>) => request<number>('POST', '/bar/staff/position-create', body)
export const updatePosition = (body: Partial<PositionRow>) => request<boolean>('POST', '/bar/staff/position-update', body)
export const deletePosition = (id: number) => request<boolean>('POST', '/bar/staff/position-delete', { id })
export const savePositionGiftProducts = (id: number, productIds: number[] | null) =>
  request<boolean>('POST', '/bar/staff/position-gift-products', { id, productIds })

export const createStaffV2 = (body: {
  nickname: string
  username?: string
  password?: string
  mobile: string
  positionId: number
  deptId?: number | null
  staffNo?: string
  viewDeptIds?: number[] | null
  viewCategoryIds?: number[] | null
  giftProductIdsOverride?: number[] | null
  monthlyGiftCap?: number | null
  customGiftCap?: boolean
  creditSignEnabled?: boolean
  creditSignCap?: number | null
}) => request<{ userId: number; username: string; staffNo: string; initPassword?: string | null }>('POST', '/bar/staff/create-v2', body)

export const updateStaffV2 = (body: {
  userId: number
  nickname: string
  mobile?: string
  positionId?: number | null
  password?: string
  deptId?: number | null
  staffNo?: string
  viewDeptIdsProvided?: boolean
  viewDeptIds?: number[] | null
  viewCategoryIdsProvided?: boolean
  viewCategoryIds?: number[] | null
  giftOverrideProvided?: boolean
  giftProductIdsOverride?: number[] | null
  monthlyCapProvided?: boolean
  monthlyGiftCap?: number | null
  customGiftCap?: boolean
  creditSignProvided?: boolean
  creditSignEnabled?: boolean
  creditSignCap?: number | null
}) => request<boolean>('POST', '/bar/staff/update-v2', body)

export const setStaffStatus = (userId: number, status: number) => request<boolean>('POST', '/bar/staff/status', { userId, status })
export const resetStaffPwd = (userId: number) => request<string>('POST', '/bar/staff/reset-password', { userId })
export const batchSetStaffGiftCap = (body: { userIds: number[]; monthlyGiftCap?: number | null; followPosition?: boolean }) =>
  request<number>('POST', '/bar/staff/batch-gift-cap', body)
export const getStaffOpLog = (params: { operatorId?: number; actionType?: string; pageNo?: number; pageSize?: number }) =>
  request<{ list: StaffOpLogRow[]; total: number }>('GET', '/bar/staff/op-log', {
    operatorId: params.operatorId || undefined,
    actionType: params.actionType || undefined,
    pageNo: params.pageNo || 1,
    pageSize: params.pageSize || 20,
  })

export const getStaffApplyOptions = () =>
  request<StaffApplyOptionsResp>('GET', '/bar/staff/apply/options')
export const getStaffApplyList = (status: 0 | 2 = 0) =>
  request<StaffApplyListResp>('GET', '/bar/staff/apply/list', { status })
export const updateStaffApply = (body: { id: number; nickname: string; mobile: string; deptId?: number | null; positionId?: number | null }) =>
  request<boolean>('POST', '/bar/staff/apply/update', body)
export const approveStaffApply = (id: number) =>
  request<StaffApplyApproveResp>('POST', '/bar/staff/apply/approve', { id })
export const batchApproveStaffApply = (ids: number[]) =>
  request<StaffApplyBatchApproveResp>('POST', '/bar/staff/apply/batch-approve', { ids })
export const rejectStaffApply = (id: number, rejectReason?: string) =>
  request<boolean>('POST', '/bar/staff/apply/reject', { id, rejectReason: rejectReason || undefined })
export const batchRejectStaffApply = (ids: number[], rejectReason?: string) =>
  request<StaffApplyBatchActionResp>('POST', '/bar/staff/apply/batch-reject', { ids, rejectReason: rejectReason || undefined })
export const restoreStaffApply = (id: number) =>
  request<boolean>('POST', '/bar/staff/apply/restore', { id })
export const batchRestoreStaffApply = (ids: number[]) =>
  request<StaffApplyBatchActionResp>('POST', '/bar/staff/apply/batch-restore', { ids })
export const getSimpleCategories = () => request<{ id: number; name: string }[]>('GET', '/bar/category/list')
export const getSimpleProducts = async () => {
  const PAGE = 100
  const seen = new Set<number>()
  const all: { id: number; categoryId: number; name: string; status: number }[] = []
  for (let pageNo = 1; pageNo <= 20; pageNo++) {
    const res = await request<{ list: { id: number; categoryId: number; name: string; status: number }[]; total: number }>(
      'GET',
      '/bar/product/page',
      { pageNo, pageSize: PAGE, status: 0 },
    )
    const list = (res && res.list) || []
    for (const p of list) {
      if (seen.has(p.id)) continue
      seen.add(p.id)
      all.push(p)
    }
    if (list.length < PAGE || pageNo * PAGE >= ((res && res.total) || 0)) break
  }
  return all
}
