<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
// 1.0.2 #6 订单详情弹层升级：
// - 放大桌台号字号，清晰展示营销、下单人、支付方式与下单/结清时间
// - 新增「复台」按钮（附确认弹窗，调用既有 /bar/order/reopen-table）
// - 「原位全退冲回」增加两层差异化确认弹窗（第 1 层列明各支付方式精确可退金额与渠道属性 + 存酒提醒；第 2 层高危终极确认），按退款权限显隐
import { computed, ref, watch } from 'vue'
import { me } from '@/utils/session'
import { state as coreState, fmt, openOverlay, closeOverlay } from '../core'
import { itemUnitQty } from '../fmt'
import { live, fetchPayMethods, loadOrderDetailExtra, reopenClosedOrderFromDetail } from '../live'
import { changeOrderChannel, reverseOrderInPlace } from '../logic/orders'

const props = defineProps<{ oid: string; prevOverlay?: { name: string; props?: any } | null }>()
const state = coreState as any
const hideGiftAmt = computed(() => !!(live.on && !me.perms.owner && me.perms.extPerms && me.perms.extPerms.hideGiftAmount))
const hideOrderAmt = computed(() => !!(live.on && !me.perms.owner && me.perms.extPerms && me.perms.extPerms.hideOrderAmount))
const hideTopupAmt = computed(() => !!(live.on && !me.perms.owner && me.perms.extPerms && me.perms.extPerms.hideTopupAmount))

function goBackPrev() {
  if (props.prevOverlay && props.prevOverlay.name) {
    openOverlay(props.prevOverlay.name, props.prevOverlay.props || {})
    return
  }
  closeOverlay()
}

const o = computed<any>(() => (state.orders || []).find((x: any) => x.id === props.oid))
const canSwitchChannel = computed(() =>
  !!o.value && !o.value.reversed && !(o.value._refunded > 0)
  && o.value.tag !== '签单' && o.value.tag !== '签单已作废' && o.value.tag !== '没收定金'
  // 1.0.4 #2 (1B) + 1.3.0 Slice 3 (Helium P1-8 / Carbon P1-3)：允许纯现金单与自定义线下单原位修正，微信/支付宝/团购/会员卡/混合支付不可直接改
  && (o.value.channel === 'cash' || o.value.channel === 'custom')
  && (!live.on || !!me.owner || !!((me.perms as any) && (me.perms as any).canRefund)),
)
const canRefundAll = computed(() =>
  (!live.on || !!me.owner || !!((me.perms as any) && (me.perms as any).canRefund))
  && (!live.on || totalRefundableYuan.value > 0 || hasCreditVoidLine.value || hasVoucherReleaseLine.value),
)
const channels = ref<{ k: string; l: string; id?: number }[]>([
  { k: 'wx', l: '微信支付' },
  { k: 'ali', l: '支付宝' },
  { k: 'cash', l: '现金' },
])
async function loadSwitchChannels() {
  if (!live.on) return
  const pms = await fetchPayMethods('pos_order')
  if (Array.isArray(pms)) {
    const avail = pms.filter((x) => x.legacyMethod !== 4 && x.legacyMethod !== 5)
    channels.value = avail.map((pm) => ({
      k: pm.legacyMethod === 1 ? 'wx' : pm.legacyMethod === 2 ? 'ali' : pm.legacyMethod === 3 ? 'cash' : 'custom',
      l: pm.name,
      id: pm.id,
    }))
  }
}

const tab = ref(0)
const refundStep = ref<0 | 1 | 2>(0)
const reopenAsk = ref(false)
const submitting = ref(false)

watch(() => props.oid, (v) => {
  tab.value = 0
  refundStep.value = 0
  reopenAsk.value = false
  if (live.on && v) {
    loadOrderDetailExtra(v)
    loadSwitchChannels()
  }
}, { immediate: true })

