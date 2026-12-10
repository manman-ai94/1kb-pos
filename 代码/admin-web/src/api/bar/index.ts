// 酒吧收银自己的接口：酒单（分类、商品）、团购项目、桌台（区域、桌台）、当前店铺、门店设置（含存酒的默认存放天数）、员工、提成、优惠
// 金额一律是"分"的整数，界面上显示成元由页面自己换算。可空的数回 null。
import request from '@/config/axios'
import { setToken } from '@/utils/auth'
import type { TokenType } from '@/api/login/types'

/**
 * 我能做什么（岗位上的十样，2026-11-30 整改 B 从六样改成十样，"看全店的数"拆成"看营业数"和"看账和提成"）。
 * 店主十样全开、不限；平台进店时也是全开，但 readOnly（只能看）；没分岗位的什么都不能做。
 * 界面按这个藏按钮，真正拦人的是后端。
 */
export interface Perms {
  /** 店主。平台进店时这里也是真（只给店主看的平台也看得到），但 Me.owner 是假 */
  owner: boolean
  /** 岗位名。店主是"店主"，平台进店是"平台"，没分岗位的是空 */
  positionName: string
  /** 岗位编号。店主、平台、没分岗位的是空 */
  positionId: number | null
  canVoid: boolean
  canGift: boolean
  /** 每班最多送多少，单位：分。空是不限 */
  giftCap: number | null
  /** 整单优惠最低能到几折，百分数：100 是不能优惠，90 是最多优惠到 9 折，10 是不限 */
  discountFloor: number
  canRefund: boolean
  canShift: boolean
  /** 看营业数：老板版工作台、出品、小结、业绩排行、每人卖了多少、以前的交班单 */
  canSeeSales: boolean
  /** 看账和提成：记账、房租工资、全员的提成 */
  canSeeBooks: boolean
  /** 建优惠：建、改、停用、删预设优惠，不能超过自己的权限 */
  canPromo: boolean
  /** 后台管理：酒单、桌台、员工和岗位，只能给别人开不超过自己的权限 */
  canAdmin: boolean
  /** 平台进店：只能看，不能改 */
  readOnly: boolean
}

export interface Me {
  shopId: number
  shopName: string
  userId: number
  nickname: string
  /** 是不是店主。平台进店时是假（看 readOnly） */
  owner: boolean
  /** 是不是平台管理员 */
  platform?: boolean
  /** 平台进店：哪一页都能进，只能看，不能改 */
  readOnly?: boolean
  /** 要先改密码（店主或店长给他建账号、重设密码之后）。改完才能用店铺后台 */
  mustChangePassword?: boolean
  /** 我能做什么（岗位权限） */
  perms?: Perms
  /** 这家店开通了哪些增值模块：wine 存酒、perf 业绩和提成、promo 预设优惠…… */
  modules?: string[]
  /** 今天的营业日，形如 2026-11-29 */
  bizDate?: string
}

/** 登录（/bar/auth/login）回的。登录页用 fetch 直接调，出错要显示在登录页上，不弹模板的提示框 */
export interface LoginResp {
  userId: number
  accessToken: string
  refreshToken: string
  expiresTime: number
  /** 登录到了哪家店 */
  tenantId: number
  /** 平台管理员进平台的页面，其他人进店铺后台 */
  platform: boolean
  /** 要先改密码：登录页当场换成"设置新密码" */
  mustChangePassword?: boolean
}
export interface Category {
  id: number
  name: string
  sort: number
  productCount: number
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
  id?: number
  categoryId: number
  name: string
  enName?: string
  picUrl?: string
  /** 售价，单位：分 */
  price: number
  costPrice?: number
  specs?: SpecGroup[]
  flavor?: string
  tone?: number
  strength?: number
  sweetness?: number
  freshness?: number
  isNew?: boolean
  /** 0 在售 1 沽清 2 下架 */
  status: number
  sort?: number
}
export interface Area {
  id: number
  name: string
  sort: number
  tableCount: number
}
export interface Table {
  id?: number
  areaId: number
  no: string
  seats: number
  /** 0 启用 1 停用 */
  status: number
  qrToken?: string
  sort?: number
}

