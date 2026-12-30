<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 1.1.2 #2b：桌台长卡片编辑（改桌号、改区域、改人数/低消、展示桌台规则、生成桌贴码、删除桌台；非空台由后端拦截并弹窗提示）
import { computed, ref, watch } from 'vue'
import { state as coreState, closeOverlay, fmt } from '../../v62/core'
import { live, shopAddTable, shopUpdateTable, shopDeleteTable } from '../shopLive'
import { openTablePosterSheet } from '../../v62/logic/shop63'

const props = defineProps<{ mode: string; tableId: number }>()
const state = coreState as any
const adding = computed(() => props.mode === 'add')
const t = computed<any>(() => ((state.shop && state.shop.tables) || []).find((x: any) => x.id === props.tableId) || null)
const areas = computed<any[]>(() => (state.shop && state.shop.areas) || [])
const tableRulesById = computed<Record<number, any>>(() => (state.shop && state.shop.tableRulesById) || state.tableRulesById || {})
const rule = computed<any>(() => (t.value ? tableRulesById.value[Number(t.value.id)] || null : null))
const ruleSummary = computed<string[]>(() => {
  const r = rule.value
  if (!r) return []
  const out: string[] = []
  if (r.visibleMode === 1) {
    const cnt = Array.isArray(r.visibleProductIds) ? r.visibleProductIds.length : 0
    out.push(`仅所选 ${cnt} 款商品可见`)
  } else if (r.visibleMode === 2) {
    const cnt = Array.isArray(r.visibleProductIds) ? r.visibleProductIds.length : 0
    out.push(`隐藏 ${cnt} 款商品`)
  }
  const mand = Array.isArray(r.mandatoryItems) ? r.mandatoryItems.length : 0
  if (mand > 0) out.push(`开台必点 ${mand} 款`)
  const lim = Array.isArray(r.qtyLimits) ? r.qtyLimits.length : 0
  if (lim > 0) out.push(`桌台限点 ${lim} 款`)
  return out
})

const PRESETS = [0, 500, 800, 1200, 2000]
// 编辑桌台字段
const editNo = ref(t.value ? String(t.value.no || '') : '')
const editAreaId = ref<number>(t.value ? Number(t.value.areaId || 0) : 0)
const minVal = ref(t.value && t.value.minSpend != null ? String(t.value.minSpend) : '')
const editSeats = ref(t.value ? String(t.value.seats || 2) : '2')
// 1.5.0 #13：桌台商品售卖满额起算营业计提业绩（元，0 表示不限；营销+点单默认全勾）
const perfThresholdVal = ref(t.value && t.value.perfThreshold ? String(t.value.perfThreshold) : '')
const perfMkt = ref<boolean>(t.value ? t.value.perfThresholdMkt !== false : true)
const perfWaiter = ref<boolean>(t.value ? t.value.perfThresholdWaiter !== false : true)
const delConfirmOpen = ref(false)
const blockTip = ref('')

watch(t, (cur) => {
  delConfirmOpen.value = false
  if (!cur) return
  editNo.value = String(cur.no || '')
  editAreaId.value = Number(cur.areaId || 0)
  minVal.value = cur.minSpend != null ? String(cur.minSpend) : ''
  editSeats.value = String(cur.seats || 2)
  perfThresholdVal.value = cur.perfThreshold ? String(cur.perfThreshold) : ''
  perfMkt.value = cur.perfThresholdMkt !== false
  perfWaiter.value = cur.perfThresholdWaiter !== false
  blockTip.value = ''
})

// 新增桌台（默认人数 2 人，起算门槛默认营销+点单全勾）
const no = ref('')
const seats = ref('2')
const newMin = ref('')
const newPerfThreshold = ref('')
const newPerfMkt = ref(true)
const newPerfWaiter = ref(true)
const areaId = ref<number>(areas.value.length ? areas.value[areas.value.length - 1].id : 0)
const val = (e: any) => String((e && e.detail && e.detail.value) || '')

