// 登录状态：登录凭证存在手机本地，"我是谁、在哪家店"放在内存里。
// 还有"今天是哪个营业日"：记下最近从后端取到的那个，顶上显示的日期、往前翻日子都从这里算。
// 还有：这台设备上显示哪一版（view）；碰壁以后重取"我是谁"（markStale）；首次登录改密码要用的那个密码（pendingPassword）。
import { computed, reactive, ref } from 'vue'
import { device, isOwnDevice, setOwnDevice } from './device'
// #ifdef H5
import { API_BASE } from './config'
// #endif

let KEY = 'barpos-session'
// #ifdef H5
// 网页评审台直连体验服时与本机开发库分存登录凭证，防止旧标签页轮询本机 48080 报 401 把体验服登录态误踢掉
if (API_BASE === '/tiyan-api') KEY = 'barpos-session-tiyan'
// #endif

export interface Session {
  accessToken: string
  refreshToken: string
  tenantId: number
}

/** 我能做什么。界面按这个藏按钮；真正拦人的是后端 */
export interface Perms {
  owner: boolean
  /** 岗位名。店主是"店主"，平台进店是"平台"，没分岗位的是空 */
  positionName: string
  /** 岗位编号。店主、平台进店、没分岗位的是空 */
  positionId: number | null
  canVoid: boolean
  canGift: boolean
  /** 每班最多送多少，单位：分，按原价算，预设优惠送的不算。空是不限（店主也是空） */
  giftCap: number | null
  /** 0.9.0 #5 按职位勾选的可赠送商品ID列表（null=全店可赠） */
  giftProductIds?: number[] | null
  /** 整单优惠最低能到几折，百分数：100 是不能优惠，10 是不限 */
  discountFloor: number
  canRefund: boolean
  canShift: boolean
  /** 0.6.0 经手现金和挂账：手工收现金、签单、交班盲盘。只有岗位上明确关掉的人是假 */
  canCash: boolean
  /** 1.0.4 #3 (2A) 存酒免审直入柜：关闭后该岗位存酒须进「管理审批 → 存酒」审核 */
  canStoreWineDirect?: boolean
  /** 1.0.4 #3 (2A) 存酒入库审批：允许在管理审批中审核他人存酒入库 */
  canAuditWine?: boolean
  /** 1.0.6 #7d 查看全部存酒订单：关闭后仅可按手机号/后4位精确查询 */
  canViewAllWine?: boolean
  /** 看营业数：老板版工作台、出品、小结、业绩排行、每人卖了多少、以前的交班单。界面上看 view.sales */
  canSeeSales: boolean
  /** 看账和提成：记账、房租工资、全员的提成。界面上看 view.books */
  canSeeBooks: boolean
  /** 建优惠：在店铺后台建、改、停用、删预设优惠（不能超过自己的权限） */
  canPromo: boolean
  /** 后台管理：在店铺后台管酒单、桌台、员工和岗位 */
  canAdmin: boolean
  /** 平台进店：只能看 */
  readOnly: boolean
  /** 1.1.0 Batch 2：月度赠送上限、部门、可看部门范围与 6 大区精细权限（含 4 项金额隐私遮罩） */
  monthlyGiftCap?: number | null
  deptId?: number | null
  viewDeptIds?: number[] | null
  /** 1.3.0 Slice 2 (#14a/#14b)：商品分类数据范围 + 个人挂账签单开关与在途上限/已用（分） */
  viewCategoryIds?: number[] | null
  creditSignEnabled?: boolean
  creditSignCap?: number | null
  creditInFlight?: number
  extPerms?: {
    boardVisible?: boolean
    boardShowBizData?: boolean
    tableWineStore?: boolean
    tableWineStoreOther?: boolean
    tableWineTake?: boolean
    hideTableCardAmount?: boolean
    hideOrderAmount?: boolean
    hideTopupAmount?: boolean
    hideGiftAmount?: boolean
    workbenchModules?: string[] | null
    approveVoid?: boolean
    approveSwap?: boolean
    approveOverGift?: boolean
    approveWine?: boolean
    approveViewLogs?: boolean
    approveStock?: boolean
    approveRecycle?: boolean
    [k: string]: any
  } | null
}
/** 什么都不能做：还没取到"我是谁"，或者没分岗位 */
export const noPerms = (): Perms => ({
  owner: false,
  positionName: '',
  positionId: null,
  canVoid: false,
  canGift: false,
  giftCap: null,
  discountFloor: 100,
  canRefund: false,
  canShift: false,
  canCash: true,
  canStoreWineDirect: true,
  canAuditWine: false,
  canViewAllWine: true,
  canSeeSales: false,
  canSeeBooks: false,
  canPromo: false,
  canAdmin: false,
  readOnly: false
})

