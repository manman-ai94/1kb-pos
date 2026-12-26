<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.6.7 手机管店 · 高毛利单品固定提成：母本没有这一块，照门店管理现成弹层的样子拼的。只有店主。
//   productId = 0：新增。从本店在售（没下架）、还没有固定提成的酒里挑一款，填每瓶提多少元。
//   productId > 0：改这一款每瓶提多少。
// 点保存直接存（跟充卡档位一样；每存一次是一版新规则）。金额填的是元，提交时换成分；0 是这款不计提成。
import { computed, ref } from 'vue'
import { state as coreState, fmt, closeOverlay } from '../../v62/core'
import { live, shopSetSpecial } from '../shopLive'
import { yuan } from '../../v62/live/shared'

const props = defineProps<{ productId: number }>()
const state = coreState as any
const rule = computed<any>(() => (state.shop && state.shop.rule) || {})
const had = computed<any[]>(() => rule.value.products || [])
const cur = computed<any>(() => (props.productId ? had.value.find((x: any) => x.productId === props.productId) || null : null))
// 能挑的酒：没下架、还没有固定提成的
const picks = computed<any[]>(() => ((state.shop && state.shop.products) || []).filter((m: any) => !m.off && !had.value.some((x: any) => x.productId === m.id)))
const pickId = ref(0)
const amount = ref(cur.value ? String(yuan(cur.value.amount)) : '')
const val = (e: any) => String(e.detail.value || '')
async function save() {
  if (live.busy) return
  const id = props.productId || pickId.value
  const m = cur.value || picks.value.find((x: any) => x.id === id)
  const v = Number(amount.value) || 0
  if (await shopSetSpecial(id, amount.value, '已保存：《' + (m ? m.name : '') + '》每瓶提 ' + fmt(v))) closeOverlay()
}
</script>

<template>
  <view v-if="live.on" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/82 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3" data-qa="shop-special-sheet">
      <view class="flex items-center justify-between">
        <view>
          <view class="text-sm font-semibold text-[#F4F6FA]">{{ cur ? '固定提成 · ' + cur.name : '新增固定提成' }}</view>
          <view class="text-[10px] text-[#8E95A8] mt-0.5">优先于全店比例 · 保存即生效为新一版规则</view>
        </view>
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" data-qa="shop-special-close" @click="closeOverlay()">✕</view>
      </view>
      <template v-if="!cur">
        <view class="text-[10.5px] text-[#8E95A8]">选一款在售酒品</view>
        <view v-if="!picks.length" class="p-2.5 rounded-xl bg-white/[0.03] border border-white/[0.06] text-[10.5px] text-[#9DA4B8]">在售酒品都已设固定提成</view>
        <view v-else style="max-height:190px;overflow-y:auto;">
          <view class="grid grid-cols-2 gap-2">
            <view v-for="m in picks" :key="m.id" class="py-2 px-3 rounded-xl text-xs text-left flex items-center justify-between gap-2" :class="m.id === pickId ? 'btn-silver' : 'btn-dark'" :data-qa="'shop-special-pick-' + m.id" @click="pickId = m.id">
              <text class="truncate min-w-0">{{ m.name }}</text>
              <text class="font-mono-num text-[10px] shrink-0">{{ fmt(m.price) }}</text>
            </view>
          </view>
        </view>
      </template>
      <view class="text-[10px] text-[#8E95A8]">每瓶提多少（元）</view>
      <input type="digit" :value="amount" placeholder="每瓶提多少（元）" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="shop-special-amount" @input="amount = val($event)" />
      <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center" data-qa="shop-special-save" @click="save()">保存固定提成</view>
    </view>
  </view>
</template>
