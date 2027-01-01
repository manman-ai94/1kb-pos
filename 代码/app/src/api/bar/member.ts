// 【接口 · 会员储值】查卡、充值、扣卡、流水、撤回充值。
import { request } from '@/utils/request'
import type { ClosedOrder, DayLog } from './orders'

// ---------- 0.6.0 会员储值（模块 member） ----------
export interface MemberCard {
  id: number
  phone: string
  phoneTail: string
  cardNo?: string | null
  name: string
  principalBalance: number
  giftBalance: number
  balance: number
  totalTopup: number
  totalSpend: number
  points?: number
  levelCode?: string
  priceType?: number | null
  discountRate?: number | null
  status: number
}
export const findMemberCard = (phone: string) => request<MemberCard | null>('GET', '/bar/member/find', { phone })
/** 0.9.5 #8 用这张单开台 / 预订登记的 11 位手机号找卡（店员拿不到完整号码时用）。只留了 4 位尾号的单回空，不按尾号猜 */
export const findMemberCardByOrder = (orderId: number) => request<MemberCard | null>('GET', '/bar/member/find', { orderId })
export const getMemberCards = (q?: string) => request<MemberCard[]>('GET', '/bar/member/list', q ? { q } : {})
/** 充值（没有卡就建卡）。金额单位：分；payMethod 1 微信 2 支付宝 3 现金 */
/** 0.6.4 / 1.5.0 #6b：staffId 业绩归属；tableNo / tableOrderId 关联在桌订单 */
export const memberTopup = (body: { cardId?: number; phone?: string; name?: string; principal: number; gift?: number; payMethod: number; payMethodId?: number; staffId?: number; tableNo?: string; tableOrderId?: number; presetId?: number; requestId?: string }) => request<number>('POST', '/bar/member/topup', body)
/** 1.0.9 #22 & 1.0.10 昨日-24 会员列表新增会员 / 后台仅办卡（0 余额建卡，可选实体卡号 cardNo） */
export const createMemberCard = (body: { phone: string; name?: string; cardNo?: string; levelCode?: string; priceType?: number; discountRate?: number }) =>
  request<number>('POST', '/bar/member/create', body)
/** 1.0.9 #22 会员列表手工消费扣减余额（金额单位：分，先本后赠） */
export const manualConsumeMember = (body: { cardId: number; amount: number; reason?: string; requestId?: string }) =>
  request<number>('POST', '/bar/member/manual-consume', body)
/** 一张卡的一条流水。type：1 充值 2 扣卡消费 3 退款退回卡里 4 撤回充值 5 积分调整 6 期初迁入；金额单位分，扣的是负数 */
export interface MemberTxn {
  id: number
  type: number
  principalDelta: number
  giftDelta: number
  pointsDelta?: number
  afterPrincipal?: number | null
  afterGift?: number | null
  afterBalance?: number | null
  afterPoints?: number | null
  amountMasked?: boolean
  balanceMasked?: boolean
  payMethod: number | null
  payMethodId?: number | null
  payMethodName?: string | null
  orderId: number | null
  undone: boolean
  undoStatus?: number
  operatedAt: number
  note: string | null
  who: string | null
  staffId: number | null
  staffName: string | null
  tableNo: string | null
}
/** 一张卡的流水，新的在前，最多 200 条。要能经手现金 */
export const getMemberTxns = (cardId: number) => request<MemberTxn[]>('GET', '/bar/member/txns', { cardId })
/** 撤回一笔充值：卡里的本金、赠送都还够这一笔才撤得了；业绩和提成冲回原归属员工。要能经手现金，还要有退款权限 */
export const memberTopupUndo = (txnId: number, reason?: string, requestId?: string) => request<number>('POST', '/bar/member/topup-undo', { txnId, reason: reason || undefined, requestId: requestId || undefined })
/** 1.5.0 #6b 充值单转单至其他在桌订单（需 canCash，仅当营业日未撤销未日结） */
export const transferTopupTable = (txnId: number, targetOrderId: number) =>
  request<boolean>('POST', '/bar/member/topup/transfer-table', { txnId, targetOrderId })
