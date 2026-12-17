<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 订单详情弹层：照 Gemini 原型 openOrderDetailModal() 里拼的那一段原样搬的。
// 0.9.3 #13 顶上加「消费 | 充值 | 赠送」三栏（跟桌台详情一样）：消费是原来那一块；充值、赠送是打开时按单取的（live.ts 的 loadOrderDetailExtra）
import { computed, ref, watch } from 'vue'
import { state as coreState, fmt, closeOverlay } from '../core'
import { live, loadOrderDetailExtra } from '../live'
import { changeOrderChannel, reverseOrderInPlace } from '../logic/orders'

const props = defineProps<{ oid: string }>()
const state = coreState as any

const o = computed<any>(() => state.orders.find((x: any) => x.id === props.oid))
const canSwitchChannel = computed(() => !o.value.reversed && o.value.tag !== '签单' && o.value.tag !== '签单已作废' && o.value.channel !== 'group' && o.value.channel !== 'mix' && o.value.channel !== 'member' && o.value.channel !== 'credit' && !!o.value.channel) // mix、member、credit、空：不能整单改收款方式
const channels = [{ k: 'wx', l: '微信支付' }, { k: 'ali', l: '支付宝' }, { k: 'cash', l: '现金' }]

const tab = ref(0)
watch(() => props.oid, (v) => { tab.value = 0; if (live.on && v) loadOrderDetailExtra(v) }, { immediate: true })
const extra = computed<any>(() => {
  const e = state.orderExtra
  return e && e.oid === props.oid ? e : { loading: live.on, topups: [], gifts: [] }
})
const topups = computed<any[]>(() => extra.value.topups || [])
const gifts = computed<any[]>(() => extra.value.gifts || [])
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
const segCls = (k: number) => (k === 0 ? (tab.value === 0 ? 'k63-td-seg-red-on' : 'k63-td-seg-red') : k === 1 ? (tab.value === 1 ? 'k63-td-seg-gold-on' : 'k63-td-seg-gold') : (tab.value === 2 ? 'k63-td-seg-glow-on' : 'k63-td-seg-glow'))
</script>

