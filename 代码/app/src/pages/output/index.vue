<!--
  出品（增值模块"出品数量统计"，店里开通了、岗位又能看营业数才进得来；入口在老板版工作台上，平板上要点开"这台是我自己的"才有）。
  上面一排切日、班、周、月，下面一行"‹ 今天 ›"往前往后翻（整改 D）：
    日：今天 / 11月28日 周四；班：本班 18:00 开班 / 11月28日 18:00–02:10（前一班、后一班用后端给的编号翻）；
    周：本周 / 11月17日–23日（周一到周日）；月：本月 / 2026年10月。
    到今天、本班、本周、本月就不能再往后翻；往前最多 5 年（后端也拦）。再点一下上面的日、班、周、月，回到"现在"那一段。
    日、周、月按每一轮下单的营业日算，班按每一轮下单的班次算（都是后端算好的）。现在没有进行中的班，写"现在没有进行中的班"，还能往前翻。
  上面的数：出了几份、其中送了几份（有按预设优惠送的，下面小字"含优惠 1 份"）；有出品后退的，多一格"出品后退"（红点）。
    出品份数 = 点的 − 退的 + 出品后退的（出品之后才退的那几份照样做出来了）。
  下面是单品排行（从多到少，每款一根细条，跟第一名比有多长；送过的标"赠 N"（琥珀），出品后退的标"退 N"（红）），再下面是每个店员。
    店员那一栏：份数按谁点的；"赠"挂在动手送的人那一行，"退"挂在动手退的人那一行。客人自己扫码点的那一行叫"客人自助"，头像写"客"。
    团购套餐那一行不算，套餐里的杯照单点的数。
  平板：左边单品排行，右边是几个数和店员。
