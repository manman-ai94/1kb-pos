<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 结账页：照 Gemini 原型 renderCheckoutView() 原样搬的（结构、类名、文字都不改）。
import { computed } from 'vue'
import { state as coreState, fmt } from '../core'
import { calcCheckoutMetrics, toggleSplitPick, verifyGroupVouchersNow, openSplitTenderModal, openWhiteQrPaymentModal, openCreditSignerModal, payNormal } from '../logic/checkout'
import { openTableDetail } from '../logic/tables'
import { openMemberPaySheet } from '../logic/member63'
import { live } from '../live'
import { quickBottleCheckInFromTable } from '../logic/lockers'

const state = coreState as any
// 会员卡扣款的按钮：真数据、开通了会员储值、能经手现金才出
const memberBtn = computed(() => live.on && state.memberOn && state.canCash !== false)

// 原型每次重画都现算一遍 calcCheckoutMetrics()；这里放进 computed，数据一变自己重算。
// 结清那一下桌上的单先被清空、紧接着才退出这一屏：这中间算不出来就先不画（原型是整页一起重画，没有这一瞬）。
const m = computed<any>(() => {
  const t = state.tables.find((x: any) => x.id === state.activeTableId)
  if (!t || !t.subBills[state.activeSubBillIdx]) return null
  return calcCheckoutMetrics()
})
const c = computed<any>(() => state.checkout)
const hasBottle = computed<boolean>(() => !!m.value && (m.value.activeItems.some((i: any) => i.isBottle) || m.value.t.subBills.some((sb: any) => sb.items.some((i: any) => i.isBottle))))
const discounts = [{ l: '无', r: 1 }, { l: '9折', r: 0.9 }, { l: '85折', r: 0.85 }]
</script>

