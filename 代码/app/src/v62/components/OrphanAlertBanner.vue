<script setup lang="ts">
// 1.0.0 Batch 1（2A）：门店老板/店长工作台孤儿单（通道已扣款但本地未入账）显著告警条 + 二次确认一键原路退回
defineOptions({ options: { virtualHost: true } })
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import * as Api from '@/api/bar'
import { me } from '@/utils/session'
import { live } from '../live'
import { fmt, showToast } from '../core'

const orphans = ref<Api.PayOrphan[]>([])
const expanded = ref(false)
const busyId = ref<number | null>(null)
const modalOpen = ref(false)
let loadSeq = 0

const canSee = computed(() => {
  if (!live.on || me.readOnly) return false
  return !!(me.owner || (me.perms && (me.perms.canRefund || me.perms.canAdmin)))
})

const canRefund = computed(() => !me.readOnly && !!(me.owner || (me.perms && me.perms.canRefund)))

async function loadOrphans() {
  const seq = ++loadSeq
  if (!canSee.value) {
    orphans.value = []
    expanded.value = false
    return
  }
  try {
    const list = await Api.getShopOrphans(true)
    if (seq !== loadSeq || !canSee.value) return
    orphans.value = list
  } catch (_) {
    // 弱网瞬断保留旧列表不误消告警，仅切店/登出时清空
  }
}

function moneyYuan(fen: number) {
  return fmt((Number(fen) || 0) / 100)
}

function confirmRefund(row: Api.PayOrphan) {
  if (!canRefund.value) {
    showToast('当前岗位无退款权限，请联系店主处理', true)
    return
  }
  if (busyId.value != null || modalOpen.value) return
  modalOpen.value = true
  const amtText = moneyYuan(row.amount)
  const tbl = row.tableNo ? `${row.tableNo}桌 ` : ''
  // 2A 细化：一键原路退回前必须弹出二次确认，且微信 showModal 按钮文案严守 ≤4 字
  uni.showModal({
    title: '确认原路退回孤儿单？',
    content: `${tbl}${amtText}（通道已扣款但本地未入账）。请先核实该笔未在线下补记，确认后将原路退回客人账户。`,
    confirmText: '确认退回',
    cancelText: '再想想',
    success: async (res: any) => {
      if (!res || !res.confirm || res.cancel) return
      if (busyId.value != null) return
      busyId.value = row.id
      try {
        await Api.refundShopOrphan(row.id, '门店工作台确认原路退回', `orphan-${row.id}`)
        showToast(`${amtText} 已原路退回客人账户`)
        await loadOrphans()
      } catch (e: any) {
        showToast((e && e.msg) || '原路退回失败，请刷新核对', true)
      } finally {
        busyId.value = null
      }
    },
    complete: () => {
      modalOpen.value = false
    },
  })
}

watch(
  [canSee, () => live.on, () => me.shopId, () => me.userId],
  ([see]) => {
    loadSeq++
    orphans.value = []
    expanded.value = false
    busyId.value = null
    if (see) loadOrphans()
  },
)

function onOrphanReload(opts?: any) {
  loadOrphans()
  if (opts && opts.expand) expanded.value = true
}

onMounted(() => {
  loadOrphans()
  uni.$on('bar-orphan-reload', onOrphanReload)
})

onUnmounted(() => {
  uni.$off('bar-orphan-reload', onOrphanReload)
})

defineExpose({ reload: loadOrphans })
</script>

<template>
  <view v-if="canSee && orphans.length > 0" class="mb-3 rounded-2xl p-3" style="background:rgba(196,37,61,0.12);border:0.5px solid rgba(196,37,61,0.55);">
    <view class="flex items-center justify-between" @click="expanded = !expanded">
      <view class="flex items-center gap-2 min-w-0">
        <view class="rounded-full shrink-0" style="width:8px;height:8px;background:#C4253D;" />
        <text class="text-xs font-semibold truncate" style="color:#F5C2CA;">
          异常收款告警 · {{ orphans.length }} 笔通道已付未入账（孤儿单）
        </text>
      </view>
      <text class="text-xs shrink-0 ml-2" style="color:#CFD6E6;">{{ expanded ? '收起' : '去处理 ›' }}</text>
    </view>
    <view v-if="expanded" class="mt-2.5 flex flex-col gap-2">
      <view
        v-for="row in orphans"
        :key="row.id"
        class="rounded-xl p-2.5 flex items-center justify-between gap-2"
        style="background:rgba(15,15,20,0.88);border:0.5px solid rgba(255,255,255,0.08);"
      >
        <view class="min-w-0 flex-1">
          <view class="flex items-center gap-2">
            <text class="text-sm font-medium" style="color:#E5E8F0;font-variant-numeric:tabular-nums;">{{ moneyYuan(row.amount) }}</text>
            <text v-if="row.tableNo" class="text-xs" style="color:#9BA3B4;">{{ row.tableNo }}桌</text>
            <text class="text-xs" style="color:#7C8496;">{{ row.channel }}</text>
          </view>
          <view class="text-xs mt-0.5 truncate" style="color:#9BA3B4;">{{ row.note || '通道到账但订单已取消或结束，待原路退回' }}</view>
        </view>
        <view
          v-if="canRefund"
          class="px-3 py-1.5 rounded-full text-xs font-medium shrink-0"
          :style="busyId === row.id ? 'background:rgba(196,37,61,0.35);color:#E5E8F0;' : 'background:linear-gradient(135deg,#C4253D,#8C1327);color:#FFFFFF;'"
          @click.stop="confirmRefund(row)"
        >
          {{ busyId === row.id ? '退款中…' : '原路退回' }}
        </view>
      </view>
    </view>
  </view>
</template>
