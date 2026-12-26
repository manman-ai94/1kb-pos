<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { getSmsLogPage, getSmsLogTypes, type SmsLogRow } from '../api/setting'

const loading = ref(false)
const types = ref<{ code: string; label: string }[]>([])
const bizType = ref('')
const phoneTail = ref('')
const statusFilter = ref<number | null>(null)
const list = ref<SmsLogRow[]>([])
const total = ref(0)
const pageNo = ref(1)
const pageSize = 20
let fetchSeq = 0

let headPad = 14
let capRight = 0
// #ifdef MP-WEIXIN
try {
  const w: any = (uni as any).getWindowInfo ? (uni as any).getWindowInfo() : uni.getSystemInfoSync()
  const r: any = uni.getMenuButtonBoundingClientRect()
  if (r && r.top > 0) headPad = Math.max(14, Math.round(r.top))
  if (r && r.left > 0 && w && w.windowWidth > 0) {
    capRight = Math.max(96, Math.round(w.windowWidth - r.left + 8))
  }
} catch (_) {
  capRight = 104
}
// #endif

const STATUS_OPTS: { val: number | null; label: string }[] = [
  { val: null, label: '全部状态' },
  { val: 1, label: '模拟落库' },
  { val: 2, label: '发送成功' },
  { val: 0, label: '发送失败' },
]

function val(e: any): string {
  return String((e && e.detail && e.detail.value) || '')
}

function goBack() {
  const pages = typeof getCurrentPages === 'function' ? getCurrentPages() : []
  const idx = pages.findIndex((p: any) => p && String(p.route || '').includes('pages/live62/index'))
  if (idx >= 0 && pages.length - 1 - idx > 0) {
    uni.navigateBack({ delta: pages.length - 1 - idx, fail: () => uni.reLaunch({ url: '/pages/live62/index' }) })
    return
  }
  uni.reLaunch({ url: '/pages/live62/index' })
}

function openSmsConfig() {
  uni.redirectTo({ url: '/sub-manage/shop-setting/index?tab=sms' })
}

function fmtTime(d: any): string {
  if (!d) return ''
  const p = (n: number) => (n < 10 ? '0' + n : String(n))
  if (Array.isArray(d) && d.length >= 5) {
    return `${d[0]}-${p(d[1])}-${p(d[2])} ${p(d[3])}:${p(d[4])}`
  }
  if (typeof d === 'number') {
    const dt = new Date(d < 1e12 ? d * 1000 : d)
    return `${dt.getFullYear()}-${p(dt.getMonth() + 1)}-${p(dt.getDate())} ${p(dt.getHours())}:${p(dt.getMinutes())}`
  }
  return String(d).replace('T', ' ').slice(0, 16)
}

function statusText(st: number): string {
  if (st === 2) return '已发送'
  if (st === 0) return '失败'
  return '模拟落库'
}

function statusCls(st: number): string {
  if (st === 2) return 'sl-st-ok'
  if (st === 0) return 'sl-st-err'
  return 'sl-st-mock'
}

async function fetchList(reset = false) {
  if (!reset && loading.value) return
  if (reset) {
    pageNo.value = 1
    list.value = []
  }
  const seq = ++fetchSeq
  loading.value = true
  try {
    const res = await getSmsLogPage({
      bizType: bizType.value || undefined,
      phoneTail: phoneTail.value.trim() || undefined,
      status: statusFilter.value,
      pageNo: pageNo.value,
      pageSize,
    })
    if (seq !== fetchSeq) return
    const rows = (res && res.list) || []
    list.value = reset ? rows : [...list.value, ...rows]
    total.value = Number((res && res.total) || 0)
  } catch (e: any) {
    if (seq === fetchSeq) uni.showToast({ title: (e && e.message) || '查询短信记录失败', icon: 'none' })
  } finally {
    if (seq === fetchSeq) loading.value = false
  }
}

function selectType(code: string) {
  bizType.value = code
  fetchList(true)
}

function selectStatus(v: number | null) {
  statusFilter.value = v
  fetchList(true)
}

function loadMore() {
  if (loading.value || list.value.length >= total.value) return
  pageNo.value += 1
  fetchList(false)
}

onMounted(async () => {
  try {
    types.value = (await getSmsLogTypes()) || []
  } catch (_) {}
  fetchList(true)
})
</script>

