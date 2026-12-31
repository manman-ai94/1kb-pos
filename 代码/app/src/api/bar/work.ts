// 【接口 · 工作台和门店设置】老板看板的数、风控、员工和岗位、门店设置。
import { request } from '@/utils/request'
import { noteBizDate } from '@/utils/session'
import type { DayLog } from './orders'

// ---------- 工作台 ----------
/** 我这一班的业绩。没有进行中的班，shiftId 是空、数都是 0 */
export interface WorkMine {
  amount: number
  /** 本班结清的单里，有几张单上有我点的酒 */
  orderCount: number
  shiftId: number | null
}
/** 老板工作台上的数。金额单位都是分。今天、本周、本月都按营业日算 */
export interface BossBoard {
  /** 今天的营业日，形如 2026-11-29 */
  bizDate: string
  /** 今天的营业日是星期几：1 周一 …… 7 周日。界面上要字用 utils/format 的 weekday(bizDate) */
  weekday: number
  today: number
  /** 上周同一天、到这个钟点为止的实收。没有就是 0 */
  lastWeekSameTime: number
  week: number
  month: number
  /** 走势从几点画起：今天最早那一班开班的钟头，毫秒。今天还没开过班是空 */
  dayStart: number | null
  /** 今天每个钟头的实收，从 dayStart 那个钟头排起 */
  hourly: number[]
  /** 今天结清了几单（反结账的减掉） */
  orderCount: number
  methods: { method: number; amount: number }[]
  /**
   * 店员业绩。店里没开通业绩和提成时是空列表。
   * 客人自己扫码点的那一行 userId 是 0（SELF_ORDER），名字是"客人自助"，排最后
   */
  staff: { userId: number; name: string; amount: number; orderCount: number }[]
  /** 赠送：手动送的几份、多少钱，扣掉送了又退的（送了又退的那杯算退单）。按优惠送的算在 promoCount、promoAmount 里 */
  giftCount: number
  giftAmount: number
  /** 退单：全部，含出品后退 */
  voidCount: number
  voidAmount: number
  /** 其中出品后退：几份、多少钱（"3 份 · 出品后 1 份"） */
  voidMadeCount: number
  voidMadeAmount: number
  /** 今天谁出品后退了几份、多少钱（记在动手退的人头上），多的在前 */
  voidMadeBy: { userId: number; name: string; count: number; amount: number }[]
  /**
   * 预设优惠：今天用了几次、让了多少（打折满减按结清的单数、反结账的减掉，挂着让了 0 元的不算；加上按优惠送的酒）。
   * 今天没用过是 0。界面上只在开通了预设优惠、今天用过时显示"优惠 · 5 次 · ¥96"，点开看每一条用 getPromoUsage
   */
  promoCount: number
  promoAmount: number
  refundCount: number
  refundAmount: number
}
/** "客人自助"（客人自己扫码点的，没有点单人）在业绩、出品、工作台里的编号。界面上头像写"客" */
export const SELF_ORDER = 0
/** 我这一班的业绩。要开通业绩和提成，没开通报"还没开通"（MODULE_OFF） */
export const getWorkMine = () => request<WorkMine>('GET', '/bar/work/mine')
/** 老板工作台。要能看营业数；没开通业绩和提成时 staff 是空列表。顺手记下今天的营业日 */
/** 6.2 老板看板的一组数（金额单位：分）。走势：今晚每个点是到那个钟头的累计，本周一天一个点，本月 7 天一段、最后一个点是合计 */
export interface Pulse {
  bizDate: string
  rev: number
  orders: number
  /** 各渠道实收。键：1 微信 2 支付宝 3 现金 4 团购券 */
  methods: Record<string, number>
  /** 0.9.4 #5 今日、单日是营业日 7 刻度 06:00…次日06:00；future：今天还没到的刻度（不画线） */
  points: { label: string; rev: number; orders: number; future?: boolean }[]
  /** 这一段的支出（含固定开销摊到这几天的）。没开通记账、或者看不了账是空 */
  expense?: number | null
  fixed?: number | null
  /** 这一段从哪个营业日到哪个营业日（后端回的是 [年, 月, 日]） */
  from?: any
  to?: any
  /** 这一段里每个人的业绩，高的在前（开通了业绩和提成才有）。金额单位：分 */
  /** 0.9.4 #4 按有效业绩（业绩 − 充值本金）排；effectiveAmount 是分 */
  staff?: { name: string; amount: number; orderCount?: number; effectiveAmount?: number | null }[] | null
  /** 会员扣卡消费（本金 + 赠送），分 */
  memberSpend?: number | null
  /** 0.9.3 #17 会员扣卡里扣的本金、扣的赠送（分）。两者之和 = memberSpend。老后端没有这两个字段 */
  memberPrincipalSpend?: number | null
  memberGiftSpend?: number | null
  /** 0.9.3 #18 收款总额（分）= 营业额 + 会员充值 − 会员消费 = 四渠道 + 会员充值，后端算好的 */
  totalReceived?: number | null
  /** 0.9.3 #18 营业额（分），后端有就用它，没有前端照旧用 实收 + 会员消费 */
  turnover?: number | null
  /** 0.9.3 #15 这一段的营业时段文案（如 12-16 06:00–次日06:00） */
  bizPeriodLabel?: string | null
  /** 1.5.0 #11/#12：自然营业日、相对自然日滞后天数、是否已提前推进至次日 */
  naturalBizDate?: string | number[] | null
  bizLagDays?: number | null
  preAdvanced?: boolean | null
  /** 1.3.0 Slice 3：自定义（计入实收）通道合计、不计入实收合计、各支付方式细分列表 */
  otherRev?: number | null
  nonRevAmount?: number | null
  methodItems?: { payMethodId: number | null; legacyMethod: number; name: string; countInRev: boolean; amount: number }[] | null
}
/** 6.2 风控日志里今天的另外几样：method 改收款方式、credit 签单、shift 盲盘交班（amount 是现金差额）。金额单位：分 */
export interface AuditEntry {
  /** reserve：预订取消（status 2 退定金 3 没收；signer 是客人称呼，amount 是定金） */
  kind: 'method' | 'credit' | 'shift' | 'reserve'
  at: number | null
  orderId?: number | null
  tableNo?: string | null
  amount?: number | null
  fromMethod?: number | null
  toMethod?: number | null
  fromPayMethodName?: string | null
  toPayMethodName?: string | null
  signer?: string | null
  status?: number | null
  cashCounted?: number | null
  pending?: boolean | null
  who?: string | null
}
/** 不带日期是今天的；带 from、to（营业日，两头都含）是看板翻到过去时用的，要能看营业数 */
export const getAudit = (from?: string, to?: string) => request<AuditEntry[]>('GET', '/bar/work/audit', from && to ? { from, to } : {})
/**
 * 看板的一段：today 一天、week 一周（周一到周日）、month 一个自然月。
 * date 是那一段里的任意一天（不填是今天），back 是再往前翻几段（1 = 昨日、上周、上月）。不能翻到以后
 */
