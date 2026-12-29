<!--
  交班页。四种样子：
  1. 未开班：备用金先填好门店设置里的固定备用金（可以改，不填就用固定的），人人能点开班。
  2. 有班、没有交班权限：一张小卡片写几点谁开的班；下面是现金支出，只看得到自己记的几笔，能记一笔、删自己记的。看不到钱。
  3. 有班、有交班权限（交班单的样子，后端现算的）：实收和四种收款方式；订单、未结、打折、减免、抹零、赠送、退单、退款（有反结账多一格）；
     逐张列没结的单；退单、赠送、退款、反结账、存取酒这些明细点开才展开；每个人的业绩和优惠；现金盘点；交班点两下。
     "未结"数的是单不是桌：反结账中、已经清了台的旧单跟桌上的新单可以是同一个桌号，写"5 桌"会比真有的桌多。
  4. 看一张交了的交班单（从交班记录点进来，或者刚交完）：只看。这一班结的单后来被反结账的，最上面一行红字。
     店主看时实点现金、备用金能改，现金支出能补记、能删，改过的每一样下面一行小字留痕。
  一键清台（小事 1，2026-12-01 用户定；打烊时用）：有已结清没清台的桌时，标题下面一张小卡片"待清台 3 桌"，下面小字是桌号，
    右边一个细线按钮"一键清台"。人人能点（跟清台一样），有没有班都在（清台不开班），刚交完班看交班单时也在；
    从交班记录点进来看以前的班时没有。要点两下：第一下按钮变"确认清台 3 桌"（淡红），3 秒不点自己恢复。
    第二下只清看到的这几张（带上单号，这几秒里别处刚结清的桌不跟着清）。清完卡片就没了。
    （12-09 取消"待出品"以前，有没出品的，等第二下时小字换成红的"其中 2 轮待出品"；现在下单就算出品，不再提。）
    这一屏的主按钮仍只有开班或交班一个；一键清台是细线按钮，不另占主按钮。
  有交班权限或者能看营业数的人，最下面一直有交班记录（有班时也有），一次 20 班，"更多"往前翻。
    "能看营业数"在平板上要点开"这台是我自己的"才算（吧台公用的平板默认店员版，见 utils/session.ts 的 view）；交班权限不看设备。
  钱都是后端算好的，页面只做一件加减：营业中填的实点现金跟应有现金差多少（交班后以后端存下来的为准）。
  营业中改备用金只有店主；现金支出人人能记，只能删自己记的（店主都能删），删了不真删，划线写谁几点删的。
  交班、改备用金都带上这一班的编号：页面停在旧班上（别的手机刚交了班）时后端报"这一班已经交了"，页面跟着刷新。
  删一笔、交班都是点两下；改备用金、实点现金用一个从底部滑出的小面板（平板上在屏幕中间）。
  团购券那一块（整改 C，后端算好的，以前交的班没有就不显示）：
    收款方式"团购券"下面缩进几行小字，按平台列张数和金额（"美团 2 张 ¥198"），手填的单列（"手填 · 美团"，以前记的写"平台未记"），
      是本班收的减本班退的（结清后在本班退了以前收的券，那一行可以是负的）；本班有退券的再一行"其中退券 1 张"。
      这几行拿去跟美团经营宝、抖音来客当天的验券记录比。
    格子里有团购优惠（代金券抵掉的比售价多的那部分，按结清的班算）时多一格"团购优惠"。
    明细里多一项"团购券"：同一次记的几张一行，后来退了一部分的写"×2（退 1）"，全退了的划掉。
    每个人那一行多一样"团购券 3 张"，有手填的写"（手填 1）"：看谁收得特别多。
  预设优惠、出品后退那几样（整改 D，后端算好的，以前交的班没有就不显示）：
    格子里用过预设优惠时多一格"优惠"（让了多少，小字"N 次"；打折满减加上按优惠送的酒）；"退单"格的份数下面再一行"出品后 1 份"；
      "赠送"只算手动送的、扣掉送了又退的（那杯算退单），送在上一班、退在这一班的，这一班记"−1 份"。
    明细里多一项"优惠"：每条"熟客 9 折 · 2 次"，右边让了多少。
    退单、赠送明细每行带小标签（api/bar.ts 的 adjustTags()）：出品后退（红）、赠送 / 含赠 1、记为未出品 · 小周、按优惠送的写"优惠"；
      按优惠送的、退掉这种送的那杯，原因后面接优惠名。
    每个人那一行：打折、减免、抹零之外，多"优惠 ¥X"（预设优惠让的，记在点"用"的人头上）、"出品后退 ¥X"（记在动手退的人头上）。
-->
<script setup lang="ts">
import { computed, ref } from 'vue'
import type { Ref } from 'vue'
import { onHide, onLoad, onShow, onUnload } from '@dcloudio/uni-app'
import * as Api from '@/api/bar'
import type { AdjustRow, AdjustTag, GrouponLog, Order, PromoUseLine, RefundLog, ReopenLog, Shift, ShiftChange } from '@/api/bar'
import type { ApiError } from '@/utils/request'
import { device, measure } from '@/utils/device'
import { getSession, me, naturalBizDate, view } from '@/utils/session'
import { clock, dayClock, dayText, METHOD_NAMES, minusSign, money, yuan } from '@/utils/format'
import { platformName } from '@/utils/groupon'
import { ridKeeper } from '@/utils/rid'

const viewId = ref(0) // 大于 0 表示在看一张已经交了的交班单
const entryId = ref(0) // 从交班记录点进来看的那一班（地址上带的）。刚交完班跳到交班单的不算：那时还有一键清台
const shift = ref<Shift | null>(null)
const history = ref<Shift[]>([])
const historyMore = ref(false) // 交班记录还能不能往前翻
const loaded = ref(false)
const wide = computed(() => device.wide) // 平板横屏
const top = computed(() => device.top) // 给手机顶上的状态栏留的高度
const busy = ref(false)
const moreBusy = ref(false)
const error = ref('') // 开班、交班、取数出的错
const lastCode = ref(0) // 最近一次出错的错误码
const floatText = ref('') // 开班时填的备用金
const countedText = ref('') // 交班时填的实点现金
const confirming = ref(false) // 交班点了第一下

const METHODS = [
  { key: 'wechat', name: '微信', tone: 'green' },
  { key: 'alipay', name: '支付宝', tone: 'blue' },
  { key: 'cash', name: '现金', tone: 'amber' },
  { key: 'groupon', name: '团购券', tone: 'violet' }
] as const
/** 现金支出的类别，跟记账的零散开销同一套编号 */
const CATEGORIES = [
  { value: 1, name: '进货' },
  { value: 2, name: '冰块水果' },
  { value: 3, name: '维修' },
  { value: 4, name: '其他' }
]
const catName = (v: number) => CATEGORIES.find((c) => c.value === v)?.name || '现金支出'

// 输入框里的"元"换成"分"，填得不对是 NaN
const toFen = (text: string) => {
  const t = text.trim()
  return /^\d{1,7}(\.\d{1,2})?$/.test(t) ? Math.round(parseFloat(t) * 100) : NaN
}
const plain = (fen: number) => yuan(fen).replace(/,/g, '')
// ¥ 小一号单独画的金额，负数的负号放在 ¥ 前面（−¥13.60）：模板里写 {{ minusSign(x) }}<text class="money-sign">¥</text>{{ abs(x) }}
const abs = (fen: number) => yuan(Math.abs(fen))
// 几单、几份这类数，负数也用"−"（反结账冲掉别的班结的单，这一班的单数会是负的）
const count = (n: number) => minusSign(n) + Math.abs(n)
const diffWord = (fen: number) => (fen === 0 ? '一致' : fen > 0 ? `多 ¥${yuan(fen)}` : `少 ¥${yuan(-fen)}`)

