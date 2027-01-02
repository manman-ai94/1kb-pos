<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 0.8.0 #11 登记存酒升级：
// - 桌台勾选多个商品时全部带入展示，支持逐款调数量或移除；
// - 存酒名称禁止手动输入，点选名称处从店内酒水单多选；
// - 去掉「剩余成数」那一行，默认整支入柜；
// - 「口味备注」改为「备注」；手机号在前必填、姓名选填。
import { computed, onMounted, ref } from 'vue'
import { me } from '@/utils/session'
import { state as coreState, tmp as coreTmp, closeOverlay, showToast } from '../core'
import { commitNewLocker } from '../logic/lockers'
import { live as liveOn, tableCustomerPhone } from '../live'

const props = defineProps<{ slot: string; fromTable?: string }>()

const state = coreState as any
const tmp = coreTmp as any
const val = (e: any) => e.detail.value
const autoPhoneHint = ref<string>('')
const canStoreOther = computed<boolean>(() =>
  liveOn.on ? !!(me.owner || (me.perms && me.perms.extPerms && me.perms.extPerms.tableWineStore !== false && me.perms.extPerms.tableWineStoreOther === true)) : state.role === 'boss',
)

// 1.0.10 昨日-20：顶部桌台下拉框（默认不选桌台即吧台直存；若从桌台进入默认带入该桌）
const pickedTable = ref<string>(props.fromTable || '')
const openTables = computed<any[]>(() =>
  (state.tables || []).filter((x: any) => x && x.status !== 'empty' && x.status !== 'reserved' && x.status !== 'sharing'),
)
const tablePickerLabels = computed<string[]>(() => ['不选桌台（吧台直存）', ...openTables.value.map((x: any) => String(x.id))])
const tablePickerIdx = computed<number>(() => {
  if (!pickedTable.value) return 0
  const idx = openTables.value.findIndex((x: any) => String(x.id) === pickedTable.value)
  return idx >= 0 ? idx + 1 : 0
})

const autoFilledPhone = ref<string>('')

function syncTableBind(tid: string, isUserSwitch = false) {
  pickedTable.value = tid
  autoPhoneHint.value = ''
  // Helium P1-4 防串客/串单：切桌时清掉上一桌自动带入的手机号，并剥离原桌 fromOrder 标记
  if (isUserSwitch) {
    if (autoFilledPhone.value && tmp.nlPhone === autoFilledPhone.value) {
      tmp.nlPhone = ''
    }
    autoFilledPhone.value = ''
    if (Array.isArray(tmp.nlItems) && tmp.nlItems.some((x: any) => x && x.fromOrder)) {
      tmp.nlItems = tmp.nlItems.map((x: any) => (x && x.fromOrder ? { ...x, fromOrder: false } : x))
    }
  }
  if (!tid) {
    tmp.nlOrderId = 0
    return
  }
  const tbl = (state.tables || []).find((x: any) => x.id === tid)
  const sbs = tbl && Array.isArray(tbl.subBills) ? tbl.subBills : []
  const subIdx = tid === props.fromTable ? (state.activeSubBillIdx || 0) : 0
  const sb = sbs[subIdx] || sbs[0]
  tmp.nlOrderId = sb && sb._orderId ? Number(sb._orderId) : 0
  if (liveOn.on) {
    const tc = tableCustomerPhone(tid, subIdx)
    if (tc.phone && !tmp.nlPhone) {
      tmp.nlPhone = tc.phone
      autoFilledPhone.value = tc.phone
      autoPhoneHint.value = '已自动带入本桌客户手机号'
    } else if (!tmp.nlPhone && tc.tail) {
      autoPhoneHint.value = `本桌登记尾号 ${tc.tail}（存酒需核对完整 11 位手机号）`
    }
  } else if (tbl && /^1\d{10}$/.test(String(tbl.reservePhone || '')) && !tmp.nlPhone) {
    tmp.nlPhone = String(tbl.reservePhone)
    autoFilledPhone.value = String(tbl.reservePhone)
    autoPhoneHint.value = '已自动带入本桌客户手机号'
  }
}

