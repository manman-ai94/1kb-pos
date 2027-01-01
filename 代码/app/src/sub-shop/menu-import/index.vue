<script setup lang="ts">
// 1.6.0 Slice 4（#12）：商品三合一独立导入页（快速拍照 AI 导入 / Excel 下载模板与批量导入 / 标准商品库勾选导入）
defineOptions({ options: { virtualHost: true } })
import { computed, reactive, ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { loadMe } from '@/api/bar/auth'
import { previewAiMenu, confirmAiMenu, type MenuPreviewItem } from '@/api/bar/onboarding'
import { getSession, me, sessionGen } from '@/utils/session'
import { enforceColdStartPublicLock } from '@/utils/devicePrefs'
import { ridKeeper } from '@/utils/rid'
import {
  getStandardCatalog,
  importStandardCatalog,
  commitMenuExcel,
  previewMenuExcelByFilePath,
  previewMenuExcelByBlob,
  downloadMenuExcelTemplateH5,
  downloadMenuExcelTemplateMp,
  type StandardCatalogResp,
  type StandardCatalogItem,
  type ExcelPreviewResp,
} from '../api/menuImport'

// 微信小程序胶囊避让
let headPad = 14
// #ifdef MP-WEIXIN
try {
  const r: any = uni.getMenuButtonBoundingClientRect()
  if (r && r.bottom > 0) headPad = Math.max(14, Math.round(r.bottom + 8))
} catch (_) {
  headPad = 88
}
// #endif

type TabKey = 'photo' | 'excel' | 'catalog'
const activeTab = ref<TabKey>('photo')
const isTabPhoto = computed(() => activeTab.value === 'photo')
const isTabExcel = computed(() => activeTab.value === 'excel')
const isTabCatalog = computed(() => activeTab.value === 'catalog')
const pageReadyErr = ref('')

function hasGoodsWritePerm(): boolean {
  if (!me.loaded) return true
  if (me.readOnly) return false
  if (me.owner) return true
  const wb = me.perms && me.perms.extPerms && Array.isArray(me.perms.extPerms.workbenchModules)
    ? me.perms.extPerms.workbenchModules
    : null
  if (wb !== null) return wb.includes('goods')
  return !!(me.perms && me.perms.canAdmin)
}

const accessDenied = computed(() => me.loaded && !hasGoodsWritePerm())

function xlRowCls(st: string): string {
  if (st === 'ERROR') return 'mi-xl-err'
  if (st === 'WARN') return 'mi-xl-warn'
  return ''
}

function toast(msg: string) {
  uni.showToast({ title: msg, icon: 'none', duration: 2200 })
}

function goBack() {
  const pages = getCurrentPages()
  if (pages.length > 1) {
    uni.navigateBack()
  } else {
    uni.reLaunch({ url: '/pages/live62/index' })
  }
}

function formatFenInput(fen: number): string {
  const yuan = Math.floor(fen / 100)
  const rem = fen % 100
  if (rem === 0) return String(yuan)
  return rem < 10 ? `${yuan}.0${rem}` : `${yuan}.${String(rem).replace(/0$/, '')}`
}

function parseYuanToFenStrict(raw: string): number | null {
  const t = String(raw || '').trim()
  if (!/^\d+(?:\.\d{1,2})?$/.test(t)) return null
  const parts = t.split('.')
  const yuan = parseInt(parts[0], 10)
  const dec = parts.length === 2 ? parseInt((parts[1] + '00').slice(0, 2), 10) : 0
  const fen = yuan * 100 + dec
  return fen > 0 && fen <= 10000000 ? fen : null
}

// ==================== Tab 1: 快速拍照 AI 导入 ====================
interface EditableAiItem extends MenuPreviewItem {
  checked: boolean
}
const photoPreviewUrl = ref('')
const photoBase64 = ref('')
const aiTextOpen = ref(false)
const aiRawText = ref('')
const aiParsing = ref(false)
const aiImporting = ref(false)
const aiItems = ref<EditableAiItem[]>([])

const aiCheckedCount = computed(() => aiItems.value.filter((x) => x.checked).length)

function toggleAllAiItems() {
  const next = aiCheckedCount.value === 0
  aiItems.value.forEach((x) => {
    x.checked = next
  })
}

async function pickPhotoForAi(source: 'camera' | 'album') {
  uni.chooseImage({
    count: 1,
    sizeType: ['compressed'],
    sourceType: [source],
    success: async (res) => {
      const path = (res.tempFilePaths && res.tempFilePaths[0]) || ''
      if (!path) return
      photoPreviewUrl.value = path
      try {
        const b64 = await readImageAsBase64(path)
        photoBase64.value = b64
        await runAiParse()
      } catch (e: any) {
        toast((e && e.message) || '读取图片失败，请重拍')
      }
    },
  })
}

function readImageAsBase64(filePath: string): Promise<string> {
  // #ifdef MP-WEIXIN
  return new Promise((resolve, reject) => {
    const readRaw = (p: string) => {
      const fs = uni.getFileSystemManager()
      fs.readFile({
        filePath: p,
        encoding: 'base64',
        success: (r: any) => resolve('data:image/jpeg;base64,' + String(r.data || '')),
        fail: () => reject(new Error('图片读取失败')),
      })
    }
    uni.compressImage({
      src: filePath,
      quality: 75,
      success: (cr: any) => readRaw(cr.tempFilePath || filePath),
      fail: () => readRaw(filePath),
    })
  })
  // #endif
  // #ifdef H5
  return new Promise((resolve, reject) => {
    const img = new Image()
    img.crossOrigin = 'anonymous'
    img.onload = () => {
      const maxEdge = 1600
      let w = img.width || 1200
      let h = img.height || 1200
      if (w > maxEdge || h > maxEdge) {
        const ratio = Math.min(maxEdge / w, maxEdge / h)
        w = Math.max(1, Math.round(w * ratio))
        h = Math.max(1, Math.round(h * ratio))
      }
      const canvas = document.createElement('canvas')
      canvas.width = w
      canvas.height = h
      const ctx = canvas.getContext('2d')
      if (!ctx) {
        reject(new Error('浏览器画布不可用'))
        return
      }
      ctx.drawImage(img, 0, 0, w, h)
      resolve(canvas.toDataURL('image/jpeg', 0.82))
    }
    img.onerror = () => reject(new Error('图片加载失败'))
    img.src = filePath
  })
  // #endif
  // #ifndef MP-WEIXIN || H5
  void filePath
  return Promise.reject(new Error('当前端暂不支持拍照转码'))
  // #endif
}

async function runAiParse() {
  if (aiParsing.value || accessDenied.value) return
  if (!photoBase64.value && !aiRawText.value.trim()) {
    toast('请先拍照选图或输入酒单文字')
    return
  }
  const gen = sessionGen()
  aiParsing.value = true
  try {
    const res = await previewAiMenu(aiRawText.value.trim() || undefined, photoBase64.value || undefined)
    if (gen !== sessionGen() || accessDenied.value) return
    aiItems.value = (res.items || []).map((it) => ({
      ...it,
      priceRaw: it.priceFen != null && !it.anomaly ? formatFenInput(it.priceFen) : (it.priceRaw || ''),
      checked: true,
    }))
    if (!aiItems.value.length) {
      toast('未识别出商品，请换更清晰的酒单照片或改用文字粘贴')
    } else {
      toast(res.anomalyCount > 0 ? `已识别 ${res.totalCount} 款，标红 ${res.anomalyCount} 款请核价` : `已识别 ${res.totalCount} 款商品`)
    }
  } catch (e: any) {
    toast((e && e.message) || 'AI 识别失败，请重试')
  } finally {
    aiParsing.value = false
  }
}

function onAiPriceInput(idx: number, ev: any) {
  const it = aiItems.value[idx]
  if (!it) return
  const raw = String((ev && ev.detail && ev.detail.value) || '')
  it.priceRaw = raw
  const fen = parseYuanToFenStrict(raw)
  if (fen == null || fen > 5000000) {
    it.priceFen = fen
    it.anomaly = true
    it.anomalyReason = '请输入 ¥0.01 – ¥50,000 的有效金额'
  } else {
    it.priceFen = fen
    it.anomaly = false
    it.anomalyReason = ''
  }
}

function onAiNameInput(idx: number, ev: any) {
  const it = aiItems.value[idx]
  if (it) it.name = String((ev && ev.detail && ev.detail.value) || '')
}

function onAiCatInput(idx: number, ev: any) {
  const it = aiItems.value[idx]
  if (it) it.categoryName = String((ev && ev.detail && ev.detail.value) || '')
}

async function submitAiImport() {
  if (aiImporting.value) return
  const picked = aiItems.value.filter((x) => x.checked)
  if (!picked.length) {
    toast('请至少勾选一款商品')
    return
  }
  const bad = picked.find((x) => !x.name.trim() || x.anomaly || !x.priceFen || x.priceFen <= 0)
  if (bad) {
    toast('请先修正异常商品价格或名称：' + (bad.name || '未命名'))
    return
  }
  aiImporting.value = true
  try {
    const r = await confirmAiMenu(
      picked.map((x) => ({
        categoryName: x.categoryName.trim() || '精选酒水',
        name: x.name.trim(),
        priceFen: Number(x.priceFen || 0),
        canStore: !!x.canStore,
      })),
    )
    toast(`导入 ${r.createdProducts} 款（建分类 ${r.createdCategories}，跳过同名 ${r.skippedDuplicates}）`)
    aiItems.value = []
    photoPreviewUrl.value = ''
    photoBase64.value = ''
    loadCatalog()
  } catch (e: any) {
    toast((e && e.message) || '导入失败')
  } finally {
    aiImporting.value = false
  }
}

// ==================== Tab 2: Excel 批量导入 ====================
const excelDownloading = ref(false)
const excelParsing = ref(false)
const excelCommitting = ref(false)
const excelFileName = ref('')
const excelPreview = ref<ExcelPreviewResp | null>(null)
const excelConfirmWarn = ref(false)
const excelRid = ridKeeper()

const excelImportableRows = computed(() => {
  if (!excelPreview.value) return []
  return excelPreview.value.rows.filter((r) => r.status === 'VALID' || (r.status === 'WARN' && excelConfirmWarn.value))
})

async function downloadTemplate() {
  if (excelDownloading.value || accessDenied.value) return
  excelDownloading.value = true
  try {
    // #ifdef H5
    await downloadMenuExcelTemplateH5()
    toast('标准模板已开始下载')
    // #endif
    // #ifdef MP-WEIXIN
    await downloadMenuExcelTemplateMp()
    toast('已打开标准模板，点右上角可转发或保存')
    // #endif
  } catch (e: any) {
    toast((e && e.message) || '下载模板失败')
  } finally {
    excelDownloading.value = false
  }
}

function chooseExcelFile() {
  if (excelParsing.value) return
  // #ifdef H5
  const input = document.createElement('input')
  input.type = 'file'
  input.accept = '.xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'
  input.onchange = async () => {
    const f = input.files && input.files[0]
    if (!f) return
    excelFileName.value = f.name
    excelParsing.value = true
    excelPreview.value = null
    excelConfirmWarn.value = false
    excelRid.done()
    try {
      excelPreview.value = await previewMenuExcelByBlob(f)
      toast(`解析完成：共 ${excelPreview.value.totalRows} 行`)
    } catch (e: any) {
      toast((e && e.message) || 'Excel 解析失败')
    } finally {
      excelParsing.value = false
    }
  }
  input.click()
  // #endif
  // #ifdef MP-WEIXIN
  const wxAny: any = (globalThis as any).wx || null
  if (!wxAny || typeof wxAny.chooseMessageFile !== 'function') {
    toast('当前微信版本不支持选择聊天文件，请升级微信')
    return
  }
  wxAny.chooseMessageFile({
    count: 1,
    type: 'file',
    extension: ['xlsx'],
    success: async (res: any) => {
      const f = res && res.tempFiles && res.tempFiles[0]
      if (!f || !f.path) return
      excelFileName.value = f.name || '酒单导入.xlsx'
      excelParsing.value = true
      excelPreview.value = null
      excelConfirmWarn.value = false
      excelRid.done()
      try {
        excelPreview.value = await previewMenuExcelByFilePath(f.path)
        toast(`解析完成：共 ${excelPreview.value.totalRows} 行`)
      } catch (e: any) {
        toast((e && e.message) || 'Excel 解析失败')
      } finally {
        excelParsing.value = false
      }
    },
  })
  // #endif
}

async function submitExcelCommit() {
  if (excelCommitting.value || !excelPreview.value) return
  if (excelPreview.value.errorCount > 0) {
    toast(`存在 ${excelPreview.value.errorCount} 行格式错误，请修正 Excel 后重新上传`)
    return
  }
  if (excelPreview.value.warnCount > 0 && !excelConfirmWarn.value) {
    toast('存在高价预警行，请先勾选下方「确认预警行无误」')
    return
  }
  const rowsToCommit = excelPreview.value.rows
    .filter((r) => r.status === 'VALID' || r.status === 'WARN')
    .map((r) => r.data)
  if (!rowsToCommit.length) {
    toast('没有可导入的新商品行（均已存在或无效）')
    return
  }
  excelCommitting.value = true
  try {
    const rid = excelRid.get('xl-menu-' + excelFileName.value)
    const r = await commitMenuExcel({
      requestId: rid,
      confirmWarnings: excelConfirmWarn.value,
      rows: rowsToCommit,
    })
    excelRid.done()
    toast(`成功导入 ${r.importedCount} 款商品（跳过 ${r.skippedCount} 行）`)
    excelPreview.value = null
    excelFileName.value = ''
    loadCatalog()
  } catch (e: any) {
    toast((e && e.message) || 'Excel 导入失败')
  } finally {
    excelCommitting.value = false
  }
}

// ==================== Tab 3: 标准商品库勾选导入 ====================
const catalogLoading = ref(false)
const catalogImporting = ref(false)
const catalog = ref<StandardCatalogResp | null>(null)
const activeCatCode = ref('')
const catalogKw = ref('')
const pickedCodes = ref<string[]>([])
const customPriceMap = reactive<Record<string, string>>({})

const allCatalogItems = computed<StandardCatalogItem[]>(() => {
  if (!catalog.value || !catalog.value.categories) return []
  return catalog.value.categories.flatMap((c) => c.items || [])
})

const visibleCatalogItems = computed<StandardCatalogItem[]>(() => {
  const kw = catalogKw.value.trim().toLowerCase()
  if (kw) {
    return allCatalogItems.value.filter((it) =>
      it.name.toLowerCase().includes(kw) || it.categoryName.toLowerCase().includes(kw) || String(it.tags || '').toLowerCase().includes(kw),
    )
  }
  const cat = (catalog.value && catalog.value.categories || []).find((c) => c.code === activeCatCode.value)
  return (cat && cat.items) || []
})

function storageTag(p: number): string {
  if (p === 1) return '仅整支可存'
  if (p === 2) return '全部可存'
  return ''
}

function isCodePicked(code: string): boolean {
  return pickedCodes.value.includes(code)
}

function toggleCatalogItem(it: StandardCatalogItem) {
  if (it.existsInShop) return
  const idx = pickedCodes.value.indexOf(it.code)
  if (idx >= 0) pickedCodes.value.splice(idx, 1)
  else pickedCodes.value.push(it.code)
}

function pickAllCurrentCat() {
  const avail = visibleCatalogItems.value.filter((it) => !it.existsInShop).map((it) => it.code)
  if (!avail.length) {
    toast('当前分类商品已全部在店内酒单中')
    return
  }
  const allIn = avail.every((c) => pickedCodes.value.includes(c))
  if (allIn) {
    pickedCodes.value = pickedCodes.value.filter((c) => !avail.includes(c))
  } else {
    pickedCodes.value = Array.from(new Set([...pickedCodes.value, ...avail]))
  }
}

function onCatalogPriceInput(code: string, ev: any) {
  customPriceMap[code] = String((ev && ev.detail && ev.detail.value) || '')
}

async function loadCatalog() {
  if (accessDenied.value) return
  const gen = sessionGen()
  catalogLoading.value = true
  try {
    const resp = await getStandardCatalog()
    if (gen !== sessionGen() || accessDenied.value) return
    catalog.value = resp
    if (resp.categories && resp.categories.length && !resp.categories.some((c) => c.code === activeCatCode.value)) {
      activeCatCode.value = resp.categories[0].code
    }
    for (const c of resp.categories || []) {
      for (const it of c.items || []) {
        if (customPriceMap[it.code] == null) {
          customPriceMap[it.code] = formatFenInput(it.priceFen)
        }
      }
    }
    // 清除已经存在于店内的选中项
    const existsSet = new Set(allCatalogItems.value.filter((x) => x.existsInShop).map((x) => x.code))
    pickedCodes.value = pickedCodes.value.filter((c) => !existsSet.has(c))
  } catch (e: any) {
    toast((e && e.message) || '加载标准商品库失败')
  } finally {
    catalogLoading.value = false
  }
}

async function submitCatalogImport() {
  if (catalogImporting.value) return
  if (!pickedCodes.value.length) {
    toast('请先勾选要导入的商品')
    return
  }
  const byCode = new Map(allCatalogItems.value.map((x) => [x.code, x]))
  const payloadItems = []
  for (const code of pickedCodes.value) {
    const tpl = byCode.get(code)
    if (!tpl || tpl.existsInShop) continue
    const raw = customPriceMap[code] != null ? customPriceMap[code] : formatFenInput(tpl.priceFen)
    const fen = parseYuanToFenStrict(raw)
    if (fen == null) {
      toast(`「${tpl.name}」售价格式不正确`)
      return
    }
    payloadItems.push({
      code: tpl.code,
      categoryName: tpl.categoryName,
      name: tpl.name,
      unitName: tpl.unitName,
      priceFen: fen,
      costPriceFen: tpl.costPriceFen,
      storagePolicy: tpl.storagePolicy,
      storageDays: tpl.storageDays,
      stationId: tpl.stationId,
    })
  }
  if (!payloadItems.length) {
    toast('所选商品均已存在于店内酒单')
    return
  }
  catalogImporting.value = true
  try {
    const r = await importStandardCatalog(payloadItems)
    pickedCodes.value = []
    toast(`已导入 ${r.createdProducts} 款商品（新建分类 ${r.createdCategories}，跳过同名 ${r.skippedDuplicates}）`)
    await loadCatalog()
  } catch (e: any) {
    toast((e && e.message) || '导入失败')
  } finally {
    catalogImporting.value = false
  }
}

function onTextInput(ev: any) {
  aiRawText.value = String((ev && ev.detail && ev.detail.value) || '')
}

function onKwInput(ev: any) {
  catalogKw.value = String((ev && ev.detail && ev.detail.value) || '')
}

onLoad(async () => {
  if (!getSession()) {
    uni.reLaunch({ url: '/pages/login/index' })
    return
  }
  if (!me.loaded) {
    try {
      await loadMe()
    } catch (_) {
      pageReadyErr.value = '登录状态同步失败，请返回重试'
      return
    }
    if (!me.loaded) {
      pageReadyErr.value = '登录状态同步失败，请返回重试'
      return
    }
    enforceColdStartPublicLock(me.shopId, me.userId)
    if (me.mustChangePassword) {
      uni.reLaunch({ url: '/pages/password/index?first=1' })
      return
    }
  }
  if (accessDenied.value) return
  loadCatalog()
})
</script>

<template>
  <view class="mi-page" data-qa="menu-import-page">
    <!-- 顶部栏 -->
    <view class="mi-head" :style="{ paddingTop: headPad + 'px' }">
      <view class="mi-head-row">
        <view class="mi-back" hover-class="k63-press" :hover-stay-time="70" data-qa="mi-back" @click="goBack()">‹</view>
        <view class="mi-head-mid">
          <view class="mi-title">商品导入</view>
          <view class="mi-sub">快速拍照 AI 识别 · Excel 批量导入 · 标准商品库勾选</view>
        </view>
      </view>
      <!-- 三合一方式切换 -->
      <view class="mi-tabs">
        <view class="mi-tab" :class="isTabPhoto ? 'mi-tab-on' : ''" data-qa="mi-tab-photo" @click="activeTab = 'photo'">拍照导入</view>
        <view class="mi-tab" :class="isTabExcel ? 'mi-tab-on' : ''" data-qa="mi-tab-excel" @click="activeTab = 'excel'">Excel导入</view>
        <view class="mi-tab" :class="isTabCatalog ? 'mi-tab-on' : ''" data-qa="mi-tab-catalog" @click="activeTab = 'catalog'">商品库勾选</view>
      </view>
    </view>

    <view v-if="pageReadyErr" class="mi-empty" data-qa="mi-err">{{ pageReadyErr }}</view>
    <view v-else-if="accessDenied" class="mi-empty" data-qa="mi-denied">当前职位无商品管理导入权限，请联系店主</view>

    <!-- ==================== TAB 1：快速拍照导入 ==================== -->
    <template v-else-if="activeTab === 'photo'">
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="mi-scroll">
        <view class="mi-wrap">
          <view class="mi-card">
            <view class="mi-card-title">快速拍照识别酒水单</view>
            <view class="mi-card-desc">拍下纸质菜单或价目表，AI 自动提取分类、品名与售价，核对后一键入库（同名商品自动跳过不覆盖）。</view>
            <view class="mi-photo-btns">
              <view class="mi-btn-primary" data-qa="mi-take-photo" @click="pickPhotoForAi('camera')">拍照识别酒单</view>
              <view class="mi-btn-ghost" data-qa="mi-pick-album" @click="pickPhotoForAi('album')">从相册选图</view>
            </view>
            <image v-if="photoPreviewUrl" :src="photoPreviewUrl" mode="aspectFit" class="mi-photo-preview" />
            <view class="mi-text-toggle" @click="aiTextOpen = !aiTextOpen">
              <text>{{ aiTextOpen ? '收起文字粘贴识别 ▴' : '也可直接粘贴酒单文字识别 ▾' }}</text>
            </view>
            <view v-if="aiTextOpen" class="mi-text-box">
              <textarea
                :value="aiRawText"
                placeholder="示例：\n【鸡尾酒】\n金汤力 68\n莫吉托 72\n【威士忌】\n麦卡伦12年 1380 整瓶"
                placeholder-style="color:#656C80"
                class="mi-textarea"
                @input="onTextInput"
              />
              <view class="mi-btn-ghost" data-qa="mi-parse-text" @click="runAiParse()">{{ aiParsing ? '识别中…' : 'AI 解析文字酒单' }}</view>
            </view>
          </view>

          <view v-if="aiParsing" class="mi-empty">AI 正在识别酒单内容，请稍候…</view>

          <view v-if="aiItems.length" class="mi-card" data-qa="mi-ai-preview-list">
            <view class="mi-list-head">
              <text class="mi-card-title">识别结果（已选 {{ aiCheckedCount }}/{{ aiItems.length }}）</text>
              <text class="mi-link" data-qa="mi-ai-toggle-all" @click="toggleAllAiItems()">{{ aiCheckedCount ? '取消全选' : '全选' }}</text>
            </view>
            <view
              v-for="(it, idx) in aiItems"
              :key="idx"
              class="mi-ai-row"
              :class="it.anomaly ? 'mi-ai-row-err' : ''"
            >
              <view class="mi-chk" :class="it.checked ? 'mi-chk-on' : ''" @click="it.checked = !it.checked">{{ it.checked ? '✓' : '' }}</view>
              <view class="mi-ai-fields">
                <view class="mi-ai-line1">
                  <input type="text" :value="it.categoryName" placeholder="分类" class="mi-in-cat" @input="onAiCatInput(idx, $event)" />
                  <input type="text" :value="it.name" placeholder="商品名" class="mi-in-name" @input="onAiNameInput(idx, $event)" />
                </view>
                <view class="mi-ai-line2">
                  <view class="mi-price-wrap">
                    <text class="mi-yen">¥</text>
                    <input type="digit" :value="it.priceRaw" placeholder="售价" class="mi-in-price font-mono-num" @input="onAiPriceInput(idx, $event)" />
                  </view>
                  <view class="mi-store-pill" :class="it.canStore ? 'mi-store-pill-on' : ''" @click="it.canStore = !it.canStore">
                    {{ it.canStore ? '可存酒' : '不可存' }}
                  </view>
                </view>
                <view v-if="it.anomaly" class="mi-err-txt">{{ it.anomalyReason || '请核对售价' }}</view>
              </view>
            </view>
          </view>
        </view>
      </scroll-view>
      <view v-if="aiItems.length" class="mi-foot">
        <view class="mi-btn-primary" data-qa="mi-ai-confirm" @click="submitAiImport()">
          {{ aiImporting ? '导入中…' : `确认导入已选 ${aiCheckedCount} 款商品` }}
        </view>
      </view>
    </template>

    <!-- ==================== TAB 2：Excel 批量导入 ==================== -->
    <template v-else-if="activeTab === 'excel'">
      <scroll-view scroll-y enhanced :show-scrollbar="false" class="mi-scroll">
        <view class="mi-wrap">
          <view class="mi-card">
            <view class="mi-card-title">第一步：下载标准 Excel 模板</view>
            <view class="mi-card-desc">模板含 10 列字段（分类名*、商品名*、规格名、换算比例、售价*、进价、会员价、存酒类型、存酒天数、状态），同一商品名写多行可自动合并多规格。</view>
            <view class="mi-btn-ghost" data-qa="mi-excel-download" @click="downloadTemplate()">
              {{ excelDownloading ? '下载中…' : '下载标准导入模板（.xlsx）' }}
            </view>
          </view>

          <view class="mi-card">
            <view class="mi-card-title">第二步：上传填好的 Excel 文件</view>
            <view class="mi-card-desc">支持上传 .xlsx 文件进行逐行校验，错误行与超高价预警行会自动置顶标注；店内已有同名商品自动跳过绝不覆盖。</view>
            <view class="mi-btn-primary" data-qa="mi-excel-upload" @click="chooseExcelFile()">
              {{ excelParsing ? '正在流式解析校验…' : (excelFileName ? '重新选择文件（当前：' + excelFileName + '）' : '选择 Excel 文件（.xlsx）上传校验') }}
            </view>
          </view>

          <view v-if="excelPreview" class="mi-card" data-qa="mi-excel-preview">
            <view class="mi-card-title">校验结果（共 {{ excelPreview.totalRows }} 行）</view>
            <view class="mi-xl-stats font-mono-num">
              <text class="mi-st-ok">有效 {{ excelPreview.validCount }}</text>
              <text class="mi-st-warn">预警 {{ excelPreview.warnCount }}</text>
              <text class="mi-st-skip">跳过同名 {{ excelPreview.skipCount }}</text>
              <text class="mi-st-err">错误 {{ excelPreview.errorCount }}</text>
            </view>

            <view v-if="excelPreview.warnCount > 0" class="mi-warn-chk" @click="excelConfirmWarn = !excelConfirmWarn">
              <view class="mi-chk" :class="excelConfirmWarn ? 'mi-chk-on' : ''">{{ excelConfirmWarn ? '✓' : '' }}</view>
              <text class="mi-warn-txt">我已核对全部预警行金额无误，允许一并导入</text>
            </view>

            <view class="mi-xl-rows">
              <view
                v-for="r in excelPreview.rows.slice(0, 80)"
                :key="r.rowNo"
                class="mi-xl-row"
                :class="xlRowCls(r.status)"
              >
                <view class="mi-xl-top">
                  <text class="mi-xl-nm">第{{ r.rowNo }}行 · {{ r.data.categoryName || '-' }} / {{ r.data.productName || '-' }}（{{ r.data.skuName || '份' }}）</text>
                  <text class="mi-xl-st">{{ r.status === 'ERROR' ? '错误' : r.status === 'WARN' ? '预警' : r.status === 'SKIP' ? '跳过' : '有效' }}</text>
                </view>
                <view class="mi-xl-sub font-mono-num">
                  售价 ¥{{ r.data.priceYuan || '-' }} · 比例 {{ r.data.unitRatio || 1 }}
                </view>
                <view v-if="r.errors && r.errors.length" class="mi-err-txt">{{ r.errors.join('；') }}</view>
                <view v-else-if="r.warnings && r.warnings.length" class="mi-warn-sub">{{ r.warnings.join('；') }}</view>
              </view>
              <view v-if="excelPreview.rows.length > 80" class="mi-xl-trunc">
                预览仅展示前 80 行（错误与预警行已置顶），点击底部按钮将导入全部 {{ excelImportableRows.length }} 行有效数据
              </view>
            </view>
          </view>
        </view>
      </scroll-view>
      <view v-if="excelPreview" class="mi-foot">
        <view
          class="mi-btn-primary"
          :class="excelPreview.errorCount > 0 || !excelImportableRows.length ? 'mi-btn-dis' : ''"
          data-qa="mi-excel-commit"
          @click="submitExcelCommit()"
        >
          {{ excelCommitting ? '导入中…' : (excelPreview.errorCount > 0 ? `请先修正 ${excelPreview.errorCount} 行错误` : `确认导入 ${excelImportableRows.length} 行有效数据`) }}
        </view>
      </view>
    </template>

    <!-- ==================== TAB 3：标准商品库勾选导入 ==================== -->
    <template v-else>
      <view class="mi-cat-search">
        <view class="mi-search-in">
          <input
            type="text"
            :value="catalogKw"
            placeholder="搜索标准商品库（如 百威 / 麦卡伦 / 金汤力）"
            placeholder-style="color:#6E7488"
            class="mi-search-field"
            data-qa="mi-catalog-search"
            @input="onKwInput"
          />
          <text v-if="catalogKw" class="mi-search-clr" @click="catalogKw = ''">✕</text>
        </view>
        <view class="mi-pick-all" data-qa="mi-catalog-pick-all" @click="pickAllCurrentCat()">全选本类</view>
      </view>

      <view v-if="catalogLoading && !catalog" class="mi-empty">正在加载标准商品库…</view>
      <view v-else class="mi-split">
        <!-- 左侧分类栏 -->
        <scroll-view v-if="!catalogKw.trim()" scroll-y class="mi-left">
          <view
            v-for="cat in (catalog && catalog.categories) || []"
            :key="cat.code"
            class="mi-cat-item"
            :class="activeCatCode === cat.code ? 'mi-cat-item-on' : ''"
            :data-qa="'mi-cat-' + cat.code"
            @click="activeCatCode = cat.code"
          >
            <text class="mi-cat-nm">{{ cat.name }}</text>
            <text class="mi-cat-cnt font-mono-num">{{ (cat.items || []).length }}</text>
          </view>
        </scroll-view>

        <!-- 右侧商品勾选列表 -->
        <scroll-view scroll-y enhanced :show-scrollbar="false" class="mi-right">
          <view class="mi-right-body">
            <view v-if="!visibleCatalogItems.length" class="mi-empty">未找到匹配商品</view>
            <view
              v-for="it in visibleCatalogItems"
              :key="it.code"
              class="mi-prod-card"
              :class="it.existsInShop ? 'mi-prod-exists' : (isCodePicked(it.code) ? 'mi-prod-picked' : '')"
              :data-qa="'mi-std-' + it.code"
              @click="toggleCatalogItem(it)"
            >
              <view class="mi-chk" :class="it.existsInShop ? 'mi-chk-dim' : (isCodePicked(it.code) ? 'mi-chk-on' : '')">
                {{ it.existsInShop ? '已' : (isCodePicked(it.code) ? '✓' : '') }}
              </view>
              <view class="mi-prod-mid">
                <view class="mi-prod-top">
                  <text class="mi-prod-nm">{{ it.name }}</text>
                  <text v-if="it.existsInShop" class="mi-exists-tag">店内已有</text>
                  <text v-else-if="it.tags" class="mi-tag">{{ it.tags }}</text>
                </view>
                <view class="mi-prod-sub">
                  <text>{{ it.categoryName }} · 单位/{{ it.unitName }}</text>
                  <text v-if="storageTag(it.storagePolicy)"> · {{ storageTag(it.storagePolicy) }}</text>
                </view>
              </view>
              <view class="mi-prod-price" @click.stop>
                <text class="mi-yen">¥</text>
                <input
                  type="digit"
                  :disabled="it.existsInShop"
                  :value="customPriceMap[it.code] != null ? customPriceMap[it.code] : formatFenInput(it.priceFen)"
                  class="mi-in-price-sm font-mono-num"
                  @input="onCatalogPriceInput(it.code, $event)"
                />
              </view>
            </view>
          </view>
        </scroll-view>
      </view>

      <view class="mi-foot">
        <view class="mi-foot-row">
          <view class="mi-foot-stat">
            <text class="mi-foot-cnt font-mono-num">已选 {{ pickedCodes.length }} 款</text>
            <text v-if="pickedCodes.length" class="mi-link" @click="pickedCodes = []">清空</text>
          </view>
          <view
            class="mi-btn-primary"
            :class="!pickedCodes.length ? 'mi-btn-dis' : ''"
            data-qa="mi-catalog-import"
            @click="submitCatalogImport()"
          >{{ catalogImporting ? '导入中…' : '一键导入所选商品' }}</view>
        </view>
      </view>
    </template>
  </view>
</template>

<style scoped>
.mi-page {
  height: 100vh;
  background: #060609;
  color: #F4F6FA;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.mi-head {
  padding: 12px 14px 10px;
  background: linear-gradient(180deg, #111119 0%, #09090F 100%);
  border-bottom: 0.5px solid rgba(255, 255, 255, 0.08);
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.mi-head-row {
  display: flex;
  align-items: center;
  gap: 10px;
}
.mi-back {
  width: 32px;
  height: 32px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.08);
  border: 0.5px solid rgba(255, 255, 255, 0.12);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 18px;
  color: #F4F6FA;
  flex-shrink: 0;
}
.mi-head-mid { flex: 1; min-width: 0; }
.mi-title { font-size: 15px; font-weight: 600; color: #F4F6FA; }
.mi-sub { font-size: 10.5px; color: #8E95A8; margin-top: 2px; }
.mi-tabs {
  display: flex;
  gap: 6px;
  background: rgba(255, 255, 255, 0.04);
  padding: 4px;
  border-radius: 12px;
}
.mi-tab {
  flex: 1;
  text-align: center;
  padding: 7px 0;
  border-radius: 9px;
  font-size: 12px;
  color: #969EB4;
}
.mi-tab-on {
  color: #09090D;
  font-weight: 600;
  background: linear-gradient(135deg, #F4F6FA 0%, #C8CFDF 100%);
}
.mi-scroll { flex: 1; height: 0; }
.mi-wrap {
  padding: 12px 14px 28px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.mi-card {
  border-radius: 16px;
  padding: 14px;
  background: #101018;
  border: 0.5px solid rgba(255, 255, 255, 0.1);
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.mi-card-title { font-size: 13.5px; font-weight: 600; color: #F4F6FA; }
.mi-card-desc { font-size: 11.5px; line-height: 1.5; color: #8E95A8; }
.mi-photo-btns { display: flex; gap: 10px; }
.mi-photo-preview {
  width: 100%;
  height: 150px;
  border-radius: 12px;
  background: #08080D;
}
.mi-text-toggle { font-size: 11.5px; color: #9DA5BC; text-align: center; padding: 4px 0; }
.mi-text-box { display: flex; flex-direction: column; gap: 8px; }
.mi-textarea {
  width: 100%;
  height: 110px;
  box-sizing: border-box;
  padding: 10px;
  border-radius: 12px;
  background: #08080D;
  border: 0.5px solid rgba(255, 255, 255, 0.12);
  font-size: 12px;
  color: #F4F6FA;
}
.mi-list-head { display: flex; justify-content: space-between; align-items: center; }
.mi-link { font-size: 11.5px; color: #F06A7E; }
.mi-ai-row {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 10px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.03);
  border: 0.5px solid rgba(255, 255, 255, 0.08);
}
.mi-ai-row-err { border-color: rgba(240, 106, 126, 0.65); background: rgba(196, 37, 61, 0.08); }
.mi-ai-fields { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 6px; }
.mi-ai-line1 { display: flex; gap: 6px; }
.mi-in-cat {
  width: 78px;
  padding: 5px 8px;
  border-radius: 8px;
  background: #09090F;
  border: 0.5px solid rgba(255, 255, 255, 0.1);
  font-size: 11.5px;
  color: #D7DCE8;
}
.mi-in-name {
  flex: 1;
  min-width: 0;
  padding: 5px 8px;
  border-radius: 8px;
  background: #09090F;
  border: 0.5px solid rgba(255, 255, 255, 0.1);
  font-size: 12px;
  color: #F4F6FA;
}
.mi-ai-line2 { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.mi-price-wrap {
  display: flex;
  align-items: center;
  gap: 3px;
  padding: 4px 8px;
  border-radius: 8px;
  background: #09090F;
  border: 0.5px solid rgba(255, 255, 255, 0.1);
}
.mi-yen { font-size: 11px; color: #8E95A8; }
.mi-in-price { width: 72px; font-size: 12.5px; color: #F4F6FA; }
.mi-store-pill {
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 11px;
  color: #8E95A8;
  background: rgba(255, 255, 255, 0.06);
}
.mi-store-pill-on { color: #6CE0A4; background: rgba(108, 224, 164, 0.15); }
.mi-err-txt { font-size: 10.5px; color: #F06A7E; }
.mi-warn-sub { font-size: 10.5px; color: #F5C369; }
.mi-xl-stats { display: flex; flex-wrap: wrap; gap: 10px; font-size: 12px; }
.mi-st-ok { color: #6CE0A4; }
.mi-st-warn { color: #F5C369; }
.mi-st-skip { color: #9DA5BC; }
.mi-st-err { color: #F06A7E; }
.mi-warn-chk { display: flex; align-items: center; gap: 8px; padding: 8px 10px; border-radius: 10px; background: rgba(245, 195, 105, 0.1); }
.mi-warn-txt { font-size: 11.5px; color: #F5C369; }
.mi-xl-rows { display: flex; flex-direction: column; gap: 8px; }
.mi-xl-row {
  padding: 9px 10px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.03);
  border: 0.5px solid rgba(255, 255, 255, 0.07);
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.mi-xl-err { border-color: rgba(240, 106, 126, 0.55); background: rgba(196, 37, 61, 0.08); }
.mi-xl-warn { border-color: rgba(245, 195, 105, 0.45); background: rgba(245, 195, 105, 0.06); }
.mi-xl-top { display: flex; justify-content: space-between; gap: 8px; font-size: 12px; }
.mi-xl-nm { color: #F4F6FA; flex: 1; min-width: 0; }
.mi-xl-st { color: #9DA5BC; flex-shrink: 0; font-size: 11px; }
.mi-xl-sub { font-size: 11px; color: #848B9F; }
.mi-cat-search {
  padding: 10px 14px 8px;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
.mi-search-in {
  flex: 1;
  display: flex;
  align-items: center;
  padding: 7px 11px;
  border-radius: 12px;
  background: #111119;
  border: 0.5px solid rgba(255, 255, 255, 0.1);
}
.mi-search-field { flex: 1; font-size: 12px; color: #F4F6FA; }
.mi-search-clr { font-size: 12px; color: #848B9F; padding-left: 6px; }
.mi-pick-all {
  padding: 7px 11px;
  border-radius: 12px;
  font-size: 11.5px;
  color: #E7ECF6;
  background: rgba(255, 255, 255, 0.08);
  flex-shrink: 0;
}
.mi-split {
  flex: 1;
  height: 0;
  display: flex;
  overflow: hidden;
}
.mi-left {
  width: 96px;
  background: #0B0B11;
  border-right: 0.5px solid rgba(255, 255, 255, 0.07);
  flex-shrink: 0;
}
.mi-cat-item {
  padding: 13px 10px;
  display: flex;
  flex-direction: column;
  gap: 2px;
  border-left: 2px solid transparent;
  color: #8E95A8;
}
.mi-cat-item-on {
  background: #12121B;
  border-left-color: #C4253D;
  color: #F4F6FA;
}
.mi-cat-nm { font-size: 12px; font-weight: 500; }
.mi-cat-cnt { font-size: 10px; color: #6E758A; }
.mi-right { flex: 1; height: 100%; }
.mi-right-body {
  padding: 8px 12px 24px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.mi-prod-card {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px;
  border-radius: 14px;
  background: #111119;
  border: 0.5px solid rgba(255, 255, 255, 0.08);
}
.mi-prod-picked {
  border-color: rgba(244, 246, 250, 0.45);
  background: rgba(244, 246, 250, 0.06);
}
.mi-prod-exists { opacity: 0.52; }
.mi-chk {
  width: 20px;
  height: 20px;
  border-radius: 6px;
  border: 1px solid rgba(255, 255, 255, 0.25);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 11px;
  font-weight: 700;
  flex-shrink: 0;
}
.mi-chk-on { background: #F4F6FA; color: #09090D; border-color: #F4F6FA; }
.mi-chk-dim { background: rgba(255, 255, 255, 0.08); color: #848B9F; border-color: transparent; font-size: 10px; }
.mi-prod-mid { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 3px; }
.mi-prod-top { display: flex; align-items: center; gap: 5px; flex-wrap: wrap; }
.mi-prod-nm { font-size: 12.5px; font-weight: 600; color: #F4F6FA; }
.mi-tag { font-size: 9.5px; padding: 1px 5px; border-radius: 5px; background: rgba(255, 255, 255, 0.08); color: #B4BCCE; }
.mi-exists-tag { font-size: 9.5px; padding: 1px 5px; border-radius: 5px; background: rgba(108, 224, 164, 0.14); color: #6CE0A4; }
.mi-prod-sub { font-size: 10.5px; color: #7F869B; }
.mi-prod-price {
  display: flex;
  align-items: center;
  gap: 2px;
  padding: 4px 6px;
  border-radius: 8px;
  background: #08080D;
  border: 0.5px solid rgba(255, 255, 255, 0.1);
  flex-shrink: 0;
}
.mi-in-price-sm { width: 52px; font-size: 12px; color: #F4F6FA; text-align: right; }
.mi-foot {
  padding: 10px 14px calc(16px + env(safe-area-inset-bottom));
  border-top: 0.5px solid rgba(255, 255, 255, 0.09);
  background: #0A0A10;
  flex-shrink: 0;
}
.mi-foot-row { display: flex; align-items: center; gap: 12px; }
.mi-foot-stat { display: flex; align-items: center; gap: 8px; flex-shrink: 0; }
.mi-foot-cnt { font-size: 12.5px; font-weight: 600; color: #F4F6FA; }
.mi-btn-primary {
  flex: 1;
  text-align: center;
  padding: 11px 14px;
  border-radius: 999px;
  font-size: 13px;
  font-weight: 600;
  color: #09090D;
  background: linear-gradient(135deg, #F4F6FA 0%, #C8CFDF 100%);
}
.mi-btn-ghost {
  flex: 1;
  text-align: center;
  padding: 10px 12px;
  border-radius: 999px;
  font-size: 12.5px;
  color: #DCE1EE;
  background: rgba(255, 255, 255, 0.08);
  border: 0.5px solid rgba(255, 255, 255, 0.12);
}
.mi-btn-dis { opacity: 0.45; }
.mi-xl-trunc {
  margin-top: 6px;
  padding: 8px 10px;
  border-radius: 10px;
  font-size: 11px;
  color: #F5C369;
  background: rgba(245, 195, 105, 0.1);
  border: 0.5px solid rgba(245, 195, 105, 0.3);
  text-align: center;
}
.mi-empty {
  padding: 36px 16px;
  text-align: center;
  font-size: 12.5px;
  color: #7D8498;
}
</style>
