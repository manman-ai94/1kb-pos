// 【接口 · 收钱】团购项目、收款信息（PayInfo）、打折抹零、收款、团购券、结清、退单赠送退款、呼吧台收现金。
import { request } from '@/utils/request'

// ---------- 1.3.0 Slice 3：门店独立支付方式（#2、#3 a~e） ----------
export interface PayMethodItem {
  id: number
  code: string
  name: string
  builtin: boolean
  /** 1 微信 2 支付宝 3 现金 4 团购券 5 会员卡 90 自定义线下 */
  legacyMethod: number
  /** 团购细分平台：1 美团 2 抖音 */
  grouponPlatform?: number | null
  /** 业绩占比 0~100 整数 % */
  perfRatio: number
  /** 仅会员卡：赠金业绩占比 0~100 整数 % */
  memberGiftPerfRatio: number
  allowRefund: boolean
  countInRev: boolean
  posOrderOn: boolean
  posTopupOn: boolean
  scanOrderOn: boolean
  scanTopupOn: boolean
  enabled: boolean
  sort: number
}
export interface PayMethodSaveBody {
  id?: number
  name?: string
  perfRatio?: number
  memberGiftPerfRatio?: number
  allowRefund?: boolean
  countInRev?: boolean
  posOrderOn?: boolean
  posTopupOn?: boolean
  scanOrderOn?: boolean
  scanTopupOn?: boolean
  enabled?: boolean
  sort?: number
}
export const getPayMethods = (scene?: 'pos_order' | 'pos_topup' | 'scan_order' | 'scan_topup') =>
  request<PayMethodItem[]>('GET', '/bar/pay-method/list', scene ? { scene } : {})
export const createPayMethod = (body: PayMethodSaveBody) =>
  request<number>('POST', '/bar/pay-method/create', body)
export const updatePayMethod = (body: PayMethodSaveBody & { id: number }) =>
  request<PayMethodItem>('POST', '/bar/pay-method/update', body)
export const togglePayMethod = (id: number, enabled: boolean) =>
  request<boolean>('POST', '/bar/pay-method/toggle', { id, enabled })
export const deletePayMethod = (id: number) =>
  request<boolean>('POST', '/bar/pay-method/delete', { id })

// ---------- 团购项目（整改 C，免费核心） ----------
/**
 * 团购套餐里的一组：几杯、哪几款酒。productIds 只有一款就是固定的；几款就是任选（点的时候店员挑够 qty 杯，可以重复挑同一款）
 */
export interface SetGroup {
  /** 这一组几杯（每份套餐） */
  qty: number
  /** 哪几款酒（酒单上的编号） */
  productIds: number[]
  /** 保存时的酒名，跟 productIds 一一对应。酒单上找得到的，界面上用酒单上现在的名字 */
  names: string[]
  /** 固定的那一组指定的规格（比如"整瓶"），照这个出品。空是默认规格 */
  specs?: { group: string; option: string }[] | null
}
/** 一个团购项目：套餐（平台上卖的"双人特调 99 元"）或代金券（"58 代 100"）。一个项目只属于一个平台。金额单位：分 */
export interface Groupon {
  id: number
  /** 1 美团（含大众点评） 2 抖音 */
  platform: number
  /** 1 套餐 2 代金券（GROUPON_SET、GROUPON_VOUCHER） */
  type: number
  name: string
  /** 套餐：团购价；代金券：售价（客人买券花的钱） */
  price: number
  /** 代金券的券面（一张能抵多少）。套餐是空 */
  face?: number | null
  /** 停用的点单页、结账面板里都选不到；已经点在单上的照常收券、结清 */
  enabled: boolean
  sort: number
  /** 套餐里有什么，一行一组。代金券是空 */
  contents?: SetGroup[] | null
  /** 给人看的：套餐是内容摘要（"金汤力 · 莫吉托 · 盐烤坚果"），代金券是"58 代 100" */
  text: string
  /** 套餐的原价：按现在的酒单价算，固定的加起来，任选的取最低到最高。代金券是空 */
  listMin?: number | null
  listMax?: number | null
}
/** 团购项目的类型（Groupon.type），也是一张团购券怎么记的（收款的 grouponType、payGroupon 的 type）：1 套餐 */
export const GROUPON_SET = 1
/** 代金券 */
export const GROUPON_VOUCHER = 2
/** 手填：只有团购券的记法有（没建项目的券；整改 C 之前记的团购券也都补成了这种） */
export const GROUPON_MANUAL = 3
/** 本店的团购项目，套餐和代金券、启用的和停用的都有，按平台、排序排好。登录了就能看（点单页、结账页要用） */
export const getGroupons = () => request<Groupon[]>('GET', '/bar/groupon/list')

/**
 * 一笔收款。金额单位：分。
 * 团购券（method 4）一笔就是一张券；同一次记的几张 grouponBatchId 一样，界面上合成一行。groupon、coupon 开头那几样只有团购券才有，别的是空
 */
