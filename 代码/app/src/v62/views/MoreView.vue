<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// Tab 4 · 我的（个人中心 · 80% 稳定 + 20% 疯狂 定稿）：
// 轻顶栏 + 4 张卡（≤1.4 屏 · 90/8/2 黑曜石 · 严守 5A 微信 iOS 虚拟支付红线 · 门店干活绝不倒流）
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import * as Api from '@/api/bar'
import { clearSession, me, sessionGen, view } from '@/utils/session'
import { getKycApplyDetail, type KycApplyDetail } from '@/api/bar/onboarding'
import {
  buildDiagnosticBundle,
  canUseMoneyMask,
  clearSafeCache,
  devicePrefs,
  fmtMacro,
  getAppVersionLabel,
  isMoneyMasked,
  setAutoLockOnColdStartPref,
  setDefaultTabPref,
  setHapticPref,
  setKeepScreenOnPref,
  setLongPressTablePref,
  setNewOrderSoundPref,
  setTableOrderModePref,
  tapHaptic,
  toggleMoneyMask,
  type DefaultTabPref,
  type LongPressTableAction,
  type TableOrderModePref,
} from '@/utils/devicePrefs'
import { state as coreState, fmt, openOverlay, showToast } from '../core'
import { live, leaveLive, purgeBossSensitiveCache, refreshMenu, refreshMore, refreshTables } from '../live'
import ShopSubCard from '../components/ShopSubCard.vue'

// 全局单例防重复绑定 UpdateManager 监听
let updateListenerBound = false

const state = coreState as any

// 1A 严格身份判定：仅本人设备（或手机）上的店主才进店主态；公用机锁回店员视图后全链路按店员口径展示
const isOwner = computed(() => live.on && !!me.owner && (!view.ownSwitch || !!me.ownDevice))
const isPublicLocked = computed(() => live.on && !!view.ownSwitch && !me.ownDevice)
const perfEnabled = computed(() => !live.on || me.modules.includes('perf'))
const displayName = computed(() => state.currentStaff || me.nickname || '员工')
const avatarChar = computed(() => (displayName.value ? displayName.value.slice(0, 1) : '我'))
const shiftName = computed(() => (state.shift && state.shift.name ? String(state.shift.name) : '当前营业班'))
const appVersion = computed(() => getAppVersionLabel())
// 1.6.0 #9：「我的」最上方紧凑醒目企业号 + 一键复制
const shopCode = computed(() => (live.on ? String(me.shopCode || '').trim() : 'DEMO01'))

function copyShopCode() {
  const code = shopCode.value
  if (!code) return
  tapHaptic()
  uni.setClipboardData({
    data: code,
    showToast: false,
    success: () => showToast(`已复制企业号 ${code}`),
    fail: () => showToast('复制失败，请手动抄录企业号', true),
  })
}

const roleBadge = computed(() => {
  if (live.on) {
    if (isPublicLocked.value) return '当班店员'
    if (isOwner.value) return '店主'
    if (me.perms && me.perms.positionName) return me.perms.positionName
  }
  return state.roleLabel || (state.role === 'boss' ? '店主' : '当班店员')
})

// ---------- 卡 1：个人战绩（直接接后端整数分 Api.getPerfMine，2A 如实显示负净额 + 跨班退款扣回） ----------
const perfMine = ref<Api.PerfMine | null>(null)
let perfSeq = 0
let lastPerfAt = 0

async function loadPerfMine(force = false) {
  if (!live.on || !perfEnabled.value || isPublicLocked.value) {
    perfMine.value = null
    return
  }
  const now = Date.now()
  if (!force && perfMine.value && now - lastPerfAt < 15000) return
  const seq = ++perfSeq
  const gen = sessionGen()
  const shopAtCall = me.shopId
  const userAtCall = me.userId
  try {
    const res = await Api.getPerfMine()
    if (seq !== perfSeq || gen !== sessionGen() || isPublicLocked.value || me.shopId !== shopAtCall || me.userId !== userAtCall) return
    perfMine.value = res || null
    lastPerfAt = Date.now()
  } catch (_) {}
}

const demoCommYuan = computed(() =>
  (state.commissions || []).reduce((s: number, c: any) => s + (Number(c.earn) || 0), 0),
)

const perfReady = computed(() => !live.on || !!perfMine.value)

const shiftCommYuan = computed(() => {
  if (!live.on) return demoCommYuan.value
  const p = perfMine.value
  const src = p ? (p.shift || p.today) : null
  return src ? (Number(src.commission) || 0) / 100 : 0
})

const monthCommYuan = computed(() => {
  if (!live.on) return Math.round(demoCommYuan.value * 12)
  const p = perfMine.value
  return p && p.month ? (Number(p.month.commission) || 0) / 100 : 0
})

const todayOrderCount = computed(() => {
  if (!live.on) return (state.commissions || []).length
  const p = perfMine.value
  const src = p ? (p.shift || p.today) : null
  return src ? Number(src.orderCount) || 0 : 0
})

const monthOrderCount = computed(() => {
  if (!live.on) return 38
  const p = perfMine.value
  return p && p.month ? Number(p.month.orderCount) || 0 : 0
})

const shiftCommText = computed(() => (perfReady.value ? fmtMacro(shiftCommYuan.value) : '—'))
const monthCommText = computed(() => (perfReady.value ? fmtMacro(monthCommYuan.value) : '—'))
const todayOrderText = computed(() => (perfReady.value ? `${todayOrderCount.value} 单` : '—'))
const monthOrderText = computed(() => (perfReady.value ? `${monthOrderCount.value} 单` : '—'))

// 2A：明确标明所属周期，同时兼容后端正负符号（取绝对值展示扣回额）
const clawbackInfo = computed<{ amt: number; label: string } | null>(() => {
  if (!live.on || !perfMine.value) return null
  const p = perfMine.value
  const shiftCb = p.shift ? Math.abs(Number(p.shift.clawback) || 0) : 0
  if (shiftCb > 0) return { amt: shiftCb / 100, label: '含本班退款扣回' }
  const todayCb = p.today ? Math.abs(Number(p.today.clawback) || 0) : 0
  if (todayCb > 0) return { amt: todayCb / 100, label: '含今日退款扣回' }
  const monthCb = p.month ? Math.abs(Number(p.month.clawback) || 0) : 0
  if (monthCb > 0) return { amt: monthCb / 100, label: '含本月退款扣回' }
  return null
})

// 老板无个人提成，或处于公用机店员锁态时（防展示原老板账号的个人提成），折叠为 1 行「黑曜石收工战绩卡」
const showCompactOwnerPerf = computed(() =>
  isPublicLocked.value || (isOwner.value && perfEnabled.value && perfReady.value && shiftCommYuan.value === 0 && monthCommYuan.value === 0 && todayOrderCount.value === 0),
)

const shiftCommNeg = computed(() => perfReady.value && shiftCommYuan.value < 0)
const monthCommNeg = computed(() => perfReady.value && monthCommYuan.value < 0)

function openCommissions() {
  if (isPublicLocked.value) return
  tapHaptic()
  state.subScreen = 'commissions'
}

function openShiftPoster() {
  tapHaptic()
  openOverlay('ShiftPosterModal', {
    defaultMode: state.role === 'boss' ? 'shop' : 'mine',
    mineOrders: todayOrderCount.value,
    mineMonthOrders: monthOrderCount.value,
  })
}

// ---------- 卡 2：收款与授权（仅店主个人手机可见，2 行紧凑合卡；H5 进度与续期全收抽屉，小程序严守 5A） ----------
const kycDetail = ref<KycApplyDetail | null>(null)
const kycState = ref<'idle' | 'loading' | 'ok' | 'err'>('idle')
let kycSeq = 0
let lastKycAt = 0

async function loadKycStatus(force = false) {
  if (!isOwner.value) {
    kycDetail.value = null
    kycState.value = 'idle'
    return
  }
  const now = Date.now()
  const ttl = kycDetail.value && Number(kycDetail.value.status) === 3 ? 60000 : 15000
  if (!force && kycState.value === 'ok' && now - lastKycAt < ttl) return
  const seq = ++kycSeq
  const gen = sessionGen()
  const shopAtCall = me.shopId
  const userAtCall = me.userId
  if (!kycDetail.value) kycState.value = 'loading'
  try {
    const res = await getKycApplyDetail()
    if (seq !== kycSeq || gen !== sessionGen() || !isOwner.value || me.shopId !== shopAtCall || me.userId !== userAtCall) return
    kycDetail.value = res || null
    kycState.value = 'ok'
    lastKycAt = Date.now()
  } catch (_) {
    if (seq !== kycSeq || gen !== sessionGen() || me.shopId !== shopAtCall || me.userId !== userAtCall) return
    if (!kycDetail.value) kycState.value = 'err'
  }
}

