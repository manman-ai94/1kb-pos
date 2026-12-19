<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
// 1.0.4 #4 & 1.0.6 #3 预订管理：日期/桌台/定金直接筛选 + 营销下拉输入筛选（工号/姓名/首拼）+ 客人姓名/手机后4位查找
import { computed, onMounted, ref, watch } from 'vue'
import { me } from '@/utils/session'
import { state as coreState, fmt, showToast } from '../core'
import { buildStaffChoices, filterStaffChoices, pinyinInitials, type StaffChoice } from '../logic/staffSearch'
import { live, arriveReservation, cancelReservationById, editReservationById, refreshReservations, refreshStaff } from '../live'

const state = coreState as any

const filterOpen = ref(false)
const fDate = ref<'all' | 'today' | 'future' | 'overdue'>('all')
const fTable = ref('')
const fStaff = ref('')
const fCustomer = ref('')
const fDeposit = ref<'all' | 'paid' | 'none'>('all')
const staffQuery = ref('')
const showStaffDrop = ref(false)
const editTarget = ref<any>(null)
const cancelTarget = ref<any>(null)
const saving = ref(false)
const canceling = ref(false)

// 编辑表单状态
const editForm = ref({
  id: 0,
  origTable: '',
  table: '',
  name: '',
  guests: 2,
  time: '21:00',
  origStaff: '自来客',
  staff: '自来客',
  phone: '',
  phoneDirty: false,
  phoneTail: '',
  remark: '',
  deposit: 0,
})

const canForfeitDeposit = computed(() => !live.on || !!me.owner || (state.canCash !== false && !!(me.perms as any).canCash))
const staffOptions = computed<string[]>(() => {
  const base = ['自来客', ...(state.staffList || [])]
  if (editForm.value.origStaff && !base.includes(editForm.value.origStaff)) {
    base.push(editForm.value.origStaff)
  }
  return base
})
const availableTables = computed<string[]>(() => {
  const cur = editForm.value.origTable
  const isToday = !editTarget.value || editTarget.value.today !== false
  const sameDayTaken = new Set<string>(
    !isToday && editTarget.value && editTarget.value.date
      ? (state.reservations || [])
          .filter((x: any) => x && x.id !== editTarget.value.id && x.date === editTarget.value.date && x.table)
          .map((x: any) => String(x.table))
      : [],
  )
  const list: string[] = []
  if (cur) list.push(cur)
  ;(state.tables || []).forEach((t: any) => {
    if (!t || !t.id || t.id === cur) return
    if (t.isSubCard || String(t.id).includes('-拼') || String(t.id).includes('-复')) return
    if (isToday) {
      if (t.status === 'empty') list.push(t.id)
    } else if (!sameDayTaken.has(t.id)) {
      list.push(t.id)
    }
  })
  return list
})

