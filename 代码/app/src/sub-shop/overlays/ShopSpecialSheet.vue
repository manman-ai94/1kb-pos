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
const commMode = ref<1 | 2>(cur.value && Number(cur.value.mode) === 2 ? 2 : 1)
const amount = ref(cur.value && Number(cur.value.mode || 1) !== 2 ? String(yuan(cur.value.amount)) : '')
const ratePct = ref(cur.value && Number(cur.value.mode) === 2 ? String((Number(cur.value.rateBp) || 0) / 100) : '5')
const val = (e: any) => String(e.detail.value || '')
async function save() {
  if (live.busy) return
  const id = props.productId || pickId.value
  const m = cur.value || picks.value.find((x: any) => x.id === id)
  if (commMode.value === 2) {
    const pct = Number(ratePct.value) || 0
    if (await shopSetSpecial(id, 0, '已保存：《' + (m ? m.name : '') + '》按实收提 ' + pct + '%', 2, ratePct.value)) closeOverlay()
    return
  }
  const v = Number(amount.value) || 0
  if (await shopSetSpecial(id, amount.value, '已保存：《' + (m ? m.name : '') + '》每瓶提 ' + fmt(v), 1)) closeOverlay()
}
</script>

<template>
  <view v-if="live.on" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/82 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3" data-qa="shop-special-sheet">
      <view class="flex items-center gap-2.5">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-sm flex items-center justify-center shrink-0" data-qa="shop-special-close" @click="closeOverlay()">‹</view>
        <view class="min-w-0 flex-1">
          <view class="text-sm font-semibold text-[#F4F6FA] truncate">{{ cur ? '单品提成 · ' + cur.name : '新增单品提成' }}</view>
          <view class="text-[10px] text-[#8E95A8] mt-0.5">优先于全店比例 · 保存即生效为新一版规则</view>
        </view>
      </view>
      <template v-if="!cur">
        <view class="text-[10.5px] text-[#8E95A8]">选一款在售酒品</view>
        <view v-if="!picks.length" class="p-2.5 rounded-xl bg-white/[0.03] border border-white/[0.06] text-[10.5px] text-[#9DA4B8]">在售酒品都已设单品提成</view>
        <view v-else style="max-height:190px;overflow-y:auto;">
          <view class="grid grid-cols-2 gap-2">
            <view v-for="m in picks" :key="m.id" class="py-2 px-3 rounded-xl text-xs text-left flex items-center justify-between gap-2" :class="m.id === pickId ? 'btn-silver' : 'btn-dark'" :data-qa="'shop-special-pick-' + m.id" @click="pickId = m.id">
              <text class="truncate min-w-0">{{ m.name }}</text>
              <text class="font-mono-num text-[10px] shrink-0">{{ fmt(m.price) }}</text>
            </view>
          </view>
        </view>
      </template>
      <view class="grid grid-cols-2 gap-2">
        <view class="as-btn py-2 rounded-xl text-xs text-center" :class="commMode === 1 ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" @click="commMode = 1">固定金额(元/瓶)</view>
        <view class="as-btn py-2 rounded-xl text-xs text-center" :class="commMode === 2 ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" @click="commMode = 2">按实收比例(%)</view>
      </view>
      <template v-if="commMode === 1">
        <view class="text-[10px] text-[#8E95A8]">每瓶提多少（元）</view>
        <input type="digit" :value="amount" placeholder="每瓶提多少（元）" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="shop-special-amount" @input="amount = val($event)" />
      </template>
      <template v-else>
        <view class="text-[10px] text-[#8E95A8]">按实收比例（0–50%，步长 0.5%）</view>
        <input type="digit" :value="ratePct" placeholder="如：10" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="shop-special-rate" @input="ratePct = val($event)" />
      </template>
      <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center" data-qa="shop-special-save" @click="save()">保存单品提成</view>
    </view>
  </view>
</template>
