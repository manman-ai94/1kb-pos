<!--
  订单：某个营业日里的结清和反结账，晚的在前；能往前翻 7 天，今天往后不能翻。
  两个地方用（2026-12-08 新导航，从今日订单页里搬出来的，里面的东西没动）：
    手机首页底下的"订单"那一格（embedded）：标题和合计由首页画在标题那一行，这里把"是不是今天、合计怎么写"交出去（head）；
    今日订单页（pages/orders，平板上从工作台点进去的）：标题、返回由那一页画。
  顶上切换：订单 · 退单 · 赠送 · 退款。后三段只给有交班权限或者能看营业数的人；别人没有切换，只列订单。
  "能看营业数"在平板上要点开"这台是我自己的"才算（吧台公用的平板默认店员版，见 utils/session.ts 的 view）；交班权限不看设备。
  订单：一行一条记录。结清那一行的金额是应收减掉这次结清之后退掉的，后来被反结账的标"已反结账"；反结账那一行是负的（红）。
    合计的单数 = 结清的行数 − 反结账的行数，金额 = 各行相加，只给能看营业数的人显示（这是全店这一天收了多少）。
    每一行的金额人人看得到（收银、退款、反结账、回答客人都要用），只是不替他加起来。
    往回翻的日子，合计会随后来的退款变（只减结清后的退款本来就是这样）。
  退单、赠送、退款：这一天的每一次，带原因、谁、几点；按预设优惠送的标"优惠"。
    赠送那一段的合计跟老板看板"赠送"那一格一样（后端给的）：只算手动送的、扣掉送了又退的；按优惠送的另写"优惠 N 次"。
    一次退单退到了送出去的那几份时，后端记成了几条：这里合回一行（古典 × 2），其中退掉的送出去的几份标"含赠 1"，全是送的标"赠送"。
    整改 D：退单的那一刻这一轮已出品的标"出品后退"（红）；退单时把已出品的那一轮改成没出品的标"记为未出品 · 小周"；
      按优惠送的那杯（和退掉这种送的那杯），原因后面写优惠名（字长，放不下折到第二行，不把优惠名截掉）。
      几个小标签由 api/bar.ts 的 adjustTags() 给，交班单、结账页写法一样；小标签跟在"谁几点"后面，多了、长了折行，不挤第一行。
    退的是团购券（一张一笔，整张退）：写"团购券 · 美团 · 双人特调 · 原因"（手填的写"手填"，以前记的没有平台写"平台未记"），
      这一行的字长，放不下就折到第二行，不截掉原因。
  点一行进那张单的结账页。
  什么时候重新取：放上来的时候取一次（先问后端今天是哪个营业日、顺手取最新的权限）；之后外面每把 tick 加一（回到这一页）再取一次。
    放在首页里的，首页回来时自己已经重取过"我是谁"，这里不再取第二遍。
-->
<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import * as Api from '@/api/bar'
import type { AdjustRow, ClosedOrder, DayLog } from '@/api/bar'
import type { ApiError } from '@/utils/request'
import { bizToday, getSession, me, view } from '@/utils/session'
import { addDays, clock, dayText, METHOD_NAMES, minusSign, money, yuan } from '@/utils/format'
import { couponLabel } from '@/utils/groupon'

type Kind = 'order' | 'void' | 'gift' | 'refund'
const KINDS: { key: Kind; name: string }[] = [
  { key: 'order', name: '订单' },
  { key: 'void', name: '退单' },
  { key: 'gift', name: '赠送' },
  { key: 'refund', name: '退款' }
]
const EMPTY: Record<Kind, string> = { order: '暂无订单', void: '暂无退单', gift: '暂无赠送', refund: '暂无退款' }
/** 往前最多翻几天 */
const MAX_BACK = 7
const emptyLog = (): DayLog => ({ adjusts: [], refunds: [] })

const props = defineProps<{
  /** 一上来停在哪一段（从看板的赠送、退单、退款点进来的）。不给就是订单 */
  startKind?: string
  /** 放在首页里的那一格 */
  embedded?: boolean
  /** 外面每加一，重新取一次（回到这一页时） */
  tick?: number
}>()
const emit = defineEmits<{ (e: 'head', v: { today: boolean; summary: string }): void }>()