export const getClosingMeta = () => request<{ bizDate?: string; nights?: number; lastSettleAt?: number | null }>('GET', '/bar/work/closing-meta')

export const getPulse = (range: 'today' | 'week' | 'month', opt: { date?: string; back?: number } = {}) => {
  const q: Record<string, string | number> = { range }
  if (opt.date) q.date = opt.date
  if (opt.back) q.back = opt.back
  return request<Pulse>('GET', '/bar/work/pulse', q)
}
/** 看板翻到过去时用：一段营业日（两头都含，最多 62 天）的退单、赠送、退款明细。要能看营业数 */
export const getRangeLog = (from: string, to: string) => request<DayLog>('GET', '/bar/order/range-log', { from, to })
export const getWorkBoss = async () => {
  const board = await request<BossBoard>('GET', '/bar/work/boss')
  noteBizDate(board?.bizDate)
  return board
}

// ---------- 门店设置 ----------
export interface ShopSetting {
  /** 固定备用金，单位：分。开班时先填好它，自动开班直接用它 */
  floatAmount: number
  /** 0.8.0 #14 付款后是否默认自动清台 */
  autoClearAfterPay?: boolean
  /** 0.9.6 #4 未结订单超时自动取消分钟数（0=关闭，默认 10） */
  unpaidCancelMinutes?: number
  /** 0.9.0 #11 看板勾选显示的模块列表（null=全显） */
  dashboardCards?: string[] | null
}
export const getShopSetting = () => request<ShopSetting>('GET', '/bar/shop/setting')
export const saveAutoClearSetting = (autoClearAfterPay: boolean) =>
  request<boolean>('POST', '/bar/shop/auto-clear-save', { autoClearAfterPay })