export const getMe = (): Promise<Me> => request.get({ url: '/bar/shop/me' })

/**
 * 改密码回的：改好以后这个账号以前的登录都作废了，这台换用这一份新凭证。
 * 原来只有被要求先改密码的人才作废、才回；2026-12-01（小事 2）起自己想改的也一样。回的是空，就接着用原来的
 */
export interface PasswordResp {
  accessToken: string | null
  refreshToken: string | null
  expiresTime: number | null
}

/**
 * 自己改密码，人人能用（店主也能）。原密码不能空，对不对由后端核对；新密码 6 到 16 位、不能跟原来一样。
 * 出错不弹模板的提示框，由页面自己显示（用 errorText 取要显示的字）：原密码不对、新旧一样都是后端那句话。
 * 改好以后，后端把这个账号以前的登录都作废（别的手机、电脑上的都掉线），回一份新凭证，这里换上接着用
 * （不换的话下一个请求就被当成没登录），正在改的这台不掉。被要求先改密码的（临时密码别人也知道）一直是这样；
 * 自己想改的 2026-12-01（小事 2）起也这样。后端回的凭证是空就不换
 */
export const changePassword = async (oldPassword: string, newPassword: string): Promise<PasswordResp | null> => {
  const r: PasswordResp | null = await request.post({ url: '/bar/auth/password', data: { oldPassword, newPassword }, silent: true })
  if (r?.accessToken && r.refreshToken) setToken({ accessToken: r.accessToken, refreshToken: r.refreshToken } as TokenType)
  return r
}

/** 不弹框的请求（silent）出错时要显示的字：业务错误就是后端回的那句话 */
export const errorText = (e: unknown, fallback = '操作失败') => {
  if (e instanceof Error && e.message) return e.message
  return typeof e === 'string' && e ? e : fallback
}

// ---------- 门店设置（核心，不属于任何增值模块；只有店主能改） ----------
export interface ShopSetting {
  /** 固定备用金，单位：分。自动开班直接用它；手动开班时备用金框里先填好它 */
  floatAmount: number
}
export const getShopSetting = (): Promise<ShopSetting> => request.get({ url: '/bar/shop/setting' })
// 存：出错不弹框（模板的提示框会盖住右上角的"保存"），门店设置页把后端那句话写在那张卡片里（用 errorText 取）
export const saveShopSetting = (data: ShopSetting) => request.post({ url: '/bar/shop/setting-save', data, silent: true })

// ---------- 存酒的设置（增值模块 wine，整改 E）：开通着存酒才能看、才能改；只有店主能改，平台进店只能看 ----------
// 存酒模块关掉以后（以前开过），已存的酒照样能查能取，但新存、设默认天数都不行，所以门店设置里没有这张卡片
export interface WineSetting {
  /** 新增存酒时默认存几天：只能是 30、60、90、180（半年）。没设过是 90 */
  defaultDays: number
}
export const getWineSetting = (): Promise<WineSetting> => request.get({ url: '/bar/wine/setting' })
// 存：出错不弹框，门店设置页把后端那句话写在存酒那张卡片里（还没开通存酒、天数不在那四档、没有权限……）
export const saveWineSetting = (data: WineSetting): Promise<boolean> =>
  request.post({ url: '/bar/wine/setting-save', data, silent: true })

export const getCategoryList = (): Promise<Category[]> => request.get({ url: '/bar/category/list' })
export const createCategory = (data: { name: string; sort?: number }) => request.post({ url: '/bar/category/create', data })
export const deleteCategory = (id: number) => request.delete({ url: '/bar/category/delete?id=' + id })

export const getProductPage = (params: Record<string, any>): Promise<{ list: Product[]; total: number }> =>
  request.get({ url: '/bar/product/page', params })
/**
 * 整个酒单（含沽清、下架的，不含删掉的），一页一页取完（整改 D：原来只取第一页，超过 200 款的店后面的选不到）。
 * 酒单页（2026-12-01 小事 4 起）、提成页"添加酒款"、优惠页选酒款和送哪款酒用。
 * 一页最多 200 款（底座 PageParam 的上限，/bar/product/page 多要报错）；这一页不满、或者取够了总数就停。
 * 中途有人加了、删了酒，前后两页可能错开一款：按编号去重，最多取 100 页
 */
