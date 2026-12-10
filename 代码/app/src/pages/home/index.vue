<!--
  商家端的主页面。店员和老板是同一个应用，按"这台设备上给哪一版"显示不同的内容。
  给哪一版看 utils/session.ts 的 view：手机上照权限给（能看营业数的是老板版）；平板（屏幕短边 ≥ 600，吧台公用的）上一律先给店员版，
    "我的"里点开"这台是我自己的"才照权限给，店主也一样。退单、赠送、退款、交班、反结账这些看 perms，跟哪一版无关。
  两套导航，同一份代码，看 wide（平板横屏是真；别的都照手机排，手机横过来、平板竖着拿也是）：

  平板横屏（照原来，没动）：左边一条悬浮的竖导航：工作台、桌台、存酒、记账、业绩、我的；中间是内容；桌台页右边一整栏是选中那张桌的详情。
    存酒、记账、业绩是增值模块，店里开通了才有；记账还要 view.books（看账和提成），业绩还要 view.sales（看营业数）。
    存酒例外（整改 E）：存的是客人的东西，平台关掉以后（以前开过，me.modulesOff 里有）导航照样有"存酒"，页面只读（不能新存、拍照），
    能查能取；工作台不再提醒存酒到期。
    工作台按给哪一版显示：老板版 WorkBoss，店员版 WorkStaff。

  手机（新导航，2026-12-08，照 界面稿/减法稿-新导航-2026-12-08 改的）：上面深色的标题区，下面圆角的内容区，底部悬浮的胶囊导航。
    底下的格数定死，不跟着店里开通了哪些功能变：桌台、订单、更多三格，进来落在桌台；
      这台设备上给看营业数的人（view.sales）前面多一格"看板"，四格，进来落在看板。
    看板：components/WorkBoss.vue 在手机上的样子（钱和待办在第一屏，别的点开看）。
    桌台：下面说的那一页；点一张桌，详情从底部滑出。顶上两个数：已开台、未结。
    订单：某一天的结清、反结账、退单、赠送、退款（components/OrdersPanel.vue，就是原来的今日订单页）。合计写在标题右边。
      从看板的赠送、退单、退款点过来，停在那一段；自己点底下"订单"进来的，停在订单那一段。
    更多：components/MorePanel.vue，这里把每一行算好了交给它（moreGroups），点了哪一行在这里开（openMore）。
      最上面是自己的名片，点了进"我的"页（pages/mine：改密码、退出登录、平板上的"这台是我自己的"）。
      名片下面一行"本班业绩"：店里开通了业绩和提成、这台设备上又不给看营业数的人才有，点了进"我的业绩"页（pages/myperf）。
      当班：交班、沽清人人有；记一笔要店里开通了记账（还是从底部滑出的那块面板）。
      客人：存酒，开通着、或者开过现在关着（只读）才有。
      经营：记账（开通了记账、给看账和提成）、业绩（开通了业绩和提成、给看营业数）、出品（开通了出品统计、给看营业数）。
      存酒、记账、业绩点进去是单独的页（pages/wine、ledger、perf：顶上返回加标题，底下没有导航，里面跟原来在首页里的一样）。
      每行右边写现在的状态（几点谁开的班、在存几瓶、本月结余、谁卖得最多、今天出了几份）；没交班、存酒即将到期的前面一个红点。
    "工作台"这个名字手机上不用了；标题右边的头像也没有了（并进了"更多"最上面的名片）。
    导航后面垫一层渐隐（nav-fade、nav-floor）：内容划到导航跟前就淡掉，导航两边和下面不再露出半行字；顶上状态栏后面也垫一层（top-fade）。
    还没取到"我是谁"之前，手机上标题是空的、不出导航（不知道是三格还是四格）。
    空桌面板上的按钮是"开台点单"：开了台直接进点单页，不等桌台重新取完；没点单就退回来，面板上是"已开台 · 还没点单"。
    桌台面板有多少内容就多高（is-fit，见 TableDetail 开头），不再一律 78vh。

  正停着的那一格不在导航里了（模块被关、权限被关、关掉了"这台是我自己的"、平板横竖转了）：换到对应的那一格
    （工作台和看板互换，我的和更多互换，存酒、记账、业绩到更多），没有对应的回各自的第一格。
  已结清没清台的桌，桌台详情右上角的"存酒"：新增存酒面板（WineStore，带这张单）放在这一层打开，跟退单赠送、换桌的面板一样不套在详情里。
  每次回到主页、点导航回到工作台、看板、更多，先重取一次"我是谁"（权限、开通情况变了，界面跟着变；要先改密码的送去改密码页），再取数。每 15 秒的轮询不重取。
  工作台、看板、更多上的数一样一样各取各的（loadWork，停在哪一格取哪几样）：一样出错不影响别的，出错的那一样留着上一次的；
    哪一样报"还没开通"，就把那个模块从开通名单里拿掉，入口当场消失。
  桌台格子三种样子：空闲；已开台（琥珀）；已结清还没清台（绿）。反结账中还占着桌的，在已开台的样子上加一个红色"反结账"。
    已开台、已结清的格子都写应收（第 4 件：打折、减免、预设优惠、抹零、团购优惠都扣掉，跟结账页一个算法；api/bar.ts 的 orderPayable），
    换桌并台的选桌面板也一样。
  结清不等于空桌：要点"清台"才空出来。反结账中、已经不占桌的单不画在桌台上（在今日订单、交班页里）。
  2026-12-09 取消了"待出品"（用户定："只要是别人下了单，那吧台出小票就让他们去上酒"）：下单就算交给吧台、记成已出品。
    桌上的红色"待出品"、桌台页顶上"待出品"那一格和点开的清单、店员工作台和看板待办里的待出品、桌台详情每一轮的"出品"按钮都拿掉了，
    清台一下就清。手机、平板一样。后端的待出品接口还留着（12-09 以前下的、没点过"出品"的轮次还在里面），界面不再用。
  退单、赠送（整改 D）：点桌台详情里的一样酒，把它那一轮出没出品、是不是补单交给退单面板（默认出品后退，能改成未出品）；
    提交时带上退哪种（正价、赠送）和"记为未出品"。面板上的这样酒每次重新取单都换成最新的样子。
    操作编号在这里管（照结账页的团购券面板）：哪一样、退还是送、几份、退哪种都没变就用同一个编号，关了面板再开也不换；
    做成了、或者报"操作编号重复了"才换。回包丢了再点一次，后端认出做过了，不会多退一份。
-->
<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { BRAND } from '@/utils/brand'
import { onHide, onShow, onUnload } from '@dcloudio/uni-app'
import * as Api from '@/api/bar'
import type { AdjustPart, Area, BossBoard, LedgerSummary, Order, OrderDetail, OrderItem, OutputBoard, PerfMine, Shift, Table, WorkMine } from '@/api/bar'
import ExpenseSheet from '@/components/ExpenseSheet.vue'
import ItemAdjust from '@/components/ItemAdjust.vue'
import LedgerPanel from '@/components/LedgerPanel.vue'
import MorePanel from '@/components/MorePanel.vue'
import OrdersPanel from '@/components/OrdersPanel.vue'
import PerfPanel from '@/components/PerfPanel.vue'
import TableDetail from '@/components/TableDetail.vue'
import TablePicker from '@/components/TablePicker.vue'
import WinePanel from '@/components/WinePanel.vue'
import WineStore from '@/components/WineStore.vue'
import WorkBoss from '@/components/WorkBoss.vue'
import WorkStaff from '@/components/WorkStaff.vue'
import type { ApiError } from '@/utils/request'
import { device, measure } from '@/utils/device'
import { ridKeeper } from '@/utils/rid'
import { clearSession, dropModule, getSession, me, naturalBizDate, view } from '@/utils/session'
import { clock, minusSign, money, monthDay, since, today, yuan } from '@/utils/format'

// 平板横屏的六格：work 工作台、tables 桌台、wine 存酒、ledger 记账、perf 业绩、mine 我的；
// 手机的四格：board 看板、tables 桌台、orders 订单、more 更多
type Tab = 'work' | 'board' | 'tables' | 'orders' | 'more' | 'wine' | 'ledger' | 'perf' | 'mine'
/** 店里开通了这个增值模块没有 */
const has = (key: string) => me.modules.includes(key)
/** 存酒：开通着，或者开过、现在关着（关了照样能查能取，页面只读） */
const wineNav = computed(() => has('wine') || me.modulesOff.includes('wine'))
// 平板横屏（照原来）：存酒、记账、业绩是增值模块，店里开通了才出现在导航里（存酒关了以后照样在）；
//   记账、业绩是全店的数，还要这台设备上给看账和提成、看营业数。
// 手机（新导航）：格数定死，不看开通了什么：桌台、订单、更多；这台设备上给看营业数的人前面多一格"看板"
const NAV = computed<{ key: Tab; name: string }[]>(() =>
  wide.value
    ? [
        { key: 'work', name: '工作台' },
        { key: 'tables', name: '桌台' },
        ...(wineNav.value ? [{ key: 'wine' as Tab, name: '存酒' }] : []),
        ...(has('ledger') && view.books ? [{ key: 'ledger' as Tab, name: '记账' }] : []),
        ...(has('perf') && view.sales ? [{ key: 'perf' as Tab, name: '业绩' }] : []),
        { key: 'mine', name: '我的' }
      ]
    : [
        ...(view.sales ? [{ key: 'board' as Tab, name: '看板' }] : []),
        { key: 'tables', name: '桌台' },
        { key: 'orders', name: '订单' },
        { key: 'more', name: '更多' }
      ]
)