const allReservations = computed<any[]>(() => state.reservations || [])
const rsvTableOptions = computed<string[]>(() => {
  const set = new Set<string>()
  ;(state.tables || []).forEach((t: any) => {
    if (!t || !t.id) return
    if (t.isSubCard || String(t.id).includes('-拼') || String(t.id).includes('-复')) return
    set.add(String(t.id))
  })
  allReservations.value.forEach((r: any) => { if (r && r.table) set.add(String(r.table)) })
  return Array.from(set).sort((a, b) => a.localeCompare(b, 'zh-CN', { numeric: true }))
})
const rsvStaffChoices = computed<StaffChoice[]>(() => {
  const base = buildStaffChoices(state.staffOptions || [], state.staffList || [])
  const seen = new Set(base.map((c) => c.name))
  allReservations.value.forEach((r: any) => {
    const nm = r && r.staff ? String(r.staff).trim() : ''
    if (nm && !seen.has(nm)) {
      seen.add(nm)
      base.push({
        code: '历史',
        id: 0,
        name: nm,
        py: pinyinInitials(nm),
      })
    }
  })
  return base
})
const filteredRsvStaffChoices = computed<StaffChoice[]>(() =>
  filterStaffChoices(rsvStaffChoices.value, staffQuery.value),
)
const selectedRsvStaffChoice = computed<StaffChoice | null>(() =>
  fStaff.value ? (rsvStaffChoices.value.find((c) => c.name === fStaff.value) || null) : null,
)
const rsvStaffDisplayText = computed(() => {
  if (showStaffDrop.value) return staffQuery.value
  if (!fStaff.value) return ''
  const hit = selectedRsvStaffChoice.value
  if (!hit) return fStaff.value
  if (hit.isWalkIn) return '000 · 自来客'
  return `${hit.code} · ${hit.name}`
})
function openRsvStaffDrop() {
  if (showStaffDrop.value) return
  showStaffDrop.value = true
  staffQuery.value = ''
}
watch(filterOpen, (open) => {
  if (!open) {
    showStaffDrop.value = false
    staffQuery.value = ''
  }
})
function toggleRsvStaffDrop() {
  if (showStaffDrop.value) {
    showStaffDrop.value = false
    staffQuery.value = ''
  } else {
    openRsvStaffDrop()
  }
}
function onRsvStaffInput(ev: any) {
  showStaffDrop.value = true
  staffQuery.value = String((ev && ev.detail && ev.detail.value) != null ? ev.detail.value : '')
}
function pickRsvStaff(name: string) {
  fStaff.value = name
  staffQuery.value = ''
  showStaffDrop.value = false
}
function onCustomerQueryInput(ev: any) {
  fCustomer.value = String((ev && ev.detail && ev.detail.value) != null ? ev.detail.value : '')
}
const activeFilterCount = computed(() => {
  let n = 0
  if (fDate.value !== 'all') n++
  if (fTable.value) n++
  if (fStaff.value) n++
  if (fCustomer.value.trim()) n++
  if (fDeposit.value !== 'all') n++
  return n
})
const filteredList = computed<any[]>(() => {
  const cq = fCustomer.value.trim().toLowerCase()
  return allReservations.value.filter((r: any) => {
    const isToday = r.today != null ? !!r.today : (!r.overdue && (!r.dateLabel || r.dateLabel === '今晚'))
    if (fDate.value === 'today' && !(isToday && !r.overdue)) return false
    if (fDate.value === 'future' && !(!isToday && !r.overdue)) return false
    if (fDate.value === 'overdue' && !r.overdue) return false
    if (fTable.value && String(r.table || '') !== fTable.value) return false
    if (fStaff.value) {
      const rs = r.staff ? String(r.staff) : '自来客'
      if (rs !== fStaff.value) return false
    }
    if (cq) {
      const nameL = String(r.name || '').toLowerCase()
      // 严守非店主手机号脱敏红线：仅匹配客人姓名或手机号后4位
      const tail = String(r.phoneTail || (r.phone ? String(r.phone).slice(-4) : '')).toLowerCase()
      if (!nameL.includes(cq) && !tail.includes(cq)) return false
    }
    if (fDeposit.value === 'paid' && !(Number(r.deposit) > 0)) return false
    if (fDeposit.value === 'none' && Number(r.deposit) > 0) return false
    return true
  })
})
const DATE_FILTERS: { key: 'all' | 'today' | 'future' | 'overdue'; label: string; qa: string }[] = [
  { key: 'all', label: '全部', qa: 'rsv-filter-all' },
  { key: 'today', label: '今晚', qa: 'rsv-filter-today' },
  { key: 'future', label: '明后天', qa: 'rsv-filter-future' },
  { key: 'overdue', label: '已过期', qa: 'rsv-filter-overdue' },
]
const DEP_FILTERS: { key: 'all' | 'paid' | 'none'; label: string }[] = [
  { key: 'all', label: '全部' },
  { key: 'paid', label: '已收定金' },
  { key: 'none', label: '无定金' },
]
function resetRsvFilters() {
  fDate.value = 'all'
  fTable.value = ''
  fStaff.value = ''
  fCustomer.value = ''
  fDeposit.value = 'all'
  staffQuery.value = ''
  showStaffDrop.value = false
}

function openEditModal(r: any) {
  editTarget.value = r
  const curStaff = r.staff || '自来客'
  editForm.value = {
    id: r.id,
    origTable: r.table || '',
    table: r.table || '',
    name: r.name || '',
    guests: Number(r.guests) || 2,
    time: r.time || '21:00',
    origStaff: curStaff,
    staff: curStaff,
    phone: me.owner && r.phone ? String(r.phone) : '',
    phoneDirty: false,
    phoneTail: r.phoneTail || (r.phone ? String(r.phone).slice(-4) : ''),
    remark: r.remark || '',
    deposit: Number(r.deposit) || 0,
  }
}

