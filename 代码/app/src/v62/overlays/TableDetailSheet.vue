<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 桌台详情面板：照 Gemini 原型 renderTableDetailSheet() 里那一段 HTML 原样搬的（结构、类名、文字都不改）。
// 6.3（2026-12-10）照母本改了底下那一排：结清直接回空台（文字）、服务员只有"加单"和"让客人扫码买单"。别的跟 6.2 一样（母本这一段没变）。
// 打开：openOverlay('TableDetailSheet', {})（logic/tables.ts 的 openTableDetail / renderTableDetailSheet），
// 哪张桌、哪张子单、展开哪一行、哪一行高亮都看 state（activeTableId / activeSubBillIdx / selectedItemUid / highlightedItemUid）。
import { computed, watch } from 'vue'
import { state as coreState, fmt, showToast, closeOverlay, tableTotalSpend, subBillUnpaid } from '../core'
import {
  claimTableResponsibility, openTableActionsMenu, finishAlreadyPaidSubBill, removeEmptySubBill,
  reorderOneMore, fireHeldItem, rushItem, giftItem, promptVoidOrRefund, declineCrossTableGift
} from '../logic/tables'
import { startOrdering } from '../logic/ordering'
import { startCheckout } from '../logic/checkout'

const state = coreState as any

// renderTableDetailSheet() 里拼 HTML 之前先算好的那几个数
const t = computed(() => state.tables.find((x: any) => x.id === state.activeTableId))
const sb = computed(() => (t.value ? t.value.subBills[state.activeSubBillIdx] || t.value.subBills[0] : null))
const spend = computed(() => (t.value ? tableTotalSpend(t.value) : 0))
const unpaid = computed(() => (sb.value ? subBillUnpaid(sb.value) : 0))
const minGap = computed(() => (t.value ? Math.max(0, t.value.minSpend - spend.value) : 0))
// 单上有开台例送（店里规则自动送的 ¥0）时：例送行和取存酒那一行都不算"点过东西"（取存酒不落订单明细）。
// 这跟后端"只有例送的单不许结成 ¥0 的单"是同一个口径；单上没有例送的（没开例送的店），照原来的：有东西就算。
const hasOpenGift = computed(() => !!sb.value && sb.value.items.some((i: any) => i.openGift))
const hasAnyItems = computed(() => !!sb.value && (hasOpenGift.value ? sb.value.items.some((i: any) => !i.openGift && !i._wine) : sb.value.items.length > 0))
// 只有例送、一分钱没欠也没收过（没有定金、没分开收过）：既不结账也不"已付清"，只提示还没点酒。
// 收过定金或者收过一部分的不算：那种单后端不让撤台，得能进结账页去处理
const giftOnly = computed(() => hasOpenGift.value && !hasAnyItems.value && unpaid.value === 0 && !(t.value && t.value.deposit > 0) && !(sb.value.partialPaid > 0))
const canQuickFinish = computed(() => hasAnyItems.value && unpaid.value === 0 && minGap.value === 0 && !t.value.linkedTo)
import { live as liveOn, live, openCustomerNote, loadQrDue } from '../live'
import { openStaffQrPaySheet, canCash } from '../logic/tables63'
// 6.3：母本这里是 state.role === 'staff'；真数据下看这个人能不能经手现金（见 6.3-桌台数据约定.md）
const qrOnly = computed(() => !canCash())
// 让客人扫码买单的金额：真数据下用后端算的该收多少（跟亮码面板上的是同一份）；还没算回来、演示数据下，用没付的减去没核销的团购套餐
const setLeft = computed(() => (sb.value ? sb.value.items.filter((i: any) => i.isGroupPkg && !i.paidOnline && !i.gifted).reduce((s: number, i: any) => s + i.price * i.qty, 0) : 0))
const qrSetDue = computed(() => (live.on && state.qrDue != null ? state.qrSetDue || 0 : setLeft.value))
const qrAmt = computed(() => (live.on && state.qrDue != null ? state.qrDue : Math.max(0, unpaid.value - setLeft.value)))
// 外场点开桌子、切子单、单上的东西变了：重新问后端这张单扫码该收多少
watch(() => [qrOnly.value, t.value && t.value.id, state.activeSubBillIdx, unpaid.value], () => { if (live.on && qrOnly.value && t.value) loadQrDue(t.value.id) }, { immediate: true })
</script>

