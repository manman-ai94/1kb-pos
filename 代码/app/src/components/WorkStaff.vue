<!--
  店员的工作台（现在只有平板横屏用）：待办、几个最常用的入口、桌台现在什么情况、我本班的业绩。
  平板上左边是业绩和桌台，右边一整列是待办。吧台的公用平板上，店主、店长打开的也是这一版。
  待办：存酒即将到期。原来还有等着出品的酒（一轮一行带"出品"按钮），2026-12-09 取消了"待出品"（下单就算交给吧台），拿掉了。
  快捷入口：开台点单、收款、记一笔（店里开通了记账才有）、沽清（人人能点，进沽清页）。
  我的业绩（店里开通了"业绩和提成"才有这一块）：看本班（进行中这一班里我的业绩）；没开班就是"未开班"。后面跟本班的提成，下面是本月的业绩、提成。
    没开通的店不显示这一块，原来挂在它标题右边的"今日订单"单独一行。
    标题右边多一个"提成规则"（整改 D）：点开看全店比例、指定酒款、团购套餐每份多少（RuleSheet）。
    店主只算业绩不算提成：店主在这一版上看到的提成写"不计提成"。
  最下面是本班：几点谁开的（自动开的写"自动开班"和当时在做什么）；过了第二天早上 6 点还没交班，小字变红"11月29日 未交班"。
  开班人人能点；有班时，有交班权限的点"交班"，没有的点"现金支出"，都进交班页。
-->
<script setup lang="ts">
import { computed, ref } from 'vue'
import type { PerfMine, Shift } from '@/api/bar'
import RuleSheet from '@/components/RuleSheet.vue'
import { me, naturalBizDate } from '@/utils/session'
import { clock, minusSign, money, monthDay, yuan } from '@/utils/format'

const props = defineProps<{
  wide: boolean
  /** 已开台：占着桌、进行中的单有几张 */
  openCount: number
  /** 空闲：启用的桌减掉占着桌的单（已结清没清台的不算空闲） */
  freeCount: number
  /** 进行中的单一共还差多少没收，只加大于 0 的（反结账中多收的不拿来抵），单位：分 */
  unpaid: number
  /** 店里开通了业绩和提成：才有"我的业绩"那一块 */
  perfOn: boolean
  /** 我本班的业绩。shiftId 是空就是现在没有进行中的班。没开通业绩和提成、还没取到就是空 */
  mine: { amount: number; orderCount: number; shiftId?: number | null } | null
  /** 我本班、本月的提成。没开通业绩和提成、还没取到就是空 */
  perf: PerfMine | null
  /** 现在进行中的班，没有就是空 */
  shift: Shift | null
  /** 这个人的岗位能不能交班 */
  canShift: boolean
  /** 存酒里快到期和已过期的有几瓶。店里没开通存酒就是 0 */
  wineSoon: number
  /** 店里开通了记账：多一个"记一笔"的入口 */
  canExpense: boolean
}>()
const emit = defineEmits<{
  (e: 'tables'): void
  (e: 'orders'): void
  (e: 'shift'): void
  (e: 'wine'): void
  (e: 'expense'): void
  (e: 'soldout'): void
}>()

// 有没有进行中的班：本班的数回来带着班次编号，或者问"本班"回来不是空
const onShift = computed(() => !!props.shift || !!props.mine?.shiftId)
// 店主只算业绩不算提成：提成写"不计提成"（后端回的店主那一行提成都是 0）
const noCommission = computed(() => me.owner || !!props.perf?.month?.owner)
// 我的业绩下面一行：本班 · 3 单 · 提成 ¥12。这一班反结账冲掉了我以前结的单，业绩、单数、提成会是负的：−¥122.40、−1 单
const mineSub = computed(() => {
  if (!onShift.value) return '未开班'
  const n = props.mine ? props.mine.orderCount : 0
  const c = !props.perf?.shift ? '' : noCommission.value ? ' · 不计提成' : ` · 提成 ${money(props.perf.shift.commission)}`
  return `本班 · ${minusSign(n)}${Math.abs(n)} 单${c}`
})
// 提成规则：点开从底部滑出
const ruleOpen = ref(false)
const mineAmount = computed(() => (onShift.value && props.mine ? props.mine.amount : 0))
// 本班：18:00 开班 · 小周；自动开的：20:03 自动开班 · 阿杰开台；没交班的：11月29日 未交班
const shiftTitle = computed(() => (props.shift ? `${clock(props.shift.openedAt)} ${props.shift.autoOpened ? '自动开班' : '开班'}` : ''))
const shiftSub = computed(() => {
  const s = props.shift
  if (!s) return ''
  if (s.overdue) return `${monthDay(s.bizDate || naturalBizDate(s.openedAt))} 未交班`
  return (s.openedByName || '') + (s.autoOpened ? s.autoAction || '' : '')
})
const shiftBtn = computed(() => (!props.shift ? '开班' : props.canShift ? '交班' : '现金支出'))
</script>

