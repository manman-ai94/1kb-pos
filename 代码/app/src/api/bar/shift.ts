// 【接口 · 交班】开班、交班盲盘、交班单、班内现金支出。
import { request } from '@/utils/request'
import { noteShift } from '@/utils/session'
import type { AdjustLog, RefundLog, ReopenLog } from './pay'
import type { PromoUseLine } from './promo'

// ---------- 交班 ----------
/** 一张没结的单（交班单里逐张列，照 UnpaidLine）。金额单位：分 */
export interface UnpaidLine {
  orderId: number
  tableNo: string
  /** 开台时间，毫秒 */
  openedAt: number
  /** 还差多少。反结账中多收时是负数；反结账中的就算是 0 也列上 */
  remaining: number
  /** 反结账中 */
  reopened: boolean
}
/** 一次备用金、实点现金的改动（照 ChangeLine）。金额单位：分 */
export interface ShiftChange {
  /** 改的哪一样：1 备用金 2 实点现金 */
  field: number
  /** 什么时候改的：1 开班时（填的跟固定备用金不一样）2 营业中店主改 3 交班后店主改 */
  stage: number
  fromAmount: number
  toAmount: number
  changedByName: string
  changedAt: number
}
/** 模块往交班单里加的一块（比如存取酒）。核心不认识里面是什么，照格式画出来就行 */
export interface ReportPart {
  /** 哪个模块：wine 存酒取酒…… */
  module: string
  /** 这一块叫什么，比如"存取酒" */
  title: string
  /** 几个格子，比如 { label: '存', value: '3 瓶' } */
  cells: { label: string; value: string }[]
  /** 逐条记录：几点（毫秒）、做了什么、谁 */
  rows: { at: number; text: string; who: string }[]
}
/** 交班单上团购券的一行：一个平台的套餐券、代金券合在一起，手填的单列。金额单位：分 */
export interface GrouponRow {
  /** 1 美团 2 抖音；以前记的团购券没有平台，是空（写"平台未记"） */
  platform: number | null
  /** 手填的 */
  manual: boolean
  /** 几张。净数：本班收的减本班退的（结清后在本班退了以前收的券，记负数），可以是负的 */
  count: number
  /** 多少钱，净数，可以是负的 */
  amount: number
}
/** 交班单上本班收的一次团购券（同一次记的几张合成一行）。金额单位：分 */
export interface GrouponLog {
  /** 同一次记的第一张那一笔收款的编号 */
  batchId: number
  orderId: number
  tableNo: string
  /** 1 美团 2 抖音；以前记的是空 */
  platform: number | null
  /** 怎么记的：1 套餐 2 代金券 3 手填（以前记的补成了手填；补老数据之前是空，按手填看） */
  type: number | null
  /** 团购项目的名字。手填的是空 */
  name: string | null
  /** 几张 */
  count: number
  /** 一共多少钱（套餐是团购价、代金券是售价、手填是填的数） */
  amount: number
  /** 代金券一共抵掉多少。别的记法是 0 */
  offset: number
  /** 填了码的那几张的券码尾号（"…567812"），按记的先后。没填码的不在里面 */
  codeTails: string[]
  receivedByName: string
  /** 几点收的，毫秒 */
  receivedAt: number
  /** 后来退了几张（到这张交班单算出来的那一刻为止） */
  refundedCount: number
}
/**
 * 一班的账（交班单）。金额单位都是分。
 * 打折、减免、抹零分开列，整单作废，反结账，几样明细，模块加的块：这几项是整改 A 新加的。
 * 以前交的班存下来的交班单里没有，读出来是 0 和空列表；整改 A 之前交的老交班单，打折、减免、抹零三样不显示，
 * 照旧显示一格合计的"优惠"（用 isOldReport() 认）。
 * 团购那一块（grouponRows 起那几样、operators 里的两个张数）是整改 C 新加的：以前交的班没有，读出来是 0 和空列表，页面上不显示。
 * 预设优惠、出品后退（promoOff、promo、voidMade 开头那几样，operators 里的 promoOff、promoAmount、voidMadeAmount，
 * adjusts 里的 afterMade、madeSetByName、promoName）是整改 D 新加的：以前交的班同样是 0、空列表、空；那时预设优惠让的钱混在打折、减免里
 */