// 一班算哪天：后端给的营业日；老数据没有，按开班那一刻往前推 6 小时
const shiftDay = (s: Shift) => dayText(s.bizDate || naturalBizDate(s.openedAt))
// 18:00 开班 · 小周；自动开的：20:03 自动开班 · 阿杰开台
const openedText = (s: Shift) =>
  s.autoOpened ? `${clock(s.openedAt)} 自动开班 · ${s.openedByName || ''}${s.autoAction || ''}` : `${clock(s.openedAt)} 开班 · ${s.openedByName || ''}`

// ---------- 取数 ----------
// 交班记录：有交班权限，或者这台设备上能看营业数（平板上要点开"这台是我自己的"）
const canHistory = computed(() => !viewId.value && (me.perms.canShift || view.sales))

// 门店设置里的固定备用金：开班时先填好
const loadSetting = async () => {
  try {
    const s = await Api.getShopSetting()
    if (!floatText.value.trim()) floatText.value = plain(s?.floatAmount || 0)
  } catch {
    // 取不到就空着，开班时不填后端照样用固定备用金
  }
}
// 交班记录：reset 从最新的一页取起；不然接着往前翻一页
const loadHistory = async (reset: boolean) => {
  if (!canHistory.value) {
    history.value = []
    historyMore.value = false
    return
  }
  const last = history.value[history.value.length - 1]
  const page = await Api.getShiftList(reset || !last ? undefined : last.id)
  history.value = reset ? page : history.value.concat(page)
  historyMore.value = page.length >= 20
}
const reload = async (withHistory = false) => {
  // 一键清台要的桌（不会报错），跟这一班一起取
  const settledJob = loadSettled()
  if (viewId.value) {
    shift.value = await Api.getShift(viewId.value)
  } else {
    shift.value = await Api.getShiftCurrent()
    if (!shift.value) await loadSetting()
  }
  if (withHistory) await loadHistory(true)
  await settledJob
  loaded.value = true
}
const load = async () => {
  if (!me.loaded) await Api.loadMe()
  await reload(true)
}

onLoad((query) => {
  viewId.value = Number(query?.id || 0)
  entryId.value = viewId.value
})
onShow(() => {
  if (!getSession()) return uni.reLaunch({ url: '/pages/login/index' })
  measure()
  confirming.value = false
  error.value = ''
  disarmClear()
  clearError.value = ''
  load().catch((e) => (error.value = (e as ApiError).message))
})

// ---------- 一键清台（小事 1） ----------
// 已结清还没清台的桌（占着桌的已结清单，一张桌只有一张）。从交班记录点进来看以前的班时不取、不显示。取不到留着上一次的
const settledOrders = ref<Order[]>([])
// 要点两下：第一下变"确认清台 3 桌"，3 秒不点自己恢复
const clearArmed = ref(false)
const clearError = ref('')
let clearTimer: ReturnType<typeof setTimeout> | undefined
async function loadSettled() {
  if (entryId.value) {
    settledOrders.value = []
    return
  }
  try {
    const list = await Api.getOpenOrders()
    settledOrders.value = list.filter((o) => o.onTable && o.status === 1)
  } catch {
    // 留着上一次的
  }
}
const clearCount = computed(() => settledOrders.value.length)
// 小字：桌号，多了写"等"
const clearSub = computed(() => {
  const nos = Array.from(new Set(settledOrders.value.map((o) => o.tableNo)))
  return nos.length > 4 ? nos.slice(0, 4).join('、') + ' 等' : nos.join('、')
})
function disarmClear() {
  clearArmed.value = false
  if (clearTimer) clearTimeout(clearTimer)
  clearTimer = undefined
}
const clearAll = async () => {
  if (busy.value || !clearCount.value) return
  if (!clearArmed.value) {
    disarmClear()
    clearError.value = ''
    clearArmed.value = true
    clearTimer = setTimeout(() => (clearArmed.value = false), 3000)
    return
  }
  // 只清确认时看到的这几张（"确认清台 3 桌"就是这 3 桌）：这几秒里别处刚结清的桌不跟着清
  const ids = settledOrders.value.map((o) => o.id)
  disarmClear()
  busy.value = true
  clearError.value = ''
  try {
    await Api.clearAllTables(ids)
  } catch (e) {
    clearError.value = (e as ApiError).message
  } finally {
    busy.value = false
  }
  // 清成了卡片就没了；没清成（或者别人刚清了几张）照最新的重画
  await loadSettled()
}

// ---------- 这一班 ----------
const r = computed(() => shift.value?.report || null)
const live = computed(() => !viewId.value && !!shift.value && shift.value.status === 0) // 正在进行的这一班
const closed = computed(() => !!shift.value && shift.value.status === 1)
const overdue = computed(() => live.value && !!shift.value!.overdue)
// 老交班单（整改之前交的）：打折、减免、抹零没分开记，只显示合计的"优惠"
const old = computed(() => !!r.value && Api.isOldReport(r.value))
const canClose = computed(() => live.value && !!r.value && me.perms.canShift)
// 店主：营业中能改备用金；交了的班能改实点现金、备用金，补记、删现金支出
const canEditFloat = computed(() => live.value && !!(shift.value!.canEditFloat ?? me.owner))
const canAmend = computed(() => closed.value && !!(shift.value!.canAmend ?? me.owner))
const canAddExpense = computed(() => live.value || canAmend.value)

const subtitle = computed(() => {
  const s = shift.value
  if (!s) return ''
  // 没有交班权限的人下面有一张卡片写着几点谁开的班，这里只写哪天
  if (!r.value && !viewId.value) return shiftDay(s)
  const end = s.closedAt ? ` · ${clock(s.closedAt)} 交班 · ${s.closedByName || ''}` : ''
  return `${shiftDay(s)} · ${openedText(s)}${end}`
})

// 交了的班，这一班结的单后来被反结账了：最上面一行红字
const laterReopens = computed(() =>
  viewId.value ? (shift.value?.laterReopens || []).map((x) => `${x.tableNo} ${dayClock(x.operatedAt)} ${x.operatorName || ''} 反结账`) : []
)

interface Cell {
  key: string
  lab: string
  /** 数字，不带符号 */
  num: string
  /** 负数的负号（−），放在 ¥ 前面。这一班反结账冲掉别的班结的单，打折、减免、抹零、单数会是负的 */
  minus: string
  money: boolean
  sub: string
  /** 小字下面再几行更小的说明（"出品后 1 份""其中整单作废 2 单"），一行一样，不折行 */
  extras?: string[]
}
const moneyCell = (key: string, lab: string, fen: number, sub: string, extras: string[] = []): Cell => ({
  key,
  lab,
  num: abs(fen),
  minus: minusSign(fen),
  money: true,
  sub,
  extras: extras.filter(Boolean)
})
// 格子：订单、未结、打折、减免、抹零、（预设）优惠、赠送、退单、退款，有反结账时多一格
const cells = computed<Cell[]>(() => {
  const x = r.value
  if (!x) return []
  const list: Cell[] = [
    { key: 'order', lab: '订单', num: String(Math.abs(x.orderCount)), minus: minusSign(x.orderCount), money: false, sub: '单' },
    moneyCell('unpaid', '未结', x.unpaidAmount, `${x.unpaidCount} 单`)
  ]
  if (old.value) {
    list.push(moneyCell('discount', '优惠', x.discountAmount, `${count(x.discountCount)} 单`))
  } else {
    list.push(
      moneyCell('rate', '打折', x.rateAmount, `${count(x.rateCount)} 单`),
      moneyCell('reduce', '减免', x.reduceAmount, `${count(x.reduceCount)} 单`),
      moneyCell('wipe', '抹零', x.wipeAmount, `${count(x.wipeCount)} 单`)
    )
    // 1.4.0 Slice 5：门店代金券独立单列（有才多这一格，与减免不混算）
    const vchAmt = x.voucherAmount || 0
    const vchCnt = x.voucherCount || 0
    if (vchAmt || vchCnt) list.push(moneyCell('voucher', '代金券', vchAmt, `${count(vchCnt)} 单`))
    // 预设优惠（整改 D）：用了几次、一共让了多少（打折满减加上按优惠送的酒；反结账冲掉的是负的）。用过才多这一格
    const promoAmt = x.promoAmount || 0
    const promoCnt = x.promoCount || 0
    if (promoAmt || promoCnt) list.push(moneyCell('promo', '优惠', promoAmt, `${count(promoCnt)} 次`))
  }
  // 团购优惠：本班结清的单里代金券抵掉的比售价多的那部分（反结账冲掉的是负的）。有才多这一格
  const gpOff = x.grouponOffAmount || 0
  const gpOffCount = x.grouponOffCount || 0
  if (gpOff || gpOffCount) list.push(moneyCell('grouponOff', '团购优惠', gpOff, `${count(gpOffCount)} 单`))
  // 退单下面再一行"出品后 1 份"（出品后退已经算在退单里，单列出来）。
  // 跟份数写成一行"3 份 · 出品后 1 份"在手机上一格放不下，会从"1"和"份"中间折开，所以另起一行
  const made = x.voidMadeCount || 0
  list.push(
    // 赠送只算手动送的、扣掉送了又退的；送在上一班、退在这一班的，这一班是负的（−1 份）
    moneyCell('gift', '赠送', x.giftAmount, `${count(x.giftCount)} 份`),
    // 整单作废：点过酒、全退掉又撤了台的。钱已经算在退单里，只数单数
    moneyCell('void', '退单', x.voidAmount, `${count(x.voidCount)} 份`, [
      made ? `出品后 ${count(made)} 份` : '',
      x.cancelCount ? `其中整单作废 ${x.cancelCount} 单` : ''
    ]),
    moneyCell('refund', '退款', x.refundAmount, `${x.refundCount} 笔`)
  )
  if (x.reopenCount) list.push({ key: 'reopen', lab: '反结账', num: String(x.reopenCount), minus: '', money: false, sub: '次' })
  return list
})