export const getAllProducts = async (): Promise<Product[]> => {
  const size = 200
  const seen = new Set<number>()
  const all: Product[] = []
  for (let pageNo = 1; pageNo <= 100; pageNo++) {
    const page = await getProductPage({ pageNo, pageSize: size })
    for (const p of page.list) {
      if (p.id == null || seen.has(p.id)) continue
      seen.add(p.id)
      all.push(p)
    }
    if (page.list.length < size || pageNo * size >= page.total) break
  }
  return all
}
// 新增、编辑、删除在面板里做：出错不弹提示，酒单页把后端那句话写在面板的红字里（用 errorText 取，收尾时改）。
// 列表上的沽清开关没有面板，出错由请求工具弹店铺后台自己的提示条（views/shop/toast.ts）
export const createProduct = (data: Product) => request.post({ url: '/bar/product/create', data, silent: true })
export const updateProduct = (data: Product) => request.put({ url: '/bar/product/update', data, silent: true })
export const updateProductStatus = (id: number, status: number) => request.put({ url: '/bar/product/update-status', data: { id, status } })
export const deleteProduct = (id: number) => request.delete({ url: '/bar/product/delete?id=' + id, silent: true })

// ---------- 团购项目（整改 C，免费核心，不属于任何增值模块） ----------
// 两种：套餐（平台上卖的"双人特调 99 元"，到店换几杯酒）和代金券（"58 代 100"：客人花 58 买、到店抵 100）。
// 每一条只属于一个平台；类型建好以后不能改。停用了点单页、结账面板里都选不到；删除是标记删除，旧单上照样显示名字。
// 谁都能看列表（点单页、结账页要用）；建、改、停用、删要店主或岗位开了"后台管理"，平台进店只能看。
/** 平台的名字，下标就是平台编号：1 美团（含大众点评） 2 抖音 */
export const GROUPON_PLATFORM = ['', '美团', '抖音']
/** 类型的名字，下标就是类型编号：1 套餐 2 代金券 */
export const GROUPON_TYPE = ['', '套餐', '代金券']
/** 固定的那一组指定的一个规格：哪一组（比如"规格"）、选哪个（比如"整瓶"） */
export interface GrouponSpecPick {
  group: string
  option: string
}
/** 套餐里的一组：几杯、哪几款酒。productIds 只有一款就是固定的，几款就是任选（点的时候店员挑够 qty 杯） */
export interface GrouponLine {
  qty: number
  productIds: number[]
  /** 保存时的酒名，跟 productIds 一一对应。只在返回时有 */
  names?: string[]
  /** 只有固定的那一组能填；空就是默认规格（每组第一个不加价的选项，没有不加价的就第一个） */
  specs?: GrouponSpecPick[]
}
export interface Groupon {
  id?: number
  /** 1 美团 2 抖音 */
  platform: number
  /** 1 套餐 2 代金券。建好以后不能改 */
  type: number
  /** 1 到 16 个字，同一个平台里不重名 */
  name: string
  /** 套餐：团购价；代金券：售价（客人买券花的钱）。单位：分 */
  price: number
  /** 代金券的券面（一张能抵多少），单位：分。套餐是空 */
  face?: number | null
  /** 套餐里有什么，一行一组。代金券是空 */
  contents?: GrouponLine[] | null
  enabled?: boolean
  /** 排序，小的在前 */
  sort?: number
  /** 内容摘要（"金汤力 · 莫吉托 · 盐烤坚果"）或"58 代 100"。只在返回时有 */
  text?: string
  /** 套餐的原价，按酒单现在的价算：固定的加起来，任选的取最低到最高。单位：分。只在返回时有，代金券是空 */
  listMin?: number | null
  listMax?: number | null
}
/** 新建、改团购项目时发的。改的时候 type 要跟原来一样（不一样后端报错） */
export type GrouponSave = Pick<Groupon, 'platform' | 'type' | 'name' | 'price' | 'face' | 'enabled' | 'sort'> & {
  contents?: { qty: number; productIds: number[]; specs?: GrouponSpecPick[] }[]
}
/** 全部团购项目（不含删掉的），按平台、排序、编号排。silent：取不到时不弹框（提成页用） */
export const getGrouponList = (silent = false): Promise<Groupon[]> => request.get({ url: '/bar/groupon/list', silent })
// 建、改、删：出错不弹框，编辑面板把后端那句话写在面板里（同平台重名、券面比售价低、酒没有这个规格……）
export const createGroupon = (data: GrouponSave): Promise<number> => request.post({ url: '/bar/groupon/create', data, silent: true })
export const updateGroupon = (data: GrouponSave & { id: number }) => request.put({ url: '/bar/groupon/update', data, silent: true })
export const updateGrouponEnabled = (id: number, enabled: boolean) => request.put({ url: '/bar/groupon/update-enabled', data: { id, enabled } })
export const deleteGroupon = (id: number) => request.delete({ url: '/bar/groupon/delete?id=' + id, silent: true })

