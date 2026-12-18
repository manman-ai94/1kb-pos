<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.9.4 #4 营销业绩展开明细：去掉所有营销提成展示；商品行标「计提 / 不计提」，底部改为分支付方式展示各路金额与「计提 / 不计提」。
import { computed } from 'vue'
import { fmt } from '../core'
import { live } from '../live'
import { v63RankUi, selectV63RankSeat, v63StaffKey } from '../logic/board63'

const props = defineProps<{ p: any; rowIdx?: number }>()
const qaIdx = computed(() => (props.rowIdx == null ? 0 : props.rowIdx))
// 0.9.11 #8 计提/不计提/扣减/有效/充值 五项数据收进点击营销展开后展示，折叠列表保持极简清爽
const perf5 = computed(() => {
  const p = props.p || {}
  return [
    { k: '计提', v: p.commAmt, qa: 'comm' },
    { k: '不计提', v: p.nonCommAmt, qa: 'noncomm' },
    { k: '扣减', v: p.deductAmt, qa: 'deduct' },
    { k: '有效', v: p.effAmt, qa: 'eff' },
    { k: '充值', v: p.effAmt != null ? p.topupAmt : null, qa: 'topup' },
  ].filter((x) => x.v != null)
})
const perfCls = (x: any) => (x.qa === 'eff' ? 'text-[#F4F6FA] font-semibold' : x.qa === 'deduct' && x.v > 0 ? 'text-[#E5687D]' : 'text-[#CFD6E6]')
const perfTxt = (x: any) => (x.qa === 'deduct' && x.v > 0 ? '−' + fmt(x.v) : fmt(x.v))
const bills = computed<any[]>(() => props.p.bills || [])
const key = computed(() => v63StaffKey(props.p))
const activeIdx = computed(() => Math.min(v63RankUi().activeBillIdx[key.value] || 0, Math.max(0, bills.value.length - 1)))
const b = computed<any>(() => bills.value[activeIdx.value] || {})
const cardBill = (x: any) => x.kind === 'member_spend'
const isCard = computed(() => cardBill(b.value))
const cardCounted = computed(() => isCard.value && Number(b.value.amt || 0) > 0)
const chipCls = (x: any, idx: number) => (cardBill(x) ? 'k63-tm-seat-chip-muted ' : '') + (idx === activeIdx.value ? 'k63-tm-seat-chip-on' : '')
const items = computed<any[]>(() => b.value.items || (live.on ? [] : [{
  name: b.value.summary || `${b.value.table} 消费`, qty: 1,
  price: b.value.salesAmt || b.value.cardPaid || b.value.amt,
  commissionable: !isCard.value,
}]))
// 0.9.4 #4 商品行右侧标记：充卡标「充值」，商品严格按后端 commissionable 标「计提 / 不计提」（老后端回退赠品/扣卡不计提）
const itemCommLabel = (it: any) => {
  if (it.isTopup) return '充值'
  if (it.commissionable === true) return '计提'
  if (it.commissionable === false) return '不计提'
  return it.tag === '赠' || (isCard.value && !cardCounted.value) ? '不计提' : '计提'
}
const itemCommColor = (it: any) => {
  if (it.isTopup) return '#F7B586'
  return itemCommLabel(it) === '计提' ? '#CFD6E6' : '#7D8498'
}
// 0.9.4 #4 底部支付方式明细（含各支付方式金额 + 是否计提）
const payMethods = computed<any[]>(() => {
  if (Array.isArray(b.value.payMethods) && b.value.payMethods.length) return b.value.payMethods
  if (!b.value.pay) return []
  const amt = isCard.value ? Number(b.value.cardPaid || 0) : Number(b.value.amt || 0)
  return [{ label: b.value.pay, amt, commissionable: isCard.value ? cardCounted.value : b.value.kind !== 'topup' }]
})
</script>

