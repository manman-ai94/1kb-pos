<script setup lang="ts">
// 1.0.12 Part B1（新增#5 / #5a / #5c / #5d 5A）：桌台管理大升级
// - 左区域竖列 + 右桌台展示（像商品管理一样，零嵌套纵向滚动）
// - 显示桌台人数（默认 2 人）与低消，点击可编辑人数/低消/单桌贴码
// - 批量新增桌台：选区域、人数(默认2)、低消、名称前缀(选填)、起止数字、排除数字(如 4,7)、后缀(选填) + 实时预览
// - 下载桌台码（5A）：默认全选，支持按区域/单桌勾选；小程序串行绘制 1080×1620 桌贴存相册带进度与停止，H5 支持拼图总览大图下载
defineOptions({ options: { virtualHost: true } })
import { computed, getCurrentInstance, onUnmounted, ref, watch } from 'vue'
import { state as coreState, fmt, showToast } from '../../v62/core'
import { closeShopScreen } from '../../v62/shopBridge'
import { live, shopBatchAddTables, shopBatchSaveTableRules, shopCreateArea, shopDeleteArea } from '../shopLive'
import { openEditTableMinModal, openAddTableModal, openShopOpenGiftSheet } from '../../v62/logic/shop63'
import { me } from '@/utils/session'
import { qrMatrix } from '@/utils/qr'
import { getTableQrImage } from '@/api/bar'
import { API_BASE } from '@/utils/config'
import { authHeader } from '@/utils/request'

declare const wx: any

const state = coreState as any
const shop = computed<any>(() => state.shop || {})
const areas = computed<any[]>(() => shop.value.areas || [])
const tables = computed<any[]>(() => (shop.value.tables || []).filter((t: any) => !t.off))
const shopCats = computed<any[]>(() => shop.value.cats || [])
const shopProducts = computed<any[]>(() => (shop.value.products || []).filter((p: any) => !p.off))
const tableRulesById = computed<Record<number, any>>(() => shop.value.tableRulesById || state.tableRulesById || {})
const openGiftOn = computed<boolean>(() => !!(shop.value.openGift && shop.value.openGift.enabled))
const activeAreaId = ref<number>(0)
const activeArea = computed<any>(() => areas.value.find((a: any) => Number(a.id) === activeAreaId.value) || null)
// 1.1.2 #2a & 1.1.3 #3：左区域上方快速添加区域 + 删除空区域二次确认
const areaAddOpen = ref(false)
const areaAddName = ref('')
const areaDelTarget = ref<any>(null)
async function submitAddArea() {
  const newId = await shopCreateArea(areaAddName.value)
  if (newId) {
    areaAddOpen.value = false
    areaAddName.value = ''
    activeAreaId.value = newId
  }
}
function askDeleteArea(a: any) {
  if (!a) return
  const cnt = areaCount(Number(a.id))
  if (cnt > 0) {
    showToast(`「${a.name}」下还有 ${cnt} 张桌台，请先移走或删除桌台后再删区域`, true)
    return
  }
  areaDelTarget.value = a
}
async function confirmDeleteArea() {
  const target = areaDelTarget.value
  if (!target) return
  const r = await shopDeleteArea(Number(target.id), String(target.name || ''))
  areaDelTarget.value = null
  if (r.ok && activeAreaId.value === Number(target.id)) {
    activeAreaId.value = 0
  }
}
// 1.1.2 #2b：支持从桌台长卡片直接跳入单桌规则配置
watch(() => state._openTableRuleId, (tid) => {
  const n = Number(tid || 0)
  if (n > 0) {
    state._openTableRuleId = 0
    openRuleModal(n)
  }
})

function ruleOf(tableId: number): any {
  return tableRulesById.value[Number(tableId)] || null
}
function ruleVisLabel(tableId: number): string {
  const r = ruleOf(tableId)
  if (!r || !r.visibleMode) return ''
  const cnt = Array.isArray(r.visibleProductIds) ? r.visibleProductIds.length : 0
  return r.visibleMode === 1 ? `仅见${cnt}` : `隐藏${cnt}`
}
function ruleMandCount(tableId: number): number {
  const r = ruleOf(tableId)
  return r && Array.isArray(r.mandatoryItems) ? r.mandatoryItems.length : 0
}
function ruleLimitCount(tableId: number): number {
  const r = ruleOf(tableId)
  return r && Array.isArray(r.qtyLimits) ? r.qtyLimits.length : 0
}

const visibleTables = computed<any[]>(() => {
  if (!activeAreaId.value) return tables.value
  return tables.value.filter((t: any) => Number(t.areaId) === activeAreaId.value)
})

function areaCount(aid: number): number {
  if (!aid) return tables.value.length
  return tables.value.filter((t: any) => Number(t.areaId) === aid).length
}

const val = (e: any) => String((e && e.detail && e.detail.value) || '')

// ==================== 新增#5c：批量新增桌台抽屉 ====================
const batchOpen = ref(false)
const bAreaId = ref<number>(0)
const bSeats = ref('2')
const bMin = ref('')
const bPerfThreshold = ref('')
const bPerfMkt = ref(true)
const bPerfWaiter = ref(true)
const bPrefix = ref('')
const bStart = ref('1')
const bEnd = ref('10')
const bExclude = ref('4,7')
const bSuffix = ref('')

function openBatchModal() {
  bAreaId.value = activeAreaId.value || (areas.value.length ? Number(areas.value[0].id) : 0)
  bSeats.value = '2'
  bMin.value = ''
  bPerfThreshold.value = ''
  bPerfMkt.value = true
  bPerfWaiter.value = true
  bPrefix.value = ''
  bStart.value = '1'
  bEnd.value = '10'
  bExclude.value = '4,7'
  bSuffix.value = ''
  batchOpen.value = true
}

const batchPreview = computed<{ list: string[]; padWidth: number; err: string }>(() => {
  const rawStart = bStart.value.trim()
  const rawEnd = bEnd.value.trim()
  const s = parseInt(rawStart, 10)
  const e = parseInt(rawEnd, 10)
  if (!rawStart || !rawEnd || !Number.isFinite(s) || !Number.isFinite(e) || s < 0 || e < s) {
    return { list: [], padWidth: 0, err: '请输入有效的起止序号（终止号不小于起始号）' }
  }
  if (e - s > 500) return { list: [], padWidth: 0, err: '起止序号跨度最多 500' }
  const padWidth = /^0\d+$/.test(rawStart) ? Math.min(6, rawStart.length) : 0
  const excludes = bExclude.value
    .split(/[,，\s]+/)
    .map((x) => x.trim())
    .filter(Boolean)
  if (excludes.some((x) => !/^\d+$/.test(x))) {
    return { list: [], padWidth, err: '不包含数字仅可填数字并用逗号隔开（如 4,7）' }
  }
  const pref = bPrefix.value.trim().toUpperCase()
  const suff = bSuffix.value.trim().toUpperCase()
  const out: string[] = []
  for (let n = s; n <= e; n++) {
    const str = padWidth > 1 ? String(n).padStart(padWidth, '0') : String(n)
    if (excludes.some((ex) => str.includes(ex))) continue
    out.push(`${pref}${str}${suff}`)
    if (out.length > 100) return { list: out.slice(0, 100), padWidth, err: '单次批量新增最多 100 张桌台' }
  }
  if (!out.length) return { list: [], padWidth, err: '区间内序号已全部被排除' }
  return { list: out, padWidth, err: '' }
})

async function commitBatchCreate() {
  if (batchPreview.value.err) return showToast(batchPreview.value.err, true)
  const ok = await shopBatchAddTables({
    areaId: bAreaId.value,
    prefix: bPrefix.value,
    suffix: bSuffix.value,
    start: bStart.value,
    end: bEnd.value,
    padWidth: batchPreview.value.padWidth,
    excludeDigits: bExclude.value,
    seats: bSeats.value,
    min: bMin.value,
    perfThreshold: bPerfThreshold.value,
    perfThresholdMkt: bPerfMkt.value,
    perfThresholdWaiter: bPerfWaiter.value,
  })
  if (ok) batchOpen.value = false
}

// ==================== 新增#5d（5A）& 1.1.2 #2c：批量下载桌台二维码（图片 / ZIP 双模式） ====================
const qrModalOpen = ref(false)
const qrMode = ref<'image' | 'zip'>('image')
const isQrImageMode = computed(() => qrMode.value === 'image')
const isQrZipMode = computed(() => qrMode.value === 'zip')
const qrAreaId = ref<number>(0)
const qrPickedIds = ref<number[]>([])
const qrExporting = ref(false)
const qrCancelFlag = ref(false)
const qrDoneCnt = ref(0)
const qrTotalCnt = ref(0)
const qrCurNo = ref('')
const qrNeedAuth = ref(false)
const inst = getCurrentInstance()

const qrAreaTables = computed<any[]>(() => {
  if (!qrAreaId.value) return tables.value
  return tables.value.filter((t: any) => Number(t.areaId) === qrAreaId.value)
})
const qrAllAreaPicked = computed(() => {
  const list = qrAreaTables.value
  return list.length > 0 && list.every((t: any) => qrPickedIds.value.includes(Number(t.id)))
})

function openBatchQrModal() {
  qrAreaId.value = 0
  // 需求 5d：默认全选全部启用桌台
  qrPickedIds.value = tables.value.map((t: any) => Number(t.id))
  qrExporting.value = false
  qrCancelFlag.value = false
  qrDoneCnt.value = 0
  qrTotalCnt.value = 0
  qrCurNo.value = ''
  qrNeedAuth.value = false
  qrModalOpen.value = true
}

function toggleQrTable(id: number) {
  if (qrExporting.value) return
  const idx = qrPickedIds.value.indexOf(id)
  if (idx >= 0) qrPickedIds.value.splice(idx, 1)
  else qrPickedIds.value.push(id)
}

