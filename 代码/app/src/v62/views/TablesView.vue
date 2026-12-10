<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 桌台页：照 Gemini 原型 renderTablesView() / renderTableCard() 原样搬的（结构、类名、文字都不改）。
// 不收 props：数据直接读 core 里的 state（state.tables / state.liveEvents / state.areaFilter / state.statusFilter），
// 点了以后调的就是原型 onclick 里的那几个函数（logic/tables.ts）。
import { live } from '../live'
import { computed } from 'vue'
import { state as coreState, fmt, totalActiveUnpaid, tableUnpaidSpend, tableTotalSpend } from '../core'
import { handleLiveEvent, openEmptyTableSheet, openReservedTableSheet, openPendingClearSheet, openTableDetail } from '../logic/tables'

const state = coreState as any

const SEATED = ['occupied', 'precheck', 'claim']
const occupiedCnt = computed(() => state.tables.filter((t: any) => SEATED.includes(t.status)).length)
const totalGuests = computed(() => state.tables.reduce((s: number, t: any) => s + (SEATED.includes(t.status) ? t.guests : 0), 0))
const heldOf = (t: any) => t.subBills.reduce((a: number, sb: any) => a + sb.items.filter((i: any) => i.state === 'held').length, 0)
const heldCnt = computed(() => state.tables.reduce((s: number, t: any) => s + heldOf(t), 0))
const count = (st: string) => state.tables.filter((t: any) => t.status === st).length

// 原型里区域是写死的四个；真数据用店里自己的区域
const areas = computed<string[]>(() => (live.on ? ['全部', ...Array.from(new Set(state.tables.map((t: any) => t.area).filter(Boolean))) as string[]] : ['全部', '大厅', '吧台', '露台', '包厢']))
const filtered = computed(() =>
  state.tables.filter((t: any) => {
    if (state.areaFilter !== '全部' && t.area !== state.areaFilter) return false
    if (state.statusFilter === 'held') return t.subBills.some((sb: any) => sb.items.some((i: any) => i.state === 'held'))
    if (state.statusFilter === 'all') return true
    return t.status === state.statusFilter
  })
)

const topEv = computed(() => state.liveEvents[0])

const filters = computed(() =>
  [
    { id: 'claim', label: '待认领', cnt: count('claim'), hot: count('claim') > 0 },
    { id: 'held', label: '挂起', cnt: heldCnt.value, hot: false },
    { id: 'precheck', label: '待买单', cnt: count('precheck'), hot: false },
    { id: 'reserved', label: '锁台', cnt: count('reserved'), hot: false },
    { id: 'pending_clear', label: '待清', cnt: count('pending_clear'), hot: false },
    { id: 'empty', label: '空台', cnt: count('empty'), hot: false }
  ].filter((f) => f.cnt > 0 || state.statusFilter === f.id)
)

// renderTableCard(t) 里先算好的那几个数
const cards = computed(() =>
  filtered.value.map((t: any) => {
    const unpaid = tableUnpaidSpend(t)
    const spend = tableTotalSpend(t)
    const held = heldOf(t)
    const pct = t.minSpend > 0 ? Math.min(100, Math.round((spend / t.minSpend) * 100)) : 0
    return { t, unpaid, held, pct, hot: t.status === 'claim' || t.status === 'precheck' }
  })
)
</script>