<template>
  <view class="sl-page">
    <view class="sl-head" :style="'padding-top:' + headPad + 'px;padding-right:' + Math.max(16, capRight) + 'px;'">
      <view class="sl-head-l">
        <view class="sl-back" @click="goBack">‹</view>
        <view class="sl-title-wrap">
          <text class="sl-title">短信发送记录</text>
          <text class="sl-sub">共 {{ total }} 条 · 异步安全落库</text>
        </view>
      </view>
      <view class="sl-head-r" @click="openSmsConfig">短信开关 ›</view>
    </view>

    <!-- 筛选区 -->
    <view class="sl-filters">
      <view class="sl-search-row">
        <input
          class="sl-input"
          :maxlength="4"
          :value="phoneTail"
          placeholder="输入手机号后 4 位查询"
          placeholder-style="color:#5B6172"
          @input="phoneTail = val($event)"
          @confirm="fetchList(true)"
        />
        <view class="sl-search-btn" @click="fetchList(true)">查询</view>
      </view>
      <view class="sl-pill-row">
        <view
          v-for="st in STATUS_OPTS"
          :key="String(st.val)"
          class="sl-pill"
          :class="statusFilter === st.val ? 'sl-pill-on' : ''"
          @click="selectStatus(st.val)"
        >{{ st.label }}</view>
      </view>
      <scroll-view scroll-x enhanced :show-scrollbar="false" class="sl-type-scroll">
        <view class="sl-type-track">
          <view class="sl-pill" :class="bizType === '' ? 'sl-pill-on' : ''" @click="selectType('')">全部类型</view>
          <view
            v-for="t in types"
            :key="t.code"
            class="sl-pill"
            :class="bizType === t.code ? 'sl-pill-on' : ''"
            @click="selectType(t.code)"
          >{{ t.label }}</view>
        </view>
      </scroll-view>
    </view>

    <!-- 记录列表 -->
    <scroll-view scroll-y enhanced :show-scrollbar="false" class="sl-scroll" style="height:0;min-height:0;" @scrolltolower="loadMore">
      <view class="sl-list">
        <view v-if="!list.length && !loading" class="sl-empty">暂无符合条件的短信发送记录</view>
        <view v-for="row in list" :key="row.id" class="sl-card">
          <view class="sl-card-top">
            <view class="sl-card-l">
              <text class="sl-biz">{{ row.bizLabel || row.bizType }}</text>
              <text class="sl-phone sl-mono">{{ row.phoneMask }}</text>
            </view>
            <text class="sl-st" :class="statusCls(row.status)">{{ statusText(row.status) }}</text>
          </view>
          <text class="sl-content">{{ row.content }}</text>
          <view class="sl-card-foot">
            <text class="sl-mono">{{ fmtTime(row.sentAt || row.createTime) }}</text>
            <text v-if="row.errorMsg || row.channel" class="sl-resp">{{ row.errorMsg || row.channel }}</text>
          </view>
        </view>
        <view v-if="loading" class="sl-more">加载中…</view>
        <view v-else-if="list.length > 0 && list.length < total" class="sl-more" @click="loadMore">点击加载更多</view>
        <view v-else-if="list.length > 0" class="sl-more">已加载全部 {{ total }} 条</view>
      </view>
    </scroll-view>
  </view>
</template>

<style scoped>
.sl-page { display: flex; flex-direction: column; width: 100%; height: 100vh; background: #060609; color: #F3F4F8; overflow: hidden; }
.sl-head { display: flex; align-items: center; justify-content: space-between; padding: 14px 16px 10px; border-bottom: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.sl-head-l { display: flex; align-items: center; gap: 10px; min-width: 0; }
.sl-back { width: 32px; height: 32px; border-radius: 999px; background: #14151D; border: 1px solid rgba(255,255,255,0.1); display: flex; align-items: center; justify-content: center; font-size: 18px; color: #CFD6E6; flex-shrink: 0; }
.sl-title-wrap { display: flex; flex-direction: column; }
.sl-title { font-size: 15px; font-weight: 600; color: #F3F4F8; }
.sl-sub { font-size: 10px; color: #8E93A4; margin-top: 1px; }
.sl-head-r { font-size: 11px; color: #CFD6E6; padding: 5px 10px; border-radius: 999px; background: rgba(255,255,255,0.06); border: 1px solid rgba(255,255,255,0.1); flex-shrink: 0; }

.sl-filters { padding: 10px 16px 8px; display: flex; flex-direction: column; gap: 8px; border-bottom: 1px solid rgba(255,255,255,0.06); flex-shrink: 0; }
.sl-search-row { display: flex; gap: 8px; }
.sl-input { flex: 1; height: 36px; padding: 0 12px; border-radius: 10px; background: #0F0F14; border: 1px solid rgba(255,255,255,0.1); font-size: 12.5px; color: #F3F4F8; }
.sl-search-btn { padding: 0 16px; height: 36px; border-radius: 10px; background: #CFD6E6; color: #0A0B0F; font-size: 12px; font-weight: 600; display: flex; align-items: center; justify-content: center; }
.sl-pill-row { display: flex; gap: 6px; flex-wrap: wrap; }
.sl-type-scroll { width: 100%; white-space: nowrap; }
.sl-type-track { display: inline-flex; gap: 6px; padding-bottom: 2px; }
.sl-pill { padding: 5px 10px; border-radius: 999px; font-size: 11px; color: #8E93A4; background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); flex-shrink: 0; }
.sl-pill-on { background: #CFD6E6; color: #0A0B0F; border-color: #CFD6E6; font-weight: 600; }

.sl-scroll { flex: 1; width: 100%; }
.sl-list { padding: 12px 16px; padding-bottom: max(20px, env(safe-area-inset-bottom)); display: flex; flex-direction: column; gap: 10px; }
.sl-empty { padding: 54px 0; text-align: center; font-size: 12px; color: #6E7487; }
.sl-card { background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); border-radius: 14px; padding: 12px; display: flex; flex-direction: column; gap: 6px; }
.sl-card-top { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.sl-card-l { display: flex; align-items: center; gap: 8px; min-width: 0; }
.sl-biz { font-size: 12px; font-weight: 600; color: #E5E8F0; }
.sl-phone { font-size: 11.5px; color: #9DA4B8; }
.sl-st { font-size: 10px; padding: 2px 7px; border-radius: 999px; flex-shrink: 0; }
.sl-st-ok { background: rgba(82,196,138,0.16); color: #7CE0AC; }
.sl-st-err { background: rgba(196,37,61,0.2); color: #FF8DA3; }
.sl-st-mock { background: rgba(207,214,230,0.12); color: #CFD6E6; }
.sl-content { font-size: 12px; color: #C5CAD8; line-height: 1.5; word-break: break-all; }
.sl-card-foot { display: flex; align-items: center; justify-content: space-between; font-size: 10px; color: #6E7487; }
.sl-resp { max-width: 160px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.sl-mono { font-variant-numeric: tabular-nums; }
.sl-more { text-align: center; font-size: 11px; color: #6E7487; padding: 10px 0; }
</style>