export interface Payment {
  id: number
  /** 1 微信 2 支付宝 3 现金 4 团购券 5 会员卡 90 自定义线下 */
  method: number
  payMethodId?: number | null
  payMethodName?: string | null
  countInRev?: boolean | null
  perfRatio?: number | null
  amount: number
  /** 这一笔已经退回去多少 */
  refundedAmount: number
  /** 1.6.0 #13：遮罩前固化的无金额布尔位（amount - refundedAmount > 0） */
  netPositive?: boolean
  /** 0 等待支付 1 已收 2 已取消 */
  status: number
  /** 扫码的：收款码那一屏点开了"结清并清台"，这一笔到账、正好收齐时顺手清台 */
  clearTable?: boolean
  receivedByName: string
  paidAt?: number
  createTime: number
  /** 0.8.0 #6/#13 按单/分账绑定的商品明细 ID 列表（逗号分隔） */
  markItems?: string | null
  /** 团购券怎么记的：1 套餐 2 代金券 3 手填（GROUPON_SET、GROUPON_VOUCHER、GROUPON_MANUAL）。以前记的团购券补成了手填 */
  grouponType?: number | null
  /** 1 美团 2 抖音。以前记的团购券是空（平台未记） */
  grouponPlatform?: number | null
  /** 哪个团购项目。手填的是空 */
  grouponId?: number | null
  /** 套餐券：付的是单上哪一行套餐（PaySet.itemId）。代金券、手填是空 */
  grouponItemId?: number | null
  /** 记的时候团购项目的名字。手填的是空 */
  grouponName?: string | null
  /** 同一次记的几张都写第一张的编号 */
  grouponBatchId?: number | null
  /** 代金券：这张的券面 */
  couponFace?: number | null
  /** 代金券：这张现在抵掉多少（在售价和券面之间，没结清时跟着单子变） */
  couponOffset?: number | null
  /** 券码（去掉了空白）。没填是空 */
  couponCode?: string | null
  /** 1 是这张券还有效；整张退掉了是空 */
  couponActive?: number | null
}
/**
 * 一张单的账。金额单位都是分。
 * 单上的优惠分三个位置（整改 D），各记是谁给的：手动（打折、减免）、预设优惠（打折、满减）、抹零。
 * 手动和预设优惠同一时间只有一个在起作用（用着预设优惠时折扣是 100、减免是 0；用着手动的时 promoOff 是 0），换的时候先确认；
 * 抹零跟谁都不冲突。都只打单点部分（套餐不参加）：
 * 应收 = 抹零(单点部分 × 折扣 − 减免 − 预设优惠让的，最少到 0) + 套餐部分 − 团购优惠
 */
