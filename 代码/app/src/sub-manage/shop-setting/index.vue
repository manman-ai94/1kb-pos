<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { onLoad, onUnload } from '@dcloudio/uni-app'
import { me, noteBizDate } from '@/utils/session'
import { loadMe } from '@/api/bar/auth'
import { img } from '@/utils/format'
import { ridKeeper } from '@/utils/rid'
import { choosePhoto, choosePhotos } from '@/utils/upload'
import {
  getFullShopSetting,
  saveShopProfile,
  saveShopParams,
  saveShopSmsConfig,
  uploadShopMedia,
  getEodCheckForCatchup,
  commitEodCatchup,
  closePendingChannelTopupForCatchup,
  EOD_BLOCKED_CODE,
  EOD_CASH_REQUIRED_CODE,
  EOD_CATCHUP_DATE_INVALID_CODE,
  EOD_SHIFT_CHANGED_CODE,
  EOD_REQUEST_ID_REUSED_CODE,
  type ShopProfileDTO,
  type ShopParamsDTO,
  type SmsConfigDTO,
  type CatchupCheckResp,
  type EodCatchupResp,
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
  autoStockDocOnDailyClose: false,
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

// ---------- 1.5.0 Slice 4（#12）一键补日结 ----------
const pendingOpenCatchup = ref(false)
const catchupChecking = ref(false)
const catchupSubmitting = ref(false)
const catchupClosingTxnId = ref<number | null>(null)
const catchupModalOpen = ref(false)
const catchupCheck = ref<CatchupCheckResp | null>(null)
const catchupTargetDate = ref('')
const catchupCashInput = ref('')
const catchupShiftConfirmOpen = ref(false)
const catchupResult = ref<EodCatchupResp | null>(null)
const catchupRid = ridKeeper()

function shiftYmdLocal(ymd: string, deltaDays: number): string {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(ymd || '').trim())
  if (!m) return ''
  const dt = new Date(Number(m[1]), Number(m[2]) - 1, Number(m[3]) + deltaDays)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${dt.getFullYear()}-${p(dt.getMonth() + 1)}-${p(dt.getDate())}`
}

function diffDaysYmdLocal(fromYmd: string, toYmd: string): number {
  const mf = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(fromYmd || '').trim())
  const mt = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(toYmd || '').trim())
  if (!mf || !mt) return 0
  const a = Date.UTC(Number(mf[1]), Number(mf[2]) - 1, Number(mf[3]))
  const b = Date.UTC(Number(mt[1]), Number(mt[2]) - 1, Number(mt[3]))
  return Math.round((b - a) / 86400000)
}

function fmtFenLocal(fen: number | null | undefined, signed = false): string {
  const raw = Number(fen || 0)
  const neg = raw < 0
  const absFen = Math.abs(Math.round(raw))
  const yuanInt = Math.floor(absFen / 100)
  const rem = absFen % 100
  const intStr = String(yuanInt).replace(/\B(?=(\d{3})+(?!\d))/g, ',')
  const decStr = rem === 0 ? '' : '.' + (rem < 10 ? '0' + rem : String(rem)).replace(/0$/, '')
  const prefix = neg ? '−' : signed && absFen > 0 ? '+' : ''
  return `${prefix}¥${intStr}${decStr}`
}

function parseYuanStrictToFen(raw: string): number | null {
  const s = String(raw || '').trim()
  const m = /^(0|[1-9]\d{0,6})(?:\.(\d{1,2}))?$/.exec(s)
  if (!m) return null
  const yuanInt = Number(m[1])
  const dec = m[2] ? Number(m[2].padEnd(2, '0')) : 0
  return yuanInt * 100 + dec
}

const catchupFromDate = computed(() =>
  catchupCheck.value ? (catchupCheck.value.catchupFromBizDate || catchupCheck.value.bizDate || '') : '',
)
const catchupPreAdvancedBlocked = computed(() =>
  !!(catchupCheck.value && catchupCheck.value.preAdvanced && !(catchupCheck.value.bizLagDays && catchupCheck.value.bizLagDays > 0)),
)
const minCatchupTargetDate = computed(() =>
  catchupFromDate.value ? shiftYmdLocal(catchupFromDate.value, 1) : '',
)
const maxCatchupTargetDate = computed(() => {
  const chk = catchupCheck.value
  if (!chk) return ''
  // P1-D：当已预推进至 D+1 且仍有历史中间缺口时，最大目标日封顶至自然今日（防 picker start > end 倒挂）
  if (chk.preAdvanced && chk.naturalBizDate) {
    return chk.naturalBizDate
  }
  return chk.maxCatchupTargetDate || ''
})
const catchupLastCloseDate = computed(() =>
  catchupTargetDate.value ? shiftYmdLocal(catchupTargetDate.value, -1) : '',
)
const catchupSpanDays = computed(() =>
  catchupFromDate.value && catchupTargetDate.value
    ? diffDaysYmdLocal(catchupFromDate.value, catchupTargetDate.value)
    : 0,
)
// P1-D / UX-3：仅当存在开放班次且目标营业日严格晚于该开放班次营业日（即本次补结会覆盖并关闭当前班次）时，才要求盲盘现金与二次确认
const catchupWillCloseOpenShift = computed(() => {
  const chk = catchupCheck.value
  if (!chk || !chk.hasOpenShift || !chk.bizDate || !catchupTargetDate.value) return false
  return diffDaysYmdLocal(chk.bizDate, catchupTargetDate.value) >= 1
})
const catchupDateValid = computed(() => {
  const chk = catchupCheck.value
  if (!chk || !catchupTargetDate.value) return false
  if (maxCatchupTargetDate.value && diffDaysYmdLocal(catchupTargetDate.value, maxCatchupTargetDate.value) < 0) return false
  return catchupSpanDays.value >= 1 && catchupSpanDays.value <= 366
})

function pickDefaultCatchupTarget(res: CatchupCheckResp): string {
  if (!res) return ''
  const from = res.catchupFromBizDate || res.bizDate || ''
  if (!from || (res.preAdvanced && !(res.bizLagDays && res.bizLagDays > 0))) return ''
  const nat = res.naturalBizDate || ''
  const maxT = res.preAdvanced && nat ? nat : (res.maxCatchupTargetDate || '')
  // P1-D：默认优先选「自然今日」（超 366 天则选 from+366），绝不因今晚已开班而静默跳过今日跳选「推进次日 D+1」误关当晚班次
  if (nat && diffDaysYmdLocal(from, nat) >= 1) {
    return diffDaysYmdLocal(from, nat) > 366 ? shiftYmdLocal(from, 366) : nat
  }
  if (maxT && diffDaysYmdLocal(from, maxT) >= 1 && diffDaysYmdLocal(from, maxT) <= 366) {
    return maxT
  }
  return ''
}

async function refreshCatchupCheck(openModal: boolean) {
  if (catchupChecking.value || catchupSubmitting.value) return
  catchupChecking.value = true
  try {
    const res = await getEodCheckForCatchup()
    catchupCheck.value = res
    if (res && res.bizDate) noteBizDate(res.bizDate)
    catchupTargetDate.value = pickDefaultCatchupTarget(res)
    if (openModal) {
      catchupCashInput.value = ''
      catchupShiftConfirmOpen.value = false
      catchupRid.done()
      catchupModalOpen.value = true
    }
  } catch (e: any) {
    if (openModal) {
      toast((e && (e.msg || e.message)) || '日结体检失败，请稍后重试')
    }
  } finally {
    catchupChecking.value = false
  }
}

function onTapOpenCatchup() {
  if (!isOwner.value || me.readOnly) {
    toast('补做日结仅店主可操作')
    return
  }
  refreshCatchupCheck(true)
}

let catchupRecheckTimer: ReturnType<typeof setTimeout> | null = null

function clearCatchupRecheckTimer() {
  if (catchupRecheckTimer != null) {
    clearTimeout(catchupRecheckTimer)
    catchupRecheckTimer = null
  }
}

function closeCatchupModal() {
  if (catchupSubmitting.value) return
  clearCatchupRecheckTimer()
  catchupModalOpen.value = false
  catchupShiftConfirmOpen.value = false
  catchupCashInput.value = ''
  catchupRid.done()
}

function onCatchupTargetPick(e: any) {
  const v = val(e).trim()
  if (!v) return
  catchupTargetDate.value = v
  catchupShiftConfirmOpen.value = false
  catchupRid.done()
}

function selectQuickCatchupTarget(ymd: string) {
  if (!ymd) return
  catchupTargetDate.value = ymd
  catchupShiftConfirmOpen.value = false
  catchupRid.done()
}

function jumpBackLive62WithIntent(type: string) {
  try {
    uni.setStorageSync('bar_eod_jump_intent', { type, ts: Date.now() })
  } catch (_) {}
  catchupModalOpen.value = false
  catchupResult.value = null
  goBack()
}

function openStockCheckDocs() {
  catchupModalOpen.value = false
  uni.navigateTo({ url: '/sub-manage/stock-check/index?tab=docs' })
}

async function onCatchupCloseChannel(txnId: number) {
  if (!txnId || catchupClosingTxnId.value != null || catchupChecking.value || catchupSubmitting.value) return
  catchupClosingTxnId.value = txnId
  try {
    const res = await closePendingChannelTopupForCatchup(txnId)
    const st = res && Number(res.status)
    toast(st === 1 ? '通道确认已到账，已自动入账' : st === 2 ? '已关闭未付扫码单' : '已同步通道状态')
    await refreshCatchupCheck(true)
  } catch (e: any) {
    toast((e && (e.msg || e.message)) || '同步/关单失败，请稍后重试')
  } finally {
    catchupClosingTxnId.value = null
  }
}

function validateCatchupPayload(): { target: string; cashCountedFen?: number; expectedShiftId?: number } | null {
  const chk = catchupCheck.value
  if (!chk) return null
  if (chk.totalBlockerCount > 0) {
    toast('还有未完成项，请先清零阻断后再补结')
    return null
  }
  if (catchupPreAdvancedBlocked.value) {
    toast('当前营业日已超前于自然营业日，无需补结')
    return null
  }
  const target = catchupTargetDate.value.trim()
  if (!target || !catchupDateValid.value) {
    toast('请选择有效目标营业日（晚于待补结起始日且单次跨度不超过 366 天）')
    return null
  }
  let cashCountedFen: number | undefined = undefined
  let expectedShiftId: number | undefined = undefined
  if (catchupWillCloseOpenShift.value) {
    const raw = catchupCashInput.value.trim()
    if (raw === '') {
      toast('本次补结将关闭当前班次，请先清点钱箱录入实点现金')
      return null
    }
    const parsed = parseYuanStrictToFen(raw)
    if (parsed == null || parsed > 100000000) {
      toast('实点现金须为非负数字（最多两位小数）')
      return null
    }
    cashCountedFen = parsed
    expectedShiftId = chk.openShiftId || undefined
  }
  return { target, cashCountedFen, expectedShiftId }
}

async function confirmCatchupSubmit() {
  if (catchupSubmitting.value) return
  const payload = validateCatchupPayload()
  if (!payload) return
  // 1.5.0 L3+ UX-3：本次补结将覆盖并关闭当前开放班次时，须弹出暗黑自绘二次确认卡，防营业中误关当前班次
  if (catchupWillCloseOpenShift.value) {
    catchupShiftConfirmOpen.value = true
    return
  }
  await executeCatchupSubmit(payload)
}

async function confirmCatchupOpenShiftSubmit() {
  if (catchupSubmitting.value) return
  const payload = validateCatchupPayload()
  if (!payload) {
    catchupShiftConfirmOpen.value = false
    return
  }
  await executeCatchupSubmit(payload)
}

async function executeCatchupSubmit(payload: { target: string; cashCountedFen?: number; expectedShiftId?: number }) {
  const { target, cashCountedFen, expectedShiftId } = payload
  const sig = `${target}:${expectedShiftId || 0}:${cashCountedFen != null ? cashCountedFen : 'none'}`
  const requestId = catchupRid.get(sig)
  catchupSubmitting.value = true
  try {
    const res = await commitEodCatchup({
      targetDate: target,
      cashCountedFen,
      expectedShiftId,
      requestId,
    })
    catchupRid.done()
    catchupShiftConfirmOpen.value = false
    catchupModalOpen.value = false
    catchupCashInput.value = ''
    catchupResult.value = res
    if (res && res.targetBizDate) noteBizDate(res.targetBizDate)
    try { uni.setStorageSync('bar_eod_shift_dirty', Date.now()) } catch (_) {}
    refreshCatchupCheck(false).catch(() => {})
  } catch (e: any) {
    catchupShiftConfirmOpen.value = false
    const code = e && e.code
    const msg = (e && (e.msg || e.message)) || '补做日结失败，请稍后重试'
    if (code === EOD_REQUEST_ID_REUSED_CODE || code === EOD_CATCHUP_DATE_INVALID_CODE) {
      catchupRid.done()
      toast(msg)
    } else if (code === EOD_BLOCKED_CODE || code === EOD_CASH_REQUIRED_CODE || code === EOD_SHIFT_CHANGED_CODE) {
      catchupRid.done()
      toast(msg)
      clearCatchupRecheckTimer()
      catchupRecheckTimer = setTimeout(() => {
        catchupRecheckTimer = null
        if (catchupModalOpen.value) refreshCatchupCheck(true)
      }, 300)
    } else {
      toast(msg)
    }
  } finally {
    catchupSubmitting.value = false
  }
}

onLoad((opts: any) => {
  const t = opts && opts.tab ? String(opts.tab) : ''
  if (t === 'profile' || t === 'params' || t === 'sms') {
    activeTab.value = t
  }
  if (opts && String(opts.openCatchup || '') === '1') {
    activeTab.value = 'params'
    pendingOpenCatchup.value = true
  }
})

onUnload(() => {
  clearCatchupRecheckTimer()
})

onMounted(async () => {
  if (!me.loaded) {
    await loadMe().catch(() => {})
  }
  ensureValidTab()
  if (canProfileTab.value || canParamsTab.value || canSmsTab.value) {
    await loadData()
  }
  if (isOwner.value && !me.readOnly && canParamsTab.value) {
    const shouldOpen = pendingOpenCatchup.value
    pendingOpenCatchup.value = false
    refreshCatchupCheck(shouldOpen).catch(() => {})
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
              <view class="ss-sw-info"><text class="ss-sw-title">点单桌台显示金额总开关</text><text class="ss-sw-desc">关闭后全员桌台卡片消费金额隐藏为 --</text></view>
              <view class="ss-tog" :class="params.showTableAmount ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="params.postpayAllowCancel = !params.postpayAllowCancel">
              <view class="ss-sw-info"><text class="ss-sw-title">有后结账订单允许清台 / 撤台</text><text class="ss-sw-desc">默认关闭；关闭后有后结账记录的桌台禁止直接清台或撤台</text></view>
              <view class="ss-tog" :class="params.postpayAllowCancel ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="params.allowDeleteProduct = !params.allowDeleteProduct">
              <view class="ss-sw-info"><text class="ss-sw-title">允许删除商品档案</text><text class="ss-sw-desc">关闭后防止误删历史酒水，仅可下架</text></view>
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
            <view class="ss-sw-row" :class="!isOwner ? 'ss-row-dim' : ''" data-qa="ss-auto-stock-eod" @click="isOwner ? (params.autoStockDocOnDailyClose = !params.autoStockDocOnDailyClose) : toast('日结自动生成库存单据仅店主可配置')">
              <view class="ss-sw-info">
                <text class="ss-sw-title">日结自动生成库存单据{{ isOwner ? '' : '（仅店主）' }}</text>
                <text class="ss-sw-desc">默认关闭；打开后当日执行日结时统一汇总生成销售出库(XS)、反结冲回(TL)、整支存取酒(CJ/QJ)与回收酒水(HS)单据；营业中结账/反结账/存取酒不再实时生单</text>
              </view>
              <view class="ss-tog" :class="params.autoStockDocOnDailyClose ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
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

            <!-- 1.5.0 Slice 4（#12）：定时自动化任务下方「一键日结」入口 -->
            <view class="ss-sw-row ss-catchup-row" :class="!isOwner || me.readOnly ? 'ss-row-dim' : ''">
              <view class="ss-sw-info">
                <view class="ss-catchup-head">
                  <text class="ss-sw-title">补做日结{{ isOwner ? '' : '（仅店主）' }}</text>
                  <text
                    v-if="catchupCheck && catchupCheck.bizLagDays && catchupCheck.bizLagDays > 0"
                    class="ss-lag-tag ss-mono"
                    data-qa="shop-setting-lag-badge"
                  >滞后 {{ catchupCheck.bizLagDays }} 天</text>
                </view>
                <text class="ss-sw-desc ss-mono">
                  {{ catchupCheck && catchupCheck.bizDate ? ('当前营业日 ' + catchupCheck.bizDate + ' · 批量补结滞留营业日并跳至目标日') : '将滞留营业日一次性补结并同步推进营业日' }}
                </text>
              </view>
              <view
                class="ss-catchup-btn"
                :class="catchupChecking ? 'ss-btn-busy' : ''"
                data-qa="shop-setting-eod-catchup-btn"
                @click="onTapOpenCatchup()"
              >{{ catchupChecking ? '检查中…' : '补做日结' }}</view>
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
              <view class="ss-sw-info"><text class="ss-sw-title">会员验券短信验证</text><text class="ss-sw-desc">验会员礼券时触发短信校验</text></view>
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
              <view class="ss-sw-info"><text class="ss-sw-title">签单通知</text></view>
              <view class="ss-tog" :class="sms.creditSignGuest ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="sms.creditRepayGuest = !sms.creditRepayGuest">
              <view class="ss-sw-info"><text class="ss-sw-title">签单回款结清通知</text></view>
              <view class="ss-tog" :class="sms.creditRepayGuest ? 'ss-tog-on' : ''"><view class="ss-knob"></view></view>
            </view>
            <view class="ss-sw-row" @click="sms.voucherRedeemGuest = !sms.voucherRedeemGuest">
              <view class="ss-sw-info"><text class="ss-sw-title">礼券验券通知</text></view>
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

    <!-- 1.5.0 Slice 4（#12）暗黑自绘：一键补日结（日期 / 阻断体检 / 盲盘确认）弹层 -->
    <view v-if="catchupModalOpen && catchupCheck" class="ss-modal-mask" data-qa="eod-catchup-modal">
      <view class="ss-modal-bg" @click="closeCatchupModal()"></view>
      <view class="ss-modal-sheet">
        <view class="ss-modal-head">
          <view class="ss-modal-head-l">
            <text class="ss-modal-title">补做日结</text>
            <text class="ss-modal-sub ss-mono">当前营业日 {{ catchupCheck.bizDate }} · 自然营业日 {{ catchupCheck.naturalBizDate || '' }}</text>
          </view>
          <view class="ss-modal-close" @click="closeCatchupModal()">✕</view>
        </view>

        <scroll-view scroll-y enhanced :show-scrollbar="false" class="ss-modal-scroll">
          <view class="ss-modal-body">
            <!-- 门店营业日与班次状态 -->
            <view class="ss-eod-card">
              <view class="ss-eod-row">
                <text class="ss-eod-k">当前营业日</text>
                <view class="ss-eod-v-wrap">
                  <text class="ss-eod-v ss-mono">{{ catchupCheck.bizDate }}</text>
                  <text v-if="catchupCheck.bizLagDays && catchupCheck.bizLagDays > 0" class="ss-lag-tag ss-mono">滞后 {{ catchupCheck.bizLagDays }} 天</text>
                </view>
              </view>
              <view class="ss-eod-row">
                <text class="ss-eod-k">当前班次</text>
                <text class="ss-eod-v ss-mono">{{ catchupCheck.hasOpenShift ? ('进行中 #' + catchupCheck.openShiftId + '（备用金 ' + fmtFenLocal(catchupCheck.openShiftFloatFen) + '）') : '无开放班次' }}</text>
              </view>
              <view class="ss-eod-row">
                <text class="ss-eod-k">脏账阻断体检</text>
                <text class="ss-eod-v" :class="catchupCheck.totalBlockerCount > 0 ? 'ss-txt-crimson' : 'ss-txt-ok'">
                  {{ catchupCheck.totalBlockerCount > 0 ? ('还有 ' + catchupCheck.totalBlockerCount + ' 项待处理') : '全部清零 ✓' }}
                </text>
              </view>
            </view>

            <!-- A. 存在脏账阻断 -->
            <view v-if="catchupCheck.totalBlockerCount > 0" class="ss-blk-list" data-qa="catchup-blockers">
              <view class="ss-blk-tip">为防止覆盖脏账，请先处理以下未完成项后重新体检：</view>
              <view v-if="catchupCheck.pendingApprovals.length > 0" class="ss-blk-box">
                <view class="ss-blk-head">
                  <text class="ss-blk-title">待处理审批（{{ catchupCheck.pendingApprovals.length }} 项）</text>
                  <text class="ss-blk-go" @click="jumpBackLive62WithIntent('approvals')">去审批 ›</text>
                </view>
                <view v-for="ap in catchupCheck.pendingApprovals.slice(0, 3)" :key="'cap-' + ap.id" class="ss-blk-line">
                  <text class="ss-blk-l">{{ ap.tableNo ? (ap.tableNo + ' · ') : '' }}{{ ap.reqTypeLabel }}</text>
                  <text class="ss-blk-r">{{ ap.reason }}</text>
                </view>
              </view>
              <view v-if="catchupCheck.pendingStockChecks.length > 0" class="ss-blk-box">
                <view class="ss-blk-head">
                  <text class="ss-blk-title">待审核盘点单（{{ catchupCheck.pendingStockChecks.length }} 张）</text>
                  <text class="ss-blk-go" @click="openStockCheckDocs()">去盘点 ›</text>
                </view>
                <view v-for="pd in catchupCheck.pendingStockChecks.slice(0, 3)" :key="'cpd-' + pd.id" class="ss-blk-line">
                  <text class="ss-blk-l ss-mono">{{ pd.docNo }}</text>
                  <text class="ss-blk-r ss-mono">{{ pd.bizDate }}</text>
                </view>
              </view>
              <view v-if="catchupCheck.unsettledTables.length > 0" class="ss-blk-box">
                <view class="ss-blk-head">
                  <text class="ss-blk-title">未结 / 处理中订单（{{ catchupCheck.unsettledTables.length }} 项）</text>
                  <text class="ss-blk-go" @click="jumpBackLive62WithIntent('clear_board')">去处理 ›</text>
                </view>
                <view v-for="u in catchupCheck.unsettledTables.slice(0, 4)" :key="'cu-' + (u.source || 'o') + '-' + (u.txnId || u.orderId)" class="ss-blk-line">
                  <text class="ss-blk-l">{{ u.tableNo }} · {{ u.reason }}</text>
                  <text
                    v-if="u.source === 'channel_gift' && u.canClose && u.txnId"
                    class="ss-blk-act"
                    @click="onCatchupCloseChannel(u.txnId)"
                  >{{ catchupClosingTxnId === u.txnId ? '同步中…' : '同步/关单' }}</text>
                </view>
              </view>
              <view v-if="catchupCheck.pendingClearTables.length > 0" class="ss-blk-box">
                <view class="ss-blk-head">
                  <text class="ss-blk-title">已付待清台（{{ catchupCheck.pendingClearTables.length }} 桌）</text>
                  <text class="ss-blk-go" @click="jumpBackLive62WithIntent('clear_board')">去清台 ›</text>
                </view>
                <view v-for="pc in catchupCheck.pendingClearTables.slice(0, 4)" :key="'cpc-' + pc.tableId" class="ss-blk-line">
                  <text class="ss-blk-l">{{ pc.tableNo }}</text>
                  <text class="ss-blk-r">{{ pc.reason }}</text>
                </view>
              </view>
              <view v-if="catchupCheck.pendingTopups.length > 0" class="ss-blk-box">
                <view class="ss-blk-head">
                  <text class="ss-blk-title">未完成会员充值 / 退款（{{ catchupCheck.pendingTopups.length }} 笔）</text>
                  <text class="ss-blk-go" @click="jumpBackLive62WithIntent('workbench')">去查看 ›</text>
                </view>
                <view v-for="tp in catchupCheck.pendingTopups.slice(0, 4)" :key="'ctp-' + tp.source + '-' + tp.id" class="ss-blk-line">
                  <text class="ss-blk-l">{{ tp.customerName || tp.txnNo || ('#' + tp.id) }} · {{ tp.statusText }}</text>
                  <text
                    v-if="tp.source === 'channel_topup' && tp.canClose"
                    class="ss-blk-act"
                    @click="onCatchupCloseChannel(tp.id)"
                  >{{ catchupClosingTxnId === tp.id ? '同步中…' : '同步/关单' }}</text>
                </view>
              </view>
            </view>

            <!-- B. 已超前自然营业日且无历史缺口 -->
            <view v-else-if="catchupPreAdvancedBlocked" class="ss-eod-card">
              <text class="ss-blk-tip">当前营业日（{{ catchupCheck.bizDate }}）已提前推进至自然营业日次日，次日 06:00 前无需再补做日结；凌晨续营业交班请走「交班对账」。</text>
            </view>

            <!-- C. 0 阻断：目标营业日选择 + 盲盘现金录入 -->
            <view v-else class="ss-eod-form">
              <view class="ss-eod-card">
                <view class="ss-sec-row">
                  <text class="ss-label">推进至目标营业日</text>
                  <picker
                    mode="date"
                    :value="catchupTargetDate || minCatchupTargetDate"
                    :start="minCatchupTargetDate"
                    :end="maxCatchupTargetDate"
                    @change="onCatchupTargetPick"
                  >
                    <view class="ss-time-box ss-mono" data-qa="catchup-target-picker">{{ catchupTargetDate || '请选择' }} ▾</view>
                  </picker>
                </view>
                <view class="ss-chip-row">
                  <view
                    v-if="catchupCheck.naturalBizDate && diffDaysYmdLocal(catchupFromDate, catchupCheck.naturalBizDate) >= 1 && diffDaysYmdLocal(catchupFromDate, catchupCheck.naturalBizDate) <= 366"
                    class="ss-chip ss-mono"
                    :class="catchupTargetDate === catchupCheck.naturalBizDate ? 'ss-chip-on' : ''"
                    @click="selectQuickCatchupTarget(catchupCheck.naturalBizDate)"
                  >自然今日 {{ catchupCheck.naturalBizDate }}</view>
                  <view
                    v-if="!catchupCheck.preAdvanced && maxCatchupTargetDate && diffDaysYmdLocal(catchupFromDate, maxCatchupTargetDate) >= 1 && diffDaysYmdLocal(catchupFromDate, maxCatchupTargetDate) <= 366"
                    class="ss-chip ss-mono"
                    :class="catchupTargetDate === maxCatchupTargetDate ? 'ss-chip-on' : ''"
                    @click="selectQuickCatchupTarget(maxCatchupTargetDate)"
                  >推进次日 {{ maxCatchupTargetDate }}</view>
                </view>
                <text v-if="catchupDateValid" class="ss-eod-preview ss-mono">
                  将一次性补结 {{ catchupFromDate }} 至 {{ catchupLastCloseDate }}（共 {{ catchupSpanDays }} 天），{{ catchupWillCloseOpenShift ? ('关闭当前班次后营业日跳至 ' + catchupTargetDate) : ('不关闭当前班次，补齐后可继续营业') }}
                </text>
                <text v-else class="ss-eod-preview ss-txt-crimson">
                  {{ catchupSpanDays > 366 ? ('当前跨度 ' + catchupSpanDays + ' 天超过单次 366 天上限，请先选较近日期分批补结') : '目标营业日必须晚于待补结起始日且不超出允许上限' }}
                </text>
              </view>

              <!-- 仅补结历史缺口、不覆盖当前开放班次时给出明确安心提示（P1-D） -->
              <view v-if="catchupCheck.hasOpenShift && !catchupWillCloseOpenShift" class="ss-eod-card" data-qa="catchup-history-only-box">
                <text class="ss-eod-preview ss-mono">
                  仅补结历史营业日（{{ catchupFromDate }} ~ {{ catchupLastCloseDate }}），不会关闭当前进行中班次 #{{ catchupCheck.openShiftId }}（{{ catchupCheck.bizDate }}），无需录入钱箱现金。
                </text>
              </view>

              <!-- 本次补结覆盖当前开放班次时：红字强提示 + 盲盘录入实点现金 + 二次确认（UX-3） -->
              <view v-if="catchupWillCloseOpenShift" class="ss-eod-card ss-eod-warn-card" data-qa="catchup-open-shift-box">
                <text class="ss-txt-crimson ss-eod-warn-txt ss-mono" data-qa="catchup-open-shift-warn">
                  将关闭当前班次并核对现金，当晚已发生流水归属 {{ catchupCheck.bizDate }}
                </text>
                <text class="ss-label">当前班次 · 录入实点现金（元）</text>
                <input
                  type="digit"
                  class="ss-input ss-mono"
                  :value="catchupCashInput"
                  placeholder="清点钱箱后输入实点现金金额"
                  placeholder-style="color:#5B6172"
                  data-qa="catchup-cash-input"
                  @input="catchupCashInput = val($event)"
                />
                <text class="ss-hint-inline">提交前隐藏应有现金；提交后将自动结班、生成日结库存单并补齐空营业日台账</text>
              </view>
            </view>
          </view>
        </scroll-view>

        <view class="ss-modal-foot">
          <view v-if="catchupCheck.totalBlockerCount > 0" class="ss-mbtn-ghost" @click="refreshCatchupCheck(true)">{{ catchupChecking ? '复核中…' : '重新体检' }}</view>
          <view v-else class="ss-mbtn-ghost" @click="closeCatchupModal()">{{ catchupPreAdvancedBlocked ? '关闭' : '取消' }}</view>
          <view
            v-if="catchupCheck.totalBlockerCount === 0 && !catchupPreAdvancedBlocked"
            class="ss-mbtn-crimson"
            :class="catchupSubmitting || !catchupDateValid ? 'ss-btn-busy' : ''"
            data-qa="catchup-confirm-btn"
            @click="confirmCatchupSubmit()"
          >{{ catchupSubmitting ? '处理中…' : '确认补结' }}</view>
          <view v-else-if="catchupCheck.totalBlockerCount > 0" class="ss-mbtn-silver" @click="closeCatchupModal()">我知道了</view>
        </view>
      </view>
    </view>

    <!-- 1.5.0 L3+ UX-3：有开放班次时的暗黑自绘二次确认弹窗（禁 uni.showModal） -->
    <view v-if="catchupShiftConfirmOpen && catchupCheck" class="ss-modal-mask ss-modal-mask-top" data-qa="eod-catchup-shift-confirm-modal">
      <view class="ss-modal-bg" @click="!catchupSubmitting && (catchupShiftConfirmOpen = false)"></view>
      <view class="ss-modal-sheet ss-modal-sheet-compact">
        <view class="ss-modal-head">
          <view class="ss-modal-head-l">
            <text class="ss-modal-title">二次确认：关闭当前班次并补结</text>
            <text class="ss-modal-sub ss-mono">进行中班次 #{{ catchupCheck.openShiftId }}</text>
          </view>
          <view class="ss-modal-close" @click="!catchupSubmitting && (catchupShiftConfirmOpen = false)">✕</view>
        </view>
        <view class="ss-modal-body">
          <view class="ss-eod-card ss-eod-warn-card">
            <text class="ss-txt-crimson ss-eod-warn-txt ss-mono" data-qa="catchup-shift-confirm-warn">
              将关闭当前班次并核对现金，当晚已发生流水归属 {{ catchupCheck.bizDate }}
            </text>
            <view class="ss-eod-row">
              <text class="ss-eod-k">录入实点现金</text>
              <text class="ss-eod-v ss-mono">{{ fmtFenLocal(parseYuanStrictToFen(catchupCashInput)) }}</text>
            </view>
            <view class="ss-eod-row">
              <text class="ss-eod-k">补结区间</text>
              <text class="ss-eod-v ss-mono">{{ catchupFromDate }} ~ {{ catchupLastCloseDate }}（共 {{ catchupSpanDays }} 天）</text>
            </view>
            <view class="ss-eod-row">
              <text class="ss-eod-k">完成后营业日</text>
              <text class="ss-eod-v ss-txt-ok ss-mono">{{ catchupTargetDate }}</text>
            </view>
          </view>
        </view>
        <view class="ss-modal-foot">
          <view class="ss-mbtn-ghost" @click="!catchupSubmitting && (catchupShiftConfirmOpen = false)">再想想</view>
          <view
            class="ss-mbtn-crimson"
            :class="catchupSubmitting ? 'ss-btn-busy' : ''"
            data-qa="catchup-shift-confirm-ok"
            @click="confirmCatchupOpenShiftSubmit()"
          >{{ catchupSubmitting ? '补结执行中…' : '确认关闭并补结' }}</view>
        </view>
      </view>
    </view>

    <!-- 1.5.0 Slice 4（#12）暗黑自绘：一键补日结完成回执弹层 -->
    <view v-if="catchupResult" class="ss-modal-mask" data-qa="eod-catchup-result-modal">
      <view class="ss-modal-bg" @click="catchupResult = null"></view>
      <view class="ss-modal-sheet ss-modal-sheet-compact">
        <view class="ss-modal-head">
          <view class="ss-modal-head-l">
            <text class="ss-modal-title">补做日结已完成</text>
            <text class="ss-modal-sub ss-mono">已推进至营业日 {{ catchupResult.targetBizDate }}{{ catchupResult.alreadyDone ? '（幂等回执）' : '' }}</text>
          </view>
          <view class="ss-modal-close" @click="catchupResult = null">✕</view>
        </view>
        <view class="ss-modal-body">
          <view class="ss-eod-card">
            <view v-if="!catchupResult.alreadyDone" class="ss-eod-row">
              <text class="ss-eod-k">补结区间</text>
              <text class="ss-eod-v ss-mono">{{ catchupResult.fromBizDate }} ~ {{ catchupResult.toBizDate }}</text>
            </view>
            <view v-if="!catchupResult.alreadyDone" class="ss-eod-row">
              <text class="ss-eod-k">台账明细</text>
              <text class="ss-eod-v ss-mono">补结 {{ catchupResult.closedDays }} 天（流水 {{ catchupResult.activeDays }} / 空日 {{ catchupResult.emptyDays }}）{{ catchupResult.skippedDays > 0 ? (' · 跳过 ' + catchupResult.skippedDays + ' 天') : '' }}</text>
            </view>
            <view class="ss-eod-row">
              <text class="ss-eod-k">当前营业日</text>
              <text class="ss-eod-v ss-txt-ok ss-mono">{{ catchupResult.targetBizDate }}</text>
            </view>
            <view v-if="catchupResult.shiftClosed" class="ss-eod-row">
              <text class="ss-eod-k">交班结班</text>
              <text class="ss-eod-v ss-mono">#{{ catchupResult.shiftId }} · 实点 {{ fmtFenLocal(catchupResult.cashCountedFen) }} · 差额 {{ fmtFenLocal(catchupResult.cashDiffFen, true) }}</text>
            </view>
          </view>
        </view>
        <view class="ss-modal-foot">
          <view class="ss-mbtn-ghost" @click="catchupResult = null">留在设置</view>
          <view class="ss-mbtn-silver" @click="catchupResult = null; goBack()">返回工作台</view>
        </view>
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

/* 1.5.0 Slice 4（#12）一键补日结入口与暗黑自绘弹层 */
.ss-catchup-row { margin-top: 2px; padding-top: 12px; border-top: 1px solid rgba(255,255,255,0.06); }
.ss-catchup-head { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.ss-lag-tag { font-size: 10px; font-weight: 600; color: #F07D92; padding: 1px 6px; border-radius: 999px; background: rgba(196,37,61,0.2); border: 1px solid rgba(196,37,61,0.48); }
.ss-catchup-btn { padding: 7px 14px; border-radius: 999px; background: rgba(196,37,61,0.18); border: 1px solid rgba(196,37,61,0.55); color: #F4F6FA; font-size: 12px; font-weight: 600; flex-shrink: 0; }

.ss-modal-mask { position: fixed; inset: 0; z-index: 90; display: flex; align-items: flex-end; justify-content: center; }
.ss-modal-mask-top { z-index: 96; }
.ss-eod-warn-card { border-color: rgba(196,37,61,0.45); background: rgba(196,37,61,0.08); }
.ss-eod-warn-txt { font-size: 12px; line-height: 1.5; }
.ss-modal-bg { position: absolute; inset: 0; background: rgba(0,0,0,0.78); }
.ss-modal-sheet { position: relative; z-index: 1; width: 100%; max-height: 82vh; background: #101118; border-top: 1px solid rgba(255,255,255,0.12); border-radius: 22px 22px 0 0; display: flex; flex-direction: column; overflow: hidden; }
.ss-modal-sheet-compact { max-height: 70vh; }
.ss-modal-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 10px; padding: 16px 16px 12px; border-bottom: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.ss-modal-head-l { display: flex; flex-direction: column; gap: 3px; min-width: 0; }
.ss-modal-title { font-size: 15px; font-weight: 600; color: #F4F6FA; }
.ss-modal-sub { font-size: 11px; color: #8E95A8; }
.ss-modal-close { width: 28px; height: 28px; border-radius: 999px; background: rgba(255,255,255,0.07); color: #CFD6E6; font-size: 13px; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.ss-modal-scroll { flex: 1; max-height: 56vh; }
.ss-modal-body { padding: 12px 16px; display: flex; flex-direction: column; gap: 10px; }
.ss-eod-card { background: #0A0B10; border: 1px solid rgba(255,255,255,0.08); border-radius: 14px; padding: 12px; display: flex; flex-direction: column; gap: 8px; }
.ss-eod-form { display: flex; flex-direction: column; gap: 10px; }
.ss-eod-row { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.ss-eod-k { font-size: 11.5px; color: #8E95A8; flex-shrink: 0; }
.ss-eod-v-wrap { display: flex; align-items: center; gap: 6px; }
.ss-eod-v { font-size: 12px; color: #E5E8F0; text-align: right; }
.ss-txt-ok { color: #CFD6E6; font-weight: 600; }
.ss-txt-crimson { color: #F07D92; font-weight: 600; }
.ss-eod-preview { font-size: 11px; color: #B8C0D2; line-height: 1.45; }

.ss-blk-list { display: flex; flex-direction: column; gap: 8px; }
.ss-blk-tip { font-size: 11.5px; color: #CFD6E6; line-height: 1.45; }
.ss-blk-box { background: #0A0B10; border: 1px solid rgba(196,37,61,0.3); border-radius: 12px; padding: 10px 12px; display: flex; flex-direction: column; gap: 6px; }
.ss-blk-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.ss-blk-title { font-size: 12px; font-weight: 600; color: #F4F6FA; }
.ss-blk-go { font-size: 11px; color: #F07D92; font-weight: 500; }
.ss-blk-line { display: flex; align-items: center; justify-content: space-between; gap: 8px; font-size: 11px; color: #9EA6BA; }
.ss-blk-l { min-width: 0; flex: 1; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ss-blk-r { color: #7C8296; flex-shrink: 0; }
.ss-blk-act { font-size: 10.5px; color: #F4F6FA; padding: 2px 8px; border-radius: 999px; background: rgba(196,37,61,0.28); border: 1px solid rgba(196,37,61,0.55); flex-shrink: 0; }

.ss-modal-foot { display: flex; gap: 10px; padding: 12px 16px; padding-bottom: max(16px, env(safe-area-inset-bottom)); border-top: 1px solid rgba(255,255,255,0.08); background: #0B0B10; flex-shrink: 0; }
.ss-mbtn-ghost { flex: 1; height: 42px; border-radius: 999px; background: rgba(255,255,255,0.06); border: 1px solid rgba(255,255,255,0.12); color: #CFD6E6; font-size: 13px; font-weight: 500; display: flex; align-items: center; justify-content: center; }
.ss-mbtn-silver { flex: 1; height: 42px; border-radius: 999px; background: #CFD6E6; color: #060609; font-size: 13px; font-weight: 600; display: flex; align-items: center; justify-content: center; }
.ss-mbtn-crimson { flex: 1.4; height: 42px; border-radius: 999px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #F8FAFC; font-size: 13px; font-weight: 600; display: flex; align-items: center; justify-content: center; }
</style>