const TITLE: Record<Tab, string> = { work: '工作台', board: '看板', tables: '桌台', orders: '订单', more: '更多', wine: '存酒', ledger: '记账', perf: '业绩', mine: '我的' }

// 先当它是工作台；手机上等取到"我是谁"、知道给哪一版，下面的 watch 马上换到看板或者桌台（在那之前手机上标题是空的、不出导航）
const tab = ref<Tab>('work')
// 平板横屏（排成平板的样子）、顶上给状态栏留的高度：都由 utils/device.ts 量，窗口尺寸变了它自己重算
const wide = computed(() => device.wide)
/** 进来落在哪一格：平板是工作台；手机上能看营业数的是看板，别人是桌台 */
const homeTab = computed<Tab>(() => (wide.value ? 'work' : view.sales ? 'board' : 'tables'))
const now = ref(Date.now())
const areas = ref<Area[]>([])
const tables = ref<Table[]>([])
const orders = ref<Order[]>([])
const activeArea = ref(0) // 0 表示全部
const selectedId = ref(0)
const sheet = ref(false) // 手机上从底部滑出的详情
const detail = ref<OrderDetail | null>(null) // 选中那张桌的单：每一轮点了什么
const picker = ref(false) // 换桌、并台时选桌的面板
const adjustItem = ref<OrderItem | null>(null) // 正在退单或赠送的那样酒（点开时的样子）
const adjustMade = ref(false) // 它那一轮点开时出没出品
const adjustBackfill = ref(false) // 它那一轮是不是反结账时的补单
const adjusting = ref(false)
// 退单、赠送的操作编号：哪一样、退还是送、几份、退哪种都没变就是同一次，用同一个编号；做成了、或者报"操作编号重复了"才换
const adjustRid = ridKeeper()
let adjustSig = ''
const giftLeft = ref<number | null>(null) // 本班还能送多少（分）。空是不限、店主、没取到
const giftNote = ref('') // "11月29日 未交班"：那一班过了第二天早上 6 点还没交
// 工作台上的数
const mine = ref<WorkMine | null>(null) // 我本班的业绩。店里没开通业绩和提成就是空
const perfMine = ref<PerfMine | null>(null) // 我本班和本月的提成。店里没开通业绩和提成就是空
const board = ref<BossBoard | null>(null)
const output = ref<OutputBoard | null>(null) // 今天出了多少份。店里没开通出品数量统计就是空
const ledger = ref<LedgerSummary | null>(null) // 这个月的账，带今天的支出和结余。没开通记账、不给看账和提成就是空
const expensing = ref(false) // 店员从工作台点"记一笔"
const wineStoring = ref(false) // 已结清没清台的桌，右上角点了"存酒"
const wineOrder = ref<{ id: number; tableNo: string } | null>(null) // 从哪张单上存
const shift = ref<Shift | null>(null) // 现在进行中的班
const shiftLoaded = ref(false) // 本班取到过没有（没取到之前"更多"里不写"未开班"）
const wineSoon = ref(0) // 存酒里快到期和已过期的有几瓶
const wineStored = ref<number | null>(null) // 存酒里一共存着几瓶（"更多"里存酒那一行写）。还没取到是空
// 手机的新导航
const ordersKind = ref('order') // "订单"那一格一上来停在哪一段（从看板的赠送、退单、退款点过去的）
const ordersTick = ref(0) // 加一，"订单"那一格重新取一次
const ordersHead = ref({ today: true, summary: '' }) // "订单"那一格交出来的合计，写在标题右边
const busy = ref(false)
const error = ref('')
const errCode = ref(0) // 上一次做事报的错误码
let timer: ReturnType<typeof setInterval> | undefined

// 交给工作台的数：模块刚被关掉（从开通名单里拿掉了）的那一样当场不给，入口跟着消失，不等下一次取数
const perfOn = computed(() => has('perf'))
const wineShown = computed(() => (has('wine') ? wineSoon.value : 0))
const outputShown = computed(() => (has('output') ? output.value : null))
const ledgerShown = computed(() => (has('ledger') && view.books ? ledger.value : null))
const mineShown = computed(() => (perfOn.value ? mine.value : null))
const perfMineShown = computed(() => (perfOn.value ? perfMine.value : null))

// 要先改密码的（首次登录、刚被重设过密码），送去改密码页。送走了回 true
const needPassword = () => {
  if (!me.loaded || !me.mustChangePassword) return false
  uni.reLaunch({ url: '/pages/password/index?first=1' })
  return true
}
// 重取"我是谁"：权限、开通情况、要不要先改密码都可能变了。取不到就先用手里的。
// 回 true 就是这一页不用再往下取了：要先改密码的送走了，或者凭证失效已经被退回登录页
const refreshMe = async () => {
  await Api.loadMe().catch(() => {})
  if (!getSession()) return true
  return needPassword()
}

// ---------- 工作台、看板、更多上的数 ----------
// 每一样各取各的：一样出错不影响别的样，出错的那一样留着上一次的数（以前是一样出错整段停住，"出品"点了那一行也不走）。
// 取得快慢不一：只认最后一次取的，先发后到的旧数不盖掉新的
let workSeq = 0
async function piece<T>(n: number, get: () => Promise<T>, set: (v: T) => void, module?: string) {
  try {
    const v = await get()
    if (n === workSeq) set(v)
  } catch (e) {
    // 平台刚关掉了这个模块：从开通名单里拿掉，入口当场消失（顺手重取"我是谁"）
    if (module && (e as ApiError).code === Api.MODULE_OFF) dropModule(module)
  }
}
// 停在哪一格取哪几样（别的格用不着的不取）：
//   平板的工作台：店员版看自己本班的业绩，老板版看全店的（照原来）；
//   手机的看板：全店的数、今天的账、本班、存酒到期；
//   手机的更多：每一行右边的状态（本班、在存几瓶、本月结余、谁卖得最多、今天出了几份），店员还有自己本班的业绩。
//   桌台只要桌上的单（loadTables），这里不取（12-09 以前手机的桌台还要待出品的清单）
const loadWork = async () => {
  if (!me.loaded) return
  const onWork = tab.value === 'work'
  const onBoard = tab.value === 'board'
  const onMore = tab.value === 'more'
  if (!onWork && !onBoard && !onMore) return
  const n = ++workSeq
  const jobs: Promise<void>[] = []
  if (onWork || onBoard || onMore) {
    jobs.push(
      piece(n, Api.getShiftCurrent, (v) => {
        shift.value = v
        shiftLoaded.value = true
      })
    )
    // 存酒即将到期：开着才提醒。刚被关掉的（以前开过）名单照样取得到、只是只读：跟碰到"还没开通"一样从开通名单里拿掉，不再提醒
    if (has('wine'))
      jobs.push(
        piece(
          n,
          () => Api.getWineList(),
          (w) => {
            if (w.readonly === true) {
              dropModule('wine')
              wineSoon.value = 0
              wineStored.value = null
            } else {
              wineSoon.value = w.soonCount + w.expiredCount
              wineStored.value = w.storedCount
            }
          },
          'wine'
        )
      )
  }
  // 全店的数：工作台的老板版、看板；"更多"里只有"业绩"那一行要它（写今天谁卖得最多）
  if (view.sales && (onWork || onBoard || (onMore && has('perf')))) jobs.push(piece(n, Api.getWorkBoss, (v) => (board.value = v)))
  // 今天出了几份：工作台的老板版、"更多"里"出品"那一行
  if (view.sales && has('output') && (onWork || onMore)) jobs.push(piece(n, () => Api.getOutputBoard('today'), (v) => (output.value = v), 'output'))
  // 账（今日支出、结余，本月结余）：这台设备上给看账和提成才取。工作台的老板版、看板、"更多"里"记账"那一行
  if (has('ledger') && view.books && (onMore || (view.sales && (onWork || onBoard)))) jobs.push(piece(n, () => Api.getLedgerSummary(), (v) => (ledger.value = v), 'ledger'))
  // 我的业绩、提成：店里开通了业绩和提成、这台设备上又不给看营业数的人才有（平板的店员工作台、"更多"名片下面那一行）
  if (!view.sales && has('perf') && (onWork || onMore)) {
    jobs.push(piece(n, Api.getWorkMine, (v) => (mine.value = v), 'perf'))
    jobs.push(piece(n, Api.getPerfMine, (v) => (perfMine.value = v), 'perf'))
  }
  await Promise.all(jobs)
}

