<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import { me } from '@/utils/session'
import { getOutputDeptList, type OutputDeptRow } from '../api/outputDept'
import {
  ensurePrinterAdminReady,
  getPrinterVendors,
  getPrinterList,
  createPrinter,
  updatePrinter,
  togglePrinter,
  deletePrinter,
  registerPrinter,
  testPrintPrinter,
  getPrintJobs,
  retryPrintJob,
  parsePrinterQr,
  type PrinterVendorItem,
  type PrinterRow,
  type PrintJobRow,
} from '../api/printer'

const loading = ref(false)
const saving = ref(false)
const accessDenied = ref(false)
const activeTab = ref<'printers' | 'jobs'>('printers')

const vendors = ref<PrinterVendorItem[]>([
  { code: 'xpyun', name: '芯烨云', liveConfigured: false },
  { code: 'hprt', name: '汉印', liveConfigured: false },
  { code: 'gpcloud', name: '佳博云', liveConfigured: false },
])
const printers = ref<PrinterRow[]>([])
const outputDepts = ref<OutputDeptRow[]>([])

// 打印任务记录
const jobsLoading = ref(false)
const jobsLoadingMore = ref(false)
const jobs = ref<PrintJobRow[]>([])
const jobsTotal = ref(0)
const jobsPageNo = ref(1)
const JOBS_PAGE_SIZE = 30
const jobStatusFilter = ref<'all' | 'ok' | 'fail'>('all')
const jobPrinterFilter = ref<number>(0)
let initInFlight = false

// 新增 / 编辑打印机弹层
const editOpen = ref(false)
const editing = ref<PrinterRow | null>(null)
const form = reactive({
  name: '',
  enabled: true,
  paperWidth: 80 as 58 | 80,
  vendor: 'xpyun',
  sn: '',
  secretKey: '',
  copies: 1,
  sceneOutput: true,
  sceneRunner: false,
  sceneCashier: false,
  sceneWine: false,
  outputDeptIds: [] as number[],
})

// 删除确认弹层（全暗黑自绘，禁用 uni.showModal）
const deleteTarget = ref<PrinterRow | null>(null)

// 小票文本预览弹层（测试出票 & 历史记录共用）
const previewOpen = ref(false)
const previewTitle = ref('')
const previewMeta = ref('')
const previewText = ref('')
const previewMock = ref(false)

// 扫码文本手动粘贴辅助（H5 或扫码失败兜底）
const scanPasteOpen = ref(false)
const scanPasteText = ref('')

const PAPER_OPTIONS: { value: 58 | 80; label: string; sub: string }[] = [
  { value: 80, label: '80mm', sub: '标准宽纸（默认）' },
  { value: 58, label: '58mm', sub: '小票窄纸' },
]