const kindOf = (k?: string) => KINDS.find((x) => x.key === k)?.key
const kind = ref<Kind>(kindOf(props.startKind) || 'order')
// 外面后给的（页面的地址参数比这一块来得晚）、换了的：跟着停到那一段
watch(
  () => props.startKind,
  (k) => {
    const found = kindOf(k)
    if (found) kind.value = found
  }
)
const today = ref('') // 今天的营业日，形如 2026-11-29
const date = ref('') // 正在看哪一天
const list = ref<ClosedOrder[]>([])
const log = ref<DayLog>(emptyLog())
const loaded = ref(false)
const error = ref('')
let seq = 0 // 翻得快的时候，只认最后一次取回来的

/** 退单、赠送、退款三段：有交班权限，或者这台设备上能看营业数。别人只列订单 */
const showLog = computed(() => me.perms.canShift || view.sales)
/** 正在看哪一段。没有那三段的人一律是订单（权限刚被关掉也回到订单） */
const shown = computed<Kind>(() => (showLog.value ? kind.value : 'order'))

const isToday = computed(() => !!date.value && date.value === today.value)
const canPrev = computed(() => !!date.value && date.value > addDays(today.value, -MAX_BACK))
const canNext = computed(() => !!date.value && date.value < today.value)

const load = async () => {
  const n = ++seq
  error.value = ''
  // 今天的不带日期，后端按它的"今天"给
  const d = isToday.value ? undefined : date.value
  try {
    // 退单、赠送、退款明细只有能看那三段的人才取；取不到（权限刚被关掉）不挡订单，当成没有
    const [l, g] = await Promise.all([Api.getClosedOrders(d), showLog.value ? Api.getDayLog(d).catch(emptyLog) : emptyLog()])
    if (n !== seq) return
    list.value = l
    log.value = g
  } catch (e) {
    if (n !== seq) return
    list.value = []
    log.value = emptyLog()
    error.value = (e as ApiError).message
  } finally {
    if (n === seq) loaded.value = true
  }
}
// 重新取。withMe：先问一下后端今天是哪个营业日（过了半夜还没交班的，还是开班那一天），顺手取最新的权限，决定有没有那三段、合计
const refresh = async (withMe: boolean) => {
  if (withMe) await Api.loadMe().catch(() => {})
  // 凭证失效已经被退回登录页了：不用再取
  if (!getSession()) return
  const t = bizToday()
  // 第一次进来，或者原来看的就是今天：跟着今天走
  if (!date.value || date.value === today.value) date.value = t
  today.value = t
  load()
}
onMounted(() => refresh(true))
watch(
  () => props.tick,
  () => refresh(!props.embedded)
)
const step = (d: number) => {
  if ((d < 0 && !canPrev.value) || (d > 0 && !canNext.value)) return
  date.value = addDays(date.value, d)
  load()
}

