<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 1.5.0 #9（K2）签单未回款账本弹层重构：
// - 82vh 弹性抽屉 + 左上角 ‹ 返回（避让微信右上角胶囊）
// - 顶部固定回款支付方式选择 + 中间 scroll-view 流畅滚动 + 固定高度 76px 单行省略卡片
import { computed, onMounted, ref } from 'vue'
import { me } from '@/utils/session'
import { state as coreState, fmt, closeOverlay } from '../core'
import { settleCreditTab } from '../logic/boss'
import { live, fetchPayMethods } from '../live'
import type { PayMethodItem } from '@/api/bar'

const state = coreState as any
const hideOrderAmt = computed<boolean>(() => !!(live.on && !me.perms.owner && me.perms.extPerms && me.perms.extPerms.hideOrderAmount))
const defaultWays = [
  { v: 'wx', id: undefined as number | undefined, legacyMethod: 1, l: '微信' },
  { v: 'ali', id: undefined as number | undefined, legacyMethod: 2, l: '支付宝' },
  { v: 'cash', id: undefined as number | undefined, legacyMethod: 3, l: '现金' },
]
const repayWays = ref(defaultWays.slice())
const repayLoadedEmpty = ref(false)
const tabsList = computed<any[]>(() => (Array.isArray(state.creditTabs) ? state.creditTabs : []))
const unsettledCount = computed(() => tabsList.value.filter((c: any) => !c.settled).length)
const hasUnsettledCredit = computed(() => unsettledCount.value > 0)

function pickRepayWay(w: { v: string; id?: number; legacyMethod: number; l: string }) {
  state.creditRepayCh = w.v
  state.creditRepayOpt = { id: w.id, legacyMethod: w.legacyMethod, name: w.l }
}

onMounted(async () => {
  // Helium P1-8：每次打开先清脏状态，防跨店或删除自定义方式后提交旧 payMethodId
  state.creditRepayOpt = null
  state.creditRepayCh = 'wx'
  repayLoadedEmpty.value = false
  if (!live.on) return
  const pms: PayMethodItem[] | null = await fetchPayMethods('pos_order')
  if (Array.isArray(pms)) {
    const avail = pms.filter((x) => x.legacyMethod !== 4 && x.legacyMethod !== 5)
    repayWays.value = avail.map((pm) => ({
      v: pm.builtin ? pm.code : ('pm_' + pm.id),
      id: pm.id,
      legacyMethod: pm.legacyMethod,
      l: pm.name,
    }))
    if (repayWays.value.length) {
      pickRepayWay(repayWays.value[0])
    } else {
      repayLoadedEmpty.value = true
      state.creditRepayOpt = null
      state.creditRepayCh = ''
    }
  }
})
</script>