// 收款方式"团购券"下面的几行：按平台的张数和金额（手填的单列：手填 · 美团；以前记的没有平台：平台未记）。
// 是本班收的减本班退的净数，可以是负的（美团 −1 张 −¥99）；加起来就是上面"团购券"那个数
const gpRows = computed(() =>
  (r.value?.grouponRows || []).map((g, i) => ({
    key: 'gp' + i,
    text: `${g.manual ? '手填 · ' : ''}${platformName(g.platform)} ${count(g.count)} 张`,
    amt: money(g.amount)
  }))
)
// 其中退券几张（本班退的，毛数）
const gpRefundCount = computed(() => r.value?.grouponRefundCount || 0)

// 没结的单，逐张列。反结账中的就算不差钱也列上
const unpaidRows = computed(() =>
  (r.value?.unpaid || []).map((u) => ({
    orderId: u.orderId,
    tableNo: u.tableNo,
    sub: `${clock(u.openedAt)} 开台`,
    reopened: u.reopened,
    amt: u.remaining > 0 ? `还差 ¥${yuan(u.remaining)}` : u.remaining < 0 ? `多收 ¥${yuan(-u.remaining)}` : '',
    over: u.remaining < 0
  }))
)
// 没结的有几单（老交班单没有逐张的列表，用它存下来的数）
const unpaidCount = computed(() => (r.value ? r.value.unpaid?.length || r.value.unpaidCount : 0))

// ---------- 明细（点开才展开） ----------
interface Row {
  key: string
  main: string
  sub: string
  amt?: string
  /** 小标签，跟在小字后面（退单赠送的：出品后退、赠送、含赠 1、记为未出品 · 小周、优惠）。没有是空列表 */
  tags: AdjustTag[]
  /** 整行划掉（全退掉了的团购券） */
  struck?: boolean
  /** 模块那一块（存取酒）的一行：main 拆成几段，日子那几段不断行（见 keepDates）。别的行是空，照 main 画 */
  segs?: { t: string; keep: boolean }[]
}
interface Fold {
  key: string
  title: string
  count: number
  /** 模块那一块的几个格子，写成一行：存 3 瓶 · 取 2 次 */
  head?: string
  rows: Row[]
}
// 原因后面接优惠名（按优惠送的、退掉这种送的那杯）。原因里已经有优惠名的（按优惠送的写的是"优惠：生日赠饮"）不再接
const reasonText = (a: AdjustRow) => {
  const reason = a.reason || ''
  return a.promoName && !reason.includes(a.promoName) ? [reason, a.promoName].filter(Boolean).join(' · ') : reason
}
// 一次退单、赠送一行（拆开的几条已经合回来了）。小标签照 adjustTags()：出品后退（红）、退掉的是送的（赠送 / 含赠 1）、
// 反结账里记为未出品的人、按预设优惠送的（优惠）
const adjustRow = (a: AdjustRow): Row => ({
  key: 'a' + a.id,
  main: [a.tableNo, `${a.productName} × ${a.quantity}`, reasonText(a)].filter(Boolean).join(' · '),
  sub: `${a.operatorName || ''} ${clock(a.operatedAt)}`.trim(),
  amt: money(a.amount),
  tags: Api.adjustTags(a)
})
const refundRow = (f: RefundLog): Row => ({
  key: 'f' + f.id,
  main: [f.tableNo, METHOD_NAMES[f.method], f.reason].filter(Boolean).join(' · '),
  sub: `${f.refundedByName || ''} ${clock(f.refundedAt)} · ${f.afterSettle ? '结清后' : '结清前'}`.trim(),
  amt: money(f.amount),
  tags: []
})
// 一次反结账：改前应收 → 改后应收（还没重新结清就写"未结"）
const reopenRow = (o: ReopenLog, i: number): Row => ({
  key: 'o' + i,
  main: o.tableNo,
  sub: `${o.operatorName || ''} ${clock(o.operatedAt)}`.trim(),
  amt: `${money(o.beforeAmount)} → ${o.afterAmount == null ? '未结' : money(o.afterAmount)}`,
  tags: []
})
// 一条预设优惠：熟客 9 折 · 2 次，右边让了多少（反结账冲掉以前结的单，这一班可以是负的）
const promoRow = (p: PromoUseLine): Row => ({
  key: 'm' + p.promoId,
  main: `${p.name} · ${count(p.count)} 次`,
  sub: '',
  amt: money(p.amount),
  tags: []
})
// 本班收的一次团购券（同一次记的几张一行）：A3 · 双人特调 ×2 · 美团，下面小字"小周 21:05 · …567812"，右边是收入。
// 代金券小字里多一样"抵 ¥100"。后来退了一部分的写"×2（退 1）"，全退了的整行划掉
const grouponRow = (g: GrouponLog): Row => {
  const all = g.refundedCount >= g.count
  const qty = g.count > 1 ? ` ×${g.count}` : ''
  const back = g.refundedCount > 0 && !all ? `（退 ${g.refundedCount}）` : ''
  return {
    key: 'g' + g.batchId,
    main: [g.tableNo, `${g.name || '手填'}${qty}${back}`, platformName(g.platform)].filter(Boolean).join(' · '),
    sub: [
      `${g.receivedByName || ''} ${g.receivedAt ? clock(g.receivedAt) : ''}`.trim(),
      g.type === Api.GROUPON_VOUCHER && g.offset ? `抵 ¥${yuan(g.offset)}` : '',
      (g.codeTails || []).join(' ')
    ]
      .filter(Boolean)
      .join(' · '),
    amt: money(g.amount),
    tags: [],
    struck: all
  }
}
// 模块那一块的字是后端拼好的一句话，里面可能有日子（"延到 12-30""撤销 11-29 20:02 阿杰的取酒"，以前交的班里还有"延到 2026-12-30"）。
// 手机上一行放不下时，浏览器会在连字符后面断开，把日子拆成"2026-12-"和"30"两行。
// 拆成几段：日子那几段不断行（sf-nobr），放不下就整个日子换到下一行；别的字照常换行
const DATE_RE = /(\d{4}-\d{2}-\d{2}|\d{2}-\d{2}(?: \d{2}:\d{2})?)/
const keepDates = (text: string) =>
  text
    .split(DATE_RE)
    .map((t, i) => ({ t, keep: i % 2 === 1 }))
    .filter((s) => s.t)
