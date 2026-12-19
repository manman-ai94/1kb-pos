<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 更多页：照 Gemini 原型 renderMoreView() 原样搬的（结构、类名、文字都不改）。
import { live } from '../live'
import { computed, onMounted, ref } from 'vue'
import { state as coreState, fmt } from '../core'
import { openShiftCloseModal, openAddExpenseModal } from '../logic/more'
import { openExpenseDetailModal, openCreditTabsModal, openAuditModal, openClosingPosterModal } from '../logic/boss'
import { openMemberSheet } from '../logic/member63'
import { openShopScreen, openShopSignerSheet, openShopOpenGiftSheet } from '../logic/shop63'
import { shopCan, shopIsOwner, shopPerfOn, shopPresetReadable, bpPct, refreshShopHome, loadLeakBrief, leakBriefNow, leakBadCount, toggleAutoClearAfterPay, saveUnpaidCancelMinutesNow, refreshApprovalSummary } from '../live'
import { openLeakSheet, leakCanSee } from '../logic/risk63'
import ShopSubCard from '../components/ShopSubCard.vue'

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
// 0.6.6 门店管理（手机管店四件套）：只有真数据下、店主或有"后台管理"的人看得到。四块砖上的小字进这一页时取一遍
const canShop = computed(() => shopCan())
const shop = computed<any>(() => state.shop || {})
const staffOn = computed(() => (shop.value.staffs || []).filter((x: any) => x.active).length)
// 酒单的在售、沽清用点单页已经取好的酒单数（团购套餐不算酒）
const drinks = computed(() => (state.menu || []).filter((m: any) => !m.isGroupPkg))
const drinksOut = computed(() => drinks.value.filter((m: any) => m.soldOut).length)
const shopTables = computed(() => (shop.value.tables || []).filter((t: any) => !t.off))
const minTables = computed(() => shopTables.value.filter((t: any) => t.minSpend > 0).length)
// 「酒8% · 充5% · 4档」：没开通的那一样不写
const rulesSub = computed(() => {
  const r = shop.value.rule, out: string[] = []
  if (shopPerfOn() && r) { out.push('酒' + bpPct(r.rateBp) + '%'); out.push('充' + bpPct(r.topupRateBp) + '%') }
  if (shopPresetReadable() && (shop.value.presets || []).length) out.push((shop.value.presets || []).length + '档')
  return out.join(' · ')
})
// 0.6.7 宫格下面的两行：常用签单人几个、开台例送开没开
const signerCnt = computed(() => (shop.value.signers || []).length)
const giftSub = computed(() => { const g = shop.value.openGift; return g && g.enabled ? '已开：' + (g.productName || '') + ' ×' + g.quantity : '未开' })
// 0.6.8 漏水体检：入口行上的小结（今日有几样要看）。进这一页时取一遍；数没取到之前不写几项
const leakBad = computed(() => leakBadCount(leakBriefNow()))
const leakSum = computed(() => (leakBad.value === null ? '' : leakBad.value > 0 ? leakBad.value + ' 项要看' : '今日正常'))
const apprSummary = computed(() => state.approvalSummary || { total: 0, voidCount: 0, swapCount: 0, overGiftCount: 0 })
const unpaidCancelOpen = ref(false)
const UNPAID_PRESETS = [0, 5, 10, 15, 30, 60]
const unpaidCancelCur = computed(() => (state.unpaidCancelMinutes != null ? Number(state.unpaidCancelMinutes) : 10))
async function pickUnpaidCancel(mins: number) {
  const ok = await saveUnpaidCancelMinutesNow(mins)
  if (ok) unpaidCancelOpen.value = false
}
onMounted(() => { if (canShop.value) refreshShopHome(); if (leakCanSee()) loadLeakBrief(); if (live.on) refreshApprovalSummary() })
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
        <view v-if="live.on" class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs" data-qa="more-approvals-entry" @click="state.subScreen = 'approvals'">
          <view class="flex items-center gap-2">
            <text>管理审批（退品 / 换品 / 超额赠）</text>
            <text v-if="apprSummary.total > 0" class="px-1.5 py-0.5 rounded-full bg-[#C4253D] text-[10px] text-white font-mono-num">{{ apprSummary.total }}</text>
          </view>
          <text class="text-[#8E93A4]">{{ apprSummary.total > 0 ? `待审 ${apprSummary.total} ›` : '查看记录 ›' }}</text>
        </view>
      </view>

      <!-- 0.6.6 门店管理 · 手机管店：照 6.3 母本的 2×2 宫格。真数据才有，只给店主和有"后台管理"的人 -->
      <view class="space-y-2" v-if="live.on && canShop" data-qa="more-shop">
        <view class="flex items-center justify-between px-1">
          <text class="text-[10px] text-[#6A6E80]">门店管理 · 手机管店（无需开电脑）</text>
          <text class="text-[10px] text-[#8E95A8]">仅店主/店长</text>
        </view>
        <view class="k63-sm-grid">
          <view class="k63-sm-tile" data-qa="more-shop-staff" @click="openShopScreen('staff')">
            <view class="k63-sm-tile-head">
              <text class="k63-sm-badge k63-sm-badge-red">员</text>
              <text class="text-[10px] text-[#7D8498]">›</text>
            </view>
            <view class="k63-sm-title">员工与岗位</view>
            <view class="k63-sm-sub font-mono-num">{{ staffOn }} 人在职</view>
          </view>
          <view class="k63-sm-tile" data-qa="more-shop-menu" @click="openShopScreen('menu')">
            <view class="k63-sm-tile-head">
              <text class="k63-sm-badge">酒</text>
              <text class="text-[10px] text-[#7D8498]">›</text>
            </view>
            <view class="k63-sm-title">酒单与沽清</view>
            <view class="k63-sm-sub font-mono-num">{{ drinks.length - drinksOut }} 在售 · {{ drinksOut }} 沽清</view>
          </view>
          <view class="k63-sm-tile" data-qa="more-shop-tables" @click="openShopScreen('tables')">
            <view class="k63-sm-tile-head">
              <text class="k63-sm-badge">台</text>
              <text class="text-[10px] text-[#7D8498]">›</text>
            </view>
            <view class="k63-sm-title">桌台与低消</view>
            <view class="k63-sm-sub font-mono-num">{{ shopTables.length }} 桌 · {{ minTables }} 低消桌</view>
          </view>
          <view class="k63-sm-tile" data-qa="more-shop-rules" @click="openShopScreen('rules')">
            <view class="k63-sm-tile-head">
              <text class="k63-sm-badge">提</text>
              <text class="text-[10px] text-[#7D8498]">›</text>
            </view>
            <view class="k63-sm-title">提成与充卡档</view>
            <view class="k63-sm-sub font-mono-num">{{ rulesSub }}</view>
          </view>
        </view>
        <!-- 0.6.7 宫格是母本定稿不动；常用签单人、开台例送母本没有，照这一页别的行的样子接在下面 -->
        <view class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs" data-qa="more-shop-signers" @click="openShopSignerSheet()">
          <text>常用签单人</text>
          <text class="text-[#CFD6E6] font-mono-num">{{ signerCnt }} 人 ›</text>
        </view>
        <view class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs gap-2" data-qa="more-shop-opengift" @click="openShopOpenGiftSheet()">
          <text class="shrink-0">开台例送</text>
          <text class="text-[#CFD6E6] truncate min-w-0">{{ giftSub }} ›</text>
        </view>
        <!-- 0.8.0 #14 门店参数：付款后是否默认自动清台（仅店主可改，默认关闭） -->
        <view v-if="shopIsOwner()" class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs gap-2" data-qa="more-shop-autoclear" @click="toggleAutoClearAfterPay()">
          <view class="min-w-0">
            <view>付款后自动清台</view>
            <view class="text-[10px] text-[#7D8498] mt-0.5 truncate">{{ state.autoClearAfterPay ? '整单付完即刻清台回空桌' : '已关闭 · 付完保留消费红卡，可续单或手动清台' }}</view>
          </view>
          <text class="shrink-0 font-medium" :class="state.autoClearAfterPay ? 'text-[#E06478]' : 'text-[#CFD6E6]'">{{ state.autoClearAfterPay ? '已开启 ›' : '已关闭 ›' }}</text>
        </view>
        <!-- 0.9.6 #4 门店参数：未结订单（先付后出票）超时自动取消分钟数 -->
        <view class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs gap-2" data-qa="more-shop-unpaid-cancel" @click="unpaidCancelOpen = true">
          <view class="min-w-0">
            <view>未结订单自动取消</view>
            <view class="text-[10px] text-[#7D8498] mt-0.5 truncate">{{ unpaidCancelCur > 0 ? `点单进结账未付，满 ${unpaidCancelCur} 分钟自动取消（不出票）` : '已关闭 · 仅支持人工点「取消订单」' }}</view>
          </view>
          <text class="shrink-0 font-mono-num text-[#CFD6E6]">{{ unpaidCancelCur > 0 ? unpaidCancelCur + ' 分钟 ›' : '已关闭 ›' }}</text>
        </view>
      </view>

      <!-- 1.0.0 Batch 2（3A + 4C + 5A）：门店商业服务授权与达标免单进度（仅真数据下展示，iOS 小程序严守零支付引导） -->
      <ShopSubCard v-if="live.on" />

      <!-- 0.9.6 #4 未结订单超时自动取消参数弹窗 -->
      <view v-if="unpaidCancelOpen" class="k63-staff-mask">
        <view class="absolute inset-0 bg-black/80" @click="unpaidCancelOpen = false"></view>
        <view class="relative z-10 w-full sheet-up k63-staff-sheet k64-safe-b" data-qa="more-unpaid-cancel-modal">
          <view class="flex items-center justify-between">
            <view class="text-sm font-semibold text-[#F4F6FA]">未结订单自动取消时长</view>
            <view class="w-7 h-7 rounded-full btn-dark text-xs flex items-center justify-center" @click="unpaidCancelOpen = false">✕</view>
          </view>
          <view class="text-[11px] text-[#8E95A8]">点单点「结账付款」未付返回时生成未结订单（未出吧台票）；超过设定时长仍未付款自动取消。</view>
          <view class="grid grid-cols-3 gap-2">
            <view
              v-for="m in UNPAID_PRESETS"
              :key="m"
              class="as-btn py-2.5 rounded-xl text-xs font-mono-num text-center"
              :class="unpaidCancelCur === m ? 'btn-silver font-semibold' : 'btn-dark text-[#CFD6E6]'"
              :data-qa="'unpaid-preset-' + m"
              @click="pickUnpaidCancel(m)"
            >{{ m === 0 ? '不自动取消' : m + ' 分钟' }}</view>
          </view>
        </view>
      </view>

      <view class="space-y-2">
        <view class="text-[10px] text-[#6A6E80] px-1">客人与酒柜</view>
        <view class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs" @click="state.subScreen = 'lockers'">
          <text>数字酒柜（存取酒）</text>
          <text class="text-[#CFD6E6] font-mono-num">在存 {{ occupiedLockers }} 瓶 ›</text>
        </view>
        <!-- 订台管理：原型没有这一行。预订按日期隔离以后，桌台上只看得到今晚锁着的，以后的预订要有地方看和处理（Gemini 验收第 5 项） -->
        <view data-qa="more-reservations" class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs" v-if="live.on" @click="state.subScreen = 'reservations'">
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
        <!-- 0.6.8 漏水体检：母本没有这一行，照这一页别的行的样子接在风控下面。右边是今日小结，数没取到时只写"查看" -->
        <view class="w-full p-3.5 rounded-2xl card-metal flex items-center justify-between text-xs" data-qa="more-leak" @click="openLeakSheet()">
          <text>漏水体检</text>
          <text class="font-mono-num" :class="leakBad !== null && leakBad > 0 ? 'text-[#E06478]' : 'text-[#8E93A4]'" data-qa="more-leak-sum">{{ leakSum ? leakSum + ' ›' : '查看 ›' }}</text>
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
