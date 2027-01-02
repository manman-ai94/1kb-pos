// 【接口 · 存酒】存酒取酒、存酒到期唤醒。
import { request } from '@/utils/request'
import { uploadPhoto } from '@/utils/upload'
import type { PhotoSaved } from '@/utils/upload'

// ---------- 0.6.0 存酒到期唤醒（老板看板） ----------
export interface WakeBottle { id: number; productName: string; locker?: string | null; remain: number; expireAt: any; daysLeft: number }
/** 一位客人一行。segment：d3 三天内、d7 七天内、expired 已过期、woke 已唤醒（3 天之内联系过） */
export interface WakeGuest { phone: string; name: string; segment: 'd3' | 'd7' | 'expired' | 'woke'; daysLeft: number; lastRemindAt?: number | null; wines: WakeBottle[] }
export const getWakeList = () => request<WakeGuest[]>('GET', '/bar/wine/wake-list')
/** 记一次联系：1 打电话 2 发短信（现在没开通，会报错）3 复制话术 */
export const wakeMark = (phone: string, channel: number) => request<boolean>('POST', '/bar/wine/wake-mark', { phone, channel })
/** 批量续期：days 只能 7、15、30、60，支持 requestId 幂等。只有店主 */
export const extendWineBatch = (ids: number[], days: number, requestId?: string) =>
  request<number>('POST', '/bar/wine/extend-batch', { ids, days, requestId: requestId || undefined })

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
export const WINE_STATUS_NAMES = ['在存', '已取完', '已作废', '待审核', '已驳回']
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
  /** 1.0.9 #14/#15 关联订单的营销员工 ID 与姓名 */
  marketingStaffId?: number | null
  marketingName?: string | null
  /** 1.0.9 #14 入库审核人姓名 */
  reviewerName?: string | null
  /**
   * 还剩多少，百分数：100 没开封；开过的是 10、20……90（大概剩几成）；0 是取完了。
   * 整改 E 之前存的老记录里可能是 75、67、33、25（几分之几），remainText 照样认
   */
  remain: number
  locker?: string | null
  /** 0.7.3 #9 酒卡号（存酒自动生成） */
  cardNo?: string | null
  /** 1.0.6 #7b 存酒单分组键 */
  orderKey?: string | null
  orderId?: number | null
  /** 0.7.3 #9 取酒号（6 位核验码，未验码按手机号查时后端不返回） */
  takeCode?: string | null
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
  canViewAll?: boolean
  needPhoneSearch?: boolean
  /** 还存着的酒，快到期的在前 */
  list: Wine[]
}

export interface WineManageQuery {
  storedFrom?: string
  storedTo?: string
  expireFrom?: string
  expireTo?: string
  phone?: string
  cardNo?: string
  tableNo?: string
  staffId?: number
  customerName?: string
  productName?: string
  bottleType?: 'all' | 'whole' | 'partial'
  status?: 'stored' | 'taken' | 'all'
}
export interface WineManageResp {
  readonly: boolean
  canViewAll: boolean
  needPhoneSearch: boolean
  list: Wine[]
}
export interface WineStockRow {
  productId?: number | null
  productName: string
  categoryId?: number | null
  categoryName?: string | null
  inStockCount: number
  wholeInStock: number
  partialInStock: number
  storedCount: number
  takenCount: number
  expiredCount: number
  netDelta: number
}
export interface WineStockStats {
  range: string
  startDate?: string | null
  endDate?: string | null
  bottleType: string
  totalStock: { total: number; whole: number; partial: number; expired: number }
  rangeSummary: { storedCount: number; takenCount: number; expiredCount: number; netDelta: number }
  items: WineStockRow[]
}
export interface WineStockDetailRow {
  logId: number
  wineId: number
  productName: string
  specText?: string | null
  customerName: string
  phoneTail: string
  customerPhone?: string | null
  cardNo?: string | null
  locker?: string | null
  tableNo?: string | null
  marketingStaffId?: number | null
  marketingName?: string | null
  remain: number
  operatedByName: string
  operatedAt: number
  bizDate?: string | null
  expireAt?: string | null
  status: number
}
export const getWineManage = (q: WineManageQuery = {}) => {
  const params: Record<string, any> = {}
  Object.keys(q).forEach((k) => {
    const v = (q as any)[k]
    if (v != null && String(v).trim() !== '') params[k] = String(v).trim()
  })
  return request<WineManageResp>('GET', '/bar/wine/manage', params)
}
export const getWineStockStats = (params: { range?: string; startDate?: string; endDate?: string; bottleType?: string } = {}) => {
  const p: Record<string, any> = {}
  if (params.range) p.range = params.range
  if (params.startDate) p.startDate = params.startDate
  if (params.endDate) p.endDate = params.endDate
  if (params.bottleType) p.bottleType = params.bottleType
  return request<WineStockStats>('GET', '/bar/wine/stock-stats', p)
}
export const getWineStockDetail = (params: {
  kind: 'store' | 'take'
  productName: string
  range?: string
  startDate?: string
  endDate?: string
  bottleType?: string
  phone?: string
  customerName?: string
  tableNo?: string
  staffId?: number
}) => {
  const p: Record<string, any> = { kind: params.kind, productName: params.productName }
  if (params.range) p.range = params.range
  if (params.startDate) p.startDate = params.startDate
  if (params.endDate) p.endDate = params.endDate
  if (params.bottleType) p.bottleType = params.bottleType
  if (params.phone && params.phone.trim()) p.phone = params.phone.trim()
  if (params.customerName && params.customerName.trim()) p.customerName = params.customerName.trim()
  if (params.tableNo && params.tableNo.trim()) p.tableNo = params.tableNo.trim()
  if (params.staffId != null) p.staffId = params.staffId
  return request<WineStockDetailRow[]>('GET', '/bar/wine/stock-detail', p)
}
/** 1.0.9 #13 原子批量整支取酒：整单取或勾选多瓶核验完整手机号一次取走 */
export const takeWineBatch = (ids: number[], customerPhone: string, requestId?: string) =>
  request<number>('POST', '/bar/wine/take-batch', { ids, customerPhone, requestId: requestId || undefined })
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
/** 0.8.0 #11 批量存酒：从酒水单多选商品一次入柜（默认整支） */
export const storeWineBatch = (b: {
  orderId?: number
  customerName?: string
  customerPhone: string
  items: { productId: number; productName?: string; specText?: string; fromOrder?: boolean; count: number; remain?: number }[]
  locker?: string
  days?: number
  requestId?: string
}) =>
  request<number[]>('POST', '/bar/wine/store-batch', {
    ...b,
    orderId: b.orderId || undefined,
    customerName: b.customerName || undefined,
    locker: b.locker || undefined,
    requestId: b.requestId || undefined,
  })