function toggleQrPickAllArea() {
  if (qrExporting.value) return
  const ids = qrAreaTables.value.map((t: any) => Number(t.id))
  if (!ids.length) return
  if (qrAllAreaPicked.value) {
    const drop = new Set(ids)
    qrPickedIds.value = qrPickedIds.value.filter((x) => !drop.has(x))
  } else {
    qrPickedIds.value = Array.from(new Set([...qrPickedIds.value, ...ids]))
  }
}

function drawFitText(ctx: any, text: string, cx: number, y: number, maxW: number, initSize: number, minSize: number, weight: string, color: string, fontFamily: string) {
  let size = initSize
  ctx.fillStyle = color
  ctx.font = `${weight} ${size}px ${fontFamily}`
  while (size > minSize && ctx.measureText(text).width > maxW) {
    size = Math.max(minSize, Math.floor(size - Math.max(2, size * 0.08)))
    ctx.font = `${weight} ${size}px ${fontFamily}`
  }
  ctx.fillText(text, cx, y)
}

function drawMiniPoster(ctx: any, x: number, y: number, w: number, h: number, shopTitle: string, tbl: any, qrImgObj: any) {
  const FONT = 'Outfit, -apple-system, "PingFang SC", sans-serif'
  ctx.save()
  ctx.translate(x, y)
  const g = ctx.createLinearGradient(0, 0, 0, h)
  g.addColorStop(0, '#12121A'); g.addColorStop(1, '#060609')
  ctx.fillStyle = g
  ctx.fillRect(0, 0, w, h)
  ctx.strokeStyle = 'rgba(207,214,230,0.45)'
  ctx.lineWidth = Math.max(2, Math.round(w * 0.003))
  ctx.strokeRect(w * 0.035, h * 0.025, w * 0.93, h * 0.95)

  ctx.textAlign = 'center'
  ctx.textBaseline = 'alphabetic'
  // 1.0.12-rc2 P2-3：店名与长桌号（最长 16 字）按画布 84% 宽度自动缩字，严防穿出外框
  drawFitText(ctx, shopTitle || '1Kb', w / 2, h * 0.12, w * 0.84, Math.round(w * 0.045), Math.max(18, Math.round(w * 0.024)), '500', '#CFD6E6', FONT)
  drawFitText(ctx, String(tbl.no || ''), w / 2, h * 0.32, w * 0.84, Math.round(w * 0.22), Math.max(24, Math.round(w * 0.05)), '500', '#FFFFFF', FONT)

  ctx.fillStyle = '#E06478'
  ctx.fillRect(w / 2 - w * 0.06, h * 0.355, w * 0.12, Math.max(3, h * 0.004))

  const BS = Math.round(w * 0.62)
  const BX = Math.round((w - BS) / 2)
  const BY = Math.round(h * 0.41)
  ctx.fillStyle = '#FFFFFF'
  ctx.fillRect(BX, BY, BS, BS)

  let drewReal = false
  if (qrImgObj) {
    try {
      const pad = Math.round(BS * 0.08)
      ctx.drawImage(qrImgObj, BX + pad, BY + pad, BS - pad * 2, BS - pad * 2)
      drewReal = true
    } catch (_) {}
  }
  if (!drewReal && tbl.qrToken) {
    try {
      const mat = qrMatrix('pages/guest/index?scene=' + encodeURIComponent(String(tbl.qrToken)))
      const n = mat ? mat.length : 0
      if (n > 0) {
        const cell = Math.floor(BS / (n + 8))
        const size = cell * n
        const ox = BX + Math.round((BS - size) / 2)
        const oy = BY + Math.round((BS - size) / 2)
        ctx.fillStyle = '#000000'
        for (let r = 0; r < n; r++) {
          for (let c = 0; c < n; c++) {
            if (mat[r][c]) ctx.fillRect(ox + c * cell, oy + r * cell, cell, cell)
          }
        }
      }
    } catch (_) {}
  }
  ctx.fillStyle = '#F4F6FA'
  ctx.font = `500 ${Math.round(w * 0.048)}px ${FONT}`
  ctx.fillText('微信扫一扫 · 点酒买单', w / 2, h * 0.88)
  ctx.fillStyle = '#8E95A8'
  ctx.font = `400 ${Math.round(w * 0.032)}px ${FONT}`
  ctx.fillText(drewReal ? '1Kb' : '1Kb · 体验码', w / 2, h * 0.94)
  ctx.restore()
}

async function askTableQrBase64(tableId: number): Promise<string> {
  try {
    const got = getTableQrImage(tableId).then((r) => (r && r.mode === 'wxacode' && r.base64 ? String(r.base64) : ''), () => '')
    const timeout = new Promise<string>((res) => setTimeout(() => res(''), 5000))
    return await Promise.race([got, timeout])
  } catch (_) {
    return ''
  }
}

let batchQrTmpFile = ''
function dropBatchQrFile() {
  // #ifdef MP-WEIXIN
  if (batchQrTmpFile) {
    try { uni.getFileSystemManager().unlink({ filePath: batchQrTmpFile, fail: () => {} } as any) } catch (_) {}
  }
  // #endif
  batchQrTmpFile = ''
}

function loadCanvasImageWithTimeout(cvs: any, src: string, isH5: boolean): Promise<any> {
  return new Promise((resolve) => {
    let settled = false
    const done = (v: any) => { if (!settled) { settled = true; resolve(v) } }
    try {
      const im = isH5 ? new Image() : cvs.createImage()
      im.onload = () => done(im)
      im.onerror = () => done(null)
      setTimeout(() => done(null), 3000)
      im.src = src
    } catch (_) {
      done(null)
    }
  })
}

async function loadMpQrImage(cvs: any, b64: string, tableId: number): Promise<any> {
  const pure = b64.replace(/^data:image\/[a-zA-Z0-9.+-]+;base64,/, '').replace(/\s+/g, '')
  if (!pure) return null
  const mime = pure.slice(0, 4) === '/9j/' ? 'image/jpeg' : 'image/png'
  const direct = await loadCanvasImageWithTimeout(cvs, `data:${mime};base64,${pure}`, false)
  if (direct) return direct
  // #ifdef MP-WEIXIN
  const ext = mime === 'image/jpeg' ? 'jpg' : 'png'
  const tmpPath: string = await new Promise((resolve) => {
    try {
      const path = `${wx.env.USER_DATA_PATH}/batch-qr-${tableId}-${Date.now()}.${ext}`
      uni.getFileSystemManager().writeFile({
        filePath: path, data: pure, encoding: 'base64',
        success: () => { batchQrTmpFile = path; resolve(path) },
        fail: () => resolve(''),
      } as any)
    } catch (_) {
      resolve('')
    }
  })
  if (tmpPath) {
    return await loadCanvasImageWithTimeout(cvs, tmpPath, false)
  }
  // #endif
  return null
}

let batchZipTmpFile = ''
let activeZipTask: any = null
let activeZipAbort: AbortController | null = null
function unlinkMpFile(path: string) {
  // #ifdef MP-WEIXIN
  if (path) {
    try { uni.getFileSystemManager().unlink({ filePath: path, fail: () => {} } as any) } catch (_) {}
  }
  // #endif
}
function dropBatchZipFile() {
  unlinkMpFile(batchZipTmpFile)
  batchZipTmpFile = ''
}
function stopQrExport() {
  qrCancelFlag.value = true
  try { if (activeZipAbort) activeZipAbort.abort() } catch (_) {}
  activeZipAbort = null
  try { if (activeZipTask && typeof activeZipTask.abort === 'function') activeZipTask.abort() } catch (_) {}
  activeZipTask = null
}

onUnmounted(() => {
  stopQrExport()
  dropBatchQrFile()
  dropBatchZipFile()
})

