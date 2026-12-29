<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { me } from '@/utils/session'
import { loadMe } from '@/api/bar/auth'
import { img } from '@/utils/format'
import { choosePhoto, choosePhotos } from '@/utils/upload'
import {
  getFullShopSetting,
  saveShopProfile,
  saveShopParams,
  saveShopSmsConfig,
  uploadShopMedia,
  type ShopProfileDTO,
  type ShopParamsDTO,
  type SmsConfigDTO,
} from '../api/setting'

type TabId = 'profile' | 'params' | 'sms'
const activeTab = ref<TabId>('profile')
const loading = ref(false)
const saving = ref(false)
const uploading = ref(false)
const isOwner = computed(() => !!me.owner)
const myWb = computed<string[] | null>(() =>
  !me.owner && !me.readOnly && me.perms && me.perms.extPerms && Array.isArray(me.perms.extPerms.workbenchModules)
    ? me.perms.extPerms.workbenchModules
    : null,
)
const canProfileTab = computed<boolean>(() => {
  if (me.owner || me.readOnly) return true
  if (myWb.value !== null) return myWb.value.includes('shop_set')
  return !!me.perms.canAdmin
})
const canParamsTab = computed<boolean>(() => {
  if (me.owner || me.readOnly) return true
  if (myWb.value !== null) return false
  return !!me.perms.canAdmin
})
const canSmsTab = computed<boolean>(() => {
  if (me.owner || me.readOnly) return true
  if (myWb.value !== null) return myWb.value.includes('sms_log')
  return !!me.perms.canAdmin
})
function ensureValidTab() {
  if (activeTab.value === 'profile' && canProfileTab.value) return
  if (activeTab.value === 'params' && canParamsTab.value) return
  if (activeTab.value === 'sms' && canSmsTab.value) return
  if (canProfileTab.value) activeTab.value = 'profile'
  else if (canSmsTab.value) activeTab.value = 'sms'
  else if (canParamsTab.value) activeTab.value = 'params'
}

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

const WEEKDAYS = [
  { v: 1, label: '周一' },
  { v: 2, label: '周二' },
  { v: 3, label: '周三' },
  { v: 4, label: '周四' },
  { v: 5, label: '周五' },
  { v: 6, label: '周六' },
  { v: 7, label: '周日' },
]

const WIPE_MODES = [
  { v: 0, label: '实款实收', sub: '不自动抹零' },
  { v: 1, label: '抹去分', sub: '如 88.88→88.80' },
  { v: 2, label: '抹去角分', sub: '如 88.88→88.00' },
  { v: 3, label: '抹去个位元', sub: '如 88.88→80.00' },
]

const TABLE_STATE_KEYS = [
  { key: 'empty', label: '空台', def: '#14151C' },
  { key: 'reserved', label: '预订', def: '#261C3D' },
  { key: 'opened', label: '开台', def: '#2D2113' },
  { key: 'paid', label: '消费', def: '#34131E' },
  { key: 'postpay', label: '后结', def: '#15223B' },
  { key: 'groupon', label: '团购', def: '#32162A' },
]

// 12 款官方精调高对比暗场宝石色卡（严禁亮白/荧光破坏浅色字对比度）
const GEM_SWATCHES = [
  { name: '黑曜石', hex: '#14151C' },
  { name: '冷石墨', hex: '#1D212D' },
  { name: '绯烟红', hex: '#34131E' },
  { name: '勃艮第', hex: '#3B141A' },
  { name: '玫瑰紫', hex: '#32162A' },
  { name: '星云紫', hex: '#261C3D' },
  { name: '午夜蓝', hex: '#15223B' },
  { name: '深海蓝', hex: '#122938' },
  { name: '松石青', hex: '#112B2B' },
  { name: '黛玉绿', hex: '#152B21' },
  { name: '琥珀金', hex: '#2D2113' },
  { name: '焦糖棕', hex: '#2D1B14' },
]

const HOUR_OPTS = Array.from({ length: 24 }, (_, i) => (i < 10 ? '0' + i : String(i)) + ':00')

const profile = reactive<ShopProfileDTO>({
  shopCode: '',
  shopName: '',
  shortName: '',
  contactPhone: '',
  complaintPhone: '',
  address: '',
  latitude: null,
  longitude: null,
  openWeekdays: [1, 2, 3, 4, 5, 6, 7],
  openTimeSlots: [],
  notice: '',
  media: { bannerUrls: [], doorUrl: '', logoUrl: '', bizLicenseUrl: '', foodLicenseUrl: '' },
  openNow: true,
  openHoursText: '全天营业',
})
const latInput = ref('')
const lngInput = ref('')

const params = reactive<ShopParamsDTO>({
  floatAmount: 0,
  autoClearAfterPay: false,
  unpaidCancelMinutes: 10,
  wipeMode: 0,
  wipeScanEnabled: true,
  wipePosEnabled: true,
  allowDeleteProduct: true,
  allowChannelRefund: true,
  voidApprovalEnabled: true,
  swapApprovalEnabled: true,
  showTableAmount: true,
  postpayAllowCancel: false,
  tableColors: {},
  longPressEnterTable: false,
  autoClearEnabled: false,
  autoClearTime: '06:00',
  autoDailyCloseEnabled: false,
  autoDailyCloseTime: '06:00',
  wineAutoStockIn: false,
})
const floatYuanInput = ref('0')
const unpaidMinInput = ref('10')
const activeColorKey = ref('empty')

const sms = reactive<SmsConfigDTO>({
  memberSpendVerify: false,
  memberCouponVerify: false,
  reserveOkGuest: true,
  reserveOkStaff: true,
  reserveArriveGuest: false,
  reserveArriveStaff: true,
  memberTopup: true,
  memberAdminAdjust: true,
  memberSpend: true,
  memberTopupCoupon: true,
  memberManualCoupon: true,
  creditSignGuest: true,
  creditRepayGuest: true,
  voucherRedeemGuest: true,
  wineTakeVerify: true,
  wineStoreNotify: true,
  wineStoreShowDetail: true,
  wineTakeNotify: true,
  wineTakeShowDetail: true,
  wineExtendNotify: true,
  wineExpireRemind: true,
  remindDays: '1,3,7',
  remindHour: 16,
})

const smsGroupsOpen = reactive<Record<string, boolean>>({
  verify: true,
  reserve: false,
  member: false,
  wine: true,
})

const activeColorHex = computed(() => {
  const custom = params.tableColors && params.tableColors[activeColorKey.value]
  if (custom) return custom
  const found = TABLE_STATE_KEYS.find((x) => x.key === activeColorKey.value)
  return found ? found.def : '#14151C'
})

const activeColorLabel = computed(() => {
  const found = TABLE_STATE_KEYS.find((x) => x.key === activeColorKey.value)
  return found ? found.label : '空台'
})

function toast(title: string) {
  uni.showToast({ title, icon: 'none', duration: 2200 })
}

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

function openSmsLogPage() {
  uni.redirectTo({ url: '/sub-manage/sms-log/index' })
}

