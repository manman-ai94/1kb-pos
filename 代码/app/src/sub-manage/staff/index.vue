<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import {
  getDeptList,
  getStaffList,
  getPositionList,
  createPosition,
  updatePosition,
  deletePosition,
  savePositionGiftProducts,
  createStaffV2,
  updateStaffV2,
  setStaffStatus,
  resetStaffPwd,
  batchSetStaffGiftCap,
  getStaffOpLog,
  getSimpleProducts,
  type DeptNode,
  type PositionRow,
  type StaffRow,
  type StaffOpLogRow,
  type ExtPermsDTO,
} from '../api/staff'

const activeTab = ref<'staff' | 'roles'>('staff')
const loading = ref(false)
const saving = ref(false)
const depts = ref<DeptNode[]>([])
const staffs = ref<StaffRow[]>([])
const positions = ref<PositionRow[]>([])
const products = ref<{ id: number; categoryId: number; name: string; status: number }[]>([])

// 左侧筛选（全部 / 按部门 / 按职位）+ 顶部搜索
const searchQ = ref('')
const railMode = ref<'all' | 'dept' | 'pos'>('all')
const railId = ref<number>(0)

// 批量设月度赠额
const batchOpen = ref(false)
const batchIds = ref<number[]>([])
const batchFollowPos = ref(false)
const batchCapYuan = ref('')

// 新增/编辑员工弹层（含 3 个子 Tab：资料与赠额 / 继承权限 / 操作日志）
const staffModalOpen = ref(false)
const staffModalMode = ref<'create' | 'edit'>('create')
const staffModalTab = ref<'profile' | 'perms' | 'logs'>('profile')
const editingStaff = ref<StaffRow | null>(null)
const staffForm = reactive({
  nickname: '',
  username: '',
  mobile: '',
  password: '',
  positionId: 0,
  deptId: 0,
  staffNo: '',
  viewDeptIds: [] as number[],
  useCustomGiftProducts: false,
  giftProductIdsOverride: [] as number[],
  customGiftCap: false,
  monthlyCapYuan: '',
})
const initPwdModal = ref<{ username: string; staffNo: string; pwd: string; nickname: string } | null>(null)
const opLogs = ref<StaffOpLogRow[]>([])
const opLogLoading = ref(false)
let opLogSeq = 0

// 职位 6 大区权限矩阵弹层
const roleModalOpen = ref(false)
const roleEditingId = ref<number | null>(null)
const roleEditable = ref(true)
const roleForm = reactive({
  name: '',
  canVoid: false,
  canGift: false,
  giftLimited: false,
  giftCapYuan: '',
  monthlyLimited: false,
  monthlyCapYuan: '',
  discountFloor: 100,
  canRefund: false,
  canShift: false,
  canCash: true,
  canStoreWineDirect: true,
  canAuditWine: false,
  canViewAllWine: true,
  canSeeSales: false,
  canSeeBooks: false,
  canPromo: false,
  canAdmin: false,
  giftAllAllowed: true,
  giftProductIds: [] as number[],
  ext: {
    boardVisible: false,
    boardShowBizData: false,
    tableReserve: true,
    tableOpen: true,
    tableEdit: true,
    tableOrder: true,
    tablePostpay: true,
    tableVerifyCoupon: true,
    tableTopup: true,
    tableWineStore: true,
    tableWineTake: true,
    tableCheckout: true,
    tableOps: true,
    tableChangeWaiter: true,
    tableTransferOrder: true,
    tableViewTurnover: true,
    tableCreditSign: true,
    tableWipe: true,
    tableDiscount: true,
    hideTableCardAmount: false,
    hideOrderAmount: false,
    hideTopupAmount: false,
    hideGiftAmount: false,
    workbenchLimitOn: false,
    workbenchModules: [] as string[],
    approveVoid: false,
    approveSwap: false,
    approveOverGift: false,
    approveWine: false,
    approveViewLogs: true,
    approveStock: false,
    approveRecycle: false,
  },
})

const FLOOR_OPTS = [
  { v: 100, label: '不可打折' },
  { v: 95, label: '最低 9.5 折' },
  { v: 90, label: '最低 9 折' },
  { v: 85, label: '最低 8.5 折' },
  { v: 80, label: '最低 8 折' },
  { v: 70, label: '最低 7 折' },
  { v: 50, label: '最低 5 折' },
  { v: 10, label: '不限折扣' },
]

// Helium P2-14：完整收录工作台全部已上线模块（含 Batch 3 库存五件套），避免开启白名单误藏高频功能
const WB_MOD_OPTS = [
  { id: 'goods', label: '商品管理' },
  { id: 'category', label: '商品分类' },
  { id: 'promo_goods', label: '促销品' },
  { id: 'recipe', label: '做法管理' },
  { id: 'soldout', label: '商品估清' },
  { id: 'time_window', label: '时段品' },
  { id: 'member_list', label: '会员列表' },
  { id: 'member_add', label: '会员储值' },
  { id: 'member_card', label: '会员等级' },
  { id: 'topup', label: '充值活动' },
  { id: 'member_txn', label: '交易记录' },
  { id: 'member_coupon', label: '会员发券' },
  { id: 'voucher', label: '礼券设置' },
  { id: 'discount', label: '活动折扣' },
  { id: 'wine_mgr', label: '存酒管理' },
  { id: 'wine_take', label: '智能取酒' },
  { id: 'wine_audit', label: '入库审核' },
  { id: 'wine_status', label: '存酒唤醒' },
  { id: 'wine_vault', label: '快速存酒' },
  { id: 'stock', label: '库存总览' },
  { id: 'stock_in', label: '采购入库' },
  { id: 'stock_out', label: '商品出库' },
  { id: 'stock_check', label: '库存盘点' },
  { id: 'wine_recycle', label: '回收酒水' },
  { id: 'rpt_biz', label: '营业报表' },
  { id: 'cash_expense', label: '记现金支出' },
  { id: 'credit_tabs', label: '签单未回' },
  { id: 'audit_log', label: '风控验收' },
  { id: 'closing_poster', label: '打烊战报' },
  { id: 'rpt_sales', label: '商品销售' },
  { id: 'rpt_output', label: '商品出品' },
  { id: 'rpt_mkt', label: '营销业绩' },
  { id: 'rpt_staff', label: '服务员业绩' },
  { id: 'rpt_order', label: '订单报表' },
  { id: 'rpt_gift', label: '员工赠送' },
  { id: 'staff_mgr', label: '员工管理' },
  { id: 'dept_mgr', label: '部门管理' },
  { id: 'role_mgr', label: '职位管理' },
  { id: 'shift_close', label: '交班盲盘' },
  { id: 'my_approvals', label: '审批记录' },
  { id: 'signer_mgr', label: '常用签单人' },
  { id: 'open_gift', label: '开台例送' },
  { id: 'shop_set', label: '门店设置' },
  { id: 'param_set', label: '参数设置' },
  { id: 'pay_way', label: '支付方式' },
  { id: 'sms_log', label: '短信记录' },
  { id: 'qr_order', label: '扫码点单' },
  { id: 'table_mgr', label: '桌台管理' },
]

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

const filteredStaffs = computed<StaffRow[]>(() => {
  const q = searchQ.value.trim().toLowerCase()
  return staffs.value.filter((s) => {
    if (railMode.value === 'dept' && railId.value > 0 && Number(s.deptId || 0) !== railId.value) return false
    if (railMode.value === 'pos' && railId.value > 0 && Number(s.positionId || 0) !== railId.value) return false
    if (q) {
      const hay = `${s.nickname || ''} ${s.staffNo || ''} ${s.mobile || ''} ${s.positionName || ''} ${s.deptName || ''}`.toLowerCase()
      if (!hay.includes(q)) return false
    }
    return true
  })
})