// ---------- 桌台上的单 ----------
// 占着这张桌的单（进行中的，或者已结清还没清台的）。反结账中、已经不占桌的单不算
const onTableOf = (tableId: number) => orders.value.find((o) => o.onTable && o.tableId === tableId) || null
// 桌台上的单、选中那张桌的单、工作台上的数一起取。不会报错：取不到的留着上一次的
let ordersSeq = 0
const loadTables = async () => {
  const n = ++ordersSeq
  try {
    const list = await Api.getOpenOrders()
    if (n !== ordersSeq) return
    orders.value = list
    now.value = Date.now()
    const o = onTableOf(selectedId.value)
    const d = o ? await Api.getOrder(o.id) : null
    if (n === ordersSeq) detail.value = d
  } catch {
    // 留着上一次的
  }
}
const loadOrders = () => Promise.all([loadTables(), loadWork()]).then(() => {})

// 手机上换格：回到页面最上面（不带着上一格划到的位置）
const toTop = () => {
  if (!wide.value) uni.pageScrollTo({ scrollTop: 0, duration: 0 })
}
const go = async (t: Tab) => {
  if (t !== tab.value) toTop()
  tab.value = t
  // 回到工作台、看板、更多：先重取"我是谁"（店主刚改了权限、平台刚开关了模块），再取上面的数
  if ((t === 'work' || t === 'board' || t === 'more') && (await refreshMe())) return
  loadOrders()
}
// 手机底下那一条点了哪一格。"订单"：从底下点进来的停在订单那一段；已经在这一格上再点一下，重新取一次
const tapNav = (t: Tab) => {
  if (t === 'orders') {
    if (tab.value === 'orders') ordersTick.value++
    ordersKind.value = 'order'
  }
  go(t)
}
// 正停着的那一格不在导航里了：还没取到"我是谁"时先当的工作台（手机上没有这一格）、模块被关、权限被关、
// 关掉了"这台是我自己的"、平板横竖转了。换到对应的那一格，没有对应的回各自的第一格
const HOME_OF: Partial<Record<Tab, Tab>> = { work: 'board', board: 'work', more: 'mine', mine: 'more', wine: 'more', ledger: 'more', perf: 'more' }
// 进了页面、取过一次"我是谁"以后才是真：在那之前换格不取数，load 里接着就会取，不取两遍
let booted = false
watch(
  () => me.loaded && !NAV.value.some((n) => n.key === tab.value),
  (gone) => {
    if (!gone) return
    const to = HOME_OF[tab.value]
    tab.value = to && NAV.value.some((n) => n.key === to) ? to : homeTab.value
    if (booted) loadOrders()
  },
  { immediate: true }
)
// 给哪一版、开通了哪些变了（碰壁后重取了"我是谁"、点了"这台是我自己的"）：工作台、看板、更多马上照新的取一遍，不等 15 秒。
// 刚登录第一次取到"我是谁"不算（load 里接着就会取）
watch(
  () => (me.loaded ? `${view.sales}|${view.books}|${me.modules.join(',')}` : ''),
  (cur, prev) => {
    if (cur && prev) loadWork()
  }
)
// 今日订单页：只有平板还从工作台点进去（手机上是底下的"订单"那一格）
const goOrders = () => uni.navigateTo({ url: '/pages/orders/index' })
const goShift = () => uni.navigateTo({ url: '/pages/shift/index' })
const goOutput = () => uni.navigateTo({ url: '/pages/output/index' })
const goSoldout = () => uni.navigateTo({ url: '/pages/soldout/index' })
const goPassword = () => uni.navigateTo({ url: '/pages/password/index' })
// 老板待办里的"A5 反结账"：直接进那张单的结账页（已经清了台的不在桌台上）
const goPayOf = (orderId: number) => uni.navigateTo({ url: '/pages/pay/index?orderId=' + orderId })
// 手机上从"更多"、看板点进去的几页（顶上返回加标题，底下没有导航）
const goMine = () => uni.navigateTo({ url: '/pages/mine/index' })
const goMyPerf = () => uni.navigateTo({ url: '/pages/myperf/index' })
const goWine = () => uni.navigateTo({ url: '/pages/wine/index' })
const goLedger = () => uni.navigateTo({ url: '/pages/ledger/index' })
const goPerf = () => uni.navigateTo({ url: '/pages/perf/index' })
// 看板上点了赠送、退单、退款那一格：去"订单"那一格，停在那一段
const goLog = (kind: string) => {
  ordersKind.value = kind
  go('orders')
}
// "订单"那一格把这一天的合计交出来，写在标题右边
const onOrdersHead = (v: { today: boolean; summary: string }) => {
  ordersHead.value = v
}
// "更多"里点了哪一行
const openMore = (key: string) => {
  if (key === 'shift') goShift()
  else if (key === 'soldout') goSoldout()
  else if (key === 'expense') expensing.value = true
  else if (key === 'wine') goWine()
  else if (key === 'ledger') goLedger()
  else if (key === 'perf') goPerf()
  else if (key === 'output') goOutput()
}
// 回到主页：先重取"我是谁"，再取桌台和工作台
const load = async () => {
  if (await refreshMe()) return
  booted = true
  // 停在"订单"那一格回来的（从结账页退回来）：它自己重新取一次
  if (tab.value === 'orders') ordersTick.value++
  try {
    ;[areas.value, tables.value] = await Promise.all([Api.getAreas(), Api.getTables()])
  } catch {
    // 留着上一次的
  }
  // 平板上先选中第一张桌，右边一栏跟着这一次一起取
  if (wide.value && !selectedId.value) selectedId.value = cells.value[0]?.table.id || 0
  await loadOrders()
}
// 每 15 秒看一眼有没有别的手机、平板开了台。"我是谁"在这里不重取（回到工作台、碰了壁才取），一次都还没取到的除外
const poll = async () => {
  if (!me.loaded && (await refreshMe())) return
  loadOrders()
}

const stopTimer = () => {
  if (timer) clearInterval(timer)
  timer = undefined
}
onShow(() => {
  if (!getSession()) return uni.reLaunch({ url: '/pages/login/index' })
  // 6.2：手机上的首页换成了新界面（pages/live62）；这一页只剩平板在用（平板放到最后做）
  measure()
  if (!device.pad) return uni.reLaunch({ url: '/pages/live62/index' })
  measure()
  load()
  if (timer) clearInterval(timer)
  timer = setInterval(poll, 15000)
})
onHide(stopTimer)
// 用 reLaunch 离开主页（比如退出登录）不一定走 onHide：这里也停，不然离开了还在每 15 秒取一次数
onUnload(stopTimer)

