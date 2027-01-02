// 【接口 · 基础】桌台、单、酒单这些到处都用的类型，和后端的错误码。
import type { PhotoSaved } from '@/utils/upload'

// 商家端用到的接口。金额一律是"分"的整数；时间是毫秒；营业日是形如 2026-11-29 的字符串。
// 收款、记团购券、退款、退单、赠送、点单、记现金支出、存酒、记一笔可以带一个操作编号 requestId（见 utils/rid.ts）：同一个编号后端只做一次。
//   面板上的编号只在做成、或者报"操作编号重复了"时换，关了面板再开不换；判断"是不是同一次"只比后端查重比的那几样。
// 权限：岗位上能设的十样见 utils/session.ts 的 Perms。"老板版"的东西看 view（平板上默认店员版），不直接看 perms。
// 换掉别的优惠要点两下确认（整改 D）：见 PAY_REPLACES_PROMO、PROMO_REPLACES_MANUAL。
// 存酒关了还能查能取（整改 E）：见 me.modulesOff、WineList.readonly。照片走 uploadWinePhoto（utils/upload.ts），显示时套 utils/format 的 img()。

export type { PhotoSaved }

export interface Area {
  id: number
  name: string
  sort: number
  tableCount: number
}
export interface Table {
  id: number
  areaId: number
  no: string
  seats: number
  /** 6.2 默认低消，单位：分。0 是没有 */
  minSpend?: number
  /** 1.5.0 #13 桌台满额起算营业计提业绩门槛（分，0=不限）与双维度开关 */
  perfThresholdFen?: number
  perfThresholdMkt?: boolean
  perfThresholdWaiter?: boolean
  /** 0 启用 1 停用 */
  status: number
}
/**
 * 桌台上的一张单（open-list）：进行中的、已结清还没清台的、反结账中不占桌的。
 * 桌台图只画占着桌的（onTable）
 */
export interface Order {
  id: number
  tableId: number
  tableNo: string
  guests: number
  /** 0 进行中（反结账中的也是 0） 1 已结账（结清了还没清台） */
  status: number
  openedByName: string
  /** 开台时间，毫秒 */
  openedAt: number
  /** 6.2 负责员工（这张桌的业绩归谁）。没指定是空 */
  staffId?: number | null
  staffName?: string | null
  /** 6.2 熟客手机尾号、称呼、第几次来。没填尾号都是空 */
  customerTail?: string | null
  customerName?: string | null
  /** 0.7.3/0.7.4 #9 预订/开台登记手机号（非店主仅返回尾号与标记） */
  reservePhone?: string | null
  reservePhoneTail?: string | null
  hasReservePhone?: boolean | null
  visitNo?: number | null
  /** 6.2 待买单 */
  precheck?: boolean
  /** 6.2 签单还没回款的，单位：分 */
  creditAmount?: number | null
  /** 6.2 搭台：这张桌上的第几张子单。主单是 0 */
  subNo?: number | null
  /** 6.2 搭过台的桌：整桌的低消、整桌已消费（已经结清离桌的子单也算），单位：分。没搭过台是空 */
  sitMinSpend?: number | null
  sitSpend?: number | null
  /** 6.2 预订定金带进来多少（已经在已收里），单位：分；reserveKind 1 是预订到店开的单 */
  depositAmount?: number | null
  reserveKind?: number | null
  /** 6.2 客人扫码自己开的桌（没有负责员工时显示待认领） */
  selfOpened?: boolean | null
  /** 6.2 低消（分，0 是没有）、免没免、现在的低消补差（已经含在 payable、unpaid 里） */
  minSpend?: number | null
  minWaived?: boolean | null
  minDiff?: number | null
  /** 0.7.0 开台备注 */
  remark?: string | null
  /** 0.7.2 待审批退品条数（>0 标「审」且拦结账） */
  pendingVoidCount?: number | null
  /** 6.2 联台：真的联着的那张单和它的桌号（只有桌台列表回）。没有是空 */
  linkedOrderId?: number | null
  linkedTableNo?: string | null
  /** 合计：这张单现在点的酒加起来（打折、减免、优惠之前），单位：分 */
  amount: number
  /**
   * 应收：打折、减免、预设优惠、抹零、团购优惠都扣掉以后客人要付的，跟结账页（PayInfo.payable）同一个算法，单位：分。
   * 已结清的是结清那一刻记下的应收（跟 payAmount 一样）。桌台格子、换桌并台选桌面板写它（第 4 件）；界面上用 orderPayable() 取。
   * 老后端没回是空
   */
  payable?: number | null
  /** 还差多少没收（算上优惠和已经收的），单位：分。已结清的是 0；反结账中改少了（多收）是负数，加总时只加大于 0 的 */
  unpaid: number
  /** 一共几份（退掉的不算，送的算） */
  itemCount: number
  /**
   * 还有几轮没出品。2026-12-09 取消了"待出品"：下单就记成已出品，新下的单这里都是 0；
   * 只有 12-09 以前下的、没点过"出品"的轮次还会数进来。界面不再用它
   */
  pendingBatchCount: number
  /** 占着这张桌：进行中的，或者结清了还没清台的 */
  onTable: boolean
  /** 已结清、还没清台 */
  settled: boolean
  /** 1.5.0 L3+ UX-2：是否已满足清台条件（复用后端 classifyOrderForClear，含代金券抵清留桌的 STATUS_OPEN 单） */
  clearReady?: boolean | null
  /** 反结账中：结清过、又打开来改的 */
  reopened: boolean
  /** 已结清的单，我能不能反结账。后端先估一下给界面藏按钮，真做时以后端为准 */
  canReopen: boolean
  /** 已结清的应收。进行中的是空 */
  payAmount: number | null
  /** 已收 = 收到的 − 退掉的 */
  paid: number
  /** 结清的时间，毫秒。进行中的是空 */
  closedAt: number | null
  /**
   * 营业日在最近 7 天以内（今天往前 7 天，含今天，跟今日订单能往回翻的天数一样）：进行中的（含反结账中）都是；已结清的看结清那天。
   * 在单上存酒只认这种单（小事 5）：桌台详情右上角的"存酒"只对它出现，超过的要存从存酒页新增。后端先算好给界面藏入口，真存时以后端为准。
   * 老后端没回是空，界面上当在 7 天内（真存时后端照样拦）
   */
  recent?: boolean | null
}
/**
 * 桌台格子、换桌并台选桌面板上写的数：应收（第 4 件）。后端回了 payable 就用它；老后端没回，已结清的用结清时的应收、进行中的退回合计
 */
