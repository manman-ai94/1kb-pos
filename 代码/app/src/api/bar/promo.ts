// 【接口 · 预设优惠】优惠方案。
import { request } from '@/utils/request'

// ---------- 预设优惠（增值模块 promo，没开通的店调不通） ----------
/**
 * 一条优惠在这张单上的样子（Promo.state，带了 orderId 取才有）：
 * - on 用着（打折、满减）：亮着，下面写让了多少（off）；我能不能取消、换掉看 canTouch
 * - gifted 已送（送酒的这张单用过了）：亮着，写"已送"，点不动
 * - ok 能用：下面写方式和时段，点了就用（打折、满减之间直接换）
 * - no 不能用：灰的，点一下在下面写原因（hint）
 * - blocked 已经用了别的：送酒和打折满减互斥时才有，hint 写"已用「熟客 9 折」"
 */
export type PromoState = 'on' | 'gifted' | 'ok' | 'no' | 'blocked'
/** 结账时能选的一条优惠。金额单位：分 */
export interface Promo {
  id: number
  name: string
  /** 1 打折 2 满减 3 送一杯指定的酒 */
  type: number
  rate?: number | null
  threshold?: number | null
  reduce?: number | null
  categoryIds?: number[]
  productIds?: number[]
  validStartDate?: string | null
  validEndDate?: string | null
  allowScan?: boolean
  allowCashier?: boolean
  stackWithMember?: boolean
  stackWithPromo?: boolean
  autoApplyCashier?: boolean
  autoApplyScan?: boolean
  enabled?: boolean
  editable?: boolean
  monthCount?: number | null
  monthAmount?: number | null
  /** 方式，给人看的：8 折、满 300 减 30、送金汤力 1 杯 */
  ruleText: string
  /** 时段，给人看的：每天 19:00–21:00、不限。过了时段照样能点，只给时段里下单的那几轮打折 */
  timeText: string
  /** 能用的酒，给人看的："招牌、金汤力"（酒单上删掉的后面写"（已删除）"）。不限范围的打折写"整单"，不限范围的满减、送酒是空 */
  scopeText?: string | null
  /** 在这张单上的样子。不带 orderId 取的是空 */
  state?: PromoState | null
  /**
   * 原因（no、blocked）："还差 ¥26 才满 300""没有 19:00–21:00 点的招牌""已用「熟客 9 折」"。
   * 用着但这会儿让 0 元的（on）也写为什么。没有是空
   */
  hint?: string | null
  /** 让多少：on 是现在让的，ok 是用上会让多少。别的是空 */
  off?: number | null
  /** on 的那条：我能不能取消、换掉（别人用的，要店主、他本人或者岗位能用这一条的人）。别的是空 */
  canTouch?: boolean | null
  /** 1.0.14 on 的那条：是否为系统自动参与挂载 */
  auto?: boolean | null
  /** v1.1.2 #3 ok 态动作提示：stack=直接叠加、replace=替换互斥活动、apply=首次应用 */
  stackAction?: 'stack' | 'replace' | 'apply' | null
}
export interface AppliedPromoItem {
  promoId: number
  name: string
  type?: number | null
  rate?: number | null
  ruleText?: string | null
  off: number
  auto?: boolean
  stackWithPromo?: boolean
  stackWithMember?: boolean
  canTouch?: boolean
  byName?: string | null
}
export interface PromoSaveBody {
  id?: number
  name: string
  type: number
  rate?: number | null
  threshold?: number | null
  reduce?: number | null
  categoryIds?: number[]
  productIds?: number[]
  validStartDate?: string | null
  validEndDate?: string | null
  allowScan?: boolean
  allowCashier?: boolean
  stackWithMember?: boolean
  stackWithPromo?: boolean
  autoApplyCashier?: boolean
  autoApplyScan?: boolean
  enabled?: boolean
}
export const getPromoList = () => request<Promo[]>('GET', '/bar/promo/list')
export const createPromo = (body: PromoSaveBody) => request<number>('POST', '/bar/promo/create', body)
export const updatePromo = (body: PromoSaveBody) => request<{ dropped: string[] }>('POST', '/bar/promo/update', body)
export const enablePromo = (id: number, enabled: boolean) => request<boolean>('POST', '/bar/promo/enable', { id, enabled })
export const deletePromo = (id: number) => request<boolean>('POST', '/bar/promo/delete', { id })
/**
 * 结账页能选的优惠。不带 orderId：我的岗位能用的、启用着的（店主都能用），没有状态。
 * 带 orderId（结账页一定带）：再加上这张单正在用的、用过的那条（不管我能不能用），每条多 state、hint、off、canTouch。
 * 每做完一件事（用、取消、打折、加单、退单……）重新取一次
 */
export const getUsablePromos = (orderId?: number) => request<Promo[]>('GET', '/bar/promo/usable', orderId ? { orderId } : {})
/**
 * 用一条优惠。什么时候都能点，过了时段也能。打折、满减之间直接换成新的（换掉的是别人用的，要店主、他本人或者岗位能用那一条的人）。
 * 单上有手动折扣：不带 confirmReplace 先报 PROMO_REPLACES_MANUAL（"替换店长的 8 折 · 应收 ¥122.40"），
 *   按钮变"确认换"，再点一下带 confirmReplace 才换（手动折扣清掉；换掉别人给的手动折扣也要相应权限）。
 * 岗位不在这条优惠里报"你的岗位不能用这条优惠"；这张单上一样能用的酒都没有、满减不够门槛，报原因
 */
export const applyPromo = (orderId: number, promoId: number, confirmReplace?: boolean) =>
  request<boolean>('POST', '/bar/promo/apply', { orderId, promoId, confirmReplace: confirmReplace || undefined })
/** 把一张单上用的打折、满减取消掉（v1.1.2 支持传 promoId 单条撤销；不传全撤） */
export const removePromo = (orderId: number, promoId?: number) =>
  request<boolean>('POST', '/bar/promo/remove', promoId ? { orderId, promoId } : { orderId })
/** 一条优惠用了几次、让了多少（交班单的 promos、getPromoUsage 的 list）。金额单位：分 */
export interface PromoUseLine {
  promoId: number
  /** 优惠名（用的那一刻存下的） */
  name: string
  /** 方式，给人看的：9 折、满 300 减 30、送金汤力 1 杯。只有 getPromoUsage 回 */
  ruleText?: string | null
  count: number
  amount: number
}
export type PromoUsageRange = 'today' | 'week' | 'month'
/** 一段时间里预设优惠的用量：一共几次、让了多少，每一条一行（让得多的在前）。金额单位：分 */
export interface PromoUsage {
  count: number
  amount: number
  list: PromoUseLine[]
}
/**
 * 预设优惠用了几次、让了多少：今天、本周、本月（按营业日）。要能看营业数（老板工作台"优惠 · 5 次 · ¥96"点开看每一条）。
 * 打折满减按结清的单数（反结账的减掉，挂着让了 0 元的不算）；送酒按送的次数，送了又退的冲掉钱、次数不减；结清后退款不改这个数
 */
export const getPromoUsage = (range: PromoUsageRange) => request<PromoUsage>('GET', '/bar/promo/usage', { range })
