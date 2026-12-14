<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.7.0 #2 预订锁台面板：不显示定金，展示顾客信息 / 可更改开台营销 / 低消 / 可编辑备注 + 转预订按钮
import { computed, ref, watch } from 'vue'
import { state as coreState, fmt, closeOverlay } from '../core'
import { arriveReservedTable, cancelReservation, updateReservationInfo, openReserveMovePicker } from '../logic/tables'
import { buildStaffChoices, filterStaffChoices, type StaffChoice } from '../logic/staffSearch'

const props = defineProps<{ tid: string }>()
const state = coreState as any

const t = computed(() => state.tables.find((x: any) => x.id === props.tid))
const staffChoices = computed<StaffChoice[]>(() => buildStaffChoices(state.staffOptions || [], state.staffList || []))

const editStaff = ref<string>('自来客')
const editRemark = ref<string>('')
const staffQuery = ref<string>('')
const showStaffDrop = ref<boolean>(false)
const showCancelCfm = ref<boolean>(false)

watch(
  () => t.value && [t.value.id, t.value.staff, t.value.remark],
  () => {
    if (!t.value) return
    editStaff.value = t.value.staff || '自来客'
    editRemark.value = t.value.remark || ''
    staffQuery.value = ''
    showStaffDrop.value = false
  },
  { immediate: true }
)

const filteredStaff = computed<StaffChoice[]>(() => filterStaffChoices(staffChoices.value, staffQuery.value))
const selectedChoice = computed<StaffChoice | null>(() => staffChoices.value.find((c) => c.name === editStaff.value) || null)
const staffDisplayText = computed(() => {
  if (showStaffDrop.value) return staffQuery.value
  const hit = selectedChoice.value
  if (!hit || hit.isWalkIn) return '自来客'
  return `${hit.code} · ${hit.name}`
})

const dirty = computed(() => {
  if (!t.value) return false
  const origStaff = t.value.staff || '自来客'
  const origRemark = t.value.remark || ''
  return editStaff.value !== origStaff || editRemark.value.trim() !== origRemark.trim()
})

function openDrop() {
  showStaffDrop.value = true
  staffQuery.value = ''
}
function toggleDrop() {
  if (showStaffDrop.value) { showStaffDrop.value = false; staffQuery.value = '' }
  else openDrop()
}
function onSearch(ev: any) {
  showStaffDrop.value = true
  staffQuery.value = (ev && ev.detail && ev.detail.value) || ''
}
function pickStaff(c: StaffChoice) {
  editStaff.value = c.name
  staffQuery.value = ''
  showStaffDrop.value = false
}
function saveReserveEdit() {
  if (!t.value) return
  updateReservationInfo(props.tid, editStaff.value, editRemark.value)
}
</script>

