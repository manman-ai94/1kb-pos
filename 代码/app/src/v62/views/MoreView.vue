<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 更多页：照 Gemini 原型 renderMoreView() 原样搬的（结构、类名、文字都不改）。
import { live } from '../live'
import { computed } from 'vue'
import { state as coreState, fmt } from '../core'
import { openShiftCloseModal, openAddExpenseModal } from '../logic/more'
import { openExpenseDetailModal, openCreditTabsModal, openAuditModal, openClosingPosterModal } from '../logic/boss'
import { openMemberSheet } from '../logic/member63'

const state = coreState as any
// 真数据：点顶上自己的名字进"我的"（改密码、退出登录）。原型里没有这个入口，演示数据下点了没反应
const openMine = () => { if (live.on) uni.navigateTo({ url: '/pages/mine/index' }) }

const occupiedLockers = computed(() => state.lockers.filter((l: any) => l.occupied).length)
const shiftCashExp = computed(() => state.expenses.filter((e: any) => e.isCash).reduce((s: number, e: any) => s + e.amt, 0))
const myComm = computed(() => state.commissions.reduce((s: number, c: any) => s + c.earn, 0))
// 老板经营账本（0.6.1 从看板最底下挪过来的：支出、净结余、签单未回、风控验收、打烊战报）。都是今天的数
const today = computed<any>(() => (state.dashboardData && state.dashboardData.today) || {})
const totalExp = computed(() => (today.value.expTotal != null ? today.value.expTotal : (today.value.fixedDaily || 0) + state.expenses.reduce((s: number, e: any) => s + e.amt, 0)))
const net = computed(() => (today.value.rev || 0) - totalExp.value)
const unpaidCredit = computed(() => (state.creditTabs || []).filter((c: any) => !c.settled).reduce((s: number, c: any) => s + c.amt, 0))
const shiftWaiting = computed(() => state.shift.closed || state.shift.pendingAccept)
</script>

<template>
  <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar fade-in">
    <view class="px-5 pb-8 space-y-4">
      <view class="pt-1  pb-2 border-b border-white/[0.06]" style="padding-right:var(--cap-right, 112px)" @click="openMine()">
        <view class="text-base font-semibold">{{ state.currentStaff }} · {{ state.roleLabel || (state.role === 'boss' ? '店主' : '当班店员') }}</view>
        <!-- "账号 ›"：原型没有（它不用登录）。真数据下放在名片这一行的右边，让人一眼知道点进去能改密码、退出登录（Gemini 拍板放这里） -->
        <view class="text-[11px] text-[#8E93A4] mt-0.5 flex items-center justify-between"><text :class="live.on ? 'truncate min-w-0' : ''">{{ state.shopName }} · {{ state.shift.name }}</text><text v-if="live.on" class="text-[#CFD6E6] shrink-0 whitespace-nowrap ml-2">账号 ›</text></view>
      </view>

      <view class="space-y-2">
        <view class="text-[10px] text-[#6A6E80] px-1">当班</view>
        <view class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs" @click="openShiftCloseModal()">
          <text>交班盲盘对账</text>
          <text class="text-[#8E93A4]">{{ state.shift.closed ? '待老板验收 ›' : '去交班 ›' }}</text>
        </view>
        <view class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs" @click="openAddExpenseModal()">
          <text>记一笔零散现金支出</text>
          <text class="text-[#8E93A4] font-mono-num">本班现金 {{ fmt(shiftCashExp) }} ›</text>
        </view>
      </view>

      <view class="space-y-2">
        <view class="text-[10px] text-[#6A6E80] px-1">客人与酒柜</view>
        <view class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs" @click="state.subScreen = 'lockers'">
          <text>数字酒柜（存取酒）</text>
          <text class="text-[#CFD6E6] font-mono-num">在存 {{ occupiedLockers }} 瓶 ›</text>
        </view>
        <!-- 订台管理：原型没有这一行。预订按日期隔离以后，桌台上只看得到今晚锁着的，以后的预订要有地方看和处理（Gemini 验收第 5 项） -->
        <view class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs" v-if="live.on" @click="state.subScreen = 'reservations'">
          <text>订台管理</text>
          <text class="text-[#CFD6E6] font-mono-num">{{ (state.reservations || []).length }} 个预订 ›</text>
        </view>
      </view>

      <view class="space-y-2" v-if="live.on && state.canCash !== false && state.memberOn" data-qa="more-member-block">
        <view class="text-[10px] text-[#6A6E80] px-1">会员</view>
        <view class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs" data-qa="more-member" @click="openMemberSheet()">
          <text>会员储值（建卡 · 充值 · 查余额）</text>
          <text class="text-[#CFD6E6] font-mono-num">{{ state.role === 'boss' ? '今日充值 ' + fmt(today.cardTopup || 0) + ' ›' : '去办理 ›' }}</text>
        </view>
      </view>

      <view class="space-y-2" v-if="live.on && state.role === 'boss'" data-qa="more-books">
        <view class="text-[10px] text-[#6A6E80] px-1">老板经营账本</view>
        <view class="grid grid-cols-3 gap-2">
          <view class="as-btn p-3 rounded-2xl card-metal text-left" data-qa="more-expense" @click="openExpenseDetailModal()">
            <view class="text-[10px] text-[#8E93A4]">今日支出 ›</view>
            <view class="font-mono-num text-sm font-medium text-[#F3F4F8] mt-1">{{ fmt(totalExp) }}</view>
          </view>
          <view class="p-3 rounded-2xl card-metal">
            <view class="text-[10px] text-[#8E93A4]">今日净结余</view>
            <view class="font-mono-num text-sm font-medium mt-1" :class="net >= 0 ? 'text-[#CFD6E6]' : 'text-[#E06478]'">{{ fmt(net) }}</view>
          </view>
          <view class="as-btn p-3 rounded-2xl card-metal text-left" data-qa="more-credit" @click="openCreditTabsModal()">
            <view class="text-[10px] text-[#8E93A4]">签单未回 ›</view>
            <view class="font-mono-num text-sm font-medium text-[#E06478] mt-1">{{ fmt(unpaidCredit) }}</view>
          </view>
        </view>
        <view class="w-full p-3.5 rounded-2xl card-crimson flex items-center justify-between text-xs" data-qa="more-audit" @click="openAuditModal()">
          <text class="text-[#F3F4F8]">{{ shiftWaiting ? '有交班盲盘单待验收 · ' : '' }}风控 {{ state.auditLogs.length }} 条 · 赠 {{ fmt(state.shift.giftQuotaUsed) }}</text>
          <text class="text-[#E06478]">{{ shiftWaiting ? '验收 ›' : '查看 ›' }}</text>
        </view>
        <view class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs" data-qa="more-poster" @click="openClosingPosterModal()">
          <text>打烊战报</text>
          <text class="text-[#8E93A4]">生成 ›</text>
        </view>
      </view>

      <view class="space-y-2">
        <view class="text-[10px] text-[#6A6E80] px-1">业绩</view>
        <view class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs" @click="state.subScreen = 'commissions'">
          <text>实时单品提成明细</text>
          <text class="text-[#CFD6E6] font-mono-num">本班 {{ fmt(myComm) }} ›</text>
        </view>
      </view>

    </view>
  </scroll-view>
</template>