/** 1.0.1 PM-Bug#1 & v1.7.0 #5 取酒回存原柜：锁定原存酒记录清空在桌饮用态，传 orderId 防跨桌越权，绝不新建重复酒卡 */
export const returnWineToLocker = (b: { id: number; orderId?: number; remain?: number; locker?: string; requestId?: string }) =>
  request<number>('POST', '/bar/wine/return-locker', {
    id: b.id,
    orderId: b.orderId || undefined,
    remain: b.remain != null ? b.remain : undefined,
    locker: b.locker || undefined,
    requestId: b.requestId || undefined,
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
  /** v1.7.0 #5：本桌剩余可存份数（quantity − stored，后端精确计算） */
  left?: number
  /** v1.7.0 #5：存酒策略 0=不可存 1=仅整瓶/支 2=整瓶+余瓶 */
  storagePolicy?: number
  categoryId?: number | null
  categoryName?: string | null
  unitName?: string | null
  /** 单价（整数分） */
  price?: number | null
}
/** v1.7.0 #5：本桌当前取出在饮的存酒（支持原瓶回存） */
export interface WineInUseRow {
  wineId: number
  productId: number
  productName: string
  specText?: string | null
  picUrl?: string | null
  remain: number
  locker?: string | null
  customerName?: string | null
  phoneTail?: string | null
  storagePolicy?: number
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
  /** v1.7.0 #5：本桌已取出在饮的存酒（可原瓶回存） */
  inUseWines?: WineInUseRow[]
  /** v1.7.0 #5：当前员工是否具备「其他存酒」权限 */
  canStoreOther?: boolean
  /** v1.7.0 #5：本桌是否至少存在 1 项可存酒水（含本桌订单可存或本桌取酒回存） */
  hasStorable?: boolean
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
  /** 1.0.2 #5 存酒入库审核开关 */
  auditRequired?: boolean
}
/** 存酒的设置（新增存酒面板打开时取）。存酒关了报"还没开通" */
export const getWineSetting = () => request<WineSetting>('GET', '/bar/wine/setting')
/** 1.0.2 #5 切换存酒入库审核开关（店主或 canAdmin） */
export const saveWineAuditSetting = (auditRequired: boolean) =>
  request<boolean>('POST', '/bar/wine/audit-setting', { auditRequired })
/**
 * 传一张存酒照片，回 { id, url }：存酒、取酒、编辑时带 photoId: id。
 * url 是相对地址，挂到记录上以后才打得开（还没挂上的一律 404）：拍完的缩略图用本机那一张（filePath），不用它。
 * filePath 是本机的临时地址（utils/upload 的 choosePhoto 回的）；小程序、App 上先压一下，压不了（网页版没有压的接口）传原图。
 * 后端一张最多 4 MB，只收 JPG、PNG、WEBP；一个人一天里传了没存的最多 30 张（再传报"没存的照片太多了，明天再拍"）。存酒关了报"还没开通"
 */
export const uploadWinePhoto = (filePath: string): Promise<PhotoSaved> => uploadPhoto('/bar/wine/photo-upload', filePath)

// ---------- 0.7.3/0.7.4 #9 智能取酒（服务端脱敏手机号源解析 + 短信验证码，或酒卡号 + 取酒号） ----------
export interface TablePhoneOption {
  source: string
  label: string
  masked: string
  tail: string
}
export const getTablePhones = (orderId: number) =>
  request<TablePhoneOption[]>('GET', '/bar/wine/table-phones', { orderId })
export const sendWineSmsCode = (b: { phone?: string; orderId?: number; phoneSource?: string }) =>
  request<{ expiresIn: number; mockCode?: string | null }>('POST', '/bar/wine/sms-send', b)
export const smartFindWines = (params: { phone?: string; orderId?: number; phoneSource?: string; cardNo?: string; takeCode?: string }) =>
  request<Wine[]>('GET', '/bar/wine/smart-find', params)
export const smartTakeWine = (b: {
  wineId?: number
  wineIds?: number[]
  orderId?: number
  remainAfter?: number | null
  phone?: string
  phoneSource?: string
  smsCode?: string
  cardNo?: string
  takeCode?: string
  requestId?: string
}) => request<number>('POST', '/bar/wine/smart-take', b)
