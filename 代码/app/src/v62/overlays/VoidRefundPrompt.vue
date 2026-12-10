<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 退品 / 原路退款选原因的小弹窗：照 Gemini 原型 promptVoidOrRefund(itemUid, isRefund) 里那一段 HTML 原样搬的。
// 打开：openOverlay('VoidRefundPrompt', { itemUid, isRefund })。点外面、点"取消"回到桌台详情（原型也是）。
import { computed } from 'vue'
import { renderTableDetailSheet, confirmVoidOrRefund } from '../logic/tables'

const props = defineProps<{ itemUid: string; isRefund: boolean }>()

const reasons = computed(() => (props.isRefund ? ['酒水售罄', '客人点错', '口感不合'] : ['点错了', '客人换酒', '出酒过慢']))
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex items-center justify-center p-5">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="renderTableDetailSheet()"></view>
    <view class="relative w-full max-w-[320px] rounded-[24px] bg-[#13131A] border border-white/[0.12] p-5 space-y-3.5 fade-in">
      <view class="text-sm font-semibold">{{ isRefund ? '已付酒水 · 原路退款原因' : '退品原因（记入风控）' }}</view>
      <view class="space-y-2">
        <view v-for="r in reasons" :key="r" class="w-full py-2.5 px-3.5 rounded-xl btn-dark text-left text-xs flex justify-between" @click="confirmVoidOrRefund(itemUid, r, isRefund)"><text>{{ r }}</text><text class="text-[#E06478]">确认</text></view>
      </view>
      <view class="as-btn w-full py-2 text-xs text-[#8E93A4] text-center" @click="renderTableDetailSheet()">取消</view>
    </view>
  </view>
</template>
