<!--
  点单页上选团购套餐的面板（有任选的套餐才弹，只有固定酒的套餐点加号直接加进"本次"）。
  手机上从底部滑出，平板上在屏幕中间，照选规格的面板。
  从上往下：名字、平台、团购价；固定的几杯只是字（"金汤力 × 1"，指定了规格的"麦卡伦 12 年 · 整瓶 × 1"）；
    任选的每一组一行小字"任选 2 杯"，下面每款一行，名字加小加减号（可以重复挑同一款，挑满了加号变灰），沽清的灰掉，下架的不列；
    份数；主按钮"加入 ¥99"，任选没挑够时是灰的，写"还差 1 杯"。
  点几份，每一份都按同一种挑法；客人要不同挑法就分开加。挑的是哪几款由外面带着下单（PlaceItem.picks），价钱由后端算。
  酒名、在不在售看外面传进来的酒单（点单页已经取好的，下架的不在里面）；酒单上找不到的用套餐里存的名字。
-->
<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import type { Groupon, Product, SetPick } from '@/api/bar'
import { yuan } from '@/utils/format'
import { PLATFORM } from '@/utils/groupon'

const props = defineProps<{
  show: boolean
  wide: boolean
  groupon: Groupon | null
  /** 点单页取好的酒单（下架的不在里面） */
  products: Product[]
}>()
const emit = defineEmits<{ (e: 'close'): void; (e: 'add', picks: SetPick[], quantity: number): void }>()

const qty = ref(1)
// 任选挑了几杯：键是"第几组:哪款酒"
const chosen = reactive<Record<string, number>>({})
const keyOf = (line: number, productId: number) => `${line}:${productId}`
// 面板打开、换了一个套餐，回到初始状态
watch(
  () => `${props.show}|${props.groupon?.id}`,
  () => {
    qty.value = 1
    Object.keys(chosen).forEach((k) => delete chosen[k])
  }
)

const byId = computed(() => new Map(props.products.map((p) => [p.id, p])))
const nameOf = (productId: number, saved?: string) => byId.value.get(productId)?.name || saved || ''
// 固定的几杯：金汤力 × 1；指定了规格的：麦卡伦 12 年 · 整瓶 × 1
const fixed = computed(() =>
  (props.groupon?.contents || [])
    .map((l, line) => ({ l, line }))
    .filter(({ l }) => l.productIds.length === 1)
    .map(({ l, line }) => ({
      line,
      text: [nameOf(l.productIds[0], l.names?.[0]), ...(l.specs || []).map((s) => s.option)].join(' · ') + ` × ${l.qty}`
    }))
)
// 任选的几组：每款挑了几杯；沽清的灰掉，下架的（不在酒单里）不列
const groups = computed(() =>
  (props.groupon?.contents || [])
    .map((l, line) => ({ l, line }))
    .filter(({ l }) => l.productIds.length > 1)
    .map(({ l, line }) => {
      const options = l.productIds
        .map((id, i) => ({ id, name: nameOf(id, l.names?.[i]), p: byId.value.get(id) }))
        .filter((o) => !!o.p)
        .map((o) => ({ id: o.id, name: o.name, out: o.p!.status !== 0, n: chosen[keyOf(line, o.id)] || 0 }))
      const picked = options.reduce((s, o) => s + o.n, 0)
      return { line, qty: l.qty, options, picked, full: picked >= l.qty }
    })
)
// 任选一共还差几杯
const short = computed(() => groups.value.reduce((s, g) => s + Math.max(0, g.qty - g.picked), 0))
const total = computed(() => yuan((props.groupon?.price || 0) * qty.value))

const plus = (line: number, productId: number) => {
  const g = groups.value.find((x) => x.line === line)
  const o = g?.options.find((x) => x.id === productId)
  if (!g || !o || o.out || g.full) return
  chosen[keyOf(line, productId)] = o.n + 1
}
const minus = (line: number, productId: number) => {
  const k = keyOf(line, productId)
  if (chosen[k] > 0) chosen[k] -= 1
}
const go = () => {
  if (!props.groupon || short.value > 0) return
  const picks: SetPick[] = []
  for (const g of groups.value) for (const o of g.options) if (o.n > 0) picks.push({ line: g.line, productId: o.id, quantity: o.n })
  emit('add', picks, qty.value)
}
</script>

