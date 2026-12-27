// 【接口 · 业绩提成】业绩、提成规则、提成表、销售业绩排行。
import { request } from '@/utils/request'

// ---------- 业绩和提成（增值模块 perf，没开通的店调不通） ----------
/**
 * 一个人的业绩和提成。金额单位都是分。
 * 业绩照折后实收摊：按分类、时段打折的预设优惠只落在打了折的那几杯上；团购套餐整份给点它的人
 */
export interface PerfLine {
  userId: number | null
  name: string | null
  /** 是不是"客人自助"那一行（客人自己扫码点的，userId 是 SELF_ORDER）：不算任何人的业绩，也没有提成，排最后 */
  selfOrder: boolean | null
  /** 店主那一行：只算业绩和份数，提成都是 0，界面上提成写"不计提成"（只在看得到提成时）。我自己的（getPerfMine）可能是空 */
  owner?: boolean | null
  /** 单数：结清的减掉反结账的 */
  orderCount: number
  /** 业绩 = 结清的 − 退款扣回的 − 反结账冲回的 */
  amount: number
  /** 退款扣回的业绩 */
  refundAmount: number
  /** 退款扣回的提成 */
  clawback: number
  /** 反结账冲回了几次、冲回的业绩、冲回的提成。没有反结账的是 0 */
  reopenCount?: number
  reopenAmount?: number
  reopenCommission?: number
  /** 1.1.2 #10：促销员双轨促销提成与份数 */
  promoCommission?: number
  promoQuantity?: number
  /** 提成 = 按比例的 + 指定酒款的 + 团购套餐的 + 促销提成 − 退款扣回的 − 反结账冲回的 */
  commission: number
}
export interface PerfMine {
  /** 今天的营业日 */
  today: PerfLine
  month: PerfLine
  /** 本班（进行中这一班里我的业绩和提成）。没有进行中的班是空 */
  shift?: PerfLine | null
  /** 全店统一比例，万分之几：500 就是 5% */
  rateBp: number
  /** 指定酒款有几款 */
  fixedCount: number
  /** 单设了每份提成的团购套餐有几个（"团购套餐 2 个"）。整改 D 加的，后端没回当 0 */
  grouponCount?: number
}
export type PerfRange = 'today' | 'week' | 'month'
/** 业绩排行里的一行（和合计）。看的人没有"看账和提成"时，提成那几样是空；界面上提成的数只在 view.books 时显示 */
export interface PerfBoardLine extends Omit<PerfLine, 'clawback' | 'commission' | 'reopenCommission' | 'promoCommission' | 'promoQuantity'> {
  clawback: number | null
  commission: number | null
  reopenCommission?: number | null
  promoCommission?: number | null
  promoQuantity?: number | null
}
export interface PerfBoard {
  range: PerfRange
  total: PerfBoardLine
  /** 业绩高的在前；"客人自助"排最后 */
  list: PerfBoardLine[]
  rateBp: number
  fixedCount: number
  /** 单设了每份提成的团购套餐有几个（"团购套餐 2 个"）。整改 D 加的，后端没回当 0 */
  grouponCount?: number
}
/** 我本班、今天和本月的业绩、提成（自己的，开通了就能看） */
export const getPerfMine = () => request<PerfMine>('GET', '/bar/perf/mine')
/** 全店的业绩排行。要能看营业数；提成那几样要能看账和提成，不然是空 */
/** 6.2 我的提成明细的一行：sale 卖出去的一样酒；refund 退款扣回；reopen 反结账冲回（金额是负的）。单位：分 */
export interface PerfMyLine {
  kind: 'sale' | 'promo_sale' | 'refund' | 'reopen' | 'topup' | 'topup_undo'
  name: string
  quantity: number
  tableNo: string
  at: number | null
  amount: number
  commission: number
  fixed: boolean
  rateBp: number
  promoMode?: number
}
/** 6.2 我这一班的提成明细（没有进行中的班就是今天的），新的在前 */
export const getPerfMineLines = () => request<PerfMyLine[]>('GET', '/bar/perf/mine-lines')
export const getPerfBoard = (range: PerfRange) => request<PerfBoard>('GET', '/bar/perf/board', { range })
/** 提成规则里的一款指定酒款：每卖一份提多少。金额单位：分 */
export interface PerfRuleProduct {
  productId: number
  /** 酒单上现在的名字；酒单上删掉了的是保存规则时的名字 */
  name: string
  picUrl?: string | null
  /** 现在的售价。酒单上删掉了的是空 */
  price: number | null
  /** 酒单上删掉了（店主下次保存规则时自动去掉） */
  removed: boolean
  /** 1.0.5 Batch 4A：1 固定金额(分/份) 2 按实收比例(万分之几) */
  mode?: number | null
  /** 每卖一份提多少（分）。0 是这款不计提成；mode=2 时为空 */
  amount: number | null
  /** 按实收比例（万分之几，仅 mode=2 有值） */
  rateBp?: number | null
  /** 本月卖了几份。没有"看营业数"的人是空 */
  monthQuantity: number | null
  /** 本月这款提了多少（不含店主的）。没有"看账和提成"的人是空 */
  monthCommission: number | null
}
/** 1.3.0 Slice 4：服务员业绩阶梯档位（分 / 万分比，左闭右开 [minAmount, maxAmount)，末档 maxAmount=null） */
export interface WaiterTier {
  minAmount: number
  maxAmount: number | null
  rateBp: number
}
/** 提成规则里的一个团购套餐（整改 C）：每卖一份提多少。没在这里的套餐，分到的业绩按全店比例算；套餐里的杯不算提成 */
export interface PerfRuleGroupon {
  grouponId: number
  /** 套餐现在的名字；后台删掉了的是保存规则时的名字 */
  name: string
  /** 1 美团 2 抖音 */
  platform: number
  /** 现在的团购价。后台删掉了的是空 */
  price: number | null
  removed: boolean
  /** 每卖一份提多少。0 是这个套餐不计提成 */
  amount: number
  monthQuantity: number | null
  monthCommission: number | null
}
/** 现在的提成规则（店员手机上"提成规则"、业绩页规则摘要用）。金额单位：分 */
export interface PerfRule {
  /** 全店统一比例，万分之几：500 就是 5%（按折后实收算） */
  rateBp: number
  /** 0.6.4 会员充值本金提成比例，万分之几（默认 500 = 5%） */
  topupRateBp?: number
  /** 1.3.0 Slice 4：服务员业绩阶梯提成（空数组 = 0%） */
  waiterTiers?: WaiterTier[]
  /** 这一版从什么时候起算，毫秒。从没设过是空 */
  effectiveFrom: number | null
  /** 这一版从哪个营业日起，形如 2026-11-30（"11月30日起"）：班没交、过了早上 6 点改的也算开班那天。从没设过是空 */
  effectiveDate?: string | null
  products: PerfRuleProduct[]
  /** 单设了每份提成的团购套餐。没有是空列表 */
  groupons: PerfRuleGroupon[]
  /** 第一次设规则时能不能选"本月已结的单也算"（只对店主是真；商家端用不上） */
  canBackdate?: boolean
  /** 这一版是第一次设规则时选了"本月已结的单也算"的（从本月 1 号算起） */
  backdated?: boolean
}
/** 现在的提成规则。开通了业绩和提成人人能看；本月售出要能看营业数、本月提成要能看账和提成，不然那两样是空 */
export const getPerfRule = () => request<PerfRule>('GET', '/bar/perf/rule')