export const orderPayable = (o: Pick<Order, 'payable' | 'payAmount' | 'amount' | 'status'>): number =>
  o.payable ?? (o.status === 1 && o.payAmount != null ? o.payAmount : o.amount)
/**
 * 单上的一行。整改 C 起分三种（kind）：点一份团购套餐，单上是一行"套餐"带钱（团购价 × 份数），下面几行"杯"不带钱、只管出品。
 * - 管钱的（金额、结账）看 0 和 1；管活的（待出品、吧台要做的）看 0 和 2，套餐那一行不算份数。
 * - 界面上：套餐那一行画成"套餐"，它的几杯（parentId 指着它）只画在它下面，不单独出现。
 * - 退单：套餐只能整份退、不能送；套餐里的一杯不能单独动；收了券的那几份先退券。
 * - 整改 D：预设优惠按每一样酒算，每样让掉多少记在 promoOff；出品之后才退的份数记在 voidMadeQuantity（出品后退）。
 */
export interface OrderItem {
  id: number
  /** 6.2 挂起（先下单、晚点再叫吧台做）、催单的时间（毫秒，没催过是空） */
  held?: boolean
  rushedAt?: number | null
  /** 6.2 按品分账付过了 */
  paidMark?: boolean
  /** 6.2 跨桌赠酒：来自谁（"A1 桌"或者"神秘邻桌"）、附言。不是赠酒是空 */
  crossFrom?: string | null
  crossNote?: string | null
  /** 0.7.2 待审批退品信息（有值时保留原位并标「审」） */
  pendingVoidQty?: number | null
  pendingVoidRequestId?: number | null
  pendingVoidReason?: string | null
  pendingVoidPart?: string | null
  pendingVoidByName?: string | null
  /** 哪款酒。团购套餐那一行是 0 */
  productId: number
  /** 酒名；团购套餐那一行是套餐名（下单时抄的） */
  productName: string
  picUrl?: string
  /** 选的规格；团购套餐那一行是内容摘要（"金汤力 · 莫吉托 · 盐烤坚果"） */
  specText?: string
  /** 单价（含规格加价），单位：分。团购套餐那一行是团购价；套餐里的一杯是 0 */
  unitPrice: number
  /** 点了几份（套餐那一行是几份套餐，套餐里的一杯是几杯）。退单、赠送都不改这个数 */
  quantity: number
  /** 退掉了几份 */
  voidQuantity: number
  /** 送了几份（不收钱） */
  giftQuantity: number
  /** 金额 = 单价 × 要收钱的份数，单位：分 */
  amount: number
  /**
   * 被预设优惠（打折、满减）让掉多少，单位：分。只摊在能用这条优惠的那几样上（时段里下单的、范围里的）；
   * 不在时段、不在范围的，套餐那一行和套餐里的杯，都是 0。结账页账单上看它是不是大于 0，决定这一行名字下面写不写优惠名
   * （只写名字不写钱，限定了酒款或分类的优惠才写，简报后改；原来写"欢乐时光 −¥13.60"）
   */
  promoOff: number
  /** 退掉的里面有几份是出品之后才退的（出品后退）。套餐那一行是 0，记在下面几杯上（份数 × 每份几杯） */
  voidMadeQuantity: number
  /** 哪一种：0 单点 1 团购套餐 2 套餐里的一杯（见 KIND_ 开头的几个数）。比的时候用 === KIND_SET 这种写法 */
  kind: number
  /** 套餐里的一杯：属于哪一行套餐（那一行的编号）。别的是空 */
  parentId?: number | null
  /** 团购套餐那一行：哪个团购项目 */
  grouponId?: number | null
  /** 团购套餐那一行：1 美团 2 抖音（下单时抄的） */
  grouponPlatform?: number | null
  /** 套餐里的一杯：每份套餐里有几杯 */
  setQty?: number | null
  /** 团购套餐那一行：收了几张还有效的套餐券（这几份要先退券才能退单）。别的是空 */
  couponCount?: number | null
  /** 1.1.2 #10：促销员 userId 与姓名快照 */
  promoterId?: number | null
  promoterName?: string | null
}
/** 单上一行的种类（OrderItem.kind）：单点 */
export const KIND_NORMAL = 0
/** 团购套餐：这一行带钱，不算出品份数 */
export const KIND_SET = 1
/** 套餐里的一杯：出品用，金额 0，跟着套餐退 */
export const KIND_IN_SET = 2
/** 1.5.0 #1：结构化支付方式与代金券详情行（金额单位均为整数分） */
export interface PayDetailLine {
  method: number
  payMethodId?: number | null
  label: string
  amount: number
  paidAmount?: number
  refundedAmount?: number
  voucher?: boolean
  groupon?: boolean
  credit?: boolean
  memberCard?: boolean
  memberPrincipal?: number | null
  memberGift?: number | null
  codes?: string[] | null
  voucherNames?: string | null
  /** v1.7.0 #4/#6：关联收款 ID、是否可更改现金/自定义线下方式、单笔挂账信息 */
  paymentIds?: number[] | null
  changeableOffline?: boolean
  creditTabId?: number | null
  creditTabStatus?: number | null
  creditStaffName?: string | null
  creditRepaid?: boolean
}
/** 一轮下单 */
export interface Batch {
  id: number
  orderId: number
  /** 6.2 客人扫码自己点的这一轮 */
  selfOrder?: boolean
  tableNo: string
  batchNo: number
  remark?: string
  /** 这一轮几份（退掉的不算）。团购套餐按里面的杯数算 */
  itemCount: number
  amount: number
  paidAmount?: number
  unpaidAmount?: number
  paidMethodSummary?: string | null
  /** 1.5.0 #1：本批次结构化支付方式详情及是否随整单合付 */
  payDetails?: PayDetailLine[]
  wholeOrderPay?: boolean
  /** v1.7.0 #4/#6：在座单批可更改现金/自定义支付方式与按单挂账单笔撤销信息 */
  hasChangeableOffline?: boolean
  changeablePaymentIds?: number[] | null
  creditTabId?: number | null
  creditTabStatus?: number | null
  creditStaffName?: string | null
  creditTabAmount?: number | null
  creditRepaid?: boolean
  /** 出品了没有。2026-12-09 起下单就算出品（交给吧台），新下的轮次都是真；12-09 以前下的、没点过"出品"的是假 */
  made: boolean
  /** 反结账时从结账页"补单"下的这一轮：补记账，酒早就上过了，直接算已出品 */
  backfill: boolean
  orderedBy?: number | null
  orderedByName: string
  orderedAt: number
  items: OrderItem[]
}
/** 一张单的详情（get）：每一轮点了什么。已收、应收、结清时间这几样只在桌台列表（Order）里有 */
export interface OrderDetail extends Omit<Order, 'payAmount' | 'paid' | 'closedAt'> {
  batches: Batch[]
  voucherOff?: number
  paySummary?: string | null
  payDetails?: PayDetailLine[]
}
export interface Category {
  id: number
  name: string
  sort?: number
  productCount?: number
  allowSale?: boolean
  allowQrOrder?: boolean
  manageStockVisible?: boolean
  /** 1.5.0 #14 分类图标图片 URL */
  iconUrl?: string | null
  /** 1.5.0 #15 分类商品展示布局：1=小图 2=商品大图 3=两列图 4=无图 */
  displayMode?: number
}
export interface SpecOption {
  name: string
  /** 加价，单位：分 */
  priceDelta: number
}
export interface SpecGroup {
  name: string
  options: SpecOption[]
}
export interface Product {
  id: number
  categoryId: number
  productType?: number
  name: string
  enName?: string
  picUrl?: string
  /** 售价，单位：分 */
  price: number
  specs?: SpecGroup[]
  flavor?: string
  /** 口味圆点的颜色：1 绿 2 琥珀 3 红 4 蓝 5 紫 */
  tone?: number
  /** 0 在售 1 沽清 2 下架 */
  status: number
  /** 1.1.2 #9/#10：促销品配置 */
  isPromoItem?: boolean
  promoStaffIds?: number[]
  promoCommMode?: number
  promoCommAmount?: number
  promoCommRateBp?: number
}
/**
 * 下单时的一样。注意没有价格：价格由后端按酒单、团购项目自己算。
 * 单点的酒：{ productId, quantity, specs }；团购套餐：{ grouponId, quantity, picks }。productId 和 grouponId 只给一样
 */