const extra = computed<any>(() => {
  const e = state.orderExtra
  return e && e.oid === props.oid ? e : { loading: live.on, topups: [], gifts: [], staff: '' }
})
const topups = computed<any[]>(() => extra.value.topups || [])
const gifts = computed<any[]>(() => {
  const raw: any[] = extra.value.gifts || []
  const out: any[] = []
  const couponMap: Record<string, any> = {}
  for (const g of raw) {
    if (!g) continue
    if (g.memberCoupon) {
      const childSig = comboChildSummary(g.setChildren)
      const key = `${g.batchId || 0}|${g.name || ''}|${g.unitName || ''}|${g.skuName || ''}|${g.recipeText || ''}|${childSig}|${g.voided ? 1 : 0}`
      const code = String(g.memberCouponCode || '').trim()
      if (couponMap[key]) {
        couponMap[key].qty = (Number(couponMap[key].qty) || 0) + (Number(g.qty) || 1)
        if (code) {
          if (!couponMap[key]._couponCodes.includes(code)) couponMap[key]._couponCodes.push(code)
        } else {
          couponMap[key]._couponFallbackCount += 1
        }
        couponMap[key]._couponCount = couponMap[key]._couponCodes.length + couponMap[key]._couponFallbackCount
        if (couponMap[key].amount != null && g.amount != null) {
          couponMap[key].amount = Math.round((Number(couponMap[key].amount) + Number(g.amount)) * 100) / 100
        }
        continue
      }
      const merged = {
        ...g,
        qty: Number(g.qty) || 1,
        _couponCodes: code ? [code] : [],
        _couponFallbackCount: code ? 0 : 1,
        _couponCount: 1,
      }
      couponMap[key] = merged
      out.push(merged)
      continue
    }
    out.push(g)
  }
  return out
})
const marketingName = computed<string>(() => {
  if (o.value && o.value.marketing) return o.value.marketing
  if (extra.value && extra.value.staff) return extra.value.staff
  return '自来客'
})
const isOrdMasked = computed<boolean>(() =>
  hideOrderAmt.value || !!(o.value && o.value.amountMasked) || !!(extra.value && extra.value.amountMasked),
)
const isTopupMasked = computed<boolean>(() =>
  hideTopupAmt.value || !!(extra.value && extra.value.topupMasked),
)
const voucherReleaseYuan = computed<number>(() => {
  if (!o.value || o.value.reversed) return 0
  return Math.max(0, Number(o.value.voucherOff) || 0)
})
const hasVoucherReleaseLine = computed<boolean>(() => voucherReleaseYuan.value > 0)
const breakdownRows = computed<any[]>(() => {
  if (!o.value) return []
  const rows: any[] = []
  if (Array.isArray(o.value.methodBreakdown) && o.value.methodBreakdown.length) {
    o.value.methodBreakdown.forEach((b: any) => {
      if ((Number(b.refundableAmount) || 0) > 0 || (Number(b.refundableYuan) || 0) > 0) {
        rows.push(b)
      }
    })
  } else if (!live.on && Number(o.value.total) > 0) {
    rows.push({
      method: 0,
      label: o.value.pay || '原支付方式',
      refundableAmount: Math.round((Number(o.value.total) || 0) * 100),
      refundableYuan: o.value.total || 0,
      online: false,
      groupon: o.value.channel === 'group',
      credit: o.value.channel === 'credit',
      voucher: false,
    })
  }
  if (voucherReleaseYuan.value > 0) {
    rows.push({
      method: 91,
      label: '门店代金券（退回会员券包 · 不涉实收）',
      refundableAmount: 0,
      refundableYuan: voucherReleaseYuan.value,
      online: false,
      groupon: false,
      credit: false,
      voucher: true,
    })
  }
  return rows
})
const totalRefundableYuan = computed<number>(() => {
  if (!o.value) return 0
  if (Array.isArray(o.value.methodBreakdown) && o.value.methodBreakdown.length) {
    const sumFen = o.value.methodBreakdown.reduce(
      (s: number, b: any) => s + (b.credit || b.voucher ? 0 : Math.max(0, Number(b.refundableAmount) || 0)),
      0,
    )
    return Math.round(sumFen) / 100
  }
  return (o.value.tag === '签单' || o.value.channel === 'voucher') ? 0 : (Number(o.value.total) || 0)
})
const hasCreditVoidLine = computed<boolean>(() =>
  breakdownRows.value.some((b: any) => !!b.credit && Number(b.refundableYuan) > 0),
)