function onPhoneInput(e: any) {
  const raw = String((e && e.detail && e.detail.value) != null ? e.detail.value : '')
  editForm.value.phone = raw
  // P2-#1：非店主已有尾号时误点输入再删回空串，不触发清空原 11 位真手机号
  if (!me.owner && editForm.value.phoneTail && raw.trim() === '') {
    editForm.value.phoneDirty = false
  } else {
    editForm.value.phoneDirty = true
  }
}

function stepGuests(delta: number) {
  const next = (Number(editForm.value.guests) || 2) + delta
  editForm.value.guests = Math.max(1, Math.min(99, next))
}

async function saveEdit() {
  if (saving.value || !editTarget.value) return
  const timeTrim = String(editForm.value.time || '').trim()
  if (!/^([01]\d|2[0-3]):[0-5]\d$/.test(timeTrim)) {
    return showToast('到店时间请按 21:30 格式填写', true)
  }
  const rawPhone = String(editForm.value.phone || '').trim()
  if (editForm.value.phoneDirty && rawPhone !== '' && !/^\d+$/.test(rawPhone)) {
    return showToast('手机号请只填数字（11 位或 4 位尾号）', true)
  }
  const digits = rawPhone
  if (editForm.value.phoneDirty && !(digits === '' || /^\d{4}$/.test(digits) || /^1\d{10}$/.test(digits))) {
    return showToast('手机号请填 11 位或 4 位尾号，留空则清空', true)
  }
  const staffChanged = editForm.value.staff !== editForm.value.origStaff
  if (!live.on) {
    const r = editTarget.value
    r.table = editForm.value.table
    r.name = editForm.value.name.trim()
    r.guests = editForm.value.guests
    r.time = timeTrim
    if (staffChanged) r.staff = editForm.value.staff === '自来客' ? '' : editForm.value.staff
    r.remark = editForm.value.remark.trim()
    if (editForm.value.phoneDirty) {
      r.phone = digits
      r.phoneTail = digits.slice(-4)
    }
    editTarget.value = null
    return showToast('预订信息已保存')
  }
  saving.value = true
  try {
    const ok = await editReservationById({
      id: editForm.value.id,
      name: editForm.value.name.trim(),
      updatePhone: editForm.value.phoneDirty,
      phone: editForm.value.phoneDirty ? digits : undefined,
      guests: editForm.value.guests,
      arriveTime: timeTrim,
      updateStaff: staffChanged,
      staffName: staffChanged ? editForm.value.staff : undefined,
      remark: editForm.value.remark.trim(),
      targetTableNo: editForm.value.table !== editForm.value.origTable ? editForm.value.table : undefined,
    })
    if (ok) editTarget.value = null
  } finally {
    saving.value = false
  }
}

function openCancelModal(r: any) {
  cancelTarget.value = r
}

async function confirmCancel(mode: 'refund' | 'forfeit') {
  if (canceling.value || !cancelTarget.value) return
  const r = cancelTarget.value
  canceling.value = true
  try {
    if (!live.on) {
      state.reservations = (state.reservations || []).filter((x: any) => x.id !== r.id)
      showToast(mode === 'forfeit' && r.deposit > 0 ? `${r.table} 已取消预订并没收定金 ${fmt(r.deposit)}` : `${r.table} 已取消预订`)
      cancelTarget.value = null
      return
    }
    await cancelReservationById(r.id, mode)
    cancelTarget.value = null
  } finally {
    canceling.value = false
  }
}

onMounted(() => {
  if (live.on) {
    refreshReservations().catch(() => {})
    refreshStaff().catch(() => {})
  }
})
</script>