const kycMeta = computed(() => {
  if (kycState.value === 'loading' && !kycDetail.value) {
    return { tag: '查询中', sub: '正在同步门店收款通道状态…', red: false }
  }
  if (kycState.value === 'err' && !kycDetail.value) {
    return { tag: '点击查看', sub: '暂未同步到进件状态 · 点击进入查看', red: false }
  }
  const d = kycDetail.value
  const st = d ? Number(d.status) : 0
  if (st === 3) {
    const rawMch = d && d.subMchId ? String(d.subMchId).trim() : ''
    const tail = rawMch.length >= 4 ? rawMch.slice(-4) : ''
    return {
      tag: tail ? `特约直清 · 尾号 ${tail}` : '特约直清已开通',
      sub: '专属特约商户直清入账 · 资金不经平台',
      red: false,
    }
  }
  if (st === 2) {
    return { tag: '待法人签约', sub: '通道预审已通过，请完成法人微信扫码意愿确认', red: true }
  }
  if (st === 1) {
    return { tag: '通道审核中', sub: '资料已提交通道复核，审核通过自动生效', red: false }
  }
  if (st === 4) {
    return { tag: '进件待修改', sub: (d && d.rejectReason) || '进件资料需补充修正后重提', red: true }
  }
  return { tag: '去开通', sub: '开通门店专属特约商户直清收款通道', red: true }
})

// 服务授权精简摘要（仅在主卡展示 1 行到期日；点击展抽屉里的 ShopSubCard，透传 initialSub 零白屏）
const subBrief = ref<Api.SubStatus | null>(null)
let subSeq = 0
let lastSubAt = 0

async function loadSubBrief(force = false) {
  if (!isOwner.value) {
    subBrief.value = null
    return
  }
  const now = Date.now()
  if (!force && subBrief.value && now - lastSubAt < 30000) return
  const seq = ++subSeq
  const gen = sessionGen()
  const shopAtCall = me.shopId
  const userAtCall = me.userId
  try {
    const res = await Api.getSubStatus()
    if (seq !== subSeq || gen !== sessionGen() || !isOwner.value || me.shopId !== shopAtCall || me.userId !== userAtCall) return
    subBrief.value = res || null
    lastSubAt = Date.now()
  } catch (_) {}
}

function fmtShortDate(raw?: number | string | null): string {
  if (raw == null || raw === '') return '未设'
  if (typeof raw === 'number' || /^\d{10,13}$/.test(String(raw))) {
    const n = Number(raw)
    const d = new Date(n < 1e12 ? n * 1000 : n)
    if (!Number.isNaN(d.getTime())) {
      const p = (v: number) => (v < 10 ? '0' + v : String(v))
      return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
    }
  }
  return String(raw).replace('T', ' ').slice(0, 10)
}

const subStatusLabel = computed(() => {
  const s = subBrief.value
  if (!s) return ''
  if (s.status === 0) return '已停用'
  let label = '服务有效'
  // #ifdef MP-WEIXIN
  label = s.baseExpired ? '服务已到期' : '服务有效'
  // #endif
  // #ifndef MP-WEIXIN
  if (s.inTrial) label = '试用中'
  else if (s.baseExpired) label = '已到期'
  else if (s.aiActive) label = '服务有效'
  else label = '增值到期'
  // #endif
  return label
})

const subStatusAlert = computed(() => {
  const s = subBrief.value
  if (!s) return false
  let alert = s.status === 0 || !!s.baseExpired
  // #ifndef MP-WEIXIN
  alert = s.status === 0 || !!s.baseExpired || !s.aiActive
  // #endif
  return alert
})

const subSummaryLine = computed(() => {
  const s = subBrief.value
  if (!s) return ''
  const baseD = fmtShortDate(s.baseExpireAt)
  const aiD = fmtShortDate(s.inTrial ? s.trialEndAt : s.aiExpireAt)
  return `基础至 ${baseD} · AI 至 ${aiD}`
})

// ---------- 弹层开关 ----------
const subDrawerOpen = ref(false)
const permsOpen = ref(false)
const defaultTabOpen = ref(false)
const longPressOpen = ref(false)
const tableOrderModeOpen = ref(false)
const diagOpen = ref(false)
const logoutOpen = ref(false)
const logoutMode = ref<'logout' | 'switch'>('logout')
const updateReadyBanner = ref(false)

// 1A 公用机锁提权二次验密（含 unlockSeq + sessionGen 防竞态）
const unlockOpen = ref(false)
const unlockPwd = ref('')
const unlockBusy = ref(false)
const unlockErr = ref('')
let unlockSeq = 0

function closeUnlockModal() {
  unlockSeq++
  unlockOpen.value = false
  unlockPwd.value = ''
  unlockErr.value = ''
  unlockBusy.value = false
}

function onToggleOwnDevice() {
  tapHaptic()
  // 降权锁回公用店员态：零密码 1 秒盲按 + 立即清空老板敏感内存缓存
  if (me.ownDevice) {
    me.ownDevice = false
    perfMine.value = null
    purgeBossSensitiveCache()
    showToast('已锁回公用店员视图')
    if (live.on) refreshMore().catch(() => {})
    return
  }
  // 提权切回本人管理视图：必须验密码
  closeUnlockModal()
  unlockOpen.value = true
}

async function confirmUnlockOwn() {
  if (unlockBusy.value) return
  const pwd = unlockPwd.value
  if (!pwd) {
    unlockErr.value = '请输入当前账号的登录密码'
    return
  }
  const seq = ++unlockSeq
  const gen = sessionGen()
  const shopAtCall = me.shopId
  const userAtCall = me.userId
  unlockBusy.value = true
  unlockErr.value = ''
  try {
    const ok = await Api.verifyOwnPassword(pwd)
    if (seq !== unlockSeq || !unlockOpen.value || gen !== sessionGen() || me.shopId !== shopAtCall || me.userId !== userAtCall) return
    if (ok !== true) {
      unlockErr.value = '验证未通过，请重试'
      return
    }
    me.ownDevice = true
    state.role = view.sales ? 'boss' : 'staff'
    closeUnlockModal()
    showToast('验证通过，已切为本人管理视图')
    // watcher 会自动触发 refreshMineAll(true)，这里只需补刷新本班基础数据
    if (live.on) refreshMore().catch(() => {})
  } catch (e: any) {
    if (seq !== unlockSeq || !unlockOpen.value || gen !== sessionGen()) return
    const code = e && e.code
    if (code === 404) {
      unlockErr.value = '体验服后端尚未升级验密接口，请联系管理员更新后再解锁'
    } else {
      unlockErr.value = (e && e.msg) || '密码不对或暂被锁定，请重试'
    }
  } finally {
    if (seq === unlockSeq) unlockBusy.value = false
  }
}

// 3A 老板金额一键隐身
function onToggleEye() {
  const masked = toggleMoneyMask()
  showToast(masked ? '宏观金额已隐身 · 结账与收款不受影响' : '已恢复显示金额')
}

// 本机默认打开屏偏好
const canPickDashboard = computed(() => state.role === 'boss')
const defaultTabLabel = computed(() => {
  const p = devicePrefs.defaultTab
  if (p === 'tables') return '桌台'
  if (p === 'workbench') return '工作台'
  if (p === 'dashboard' && canPickDashboard.value) return '看板'
  return '自动（按岗位）'
})

const defaultTabOptions = computed<Array<{ id: DefaultTabPref; label: string; desc: string; on: boolean }>>(() => {
  const list: Array<{ id: DefaultTabPref; label: string; desc: string }> = [
    { id: 'auto', label: '自动（按岗位）', desc: '店主进看板，店员进桌台' },
    { id: 'tables', label: '桌台', desc: '亲自盯台开单，一进来就看桌位' },
    { id: 'workbench', label: '工作台', desc: '高频查审批、订单、存酒与交班' },
  ]
  if (canPickDashboard.value) {
    list.splice(1, 0, { id: 'dashboard', label: '老板看板', desc: '一进来直接看今晚实收与走势' })
  }
  return list.map((x) => ({ ...x, on: devicePrefs.defaultTab === x.id }))
})

