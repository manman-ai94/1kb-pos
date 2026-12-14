<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.7.1 #8 登记存酒：勾选商品后点击存酒，输入手机号（在前必填）与姓名（选填）
import { tmp as coreTmp, closeOverlay } from '../core'
import { commitNewLocker } from '../logic/lockers'
import { live as liveOn } from '../live'

defineProps<{ slot: string; fromTable?: string }>()

const tmp = coreTmp as any
const val = (e: any) => e.detail.value
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3" data-qa="new-locker-modal">
      <view class="k63-op-head">
        <view class="k63-op-head-l">
          <view class="k63-op-back" @click="closeOverlay()">‹</view>
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F3F4F8]">{{ slot }} 登记存酒{{ fromTable ? ' · ' + fromTable : '' }}</view>
            <view class="text-[10px] text-[#8E93A4] mt-0.5">手机号必填，姓名可不填</view>
          </view>
        </view>
      </view>

      <input :value="tmp.nlWine" placeholder="存酒商品名称（必填）" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" data-qa="nl-wine" @input="tmp.nlWine = val($event)" />

      <!-- #8 手机号在前必填，姓名在后可不填 -->
      <view class="grid grid-cols-2 gap-2">
        <input type="number" :maxlength="11" :value="tmp.nlPhone" placeholder="手机号（必填）" placeholder-style="color:#6A6E80" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.14] font-mono-num text-xs text-[#F3F4F8]" data-qa="nl-phone" @input="tmp.nlPhone = val($event)" />
        <input :maxlength="16" :value="tmp.nlGuest" placeholder="姓名（可不填）" placeholder-style="color:#6A6E80" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" data-qa="nl-guest" @input="tmp.nlGuest = val($event)" />
      </view>

      <input v-if="liveOn.on" :value="tmp.nlPref" placeholder="口味备注（选填，如 加苏打水）" placeholder-style="color:#6A6E80" :maxlength="20" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" @input="tmp.nlPref = val($event)" />

      <view class="flex items-center justify-between text-xs">
        <text class="text-[#8E93A4]">剩余成数（1-10成）</text>
        <input type="number" min="1" max="10" :value="tmp.nlRemain" class="w-16 px-2 py-1 rounded-lg bg-[#08080C] border border-white/[0.1] text-center font-mono-num text-[#F3F4F8]" @input="tmp.nlRemain = Number(val($event))" />
      </view>

      <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center font-medium" data-qa="nl-submit" @click="commitNewLocker(slot)">确认入柜并生成存酒黑卡</view>
    </view>
  </view>
</template>
