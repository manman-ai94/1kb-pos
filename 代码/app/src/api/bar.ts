// 商家端用到的接口。金额一律是"分"的整数；时间是毫秒；营业日是形如 2026-11-29 的字符串。
// 收款、记团购券、退款、退单、赠送、点单、记现金支出、存酒、记一笔可以带一个操作编号 requestId（见 utils/rid.ts）：同一个编号后端只做一次。
//   面板上的编号只在做成、或者报"操作编号重复了"时换，关了面板再开不换；判断"是不是同一次"只比后端查重比的那几样。
// 权限：岗位上能设的十样见 utils/session.ts 的 Perms。"老板版"的东西看 view（平板上默认店员版），不直接看 perms。
// 换掉别的优惠要点两下确认（整改 D）：见 PAY_REPLACES_PROMO、PROMO_REPLACES_MANUAL。
// 存酒关了还能查能取（整改 E）：见 me.modulesOff、WineList.readonly。照片走 uploadWinePhoto（utils/upload.ts），显示时套 utils/format 的 img()。
import { request } from '@/utils/request'
import { me, noPerms, noteBizDate, noteShift, pendingPassword, sessionGen, setSession, setStaleLoader, setTokens } from '@/utils/session'
import type { Perms } from '@/utils/session'
import { uploadPhoto } from '@/utils/upload'
import type { PhotoSaved } from '@/utils/upload'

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
}
/** 单上一行的种类（OrderItem.kind）：单点 */
export const KIND_NORMAL = 0
/** 团购套餐：这一行带钱，不算出品份数 */
export const KIND_SET = 1
/** 套餐里的一杯：出品用，金额 0，跟着套餐退 */
export const KIND_IN_SET = 2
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
  /** 出品了没有。2026-12-09 起下单就算出品（交给吧台），新下的轮次都是真；12-09 以前下的、没点过"出品"的是假 */
  made: boolean
  /** 反结账时从结账页"补单"下的这一轮：补记账，酒早就上过了，直接算已出品 */
  backfill: boolean
  orderedByName: string
  orderedAt: number
  items: OrderItem[]
}
/** 一张单的详情（get）：每一轮点了什么。已收、应收、结清时间这几样只在桌台列表（Order）里有 */
export interface OrderDetail extends Omit<Order, 'payAmount' | 'paid' | 'closedAt'> {
  batches: Batch[]
}
export interface Category {
  id: number
  name: string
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
}
/**
 * 下单时的一样。注意没有价格：价格由后端按酒单、团购项目自己算。
 * 单点的酒：{ productId, quantity, specs }；团购套餐：{ grouponId, quantity, picks }。productId 和 grouponId 只给一样
 */
