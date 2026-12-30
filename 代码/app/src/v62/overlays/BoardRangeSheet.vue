<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 看板"自定义"时间段（2026-12-10 用户要的，原型里没有）：按天、按周、按月选一段，看那一段的看板。
// 只能选今天和以前的。按周选的是那一天所在的周一到周日，按月是那个自然月；还没过完的只算到今天。
import { ref, computed } from 'vue'
import { state as coreState, closeOverlay } from '../core'
import { applyBoardCustom, todayStr } from '../live'
import { me } from '@/utils/session'

const state = coreState as any
const modes = [{ id: 'day', l: '按天' }, { id: 'week', l: '按周' }, { id: 'month', l: '按月' }]
const mode = ref<string>(state.bossCustom.mode || 'day')
// 最晚能选到后端当前营业日（1.5.0 #11 统一信任后端 today，涵盖日结推进 D+1 或老店滞后场景）
const today = computed<string>(() => {
  const pulseDay = state.dashboardData && state.dashboardData.today && String(state.dashboardData.today.bizDate || '').trim()
  if (pulseDay && /^\d{4}-\d{2}-\d{2}$/.test(pulseDay)) return pulseDay
  const meDay = String((me as any).bizDate || '').trim()
  if (/^\d{4}-\d{2}-\d{2}$/.test(meDay)) return meDay
  return todayStr()
})
const date = ref<string>(state.bossCustom.date && state.bossCustom.date <= today.value ? state.bossCustom.date : today.value)
const two = (n: number) => String(n).padStart(2, '0')
const md = (d: Date) => `${d.getMonth() + 1}月${d.getDate()}日`
// 选中的这一段写成人话
const shown = computed(() => {
  const [y, m, dd] = date.value.split('-').map(Number)
  if (mode.value === 'month') return `${y}年${m}月`
  const d = new Date(y, m - 1, dd)
  if (mode.value === 'day') return `${y}年${md(d)}`
  const mon = new Date(y, m - 1, dd - ((d.getDay() + 6) % 7))
  const sun = new Date(mon.getFullYear(), mon.getMonth(), mon.getDate() + 6)
  return `${md(mon)} – ${md(sun)}（周一到周日）`
})
const pickText = computed(() => (mode.value === 'month' ? date.value.slice(0, 7).replace('-', '年') + '月' : date.value.slice(5).replace('-', '月') + '日'))
const onPick = (e: any) => {
  const v = String(e.detail.value || '')
  // 按月选回来的是"2026-11"：补成那个月的 1 号
  date.value = v.length === 7 ? v + '-01' : v
}
const hint = computed(() => (mode.value === 'day' ? '哪一天' : mode.value === 'week' ? '哪一周（选这一周里的任意一天）' : '哪个月'))
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-4">
      <view class="flex items-center justify-between">
        <text class="text-sm font-semibold">自定义时间段</text>
        <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center" @click="closeOverlay()">✕</view>
      </view>
      <view class="flex gap-1 bg-white/[0.04] p-0.5 rounded-full">
        <view v-for="m in modes" :key="m.id" class="as-btn flex-1 py-1 rounded-full text-[11px] text-center" :class="mode === m.id ? 'bg-[#E5E8F0] text-[#060609] font-semibold' : 'text-[#8E93A4]'" @click="mode = m.id">{{ m.l }}</view>
      </view>
      <view class="p-3.5 rounded-2xl card-metal space-y-2.5 text-xs">
        <view class="flex items-center justify-between">
          <text class="text-[11px] text-[#8E93A4]">{{ hint }}</text>
          <picker mode="date" :fields="mode === 'month' ? 'month' : 'day'" :value="mode === 'month' ? date.slice(0, 7) : date" :end="today" @change="onPick">
            <view class="as-btn px-3 py-1 rounded-full text-[10px] font-mono-num text-center btn-silver">{{ pickText }}</view>
          </picker>
        </view>
        <view class="text-[#CFD6E6] font-mono-num">{{ shown }}</view>
      </view>
      <view class="as-btn w-full py-3 rounded-full btn-silver text-xs text-center" @click="applyBoardCustom(mode, date)">查看这一段的看板</view>
    </view>
  </view>
</template>
