<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.3 营业额与实收对账弹层：照母本 openV63ReconModal() 里拼的那一段原样搬的。
// 0.9.3 #17：去掉"− 赠酒"那一行；顶上的营业额跟看板大数字同一个口径（折后营业额 = 四渠道实收 + 会员本金 + 会员赠送），
// 减会员本金、会员赠送 = 四渠道实收。优惠让利已经在折后营业额里扣掉了，挪到下面"另计"里只写一句，不再参与减法
import { computed } from 'vue'
import { view } from '@/utils/session'
import { state as coreState, fmt, closeOverlay, totalActiveUnpaid } from '../core'
import { live } from '../live'
import { currentBoardRangeKey } from '../live/board'
import { canAccessWbFeature } from '../workbench/registry'
import { v63Data, v63Label, jumpToPostpayTables } from '../logic/board63'

const canOpenFullBiz = computed(() => live.on && view.boardData && canAccessWbFeature('rpt_biz'))

function openFullBizReport() {
  if (!canOpenFullBiz.value) return
  closeOverlay()
  const cards = state.dashboardCards
  const matched = cards && cards.rangeKey === currentBoardRangeKey()
  const qs: string[] = []
  if (matched && cards.from) qs.push(`fromDate=${encodeURIComponent(String(cards.from))}`)
  if (matched && cards.to) qs.push(`toDate=${encodeURIComponent(String(cards.to))}`)
  uni.navigateTo({ url: qs.length ? `/sub-report/biz/index?${qs.join('&')}` : '/sub-report/biz/index' })
}