export const getAreaList = (): Promise<Area[]> => request.get({ url: '/bar/area/list' })
export const createArea = (data: { name: string; sort?: number }) => request.post({ url: '/bar/area/create', data })

export const getTableList = (): Promise<Table[]> => request.get({ url: '/bar/table/list' })
// 新增、批量新增、编辑、删除在面板里做：出错不弹提示，桌台页把后端那句话写在面板的红字里（收尾时改）。
// 启用停用、加区域没有面板，出错由请求工具弹店铺后台自己的提示条
export const createTable = (data: Table) => request.post({ url: '/bar/table/create', data, silent: true })
export const createTableBatch = (data: { areaId: number; prefix: string; start: number; count: number; seats: number }) =>
  request.post({ url: '/bar/table/batch-create', data, silent: true })
export const updateTable = (data: Table) => request.put({ url: '/bar/table/update', data, silent: true })
export const updateTableStatus = (id: number, status: number) => request.put({ url: '/bar/table/update-status', data: { id, status } })
export const deleteTable = (id: number) => request.delete({ url: '/bar/table/delete?id=' + id, silent: true })

// ---------- 员工和岗位（店主，或者岗位开了"后台管理"的人） ----------
/**
 * 岗位和它的权限（十样）。
 * 管后台的人只能给别人开不超过自己的：比自己大的岗位、自己所在的岗位，editable 是假；平台进店时 editable、assignable 都是假。
 */
export interface Position {
  id?: number
  name: string
  canVoid: boolean
  canGift: boolean
  /** 每班赠送限不限额。假是不限 */
  giftLimited: boolean
  /** 每班最多送多少，单位：分。按原价算，每人各算各的。不限时是空 */
  giftCap: number | null
  /** 整单优惠最低能到几折，百分数：100 是不能优惠，90 是最多优惠到 9 折，10 是不限 */
  discountFloor: number
  canRefund: boolean
  canShift: boolean
  /** 看营业数 */
  canSeeSales: boolean
  /** 看账和提成 */
  canSeeBooks: boolean
  /** 建优惠 */
  canPromo: boolean
  /** 后台管理 */
  canAdmin: boolean
  /** 这个岗位上有几个人。只在返回时有 */
  staffCount?: number
  /** 看的人能不能改这个岗位（开关、改名、删）。只在返回时有 */
  editable?: boolean
  /** 看的人能不能把人分进这个岗位（添加员工、换岗位）。只在返回时有 */
  assignable?: boolean
}
/**
 * 新建、改岗位时发的：接口是整条覆盖，所有字段都要带，少一个后端报错、什么都不改。
 * 不限额发 giftLimited: false（giftCap 发 null，后端存空）；限额发 giftLimited: true 和 giftCap（分）。
 */