function colorForStateKey(key: string): string {
  const custom = params.tableColors && params.tableColors[key]
  if (custom) return custom
  const found = TABLE_STATE_KEYS.find((x) => x.key === key)
  return found ? found.def : '#14151C'
}

function pickSwatch(hex: string) {
  params.tableColors = { ...(params.tableColors || {}), [activeColorKey.value]: hex }
}

function resetTableColors() {
  uni.showModal({
    title: '恢复默认色',
    content: '确认将全部 6 态桌台卡片恢复为官方默认黑曜石色？',
    confirmText: '确认恢复',
    cancelText: '取消',
    success: (res) => {
      if (res.confirm) {
        params.tableColors = {}
        toast('已恢复默认，点保存生效')
      }
    },
  })
}

function toggleWeekday(v: number) {
  const cur = Array.isArray(profile.openWeekdays) ? [...profile.openWeekdays] : []
  const idx = cur.indexOf(v)
  if (idx >= 0) {
    if (cur.length <= 1) {
      toast('至少保留 1 个营业日')
      return
    }
    cur.splice(idx, 1)
  } else {
    cur.push(v)
    cur.sort((a, b) => a - b)
  }
  profile.openWeekdays = cur
}

function isWeekdayOn(v: number): boolean {
  return Array.isArray(profile.openWeekdays) && profile.openWeekdays.includes(v)
}

function addTimeSlot() {
  if (profile.openTimeSlots.length >= 6) {
    toast('最多配置 6 个营业时段')
    return
  }
  profile.openTimeSlots = [...profile.openTimeSlots, { start: '18:00', end: '03:00' }]
}

function removeTimeSlot(idx: number) {
  const next = [...profile.openTimeSlots]
  next.splice(idx, 1)
  profile.openTimeSlots = next
}

function onSlotStartChange(idx: number, e: any) {
  const v = val(e)
  if (!v) return
  const next = [...profile.openTimeSlots]
  if (next[idx]) next[idx] = { ...next[idx], start: v }
  profile.openTimeSlots = next
}

function onSlotEndChange(idx: number, e: any) {
  const v = val(e)
  if (!v) return
  const next = [...profile.openTimeSlots]
  if (next[idx]) next[idx] = { ...next[idx], end: v }
  profile.openTimeSlots = next
}

function onChooseLocation() {
  try {
    uni.chooseLocation({
      success: (res: any) => {
        if (res && res.address) {
          profile.address = res.name && !String(res.address).includes(res.name)
            ? `${res.address} ${res.name}`
            : String(res.address)
        }
        if (res && res.latitude != null) latInput.value = String(Number(res.latitude).toFixed(6))
        if (res && res.longitude != null) lngInput.value = String(Number(res.longitude).toFixed(6))
      },
      fail: () => {
        toast('未打开选点，可直接手填地址与坐标')
      },
    })
  } catch (_) {
    toast('当前端暂不支持地图选点，请直接手填')
  }
}

async function pickSingleMedia(field: 'doorUrl' | 'logoUrl' | 'bizLicenseUrl' | 'foodLicenseUrl') {
  if (uploading.value) return
  try {
    const filePath = await choosePhoto()
    if (!filePath) return
    uploading.value = true
    const saved = await uploadShopMedia(filePath)
    profile.media = { ...(profile.media || { bannerUrls: [] }), [field]: saved.url }
    toast('上传成功，点保存生效')
  } catch (e: any) {
    toast((e && e.message) || '上传失败')
  } finally {
    uploading.value = false
  }
}

function clearSingleMedia(field: 'doorUrl' | 'logoUrl' | 'bizLicenseUrl' | 'foodLicenseUrl') {
  profile.media = { ...(profile.media || { bannerUrls: [] }), [field]: '' }
}

async function pickBanners() {
  if (uploading.value) return
  const cur = Array.isArray(profile.media && profile.media.bannerUrls) ? profile.media.bannerUrls : []
  const left = Math.max(0, 6 - cur.length)
  if (left <= 0) {
    toast('宣传图最多上传 6 张')
    return
  }
  try {
    const paths = await choosePhotos(left)
    if (!paths.length) return
    uploading.value = true
    const added: string[] = []
    for (const p of paths) {
      const saved = await uploadShopMedia(p)
      if (saved && saved.url) added.push(saved.url)
    }
    profile.media = { ...(profile.media || { bannerUrls: [] }), bannerUrls: [...cur, ...added].slice(0, 6) }
    toast(`已上传 ${added.length} 张，点保存生效`)
  } catch (e: any) {
    toast((e && e.message) || '上传失败')
  } finally {
    uploading.value = false
  }
}

function removeBanner(idx: number) {
  const next = [...(profile.media.bannerUrls || [])]
  next.splice(idx, 1)
  profile.media = { ...profile.media, bannerUrls: next }
}

function previewImg(u: string) {
  if (!u) return
  const full = img(u)
  uni.previewImage({ urls: [full], current: full })
}

function copyShopCode() {
  const code = String(profile.shopCode || '').trim()
  if (!code) return toast('暂未生成企业号，请稍后刷新')
  uni.setClipboardData({
    data: code,
    success: () => toast('企业号已复制：' + code),
    fail: () => toast('复制失败，请手动抄写：' + code),
  })
}

async function loadData() {
  loading.value = true
  try {
    const data = await getFullShopSetting()
    if (data && data.profile) {
      Object.assign(profile, {
        shopCode: data.profile.shopCode || '',
        shopName: data.profile.shopName || '',
        shortName: data.profile.shortName || '',
        contactPhone: data.profile.contactPhone || '',
        complaintPhone: data.profile.complaintPhone || '',
        address: data.profile.address || '',
        latitude: data.profile.latitude != null ? Number(data.profile.latitude) : null,
        longitude: data.profile.longitude != null ? Number(data.profile.longitude) : null,
        openWeekdays: Array.isArray(data.profile.openWeekdays) && data.profile.openWeekdays.length ? data.profile.openWeekdays : [1, 2, 3, 4, 5, 6, 7],
        openTimeSlots: Array.isArray(data.profile.openTimeSlots) ? data.profile.openTimeSlots : [],
        notice: data.profile.notice || '',
        media: {
          bannerUrls: Array.isArray(data.profile.media && data.profile.media.bannerUrls) ? data.profile.media.bannerUrls : [],
          doorUrl: (data.profile.media && data.profile.media.doorUrl) || '',
          logoUrl: (data.profile.media && data.profile.media.logoUrl) || '',
          bizLicenseUrl: (data.profile.media && data.profile.media.bizLicenseUrl) || '',
          foodLicenseUrl: (data.profile.media && data.profile.media.foodLicenseUrl) || '',
        },
        openNow: data.profile.openNow !== false,
        openHoursText: data.profile.openHoursText || '全天营业',
      })
      latInput.value = profile.latitude != null ? String(profile.latitude) : ''
      lngInput.value = profile.longitude != null ? String(profile.longitude) : ''
    }
    if (data && data.params) {
      Object.assign(params, {
        ...data.params,
        tableColors: data.params.tableColors ? { ...data.params.tableColors } : {},
        autoClearTime: data.params.autoClearTime || '06:00',
        autoDailyCloseTime: data.params.autoDailyCloseTime || '06:00',
      })
      floatYuanInput.value = String(Math.round(Number(params.floatAmount || 0)) / 100)
      unpaidMinInput.value = String(params.unpaidCancelMinutes != null ? params.unpaidCancelMinutes : 10)
    }
    if (data && data.smsConfig) {
      Object.assign(sms, data.smsConfig)
    }
  } catch (e: any) {
    toast((e && e.message) || '读取门店设置失败')
  } finally {
    loading.value = false
  }
}

