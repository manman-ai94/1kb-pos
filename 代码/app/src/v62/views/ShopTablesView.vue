<script setup lang="ts">
// 1.0.12 Part B1（新增#5 / #5a / #5c / #5d 5A）：桌台管理大升级
// - 左区域竖列 + 右桌台展示（像商品管理一样，零嵌套纵向滚动）
// - 显示桌台人数（默认 2 人）与低消，点击可编辑人数/低消/单桌贴码
// - 批量新增桌台：选区域、人数(默认2)、低消、名称前缀(选填)、起止数字、排除数字(如 4,7)、后缀(选填) + 实时预览
// - 下载桌台码（5A）：默认全选，支持按区域/单桌勾选；小程序串行绘制 1080×1620 桌贴存相册带进度与停止，H5 支持拼图总览大图下载
defineOptions({ options: { virtualHost: true } })
import { computed, getCurrentInstance, ref } from 'vue'
import { state as coreState, fmt, showToast } from '../core'
import { live, shopBatchAddTables } from '../live'
import { openEditTableMinModal, openAddTableModal } from '../logic/shop63'
import { me } from '@/utils/session'
import { qrMatrix } from '@/utils/qr'
import { getTableQrImage } from '@/api/bar'

declare const wx: any

const state = coreState as any
const shop = computed<any>(() => state.shop || {})
const areas = computed<any[]>(() => shop.value.areas || [])
const tables = computed<any[]>(() => (shop.value.tables || []).filter((t: any) => !t.off))
const activeAreaId = ref<number>(0)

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
const bPrefix = ref('')
const bStart = ref('1')
const bEnd = ref('10')
const bExclude = ref('4,7')
const bSuffix = ref('')

function openBatchModal() {
  bAreaId.value = activeAreaId.value || (areas.value.length ? Number(areas.value[0].id) : 0)
  bSeats.value = '2'
  bMin.value = ''
  bPrefix.value = ''
  bStart.value = '1'
  bEnd.value = '10'
  bExclude.value = '4,7'
  bSuffix.value = ''
  batchOpen.value = true
}

const batchPreview = computed<{ list: string[]; err: string }>(() => {
  const s = parseInt(bStart.value.trim(), 10)
  const e = parseInt(bEnd.value.trim(), 10)
  if (!Number.isFinite(s) || !Number.isFinite(e) || s < 0 || e < s) {
    return { list: [], err: '请输入有效的起止序号（终止号不小于起始号）' }
  }
  if (e - s > 500) return { list: [], err: '起止序号跨度最多 500' }
  const excludes = bExclude.value
    .split(/[,，\s]+/)
    .map((x) => x.trim())
    .filter(Boolean)
  if (excludes.some((x) => !/^\d+$/.test(x))) {
    return { list: [], err: '不包含数字仅可填数字并用逗号隔开（如 4,7）' }
  }
  const pref = bPrefix.value.trim().toUpperCase()
  const suff = bSuffix.value.trim().toUpperCase()
  const out: string[] = []
  for (let n = s; n <= e; n++) {
    const str = String(n)
    if (excludes.some((ex) => str.includes(ex))) continue
    out.push(`${pref}${n}${suff}`)
    if (out.length > 100) return { list: out.slice(0, 100), err: '单次批量新增最多 100 张桌台' }
  }
  if (!out.length) return { list: [], err: '区间内序号已全部被排除' }
  return { list: out, err: '' }
})

async function commitBatchCreate() {
  if (batchPreview.value.err) return showToast(batchPreview.value.err, true)
  const ok = await shopBatchAddTables({
    areaId: bAreaId.value,
    prefix: bPrefix.value,
    suffix: bSuffix.value,
    start: bStart.value,
    end: bEnd.value,
    excludeDigits: bExclude.value,
    seats: bSeats.value,
    min: bMin.value,
  })
  if (ok) batchOpen.value = false
}

// ==================== 新增#5d（5A）：批量下载桌台二维码 ====================
const qrModalOpen = ref(false)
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
  ctx.fillStyle = '#CFD6E6'
  ctx.font = `500 ${Math.round(w * 0.045)}px ${FONT}`
  ctx.fillText(shopTitle || '1Kb', w / 2, h * 0.12)

  ctx.fillStyle = '#FFFFFF'
  ctx.font = `500 ${Math.round(w * 0.22)}px ${FONT}`
  ctx.fillText(String(tbl.no || ''), w / 2, h * 0.32)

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