/** 1.3.0 Slice 4：服务员阶梯提成动态周期汇总行（单位：分；无看账权时提成字段为 null） */
export interface WaiterPerfRow {
  staffId: number | null
  staffName: string | null
  owner?: boolean | null
  orderCount: number
  itemCount: number
  amount: number
  commissionableAmount: number
  nonCommissionableAmount: number
  matchedTierRateBp: number | null
  tierCommission: number | null
  fixedCommission: number | null
  totalCommission: number | null
}
export interface WaiterPerfSummary {
  fromDate: string
  toDate: string
  tiers: WaiterTier[]
  total: WaiterPerfRow
  list: WaiterPerfRow[]
  zeroList: { staffId: number; staffName: string }[]
}
export const getWaiterPerfSummary = (fromDate?: string, toDate?: string) => {
  const q: Record<string, string> = {}
  if (fromDate) q.fromDate = fromDate
  if (toDate) q.toDate = toDate
  return request<WaiterPerfSummary>('GET', '/bar/perf/waiter-summary', q)
}

// ---------- 0.6.4 销售业绩排行（老板看板"完整排行"）----------
/** amount 是折后算进业绩的钱，salesAmount 是折前原价，cardPaid 只有扣卡消费那一条有；commission 在没有"看账和提成"权限时是空 */
export interface TeamRankItem { name: string; quantity: number; amount: number; salesAmount?: number; cardPaid?: number; commission: number | null; topup: boolean; tag: string
  /** 0.9.4 #4 这一样计不计提：计提 true、不计提和送的 false、充卡那一行空 */
  commissionable?: boolean | null }