export interface PayInfo {
  orderId: number
  tableNo: string
  /** 0 进行中（反结账中的也是 0） 1 已结账 */
  status: number
  /** 反结账中 */
  reopened: boolean
  /** 反结账过几次 */
  reopenCount: number
  /** 占着桌（结清了没清台也算）。不占桌的不出"清台""结清并清台" */
  onTable: boolean
  /** 已结清的单，我能不能反结账 */
  canReopen: boolean
  /**
   * 营业日在最近 7 天以内（同桌台列表 Order.recent）：在单上存酒只认这种单（小事 5），结账页账单上的"存酒"只对它出现。
   * 老后端没回是空，当在 7 天内（真存时后端照样拦）
   */
  recent?: boolean | null
  /** 合计 */
  total: number
  /** 手动打折，百分数：100 是不打折，90 是 9 折。用着预设优惠时是 100（预设优惠让的在 promoOff） */
  discountRate: number
  /** 手动减免。用着预设优惠时是 0 */
  reduceAmount: number
  /** 抹零：抹掉单点部分的角和分。谁都能点（setWipe），不看折扣权限，也不碰手动折扣、预设优惠 */
  wipeZero: boolean
  /** 1.1.0 Batch 1 系统自动抹零减免（分） */
  autoWipeOff?: number
  /** 用着哪条预设优惠（打折、满减）。没有是空。名字是点"用"那一刻存下的，老板之后改了、删了也不变 */
  promoId?: number | null
  promoName?: string | null
  /** 预设优惠（打折、满减）让了多少。没用，或者用着但这张单上没有能让的酒，是 0 */
  promoOff: number
  /** 1.0.14 活动折扣类型/折扣率/规则文案/自动挂载标记/已撤销标记/操作权与锁原因 */
  promoType?: number | null
  promoRate?: number | null
  promoRuleText?: string | null
  promoAuto?: boolean | null
  autoPromoRevoked?: boolean | null
  canTouchPromo?: boolean | null
  promoOrderLocked?: boolean | null
  promoLockedReason?: string | null
  /** v1.1.2 #3 当前订单已叠加的活动列表（与 promoOff == Σ off 一致） */
  appliedPromos?: Array<{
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
  }> | null
  /**
   * 谁给的：预设优惠是谁点的"用"、手动打折是谁打的、减免是谁减的、抹零是谁抹的。没有是空；是自己也给，页面决定写不写。
   * 别人给的手动折扣，只有他本人、店主、"最多优惠到几折"不高于他的人能改、撤、替换（不然报"店长给的折扣"）；
   * 别人用的预设优惠，只有店主、他本人、岗位能用这一条的人能取消、换掉（不然报"小周用的优惠 · 需相应权限"）
   */
  promoByName?: string | null
  rateByName?: string | null
  reduceByName?: string | null
  wipeByName?: string | null
  /** 上面四个人的编号（"是不是我给的"比编号，不比名字：店里可能有两个同名的）。没有是空 */
  promoBy?: number | null
  rateBy?: number | null
  reduceBy?: number | null
  wipeBy?: number | null
  /** 这张单用过的送酒优惠（合计下面写"生日赠饮 · 送金汤力 1 杯"）。没有是空 */
  giftPromo?: GiftPromo | null
  /** 优惠：打折、减免、预设优惠、抹零一共让了多少（只打单点部分；团购优惠不算在里面） */
  discount: number
  /**
   * 套餐部分：单上没退的团购套餐金额之和（合计里含它）。不参加打折、减免、抹零、预设优惠。
   * 单点部分 = 合计 − 它
   */
  grouponAmount: number
  /** 套餐券收了多少（还有效的） */
  grouponPaid: number
  /** 团购优惠：还有效的代金券"抵掉的 − 售价"之和，应收里最后减掉。没有就是 0 */
  grouponOff: number
  /** 1.0.6 门店自发代金券抵扣额（纯优惠不计实收） */
  voucherOff?: number
  /** 1.0.6 已核销门店代金券明细 */
  redeemedVouchers?: { couponId: number; code: string; name: string; faceValue: number; actualDiscount: number }[]
  /** 6.2 签单还没回款的（不在已收里）；低消、免没免、低消补差（已经含在应收、单点还差里） */
  credit?: number
  minSpend?: number
  minWaived?: boolean
  minDiff?: number
  /** 6.2 预订定金带进来多少（已经在已收里） */
  deposit?: number
  /** 应收 = 合计 − 优惠 − 团购优惠 */
  payable: number
  /** 已收 = 收到过的 − 退回去的 */
  paid: number
  /** 退回去的 */
  refunded: number
  /** 还差 = 套餐待收 + 单点还差。反结账中改少了（多收）是负数：要先退款才能结清 */
  remaining: number
  /** 套餐待收：单上的套餐还差几张券的钱（只能记它自己的套餐券）。已结清的是 0 */
  setDue: number
  /**
   * 单点还差：现金、收款码、手填最多收这么多（"本次收"默认填它）；是 0 时代金券也不收。
   * 代金券能记几张按售价看"单点还差 + 团购优惠"（先记的代金券会往回缩给新记的让地方），记完还差最多减到 0。
   * 反结账中单点部分多收着是负数（先退款）。已结清的是 0
   */
  normalDue: number
  /** 单上的团购套餐，一行一条（同一个套餐在两轮里点过是两条）。给结账页的"团购券"面板用 */
  sets: PaySet[]
  /** 能不能模拟"客人已付"，正式环境是 false */
  fakePay: boolean
  payments: Payment[]
  refunds: Refund[]
  /** 这张单的退单、赠送，带原因 */
  adjusts: AdjustLog[]
  /** 这张单的反结账记录 */
  reopens: ReopenLog[]
  /** 1.4.0 #20 & v1.7.0 #6 本单当前未回款挂账记录（含批次归属） */
  creditTabs?: { id: number; orderId: number; batchId?: number | null; markItems?: string | null; tableNo: string; signer: string; creditStaffId?: number | null; creditStaffName?: string | null; amount: number; note?: string | null; settled: boolean; signedByName: string; signedAt: number }[]
  /** 优惠记录：每改一次优惠一条（打折、减免、抹零、用、取消、互相换掉、退单后自动降），晚的在前。没有是空列表 */
  logs?: DiscountLog[]
  /** 已结清的单才有：结清后退款"按杯退"能勾的酒，只列单点的（套餐那一行和套餐里的杯不能勾）。没结清是空 */
  settleItems?: SettleItem[] | null
}
/** 这张单用过的送酒优惠（PayInfo.giftPromo） */
export interface GiftPromo {
  promoId: number
  /** 优惠名，比如"生日赠饮"（送的那一刻存下的） */
  name: string
  /** 送的哪款酒 */
  productName: string
}
/**
 * 一次改优惠的记录（PayInfo.logs），只增不改。
 * action：1 打折 2 减免 3 抹零 4 用预设优惠 5 取消预设优惠 6 手动和预设互相换掉 7 退单后减免自动降 8 删掉的优惠自动取消（只有老数据会有）
 */
export interface DiscountLog {
  action: number
  /** 改了什么，后端写好的一句："打折 无 → 8 折""减 ¥13.60 → 减 ¥6.80" */
  text: string
  /** 谁改的。系统自动改的（退单后减免自动降）是空，界面写"系统" */
  operatorName: string | null
  /** 几点改的，毫秒 */
  operatedAt: number
}
/**
 * 结清后退款"按杯退"能勾的一样酒（PayInfo.settleItems）：最近一次结清里收了钱的单点酒。金额单位：分。
 * 勾几杯值多少用 cupValue()（跟后端一个算法）；勾的几样加起来，就是这次退款最多能退多少（还不能超过这一笔收款还能退的）
 */
