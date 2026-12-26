<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.3 服务员亮码请客人扫码买单：照母本 openStaffQrPaySheet(tid) 里 renderOverlay 的那一段原样搬的（白底高对比收款码）。
// 打开：openOverlay('StaffQrPaySheet', { tid })（logic/tables63.ts 的 openStaffQrPaySheet）。
// 现金隔离：这里没有任何手工收现的入口，客人要付现金只能"呼吧台"。
import { computed } from 'vue'
import { state as coreState, fmt, closeOverlay, subBillUnpaid, tableUnpaidSpend } from '../core'
import { openTableDetail } from '../logic/tables'
import { simulateGuestQrSettle, requestCashierForCash } from '../logic/tables63'
import { startCheckout } from '../logic/checkout'
import { live, loadQrDue } from '../live'
import { me } from '@/utils/session'

const props = defineProps<{ tid: string }>()
const state = coreState as any

// openStaffQrPaySheet() 里拼 HTML 之前先算好的那几个
const t = computed(() => state.tables.find((x: any) => x.id === props.tid))
const sb = computed(() => (t.value ? (t.value.subBills || [])[state.activeSubBillIdx] || (t.value.subBills || [])[0] : null))
const unpaid = computed(() => (sb.value ? subBillUnpaid(sb.value) : t.value ? tableUnpaidSpend(t.value) : 0))
// 1.1.0 L3 rc3 P1-1：金额遮罩模式下用服务端布尔位判定可付状态并显示 '--'，杜绝误判 ¥0 无法亮码
const qrMasked = computed(() => live.on && !!state.qrMasked)
const hasNormalDue = computed(() => (!live.on ? unpaid.value > 0 : (state.qrDue != null && (!!state.qrHasNormalDue || Number(state.qrDue) > 0))))
const hasSetDue = computed(() => live.on && (!!state.qrHasSetDue || Number(state.qrSetDue || 0) > 0))
const hasOverDeposit = computed(() => live.on && (!!state.qrHasOverDeposit || (state.qrDue != null && Number(state.qrDue) < 0)))
const canEnterMixCheckout = computed(() => {
  if (!live.on) return true
  if (qrMasked.value || state.qrDue == null) return false
  if (t.value && t.value._amountMasked) return false
  const ext = me.perms && !me.perms.owner ? (me.perms as any).extPerms : null
  if (ext && (ext.hideOrderAmount || ext.tableCheckout === false)) return false
  return true
})
// 真数据：码上写后端算的该收多少（当前这张单，含低消补差），遮罩模式展示 '--'；还没算回来先空着
const due = computed(() => (live.on ? (state.qrDue == null ? '' : (qrMasked.value ? '--' : fmt(state.qrDue))) : fmt(unpaid.value)))

// 母本画的示意码：7×7，1 是黑、0 是白
const QR = [1,1,1,0,1,1,1, 1,0,1,1,1,0,1, 1,1,1,0,1,1,1, 0,1,0,1,0,1,0, 1,1,1,1,0,1,1, 1,0,1,0,1,0,1, 1,1,1,0,1,1,0]

// 1.0.1 PM-Bug#4：呼吧台收现金增加二次确认，防止外场亮码屏误触直接把未操作付款订单推入「待收现金」
function onCallCashier() {
  if (!t.value) return
  const tid = t.value.id
  const amtHint = due.value && !qrMasked.value ? '（' + due.value + '）' : ''
  uni.showModal({
    title: '呼叫吧台收现金',
    content: `确认客人要使用现金支付 ${tid} 桌${amtHint}？确认后将推送至吧台「待收现金」列表。`,
    confirmText: '确认呼叫',
    confirmColor: '#C4253D',
    cancelText: '取消',
    success: (res) => {
      if (res.confirm) {
        requestCashierForCash(tid)
      }
    },
  })
}
</script>