function onPickStoreTable(e: any) {
  const idx = Number((e && e.detail && e.detail.value) || 0)
  const nextTid = idx > 0 && openTables.value[idx - 1] ? String(openTables.value[idx - 1].id) : ''
  syncTableBind(nextTid, true)
}

onMounted(() => {
  syncTableBind(props.fromTable || '', false)
})

const pickerOpen = ref<boolean>(false)
const pickCat = ref<string>('全部')
const pickQuery = ref<string>('')

const selectedItems = computed<any[]>(() => (Array.isArray(tmp.nlItems) ? tmp.nlItems : []))
const allFromTake = computed<boolean>(() => selectedItems.value.length > 0 && selectedItems.value.every((x: any) => !!(x && x.fromTake && Number(x.lockerId) > 0)))
const hasTakeReturn = computed<boolean>(() => selectedItems.value.some((x: any) => !!(x && x.fromTake && Number(x.lockerId) > 0)))

const menuProducts = computed<any[]>(() => {
  const nonGrp = (state.menu || []).filter((m: any) => m && !m.isGroupPkg && !m.isCombo)
  const marked = nonGrp.filter((m: any) => Number(m.storagePolicy) > 0 || !!m.canStore)
  return marked.length ? marked : nonGrp
})
const menuCats = computed<string[]>(() => {
  const set = new Set<string>()
  menuProducts.value.forEach((m: any) => { if (m.cat) set.add(String(m.cat)) })
  return ['全部', ...Array.from(set)]
})
const filteredMenu = computed<any[]>(() => {
  const q = pickQuery.value.trim().toLowerCase()
  return menuProducts.value.filter((m: any) => {
    if (pickCat.value !== '全部' && m.cat !== pickCat.value) return false
    if (q && !String(m.name || '').toLowerCase().includes(q)) return false
    return true
  })
})

function isPicked(m: any): boolean {
  // L3 Carbon P1-4：仅匹配「其他存酒」自由补选项，绝不把本桌 fromOrder 项误判为补选项而点击删除
  return selectedItems.value.some((x: any) => !x.lockerId && !x.fromOrder && ((m._id && x.productId === m._id) || x.name === m.name))
}

function toggleMenuPick(m: any) {
  const list = [...selectedItems.value]
  const idx = list.findIndex((x: any) => !x.lockerId && !x.fromOrder && ((m._id && x.productId === m._id) || x.name === m.name))
  if (idx >= 0) {
    list.splice(idx, 1)
  } else {
    const curBottles = list.filter((x: any) => !(x && x.fromTake && x.lockerId)).reduce((s: number, x: any) => s + (Number(x.qty) || 0), 0)
    if (curBottles + 1 > 99) {
      showToast('单次批量存酒最多 99 支', true)
      return
    }
    list.push({ productId: m._id || undefined, name: m.name, qty: 1, remain: 100, fromOrder: false, storagePolicy: m.storagePolicy != null ? Number(m.storagePolicy) : 2 })
  }
  tmp.nlItems = list
  tmp.nlWine = list.map((x: any) => x.name).join('、')
}

function isWholeOnlyItem(item: any): boolean {
  if (!item) return false
  if (item.storagePolicy != null) return Number(item.storagePolicy) === 1
  const hit = (state.menu || []).find((m: any) => m && ((item.productId && Number(m._id) === Number(item.productId)) || m.name === item.name))
  return !!(hit && Number(hit.storagePolicy) === 1)
}

function itemRemainLabel(r: any): string {
  const rv = r == null ? 100 : Number(r)
  if (!Number.isFinite(rv) || rv < 10) return '余瓶 0.1 支'
  if (rv >= 100) return '整瓶 1 支'
  const tenth = Math.max(1, Math.min(9, Math.round(rv / 10)))
  return '余瓶 0.' + tenth + ' 支'
}

function remainCapOf(item: any): number {
  const raw = item && item.origRemain != null ? Number(item.origRemain) : (item && item.remain != null ? Number(item.remain) : 100)
  return Number.isFinite(raw) && raw >= 10 && raw <= 100 ? raw : 100
}