const areaName = (id: number) => areas.value.find((a) => a.id === id)?.name || ''
// 格子、选桌面板上写的应收：数字和负号分开（¥ 小一号单独画，负号放在 ¥ 前面）。应收照理不会是负的，万一是也写成 −¥
const payableText = (o: Order | null) => {
  if (!o) return { amount: '', minus: '' }
  const fen = Api.orderPayable(o)
  return { amount: yuan(Math.abs(fen)), minus: minusSign(fen) }
}
// 店员只看启用的桌；每个格子把桌和占着它的单配好
const cells = computed(() =>
  tables.value
    .filter((t) => t.status === 0 && (!activeArea.value || t.areaId === activeArea.value))
    .map((table) => {
      const order = onTableOf(table.id)
      const settled = order?.status === 1
      return {
        guests: order ? order.guests : 0,
        by: order ? order.openedByName || '' : '',
        at: order ? clock(order.openedAt) : '',
        table,
        order,
        settled,
        reopened: !!order && !settled && order.reopened,
        // 已开台的写开了多久；已开台、已结清的都写应收（第 4 件）
        sub: order && !settled ? since(order.openedAt, now.value) : '',
        ...payableText(order)
      }
    })
)
// 手机（6.2）：顶上的状态过滤条。再点一下亮着的那一个就回到全部；只放后端现在有的三种状态
type Flt = 'all' | 'open' | 'settled' | 'free'
const flt = ref<Flt>('all')
const settledCount = computed(() => orders.value.filter((o) => o.onTable && o.status === 1).length)
const FLTS = computed(() =>
  [
    { key: 'open' as Flt, name: '未结', n: openCount.value },
    { key: 'settled' as Flt, name: '待清', n: settledCount.value },
    { key: 'free' as Flt, name: '空台', n: freeCount.value }
  ].filter((f) => f.n > 0 || flt.value === f.key)
)
const shownCells = computed(() =>
  wide.value || flt.value === 'all'
    ? cells.value
    : cells.value.filter((c) => (flt.value === 'free' ? !c.order : flt.value === 'settled' ? c.settled : !!c.order && !c.settled))
)
const guestsIn = computed(() => orders.value.filter((o) => o.onTable && o.status === 0).reduce((s, o) => s + (o.guests || 0), 0))
const enabled = computed(() => tables.value.filter((t) => t.status === 0))
// 已开台：占着桌、还没结清的单。已结清没清台的不算已开台，也不算空闲
const openCount = computed(() => orders.value.filter((o) => o.onTable && o.status === 0).length)
const freeCount = computed(() => enabled.value.filter((t) => !onTableOf(t.id)).length)
// 换桌、并台时能选的桌：除了自己这张以外所有启用的桌（已结清、反结账的在选桌面板里灰着）。开着的桌写应收（第 4 件）
const pickCells = computed(() =>
  enabled.value
    .filter((t) => t.id !== selectedId.value)
    .map((table) => {
      const order = onTableOf(table.id)
      return { table, order, ...payableText(order) }
    })
)
// 未结：所有进行中的单还差的钱。反结账中改少了的单还差是负数（多收），不能拿来抵别的桌，只加大于 0 的
const unpaidFen = computed(() => orders.value.filter((o) => o.status === 0).reduce((s, o) => s + Math.max(0, o.unpaid), 0))
const unpaid = computed(() => yuan(unpaidFen.value))
const selected = computed(() => tables.value.find((t) => t.id === selectedId.value) || null)
const selectedOrder = computed(() => onTableOf(selectedId.value))

// ---------- 手机："更多"那一格 ----------
// 每一行右边写现在的状态；还没取到的那一样先空着，不写成"未开班""0 瓶"。谁看得到哪一行，条件跟原来导航、工作台上的一样
const moreGroups = computed(() => {
  type Row = { key: string; name: string; val: string; alert: boolean }
  const row = (key: string, name: string, val = '', alert = false): Row => ({ key, name, val, alert })
  // 交班：过了第二天早上 6 点还没交的"12月7日 未交班"（红点）；开着的写几点谁开的（自动开的带上当时在做什么）；没有就是"未开班"
  const s = shift.value
  const overdue = !!s && !!s.overdue
  const shiftVal = !shiftLoaded.value
    ? ''
    : !s
      ? '未开班'
      : overdue
        ? `${monthDay(s.bizDate || naturalBizDate(s.openedAt))} 未交班`
        : `${clock(s.openedAt)} ${s.autoOpened ? '自动开班' : '开班'} · ${(s.openedByName || '') + (s.autoOpened ? s.autoAction || '' : '')}`
  const onShift: Row[] = [row('shift', '交班', shiftVal, overdue), row('soldout', '沽清')]
  // 记一笔：店里开通了记账就有（人人能记）
  if (has('ledger')) onShift.push(row('expense', '记一笔'))

  // 存酒：开通着写在存几瓶、几瓶即将到期（红点）；开过、现在关着的写"已停用"（点进去只读，能查能取）
  const guest: Row[] = []
  if (has('wine')) {
    const soon = wineSoon.value
    const stored = wineStored.value == null ? '' : `在存 ${wineStored.value} 瓶`
    guest.push(row('wine', '存酒', stored + (stored && soon ? ` · 即将到期 ${soon} 瓶` : ''), !!stored && soon > 0))
  } else if (wineNav.value) guest.push(row('wine', '存酒', '已停用'))

  // 经营：记账要给看账和提成；业绩、出品要给看营业数
  const biz: Row[] = []
  if (has('ledger') && view.books) biz.push(row('ledger', '记账', ledger.value ? `本月结余 ${money(ledger.value.balance)}` : ''))
  if (has('perf') && view.sales) {
    // 今天谁卖得最多（客人自己扫码点的那一行不算人）
    const top = (board.value?.staff || []).filter((x) => x.userId !== Api.SELF_ORDER && x.amount > 0).sort((a, b) => b.amount - a.amount)[0]
    biz.push(row('perf', '业绩', top ? `${top.name}最多` : ''))
  }
  if (has('output') && view.sales) biz.push(row('output', '出品', output.value ? `今天 ${output.value.quantity} 份` : ''))

  return [
    { key: 'shift', name: '当班', rows: onShift },
    { key: 'guest', name: '客人', rows: guest },
    { key: 'biz', name: '经营', rows: biz }
  ].filter((g) => g.rows.length)
})
// 名片下面那一行"本班业绩"：店里开通了业绩和提成、这台设备上又不给看营业数的人才有（算法跟平板的店员工作台一样，见 WorkStaff）
const moreStat = computed(() => {
  if (!has('perf') || view.sales) return null
  // 有没有进行中的班：本班的数回来带着班次编号，或者问"本班"回来不是空
  const onShift = !!shift.value || !!mine.value?.shiftId
  if (!onShift) return { amount: 0, sub: shiftLoaded.value ? '未开班' : '' }
  // 店主只算业绩不算提成
  const noCommission = me.owner || !!perfMine.value?.month?.owner
  const n = mine.value ? mine.value.orderCount : 0
  const c = !perfMine.value?.shift ? '' : noCommission ? ' · 不计提成' : ` · 提成 ${money(perfMine.value.shift.commission)}`
  return { amount: mine.value ? mine.value.amount : 0, sub: `${minusSign(n)}${Math.abs(n)} 单${c}` }
})

const pick = (id: number) => {
  selectedId.value = id
  error.value = ''
  detail.value = null
  if (!wide.value) sheet.value = true
  loadOrders()
}
// 做一件事（开台、撤台、清台、反结账、换桌、并台），做完重新取一遍数据。keep 为真时手机上的面板不收起来。做成了回 true。
// 做成了就算做成了：之后重新取数出了错，不当成这件事没做成（取不到的留着上一次的）
const act = async (fn: () => Promise<unknown>, keep = false) => {
  if (busy.value) return false
  busy.value = true
  error.value = ''
  errCode.value = 0
  try {
    try {
      await fn()
    } catch (e) {
      error.value = (e as ApiError).message
      errCode.value = (e as ApiError).code
      loadOrders()
      return false
    }
    await loadOrders()
    if (!wide.value && !keep) sheet.value = false
    picker.value = false
    adjusting.value = false
    return true
  } finally {
    busy.value = false
  }
}
// 开台。手机上开了台直接进点单页（减法：原来要先点"开台"、再点"点单"），不等桌台重新取完；
// 没点单就退回来，面板上是"已开台 · 还没点单"（撤台、点单），回到这一页时会重新取一遍。平板照原来：开完在右边一栏点"点单"
const open = (guests: number) =>
  act(async () => {
    const id = await Api.openTable(selectedId.value, guests)
    if (!wide.value && id) uni.navigateTo({ url: '/pages/order/index?orderId=' + id })
  }, true)