interface Row {
  key: string
  /** 订单编号，点进去用 */
  orderId: number
  no: string
  main: string
  sub: string
  /** 金额的绝对值，已经换成元 */
  money: string
  /** 负数（反结账那一行） */
  neg: boolean
  /** 小标签。tone 空是中性的（App.vue 的 tg），red 提醒（已退、出品后退），mute 淡的（已反结账） */
  tags: { text: string; tone: '' | 'red' | 'mute' }[]
  /** 第一行字长（退的是团购券），放不下就折行 */
  wrap?: boolean
}
/** 收款方式：团购券 */
const GROUPON = 4
const rows = computed<Row[]>(() => {
  if (shown.value === 'order') {
    return list.value.map((o) => {
      const reopen = o.kind === 'reopen'
      const tags: Row['tags'] = []
      if (!reopen && o.refundAmount) tags.push({ text: `已退 ¥${yuan(o.refundAmount)}`, tone: 'red' })
      if (!reopen && o.reopened) tags.push({ text: '已反结账', tone: 'mute' })
      return {
        key: o.kind + o.settleId,
        orderId: o.id,
        no: o.tableNo,
        main: `${clock(o.closedAt)} ${reopen ? '反结账' : '结清'}`,
        sub: reopen ? o.operatorName || '' : `${o.guests} 人 · ${o.openedByName}`,
        money: yuan(Math.abs(o.amount)),
        neg: o.amount < 0,
        tags
      }
    })
  }
  if (shown.value === 'refund') {
    return log.value.refunds.map((r) => {
      // 退的是团购券：团购券 · 美团 · 双人特调 · 收错了（后端没回记法的老接口，照原来只写"团购券"）
      const coupon = r.method === GROUPON && r.grouponType != null
      return {
        key: 'r' + r.id,
        orderId: r.orderId,
        no: r.tableNo,
        main: coupon ? `${METHOD_NAMES[GROUPON]} · ${couponLabel(r)} · ${r.reason}` : `${METHOD_NAMES[r.method]} · ${r.reason}`,
        sub: `${r.refundedByName} ${clock(r.refundedAt)} · ${r.afterSettle ? '结清后' : '结清前'}`,
        money: yuan(r.amount),
        neg: false,
        tags: [],
        wrap: coupon
      }
    })
  }
  const type = shown.value === 'void' ? Api.ADJUST_VOID : Api.ADJUST_GIFT
  // 一次退单退到了送出去的那几份时，后端拆成了几条记录：合回一次一行。
  // 小标签：出品后退（红）、赠送 / 含赠 1、记为未出品 · 小周、优惠（按优惠送的）
  return Api.mergeAdjusts(log.value.adjusts)
    .filter((a) => a.type === type)
    .map((a) => ({
      key: 'a' + a.id,
      orderId: a.orderId,
      no: a.tableNo,
      main: `${a.productName} × ${a.quantity} · ${a.reason}${promoTail(a)}`,
      sub: `${a.operatorName} ${clock(a.operatedAt)}`,
      money: yuan(a.amount),
      neg: false,
      tags: Api.adjustTags(a).map((t) => ({ text: t.text, tone: t.tone })),
      // 跟优惠有关的（按优惠送的、退掉这种送的）：后面带着优惠名，字长，折到第二行，不把优惠名截成"…"
      wrap: !!a.promoName
    }))
})
// 按优惠送的那杯、退掉这种送的那杯：原因后面写优惠名（按优惠送的原因本来就是"优惠：生日赠饮"，不再重复）
function promoTail(a: AdjustRow) {
  return a.promoName && !(a.reason || '').includes(a.promoName) ? ` · ${a.promoName}` : ''
}
// 标题旁边的合计：订单是几单、多少钱；退单赠送是几份、多少钱；退款是几笔、多少钱
const summary = computed(() => {
  if (shown.value === 'order') {
    // 全店这一天收了多少：只给这台设备上能看营业数的人显示
    if (!view.sales || !list.value.length) return ''
    const count = list.value.reduce((s, o) => s + (o.kind === 'reopen' ? -1 : 1), 0)
    const sum = list.value.reduce((s, o) => s + o.amount, 0)
    return `${count} 单 · ${sum < 0 ? '−' : ''}¥${yuan(Math.abs(sum))}`
  }
  if (shown.value === 'refund') {
    const rs = log.value.refunds
    return rs.length ? `${rs.length} 笔 · ¥${yuan(rs.reduce((s, r) => s + r.amount, 0))}` : ''
  }
  if (shown.value === 'gift') return giftSummary.value
  const as = log.value.adjusts.filter((a) => a.type === Api.ADJUST_VOID)
  return as.length ? `${as.reduce((s, a) => s + a.quantity, 0)} 份 · ¥${yuan(as.reduce((s, a) => s + a.amount, 0))}` : ''
})
// 赠送那一段的合计：跟老板看板"赠送"那一格同一个数（后端算好的）：只算手动送的，扣掉送了又退的（那杯算在退单里），
// 送在前一天、退在这一天的是负的；按优惠送的不算在里面（算在"优惠"里），有的话后面写几次。下面逐条列的照旧是这一天的每一次赠送
const giftSummary = computed(() => {
  const l = log.value
  const count = l.giftCount || 0
  const amount = l.giftAmount || 0
  const manual = count !== 0 || amount !== 0 || l.adjusts.some((a) => a.type === Api.ADJUST_GIFT && !a.promo)
  const parts: string[] = []
  if (manual) parts.push(`${minusSign(count)}${Math.abs(count)} 份 · ${money(amount)}`)
  if (l.promoGiftTimes) parts.push(`优惠 ${l.promoGiftTimes} 次`)
  return parts.join(' · ')
})
// 标题那一行由外面画：是不是今天、合计怎么写，一变就交出去
watch(
  () => `${isToday.value ? 1 : 0}|${summary.value}`,
  () => emit('head', { today: isToday.value, summary: summary.value }),
  { immediate: true }
)
const open = (id: number) => uni.navigateTo({ url: '/pages/pay/index?orderId=' + id })
</script>

