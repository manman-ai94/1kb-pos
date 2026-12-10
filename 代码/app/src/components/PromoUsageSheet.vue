<!--
  优惠用量（整改 D）：老板工作台"优惠 · 5 次 · ¥96"点开。手机从底部滑出，平板上在屏幕中间。
  上面切今天、本周、本月（按营业日）；一行一条预设优惠"熟客 9 折　2 次　¥40.80"，让得多的在前（后端排好的）；最下面合计。没有写"暂无"。
  怎么数是后端定的：打折、满减按结清的单数（反结账的减掉，挂着让了 0 元的不算）；送酒按送的次数，送了又退的冲掉钱、次数不减；
    结清后的退款不改这个数。所以次数、钱都可能是负的（反结账冲掉了以前结的单）：写成 −1 次、−¥68。
  要能看营业数，店里开通了预设优惠（老板工作台本来就只给能看营业数的人）。每次打开回到"今天"重新取。
  平台刚关掉这个模块（报"还没开通"）：从开通名单里拿掉，工作台上那一行跟着消失。
-->
<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import * as Api from '@/api/bar'
import type { PromoUsage, PromoUsageRange } from '@/api/bar'
import type { ApiError } from '@/utils/request'
import { dropModule } from '@/utils/session'
import { minusSign, money } from '@/utils/format'

const props = defineProps<{ show: boolean; wide: boolean }>()
const emit = defineEmits<{ (e: 'close'): void }>()

const RANGES: { key: PromoUsageRange; name: string }[] = [
  { key: 'today', name: '今天' },
  { key: 'week', name: '本周' },
  { key: 'month', name: '本月' }
]
const range = ref<PromoUsageRange>('today')
const usage = ref<PromoUsage | null>(null)
const error = ref('')

// 切得快的时候只认最后一次取回来的
let seq = 0
const load = async () => {
  const n = ++seq
  error.value = ''
  try {
    const u = await Api.getPromoUsage(range.value)
    if (n === seq) usage.value = u
  } catch (e) {
    if (n !== seq) return
    usage.value = null
    const err = e as ApiError
    error.value = err.message
    if (err.code === Api.MODULE_OFF) dropModule('promo')
  }
}
const pick = (r: PromoUsageRange) => {
  if (range.value === r) return
  range.value = r
  usage.value = null
  load()
}
// 每次打开：回到今天，重新取（工作台上那一行写的是今天的数）
watch(
  () => props.show,
  (on) => {
    if (!on) return
    range.value = 'today'
    usage.value = null
    load()
  }
)

// 几次：负数也用"−"
const times = (n: number) => `${minusSign(n)}${Math.abs(n)} 次`
// 让得多的在前（后端排好了，这里再排一遍；一样多的照后端的先后）
const rows = computed(() =>
  [...(usage.value?.list || [])]
    .sort((a, b) => b.amount - a.amount)
    .map((l) => ({ key: l.promoId, name: l.name, count: times(l.count), amount: money(l.amount) }))
)
const total = computed(() => (usage.value && rows.value.length ? { count: times(usage.value.count), amount: money(usage.value.amount) } : null))
</script>

<template>
  <view class="mask" :class="{ 'is-open': show }" style="z-index: 40" @click="emit('close')"></view>
  <view class="sheet card" :class="{ 'is-open': show, 'is-center': wide }" style="z-index: 41">
    <view v-if="!wide" class="sheet-bar"></view>
    <text class="fm-title serif">优惠</text>
    <view class="seg pu-seg">
      <view v-for="r in RANGES" :key="r.key" class="seg-item tap" :class="{ 'is-on': range === r.key }" @click="pick(r.key)">{{ r.name }}</view>
    </view>
    <scroll-view scroll-y class="pu-scroll">
      <view v-for="x in rows" :key="x.key" class="kv-row">
        <text class="kv-key pu-name">{{ x.name }}</text>
        <text class="kv-note">{{ x.count }}</text>
        <text class="kv-val serif pu-amt">{{ x.amount }}</text>
      </view>
      <text v-if="usage && !rows.length" class="wk-empty">暂无</text>
    </scroll-view>
    <view v-if="total" class="kv-row is-total pu-total">
      <text class="kv-key">合计</text>
      <text class="kv-note">{{ total.count }}</text>
      <text class="kv-val serif pu-amt">{{ total.amount }}</text>
    </view>
    <text v-if="error" class="fm-err">{{ error }}</text>
  </view>
</template>

<style>
.pu-seg {
  margin-top: 14px;
  flex: none;
}
.pu-scroll {
  flex: none;
  max-height: 46vh;
  margin-top: 6px;
}
.pu-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
/* 金额右对齐、一样宽，几行的钱竖着对得齐 */
.pu-amt {
  min-width: 76px;
  font-size: 16px;
}
.pu-total {
  border-top: 0.5px solid var(--hair);
}
</style>
