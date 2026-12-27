<script setup lang="ts">
import { computed, ref } from 'vue'
import {
  CheckCircleOutlined,
  CloudUploadOutlined,
  DeleteOutlined,
  DownloadOutlined,
  SafetyOutlined,
  WarningOutlined
} from '@ant-design/icons-vue'
import { message } from 'ant-design-vue'
import { createRequestId, errorText } from '@/api/http'
import {
  commitExcelImportApi,
  downloadExcelBizExportApi,
  downloadExcelTemplateApi,
  previewExcelImportApi,
  type ExcelBizType,
  type ExcelCommitResp,
  type ExcelPreviewResp,
  type ExcelPreviewRow
} from '@/api/shop'
import { useAuthStore } from '@/stores/auth'

defineOptions({ name: 'ShopMigration' })

const auth = useAuthStore()
const activeBiz = ref<ExcelBizType>('menu')
const step = ref<0 | 1 | 2>(0)
const uploading = ref(false)
const committing = ref(false)
const downloading = ref(false)

const previewResp = ref<ExcelPreviewResp | null>(null)
const editableRows = ref<ExcelPreviewRow[]>([])
const filterStatus = ref<'ALL' | 'ISSUE' | 'SKIP' | 'VALID'>('ALL')
const allowWarnings = ref(false)
const batchRequestId = ref('')
const commitResult = ref<ExcelCommitResp | null>(null)
const fileInputRef = ref<HTMLInputElement | null>(null)

const bizMeta: Record<ExcelBizType, { title: string; subtitle: string; ironLaw: string; ownerOnly?: boolean }> = {
  menu: {
    title: '① 酒单 SKU 迁店导表',
    subtitle: '支持自动建分类、多规格（如 1打=12支 unitRatio）、售价/进价/会员价、存酒类型与天数；同名商品默认跳过不覆盖。',
    ironLaw: '金额以 BigDecimal 精确转整数「分」，自动拦截负值与超两位小数，所有文本防公式注入转义。'
  },
  member: {
    title: '② 老店会员储值卡批量迁移',
    subtitle: '支持手机号、姓名、V0–V9 等级、实充本金与赠送金双桶独立入账；店内已有同手机号会员默认跳过防覆盖。',
    ironLaw: '【资金铁律】期初余额仅记 MIGRATION_INIT 独立流水，绝不计入当日交班、看板营业实收、员工提成或每月 ¥60,000 通道免订阅费口径！',
    ownerOnly: true
  },
  wine: {
    title: '③ 老店在存酒台账批量迁移',
    subtitle: '支持 0.5 支余瓶精度（如 2.5 支自动拆为 2 整瓶 + 1 半瓶）与到期日，自动分配酒卡号与 6 位取酒码。',
    ironLaw: '迁入在存酒默认 autoStockIn=false，不误触发日结库存重复入库。'
  }
}

const currentMeta = computed(() => bizMeta[activeBiz.value])
const writeDisabled = computed(() => {
  if (auth.isReadOnly || auth.me?.frozen) return true
  if (currentMeta.value.ownerOnly && !auth.me?.owner) return true
  return false
})

const counts = computed(() => {
  let err = 0, warn = 0, skip = 0, valid = 0
  for (const r of editableRows.value) {
    if (r.status === 'ERROR') err++
    else if (r.status === 'WARN') warn++
    else if (r.status === 'SKIP') skip++
    else valid++
  }
  return { total: editableRows.value.length, err, warn, skip, valid }
})

const filteredRows = computed(() => {
  if (filterStatus.value === 'ISSUE') {
    return editableRows.value.filter((r) => r.status === 'ERROR' || r.status === 'WARN')
  }
  if (filterStatus.value === 'SKIP') {
    return editableRows.value.filter((r) => r.status === 'SKIP')
  }
  if (filterStatus.value === 'VALID') {
    return editableRows.value.filter((r) => r.status === 'VALID')
  }
  return editableRows.value
})

function switchBiz(biz: ExcelBizType) {
  activeBiz.value = biz
  resetWizard()
}

function resetWizard() {
  step.value = 0
  previewResp.value = null
  editableRows.value = []
  filterStatus.value = 'ALL'
  allowWarnings.value = false
  batchRequestId.value = ''
  commitResult.value = null
  if (fileInputRef.value) fileInputRef.value.value = ''
}

