<!--
  业绩（增值模块"业绩和提成"，店里开通了、这台设备上又照"看营业数"给老板版（view.sales），才有这一页）。
  上面的数：这段时间全店的业绩；能看账和提成的（view.books）旁边再一个要发的提成（不含店主的）。
  中间是排行，可以切今天、本周、本月；每人一根细条，跟第一名比有多长。每一行下面一行"提成 ¥…"，也只给能看账和提成的。
    店主只算业绩不算提成：店主那一行的提成写"不计提成"（也只给能看账和提成的）。
    客人自己扫码点的那一行叫"客人自助"（后端给的名字），头像写"客"，排最后，写"不计个人业绩"。
  反结账冲掉了以前结的单，业绩、提成、单数会是负的：写成 −¥122.40、−1 单（负号在 ¥ 前面）。
  最下面是提成规则的摘要（整改 D）：酒水按折后实收几个点、指定酒款几款、团购套餐几个（单设了每份提成的才有这一行）、退款按杯扣回、店主不计提成。
    点一下看每一款、每个套餐每份多少（RuleSheet，跟店员工作台上看的是同一个）。改规则在电脑上的店铺后台。
  平板：左边排行，右边是两个数和规则。
  平台刚关掉这个模块（报"还没开通"）：从开通名单里拿掉，导航上的"业绩"当场消失，主页自己回到工作台。
-->
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import * as Api from '@/api/bar'
import type { PerfBoard, PerfRange } from '@/api/bar'
import RuleSheet from '@/components/RuleSheet.vue'
import type { ApiError } from '@/utils/request'
import { dropModule, view } from '@/utils/session'
import { minusSign, money, yuan } from '@/utils/format'

defineProps<{ wide: boolean }>()

const RANGES: { key: PerfRange; name: string; lab: string }[] = [
  { key: 'today', name: '今天', lab: '今日' },
  { key: 'week', name: '本周', lab: '本周' },
  { key: 'month', name: '本月', lab: '本月' }
]
const range = ref<PerfRange>('today')
const board = ref<PerfBoard | null>(null)
const lab = computed(() => RANGES.find((r) => r.key === range.value)!.lab)
const ruleOpen = ref(false)

// 切得快的时候只认最后一次取回来的
let seq = 0
const load = async () => {
  const n = ++seq
  try {
    const b = await Api.getPerfBoard(range.value)
    if (n === seq) board.value = b
  } catch (e) {
    if ((e as ApiError).code === Api.MODULE_OFF) dropModule('perf')
  }
}
const pick = (r: PerfRange) => {
  if (range.value === r) return
  range.value = r
  load()
}
onMounted(load)

// 提成的数：这台设备上给看账和提成的，而且后端也给了数（没有这项权限的人后端回空）
const commissionOn = computed(() => view.books && (!board.value || board.value.total.commission != null))
const total = computed(() => {
  const t = board.value?.total
  return { amount: t?.amount || 0, commission: t?.commission || 0 }
})
const rows = computed(() => {
  const list = board.value?.list || []
  const max = Math.max(1, ...list.map((l) => l.amount))
  return list.map((l, i) => {
    const selfOrder = !!l.selfOrder || l.userId === Api.SELF_ORDER
    const owner = !selfOrder && !!l.owner
    return {
      key: l.userId ?? -1,
      rank: i + 1,
      name: l.name || '',
      initial: selfOrder ? '客' : (l.name || '?').slice(0, 1),
      selfOrder,
      // 店主那一行：提成写"不计提成"（只给看得到提成的）
      noCommission: owner && commissionOn.value,
      count: minusSign(l.orderCount) + Math.abs(l.orderCount),
      minus: minusSign(l.amount),
      money: yuan(Math.abs(l.amount)),
      // 提成那一行：空就不显示
      commission: commissionOn.value && !owner && l.commission != null ? money(l.commission) : '',
      clawback: commissionOn.value && !owner && l.clawback ? money(l.clawback) : '',
      width: Math.max(0, Math.round((l.amount / max) * 100))
    }
  })
})