<template>
  <view v-if="t" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/82 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-4">
      <view class="flex items-center justify-between">
        <view>
          <view class="text-sm font-semibold text-[#F4F6FA]">{{ t.id }} 桌 · 亮码请客人扫码买单</view>
          <view class="text-[11px] text-[#9298AA] mt-0.5">客人扫码直进系统通道 · 业绩提成 100% 归属 {{ t.staff || state.currentStaff }}</view>
        </view>
        <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center" data-qa="staff-qr-close" @click="openTableDetail(t.id, { keepCashReturn: true, keepClearBoardReturn: true })">✕</view>
      </view>

      <!-- Dark-room high-contrast pure white QR card (GEMINI.md iron rule) -->
      <view class="rounded-2xl bg-white p-5 flex flex-col items-center gap-2.5 text-[#060609]" data-qa="staff-qr-card">
        <view class="font-mono-num text-2xl font-semibold tracking-tight">{{ due }}</view>
        <view style="width:152px;height:152px;padding:10px;border-radius:12px;background:#FFFFFF;border:1.5px solid #060609;display:grid;grid-template-columns:repeat(7,1fr);gap:3px;">
          <view v-for="(v, i) in QR" :key="i" :style="'background:' + (v ? '#060609' : '#FFFFFF') + ';border-radius:2px;'"></view>
        </view>
        <view class="text-[11px] font-medium" style="color:#3A3E4A;">微信 / 支付宝扫一扫 · 绑定 {{ t.id }} 桌自动核销</view>
        <view v-if="live.on && hasSetDue" class="text-[11px] font-medium" style="color:#3A3E4A;" data-qa="staff-qr-set-note">不含团购 {{ qrMasked ? '--' : fmt(state.qrSetDue) }}（交吧台核券）</view>
      </view>

      <!-- Helium P2-3 & P2-5：无单态/拉取失败/拉取中均严禁暴露可点击付款按钮 -->
      <view v-if="live.on && state.qrNoOrder" class="w-full py-3 rounded-full btn-dark text-xs text-center text-[#9DA4B8]" data-qa="staff-qr-no-order">当前桌台已无待结订单</view>
      <view v-else-if="live.on && state.qrDue == null && state.qrLoadErr" class="as-btn w-full py-3 rounded-full btn-dark text-xs text-center text-[#FF8DA3]" data-qa="staff-qr-retry" @click="loadQrDue(t.id)">应付金额拉取失败 · 点此重试</view>
      <view v-else-if="live.on && state.qrDue == null" class="w-full py-3 rounded-full btn-dark text-xs text-center text-[#9DA4B8]" data-qa="staff-qr-loading">正在计算应付金额…</view>
      <!-- 该收为 0：没有要扫码付的钱（只剩没核销的团购套餐，或者已经付清了），不出"模拟到账"，写明白 -->
      <view v-else-if="live.on && !hasNormalDue" class="w-full py-3 rounded-full btn-dark text-xs text-center text-[#9DA4B8]" data-qa="staff-qr-nothing">{{ hasOverDeposit ? '定金多出 · 请交吧台结清退余款' : hasSetDue ? '只剩团购套餐没核销 · 请交吧台核券' : '这张单现在没有要扫码付的钱' }}</view>
      <view v-else class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center" data-qa="staff-qr-sim-paid" @click="simulateGuestQrSettle(t.id)">模拟客人已扫码付款（自动到账）</view>

      <view class="pt-1 border-t border-white/[0.06] flex items-center justify-between gap-2">
        <view class="text-[10.5px] text-[#8E93A4]">服务员无手工收现权限 · 现金交吧台</view>
        <view class="as-btn px-3.5 py-2 rounded-full btn-dark text-[11px] text-[#FF8DA3] text-center" data-qa="staff-qr-call-cashier" @click="onCallCashier()">客人付现金 · 呼吧台</view>
      </view>
      <!-- 0.9.3 #8 现金 + 微信/支付宝组合付：遮罩或禁结账角色隐藏入口，避免进 ¥0 结账页 -->
      <view v-if="canEnterMixCheckout" class="as-btn w-full py-2.5 rounded-full btn-dark text-[11px] text-center" data-qa="staff-qr-mix" @click="startCheckout()">现金 + 扫码组合付 ›</view>
    </view>
  </view>
</template>