const folds = computed<Fold[]>(() => {
  const x = r.value
  if (!x) return []
  // 一次退单退到了送出去的那几份时，后端拆成了几条记录：合回一次一行，标题上的数就是退了几次、送了几次
  const adjusts = Api.mergeAdjusts(x.adjusts || [])
  const voids = adjusts.filter((a) => a.type === Api.ADJUST_VOID)
  const gifts = adjusts.filter((a) => a.type === Api.ADJUST_GIFT)
  const list: Fold[] = []
  if (voids.length) list.push({ key: 'void', title: '退单', count: voids.length, rows: voids.map(adjustRow) })
  if (gifts.length) list.push({ key: 'gift', title: '赠送', count: gifts.length, rows: gifts.map(adjustRow) })
  // 预设优惠：每一条用了几次、让了多少（让得多的在前，后端排好的）
  if (x.promos?.length) list.push({ key: 'promo', title: '优惠', count: x.promos.length, rows: x.promos.map(promoRow) })
  if (x.refunds?.length) list.push({ key: 'refund', title: '退款', count: x.refunds.length, rows: x.refunds.map(refundRow) })
  if (x.reopens?.length) list.push({ key: 'reopen', title: '反结账', count: x.reopens.length, rows: x.reopens.map(reopenRow) })
  // 本班收的团购券：同一次记的几张一行，标题上的数是几次
  if (x.groupons?.length) list.push({ key: 'groupon', title: '团购券', count: x.groupons.length, rows: x.groupons.map(grouponRow) })
  // 模块加的块（存取酒），照通用格式画。跟退单、赠送一样，有逐条记录才列（以前存下来的交班单里可能有"存 0 瓶 · 取 0 次"的空块）。
  // 只看交班单里有没有这一块，不看这家店现在开没开存酒（整改 E）：存酒关了以后这一班存取过酒照样列，翻以前的班也看得到
  ;(x.parts || []).forEach((p, i) => {
    if (!p.rows?.length) return
    list.push({
      key: `part-${p.module}-${i}`,
      title: p.title,
      count: p.rows?.length || 0,
      head: (p.cells || []).map((c) => `${c.label} ${c.value}`).join(' · '),
      rows: (p.rows || []).map((w, j) => ({
        key: 'p' + j,
        main: w.text,
        segs: keepDates(w.text || ''),
        sub: `${w.who || ''} ${clock(w.at)}`.trim(),
        tags: []
      }))
    })
  })
  return list
})
const opened = ref<string[]>([])
const isOpen = (key: string) => opened.value.includes(key)
const toggle = (key: string) => (opened.value = isOpen(key) ? opened.value.filter((k) => k !== key) : [...opened.value, key])

// ---------- 每个人 ----------
const staffRows = computed(() => r.value?.staff || [])
const opRows = computed(() =>
  (r.value?.operators || [])
    .map((o) => {
      // 打折、减免、抹零在这一班被反结账冲掉的，是负数：打折 −¥13.60。
      // 每一样单独一小段、段内不换行（sf-op-item）：一行放不下时整样换到下一行，不会把"退款"和"¥1.60"拆在两行
      // 以前交的班没有的几样（整改 D 的优惠、出品后退）读出来是空，跟 0 一样不写
      const item = (name: string, fen: number | null | undefined) => (fen ? `${name} ${money(fen)}` : '')
      // 优惠：预设优惠让的（打折满减加上他按优惠送出去的酒），记在点"用"的人头上
      const offs = old.value
        ? [item('优惠', o.discountAmount)]
        : [item('打折', o.rateOff), item('减免', o.reduceOff), item('抹零', o.wipeOff), item('优惠', o.promoAmount)]
      // 本班这个人收了几张团购券（毛数，退了的也算），有手填的写"（手填 1）"
      const coupons = o.couponCount ? `团购券 ${o.couponCount} 张${o.couponManualCount ? `（手填 ${o.couponManualCount}）` : ''}` : ''
      // 出品后退已经算在退单里，跟在退单后面单列
      const parts = offs
        .concat([item('赠送', o.giftAmount), item('退单', o.voidAmount), item('出品后退', o.voidMadeAmount), item('退款', o.refundAmount), coupons])
        .filter(Boolean)
      // 分隔的点跟在前一样后面，换行时留在行尾
      const items = parts.map((t, i) => (i < parts.length - 1 ? t + ' ·' : t))
      return { userId: o.userId, name: o.name, items }
    })
    .filter((o) => o.items.length)
)

// ---------- 现金盘点 ----------
// 备用金、实点现金的改动记录。营业中改的写几点，交班后改的写哪天几点
const changes = computed<ShiftChange[]>(() => {
  const a = shift.value?.changes
  return a && a.length ? a : r.value?.changes || []
})
const changeText = (c: ShiftChange) => {
  const span = `${money(c.fromAmount)} → ${money(c.toAmount)}`
  if (c.stage === Api.STAGE_OPEN) return `开班 · ${c.changedByName || ''} ${span}`
  return `${c.stage === Api.STAGE_CLOSED ? dayClock(c.changedAt) : clock(c.changedAt)} ${c.changedByName || ''} ${span}`
}
const floatChanges = computed(() => changes.value.filter((c) => c.field === Api.FIELD_FLOAT).map(changeText))
const countedChanges = computed(() => changes.value.filter((c) => c.field === Api.FIELD_CASH_COUNTED).map(changeText))

// 交了的班：交班以后才发生的（补记、删）写哪天几点
const afterClose = (ms?: number | null) => !!ms && closed.value && !!shift.value!.closedAt && ms > shift.value!.closedAt!
const when = (ms: number) => (afterClose(ms) ? dayClock(ms) : clock(ms))
// 现金支出：冰块水果 · 买冰块，下面小字"小周 21:30"；删掉的划线，写谁几点删的
const expRows = computed(() =>
  (shift.value?.expenses || []).map((e) => ({
    id: e.id,
    main: catName(e.category) + (e.note ? ' · ' + e.note : ''),
    sub: [
      `${e.spentByName || ''} ${when(e.spentAt)}`.trim(),
      afterClose(e.spentAt) ? '交班后补记' : '',
      e.removedAt ? `${e.removedByName || ''} ${when(e.removedAt)} 删`.trim() : ''
    ]
      .filter(Boolean)
      .join(' · '),
    amount: e.amount,
    removed: !!e.removedAt,
    // 营业中：自己记的（店主是全部）能删；交了的班只有店主能删
    canDel: !e.removedAt && (live.value ? !!e.canDelete : canAmend.value)
  }))
)
// 实点现金跟应有现金差多少。交了的班用后端存下来的
const diff = computed(() => {
  if (!r.value) return null
  if (!live.value) return shift.value!.cashDiff ?? null
  const fen = toFen(countedText.value)
  return Number.isNaN(fen) ? null : fen - r.value.cashExpected
})
const closeLabel = computed(() => (!confirming.value ? '交班' : unpaidCount.value ? `${unpaidCount.value} 单未结 · 确认交班` : '确认交班'))

// ---------- 做事 ----------
// 做一件事，做完重新取这一班。出错写进 err（不传就是页面上的 error）
const act = async (fn: () => Promise<unknown>, opts: { err?: Ref<string>; history?: boolean; reloadOnError?: boolean } = {}) => {
  if (busy.value) return false
  const err = opts.err || error
  busy.value = true
  err.value = ''
  lastCode.value = 0
  try {
    await fn()
    await reload(!!opts.history)
    return true
  } catch (e) {
    const x = e as ApiError
    err.value = x.message
    lastCode.value = x.code
    // 页面停在旧班上（别的手机刚交了班、又开了新班），或者已经有人开了班：刷新一下。
    // 刷新后可能换成别的样子（比如变成"未开班"），这句话也写到页面上一直看得到的地方
    const stale = x.code === Api.SHIFT_CHANGED || x.code === Api.SHIFT_NOT_OPEN
    if (stale) error.value = x.message
    if (opts.reloadOnError || stale) reload(true).catch(() => {})
    return false
  } finally {
    busy.value = false
  }
}