async function onSaveProfile() {
  if (saving.value || loading.value) return
  const shortClean = String(profile.shortName || '').trim()
  if (shortClean.length > 12) {
    toast('短信签名简称最多 12 个字')
    return
  }
  const latNum = latInput.value.trim() ? Number(latInput.value.trim()) : null
  const lngNum = lngInput.value.trim() ? Number(lngInput.value.trim()) : null
  if (latNum != null && (isNaN(latNum) || latNum < -90 || latNum > 90)) {
    toast('纬度须在 -90 到 90 之间')
    return
  }
  if (lngNum != null && (isNaN(lngNum) || lngNum < -180 || lngNum > 180)) {
    toast('经度须在 -180 到 180 之间')
    return
  }
  saving.value = true
  try {
    await saveShopProfile({
      shopName: String(profile.shopName || '').trim(),
      shortName: shortClean,
      contactPhone: String(profile.contactPhone || '').trim(),
      complaintPhone: String(profile.complaintPhone || '').trim(),
      address: String(profile.address || '').trim(),
      latitude: latNum,
      longitude: lngNum,
      openWeekdays: profile.openWeekdays,
      openTimeSlots: profile.openTimeSlots,
      notice: String(profile.notice || '').trim(),
      media: profile.media,
    })
    await loadMe().catch(() => {})
    toast('门店资料已保存')
  } catch (e: any) {
    toast((e && e.message) || '保存失败')
  } finally {
    saving.value = false
  }
}

async function onSaveParams() {
  if (saving.value || loading.value) return
  const fl = Number(floatYuanInput.value || 0)
  if (isNaN(fl) || fl < 0 || fl > 100000) {
    toast('备用金须在 0 ~ 100000 元之间')
    return
  }
  const um = Math.floor(Number(unpaidMinInput.value || 0))
  if (isNaN(um) || um < 0 || um > 120) {
    toast('未结自动取消须在 0 ~ 120 分钟之间')
    return
  }
  saving.value = true
  try {
    await saveShopParams({
      ...params,
      floatAmount: Math.round(fl * 100),
      unpaidCancelMinutes: um,
      autoClearTime: params.autoClearEnabled ? (params.autoClearTime || '06:00') : params.autoClearTime,
      autoDailyCloseTime: params.autoDailyCloseEnabled ? (params.autoDailyCloseTime || '06:00') : params.autoDailyCloseTime,
    })
    await loadMe().catch(() => {})
    toast('经营参数已保存')
  } catch (e: any) {
    toast((e && e.message) || '保存失败')
  } finally {
    saving.value = false
  }
}

async function onSaveSms() {
  if (saving.value || loading.value) return
  saving.value = true
  try {
    await saveShopSmsConfig({ ...sms })
    toast('短信配置已保存')
  } catch (e: any) {
    toast((e && e.message) || '保存失败')
  } finally {
    saving.value = false
  }
}

function onAutoClearTimeChange(e: any) {
  const v = val(e)
  if (v) params.autoClearTime = v
}

function onAutoCloseTimeChange(e: any) {
  const v = val(e)
  if (v) params.autoDailyCloseTime = v
}

function onRemindHourChange(e: any) {
  const idx = Number((e && e.detail && e.detail.value) || 0)
  if (!isNaN(idx) && idx >= 0 && idx <= 23) sms.remindHour = idx
}

onLoad((opts: any) => {
  const t = opts && opts.tab ? String(opts.tab) : ''
  if (t === 'profile' || t === 'params' || t === 'sms') {
    activeTab.value = t
  }
})

onMounted(async () => {
  if (!me.loaded) {
    await loadMe().catch(() => {})
  }
  ensureValidTab()
  if (canProfileTab.value || canParamsTab.value || canSmsTab.value) {
    loadData()
  }
})
</script>