export const me = reactive({
  loaded: false,
  shopId: 0,
  shopName: '',
  shopCode: '',
  userId: 0,
  nickname: '',
  owner: false,
  platform: false,
  /** 平台进店：只能看。商家端不走平台进店，一般是假 */
  readOnly: false,
  /** 要先改密码：店主或管后台的人建的账号、给他重设过密码的，自己改过之前是真。登录完、回到主页时看它 */
  mustChangePassword: false,
  perms: noPerms(),
  /** 这家店开了哪些增值模块：wine 存酒取酒、perf 业绩和提成、output 出品数量统计……界面按这个决定显示哪些入口 */
  modules: [] as string[],
  /**
   * 开过、现在关着的增值模块（平台关掉了，以前开过；从没开过的不在这里）。
   * 存酒关了照样能查能取（存的是客人的东西）：导航里照样有"存酒"，页面只读、不能新存。别的模块关了就是没有，不看这个
   */
  modulesOff: [] as string[],
  /** 今天的营业日，形如 2026-11-29。"我是谁"回来时带的；本班、老板工作台回来时也跟着换成最新的。界面上要"今天"请用 bizToday() */
  bizDate: '',
  /**
   * 这台平板是我自己的（"我的"里那个开关）：平板上点开了才照权限给老板版，见 view。
   * 从这台设备记下的现读（按账号分开记，见 utils/device.ts），不用自己赋值；写 me.ownDevice = on 就是记下来或者去掉，马上换版
   */
  get ownDevice(): boolean {
    return isOwnDevice(this.shopId, this.userId)
  },
  set ownDevice(on: boolean) {
    setOwnDevice(this.shopId, this.userId, on)
  }
})

// ---------- 这台设备上显示哪一版 ----------
const ownOrPhone = computed(() => !device.pad || me.ownDevice)

/**
 * 这台设备上显示哪一版。界面上"老板版"的东西（老板工作台、记账、业绩、出品入口、今日订单顶上的合计、提成的数……）都看这里，不直接看 perms。
 * 手机上照权限给；平板（吧台公用）上一律先给店员版，"我的"里点开"这台是我自己的"才照权限给。店主也一样。
 * 只管界面上显示哪一版：后端照样按人给数，不认设备。退单、赠送、打折、退款、交班、反结账、看交班单这些看 perms，不看这里。
 */
const boardEntry = computed(() => {
  if (!ownOrPhone.value) return false
  if (me.owner) return true
  const ext = me.perms && me.perms.extPerms
  if (ext && typeof ext.boardVisible === 'boolean') return ext.boardVisible
  return me.perms.canSeeSales
})
const boardData = computed(() => {
  if (!ownOrPhone.value) return false
  if (me.owner) return true
  if (!me.perms.canSeeSales) return false
  const ext = me.perms && me.perms.extPerms
  return !ext || (ext.boardVisible !== false && ext.boardShowBizData !== false)
})

const REPORT_WB_IDS = [
  'rpt_biz', 'rpt_table', 'rpt_goods', 'rpt_sales', 'rpt_output',
  'rpt_mkt', 'rpt_staff', 'rpt_order', 'rpt_gift', 'rpt_daily', 'rpt_promo', 'rpt_discount',
  'credit_tabs', 'audit_log', 'closing_poster', 'member_txn', 'wb_leak_check',
]
const hasReportWb = computed(() => {
  const wb = me.perms && me.perms.extPerms && me.perms.extPerms.workbenchModules
  if (!Array.isArray(wb)) return false
  return wb.some((id) => REPORT_WB_IDS.includes(id))
})

