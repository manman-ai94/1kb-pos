<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 客人端：一款酒的详情、选规格。照 Gemini 原型 openGuestDrinkDetailModal() 里拼的那一段原样搬的。
// 原型用 window._gSpec 记选中的规格、window._redrawGSpec 重画自己；这里是 tmp.gSpec，改了页面自己变。
import { computed } from 'vue'
import { state as _state, tmp as _tmp, fmt, closeOverlay } from '../core'
import { guestAddCart } from '../logic/guest'

const props = defineProps<{ menuId: string }>()
const state = _state as any
const tmp = _tmp as any

const m = computed(() => state.menu.find((x: any) => x.id === props.menuId))
const extra = computed(() => {
  const g = String(tmp.gSpec || '')
  return (/\+¥(\d+(\.\d+)?)/.exec(g) ? Number(/\+¥(\d+(\.\d+)?)/.exec(g)![1]) : 0)
})
</script>

<template>
  <view v-if="m" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view @click="closeOverlay()" class="absolute inset-0 bg-black/80 backdrop-blur-sm"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-4">
      <view class="flex items-start justify-between gap-2">
        <view>
          <view class="font-serif-bar text-lg text-[#F3F4F8]">{{ m.name }}</view>
          <view class="text-[11px] text-[#6A6E80] mt-0.5">{{ m.en }}</view>
          <view class="text-xs text-[#B4B8C7] mt-2">{{ m.desc }}</view>
        </view>
        <view @click="closeOverlay()" class="w-8 h-8 rounded-full btn-dark text-xs shrink-0 flex items-center justify-center">✕</view>
      </view>
      <view v-if="m.abv > 0" class="grid grid-cols-3 gap-2 p-3 rounded-2xl card-metal text-[10px] text-[#8E93A4]">
        <view>酒感 <text class="text-[#F3F4F8] ml-1">{{ '●'.repeat(m.abv) }}{{ '○'.repeat(5 - m.abv) }}</text></view>
        <view>甜度 <text class="text-[#F3F4F8] ml-1">{{ '●'.repeat(m.sweet) }}{{ '○'.repeat(5 - m.sweet) }}</text></view>
        <view>清爽 <text class="text-[#F3F4F8] ml-1">{{ '●'.repeat(m.fresh) }}{{ '○'.repeat(5 - m.fresh) }}</text></view>
      </view>
      <view>
        <view class="text-[11px] text-[#8E93A4] mb-2">选择冰度 / 规格</view>
        <view class="flex gap-2 flex-wrap">
          <view
            v-for="s in m.specs"
            :key="s"
            @click="tmp.gSpec = s"
            class="as-btn px-3.5 py-2 rounded-full text-xs text-center"
            :class="tmp.gSpec === s ? 'btn-silver' : 'btn-dark'"
          >{{ s }}</view>
        </view>
      </view>
      <view @click="guestAddCart(m.id, tmp.gSpec); closeOverlay()" class="as-btn w-full py-3.5 rounded-full btn-vapor text-xs text-center">
        加入酒单 · {{ fmt(m.price + extra) }}
      </view>
    </view>
  </view>
</template>