const openShift = async () => {
  const t = floatText.value.trim()
  const fen = t ? toFen(t) : undefined
  if (fen !== undefined && Number.isNaN(fen)) return (error.value = '备用金没填对')
  if (await act(() => Api.openShift(fen), { history: true, reloadOnError: true })) floatText.value = ''
}

const close = async () => {
  if (busy.value || !shift.value) return
  const fen = toFen(countedText.value)
  if (Number.isNaN(fen)) return (error.value = '先填实点现金')
  if (!confirming.value) {
    error.value = ''
    confirming.value = true
    return
  }
  const id = shift.value.id
  busy.value = true
  error.value = ''
  try {
    await Api.closeShift(id, fen)
    // 交完班，直接看这一张交班单
    viewId.value = id
    confirming.value = false
    countedText.value = ''
    history.value = []
    await reload()
  } catch (e) {
    const x = e as ApiError
    error.value = x.message
    confirming.value = false
    if (x.code === Api.SHIFT_CHANGED || x.code === Api.SHIFT_NOT_OPEN) reload(true).catch(() => {})
  } finally {
    busy.value = false
  }
}

// 记一笔现金支出（交了的班店主"补记"）。同一次操作重试用同一个操作编号，填的东西变了就换一个
const adding = ref(false)
const expCat = ref(0)
const expAmount = ref('')
const expNote = ref('')
const expError = ref('')
const expRid = ridKeeper()
let expSig = ''
const toggleAdd = () => {
  adding.value = !adding.value
  expError.value = ''
}
const addExpense = async () => {
  if (busy.value || !shift.value) return
  if (!expCat.value) return (expError.value = '请选类别')
  const fen = toFen(expAmount.value)
  if (Number.isNaN(fen) || fen <= 0) return (expError.value = '金额没填对')
  const note = expNote.value.trim()
  const shiftId = closed.value ? shift.value.id : undefined
  const sig = JSON.stringify([fen, expCat.value, note, shiftId || 0])
  if (sig !== expSig) {
    expRid.fresh()
    expSig = sig
  }
  const ok = await act(() => Api.addShiftExpense(fen, expCat.value, note || undefined, expRid.get(), shiftId), { err: expError })
  if (ok || lastCode.value === Api.REQUEST_ID_REUSED) {
    expRid.done()
    expSig = ''
  }
  if (!ok) return
  expCat.value = 0
  expAmount.value = ''
  expNote.value = ''
  adding.value = false
}

// 删一笔要点两下：第一下按钮变成"确认删"，三秒内再点一下才真的删
const delId = ref(0)
let delTimer: ReturnType<typeof setTimeout> | undefined
const removeExpense = (id: number) => {
  if (busy.value) return
  if (delId.value !== id) {
    delId.value = id
    if (delTimer) clearTimeout(delTimer)
    delTimer = setTimeout(() => (delId.value = 0), 3000)
    return
  }
  delId.value = 0
  act(() => Api.deleteShiftExpense(id), { err: expError })
}

// 店主改备用金（营业中、交了的班）、实点现金（交了的班）
const editing = ref<'' | 'float' | 'counted'>('')
const editText = ref('')
const editError = ref('')
const openEdit = (kind: 'float' | 'counted') => {
  if (!shift.value) return
  editing.value = kind
  editError.value = ''
  editText.value = plain(kind === 'float' ? r.value?.floatAmount || 0 : shift.value.cashCounted || 0)
}
const saveEdit = async () => {
  const kind = editing.value
  const s = shift.value
  if (!kind || !s || busy.value) return
  const fen = toFen(editText.value)
  if (Number.isNaN(fen)) return (editError.value = kind === 'float' ? '备用金没填对' : '实点现金没填对')
  // 一样的数不用改
  if (fen === (kind === 'float' ? r.value?.floatAmount : s.cashCounted)) return (editing.value = '')
  const ok = await act(
    () => (live.value ? Api.setShiftFloat(s.id, fen) : Api.amendShift(s.id, kind === 'float' ? Api.FIELD_FLOAT : Api.FIELD_CASH_COUNTED, fen)),
    { err: editError }
  )
  if (ok) editing.value = ''
}

const more = async () => {
  if (moreBusy.value) return
  moreBusy.value = true
  try {
    await loadHistory(false)
  } catch (e) {
    error.value = (e as ApiError).message
  } finally {
    moreBusy.value = false
  }
}

const stopTimers = () => {
  if (delTimer) clearTimeout(delTimer)
  delId.value = 0
  disarmClear()
}
onHide(stopTimers)
onUnload(stopTimers)

const back = () => uni.navigateBack({ fail: () => uni.reLaunch({ url: '/pages/home/index' }) })
// 点交班记录里的一班：看那一张交班单
const goReport = (id: number) => uni.navigateTo({ url: '/pages/shift/index?id=' + id })
const goPay = (orderId: number) => uni.navigateTo({ url: '/pages/pay/index?orderId=' + orderId })
</script>