// ---------- 提成规则的摘要 ----------
// 万分之几换成百分数：500 → 5%，250 → 2.5%
const pct = (bp: number) => `${Math.round(bp) / 100}%`
const ruleRows = computed(() => {
  const b = board.value
  if (!b) return []
  const list = [
    { key: 'rate', name: '酒水', val: b.rateBp > 0 ? `按折后实收 ${pct(b.rateBp)}` : '不计提成' },
    { key: 'fixed', name: '指定酒款', val: b.fixedCount ? `${b.fixedCount} 款` : '无' }
  ]
  // 团购套餐：单设了每份提成的才有这一行（没单设的按全店比例算）
  if (b.grouponCount) list.push({ key: 'groupon', name: '团购套餐', val: `${b.grouponCount} 个` })
  list.push({ key: 'refund', name: '退款', val: '按杯扣回' }, { key: 'owner', name: '店主', val: '不计提成' })
  return list
})
</script>

<template>
  <view class="pf" :class="{ wide }">
    <view class="pf-side-col">
      <view class="pf-tops">
        <view class="card pf-top">
          <view class="pf-top-lab"><view class="dot dot-green"></view><text>{{ lab }}业绩</text></view>
          <text class="pf-top-num serif">{{ minusSign(total.amount) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(total.amount)) }}</text>
        </view>
        <view v-if="commissionOn" class="card pf-top">
          <view class="pf-top-lab"><view class="dot pf-dot-silver"></view><text>{{ lab }}提成</text></view>
          <text class="pf-top-num serif">{{ minusSign(total.commission) }}<text class="money-sign">¥</text>{{ yuan(Math.abs(total.commission)) }}</text>
        </view>
      </view>

      <view v-if="wide && board" class="pf-rule-wrap">
        <view class="pf-head tap" @click="ruleOpen = true"><text class="lab">提成规则</text><image class="pf-head-icon" src="/static/icons/chevron.svg" /></view>
        <view class="card pf-rule tap" @click="ruleOpen = true">
          <view v-for="x in ruleRows" :key="x.key" class="pf-rule-row"><text>{{ x.name }}</text><text class="pf-rule-val">{{ x.val }}</text></view>
        </view>
      </view>
    </view>

    <view class="pf-main-col">
      <view class="pf-head">
        <text class="lab">业绩排行</text>
        <view class="pf-ranges">
          <text v-for="r in RANGES" :key="r.key" class="pf-range tap" :class="{ 'is-on': range === r.key }" @click="pick(r.key)">{{ r.name }}</text>
        </view>
      </view>
      <view class="card pf-list">
        <view v-for="r in rows" :key="r.key" class="pf-row">
          <view class="pf-row-top">
            <text class="pf-rank serif">{{ r.rank }}</text>
            <view class="pf-avatar serif">{{ r.initial }}</view>
            <view class="pf-who">
              <text class="pf-name">{{ r.name }}</text>
              <text class="pf-sub">{{ r.count }} 单</text>
            </view>
            <text class="pf-amt serif">{{ r.minus }}<text class="money-sign">¥</text>{{ r.money }}</text>
          </view>
          <view class="pf-track"><view class="pf-fill" :style="`width: ${r.width}%`"></view></view>
          <text v-if="r.selfOrder" class="pf-note">不计个人业绩</text>
          <text v-else-if="r.noCommission" class="pf-note">不计提成</text>
          <text v-else-if="r.commission" class="pf-note">提成 <text class="pf-note-val">{{ r.commission }}</text><text v-if="r.clawback">{{ ' · 退款扣回 ' + r.clawback }}</text></text>
        </view>
        <text v-if="board && !rows.length" class="wk-empty">{{ range === 'today' ? '今天' : lab }}还没有结清的单</text>
      </view>

      <template v-if="!wide && board">
        <view class="pf-head tap" @click="ruleOpen = true"><text class="lab">提成规则</text><image class="pf-head-icon" src="/static/icons/chevron.svg" /></view>
        <view class="card pf-rule tap" @click="ruleOpen = true">
          <view v-for="x in ruleRows" :key="x.key" class="pf-rule-row"><text>{{ x.name }}</text><text class="pf-rule-val">{{ x.val }}</text></view>
        </view>
      </template>

      <!-- 提成规则的每一款（固定在屏幕上；放在列里面，不占左右两列之间的位置） -->
      <RuleSheet :show="ruleOpen" :wide="wide" @close="ruleOpen = false" />
    </view>
  </view>