const state = coreState as any
const d = computed<any>(() => v63Data())
const label = computed(() => v63Label(d.value))
// 营业额：后端给了 turnover 就用它；老后端没给时跟看板一样 = 实收 + 会员消费
const gross = computed(() => (d.value.turnover != null ? Number(d.value.turnover) : (d.value.rev || 0) + (d.value.cardSpend || 0)))
// 收款总额（0.9.3 #18 落袋合计）：优先用后端分单位算好的 totalReceived；演示模式回退 = 四渠道实收 + 会员充值
const totalReceived = computed(() => (d.value.totalReceived != null ? Number(d.value.totalReceived) : Math.round(((d.value.rev || 0) + (d.value.cardTopup || 0)) * 100) / 100))
const hasMemberSplit = computed(() => d.value.memberPrincipalSpend != null && d.value.memberGiftSpend != null)
const unpaidCredit = computed(() => (state.creditTabs || []).filter((c: any) => !c.settled).reduce((s: number, c: any) => s + c.amt, 0))
const activeUnpaid = computed(() => totalActiveUnpaid())
const customRevItems = computed<any[]>(() =>
  (Array.isArray(d.value.methodItems) ? d.value.methodItems : []).filter((x: any) => x && x.countInRev && Number(x.legacyMethod) === 90 && Number(x.amount) !== 0),
)
const nonRevItems = computed<any[]>(() =>
  (Array.isArray(d.value.methodItems) ? d.value.methodItems : []).filter((x: any) => x && !x.countInRev && Number(x.legacyMethod) !== 5 && Number(x.amount) !== 0),
)
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 flex flex-col justify-between no-scrollbar" style="min-height:62%;max-height:86%;overflow-y:auto;-webkit-overflow-scrolling:touch;">
      <view class="space-y-4">
        <view class="flex items-center justify-between">
          <view>
            <view class="text-sm font-semibold text-[#F4F6FA]">{{ label }}营业额与实收对账</view>
            <view class="text-[11px] text-[#9298AA] mt-0.5">折后营业额减会员本金与会员赠送，等于四渠道落袋实收</view>
          </view>
          <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center" data-qa="recon-close" @click="closeOverlay()">✕</view>
        </view>
        <view class="rounded-2xl bg-white/[0.025] border border-white/[0.08] divide-y divide-white/[0.07] text-xs">
          <view class="p-3.5 flex justify-between items-center" data-qa="recon-turnover">
            <view><view class="text-[#D2D8E8]">营业额（折后）</view><view class="text-[10px] text-[#63697B] mt-0.5">四渠道实收 + 会员本金 + 会员赠送</view></view>
            <text class="font-mono-num text-sm font-medium text-[#F4F6FA]">{{ fmt(gross) }}</text>
          </view>
          <template v-if="hasMemberSplit">
            <view class="p-3.5 flex justify-between items-center" data-qa="recon-member-principal">
              <view><view class="text-[#D2D8E8]">− 会员本金</view><view class="text-[10px] text-[#63697B] mt-0.5">扣卡里的本金，钱在充值那天已收</view></view>
              <text class="font-mono-num text-sm font-medium text-[#E5687D]">−{{ fmt(d.memberPrincipalSpend) }}</text>
            </view>
            <view class="p-3.5 flex justify-between items-center" data-qa="recon-member-gift">
              <view><view class="text-[#D2D8E8]">− 会员赠送</view><view class="text-[10px] text-[#63697B] mt-0.5">扣卡里的赠送金，没有进账</view></view>
              <text class="font-mono-num text-sm font-medium text-[#E5687D]">−{{ fmt(d.memberGiftSpend) }}</text>
            </view>
          </template>
          <view v-else class="p-3.5 flex justify-between items-center">
            <view><view class="text-[#D2D8E8]">− 会员扣卡消费</view><view class="text-[10px] text-[#63697B] mt-0.5">消耗既有卡余额，非今夜新收渠道款</view></view>
            <text class="font-mono-num text-sm font-medium text-[#E5687D]">−{{ fmt(d.cardSpend || 0) }}</text>
          </view>
          <view class="p-3.5 flex justify-between items-center bg-white/[0.03]">
            <view>
              <view class="text-[#F4F6FA] font-medium">= 营业实收（各渠道落袋）</view>
              <view class="text-[10px] text-[#9298AA] font-mono-num mt-0.5">
                微信 {{ fmt(d.wxRev || 0) }} · 支付宝 {{ fmt(d.aliRev || 0) }} · 现金 {{ fmt(d.cashRev || 0) }} · 团购 {{ fmt(d.groupRev || 0) }}{{ (d.otherRev || 0) !== 0 ? (' · 其他 ' + fmt(d.otherRev)) : '' }}
              </view>
              <view v-if="customRevItems.length" class="text-[10px] text-[#CFD6E6] font-mono-num mt-0.5" data-qa="recon-custom-rev-items">
                其他明细：{{ customRevItems.map((x: any) => x.name + ' ' + fmt(x.amount)).join(' · ') }}
              </view>
            </view>
            <text class="font-mono-num text-sm font-semibold text-[#F4F6FA]">{{ fmt(d.rev || 0) }}</text>
          </view>
          <view class="p-3.5 flex justify-between items-center">
            <view><view class="text-[#D2D8E8]">+ {{ label }}会员充值</view><view class="text-[10px] text-[#63697B] mt-0.5">会员充卡新进账本金（已扣撤回）</view></view>
            <text class="font-mono-num text-sm font-medium text-[#CFD6E6]">+{{ fmt(d.cardTopup || 0) }}</text>
          </view>
          <view class="p-3.5 flex justify-between items-center bg-white/[0.03]" data-qa="recon-total-received">
            <view><view class="text-[#F4F6FA] font-medium">= 收款总额（落袋总进账）</view><view class="text-[10px] text-[#9298AA] mt-0.5">营业实收 + 会员充值 = 营业额 + 充值 − 会员消费</view></view>
            <text class="font-mono-num text-base font-semibold text-[#F4F6FA]">{{ fmt(totalReceived) }}</text>
          </view>
        </view>
        <view class="space-y-2">
          <view
            class="p-3 rounded-xl bg-white/[0.025] border border-white/[0.07] flex items-center justify-between gap-2 text-xs"
            data-qa="recon-unpaid-jump"
            hover-class="k63-press"
            :hover-stay-time="70"
            @click="jumpToPostpayTables()"
          >
            <view class="min-w-0">
              <view class="text-[#D2D8E8]">当前在桌未结</view>
              <view class="text-[10px] text-[#63697B] mt-0.5">实时在座后结账单 · 点击直达后结桌台</view>
            </view>
            <view class="flex items-center gap-1.5 shrink-0 font-mono-num">
              <text class="font-semibold" :class="activeUnpaid > 0 ? 'text-[#E5687D]' : 'text-[#CFD6E6]'">{{ fmt(activeUnpaid) }}</text>
              <text class="text-[#63697B]">›</text>
            </view>
          </view>
          <view class="p-3 rounded-xl bg-white/[0.025] border border-white/[0.06] text-[10.5px] text-[#9298AA] leading-relaxed font-mono-num space-y-1">
            <view>另计（不参与上方加减）：优惠让利 {{ fmt(d.disc || 0) }}（已在折后营业额扣掉）· 累计签单未回 <text class="text-[#E5687D]">{{ fmt(unpaidCredit) }}</text></view>
            <view v-if="(d.nonRevAmount || 0) !== 0" class="text-[#CFD6E6]" data-qa="recon-non-rev">
              非实收/自定义优惠 {{ fmt(d.nonRevAmount) }}{{ nonRevItems.length ? ('（' + nonRevItems.map((x: any) => x.name + ' ' + fmt(x.amount)).join(' · ') + '）') : '' }}
            </view>
          </view>
          <view
            v-if="canOpenFullBiz"
            class="p-3 rounded-xl bg-white/[0.04] border border-white/[0.1] flex items-center justify-between gap-2 text-xs"
            data-qa="recon-full-biz-jump"
            hover-class="k63-press"
            :hover-stay-time="70"
            @click="openFullBizReport()"
          >
            <view class="min-w-0">
              <view class="text-[#F4F6FA] font-medium">查看完整营业报表</view>
              <view class="text-[10px] text-[#8E95A8] mt-0.5">支持任意营业日 / 区间筛选与美团抖音渠道明细</view>
            </view>
            <text class="text-[#CFD6E6] shrink-0">›</text>
          </view>
        </view>
      </view>
    </view>
  </view>
</template>
