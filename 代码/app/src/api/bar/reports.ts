// 【接口 · 报表】出品数量统计、每日经营小结。
import { request } from '@/utils/request'

// ---------- 出品数量统计（增值模块 output，没开通的店调不通） ----------
/**
 * 出品按什么看：day 日（某一个营业日）、shift 班（某一班，按每一轮下单的班次）、week 周（周一到周日）、month 月。
 * 日、周、月按每一轮下单的营业日算
 */
export type OutputRange = 'day' | 'shift' | 'week' | 'month'
/** 出品翻到哪一段（getOutputBoard）。不填的那一样就是"现在"：今天的营业日、进行中的那一班、本月 */
export interface OutputQuery {
  range: OutputRange
  /** 日、周：哪一天（营业日，形如 2026-11-29）；周看的是这一天所在的周一到周日 */
  date?: string
  /** 班：哪一班。往前往后翻用回来的 prevShiftId、nextShiftId */
  shiftId?: number
  /** 月：哪个月，形如 2026-11 */
  month?: string
}
/** 一款酒或一个人的一行 */
export interface OutputRow {
  /** 酒款编号，或者员工编号（"客人自助"是 SELF_ORDER） */
  id: number
  name: string
  picUrl?: string
  /**
   * 出了几份（含送的）：点的 − 退的 + 出品后退的（出品后退的那几份照样做出来了）。
   * 员工那一栏按谁点的数
   */
  quantity: number
  /** 其中送了几份（含按优惠送的）。员工那一栏挂在动手送的人那一行，不按谁点的 */
  giftQuantity: number
  /** 出品后退了几份（已经算在 quantity 里）。员工那一栏挂在动手退的人那一行；套餐按"份数 × 每份几杯"折成杯 */
  voidMadeQuantity: number
  /** 员工那一栏里是不是"客人自助"那一行（客人自己扫码点的），头像写"客" */
  selfOrder?: boolean | null
}
export interface OutputBoard {
  range: OutputRange
  /** 从什么时候算起，毫秒：日、周、月是头一个营业日的早上 6 点；班是这一班开班的时刻（没有这一班时是空） */
  from: number | null
  /** 日、周、月：从哪个营业日到哪个营业日（两头都含），形如 2026-11-29。班是空 */
  fromDate?: string | null
  toDate?: string | null
  /** 班：看的是哪一班。没指定就是进行中的那一班；现在没有进行中的班是空（写"现在没有进行中的班"，还能往前翻） */
  shiftId?: number | null
  /** 班：这一班的日子和起止，给人看的："11月28日 18:00–02:10"。没有这一班是空 */
  shiftText?: string | null
  /** 班：前一班、后一班的编号，往前往后翻用。翻到头是空 */
  prevShiftId?: number | null
  nextShiftId?: number | null
  /** 出了几份（含送的、含出品后退的） */
  quantity: number
  /** 其中送了几份（手动送的加按优惠送的） */
  giftQuantity: number
  /** 送的里面按预设优惠送的几份（"含优惠 1 份"） */
  promoGiftQuantity: number
  /** 出品后退了几份（已经算在出品里，单列出来） */
  voidMadeQuantity: number
  /** 每款酒，从多到少。套餐那一行不算，套餐里的杯照单点的数 */
  products: OutputRow[]
  /** 每个人点了多少，从多到少 */
  staff: OutputRow[]
}
/**
 * 每款酒出了多少份、每个人点了多少份。要能看营业数。
 * 传 OutputQuery 翻到某一段；只传一个 range 是现在那一段（'day' 今天、'shift' 本班、'week' 本周、'month' 本月），老的 'today' 当 'day'。
 * 不能翻到以后、往前最多 5 年，不然报"日期不对"
 */
export const getOutputBoard = (q: OutputQuery | OutputRange | 'today') => {
  const query: OutputQuery = typeof q === 'string' ? { range: q === 'today' ? 'day' : q } : q
  const params: Record<string, string | number> = { range: query.range }
  if (query.date) params.date = query.date
  if (query.shiftId) params.shiftId = query.shiftId
  if (query.month) params.month = query.month
  return request<OutputBoard>('GET', '/bar/output/board', params)
}

// ---------- 每日经营小结（增值模块 digest，没开通的店调不通） ----------
export interface Digest {
  /** 是不是今天 */
  today: boolean
  /** 离今天几天：0 是今天，1 是昨天 */
  daysAgo: number
  /** 给人看的日期，比如"11月29日 周日" */
  dateText: string
  /** 这一天有没有营业记录（还有没结的单也算有） */
  hasData: boolean
  /** 几句大白话，最多七句，后端拼好的，照着画就行 */
  lines: string[]
  /** 实收（收到的减退掉的） */
  income: number
  /** 结了几单（结清的减反结账的） */
  orderCount: number
  /** 这一天的支出、结余。没开通记账、或者看的人不能看账和提成是空 */
  expense: number | null
  balance: number | null
  /** 本月（看以前的日子是当月）累计结余：这个月 1 号（第一个月从开始那天）到这一天。条件同 expense */
  monthBalance: number | null
  /** 打折、减免、抹零、优惠（预设优惠的打折满减，加上按优惠送的酒）一共让了多少：结清记正、反结账记负 */
  offAmount: number
  /** 团购优惠（代金券抵掉的 − 售价）：结清记正、反结账记负 */
  grouponOff: number
  /** 没结的单（跟交班单"未结"同一个口径：还差大于 0 的进行中的单，加上反结账中的；反结账中的还差 0 也算一单，只是不加进金额）：几单、一共还差多少 */
  unpaidCount: number
  unpaidAmount: number
  /** 上面两个是关店时的数（那天最后交的那一班存下的）；假就是现在现算的（看今天、还开着班） */
  unpaidAtClose: boolean
}
/**
 * 某一天的小结。不填日期：关店了是今天的，不然是昨天的。要能看营业数；
 * 花了多少、哪一类开销高那两句（和 expense、balance、monthBalance）只给能看账和提成的人；谁卖得最多要开通业绩和提成
 */
export const getDigest = (date?: string) => request<Digest>('GET', '/bar/digest/get', date ? { date } : {})
