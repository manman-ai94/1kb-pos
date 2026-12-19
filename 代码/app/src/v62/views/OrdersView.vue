<script setup lang="ts">
defineOptions({ options: { virtualHost: true } })
// 1.0.2 #6 今日订单升级：
// - 新增筛选框（台号 / 营销 / 下单人 / 支付方式）+ 重置
// - 默认按下单顺序排序（可切正序/倒序），顶部大数字保持本班实收总计不动
// - 放大桌台号字号，卡片清晰展示营销、下单人、支付方式与部分退标识
import { computed, onMounted, ref } from 'vue'
import { state as coreState, fmt } from '../core'
import { openOrderDetailModal } from '../logic/orders'
import { live as liveMode, refreshOrders } from '../live'

const state = coreState as any

const filterOpen = ref(false)
const fTable = ref('')
const fMarketing = ref('')
const fStaff = ref('')
const fPay = ref('')
/** asc = 按下单顺序正序（先下单在前），desc = 最新下单在前 */
const sortDir = ref<'asc' | 'desc'>('asc')

const PAY_OPTIONS = [
  { key: '', label: '全部方式' },
  { key: 'wx', label: '微信' },
  { key: 'ali', label: '支付宝' },
  { key: 'cash', label: '现金' },
  { key: 'member', label: '会员卡' },
  { key: 'group', label: '团购' },
  { key: 'credit', label: '签单' },
  { key: 'mix', label: '混合支付' },
]

const allOrders = computed<any[]>(() => state.orders || [])
const validOrders = computed(() => allOrders.value.filter((o: any) => !o.reversed))
// 顶部大数字始终保持本班实收总计，绝不因筛选乱跳造成误会
const sum = computed(() => validOrders.value.reduce((s: number, o: any) => s + (o._got != null ? o._got : o.tag === '签单' ? 0 : o.total), 0))

const tableOptions = computed<string[]>(() => {
  const set = new Set<string>()
  allOrders.value.forEach((o: any) => {
    if (o && o.table) set.add(String(o.table))
  })
  return Array.from(set).sort((a, b) => a.localeCompare(b, 'zh-CN', { numeric: true }))
})

const marketingOptions = computed<string[]>(() => {
  const set = new Set<string>()
  allOrders.value.forEach((o: any) => {
    set.add(o.marketing ? String(o.marketing) : '自来客')
  })
  return Array.from(set)
})

const staffOptions = computed<string[]>(() => {
  const set = new Set<string>()
  allOrders.value.forEach((o: any) => {
    if (o.staff) set.add(String(o.staff))
  })
  return Array.from(set)
})