<template>
  <view class="ss-page">
    <!-- 顶部栏 -->
    <view class="ss-head" :style="'padding-top:' + headPad + 'px;padding-right:' + Math.max(16, capRight) + 'px;'">
      <view class="ss-head-l">
        <view class="ss-back" @click="goBack">‹</view>
        <view class="ss-title-wrap">
          <text class="ss-title">门店与经营设置</text>
          <text class="ss-sub">{{ profile.openNow ? '营业中 · ' + (profile.openHoursText || '全天') : '当前打烊态' }}</text>
        </view>
      </view>
      <view v-if="canSmsTab" class="ss-head-r" @click="openSmsLogPage">短信记录 ›</view>
    </view>

    <!-- 3 段式顶部 Tab（Carbon P1-1：按白名单权限动态呈现，杜绝跨模块假入口与越权） -->
    <view class="ss-tabs">
      <view v-if="canProfileTab" class="ss-tab" :class="activeTab === 'profile' ? 'ss-tab-on' : ''" @click="activeTab = 'profile'">门店信息</view>
      <view v-if="canParamsTab" class="ss-tab" :class="activeTab === 'params' ? 'ss-tab-on' : ''" @click="activeTab = 'params'">经营参数</view>
      <view v-if="canSmsTab" class="ss-tab" :class="activeTab === 'sms' ? 'ss-tab-on' : ''" @click="activeTab = 'sms'">短信开关</view>
    </view>

    <scroll-view scroll-y enhanced :show-scrollbar="false" class="ss-scroll" style="height:0;min-height:0;">
      <view v-if="loading" class="ss-empty">加载门店配置中…</view>

      <!-- Tab 1：门店信息 -->
      <view v-else-if="activeTab === 'profile'" class="ss-body">
        <view class="ss-card ss-code-card" data-qa="shop-code-card">
          <view class="ss-sec-row">
            <view class="ss-code-head">
              <text class="ss-sec-title">门店企业号</text>
              <text class="ss-hint-inline">新员工自主注册时填写</text>
            </view>
            <view class="ss-copy-btn" data-qa="shop-code-copy" @click="copyShopCode">复制企业号</view>
          </view>
          <view class="ss-code-box ss-mono" data-qa="shop-code-val">{{ profile.shopCode || '生成中…' }}</view>
          <text class="ss-code-tip">员工在登录页点「员工注册」输入此企业号即可提交入职申请，老板在「员工管理 → 员工审批」中审核通过。</text>
        </view>

        <view class="ss-card">
          <view class="ss-sec-title">基础门面资料</view>
          <view class="ss-field">
            <text class="ss-label">门店名称</text>
            <input class="ss-input" :value="profile.shopName" placeholder="如：1Kb 精酿酒馆" placeholder-style="color:#5B6172" @input="profile.shopName = val($event)" />
          </view>
          <view class="ss-field">
            <text class="ss-label">短信简称（≤12字）</text>
            <input class="ss-input" :maxlength="12" :value="profile.shortName || ''" placeholder="用于短信签名，最多 12 字" placeholder-style="color:#5B6172" @input="profile.shortName = val($event)" />
          </view>
          <view class="ss-grid2">
            <view class="ss-field">
              <text class="ss-label">联系电话</text>
              <input class="ss-input" :value="profile.contactPhone || ''" placeholder="座机或手机号" placeholder-style="color:#5B6172" @input="profile.contactPhone = val($event)" />
            </view>
            <view class="ss-field">
              <text class="ss-label">投诉电话</text>
              <input class="ss-input" :value="profile.complaintPhone || ''" placeholder="选填" placeholder-style="color:#5B6172" @input="profile.complaintPhone = val($event)" />
            </view>
          </view>
          <view class="ss-field">
            <text class="ss-label">门店公告（客人端展示）</text>
            <textarea class="ss-textarea" :maxlength="500" :value="profile.notice || ''" placeholder="如：每晚 21:00 驻唱开场，未成年人禁止饮酒" placeholder-style="color:#5B6172" @input="profile.notice = val($event)" />
          </view>
        </view>

        <view class="ss-card">
          <view class="ss-sec-row">
            <text class="ss-sec-title">定位地址与营业时段</text>
            <view class="ss-pill-btn" @click="onChooseLocation">地图选点</view>
          </view>
          <view class="ss-field">
            <text class="ss-label">详细地址</text>
            <input class="ss-input" :value="profile.address || ''" placeholder="街道门牌号，客人端可一键导航" placeholder-style="color:#5B6172" @input="profile.address = val($event)" />
          </view>
          <view class="ss-grid2">
            <view class="ss-field">
              <text class="ss-label">纬度 Latitude</text>
              <input class="ss-input ss-mono" type="text" :value="latInput" placeholder="如 31.230416" placeholder-style="color:#5B6172" @input="latInput = val($event)" />
            </view>
            <view class="ss-field">
              <text class="ss-label">经度 Longitude</text>
              <input class="ss-input ss-mono" type="text" :value="lngInput" placeholder="如 121.473701" placeholder-style="color:#5B6172" @input="lngInput = val($event)" />
            </view>
          </view>

          <view class="ss-field">
            <text class="ss-label">营业星期</text>
            <view class="ss-chip-row">
              <view
                v-for="w in WEEKDAYS"
                :key="w.v"
                class="ss-chip"
                :class="isWeekdayOn(w.v) ? 'ss-chip-on' : ''"
                @click="toggleWeekday(w.v)"
              >{{ w.label }}</view>
            </view>
          </view>

          <view class="ss-field">
            <view class="ss-sec-row">
              <text class="ss-label">营业时段（留空表示全天 24h 可点单，支持跨午夜）</text>
              <view class="ss-pill-btn" @click="addTimeSlot">+ 添加时段</view>
            </view>
            <view v-if="!profile.openTimeSlots.length" class="ss-hint">未配置限定时段，当前全天可正常扫码点单</view>
            <view v-for="(slot, idx) in profile.openTimeSlots" :key="idx" class="ss-slot-row">
              <picker mode="time" :value="slot.start" @change="onSlotStartChange(idx, $event)">
                <view class="ss-time-box ss-mono">{{ slot.start }}</view>
              </picker>
              <text class="ss-slot-sep">至</text>
              <picker mode="time" :value="slot.end" @change="onSlotEndChange(idx, $event)">
                <view class="ss-time-box ss-mono">{{ slot.end }}</view>
              </picker>
              <text v-if="slot.end <= slot.start" class="ss-slot-tag">次日</text>
              <view class="ss-del-btn" @click="removeTimeSlot(idx)">删除</view>
            </view>
          </view>
        </view>

        <view class="ss-card">
          <view class="ss-sec-row">
            <text class="ss-sec-title">门店图片与证照公示</text>
            <text class="ss-hint-inline">{{ uploading ? '上传中…' : '客人端可点开查看' }}</text>
          </view>
          <view class="ss-field">
            <view class="ss-sec-row">
              <text class="ss-label">宣传图（最多 6 张）</text>
              <view class="ss-pill-btn" @click="pickBanners">+ 上传宣传图</view>
            </view>
            <view class="ss-media-grid">
              <view v-for="(u, idx) in profile.media.bannerUrls" :key="u + idx" class="ss-thumb-box">
                <image :src="img(u)" mode="aspectFill" class="ss-thumb" @click="previewImg(u)" />
                <view class="ss-thumb-x" @click="removeBanner(idx)">×</view>
              </view>
            </view>
          </view>

          <view class="ss-grid2">
            <view class="ss-media-slot">
              <text class="ss-label">门头照</text>
              <view v-if="profile.media.doorUrl" class="ss-thumb-box ss-thumb-lg">
                <image :src="img(profile.media.doorUrl)" mode="aspectFill" class="ss-thumb" @click="previewImg(profile.media.doorUrl)" />
                <view class="ss-thumb-x" @click="clearSingleMedia('doorUrl')">×</view>
              </view>
              <view v-else class="ss-up-btn" @click="pickSingleMedia('doorUrl')">+ 上传门头照</view>
            </view>
            <view class="ss-media-slot">
              <text class="ss-label">门店 LOGO</text>
              <view v-if="profile.media.logoUrl" class="ss-thumb-box ss-thumb-lg">
                <image :src="img(profile.media.logoUrl)" mode="aspectFill" class="ss-thumb" @click="previewImg(profile.media.logoUrl)" />
                <view class="ss-thumb-x" @click="clearSingleMedia('logoUrl')">×</view>
              </view>
              <view v-else class="ss-up-btn" @click="pickSingleMedia('logoUrl')">+ 上传 LOGO</view>
            </view>
            <view class="ss-media-slot">
              <text class="ss-label">营业执照</text>
              <view v-if="profile.media.bizLicenseUrl" class="ss-thumb-box ss-thumb-lg">
                <image :src="img(profile.media.bizLicenseUrl)" mode="aspectFill" class="ss-thumb" @click="previewImg(profile.media.bizLicenseUrl)" />
                <view class="ss-thumb-x" @click="clearSingleMedia('bizLicenseUrl')">×</view>
              </view>
              <view v-else class="ss-up-btn" @click="pickSingleMedia('bizLicenseUrl')">+ 上传执照</view>
            </view>
            <view class="ss-media-slot">
              <text class="ss-label">食品经营许可证</text>
              <view v-if="profile.media.foodLicenseUrl" class="ss-thumb-box ss-thumb-lg">
                <image :src="img(profile.media.foodLicenseUrl)" mode="aspectFill" class="ss-thumb" @click="previewImg(profile.media.foodLicenseUrl)" />
                <view class="ss-thumb-x" @click="clearSingleMedia('foodLicenseUrl')">×</view>
              </view>
              <view v-else class="ss-up-btn" @click="pickSingleMedia('foodLicenseUrl')">+ 上传许可证</view>
            </view>
          </view>
        </view>
      </view>

      <!-- Tab 2：经营参数 -->
      <view v-else-if="activeTab === 'params'" class="ss-body">
        <view class="ss-card">
          <view class="ss-sec-title">自动抹零规则{{ isOwner ? '' : '（仅店主可改）' }}</view>
          <view class="ss-wipe-grid" :class="!isOwner ? 'ss-row-dim' : ''">
            <view
              v-for="wm in WIPE_MODES"
              :key="wm.v"
              class="ss-wipe-item"
              :class="params.wipeMode === wm.v ? 'ss-wipe-on' : ''"
              @click="isOwner ? (params.wipeMode = wm.v) : toast('自动抹零规则仅店主可修改')"
            >
              <text class="ss-wipe-name">{{ wm.label }}</text>
              <text class="ss-wipe-sub">{{ wm.sub }}</text>
            </view>
          </view>
          <view v-if="params.wipeMode > 0" class="ss-switch-list" :class="!isOwner ? 'ss-row-dim' : ''">
            <view class="ss-sw-row" @click="isOwner ? (params.wipePosEnabled = !params.wipePosEnabled) : toast('自动抹零规则仅店主可修改')">
              <view class="ss-sw-info">
                <text class="ss-sw-title">适用收银端 / 服务员点单</text>
                <text class="ss-sw-desc">收银员若手动改过抹零，则以手动值为准</text>
              </view>
              <view class="ss-tog" :class="params.wipePosEnabled ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="isOwner ? (params.wipeScanEnabled = !params.wipeScanEnabled) : toast('自动抹零规则仅店主可修改')">
              <view class="ss-sw-info">
                <text class="ss-sw-title">适用客人扫码点单</text>
                <text class="ss-sw-desc">客人自主扫码落单同步按抹零规则结算</text>
              </view>
              <view class="ss-tog" :class="params.wipeScanEnabled ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
          </view>
        </view>

        <view class="ss-card">
          <view class="ss-sec-title">收银与权限基础参数</view>
          <view class="ss-grid2">
            <view class="ss-field">
              <text class="ss-label">交班默认备用金（元）</text>
              <input class="ss-input ss-mono" type="digit" :value="floatYuanInput" placeholder="0" placeholder-style="color:#5B6172" @input="floatYuanInput = val($event)" />
            </view>
            <view class="ss-field">
              <text class="ss-label">未结超时取消（分钟，0关）</text>
              <input class="ss-input ss-mono" type="number" :value="unpaidMinInput" placeholder="10" placeholder-style="color:#5B6172" @input="unpaidMinInput = val($event)" />
            </view>
          </view>

          <view class="ss-switch-list">
            <view class="ss-sw-row" :class="!isOwner ? 'ss-row-dim' : ''" @click="isOwner ? (params.autoClearAfterPay = !params.autoClearAfterPay) : toast('自动清台开关仅店主可修改')">
              <view class="ss-sw-info"><text class="ss-sw-title">付款后自动清台{{ isOwner ? '' : '（仅店主）' }}</text><text class="ss-sw-desc">整单付清即刻释放空桌（关则保留续单）</text></view>
              <view class="ss-tog" :class="params.autoClearAfterPay ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="params.showTableAmount = !params.showTableAmount">
              <view class="ss-sw-info"><text class="ss-sw-title">点单桌台显示金额总开关</text><text class="ss-sw-desc">关闭后全员桌台卡片消费金额脱敏为 --</text></view>
              <view class="ss-tog" :class="params.showTableAmount ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="params.postpayAllowCancel = !params.postpayAllowCancel">
              <view class="ss-sw-info"><text class="ss-sw-title">有后结账订单允许清台 / 撤台</text><text class="ss-sw-desc">默认关闭；关闭后有后结账记录的桌台禁止直接清台或撤台</text></view>
              <view class="ss-tog" :class="params.postpayAllowCancel ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="params.allowDeleteProduct = !params.allowDeleteProduct">
              <view class="ss-sw-info"><text class="ss-sw-title">允许删除商品档案</text><text class="ss-sw-desc">关闭后防止误删历史酒水，仅可下架停售</text></view>
              <view class="ss-tog" :class="params.allowDeleteProduct ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" :class="!isOwner ? 'ss-row-dim' : ''" @click="isOwner ? (params.allowChannelRefund = !params.allowChannelRefund) : toast('该高危开关仅店主可修改')">
              <view class="ss-sw-info"><text class="ss-sw-title">允许微信 / 支付宝原路退款{{ isOwner ? '' : '（仅店主）' }}</text><text class="ss-sw-desc">关闭后拦截一切在线通道原路退款</text></view>
              <view class="ss-tog" :class="params.allowChannelRefund ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="params.voidApprovalEnabled = !params.voidApprovalEnabled">
              <view class="ss-sw-info"><text class="ss-sw-title">开启退品审批流</text><text class="ss-sw-desc">关闭后普通店员不可发起退品提审，仅直退权可操作</text></view>
              <view class="ss-tog" :class="params.voidApprovalEnabled ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="params.swapApprovalEnabled = !params.swapApprovalEnabled">
              <view class="ss-sw-info"><text class="ss-sw-title">开启换品审批流</text><text class="ss-sw-desc">关闭后普通店员不可发起换品提审，仅直退权可操作</text></view>
              <view class="ss-tog" :class="params.swapApprovalEnabled ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="params.longPressEnterTable = !params.longPressEnterTable">
              <view class="ss-sw-info"><text class="ss-sw-title">长按桌台直入点单 / 赠送（门店默认）</text><text class="ss-sw-desc">单机亦可在「我的」页按设备微调动作</text></view>
              <view class="ss-tog" :class="params.longPressEnterTable ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="params.wineAutoStockIn = !params.wineAutoStockIn">
              <view class="ss-sw-info"><text class="ss-sw-title">日结存酒自动入库（CJ 单）</text><text class="ss-sw-desc">交班日结时自动将本班整支存酒计入库存</text></view>
              <view class="ss-tog" :class="params.wineAutoStockIn ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
          </view>
        </view>

        <view class="ss-card">
          <view class="ss-sec-title">定时自动化任务</view>
          <view class="ss-switch-list">
            <view class="ss-sw-row" @click="params.autoClearEnabled = !params.autoClearEnabled">
              <view class="ss-sw-info"><text class="ss-sw-title">定时自动清台</text><text class="ss-sw-desc">到达设定时刻自动清理已结清待清台桌位</text></view>
              <view class="ss-tog" :class="params.autoClearEnabled ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view v-if="params.autoClearEnabled" class="ss-time-row">
              <text class="ss-label">执行时间</text>
              <picker mode="time" :value="params.autoClearTime || '06:00'" @change="onAutoClearTimeChange">
                <view class="ss-time-box ss-mono">{{ params.autoClearTime || '06:00' }} ▾</view>
              </picker>
            </view>

            <view class="ss-sw-row" :class="!isOwner ? 'ss-row-dim' : ''" @click="isOwner ? (params.autoDailyCloseEnabled = !params.autoDailyCloseEnabled) : toast('定时日结仅店主可配置')">
              <view class="ss-sw-info"><text class="ss-sw-title">定时自动日结{{ isOwner ? '' : '（仅店主）' }}</text><text class="ss-sw-desc">仅对无未结开放单的班次安全日结，绝不强关脏账</text></view>
              <view class="ss-tog" :class="params.autoDailyCloseEnabled ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view v-if="params.autoDailyCloseEnabled && isOwner" class="ss-time-row">
              <text class="ss-label">日结时间</text>
              <picker mode="time" :value="params.autoDailyCloseTime || '06:00'" @change="onAutoCloseTimeChange">
                <view class="ss-time-box ss-mono">{{ params.autoDailyCloseTime || '06:00' }} ▾</view>
              </picker>
            </view>
          </view>
        </view>

        <!-- 桌台 6 态宝石色卡自定义 -->
        <view class="ss-card">
          <view class="ss-sec-row">
            <text class="ss-sec-title">桌台 6 态宝石色自定义</text>
            <view class="ss-pill-btn" @click="resetTableColors">恢复默认</view>
          </view>
          <view class="ss-chip-row">
            <view
              v-for="st in TABLE_STATE_KEYS"
              :key="st.key"
              class="ss-state-pill"
              :class="activeColorKey === st.key ? 'ss-state-pill-on' : ''"
              @click="activeColorKey = st.key"
            >
              <view class="ss-dot-sw" :style="'background:' + colorForStateKey(st.key)"></view>
              <text>{{ st.label }}</text>
            </view>
          </view>
          <view class="ss-preview-card" :style="'background:' + activeColorHex">
            <view class="ss-prev-top">
              <text class="ss-prev-id ss-mono">A08</text>
              <text class="ss-prev-badge">{{ activeColorLabel }}</text>
            </view>
            <text class="ss-prev-amt ss-mono">¥1,280</text>
            <text class="ss-prev-foot">暗场高对比预览 · {{ activeColorHex }}</text>
          </view>
          <view class="ss-swatch-grid">
            <view
              v-for="sw in GEM_SWATCHES"
              :key="sw.hex"
              class="ss-swatch-item"
              :class="activeColorHex === sw.hex ? 'ss-swatch-on' : ''"
              @click="pickSwatch(sw.hex)"
            >
              <view class="ss-swatch-dot" :style="'background:' + sw.hex"></view>
              <text class="ss-swatch-name">{{ sw.name }}</text>
            </view>
          </view>
        </view>
      </view>

      <!-- Tab 3：22 项短信开关（4 组清爽折叠） -->
      <view v-else class="ss-body">
        <view class="ss-card">
          <view class="ss-acc-head" @click="smsGroupsOpen.verify = !smsGroupsOpen.verify">
            <view>
              <text class="ss-sec-title">1. 安全验证（2项）</text>
              <text class="ss-sw-desc">会员储值扣款与验券短信验证码</text>
            </view>
            <text class="ss-acc-arrow">{{ smsGroupsOpen.verify ? '▴' : '▾' }}</text>
          </view>
          <view v-if="smsGroupsOpen.verify" class="ss-switch-list">
            <view class="ss-sw-row" @click="sms.memberSpendVerify = !sms.memberSpendVerify">
              <view class="ss-sw-info"><text class="ss-sw-title">会员消费短信验证</text><text class="ss-sw-desc">会员卡结账扣款时触发短信校验</text></view>
              <view class="ss-tog" :class="sms.memberSpendVerify ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="sms.memberCouponVerify = !sms.memberCouponVerify">
              <view class="ss-sw-info"><text class="ss-sw-title">会员验券短信验证</text><text class="ss-sw-desc">核销会员礼券时触发短信校验</text></view>
              <view class="ss-tog" :class="sms.memberCouponVerify ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
          </view>
        </view>

        <view class="ss-card">
          <view class="ss-acc-head" @click="smsGroupsOpen.reserve = !smsGroupsOpen.reserve">
            <view>
              <text class="ss-sec-title">2. 预订通知（4项）</text>
              <text class="ss-sw-desc">订台落单与客人到店开台双向提醒</text>
            </view>
            <text class="ss-acc-arrow">{{ smsGroupsOpen.reserve ? '▴' : '▾' }}</text>
          </view>
          <view v-if="smsGroupsOpen.reserve" class="ss-switch-list">
            <view class="ss-sw-row" @click="sms.reserveOkGuest = !sms.reserveOkGuest">
              <view class="ss-sw-info"><text class="ss-sw-title">预订成功 · 给会员</text></view>
              <view class="ss-tog" :class="sms.reserveOkGuest ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="sms.reserveOkStaff = !sms.reserveOkStaff">
              <view class="ss-sw-info"><text class="ss-sw-title">预订成功 · 给销售</text></view>
              <view class="ss-tog" :class="sms.reserveOkStaff ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="sms.reserveArriveGuest = !sms.reserveArriveGuest">
              <view class="ss-sw-info"><text class="ss-sw-title">预订开台 · 给会员</text></view>
              <view class="ss-tog" :class="sms.reserveArriveGuest ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="sms.reserveArriveStaff = !sms.reserveArriveStaff">
              <view class="ss-sw-info"><text class="ss-sw-title">预订开台 · 给销售</text></view>
              <view class="ss-tog" :class="sms.reserveArriveStaff ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
          </view>
        </view>

        <view class="ss-card">
          <view class="ss-acc-head" @click="smsGroupsOpen.member = !smsGroupsOpen.member">
            <view>
              <text class="ss-sec-title">3. 会员账单与礼券（8项）</text>
              <text class="ss-sw-desc">储值、消费、送券、签单与核销通知</text>
            </view>
            <text class="ss-acc-arrow">{{ smsGroupsOpen.member ? '▴' : '▾' }}</text>
          </view>
          <view v-if="smsGroupsOpen.member" class="ss-switch-list">
            <view class="ss-sw-row" @click="sms.memberTopup = !sms.memberTopup">
              <view class="ss-sw-info"><text class="ss-sw-title">储值充值通知</text></view>
              <view class="ss-tog" :class="sms.memberTopup ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="sms.memberAdminAdjust = !sms.memberAdminAdjust">
              <view class="ss-sw-info"><text class="ss-sw-title">后台充值 / 扣款通知</text></view>
              <view class="ss-tog" :class="sms.memberAdminAdjust ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="sms.memberSpend = !sms.memberSpend">
              <view class="ss-sw-info"><text class="ss-sw-title">会员卡消费通知</text></view>
              <view class="ss-tog" :class="sms.memberSpend ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="sms.memberTopupCoupon = !sms.memberTopupCoupon">
              <view class="ss-sw-info"><text class="ss-sw-title">充值送券通知</text></view>
              <view class="ss-tog" :class="sms.memberTopupCoupon ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="sms.memberManualCoupon = !sms.memberManualCoupon">
              <view class="ss-sw-info"><text class="ss-sw-title">手动发券通知</text></view>
              <view class="ss-tog" :class="sms.memberManualCoupon ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="sms.creditSignGuest = !sms.creditSignGuest">
              <view class="ss-sw-info"><text class="ss-sw-title">签单挂账通知</text></view>
              <view class="ss-tog" :class="sms.creditSignGuest ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="sms.creditRepayGuest = !sms.creditRepayGuest">
              <view class="ss-sw-info"><text class="ss-sw-title">签单回款结清通知</text></view>
              <view class="ss-tog" :class="sms.creditRepayGuest ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="sms.voucherRedeemGuest = !sms.voucherRedeemGuest">
              <view class="ss-sw-info"><text class="ss-sw-title">礼券核销通知</text></view>
              <view class="ss-tog" :class="sms.voucherRedeemGuest ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
          </view>
        </view>

        <view class="ss-card">
          <view class="ss-acc-head" @click="smsGroupsOpen.wine = !smsGroupsOpen.wine">
            <view>
              <text class="ss-sec-title">4. 存取酒与到期提醒（7项）</text>
              <text class="ss-sw-desc">验证码、存取明细与到期自动唤醒节奏</text>
            </view>
            <text class="ss-acc-arrow">{{ smsGroupsOpen.wine ? '▴' : '▾' }}</text>
          </view>
          <view v-if="smsGroupsOpen.wine" class="ss-switch-list">
            <view class="ss-sw-row" @click="sms.wineTakeVerify = !sms.wineTakeVerify">
              <view class="ss-sw-info"><text class="ss-sw-title">取酒短信验证码开关</text></view>
              <view class="ss-tog" :class="sms.wineTakeVerify ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="sms.wineStoreNotify = !sms.wineStoreNotify">
              <view class="ss-sw-info"><text class="ss-sw-title">存酒通知</text></view>
              <view class="ss-tog" :class="sms.wineStoreNotify ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view v-if="sms.wineStoreNotify" class="ss-sw-row ss-sw-sub" @click="sms.wineStoreShowDetail = !sms.wineStoreShowDetail">
              <view class="ss-sw-info"><text class="ss-sw-title">↳ 存酒通知允许附带酒水明细</text></view>
              <view class="ss-tog" :class="sms.wineStoreShowDetail ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="sms.wineTakeNotify = !sms.wineTakeNotify">
              <view class="ss-sw-info"><text class="ss-sw-title">取酒通知</text></view>
              <view class="ss-tog" :class="sms.wineTakeNotify ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view v-if="sms.wineTakeNotify" class="ss-sw-row ss-sw-sub" @click="sms.wineTakeShowDetail = !sms.wineTakeShowDetail">
              <view class="ss-sw-info"><text class="ss-sw-title">↳ 取酒通知允许附带酒水明细</text></view>
              <view class="ss-tog" :class="sms.wineTakeShowDetail ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="sms.wineExtendNotify = !sms.wineExtendNotify">
              <view class="ss-sw-info"><text class="ss-sw-title">存酒延期通知</text></view>
              <view class="ss-tog" :class="sms.wineExtendNotify ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="sms.wineExpireRemind = !sms.wineExpireRemind">
              <view class="ss-sw-info"><text class="ss-sw-title">自动到期提醒</text><text class="ss-sw-desc">按提前天数每日整点自动发出唤醒短信</text></view>
              <view class="ss-tog" :class="sms.wineExpireRemind ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view v-if="sms.wineExpireRemind" class="ss-grid2" style="padding-top:8px;">
              <view class="ss-field">
                <text class="ss-label">提前天数（英文逗号,1~60）</text>
                <input class="ss-input ss-mono" :value="sms.remindDays" placeholder="1,3,5,7" placeholder-style="color:#5B6172" @input="sms.remindDays = val($event)" />
              </view>
              <view class="ss-field">
                <text class="ss-label">每日提醒整点</text>
                <picker mode="selector" :range="HOUR_OPTS" :value="sms.remindHour != null ? sms.remindHour : 16" @change="onRemindHourChange">
                  <view class="ss-time-box ss-mono">{{ HOUR_OPTS[sms.remindHour != null ? sms.remindHour : 16] }} ▾</view>
                </picker>
              </view>
            </view>
          </view>
        </view>
      </view>
    </scroll-view>

    <!-- 底部保存坞 -->
    <view class="ss-foot">
      <view
        class="ss-save-btn"
        :class="saving || loading ? 'ss-btn-busy' : ''"
        @click="activeTab === 'profile' ? onSaveProfile() : activeTab === 'params' ? onSaveParams() : onSaveSms()"
      >
        {{ loading ? '读取配置中…' : saving ? '保存中…' : activeTab === 'profile' ? '保存门店资料' : activeTab === 'params' ? '保存经营参数' : '保存短信配置' }}
      </view>
    </view>
  </view>