async function saveEdit() {
  if (live.busy || !t.value) return
  blockTip.value = ''
  const r = await shopUpdateTable({
    id: t.value.id,
    areaId: editAreaId.value,
    no: editNo.value,
    seats: editSeats.value,
    min: minVal.value,
    perfThreshold: perfThresholdVal.value,
    perfThresholdMkt: perfMkt.value,
    perfThresholdWaiter: perfWaiter.value,
  })
  if (r.ok) closeOverlay()
  else if (r.msg) blockTip.value = r.msg
}

async function confirmDelete() {
  if (live.busy || !t.value) return
  blockTip.value = ''
  const r = await shopDeleteTable(t.value.id, t.value.no)
  delConfirmOpen.value = false
  if (r.ok) closeOverlay()
  else if (r.msg) blockTip.value = r.msg
}

function jumpEditRules() {
  if (!t.value) return
  state._openTableRuleId = Number(t.value.id)
  closeOverlay()
}

async function add() {
  if (live.busy) return
  if (await shopAddTable({
    areaId: areaId.value,
    no: no.value,
    seats: seats.value,
    min: newMin.value,
    perfThreshold: newPerfThreshold.value,
    perfThresholdMkt: newPerfMkt.value,
    perfThresholdWaiter: newPerfWaiter.value,
  })) closeOverlay()
}
</script>

