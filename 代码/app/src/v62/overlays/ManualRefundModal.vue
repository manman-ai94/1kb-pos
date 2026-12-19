<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.8.0 #5 手动分渠道原路退款面板：
// 退品审核通过后若本桌存在待退金额（overpaid > 0），展示该单全部可退收款流水（微信/支付宝/现金/会员卡），
// 支持组合结账分别手动输入各支付方式退款金额并一键原路退回，退清后可正常清台。
import { computed, onMounted, ref } from 'vue'
import { state as coreState, fmt, showToast } from '../core'
import { live, loadOrderPaymentsForRefund, commitManualRefunds } from '../live'
import { openTableDetail } from '../logic/tables'

const props = defineProps<{ tid: string }>()
const state = coreState as any

interface RefundRow {
  id: number
  method: number
  label: string
  amount: number
  refunded: number
  refundable: number
}

const loading = ref<boolean>(true)
const orderId = ref<number>(0)
const needRefund = ref<number>(0)
const rows = ref<RefundRow[]>([])
const inputs = ref<Record<number, string>>({})
const reason = ref<string>('退品手动原路退款')

async function init() {
  loading.value = true
  const t = state.tables.find((x: any) => x.id === props.tid)
  const sb = t && (t.subBills[state.activeSubBillIdx] || t.subBills[0])
  if (!live.on) {
    const over = Math.max(0, Number((sb && sb._overpaid) || 0))
    needRefund.value = over
    rows.value = over > 0
      ? [
          { id: 1, method: 3, label: '现金', amount: Math.ceil(over / 2), refunded: 0, refundable: Math.ceil(over / 2) },
          { id: 2, method: 1, label: '微信支付', amount: Math.max(0, over - Math.ceil(over / 2)), refunded: 0, refundable: Math.max(0, over - Math.ceil(over / 2)) },
        ].filter((r) => r.refundable > 0)
      : []
    inputs.value = {}
    loading.value = false
    return
  }
  const oid = Number((sb && sb._orderId) || 0)
  orderId.value = oid
  if (!oid) {
    loading.value = false
    return
  }
  try {
    const data = await loadOrderPaymentsForRefund(oid)
    needRefund.value = data.overpaidYuan
    rows.value = data.payments
    inputs.value = {}
  } catch (e: any) {
    showToast((e && e.msg) || '加载可退收款流水失败', true)
  } finally {
    loading.value = false
  }
}

onMounted(init)

function numOf(id: number): number {
  const n = Number(inputs.value[id])
  if (!Number.isFinite(n) || n <= 0) return 0
  return Math.round(n * 100) / 100
}

const enteredSum = computed<number>(() => {
  let s = 0
  rows.value.forEach((r) => { s += numOf(r.id) })
  return Math.round(s * 100) / 100
})

const leftToFill = computed<number>(() => Math.max(0, Math.round((needRefund.value - enteredSum.value) * 100) / 100))

function onRowInput(id: number, e: any) {
  inputs.value = { ...inputs.value, [id]: String((e && e.detail && e.detail.value) || '') }
}

function fillMax(r: RefundRow) {
  const otherSum = Math.round((enteredSum.value - numOf(r.id)) * 100) / 100
  const remainNeed = Math.max(0, Math.round((needRefund.value - otherSum) * 100) / 100)
  const v = Math.min(r.refundable, remainNeed > 0 ? remainNeed : r.refundable)
  inputs.value = { ...inputs.value, [r.id]: v > 0 ? String(v) : '' }
}

function goBack() {
  openTableDetail(props.tid, { keepCashReturn: true, keepClearBoardReturn: true })
}

