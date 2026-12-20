<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.9.2 #6 退品原因与权限分流弹窗：
// - 默认选中第 1 条原因
// - 无退品权：提交退品审批（挂「审」）
// - 有退品权但无退款权：直接退品（已付金额留给吧台退款）
// - 有退品权 + 有退款权且含已付商品：展示预计退款金额与退回支付方式（组合付可分配），点击「同意并直接退款」一步完成退品+退款
import { computed, onMounted, ref } from 'vue'
import { state as coreState, fmt, showToast } from '../core'
import { live, loadOrderPaymentsForRefund } from '../live'
import { renderTableDetailSheet, confirmVoidOrRefund, confirmBatchVoidOrRefund, canVoidDirect, canRefundDirect } from '../logic/tables'

const props = defineProps<{ itemUid: string; isRefund: boolean; itemUids?: string[] }>()
const state = coreState as any

const isBatch = computed(() => Array.isArray(props.itemUids) && props.itemUids.length > 1)
const hasVoidPerm = computed(() => canVoidDirect())
const hasRefundPerm = computed(() => canRefundDirect())

const targetItems = computed<any[]>(() => {
  const t = state.tables.find((x: any) => x.id === state.activeTableId)
  const sb = t && (t.subBills[state.activeSubBillIdx] || t.subBills[0])
  if (!sb || !Array.isArray(sb.items)) return []
  if (Array.isArray(props.itemUids) && props.itemUids.length) {
    const s = new Set(props.itemUids)
    return sb.items.filter((i: any) => s.has(i.uid) && !i._wine && !i.voided)
  }
  const hit = sb.items.find((i: any) => i.uid === props.itemUid && !i._wine && !i.voided)
  return hit ? [hit] : []
})

// 需要退款的非团购已付商品总额（团购套餐在后端自动冲券，不走现金/微信退款）
const paidCashItems = computed<any[]>(() =>
  targetItems.value.filter((i: any) => i.paidOnline && !i.gifted && !i.isGroupPkg)
)
const paidRefundYuan = computed<number>(() => {
  let sum = 0
  paidCashItems.value.forEach((i: any) => { sum += (Number(i.price) || 0) * (Number(i.qty) || 1) })
  return Math.round(sum * 100) / 100
})
const showDirectRefundBox = computed<boolean>(() => hasVoidPerm.value && hasRefundPerm.value && paidRefundYuan.value > 0)

const reasons = computed(() => (props.isRefund || paidRefundYuan.value > 0 ? ['酒水售罄', '客人点错', '口感不合', '出酒过慢'] : ['点错了', '客人换酒', '出酒过慢', '口感不合']))
// 0.9.2 #6 系统默认选中第 1 条原因
const customReason = ref<string>(reasons.value[0] || '点错了')

interface PayChannelRow { id: number; method: number; label: string; refundable: number }
const payRows = ref<PayChannelRow[]>([])
const splitInputs = ref<Record<number, string>>({})
const userEditedSplits = ref<boolean>(false)
const loadingPays = ref<boolean>(false)