export interface ShiftReport {
  received: number
  wechat: number
  alipay: number
  cash: number
  /** 团购券：本班收的减本班退的（净数）。等于 grouponRows 的金额加起来 */
  groupon: number
  /** 订单：结清的单数（反结账的减掉） */
  orderCount: number
  refundCount: number
  refundAmount: number
  /**
   * 优惠合计：有优惠的单有几张，一共让了多少 = 打折 + 减免 + 代金券 + 抹零 + 预设优惠的打折满减（promoOffAmount）+ 会员价（memberPriceAmount）。
   * 团购优惠、按优惠送的酒不在里面。整改 D 之前交的班是前三样（预设优惠让的混在打折、减免里）；整改 A 之前交的班只有这一个数
   */
  discountCount: number
  discountAmount: number
  /** 手动打折：几单、让了多少 */
  rateCount: number
  rateAmount: number
  /** 手动减免 */
  reduceCount: number
  reduceAmount: number
  /** 1.4.0 Slice 5：门店代金券独立列（几单、让了多少） */
  voucherCount?: number
  voucherAmount?: number
  /** 抹零 */
  wipeCount: number
  wipeAmount: number
  /** 预设优惠里打折、满减让的：几单、让了多少（不含按优惠送的酒；反结账冲掉的记负的） */
  promoOffCount: number
  promoOffAmount: number
  /** 1.0.5 Batch 4A（3A）：结账动态会员价让利：几单、让了多少（反结账冲掉的记负的） */
  memberPriceCount?: number
  memberPriceAmount?: number
  /**
   * 预设优惠一共：用了几次、让了多少 = 打折满减（让了 0 元的不算一次）加上按优惠送的酒（按原价；送了又退的冲掉钱、次数不减）。
   * 格子上"优惠"那一格用它（有才显示），每一条看 promos
   */
  promoCount: number
  promoAmount: number
  /** 每条预设优惠用了几次、让了多少，让得多的在前 */
  promos: PromoUseLine[]
  /**
   * 赠送：手动送的几份、多少钱，扣掉送了又退的（那杯算退单）。按优惠送的算在 promoAmount 里。
   * 送在上一班（已经交了）、退在这一班时，这一班记负的："−1 份"
   */
  giftCount: number
  giftAmount: number
  /** 退单：全部，含出品后退 */
  voidCount: number
  voidAmount: number
  /** 其中出品后退：几份、多少钱（"退单"格的小字写"3 份 · 出品后 1 份"） */
  voidMadeCount: number
  voidMadeAmount: number
  /** 其中整单作废几单（点过酒、全退掉又撤台的）。只数单数，钱已经算在退单里 */
  cancelCount: number
  /** 这一班里反结账了几次 */
  reopenCount: number
  /** 没结的有几单（数的是单不是桌：反结账中、已经清了台的旧单跟桌上的新单可以是同一个桌号） */
  unpaidCount: number
  unpaidAmount: number
  floatAmount: number
  cashIn: number
  cashRefund: number
  /** 现金支出（删掉的不算） */
  cashExpense: number
  /** 应有现金 = 备用金 + 现金收入 − 现金退款 − 现金支出 */
  cashExpected: number
  /** 每个人的业绩。客人自己扫码点的那一行 userId 是 0（SELF_ORDER），名字是"客人自助"，排最后 */
  staff: { userId: number; name: string; amount: number; orderCount: number }[]
  /**
   * 优惠、赠送、退单、退款，各是谁做的、多少钱。打折、减免、抹零、预设优惠各记在给的人头上（店长打的 8 折记店长，店主顺手抹的零记店主），
   * 反结账冲掉的记回原来那几个人头上（负的）。discountAmount 是合计 = rateOff + reduceOff + wipeOff + promoOff：老交班单只有它，新的看分开的几样
   */
  operators: {
    userId: number
    name: string
    discountAmount: number
    rateOff: number
    reduceOff: number
    wipeOff: number
    /** 预设优惠里打折、满减让的（记在点"用"的人头上） */
    promoOff: number
    /** 预设优惠一共让的（"优惠 ¥X"）= promoOff + 他按优惠送出去的酒（按原价，送了又退的冲掉） */
    promoAmount: number
    /** 手动送的，扣掉送了又退的（冲掉的记回原来送的人） */
    giftAmount: number
    /** 退单（含出品后退），记在动手退的人头上 */
    voidAmount: number
    /** 其中出品后退 */
    voidMadeAmount: number
    refundAmount: number
    /** 本班这个人收了几张团购券（毛数，退了的也算） */
    couponCount: number
    /** 其中手填几张 */
    couponManualCount: number
  }[]
  /** 这一班里的反结账，逐次 */
  reopens: ReopenLog[]
  /** 没结的单，逐张 */
  unpaid: UnpaidLine[]
  /** 退单、赠送明细，带原因。列的时候先 mergeAdjusts() 合成一次一行，小标签用 adjustTags() */
  adjusts: AdjustLog[]
  /** 退款明细，带原因 */
  refunds: RefundLog[]
  /** 备用金、实点现金的改动 */
  changes: ShiftChange[]
  /** 模块加的块（比如开通了存酒的店，这一班的存取酒） */
  parts: ReportPart[]
  /** 团购券按平台分行（手填的单列），净数。拿去跟美团经营宝、抖音来客当天的验券记录比 */
  grouponRows: GrouponRow[]
  /** 本班退了几张团购券、一共多少（毛数，给"其中退券"用） */
  grouponRefundCount: number
  grouponRefundAmount: number
  /** 团购优惠：本班结清的单里有团购优惠的几单、一共多少（代金券抵掉的 − 售价；反结账记负的） */
  grouponOffCount: number
  grouponOffAmount: number
  /** 本班收的团购券，同一次记的几张合成一行，按记的先后 */
  groupons: GrouponLog[]
}
/**
 * 老交班单（整改 A 之前交的）：打折、减免、抹零没分开记，这三样不显示，只显示合计的"优惠"。
 * 认法跟后端一样：打折 + 减免 + 抹零 + 预设优惠的打折满减（promoOffAmount）不等于合计的就是老的。
 * 整改 A 到 D 之间交的班 promoOffAmount 读出来是 0，那时预设优惠混在打折、减免里，等式照样成立
 */
