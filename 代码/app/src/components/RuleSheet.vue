<!--
  提成规则（整改 D）：店员工作台"我的业绩"标题右边点开，业绩页的规则摘要也能点开。手机从底部滑出，平板上在屏幕中间。
  几行，从上往下：
    酒水 · 按折后实收 5%（全店统一比例，按打了折以后实收的钱算；比例是 0 写"不计提成"）
    指定酒款每款一行：麦卡伦 12 年 · 每份 ¥30（填 0 的写"不计提成"）
    团购套餐每个一行，名字后面一个平台小标签：双人特调 美团 · 每份 ¥10（整改 C 的套餐提成；没单设的套餐按全店比例算，不列）
    退款 · 按杯扣回；店主 · 不计提成
  最下面一行小字：这一版从哪个营业日起算（"11月1日起"；班没交、过了早上 6 点改的规则算开班那天）。从没设过规则写"暂无"。
  酒单上删掉了的酒、后台删掉了的套餐不列（点不到了；店主下次保存规则时自动去掉）。
  数据来自 /bar/perf/rule（开通了业绩和提成人人能看），每次打开重新取。改规则在电脑上的店铺后台。
  平台刚关掉这个模块（报"还没开通"）：从开通名单里拿掉，入口跟着消失。
-->
<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import * as Api from '@/api/bar'
import type { PerfRule } from '@/api/bar'
import type { ApiError } from '@/utils/request'
import { bizToday, dropModule, naturalBizDate } from '@/utils/session'
import { money, monthDay } from '@/utils/format'
import { platformName } from '@/utils/groupon'

const props = defineProps<{ show: boolean; wide: boolean }>()
const emit = defineEmits<{ (e: 'close'): void }>()

const rule = ref<PerfRule | null>(null)
const error = ref('')
// 连着开关几次时只认最后一次取回来的
let seq = 0
const load = async () => {
  const n = ++seq
  error.value = ''
  try {
    const r = await Api.getPerfRule()
    if (n === seq) rule.value = r
  } catch (e) {
    if (n !== seq) return
    const err = e as ApiError
    error.value = err.message
    if (err.code === Api.MODULE_OFF) dropModule('perf')
  }
}
watch(
  () => props.show,
  (on) => {
    if (on) load()
  }
)

// 万分之几换成百分数：500 → 5%，250 → 2.5%
const pct = (bp: number) => `${Math.round(bp) / 100}%`
const perUnit = (fen: number) => (fen > 0 ? `每份 ${money(fen)}` : '不计提成')

interface Line {
  key: string
  name: string
  /** 团购套餐的平台（美团、抖音） */
  tag?: string
  val: string
}
// 从没设过规则：没有生效的日子
const unset = computed(() => !!rule.value && !rule.value.effectiveFrom)
const lines = computed<Line[]>(() => {
  const r = rule.value
  if (!r || unset.value) return []
  const list: Line[] = []
  const tiers = Array.isArray(r.waiterTiers) ? r.waiterTiers : []
  if (tiers.length) {
    tiers.forEach((t, idx) => {
      const rangeText = t.maxAmount != null ? `${money(t.minAmount)}~${money(t.maxAmount)}（不含上限）` : `${money(t.minAmount)}以上`
      list.push({ key: 't' + idx, name: `服务员第 ${idx + 1} 档`, val: `${rangeText} · ${pct(t.rateBp)}` })
    })
  } else {
    list.push({ key: 'tier0', name: '服务员业绩提成', val: '未设阶梯（默认 0%）' })
  }
  if (r.rateBp > 0) {
    list.push({ key: 'mktRate', name: '营销酒水比例', val: `按折后实收 ${pct(r.rateBp)}` })
  }
  for (const p of r.products || []) {
    if (!p.removed) {
      const val = Number(p.mode || 1) === 2 ? `按实收 ${pct(p.rateBp || 0)}` : perUnit(p.amount || 0)
      list.push({ key: 'p' + p.productId, name: p.name, val })
    }
  }
  for (const g of r.groupons || []) {
    if (!g.removed) list.push({ key: 'g' + g.grouponId, name: g.name, tag: platformName(g.platform), val: perUnit(g.amount) })
  }
  list.push({ key: 'refund', name: '退款', val: '按杯扣回' }, { key: 'owner', name: '店主', val: '不计提成' })
  return list
})
// 这一版从哪个营业日起：11月30日起。按营业日、不按日历日：班没交、过了半夜甚至过了早上 6 点改的规则，算开班那天
// （之后结的单也记在那天）。后端算好给（effectiveDate）；万一没有，按生效那一刻往前推 6 小时。不是今年的带上年份
const sinceText = computed(() => {
  const r = rule.value
  if (!r || !r.effectiveFrom) return ''
  const day = r.effectiveDate || naturalBizDate(r.effectiveFrom)
  const year = day.slice(0, 4) === bizToday().slice(0, 4) ? '' : `${day.slice(0, 4)}年`
  return `${year}${monthDay(day)}起`
})
</script>

<template>
  <view class="mask" :class="{ 'is-open': show }" style="z-index: 40" @click="emit('close')"></view>
  <view class="sheet card rs-sheet" :class="{ 'is-open': show, 'is-center': wide }" style="z-index: 41">
    <view v-if="!wide" class="sheet-bar"></view>
    <text class="fm-title serif">提成规则</text>
    <scroll-view scroll-y class="rs-scroll">
      <view v-for="x in lines" :key="x.key" class="kv-row">
        <view class="kv-key rs-key">
          <text class="rs-name">{{ x.name }}</text>
          <text v-if="x.tag" class="gp-tag">{{ x.tag }}</text>
        </view>
        <text class="kv-val">{{ x.val }}</text>
      </view>
      <text v-if="unset" class="wk-empty">暂无</text>
    </scroll-view>
    <text v-if="sinceText" class="rs-since">{{ sinceText }}</text>
    <text v-if="error" class="fm-err">{{ error }}</text>
  </view>
</template>

<style>
/* 几行字的面板，不用撑那么高 */
.sheet.rs-sheet {
  min-height: 0;
}
.rs-scroll {
  flex: none;
  max-height: 56vh;
  margin-top: 10px;
}
.rs-key {
  display: flex;
  align-items: center;
  gap: 8px;
}
.rs-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.rs-since {
  display: block;
  margin-top: 12px;
  font-size: 12px;
  line-height: 16px;
  color: var(--mute);
}
</style>