<template>
  <view class="od-wrap" :class="{ 'is-embedded': embedded }">
    <!-- 哪一天：往前最多 7 天，今天往后不能翻 -->
    <view class="od-days">
      <view class="od-day-btn tap" :class="{ 'is-off': !canPrev }" @click="step(-1)"><image class="od-day-icon od-day-prev" src="/static/icons/chevron.svg" /></view>
      <text class="od-day">{{ date ? dayText(date) : '' }}</text>
      <view class="od-day-btn tap" :class="{ 'is-off': !canNext }" @click="step(1)"><image class="od-day-icon" src="/static/icons/chevron.svg" /></view>
    </view>

    <!-- 退单、赠送、退款：有交班权限或者能看营业数的人才有这一排切换 -->
    <view v-if="showLog" class="seg od-seg">
      <view v-for="k in KINDS" :key="k.key" class="seg-item tap" :class="{ 'is-on': shown === k.key }" @click="kind = k.key">{{ k.name }}</view>
    </view>

    <view v-if="rows.length" class="card od-list">
      <view v-for="r in rows" :key="r.key" class="od-row tap" @click="open(r.orderId)">
        <text class="od-no serif">{{ r.no }}</text>
        <view class="od-info">
          <text class="od-time" :class="{ 'od-time-wrap': r.wrap }">{{ r.main }}</text>
          <!-- 谁几点，后面跟小标签（出品后退、赠送、记为未出品 · 小周、已退……）；标签多、长的时候折到下一行，不挤掉第一行的原因 -->
          <view class="od-foot">
            <text class="od-who">{{ r.sub }}</text>
            <text v-for="t in r.tags" :key="t.text" class="tg" :class="t.tone ? 'tg-' + t.tone : ''">{{ t.text }}</text>
          </view>
        </view>
        <view class="od-right">
          <text class="od-amt serif" :class="{ 'is-neg': r.neg }">{{ r.neg ? '−' : '' }}<text class="money-sign">¥</text>{{ r.money }}</text>
        </view>
        <image class="od-arrow" src="/static/icons/chevron.svg" />
      </view>
    </view>
    <text v-else-if="loaded" class="od-empty">{{ error || EMPTY[shown] }}</text>
  </view>
</template>

<style>
.od-wrap {
  max-width: 720px;
  margin: 0 auto;
}
/* 哪一天：‹ 11月29日 周五 › */
.od-days {
  margin-top: 14px;
  height: 44px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
}
/* 放在首页里的：上面就是面板的圆角边，日期那一行往上收一点 */
.od-wrap.is-embedded .od-days {
  margin-top: -4px;
}
.od-day-btn {
  width: 44px;
  height: 44px;
  flex: none;
  display: flex;
  align-items: center;
  justify-content: center;
}
.od-day-btn.is-off {
  opacity: 0.3;
}
.od-day-icon {
  width: 18px;
  height: 18px;
}
.od-day-prev {
  transform: rotate(180deg);
}
.od-day {
  min-width: 128px;
  text-align: center;
  font-size: 16px;
  font-weight: 600;
  color: var(--txt);
}
.od-seg {
  margin-top: 8px;
}
.od-list {
  margin-top: 14px;
  padding: 4px 18px;
}
.od-wrap.is-embedded .od-list {
  margin-top: 12px;
}
.od-row {
  min-height: 68px;
  padding: 8px 0;
  display: flex;
  align-items: center;
  gap: 14px;
}
.od-row + .od-row {
  border-top: 0.5px solid var(--hair);
}
.od-no {
  width: 52px;
  flex: none;
  font-size: 22px;
  font-weight: 600;
  color: #fff;
}
.od-info {
  flex: 1;
  min-width: 0;
}
.od-time {
  display: block;
  font-size: 15px;
  line-height: 21px;
  color: var(--txt);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
/* 退的是团购券、跟优惠有关的退送：字长，折到第二行，不截掉原因和优惠名。
   尽量在空格处折（"生日赠饮"不拆成"生日赠 / 饮"），一段太长放不下才在字中间折 */
.od-time-wrap {
  white-space: normal;
  overflow: visible;
  word-break: keep-all;
  overflow-wrap: anywhere;
}
.od-who {
  display: block;
  margin-top: 2px;
  font-size: 12px;
  line-height: 16px;
  color: var(--mute);
}
.od-right {
  flex: none;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
}
.od-amt {
  display: block;
  font-size: 18px;
  font-weight: 600;
}
.od-amt.is-neg {
  color: var(--red);
}
/* 第二行：谁几点，后面跟小标签。放不下就折行（"记为未出品 · 小周"这种长标签放在金额下面会把第一行的原因挤成"…"） */
.od-foot {
  margin-top: 2px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 8px;
}
.od-foot .od-who {
  margin-top: 0;
}
.od-arrow {
  width: 14px;
  height: 14px;
  flex: none;
}
.od-empty {
  display: block;
  padding: 80px 0;
  text-align: center;
  font-size: 14px;
  color: var(--mute);
}
</style>