export type PositionSave = Omit<Position, 'staffCount' | 'editable' | 'assignable'>
export interface Staff {
  userId: number
  username: string
  nickname: string
  mobile?: string
  /** 0 在职 1 已停用 */
  status: number
  /** 最近一次登录，毫秒 */
  loginDate?: number
  owner: boolean
  positionId?: number
  positionName: string
  /** 本月业绩，单位：分。没开通业绩和提成、或者看的人没有"看营业数"时是空 */
  monthAmount: number | null
  /** 看的人能不能改他（名字、手机号、岗位、重设密码、停用启用）：不能改店主、自己、岗位比自己大的人。平台进店时是假 */
  editable: boolean
}
export const getPositionList = (): Promise<Position[]> => request.get({ url: '/bar/staff/position-list' })
// 岗位的加、改、删：出错不弹提示，员工页把后端那句话写在岗位表底下的红字里（收尾时改）
export const createPosition = (data: PositionSave) => request.post({ url: '/bar/staff/position-create', data, silent: true })
export const updatePosition = (data: PositionSave & { id: number }) => request.post({ url: '/bar/staff/position-update', data, silent: true })
export const deletePosition = (id: number) => request.post({ url: '/bar/staff/position-delete', data: { id }, silent: true })
export const getStaffList = (): Promise<Staff[]> => request.get({ url: '/bar/staff/list' })
// 加人、改人、停用启用：出错不弹框，员工页把后端那句话写在面板里（在职账号已满、账号名或手机号被占用、岗位比你大……）
export const createStaff = (data: { nickname: string; username: string; password: string; mobile: string; positionId: number }) =>
  request.post({ url: '/bar/staff/create', data, silent: true })
export const updateStaff = (data: { userId: number; nickname: string; mobile: string; positionId?: number; password?: string }) =>
  request.post({ url: '/bar/staff/update', data, silent: true })
export const updateStaffStatus = (userId: number, status: number) =>
  request.post({ url: '/bar/staff/status', data: { userId, status }, silent: true })

// ---------- 业绩和提成（增值模块 perf） ----------
/** 一款指定酒款：每卖一份提多少 */
export interface PerfRuleProduct {
  productId: number
  name: string
  picUrl?: string
  /** 现在的售价，单位：分。酒单上已经删掉的是 null */
  price: number | null
  /** 酒单上已经删掉了（名字是保存规则时抄下的）。保存规则时后端自动去掉，回在 dropped 里（整改 D） */
  removed: boolean
  /** 每卖一份提多少，单位：分 */
  amount: number
  /** 本月卖了几份（含店主卖的）。没有"看营业数"的是空 */
  monthQuantity: number | null
  /** 本月这款酒提了多少（不含店主：店主不计提成，整改 D）。没有"看账和提成"的是空 */
  monthCommission: number | null
}
/**
 * 一个单设了提成的团购套餐：每卖一份提多少（整改 C）。在这里的套餐按份给，不按比例算；没在这里的套餐，它分到的业绩按全店比例算。
 * 本月卖了几份只给能看营业数的人、提了多少只给能看账和提成的人，别人是空
 */
export interface PerfRuleGroupon {
  grouponId: number
  name: string
  /** 1 美团 2 抖音 */
  platform: number
  /** 现在的团购价，单位：分。套餐已经删掉的是 null */
  price: number | null
  /** 套餐已经删了：保存规则时后端自动去掉 */
  removed: boolean
  /** 每卖一份提多少，单位：分。0 就是这个套餐不算提成 */
  amount: number
  monthQuantity: number | null
  monthCommission: number | null
}
export interface PerfRule {
  /** 全店统一比例，万分之几：500 就是 5% */
  rateBp: number
  /** 这一版从什么时候起生效，毫秒。从没设过是空 */
  effectiveFrom?: number | null
  /** 这一版从哪个营业日起，形如 2026-11-30：班没交、过了早上 6 点改的也算开班那天（整改 D）。从没设过是空 */
  effectiveDate?: string | null
  products: PerfRuleProduct[]
  /** 团购套餐每份提多少（整改 C）。从没设过是 [] */
  groupons: PerfRuleGroupon[]
  /**
   * 能不能选"本月已结的单也算"（整改 D）：这家店从没存过规则、本月（营业日）已经有结清的单，而且看的人是店主。
   * 选了，这一版从本月营业日 1 号起最早开的那一班算起
   */
  canBackdate: boolean
  /** 现在这一版是第一次设规则时选了"本月已结的单也算"的（从生效那个月的 1 号算起） */
  backdated: boolean
}
/** 保存提成规则回的（整改 D） */
export interface PerfRuleSaved {
  /** 酒单上已经删掉、保存时自动去掉的酒款名字（只去掉上一版里就有的）。没有就是 [] */
  dropped: string[]
}
/**
 * 一个人的一行。金额单位都是分。
 * 单数、指定酒款份数是净数（结清的减掉反结账冲掉的）；钱分开给：结清的、退款扣回的、反结账冲回的。
 * 提成表（/month）列这个月有数的人，加上现在在职、那个月月底以前建的账号（没卖的全是 0，整改 D）。
 */