<template>
  <view class="bp sf" :class="{ wide }">
    <!-- 小程序右上角有微信的胶囊按钮：这一行右边让出它的宽度（utils/device.ts 的 capRight；网页版、App 是 0），放不下的小字自己折到下一行 -->
    <view class="sf-head" :style="`padding-top: ${top}px; padding-right: ${Math.max(0, device.capRight - 16)}px`">
      <view class="sf-back tap" @click="back"><image class="sf-back-icon" src="/static/icons/back.svg" /></view>
      <text class="sf-title serif">{{ viewId ? '交班单' : '交班' }}</text>
      <view v-if="shift" class="sf-sub-row">
        <text class="sf-sub">{{ subtitle }}</text>
        <text v-if="overdue" class="tg tg-red">未交班</text>
      </view>
    </view>

    <!-- 这一班结的单，后来被反结账了 -->
    <view v-if="laterReopens.length" class="sf-later">
      <text v-for="(t, i) in laterReopens" :key="i" class="sf-later-line">{{ t }}</text>
    </view>

    <!-- 一键清台：有已结清没清台的桌才有，点两下。交班单（平板上两栏）那种样子铺满，别的跟下面的卡片一样窄 -->
    <view v-if="clearCount" class="card sf-clear" :class="{ 'sf-narrow': !r }">
      <view class="sf-clear-info">
        <text class="sf-clear-title">待清台 {{ clearCount }} 桌</text>
        <text class="sf-clear-sub">{{ clearSub }}</text>
      </view>
      <view class="btn btn-ghost tap sf-clear-btn" :class="{ 'is-sure': clearArmed, 'btn-off': busy }" @click="clearAll">{{ clearArmed ? `确认清台 ${clearCount} 桌` : '一键清台' }}</view>
    </view>
    <text v-if="clearError" class="sf-err" :class="{ 'sf-narrow': !r }">{{ clearError }}</text>

    <!-- ============ 未开班 ============ -->
    <view v-if="loaded && !shift && !viewId" class="card sf-card sf-narrow">
      <text class="sf-none serif">未开班</text>
      <view class="sf-row sf-row-first">
        <text class="sf-row-name">备用金</text>
        <view class="sf-input"><text class="sf-input-yen">¥</text><input v-model="floatText" class="sf-input-box" type="digit" placeholder="0" placeholder-style="color: #8e93a4" /></view>
      </view>
      <text v-if="error" class="sf-err">{{ error }}</text>
      <view class="btn btn-silver tap sf-go" :class="{ 'btn-off': busy }" @click="openShift">开班</view>
    </view>

    <!-- ============ 有班，这个人没有交班权限：几点谁开的班，自己记的现金支出 ============ -->
    <view v-else-if="shift && !r" class="sf-narrow">
      <view class="card sf-card">
        <text class="sf-none serif">{{ openedText(shift) }}</text>
      </view>
      <view v-if="live" class="card sf-card">
        <text class="lab">现金支出</text>
        <view v-for="e in expRows" :key="e.id" class="dt-row" :class="{ 'is-struck': e.removed }">
          <view class="dt-info">
            <text class="dt-main">{{ e.main }}</text>
            <text class="dt-sub">{{ e.sub }}</text>
          </view>
          <text class="dt-amt struck-amt">−¥{{ yuan(e.amount) }}</text>
          <text v-if="e.canDel" class="sf-mini tap" :class="{ 'is-sure': delId === e.id }" @click="removeExpense(e.id)">{{ delId === e.id ? '确认删' : '删' }}</text>
        </view>
        <text class="sf-link tap" @click="toggleAdd">记一笔</text>
        <view v-if="adding" class="sf-add">
          <view class="fm-chips sf-chips">
            <view v-for="c in CATEGORIES" :key="c.value" class="chip tap" :class="{ 'is-on': expCat === c.value }" @click="expCat = c.value">{{ c.name }}</view>
          </view>
          <view class="sf-add-row">
            <input v-model="expNote" class="sf-add-note" placeholder="备注" placeholder-style="color: #8e93a4" maxlength="50" />
            <view class="sf-input"><text class="sf-input-yen">¥</text><input v-model="expAmount" class="sf-input-box" type="digit" placeholder="0" placeholder-style="color: #8e93a4" @confirm="addExpense" /></view>
            <text class="sf-add-go tap" :class="{ 'btn-off': busy }" @click="addExpense">记上</text>
          </view>
        </view>
        <text v-if="expError" class="sf-err">{{ expError }}</text>
      </view>
      <text v-if="error" class="sf-err">{{ error }}</text>
    </view>

    <!-- ============ 这一班的账（交班单） ============ -->
    <view v-else-if="shift && r" class="sf-body">
      <view class="sf-col">
        <view class="card sf-card">
          <text class="lab">本班实收</text>
          <!-- 这一班只退了钱（退的是之前收的）时是负数：−¥20 -->
          <view class="serif sf-big"><text v-if="r.received < 0" class="silver-text sf-big-num">−</text><text class="sf-big-yen">¥</text><text class="silver-text sf-big-num">{{ abs(r.received) }}</text></view>
          <view v-for="m in METHODS" :key="m.key" class="sf-row">
            <view class="dot" :class="'tone-' + m.tone"></view>
            <text class="sf-row-name">{{ m.name }}</text>
            <text class="sf-row-amt serif">{{ minusSign(r[m.key]) }}<text class="money-sign">¥</text>{{ abs(r[m.key]) }}</text>
          </view>
          <!-- 团购券下面：按平台的张数和金额（净数），手填单列；本班有退券的再一行"其中退券 N 张" -->
          <view v-if="gpRows.length || gpRefundCount" class="sf-gp">
            <view v-for="g in gpRows" :key="g.key" class="sf-gp-row">
              <text class="sf-gp-name">{{ g.text }}</text>
              <text class="sf-gp-amt serif">{{ g.amt }}</text>
            </view>
            <view v-if="gpRefundCount" class="sf-gp-row"><text class="sf-gp-name">其中退券 {{ gpRefundCount }} 张</text></view>
          </view>
        </view>

        <view class="card sf-card sf-grid">
          <view v-for="c in cells" :key="c.key" class="sf-cell">
            <text class="lab">{{ c.lab }}</text>
            <text class="sf-cell-num serif">{{ c.minus }}<text v-if="c.money" class="money-sign">¥</text>{{ c.num }}</text>
            <text class="sf-cell-sub">{{ c.sub }}</text>
            <text v-for="(t, i) in c.extras || []" :key="i" class="sf-cell-sub sf-cell-extra">{{ t }}</text>
          </view>
        </view>

        <!-- 没结的单，逐张列；点一行进结账页 -->
        <view v-if="unpaidRows.length" class="card sf-card sf-list">
          <text class="lab">未结</text>
          <view v-for="u in unpaidRows" :key="u.orderId" class="dt-row tap" @click="goPay(u.orderId)">
            <view class="dt-info">
              <text class="dt-main">{{ u.tableNo }}</text>
              <text class="dt-sub">{{ u.sub }}</text>
            </view>
            <text v-if="u.reopened" class="tg tg-red">反结账</text>
            <text v-if="u.amt" class="dt-amt" :class="{ 'sf-red': u.over }">{{ u.amt }}</text>
            <image class="sf-arrow" src="/static/icons/chevron.svg" />
          </view>
        </view>

        <!-- 明细：退单、赠送、退款、反结账、团购券、模块加的块（存取酒），点开才展开。全退掉的团购券划掉 -->
        <view v-if="folds.length" class="card sf-card sf-list">
          <view v-for="f in folds" :key="f.key" class="fold" :class="{ 'is-open': isOpen(f.key) }">
            <view class="fold-head tap" @click="toggle(f.key)">
              <text class="fold-title">{{ f.title }}</text>
              <text class="fold-count">{{ f.count }}</text>
              <image class="fold-arrow" src="/static/icons/chevron.svg" />
            </view>
            <view v-if="isOpen(f.key)" class="fold-body">
              <text v-if="f.head" class="sf-fold-head">{{ f.head }}</text>
              <view v-for="w in f.rows" :key="w.key" class="dt-row" :class="{ 'is-struck': w.struck }">
                <view class="dt-info">
                  <!-- 存取酒那一块：日子不断行（"延到 12-30"不会拆成两行） -->
                  <text v-if="w.segs" class="dt-main"><text v-for="(s, i) in w.segs" :key="i" :class="{ 'sf-nobr': s.keep }">{{ s.t }}</text></text>
                  <text v-else class="dt-main">{{ w.main }}</text>
                  <!-- 小字（谁几点）后面跟小标签；标签多的时候换行，不挤掉右边的金额 -->
                  <view v-if="w.sub || w.tags.length" class="sf-dt-foot">
                    <text v-if="w.sub" class="dt-sub">{{ w.sub }}</text>
                    <text v-for="t in w.tags" :key="t.text" class="tg" :class="{ 'tg-red': t.tone === 'red' }">{{ t.text }}</text>
                  </view>
                </view>
                <text v-if="w.amt" class="dt-amt struck-amt">{{ w.amt }}</text>
              </view>
            </view>
          </view>
        </view>

        <!-- 每个人：业绩；谁给了多少打折、减免、抹零、赠送、退单、退款，收了几张团购券 -->
        <view v-if="staffRows.length || opRows.length" class="card sf-card sf-list">
          <view v-for="s in staffRows" :key="'s' + s.userId" class="sf-row">
            <text class="sf-row-name">{{ s.name }}</text>
            <text class="sf-row-note">业绩 · {{ count(s.orderCount) }} 单</text>
            <text class="sf-row-amt serif">{{ minusSign(s.amount) }}<text class="money-sign">¥</text>{{ abs(s.amount) }}</text>
          </view>
          <view v-for="o in opRows" :key="'o' + o.userId" class="sf-row">
            <text class="sf-row-name">{{ o.name }}</text>
            <text class="sf-row-note sf-row-wrap"><text v-for="(t, i) in o.items" :key="i" class="sf-op-item">{{ t }}</text></text>
          </view>
        </view>
      </view>

      <view class="sf-col">
        <view class="card sf-card">
          <text class="lab">现金盘点</text>
          <view class="sf-row sf-row-first">
            <text class="sf-row-name">备用金</text>
            <text class="sf-row-amt serif"><text class="money-sign">¥</text>{{ yuan(r.floatAmount) }}</text>
            <text v-if="canEditFloat || canAmend" class="sf-mini tap" @click="openEdit('float')">改</text>
          </view>
          <text v-for="(t, i) in floatChanges" :key="'fc' + i" class="sf-change">{{ t }}</text>
          <view class="sf-row">
            <text class="sf-row-name">现金收入</text>
            <text class="sf-row-amt serif"><text class="money-sign">¥</text>{{ yuan(r.cashIn) }}</text>
          </view>
          <view v-if="r.cashRefund" class="sf-row">
            <text class="sf-row-name">现金退款</text>
            <text class="sf-row-amt serif">−¥{{ yuan(r.cashRefund) }}</text>
          </view>
          <view v-if="expRows.length" class="sf-row">
            <text class="sf-row-name">现金支出</text>
            <text class="sf-row-amt serif">−¥{{ yuan(r.cashExpense) }}</text>
          </view>
          <view v-for="e in expRows" :key="e.id" class="dt-row sf-exp" :class="{ 'is-struck': e.removed }">
            <view class="dt-info">
              <text class="dt-main">{{ e.main }}</text>
              <text class="dt-sub">{{ e.sub }}</text>
            </view>
            <text class="dt-amt struck-amt">−¥{{ yuan(e.amount) }}</text>
            <text v-if="e.canDel" class="sf-mini tap" :class="{ 'is-sure': delId === e.id }" @click="removeExpense(e.id)">{{ delId === e.id ? '确认删' : '删' }}</text>
          </view>
          <template v-if="canAddExpense">
            <text class="sf-link tap" @click="toggleAdd">{{ closed ? '补记' : '记一笔' }}</text>
            <view v-if="adding" class="sf-add">
              <view class="fm-chips sf-chips">
                <view v-for="c in CATEGORIES" :key="c.value" class="chip tap" :class="{ 'is-on': expCat === c.value }" @click="expCat = c.value">{{ c.name }}</view>
              </view>
              <view class="sf-add-row">
                <input v-model="expNote" class="sf-add-note" placeholder="备注" placeholder-style="color: #8e93a4" maxlength="50" />
                <view class="sf-input"><text class="sf-input-yen">¥</text><input v-model="expAmount" class="sf-input-box" type="digit" placeholder="0" placeholder-style="color: #8e93a4" @confirm="addExpense" /></view>
                <text class="sf-add-go tap" :class="{ 'btn-off': busy }" @click="addExpense">记上</text>
              </view>
            </view>
          </template>
          <text v-if="expError" class="sf-err">{{ expError }}</text>
          <view class="sf-row sf-row-main">
            <text class="sf-row-name">应有现金</text>
            <text class="sf-row-amt serif">{{ minusSign(r.cashExpected) }}<text class="money-sign">¥</text>{{ abs(r.cashExpected) }}</text>
          </view>
          <view class="sf-row">
            <text class="sf-row-name">实点现金</text>
            <text v-if="diff !== null" class="sf-diff" :class="diff === 0 ? 'is-ok' : 'is-bad'">{{ diffWord(diff) }}</text>
            <view v-if="canClose" class="sf-input"><text class="sf-input-yen">¥</text><input v-model="countedText" class="sf-input-box" type="digit" placeholder="0" placeholder-style="color: #8e93a4" @input="confirming = false" /></view>
            <text v-else-if="shift.cashCounted != null" class="sf-row-amt serif"><text class="money-sign">¥</text>{{ yuan(shift.cashCounted) }}</text>
            <text v-if="canAmend" class="sf-mini tap" @click="openEdit('counted')">改</text>
          </view>
          <text v-for="(t, i) in countedChanges" :key="'cc' + i" class="sf-change">{{ t }}</text>
        </view>

        <template v-if="canClose">
          <text v-if="error" class="sf-err">{{ error }}</text>
          <view class="btn btn-silver tap sf-go" :class="{ 'btn-off': busy }" @click="close">{{ closeLabel }}</view>
        </template>
        <text v-else-if="error" class="sf-err">{{ error }}</text>
      </view>
    </view>

    <!-- 取数没取到 -->
    <text v-else-if="error" class="sf-err sf-narrow">{{ error }}</text>

    <!-- ============ 交班记录：有班的时候也有，一次 20 班 ============ -->
    <view v-if="history.length" class="sf-narrow">
      <text class="sf-h2 serif">交班记录</text>
      <view class="card sf-card sf-list">
        <view v-for="h in history" :key="h.id" class="sf-hist tap" @click="goReport(h.id)">
          <view class="sf-hist-info">
            <text class="sf-hist-main">{{ shiftDay(h) }} · {{ clock(h.openedAt) }}–{{ h.closedAt ? clock(h.closedAt) : '' }}</text>
            <text class="sf-hist-sub">{{ h.closedByName }} 交班{{ h.cashDiff ? ' · 现金' + diffWord(h.cashDiff) : '' }}</text>
          </view>
          <text class="sf-hist-amt serif">{{ minusSign(h.receivedAmount || 0) }}<text class="money-sign">¥</text>{{ abs(h.receivedAmount || 0) }}</text>
          <image class="sf-arrow" src="/static/icons/chevron.svg" />
        </view>
        <text v-if="historyMore" class="sf-more tap" :class="{ 'btn-off': moreBusy }" @click="more">更多</text>
      </view>
    </view>

    <!-- ============ 店主改备用金、实点现金 ============ -->
    <view class="mask" :class="{ 'is-open': !!editing }" style="z-index: 40" @click="editing = ''"></view>
    <view class="sheet card sf-sheet" :class="{ 'is-open': !!editing, 'is-center': wide }" style="z-index: 41">
      <view v-if="!wide" class="sheet-bar"></view>
      <text class="fm-title serif">{{ editing === 'counted' ? '实点现金' : '备用金' }}</text>
      <view class="fm-money">
        <text class="fm-money-sign serif">¥</text>
        <input v-model="editText" class="fm-money-input serif" type="digit" placeholder="0" placeholder-style="color: #525668" maxlength="10" @confirm="saveEdit" />
      </view>
      <text v-if="editError" class="fm-err">{{ editError }}</text>
      <view class="btn btn-silver tap fm-go" :class="{ 'btn-off': busy }" @click="saveEdit">保存</view>
    </view>
  </view>