export interface SettleItem {
  /** 单上这一行的编号：退款时 lines 里带它 */
  itemId: number
  productName: string
  specText?: string | null
  /** 谁点的（按杯退只扣他的业绩和提成）。客人自己扫码点的写"客人自助" */
  orderedByName: string
  /** 结清时收钱的份数 */
  chargeQty: number
  /** 这一行在这次结清里分到的钱（打折、减免、预设优惠、抹零都摊过了）。一杯值 share ÷ chargeQty */
  share: number
  /**
   * 还能勾几杯 = 收钱的份数 − 钱已经按杯退满的杯。只勾了、钱没退满的那一杯（一杯的钱分在几笔收款里，第一笔只退得了一部分）
   * 还能接着勾。退完的（还能勾 0 杯，或者 refundable 是 0）不列，除非这次面板上已经勾着它
   */
  refundableQty: number
  /** 还能从它身上退多少 = 分到的 − 以前的退款从它身上扣掉的 */
  refundable: number
  /** 按杯退过多少钱（杯账，见 cupValue）。老后端没回的当 0 */
  cupRefunded?: number
}
/** 一行的头 k 杯值多少：分到的 × k ÷ 收钱的份数，四舍五入到分；k 到了收钱的份数就是分到的全部（一杯一杯退完加起来不差几分） */
export function cupsWorth(share: number, chargeQty: number, k: number): number {
  if (share <= 0 || chargeQty <= 0 || k <= 0) return 0
  if (k >= chargeQty) return share
  return Math.floor((2 * share * k + chargeQty) / (2 * chargeQty))
}
/**
 * 结清后按杯退：一样酒再勾 qty 杯值多少 = 头"钱已经退满的杯 + qty"杯的值 − 按杯退过的钱，不超过它还能退的。
 * 钱没退满的那一杯（几笔收款分着付的、少退了一点做补偿的）再勾，值是它还没退的那部分。
 * 跟后端算"这几杯最多退多少"是同一个算法（BarShareService.lineValues、cupsWorth）；界面上"退多少"默认填勾的这几样加起来（再不超过这一笔还能退的）
 */
export function cupValue(s: SettleItem, qty: number): number {
  if (qty <= 0 || s.chargeQty <= 0) return 0
  const full = Math.max(0, s.chargeQty - s.refundableQty)
  const v = cupsWorth(s.share, s.chargeQty, full + qty) - (s.cupRefunded || 0)
  return Math.max(0, Math.min(s.refundable, v))
}
/** 单上的一行团购套餐（结账页 PayInfo.sets）。金额单位：分 */
export interface PaySet {
  /** 单上套餐那一行的编号：记套餐券时传它（payGroupon 的 itemId） */
  itemId: number
  /** 哪个团购项目 */
  grouponId: number
  /** 1 美团 2 抖音 */
  platform: number
  name: string
  /** 下单时的团购价：一张券记这么多 */
  unitPrice: number
  /** 没退的份数 */
  liveQty: number
  /** 已经收了几张还有效的券。待收 = liveQty − couponCount */
  couponCount: number
  /** 第几轮点的 */
  batchNo: number
}
/** 一笔退款。金额单位：分 */
export interface Refund {
  id: number
  paymentId: number
  method: number
  payMethodId?: number | null
  payMethodName?: string | null
  countInRev?: boolean | null
  perfRatio?: number | null
  amount: number
  reason: string
  /** 结清之后才退的 */
  afterSettle?: boolean
  refundedByName: string
  refundedAt: number
}
/** 退单赠送的种类（AdjustLog.type）：1 退单 */
export const ADJUST_VOID = 1
/** 赠送 */
export const ADJUST_GIFT = 2
/**
 * 一条退单或赠送记录（照交班单里的 AdjustLine）。金额单位：分。
 * 一次退单退到了送出去的那几份时，后端拆成了几条记录（退收钱的一条，每碰到一条赠送拆一条），第二条起 splitOf 是第一条的编号。
 * 界面上列的时候先用 mergeAdjusts() 合回一次一行，小标签用 adjustTags()。
 * 出品后退、记为未出品、优惠名是整改 D 新加的：以前的记录、存下的交班单里没有
 */
export interface AdjustLog {
  id: number
  orderId: number
  tableNo: string
  /** 1 退单 2 赠送（ADJUST_VOID、ADJUST_GIFT） */
  type: number
  productName: string
  quantity: number
  /** 退掉的、送掉的金额 */
  amount: number
  reason: string
  /** 按预设优惠送的 */
  promo: boolean
  /** 退单：退掉的是送出去的那几份。整改 B 之前存下的交班单里没有 */
  fromGift?: boolean
  /** 一次退单拆成了几条：第二条起是第一条的编号；第一条和没拆的是空 */
  splitOf?: number | null
  /** 退单：算出品后退（退的那一刻这一轮已出品，而且不是补单那一轮）。钱照退单算，单列出来 */
  afterMade?: boolean
  /** 退单：反结账里这一轮已出品、却被改成"未出品"的人（这次就不算出品后退）。照数据走的是空 */
  madeSetByName?: string | null
  /** 按预设优惠送的赠送，和退掉这种送的那杯的退单：当时那条优惠的名字（"原因后面写优惠名"用）。别的是空 */
  promoName?: string | null
  operatorName: string
  operatedAt: number
}
/**
 * 合成一行的一次退单或赠送：份数、金额是这一次加起来的。
 * giftQuantity 是其中退掉的送出去的份数（全是送的写"赠送"，一部分是写"含赠 1"），afterMadeQuantity 是其中出品后退的份数。
 * 合过的一行上：fromGift 是"退掉的全是送出去的"，afterMade 是"有出品后退"，madeSetByName、promoName 取几条里有的那个
 */
