<script setup lang="ts">
import { onMounted, ref } from 'vue'
import dayjs from 'dayjs'
import { DownloadOutlined, ReloadOutlined } from '@ant-design/icons-vue'
import { message } from 'ant-design-vue'
import MoneyText from '@/components/MoneyText.vue'
import {
  exportInventoryApi,
  getCheckVarianceApi,
  getStockOverviewApi,
  pageStockDocsApi,
  type CheckVarianceResp,
  type StockDocRow,
  type StockOverviewResp
} from '@/api/shop'
import { errorText } from '@/api/http'

defineOptions({ name: 'ShopInventory' })

const loading = ref(false)
const exporting = ref(false)
const activeTab = ref('overview')
const keyword = ref('')
const onlyNegative = ref(false)
const onlyWarn = ref(false)
const docType = ref<string | undefined>(undefined)

const overview = ref<StockOverviewResp | null>(null)
const docs = ref<StockDocRow[]>([])
const variance = ref<CheckVarianceResp | null>(null)

const docTypes = [
  { value: 'CG', label: 'CG 采购入库' },
  { value: 'TL', label: 'TL 退领入库' },
  { value: 'BY', label: 'BY 报溢入库' },
  { value: 'HS', label: 'HS 回收入库' },
  { value: 'CJ', label: 'CJ 存酒入库' },
  { value: 'TH', label: 'TH 退货出库' },
  { value: 'BS', label: 'BS 报损出库' },
  { value: 'LY', label: 'LY 领用出库' },
  { value: 'XS', label: 'XS 销售出库' },
  { value: 'QJ', label: 'QJ 取酒出库' },
  { value: 'PD', label: 'PD 库存盘点' }
]

async function loadAll() {
  loading.value = true
  try {
    const fromDate = dayjs().startOf('month').format('YYYY-MM-DD')
    const toDate = dayjs().format('YYYY-MM-DD')
    const [ovRes, docRes, varRes] = await Promise.allSettled([
      getStockOverviewApi({
        keyword: keyword.value.trim() || undefined,
        onlyNegative: onlyNegative.value,
        onlyWarn: onlyWarn.value
      }),
      pageStockDocsApi({ docType: docType.value, pageNo: 1, pageSize: 100 }),
      getCheckVarianceApi({ fromDate, toDate, varianceType: 'all' })
    ])
    overview.value = ovRes.status === 'fulfilled' ? ovRes.value : null
    docs.value = docRes.status === 'fulfilled' ? docRes.value?.list || [] : []
    variance.value = varRes.status === 'fulfilled' ? varRes.value : null
  } finally {
    loading.value = false
  }
}

async function onExportInventory() {
  exporting.value = true
  try {
    await exportInventoryApi({
      fromDate: dayjs().startOf('month').format('YYYY-MM-DD'),
      toDate: dayjs().format('YYYY-MM-DD')
    })
    message.success('进销存三页对账表已导出')
  } catch (err) {
    message.error(errorText(err, '导出失败'))
  } finally {
    exporting.value = false
  }
}

function docStatusLabel(st: number) {
  if (st === 0) return '待审核'
  if (st === 1) return '已审核'
  return '已作废'
}

onMounted(loadAll)
</script>