<template>
  <view v-if="live.on" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/82 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view v-if="adding" class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3 k64-safe-b" data-qa="shop-table-add-sheet">
      <view class="flex items-center gap-2.5">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-sm flex items-center justify-center shrink-0" data-qa="shop-table-close" @click="closeOverlay()">‹</view>
        <view class="text-sm font-semibold text-[#F4F6FA]">新增桌台</view>
      </view>
      <view class="grid grid-cols-3 gap-2">
        <input type="text" :value="no" :maxlength="16" placeholder="桌号（如 V3）" placeholder-style="color:#6A6E80" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="shop-table-no" @input="no = val($event)" />
        <input type="number" :value="seats" :maxlength="2" placeholder="人数（默认2）" placeholder-style="color:#6A6E80" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="shop-table-seats" @input="seats = val($event)" />
        <input type="digit" :value="newMin" placeholder="低消（元）" placeholder-style="color:#6A6E80" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="shop-table-new-min" @input="newMin = val($event)" />
      </view>
      <view class="grid grid-cols-4 gap-1.5">
        <view v-for="a in areas" :key="a.id" class="as-btn py-2 rounded-full text-[11px] text-center" :class="a.id === areaId ? 'btn-silver' : 'btn-dark'" :data-qa="'shop-table-area-' + a.id" @click="areaId = a.id">{{ a.name }}</view>
      </view>
      <!-- 1.5.0 #13：新增桌台满额起算营业计提业绩 -->
      <view class="p-3 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-2" data-qa="shop-table-new-perf-box">
        <view class="flex items-center justify-between gap-2">
          <text class="text-[11px] font-medium text-[#E5E8F0]">满额起算营业计提业绩</text>
          <text class="text-[10px] text-[#7D8498]">0 或留空为不限</text>
        </view>
        <input type="digit" :value="newPerfThreshold" placeholder="满多少元起算业绩（元，默认 0）" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#101016] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="shop-table-new-perf-threshold" @input="newPerfThreshold = val($event)" />
        <view class="grid grid-cols-2 gap-1.5">
          <view class="as-btn py-1.5 rounded-full text-[11px] text-center" :class="newPerfMkt ? 'btn-silver font-semibold' : 'btn-dark text-[#8E95A8]'" data-qa="shop-table-new-perf-mkt" @click="newPerfMkt = !newPerfMkt">{{ newPerfMkt ? '☑ 营销业绩' : '☐ 营销业绩' }}</view>
          <view class="as-btn py-1.5 rounded-full text-[11px] text-center" :class="newPerfWaiter ? 'btn-silver font-semibold' : 'btn-dark text-[#8E95A8]'" data-qa="shop-table-new-perf-waiter" @click="newPerfWaiter = !newPerfWaiter">{{ newPerfWaiter ? '☑ 点单业绩' : '☐ 点单业绩' }}</view>
        </view>
        <view v-if="Number(newPerfThreshold || 0) > 0 && !newPerfMkt && !newPerfWaiter" class="text-[10px] text-[#E06478]">营销与点单均未勾选，当前起算门槛不会生效</view>
      </view>
      <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center" data-qa="shop-table-add-save" @click="add()">确认添加并生成桌码</view>
    </view>

    <!-- 1.1.2 #2b：桌台长卡片编辑抽屉 -->
    <view v-else-if="t" class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-6 k63-td-tall k64-safe-b flex flex-col overflow-hidden" data-qa="shop-table-min-sheet">
      <view class="flex items-center gap-2.5 pb-3 shrink-0">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-sm flex items-center justify-center shrink-0" data-qa="shop-table-close" @click="closeOverlay()">‹</view>
        <view class="min-w-0 flex-1">
          <view class="text-sm font-semibold text-[#F4F6FA] truncate">{{ t.no }} · 桌台详情与设置</view>
          <view class="text-[10px] text-[#8E95A8] mt-0.5">空台可改桌号/换区域/删除 · 搭台低消按整桌合计</view>
        </view>
      </view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 no-scrollbar" style="height:0;min-height:0;">
        <view class="space-y-3.5 pb-4">
          <view v-if="blockTip" class="p-3 rounded-xl bg-[#C4253D]/15 border border-[#C4253D]/35 text-xs text-[#E06478]" data-qa="shop-table-block-tip">
            {{ blockTip }}
          </view>

          <view class="space-y-1.5">
            <view class="text-[10.5px] text-[#8E95A8]">桌台号（空台可修改，最长 16 字符）</view>
            <input type="text" :maxlength="16" :value="editNo" placeholder="桌台号" placeholder-style="color:#6A6E80" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="shop-table-edit-no" @input="editNo = val($event)" />
          </view>

          <view class="space-y-1.5">
            <view class="text-[10.5px] text-[#8E95A8]">所属区域（空台可切换）</view>
            <view class="flex flex-wrap gap-1.5">
              <view
                v-for="a in areas"
                :key="'ea-' + a.id"
                class="as-btn px-3 py-1.5 rounded-full text-[11px] text-center"
                :class="Number(a.id) === editAreaId ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'"
                :data-qa="'shop-table-edit-area-' + a.id"
                @click="editAreaId = Number(a.id)"
              >{{ a.name }}</view>
            </view>
          </view>

          <view class="space-y-1.5">
            <view class="text-[10.5px] text-[#8E95A8]">快捷低消档位</view>
            <view class="grid grid-cols-5 gap-1.5">
              <view v-for="v in PRESETS" :key="v" class="as-btn py-2 rounded-full font-mono-num text-[11px] text-center" :class="Number(minVal || 0) === v ? 'btn-silver' : 'btn-dark'" :data-qa="'shop-table-min-' + v" @click="minVal = String(v)">{{ v === 0 ? '无' : v }}</view>
            </view>
          </view>

          <view class="grid grid-cols-2 gap-2">
            <view class="space-y-1">
              <view class="text-[10px] text-[#8E95A8]">桌台人数（默认 2 人）</view>
              <input type="number" :maxlength="2" :value="editSeats" placeholder="人数（默认2）" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="shop-table-edit-seats" @input="editSeats = val($event)" />
            </view>
            <view class="space-y-1">
              <view class="text-[10px] text-[#8E95A8]">低消金额（元，0 无低消）</view>
              <input type="digit" :value="minVal" placeholder="0" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="shop-table-min-input" @input="minVal = val($event)" />
            </view>
          </view>

          <!-- 1.5.0 #13：桌台商品售卖满额起算营业计提业绩 -->
          <view class="p-3.5 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-2.5" data-qa="shop-table-perf-box">
            <view class="flex items-center justify-between gap-2">
              <text class="text-xs font-medium text-[#E5E8F0]">满额起算营业计提业绩</text>
              <text class="text-[10px] text-[#7D8498]">0 或留空为不限</text>
            </view>
            <view class="space-y-1">
              <view class="text-[10px] text-[#8E95A8]">起算门槛金额（元，仅超额商品折后净额计提）</view>
              <input type="digit" :value="perfThresholdVal" placeholder="0（不限）" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#101016] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="shop-table-perf-threshold" @input="perfThresholdVal = val($event)" />
            </view>
            <view class="grid grid-cols-2 gap-2">
              <view
                class="as-btn py-2 rounded-full text-[11px] text-center"
                :class="perfMkt ? 'btn-silver font-semibold' : 'btn-dark text-[#8E95A8]'"
                data-qa="shop-table-perf-mkt"
                @click="perfMkt = !perfMkt"
              >{{ perfMkt ? '☑ 作用于营销业绩' : '☐ 作用于营销业绩' }}</view>
              <view
                class="as-btn py-2 rounded-full text-[11px] text-center"
                :class="perfWaiter ? 'btn-silver font-semibold' : 'btn-dark text-[#8E95A8]'"
                data-qa="shop-table-perf-waiter"
                @click="perfWaiter = !perfWaiter"
              >{{ perfWaiter ? '☑ 作用于点单业绩' : '☐ 作用于点单业绩' }}</view>
            </view>
            <view v-if="Number(perfThresholdVal || 0) > 0 && !perfMkt && !perfWaiter" class="text-[10px] text-[#E06478]">营销与点单均未勾选，当前起算门槛不会生效</view>
            <view class="text-[10px] leading-relaxed text-[#7D8498]">按单桌主单当次开台→清台轮次累计，搭台子单不计入；修改仅对新开台生效，不倒算已开与历史账单。</view>
          </view>

          <!-- 桌台规则摘要展示 -->
          <view class="p-3.5 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-2" data-qa="shop-table-rule-summary">
            <view class="flex items-center justify-between gap-2">
              <text class="text-xs font-medium text-[#E5E8F0]">桌台规则</text>
              <view class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10.5px] text-[#CFD6E6]" data-qa="shop-table-edit-rule-jump" @click="jumpEditRules()">去配置规则 ›</view>
            </view>
            <view v-if="ruleSummary.length" class="flex flex-wrap gap-1.5">
              <text v-for="(s, idx) in ruleSummary" :key="idx" class="px-2 py-0.5 rounded-lg bg-white/[0.06] text-[10.5px] text-[#CFD6E6]">{{ s }}</text>
            </view>
            <view v-else class="text-[11px] text-[#7D8498]">暂无特殊规则（全店酒单可见、无开台必点、无限点）</view>
          </view>

          <view class="grid grid-cols-2 gap-2">
            <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" data-qa="shop-table-poster" @click="openTablePosterSheet(t.id)">生成桌贴码</view>
            <view class="as-btn py-2.5 rounded-full bg-[#C4253D]/15 border border-[#C4253D]/40 text-xs text-center text-[#E06478]" data-qa="shop-table-delete-btn" @click="delConfirmOpen = true">删除桌台</view>
          </view>
        </view>
      </scroll-view>

      <view class="pt-3 border-t border-white/[0.06] shrink-0">
        <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs font-medium text-center" data-qa="shop-table-min-save" @click="saveEdit()">保存 {{ editNo || t.no }} 设置</view>
      </view>

      <!-- 删除桌台二次确认弹层（自定义暗色层，严禁 uni.showModal 超4字按钮） -->
      <view v-if="delConfirmOpen" class="absolute inset-0 z-30 flex items-center justify-center p-5" data-qa="shop-table-del-confirm">
        <view class="absolute inset-0 bg-black/80" @click="delConfirmOpen = false"></view>
        <view class="relative z-10 w-full max-w-[310px] rounded-2xl bg-[#101016] border border-[#C4253D]/35 p-5 space-y-3">
          <view class="text-sm font-semibold text-[#F4F6FA]">确认删除桌台 {{ t.no }}？</view>
          <view class="text-xs text-[#9DA4B8] leading-relaxed">删除后该桌原桌贴码将失效。若该桌正在消费、有未结订单或未核销预订，系统会自动拦截提示。</view>
          <view class="grid grid-cols-2 gap-2 pt-1">
            <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="delConfirmOpen = false">取消</view>
            <view class="as-btn py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" data-qa="shop-table-del-ok" @click="confirmDelete()">确认删除</view>
          </view>
        </view>
      </view>
    </view>
  </view>
</template>