<template>
  <view class="flex-1 flex flex-col overflow-hidden fade-in bg-[#09090D]" data-qa="reservations-view">
    <view class="px-5 pt-1 pb-2.5 flex items-center gap-2 border-b border-white/[0.07]" data-qa="reserve-head" style="padding-right:var(--cap-right, 112px)">
      <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" data-qa="reserve-back" @click="state.subScreen = null">‹</view>
      <view class="min-w-0">
        <view class="text-sm font-semibold text-[#F4F6FA]">订台管理 · {{ allReservations.length }} 个预订</view>
        <view class="text-[10px] text-[#8E93A4]">桌台只锁今晚预订 · 点下方条件快速筛选</view>
      </view>
    </view>

    <!-- 1.0.6 #3 筛选区：客人姓名/手机后4位查找 + 日期胶囊 + 营销下拉输入/桌台/定金筛选面板 -->
    <view class="px-4 py-2 border-b border-white/[0.06] shrink-0 space-y-2">
      <view class="rsv-search-box" data-qa="rsv-customer-search">
        <text class="rsv-search-ico">⌕</text>
        <input
          :value="fCustomer"
          class="rsv-search-inp"
          placeholder="搜客人姓名或手机后4位"
          placeholder-style="color:#6E7588;"
          maxlength="24"
          data-qa="rsv-customer-input"
          @input="onCustomerQueryInput"
        />
        <view v-if="fCustomer" class="rsv-search-clr" data-qa="rsv-customer-clear" @click="fCustomer = ''">✕</view>
      </view>

      <view class="flex items-center justify-between gap-2">
        <view class="flex items-center gap-1.5 flex-1 min-w-0 flex-wrap">
          <view
            v-for="df in DATE_FILTERS"
            :key="df.key"
            class="rsv-chip"
            :class="fDate === df.key ? 'rsv-chip-on' : ''"
            :data-qa="df.qa"
            @click="fDate = df.key"
          >{{ df.label }}</view>
        </view>
        <view class="rsv-chip shrink-0" :class="filterOpen || activeFilterCount > 0 ? 'rsv-chip-on' : ''" data-qa="rsv-filter-toggle" @click="filterOpen = !filterOpen">
          筛选{{ activeFilterCount > 0 ? ' (' + activeFilterCount + ')' : '' }} ▾
        </view>
      </view>

      <view v-if="filterOpen" class="p-3 rounded-2xl bg-white/[0.03] border border-white/[0.08] space-y-2.5" data-qa="rsv-filter-panel">
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="no-scrollbar" style="max-height:46vh;">
          <view class="space-y-2.5" style="padding-right:2px;">
            <view class="space-y-1.5">
              <view class="text-[10.5px] text-[#8E95A8]">营销（下拉或输入工号 / 姓名 / 首拼筛选）</view>
              <view class="rsv-dd-box" data-qa="rsv-staff-select" @click="openRsvStaffDrop()">
                <text class="rsv-search-ico">⌕</text>
                <input
                  :value="rsvStaffDisplayText"
                  placeholder="全部营销 · 输入工号或姓名查找"
                  placeholder-style="color:#6E7588;"
                  class="rsv-search-inp font-mono-num"
                  data-qa="rsv-staff-input"
                  @focus="openRsvStaffDrop()"
                  @input="onRsvStaffInput"
                />
                <view v-if="fStaff || staffQuery" class="rsv-search-clr" data-qa="rsv-staff-clear" @click.stop="pickRsvStaff('')">✕</view>
                <text class="rsv-dd-caret" @click.stop="toggleRsvStaffDrop()">{{ showStaffDrop ? '▴' : '▾' }}</text>
              </view>
              <view v-if="showStaffDrop" class="rsv-dd-list" data-qa="rsv-staff-dropdown">
                <view class="rsv-dd-scroll no-scrollbar">
                  <view
                    class="rsv-dd-item"
                    :class="fStaff === '' ? 'rsv-dd-item-on' : ''"
                    data-qa="rsv-staff-opt-all"
                    @click="pickRsvStaff('')"
                  >
                    <text>全部营销</text>
                    <text class="rsv-dd-py">{{ fStaff === '' ? '已选' : '' }}</text>
                  </view>
                  <view v-if="filteredRsvStaffChoices.length === 0" class="rsv-dd-empty">未匹配到对应工号或姓名</view>
                  <view
                    v-for="c in filteredRsvStaffChoices"
                    :key="c.code + '-' + c.name"
                    class="rsv-dd-item"
                    :class="fStaff === c.name ? 'rsv-dd-item-on' : ''"
                    :data-qa="'rsv-staff-opt-' + c.name"
                    @click="pickRsvStaff(c.name)"
                  >
                    <view class="rsv-dd-left">
                      <text class="rsv-dd-code font-mono-num">{{ c.code }}</text>
                      <text>{{ c.isWalkIn ? '自来客（无营销）' : c.name }}</text>
                    </view>
                    <text class="rsv-dd-py font-mono-num">{{ c.py.toUpperCase() }}{{ fStaff === c.name ? ' · 已选' : '' }}</text>
                  </view>
                </view>
              </view>
            </view>
            <view v-if="rsvTableOptions.length" class="space-y-1.5">
              <view class="text-[10.5px] text-[#8E95A8]">桌台</view>
              <view class="flex flex-wrap gap-1.5">
                <view class="rsv-chip" :class="!fTable ? 'rsv-chip-on' : ''" @click="fTable = ''">全部</view>
                <view v-for="tb in rsvTableOptions" :key="'rt-' + tb" class="rsv-chip font-mono-num" :class="fTable === tb ? 'rsv-chip-on' : ''" @click="fTable = fTable === tb ? '' : tb">{{ tb }}</view>
              </view>
            </view>
            <view class="space-y-1.5">
              <view class="text-[10.5px] text-[#8E95A8]">定金</view>
              <view class="flex flex-wrap gap-1.5">
                <view
                  v-for="dp in DEP_FILTERS"
                  :key="dp.key"
                  class="rsv-chip"
                  :class="fDeposit === dp.key ? 'rsv-chip-on' : ''"
                  @click="fDeposit = dp.key"
                >{{ dp.label }}</view>
              </view>
            </view>
          </view>
        </scroll-view>
        <view class="flex items-center justify-end gap-2 pt-1.5 border-t border-white/[0.06]">
          <view v-if="activeFilterCount > 0" class="rsv-chip" @click="resetRsvFilters()">清空筛选</view>
          <view class="rsv-chip rsv-chip-on" @click="filterOpen = false">收起</view>
        </view>
      </view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
      <view class="px-4 py-3 pb-8 space-y-2.5">
        <view v-if="!allReservations.length" class="text-xs text-[#6A6E80] text-center py-8">现在没有预订。点一张空台，在「预订锁台」里接预订</view>
        <view v-else-if="!filteredList.length" class="text-xs text-[#6A6E80] text-center py-8">没有找到匹配的预订记录</view>

        <view v-for="r in filteredList" :key="r.id" class="p-3.5 rounded-2xl card-metal space-y-3" :data-qa="'rsv-card-' + r.id">
          <!-- 重排信息区：大桌号放最左，右侧信息清晰排列，彻底去掉「无定金」 -->
          <view class="flex gap-3" style="align-items:stretch;">
            <view class="rsv-tno-box" :class="r.overdue ? 'rsv-tno-over' : ''">
              <text class="font-display rsv-tno">{{ r.table }}</text>
              <text class="rsv-tdate">{{ r.dateLabel || '今晚' }}</text>
            </view>
            <view class="flex-1 min-w-0 flex flex-col justify-between py-0.5">
              <view class="flex items-center justify-between gap-2">
                <view class="flex items-center gap-1.5 min-w-0">
                  <text class="text-[14px] font-semibold text-[#F4F6FA] truncate">{{ r.name || '预订客人' }}</text>
                  <text class="text-[11px] text-[#9DA4B8] shrink-0 font-mono-num">{{ r.guests }}人</text>
                </view>
                <text v-if="r.deposit > 0" class="rsv-dep-tag font-mono-num">定金 {{ fmt(r.deposit) }}</text>
              </view>
              <view class="flex flex-wrap items-center text-[11px] mt-1" style="column-gap:8px;row-gap:2px;">
                <text class="font-mono-num" :class="r.overdue ? 'text-[#E06478] font-medium' : 'text-[#CFD6E6]'">{{ r.time }} 到店</text>
                <text v-if="r.staff" class="text-[#8E95A8]">营销 {{ r.staff }}</text>
                <text v-if="r.phoneTail" class="font-mono-num text-[#8E95A8]">尾号 {{ r.phoneTail }}</text>
              </view>
              <view v-if="r.remark" class="text-[10.5px] text-[#7D8498] mt-1 truncate">备注：{{ r.remark }}</view>
            </view>
          </view>

          <!-- 操作按钮：到店开台 / 编辑 / 取消预订 -->
          <view class="grid grid-cols-3 gap-2">
            <view class="as-btn py-2 rounded-full btn-vapor text-[11.5px] font-semibold text-center" :data-qa="'rsv-arrive-' + r.id" @click="arriveReservation(r.id)">到店开台</view>
            <view class="as-btn py-2 rounded-full btn-dark text-[11.5px] text-center" :data-qa="'rsv-edit-' + r.id" @click="openEditModal(r)">编辑</view>
            <view class="as-btn py-2 rounded-full rsv-btn-cancel text-[11.5px] text-center" :data-qa="'rsv-cancel-' + r.id" @click="openCancelModal(r)">取消预订</view>
          </view>
        </view>
      </view>
    </scroll-view>

    <!-- 编辑预订弹层 -->
    <view v-if="editTarget" class="rsv-modal-mask" data-qa="rsv-edit-modal">
      <view class="rsv-modal-bg" @touchmove.stop.prevent @click="editTarget = null"></view>
      <view class="rsv-edit-sheet">
        <view class="k63-wb-handle"></view>
        <view class="k63-wb-shead">
          <view>
            <text class="k63-wb-stitle">编辑预订 · {{ editForm.origTable }}</text>
            <text v-if="editForm.deposit > 0" class="ml-2 text-[11px] font-mono-num text-[#CFD6E6]">已收定金 {{ fmt(editForm.deposit) }}（不可改）</text>
          </view>
          <view class="k63-wb-sclose" @click="editTarget = null">✕</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="rsv-edit-scroll no-scrollbar">
          <view class="p-4 space-y-3.5">
            <!-- 换桌 -->
            <view class="space-y-1.5">
              <view class="rsv-lbl">预订桌台</view>
              <view class="flex flex-wrap gap-1.5">
                <view
                  v-for="tno in availableTables"
                  :key="tno"
                  class="rsv-chip font-mono-num"
                  :class="editForm.table === tno ? 'rsv-chip-on' : ''"
                  @click="editForm.table = tno"
                >{{ tno }}</view>
              </view>
            </view>

            <!-- 客人称呼 & 人数 -->
            <view class="grid grid-cols-2 gap-2.5">
              <view class="space-y-1.5">
                <view class="rsv-lbl">客人称呼</view>
                <input v-model="editForm.name" class="rsv-inp" placeholder="如 王先生" placeholder-style="color:#6E7588;" maxlength="32" />
              </view>
              <view class="space-y-1.5">
                <view class="rsv-lbl">到店时间 (HH:mm)</view>
                <input v-model="editForm.time" class="rsv-inp font-mono-num" placeholder="21:30" placeholder-style="color:#6E7588;" maxlength="5" />
              </view>
            </view>

            <view class="grid grid-cols-2 gap-2.5">
              <view class="space-y-1.5">
                <view class="rsv-lbl">预计人数</view>
                <view class="flex items-center gap-2">
                  <view class="rsv-step-btn" @click="stepGuests(-1)">−</view>
                  <text class="flex-1 text-center font-mono-num text-sm text-[#F4F6FA]">{{ editForm.guests }} 人</text>
                  <view class="rsv-step-btn" @click="stepGuests(1)">+</view>
                </view>
              </view>
              <view class="space-y-1.5">
                <view class="rsv-lbl">客人手机号（11位或后4位）</view>
                <input
                  :value="editForm.phone"
                  class="rsv-inp font-mono-num"
                  type="number"
                  maxlength="11"
                  :placeholder="editForm.phoneTail ? '已留尾号 ' + editForm.phoneTail + '，不改留空' : '选填 11位或4位尾号'"
                  placeholder-style="color:#6E7588;"
                  @input="onPhoneInput"
                />
              </view>
            </view>

            <!-- 营销归属 -->
            <view class="space-y-1.5">
              <view class="rsv-lbl">营销归属</view>
              <view class="flex flex-wrap gap-1.5">
                <view
                  v-for="sn in staffOptions"
                  :key="sn"
                  class="rsv-chip"
                  :class="editForm.staff === sn ? 'rsv-chip-on' : ''"
                  @click="editForm.staff = sn"
                >{{ sn }}</view>
              </view>
            </view>

            <!-- 备注 -->
            <view class="space-y-1.5">
              <view class="rsv-lbl">备注</view>
              <input v-model="editForm.remark" class="rsv-inp" placeholder="如 生日布场 / 靠窗卡座" placeholder-style="color:#6E7588;" maxlength="120" />
            </view>
          </view>
        </scroll-view>
        <view class="k63-wb-sfoot">
          <view class="grid grid-cols-2 gap-2.5">
            <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center" @click="editTarget = null">取消</view>
            <view class="as-btn py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" :class="saving ? 'opacity-50' : ''" data-qa="rsv-edit-save" @click="saveEdit()">{{ saving ? '保存中...' : '保存修改' }}</view>
          </view>
        </view>
      </view>
    </view>

    <!-- 取消预订确认弹窗 -->
    <view v-if="cancelTarget" class="rsv-confirm-mask" data-qa="rsv-cancel-modal">
      <view class="rsv-modal-bg" @touchmove.stop.prevent @click="cancelTarget = null"></view>
      <view class="rsv-confirm-box">
        <view class="text-sm font-semibold text-[#F4F6FA]">确认取消 {{ cancelTarget.table }} 的预订？</view>
        <view class="p-3 rounded-xl bg-white/[0.04] border border-white/[0.08] space-y-1 text-xs">
          <view class="text-[#F4F6FA] font-medium">{{ cancelTarget.name || '预订客人' }} · {{ cancelTarget.guests }}人 · {{ cancelTarget.dateLabel }} {{ cancelTarget.time }}</view>
          <view v-if="cancelTarget.staff" class="text-[11px] text-[#8E95A8]">营销：{{ cancelTarget.staff }}</view>
          <view v-if="cancelTarget.deposit > 0" class="font-mono-num font-medium" style="color:#F08093;">已收定金：{{ fmt(cancelTarget.deposit) }}</view>
        </view>

        <!-- 无定金：直接二次确认取消 -->
        <template v-if="!(cancelTarget.deposit > 0)">
          <view class="text-[11px] text-[#9DA4B8]">取消后该桌台将立即释放为空闲桌，不可恢复。</view>
          <view class="grid grid-cols-2 gap-2 pt-1">
            <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center" @click="cancelTarget = null">再想想</view>
            <view class="as-btn py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" :class="canceling ? 'opacity-50' : ''" data-qa="rsv-cancel-ok" @click="confirmCancel('refund')">确认取消</view>
          </view>
        </template>

        <!-- 有定金：明选退还定金（不动账需人工退）或没收定金（计入今日实收） -->
        <template v-else>
          <view class="text-[11px] text-[#9DA4B8] leading-relaxed">
            请选择定金处理方式：选择「退还定金」后系统释台不动账，请人工将 {{ fmt(cancelTarget.deposit) }} 退还客人；选择「没收定金」将把定金计入今日实收。
          </view>
          <view class="space-y-2 pt-1">
            <view class="as-btn w-full py-2.5 rounded-full btn-dark text-xs font-medium text-center" :class="canceling ? 'opacity-50' : ''" data-qa="rsv-cancel-refund" @click="confirmCancel('refund')">退还定金并取消（人工退 {{ fmt(cancelTarget.deposit) }}）</view>
            <view v-if="canForfeitDeposit" class="as-btn w-full py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" :class="canceling ? 'opacity-50' : ''" data-qa="rsv-cancel-forfeit" @click="confirmCancel('forfeit')">没收定金并取消（计入今日实收）</view>
            <view class="as-btn w-full py-2 rounded-full text-[11.5px] text-[#8E95A8] text-center" @click="cancelTarget = null">暂不取消</view>
          </view>
        </template>
      </view>
    </view>
  </view>