-->
<script setup lang="ts">
import { computed, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import * as Api from '@/api/bar'
import type { OutputBoard, OutputQuery, OutputRange } from '@/api/bar'
import type { ApiError } from '@/utils/request'
import { device, measure } from '@/utils/device'
import { bizToday, dropModule, getSession } from '@/utils/session'
import { addDays, clock, dayText, img, monthDay } from '@/utils/format'

const RANGES: { key: OutputRange; name: string }[] = [
  { key: 'day', name: '日' },
  { key: 'shift', name: '班' },
  { key: 'week', name: '周' },
  { key: 'month', name: '月' }
]
/** "现在"那一段叫什么 */
const NOW_NAME: Record<OutputRange, string> = { day: '今天', shift: '本班', week: '本周', month: '本月' }
/** 往前最多翻几年（跟后端一样） */
const MAX_YEARS = 5

const range = ref<OutputRange>('day')
// 每一种翻到了哪一段。空（0）是"现在"那一段，查的时候不带，后端按它的"现在"给
const day = ref('') // 日：哪个营业日，形如 2026-11-28
const week = ref('') // 周：那一周的周一
const month = ref('') // 月：形如 2026-10
const shiftId = ref(0) // 班：哪一班
// 进行中的那一班（看"本班"时后端给的编号）。往后翻翻到它，就当回到了"本班"
let openShiftId = 0
// 今天的营业日：先用记下的，看"今天"时换成后端给的
const today = ref(bizToday())

const board = ref<OutputBoard | null>(null)
const error = ref('')
const top = computed(() => device.top) // 给手机顶上的状态栏留的高度
const wide = computed(() => device.wide) // 平板横屏

// ---------- 日子怎么推 ----------
const p2 = (n: number) => String(n).padStart(2, '0')
// 那一天所在那一周的周一（周一到周日算一周，跟后端一样）
const mondayOf = (date: string) => {
  const [y, m, d] = date.split('-').map(Number)
  const wd = new Date(y, m - 1, d, 12).getDay() // 0 周日 1 周一 …… 6 周六
  return addDays(date, -((wd + 6) % 7))
}
const monthOf = (date: string) => date.slice(0, 7)
// 往后推 n 个月（n 是负数就往前推），形如 2026-11
const addMonths = (ym: string, n: number) => {
  const [y, m] = ym.split('-').map(Number)
  const t = y * 12 + (m - 1) + n
  return `${Math.floor(t / 12)}-${p2((t % 12) + 1)}`
}
// 最早能翻到哪一天：今天往前 5 年
const minDay = computed(() => `${Number(today.value.slice(0, 4)) - MAX_YEARS}${today.value.slice(4)}`)
// 不是今年的日子，前面带上年份：2025年11月28日 周五
const yearOf = (date: string) => (date.slice(0, 4) === today.value.slice(0, 4) ? '' : `${date.slice(0, 4)}年`)
// 一周：11月17日–23日；跨月的写全：12月29日–1月4日（周一到周日）
const weekText = (monday: string) => {
  const sunday = addDays(monday, 6)
  return monthOf(monday) === monthOf(sunday) ? `${monthDay(monday)}–${Number(sunday.slice(8))}日` : `${monthDay(monday)}–${monthDay(sunday)}`
}
const monthText = (ym: string) => `${ym.slice(0, 4)}年${Number(ym.slice(5))}月`
// 某个时刻是哪天几点：11月28日 18:00（后端没给这一班的说明时，拿开班时刻顶上）
const msText = (ms: number) => {
  const d = new Date(ms)
  return `${d.getMonth() + 1}月${d.getDate()}日 ${clock(ms)}`
}

// ---------- 取数 ----------
const query = (): OutputQuery => {
  const q: OutputQuery = { range: range.value }
  if (range.value === 'day' && day.value) q.date = day.value
  if (range.value === 'week' && week.value) q.date = week.value
  if (range.value === 'month' && month.value) q.month = month.value
  if (range.value === 'shift' && shiftId.value) q.shiftId = shiftId.value
  return q
}
// 翻得快的时候只认最后一次取回来的
let seq = 0
const load = async () => {
  const n = ++seq
  const q = query()
  try {
    const data = await Api.getOutputBoard(q)
    if (n !== seq) return
    board.value = data
    error.value = ''
    // 看"现在"那一段时，记下后端的今天、进行中的那一班
    if (q.range === 'day' && !q.date && data.fromDate) today.value = data.fromDate
    if (q.range === 'shift' && !q.shiftId) openShiftId = data.shiftId || 0
  } catch (e) {
    if (n !== seq) return
    const err = e as ApiError
    // 翻到的这一段取不到：不留着上一段的数，免得跟上面写的日子对不上
    board.value = null
    error.value = err.message
    // 模块刚被关掉：从开通名单里拿掉，回到工作台"出品"那一行就没了
    if (err.code === Api.MODULE_OFF) dropModule('output')
  }
}
// 点上面的日、班、周、月：切过去，回到"现在"那一段（再点一下正在看的那一样也是回到现在）
const pick = (r: OutputRange) => {
  range.value = r
  if (r === 'day') day.value = ''
  if (r === 'week') week.value = ''
  if (r === 'month') month.value = ''
  if (r === 'shift') shiftId.value = 0
  load()
}
onShow(() => {
  if (!getSession()) return uni.reLaunch({ url: '/pages/login/index' })
  measure()
  today.value = bizToday()
  load()
})
const back = () => uni.navigateBack({ fail: () => uni.reLaunch({ url: '/pages/home/index' }) })

// ---------- 往前往后翻 ----------
// 是不是"现在"那一段（今天、本班、本周、本月）
const atNow = computed(() => {
  if (range.value === 'day') return !day.value
  if (range.value === 'week') return !week.value
  if (range.value === 'month') return !month.value
  return !shiftId.value
})
const canPrev = computed(() => {
  if (range.value === 'day') return addDays(day.value || today.value, -1) >= minDay.value
  if (range.value === 'week') return addDays(mondayOf(week.value || today.value), -7) >= minDay.value
  if (range.value === 'month') return addMonths(month.value || monthOf(today.value), -1) >= monthOf(minDay.value)
  return !!board.value?.prevShiftId
})
const canNext = computed(() => !atNow.value)
const prev = () => {
  if (!canPrev.value) return
  if (range.value === 'day') day.value = addDays(day.value || today.value, -1)
  else if (range.value === 'week') week.value = addDays(mondayOf(week.value || today.value), -7)
  else if (range.value === 'month') month.value = addMonths(month.value || monthOf(today.value), -1)
  else shiftId.value = board.value!.prevShiftId!
  load()
}
// 往后翻：翻到今天、本周、本月、进行中的那一班，就是回到"现在"那一段
const next = () => {
  if (!canNext.value) return
  if (range.value === 'day') {
    const d = addDays(day.value, 1)
    day.value = d >= today.value ? '' : d
  } else if (range.value === 'week') {
    const d = addDays(week.value, 7)
    week.value = d >= mondayOf(today.value) ? '' : d
  } else if (range.value === 'month') {
    const m = addMonths(month.value, 1)
    month.value = m >= monthOf(today.value) ? '' : m
  } else {
    // 后面没有班了（交了班还没开新班），也回到"本班"那一段：写"现在没有进行中的班"
    const n = board.value?.nextShiftId || 0
    shiftId.value = n && n !== openShiftId ? n : 0
  }
  load()
}
// 中间那一行写看的是哪一段
const pageText = computed(() => {
  const b = board.value
  if (range.value === 'day') return day.value ? yearOf(day.value) + dayText(day.value) : '今天'
  if (range.value === 'week') return week.value ? yearOf(mondayOf(week.value)) + weekText(mondayOf(week.value)) : '本周'
  if (range.value === 'month') return month.value ? monthText(month.value) : '本月'
  if (shiftId.value) return b?.shiftText || (b?.from ? msText(b.from) : '')
  return b?.shiftId && b.from ? `本班 ${clock(b.from)} 开班` : '本班'
})

// ---------- 上面的数、两张表 ----------
const tops = computed(() => {
  const b = board.value
  return {
    quantity: b ? b.quantity : 0,
    gift: b ? b.giftQuantity : 0,
    promoGift: b?.promoGiftQuantity || 0,
    voidMade: b?.voidMadeQuantity || 0
  }
})
const products = computed(() => {
  const list = board.value?.products || []
  const max = Math.max(1, ...list.map((p) => p.quantity))
  return list.map((p, i) => ({
    ...p,
    rank: i + 1,
    pic: img(p.picUrl),
    initial: p.name.slice(0, 1),
    voidMade: p.voidMadeQuantity || 0,
    width: Math.max(0, Math.round((p.quantity / max) * 100))
  }))
})
const staff = computed(() =>
  (board.value?.staff || []).map((s) => ({
    ...s,
    voidMade: s.voidMadeQuantity || 0,
    initial: s.selfOrder || s.id === Api.SELF_ORDER ? '客' : (s.name || '?').slice(0, 1)
  }))
)
const empty = computed(() => {
  // 看"本班"、现在又没有进行中的班
  if (range.value === 'shift' && !shiftId.value && board.value && !board.value.shiftId && !board.value.from) return '现在没有进行中的班'
  return atNow.value ? `${NOW_NAME[range.value]}还没有出品` : '暂无出品'
})
</script>

<template>
  <view class="bp op" :class="{ wide }">
    <view class="op-head" :style="`padding-top: ${top}px`">
      <view class="op-back tap" @click="back"><image class="op-back-icon" src="/static/icons/back.svg" /></view>
      <text class="op-title serif">出品</text>
    </view>

    <!-- 切日、班、周、月；下面一行往前往后翻 -->
    <view class="op-bar">
      <view class="op-ranges">
        <view v-for="r in RANGES" :key="r.key" class="chip tap op-range" :class="{ 'is-on': range === r.key }" @click="pick(r.key)">{{ r.name }}</view>
      </view>
      <view class="pager op-pager">
        <view class="pager-btn tap" :class="{ 'is-off': !canPrev }" @click="prev"><image class="pager-icon pager-prev" src="/static/icons/chevron.svg" /></view>
        <text class="pager-text">{{ pageText }}</text>
        <view class="pager-btn tap" :class="{ 'is-off': !canNext }" @click="next"><image class="pager-icon" src="/static/icons/chevron.svg" /></view>
      </view>
    </view>

    <view class="op-body">
      <view class="op-side-col">
        <view class="op-tops">
          <view class="card op-top">
            <view class="op-top-lab"><view class="dot op-dot-silver"></view><text>出品</text></view>
            <text class="op-top-num serif">{{ tops.quantity }}<text class="op-unit">份</text></text>
          </view>
          <view class="card op-top">
            <view class="op-top-lab"><view class="dot dot-amber"></view><text>其中赠送</text></view>
            <text class="op-top-num serif">{{ tops.gift }}<text class="op-unit">份</text></text>
            <text v-if="tops.promoGift" class="op-top-sub">含优惠 {{ tops.promoGift }} 份</text>
          </view>
          <!-- 出品之后才退的：照样算在出品里，单列出来 -->
          <view v-if="tops.voidMade" class="card op-top">
            <view class="op-top-lab"><view class="dot dot-red"></view><text>出品后退</text></view>
            <text class="op-top-num serif">{{ tops.voidMade }}<text class="op-unit">份</text></text>
          </view>
        </view>

        <template v-if="wide && staff.length">
          <view class="op-lab-row"><text class="lab">店员</text></view>
          <view class="card op-list">
            <view v-for="s in staff" :key="s.id" class="op-staff">
              <view class="op-avatar serif">{{ s.initial }}</view>
              <text class="op-staff-name">{{ s.name }}</text>
              <text v-if="s.giftQuantity" class="op-gift">赠 {{ s.giftQuantity }}</text>
              <text v-if="s.voidMade" class="op-void">退 {{ s.voidMade }}</text>
              <text class="op-num serif">{{ s.quantity }}<text class="op-unit">份</text></text>
            </view>
          </view>
        </template>
      </view>

      <view class="op-main-col">
        <view class="op-lab-row"><text class="lab">单品排行</text><text v-if="products.length" class="op-count">{{ products.length }} 款</text></view>
        <view class="card op-list">
          <view v-for="p in products" :key="p.id" class="op-row">
            <text class="op-rank serif">{{ p.rank }}</text>
            <image v-if="p.pic" class="op-pic" :src="p.pic" mode="aspectFill" />
            <view v-else class="op-pic op-pic-blank serif">{{ p.initial }}</view>
            <view class="op-info">
              <view class="op-line">
                <text class="op-name">{{ p.name }}</text>
                <text v-if="p.giftQuantity" class="op-gift">赠 {{ p.giftQuantity }}</text>
                <text v-if="p.voidMade" class="op-void">退 {{ p.voidMade }}</text>
                <text class="op-num serif">{{ p.quantity }}<text class="op-unit">份</text></text>
              </view>
              <view class="op-track"><view class="op-fill" :style="`width: ${p.width}%`"></view></view>
            </view>
          </view>
          <text v-if="board && !products.length" class="wk-empty">{{ empty }}</text>
          <text v-else-if="!board && error" class="wk-empty">{{ error }}</text>
        </view>

        <template v-if="!wide && staff.length">
          <view class="op-lab-row"><text class="lab">店员</text></view>
          <view class="card op-list">
            <view v-for="s in staff" :key="s.id" class="op-staff">
              <view class="op-avatar serif">{{ s.initial }}</view>
              <text class="op-staff-name">{{ s.name }}</text>
              <text v-if="s.giftQuantity" class="op-gift">赠 {{ s.giftQuantity }}</text>
              <text v-if="s.voidMade" class="op-void">退 {{ s.voidMade }}</text>
              <text class="op-num serif">{{ s.quantity }}<text class="op-unit">份</text></text>
            </view>
          </view>
        </template>
      </view>
    </view>
  </view>
</template>

<style>
.op {
  padding: 0 16px 40px;
}
.op-head {
  padding-top: 14px;
  display: flex;
  align-items: center;
  gap: 12px;
}
.op-back {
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
.op-back-icon {
  width: 20px;
  height: 20px;
}
.op-title {
  font-size: 30px;
  line-height: 38px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: #fff;
}
/* 切日、班、周、月和往前往后翻：手机上上下两行，翻页那一行居中；平板上排一行，翻页靠右 */
.op-bar {
  margin-top: 16px;
}
.op-ranges {
  display: flex;
  gap: 8px;
}
/* 一个字的胶囊：左右留得一样宽 */
.op-range {
  min-width: 52px;
  justify-content: center;
}
.op-pager {
  margin-top: 8px;
}
.op-body {
  max-width: 720px;
  margin: 0 auto;
}
.op-tops {
  margin-top: 14px;
  display: flex;
  gap: 12px;
}
.op-top {
  flex: 1;
  min-width: 0;
  min-height: 78px;
  border-radius: 18px;
  padding: 14px 16px;
}
.op-top-lab {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 12px;
  line-height: 16px;
  letter-spacing: 0.06em;
  color: var(--mute);
  white-space: nowrap;
}
.op-dot-silver {
  background: var(--txt2);
}
.op-top-num {
  display: block;
  margin-top: 6px;
  font-size: 22px;
  line-height: 28px;
  font-weight: 600;
}
/* "含优惠 1 份"：数下面一行小字 */
.op-top-sub {
  display: block;
  margin-top: 2px;
  font-size: 12px;
  line-height: 16px;
  color: var(--mute);
  white-space: nowrap;
}
.op-unit {
  margin-left: 3px;
  font-family: -apple-system, BlinkMacSystemFont, 'PingFang SC', 'HarmonyOS Sans SC', 'MiSans', 'Microsoft YaHei', sans-serif;
  font-size: 12px;
  font-weight: 400;
  color: var(--mute);
}
.op-lab-row {
  margin-top: 18px;
  height: 24px;
  padding: 0 6px;
  display: flex;
  align-items: center;
}
.op-count {
  margin-left: auto;
  font-size: 13px;
  color: var(--mute);
}
.op-list {
  margin-top: 10px;
  border-radius: 20px;
  padding: 2px 18px;
}
.op-row {
  min-height: 68px;
  display: flex;
  align-items: center;
  border-bottom: 0.5px solid var(--hair);
}
.op-row:last-child {
  border-bottom: 0;
}
.op-rank {
  width: 22px;
  flex: none;
  font-size: 14px;
  font-weight: 600;
  color: var(--mute);
}
.op-pic {
  width: 40px;
  height: 40px;
  flex: none;
  border-radius: 10px;
  background: #111;
}
.op-pic-blank {
  background: rgba(255, 255, 255, 0.06);
  border: 0.5px solid var(--hair);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 15px;
  color: var(--txt2);
}
.op-info {
  margin-left: 12px;
  flex: 1;
  min-width: 0;
}
.op-line {
  display: flex;
  align-items: center;
  gap: 8px;
}
.op-name {
  flex: 1;
  min-width: 0;
  font-size: 16px;
  line-height: 22px;
  font-weight: 600;
  color: #fff;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
/* 送过的：一个琥珀色的小标签（琥珀在这一页只管"赠送"） */
.op-gift {
  flex: none;
  height: 18px;
  padding: 0 7px;
  border-radius: 9px;
  background: rgba(207, 214, 230, 0.14);
  font-size: 11px;
  line-height: 18px;
  color: var(--amber);
}
/* 出品后退的：红色的小标签（红管提醒） */
.op-void {
  flex: none;
  height: 18px;
  padding: 0 7px;
  border-radius: 9px;
  background: rgba(196, 37, 61, 0.14);
  font-size: 11px;
  line-height: 18px;
  color: var(--red);
}
.op-num {
  flex: none;
  font-size: 20px;
  font-weight: 600;
}
.op-track {
  margin-top: 9px;
  height: 3px;
  border-radius: 2px;
  background: rgba(255, 255, 255, 0.08);
  overflow: hidden;
}
.op-fill {
  height: 3px;
  border-radius: 2px;
  background: linear-gradient(90deg, #8a8c95, #f3f4f8);
}
.op-staff {
  height: 60px;
  display: flex;
  align-items: center;
  gap: 12px;
  border-bottom: 0.5px solid var(--hair);
}
.op-staff:last-child {
  border-bottom: 0;
}
.op-avatar {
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
.op-staff-name {
  flex: 1;
  min-width: 0;
  font-size: 16px;
  font-weight: 600;
  color: #fff;
}
/* 平板横屏：左边单品排行，右边是几个数和店员；切换和翻页排一行 */
.op.wide {
  padding: 0 24px 40px;
}
.op.wide .op-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.op.wide .op-pager {
  margin-top: 0;
}
.op.wide .op-body {
  max-width: none;
  display: flex;
  align-items: flex-start;
  gap: 20px;
}
.op.wide .op-main-col {
  flex: 1;
  min-width: 0;
  order: 1;
}
.op.wide .op-side-col {
  width: 400px;
  flex: none;
  order: 2;
}
.op.wide .op-tops {
  margin-top: 18px;
}
</style>