const assignablePositions = computed(() => positions.value.filter((p) => p.assignable !== false))
const posLabels = computed(() => assignablePositions.value.map((p) => p.name))
const posPickerIdx = computed(() => {
  const i = assignablePositions.value.findIndex((p) => p.id === staffForm.positionId)
  return i >= 0 ? i : 0
})
const deptLabels = computed(() => depts.value.map((d) => d.name))
const deptPickerIdx = computed(() => {
  const i = depts.value.findIndex((d) => d.id === staffForm.deptId)
  return i >= 0 ? i : 0
})
const editingStaffPos = computed<PositionRow | null>(() => {
  if (!editingStaff.value || !editingStaff.value.positionId) return null
  return positions.value.find((p) => p.id === editingStaff.value!.positionId) || null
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

function openDeptPage() {
  uni.redirectTo({ url: '/sub-manage/dept/index' })
}

function yuan(fen?: number | null): string {
  if (fen == null) return '不限'
  return '¥' + (Number(fen) / 100).toFixed(2).replace(/\.00$/, '')
}

function fmtTime(d: any): string {
  if (!d) return ''
  const p = (n: number) => (n < 10 ? '0' + n : String(n))
  if (Array.isArray(d) && d.length >= 5) return `${d[0]}-${p(d[1])}-${p(d[2])} ${p(d[3])}:${p(d[4])}`
  if (typeof d === 'number') {
    const dt = new Date(d < 1e12 ? d * 1000 : d)
    return `${dt.getFullYear()}-${p(dt.getMonth() + 1)}-${p(dt.getDate())} ${p(dt.getHours())}:${p(dt.getMinutes())}`
  }
  return String(d).replace('T', ' ').slice(0, 16)
}

async function loadAll() {
  loading.value = true
  try {
    const [dList, sList, pList] = await Promise.all([getDeptList(), getStaffList(), getPositionList()])
    depts.value = dList || []
    staffs.value = sList || []
    positions.value = pList || []
  } catch (e: any) {
    toast((e && e.message) || '加载员工数据失败')
  } finally {
    loading.value = false
  }
}

async function ensureProducts() {
  if (products.value.length) return
  try {
    const list = await getSimpleProducts()
    products.value = (list || []).filter((x) => x.status === 0)
  } catch (e: any) {
    toast((e && e.message) || '加载可赠酒水列表失败')
  }
}

function selectRail(mode: 'all' | 'dept' | 'pos', id: number) {
  railMode.value = mode
  railId.value = id
}

function openCreateStaff() {
  staffModalMode.value = 'create'
  staffModalTab.value = 'profile'
  editingStaff.value = null
  const firstPos = assignablePositions.value[0]
  const firstDept = depts.value[0]
  staffForm.nickname = ''
  staffForm.username = ''
  staffForm.mobile = ''
  staffForm.password = ''
  staffForm.positionId = firstPos ? firstPos.id : 0
  staffForm.deptId = firstDept ? firstDept.id : 0
  staffForm.staffNo = ''
  staffForm.viewDeptIds = []
  staffForm.useCustomGiftProducts = false
  staffForm.giftProductIdsOverride = []
  staffForm.customGiftCap = false
  staffForm.monthlyCapYuan = ''
  staffModalOpen.value = true
}

function openEditStaff(s: StaffRow) {
  staffModalMode.value = 'edit'
  staffModalTab.value = 'profile'
  editingStaff.value = s
  staffForm.nickname = s.nickname || ''
  staffForm.username = s.username || ''
  staffForm.mobile = s.mobile || ''
  staffForm.password = ''
  staffForm.positionId = s.positionId || 0
  staffForm.deptId = s.deptId || (depts.value[0] ? depts.value[0].id : 0)
  staffForm.staffNo = s.staffNo || ''
  staffForm.viewDeptIds = Array.isArray(s.viewDeptIds) ? [...s.viewDeptIds] : []
  staffForm.useCustomGiftProducts = Array.isArray(s.giftProductIdsOverride)
  staffForm.giftProductIdsOverride = Array.isArray(s.giftProductIdsOverride) ? [...s.giftProductIdsOverride] : []
  staffForm.customGiftCap = !!s.customGiftCap
  staffForm.monthlyCapYuan = s.monthlyGiftCap != null ? String(Math.round(s.monthlyGiftCap) / 100) : ''
  opLogs.value = []
  if (staffForm.useCustomGiftProducts) ensureProducts()
  staffModalOpen.value = true
}

const batchEligibleStaffs = computed<StaffRow[]>(() => filteredStaffs.value.filter((x) => !x.owner && x.editable))

function onToggleCustomGift() {
  staffForm.useCustomGiftProducts = !staffForm.useCustomGiftProducts
  if (staffForm.useCustomGiftProducts) ensureProducts()
}

function setRoleFloor(v: number) {
  if (!roleEditable.value) return
  roleForm.discountFloor = v
}

function toggleRoleFlag(key: 'monthlyLimited' | 'giftLimited' | 'canSeeBooks' | 'canVoid' | 'canGift' | 'canRefund' | 'canCash' | 'canShift' | 'canStoreWineDirect' | 'canViewAllWine' | 'canAdmin' | 'canPromo') {
  if (!roleEditable.value) return
  roleForm[key] = !roleForm[key]
}

function toggleRoleSeeSales() {
  if (!roleEditable.value) return
  roleForm.canSeeSales = !roleForm.canSeeSales
  roleForm.ext.boardVisible = roleForm.canSeeSales
}

function toggleRoleAuditWine() {
  if (!roleEditable.value) return
  roleForm.canAuditWine = !roleForm.canAuditWine
  roleForm.ext.approveWine = roleForm.canAuditWine
}

function toggleRoleExt(key: keyof typeof roleForm.ext) {
  if (!roleEditable.value || key === 'workbenchModules') return
  ;(roleForm.ext as any)[key] = !(roleForm.ext as any)[key]
}

async function switchStaffTab(t: 'profile' | 'perms' | 'logs') {
  staffModalTab.value = t
  if (t === 'logs' && editingStaff.value) {
    const seq = ++opLogSeq
    opLogLoading.value = true
    try {
      const res = await getStaffOpLog({ operatorId: editingStaff.value.userId, pageNo: 1, pageSize: 30 })
      if (seq === opLogSeq) opLogs.value = (res && res.list) || []
    } catch (e: any) {
      if (seq === opLogSeq) toast((e && e.message) || '查日志失败')
    } finally {
      if (seq === opLogSeq) opLogLoading.value = false
    }
  }
}

function toggleViewDept(id: number) {
  const idx = staffForm.viewDeptIds.indexOf(id)
  if (idx >= 0) staffForm.viewDeptIds = staffForm.viewDeptIds.filter((x) => x !== id)
  else staffForm.viewDeptIds = [...staffForm.viewDeptIds, id]
}

function toggleStaffGiftProd(id: number) {
  const idx = staffForm.giftProductIdsOverride.indexOf(id)
  if (idx >= 0) staffForm.giftProductIdsOverride = staffForm.giftProductIdsOverride.filter((x) => x !== id)
  else staffForm.giftProductIdsOverride = [...staffForm.giftProductIdsOverride, id]
}

function onPosPick(e: any) {
  const p = assignablePositions.value[Number((e && e.detail && e.detail.value) || 0)]
  if (p) staffForm.positionId = p.id
}

function onDeptPick(e: any) {
  const d = depts.value[Number((e && e.detail && e.detail.value) || 0)]
  if (d) staffForm.deptId = d.id
}

async function onSaveStaff() {
  if (saving.value) return
  const name = staffForm.nickname.trim()
  if (!name) return toast('请填写员工姓名')
  const mob = staffForm.mobile.trim()
  if (staffModalMode.value === 'create' && !/^1\d{10}$/.test(mob)) return toast('新建员工必须填写 11 位手机号')
  let capFen: number | null = null
  if (staffForm.customGiftCap && staffForm.monthlyCapYuan.trim() !== '') {
    const n = Number(staffForm.monthlyCapYuan)
    capFen = Math.round(n * 100)
    if (isNaN(n) || capFen < 1 || capFen > 100000000) return toast('个人月度赠额须在 0.01~1000000 元之间')
  }
  saving.value = true
  try {
    if (staffModalMode.value === 'create') {
      if (!staffForm.positionId) { saving.value = false; return toast('请选择职位') }
      const res = await createStaffV2({
        nickname: name,
        username: staffForm.username.trim() || undefined,
        password: staffForm.password.trim() || undefined,
        mobile: mob,
        positionId: staffForm.positionId,
        deptId: staffForm.deptId || undefined,
        staffNo: staffForm.staffNo.trim() || undefined,
        viewDeptIds: staffForm.viewDeptIds,
        giftProductIdsOverride: staffForm.useCustomGiftProducts ? staffForm.giftProductIdsOverride : null,
        monthlyGiftCap: staffForm.customGiftCap ? capFen : null,
        customGiftCap: staffForm.customGiftCap,
      })
      staffModalOpen.value = false
      await loadAll()
      if (res && res.initPassword) {
        initPwdModal.value = { username: res.username || '', staffNo: res.staffNo, pwd: res.initPassword, nickname: name }
      } else {
        toast('员工已创建，工号 ' + (res && res.staffNo ? res.staffNo : ''))
      }
    } else if (editingStaff.value) {
      await updateStaffV2({
        userId: editingStaff.value.userId,
        nickname: name,
        mobile: mob,
        positionId: editingStaff.value.owner ? undefined : staffForm.positionId,
        password: staffForm.password.trim() || undefined,
        deptId: staffForm.deptId || undefined,
        staffNo: staffForm.staffNo.trim() || undefined,
        viewDeptIdsProvided: true,
        viewDeptIds: staffForm.viewDeptIds,
        giftOverrideProvided: true,
        giftProductIdsOverride: staffForm.useCustomGiftProducts ? staffForm.giftProductIdsOverride : null,
        monthlyCapProvided: !editingStaff.value.owner,
        monthlyGiftCap: staffForm.customGiftCap ? capFen : null,
        customGiftCap: staffForm.customGiftCap,
      })
      staffModalOpen.value = false
      toast('员工档案已更新')
      await loadAll()
    }
  } catch (e: any) {
    toast((e && e.message) || '保存失败')
  } finally {
    saving.value = false
  }
}

function copyInitPwd() {
  if (!initPwdModal.value) return
  uni.setClipboardData({
    data: initPwdModal.value.pwd,
    success: () => toast('初始密码已复制'),
  })
}

function onToggleStaffStatus(s: StaffRow) {
  if (saving.value) return
  const next = s.status === 0 ? 1 : 0
  uni.showModal({
    title: next === 1 ? '停用员工' : '启用员工',
    content: next === 1 ? `停用后「${s.nickname}」将立即下线，确认停用？` : `确认恢复「${s.nickname}」在职状态？`,
    confirmText: next === 1 ? '确认停用' : '确认启用',
    cancelText: '取消',
    success: async (res) => {
      if (!res.confirm || saving.value) return
      saving.value = true
      try {
        await setStaffStatus(s.userId, next)
        toast(next === 1 ? '已停用' : '已启用')
        staffModalOpen.value = false
        await loadAll()
      } catch (e: any) {
        toast((e && e.message) || '操作失败')
      } finally {
        saving.value = false
      }
    },
  })
}

function onResetStaffPwd(s: StaffRow) {
  if (saving.value) return
  uni.showModal({
    title: '重置密码',
    content: `为「${s.nickname}」生成新临时密码并强制下线？`,
    confirmText: '确认重置',
    cancelText: '取消',
    success: async (res) => {
      if (!res.confirm || saving.value) return
      saving.value = true
      try {
        const pwd = await resetStaffPwd(s.userId)
        initPwdModal.value = { username: s.username || '', staffNo: s.staffNo || '', pwd, nickname: s.nickname }
      } catch (e: any) {
        toast((e && e.message) || '重置失败')
      } finally {
        saving.value = false
      }
    },
  })
}

// 批量设月度赠额
function openBatchGiftCap() {
  batchIds.value = filteredStaffs.value.filter((s) => !s.owner && s.editable).map((s) => s.userId)
  batchFollowPos.value = false
  batchCapYuan.value = ''
  batchOpen.value = true
}

function toggleBatchUid(uid: number) {
  if (batchIds.value.includes(uid)) batchIds.value = batchIds.value.filter((x) => x !== uid)
  else batchIds.value = [...batchIds.value, uid]
}

async function onSubmitBatchGiftCap() {
  if (saving.value) return
  if (!batchIds.value.length) return toast('请至少选择 1 名员工')
  let capFen: number | null = null
  if (!batchFollowPos.value && batchCapYuan.value.trim() !== '') {
    const n = Number(batchCapYuan.value)
    if (isNaN(n) || n <= 0) return toast('请输入大于 0 的金额，或留空表示不限')
    capFen = Math.round(n * 100)
  }
  saving.value = true
  try {
    const cnt = await batchSetStaffGiftCap({
      userIds: batchIds.value,
      monthlyGiftCap: capFen,
      followPosition: batchFollowPos.value,
    })
    batchOpen.value = false
    toast(`已更新 ${cnt} 名员工月度赠额`)
    await loadAll()
  } catch (e: any) {
    toast((e && e.message) || '批量设置失败')
  } finally {
    saving.value = false
  }
}

// 职位 6 大区权限矩阵编辑
function openCreateRole() {
  roleEditingId.value = null
  roleEditable.value = true
  roleForm.name = ''
  roleForm.canVoid = false
  roleForm.canGift = false
  roleForm.giftLimited = false
  roleForm.giftCapYuan = ''
  roleForm.monthlyLimited = false
  roleForm.monthlyCapYuan = ''
  roleForm.discountFloor = 100
  roleForm.canRefund = false
  roleForm.canShift = false
  roleForm.canCash = true
  roleForm.canStoreWineDirect = true
  roleForm.canAuditWine = false
  roleForm.canViewAllWine = true
  roleForm.canSeeSales = false
  roleForm.canSeeBooks = false
  roleForm.canPromo = false
  roleForm.canAdmin = false
  roleForm.giftAllAllowed = true
  roleForm.giftProductIds = []
  Object.assign(roleForm.ext, {
    boardVisible: false, boardShowBizData: false,
    tableReserve: true, tableOpen: true, tableEdit: true, tableOrder: true, tablePostpay: true,
    tableVerifyCoupon: true, tableTopup: true, tableWineStore: true, tableWineTake: true,
    tableCheckout: true, tableOps: true, tableChangeWaiter: true, tableTransferOrder: true,
    tableViewTurnover: true, tableCreditSign: true, tableWipe: true, tableDiscount: true,
    hideTableCardAmount: false, hideOrderAmount: false, hideTopupAmount: false, hideGiftAmount: false,
    workbenchLimitOn: false, workbenchModules: [],
    approveVoid: false, approveSwap: false, approveOverGift: false, approveWine: false,
    approveViewLogs: true, approveStock: false, approveRecycle: false,
  })
  roleModalOpen.value = true
}

function openEditRole(p: PositionRow) {
  roleEditingId.value = p.id
  roleEditable.value = p.editable !== false
  roleForm.name = p.name
  roleForm.canVoid = !!p.canVoid
  roleForm.canGift = !!p.canGift
  roleForm.giftLimited = p.giftCap != null
  roleForm.giftCapYuan = p.giftCap != null ? String(Math.round(p.giftCap) / 100) : ''
  roleForm.monthlyLimited = p.monthlyGiftCap != null
  roleForm.monthlyCapYuan = p.monthlyGiftCap != null ? String(Math.round(p.monthlyGiftCap) / 100) : ''
  roleForm.discountFloor = p.discountFloor != null ? p.discountFloor : 100
  roleForm.canRefund = !!p.canRefund
  roleForm.canShift = !!p.canShift
  roleForm.canCash = p.canCash !== false
  roleForm.canStoreWineDirect = p.canStoreWineDirect !== false
  roleForm.canAuditWine = !!p.canAuditWine
  roleForm.canViewAllWine = p.canViewAllWine !== false
  roleForm.canSeeSales = !!p.canSeeSales
  roleForm.canSeeBooks = !!p.canSeeBooks
  roleForm.canPromo = !!p.canPromo
  roleForm.canAdmin = !!p.canAdmin
  roleForm.giftAllAllowed = !Array.isArray(p.giftProductIds)
  roleForm.giftProductIds = Array.isArray(p.giftProductIds) ? [...p.giftProductIds] : []
  const ex: ExtPermsDTO = p.extPerms || {}
  Object.assign(roleForm.ext, {
    boardVisible: ex.boardVisible != null ? !!ex.boardVisible : !!p.canSeeSales,
    boardShowBizData: ex.boardShowBizData != null ? !!ex.boardShowBizData : !!p.canSeeSales,
    tableReserve: ex.tableReserve !== false,
    tableOpen: ex.tableOpen !== false,
    tableEdit: ex.tableEdit !== false,
    tableOrder: ex.tableOrder !== false,
    tablePostpay: ex.tablePostpay !== false,
    tableVerifyCoupon: ex.tableVerifyCoupon !== false,
    tableTopup: ex.tableTopup !== false,
    tableWineStore: ex.tableWineStore !== false,
    tableWineTake: ex.tableWineTake !== false,
    tableCheckout: ex.tableCheckout !== false,
    tableOps: ex.tableOps !== false,
    tableChangeWaiter: ex.tableChangeWaiter !== false,
    tableTransferOrder: ex.tableTransferOrder !== false,
    tableViewTurnover: ex.tableViewTurnover !== false,
    tableCreditSign: ex.tableCreditSign !== false,
    tableWipe: ex.tableWipe !== false,
    tableDiscount: ex.tableDiscount !== false,
    hideTableCardAmount: !!ex.hideTableCardAmount,
    hideOrderAmount: !!ex.hideOrderAmount,
    hideTopupAmount: !!ex.hideTopupAmount,
    hideGiftAmount: !!ex.hideGiftAmount,
    workbenchLimitOn: Array.isArray(ex.workbenchModules),
    workbenchModules: Array.isArray(ex.workbenchModules) ? [...ex.workbenchModules] : [],
    approveVoid: ex.approveVoid != null ? !!ex.approveVoid : !!p.canVoid,
    approveSwap: ex.approveSwap != null ? !!ex.approveSwap : !!p.canVoid,
    approveOverGift: ex.approveOverGift != null ? !!ex.approveOverGift : !!p.canAdmin,
    approveWine: ex.approveWine != null ? !!ex.approveWine : !!p.canAuditWine,
    approveViewLogs: ex.approveViewLogs !== false,
    approveStock: !!ex.approveStock,
    approveRecycle: ex.approveRecycle != null ? !!ex.approveRecycle : !!p.canAdmin,
  })
  roleModalOpen.value = true
}

function toggleWbMod(id: string) {
  if (!roleEditable.value) return
  if (roleForm.ext.workbenchModules.includes(id)) {
    roleForm.ext.workbenchModules = roleForm.ext.workbenchModules.filter((x) => x !== id)
  } else {
    roleForm.ext.workbenchModules = [...roleForm.ext.workbenchModules, id]
  }
}

async function onSaveRole() {
  if (saving.value || !roleEditable.value) return
  const nm = roleForm.name.trim()
  if (!nm) return toast('请填写职位名称')
  let shiftCap: number | null = null
  if (roleForm.giftLimited) {
    const n = Number(roleForm.giftCapYuan)
    if (isNaN(n) || n <= 0) return toast('请填写有效的每班赠送上限')
    shiftCap = Math.round(n * 100)
  }
  let monthCap: number | null = null
  if (roleForm.monthlyLimited) {
    const n = Number(roleForm.monthlyCapYuan)
    if (isNaN(n) || n <= 0) return toast('请填写有效的月度赠送额度')
    monthCap = Math.round(n * 100)
  }
  const extPayload: ExtPermsDTO = {
    boardVisible: roleForm.ext.boardVisible,
    boardShowBizData: roleForm.ext.boardShowBizData,
    tableReserve: roleForm.ext.tableReserve,
    tableOpen: roleForm.ext.tableOpen,
    tableEdit: roleForm.ext.tableEdit,
    tableOrder: roleForm.ext.tableOrder,
    tablePostpay: roleForm.ext.tablePostpay,
    tableVerifyCoupon: roleForm.ext.tableVerifyCoupon,
    tableTopup: roleForm.ext.tableTopup,
    tableWineStore: roleForm.ext.tableWineStore,
    tableWineTake: roleForm.ext.tableWineTake,
    tableCheckout: roleForm.ext.tableCheckout,
    tableOps: roleForm.ext.tableOps,
    tableChangeWaiter: roleForm.ext.tableChangeWaiter,
    tableTransferOrder: roleForm.ext.tableTransferOrder,
    tableViewTurnover: roleForm.ext.tableViewTurnover,
    tableCreditSign: roleForm.ext.tableCreditSign,
    tableWipe: roleForm.ext.tableWipe,
    tableDiscount: roleForm.ext.tableDiscount,
    hideTableCardAmount: roleForm.ext.hideTableCardAmount,
    hideOrderAmount: roleForm.ext.hideOrderAmount,
    hideTopupAmount: roleForm.ext.hideTopupAmount,
    hideGiftAmount: roleForm.ext.hideGiftAmount,
    workbenchModules: roleForm.ext.workbenchLimitOn ? roleForm.ext.workbenchModules : null,
    approveVoid: roleForm.ext.approveVoid,
    approveSwap: roleForm.ext.approveSwap,
    approveOverGift: roleForm.ext.approveOverGift,
    approveWine: roleForm.ext.approveWine,
    approveViewLogs: roleForm.ext.approveViewLogs,
    approveStock: roleForm.ext.approveStock,
    approveRecycle: roleForm.ext.approveRecycle,
  }
  const body: Partial<PositionRow> = {
    id: roleEditingId.value || undefined,
    name: nm,
    canVoid: roleForm.canVoid,
    canGift: roleForm.canGift,
    giftLimited: roleForm.giftLimited,
    giftCap: shiftCap,
    monthlyGiftCap: monthCap,
    monthlyCapProvided: true,
    discountFloor: roleForm.discountFloor,
    canRefund: roleForm.canRefund,
    canShift: roleForm.canShift,
    canCash: roleForm.canCash,
    canStoreWineDirect: roleForm.canStoreWineDirect,
    canAuditWine: roleForm.canAuditWine,
    canViewAllWine: roleForm.canViewAllWine,
    canSeeSales: roleForm.canSeeSales,
    canSeeBooks: roleForm.canSeeBooks,
    canPromo: roleForm.canPromo,
    canAdmin: roleForm.canAdmin,
    extPerms: extPayload,
  }
  saving.value = true
  try {
    let pid = roleEditingId.value
    if (pid) {
      await updatePosition(body)
    } else {
      pid = await createPosition(body)
    }
    if (pid && !roleForm.giftAllAllowed) {
      await savePositionGiftProducts(pid, roleForm.giftProductIds)
    } else if (pid && roleEditingId.value) {
      await savePositionGiftProducts(pid, null)
    }
    roleModalOpen.value = false
    toast('职位权限已保存')
    await loadAll()
  } catch (e: any) {
    toast((e && e.message) || '保存职位失败')
  } finally {
    saving.value = false
  }
}

function onDeleteRole(p: PositionRow) {
  if (saving.value) return
  uni.showModal({
    title: '删除职位',
    content: `确认删除职位「${p.name}」？有员工时无法删除。`,
    confirmText: '确认删除',
    cancelText: '取消',
    success: async (res) => {
      if (!res.confirm || saving.value) return
      saving.value = true
      try {
        await deletePosition(p.id)
        toast('已删除')
        await loadAll()
      } catch (e: any) {
        toast((e && e.message) || '删除失败')
      } finally {
        saving.value = false
      }
    },
  })
}

let firstMounted = false
onLoad((opts: any) => {
  if (opts && opts.tab === 'roles') activeTab.value = 'roles'
})

onMounted(() => {
  firstMounted = true
  loadAll()
})

onShow(() => {
  if (firstMounted) loadAll()
})
</script>

<template>
  <view class="st-page">
    <!-- 顶部栏 -->
    <view class="st-head" :style="'padding-top:' + headPad + 'px;padding-right:' + Math.max(16, capRight) + 'px;'">
      <view class="st-head-l">
        <view class="st-back" @click="goBack">‹</view>
        <view class="st-title-wrap">
          <text class="st-title">员工与职位管理</text>
          <text class="st-sub">{{ staffs.length }} 人 · {{ depts.length }} 部门 · {{ positions.length }} 职位</text>
        </view>
      </view>
      <view class="st-head-r" @click="openDeptPage">部门树 ›</view>
    </view>

    <!-- 员工 / 职位 切换 -->
    <view class="st-tabs">
      <view class="st-tab" :class="activeTab === 'staff' ? 'st-tab-on' : ''" @click="activeTab = 'staff'">员工管理</view>
      <view class="st-tab" :class="activeTab === 'roles' ? 'st-tab-on' : ''" @click="activeTab = 'roles'">职位权限(6区)</view>
    </view>

    <!-- Tab 1：员工管理（上搜索 + 左部门/职位快筛 + 右员工卡） -->
    <template v-if="activeTab === 'staff'">
      <view class="st-toolbar">
        <input class="st-search" :value="searchQ" placeholder="搜姓名 / 工号 / 手机号…" placeholder-style="color:#5B6172" @input="searchQ = val($event)" />
        <view class="st-mini-btn" @click="openBatchGiftCap">批量赠额</view>
        <view class="st-mini-red" @click="openCreateStaff">+ 新增</view>
      </view>

      <view class="st-split">
        <!-- 左侧部门/职位快速筛选栏 -->
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="st-rail" style="height:100%;">
          <view class="st-rail-item" :class="railMode === 'all' ? 'st-rail-on' : ''" @click="selectRail('all', 0)">全部({{ staffs.length }})</view>
          <view class="st-rail-sec">按部门</view>
          <view
            v-for="d in depts"
            :key="'d-' + d.id"
            class="st-rail-item"
            :class="railMode === 'dept' && railId === d.id ? 'st-rail-on' : ''"
            @click="selectRail('dept', d.id)"
          >{{ d.name }}</view>
          <view class="st-rail-sec">按职位</view>
          <view
            v-for="p in positions"
            :key="'p-' + p.id"
            class="st-rail-item"
            :class="railMode === 'pos' && railId === p.id ? 'st-rail-on' : ''"
            @click="selectRail('pos', p.id)"
          >{{ p.name }}</view>
        </scroll-view>

        <!-- 右侧员工卡片列表 -->
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="st-main" style="height:100%;">
          <view class="st-card-list">
            <view v-if="loading" class="st-empty">加载中…</view>
            <view v-else-if="!filteredStaffs.length" class="st-empty">该筛选下暂无员工</view>
            <view v-for="s in filteredStaffs" :key="s.userId" class="st-card" :class="s.status !== 0 ? 'st-card-off' : ''" @click="openEditStaff(s)">
              <view class="st-card-top">
                <view class="st-name-row">
                  <text v-if="s.staffNo" class="st-no st-mono">#{{ s.staffNo }}</text>
                  <text class="st-name">{{ s.nickname }}</text>
                  <text v-if="s.owner" class="st-owner-tag">店主</text>
                  <text v-else-if="s.status !== 0" class="st-off-tag">已停用</text>
                </view>
                <text class="st-pos-tag">{{ s.positionName || '未分岗' }}</text>
              </view>
              <view class="st-meta-row">
                <text class="st-meta">{{ s.deptName || '总经办' }}</text>
                <text v-if="s.mobile" class="st-meta st-mono">{{ s.mobile }}</text>
              </view>
              <view v-if="!s.owner" class="st-gift-row">
                <text class="st-gift-k">月赠额{{ s.customGiftCap ? '(独立)' : '(随岗)' }}</text>
                <text class="st-gift-v st-mono">{{ s.monthlyGiftCap == null ? '不限' : '余 ' + yuan(s.monthlyGiftLeft) + ' / ' + yuan(s.monthlyGiftCap) }}</text>
              </view>
            </view>
          </view>
        </scroll-view>
      </view>
    </template>

    <!-- Tab 2：职位列表 -->
    <template v-else>
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="st-role-scroll" style="height:0;min-height:0;">
        <view class="st-role-list">
          <view v-for="p in positions" :key="p.id" class="st-card" @click="openEditRole(p)">
            <view class="st-card-top">
              <view class="st-name-row">
                <text class="st-name">{{ p.name }}</text>
                <text class="st-meta">{{ p.staffCount || 0 }} 人</text>
              </view>
              <view class="st-role-acts">
                <text class="st-pos-tag">{{ p.editable !== false ? '配置 6 区 ›' : '仅查看 ›' }}</text>
                <text v-if="p.editable !== false && !p.staffCount" class="st-del-link" @click.stop="onDeleteRole(p)">删</text>
              </view>
            </view>
            <view class="st-meta-row">
              <text class="st-meta">月赠额：{{ yuan(p.monthlyGiftCap) }}</text>
              <text class="st-meta">最低折扣：{{ p.discountFloor >= 100 ? '不可折' : p.discountFloor <= 10 ? '不限' : (p.discountFloor / 10) + '折' }}</text>
            </view>
          </view>
        </view>
      </scroll-view>
      <view class="st-foot">
        <view class="st-primary-btn" @click="openCreateRole">+ 新增职位</view>
      </view>
    </template>

    <!-- 新增/编辑员工弹层 -->
    <view v-if="staffModalOpen" class="st-mask" @click="staffModalOpen = false">
      <view class="st-sheet" style="height:86vh;" @click.stop>
        <view class="st-sh-head">
          <text class="st-sh-title">{{ staffModalMode === 'create' ? '新增员工' : ('员工 · ' + (editingStaff ? editingStaff.nickname : '')) }}</text>
          <view class="st-sh-close" @click="staffModalOpen = false">关闭</view>
        </view>
        <view v-if="staffModalMode === 'edit'" class="st-subtabs">
          <view class="st-subtab" :class="staffModalTab === 'profile' ? 'st-subtab-on' : ''" @click="switchStaffTab('profile')">资料与赠额</view>
          <view class="st-subtab" :class="staffModalTab === 'perms' ? 'st-subtab-on' : ''" @click="switchStaffTab('perms')">继承权限</view>
          <view class="st-subtab" :class="staffModalTab === 'logs' ? 'st-subtab-on' : ''" @click="switchStaffTab('logs')">操作日志</view>
        </view>

        <scroll-view scroll-y enhanced :show-scrollbar="false" class="st-sh-scroll" style="height:0;min-height:0;">
          <!-- 子 Tab 1：资料与赠额 -->
          <view v-if="staffModalTab === 'profile'" class="st-sh-body">
            <view class="st-grid2">
              <view class="st-field">
                <text class="st-label">员工姓名 *</text>
                <input class="st-input" :value="staffForm.nickname" placeholder="填真实称呼" placeholder-style="color:#5B6172" @input="staffForm.nickname = val($event)" />
              </view>
              <view class="st-field">
                <text class="st-label">工号（留空自动 01 起）</text>
                <input class="st-input st-mono" :maxlength="16" :value="staffForm.staffNo" placeholder="自动补零" placeholder-style="color:#5B6172" @input="staffForm.staffNo = val($event)" />
              </view>
            </view>
            <view class="st-grid2">
              <view class="st-field">
                <text class="st-label">手机号 *</text>
                <input class="st-input st-mono" type="number" :maxlength="11" :value="staffForm.mobile" placeholder="11 位手机号" placeholder-style="color:#5B6172" @input="staffForm.mobile = val($event)" />
              </view>
              <view v-if="staffModalMode === 'create'" class="st-field">
                <text class="st-label">登录账号（留空用手机）</text>
                <input class="st-input" :value="staffForm.username" placeholder="选填字母数字" placeholder-style="color:#5B6172" @input="staffForm.username = val($event)" />
              </view>
              <view v-else class="st-field">
                <text class="st-label">登录账号</text>
                <view class="st-readonly">{{ staffForm.username }}</view>
              </view>
            </view>
            <view class="st-field">
              <text class="st-label">{{ staffModalMode === 'create' ? '登录密码（留空自动生成安全初始密码）' : '新密码（留空则不改）' }}</text>
              <input class="st-input" :value="staffForm.password" placeholder="6~16 位，可留空" placeholder-style="color:#5B6172" @input="staffForm.password = val($event)" />
            </view>
            <view class="st-grid2">
              <view class="st-field">
                <text class="st-label">所属部门</text>
                <picker mode="selector" :range="deptLabels" :value="deptPickerIdx" @change="onDeptPick">
                  <view class="st-picker">{{ deptLabels[deptPickerIdx] || '总经办' }} ▾</view>
                </picker>
              </view>
              <view v-if="!(editingStaff && editingStaff.owner)" class="st-field">
                <text class="st-label">所属职位</text>
                <picker mode="selector" :range="posLabels" :value="posPickerIdx" @change="onPosPick">
                  <view class="st-picker">{{ posLabels[posPickerIdx] || '选职位' }} ▾</view>
                </picker>
              </view>
            </view>

            <view v-if="!(editingStaff && editingStaff.owner)" class="st-box">
              <view class="st-sw-row" @click="staffForm.customGiftCap = !staffForm.customGiftCap">
                <view class="st-sw-info">
                  <text class="st-sw-t">个人独立月度赠额（锁定不随职位变）</text>
                  <text class="st-sw-d">{{ staffForm.customGiftCap ? '开启后改职位月赠额不再覆盖此员工' : '关闭则跟随职位默认月度赠额' }}</text>
                </view>
                <view class="st-tog" :class="staffForm.customGiftCap ? 'st-tog-on' : ''"><view class="st-knob"></view></view>
              </view>
              <view v-if="staffForm.customGiftCap" class="st-field">
                <text class="st-label">月度赠额（元，留空为不限）</text>
                <input class="st-input st-mono" type="digit" :value="staffForm.monthlyCapYuan" placeholder="如 2000" placeholder-style="color:#5B6172" @input="staffForm.monthlyCapYuan = val($event)" />
              </view>
            </view>

            <view v-if="!(editingStaff && editingStaff.owner)" class="st-box">
              <text class="st-label">可查看数据的部门范围（不勾则按原有角色）</text>
              <view class="st-chip-wrap">
                <view
                  v-for="d in depts"
                  :key="'vd-' + d.id"
                  class="st-chip"
                  :class="staffForm.viewDeptIds.includes(d.id) ? 'st-chip-on' : ''"
                  @click="toggleViewDept(d.id)"
                >{{ d.name }}</view>
              </view>
            </view>

            <view v-if="!(editingStaff && editingStaff.owner)" class="st-box">
              <view class="st-sw-row" @click="onToggleCustomGift">
                <view class="st-sw-info">
                  <text class="st-sw-t">员工级可赠商品白名单（优先于职位）</text>
                  <text class="st-sw-d">已选 {{ staffForm.giftProductIdsOverride.length }} 款</text>
                </view>
                <view class="st-tog" :class="staffForm.useCustomGiftProducts ? 'st-tog-on' : ''"><view class="st-knob"></view></view>
              </view>
              <view v-if="staffForm.useCustomGiftProducts" class="st-chip-wrap">
                <view
                  v-for="pr in products"
                  :key="'gp-' + pr.id"
                  class="st-chip"
                  :class="staffForm.giftProductIdsOverride.includes(pr.id) ? 'st-chip-on' : ''"
                  @click="toggleStaffGiftProd(pr.id)"
                >{{ pr.name }}</view>
              </view>
            </view>

            <view v-if="staffModalMode === 'edit' && editingStaff && !editingStaff.owner && editingStaff.editable" class="st-danger-row">
              <view class="st-mini-btn" @click="onResetStaffPwd(editingStaff)">重置临时密码</view>
              <view class="st-mini-del" @click="onToggleStaffStatus(editingStaff)">{{ editingStaff.status === 0 ? '停用账号' : '启用账号' }}</view>
            </view>
          </view>

          <!-- 子 Tab 2：继承自职位的权限明细 -->
          <view v-else-if="staffModalTab === 'perms'" class="st-sh-body">
            <view v-if="editingStaff && editingStaff.owner" class="st-box">
              <text class="st-sw-t">店主账号拥有全店最高权限，不受任何金额遮罩与赠额上限限制。</text>
            </view>
            <view v-else-if="editingStaffPos" class="st-box">
              <text class="st-label">当前继承职位：{{ editingStaffPos.name }}</text>
              <view class="st-chip-wrap">
                <text v-if="editingStaffPos.canVoid" class="st-chip st-chip-on">直退品</text>
                <text v-if="editingStaffPos.canGift" class="st-chip st-chip-on">可赠酒</text>
                <text v-if="editingStaffPos.canRefund" class="st-chip st-chip-on">原路退款</text>
                <text v-if="editingStaffPos.canShift" class="st-chip st-chip-on">交班盲盘</text>
                <text v-if="editingStaffPos.canCash" class="st-chip st-chip-on">经手现金</text>
                <text v-if="editingStaffPos.canSeeSales" class="st-chip st-chip-on">看营业</text>
                <text v-if="editingStaffPos.canSeeBooks" class="st-chip st-chip-on">看账本</text>
                <text v-if="editingStaffPos.canAdmin" class="st-chip st-chip-on">后台管理</text>
                <text v-if="editingStaffPos.extPerms && editingStaffPos.extPerms.hideTableCardAmount" class="st-chip">遮罩桌台金额</text>
                <text v-if="editingStaffPos.extPerms && editingStaffPos.extPerms.hideOrderAmount" class="st-chip">遮罩订单金额</text>
              </view>
            </view>
            <view v-else class="st-empty">该员工尚未分配职位</view>
          </view>

          <!-- 子 Tab 3：该员工操作日志 -->
          <view v-else class="st-sh-body">
            <view v-if="opLogLoading" class="st-empty">读取操作日志中…</view>
            <view v-else-if="!opLogs.length" class="st-empty">暂无该员工的敏感操作记录</view>
            <view v-for="lg in opLogs" :key="lg.id" class="st-log-card">
              <view class="st-log-top">
                <text class="st-log-type">{{ lg.actionType }}</text>
                <text class="st-log-time st-mono">{{ fmtTime(lg.operatedAt) }}</text>
              </view>
              <text class="st-log-sum">{{ lg.summary }}</text>
            </view>
          </view>
        </scroll-view>

        <view v-if="staffModalTab === 'profile' && (staffModalMode === 'create' || (editingStaff && editingStaff.editable))" class="st-foot">
          <view class="st-primary-btn" @click="onSaveStaff">{{ saving ? '保存中…' : '保存员工' }}</view>
        </view>
      </view>
    </view>

    <!-- 初始密码一次性弹窗 -->
    <view v-if="initPwdModal" class="st-mask" style="align-items:center;justify-content:center;padding:24px;" @click="initPwdModal = null">
      <view class="st-pwd-box" @click.stop>
        <text class="st-sh-title">账号已就绪 · 请告知员工</text>
        <text class="st-label">{{ initPwdModal.nickname }}（工号 {{ initPwdModal.staffNo }}）首次登录须改密</text>
        <text v-if="initPwdModal.username" class="st-label st-mono">登录账号：{{ initPwdModal.username }}</text>
        <view class="st-pwd-code st-mono">{{ initPwdModal.pwd }}</view>
        <view class="st-grid2">
          <view class="st-mini-btn" style="text-align:center;padding:10px 0;" @click="copyInitPwd">复制密码</view>
          <view class="st-primary-btn" style="height:38px;" @click="initPwdModal = null">我知道了</view>
        </view>
      </view>
    </view>

    <!-- 批量设月度赠额弹层 -->
    <view v-if="batchOpen" class="st-mask" @click="batchOpen = false">
      <view class="st-sheet" style="height:76vh;" @click.stop>
        <view class="st-sh-head">
          <text class="st-sh-title">批量设置月度赠额（已选 {{ batchIds.length }} 人）</text>
          <view class="st-sh-close" @click="batchOpen = false">关闭</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="st-sh-scroll" style="height:0;min-height:0;">
          <view class="st-sh-body">
            <view class="st-sw-row" @click="batchFollowPos = !batchFollowPos">
              <view class="st-sw-info">
                <text class="st-sw-t">恢复跟随各自职位额度</text>
                <text class="st-sw-d">关闭则统一写入下方独立月度赠额并锁定</text>
              </view>
              <view class="st-tog" :class="batchFollowPos ? 'st-tog-on' : ''"><view class="st-knob"></view></view>
            </view>
            <view v-if="!batchFollowPos" class="st-field">
              <text class="st-label">统一月度赠额（元，留空=不限）</text>
              <input class="st-input st-mono" type="digit" :value="batchCapYuan" placeholder="如 3000" placeholder-style="color:#5B6172" @input="batchCapYuan = val($event)" />
            </view>
            <view class="st-chip-wrap">
              <view
                v-for="s in batchEligibleStaffs"
                :key="'b-' + s.userId"
                class="st-chip"
                :class="batchIds.includes(s.userId) ? 'st-chip-on' : ''"
                @click="toggleBatchUid(s.userId)"
              >{{ s.nickname }}({{ s.staffNo || '-' }})</view>
            </view>
          </view>
        </scroll-view>
        <view class="st-foot">
          <view class="st-primary-btn" @click="onSubmitBatchGiftCap">{{ saving ? '提交中…' : '确认批量更新' }}</view>
        </view>
      </view>
    </view>

    <!-- 职位 6 大区权限矩阵弹层 -->
    <view v-if="roleModalOpen" class="st-mask" @click="roleModalOpen = false">
      <view class="st-sheet" style="height:88vh;" @click.stop>
        <view class="st-sh-head">
          <text class="st-sh-title">{{ roleEditingId ? '配置职位 · 6 大区权限' : '新增职位' }}</text>
          <view class="st-sh-close" @click="roleModalOpen = false">关闭</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="st-sh-scroll" style="height:0;min-height:0;">
          <view class="st-sh-body">
            <view class="st-field">
              <text class="st-label">职位名称</text>
              <input class="st-input" :disabled="!roleEditable" :maxlength="10" :value="roleForm.name" placeholder="如：值班经理 / 领班" placeholder-style="color:#5B6172" @input="roleForm.name = val($event)" />
            </view>

            <!-- 赠额与折扣底线 -->
            <view class="st-box">
              <text class="st-sec">月度赠额与折扣底线</text>
              <view class="st-chip-wrap">
                <view v-for="fo in FLOOR_OPTS" :key="fo.v" class="st-chip" :class="roleForm.discountFloor === fo.v ? 'st-chip-on' : ''" @click="setRoleFloor(fo.v)">{{ fo.label }}</view>
              </view>
              <view class="st-sw-row" @click="toggleRoleFlag('monthlyLimited')">
                <text class="st-sw-t">限制职位月度赠送额度</text>
                <view class="st-tog" :class="roleForm.monthlyLimited ? 'st-tog-on' : ''"><view class="st-knob"></view></view>
              </view>
              <input v-if="roleForm.monthlyLimited" class="st-input st-mono" type="digit" :disabled="!roleEditable" :value="roleForm.monthlyCapYuan" placeholder="月度上限（元，同步至随岗员工）" placeholder-style="color:#5B6172" @input="roleForm.monthlyCapYuan = val($event)" />
              <view class="st-sw-row" @click="toggleRoleFlag('giftLimited')">
                <text class="st-sw-t">限制每班赠送额度</text>
                <view class="st-tog" :class="roleForm.giftLimited ? 'st-tog-on' : ''"><view class="st-knob"></view></view>
              </view>
              <input v-if="roleForm.giftLimited" class="st-input st-mono" type="digit" :disabled="!roleEditable" :value="roleForm.giftCapYuan" placeholder="每班上限（元）" placeholder-style="color:#5B6172" @input="roleForm.giftCapYuan = val($event)" />
            </view>

            <!-- 区 1：看板 -->
            <view class="st-box">
              <text class="st-sec">区 1 · 看板权限</text>
              <view class="st-sw-row" @click="toggleRoleSeeSales"><text class="st-sw-t">看板可见 / 查看营业数</text><view class="st-tog" :class="roleForm.canSeeSales ? 'st-tog-on' : ''"><view class="st-knob"></view></view></view>
              <view class="st-sw-row" @click="toggleRoleExt('boardShowBizData')"><text class="st-sw-t">看板显示经营明细</text><view class="st-tog" :class="roleForm.ext.boardShowBizData ? 'st-tog-on' : ''"><view class="st-knob"></view></view></view>
              <view class="st-sw-row" @click="toggleRoleFlag('canSeeBooks')"><text class="st-sw-t">查看经营账本与提成</text><view class="st-tog" :class="roleForm.canSeeBooks ? 'st-tog-on' : ''"><view class="st-knob"></view></view></view>
            </view>

            <!-- 区 2：桌台 + 4 项金额遮罩 -->
            <view class="st-box">
              <text class="st-sec">区 2 · 桌台操作与核心收银</text>
              <view class="st-chip-wrap">
                <view class="st-chip" :class="roleForm.canVoid ? 'st-chip-on' : ''" @click="toggleRoleFlag('canVoid')">直退品</view>
                <view class="st-chip" :class="roleForm.canGift ? 'st-chip-on' : ''" @click="toggleRoleFlag('canGift')">赠酒</view>
                <view class="st-chip" :class="roleForm.canRefund ? 'st-chip-on' : ''" @click="toggleRoleFlag('canRefund')">原路退款</view>
                <view class="st-chip" :class="roleForm.canCash ? 'st-chip-on' : ''" @click="toggleRoleFlag('canCash')">经手现金/挂账</view>
                <view class="st-chip" :class="roleForm.canShift ? 'st-chip-on' : ''" @click="toggleRoleFlag('canShift')">交班盲盘</view>
                <view class="st-chip" :class="roleForm.canStoreWineDirect ? 'st-chip-on' : ''" @click="toggleRoleFlag('canStoreWineDirect')">存酒免审</view>
                <view class="st-chip" :class="roleForm.canViewAllWine ? 'st-chip-on' : ''" @click="toggleRoleFlag('canViewAllWine')">看全店存酒</view>
                <view class="st-chip" :class="roleForm.ext.tableReserve ? 'st-chip-on' : ''" @click="toggleRoleExt('tableReserve')">预订</view>
                <view class="st-chip" :class="roleForm.ext.tableOpen ? 'st-chip-on' : ''" @click="toggleRoleExt('tableOpen')">开台</view>
                <view class="st-chip" :class="roleForm.ext.tableEdit ? 'st-chip-on' : ''" @click="toggleRoleExt('tableEdit')">编辑桌台</view>
                <view class="st-chip" :class="roleForm.ext.tableOrder ? 'st-chip-on' : ''" @click="toggleRoleExt('tableOrder')">点单</view>
                <view class="st-chip" :class="roleForm.ext.tablePostpay ? 'st-chip-on' : ''" @click="toggleRoleExt('tablePostpay')">后结账</view>
                <view class="st-chip" :class="roleForm.ext.tableVerifyCoupon ? 'st-chip-on' : ''" @click="toggleRoleExt('tableVerifyCoupon')">验券</view>
                <view class="st-chip" :class="roleForm.ext.tableTopup ? 'st-chip-on' : ''" @click="toggleRoleExt('tableTopup')">充值</view>
                <view class="st-chip" :class="roleForm.ext.tableWineStore ? 'st-chip-on' : ''" @click="toggleRoleExt('tableWineStore')">存酒</view>
                <view class="st-chip" :class="roleForm.ext.tableWineTake ? 'st-chip-on' : ''" @click="toggleRoleExt('tableWineTake')">取酒</view>
                <view class="st-chip" :class="roleForm.ext.tableCheckout ? 'st-chip-on' : ''" @click="toggleRoleExt('tableCheckout')">结账</view>
                <view class="st-chip" :class="roleForm.ext.tableOps ? 'st-chip-on' : ''" @click="toggleRoleExt('tableOps')">转拼并复清</view>
                <view class="st-chip" :class="roleForm.ext.tableChangeWaiter ? 'st-chip-on' : ''" @click="toggleRoleExt('tableChangeWaiter')">改服务员</view>
                <view class="st-chip" :class="roleForm.ext.tableTransferOrder ? 'st-chip-on' : ''" @click="toggleRoleExt('tableTransferOrder')">转单</view>
                <view class="st-chip" :class="roleForm.ext.tableViewTurnover ? 'st-chip-on' : ''" @click="toggleRoleExt('tableViewTurnover')">看翻台单</view>
                <view class="st-chip" :class="roleForm.ext.tableCreditSign ? 'st-chip-on' : ''" @click="toggleRoleExt('tableCreditSign')">签单挂账</view>
                <view class="st-chip" :class="roleForm.ext.tableWipe ? 'st-chip-on' : ''" @click="toggleRoleExt('tableWipe')">结账抹零</view>
                <view class="st-chip" :class="roleForm.ext.tableDiscount ? 'st-chip-on' : ''" @click="toggleRoleExt('tableDiscount')">结账折扣</view>
              </view>
              <text class="st-label" style="margin-top:6px;color:#FF8DA3;">金额隐私遮罩（勾选 = 对该职位隐藏金额为 --）</text>
              <view class="st-sw-row" @click="toggleRoleExt('hideTableCardAmount')"><text class="st-sw-t">桌台卡片金额不显示</text><view class="st-tog" :class="roleForm.ext.hideTableCardAmount ? 'st-tog-on' : ''"><view class="st-knob"></view></view></view>
              <view class="st-sw-row" @click="toggleRoleExt('hideOrderAmount')"><text class="st-sw-t">消费订单金额不显示</text><view class="st-tog" :class="roleForm.ext.hideOrderAmount ? 'st-tog-on' : ''"><view class="st-knob"></view></view></view>
              <view class="st-sw-row" @click="toggleRoleExt('hideTopupAmount')"><text class="st-sw-t">充值金额不显示</text><view class="st-tog" :class="roleForm.ext.hideTopupAmount ? 'st-tog-on' : ''"><view class="st-knob"></view></view></view>
              <view class="st-sw-row" @click="toggleRoleExt('hideGiftAmount')"><text class="st-sw-t">赠送金额不显示</text><view class="st-tog" :class="roleForm.ext.hideGiftAmount ? 'st-tog-on' : ''"><view class="st-knob"></view></view></view>
            </view>

            <!-- 区 3：工作台模块 -->
            <view class="st-box">
              <text class="st-sec">区 3 · 工作台与后台管理</text>
              <view class="st-sw-row" @click="toggleRoleFlag('canAdmin')"><text class="st-sw-t">门店后台管理权</text><view class="st-tog" :class="roleForm.canAdmin ? 'st-tog-on' : ''"><view class="st-knob"></view></view></view>
              <view class="st-sw-row" @click="toggleRoleFlag('canPromo')"><text class="st-sw-t">新建/调整活动优惠</text><view class="st-tog" :class="roleForm.canPromo ? 'st-tog-on' : ''"><view class="st-knob"></view></view></view>
              <view class="st-sw-row" @click="toggleRoleExt('workbenchLimitOn')"><text class="st-sw-t">自定义工作台模块白名单</text><view class="st-tog" :class="roleForm.ext.workbenchLimitOn ? 'st-tog-on' : ''"><view class="st-knob"></view></view></view>
              <view v-if="roleForm.ext.workbenchLimitOn" class="st-chip-wrap">
                <view v-for="wm in WB_MOD_OPTS" :key="wm.id" class="st-chip" :class="roleForm.ext.workbenchModules.includes(wm.id) ? 'st-chip-on' : ''" @click="toggleWbMod(wm.id)">{{ wm.label }}</view>
              </view>
            </view>

            <!-- 区 4：管理审批 -->
            <view class="st-box">
              <text class="st-sec">区 4 · 管理审批</text>
              <view class="st-chip-wrap">
                <view class="st-chip" :class="roleForm.ext.approveVoid ? 'st-chip-on' : ''" @click="toggleRoleExt('approveVoid')">退品审批</view>
                <view class="st-chip" :class="roleForm.ext.approveSwap ? 'st-chip-on' : ''" @click="toggleRoleExt('approveSwap')">换品审批</view>
                <view class="st-chip" :class="roleForm.ext.approveOverGift ? 'st-chip-on' : ''" @click="toggleRoleExt('approveOverGift')">超额赠送审批</view>
                <view class="st-chip" :class="roleForm.canAuditWine ? 'st-chip-on' : ''" @click="toggleRoleAuditWine">存酒入库审批</view>
                <view class="st-chip" :class="roleForm.ext.approveStock ? 'st-chip-on' : ''" @click="toggleRoleExt('approveStock')">出入库审核</view>
                <view class="st-chip" :class="roleForm.ext.approveRecycle ? 'st-chip-on' : ''" @click="toggleRoleExt('approveRecycle')">回收酒水审核</view>
                <view class="st-chip" :class="roleForm.ext.approveViewLogs ? 'st-chip-on' : ''" @click="toggleRoleExt('approveViewLogs')">查看审核记录</view>
              </view>
            </view>

            <!-- 区 5 & 区 6：前台 / 后台（置灰待开发占位） -->
            <view class="st-grid2">
              <view class="st-box st-placeholder">
                <text class="st-sec">区 5 · 前台收银机</text>
                <text class="st-label">待开发 · 敬请期待</text>
              </view>
              <view class="st-box st-placeholder">
                <text class="st-sec">区 6 · PC 后台</text>
                <text class="st-label">待开发 · 敬请期待</text>
              </view>
            </view>
          </view>
        </scroll-view>
        <view v-if="roleEditable" class="st-foot">
          <view class="st-primary-btn" @click="onSaveRole">{{ saving ? '保存中…' : '保存职位权限' }}</view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.st-page { display: flex; flex-direction: column; width: 100%; height: 100vh; background: #060609; color: #F3F4F8; overflow: hidden; }
.st-head { display: flex; align-items: center; justify-content: space-between; padding: 14px 16px 10px; border-bottom: 1px solid rgba(255,255,255,0.07); flex-shrink: 0; }
.st-head-l { display: flex; align-items: center; gap: 10px; }
.st-back { width: 32px; height: 32px; border-radius: 999px; background: #14151D; border: 1px solid rgba(255,255,255,0.1); display: flex; align-items: center; justify-content: center; font-size: 18px; color: #CFD6E6; }
.st-title-wrap { display: flex; flex-direction: column; }
.st-title { font-size: 15px; font-weight: 600; color: #F3F4F8; }
.st-sub { font-size: 10px; color: #8E93A4; margin-top: 1px; }
.st-head-r { font-size: 11px; color: #CFD6E6; padding: 5px 10px; border-radius: 999px; background: rgba(255,255,255,0.06); border: 1px solid rgba(255,255,255,0.1); }

.st-tabs { display: flex; gap: 6px; padding: 8px 16px; flex-shrink: 0; }
.st-tab { flex: 1; text-align: center; padding: 7px 0; border-radius: 10px; font-size: 12px; color: #8E93A4; background: #0F0F14; border: 1px solid rgba(255,255,255,0.07); }
.st-tab-on { color: #0A0B0F; background: #CFD6E6; border-color: #CFD6E6; font-weight: 600; }

.st-toolbar { display: flex; align-items: center; gap: 6px; padding: 0 16px 8px; flex-shrink: 0; }
.st-search { flex: 1; height: 34px; padding: 0 10px; border-radius: 10px; background: #0F0F14; border: 1px solid rgba(255,255,255,0.09); font-size: 12px; color: #F3F4F8; }
.st-mini-btn { padding: 0 10px; height: 34px; border-radius: 10px; background: rgba(255,255,255,0.08); color: #CFD6E6; font-size: 11.5px; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.st-mini-red { padding: 0 12px; height: 34px; border-radius: 10px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #fff; font-size: 11.5px; font-weight: 600; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.st-mini-del { padding: 8px 14px; border-radius: 10px; background: rgba(196,37,61,0.18); color: #FF8DA3; font-size: 12px; }

.st-split { flex: 1; height: 0; min-height: 0; display: flex; border-top: 1px solid rgba(255,255,255,0.06); }
.st-rail { width: 92px; flex-shrink: 0; background: #0A0A0F; border-right: 1px solid rgba(255,255,255,0.06); }
.st-rail-sec { font-size: 9.5px; color: #63697B; padding: 10px 8px 4px; }
.st-rail-item { padding: 9px 8px; font-size: 11.5px; color: #8E93A4; border-left: 2px solid transparent; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.st-rail-on { color: #F3F4F8; font-weight: 600; background: rgba(207,214,230,0.08); border-left-color: #C4253D; }

.st-main { flex: 1; min-width: 0; }
.st-card-list { padding: 10px 12px max(24px, calc(16px + env(safe-area-inset-bottom))); display: flex; flex-direction: column; gap: 8px; }
.st-role-scroll { flex: 1; width: 100%; }
.st-role-list { padding: 8px 16px max(24px, calc(16px + env(safe-area-inset-bottom))); display: flex; flex-direction: column; gap: 10px; }
.st-empty { padding: 48px 0; text-align: center; font-size: 12px; color: #6E7487; }
.st-card { background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); border-radius: 14px; padding: 11px 12px; display: flex; flex-direction: column; gap: 6px; }
.st-card-off { opacity: 0.55; }
.st-card-top { display: flex; align-items: center; justify-content: space-between; gap: 6px; }
.st-name-row { display: flex; align-items: center; gap: 5px; min-width: 0; }
.st-no { font-size: 10.5px; color: #CFD6E6; padding: 1px 5px; border-radius: 5px; background: rgba(255,255,255,0.08); }
.st-name { font-size: 13.5px; font-weight: 600; color: #F3F4F8; }
.st-owner-tag { font-size: 9.5px; color: #FF8DA3; padding: 1px 5px; border-radius: 5px; background: rgba(196,37,61,0.2); }
.st-off-tag { font-size: 9.5px; color: #8E93A4; padding: 1px 5px; border-radius: 5px; background: rgba(255,255,255,0.08); }
.st-pos-tag { font-size: 10.5px; color: #CFD6E6; padding: 2px 7px; border-radius: 999px; background: rgba(255,255,255,0.07); flex-shrink: 0; }
.st-role-acts { display: flex; align-items: center; gap: 8px; }
.st-del-link { font-size: 11px; color: #FF8DA3; padding: 2px 6px; }
.st-meta-row { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.st-meta { font-size: 11px; color: #8E93A4; }
.st-gift-row { display: flex; align-items: center; justify-content: space-between; padding-top: 5px; border-top: 1px solid rgba(255,255,255,0.05); font-size: 10.5px; }
.st-gift-k { color: #7C8296; }
.st-gift-v { color: #CFD6E6; }
.st-mono { font-variant-numeric: tabular-nums; }

.st-foot { padding: 10px 16px; padding-bottom: max(14px, env(safe-area-inset-bottom)); background: #0B0B10; border-top: 1px solid rgba(255,255,255,0.08); flex-shrink: 0; }
.st-primary-btn { height: 42px; border-radius: 999px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #F8FAFC; font-size: 13.5px; font-weight: 600; display: flex; align-items: center; justify-content: center; }

.st-mask { position: fixed; inset: 0; z-index: 50; background: rgba(0,0,0,0.75); display: flex; align-items: flex-end; }
.st-sheet { width: 100%; background: #0F0F14; border-top: 1px solid rgba(255,255,255,0.1); border-radius: 20px 20px 0 0; display: flex; flex-direction: column; overflow: hidden; }
.st-sh-head { display: flex; align-items: center; justify-content: space-between; padding: 13px 16px; border-bottom: 1px solid rgba(255,255,255,0.08); flex-shrink: 0; }
.st-sh-title { font-size: 14.5px; font-weight: 600; color: #F3F4F8; }
.st-sh-close { font-size: 12px; color: #8E93A4; padding: 4px 10px; border-radius: 999px; background: rgba(255,255,255,0.06); }
.st-subtabs { display: flex; gap: 6px; padding: 8px 16px 0; flex-shrink: 0; }
.st-subtab { flex: 1; text-align: center; padding: 6px 0; border-radius: 8px; font-size: 11.5px; color: #8E93A4; background: #08080D; }
.st-subtab-on { color: #0A0B0F; background: #CFD6E6; font-weight: 600; }
.st-sh-scroll { flex: 1; width: 100%; }
.st-sh-body { padding: 12px 16px 24px; display: flex; flex-direction: column; gap: 11px; }

.st-field { display: flex; flex-direction: column; gap: 4px; }
.st-label { font-size: 11px; color: #8E93A4; }
.st-sec { font-size: 12.5px; font-weight: 600; color: #E5E8F0; }
.st-input { height: 36px; padding: 0 10px; border-radius: 10px; background: #08080D; border: 1px solid rgba(255,255,255,0.1); font-size: 12.5px; color: #F3F4F8; }
.st-readonly { height: 36px; padding: 0 10px; border-radius: 10px; background: rgba(255,255,255,0.04); font-size: 12.5px; color: #7C8296; display: flex; align-items: center; }
.st-picker { height: 36px; padding: 0 10px; border-radius: 10px; background: #08080D; border: 1px solid rgba(255,255,255,0.1); font-size: 12.5px; color: #F3F4F8; display: flex; align-items: center; }
.st-grid2 { display: grid; grid-template-columns: 1fr 1fr; gap: 8px; }
.st-box { background: #08080D; border: 1px solid rgba(255,255,255,0.07); border-radius: 12px; padding: 10px 12px; display: flex; flex-direction: column; gap: 8px; }
.st-placeholder { opacity: 0.45; }
.st-chip-wrap { display: flex; flex-wrap: wrap; gap: 6px; }
.st-chip { padding: 5px 9px; border-radius: 8px; font-size: 11px; color: #8E93A4; background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); }
.st-chip-on { color: #0A0B0F; background: #CFD6E6; border-color: #CFD6E6; font-weight: 600; }

.st-sw-row { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 4px 0; }
.st-sw-info { display: flex; flex-direction: column; gap: 2px; flex: 1; }
.st-sw-t { font-size: 12.5px; color: #E5E8F0; }
.st-sw-d { font-size: 10px; color: #7C8296; }
.st-tog { width: 40px; height: 22px; border-radius: 999px; background: rgba(255,255,255,0.12); padding: 2px; box-sizing: border-box; display: flex; align-items: center; flex-shrink: 0; }
.st-tog-on { background: #C4253D; justify-content: flex-end; }
.st-knob { width: 18px; height: 18px; border-radius: 999px; background: #F3F4F8; }
.st-danger-row { display: flex; justify-content: space-between; padding-top: 8px; border-top: 1px solid rgba(255,255,255,0.06); }

.st-log-card { background: #08080D; border: 1px solid rgba(255,255,255,0.07); border-radius: 10px; padding: 9px 11px; display: flex; flex-direction: column; gap: 4px; }
.st-log-top { display: flex; justify-content: space-between; font-size: 10.5px; }
.st-log-type { color: #CFD6E6; font-weight: 600; }
.st-log-time { color: #6E7487; }
.st-log-sum { font-size: 12px; color: #C5CAD8; }

.st-pwd-box { width: 100%; background: #14151D; border: 1px solid rgba(255,255,255,0.12); border-radius: 18px; padding: 18px; display: flex; flex-direction: column; gap: 12px; }
.st-pwd-code { padding: 12px; border-radius: 12px; background: #060609; text-align: center; font-size: 22px; font-weight: 600; letter-spacing: 3px; color: #E5E8F0; }
</style>
