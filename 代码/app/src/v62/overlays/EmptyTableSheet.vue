<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.3 空台开台面板（版本 ② 瑞士账本 · 0.5px 发丝线精奢表单）：
// 1. 营销支持工号 / 姓名首拼搜索下拉框选择，默认「自来客」，且可按「开台类型」设置默认营销；
// 2. 新增「客人名字」输入（尾号查到存酒自动带出名字，开台/预订通用）；
// 3. 底部固定左下角「预订」、右下角绯烟红「开台」。
import { live, todayStr } from '../live'
import { computed, ref } from 'vue'
import { state as coreState, closeOverlay, openOverlay, fmt, showToast } from '../core'
import { matchOpenTail, lockerKeyOf, confirmOpenTable, createReservation, saveOpenTableEdit, openTableDetail, openReopenTableModal } from '../logic/tables'
import {
  OPEN_TYPES,
  STAFF_CURRENT_TOKEN,
  buildStaffChoices,
  filterStaffChoices,
  loadOpenTypeDefaults,
  saveOpenTypeDefaults,
  resolveDefaultStaffForType,
  type OpenTypeId,
  type StaffChoice,
} from '../logic/staffSearch'

const props = defineProps<{ tid: string }>()
const state = coreState as any

const t = computed(() => state.tables.find((x: any) => x.id === props.tid))
const f = computed(() => state.openForm)

const typeDefaults = ref<Record<OpenTypeId, string>>(loadOpenTypeDefaults())
const staffChoices = computed<StaffChoice[]>(() => buildStaffChoices(state.staffOptions || [], state.staffList || []))
const filteredStaff = computed<StaffChoice[]>(() => filterStaffChoices(staffChoices.value, f.value.staffQuery || ''))

const selectedStaffChoice = computed<StaffChoice | null>(() => {
  const cur = String(f.value.staff || '自来客')
  return staffChoices.value.find((c) => c.name === cur) || null
})

const staffDisplayText = computed(() => {
  if (f.value.showStaffDrop) return f.value.staffQuery || ''
  const hit = selectedStaffChoice.value
  if (!hit || hit.isWalkIn) return '自来客'
  return `${hit.code} · ${hit.name}`
})

function selectOpenType(id: OpenTypeId) {
  state.openForm.openType = id
  const nextStaff = resolveDefaultStaffForType(id, typeDefaults.value, state.currentStaff, staffChoices.value)
  state.openForm.staff = nextStaff
  state.openForm.staffQuery = ''
  state.openForm.showStaffDrop = false
}

function openStaffDropdown() {
  state.openForm.showStaffDrop = true
  state.openForm.staffQuery = ''
}

function toggleStaffDropdown() {
  if (state.openForm.showStaffDrop) {
    state.openForm.showStaffDrop = false
    state.openForm.staffQuery = ''
  } else {
    openStaffDropdown()
  }
}

function onStaffSearchInput(ev: any) {
  state.openForm.showStaffDrop = true
  state.openForm.staffQuery = (ev && ev.detail && ev.detail.value) || ''
}

function pickStaff(c: StaffChoice) {
  state.openForm.staff = c.name
  state.openForm.staffQuery = ''
  state.openForm.showStaffDrop = false
}

// 为某个开台类型循环/设置默认营销（自来客 -> 当前操作人 -> 店内各位员工）
const cfgOptions = computed<string[]>(() => [
  '自来客',
  STAFF_CURRENT_TOKEN,
  ...staffChoices.value.filter((c) => !c.isWalkIn).map((c) => c.name),
])

function cfgRuleLabel(rule: string): string {
  if (!rule || rule === '自来客') return '自来客'
  if (rule === STAFF_CURRENT_TOKEN) return '当前操作人'
  const hit = staffChoices.value.find((c) => c.name === rule)
  return hit ? `${hit.code} · ${hit.name}` : rule
}

function cycleTypeDefault(typeId: OpenTypeId) {
  const list = cfgOptions.value
  const cur = typeDefaults.value[typeId] || '自来客'
  const idx = list.indexOf(cur)
  const next = list[(idx + 1) % list.length]
  const updated = { ...typeDefaults.value, [typeId]: next }
  typeDefaults.value = updated
  saveOpenTypeDefaults(updated)
  if (state.openForm.openType === typeId) {
    state.openForm.staff = resolveDefaultStaffForType(typeId, updated, state.currentStaff, staffChoices.value)
  }
  const tp = OPEN_TYPES.find((x) => x.id === typeId)
  showToast(`${tp ? tp.label : ''}默认营销已设为「${cfgRuleLabel(next)}」`)
}