<template>
  <div class="space-y-4">
    <div class="kb-card flex flex-wrap items-center justify-between gap-3 p-4">
      <div>
        <div class="text-[15px] font-semibold text-[var(--kb-text)]">酒水进销存、11 类单据与盘点差异</div>
        <div class="mt-0.5 text-[12px] text-[var(--kb-muted)]">
          仅统计开启管库存商品；成本均价按岗位权限自动脱敏控制
        </div>
      </div>
      <div class="flex flex-wrap items-center gap-2">
        <a-input
          v-model:value="keyword"
          size="small"
          style="width: 170px"
          allow-clear
          placeholder="搜索商品名"
          @press-enter="loadAll"
        />
        <a-checkbox v-model:checked="onlyNegative" @change="loadAll">仅看负库存</a-checkbox>
        <a-checkbox v-model:checked="onlyWarn" @change="loadAll">仅看预警</a-checkbox>
        <a-button size="small" :loading="exporting" @click="onExportInventory">
          <template #icon><DownloadOutlined /></template>
          导出进销存 .xlsx
        </a-button>
        <a-button size="small" :loading="loading" @click="loadAll">
          <template #icon><ReloadOutlined /></template>
          刷新
        </a-button>
      </div>
    </div>

    <div v-if="overview" class="grid grid-cols-2 gap-3 lg:grid-cols-4">
      <div class="kb-card p-3.5">
        <div class="text-[12px] text-[var(--kb-muted)]">管库存商品数</div>
        <div class="kb-num mt-1 text-[22px] font-semibold">{{ overview.totalSkuCount }}</div>
      </div>
      <div class="kb-card p-3.5">
        <div class="text-[12px] text-[var(--kb-muted)]">负库存 / 预警缺口</div>
        <div class="kb-num mt-1 text-[22px] font-semibold">
          <span :class="overview.negativeCount > 0 ? 'text-[var(--kb-crimson)]' : ''">{{ overview.negativeCount }}</span>
          <span class="mx-1 text-[var(--kb-muted)]">/</span>
          <span :class="overview.warningCount > 0 ? 'text-[var(--kb-crimson)]' : ''">{{ overview.warningCount }}</span>
        </div>
      </div>
      <div class="kb-card p-3.5">
        <div class="text-[12px] text-[var(--kb-muted)]">库存总估值</div>
        <div class="mt-1 text-[22px] font-semibold">
          <MoneyText v-if="overview.canSeeCost" :fen="overview.totalValueFen" />
          <span v-else class="text-[14px] text-[var(--kb-muted)]">无成本查看权限</span>
        </div>
      </div>
      <div class="kb-card p-3.5">
        <div class="text-[12px] text-[var(--kb-muted)]">待审单据 / 盘点成本净差</div>
        <div class="kb-num mt-1 text-[20px] font-semibold">
          {{ overview.pendingDocCount }} 单 ·
          <MoneyText v-if="overview.canSeeCost && variance" :fen="variance.netCostDiffFen" />
        </div>
      </div>
    </div>

    <div class="kb-card p-4">
      <a-tabs v-model:activeKey="activeTab" size="small">
        <a-tab-pane key="overview" :tab="`当前库存台账 (${overview?.items?.length || 0})`">
          <vxe-table
            :data="overview?.items || []"
            border="inner"
            size="small"
            height="460"
            :scroll-y="{ enabled: true, gt: 40 }"
            :loading="loading"
          >
            <vxe-column field="categoryName" title="分类" width="110" />
            <vxe-column field="productName" title="商品名" min-width="170" />
            <vxe-column field="unitName" title="基准单位" width="90" />
            <vxe-column title="当前库存" width="110" align="right">
              <template #default="{ row }">
                <span class="kb-num font-semibold" :class="row.negative || row.warning ? 'text-[var(--kb-crimson)]' : ''">
                  {{ row.qty }}
                </span>
              </template>
            </vxe-column>
            <vxe-column field="stockWarnQty" title="预警阈值" width="95" align="right" />
            <vxe-column v-if="overview?.canSeeCost" title="加权均价" width="115" align="right">
              <template #default="{ row }">
                <MoneyText v-if="row.avgCostFen != null" :fen="row.avgCostFen" />
                <span v-else class="text-[var(--kb-muted)]">—</span>
              </template>
            </vxe-column>
            <vxe-column field="supplierName" title="默认供应商" min-width="130" />
          </vxe-table>
        </a-tab-pane>

        <a-tab-pane key="docs" :tab="`11 类进销存单据 (${docs.length})`">
          <div class="mb-2.5 flex items-center gap-2">
            <a-select
              v-model:value="docType"
              allow-clear
              size="small"
              style="width: 170px"
              placeholder="全部 11 类单据"
              @change="loadAll"
            >
              <a-select-option v-for="d in docTypes" :key="d.value" :value="d.value">{{ d.label }}</a-select-option>
            </a-select>
          </div>
          <vxe-table
            :data="docs"
            border="inner"
            size="small"
            height="430"
            :scroll-y="{ enabled: true, gt: 40 }"
            :loading="loading"
          >
            <vxe-column field="docNo" title="单据号" width="160" />
            <vxe-column title="单据类型" width="130">
              <template #default="{ row }">
                <span class="kb-badge">{{ row.docType }} · {{ row.docTypeLabel }}</span>
              </template>
            </vxe-column>
            <vxe-column field="bizDate" title="营业日" width="110" />
            <vxe-column title="状态" width="90">
              <template #default="{ row }">
                <span class="kb-badge" :class="row.status === 0 ? 'kb-badge-crimson' : ''">{{ docStatusLabel(row.status) }}</span>
              </template>
            </vxe-column>
            <vxe-column v-if="overview?.canSeeCost" title="金额" width="120" align="right">
              <template #default="{ row }"><MoneyText :fen="row.totalAmountFen ?? 0" /></template>
            </vxe-column>
            <vxe-column field="supplierName" title="供应商" width="130" />
            <vxe-column field="createdByName" title="制单人" width="100" />
            <vxe-column field="auditedByName" title="审核人" width="100" />
            <vxe-column field="remark" title="备注" min-width="150" />
          </vxe-table>
        </a-tab-pane>

        <a-tab-pane key="variance" :tab="`本月盘点盈亏差异 (${variance?.rows?.length || 0})`">
          <vxe-table
            :data="variance?.rows || []"
            border="inner"
            size="small"
            height="460"
            :scroll-y="{ enabled: true, gt: 40 }"
            :loading="loading"
          >
            <vxe-column field="docNo" title="盘点单号" width="150" />
            <vxe-column field="bizDate" title="营业日" width="110" />
            <vxe-column field="productName" title="商品名称" min-width="160" />
            <vxe-column field="bookQty" title="账面" width="90" align="right" />
            <vxe-column field="actualQty" title="实盘" width="90" align="right" />
            <vxe-column title="差异量" width="100" align="right">
              <template #default="{ row }">
                <span class="kb-num font-semibold" :class="row.diffQty < 0 ? 'text-[var(--kb-crimson)]' : ''">
                  {{ row.diffQty > 0 ? `+${row.diffQty}` : row.diffQty }}
                </span>
              </template>
            </vxe-column>
            <vxe-column v-if="overview?.canSeeCost" title="成本差异" width="120" align="right">
              <template #default="{ row }">
                <MoneyText v-if="row.costDiffFen != null" :fen="row.costDiffFen" :danger="row.costDiffFen < 0" />
              </template>
            </vxe-column>
          </vxe-table>
        </a-tab-pane>
      </a-tabs>
    </div>
  </div>
</template>
