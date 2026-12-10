<!--
  换桌、并台时选一张桌。选空桌是换桌，选已开台的桌是并台。
  选中之后要再点一下底下的按钮才执行（并台是合不回去的，多一步免得点错）。
  已开台的桌写应收（第 4 件，跟桌台格子一样：打折、减免、预设优惠、抹零、团购优惠都扣掉）。
  已结清还没清台的桌换不过去也并不进去，灰着写"已结清"；反结账中的单不能并，灰着写"反结账"。
-->
<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { Order, Table } from '@/api/bar'

export interface PickCell {
  table: Table
  /** 占着这张桌的单（进行中的，或者已结清还没清台的），空闲是空 */
  order: Order | null
  /** 应收，不带符号（"386"、"1,240.50"）。空闲是空串 */
  amount: string
  /** 应收是负数时的负号"−"（放在 ¥ 前面），平常是空串 */
  minus: string
}
const props = defineProps<{ show: boolean; wide: boolean; fromNo: string; cells: PickCell[]; busy: boolean; error: string }>()
const emit = defineEmits<{ (e: 'close'): void; (e: 'move', tableId: number): void; (e: 'merge', toOrderId: number, toTableId: number): void }>()

const pickedId = ref(0)
watch(
  () => props.show,
  () => (pickedId.value = 0)
)
// 每张桌能不能选：已结清的、反结账中的选不了
const tiles = computed(() =>
  props.cells.map((c) => ({
    ...c,
    off: !!c.order && (c.order.status === 1 || c.order.reopened),
    offText: c.order?.status === 1 ? '已结清' : '反结账'
  }))
)
const picked = computed(() => tiles.value.find((c) => c.table.id === pickedId.value && !c.off) || null)
const choose = (c: { table: Table; off: boolean }) => {
  if (!c.off) pickedId.value = c.table.id
}
const go = () => {
  const c = picked.value
  if (!c || props.busy) return
  if (c.order) emit('merge', c.order.id, c.table.id)
  else emit('move', c.table.id)
}
</script>

<template>
  <view class="mask" :class="{ 'is-open': show }" style="z-index: 30" @click="emit('close')"></view>
  <view class="sheet card" :class="{ 'is-open': show, 'is-center': wide }" style="z-index: 31">
    <view v-if="!wide" class="sheet-bar"></view>
    <view class="tp-head">
      <text class="tp-title serif">换桌 · 并台</text>
      <text class="tp-sub">{{ fromNo }}</text>
    </view>
    <scroll-view scroll-y class="tp-scroll">
      <view class="tp-grid">
        <view
          v-for="c in tiles"
          :key="c.table.id"
          class="tp-tile"
          :class="{ tap: !c.off, 'is-open': !!c.order && !c.off, 'is-off': c.off, 'is-sel': c.table.id === pickedId && !c.off }"
          @click="choose(c)"
        >
          <text class="tp-no serif">{{ c.table.no }}</text>
          <text v-if="c.off" class="tp-free">{{ c.offText }}</text>
          <text v-else-if="c.order" class="tp-amt serif">{{ c.minus }}<text class="money-sign">¥</text>{{ c.amount }}</text>
          <text v-else class="tp-free">空闲</text>
        </view>
      </view>
    </scroll-view>
    <text v-if="error" class="tp-err">{{ error }}</text>
    <view class="btn btn-silver tap" :class="{ 'btn-off': !picked || busy }" style="margin-top: 14px" @click="go">
      {{ picked ? (picked.order ? `并到 ${picked.table.no}` : `换到 ${picked.table.no}`) : '选一张桌' }}
    </view>
  </view>
</template>

<style>
.tp-head {
  display: flex;
  align-items: baseline;
}
.tp-title {
  font-size: 26px;
  line-height: 34px;
  font-weight: 600;
  color: #fff;
}
.tp-sub {
  margin-left: 12px;
  font-size: 14px;
  color: var(--mute);
}
.tp-scroll {
  flex: none;
  max-height: 46vh;
  margin-top: 14px;
}
.tp-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 10px;
  padding: 2px;
}
.tp-tile {
  height: 76px;
  border-radius: 14px;
  background: #18181b;
  border: 0.5px solid var(--hair);
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
}
.tp-tile.is-open {
  background: linear-gradient(180deg, rgba(207, 214, 230, 0.24) 0%, rgba(207, 214, 230, 0.07) 100%);
  border-color: rgba(207, 214, 230, 0.55);
}
/* 选不了的桌：整块变淡 */
.tp-tile.is-off {
  opacity: 0.38;
}
.tp-tile.is-sel {
  box-shadow: 0 0 0 2px #f3f4f8;
}
.tp-no {
  font-size: 18px;
  line-height: 22px;
  font-weight: 600;
  color: var(--txt2);
}
.tp-tile.is-open .tp-no {
  color: #fff;
}
.tp-free {
  margin-top: auto;
  font-size: 12px;
  color: var(--mute);
}
.tp-amt {
  margin-top: auto;
  font-size: 15px;
  font-weight: 600;
  color: #fff;
}
.tp-err {
  margin-top: 10px;
  font-size: 13px;
  color: var(--red);
}
</style>