async function onDownloadTemplate() {
  downloading.value = true
  try {
    await downloadExcelTemplateApi(activeBiz.value)
    message.success('标准 .xlsx 模板已下载')
  } catch (err) {
    message.error(errorText(err, '下载模板失败'))
  } finally {
    downloading.value = false
  }
}

async function onExportCurrent() {
  downloading.value = true
  try {
    await downloadExcelBizExportApi(activeBiz.value)
    message.success('当前门店台账 .xlsx 已导出')
  } catch (err) {
    message.error(errorText(err, '导出失败'))
  } finally {
    downloading.value = false
  }
}

function triggerFilePick() {
  if (writeDisabled.value) return
  fileInputRef.value?.click()
}

async function onFileSelected(ev: Event) {
  const input = ev.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  uploading.value = true
  try {
    const res = await previewExcelImportApi(activeBiz.value, file)
    previewResp.value = res
    editableRows.value = (res.rows || []).map((r) => ({ ...r, data: { ...r.data } }))
    batchRequestId.value = createRequestId(`xl_${activeBiz.value}`)
    allowWarnings.value = res.warnCount === 0
    step.value = 1
    if (res.errorCount > 0) {
      message.warning(`已解析 ${res.totalRows} 行，其中 ${res.errorCount} 条错误行已置顶标红`)
    } else if (res.warnCount > 0) {
      message.warning(`已解析 ${res.totalRows} 行，含 ${res.warnCount} 条高价/高额预警行置顶待确认`)
    } else {
      message.success(`已解析 ${res.totalRows} 行，全部校验通过`)
    }
  } catch (err) {
    message.error(errorText(err, '解析 .xlsx 失败'))
  } finally {
    uploading.value = false
    input.value = ''
  }
}

function removeRow(rowNo: number) {
  editableRows.value = editableRows.value.filter((r) => r.rowNo !== rowNo)
}

function removeAllErrorRows() {
  const before = editableRows.value.length
  editableRows.value = editableRows.value.filter((r) => r.status !== 'ERROR')
  message.info(`已移除 ${before - editableRows.value.length} 条错误行`)
}

async function onCommitImport() {
  if (writeDisabled.value) return
  if (counts.value.err > 0) {
    message.error(`仍有 ${counts.value.err} 条错误行未移除，无法提交入库`)
    return
  }
  if (counts.value.warn > 0 && !allowWarnings.value) {
    message.warning('请先勾选确认异常高价/高额/超期预警行无误')
    return
  }
  if (editableRows.value.length === 0) {
    message.warning('没有可提交的数据行')
    return
  }
  committing.value = true
  try {
    const res = await commitExcelImportApi(activeBiz.value, {
      requestId: batchRequestId.value || createRequestId(`xl_${activeBiz.value}`),
      allowWarnings: allowWarnings.value,
      rows: editableRows.value.map((r) => r.data)
    })
    commitResult.value = res
    step.value = 2
    message.success(`导入完成：成功 ${res.importedCount} 条，跳过 ${res.skippedCount} 条`)
  } catch (err) {
    message.error(errorText(err, '导入落库失败'))
  } finally {
    committing.value = false
  }
}

function statusBadgeClass(st: string) {
  if (st === 'ERROR' || st === 'WARN') return 'kb-status is-crimson'
  if (st === 'SKIP') return 'kb-status is-muted'
  return 'kb-status'
}

function statusLabel(st: string) {
  if (st === 'ERROR') return '错误拦停'
  if (st === 'WARN') return '异常预警'
  if (st === 'SKIP') return '同名跳过'
  return '校验通过'
}
</script>