function remainChipsFor(item: any): { val: number; label: string }[] {
  // 1.1.3 #14：仅整支可存商品（storagePolicy === 1）只允许选整瓶 1支，禁止选 0.8/0.5/0.3 支
  if (isWholeOnlyItem(item)) {
    return [{ val: 100, label: '整瓶 1支（仅整支可存）' }]
  }
  const base = [
    { val: 100, label: '整瓶 1支' },
    { val: 80, label: '0.8支' },
    { val: 50, label: '0.5支' },
    { val: 30, label: '0.3支' },
  ]
  if (item && item.fromTake && item.lockerId) {
    const cap = remainCapOf(item)
    const filtered = base.filter((x) => x.val <= cap)
    if (!filtered.some((x) => x.val === cap) && cap >= 10 && cap <= 100) {
      const tenth = Math.max(1, Math.min(9, Math.round(cap / 10)))
      filtered.unshift({ val: cap, label: cap >= 100 ? '整瓶 1支' : '0.' + tenth + '支' })
    }
    return filtered.length ? filtered : [{ val: cap, label: itemRemainLabel(cap) }]
  }
  return base
}

function setItemRemain(idx: number, v: number) {
  const list = [...selectedItems.value]
  const cur = list[idx]
  if (!cur) return
  if (isWholeOnlyItem(cur) && v !== 100) return
  if (cur.fromTake && cur.lockerId && v > remainCapOf(cur)) return
  // L3 Carbon P1-4：开封余瓶(remain < 100)后端严格限定单瓶登记，数量>1时自动收敛为1并提示防提交报错
  if (v < 100 && Number(cur.qty) > 1) {
    list[idx] = { ...cur, remain: v, qty: 1 }
    showToast('开封余瓶需按单瓶登记，已自动调整为 1 支')
  } else {
    list[idx] = { ...cur, remain: v }
  }
  tmp.nlItems = list
}

function stepItemQty(idx: number, delta: number) {
  const list = [...selectedItems.value]
  if (!list[idx]) return
  if (delta > 0 && Number(list[idx].remain != null ? list[idx].remain : 100) < 100) {
    showToast('开封余瓶每次只能存 1 瓶，请按单瓶分别登记', true)
    return
  }
  const otherBottles = list.reduce((s: number, x: any, i: number) => (i === idx || (x && x.fromTake && x.lockerId) ? s : s + (Number(x.qty) || 0)), 0)
  const cap = Math.min(list[idx].maxQty != null ? Math.max(1, Number(list[idx].maxQty) || 1) : 99, Math.max(1, 99 - otherBottles))
  const next = (Number(list[idx].qty) || 1) + delta
  if (next <= 0) list.splice(idx, 1)
  else if (delta > 0 && next > cap) {
    showToast(list[idx].maxQty != null && next > Number(list[idx].maxQty) ? `本桌该款最多还可存 ${list[idx].maxQty} 支` : '单次批量存酒最多 99 支', true)
    return
  } else {
    list[idx] = { ...list[idx], qty: Math.min(cap, next) }
  }
  tmp.nlItems = list
  tmp.nlWine = list.map((x: any) => x.name).join('、')
}

