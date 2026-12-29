<script setup lang="ts">
// 1.4.0 Slice 5 · #12 每日营业汇总表（sub-report 分包，0 占主包体积）
// 默认近 7 天（上限 90 天），单次批量查询按营业日内存聚合，点某日直跳营业报表对应单日明细
import { computed, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import { me } from '@/utils/session'
import { isMoneyMasked } from '@/utils/devicePrefs'
import {
  getDailySummaryReport,
  hasReportPerm,
  ensureReportReady,
  fmtFen,
  shiftYmd,
  monthStartYmd,
  bizTodayYmd,
  diffDaysYmd,
  type DailySummaryReportResp,
  type DailySummaryRow,
} from '../api/report'

const MODULE_IDS = ['rpt_daily']

type PresetId = 'week7' | 'days30' | 'month' | 'custom'

const PRESETS: { id: PresetId; label: string }[] = [
  { id: 'week7', label: '近7天' },
  { id: 'days30', label: '近30天' },
  { id: 'month', label: '本月' },
  { id: 'custom', label: '自定义' },
]

const loading = ref(false)
const errMsg = ref('')
const data = ref<DailySummaryReportResp | null>(null)
const preset = ref<PresetId>('week7')
const todayStr = ref('')
const fromDate = ref('')
const toDate = ref('')
const customOpen = ref(false)
const onlyActive = ref(false)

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

function money(fen: number | null | undefined, signed = false): string {
  if (isMoneyMasked.value) return '••••'
  return fmtFen(fen, signed)
}

function toast(title: string) {
  uni.showToast({ title, icon: 'none', duration: 2200 })
}

function alignPreset(t: string, f: string, to: string) {
  if (!t || !f || !to) return
  if (f === shiftYmd(t, -6) && to === t) {
    preset.value = 'week7'
    customOpen.value = false
  } else if (f === shiftYmd(t, -29) && to === t) {
    preset.value = 'days30'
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
  if (ready === 'redirect') {
    loading.value = false
    return
  }
  if (ready === 'denied') {
    loading.value = false
    data.value = null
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
    const res = await getDailySummaryReport(qFrom || qTo ? { fromDate: qFrom, toDate: qTo } : undefined)
    if (seq !== reqSeq) return
    data.value = res
    if (res && res.today) todayStr.value = res.today
    if (res && res.fromDate) fromDate.value = res.fromDate
    if (res && res.toDate) toDate.value = res.toDate
    if (res && res.today && res.fromDate && res.toDate) {
      alignPreset(res.today, res.fromDate, res.toDate)
    }
  } catch (e: any) {
    if (seq !== reqSeq) return
    const msg = (e && (e.msg || e.message)) || '每日营业汇总加载失败，请重试'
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
  if (id === 'week7') {
    fetchReport(shiftYmd(t, -6), t)
  } else if (id === 'days30') {
    fetchReport(shiftYmd(t, -29), t)
  } else if (id === 'month') {
    fetchReport(monthStartYmd(t), t)
  }
}

function onFromPick(e: any) {
  const v = String((e && e.detail && e.detail.value) || '').trim()
  if (!v) return
  const nextTo = !toDate.value || toDate.value < v ? v : toDate.value
  if (diffDaysYmd(v, nextTo) > 89) {
    toast('每日营业汇总最长支持查询 90 天')
    return
  }
  preset.value = 'custom'
  customOpen.value = true
  fromDate.value = v
  toDate.value = nextTo
  fetchReport(v, nextTo)
}

function onToPick(e: any) {
  const v = String((e && e.detail && e.detail.value) || '').trim()
  if (!v) return
  const nextFrom = fromDate.value || v
  if (v < nextFrom) {
    toast('结束日期不能早于开始日期')
    return
  }
  if (diffDaysYmd(nextFrom, v) > 89) {
    toast('每日营业汇总最长支持查询 90 天')
    return
  }
  preset.value = 'custom'
  customOpen.value = true
  fromDate.value = nextFrom
  toDate.value = v
  fetchReport(nextFrom, v)
}

const visibleDays = computed<DailySummaryRow[]>(() => {
  const list = (data.value && data.value.days) || []
  if (!onlyActive.value) return list
  return list.filter((d) => !!d.hasData)
})

function weekdayTag(ymd: string): string {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(ymd || '').trim())
  if (!m) return ''
  const dt = new Date(Number(m[1]), Number(m[2]) - 1, Number(m[3]))
  const map = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']
  return map[dt.getDay()] || ''
}

function openBizDay(row: DailySummaryRow) {
  if (!row || !row.bizDate) return
  const d = encodeURIComponent(row.bizDate)
  uni.navigateTo({ url: `/sub-report/biz/index?fromDate=${d}&toDate=${d}` })
}

onLoad((opts: any) => {
  const qFrom = opts && opts.fromDate ? String(opts.fromDate).trim() : ''
  const qTo = opts && opts.toDate ? String(opts.toDate).trim() : ''
  if (qFrom) fromDate.value = qFrom
  if (qTo) toDate.value = qTo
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
  <view class="ds-page" data-qa="report-daily-page">
    <!-- 顶部栏 -->
    <view class="ds-head" :style="'padding-top:' + headPad + 'px;padding-right:' + Math.max(16, capRight) + 'px;'">
      <view class="ds-head-l">
        <view class="ds-back" data-qa="daily-back" @click="goBack">‹</view>
        <view class="ds-title-wrap">
          <text class="ds-title">每日营业汇总</text>
          <text class="ds-sub ds-mono">{{ (data && data.bizPeriodLabel) || '默认近 7 天 · 上限 90 天' }} · 有营业 {{ (data && data.activeDays) || 0 }}/{{ (data && data.totalDays) || 0 }} 天</text>
        </view>
      </view>
    </view>

    <!-- 营业日区间筛选 -->
    <view v-if="!accessDenied" class="ds-filter">
      <view class="ds-filter-top">
        <view class="ds-pills">
          <view
            v-for="p in PRESETS"
            :key="p.id"
            class="ds-pill"
            :class="preset === p.id ? 'ds-pill-on' : ''"
            :data-qa="'daily-preset-' + p.id"
            @click="selectPreset(p.id)"
          >{{ p.label }}</view>
        </view>
        <view
          class="ds-toggle"
          :class="onlyActive ? 'ds-toggle-on' : ''"
          data-qa="daily-only-active"
          @click="onlyActive = !onlyActive"
        >{{ onlyActive ? '仅看有营业' : '全部日期' }}</view>
      </view>
      <view v-if="customOpen" class="ds-date-row ds-mono">
        <picker mode="date" :value="fromDate || effectiveToday" :end="effectiveToday" @change="onFromPick">
          <view class="ds-date-chip" data-qa="daily-pick-from">{{ fromDate || '开始日期' }}</view>
        </picker>
        <text class="ds-date-sep">至</text>
        <picker mode="date" :value="toDate || effectiveToday" :start="fromDate || undefined" :end="effectiveToday" @change="onToPick">
          <view class="ds-date-chip" data-qa="daily-pick-to">{{ toDate || '结束日期' }}</view>
        </picker>
        <text class="ds-date-limit">上限90天</text>
      </view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="ds-scroll" style="height:0;min-height:0;">
      <view class="ds-body">
        <view v-if="accessDenied" class="ds-denied" data-qa="daily-denied">
          <text class="ds-denied-t">暂无每日营业汇总查看权限</text>
          <text class="ds-denied-d">当前职位未开启每日营业汇总查看权限，或当前设备处于公共收银锁屏态</text>
          <view class="ds-denied-btn" @click="goBack">返回上一页</view>
        </view>
        <view v-else-if="loading && !data" class="ds-state">正在汇总每日营业账目…</view>
        <view v-else-if="errMsg && !data" class="ds-state ds-state-err" @click="fetchReport(fromDate || undefined, toDate || undefined)">
          <text>{{ errMsg }}</text>
          <text class="ds-retry">点击重试</text>
        </view>

        <template v-else-if="data">
          <view v-if="errMsg" class="ds-err-bar" @click="fetchReport(fromDate || undefined, toDate || undefined)">
            <text>{{ errMsg }} · 点击重试</text>
          </view>

          <!-- 区间汇总 Hero 卡 -->
          <view class="ds-hero" data-qa="daily-summary-card">
            <view class="ds-hero-top">
              <view class="ds-hero-main">
                <text class="ds-kicker">区间营业实收（6 渠道之和）</text>
                <text class="ds-big ds-mono" data-qa="daily-sum-actual">{{ money(data.summary.actualRev) }}</text>
              </view>
              <view class="ds-hero-r ds-mono">
                <text class="ds-kicker">收款总额</text>
                <text class="ds-hero-v2" data-qa="daily-sum-received">{{ money(data.summary.totalReceived) }}</text>
              </view>
            </view>

            <view class="ds-kpi-grid ds-mono">
              <view class="ds-kpi">
                <text class="ds-kpi-k">营业额</text>
                <text class="ds-kpi-v" data-qa="daily-sum-turnover">{{ money(data.summary.turnover) }}</text>
              </view>
              <view class="ds-kpi">
                <text class="ds-kpi-k">会员实收</text>
                <text class="ds-kpi-v" data-qa="daily-sum-topup">{{ money(data.summary.cardTopup) }}</text>
              </view>
              <view class="ds-kpi">
                <text class="ds-kpi-k">会员消费</text>
                <text class="ds-kpi-v ds-val-crimson" data-qa="daily-sum-mspend">{{ money(data.summary.memberSpend) }}</text>
              </view>
              <view class="ds-kpi">
                <text class="ds-kpi-k">结清单数</text>
                <text class="ds-kpi-v">{{ data.summary.orderCount }} 单</text>
              </view>
            </view>

            <view class="ds-ch-grid ds-mono" data-qa="daily-sum-channels">
              <view class="ds-ch-cell">
                <text class="ds-ch-k">微信</text>
                <text class="ds-ch-v">{{ money(data.summary.wxRev) }}</text>
              </view>
              <view class="ds-ch-cell">
                <text class="ds-ch-k">支付宝</text>
                <text class="ds-ch-v">{{ money(data.summary.aliRev) }}</text>
              </view>
              <view class="ds-ch-cell">
                <text class="ds-ch-k">现金</text>
                <text class="ds-ch-v">{{ money(data.summary.cashRev) }}</text>
              </view>
              <view class="ds-ch-cell">
                <text class="ds-ch-k">美团</text>
                <text class="ds-ch-v">{{ money(data.summary.meituanRev) }}</text>
              </view>
              <view class="ds-ch-cell">
                <text class="ds-ch-k">抖音</text>
                <text class="ds-ch-v">{{ money(data.summary.douyinRev) }}</text>
              </view>
              <view class="ds-ch-cell">
                <text class="ds-ch-k">其他</text>
                <text class="ds-ch-v">{{ money(data.summary.otherRev) }}</text>
              </view>
            </view>
          </view>

          <!-- 每日营业日明细卡片列表 -->
          <view class="ds-sec-head">
            <text class="ds-sec-t">按营业日明细</text>
            <text class="ds-sec-s">点击任意日期直达当日营业报表 ›</text>
          </view>

          <view v-if="!visibleDays.length" class="ds-empty" data-qa="daily-empty">所选区间暂无营业记录</view>

          <view v-else class="ds-list">
            <view
              v-for="row in visibleDays"
              :key="row.bizDate"
              class="ds-card"
              :class="!row.hasData ? 'ds-card-idle' : ''"
              :data-qa="'daily-row-' + row.bizDate"
              @click="openBizDay(row)"
            >
              <view class="ds-card-head">
                <view class="ds-card-hl ds-mono">
                  <text class="ds-date">{{ row.bizDate }}</text>
                  <text class="ds-wk">{{ weekdayTag(row.bizDate) }}</text>
                  <text v-if="row.bizDate === data.today" class="ds-tag-today">今日</text>
                  <text v-else-if="!row.hasData" class="ds-tag-idle">无营业</text>
                </view>
                <view class="ds-card-hr ds-mono">
                  <text class="ds-orders">{{ row.orderCount }} 单</text>
                  <text class="ds-go">明细 ›</text>
                </view>
              </view>

              <view class="ds-metrics ds-mono">
                <view class="ds-m">
                  <text class="ds-m-k">营业额</text>
                  <text class="ds-m-v">{{ money(row.turnover) }}</text>
                </view>
                <view class="ds-m">
                  <text class="ds-m-k">营业实收</text>
                  <text class="ds-m-v ds-m-hi">{{ money(row.actualRev) }}</text>
                </view>
                <view class="ds-m">
                  <text class="ds-m-k">收款总额</text>
                  <text class="ds-m-v">{{ money(row.totalReceived) }}</text>
                </view>
                <view class="ds-m">
                  <text class="ds-m-k">会员实收</text>
                  <text class="ds-m-v">{{ money(row.cardTopup) }}</text>
                </view>
                <view class="ds-m">
                  <text class="ds-m-k">会员消费</text>
                  <text class="ds-m-v" :class="row.memberSpend !== 0 ? 'ds-val-crimson' : ''">{{ money(row.memberSpend) }}</text>
                </view>
              </view>

              <view class="ds-day-ch ds-mono">
                <view class="ds-dc-item">
                  <text class="ds-dc-k">微信</text>
                  <text class="ds-dc-v">{{ money(row.wxRev) }}</text>
                </view>
                <view class="ds-dc-item">
                  <text class="ds-dc-k">支付宝</text>
                  <text class="ds-dc-v">{{ money(row.aliRev) }}</text>
                </view>
                <view class="ds-dc-item">
                  <text class="ds-dc-k">现金</text>
                  <text class="ds-dc-v">{{ money(row.cashRev) }}</text>
                </view>
                <view class="ds-dc-item">
                  <text class="ds-dc-k">美团</text>
                  <text class="ds-dc-v">{{ money(row.meituanRev) }}</text>
                </view>
                <view class="ds-dc-item">
                  <text class="ds-dc-k">抖音</text>
                  <text class="ds-dc-v">{{ money(row.douyinRev) }}</text>
                </view>
                <view class="ds-dc-item">
                  <text class="ds-dc-k">其他</text>
                  <text class="ds-dc-v">{{ money(row.otherRev) }}</text>
                </view>
              </view>
            </view>
          </view>
        </template>
      </view>
    </scroll-view>
  </view>
</template>

<style scoped>
.ds-page {
  width: 100%;
  height: 100vh;
  background: #060609;
  color: #F4F6FA;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  box-sizing: border-box;
}
.ds-mono {
  font-family: "Outfit", -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif;
  font-variant-numeric: tabular-nums;
}
.ds-head {
  padding: 14px 16px 10px;
  background: #0B0B10;
  border-bottom: 1px solid rgba(255, 255, 255, 0.07);
  flex-shrink: 0;
}
.ds-head-l {
  display: flex;
  align-items: center;
  gap: 10px;
}
.ds-back {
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
.ds-title-wrap {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.ds-title {
  font-size: 16px;
  font-weight: 600;
  color: #F4F6FA;
}
.ds-sub {
  font-size: 11px;
  color: #8E95A8;
}
.ds-filter {
  padding: 10px 14px;
  background: #0A0A0F;
  border-bottom: 1px solid rgba(255, 255, 255, 0.06);
  display: flex;
  flex-direction: column;
  gap: 8px;
  flex-shrink: 0;
}
.ds-filter-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.ds-pills {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.ds-pill {
  padding: 5px 11px;
  border-radius: 999px;
  font-size: 12px;
  color: #9DA4B8;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.08);
}
.ds-pill-on {
  background: #E5E8F0;
  color: #0B0B10;
  border-color: #E5E8F0;
  font-weight: 600;
}
.ds-toggle {
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 11px;
  color: #9DA4B8;
  background: rgba(255, 255, 255, 0.04);
  border: 1px solid rgba(255, 255, 255, 0.09);
  flex-shrink: 0;
}
.ds-toggle-on {
  background: rgba(196, 37, 61, 0.16);
  border-color: rgba(196, 37, 61, 0.45);
  color: #F4F6FA;
}
.ds-date-row {
  display: flex;
  align-items: center;
  gap: 8px;
}
.ds-date-chip {
  padding: 6px 11px;
  border-radius: 10px;
  background: #13131A;
  border: 1px solid rgba(255, 255, 255, 0.12);
  font-size: 12px;
  color: #E5E8F0;
}
.ds-date-sep {
  font-size: 11px;
  color: #6F768A;
}
.ds-date-limit {
  margin-left: auto;
  font-size: 10.5px;
  color: #7D8498;
}
.ds-scroll {
  flex: 1;
  width: 100%;
}
.ds-body {
  padding: 12px 14px 36px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.ds-state {
  padding: 48px 16px;
  text-align: center;
  font-size: 13px;
  color: #8E95A8;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.ds-state-err {
  color: #E06478;
}
.ds-retry {
  font-size: 12px;
  color: #CFD6E6;
}
.ds-err-bar {
  padding: 8px 12px;
  border-radius: 10px;
  background: rgba(196, 37, 61, 0.14);
  border: 1px solid rgba(196, 37, 61, 0.35);
  font-size: 11.5px;
  color: #F19AA8;
}
.ds-denied {
  margin-top: 32px;
  padding: 28px 18px;
  border-radius: 16px;
  background: #0F0F14;
  border: 1px solid rgba(255, 255, 255, 0.08);
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  text-align: center;
}
.ds-denied-t {
  font-size: 15px;
  font-weight: 600;
  color: #F4F6FA;
}
.ds-denied-d {
  font-size: 12px;
  color: #8E95A8;
  line-height: 1.5;
}
.ds-denied-btn {
  margin-top: 8px;
  padding: 8px 20px;
  border-radius: 999px;
  background: #E5E8F0;
  color: #0B0B10;
  font-size: 12.5px;
  font-weight: 600;
}
.ds-hero {
  background: linear-gradient(155deg, #161621 0%, #0E0E14 100%);
  border: 1px solid rgba(255, 255, 255, 0.1);
  border-radius: 18px;
  padding: 15px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.ds-hero-top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}
.ds-hero-main {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.ds-hero-r {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 4px;
}
.ds-kicker {
  font-size: 11px;
  color: #8E95A8;
}
.ds-big {
  font-size: 26px;
  font-weight: 700;
  color: #F4F6FA;
  line-height: 1.1;
}
.ds-hero-v2 {
  font-size: 17px;
  font-weight: 600;
  color: #CFD6E6;
}
.ds-kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
  padding-top: 10px;
  border-top: 1px solid rgba(255, 255, 255, 0.08);
}
.ds-kpi {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.ds-kpi-k {
  font-size: 10.5px;
  color: #7D8498;
}
.ds-kpi-v {
  font-size: 13px;
  font-weight: 600;
  color: #E5E8F0;
}
.ds-val-crimson {
  color: #E06478;
}
.ds-ch-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 6px;
  padding: 10px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.03);
  border: 1px solid rgba(255, 255, 255, 0.06);
}
.ds-ch-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.ds-ch-k {
  font-size: 10px;
  color: #7D8498;
}
.ds-ch-v {
  font-size: 12px;
  font-weight: 600;
  color: #CFD6E6;
}
.ds-sec-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  padding: 2px 2px 0;
}
.ds-sec-t {
  font-size: 13.5px;
  font-weight: 600;
  color: #F4F6FA;
}
.ds-sec-s {
  font-size: 11px;
  color: #7D8498;
}
.ds-empty {
  padding: 40px 16px;
  text-align: center;
  font-size: 13px;
  color: #7D8498;
  background: #0F0F14;
  border-radius: 16px;
  border: 1px solid rgba(255, 255, 255, 0.07);
}
.ds-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.ds-card {
  background: #0F0F14;
  border: 1px solid rgba(255, 255, 255, 0.08);
  border-radius: 16px;
  padding: 12px 14px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.ds-card-idle {
  opacity: 0.62;
}
.ds-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.ds-card-hl {
  display: flex;
  align-items: center;
  gap: 6px;
}
.ds-date {
  font-size: 14px;
  font-weight: 700;
  color: #F4F6FA;
}
.ds-wk {
  font-size: 11px;
  color: #8E95A8;
}
.ds-tag-today {
  padding: 1px 6px;
  border-radius: 999px;
  font-size: 10px;
  background: rgba(196, 37, 61, 0.2);
  border: 1px solid rgba(196, 37, 61, 0.45);
  color: #F4F6FA;
}
.ds-tag-idle {
  padding: 1px 6px;
  border-radius: 999px;
  font-size: 10px;
  background: rgba(255, 255, 255, 0.05);
  color: #7D8498;
}
.ds-card-hr {
  display: flex;
  align-items: center;
  gap: 8px;
}
.ds-orders {
  font-size: 11.5px;
  color: #9DA4B8;
}
.ds-go {
  font-size: 11.5px;
  color: #CFD6E6;
}
.ds-metrics {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 6px;
}
.ds-m {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.ds-m-k {
  font-size: 10px;
  color: #7D8498;
}
.ds-m-v {
  font-size: 12px;
  font-weight: 600;
  color: #D2D8E8;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.ds-m-hi {
  color: #F4F6FA;
  font-weight: 700;
}
.ds-day-ch {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 6px;
  padding-top: 8px;
  border-top: 1px solid rgba(255, 255, 255, 0.06);
}
.ds-dc-item {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 4px;
  padding: 4px 7px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.025);
}
.ds-dc-k {
  font-size: 10px;
  color: #7D8498;
}
.ds-dc-v {
  font-size: 11px;
  color: #B9C1D4;
}
</style>
