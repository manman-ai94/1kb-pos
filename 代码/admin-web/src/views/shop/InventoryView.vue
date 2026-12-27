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
  <div class="kb-page">
    <div class="kb-page-head">
      <div>
        <h1 class="kb-page-title hidden md:block">进销存与盘点</h1>
        <p class="kb-page-sub !mt-0 md:!mt-1.5">统计开启管库存的商品台账、11 类单据与盘点盈亏差异，成本均价按岗位权限脱敏。</p>
      </div>
      <div class="flex flex-wrap items-center gap-2.5">
        <a-button :loading="exporting" @click="onExportInventory">
          <template #icon><DownloadOutlined /></template>
          导出进销存 .xlsx
        </a-button>
        <a-button :loading="loading" @click="loadAll">
          <template #icon><ReloadOutlined /></template>
          刷新
        </a-button>
      </div>
    </div>

    <section v-if="overview" class="kb-metrics-ruler grid-cols-2 lg:grid-cols-4">
      <div class="kb-metric-item">
        <div class="kb-metric-label">管库存商品</div>
        <div class="kb-metric-val">{{ overview.totalSkuCount }}</div>
        <div class="kb-metric-sub">已纳入库存台账 SKU</div>
      </div>
      <div class="kb-metric-item">
        <div class="kb-metric-label">负库存 / 预警缺口</div>
        <div class="kb-metric-val">
          <span :class="overview.negativeCount > 0 ? 'text-[var(--kb-crimson-text)]' : ''">{{ overview.negativeCount }}</span>
          <span class="mx-1.5 text-[20px] text-[var(--kb-subtle)]">/</span>
          <span :class="overview.warningCount > 0 ? 'text-[var(--kb-crimson-text)]' : ''">{{ overview.warningCount }}</span>
        </div>
        <div class="kb-metric-sub">建议优先补货与复盘</div>
      </div>
      <div class="kb-metric-item">
        <div class="kb-metric-label">库存总估值</div>
        <div class="kb-metric-val">
          <MoneyText v-if="overview.canSeeCost" :fen="overview.totalValueFen" display />
          <span v-else class="text-[18px] text-[var(--kb-muted)]">无成本权限</span>
        </div>
        <div class="kb-metric-sub">按移动加权均价核算</div>
      </div>
      <div class="kb-metric-item">
        <div class="kb-metric-label">待审单据 / 盘点成本净差</div>
        <div class="kb-metric-val !text-[24px]">
          <span>{{ overview.pendingDocCount }} 单</span>
          <span v-if="overview.canSeeCost && variance" class="ml-2 text-[20px]">
            <MoneyText :fen="variance.netCostDiffFen" display />
          </span>
        </div>
        <div class="kb-metric-sub">本月盘点成本差异</div>
      </div>
    </section>

    <div class="kb-toolbar">
      <div class="flex flex-wrap items-center gap-3">
        <a-checkbox v-model:checked="onlyNegative" @change="loadAll">仅看负库存</a-checkbox>
        <a-checkbox v-model:checked="onlyWarn" @change="loadAll">仅看预警缺口</a-checkbox>
      </div>
      <a-input
        v-model:value="keyword"
        class="w-full sm:w-[240px]"
        allow-clear
        placeholder="搜索商品名"
        @press-enter="loadAll"
      />
    </div>

    <a-tabs v-model:activeKey="activeTab">
      <a-tab-pane key="overview" :tab="`当前库存台账 (${overview?.items?.length || 0})`">
        <div class="kb-ledger">
          <vxe-table
            :data="overview?.items || []"
            border="none"
            height="480"
            :scroll-y="{ enabled: true, gt: 40 }"
            :loading="loading"
          >
            <vxe-column title="商品与分类" min-width="200">
              <template #default="{ row }">
                <div class="text-[15px] font-medium text-[var(--kb-text)]">{{ row.productName }}</div>
                <div class="mt-0.5 text-[13px] text-[var(--kb-muted)]">{{ row.categoryName || '未分类' }} · 单位 {{ row.unitName }}</div>
              </template>
            </vxe-column>
            <vxe-column title="当前库存" width="130" align="right">
              <template #default="{ row }">
                <span class="kb-num text-[15px] font-medium" :class="row.negative || row.warning ? 'text-[var(--kb-crimson-text)]' : ''">
                  {{ row.qty }}
                </span>
              </template>
            </vxe-column>
            <vxe-column title="预警阈值" width="110" align="right">
              <template #default="{ row }"><span class="kb-num text-[var(--kb-muted)]">{{ row.stockWarnQty }}</span></template>
            </vxe-column>
            <vxe-column v-if="overview?.canSeeCost" title="加权均价" width="130" align="right">
              <template #default="{ row }">
                <MoneyText v-if="row.avgCostFen != null" :fen="row.avgCostFen" />
                <span v-else class="text-[var(--kb-muted)]">—</span>
              </template>
            </vxe-column>
            <vxe-column field="supplierName" title="默认供应商" min-width="150" />
          </vxe-table>
        </div>
      </a-tab-pane>

      <a-tab-pane key="docs" :tab="`11 类进销存单据 (${docs.length})`">
        <div class="mb-4 flex items-center gap-2.5">
          <a-select
            v-model:value="docType"
            allow-clear
            class="w-full sm:w-[210px]"
            placeholder="全部 11 类单据"
            @change="loadAll"
          >
            <a-select-option v-for="d in docTypes" :key="d.value" :value="d.value">{{ d.label }}</a-select-option>
          </a-select>
        </div>
        <div class="kb-ledger">
          <vxe-table
            :data="docs"
            border="none"
            height="450"
            :scroll-y="{ enabled: true, gt: 40 }"
            :loading="loading"
          >
            <vxe-column title="单据号与营业日" width="185">
              <template #default="{ row }">
                <div class="kb-num font-medium">{{ row.docNo }}</div>
                <div class="kb-num mt-0.5 text-[13px] text-[var(--kb-muted)]">{{ row.bizDate }}</div>
              </template>
            </vxe-column>
            <vxe-column title="单据类型" width="150">
              <template #default="{ row }">
                <span>{{ row.docTypeLabel }}</span>
                <span class="kb-num ml-1.5 text-[13px] text-[var(--kb-muted)]">{{ row.docType }}</span>
              </template>
            </vxe-column>
            <vxe-column title="状态" width="105">
              <template #default="{ row }">
                <span class="kb-status" :class="row.status === 0 ? 'is-crimson' : 'is-muted'">{{ docStatusLabel(row.status) }}</span>
              </template>
            </vxe-column>
            <vxe-column v-if="overview?.canSeeCost" title="金额" width="135" align="right">
              <template #default="{ row }"><MoneyText :fen="row.totalAmountFen ?? 0" /></template>
            </vxe-column>
            <vxe-column title="供应商 / 经手人" min-width="170">
              <template #default="{ row }">
                <div>{{ row.supplierName || '—' }}</div>
                <div class="mt-0.5 text-[13px] text-[var(--kb-muted)]">制单 {{ row.createdByName || '—' }} / 审 {{ row.auditedByName || '—' }}</div>
              </template>
            </vxe-column>
            <vxe-column field="remark" title="备注" min-width="150" />
          </vxe-table>
        </div>
      </a-tab-pane>

      <a-tab-pane key="variance" :tab="`本月盘点盈亏差异 (${variance?.rows?.length || 0})`">
        <div class="kb-ledger">
          <vxe-table
            :data="variance?.rows || []"
            border="none"
            height="480"
            :scroll-y="{ enabled: true, gt: 40 }"
            :loading="loading"
          >
            <vxe-column title="盘点单与营业日" width="175">
              <template #default="{ row }">
                <div class="kb-num font-medium">{{ row.docNo }}</div>
                <div class="kb-num mt-0.5 text-[13px] text-[var(--kb-muted)]">{{ row.bizDate }}</div>
              </template>
            </vxe-column>
            <vxe-column field="productName" title="商品名称" min-width="175" />
            <vxe-column title="账面 / 实盘" width="130" align="right">
              <template #default="{ row }"><span class="kb-num">{{ row.bookQty }} / {{ row.actualQty }}</span></template>
            </vxe-column>
            <vxe-column title="差异量" width="110" align="right">
              <template #default="{ row }">
                <span class="kb-num font-medium" :class="row.diffQty < 0 ? 'text-[var(--kb-crimson-text)]' : ''">
                  {{ row.diffQty > 0 ? `+${row.diffQty}` : row.diffQty }}
                </span>
              </template>
            </vxe-column>
            <vxe-column v-if="overview?.canSeeCost" title="成本差异" width="135" align="right">
              <template #default="{ row }">
                <MoneyText v-if="row.costDiffFen != null" :fen="row.costDiffFen" :danger="row.costDiffFen < 0" />
              </template>
            </vxe-column>
          </vxe-table>
        </div>
      </a-tab-pane>
    </a-tabs>
  </div>
</template>
