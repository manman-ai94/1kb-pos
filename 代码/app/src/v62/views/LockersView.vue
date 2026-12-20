<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 / 0.9.0 #3 / 1.0.6 Batch 2 (#7 & #8)：存取酒全维管理（按单 / 按人 / 按酒 + 权限隔离）+ 存酒状况合并总存酒库统计
import { computed, onMounted, ref, watch } from 'vue'
import * as Api from '@/api/bar'
import { me, bizToday } from '@/utils/session'
import { state as coreState, tmp as coreTmp, showToast, openOverlay } from '../core'
import { live } from '../live'
import { openNewLockerModal } from '../logic/lockers'
import { groupExpiringLockerGuests, openLockerExpiringModal, wakeExpired } from '../logic/board63'

const state = coreState as any
const tmp = coreTmp as any
const val = (e: any) => String((e && e.detail && e.detail.value) != null ? e.detail.value : '')

type ViewMode = 'order' | 'person' | 'wine' | 'stock'
const mode = ref<ViewMode>('order')

// ---- 存取酒筛选（#7a/b/c/d）----
const filterOpen = ref(false)
const qPhone = ref('')
const qCardNo = ref('')
const qTableNo = ref('')
const qCustomer = ref('')
const qProduct = ref('')
const qStoredFrom = ref('')
const qStoredTo = ref('')
const qExpireFrom = ref('')
const qExpireTo = ref('')
const qBottleType = ref<'all' | 'whole' | 'partial'>('all')

const manageLoading = ref(false)
const manageCanViewAll = ref(true)
const manageNeedPhone = ref(false)
const manageReadonly = ref(false)
const manageRows = ref<Api.Wine[]>([])
const expandedWine = ref<string>('')

// ---- 存酒状况合并存酒库（#8a/b/c/d/e）----
type StockRange = 'today' | 'yesterday' | 'month' | 'custom' | 'all'
const stockRange = ref<StockRange>('today')
const stockStart = ref('')
const stockEnd = ref('')
const stockBottleType = ref<'all' | 'whole' | 'partial'>('all')
const stockLoading = ref(false)
const stockStats = ref<Api.WineStockStats | null>(null)
const stockErr = ref('')

// 下钻明细弹窗（#8e）
const detailModal = ref<{ kind: 'store' | 'take'; productName: string; loading: boolean; rows: Api.WineStockDetailRow[] } | null>(null)

const canViewAllPerm = computed(() => !live.on || !!me.owner || ((me.perms as any) && (me.perms as any).canViewAllWine !== false))
const canSeeStockTab = computed(() => canViewAllPerm.value)
const isOwnerUser = computed(() => !live.on || !!me.owner)

const MODE_TABS = computed<{ key: ViewMode; label: string; qa: string }[]>(() => {
  const list: { key: ViewMode; label: string; qa: string }[] = [
    { key: 'order', label: '按单看', qa: 'wine-tab-order' },
    { key: 'person', label: '按人看', qa: 'wine-tab-person' },
    { key: 'wine', label: '按酒看', qa: 'wine-tab-wine' },
  ]
  if (canSeeStockTab.value) list.push({ key: 'stock', label: '存酒库', qa: 'wine-tab-stock' })
  return list
})

const RANGE_TABS: { key: StockRange; label: string }[] = [
  { key: 'today', label: '今日' },
  { key: 'yesterday', label: '昨日' },
  { key: 'month', label: '本月' },
  { key: 'custom', label: '自定义' },
  { key: 'all', label: '总存酒库' },
]

const BOTTLE_TYPES: { key: 'all' | 'whole' | 'partial'; label: string }[] = [
  { key: 'all', label: '全部' },
  { key: 'whole', label: '整瓶' },
  { key: 'partial', label: '余瓶' },
]

const wake = computed<any>(() => {
  const groups: any[] = groupExpiringLockerGuests()
  const pending = groups.filter((g) => !(state.lockerRemindedGuests || {})[g.tail] && g.minDays <= 7)
  if (!pending.length) return { none: true, count: 0, sub: '本周临期存酒已全部跟进' }
  const urgent = pending.filter((g) => !wakeExpired(g.minDays)).sort((a, b) => a.minDays - b.minDays)
  const first = urgent[0] || pending[0]
  const shortWine = String((first.bottles && first.bottles[0] && first.bottles[0].wine) || '').split(' ')[0]
  const dayStr = wakeExpired(first.minDays) ? '已过期' : live.on && first.minDays === 0 ? '今日到期' : ('剩' + first.minDays + '天')
  return { none: false, count: pending.length, sub: first.guest + '《' + shortWine + '》' + dayStr }
})

const activeFilterCount = computed(() => {
  let n = 0
  if (qPhone.value.trim()) n++
  if (qCardNo.value.trim()) n++
  if (qTableNo.value.trim()) n++
  if (qCustomer.value.trim()) n++
  if (qProduct.value.trim()) n++
  if (qStoredFrom.value || qStoredTo.value) n++
  if (qExpireFrom.value || qExpireTo.value) n++
  if (qBottleType.value !== 'all') n++
  return n
})

function todayYmd(): string {
  return bizToday()
}

function remainLabel(remainPct: number): string {
  const rv = Number(remainPct || 0)
  if (rv >= 100) return '整瓶 1 支'
  const tenth = Math.max(1, Math.min(9, Math.round(rv / 10)))
  return '余瓶 0.' + tenth + ' 支'
}