const cancel = () => act(() => Api.cancelOrder(selectedOrder.value!.id))
// 清台：已结清的单把桌腾出来
const clear = () => act(() => Api.clearOrder(selectedOrder.value!.id))
// 反结账：做完进结账页改
const reopen = async () => {
  const id = selectedOrder.value!.id
  if (await act(() => Api.reopenOrder(id), true)) uni.navigateTo({ url: '/pages/pay/index?orderId=' + id })
}
// 点单、加单。已结清的桌点"加单"也是这里：下单时后端在这张桌接一张新单
const goOrder = () => uni.navigateTo({ url: '/pages/order/index?orderId=' + selectedOrder.value!.id })
const goPay = () => uni.navigateTo({ url: '/pages/pay/index?orderId=' + selectedOrder.value!.id })
const transfer = () => {
  error.value = ''
  picker.value = true
}
// 本班还能送多少：能赠送、不是店主、岗位有每班上限的才取。面板先出来，取回来再填上；送完下次打开重新取。
// force：送的时候报了超额度，说明刚设了上限或者刚在别的单上送过，手里的权限可能还是旧的，不看它照样取一次
let quotaSeq = 0
const loadQuota = async (force = false) => {
  const n = ++quotaSeq
  if (!force) {
    giftLeft.value = null
    giftNote.value = ''
    if (!me.perms.canGift || me.owner || me.perms.giftCap == null) return
  }
  try {
    const q = await Api.getGiftQuota()
    if (n !== quotaSeq) return
    giftLeft.value = q.left
    giftNote.value = q.overdue && q.bizDate ? `${monthDay(q.bizDate)} 未交班` : ''
  } catch {
    // 取不到就不显示"本班可赠"；送的时候后端照样拦
  }
}
// 点了单上的一样酒：弹出面板，退掉或者送出（已结清的单点了没反应，TableDetail 里就不发）。
// made、backfill：它那一轮出没出品、是不是补单（退单面板写"出品后退"、"已出品 · 未出品"那一排用）
const adjust = (item: OrderItem, made: boolean, backfill: boolean) => {
  // 岗位既不能退单也不能赠送的，点了没反应
  if (!me.perms.canVoid && !me.perms.canGift) return
  error.value = ''
  adjustItem.value = item
  adjustMade.value = made
  adjustBackfill.value = backfill
  loadQuota()
  adjusting.value = true
}
// 面板上用这样酒最新的样子：每次重新取单（做完一件事、每 15 秒）都换成新的，别人刚退了、送了几份面板跟着变；
// 刚被并到别的桌上、这张单里找不到了，先用点开时的
const adjustFound = computed(() => {
  const id = adjustItem.value?.id
  if (!id) return null
  for (const b of detail.value?.batches || []) {
    const item = b.items.find((i) => i.id === id)
    if (item) return { item, batch: b }
  }
  return null
})
const adjustCur = computed(() => adjustFound.value?.item || adjustItem.value)
const adjustCurMade = computed(() => (adjustFound.value ? !!adjustFound.value.batch.made : adjustMade.value))
const adjustCurBackfill = computed(() => (adjustFound.value ? !!adjustFound.value.batch.backfill : adjustBackfill.value))
const submitAdjust = async (type: 'void' | 'gift', quantity: number, reason: string, part: AdjustPart, notMade: boolean) => {
  const id = adjustItem.value!.id
  // 后端认同一次只看哪一样、退还是送、几份、退哪种（原因、记为未出品不看）：这几样变了才换新编号。
  // 份数、退哪种是店员自己点的（面板不跟着重新取的单自动改，见 ItemAdjust 开头）：回包丢了以后再点，就是原样重发
  // 同样的份数、种类和编号，后端认出做过了原样返回，不会多退一份
  const sig = type === 'void' ? `${id}|void|${quantity}|${part}` : `${id}|gift|${quantity}`
  if (sig !== adjustSig) {
    adjustRid.fresh()
    adjustSig = sig
  }
  const requestId = adjustRid.get()
  const ok = await act(
    () => (type === 'void' ? Api.voidItem(id, quantity, reason, requestId, part, notMade) : Api.giftItem(id, quantity, reason, requestId)),
    true
  )
  // 做成了、或者同一个编号换了参数：下次换新的
  if (ok || errCode.value === Api.REQUEST_ID_REUSED) {
    adjustRid.done()
    adjustSig = ''
  }
  if (!ok && type === 'gift' && errCode.value === Api.GIFT_CAP_EXCEEDED) loadQuota(true)
}
// 已结清没清台的桌，右上角点了"存酒"：带上这张单打开新增存酒面板（酒和桌号从这张单来）。存完面板关掉，桌台不用重取
const storeWine = () => {
  const o = selectedOrder.value
  if (!o) return
  wineOrder.value = { id: o.id, tableNo: o.tableNo }
  wineStoring.value = true
}
// 换桌、并台之后，跟着这张单走到新的桌
const move = (tableId: number) => {
  const orderId = selectedOrder.value!.id
  act(async () => {
    await Api.moveOrder(orderId, tableId)
    selectedId.value = tableId
  }, true)
}
const merge = (toOrderId: number, toTableId: number) => {
  const fromId = selectedOrder.value!.id
  act(async () => {
    await Api.mergeOrder(fromId, toOrderId)
    selectedId.value = toTableId
  }, true)
}

// "这台是我自己的"（平板上才有这一行）：记在这台设备上、按账号分开记。打开就照权限给老板版，关掉回到店员版
const toggleOwn = () => {
  me.ownDevice = !me.ownDevice
}
const logout = () => {
  clearSession()
  uni.reLaunch({ url: '/pages/login/index' })
}
</script>

