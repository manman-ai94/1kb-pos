<script setup lang="ts">
import { computed, getCurrentInstance, nextTick, onMounted, onUnmounted, reactive, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import { me } from '@/utils/session'
import { qrMatrix } from '@/utils/qr'
import { loadMe } from '@/api/bar/auth'
import {
  getDeptList,
  getStaffList,
  getPositionList,
  getPositionRegisterQr,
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
  getSimpleCategories,
  getSimpleProducts,
  getStaffApplyOptions,
  getStaffApplyList,
  updateStaffApply,
  approveStaffApply,
  batchApproveStaffApply,
  rejectStaffApply,
  batchRejectStaffApply,
  restoreStaffApply,
  batchRestoreStaffApply,
  type DeptNode,
  type PositionRow,
  type PositionRegisterQrResp,
  type StaffRow,
  type StaffOpLogRow,
  type StaffApplyRow,
  type StaffApplyBatchApproveResp,
  type StaffApplyBatchApproveItem,
  type ExtPermsDTO,
} from '../api/staff'

declare const wx: any

// 1.4.0 #18/#19 (Helium P0-5)：高危 OWNER-only 模块（前端白名单编辑灰显锁定，后端同步硬拦）
const OWNER_ONLY_WB_SET = new Set<string>(['pay_way', 'comm_rule', 'param_set'])
const myWb = computed<string[] | null>(() =>
  !me.owner && !me.readOnly && me.perms && me.perms.extPerms && Array.isArray(me.perms.extPerms.workbenchModules)
    ? me.perms.extPerms.workbenchModules
    : null,
)
const canStaffTab = computed<boolean>(() => {
  if (me.owner || me.readOnly) return true
  if (myWb.value !== null) return myWb.value.includes('staff_mgr')
  return !!me.perms.canAdmin
})
const canRoleTab = computed<boolean>(() => {
  if (me.owner || me.readOnly) return true
  if (myWb.value !== null) return myWb.value.includes('role_mgr')
  return !!me.perms.canAdmin
})
const canApplyTab = computed<boolean>(() => {
  if (me.owner || me.readOnly) return true
  if (myWb.value !== null) return myWb.value.includes('staff_apply') || myWb.value.includes('staff_mgr')
  return !!me.perms.canAdmin
})
const canDeptTree = computed<boolean>(() => {
  if (me.owner || me.readOnly) return true
  if (myWb.value !== null) return myWb.value.includes('dept_mgr') || myWb.value.includes('staff_mgr') || myWb.value.includes('role_mgr')
  return !!me.perms.canAdmin
})

const activeTab = ref<'staff' | 'roles' | 'apply'>('staff')
const loading = ref(false)
const saving = ref(false)
const depts = ref<DeptNode[]>([])
const staffs = ref<StaffRow[]>([])
const positions = ref<PositionRow[]>([])
const cats = ref<{ id: number; name: string }[]>([])
const products = ref<{ id: number; categoryId: number; name: string; status: number }[]>([])

// 1.3.0 Slice 6B (#18)：员工入职审批队列（待审批 / 已拒绝 + 修改 4 项弹窗 + 拒绝弹层）
const applyStatus = ref<0 | 2>(0)
const applyList = ref<StaffApplyRow[]>([])
const applyPendingCount = ref(0)
const applyRejectedCount = ref(0)
const applyLoading = ref(false)
const applyEditOpen = ref(false)
const applyEditForm = reactive({
  id: 0,
  nickname: '',
  mobile: '',
  deptId: 0,
  positionId: 0,
})

// 1.6.0 #19：职位专属注册码海报弹层（1080×1620 暗黑海报 + 微信小程序码/本机码兜底 + 保存相册）
const QR_W = 1080
const QR_H = 1620
const QR_FONT = 'Outfit, -apple-system, "PingFang SC", "HarmonyOS Sans SC", "Noto Sans SC", sans-serif'
const QR_LOCAL_NOTE = '体验码 · 正式版将自动切换微信小程序码'
const qrInst = getCurrentInstance()
const roleQrOpen = ref(false)
const roleQrPos = ref<PositionRow | null>(null)
const roleQrData = ref<PositionRegisterQrResp | null>(null)
const roleQrKind = ref<'wait' | 'real' | 'local'>('wait')
const roleQrReady = ref(false)
const roleQrSaving = ref(false)
const roleQrNeedAuth = ref(false)
const roleQrErr = ref('')
let roleQrCvs: any = null
let roleQrSeq = 0

function unlinkTempPath(filePath: string) {
  // #ifdef MP-WEIXIN
  if (filePath) {
    try { uni.getFileSystemManager().unlink({ filePath, fail: () => {} } as any) } catch (_) {}
  }
  // #endif
}

function qrRoundRect(ctx: any, x: number, y: number, w: number, h: number, r: number) {
  ctx.beginPath()
  ctx.moveTo(x + r, y)
  ctx.arcTo(x + w, y, x + w, y + h, r)
  ctx.arcTo(x + w, y + h, x, y + h, r)
  ctx.arcTo(x, y + h, x, y, r)
  ctx.arcTo(x, y, x + w, y, r)
  ctx.closePath()
}

function qrCenterText(ctx: any, text: string, y: number, size: number, weight: string, color: any, maxW: number) {
  let s = size
  ctx.font = `${weight} ${s}px ${QR_FONT}`
  while (s > 22 && ctx.measureText(text).width > maxW) {
    s -= 4
    ctx.font = `${weight} ${s}px ${QR_FONT}`
  }
  ctx.fillStyle = color
  ctx.fillText(text, QR_W / 2, y)
}

function buildRoleQrShareUrl(data: PositionRegisterQrResp): string {
  const path = data.registerPath || `sub-extra/staff-register/index?scene=${encodeURIComponent(data.scene)}`
  // #ifdef H5
  try {
    if (typeof window !== 'undefined' && window.location) {
      return `${window.location.origin}${window.location.pathname}#/${path.replace(/^\//, '')}`
    }
  } catch (_) {}
  // #endif
  return path
}

function newQrCanvasImage(canvas: any): any {
  // #ifdef H5
  return new Image()
  // #endif
  // #ifndef H5
  return canvas.createImage()
  // #endif
}

function loadQrCanvasImage(canvas: any, src: string): Promise<any> {
  return new Promise((resolve) => {
    let done = false
    const end = (v: any) => { if (!done) { done = true; resolve(v) } }
    try {
      const img = newQrCanvasImage(canvas)
      img.onload = () => end(img)
      img.onerror = () => end(null)
      setTimeout(() => end(null), 3000)
      img.src = src
    } catch (_) { end(null) }
  })
}

function writeRoleQrTempFile(pure: string, posId: number): Promise<string> {
  return new Promise((resolve) => {
    // #ifdef MP-WEIXIN
    try {
      const path = `${wx.env.USER_DATA_PATH}/staff-pos-qr-${posId}-${Date.now()}-${Math.floor(Math.random() * 1000)}.png`
      uni.getFileSystemManager().writeFile({
        filePath: path,
        data: pure,
        encoding: 'base64',
        success: () => resolve(path),
        fail: () => resolve(''),
      } as any)
    } catch (_) { resolve('') }
    // #endif
    // #ifndef MP-WEIXIN
    resolve('')
    // #endif
  })
}

async function loadRoleWxImage(canvas: any, b64: string, posId: number): Promise<any> {
  const pure = b64.replace(/^data:image\/[a-zA-Z0-9.+-]+;base64,/, '').replace(/\s+/g, '')
  if (!pure) return null
  const mime = pure.slice(0, 4) === '/9j/' ? 'image/jpeg' : 'image/png'
  const img = await loadQrCanvasImage(canvas, `data:${mime};base64,${pure}`)
  if (img) return img
  const path = await writeRoleQrTempFile(pure, posId)
  if (!path) return null
  // Carbon P2-2 + Helium P2-3：局部路径在图片加载结束后立即 finally unlink，彻底杜绝并发覆盖孤儿文件
  try {
    return await loadQrCanvasImage(canvas, path)
  } finally {
    unlinkTempPath(path)
  }
}

function drawRoleQrPoster(canvas: any, data: PositionRegisterQrResp | null, wxImg: any, decided: boolean): { ok: boolean; real: boolean } {
  canvas.width = QR_W
  canvas.height = QR_H
  const ctx = canvas.getContext('2d')
  ctx.setTransform(1, 0, 0, 1, 0, 0)
  ctx.textAlign = 'center'
  ctx.textBaseline = 'alphabetic'

  // 1) 黑曜石暗场底 + 顶绯红微光 + 铂金描边
  let g = ctx.createLinearGradient(0, 0, 0, QR_H)
  g.addColorStop(0, '#12121A')
  g.addColorStop(0.45, '#0B0B10')
  g.addColorStop(1, '#060609')
  ctx.fillStyle = g
  ctx.fillRect(0, 0, QR_W, QR_H)

  g = ctx.createRadialGradient(QR_W / 2, 90, 0, QR_W / 2, 90, 740)
  g.addColorStop(0, 'rgba(224, 100, 120, 0.20)')
  g.addColorStop(1, 'rgba(224, 100, 120, 0)')
  ctx.fillStyle = g
  ctx.fillRect(0, 0, QR_W, 880)

  g = ctx.createLinearGradient(0, 0, QR_W, QR_H)
  g.addColorStop(0, '#F1F4FA')
  g.addColorStop(0.35, '#7A8192')
  g.addColorStop(0.65, '#CFD6E6')
  g.addColorStop(1, '#5C6272')
  ctx.strokeStyle = g
  ctx.lineWidth = 3
  qrRoundRect(ctx, 36, 36, QR_W - 72, QR_H - 72, 56)
  ctx.stroke()

  ctx.strokeStyle = 'rgba(255, 255, 255, 0.08)'
  ctx.lineWidth = 2
  qrRoundRect(ctx, 54, 54, QR_W - 108, QR_H - 108, 42)
  ctx.stroke()

  // 2) 店名、小标、大职位名
  const sName = (data && data.shopName) || (me as any).shopName || '1Kb 门店'
  const pName = (data && data.positionName) || (roleQrPos.value && roleQrPos.value.name) || '员工职位'
  qrCenterText(ctx, sName, 186, 46, '500', '#CFD6E6', 860)
  const subHead = data && data.deptName
    ? `员工入职专属码 · 锁定部门「${data.deptName}」与职位`
    : '员工入职专属码 · 扫码锁定职位'
  qrCenterText(ctx, subHead, 260, 28, '400', '#8E95A8', 860)

  g = ctx.createLinearGradient(0, 330, 0, 520)
  g.addColorStop(0, '#FFFFFF')
  g.addColorStop(1, '#AEB6C8')
  qrCenterText(ctx, pName, 476, 138, '600', g, 840)

  ctx.fillStyle = '#E06478'
  qrRoundRect(ctx, QR_W / 2 - 64, 536, 128, 6, 3)
  ctx.fill()

  // 3) 640×640 纯白扫码区
  const BX = 220
  const BY = 606
  const BS = 640
  ctx.fillStyle = '#FFFFFF'
  qrRoundRect(ctx, BX, BY, BS, BS, 48)
  ctx.fill()

  let usedReal = false
  let failText = ''
  if (wxImg) {
    try {
      const PAD = 54
      const box = BS - PAD * 2
      const iw = Number(wxImg.width) || box
      const ih = Number(wxImg.height) || box
      const k = Math.min(box / iw, box / ih)
      const dw = Math.round(iw * k)
      const dh = Math.round(ih * k)
      ctx.drawImage(wxImg, BX + Math.round((BS - dw) / 2), BY + Math.round((BS - dh) / 2), dw, dh)
      usedReal = true
    } catch (_) {
      ctx.fillStyle = '#FFFFFF'
      qrRoundRect(ctx, BX, BY, BS, BS, 48)
      ctx.fill()
    }
  }
  if (usedReal) {
    failText = ''
  } else if (!decided) {
    failText = '生成中…'
  } else if (!data || !data.scene) {
    failText = '注册码加载失败'
  } else {
    // Carbon P1-1：MP-WEIXIN 端无真实小程序码时严禁画裸内部路径假二维码；仅 H5 端绘制可扫码的完整 URL 二维码
    let canDrawLocalQr = false
    // #ifdef H5
    canDrawLocalQr = true
    // #endif
    if (!canDrawLocalQr) {
      failText = (data.wxacode && data.wxacode.reason) || '请先配置微信小程序码后导出海报'
    } else {
      try {
        const qrPayload = buildRoleQrShareUrl(data)
        const m = qrMatrix(qrPayload)
        const n = m ? m.length : 0
        if (!n || !m[0] || m[0].length !== n) throw new Error('bad matrix')
        const cell = Math.floor(BS / (n + 8))
        if (cell < 2) throw new Error('too dense')
        const size = cell * n
        const ox = BX + Math.round((BS - size) / 2)
        const oy = BY + Math.round((BS - size) / 2)
        ctx.fillStyle = '#000000'
        for (let r = 0; r < n; r++) {
          for (let c = 0; c < n; c++) {
            if (m[r][c]) ctx.fillRect(ox + c * cell, oy + r * cell, cell, cell)
          }
        }
      } catch (_) {
        failText = '二维码生成失败'
      }
    }
  }
  if (failText) {
    qrCenterText(ctx, failText, BY + BS / 2 + 14, 40, '400', '#3A3D48', BS - 80)
  }

  // 4) 企业号与底部提示
  const codeText = data && data.shopCode ? `企业号 ${data.shopCode} · 职位不可自行变更` : '扫码自动填写门店与锁定职位'
  qrCenterText(ctx, codeText, 1326, 34, '500', '#CFD6E6', 880)
  qrCenterText(ctx, '微信扫一扫 · 提交入职申请', 1408, 48, '500', '#F4F6FA', 880)
  qrCenterText(ctx, '1Kb', 1484, 38, '500', '#CFD6E6', 400)
  if (decided && !usedReal && !failText) {
    qrCenterText(ctx, QR_LOCAL_NOTE, 1538, 25, '400', '#8E95A8', 880)
  }
  return { ok: !failText, real: usedReal }
}

function cleanupRoleQrCanvas() {
  // #ifdef H5
  if (roleQrCvs && roleQrCvs.parentNode) {
    roleQrCvs.parentNode.removeChild(roleQrCvs)
  }
  // #endif
  roleQrCvs = null
}

function closeRoleQr() {
  roleQrSeq++
  roleQrOpen.value = false
  roleQrSaving.value = false
  cleanupRoleQrCanvas()
}

function mountRoleQrCanvas(seq: number): Promise<any> {
  return new Promise((resolve) => {
    // #ifdef H5
    const wrap = typeof document !== 'undefined' ? document.getElementById('staffPosQrWrap') : null
    if (!wrap || seq !== roleQrSeq) return resolve(null)
    wrap.innerHTML = ''
    const canvas = document.createElement('canvas')
    canvas.style.cssText = 'position:absolute;left:0;top:0;width:100%;height:100%;display:block;border-radius:10px;'
    wrap.appendChild(canvas)
    roleQrCvs = canvas
    resolve(canvas)
    // #endif
    // #ifndef H5
    let tries = 0
    const grab = () => {
      if (seq !== roleQrSeq || !roleQrOpen.value) return resolve(null)
      uni.createSelectorQuery().in(qrInst && qrInst.proxy).select('#staffPosQrCanvas').fields({ node: true, size: true } as any, (res: any) => {
        if (seq !== roleQrSeq || !roleQrOpen.value) return resolve(null)
        if (res && res.node) {
          roleQrCvs = res.node
          resolve(res.node)
        } else if (++tries < 14) {
          setTimeout(grab, 100)
        } else {
          resolve(null)
        }
      }).exec()
    }
    grab()
    // #endif
  })
}

async function openRoleQr(p: PositionRow) {
  if (!p || !p.id) return
  if (p.assignable === false) {
    return toast('无权生成该职位的员工注册码')
  }
  cleanupRoleQrCanvas()
  const seq = ++roleQrSeq
  roleQrPos.value = p
  roleQrData.value = null
  roleQrKind.value = 'wait'
  roleQrReady.value = false
  roleQrSaving.value = false
  roleQrNeedAuth.value = false
  roleQrErr.value = ''
  roleQrOpen.value = true

  await nextTick()
  const [canvas, qrRes] = await Promise.all([
    mountRoleQrCanvas(seq),
    getPositionRegisterQr(p.id).catch((e: any) => {
      if (seq === roleQrSeq) roleQrErr.value = (e && e.message) || '获取职位注册码失败'
      return null
    }),
  ])
  if (seq !== roleQrSeq || !roleQrOpen.value) {
    cleanupRoleQrCanvas()
    return
  }
  if (!qrRes) {
    roleQrKind.value = 'local'
    roleQrReady.value = false
    if (canvas) drawRoleQrPoster(canvas, null, null, true)
    return
  }
  roleQrData.value = qrRes
  if (!canvas) {
    roleQrErr.value = '海报画布初始化失败，请关闭重试'
    return
  }
  drawRoleQrPoster(canvas, qrRes, null, false)
  let wxImg: any = null
  if (qrRes.wxacode && qrRes.wxacode.mode === 'wxacode' && qrRes.wxacode.base64) {
    wxImg = await loadRoleWxImage(canvas, qrRes.wxacode.base64, p.id)
  }
  if (seq !== roleQrSeq || !roleQrOpen.value || roleQrCvs !== canvas) {
    return
  }
  let resDraw = drawRoleQrPoster(canvas, qrRes, wxImg, true)
  if (wxImg && !resDraw.real) {
    resDraw = drawRoleQrPoster(canvas, qrRes, null, true)
  }
  roleQrReady.value = resDraw.ok
  roleQrKind.value = resDraw.real ? 'real' : 'local'
}

function onRoleQrSaveFail(err: any) {
  roleQrSaving.value = false
  const msg = String((err && err.errMsg) || '')
  if (/cancel/i.test(msg)) return
  if (/auth/i.test(msg)) {
    roleQrNeedAuth.value = true
    toast('未获得相册权限，请点击「去设置」开启添加到相册')
    return
  }
  toast('保存失败：' + (msg || '请重试'))
}

function saveRoleQrToAlbum() {
  if (roleQrSaving.value) return
  if (!roleQrReady.value || !roleQrCvs) return toast('注册码海报尚未生成完成')
  const posName = (roleQrData.value && roleQrData.value.positionName) || (roleQrPos.value && roleQrPos.value.name) || '职位'
  // #ifdef MP-WEIXIN
  roleQrSaving.value = true
  roleQrNeedAuth.value = false
  ;(uni as any).canvasToTempFilePath({
    canvas: roleQrCvs,
    destWidth: QR_W,
    destHeight: QR_H,
    fileType: 'png',
    success: (r: any) => {
      uni.saveImageToPhotosAlbum({
        filePath: r.tempFilePath,
        success: () => {
          roleQrSaving.value = false
          toast(`「${posName}」注册码已保存到相册`)
        },
        fail: onRoleQrSaveFail,
      })
    },
    fail: onRoleQrSaveFail,
  }, qrInst && qrInst.proxy)
  // #endif
  // #ifdef H5
  try {
    const url = roleQrCvs.toDataURL('image/png')
    const a = document.createElement('a')
    a.href = url
    a.download = `职位注册码-${posName}.png`
    document.body.appendChild(a)
    a.click()
    document.body.removeChild(a)
    toast(`「${posName}」注册码海报已下载`)
  } catch (_) {
    toast('导出图片失败，请长按或截屏保存')
  }
  // #endif
}

function openRoleQrAlbumSetting() {
  ;(uni as any).openSetting({})
}

function copyRoleQrLink() {
  if (!roleQrData.value) return
  let text = ''
  let okMsg = '已复制职位注册链接'
  // #ifdef H5
  text = buildRoleQrShareUrl(roleQrData.value)
  // #endif
  // #ifndef H5
  const d = roleQrData.value
  const deptPart = d.deptName ? `（${d.deptName}）` : ''
  text = `【${d.shopName}】邀请您入职「${d.positionName}」${deptPart}，请保存职位注册码图片微信扫码，或在 1Kb 小程序登录页点击「员工注册」填写企业号：${d.shopCode}`
  okMsg = '已复制入职指引与企业号'
  // #endif
  uni.setClipboardData({
    data: text,
    success: () => toast(okMsg),
  })
}

onUnmounted(() => {
  roleQrSeq++
  cleanupRoleQrCanvas()
})
const applyRejectOpen = ref(false)
const applyRejectTarget = ref<StaffApplyRow | null>(null)
const applyRejectReason = ref('')
// 1.4.0 #17：员工审批批量勾选模式 + 批量拒绝暗黑弹层 + 批量初密汇总暗黑弹层
const applyBatchMode = ref(false)
const applyBatchIds = ref<number[]>([])
const applyBatchRejectOpen = ref(false)
const applyBatchRejectReason = ref('')
const batchApproveResultModal = ref<StaffApplyBatchApproveResp | null>(null)

// v1.3.0 #1：左侧竖列导轨（上方「按职位 | 按部门」胶囊，下方「全部」+ 各职位/部门列表）
const searchQ = ref('')
const railMode = ref<'pos' | 'dept'>('pos')
const railId = ref<number>(0)

// #14b：直接在员工列表上进入多选打钩批量设月度赠额模式
const batchMode = ref(false)
const batchModalOpen = ref(false)
const batchIds = ref<number[]>([])
const batchCapYuan = ref('')

// 新增/编辑员工弹层（#14d：第 2 个 Tab 改名为「赠送设置」，承载月度赠额与可赠商品）
const staffModalOpen = ref(false)
const staffModalMode = ref<'create' | 'edit'>('create')
const staffModalTab = ref<'profile' | 'gift' | 'logs'>('profile')
const editingStaff = ref<StaffRow | null>(null)
const viewDeptOpen = ref(false) // #14c：可查看部门范围下拉开关
const viewCatOpen = ref(false) // v1.3.0 #14a：可查看商品分类范围下拉开关
const staffGiftCatId = ref(0) // #14e：员工可赠商品左侧分类
const staffGiftKw = ref('')
const giftCatalogLoading = ref(false)
const giftCatalogError = ref('')
let giftCatalogInflight: Promise<void> | null = null
const staffForm = reactive({
  nickname: '',
  username: '',
  mobile: '',
  password: '',
  positionId: 0,
  deptId: 0,
  staffNo: '',
  viewDeptIds: [] as number[],
  viewCategoryIds: [] as number[],
  useCustomGiftProducts: false,
  giftProductIdsOverride: [] as number[],
  customGiftCap: false,
  monthlyCapYuan: '',
  creditSignEnabled: false,
  creditSignCapYuan: '',
  creditInFlight: 0,
})
const initPwdModal = ref<{ username: string; staffNo: string; pwd: string; nickname: string } | null>(null)
const opLogs = ref<StaffOpLogRow[]>([])
const opLogLoading = ref(false)
let opLogSeq = 0

// #18b：职位权限分区按钮切换
type RoleSecKey = 'base' | 'board' | 'table' | 'wb' | 'approve' | 'front' | 'pc'
const roleSection = ref<RoleSecKey>('base')
const ROLE_SECTIONS: { key: RoleSecKey; label: string }[] = [
  { key: 'base', label: '基础/赠额' },
  { key: 'board', label: '看板' },
  { key: 'table', label: '桌台' },
  { key: 'wb', label: '工作台' },
  { key: 'approve', label: '审批' },
  { key: 'front', label: '前台' },
  { key: 'pc', label: '后台' },
]

// 职位 6 大区权限矩阵弹层
const roleModalOpen = ref(false)
const roleEditingId = ref<number | null>(null)
const roleEditable = ref(true)
const roleGiftCatId = ref(0) // #14e：职位可赠商品左侧分类
const roleGiftKw = ref('')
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
    tableWineStoreOther: false,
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

// #18c：桌台权限按 7 类整理（预订 / 开台 / 点单（后结账） / 赠送（含验券） / 结账 / 充值 / 存取酒）
interface TablePermItem {
  source: 'base' | 'ext'
  key: string
  label: string
}
const TABLE_PERM_GROUPS: { title: string; items: TablePermItem[] }[] = [
  {
    title: '预订',
    items: [{ source: 'ext', key: 'tableReserve', label: '预订' }],
  },
  {
    title: '开台',
    items: [
      { source: 'ext', key: 'tableOpen', label: '开台' },
      { source: 'ext', key: 'tableEdit', label: '编辑桌台' },
      { source: 'ext', key: 'tableOps', label: '转拼并复清' },
      { source: 'ext', key: 'tableChangeWaiter', label: '改服务员' },
      { source: 'ext', key: 'tableTransferOrder', label: '转单' },
    ],
  },
  {
    title: '点单（后结账）',
    items: [
      { source: 'ext', key: 'tableOrder', label: '点单' },
      { source: 'ext', key: 'tablePostpay', label: '后结账' },
      { source: 'base', key: 'canVoid', label: '直退品' },
    ],
  },
  {
    title: '赠送（含验券）',
    items: [
      { source: 'base', key: 'canGift', label: '赠酒' },
      { source: 'ext', key: 'tableVerifyCoupon', label: '验券' },
    ],
  },
  {
    title: '结账',
    items: [
      { source: 'ext', key: 'tableCheckout', label: '结账' },
      { source: 'base', key: 'canRefund', label: '原路退款' },
      { source: 'base', key: 'canCash', label: '经手现金/挂账' },
      { source: 'ext', key: 'tableCreditSign', label: '签单' },
      { source: 'ext', key: 'tableWipe', label: '结账抹零' },
      { source: 'ext', key: 'tableDiscount', label: '结账折扣' },
      { source: 'base', key: 'canShift', label: '交班对账' },
      { source: 'ext', key: 'tableViewTurnover', label: '看翻台单' },
    ],
  },
  {
    title: '充值',
    items: [{ source: 'ext', key: 'tableTopup', label: '充值' }],
  },
  {
    title: '存取酒',
    items: [
      { source: 'ext', key: 'tableWineStore', label: '存酒' },
      { source: 'ext', key: 'tableWineStoreOther', label: '其他存酒' },
      { source: 'ext', key: 'tableWineTake', label: '取酒' },
      { source: 'base', key: 'canStoreWineDirect', label: '存酒免审' },
      { source: 'base', key: 'canViewAllWine', label: '看全店存酒' },
    ],
  },
]

// #18d & 1.4.0 #17/#18 & 1.7.0 #8：最上方新增工作台顶部 7 项，下接 8 大模块分类（标注 OWNER-only 高危项）
const WB_MOD_GROUPS: { id: string; title: string; items: { id: string; label: string; ownerOnly?: boolean }[] }[] = [
  {
    id: 'wb_top',
    title: '工作台顶部入口',
    items: [
      { id: 'wb_approvals', label: '待审批' },
      { id: 'wb_orders', label: '今日订单' },
      { id: 'wb_clear', label: '待清台' },
      { id: 'wb_reservations', label: '今晚预订' },
      { id: 'shift_close', label: '交班对账' },
      { id: 'cash_expense', label: '记现金支出' },
      { id: 'wb_leak_check', label: '经营体检' },
    ],
  },
  {
    id: 'goods',
    title: '商品',
    items: [
      { id: 'goods', label: '商品管理' },
      { id: 'category', label: '商品分类' },
      { id: 'promo_goods', label: '促销品' },
      { id: 'recipe', label: '做法管理' },
      { id: 'soldout', label: '商品沽清' },
      { id: 'time_window', label: '时段品' },
    ],
  },
  {
    id: 'member',
    title: '会员',
    items: [
      { id: 'member_list', label: '会员列表' },
      { id: 'member_add', label: '会员储值' },
      { id: 'member_card', label: '会员等级' },
      { id: 'topup', label: '充值活动' },
      { id: 'member_txn', label: '交易记录' },
      { id: 'member_coupon', label: '会员发券' },
    ],
  },
  {
    id: 'mkt',
    title: '营销',
    items: [
      { id: 'voucher', label: '礼券设置' },
      { id: 'discount', label: '活动折扣' },
    ],
  },
  {
    id: 'wine',
    title: '存酒',
    items: [
      { id: 'wine_mgr', label: '存酒管理' },
      { id: 'wine_take', label: '智能取酒' },
      { id: 'wine_audit', label: '入库审核' },
      { id: 'wine_status', label: '存酒唤醒' },
      { id: 'wine_vault', label: '快速存酒' },
    ],
  },
  {
    id: 'stock',
    title: '库存',
    items: [
      { id: 'stock', label: '库存总览' },
      { id: 'stock_in', label: '采购入库' },
      { id: 'stock_out', label: '商品出库' },
      { id: 'stock_check', label: '库存盘点' },
      { id: 'wine_recycle', label: '回收酒水' },
    ],
  },
  {
    id: 'report',
    title: '报表',
    items: [
      { id: 'rpt_biz', label: '营业报表' },
      { id: 'rpt_daily', label: '每日营业汇总' },
      { id: 'rpt_table', label: '桌台状况' },
      { id: 'rpt_goods', label: '商品状况' },
      { id: 'rpt_mkt', label: '营销业绩' },
      { id: 'rpt_staff', label: '点单业绩' },
      { id: 'rpt_promo', label: '促销报表' },
      { id: 'rpt_discount', label: '优惠汇总' },
      { id: 'rpt_order', label: '订单报表' },
      { id: 'rpt_gift', label: '员工赠送' },
      { id: 'credit_tabs', label: '挂账状况' },
    ],
  },
  {
    id: 'staff',
    title: '员工',
    items: [
      { id: 'staff_mgr', label: '员工管理' },
      { id: 'staff_apply', label: '员工审批' },
      { id: 'dept_mgr', label: '部门管理' },
      { id: 'role_mgr', label: '职位管理' },
      { id: 'comm_rule', label: '提成规则', ownerOnly: true },
    ],
  },
  {
    id: 'shop',
    title: '门店',
    items: [
      { id: 'shift_close', label: '交班对账' },
      { id: 'cash_expense', label: '记现金支出' },
      { id: 'my_approvals', label: '审批记录' },
      { id: 'audit_log', label: '风控验收' },
      { id: 'closing_poster', label: '打烊战报' },
      { id: 'shop_set', label: '门店设置' },
      { id: 'param_set', label: '参数设置', ownerOnly: true },
      { id: 'pay_way', label: '支付方式', ownerOnly: true },
      { id: 'sms_log', label: '短信记录' },
      { id: 'qr_order', label: '扫码点单' },
      { id: 'table_mgr', label: '桌台管理' },
      { id: 'out_dept', label: '出品部门' },
      { id: 'printer', label: '打印机设置' },
    ],
  },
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

const posCountMap = computed<Record<number, number>>(() => {
  const m: Record<number, number> = {}
  for (const s of staffs.value) {
    const pid = Number(s.positionId || 0)
    if (pid > 0) m[pid] = (m[pid] || 0) + 1
  }
  return m
})

const deptCountMap = computed<Record<number, number>>(() => {
  const m: Record<number, number> = {}
  for (const s of staffs.value) {
    const did = Number(s.deptId || 0)
    if (did > 0) m[did] = (m[did] || 0) + 1
  }
  return m
})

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

const batchEligibleStaffs = computed<StaffRow[]>(() => filteredStaffs.value.filter((x) => !x.owner && x.editable))
const isBasicProfileOnly = computed<boolean>(
  () => staffModalMode.value === 'edit' && !!editingStaff.value && !editingStaff.value.editable && !!editingStaff.value.basicProfileEditable,
)
const canSaveEditingStaff = computed<boolean>(
  () => staffModalMode.value === 'create' || !!(editingStaff.value && (editingStaff.value.editable || editingStaff.value.basicProfileEditable)),
)
const applyBatchEligible = computed<StaffApplyRow[]>(() => applyList.value.filter((ap) => ap.editable !== false))
const allApplyBatchSelected = computed<boolean>(() => {
  const all = applyBatchEligible.value
  return all.length > 0 && all.every((ap) => applyBatchIds.value.includes(ap.id))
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
const currentStaffPos = computed<PositionRow | null>(() => {
  const pid = staffForm.positionId || (editingStaff.value ? editingStaff.value.positionId : 0)
  if (!pid) return null
  return positions.value.find((p) => p.id === pid) || null
})
const myDeptScope = computed<number[] | null>(() => {
  if (me.owner) return null
  const ids = me.perms && me.perms.viewDeptIds
  return Array.isArray(ids) && ids.length > 0 ? ids.filter((x) => x > 0) : null
})
const myCatScope = computed<number[] | null>(() => {
  if (me.owner) return null
  const ids = me.perms && me.perms.viewCategoryIds
  return Array.isArray(ids) && ids.length > 0 ? ids.filter((x) => x > 0) : null
})
const selectableCats = computed(() => {
  if (!myCatScope.value) return cats.value
  const allow = new Set<number>(myCatScope.value)
  return cats.value.filter((c) => allow.has(c.id))
})
const viewDeptSummary = computed<string>(() => {
  if (!staffForm.viewDeptIds.length) return myDeptScope.value ? '请选择可见部门（受限范围）' : '默认（按职位/角色）'
  const names = depts.value.filter((d) => staffForm.viewDeptIds.includes(d.id)).map((d) => d.name)
  if (!names.length) return `已选 ${staffForm.viewDeptIds.length} 个部门`
  return names.length <= 2 ? names.join('、') : `${names.slice(0, 2).join('、')} 等 ${names.length} 项`
})
const viewCatSummary = computed<string>(() => {
  if (!staffForm.viewCategoryIds.length) return myCatScope.value ? '请至少选择 1 个可见分类' : '全部商品分类（默认）'
  const names = cats.value.filter((c) => staffForm.viewCategoryIds.includes(c.id)).map((c) => c.name)
  if (!names.length) return `已选 ${staffForm.viewCategoryIds.length} 个分类`
  return names.length <= 2 ? names.join('、') : `${names.slice(0, 2).join('、')} 等 ${names.length} 项`
})
const staffCreditCapFen = computed<number | null>(() => {
  const raw = staffForm.creditSignCapYuan.trim()
  if (!raw) return null
  const n = Number(raw)
  if (isNaN(n) || n <= 0) return null
  return Math.round(n * 100)
})
const staffCreditLeftFen = computed<number | null>(() => {
  if (!staffForm.creditSignEnabled || staffCreditCapFen.value == null) return null
  return Math.max(0, staffCreditCapFen.value - (staffForm.creditInFlight || 0))
})

// #14e 左分类右商品列表计算（员工与职位共用同一套纯函数）
function filterProds(catId: number, kw: string) {
  const q = kw.trim().toLowerCase()
  return products.value.filter((pr) => {
    if (catId > 0 && Number(pr.categoryId) !== catId) return false
    if (q && !(pr.name || '').toLowerCase().includes(q)) return false
    return true
  })
}
const staffGiftProds = computed(() => filterProds(staffGiftCatId.value, staffGiftKw.value))
const roleGiftProds = computed(() => filterProds(roleGiftCatId.value, roleGiftKw.value))
const catNameMap = computed<Record<number, string>>(() => {
  const m: Record<number, string> = {}
  for (const c of cats.value) m[Number(c.id)] = c.name
  return m
})

const activeProdIdSet = computed<Set<number>>(() => new Set<number>(products.value.map((x) => x.id)))
const staffStaleGiftCount = computed<number>(() => {
  if (!products.value.length) return 0
  return staffForm.giftProductIdsOverride.filter((id) => !activeProdIdSet.value.has(id)).length
})
const roleStaleGiftCount = computed<number>(() => {
  if (!products.value.length) return 0
  return roleForm.giftProductIds.filter((id) => !activeProdIdSet.value.has(id)).length
})
function pruneStaleGiftIds(target: 'staff' | 'role') {
  if (target === 'role' && !roleEditable.value) return
  if (target === 'staff') {
    staffForm.giftProductIdsOverride = staffForm.giftProductIdsOverride.filter((id) => activeProdIdSet.value.has(id))
  } else {
    roleForm.giftProductIds = roleForm.giftProductIds.filter((id) => activeProdIdSet.value.has(id))
  }
  toast('已清理失效商品')
}

function countSelectedInCat(selected: number[], catId: number): number {
  let n = 0
  for (const pr of products.value) {
    if ((catId === 0 || Number(pr.categoryId) === catId) && selected.includes(pr.id)) n++
  }
  return n
}

function selectAllCurrentGift(target: 'staff' | 'role') {
  const list = target === 'staff' ? staffGiftProds.value : roleGiftProds.value
  const cur = target === 'staff' ? staffForm.giftProductIdsOverride : roleForm.giftProductIds
  if (target === 'role' && !roleEditable.value) return
  const next = new Set<number>(cur)
  for (const pr of list) next.add(pr.id)
  if (target === 'staff') staffForm.giftProductIdsOverride = Array.from(next)
  else roleForm.giftProductIds = Array.from(next)
}

function clearCurrentGift(target: 'staff' | 'role') {
  const list = target === 'staff' ? staffGiftProds.value : roleGiftProds.value
  if (target === 'role' && !roleEditable.value) return
  const drop = new Set<number>(list.map((x) => x.id))
  if (target === 'staff') staffForm.giftProductIdsOverride = staffForm.giftProductIdsOverride.filter((id) => !drop.has(id))
  else roleForm.giftProductIds = roleForm.giftProductIds.filter((id) => !drop.has(id))
}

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

async function loadApplies(st: 0 | 2 = applyStatus.value) {
  if (!canApplyTab.value) return
  applyLoading.value = true
  try {
    const res = await getStaffApplyList(st)
    applyList.value = (res && res.list) || []
    applyPendingCount.value = Number((res && res.pendingCount) || 0)
    applyRejectedCount.value = Number((res && res.rejectedCount) || 0)
    if (applyBatchIds.value.length) {
      const valid = new Set<number>(applyList.value.filter((x) => x.editable !== false).map((x) => x.id))
      applyBatchIds.value = applyBatchIds.value.filter((id) => valid.has(id))
    }
  } catch (e: any) {
    toast((e && e.message) || '加载审批列表失败')
  } finally {
    applyLoading.value = false
  }
}

function switchApplyStatus(st: 0 | 2) {
  if (applyStatus.value === st) return
  applyStatus.value = st
  applyBatchIds.value = []
  loadApplies(st)
}

function toggleApplyBatchMode() {
  applyBatchMode.value = !applyBatchMode.value
  applyBatchIds.value = []
}

function onTapApplyCard(ap: StaffApplyRow) {
  if (applyBatchMode.value) {
    if (ap.editable === false) return toast('当前权限无法勾选该申请')
    if (applyBatchIds.value.includes(ap.id)) applyBatchIds.value = applyBatchIds.value.filter((x) => x !== ap.id)
    else applyBatchIds.value = [...applyBatchIds.value, ap.id]
    return
  }
  if (ap.status === 0) openApplyEdit(ap)
}

function toggleApplyBatchSelectAll() {
  if (allApplyBatchSelected.value) applyBatchIds.value = []
  else applyBatchIds.value = applyBatchEligible.value.map((x) => x.id)
}

async function onBatchApproveApplies() {
  if (saving.value) return
  if (!applyBatchIds.value.length) return toast('请至少勾选 1 条待审批申请')
  saving.value = true
  try {
    const res = await batchApproveStaffApply(applyBatchIds.value)
    applyBatchMode.value = false
    applyBatchIds.value = []
    if (res && ((res.succeeded && res.succeeded.length) || (res.failed && res.failed.length))) {
      batchApproveResultModal.value = res
    } else {
      toast('未处理任何申请')
    }
    loadAll().catch(() => {})
  } catch (e: any) {
    toast((e && e.message) || '批量审批失败')
  } finally {
    saving.value = false
  }
}

function openBatchRejectApplies() {
  if (!applyBatchIds.value.length) return toast('请至少勾选 1 条待审批申请')
  applyBatchRejectReason.value = ''
  applyBatchRejectOpen.value = true
}

async function onConfirmBatchRejectApplies() {
  if (saving.value || !applyBatchIds.value.length) return
  saving.value = true
  try {
    const res = await batchRejectStaffApply(applyBatchIds.value, applyBatchRejectReason.value.trim())
    applyBatchRejectOpen.value = false
    applyBatchMode.value = false
    applyBatchIds.value = []
    const okCnt = (res && res.succeeded ? res.succeeded.length : 0)
    const failCnt = (res && res.failed ? res.failed.length : 0)
    toast(failCnt > 0 ? `已拒绝 ${okCnt} 条，失败 ${failCnt} 条` : `已批量拒绝 ${okCnt} 条申请`)
    await loadApplies(applyStatus.value)
  } catch (e: any) {
    toast((e && e.message) || '批量拒绝失败')
  } finally {
    saving.value = false
  }
}

async function onBatchRestoreApplies() {
  if (saving.value) return
  if (!applyBatchIds.value.length) return toast('请至少勾选 1 条已拒绝申请')
  saving.value = true
  try {
    const res = await batchRestoreStaffApply(applyBatchIds.value)
    applyBatchMode.value = false
    applyBatchIds.value = []
    const okCnt = (res && res.succeeded ? res.succeeded.length : 0)
    const failCnt = (res && res.failed ? res.failed.length : 0)
    toast(failCnt > 0 ? `已恢复 ${okCnt} 条，失败 ${failCnt} 条` : `已批量恢复 ${okCnt} 条待审批`)
    await loadApplies(applyStatus.value)
  } catch (e: any) {
    toast((e && e.message) || '批量恢复失败')
  } finally {
    saving.value = false
  }
}

function copySingleBatchPwd(item: StaffApplyBatchApproveItem) {
  uni.setClipboardData({
    data: `${item.nickname}（工号 ${item.staffNo}）账号：${item.username}  初始密码：${item.initPassword}`,
    success: () => toast(`已复制「${item.nickname}」初始密码`),
  })
}

function copyAllBatchPwds() {
  const list = (batchApproveResultModal.value && batchApproveResultModal.value.succeeded) || []
  if (!list.length) return
  const txt = list.map((it) => `${it.nickname}（工号 ${it.staffNo}）账号：${it.username}  初始密码：${it.initPassword}`).join('\n')
  uni.setClipboardData({
    data: txt,
    success: () => toast(`已复制全部 ${list.length} 人初始密码`),
  })
}

const selectableApplyDepts = computed(() => {
  if (!myDeptScope.value) return depts.value
  const allow = new Set<number>(myDeptScope.value)
  // 展开受限主管可见部门子树
  let expanded = true
  while (expanded) {
    expanded = false
    for (const d of depts.value) {
      if (d.parentId && allow.has(d.parentId) && !allow.has(d.id)) {
        allow.add(d.id)
        expanded = true
      }
    }
  }
  const sub = depts.value.filter((d) => allow.has(d.id))
  return sub
})
const applyDeptLabels = computed(() => selectableApplyDepts.value.map((d) => d.name))
const applyDeptPickerIdx = computed(() => {
  const i = selectableApplyDepts.value.findIndex((d) => d.id === applyEditForm.deptId)
  return i >= 0 ? i : 0
})

const applyPosPickerIdx = computed(() => {
  const i = assignablePositions.value.findIndex((p) => p.id === applyEditForm.positionId)
  return i >= 0 ? i : 0
})

function openApplyEdit(row: StaffApplyRow) {
  if (row.status !== 0) return
  if (row.editable === false) {
    return toast('当前权限无法编辑该申请')
  }
  applyEditForm.id = row.id
  applyEditForm.nickname = row.nickname || ''
  applyEditForm.mobile = row.mobile || ''
  const availDepts = selectableApplyDepts.value
  const validDept = row.deptId && availDepts.some((d) => d.id === row.deptId) ? row.deptId : (availDepts[0] ? availDepts[0].id : 0)
  const availPos = assignablePositions.value
  const validPos = row.positionId && availPos.some((p) => p.id === row.positionId) ? row.positionId : (availPos[0] ? availPos[0].id : 0)
  applyEditForm.deptId = validDept
  applyEditForm.positionId = validPos
  applyEditOpen.value = true
}

function onApplyDeptPick(e: any) {
  const d = selectableApplyDepts.value[Number((e && e.detail && e.detail.value) || 0)]
  if (d) applyEditForm.deptId = d.id
}

function onApplyPosPick(e: any) {
  const p = assignablePositions.value[Number((e && e.detail && e.detail.value) || 0)]
  if (p) applyEditForm.positionId = p.id
}

async function onSaveApplyEdit() {
  if (saving.value) return
  const name = applyEditForm.nickname.trim()
  if (!name || name.length > 20) return toast('请填 1~20 字姓名')
  const mob = applyEditForm.mobile.trim()
  if (!/^1\d{10}$/.test(mob)) return toast('请填 11 位有效手机号')
  saving.value = true
  try {
    await updateStaffApply({
      id: applyEditForm.id,
      nickname: name,
      mobile: mob,
      deptId: applyEditForm.deptId || null,
      positionId: applyEditForm.positionId || null,
    })
    applyEditOpen.value = false
    toast('申请信息已更新')
    await loadApplies(0)
  } catch (e: any) {
    toast((e && e.message) || '保存失败')
  } finally {
    saving.value = false
  }
}

async function onApproveApply(row: StaffApplyRow) {
  if (saving.value) return
  if (row.editable === false) return toast('当前权限无法审批该申请')
  if (!row.positionId) {
    toast('请先点卡片为该员工指定职位后再通过')
    openApplyEdit(row)
    return
  }
  saving.value = true
  try {
    const res = await approveStaffApply(row.id)
    // L3 P1-3：先弹出一次性随机初始密码，再异步刷新列表，避免弱网刷新失败吞没不可复现的初密
    if (res && res.initPassword) {
      initPwdModal.value = { username: res.username || res.mobile || '', staffNo: res.staffNo, pwd: res.initPassword, nickname: row.nickname }
    } else {
      toast(`已通过「${row.nickname}」入职（工号 ${res.staffNo}）`)
    }
    loadAll().catch(() => {})
  } catch (e: any) {
    toast((e && e.message) || '审批通过失败')
  } finally {
    saving.value = false
  }
}

function openRejectApply(row: StaffApplyRow) {
  if (row.editable === false) return toast('当前权限无法审批该申请')
  applyRejectTarget.value = row
  applyRejectReason.value = ''
  applyRejectOpen.value = true
}

async function onConfirmRejectApply() {
  if (saving.value || !applyRejectTarget.value) return
  saving.value = true
  try {
    await rejectStaffApply(applyRejectTarget.value.id, applyRejectReason.value.trim())
    applyRejectOpen.value = false
    toast('已拒绝该入职申请')
    await loadApplies(applyStatus.value)
  } catch (e: any) {
    toast((e && e.message) || '操作失败')
  } finally {
    saving.value = false
  }
}

async function onRestoreApply(row: StaffApplyRow) {
  if (saving.value) return
  if (row.editable === false) return toast('当前权限无法恢复该申请')
  saving.value = true
  try {
    await restoreStaffApply(row.id)
    toast('已恢复至待审批列表')
    await loadApplies(applyStatus.value)
  } catch (e: any) {
    toast((e && e.message) || '恢复失败')
  } finally {
    saving.value = false
  }
}

function ensurePermittedTab() {
  if (activeTab.value === 'staff' && !canStaffTab.value) {
    if (canRoleTab.value) activeTab.value = 'roles'
    else if (canApplyTab.value) activeTab.value = 'apply'
  } else if (activeTab.value === 'roles' && !canRoleTab.value) {
    if (canStaffTab.value) activeTab.value = 'staff'
    else if (canApplyTab.value) activeTab.value = 'apply'
  } else if (activeTab.value === 'apply' && !canApplyTab.value) {
    if (canStaffTab.value) activeTab.value = 'staff'
    else if (canRoleTab.value) activeTab.value = 'roles'
  }
}

let loadAllInflight: Promise<void> | null = null
async function loadAll() {
  if (loadAllInflight) return loadAllInflight
  loadAllInflight = (async () => {
    // 1.6.0 #10：冷进页/刷新场景先确保 me 与权限已拉齐，防止 canApplyTab 误判为 false 导致审批页空白
    if (!me.loaded) {
      try {
        await loadMe()
      } catch (e: any) {
        toast((e && e.message) || '获取账号权限失败，请稍后重试')
        return
      }
    }
    ensurePermittedTab()
    loading.value = true
    try {
      if (canStaffTab.value || canRoleTab.value) {
        let applyErr: any = null
        const [dList, sList, pList, cList, aResp] = await Promise.all([
          getDeptList(),
          // 1.6.0 #10：严格按 canStaffTab 隔离 getStaffList，避免仅含 role_mgr+staff_apply 的审批员 403 连坐清空审批列表
          canStaffTab.value ? getStaffList() : Promise.resolve([] as StaffRow[]),
          getPositionList(),
          getSimpleCategories().catch(() => cats.value),
          canApplyTab.value
            ? getStaffApplyList(applyStatus.value).catch((err) => { applyErr = err; return null })
            : Promise.resolve(null),
        ])
        depts.value = dList || []
        staffs.value = sList || []
        positions.value = pList || []
        cats.value = cList || []
        if (aResp) {
          applyList.value = aResp.list || []
          applyPendingCount.value = Number(aResp.pendingCount || 0)
          applyRejectedCount.value = Number(aResp.rejectedCount || 0)
        } else if (applyErr && activeTab.value === 'apply') {
          toast((applyErr && applyErr.message) || '加载员工审批失败')
        }
      } else if (canApplyTab.value) {
        // 1.4.0 #17/#19：仅含 staff_apply 权限的审批员只拉 /apply/options 与 /apply/list，0 越权 403 请求
        const [opts, aResp] = await Promise.all([
          getStaffApplyOptions().catch(() => ({ depts: [], positions: [] })),
          getStaffApplyList(applyStatus.value),
        ])
        depts.value = ((opts && opts.depts) || []).map((d) => ({
          id: d.id, name: d.name, parentId: 0, sort: 0, canBook: false, commissionEnabled: false,
        }))
        positions.value = ((opts && opts.positions) || []).map((p) => ({
          id: p.id, name: p.name, canVoid: false, canGift: false, giftLimited: false, giftCap: null,
          discountFloor: 100, canRefund: false, canShift: false, canCash: true,
          canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
          canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
          editable: false, assignable: true,
        }))
        staffs.value = []
        applyList.value = (aResp && aResp.list) || []
        applyPendingCount.value = Number((aResp && aResp.pendingCount) || 0)
        applyRejectedCount.value = Number((aResp && aResp.rejectedCount) || 0)
      }
      // 刷新后若原选中的职位/部门已删除，自动回落到「全部」
      if (railId.value > 0) {
        const exists = railMode.value === 'pos'
          ? positions.value.some((p) => p.id === railId.value)
          : depts.value.some((d) => d.id === railId.value)
        if (!exists) railId.value = 0
      }
      // 刷新后剔除已不可编辑或已删除的勾选 ID
      if (batchIds.value.length) {
        const eligible = new Set<number>(staffs.value.filter((x) => !x.owner && x.editable).map((x) => x.userId))
        batchIds.value = batchIds.value.filter((id) => eligible.has(id))
      }
      if (applyBatchIds.value.length) {
        const validApply = new Set<number>(applyList.value.filter((x) => x.editable !== false).map((x) => x.id))
        applyBatchIds.value = applyBatchIds.value.filter((id) => validApply.has(id))
      }
    } catch (e: any) {
      toast((e && e.message) || '加载员工数据失败')
    } finally {
      loading.value = false
    }
  })()
  try {
    await loadAllInflight
  } finally {
    loadAllInflight = null
  }
}

async function ensureGiftCatalog(force = false) {
  if (!force && products.value.length && cats.value.length) return
  if (giftCatalogInflight) return giftCatalogInflight
  giftCatalogLoading.value = true
  giftCatalogError.value = ''
  giftCatalogInflight = (async () => {
    try {
      const [cList, pList] = await Promise.all([
        !force && cats.value.length ? Promise.resolve(cats.value) : getSimpleCategories(),
        !force && products.value.length ? Promise.resolve(products.value) : getSimpleProducts(),
      ])
      cats.value = cList || []
      products.value = (pList || []).filter((x) => x.status === 0)
    } catch (e: any) {
      giftCatalogError.value = (e && e.message) || '加载失败'
      toast((e && e.message) || '加载分类与商品失败')
    } finally {
      giftCatalogLoading.value = false
      giftCatalogInflight = null
    }
  })()
  return giftCatalogInflight
}

function onSearchStaffInput(e: any) {
  searchQ.value = val(e)
  if (batchMode.value) batchIds.value = []
}

function selectRailMode(mode: 'pos' | 'dept') {
  if (railMode.value === mode && railId.value === 0) return
  railMode.value = mode
  railId.value = 0
  if (batchMode.value) batchIds.value = []
}

function selectRailId(id: number) {
  if (railId.value === id) return
  railId.value = id
  if (batchMode.value) batchIds.value = []
}

function isBatchEligible(s: StaffRow): boolean {
  return !s.owner && s.editable
}

function toggleBatchMode() {
  batchMode.value = !batchMode.value
  batchIds.value = []
}

function onTapStaffCard(s: StaffRow) {
  if (batchMode.value) {
    if (!isBatchEligible(s)) {
      toast(s.owner ? '店主账号不参与批量赠额' : '当前无权修改该员工')
      return
    }
    if (batchIds.value.includes(s.userId)) batchIds.value = batchIds.value.filter((x) => x !== s.userId)
    else batchIds.value = [...batchIds.value, s.userId]
    return
  }
  openEditStaff(s)
}

const allBatchSelected = computed<boolean>(() => {
  const all = batchEligibleStaffs.value
  return all.length > 0 && all.every((x) => batchIds.value.includes(x.userId))
})

function selectAllBatchEligible() {
  const all = batchEligibleStaffs.value.map((x) => x.userId)
  if (allBatchSelected.value) batchIds.value = []
  else batchIds.value = all
}

function openBatchCapInput() {
  if (!batchIds.value.length) return toast('请先勾选员工')
  batchCapYuan.value = ''
  batchModalOpen.value = true
}

function onBatchFollowPos() {
  if (!batchIds.value.length || saving.value) return toast('请先勾选员工')
  uni.showModal({
    title: '恢复随岗额度',
    content: `将已选 ${batchIds.value.length} 名员工恢复为跟随职位月度赠额？`,
    confirmText: '确认恢复',
    cancelText: '取消',
    success: async (res) => {
      if (!res.confirm || saving.value) return
      saving.value = true
      try {
        const cnt = await batchSetStaffGiftCap({ userIds: batchIds.value, followPosition: true })
        toast(`已恢复 ${cnt} 人随岗额度`)
        batchMode.value = false
        batchIds.value = []
        await loadAll()
      } catch (e: any) {
        toast((e && e.message) || '操作失败')
      } finally {
        saving.value = false
      }
    },
  })
}

async function onSubmitBatchGiftCap() {
  if (saving.value) return
  if (!batchIds.value.length) return toast('请至少勾选 1 名员工')
  let capFen: number | null = null
  if (batchCapYuan.value.trim() !== '') {
    const n = Number(batchCapYuan.value)
    capFen = Math.round(n * 100)
    if (isNaN(n) || capFen < 1 || capFen > 100000000) return toast('月度赠额须在 0.01~1000000 元之间，或留空表示不限')
  }
  saving.value = true
  try {
    const cnt = await batchSetStaffGiftCap({
      userIds: batchIds.value,
      monthlyGiftCap: capFen,
      followPosition: false,
    })
    batchModalOpen.value = false
    batchMode.value = false
    batchIds.value = []
    toast(`已更新 ${cnt} 名员工月度赠额`)
    await loadAll()
  } catch (e: any) {
    toast((e && e.message) || '批量设置失败')
  } finally {
    saving.value = false
  }
}

function openCreateStaff() {
  staffModalMode.value = 'create'
  staffModalTab.value = 'profile'
  viewDeptOpen.value = false
  viewCatOpen.value = false
  staffGiftCatId.value = 0
  staffGiftKw.value = ''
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
  // Helium P1-2：受限店长新建员工默认继承本人可见部门/分类范围，避免默认 [] 撞后端防越权拦截
  staffForm.viewDeptIds = myDeptScope.value ? [...myDeptScope.value] : []
  staffForm.viewCategoryIds = myCatScope.value ? [...myCatScope.value] : []
  staffForm.useCustomGiftProducts = false
  staffForm.giftProductIdsOverride = []
  staffForm.customGiftCap = false
  staffForm.monthlyCapYuan = ''
  staffForm.creditSignEnabled = false
  staffForm.creditSignCapYuan = ''
  staffForm.creditInFlight = 0
  staffModalOpen.value = true
}

function openEditStaff(s: StaffRow) {
  staffModalMode.value = 'edit'
  staffModalTab.value = 'profile'
  viewDeptOpen.value = false
  viewCatOpen.value = false
  staffGiftCatId.value = 0
  staffGiftKw.value = ''
  editingStaff.value = s
  staffForm.nickname = s.nickname || ''
  staffForm.username = s.username || ''
  staffForm.mobile = s.mobile || ''
  staffForm.password = ''
  staffForm.positionId = s.positionId || 0
  staffForm.deptId = s.deptId || (s.basicProfileEditable && !s.editable ? 0 : (depts.value[0] ? depts.value[0].id : 0))
  staffForm.staffNo = s.staffNo || ''
  staffForm.viewDeptIds = Array.isArray(s.viewDeptIds) ? [...s.viewDeptIds] : []
  staffForm.viewCategoryIds = Array.isArray(s.viewCategoryIds) ? [...s.viewCategoryIds] : []
  staffForm.useCustomGiftProducts = Array.isArray(s.giftProductIdsOverride)
  staffForm.giftProductIdsOverride = Array.isArray(s.giftProductIdsOverride) ? [...s.giftProductIdsOverride] : []
  staffForm.customGiftCap = !!s.customGiftCap
  staffForm.monthlyCapYuan = s.monthlyGiftCap != null ? String(Math.round(s.monthlyGiftCap) / 100) : ''
  staffForm.creditSignEnabled = !!s.creditSignEnabled
  staffForm.creditSignCapYuan = s.creditSignCap != null ? String(Math.round(s.creditSignCap) / 100) : ''
  staffForm.creditInFlight = Number(s.creditInFlight || 0)
  opLogs.value = []
  if (staffForm.useCustomGiftProducts) ensureGiftCatalog()
  staffModalOpen.value = true
}

function onToggleCustomGift() {
  staffForm.useCustomGiftProducts = !staffForm.useCustomGiftProducts
  if (staffForm.useCustomGiftProducts) ensureGiftCatalog()
}

function onToggleRoleGiftAll() {
  if (!roleEditable.value) return
  roleForm.giftAllAllowed = !roleForm.giftAllAllowed
  if (!roleForm.giftAllAllowed) ensureGiftCatalog()
}

function setRoleFloor(v: number) {
  if (!roleEditable.value) return
  roleForm.discountFloor = v
}

function toggleRoleFlag(key: 'monthlyLimited' | 'giftLimited' | 'canSeeSales' | 'canSeeBooks' | 'canVoid' | 'canGift' | 'canRefund' | 'canCash' | 'canShift' | 'canStoreWineDirect' | 'canViewAllWine' | 'canAdmin' | 'canPromo') {
  if (!roleEditable.value) return
  roleForm[key] = !roleForm[key]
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

function isTablePermOn(item: TablePermItem): boolean {
  return item.source === 'base' ? !!(roleForm as any)[item.key] : !!(roleForm.ext as any)[item.key]
}

function toggleTablePerm(item: TablePermItem) {
  if (!roleEditable.value) return
  if (item.source === 'base') (roleForm as any)[item.key] = !(roleForm as any)[item.key]
  else (roleForm.ext as any)[item.key] = !(roleForm.ext as any)[item.key]
}

function myWbAllowList(): string[] | null {
  if (me.readOnly) return []
  return !me.owner && me.perms && me.perms.extPerms && Array.isArray(me.perms.extPerms.workbenchModules)
    ? me.perms.extPerms.workbenchModules
    : null
}

/** 根据当前操作者权限解析「商品状况」写入 token，保证与后端 BarPermService.within() 老键精确比对零冲突 */
function goodsModTokenForMe(): string {
  const myWb = myWbAllowList()
  if (!myWb || myWb.includes('rpt_goods')) return 'rpt_goods'
  if (myWb.includes('rpt_sales')) return 'rpt_sales'
  if (myWb.includes('rpt_output')) return 'rpt_output'
  return 'rpt_goods'
}

/** 归一化工作台模块数组：剔除已迁出目录的 open_gift 与 OWNER-only 高危项，并将老键 rpt_sales/rpt_output 与 rpt_goods 按操作者权限无损对齐去重 */
function normalizeWbModsForMe(raw: string[]): string[] {
  const goodsTok = goodsModTokenForMe()
  const out: string[] = []
  const seen = new Set<string>()
  for (const rawId of raw) {
    if (!rawId || rawId === 'open_gift' || OWNER_ONLY_WB_SET.has(rawId)) continue
    const id = (rawId === 'rpt_sales' || rawId === 'rpt_output' || rawId === 'rpt_goods') ? goodsTok : rawId
    if (seen.has(id)) continue
    seen.add(id)
    out.push(id)
  }
  return out
}

function isWbModOn(id: string): boolean {
  if (OWNER_ONLY_WB_SET.has(id)) return false
  const mods = roleForm.ext.workbenchModules
  if (mods.includes(id)) return true
  if (id === 'rpt_goods') return mods.includes('rpt_sales') || mods.includes('rpt_output')
  return false
}

const selectedWbModCount = computed<number>(() => {
  const seen = new Set<string>()
  for (const wg of WB_MOD_GROUPS) {
    for (const it of wg.items) {
      if (!it.ownerOnly && isWbModOn(it.id)) seen.add(it.id)
    }
  }
  return seen.size
})

function countWbGroupOn(items: { id: string; ownerOnly?: boolean }[]): number {
  return items.filter((it) => !it.ownerOnly && isWbModOn(it.id)).length
}

function countWbGroupAssignable(items: { id: string; ownerOnly?: boolean }[]): number {
  return items.filter((it) => !it.ownerOnly).length
}

function canGrantWbMod(id: string): boolean {
  if (OWNER_ONLY_WB_SET.has(id)) return false
  if (me.owner) return true
  if (me.readOnly) return false
  const myWb = myWbAllowList()
  if (myWb !== null) {
    if (id === 'rpt_goods') return myWb.includes('rpt_goods') || myWb.includes('rpt_sales') || myWb.includes('rpt_output')
    return myWb.includes(id)
  }
  if (id === 'wb_leak_check') return !!me.perms.canSeeSales
  return true
}

function setWbGroupAll(items: { id: string; ownerOnly?: boolean }[], on: boolean) {
  if (!roleEditable.value) return
  const ids = items.filter((x) => !x.ownerOnly && (!on || canGrantWbMod(x.id))).map((x) => x.id)
  if (on) {
    const goodsTok = goodsModTokenForMe()
    const next = roleForm.ext.workbenchModules.slice()
    for (const id of ids) next.push(id === 'rpt_goods' ? goodsTok : id)
    roleForm.ext.workbenchModules = normalizeWbModsForMe(next)
  } else {
    const drop = new Set<string>(ids)
    if (drop.has('rpt_goods')) {
      drop.add('rpt_sales')
      drop.add('rpt_output')
    }
    roleForm.ext.workbenchModules = normalizeWbModsForMe(roleForm.ext.workbenchModules.filter((id) => !drop.has(id)))
  }
}

async function switchStaffTab(t: 'profile' | 'gift' | 'logs') {
  staffModalTab.value = t
  if (t === 'gift' && staffForm.useCustomGiftProducts) {
    ensureGiftCatalog()
  }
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

function toggleViewCat(id: number) {
  const idx = staffForm.viewCategoryIds.indexOf(id)
  if (idx >= 0) staffForm.viewCategoryIds = staffForm.viewCategoryIds.filter((x) => x !== id)
  else staffForm.viewCategoryIds = [...staffForm.viewCategoryIds, id]
}

function toggleStaffGiftProd(id: number) {
  const idx = staffForm.giftProductIdsOverride.indexOf(id)
  if (idx >= 0) staffForm.giftProductIdsOverride = staffForm.giftProductIdsOverride.filter((x) => x !== id)
  else staffForm.giftProductIdsOverride = [...staffForm.giftProductIdsOverride, id]
}

function toggleRoleGiftProd(id: number) {
  if (!roleEditable.value) return
  const idx = roleForm.giftProductIds.indexOf(id)
  if (idx >= 0) roleForm.giftProductIds = roleForm.giftProductIds.filter((x) => x !== id)
  else roleForm.giftProductIds = [...roleForm.giftProductIds, id]
}

function onPosPick(e: any) {
  const p = assignablePositions.value[Number((e && e.detail && e.detail.value) || 0)]
  if (p) staffForm.positionId = p.id
}

function onDeptPick(e: any) {
  const d = depts.value[Number((e && e.detail && e.detail.value) || 0)]
  if (d) staffForm.deptId = d.id
}

function confirmEmptySave(content: string): Promise<boolean> {
  return new Promise((resolve) => {
    uni.showModal({
      title: '空名单确认',
      content,
      confirmText: '仍要保存',
      cancelText: '取消',
      success: (res) => resolve(!!res.confirm),
      fail: () => resolve(false),
    })
  })
}

async function onSaveStaff() {
  if (saving.value) return
  const name = staffForm.nickname.trim()
  if (!name) return toast('请填写员工姓名')
  // 1.4.0 #19 (K5 + Helium P0-5)：非店主编辑平级/上级非店主员工时，严格仅提交纯基础档案白名单（姓名/工号/部门）
  if (isBasicProfileOnly.value && editingStaff.value) {
    saving.value = true
    try {
      await updateStaffV2({
        userId: editingStaff.value.userId,
        nickname: name,
        deptId: staffForm.deptId || undefined,
        staffNo: staffForm.staffNo.trim() || undefined,
      })
      staffModalOpen.value = false
      toast('基础档案已更新')
      await loadAll()
    } catch (e: any) {
      toast((e && e.message) || '保存失败')
    } finally {
      saving.value = false
    }
    return
  }
  const mob = staffForm.mobile.trim()
  if (staffModalMode.value === 'create' && !/^1\d{10}$/.test(mob)) return toast('新建员工必须填写 11 位手机号')
  let capFen: number | null = null
  if (staffForm.customGiftCap && staffForm.monthlyCapYuan.trim() !== '') {
    const n = Number(staffForm.monthlyCapYuan)
    capFen = Math.round(n * 100)
    if (isNaN(n) || capFen < 1 || capFen > 100000000) return toast('个人月度赠额须在 0.01~1000000 元之间')
  }
  const isOwnerEdit = !!(staffModalMode.value === 'edit' && editingStaff.value && editingStaff.value.owner)
  if (!isOwnerEdit && myCatScope.value && staffForm.viewCategoryIds.length === 0) {
    return toast('请至少选择 1 个可查看的商品分类')
  }
  let creditCapFen: number | null = null
  if (!isOwnerEdit && staffForm.creditSignEnabled) {
    const rawCredit = staffForm.creditSignCapYuan.trim()
    if (!rawCredit) return toast('开启挂账签单须填写挂账额度（0.01~1000000 元）')
    const n = Number(rawCredit)
    creditCapFen = Math.round(n * 100)
    if (isNaN(n) || creditCapFen < 1 || creditCapFen > 100000000) return toast('挂账额度须在 0.01~1000000 元之间')
  }
  if (staffForm.useCustomGiftProducts && staffForm.giftProductIdsOverride.length === 0) {
    const ok = await confirmEmptySave('已开启员工级可赠商品限制但未勾选任何商品，保存后将禁止该员工赠送任何酒水。确认仍要保存？')
    if (!ok) return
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
        viewCategoryIds: staffForm.viewCategoryIds,
        giftProductIdsOverride: staffForm.useCustomGiftProducts ? staffForm.giftProductIdsOverride : null,
        monthlyGiftCap: staffForm.customGiftCap ? capFen : null,
        customGiftCap: staffForm.customGiftCap,
        creditSignEnabled: staffForm.creditSignEnabled,
        creditSignCap: creditCapFen,
      })
      staffModalOpen.value = false
      // L3 P2-4：先弹出一次性初始密码再刷列表，防弱网刷新失败吞没初密
      if (res && res.initPassword) {
        initPwdModal.value = { username: res.username || '', staffNo: res.staffNo, pwd: res.initPassword, nickname: name }
      } else {
        toast('员工已创建，工号 ' + (res && res.staffNo ? res.staffNo : ''))
      }
      loadAll().catch(() => {})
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
        viewCategoryIdsProvided: !editingStaff.value.owner,
        viewCategoryIds: staffForm.viewCategoryIds,
        giftOverrideProvided: true,
        giftProductIdsOverride: staffForm.useCustomGiftProducts ? staffForm.giftProductIdsOverride : null,
        monthlyCapProvided: !editingStaff.value.owner,
        monthlyGiftCap: staffForm.customGiftCap ? capFen : null,
        customGiftCap: staffForm.customGiftCap,
        creditSignProvided: !editingStaff.value.owner,
        creditSignEnabled: staffForm.creditSignEnabled,
        creditSignCap: creditCapFen,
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

// 职位 6 大区权限矩阵编辑
function openCreateRole() {
  roleEditingId.value = null
  roleEditable.value = true
  roleSection.value = 'base'
  roleGiftCatId.value = 0
  roleGiftKw.value = ''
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
    tableVerifyCoupon: true, tableTopup: true, tableWineStore: true, tableWineStoreOther: false, tableWineTake: true,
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
  roleSection.value = 'base'
  roleGiftCatId.value = 0
  roleGiftKw.value = ''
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
    tableWineStoreOther: !!ex.tableWineStoreOther,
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
    workbenchModules: Array.isArray(ex.workbenchModules) ? normalizeWbModsForMe(ex.workbenchModules) : [],
    approveVoid: ex.approveVoid != null ? !!ex.approveVoid : !!p.canVoid,
    approveSwap: ex.approveSwap != null ? !!ex.approveSwap : !!p.canVoid,
    approveOverGift: ex.approveOverGift != null ? !!ex.approveOverGift : !!p.canAdmin,
    approveWine: ex.approveWine != null ? !!ex.approveWine : !!p.canAuditWine,
    approveViewLogs: ex.approveViewLogs !== false,
    approveStock: !!ex.approveStock,
    approveRecycle: ex.approveRecycle != null ? !!ex.approveRecycle : !!p.canAdmin,
  })
  if (!roleForm.giftAllAllowed) ensureGiftCatalog()
  roleModalOpen.value = true
}

function toggleWbMod(id: string, label?: string) {
  if (!roleEditable.value) return
  if (OWNER_ONLY_WB_SET.has(id)) {
    toast(`「${label || id}」仅限店主使用，不可授予其他职位`)
    return
  }
  if (isWbModOn(id)) {
    const drop = new Set<string>([id])
    if (id === 'rpt_goods') {
      drop.add('rpt_sales')
      drop.add('rpt_output')
    }
    roleForm.ext.workbenchModules = normalizeWbModsForMe(roleForm.ext.workbenchModules.filter((x) => !drop.has(x)))
  } else {
    if (!canGrantWbMod(id)) {
      toast(`当前账号无权授出「${label || id}」`)
      return
    }
    const addId = id === 'rpt_goods' ? goodsModTokenForMe() : id
    roleForm.ext.workbenchModules = normalizeWbModsForMe([...roleForm.ext.workbenchModules, addId])
    if (id === 'shift_close' && !roleForm.canShift) {
      toast('已勾选「交班对账」，需同步在「桌台 → 结账」开启交班对账权才会生效')
    } else if (id === 'cash_expense' && !roleForm.canCash) {
      toast('已勾选「记现金支出」，需同步在「桌台 → 结账」开启经手现金权才会生效')
    }
  }
}

async function onSaveRole() {
  if (saving.value || !roleEditable.value) return
  const nm = roleForm.name.trim()
  if (!nm) return toast('请填写职位名称')
  let shiftCap: number | null = null
  if (roleForm.giftLimited) {
    const n = Number(roleForm.giftCapYuan)
    shiftCap = Math.round(n * 100)
    if (isNaN(n) || shiftCap < 1 || shiftCap > 100000000) return toast('每班赠送上限须在 0.01~1000000 元之间')
  }
  let monthCap: number | null = null
  if (roleForm.monthlyLimited) {
    const n = Number(roleForm.monthlyCapYuan)
    monthCap = Math.round(n * 100)
    if (isNaN(n) || monthCap < 1 || monthCap > 100000000) return toast('月度赠送额度须在 0.01~1000000 元之间')
  }
  if (!roleForm.giftAllAllowed && roleForm.giftProductIds.length === 0) {
    const ok = await confirmEmptySave('已关闭「不限可赠送商品」但未勾选任何商品，保存后将禁止该职位赠送任何酒水。确认仍要保存？')
    if (!ok) return
  }
  if (roleForm.ext.workbenchLimitOn && roleForm.ext.workbenchModules.length === 0) {
    const ok = await confirmEmptySave('已开启工作台模块白名单但未勾选任何模块，保存后该职位工作台将为空白。确认仍要保存？')
    if (!ok) return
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
    tableWineStoreOther: roleForm.ext.tableWineStoreOther,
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
    workbenchModules: roleForm.ext.workbenchLimitOn ? normalizeWbModsForMe(roleForm.ext.workbenchModules) : null,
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
    const wasEditing = Number(roleEditingId.value || 0) > 0
    let pid = roleEditingId.value
    if (pid) {
      await updatePosition(body)
    } else {
      pid = await createPosition(body)
      if (pid) roleEditingId.value = pid
    }
    if (pid && !roleForm.giftAllAllowed) {
      await savePositionGiftProducts(pid, roleForm.giftProductIds)
    } else if (pid && wasEditing) {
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
  else if (opts && opts.tab === 'apply') activeTab.value = 'apply'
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
          <text class="st-title">{{ !canStaffTab && !canRoleTab && canApplyTab ? '员工入职审批' : '员工与职位管理' }}</text>
          <text v-if="canStaffTab || canRoleTab" class="st-sub">{{ staffs.length }} 人 · {{ depts.length }} 部门 · {{ positions.length }} 职位</text>
          <text v-else class="st-sub">待审批 {{ applyPendingCount }} 条 · 已拒绝 {{ applyRejectedCount }} 条</text>
        </view>
      </view>
      <view v-if="canDeptTree" class="st-head-r" @click="openDeptPage">部门树 ›</view>
    </view>

    <!-- 员工 / 职位 / 审批 切换（严格按权限显示 Tab） -->
    <view class="st-tabs">
      <view v-if="canStaffTab" class="st-tab" :class="activeTab === 'staff' ? 'st-tab-on' : ''" data-qa="staff-tab-list" @click="applyBatchMode = false; activeTab = 'staff'">员工管理</view>
      <view v-if="canRoleTab" class="st-tab" :class="activeTab === 'roles' ? 'st-tab-on' : ''" data-qa="staff-tab-roles" @click="batchMode = false; applyBatchMode = false; activeTab = 'roles'">职位权限</view>
      <view v-if="canApplyTab" class="st-tab st-tab-badge-wrap" :class="activeTab === 'apply' ? 'st-tab-on' : ''" data-qa="staff-tab-apply" @click="batchMode = false; activeTab = 'apply'; loadApplies(applyStatus)">
        <text>员工审批</text>
        <text v-if="applyPendingCount > 0" class="st-tab-badge st-mono" data-qa="staff-apply-badge">{{ applyPendingCount > 99 ? '99+' : applyPendingCount }}</text>
      </view>
    </view>

    <!-- Tab 1：员工管理 -->
    <template v-if="activeTab === 'staff'">
      <view class="st-toolbar">
        <input class="st-search" :value="searchQ" placeholder="搜姓名 / 工号 / 手机号…" placeholder-style="color:#5B6172" @input="onSearchStaffInput" />
        <view class="st-mini-btn" :class="batchMode ? 'st-mini-on' : ''" data-qa="staff-batch-toggle" @click="toggleBatchMode">{{ batchMode ? '退出勾选' : '批量月额度' }}</view>
        <view v-if="!batchMode" class="st-mini-red" @click="openCreateStaff">+ 新增</view>
      </view>

      <!-- v1.3.0 #1：左侧竖列导轨（按职位 | 按部门 + 全部 + 明细） + 右侧员工卡片区 -->
      <view class="st-split" data-qa="staff-split">
        <!-- 左侧导轨（92px，适配 375px 窄屏） -->
        <view class="st-rail" data-qa="staff-rail">
          <view class="st-rail-seg">
            <view class="st-rail-seg-in">
              <view
                class="st-rail-seg-btn"
                :class="railMode === 'pos' ? 'st-rail-seg-on' : ''"
                data-qa="staff-filter-pos"
                @click="selectRailMode('pos')"
              >按职位</view>
              <view
                class="st-rail-seg-btn"
                :class="railMode === 'dept' ? 'st-rail-seg-on' : ''"
                data-qa="staff-filter-dept"
                @click="selectRailMode('dept')"
              >按部门</view>
            </view>
          </view>
          <scroll-view scroll-y enhanced :show-scrollbar="false" class="st-rail-scroll" style="height:0;min-height:0;">
            <view class="st-rail-list">
              <view
                class="st-rail-item"
                :class="railId === 0 ? 'st-rail-item-on' : ''"
                data-qa="staff-filter-all"
                @click="selectRailId(0)"
              >
                <text class="st-rail-name">全部</text>
                <text class="st-rail-cnt st-mono">{{ staffs.length }}</text>
              </view>
              <template v-if="railMode === 'pos'">
                <view
                  v-for="p in positions"
                  :key="'fp-' + p.id"
                  class="st-rail-item"
                  :class="railId === p.id ? 'st-rail-item-on' : ''"
                  :data-qa="'staff-rail-pos-' + p.id"
                  @click="selectRailId(p.id)"
                >
                  <text class="st-rail-name">{{ p.name }}</text>
                  <text class="st-rail-cnt st-mono">{{ posCountMap[p.id] || 0 }}</text>
                </view>
              </template>
              <template v-else>
                <view
                  v-for="d in depts"
                  :key="'fd-' + d.id"
                  class="st-rail-item"
                  :class="railId === d.id ? 'st-rail-item-on' : ''"
                  :data-qa="'staff-rail-dept-' + d.id"
                  @click="selectRailId(d.id)"
                >
                  <text class="st-rail-name">{{ d.name }}</text>
                  <text class="st-rail-cnt st-mono">{{ deptCountMap[d.id] || 0 }}</text>
                </view>
              </template>
            </view>
          </scroll-view>
        </view>

        <!-- 右侧员工卡片列表（完整兼容批量勾选月额度模式与搜索框） -->
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="st-main" style="height:100%;min-height:0;">
          <view class="st-card-list">
            <view v-if="loading" class="st-empty">加载中…</view>
            <view v-else-if="!filteredStaffs.length" class="st-empty">该筛选下暂无员工</view>
            <view
              v-for="s in filteredStaffs"
              :key="s.userId"
              class="st-card"
              :class="[s.status !== 0 ? 'st-card-off' : '', batchMode && batchIds.includes(s.userId) ? 'st-card-sel' : '']"
              @click="onTapStaffCard(s)"
            >
              <view class="st-card-row">
                <!-- #14b：批量多选勾选框 -->
                <view v-if="batchMode" class="st-chk" :class="[!isBatchEligible(s) ? 'st-chk-dis' : '', batchIds.includes(s.userId) ? 'st-chk-on' : '']">
                  <text v-if="batchIds.includes(s.userId)" class="st-chk-mark">✓</text>
                </view>
                <view class="st-card-body">
                  <view class="st-card-top">
                    <view class="st-name-row">
                      <text v-if="s.staffNo" class="st-no st-mono">#{{ s.staffNo }}</text>
                      <text class="st-name">{{ s.nickname }}</text>
                      <text v-if="s.owner" class="st-owner-tag">店主</text>
                      <text v-else-if="s.status !== 0" class="st-off-tag">已停用</text>
                      <text v-else-if="!s.editable && s.basicProfileEditable" class="st-basic-tag">基础档案</text>
                    </view>
                    <text class="st-pos-tag">{{ s.positionName || '未分岗' }}</text>
                  </view>
                  <view class="st-meta-row">
                    <text class="st-meta st-meta-dept">{{ s.deptName || '总经办' }}</text>
                    <text v-if="s.mobile" class="st-meta st-meta-mob st-mono">{{ s.mobile }}</text>
                  </view>
                  <view v-if="!s.owner" class="st-gift-row">
                    <text class="st-gift-k">月赠额{{ s.customGiftCap ? '(独立)' : '(随岗)' }}</text>
                    <text class="st-gift-v st-mono">{{ s.monthlyGiftCap == null ? '不限' : '余 ' + yuan(s.monthlyGiftLeft) + ' / ' + yuan(s.monthlyGiftCap) }}</text>
                  </view>
                  <view v-if="!s.owner && (s.creditSignEnabled || (s.creditInFlight || 0) > 0)" class="st-gift-row">
                    <text class="st-gift-k">挂账签单{{ s.creditSignEnabled ? '' : '(已关)' }}</text>
                    <text class="st-gift-v st-mono">在途 {{ yuan(s.creditInFlight || 0) }}{{ s.creditSignCap != null ? (' / ' + yuan(s.creditSignCap)) : '' }}</text>
                  </view>
                </view>
              </view>
            </view>
          </view>
        </scroll-view>
      </view>

      <!-- #14b：批量模式底部确认条 -->
      <view v-if="batchMode" class="st-batch-bar" data-qa="staff-batch-bar">
        <view class="st-batch-top">
          <text class="st-meta">已勾选 {{ batchIds.length }} 人</text>
          <text class="st-link" @click="selectAllBatchEligible">{{ allBatchSelected ? '取消全选' : '全选可设员工' }}</text>
        </view>
        <view class="st-batch-acts">
          <view class="st-mini-btn st-flex1" @click="toggleBatchMode">取消</view>
          <view class="st-mini-btn st-flex1" data-qa="staff-batch-follow" @click="onBatchFollowPos">取消个人额度</view>
          <view class="st-mini-red st-flex1" data-qa="staff-batch-set" @click="openBatchCapInput">设置额度</view>
        </view>
      </view>
    </template>

    <!-- Tab 2：职位列表 -->
    <template v-else-if="activeTab === 'roles'">
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="st-role-scroll" style="height:0;min-height:0;">
        <view class="st-role-list">
          <view v-for="p in positions" :key="p.id" class="st-card" @click="openEditRole(p)">
            <view class="st-card-top">
              <view class="st-name-row">
                <text class="st-name">{{ p.name }}</text>
                <text class="st-meta">{{ p.staffCount || 0 }} 人</text>
              </view>
              <view class="st-role-acts">
                <view
                  v-if="p.assignable !== false"
                  class="st-qr-btn"
                  :data-qa="'role-qr-' + p.id"
                  @click.stop="openRoleQr(p)"
                >注册码</view>
                <text class="st-pos-tag">{{ p.editable !== false ? '配置权限 ›' : '仅查看 ›' }}</text>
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
      <view v-if="canRoleTab" class="st-foot">
        <view class="st-primary-btn" @click="openCreateRole">+ 新增职位</view>
      </view>
    </template>

    <!-- Tab 3：员工审批（1.3.0 Slice 6B #18 & 1.4.0 #17 批量勾选审批） -->
    <template v-else-if="activeTab === 'apply'">
      <view class="st-apply-subbar">
        <view
          class="st-apply-pill"
          :class="applyStatus === 0 ? 'st-apply-pill-on' : ''"
          data-qa="apply-filter-pending"
          @click="switchApplyStatus(0)"
        >待审批 ({{ applyPendingCount }})</view>
        <view
          class="st-apply-pill"
          :class="applyStatus === 2 ? 'st-apply-pill-on' : ''"
          data-qa="apply-filter-rejected"
          @click="switchApplyStatus(2)"
        >已拒绝 ({{ applyRejectedCount }})</view>
        <view style="flex:1;"></view>
        <view
          v-if="applyBatchEligible.length > 0"
          class="st-mini-btn"
          style="height:28px;border-radius:999px;"
          :class="applyBatchMode ? 'st-mini-on' : ''"
          data-qa="apply-batch-toggle"
          @click="toggleApplyBatchMode"
        >{{ applyBatchMode ? '退出批量' : '批量处理' }}</view>
      </view>

      <scroll-view scroll-y enhanced :show-scrollbar="false" class="st-scroll" style="height:0;min-height:0;">
        <view class="st-list">
          <view v-if="applyLoading" class="st-empty">加载入职申请中…</view>
          <view v-else-if="!applyList.length" class="st-empty" data-qa="apply-empty">{{ applyStatus === 0 ? '暂无待审批的员工入职申请' : '暂无已拒绝的入职申请' }}</view>
          <view
            v-for="ap in applyList"
            :key="ap.id"
            class="st-card st-apply-card"
            :class="applyBatchMode && applyBatchIds.includes(ap.id) ? 'st-card-sel' : ''"
            :data-qa="'apply-card-' + ap.id"
            @click="onTapApplyCard(ap)"
          >
            <view class="st-card-row">
              <view v-if="applyBatchMode" class="st-chk" :class="[ap.editable === false ? 'st-chk-dis' : '', applyBatchIds.includes(ap.id) ? 'st-chk-on' : '']">
                <text v-if="applyBatchIds.includes(ap.id)" class="st-chk-mark">✓</text>
              </view>
              <view class="st-card-body">
                <view class="st-card-top">
                  <view class="st-name-row">
                    <text class="st-name">{{ ap.nickname }}</text>
                    <text v-if="ap.smsVerified" class="st-sms-ok-tag">已验短信</text>
                    <text v-else class="st-sms-no-tag">免短信</text>
                    <text v-if="ap.hasWxBound" class="st-wx-tag">已绑微信</text>
                  </view>
                  <text class="st-pos-tag">{{ ap.positionName || '未选职位' }}</text>
                </view>
                <view class="st-meta-row">
                  <text class="st-meta">部门：{{ ap.deptName || '总经办' }}</text>
                  <text class="st-meta st-mono">{{ ap.mobile }}</text>
                </view>
                <view class="st-meta-row">
                  <text class="st-meta st-mono">提交时间：{{ fmtTime(ap.createTime) }}</text>
                  <text v-if="!applyBatchMode && ap.status === 0 && ap.editable !== false" class="st-apply-hint">点击卡片可修改资料 ›</text>
                </view>
                <view v-if="ap.status === 2 && ap.rejectReason" class="st-apply-reason">拒绝原因：{{ ap.rejectReason }}</view>
                <view v-if="!applyBatchMode" class="st-apply-acts" @click.stop>
                  <template v-if="ap.status === 0">
                    <view
                      class="st-apply-btn-no"
                      :class="ap.editable === false ? 'st-btn-dim' : ''"
                      :data-qa="'apply-reject-' + ap.id"
                      @click="openRejectApply(ap)"
                    >拒绝</view>
                    <view
                      class="st-apply-btn-ok"
                      :class="ap.editable === false ? 'st-btn-dim' : ''"
                      :data-qa="'apply-approve-' + ap.id"
                      @click="onApproveApply(ap)"
                    >同意入职</view>
                  </template>
                  <template v-else>
                    <view
                      class="st-apply-btn-restore"
                      :class="ap.editable === false ? 'st-btn-dim' : ''"
                      :data-qa="'apply-restore-' + ap.id"
                      @click="onRestoreApply(ap)"
                    >恢复待审批</view>
                  </template>
                </view>
              </view>
            </view>
          </view>
        </view>
      </scroll-view>

      <!-- 1.4.0 #17：审批批量操作底部栏 -->
      <view v-if="applyBatchMode" class="st-batch-bar" data-qa="apply-batch-bar">
        <view class="st-batch-top">
          <text class="st-meta">已勾选 {{ applyBatchIds.length }} 条</text>
          <text class="st-link" data-qa="apply-batch-all" @click="toggleApplyBatchSelectAll">{{ allApplyBatchSelected ? '取消全选' : '全选可处理项' }}</text>
        </view>
        <view class="st-batch-acts">
          <view class="st-mini-btn st-flex1" @click="toggleApplyBatchMode">取消</view>
          <template v-if="applyStatus === 0">
            <view class="st-mini-btn st-flex1" data-qa="apply-batch-reject" @click="openBatchRejectApplies">批量拒绝</view>
            <view class="st-mini-red st-flex1" data-qa="apply-batch-approve" @click="onBatchApproveApplies">{{ saving ? '处理中…' : '批量同意' }}</view>
          </template>
          <template v-else>
            <view class="st-mini-red st-flex1" data-qa="apply-batch-restore" @click="onBatchRestoreApplies">{{ saving ? '处理中…' : '批量恢复' }}</view>
          </template>
        </view>
      </view>
    </template>

    <!-- 1.6.0 #19：职位专属员工注册码海报弹层 -->
    <view v-if="roleQrOpen" class="st-mask" data-qa="role-qr-modal" @click="closeRoleQr">
      <view class="st-sheet st-qr-sheet" @click.stop>
        <view class="st-sh-head">
          <view class="st-qr-head-l">
            <text class="st-sh-title">{{ (roleQrPos && roleQrPos.name) || '职位' }} · 员工注册码</text>
            <text class="st-qr-sub">员工扫码自动带入企业号并锁定该职位，不可自行变更</text>
          </view>
          <view class="st-sh-close" data-qa="role-qr-close" @click="closeRoleQr">关闭</view>
        </view>
        <view class="st-qr-body">
          <view v-if="roleQrErr" class="st-apply-reason">{{ roleQrErr }}</view>
          <view class="st-qr-stage">
            <view id="staffPosQrWrap" class="st-qr-box" data-qa="role-qr-canvas" :data-kind="roleQrKind">
              <!-- #ifndef H5 -->
              <canvas type="2d" id="staffPosQrCanvas" style="width:200px;height:300px;display:block;"></canvas>
              <!-- #endif -->
            </view>
          </view>
          <text v-if="roleQrData" class="st-qr-meta st-mono">企业号 {{ roleQrData.shopCode }} · 导出 1080×1620 PNG</text>
          <text v-else-if="roleQrKind === 'wait'" class="st-qr-meta">正在生成职位注册码…</text>
          <view v-if="roleQrNeedAuth" class="st-qr-auth">
            <text class="st-qr-auth-txt">未获得相册权限：请在设置中开启「添加到相册」</text>
            <view class="st-mini-btn" @click="openRoleQrAlbumSetting">去设置</view>
          </view>
          <view class="st-grid2 st-qr-acts">
            <view class="st-mini-btn" style="height:42px;border-radius:999px;" data-qa="role-qr-copy" @click="copyRoleQrLink">复制注册链接</view>
            <view class="st-primary-btn" :class="!roleQrReady || roleQrSaving ? 'st-btn-dim' : ''" data-qa="role-qr-save" @click="saveRoleQrToAlbum">{{ roleQrSaving ? '保存中…' : '保存到相册' }}</view>
          </view>
        </view>
      </view>
    </view>

    <!-- 员工审批：修改 4 项暗黑弹层 -->
    <view v-if="applyEditOpen" class="st-mask" data-qa="apply-edit-modal" @click="applyEditOpen = false">
      <view class="st-sheet" @click.stop>
        <view class="st-sh-head">
          <text class="st-sh-title">修改入职申请资料</text>
          <view class="st-sh-close" @click="applyEditOpen = false">关闭</view>
        </view>
        <view class="st-sh-body">
          <view class="st-field">
            <text class="st-label">姓名 *</text>
            <input class="st-input" :maxlength="20" :value="applyEditForm.nickname" placeholder="员工姓名" placeholder-style="color:#5B6172" @input="applyEditForm.nickname = val($event)" />
          </view>
          <view class="st-field">
            <text class="st-label">手机号 *</text>
            <input class="st-input st-mono" type="number" :maxlength="11" :value="applyEditForm.mobile" placeholder="11 位手机号" placeholder-style="color:#5B6172" @input="applyEditForm.mobile = val($event)" />
          </view>
          <view class="st-grid2">
            <view class="st-field">
              <text class="st-label">所属部门</text>
              <picker mode="selector" :range="applyDeptLabels" :value="applyDeptPickerIdx" @change="onApplyDeptPick">
                <view class="st-picker">{{ applyDeptLabels[applyDeptPickerIdx] || '总经办' }} ▾</view>
              </picker>
            </view>
            <view class="st-field">
              <text class="st-label">申请职位</text>
              <picker mode="selector" :range="posLabels" :value="applyPosPickerIdx" @change="onApplyPosPick">
                <view class="st-picker">{{ posLabels[applyPosPickerIdx] || '请选择职位' }} ▾</view>
              </picker>
            </view>
          </view>
          <view class="st-primary-btn" data-qa="apply-edit-save" @click="onSaveApplyEdit">{{ saving ? '保存中…' : '保存修改' }}</view>
        </view>
      </view>
    </view>

    <!-- 员工审批：拒绝原因暗黑弹层 -->
    <view v-if="applyRejectOpen" class="st-mask" data-qa="apply-reject-modal" @click="applyRejectOpen = false">
      <view class="st-sheet" @click.stop>
        <view class="st-sh-head">
          <text class="st-sh-title">拒绝「{{ applyRejectTarget ? applyRejectTarget.nickname : '' }}」入职申请</text>
          <view class="st-sh-close" @click="applyRejectOpen = false">关闭</view>
        </view>
        <view class="st-sh-body">
          <view class="st-field">
            <text class="st-label">拒绝原因（选填，可在已拒绝列表中恢复）</text>
            <input class="st-input" :maxlength="200" :value="applyRejectReason" placeholder="例如：暂未入职 / 信息填写有误" placeholder-style="color:#5B6172" @input="applyRejectReason = val($event)" />
          </view>
          <view class="st-primary-btn" data-qa="apply-reject-confirm" @click="onConfirmRejectApply">{{ saving ? '处理中…' : '确认拒绝' }}</view>
        </view>
      </view>
    </view>

    <!-- 员工审批：批量拒绝原因暗黑弹层（1.4.0 #17） -->
    <view v-if="applyBatchRejectOpen" class="st-mask" data-qa="apply-batch-reject-modal" @click="applyBatchRejectOpen = false">
      <view class="st-sheet" @click.stop>
        <view class="st-sh-head">
          <text class="st-sh-title">批量拒绝 {{ applyBatchIds.length }} 条入职申请</text>
          <view class="st-sh-close" @click="applyBatchRejectOpen = false">关闭</view>
        </view>
        <view class="st-sh-body">
          <view class="st-field">
            <text class="st-label">拒绝原因（选填，可在已拒绝列表中批量恢复）</text>
            <input class="st-input" :maxlength="200" :value="applyBatchRejectReason" placeholder="例如：暂未入职 / 信息填写有误" placeholder-style="color:#5B6172" @input="applyBatchRejectReason = val($event)" />
          </view>
          <view class="st-primary-btn" data-qa="apply-batch-reject-confirm" @click="onConfirmBatchRejectApplies">{{ saving ? '处理中…' : '确认批量拒绝' }}</view>
        </view>
      </view>
    </view>

    <!-- 员工审批：批量同意初始密码汇总暗黑弹层（1.4.0 #17） -->
    <view v-if="batchApproveResultModal" class="st-mask" data-qa="apply-batch-result-modal" @click="batchApproveResultModal = null">
      <view class="st-sheet" style="max-height:82vh;" @click.stop>
        <view class="st-sh-head">
          <text class="st-sh-title">批量审批结果 · 成功 {{ batchApproveResultModal.succeeded.length }} / 失败 {{ batchApproveResultModal.failed.length }}</text>
          <view class="st-sh-close" @click="batchApproveResultModal = null">关闭</view>
        </view>
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="st-sh-scroll" style="max-height:58vh;">
          <view class="st-sh-body">
            <view v-if="batchApproveResultModal.succeeded.length" class="st-box">
              <text class="st-sec">已开通账号（首次登录须改密，请及时复制转告）</text>
              <view v-for="it in batchApproveResultModal.succeeded" :key="'bs-' + it.applyId" class="st-batch-pwd-row">
                <view class="st-batch-pwd-info">
                  <text class="st-name">{{ it.nickname }} · #{{ it.staffNo }}</text>
                  <text class="st-meta st-mono">账号：{{ it.username }}  初密：{{ it.initPassword }}</text>
                </view>
                <view class="st-mini-btn" style="height:28px;" @click="copySingleBatchPwd(it)">复制</view>
              </view>
            </view>
            <view v-if="batchApproveResultModal.failed.length" class="st-box">
              <text class="st-sec" style="color:#FF8DA3;">未通过项（保持原状态，未受影响）</text>
              <view v-for="fl in batchApproveResultModal.failed" :key="'bf-' + fl.applyId" class="st-apply-reason">
                {{ fl.nickname ? (fl.nickname + '：') : ('申请 #' + fl.applyId + '：') }}{{ fl.reason }}
              </view>
            </view>
          </view>
        </scroll-view>
        <view class="st-foot">
          <view class="st-grid2">
            <view v-if="batchApproveResultModal.succeeded.length" class="st-mini-btn" style="height:40px;" data-qa="apply-batch-copy-all" @click="copyAllBatchPwds">复制全部</view>
            <view class="st-primary-btn" :style="batchApproveResultModal.succeeded.length ? 'height:40px;' : 'grid-column:1 / -1;height:40px;'" @click="batchApproveResultModal = null">我知道了</view>
          </view>
        </view>
      </view>
    </view>

    <!-- 新增/编辑员工弹层 -->
    <view v-if="staffModalOpen" class="st-mask" @click="staffModalOpen = false">
      <view class="st-sheet" style="height:88vh;" @click.stop>
        <view class="st-sh-head">
          <text class="st-sh-title">{{ staffModalMode === 'create' ? '新增员工' : ('员工 · ' + (editingStaff ? editingStaff.nickname : '')) }}</text>
          <view class="st-sh-close" @click="staffModalOpen = false">关闭</view>
        </view>
        <!-- #14d & 1.4.0 #19：平级/上级保护模式仅显示「资料」页签 -->
        <view v-if="!isBasicProfileOnly" class="st-subtabs">
          <view class="st-subtab" :class="staffModalTab === 'profile' ? 'st-subtab-on' : ''" @click="switchStaffTab('profile')">资料</view>
          <view v-if="staffModalMode === 'create' || (editingStaff && editingStaff.editable)" class="st-subtab" :class="staffModalTab === 'gift' ? 'st-subtab-on' : ''" data-qa="staff-tab-gift" @click="switchStaffTab('gift')">赠送设置</view>
          <view v-if="staffModalMode === 'edit' && editingStaff && editingStaff.editable" class="st-subtab" :class="staffModalTab === 'logs' ? 'st-subtab-on' : ''" @click="switchStaffTab('logs')">操作日志</view>
        </view>

        <scroll-view scroll-y enhanced :show-scrollbar="false" class="st-sh-scroll" style="height:0;min-height:0;">
          <!-- 子 Tab 1：资料 -->
          <view v-if="staffModalTab === 'profile'" class="st-sh-body">
            <view v-if="isBasicProfileOnly" class="st-protect-banner" data-qa="staff-basic-only-banner">
              平级/上级员工保护模式：仅可修改姓名、工号与所属部门，手机号、密码、职位与权限已锁定。
            </view>
            <view class="st-grid2">
              <view class="st-field">
                <text class="st-label">员工姓名 *</text>
                <input class="st-input" :disabled="!canSaveEditingStaff" :value="staffForm.nickname" placeholder="填真实称呼" placeholder-style="color:#5B6172" @input="staffForm.nickname = val($event)" />
              </view>
              <view class="st-field">
                <text class="st-label">工号（留空自动 01 起）</text>
                <input class="st-input st-mono" :disabled="!canSaveEditingStaff" :maxlength="16" :value="staffForm.staffNo" placeholder="自动补零" placeholder-style="color:#5B6172" @input="staffForm.staffNo = val($event)" />
              </view>
            </view>
            <view class="st-grid2">
              <view class="st-field">
                <text class="st-label">手机号 {{ isBasicProfileOnly ? '（已锁定）' : '*' }}</text>
                <view v-if="isBasicProfileOnly || !canSaveEditingStaff" class="st-readonly st-mono">{{ staffForm.mobile || '未填写' }}</view>
                <input v-else class="st-input st-mono" type="number" :maxlength="11" :value="staffForm.mobile" placeholder="11 位手机号" placeholder-style="color:#5B6172" @input="staffForm.mobile = val($event)" />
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
            <view v-if="!isBasicProfileOnly && canSaveEditingStaff" class="st-field">
              <text class="st-label">{{ staffModalMode === 'create' ? '登录密码（留空自动生成安全初始密码）' : '新密码（留空则不改）' }}</text>
              <input class="st-input" :value="staffForm.password" placeholder="6~16 位，可留空" placeholder-style="color:#5B6172" @input="staffForm.password = val($event)" />
            </view>
            <view class="st-grid2">
              <view class="st-field">
                <text class="st-label">所属部门</text>
                <view v-if="!canSaveEditingStaff" class="st-readonly">{{ deptLabels[deptPickerIdx] || '总经办' }}</view>
                <picker v-else mode="selector" :range="deptLabels" :value="deptPickerIdx" @change="onDeptPick">
                  <view class="st-picker">{{ deptLabels[deptPickerIdx] || '总经办' }} ▾</view>
                </picker>
              </view>
              <view v-if="!(editingStaff && editingStaff.owner)" class="st-field">
                <text class="st-label">所属职位{{ isBasicProfileOnly ? '（已锁定）' : '' }}</text>
                <view v-if="isBasicProfileOnly || !canSaveEditingStaff" class="st-readonly">{{ (editingStaff && editingStaff.positionName) || '未分岗' }}</view>
                <picker v-else mode="selector" :range="posLabels" :value="posPickerIdx" @change="onPosPick">
                  <view class="st-picker">{{ posLabels[posPickerIdx] || '选职位' }} ▾</view>
                </picker>
              </view>
            </view>

            <!-- #14c + v1.3.0 #14a：可查看数据范围（部门范围 + 商品分类多选下拉；保护模式下隐藏防越权） -->
            <view v-if="!(editingStaff && editingStaff.owner) && !isBasicProfileOnly && canSaveEditingStaff" class="st-box">
              <text class="st-sec">可查看数据范围</text>
              <text class="st-label">部门范围</text>
              <view class="st-drop-head" data-qa="staff-view-dept-drop" @click="viewDeptOpen = !viewDeptOpen">
                <text class="st-drop-val">{{ viewDeptSummary }}</text>
                <text class="st-drop-arr">{{ viewDeptOpen ? '▴' : '▾' }}</text>
              </view>
              <view v-if="viewDeptOpen" class="st-drop-list">
                <view class="st-drop-opt" @click="staffForm.viewDeptIds = []">
                  <text class="st-drop-opt-t">默认（不限部门过滤）</text>
                  <text class="st-drop-opt-c">{{ staffForm.viewDeptIds.length === 0 ? '✓' : '' }}</text>
                </view>
                <view v-for="d in depts" :key="'vd-' + d.id" class="st-drop-opt" @click="toggleViewDept(d.id)">
                  <text class="st-drop-opt-t">{{ d.name }}</text>
                  <text class="st-drop-opt-c">{{ staffForm.viewDeptIds.includes(d.id) ? '✓' : '' }}</text>
                </view>
              </view>

              <text class="st-label" style="margin-top:4px;">商品分类（{{ myCatScope ? '仅限本人可见分类范围' : '默认全部，限制报表与商品统计可见分类' }}）</text>
              <view class="st-drop-head" data-qa="staff-view-cat-drop" @click="viewCatOpen = !viewCatOpen">
                <text class="st-drop-val">{{ viewCatSummary }}</text>
                <text class="st-drop-arr">{{ viewCatOpen ? '▴' : '▾' }}</text>
              </view>
              <view v-if="viewCatOpen" class="st-drop-list">
                <view v-if="!myCatScope" class="st-drop-opt" @click="staffForm.viewCategoryIds = []">
                  <text class="st-drop-opt-t">全部商品分类（不限）</text>
                  <text class="st-drop-opt-c">{{ staffForm.viewCategoryIds.length === 0 ? '✓' : '' }}</text>
                </view>
                <view v-for="c in selectableCats" :key="'vc-' + c.id" class="st-drop-opt" @click="toggleViewCat(c.id)">
                  <text class="st-drop-opt-t">{{ c.name }}</text>
                  <text class="st-drop-opt-c">{{ staffForm.viewCategoryIds.includes(c.id) ? '✓' : '' }}</text>
                </view>
              </view>
            </view>

            <view v-if="staffModalMode === 'edit' && editingStaff && !editingStaff.owner && editingStaff.editable" class="st-danger-row">
              <view class="st-mini-btn" @click="onResetStaffPwd(editingStaff)">重置临时密码</view>
              <view class="st-mini-del" @click="onToggleStaffStatus(editingStaff)">{{ editingStaff.status === 0 ? '停用账号' : '启用账号' }}</view>
            </view>
          </view>

          <!-- #14d + #14e：子 Tab 2「赠送设置」（月度赠额 + 可赠商品左分类右商品 + 职位摘要） -->
          <view v-else-if="staffModalTab === 'gift'" class="st-sh-body">
            <view v-if="editingStaff && editingStaff.owner" class="st-box">
              <text class="st-sw-t">店主账号拥有全店最高权限，不受任何金额遮罩与赠额上限限制。</text>
            </view>
            <template v-else>
              <view v-if="currentStaffPos" class="st-box">
                <text class="st-label">当前职位：{{ currentStaffPos.name }} · 每班上限 {{ yuan(currentStaffPos.giftCap) }} · 职位月度默认 {{ yuan(currentStaffPos.monthlyGiftCap) }}</text>
                <view class="st-chip-wrap">
                  <text v-if="currentStaffPos.canVoid" class="st-chip st-chip-on">直退品</text>
                  <text v-if="currentStaffPos.canGift" class="st-chip st-chip-on">可赠酒</text>
                  <text v-if="currentStaffPos.canRefund" class="st-chip st-chip-on">原路退款</text>
                  <text v-if="currentStaffPos.canShift" class="st-chip st-chip-on">交班对账</text>
                  <text v-if="currentStaffPos.canCash" class="st-chip st-chip-on">经手现金</text>
                  <text v-if="currentStaffPos.canSeeSales" class="st-chip st-chip-on">看营业</text>
                  <text v-if="currentStaffPos.canSeeBooks" class="st-chip st-chip-on">看账本</text>
                  <text v-if="currentStaffPos.canAdmin" class="st-chip st-chip-on">后台管理</text>
                </view>
              </view>

              <view class="st-box">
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

              <!-- v1.3.0 #14b：挂账签单开关 + 在途未回款额度 + 当前在途已用 -->
              <view class="st-box">
                <view class="st-sw-row" data-qa="staff-credit-toggle" @click="staffForm.creditSignEnabled = !staffForm.creditSignEnabled">
                  <view class="st-sw-info">
                    <text class="st-sw-t">签单（员工级授权）</text>
                    <text class="st-sw-d">{{ staffForm.creditSignEnabled ? '已开通：超在途上限自动拦截，回款/全退自动释放额度' : '关闭后不可签单（须与职位「签单」权限同时开通）' }}</text>
                  </view>
                  <view class="st-tog" :class="staffForm.creditSignEnabled ? 'st-tog-on' : ''"><view class="st-knob"></view></view>
                </view>
                <view v-if="staffForm.creditSignEnabled" class="st-field">
                  <text class="st-label">挂账额度（元，在途未回款上限）*</text>
                  <input
                    class="st-input st-mono"
                    type="digit"
                    :value="staffForm.creditSignCapYuan"
                    placeholder="如 5000"
                    placeholder-style="color:#5B6172"
                    data-qa="staff-credit-cap-input"
                    @input="staffForm.creditSignCapYuan = val($event)"
                  />
                </view>
                <view v-if="staffModalMode === 'edit' || staffForm.creditSignEnabled" class="st-credit-stat" data-qa="staff-credit-inflight">
                  <view class="st-credit-col">
                    <text class="st-credit-k">当前在途已用</text>
                    <text class="st-credit-v st-mono">{{ yuan(staffForm.creditInFlight) }}</text>
                  </view>
                  <view class="st-credit-col">
                    <text class="st-credit-k">当前可用剩余</text>
                    <text class="st-credit-v st-mono" :class="staffCreditLeftFen === 0 ? 'st-credit-warn' : ''">{{ staffCreditLeftFen != null ? yuan(staffCreditLeftFen) : (staffForm.creditSignEnabled ? '待设额度' : '未开通') }}</text>
                  </view>
                </view>
              </view>

              <!-- #14e：可赠送商品限制（左分类右商品筛选打钩） -->
              <view class="st-box">
                <view class="st-sw-row" @click="onToggleCustomGift">
                  <view class="st-sw-info">
                    <text class="st-sw-t">可赠送商品限制（员工级，优先于职位）</text>
                    <text class="st-sw-d">{{ staffForm.useCustomGiftProducts ? ('已选 ' + staffForm.giftProductIdsOverride.length + ' 款') : '关闭则跟随职位可赠商品设置' }}</text>
                  </view>
                  <view class="st-tog" :class="staffForm.useCustomGiftProducts ? 'st-tog-on' : ''"><view class="st-knob"></view></view>
                </view>
                <template v-if="staffForm.useCustomGiftProducts">
                  <view class="st-gp-bar">
                    <input class="st-search" style="height:32px;" :value="staffGiftKw" placeholder="搜商品名…" placeholder-style="color:#5B6172" @input="staffGiftKw = val($event)" />
                    <view class="st-mini-btn" style="height:32px;" @click="selectAllCurrentGift('staff')">全选</view>
                    <view class="st-mini-btn" style="height:32px;" @click="clearCurrentGift('staff')">清空</view>
                  </view>
                  <view v-if="staffStaleGiftCount > 0" class="st-stale-tip" @click="pruneStaleGiftIds('staff')">含 {{ staffStaleGiftCount }} 款已停用/已删商品，点此清理</view>
                  <view class="st-gp-split">
                    <scroll-view scroll-y enhanced :show-scrollbar="false" class="st-gp-cats">
                      <view class="st-gp-cat" :class="staffGiftCatId === 0 ? 'st-gp-cat-on' : ''" @click="staffGiftCatId = 0">
                        <text class="st-gp-cn">全部</text>
                        <text v-if="countSelectedInCat(staffForm.giftProductIdsOverride, 0) > 0" class="st-gp-cnt">{{ countSelectedInCat(staffForm.giftProductIdsOverride, 0) }}</text>
                      </view>
                      <view v-for="c in cats" :key="'sgc-' + c.id" class="st-gp-cat" :class="staffGiftCatId === c.id ? 'st-gp-cat-on' : ''" @click="staffGiftCatId = c.id">
                        <text class="st-gp-cn">{{ c.name }}</text>
                        <text v-if="countSelectedInCat(staffForm.giftProductIdsOverride, c.id) > 0" class="st-gp-cnt">{{ countSelectedInCat(staffForm.giftProductIdsOverride, c.id) }}</text>
                      </view>
                    </scroll-view>
                    <scroll-view scroll-y enhanced :show-scrollbar="false" class="st-gp-prods">
                      <view v-if="giftCatalogLoading" class="st-gp-empty">加载商品中…</view>
                      <view v-else-if="giftCatalogError" class="st-gp-empty" @click="ensureGiftCatalog(true)">加载失败，点此重试</view>
                      <view v-else-if="!staffGiftProds.length" class="st-gp-empty">暂无商品</view>
                      <view
                        v-for="pr in staffGiftProds"
                        :key="'sgp-' + pr.id"
                        class="st-gp-item"
                        :class="staffForm.giftProductIdsOverride.includes(pr.id) ? 'st-gp-item-on' : ''"
                        @click="toggleStaffGiftProd(pr.id)"
                      >
                        <view class="st-chk-sm" :class="staffForm.giftProductIdsOverride.includes(pr.id) ? 'st-chk-on' : ''">
                          <text v-if="staffForm.giftProductIdsOverride.includes(pr.id)" class="st-chk-mark">✓</text>
                        </view>
                        <text class="st-gp-pn">{{ pr.name }}</text>
                        <text class="st-gp-tag">{{ catNameMap[pr.categoryId] || '' }}</text>
                      </view>
                    </scroll-view>
                  </view>
                </template>
              </view>
            </template>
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

        <view v-if="(staffModalTab === 'profile' || staffModalTab === 'gift') && canSaveEditingStaff" class="st-foot">
          <view class="st-primary-btn" data-qa="staff-save-btn" @click="onSaveStaff">{{ saving ? '保存中…' : (isBasicProfileOnly ? '保存基础档案' : '保存员工') }}</view>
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

    <!-- #14b：设置统一月度赠额输入弹窗 -->
    <view v-if="batchModalOpen" class="st-mask" style="align-items:center;justify-content:center;padding:24px;" @click="batchModalOpen = false">
      <view class="st-pwd-box" @click.stop>
        <text class="st-sh-title">设置月度赠额（已选 {{ batchIds.length }} 人）</text>
        <text class="st-label">填入金额后将锁定为个人独立额度；留空表示不限额度</text>
        <input class="st-input st-mono" type="digit" :value="batchCapYuan" placeholder="如 3000（留空不限）" placeholder-style="color:#5B6172" @input="batchCapYuan = val($event)" />
        <view class="st-grid2">
          <view class="st-mini-btn" style="height:38px;" @click="batchModalOpen = false">取消</view>
          <view class="st-primary-btn" style="height:38px;" @click="onSubmitBatchGiftCap">{{ saving ? '提交中…' : '确认设置' }}</view>
        </view>
      </view>
    </view>

    <!-- #18b：职位权限弹层（顶部各区切换按钮，点击查看编辑） -->
    <view v-if="roleModalOpen" class="st-mask" @click="roleModalOpen = false">
      <view class="st-sheet" style="height:88vh;" @click.stop>
        <view class="st-sh-head">
          <text class="st-sh-title">{{ roleEditingId ? '配置职位权限' : '新增职位' }}</text>
          <view class="st-sh-close" @click="roleModalOpen = false">关闭</view>
        </view>
        <scroll-view scroll-x enhanced :show-scrollbar="false" class="st-sec-bar">
          <view class="st-strip-row" style="padding:8px 16px;">
            <view
              v-for="rs in ROLE_SECTIONS"
              :key="rs.key"
              class="st-sec-pill"
              :class="roleSection === rs.key ? 'st-sec-pill-on' : ''"
              :data-qa="'role-sec-' + rs.key"
              @click="roleSection = rs.key"
            >{{ rs.label }}</view>
          </view>
        </scroll-view>

        <scroll-view scroll-y enhanced :show-scrollbar="false" class="st-sh-scroll" style="height:0;min-height:0;">
          <!-- 基础 / 赠额 / 职位级可赠商品 -->
          <view v-if="roleSection === 'base'" class="st-sh-body">
            <view class="st-field">
              <text class="st-label">职位名称</text>
              <input class="st-input" :disabled="!roleEditable" :maxlength="10" :value="roleForm.name" placeholder="如：值班经理 / 领班" placeholder-style="color:#5B6172" @input="roleForm.name = val($event)" />
            </view>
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

            <!-- #14e：职位默认可赠商品左分类右商品 -->
            <view class="st-box">
              <view class="st-sw-row" @click="onToggleRoleGiftAll">
                <view class="st-sw-info">
                  <text class="st-sw-t">不限可赠送商品</text>
                  <text class="st-sw-d">{{ roleForm.giftAllAllowed ? '全店可售商品均可赠送' : ('已指定 ' + roleForm.giftProductIds.length + ' 款可赠') }}</text>
                </view>
                <view class="st-tog" :class="roleForm.giftAllAllowed ? 'st-tog-on' : ''"><view class="st-knob"></view></view>
              </view>
              <template v-if="!roleForm.giftAllAllowed">
                <view class="st-gp-bar">
                  <input class="st-search" style="height:32px;" :disabled="!roleEditable" :value="roleGiftKw" placeholder="搜商品名…" placeholder-style="color:#5B6172" @input="roleGiftKw = val($event)" />
                  <view class="st-mini-btn" style="height:32px;" @click="selectAllCurrentGift('role')">全选</view>
                  <view class="st-mini-btn" style="height:32px;" @click="clearCurrentGift('role')">清空</view>
                </view>
                <view v-if="roleStaleGiftCount > 0" class="st-stale-tip" @click="pruneStaleGiftIds('role')">含 {{ roleStaleGiftCount }} 款已停用/已删商品，点此清理</view>
                <view class="st-gp-split">
                  <scroll-view scroll-y enhanced :show-scrollbar="false" class="st-gp-cats">
                    <view class="st-gp-cat" :class="roleGiftCatId === 0 ? 'st-gp-cat-on' : ''" @click="roleGiftCatId = 0">
                      <text class="st-gp-cn">全部</text>
                      <text v-if="countSelectedInCat(roleForm.giftProductIds, 0) > 0" class="st-gp-cnt">{{ countSelectedInCat(roleForm.giftProductIds, 0) }}</text>
                    </view>
                    <view v-for="c in cats" :key="'rgc-' + c.id" class="st-gp-cat" :class="roleGiftCatId === c.id ? 'st-gp-cat-on' : ''" @click="roleGiftCatId = c.id">
                      <text class="st-gp-cn">{{ c.name }}</text>
                      <text v-if="countSelectedInCat(roleForm.giftProductIds, c.id) > 0" class="st-gp-cnt">{{ countSelectedInCat(roleForm.giftProductIds, c.id) }}</text>
                    </view>
                  </scroll-view>
                  <scroll-view scroll-y enhanced :show-scrollbar="false" class="st-gp-prods">
                    <view v-if="giftCatalogLoading" class="st-gp-empty">加载商品中…</view>
                    <view v-else-if="giftCatalogError" class="st-gp-empty" @click="ensureGiftCatalog(true)">加载失败，点此重试</view>
                    <view v-else-if="!roleGiftProds.length" class="st-gp-empty">暂无商品</view>
                    <view
                      v-for="pr in roleGiftProds"
                      :key="'rgp-' + pr.id"
                      class="st-gp-item"
                      :class="roleForm.giftProductIds.includes(pr.id) ? 'st-gp-item-on' : ''"
                      @click="toggleRoleGiftProd(pr.id)"
                    >
                      <view class="st-chk-sm" :class="roleForm.giftProductIds.includes(pr.id) ? 'st-chk-on' : ''">
                        <text v-if="roleForm.giftProductIds.includes(pr.id)" class="st-chk-mark">✓</text>
                      </view>
                      <text class="st-gp-pn">{{ pr.name }}</text>
                      <text class="st-gp-tag">{{ catNameMap[pr.categoryId] || '' }}</text>
                    </view>
                  </scroll-view>
                </view>
              </template>
            </view>
          </view>

          <!-- #18a：区 1 看板（独立「看板按钮可见」开关） -->
          <view v-else-if="roleSection === 'board'" class="st-sh-body">
            <view class="st-box">
              <text class="st-sec">区 1 · 看板权限</text>
              <view class="st-sw-row" data-qa="role-board-visible" @click="toggleRoleExt('boardVisible')">
                <view class="st-sw-info">
                  <text class="st-sw-t">看板按钮可见</text>
                  <text class="st-sw-d">控制底部导航是否显示「看板」入口（与数据权限独立）</text>
                </view>
                <view class="st-tog" :class="roleForm.ext.boardVisible ? 'st-tog-on' : ''"><view class="st-knob"></view></view>
              </view>
              <view class="st-sw-row" @click="toggleRoleFlag('canSeeSales')">
                <view class="st-sw-info">
                  <text class="st-sw-t">查看营业数</text>
                  <text class="st-sw-d">允许读取营收汇总、排行与营业报表</text>
                </view>
                <view class="st-tog" :class="roleForm.canSeeSales ? 'st-tog-on' : ''"><view class="st-knob"></view></view>
              </view>
              <view class="st-sw-row" @click="toggleRoleExt('boardShowBizData')">
                <view class="st-sw-info">
                  <text class="st-sw-t">看板显示经营明细</text>
                  <text class="st-sw-d">关闭时看板隐藏经营数据明细</text>
                </view>
                <view class="st-tog" :class="roleForm.ext.boardShowBizData ? 'st-tog-on' : ''"><view class="st-knob"></view></view>
              </view>
              <view class="st-sw-row" @click="toggleRoleFlag('canSeeBooks')">
                <text class="st-sw-t">查看经营账本与提成</text>
                <view class="st-tog" :class="roleForm.canSeeBooks ? 'st-tog-on' : ''"><view class="st-knob"></view></view>
              </view>
            </view>
          </view>

          <!-- #18c：区 2 桌台权限按 7 类整理 + 金额遮罩 -->
          <view v-else-if="roleSection === 'table'" class="st-sh-body">
            <view v-for="grp in TABLE_PERM_GROUPS" :key="grp.title" class="st-box">
              <text class="st-sec">{{ grp.title }}</text>
              <view class="st-chip-wrap">
                <view
                  v-for="item in grp.items"
                  :key="item.key"
                  class="st-chip"
                  :class="isTablePermOn(item) ? 'st-chip-on' : ''"
                  @click="toggleTablePerm(item)"
                >{{ item.label }}</view>
              </view>
            </view>
            <view class="st-box">
              <text class="st-sec" style="color:#FF8DA3;">金额隐私遮罩（勾选 = 隐藏为 --）</text>
              <view class="st-sw-row" @click="toggleRoleExt('hideTableCardAmount')"><text class="st-sw-t">桌台卡片金额不显示</text><view class="st-tog" :class="roleForm.ext.hideTableCardAmount ? 'st-tog-on' : ''"><view class="st-knob"></view></view></view>
              <view class="st-sw-row" @click="toggleRoleExt('hideOrderAmount')"><text class="st-sw-t">消费订单金额不显示</text><view class="st-tog" :class="roleForm.ext.hideOrderAmount ? 'st-tog-on' : ''"><view class="st-knob"></view></view></view>
              <view class="st-sw-row" @click="toggleRoleExt('hideTopupAmount')"><text class="st-sw-t">充值金额不显示</text><view class="st-tog" :class="roleForm.ext.hideTopupAmount ? 'st-tog-on' : ''"><view class="st-knob"></view></view></view>
              <view class="st-sw-row" @click="toggleRoleExt('hideGiftAmount')"><text class="st-sw-t">赠送金额不显示</text><view class="st-tog" :class="roleForm.ext.hideGiftAmount ? 'st-tog-on' : ''"><view class="st-knob"></view></view></view>
            </view>
          </view>

          <!-- #18d：区 3 工作台模块按 8 大真实类型展示 -->
          <view v-else-if="roleSection === 'wb'" class="st-sh-body">
            <view class="st-box">
              <view class="st-sw-row" @click="toggleRoleFlag('canAdmin')"><text class="st-sw-t">门店后台管理权</text><view class="st-tog" :class="roleForm.canAdmin ? 'st-tog-on' : ''"><view class="st-knob"></view></view></view>
              <view class="st-sw-row" @click="toggleRoleFlag('canPromo')"><text class="st-sw-t">新建/调整活动优惠</text><view class="st-tog" :class="roleForm.canPromo ? 'st-tog-on' : ''"><view class="st-knob"></view></view></view>
              <view class="st-sw-row" @click="toggleRoleExt('workbenchLimitOn')">
                <view class="st-sw-info">
                  <text class="st-sw-t">自定义工作台模块白名单</text>
                  <text class="st-sw-d">{{ roleForm.ext.workbenchLimitOn ? ('已选 ' + selectedWbModCount + ' 项') : '关闭则按职位默认规则显示' }}</text>
                </view>
                <view class="st-tog" :class="roleForm.ext.workbenchLimitOn ? 'st-tog-on' : ''"><view class="st-knob"></view></view>
              </view>
            </view>
            <template v-if="roleForm.ext.workbenchLimitOn">
              <view v-for="wg in WB_MOD_GROUPS" :key="wg.id" class="st-box">
                <view class="st-grp-head">
                  <text class="st-sec">{{ wg.title }}（{{ countWbGroupOn(wg.items) }}/{{ countWbGroupAssignable(wg.items) }}）</text>
                  <view v-if="roleEditable" class="st-grp-acts">
                    <text class="st-link" @click="setWbGroupAll(wg.items, true)">全选</text>
                    <text class="st-link-mut" @click="setWbGroupAll(wg.items, false)">清空</text>
                  </view>
                </view>
                <view class="st-chip-wrap">
                  <view
                    v-for="wm in wg.items"
                    :key="wm.id"
                    class="st-chip"
                    :class="[wm.ownerOnly ? 'st-chip-lock' : (isWbModOn(wm.id) ? 'st-chip-on' : '')]"
                    @click="toggleWbMod(wm.id, wm.label)"
                  >{{ wm.ownerOnly ? (wm.label + ' · 仅店主') : wm.label }}</view>
                </view>
              </view>
            </template>
          </view>

          <!-- 区 4：管理审批 -->
          <view v-else-if="roleSection === 'approve'" class="st-sh-body">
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
          </view>

          <!-- 区 5：前台 -->
          <view v-else-if="roleSection === 'front'" class="st-sh-body">
            <view class="st-box st-placeholder">
              <text class="st-sec">区 5 · 前台收银机</text>
              <text class="st-label">待开发 · 敬请期待</text>
            </view>
          </view>

          <!-- 区 6：后台 -->
          <view v-else class="st-sh-body">
            <view class="st-box st-placeholder">
              <text class="st-sec">区 6 · PC 后台</text>
              <text class="st-label">待开发 · 敬请期待</text>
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
.st-mini-on { background: #CFD6E6; color: #0A0B0F; font-weight: 600; }
.st-mini-red { padding: 0 12px; height: 34px; border-radius: 10px; background: linear-gradient(135deg, #C4253D, #8C1327); color: #fff; font-size: 11.5px; font-weight: 600; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.st-mini-del { padding: 8px 14px; border-radius: 10px; background: rgba(196,37,61,0.18); color: #FF8DA3; font-size: 12px; }
.st-flex1 { flex: 1; }

.st-strip-row { display: inline-flex; align-items: center; gap: 6px; padding-top: 2px; }

.st-split { flex: 1; height: 0; min-height: 0; display: flex; overflow: hidden; border-top: 1px solid rgba(255,255,255,0.06); }
.st-rail { width: 92px; flex-shrink: 0; height: 100%; display: flex; flex-direction: column; background: #08080D; border-right: 1px solid rgba(255,255,255,0.06); box-sizing: border-box; }
.st-rail-seg { padding: 6px 3px; border-bottom: 1px solid rgba(255,255,255,0.06); flex-shrink: 0; }
.st-rail-seg-in { display: grid; grid-template-columns: 1fr 1fr; padding: 2px; border-radius: 8px; background: #0F0F15; border: 1px solid rgba(255,255,255,0.08); }
.st-rail-seg-btn { text-align: center; padding: 5px 0; border-radius: 6px; font-size: 10px; line-height: 1.2; color: #8E93A4; white-space: nowrap; }
.st-rail-seg-on { background: #CFD6E6; color: #0A0B0F; font-weight: 600; }
.st-rail-scroll { flex: 1; width: 100%; }
.st-rail-list { padding: 4px 0 max(20px, calc(12px + env(safe-area-inset-bottom))); display: flex; flex-direction: column; }
.st-rail-item { padding: 10px 7px 10px 8px; display: flex; align-items: center; justify-content: space-between; gap: 3px; border-left: 2px solid transparent; color: #8E93A4; box-sizing: border-box; }
.st-rail-item-on { background: rgba(207,214,230,0.09); border-left-color: #C4253D; color: #F3F4F8; font-weight: 600; }
.st-rail-name { flex: 1; min-width: 0; font-size: 11px; line-height: 1.25; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.st-rail-cnt { font-size: 9.5px; color: #6E7487; flex-shrink: 0; }
.st-rail-item-on .st-rail-cnt { color: #CFD6E6; }

.st-main { flex: 1; min-width: 0; }
.st-card-list { padding: 10px 10px max(24px, calc(16px + env(safe-area-inset-bottom))); display: flex; flex-direction: column; gap: 8px; }
.st-role-scroll { flex: 1; width: 100%; }
.st-role-list { padding: 8px 16px max(24px, calc(16px + env(safe-area-inset-bottom))); display: flex; flex-direction: column; gap: 10px; }
/* 1.6.0 #10 根治：补齐 Tab 3 员工审批列表滚动容器与列表样式，消除 height:0 高度坍缩 */
.st-scroll { flex: 1; width: 100%; }
.st-list { padding: 8px 16px max(24px, calc(16px + env(safe-area-inset-bottom))); display: flex; flex-direction: column; gap: 10px; }
.st-empty { padding: 48px 0; text-align: center; font-size: 12px; color: #6E7487; }
.st-card { background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); border-radius: 14px; padding: 10px 11px; display: flex; flex-direction: column; gap: 6px; }
.st-card-off { opacity: 0.55; }
.st-card-sel { border-color: #C4253D; background: rgba(196,37,61,0.08); }
.st-card-row { display: flex; align-items: center; gap: 8px; }
.st-card-body { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 5px; }
.st-chk { width: 20px; height: 20px; border-radius: 6px; border: 1px solid rgba(255,255,255,0.22); display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.st-chk-sm { width: 16px; height: 16px; border-radius: 4px; border: 1px solid rgba(255,255,255,0.22); display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.st-chk-on { background: #C4253D; border-color: #C4253D; }
.st-chk-dis { opacity: 0.3; }
.st-chk-mark { font-size: 11px; color: #fff; font-weight: 700; }

.st-batch-bar { padding: 10px 16px; padding-bottom: max(14px, env(safe-area-inset-bottom)); background: #0B0B10; border-top: 1px solid rgba(255,255,255,0.1); display: flex; flex-direction: column; gap: 8px; flex-shrink: 0; }
.st-batch-top { display: flex; align-items: center; justify-content: space-between; }
.st-batch-acts { display: flex; align-items: center; gap: 8px; }
.st-link { font-size: 11px; color: #FF8DA3; }
.st-link-mut { font-size: 11px; color: #8E93A4; }

.st-card-top { display: flex; align-items: center; justify-content: space-between; gap: 6px; }
.st-name-row { display: flex; align-items: center; gap: 4px; min-width: 0; flex: 1; }
.st-no { font-size: 10px; color: #CFD6E6; padding: 1px 4px; border-radius: 5px; background: rgba(255,255,255,0.08); flex-shrink: 0; }
.st-name { font-size: 13px; font-weight: 600; color: #F3F4F8; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.st-owner-tag { font-size: 9.5px; color: #FF8DA3; padding: 1px 5px; border-radius: 5px; background: rgba(196,37,61,0.2); flex-shrink: 0; }
.st-off-tag { font-size: 9.5px; color: #8E93A4; padding: 1px 5px; border-radius: 5px; background: rgba(255,255,255,0.08); flex-shrink: 0; }
.st-pos-tag { font-size: 10px; color: #CFD6E6; padding: 2px 6px; border-radius: 999px; background: rgba(255,255,255,0.07); flex-shrink: 0; max-width: 78px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.st-role-acts { display: flex; align-items: center; gap: 8px; }
.st-del-link { font-size: 11px; color: #FF8DA3; padding: 2px 6px; }
.st-meta-row { display: flex; align-items: center; justify-content: space-between; gap: 6px; }
.st-meta { font-size: 11px; color: #8E93A4; }
.st-meta-dept { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.st-meta-mob { flex-shrink: 0; }
.st-gift-row { display: flex; align-items: center; justify-content: space-between; gap: 6px; padding-top: 5px; border-top: 1px solid rgba(255,255,255,0.05); font-size: 10.5px; }
.st-gift-k { color: #7C8296; flex-shrink: 0; }
.st-gift-v { color: #CFD6E6; text-align: right; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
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
.st-sec-bar { width: 100%; white-space: nowrap; flex-shrink: 0; border-bottom: 1px solid rgba(255,255,255,0.06); }
.st-sec-pill { padding: 6px 12px; border-radius: 999px; font-size: 11.5px; color: #8E93A4; background: #08080D; border: 1px solid rgba(255,255,255,0.08); white-space: nowrap; flex-shrink: 0; }
.st-sec-pill-on { color: #0A0B0F; background: #CFD6E6; border-color: #CFD6E6; font-weight: 600; }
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

.st-drop-head { height: 36px; padding: 0 10px; border-radius: 10px; background: #0F0F14; border: 1px solid rgba(255,255,255,0.1); display: flex; align-items: center; justify-content: space-between; }
.st-drop-val { font-size: 12px; color: #F3F4F8; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.st-drop-arr { font-size: 11px; color: #8E93A4; }
.st-drop-list { display: flex; flex-direction: column; border-radius: 10px; background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); overflow: hidden; }
.st-drop-opt { display: flex; align-items: center; justify-content: space-between; padding: 9px 12px; border-bottom: 1px solid rgba(255,255,255,0.05); }
.st-drop-opt-t { font-size: 12px; color: #E5E8F0; }
.st-drop-opt-c { font-size: 12px; color: #C4253D; font-weight: 700; }

.st-gp-bar { display: flex; align-items: center; gap: 6px; }
.st-stale-tip { font-size: 11px; color: #FF8DA3; padding: 5px 8px; border-radius: 8px; background: rgba(196,37,61,0.12); border: 1px solid rgba(196,37,61,0.28); }
.st-gp-split { display: flex; height: 260px; border: 1px solid rgba(255,255,255,0.08); border-radius: 10px; overflow: hidden; background: #0B0B10; }
.st-gp-cats { width: 88px; flex-shrink: 0; background: #060609; border-right: 1px solid rgba(255,255,255,0.06); height: 100%; }
.st-gp-cat { padding: 9px 8px; display: flex; align-items: center; justify-content: space-between; gap: 2px; border-left: 2px solid transparent; }
.st-gp-cat-on { background: rgba(207,214,230,0.08); border-left-color: #C4253D; }
.st-gp-cn { font-size: 11px; color: #CFD6E6; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.st-gp-cnt { font-size: 9.5px; padding: 0 4px; border-radius: 999px; background: #C4253D; color: #fff; flex-shrink: 0; }
.st-gp-prods { flex: 1; min-width: 0; height: 100%; padding: 4px 6px; box-sizing: border-box; }
.st-gp-empty { padding: 36px 0; text-align: center; font-size: 11px; color: #6E7487; }
.st-gp-item { display: flex; align-items: center; gap: 7px; padding: 8px 6px; border-bottom: 1px solid rgba(255,255,255,0.04); border-radius: 6px; }
.st-gp-item-on { background: rgba(196,37,61,0.08); }
.st-gp-pn { flex: 1; min-width: 0; font-size: 12px; color: #F3F4F8; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.st-gp-tag { font-size: 9.5px; color: #7C8296; flex-shrink: 0; }

.st-grp-head { display: flex; align-items: center; justify-content: space-between; }
.st-grp-acts { display: flex; align-items: center; gap: 10px; }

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
.st-credit-stat { display: grid; grid-template-columns: 1fr 1fr; gap: 8px; padding: 8px 10px; border-radius: 10px; background: #0F0F14; border: 1px solid rgba(255,255,255,0.06); }
.st-credit-col { display: flex; flex-direction: column; gap: 2px; }
.st-credit-k { font-size: 10px; color: #7C8296; }
.st-credit-v { font-size: 13px; font-weight: 600; color: #CFD6E6; }
.st-credit-warn { color: #FF8DA3; }
.st-tab-badge-wrap { display: flex; align-items: center; justify-content: center; gap: 5px; }
.st-tab-badge { min-width: 16px; height: 16px; padding: 0 4px; border-radius: 999px; background: #C4253D; color: #FFFFFF; font-size: 10px; font-weight: 600; line-height: 16px; text-align: center; box-sizing: border-box; }
.st-apply-subbar { display: flex; gap: 8px; padding: 4px 16px 8px; flex-shrink: 0; }
.st-apply-pill { padding: 6px 12px; border-radius: 999px; font-size: 11.5px; color: #8E93A4; background: #0F0F14; border: 1px solid rgba(255,255,255,0.08); }
.st-apply-pill-on { color: #0A0B0F; background: #CFD6E6; border-color: #CFD6E6; font-weight: 600; }
.st-apply-card { display: flex; flex-direction: column; gap: 6px; }
.st-wx-tag { font-size: 9.5px; color: #CFD6E6; padding: 1px 5px; border-radius: 5px; background: rgba(207,214,230,0.14); flex-shrink: 0; }
.st-apply-hint { font-size: 10.5px; color: #CFD6E6; }
.st-apply-reason { font-size: 11px; color: #FF8DA3; padding: 6px 8px; border-radius: 8px; background: rgba(196,37,61,0.12); border: 1px solid rgba(196,37,61,0.25); }
.st-apply-acts { display: flex; justify-content: flex-end; gap: 8px; padding-top: 6px; border-top: 1px solid rgba(255,255,255,0.06); }
.st-apply-btn-no { padding: 6px 14px; border-radius: 999px; font-size: 11.5px; color: #9DA4B8; background: rgba(255,255,255,0.06); border: 1px solid rgba(255,255,255,0.1); }
.st-apply-btn-ok { padding: 6px 16px; border-radius: 999px; font-size: 11.5px; font-weight: 600; color: #F8FAFC; background: linear-gradient(135deg, #C4253D, #8C1327); }
.st-apply-btn-restore { padding: 6px 16px; border-radius: 999px; font-size: 11.5px; font-weight: 600; color: #0A0B0F; background: #CFD6E6; }
.st-btn-dim { opacity: 0.4; }
.st-chip-lock { opacity: 0.45; color: #7C8296; border-style: dashed; }
.st-basic-tag { font-size: 9.5px; color: #CFD6E6; padding: 1px 5px; border-radius: 5px; background: rgba(207,214,230,0.12); flex-shrink: 0; }
.st-sms-ok-tag { font-size: 9.5px; color: #CFD6E6; padding: 1px 5px; border-radius: 5px; background: rgba(207,214,230,0.14); flex-shrink: 0; }
.st-sms-no-tag { font-size: 9.5px; color: #8E93A4; padding: 1px 5px; border-radius: 5px; background: rgba(255,255,255,0.06); flex-shrink: 0; }
.st-protect-banner { font-size: 11px; line-height: 1.45; color: #CFD6E6; padding: 8px 10px; border-radius: 10px; background: rgba(196,37,61,0.12); border: 1px solid rgba(196,37,61,0.28); }
.st-batch-pwd-row { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 8px 0; border-bottom: 1px solid rgba(255,255,255,0.06); }
.st-batch-pwd-info { display: flex; flex-direction: column; gap: 3px; min-width: 0; flex: 1; }
.st-qr-btn { padding: 3px 9px; border-radius: 999px; font-size: 10.5px; font-weight: 500; color: #F4F6FA; background: rgba(196,37,61,0.2); border: 1px solid rgba(224,100,120,0.45); flex-shrink: 0; }
.st-qr-sheet { padding-bottom: max(16px, env(safe-area-inset-bottom)); }
.st-qr-head-l { display: flex; flex-direction: column; gap: 2px; min-width: 0; flex: 1; padding-right: 8px; }
.st-qr-sub { font-size: 10.5px; color: #8E93A4; }
.st-qr-body { padding: 14px 16px 8px; display: flex; flex-direction: column; align-items: center; gap: 10px; }
.st-qr-stage { display: flex; align-items: center; justify-content: center; width: 100%; }
.st-qr-box { position: relative; width: 200px; height: 300px; border-radius: 10px; overflow: hidden; background: #0B0B10; border: 1px solid rgba(255,255,255,0.1); }
.st-qr-meta { font-size: 10.5px; color: #8E93A4; text-align: center; }
.st-qr-auth { width: 100%; display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 8px 10px; border-radius: 10px; background: rgba(196,37,61,0.12); border: 1px solid rgba(196,37,61,0.3); box-sizing: border-box; }
.st-qr-auth-txt { font-size: 10.5px; color: #FF8DA3; flex: 1; min-width: 0; }
.st-qr-acts { width: 100%; margin-top: 2px; }
</style>