function removeItem(idx: number) {
  const list = [...selectedItems.value]
  list.splice(idx, 1)
  tmp.nlItems = list
  tmp.nlWine = list.map((x: any) => x.name).join('、')
}
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up k63-td-sheet k63-td-tall flex flex-col overflow-hidden" data-qa="new-locker-modal">
      <view class="k63-op-grabber"></view>
      <view class="px-5 pb-3 border-b border-white/[0.06] shrink-0">
        <view class="k63-op-head">
          <view class="k63-op-head-l">
            <view class="k63-op-back" @click="closeOverlay()">‹</view>
            <view class="min-w-0">
              <view class="text-sm font-semibold text-[#F3F4F8]">{{ allFromTake ? '原瓶回存入柜' : slot + ' 登记存酒' }}{{ pickedTable ? ' · ' + pickedTable : '' }}</view>
              <view class="text-[10px] text-[#8E93A4] mt-0.5">{{ allFromTake ? '沿用原客存酒卡与余量归柜，不新增重复存酒' : '从酒水单选择商品（支持多选）· 手机号必填' }}</view>
            </view>
          </view>
        </view>
      </view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0">
        <view class="p-5 space-y-3">

      <!-- 1.0.10 昨日-20 & v1.7.0 #5：无「其他存酒」权限锁定当前桌台，禁止切为无桌直存 -->
      <view v-if="!allFromTake">
        <picker v-if="canStoreOther" mode="selector" :range="tablePickerLabels" :value="tablePickerIdx" @change="onPickStoreTable">
          <view class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.12] flex items-center justify-between text-xs" data-qa="nl-table-picker">
            <text class="text-[#8E95A8]">关联桌台（可选）</text>
            <text class="font-mono-num text-[#F3F4F8]">{{ pickedTable || '不选桌台（吧台直存）' }} ▾</text>
          </view>
        </picker>
        <view v-else class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] flex items-center justify-between text-xs" data-qa="nl-table-locked">
          <text class="text-[#8E95A8]">关联桌台</text>
          <text class="font-mono-num text-[#CFD6E6]">{{ pickedTable || '当前桌台' }} · 仅限本桌可存酒水</text>
        </view>
      </view>

      <!-- #11 & v1.7.0 #5：无「其他存酒」权限时隐藏全店酒水单补选入口，严防绕过本桌可存范围 -->
      <view class="space-y-2">
        <view
          v-if="canStoreOther"
          class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.14] flex items-center justify-between text-xs"
          data-qa="nl-wine-picker-trigger"
          @click="pickerOpen = !pickerOpen"
        >
          <text :class="selectedItems.length ? 'text-[#F3F4F8]' : 'text-[#6A6E80]'">
            {{ selectedItems.length ? `已选 ${selectedItems.length} 款存酒商品（点此增减）` : '点击从酒水单选择存酒商品（支持多选）' }}
          </text>
          <text class="text-[#CFD6E6]">{{ pickerOpen ? '收起 ▴' : '选择 ▾' }}</text>
        </view>

        <!-- 已选存酒商品清单 -->
        <view v-if="selectedItems.length" class="space-y-1.5" style="max-height:220px;overflow-y:auto" data-qa="nl-selected-list">
          <view
            v-for="(item, idx) in selectedItems"
            :key="(item.productId || item.name) + '-' + idx"
            class="px-3 py-2 rounded-xl card-metal space-y-1.5 text-xs"
          >
            <view class="flex items-center justify-between gap-2">
              <view class="min-w-0 flex-1">
                <text class="text-[#F3F4F8] truncate">{{ item.name }}</text>
                <view v-if="item.fromTake && item.lockerId" class="text-[10px] text-[#9DA4B8] font-mono-num">原瓶归柜 · {{ itemRemainLabel(item.remain) }}{{ item.origSlot && item.origSlot !== '未编号' ? ' · 原' + item.origSlot : '' }}</view>
              </view>
              <view class="flex items-center gap-2 shrink-0">
                <view v-if="!(item.fromTake && item.lockerId)" class="k63-ord-step">
                  <view class="k63-ord-sbtn font-mono-num" @click="stepItemQty(idx, -1)">−</view>
                  <text class="k63-ord-sqty font-mono-num">{{ item.qty }}</text>
                  <view class="k63-ord-sbtn k63-ord-sbtn-p font-mono-num" @click="stepItemQty(idx, 1)">+</view>
                </view>
                <text v-else class="text-[10.5px] text-[#CFD6E6] font-mono-num">×1</text>
                <text class="text-[11px] text-[#8E93A4]" @click="removeItem(idx)">✕</text>
              </view>
            </view>
            <view class="flex flex-wrap gap-1.5 pt-1 border-t border-white/[0.05]">
              <view
                v-for="opt in remainChipsFor(item)"
                :key="opt.val"
                class="as-btn px-2 py-0.5 rounded-full text-[10px] font-mono-num"
                :class="(Number(item.remain != null ? item.remain : 100) === opt.val) ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'"
                @click="setItemRemain(idx, opt.val)"
              >{{ opt.label }}</view>
            </view>
          </view>
        </view>

        <!-- 酒水单多选下拉区（仅拥有「其他存酒」权限可展开） -->
        <view v-if="canStoreOther && pickerOpen" class="p-3 rounded-2xl bg-[#09090D] border border-white/[0.12] space-y-2" data-qa="nl-menu-picker">
          <input
            :value="pickQuery"
            placeholder="搜酒水名称"
            placeholder-style="color:#5E667A"
            class="w-full px-3 py-2 rounded-xl bg-[#09090D] border border-white/[0.1] text-xs text-[#F3F4F8]"
            @input="pickQuery = val($event)"
          />
          <view class="k63-sm-chip-row no-scrollbar">
            <view
              v-for="c in menuCats"
              :key="c"
              class="k63-sm-chip"
              :class="pickCat === c ? 'k63-sm-chip-on' : ''"
              @click="pickCat = c"
            >{{ c }}</view>
          </view>
          <view class="space-y-1" style="max-height:150px;overflow-y:auto">
            <view v-if="!filteredMenu.length" class="py-4 text-center text-[11px] text-[#6A6E80]">未找到对应酒水</view>
            <view
              v-for="m in filteredMenu"
              :key="m.id"
              class="px-3 py-2 rounded-xl flex items-center justify-between text-xs"
              :class="isPicked(m) ? 'card-crimson' : 'card-metal'"
              :data-qa="'nl-pick-' + m.id"
              @click="toggleMenuPick(m)"
            >
              <view class="flex items-center gap-2 min-w-0">
                <view class="k63-td-chk" :class="isPicked(m) ? 'k63-td-chk-on' : ''">{{ isPicked(m) ? '✓' : '' }}</view>
                <text class="text-[#F3F4F8] truncate">{{ m.name }}</text>
              </view>
              <text class="text-[10.5px] text-[#8E93A4] shrink-0">{{ m.cat }}</text>
            </view>
          </view>
        </view>
      </view>

      <!-- #8 手机号在前必填，姓名在后可不填（纯取酒回存沿用原瓶客信息，手机号选填） -->
      <view v-if="!allFromTake" class="grid grid-cols-2 gap-2">
        <input type="number" :maxlength="11" :value="tmp.nlPhone" placeholder="手机号（必填）" placeholder-style="color:#6A6E80" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.14] font-mono-num text-xs text-[#F3F4F8]" data-qa="nl-phone" @input="tmp.nlPhone = val($event)" />
        <input :maxlength="16" :value="tmp.nlGuest" placeholder="姓名（可不填）" placeholder-style="color:#6A6E80" class="px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" data-qa="nl-guest" @input="tmp.nlGuest = val($event)" />
      </view>
      <view v-else class="px-3 py-2 rounded-xl bg-white/[0.04] text-[11px] text-[#CFD6E6]">
        原存酒卡已绑定客人信息（{{ tmp.nlGuest || '原存酒客人' }}），确认后直接原瓶归柜并从本桌移除饮用态。
      </view>
      <view v-if="!allFromTake && autoPhoneHint" class="text-[10.5px] text-[#CFD6E6] px-1" data-qa="nl-auto-phone-hint">{{ autoPhoneHint }}</view>

      <!-- #11 口味备注改为备注；去掉剩余成数那一行 -->
      <input v-if="!allFromTake" :value="tmp.nlPref" placeholder="备注（选填）" placeholder-style="color:#6A6E80" :maxlength="40" class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-xs text-[#F3F4F8]" data-qa="nl-remark" @input="tmp.nlPref = val($event)" />
        </view>
      </scroll-view>

      <view class="px-5 pt-3 pb-6 border-t border-white/[0.06] shrink-0 k64-safe-b">
        <view class="as-btn w-full py-3 rounded-full btn-vapor text-xs text-center font-medium" data-qa="nl-submit" @click="commitNewLocker(slot)">{{ allFromTake ? '确认原瓶回存入柜' : hasTakeReturn ? '确认归柜并登记新存酒' : '确认入柜并生成存酒黑卡' }}</view>
      </view>
    </view>
  </view>
</template>