<template>
  <view v-if="o" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-4">
      <view class="flex items-center justify-between">
        <view><view class="font-display text-base font-semibold">{{ o.table }} 订单详情</view><view class="text-[11px] text-[#8E93A4]">{{ o.time }} · {{ o.pay }} · {{ o.staff }}</view></view>
        <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center" @click="closeOverlay()">✕</view>
      </view>
      <view class="k63-td-seg" style="margin-top:0;">
        <view class="k63-td-seg-i" :class="segCls(0)" data-qa="od-tab-consume" @click="tab = 0">
          <view class="k63-td-wire k63-td-wire-red"></view>
          <view class="k63-td-seg-krow"><view class="k63-td-sdot k63-td-sdot-r"></view><text>消费</text></view>
          <text class="k63-td-seg-v font-mono-num">{{ fmt(o.total) }}</text>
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

      <!-- 充值：本单（或这一桌当次）的会员充值，撤销了的灰杠 -->
      <view v-if="tab === 1" class="p-3.5 rounded-2xl card-metal space-y-2 text-xs" data-qa="od-topup-list">
        <view v-if="extra.loading" class="py-4 text-center text-[#6A6E80]">正在取…</view>
        <view v-else-if="!topups.length" class="py-4 text-center text-[#6A6E80]">本单暂无充值记录</view>
        <view v-for="(t, i) in topups" :key="'tp' + i" class="flex justify-between gap-2" :class="t.undone ? 'opacity-50' : ''">
          <view class="min-w-0">
            <view class="truncate" :class="t.undone ? 'line-through' : ''">{{ t.who }}</view>
            <view class="text-[10px] text-[#7D8498] font-mono-num">{{ [t.pay, t.staff, t.time].filter(Boolean).join(' · ') }}{{ t.gift ? ' · 送 ' + fmt(t.gift) : '' }}{{ t.undone ? ' · 已撤销' : '' }}</view>
          </view>
          <text class="font-mono-num shrink-0" :class="t.undone ? 'line-through' : ''">{{ fmt(t.amount) }}</text>
        </view>
      </view>

      <!-- 赠送：本单送的酒（含开台例送、券核销赠饮），退掉的灰杠 -->
      <view v-else-if="tab === 2" class="p-3.5 rounded-2xl card-metal space-y-2 text-xs" data-qa="od-gift-list">
        <view v-if="extra.loading" class="py-4 text-center text-[#6A6E80]">正在取…</view>
        <view v-else-if="!gifts.length" class="py-4 text-center text-[#6A6E80]">本单暂无赠送</view>
        <view v-for="(g, i) in gifts" :key="'gf' + i" class="flex justify-between gap-2" :class="g.voided ? 'opacity-50' : ''">
          <view class="min-w-0 flex items-center gap-1.5">
            <text class="truncate" :class="g.voided ? 'line-through' : ''">{{ g.name }} ×{{ g.qty }}</text>
            <text class="k63-td-mini-tag shrink-0">{{ g.voided ? '退' : g.openGift ? '例送' : '赠' }}</text>
          </view>
          <text class="font-mono-num shrink-0 text-[#8E93A4]" :class="g.voided ? 'line-through' : ''">{{ g.amount == null ? '' : '原价 ' + fmt(g.amount) }}</text>
        </view>
      </view>

      <view v-if="tab === 0" class="p-3.5 rounded-2xl card-metal space-y-2 text-xs">
        <view v-for="(l, i) in o.lines" :key="i" class="flex justify-between"><text>{{ l.name }} ×{{ l.qty }}</text><text class="font-mono-num">{{ fmt(l.price * l.qty) }}</text></view>
        <view v-if="verifiedCouponCodes.length" class="flex justify-between gap-2 text-[#CFD6E6]" data-qa="od-groupon-codes">
          <text class="shrink-0">团购已核券码</text>
          <text class="font-mono-num truncate">{{ verifiedCouponCodes.join(' / ') }}</text>
        </view>
        <!-- 明细加起来跟实结对不上的那一截（原型的演示数据没有这种单）：优惠、抹零让掉的，或者低消补上的 -->
        <view v-if="o._gap > 0" class="flex justify-between text-[#CFD6E6]"><text>优惠 / 抹零</text><text class="font-mono-num">−{{ fmt(o._gap) }}</text></view>
        <view v-if="o._gap < 0" class="flex justify-between text-[#CFD6E6]"><text>低消补差</text><text class="font-mono-num">+{{ fmt(-o._gap) }}</text></view>
        <view v-if="live.on && o._refunded > 0" class="flex justify-between text-[#E06478]"><text>已原路退回</text><text class="font-mono-num">−{{ fmt(o._refunded) }}</text></view>
        <view class="pt-2 border-t border-white/[0.06] flex justify-between font-semibold"><text>实结金额</text><text class="font-mono-num">{{ fmt(o.total) }}</text></view>
      </view>
      <view v-if="tab === 0 && canSwitchChannel" class="space-y-1.5">
        <view class="text-[10px] text-[#8E93A4]">原位改收款方式（手滑点错现金/微信时直改，不占桌台）</view>
        <view class="grid grid-cols-3 gap-2 text-xs">
          <view v-for="ch in channels" :key="ch.k" class="as-btn py-2 rounded-full text-center" :class="o.channel === ch.k ? 'btn-silver' : 'btn-dark'" @click="changeOrderChannel(o.id, ch.k, ch.l)">{{ ch.l }}</view>
        </view>
      </view>
      <view v-if="tab === 0 && !o.reversed" class="as-btn w-full py-3 rounded-full bg-[#C4253D]/15 text-[#E06478] border border-[#C4253D]/35 text-xs font-medium text-center" @click="reverseOrderInPlace(o.id)">原位全退冲回（按原渠道扣实收 · 不回桌台）</view>
      <view v-else-if="tab === 0" class="text-center text-xs text-[#E06478]">该单已冲回并写入风控审计</view>
    </view>
  </view>
</template>