<template>
  <view class="absolute inset-0 pointer-events-auto flex flex-col justify-end" style="z-index:70;" data-qa="credit-tabs-modal">
    <view class="absolute inset-0 bg-black/80 backdrop-blur-sm" @touchmove.stop.prevent @click="closeOverlay()"></view>
    <view class="relative sheet-up ctm-sheet">
      <view class="k63-wb-handle"></view>
      <!-- 顶栏：左上角 ‹ 返回（避让微信胶囊） + 标题与笔数 -->
      <view class="ctm-head">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-sm flex items-center justify-center shrink-0" hover-class="k63-press" :hover-stay-time="70" data-qa="ctm-back" @click="closeOverlay()">‹</view>
        <view class="min-w-0 flex-1">
          <view class="ctm-title">挂账状况</view>
          <view class="ctm-sub font-mono-num">待回款 {{ unsettledCount }} 笔 · 共 {{ tabsList.length }} 笔</view>
        </view>
      </view>

      <!-- 固定回款方式栏（滑动长列表时不丢失当前所选收款渠道） -->
      <view v-if="live.on && hasUnsettledCredit" class="ctm-repay-bar">
        <text class="ctm-repay-label">回款收的是</text>
        <view v-if="repayLoadedEmpty" class="text-[10.5px] text-[#E06478] py-1">当前未开启任何可用回款支付方式，请先在门店→支付方式开启</view>
        <view v-else class="flex flex-wrap gap-1.5">
          <view
            v-for="m in repayWays"
            :key="m.v"
            class="as-btn px-3 py-1 rounded-full text-[10.5px] text-center"
            :class="(state.creditRepayCh || 'wx') === m.v ? 'btn-silver' : 'btn-dark'"
            @click="pickRepayWay(m)"
          >{{ m.l }}</view>
        </view>
      </view>

      <!-- 中段定高弹性滚动区 -->
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="ctm-scroll no-scrollbar">
        <view class="ctm-body">
          <view v-if="!tabsList.length" class="ctm-empty">暂无签单记录</view>
          <view
            v-for="c in tabsList"
            :key="c.id"
            class="ctm-card card-metal"
            :data-qa="'ctm-card-' + c.id"
          >
            <view class="ctm-card-info">
              <view class="ctm-card-title">{{ c.signer }} · {{ c.table }}</view>
              <view class="ctm-card-meta font-mono-num">{{ c.time }}{{ c.note ? ' · ' + c.note : '' }}</view>
            </view>
            <view v-if="c.settled" class="text-right shrink-0">
              <view class="ctm-settled-tag">{{ c.auditStatus === 1 ? '已审核' : '待审核' }}</view>
              <view class="text-[10px] text-[#8E93A4] font-mono-num">{{ c.repaidMethodName || '已回款' }} {{ hideOrderAmt ? '--' : fmt(c.repaidAmt || c.amt) }}</view>
            </view>
            <view
              v-else
              class="as-btn ctm-repay-btn font-mono-num"
              :class="repayLoadedEmpty ? 'btn-dark opacity-50' : 'btn-silver'"
              :data-qa="'ctm-repay-' + c.id"
              @click="!repayLoadedEmpty && settleCreditTab(c.id)"
            >回款 {{ hideOrderAmt ? '--' : fmt(c.amt) }}</view>
          </view>
        </view>
      </scroll-view>
    </view>
  </view>
</template>

<style scoped>
.ctm-sheet {
  height: min(82vh, calc(100% - 96px));
  max-height: min(82vh, calc(100% - 96px));
  border-radius: 24px 24px 0 0;
  background: radial-gradient(ellipse 75% 36% at 18% 0%, rgba(196, 37, 61, 0.14), transparent 68%), linear-gradient(180deg, #13131B 0%, #0A0A0F 100%);
  border-top: 0.5px solid rgba(255, 255, 255, 0.13);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  box-sizing: border-box;
}
.ctm-head {
  padding: 12px 16px;
  border-bottom: 0.5px solid rgba(255, 255, 255, 0.08);
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
.ctm-title {
  font-size: 15px;
  font-weight: 600;
  color: #F4F6FA;
  line-height: 1.25;
}
.ctm-sub {
  font-size: 11px;
  color: #8E95A8;
  margin-top: 2px;
}
.ctm-repay-bar {
  padding: 10px 16px;
  border-bottom: 0.5px solid rgba(255, 255, 255, 0.07);
  display: flex;
  flex-direction: column;
  gap: 6px;
  flex-shrink: 0;
}
.ctm-repay-label {
  font-size: 11px;
  color: #8E93A4;
}
.ctm-scroll {
  flex: 1;
  height: 0;
  min-height: 0;
}
.ctm-body {
  padding: 12px 16px calc(24px + var(--safe-b, 12px));
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.ctm-empty {
  padding: 40px 16px;
  text-align: center;
  font-size: 12px;
  color: #6A6E80;
}
.ctm-card {
  height: 76px;
  min-height: 76px;
  max-height: 76px;
  padding: 0 14px;
  border-radius: 16px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  box-sizing: border-box;
  overflow: hidden;
}
.ctm-card-info {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 4px;
  overflow: hidden;
}
.ctm-card-title {
  font-size: 13px;
  font-weight: 500;
  color: #F3F4F8;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  line-height: 1.3;
}
.ctm-card-meta {
  font-size: 11px;
  color: #8E93A4;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  line-height: 1.3;
}
.ctm-settled-tag {
  font-size: 11px;
  color: #8E93A4;
  flex-shrink: 0;
  white-space: nowrap;
}
.ctm-repay-btn {
  padding: 7px 12px;
  border-radius: 999px;
  font-size: 11.5px;
  text-align: center;
  flex-shrink: 0;
  white-space: nowrap;
}
</style>