</template>

<style>
.pf-tops {
  display: flex;
  gap: 12px;
}
.pf-top {
  flex: 1;
  min-width: 0;
  height: 78px;
  border-radius: 18px;
  padding: 14px 16px;
}
.pf-top-lab {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 12px;
  line-height: 16px;
  letter-spacing: 0.06em;
  color: var(--mute);
}
.pf-dot-silver {
  background: var(--txt2);
}
.pf-top-num {
  display: block;
  margin-top: 6px;
  font-size: 22px;
  line-height: 28px;
  font-weight: 600;
}
.pf-head {
  margin-top: 14px;
  height: 24px;
  padding: 0 6px;
  display: flex;
  align-items: center;
}
/* "提成规则 ›"：点开看每一款 */
.pf-head-icon {
  margin-left: 4px;
  width: 12px;
  height: 12px;
  flex: none;
}
.pf-ranges {
  margin-left: auto;
  display: flex;
  gap: 14px;
}
.pf-range {
  font-size: 13px;
  line-height: 24px;
  color: var(--mute);
}
.pf-range.is-on {
  font-weight: 600;
  color: #fff;
}
.pf-list {
  margin-top: 10px;
  border-radius: 20px;
  padding: 2px 18px;
}
.pf-row {
  padding: 14px 0 13px;
  border-bottom: 0.5px solid var(--hair);
}
.pf-row:last-child {
  border-bottom: 0;
}
.pf-row-top {
  display: flex;
  align-items: center;
}
.pf-rank {
  width: 18px;
  flex: none;
  font-size: 14px;
  font-weight: 600;
  color: var(--mute);
}
.pf-avatar {
  width: 40px;
  height: 40px;
  flex: none;
  border-radius: 20px;
  background: rgba(255, 255, 255, 0.07);
  border: 0.5px solid var(--hair);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 16px;
  font-weight: 600;
}
.pf-who {
  margin-left: 12px;
  flex: 1;
  min-width: 0;
}
.pf-name {
  display: block;
  font-size: 16px;
  line-height: 22px;
  font-weight: 600;
  color: #fff;
}
.pf-sub {
  display: block;
  font-size: 12px;
  line-height: 16px;
  color: var(--mute);
}
.pf-amt {
  flex: none;
  font-size: 20px;
  font-weight: 600;
}
.pf-track {
  margin: 11px 0 0 70px;
  height: 3px;
  border-radius: 2px;
  background: rgba(255, 255, 255, 0.08);
  overflow: hidden;
}
.pf-fill {
  height: 3px;
  border-radius: 2px;
  background: linear-gradient(90deg, #8a8c95, #f3f4f8);
}
.pf-note {
  display: block;
  margin: 7px 0 0 70px;
  font-size: 12px;
  line-height: 16px;
  color: var(--mute);
}
.pf-note-val {
  color: var(--txt);
}
.pf-rule {
  margin-top: 10px;
  border-radius: 20px;
  padding: 2px 18px;
}
.pf-rule-row {
  height: 48px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-bottom: 0.5px solid var(--hair);
  font-size: 15px;
  color: var(--txt2);
}
.pf-rule-row:last-child {
  border-bottom: 0;
}
.pf-rule-val {
  color: #fff;
}
/* 平板横屏：左边排行，右边是两个数和规则 */
.pf.wide {
  display: flex;
  align-items: flex-start;
  gap: 20px;
}
.pf.wide .pf-main-col {
  flex: 1;
  min-width: 0;
  order: 1;
}
.pf.wide .pf-side-col {
  width: 400px;
  flex: none;
  order: 2;
}
.pf.wide .pf-main-col > .pf-head:first-child {
  margin-top: 0;
}
.pf.wide .pf-rule-wrap {
  margin-top: 8px;
}
</style>
