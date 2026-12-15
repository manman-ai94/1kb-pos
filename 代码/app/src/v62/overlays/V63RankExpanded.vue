<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.6.4 销售业绩排行里，点开一个人在原地展开的那一块：照母本 renderV63RankExpanded(p) 原样搬的。
// 上排是纯桌号的切换胶囊（扣卡消费写"桌号·扣卡"，灰虚线）；下面是选中那一桌的商品 / 充卡明细、金额、逐项提成和本桌提成合计。
import { computed } from 'vue'
import { fmt } from '../core'
import { live } from '../live'
import { v63RankUi, selectV63RankSeat, fmtComm, v63StaffKey } from '../logic/board63'

const props = defineProps<{ p: any }>()
const bills = computed<any[]>(() => props.p.bills || [])
const key = computed(() => v63StaffKey(props.p))
const activeIdx = computed(() => Math.min(v63RankUi().activeBillIdx[key.value] || 0, Math.max(0, bills.value.length - 1)))
const b = computed<any>(() => bills.value[activeIdx.value] || {})
const cardBill = (x: any) => x.kind === 'member_spend'
const isCard = computed(() => cardBill(b.value))
// 0.9.3 #12 扣卡消费算不算业绩改由门店"支付方式计提"开关定（默认会员本金、会员赠送都不计）：
// 后端给这一桌算了业绩（amt > 0）就照实写"计"，没算就还是"不计"
const cardCounted = computed(() => isCard.value && Number(b.value.amt || 0) > 0)
// 桌号胶囊的样子：扣卡消费是灰虚线，选中的是亮的
const chipCls = (x: any, idx: number) => (cardBill(x) ? 'k63-tm-seat-chip-muted ' : '') + (idx === activeIdx.value ? 'k63-tm-seat-chip-on' : '')
// 母本：没带明细的桌给一行汇总，提成按 8% 估。真数据下明细和提成都是后端给的，没有就是没有，不估
const items = computed<any[]>(() => b.value.items || (live.on ? [] : [{
  name: b.value.summary || `${b.value.table} 消费`, qty: 1,
  price: b.value.salesAmt || b.value.cardPaid || b.value.amt,
  comm: isCard.value ? 0 : Math.round((b.value.amt || 0) * 0.08 * 10) / 10,
}]))
// 提成看不看得到：没有"看账和提成"权限的人后端回的是空，这时右边的提成列和下面的提成合计都不出（不能写成 ¥0，会让人以为提成规则坏了）
const showComm = computed(() => !(live.on && (b.value.comm === null || items.value.some((it: any) => it.comm === null))))
const totalComm = computed(() => (isCard.value && !cardCounted.value ? 0 : live.on && b.value.comm != null ? b.value.comm : Math.round(items.value.reduce((s: number, it: any) => s + Number(it.comm || 0), 0) * 10) / 10))
// 一行提成怎么写：扣卡消费写"不计"；有正有负（撤回充卡是负的）照实写；0 写 提 ¥0
const commText = (it: any) => (isCard.value && !cardCounted.value ? '不计' : '提 ' + fmtComm(it.comm))
const commColor = (it: any) => (it.comm > 0 ? '#F08A9B' : it.comm < 0 ? '#9DA4B8' : '#63697B')
</script>

<template>
  <view v-if="!bills.length" class="k63-tm-acc-box" @click.stop>
    <view class="text-[11px] text-[#63697B] py-2 text-center">暂无对应桌台</view>
  </view>
  <view v-else class="k63-tm-acc-box" data-qa="rank-expanded" @click.stop>
    <!-- 0.9.3 #12 这一段这个人的两块提成：有效业绩那部分、充值那部分（后端算好的；没给或没权限看就不出） -->
    <view v-if="p.effComm != null || p.topupComm != null" class="k63-tm-det-meta font-mono-num" data-qa="rank-perf-comm">
      <text v-if="p.effComm != null">有效 {{ fmt(p.effAmt || 0) }} · 提 <text style="color:#F08A9B;">{{ fmtComm(p.effComm) }}</text></text>
      <text v-if="p.topupComm != null">充值 {{ fmt(p.topupAmt || 0) }} · 提 <text style="color:#F08A9B;">{{ fmtComm(p.topupComm) }}</text></text>
    </view>
    <!-- 上排：纯桌号切换胶囊（充卡归入对应桌台明细） -->
    <view class="k63-tm-seat-row no-scrollbar">
      <view v-for="(x, idx) in bills" :key="idx" class="k63-tm-seat-chip font-mono-num shrink-0" :class="chipCls(x, idx)" :data-qa="'rank-seat-' + idx" @click.stop="selectV63RankSeat(key, idx)">{{ cardBill(x) ? x.table + '·扣卡' : x.table }}</view>
    </view>

    <!-- 下方：当前选中桌号的商品、充卡、金额与提成详情 -->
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
          <text v-if="showComm" class="text-[11px] min-w-[46px] text-right" :style="'color:' + commColor(it) + ';'">{{ commText(it) }}</text>
        </view>
      </view>
    </view>

    <view class="k63-tm-det-foot font-mono-num">
      <text class="text-[10.5px] text-[#8E95A8] truncate">{{ b.diffNote || (isCard && !cardCounted ? '充卡时已计提成，本次不重复计' : showComm ? (p.effAmt != null ? '按有效业绩计提成' : '按实收计提成') : '') }}</text>
      <text v-if="showComm" class="shrink-0 font-medium" :style="'color:' + (totalComm > 0 ? '#F08A9B' : '#7D8498') + ';'">提成合计 {{ totalComm > 0 ? '+' : '' }}{{ fmtComm(totalComm) }}</text>
    </view>
  </view>
</template>
