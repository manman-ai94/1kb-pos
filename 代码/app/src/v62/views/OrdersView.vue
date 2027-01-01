<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
// 1.0.2 #6 & 1.0.6 #1 今日订单升级：
// - 1a：默认按下单时间排序，加入在桌待收款订单（带「待收款」提示，点击直进结账收款页；顶部大数字严守仅计已结实收）
// - 1b：筛选列表合并门店全部桌台、全部员工与下单人，新增桌台/营销/员工立即可选
// - 1c：营销升级为下拉 + 输入工号/姓名/首拼检索筛选
import { computed, onMounted, ref, watch } from 'vue'
import { state as coreState, tmp as coreTmp, fmt, showToast } from '../core'
import { openOrderDetailModal } from '../logic/orders'
import { startCheckout } from '../logic/checkout'
import { buildStaffChoices, filterStaffChoices, pinyinInitials, type StaffChoice } from '../logic/staffSearch'
import { live as liveMode, refreshOrders, refreshOrdersForDate, refreshTables, refreshStaff, startQuickCheckout } from '../live'
import { me, bizToday } from '@/utils/session'

const hideOrderAmount = computed(() => !!(liveMode.on && me.perms && !me.perms.owner && me.perms.extPerms && me.perms.extPerms.hideOrderAmount))
const qrOnlyStaff = computed(() => !!(liveMode.on && me.perms && !me.perms.owner && me.perms.extPerms && (me.perms.extPerms.hideOrderAmount || me.perms.extPerms.tableCheckout === false)))

const state = coreState as any
const tmp = coreTmp as any

const filterOpen = ref(false)
const fTable = ref('')
const fMarketing = ref('')
const fStaff = ref('')
const fPay = ref('')
const marketingQuery = ref('')
const showMarketingDrop = ref(false)
/** asc = 按下单顺序正序（先下单在前），desc = 最新下单在前 */
const sortDir = ref<'asc' | 'desc'>('asc')

// 1.6.0 #16：营业日筛选（默认当前营业日，支持快捷切换与日期选择器回溯 90 天）
function shiftDateStr(baseStr: string, deltaDays: number): string {
  const m = String(baseStr || '').match(/^(\d{4})-(\d{2})-(\d{2})$/)
  if (!m) return baseStr
  const dt = new Date(Date.UTC(Number(m[1]), Number(m[2]) - 1, Number(m[3]) + deltaDays))
  const p = (n: number) => String(n).padStart(2, '0')
  return `${dt.getUTCFullYear()}-${p(dt.getUTCMonth() + 1)}-${p(dt.getUTCDate())}`
}
const currentBizDate = computed<string>(() => (liveMode.on && me.bizDate ? me.bizDate : bizToday()))
const yestBizDate = computed<string>(() => shiftDateStr(currentBizDate.value, -1))
const prev2BizDate = computed<string>(() => shiftDateStr(currentBizDate.value, -2))
const minBizDate = computed<string>(() => shiftDateStr(currentBizDate.value, -90))
const fBizDate = ref<string>(currentBizDate.value)
const isHistoricalDay = computed<boolean>(() => !!fBizDate.value && fBizDate.value !== currentBizDate.value)
const isCustomBizDate = computed<boolean>(() =>
  !!fBizDate.value
  && fBizDate.value !== currentBizDate.value
  && fBizDate.value !== yestBizDate.value
  && fBizDate.value !== prev2BizDate.value,
)
const histLoading = computed<boolean>(() => !!(isHistoricalDay.value && state.histOrdersLoading))
watch(currentBizDate, (nextCur, prevCur) => {
  if (!fBizDate.value || fBizDate.value === prevCur) {
    fBizDate.value = nextCur
    state.histOrdersBizDate = ''
    if (liveMode.on) {
      refreshOrders().catch(() => {})
    }
  }
})
function selectBizDate(dateStr: string) {
  const clean = String(dateStr || '').trim()
  if (!/^\d{4}-\d{2}-\d{2}$/.test(clean)) return
  const clamped = clean > currentBizDate.value ? currentBizDate.value : (clean < minBizDate.value ? minBizDate.value : clean)
  fBizDate.value = clamped
  const isToday = clamped === currentBizDate.value
  if (!isToday && fPay.value === 'unpaid') fPay.value = ''
  if (liveMode.on) {
    if (isToday) {
      state.histOrdersBizDate = ''
      refreshOrders().catch(() => {})
    } else {
      refreshOrdersForDate(clamped).catch(() => {})
    }
  }
}
function onBizDatePickerChange(ev: any) {
  const picked = String((ev && ev.detail && ev.detail.value) || '').trim()
  if (picked) selectBizDate(picked)
}

const PAY_OPTIONS = [
  { key: '', label: '全部方式' },
  { key: 'unpaid', label: '待收款' },
  { key: 'wx', label: '微信' },
  { key: 'ali', label: '支付宝' },
  { key: 'cash', label: '现金' },
  { key: 'member', label: '会员卡' },
  { key: 'group', label: '团购' },
  { key: 'voucher', label: '代金券' },
  { key: 'credit', label: '签单' },
  { key: 'mix', label: '混合支付' },
]