<template>
  <view class="bp home" :class="{ wide }">
    <!-- ============ 平板：左边的竖导航 ============ -->
    <view v-if="wide" class="rail glass">
      <view class="rail-mark silver serif">{{ me.shopName.slice(0, 1) }}</view>
      <view v-for="n in NAV" :key="n.key" class="rail-item tap" :class="{ 'is-on': tab === n.key }" @click="go(n.key)">
        <image class="nav-icon" :src="`/static/icons/${n.key}-${tab === n.key ? 'on' : 'off'}.svg`" />
        <text>{{ n.name }}</text>
      </view>
      <view class="rail-avatar serif">{{ me.nickname.slice(0, 1) }}</view>
    </view>

    <!-- ============ 标题区 ============ -->
    <view class="band" :class="{ 'is-full': tab !== 'tables' }" :style="wide ? '' : `padding-top: ${device.top}px`">
      <!-- 手机："订单"那一格的日子在下面的翻页上，这里只写店名 -->
      <text v-if="!wide && tab !== 'tables'" class="band-small" :style="device.capRight ? `padding-right: ${Math.max(0, device.capRight - 20)}px` : ''">{{ tab === 'orders' ? me.shopName : `${me.shopName} · ${today()}` }}</text>
      <!-- 手机（6.2）：桌台那一格不写大标题，直接放未结和在座 -->
      <view v-if="!wide && tab === 'tables' && me.loaded" class="hd">
        <view class="hd-main"><text class="hd-num num silver-text">¥{{ unpaid }}</text><text class="hd-lab">未结</text></view>
        <text class="hd-sub num">在座 {{ openCount }}/{{ enabled.length }} · {{ guestsIn }}人在店</text>
      </view>
      <view class="band-row">
        <!-- 手机上还没取到"我是谁"、不知道给哪一版之前，标题先空着 -->
        <text class="band-title serif">{{ wide || me.loaded ? TITLE[tab] : '' }}</text>
        <text v-if="wide" class="band-date">{{ me.shopName }} · {{ today() }}</text>
        <!-- 手机的"订单"那一格：这一天的合计写在标题右边（OrdersPanel 交出来的） -->
        <text v-if="!wide && tab === 'orders' && ordersHead.summary" class="band-sum">{{ ordersHead.summary }}</text>
      </view>
    </view>

    <!-- ============ 内容区 ============ -->
    <!-- 手机：最矮正好铺到屏幕底（标题区的高度跟着状态栏走：device.top 加小字 18、间距 4、标题 38、上面留的 18），内容少的那几格不会多出一小截能划的 -->
    <view class="panel" :class="{ 'is-full': tab !== 'tables' }" :style="wide ? '' : `min-height: calc(100vh - ${device.top + 78}px)`">
      <!-- 平板横屏：工作台 -->
      <template v-if="tab === 'work' && me.loaded">
        <WorkBoss v-if="view.sales" :wide="wide" :board="board" :orders="orders" :shift="shift" :can-shift="me.perms.canShift" :wine-soon="wineShown" :output="outputShown" :ledger="ledgerShown" :perf-on="perfOn" :owner="me.owner" :digest="has('digest')" @tables="go('tables')" @orders="goOrders" @shift="goShift" @wine="go('wine')" @output="goOutput" @ledger="go('ledger')" @pay="goPayOf" />
        <WorkStaff v-else :wide="wide" :open-count="openCount" :free-count="freeCount" :unpaid="unpaidFen" :perf-on="perfOn" :mine="mineShown" :perf="perfMineShown" :shift="shift" :can-shift="me.perms.canShift" :wine-soon="wineShown" :can-expense="has('ledger')" @tables="go('tables')" @orders="goOrders" @shift="goShift" @wine="go('wine')" @expense="expensing = true" @soldout="goSoldout" />
      </template>

      <!-- 手机：看板（能看营业数的人才有这一格）。存酒、记账点了进单独的页；赠送退单退款去"订单"那一格 -->
      <WorkBoss v-else-if="tab === 'board' && me.loaded" :wide="false" :board="board" :orders="orders" :shift="shift" :can-shift="me.perms.canShift" :wine-soon="wineShown" :output="outputShown" :ledger="ledgerShown" :perf-on="perfOn" :owner="me.owner" :digest="has('digest')" @tables="go('tables')" @shift="goShift" @wine="goWine" @ledger="goLedger" @pay="goPayOf" @log="goLog" />

      <template v-else-if="tab === 'tables'">
        <view v-if="!wide && FLTS.length" class="flts">
          <view v-for="f in FLTS" :key="f.key" class="flt tap" :class="{ 'is-on': flt === f.key }" @click="flt = flt === f.key ? 'all' : f.key">
            <text>{{ f.name }}</text><text class="flt-n num">{{ f.n }}</text>
          </view>
        </view>
        <view v-if="wide" class="card stats">
          <view class="stat">
            <view class="stat-lab"><view class="dot dot-amber"></view><text>已开台</text></view>
            <text class="stat-num serif">{{ openCount }}</text>
          </view>
          <view v-if="wide" class="stat">
            <view class="stat-lab"><text>空闲</text></view>
            <text class="stat-num serif">{{ freeCount }}</text>
          </view>
          <view class="stat">
            <view class="stat-lab"><text>未结</text></view>
            <text class="stat-num serif"><text class="money-sign">¥</text>{{ unpaid }}</text>
          </view>
        </view>

        <view class="tabs">
          <view class="tab tap" :class="{ 'is-on': activeArea === 0 }" @click="activeArea = 0"><text>全部</text><view class="tab-line"></view></view>
          <view v-for="a in areas" :key="a.id" class="tab tap" :class="{ 'is-on': activeArea === a.id }" @click="activeArea = a.id">
            <text>{{ a.name }}</text><view class="tab-line"></view>
          </view>
        </view>

        <view class="grid">
          <view
            v-for="c in shownCells"
            :key="c.table.id"
            class="tile tap"
            :class="{ 'is-open': !!c.order && !c.settled, 'is-settled': c.settled, 'is-sel': wide && c.table.id === selectedId }"
            @click="pick(c.table.id)"
          >
            <!-- 手机（6.2）：上面一行桌号和状态，下面一行应收和开了多久 -->
            <template v-if="!wide">
              <view class="tile-top">
                <text class="tile-no num">{{ c.table.no }}</text>
                <text v-if="!c.order" class="tile-st tile-st-dim">{{ areaName(c.table.areaId) }}·{{ c.table.seats }}座</text>
                <text v-else-if="c.settled" class="tile-st">待清台</text>
                <text v-else-if="c.reopened" class="tile-st is-hot">反结账</text>
                <text v-else class="tile-st">{{ c.guests }}人</text>
              </view>
              <text v-if="c.settled" class="tile-done num">已结清 {{ c.minus }}¥{{ c.amount }}</text>
              <view v-else-if="c.order" class="tile-low">
                <view class="tile-bot">
                  <text class="tile-amt num silver-text">{{ c.minus }}¥{{ c.amount }}</text>
                  <text class="tile-sub">{{ c.by }}</text>
                </view>
                <text class="tile-time num">{{ c.at }} 开台</text>
              </view>
              <text v-else class="tile-free">空台</text>
            </template>
            <text v-if="wide" class="tile-no serif">{{ c.table.no }}</text>
            <template v-if="wide && c.order">
              <view v-if="c.settled" class="tile-sub tile-paid"><view class="dot dot-green"></view><text>已结清</text></view>
              <view v-else-if="c.reopened" class="tile-sub"><text class="tg tg-red">反结账</text></view>
              <text v-else class="tile-sub">{{ c.sub }}</text>
              <text class="tile-amt serif">{{ c.minus }}<text class="money-sign">¥</text>{{ c.amount }}</text>
            </template>
            <text v-else-if="wide" class="tile-free">空闲</text>
          </view>
        </view>
      </template>

      <!-- 手机：订单（原来的今日订单页，放进了这一格） -->
      <OrdersPanel v-else-if="tab === 'orders'" embedded :start-kind="ordersKind" :tick="ordersTick" @head="onOrdersHead" />

      <!-- 手机：更多。每一行在上面算好了（moreGroups），点了哪一行在 openMore 里开 -->
      <MorePanel v-else-if="tab === 'more'" :name="me.nickname" :sub="`${me.shopName} · ${me.perms.positionName || '还没分岗位'}`" :stat="moreStat" :groups="moreGroups" @me="goMine" @stat="goMyPerf" @go="openMore" />

      <!-- 下面四格只有平板横屏有（手机上存酒、记账、业绩、我的都是从"更多"点进去的单独的页） -->
      <!-- 存酒关着（以前开过）：只读 -->
      <WinePanel v-else-if="tab === 'wine'" :wide="wide" :readonly="!has('wine')" />

      <LedgerPanel v-else-if="tab === 'ledger'" :wide="wide" />

      <PerfPanel v-else-if="tab === 'perf'" :wide="wide" />

      <template v-else-if="tab === 'mine'">
        <view class="card profile">
          <view class="profile-avatar serif">{{ me.nickname.slice(0, 1) }}</view>
          <view>
            <text class="profile-name serif">{{ me.nickname }}</text>
            <text class="profile-sub">{{ me.shopName }} · {{ me.perms.positionName || '还没分岗位' }}</text>
          </view>
        </view>
        <view class="card mine-list">
          <!-- 平板上、能看营业数或者看账和提成的人才有这一行 -->
          <view v-if="view.ownSwitch" class="mine-row tap" @click="toggleOwn">
            <text class="mine-row-name">这台是我自己的</text>
            <view class="mine-sw" :class="{ 'is-on': me.ownDevice }"><view class="mine-sw-knob"></view></view>
          </view>
          <view class="mine-row tap" @click="goPassword">
            <text class="mine-row-name">修改密码</text>
            <image class="mine-row-arrow" src="/static/icons/chevron.svg" />
          </view>
        </view>
        <view class="btn btn-ghost tap logout" @click="logout">退出登录</view>
        <view class="brand-foot">
          <image class="brand-foot-logo" src="/static/brand/logo-small.svg" />
          <text class="brand-foot-slogan">{{ BRAND.sloganParts.join(' ') }}</text>
        </view>
      </template>
    </view>

    <!-- ============ 平板：右边一整栏 ============ -->
    <view v-if="wide && tab === 'tables'" class="side card">
      <TableDetail :wide="true" :table="selected" :area-name="selected ? areaName(selected.areaId) : ''" :order="selectedOrder" :detail="detail" :now="now" :busy="busy" :error="picker || adjusting ? '' : error" @open="open" @cancel="cancel" @order="goOrder" @transfer="transfer" @pay="goPay" @adjust="adjust" @clear="clear" @reopen="reopen" @wine="storeWine" />
    </view>

    <!-- ============ 手机：底部悬浮的导航 ============ -->
    <!-- 格数定死：桌台、订单、更多；能看营业数的人前面多一格"看板"。还没取到"我是谁"、不知道是三格还是四格之前不出 -->
    <template v-if="!wide">
      <!-- 顶上状态栏后面垫一层：内容往上划到这里就盖住，不从时间、电量底下穿过去（网页版没有状态栏，不垫） -->
      <view v-if="device.top > 14" class="top-fade" :style="`height: ${device.top}px; background: linear-gradient(180deg, #060609 0, #060609 ${device.top - 14}px, rgba(9, 9, 10, 0) ${device.top}px)`"></view>
      <!-- 导航后面垫一层：上面一段渐隐（内容划到导航跟前就淡掉），导航两边和下面是实的（不再露出半行字，也点不到底下的东西） -->
      <view class="nav-fade"></view>
      <view class="nav-floor"></view>
      <view v-if="me.loaded" class="nav glass">
        <view v-for="n in NAV" :key="n.key" class="nav-item tap" :class="{ 'is-on': tab === n.key }" @click="tapNav(n.key)">
          <view v-if="tab === n.key" class="nav-dot"></view>
          <text>{{ n.name }}</text>
        </view>
      </view>
    </template>

    <!-- ============ 手机：从底部滑出的详情 ============ -->
    <template v-if="!wide">
      <view class="mask" :class="{ 'is-open': sheet }" @click="sheet = false"></view>
      <view class="sheet card is-fit" :class="{ 'is-open': sheet }">
        <view class="sheet-bar"></view>
        <TableDetail :table="selected" :area-name="selected ? areaName(selected.areaId) : ''" :order="selectedOrder" :detail="detail" :now="now" :busy="busy" :error="picker || adjusting ? '' : error" @open="open" @cancel="cancel" @order="goOrder" @transfer="transfer" @pay="goPay" @adjust="adjust" @clear="clear" @reopen="reopen" @wine="storeWine" />
      </view>
    </template>

    <!-- ============ 换桌、并台时选桌 ============ -->
    <!-- ============ 点了一样酒：退单或赠送 ============ -->
    <ItemAdjust
      :show="adjusting"
      :wide="wide"
      :item="adjustCur"
      :busy="busy"
      :error="adjusting ? error : ''"
      :can-void="me.perms.canVoid"
      :can-gift="me.perms.canGift"
      :gift-left="giftLeft"
      :gift-note="giftNote"
      :made="adjustCurMade"
      :backfill="adjustCurBackfill"
      @close="adjusting = false"
      @submit="submitAdjust"
    />

    <!-- ============ 记一笔开销：平板从店员工作台点，手机从"更多"里点。记完"更多"里记账那一行的结余跟着重取 ============ -->
    <ExpenseSheet :show="expensing" :wide="wide" :list-mine="true" @close="expensing = false" @done="loadWork" />

    <TablePicker :show="picker" :wide="wide" :from-no="selected ? selected.no : ''" :cells="pickCells" :busy="busy" :error="picker ? error : ''" @close="picker = false" @move="move" @merge="merge" />

    <!-- ============ 已结清没清台的桌：在这张单上存酒 ============ -->
    <WineStore :show="wineStoring" :wide="wide" :order-id="wineOrder ? wineOrder.id : 0" :table-no="wineOrder ? wineOrder.tableNo : ''" @close="wineStoring = false" @done="wineStoring = false" />
  </view>