async function startBatchQrZipExport(targets: any[], shopTitle: string) {
  if (targets.length > 100) {
    showToast('单次 ZIP 打包最多 100 桌，请按区域分批勾选', true)
    return
  }
  const ids = targets.map((t: any) => Number(t.id)).filter((n: number) => n > 0)
  const url = `${API_BASE}/bar/table/qr-zip?ids=${ids.join(',')}`
  const safeShop = String(shopTitle || '1Kb').replace(/[\\/:*?"<>|\s]+/g, '_')
  const zipFileName = `${safeShop}-桌台码(${ids.length}桌).zip`
  qrExporting.value = true
  qrCancelFlag.value = false
  qrDoneCnt.value = 0
  qrTotalCnt.value = ids.length
  qrCurNo.value = ''

  // #ifdef H5
  try {
    activeZipAbort = typeof AbortController !== 'undefined' ? new AbortController() : null
    const resp = await fetch(url, {
      headers: authHeader(),
      signal: activeZipAbort ? activeZipAbort.signal : undefined,
    })
    if (qrCancelFlag.value) return
    if (!resp.ok) {
      let msg = '打包 ZIP 失败，请重试'
      try { const j = await resp.json(); if (j && j.msg) msg = String(j.msg) } catch (_) {}
      showToast(msg, true)
      return
    }
    const ct = (resp.headers.get('content-type') || '').toLowerCase()
    if (!ct.includes('zip') && !ct.includes('octet-stream')) {
      let msg = '打包 ZIP 失败，请重试'
      try { const j = await resp.json(); if (j && j.msg) msg = String(j.msg) } catch (_) {}
      showToast(msg, true)
      return
    }
    const blob = await resp.blob()
    if (qrCancelFlag.value) return
    const objUrl = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = objUrl
    a.download = zipFileName
    a.click()
    setTimeout(() => URL.revokeObjectURL(objUrl), 5000)
    qrDoneCnt.value = ids.length
    showToast(`已下载 ${ids.length} 桌二维码 ZIP 打包文件`)
  } catch (e: any) {
    if (!qrCancelFlag.value && (!e || e.name !== 'AbortError')) {
      showToast('网络异常，ZIP 打包下载失败', true)
    }
  } finally {
    activeZipAbort = null
    qrExporting.value = false
  }
  // #endif

  // #ifdef MP-WEIXIN
  try {
    dropBatchZipFile()
    const baseDir = (typeof wx !== 'undefined' && wx.env && wx.env.USER_DATA_PATH) ? wx.env.USER_DATA_PATH : ''
    if (!baseDir) {
      showToast('当前环境不支持打包下载 ZIP，请改选「生成图片」', true)
      return
    }
    const targetPath = `${baseDir}/table-qr-${Date.now()}.zip`
    const dl: { ok: boolean; filePath: string; msg?: string } = await new Promise((resolve) => {
      activeZipTask = uni.downloadFile({
        url,
        header: authHeader(),
        filePath: targetPath,
        success: (res: any) => {
          const savedPath = (res && (res.filePath || res.tempFilePath)) || targetPath
          if (qrCancelFlag.value) {
            unlinkMpFile(savedPath)
            resolve({ ok: false, filePath: '' })
            return
          }
          // 1.1.2 P1-2：大小写不敏感校验 Content-Type，杜绝 Yudao HTTP 200 JSON 报错被当作损坏 .zip 发出
          const hdrs = (res && res.header) || {}
          let ct = ''
          for (const k of Object.keys(hdrs)) {
            if (String(k).toLowerCase() === 'content-type') {
              ct = String(hdrs[k] || '').toLowerCase()
              break
            }
          }
          const isZip = !!(res && res.statusCode === 200 && (ct.includes('zip') || ct.includes('octet-stream')))
          if (isZip) {
            resolve({ ok: true, filePath: savedPath })
            return
          }
          // 读取错误响应体中的 JSON msg 并立刻清理落盘异常文件
          try {
            uni.getFileSystemManager().readFile({
              filePath: savedPath,
              encoding: 'utf8',
              success: (rf: any) => {
                unlinkMpFile(savedPath)
                let msg = '服务端打包失败，请稍后重试'
                try {
                  const parsed = JSON.parse(String((rf && rf.data) || ''))
                  if (parsed && parsed.msg) msg = String(parsed.msg)
                } catch (_) {}
                resolve({ ok: false, filePath: '', msg })
              },
              fail: () => {
                unlinkMpFile(savedPath)
                resolve({ ok: false, filePath: '', msg: '服务端打包失败，请稍后重试' })
              },
            } as any)
          } catch (_) {
            unlinkMpFile(savedPath)
            resolve({ ok: false, filePath: '', msg: '服务端打包失败，请稍后重试' })
          }
        },
        fail: () => {
          unlinkMpFile(targetPath)
          resolve({ ok: false, filePath: '', msg: qrCancelFlag.value ? '' : '下载 ZIP 失败，请检查网络' })
        },
      })
    })
    activeZipTask = null
    if (qrCancelFlag.value) {
      if (dl.filePath) unlinkMpFile(dl.filePath)
      return
    }
    if (!dl.ok || !dl.filePath) {
      if (dl.msg) showToast(dl.msg, true)
      return
    }
    batchZipTmpFile = dl.filePath
    qrDoneCnt.value = ids.length
    if (typeof wx !== 'undefined' && typeof wx.shareFileMessage === 'function') {
      await new Promise<void>((resolve) => {
        wx.shareFileMessage({
          filePath: dl.filePath,
          fileName: zipFileName,
          success: () => { showToast(`已发送 ${ids.length} 桌二维码 ZIP 包`); resolve() },
          fail: (err: any) => {
            const em = String((err && err.errMsg) || '')
            if (!/cancel/i.test(em)) {
              showToast('当前环境不支持直接转发文件，请改选「生成图片」存相册', true)
            }
            resolve()
          },
        })
      })
    } else {
      showToast('已生成 ZIP，当前版本请改选「生成图片」存相册或用电脑浏览器下载', true)
    }
  } finally {
    activeZipTask = null
    qrExporting.value = false
  }
  // #endif

  // #ifndef H5
  // #ifndef MP-WEIXIN
  qrExporting.value = false
  showToast('当前平台暂不支持 ZIP 打包，请改选「生成图片」', true)
  // #endif
  // #endif
}

async function startBatchQrExport() {
  if (qrExporting.value) return
  const targets = tables.value.filter((t: any) => qrPickedIds.value.includes(Number(t.id)))
  if (!targets.length) return showToast('请先选择要下载桌台码的桌台', true)
  const shopTitle = state.shopName || (me as any).shopName || '1Kb'
  if (qrMode.value === 'zip') {
    await startBatchQrZipExport(targets, shopTitle)
    return
  }
  qrExporting.value = true
  qrCancelFlag.value = false
  qrNeedAuth.value = false
  qrDoneCnt.value = 0
  qrTotalCnt.value = targets.length

  // #ifdef H5
  try {
    // 1.0.12-rc2 P2-3：H5 按每张最多 24 桌（3×8，1716×6696 ≈ 11.5MP < WebKit 16.77MP 上限）分卷导出防 OOM 静默失败
    const PAGE_SIZE = 24
    const totalPages = Math.ceil(targets.length / PAGE_SIZE)
    let exportedPages = 0
    for (let page = 0; page < totalPages; page++) {
      if (qrCancelFlag.value) break
      const slice = targets.slice(page * PAGE_SIZE, (page + 1) * PAGE_SIZE)
      const cols = Math.min(3, slice.length)
      const rows = Math.ceil(slice.length / cols)
      const cw = 540, ch = 810, gap = 24
      const canvas = document.createElement('canvas')
      canvas.width = cols * cw + (cols + 1) * gap
      canvas.height = rows * ch + (rows + 1) * gap
      const ctx = canvas.getContext('2d')
      if (!ctx) {
        showToast('画布内存不足，请按区域分批导出', true)
        break
      }
      ctx.fillStyle = '#060609'
      ctx.fillRect(0, 0, canvas.width, canvas.height)
      for (let i = 0; i < slice.length; i++) {
        if (qrCancelFlag.value) break
        const tbl = slice[i]
        qrCurNo.value = String(tbl.no)
        const b64 = await askTableQrBase64(Number(tbl.id))
        let imgObj: any = null
        if (b64) {
          const pure = b64.replace(/^data:image\/[a-zA-Z0-9.+-]+;base64,/, '').replace(/\s+/g, '')
          const mime = pure.slice(0, 4) === '/9j/' ? 'image/jpeg' : 'image/png'
          imgObj = await loadCanvasImageWithTimeout(null, `data:${mime};base64,${pure}`, true)
        }
        const col = i % cols
        const row = Math.floor(i / cols)
        drawMiniPoster(ctx, gap + col * (cw + gap), gap + row * (ch + gap), cw, ch, shopTitle, tbl, imgObj)
        qrDoneCnt.value = page * PAGE_SIZE + i + 1
      }
      if (qrCancelFlag.value) break
      const a = document.createElement('a')
      a.href = canvas.toDataURL('image/png')
      const suffix = totalPages > 1 ? `-第${page + 1}卷(共${totalPages}卷)` : ''
      a.download = `${shopTitle}-桌台二维码合集(${slice.length}桌)${suffix}.png`
      a.click()
      exportedPages++
    }
    if (!qrCancelFlag.value && exportedPages > 0) {
      showToast(totalPages > 1 ? `已分 ${exportedPages} 张图导出全部 ${targets.length} 桌二维码` : `已导出 ${targets.length} 张桌台二维码合集图`)
    }
  } catch (_) {
    showToast('批量导出失败，请重试', true)
  } finally {
    qrExporting.value = false
  }
  // #endif

  // #ifndef H5
  try {
    const cvs: any = await new Promise((resolve) => {
      uni.createSelectorQuery().in(inst && inst.proxy).select('#batchQrCanvas').fields({ node: true, size: true } as any, (res: any) => {
        resolve(res && res.node ? res.node : null)
      }).exec()
    })
    if (!cvs) {
      showToast('画布初始化失败，请重试', true)
      qrExporting.value = false
      return
    }
    const W = 1080, H = 1620
    cvs.width = W; cvs.height = H
    const ctx = cvs.getContext('2d')
    let savedOk = 0
    for (let i = 0; i < targets.length; i++) {
      if (qrCancelFlag.value) break
      const tbl = targets[i]
      qrCurNo.value = String(tbl.no)
      const b64 = await askTableQrBase64(Number(tbl.id))
      let imgObj: any = null
      try {
        if (b64) {
          imgObj = await loadMpQrImage(cvs, b64, Number(tbl.id))
        }
        if (qrCancelFlag.value) break
        drawMiniPoster(ctx, 0, 0, W, H, shopTitle, tbl, imgObj)
      } finally {
        dropBatchQrFile()
      }
      if (qrCancelFlag.value) break
      const okOne = await new Promise<'ok' | 'auth' | 'err'>((resolve) => {
        ;(uni as any).canvasToTempFilePath({
          canvas: cvs, destWidth: W, destHeight: H, fileType: 'png',
          success: (r: any) => {
            if (qrCancelFlag.value) { resolve('err'); return }
            uni.saveImageToPhotosAlbum({
              filePath: r.tempFilePath,
              success: () => resolve('ok'),
              fail: (err: any) => resolve(/auth/i.test(String((err && err.errMsg) || '')) ? 'auth' : 'err'),
            })
          },
          fail: () => resolve('err'),
        }, inst && inst.proxy)
      })
      if (okOne === 'auth') {
        qrNeedAuth.value = true
        showToast('无相册写入权限，请先授权后再导出', true)
        break
      }
      if (okOne === 'ok') savedOk++
      qrDoneCnt.value = i + 1
    }
    if (!qrNeedAuth.value) {
      showToast(qrCancelFlag.value ? `已停止，成功保存 ${savedOk} 张桌贴码` : `已保存 ${savedOk}/${targets.length} 张桌贴码到相册`)
    }
  } finally {
    dropBatchQrFile()
    qrExporting.value = false
  }
  // #endif
}
function openAlbumSet() { (uni as any).openSetting({}) }

// ==================== 新增#5b：桌台商品规则（可见限制 / 开台必点 / 桌台限点） ====================
const ruleOpen = ref(false)
// 0=选桌台 1=可见限制 2=开台必点 3=桌台限点
const ruleTab = ref<number>(0)
const isRuleTabTables = computed(() => ruleTab.value === 0)
const isRuleTabVisible = computed(() => ruleTab.value === 1)
const isRuleTabMand = computed(() => ruleTab.value === 2)
const isRuleTabLimit = computed(() => ruleTab.value === 3)

const ruleAreaId = ref<number>(0)
const ruleTableIds = ref<number[]>([])
const ruleCatId = ref<number>(0)

// 1) 可见限制
const rVisMode = ref<number>(0)
const isVisModeAll = computed(() => rVisMode.value === 0)
const isVisModeOnly = computed(() => rVisMode.value === 1)
const isVisModeHide = computed(() => rVisMode.value === 2)
const rVisPids = ref<number[]>([])

// 2) 开台必点：productId -> { byTable, tableQty, byGuest, guestQty }
interface MandDraft {
  byTable: boolean
  tableQty: number
  byGuest: boolean
  guestQty: number
}
const rMandMap = ref<Record<number, MandDraft>>({})
const rMandCount = computed(() => Object.keys(rMandMap.value).length)

// 3) 桌台限点：productId -> maxQty
const rLimitMap = ref<Record<number, number>>({})
const rLimitCount = computed(() => Object.keys(rLimitMap.value).length)

const ruleAreaTables = computed<any[]>(() => {
  if (!ruleAreaId.value) return tables.value
  return tables.value.filter((t: any) => Number(t.areaId) === ruleAreaId.value)
})
const ruleAllAreaPicked = computed(() => {
  const list = ruleAreaTables.value
  return list.length > 0 && list.every((t: any) => ruleTableIds.value.includes(Number(t.id)))
})
const ruleCatProducts = computed<any[]>(() => {
  if (!ruleCatId.value) return shopProducts.value
  return shopProducts.value.filter((p: any) => Number(p.catId) === ruleCatId.value)
})
const ruleAllCatVisPicked = computed(() => {
  const list = ruleCatProducts.value
  return list.length > 0 && list.every((p: any) => rVisPids.value.includes(Number(p.id)))
})
const ruleSaveLabel = computed(() => {
  const n = ruleTableIds.value.length
  if (ruleTab.value === 1) return `保存「可见限制」到 ${n} 桌`
  if (ruleTab.value === 2) return `保存「开台必点」到 ${n} 桌`
  if (ruleTab.value === 3) return `保存「桌台限点」到 ${n} 桌`
  return `下一步：设规则 (已选 ${n} 桌) ›`
})

function loadRuleDraftFromTable(tableId: number) {
  const r = ruleOf(tableId)
  rVisMode.value = r && r.visibleMode != null ? Number(r.visibleMode) : 0
  rVisPids.value = r && Array.isArray(r.visibleProductIds) ? r.visibleProductIds.map((x: any) => Number(x)) : []
  const mm: Record<number, MandDraft> = {}
  if (r && Array.isArray(r.mandatoryItems)) {
    r.mandatoryItems.forEach((it: any) => {
      if (it && it.productId) {
        mm[Number(it.productId)] = {
          byTable: !!it.byTable,
          tableQty: Math.max(1, Number(it.tableQty) || 1),
          byGuest: !!it.byGuest,
          guestQty: Math.max(1, Number(it.guestQty) || 1),
        }
      }
    })
  }
  rMandMap.value = mm
  const lm: Record<number, number> = {}
  if (r && Array.isArray(r.qtyLimits)) {
    r.qtyLimits.forEach((it: any) => {
      if (it && it.productId && Number(it.maxQty) > 0) {
        lm[Number(it.productId)] = Number(it.maxQty)
      }
    })
  }
  rLimitMap.value = lm
}

function openRuleModal(presetTableId?: number) {
  ruleAreaId.value = activeAreaId.value || 0
  ruleCatId.value = 0
  if (presetTableId) {
    ruleTableIds.value = [Number(presetTableId)]
    loadRuleDraftFromTable(Number(presetTableId))
    ruleTab.value = 1
  } else {
    const first = visibleTables.value.length ? Number(visibleTables.value[0].id) : (tables.value.length ? Number(tables.value[0].id) : 0)
    ruleTableIds.value = first ? [first] : []
    if (first) loadRuleDraftFromTable(first)
    else {
      rVisMode.value = 0
      rVisPids.value = []
      rMandMap.value = {}
      rLimitMap.value = {}
    }
    ruleTab.value = 0
  }
  ruleOpen.value = true
}

function toggleRuleTable(id: number) {
  const idx = ruleTableIds.value.indexOf(id)
  if (idx >= 0) ruleTableIds.value.splice(idx, 1)
  else ruleTableIds.value.push(id)
  if (ruleTableIds.value.length === 1) {
    loadRuleDraftFromTable(ruleTableIds.value[0])
  }
}

function toggleRulePickAllArea() {
  const ids = ruleAreaTables.value.map((t: any) => Number(t.id))
  if (!ids.length) return
  if (ruleAllAreaPicked.value) {
    const drop = new Set(ids)
    ruleTableIds.value = ruleTableIds.value.filter((x) => !drop.has(x))
  } else {
    ruleTableIds.value = Array.from(new Set([...ruleTableIds.value, ...ids]))
  }
}

function toggleRuleVisProduct(pid: number) {
  const idx = rVisPids.value.indexOf(pid)
  if (idx >= 0) rVisPids.value.splice(idx, 1)
  else rVisPids.value.push(pid)
}

function toggleRuleVisAllCat() {
  const ids = ruleCatProducts.value.map((p: any) => Number(p.id))
  if (!ids.length) return
  if (ruleAllCatVisPicked.value) {
    const drop = new Set(ids)
    rVisPids.value = rVisPids.value.filter((x) => !drop.has(x))
  } else {
    rVisPids.value = Array.from(new Set([...rVisPids.value, ...ids]))
  }
}

function hasMand(pid: number): boolean {
  return !!rMandMap.value[pid]
}
function mandOf(pid: number): MandDraft {
  return rMandMap.value[pid] || { byTable: true, tableQty: 1, byGuest: false, guestQty: 1 }
}
function toggleMandProduct(pid: number) {
  const next = { ...rMandMap.value }
  if (next[pid]) {
    delete next[pid]
  } else {
    next[pid] = { byTable: true, tableQty: 1, byGuest: false, guestQty: 1 }
  }
  rMandMap.value = next
}
function toggleMandByTable(pid: number) {
  const cur = rMandMap.value[pid]
  if (!cur) return
  if (cur.byTable && !cur.byGuest) return showToast('至少保留「按桌台」或「按人数」一项', true)
  rMandMap.value = { ...rMandMap.value, [pid]: { ...cur, byTable: !cur.byTable, tableQty: Math.max(1, cur.tableQty || 1) } }
}
function toggleMandByGuest(pid: number) {
  const cur = rMandMap.value[pid]
  if (!cur) return
  if (cur.byGuest && !cur.byTable) return showToast('至少保留「按桌台」或「按人数」一项', true)
  rMandMap.value = { ...rMandMap.value, [pid]: { ...cur, byGuest: !cur.byGuest, guestQty: Math.max(1, cur.guestQty || 1) } }
}
function stepMandQty(pid: number, kind: number, delta: number) {
  const cur = rMandMap.value[pid]
  if (!cur) return
  if (kind === 1) {
    const n = Math.max(1, Math.min(99, (cur.tableQty || 1) + delta))
    rMandMap.value = { ...rMandMap.value, [pid]: { ...cur, tableQty: n } }
  } else {
    const n = Math.max(1, Math.min(99, (cur.guestQty || 1) + delta))
    rMandMap.value = { ...rMandMap.value, [pid]: { ...cur, guestQty: n } }
  }
}

function limitOf(pid: number): number {
  return rLimitMap.value[pid] || 0
}
function toggleLimitProduct(pid: number) {
  const next = { ...rLimitMap.value }
  if (next[pid]) delete next[pid]
  else next[pid] = 1
  rLimitMap.value = next
}
function stepLimitQty(pid: number, delta: number) {
  const cur = rLimitMap.value[pid] || 0
  const n = Math.max(0, Math.min(999, cur + delta))
  const next = { ...rLimitMap.value }
  if (n <= 0) delete next[pid]
  else next[pid] = n
  rLimitMap.value = next
}

async function onRulePrimaryClick() {
  if (!ruleTableIds.value.length) return showToast('请先选择至少一张桌台', true)
  if (ruleTab.value === 0) {
    ruleTab.value = 1
    return
  }
  if (ruleTab.value === 1) {
    await shopBatchSaveTableRules({
      tableIds: ruleTableIds.value.slice(),
      patchVisible: true,
      visibleMode: rVisMode.value,
      visibleProductIds: rVisMode.value === 0 ? [] : rVisPids.value.slice(),
    })
    return
  }
  if (ruleTab.value === 2) {
    const items = Object.keys(rMandMap.value).map((k) => {
      const pid = Number(k)
      const d = rMandMap.value[pid]
      return {
        productId: pid,
        byTable: !!d.byTable,
        tableQty: d.byTable ? Math.max(1, Math.min(99, Number(d.tableQty) || 1)) : 0,
        byGuest: !!d.byGuest,
        guestQty: d.byGuest ? Math.max(1, Math.min(99, Number(d.guestQty) || 1)) : 0,
      }
    })
    await shopBatchSaveTableRules({
      tableIds: ruleTableIds.value.slice(),
      patchMandatory: true,
      mandatoryItems: items,
    })
    return
  }
  if (ruleTab.value === 3) {
    const limits = Object.keys(rLimitMap.value).map((k) => ({
      productId: Number(k),
      maxQty: Math.max(1, Math.min(999, Number(rLimitMap.value[Number(k)]) || 1)),
    }))
    await shopBatchSaveTableRules({
      tableIds: ruleTableIds.value.slice(),
      patchLimits: true,
      qtyLimits: limits,
    })
  }
}
</script>

<template>
  <view v-if="live.on" class="flex-1 flex flex-col overflow-hidden fade-in" data-qa="shop-tables-view">
    <view class="k63-sub-head" style="padding-right:var(--cap-right, 112px);">
      <view class="flex items-center gap-2 min-w-0">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" data-qa="shop-back" @click="qrCancelFlag = true; closeShopScreen()">‹</view>
        <view class="min-w-0">
          <view class="text-sm font-semibold text-[#F4F6FA] truncate">桌台管理</view>
          <view class="text-[10px] text-[#8E95A8]">共 {{ tables.length }} 桌 · 点桌台改人数/低消/桌贴码</view>
        </view>
      </view>
    </view>

    <!-- 顶部 5 按钮：新增桌台 / 批量加台 / 桌台规则 / 开台例送 / 下载桌码 -->
    <view class="px-3.5 pb-2.5 grid grid-cols-5 gap-1 shrink-0">
      <view class="as-btn py-2 rounded-full btn-dark text-[10px] text-center text-[#CFD6E6] truncate" data-qa="shop-table-add" @click="openAddTableModal()">+ 加台</view>
      <view class="as-btn py-2 rounded-full btn-silver text-[10px] text-center font-medium truncate" data-qa="shop-table-batch-add" @click="openBatchModal()">批量加台</view>
      <view class="as-btn py-2 rounded-full btn-dark text-[10px] text-center text-[#F4F6FA] border border-white/[0.11] truncate" data-qa="shop-table-rules-btn" @click="openRuleModal()">桌台规则</view>
      <view
        class="as-btn py-2 rounded-full text-[10px] text-center flex items-center justify-center gap-1 truncate"
        :class="openGiftOn ? 'btn-silver font-medium' : 'btn-dark text-[#F4F6FA] border border-white/[0.11]'"
        data-qa="shop-table-open-gift"
        @click="openShopOpenGiftSheet()"
      >
        <view v-if="openGiftOn" class="w-1.5 h-1.5 rounded-full bg-[#C4253D] shrink-0"></view>
        <text class="min-w-0 truncate">开台例送</text>
      </view>
      <view class="as-btn py-2 rounded-full btn-vapor text-[10px] text-center font-medium truncate" data-qa="shop-table-qr-batch" @click="openBatchQrModal()">下载桌码</view>
    </view>

    <!-- 1.0.12 新增#5：左区域竖列 + 右桌台卡片网格（零嵌套滚动） -->
    <view class="flex-1 flex overflow-hidden border-t border-white/[0.06]" style="min-height:0;">
      <!-- 左：区域竖列 -->
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="shrink-0 no-scrollbar border-r border-white/[0.06] bg-[#08080C]" style="width:90px;height:100%;">
        <view class="p-2 space-y-1.5 pb-8">
          <view
            class="px-2 py-2 rounded-xl text-[10.5px] text-center font-medium text-[#E5E8F0] border border-white/[0.14] bg-white/[0.06]"
            data-qa="shop-tables-add-area"
            @click="areaAddName = ''; areaAddOpen = true"
          >+ 区域</view>
          <view
            class="px-2 py-2.5 rounded-xl text-[11px] truncate"
            :class="activeAreaId === 0 ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'"
            data-qa="shop-tables-area-all"
            @click="activeAreaId = 0"
          >全部 ({{ areaCount(0) }})</view>
          <view
            v-for="a in areas"
            :key="a.id"
            class="px-2 py-2.5 rounded-xl text-[11px] truncate"
            :class="activeAreaId === Number(a.id) ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'"
            :data-qa="'shop-tables-area-' + a.id"
            @click="activeAreaId = Number(a.id)"
          >{{ a.name }} ({{ areaCount(Number(a.id)) }})</view>
        </view>
      </scroll-view>

      <!-- 右：当前区域桌台列表 -->
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 no-scrollbar" style="height:100%;">
        <view class="p-3 pb-8">
          <view v-if="activeArea" class="px-3 py-2 rounded-xl bg-white/[0.03] border border-white/[0.06] flex items-center justify-between gap-2" style="margin-bottom:10px;" data-qa="shop-tables-area-bar">
            <view class="min-w-0">
              <text class="text-xs font-medium text-[#E5E8F0] truncate">{{ activeArea.name }}</text>
              <text class="text-[10px] text-[#8E95A8] ml-1.5 font-mono-num">{{ areaCount(Number(activeArea.id)) }} 桌</text>
            </view>
            <view
              class="as-btn px-2.5 py-1 rounded-full bg-[#C4253D]/15 border border-[#C4253D]/35 text-[10.5px] text-[#E06478] shrink-0"
              data-qa="shop-tables-del-area"
              @click="askDeleteArea(activeArea)"
            >删除区域</view>
          </view>
          <view v-if="!visibleTables.length" class="py-12 text-center text-xs text-[#7D8498]">该区域暂无桌台，点上方「批量加台」快速建立</view>
          <view v-else class="grid grid-cols-2 gap-2">
            <view
              v-for="t in visibleTables"
              :key="t.id"
              class="k63-sm-card text-left flex flex-col justify-between gap-1.5"
              :data-qa="'shop-table-' + t.no"
              @click="openEditTableMinModal(t.id)"
            >
              <view class="flex items-start justify-between gap-1">
                <view class="min-w-0">
                  <view class="flex items-center gap-1.5">
                    <text class="font-mono-num text-[15px] font-semibold text-[#F4F6FA] truncate">{{ t.no }}</text>
                    <text class="text-[9.5px] font-mono-num px-1.5 py-0.5 rounded bg-white/[0.06] text-[#9DA4B8] shrink-0">{{ t.seats || 2 }}人</text>
                  </view>
                  <view class="text-[10.5px] mt-0.5 font-mono-num truncate" :class="t.minSpend > 0 ? 'k63-c-amber' : 'k63-c-muted'">{{ t.minSpend > 0 ? '低消 ' + fmt(t.minSpend) : '无低消' }}</view>
                  <view v-if="t.perfThreshold > 0 && (t.perfThresholdMkt || t.perfThresholdWaiter)" class="text-[10px] mt-0.5 font-mono-num truncate text-[#CFD6E6]" :data-qa="'shop-table-perf-' + t.no">满 {{ fmt(t.perfThreshold) }} 起算{{ t.perfThresholdMkt && t.perfThresholdWaiter ? '' : (t.perfThresholdMkt ? '(仅营销)' : '(仅点单)') }}</view>
                </view>
                <view class="as-btn px-2 py-0.5 rounded-full btn-dark text-[9.5px] text-[#CFD6E6] shrink-0" :data-qa="'shop-table-rule-' + t.no" @click.stop="openRuleModal(Number(t.id))">规则</view>
              </view>
              <view v-if="ruleVisLabel(Number(t.id)) || ruleMandCount(Number(t.id)) > 0 || ruleLimitCount(Number(t.id)) > 0" class="flex flex-wrap gap-1">
                <text v-if="ruleVisLabel(Number(t.id))" class="px-1.5 py-0.5 rounded bg-white/[0.06] text-[9px] text-[#CFD6E6]">{{ ruleVisLabel(Number(t.id)) }}</text>
                <text v-if="ruleMandCount(Number(t.id)) > 0" class="px-1.5 py-0.5 rounded bg-white/[0.06] text-[9px] text-[#E5687D]">必点{{ ruleMandCount(Number(t.id)) }}</text>
                <text v-if="ruleLimitCount(Number(t.id)) > 0" class="px-1.5 py-0.5 rounded bg-white/[0.06] text-[9px] text-[#9DA4B8]">限点{{ ruleLimitCount(Number(t.id)) }}</text>
              </view>
            </view>
          </view>
        </view>
      </scroll-view>
    </view>

    <!-- 1.1.3 #3：删除区域二次确认弹层 -->
    <view v-if="areaDelTarget" class="absolute inset-0 z-40 flex items-center justify-center p-5" data-qa="shop-area-del-confirm">
      <view class="absolute inset-0 bg-black/80" @click="areaDelTarget = null"></view>
      <view class="relative z-10 w-full max-w-[310px] rounded-2xl bg-[#101016] border border-[#C4253D]/35 p-5 space-y-3">
        <view class="text-sm font-semibold text-[#F4F6FA]">确认删除区域「{{ areaDelTarget.name }}」？</view>
        <view class="text-xs text-[#9DA4B8] leading-relaxed">仅空区域可删除，删除后不可恢复。</view>
        <view class="grid grid-cols-2 gap-2 pt-1">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="areaDelTarget = null">取消</view>
          <view class="as-btn py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" data-qa="shop-area-del-ok" @click="confirmDeleteArea()">确认删除</view>
        </view>
      </view>
    </view>

    <!-- 1.0.12 新增#5c：批量新增桌台抽屉（k63-td-tall + k64-safe-b） -->
    <view v-if="batchOpen" class="absolute inset-0 z-30 flex flex-col justify-end" data-qa="shop-table-batch-modal">
      <view class="absolute inset-0 bg-black/80" @click="batchOpen = false"></view>
      <view class="relative z-10 w-full sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-4 k63-td-tall flex flex-col overflow-hidden k64-safe-b">
        <view class="flex items-center gap-2.5 pb-2.5 shrink-0">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-sm flex items-center justify-center shrink-0" data-qa="shop-table-batch-back" @click="batchOpen = false">‹</view>
          <view class="min-w-0 flex-1">
            <view class="text-sm font-semibold text-[#F4F6FA]">批量新增桌台</view>
            <view class="text-[10px] text-[#8E95A8] mt-0.5">按序号自动跳过忌讳数字并批量生成专属桌码</view>
          </view>
        </view>

        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
          <view class="space-y-3 pb-4">
            <view class="space-y-1.5">
              <view class="text-[10.5px] text-[#8E95A8]">所属区域</view>
              <view class="flex flex-wrap gap-1.5">
                <view v-for="a in areas" :key="'ba-' + a.id" class="as-btn px-3 py-1.5 rounded-full text-xs" :class="bAreaId === Number(a.id) ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" @click="bAreaId = Number(a.id)">{{ a.name }}</view>
              </view>
            </view>

            <view class="grid grid-cols-2 gap-2">
              <view class="space-y-1">
                <view class="text-[10.5px] text-[#8E95A8]">桌台人数（默认 2 人）</view>
                <input type="number" :maxlength="2" :value="bSeats" placeholder="2" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="bSeats = val($event)" />
              </view>
              <view class="space-y-1">
                <view class="text-[10.5px] text-[#8E95A8]">最低消费（元，选填）</view>
                <input type="digit" :value="bMin" placeholder="0（无低消）" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="bMin = val($event)" />
              </view>
            </view>

            <view class="p-3 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-2">
              <view class="flex items-center justify-between gap-2">
                <text class="text-[10.5px] text-[#E5E8F0]">满额起算营业计提业绩（选填）</text>
                <text class="text-[9.5px] text-[#7D8498]">0 为不限</text>
              </view>
              <input type="digit" :value="bPerfThreshold" placeholder="满多少元起算业绩（元）" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#101016] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="batch-tbl-perf-threshold" @input="bPerfThreshold = val($event)" />
              <view class="grid grid-cols-2 gap-1.5">
                <view class="as-btn py-1.5 rounded-full text-[10.5px] text-center" :class="bPerfMkt ? 'btn-silver font-semibold' : 'btn-dark text-[#8E95A8]'" data-qa="batch-tbl-perf-mkt" @click="bPerfMkt = !bPerfMkt">{{ bPerfMkt ? '☑ 营销业绩' : '☐ 营销业绩' }}</view>
                <view class="as-btn py-1.5 rounded-full text-[10.5px] text-center" :class="bPerfWaiter ? 'btn-silver font-semibold' : 'btn-dark text-[#8E95A8]'" data-qa="batch-tbl-perf-waiter" @click="bPerfWaiter = !bPerfWaiter">{{ bPerfWaiter ? '☑ 点单业绩' : '☐ 点单业绩' }}</view>
              </view>
            </view>

            <view class="grid grid-cols-2 gap-2">
              <view class="space-y-1">
                <view class="text-[10.5px] text-[#8E95A8]">名称前缀（选填，如 A / V）</view>
                <input type="text" :maxlength="8" :value="bPrefix" placeholder="如 A / K / V" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="batch-tbl-prefix" @input="bPrefix = val($event)" />
              </view>
              <view class="space-y-1">
                <view class="text-[10.5px] text-[#8E95A8]">名称后缀（选填）</view>
                <input type="text" :maxlength="8" :value="bSuffix" placeholder="如 号 / 座" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" @input="bSuffix = val($event)" />
              </view>
            </view>

            <view class="grid grid-cols-2 gap-2">
              <view class="space-y-1">
                <view class="text-[10.5px] text-[#8E95A8]">起始序号（支持前导 0，如 01）</view>
                <input type="text" :maxlength="6" :value="bStart" placeholder="如 1 或 01" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="batch-tbl-start" @input="bStart = val($event).replace(/\D/g, '')" />
              </view>
              <view class="space-y-1">
                <view class="text-[10.5px] text-[#8E95A8]">终止序号（限数字）</view>
                <input type="text" :maxlength="6" :value="bEnd" placeholder="如 10" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="batch-tbl-end" @input="bEnd = val($event).replace(/\D/g, '')" />
              </view>
            </view>

            <view class="space-y-1">
              <view class="text-[10.5px] text-[#8E95A8]">不包含数字（逗号隔开，如 4,7）</view>
              <input type="text" :maxlength="64" :value="bExclude" placeholder="如 4,7（留空则不跳过）" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="batch-tbl-exclude" @input="bExclude = val($event)" />
            </view>

            <view class="p-3 rounded-2xl bg-[#08080C] border border-white/[0.08] space-y-1.5">
              <view class="text-[10.5px] text-[#CFD6E6]">
                {{ batchPreview.err ? batchPreview.err : ('实时预览 · 将生成 ' + batchPreview.list.length + ' 张桌台：') }}
              </view>
              <view v-if="!batchPreview.err" class="flex flex-wrap gap-1">
                <text v-for="no in batchPreview.list.slice(0, 24)" :key="'pv-' + no" class="px-2 py-0.5 rounded bg-white/[0.06] font-mono-num text-[10.5px] text-[#F4F6FA]">{{ no }}</text>
                <text v-if="batchPreview.list.length > 24" class="text-[10px] text-[#8E95A8]">…等共 {{ batchPreview.list.length }} 桌</text>
              </view>
            </view>
          </view>
        </scroll-view>

        <view class="grid grid-cols-2 gap-2 pt-3 border-t border-white/[0.06] shrink-0">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="batchOpen = false">取消</view>
          <view class="as-btn py-2.5 rounded-full btn-vapor text-xs text-center font-medium" data-qa="batch-tbl-confirm" @click="commitBatchCreate()">确认批量新增 ({{ batchPreview.list.length }})</view>
        </view>
      </view>
    </view>

    <!-- 1.0.12 新增#5d（5A）：批量下载桌台二维码抽屉（默认全选 + 串行保存带进度） -->
    <view v-if="qrModalOpen" class="absolute inset-0 z-30 flex flex-col justify-end" data-qa="shop-table-qr-modal">
      <view class="absolute inset-0 bg-black/80" @click="!qrExporting && (qrModalOpen = false)"></view>
      <view class="relative z-10 w-full sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-4 k63-td-tall flex flex-col overflow-hidden k64-safe-b">
        <view class="flex items-center gap-2.5 pb-2.5 shrink-0">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-sm flex items-center justify-center shrink-0" data-qa="shop-table-qr-back" @click="!qrExporting && (qrModalOpen = false)">‹</view>
          <view class="min-w-0 flex-1">
            <view class="text-sm font-semibold text-[#F4F6FA]">批量下载桌台二维码</view>
            <view class="text-[10px] text-[#8E95A8] mt-0.5">默认全选 · 已选 {{ qrPickedIds.length }}/{{ tables.length }} 桌</view>
          </view>
        </view>

        <!-- 1.1.2 #2c：下载方式二选一（生成图片存相册 / 直接打包 ZIP 转发微信） -->
        <view class="grid grid-cols-2 gap-1.5 pb-2 shrink-0" data-qa="shop-table-qr-mode-bar">
          <view
            class="as-btn py-2 px-2 rounded-xl text-[11px] text-center"
            :class="isQrImageMode ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'"
            data-qa="shop-table-qr-mode-img"
            @click="!qrExporting && (qrMode = 'image')"
          >生成图片（存相册）</view>
          <view
            class="as-btn py-2 px-2 rounded-xl text-[11px] text-center"
            :class="isQrZipMode ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'"
            data-qa="shop-table-qr-mode-zip"
            @click="!qrExporting && (qrMode = 'zip')"
          >打包 ZIP（发微信/打印）</view>
        </view>

        <view class="flex items-center justify-between gap-2 pb-2 shrink-0">
          <view class="flex items-center gap-1.5 flex-wrap flex-1 min-w-0">
            <view class="as-btn px-2.5 py-1 rounded-full text-[10.5px]" :class="qrAreaId === 0 ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" @click="qrAreaId = 0">全部</view>
            <view v-for="a in areas" :key="'qa-' + a.id" class="as-btn px-2.5 py-1 rounded-full text-[10.5px]" :class="qrAreaId === Number(a.id) ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" @click="qrAreaId = Number(a.id)">{{ a.name }}</view>
          </view>
          <view class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10.5px] text-[#CFD6E6] shrink-0" @click="toggleQrPickAllArea()">{{ qrAllAreaPicked ? '取消本区' : '全选本区' }}</view>
        </view>

        <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 overflow-y-auto no-scrollbar" style="height:0;min-height:0;">
          <view class="grid grid-cols-3 gap-2 pb-4">
            <view
              v-for="t in qrAreaTables"
              :key="'qt-' + t.id"
              class="px-2.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.08] flex items-center justify-between gap-1"
              :style="qrPickedIds.includes(Number(t.id)) ? 'background:rgba(207,214,230,0.12);border-color:rgba(207,214,230,0.4);' : ''"
              @click="toggleQrTable(Number(t.id))"
            >
              <text class="font-mono-num text-xs text-[#F4F6FA] truncate">{{ t.no }}</text>
              <text class="font-mono-num text-xs shrink-0" :class="qrPickedIds.includes(Number(t.id)) ? 'text-[#F4F6FA]' : 'text-[#6A6E80]'">{{ qrPickedIds.includes(Number(t.id)) ? '☑' : '☐' }}</text>
            </view>
          </view>
        </scroll-view>

        <view v-if="qrExporting" class="py-2 px-3 mb-2 rounded-xl bg-white/[0.05] flex items-center justify-between text-xs shrink-0">
          <text class="text-[#CFD6E6] font-mono-num">{{ isQrZipMode ? ('正在打包 ZIP（共 ' + qrTotalCnt + ' 桌）…') : ('正在导出 ' + qrDoneCnt + '/' + qrTotalCnt + ' · ' + qrCurNo + ' 桌…') }}</text>
          <view class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10.5px] text-[#E5687D]" @click="stopQrExport()">停止</view>
        </view>
        <view v-if="qrNeedAuth" class="py-2 px-3 mb-2 rounded-xl bg-white/[0.05] flex items-center justify-between gap-2 text-[10.5px] shrink-0">
          <text class="text-[#E5687D]">需要相册写入权限才能批量存桌贴码</text>
          <view class="as-btn px-3 py-1 rounded-full btn-silver text-[10.5px] shrink-0" @click="openAlbumSet()">去授权</view>
        </view>

        <view class="grid grid-cols-2 gap-2 pt-2.5 border-t border-white/[0.06] shrink-0">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="!qrExporting && (qrModalOpen = false)">关闭</view>
          <view class="as-btn py-2.5 rounded-full btn-vapor text-xs text-center font-medium" data-qa="shop-table-qr-export-btn" @click="startBatchQrExport()">{{ qrExporting ? (qrMode === 'zip' ? '打包中…' : '导出中…') : (qrMode === 'zip' ? ('打包 ZIP (' + qrPickedIds.length + ')') : ('生成图片 (' + qrPickedIds.length + ')')) }}</view>
        </view>

        <!-- #ifndef H5 -->
        <!-- 小程序离屏 2D 画布（串行绘制 1080×1620 桌贴码防 OOM） -->
        <canvas type="2d" id="batchQrCanvas" style="position:fixed;left:-9999px;top:-9999px;width:200px;height:300px;"></canvas>
        <!-- #endif -->
      </view>
    </view>

    <!-- 1.0.12 Part B2（新增#5b）：桌台规则设置抽屉（可见限制 / 开台必点 / 桌台限点，支持多桌批量与局部保存） -->
    <view v-if="ruleOpen" class="absolute inset-0 z-30 flex flex-col justify-end" data-qa="shop-table-rule-modal">
      <view class="absolute inset-0 bg-black/80" @click="ruleOpen = false"></view>
      <view class="relative z-10 w-full sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-4 k63-td-tall flex flex-col overflow-hidden k64-safe-b">
        <view class="flex items-center gap-2.5 pb-2 shrink-0">
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-sm flex items-center justify-center shrink-0" data-qa="shop-table-rule-back" @click="ruleOpen = false">‹</view>
          <view class="min-w-0 flex-1">
            <view class="text-sm font-semibold text-[#F4F6FA]">桌台规则设置</view>
            <view class="text-[10px] text-[#8E95A8] mt-0.5">已选 {{ ruleTableIds.length }} 桌 · 各页签独立保存不互相覆盖</view>
          </view>
        </view>

        <!-- 4 顶栏页签 -->
        <view class="grid grid-cols-4 gap-1 pb-2.5 shrink-0">
          <view class="as-btn py-1.5 rounded-full text-[10.5px] text-center" :class="isRuleTabTables ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" data-qa="rule-tab-tables" @click="ruleTab = 0">选桌({{ ruleTableIds.length }})</view>
          <view class="as-btn py-1.5 rounded-full text-[10.5px] text-center" :class="isRuleTabVisible ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" data-qa="rule-tab-visible" @click="ruleTab = 1">可见限制</view>
          <view class="as-btn py-1.5 rounded-full text-[10.5px] text-center" :class="isRuleTabMand ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" data-qa="rule-tab-mand" @click="ruleTab = 2">必点({{ rMandCount }})</view>
          <view class="as-btn py-1.5 rounded-full text-[10.5px] text-center" :class="isRuleTabLimit ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" data-qa="rule-tab-limit" @click="ruleTab = 3">限点({{ rLimitCount }})</view>
        </view>

        <!-- Tab 0：选择目标桌台（左区域 + 右桌台多选） -->
        <view v-if="isRuleTabTables" class="flex-1 flex flex-col overflow-hidden" style="min-height:0;">
          <view class="flex items-center justify-between pb-2 shrink-0">
            <text class="text-[10.5px] text-[#8E95A8]">可多选桌台批量套用同一规则</text>
            <view class="flex items-center gap-1.5">
              <view class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10px] text-[#CFD6E6]" @click="toggleRulePickAllArea()">{{ ruleAllAreaPicked ? '取消本区' : '全选本区' }}</view>
              <view class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10px] text-[#8E95A8]" @click="ruleTableIds = []">清空</view>
            </view>
          </view>
          <view class="flex-1 flex overflow-hidden rounded-2xl border border-white/[0.08] bg-[#08080C]" style="min-height:0;">
            <scroll-view scroll-y enhanced :show-scrollbar="false" class="shrink-0 no-scrollbar border-r border-white/[0.06]" style="width:82px;height:100%;">
              <view class="p-1.5 space-y-1">
                <view class="px-2 py-2 rounded-lg text-[10.5px] truncate" :class="ruleAreaId === 0 ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'" @click="ruleAreaId = 0">全部</view>
                <view v-for="a in areas" :key="'ra-' + a.id" class="px-2 py-2 rounded-lg text-[10.5px] truncate" :class="ruleAreaId === Number(a.id) ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'" @click="ruleAreaId = Number(a.id)">{{ a.name }}</view>
              </view>
            </scroll-view>
            <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 no-scrollbar" style="height:100%;">
              <view class="p-2 grid grid-cols-2 gap-1.5 pb-4">
                <view
                  v-for="t in ruleAreaTables"
                  :key="'rt-' + t.id"
                  class="px-2.5 py-2 rounded-xl bg-[#101016] border border-white/[0.08] flex items-center justify-between gap-1"
                  :style="ruleTableIds.includes(Number(t.id)) ? 'background:rgba(207,214,230,0.12);border-color:rgba(207,214,230,0.4);' : ''"
                  @click="toggleRuleTable(Number(t.id))"
                >
                  <view class="min-w-0">
                    <view class="font-mono-num text-xs text-[#F4F6FA] truncate">{{ t.no }}</view>
                    <view v-if="ruleVisLabel(Number(t.id)) || ruleMandCount(Number(t.id)) > 0 || ruleLimitCount(Number(t.id)) > 0" class="text-[9px] text-[#8E95A8] truncate">
                      {{ [ruleVisLabel(Number(t.id)), ruleMandCount(Number(t.id)) > 0 ? ('必' + ruleMandCount(Number(t.id))) : '', ruleLimitCount(Number(t.id)) > 0 ? ('限' + ruleLimitCount(Number(t.id))) : ''].filter(Boolean).join('·') }}
                    </view>
                  </view>
                  <text class="font-mono-num text-xs shrink-0" :class="ruleTableIds.includes(Number(t.id)) ? 'text-[#F4F6FA]' : 'text-[#6A6E80]'">{{ ruleTableIds.includes(Number(t.id)) ? '☑' : '☐' }}</text>
                </view>
              </view>
            </scroll-view>
          </view>
        </view>

        <!-- Tab 1：桌台限制（限制商品可见） -->
        <view v-if="isRuleTabVisible" class="flex-1 flex flex-col overflow-hidden" style="min-height:0;">
          <view class="grid grid-cols-3 gap-1.5 pb-2 shrink-0">
            <view class="as-btn py-1.5 rounded-xl text-[10.5px] text-center" :class="isVisModeAll ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" @click="rVisMode = 0">不限（全可见）</view>
            <view class="as-btn py-1.5 rounded-xl text-[10.5px] text-center" :class="isVisModeOnly ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" @click="rVisMode = 1">仅所选可见</view>
            <view class="as-btn py-1.5 rounded-xl text-[10.5px] text-center" :class="isVisModeHide ? 'btn-silver font-semibold' : 'btn-dark text-[#9DA4B8]'" @click="rVisMode = 2">隐藏所选</view>
          </view>
          <view v-if="isVisModeAll" class="flex-1 flex items-center justify-center rounded-2xl border border-white/[0.08] bg-[#08080C] p-6 text-center">
            <view class="space-y-1.5">
              <view class="text-xs font-medium text-[#CFD6E6]">当前设为「不限制」</view>
              <view class="text-[10.5px] text-[#7D8498]">所选桌台可点全店在售商品；如需按包厢/散台隔离酒单，请切换「仅所选可见」或「隐藏所选」</view>
            </view>
          </view>
          <template v-else>
            <view class="flex items-center justify-between pb-1.5 shrink-0">
              <text class="text-[10.5px] text-[#8E95A8]">{{ isVisModeOnly ? '勾选允许点单的商品' : '勾选本桌隐藏的商品' }}（已选 {{ rVisPids.length }} 款）</text>
              <view class="as-btn px-2.5 py-0.5 rounded-full btn-dark text-[10px] text-[#CFD6E6]" @click="toggleRuleVisAllCat()">{{ ruleAllCatVisPicked ? '取消本类' : '全选本类' }}</view>
            </view>
            <view class="flex-1 flex overflow-hidden rounded-2xl border border-white/[0.08] bg-[#08080C]" style="min-height:0;">
              <scroll-view scroll-y enhanced :show-scrollbar="false" class="shrink-0 no-scrollbar border-r border-white/[0.06]" style="width:82px;height:100%;">
                <view class="p-1.5 space-y-1">
                  <view class="px-2 py-2 rounded-lg text-[10.5px] truncate" :class="ruleCatId === 0 ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'" @click="ruleCatId = 0">全部</view>
                  <view v-for="c in shopCats" :key="'vc-' + c.id" class="px-2 py-2 rounded-lg text-[10.5px] truncate" :class="ruleCatId === Number(c.id) ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'" @click="ruleCatId = Number(c.id)">{{ c.name }}</view>
                </view>
              </scroll-view>
              <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 no-scrollbar" style="height:100%;">
                <view class="p-2 space-y-1.5 pb-4">
                  <view
                    v-for="p in ruleCatProducts"
                    :key="'vp-' + p.id"
                    class="px-2.5 py-2 rounded-xl bg-[#101016] border border-white/[0.08] flex items-center justify-between gap-2"
                    :style="rVisPids.includes(Number(p.id)) ? 'background:rgba(207,214,230,0.12);border-color:rgba(207,214,230,0.4);' : ''"
                    @click="toggleRuleVisProduct(Number(p.id))"
                  >
                    <view class="min-w-0">
                      <view class="text-xs text-[#F4F6FA] truncate">{{ p.name }}</view>
                      <view class="text-[10px] text-[#7D8498] font-mono-num">{{ fmt(p.price) }}</view>
                    </view>
                    <text class="font-mono-num text-xs shrink-0" :class="rVisPids.includes(Number(p.id)) ? 'text-[#F4F6FA]' : 'text-[#6A6E80]'">{{ rVisPids.includes(Number(p.id)) ? '☑' : '☐' }}</text>
                  </view>
                </view>
              </scroll-view>
            </view>
          </template>
        </view>

        <!-- Tab 2：开台必点（支持按桌台 / 按人数 / 同时生效） -->
        <view v-if="isRuleTabMand" class="flex-1 flex flex-col overflow-hidden" style="min-height:0;">
          <view class="flex items-center justify-between pb-1.5 shrink-0">
            <text class="text-[10.5px] text-[#8E95A8]">店员正式开台自动落账 · 可同时勾选按桌+按人数</text>
            <view v-if="rMandCount > 0" class="as-btn px-2 py-0.5 rounded-full btn-dark text-[10px] text-[#E5687D]" @click="rMandMap = {}">清空</view>
          </view>
          <view class="flex-1 flex overflow-hidden rounded-2xl border border-white/[0.08] bg-[#08080C]" style="min-height:0;">
            <scroll-view scroll-y enhanced :show-scrollbar="false" class="shrink-0 no-scrollbar border-r border-white/[0.06]" style="width:82px;height:100%;">
              <view class="p-1.5 space-y-1">
                <view class="px-2 py-2 rounded-lg text-[10.5px] truncate" :class="ruleCatId === 0 ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'" @click="ruleCatId = 0">全部</view>
                <view v-for="c in shopCats" :key="'mc-' + c.id" class="px-2 py-2 rounded-lg text-[10.5px] truncate" :class="ruleCatId === Number(c.id) ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'" @click="ruleCatId = Number(c.id)">{{ c.name }}</view>
              </view>
            </scroll-view>
            <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 no-scrollbar" style="height:100%;">
              <view class="p-2 space-y-1.5 pb-4">
                <view
                  v-for="p in ruleCatProducts"
                  :key="'mp-' + p.id"
                  class="px-2.5 py-2 rounded-xl bg-[#101016] border border-white/[0.08] space-y-1.5"
                  :style="hasMand(Number(p.id)) ? 'background:rgba(207,214,230,0.1);border-color:rgba(207,214,230,0.4);' : ''"
                >
                  <view class="flex items-center justify-between gap-2" @click="toggleMandProduct(Number(p.id))">
                    <view class="min-w-0">
                      <view class="text-xs text-[#F4F6FA] truncate">{{ p.name }}</view>
                      <view class="text-[10px] text-[#7D8498] font-mono-num">{{ fmt(p.price) }}</view>
                    </view>
                    <text class="font-mono-num text-xs shrink-0" :class="hasMand(Number(p.id)) ? 'text-[#F4F6FA]' : 'text-[#6A6E80]'">{{ hasMand(Number(p.id)) ? '☑' : '☐' }}</text>
                  </view>
                  <view v-if="hasMand(Number(p.id))" class="pt-1.5 border-t border-white/[0.06] space-y-1.5">
                    <view class="flex items-center justify-between gap-1">
                      <view class="flex items-center gap-1" @click="toggleMandByTable(Number(p.id))">
                        <text class="font-mono-num text-[11px]" :class="mandOf(Number(p.id)).byTable ? 'text-[#F4F6FA]' : 'text-[#6A6E80]'">{{ mandOf(Number(p.id)).byTable ? '☑' : '☐' }}</text>
                        <text class="text-[10.5px] text-[#CFD6E6]">按桌台</text>
                      </view>
                      <view v-if="mandOf(Number(p.id)).byTable" class="flex items-center gap-1.5">
                        <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-xs text-center" @click="stepMandQty(Number(p.id), 1, -1)">−</view>
                        <text class="font-mono-num text-xs text-[#F4F6FA] w-6 text-center">{{ mandOf(Number(p.id)).tableQty }}</text>
                        <view class="as-btn-c w-7 h-7 rounded-full btn-silver text-xs text-center" @click="stepMandQty(Number(p.id), 1, 1)">+</view>
                      </view>
                    </view>
                    <view class="flex items-center justify-between gap-1">
                      <view class="flex items-center gap-1" @click="toggleMandByGuest(Number(p.id))">
                        <text class="font-mono-num text-[11px]" :class="mandOf(Number(p.id)).byGuest ? 'text-[#F4F6FA]' : 'text-[#6A6E80]'">{{ mandOf(Number(p.id)).byGuest ? '☑' : '☐' }}</text>
                        <text class="text-[10.5px] text-[#CFD6E6]">按人数</text>
                      </view>
                      <view v-if="mandOf(Number(p.id)).byGuest" class="flex items-center gap-1.5">
                        <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-xs text-center" @click="stepMandQty(Number(p.id), 2, -1)">−</view>
                        <text class="font-mono-num text-xs text-[#F4F6FA] w-6 text-center">{{ mandOf(Number(p.id)).guestQty }}</text>
                        <view class="as-btn-c w-7 h-7 rounded-full btn-silver text-xs text-center" @click="stepMandQty(Number(p.id), 2, 1)">+</view>
                      </view>
                    </view>
                  </view>
                </view>
              </view>
            </scroll-view>
          </view>
        </view>

        <!-- Tab 3：桌台限点（支持批量多桌多商品设限点份数） -->
        <view v-if="isRuleTabLimit" class="flex-1 flex flex-col overflow-hidden" style="min-height:0;">
          <view class="flex items-center justify-between pb-1.5 shrink-0">
            <text class="text-[10.5px] text-[#8E95A8]">限制本桌单次在座最多可点份数 · 退单自动释放</text>
            <view v-if="rLimitCount > 0" class="as-btn px-2 py-0.5 rounded-full btn-dark text-[10px] text-[#E5687D]" @click="rLimitMap = {}">清空</view>
          </view>
          <view class="flex-1 flex overflow-hidden rounded-2xl border border-white/[0.08] bg-[#08080C]" style="min-height:0;">
            <scroll-view scroll-y enhanced :show-scrollbar="false" class="shrink-0 no-scrollbar border-r border-white/[0.06]" style="width:82px;height:100%;">
              <view class="p-1.5 space-y-1">
                <view class="px-2 py-2 rounded-lg text-[10.5px] truncate" :class="ruleCatId === 0 ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'" @click="ruleCatId = 0">全部</view>
                <view v-for="c in shopCats" :key="'lc-' + c.id" class="px-2 py-2 rounded-lg text-[10.5px] truncate" :class="ruleCatId === Number(c.id) ? 'btn-silver font-semibold' : 'text-[#9DA4B8]'" @click="ruleCatId = Number(c.id)">{{ c.name }}</view>
              </view>
            </scroll-view>
            <scroll-view scroll-y enhanced :show-scrollbar="false" class="flex-1 no-scrollbar" style="height:100%;">
              <view class="p-2 space-y-1.5 pb-4">
                <view
                  v-for="p in ruleCatProducts"
                  :key="'lp-' + p.id"
                  class="px-2.5 py-2 rounded-xl bg-[#101016] border border-white/[0.08] flex items-center justify-between gap-2"
                  :style="limitOf(Number(p.id)) > 0 ? 'background:rgba(207,214,230,0.1);border-color:rgba(207,214,230,0.4);' : ''"
                >
                  <view class="min-w-0 flex-1" @click="toggleLimitProduct(Number(p.id))">
                    <view class="text-xs text-[#F4F6FA] truncate">{{ p.name }}</view>
                    <view class="text-[10px] font-mono-num" :class="limitOf(Number(p.id)) > 0 ? 'k63-c-amber' : 'text-[#7D8498]'">
                      {{ limitOf(Number(p.id)) > 0 ? ('本桌限点 ' + limitOf(Number(p.id)) + ' 份') : fmt(p.price) }}
                    </view>
                  </view>
                  <view v-if="limitOf(Number(p.id)) > 0" class="flex items-center gap-1 shrink-0">
                    <view class="as-btn-c w-7 h-7 rounded-full btn-dark text-xs text-center" @click="stepLimitQty(Number(p.id), -1)">−</view>
                    <text class="font-mono-num text-xs text-[#F4F6FA] w-6 text-center">{{ limitOf(Number(p.id)) }}</text>
                    <view class="as-btn-c w-7 h-7 rounded-full btn-silver text-xs text-center" @click="stepLimitQty(Number(p.id), 1)">+</view>
                  </view>
                  <view v-else class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10px] text-[#CFD6E6] shrink-0" @click="toggleLimitProduct(Number(p.id))">设限</view>
                </view>
              </view>
            </scroll-view>
          </view>
        </view>

        <view class="grid grid-cols-3 gap-2 pt-3 border-t border-white/[0.06] shrink-0">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="ruleOpen = false">关闭</view>
          <view class="col-span-2 as-btn py-2.5 rounded-full btn-vapor text-xs text-center font-medium" data-qa="rule-save-btn" @click="onRulePrimaryClick()">{{ ruleSaveLabel }}</view>
        </view>
      </view>
    </view>

    <!-- 1.1.2 #2a：快速添加区域轻弹窗 -->
    <view v-if="areaAddOpen" class="absolute inset-0 z-40 flex items-center justify-center p-5" data-qa="shop-tables-add-area-modal">
      <view class="absolute inset-0 bg-black/80" @click="areaAddOpen = false"></view>
      <view class="relative z-10 w-full max-w-[310px] rounded-2xl bg-[#101016] border border-white/[0.14] p-5 space-y-3">
        <view class="text-sm font-semibold text-[#F4F6FA]">添加桌台区域</view>
        <input
          type="text"
          :maxlength="20"
          :value="areaAddName"
          placeholder="如：大厅 / 卡座区 / 包厢"
          placeholder-style="color:#6A6E80"
          class="w-full px-3.5 py-2.5 rounded-xl bg-[#08080C] border border-white/[0.1] text-sm text-[#F3F4F8]"
          data-qa="shop-tables-add-area-input"
          @input="areaAddName = val($event)"
        />
        <view class="grid grid-cols-2 gap-2 pt-1">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="areaAddOpen = false">取消</view>
          <view class="as-btn py-2.5 rounded-full btn-vapor text-xs font-semibold text-center" data-qa="shop-tables-add-area-ok" @click="submitAddArea()">确认添加</view>
        </view>
      </view>
    </view>
  </view>
</template>
