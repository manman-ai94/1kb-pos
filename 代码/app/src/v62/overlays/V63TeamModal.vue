<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.9.5 #13 营销业绩排行弹层：
// - 顶栏三格：左 销售业绩 | 中 有效业绩（= 计提 − 扣减）| 右 总订台
// - 所有营销统一使用第一名高级卡片样式，右侧展示有效业绩金额，去掉「含充卡/销售」小字
// - 点击原地展开明细（V63RankExpanded.vue：无提成、商品标计提/不计提、底部按支付方式显金额与计提/不计提）
import { computed } from 'vue'
import { fmt, closeOverlay } from '../core'
import { v63Data, v63Label, v63ComputeTeam, v63BookedTotal, v63BookedOf, v63RankUi, toggleV63RankStaff, v63StaffKey, v63TeamTotals } from '../logic/board63'
import V63RankExpanded from './V63RankExpanded.vue'

const d = computed<any>(() => v63Data())
const label = computed(() => v63Label(d.value))
const teamSorted = computed<any[]>(() => v63ComputeTeam(d.value))
const totals = computed(() => v63TeamTotals(teamSorted.value))
const effOf = (p: any) => (p && p.effAmt != null ? Number(p.effAmt) : Number((p && p.amt) || 0))
const totalEff = computed(() => (totals.value.eff != null ? totals.value.eff : totals.value.amt))
const totalOrderSales = computed(() => (totals.value.orderSales != null ? totals.value.orderSales : totals.value.sales))
const maxAmt = computed(() => Math.max(effOf(teamSorted.value[0]), 1))
const booked = computed(() => v63BookedTotal())
const open = (p: any) => v63RankUi().expandedStaff === v63StaffKey(p)
const rankTxt = (idx: number) => (idx === 0 ? 'NO.1' : String(idx + 1).padStart(2, '0'))
const barW = (p: any) => Math.max(8, Math.round((effOf(p) / maxAmt.value) * 100))
// 0.9.3 #12 每人五项业绩：计提 / 不计提 / 扣减 / 有效（= 计提 − 扣减）/ 充值
const perf5 = (p: any) => [
  { k: '计提', v: p.commAmt, qa: 'comm' },
  { k: '不计提', v: p.nonCommAmt, qa: 'noncomm' },
  { k: '扣减', v: p.deductAmt, qa: 'deduct' },
  { k: '有效', v: p.effAmt, qa: 'eff' },
  { k: '充值', v: p.effAmt != null ? p.topupAmt : null, qa: 'topup' },
].filter((x) => x.v != null)
const perfCls = (x: any) => (x.qa === 'eff' ? 'text-[#F4F6FA] font-semibold' : x.qa === 'deduct' && x.v > 0 ? 'text-[#E5687D]' : 'text-[#CFD6E6]')
const perfTxt = (x: any) => (x.qa === 'deduct' && x.v > 0 ? '−' + fmt(x.v) : fmt(x.v))
const hasPerf5 = computed(() => teamSorted.value.some((p: any) => p.effAmt != null))
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] k63-tm-sheet p-5 pt-3 pb-6" data-qa="team-sheet">
      <view class="k63-tm-handle" @click="closeOverlay()"></view>
      <view class="flex items-start justify-between gap-2 shrink-0">
        <view>
          <view class="text-[15px] font-semibold text-[#F4F6FA]">{{ label }}营销业绩排行</view>
          <view class="text-[10.5px] text-[#8E95A8] mt-0.5">{{ hasPerf5 ? '有效业绩 = 计提 − 扣减 · 销售业绩 = 计提 + 不计提' : '按有效业绩排序 · 充值单列' }}</view>
        </view>
        <view class="w-8 h-8 rounded-full btn-dark text-xs shrink-0 flex items-center justify-center" data-qa="team-close" @click="closeOverlay()">✕</view>
      </view>

      <!-- 0.9.5 #13 顶栏三格：左=销售业绩 | 中=有效业绩 | 右=总订台 -->
      <view class="k63-tm-summary">
        <view class="k63-tm-sum-cell">
          <text class="k63-tm-sum-k">销售业绩</text>
          <text class="k63-tm-sum-v font-mono-num" style="color:#CFD6E6;">{{ fmt(totalOrderSales) }}</text>
        </view>
        <view class="k63-tm-sum-cell k63-tm-sum-sep">
          <text class="k63-tm-sum-k">有效业绩</text>
          <text class="k63-tm-sum-v font-mono-num">{{ fmt(totalEff) }}</text>
        </view>
        <view class="k63-tm-sum-cell k63-tm-sum-sep">
          <text class="k63-tm-sum-k">{{ label }}总订台</text>
          <text class="k63-tm-sum-v font-mono-num" style="color:#D7C2FF;">{{ booked }} 桌</text>
        </view>
      </view>

      <view class="k63-tm-body-wrap">
        <view class="k63-tm-body no-scrollbar" style="-webkit-overflow-scrolling:touch;">
          <view v-if="teamSorted.length" class="space-y-2.5" style="padding-bottom:14px;">
            <!-- 0.9.5 #13 所有营销统一使用第一名高级卡片样式；右侧只显有效业绩金额，不显示含充卡/销售小字 -->
            <view
              v-for="(p, idx) in teamSorted"
              :key="v63StaffKey(p)"
              class="k63-tm-champ cursor-pointer"
              :data-qa="'rank-row-' + idx"
              @click="toggleV63RankStaff(v63StaffKey(p))"
            >
              <view class="flex items-center justify-between gap-2">
                <view class="flex items-center gap-2.5 min-w-0">
                  <view class="k63-av k63-av-1" style="width:34px;height:34px;font-size:13px;">{{ p.short || String(p.name).slice(-1) }}<view v-if="idx === 0" class="k63-av-1-dot"></view></view>
                  <view class="min-w-0">
                    <view class="flex items-center gap-1.5">
                      <text class="font-mono-num" :class="idx === 0 ? 'k63-medal-1' : 'k63-tm-rank-idx'">{{ rankTxt(idx) }}</text>
                      <text class="text-[15px] font-semibold text-white truncate">{{ p.name }}</text>
                      <text v-if="v63BookedOf(p)" class="k63-tm-book-pill font-mono-num">订{{ v63BookedOf(p) }}桌</text>
                    </view>
                  </view>
                </view>
                <view class="flex items-center shrink-0">
                  <view class="text-right">
                    <view class="k63-tm-champ-amt font-mono-num">{{ fmt(effOf(p)) }}</view>
                  </view>
                  <view class="k63-tm-chev-btn" :class="open(p) ? 'k63-tm-chev-btn-open' : ''"><view class="k63-tm-chev-ico"></view></view>
                </view>
              </view>
              <view class="k63-tm-champ-bar">
                <view class="h-full rounded-full k63-ratio-s1" :style="'width:' + (idx === 0 ? 100 : barW(p)) + '%'"></view>
              </view>
              <view v-if="perf5(p).length" class="flex items-center justify-between gap-1 mt-2 font-mono-num" :data-qa="'rank-perf5-' + idx">
                <view v-for="x in perf5(p)" :key="x.qa" class="flex flex-col items-center min-w-0 flex-1" :data-qa="'rank-perf-' + x.qa + '-' + idx">
                  <text class="text-[10px] text-[#8E95A8]">{{ x.k }}</text>
                  <text class="text-[11px] truncate" :class="perfCls(x)">{{ perfTxt(x) }}</text>
                </view>
              </view>
              <V63RankExpanded v-if="open(p)" :p="p" />
            </view>
          </view>
          <view v-else class="py-10 text-center text-xs text-[#63697B]">暂无业绩记录</view>
        </view>
        <view class="k63-tm-scroll-fade"></view>
      </view>
    </view>
  </view>
</template>