onMounted(async () => {
  if (!showDirectRefundBox.value) return
  const t = state.tables.find((x: any) => x.id === state.activeTableId)
  const sb = t && (t.subBills[state.activeSubBillIdx] || t.subBills[0])
  if (!live.on) {
    const pm = paidCashItems.value[0] && paidCashItems.value[0]._payMethod
    const label = pm === 'cash' ? '现金' : pm === 'ali' ? '支付宝' : pm === 'card' ? '会员卡' : '微信支付'
    payRows.value = [{ id: 1, method: pm === 'cash' ? 3 : pm === 'ali' ? 2 : pm === 'card' ? 5 : 1, label, refundable: paidRefundYuan.value }]
    splitInputs.value = { 1: String(paidRefundYuan.value) }
    return
  }
  const oid = Number((sb && sb._orderId) || 0)
  if (!oid) return
  loadingPays.value = true
  try {
    const data = await loadOrderPaymentsForRefund(oid)
    payRows.value = (data.payments || []).map((p: any) => ({ id: p.id, method: p.method, label: p.label, refundable: p.refundable }))
    // 按退品总额自动预填各渠道退款金额（优先匹配原支付渠道）
    let remain = paidRefundYuan.value
    const init: Record<number, string> = {}
    const pref = String((paidCashItems.value[0] && paidCashItems.value[0]._payMethod) || '').toLowerCase()
    const prefCode = pref === 'wx' ? 1 : pref === 'ali' ? 2 : pref === 'cash' ? 3 : pref === 'card' ? 5 : 0
    const sorted = [...payRows.value].sort((a, b) => {
      const ma = prefCode && a.method === prefCode ? 1 : 0
      const mb = prefCode && b.method === prefCode ? 1 : 0
      return mb - ma || b.id - a.id
    })
    for (const r of sorted) {
      if (remain <= 0.001) break
      const take = Math.round(Math.min(remain, r.refundable) * 100) / 100
      if (take > 0) {
        init[r.id] = String(take)
        remain = Math.round((remain - take) * 100) / 100
      }
    }
    splitInputs.value = init
  } catch (e) {} finally {
    loadingPays.value = false
  }
})

const splitSumYuan = computed<number>(() => {
  let s = 0
  payRows.value.forEach((r) => {
    const n = Number(splitInputs.value[r.id])
    if (Number.isFinite(n) && n > 0) s += n
  })
  return Math.round(s * 100) / 100
})

const singleChannelSummary = computed<string>(() => {
  if (!payRows.value.length) return '按原支付方式原路退回'
  const picked = payRows.value
    .map((r) => ({ label: r.label, v: Number(splitInputs.value[r.id]) || 0 }))
    .filter((x) => x.v > 0)
  if (!picked.length) return payRows.value[0].label
  return picked.map((x) => `${x.label} ${fmt(x.v)}`).join(' + ')
})

function onSplitInput(id: number, e: any) {
  userEditedSplits.value = true
  splitInputs.value = { ...splitInputs.value, [id]: String((e && e.detail && e.detail.value) || '') }
}

function pickReason(r: string) {
  customReason.value = r
}

const modalTitle = computed(() => {
  const n = targetItems.value.length || (props.itemUids ? props.itemUids.length : 1)
  if (!hasVoidPerm.value) return isBatch.value ? `提交批量退品审批（共 ${n} 项）` : '提交退品审批'
  if (showDirectRefundBox.value) return isBatch.value ? `确认退品并退款（共 ${n} 项）` : '确认退品并直接退款'
  return isBatch.value ? `确认直接退品（共 ${n} 项）` : '确认直接退品'
})

const showMultiChannelSplits = computed<boolean>(() => !isBatch.value && payRows.value.length > 1)

const submitBtnText = computed(() => {
  if (loadingPays.value) return '读取收款渠道…'
  if (!hasVoidPerm.value) return '确认提交审批'
  if (showDirectRefundBox.value) {
    const amt = showMultiChannelSplits.value && splitSumYuan.value > 0 ? splitSumYuan.value : paidRefundYuan.value
    return `同意并退款 ${fmt(amt)}`
  }
  return '确认直接退品'
})

// 0.9.5 #15 有直接退款权限时，同意退款前必须二次弹窗确认
const confirm2Open = ref<boolean>(false)
const pendingPayload = ref<{ reason: string; opts: any } | null>(null)
const confirmRefundAmt = computed<number>(() => (showMultiChannelSplits.value && splitSumYuan.value > 0 ? splitSumYuan.value : paidRefundYuan.value))

function executeSubmit(r: string, opts: any) {
  if (isBatch.value && props.itemUids) {
    confirmBatchVoidOrRefund(props.itemUids, r, opts)
    return
  }
  confirmVoidOrRefund(props.itemUid, r, props.isRefund, opts)
}