export const saveUnpaidCancelMinutes = (minutes: number) =>
  request<number>('POST', '/bar/shop/unpaid-cancel', { minutes })
export const saveDashboardCards = (cards: string[] | null) =>
  request<boolean>('POST', '/bar/shop/dashboard-cards-save', { cards })

/** 0.9.3 #12 门店六种支付方式算不算业绩（计提）。会员本金、会员赠送默认不计（老板 2026-12-16 拍板：避免充卡和扣卡同一笔钱算两次） */
export interface PayCommission {
  wx: boolean
  ali: boolean
  cash: boolean
  groupon: boolean
  memberPrincipal: boolean
  memberGift: boolean
}
export const getPayCommission = () => request<PayCommission>('GET', '/bar/shop/pay-commission')
/** 只有店主能改；改了只影响以后新结清的单（结清那一刻的规则冻结在快照里） */
export const savePayCommission = (body: PayCommission, requestId?: string) =>
  request<PayCommission>('POST', '/bar/shop/pay-commission', { ...body, requestId: requestId || undefined })

/** 0.9.5 #14 桌台排行里一张单的一行（金额是分）：要收钱的那行是折后金额，送的是 0，退掉的是原价 */
export interface DashboardTableOrderItem {
  name: string
  quantity: number
  amount: number // 分
  gifted?: boolean
  voided?: boolean
}
/** 0.9.5 #14 这一段落在某张桌上的一张单（没取消的） */
export interface DashboardTableOrder {
  orderId: number
  orderNo: string
  openedAt: any
  closedAt?: any
  status: number // 0 在座 / 1 已结清
  staffName: string
  totalAmount: number // 分
  paidAmount: number // 分
  payText: string
  items: DashboardTableOrderItem[]
}
export interface DashboardCardsData {
  from: string
  to: string
  visibleCards?: string[] | null
  categories: { id: number; name: string }[]
  /** 0.9.5 #14 全店区域（按 sort、id） */
  areas?: { id: number; name: string }[]
  /** 0.9.5 #14 areaId：没有区域、散客是 0（areaName "其他"）；「A1-复1」按主桌的区域。orders：开台晚的在前，每桌最多 30 张 */
  tableRank: { tableNo: string; totalAmount: number; orderCount: number; guests: number; areaId?: number; areaName?: string; orders?: DashboardTableOrder[] }[]
  productSalesRank: { productId: number; name: string; categoryId: number; categoryName: string; soldQty: number; soldAmount: number }[]
  outputStatus: { productId: number; name: string; categoryId: number; categoryName: string; soldQty: number; giftQty: number; outputQty: number; unitName?: string }[]
  staffGifts: {
    staffId: number
    staffName: string
    totalAmount: number
    totalQty: number
    items: { tableNo: string; productName: string; quantity: number; amount: number; reason: string; operatedAt: any }[]
  }[]
  /** 0.9.3 #11 + 1.3.0 Slice 4：计提/不计提、命中阶梯比例、阶梯业绩提成、单品固定提成、总提成（单位分，无看账权为 null） */
  waiterOrderRank: {
    staffId: number
    staffName: string
    owner?: boolean | null
    amount: number
    itemCount: number
    orderCount: number
    commissionableAmount?: number | null
    nonCommissionableAmount?: number | null
    matchedTierRateBp?: number | null
    tierCommission?: number | null
    fixedCommission?: number | null
    totalCommission?: number | null
  }[]
  topupMethods?: { method: number; label: string; amount: number; count: number }[]
  topupLogs?: {
    txnId: number
    payMethod: number
    payLabel: string
    amount: number
    undo: boolean
    undone: boolean
    tableNo: string
    cardName: string
    phoneTail: string
    staffName: string
    at: any
  }[]
}

export const getDashboardCards = (range: 'today' | 'week' | 'month', opt: { date?: string; back?: number } = {}) => {
  const q: Record<string, string | number> = { range }
  if (opt.date) q.date = opt.date
  if (opt.back) q.back = opt.back
  return request<DashboardCardsData>('GET', '/bar/work/dashboard-cards', q)
}
