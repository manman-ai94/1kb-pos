<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.6.8 漏水体检弹层：母本没有这一块，照风控弹层、门店管理弹层现成的类拼的（不新造样式）。
// 从「更多 → 老板经营账本 → 漏水体检」进来，只有真数据下、老板版看得到。只看不改。
// 三块：六样漏水（要看的标红、正常的灰，有明细的点开看）、今日对比（后端写好的几句话原样列）、待办四样（能跳的跳到现成的地方）。
// 数和"要看"的判定都在 live/risk.ts；后端算不出的那一样写"算不出"，不写 0。
import { computed, ref } from 'vue'
import { closeOverlay } from '../core'
import { live, loadLeakBrief, leakBriefNow, leakLoad, leakRows, leakTodoRows } from '../live'
import type { LeakRange, LeakRow, LeakTodoRow } from '../live/risk'
import { leakCanSee, leakTodoCanGo, leakTodoGo } from '../logic/risk63'

const brief = computed(() => leakBriefNow())
// 今日 / 本班：有开着的班才能切到本班；班没了（交班了）自动回到今日
const picked = ref<LeakRange>('day')
const range = computed<LeakRange>(() => (picked.value === 'shift' && brief.value && brief.value.shiftOpen ? 'shift' : 'day'))
const isShift = computed(() => range.value === 'shift')
const rows = computed<LeakRow[]>(() => leakRows(brief.value, range.value))
const badCount = computed(() => rows.value.filter((r) => r.bad).length)
// 待办四行；canGo 是这一行点了能不能跳（在这里先算好，模板里不调函数）
const todos = computed(() => leakTodoRows(brief.value).map((t) => ({ ...t, canGo: leakTodoCanGo(t) })))
// 点开了哪一行的明细（一次只开一行）
const openKey = ref('')
function toggle(r: LeakRow) { if (r.details.length) openKey.value = openKey.value === r.key ? '' : r.key }
function retry() { if (!leakLoad.busy && leakCanSee()) loadLeakBrief() }
function go(t: LeakTodoRow & { canGo: boolean }) { if (t.canGo) leakTodoGo(t.key) }
</script>

<template>
  <view v-if="live.on && leakCanSee()" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/82 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3" style="max-height:88%;overflow-y:auto;" data-qa="leak-sheet">
      <view class="flex items-center justify-between">
        <view>
          <view class="text-sm font-semibold text-[#F4F6FA]">漏水体检 · {{ isShift ? '本班' : '今日' }}</view>
          <view class="text-[10px] text-[#8E95A8] mt-0.5 font-mono-num" data-qa="leak-bizdate">{{ brief ? '营业日 ' + brief.bizDate + ' · ' + (badCount > 0 ? badCount + ' 项要看' : '正常') : '营业日 —' }}</view>
        </view>
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" data-qa="leak-close" @click="closeOverlay()">✕</view>
      </view>

      <!-- 今日 / 本班：有开着的班才出这一排 -->
      <view v-if="brief && brief.shiftOpen" class="flex items-center justify-between">
        <text class="text-[11px] text-[#8E93A4]">看哪一段</text>
        <view class="flex gap-1.5">
          <view class="as-btn px-3 py-1 rounded-full text-[10px] text-center" :class="isShift ? 'btn-dark' : 'btn-silver'" data-qa="leak-range-day" @click="picked = 'day'">今日</view>
          <view class="as-btn px-3 py-1 rounded-full text-[10px] text-center" :class="isShift ? 'btn-silver' : 'btn-dark'" data-qa="leak-range-shift" @click="picked = 'shift'">本班</view>
        </view>
      </view>

      <!-- 还没取到数：正在取，或者没取到（点一下重试） -->
      <view v-if="!brief && leakLoad.busy" class="text-xs text-[#6A6E80] text-center py-3" data-qa="leak-loading">体检中…</view>
      <view v-else-if="!brief" class="as-btn w-full py-2.5 rounded-full btn-dark text-xs text-center" data-qa="leak-retry" @click="retry()">没取到 · 点这里重试</view>

      <!-- 六样漏水：要看的红、正常的灰；有明细的点开 -->
      <view v-for="r in rows" :key="r.key" class="p-3.5 rounded-2xl text-xs" :class="r.bad ? 'card-crimson' : 'card-metal'" :data-qa="'leak-row-' + r.key" @click="toggle(r)">
        <view class="flex items-center justify-between gap-2">
          <text class="shrink-0" :class="r.bad ? 'text-[#F3F4F8] font-medium' : 'text-[#8E93A4]'">{{ r.name }}</text>
          <text v-if="r.value" class="font-mono-num text-right min-w-0" :class="r.bad ? 'text-[#E06478]' : 'text-[#8E93A4]'">{{ r.value }}{{ r.details.length ? (openKey === r.key ? ' · 收起' : ' · 明细 ›') : '' }}</text>
        </view>
        <view v-if="r.na" class="text-[10px] text-[#6A6E80] mt-1" :data-qa="'leak-na-' + r.key">{{ r.na }}</view>
        <view v-if="r.sub" class="text-[10px] text-[#8E93A4] mt-1">{{ r.sub }}</view>
        <view v-if="openKey === r.key && r.details.length" class="mt-2 space-y-1" :data-qa="'leak-detail-' + r.key">
          <view v-for="d in r.details" :key="d.key" class="text-[10px] text-[#CFD2DC] font-mono-num">{{ d.text }}</view>
        </view>
      </view>

      <!-- 今日对比：后端写好的几句话，原样列 -->
      <view v-if="brief && brief.conclusions.length" class="space-y-2" data-qa="leak-conclusions">
        <view class="text-[10px] text-[#6A6E80] px-1">今日对比</view>
        <view class="p-3.5 rounded-2xl card-metal space-y-1">
          <view v-for="c in brief.conclusions" :key="c.key" class="text-[11px] text-[#CFD2DC] font-mono-num" :data-qa="'leak-conclusion-' + c.key">{{ c.text }}</view>
        </view>
      </view>

      <!-- 待办四样：能跳的带"›" -->
      <view v-if="brief" class="space-y-2" data-qa="leak-todos">
        <view class="text-[10px] text-[#6A6E80] px-1">待办</view>
        <view v-for="t in todos" :key="t.key" class="p-3.5 rounded-2xl card-metal text-xs" :data-qa="'leak-todo-' + t.key" @click="go(t)">
          <view class="flex items-center justify-between gap-2">
            <text class="shrink-0 text-[#F3F4F8]">{{ t.name }}</text>
            <text v-if="t.value" class="font-mono-num text-right min-w-0 text-[#CFD6E6]">{{ t.value }}{{ t.canGo ? ' ›' : '' }}</text>
            <text v-else class="text-[10px] text-[#6A6E80] text-right min-w-0">{{ t.na }}</text>
          </view>
          <view v-if="t.sub" class="text-[10px] text-[#8E93A4] mt-1">{{ t.sub }}</view>
        </view>
      </view>
    </view>
  </view>
</template>
