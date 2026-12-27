<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 结账页的"选择签单挂账人"面板：照 Gemini 原型 openCreditSignerModal() 里 renderOverlay 的那一段原样搬的。
import { fmt, closeOverlay } from '../core'
import { commitCreditTab } from '../logic/checkout'

const props = defineProps<{ due: number; signers: string[] }>()
import { computed, onMounted, ref } from 'vue'
import { me } from '@/utils/session'
import { live, creditSignerChips } from '../live'
const name = ref('')
// 0.6.7 常用签单人（门店管理里维护的名单）：排在最前面，点一下把名字填进下面的框；以前签过的人里跟它重名的不再列一遍
const chips = ref<any[]>([])
onMounted(async () => { if (live.on) chips.value = await creditSignerChips() })
const rest = computed<string[]>(() => props.signers.filter((s) => !chips.value.some((c: any) => c.name === s)))
const showQuota = computed(() => live.on && !me.owner && !!(me.perms && me.perms.creditSignEnabled && me.perms.creditSignCap != null))
const creditCapYuan = computed(() => Number((me.perms && me.perms.creditSignCap) || 0) / 100)
const creditLeftYuan = computed(() => Math.max(0, Number((me.perms && me.perms.creditSignCap) || 0) - Number((me.perms && me.perms.creditInFlight) || 0)) / 100)
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3">
      <view class="flex items-center justify-between">
        <view>
          <view class="text-sm font-semibold">选择签单挂账人 · {{ fmt(due) }}</view>
          <view class="text-[10px] text-[#8E93A4] mt-0.5">签单记入未回款账本，绝不计入今日实收与结余</view>
          <view v-if="showQuota" class="text-[10px] text-[#CFD6E6] mt-0.5 font-mono-num">个人挂账可用额度 {{ fmt(creditLeftYuan) }} / 总额 {{ fmt(creditCapYuan) }}</view>
        </view>
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" @click="closeOverlay()">✕</view>
      </view>
      <view v-if="live.on && chips.length" class="flex items-center gap-2" data-qa="credit-signer-chips">
        <text class="text-[10px] text-[#8E93A4] shrink-0">常用签单人</text>
        <view class="flex items-center gap-1.5 overflow-x-auto no-scrollbar">
          <view v-for="c in chips" :key="c.id" class="as-btn px-2.5 py-1 rounded-full text-[10px] text-center shrink-0" :class="name === c.name ? 'btn-silver' : 'btn-dark'" :data-qa="'credit-signer-' + c.id" @click="name = c.name">{{ c.name }}</view>
        </view>
      </view>
      <view v-for="s in rest" :key="s" class="w-full py-3 px-4 rounded-xl btn-dark text-left text-xs flex justify-between" @click="commitCreditTab(s, due)"><text>{{ s }}</text><text class="text-[#CFD6E6]">确认签单</text></view>
      <!-- 新增签单人：原型没有这一行（它的名单是写死的）。新店只有"老板本人"，要能签给新的股东、协议客（Gemini 验收第 3 项） -->
      <view v-if="live.on" class="flex items-center gap-2">
        <input :value="name" placeholder="+ 新增签单人（称呼）" placeholder-style="color:#6A6E80" :maxlength="16" class="flex-1 px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" @input="name = ($event as any).detail.value" />
        <view class="as-btn px-4 py-2.5 rounded-full text-xs text-center" :class="name.trim() ? 'btn-silver' : 'btn-dark'" @click="name.trim() && commitCreditTab(name.trim(), due)">签给他</view>
      </view>
    </view>
  </view>
</template>
