<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.6.4 销售业绩排行弹层：照母本 openV63TeamModal() 里拼的那一段原样搬的。
// 一屏七个人、多了往下滚；顶上三格总览（实收业绩 | 销售业绩 | 总订台）；点一个人在原地展开他每一桌的明细（V63RankExpanded.vue）。
// 数从哪来：演示数据是母本的原数；真数据是后端 /bar/work/team-rank 现查的（live.ts 的 loadTeamRank 放进 state.teamRank）。
import { computed } from 'vue'
import { fmt, closeOverlay } from '../core'
import { live } from '../live'
import { v63Data, v63Label, v63ComputeTeam, v63BookedTotal, v63BookedOf, v63RankUi, toggleV63RankStaff, v63StaffKey, v63TeamTotals } from '../logic/board63'
import V63RankExpanded from './V63RankExpanded.vue'

const d = computed<any>(() => v63Data())
const label = computed(() => v63Label(d.value))
const teamSorted = computed<any[]>(() => v63ComputeTeam(d.value))
const totals = computed(() => v63TeamTotals(teamSorted.value))
// 0.9.4 #4：营销业绩排行统一以「有效业绩」为主，销售金额 = 计提 + 不计提（不含充值）
const effOf = (p: any) => (p && p.effAmt != null ? Number(p.effAmt) : Number((p && p.amt) || 0))
const salesOf = (p: any) => (p && p.orderSalesAmt != null ? Number(p.orderSalesAmt) : Number((p && p.salesAmt) || 0))
const totalEff = computed(() => (totals.value.eff != null ? totals.value.eff : totals.value.amt))
const totalOrderSales = computed(() => (totals.value.orderSales != null ? totals.value.orderSales : totals.value.sales))
const maxAmt = computed(() => Math.max(effOf(teamSorted.value[0]), 1))
const champ = computed<any>(() => teamSorted.value[0])
const rest = computed<any[]>(() => teamSorted.value.slice(1))
const booked = computed(() => v63BookedTotal())
const open = (p: any) => v63RankUi().expandedStaff === v63StaffKey(p)
const rankTxt = (rank: number) => (rank <= 3 ? String(rank) : String(rank).padStart(2, '0'))
const barW = (p: any) => Math.max(8, Math.round((effOf(p) / maxAmt.value) * 100))
// 0.9.3 #12 每人五项业绩：计提 / 不计提 / 扣减 / 有效（= 计提 − 扣减）/ 充值。都是后端算好的数；老后端没给的那一项不出
const perf5 = (p: any) => [
  { k: '计提', v: p.commAmt, qa: 'comm' },
  { k: '不计提', v: p.nonCommAmt, qa: 'noncomm' },
  { k: '扣减', v: p.deductAmt, qa: 'deduct' },
  { k: '有效', v: p.effAmt, qa: 'eff' },
  { k: '充值', v: p.effAmt != null ? p.topupAmt : null, qa: 'topup' },
].filter((x) => x.v != null)
// 有效业绩加粗提亮；扣减大于 0 用红字、前面带减号（减号放在 ¥ 前面）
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
          <view class="text-[10.5px] text-[#8E95A8] mt-0.5">{{ hasPerf5 ? '有效业绩 = 计提 − 扣减 · 销售 = 计提 + 不计提（不含充值）' : '按有效业绩排序 · 充值单列' }}</view>
        </view>
        <view class="w-8 h-8 rounded-full btn-dark text-xs shrink-0 flex items-center justify-center" data-qa="team-close" @click="closeOverlay()">✕</view>
      </view>

      <view class="k63-tm-summary">
        <view class="k63-tm-sum-cell">
          <text class="k63-tm-sum-k">有效业绩</text>
          <text class="k63-tm-sum-v font-mono-num">{{ fmt(totalEff) }}</text>
        </view>
        <view class="k63-tm-sum-cell k63-tm-sum-sep">
          <text class="k63-tm-sum-k">销售金额</text>
          <text class="k63-tm-sum-v font-mono-num" style="color:#CFD6E6;">{{ fmt(totalOrderSales) }}</text>
        </view>
        <view class="k63-tm-sum-cell k63-tm-sum-sep">
          <text class="k63-tm-sum-k">{{ label }}总订台</text>
          <text class="k63-tm-sum-v font-mono-num" style="color:#D7C2FF;">{{ booked }} 桌</text>
        </view>
      </view>

      <view class="k63-tm-body-wrap">
        <view class="k63-tm-body no-scrollbar" style="-webkit-overflow-scrolling:touch;">
          <view style="padding-bottom:14px;">
            <view v-if="champ" class="k63-tm-champ cursor-pointer" :data-qa="'rank-row-0'" @click="toggleV63RankStaff(v63StaffKey(champ))">
              <view class="flex items-center justify-between gap-2">
                <view class="flex items-center gap-2.5 min-w-0">
                  <view class="k63-av k63-av-1" style="width:34px;height:34px;font-size:13px;">{{ champ.short || String(champ.name).slice(-1) }}<view class="k63-av-1-dot"></view></view>
                  <view class="min-w-0">
                    <view class="flex items-center gap-1.5">
                      <text class="k63-medal-1 font-mono-num">NO.1</text>
                      <text class="text-[15px] font-semibold text-white">{{ champ.name }}</text>
                      <text v-if="v63BookedOf(champ)" class="k63-tm-book-pill font-mono-num">订{{ v63BookedOf(champ) }}桌</text>
                    </view>
                    <view class="font-mono-num text-[10.5px] text-[#8E95A8] mt-0.5">{{ champ.orders }}笔{{ champ.topupAmt ? ' · 充值 ' + fmt(champ.topupAmt) : '' }}</view>
                  </view>
                </view>
                <view class="flex items-center shrink-0">
                  <view class="text-right">
                    <view class="k63-tm-champ-amt font-mono-num">{{ fmt(effOf(champ)) }}</view>
                    <view class="font-mono-num text-[10px] text-[#8E95A8] mt-0.5">销售 {{ fmt(salesOf(champ)) }}</view>
                  </view>
                  <view class="k63-tm-chev-btn" :class="open(champ) ? 'k63-tm-chev-btn-open' : ''"><view class="k63-tm-chev-ico"></view></view>
                </view>
              </view>
              <view class="k63-tm-champ-bar">
                <view class="h-full rounded-full k63-ratio-s1" style="width:100%"></view>
              </view>
              <view v-if="perf5(champ).length" class="flex items-center justify-between gap-1 mt-2 font-mono-num" data-qa="rank-perf5-0">
                <view v-for="x in perf5(champ)" :key="x.qa" class="flex flex-col items-center min-w-0 flex-1" :data-qa="'rank-perf-' + x.qa + '-0'">
                  <text class="text-[10px] text-[#8E95A8]">{{ x.k }}</text>
                  <text class="text-[11px] truncate" :class="perfCls(x)">{{ perfTxt(x) }}</text>
                </view>
              </view>
              <V63RankExpanded v-if="open(champ)" :p="champ" />
            </view>
            <view v-else class="py-10 text-center text-xs text-[#63697B]">暂无业绩记录</view>

            <view v-if="rest.length" class="k63-tm-list">
              <view v-for="(p, i) in rest" :key="v63StaffKey(p)" class="k63-tm-row cursor-pointer" style="display:block;" :data-qa="'rank-row-' + (i + 1)" @click="toggleV63RankStaff(v63StaffKey(p))">
                <view class="flex items-center justify-between gap-2">
                  <view class="flex items-center gap-2.5 min-w-0 flex-1">
                    <text class="k63-tm-rank-idx font-mono-num" :class="i === 0 ? 'k63-tm-rank-2' : i === 1 ? 'k63-tm-rank-3' : ''">{{ rankTxt(i + 2) }}</text>
                    <view class="min-w-0 flex-1">
                      <view class="flex items-center gap-1.5">
                        <text class="text-[13.5px] font-medium text-[#EEF1F7] truncate">{{ p.name }}</text>
                        <text class="font-mono-num text-[10.5px] text-[#7D8498] shrink-0">{{ p.orders }}笔</text>
                        <text v-if="v63BookedOf(p)" class="k63-tm-book-pill font-mono-num">订{{ v63BookedOf(p) }}桌</text>
                      </view>
                      <view class="k63-tm-bar-bg">
                        <view :class="i < 2 ? 'k63-tm-bar-2' : 'k63-tm-bar-n'" :style="'width:' + barW(p) + '%'"></view>
                      </view>
                      <view v-if="perf5(p).length" class="flex items-center justify-between gap-1 mt-1.5 font-mono-num" :data-qa="'rank-perf5-' + (i + 1)">
                        <view v-for="x in perf5(p)" :key="x.qa" class="flex flex-col items-center min-w-0 flex-1">
                          <text class="text-[10px] text-[#7D8498]">{{ x.k }}</text>
                          <text class="text-[10.5px] truncate" :class="perfCls(x)">{{ perfTxt(x) }}</text>
                        </view>
                      </view>
                    </view>
                  </view>
                  <view class="flex items-center shrink-0 ml-2">
                    <view class="text-right">
                      <view class="font-mono-num text-[14.5px] font-medium text-[#F4F6FA]">{{ fmt(effOf(p)) }}</view>
                      <view class="font-mono-num text-[10px] text-[#7D8498]">销售 {{ fmt(salesOf(p)) }}</view>
                    </view>
                    <view class="k63-tm-chev-btn" :class="open(p) ? 'k63-tm-chev-btn-open' : ''"><view class="k63-tm-chev-ico"></view></view>
                  </view>
                </view>
                <V63RankExpanded v-if="open(p)" :p="p" />
              </view>
            </view>
          </view>
        </view>
        <view class="k63-tm-scroll-fade"></view>
      </view>
    </view>
  </view>
</template>