const JOB_STATUS_TABS: { key: 'all' | 'ok' | 'fail'; label: string }[] = [
  { key: 'all', label: '全部记录' },
  { key: 'ok', label: '已出票' },
  { key: 'fail', label: '失败待重试' },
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

const isReadOnly = computed(() => !!me.readOnly)
const enabledCount = computed(() => printers.value.filter((p) => p.enabled).length)
const registeredCount = computed(() => printers.value.filter((p) => p.registered).length)
const activeVendorObj = computed(() => vendors.value.find((v) => v.code === form.vendor) || vendors.value[0])
const jobsHasMore = computed(() => jobs.value.length < jobsTotal.value)
const selectableOutputDepts = computed(() =>
  outputDepts.value.filter((d) => d.status === 0 || form.outputDeptIds.includes(d.id)),
)

function toast(title: string) {
  uni.showToast({ title, icon: 'none', duration: 2400 })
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

function clearSensitiveState() {
  printers.value = []
  jobs.value = []
  jobsTotal.value = 0
  outputDepts.value = []
  editOpen.value = false
  editing.value = null
  deleteTarget.value = null
  previewOpen.value = false
  scanPasteOpen.value = false
}

async function initLoad() {
  if (initInFlight) return
  initInFlight = true
  try {
    const ready = await ensurePrinterAdminReady()
    if (ready === 'redirect') return
    if (ready === 'denied') {
      accessDenied.value = true
      clearSensitiveState()
      return
    }
    if (ready === 'error') {
      toast('登录状态校验失败，请重试')
      return
    }
    accessDenied.value = false
    await loadPrinters()
    if (activeTab.value === 'jobs') {
      await loadJobs(true)
    }
  } finally {
    initInFlight = false
  }
}

async function loadPrinters() {
  loading.value = true
  try {
    const [vList, pList, dList] = await Promise.all([
      getPrinterVendors().catch(() => vendors.value),
      getPrinterList(),
      getOutputDeptList().catch(() => [] as OutputDeptRow[]),
    ])
    if (vList && vList.length) vendors.value = vList
    printers.value = pList || []
    outputDepts.value = dList || []
  } catch (e: any) {
    toast((e && e.message) || '加载云打印机列表失败')
  } finally {
    loading.value = false
  }
}

async function loadJobs(reset = true) {
  if (reset) {
    jobsLoading.value = true
    jobsPageNo.value = 1
  } else {
    if (jobsLoading.value || jobsLoadingMore.value || !jobsHasMore.value) return
    jobsLoadingMore.value = true
    jobsPageNo.value += 1
  }
  try {
    const statusParam = jobStatusFilter.value === 'ok' ? 1 : (jobStatusFilter.value === 'fail' ? 2 : undefined)
    const res = await getPrintJobs({
      printerId: jobPrinterFilter.value > 0 ? jobPrinterFilter.value : undefined,
      status: statusParam,
      pageNo: jobsPageNo.value,
      pageSize: JOBS_PAGE_SIZE,
    })
    const rows = (res && res.list) || []
    jobs.value = reset ? rows : jobs.value.concat(rows)
    jobsTotal.value = Number((res && res.total) || jobs.value.length)
  } catch (e: any) {
    if (!reset && jobsPageNo.value > 1) jobsPageNo.value -= 1
    toast((e && e.message) || '加载打印记录失败')
  } finally {
    jobsLoading.value = false
    jobsLoadingMore.value = false
  }
}

function switchTab(tab: 'printers' | 'jobs') {
  activeTab.value = tab
  if (tab === 'jobs' && !accessDenied.value) {
    loadJobs(true)
  }
}

function onSelectJobStatus(st: 'all' | 'ok' | 'fail') {
  jobStatusFilter.value = st
  loadJobs(true)
}

function onSelectJobPrinter(pid: number) {
  jobPrinterFilter.value = pid
  loadJobs(true)
}

function sceneTags(p: PrinterRow): string[] {
  const tags: string[] = []
  if (p.sceneOutput) tags.push('出品单')
  if (p.sceneRunner) tags.push('传菜单')
  if (p.sceneCashier) tags.push('收银台单')
  if (p.sceneWine) tags.push('存取酒单')
  return tags
}

function statusBadgeText(p: PrinterRow): string {
  if (!p.enabled) return '已停用'
  if (p.lastStatus === 'fail') return '最近失败'
  if (p.registered) return p.vendorLiveConfigured ? '云端就绪' : '沙盒就绪'
  return '待注册'
}

function openCreate() {
  if (isReadOnly.value) return toast('只读巡检模式不可修改')
  editing.value = null
  form.name = ''
  form.enabled = true
  form.paperWidth = 80
  form.vendor = 'xpyun'
  form.sn = ''
  form.secretKey = ''
  form.copies = 1
  form.sceneOutput = true
  form.sceneRunner = false
  form.sceneCashier = false
  form.sceneWine = false
  form.outputDeptIds = []
  editOpen.value = true
}

function openEdit(p: PrinterRow) {
  if (isReadOnly.value) return toast('只读巡检模式不可修改')
  editing.value = p
  form.name = p.name || ''
  form.enabled = !!p.enabled
  form.paperWidth = p.paperWidth === 58 ? 58 : 80
  form.vendor = p.vendor || 'xpyun'
  form.sn = p.sn || ''
  form.secretKey = ''
  form.copies = Math.max(1, Math.min(5, Number(p.copies || 1)))
  form.sceneOutput = !!p.sceneOutput
  form.sceneRunner = !!p.sceneRunner
  form.sceneCashier = !!p.sceneCashier
  form.sceneWine = !!p.sceneWine
  form.outputDeptIds = Array.isArray(p.outputDeptIds) ? p.outputDeptIds.slice() : []
  editOpen.value = true
}

function toggleDept(deptId: number) {
  const idx = form.outputDeptIds.indexOf(deptId)
  if (idx >= 0) form.outputDeptIds.splice(idx, 1)
  else form.outputDeptIds.push(deptId)
}

function stepCopies(delta: number) {
  const next = form.copies + delta
  if (next >= 1 && next <= 5) form.copies = next
}

function applyParsedQr(raw: string) {
  const parsed = parsePrinterQr(raw)
  if (!parsed.sn && !parsed.secretKey) {
    toast('未识别出打印机编号，请手工核对填写')
    return
  }
  if (parsed.sn) form.sn = parsed.sn
  if (parsed.secretKey) form.secretKey = parsed.secretKey
  if (parsed.vendor && vendors.value.some((v) => v.code === parsed.vendor)) {
    form.vendor = parsed.vendor
  }
  toast(parsed.secretKey ? '已识别编号 SN 与秘钥' : '已识别打印机编号 SN')
}

function onScanQr() {
  // #ifdef H5
  scanPasteText.value = ''
  scanPasteOpen.value = true
  // #endif
  // #ifndef H5
  uni.scanCode({
    onlyFromCamera: false,
    scanType: ['qrCode', 'barCode'],
    success: (res: any) => {
      applyParsedQr(String((res && res.result) || ''))
    },
    fail: () => {
      toast('未完成扫码，也可直接输入 SN 与秘钥')
    },
  })
  // #endif
}

function confirmScanPaste() {
  const t = scanPasteText.value.trim()
  if (!t) return toast('请粘贴机身二维码内容')
  applyParsedQr(t)
  scanPasteOpen.value = false
}

function goOutputDeptPage() {
  editOpen.value = false
  uni.navigateTo({ url: '/sub-manage/output-dept/index' })
}

async function onSave() {
  if (saving.value || isReadOnly.value) return
  const nm = form.name.trim()
  const sn = form.sn.trim()
  if (!nm) return toast('请填写打印机名称')
  if (!sn || sn.length < 2) return toast('请填写打印机编号（SN）')
  if (!form.sceneOutput && !form.sceneRunner && !form.sceneCashier && !form.sceneWine) {
    return toast('请至少勾选 1 项打印单据功能')
  }
  saving.value = true
  try {
    const payload: any = {
      name: nm,
      enabled: form.enabled,
      paperWidth: form.paperWidth,
      vendor: form.vendor,
      sn,
      copies: form.copies,
      sceneOutput: form.sceneOutput,
      sceneRunner: form.sceneRunner,
      sceneCashier: form.sceneCashier,
      sceneWine: form.sceneWine,
      outputDeptIds: form.sceneOutput ? form.outputDeptIds.slice() : [],
    }
    if (editing.value) {
      payload.id = editing.value.id
      if (form.secretKey.trim() !== '') {
        payload.secretKey = form.secretKey.trim()
      }
      await updatePrinter(payload)
      toast('打印机配置已更新')
    } else {
      payload.secretKey = form.secretKey.trim()
      await createPrinter(payload)
      toast('云打印机已添加')
    }
    editOpen.value = false
    await loadPrinters()
  } catch (e: any) {
    toast((e && e.message) || '保存失败')
  } finally {
    saving.value = false
  }
}

async function onQuickToggle(p: PrinterRow) {
  if (isReadOnly.value) return toast('只读巡检模式不可修改')
  if (saving.value) return
  saving.value = true
  try {
    await togglePrinter(p.id, !p.enabled)
    toast(!p.enabled ? `已启用「${p.name}」` : `已停用「${p.name}」`)
    await loadPrinters()
  } catch (e: any) {
    toast((e && e.message) || '切换状态失败')
  } finally {
    saving.value = false
  }
}

async function onRegister(p: PrinterRow) {
  if (saving.value || isReadOnly.value) return
  saving.value = true
  try {
    const res = await registerPrinter(p.id)
    toast((res && res.message) || (res && res.ok ? '注册成功' : '注册失败'))
    await loadPrinters()
  } catch (e: any) {
    toast((e && e.message) || '注册云打印机失败')
  } finally {
    saving.value = false
  }
}

async function onTestPrint(p: PrinterRow) {
  if (saving.value || isReadOnly.value) return
  if (!p.enabled) return toast('打印机已停用，请先启用')
  saving.value = true
  try {
    const res = await testPrintPrinter(p.id)
    toast((res && res.message) || (res && res.ok ? '测试出票已发送' : '测试出票失败'))
    if (res && res.renderedText) {
      previewTitle.value = `${p.name} · 测试出票预览`
      previewMeta.value = `${p.vendorName} · ${p.paperWidth}mm · ${p.copies}份${res.externalJobId ? ` · ${res.externalJobId}` : ''}`
      previewText.value = res.renderedText
      previewMock.value = !!res.mock
      previewOpen.value = true
    }
    await loadPrinters()
    if (activeTab.value === 'jobs') await loadJobs()
  } catch (e: any) {
    toast((e && e.message) || '测试出票失败')
  } finally {
    saving.value = false
  }
}

function openJobPreview(j: PrintJobRow) {
  previewTitle.value = `${j.bizTypeLabel || '打印单据'}${j.tableNo ? ` · ${j.tableNo}` : ''}`
  previewMeta.value = `${j.printerName}（${j.vendorName}） · ${j.createTime}${j.externalJobId ? ` · ${j.externalJobId}` : ''}`
  previewText.value = j.renderedText || '暂无纸票文本快照'
  previewMock.value = String(j.externalJobId || '').startsWith('MOCK-')
  previewOpen.value = true
}

async function onRetryJob(j: PrintJobRow) {
  if (saving.value || isReadOnly.value || !j.canRetry) return
  saving.value = true
  try {
    const res = await retryPrintJob(j.id)
    toast((res && res.message) || (res && res.ok ? '重打成功' : '重打失败'))
    await loadJobs()
    await loadPrinters()
  } catch (e: any) {
    toast((e && e.message) || '重试打印失败')
  } finally {
    saving.value = false
  }
}

function askDelete(p: PrinterRow) {
  if (isReadOnly.value) return toast('只读巡检模式不可删除')
  deleteTarget.value = p
}

async function confirmDelete() {
  if (!deleteTarget.value || saving.value) return
  saving.value = true
  try {
    const nm = deleteTarget.value.name
    await deletePrinter(deleteTarget.value.id)
    deleteTarget.value = null
    toast(`已删除「${nm}」`)
    await loadPrinters()
  } catch (e: any) {
    toast((e && e.message) || '删除失败')
  } finally {
    saving.value = false
  }
}

onShow(() => { initLoad() })
</script>

<template>
  <view class="pt-page">
    <view class="pt-head" :style="{ paddingTop: headPad + 'px', paddingRight: (capRight > 0 ? capRight : 16) + 'px' }">
      <view class="pt-back" @tap="goBack">‹ 返回</view>
      <view class="pt-title-wrap">
        <text class="pt-title">云打印机中心</text>
        <text class="pt-sub">芯烨云 · 汉印 · 佳博云 · 按出品部门分单</text>
      </view>
    </view>

    <!-- 无权限兜底 -->
    <view v-if="accessDenied" class="pt-denied">
      <text class="pt-denied-t">暂无云打印机管理权限</text>
      <text class="pt-denied-sub">仅店主或具备后台管理与打印配置权限的岗位可访问此页。</text>
      <view class="pt-btn-ghost" @tap="goBack">返回工作台</view>
    </view>

    <template v-else>
      <!-- 顶部双 Tab + 概要 -->
      <view class="pt-top-bar">
        <view class="pt-tabs">
          <view class="pt-tab" :class="{ on: activeTab === 'printers' }" @tap="switchTab('printers')">
            <text>云打印机</text>
            <text class="pt-tab-num">{{ printers.length }}</text>
          </view>
          <view class="pt-tab" :class="{ on: activeTab === 'jobs' }" @tap="switchTab('jobs')">
            <text>打印记录</text>
            <text v-if="jobsTotal > 0" class="pt-tab-num">{{ jobsTotal }}</text>
          </view>
        </view>
        <view v-if="activeTab === 'printers' && !isReadOnly" class="pt-btn-primary" @tap="openCreate">
          <text>+ 添加打印机</text>
        </view>
      </view>

      <!-- Tab 1：云打印机列表 -->
      <scroll-view v-if="activeTab === 'printers'" scroll-y class="pt-scroll">
        <!-- 概览统计条 -->
        <view class="pt-stat-row">
          <view class="pt-stat-card">
            <text class="pt-stat-k">已绑定</text>
            <text class="pt-stat-v">{{ printers.length }}</text>
          </view>
          <view class="pt-stat-card">
            <text class="pt-stat-k">启用中</text>
            <text class="pt-stat-v ok">{{ enabledCount }}</text>
          </view>
          <view class="pt-stat-card">
            <text class="pt-stat-k">已注册</text>
            <text class="pt-stat-v">{{ registeredCount }}</text>
          </view>
        </view>

        <!-- 厂商通道状态条 -->
        <view class="pt-vendor-strip">
          <view v-for="v in vendors" :key="v.code" class="pt-v-chip">
            <text class="pt-v-name">{{ v.name }}</text>
            <text class="pt-v-mode" :class="{ live: v.liveConfigured }">{{ v.liveConfigured ? '直连' : '沙盒' }}</text>
          </view>
        </view>

        <view v-if="loading && !printers.length" class="pt-empty">
          <text class="pt-empty-t">正在读取云打印机配置…</text>
        </view>

        <view v-else-if="!printers.length" class="pt-empty">
          <text class="pt-empty-t">暂未绑定云打印机</text>
          <text class="pt-empty-s">支持芯烨云、汉印、佳博云，扫码填入 SN 与秘钥即可按出品部门分单打票。</text>
          <view v-if="!isReadOnly" class="pt-btn-primary pt-empty-btn" @tap="openCreate">立即添加第 1 台</view>
        </view>

        <view v-else class="pt-list">
          <view v-for="p in printers" :key="p.id" class="pt-card" :class="{ off: !p.enabled }">
            <view class="pt-card-top">
              <view class="pt-card-head">
                <text class="pt-card-name">{{ p.name }}</text>
                <view class="pt-badge" :class="{ ok: p.enabled && p.registered && p.lastStatus !== 'fail', fail: p.lastStatus === 'fail', off: !p.enabled }">
                  <text>{{ statusBadgeText(p) }}</text>
                </view>
              </view>
              <view class="pt-switch" :class="{ on: p.enabled, disabled: isReadOnly }" @tap="onQuickToggle(p)">
                <view class="pt-switch-dot" />
              </view>
            </view>

            <view class="pt-meta-row">
              <text class="pt-meta-tag">{{ p.vendorName }}</text>
              <text class="pt-meta-tag">{{ p.paperWidth }}mm</text>
              <text class="pt-meta-tag">{{ p.copies }} 份/单</text>
              <text class="pt-meta-sn">SN: {{ p.sn }}</text>
              <text v-if="p.hasSecretKey" class="pt-meta-key">KEY: {{ p.secretKeyMask }}</text>
            </view>

            <view class="pt-tags">
              <text v-for="sg in sceneTags(p)" :key="sg" class="pt-scene-tag">{{ sg }}</text>
            </view>

            <view v-if="p.sceneOutput" class="pt-dept-line">
              <text class="pt-dept-k">出品口：</text>
              <text v-if="p.outputDeptNames && p.outputDeptNames.length" class="pt-dept-v">{{ p.outputDeptNames.join('、') }}</text>
              <text v-else class="pt-dept-v muted">全部出品（总出品兜底）</text>
            </view>

            <view v-if="p.lastError" class="pt-err-line">
              <text>最近异常：{{ p.lastError }}</text>
            </view>

            <view v-if="!isReadOnly" class="pt-actions">
              <view class="pt-act" @tap="onRegister(p)">
                <text>{{ p.registered ? '重新注册' : '注册云端' }}</text>
              </view>
              <view class="pt-act accent" @tap="onTestPrint(p)">
                <text>测试出票</text>
              </view>
              <view class="pt-act" @tap="openEdit(p)">
                <text>编辑</text>
              </view>
              <view class="pt-act danger" @tap="askDelete(p)">
                <text>删除</text>
              </view>
            </view>
          </view>
        </view>
        <view class="pt-pad-b" />
      </scroll-view>

      <!-- Tab 2：打印记录与失败重试 -->
      <scroll-view v-else scroll-y class="pt-scroll" @scrolltolower="loadJobs(false)">
        <view class="pt-filter-row">
          <view
            v-for="t in JOB_STATUS_TABS"
            :key="t.key"
            class="pt-pill"
            :class="{ on: jobStatusFilter === t.key }"
            @tap="onSelectJobStatus(t.key)"
          >
            <text>{{ t.label }}</text>
          </view>
        </view>

        <scroll-view v-if="printers.length > 0" scroll-x class="pt-printer-pills">
          <view class="pt-pill-row">
            <view class="pt-pill sm" :class="{ on: jobPrinterFilter === 0 }" @tap="onSelectJobPrinter(0)">
              <text>全部打印机</text>
            </view>
            <view
              v-for="p in printers"
              :key="p.id"
              class="pt-pill sm"
              :class="{ on: jobPrinterFilter === p.id }"
              @tap="onSelectJobPrinter(p.id)"
            >
              <text>{{ p.name }}</text>
            </view>
          </view>
        </scroll-view>

        <view v-if="jobsLoading && !jobs.length" class="pt-empty">
          <text class="pt-empty-t">正在加载打印任务…</text>
        </view>

        <view v-else-if="!jobs.length" class="pt-empty">
          <text class="pt-empty-t">暂无打印任务记录</text>
          <text class="pt-empty-s">下单、退品、结账、赠酒、验券、日结、存取酒或测试出票后，任务记录会在此展示。</text>
        </view>

        <view v-else class="pt-list">
          <view v-for="j in jobs" :key="j.id" class="pt-job-card">
            <view class="pt-job-top">
              <view class="pt-job-title-wrap">
                <text class="pt-job-title">{{ j.bizTypeLabel }}</text>
                <text v-if="j.tableNo" class="pt-job-table">{{ j.tableNo }}</text>
              </view>
              <view class="pt-badge" :class="{ ok: j.status === 1, fail: j.status === 2 }">
                <text>{{ j.status === 1 ? '成功' : (j.status === 2 ? '失败' : '处理中') }}</text>
              </view>
            </view>
            <view class="pt-job-meta">
              <text>{{ j.printerName }}（{{ j.vendorName }}）</text>
              <text class="pt-job-time">{{ j.createTime }}</text>
            </view>
            <view v-if="j.lastError" class="pt-job-note" :class="{ err: j.status === 2 }">
              <text>{{ j.lastError }}</text>
            </view>
            <view class="pt-job-acts">
              <view class="pt-act" @tap="openJobPreview(j)">
                <text>查看小票</text>
              </view>
              <view v-if="j.canRetry && !isReadOnly" class="pt-act accent" @tap="onRetryJob(j)">
                <text>重试出票（已试 {{ j.retryCount }} 次）</text>
              </view>
            </view>
          </view>
          <view v-if="jobsHasMore" class="pt-load-more" @tap="loadJobs(false)">
            <text>{{ jobsLoadingMore ? '加载更多中…' : '加载更多打印记录' }}</text>
          </view>
          <view v-else-if="jobs.length > 0" class="pt-load-end">
            <text>已显示全部 {{ jobsTotal }} 条记录</text>
          </view>
        </view>
        <view class="pt-pad-b" />
      </scroll-view>
    </template>

    <!-- 新增 / 编辑云打印机弹层 -->
    <view v-if="!accessDenied && editOpen" class="pt-mask" @tap="editOpen = false" @touchmove.stop.prevent>
      <view class="pt-sheet" @tap.stop>
        <view class="pt-sheet-hd">
          <text class="pt-sheet-t">{{ editing ? '编辑云打印机' : '添加云打印机' }}</text>
          <text class="pt-sheet-x" @tap="editOpen = false">✕</text>
        </view>

        <scroll-view scroll-y class="pt-sheet-bd">
          <!-- 名称 -->
          <view class="pt-field">
            <text class="pt-label">打印机名称</text>
            <input
              class="pt-input"
              :value="form.name"
              maxlength="40"
              placeholder="如：吧台出品机、收银总台"
              placeholder-class="pt-ph"
              @input="form.name = val($event)"
            />
          </view>

          <!-- 纸张规格 -->
          <view class="pt-field">
            <text class="pt-label">纸张规格</text>
            <view class="pt-seg-row">
              <view
                v-for="op in PAPER_OPTIONS"
                :key="op.value"
                class="pt-seg"
                :class="{ on: form.paperWidth === op.value }"
                @tap="form.paperWidth = op.value"
              >
                <text class="pt-seg-t">{{ op.label }}</text>
                <text class="pt-seg-s">{{ op.sub }}</text>
              </view>
            </view>
          </view>

          <!-- 云厂商 -->
          <view class="pt-field">
            <view class="pt-label-row">
              <text class="pt-label">云打印厂商</text>
              <text class="pt-label-tip">{{ activeVendorObj && activeVendorObj.liveConfigured ? '已配真云端 Key' : '沙盒模拟模式' }}</text>
            </view>
            <view class="pt-vendor-grid">
              <view
                v-for="v in vendors"
                :key="v.code"
                class="pt-v-opt"
                :class="{ on: form.vendor === v.code }"
                @tap="form.vendor = v.code"
              >
                <text>{{ v.name }}</text>
              </view>
            </view>
          </view>

          <!-- 扫码识别 + SN + 秘钥 -->
          <view class="pt-field">
            <view class="pt-label-row">
              <text class="pt-label">机身编号（SN）与秘钥</text>
              <view class="pt-scan-btn" @tap="onScanQr">
                <text>扫码识别</text>
              </view>
            </view>
            <input
              class="pt-input"
              :value="form.sn"
              maxlength="64"
              placeholder="输入或扫码识别打印机 SN 编号"
              placeholder-class="pt-ph"
              @input="form.sn = val($event)"
            />
            <input
              class="pt-input pt-mt8"
              :value="form.secretKey"
              maxlength="128"
              :placeholder="editing && editing.hasSecretKey ? '已保存秘钥（留空则保持原秘钥不变）' : '输入打印机秘钥 KEY（选填/按厂商要求）'"
              placeholder-class="pt-ph"
              @input="form.secretKey = val($event)"
            />
          </view>

          <!-- 打印份数 -->
          <view class="pt-field pt-inline-field">
            <view>
              <text class="pt-label">单次打印份数</text>
              <text class="pt-field-desc">每次出票自动连打份数（1–5 份）</text>
            </view>
            <view class="pt-stepper">
              <view class="pt-step-btn" @tap="stepCopies(-1)">−</view>
              <text class="pt-step-val">{{ form.copies }}</text>
              <view class="pt-step-btn" @tap="stepCopies(1)">+</view>
            </view>
          </view>

          <!-- 4 大单据功能 -->
          <view class="pt-field">
            <text class="pt-label">打印单据功能（可多选）</text>
            <view class="pt-scene-grid">
              <view class="pt-scene-card" :class="{ on: form.sceneOutput }" @tap="form.sceneOutput = !form.sceneOutput">
                <text class="pt-sc-t">出品单</text>
                <text class="pt-sc-s">下单/退品按出品口分单</text>
              </view>
              <view class="pt-scene-card" :class="{ on: form.sceneRunner }" @tap="form.sceneRunner = !form.sceneRunner">
                <text class="pt-sc-t">传菜单</text>
                <text class="pt-sc-s">整批汇总通知传菜员</text>
              </view>
              <view class="pt-scene-card" :class="{ on: form.sceneCashier }" @tap="form.sceneCashier = !form.sceneCashier">
                <text class="pt-sc-t">收银台单</text>
                <text class="pt-sc-s">结账/赠酒/验券/日结</text>
              </view>
              <view class="pt-scene-card" :class="{ on: form.sceneWine }" @tap="form.sceneWine = !form.sceneWine">
                <text class="pt-sc-t">存取酒单</text>
                <text class="pt-sc-s">存酒凭条与取酒出库单</text>
              </view>
            </view>
          </view>

          <!-- 出品部门选择（仅勾出品单展开） -->
          <view v-if="form.sceneOutput" class="pt-field pt-dept-box">
            <view class="pt-label-row">
              <text class="pt-label">关联出品部门</text>
              <text class="pt-link" @tap="goOutputDeptPage">管理出品部门 ›</text>
            </view>
            <view v-if="selectableOutputDepts.length > 0" class="pt-dept-chips">
              <view
                v-for="d in selectableOutputDepts"
                :key="d.id"
                class="pt-dept-chip"
                :class="{ on: form.outputDeptIds.includes(d.id) }"
                @tap="toggleDept(d.id)"
              >
                <text>{{ d.name }}{{ d.status !== 0 ? ' (已停用)' : '' }}</text>
              </view>
            </view>
            <text class="pt-dept-hint">
              {{ form.outputDeptIds.length > 0 ? '仅打印所选出品部门旗下商品的出品单。' : '未勾选特定部门时，默认作为总出品口接收全部出品单。' }}
            </text>
          </view>

          <!-- 启用开关 -->
          <view class="pt-field pt-inline-field">
            <view>
              <text class="pt-label">启用状态</text>
              <text class="pt-field-desc">停用后业务触发不会向此机发单</text>
            </view>
            <view class="pt-switch" :class="{ on: form.enabled }" @tap="form.enabled = !form.enabled">
              <view class="pt-switch-dot" />
            </view>
          </view>
        </scroll-view>

        <view class="pt-sheet-ft">
          <view class="pt-btn-ghost" @tap="editOpen = false">取消</view>
          <view class="pt-btn-primary pt-ft-save" @tap="onSave">
            <text>{{ saving ? '保存中…' : '保存配置' }}</text>
          </view>
        </view>
      </view>
    </view>

    <!-- 删除确认弹层 -->
    <view v-if="!accessDenied && deleteTarget" class="pt-mask" @tap="deleteTarget = null" @touchmove.stop.prevent>
      <view class="pt-dialog" @tap.stop>
        <text class="pt-dlg-t">确认删除云打印机？</text>
        <text class="pt-dlg-s">将移除「{{ deleteTarget.name }}」（SN: {{ deleteTarget.sn }}），后续下单与结账不再向该设备出票。</text>
        <view class="pt-dlg-ft">
          <view class="pt-btn-ghost" @tap="deleteTarget = null">取消</view>
          <view class="pt-btn-danger" @tap="confirmDelete">{{ saving ? '删除中…' : '确认删除' }}</view>
        </view>
      </view>
    </view>

    <!-- 小票文本预览弹层 -->
    <view v-if="!accessDenied && previewOpen" class="pt-mask" @tap="previewOpen = false" @touchmove.stop.prevent>
      <view class="pt-sheet pt-preview-sheet" @tap.stop>
        <view class="pt-sheet-hd">
          <view class="pt-prev-hd">
            <text class="pt-sheet-t">{{ previewTitle }}</text>
            <text class="pt-prev-meta">{{ previewMeta }}</text>
          </view>
          <text class="pt-sheet-x" @tap="previewOpen = false">✕</text>
        </view>
        <scroll-view scroll-y class="pt-prev-bd">
          <view v-if="previewMock" class="pt-mock-banner">
            <text>当前为沙盒模拟预览（配置真实云厂商环境变量 Key 后自动零代码直连真机）</text>
          </view>
          <view class="pt-ticket-paper">
            <text class="pt-ticket-pre" selectable>{{ previewText }}</text>
          </view>
        </scroll-view>
        <view class="pt-sheet-ft">
          <view class="pt-btn-primary pt-ft-save" @tap="previewOpen = false">关闭预览</view>
        </view>
      </view>
    </view>

    <!-- H5 扫码文本识别弹层 -->
    <view v-if="!accessDenied && scanPasteOpen" class="pt-mask" @tap="scanPasteOpen = false" @touchmove.stop.prevent>
      <view class="pt-dialog" @tap.stop>
        <text class="pt-dlg-t">粘贴机身二维码内容</text>
        <text class="pt-dlg-s">微信小程序端可直接调用相机扫码；网页端可粘贴机身二维码文本自动拆出 SN 与秘钥。</text>
        <textarea
          class="pt-textarea"
          :value="scanPasteText"
          maxlength="300"
          placeholder="如：SN:XP900123;KEY:ABCD1234 或 JSON / URL"
          placeholder-class="pt-ph"
          @input="scanPasteText = val($event)"
        />
        <view class="pt-dlg-ft">
          <view class="pt-btn-ghost" @tap="scanPasteOpen = false">取消</view>
          <view class="pt-btn-primary" @tap="confirmScanPaste">识别填入</view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped>
.pt-page {
  min-height: 100vh;
  height: 100vh;
  display: flex;
  flex-direction: column;
  background: #060609;
  color: #E5E8F0;
  font-family: 'Outfit', -apple-system, BlinkMacSystemFont, 'PingFang SC', sans-serif;
  box-sizing: border-box;
}
.pt-head {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px 16px 12px;
  border-bottom: 1px solid rgba(207, 214, 230, 0.08);
  background: #0A0A0F;
}
.pt-back {
  padding: 6px 10px;
  border-radius: 10px;
  background: rgba(207, 214, 230, 0.08);
  color: #CFD6E6;
  font-size: 13px;
  font-weight: 600;
  flex-shrink: 0;
}
.pt-title-wrap {
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.pt-title {
  font-size: 17px;
  font-weight: 700;
  color: #F3F5FA;
  letter-spacing: 0.2px;
}
.pt-sub {
  font-size: 11px;
  color: #848D9F;
  margin-top: 2px;
}
.pt-denied {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 32px 24px;
  text-align: center;
  gap: 10px;
}
.pt-denied-t { font-size: 16px; font-weight: 700; color: #E5E8F0; }
.pt-denied-sub { font-size: 13px; color: #848D9F; line-height: 1.5; margin-bottom: 8px; }
.pt-top-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 12px 16px 8px;
}
.pt-tabs {
  display: flex;
  background: #0F0F14;
  border: 1px solid rgba(207, 214, 230, 0.1);
  border-radius: 12px;
  padding: 3px;
  gap: 4px;
}
.pt-tab {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 7px 12px;
  border-radius: 9px;
  font-size: 13px;
  color: #8E97AA;
  font-weight: 600;
}
.pt-tab.on {
  background: rgba(207, 214, 230, 0.14);
  color: #F3F5FA;
}
.pt-tab-num {
  font-size: 11px;
  font-variant-numeric: tabular-nums;
  padding: 1px 6px;
  border-radius: 99px;
  background: rgba(207, 214, 230, 0.12);
  color: #CFD6E6;
}
.pt-btn-primary {
  padding: 8px 14px;
  border-radius: 11px;
  background: #C4253D;
  color: #FFFFFF;
  font-size: 13px;
  font-weight: 700;
  text-align: center;
}
.pt-btn-ghost {
  padding: 9px 16px;
  border-radius: 11px;
  background: rgba(207, 214, 230, 0.08);
  border: 1px solid rgba(207, 214, 230, 0.12);
  color: #CFD6E6;
  font-size: 13px;
  font-weight: 600;
  text-align: center;
}
.pt-btn-danger {
  padding: 9px 16px;
  border-radius: 11px;
  background: #C4253D;
  color: #FFFFFF;
  font-size: 13px;
  font-weight: 700;
  text-align: center;
}
.pt-scroll {
  flex: 1;
  min-height: 0;
  padding: 4px 16px 0;
  box-sizing: border-box;
}
.pt-stat-row {
  display: flex;
  gap: 8px;
  margin-bottom: 10px;
}
.pt-stat-card {
  flex: 1;
  background: #0F0F14;
  border: 1px solid rgba(207, 214, 230, 0.08);
  border-radius: 12px;
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.pt-stat-k { font-size: 11px; color: #848D9F; }
.pt-stat-v {
  font-size: 20px;
  font-weight: 700;
  color: #E5E8F0;
  font-variant-numeric: tabular-nums;
}
.pt-stat-v.ok { color: #36C28F; }
.pt-vendor-strip {
  display: flex;
  gap: 8px;
  margin-bottom: 12px;
}
.pt-v-chip {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 7px 10px;
  border-radius: 10px;
  background: #0D0D13;
  border: 1px solid rgba(207, 214, 230, 0.07);
}
.pt-v-name { font-size: 12px; color: #CFD6E6; font-weight: 600; }
.pt-v-mode {
  font-size: 10px;
  padding: 2px 6px;
  border-radius: 99px;
  background: rgba(126, 168, 248, 0.14);
  color: #93B8FA;
}
.pt-v-mode.live {
  background: rgba(54, 194, 143, 0.16);
  color: #36C28F;
}
.pt-empty {
  margin-top: 32px;
  padding: 28px 20px;
  border-radius: 16px;
  background: #0F0F14;
  border: 1px dashed rgba(207, 214, 230, 0.14);
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
  gap: 8px;
}
.pt-empty-t { font-size: 15px; font-weight: 700; color: #E5E8F0; }
.pt-empty-s { font-size: 12px; color: #848D9F; line-height: 1.5; }
.pt-empty-btn { margin-top: 8px; }
.pt-list { display: flex; flex-direction: column; gap: 10px; }
.pt-card {
  background: #0F0F14;
  border: 1px solid rgba(207, 214, 230, 0.1);
  border-radius: 14px;
  padding: 13px 14px;
  display: flex;
  flex-direction: column;
  gap: 9px;
}
.pt-card.off { opacity: 0.68; }
.pt-card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.pt-card-head {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  flex-wrap: wrap;
}
.pt-card-name { font-size: 15px; font-weight: 700; color: #F3F5FA; }
.pt-badge {
  font-size: 11px;
  font-weight: 600;
  padding: 2px 8px;
  border-radius: 99px;
  background: rgba(207, 214, 230, 0.12);
  color: #CFD6E6;
}
.pt-badge.ok { background: rgba(54, 194, 143, 0.16); color: #36C28F; }
.pt-badge.fail { background: rgba(196, 37, 61, 0.22); color: #F26D82; }
.pt-badge.off { background: rgba(132, 141, 159, 0.16); color: #8E97AA; }
.pt-switch {
  width: 44px;
  height: 24px;
  border-radius: 99px;
  background: rgba(207, 214, 230, 0.16);
  padding: 2px;
  box-sizing: border-box;
  display: flex;
  align-items: center;
  flex-shrink: 0;
}
.pt-switch.on {
  background: #C4253D;
  justify-content: flex-end;
}
.pt-switch.disabled {
  opacity: 0.4;
}
.pt-switch-dot {
  width: 20px;
  height: 20px;
  border-radius: 50%;
  background: #F5F7FC;
}
.pt-meta-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  font-size: 12px;
  color: #9BA4B5;
  font-variant-numeric: tabular-nums;
}
.pt-meta-tag {
  padding: 2px 7px;
  border-radius: 6px;
  background: rgba(207, 214, 230, 0.08);
  color: #CFD6E6;
  font-size: 11px;
}
.pt-meta-sn, .pt-meta-key { color: #8E97AA; font-size: 11px; }
.pt-tags { display: flex; flex-wrap: wrap; gap: 6px; }
.pt-scene-tag {
  font-size: 11px;
  padding: 3px 9px;
  border-radius: 7px;
  background: rgba(207, 214, 230, 0.1);
  border: 1px solid rgba(207, 214, 230, 0.14);
  color: #E5E8F0;
}
.pt-dept-line { font-size: 12px; line-height: 1.4; }
.pt-dept-k { color: #848D9F; }
.pt-dept-v { color: #CFD6E6; }
.pt-dept-v.muted { color: #7C8598; }
.pt-err-line {
  font-size: 12px;
  color: #F26D82;
  background: rgba(196, 37, 61, 0.12);
  border-radius: 8px;
  padding: 6px 9px;
}
.pt-actions {
  display: flex;
  gap: 8px;
  padding-top: 6px;
  border-top: 1px solid rgba(207, 214, 230, 0.07);
}
.pt-act {
  flex: 1;
  text-align: center;
  padding: 7px 6px;
  border-radius: 9px;
  background: rgba(207, 214, 230, 0.07);
  color: #CFD6E6;
  font-size: 12px;
  font-weight: 600;
}
.pt-act.accent {
  background: rgba(196, 37, 61, 0.18);
  border: 1px solid rgba(196, 37, 61, 0.42);
  color: #F5B2BD;
}
.pt-act.danger { color: #EB6E82; }
.pt-filter-row {
  display: flex;
  gap: 8px;
  margin-bottom: 8px;
}
.pt-printer-pills { white-space: nowrap; margin-bottom: 10px; }
.pt-pill-row { display: inline-flex; gap: 8px; }
.pt-pill {
  padding: 6px 12px;
  border-radius: 99px;
  background: #0F0F14;
  border: 1px solid rgba(207, 214, 230, 0.1);
  color: #8E97AA;
  font-size: 12px;
  font-weight: 600;
  flex-shrink: 0;
}
.pt-pill.sm { padding: 5px 10px; font-size: 11px; }
.pt-pill.on {
  background: rgba(196, 37, 61, 0.18);
  border-color: rgba(196, 37, 61, 0.55);
  color: #F5F7FC;
}
.pt-job-card {
  background: #0F0F14;
  border: 1px solid rgba(207, 214, 230, 0.09);
  border-radius: 13px;
  padding: 12px 13px;
  display: flex;
  flex-direction: column;
  gap: 7px;
}
.pt-job-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.pt-job-title-wrap { display: flex; align-items: center; gap: 7px; }
.pt-job-title { font-size: 14px; font-weight: 700; color: #F3F5FA; }
.pt-job-table {
  font-size: 11px;
  padding: 2px 7px;
  border-radius: 6px;
  background: rgba(207, 214, 230, 0.1);
  color: #CFD6E6;
}
.pt-job-meta {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  font-size: 12px;
  color: #8E97AA;
}
.pt-job-time { font-variant-numeric: tabular-nums; }
.pt-job-note { font-size: 12px; color: #848D9F; line-height: 1.4; }
.pt-job-note.err { color: #F26D82; }
.pt-job-acts { display: flex; gap: 8px; padding-top: 4px; }
.pt-load-more {
  text-align: center;
  padding: 11px 0;
  border-radius: 10px;
  background: rgba(207, 214, 230, 0.06);
  color: #CFD6E6;
  font-size: 12px;
}
.pt-load-end {
  text-align: center;
  padding: 10px 0;
  color: #6B7487;
  font-size: 11px;
}
.pt-pad-b { height: 28px; }

/* 弹层与表单 */
.pt-mask {
  position: fixed;
  top: 0;
  right: 0;
  bottom: 0;
  left: 0;
  background: rgba(3, 3, 6, 0.78);
  display: flex;
  align-items: flex-end;
  justify-content: center;
  z-index: 900;
}
.pt-sheet {
  width: 100%;
  max-height: 88vh;
  background: #0F0F14;
  border-top: 1px solid rgba(207, 214, 230, 0.14);
  border-radius: 20px 20px 0 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.pt-sheet-hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 15px 16px 12px;
  border-bottom: 1px solid rgba(207, 214, 230, 0.08);
}
.pt-sheet-t { font-size: 16px; font-weight: 700; color: #F3F5FA; }
.pt-sheet-x { font-size: 18px; color: #8E97AA; padding: 4px 8px; }
.pt-sheet-bd {
  max-height: 65vh;
  padding: 14px 16px;
  box-sizing: border-box;
}
.pt-sheet-ft {
  display: flex;
  gap: 10px;
  padding: 12px 16px 20px;
  border-top: 1px solid rgba(207, 214, 230, 0.08);
}
.pt-ft-save { flex: 1; }
.pt-field { margin-bottom: 14px; }
.pt-label-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 7px;
}
.pt-label { display: block; font-size: 13px; font-weight: 600; color: #CFD6E6; margin-bottom: 7px; }
.pt-label-row .pt-label { margin-bottom: 0; }
.pt-label-tip { font-size: 11px; color: #848D9F; }
.pt-link { font-size: 12px; color: #CFD6E6; text-decoration: underline; }
.pt-input {
  width: 100%;
  height: 42px;
  background: #060609;
  border: 1px solid rgba(207, 214, 230, 0.14);
  border-radius: 10px;
  padding: 0 12px;
  color: #F3F5FA;
  font-size: 14px;
  box-sizing: border-box;
}
.pt-mt8 { margin-top: 8px; }
.pt-ph { color: #5E6678; }
.pt-seg-row { display: flex; gap: 10px; }
.pt-seg {
  flex: 1;
  padding: 10px 12px;
  border-radius: 11px;
  background: #060609;
  border: 1px solid rgba(207, 214, 230, 0.12);
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.pt-seg.on {
  background: rgba(196, 37, 61, 0.15);
  border-color: #C4253D;
}
.pt-seg-t { font-size: 14px; font-weight: 700; color: #F3F5FA; }
.pt-seg-s { font-size: 11px; color: #848D9F; }
.pt-vendor-grid { display: flex; gap: 8px; }
.pt-v-opt {
  flex: 1;
  text-align: center;
  padding: 10px 8px;
  border-radius: 10px;
  background: #060609;
  border: 1px solid rgba(207, 214, 230, 0.12);
  color: #CFD6E6;
  font-size: 13px;
  font-weight: 600;
}
.pt-v-opt.on {
  background: rgba(196, 37, 61, 0.18);
  border-color: #C4253D;
  color: #FFFFFF;
}
.pt-scan-btn {
  padding: 4px 10px;
  border-radius: 8px;
  background: rgba(207, 214, 230, 0.12);
  border: 1px solid rgba(207, 214, 230, 0.22);
  color: #F3F5FA;
  font-size: 12px;
  font-weight: 600;
}
.pt-inline-field {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.pt-field-desc { display: block; font-size: 11px; color: #7C8598; margin-top: 2px; }
.pt-stepper {
  display: flex;
  align-items: center;
  gap: 10px;
  background: #060609;
  border: 1px solid rgba(207, 214, 230, 0.14);
  border-radius: 10px;
  padding: 4px 8px;
}
.pt-step-btn {
  width: 28px;
  height: 28px;
  line-height: 28px;
  text-align: center;
  border-radius: 7px;
  background: rgba(207, 214, 230, 0.1);
  color: #F3F5FA;
  font-size: 16px;
  font-weight: 700;
}
.pt-step-val {
  min-width: 24px;
  text-align: center;
  font-size: 15px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.pt-scene-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.pt-scene-card {
  width: calc(50% - 4px);
  box-sizing: border-box;
  padding: 10px 11px;
  border-radius: 11px;
  background: #060609;
  border: 1px solid rgba(207, 214, 230, 0.12);
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.pt-scene-card.on {
  background: rgba(196, 37, 61, 0.15);
  border-color: #C4253D;
}
.pt-sc-t { font-size: 13px; font-weight: 700; color: #F3F5FA; }
.pt-sc-s { font-size: 11px; color: #848D9F; }
.pt-dept-box {
  background: #0A0A10;
  border: 1px solid rgba(207, 214, 230, 0.08);
  border-radius: 12px;
  padding: 11px 12px;
}
.pt-dept-chips { display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 6px; }
.pt-dept-chip {
  padding: 6px 11px;
  border-radius: 99px;
  background: #060609;
  border: 1px solid rgba(207, 214, 230, 0.14);
  color: #CFD6E6;
  font-size: 12px;
}
.pt-dept-chip.on {
  background: #C4253D;
  border-color: #C4253D;
  color: #FFFFFF;
}
.pt-dept-hint { font-size: 11px; color: #848D9F; line-height: 1.4; }
.pt-dialog {
  width: 86%;
  max-width: 360px;
  margin: auto;
  background: #121218;
  border: 1px solid rgba(207, 214, 230, 0.14);
  border-radius: 16px;
  padding: 18px 16px 16px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.pt-dlg-t { font-size: 16px; font-weight: 700; color: #F3F5FA; }
.pt-dlg-s { font-size: 13px; color: #8E97AA; line-height: 1.5; }
.pt-dlg-ft { display: flex; justify-content: flex-end; gap: 10px; margin-top: 6px; }
.pt-textarea {
  width: 100%;
  height: 86px;
  background: #060609;
  border: 1px solid rgba(207, 214, 230, 0.14);
  border-radius: 10px;
  padding: 10px;
  color: #F3F5FA;
  font-size: 13px;
  box-sizing: border-box;
}
.pt-prev-hd { display: flex; flex-direction: column; gap: 3px; min-width: 0; }
.pt-prev-meta { font-size: 11px; color: #848D9F; }
.pt-prev-bd { max-height: 62vh; padding: 14px 16px; box-sizing: border-box; }
.pt-mock-banner {
  margin-bottom: 10px;
  padding: 8px 10px;
  border-radius: 9px;
  background: rgba(126, 168, 248, 0.14);
  border: 1px solid rgba(126, 168, 248, 0.3);
  color: #A8C7FA;
  font-size: 11px;
  line-height: 1.45;
}
.pt-ticket-paper {
  background: #060609;
  border: 1px solid rgba(207, 214, 230, 0.14);
  border-radius: 12px;
  padding: 14px 12px;
  overflow-x: auto;
}
.pt-ticket-pre {
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  font-size: 12px;
  line-height: 1.55;
  color: #E5E8F0;
  white-space: pre;
}
</style>