<template>
  <view v-if="t" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3.5">
      <view class="flex items-center justify-between gap-2">
        <view class="k63-op-head-l">
          <view class="k63-op-back" data-qa="res-back" @click="closeOverlay()">‹</view>
          <view class="min-w-0">
            <view class="font-display text-lg font-semibold">{{ t.id }} 预订锁台</view>
            <view class="text-xs text-[#8E93A4] mt-0.5 truncate">{{ t.area }} · 预计 {{ t.reserveTime }} 到店</view>
          </view>
        </view>
      </view>

      <!-- 核心预订信息卡：顾客信息 / 开台营销（可更改）/ 低消 / 备注（零定金展示） -->
      <view class="k63-res-card">
        <view class="k63-res-row">
          <text class="k63-res-k">顾客信息</text>
          <text class="k63-res-v font-medium truncate">{{ t.reserveName || '预订客人' }} · {{ t.guests || 2 }}位</text>
        </view>

        <view class="k63-op-row-col">
          <view class="k63-op-row-main">
            <text class="k63-res-k">开台营销</text>
            <view class="k63-op-select" @click="openDrop()">
              <text class="k63-op-sico">⌕</text>
              <input
                :value="staffDisplayText"
                placeholder="搜工号 / 首拼更改营销"
                placeholder-style="color:#5E667A"
                class="k63-op-sinput font-mono-num"
                data-qa="res-staff-input"
                @focus="openDrop()"
                @input="onSearch"
              />
              <text class="k63-op-caret" @click.stop="toggleDrop()">{{ showStaffDrop ? '▴' : '▾' }}</text>
            </view>
          </view>
          <view v-if="showStaffDrop" class="k63-op-dd">
            <view class="k63-op-dd-scroll no-scrollbar">
              <view v-if="filteredStaff.length === 0" class="k63-op-dd-empty">未匹配到对应工号或首拼</view>
              <view
                v-for="c in filteredStaff"
                :key="c.code + '-' + c.name"
                class="k63-op-dd-item"
                :class="editStaff === c.name ? 'k63-op-dd-sel' : ''"
                @click="pickStaff(c)"
              >
                <view class="k63-op-dd-left">
                  <text class="k63-op-dd-code font-mono-num">{{ c.code }}</text>
                  <text>{{ c.isWalkIn ? '自来客（无营销）' : c.name }}</text>
                </view>
                <text class="k63-op-dd-py font-mono-num">{{ c.py.toUpperCase() }}</text>
              </view>
            </view>
          </view>
        </view>

        <view class="k63-res-row">
          <text class="k63-res-k">低消</text>
          <text class="k63-res-v font-mono-num">{{ t.minSpend > 0 ? fmt(t.minSpend) : '无低消' }}</text>
        </view>

        <view class="k63-res-row k63-res-row-last">
          <text class="k63-res-k">备注</text>
          <input
            :value="editRemark"
            placeholder="填写客人偏好或留台备注"
            placeholder-style="color:#5E667A"
            :maxlength="60"
            class="k63-res-in"
            data-qa="res-remark-input"
            @input="editRemark = ($event as any).detail.value"
          />
        </view>
      </view>

      <view v-if="dirty" class="as-btn k63-res-btn-save" data-qa="res-save-btn" @click="saveReserveEdit()">保存预订修改</view>

      <view class="as-btn w-full py-3.5 rounded-full btn-vapor text-sm text-center" data-qa="res-arrive-btn" @click="arriveReservedTable(tid)">客人到店 · 立即开台</view>

      <view class="grid grid-cols-2 gap-2">
        <view class="as-btn k63-res-btn-move" data-qa="res-move-btn-bottom" @click="openReserveMovePicker(tid)">转预订换桌</view>
        <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#E06478]" data-qa="res-cancel-btn" @click="showCancelCfm = true">取消预订释台</view>
      </view>

      <!-- P1-12：取消预订二次确认（含定金展示与退还/没收双选项，防止误点直接释台丢定金） -->
      <view v-if="showCancelCfm" class="k63-cfm-mask">
        <view class="absolute inset-0 bg-black/80" @click="showCancelCfm = false"></view>
        <view class="k63-cfm-card">
          <view class="text-sm font-semibold text-[#F3F4F8]">确认取消 {{ tid }} 预订？</view>
          <view class="text-xs text-[#8E93A4]">
            {{ t.deposit > 0 ? ('该预订已预收定金 ' + fmt(t.deposit) + '，请选择退还定金释台或按爽约没收定金。') : ('取消后将立即释放 ' + tid + ' 桌台，可供其他客人开台。') }}
          </view>
          <view v-if="t.deposit > 0" class="space-y-2">
            <view class="as-btn w-full py-2.5 rounded-full btn-silver text-xs text-center" data-qa="res-cancel-refund" @click="showCancelCfm = false; cancelReservation(tid, 'refund')">退定金 {{ fmt(t.deposit) }} 并释台</view>
            <view class="as-btn w-full py-2.5 rounded-full btn-vapor text-xs text-center" data-qa="res-cancel-forfeit" @click="showCancelCfm = false; cancelReservation(tid, 'forfeit')">爽约没收 {{ fmt(t.deposit) }} 计入实收</view>
            <view class="as-btn w-full py-2 rounded-full btn-dark text-xs text-center" @click="showCancelCfm = false">再想想</view>
          </view>
          <view v-else class="k63-pay-grid2">
            <view class="as-btn k63-pay-sub" @click="showCancelCfm = false">再想想</view>
            <view class="as-btn k63-pay-wx" data-qa="res-cancel-confirm" @click="showCancelCfm = false; cancelReservation(tid, 'refund')">确认释台</view>
          </view>
        </view>
      </view>
    </view>
  </view>
</template>