<template>
  <view v-if="t && sb" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay(); state.highlightedItemUid = null"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] flex flex-col max-h-[88%]">
      <view class="px-5 pt-5 pb-3 border-b border-white/[0.06]">
        <view class="flex items-center justify-between">
          <view class="flex items-center gap-2">
            <text class="font-display text-xl font-semibold">{{ t.id }}</text>
            <text class="text-xs text-[#8E93A4]">{{ t.guests }}人 · {{ t.staff || '未认领' }}</text>
            <text v-if="t.linkedTo" class="text-[10px] px-2 py-0.5 rounded-full bg-white/[0.08] text-[#CFD6E6]">联台 {{ t.linkedTo }}</text>
          </view>
          <view class="flex items-center gap-1.5">
            <view class="as-btn px-3 py-1.5 rounded-full btn-dark text-xs text-center" @click="openTableActionsMenu()">•••</view>
            <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center" @click="closeOverlay(); state.highlightedItemUid = null">✕</view>
          </view>
        </view>
        <view v-if="t.status === 'claim'" class="mt-2.5 p-2.5 rounded-xl card-crimson flex items-center justify-between text-xs">
          <text class="text-[#F3F4F8]">空台客人自助扫码下单 · 待绑定负责人</text>
          <view class="as-btn px-3 py-1 rounded-full btn-vapor text-[11px] text-center" @click="claimTableResponsibility(t.id)">认领本桌</view>
        </view>
        <view v-if="t.vipHint" class="text-[11px] text-[#CFD6E6] mt-1.5" @click="liveOn.on && openCustomerNote(t.id)">{{ t.vipHint }}</view>
        <!-- 还没填熟客的桌：露一个"记熟客口味"（原型没有这一行；Gemini 拍板放在这里，不另建熟客页） -->
        <view v-else-if="liveOn.on && t.status !== 'claim'" class="text-[11px] text-[#8E93A4] mt-1.5" @click="openCustomerNote(t.id)">+ 记熟客口味</view>
        <view v-if="sb.partialPaid > 0" class="text-[11px] text-[#CFD6E6] mt-1">本单已分开收款 {{ fmt(sb.partialPaid) }}（已持久化留痕）</view>
        <view v-if="t.minSpend > 0" class="mt-2 flex items-center justify-between text-[10px] text-[#8E93A4]">
          <text>低消 {{ fmt(t.minSpend) }} · 已消费 {{ fmt(spend) }}</text>
          <text :class="minGap > 0 ? 'text-[#E06478]' : 'text-[#CFD6E6]'">{{ minGap > 0 ? '差 ' + fmt(minGap) : '已达标' }}</text>
        </view>
        <view v-if="t.subBills.length > 1" class="mt-2.5 flex items-center gap-1.5 overflow-x-auto no-scrollbar">
          <view v-for="(s, idx) in t.subBills" :key="idx" class="as-btn px-3 py-1 rounded-full text-[11px] shrink-0 text-center" :class="state.activeSubBillIdx === idx ? 'btn-silver' : 'btn-dark'" @click="state.activeSubBillIdx = idx; state.selectedItemUid = null">{{ s.label }} {{ subBillUnpaid(s) > 0 ? '· ' + fmt(subBillUnpaid(s)) : '' }}</view>
        </view>
      </view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
        <view class="px-5 py-1">
          <template v-if="sb.items.length">
            <view v-for="it in sb.items" :key="it.uid" class="border-b border-white/[0.06] last:border-0" :class="state.highlightedItemUid === it.uid ? 'bg-[#C4253D]/10 -mx-2 px-2 rounded-xl' : ''">
              <view class="py-3 flex items-center justify-between gap-2 cursor-pointer" @click="state.selectedItemUid = state.selectedItemUid === it.uid ? null : it.uid">
                <view class="min-w-0">
                  <view class="flex items-center gap-1.5 flex-wrap">
                    <text class="text-[13px] font-medium" :class="it.gifted && !it.isCrossGift ? 'text-[#8E93A4]' : 'text-[#F3F4F8]'">{{ it.name }}</text>
                    <text v-if="it.isCrossGift" class="text-[9px] px-1.5 py-0.5 rounded bg-[#C4253D]/25 text-[#E06478]">邻桌赠饮</text>
                    <text v-if="it.paidOnline" class="text-[9px] px-1.5 py-0.5 rounded bg-white/[0.09] text-[#CFD6E6]">已付</text>
                    <text v-if="it.isGroupPkg" class="text-[9px] px-1.5 py-0.5 rounded bg-white/[0.09] text-[#CFD6E6]">团购</text>
                    <text v-if="it.gifted && !it.isCrossGift" class="text-[9px] px-1.5 py-0.5 rounded bg-white/[0.06] text-[#8E93A4]">{{ it.openGift ? '例送' : '赠' }}</text>
                    <text v-if="it.state === 'held'" class="text-[9px] px-1.5 py-0.5 rounded bg-white/[0.09] text-[#CFD6E6]">稍后上</text>
                    <text v-if="it.rushed" class="text-[9px] px-1.5 py-0.5 rounded bg-[#C4253D]/25 text-[#E06478]">催</text>
                  </view>
                  <view class="text-[10px] text-[#6A6E80] mt-0.5">{{ it.spec }}</view>
                </view>
                <view class="text-right shrink-0">
                  <view class="font-mono-num text-[13px]" :class="it.paidOnline || it.gifted ? 'text-[#8E93A4]' : 'text-[#F3F4F8]'">{{ it.gifted ? '¥0' : fmt(it.price * it.qty) }}</view>
                  <view class="font-mono-num text-[10px] text-[#525668]">×{{ it.qty }}</view>
                </view>
              </view>
              <view v-if="state.selectedItemUid === it.uid" class="pb-3 flex items-center gap-1.5 fade-in flex-wrap">
                <template v-if="it.isCrossGift">
                  <view class="as-btn px-3 py-1.5 rounded-full btn-silver text-[11px] text-center" @click="state.selectedItemUid = null; showToast('已确认送上桌：' + it.name)">确认已送达</view>
                  <view class="as-btn px-3 py-1.5 rounded-full bg-[#C4253D]/15 text-[#E06478] border border-[#C4253D]/35 text-[11px] text-center" @click="declineCrossTableGift(it.uid)">拒收原路退 ({{ fmt(it.giftPaidAmt || 0) }})</view>
                </template>
                <template v-else>
                  <view class="as-btn px-3 py-1.5 rounded-full btn-silver text-[11px] text-center" @click="reorderOneMore(it.uid)">+1 再来一杯</view>
                  <view v-if="it.state === 'held'" class="as-btn px-3 py-1.5 rounded-full btn-vapor text-[11px] text-center" @click="fireHeldItem(it.uid)">叫起出品</view>
                  <view v-else class="as-btn px-3 py-1.5 rounded-full btn-dark text-[11px] text-center" @click="rushItem(it.uid)">催单</view>
                  <view v-if="!it.gifted && !it.paidOnline && !it.isGroupPkg" class="as-btn px-3 py-1.5 rounded-full btn-dark text-[11px] text-center" @click="giftItem(it.uid)">赠酒</view>
                  <view v-if="it.paidOnline" class="as-btn px-3 py-1.5 rounded-full bg-[#C4253D]/15 text-[#E06478] border border-[#C4253D]/35 text-[11px] text-center" @click="promptVoidOrRefund(it.uid, true)">原路退款</view>
                  <view v-else class="as-btn px-3 py-1.5 rounded-full bg-[#C4253D]/15 text-[#E06478] border border-[#C4253D]/35 text-[11px] text-center" @click="promptVoidOrRefund(it.uid, false)">退品</view>
                </template>
              </view>
            </view>
          </template>
          <view v-else class="py-10 text-center space-y-2.5">
            <view class="text-xs text-[#525668]">本单暂无酒水</view>
            <view v-if="t.subBills.length > 1" class="flex justify-center">
              <view class="as-btn px-3.5 py-1.5 rounded-full btn-dark text-[11px] text-[#E06478] text-center" @click="removeEmptySubBill(state.activeSubBillIdx)">撤除此空搭台子单</view>
            </view>
          </view>
        </view>
      </scroll-view>

      <view class="px-5 py-4 border-t border-white/[0.08] bg-[#0B0B10] grid grid-cols-3 gap-2 k64-safe-b">
        <view class="as-btn py-3 rounded-full btn-dark text-xs font-medium text-[#F3F4F8] text-center" data-qa="table-detail-add" @click="startOrdering()">加单</view>
        <view v-if="canQuickFinish" class="as-btn col-span-2 py-3 rounded-full btn-silver text-xs text-center" data-qa="table-detail-finish" @click="finishAlreadyPaidSubBill()">已付清 · {{ t.subBills.length > 1 ? '结束本子单' : '结束并恢复空台' }}</view>
        <view v-else-if="giftOnly" class="col-span-2 py-3 rounded-full btn-dark text-xs text-center text-[#9DA4B8]" data-qa="table-detail-gift-only">还没点酒 · 不喝了点 ··· 撤台</view>
        <!-- 6.3 现金隔离：不能经手现金的人（母本里的服务员）这里只有"让客人扫码买单"，没有去结账（手工收银）的入口 -->
        <view v-else-if="qrOnly" class="as-btn col-span-2 py-3 rounded-full btn-vapor text-xs text-center" data-qa="table-detail-staff-qr" @click="openStaffQrPaySheet(t.id)">让客人扫码买单 {{ qrAmt > 0 ? '· ' + fmt(qrAmt) : '' }}</view>
        <view v-else class="as-btn col-span-2 py-3 rounded-full btn-vapor text-xs text-center" data-qa="table-detail-checkout" @click="startCheckout()">去结账 {{ unpaid > 0 ? '· ' + fmt(unpaid) : '· ¥0' }}</view>
        <!-- 这张单上有没核销的团购套餐：扫码不收这一份，写明白（按钮上的数跟码上的数是同一个）。必须放在上面那串 v-if / v-else 的后面，插在中间会把它们拆开 -->
        <view v-if="qrOnly && !canQuickFinish && qrSetDue > 0" class="col-span-3 text-[10px] text-[#8E93A4] text-center" data-qa="table-detail-qr-note">不含团购 {{ fmt(qrSetDue) }}（交吧台核券）</view>
      </view>
    </view>
  </view>
</template>
