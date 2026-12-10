<!--
  老板的工作台：今天收了多少（可以切到本周、本月）、要处理的事、每个店员的业绩、钱是怎么收进来的、今天送了退了多少。
  谁看到这一版：能看营业数的人，在手机上，或者在点开了"这台是我自己的"的平板上（utils/session.ts 的 view.sales）。吧台的公用平板上先给店员版。
  首页只放最要紧的几个数。今天、本周、本月都按营业日算（后端算好的）：过了半夜还没交班的，还算开班那一天。
  店员业绩：店里开通了"业绩和提成"才有这一块；没开通的店，"今日订单"挪到"收款方式"标题的右边。
  今日支出、今日结余：能看账和提成、店里又开通了记账才有（主页这时才取、才传进来）。负数的负号放在 ¥ 前面。
    今日结余下面一行小字"含固定开销 ¥2,200"：今天摊到的房租、工资、水电这些（ledger.today.fixed），摊了才有。
    待办里"11 月固定开销未填写"看后端算好的 needFixed（没自己填、开始用以后的月份），只给店主；沿用着以前的数的，副标题写"暂按 10 月的数算"。
  走势每个钟头一根小柱子，最右边是现在，从今天最早那一班开班的钟头画起，今天还没开过班就不画。不用图表库，小程序和 App 上都一样。
    不到 12 个钟头的，前面用空的补齐到 12 根；超过 12 个钟头的（比如忘了交班、拖到了第二天）全画出来，柱子变细，前一晚营业的钟头不会被挤掉。
  待办最上面：过了第二天早上 6 点还没交班的，一条"11月29日 未交班"，点了进交班页。
  反结账中的单（改账还没改完的）一张一行"A5 反结账"，红点，点了直接进它的结账页：已经清了台的不在桌台上，桌台页里找不到它。
  "未结"只算平常没收齐的桌（只把还差的钱加起来），点了去桌台。
  待办里原来还有"待出品 N 桌"，2026-12-09 取消了"待出品"（下单就算交给吧台），拿掉了。
  最下面是本班：开班人人能点；有班时有交班权限的点"交班"，没有的（能看营业数才看得到这一版）点"交班记录"，都进交班页。
  今天送了、退了多少那一张卡片（整改 D）：
    赠送只算手动送的、扣掉送了又退的（那杯算退单）；按预设优惠送的算在下面的"优惠"里。
    退单全算，份数下面再一行"出品后 1 份"；有出品后退的，卡片下面一人一行"出品后退 · 小周　1 份　¥68"（红点，记在动手退的人头上）。
    赠送、退单、退款三格点了进今日订单对应的那一段（退单格进"退单"）。
    开通了预设优惠、今天用过的，最下面一行"优惠　5 次　¥96"，点开看每一条（PromoUsageSheet，能切本周、本月）。
  店员业绩里客人自己扫码点的那一行叫"客人自助"（后端给的名字），头像写"客"，排最后。

  手机上叫"看板"（2026-12-08 新导航，照 界面稿/减法稿-新导航-2026-12-08 改的；平板横屏还是上面说的工作台，模板里 v-if="wide" 那一半一个字没动）：
    一屏只放钱和待办，别的收起来。每个数怎么算、谁看得到，跟上面说的一样，只是放的地方变了：
    钱：一张卡片，实收（今天、本周、本月）、跟上周比、走势（压矮了一半），最下面一行今日支出、今日结余和"记账"，点了进记账页。
    待办：紧跟在钱下面，行和字都没变。
    小结：只露第一句，点开看全文（DigestCard 的 fold）。
    最下面一张卡片两行：
      赠送 退单 退款（三个钱数；有出品后退的，"退单"前面一个红点），点开是原来那一块：份数、出品后退一人一行、优惠；
        里面三格点了去"订单"那一格对应的那一段（log），"优惠"点开优惠用量。
      收款方式（一条细的比例条），点开看每种收了多少；今天还没有收款就写那一句、不能点。
    今日订单（底下的"订单"）、店员业绩和出品和本班（"更多"里的业绩、出品、交班）不在这一页了。
-->
<script setup lang="ts">
import { computed, ref } from 'vue'
import { SELF_ORDER } from '@/api/bar'
import type { BossBoard, LedgerSummary, Order, OutputBoard, Shift } from '@/api/bar'
import DigestCard from '@/components/DigestCard.vue'
import PromoUsageSheet from '@/components/PromoUsageSheet.vue'
import { me, naturalBizDate } from '@/utils/session'
import { clock, METHOD_NAMES, METHOD_TONES, minusSign, money, monthDay, weekday, yuan } from '@/utils/format'

const props = defineProps<{
  wide: boolean
  board: BossBoard | null
  /** 桌台上的单：进行中的、已结清还没清台的、反结账中不占桌的 */
  orders: Order[]
  /** 现在进行中的班，没有就是空 */
  shift: Shift | null
  /** 这个人的岗位能不能交班 */
  canShift: boolean
  wineSoon: number
  /** 今天出了多少份。店里没开通出品数量统计就是空 */
  output: OutputBoard | null
  /** 这个月的账，带今天的支出和结余。没开通记账、这台设备上不给看账和提成就是空 */
  ledger: LedgerSummary | null
  /** 店里开通了业绩和提成：才有"店员业绩"那一块 */
  perfOn: boolean
  /** 是不是店主：固定开销只有店主能填 */
  owner: boolean
  /** 店里开通了每日经营小结 */
  digest: boolean
}>()
const emit = defineEmits<{
  (e: 'tables'): void
  (e: 'orders'): void
  (e: 'shift'): void
  (e: 'wine'): void
  (e: 'output'): void
  (e: 'ledger'): void
  (e: 'pay', orderId: number): void
  /** 手机：点了赠送、退单、退款那一格，去"订单"那一格对应的那一段 */
  (e: 'log', kind: 'gift' | 'void' | 'refund'): void
}>()