</template>

<style>
/* ---------- 手机竖屏 ---------- */
.band {
  padding: 14px 20px 0;
}
.band-small {
  display: block;
  font-size: 13px;
  line-height: 18px;
  color: var(--mute);
  /* 店名长的时候不换行、放不下用省略号（小程序上右边还要给微信的胶囊让位置，见 utils/device.ts 的 capRight） */
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.band-row {
  margin-top: 4px;
  display: flex;
  align-items: center;
}
.band-title {
  font-size: 30px;
  line-height: 38px;
  font-weight: 600;
  letter-spacing: 0.08em;
  color: #fff;
}
.band-date {
  margin-left: 16px;
  font-size: 14px;
  color: var(--mute);
}
/* 手机的"订单"那一格：这一天的合计，靠右、跟标题的字脚对齐（小程序上微信的胶囊在它上面，够不着） */
.band-sum {
  margin-left: auto;
  padding-left: 12px;
  align-self: flex-end;
  padding-bottom: 6px;
  font-size: 14px;
  line-height: 20px;
  color: var(--mute);
  white-space: nowrap;
}
/* 桌台面板有多少内容就多高：.sheet.is-fit 在 App.vue（几块面板共用），里面的排法见 TableDetail 的 is-fit */
/* 最下面留的空：导航的上沿离屏幕底 82，再往上 32 是渐隐（nav-fade），划到底时最后一张卡片停在渐隐的上面 */
.panel {
  margin-top: 18px;
  min-height: calc(100vh - 110px);
  padding: 16px 16px calc(114px + env(safe-area-inset-bottom));
  border-radius: 22px 22px 0 0;
  background: var(--surf);
}
.stats {
  padding: 14px 18px;
  display: flex;
}
.stat {
  flex: 1;
}
.stat-lab {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 12px;
  line-height: 16px;
  letter-spacing: 0.06em;
  color: var(--mute);
}
.stat-num {
  display: block;
  margin-top: 5px;
  font-size: 22px;
  line-height: 28px;
  font-weight: 600;
  color: var(--txt);
}
.tabs {
  margin-top: 8px;
  height: 46px;
  display: flex;
  align-items: center;
  gap: 28px;
  padding: 0 6px;
}
.tab {
  position: relative;
  height: 46px;
  display: flex;
  align-items: center;
  font-size: 16px;
  color: var(--mute);
}
.tab.is-on {
  font-weight: 600;
  color: #fff;
}
.tab-line {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 6px;
  height: 2px;
  border-radius: 1px;
  background: transparent;
}
.tab.is-on .tab-line {
  background: linear-gradient(90deg, #ffffff, #9a9ca5);
}
.grid {
  margin-top: 6px;
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 10px;
}
.tile {
  height: 108px;
  border-radius: 18px;
  background: #18181b;
  border: 0.5px solid var(--hair);
  padding: 13px 14px;
  display: flex;
  flex-direction: column;
}
.tile-no {
  font-size: 22px;
  line-height: 26px;
  font-weight: 600;
  color: var(--txt2);
}
.tile-free {
  margin-top: auto;
  font-size: 12px;
  line-height: 16px;
  color: var(--mute);
}
.tile.is-open {
  background: linear-gradient(180deg, rgba(207, 214, 230, 0.24) 0%, rgba(207, 214, 230, 0.07) 100%);
  border-color: rgba(207, 214, 230, 0.55);
}
.tile.is-open .tile-no {
  color: #fff;
}
/* 已结清还没清台：绿色的一层，写"已结清"和应收 */
.tile.is-settled {
  background: linear-gradient(180deg, rgba(207, 214, 230, 0.2) 0%, rgba(207, 214, 230, 0.06) 100%);
  border-color: rgba(207, 214, 230, 0.5);
}
.tile.is-settled .tile-no {
  color: #fff;
}
.tile-paid {
  display: flex;
  align-items: center;
  gap: 6px;
  color: var(--green);
}
.tile-sub .tg {
  height: 18px;
  line-height: 18px;
  padding: 0 7px;
  font-size: 10px;
}
.tile-sub {
  margin-top: 3px;
  font-size: 12px;
  line-height: 16px;
  color: rgba(255, 255, 255, 0.62);
}
.tile-amt {
  margin-top: auto;
  font-size: 18px;
  line-height: 22px;
  font-weight: 600;
  color: #fff;
}
.tile.is-sel {
  box-shadow: 0 0 0 2px #f3f4f8;
}

/* "我的"那一格（现在只有平板横屏有）的样式 profile、mine-、logout、brand-foot 在 App.vue：手机上"更多"的名片和"我的"页也用 */

/* 底部悬浮的导航 */
.nav {
  position: fixed;
  left: 50%;
  bottom: calc(18px + env(safe-area-inset-bottom));
  transform: translateX(-50%);
  height: 64px;
  padding: 0 8px;
  border-radius: 32px;
  display: flex;
  align-items: center;
  gap: 4px;
  z-index: 5;
}
.nav-item {
  width: 76px;
  height: 50px;
  border-radius: 25px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  font-size: 11px;
  line-height: 14px;
  color: var(--mute);
}
/* 最多四格（看板、桌台、订单、更多）。很窄的屏（宽不到 350）每格窄一点，一排放得下 */
@media (max-width: 350px) {
  .nav-item {
    width: 68px;
  }
}
.nav-item.is-on {
  background: rgba(255, 255, 255, 0.12);
  font-weight: 600;
  color: #fff;
}
.nav-icon {
  width: 24px;
  height: 24px;
  display: block;
}
/*
 * 导航后面垫的一层（手机才有）：导航是悬浮的，原来内容从它后面、两边、下面露出来。
 * nav-floor：从屏幕底到导航的上沿是实的（面板的底色），盖住内容，也挡住点击；
 * nav-fade：再往上 32 是渐隐，内容划到导航跟前就淡掉（不挡点击）。两层都在内容上面、导航下面
 */
.nav-floor {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  height: calc(82px + env(safe-area-inset-bottom));
  background: var(--surf);
  z-index: 4;
}
.nav-fade {
  position: fixed;
  left: 0;
  right: 0;
  /* 跟 nav-floor 叠 1px，两层中间不留缝 */
  bottom: calc(81px + env(safe-area-inset-bottom));
  height: 33px;
  background: linear-gradient(180deg, rgba(20, 20, 22, 0) 0%, #0f0f14 100%);
  pointer-events: none;
  z-index: 4;
}
/* 顶上状态栏后面垫的一层（高度和渐变写在模板里，跟着状态栏的高度走）：页面的底色，最下面 14 淡出 */
.top-fade {
  position: fixed;
  left: 0;
  right: 0;
  top: 0;
  pointer-events: none;
  z-index: 4;
}

/* ---------- 平板横屏 ---------- */
.rail {
  position: fixed;
  left: 16px;
  top: 16px;
  bottom: 16px;
  width: 76px;
  border-radius: 26px;
  padding: 16px 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  z-index: 5;
}
.rail-mark {
  width: 44px;
  height: 44px;
  border-radius: 14px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 20px;
  font-weight: 700;
  margin-bottom: 14px;
}
.rail-item {
  width: 60px;
  height: 60px;
  border-radius: 18px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4px;
  font-size: 11px;
  line-height: 14px;
  color: var(--mute);
}
.rail-item.is-on {
  background: rgba(255, 255, 255, 0.12);
  font-weight: 600;
  color: #fff;
}
.rail-avatar {
  margin-top: auto;
  width: 44px;
  height: 44px;
  border-radius: 22px;
  background: rgba(255, 255, 255, 0.08);
  border: 0.5px solid var(--hair);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 16px;
  font-weight: 600;
}
.wide .band {
  margin: 0 432px 0 116px;
  padding: 16px 0 0;
  height: 80px;
}
.wide .band-row {
  margin-top: 0;
  height: 64px;
}
/* 工作台和"我的"没有右边那一栏，内容铺到右边 */
.wide .band.is-full,
.wide .panel.is-full {
  margin-right: 24px;
}
.wide .panel {
  margin: 0 432px 0 116px;
  min-height: 0;
  padding: 0 0 24px;
  border-radius: 0;
  background: transparent;
}
.wide .stats {
  height: 80px;
  padding: 0 22px;
  align-items: center;
}
.wide .grid {
  grid-template-columns: repeat(4, 1fr);
  gap: 12px;
}
.wide .tile {
  height: 120px;
  padding: 14px;
}
.wide .profile,
.wide .mine-list,
.wide .logout {
  max-width: 420px;
}
.wide .brand-foot {
  max-width: 420px;
}
.side {
  position: fixed;
  right: 16px;
  top: 16px;
  bottom: 16px;
  width: 400px;
  border-radius: 24px;
  padding: 26px 24px 24px;
  display: flex;
  flex-direction: column;
}

/* ================= 手机：6.2 黑红银的排法（平板横屏不走这里） ================= */
/* 顶上一抹绯烟：只是气氛，不挡点击 */
.vapor {
  position: fixed;
  left: 0;
  right: 0;
  top: 0;
  height: 220px;
  pointer-events: none;
  background: radial-gradient(ellipse 80% 55% at 50% -12%, rgba(196, 37, 61, 0.2), transparent 72%);
  z-index: 0;
}
.home:not(.wide) .band,
.home:not(.wide) .panel {
  position: relative;
  z-index: 1;
}
.home:not(.wide) .band {
  padding: 8px 20px 0;
}
/* 跟底栏重复的大标题不要了；小字那一行留着（店名、日子） */
.home:not(.wide) .band-title {
  display: none;
}
.home:not(.wide) .band-row {
  margin-top: 0;
  min-height: 0;
}
.home:not(.wide) .band-small {
  font-size: 11px;
  line-height: 16px;
}
.hd {
  margin-top: 6px;
}
.hd-main {
  display: flex;
  align-items: baseline;
  gap: 8px;
}
.hd-num {
  font-size: 26px;
  line-height: 30px;
  font-weight: 500;
}
.hd-lab,
.hd-sub {
  font-size: 11px;
  line-height: 16px;
  color: var(--mute);
}
.hd-sub {
  display: block;
  margin-top: 4px;
}
.home:not(.wide) .panel {
  margin-top: 8px;
  padding: 4px 20px calc(114px + env(safe-area-inset-bottom));
  border-radius: 0;
  background: transparent;
}
.flts {
  display: flex;
  gap: 6px;
  padding-bottom: 6px;
}
.flt {
  height: 24px;
  padding: 0 10px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 10px;
  color: var(--mute);
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.08);
}
.flt.is-on {
  background: var(--silver);
  border-color: var(--silver);
  color: #060609;
  font-weight: 600;
}
.home:not(.wide) .tabs {
  margin-top: 4px;
  height: 34px;
  gap: 16px;
  padding: 0;
  border-bottom: 0.5px solid rgba(255, 255, 255, 0.06);
}
.home:not(.wide) .tab {
  height: 34px;
  font-size: 12px;
  color: #6a6e80;
}
.home:not(.wide) .tab.is-on {
  color: var(--txt);
}
.home:not(.wide) .tab-line {
  bottom: 0;
  height: 1px;
}
.home:not(.wide) .tab.is-on .tab-line {
  background: var(--crimson);
}
.home:not(.wide) .grid {
  margin-top: 14px;
  grid-template-columns: repeat(2, 1fr);
}
.home:not(.wide) .tile {
  height: 112px;
  padding: 14px;
  justify-content: space-between;
  background: #0b0b0f;
  border: 0.5px solid rgba(255, 255, 255, 0.06);
}
.home:not(.wide) .tile.is-open {
  background: linear-gradient(165deg, rgba(28, 28, 36, 0.86) 0%, rgba(15, 15, 20, 0.94) 100%);
  border-color: rgba(255, 255, 255, 0.08);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.05);
}
.home:not(.wide) .tile.is-settled {
  background: #101016;
  border: 0.5px dashed rgba(255, 255, 255, 0.16);
}
.tile-top,
.tile-bot {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 6px;
}
.home:not(.wide) .tile-no {
  font-size: 16px;
  line-height: 20px;
  font-weight: 500;
  color: var(--mute);
}
.home:not(.wide) .tile.is-open .tile-no {
  font-weight: 600;
  color: var(--txt);
}
.home:not(.wide) .tile.is-settled .tile-no {
  color: var(--platinum);
}
.tile-st {
  font-size: 10px;
  color: var(--mute);
}
.tile-st-dim {
  color: #525668;
}
.tile-st.is-hot {
  color: var(--red);
  font-weight: 600;
}
.home:not(.wide) .tile-amt {
  margin-top: 0;
  font-size: 17px;
  line-height: 22px;
  font-weight: 500;
  color: var(--platinum);
}
.home:not(.wide) .tile-sub {
  margin-top: 0;
  font-size: 10px;
  color: #6a6e80;
}
.home:not(.wide) .tile-free {
  margin-top: 0;
  font-size: 11px;
  color: #525668;
}
/* 底部导航：一条胶囊，选中那一格银底黑字带一个红点 */
.home:not(.wide) .nav {
  left: 20px;
  right: 20px;
  transform: none;
  bottom: calc(16px + env(safe-area-inset-bottom));
  height: 48px;
  padding: 6px;
  gap: 0;
  border-radius: 24px;
  background: rgba(16, 16, 22, 0.86);
  border: 0.5px solid rgba(255, 255, 255, 0.11);
  box-shadow: 0 14px 36px rgba(0, 0, 0, 0.72);
}
.home:not(.wide) .nav-item {
  flex: 1;
  width: auto;
  height: 36px;
  border-radius: 18px;
  flex-direction: row;
  gap: 6px;
  font-size: 12px;
}
.home:not(.wide) .nav-item.is-on {
  background: var(--silver);
  color: #060609;
}
.nav-dot {
  width: 6px;
  height: 6px;
  border-radius: 3px;
  background: var(--crimson);
}
.home:not(.wide) .nav-floor {
  height: calc(64px + env(safe-area-inset-bottom));
  background: #060609;
}
.home:not(.wide) .nav-fade {
  bottom: calc(63px + env(safe-area-inset-bottom));
  background: linear-gradient(180deg, rgba(6, 6, 9, 0) 0%, #060609 100%);
}

/* ---- 6.2 第三遍：照量出来的数对齐 ---- */
.home:not(.wide) .band {
  padding: 4px 20px 0;
}
.hd {
  margin-top: 0;
}
.hd-num {
  line-height: 26px;
}
.hd-lab {
  line-height: 16.5px;
}
.hd-sub {
  margin-top: 5px;
  line-height: 16.5px;
}
.home:not(.wide) .panel {
  margin-top: 8px;
  padding: 0 0 calc(114px + env(safe-area-inset-bottom));
}
.flts {
  padding: 0 20px 6px;
}
.flt {
  height: 23px;
  border: 0;
  border-radius: 12px;
  line-height: 15px;
  color: #b4b8c7;
}
.home:not(.wide) .tabs {
  margin-top: 0;
  height: 42px;
  padding: 10px 20px 8px;
  align-items: flex-start;
  border-bottom: 1px solid rgba(255, 255, 255, 0.06);
}
.home:not(.wide) .tab {
  height: 23px;
  line-height: 16px;
  align-items: flex-start;
}
.home:not(.wide) .tab-line {
  bottom: 0;
}
.home:not(.wide) .grid {
  margin-top: 0;
  padding: 14px 20px 0;
}
.home:not(.wide) .tile {
  border-width: 1px;
}
.home:not(.wide) .tile-no {
  line-height: 24px;
}
.tile-st {
  line-height: 15px;
}
.home:not(.wide) .tile-amt {
  line-height: 25.5px;
  color: var(--txt);
}
.home:not(.wide) .tile-sub {
  line-height: 15px;
}
.tile-time {
  display: block;
  margin-top: 4px;
  font-size: 10px;
  line-height: 15px;
  color: #525668;
}
.tile-done {
  font-size: 11px;
  line-height: 16.5px;
  color: var(--mute);
}
.home:not(.wide) .tile-free {
  line-height: 16.5px;
}
.home:not(.wide) .nav {
  height: 46px;
  padding: 6px;
  border-width: 1px;
  border-radius: 23px;
}
.home:not(.wide) .nav-item {
  height: 32px;
  border-radius: 16px;
  line-height: 16px;
}
.hd-sub {
  margin-top: 4px;
}
.tile-top {
  align-items: center;
}
/* 6.2：桌台面板照原型，没有顶上那条小横杠，底边不留白（底下那一条自己带底色） */
.home:not(.wide) .sheet.is-fit {
  padding-bottom: 0;
  border-top-width: 1px;
}
.home:not(.wide) .sheet.is-fit .sheet-bar {
  display: none;
}
</style>