function submit() {
  if (loadingPays.value) return
  const r = customReason.value.trim()
  if (!r) return showToast('请先输入或选择退品原因', true)
  let opts: any = undefined
  if (showDirectRefundBox.value) {
    // P0-1/P0-2/P1-3：默认一律不传分渠道金额，交由后端按折后/低消实付精准算退并原路原序退回；
    // 仅单品 + 多渠道且店员显式手动修改了分渠道金额时才传自定义 splits（后端同样强校验本单与封顶）
    let customSplits: { paymentId: number; amount: number }[] | undefined = undefined
    if (showMultiChannelSplits.value && userEditedSplits.value) {
      const splits: { paymentId: number; amount: number }[] = []
      for (const row of payRows.value) {
        const n = Number(splitInputs.value[row.id])
        if (Number.isFinite(n) && n > 0) {
          if (n > row.refundable + 0.001) {
            return showToast(`${row.label} 最多可退 ${fmt(row.refundable)}`, true)
          }
          splits.push({ paymentId: row.id, amount: Math.round(n * 100) })
        }
      }
      if (splits.length === 0) {
        return showToast('请至少填写一个渠道的退款金额', true)
      }
      if (splitSumYuan.value > paidRefundYuan.value + 0.001) {
        return showToast(`填写退款合计 ${fmt(splitSumYuan.value)} 超过退品金额 ${fmt(paidRefundYuan.value)}`, true)
      }
      customSplits = splits
    }
    opts = { autoRefund: true, refundSplits: customSplits }
    // 0.9.5 #15 二次确认弹窗，防手滑直接原路退款
    pendingPayload.value = { reason: r, opts }
    confirm2Open.value = true
    return
  }
  executeSubmit(r, opts)
}

