<script setup lang="ts">
import { computed, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import { me } from '@/utils/session'
import { isMoneyMasked } from '@/utils/devicePrefs'
import {
  getGoodsSalesReport,
  hasReportPerm,
  ensureReportReady,
  fmtFen,
  shiftYmd,
  monthStartYmd,
  bizTodayYmd,
  diffDaysYmd,
  type GoodsSalesReportResp,
  type GoodsCategoryRow,
  type GoodsItemRow,
} from '../api/report'

const MODULE_IDS = ['rpt_goods', 'rpt_sales', 'rpt_output']

type PresetId = 'today' | 'yesterday' | 'month' | 'custom'
type ModeId = 'sales' | 'output'
type ItemTypeId = 'all' | 'single' | 'combo'

const GOODS_PRESETS: { id: PresetId; label: string }[] = [
  { id: 'today', label: '今日' },
  { id: 'yesterday', label: '昨日' },
  { id: 'month', label: '本月' },
  { id: 'custom', label: '自定义' },
]

const GOODS_MODES: { id: ModeId; label: string }[] = [
  { id: 'sales', label: '销售' },
  { id: 'output', label: '出品' },
]

const GOODS_ITEM_TYPES: { id: ItemTypeId; label: string }[] = [
  { id: 'all', label: '全部商品' },
  { id: 'single', label: '单品' },
  { id: 'combo', label: '套餐' },
]

const loading = ref(false)
const errMsg = ref('')
const data = ref<GoodsSalesReportResp | null>(null)
const preset = ref<PresetId>('today')
const mode = ref<ModeId>('sales')
const itemType = ref<ItemTypeId>('all')
const todayStr = ref('')
const fromDate = ref('')
const toDate = ref('')
const customOpen = ref(false)
const activeCatId = ref<number | null>(null) // null = 全部分类

const accessDenied = computed(() => me.loaded && !hasReportPerm(MODULE_IDS))
const effectiveToday = computed(() => todayStr.value || (data.value && data.value.today) || bizTodayYmd())

let reqSeq = 0
let skipNextShow = false

let headPad = 14
let capRight = 0
// #ifdef MP-WEIXIN
try {
  const w: any = (uni as any).getWindowInfo ? (uni as any).getWindowInfo() : uni.getSystemInfoSync()
  const r: any = uni.getMenuButtonBoundingClientRect()
  if (r && r.top > 0) headPad = Math.max(14, Math.round(r.top))
  if (r && r.left > 0 && w && w.windowWidth > 0) capRight = Math.max(96, Math.round(w.windowWidth - r.left + 8))
} catch (_) { capRight = 104 }
// #endif

function goBack() {
  const pages = typeof getCurrentPages === 'function' ? getCurrentPages() : []
  if (pages.length > 1) {
    uni.navigateBack({ fail: () => uni.reLaunch({ url: '/pages/live62/index' }) })
    return
  }
  uni.reLaunch({ url: '/pages/live62/index' })
}

function money(fen: number | null | undefined): string {
  if (isMoneyMasked.value) return '••••'
  return fmtFen(fen)
}

function toast(title: string) {
  uni.showToast({ title, icon: 'none', duration: 2200 })
}

function alignPreset(t: string, f: string, to: string) {
  if (!t || !f || !to) return
  if (f === t && to === t) {
    preset.value = 'today'
    customOpen.value = false
  } else if (f === shiftYmd(t, -1) && to === f) {
    preset.value = 'yesterday'
    customOpen.value = false
  } else if (f === monthStartYmd(t) && to === t) {
    preset.value = 'month'
    customOpen.value = false
  } else {
    preset.value = 'custom'
    customOpen.value = true
  }
}

async function fetchReport(qFrom?: string, qTo?: string) {
  const seq = ++reqSeq
  loading.value = true
  errMsg.value = ''
  const ready = await ensureReportReady(MODULE_IDS)
  if (seq !== reqSeq) return
  if (ready === 'redirect' || ready === 'denied') {
    loading.value = false
    return
  }
  if (ready === 'error') {
    loading.value = false
    const msg = '账号权限同步失败，请点击重试'
    errMsg.value = msg
    if (data.value) toast(msg)
    return
  }
  try {
    const res = await getGoodsSalesReport({
      fromDate: qFrom || undefined,
      toDate: qTo || undefined,
      mode: mode.value,
      itemType: mode.value === 'sales' ? itemType.value : undefined,
    })
    if (seq !== reqSeq) return
    data.value = res
    if (res && res.today) todayStr.value = res.today
    if (res && res.fromDate) fromDate.value = res.fromDate
    if (res && res.toDate) toDate.value = res.toDate
    if (res && res.today && res.fromDate && res.toDate) {
      alignPreset(res.today, res.fromDate, res.toDate)
    }
    // 若当前选中的分类在新结果中不存在，自动回退「全部」
    if (activeCatId.value !== null) {
      const exists = (res.categories || []).some((c) => Number(c.id) === activeCatId.value)
      if (!exists) activeCatId.value = null
    }
  } catch (e: any) {
    if (seq !== reqSeq) return
    const msg = (e && (e.msg || e.message)) || '商品状况报表加载失败，请重试'
    errMsg.value = msg
    if (data.value) toast(msg)
  } finally {
    if (seq === reqSeq) loading.value = false
  }
}

function selectPreset(id: PresetId) {
  preset.value = id
  const t = effectiveToday.value
  if (id === 'custom') {
    customOpen.value = true
    return
  }
  customOpen.value = false
  if (id === 'today') {
    fetchReport()
  } else if (id === 'yesterday') {
    const y = t ? shiftYmd(t, -1) : ''
    fetchReport(y, y)
  } else if (id === 'month') {
    const m = t ? monthStartYmd(t) : ''
    fetchReport(m, t)
  }
}

function onFromPick(e: any) {
  const v = String((e && e.detail && e.detail.value) || '').trim()
  if (!v) return
  const nextTo = !toDate.value || toDate.value < v ? v : toDate.value
  if (diffDaysYmd(v, nextTo) > 366) {
    toast('查询区间最长支持 366 天')
    return
  }
  preset.value = 'custom'
  customOpen.value = true
  fromDate.value = v
  toDate.value = nextTo
  fetchReport(fromDate.value, toDate.value)
}

function onToPick(e: any) {
  const v = String((e && e.detail && e.detail.value) || '').trim()
  if (!v) return
  const nextFrom = fromDate.value || v
  if (v < nextFrom) {
    toast('结束日期不能早于开始日期')
    return
  }
  if (diffDaysYmd(nextFrom, v) > 366) {
    toast('查询区间最长支持 366 天')
    return
  }
  preset.value = 'custom'
  customOpen.value = true
  fromDate.value = nextFrom
  toDate.value = v
  fetchReport(nextFrom, v)
}

function selectMode(next: ModeId) {
  if (mode.value === next) return
  mode.value = next
  activeCatId.value = null
  fetchReport(fromDate.value || undefined, toDate.value || undefined)
}

function selectItemType(next: ItemTypeId) {
  if (itemType.value === next) return
  itemType.value = next
  fetchReport(fromDate.value || undefined, toDate.value || undefined)
}

const categories = computed<GoodsCategoryRow[]>(() => (data.value && data.value.categories) || [])
const activeCat = computed<GoodsCategoryRow | null>(() => {
  if (activeCatId.value === null) return null
  return categories.value.find((c) => Number(c.id) === activeCatId.value) || null
})
const filteredItems = computed<GoodsItemRow[]>(() => {
  const list = (data.value && data.value.items) || []
  if (activeCatId.value === null) return list
  return list.filter((it) => Number(it.categoryId) === activeCatId.value)
})
/** 1.4.0 #1d：顶部汇总卡片随左侧分类切换动态展示该分类合计，切回「全部」展示全授权范围总计 */
const displaySummary = computed(() => {
  if (activeCat.value) {
    return {
      isCat: true,
      catName: activeCat.value.name,
      grossAmount: activeCat.value.grossAmount,
      netAmount: activeCat.value.netAmount,
      giftAmount: activeCat.value.giftAmount,
      soldQty: activeCat.value.soldQty,
      giftQty: activeCat.value.giftQty,
      couponQty: activeCat.value.couponQty,
      totalQty: activeCat.value.totalQty,
    }
  }
  const d = data.value
  return {
    isCat: false,
    catName: '全部',
    grossAmount: d ? d.totalGrossAmount : 0,
    netAmount: d ? d.totalNetAmount : 0,
    giftAmount: d ? d.totalGiftAmount : 0,
    soldQty: d ? d.totalSoldQty : 0,
    giftQty: d ? d.totalGiftQty : 0,
    couponQty: d ? d.totalCouponQty : 0,
    totalQty: d ? d.totalQty : 0,
  }
})

onLoad((opts: any) => {
  if (opts && opts.mode === 'output') mode.value = 'output'
  if (opts && (opts.itemType === 'single' || opts.itemType === 'combo')) itemType.value = opts.itemType
  const qFrom = opts && opts.fromDate ? String(opts.fromDate).trim() : ''
  const qTo = opts && opts.toDate ? String(opts.toDate).trim() : ''
  if (qFrom) fromDate.value = qFrom
  if (qTo) toDate.value = qTo
  if (qFrom || qTo) {
    preset.value = 'custom'
    customOpen.value = true
  }
  skipNextShow = true
  fetchReport(qFrom || undefined, qTo || undefined)
})

onShow(() => {
  if (skipNextShow) {
    skipNextShow = false
    return
  }
  fetchReport(fromDate.value || undefined, toDate.value || undefined)
})
</script>

<template>
  <view class="gs-page" data-qa="report-goods-page">
    <!-- 顶部栏 -->
    <view class="gs-head" :style="'padding-top:' + headPad + 'px;padding-right:' + Math.max(16, capRight) + 'px;'">
      <view class="gs-head-l">
        <view class="gs-back" data-qa="goods-back" @click="goBack">‹</view>
        <view class="gs-title-wrap">
          <view class="gs-title-row">
            <text class="gs-title">商品状况</text>
            <text v-if="data && data.categoryRestricted" class="gs-scope-tag" data-qa="goods-cat-restricted">分类范围</text>
          </view>
          <text class="gs-sub gs-mono">{{ (data && data.bizPeriodLabel) || '按营业日统计' }}</text>
        </view>
      </view>
    </view>

    <!-- 无权拦截 -->
    <view v-if="accessDenied" class="gs-denied" data-qa="goods-denied">
      <text class="gs-denied-t">暂无商品状况报表查看权限</text>
      <text class="gs-denied-d">当前职位未开启经营数据查看权限，或当前设备处于公共收银锁屏态</text>
      <view class="gs-denied-btn" @click="goBack">返回上一页</view>
    </view>

    <template v-else>
    <!-- 顶部汇总：默认展示全授权范围合计；点击左侧分类后动态切换为该分类合计（#1d） -->
    <view class="gs-sum-wrap" data-qa="goods-summary">
      <view v-if="displaySummary.isCat" class="gs-sum-cat-head" data-qa="goods-summary-cat">
        <text class="gs-sum-cat-tag">分类合计 · {{ displaySummary.catName }}</text>
        <text class="gs-sum-cat-reset" @click="activeCatId = null">查看全部</text>
      </view>
      <view class="gs-sum-grid">
        <view class="gs-sum-cell">
          <text class="gs-sum-k">{{ mode === 'output' && displaySummary.isCat ? '直售折前' : '折前金额' }}</text>
          <text class="gs-sum-v gs-mono" data-qa="goods-total-gross">{{ money(displaySummary.grossAmount) }}</text>
        </view>
        <view class="gs-sum-sep"></view>
        <view class="gs-sum-cell">
          <text class="gs-sum-k">{{ mode === 'output' && displaySummary.isCat ? '直售折后' : '折后金额' }}</text>
          <text class="gs-sum-v gs-sum-v-hi gs-mono" data-qa="goods-total-net">{{ money(displaySummary.netAmount) }}</text>
        </view>
        <view class="gs-sum-sep"></view>
        <view class="gs-sum-cell">
          <text class="gs-sum-k">赠送金额</text>
          <text class="gs-sum-v gs-sum-v-red gs-mono" data-qa="goods-total-gift">{{ money(displaySummary.giftAmount) }}</text>
        </view>
      </view>
      <view v-if="data" class="gs-sum-foot gs-mono">
        <text v-if="mode === 'sales'">售 {{ displaySummary.soldQty }} · 赠 {{ displaySummary.giftQty }} · 验券 {{ displaySummary.couponQty }} · 共 {{ displaySummary.totalQty }} 份</text>
        <text v-else>单品出品共 {{ displaySummary.totalQty }} 份（含套餐拆包与规格换算 · 售 {{ displaySummary.soldQty }} · 赠 {{ displaySummary.giftQty }} · 券 {{ displaySummary.couponQty }}{{ displaySummary.isCat ? ' · 金额不含套餐打包' : '' }}）</text>
      </view>
    </view>

    <!-- 筛选区：营业日 + 销售/出品切换 + 套餐/单品 -->
    <view class="gs-ctrl">
      <view class="gs-ctrl-row">
        <view class="gs-pills">
          <view
            v-for="p in GOODS_PRESETS"
            :key="p.id"
            class="gs-pill"
            :class="preset === p.id ? 'gs-pill-on' : ''"
            :data-qa="'goods-range-' + p.id"
            @click="selectPreset(p.id)"
          >{{ p.label }}</view>
        </view>
        <view class="gs-seg">
          <view
            v-for="m in GOODS_MODES"
            :key="m.id"
            class="gs-seg-btn"
            :class="mode === m.id ? 'gs-seg-on' : ''"
            :data-qa="'goods-mode-' + m.id"
            @click="selectMode(m.id)"
          >{{ m.label }}</view>
        </view>
      </view>

      <view v-if="customOpen" class="gs-date-row">
        <picker mode="date" :value="fromDate || effectiveToday" :end="effectiveToday" @change="onFromPick">
          <view class="gs-date-chip gs-mono" data-qa="goods-pick-from">{{ fromDate || '开始日期' }}</view>
        </picker>
        <text class="gs-date-sep">至</text>
        <picker mode="date" :value="toDate || effectiveToday" :start="fromDate || undefined" :end="effectiveToday" @change="onToPick">
          <view class="gs-date-chip gs-mono" data-qa="goods-pick-to">{{ toDate || '结束日期' }}</view>
        </picker>
      </view>

      <view v-if="mode === 'sales'" class="gs-type-row">
        <view
          v-for="t in GOODS_ITEM_TYPES"
          :key="t.id"
          class="gs-type-btn"
          :class="itemType === t.id ? 'gs-type-on' : ''"
          :data-qa="'goods-type-' + t.id"
          @click="selectItemType(t.id)"
        >{{ t.label }}</view>
      </view>
    </view>

    <!-- 左分类 + 右商品卡片 -->
    <view class="gs-split">
      <!-- 左侧分类导轨（#1a：去除分类数字，保持清爽） -->
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="gs-rail" style="height:100%;">
        <view class="gs-rail-inner">
          <view
            class="gs-cat"
            :class="activeCatId === null ? 'gs-cat-on' : ''"
            data-qa="goods-cat-all"
            @click="activeCatId = null"
          >
            <text class="gs-cat-name">全部</text>
          </view>
          <view
            v-for="c in categories"
            :key="c.id"
            class="gs-cat"
            :class="activeCatId === Number(c.id) ? 'gs-cat-on' : ''"
            :data-qa="'goods-cat-' + c.id"
            @click="activeCatId = Number(c.id)"
          >
            <text class="gs-cat-name">{{ c.name }}</text>
          </view>
        </view>
      </scroll-view>

      <!-- 右侧商品列表 -->
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="gs-main" style="height:100%;">
        <view class="gs-list">
          <view v-if="loading && !data" class="gs-empty">正在核算商品状况…</view>
          <view v-else-if="errMsg && !data" class="gs-empty gs-empty-err" @click="fetchReport(fromDate || undefined, toDate || undefined)">
            <text>{{ errMsg }}</text>
            <text class="gs-retry">点击重试</text>
          </view>
          <template v-else>
            <view v-if="errMsg && data" class="gs-err-bar" data-qa="goods-err-banner" @click="fetchReport(fromDate || undefined, toDate || undefined)">
              <text>{{ errMsg }}（仍显示 {{ data.fromDate === data.toDate ? data.fromDate : data.fromDate + ' ~ ' + data.toDate }} 数据）· 重试</text>
            </view>
            <!-- 单品/套餐子视角后端小计条（仅在「全部」分类下展示；选单分类时顶部主卡已切换为该分类合计） -->
            <view v-if="!activeCat && mode === 'sales' && itemType !== 'all' && data" class="gs-cat-bar gs-mono" data-qa="goods-type-subtotal">
              <text class="gs-cat-bar-name">{{ itemType === 'single' ? '仅单品小计' : '仅套餐小计' }}</text>
              <text class="gs-cat-bar-val">折前 {{ money(data.filteredGrossAmount) }} · 折后 {{ money(data.filteredNetAmount) }}</text>
            </view>

            <view v-if="!filteredItems.length" class="gs-empty" data-qa="goods-empty">该范围内暂无{{ mode === 'sales' ? '售卖' : '出品' }}记录</view>

            <!-- 销售态卡片（#1b：压缩至与出品态同高紧凑双栏卡片） -->
            <template v-if="mode === 'sales'">
              <view
                v-for="(it, idx) in filteredItems"
                :key="'s-' + it.productId + '-' + (it.combo ? '1' : '0') + '-' + idx"
                class="gs-card gs-card-compact"
                :data-qa="'goods-item-' + idx"
              >
                <view class="gs-out-l">
                  <view class="gs-card-title-l">
                    <text class="gs-rank gs-mono" :class="idx === 0 ? 'gs-rank-1' : idx < 3 ? 'gs-rank-top' : ''">{{ idx + 1 }}</text>
                    <text class="gs-name">{{ it.name }}</text>
                    <text v-if="it.combo" class="gs-combo-tag">{{ it.comboSource === 'groupon' ? '团购套餐' : '套餐' }}</text>
                  </view>
                  <view class="gs-sale-sub gs-mono">
                    <text>售 {{ it.soldQty }}</text>
                    <text class="gs-dot">·</text>
                    <text :class="it.giftQty > 0 ? 'gs-q-red' : ''">赠 {{ it.giftQty }}</text>
                    <text class="gs-dot">·</text>
                    <text :class="it.couponQty > 0 ? 'gs-q-violet' : ''">券 {{ it.couponQty }}</text>
                    <text class="gs-dot">·</text>
                    <text class="gs-q-hi">共 {{ it.totalQty }}</text>
                  </view>
                </view>
                <view class="gs-sale-r gs-mono">
                  <text class="gs-amt-net">{{ money(it.netAmount) }}</text>
                  <text class="gs-amt-gross">折前 {{ money(it.grossAmount) }}</text>
                </view>
              </view>
            </template>

            <!-- 出品态卡片（纯单品拆包与规格换算无套餐） -->
            <template v-else>
              <view
                v-for="(it, idx) in filteredItems"
                :key="'o-' + it.productId + '-' + idx"
                class="gs-card gs-card-compact"
                :data-qa="'goods-output-' + idx"
              >
                <view class="gs-out-l">
                  <view class="gs-card-title-l">
                    <text class="gs-rank gs-mono" :class="idx === 0 ? 'gs-rank-1' : idx < 3 ? 'gs-rank-top' : ''">{{ idx + 1 }}</text>
                    <text class="gs-name">{{ it.name }}</text>
                  </view>
                  <text class="gs-out-sub gs-mono">{{ it.categoryName }} · 售 {{ it.soldQty }} · 赠 {{ it.giftQty }} · 券 {{ it.couponQty }}</text>
                </view>
                <view class="gs-out-r gs-mono">
                  <text class="gs-out-num">{{ it.totalQty }}</text>
                  <text class="gs-out-unit">{{ it.unitName || '份' }}</text>
                </view>
              </view>
            </template>
          </template>
        </view>
      </scroll-view>
    </view>
    </template>
  </view>
</template>

<style scoped>
.gs-page {
  width: 100%;
  height: 100vh;
  background: #060609;
  color: #F4F6FA;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  box-sizing: border-box;
}
.gs-mono {
  font-family: "Outfit", -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif;
  font-variant-numeric: tabular-nums;
}
.gs-head {
  padding: 14px 16px 10px;
  background: #0B0B10;
  border-bottom: 1px solid rgba(255, 255, 255, 0.07);
  flex-shrink: 0;
}
.gs-head-l {
  display: flex;
  align-items: center;
  gap: 10px;
}
.gs-back {
  width: 34px;
  height: 34px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.07);
  border: 1px solid rgba(255, 255, 255, 0.1);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 20px;
  color: #F4F6FA;
  flex-shrink: 0;
}
.gs-title-wrap {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.gs-title-row {
  display: flex;
  align-items: center;
  gap: 6px;
}
.gs-title {
  font-size: 16px;
  font-weight: 600;
  color: #F4F6FA;
}
.gs-scope-tag {
  padding: 1px 6px;
  border-radius: 6px;
  background: rgba(196, 37, 61, 0.18);
  border: 1px solid rgba(196, 37, 61, 0.35);
  font-size: 10px;
  color: #E06478;
}
.gs-sub {
  font-size: 11px;
  color: #8E95A8;
}
.gs-sum-wrap {
  margin: 10px 12px 0;
  padding: 12px 12px 10px;
  border-radius: 14px;
  background: linear-gradient(155deg, #151520 0%, #0E0E14 100%);
  border: 1px solid rgba(255, 255, 255, 0.09);
  display: flex;
  flex-direction: column;
  gap: 8px;
  flex-shrink: 0;
}
.gs-sum-cat-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.gs-sum-cat-tag {
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(196, 37, 61, 0.18);
  border: 1px solid rgba(196, 37, 61, 0.34);
  font-size: 10.5px;
  font-weight: 600;
  color: #F08093;
}
.gs-sum-cat-reset {
  font-size: 10.5px;
  color: #9DA4B8;
}
.gs-sum-grid {
  display: flex;
  align-items: center;
}
.gs-sum-cell {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}
.gs-sum-sep {
  width: 1px;
  height: 26px;
  background: rgba(255, 255, 255, 0.08);
  margin: 0 8px;
}
.gs-sum-k {
  font-size: 10.5px;
  color: #8E95A8;
}
.gs-sum-v {
  font-size: 15px;
  font-weight: 600;
  color: #CFD6E6;
}
.gs-sum-v-hi {
  color: #F4F6FA;
  font-weight: 700;
}
.gs-sum-v-red {
  color: #E06478;
}
.gs-sum-foot {
  padding-top: 7px;
  border-top: 1px solid rgba(255, 255, 255, 0.06);
  font-size: 10.5px;
  color: #8E95A8;
}
.gs-ctrl {
  padding: 10px 12px 8px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.07);
  display: flex;
  flex-direction: column;
  gap: 8px;
  flex-shrink: 0;
}
.gs-ctrl-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}
.gs-pills {
  display: flex;
  align-items: center;
  gap: 5px;
  flex-wrap: wrap;
}
.gs-pill {
  padding: 4px 9px;
  border-radius: 999px;
  font-size: 11.5px;
  color: #9DA4B8;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.08);
}
.gs-pill-on {
  background: #E5E8F0;
  color: #0B0B10;
  border-color: #E5E8F0;
  font-weight: 600;
}
.gs-seg {
  display: flex;
  padding: 2px;
  border-radius: 999px;
  background: #12121A;
  border: 1px solid rgba(255, 255, 255, 0.09);
  flex-shrink: 0;
}
.gs-seg-btn {
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 11.5px;
  color: #8E95A8;
}
.gs-seg-on {
  background: #C4253D;
  color: #FFFFFF;
  font-weight: 600;
}
.gs-date-row {
  display: flex;
  align-items: center;
  gap: 8px;
}
.gs-date-chip {
  padding: 5px 10px;
  border-radius: 9px;
  background: #13131A;
  border: 1px solid rgba(255, 255, 255, 0.12);
  font-size: 11.5px;
  color: #E5E8F0;
}
.gs-date-sep {
  font-size: 11px;
  color: #6F768A;
}
.gs-type-row {
  display: flex;
  align-items: center;
  gap: 6px;
}
.gs-type-btn {
  padding: 4px 10px;
  border-radius: 8px;
  font-size: 11.5px;
  color: #8E95A8;
  background: rgba(255, 255, 255, 0.03);
  border: 1px solid rgba(255, 255, 255, 0.06);
}
.gs-type-on {
  background: rgba(229, 232, 240, 0.12);
  color: #F4F6FA;
  border-color: rgba(229, 232, 240, 0.25);
  font-weight: 600;
}
.gs-split {
  flex: 1;
  height: 0;
  min-height: 0;
  display: flex;
  overflow: hidden;
}
.gs-rail {
  width: 86px;
  flex-shrink: 0;
  background: #0A0A0F;
  border-right: 1px solid rgba(255, 255, 255, 0.07);
}
.gs-rail-inner {
  padding: 8px 6px 28px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.gs-cat {
  padding: 9px 7px;
  border-radius: 10px;
  display: flex;
  flex-direction: column;
  gap: 2px;
  color: #8E95A8;
  border: 1px solid transparent;
}
.gs-cat-on {
  background: rgba(255, 255, 255, 0.08);
  border-color: rgba(255, 255, 255, 0.14);
  color: #F4F6FA;
}
.gs-cat-name {
  font-size: 11.5px;
  line-height: 1.25;
  word-break: break-all;
}
.gs-cat-cnt {
  font-size: 10px;
  color: #7D8498;
}
.gs-main {
  flex: 1;
  min-width: 0;
}
.gs-list {
  padding: 10px 10px 32px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.gs-cat-bar {
  padding: 7px 10px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.08);
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 11px;
}
.gs-cat-bar-name {
  color: #F4F6FA;
  font-weight: 600;
}
.gs-cat-bar-val {
  color: #B4BCCF;
}
.gs-empty {
  padding: 44px 12px;
  text-align: center;
  font-size: 12.5px;
  color: #7D8498;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.gs-empty-err {
  color: #E06478;
}
.gs-retry {
  font-size: 11.5px;
  color: #CFD6E6;
}
.gs-card {
  padding: 10px 11px;
  border-radius: 12px;
  background: #0F0F14;
  border: 1px solid rgba(255, 255, 255, 0.08);
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.gs-card-compact {
  flex-direction: row;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.gs-sale-sub {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-wrap: wrap;
  font-size: 10.5px;
  color: #8E95A8;
}
.gs-dot {
  color: #565C70;
}
.gs-sale-r {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
  flex-shrink: 0;
}
.gs-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}
.gs-card-title-l {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  flex: 1;
}
.gs-rank {
  min-width: 18px;
  height: 18px;
  padding: 0 4px;
  border-radius: 6px;
  background: rgba(255, 255, 255, 0.06);
  color: #8E95A8;
  font-size: 10.5px;
  font-weight: 600;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.gs-rank-1 {
  background: #E6EAF2;
  color: #101018;
}
.gs-rank-top {
  background: rgba(229, 232, 240, 0.16);
  color: #E5E8F0;
}
.gs-name {
  font-size: 13px;
  font-weight: 600;
  color: #F4F6FA;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.gs-combo-tag {
  padding: 1px 5px;
  border-radius: 5px;
  background: rgba(156, 123, 255, 0.16);
  border: 1px solid rgba(156, 123, 255, 0.34);
  font-size: 9.5px;
  color: #C7B3FF;
  flex-shrink: 0;
}
.gs-qty-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 4px;
  padding: 6px 4px;
  border-radius: 9px;
  background: rgba(255, 255, 255, 0.025);
}
.gs-q-cell {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
}
.gs-q-k {
  font-size: 10px;
  color: #7D8498;
}
.gs-q-v {
  font-size: 12.5px;
  font-weight: 600;
  color: #CFD6E6;
}
.gs-q-hi {
  color: #F4F6FA;
}
.gs-q-red {
  color: #E06478;
}
.gs-q-violet {
  color: #C7B3FF;
}
.gs-amt-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-top: 6px;
  border-top: 1px solid rgba(255, 255, 255, 0.06);
}
.gs-amt-gross {
  font-size: 11px;
  color: #8E95A8;
}
.gs-amt-net {
  font-size: 13px;
  font-weight: 700;
  color: #F4F6FA;
}
.gs-card-out {
  flex-direction: row;
  align-items: center;
  justify-content: space-between;
}
.gs-out-l {
  display: flex;
  flex-direction: column;
  gap: 5px;
  min-width: 0;
  flex: 1;
}
.gs-out-sub {
  font-size: 10.5px;
  color: #8E95A8;
}
.gs-out-r {
  display: flex;
  align-items: baseline;
  gap: 2px;
  flex-shrink: 0;
}
.gs-out-num {
  font-size: 18px;
  font-weight: 700;
  color: #F4F6FA;
}
.gs-out-unit {
  font-size: 11px;
  color: #8E95A8;
}
.gs-denied {
  flex: 1;
  padding: 72px 24px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  text-align: center;
}
.gs-denied-t {
  font-size: 15px;
  font-weight: 600;
  color: #F4F6FA;
}
.gs-denied-d {
  font-size: 12px;
  color: #8E95A8;
  line-height: 1.5;
}
.gs-denied-btn {
  margin-top: 8px;
  padding: 8px 20px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.08);
  border: 1px solid rgba(255, 255, 255, 0.14);
  font-size: 12.5px;
  color: #E5E8F0;
}
.gs-err-bar {
  padding: 8px 10px;
  border-radius: 10px;
  background: rgba(196, 37, 61, 0.16);
  border: 1px solid rgba(196, 37, 61, 0.36);
  font-size: 11px;
  color: #F08093;
  line-height: 1.4;
}
</style>
