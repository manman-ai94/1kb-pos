<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 弹层"存酒黑卡"：照 Gemini 原型 openLockerCardModal(slot) 里 renderOverlay 的那一段原样搬的。
// 打开：logic/lockers.ts 的 openLockerCardModal()（openOverlay('LockerCardModal', { slot })）。
import { computed } from 'vue'
import { state as coreState, tmp as coreTmp, closeOverlay } from '../core'
import { pickUpLocker, l_extend } from '../logic/lockers'

const props = defineProps<{ slot: string }>()

const state = coreState as any
const tmp = coreTmp as any
// 输入框里现在的字（模板里不写类型断言，小程序的模板编译不一定认）
const val = (e: any) => e.detail.value

const l = computed<any>(() => state.lockers.find((x: any) => x.slot === props.slot))
import { live as liveOn } from '../live'
</script>

<template>
  <view v-if="l" class="absolute inset-0 pointer-events-auto flex items-center justify-center p-5">
    <view class="absolute inset-0 bg-black/85 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative w-full max-w-[330px] rounded-[28px] card-crimson p-5 space-y-4 fade-in">
      <view class="flex items-center justify-between">
        <text class="font-display text-sm text-[#CFD6E6]">{{ l.slot }} 存酒黑卡 · {{ l.code }}</text>
        <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-xs text-center" @click="closeOverlay()">✕</view>
      </view>
      <view class="laser-line"></view>
      <view>
        <view class="font-serif-bar text-lg text-[#F3F4F8]">{{ l.wine }}</view>
        <view class="text-xs text-[#8E93A4] mt-1">{{ l.guest }}（尾号 {{ l.tail }}）· 余 {{ l.remain }} 成 · {{ l.inUseTable ? `正在 ${l.inUseTable} 饮用` : l.expireDays + '天到期' }}</view>
        <view v-if="l.cardNo" class="text-[11px] text-[#CFD6E6] font-mono-num mt-1">酒卡号 {{ l.cardNo }}{{ l.takeCode ? ' · 取酒号 ' + l.takeCode : '' }}</view>
        <!-- 熟客小抄里记的口味（原型的黑卡上没有这一行）：取酒的时候顺眼看到 -->
        <view v-if="liveOn.on && l.pref" class="text-xs text-[#8E93A4] mt-1">口味 · {{ l.pref }}</view>
      </view>
      <view>
        <view class="text-[10px] text-[#8E93A4] mb-1">核验完整手机号取酒（防冒领）</view>
        <input :value="tmp.verifyPhone" :placeholder="liveOn.on ? '输入完整手机号' : ''" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-black/40 border border-white/[0.12] font-mono-num text-xs text-[#F3F4F8] outline-none" @input="tmp.verifyPhone = val($event)" />
      </view>
      <!-- 取完以后还剩几成：原型是固定少 2 成，真数据下让店员点选（Gemini 验收第 7 项）。只剩 1 成的没得选，只能全部取完 -->
      <view v-if="liveOn.on && l.remain > 1">
        <view class="text-[10px] text-[#8E93A4] mb-1">取酒留余量 · 取完还剩几成</view>
        <view class="flex flex-wrap gap-1.5">
          <view v-for="n in l.remain - 1" :key="n" class="as-btn px-2.5 py-1 rounded-full text-[10px] font-mono-num text-center" :class="Number(tmp.keepRemain) === n ? 'btn-silver' : 'btn-dark'" @click="tmp.keepRemain = n">{{ n }} 成</view>
        </view>
      </view>
      <view class="grid grid-cols-2 gap-2 text-xs">
        <view class="as-btn py-2.5 rounded-full btn-silver text-center" @click="pickUpLocker(slot, false)">取酒留余量</view>
        <view class="as-btn py-2.5 rounded-full btn-vapor text-center" @click="pickUpLocker(slot, true)">全部取完</view>
      </view>
      <view class="as-btn w-full py-2 rounded-full btn-dark text-[11px] text-center" @click="l_extend(slot)">延期 30 天</view>
    </view>
  </view>
</template>