/** 1.5.0 #6c/#6d 修改充值单下单人（operatorId）或业绩归属（staffId） */
export const updateTopupStaff = (body: { txnId: number; operatorId?: number; staffId?: number }) =>
  request<boolean>('POST', '/bar/member/topup/update-staff', body)
export interface TableTopup {
  id: number
  cardId: number
  phone: string | null
  phoneTail: string | null
  cardName: string | null
  principalDelta: number
  giftDelta: number
  payMethod: number | null
  payMethodId?: number | null
  payMethodName?: string | null
  operatorId?: number | null
  operatorName?: string | null
  staffId: number | null
  staffName: string | null
  tableNo: string | null
  tableOrderId?: number | null
  operatedAt: number
  /** 0.9.0 #1 是否已撤销（充值页签灰化划杠留痕） */
  undone?: boolean
  /** 0 正常 1 通道退款中 2 已撤销 */
  undoStatus?: number
  /** 1.5.0 Carbon P1-2：隐藏充值金额岗位遮罩标记 */
  amountMasked?: boolean
  /** 1.5.0 L3+ UX-1：充值单所属营业日（YYYY-MM-DD） */
  bizDate?: string | null
  /** 1.5.0 L3+ UX-1：是否允许操作（撤销/转单/改人：当营业日且未日结） */
  mutable?: boolean
  /** 1.5.0 L3+ UX-1：不可操作原因 */
  immutableReason?: string | null
}
export const getTodayTopups = (tableNo?: string) =>
  request<TableTopup[]>('GET', '/bar/member/today-topups', tableNo ? { tableNo } : {})
export const sendSmsCode = (phone: string, scene?: string, cardId?: number) =>
  request<{ expiresIn: number; mockCode: string }>('POST', '/bar/member/sms-send', {
    phone: phone || undefined,
    cardId: cardId || undefined,
    scene: scene || 'member_pay',
  })
export const verifySmsCode = (phone: string, code: string, scene?: string) =>
  request<boolean>('POST', '/bar/member/sms-verify', { phone, code, scene: scene || 'member_pay' })
export const memberPay = (orderId: number, cardId: number, amount: number, clearTable?: boolean, requestId?: string, smsCode?: string, requireSms?: boolean, itemIds?: number[], fromPrincipal?: number, fromGift?: number) =>
  request<number>('POST', '/bar/member/pay', {
    orderId, cardId, amount,
    clearTable: clearTable || undefined,
    requestId: requestId || undefined,
    smsCode: smsCode || undefined,
    requireSms: requireSms ? true : undefined,
    itemIds: itemIds && itemIds.length ? itemIds : undefined,
    fromPrincipal: fromPrincipal != null ? fromPrincipal : undefined,
    fromGift: fromGift != null ? fromGift : undefined,
  })

/** 1.0.5 Batch 4A（3A 结账动态会员价）：绑定/取消绑定会员卡启用动态会员价（cardId 传 null 取消） */
export const memberApplyPrice = (orderId: number, cardId: number | null) =>
  request<any>('POST', '/bar/member/apply-price', { orderId, cardId })

/** 1.0.5 Batch 4A（3A + 4A 会员卡结账只读预览） */
export interface MemberPayPreview {
  orderId: number
  due: number
  maxPayable: number
  capAll: number
  capPrincipal: number
  capGift: number
  b0: number
  b1: number
  b2: number
  b3: number
  pUsed: number
  gUsed: number
  deductMode?: number
  minPrincipal?: number
  maxPrincipal?: number
  defaultFromPrincipal: number
  defaultFromGift: number
  hasForbidden: boolean
  hasRestricted: boolean
  memberPriceCardId: number | null
  currentMemberPriceOff: number
  potentialMemberPriceOff: number
  /** 1.6.0 #14 会员等级折扣 / 方案折扣联动预览 */
  levelCode?: string | null
  levelName?: string | null
  levelDiscountMode?: number
  levelDiscountRate?: number
  levelPromoId?: number | null
  levelPromoName?: string | null
  levelPromoAvailable?: boolean
  levelPromoReason?: string | null
  levelPromoMatchedCount?: number
  canToggleMemberDiscount?: boolean
  memberDiscountLockedReason?: string | null
  /** Helium P1-5：若应用该卡会员折扣是否会导致已核销门店满减代金券失格被摘除 */
  wouldDropVoucher?: boolean
  rejectReason: string | null
}
export const memberPayPreview = (orderId: number, cardId?: number | null, itemIds?: number[], amount?: number | null) =>
  request<MemberPayPreview>('GET', '/bar/member/pay-preview', {
    orderId,
    cardId: cardId != null ? cardId : undefined,
    itemIds: itemIds && itemIds.length ? itemIds.join(',') : undefined,
    amount: amount != null ? amount : undefined,
  })