export interface AdjustRow extends AdjustLog {
  giftQuantity: number
  afterMadeQuantity: number
}
/**
 * 退单赠送的记录按"一次操作"合成一行：拆开的几条（splitOf 指向第一条）合回第一条那一行，份数、金额加起来，
 * 其中退掉的送出去的份数记在 giftQuantity，出品后退的份数记在 afterMadeQuantity。
 * 顺序照原来的；一次退单只算一行，交班单、今日订单上数"几次"就数行数
 */
export function mergeAdjusts(list: AdjustLog[]): AdjustRow[] {
  const rows: AdjustRow[] = []
  const byFirst = new Map<number, AdjustRow>()
  for (const a of list) {
    const first = a.splitOf || a.id
    let row = byFirst.get(first)
    if (!row) {
      // 同一次的几条，桌号、酒、原因、谁、几点都一样，从哪一条开头都行；编号用第一条的。
      // 出品后退、记为未出品是按那一轮定的，几条都一样；优惠名只有退掉按优惠送的那几条才有：下面从几条里取
      row = {
        ...a,
        id: first,
        splitOf: null,
        quantity: 0,
        amount: 0,
        giftQuantity: 0,
        afterMadeQuantity: 0,
        afterMade: false,
        madeSetByName: null,
        promoName: null
      }
      byFirst.set(first, row)
      rows.push(row)
    }
    row.quantity += a.quantity
    row.amount += a.amount
    if (a.fromGift) row.giftQuantity += a.quantity
    if (a.afterMade) {
      row.afterMade = true
      row.afterMadeQuantity += a.quantity
    }
    if (a.promo) row.promo = true
    if (!row.madeSetByName && a.madeSetByName) row.madeSetByName = a.madeSetByName
    if (!row.promoName && a.promoName) row.promoName = a.promoName
  }
  // 合过的一行：退掉的全是送出去的，才算"退的是送的"
  for (const row of rows) row.fromGift = row.quantity > 0 && row.giftQuantity === row.quantity
  return rows
}
/** 退单赠送明细上的一个小标签。tone：'' 中性（App.vue 的 tg）、'red' 红（tg-red，只给出品后退） */
export interface AdjustTag {
  text: string
  tone: '' | 'red'
}
/**
 * 一次退单、赠送（mergeAdjusts 合过的一行）带的小标签，今日订单、交班单、结账页的明细共用，几处写法一样：
 * - 退单：出品后退（红）；退掉的全是送出去的写"赠送"，有一部分是写"含赠 1"；反结账里改成没出品的写"记为未出品 · 小周"
 * - 赠送：按预设优惠送的写"优惠"（按优惠送的算在"优惠"里，不算"赠送"）
 * 画的时候：<text v-for="t in tags" :key="t.text" class="tg" :class="{ 'tg-red': t.tone === 'red' }">{{ t.text }}</text>
 * 优惠名（promoName）不做成标签，接在原因后面写
 */
export function adjustTags(a: AdjustRow): AdjustTag[] {
  const tags: AdjustTag[] = []
  if (a.type === ADJUST_VOID) {
    if (a.afterMadeQuantity > 0) {
      tags.push({ text: a.afterMadeQuantity < a.quantity ? `出品后退 ${a.afterMadeQuantity}` : '出品后退', tone: 'red' })
    }
    if (a.giftQuantity > 0) tags.push({ text: a.giftQuantity < a.quantity ? `含赠 ${a.giftQuantity}` : '赠送', tone: '' })
    if (a.madeSetByName) tags.push({ text: `记为未出品 · ${a.madeSetByName}`, tone: '' })
  } else if (a.promo) {
    tags.push({ text: '优惠', tone: '' })
  }
  return tags
}
/** 一条退款明细（照交班单里的 RefundLine；今日订单、交班单里列的）。金额单位：分 */
export interface RefundLog {
  id: number
  orderId: number
  tableNo: string
  /** 1 微信 2 支付宝 3 现金 4 团购券 5 会员卡 90 自定义 */
  method: number
  payMethodName?: string | null
  amount: number
  reason: string
  /** 结清后退的；不是就是结清前 */
  afterSettle: boolean
  refundedByName: string
  refundedAt: number
  /** 退的是团购券时（今日订单的明细才有）：怎么记的 1 套餐 2 代金券 3 手填、1 美团 2 抖音（以前记的是空）、项目名（手填的是空） */
  grouponType?: number | null
  grouponPlatform?: number | null
  grouponName?: string | null
}
/** 一次反结账（照交班单里的 ReopenLine）。金额单位：分 */
export interface ReopenLog {
  orderId: number
  tableNo: string
  /** 谁反结账的 */
  operatorName: string
  /** 几点反结账的，毫秒 */
  operatedAt: number
  /** 改前的应收 */
  beforeAmount: number
  /** 改后的应收：重新结清了才有，还没结是空 */
  afterAmount?: number | null
}
export const getPayInfo = (orderId: number) => request<PayInfo>('GET', '/bar/pay/info', { orderId })
/**
 * 手动打折、减免，只打单点部分（团购套餐不参加，单上只有套餐的报"团购套餐不参加打折和减免"）。抹零不在这里，走 setWipe。
 * discountRate、reduceAmount 都是改完之后的样子：折扣百分数（100 不打折），减免单位：分；两个都给"无"就是撤掉手动折扣。
 * 单上用着预设优惠：不带 confirmReplace 先报 PAY_REPLACES_PROMO（"替换「满 300 减 30」 · 应收 ¥290"），
 *   按钮变"确认换"，再点一下带 confirmReplace 才换（预设优惠整个清掉，只留这次填的）。
 * 别人给的折扣，只有他本人、店主、"最多优惠到几折"不高于他的人能改、撤（不然报"店长给的折扣"）；改浅（客人付的不比原来少）不看"最多优惠到几折"。
 * 单点部分收过钱就不能改（只收了套餐券的照样能改）；反结账中的单收过钱也能改。
 * 第 4 个参数以前是"抹零"，现在是"确认换"：故意只收 true（不确认就不传），老写法传布尔值会编译不过，免得悄悄变成确认换
 */