</template>

<style scoped>
.ss-page { display: flex; flex-direction: column; width: 100%; height: 100vh; background: #060609; color: #F3F4F8; overflow: hidden; }
.ss-head { display: flex; align-items: center; justify-content: space-between; padding: 14px 16px 10px; border-bottom: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.ss-head-l { display: flex; align-items: center; gap: 10px; min-width: 0; }
.ss-back { width: 32px; height: 32px; border-radius: 999px; background: #14151D; border: 1px solid rgba(255,255,255,0.1); display: flex; align-items: center; justify-content: center; font-size: 18px; color: #CFD6E6; flex-shrink: 0; }
.ss-title-wrap { display: flex; flex-direction: column; min-width: 0; }
.ss-title { font-size: 15px; font-weight: 600; color: #F3F4F8; }
.ss-sub { font-size: 10px; color: #8E93A4; margin-top: 1px; }
.ss-head-r { font-size: 11px; color: #CFD6E6; padding: 5px 10px; border-radius: 999px; background: rgba(255,255,255,0.06); border: 1px solid rgba(255,255,255,0.1); flex-shrink: 0; }

.ss-tabs { display: flex; gap: 6px; padding: 10px 16px 8px; flex-shrink: 0; }
.ss-tab { flex: 1; text-align: center; padding: 8px 0; border-radius: 10px; font-size: 12px; color: #8E93A4; background: #0F0F14; border: 1px solid rgba(255,255,255,0.07); }
.ss-tab-on { color: #0A0B0F; background: #CFD6E6; border-color: #CFD6E6; font-weight: 600; }

.ss-scroll { flex: 1; width: 100%; }
.ss-empty { padding: 48px 0; text-align: center; font-size: 12px; color: #6E7487; }
.ss-body { padding: 8px 16px 24px; display: flex; flex-direction: column; gap: 12px; }
.ss-card { background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); border-radius: 16px; padding: 14px; display: flex; flex-direction: column; gap: 10px; }
.ss-sec-row { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.ss-sec-title { font-size: 13px; font-weight: 600; color: #E5E8F0; }
.ss-hint { font-size: 11px; color: #6E7487; padding: 6px 0; }
.ss-hint-inline { font-size: 10px; color: #7C8296; }

.ss-field { display: flex; flex-direction: column; gap: 5px; }
.ss-label { font-size: 11px; color: #8E93A4; }
.ss-input { height: 38px; padding: 0 12px; border-radius: 10px; background: #08080D; border: 1px solid rgba(255,255,255,0.1); font-size: 13px; color: #F3F4F8; }
.ss-textarea { width: 100%; height: 74px; padding: 8px 12px; border-radius: 10px; background: #08080D; border: 1px solid rgba(255,255,255,0.1); font-size: 12px; color: #F3F4F8; box-sizing: border-box; }
.ss-grid2 { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; }
.ss-mono { font-variant-numeric: tabular-nums; }

.ss-pill-btn { font-size: 11px; color: #CFD6E6; padding: 4px 10px; border-radius: 999px; background: rgba(255,255,255,0.08); border: 1px solid rgba(255,255,255,0.12); flex-shrink: 0; }
.ss-chip-row { display: flex; flex-wrap: wrap; gap: 6px; }
.ss-chip { padding: 6px 10px; border-radius: 8px; font-size: 11px; color: #8E93A4; background: #08080D; border: 1px solid rgba(255,255,255,0.08); }
.ss-chip-on { color: #0A0B0F; background: #CFD6E6; border-color: #CFD6E6; font-weight: 600; }

.ss-slot-row { display: flex; align-items: center; gap: 8px; }
.ss-time-row { display: flex; align-items: center; justify-content: space-between; padding: 6px 0 4px; }
.ss-time-box { padding: 6px 12px; border-radius: 8px; background: #08080D; border: 1px solid rgba(255,255,255,0.14); font-size: 12px; color: #F3F4F8; }
.ss-slot-sep { font-size: 11px; color: #6E7487; }
.ss-slot-tag { font-size: 10px; color: #E06478; padding: 2px 6px; border-radius: 6px; background: rgba(196,37,61,0.18); }
.ss-del-btn { margin-left: auto; font-size: 11px; color: #E06478; padding: 4px 8px; }

.ss-media-grid { display: flex; flex-wrap: wrap; gap: 8px; }
.ss-media-slot { display: flex; flex-direction: column; gap: 6px; }
.ss-thumb-box { position: relative; width: 68px; height: 68px; border-radius: 10px; overflow: hidden; border: 1px solid rgba(255,255,255,0.12); }
.ss-thumb-lg { width: 100%; height: 84px; }
.ss-thumb { width: 100%; height: 100%; }
.ss-thumb-x { position: absolute; top: 3px; right: 3px; width: 18px; height: 18px; border-radius: 999px; background: rgba(0,0,0,0.72); color: #fff; font-size: 12px; display: flex; align-items: center; justify-content: center; }
.ss-up-btn { height: 64px; border-radius: 10px; border: 1px dashed rgba(207,214,230,0.28); background: #08080D; color: #8E93A4; font-size: 11px; display: flex; align-items: center; justify-content: center; }

.ss-wipe-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 6px; }
.ss-wipe-item { min-width: 0; padding: 7px 4px; border-radius: 10px; background: #08080D; border: 1px solid rgba(255,255,255,0.08); display: flex; flex-direction: column; align-items: center; text-align: center; gap: 2px; }
.ss-wipe-on { border-color: #CFD6E6; background: rgba(207,214,230,0.12); }
.ss-wipe-name { font-size: 11px; font-weight: 600; color: #F3F4F8; line-height: 1.25; }
.ss-wipe-sub { font-size: 9px; color: #8E93A4; line-height: 1.2; }

.ss-switch-list { display: flex; flex-direction: column; }
.ss-sw-row { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 10px 0; border-bottom: 1px solid rgba(255,255,255,0.05); }
.ss-sw-row:last-child { border-bottom: none; }
.ss-sw-sub { padding-left: 10px; }
.ss-row-dim { opacity: 0.55; }
.ss-sw-info { display: flex; flex-direction: column; gap: 2px; flex: 1; min-width: 0; }
.ss-sw-title { font-size: 12.5px; color: #E5E8F0; }
.ss-sw-desc { font-size: 10.5px; color: #7C8296; }

.ss-tog { width: 42px; height: 24px; border-radius: 999px; background: rgba(255,255,255,0.12); padding: 2px; box-sizing: border-box; display: flex; align-items: center; flex-shrink: 0; }
.ss-tog-on { background: #C4253D; justify-content: flex-end; }
.ss-knob { width: 20px; height: 20px; border-radius: 999px; background: #F3F4F8; }

.ss-state-pill { display: flex; align-items: center; gap: 5px; padding: 5px 9px; border-radius: 999px; font-size: 11px; color: #8E93A4; background: #08080D; border: 1px solid rgba(255,255,255,0.08); }
.ss-state-pill-on { color: #F3F4F8; border-color: #CFD6E6; }
.ss-dot-sw { width: 10px; height: 10px; border-radius: 999px; border: 1px solid rgba(255,255,255,0.35); }
.ss-preview-card { padding: 12px 14px; border-radius: 14px; border: 1px solid rgba(255,255,255,0.14); display: flex; flex-direction: column; gap: 4px; }
.ss-prev-top { display: flex; align-items: center; justify-content: space-between; }
.ss-prev-id { font-size: 15px; font-weight: 600; color: #F3F4F8; }
.ss-prev-badge { font-size: 10px; color: #CFD6E6; padding: 2px 7px; border-radius: 999px; background: rgba(255,255,255,0.1); }
.ss-prev-amt { font-size: 18px; font-weight: 500; color: #E5E8F0; }
.ss-prev-foot { font-size: 10px; color: #9DA4B8; }

.ss-swatch-grid { display: grid; grid-template-columns: repeat(4, 1fr); gap: 8px; }
.ss-swatch-item { padding: 7px 4px; border-radius: 10px; background: #08080D; border: 1px solid rgba(255,255,255,0.08); display: flex; flex-direction: column; align-items: center; gap: 4px; }
.ss-swatch-on { border-color: #CFD6E6; background: rgba(207,214,230,0.08); }
.ss-swatch-dot { width: 22px; height: 22px; border-radius: 999px; border: 1px solid rgba(255,255,255,0.28); }
.ss-swatch-name { font-size: 10px; color: #B8C0D2; }

.ss-acc-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.ss-acc-arrow { font-size: 14px; color: #8E93A4; padding: 0 4px; }

.ss-foot { padding: 10px 16px; padding-bottom: max(14px, env(safe-area-inset-bottom)); background: #0B0B10; border-top: 1px solid rgba(255,255,255,0.08); flex-shrink: 0; }
.ss-save-btn { height: 44px; border-radius: 999px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #F8FAFC; font-size: 14px; font-weight: 600; display: flex; align-items: center; justify-content: center; }
.ss-btn-busy { opacity: 0.6; }
.ss-code-card { border-color: rgba(207,214,230,0.2); background: linear-gradient(160deg, rgba(207,214,230,0.06), #0F0F14 68%); }
.ss-code-head { display: flex; flex-direction: column; gap: 2px; }
.ss-copy-btn { font-size: 11.5px; color: #0A0B0F; background: #CFD6E6; padding: 6px 12px; border-radius: 999px; font-weight: 600; flex-shrink: 0; }
.ss-code-box { padding: 11px 14px; border-radius: 12px; background: #060609; border: 1px solid rgba(255,255,255,0.08); font-size: 22px; font-weight: 600; letter-spacing: 5px; color: #F4F6FA; text-align: center; }
.ss-code-tip { font-size: 11px; color: #8E93A4; line-height: 1.45; }
</style>