const PERIODS = [
  { key: 'today', name: '今天' },
  { key: 'week', name: '本周' },
  { key: 'month', name: '本月' }
] as const
const period = ref<'today' | 'week' | 'month'>('today')
const amount = computed(() => (props.board ? props.board[period.value] : 0))

// 跟上周同一天比（只比到上周的这个钟点）。上周那天没有数就不比；今天实收是负的（退前些天的钱比今天收的还多）也不比：
// 比出来是"−14175%"这种数，没有意义（收尾时补，跟每日小结一个做法）。星期几看今天的营业日
const compare = computed(() => {
  const b = props.board
  if (!b || period.value !== 'today' || b.lastWeekSameTime <= 0 || b.today < 0) return null
  const pct = Math.round(((b.today - b.lastWeekSameTime) / b.lastWeekSameTime) * 100)
  const day = b.bizDate ? weekday(b.bizDate) : '一二三四五六日'[(b.weekday || 1) - 1]
  return { text: `较上周${day} ${pct >= 0 ? '+' : '−'}${Math.abs(pct)}%`, up: pct >= 0 }
})
// 每个钟头一根柱子，最右边一根是现在这个钟头，从今天最早那一班开班的钟头画起（后端给的就是这一段，最多 48 个钟头）。
// 不到 12 个钟头的，前面用空的补齐到 12 根，柱子不会太粗；超过 12 个钟头的全画出来，柱子变细（is-dense），不丢开头那几个钟头。
// 今天还没开过班、还没收到钱就不画
const MIN_BARS = 12
/** 最高的那根柱子多高：平板 56；手机的看板上压矮一半，30 */
const barMax = computed(() => (props.wide ? 56 : 30))
const bars = computed(() => {
  const b = props.board
  if (!b || b.dayStart == null || !b.hourly?.some((v) => v !== 0)) return null
  const n = Math.max(MIN_BARS, b.hourly.length)
  const list = [...Array(n - b.hourly.length).fill(0), ...b.hourly]
  const max = Math.max(...list, 1)
  // 最左边一根是几点：补了空柱子的往前推，没补的就是开班那个钟头
  const startHour = (((new Date(b.dayStart).getHours() + b.hourly.length - n) % 24) + 24) % 24
  return {
    list: list.map((v, i) => ({ key: i, h: Math.max(3, Math.round((Math.max(0, v) / max) * barMax.value)), last: i === list.length - 1 })),
    start: `${String(startHour).padStart(2, '0')}:00`,
    dense: n > MIN_BARS
  }
})
// 本班：18:00 开班 · 小周；自动开的：20:03 自动开班 · 阿杰开台
const shiftTitle = computed(() => (props.shift ? `${clock(props.shift.openedAt)} ${props.shift.autoOpened ? '自动开班' : '开班'}` : ''))
const shiftWho = computed(() => (props.shift ? (props.shift.openedByName || '') + (props.shift.autoOpened ? props.shift.autoAction || '' : '') : ''))
const shiftBtn = computed(() => (!props.shift ? '开班' : props.canShift ? '交班' : '交班记录'))
// 待办：过了第二天早上 6 点还没交班、反结账中的单、还没结的桌、存酒即将到期、固定开销没填
const overdue = computed(() => !!props.shift && !!props.shift.overdue)
const overdueTitle = computed(() => (props.shift ? `${monthDay(props.shift.bizDate || naturalBizDate(props.shift.openedAt))} 未交班` : ''))
// 未结：平常进行中、还差钱的桌。反结账中的不算在这里，下面一张一行单独列
const unpaidOrders = computed(() => props.orders.filter((o) => o.status === 0 && !o.reopened && o.unpaid > 0))
const unpaidSum = computed(() => unpaidOrders.value.reduce((s, o) => s + o.unpaid, 0))
// 反结账中（改账没改完，不差钱也算）：A5 反结账，下面小字还差多少或多收多少
const reopenRows = computed(() =>
  props.orders
    .filter((o) => o.status === 0 && o.reopened)
    .map((o) => ({ id: o.id, title: `${o.tableNo} 反结账`, sub: o.unpaid > 0 ? `还差 ¥${yuan(o.unpaid)}` : o.unpaid < 0 ? `多收 ¥${yuan(-o.unpaid)}` : '' }))
)
// 这个月的固定开销（房租、工资、水电）要提醒店主去填：没自己填的、开始用以后的月份（后端算好的 needFixed）
const needFixed = computed(() => !!props.ledger && !!props.ledger.needFixed && props.owner)
const fixedMonth = computed(() => (props.ledger ? Number(props.ledger.month.split('-')[1]) : 0))
// 没填、正沿用以前填的数：暂按 10 月的数算（不是同一年的带上年份）
const fixedSub = computed(() => {
  const from = props.ledger?.fixedFrom
  if (!from || !props.ledger) return '房租、工资、水电'
  const [y, m] = from.split('-').map(Number)
  return `暂按 ${y === Number(props.ledger.month.split('-')[0]) ? '' : y + ' 年 '}${m} 月的数算`
})
const todoCount = computed(
  () =>
    (overdue.value ? 1 : 0) +
    reopenRows.value.length +
    (unpaidOrders.value.length ? 1 : 0) +
    (props.wineSoon ? 1 : 0) +
    (needFixed.value ? 1 : 0)
)
// 桌号去重：同一个桌号只写一次（"A3、A3"写成"A3"），桌数也按桌号数
const distinctNos = (list: Order[]) => Array.from(new Set(list.map((o) => o.tableNo)))
const tableNos = (list: Order[]) => {
  const nos = distinctNos(list)
  return nos.length > 4 ? nos.slice(0, 4).join('、') + ' 等' : nos.join('、')
}
const methods = computed(() => {
  const list = (props.board?.methods || []).filter((m) => m.amount > 0)
  const total = list.reduce((s, m) => s + m.amount, 0)
  // 点缀色各管一个意思：绿微信、蓝支付宝、琥珀现金、紫团购券
  return list.map((m) => ({ key: m.method, name: METHOD_NAMES[m.method], tone: METHOD_TONES[m.method], money: yuan(m.amount), grow: Math.max(1, Math.round((m.amount / total) * 1000)) }))
})
// 店员业绩：今天反结账冲掉了以前结的单，业绩、单数会是负的，写成 −¥122.40、−1 单（负号在 ¥ 前面）。
// 客人自己扫码点的那一行（"客人自助"）头像写"客"
const staff = computed(() =>
  (props.board?.staff || []).map((s) => ({
    ...s,
    minus: minusSign(s.amount),
    money: yuan(Math.abs(s.amount)),
    count: minusSign(s.orderCount) + Math.abs(s.orderCount),
    initial: s.userId === SELF_ORDER ? '客' : (s.name || '?').slice(0, 1)
  }))
)
// 几份、几次这类数，负数也用"−"（送在上一班、退在今天这一班，赠送会是 −1 份）
const count = (n: number) => minusSign(n) + Math.abs(n)