export const isOldReport = (r: ShiftReport) =>
  r.rateAmount + r.reduceAmount + (r.voucherAmount || 0) + r.wipeAmount + (r.promoOffAmount || 0) + (r.memberPriceAmount || 0) !== r.discountAmount
/** 一笔现金支出。金额单位：分 */
export interface CashExpense {
  id: number
  amount: number
  /** 1 进货 2 冰块水果 3 维修 4 其他 */
  category: number
  /** 补一句说明，可能没有 */
  note?: string | null
  spentByName: string
  spentAt: number
  /** 删掉的人和时间。删了不真删，划掉留着 */
  removedByName?: string | null
  removedAt?: number | null
  /** 我能不能删：自己记的，或者我是店主 */
  canDelete: boolean
}
export interface Shift {
  id: number
  /** 0 进行中 1 已交班 */
  status: number
  /** 这一班算哪个营业日，形如 2026-11-29 */
  bizDate: string
  /** 未交班：过了第二天早上 6 点还没交 */
  overdue?: boolean
  autoOpened: boolean
  /** 自动开班时在做什么：开台、点单、收款、到账、退款、退单、赠送、结清、反结账。手动开的是空 */
  autoAction?: string | null
  openedAt: number
  openedByName: string
  closedAt?: number
  closedByName?: string
  receivedAmount?: number
  cashCounted?: number
  cashDiff?: number
  /** 营业中我能不能改备用金（店主） */
  canEditFloat?: boolean
  /** 交了的班，我能不能改实点现金、备用金、补记和删现金支出（店主） */
  canAmend?: boolean
  /** 备用金、实点现金的改动记录 */
  changes?: ShiftChange[]
  /** 交了的班：这一班结的单，后来被反结账的（现查） */
  laterReopens?: ReopenLog[]
  /** 这一班的账。进行中的班只给有交班权限的人；交了的班（getShift）有交班权限或者能看营业数就有；别人是空 */
  report?: ShiftReport | null
  /** 现金支出，带删掉的。没有交班权限的人只有自己记的 */
  expenses?: CashExpense[]
}
/** 改的哪一样（改动记录的 field，交班后改账 amendShift 的 field）：1 备用金 2 实点现金。跟后端 BarShiftChangeLogDO 一样 */
export const FIELD_FLOAT = 1
export const FIELD_CASH_COUNTED = 2
/** 什么时候改的（改动记录的 stage）：1 开班时填的跟固定备用金不一样 2 营业中店主改 3 交班后店主改 */
export const STAGE_OPEN = 1
export const STAGE_RUNNING = 2
export const STAGE_CLOSED = 3