async function startBatchQrExport() {
  if (qrExporting.value) return
  const targets = tables.value.filter((t: any) => qrPickedIds.value.includes(Number(t.id)))
  if (!targets.length) return showToast('请先选择要下载桌台码的桌台', true)
  qrExporting.value = true
  qrCancelFlag.value = false
  qrNeedAuth.value = false
  qrDoneCnt.value = 0
  qrTotalCnt.value = targets.length
  const shopTitle = state.shopName || (me as any).shopName || '1Kb'

  // #ifdef H5
  try {
    // 5A H5 端：拼成清晰多桌总览大图（每行 3 张，可直接打印裁切）
    const cols = Math.min(3, targets.length)
    const rows = Math.ceil(targets.length / cols)
    const cw = 540, ch = 810, gap = 24
    const canvas = document.createElement('canvas')
    canvas.width = cols * cw + (cols + 1) * gap
    canvas.height = rows * ch + (rows + 1) * gap
    const ctx = canvas.getContext('2d')
    if (ctx) {
      ctx.fillStyle = '#060609'
      ctx.fillRect(0, 0, canvas.width, canvas.height)
      for (let i = 0; i < targets.length; i++) {
        if (qrCancelFlag.value) break
        const tbl = targets[i]
        qrCurNo.value = String(tbl.no)
        const b64 = await askTableQrBase64(Number(tbl.id))
        let imgObj: any = null
        if (b64) {
          const pure = b64.replace(/^data:image\/[a-zA-Z0-9.+-]+;base64,/, '').replace(/\s+/g, '')
          const mime = pure.slice(0, 4) === '/9j/' ? 'image/jpeg' : 'image/png'
          imgObj = await new Promise((resolve) => {
            const im = new Image()
            im.onload = () => resolve(im)
            im.onerror = () => resolve(null)
            im.src = `data:${mime};base64,${pure}`
          })
        }
        const col = i % cols
        const row = Math.floor(i / cols)
        drawMiniPoster(ctx, gap + col * (cw + gap), gap + row * (ch + gap), cw, ch, shopTitle, tbl, imgObj)
        qrDoneCnt.value = i + 1
      }
      if (!qrCancelFlag.value) {
        const a = document.createElement('a')
        a.href = canvas.toDataURL('image/png')
        a.download = `${shopTitle}-桌台二维码合集(${targets.length}桌).png`
        a.click()
        showToast(`已导出 ${targets.length} 张桌台二维码合集图`)
      }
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
      if (b64) {
        const pure = b64.replace(/^data:image\/[a-zA-Z0-9.+-]+;base64,/, '').replace(/\s+/g, '')
        const mime = pure.slice(0, 4) === '/9j/' ? 'image/jpeg' : 'image/png'
        imgObj = await new Promise((resolve) => {
          try {
            const im = cvs.createImage()
            im.onload = () => resolve(im)
            im.onerror = () => resolve(null)
            im.src = `data:${mime};base64,${pure}`
          } catch (_) { resolve(null) }
        })
      }
      drawMiniPoster(ctx, 0, 0, W, H, shopTitle, tbl, imgObj)
      const okOne = await new Promise<'ok' | 'auth' | 'err'>((resolve) => {
        ;(uni as any).canvasToTempFilePath({
          canvas: cvs, destWidth: W, destHeight: H, fileType: 'png',
          success: (r: any) => {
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
    qrExporting.value = false
  }
  // #endif
}
function openAlbumSet() { (uni as any).openSetting({}) }
</script>

<template>
  <view v-if="live.on" class="flex-1 flex flex-col overflow-hidden fade-in" data-qa="shop-tables-view">
    <view class="k63-sub-head" style="padding-right:var(--cap-right, 112px);">
      <view class="flex items-center gap-2 min-w-0">
        <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs shrink-0 text-center" data-qa="shop-back" @click="state.subScreen = null">‹</view>
        <view class="min-w-0">
          <view class="text-sm font-semibold text-[#F4F6FA] truncate">桌台管理</view>
          <view class="text-[10px] text-[#8E95A8]">共 {{ tables.length }} 桌 · 点桌台改人数/低消/桌贴码</view>
        </view>
      </view>
    </view>

    <!-- 顶部 3 按钮：新增桌台 / 批量加台 / 下载桌台码 -->
    <view class="px-[18px] pb-2.5 flex items-center gap-1.5 shrink-0">
      <view class="as-btn flex-1 py-2 rounded-full btn-dark text-[11px] text-center text-[#CFD6E6]" data-qa="shop-table-add" @click="openAddTableModal()">+ 新增桌台</view>
      <view class="as-btn flex-1 py-2 rounded-full btn-silver text-[11px] text-center font-medium" data-qa="shop-table-batch-add" @click="openBatchModal()">批量加台</view>
      <view class="as-btn flex-1 py-2 rounded-full btn-vapor text-[11px] text-center font-medium" data-qa="shop-table-qr-batch" @click="openBatchQrModal()">下载桌台码</view>
    </view>

    <!-- 1.0.12 新增#5：左区域竖列 + 右桌台卡片网格（零嵌套滚动） -->
    <view class="flex-1 flex overflow-hidden border-t border-white/[0.06]" style="min-height:0;">
      <!-- 左：区域竖列 -->
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="shrink-0 no-scrollbar border-r border-white/[0.06] bg-[#08080C]" style="width:90px;height:100%;">
        <view class="p-2 space-y-1.5 pb-8">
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
          <view v-if="!visibleTables.length" class="py-12 text-center text-xs text-[#7D8498]">该区域暂无桌台，点上方「批量加台」快速建立</view>
          <view v-else class="grid grid-cols-2 gap-2">
            <view
              v-for="t in visibleTables"
              :key="t.id"
              class="k63-sm-card text-left flex items-center justify-between gap-1.5"
              :data-qa="'shop-table-' + t.no"
              @click="openEditTableMinModal(t.id)"
            >
              <view class="min-w-0">
                <view class="flex items-center gap-1.5">
                  <text class="font-mono-num text-[15px] font-semibold text-[#F4F6FA] truncate">{{ t.no }}</text>
                  <text class="text-[9.5px] font-mono-num px-1.5 py-0.5 rounded bg-white/[0.06] text-[#9DA4B8] shrink-0">{{ t.seats || 2 }}人</text>
                </view>
                <view class="text-[10.5px] mt-0.5 font-mono-num truncate" :class="t.minSpend > 0 ? 'k63-c-amber' : 'k63-c-muted'">{{ t.minSpend > 0 ? '低消 ' + fmt(t.minSpend) : '无低消' }}</view>
              </view>
              <text class="text-[10px] text-[#8E95A8] shrink-0">改 ›</text>
            </view>
          </view>
        </view>
      </scroll-view>
    </view>

    <!-- 1.0.12 新增#5c：批量新增桌台抽屉（k63-td-tall + k64-safe-b） -->
    <view v-if="batchOpen" class="absolute inset-0 z-30 flex flex-col justify-end" data-qa="shop-table-batch-modal">
      <view class="absolute inset-0 bg-black/80" @click="batchOpen = false"></view>
      <view class="relative z-10 w-full sheet-up rounded-t-[28px] bg-[#101016] border-t border-white/[0.11] p-4 k63-td-tall flex flex-col overflow-hidden k64-safe-b">
        <view class="flex items-center justify-between pb-2.5 shrink-0">
          <view>
            <view class="text-sm font-semibold text-[#F4F6FA]">批量新增桌台</view>
            <view class="text-[10px] text-[#8E95A8] mt-0.5">按序号自动跳过忌讳数字并批量生成专属桌码</view>
          </view>
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" @click="batchOpen = false">✕</view>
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
                <view class="text-[10.5px] text-[#8E95A8]">起始序号（限数字）</view>
                <input type="number" :maxlength="4" :value="bStart" placeholder="1" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="batch-tbl-start" @input="bStart = val($event).replace(/\D/g, '')" />
              </view>
              <view class="space-y-1">
                <view class="text-[10.5px] text-[#8E95A8]">终止序号（限数字）</view>
                <input type="number" :maxlength="4" :value="bEnd" placeholder="10" placeholder-style="color:#6A6E80" class="w-full px-3 py-2 rounded-xl bg-[#08080C] border border-white/[0.1] font-mono-num text-xs text-[#F3F4F8]" data-qa="batch-tbl-end" @input="bEnd = val($event).replace(/\D/g, '')" />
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
        <view class="flex items-center justify-between pb-2.5 shrink-0">
          <view>
            <view class="text-sm font-semibold text-[#F4F6FA]">批量下载桌台二维码</view>
            <view class="text-[10px] text-[#8E95A8] mt-0.5">默认全选 · 已选 {{ qrPickedIds.length }}/{{ tables.length }} 桌</view>
          </view>
          <view class="as-btn-c w-8 h-8 rounded-full btn-dark text-xs text-center" @click="!qrExporting && (qrModalOpen = false)">✕</view>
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
          <text class="text-[#CFD6E6] font-mono-num">正在导出 {{ qrDoneCnt }}/{{ qrTotalCnt }} · {{ qrCurNo }} 桌…</text>
          <view class="as-btn px-2.5 py-1 rounded-full btn-dark text-[10.5px] text-[#E5687D]" @click="qrCancelFlag = true">停止</view>
        </view>
        <view v-if="qrNeedAuth" class="py-2 px-3 mb-2 rounded-xl bg-white/[0.05] flex items-center justify-between gap-2 text-[10.5px] shrink-0">
          <text class="text-[#E5687D]">需要相册写入权限才能批量存桌贴码</text>
          <view class="as-btn px-3 py-1 rounded-full btn-silver text-[10.5px] shrink-0" @click="openAlbumSet()">去授权</view>
        </view>

        <view class="grid grid-cols-2 gap-2 pt-2.5 border-t border-white/[0.06] shrink-0">
          <view class="as-btn py-2.5 rounded-full btn-dark text-xs text-center text-[#CFD6E6]" @click="!qrExporting && (qrModalOpen = false)">关闭</view>
          <view class="as-btn py-2.5 rounded-full btn-vapor text-xs text-center font-medium" data-qa="shop-table-qr-export-btn" @click="startBatchQrExport()">{{ qrExporting ? '导出中…' : ('下载已选 (' + qrPickedIds.length + ')') }}</view>
        </view>

        <!-- #ifndef H5 -->
        <!-- 小程序离屏 2D 画布（串行绘制 1080×1620 桌贴码防 OOM） -->
        <canvas type="2d" id="batchQrCanvas" style="position:fixed;left:-9999px;top:-9999px;width:200px;height:300px;"></canvas>
        <!-- #endif -->
      </view>
    </view>
  </view>
</template>
