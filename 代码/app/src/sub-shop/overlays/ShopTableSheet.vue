<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.6.6 手机管店 · 改一张桌的低消 / 新增桌台：照 6.3 母本 openEditTableMinModal()、openAddTableModal() 搬的。
//   mode = 'min'：快捷档（无 / 500 / 800 / 1200 / 2000）加自己填的数，存成这张桌的默认低消。
//   mode = 'add'：选区域、填桌号、座位数、低消。桌码后端自己生成。
// 跟母本不一样：区域是这家店自己的区域；新增桌台多一格"座位数"（后端必填，母本没有）；低消那一格不预填数。金额填的是元，提交时换成分。
import { computed, ref } from 'vue'
import { state as coreState, closeOverlay } from '../../v62/core'
import { live, shopSaveTableMin, shopAddTable } from '../shopLive'
import { openTablePosterSheet } from '../../v62/logic/shop63'

const props = defineProps<{ mode: string; tableId: number }>()
const state = coreState as any
const adding = computed(() => props.mode === 'add')
const t = computed<any>(() => ((state.shop && state.shop.tables) || []).find((x: any) => x.id === props.tableId) || null)
const areas = computed<any[]>(() => (state.shop && state.shop.areas) || [])
const PRESETS = [0, 500, 800, 1200, 2000]
// 改低消与人数
const minVal = ref(t.value ? String(t.value.minSpend) : '')
const editSeats = ref(t.value ? String(t.value.seats || 2) : '2')
// 新增桌台（1.0.12 新增#5a：默认人数 2 人）
const no = ref('')
const seats = ref('2')
const newMin = ref('')
const areaId = ref<number>(areas.value.length ? areas.value[areas.value.length - 1].id : 0)
const val = (e: any) => String(e.detail.value || '')
async function saveMin() {
  if (live.busy || !t.value) return
  if (await shopSaveTableMin(t.value.id, minVal.value, editSeats.value)) closeOverlay()
}
async function add() {
  if (live.busy) return
  if (await shopAddTable({ areaId: areaId.value, no: no.value, seats: seats.value, min: newMin.value })) closeOverlay()
}
</script>

<template>
  <view v-if="live.on" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/82 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view v-if="adding" class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3 k64-safe-b" data-qa="shop-table-add-sheet">
      <view class="flex items-center justify-between">
        <view class="text-sm font-semibold text-[#F4F6FA]">新增桌台</view>
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" data-qa="shop-table-close" @click="closeOverlay()">✕</view>
      </view>
      <view class="grid grid-cols-3 gap-2">
        <input type="text" :value="no" :maxlength="16" placeholder="桌号（如 V3）" placeholder-style="color:#6A6E80" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="shop-table-no" @input="no = val($event)" />
        <input type="number" :value="seats" :maxlength="2" placeholder="人数（默认2）" placeholder-style="color:#6A6E80" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="shop-table-seats" @input="seats = val($event)" />
        <input type="digit" :value="newMin" placeholder="低消（元）" placeholder-style="color:#6A6E80" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-sm text-[#F3F4F8]" data-qa="shop-table-new-min" @input="newMin = val($event)" />
      </view>
      <view class="grid grid-cols-4 gap-1.5">
        <view v-for="a in areas" :key="a.id" class="as-btn py-2 rounded-full text-[11px] text-center" :class="a.id === areaId ? 'btn-silver' : 'btn-dark'" :data-qa="'shop-table-area-' + a.id" @click="areaId = a.id">{{ a.name }}</view>
      </view>
      <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center" data-qa="shop-table-add-save" @click="add()">确认添加并生成桌码</view>
    </view>

    <view v-else-if="t" class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3 k64-safe-b" data-qa="shop-table-min-sheet">
      <view class="flex items-center justify-between">
        <view>
          <view class="text-sm font-semibold text-[#F4F6FA]">{{ t.no }} · 编辑桌台人数与低消</view>
          <view class="text-[10px] text-[#8E95A8] mt-0.5">{{ t.area }} · 搭台低消按整桌合计，差额自动补在最后结清子单</view>
        </view>
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" data-qa="shop-table-close" @click="closeOverlay()">✕</view>
      </view>
      <view class="grid grid-cols-5 gap-1.5">
        <view v-for="v in PRESETS" :key="v" class="as-btn py-2 rounded-full font-mono-num text-[11px] text-center" :class="Number(minVal || 0) === v ? 'btn-silver' : 'btn-dark'" :data-qa="'shop-table-min-' + v" @click="minVal = String(v)">{{ v === 0 ? '无' : v }}</view>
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
      <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center" data-qa="shop-table-min-save" @click="saveMin()">保存 {{ t.no }} 设置</view>
      <!-- 0.6.7 一桌一码：这张桌的桌贴码海报（开的是另一个弹层，这一个就关了） -->
      <view class="as-btn w-full py-3 rounded-full btn-dark text-xs text-center" data-qa="shop-table-poster" @click="openTablePosterSheet(t.id)">生成桌贴码</view>
    </view>
  </view>
</template>