/** 现在进行中的班，没有就是 null。顺手记下今天的营业日 */
export const getShiftCurrent = async () => {
  const shift = await request<Shift | null>('GET', '/bar/shift/current')
  noteShift(shift)
  return shift
}
/** 开班，人人能点。备用金不填就用门店设置里的固定备用金 */
export const openShift = (floatAmount?: number) => request<number>('POST', '/bar/shift/open', { floatAmount })
/** 改备用金（营业中，只有店主）。带上是哪一班：页面停在旧班上会报"这一班已经交了" */
export const setShiftFloat = (shiftId: number, amount: number) => request<boolean>('POST', '/bar/shift/float', { shiftId, floatAmount: amount })
/**
 * 记一笔现金支出，人人能记。category：1 进货 2 冰块水果 3 维修 4 其他（必填）；note 可以不填。
 * 没有进行中的班报"现在没有进行中的班"（先开班）。
 * shiftId：给交了的班补记（只有店主）；营业中记不用带。
 * 开了记账的店，"记一笔"里选了"现金支出"也调它（只记这一份，记账照样读得到）。
 * 操作编号：后端查重比的是谁记的、金额、类别、说明（补记的还比哪一班），这几样没变就用同一个编号
 */
export const addShiftExpense = (amount: number, category: number, note?: string, requestId?: string, shiftId?: number) =>
  request<number>('POST', '/bar/shift/expense-add', { amount, category, note: note || undefined, requestId: requestId || undefined, shiftId })
/** 删一笔现金支出：自己记的能删，店主都能删。不真删，划掉留着 */
export const deleteShiftExpense = (id: number) => request<boolean>('POST', '/bar/shift/expense-delete', { id })
/** 交班。带上是哪一班：页面停在旧班上会报"这一班已经交了" */
export const closeShift = (shiftId: number, cashCounted: number) => request<number>('POST', '/bar/shift/close', { shiftId, cashCounted })
/** 交班后店主改账（只能改交了的班）：field 1 备用金（FIELD_FLOAT）2 实点现金（FIELD_CASH_COUNTED） */
export const amendShift = (shiftId: number, field: number, amount: number) => request<boolean>('POST', '/bar/shift/amend', { shiftId, field, amount })
/**
 * 交班记录，晚交的在前，一次 20 班。往前翻带上这一页最后一班的编号；回来不到 20 班就是翻到头了。
 * 要有交班权限或者能看营业数（界面上看 perms.canShift || view.sales）
 */
/** 6.2 盲盘交班面板要的数（金额单位：分）：不给现金收了多少、应有多少 */
export interface BlindInfo {
  shiftId: number | null
  bizDate: string | null
  openedAt: number | null
  floatAmount: number | null
  cashRefund: number | null
  cashExpense: number | null
  /** 等老板验收的那一班 */
  pendingId: number | null
  pendingBizDate: string | null
}
export const getBlindInfo = () => request<BlindInfo>('GET', '/bar/shift/blind-info')
/** 6.2 盲盘交班：只填实点现金（分），回现金差额（实点 − 应有，分）。交班后不阻断营业，下一班随时可开，交班单留给老板事后验收 */
export const blindCloseShift = (shiftId: number, cashCounted: number) => request<number>('POST', '/bar/shift/blind-close', { shiftId, cashCounted })
/** 6.2 等验收的那一班和它的交班单。要有交班权限 */
export const getPendingAccept = () => request<Shift | null>('GET', '/bar/shift/pending-accept')
/** 6.2 验收一班盲盘交的交班单：仅签字留痕消待验收，不卡下一班开班。要有交班权限 */
export const acceptShift = (shiftId: number) => request<number>('POST', '/bar/shift/accept', { shiftId })
export const getShiftList = (beforeId?: number) => request<Shift[]>('GET', '/bar/shift/list', beforeId ? { beforeId } : {})
/** 一班的账。交了的班：有交班权限或者能看营业数；进行中的那一班：要有交班权限 */
export const getShift = (id: number) => request<Shift>('GET', '/bar/shift/get', { id })