export interface PlaceItem {
  /** 6.2 挂起：先下单、晚点再叫吧台做 */
  hold?: boolean
  productId?: number
  /** 团购套餐：哪个团购项目 */
  grouponId?: number
  /** 几份（套餐是几份套餐），1 到 99 */
  quantity: number
  specs?: { group: string; option: string }[]
  /** 团购套餐里任选的组挑了哪几款。固定的组不用给；没有任选的组就不给 */
  picks?: SetPick[]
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

// ---------- 登录、我是谁、改密码 ----------
export interface LoginResult {
  userId: number
  accessToken: string
  refreshToken: string
  /** 登录到了哪家店 */
  tenantId: number
  /** 平台管理员 */
  platform: boolean
  /** 要先改密码：店主或管后台的人建的账号、给他重设过密码的。为真时先进改密码页，改好才往下走 */
  mustChangePassword: boolean
}
/** 我是谁（/bar/shop/me） */
export interface MeInfo {
  shopId: number
  shopName: string
  userId: number
  nickname: string
  owner: boolean
  platform: boolean
  /** 平台进店：只能看 */
  readOnly: boolean
  /** 要先改密码 */
  mustChangePassword: boolean
  perms: Perms
  /** 这家店开了哪些增值模块 */
  modules: string[]
  /** 开过、现在关着的增值模块（从没开过的不在里面）。存酒关了还能查能取，导航照样有"存酒"（只读） */
  modulesOff: string[]
  /** 今天的营业日，形如 2026-11-29 */
  bizDate: string
}

/**
 * 登录。要先改密码的（mustChangePassword），刚填的密码顺手放进 pendingPassword（只在内存里），
 * 改密码页拿它当"原密码"，不用再填一遍
 */
export async function login(username: string, password: string, shopName?: string): Promise<LoginResult> {
  const data = await request<LoginResult>('POST', '/bar/auth/login', { username, password, shopName: shopName || undefined }, { auth: false })
  setSession({ accessToken: data.accessToken, refreshToken: data.refreshToken, tenantId: data.tenantId })
  const mustChangePassword = !!data.mustChangePassword
  me.mustChangePassword = mustChangePassword
  pendingPassword.value = mustChangePassword ? password : ''
  return { ...data, mustChangePassword }
}

// 发出去的第几次、已经用上的是第几次："我是谁"先发后到的旧结果不盖掉新的
let meSent = 0
let meApplied = 0

/**
 * 我是谁、在哪家店、能做什么、开了哪些模块、要不要先改密码、今天的营业日。
 * "这台是我自己的"（me.ownDevice）不在这里取：它是这台设备上记的，跟着账号现读。
 * 碰壁以后的重取（markStale）也走这里
 */
export async function loadMe() {
  const sent = ++meSent
  const gen = sessionGen()
  const data = await request<MeInfo>('GET', '/bar/shop/me')
  // 取的这一会儿换了人（退出、重新登录），或者后发的已经先回来了：这一份不要
  if (gen !== sessionGen() || sent < meApplied) return me
  meApplied = sent
  Object.assign(me, data, {
    shopName: data?.shopName || '',
    nickname: data?.nickname || '',
    owner: !!data?.owner,
    platform: !!data?.platform,
    readOnly: !!data?.readOnly,
    mustChangePassword: !!data?.mustChangePassword,
    // 后端没回的那几样按"不能"算，不留上一个人、上一次的
    perms: { ...noPerms(), ...(data?.perms || {}) },
    modules: data?.modules || [],
    modulesOff: data?.modulesOff || [],
    loaded: true
  })
  noteBizDate(data?.bizDate)
  return me
}
setStaleLoader(loadMe)

/**
 * 改密码回的：改好以后这个账号以前的登录都作废了（别的手机、电脑上的掉线），这台换用这一份新凭证。
 * 原来只有被要求先改密码的人才作废、才回；2026-12-01（小事 2）起自己想改的也一样。老后端回的是空，就接着用原来的
 */
export interface PasswordResult {
  accessToken: string | null
  refreshToken: string | null
  expiresTime: number | null
}

/**
 * 自己改密码，人人能用（店主也能）。原密码由后端核对，不对报"原密码不对"；新密码 6 到 16 位，不能跟原来一样（报"新密码不能跟原来的一样"）。
 * 改好以后不用再"先改密码"，pendingPassword 也清掉。
 * 改好以后，后端把这个账号以前的登录都作废（别的手机、电脑上的都掉线），回一份新凭证，这里换上接着用，正在改的这台不掉。
 * 被要求先改密码的（别人给他建的账号、重设的密码，临时密码别人也知道）一直是这样；自己想改的 2026-12-01（小事 2）起也这样
 */
export async function changePassword(oldPassword: string, newPassword: string) {
  const r = await request<PasswordResult | null>('POST', '/bar/auth/password', { oldPassword, newPassword })
  if (r?.accessToken && r.refreshToken) setTokens(r.accessToken, r.refreshToken)
  me.mustChangePassword = false
  pendingPassword.value = ''
  return r
}

export const getAreas = () => request<Area[]>('GET', '/bar/area/list')
export const getTables = () => request<Table[]>('GET', '/bar/table/list')
/** 桌台上的单：进行中的、已结清还没清台的、反结账中不占桌的 */
export const getOpenOrders = () => request<Order[]>('GET', '/bar/order/open-list')
/** 开台。桌上挂着已结清的单会报"A3 已结清，先清台" */
/** 6.2：开台可以带负责员工（这张桌的业绩归谁）、熟客手机尾号（4 位）和称呼 */
export const openTable = (tableId: number, guests: number, extra?: { staffId?: number; customerTail?: string; customerName?: string; minSpend?: number }) =>
  request<number>('POST', '/bar/order/open', { tableId, guests, ...(extra || {}) })
/** 6.2 开台时能选的负责员工：这家店的人 */
export const getStaffOptions = () => request<{ id: number; name: string }[]>('GET', '/bar/order/staff-options')
/** 6.2 新增搭台子单：在这张单的桌上再开一张单（各点各的、各结各的）。回子单的编号 */
export const openSub = (id: number) => request<number>('POST', '/bar/order/sub-open', { id })
/** 6.2 合并搭台子单：这张桌上别的进行中的单都并进主单 */
export const mergeSubs = (id: number) => request<boolean>('POST', '/bar/order/sub-merge', { id })
/** 6.2 联台：两张在座的桌互相指上（各记各的单，结账时可以合在一起结） */
export const linkOrders = (orderId: number, targetId: number) => request<boolean>('POST', '/bar/order/link', { orderId, targetId })
/** 6.2 解除联台 */
export const unlinkOrder = (id: number) => request<boolean>('POST', '/bar/order/unlink', { id })
/** 6.2 认领本桌：把这张进行中的单的负责员工改成我 */
export const claimOrder = (id: number) => request<boolean>('POST', '/bar/order/claim', { id })
/** 6.2 待买单：客人叫了买单、还没付。on 假是取消 */
export const setPrecheck = (id: number, on: boolean) => request<boolean>('POST', '/bar/order/precheck', { id, on })
/** 6.2 叫起：挂起的一样酒现在让吧台做 */
export const fireItem = (id: number) => request<boolean>('POST', '/bar/order/item-fire', { id })
/** 6.2 催单 */
export const rushItem = (id: number) => request<boolean>('POST', '/bar/order/item-rush', { id })
/** 撤台：没酒没钱的单作废。反结账中的不能撤 */
export const cancelOrder = (id: number) => request<boolean>('POST', '/bar/order/cancel', { id })
/**
 * 清台：已结清的单把桌腾出来，单子不动。已经清过的也回 true。
 * 清了台以后，这张单上没出品的轮次从吧台待办里拿掉、不算出品（第 5 件）；清之前还有没出品的，桌台详情上"清台"要点两下
 */
export const clearOrder = (orderId: number) => request<boolean>('POST', '/bar/order/clear', { orderId })
/**
 * 一键清台（交班页，打烊时用；小事 1）：把已结清还没清台的桌一次清掉，回清了几桌（0 是没有要清的，或者刚被别人清完了）。
 * orderIds 带点第二下"确认清台 N 桌"时看到的那几张（桌台列表里已结清、占着桌的）：后端只清这几张里现在还已结清、还占着桌的，
 * 这几秒里刚结清的桌不跟着清。不带是所有已结清没清台的。一次最多 500 张。
 * 跟一张张清一样：人人能点，不开班、不动钱；反结账中的、还没结清的不清；没出品的轮次照第 5 件拿掉。
 * 回包丢了再点一次只会清剩下的，不用操作编号
 */
export const clearAllTables = (orderIds?: number[]) =>
  request<number>('POST', '/bar/order/clear-all', orderIds ? { orderIds } : {})
/** 反结账：已结清的单重新打开来改。没交班的店主和岗位能退款的能做，交了班的只有店主 */
export const reopenOrder = (orderId: number) => request<boolean>('POST', '/bar/order/reopen', { orderId })

export const getOrder = (id: number) => request<OrderDetail>('GET', '/bar/order/get', { id })
export const getCategories = () => request<Category[]>('GET', '/bar/category/list')
/** 酒单一页最多几款：后端分页的上限，多要报错 */
const PRODUCT_PAGE = 200
/**
 * 酒单上的酒，在售、沽清、下架的都有（status 看是哪一种；删掉的不在）。点单页、沽清页、存酒选酒用。
 * 整个酒单一页一页取完（简报后补：原来只取第一页 200 款，超过 200 款的店后面的看不到），跟店铺后台的 getAllProducts 一个取法：
 * 这一页不满、或者取够了总数就停，200 款以内的店照旧只取一次；一页取完再取下一页，不一下子发一串请求。
 * 有一页没取到就整个算没取到（照旧报错），不拿半份酒单当全部。
 * 后端按排序、编号排，中途有人加了、删了酒，前后两页可能错开一款：按编号去重，最多取 100 页
 */
export const getProducts = async () => {
  const seen = new Set<number>()
  const all: Product[] = []
  for (let pageNo = 1; pageNo <= 100; pageNo++) {
    const page = await request<{ list: Product[]; total: number }>('GET', '/bar/product/page', { pageNo, pageSize: PRODUCT_PAGE })
    const list = page.list || []
    for (const p of list) {
      if (seen.has(p.id)) continue
      seen.add(p.id)
      all.push(p)
    }
    if (list.length < PRODUCT_PAGE || pageNo * PRODUCT_PAGE >= page.total) break
  }
  return all
}
/** 沽清（on 为真）或者恢复在售，人人能点，只在在售和沽清之间切。已下架的报"已下架的酒不能沽清"（PRODUCT_OFF_SHELF） */
/** 6.2 置顶到客人酒单、取消置顶（主理人推荐）。要能看营业数 */
export const featureProduct = (id: number, on: boolean) => request<boolean>('POST', '/bar/product/feature', { id, on })
export const soldOut = (id: number, on: boolean) => request<boolean>('POST', '/bar/product/sold-out', { id, soldOut: on })
/**
 * 点单、加单：下一轮。回的是这一轮的编号。
 * 已结清还没清台的单再点：后端在这张桌接一张新单，这一轮落在新单上（下完回桌台页按桌重新取单）。
 * backfill：反结账时从结账页"补单"，这一轮直接算已出品；只有反结账中的单认。
 * 团购套餐跟酒一起点（见 PlaceItem）：价钱只认项目上的团购价；停用了、里面的酒沽清或下架了、规格没了、任选没挑对，后端都会拦
 */
export const placeOrder = (orderId: number, items: PlaceItem[], remark?: string, requestId?: string, backfill?: boolean) =>
  request<number>('POST', '/bar/order/place', { orderId, items, remark, requestId: requestId || undefined, backfill: backfill || undefined })
export const moveOrder = (orderId: number, tableId: number) => request<boolean>('POST', '/bar/order/move', { orderId, tableId })
export const mergeOrder = (fromId: number, toId: number) => request<boolean>('POST', '/bar/order/merge', { fromId, toId })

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
  /** 1 微信 2 支付宝 3 现金 4 团购券 */
  method: number
  amount: number
  /** 这一笔已经退回去多少 */
  refundedAmount: number
  /** 0 等待支付 1 已收 2 已取消 */
  status: number
  /** 扫码的：收款码那一屏点开了"结清并清台"，这一笔到账、正好收齐时顺手清台 */
  clearTable?: boolean
  receivedByName: string
  paidAt?: number
  createTime: number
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
  /** 用着哪条预设优惠（打折、满减）。没有是空。名字是点"用"那一刻存下的，老板之后改了、删了也不变 */
  promoId?: number | null
  promoName?: string | null
  /** 预设优惠（打折、满减）让了多少。没用，或者用着但这张单上没有能让的酒，是 0 */
  promoOff: number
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
  /** 1 微信 2 支付宝 3 现金 4 团购券 */
  method: number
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
/**
 * 收一笔钱。method：1 微信 2 支付宝（出收款码，等客人付）3 现金（当场收下）。回的是这一笔收款的编号。
 * 只收单点部分：金额不能超过单点还差（PayInfo.normalDue）；单上有套餐还没收券时，多了报"最多收 X 元，双人特调 还没收券"。
 * 团购券不走这里（传 4 会被拦，要从结账页的"团购券"面板记），走 payGroupon。
 * clearTable：这一笔正好收齐时顺手清台（结清并清台）。扫码的记在这一笔上，到账、正好收齐时才清
 */
export const pay = (orderId: number, method: number, amount: number, clearTable?: boolean, requestId?: string) =>
  request<number>('POST', '/bar/pay/pay', { orderId, method, amount, clearTable: clearTable || undefined, requestId: requestId || undefined })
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
    clearTable: body.clearTable || undefined,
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
  request<boolean>('POST', '/bar/pay/settle', { orderId, clearTable: clearTable || undefined })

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
export const voidItem = (itemId: number, quantity: number, reason: string, requestId?: string, part?: AdjustPart, notMade?: boolean) =>
  request<boolean>('POST', '/bar/order/void-item', {
    itemId,
    quantity,
    reason,
    requestId: requestId || undefined,
    part: part || undefined,
    notMade: notMade || undefined
  })
/** 赠送：把一样酒里的几份送给客人。超了这一班的赠送额度报"超出本班赠送额度，可赠 X 元"（GIFT_CAP_EXCEEDED） */
export const giftItem = (itemId: number, quantity: number, reason: string, requestId?: string) =>
  request<boolean>('POST', '/bar/order/gift-item', { itemId, quantity, reason, requestId: requestId || undefined })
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

// ---------- 今日订单 ----------
/**
 * 今日订单的一行：一次结清，或者一次反结账。金额单位：分。
 * 顶上的单数 = 结清行 − 反结账行，金额 = 各行的 amount 相加
 */
export interface ClosedOrder {
  /** 订单编号，点进去看这张单用 */
  id: number
  /** 这条结清（反结账）记录的编号 */
  settleId: number
  /** settle 结清、reopen 反结账 */
  kind: 'settle' | 'reopen'
  tableNo: string
  guests: number
  openedByName: string
  /** 谁结清的、谁反结账的。老数据是空 */
  operatorName: string | null
  /** 这条记录的时间（结清或反结账的时间），毫秒 */
  closedAt: number
  /** 应收 */
  payAmount: number
  /** 结清行：这次结清之后退掉的；反结账行：0 */
  refundAmount: number
  /** 结清行 = 应收 − 之后退掉的；反结账行 = −应收 */
  amount: number
  /** 这次结清后来被反结账了 */
  reopened: boolean
  /** 6.2：这张单收到的钱是哪几种方式（1 微信 2 支付宝 3 现金 4 团购券），钱多的在前。是现在的样子 */
  methods?: number[]
  /** 6.2：这张单签单还没回款的（不在实收里）。没有是 0 */
  credit?: number
  /** 6.2：1 预订到店开的单 2 爽约没收定金记成的单（只有钱、没有酒） */
  reserveKind?: number
  /** 6.2：结清那一刻单上收钱的几行 */
  lines?: { name: string; quantity: number; amount: number }[]
}
/** 某一天的退单、赠送、退款明细，晚的在前。退单赠送列的时候先 mergeAdjusts() 合成一次一行，小标签用 adjustTags() */
export interface DayLog {
  adjusts: AdjustLog[]
  refunds: RefundLog[]
  /**
   * 这一天的手动赠送：几份、多少钱，扣掉送了又退的（那杯算退单），跟老板工作台"赠送"那一格同一个数（后端算好的：
   * 退掉的是不是手动送的要看那条赠送，它可能在前一天，界面上自己加不准）。送在前一天、退在这一天的是负的。按优惠送的不在里面
   */
  giftCount?: number
  giftAmount?: number
  /** 这一天按预设优惠送了几次（送了又退不减） */
  promoGiftTimes?: number
}
/**
 * 某个营业日的订单（结清、反结账），晚的在前。date 形如 2026-11-29，不填是今天；最多往前 7 天。
 * 人人能看每一行（收银、退款、反结账要用）；顶上的合计界面上只在 view.sales 时显示
 */
/** 6.2 免低消、取消免低消。要岗位能退款 */
export const waiveMinSpend = (orderId: number, waived: boolean) => request<boolean>('POST', '/bar/pay/min-waive', { orderId, waived })
/** 6.2 按品分账：勾几样酒先付掉（method：1 微信 2 支付宝 3 现金），金额后端算。回这一笔收款的编号；扫码的是等待支付，要再 fakeConfirm */
export const payItems = (orderId: number, method: number, itemIds: number[], requestId?: string) =>
  request<number>('POST', '/bar/pay/pay-items', { orderId, method, itemIds, requestId: requestId || undefined })
/** 6.2 签单账本的一条。金额单位：分 */
export interface CreditTab {
  id: number
  orderId: number
  tableNo: string
  signer: string
  amount: number
  note?: string | null
  /** 回款了 */
  settled: boolean
  signedByName: string
  signedAt: number
  repaidMethod?: number | null
  repaidAt?: number | null
}
/** 6.2 签单挂账：把这张单单点部分还差的钱全部签掉，就此结清。签单不算实收 */
export const signCredit = (orderId: number, signer: string, note?: string, requestId?: string, clearTable?: boolean) =>
  request<number>('POST', '/bar/pay/credit-sign', { orderId, signer, note: note || undefined, requestId: requestId || undefined, clearTable: clearTable || undefined })
/** 6.2 签单回款：按回款的方式（1 微信 2 支付宝 3 现金）补一笔真的收款，并入今天的实收。要交班权限 */
export const repayCredit = (id: number, method: number, requestId?: string) =>
  request<boolean>('POST', '/bar/pay/credit-repay', { id, method, requestId: requestId || undefined })
export const getCreditList = () => request<CreditTab[]>('GET', '/bar/pay/credit-list')
export const getCreditSigners = () => request<string[]>('GET', '/bar/pay/credit-signers')
/** 6.2 订单里原位全退冲回：已结清的单收到的钱按原来的方式全部退回，单子仍是已结清。回这次退了多少分。要岗位能退款 */
export const refundAll = (orderId: number, reason: string, requestId?: string) =>
  request<number>('POST', '/bar/pay/refund-all', { orderId, reason, requestId: requestId || undefined })
/** 6.2 订单里原位改收款方式：已结清的单某一笔在现金、微信、支付宝之间改（method：1 微信 2 支付宝 3 现金）。要岗位能退款 */
export const changePayMethod = (paymentId: number, method: number, requestId?: string) =>
  request<boolean>('POST', '/bar/pay/change-method', { paymentId, method, requestId: requestId || undefined })
// ---------- 0.6.0 外场呼吧台收现金（现金收口到吧台） ----------
/** 待收现金的一条。金额单位：分（现在该收多少，不是呼叫那一刻的数） */
export interface CashCall { id: number; orderId: number; tableNo: string; amount: number; subNo?: number; guests?: number; openedAt?: number; calledAt: number; calledBy: string }
/** 客人要付现金，呼吧台来收。人人能点；一张单同时只挂一条 */
export const callCashier = (orderId: number) => request<number>('POST', '/bar/pay/call-cashier', { orderId })
/** 待收现金的清单，人人能看；amount 是后端算的现在该收多少（含低消补差） */
export const getCashCalls = () => request<CashCall[]>('GET', '/bar/pay/cash-calls')
/** 吧台确认现金入箱：收这张单现在还差的数（现金），收齐就结清、桌子空出来。回收了多少分。要能经手现金 */
export const cashConfirm = (id: number, requestId?: string) => request<number>('POST', '/bar/pay/cash-confirm', { id, requestId: requestId || undefined })
export const cashCallCancel = (id: number) => request<boolean>('POST', '/bar/pay/cash-call-cancel', { id })

// ---------- 0.6.0 存酒到期唤醒（老板看板） ----------
export interface WakeBottle { id: number; productName: string; locker?: string | null; remain: number; expireAt: any; daysLeft: number }
/** 一位客人一行。segment：d3 三天内、d7 七天内、expired 已过期、woke 已唤醒（3 天之内联系过） */
export interface WakeGuest { phone: string; name: string; segment: 'd3' | 'd7' | 'expired' | 'woke'; daysLeft: number; lastRemindAt?: number | null; wines: WakeBottle[] }
export const getWakeList = () => request<WakeGuest[]>('GET', '/bar/wine/wake-list')
/** 记一次联系：1 打电话 2 发短信（现在没开通，会报错）3 复制话术 */
export const wakeMark = (phone: string, channel: number) => request<boolean>('POST', '/bar/wine/wake-mark', { phone, channel })
/** 批量续期：days 只能 7、15、30、60。只有店主 */
export const extendWineBatch = (ids: number[], days: number) => request<number>('POST', '/bar/wine/extend-batch', { ids, days })

// ---------- 0.6.0 会员储值（模块 member） ----------
export interface MemberCard { id: number; phone: string; phoneTail: string; name: string; principalBalance: number; giftBalance: number; balance: number; totalTopup: number; totalSpend: number; status: number }
export const findMemberCard = (phone: string) => request<MemberCard | null>('GET', '/bar/member/find', { phone })
export const getMemberCards = (q?: string) => request<MemberCard[]>('GET', '/bar/member/list', q ? { q } : {})
/** 充值（没有卡就建卡）。金额单位：分；payMethod 1 微信 2 支付宝 3 现金 */
/** 0.6.4：staffId 是这笔充值的业绩算给谁（不传是操作的人）；tableNo 是在哪一桌充的（不传是无桌散充，排行里归到"吧台"） */
export const memberTopup = (body: { phone: string; name?: string; principal: number; gift?: number; payMethod: number; staffId?: number; tableNo?: string; requestId?: string }) => request<number>('POST', '/bar/member/topup', body)
/** 一张卡的一条流水。type：1 充值 2 扣卡消费 3 退款退回卡里 4 撤回充值；金额单位分，扣的是负数 */
export interface MemberTxn { id: number; type: number; principalDelta: number; giftDelta: number; payMethod: number | null; orderId: number | null; undone: boolean; operatedAt: number; note: string | null; who: string | null; staffId: number | null; staffName: string | null; tableNo: string | null }
/** 一张卡的流水，新的在前，最多 200 条。要能经手现金 */
export const getMemberTxns = (cardId: number) => request<MemberTxn[]>('GET', '/bar/member/txns', { cardId })
/** 撤回一笔充值：卡里的本金、赠送都还够这一笔才撤得了；业绩和提成冲回原归属员工。要能经手现金，还要有退款权限 */
export const memberTopupUndo = (txnId: number, reason?: string, requestId?: string) => request<number>('POST', '/bar/member/topup-undo', { txnId, reason: reason || undefined, requestId: requestId || undefined })
export const memberPay = (orderId: number, cardId: number, amount: number, clearTable?: boolean, requestId?: string) =>
  request<number>('POST', '/bar/member/pay', { orderId, cardId, amount, clearTable: clearTable || undefined, requestId: requestId || undefined })

/** 桌台页一次取齐：所有还占着桌、没结清的单的详情（每一张跟 getOrder 回的一样）。0.6.0-Prep 加的，省得一张单调一次 */
export const getOpenDetails = () => request<any[]>('GET', '/bar/order/open-details')
export const getClosedOrders = (date?: string) => request<ClosedOrder[]>('GET', '/bar/order/closed-list', date ? { date } : {})
/** 某个营业日的退单、赠送、退款明细。date 不填是今天；最多往前 7 天。要有交班权限或者能看营业数 */
export const getDayLog = (date?: string) => request<DayLog>('GET', '/bar/order/day-log', date ? { date } : {})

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
  points: { label: string; rev: number; orders: number }[]
  /** 这一段的支出（含固定开销摊到这几天的）。没开通记账、或者看不了账是空 */
  expense?: number | null
  fixed?: number | null
  /** 这一段从哪个营业日到哪个营业日（后端回的是 [年, 月, 日]） */
  from?: any
  to?: any
  /** 这一段里每个人的业绩，高的在前（开通了业绩和提成才有）。金额单位：分 */
  staff?: { name: string; amount: number }[] | null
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
   * 优惠合计：有优惠的单有几张，一共让了多少 = 打折 + 减免 + 抹零 + 预设优惠的打折满减（promoOffAmount）。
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
  /** 抹零 */
  wipeCount: number
  wipeAmount: number
  /** 预设优惠里打折、满减让的：几单、让了多少（不含按优惠送的酒；反结账冲掉的记负的） */
  promoOffCount: number
  promoOffAmount: number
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
export const isOldReport = (r: ShiftReport) => r.rateAmount + r.reduceAmount + r.wipeAmount + (r.promoOffAmount || 0) !== r.discountAmount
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
/** 6.2 盲盘交班：只填实点现金（分），回现金差额（实点 − 应有，分）。交完等老板验收，验收前不能开下一班 */
export const blindCloseShift = (shiftId: number, cashCounted: number) => request<number>('POST', '/bar/shift/blind-close', { shiftId, cashCounted })
/** 6.2 等验收的那一班和它的交班单。要有交班权限 */
export const getPendingAccept = () => request<Shift | null>('GET', '/bar/shift/pending-accept')
/** 6.2 验收一班盲盘交的交班单，验收完马上开下一班。要有交班权限 */
export const acceptShift = (shiftId: number) => request<number>('POST', '/bar/shift/accept', { shiftId })
export const getShiftList = (beforeId?: number) => request<Shift[]>('GET', '/bar/shift/list', beforeId ? { beforeId } : {})
/** 一班的账。交了的班：有交班权限或者能看营业数；进行中的那一班：要有交班权限 */
export const getShift = (id: number) => request<Shift>('GET', '/bar/shift/get', { id })

// ---------- 门店设置 ----------
export interface ShopSetting {
  /** 固定备用金，单位：分。开班时先填好它，自动开班直接用它 */
  floatAmount: number
}
export const getShopSetting = () => request<ShopSetting>('GET', '/bar/shop/setting')

// ---------- 存酒取酒（增值模块 wine） ----------
// 存酒是客人的东西：平台关掉存酒以后（以前开过），查名单、看详情、取酒、延期、作废、编辑、撤销、查历史照常，
// 只停新存（存酒页、在单上存）、拍照、读默认天数，那几个接口报"还没开通"（MODULE_OFF）。这时 WineList.readonly 为真，me.modulesOff 里有 wine。
// 从没开过的店哪个都调不通。
// 手机号：完整的只给店主（customerPhone），别人只有尾号（phoneTail）。店员搜只能按称呼和尾号（输满 11 位后端只拿最后 4 位当尾号找）。
// 余量的说法和几档见 utils/format 的 remainText、WINE_REMAIN_OPTIONS、wineTakeOptions；"王先生 · 尾号 6621"用 customerText。
// 照片：先 uploadWinePhoto 传上去拿编号，存酒、取酒、编辑时带 photoId；地址（photoUrl）显示时套 img()

/** 存酒的状态（Wine.status）：存着 */
export const WINE_STORED = 0
/** 已取完 */
export const WINE_TAKEN = 1
/** 已作废 */
export const WINE_VOIDED = 2
/** 存酒状态的叫法，下标就是 status。查历史时每瓶后面标"在存""已取完""已作废" */
export const WINE_STATUS_NAMES = ['在存', '已取完', '已作废']
/** 存取记录的种类（WineLog.type）：存入 */
export const WINE_LOG_STORE = 1
/** 取酒（店主能撤销最近的一次，见 Wine.canUndo） */
export const WINE_LOG_TAKE = 2
/** 延期 */
export const WINE_LOG_EXTEND = 3
/** 作废 */
export const WINE_LOG_VOID = 4
/** 编辑（店主改资料、余量，说明里写改了什么） */
export const WINE_LOG_EDIT = 5
/** 撤销取酒 */
export const WINE_LOG_UNDO = 6
/** 存取记录的叫法，下标就是 type */
export const WINE_LOG_NAMES = ['', '存入', '取酒', '延期', '作废', '编辑', '撤销取酒']

/** 一条存取记录（Wine.logs），晚的在前 */
export interface WineLog {
  id: number
  /** 1 存入 2 取酒 3 延期 4 作废 5 编辑 6 撤销取酒（WINE_LOG_ 开头的几个） */
  type: number
  /** 做完这一次还剩多少（余量，说法用 remainText） */
  remainAfter: number
  /**
   * 补一句：延期写延到哪天（"延到 12-29"，后端只回月日，跟交班单上一个说法）；作废写原因；编辑写改了哪几样（手机号只写尾号："手机号 尾号6621→尾号8888；余量 约5成→约7成"）；
   * 撤销取酒写撤的是哪一次（"撤销 11-29 20:02 阿杰的取酒"）。存入、取酒是空
   */
  note?: string | null
  /** 这一次拍的照片（相对地址，显示时套 img()）。没拍是空 */
  photoUrl?: string | null
  /** 这次取酒后来被店主撤销了：界面上划掉（App.vue 的 is-struck），后面写"已撤销" */
  undone: boolean
  undoneByName?: string | null
  /** 几点撤销的，毫秒 */
  undoneAt?: number | null
  operatedByName: string
  operatedAt: number
}
/** 一瓶存酒 */
export interface Wine {
  id: number
  /** 6.2 在哪张桌上饮用中（开台顺手取酒）。不在是空 */
  inUseTableNo?: string | null
  inUseOrderId?: number | null
  customerName: string
  /** 完整手机号：只给店主；别人是空（界面上一律用 phoneTail，不要从这里截） */
  customerPhone: string | null
  /** 手机尾号，4 位，比如 6621。界面上写"王先生 · 尾号 6621"（utils/format 的 customerText） */
  phoneTail: string
  productName: string
  /** 从单上存的：单上那一行的规格（比如"整瓶""单杯"）。界面上酒名后面跟着写"麦卡伦 12 年 · 整瓶"（utils/format 的 wineName）。没有是空 */
  specText?: string | null
  picUrl?: string | null
  /** 最近一张照片（相对地址，显示时套 img()；点了 uni.previewImage 看大图）。没拍过是空 */
  photoUrl?: string | null
  /** 从哪张单上存的：那张单当时的桌号，详情写"来自 A3 · 11-29"（日子用 storedDate）。从存酒页直接存的是空 */
  tableNo?: string | null
  /**
   * 还剩多少，百分数：100 没开封；开过的是 10、20……90（大概剩几成）；0 是取完了。
   * 整改 E 之前存的老记录里可能是 75、67、33、25（几分之几），remainText 照样认
   */
  remain: number
  locker?: string | null
  /** 0 存着 1 已取完 2 已作废（WINE_STORED、WINE_TAKEN、WINE_VOIDED）。店员只拿得到存着的 */
  status: number
  /** 存进来的那一刻（日历上的时间），毫秒 */
  storedAt: number
  /**
   * 哪个营业日存进来的，形如 2026-11-30。到期日就是从这一天往后数的：过了半夜存的、头一班没交时存的，跟日历上的日子不一样。
   * 界面上"存入""来自 A3 · 11-29"写这个（不写 storedAt 的日子，不然"存入"跟"到期"之间看着少一天）
   */
  storedDate?: string | null
  storedByName: string
  /** 到期日，形如 2026-12-12 */
  expireAt: string
  /** 离到期还有几天（按今天的营业日）。0 是今天到期，负数是已经过期 */
  daysLeft: number
  /** 过期了（到期日早于今天的营业日）：谁都取不了，店主先延期（店员看到灰的"已过期 · 找店主延期"，店主看到"延 30 天"） */
  expired: boolean
  /** 手机号连着错了 5 次：店员取不了，要店主来（店主报对了照样能取） */
  phoneLocked: boolean
  /** 我现在能不能取这一瓶（后端算好的：存着、没过期，店员还要没被锁住）。界面上照它给不给"取酒" */
  canTake: boolean
  /** 能不能撤销上次取酒：只有店主，而且最近一条记录是没撤销过的取酒 */
  canUndo: boolean
  /** 存取记录，晚的在前。只有 getWine 带，名单（getWineList）里没有 */
  logs?: WineLog[]
}
export interface WineList {
  /** 一共存着几瓶（全店，不跟着搜索变） */
  storedCount: number
  /** 7 天之内到期的有几瓶 */
  soonCount: number
  /** 已经过期的有几瓶 */
  expiredCount: number
  /** 存酒模块现在关着（以前开过）：没有"新增存酒"和拍照，顶上写"已停用"；查、取、延期、作废、编辑、撤销照常 */
  readonly: boolean
  /** 还存着的酒，快到期的在前 */
  list: Wine[]
}
/**
 * 还存着的酒。keyword：店员能按称呼、4 位尾号找（输满 11 位后端只拿最后 4 位当尾号找，不比前面几位）；
 * 店主多一种：完整的 11 位手机号，号码完全一样才算。别的长度的数字只按称呼找
 */
/** 6.2 开台顺手取酒：把这瓶存着的酒标成在这张单的桌上饮用中（orderId 不给是取消） */
export const useWineAt = (id: number, orderId?: number) => request<boolean>('POST', '/bar/wine/use-at', { id, orderId: orderId || undefined })
export const getWineList = (keyword?: string) => request<WineList>('GET', '/bar/wine/list', keyword ? { keyword } : {})
/**
 * 一瓶存酒和它的存取记录。店主取得到各种状态的；店员只取得到存着的，取完、作废的报"这瓶存酒不存在"（WINE_NOT_EXISTS）：
 * 刷新时碰上（别人在另一台手机上刚取完）不报错，清掉选中、只刷名单
 */
export const getWine = (id: number) => request<Wine>('GET', '/bar/wine/get', { id })
/**
 * 按完整手机号查这位客人所有的酒（在存、已取完、已作废），晚存的在前。只有店主；不是 11 位报"查历史要填完整的 11 位手机号"。
 * 存酒关了照样能查
 */
export const getWineHistory = (phone: string) => request<Wine[]>('GET', '/bar/wine/history', { phone })

/** 存酒要的东西（storeWine）。从存酒页存：酒从酒单选（productId）或者手填（productName）；从单上存（orderId）：酒只能选这张单上的 */
export interface WineStoreBody {
  /** 酒单上的哪款（从酒单选、从单上选）。名字和图片后端照酒单（从单上存的照单上那一样）取，不用再传 productName */
  productId?: number
  /** 客人自带的酒（不在酒单上）：手填的酒名，不传 productId */
  productName?: string
  /** 从单上存：选的是单上哪个规格（getWineOrderItems 回的 specText 原样带回；没有规格不传）。"单杯""整瓶"分开数 */
  specText?: string
  /** 从哪张单上存（结账页、已结清没清台的桌上点的"存酒"）。从存酒页存的不传 */
  orderId?: number
  /** 沿用同一张单上已经存过的那一瓶的客人（getWineOrderItems 回的 customer.wineId）：称呼、手机号后端照那一瓶抄，这两样不用传 */
  copyCustomerFrom?: number
  /** 客人称呼。没有 copyCustomerFrom 时必填 */
  customerName?: string
  /** 客人手机号，11 位。没有 copyCustomerFrom 时必填 */
  customerPhone?: string
  /** 还剩多少：100 没开封，开过的是 10、20……90（WINE_REMAIN_OPTIONS）。新增时不默认选中，没选不让存 */
  remain: number
  /** 几瓶：开过的只能 1 瓶；没开封的 1 到 20，从单上存最多到还能存的瓶数 */
  count: number
  /** 酒柜格子，可以不填 */
  locker?: string
  /** 存多久（天）：30、60、90、180。不传就用店里设的默认天数（getWineSetting） */
  days?: number
  /** 照片（uploadWinePhoto 回的 id）。只存一瓶时才能带，一次存好几瓶带了报"一次存好几瓶时不能挂照片" */
  photoId?: number
  /**
   * 操作编号：同一次存酒用同一个，只在存成了、或者报"操作编号重复了"时换。后端只认"同一个人、填的一模一样"
   * （酒和规格、余量、几瓶、客人、酒柜格子、存多久、照片，有一样不一样都不算）：一样就原样回那几瓶的编号，不会多存；
   * 不一样报"操作编号重复了"——说明这个编号上一次其实存进去了（回包丢了以后又改了填的），不能换个编号再存一遍
   */
  requestId?: string
}
/**
 * 存酒，回存进去的那几瓶的编号（一瓶一条）。从单上存的：单子要是进行中或已结账的，这款酒在单上、不超过单上的份数
 * （超了报"这款酒最多还能存 N 瓶"，WINE_ORDER_EXCEEDED）；客人只能沿用同一张单上的（不然报"只能沿用同一张单上的客人"）。
 * 存酒关了报"还没开通"
 */
export const storeWine = (b: WineStoreBody) =>
  request<number[]>('POST', '/bar/wine/store', {
    ...b,
    productName: b.productName || undefined,
    specText: b.specText || undefined,
    customerName: b.customerName || undefined,
    customerPhone: b.customerPhone || undefined,
    locker: b.locker || undefined,
    requestId: b.requestId || undefined
  })
/**
 * 取酒：可以只取一部分。remainAfter 是取完之后还剩多少（0 是取完；别的只能选比现在少的几档，见 wineTakeOptions）。
 * customerPhone：客人报的完整手机号，11 位，后端跟这一瓶的比对：
 * - 不对报"手机号不对，还能试 N 次"（WINE_PHONE_WRONG）；同一瓶连着错 5 次，店员取不了（WINE_PHONE_LOCKED），要店主来；报对一次清零
 * - 过期的谁都取不了（WINE_EXPIRED），先查过期再核手机号
 * photoId：剩的不是 0 时挂一张照片（存酒开着时才有拍照）。存酒关了照样能取。
 * requestId：操作编号。后端认"同一个人、同一瓶、取完之后剩的一样"就是同一次：回包丢了再点，原样回成功、不会多取一次；
 *   不一样报"操作编号重复了"。只在取成了、或者报"操作编号重复了"时换（见 WinePanel 的取酒面板）。
 * 店员取完以后按编号就取不到这一瓶了（getWine 报 WINE_NOT_EXISTS）：取完要清掉选中、关面板、只刷名单
 */
export const takeWine = (id: number, remainAfter: number, customerPhone: string, photoId?: number, requestId?: string) =>
  request<boolean>('POST', '/bar/wine/take', { id, remainAfter, customerPhone, photoId: photoId || undefined, requestId: requestId || undefined })
/**
 * 延期（只有店主；存酒关了照样能延）。过期的酒要先延期才能取。
 * expireSeen：店主看着的到期日（Wine.expireAt 原样带上）。跟现在的对不上（刚延过：回包丢了再点、另一台手机上延过），
 * 后端报"到期日刚变过，刷新后再看"，不会延两回
 */
export const extendWine = (id: number, days: number, expireSeen: string) =>
  request<boolean>('POST', '/bar/wine/extend', { id, days, expireSeen })
/** 作废（只有店主；存酒关了照样能作废）。reason 是原因 */
export const voidWine = (id: number, reason: string) => request<boolean>('POST', '/bar/wine/void', { id, reason })

/** 编辑一瓶存酒要的东西（editWine）。不改的那一样不传 */
export interface WineEditBody {
  id: number
  customerName?: string
  /** 改手机号：11 位。改了以后错误次数清零 */
  customerPhone?: string
  /** 换成酒单上的另一款 */
  productId?: number
  /** 改成手填的酒名（客人自带的酒） */
  productName?: string
  /** 酒柜格子：不传是不改，传空串是清空（不放格子） */
  locker?: string
  /** 还剩多少：100 或 10–90 的整十，可以改多（改正记错的）；不能改成 0（取完要走取酒） */
  remain?: number
  /**
   * 打开编辑时看到的余量（传了 remain 就要带）。跟现在的对不上（打开以后有人取过、撤销过）报"余量刚变过，刷新后再改"，
   * 不拿旧画面上的数把别人刚取的那一下盖掉
   */
  remainSeen?: number
  /** 新拍的照片（uploadWinePhoto 回的 id） */
  photoId?: number
}
/**
 * 编辑一瓶存酒（只有店主）。只有存着的能改（过期的也算），取完、作废的报"这瓶酒已经取完或作废了"（WINE_NOT_STORED）。
 * 记一条"编辑"，说明里写改了什么（手机号只写尾号）；什么都没改就不记。不开班。存酒关了照样能改
 */
export const editWine = (b: WineEditBody) =>
  request<boolean>('POST', '/bar/wine/edit', {
    ...b,
    customerName: b.customerName || undefined,
    customerPhone: b.customerPhone || undefined,
    productName: b.productName || undefined,
    // 酒柜格子：空串有意思（清空），原样传
    locker: b.locker
  })
/**
 * 撤销最近一次取酒（只有店主，界面上点两下，第二下是"确认撤销"）。回到取之前的余量，取完的那瓶回到"存着"；
 * 那条取酒划掉（undone），再记一条"撤销取酒"。最近一条不是没撤销过的取酒报"只能撤销最近一次取酒"。不开班。存酒关了照样能撤。
 * logId：店主看着要撤的那一条取酒（详情里最新的那条记录的编号）。看过以后又有人取过，最近一次已经不是它，
 * 报"这瓶刚有人取过，刷新后再看"，不会撤成别人那一次；回包丢了再点，后端认出那一次已经撤了，回成功（不会撤第二次）
 */
export const undoWineTake = (id: number, logId: number) => request<boolean>('POST', '/bar/wine/undo-take', { id, logId })

/**
 * 单上能存的一样（getWineOrderItems 的 products）：一款酒的一个规格一行（"麦卡伦 12 年 · 单杯"和"整瓶"是两行），
 * 单点的和团购套餐里的杯规格一样的合在一起，套餐那一行不算
 */
export interface WineOrderProduct {
  productId: number
  productName: string
  /** 单上的规格（比如"单杯""整瓶"），没有规格是空。选中这一行存的时候原样带回 specText */
  specText?: string | null
  picUrl?: string | null
  /**
   * 单上这个规格的份数 = 点的 − 退的 − 结清后退款拿掉的（按杯把一份的钱退满了的、退了券的套餐杯），送的也算客人的。
   * 简报后改：按杯只退了一部分钱（补偿）的不算拿掉，照样能存；同一份分几笔退（客人各付各的），加起来退满了才算拿掉（后端算）
   */
  quantity: number
  /** 已经从这张单存了几瓶这个规格的（作废的不算）。还能存 quantity − stored 瓶，0 瓶的灰着写"已存满" */
  stored: number
  /**
   * 结清后退款拿掉了几份（quantity 已经扣掉了；钱退满了的不能再存，只退一部分的不在这里）。退过款、扣到 0 的这一样照样列着：
   * 还能存 0 瓶、是因为退了款（不扣它就还能存）的灰着写"已退款"，不写"已存满"。老的后端没有这一项
   */
  refunded?: number
}
/** 这张单上最近存过的那一位客人（沿用时只看得到尾号） */
export interface WineOrderCustomer {
  /** 那一瓶的编号：沿用这位客人时，存酒带 copyCustomerFrom: wineId */
  wineId: number
  customerName: string
  phoneTail: string
}
export interface WineOrderItems {
  orderId: number
  /** 这张单的桌号：面板标题写"A3 存酒" */
  tableNo: string
  products: WineOrderProduct[]
  /**
   * 从这张单存过、还存着的那几瓶里最近那一瓶的客人，默认沿用他（胶囊写"王先生 · 尾号 6621"，旁边一个"其他客人"）。
   * 没存过、存过的都取完或作废了是空，要现填
   */
  customer: WineOrderCustomer | null
}
/**
 * 在单上存酒之前：这张单上能存的酒、每款还能存几瓶、能沿用的客人。单子撤台、并走的报"这张单不能存酒"。
 * 存酒关了报"还没开通"
 */
export const getWineOrderItems = (orderId: number) => request<WineOrderItems>('GET', '/bar/wine/order-items', { orderId })

/** 存酒的设置 */
export interface WineSetting {
  /** 新存的酒默认存几天：30、60、90、180（店主在店铺后台"门店设置"里设，默认 90）。新增存酒面板上默认选中它 */
  defaultDays: number
}
/** 存酒的设置（新增存酒面板打开时取）。存酒关了报"还没开通" */
export const getWineSetting = () => request<WineSetting>('GET', '/bar/wine/setting')
/**
 * 传一张存酒照片，回 { id, url }：存酒、取酒、编辑时带 photoId: id。
 * url 是相对地址，挂到记录上以后才打得开（还没挂上的一律 404）：拍完的缩略图用本机那一张（filePath），不用它。
 * filePath 是本机的临时地址（utils/upload 的 choosePhoto 回的）；小程序、App 上先压一下，压不了（网页版没有压的接口）传原图。
 * 后端一张最多 4 MB，只收 JPG、PNG、WEBP；一个人一天里传了没存的最多 30 张（再传报"没存的照片太多了，明天再拍"）。存酒关了报"还没开通"
 */
export const uploadWinePhoto = (filePath: string): Promise<PhotoSaved> => uploadPhoto('/bar/wine/photo-upload', filePath)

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
  /** 提成 = 按比例的 + 指定酒款的 + 团购套餐的 − 退款扣回的 − 反结账冲回的 */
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
export interface PerfBoardLine extends Omit<PerfLine, 'clawback' | 'commission' | 'reopenCommission'> {
  clawback: number | null
  commission: number | null
  reopenCommission?: number | null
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
  kind: 'sale' | 'refund' | 'reopen'
  name: string
  quantity: number
  tableNo: string
  at: number | null
  amount: number
  commission: number
  fixed: boolean
  rateBp: number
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
  /** 每卖一份提多少。0 是这款不计提成 */
  amount: number
  /** 本月卖了几份。没有"看营业数"的人是空 */
  monthQuantity: number | null
  /** 本月这款提了多少（不含店主的）。没有"看账和提成"的人是空 */
  monthCommission: number | null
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

// ---------- 记账（增值模块 ledger，没开通的店调不通） ----------
// 固定开销（房租、工资、水电、其他固定）按天摊：第一个月从第一笔收款那天的营业日摊起（startDate），只摊剩下那些天的份；
// 开始用之前的月份不算、不提醒、不能填；某个月没填就沿用最近一次填的（fixedFrom）。
// 现金支出（钱从钱箱出）只记在交班那边一份：记账照样读进来，按它的类别并进进货、冰块水果、维修、其他，每一笔标 source: 'cash'。
// "记一笔"选了"现金支出"调交班的 addShiftExpense，没选调 addLedgerExpense；删的时候按 source 分（deleteLedgerEntry）
/** 支出的一个类别 */
export interface LedgerCategory {
  /**
   * rent 房租、salary 工资、utility 水电、fixedOther 其他固定、stock 进货、fresh 冰块水果、repair 维修、other 其他、fee 手续费。
   * 现金支出按它的类别算在进货、冰块水果、维修、其他里（整改 E 起没有单独的 cash 一类，叫法表里留着它给老后端）
   */
  key: string
  /** fixed 固定的、manual 随手记的（零散开销和现金支出）、auto 自动算进来的（手续费） */
  kind: 'fixed' | 'manual' | 'auto'
  amount: number
  /** 几笔（零散开销加现金支出，删掉的不算）。固定的和手续费是 0 */
  count: number
}
/** 一段时间的三个数。金额单位都是分。删掉的开销不算 */
export interface LedgerPart {
  income: number
  expense: number
  balance: number
  /** 其中摊到这段时间的固定开销（房租、工资、水电、其他固定）。老板工作台"今日结余"下面写"含固定开销 ¥2,200"（大于 0 才写） */
  fixed: number
  /** 支出按类别拆开，花得多的在前 */
  categories: LedgerCategory[]
}
export interface LedgerSummary extends LedgerPart {
  /** 形如 2026-11 */
  month: string
  current: boolean
  /** 这个月一共几天 */
  days: number
  /** 固定开销实际摊了几天：本月是摊到今天，过完的月份是一共；第一个月从开始那天数起（"固定开销 15 日起摊 · 已摊 16 天"）；开始用之前的月份是 0 */
  daysCounted: number
  /** 这个月自己填过固定开销（点过保存，哪怕全填 0） */
  fixedFilled: boolean
  /** 这个月没填、正沿用以前的：沿用的是哪个月，形如 2026-10（"暂按 10 月的数算"）。自己填了、或者没得沿用是空 */
  fixedFrom: string | null
  /** 第一笔收款的营业日，形如 2026-11-15：固定开销从这天摊起。还没收过钱是空 */
  startDate: string | null
  /** 这个月就是开始用的那个月：从 startDate 那天摊起，前面的日子不算 */
  firstMonth: boolean
  /** 这个月在开始用之前（还没收过钱的店，哪个月都是）：不算固定开销、不提醒、不能填（"开始使用前，不算固定开销"） */
  beforeStart: boolean
  /** 要提醒填固定开销：这个月没自己填、不早于开始用的那个月、不晚于本月。界面上只给店主看（沿用着的副标题写"暂按 10 月的数算"） */
  needFixed: boolean
  /** 扫码收款的手续费率，万分之几 */
  feeRateBp: number
  /** 今天这一天的三个数。不是本月就是 null */
  today: LedgerPart | null
}
/**
 * 一笔开销（记账页的每一笔、"今天记的"）。删掉的也列（removed），整行划掉，写"阿杰 22:10 删"，不算钱。
 * 零散开销和现金支出是两张表，编号会重：v-for 的 key 用 utils/ledger 的 entryKey(e)
 */
export interface LedgerEntry {
  /** 编号：零散开销是记账这边的，现金支出是交班那边的 */
  id: number
  /** ledger 记账里记的零散开销；cash 现金支出（交班页、或者"记一笔"选了现金支出记的，钱从钱箱出），副标题后面写"· 现金支出" */
  source: 'ledger' | 'cash'
  /** stock 进货、fresh 冰块水果、repair 维修、other 其他（叫法见 utils/ledger 的 LEDGER_NAMES） */
  key: string
  amount: number
  note?: string | null
  /** 记在哪个营业日（补记昨天的就是昨天），形如 2026-11-29。"今天记的"里不是今天的后面写"昨天" */
  date: string
  /** 几点记的，毫秒 */
  spentAt: number
  spentByName?: string | null
  /** 删掉了（不真删）：谁、几点删的 */
  removed: boolean
  removedByName?: string | null
  removedAt?: number | null
  /**
   * 我能不能删（后端照规矩算好的）。零散开销：店主都能删，记的人自己只能删今天动手记的，别人记的只有店主能删；
   * 现金支出照交班的规矩：进行中这一班的，记的人自己或店主；交了的班的，只有店主。删掉的是假
   */
  canDelete: boolean
}
export interface LedgerFixed {
  month: string
  /** 这个月自己填过没有。没填的话，四个数是最近一次填的那个月（fromMonth）的，照着改了再存 */
  filled: boolean
  /** 没填时带出的是哪个月的数，形如 2026-10（"带出了 10 月的数，对的话直接保存"）。填过了、或者以前都没填过是空 */
  fromMonth: string | null
  rent: number
  salary: number
  utility: number
  other: number
}
/** 某个月的账（带今天的支出和结余）。要能看账和提成 */
export const getLedgerSummary = (month?: string) => request<LedgerSummary>('GET', '/bar/ledger/summary', month ? { month } : {})
/** 某个月的每一笔开销（零散开销加现金支出，按营业日，删掉的也列），晚的在前。要能看账和提成 */
export const getLedgerEntries = (month?: string) => request<LedgerEntry[]>('GET', '/bar/ledger/entries', month ? { month } : {})
/**
 * 某个月填的固定开销（只有店主）。能查、能填的月份：开始用的那个月（还没收过钱的店是本月）到下个月；
 * 看的是本月时，面板顶上"11 月 | 12 月"两个胶囊，切到下个月就是提前填
 */
export const getLedgerFixed = (month: string) => request<LedgerFixed>('GET', '/bar/ledger/fixed', { month })
/** 填某个月的固定开销（只有店主）。早于开始用的那个月报"11月15日之前还没开始用，不用填" */
export const saveLedgerFixed = (data: { month: string; rent: number; salary: number; utility: number; other: number }) =>
  request<boolean>('POST', '/bar/ledger/fixed-save', data)
/**
 * 记一笔零散开销（钱不是从钱箱拿的）。category：1 进货 2 冰块水果 3 维修 4 其他（utils/ledger 的 SPEND_OPTIONS）；
 * date 是记在哪个营业日（补记昨天的传 bizDate(-1)），不传是今天；requestId：同一次记一笔用同一个编号，后端只记一次。
 * 钱从钱箱拿的（"记一笔"里选了"现金支出"）不走这里，走交班的 addShiftExpense（没开班报"现在没有进行中的班"）
 */
export const addLedgerExpense = (data: { amount: number; category: number; note?: string; date?: string; requestId?: string }) =>
  request<number>('POST', '/bar/ledger/expense-add', {
    ...data,
    note: data.note || undefined,
    date: data.date || undefined,
    requestId: data.requestId || undefined
  })
/**
 * 删一笔零散开销（不真删，划掉留着）。店主删任何一笔；记的人自己只能删今天动手记的；删过的报"这笔已经删过了"（LEDGER_EXPENSE_REMOVED）。
 * 列表里的一笔用 deleteLedgerEntry，它按 source 分
 */
export const deleteLedgerExpense = (id: number) => request<boolean>('POST', '/bar/ledger/expense-delete', { id })
/**
 * 删列表里的一笔（记账页、"今天记的"）：零散开销调记账的删除，现金支出调交班的删除（照交班的规矩，删完交班单的现金那一块跟着重算）。
 * 能不能删看 LedgerEntry.canDelete；删过的再删报"这笔已经删过了"（LEDGER_EXPENSE_REMOVED、SHIFT_EXPENSE_REMOVED）
 */
export const deleteLedgerEntry = (e: Pick<LedgerEntry, 'id' | 'source'>) => (e.source === 'cash' ? deleteShiftExpense(e.id) : deleteLedgerExpense(e.id))
/**
 * 我今天（今天的营业日）动手记的几笔：零散开销（补记成昨天的也在里面）加现金支出，删掉的也列，晚的在前。形状同 getLedgerEntries
 */
export const getLedgerMine = () => request<LedgerEntry[]>('GET', '/bar/ledger/expense-mine')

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
}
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
/** 把一张单上用的打折、满减取消掉。别人用的，要店主、他本人或者岗位能用这一条的人（不然报"小周用的优惠 · 需相应权限"） */
export const removePromo = (orderId: number) => request<boolean>('POST', '/bar/promo/remove', { orderId })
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

// ---------- 6.2 顶部实时任务（店员）、客人端（不登录，只认桌码） ----------

/** 顶部实时任务的一条：call 呼叫服务、wine 申请取存酒、qr_known 熟桌扫码加单、qr_empty 空台扫码开的桌、gift 跨桌赠酒要送 */
export interface LiveEvent {
  id: number
  kind: 'call' | 'wine' | 'qr_known' | 'qr_empty' | 'gift'
  tableNo: string
  orderId?: number | null
  /** wine：哪一瓶存酒 */
  refId?: number | null
  title: string
  sub?: string | null
  createdAt: number
}
export const getLiveList = () => request<LiveEvent[]>('GET', '/bar/live/list')
/** 认领（我来送、我来取）或者看过（查看）。回做没做成：同事先点了是假 */
export const handleLive = (id: number) => request<boolean>('POST', '/bar/live/handle', { id })

export interface GuestMenu {
  shopName: string
  tableNo: string
  staffName?: string | null
  categories: { id: number; name: string }[]
  products: { id: number; categoryId: number; name: string; enName?: string | null; price: number; flavor?: string | null; strength?: number | null; sweetness?: number | null; freshness?: number | null; specs?: SpecGroup[] | null; soldOut: boolean; featured?: boolean }[]
  lastProductId?: number | null
  /** 客人能不能自己下单付款（接上支付通道以前是假） */
  canOrder: boolean
}
export interface GuestBill {
  tableNo: string
  lines: { name: string; spec?: string | null; quantity: number; amount: number; gift: boolean; paid: boolean }[]
  unpaid: number
}
export interface GuestWine {
  id: number
  productName: string
  customerName: string
  remain: number
  locker?: string | null
  daysLeft?: number | null
  requested: boolean
}
const guest = { auth: false as const }
export const guestMenu = (t: string) => request<GuestMenu>('GET', '/bar/guest/menu', { t }, guest)
export const guestBill = (t: string) => request<GuestBill>('GET', '/bar/guest/bill', { t }, guest)
/** 客人自己点单（先付后出）。现在只有开着模拟到账的环境能点。回这一轮的酒名和付了多少（分） */
export const guestOrder = (t: string, items: PlaceItem[], requestId?: string) =>
  request<{ tableNo: string; names: string[]; amount: number }>('POST', '/bar/guest/order', { t, items, requestId: requestId || undefined }, guest)
/** 请邻桌喝一杯：能送的邻桌（别的在座的桌，只有桌号和人数） */
export const guestNeighbors = (t: string) => request<{ tableNo: string; guests: number }[]>('GET', '/bar/guest/neighbors', { t }, guest)
/** 请邻桌喝一杯（先付后出）。现在只有开着模拟到账的环境能点。price 单位：分 */
export const guestGift = (t: string, toTableNo: string, productId: number, anonymous: boolean, message: string, requestId?: string) =>
  request<{ targetNo: string; drinkName: string; price: number; fromLabel: string; message: string }>('POST', '/bar/guest/gift', { t, toTableNo, productId, anonymous, message, requestId: requestId || undefined }, guest)
/** 邻桌婉拒赠酒（店员在桌台详情里点）：钱原路退回送酒的人，这一行退掉。回退了多少分 */
export const declineGift = (itemId: number) => request<number>('POST', '/bar/live/gift-decline', { id: itemId })
export const guestCall = (t: string, text: string) => request<boolean>('POST', '/bar/guest/call', { t, text }, guest)
export const guestWines = (t: string) => request<GuestWine[]>('GET', '/bar/guest/wines', { t }, guest)
export const guestWinePickup = (t: string, wineId: number) => request<boolean>('POST', '/bar/guest/wine-pickup', { t, wineId }, guest)

// ---------- 6.2 预订锁台和定金 ----------

/** 一条还锁着的预订。金额单位：分 */
export interface Reservation {
  id: number
  tableId: number
  tableNo: string
  name: string
  guests: number
  /** 预计几点到，形如 23:30 */
  arriveTime: string
  /** 预订的是哪个营业日，2026-12-12 这样 */
  reserveDate?: string | null
  /** 是今晚的（桌台上锁着） */
  today?: boolean
  /** 过了那一天还没处理 */
  overdue?: boolean
  deposit: number
  /** 定金怎么收的：1 微信 2 支付宝 */
  method?: number | null
  staffId?: number | null
  staffName?: string | null
  minSpend: number
}
/** 还没处理的预订：今晚的（today）、以后的、过了期没处理的（overdue）都在。桌台上只锁今晚的 */
export const getReservations = () => request<Reservation[]>('GET', '/bar/reserve/list')
/** 接预订。reserveDate 不带就是今晚：今晚的要桌子空着、当场锁上；以后的到那一天才锁。定金只收微信（1）、支付宝（2），可以是 0；收定金时不算实收 */
export const createReservation = (b: { tableId: number; name: string; guests: number; arriveTime: string; reserveDate?: string; deposit: number; method?: number; staffId?: number; minSpend?: number; requestId?: string }) =>
  request<number>('POST', '/bar/reserve/create', b)
/** 客人到店：开台，定金记成这张单的一笔收款（结账时自动抵）。回开的那张单的编号 */
export const arriveReservation = (id: number) => request<number>('POST', '/bar/reserve/arrive', { id })
/** 取消预订、释台。forfeit 假：退定金（不动钱）；真：爽约没收，定金算进今天的实收 */
export const cancelReservation = (id: number, forfeit: boolean) => request<boolean>('POST', '/bar/reserve/cancel', { id, forfeit })
/** 带着定金的单结清：定金比消费多的，把多的那一截退回去再结清。回退了多少分 */
export const settleDeposit = (orderId: number, clearTable?: boolean) => request<number>('POST', '/bar/pay/settle-deposit', { orderId, clearTable: clearTable || undefined })

/** 已经付掉的一行酒（客人扫码自付、按品分账付掉的）原路退：钱从付它的那一笔里退回去，这一行退掉。回退了多少分。要退款权限和退单权限 */
export const refundPaidItem = (itemId: number, reason?: string) => request<number>('POST', '/bar/pay/refund-item', { itemId, reason: reason || undefined })

// ---------- 6.2 熟客小抄 ----------
/** 一位熟客的小抄：手机尾号、称呼、口味（快捷标签加手写的一句，用 · 连着） */
export interface CustomerNote { tail: string; name: string; pref: string }
/** 全部熟客小抄。店里人人能看 */
export const getCustomerNotes = () => request<CustomerNote[]>('GET', '/bar/customer/notes')
/** 记一条（同一个尾号有了就改；称呼不填就不动原来的）。带 orderId：这张单还没填熟客的，顺手把尾号和称呼填到单上 */
export const saveCustomerNote = (b: { tail: string; name?: string; pref: string; orderId?: number }) => request<boolean>('POST', '/bar/customer/note-save', b)

// ---------- 0.6.4 销售业绩排行（老板看板"完整排行"）----------
/** amount 是折后算进业绩的钱，salesAmount 是折前原价，cardPaid 只有扣卡消费那一条有；commission 在没有"看账和提成"权限时是空 */
export interface TeamRankItem { name: string; quantity: number; amount: number; salesAmount?: number; cardPaid?: number; commission: number | null; topup: boolean; tag: string }
export interface TeamRankBill {
  /** order 消费（可含本桌充卡）、topup 没有对应消费单的充卡、member_spend 扣卡消费（不计业绩） */
  kind: 'order' | 'topup' | 'member_spend'
  orderId: number | null; tableNo: string; at: number; payText: string; selfOrder: boolean
  amount: number; salesAmount: number; topupAmount: number; cardPaid: number; note: string
  /** 没有"看账和提成"权限的人，后端回空（不是 0） */
  commission: number | null
  items: TeamRankItem[]
}
export interface TeamRankStaff { userId: number; name: string; amount: number; salesAmount: number; orderCount: number; topupAmount: number; bookedTables: number; bills: TeamRankBill[] }
export interface TeamRank { totalAmount: number; totalSales: number; bookedTables: number; staff: TeamRankStaff[] }
/** 一段时间的销售业绩排行和每人每桌的明细。口径：酒水实收加会员卡充值本金算业绩，扣卡消费不算。要能看营业数。参数跟 getPulse 一样 */
export const getTeamRank = (range: 'today' | 'week' | 'month', opt: { date?: string; back?: number } = {}) => {
  const q: Record<string, string | number> = { range }
  if (opt.date) q.date = opt.date
  if (opt.back) q.back = opt.back
  return request<TeamRank>('GET', '/bar/work/team-rank', q)
}