function pickDefaultTab(id: DefaultTabPref) {
  tapHaptic()
  setDefaultTabPref(id)
  defaultTabOpen.value = false
  showToast(`下次打开默认进入「${defaultTabLabel.value}」`)
}

function onToggleKeepScreen() {
  const next = !devicePrefs.keepScreenOn
  setKeepScreenOnPref(next)
  tapHaptic()
  showToast(next ? '已开启常亮防熄屏（仅本机）' : '已关闭常亮防熄屏')
}

function onToggleHaptic() {
  const next = !devicePrefs.haptic
  setHapticPref(next)
  showToast(next ? '已开启盲按轻震动' : '已关闭盲按轻震动')
}

function onToggleSound() {
  const next = !devicePrefs.newOrderSound
  setNewOrderSoundPref(next)
  showToast(next ? '已开启前台新单轻提醒音（遵循静音键）' : '已关闭前台新单提醒音')
}

// 1.0.11 新增#1：长按已开台桌台快捷直达（点单 / 赠送 / 结账），仅本机生效
const isOrderOnlyMode = computed(() => devicePrefs.tableOrderMode === 'order_only')
const tableOrderModeLabel = computed(() => (isOrderOnlyMode.value ? '仅点单' : '仅桌台点单'))
const tableOrderModeOptions = computed<Array<{ id: TableOrderModePref; label: string; desc: string; on: boolean }>>(() => [
  { id: 'table_only', label: '仅桌台点单', desc: '底部显示「桌台」，按桌开台点单、支持先落单或直接结账', on: devicePrefs.tableOrderMode !== 'order_only' },
  { id: 'order_only', label: '仅点单', desc: '底部「桌台」变为「点单」，选完直进结账', on: devicePrefs.tableOrderMode === 'order_only' },
])
function pickTableOrderMode(mode: TableOrderModePref) {
  const prev = devicePrefs.tableOrderMode
  setTableOrderModePref(mode)
  if (prev !== mode) {
    state.orderDraft = []
    if (mode === 'order_only') state.orderingMode = 'order'
  }
  tableOrderModeOpen.value = false
  showToast(mode === 'order_only' ? '已切为「仅点单」（仅当前手机生效）' : '已切为「仅桌台点单」')
}

const longPressTargetLabel = computed(() => {
  if (!devicePrefs.longPressTableEnabled) return '已关闭'
  const a = devicePrefs.longPressTableAction
  if (a === 'gift') return '已开 · 赠送界面'
  if (a === 'checkout') return '已开 · 结账界面'
  return '已开 · 点单界面'
})
const longPressOptions = computed<Array<{ id: LongPressTableAction; label: string; desc: string; on: boolean }>>(() => [
  { id: 'order', label: '点单界面', desc: '长按已开台桌台直接进入点单加酒', on: devicePrefs.longPressTableAction === 'order' },
  { id: 'gift', label: '赠送界面', desc: '长按已开台桌台直接进入赠送点单', on: devicePrefs.longPressTableAction === 'gift' },
  { id: 'checkout', label: '结账界面', desc: '长按已开台桌台直接进入结账收款', on: devicePrefs.longPressTableAction === 'checkout' },
])
function onToggleLongPressEnabled() {
  tapHaptic()
  const next = !devicePrefs.longPressTableEnabled
  setLongPressTablePref(next)
  showToast(next ? '已开启长按桌台直达' : '已关闭长按桌台直达')
}
function pickLongPressAction(act: LongPressTableAction) {
  tapHaptic()
  setLongPressTablePref(true, act)
  longPressOpen.value = false
  showToast(`长按已开台桌台将直达「${act === 'gift' ? '赠送' : act === 'checkout' ? '结账' : '点单'}界面」`)
}

function onToggleColdLock() {
  tapHaptic()
  const next = !devicePrefs.autoLockOnColdStart
  // P1-#4 防护：处于公用店员锁态时禁止免密关闭冷启自动回锁；开启保护随时允许
  if (!next && isPublicLocked.value) {
    showToast('请先验密解锁本人管理视图后再关闭此保护', true)
    closeUnlockModal()
    unlockOpen.value = true
    return
  }
  setAutoLockOnColdStartPref(next)
  showToast(next ? '已开启冷启自动回公用态' : '已关闭冷启自动回公用态')
}

// 个人岗位权限只读清单（1A 严格按 isOwner 口径，且拆清「看营业数」与「看成本账本」）
const permSummary = computed(() => {
  if (!live.on) return '演示模式'
  if (isOwner.value) return '全店最高权限'
  if (isPublicLocked.value) return '公用店员视图'
  const p = me.perms
  const tags: string[] = []
  if (p.canAdmin) tags.push('后台管理')
  if (p.canRefund) tags.push('退款')
  if (p.canVoid) tags.push('退品')
  if (p.canCash) tags.push('经手现金')
  if (!tags.length) return '基础点单'
  return tags.slice(0, 3).join(' · ')
})

const permRows = computed(() => {
  if (isOwner.value) {
    return [
      { label: '所属岗位', val: '店主', on: true },
      { label: '退品审批 / 退菜', val: '已开通', on: true },
      { label: '原路退款与免低消', val: '已开通', on: true },
      { label: '整单手动打折', val: '不限折扣', on: true },
      { label: '当班赠酒额度', val: '不限额度', on: true },
      { label: '经手现金与签单', val: '已开通', on: true },
      { label: '交班对账与验收', val: '已开通', on: true },
      { label: '查看营业数据', val: '已开通', on: true },
      { label: '查看成本与经营账本', val: '已开通', on: true },
      { label: '门店后台配置权限', val: '已开通', on: true },
    ]
  }
  const p = me.perms
  const giftText = !p.canGift
    ? '不可赠酒'
    : p.giftCap == null
      ? '不限额度'
      : `每班限 ${fmt(p.giftCap / 100)}`
  const rawDf = p.discountFloor == null ? 100 : Number(p.discountFloor)
  const discText = !Number.isFinite(rawDf) || rawDf >= 100
    ? '不可手动打折'
    : rawDf <= 10
      ? '不限折扣'
      : `最低 ${(rawDf / 10).toFixed(1).replace(/\.0$/, '')} 折`
  return [
    { label: '所属岗位', val: roleBadge.value, on: true },
    { label: '退品审批 / 退菜', val: p.canVoid ? '已开通' : '需提交审批', on: !!p.canVoid },
    { label: '原路退款与免低消', val: p.canRefund ? '已开通' : '未开通', on: !!p.canRefund },
    { label: '整单手动打折', val: discText, on: Number.isFinite(rawDf) && rawDf < 100 },
    { label: '当班赠酒额度', val: giftText, on: !!p.canGift },
    { label: '经手现金与签单', val: p.canCash ? '已开通' : '未开通', on: !!p.canCash },
    { label: '交班对账操作', val: p.canShift ? '已开通' : '未开通', on: !!p.canShift },
    { label: '查看营业数据', val: !isPublicLocked.value && p.canSeeSales ? '已开通' : '未开通', on: !isPublicLocked.value && !!p.canSeeSales },
    { label: '查看成本与经营账本', val: !isPublicLocked.value && p.canSeeBooks ? '已开通' : '未开通', on: !isPublicLocked.value && !!p.canSeeBooks },
    { label: '门店后台配置权限', val: !isPublicLocked.value && p.canAdmin ? '已开通' : '未开通', on: !isPublicLocked.value && !!p.canAdmin },
  ]
})

// ---------- 驻场自检与急救包（白名单清缓存保草稿与支付单号 + 脱敏诊断包） ----------
const pingLatency = ref<number | null>(null)
const pingOk = ref<boolean>(true)
const pinging = ref(false)
const cacheBusy = ref(false)

const netStatusText = computed(() => {
  if (!live.on) return '演示态'
  if (pinging.value) return '检测中…'
  if (!pingOk.value) return '网络异常'
  if (pingLatency.value != null) return `正常 · ${pingLatency.value}ms`
  return '状态与急救'
})