function confirm2Proceed() {
  const p = pendingPayload.value
  confirm2Open.value = false
  pendingPayload.value = null
  if (!p) return
  executeSubmit(p.reason, p.opts)
}
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex items-center justify-center p-5">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="renderTableDetailSheet()"></view>
    <view class="relative z-10 w-full max-w-[330px] rounded-[24px] bg-[#13131A] border border-white/[0.12] p-5 space-y-3.5 fade-in" data-qa="void-prompt">
      <view class="flex items-center justify-between">
        <text class="text-sm font-semibold text-[#F3F4F8]">{{ modalTitle }}</text>
        <view class="k63-op-close" @click="renderTableDetailSheet()">✕</view>
      </view>

      <!-- 按权限差异化提示：无权提审 / 有退品权无退款权 / 有退品+退款权直接退并退款 -->
      <view v-if="!hasVoidPerm" class="k63-void-tip">
        提交后商品将标「审」并需管理员审核同意；涉及已付款项将待审核通过后再处理退款。
      </view>
      <view v-else-if="showDirectRefundBox" class="p-3 rounded-2xl card-crimson space-y-2" data-qa="void-direct-refund-box">
        <view class="flex items-center justify-between text-xs font-mono-num">
          <text class="text-[#F3F4F8]">预计退还金额</text>
          <text class="text-base font-semibold text-[#E06478]">{{ fmt(paidRefundYuan) }}</text>
        </view>
        <view class="flex items-center justify-between text-[11px]">
          <text class="text-[#8E93A4]">退回支付方式</text>
          <text class="text-[#CFD6E6] font-mono-num">{{ loadingPays ? '读取收款渠道…' : singleChannelSummary }}</text>
        </view>
        <!-- 单品多渠道组合支付时支持微调各渠道退款金额（批量或单渠道由后端按折后实付精准原路退） -->
        <view v-if="showMultiChannelSplits" class="pt-2 border-t border-white/[0.08] space-y-1.5">
          <view v-for="row in payRows" :key="row.id" class="flex items-center justify-between gap-2 text-[11px]">
            <text class="text-[#CFD6E6] shrink-0">{{ row.label }}（可退 {{ fmt(row.refundable) }}）</text>
            <input
              type="digit"
              :value="splitInputs[row.id] || ''"
              placeholder="0"
              placeholder-style="color:#5E667A"
              class="w-24 px-2 py-1 rounded-lg bg-[#08080C] border border-white/[0.12] font-mono-num text-xs text-right text-[#F3F4F8]"
              @input="onSplitInput(row.id, $event)"
            />
          </view>
        </view>
        <view class="text-[10px] text-[#8E93A4]">您具备退品与退款权限，点击下方同意将直接退品并原路退款（实退以折后实付结算为准）。</view>
      </view>
      <view v-else-if="hasVoidPerm && paidRefundYuan > 0" class="k63-void-tip">
        您具备退品权限（免审批），确认后立即退品；因当前账号未开启退款权，已付 {{ fmt(paidRefundYuan) }} 将留待吧台/店主退款。
      </view>
      <view v-else class="k63-void-tip">
        您具备直接退品权限，确认后立即退品生效（标「退」），无需二次审核。
      </view>

      <!-- 可自行输入原因（默认已选中第 1 条） -->
      <input
        :value="customReason"
        :maxlength="50"
        placeholder="可自行输入退品原因，或点下方选择"
        placeholder-style="color:#6A6E80"
        class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.12] text-xs text-[#F3F4F8]"
        data-qa="void-reason-input"
        @input="customReason = ($event as any).detail.value"
      />

      <!-- 下方快捷原因选择 -->
      <view class="grid grid-cols-2 gap-2">
        <view
          v-for="r in reasons"
          :key="r"
          class="as-btn py-2 px-3 rounded-xl text-xs text-center"
          :class="customReason === r ? 'btn-silver' : 'btn-dark'"
          :data-qa="'void-reason-' + r"
          @click="pickReason(r)"
        >{{ r }}</view>
      </view>

      <view class="grid grid-cols-2 gap-2 pt-1">
        <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center" @click="renderTableDetailSheet()">取消</view>
        <view
          class="as-btn py-2.5 rounded-full text-xs text-center font-medium"
          :class="customReason.trim() && !loadingPays ? 'btn-vapor' : 'btn-dark opacity-50'"
          data-qa="void-submit-btn"
          @click="submit()"
        >{{ submitBtnText }}</view>
      </view>
    </view>

    <!-- 0.9.5 #15 退品并原路退款二次确认弹窗 -->
    <view v-if="confirm2Open" class="absolute inset-0 z-20 flex items-center justify-center p-5">
      <view class="absolute inset-0 bg-black/80" @click="confirm2Open = false"></view>
      <view class="relative z-10 w-full max-w-[310px] rounded-[24px] bg-[#13131A] border border-white/[0.14] p-5 space-y-3" data-qa="void-refund-confirm2-modal">
        <view class="text-sm font-semibold text-[#F4F6FA]">再次确认退品并退款</view>
        <view class="p-3 rounded-xl bg-white/[0.04] border border-white/[0.08] space-y-1.5 text-xs">
          <view v-for="it in targetItems" :key="it.uid" class="flex items-center justify-between gap-2">
            <text class="text-[#F4F6FA] truncate">{{ it.name }} ×{{ it.qty || 1 }}</text>
            <text class="font-mono-num text-[#CFD6E6] shrink-0">{{ fmt((Number(it.price) || 0) * (Number(it.qty) || 1)) }}</text>
          </view>
          <view class="pt-1.5 border-t border-white/[0.06] flex items-center justify-between font-mono-num">
            <text class="text-[#8E93A4]">预计退款</text>
            <text class="text-sm font-semibold text-[#E06478]">{{ fmt(confirmRefundAmt) }}</text>
          </view>
          <view class="text-[10px] text-[#7D8498]">按原价估算，实际退款金额以后端按折后实付结算为准</view>
          <view class="flex items-center justify-between text-[11px]">
            <text class="text-[#8E93A4]">退回方式</text>
            <text class="text-[#CFD6E6] font-mono-num">{{ singleChannelSummary }}</text>
          </view>
          <view class="text-[10.5px] text-[#8E93A4]">原因：{{ customReason }}</view>
        </view>
        <view class="text-[11px] text-[#9DA4B8]">点击「确认退款」后将立即退品并原路退回资金，不可撤销。</view>
        <view class="grid grid-cols-2 gap-2 pt-1">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center" @click="confirm2Open = false">再想想</view>
          <view class="as-btn py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" data-qa="void-refund-confirm2-ok" @click="confirm2Proceed()">确认退款</view>
        </view>
      </view>
    </view>
  </view>
</template>