export const setDiscount = (orderId: number, discountRate: number, reduceAmount: number, confirmReplace?: true) =>
  request<boolean>('POST', '/bar/pay/discount', { orderId, discountRate, reduceAmount, confirmReplace: confirmReplace || undefined })
/**
 * 抹零（抹掉单点部分的角和分），wipeZero 为假是取消抹零。谁都能点，不看折扣权限，也不碰手动折扣、预设优惠（优惠照旧跟着单子重算）。
 * 单点部分收过钱、有扫码在等时不能点（反结账中的能）
 */
export const setWipe = (orderId: number, wipeZero: boolean) => request<boolean>('POST', '/bar/pay/wipe', { orderId, wipeZero })
/** 0.8.0 #7 自定义抹零金额（单位：分，0 表示取消抹零） */
export const setWipeAmount = (orderId: number, amount: number) => request<boolean>('POST', '/bar/pay/wipe-amount', { orderId, amount })
/**
 * 收一笔钱。method：1 微信 2 支付宝（出收款码，等客人付）3 现金（当场收下）。回的是这一笔收款的编号。
 * 只收单点部分：金额不能超过单点还差（PayInfo.normalDue）；单上有套餐还没收券时，多了报"最多收 X 元，双人特调 还没收券"。
 * 团购券不走这里（传 4 会被拦，要从结账页的"团购券"面板记），走 payGroupon。
 * clearTable：这一笔正好收齐时顺手清台（结清并清台）。扫码的记在这一笔上，到账、正好收齐时才清
 */
export const pay = (orderId: number, method: number, amount: number, clearTable?: boolean, requestId?: string, payFull?: boolean, payMethodId?: number) =>
  request<number>('POST', '/bar/pay/pay', { orderId, method, payMethodId: payMethodId || undefined, amount, clearTable: clearTable || undefined, requestId: requestId || undefined, payFull: payFull || undefined })
/** 记团购券（结账页的"团购券"面板；系统只记下这张券，不去美团、抖音核销）要的东西。金额单位：分 */
export interface PayGrouponBody {
  orderId: number
  /** 怎么记：1 套餐券 2 代金券 3 手填（GROUPON_SET、GROUPON_VOUCHER、GROUPON_MANUAL） */
  type: number
  /** 套餐券：付的是单上哪一行套餐（PaySet.itemId） */
  itemId?: number
  /** 代金券：哪个团购项目 */
  grouponId?: number
  /** 手填：1 美团 2 抖音 */
  platform?: number
  /** 几张，1 到 20 */
  count: number
  /** 手填：一共多少钱（后端按张拆，零头放在第一张） */
  amount?: number
  /** 券码，选填，最多 count 个。去不去空白都行，后端会去掉再比 */
  codes?: string[]
  /** 这一下正好收齐时顺手清台（"结清并清台"） */
  clearTable?: boolean
  requestId?: string
}
/**
 * 记团购券：一张券记一笔，回的是第一张那一笔收款的编号。收券不看权限，记在点确认的人名下。
 * 套餐券每张记那一行下单时的团购价，只能付它自己那一行；代金券每张记售价，抵多少后端按单点部分算；手填的记填的数。
 * 代金券、手填只收单点部分。同一个券码没退之前记不了第二次（报"这张券 …789012 在 …… 收过"）。正好收齐自动结清
 */
export const payGroupon = (body: PayGrouponBody) =>
  request<number>('POST', '/bar/pay/groupon', {
    ...body,
    codes: body.codes?.length ? body.codes : undefined,
    clearTable: typeof body.clearTable === 'boolean' ? body.clearTable : undefined,
    requestId: body.requestId || undefined
  })
/** 模拟客人已经扫码付了（只有本机开发能用）。method：1 微信 2 支付宝，照收款码那一屏选的传 */
export const fakeConfirm = (id: number, method: number) => request<boolean>('POST', '/bar/pay/fake-confirm', { id, method })
export const cancelPending = (id: number) => request<boolean>('POST', '/bar/pay/cancel-pending', { id })
/** 等客人扫码付的那一笔：点开或关掉"结清并清台"（只管这一笔，到账、正好收齐时清台） */
export const setPendingClear = (id: number, clearTable: boolean) => request<boolean>('POST', '/bar/pay/pending-clear', { id, clearTable })
/**
 * 不差钱了，点结清（0 元单、反结账改到正好）。单点部分多收着报"多收了 X 元，先退款"；有套餐还没收券报"双人特调 还没收券"。
 * clearTable：结清并清台
 */
export const settle = (orderId: number, clearTable?: boolean) =>
  request<boolean>('POST', '/bar/pay/settle', { orderId, clearTable: typeof clearTable === 'boolean' ? clearTable : undefined })