<template>
  <div class="kb-page">
    <!-- 无框大字阶页头 -->
    <div class="kb-page-head">
      <div>
        <h1 class="kb-page-title hidden md:block">迁店导表中心</h1>
        <p class="kb-page-sub !mt-0 md:!mt-1.5">三步安全导表：上传 Excel 预览校验 → 异常行置顶核对 → 确认导入并留存审计。</p>
      </div>
      <div class="kb-seg-group overflow-x-auto">
        <button type="button" class="kb-seg-btn" :class="{ 'is-active': activeBiz === 'menu' }" @click="switchBiz('menu')">
          酒单 SKU
        </button>
        <button type="button" class="kb-seg-btn" :class="{ 'is-active': activeBiz === 'member' }" @click="switchBiz('member')">
          会员储值迁移
        </button>
        <button type="button" class="kb-seg-btn" :class="{ 'is-active': activeBiz === 'wine' }" @click="switchBiz('wine')">
          在存酒迁移
        </button>
      </div>
    </div>

    <!-- 当前业务说明（极简上下细线，去框化） -->
    <section class="border-y border-[var(--kb-border)] py-4">
      <div class="text-[15.5px] font-semibold text-[var(--kb-text)]">{{ currentMeta.title }}</div>
      <div class="mt-1 text-[14px] text-[var(--kb-text-2)]">{{ currentMeta.subtitle }}</div>
      <div class="mt-1.5 flex items-center gap-2 text-[13.5px] text-[var(--kb-crimson-text)]">
        <SafetyOutlined />
        <span>{{ currentMeta.ironLaw }}</span>
      </div>

      <div
        v-if="writeDisabled"
        class="mt-3.5 rounded-md border border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] px-3.5 py-2.5 text-[14px] text-[var(--kb-crimson-text)]"
      >
        <span v-if="auth.isReadOnly">当前处于平台只读巡检模式，仅支持下载模板与导出台账，不可导入写入。</span>
        <span v-else-if="auth.me?.frozen">当前门店已冻结业务写入，仅支持导出台账。</span>
        <span v-else>会员储值余额迁入涉及期初资金赋值，仅限门店店主账号操作。</span>
      </div>
    </section>

    <!-- 三步引导条 -->
    <div>
      <a-steps :current="step">
        <a-step title="下载模板与上传" description="单次最高 2,000 行 / 5MB" />
        <a-step title="异常行置顶核对" description="错误与高价高额行排最前" />
        <a-step title="确认安全导入" description="同名跳过，全程留痕" />
      </a-steps>
    </div>

    <!-- Step 0: 上传区 -->
    <div v-if="step === 0" class="space-y-5">
      <div class="flex flex-wrap items-center justify-between gap-3">
        <div class="kb-section-title">准备模板或备份现有台账</div>
        <div class="flex flex-wrap gap-2.5">
          <a-button :loading="downloading" @click="onDownloadTemplate">
            <template #icon><DownloadOutlined /></template>
            下载标准 .xlsx 模板
          </a-button>
          <a-button :loading="downloading" @click="onExportCurrent">
            <template #icon><DownloadOutlined /></template>
            导出本店当前台账
          </a-button>
        </div>
      </div>

      <input
        ref="fileInputRef"
        type="file"
        accept=".xlsx"
        class="hidden"
        @change="onFileSelected"
      />

      <div
        class="flex flex-col items-center justify-center rounded-lg border border-dashed border-[var(--kb-border-strong)] bg-[var(--kb-surface)] px-6 py-14 text-center transition"
        :class="writeDisabled ? 'opacity-50' : 'cursor-pointer hover:border-[var(--kb-crimson-border)]'"
        @click="triggerFilePick"
      >
        <CloudUploadOutlined class="text-[40px] text-[var(--kb-crimson-text)]" />
        <div class="mt-3.5 text-[16px] font-medium text-[var(--kb-text)]">
          {{ uploading ? '正在解析并校验表格…' : '点击选择 .xlsx 文件开始预检' }}
        </div>
        <div class="mt-1.5 text-[14px] text-[var(--kb-muted)]">
          仅支持标准 .xlsx（单次上限 2,000 行 / 5 MB），预览核对阶段不会写入数据库
        </div>
        <a-button type="primary" class="mt-5 !h-[42px] !px-6" :loading="uploading" :disabled="writeDisabled">
          选择 .xlsx 文件
        </a-button>
      </div>
    </div>

    <!-- Step 1: 异常行置顶核对表格 -->
    <div v-if="step === 1" class="space-y-5">
      <div class="kb-toolbar">
        <div class="flex flex-wrap items-center gap-4 text-[14px]">
          <span class="kb-num text-[var(--kb-text-2)]">总计 <strong>{{ counts.total }}</strong> 行</span>
          <span class="kb-num" :class="counts.err > 0 ? 'font-semibold text-[var(--kb-crimson-text)]' : 'text-[var(--kb-muted)]'">
            错误 {{ counts.err }}
          </span>
          <span class="kb-num" :class="counts.warn > 0 ? 'font-semibold text-[var(--kb-crimson-text)]' : 'text-[var(--kb-muted)]'">
            预警 {{ counts.warn }}
          </span>
          <span class="kb-num text-[var(--kb-muted)]">跳过 {{ counts.skip }}</span>
          <span class="kb-num text-[var(--kb-text)]">通过 {{ counts.valid }}</span>
        </div>

        <div class="flex flex-wrap items-center gap-2.5">
          <div class="kb-seg-group">
            <button type="button" class="kb-seg-btn" :class="{ 'is-active': filterStatus === 'ALL' }" @click="filterStatus = 'ALL'">全部</button>
            <button type="button" class="kb-seg-btn" :class="{ 'is-active': filterStatus === 'ISSUE' }" @click="filterStatus = 'ISSUE'">错误/预警</button>
            <button type="button" class="kb-seg-btn" :class="{ 'is-active': filterStatus === 'SKIP' }" @click="filterStatus = 'SKIP'">跳过</button>
            <button type="button" class="kb-seg-btn" :class="{ 'is-active': filterStatus === 'VALID' }" @click="filterStatus = 'VALID'">待入库</button>
          </div>
          <a-button v-if="counts.err > 0" danger @click="removeAllErrorRows">
            移除 {{ counts.err }} 条错误行
          </a-button>
          <a-button @click="resetWizard">重新上传</a-button>
        </div>
      </div>

      <div class="kb-ledger">
        <vxe-table
          :data="filteredRows"
          border="none"
          height="460"
          :scroll-y="{ enabled: true, gt: 40 }"
          :row-class-name="({ row }: any) => (row.status === 'ERROR' ? 'kb-row-error' : row.status === 'WARN' ? 'kb-row-warn' : '')"
        >
          <vxe-column field="rowNo" title="原行号" width="84" />
          <vxe-column title="校验状态" width="115">
            <template #default="{ row }">
              <span :class="statusBadgeClass(row.status)">{{ statusLabel(row.status) }}</span>
            </template>
          </vxe-column>
          <vxe-column title="核对提示（异常行已置顶）" min-width="240">
            <template #default="{ row }">
              <div v-if="row.messages?.length" :class="row.status === 'SKIP' ? 'text-[var(--kb-muted)]' : 'text-[var(--kb-crimson-text)]'">
                {{ row.messages.join('；') }}
              </div>
              <span v-else class="text-[var(--kb-muted)]">正常待入库</span>
            </template>
          </vxe-column>

          <template v-if="activeBiz === 'menu'">
            <vxe-column title="分类" width="120"><template #default="{ row }">{{ row.data.categoryName }}</template></vxe-column>
            <vxe-column title="商品名" min-width="150"><template #default="{ row }">{{ row.data.productName }}</template></vxe-column>
            <vxe-column title="规格 / 换算" width="125">
              <template #default="{ row }">{{ row.data.skuName }} × {{ row.data.unitRatio }}</template>
            </vxe-column>
            <vxe-column title="售价(元)" width="115" align="right">
              <template #default="{ row }"><span class="kb-num">{{ row.data.priceYuan }}</span></template>
            </vxe-column>
            <vxe-column title="进价(元)" width="105" align="right">
              <template #default="{ row }"><span class="kb-num">{{ row.data.costPriceYuan || '—' }}</span></template>
            </vxe-column>
            <vxe-column title="存酒天数" width="95" align="right">
              <template #default="{ row }"><span class="kb-num">{{ row.data.storageDays ?? '—' }}</span></template>
            </vxe-column>
          </template>

          <template v-else-if="activeBiz === 'member'">
            <vxe-column title="手机号" width="135"><template #default="{ row }"><span class="kb-num">{{ row.data.phone }}</span></template></vxe-column>
            <vxe-column title="会员姓名" width="115"><template #default="{ row }">{{ row.data.name }}</template></vxe-column>
            <vxe-column title="等级" width="84"><template #default="{ row }"><span class="kb-code-tag">{{ row.data.levelCode }}</span></template></vxe-column>
            <vxe-column title="实充本金(元)" width="135" align="right">
              <template #default="{ row }"><span class="kb-num font-medium">{{ row.data.principalYuan }}</span></template>
            </vxe-column>
            <vxe-column title="赠送金(元)" width="125" align="right">
              <template #default="{ row }"><span class="kb-num">{{ row.data.giftYuan }}</span></template>
            </vxe-column>
            <vxe-column title="卡号/备注" min-width="150">
              <template #default="{ row }">{{ [row.data.cardNo, row.data.remark].filter(Boolean).join(' · ') || '—' }}</template>
            </vxe-column>
          </template>

          <template v-else>
            <vxe-column title="客人姓名" width="115"><template #default="{ row }">{{ row.data.customerName }}</template></vxe-column>
            <vxe-column title="手机号" width="135"><template #default="{ row }"><span class="kb-num">{{ row.data.customerPhone }}</span></template></vxe-column>
            <vxe-column title="酒水名称" min-width="150"><template #default="{ row }">{{ row.data.productName }}</template></vxe-column>
            <vxe-column title="在存数量(支)" width="120" align="right">
              <template #default="{ row }"><span class="kb-num font-medium">{{ row.data.qtyStr }}</span></template>
            </vxe-column>
            <vxe-column title="酒柜格号" width="100"><template #default="{ row }">{{ row.data.locker || '—' }}</template></vxe-column>
            <vxe-column title="到期日" width="125"><template #default="{ row }"><span class="kb-num">{{ row.data.expireAt }}</span></template></vxe-column>
          </template>

          <vxe-column title="移除" width="80" align="center">
            <template #default="{ row }">
              <button type="button" class="kb-link-btn is-danger" title="从本次导入列表移除此行" @click="removeRow(row.rowNo)">
                <DeleteOutlined />
              </button>
            </template>
          </vxe-column>
        </vxe-table>
      </div>

      <div class="flex flex-wrap items-center justify-between gap-3 pt-1">
        <div class="flex flex-wrap items-center gap-3 text-[14px]">
          <a-checkbox v-if="counts.warn > 0" v-model:checked="allowWarnings">
            <span class="text-[var(--kb-crimson-text)]">
              <WarningOutlined class="mr-1" />
              我已核对 {{ counts.warn }} 条预警行无误，确认入库
            </span>
          </a-checkbox>
          <span class="kb-num text-[13px] text-[var(--kb-muted)]">批次号：{{ batchRequestId }}</span>
        </div>
        <a-button
          type="primary"
          class="!h-[42px] !px-6"
          :loading="committing"
          :disabled="writeDisabled || counts.err > 0 || (counts.warn > 0 && !allowWarnings)"
          @click="onCommitImport"
        >
          确认导入（{{ counts.valid + counts.warn }} 条入库 / {{ counts.skip }} 条跳过）
        </a-button>
      </div>
    </div>

    <!-- Step 2: 导入完成 -->
    <div v-if="step === 2 && commitResult" class="border-y border-[var(--kb-border)] py-12 text-center">
      <CheckCircleOutlined class="text-[44px] text-[var(--kb-emerald)]" />
      <div class="mt-4 text-[20px] font-semibold text-[var(--kb-text)]">迁店数据已安全导入</div>
      <div class="kb-num mt-3 flex flex-wrap justify-center gap-6 text-[15px] text-[var(--kb-text-2)]">
        <span>成功入库 <strong>{{ commitResult.importedCount }}</strong> 条</span>
        <span>同名/同号跳过 <strong>{{ commitResult.skippedCount }}</strong> 条</span>
        <span>审计日志 #{{ commitResult.logId }}</span>
        <span v-if="commitResult.idempotentReplay" class="text-[var(--kb-crimson-text)]">幂等重放保护命中</span>
      </div>
      <div class="kb-num mt-2 text-[13px] text-[var(--kb-muted)]">
        批次号：{{ commitResult.requestId }}
      </div>
      <div class="mt-6 flex justify-center gap-3">
        <a-button type="primary" class="!h-[42px]" @click="resetWizard">继续导入下一批</a-button>
        <a-button class="!h-[42px]" @click="onExportCurrent">导出核对台账 (.xlsx)</a-button>
      </div>
    </div>
  </div>
</template>