export interface PlaceItem {
  /** 6.2 挂起：先下单、晚点再叫吧台做 */
  hold?: boolean
  productId?: number
  /** 1.0.5 Batch 1：多规格 SKU ID（可空兼容老端） */
  skuId?: number
  /** 团购套餐：哪个团购项目 */
  grouponId?: number
  /** 几份（套餐是几份套餐），1 到 99 */
  quantity: number
  specs?: { group: string; option: string }[]
  /** 1.0.5 Batch 3：选中的做法选项 ID 列表（不传则自动带默认做法） */
  recipeOptionIds?: number[]
  /** 1.0.5 Batch 4B：店内商品套餐换品组选品（不传则按默认配置下单） */
  comboPicks?: { groupId: number; items: { skuId: number; qty: number }[] }[]
  /** 团购套餐里任选的组挑了哪几款。固定的组不用给；没有任选的组就不给 */
  picks?: SetPick[]
  /** 1.1.2 #10：点促销品时选定的促销员 userId */
  promoterId?: number
}
/**
 * 团购套餐里任选的一组挑了哪一款：line 是它在项目 contents 里是第几组（从 0 数起，跟 contents 的下标一样），
 * quantity 是每份套餐里这一款挑几杯。一组里加起来正好等于这一组的杯数；可以重复挑同一款（就是 quantity 大于 1）。
 * 点几份套餐，每一份都按同一种挑法
 */