async function runPingCheck(silent = false) {
  if (!live.on || pinging.value) return
  pinging.value = true
  const t0 = Date.now()
  try {
    await Api.loadMe()
    pingLatency.value = Math.max(1, Date.now() - t0)
    pingOk.value = true
    if (!silent) showToast(`连接正常 · 延迟 ${pingLatency.value}ms`)
  } catch (_) {
    pingOk.value = false
    if (!silent) showToast('暂未连上服务器，请检查门店 Wi-Fi / 5G', true)
  } finally {
    pinging.value = false
  }
}

function checkAppUpdate() {
  tapHaptic()
  // #ifdef MP-WEIXIN
  try {
    const um = uni.getUpdateManager()
    if (!updateListenerBound) {
      updateListenerBound = true
      um.onCheckForUpdate((res: any) => {
        if (res && res.hasUpdate) {
          showToast('发现新版本，正在后台静默下载…')
        } else {
          showToast(`当前已是最新版本（${appVersion.value}）`)
        }
      })
      um.onUpdateReady(() => {
        updateReadyBanner.value = true
        showToast('新版本已下载就绪，可随时点击立即重启')
      })
      um.onUpdateFailed(() => {
        showToast('新版本下载失败，请稍后重试', true)
      })
    } else if (updateReadyBanner.value) {
      showToast('新版本已就绪，请点上方「立即重启」')
    } else {
      showToast(`已触发版本检查（当前 ${appVersion.value}）`)
    }
  } catch (_) {
    showToast(`当前版本 ${appVersion.value}`)
  }
  // #endif
  // #ifndef MP-WEIXIN
  showToast(`当前网页版本 ${appVersion.value}，下拉刷新即可同步最新`)
  // #endif
}

function applyReadyUpdate() {
  // #ifdef MP-WEIXIN
  try {
    uni.getUpdateManager().applyUpdate()
  } catch (_) {}
  // #endif
}

async function onClearSafeCache() {
  if (cacheBusy.value) return
  tapHaptic()
  cacheBusy.value = true
  try {
    const removed = clearSafeCache()
    if (live.on) {
      await Promise.all([
        refreshTables().catch(() => {}),
        refreshMenu().catch(() => {}),
        refreshMore().catch(() => {}),
      ])
    }
    showToast(`已清理 ${removed} 项缓存并刷新数据（登录与草稿已保留）`)
  } finally {
    cacheBusy.value = false
  }
}

function copyDiagBundle() {
  tapHaptic()
  const text = buildDiagnosticBundle(pingLatency.value, pingOk.value)
  uni.setClipboardData({
    data: text,
    success: () => showToast('已复制故障信息（不含密码与金额）'),
  })
}

// #ifndef MP-WEIXIN
function copySupportWechat() {
  tapHaptic()
  uni.setClipboardData({
    data: '1Kb-POS-Advisor',
    success: () => showToast('已复制 1Kb 客服微信号'),
  })
}
// #endif

function openOnboarding() {
  if (!live.on) return
  tapHaptic()
  uni.navigateTo({ url: '/sub-extra/onboarding/index' })
}

function openAgentCenter() {
  if (!isOwner.value) return
  tapHaptic()
  uni.navigateTo({ url: '/sub-extra/agent/index' })
}

function goPassword() {
  if (!live.on) return
  tapHaptic()
  uni.navigateTo({ url: '/pages/password/index' })
}

function askSwitchAccount() {
  tapHaptic()
  logoutMode.value = 'switch'
  logoutOpen.value = true
}

function askLogout() {
  tapHaptic()
  logoutMode.value = 'logout'
  logoutOpen.value = true
}

const shiftStillOpen = computed(() => live.on && state.shift && !state.shift.closed)

function confirmLogout() {
  logoutOpen.value = false
  closeUnlockModal()
  leaveLive()
  clearSession()
  uni.reLaunch({ url: '/pages/login/index' })
}

function refreshMineAll(force = false) {
  loadPerfMine(force)
  if (isOwner.value) {
    loadKycStatus(force)
    loadSubBrief(force)
  }
}

function onMinePageShow() {
  refreshMineAll(true)
}

watch([isOwner, () => me.shopId, () => me.userId], () => {
  kycSeq++
  subSeq++
  perfSeq++
  kycDetail.value = null
  kycState.value = 'idle'
  subBrief.value = null
  perfMine.value = null
  lastKycAt = 0
  lastSubAt = 0
  lastPerfAt = 0
  subDrawerOpen.value = false
  permsOpen.value = false
  defaultTabOpen.value = false
  diagOpen.value = false
  closeUnlockModal()
  logoutOpen.value = false
  refreshMineAll(true)
})

onMounted(() => {
  refreshMineAll(false)
  runPingCheck(true)
  uni.$on('bar-mine-show', onMinePageShow)
})

onUnmounted(() => {
  kycSeq++
  subSeq++
  perfSeq++
  closeUnlockModal()
  uni.$off('bar-mine-show', onMinePageShow)
})
</script>