function onReserveBtnTap() {
  if (!state.openForm.showReserve) {
    state.openForm.showReserve = true
    state.openForm.showStaffDrop = false
    state.openForm.showTypeCfg = false
    if (!state.openForm.reserveTime) state.openForm.reserveTime = '21:00'
    return
  }
  createReservation(props.tid)
}

const reserveDateText = computed(() => {
  const d = f.value.reserveDate
  if (!d || d === todayStr()) return '今晚'
  return String(d).slice(5).replace('-', '月') + '日'
})

const matchedLockers = computed<any[]>(() => Array.isArray(f.value.matchedLockers) ? f.value.matchedLockers : (f.value.matchedLocker ? [f.value.matchedLocker] : []))
const availLockers = computed<any[]>(() => matchedLockers.value.filter((l: any) => l && !l.inUseTable))
const takeOutSet = computed(() => new Set<string>(Array.isArray(f.value.takeOutSlots) ? f.value.takeOutSlots : []))
const allTakenSelected = computed(() => availLockers.value.length > 0 && availLockers.value.every((l: any) => takeOutSet.value.has(lockerKeyOf(l))))

function inferWineCategory(l: any): string {
  if (l && l.category) return String(l.category)
  const name = String((l && l.wine) || '')
  if (/啤酒|精酿|科罗娜|1664|福佳|百威|喜力/.test(name)) return '啤酒'
  if (/红酒|干红|白葡|起泡|香槟|桃红/.test(name)) return '红酒'
  if (/清酒|烧酒|梅酒/.test(name)) return '清酒'
  return '洋酒'
}

function formatRemainBottle(remain: any): string {
  const n = Number(remain)
  if (!Number.isFinite(n) || n <= 0) return '0.1支'
  if (n >= 10) return '1支'
  return (n / 10).toFixed(1) + '支'
}

interface WineRow {
  key: string
  wine: string
  cat: string
  remainText: string
  expireDays: number | null
  inUse: boolean
  bottles: any[]
  maxQty: number
}

// 同款同余量存酒合并为一行（按到期日先近后远 FIFO 出库），每行右侧支持数量加减
const wineRows = computed<WineRow[]>(() => {
  const map: Record<string, WineRow> = {}
  const list: WineRow[] = []
  matchedLockers.value.forEach((l: any) => {
    if (!l) return
    const inUse = !!l.inUseTable
    const wine = String(l.wine || '存酒')
    const remain = Number(l.remain) || 0
    const key = `${wine}|${remain}|${inUse ? 'used' : 'avail'}`
    if (!map[key]) {
      const row: WineRow = {
        key,
        wine,
        cat: inferWineCategory(l),
        remainText: formatRemainBottle(remain),
        expireDays: l.expireDays != null ? Number(l.expireDays) : null,
        inUse,
        bottles: [],
        maxQty: 0,
      }
      map[key] = row
      list.push(row)
    }
    const row = map[key]
    row.bottles.push(l)
    if (l.expireDays != null && (row.expireDays == null || Number(l.expireDays) < row.expireDays)) {
      row.expireDays = Number(l.expireDays)
    }
  })
  list.forEach((row) => {
    row.bottles.sort((a: any, b: any) => (Number(a.expireDays) || 9999) - (Number(b.expireDays) || 9999))
    row.maxQty = row.inUse ? 0 : row.bottles.length
  })
  return list
})

function rowSelectedQty(row: WineRow): number {
  let c = 0
  row.bottles.forEach((b: any) => { if (takeOutSet.value.has(lockerKeyOf(b))) c++ })
  return c
}

function stepWineQty(row: WineRow, delta: number) {
  if (row.inUse || row.maxQty <= 0) return
  const cur = rowSelectedQty(row)
  const next = Math.max(0, Math.min(row.maxQty, cur + delta))
  if (next === cur) return
  const rowKeys = new Set(row.bottles.map((b: any) => lockerKeyOf(b)))
  const rest = (Array.isArray(state.openForm.takeOutSlots) ? state.openForm.takeOutSlots : []).filter((k: string) => !rowKeys.has(k))
  const picked = row.bottles.slice(0, next).map((b: any) => lockerKeyOf(b))
  const merged = [...rest, ...picked]
  state.openForm.takeOutSlots = merged
  state.openForm.takeOutLocker = merged.length > 0
}