function parseClockOrder(hhmmStr: any): number {
  const m = String(hhmmStr || '').match(/^(\d{1,2}):(\d{2})$/)
  if (!m) return 0
  let hh = Number(m[1])
  const mm = Number(m[2])
  // 酒吧跨零点营业日（凌晨 00:00–05:59 排在 23:59 之后）
  if (hh < 6) hh += 24
  return hh * 60 + mm
}

const closedOrders = computed<any[]>(() => (isHistoricalDay.value ? (state.histOrders || []) : (state.orders || [])))
const validOrders = computed(() => closedOrders.value.filter((o: any) => !o.reversed))
// 红线：顶部大数字始终保持本班实收总计，绝不混入未结待收款金额，也不因筛选乱跳
const sum = computed(() => validOrders.value.reduce((s: number, o: any) => s + (o._got != null ? o._got : o.tag === '签单' ? 0 : o.total), 0))

// 1.0.6 #1a：汇总在桌未结清的待收款订单（与已结单统一展示，点击直进结账界面）
const unpaidOrders = computed<any[]>(() => {
  const out: any[] = []
  ;(state.tables || []).forEach((t: any) => {
    if (!t || !t.id) return
    if (t.status !== 'occupied' && t.status !== 'precheck' && t.status !== 'claim') return
    const subs: any[] = Array.isArray(t.subBills) ? t.subBills : []
    if (liveMode.on) {
      const sb = subs[0]
      if (!sb || sb._settled) return
      const unpaidYuan = Math.max(0, Number(t._unpaid != null ? t._unpaid : 0))
      if (!(unpaidYuan > 0) && !t._hasUnpaid) return
      const payableYuan = Math.max(unpaidYuan, Number(t._payable != null ? t._payable : t._total || 0))
      const paidYuan = Math.max(0, Number(t._paid || 0))
      const itemCnt = Number(t._itemCount || 0) || (Array.isArray(sb.items) ? sb.items.filter((i: any) => !i.voided && !i._wine).length : 0)
      const parentTbl = String(t.parentTableNo || t.id)
      out.push({
        id: 'open_' + (t._orderId || sb._orderId || t.id),
        isUnpaid: true,
        _tableCardId: t.id,
        _subBillIdx: 0,
        _orderId: Number(t._orderId || sb._orderId || 0),
        _amountMasked: !!(t._amountMasked || sb._amountMasked),
        table: t.id,
        parentTable: parentTbl,
        time: '',
        openedAt: Number(t._openedAtMs || 0) || parseClockOrder(t.openedAt),
        openedTime: t.openedAt || '',
        staff: String(t._openedByName || '').trim(),
        marketing: String(t._marketingName || '').trim(),
        tag: t.cashCall ? '待收现金' : (t.pendingVoidCount > 0 ? '待审批' : ''),
        reversed: false,
        _got: 0,
        total: payableYuan,
        unpaidAmount: unpaidYuan,
        paidAmount: paidYuan,
        itemCount: itemCnt,
        pay: '待收款',
        channel: 'unpaid',
        methods: [],
        lines: [],
      })
      return
    }
    // 演示模式兜底：支持每张未结搭台子单作为待收款展示
    subs.forEach((sb: any, sbIdx: number) => {
      if (!sb || sb._settled) return
      const active = (sb.items || []).filter((i: any) => !i.gifted && !i.paidOnline && !i.voided && !i._wine)
      const raw = active.reduce((s: number, i: any) => s + (Number(i.price) || 0) * (Number(i.qty) || 1), 0)
      const paid = Math.max(0, Number(sb.partialPaid || 0))
      const unpaid = Math.max(0, Math.round((raw - paid) * 100) / 100)
      if (!(unpaid > 0)) return
      const displayTbl = subs.length > 1 ? `${t.id}·${sb.label || ('单' + (sbIdx + 1))}` : t.id
      out.push({
        id: 'open_' + t.id + '_' + sbIdx,
        isUnpaid: true,
        _tableCardId: t.id,
        _subBillIdx: sbIdx,
        _orderId: 900000 + sbIdx,
        table: displayTbl,
        parentTable: t.id,
        time: '',
        openedAt: parseClockOrder(t.openedAt),
        openedTime: t.openedAt || '',
        staff: t.staff || '',
        marketing: t.staff && t.staff !== '自来客' ? t.staff : '',
        tag: t.cashCall ? '待收现金' : '',
        reversed: false,
        _got: 0,
        total: raw,
        unpaidAmount: unpaid,
        paidAmount: paid,
        itemCount: active.reduce((s: number, i: any) => s + (Number(i.qty) || 1), 0),
        pay: '待收款',
        channel: 'unpaid',
        methods: [],
        lines: active,
      })
    })
  })
  // 1.0.14：合入「仅点单」模式下未付款的吧台直点单（不占物理桌，点击直进结账）
  if (liveMode.on && Array.isArray(state.quickOpenOrders)) {
    state.quickOpenOrders.forEach((q: any) => {
      if (!q || !q.id) return
      out.push({
        id: 'quick_' + q.id,
        isUnpaid: true,
        _isQuick: true,
        _orderId: Number(q.id),
        _amountMasked: !!q._amountMasked,
        table: q.tableNo || '吧台直点',
        parentTable: q.tableNo || '吧台直点',
        time: '',
        openedAt: Number(q.openedAtMs || 0),
        openedTime: q.openedTime || '',
        staff: String(q.staff || '').trim(),
        marketing: String(q.marketing || '').trim(),
        tag: q.tag || '吧台直点',
        reversed: false,
        _got: 0,
        total: Number(q.payable != null ? q.payable : (q.total || 0)),
        unpaidAmount: Number(q.unpaid != null ? q.unpaid : (q.payable || 0)),
        paidAmount: Number(q.paid || 0),
        itemCount: Number(q.itemCount || 0),
        pay: '待收款',
        channel: 'unpaid',
        methods: [],
        lines: [],
      })
    })
  }
  return out
})