</template>

<style>
.sf {
  padding: 0 16px 48px;
}
.sf-head {
  padding-top: 14px;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}
.sf-back {
  width: 40px;
  height: 40px;
  flex: none;
  border-radius: 20px;
  background: rgba(255, 255, 255, 0.07);
  border: 0.5px solid var(--hair);
  display: flex;
  align-items: center;
  justify-content: center;
}
.sf-back-icon {
  width: 20px;
  height: 20px;
}
.sf-title {
  font-size: 30px;
  line-height: 38px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: #fff;
}
.sf-sub-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.sf-sub {
  font-size: 13px;
  color: var(--mute);
}
/* 交了的班，后来被反结账的单 */
.sf-later {
  margin-top: 12px;
}
.sf-later-line {
  display: block;
  font-size: 13px;
  line-height: 20px;
  color: var(--red);
}
.sf-card {
  margin-top: 16px;
  padding: 18px 20px;
}
/*
 * 一键清台：左边"待清台 3 桌"和桌号，右边一个细线按钮（点了第一下是 App.vue 的 btn.is-sure：淡红底、红边、红字）。
 * 写成 .card.sf-clear：窄的时候还带着 sf-narrow（display: block，定义在后面），要压过它保持一行排开
 */
.card.sf-clear {
  margin-top: 16px;
  min-height: 72px;
  padding: 12px 14px 12px 20px;
  display: flex;
  align-items: center;
  gap: 12px;
}
.sf-clear-info {
  flex: 1;
  min-width: 0;
}
.sf-clear-title {
  display: block;
  font-size: 16px;
  line-height: 22px;
  font-weight: 600;
  color: #fff;
}
.sf-clear-sub {
  display: block;
  margin-top: 2px;
  font-size: 13px;
  line-height: 18px;
  color: var(--mute);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.btn.sf-clear-btn {
  flex: none;
  height: 44px;
  padding: 0 18px;
  border-radius: 22px;
  font-size: 15px;
  white-space: nowrap;
}
/* 里面是一行一行的列表：上下留得少一点 */
.sf-list {
  padding-top: 14px;
  padding-bottom: 6px;
}
.sf-narrow {
  display: block;
  max-width: 560px;
  margin-left: auto;
  margin-right: auto;
}
.sf-none {
  display: block;
  font-size: 24px;
  line-height: 32px;
  font-weight: 600;
  color: #fff;
}
.sf-h2 {
  display: block;
  margin-top: 26px;
  font-size: 19px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: #fff;
}
.sf-big {
  margin-top: 6px;
  margin-bottom: 8px;
  font-weight: 600;
}
.sf-big-yen {
  font-size: 20px;
  margin-right: 4px;
  color: var(--txt2);
}
.sf-big-num {
  font-size: 44px;
  line-height: 52px;
}
.sf-row {
  min-height: 48px;
  display: flex;
  align-items: center;
  gap: 10px;
}
.sf-row-first {
  margin-top: 6px;
}
.sf-row-name {
  flex: none;
  font-size: 15px;
  color: var(--txt2);
}
.sf-row-note {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  color: var(--mute);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sf-row-wrap {
  white-space: normal;
  line-height: 20px;
  padding: 6px 0;
  text-align: right;
}
/* 每个人那一行里的一样（打折 ¥23.60）：段内不换行，放不下整段换到下一行 */
.sf-op-item {
  display: inline-block;
  white-space: nowrap;
}
.sf-op-item + .sf-op-item {
  margin-left: 4px;
}
.sf-row-amt {
  margin-left: auto;
  flex: none;
  font-size: 17px;
  font-weight: 500;
  color: var(--txt);
}
/* 收款方式"团购券"下面缩进的几行小字：美团 2 张 ¥198（让开圆点，跟"团购券"几个字对齐） */
.sf-gp {
  margin-top: -6px;
  padding: 0 0 6px 17px;
}
.sf-gp-row {
  min-height: 24px;
  display: flex;
  align-items: center;
  gap: 10px;
}
.sf-gp-name {
  font-size: 13px;
  line-height: 20px;
  color: var(--mute);
}
.sf-gp-amt {
  margin-left: auto;
  flex: none;
  font-size: 14px;
  color: var(--txt2);
}
.sf-row-main {
  margin-top: 6px;
  border-top: 0.5px solid var(--hair);
}
.sf-row-main .sf-row-name {
  font-weight: 600;
  color: #fff;
}
.sf-row-main .sf-row-amt {
  font-size: 22px;
  font-weight: 600;
  color: #fff;
}
/* 改动记录：备用金、实点现金下面一行小字 */
.sf-change {
  display: block;
  margin-top: -8px;
  padding-bottom: 8px;
  text-align: right;
  font-size: 12px;
  line-height: 18px;
  color: var(--mute);
}
.sf-grid {
  display: flex;
  flex-wrap: wrap;
  padding-bottom: 4px;
}
.sf-cell {
  width: 33.33%;
  padding-right: 6px;
  padding-bottom: 14px;
}
.sf-cell-num {
  display: block;
  margin-top: 6px;
  font-size: 20px;
  line-height: 26px;
  font-weight: 600;
  color: #fff;
}
.sf-cell-sub {
  display: block;
  margin-top: 2px;
  font-size: 12px;
  line-height: 16px;
  color: var(--mute);
}
/* "其中整单作废 2 单"：一格放不下，不折行，伸到右边那一格下面的空处（退单那一格后面是退款，退款只有三行） */
.sf-cell-extra {
  white-space: nowrap;
}
.sf-fold-head {
  display: block;
  padding-bottom: 4px;
  font-size: 13px;
  color: var(--txt2);
}
/* 存取酒那一行里的日子（"12-30""11-29 20:02"）：段内不换行，放不下整个换到下一行 */
.sf-nobr {
  white-space: nowrap;
}
/* 明细一行的第二行：谁几点，后面跟几个小标签（出品后退、赠送、记为未出品 · 小周、优惠），放不下就换行 */
.sf-dt-foot {
  margin-top: 3px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 8px;
}
.sf-dt-foot .dt-sub {
  margin-top: 0;
}
/* 现金盘点里的一笔笔现金支出：比上面的行矮一点 */
.sf-exp {
  min-height: 52px;
  padding: 6px 0;
}
.sf-exp .dt-main {
  font-size: 14px;
  color: var(--txt2);
}
.sf-exp .dt-amt {
  font-size: 15px;
}
.sf-red {
  color: var(--red);
}
.sf-input {
  margin-left: auto;
  width: 132px;
  height: 40px;
  flex: none;
  padding: 0 12px;
  border-radius: 12px;
  border: 0.5px solid rgba(255, 255, 255, 0.2);
  background: rgba(255, 255, 255, 0.05);
  display: flex;
  align-items: center;
  gap: 6px;
}
.sf-input-yen {
  font-size: 13px;
  color: var(--mute);
}
.sf-input-box {
  flex: 1;
  min-width: 0;
  height: 38px;
  font-size: 16px;
  text-align: right;
  color: var(--txt);
}
/* 一行后面的小按钮：改、删、确认删 */
.sf-mini {
  flex: none;
  min-width: 44px;
  height: 32px;
  padding: 0 12px;
  border-radius: 16px;
  border: 0.5px solid rgba(255, 255, 255, 0.22);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 13px;
  color: var(--txt2);
}
.sf-mini.is-sure {
  border-color: rgba(196, 37, 61, 0.6);
  color: var(--red);
}
.sf-link {
  display: block;
  height: 44px;
  line-height: 44px;
  font-size: 14px;
  color: var(--txt2);
  text-decoration: underline;
  text-underline-offset: 4px;
}
/* 记一笔：类别、备注、金额、记上 */
.sf-add {
  padding-bottom: 8px;
}
.sf-chips {
  margin-top: 0;
}
/* 四个类别在手机上排一行 */
.sf-chips .chip {
  padding: 0 12px;
}
/* 改备用金、实点现金的面板只有一个输入框，不用撑那么高 */
.sheet.sf-sheet {
  min-height: 0;
}
.sf-add-row {
  margin-top: 10px;
  display: flex;
  align-items: center;
  gap: 8px;
}
.sf-add-note {
  flex: 1;
  min-width: 0;
  height: 40px;
  padding: 0 12px;
  border-radius: 12px;
  border: 0.5px solid rgba(255, 255, 255, 0.2);
  background: rgba(255, 255, 255, 0.05);
  font-size: 14px;
  color: var(--txt);
}
.sf-add-row .sf-input {
  width: 104px;
  margin-left: 0;
}
.sf-add-go {
  flex: none;
  height: 40px;
  padding: 0 14px;
  border-radius: 20px;
  background: #f3f4f8;
  color: #060609;
  display: flex;
  align-items: center;
  font-size: 14px;
  font-weight: 600;
}
.sf-diff {
  margin-left: auto;
  flex: none;
  font-size: 13px;
}
.sf-diff + .sf-input,
.sf-diff + .sf-row-amt {
  margin-left: 0;
}
.sf-diff.is-ok {
  color: var(--green);
}
.sf-diff.is-bad {
  color: var(--red);
}
.sf-err {
  display: block;
  margin-top: 14px;
  font-size: 13px;
  color: var(--red);
}
.sf-go {
  margin-top: 18px;
}
.sf-hist {
  min-height: 64px;
  display: flex;
  align-items: center;
  gap: 12px;
}
.sf-hist + .sf-hist {
  border-top: 0.5px solid var(--hair);
}
.sf-hist-info {
  flex: 1;
  min-width: 0;
}
.sf-hist-main {
  display: block;
  font-size: 15px;
  color: var(--txt);
}
.sf-hist-sub {
  display: block;
  margin-top: 2px;
  font-size: 12px;
  color: var(--mute);
}
.sf-hist-amt {
  font-size: 18px;
  font-weight: 600;
}
.sf-more {
  display: block;
  height: 48px;
  line-height: 48px;
  text-align: center;
  font-size: 14px;
  color: var(--txt2);
  border-top: 0.5px solid var(--hair);
}
.sf-arrow {
  width: 14px;
  height: 14px;
  flex: none;
}
/* 平板横屏：左边是这一班的账，右边是现金盘点和交班 */
.sf.wide {
  padding: 0 28px 40px;
}
.sf.wide .sf-body {
  display: flex;
  align-items: flex-start;
  gap: 20px;
}
.sf.wide .sf-col {
  flex: 1;
  min-width: 0;
}
</style>