function toggleTakeAll() {
  if (!availLockers.value.length) return
  if (allTakenSelected.value) {
    state.openForm.takeOutSlots = []
    state.openForm.takeOutLocker = false
  } else {
    state.openForm.takeOutSlots = availLockers.value.map((l: any) => lockerKeyOf(l))
    state.openForm.takeOutLocker = true
  }
}
function onBackTap() {
  if (f.value && f.value.editMode) {
    state.activeTableId = props.tid
    openOverlay('TableDetailSheet', {})
    return
  }
  closeOverlay()
}
</script>

<template>
  <view v-if="t" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="onBackTap()"></view>
    <view class="relative sheet-up k63-op-sheet k63-op-compact flex flex-col overflow-hidden">
      <view class="k63-op-top-pin">
        <view class="k63-op-grabber"></view>
        <!-- 0.7.0 #3 返回键置顶左上角 + 紧凑顶栏（支持编辑已开台信息模式 #16） -->
        <view class="k63-op-head">
          <view class="k63-op-head-l">
            <view class="k63-op-back" data-qa="open-back-btn" @click="onBackTap()">‹</view>
            <view class="min-w-0">
              <text class="k63-op-tid font-display">{{ f.editMode ? '编辑 ' + t.id : t.id }}</text>
              <view class="k63-op-sub font-mono-num">{{ t.area }} · {{ t.seats }}座{{ t.minSpend > 0 ? ' · 低消 ' + fmt(t.minSpend) : '' }}</view>
            </view>
          </view>
          <view v-if="!f.editMode" class="k63-td-top-btn" data-qa="empty-reopen-btn" @click="openReopenTableModal(t.id)">复台</view>
        </view>
      </view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="k63-op-body-scroll no-scrollbar">
        <view class="k63-op-body-in">

        <!-- 第 1 行：开台类型 + 按类型设置默认营销（编辑已开台时不显示） -->
        <view v-if="!f.editMode" class="k63-op-row-col">
          <view class="k63-op-row-main">
            <view class="flex items-center gap-2 shrink-0">
              <text class="k63-op-k">开台类型</text>
              <text class="k63-op-link" @click="state.openForm.showTypeCfg = !state.openForm.showTypeCfg">{{ f.showTypeCfg ? '收起' : '设默认' }}</text>
            </view>
            <view class="k63-op-types">
              <view
                v-for="tp in OPEN_TYPES"
                :key="tp.id"
                class="k63-op-type-btn"
                :class="f.openType === tp.id ? 'k63-op-type-on' : ''"
                @click="selectOpenType(tp.id)"
              >{{ tp.label }}</view>
            </view>
          </view>
          <!-- 按开台类型自定义默认营销 -->
          <view v-if="f.showTypeCfg" class="k63-op-cfg-box">
            <view class="k63-op-cfg-tip">点击各开台类型右侧可切换默认营销（自动保存）</view>
            <view v-for="tp in OPEN_TYPES" :key="tp.id" class="k63-op-cfg-row" @click="cycleTypeDefault(tp.id)">
              <text class="k63-op-cfg-k">{{ tp.label }}</text>
              <text class="k63-op-cfg-v font-mono-num">{{ cfgRuleLabel(typeDefaults[tp.id]) }} ›</text>
            </view>
          </view>
        </view>

        <!-- 第 2 行：营销归属（工号 / 首拼搜索 + 下拉框选择） -->
        <view class="k63-op-row-col">
          <view class="k63-op-row-main">
            <text class="k63-op-k shrink-0">营销归属</text>
            <view class="k63-op-select" @click="openStaffDropdown()">
              <text class="k63-op-sico">⌕</text>
              <input
                :value="staffDisplayText"
                placeholder="搜工号 / 首拼（如 001、lx）"
                placeholder-style="color:#5E667A"
                class="k63-op-sinput font-mono-num"
                @focus="openStaffDropdown()"
                @input="onStaffSearchInput"
              />
              <text class="k63-op-caret" @click.stop="toggleStaffDropdown()">{{ f.showStaffDrop ? '▴' : '▾' }}</text>
            </view>
          </view>
          <!-- 搜索下拉框（普通 view 滚动，严禁在 scroll-view 里嵌套 scroll-view） -->
          <view v-if="f.showStaffDrop" class="k63-op-dd">
            <view class="k63-op-dd-scroll no-scrollbar">
              <view v-if="filteredStaff.length === 0" class="k63-op-dd-empty">未匹配到对应工号或首拼</view>
              <view
                v-for="c in filteredStaff"
                :key="c.code + '-' + c.name"
                class="k63-op-dd-item"
                :class="f.staff === c.name ? 'k63-op-dd-sel' : ''"
                @click="pickStaff(c)"
              >
                <view class="k63-op-dd-left">
                  <text class="k63-op-dd-code font-mono-num">{{ c.code }}</text>
                  <text>{{ c.isWalkIn ? '自来客（无营销）' : c.name }}</text>
                </view>
                <text class="k63-op-dd-py font-mono-num">{{ c.py.toUpperCase() }}{{ f.staff === c.name ? ' · 已选' : '' }}</text>
              </view>
            </view>
          </view>
        </view>

        <!-- 第 3 行：客人名字 -->
        <view class="k63-op-row">
          <text class="k63-op-k shrink-0">客人名字</text>
          <input
            :value="f.customerName"
            placeholder="输入称呼（选填，预订必填）"
            placeholder-style="color:#5E667A"
            :maxlength="16"
            class="k63-op-in"
            @input="state.openForm.customerName = ($event as any).detail.value"
          />
        </view>

          <!-- 第 4 行：客户手机号（自动查全部存酒 · 滑动查看 · 分别取出 + 顶部一键取出） -->
          <view class="k63-op-row-col">
            <view class="k63-op-row-main">
              <view class="flex items-center gap-2 shrink-0">
                <text class="k63-op-k">客户手机号</text>
                <text v-if="!live.on" class="k63-op-link" @click="matchOpenTail(tid, '13800138842')">试填 8842</text>
              </view>
              <input
                type="number"
                :value="f.phone != null ? f.phone : f.tail"
                placeholder="输入手机号或后 4 位 · 查存酒"
                placeholder-style="color:#5E667A"
                :maxlength="11"
                class="k63-op-in font-mono-num"
                @input="matchOpenTail(tid, ($event as any).detail.value)"
              />
            </view>
            <!-- 客户存酒情况面板：单行极简，最多可视 4 种不同酒水，多于 4 种可滑动查看；名称右边紧跟支数，右侧数量加减 -->
            <view v-if="wineRows.length > 0" class="k63-op-wine-box">
              <view class="k63-op-wine-head">
                <text class="k63-op-wine-htitle font-mono-num">客户存酒 · 共 {{ matchedLockers.length }} 支{{ wineRows.length > 4 ? ' · 可滑动' : '' }}</text>
                <view
                  v-if="availLockers.length > 0"
                  class="k63-op-wine-all"
                  :class="allTakenSelected ? 'k63-op-wine-all-on' : ''"
                  data-qa="open-take-all-wine"
                  @click="toggleTakeAll()"
                >{{ allTakenSelected ? '已选全部 (' + availLockers.length + ')' : '一键取出' }}</view>
                <text v-else class="k63-op-wine-used">均在饮用</text>
              </view>
              <view class="k63-op-wine-list no-scrollbar">
                <view v-for="(row, ridx) in wineRows" :key="row.key" class="k63-op-wine-item">
                  <view class="k63-op-wine-main">
                    <text class="k63-op-locker-title truncate">{{ row.wine }}</text>
                    <text class="k63-op-wine-qty font-mono-num">{{ row.remainText }}{{ row.bottles.length > 1 ? '×' + row.bottles.length : '' }}</text>
                  </view>
                  <view v-if="!row.inUse" class="k63-op-wstep">
                    <view
                      class="k63-op-wstep-btn font-mono-num"
                      :class="rowSelectedQty(row) <= 0 ? 'k63-op-wstep-dim' : ''"
                      :data-qa="'open-wine-minus-' + ridx"
                      @click="stepWineQty(row, -1)"
                    >−</view>
                    <text
                      class="k63-op-wstep-val font-mono-num"
                      :class="rowSelectedQty(row) > 0 ? 'k63-op-wstep-on' : ''"
                    >{{ rowSelectedQty(row) }}</text>
                    <view
                      class="k63-op-wstep-btn font-mono-num"
                      :class="rowSelectedQty(row) >= row.maxQty ? 'k63-op-wstep-dim' : 'k63-op-wstep-plus'"
                      :data-qa="'open-wine-plus-' + ridx"
                      @click="stepWineQty(row, 1)"
                    >+</view>
                  </view>
                  <text v-else class="k63-op-wine-used">饮用中</text>
                </view>
              </view>
            </view>
          </view>

          <!-- 第 5 行：人数 | 低消 左右分列 -->
          <view class="k63-op-row-col">
            <view class="k63-op-split">
              <view class="k63-op-split-cell">
                <text class="k63-op-k">人数</text>
                <view class="k63-op-stepper">
                  <view class="k63-op-step-btn font-mono-num" @click="state.openForm.guests = Math.max(1, state.openForm.guests - 1)">−</view>
                  <text class="k63-op-step-val font-mono-num">{{ f.guests }}</text>
                  <view class="k63-op-step-btn font-mono-num" @click="state.openForm.guests = Math.min(12, state.openForm.guests + 1)">+</view>
                </view>
              </view>
              <view class="k63-op-split-cell k63-op-split-r" @click="state.openForm.showMinPick = !state.openForm.showMinPick">
                <text class="k63-op-k">低消</text>
                <text class="k63-op-min-val font-mono-num">{{ f.minSpend > 0 ? fmt(f.minSpend) : '无低消' }} ▾</text>
              </view>
            </view>
            <view v-if="f.showMinPick" class="k63-op-min-bar">
              <view
                v-for="v in [0, 500, 1000, 2000]"
                :key="v"
                class="k63-op-min-pill font-mono-num"
                :class="f.minSpend === v ? 'k63-op-type-on' : ''"
                @click="state.openForm.minSpend = v; state.openForm.showMinPick = false"
              >{{ v === 0 ? '无低消' : '¥' + v }}</view>
            </view>
          </view>

          <!-- 第 6 行：最下面备注栏（可自行备注） -->
          <view class="k63-op-row k63-op-row-last">
            <text class="k63-op-k shrink-0">备注</text>
            <input
              :value="f.remark"
              placeholder="自行备注（如 生日 / 少冰 / 招待）"
              placeholder-style="color:#5E667A"
              :maxlength="60"
              class="k63-op-in"
              data-qa="open-remark-input"
              @input="state.openForm.remark = ($event as any).detail.value"
            />
          </view>

        <!-- 预订留台选项（点击左下角「预订」平滑展开） -->
        <view v-if="f.showReserve" class="k63-op-res-box">
          <view class="flex items-center justify-between">
            <text class="k63-op-res-title">预订留台选项（再点左下角确认）</text>
            <text class="k63-op-res-fold" @click="state.openForm.showReserve = false">收起</text>
          </view>
          <view class="k63-op-res-grid font-mono-num">
            <picker mode="date" :value="f.reserveDate || todayStr()" :start="todayStr()" @change="state.openForm.reserveDate = ($event as any).detail.value">
              <view class="k63-op-res-cell">
                <view class="k63-op-res-k">日期</view>
                <view class="k63-op-res-v">{{ reserveDateText }}</view>
              </view>
            </picker>
            <picker mode="time" :value="f.reserveTime || '21:00'" @change="state.openForm.reserveTime = ($event as any).detail.value">
              <view class="k63-op-res-cell">
                <view class="k63-op-res-k">到店</view>
                <view class="k63-op-res-v">{{ f.reserveTime || '21:00' }}</view>
              </view>
            </picker>
            <view class="k63-op-res-cell">
              <view class="k63-op-res-k">定金(元)</view>
              <input
                type="digit"
                :value="f.reserveDeposit"
                placeholder="0"
                placeholder-style="color:#6A6E80"
                class="k63-op-res-in font-mono-num"
                @input="state.openForm.reserveDeposit = ($event as any).detail.value"
              />
            </view>
          </view>
          <view v-if="Number(f.reserveDeposit) > 0" class="k63-op-res-pay">
            <text class="k63-op-res-pay-k">定金收款渠道</text>
            <view class="flex gap-1.5">
              <view class="k63-op-type-btn" :class="f.reserveMethod !== 'ali' ? 'k63-op-type-on' : ''" @click="state.openForm.reserveMethod = 'wx'">微信</view>
              <view class="k63-op-type-btn" :class="f.reserveMethod === 'ali' ? 'k63-op-type-on' : ''" @click="state.openForm.reserveMethod = 'ali'">支付宝</view>
            </view>
          </view>
        </view>

        </view>
      </scroll-view>

      <!-- 底部固定主键：编辑模式为单按钮「保存修改」；空台开台为左下角预订 · 右下角开台 -->
      <view class="k63-op-foot-pin k64-safe-b">
        <view v-if="f.editMode" class="as-btn k63-op-btn-open" data-qa="open-save-edit-btn" @click="saveOpenTableEdit(tid)">保存修改</view>
        <view v-else class="k63-op-actions">
          <view
            class="as-btn k63-op-btn-res"
            :class="f.showReserve ? 'k63-op-btn-res-on' : ''"
            data-qa="open-reserve-btn"
            @click="onReserveBtnTap()"
          >{{ f.showReserve ? '确认预订' : '预订' }}</view>
          <view
            class="as-btn k63-op-btn-open"
            data-qa="open-confirm-btn"
            @click="confirmOpenTable(tid, false)"
          >开台</view>
        </view>
      </view>
    </view>
  </view>
</template>