export interface SetPick {
  line: number
  productId: number
  quantity: number
}

/** 同一个账号名在不止一家店里有：这时登录要多填一栏店铺名 */
export const ACCOUNT_IN_MULTIPLE_SHOPS = 1100010000
/** 底座的"账号密码不正确" */
export const BAD_CREDENTIALS = 1002000000
// 几个页面要分开处理的报错（其余的直接把后端的话显示出来就行）
/** "A3 已结清，先清台"：开台、换桌碰上已结清没清台的桌 */
export const ORDER_TABLE_SETTLED = 1100004010
/** "A3 刚有变动，刷新后再点"：这张桌刚被别人清台或接了新单 */
export const ORDER_TABLE_CHANGED = 1100004013
/** "多收了 X 元，先退款"：反结账中改少了，点结清 */
export const PAY_OVERPAID = 1100005010
/** "现在没有进行中的班"：记现金支出要先开班 */
export const SHIFT_NOT_OPEN = 1100008001
/** "这一班已经交了，刷新后再看"：页面停在旧班上，交班、改备用金 */
export const SHIFT_CHANGED = 1100008007
/** "正在交班，再点一次" */
export const SHIFT_BUSY = 1100008009
/** "操作编号重复了，刷新后再试"：同一个操作编号换了参数。刷新页面、换一个新编号 */
export const REQUEST_ID_REUSED = 1100017001
/** 1.0.0 Batch 1：支付非待付/预付已取消/支付参数已过期或付款人变更（前端须重置 rid 重新下单） */
export const PAYMENT_NOT_PENDING = 1100005007
export const PREPAY_CANCEL_INVALID = 1100050011
export const PAY_PAYLOAD_MISMATCH = 1100051009
/** "刚并了台，刷新后再点"：点出品时，这一轮刚被并到别的单上。重新取一遍桌台和这张单 */
export const BATCH_MOVED = 1100004043
// 要点两下确认的（整改 D）：第一次不带 confirmReplace 调，换掉的是别的优惠时后端回下面两个编号之一，
// 话里写着换掉谁、换完应收多少（"替换「满 300 减 30」 · 应收 ¥290""替换店长的 8 折 · 应收 ¥122.40"）。
// 界面上把点的那个胶囊变成"确认换"（App.vue 的 chip.is-confirm），下面红字写这句话；3 秒内再点一下带 confirmReplace 才换，不点自己恢复
/** 手动改折扣、减免（setDiscount）时，单上用着预设优惠 */
export const PAY_REPLACES_PROMO = 1100005040
/** 用预设优惠（applyPromo）时，单上有手动折扣 */
export const PROMO_REPLACES_MANUAL = 1100015040
// 权限、开通情况变了的报错。不用一个个认：request() 碰到任何业务错误都会过一会儿重取"我是谁"，界面跟着变。
// 下面几个是页面要多做一步的
/** "你的岗位不能……"：店主刚关掉了这个人的某样权限 */
export const PERM_DENIED = 1100007000
/** "这家店还没开通……"：模块刚被关掉。工作台上哪一样报这个，就用 dropModule（utils/session.ts）把那个模块从开通名单里拿掉 */
export const MODULE_OFF = 1100009000
/** "超出本班赠送额度，可赠 X 元"：赠送面板上的"本班可赠"该重取了 */
export const GIFT_CAP_EXCEEDED = 1100007020
/** "已下架的酒不能沽清"：沽清页上这一款该拿掉了（刚被下架） */
export const PRODUCT_OFF_SHELF = 1100007027
/** "原密码不对"：首次登录拿刚填的密码当原密码却被拒了，改密码页要把原密码那一栏放出来让他自己填 */
export const PASSWORD_OLD_WRONG = 1100007028
// 存酒、记账（整改 E）要多做一步的几个：
/** "这瓶存酒不存在"：店员按编号取不到已取完、已作废的（比如别人在另一台手机上刚取完）。不报错，清掉选中、刷新名单 */
export const WINE_NOT_EXISTS = 1100011000
/** "这瓶酒已经取完或作废了"：取、编辑时这一瓶刚被别人取完或作废。刷新 */
export const WINE_NOT_STORED = 1100011001
/** "取完之后剩的要比现在少"：取酒时这一瓶刚被别人取过、余量变了。刷新以后"取完之后"那一排照新的余量重排，选的那一档不在了就清掉 */
export const WINE_TAKE_INVALID = 1100011003
/** "已过期 14 天，请店主先延期"：谁都取不了（店主也要先延期）。错误次数不加 */
export const WINE_EXPIRED = 1100011005
/** "手机号不对，还能试 3 次" */
export const WINE_PHONE_WRONG = 1100011006
/** "手机号连着错了 5 次，请店主来取"：店员取不了这一瓶了（店主报对了照样能取，报对一次清零） */
export const WINE_PHONE_LOCKED = 1100011007
/** "这款酒最多还能存 1 瓶"：在单上存酒，存的瓶数超过了单上的份数（别人刚从这张单存过）。重取单上的酒（getWineOrderItems） */
export const WINE_ORDER_EXCEEDED = 1100011010
/** "只能沿用同一张单上的客人"：沿用的那一瓶刚被取完、作废了（只能沿用还存着的）。换成填客人，重取能沿用的客人 */
export const WINE_CUSTOMER_INVALID = 1100011011
/** "照片没传上，请重拍"：存、取、编辑时带的照片挂不上（没传上、别家店的、已经挂过）。照片格子清空 */
export const PHOTO_NOT_EXISTS = 1100011018
/** "这笔已经删过了"（记账里记的零散开销）：两个人同时删、或者删的回包丢了再点。刷新列表，划掉的那一行写着谁几点删的 */
export const LEDGER_EXPENSE_REMOVED = 1100014008
/** "这笔已经删过了"（现金支出，交班那边的）。同上 */
export const SHIFT_EXPENSE_REMOVED = 1100008005
/** v1.7.0 #6：该笔挂账已回款，请先在挂账状况撤销回款 */
export const CREDIT_TAB_REPAID_REVOKE_BLOCKED = 1100059089