const allOrders = computed<any[]>(() => (isHistoricalDay.value ? closedOrders.value : [...closedOrders.value, ...unpaidOrders.value]))

// 1.0.6 #1b：合并门店全部物理桌台 + 订单中出现的桌台，新增桌台无需结过账即可直接筛选
const tableOptions = computed<string[]>(() => {
  const set = new Set<string>()
  ;(state.tables || []).forEach((t: any) => {
    if (!t || !t.id) return
    if (t.isSubCard || String(t.id).includes('-拼') || String(t.id).includes('-复')) {
      if (t.parentTableNo) set.add(String(t.parentTableNo))
      return
    }
    set.add(String(t.id))
  })
  allOrders.value.forEach((o: any) => {
    if (!o) return
    const key = o.parentTable ? String(o.parentTable) : (o.table ? String(o.table) : '')
    if (key) set.add(key)
  })
  return Array.from(set).sort((a, b) => a.localeCompare(b, 'zh-CN', { numeric: true }))
})

// 1.0.6 #1b & #1c：合并门店全部员工（含新增营销）+ 订单历史营销，支持工号 / 姓名 / 首拼下拉检索
const marketingChoices = computed<StaffChoice[]>(() => {
  const base = buildStaffChoices(state.staffOptions || [], state.staffList || [])
  const seen = new Set(base.map((c) => c.name))
  allOrders.value.forEach((o: any) => {
    const nm = o && o.marketing ? String(o.marketing).trim() : ''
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

const filteredMarketingChoices = computed<StaffChoice[]>(() =>
  filterStaffChoices(marketingChoices.value, marketingQuery.value),
)

const selectedMarketingChoice = computed<StaffChoice | null>(() =>
  fMarketing.value ? (marketingChoices.value.find((c) => c.name === fMarketing.value) || null) : null,
)

const marketingDisplayText = computed(() => {
  if (showMarketingDrop.value) return marketingQuery.value
  if (!fMarketing.value) return ''
  const hit = selectedMarketingChoice.value
  if (!hit) return fMarketing.value
  if (hit.isWalkIn) return '000 · 自来客'
  return `${hit.code} · ${hit.name}`
})

function openMarketingDrop() {
  if (showMarketingDrop.value) return
  showMarketingDrop.value = true
  marketingQuery.value = ''
}
watch(filterOpen, (open) => {
  if (!open) {
    showMarketingDrop.value = false
    marketingQuery.value = ''
  }
})
function toggleMarketingDrop() {
  if (showMarketingDrop.value) {
    showMarketingDrop.value = false
    marketingQuery.value = ''
  } else {
    openMarketingDrop()
  }
}
function onMarketingInput(ev: any) {
  showMarketingDrop.value = true
  marketingQuery.value = String((ev && ev.detail && ev.detail.value) != null ? ev.detail.value : '')
}
function pickMarketing(name: string) {
  fMarketing.value = name
  marketingQuery.value = ''
  showMarketingDrop.value = false
}

// 1.0.6 #1b：合并门店全部在职员工 + 订单已有下单人，新增下单人立即可选
const staffOptions = computed<string[]>(() => {
  const set = new Set<string>()
  ;(state.staffOptions || []).forEach((s: any) => {
    const nm = s && s.name ? String(s.name).trim() : ''
    if (nm && nm !== '自来客') set.add(nm)
  })
  ;(state.staffList || []).forEach((raw: any) => {
    const nm = String(raw || '').trim()
    if (nm && nm !== '自来客') set.add(nm)
  })
  allOrders.value.forEach((o: any) => {
    const nm = o && o.staff ? String(o.staff).trim() : ''
    if (nm) set.add(nm)
  })
  return Array.from(set)
})

const activeFilterCount = computed(() => {
  let n = 0
  if (isHistoricalDay.value) n++
  if (fTable.value) n++
  if (fMarketing.value) n++
  if (fStaff.value) n++
  if (fPay.value) n++
  return n
})

const filteredOrders = computed<any[]>(() => {
  const ft = fTable.value
  const mk = fMarketing.value
  const st = fStaff.value
  const py = fPay.value
  const list = allOrders.value.filter((o: any) => {
    if (ft) {
      const matchTable = String(o.table || '') === ft || (o.parentTable && String(o.parentTable) === ft)
      if (!matchTable) return false
    }
    if (mk) {
      const om = o.marketing ? String(o.marketing) : '自来客'
      if (om !== mk) return false
    }
    if (st && String(o.staff || '') !== st) return false
    if (py) {
      if (py === 'unpaid') {
        if (!o.isUnpaid) return false
      } else if (o.isUnpaid) {
        return false
      } else if (py === 'mix') {
        const isVoucherMix = (Number(o.voucherOff) || 0) > 0 && Array.isArray(o.methods) && o.methods.length > 0
        if (o.channel !== 'mix' && !isVoucherMix) return false
      } else if (py === 'voucher') {
        if (o.channel !== 'voucher' && !(Number(o.voucherOff) > 0) && !String(o.pay || '').includes('代金券')) return false
      } else if (o.channel !== py) {
        // 混合支付中若含对应支付方式也支持按细分方式检索
        const mMap: Record<string, number> = { wx: 1, ali: 2, cash: 3, group: 4, member: 5, credit: 6 }
        const code = mMap[py]
        const hit = code && Array.isArray(o.methods) && o.methods.includes(code)
        if (!hit) return false
      }
    }
    return true
  })
  return list.slice().sort((a: any, b: any) => {
    const ta = Number(a.openedAt || 0)
    const tb = Number(b.openedAt || 0)
    const cmp = ta !== tb ? ta - tb : (Number(a._orderId || 0) - Number(b._orderId || 0))
    return sortDir.value === 'asc' ? cmp : -cmp
  })
})

function resetFilters() {
  const wasHist = isHistoricalDay.value
  fBizDate.value = currentBizDate.value
  state.histOrdersBizDate = ''
  fTable.value = ''
  fMarketing.value = ''
  fStaff.value = ''
  fPay.value = ''
  marketingQuery.value = ''
  showMarketingDrop.value = false
  if (wasHist && liveMode.on) {
    refreshOrders().catch(() => {})
  }
}

function toggleSort() {
  sortDir.value = sortDir.value === 'asc' ? 'desc' : 'asc'
}

function onBackOrders() {
  tmp.returnToOrders = null
  state.subScreen = null
}

function onTapOrderRow(o: any) {
  if (!o) return
  if (liveMode.on && liveMode.busy) return
  if (!o.isUnpaid) {
    openOrderDetailModal(o.id)
    return
  }
  if (o._isQuick && o._orderId) {
    if (qrOnlyStaff.value || o._amountMasked) {
      showToast('当前账号仅支持亮码收款，请交吧台处理直点单', true)
      return
    }
    tmp.returnToPendingCash = null
    tmp.returnToWorkClearBoard = null
    tmp.returnToOrders = true
    startQuickCheckout(Number(o._orderId), false)
    return
  }
  const t = (state.tables || []).find((x: any) => x.id === o._tableCardId)
  if (!t || (t.status !== 'occupied' && t.status !== 'precheck' && t.status !== 'claim')) {
    showToast('该订单状态已变动，已为您刷新', true)
    if (liveMode.on) {
      refreshTables().catch(() => {})
      refreshOrders().catch(() => {})
    }
    return
  }
  const sbIdx = Math.min(Math.max(0, Number(o._subBillIdx || 0)), Math.max(0, (t.subBills || []).length - 1))
  tmp.returnToPendingCash = null
  tmp.returnToWorkClearBoard = null
  state.activeTableId = t.id
  state.activeSubBillIdx = sbIdx
  tmp.returnToOrders = true
  startCheckout()
}

onMounted(() => {
  // 1.6.0 L3 Carbon P1-3：每次进入订单页默认回到当前营业日，并保持 state.orders 纯净不污染工作台与桌台翻台详情
  fBizDate.value = currentBizDate.value
  state.histOrdersBizDate = ''
  if (liveMode.on) {
    refreshOrders().catch(() => {})
    refreshTables().catch(() => {})
    refreshStaff().catch(() => {})
  }
})
</script>

<template>
  <view class="flex-1 flex flex-col overflow-hidden fade-in bg-[#09090D]" data-qa="orders-view">
    <view class="px-5 pt-1 pb-2.5 border-b border-white/[0.06]" style="padding-right:var(--cap-right, 112px)">
      <view class="flex items-center gap-2.5">
        <view v-if="state.subScreen === 'orders'" class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" hover-class="k63-press" :hover-stay-time="70" data-qa="orders-back" @click="onBackOrders()">‹</view>
        <view class="min-w-0">
          <view class="flex items-baseline flex-wrap gap-2">
            <text class="font-mono-num text-[24px] font-medium silver-text">{{ hideOrderAmount ? '--' : fmt(sum) }}</text>
            <text class="text-[11px] text-[#8E93A4] font-mono-num">{{ activeFilterCount > 0 ? '筛选 ' + filteredOrders.length + ' / ' + allOrders.length + ' 笔' : (isHistoricalDay ? fBizDate + ' ' : '本班 ') + validOrders.length + ' 笔实收' }}</text>
            <text v-if="!isHistoricalDay && unpaidOrders.length > 0" class="ord-top-unpaid font-mono-num" data-qa="orders-unpaid-pill" @click="fPay = fPay === 'unpaid' ? '' : 'unpaid'">待收款 {{ unpaidOrders.length }}</text>
          </view>
          <view class="text-[10px] text-[#6A6E80] mt-0.5">{{ isHistoricalDay ? ('历史营业日 ' + fBizDate + ' · 不可反结账/整单退款，点击订单可修改营销与下单人') : (state.shift.name + ' · ' + (liveMode.on ? '大数字仅计已结实收，点待收款直进收款页' : '支持点待收款去结账，或已结单改收款方式/反结账/整单退款')) }}</view>
        </view>
      </view>
    </view>

    <!-- 1.0.4 #2 & 1.0.6 #1 直接筛选桌台 + 多维筛选（营销下拉检索）与下单时间排序 -->
    <view class="px-4 py-2 border-b border-white/[0.06] shrink-0 space-y-2">
      <view class="flex items-center gap-2">
        <view
          class="ord-tool-btn flex-1 text-center"
          :class="filterOpen || fTable ? 'ord-tool-btn-on' : ''"
          data-qa="orders-filter-table-btn"
          @click="filterOpen = !filterOpen"
        >
          {{ fTable ? '桌台：' + fTable : '全部桌台' }} ▾
        </view>
        <view class="ord-tool-btn" :class="filterOpen || activeFilterCount > 0 ? 'ord-tool-btn-on' : ''" data-qa="orders-filter-toggle" @click="filterOpen = !filterOpen">
          筛选{{ activeFilterCount > 0 ? ' (' + activeFilterCount + ')' : '' }}
        </view>
        <view class="ord-tool-btn" data-qa="orders-sort-toggle" @click="toggleSort()">
          {{ sortDir === 'asc' ? '下单正序 ↑' : '最新下单 ↓' }}
        </view>
      </view>

      <!-- 桌台快捷横滑筛选条（直接点选，不弹出键盘） -->
      <scroll-view v-if="tableOptions.length" scroll-x enhanced :show-scrollbar="false" class="no-scrollbar" style="white-space:nowrap;">
        <view style="display:inline-flex;align-items:center;gap:6px;padding:1px 0;">
          <view class="ord-fchip" :class="fTable === '' ? 'ord-fchip-on' : ''" data-qa="orders-chip-table-all" @click="fTable = ''">全部桌台</view>
          <view
            v-for="tb in tableOptions"
            :key="'tb-' + tb"
            class="ord-fchip font-mono-num"
            :class="fTable === tb ? 'ord-fchip-on' : ''"
            :data-qa="'orders-chip-table-' + tb"
            @click="fTable = fTable === tb ? '' : tb"
          >{{ tb }}</view>
        </view>
      </scroll-view>

      <!-- 1.6.0 #16/#17：历史营业日提示条（醒目区分当前营业日，一键回今日） -->
      <view v-if="isHistoricalDay" class="ord-hist-bar" data-qa="orders-hist-banner">
        <text class="font-mono-num text-[11px] text-[#F4F6FA]">营业日 {{ fBizDate }}（历史单禁反结/禁全退）</text>
        <view class="ord-hist-back" data-qa="orders-hist-today" @click="selectBizDate(currentBizDate)">回今日</view>
      </view>

      <!-- 展开多维筛选：营业日（最上方） / 桌台 / 支付方式 / 营销（可搜工号姓名首拼下拉） / 下单人 -->
      <view v-if="filterOpen" class="ord-filter-panel" data-qa="orders-filter-panel">
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="no-scrollbar" style="max-height:46vh;">
          <view class="space-y-2.5" style="padding-right:2px;">
            <!-- 1.6.0 #16：筛选展开最上方加入营业日筛选（默认当前营业日） -->
            <view class="space-y-1.5" data-qa="orders-filter-bizdate">
              <view class="ord-flbl">营业日（默认当前营业日 {{ currentBizDate }}）</view>
              <view class="flex flex-wrap items-center gap-1.5">
                <view
                  class="ord-fchip font-mono-num"
                  :class="fBizDate === currentBizDate ? 'ord-fchip-on' : ''"
                  data-qa="orders-bizdate-today"
                  @click="selectBizDate(currentBizDate)"
                >今日 {{ currentBizDate.slice(5) }}</view>
                <view
                  class="ord-fchip font-mono-num"
                  :class="fBizDate === yestBizDate ? 'ord-fchip-on' : ''"
                  data-qa="orders-bizdate-yest"
                  @click="selectBizDate(yestBizDate)"
                >昨日 {{ yestBizDate.slice(5) }}</view>
                <view
                  class="ord-fchip font-mono-num"
                  :class="fBizDate === prev2BizDate ? 'ord-fchip-on' : ''"
                  data-qa="orders-bizdate-prev2"
                  @click="selectBizDate(prev2BizDate)"
                >前日 {{ prev2BizDate.slice(5) }}</view>
                <picker mode="date" :value="fBizDate" :start="minBizDate" :end="currentBizDate" @change="onBizDatePickerChange">
                  <view
                    class="ord-fchip font-mono-num"
                    :class="isCustomBizDate ? 'ord-fchip-on' : ''"
                    data-qa="orders-bizdate-picker"
                  >{{ isCustomBizDate ? fBizDate : '选营业日' }} ▾</view>
                </picker>
              </view>
            </view>

            <view v-if="tableOptions.length" class="space-y-1.5">
              <view class="ord-flbl">桌台</view>
              <view class="flex flex-wrap gap-1.5">
                <view class="ord-fchip" :class="fTable === '' ? 'ord-fchip-on' : ''" @click="fTable = ''">全部</view>
                <view
                  v-for="tb in tableOptions"
                  :key="'fp-tb-' + tb"
                  class="ord-fchip font-mono-num"
                  :class="fTable === tb ? 'ord-fchip-on' : ''"
                  @click="fTable = fTable === tb ? '' : tb"
                >{{ tb }}</view>
              </view>
            </view>

            <view class="space-y-1.5">
              <view class="ord-flbl">支付方式 / 状态</view>
              <view class="flex flex-wrap gap-1.5">
                <view
                  v-for="p in PAY_OPTIONS"
                  :key="p.key || 'all'"
                  class="ord-fchip"
                  :class="fPay === p.key ? 'ord-fchip-on' : ''"
                  @click="fPay = p.key"
                >{{ p.label }}</view>
              </view>
            </view>

            <!-- 1.0.6 #1c：营销下拉框 + 工号/姓名/首拼输入检索 -->
            <view class="space-y-1.5">
              <view class="ord-flbl">营销（可输工号 / 姓名 / 首拼筛选）</view>
              <view class="ord-dd-input-box" data-qa="orders-mkt-select" @click="openMarketingDrop()">
                <text class="ord-search-ico">⌕</text>
                <input
                  :value="marketingDisplayText"
                  placeholder="全部营销 · 输入工号或姓名查找"
                  placeholder-style="color:#6E7588;"
                  class="ord-search-inp font-mono-num"
                  data-qa="orders-mkt-input"
                  @focus="openMarketingDrop()"
                  @input="onMarketingInput"
                />
                <view v-if="fMarketing || marketingQuery" class="ord-search-clr" data-qa="orders-mkt-clear" @click.stop="pickMarketing('')">✕</view>
                <text class="ord-dd-caret" @click.stop="toggleMarketingDrop()">{{ showMarketingDrop ? '▴' : '▾' }}</text>
              </view>
              <view v-if="showMarketingDrop" class="ord-dd-list" data-qa="orders-mkt-dropdown">
                <view class="ord-dd-scroll no-scrollbar">
                  <view
                    class="ord-dd-item"
                    :class="fMarketing === '' ? 'ord-dd-item-on' : ''"
                    data-qa="orders-mkt-opt-all"
                    @click="pickMarketing('')"
                  >
                    <text>全部营销</text>
                    <text class="ord-dd-py">{{ fMarketing === '' ? '已选' : '' }}</text>
                  </view>
                  <view v-if="filteredMarketingChoices.length === 0" class="ord-dd-empty">未匹配到对应工号或姓名</view>
                  <view
                    v-for="c in filteredMarketingChoices"
                    :key="c.code + '-' + c.name"
                    class="ord-dd-item"
                    :class="fMarketing === c.name ? 'ord-dd-item-on' : ''"
                    :data-qa="'orders-mkt-opt-' + c.name"
                    @click="pickMarketing(c.name)"
                  >
                    <view class="ord-dd-left">
                      <text class="ord-dd-code font-mono-num">{{ c.code }}</text>
                      <text>{{ c.isWalkIn ? '自来客（无营销）' : c.name }}</text>
                    </view>
                    <text class="ord-dd-py font-mono-num">{{ c.py.toUpperCase() }}{{ fMarketing === c.name ? ' · 已选' : '' }}</text>
                  </view>
                </view>
              </view>
            </view>

            <view v-if="staffOptions.length" class="space-y-1.5">
              <view class="ord-flbl">下单人</view>
              <view class="flex flex-wrap gap-1.5">
                <view class="ord-fchip" :class="fStaff === '' ? 'ord-fchip-on' : ''" @click="fStaff = ''">全部</view>
                <view
                  v-for="st in staffOptions"
                  :key="st"
                  class="ord-fchip"
                  :class="fStaff === st ? 'ord-fchip-on' : ''"
                  @click="fStaff = st"
                >{{ st }}</view>
              </view>
            </view>
          </view>
        </scroll-view>

        <view class="flex items-center justify-end gap-2 pt-1.5 border-t border-white/[0.06]">
          <view v-if="activeFilterCount > 0" class="ord-freset" @click="resetFilters()">清空条件</view>
          <view class="ord-fdone" @click="filterOpen = false">收起</view>
        </view>
      </view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
      <view class="px-4 py-3 space-y-2.5 pb-6">
        <view v-if="histLoading" class="text-xs text-[#8E95A8] text-center py-6">正在加载 {{ fBizDate }} 营业日订单…</view>
        <view v-else-if="liveMode.on && liveMode.ready && !allOrders.length" class="text-xs text-[#6A6E80] text-center py-6">{{ isHistoricalDay ? (fBizDate + ' 营业日暂无订单记录') : '这一班还没有订单记录' }}</view>
        <view v-else-if="!filteredOrders.length" class="text-xs text-[#6A6E80] text-center py-6">当前筛选条件下没有匹配订单</view>

        <view
          v-for="o in (histLoading ? [] : filteredOrders)"
          :key="o.id"
          class="p-3.5 rounded-2xl card-metal flex items-center justify-between gap-3 cursor-pointer active:scale-[0.99] transition-transform"
          :class="o.isUnpaid ? 'ord-unpaid-card' : ''"
          :data-qa="'order-row-' + o.id"
          @click="onTapOrderRow(o)"
        >
          <view class="flex items-center gap-3 min-w-0 flex-1">
            <view class="ord-tno-badge" :class="o.isUnpaid ? 'ord-tno-badge-unpaid' : ''">
              <text class="font-display ord-tno-txt">{{ o.table }}</text>
            </view>
            <view class="min-w-0 flex-1">
              <view class="flex items-center flex-wrap gap-1.5">
                <text v-if="o.isUnpaid" class="ord-tag-unpaid">待收款</text>
                <text v-else class="text-[11.5px] font-medium" style="color:#DCE1EC;">{{ o.pay }}</text>
                <text v-if="!o.isUnpaid" class="text-[10.5px] font-mono-num text-[#CFD6E6] underline" data-qa="order-row-no5">单号 {{ o.orderNo5 || String(o._orderId || o.id || '').replace(/\D/g, '').slice(-5).padStart(5, '0') }} ›</text>
                <text v-if="o.isUnpaid && !(o._isQuick && (qrOnlyStaff || o._amountMasked))" class="ord-go-pay">{{ (qrOnlyStaff || o._amountMasked) ? '去亮码 ›' : '去结账 ›' }}</text>
                <text v-if="o.reversed" class="ord-tag-red">已全退</text>
                <text v-else-if="o._refunded > 0" class="ord-tag-red">部分退</text>
                <text v-if="o.tag" class="ord-tag-silver">{{ o.tag }}</text>
              </view>
              <view class="text-[10.5px] text-[#8E95A8] mt-1 truncate">
                营销 {{ o.marketing || '自来客' }} · 下单 {{ o.staff || '—' }}
              </view>
              <view class="text-[10px] mt-0.5 font-mono-num" style="color:#6E7588;">
                {{ o.isUnpaid ? ('下单 ' + (o.openedTime || '—') + ' · 未结清 · ' + (o.itemCount || 0) + ' 项') : ('下单 ' + (o.openedTime || o.time) + ' · 结清 ' + o.time + ' · ' + (o.lines || []).length + ' 项') }}
              </view>
            </view>
          </view>
          <view class="text-right shrink-0">
            <template v-if="o.isUnpaid">
              <view class="font-mono-num text-[17px] font-medium" style="color:#FFB76B;">{{ (hideOrderAmount || o._amountMasked) ? '--' : fmt(o.unpaidAmount) }}</view>
              <view class="text-[10px] font-mono-num" style="color:#D89854;">{{ (hideOrderAmount || o._amountMasked) ? '待收款' : (o.paidAmount > 0 ? ('已付 ' + fmt(o.paidAmount)) : '待收款') }}</view>
            </template>
            <template v-else>
              <view class="font-mono-num text-[17px] font-medium" :class="o.reversed ? 'line-through text-[#6A6E80]' : 'text-[#F3F4F8]'">{{ hideOrderAmount ? '--' : fmt(o.total) }}</view>
              <view v-if="!hideOrderAmount && !o.reversed && o._refunded > 0" class="text-[10px] font-mono-num text-[#E06478]">已退 {{ fmt(o._refunded) }}</view>
            </template>
          </view>
        </view>
      </view>
    </scroll-view>
  </view>
</template>

<style scoped>
.ord-search-box {
  flex: 1;
  min-width: 0;
  height: 34px;
  padding: 0 10px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.055);
  border: 0.5px solid rgba(255, 255, 255, 0.10);
  display: flex;
  align-items: center;
  gap: 6px;
}
.ord-search-ico {
  font-size: 13px;
  color: #7D8498;
  flex-shrink: 0;
}
.ord-search-inp {
  flex: 1;
  min-width: 0;
  font-size: 12px;
  color: #F4F6FA;
}
.ord-search-clr {
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.12);
  color: #CFD6E6;
  font-size: 9px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.ord-dd-input-box {
  height: 36px;
  padding: 0 10px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.055);
  border: 0.5px solid rgba(229, 235, 247, 0.16);
  display: flex;
  align-items: center;
  gap: 6px;
}
.ord-dd-caret {
  font-size: 10px;
  color: #8E95A8;
  padding: 2px 2px 2px 4px;
  flex-shrink: 0;
}
.ord-dd-list {
  margin-top: 4px;
  border-radius: 12px;
  background: #171923;
  border: 0.5px solid rgba(255, 255, 255, 0.14);
  overflow: hidden;
}
.ord-dd-scroll {
  /* 随外层 scroll-view 流式展开，避免 iOS / Skyline 嵌套滚动抢手势 */
}
.ord-dd-empty {
  padding: 12px;
  text-align: center;
  font-size: 11px;
  color: #6E768A;
}
.ord-dd-item {
  padding: 9px 12px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  color: #DCE2EE;
  border-bottom: 0.5px solid rgba(255, 255, 255, 0.05);
}
.ord-dd-item-on {
  background: rgba(196, 37, 61, 0.20);
  color: #FFFFFF;
}
.ord-dd-left {
  display: flex;
  align-items: center;
  gap: 8px;
}
.ord-dd-code {
  font-size: 10px;
  color: #9DA5B8;
  background: rgba(255, 255, 255, 0.07);
  padding: 1.5px 6px;
  border-radius: 4px;
}
.ord-dd-py {
  font-size: 10px;
  color: #757D92;
  letter-spacing: 0.04em;
}
.ord-top-unpaid {
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(245, 158, 11, 0.16);
  border: 0.5px solid rgba(245, 158, 11, 0.45);
  color: #FFB76B;
  font-size: 10.5px;
  font-weight: 500;
}
.ord-tool-btn {
  height: 34px;
  padding: 0 10px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.055);
  border: 0.5px solid rgba(255, 255, 255, 0.10);
  color: #CFD6E6;
  font-size: 11px;
  display: flex;
  align-items: center;
  justify-content: center;
  white-space: nowrap;
  flex-shrink: 0;
}
.ord-tool-btn-on {
  background: rgba(196, 37, 61, 0.22);
  border-color: rgba(224, 100, 120, 0.48);
  color: #FFF5F7;
  font-weight: 500;
}
.ord-filter-panel {
  padding: 10px 12px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.035);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.ord-flbl {
  font-size: 10.5px;
  color: #7D8498;
}
.ord-fchip {
  padding: 5px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
  color: #CFD6E6;
  font-size: 11px;
}
.ord-fchip-on {
  background: rgba(196, 37, 61, 0.24);
  border-color: rgba(224, 100, 120, 0.55);
  color: #FFF5F7;
  font-weight: 600;
}
.ord-freset {
  padding: 5px 12px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.06);
  color: #9DA4B8;
  font-size: 11px;
}
.ord-fdone {
  padding: 5px 14px;
  border-radius: 999px;
  background: rgba(207, 214, 230, 0.14);
  color: #F4F6FA;
  font-size: 11px;
  font-weight: 500;
}
.ord-unpaid-card {
  border-color: rgba(245, 158, 11, 0.34);
  background: linear-gradient(155deg, rgba(245, 158, 11, 0.09) 0%, rgba(16, 16, 22, 0.96) 55%);
}
.ord-tno-badge {
  min-width: 54px;
  padding: 8px 6px;
  border-radius: 13px;
  background: linear-gradient(165deg, rgba(207, 214, 230, 0.13) 0%, rgba(255, 255, 255, 0.03) 100%);
  border: 0.5px solid rgba(207, 214, 230, 0.22);
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.ord-tno-badge-unpaid {
  background: linear-gradient(165deg, rgba(245, 158, 11, 0.22) 0%, rgba(245, 158, 11, 0.05) 100%);
  border-color: rgba(245, 158, 11, 0.44);
}
.ord-tno-txt {
  font-size: 19px;
  font-weight: 700;
  color: #F4F6FA;
  line-height: 1.1;
}
.ord-tag-unpaid {
  font-size: 10px;
  font-weight: 600;
  padding: 1.5px 7px;
  border-radius: 6px;
  background: rgba(245, 158, 11, 0.20);
  border: 0.5px solid rgba(245, 158, 11, 0.48);
  color: #FFB76B;
}
.ord-go-pay {
  font-size: 10.5px;
  font-weight: 500;
  color: #F4F6FA;
}
.ord-tag-red {
  font-size: 9.5px;
  padding: 1px 6px;
  border-radius: 5px;
  background: rgba(196, 37, 61, 0.24);
  color: #F08093;
}
.ord-tag-silver {
  font-size: 9.5px;
  padding: 1px 6px;
  border-radius: 5px;
  background: rgba(255, 255, 255, 0.09);
  color: #CFD6E6;
}
.ord-hist-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 6px 10px;
  border-radius: 12px;
  background: rgba(196, 37, 61, 0.14);
  border: 0.5px solid rgba(224, 100, 120, 0.38);
}
.ord-hist-back {
  padding: 2px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.12);
  color: #FFF5F7;
  font-size: 10.5px;
  font-weight: 600;
  flex-shrink: 0;
}
</style>