<template>
  <view class="mine-page fade-in" data-qa="mine-view">
    <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
      <view class="mine-body">
        <!-- 轻顶栏：最上方紧凑醒目企业号条 + 身份名片（均严格避让右上微信胶囊） -->
        <view class="mine-header" data-qa="mine-header">
          <view v-if="shopCode" class="mine-code-wrap" style="padding-right:var(--cap-right, 112px)">
            <view
              class="mine-code-pill"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="mine-shop-code"
              @click="copyShopCode()"
            >
              <text class="mine-code-lbl">企业号</text>
              <text class="font-mono-num mine-code-val">{{ shopCode }}</text>
              <text class="mine-code-sep">|</text>
              <text class="mine-code-copy">复制</text>
            </view>
          </view>
          <view class="mine-header-top" style="padding-right:var(--cap-right, 112px)">
            <view class="mine-avatar">
              <text class="mine-avatar-txt">{{ avatarChar }}</text>
            </view>
            <view class="mine-id-col">
              <view class="mine-name-row">
                <text class="mine-name">{{ displayName }}</text>
                <text class="mine-role-pill">{{ roleBadge }}</text>
                <text v-if="live.on && me.readOnly" class="mine-ro-pill">只读</text>
              </view>
              <view class="mine-shop-sub">{{ state.shopName }} · {{ shiftName }}</view>
            </view>
          </view>
          <view v-if="canUseMoneyMask || live.on" class="mine-header-bar">
            <text class="mine-header-bar-hint">{{ isMoneyMasked ? '宏观金额隐身中（结账不受影响）' : '本机个人中心' }}</text>
            <view class="mine-head-acts">
              <view
                v-if="canUseMoneyMask"
                class="mine-eye-pill"
                :class="isMoneyMasked ? 'mine-eye-on' : ''"
                hover-class="k63-press"
                :hover-stay-time="70"
                data-qa="mine-eye-btn"
                @click="onToggleEye()"
              >
                <text class="font-mono-num mine-eye-txt">{{ isMoneyMasked ? '已隐身 ••••' : '隐身金额' }}</text>
              </view>
              <view
                v-if="live.on"
                class="mine-switch-pill"
                hover-class="k63-press"
                :hover-stay-time="70"
                data-qa="mine-switch-btn"
                @click="askSwitchAccount()"
              >
                <text class="mine-switch-txt">切换账号</text>
              </view>
            </view>
          </view>
        </view>

        <!-- 卡 1 · 个人战绩（+ 20% 疯狂 #1 黑曜石收工战绩卡入口；店主无个人提成或公用锁态时折叠为 1 行保持 1.3 屏内） -->
        <view v-if="showCompactOwnerPerf" class="mine-card" data-qa="mine-perf-compact">
          <view class="mine-row" hover-class="k63-press" :hover-stay-time="70" data-qa="mine-poster-trigger" @click="openShiftPoster()">
            <view class="mine-row-stack">
              <text class="mine-row-lbl">今日收工战报</text>
              <text class="mine-row-hint">生成隐藏金额战报发朋友圈 · 金额默认隐藏</text>
            </view>
            <text class="mine-poster-pill">生成 ›</text>
          </view>
        </view>

        <view v-else class="mine-perf-card" data-qa="mine-perf-card">
          <view class="mine-perf-head">
            <text class="mine-perf-title">{{ perfEnabled ? '个人战绩' : '本班经手' }}</text>
            <view
              class="mine-poster-chip"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="mine-poster-trigger"
              @click="openShiftPoster()"
            >
              <text class="mine-poster-chip-txt">收工战报 ›</text>
            </view>
          </view>

          <!-- 开提成模块：3 格紧凑条（本班净提成 / 本月累计 / 今日经手单数；2A 如实显负数，拉数中统一显示 —） -->
          <template v-if="perfEnabled">
            <view class="mine-perf-grid3" hover-class="k63-press" :hover-stay-time="70" data-qa="mine-comm-hero" @click="openCommissions()">
              <view class="mine-perf-cell">
                <text class="mine-perf-k">本班提成</text>
                <text class="font-mono-num mine-perf-v" :class="shiftCommNeg ? 'mine-txt-red' : ''">{{ shiftCommText }}</text>
              </view>
              <view class="mine-perf-cell mine-perf-vsep">
                <text class="mine-perf-k">本月累计</text>
                <text class="font-mono-num mine-perf-v" :class="monthCommNeg ? 'mine-txt-red' : ''">{{ monthCommText }}</text>
              </view>
              <view class="mine-perf-cell mine-perf-vsep">
                <text class="mine-perf-k">今日经手</text>
                <text class="font-mono-num mine-perf-v">{{ todayOrderText }}</text>
              </view>
            </view>
            <view class="mine-perf-foot" hover-class="k63-press" :hover-stay-time="70" @click="openCommissions()">
              <text v-if="clawbackInfo" class="mine-perf-claw">{{ clawbackInfo.label }} {{ fmtMacro(clawbackInfo.amt) }} · 查看逐杯明细 ›</text>
              <text v-else class="mine-perf-note">以实收且未退单为准 · 点此查逐杯明细 ›</text>
            </view>
          </template>

          <!-- 未开提成模块：绝不留白，展示经手单数，绝不透出 rateBp/commission -->
          <template v-else>
            <view class="mine-perf-grid2">
              <view class="mine-perf-cell">
                <text class="mine-perf-k">今日经手单数</text>
                <text class="font-mono-num mine-perf-v">{{ todayOrderText }}</text>
              </view>
              <view class="mine-perf-cell mine-perf-vsep">
                <text class="mine-perf-k">本月累计经手</text>
                <text class="font-mono-num mine-perf-v">{{ monthOrderText }}</text>
              </view>
            </view>
          </template>
        </view>

        <!-- 卡 2 · 收款与授权（仅店主个人手机可见，公用机彻底隐藏；2 行紧凑合卡，详情/续期收抽屉，5A 绝对干净） -->
        <view v-if="isOwner" class="mine-sec-wrap" data-qa="mine-biz-card">
          <view class="mine-sec-lbl">收款与授权</view>
          <view class="mine-card">
            <view
              class="mine-row"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="mine-onboarding"
              @click="openOnboarding()"
            >
              <view class="mine-row-stack">
                <text class="mine-row-lbl">收款通道</text>
                <text class="mine-row-hint">{{ kycMeta.sub }}</text>
              </view>
              <view class="mine-row-r">
                <view v-if="kycMeta.red" class="mine-dot-red"></view>
                <text class="font-mono-num mine-row-val" :class="kycMeta.red ? 'mine-txt-red' : 'mine-txt-plat'">{{ kycMeta.tag }} ›</text>
              </view>
            </view>

            <view
              v-if="subBrief && subBrief.initialized"
              class="mine-row mine-row-sep"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="mine-sub-entry"
              @click="subDrawerOpen = true"
            >
              <view class="mine-row-stack">
                <text class="mine-row-lbl">门店服务授权</text>
                <text class="font-mono-num mine-row-hint">{{ subSummaryLine }}</text>
              </view>
              <text class="mine-row-val" :class="subStatusAlert ? 'mine-txt-red' : 'mine-txt-plat'">{{ subStatusLabel }} ›</text>
            </view>
          </view>
        </view>

        <!-- 卡 3 · 「这台手机」暗场手感组（纯本机生效，0 跨机干扰） -->
        <view class="mine-sec-wrap" data-qa="mine-device-card">
          <view class="mine-sec-lbl">这台手机</view>
          <view class="mine-card">
            <!-- 1A 公用机锁：降权 1 秒盲按，提权必验登录密码 -->
            <view
              v-if="live.on && view.ownSwitch"
              class="mine-row"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="mine-own-device"
              @click="onToggleOwnDevice()"
            >
              <view class="mine-row-stack">
                <text class="mine-row-lbl">这台是我自己的</text>
                <text class="mine-row-hint">{{ me.ownDevice ? '本人管理视图 · 关闭即锁回公用店员态' : '公用店员视图 · 开启需验证登录密码' }}</text>
              </view>
              <view class="k63-wb-tog" :class="me.ownDevice ? 'k63-wb-tog-on' : ''">
                <view :class="me.ownDevice ? 'k63-wb-tog-knob-on' : 'k63-wb-tog-knob'"></view>
              </view>
            </view>

            <view
              v-if="live.on && view.ownSwitch"
              class="mine-row mine-row-sep"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="mine-cold-lock"
              @click="onToggleColdLock()"
            >
              <view class="mine-row-stack">
                <text class="mine-row-lbl">重开自动回公用态</text>
                <text class="mine-row-hint">冷启动自动锁回店员视图，关闭需解锁验证</text>
              </view>
              <view class="k63-wb-tog" :class="devicePrefs.autoLockOnColdStart ? 'k63-wb-tog-on' : ''">
                <view :class="devicePrefs.autoLockOnColdStart ? 'k63-wb-tog-knob-on' : 'k63-wb-tog-knob'"></view>
              </view>
            </view>

            <view
              class="mine-row"
              :class="live.on && view.ownSwitch ? 'mine-row-sep' : ''"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="mine-default-tab"
              @click="defaultTabOpen = true"
            >
              <text class="mine-row-lbl">默认打开屏</text>
              <text class="mine-row-val mine-txt-plat">{{ defaultTabLabel }} ›</text>
            </view>

            <view
              class="mine-row mine-row-sep"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="mine-keep-screen"
              @click="onToggleKeepScreen()"
            >
              <view class="mine-row-stack">
                <text class="mine-row-lbl">吧台常亮防熄屏</text>
                <text class="mine-row-hint">盯台收银免反复解锁，个人手机建议关</text>
              </view>
              <view class="k63-wb-tog" :class="devicePrefs.keepScreenOn ? 'k63-wb-tog-on' : ''">
                <view :class="devicePrefs.keepScreenOn ? 'k63-wb-tog-knob-on' : 'k63-wb-tog-knob'"></view>
              </view>
            </view>

            <view
              class="mine-row mine-row-sep"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="mine-haptic"
              @click="onToggleHaptic()"
            >
              <view class="mine-row-stack">
                <text class="mine-row-lbl">暗场盲按轻震动</text>
                <text class="mine-row-hint">吧台音乐大时靠轻震确认点按成功</text>
              </view>
              <view class="k63-wb-tog" :class="devicePrefs.haptic ? 'k63-wb-tog-on' : ''">
                <view :class="devicePrefs.haptic ? 'k63-wb-tog-knob-on' : 'k63-wb-tog-knob'"></view>
              </view>
            </view>

            <view
              class="mine-row mine-row-sep"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="mine-sound"
              @click="onToggleSound()"
            >
              <view class="mine-row-stack">
                <text class="mine-row-lbl">前台新单轻提醒音</text>
                <text class="mine-row-hint">仅前台有效 · 跟随手机静音键，安静场不社死</text>
              </view>
              <view class="k63-wb-tog" :class="devicePrefs.newOrderSound ? 'k63-wb-tog-on' : ''">
                <view :class="devicePrefs.newOrderSound ? 'k63-wb-tog-knob-on' : 'k63-wb-tog-knob'"></view>
              </view>
            </view>

            <view
              class="mine-row mine-row-sep"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="mine-table-order-mode"
              @click="tableOrderModeOpen = true"
            >
              <view class="mine-row-stack">
                <text class="mine-row-lbl">桌台点单</text>
                <text class="mine-row-hint">仅当前手机生效 · 仅桌台点单 / 仅点单直结</text>
              </view>
              <text class="mine-row-val" :class="isOrderOnlyMode ? 'mine-txt-plat' : ''">{{ tableOrderModeLabel }} ›</text>
            </view>

            <view
              class="mine-row mine-row-sep"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="mine-longpress-table"
              @click="longPressOpen = true"
            >
              <view class="mine-row-stack">
                <text class="mine-row-lbl">长按桌台快捷直达</text>
                <text class="mine-row-hint">按住已开台桌台直接进点单 / 赠送 / 结账</text>
              </view>
              <text class="mine-row-val" :class="devicePrefs.longPressTableEnabled ? 'mine-txt-plat' : ''">{{ longPressTargetLabel }} ›</text>
            </view>
          </view>
        </view>

        <!-- 卡 4 · 服务与账户 -->
        <view class="mine-sec-wrap" data-qa="mine-account-card">
          <view class="mine-sec-lbl">服务与账户</view>
          <view class="mine-card">
            <view
              v-if="live.on"
              class="mine-row"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="mine-perms"
              @click="permsOpen = true"
            >
              <text class="mine-row-lbl">我的岗位权限</text>
              <text class="mine-row-val">{{ permSummary }} ›</text>
            </view>

            <!-- 4A：仅店主个人手机可见，中性合规文案「同行引荐」，公用机与店员彻底隐藏 -->
            <view
              v-if="isOwner"
              class="mine-row mine-row-sep"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="mine-agent"
              @click="openAgentCenter()"
            >
              <view class="mine-row-stack">
                <text class="mine-row-lbl">同行引荐</text>
                <text class="mine-row-hint">查看合作门店与渠道服务看板</text>
              </view>
              <text class="mine-row-val mine-txt-plat">渠道看板 ›</text>
            </view>

            <view
              v-if="live.on"
              class="mine-row mine-row-sep"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="mine-password"
              @click="goPassword()"
            >
              <text class="mine-row-lbl">修改登录密码</text>
              <text class="mine-row-val">›</text>
            </view>

            <view
              class="mine-row"
              :class="live.on ? 'mine-row-sep' : ''"
              hover-class="k63-press"
              :hover-stay-time="70"
              data-qa="mine-diag"
              @click="diagOpen = true"
            >
              <text class="mine-row-lbl">帮助与运行诊断</text>
              <text class="font-mono-num mine-row-val" :class="!pingOk ? 'mine-txt-red' : ''">{{ netStatusText }} ›</text>
            </view>
          </view>
        </view>

        <!-- 底部退出登录 + 动态版本尾注 -->
        <view v-if="live.on" class="mine-logout-wrap">
          <view
            class="mine-logout-btn"
            hover-class="k63-press"
            :hover-stay-time="70"
            data-qa="mine-logout-btn"
            @click="askLogout()"
          >
            <text class="mine-logout-txt">退出登录</text>
          </view>
        </view>

        <view class="mine-foot">
          <text class="font-mono-num mine-foot-txt">1Kb 酒吧收银系统 · {{ appVersion }}</text>
        </view>
      </view>
    </scroll-view>

    <!-- 抽屉 1：门店服务授权详情（包裹 ShopSubCard，透传 initialSub 零白屏，小程序严格 5A 纯中性，H5 含进度条与扫码续期） -->
    <view v-if="subDrawerOpen && isOwner" class="k63-staff-mask" data-qa="mine-sub-drawer">
      <view class="absolute inset-0 bg-black/80" @click="subDrawerOpen = false"></view>
      <view class="relative z-10 w-full sheet-up k63-staff-sheet k64-safe-b">
        <view class="flex items-center justify-between">
          <view class="text-sm font-semibold text-[#F4F6FA]">门店服务授权</view>
          <view class="w-7 h-7 rounded-full btn-dark text-xs flex items-center justify-center" @click="subDrawerOpen = false">✕</view>
        </view>
        <ShopSubCard :in-drawer="true" :initial-sub="subBrief" />
      </view>
    </view>

    <!-- 抽屉 2：1A 公用机切回本人管理视图二次验密 -->
    <view v-if="unlockOpen" class="k63-staff-mask" data-qa="mine-unlock-modal">
      <view class="absolute inset-0 bg-black/80" @click="closeUnlockModal()"></view>
      <view class="relative z-10 w-full sheet-up k63-staff-sheet k64-safe-b">
        <view class="flex items-center justify-between">
          <view class="text-sm font-semibold text-[#F4F6FA]">验证登录密码</view>
          <view class="w-7 h-7 rounded-full btn-dark text-xs flex items-center justify-center" @click="closeUnlockModal()">✕</view>
        </view>
        <view class="text-[11px] text-[#8E93A4] leading-relaxed">
          从公用店员视图切回本人管理视图，需输入当前账号密码。连错 5 次锁定 15 分钟（不影响您本人在其他手机正常登录）。
        </view>
        <input
          v-model="unlockPwd"
          class="mine-pwd-input"
          type="text"
          password
          placeholder="请输入登录密码"
          confirm-type="done"
          data-qa="mine-unlock-input"
          @confirm="confirmUnlockOwn()"
        />
        <view v-if="unlockErr" class="text-[11px] text-[#E06478]">{{ unlockErr }}</view>
        <view class="flex items-center gap-2 pt-1">
          <view class="flex-1 py-2.5 rounded-full btn-dark text-center text-xs text-[#CFD6E6]" @click="closeUnlockModal()">取消</view>
          <view
            class="flex-1 py-2.5 rounded-full text-center text-xs font-medium text-white"
            style="background:linear-gradient(135deg,#C4253D,#8C1327);"
            data-qa="mine-unlock-confirm"
            @click="confirmUnlockOwn()"
          >{{ unlockBusy ? '验证中…' : '确认解锁' }}</view>
        </view>
      </view>
    </view>

    <!-- 抽屉 3：默认打开屏选择 -->
    <view v-if="defaultTabOpen" class="k63-staff-mask" data-qa="mine-default-tab-modal">
      <view class="absolute inset-0 bg-black/80" @click="defaultTabOpen = false"></view>
      <view class="relative z-10 w-full sheet-up k63-staff-sheet k64-safe-b">
        <view class="flex items-center justify-between">
          <view class="text-sm font-semibold text-[#F4F6FA]">设置默认打开屏</view>
          <view class="w-7 h-7 rounded-full btn-dark text-xs flex items-center justify-center" @click="defaultTabOpen = false">✕</view>
        </view>
        <view class="mine-perm-list">
          <view
            v-for="(opt, idx) in defaultTabOptions"
            :key="opt.id"
            class="mine-row"
            :class="idx > 0 ? 'mine-row-sep' : ''"
            hover-class="k63-press"
            :hover-stay-time="70"
            @click="pickDefaultTab(opt.id)"
          >
            <view class="mine-row-stack">
              <text class="mine-row-lbl">{{ opt.label }}</text>
              <text class="mine-row-hint">{{ opt.desc }}</text>
            </view>
            <text class="mine-row-val" :class="opt.on ? 'mine-txt-plat' : ''">{{ opt.on ? '当前' : '' }}</text>
          </view>
        </view>
      </view>
    </view>

    <!-- 抽屉 3A：1.0.14 新增#1 桌台点单模式（仅当前手机生效） -->
    <view v-if="tableOrderModeOpen" class="k63-staff-mask" data-qa="mine-table-order-mode-modal">
      <view class="absolute inset-0 bg-black/80" @click="tableOrderModeOpen = false"></view>
      <view class="relative z-10 w-full sheet-up k63-staff-sheet k64-safe-b">
        <view class="flex items-center justify-between">
          <view class="text-sm font-semibold text-[#F4F6FA]">桌台点单参数设置</view>
          <view class="w-7 h-7 rounded-full btn-dark text-xs flex items-center justify-center" @click="tableOrderModeOpen = false">✕</view>
        </view>
        <view class="mine-perm-list">
          <view
            v-for="(opt, oi) in tableOrderModeOptions"
            :key="opt.id"
            class="mine-row"
            :class="oi > 0 ? 'mine-row-sep' : ''"
            hover-class="k63-press"
            :hover-stay-time="70"
            :data-qa="'mine-order-mode-opt-' + opt.id"
            @click="pickTableOrderMode(opt.id)"
          >
            <view class="mine-row-stack">
              <text class="mine-row-lbl">{{ opt.label }}</text>
              <text class="mine-row-hint">{{ opt.desc }}</text>
            </view>
            <text class="mine-row-val" :class="opt.on ? 'mine-txt-plat' : ''">{{ opt.on ? '当前' : '' }}</text>
          </view>
        </view>
        <view class="text-[10px] text-[#6A6E80]">仅当前手机生效，不影响店内其他设备。切为「仅点单」后，已下单未付款记录可在「今日订单 → 待收款」继续收款。</view>
      </view>
    </view>

    <!-- 抽屉 3B：1.0.11 新增#1 长按桌台快捷直达设置 -->
    <view v-if="longPressOpen" class="k63-staff-mask" data-qa="mine-longpress-modal">
      <view class="absolute inset-0 bg-black/80" @click="longPressOpen = false"></view>
      <view class="relative z-10 w-full sheet-up k63-staff-sheet k64-safe-b">
        <view class="flex items-center justify-between">
          <view class="text-sm font-semibold text-[#F4F6FA]">长按桌台快捷直达</view>
          <view class="w-7 h-7 rounded-full btn-dark text-xs flex items-center justify-center" @click="longPressOpen = false">✕</view>
        </view>
        <view class="mine-perm-list">
          <view class="mine-row" hover-class="k63-press" :hover-stay-time="70" data-qa="mine-longpress-toggle" @click="onToggleLongPressEnabled()">
            <view class="mine-row-stack">
              <text class="mine-row-lbl">开启长按已开台桌台直达</text>
              <text class="mine-row-hint">仅本机生效；仅有赠送权限时将自动进入赠送界面</text>
            </view>
            <view class="k63-wb-tog" :class="devicePrefs.longPressTableEnabled ? 'k63-wb-tog-on' : ''">
              <view :class="devicePrefs.longPressTableEnabled ? 'k63-wb-tog-knob-on' : 'k63-wb-tog-knob'"></view>
            </view>
          </view>
          <view
            v-for="opt in longPressOptions"
            :key="opt.id"
            class="mine-row mine-row-sep"
            hover-class="k63-press"
            :hover-stay-time="70"
            :data-qa="'mine-longpress-opt-' + opt.id"
            @click="pickLongPressAction(opt.id)"
          >
            <view class="mine-row-stack">
              <text class="mine-row-lbl">{{ opt.label }}</text>
              <text class="mine-row-hint">{{ opt.desc }}</text>
            </view>
            <text class="mine-row-val" :class="devicePrefs.longPressTableEnabled && opt.on ? 'mine-txt-plat' : ''">{{ devicePrefs.longPressTableEnabled && opt.on ? '当前' : '' }}</text>
          </view>
        </view>
      </view>
    </view>

    <!-- 抽屉 4：我的岗位权限（只读明细） -->
    <view v-if="permsOpen" class="k63-staff-mask" data-qa="mine-perms-modal">
      <view class="absolute inset-0 bg-black/80" @click="permsOpen = false"></view>
      <view class="relative z-10 w-full sheet-up k63-staff-sheet k64-safe-b">
        <view class="flex items-center justify-between">
          <view class="text-sm font-semibold text-[#F4F6FA]">我的岗位权限</view>
          <view class="w-7 h-7 rounded-full btn-dark text-xs flex items-center justify-center" @click="permsOpen = false">✕</view>
        </view>
        <view class="mine-perm-list">
          <view
            v-for="(item, idx) in permRows"
            :key="item.label"
            class="mine-perm-row"
            :class="idx > 0 ? 'mine-row-sep' : ''"
          >
            <text class="mine-perm-k">{{ item.label }}</text>
            <text class="mine-perm-v" :class="item.on ? 'mine-perm-on' : ''">{{ item.val }}</text>
          </view>
        </view>
        <view class="text-[10px] text-[#6A6E80]">如需调整岗位权限，请联系店主在「工作台 → 职位管理」中配置。</view>
      </view>
    </view>

    <!-- 抽屉 5：帮助与驻场运行诊断（查更新由人工确认不强行重启 · 白名单清缓存 · 脱敏诊断包 · 微信原生客服） -->
    <view v-if="diagOpen" class="k63-staff-mask" data-qa="mine-diag-modal">
      <view class="absolute inset-0 bg-black/80" @click="diagOpen = false"></view>
      <view class="relative z-10 w-full sheet-up k63-staff-sheet k64-safe-b">
        <view class="flex items-center justify-between">
          <view class="text-sm font-semibold text-[#F4F6FA]">帮助与运行诊断</view>
          <view class="w-7 h-7 rounded-full btn-dark text-xs flex items-center justify-center" @click="diagOpen = false">✕</view>
        </view>
        <view v-if="updateReadyBanner" class="p-3 rounded-2xl card-crimson flex items-center justify-between gap-2 text-xs">
          <text class="text-[#F3F4F8]">新版本已就绪，空闲时可立即重启生效</text>
          <view class="px-3 py-1.5 rounded-full btn-silver text-[11px] font-medium shrink-0" @click="applyReadyUpdate()">立即重启</view>
        </view>
        <view class="mine-perm-list">
          <view class="mine-row" hover-class="k63-press" :hover-stay-time="70" data-qa="mine-diag-ping" @click="runPingCheck(false)">
            <view class="mine-row-stack">
              <text class="mine-row-lbl">服务器连接检测</text>
              <text class="mine-row-hint">检查弱网延迟与当前会话可用性</text>
            </view>
            <text class="font-mono-num mine-row-val" :class="!pingOk ? 'mine-txt-red' : 'mine-txt-plat'">{{ netStatusText }}</text>
          </view>
          <view class="mine-row mine-row-sep" hover-class="k63-press" :hover-stay-time="70" data-qa="mine-diag-update" @click="checkAppUpdate()">
            <view class="mine-row-stack">
              <text class="mine-row-lbl">检查新版本</text>
              <text class="font-mono-num mine-row-hint">当前 {{ appVersion }}</text>
            </view>
            <text class="mine-row-val">检测 ›</text>
          </view>
          <view class="mine-row mine-row-sep" hover-class="k63-press" :hover-stay-time="70" data-qa="mine-diag-cache" @click="onClearSafeCache()">
            <view class="mine-row-stack">
              <text class="mine-row-lbl">清理缓存并刷新数据</text>
              <text class="mine-row-hint">保留登录态、未提交草稿与支付单号</text>
            </view>
            <text class="mine-row-val">{{ cacheBusy ? '清理中…' : '执行 ›' }}</text>
          </view>
          <view class="mine-row mine-row-sep" hover-class="k63-press" :hover-stay-time="70" data-qa="mine-diag-copy" @click="copyDiagBundle()">
            <view class="mine-row-stack">
              <text class="mine-row-lbl">复制故障信息</text>
              <text class="mine-row-hint">仅含版本/机型/错误码，不含密码与金额</text>
            </view>
            <text class="mine-row-val mine-txt-plat">复制 ›</text>
          </view>
        </view>
        <view class="flex items-center gap-2 pt-1">
          <view class="flex-1 py-2.5 rounded-full btn-dark text-center text-xs text-[#CFD6E6]" @click="diagOpen = false">关闭</view>
          <!-- #ifdef MP-WEIXIN -->
          <button open-type="contact" class="mine-wx-contact-btn flex-1">联系在线客服</button>
          <!-- #endif -->
          <!-- #ifndef MP-WEIXIN -->
          <view class="flex-1 py-2.5 rounded-full btn-silver text-center text-xs font-medium" @click="copySupportWechat()">联系技术支持</view>
          <!-- #endif -->
        </view>
      </view>
    </view>

    <!-- 抽屉 6：退出登录 / 切换账号二次确认 -->
    <view v-if="logoutOpen" class="k63-staff-mask" data-qa="mine-logout-modal">
      <view class="absolute inset-0 bg-black/80" @click="logoutOpen = false"></view>
      <view class="relative z-10 w-full sheet-up k63-staff-sheet k64-safe-b">
        <view class="flex items-center justify-between">
          <view class="text-sm font-semibold text-[#F4F6FA]">{{ logoutMode === 'switch' ? '切换账号或门店？' : '确认退出当前账号？' }}</view>
          <view class="w-7 h-7 rounded-full btn-dark text-xs flex items-center justify-center" @click="logoutOpen = false">✕</view>
        </view>
        <view class="text-[11px] text-[#8E93A4] leading-relaxed">
          退出后返回登录页重新选择账号或门店登录。店内未结桌台、营业账单与已存酒水数据均实时云端保留。
        </view>
        <view v-if="shiftStillOpen" class="text-[11px] text-[#CFD6E6]">
          提示：当前营业班尚未交班，换班或打烊前记得在「工作台 → 交班对账」核对现金。
        </view>
        <view class="flex items-center gap-2 pt-1">
          <view class="flex-1 py-2.5 rounded-full btn-dark text-center text-xs text-[#CFD6E6]" @click="logoutOpen = false">取消</view>
          <view
            class="flex-1 py-2.5 rounded-full text-center text-xs font-medium text-white"
            style="background:linear-gradient(135deg,#C4253D,#8C1327);"
            data-qa="mine-logout-confirm"
            @click="confirmLogout()"
          >{{ logoutMode === 'switch' ? '去切换' : '确认退出' }}</view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.mine-page {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}