// ---------- 送了、退了、优惠 ----------
// 退单格份数下面再一行"出品后 1 份"（没有出品后退就没有这一行）。
// 写成一行"3 份 · 出品后 1 份"在手机上一格放不下，会从"1"和"份"中间折开，所以另起一行
const voidMade = computed(() => {
  const made = props.board?.voidMadeCount || 0
  return made ? `出品后 ${count(made)} 份` : ''
})
// 今天谁出品后退了几份、多少钱，一人一行（后端排好了：多的在前）
const voidMadeRows = computed(() =>
  (props.board?.voidMadeBy || []).map((v) => ({ key: v.userId, name: v.name || '', count: `${count(v.count)} 份`, money: money(v.amount) }))
)
// 预设优惠：开通了、今天用过才有这一行
const promoShown = computed(() => {
  const b = props.board
  return !!b && me.modules.includes('promo') && (!!b.promoCount || !!b.promoAmount)
})
const usageOpen = ref(false)
// 手机的看板：点开的两块面板（赠送退单退款、收款方式）
const lossOpen = ref(false)
const methodsOpen = ref(false)
// 赠送、退单、退款三格：进今日订单对应的那一段。平板进今日订单页；手机收起面板，交给首页切到"订单"那一格
const goLog = (kind: 'gift' | 'void' | 'refund') => {
  if (props.wide) return uni.navigateTo({ url: '/pages/orders/index?kind=' + kind })
  lossOpen.value = false
  emit('log', kind)
}
// 手机：面板里点"优惠"，收起这一块、打开优惠用量
const openUsage = () => {
  lossOpen.value = false
  usageOpen.value = true
}
// 今天的出品：一句话带过，点进去看排行
const outputSub = computed(() => {
  const o = props.output
  if (!o || !o.quantity) return '今天还没有出品'
  return `${o.products[0].name}最多${o.giftQuantity ? ' · 赠送 ' + o.giftQuantity + ' 份' : ''}`
})
</script>