// ---------- 退单、赠送、退款 ----------
/**
 * 退单退哪一种（voidItem、previewAdjust 的 part）：charged 先退收钱的、不够再退送出去的（不填就是这个）；gift 只退送出去的那几份。
 * 这样酒既有送的又有收钱的，面板上才出现"正价 2 · 赠送 1"让店员选，默认正价
 */
export type AdjustPart = 'charged' | 'gift'
/**
 * 退单：把一样酒退掉几份。part 见 AdjustPart；退到送出去的，送的人这一班的赠送额度回来。
 * 退的那一刻这一轮已出品（而且不是补单那一轮），这次算出品后退（钱照退单算，单列出来）。2026-12-09 起下单就算出品，退单默认都是出品后退。
 * notMade：这一轮已出品、不是补单时，店员改成"未出品"（还没做就退了；这次不算出品后退，记下是谁改的）；别的时候传了也不管。
 * 12-09 以前只有反结账中认它。
 * 操作编号：后端查重比的是哪一样、退单、几份、part，这几样没变就用同一个编号（原因、notMade 不比）
 */
export const voidItem = (itemId: number, quantity: number, reason: string, requestId?: string, part?: AdjustPart, notMade?: boolean, restoreSoldout?: boolean) =>
  request<boolean>('POST', '/bar/order/void-item', {
    itemId,
    quantity,
    reason,
    requestId: requestId || undefined,
    part: part || undefined,
    notMade: notMade || undefined,
    restoreSoldout
  })
/** 赠送：把一样酒里的几份送给客人。超了这一班的赠送额度报"超出本班赠送额度，可赠 X 元"（GIFT_CAP_EXCEEDED）。v1.7.0 #1.4 支持传 giftStaffUserId 代选归属赠额员工 */
export const giftItem = (itemId: number, quantity: number, reason: string, requestId?: string, giftStaffUserId?: number) =>
  request<boolean>('POST', '/bar/order/gift-item', { itemId, quantity, reason, requestId: requestId || undefined, giftStaffUserId: giftStaffUserId || undefined })
/** 0.8.0 #2 & v1.7.0 #1.4 批量赠送多个商品 */
export const giftItems = (itemIds: number[], reason: string, requestId?: string, giftStaffUserId?: number) =>
  request<boolean>('POST', '/bar/order/gift-items', { itemIds, reason, requestId: requestId || undefined, giftStaffUserId: giftStaffUserId || undefined })
/** v1.7.0 #1.4 结账页赠送可选在职有赠额员工 */
export interface EligibleGiftStaff {
  userId: number
  name: string
  staffNo?: string
  owner: boolean
  unlimited: boolean
  shiftCap?: number | null
  shiftUsed?: number | null
  shiftLeft?: number | null
  monthlyCap?: number | null
  monthlyUsed?: number | null
  monthlyLeft?: number | null
  effectiveLeft?: number | null
  productAllowed: boolean
  quotaEnough?: boolean
  quotaMasked?: boolean
}
export const getGiftEligibleStaff = (productId?: number, amountFen?: number) => {
  const q: Record<string, any> = {}
  if (productId) q.productId = productId
  if (amountFen && amountFen > 0) q.amountFen = amountFen
  return request<EligibleGiftStaff[]>('GET', '/bar/order/gift-eligible-staff', q)
}
/**
 * 本班赠送额度：每班最多送多少，按原价算，每人各算各的。送了又退，额度回来；预设优惠送的不算；店主不受限。
 * 金额单位：分
 */
export interface GiftQuota {
  /** 岗位的每班上限。空是不限（店主也是空） */
  cap: number | null
  /** 这一班我手动送出去、还没被退掉的，按原价 */
  used: number
  /** 还能送多少 = cap − used，不小于 0。不限是空 */
  left: number | null
  /** 进行中那一班的营业日，形如 2026-11-29。没有进行中的班是空 */
  bizDate: string | null
  /** 那一班过了第二天早上 6 点还没交（额度是这几晚合用的） */
  overdue: boolean
}
/** 我这一班还能送多少。打开赠送面板前取（能赠送、不是店主、岗位有上限时）；只是给人看，真送的时候以后端为准 */
export const getGiftQuota = () => request<GiftQuota>('GET', '/bar/order/gift-quota')
/** 退单、赠送之前先看结果（previewAdjust 回的）。金额单位：分 */
export interface AdjustPreview {
  /** 做得了。做不了（要先退款、超了本班赠送额度、要先退券……）是假，原因在 message */
  ok: boolean
  /** 做不了的原因。做得了的是空 */
  message: string | null
  /** 退（送）之前的应收 */
  payableBefore: number | null
  /** 退（送）之后的应收（"退后应收 ¥270　原 ¥280"）。做不了是空 */
  payableAfter: number | null
  /** 这次退单算出品后退 */
  afterMade: boolean
  /** 几句说明，接在"退后应收"后面："满减封顶""减免降到 ¥6.80""出品后退"。没有是空列表 */
  notes: string[]
}
/**
 * 退单、赠送之前先看结果：后端在一个一定回滚的事务里照真的走一遍（预设优惠重算、减免自动降、多收、赠送额度、代金券），
 * 回出退后（送后）应收和几句说明，什么都不改，也不开班。
 * type：'void' 退单（要退单权限）、'gift' 赠送（要赠送权限）；part、notMade 跟 voidItem 一样，赠送不用。
 * 选完数量、种类停 300 毫秒再调（连点加减号时不一下一下排队锁单）；取不到就不显示那一行，不挡操作
 */