<template>
  <view v-if="!bills.length" class="k63-tm-acc-box" @click.stop>
    <view v-if="perf5.length" class="flex items-center justify-between gap-1 pb-2 mb-1 border-b border-white/[0.06] font-mono-num" :data-qa="'rank-perf5-' + qaIdx">
      <view v-for="x in perf5" :key="x.qa" class="flex flex-col items-center min-w-0 flex-1" :data-qa="'rank-perf-' + x.qa + '-' + qaIdx">
        <text class="text-[10px] text-[#8E95A8]">{{ x.k }}</text>
        <text class="text-[11px] truncate" :class="perfCls(x)">{{ perfTxt(x) }}</text>
      </view>
    </view>
    <view class="text-[11px] text-[#63697B] py-2 text-center">暂无对应桌台</view>
  </view>
  <view v-else class="k63-tm-acc-box" data-qa="rank-expanded" @click.stop>
    <view v-if="perf5.length" class="flex items-center justify-between gap-1 pb-2.5 mb-2 border-b border-white/[0.06] font-mono-num" :data-qa="'rank-perf5-' + qaIdx">
      <view v-for="x in perf5" :key="x.qa" class="flex flex-col items-center min-w-0 flex-1" :data-qa="'rank-perf-' + x.qa + '-' + qaIdx">
        <text class="text-[10px] text-[#8E95A8]">{{ x.k }}</text>
        <text class="text-[11px] truncate" :class="perfCls(x)">{{ perfTxt(x) }}</text>
      </view>
    </view>
    <!-- 上排：纯桌号切换胶囊（充卡归入对应桌台明细） -->
    <view class="k63-tm-seat-row no-scrollbar">
      <view v-for="(x, idx) in bills" :key="idx" class="k63-tm-seat-chip font-mono-num shrink-0" :class="chipCls(x, idx)" :data-qa="'rank-seat-' + idx" @click.stop="selectV63RankSeat(key, idx)">{{ cardBill(x) ? x.table + '·扣卡' : x.table }}</view>
    </view>

    <!-- 下方：当前选中桌号的商品、充卡与计提/不计提明细 -->
    <view class="k63-tm-det-meta font-mono-num">
      <text>{{ b.table }} · {{ b.time }} · {{ b.pay }}{{ b.qr ? ' · 扫码' : '' }}</text>
      <text :style="'color:' + (isCard ? '#7D8498' : '#F4F6FA') + ';'">{{ isCard ? `扣卡 ${fmt(b.cardPaid || 0)}${cardCounted ? ' · 计 ' + fmt(b.amt) : '（不计）'}` : `实收 ${fmt(b.amt)}${b.salesAmt !== b.amt ? ` / 销${fmt(b.salesAmt)}` : ''}` }}</text>
    </view>

    <view class="k63-tm-det-list no-scrollbar">
      <view v-for="(it, i) in items" :key="i" class="k63-tm-det-item">
        <view class="min-w-0 flex items-center gap-1.5">
          <text class="truncate" :style="'color:' + (it.isTopup ? '#F7B586' : '#EEF1F7') + ';'">{{ it.name }}</text>
          <text v-if="!it.isTopup" class="font-mono-num text-[10.5px] text-[#7D8498] shrink-0">×{{ it.qty }}</text>
          <!-- 小标不许折行、不许被挤（窄屏上名字长的时候它会被挤成两行） -->
          <text v-if="it.tag" class="k63-tm-tag font-mono-num shrink-0 whitespace-nowrap" :class="it.isTopup ? 'k63-tm-tag-topup' : 'k63-tm-tag-red'">{{ it.tag }}</text>
        </view>
        <view class="flex items-center gap-3 shrink-0 font-mono-num">
          <!-- 充卡前面的加号只在正数时加：撤回充卡是负数，fmt 自己带减号，不能拼成"+−¥1,000" -->
          <text :style="'color:' + (it.isTopup ? '#F7B586' : '#D2D8E8') + ';'">{{ it.isTopup ? (it.price >= 0 ? '+' : '') + fmt(it.price) : (it.price ? fmt(it.price) : '¥0') }}</text>
          <text class="text-[10.5px] min-w-[46px] text-right shrink-0" :style="'color:' + itemCommColor(it) + ';'" :data-qa="'rank-item-comm-' + i">{{ itemCommLabel(it) }}</text>
        </view>
      </view>
    </view>

    <!-- 0.9.4 #4 底部改按分别支付方式展示（每路标出金额与计提 / 不计提，不再显示提成合计） -->
    <view class="k63-tm-det-foot font-mono-num" style="flex-direction:column;align-items:stretch;gap:6px;" data-qa="rank-bill-pay-methods">
      <view v-if="payMethods.length" class="flex flex-wrap items-center gap-1.5">
        <view
          v-for="(pm, pi) in payMethods"
          :key="'pm-' + pi"
          class="px-2 py-0.5 rounded-lg bg-white/[0.04] border border-white/[0.08] flex items-center gap-1 text-[10.5px]"
        >
          <text class="text-[#F4F6FA]">{{ pm.label }} {{ fmt(pm.amt) }}</text>
          <text :class="pm.commissionable ? 'text-[#CFD6E6] font-medium' : 'text-[#7D8498]'">{{ pm.commissionable ? '计提' : '不计提' }}</text>
        </view>
      </view>
      <text v-if="b.diffNote" class="text-[10px] text-[#7D8498] truncate">{{ b.diffNote }}</text>
    </view>
  </view>
</template>