/** 0.9.4 #4 单上的一路收款。method：1 微信 2 支付宝 3 现金 4 团购券 5 会员本金 6 会员赠送；充卡那一路 label 是"充值·微信"这种；金额单位分；commissionable 取结清那一刻冻结的开关 */
export interface TeamRankPayMethod { method: number; label: string; amount: number; commissionable: boolean }
export interface TeamRankBill {
  /** order 消费（可含本桌充卡）、topup 没有对应消费单的充卡、member_spend 扣卡消费（不计业绩） */
  kind: 'order' | 'topup' | 'member_spend'
  orderId: number | null; tableNo: string; at: number; payText: string; selfOrder: boolean
  amount: number; salesAmount: number; topupAmount: number; cardPaid: number; note: string
  /** 没有"看账和提成"权限的人，后端回空（不是 0） */
  commission: number | null
  items: TeamRankItem[]
  /** 0.9.4 #4 这张单按收款方式拆开 */
  payMethods?: TeamRankPayMethod[]
}
/**
 * 0.9.3 #12 每人新加 5 项（分，老后端没有）：commissionableAmount 计提金额、nonCommissionableAmount 不计提金额、
 * deductAmount 扣减业绩、effectiveAmount 有效业绩（= 计提 − 扣减）、topupAmount 充值业绩（原来就有）；
 * effectiveCommission 有效业绩那部分的提成、topupCommission 充值提成（看不了提成的人是空）
 */
export interface TeamRankStaff { userId: number; name: string; amount: number; salesAmount: number; orderCount: number; topupAmount: number; bookedTables: number; bills: TeamRankBill[]; commissionableAmount?: number | null; nonCommissionableAmount?: number | null; deductAmount?: number | null; effectiveAmount?: number | null; effectiveCommission?: number | null; topupCommission?: number | null
  /** 0.9.4 #4 销售金额 = 计提 + 不计提，不含充值（分） */
  orderSalesAmount?: number | null }
export interface TeamRank { totalAmount: number; totalSales: number; bookedTables: number; staff: TeamRankStaff[]
  /** 0.9.4 #4 全员有效业绩合计、全员销售金额合计（计提 + 不计提，不含充值），分 */
  totalEffective?: number | null; totalOrderSales?: number | null }
/** 一段时间的销售业绩排行和每人每桌的明细。口径：酒水实收加会员卡充值本金算业绩，扣卡消费不算。要能看营业数。参数跟 getPulse 一样 */
export const getTeamRank = (range: 'today' | 'week' | 'month', opt: { date?: string; back?: number } = {}) => {
  const q: Record<string, string | number> = { range }
  if (opt.date) q.date = opt.date
  if (opt.back) q.back = opt.back
  return request<TeamRank>('GET', '/bar/work/team-rank', q)
}