export interface PerfLine {
  userId: number
  /** 名字。客人自己扫码点的那一行叫"客人自助"（整改 D，原来叫"扫码点单"） */
  name: string
  /** 客人自助那一行：不算任何人的业绩，也没有提成 */
  selfOrder: boolean
  /** 店主那一行（整改 D）：业绩、份数照算，提成几栏都是 0，页面写"不计提成"。合计那一行是空 */
  owner?: boolean | null
  orderCount: number
  /** 结清的业绩 */
  grossAmount: number
  /** 退款扣回的业绩 */
  refundAmount: number
  /** 业绩 = 结清的 − 退款扣回的 − 反结账冲回的 */
  amount: number
  rateCommission: number
  fixedCommission: number
  fixedQuantity: number
  /** 团购套餐的提成：规则里单设了每份多少的套餐（整改 C） */
  setCommission: number
  /** 团购套餐份数：只数单设了每份多少的套餐（整改 C） */
  setQuantity: number
  /** 退款扣回的提成 */
  clawback: number
  /** 反结账冲掉了几次 */
  reopenCount: number
  /** 反结账冲回的业绩（正数，从业绩里减掉） */
  reopenAmount: number
  /** 反结账冲回的提成（正数，从提成里减掉） */
  reopenCommission: number
  /** 提成 = 按比例的 + 指定酒款的 + 团购套餐的 − 退款扣回的 − 反结账冲回的 */
  commission: number
}
/** 扣回明细的一行：一笔退款或者一次反结账，在一个人头上扣了多少 */
export interface PerfDeduction {
  /** refund 退款扣回；reopen 反结账冲回 */
  kind: 'refund' | 'reopen'
  /** 退款或者反结账的时间，毫秒 */
  refundedAt: number
  tableNo: string
  userId: number
  name: string
  amount: number
  commission: number
  reason?: string
}
export interface PerfMonth {
  /** 比如 2026-11 */
  month: string
  current: boolean
  /** 从哪个营业日算到哪个营业日（两头都含），比如 2026-11-01、2026-11-30。本月只算到今天 */
  fromDate: string
  toDate: string
  total: PerfLine
  list: PerfLine[]
  deductions: PerfDeduction[]
}
export const getPerfRule = (): Promise<PerfRule> => request.get({ url: '/bar/perf/rule' })
/**
 * 保存提成规则（只有店主）。比例只收 0 到 5000、50 的倍数（0–50%，一次半个点）。
 * products：酒单上已经删掉的那几行照样带上，后端自动去掉（只去掉上一版里就有的），名字回在 dropped 里；新加的、本店查不到的照旧报错。
 * groupons 是团购套餐每份提多少，删掉的、别家店的套餐后端自动去掉。
 * fromMonthStart：第一次设规则时选了"本月已结的单也算"（只在 canBackdate 时传；存过规则以后再传，后端报错）
 * 出错不弹提示，提成页把后端那句话写在规则卡片的红字里（收尾时改）
 */
export const savePerfRule = (data: {
  rateBp: number
  products: { productId: number; amount: number }[]
  groupons: { grouponId: number; amount: number }[]
  fromMonthStart?: boolean
}): Promise<PerfRuleSaved> => request.post({ url: '/bar/perf/rule-save', data, silent: true })
export const getPerfMonth = (month?: string): Promise<PerfMonth> => request.get({ url: '/bar/perf/month', params: month ? { month } : {} })
export const exportPerfMonth = (month: string): Promise<Blob> => request.download({ url: '/bar/perf/month-export', params: { month } })