/** 桌台页一次取齐：所有还占着桌、没结清的单的详情（每一张跟 getOrder 回的一样）。0.6.0-Prep 加的，省得一张单调一次 */
export const getOpenDetails = () => request<any[]>('GET', '/bar/order/open-details')
export const getClosedOrders = (date?: string) => request<ClosedOrder[]>('GET', '/bar/order/closed-list', date ? { date } : {})
/** 某个营业日的退单、赠送、退款明细。date 不填是今天；最多往前 7 天。要有交班权限或者能看营业数 */
export const getDayLog = (date?: string) => request<DayLog>('GET', '/bar/order/day-log', date ? { date } : {})

// ---------- 1.0.6 充值方案（不限数量/按比例/赠积分/礼券）、礼品券模板、代金券0实收、会员等级 V0-V9 ----------
export interface PlanTemplateDef {
  templateId: number
  templateName?: string
  couponType?: number
  quantity: number
}
export interface MemberPlan {
  id?: number
  name: string
  /** 1 按方案赠送（固定档） 2 按比例赠送 */
  presetType: number
  principal: number
  gift: number
  minAmount?: number | null
  maxAmount?: number | null
  giftRateBp?: number | null
  giftPoints?: number | null
  pointsRateBp?: number | null
  allowCashier?: boolean
  allowWaiter?: boolean
  allowMember?: boolean
  tag?: string
  giftCoupons?: { productId: number; productName: string; quantity: number; validDays: number }[]
  giftTemplates?: PlanTemplateDef[]
}
export const getMemberPlans = () => request<MemberPlan[]>('GET', '/bar/member/plans')
export const saveMemberPlans = (plans: MemberPlan[]) => request<boolean>('POST', '/bar/member/plans-save', { plans })

export interface CouponTemplateItem {
  productId: number
  productName?: string
  quantity: number
}
export interface CouponTemplateGroup {
  name: string
  pickQty: number
  items: CouponTemplateItem[]
}
export interface CouponTemplate {
  id?: number
  name: string
  /** 1 商品券 2 代金券（纯优惠抵扣，不计入实收） */
  couponType: number
  totalStock: number
  issuedCount?: number
  faceValue?: number | null
  productId?: number | null
  productName?: string | null
  items?: CouponTemplateItem[]
  /** 1.1.3 #12（3A）：商品券单品自选组（每组任选 pickQty 种，可与 items 并存或独立存在） */
  groups?: CouponTemplateGroup[]
  itemLimitMode?: number
  itemLimitJson?: string | null
  /** 1 固定日期 2 领券后相对生效+有效天数 3 相对生效+固定截止 */
  validMode: number
  validStart?: string | null
  validEnd?: string | null
  delayValue?: number | null
  /** 1 天 2 小时 */
  delayUnit?: number | null
  validDays?: number | null
  /** 0 不限 1 应付满 2 应付每满 */
  thresholdMode?: number
  thresholdAmount?: number | null
  maxPerTable?: number | null
  /** 0 全部区域 1 部分区域 */
  areaMode?: number
  areaIds?: number[]
  allowScan?: boolean
  allowWaiter?: boolean
  allowCashier?: boolean
  usageNote?: string | null
  enabled?: boolean
}
export const getCouponTemplates = () => request<CouponTemplate[]>('GET', '/bar/member/coupon-templates')
export const saveCouponTemplate = (body: CouponTemplate) => request<number>('POST', '/bar/member/coupon-template-save', body)
export const toggleCouponTemplate = (id: number, enabled: boolean) => request<boolean>('POST', '/bar/member/coupon-template-toggle', { id, enabled })