// 1.5.0 #1：订单结构化支付方式详情（优先取最新 /get 详情，兜底取 closed-list 列表；严守 hideOrderAmount 脱敏）
const payDetailLines = computed<any[]>(() => {
  if (isOrdMasked.value) return []
  if (extra.value && Array.isArray(extra.value.payDetails) && extra.value.payDetails.length) {
    return extra.value.payDetails
  }
  if (o.value && Array.isArray(o.value.payDetails) && o.value.payDetails.length) {
    return o.value.payDetails
  }
  return []
})

function fmtFen(fen: number | null | undefined): string {
  return fmt((Number(fen) || 0) / 100)
}

function channelModeHint(b: any): string {
  if (b.voucher) return '释放已核销门店代金券并退回会员卡券包 · 不涉渠道实收'
  if (b.credit) return '作废挂账应收 · 不扣今日实收'
  if (b.groupon) return '系统退券 · 请同步去美团/抖音后台退券'
  if (b.method === 5) return '原比例退回客人会员卡余额'
  if (b.method === 3) return '扣当班现金账 · 请从钱箱人工退现金'
  if (b.online) return '走支付通道自动原路退回客人账户'
  return '原渠道退回（线下记账款请人工核对退还）'
}

// 0.9.6 #17 历史订单已核销团购券码汇总（从 extra.batches 里的团购明细提取）
const verifiedCouponCodes = computed<string[]>(() => {
  const out: string[] = []
  ;((extra.value && extra.value.batches) || []).forEach((b: any) => {
    ;(b.items || []).forEach((it: any) => {
      if (Array.isArray(it.couponCodes)) {
        it.couponCodes.forEach((c: string) => {
          const clean = String(c || '').trim()
          if (clean && !out.includes(clean)) out.push(clean)
        })
      }
    })
  })
  return out
})

function comboChildSummary(list: any): string {
  if (!Array.isArray(list) || !list.length) return ''
  return list
    .filter((c: any) => c && c.name)
    .map((c: any) => {
      const sk = c.specText && c.specText !== '份' ? `(${c.specText})` : ''
      return `${c.name}${sk}×${c.qty || 1}`
    })
    .join(' · ')
}
const orderNo5Text = computed<string>(() => {
  if (!o.value) return ''
  return String(o.value.orderNo5 || o.value.orderNo || o.value._orderId || o.value.id || '').replace(/\D/g, '').slice(-5).padStart(5, '0')
})
const consumeChildLists = computed<Record<string, string[]>>(() => {
  const map: Record<string, string[]> = {}
  ;((extra.value && extra.value.batches) || []).forEach((b: any) => {
    ;(b.items || []).forEach((it: any) => {
      if (it && !it.gifted && !it.voided && Array.isArray(it.setChildren) && it.setChildren.length) {
        const txt = comboChildSummary(it.setChildren)
        if (txt) {
          if (!map[it.name]) map[it.name] = []
          map[it.name].push(txt)
        }
      }
    })
  })
  return map
})
function consumeLineComboText(l: any, lineIdx: number): string {
  if (!l) return ''
  if (Array.isArray(l.setChildren) && l.setChildren.length) return comboChildSummary(l.setChildren)
  const arr = consumeChildLists.value[l.name]
  if (!arr || !arr.length) return ''
  // 按同类同名行出现顺序精准配对，防两份同名不同换品的可选套餐串显
  let occ = 0
  const lines = (o.value && Array.isArray(o.value.lines)) ? o.value.lines : []
  for (let i = 0; i < lineIdx && i < lines.length; i++) {
    if (lines[i] && lines[i].name === l.name) occ++
  }
  return arr[occ] || arr[0] || ''
}

const segCls = (k: number) => (k === 0 ? (tab.value === 0 ? 'k63-td-seg-red-on' : 'k63-td-seg-red') : k === 1 ? (tab.value === 1 ? 'k63-td-seg-gold-on' : 'k63-td-seg-gold') : (tab.value === 2 ? 'k63-td-seg-glow-on' : 'k63-td-seg-glow'))