</template>

<style scoped>
.rsv-search-box {
  height: 38px;
  padding: 0 12px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.055);
  border: 0.5px solid rgba(255, 255, 255, 0.10);
  display: flex;
  align-items: center;
  gap: 8px;
}
.rsv-search-ico {
  font-size: 14px;
  color: #7D8498;
  flex-shrink: 0;
}
.rsv-search-inp {
  flex: 1;
  min-width: 0;
  font-size: 12.5px;
  color: #F4F6FA;
}
.rsv-search-clr {
  width: 20px;
  height: 20px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.12);
  color: #CFD6E6;
  font-size: 10px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.rsv-tno-box {
  min-width: 66px;
  padding: 8px 8px;
  border-radius: 14px;
  background: linear-gradient(165deg, rgba(207, 214, 230, 0.13) 0%, rgba(255, 255, 255, 0.03) 100%);
  border: 0.5px solid rgba(207, 214, 230, 0.24);
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  flex-shrink: 0;
}
.rsv-tno-over {
  background: linear-gradient(165deg, rgba(196, 37, 61, 0.22) 0%, rgba(196, 37, 61, 0.06) 100%);
  border-color: rgba(224, 100, 120, 0.44);
}
.rsv-tno {
  font-size: 22px;
  font-weight: 700;
  color: #F4F6FA;
  line-height: 1.1;
}
.rsv-tdate {
  font-size: 10px;
  color: #9DA4B8;
}
.rsv-dep-tag {
  padding: 2px 7px;
  border-radius: 999px;
  background: rgba(196, 37, 61, 0.18);
  border: 0.5px solid rgba(224, 100, 120, 0.36);
  color: #F4A3B1;
  font-size: 11px;
  font-weight: 500;
  white-space: nowrap;
  flex-shrink: 0;
}
.rsv-btn-cancel {
  background: rgba(196, 37, 61, 0.14);
  border: 0.5px solid rgba(224, 100, 120, 0.36);
  color: #F08093;
}
.rsv-modal-mask {
  position: fixed;
  inset: 0;
  z-index: 70;
  display: flex;
  flex-direction: column;
  justify-content: flex-end;
}
.rsv-confirm-mask {
  position: fixed;
  inset: 0;
  z-index: 80;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
}
.rsv-modal-bg {
  position: absolute;
  inset: 0;
  background: rgba(0, 0, 0, 0.80);
}
.rsv-edit-sheet {
  position: relative;
  z-index: 1;
  height: 76vh;
  max-height: 76vh;
  border-radius: 24px 24px 0 0;
  background: linear-gradient(180deg, #13131B 0%, #0A0A0F 100%);
  border-top: 0.5px solid rgba(255, 255, 255, 0.14);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  box-sizing: border-box;
}
.rsv-edit-scroll {
  flex: 1;
  height: 0;
  min-height: 0;
}
.rsv-confirm-box {
  position: relative;
  z-index: 1;
  width: 100%;
  max-width: 320px;
  border-radius: 22px;
  background: #13131B;
  border: 0.5px solid rgba(255, 255, 255, 0.14);
  padding: 20px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.rsv-lbl {
  font-size: 11px;
  color: #8E95A8;
}
.rsv-inp {
  height: 38px;
  padding: 0 11px;
  border-radius: 11px;
  background: rgba(255, 255, 255, 0.055);
  border: 0.5px solid rgba(255, 255, 255, 0.10);
  font-size: 12.5px;
  color: #F4F6FA;
}
.rsv-step-btn {
  width: 34px;
  height: 34px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.07);
  border: 0.5px solid rgba(255, 255, 255, 0.12);
  color: #F4F6FA;
  font-size: 16px;
  display: flex;
  align-items: center;
  justify-content: center;
}
.rsv-chip {
  padding: 6px 11px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.055);
  border: 0.5px solid rgba(255, 255, 255, 0.10);
  color: #CFD6E6;
  font-size: 11.5px;
}
.rsv-chip-on {
  background: rgba(196, 37, 61, 0.24);
  border-color: rgba(224, 100, 120, 0.56);
  color: #FFF5F7;
  font-weight: 600;
}
.rsv-dd-box {
  height: 36px;
  padding: 0 10px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.055);
  border: 0.5px solid rgba(229, 235, 247, 0.16);
  display: flex;
  align-items: center;
  gap: 6px;
}
.rsv-dd-caret {
  font-size: 10px;
  color: #8E95A8;
  padding: 2px 2px 2px 4px;
  flex-shrink: 0;
}
.rsv-dd-list {
  margin-top: 4px;
  border-radius: 12px;
  background: #171923;
  border: 0.5px solid rgba(255, 255, 255, 0.14);
  overflow: hidden;
}
.rsv-dd-scroll {
  /* 随外层 scroll-view 流式展开，避免 iOS / Skyline 嵌套滚动抢手势 */
}
.rsv-dd-empty {
  padding: 12px;
  text-align: center;
  font-size: 11px;
  color: #6E768A;
}
.rsv-dd-item {
  padding: 9px 12px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  color: #DCE2EE;
  border-bottom: 0.5px solid rgba(255, 255, 255, 0.05);
}
.rsv-dd-item-on {
  background: rgba(196, 37, 61, 0.20);
  color: #FFFFFF;
}
.rsv-dd-left {
  display: flex;
  align-items: center;
  gap: 8px;
}
.rsv-dd-code {
  font-size: 10px;
  color: #9DA5B8;
  background: rgba(255, 255, 255, 0.07);
  padding: 1.5px 6px;
  border-radius: 4px;
}
.rsv-dd-py {
  font-size: 10px;
  color: #757D92;
  letter-spacing: 0.04em;
}
</style>