export const view = reactive({
  /** 这台设备照这个人的权限给：手机，或者点开了"这台是我自己的"的平板 */
  ownOrPhone,
  /** 看营业数的那些：老板版工作台、业绩排行、出品、小结、今日订单顶上的合计 */
  sales: computed(() => ownOrPhone.value && me.perms.canSeeSales),
  /** v1.1.2 #18a 看板入口可见（严守公用平板 ownOrPhone 锁屏红线） */
  boardEntry,
  /** v1.1.2 #18a 看板经营数据可读（严守 ownOrPhone + canSeeSales + boardVisible + boardShowBizData） */
  boardData,
  /** 看账和提成的那些：记账、今日支出和结余、提成的数 */
  books: computed(() => ownOrPhone.value && me.perms.canSeeBooks),
  /** "我的"里有没有"这台是我自己的"那一行：平板上，而且这个人能看营业数、看账提成，或白名单获授报表模块（Carbon P1-5） */
  ownSwitch: computed(() => device.pad && (me.perms.canSeeSales || me.perms.canSeeBooks || hasReportWb.value))
})

// ---------- 营业日 ----------
// 一班算哪一天：开班那一刻往前推 6 小时的日期，交班前一直不变（过了半夜、过了早上 6 点都还是那一天）。
// "今天"：有进行中的班，就是这一班的营业日；没有，就是现在往前推 6 小时的日期。
// 这些都由后端算好回给前端（我是谁、老板工作台、本班都带 bizDate），前端只记下最近取到的那个。
// 只有两种情况前端自己按手机时间算：还没从后端取到过；问"本班"回来是空（确定现在没有进行中的班）。

/** 早上几点换天。跟后端 BarBizDayService.CUT_HOUR 一样 */
const CUT_HOUR = 6

const bizDay = reactive({
  /** 最近从后端取到的营业日，形如 2026-11-29 */
  date: '',
  /** 最近一次问"本班"回来是空：今天按手机时间往前推 6 小时算，过了早上 6 点自己换天 */
  noShift: false
})

const isDate = (s: unknown): s is string => typeof s === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(s)

