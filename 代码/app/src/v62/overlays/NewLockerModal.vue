<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 弹层"登记存酒"：照 Gemini 原型 openNewLockerModal(slot, fromTable) 里 renderOverlay 的那一段原样搬的。
// 打开：logic/lockers.ts 的 openNewLockerModal()（openOverlay('NewLockerModal', { slot, fromTable })）。
import { tmp as coreTmp, closeOverlay } from '../core'
import { commitNewLocker } from '../logic/lockers'

defineProps<{ slot: string; fromTable?: string }>()

const tmp = coreTmp as any
// 输入框里现在的字（模板里不写类型断言，小程序的模板编译不一定认）
const val = (e: any) => e.detail.value
import { live as liveOn } from '../live'
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3">
      <view class="flex items-center justify-between">
        <text class="text-sm font-semibold">{{ slot }} 登记存酒 {{ fromTable ? '· 来自 ' + fromTable : '' }}</text>
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" @click="closeOverlay()">✕</view>
      </view>
      <input :value="tmp.nlWine" placeholder="酒水名称" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8] outline-none" @input="tmp.nlWine = val($event)" />
      <view class="grid grid-cols-2 gap-2">
        <input :value="tmp.nlGuest" placeholder="称呼" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8] outline-none" @input="tmp.nlGuest = val($event)" />
        <input :value="tmp.nlPhone" placeholder="完整手机号" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8] outline-none" @input="tmp.nlPhone = val($event)" />
      </view>
      <!-- 口味备注：原型没有这一行。选填，记进这位客人的熟客小抄（Gemini 拍板） -->
      <input v-if="liveOn.on" :value="tmp.nlPref" placeholder="口味备注（选填，如 加苏打水）" placeholder-style="color:#6A6E80" :maxlength="20" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8] outline-none" @input="tmp.nlPref = val($event)" />
      <view class="flex items-center justify-between text-xs">
        <text class="text-[#8E93A4]">剩余成数（1-9成）</text>
        <input type="number" min="1" max="9" :value="tmp.nlRemain" class="w-16 px-2 py-1 rounded-lg bg-[#08080C] border border-white/[0.1] text-center font-mono-num" @input="tmp.nlRemain = Number(val($event))" />
      </view>
      <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center" @click="commitNewLocker(slot)">确认入柜并生成存酒黑卡</view>
    </view>
  </view>
</template>