async function submit() {
  const picks = rows.value
    .map((r) => ({ paymentId: r.id, amountYuan: numOf(r.id), label: r.label, max: r.refundable }))
    .filter((x) => x.amountYuan > 0)
  if (!picks.length) return showToast('请先在对应支付方式填写退款金额', true)
  const over = picks.find((x) => x.amountYuan > x.max + 0.001)
  if (over) return showToast(`${over.label} 最多可退 ${fmt(over.max)}`, true)
  if (needRefund.value > 0 && enteredSum.value > needRefund.value + 0.001) {
    return showToast(`合计退款 ${fmt(enteredSum.value)} 超过本桌待退金额 ${fmt(needRefund.value)}`, true)
  }
  if (!live.on) {
    const t = state.tables.find((x: any) => x.id === props.tid)
    const sb = t && (t.subBills[state.activeSubBillIdx] || t.subBills[0])
    if (sb) {
      sb._overpaid = Math.max(0, Math.round(((Number(sb._overpaid) || 0) - enteredSum.value) * 100) / 100)
    }
    showToast(`已手动原路退款 ${fmt(enteredSum.value)}`)
    openTableDetail(props.tid, { keepCashReturn: true, keepClearBoardReturn: true })
    return
  }
  const ok = await commitManualRefunds(orderId.value, picks, reason.value)
  if (ok) openTableDetail(props.tid, { keepCashReturn: true, keepClearBoardReturn: true })
  else await init()
}
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="goBack()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3" data-qa="manual-refund-modal">
      <view class="k63-op-head">
        <view class="k63-op-head-l">
          <view class="k63-op-back" data-qa="refund-back" @click="goBack()">‹</view>
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F3F4F8]">{{ tid }} · 手动原路退款</view>
            <view class="text-[10px] text-[#8E93A4] mt-0.5">组合结账请按原支付渠道分别填写金额，退清后可清台</view>
          </view>
        </view>
      </view>

      <!-- 顶部待退汇总 -->
      <view class="p-3.5 rounded-2xl card-crimson flex items-center justify-between text-xs font-mono-num">
        <view>
          <view class="text-[10px] text-[#8E93A4]">本桌待退总额</view>
          <view class="text-lg font-semibold text-[#F3F4F8] mt-0.5" data-qa="refund-need">{{ fmt(needRefund) }}</view>
        </view>
        <view class="text-right">
          <view class="text-[10px] text-[#8E93A4]">已填 {{ fmt(enteredSum) }}</view>
          <view class="text-xs mt-0.5" :class="leftToFill > 0 ? 'text-[#E06478]' : 'text-[#CFD6E6]'">{{ leftToFill > 0 ? '还差 ' + fmt(leftToFill) : '已填齐' }}</view>
        </view>
      </view>

      <view v-if="loading" class="py-8 text-center text-xs text-[#8E93A4]">正在加载本桌收款流水…</view>
      <view v-else-if="!rows.length" class="py-8 text-center text-xs text-[#8E93A4]">暂无可退收款流水</view>
      <view v-else class="space-y-2">
        <view v-for="r in rows" :key="r.id" class="p-3 rounded-2xl card-metal space-y-2" :data-qa="'refund-row-' + r.id">
          <view class="flex items-center justify-between text-xs">
            <text class="font-medium text-[#F3F4F8]">{{ r.label }}</text>
            <text class="text-[11px] text-[#8E93A4] font-mono-num">实收 {{ fmt(r.amount) }} · 可退 {{ fmt(r.refundable) }}</text>
          </view>
          <view class="flex items-center gap-2">
            <view class="k63-pay-cash-box flex-1">
              <text class="k63-pay-cash-pre font-mono-num">¥</text>
              <input
                type="digit"
                :value="inputs[r.id] || ''"
                placeholder="输入退回金额"
                placeholder-style="color:#5E667A"
                class="k63-pay-cash-in font-mono-num"
                :data-qa="'refund-in-' + r.id"
                @input="onRowInput(r.id, $event)"
              />
            </view>
            <view class="as-btn px-3 py-2 rounded-xl btn-dark text-[11px] shrink-0" :data-qa="'refund-fill-' + r.id" @click="fillMax(r)">退满</view>
          </view>
        </view>
      </view>

      <input
        :value="reason"
        :maxlength="50"
        placeholder="退款备注（选填）"
        placeholder-style="color:#6A6E80"
        class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]"
        @input="reason = ($event as any).detail.value"
      />

      <view
        class="as-btn w-full py-3 rounded-full text-xs text-center font-medium"
        :class="enteredSum > 0 && !live.busy ? 'btn-vapor' : 'btn-dark opacity-50'"
        data-qa="refund-confirm-btn"
        @click="submit()"
      >确认原路退款 {{ enteredSum > 0 ? fmt(enteredSum) : '' }}</view>
    </view>
  </view>
</template>