<template>
  <view class="mask" :class="{ 'is-open': show }" style="z-index: 20" @click="emit('close')"></view>
  <view class="sheet card sp" :class="{ 'is-open': show, 'is-center': wide }" style="z-index: 21">
    <view v-if="!wide" class="sheet-bar"></view>
    <template v-if="groupon">
      <view class="sp-head">
        <text class="sp-name serif">{{ groupon.name }}</text>
        <text class="gp-tag">{{ PLATFORM[groupon.platform] }}</text>
      </view>
      <text class="sp-price serif"><text class="money-sign">¥</text>{{ yuan(groupon.price) }}</text>

      <scroll-view scroll-y class="sp-body">
        <view v-if="fixed.length" class="sp-fixed">
          <text v-for="f in fixed" :key="f.line" class="sp-fixed-row">{{ f.text }}</text>
        </view>
        <view v-for="g in groups" :key="g.line" class="sp-group">
          <text class="lab">任选 {{ g.qty }} 杯</text>
          <view v-for="o in g.options" :key="o.id" class="sp-opt" :class="{ 'is-out': o.out }">
            <text class="sp-opt-name serif">{{ o.name }}</text>
            <text v-if="o.out" class="sp-opt-out">沽清</text>
            <view v-else class="stepper stepper-sm">
              <template v-if="o.n > 0">
                <view class="st-btn tap" @click="minus(g.line, o.id)"><image class="st-icon" src="/static/icons/minus.svg" /></view>
                <text class="st-num serif">{{ o.n }}</text>
              </template>
              <view class="st-btn st-plus tap" :class="{ 'btn-off': g.full }" @click="plus(g.line, o.id)"><image class="st-icon" src="/static/icons/plus-dark.svg" /></view>
            </view>
          </view>
        </view>
      </scroll-view>

      <view class="sp-qty">
        <text class="lab">份数</text>
        <view class="stepper" style="margin-left: auto">
          <view class="st-btn tap" @click="qty = Math.max(1, qty - 1)"><image class="st-icon" src="/static/icons/minus.svg" /></view>
          <text class="st-num serif">{{ qty }}</text>
          <view class="st-btn st-plus tap" @click="qty = Math.min(99, qty + 1)"><image class="st-icon" src="/static/icons/plus-dark.svg" /></view>
        </view>
      </view>
      <view class="btn btn-silver tap sp-go" :class="{ 'btn-off': short > 0 }" @click="go">{{ short > 0 ? `还差 ${short} 杯` : `加入 ¥${total}` }}</view>
    </template>
  </view>
</template>

<style>
.sp {
  height: auto;
  max-height: 84vh;
}
.sp-head {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.sp-name {
  min-width: 0;
  font-size: 26px;
  line-height: 34px;
  font-weight: 600;
  color: #fff;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sp-price {
  display: block;
  margin-top: 4px;
  font-size: 20px;
  line-height: 26px;
  font-weight: 500;
  color: var(--txt2);
}
/* 任选的酒多的时候中间这一段自己滚，名字和按钮不动 */
.sp-body {
  margin-top: 8px;
  max-height: 46vh;
}
.sp-fixed {
  padding: 10px 0 2px;
}
.sp-fixed-row {
  display: block;
  font-size: 15px;
  line-height: 26px;
  color: var(--txt2);
}
.sp-group {
  margin-top: 16px;
}
.sp-opt {
  min-height: 52px;
  display: flex;
  align-items: center;
  gap: 12px;
}
.sp-opt + .sp-opt {
  border-top: 0.5px solid var(--hair);
}
.sp-opt-name {
  flex: 1;
  min-width: 0;
  font-size: 17px;
  font-weight: 600;
  color: var(--txt);
}
.sp-opt.is-out .sp-opt-name {
  opacity: 0.4;
}
.sp-opt-out {
  flex: none;
  font-size: 13px;
  color: var(--mute);
}
.sp-qty {
  margin-top: 18px;
  display: flex;
  align-items: center;
}
.sp-go {
  margin-top: 20px;
  flex: none;
}
</style>