<template>
  <!-- ============ 平板横屏：工作台（原来的样子，没动） ============ -->
  <view v-if="wide" class="wk" :class="{ wide }">
    <view class="wk-main-col">
      <!-- 实收 -->
      <view class="card wb-income">
        <view class="wb-income-head">
          <text class="lab">实收</text>
          <view class="wb-periods">
            <view v-for="p in PERIODS" :key="p.key" class="wb-period tap" :class="{ 'is-on': period === p.key }" @click="period = p.key">{{ p.name }}</view>
          </view>
        </view>
        <!-- 今天只退了以前收的钱时是负数：−¥20 -->
        <view class="serif wk-big"><text v-if="amount < 0" class="silver-text wk-big-num">−</text><text class="wk-big-yen">¥</text><text class="silver-text wk-big-num">{{ yuan(Math.abs(amount)) }}</text></view>
        <text v-if="compare" class="wb-compare" :class="{ 'is-up': compare.up }">{{ compare.text }}</text>
        <text v-else-if="period === 'today' && board" class="wb-compare">{{ board.orderCount }} 单</text>
        <template v-if="period === 'today' && bars">
          <view class="wb-bars" :class="{ 'is-dense': bars.dense }">
            <view v-for="b in bars.list" :key="b.key" class="wb-bar" :class="{ 'is-last': b.last }" :style="`height: ${b.h}px`"></view>
          </view>
          <view class="wb-bars-foot"><text>{{ bars.start }}</text><text>现在</text></view>
        </template>
      </view>

      <!-- 今天花了多少、还剩多少（开通了记账才有）。今天摊了房租工资这些的，结余下面写一行"含固定开销 ¥2,200" -->
      <view v-if="ledger && ledger.today" class="wb-ledger tap" @click="emit('ledger')">
        <view class="card wb-ledger-cell">
          <view class="wb-ledger-lab"><view class="dot dot-red"></view><text>今日支出</text></view>
          <text class="wb-ledger-num serif">{{ minusSign(ledger.today.expense) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(ledger.today.expense)) }}</text>
        </view>
        <view class="card wb-ledger-cell">
          <view class="wb-ledger-lab"><view class="dot dot-green"></view><text>今日结余</text></view>
          <text class="wb-ledger-num serif">{{ minusSign(ledger.today.balance) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(ledger.today.balance)) }}</text>
          <text v-if="ledger.today.fixed > 0" class="wb-ledger-sub">含固定开销 {{ money(ledger.today.fixed) }}</text>
        </view>
      </view>

      <!-- 每日小结（开通了才有）：关店了是今天的，不然是昨天的 -->
      <DigestCard v-if="digest" />

      <!-- 收款方式。没开通业绩和提成（没有"店员业绩"那一块）时，"今日订单"挂在这个标题右边 -->
      <view class="wk-head">
        <text class="wk-title serif">收款方式</text>
        <view v-if="!perfOn" class="wk-more tap" @click="emit('orders')"><text>今日订单</text><image class="wk-more-icon" src="/static/icons/chevron.svg" /></view>
      </view>
      <view class="card wb-methods">
        <template v-if="methods.length">
          <view class="wb-ratio">
            <view v-for="m in methods" :key="m.key" class="wb-ratio-seg" :class="'tone-' + m.tone" :style="`flex-grow: ${m.grow}`"></view>
          </view>
          <view v-for="m in methods" :key="m.key" class="wb-method">
            <view class="dot" :class="'tone-' + m.tone"></view>
            <text class="wb-method-name">{{ m.name }}</text>
            <text class="wb-method-amt serif"><text class="money-sign">¥</text>{{ m.money }}</text>
          </view>
        </template>
        <text v-else class="wk-empty">今天还没有收款</text>
      </view>
    </view>

    <view class="wk-todo-col">
      <!-- 待办 -->
      <view class="wk-head">
        <text class="wk-title serif">待办</text>
        <text v-if="todoCount" class="wk-count">{{ todoCount }}</text>
      </view>
      <view class="card wk-list">
        <view v-if="overdue && shift" class="wk-todo tap" @click="emit('shift')">
          <view class="dot dot-red"></view>
          <view class="wk-todo-info">
            <text class="wk-todo-title">{{ overdueTitle }}</text>
            <text class="wk-todo-sub">{{ shiftTitle }} · {{ shiftWho }}</text>
          </view>
          <image class="wk-more-icon" src="/static/icons/chevron.svg" />
        </view>
        <view v-for="x in reopenRows" :key="'r' + x.id" class="wk-todo tap" @click="emit('pay', x.id)">
          <view class="dot dot-red"></view>
          <view class="wk-todo-info">
            <text class="wk-todo-title">{{ x.title }}</text>
            <text v-if="x.sub" class="wk-todo-sub">{{ x.sub }}</text>
          </view>
          <image class="wk-more-icon" src="/static/icons/chevron.svg" />
        </view>
        <view v-if="unpaidOrders.length" class="wk-todo tap" @click="emit('tables')">
          <view class="dot dot-amber"></view>
          <view class="wk-todo-info">
            <text class="wk-todo-title">未结 {{ unpaidOrders.length }} 桌</text>
            <text class="wk-todo-sub">{{ tableNos(unpaidOrders) }}</text>
          </view>
          <text v-if="unpaidSum > 0" class="wb-todo-amt serif"><text class="money-sign">¥</text>{{ yuan(unpaidSum) }}</text>
          <image class="wk-more-icon" src="/static/icons/chevron.svg" />
        </view>
        <view v-if="wineSoon" class="wk-todo tap" @click="emit('wine')">
          <view class="dot dot-red"></view>
          <view class="wk-todo-info">
            <text class="wk-todo-title">存酒即将到期 {{ wineSoon }} 瓶</text>
            <text class="wk-todo-sub">7 天内到期或已经过期</text>
          </view>
          <image class="wk-more-icon" src="/static/icons/chevron.svg" />
        </view>
        <view v-if="needFixed" class="wk-todo tap" @click="emit('ledger')">
          <view class="dot dot-red"></view>
          <view class="wk-todo-info">
            <text class="wk-todo-title">{{ fixedMonth }} 月固定开销未填写</text>
            <text class="wk-todo-sub">{{ fixedSub }}</text>
          </view>
          <image class="wk-more-icon" src="/static/icons/chevron.svg" />
        </view>
        <text v-if="!todoCount" class="wk-empty">没有待办</text>
      </view>

      <!-- 店员业绩（开通了业绩和提成才有） -->
      <template v-if="perfOn">
        <view class="wk-head">
          <text class="wk-title serif">店员业绩</text>
          <view class="wk-more tap" @click="emit('orders')"><text>今日订单</text><image class="wk-more-icon" src="/static/icons/chevron.svg" /></view>
        </view>
        <view class="card wk-list">
          <view v-for="s in staff" :key="s.userId" class="wb-staff">
            <view class="wb-avatar serif">{{ s.initial }}</view>
            <view class="wk-todo-info">
              <text class="wk-todo-title">{{ s.name }}</text>
              <text class="wk-todo-sub">{{ s.count }} 单</text>
            </view>
            <text class="wb-staff-amt serif">{{ s.minus }}<text class="money-sign">¥</text>{{ s.money }}</text>
          </view>
          <text v-if="!staff.length" class="wk-empty">今天还没有结清的单</text>
        </view>
      </template>

      <!-- 今天送了、退了多少。万一是负数，负号放在 ¥ 前面（−¥68），不写成 ¥−68。三格点了进今日订单对应的那一段 -->
      <view v-if="board" class="card wb-loss">
        <view class="wb-loss-cells">
          <view class="wb-loss-cell tap" @click="goLog('gift')">
            <text class="lab">赠送</text>
            <text class="wb-loss-num serif">{{ minusSign(board.giftAmount) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(board.giftAmount)) }}</text>
            <text class="wb-loss-sub">{{ count(board.giftCount) }} 份</text>
          </view>
          <view class="wb-loss-cell tap" @click="goLog('void')">
            <text class="lab">退单</text>
            <text class="wb-loss-num serif">{{ minusSign(board.voidAmount) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(board.voidAmount)) }}</text>
            <text class="wb-loss-sub">{{ count(board.voidCount) }} 份</text>
            <text v-if="voidMade" class="wb-loss-sub">{{ voidMade }}</text>
          </view>
          <view class="wb-loss-cell tap" @click="goLog('refund')">
            <text class="lab">退款</text>
            <text class="wb-loss-num serif">{{ minusSign(board.refundAmount) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(board.refundAmount)) }}</text>
            <text class="wb-loss-sub">{{ board.refundCount }} 笔</text>
          </view>
        </view>
        <!-- 出品后退：谁退了几份、多少钱 -->
        <view v-for="v in voidMadeRows" :key="'v' + v.key" class="wb-loss-row tap" @click="goLog('void')">
          <view class="dot dot-red"></view>
          <text class="wb-loss-row-name">出品后退 · {{ v.name }}</text>
          <text class="wb-loss-row-note">{{ v.count }}</text>
          <text class="wb-loss-row-amt serif">{{ v.money }}</text>
          <image class="wk-more-icon" src="/static/icons/chevron.svg" />
        </view>
        <!-- 预设优惠：今天用了几次、让了多少，点开看每一条 -->
        <view v-if="promoShown && board" class="wb-loss-row tap" @click="usageOpen = true">
          <text class="wb-loss-row-name">优惠</text>
          <text class="wb-loss-row-note">{{ count(board.promoCount) }} 次</text>
          <text class="wb-loss-row-amt serif">{{ money(board.promoAmount) }}</text>
          <image class="wk-more-icon" src="/static/icons/chevron.svg" />
        </view>
      </view>

      <!-- 今天的出品（开通了出品数量统计才有） -->
      <template v-if="output">
        <view class="wk-head"><text class="wk-title serif">出品</text></view>
        <view class="card wk-shift tap" @click="emit('output')">
          <view class="wk-todo-info">
            <text class="wk-todo-title">今天 {{ output.quantity }} 份</text>
            <text class="wk-todo-sub">{{ outputSub }}</text>
          </view>
          <image class="wk-more-icon" src="/static/icons/chevron.svg" />
        </view>
      </template>

      <view class="wk-head"><text class="wk-title serif">本班</text></view>
      <view class="card wk-shift">
        <view class="wk-todo-info">
          <template v-if="shift">
            <text class="wk-todo-title">{{ shiftTitle }}</text>
            <text class="wk-todo-sub">{{ shiftWho }}</text>
          </template>
          <text v-else class="wk-todo-sub">未开班</text>
        </view>
        <view class="btn btn-ghost tap wk-shift-btn" @click="emit('shift')">{{ shiftBtn }}</view>
      </view>

      <!-- 优惠用量（固定在屏幕上，放在哪一列都一样；放在列里面，不占左右两列之间的位置） -->
      <PromoUsageSheet v-if="promoShown || usageOpen" :show="usageOpen" :wide="wide" @close="usageOpen = false" />
    </view>
  </view>

  <!-- ============ 手机：看板（钱和待办在第一屏，别的点开看） ============ -->
  <view v-else class="wk kb">
    <!-- 钱：实收、走势，最下面一行今日支出、今日结余 -->
    <view class="card wb-income kb-money" :class="{ 'no-ledger': !(ledger && ledger.today) }">
      <view class="wb-income-head">
        <text class="lab">实收</text>
        <view class="wb-periods">
          <view v-for="p in PERIODS" :key="p.key" class="wb-period tap" :class="{ 'is-on': period === p.key }" @click="period = p.key">{{ p.name }}</view>
        </view>
      </view>
      <!-- 今天只退了以前收的钱时是负数：−¥20 -->
      <view class="serif wk-big"><text v-if="amount < 0" class="silver-text wk-big-num">−</text><text class="wk-big-yen">¥</text><text class="silver-text wk-big-num">{{ yuan(Math.abs(amount)) }}</text></view>
      <text v-if="compare" class="wb-compare" :class="{ 'is-up': compare.up }">{{ compare.text }}</text>
      <text v-else-if="period === 'today' && board" class="wb-compare">{{ board.orderCount }} 单</text>
      <template v-if="period === 'today' && bars">
        <view class="wb-bars" :class="{ 'is-dense': bars.dense }">
          <view v-for="b in bars.list" :key="b.key" class="wb-bar" :class="{ 'is-last': b.last }" :style="`height: ${b.h}px`"></view>
        </view>
        <view class="wb-bars-foot"><text>{{ bars.start }}</text><text>现在</text></view>
      </template>
      <!-- 今天花了多少、还剩多少（开通了记账、能看账和提成才有）。点了进记账页 -->
      <view v-if="ledger && ledger.today" class="kb-ledger tap" @click="emit('ledger')">
        <view class="kb-ledger-cell">
          <view class="wb-ledger-lab"><view class="dot dot-red"></view><text>今日支出</text></view>
          <text class="wb-ledger-num serif">{{ minusSign(ledger.today.expense) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(ledger.today.expense)) }}</text>
        </view>
        <view class="kb-ledger-cell is-wide">
          <view class="wb-ledger-lab"><view class="dot dot-green"></view><text>今日结余</text></view>
          <text class="wb-ledger-num serif">{{ minusSign(ledger.today.balance) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(ledger.today.balance)) }}</text>
          <text v-if="ledger.today.fixed > 0" class="wb-ledger-sub">含固定开销 {{ money(ledger.today.fixed) }}</text>
        </view>
        <view class="wk-more kb-go"><text>记账</text><image class="wk-more-icon" src="/static/icons/chevron.svg" /></view>
      </view>
    </view>

    <!-- 待办：跟平板的一样，只是提到了钱的下面 -->
    <view class="wk-head">
      <text class="wk-title serif">待办</text>
      <text v-if="todoCount" class="wk-count">{{ todoCount }}</text>
    </view>
    <view class="card wk-list">
      <view v-if="overdue && shift" class="wk-todo tap" @click="emit('shift')">
        <view class="dot dot-red"></view>
        <view class="wk-todo-info">
          <text class="wk-todo-title">{{ overdueTitle }}</text>
          <text class="wk-todo-sub">{{ shiftTitle }} · {{ shiftWho }}</text>
        </view>
        <image class="wk-more-icon" src="/static/icons/chevron.svg" />
      </view>
      <view v-for="x in reopenRows" :key="'r' + x.id" class="wk-todo tap" @click="emit('pay', x.id)">
        <view class="dot dot-red"></view>
        <view class="wk-todo-info">
          <text class="wk-todo-title">{{ x.title }}</text>
          <text v-if="x.sub" class="wk-todo-sub">{{ x.sub }}</text>
        </view>
        <image class="wk-more-icon" src="/static/icons/chevron.svg" />
      </view>
      <view v-if="unpaidOrders.length" class="wk-todo tap" @click="emit('tables')">
        <view class="dot dot-amber"></view>
        <view class="wk-todo-info">
          <text class="wk-todo-title">未结 {{ unpaidOrders.length }} 桌</text>
          <text class="wk-todo-sub">{{ tableNos(unpaidOrders) }}</text>
        </view>
        <text v-if="unpaidSum > 0" class="wb-todo-amt serif"><text class="money-sign">¥</text>{{ yuan(unpaidSum) }}</text>
        <image class="wk-more-icon" src="/static/icons/chevron.svg" />
      </view>
      <view v-if="wineSoon" class="wk-todo tap" @click="emit('wine')">
        <view class="dot dot-red"></view>
        <view class="wk-todo-info">
          <text class="wk-todo-title">存酒即将到期 {{ wineSoon }} 瓶</text>
          <text class="wk-todo-sub">7 天内到期或已经过期</text>
        </view>
        <image class="wk-more-icon" src="/static/icons/chevron.svg" />
      </view>
      <view v-if="needFixed" class="wk-todo tap" @click="emit('ledger')">
        <view class="dot dot-red"></view>
        <view class="wk-todo-info">
          <text class="wk-todo-title">{{ fixedMonth }} 月固定开销未填写</text>
          <text class="wk-todo-sub">{{ fixedSub }}</text>
        </view>
        <image class="wk-more-icon" src="/static/icons/chevron.svg" />
      </view>
      <text v-if="!todoCount" class="wk-empty">没有待办</text>
    </view>

    <!-- 每日小结（开通了才有）：只露第一句，点开看全文 -->
    <DigestCard v-if="digest" fold />

    <!-- 两行：赠送 退单 退款；收款方式。点开看细的 -->
    <view v-if="board" class="card kb-more">
      <view class="kb-row kb-row-loss tap" @click="lossOpen = true">
        <view class="kb-loss">
          <view class="kb-loss-cell">
            <text class="kb-loss-lab">赠送</text>
            <text class="kb-loss-num serif">{{ minusSign(board.giftAmount) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(board.giftAmount)) }}</text>
          </view>
          <view class="kb-loss-cell">
            <view v-if="voidMade" class="dot dot-red"></view>
            <text class="kb-loss-lab">退单</text>
            <text class="kb-loss-num serif">{{ minusSign(board.voidAmount) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(board.voidAmount)) }}</text>
          </view>
          <view class="kb-loss-cell">
            <text class="kb-loss-lab">退款</text>
            <text class="kb-loss-num serif">{{ minusSign(board.refundAmount) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(board.refundAmount)) }}</text>
          </view>
        </view>
        <image class="wk-more-icon" src="/static/icons/chevron.svg" />
      </view>
      <view v-if="methods.length" class="kb-row kb-row-methods tap" @click="methodsOpen = true">
        <text class="kb-row-name">收款方式</text>
        <view class="wb-ratio kb-row-bar">
          <view v-for="m in methods" :key="m.key" class="wb-ratio-seg" :class="'tone-' + m.tone" :style="`flex-grow: ${m.grow}`"></view>
        </view>
        <image class="wk-more-icon" src="/static/icons/chevron.svg" />
      </view>
      <view v-else class="kb-row kb-row-methods">
        <text class="kb-row-name">收款方式</text>
        <text class="kb-row-val">今天还没有收款</text>
      </view>
    </view>

    <!-- 点开"赠送 退单 退款"：份数、出品后退（一人一行）、优惠。三格点了去"订单"那一格对应的那一段 -->
    <view class="mask" :class="{ 'is-open': lossOpen }" style="z-index: 40" @click="lossOpen = false"></view>
    <view class="sheet card is-fit kb-sheet" :class="{ 'is-open': lossOpen }" style="z-index: 41">
      <view class="sheet-bar"></view>
      <template v-if="board">
        <view class="wb-loss-cells kb-loss-cells">
          <view class="wb-loss-cell tap" @click="goLog('gift')">
            <text class="lab">赠送</text>
            <text class="wb-loss-num serif">{{ minusSign(board.giftAmount) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(board.giftAmount)) }}</text>
            <text class="wb-loss-sub">{{ count(board.giftCount) }} 份</text>
          </view>
          <view class="wb-loss-cell tap" @click="goLog('void')">
            <text class="lab">退单</text>
            <text class="wb-loss-num serif">{{ minusSign(board.voidAmount) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(board.voidAmount)) }}</text>
            <text class="wb-loss-sub">{{ count(board.voidCount) }} 份</text>
            <text v-if="voidMade" class="wb-loss-sub">{{ voidMade }}</text>
          </view>
          <view class="wb-loss-cell tap" @click="goLog('refund')">
            <text class="lab">退款</text>
            <text class="wb-loss-num serif">{{ minusSign(board.refundAmount) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(board.refundAmount)) }}</text>
            <text class="wb-loss-sub">{{ board.refundCount }} 笔</text>
          </view>
        </view>
        <!-- 出品后退：谁退了几份、多少钱 -->
        <view v-for="v in voidMadeRows" :key="'v' + v.key" class="wb-loss-row tap" @click="goLog('void')">
          <view class="dot dot-red"></view>
          <text class="wb-loss-row-name">出品后退 · {{ v.name }}</text>
          <text class="wb-loss-row-note">{{ v.count }}</text>
          <text class="wb-loss-row-amt serif">{{ v.money }}</text>
          <image class="wk-more-icon" src="/static/icons/chevron.svg" />
        </view>
        <!-- 预设优惠：今天用了几次、让了多少，点开看每一条 -->
        <view v-if="promoShown" class="wb-loss-row tap" @click="openUsage">
          <text class="wb-loss-row-name">优惠</text>
          <text class="wb-loss-row-note">{{ count(board.promoCount) }} 次</text>
          <text class="wb-loss-row-amt serif">{{ money(board.promoAmount) }}</text>
          <image class="wk-more-icon" src="/static/icons/chevron.svg" />
        </view>
      </template>
    </view>

    <!-- 点开"收款方式"：每种收了多少 -->
    <view class="mask" :class="{ 'is-open': methodsOpen }" style="z-index: 40" @click="methodsOpen = false"></view>
    <view class="sheet card is-fit kb-sheet" :class="{ 'is-open': methodsOpen }" style="z-index: 41">
      <view class="sheet-bar"></view>
      <text class="sheet-title serif">收款方式</text>
      <view class="wb-ratio kb-sheet-ratio">
        <view v-for="m in methods" :key="m.key" class="wb-ratio-seg" :class="'tone-' + m.tone" :style="`flex-grow: ${m.grow}`"></view>
      </view>
      <view v-for="m in methods" :key="m.key" class="wb-method">
        <view class="dot" :class="'tone-' + m.tone"></view>
        <text class="wb-method-name">{{ m.name }}</text>
        <text class="wb-method-amt serif"><text class="money-sign">¥</text>{{ m.money }}</text>
      </view>
    </view>

    <!-- 优惠用量 -->
    <PromoUsageSheet v-if="promoShown || usageOpen" :show="usageOpen" :wide="false" @close="usageOpen = false" />
  </view>