/** 某个时刻往前推 6 小时的日期，形如 2026-11-29。不传就是现在 */
export function naturalBizDate(ms = Date.now()): string {
  const d = new Date(ms - CUT_HOUR * 3600 * 1000)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

/** 后端回了今天的营业日（我是谁、老板工作台）：记下来 */
export function noteBizDate(date: unknown) {
  if (!isDate(date)) return
  bizDay.date = date
  bizDay.noShift = false
  me.bizDate = date
}

/** 问了"本班"：有进行中的班，今天就是这一班的营业日；回来是空，保留后端最新推进/滞后的营业日（不拿手机时间倒盖） */
export function noteShift(shift: { bizDate?: string | null } | null | undefined) {
  if (shift && isDate(shift.bizDate)) return noteBizDate(shift.bizDate)
  if (!bizDay.date) {
    bizDay.noShift = true
    me.bizDate = naturalBizDate()
  }
}

/** 今天的营业日，形如 2026-11-29 */
export function bizToday(): string {
  return bizDay.noShift || !bizDay.date ? naturalBizDate() : bizDay.date
}

// ---------- 首次登录改密码 ----------
/** 刚登录时填的密码：只放在内存里，首次登录改密码那一页当"原密码"用（不用再填一遍）。改好、退出、换人登录都清掉 */
export const pendingPassword = ref('')
/** 通过短信/微信手机号真实核验登录且 mustChangePassword=true 时允许免填未知原密码首设新密 */
export const canSkipOldPwd = ref(false)

// ---------- 登录凭证 ----------
// 换一次人（新登录、退出、凭证失效被退回登录页）记一次数，凭证续期不算。
// 请求在路上时换了人，回来的东西是上一个人的：request.ts、api/bar.ts 的 loadMe 拿它比一下，不是同一个人就不用。
let generation = 0
/** 现在是第几个登录的人：换一次人加一，续期不变 */
export const sessionGen = () => generation

export function getSession(): Session | null {
  try {
    const s = uni.getStorageSync(KEY)
    return s && s.accessToken ? (s as Session) : null
  } catch {
    return null
  }
}

/** 新登录：存下凭证。"我是谁"清掉重取，不能沿用上一个人的（不然店员会看到老板的版面） */
export function setSession(s: Session) {
  uni.setStorageSync(KEY, s)
  resetMe()
}

/** 凭证续期：只换存着的两个凭证，"我是谁"不动（不然续上那一刻工作台整块变空） */
export function setTokens(accessToken: string, refreshToken: string) {
  const s = getSession()
  if (!s) return
  uni.setStorageSync(KEY, { ...s, accessToken, refreshToken })
}

/** 退出登录、凭证失效：清掉凭证和"我是谁"。"这台是我自己的"不清（那是这台设备的事） */
export function clearSession() {
  uni.removeStorageSync(KEY)
  resetMe()
}

function resetMe() {
  generation++
  cancelStale()
  // 不写 ownDevice：它跟着 shopId、userId 现读，这两个清成 0 它就是假；写它会把这台设备记下的去掉
  Object.assign(me, {
    loaded: false,
    shopId: 0,
    shopName: '',
    shopCode: '',
    userId: 0,
    nickname: '',
    owner: false,
    platform: false,
    readOnly: false,
    mustChangePassword: false,
    perms: noPerms(),
    modules: [],
    modulesOff: [],
    bizDate: ''
  })
  // 换一家店，营业日也不能沿用
  Object.assign(bizDay, { date: '', noShift: false })
  pendingPassword.value = ''
  canSkipOldPwd.value = false
}

// ---------- 碰壁以后重取"我是谁" ----------
// 店主刚关掉某人的权限、平台刚关掉某个模块时，界面上还留着按钮，点了才碰壁。
// request.ts 碰到业务错误就调 markStale()：过 300 毫秒重取一次"我是谁"，几个请求同时报也只取一次；
// 两次重取之间至少隔 5 秒，隔不够的挪到 5 秒后再取（不丢）。取回来界面跟着新的权限、开通情况自己变。
// 具体怎么取由 api/bar.ts 登记（setStaleLoader），免得 request.ts 和 api/bar.ts 互相引用。

const STALE_DELAY = 300
const STALE_GAP = 5000
let staleLoader: (() => Promise<unknown>) | null = null
let staleTimer: ReturnType<typeof setTimeout> | undefined
let lastStaleAt = 0

/** 登记怎么重取"我是谁"（api/bar.ts 登记 loadMe） */
export function setStaleLoader(fn: () => Promise<unknown>) {
  staleLoader = fn
}

/** "我是谁"可能过时了（权限、开通情况变了）：过一会儿重取一次 */
export function markStale() {
  if (staleTimer || !staleLoader || !getSession()) return
  const wait = Math.max(STALE_DELAY, lastStaleAt + STALE_GAP - Date.now())
  staleTimer = setTimeout(() => {
    staleTimer = undefined
    if (!staleLoader || !getSession()) return
    lastStaleAt = Date.now()
    staleLoader().catch(() => {})
  }, wait)
}

function cancelStale() {
  if (staleTimer) clearTimeout(staleTimer)
  staleTimer = undefined
}

/**
 * 某个模块刚被关掉（接口报"还没开通"，即 MODULE_OFF）：先从本地的开通名单里拿掉，入口当场消失；再去重取"我是谁"。
 * 原来开着的，同时挪进"开过、现在关着"（modulesOff），跟重取回来的一样：存酒这种关了还能查能取的，导航里的"存酒"不会闪没了又回来
 */
export function dropModule(key: string) {
  if (me.modules.includes(key)) {
    me.modules = me.modules.filter((k) => k !== key)
    if (!me.modulesOff.includes(key)) me.modulesOff = [...me.modulesOff, key]
  }
  markStale()
}