.mine-body {
  padding: 6px 18px 34px;
  display: flex;
  flex-direction: column;
  gap: 13px;
}
.mine-header {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding-top: 2px;
  padding-bottom: 11px;
  border-bottom: 0.5px solid rgba(255, 255, 255, 0.06);
}
.mine-code-wrap {
  display: flex;
  align-items: center;
}
.mine-code-pill {
  height: 24px;
  padding: 0 9px;
  border-radius: 999px;
  background: rgba(196, 37, 61, 0.15);
  border: 0.5px solid rgba(224, 100, 120, 0.45);
  display: inline-flex;
  align-items: center;
  gap: 5px;
  box-sizing: border-box;
}
.mine-code-lbl {
  font-size: 9.5px;
  color: #CFD6E6;
  white-space: nowrap;
}
.mine-code-val {
  font-size: 11.5px;
  font-weight: 700;
  letter-spacing: 1.2px;
  color: #F8FAFC;
  white-space: nowrap;
}
.mine-code-sep {
  font-size: 9.5px;
  color: rgba(255, 255, 255, 0.22);
}
.mine-code-copy {
  font-size: 10px;
  font-weight: 600;
  color: #FF8DA3;
  white-space: nowrap;
}
.mine-header-top {
  display: flex;
  align-items: center;
  gap: 11px;
}
.mine-header-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.mine-header-bar-hint {
  font-size: 10px;
  color: #6A6E80;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.mine-avatar {
  width: 42px;
  height: 42px;
  border-radius: 999px;
  background: linear-gradient(145deg, #1F212D 0%, #101118 100%);
  border: 0.5px solid rgba(207, 214, 230, 0.24);
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.mine-avatar-txt {
  font-size: 16px;
  font-weight: 500;
  color: #E5E8F0;
}
.mine-id-col {
  min-width: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.mine-name-row {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.mine-name {
  font-size: 16px;
  font-weight: 600;
  color: #F3F4F8;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.mine-role-pill {
  padding: 1px 7px;
  border-radius: 999px;
  background: rgba(207, 214, 230, 0.1);
  border: 0.5px solid rgba(207, 214, 230, 0.2);
  font-size: 10px;
  color: #CFD6E6;
  white-space: nowrap;
  flex-shrink: 0;
}
.mine-ro-pill {
  padding: 1px 6px;
  border-radius: 999px;
  background: rgba(196, 37, 61, 0.14);
  font-size: 10px;
  color: #E06478;
  white-space: nowrap;
  flex-shrink: 0;
}
.mine-shop-sub {
  font-size: 11px;
  color: #8E93A4;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.mine-head-acts {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}
.mine-eye-pill {
  height: 26px;
  padding: 0 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.12);
  display: flex;
  align-items: center;
  justify-content: center;
}
.mine-eye-on {
  background: rgba(196, 37, 61, 0.14);
  border-color: rgba(196, 37, 61, 0.36);
}
.mine-eye-txt {
  font-size: 10px;
  color: #CFD6E6;
  white-space: nowrap;
}
.mine-switch-pill {
  height: 26px;
  padding: 0 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.04);
  border: 0.5px solid rgba(255, 255, 255, 0.09);
  display: flex;
  align-items: center;
  justify-content: center;
}
.mine-switch-txt {
  font-size: 10px;
  color: #8E93A4;
  white-space: nowrap;
}
.mine-perf-card {
  border-radius: 18px;
  background: linear-gradient(160deg, #161721 0%, #0F0F14 70%, #141118 100%);
  border: 0.5px solid rgba(207, 214, 230, 0.13);
  overflow: hidden;
}
.mine-perf-head {
  padding: 11px 14px 9px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-bottom: 0.5px solid rgba(255, 255, 255, 0.05);
}
.mine-perf-title {
  font-size: 11px;
  color: #8E93A4;
}
.mine-poster-chip {
  padding: 3px 9px;
  border-radius: 999px;
  background: rgba(207, 214, 230, 0.09);
  border: 0.5px solid rgba(207, 214, 230, 0.18);
}
.mine-poster-chip-txt {
  font-size: 10px;
  color: #E5E8F0;
  white-space: nowrap;
}
.mine-poster-pill {
  font-size: 11px;
  color: #CFD6E6;
  white-space: nowrap;
}
.mine-perf-grid3 {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
}
.mine-perf-grid2 {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
}
.mine-perf-cell {
  padding: 13px 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 5px;
  min-width: 0;
}
.mine-perf-vsep {
  border-left: 0.5px solid rgba(255, 255, 255, 0.06);
}
.mine-perf-k {
  font-size: 10px;
  color: #8E93A4;
  white-space: nowrap;
}
.mine-perf-v {
  font-size: 17px;
  font-weight: 500;
  color: #E5E8F0;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.mine-perf-foot {
  padding: 8px 14px 10px;
  border-top: 0.5px solid rgba(255, 255, 255, 0.05);
}
.mine-perf-note {
  font-size: 10px;
  color: #7D8498;
}
.mine-perf-claw {
  font-size: 10px;
  color: #E06478;
}
.mine-sec-wrap {
  display: flex;
  flex-direction: column;
  gap: 7px;
}
.mine-sec-lbl {
  font-size: 10px;
  color: #6A6E80;
  padding: 0 4px;
}
.mine-card {
  border-radius: 16px;
  background: #0F0F14;
  border: 0.5px solid rgba(255, 255, 255, 0.08);
  overflow: hidden;
}
.mine-row {
  min-height: 46px;
  padding: 11px 14px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.mine-row-sep {
  border-top: 0.5px solid rgba(255, 255, 255, 0.06);
}
.mine-row-stack {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  flex: 1;
}
.mine-row-lbl {
  font-size: 13px;
  color: #E5E8F0;
}
.mine-row-hint {
  font-size: 10px;
  color: #7D8498;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.mine-row-r {
  display: flex;
  align-items: center;
  gap: 5px;
  flex-shrink: 0;
}
.mine-row-val {
  font-size: 11px;
  color: #8E93A4;
  white-space: nowrap;
  flex-shrink: 0;
}
.mine-txt-plat {
  color: #CFD6E6;
}
.mine-txt-red {
  color: #E06478;
}
.mine-dot-red {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: #C4253D;
  flex-shrink: 0;
}
.mine-logout-wrap {
  padding-top: 2px;
}
.mine-logout-btn {
  width: 100%;
  height: 44px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.03);
  border: 0.5px solid rgba(255, 255, 255, 0.07);
  display: flex;
  align-items: center;
  justify-content: center;
}
.mine-logout-txt {
  font-size: 13px;
  color: #E06478;
}
.mine-foot {
  padding-top: 2px;
  text-align: center;
}
.mine-foot-txt {
  font-size: 10px;
  color: #525766;
}
.mine-perm-list {
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.025);
  border: 0.5px solid rgba(255, 255, 255, 0.06);
  overflow: hidden;
}
.mine-perm-row {
  padding: 10px 12px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.mine-perm-k {
  font-size: 12px;
  color: #8E93A4;
}
.mine-perm-v {
  font-size: 12px;
  color: #6A6E80;
}
.mine-perm-on {
  color: #CFD6E6;
}
.mine-pwd-input {
  height: 42px;
  padding: 0 13px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.12);
  color: #F4F6FA;
  font-size: 13px;
}
.mine-wx-contact-btn {
  height: 36px;
  line-height: 36px;
  border-radius: 999px;
  background: #E5E8F0;
  color: #060609;
  font-size: 12px;
  font-weight: 500;
  padding: 0;
  margin: 0;
  border: none;
}
.mine-wx-contact-btn::after {
  border: none;
}
</style>