</template>

<style>
.wb-income {
  padding: 18px 20px 18px;
}
.wb-income-head {
  display: flex;
  align-items: center;
  margin-bottom: 10px;
}
.wb-periods {
  margin-left: auto;
  height: 32px;
  padding: 3px;
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.06);
  display: flex;
}
.wb-period {
  height: 26px;
  padding: 0 13px;
  border-radius: 13px;
  display: flex;
  align-items: center;
  font-size: 13px;
  color: var(--txt2);
}
.wb-period.is-on {
  background: rgba(255, 255, 255, 0.16);
  font-weight: 600;
  color: #fff;
}
.wb-compare {
  display: block;
  margin-top: 4px;
  font-size: 13px;
  color: var(--mute);
}
.wb-compare.is-up {
  color: var(--green);
}
.wb-bars {
  margin-top: 18px;
  height: 56px;
  display: flex;
  align-items: flex-end;
  gap: 5px;
}
.wb-bar {
  flex: 1;
  border-radius: 3px;
  background: rgba(255, 255, 255, 0.2);
}
.wb-bar.is-last {
  background: linear-gradient(180deg, #f6f7fa 0%, #d2d7e3 100%);
}
/* 超过 12 个钟头：柱子多了，缝和圆角跟着收小（48 根在手机上每根还有四五个像素宽） */
.wb-bars.is-dense {
  gap: 2px;
}
.wb-bars.is-dense .wb-bar {
  border-radius: 2px;
}
.wb-bars-foot {
  margin-top: 8px;
  display: flex;
  justify-content: space-between;
  font-size: 11px;
  color: var(--mute);
}
.wb-ledger {
  margin-top: 12px;
  display: flex;
  gap: 12px;
}
.wb-ledger-cell {
  flex: 1;
  min-width: 0;
  min-height: 78px;
  border-radius: 18px;
  padding: 14px 16px;
}
.wb-ledger-lab {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 12px;
  line-height: 16px;
  letter-spacing: 0.06em;
  color: var(--mute);
}
.wb-ledger-num {
  display: block;
  margin-top: 6px;
  font-size: 22px;
  line-height: 28px;
  font-weight: 600;
}
/* 今日结余下面那行"含固定开销 ¥2,200" */
.wb-ledger-sub {
  display: block;
  margin-top: 2px;
  font-size: 12px;
  line-height: 16px;
  color: var(--mute);
}
.wb-methods {
  padding: 18px 20px 8px;
}
.wb-ratio {
  height: 8px;
  border-radius: 4px;
  overflow: hidden;
  display: flex;
  gap: 2px;
  margin-bottom: 8px;
}
.wb-ratio-seg {
  flex-basis: 0;
  min-width: 4px;
  border-radius: 2px;
}
.wb-method {
  height: 46px;
  display: flex;
  align-items: center;
  gap: 10px;
}
.wb-method-name {
  font-size: 15px;
  color: var(--txt2);
}
.wb-method-amt {
  margin-left: auto;
  font-size: 17px;
  font-weight: 500;
}
.wb-todo-amt {
  font-size: 17px;
  font-weight: 600;
}
.wb-staff {
  min-height: 62px;
  display: flex;
  align-items: center;
  gap: 12px;
}
.wb-avatar {
  width: 38px;
  height: 38px;
  flex: none;
  border-radius: 19px;
  background: rgba(255, 255, 255, 0.08);
  border: 0.5px solid var(--hair);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 15px;
  font-weight: 600;
}
.wb-staff-amt {
  font-size: 18px;
  font-weight: 600;
}
.wb-loss {
  margin-top: 16px;
  padding: 16px 20px 4px;
}
.wb-loss-cells {
  display: flex;
  padding-bottom: 12px;
}
.wb-loss-cell {
  flex: 1;
  min-width: 0;
  padding-right: 6px;
}
.wb-loss-num {
  display: block;
  margin-top: 6px;
  font-size: 20px;
  line-height: 26px;
  font-weight: 600;
}
.wb-loss-sub {
  display: block;
  margin-top: 2px;
  font-size: 12px;
  line-height: 16px;
  color: var(--mute);
}
/* 卡片下面的几行：出品后退（一人一行）、优惠。上面一条细线隔开 */
.wb-loss-row {
  min-height: 48px;
  border-top: 0.5px solid var(--hair);
  display: flex;
  align-items: center;
  gap: 10px;
}
.wb-loss-row-name {
  flex: 1;
  min-width: 0;
  font-size: 15px;
  color: var(--txt2);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.wb-loss-row-note {
  flex: none;
  font-size: 13px;
  color: var(--mute);
}
.wb-loss-row-amt {
  flex: none;
  font-size: 17px;
  font-weight: 500;
  color: var(--txt);
}

/* ---------- 手机：看板（kb- 开头的都是它的；平板用不到） ---------- */
/* 钱那张卡片：实收的数放大，走势压矮，最下面一行今日支出和结余 */
.kb-money {
  padding: 18px 20px 0;
}
.kb-money.no-ledger {
  padding-bottom: 18px;
}
.kb-money .wb-income-head {
  margin-bottom: 6px;
}
.kb-money .wk-big-num {
  font-size: 56px;
  line-height: 60px;
}
.kb-money .wk-big-yen {
  font-size: 24px;
  margin-right: 5px;
}
.kb-money .wb-bars {
  margin-top: 12px;
  height: 30px;
}
.kb-money .wb-bars-foot {
  margin-top: 5px;
}
.kb-ledger {
  margin-top: 12px;
  border-top: 0.5px solid var(--hair);
  padding: 10px 0 12px;
  display: flex;
  align-items: flex-start;
  gap: 12px;
}
.kb-ledger-cell {
  flex: 1;
  min-width: 0;
}
.kb-ledger-cell.is-wide {
  flex: 1.3;
}
.kb-ledger .wb-ledger-num {
  margin-top: 4px;
  font-size: 20px;
  line-height: 26px;
}
/* "记账 ›"：公共样式里 wk-more 是靠右顶过去的，这里它跟在两格后面，不用顶 */
.wk-more.kb-go {
  margin-left: 0;
  align-self: center;
  flex: none;
}
/* 最下面那张卡片：一行一样，点开看细的 */
.kb-more {
  margin-top: 12px;
  padding: 0 14px 0 18px;
}
.kb-row {
  min-height: 56px;
  display: flex;
  align-items: center;
  gap: 10px;
}
.kb-row + .kb-row {
  border-top: 0.5px solid var(--hair);
}
.kb-row-name {
  flex: none;
  font-size: 16px;
  color: var(--txt);
}
.kb-row-val {
  margin-left: auto;
  font-size: 15px;
  color: var(--mute);
  white-space: nowrap;
}
/* 收款方式那一行右边的比例条：细一点、短一点 */
.wb-ratio.kb-row-bar {
  margin-left: auto;
  margin-bottom: 0;
  width: 150px;
  height: 6px;
  border-radius: 3px;
}
/* 赠送 退单 退款：三个钱数排一行；数大、屏幕窄放不下时最后一个折到下一行，不截数 */
.kb-loss {
  flex: 1;
  min-width: 0;
  padding: 8px 0;
  display: flex;
  flex-wrap: wrap;
  gap: 2px 12px;
}
.kb-loss-cell {
  flex: 1 0 auto;
  display: flex;
  align-items: center;
  gap: 6px;
  white-space: nowrap;
}
.kb-loss-lab {
  font-size: 14px;
  color: var(--txt2);
}
.kb-loss-num {
  font-size: 17px;
  font-weight: 500;
  color: var(--txt);
}
/* 点开的两块面板 */
.kb-sheet .kb-loss-cells {
  padding-top: 8px;
}
.wb-ratio.kb-sheet-ratio {
  margin-top: 18px;
}
</style>