export interface RedeemedVoucher {
  couponId: number
  code: string
  name: string
  faceValue: number
  actualDiscount: number
  autoSettled?: boolean
  keptOpenSettled?: boolean
}
export interface RedeemedVoucherBatch {
  count: number
  totalFaceValue: number
  totalActualDiscount: number
  items: RedeemedVoucher[]
  autoSettled?: boolean
  keptOpenSettled?: boolean
}
export const redeemMemberVoucher = (orderId: number, code: string) =>
  request<RedeemedVoucher>('POST', '/bar/member/coupon-redeem-voucher', { orderId, code })
export const redeemMemberVoucherBatch = (orderId: number, codes: string[], confirmOverflow = false) =>
  request<RedeemedVoucherBatch>('POST', '/bar/member/coupon-redeem-voucher-batch', { orderId, codes, confirmOverflow })
export const unredeemMemberVoucher = (orderId: number, couponId: number) =>
  request<boolean>('POST', '/bar/member/coupon-unredeem-voucher', { orderId, couponId })

export interface MemberLevel {
  id?: number
  levelCode: string
  name: string
  sort?: number
  /** 0 仅手工 1 按累计充值 2 按累计消费 */
  upgradeMode: number
  upgradeThreshold: number
  /** 0 零售价 1 会员价 */
  priceType: number
  /** 100 不打折 90 九折 */
  discountRate: number
  /** 1.6.0 #14 折扣模式：0=固定会员折扣率 1=方案折扣(关联bar_promo) */
  discountMode?: number
  /** 1.6.0 #14 discountMode=1 时关联的活动折扣 ID */
  discountPromoId?: number | null
  discountPromoName?: string | null
  discountPromoRate?: number | null
  discountPromoEnabled?: boolean | null
  /** 1.5.0 #3 消费扣款优先顺序：1=优先本金 2=优先赠金 3=按实时余额比例 */
  deductMode?: number
  enabled?: boolean
}
export const getMemberLevels = () => request<MemberLevel[]>('GET', '/bar/member/levels')
export const saveMemberLevels = (levels: MemberLevel[]) => request<boolean>('POST', '/bar/member/levels-save', { levels })
export const deleteMemberLevel = (levelCode: string) => request<boolean>('POST', '/bar/member/level-delete', { levelCode })
export const issueMemberCoupons = (body: { cardId?: number; cardIds?: number[]; items: { templateId: number; quantity: number }[]; reason?: string; requestId?: string }) =>
  request<number>('POST', '/bar/member/coupon-issue', body)
export interface MemberTxnQueryRow {
  id: number
  cardId: number
  customerName: string | null
  phoneDisplay: string | null
  cardNo: string | null
  type: number
  principalDelta: number | null
  giftDelta: number | null
  pointsDelta: number | null
  payMethod: number | null
  payMethodId?: number | null
  payMethodName?: string | null
  orderId: number | null
  tableNo: string | null
  marketingStaffId: number | null
  marketingName: string | null
  waiterName: string | null
  itemsSummary: string | null
  paidItemIds?: number[] | null
  undone: boolean
  undoStatus?: number
  afterPrincipal?: number | null
  afterGift?: number | null
  afterBalance?: number | null
  afterPoints?: number | null
  amountMasked?: boolean
  balanceMasked?: boolean
  operatedAt: number | string | null
  bizDate: string | null
  note: string | null
}
export const queryMemberTxns = (params: {
  startDate?: string
  endDate?: string
  customerName?: string
  phone?: string
  tableNo?: string
  staffId?: number
  waiterName?: string
  productName?: string
  txnType?: 'all' | 'topup' | 'spend' | 'revoke'
  minAmountFen?: number
  maxAmountFen?: number
}) => request<MemberTxnQueryRow[]>('GET', '/bar/member/txn-query', params)
export const updateMemberCard = (body: { cardId: number; name?: string; phone?: string; levelCode?: string; priceType?: number; discountRate?: number; status?: number }) =>
  request<boolean>('POST', '/bar/member/card-update', body)
export const adjustMemberPoints = (body: { cardId: number; delta: number; reason?: string }) =>
  request<number>('POST', '/bar/member/points-adjust', body)