<template>
  <view v-if="m" class="flex-1 flex flex-col overflow-hidden fade-in">
    <view class="px-5 pt-1 pb-2.5 flex items-center justify-between gap-2 border-b border-white/[0.07]" style="padding-right:var(--cap-right, 112px)">
      <view class="flex items-center gap-2 min-w-0 flex-1">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" @click="state.subScreen = null; openTableDetail(m.t.id)">‹</view>
        <view class="min-w-0">
          <view class="text-sm font-semibold truncate">{{ m.t.id }} 结账 {{ !m.isSingleSubBill ? '· ' + m.sb.label : '' }}</view>
          <view class="text-[10px] text-[#8E93A4] truncate">{{ m.linkedT ? `含联台 ${m.linkedT.id}` : !m.isSingleSubBill ? '独立结算本搭台，其余搭台保留在座' : '单桌结算' }}</view>
        </view>
      </view>
      <view class="as-btn px-2.5 py-1 rounded-full text-[10px] text-center shrink-0 whitespace-nowrap" :class="c.splitMode ? 'btn-silver' : 'btn-dark'" @click="state.checkout.splitMode = !state.checkout.splitMode; state.checkout.splitSelected = []">按品分账</view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
      <view class="px-5 py-3 space-y-3 pb-6">
        <view v-if="m.isSingleSubBill && m.t.linkedTo" class="p-3 rounded-xl card-metal flex items-center justify-between text-xs">
          <text class="text-[#CFD6E6]">合并联台 {{ m.t.linkedTo }} 一起结清</text>
          <view class="as-btn px-2.5 py-1 rounded-full text-[10px] text-center" :class="c.includeLinked ? 'btn-silver' : 'btn-dark'" @click="state.checkout.includeLinked = !state.checkout.includeLinked">{{ c.includeLinked ? '已合并' : '仅结本桌' }}</view>
        </view>

        <view class="p-3.5 rounded-2xl card-metal space-y-2">
          <view class="text-[11px] text-[#8E93A4] flex justify-between">
            <text>{{ c.splitMode ? '勾选本次先结酒水（结后标已付留原桌）' : '未付明细' }}</text>
            <text>{{ m.activeItems.length }} 项</text>
          </view>
          <template v-if="m.activeItems.length">
            <view
              v-for="it in m.activeItems"
              :key="it.uid"
              class="py-1.5 flex items-center justify-between text-xs border-b border-white/[0.05] last:border-0"
              :class="c.splitMode ? 'cursor-pointer' : ''"
              @click="c.splitMode ? toggleSplitPick(it.uid) : null"
            >
              <view class="flex items-center gap-2">
                <view v-if="c.splitMode" class="w-4 h-4 rounded-full border flex items-center justify-center text-[10px]" :class="c.splitSelected.includes(it.uid) ? 'bg-[#C4253D] border-[#C4253D] text-white' : 'border-white/30'">{{ c.splitSelected.includes(it.uid) ? '✓' : '' }}</view>
                <text>{{ it.name }} ×{{ it.qty }}</text>
                <text v-if="it.isGroupPkg" class="text-[9px] px-1 rounded bg-white/[0.09] text-[#CFD6E6]">团购隔离</text>
              </view>
              <text class="font-mono-num">{{ fmt(it.price * it.qty) }}</text>
            </view>
          </template>
          <view v-else class="py-4 text-center text-xs text-[#6A6E80]">所有酒水均已付清</view>
        </view>

        <view v-if="m.groupDue > 0" class="p-3.5 rounded-2xl card-crimson flex items-center justify-between gap-2">
          <view>
            <view class="text-xs font-medium text-[#F3F4F8]">① 团购套餐专段（不参与折扣）</view>
            <view class="text-[10px] text-[#8E93A4] mt-0.5">核销后立即标已付，退出不丢账 · {{ fmt(m.groupDue) }}</view>
          </view>
          <view class="as-btn px-3 py-1.5 rounded-full btn-silver text-[11px] text-center" @click="verifyGroupVouchersNow()">核销团购券</view>
        </view>

        <view class="p-3.5 rounded-2xl card-metal space-y-2.5 text-xs">
          <view class="flex items-center justify-between">
            <text class="text-[#8E93A4]">单点优惠</text>
            <view class="flex gap-1.5">
              <view v-for="d in discounts" :key="d.l" class="as-btn px-2.5 py-1 rounded-full text-[10px] text-center" :class="c.discountRate === d.r ? 'btn-silver' : 'btn-dark'" @click="state.checkout.discountRate = d.r">{{ d.l }}</view>
              <view class="as-btn px-2.5 py-1 rounded-full text-[10px] text-center" :class="c.roundZero ? 'btn-silver' : 'btn-dark'" @click="state.checkout.roundZero = !state.checkout.roundZero">抹零</view>
            </view>
          </view>
          <view v-if="m.minDiff > 0" class="flex items-center justify-between text-[#E06478]">
            <text>未达低消补差</text>
            <view class="flex items-center gap-2">
              <text class="font-mono-num">+{{ fmt(m.minDiff) }}</text>
              <view class="as-btn px-2 py-0.5 rounded-full btn-dark text-[10px] text-center" @click="state.checkout.waiveMinSpend = true">免补</view>
            </view>
          </view>
          <view v-if="m.depositDeduct > 0" class="flex justify-between text-[#CFD6E6]"><text>预订预收定金抵消</text><text class="font-mono-num">−{{ fmt(m.depositDeduct) }}</text></view>
          <view v-if="m.depositRefund > 0" class="flex justify-between text-[#E06478]"><text>定金超出消费 · 需退还客人</text><text class="font-mono-num">{{ fmt(m.depositRefund) }}</text></view>
          <view v-if="m.persistedPaid > 0" class="flex justify-between text-[#CFD6E6]"><text>本单已分开实收（落库留痕）</text><text class="font-mono-num">−{{ fmt(m.persistedPaid) }}</text></view>
          <view v-if="!c.splitMode && m.normalDue > 0" class="flex items-center justify-between pt-2 border-t border-white/[0.06]">
            <text class="text-[#8E93A4]">分开收（现金+扫码混合）</text>
            <view class="as-btn text-[11px] text-[#CFD6E6] underline text-center" @click="openSplitTenderModal(m.normalDue)">先收一部分</view>
          </view>
        </view>

        <view v-if="hasBottle" class="w-full p-3 rounded-2xl btn-dark flex items-center justify-between text-xs" @click="quickBottleCheckInFromTable(m.t.id)">
          <text>本桌含整瓶洋酒 · 顺手登记余酒存柜</text><text class="text-[#CFD6E6]">存酒 ›</text>
        </view>
      </view>
    </scroll-view>

    <view class="p-4 border-t border-white/[0.08] bg-[#0B0B10] space-y-3 k64-safe-b">
      <view class="flex items-baseline justify-between">
        <text class="text-xs text-[#8E93A4]">{{ m.groupDue > 0 ? '请先核销团购券 · 单点应收' : m.depositRefund > 0 ? '定金足够 · 结清并退余款' : '本笔应收' }}</text>
        <text class="font-mono-num text-2xl font-medium silver-text">{{ fmt(m.normalDue) }}</text>
      </view>
      <view class="grid gap-2 text-xs" :class="memberBtn ? 'grid-cols-4' : 'grid-cols-3'">
        <view class="as-btn py-3 rounded-full btn-dark text-center" @click="payNormal('现金', 'cash', m.normalDue)">现金</view>
        <view class="as-btn py-3 rounded-full btn-dark text-center" @click="openCreditSignerModal(m.normalDue)">签单</view>
        <!-- 0.6.1 会员卡扣款：母本的结账栏没有这一个；开通了会员储值、能经手现金的人才看得到 -->
        <view v-if="memberBtn" class="as-btn py-3 rounded-full btn-dark text-center" data-qa="checkout-member" @click="openMemberPaySheet(m.normalDue)">会员卡</view>
        <view class="as-btn py-3 rounded-full btn-vapor text-center" @click="openWhiteQrPaymentModal(m.normalDue)">收款码</view>
      </view>
    </view>
  </view>
</template>