function fmtDateTime(ms?: number | null): string {
  if (!ms) return ''
  const d = new Date(ms)
  if (Number.isNaN(d.getTime())) return ''
  const p = (n: number) => String(n).padStart(2, '0')
  return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

function demoWines(): Api.Wine[] {
  return (state.lockers || [])
    .filter((l: any) => l && l.occupied)
    .map((l: any, idx: number) => ({
      id: Number(l._id || (idx + 1)),
      customerName: l.guest || '客人',
      customerPhone: l.phone || null,
      phoneTail: l.tail || '',
      productName: l.wine || '存酒',
      tableNo: l.inUseTable || null,
      inUseTableNo: l.inUseTable || null,
      remain: Number(l._remain != null ? l._remain : (Number(l.remain || 10) * 10)),
      locker: l.slot || '',
      cardNo: l.cardNo || l.code || '',
      takeCode: l.takeCode || '',
      orderKey: 'D' + (l._id || (idx + 1)),
      status: 0,
      storedAt: Date.now() - idx * 3600000,
      storedDate: todayYmd(),
      storedByName: '吧台',
      expireAt: l._expireAt || todayYmd(),
      daysLeft: Number(l.expireDays || 0),
      expired: Number(l.expireDays || 0) < 0,
      phoneLocked: false,
      canTake: true,
      canUndo: false,
    }))
}

const displayedWines = computed<Api.Wine[]>(() => {
  if (live.on) return manageRows.value
  const ph = qPhone.value.trim()
  const cn = qCardNo.value.trim().toLowerCase()
  const tn = qTableNo.value.trim().toLowerCase()
  const cu = qCustomer.value.trim().toLowerCase()
  const pr = qProduct.value.trim().toLowerCase()
  const bt = qBottleType.value
  return demoWines().filter((w) => {
    if (ph && !String(w.phoneTail || '').includes(ph.slice(-4))) return false
    if (cn && !String(w.cardNo || '').toLowerCase().includes(cn) && !String(w.locker || '').toLowerCase().includes(cn)) return false
    if (tn && !String(w.tableNo || '').toLowerCase().includes(tn)) return false
    if (cu && !String(w.customerName || '').toLowerCase().includes(cu)) return false
    if (pr && !String(w.productName || '').toLowerCase().includes(pr)) return false
    if (bt === 'whole' && w.remain < 100) return false
    if (bt === 'partial' && !(w.remain > 0 && w.remain < 100)) return false
    return true
  })
})

// 按存酒单分组（#7b：从最近到过去）
const orderGroups = computed(() => {
  const map: Record<string, { key: string; customerName: string; phoneTail: string; tableNo: string; storedDate: string; storedAt: number; bottles: Api.Wine[] }> = {}
  const order: string[] = []
  displayedWines.value.forEach((w) => {
    const k = String(w.orderKey || ('W' + w.id))
    if (!map[k]) {
      map[k] = {
        key: k,
        customerName: w.customerName || '客人',
        phoneTail: w.phoneTail || '',
        tableNo: w.tableNo || '',
        storedDate: w.storedDate || fmtDateTime(w.storedAt),
        storedAt: Number(w.storedAt || 0),
        bottles: [],
      }
      order.push(k)
    }
    map[k].bottles.push(w)
  })
  return order.map((k) => map[k]).sort((a, b) => b.storedAt - a.storedAt)
})

// 按人分组（#7d：从最近到过去）
const personGroups = computed(() => {
  const map: Record<string, { key: string; customerName: string; phoneTail: string; latestAt: number; bottles: Api.Wine[] }> = {}
  const order: string[] = []
  displayedWines.value.forEach((w) => {
    const k = (w.customerPhone || w.phoneTail || '') + '::' + (w.customerName || '')
    if (!map[k]) {
      map[k] = {
        key: k,
        customerName: w.customerName || '客人',
        phoneTail: w.phoneTail || '',
        latestAt: Number(w.storedAt || 0),
        bottles: [],
      }
      order.push(k)
    }
    if (Number(w.storedAt || 0) > map[k].latestAt) map[k].latestAt = Number(w.storedAt || 0)
    map[k].bottles.push(w)
  })
  return order.map((k) => map[k]).sort((a, b) => b.latestAt - a.latestAt)
})

// 按酒分组（#7c：选酒看哪些存酒人有，点人订单去取）
const wineGroups = computed(() => {
  const map: Record<string, { productName: string; wholeCount: number; partialCount: number; guestKeys: Record<string, boolean>; bottles: Api.Wine[] }> = {}
  displayedWines.value.forEach((w) => {
    const pn = w.productName || '未命名酒水'
    if (!map[pn]) {
      map[pn] = { productName: pn, wholeCount: 0, partialCount: 0, guestKeys: {}, bottles: [] }
    }
    if (w.remain >= 100) map[pn].wholeCount++
    else map[pn].partialCount++
    map[pn].guestKeys[(w.phoneTail || '') + '_' + (w.customerName || '')] = true
    map[pn].bottles.push(w)
  })
  return Object.values(map)
    .map((g) => ({ ...g, guestCount: Object.keys(g.guestKeys).length }))
    .sort((a, b) => b.bottles.length - a.bottles.length)
})

let manageSeq = 0
async function fetchManage() {
  if (!live.on) return
  const seq = ++manageSeq
  manageLoading.value = true
  try {
    const res = await Api.getWineManage({
      phone: qPhone.value.trim() || undefined,
      cardNo: qCardNo.value.trim() || undefined,
      tableNo: qTableNo.value.trim() || undefined,
      customerName: qCustomer.value.trim() || undefined,
      productName: qProduct.value.trim() || undefined,
      storedFrom: qStoredFrom.value || undefined,
      storedTo: qStoredTo.value || undefined,
      expireFrom: qExpireFrom.value || undefined,
      expireTo: qExpireTo.value || undefined,
      bottleType: qBottleType.value,
      status: 'stored',
    })
    if (seq !== manageSeq) return
    manageCanViewAll.value = res.canViewAll !== false
    manageNeedPhone.value = !!res.needPhoneSearch
    manageReadonly.value = !!res.readonly
    manageRows.value = Array.isArray(res.list) ? res.list : []
  } catch (e: any) {
    if (seq === manageSeq) showToast((e && e.msg) || '加载存酒列表失败', true)
  } finally {
    if (seq === manageSeq) manageLoading.value = false
  }
}

let stockSeq = 0
async function fetchStock() {
  if (!live.on) {
    const list = demoWines()
    const total = list.length
    const whole = list.filter((x) => x.remain >= 100).length
    const partial = list.filter((x) => x.remain > 0 && x.remain < 100).length
    const expired = list.filter((x) => x.expired).length
    const byProd: Record<string, Api.WineStockRow> = {}
    list.forEach((w) => {
      if (stockBottleType.value === 'whole' && w.remain < 100) return
      if (stockBottleType.value === 'partial' && !(w.remain > 0 && w.remain < 100)) return
      const r = byProd[w.productName] || (byProd[w.productName] = {
        productId: 0, productName: w.productName, inStockCount: 0, wholeInStock: 0, partialInStock: 0,
        storedCount: 0, takenCount: 0, expiredCount: 0, netDelta: 0,
      })
      r.inStockCount++
      if (w.remain >= 100) r.wholeInStock++
      else r.partialInStock++
      r.storedCount++
      if (w.expired) r.expiredCount++
      r.netDelta = r.storedCount - r.takenCount - r.expiredCount
    })
    const items = Object.values(byProd)
    stockStats.value = {
      range: stockRange.value,
      bottleType: stockBottleType.value,
      totalStock: { total, whole, partial, expired },
      rangeSummary: {
        storedCount: items.reduce((s, x) => s + x.storedCount, 0),
        takenCount: 0,
        expiredCount: items.reduce((s, x) => s + x.expiredCount, 0),
        netDelta: items.reduce((s, x) => s + x.netDelta, 0),
      },
      items,
    }
    return
  }
  const seq = ++stockSeq
  stockLoading.value = true
  stockErr.value = ''
  try {
    const res = await Api.getWineStockStats({
      range: stockRange.value,
      startDate: stockRange.value === 'custom' ? (stockStart.value || todayYmd()) : undefined,
      endDate: stockRange.value === 'custom' ? (stockEnd.value || stockStart.value || todayYmd()) : undefined,
      bottleType: stockBottleType.value,
    })
    if (seq !== stockSeq) return
    stockStats.value = res
  } catch (e: any) {
    if (seq === stockSeq) stockErr.value = (e && e.msg) || '加载存酒库统计失败'
  } finally {
    if (seq === stockSeq) stockLoading.value = false
  }
}

let detailSeq = 0
async function openStockDetail(kind: 'store' | 'take', productName: string) {
  if (!live.on) {
    showToast('真数据模式下可查看单品存取明细')
    return
  }
  if (kind === 'take' && !isOwnerUser.value) {
    showToast('已取完酒水明细仅店主可查看', true)
    return
  }
  const seq = ++detailSeq
  detailModal.value = { kind, productName, loading: true, rows: [] }
  try {
    const rows = await Api.getWineStockDetail({
      kind,
      productName,
      range: stockRange.value,
      startDate: stockRange.value === 'custom' ? (stockStart.value || todayYmd()) : undefined,
      endDate: stockRange.value === 'custom' ? (stockEnd.value || stockStart.value || todayYmd()) : undefined,
      bottleType: stockBottleType.value,
    })
    if (seq !== detailSeq) return
    if (detailModal.value && detailModal.value.productName === productName && detailModal.value.kind === kind) {
      detailModal.value = { kind, productName, loading: false, rows: rows || [] }
    }
  } catch (e: any) {
    if (seq !== detailSeq) return
    if (detailModal.value) detailModal.value = { ...detailModal.value, loading: false }
    showToast((e && e.msg) || '加载明细失败', true)
  }
}

function resetManageFilters() {
  qPhone.value = ''
  qCardNo.value = ''
  qTableNo.value = ''
  qCustomer.value = ''
  qProduct.value = ''
  qStoredFrom.value = ''
  qStoredTo.value = ''
  qExpireFrom.value = ''
  qExpireTo.value = ''
  qBottleType.value = 'all'
  fetchManage()
}

function openTakeWine(w: Api.Wine) {
  const slotKey = (w.locker || '未编号') + '#' + w.id
  tmp.verifyPhone = ''
  tmp.activeLockerCard = {
    slot: slotKey,
    occupied: true,
    inUseTable: w.inUseTableNo || null,
    _inUseOrderId: w.inUseOrderId || null,
    _pid: (w as any).productId || 0,
    guest: w.customerName,
    phone: w.customerPhone || '',
    tail: w.phoneTail,
    wine: w.productName,
    cardNo: w.cardNo || '',
    takeCode: w.takeCode || '',
    remain: Math.max(1, Math.round((w.remain || 100) / 10)),
    expireDays: w.daysLeft,
    code: w.cardNo || ('1KB-' + (w.phoneTail || '')),
    pref: '',
    _id: w.id,
    _remain: w.remain,
    _expireAt: w.expireAt,
    _expired: w.expired,
  }
  openOverlay('LockerCardModal', { slot: slotKey })
}

function onPickRange(r: StockRange) {
  stockRange.value = r
  if (r === 'custom') {
    if (!stockStart.value) stockStart.value = todayYmd()
    if (!stockEnd.value) stockEnd.value = stockStart.value
  }
  fetchStock()
}

function onPickStockBt(bt: 'all' | 'whole' | 'partial') {
  stockBottleType.value = bt
  fetchStock()
}

watch(mode, (next) => {
  if (next === 'stock') fetchStock()
  else fetchManage()
})

// 取酒 / 延期 / 新存成功后通过显式版本号刷新，避免监听 state.lockers.length 产生多余请求或漏刷延期
watch(() => state._wineDirtySeq, () => {
  if (!live.on) return
  if (mode.value === 'stock') fetchStock()
  else if (manageCanViewAll.value || qPhone.value.trim().length >= 4) fetchManage()
})

onMounted(() => {
  stockStart.value = todayYmd()
  stockEnd.value = stockStart.value
  fetchManage()
})
</script>

<template>
  <view class="flex-1 flex flex-col overflow-hidden fade-in bg-[#09090D]" data-qa="lockers-view">
    <view class="px-5 pt-1 pb-2.5 flex items-center justify-between gap-2 border-b border-white/[0.07]" style="padding-right:var(--cap-right, 112px)">
      <view class="flex items-center gap-2 min-w-0">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center shrink-0" data-qa="lockers-back" @click="state.subScreen = null">‹</view>
        <view class="min-w-0">
          <view class="text-sm font-semibold text-[#F4F6FA] truncate">存取酒与存酒库</view>
          <view class="text-[10px] text-[#8E93A4] truncate">按单 / 按人 / 按酒取酒 · 整支取出 · 存酒库统计</view>
        </view>
      </view>
      <view v-if="!manageReadonly" class="lk-add-btn shrink-0" data-qa="lockers-add-btn" @click="openNewLockerModal('新存')">+ 存酒</view>
    </view>

    <!-- 0.9.0 #3 存酒到期唤醒条（有权查看全店存酒时展示） -->
    <view v-if="canViewAllPerm" class="px-4 pt-2.5 shrink-0">
      <view
        class="p-2.5 rounded-2xl flex items-center justify-between gap-2 border"
        :class="wake.none ? 'bg-white/[0.03] border-white/[0.07]' : 'bg-[#C4253D]/15 border-[#C4253D]/40'"
        data-qa="lockers-wake-banner"
        @click="openLockerExpiringModal()"
      >
        <view class="min-w-0 flex-1">
          <view class="flex items-center gap-1.5">
            <view v-if="!wake.none" class="w-1.5 h-1.5 rounded-full bg-[#C4253D] shrink-0"></view>
            <text class="text-xs font-semibold text-[#F4F6FA]">存酒到期唤醒</text>
            <text class="text-[11px] font-mono-num" :class="wake.none ? 'text-[#8E93A4]' : 'text-[#E06478]'">{{ wake.count }} 位待唤醒</text>
          </view>
          <view class="text-[10.5px] text-[#8E93A4] truncate mt-0.5">{{ wake.sub }}</view>
        </view>
        <text class="text-xs shrink-0" :class="wake.none ? 'text-[#9298AA]' : 'text-[#F07D92]'">{{ wake.none ? '查看 ›' : '去唤醒 ›' }}</text>
      </view>
    </view>

    <!-- 顶部分段：按单看 / 按人看 / 按酒看 / 存酒库 -->
    <view class="px-4 py-2 border-b border-white/[0.06] shrink-0 space-y-2">
      <view class="flex items-center gap-1.5">
        <view
          v-for="tb in MODE_TABS"
          :key="tb.key"
          class="lk-tab flex-1 text-center"
          :class="mode === tb.key ? 'lk-tab-on' : ''"
          :data-qa="tb.qa"
          @click="mode = tb.key"
        >{{ tb.label }}</view>
      </view>

      <!-- 模式 A：存取酒查询栏（#7a/d） -->
      <view v-if="mode !== 'stock'" class="space-y-2">
        <view class="flex items-center gap-2">
          <view class="lk-search-box flex-1">
            <text class="lk-search-ico">⌕</text>
            <input
              :value="qPhone"
              type="number"
              maxlength="11"
              class="lk-search-inp font-mono-num"
              :placeholder="manageCanViewAll ? '输客人手机号或后4位' : '输入手机号或后4位查询（必填）'"
              placeholder-style="color:#6E7588;"
              data-qa="wine-phone-input"
              @input="qPhone = val($event)"
              @confirm="fetchManage()"
            />
            <view v-if="qPhone" class="lk-search-clr" @click="qPhone = ''; fetchManage()">✕</view>
          </view>
          <view class="lk-tool-btn lk-tool-btn-red" data-qa="wine-search-btn" @click="fetchManage()">查询</view>
          <view v-if="manageCanViewAll" class="lk-tool-btn" :class="filterOpen || activeFilterCount > 0 ? 'lk-tool-btn-on' : ''" data-qa="wine-filter-toggle" @click="filterOpen = !filterOpen">
            筛选{{ activeFilterCount > 0 ? ' (' + activeFilterCount + ')' : '' }}
          </view>
        </view>

        <!-- 展开全维筛选（#7a：姓名/酒卡号/桌号/酒名/整瓶余瓶/存酒时间/到期时间） -->
        <view v-if="filterOpen && manageCanViewAll" class="lk-filter-panel space-y-2" data-qa="wine-filter-panel">
          <view class="grid grid-cols-2 gap-2">
            <input :value="qCustomer" class="lk-finp" placeholder="客户姓名" placeholder-style="color:#6E7588;" @input="qCustomer = val($event)" />
            <input :value="qProduct" class="lk-finp" placeholder="酒水名称" placeholder-style="color:#6E7588;" @input="qProduct = val($event)" />
            <input :value="qCardNo" class="lk-finp font-mono-num" placeholder="酒卡号 / 格口" placeholder-style="color:#6E7588;" @input="qCardNo = val($event)" />
            <input :value="qTableNo" class="lk-finp font-mono-num" placeholder="存酒桌号" placeholder-style="color:#6E7588;" @input="qTableNo = val($event)" />
          </view>
          <view class="grid grid-cols-2 gap-2 text-[11px]">
            <picker mode="date" :value="qStoredFrom || todayYmd()" @change="qStoredFrom = val($event)">
              <view class="lk-date-pick font-mono-num">存酒起：{{ qStoredFrom || '不限' }}</view>
            </picker>
            <picker mode="date" :value="qStoredTo || todayYmd()" @change="qStoredTo = val($event)">
              <view class="lk-date-pick font-mono-num">存酒止：{{ qStoredTo || '不限' }}</view>
            </picker>
            <picker mode="date" :value="qExpireFrom || todayYmd()" @change="qExpireFrom = val($event)">
              <view class="lk-date-pick font-mono-num">到期起：{{ qExpireFrom || '不限' }}</view>
            </picker>
            <picker mode="date" :value="qExpireTo || todayYmd()" @change="qExpireTo = val($event)">
              <view class="lk-date-pick font-mono-num">到期止：{{ qExpireTo || '不限' }}</view>
            </picker>
          </view>
          <view class="flex items-center justify-between gap-2 pt-1">
            <view class="flex items-center gap-1.5">
              <view
                v-for="bt in BOTTLE_TYPES"
                :key="'mbt-' + bt.key"
                class="lk-chip"
                :class="qBottleType === bt.key ? 'lk-chip-on' : ''"
                @click="qBottleType = bt.key"
              >{{ bt.label }}</view>
            </view>
            <view class="flex items-center gap-1.5">
              <view class="lk-chip" @click="resetManageFilters()">重置</view>
              <view class="lk-chip lk-chip-on" @click="filterOpen = false; fetchManage()">应用</view>
            </view>
          </view>
        </view>
      </view>

      <!-- 模式 B：存酒库时间与整瓶/余瓶筛选（#8a/b/d） -->
      <view v-else class="space-y-2">
        <view class="flex items-center gap-1.5 flex-wrap">
          <view
            v-for="rg in RANGE_TABS"
            :key="rg.key"
            class="lk-chip"
            :class="stockRange === rg.key ? 'lk-chip-on' : ''"
            :data-qa="'wine-stock-range-' + rg.key"
            @click="onPickRange(rg.key)"
          >{{ rg.label }}</view>
        </view>
        <view v-if="stockRange === 'custom'" class="flex items-center gap-2">
          <picker mode="date" :value="stockStart || todayYmd()" class="flex-1" @change="stockStart = val($event); fetchStock()">
            <view class="lk-date-pick font-mono-num">起：{{ stockStart || todayYmd() }}</view>
          </picker>
          <picker mode="date" :value="stockEnd || todayYmd()" class="flex-1" @change="stockEnd = val($event); fetchStock()">
            <view class="lk-date-pick font-mono-num">止：{{ stockEnd || todayYmd() }}</view>
          </picker>
        </view>
        <view class="flex items-center justify-between gap-2">
          <view class="flex items-center gap-1.5">
            <view
              v-for="bt in BOTTLE_TYPES"
              :key="'sbt-' + bt.key"
              class="lk-chip"
              :class="stockBottleType === bt.key ? 'lk-chip-on' : ''"
              :data-qa="'wine-stock-bt-' + bt.key"
              @click="onPickStockBt(bt.key)"
            >{{ bt.label }}</view>
          </view>
          <text v-if="stockStats && stockStats.startDate" class="text-[10px] text-[#7D8498] font-mono-num">
            {{ stockStats.startDate === stockStats.endDate ? stockStats.startDate : (stockStats.startDate + ' ~ ' + stockStats.endDate) }}
          </text>
          <text v-else class="text-[10px] text-[#7D8498]">全历史总存酒库</text>
        </view>
      </view>
    </view>

    <!-- 主内容区 -->
    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
      <view class="px-4 py-3 pb-8 k64-safe-b space-y-2.5">
        <!-- 存取酒管理列表（按单 / 按人 / 按酒） -->
        <template v-if="mode !== 'stock'">
          <view v-if="manageLoading" class="py-10 text-center text-xs text-[#7D8498]">加载中...</view>
          <view v-else-if="manageNeedPhone" class="py-10 text-center space-y-1.5" data-qa="wine-need-phone">
            <view class="text-sm font-medium text-[#CFD6E6]">请输入客人手机号或后 4 位查询</view>
            <view class="text-[11px] text-[#7D8498]">当前岗位未开启「查看全部存酒订单」，仅支持按手机号精确查找取酒</view>
          </view>
          <view v-else-if="!displayedWines.length" class="py-10 text-center text-xs text-[#7D8498]">暂无符合条件的在存酒水</view>

          <!-- 1) 按单看（#7b：整单展示，按存酒时间倒序） -->
          <template v-else-if="mode === 'order'">
            <view v-for="og in orderGroups" :key="og.key" class="p-3.5 rounded-2xl card-metal space-y-2.5" :data-qa="'wine-order-' + og.key">
              <view class="flex items-center justify-between gap-2 pb-2 border-b border-white/[0.06]">
                <view class="min-w-0">
                  <view class="flex items-center gap-1.5">
                    <text class="text-[13px] font-semibold text-[#F4F6FA] truncate">{{ og.customerName }}</text>
                    <text class="text-[11px] text-[#9DA4B8] font-mono-num">尾号 {{ og.phoneTail }}</text>
                    <text v-if="og.tableNo" class="lk-badge-silver font-mono-num">{{ og.tableNo }}</text>
                  </view>
                  <view class="text-[10px] text-[#7D8498] font-mono-num mt-0.5">存入 {{ og.storedDate }} · 共 {{ og.bottles.length }} 支</view>
                </view>
              </view>
              <view class="space-y-1.5">
                <view
                  v-for="b in og.bottles"
                  :key="b.id"
                  class="lk-bottle-row"
                  :data-qa="'wine-bottle-' + b.id"
                  @click="openTakeWine(b)"
                >
                  <view class="min-w-0 flex-1">
                    <view class="flex items-center gap-1.5">
                      <text class="text-xs font-medium text-[#F4F6FA] truncate">{{ b.productName }}</text>
                      <text class="lk-badge-remain font-mono-num">{{ remainLabel(b.remain) }}</text>
                    </view>
                    <view class="text-[10px] text-[#8E95A8] font-mono-num mt-0.5">
                      {{ b.cardNo ? ('卡号 ' + b.cardNo + ' · ') : '' }}{{ b.locker ? ('格口 ' + b.locker + ' · ') : '' }}{{ b.inUseTableNo ? ('在 ' + b.inUseTableNo + ' 饮用') : (b.expired ? '已过期' : ('到期 ' + b.expireAt)) }}
                    </view>
                  </view>
                  <view class="lk-take-pill">取酒</view>
                </view>
              </view>
            </view>
          </template>

          <!-- 2) 按人看（#7d：按最近存酒倒序） -->
          <template v-else-if="mode === 'person'">
            <view v-for="pg in personGroups" :key="pg.key" class="p-3.5 rounded-2xl card-metal space-y-2.5" :data-qa="'wine-person-' + pg.phoneTail">
              <view class="flex items-center justify-between gap-2 pb-2 border-b border-white/[0.06]">
                <view class="flex items-center gap-2 min-w-0">
                  <text class="text-[13.5px] font-semibold text-[#F4F6FA] truncate">{{ pg.customerName }}</text>
                  <text class="text-[11px] text-[#9DA4B8] font-mono-num">尾号 {{ pg.phoneTail }}</text>
                </view>
                <text class="text-[11px] text-[#CFD6E6] font-mono-num shrink-0">共 {{ pg.bottles.length }} 支</text>
              </view>
              <view class="space-y-1.5">
                <view v-for="b in pg.bottles" :key="b.id" class="lk-bottle-row" @click="openTakeWine(b)">
                  <view class="min-w-0 flex-1">
                    <view class="flex items-center gap-1.5">
                      <text class="text-xs font-medium text-[#F4F6FA] truncate">{{ b.productName }}</text>
                      <text class="lk-badge-remain font-mono-num">{{ remainLabel(b.remain) }}</text>
                    </view>
                    <view class="text-[10px] text-[#8E95A8] font-mono-num mt-0.5">
                      存入 {{ b.storedDate || fmtDateTime(b.storedAt) }}{{ b.locker ? (' · 格口 ' + b.locker) : '' }}{{ b.expired ? ' · 已过期' : (' · 剩' + b.daysLeft + '天') }}
                    </view>
                  </view>
                  <view class="lk-take-pill">取酒</view>
                </view>
              </view>
            </view>
          </template>

          <!-- 3) 按酒看（#7c：选酒看哪些存酒人有，点人订单去取） -->
          <template v-else-if="mode === 'wine'">
            <view v-for="wg in wineGroups" :key="wg.productName" class="rounded-2xl card-metal overflow-hidden" :data-qa="'wine-prod-' + wg.productName">
              <view class="p-3.5 flex items-center justify-between gap-2" @click="expandedWine = expandedWine === wg.productName ? '' : wg.productName">
                <view class="min-w-0 flex-1">
                  <view class="text-[13.5px] font-semibold text-[#F4F6FA] truncate">{{ wg.productName }}</view>
                  <view class="text-[10.5px] text-[#8E95A8] font-mono-num mt-0.5">
                    {{ wg.guestCount }} 位客人 · 整瓶 {{ wg.wholeCount }} · 余瓶 {{ wg.partialCount }}
                  </view>
                </view>
                <view class="flex items-center gap-2 shrink-0">
                  <text class="font-mono-num text-[16px] font-semibold text-[#CFD6E6]">{{ wg.bottles.length }} 支</text>
                  <text class="text-xs text-[#7D8498]">{{ expandedWine === wg.productName ? '▴' : '▾' }}</text>
                </view>
              </view>
              <view v-if="expandedWine === wg.productName" class="px-3.5 pb-3 pt-2 border-t border-white/[0.06] space-y-1.5">
                <view v-for="b in wg.bottles" :key="b.id" class="lk-bottle-row" @click="openTakeWine(b)">
                  <view class="min-w-0 flex-1">
                    <view class="flex items-center gap-1.5">
                      <text class="text-xs font-medium text-[#F4F6FA] truncate">{{ b.customerName }}</text>
                      <text class="text-[10.5px] text-[#9DA4B8] font-mono-num">尾号 {{ b.phoneTail }}</text>
                      <text class="lk-badge-remain font-mono-num">{{ remainLabel(b.remain) }}</text>
                    </view>
                    <view class="text-[10px] text-[#8E95A8] font-mono-num mt-0.5">
                      {{ b.cardNo ? ('卡号 ' + b.cardNo + ' · ') : '' }}存入 {{ b.storedDate || fmtDateTime(b.storedAt) }} · 到期 {{ b.expireAt }}
                    </view>
                  </view>
                  <view class="lk-take-pill">去取酒</view>
                </view>
              </view>
            </view>
          </template>
        </template>

        <!-- 存酒状况合并存酒库（#8a/b/c/d/e） -->
        <template v-else>
          <view v-if="stockLoading" class="py-10 text-center text-xs text-[#7D8498]">加载存酒库统计中...</view>
          <view v-else-if="stockErr" class="py-10 text-center text-xs text-[#E06478]">{{ stockErr }}</view>
          <template v-else-if="stockStats">
            <!-- 总存酒库概览（全时间当前在库） -->
            <view class="p-3.5 rounded-2xl card-metal space-y-2.5" data-qa="wine-total-stock-card">
              <view class="flex items-center justify-between">
                <text class="text-xs font-semibold text-[#F4F6FA]">总存酒库（当前全部在库）</text>
                <text class="font-mono-num text-base font-semibold silver-text">{{ stockStats.totalStock.total }} 支</text>
              </view>
              <view class="grid grid-cols-3 gap-2 text-center">
                <view class="p-2 rounded-xl bg-white/[0.03] border border-white/[0.06]">
                  <view class="text-[10px] text-[#8E95A8]">整瓶在库</view>
                  <view class="font-mono-num text-sm font-semibold text-[#F4F6FA] mt-0.5">{{ stockStats.totalStock.whole }}</view>
                </view>
                <view class="p-2 rounded-xl bg-white/[0.03] border border-white/[0.06]">
                  <view class="text-[10px] text-[#8E95A8]">余瓶在库</view>
                  <view class="font-mono-num text-sm font-semibold text-[#CFD6E6] mt-0.5">{{ stockStats.totalStock.partial }}</view>
                </view>
                <view class="p-2 rounded-xl bg-white/[0.03] border border-white/[0.06]">
                  <view class="text-[10px] text-[#8E95A8]">已过期在库</view>
                  <view class="font-mono-num text-sm font-semibold text-[#E06478] mt-0.5">{{ stockStats.totalStock.expired }}</view>
                </view>
              </view>
            </view>

            <!-- 区间存取净增概览 -->
            <view class="p-3 rounded-2xl bg-white/[0.03] border border-white/[0.07] grid grid-cols-4 gap-2 text-center font-mono-num" data-qa="wine-range-summary">
              <view>
                <view class="text-[10px] text-[#8E95A8]">存酒数</view>
                <view class="text-sm font-semibold text-[#F4F6FA] mt-0.5">{{ stockStats.rangeSummary.storedCount }}</view>
              </view>
              <view>
                <view class="text-[10px] text-[#8E95A8]">取酒数</view>
                <view class="text-sm font-semibold text-[#CFD6E6] mt-0.5">{{ stockStats.rangeSummary.takenCount }}</view>
              </view>
              <view>
                <view class="text-[10px] text-[#8E95A8]">过期数</view>
                <view class="text-sm font-semibold text-[#E06478] mt-0.5">{{ stockStats.rangeSummary.expiredCount }}</view>
              </view>
              <view>
                <view class="text-[10px] text-[#8E95A8]">可用净增</view>
                <view class="text-sm font-semibold mt-0.5" :style="stockStats.rangeSummary.netDelta >= 0 ? 'color:#CFD6E6;' : 'color:#E06478;'">
                  {{ stockStats.rangeSummary.netDelta > 0 ? ('+' + stockStats.rangeSummary.netDelta) : stockStats.rangeSummary.netDelta }}
                </view>
              </view>
            </view>

            <!-- 单品存酒状况（#8c/e：点存酒数/取酒数下钻明细） -->
            <view v-if="!stockStats.items.length" class="py-8 text-center text-xs text-[#7D8498]">当前筛选条件下无酒水存酒统计</view>
            <view v-for="row in stockStats.items" :key="row.productName" class="p-3.5 rounded-2xl card-metal space-y-2" :data-qa="'wine-stock-row-' + row.productName">
              <view class="flex items-center justify-between gap-2">
                <text class="text-[13px] font-semibold text-[#F4F6FA] truncate">{{ row.productName }}</text>
                <text class="text-[11px] font-mono-num text-[#CFD6E6] shrink-0">在库 {{ row.inStockCount }}（整{{ row.wholeInStock }}/余{{ row.partialInStock }}）</text>
              </view>
              <view class="grid grid-cols-4 gap-1.5 text-center font-mono-num">
                <view class="lk-stat-btn" :data-qa="'wine-drill-store-' + row.productName" @click="openStockDetail('store', row.productName)">
                  <view class="text-[9.5px] text-[#8E95A8]">存酒数 ›</view>
                  <view class="text-xs font-semibold text-[#F4F6FA] mt-0.5">{{ row.storedCount }}</view>
                </view>
                <view class="lk-stat-btn" :data-qa="'wine-drill-take-' + row.productName" @click="openStockDetail('take', row.productName)">
                  <view class="text-[9.5px] text-[#8E95A8]">{{ isOwnerUser ? '取酒数 ›' : '取酒数' }}</view>
                  <view class="text-xs font-semibold text-[#CFD6E6] mt-0.5">{{ row.takenCount }}</view>
                </view>
                <view class="lk-stat-cell">
                  <view class="text-[9.5px] text-[#8E95A8]">过期受理</view>
                  <view class="text-xs font-semibold text-[#E06478] mt-0.5">{{ row.expiredCount }}</view>
                </view>
                <view class="lk-stat-cell">
                  <view class="text-[9.5px] text-[#8E95A8]">可用净增</view>
                  <view class="text-xs font-semibold mt-0.5" :style="row.netDelta >= 0 ? 'color:#CFD6E6;' : 'color:#E06478;'">{{ row.netDelta > 0 ? ('+' + row.netDelta) : row.netDelta }}</view>
                </view>
              </view>
            </view>
          </template>
        </template>
      </view>
    </scroll-view>

    <!-- #8e 单品存酒/取酒订单明细下钻弹层 -->
    <view v-if="detailModal" class="lk-modal-mask" data-qa="wine-stock-detail-modal">
      <view class="lk-modal-bg" @touchmove.stop.prevent @click="detailModal = null"></view>
      <view class="relative z-10 w-full sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden">
        <view class="px-5 pt-3 pb-3 flex items-center justify-between border-b border-white/[0.08] shrink-0">
          <view class="min-w-0">
            <view class="text-sm font-semibold text-[#F4F6FA] truncate">{{ detailModal.productName }} · {{ detailModal.kind === 'store' ? '存酒明细' : '取酒明细' }}</view>
            <view class="text-[10.5px] text-[#8E95A8] font-mono-num mt-0.5">共 {{ detailModal.rows.length }} 条记录</view>
          </view>
          <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-xs text-center shrink-0" @click="detailModal = null">✕</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
          <view class="p-4 space-y-2 pb-6 k64-safe-b">
            <view v-if="detailModal.loading" class="py-10 text-center text-xs text-[#7D8498]">加载明细中...</view>
            <view v-else-if="!detailModal.rows.length" class="py-10 text-center text-xs text-[#7D8498]">该时间区间内暂无{{ detailModal.kind === 'store' ? '存酒' : '取酒' }}记录</view>
            <view v-for="d in detailModal.rows" :key="d.logId" class="p-3 rounded-xl bg-white/[0.035] border border-white/[0.07] space-y-1">
              <view class="flex items-center justify-between gap-2">
                <view class="flex items-center gap-1.5 min-w-0">
                  <text class="text-xs font-semibold text-[#F4F6FA] truncate">{{ d.customerName || '客人' }}</text>
                  <text class="text-[10.5px] text-[#9DA4B8] font-mono-num">尾号 {{ d.phoneTail }}</text>
                  <text class="lk-badge-remain font-mono-num">{{ remainLabel(d.remain) }}</text>
                </view>
                <text class="text-[10px] text-[#8E95A8] font-mono-num shrink-0">{{ fmtDateTime(d.operatedAt) }}</text>
              </view>
              <view class="text-[10.5px] text-[#7D8498] font-mono-num">
                {{ d.cardNo ? ('卡号 ' + d.cardNo + ' · ') : '' }}{{ d.locker ? ('格口 ' + d.locker + ' · ') : '' }}{{ d.tableNo ? ('桌号 ' + d.tableNo + ' · ') : '' }}经办 {{ d.operatedByName || '—' }}
              </view>
            </view>
          </view>
        </scroll-view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.lk-add-btn {
  padding: 6px 12px;
  border-radius: 999px;
  background: linear-gradient(135deg, #C4253D 0%, #8C1327 100%);
  color: #FFFFFF;
  font-size: 11.5px;
  font-weight: 600;
}
.lk-tab {
  padding: 6px 8px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.045);
  border: 0.5px solid rgba(255, 255, 255, 0.08);
  color: #9DA4B8;
  font-size: 11.5px;
}
.lk-tab-on {
  background: rgba(196, 37, 61, 0.24);
  border-color: rgba(224, 100, 120, 0.55);
  color: #FFF5F7;
  font-weight: 600;
}
.lk-search-box {
  height: 34px;
  padding: 0 10px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.055);
  border: 0.5px solid rgba(255, 255, 255, 0.10);
  display: flex;
  align-items: center;
  gap: 6px;
}
.lk-search-ico {
  font-size: 13px;
  color: #7D8498;
  flex-shrink: 0;
}
.lk-search-inp {
  flex: 1;
  min-width: 0;
  font-size: 12px;
  color: #F4F6FA;
}
.lk-search-clr {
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
.lk-tool-btn {
  height: 34px;
  padding: 0 11px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.055);
  border: 0.5px solid rgba(255, 255, 255, 0.10);
  color: #CFD6E6;
  font-size: 11px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.lk-tool-btn-on {
  background: rgba(196, 37, 61, 0.22);
  border-color: rgba(224, 100, 120, 0.48);
  color: #FFF5F7;
}
.lk-tool-btn-red {
  background: rgba(207, 214, 230, 0.14);
  border-color: rgba(207, 214, 230, 0.24);
  color: #F4F6FA;
  font-weight: 500;
}
.lk-filter-panel {
  padding: 10px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.035);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
}
.lk-finp {
  height: 32px;
  padding: 0 9px;
  border-radius: 9px;
  background: rgba(255, 255, 255, 0.055);
  border: 0.5px solid rgba(255, 255, 255, 0.10);
  font-size: 11.5px;
  color: #F4F6FA;
}
.lk-date-pick {
  height: 30px;
  padding: 0 9px;
  border-radius: 9px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
  color: #CFD6E6;
  display: flex;
  align-items: center;
  font-size: 10.5px;
}
.lk-chip {
  padding: 4px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
  color: #CFD6E6;
  font-size: 11px;
}
.lk-chip-on {
  background: rgba(196, 37, 61, 0.24);
  border-color: rgba(224, 100, 120, 0.55);
  color: #FFF5F7;
  font-weight: 600;
}
.lk-badge-silver {
  font-size: 9.5px;
  padding: 1px 6px;
  border-radius: 5px;
  background: rgba(255, 255, 255, 0.09);
  color: #CFD6E6;
}
.lk-badge-remain {
  font-size: 9.5px;
  padding: 1px 6px;
  border-radius: 5px;
  background: rgba(166, 208, 255, 0.14);
  color: #A6D0FF;
  flex-shrink: 0;
}
.lk-bottle-row {
  padding: 9px 10px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.03);
  border: 0.5px solid rgba(255, 255, 255, 0.06);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.lk-take-pill {
  padding: 4px 11px;
  border-radius: 999px;
  background: rgba(196, 37, 61, 0.20);
  border: 0.5px solid rgba(224, 100, 120, 0.45);
  color: #FFF5F7;
  font-size: 11px;
  font-weight: 500;
  flex-shrink: 0;
}
.lk-stat-btn {
  padding: 7px 4px;
  border-radius: 10px;
  background: rgba(207, 214, 230, 0.08);
  border: 0.5px solid rgba(207, 214, 230, 0.22);
}
.lk-stat-cell {
  padding: 7px 4px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.025);
  border: 0.5px solid rgba(255, 255, 255, 0.06);
}
.lk-modal-mask {
  position: fixed;
  inset: 0;
  z-index: 70;
  display: flex;
  flex-direction: column;
  justify-content: flex-end;
}
.lk-modal-bg {
  position: absolute;
  inset: 0;
  background: rgba(0, 0, 0, 0.80);
}
</style>