async function confirmReopenNow() {
  if (submitting.value || !o.value) return
  submitting.value = true
  try {
    const ok = await reopenClosedOrderFromDetail(o.value.id)
    if (ok) reopenAsk.value = false
  } finally {
    submitting.value = false
  }
}

async function confirmRefundAllFinal() {
  if (submitting.value || !o.value) return
  submitting.value = true
  try {
    await reverseOrderInPlace(o.value.id)
    refundStep.value = 0
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <view v-if="o" class="absolute inset-0 pointer-events-auto flex flex-col justify-end" data-qa="order-detail-modal">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @touchmove.stop.prevent @click="goBackPrev()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3.5 k63-td-tall k64-safe-b flex flex-col overflow-hidden">
      <!-- 顶部：1.1.2 #6 返回按钮放左上角，返回前一状态页面 -->
      <view class="flex items-start gap-2.5 shrink-0">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-sm flex items-center justify-center shrink-0 mt-0.5" data-qa="od-back-btn" @click="goBackPrev()">‹</view>
        <view class="min-w-0 flex-1 space-y-1.5">
          <view class="flex items-baseline gap-2.5 flex-wrap">
            <text class="font-display text-[24px] font-bold text-[#F4F6FA] leading-none">{{ o.table }}</text>
            <text class="text-xs font-medium text-[#CFD6E6]">订单详情</text>
            <text v-if="orderNo5Text" class="text-[10.5px] font-mono-num text-[#9DA4B8]">单号 {{ orderNo5Text }}</text>
            <text v-if="o.reversed" class="od-pill-red">已冲回</text>
            <text v-else-if="o.tag" class="od-pill-silver">{{ o.tag }}</text>
          </view>
          <view class="flex flex-wrap items-center gap-1.5 text-[11px]">
            <text class="od-meta-pill">营销：{{ marketingName }}</text>
            <text class="od-meta-pill">支付：{{ o.pay }}</text>
            <text class="od-meta-pill">下单：{{ o.staff || '—' }}</text>
          </view>
          <view class="text-[10px] text-[#7D8498] font-mono-num">
            下单 {{ o.openedTime || o.time }} · 结清 {{ o.time }}
          </view>
        </view>
      </view>

      <view class="k63-td-seg shrink-0" style="margin-top:0;">
        <view class="k63-td-seg-i" :class="segCls(0)" data-qa="od-tab-consume" @click="tab = 0">
          <view class="k63-td-wire k63-td-wire-red"></view>
          <view class="k63-td-seg-krow"><view class="k63-td-sdot k63-td-sdot-r"></view><text>消费</text></view>
          <text class="k63-td-seg-v font-mono-num">{{ isOrdMasked ? '--' : fmt(o.total) }}</text>
        </view>
        <view class="k63-td-seg-i" :class="segCls(1)" data-qa="od-tab-topup" @click="tab = 1">
          <view class="k63-td-wire k63-td-wire-gold"></view>
          <view class="k63-td-seg-krow"><view class="k63-td-sdot k63-td-sdot-g"></view><text>充值</text></view>
          <text class="k63-td-seg-v font-mono-num">{{ extra.loading ? '…' : topups.length + ' 笔' }}</text>
        </view>
        <view class="k63-td-seg-i" :class="segCls(2)" data-qa="od-tab-gift" @click="tab = 2">
          <view class="k63-td-wire k63-td-wire-glow"></view>
          <view class="k63-td-seg-krow"><view class="k63-td-sdot k63-td-sdot-p"></view><text>赠送</text></view>
          <text class="k63-td-seg-v font-mono-num">{{ extra.loading ? '…' : gifts.length + ' 项' }}</text>
        </view>
      </view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 no-scrollbar" style="height:0;min-height:0;">
        <view class="space-y-3.5 pb-2">
          <!-- 充值：本单（或这一桌当次）的会员充值，撤销了的灰杠 -->
          <view v-if="tab === 1" class="p-3.5 rounded-2xl card-metal space-y-2 text-xs" data-qa="od-topup-list">
            <view v-if="extra.loading" class="py-4 text-center text-[#6A6E80]">正在取…</view>
            <view v-else-if="!topups.length" class="py-4 text-center text-[#6A6E80]">本单暂无充值记录</view>
            <view v-for="(t, i) in topups" :key="'tp' + i" class="flex justify-between gap-2" :class="t.undone ? 'opacity-50' : ''">
              <view class="min-w-0">
                <view class="truncate" :class="t.undone ? 'line-through' : ''">{{ t.who }}</view>
                <view class="text-[10px] text-[#7D8498] font-mono-num">{{ [t.pay, t.staff, t.time].filter(Boolean).join(' · ') }}{{ t.gift ? (isTopupMasked ? ' · 送 --' : ' · 送 ' + fmt(t.gift)) : '' }}{{ t.undone ? ' · 已撤销' : '' }}</view>
              </view>
              <text class="font-mono-num shrink-0" :class="t.undone ? 'line-through' : ''">{{ isTopupMasked ? '--' : fmt(t.amount) }}</text>
            </view>
          </view>

          <!-- 赠送：本单送的酒（含开台例送、券核销赠饮），退掉的灰杠 -->
          <view v-else-if="tab === 2" class="p-3.5 rounded-2xl card-metal space-y-2 text-xs" data-qa="od-gift-list">
            <view v-if="extra.loading" class="py-4 text-center text-[#6A6E80]">正在取…</view>
            <view v-else-if="!gifts.length" class="py-4 text-center text-[#6A6E80]">本单暂无赠送</view>
            <view v-for="(g, i) in gifts" :key="'gf' + i" :class="g.voided ? 'opacity-50' : ''">
              <view class="flex justify-between gap-2">
                <view class="min-w-0 flex items-center gap-1.5">
                  <text class="truncate" :class="g.voided ? 'line-through' : ''">{{ g.name }} {{ itemUnitQty(g) }}</text>
                  <text class="k63-td-mini-tag shrink-0" :style="g.memberCoupon && !g.voided ? 'color:#D7C2FF;border-color:rgba(215,194,255,0.36);background:rgba(215,194,255,0.12);' : ''">{{ g.voided ? (g._couponCount > 1 ? '退×' + g._couponCount : '退') : g.openGift ? '例送' : g.memberCoupon ? (g._couponCount > 1 ? '券×' + g._couponCount : '券') : '赠' }}</text>
                </view>
                <text class="font-mono-num shrink-0 text-[#8E93A4]" :class="g.voided ? 'line-through' : ''">{{ (hideGiftAmt || extra.giftMasked) ? '原价 --' : (g.amount == null ? '' : '原价 ' + fmt(g.amount)) }}</text>
              </view>
              <view v-if="g.recipeText" class="text-[10.5px] text-[#8E95A8]" style="white-space:normal;word-break:break-all;">做法：{{ g.recipeText }}</view>
              <view v-if="comboChildSummary(g.setChildren)" class="text-[10.5px] text-[#9DA4B8] mt-0.5" style="white-space:normal;word-break:break-all;">含：{{ comboChildSummary(g.setChildren) }}</view>
            </view>
          </view>

          <!-- 消费明细 -->
          <template v-if="tab === 0">
            <view class="p-3.5 rounded-2xl card-metal space-y-2 text-xs">
              <view v-for="(l, i) in o.lines" :key="i">
                <view class="flex justify-between gap-2"><text class="truncate">{{ l.name }} {{ itemUnitQty(l) }}</text><text class="font-mono-num shrink-0">{{ isOrdMasked ? '--' : fmt(l.price * l.qty) }}</text></view>
                <view v-if="l.recipeText" class="text-[10.5px] text-[#8E95A8]" style="white-space:normal;word-break:break-all;">做法：{{ l.recipeText }}</view>
                <view v-if="consumeLineComboText(l, i)" class="text-[10.5px] text-[#9DA4B8] mt-0.5" style="white-space:normal;word-break:break-all;">含：{{ consumeLineComboText(l, i) }}</view>
              </view>
              <view v-if="verifiedCouponCodes.length" class="flex justify-between gap-2 text-[#CFD6E6]" data-qa="od-groupon-codes">
                <text class="shrink-0">团购已核券码</text>
                <text class="font-mono-num truncate">{{ verifiedCouponCodes.join(' / ') }}</text>
              </view>
              <view v-if="!isOrdMasked && o._gap > 0" class="flex justify-between text-[#CFD6E6]"><text>优惠 / 抹零</text><text class="font-mono-num">−{{ fmt(o._gap) }}</text></view>
              <view v-if="!isOrdMasked && o._gap < 0" class="flex justify-between text-[#CFD6E6]"><text>低消补差</text><text class="font-mono-num">+{{ fmt(-o._gap) }}</text></view>
              <view v-if="!isOrdMasked && live.on && o._refunded > 0" class="flex justify-between text-[#E06478]"><text>已原路退回</text><text class="font-mono-num">−{{ fmt(o._refunded) }}</text></view>
              <view class="pt-2 border-t border-white/[0.06] flex justify-between font-semibold"><text>实结金额</text><text class="font-mono-num">{{ isOrdMasked ? '--' : fmt(o.total) }}</text></view>
            </view>

            <!-- 1.5.0 #1：支付方式详情块（逐渠道净已付 + 会员本赠拆分 + 门店代金券实抵与券码；代金券严守不计实收） -->
            <view v-if="payDetailLines.length" class="p-3.5 rounded-2xl card-metal space-y-2 text-xs" data-qa="od-pay-details">
              <view class="text-[11px] text-[#8E95A8] font-medium">支付方式详情</view>
              <view v-for="(pd, idx) in payDetailLines" :key="'od-pd-' + idx" class="py-1 border-b border-white/[0.05] last:border-0 space-y-1">
                <view class="flex items-center justify-between gap-2">
                  <view class="flex items-center gap-1.5 min-w-0">
                    <text class="text-[#F4F6FA] font-medium truncate">{{ pd.label }}</text>
                    <text v-if="pd.voucher" class="od-pill-silver shrink-0">优惠抵扣 · 不计实收</text>
                    <text v-else-if="pd.credit" class="od-pill-red shrink-0">挂账</text>
                  </view>
                  <text class="font-mono-num font-semibold shrink-0" :class="pd.voucher ? 'text-[#CFD6E6]' : 'text-[#F4F6FA]'">
                    {{ (pd.voucher ? '−' : '') + fmtFen(pd.amount) }}
                  </text>
                </view>
                <view v-if="pd.memberCard" class="text-[10.5px] text-[#9DA4B8] font-mono-num">
                  本金 {{ fmtFen(pd.memberPrincipal) }} · 赠金 {{ fmtFen(pd.memberGift) }}
                </view>
                <view v-if="pd.voucher && pd.voucherNames" class="text-[10px] text-[#8E95A8]">券名：{{ pd.voucherNames }}</view>
                <view v-if="pd.codes && pd.codes.length" class="text-[10px] text-[#9DA4B8] font-mono-num" style="white-space:normal;word-break:break-all;">
                  券码：{{ pd.codes.join(' / ') }}
                </view>
                <view v-if="!pd.voucher && !pd.credit && (pd.refundedAmount || 0) > 0" class="text-[10px] text-[#E06478] font-mono-num">
                  原付 {{ fmtFen(pd.paidAmount) }} · 已退 {{ fmtFen(pd.refundedAmount) }}
                </view>
              </view>
            </view>

            <view v-if="canSwitchChannel" class="space-y-1.5">
              <view class="text-[10px] text-[#8E93A4]">纯现金 / 自定义线下单原位修正（微信 / 支付宝 / 团购 / 会员卡不可直接修改，需走复台或全退）</view>
              <view v-if="!channels.length" class="text-[10.5px] text-[#6A6E80] py-1">暂无可用目标支付方式</view>
              <view v-else class="flex flex-wrap gap-2 text-xs">
                <view v-for="ch in channels" :key="(ch.id || ch.k) + '-' + ch.l" class="as-btn px-3.5 py-2 rounded-full text-center" style="min-width:74px;flex:1 0 28%;" :class="(o.realPayLabel || o.pay) === ch.l ? 'btn-silver' : 'btn-dark'" @click="changeOrderChannel(o.id, ch.k, ch.l, ch.id)">{{ ch.l }}</view>
              </view>
            </view>

            <!-- 1.0.2 #6 复台 + 原位全退冲回 -->
            <view v-if="!o.reversed" class="space-y-2" style="padding-top:2px;">
              <view v-if="live.on && o.canReopenTable" class="as-btn w-full py-2.5 rounded-full od-btn-reopen text-xs font-semibold text-center" data-qa="od-reopen-btn" @click="reopenAsk = true">复台（重新放回桌台续单/调账）</view>
              <view v-else-if="live.on && o.reopenBlockReason" class="text-center text-[10.5px]" style="color:#6E7588;">不可复台：{{ o.reopenBlockReason }}</view>

              <view v-if="canRefundAll" class="as-btn w-full py-3 rounded-full bg-[#C4253D]/15 text-[#E06478] border border-[#C4253D]/35 text-xs font-medium text-center" data-qa="od-refund-all-btn" @click="refundStep = 1">
                原位全退冲回（整单商品全退 · 支付方式原路退回）
              </view>
            </view>
            <view v-else class="text-center text-xs text-[#E06478]">该单已冲回并写入风控审计</view>
          </template>
        </view>
      </scroll-view>
    </view>

    <!-- 复台确认弹窗 -->
    <view v-if="reopenAsk" class="od-pop-mask" data-qa="od-reopen-confirm">
      <view class="od-pop-bg" @touchmove.stop.prevent @click="reopenAsk = false"></view>
      <view class="od-pop-box">
        <view class="text-sm font-semibold text-[#F4F6FA]">确认将 {{ o.table }} 复台？</view>
        <view v-if="o.tag === '签单'" class="od-wine-warn" data-qa="od-reopen-credit-warn">
          该单含未回款签单，复台将同步撤销签单并恢复挂账人额度，落桌后订单恢复待支付状态。
        </view>
        <view class="text-xs text-[#9DA4B8] leading-relaxed">
          复台将冲回上次结清记录并将本单恢复为进行中。若原桌空闲，将直接复回原桌；若原桌已有客人（含原拼台）或今晚已预订，将按顺序自动生成独立临时桌「{{ o.table }}-复1、复2…」。
        </view>
        <view class="grid grid-cols-2 gap-2.5 pt-1">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center" @click="reopenAsk = false">取消</view>
          <view class="as-btn py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" :class="submitting ? 'opacity-50' : ''" data-qa="od-reopen-confirm-ok" @click="confirmReopenNow()">{{ submitting ? '复台中...' : '确认复台' }}</view>
        </view>
      </view>
    </view>

    <!-- 原位全退冲回 · 第 1 次确认弹窗（核对整单与每路支付原路退回明细） -->
    <view v-if="refundStep === 1" class="od-pop-mask" data-qa="od-refund-confirm-1">
      <view class="od-pop-bg" @touchmove.stop.prevent @click="refundStep = 0"></view>
      <view class="od-pop-box">
        <view class="text-sm font-semibold text-[#F4F6FA]">第 1 次确认 · 核对原位全退冲回</view>
        <view class="text-[11px] text-[#9DA4B8]">原位全退冲回相当于整单 {{ (o.lines || []).length }} 项商品全退，以下支付方式将全部按原渠道退回：</view>
        <view class="p-3 rounded-xl bg-white/[0.04] border border-white/[0.08] space-y-2 text-xs">
          <view v-for="(b, idx) in breakdownRows" :key="idx" style="display:flex;flex-direction:column;gap:2px;">
            <view class="flex items-center justify-between gap-2">
              <text class="text-[#F4F6FA] font-medium">{{ b.label }}</text>
              <text class="font-mono-num font-semibold" style="color:#F08093;">{{ isOrdMasked ? '--' : fmt(b.refundableYuan) }}</text>
            </view>
            <view class="text-[10px] text-[#8E95A8]">{{ channelModeHint(b) }}</view>
          </view>
        </view>
        <view v-if="o.hasActiveWine" class="od-wine-warn">
          本单关联在柜或待审存酒，全退将被后端拦截——请先在存酒管理作废（或在管理审批驳回待审存酒）后再全退。
        </view>
        <view class="grid grid-cols-2 gap-2.5 pt-1">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center" @click="refundStep = 0">取消</view>
          <view class="as-btn py-2.5 rounded-full od-btn-step1 text-xs font-semibold text-center" data-qa="od-refund-confirm-1-next" @click="refundStep = 2">下一步确认 ›</view>
        </view>
      </view>
    </view>

    <!-- 原位全退冲回 · 第 2 次高危终极确认弹窗 -->
    <view v-if="refundStep === 2" class="od-pop-mask" data-qa="od-refund-confirm-2">
      <view class="od-pop-bg" @touchmove.stop.prevent @click="refundStep = 0"></view>
      <view class="od-pop-box od-pop-danger">
        <view class="text-sm font-semibold" style="color:#FFE4E9;">第 2 次最终确认 · 不可撤销</view>
        <view class="text-xs leading-relaxed" style="color:#DCE1EC;">
          确认立即对 <text class="font-display font-bold" style="color:#FFF5F7;">{{ o.table }}</text> 执行原位全退冲回？
          <text v-if="totalRefundableYuan > 0"> 本次共退回 <text class="font-mono-num font-bold" style="color:#F08093;">{{ isOrdMasked ? '--' : fmt(totalRefundableYuan) }}</text></text>
          <text v-if="hasVoucherReleaseLine">（退回门店代金券 <text class="font-mono-num font-bold" style="color:#CFD6E6;">{{ isOrdMasked ? '--' : fmt(voucherReleaseYuan) }}</text> 至会员券包）</text>
          <text v-if="hasCreditVoidLine">（同时作废未回款签单应收）</text>，冲回后将同步扣减今日渠道实收并写入风控审计。
        </view>
        <view class="grid grid-cols-2 gap-2.5 pt-1">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center" @click="refundStep = 0">再想想</view>
          <view class="as-btn py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" :class="submitting ? 'opacity-50' : ''" data-qa="od-refund-confirm-2-ok" @click="confirmRefundAllFinal()">
            {{ submitting ? '冲回中...' : '确认全退冲回' }}
          </view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.od-meta-pill {
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.06);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
  color: #CFD6E6;
}
.od-pill-red {
  padding: 2px 6px;
  border-radius: 6px;
  background: rgba(196, 37, 61, 0.24);
  color: #F08093;
  font-size: 10px;
}
.od-pill-silver {
  padding: 2px 6px;
  border-radius: 6px;
  background: rgba(255, 255, 255, 0.10);
  color: #CFD6E6;
  font-size: 10px;
}
.od-btn-reopen {
  background: rgba(207, 214, 230, 0.12);
  border: 0.5px solid rgba(207, 214, 230, 0.34);
  color: #F4F6FA;
}
.od-btn-step1 {
  background: rgba(196, 37, 61, 0.28);
  border: 0.5px solid rgba(224, 100, 120, 0.52);
  color: #FFF5F7;
}
.od-pop-mask {
  position: fixed;
  inset: 0;
  z-index: 90;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
}
.od-pop-bg {
  position: absolute;
  inset: 0;
  background: rgba(0, 0, 0, 0.82);
}
.od-pop-box {
  position: relative;
  z-index: 1;
  width: 100%;
  max-width: 325px;
  border-radius: 22px;
  background: #13131B;
  border: 0.5px solid rgba(255, 255, 255, 0.14);
  padding: 20px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.od-pop-danger {
  background: linear-gradient(180deg, #1E1117 0%, #110C10 100%);
  border-color: rgba(224, 100, 120, 0.45);
}
.od-wine-warn {
  padding: 10px 12px;
  border-radius: 12px;
  background: rgba(196, 37, 61, 0.18);
  border: 0.5px solid rgba(224, 100, 120, 0.45);
  font-size: 11px;
  color: #FFD4DC;
  line-height: 1.45;
}
</style>
