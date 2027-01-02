<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 已结清待清台面板：照 Gemini 原型 openPendingClearSheet(tid) 里那一段 HTML 原样搬的。
// 打开：openOverlay('PendingClearSheet', { tid })。
import { computed, ref } from 'vue'
import { me, view } from '@/utils/session'
import { getWineOrderItems } from '@/api/bar'
import { live } from '../live'
import { state as coreState, closeOverlay, showToast } from '../core'
import { clearTableNow } from '../logic/tables'
import { startOrdering } from '../logic/ordering'

const props = defineProps<{ tid: string }>()
const state = coreState as any

const t = computed(() => state.tables.find((x: any) => x.id === props.tid))
const canStoreWine = computed(() => !live.on || !!(me.owner || !me.perms || !me.perms.extPerms || me.perms.extPerms.tableWineStore !== false))
const canStoreOther = computed(() => (live.on
  ? !!(me.owner || (me.perms && me.perms.extPerms && me.perms.extPerms.tableWineStore !== false && me.perms.extPerms.tableWineStoreOther === true))
  : state.role === 'boss'))
const storeOtherConfirmOpen = ref(false)
const storeLoading = ref(false)

// v1.7.0 #5 (L3 Helium P2-1)：待清台顺手存柜对齐桌台可存酒水范围与空态双分支（禁盲带不可存/已存满项）
async function onTapQuickStore() {
  if (!t.value || storeLoading.value) return
  if (live.on && !me.modules.includes('wine')) {
    return showToast('本店未开通存酒模块，无法登记存酒', true)
  }
  if (!canStoreWine.value) {
    return showToast('当前职位没有桌台存酒权限', true)
  }
  state.activeTableId = t.value.id
  state.activeSubBillIdx = 0
  const sb = (t.value.subBills || [])[0]
  const orderId = Number((sb && sb._orderId) || t.value._orderId || 0)
  if (!live.on) {
    const items: any[] = (sb && Array.isArray(sb.items)) ? sb.items : []
    const storable = items.filter((i: any) => i && !i.voided && !i._prepayPending && !i.swapDiffPending && (i._wine || i.isBottle))
    if (!storable.length) {
      if (canStoreOther.value) storeOtherConfirmOpen.value = true
      else showToast('当前桌台没有可存酒水', true)
      return
    }
    state.tableStoreItems = { orderId, tableNo: t.value.id, products: storable.filter((x: any) => !x._wine).map((x: any, idx: number) => ({ productId: x._pid || (1000 + idx), productName: x.name, quantity: x.qty || 1, stored: 0, left: x.qty || 1, storagePolicy: 2 })), inUseWines: [], customer: null, canStoreOther: canStoreOther.value, hasStorable: true }
    startOrdering('store', { storeScope: 'table' })
    return
  }
  if (!orderId) {
    if (canStoreOther.value) storeOtherConfirmOpen.value = true
    else showToast('当前桌台没有可存酒水', true)
    return
  }
  storeLoading.value = true
  try {
    const data: any = await getWineOrderItems(orderId)
    state.tableStoreItems = data
    const hasStorable = data && data.hasStorable != null
      ? !!data.hasStorable
      : (((data && data.products) || []).some((p: any) => (p.left != null ? Number(p.left) : (Number(p.quantity || 0) - Number(p.stored || 0))) > 0)
        || ((data && data.inUseWines) || []).length > 0)
    const allowOther = data && data.canStoreOther != null ? (!!data.canStoreOther && canStoreWine.value) : canStoreOther.value
    if (!hasStorable) {
      if (allowOther) storeOtherConfirmOpen.value = true
      else showToast('当前桌台没有可存酒水', true)
      return
    }
    startOrdering('store', { storeScope: 'table' })
  } catch (e: any) {
    showToast((e && (e.msg || e.message)) || '加载本桌可存酒水失败', true)
  } finally {
    storeLoading.value = false
  }
}

function confirmEnterOtherStore() {
  storeOtherConfirmOpen.value = false
  startOrdering('store', { storeScope: 'other' })
}

const canGoEod = computed(() => {
  if (!live.on) return state.role === 'boss'
  if (me.readOnly) return false
  if (me.owner && !view.ownOrPhone) return false
  return me.owner || !!(me.perms && me.perms.canShift && me.perms.canCash !== false)
})
function goDailyClose() {
  if (!live.on) {
    showToast('收银日结需登录真门店账号使用', true)
    return
  }
  closeOverlay()
  uni.navigateTo({ url: '/sub-report/biz/index?eod=1' })
}
</script>

<template>
  <view v-if="t" class="absolute inset-0 pointer-events-auto flex flex-col justify-end">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @click="closeOverlay()"></view>
    <view class="relative sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-5 pb-7 space-y-3.5">
      <view class="flex items-center justify-between">
        <view>
          <view class="font-display text-lg font-semibold">{{ t.id }} 已结清 · 待清台</view>
          <view class="text-xs text-[#8E93A4] mt-0.5">{{ t.vipHint || '账单已结清' }}</view>
        </view>
        <view class="w-8 h-8 rounded-full btn-dark text-xs flex items-center justify-center" @click="closeOverlay()">✕</view>
      </view>
      <view class="flex items-center gap-2">
        <view class="as-btn flex-1 py-3 rounded-full btn-dark text-xs text-center" @click="onTapQuickStore()">{{ storeLoading ? '读取可存酒水中…' : '客人有余酒？顺手存柜' }}</view>
        <view v-if="canGoEod" class="as-btn shrink-0 px-5 py-3 rounded-full btn-dark border border-white/[0.16] text-xs text-[#F3F4F8] text-center" data-qa="pcs-go-eod" @click="goDailyClose()">日结</view>
      </view>
      <view class="grid grid-cols-2 gap-2">
        <view class="as-btn py-3 rounded-full btn-silver text-xs text-center" @click="clearTableNow(tid, false)">确认清台</view>
        <view class="as-btn py-3 rounded-full btn-vapor text-xs text-center" @click="clearTableNow(tid, true)">清台并接新单</view>
      </view>
    </view>

    <!-- v1.7.0 #5：待清台本桌无可存酒水时自绘暗黑确认框（置于 .sheet-up 外） -->
    <view v-if="storeOtherConfirmOpen" class="k63-cfm-mask" data-qa="pcs-store-other-confirm">
      <view class="absolute inset-0 bg-black/80" @click="storeOtherConfirmOpen = false"></view>
      <view class="k63-cfm-card">
        <view class="text-sm font-semibold text-[#F4F6FA]">当前桌台暂无可存酒水</view>
        <view class="text-xs text-[#CFD6E6] leading-relaxed">当前桌台暂无可存酒水，是否进入其他存酒？</view>
        <view class="grid grid-cols-2 gap-2 pt-1">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="storeOtherConfirmOpen = false">取消</view>
          <view class="as-btn py-2.5 rounded-full btn-vapor text-xs text-center font-medium" @click="confirmEnterOtherStore()">其他存酒</view>
        </view>
      </view>
    </view>
  </view>
</template>