// ---------- 预设优惠（增值模块 promo：店主，或者岗位开了"建优惠"的人） ----------
/** 优惠适用范围里的一项（整改 D）：一个分类，或者某一款酒 */
export interface PromoScopeItem {
  /** 1 分类 2 某一款酒 */
  kind: number
  id: number
  /** 保存时的名字：酒单上删掉了也认得出 */
  name: string
}
export interface Promo {
  id?: number
  name: string
  /** 1 打折 2 满减 3 送一杯指定的酒 */
  type: number
  /** 打几折，百分数：80 是 8 折 */
  rate?: number | null
  /**
   * 打折、满减只对哪几个分类的酒算（整改 D：满减也能限）。跟 productIds 都空就是整单；送酒不用。
   * 返回时含酒单上已经删掉的：编辑面板划线显示，保存时后端自动去掉（只去掉原来就有的；全删光了存不进）
   */
  categoryIds?: number[]
  /** 打折、满减只对哪几款酒算（整改 D），能跟分类一起选。返回时同样含酒单上已经删掉的 */
  productIds?: number[]
  /** 满多少、减多少，单位：分。减的要比满的少 */
  threshold?: number | null
  reduce?: number | null
  giftProductId?: number | null
  /** 送的酒，保存时的名字（酒单上删掉了照样有） */
  giftProductName?: string | null
  /** 星期几能用：1 是周一，7 是周日。空的就是每天 */
  days?: number[]
  startTime?: string | null
  endTime?: string | null
  /** 启用着。新增时不传就是启用；传 false 是先建好、先不用（整改 D） */
  enabled?: boolean
  /**
   * 哪些岗位能用（岗位编号）。新建时不传 = 当时所有的岗位；改的时候不传 = 不变；[] = 仅店主。
   * 以后新加的岗位不会自动加进来。店主都能用，没分岗位的人都不能用
   */
  positionIds?: number[]
  ruleText?: string
  timeText?: string
  /** 适用，给人看的："招牌、金汤力"；不限范围的打折写"整单"，不限范围的满减、送酒是空 */
  scopeText?: string
  /** 范围里酒单上已经删掉的，给人看的："小食已删除"。没有删掉的是空。只在返回时有（整改 D） */
  removedText?: string | null
  /** 范围的每一项和保存时的名字（整改 D）。后端回了才有，编辑面板拿它写删掉的那几项叫什么 */
  scope?: PromoScopeItem[] | null
  /** 适用岗位："全部岗位"、"仅店主"，或者"店长、调酒师"。只在返回时有 */
  positionText?: string
  /** 看的人能不能改、停用、删这一条：建优惠的人动不了超过自己权限的；平台进店时是假。只在返回时有 */
  editable?: boolean
  /**
   * 本月用了几次、让了多少（分）。只给店主和能看营业数的人，别人是空。
   * 结清加一次、反结账减一次，让了 0 元的不算；送了又退的，次数不减、让的钱冲掉（整改 D）。
   * 上个月用的这个月反结账、退掉，这个月的数会是负的
   */
  monthCount?: number | null
  monthAmount?: number | null
}
/** 优惠里"适用岗位"的选项：本店的岗位，按排序 */
export interface PositionOption {
  id: number
  name: string
}
export const getPromoList = (): Promise<Promo[]> => request.get({ url: '/bar/promo/list' })
export const getPromoPositionOptions = (): Promise<PositionOption[]> => request.get({ url: '/bar/promo/position-options' })
// 建、改、删：出错不弹框，编辑面板把后端那句话写在面板里（选的分类和酒款都已删除、要送的酒已删除、重名、超出你的权限……）
/** 新增一条，回新的编号 */
export const createPromo = (data: Promo): Promise<number> => request.post({ url: '/bar/promo/create', data, silent: true })
export const updatePromo = (data: Promo) => request.post({ url: '/bar/promo/update', data, silent: true })
export const enablePromo = (id: number, enabled: boolean) => request.post({ url: '/bar/promo/enable', data: { id, enabled } })
export const deletePromo = (id: number) => request.post({ url: '/bar/promo/delete', data: { id }, silent: true })
