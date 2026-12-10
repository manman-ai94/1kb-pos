<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 弹层"记一笔零散现金支出"：照 Gemini 原型 openAddExpenseModal() 里 renderOverlay 的那一段原样搬的。
// 打开：logic/more.ts 的 openAddExpenseModal()（openOverlay('AddExpenseModal')），不收参数。
import { tmp as coreTmp, closeOverlay } from '../core'
import { commitAddExpense } from '../logic/more'
import { live } from '../live'

const tmp = coreTmp as any
// 输入框里现在的字（模板里不写类型断言，小程序的模板编译不一定认）
const val = (e: any) => e.detail.value
const cats = [{ v: 1, l: '进货' }, { v: 2, l: '冰块水果' }, { v: 3, l: '维修' }, { v: 4, l: '其他' }]
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex items-center justify-center p-5">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative w-full max-w-[320px] rounded-[24px] bg-[#13131A] border border-white/[0.12] p-5 space-y-3.5 fade-in">
      <view class="text-sm font-semibold">记一笔零散现金支出</view>
      <input type="number" :value="tmp.expAmt" :placeholder="live.on ? '金额（元）' : ''" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-base text-[#F3F4F8] outline-none" @input="tmp.expAmt = Number(val($event))" />
      <input :value="tmp.expNote" :placeholder="live.on ? '花在哪（如 买冰块）' : ''" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8] outline-none" @input="tmp.expNote = val($event)" />
      <!-- 类别：原型没有这一排（它不分类），真数据下要选，不然每一笔都记成同一类（Gemini 验收第 6 项） -->
      <view v-if="live.on" class="flex gap-1.5">
        <view v-for="c in cats" :key="c.v" class="as-btn flex-1 py-1.5 rounded-full text-[10px] text-center" :class="tmp.expCat === c.v ? 'btn-silver' : 'btn-dark'" @click="tmp.expCat = c.v">{{ c.l }}</view>
      </view>
      <view class="as-btn w-full py-3 rounded-full btn-silver text-xs text-center" @click="commitAddExpense()">保存（自动扣减交班应有现金）</view>
    </view>
  </view>
</template>
