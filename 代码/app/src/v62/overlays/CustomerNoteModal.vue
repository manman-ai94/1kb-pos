<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 熟客小抄（2026-12-10 加的，Gemini 拍板）：原型里"偏爱少糖老冰"只在演示数据里有，界面上没有填它的地方。
// 从桌台详情顶上的熟客那一行点进来：还没填熟客的桌先填尾号和称呼，再点几个口味、或者手写一句（最多 15 个字）。
// 样子照"记一笔"那个弹层（居中的一块、原型自己的样式）。打开：live.ts 的 openCustomerNote(tid)。
import { computed } from 'vue'
import { tmp as coreTmp, closeOverlay } from '../core'
import { saveCustomerNote } from '../live'

defineProps<{ tid: string; bound: boolean }>()
const tmp = coreTmp as any
const TAGS = ['少糖', '老冰球', '少冰', '泥煤党', '零酒精']
const on = (t: string) => (tmp.cnTags || []).includes(t)
const flip = (t: string) => { tmp.cnTags = on(t) ? tmp.cnTags.filter((x: string) => x !== t) : [...(tmp.cnTags || []), t] }
const val = (e: any) => e.detail.value
const ready = computed(() => /^\d{4}$/.test(String(tmp.cnTail || '')))
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex items-center justify-center p-5">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative w-full max-w-[320px] rounded-[24px] bg-[#13131A] border border-white/[0.12] p-5 space-y-3.5 fade-in">
      <view class="text-sm font-semibold">{{ tid }} 熟客口味</view>
      <view class="grid grid-cols-2 gap-2">
        <input :value="tmp.cnName" placeholder="称呼（如 林先生）" placeholder-style="color:#6A6E80" :maxlength="12" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" @input="tmp.cnName = val($event)" />
        <input type="number" :value="tmp.cnTail" :disabled="bound" placeholder="手机尾号 4 位" placeholder-style="color:#6A6E80" :maxlength="4" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="tmp.cnTail = val($event)" />
      </view>
      <view class="flex flex-wrap gap-1.5">
        <view v-for="t in TAGS" :key="t" class="as-btn px-3 py-1 rounded-full text-[10px] text-center" :class="on(t) ? 'btn-silver' : 'btn-dark'" @click="flip(t)">{{ t }}</view>
      </view>
      <input :value="tmp.cnNote" placeholder="手写一句（最多 15 个字）" placeholder-style="color:#6A6E80" :maxlength="15" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" @input="tmp.cnNote = val($event)" />
      <view class="as-btn w-full py-3 rounded-full text-xs text-center" :class="ready ? 'btn-silver' : 'btn-dark'" @click="saveCustomerNote(tid)">记下，下次带出来</view>
    </view>
  </view>
</template>