<template>
  <view class="wk" :class="{ wide }">
    <view class="wk-todo-col">
      <view class="wk-head">
        <text class="wk-title serif">待办</text>
        <text v-if="wineSoon" class="wk-count">1</text>
      </view>
      <view class="card wk-list">
        <view v-if="wineSoon" class="wk-todo tap" @click="emit('wine')">
          <view class="dot dot-red"></view>
          <view class="wk-todo-info">
            <text class="wk-todo-title">存酒即将到期 {{ wineSoon }} 瓶</text>
            <text class="wk-todo-sub">7 天内到期或已经过期</text>
          </view>
          <image class="wk-more-icon" src="/static/icons/chevron.svg" />
        </view>
        <text v-if="!wineSoon" class="wk-empty">没有待办</text>
      </view>
    </view>

    <view class="wk-main-col">
      <view class="wk-quick" :class="{ 'is-four': canExpense }">
        <view class="btn btn-ghost tap wk-quick-btn" @click="emit('tables')">开台点单</view>
        <view class="btn btn-ghost tap wk-quick-btn" @click="emit('tables')">收款</view>
        <view v-if="canExpense" class="btn btn-ghost tap wk-quick-btn" @click="emit('expense')">记一笔</view>
        <view class="btn btn-ghost tap wk-quick-btn" @click="emit('soldout')">沽清</view>
      </view>

      <view class="wk-head">
        <text class="wk-title serif">桌台</text>
        <view class="wk-more tap" @click="emit('tables')"><text>全部</text><image class="wk-more-icon" src="/static/icons/chevron.svg" /></view>
      </view>
      <view class="card wk-stats tap" @click="emit('tables')">
        <view class="wk-stat">
          <view class="wk-stat-lab"><view class="dot dot-amber"></view><text>已开台</text></view>
          <text class="wk-stat-num serif">{{ openCount }}</text>
        </view>
        <view class="wk-stat">
          <view class="wk-stat-lab"><text>空闲</text></view>
          <text class="wk-stat-num serif">{{ freeCount }}</text>
        </view>
        <view class="wk-stat">
          <view class="wk-stat-lab"><text>未结</text></view>
          <text class="wk-stat-num serif"><text class="money-sign">¥</text>{{ yuan(unpaid) }}</text>
        </view>
      </view>

      <template v-if="perfOn">
        <view class="wk-head">
          <text class="wk-title serif">我的业绩</text>
          <view class="wk-more tap" @click="ruleOpen = true"><text>提成规则</text></view>
          <view class="wk-more ws-more-next tap" @click="emit('orders')"><text>今日订单</text><image class="wk-more-icon" src="/static/icons/chevron.svg" /></view>
        </view>
        <view class="card wk-mine">
          <view class="serif wk-big"><text v-if="mineAmount < 0" class="silver-text wk-big-num">−</text><text class="wk-big-yen">¥</text><text class="silver-text wk-big-num">{{ yuan(Math.abs(mineAmount)) }}</text></view>
          <text class="wk-mine-sub">{{ mineSub }}</text>
          <view v-if="perf" class="wk-month">
            <view class="wk-month-cell">
              <text class="lab">本月业绩</text>
              <text class="wk-month-num serif">{{ minusSign(perf.month.amount) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(perf.month.amount)) }}</text>
            </view>
            <view class="wk-month-cell">
              <text class="lab">本月提成</text>
              <text v-if="noCommission" class="wk-month-num ws-no-comm">不计提成</text>
              <text v-else class="wk-month-num serif">{{ minusSign(perf.month.commission) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(perf.month.commission)) }}</text>
            </view>
          </view>
        </view>
        <!-- 提成规则（固定在屏幕上；放在列里面，不占左右两列之间的位置） -->
        <RuleSheet :show="ruleOpen" :wide="wide" @close="ruleOpen = false" />
      </template>
      <!-- 没开通业绩和提成：今日订单单独一行 -->
      <view v-else class="card wk-shift ws-orders tap" @click="emit('orders')">
        <view class="wk-todo-info"><text class="wk-todo-title">今日订单</text></view>
        <image class="wk-more-icon" src="/static/icons/chevron.svg" />
      </view>

      <view class="wk-head"><text class="wk-title serif">本班</text></view>
      <view class="card wk-shift">
        <view class="wk-todo-info">
          <template v-if="shift">
            <text class="wk-todo-title">{{ shiftTitle }}</text>
            <text class="wk-todo-sub" :class="{ 'ws-alert': shift.overdue }">{{ shiftSub }}</text>
          </template>
          <text v-else class="wk-todo-sub">未开班</text>
        </view>
        <view class="btn btn-ghost tap wk-shift-btn" @click="emit('shift')">{{ shiftBtn }}</view>
      </view>
    </view>
  </view>
</template>

<style>
/* 工作台里几块共用的样式放在 App.vue（wk- 开头），这里只有店员这一版自己的 */
.wk-quick {
  display: flex;
  gap: 12px;
  margin-top: 16px;
}
.wk-quick-btn {
  flex: 1;
  min-width: 0;
  height: 52px;
  border-radius: 26px;
}
/* 四个入口（开通了记账多一个"记一笔"）：缝和字收小一点，窄的手机上一排也放得下 */
.wk-quick.is-four {
  gap: 8px;
}
.wk-quick.is-four .wk-quick-btn {
  font-size: 15px;
}
/* 没开通业绩和提成时单独一行的"今日订单"：跟上面的桌台隔开一点 */
.wk-shift.ws-orders {
  margin-top: 16px;
}
/* "我的业绩"那张卡片（wk-mine、wk-month）的样式在 App.vue：手机上点进去的"我的业绩"页也用 */
.wide .wk-quick {
  margin-top: 0;
}
/* 本班：没交班的那一行小字变红 */
.wk-todo-sub.ws-alert {
  color: var(--red);
}
/* "我的业绩"标题右边第二个入口（今日订单）：跟前面的"提成规则"隔开 */
.wk-more.ws-more-next {
  margin-left: 18px;
}
</style>