<template>
  <view class="flex-1 flex flex-col overflow-hidden fade-in">
    <view class="px-5 pt-1 pb-2 pr-28">
      <view class="flex items-baseline gap-2">
        <text class="font-mono-num text-[26px] leading-none font-medium silver-text">{{ fmt(totalActiveUnpaid()) }}</text>
        <text class="text-[11px] text-[#8E93A4]">未结</text>
      </view>
      <view class="text-[11px] text-[#8E93A4] mt-1 font-mono-num">在座 {{ occupiedCnt }}/{{ state.tables.length }} · {{ totalGuests }}人在店</view>
    </view>

    <view class="px-5 pb-1.5 flex items-center gap-1.5 overflow-x-auto no-scrollbar">
      <view
        v-for="f in filters"
        :key="f.id"
        class="px-2.5 py-1 rounded-full text-[10px] shrink-0 transition-all flex items-center gap-1"
        :class="state.statusFilter === f.id ? 'bg-[#E5E8F0] text-[#060609] font-semibold' : f.hot ? 'bg-[#C4253D]/20 text-[#E06478] border border-[#C4253D]/40' : 'bg-white/[0.05] text-[#B4B8C7]'"
        @click="state.statusFilter = state.statusFilter === f.id ? 'all' : f.id"
      >
        <text>{{ f.label }}</text><text class="font-mono-num">{{ f.cnt }}</text>
      </view>
    </view>

    <view
      v-if="topEv"
      class="mx-5 mt-2 p-2.5 px-3.5 rounded-2xl flex items-center justify-between gap-2 cursor-pointer fade-in"
      :class="topEv.kind === 'qr_known' ? 'card-metal' : 'card-crimson'"
      @click="handleLiveEvent(topEv.id)"
    >
      <view class="min-w-0">
        <view class="flex items-center gap-1.5">
          <view class="w-1.5 h-1.5 rounded-full shrink-0" :class="topEv.kind === 'qr_known' ? 'bg-[#CFD6E6]' : 'bg-[#C4253D]'"></view>
          <text class="text-xs text-[#F3F4F8] truncate font-medium">{{ topEv.title }}</text>
        </view>
        <view class="text-[10px] text-[#8E93A4] truncate mt-0.5 pl-3">{{ topEv.sub }}</view>
      </view>
      <view class="px-3 py-1 rounded-full text-[11px] shrink-0" :class="topEv.kind === 'qr_known' ? 'btn-dark text-[#F3F4F8]' : 'btn-vapor'">{{ topEv.cta }}</view>
    </view>

    <view class="px-5 pt-2.5 pb-2 flex items-center gap-4 overflow-x-auto no-scrollbar border-b border-white/[0.06]">
      <view
        v-for="a in areas"
        :key="a"
        class="as-btn text-xs pb-1.5 shrink-0 transition-colors"
        :class="state.areaFilter === a ? 'text-[#F3F4F8] font-semibold border-b border-[#C4253D]' : 'text-[#6A6E80]'"
        @click="state.areaFilter = a"
      >{{ a }}</view>
    </view>

    <scroll-view scroll-y enhanced class="flex-1 overflow-y-auto no-scrollbar" :show-scrollbar="false">
      <view class="px-5 py-3.5 grid grid-cols-2 gap-2.5 content-start pb-6">
        <template v-for="c in cards" :key="c.t.id">
          <!-- 空台 -->
          <view v-if="c.t.status === 'empty'" class="p-3.5 rounded-[18px] bg-[#0B0B0F] border border-white/[0.06] text-left h-[112px] flex flex-col justify-between active:scale-[0.98] transition-transform" @click="openEmptyTableSheet(c.t.id)">
            <view class="flex items-center justify-between">
              <text class="font-display text-base font-medium text-[#8E93A4]">{{ c.t.id }}</text>
              <text class="text-[10px] text-[#525668]">{{ c.t.area }}·{{ c.t.seats }}座</text>
            </view>
            <view class="text-[11px] text-[#525668]">{{ c.t.minSpend > 0 ? '低消 ' + fmt(c.t.minSpend) : '空台' }}</view>
          </view>
          <!-- 锁台 -->
          <view v-else-if="c.t.status === 'reserved'" class="p-3.5 rounded-[18px] card-metal text-left h-[112px] flex flex-col justify-between active:scale-[0.98] transition-transform" @click="openReservedTableSheet(c.t.id)">
            <view class="flex items-center justify-between">
              <text class="font-display text-base font-semibold text-[#F3F4F8]">{{ c.t.id }}</text>
              <text class="text-[10px] px-1.5 py-0.5 rounded bg-white/[0.08] text-[#CFD6E6]">锁台 {{ c.t.reserveTime }}</text>
            </view>
            <view>
              <view class="text-xs text-[#E5E8F0]">{{ c.t.reserveName }} · {{ c.t.guests }}人</view>
              <view class="text-[10px] text-[#8E93A4] mt-0.5 font-mono-num">{{ (c.t.deposit || 0) > 0 ? '已预收 ' + fmt(c.t.deposit || 0) : '无定金' }}</view>
            </view>
          </view>
          <!-- 待清台 -->
          <view v-else-if="c.t.status === 'pending_clear'" class="p-3.5 rounded-[18px] bg-[#101016] border border-dashed border-white/[0.16] text-left h-[112px] flex flex-col justify-between active:scale-[0.98] transition-transform" @click="openPendingClearSheet(c.t.id)">
            <view class="flex items-center justify-between">
              <text class="font-display text-base font-medium text-[#CFD6E6]">{{ c.t.id }}</text>
              <text class="text-[10px] text-[#8E93A4]">待清台</text>
            </view>
            <view class="text-[11px] text-[#8E93A4]">{{ c.t.vipHint || '已结清' }}</view>
          </view>
          <!-- 在座：已开台、待买单、待认领 -->
          <view v-else class="p-3.5 rounded-[18px] text-left h-[112px] flex flex-col justify-between relative overflow-hidden active:scale-[0.98] transition-transform" :class="c.hot ? 'card-crimson' : 'card-metal'" @click="openTableDetail(c.t.id)">
            <view class="flex items-center justify-between gap-1">
              <view class="flex items-center gap-1.5">
                <text class="font-display text-base font-semibold text-[#F3F4F8]">{{ c.t.id }}</text>
                <text v-if="c.t.linkedTo" class="text-[9px] px-1 py-0.5 rounded bg-white/[0.1] text-[#CFD6E6]">联{{ c.t.linkedTo }}</text>
                <text v-if="c.t.subBills.length > 1" class="text-[9px] px-1 py-0.5 rounded bg-white/[0.1] text-[#CFD6E6]">搭{{ c.t.subBills.length }}</text>
              </view>
              <text class="text-[10px]" :class="c.t.status === 'claim' ? 'text-[#E06478] font-semibold' : c.t.status === 'precheck' ? 'text-[#E06478]' : 'text-[#8E93A4]'">{{ c.t.status === 'claim' ? '待认领' : c.t.status === 'precheck' ? '待买单' : c.held > 0 ? `挂起${c.held}` : `${c.t.guests}人` }}</text>
            </view>
            <view>
              <view class="flex items-baseline justify-between">
                <text class="font-mono-num text-[17px] font-medium" :class="c.unpaid === 0 ? 'text-[#CFD6E6]' : 'silver-text'">{{ c.unpaid === 0 ? '已付清' : fmt(c.unpaid) }}</text>
                <text class="text-[10px] text-[#6A6E80]">{{ c.t.staff || '未认领' }}</text>
              </view>
              <view v-if="c.t.minSpend > 0" class="w-full h-[2px] bg-white/[0.08] rounded-full mt-2 overflow-hidden">
                <view class="h-full" :class="c.pct >= 100 ? 'bg-[#CFD6E6]' : 'bg-[#C4253D]'" :style="`width:${c.pct}%`"></view>
              </view>
              <view v-else class="text-[10px] text-[#525668] mt-1 font-mono-num">{{ c.t.openedAt }} 开台</view>
            </view>
          </view>
        </template>
      </view>
    </scroll-view>
  </view>
</template>