const activeFilterCount = computed(() => {
  let n = 0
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
    if (ft && String(o.table || '') !== ft) return false
    if (mk) {
      const om = o.marketing ? String(o.marketing) : '自来客'
      if (om !== mk) return false
    }
    if (st && String(o.staff || '') !== st) return false
    if (py) {
      if (py === 'mix') {
        if (o.channel !== 'mix') return false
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
  fTable.value = ''
  fMarketing.value = ''
  fStaff.value = ''
  fPay.value = ''
}

function toggleSort() {
  sortDir.value = sortDir.value === 'asc' ? 'desc' : 'asc'
}

onMounted(() => {
  if (liveMode.on) refreshOrders().catch(() => {})
})
</script>

<template>
  <view class="flex-1 flex flex-col overflow-hidden fade-in bg-[#09090D]" data-qa="orders-view">
    <view class="px-5 pt-1 pb-2.5 border-b border-white/[0.06]" style="padding-right:var(--cap-right, 112px)">
      <view class="flex items-center gap-2.5">
        <view v-if="state.subScreen === 'orders'" class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" hover-class="k63-press" :hover-stay-time="70" data-qa="orders-back" @click="state.subScreen = null">‹</view>
        <view class="min-w-0">
          <view class="flex items-baseline gap-2">
            <text class="font-mono-num text-[24px] font-medium silver-text">{{ fmt(sum) }}</text>
            <text class="text-[11px] text-[#8E93A4] font-mono-num">{{ activeFilterCount > 0 ? '筛选 ' + filteredOrders.length + ' / ' + allOrders.length + ' 笔' : '本班 ' + validOrders.length + ' 笔实收' }}</text>
          </view>
          <view class="text-[10px] text-[#6A6E80] mt-0.5">{{ state.shift.name }} · {{ liveMode.on ? '已结实收，不含签单与未结桌扫码' : '支持原位改收款方式、复台或全退冲回' }}</view>
        </view>
      </view>
    </view>

    <!-- 1.0.4 #2 改为直接筛选桌台（不打字输入）+ 多维筛选与排序工具条 -->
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

      <!-- 展开多维筛选：桌台 / 支付方式 / 营销 / 下单人（42vh 封顶滚动防大店桌号挤占订单列表） -->
      <view v-if="filterOpen" class="ord-filter-panel" data-qa="orders-filter-panel">
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="no-scrollbar" style="max-height:42vh;">
          <view class="space-y-2.5" style="padding-right:2px;">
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
              <view class="ord-flbl">支付方式</view>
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

            <view v-if="marketingOptions.length" class="space-y-1.5">
              <view class="ord-flbl">营销</view>
              <view class="flex flex-wrap gap-1.5">
                <view class="ord-fchip" :class="fMarketing === '' ? 'ord-fchip-on' : ''" @click="fMarketing = ''">全部</view>
                <view
                  v-for="m in marketingOptions"
                  :key="m"
                  class="ord-fchip"
                  :class="fMarketing === m ? 'ord-fchip-on' : ''"
                  @click="fMarketing = m"
                >{{ m }}</view>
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

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar">
      <view class="px-4 py-3 space-y-2.5 pb-6">
        <view v-if="liveMode.on && liveMode.ready && !allOrders.length" class="text-xs text-[#6A6E80] text-center py-6">这一班还没有结过账的单</view>
        <view v-else-if="!filteredOrders.length" class="text-xs text-[#6A6E80] text-center py-6">当前筛选条件下没有匹配订单</view>

        <view
          v-for="o in filteredOrders"
          :key="o.id"
          class="p-3.5 rounded-2xl card-metal flex items-center justify-between gap-3 cursor-pointer active:scale-[0.99] transition-transform"
          :data-qa="'order-row-' + o.id"
          @click="openOrderDetailModal(o.id)"
        >
          <view class="flex items-center gap-3 min-w-0 flex-1">
            <view class="ord-tno-badge">
              <text class="font-display ord-tno-txt">{{ o.table }}</text>
            </view>
            <view class="min-w-0 flex-1">
              <view class="flex items-center flex-wrap gap-1.5">
                <text class="text-[11.5px] font-medium" style="color:#DCE1EC;">{{ o.pay }}</text>
                <text v-if="o.reversed" class="ord-tag-red">已冲回</text>
                <text v-else-if="o._refunded > 0" class="ord-tag-red">部分退</text>
                <text v-if="o.tag" class="ord-tag-silver">{{ o.tag }}</text>
              </view>
              <view class="text-[10.5px] text-[#8E95A8] mt-1 truncate">
                营销 {{ o.marketing || '自来客' }} · 下单 {{ o.staff || '—' }}
              </view>
              <view class="text-[10px] mt-0.5 font-mono-num" style="color:#6E7588;">
                下单 {{ o.openedTime || o.time }} · 结清 {{ o.time }} · {{ (o.lines || []).length }} 项
              </view>
            </view>
          </view>
          <view class="text-right shrink-0">
            <view class="font-mono-num text-[17px] font-medium" :class="o.reversed ? 'line-through text-[#6A6E80]' : 'text-[#F3F4F8]'">{{ fmt(o.total) }}</view>
            <view v-if="!o.reversed && o._refunded > 0" class="text-[10px] font-mono-num text-[#E06478]">已退 {{ fmt(o._refunded) }}</view>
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
.ord-tno-txt {
  font-size: 19px;
  font-weight: 700;
  color: #F4F6FA;
  line-height: 1.1;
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
</style>