export const previewAdjust = (itemId: number, type: 'void' | 'gift', quantity: number, part?: AdjustPart, notMade?: boolean) =>
  request<AdjustPreview>('POST', '/bar/order/adjust-preview', {
    itemId,
    type: type === 'gift' ? ADJUST_GIFT : ADJUST_VOID,
    quantity,
    part: type === 'void' ? part || undefined : undefined,
    notMade: type === 'void' ? notMade || undefined : undefined
  })
/** 结清后按杯退：勾了哪样酒（SettleItem.itemId）几杯 */
export interface RefundPick {
  itemId: number
  quantity: number
}
/**
 * 退一笔已经收到的钱，可以只退一部分。要岗位能退款。
 * 团购券一笔就是一张，只能整张退（金额要等于这一笔，不然报"团购券只能整张退：58 元"）；结清了的单也能直接退，单子仍是已结清。
 * 结清后的退款（已结清的单）要先选怎么扣业绩，二选一：
 * - lines 按杯退：勾 PayInfo.settleItems 里的哪几杯，只扣点这几杯的人的业绩和提成；金额不能超过这几杯值的（cupValue 加起来，
 *   不然报"这几杯最多退 ¥61.20"），勾的不对报"选的酒不对，刷新后再试"
 * - prorate 按比例：摊给全桌的单点酒
 * 两样都不带后端当按比例（老的调用照旧能用）。结清前的退款（没结清、反结账中）不分杯，带了 lines 报"结清前退款不分杯"
 */
export const refund = (paymentId: number, amount: number, reason: string, requestId?: string, lines?: RefundPick[], prorate?: boolean) =>
  request<number>('POST', '/bar/pay/refund', {
    paymentId,
    amount,
    reason,
    requestId: requestId || undefined,
    lines: lines?.length ? lines : undefined,
    prorate: prorate || undefined
  })
/** 0.9.11 Bug#1 结账页撤销已核销团购券：需要退款权限；扫码新挂自动作废 0 损耗，抵扣已点恢复待核销 */
export interface UndoGrouponResult {
  refundId: number
  autoVoidedItem: boolean
  grouponName?: string | null
  couponCode?: string | null
}
export const undoGrouponVerify = (paymentId: number, reason?: string, requestId?: string) =>
  request<UndoGrouponResult>('POST', '/bar/pay/undo-groupon', {
    paymentId,
    reason: reason || undefined,
    requestId: requestId || undefined,
  })

// ---------- 0.6.0 外场呼吧台收现金（现金收口到吧台） ----------
/** 待收现金的一条。金额单位：分（现在该收多少，不是呼叫那一刻的数） */
export interface CashCall { id: number; orderId: number; tableNo: string; amount: number; subNo?: number; guests?: number; openedAt?: number; calledAt: number; calledBy: string }
/**
 * 客人要付现金，呼吧台来收。人人能点；一张单同时只挂一条（重复呼是更新同一条，不多出卡片）。
 * 0.9.3 #8：amount（分）是组合付扫码到账后剩下要收的现金，只是给后端核对用的；真正该收多少还是后端按单上现在还差的算。
 * 后端还没接这个字段时会忽略它，不影响原来的呼吧台
 */
export const callCashier = (orderId: number, amount?: number) => request<number>('POST', '/bar/pay/call-cashier', { orderId, amount: amount != null && amount > 0 ? amount : undefined })
/** 待收现金的清单，人人能看；amount 是后端算的现在该收多少（含低消补差） */
export const getCashCalls = () => request<CashCall[]>('GET', '/bar/pay/cash-calls')
/** 吧台确认现金入箱：收这张单现在还差的数（现金），收齐就结清、桌子空出来。回收了多少分。要能经手现金 */
export const cashConfirm = (id: number, requestId?: string, expectedAmount?: number) => request<number>('POST', '/bar/pay/cash-confirm', { id, expectedAmount: expectedAmount != null ? expectedAmount : undefined, requestId: requestId || undefined })
export const cashCallCancel = (id: number) => request<boolean>('POST', '/bar/pay/cash-call-cancel', { id })

// ---------- 1.0.0 Batch 1（2A）：本店孤儿单提醒与一键原路退回 ----------
export interface PayOrphan {
  id: number
  tenantId: number
  shopName?: string | null
  tableNo?: string | null
  txnNo: string
  channel: string
  subMchId?: string | null
  orderId?: number | null
  paymentId?: number | null
  amount: number
  channelTradeNo?: string | null
  note?: string | null
  orphanRefundStatus: number
  createTime?: number | string | null
  lastNotifyAt?: number | string | null
}
export interface OrphanRefundResult {
  payTxnId: number
  refundTxnNo: string
  channelRefundNo?: string | null
  amount: number
}
export const getShopOrphans = (onlyPending = true) => request<PayOrphan[]>('GET', '/bar/pay/orphans', { onlyPending })
export const refundShopOrphan = (payTxnId: number, reason?: string, requestId?: string) =>
  request<OrphanRefundResult>('POST', '/bar/pay/orphan-refund', { payTxnId, reason: reason || undefined, requestId: requestId || undefined })
