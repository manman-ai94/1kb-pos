<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { DownloadOutlined, ReloadOutlined } from '@ant-design/icons-vue'
import { message } from 'ant-design-vue'
import MoneyText from '@/components/MoneyText.vue'
import {
  downloadExcelBizExportApi,
  listCategoriesApi,
  listGrouponsApi,
  pageProductsApi,
  type CategoryRow,
  type GrouponRow,
  type ProductRow
} from '@/api/shop'
import { errorText } from '@/api/http'

defineOptions({ name: 'ShopCatalog' })

const loading = ref(false)
const exporting = ref(false)
const activeTab = ref('products')
const keyword = ref('')
const selectedCatId = ref<number | undefined>(undefined)

const categories = ref<CategoryRow[]>([])
const products = ref<ProductRow[]>([])
const groupons = ref<GrouponRow[]>([])

const catMap = computed(() => {
  const m = new Map<number, string>()
  for (const c of categories.value) m.set(c.id, c.name)
  return m
})

const filteredProducts = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return products.value.filter((p) => {
    if (selectedCatId.value && p.categoryId !== selectedCatId.value) return false
    if (kw && !p.name.toLowerCase().includes(kw)) return false
    return true
  })
})

async function loadAll() {
  loading.value = true
  try {
    const [cRes, gRes] = await Promise.allSettled([listCategoriesApi(), listGrouponsApi()])
    categories.value = cRes.status === 'fulfilled' ? cRes.value || [] : []
    groupons.value = gRes.status === 'fulfilled' ? gRes.value || [] : []

    // 按后端每页上限 200 拉全量商品供 VxeTable 虚拟滚动检索
    const all: ProductRow[] = []
    let pageNo = 1
    while (pageNo <= 20) {
      const page = await pageProductsApi({ pageNo, pageSize: 200 })
      const list = page?.list || []
      all.push(...list)
      if (all.length >= (page?.total || 0) || list.length < 200) break
      pageNo++
    }
    products.value = all
  } catch (err) {
    message.error(errorText(err, '加载商品档案失败'))
  } finally {
    loading.value = false
  }
}

async function onExportMenu() {
  exporting.value = true
  try {
    await downloadExcelBizExportApi('menu')
    message.success('酒单 SKU 台账已导出')
  } catch (err) {
    message.error(errorText(err, '导出失败'))
  } finally {
    exporting.value = false
  }
}

function statusText(st: number) {
  if (st === 0) return '在售'
  if (st === 1) return '沽清'
  return '下架'
}

function storageText(policy?: number, days?: number | null) {
  if (!policy) return '不可存'
  const base = policy === 1 ? '仅整支' : '全部可存'
  return days ? `${base} · ${days}天` : base
}

onMounted(loadAll)
</script>

<template>
  <div class="space-y-4">
    <div class="kb-card flex flex-wrap items-center justify-between gap-3 p-4">
      <div>
        <div class="text-[15px] font-semibold text-[var(--kb-text)]">商品与团购套餐档案</div>
        <div class="mt-0.5 text-[12px] text-[var(--kb-muted)]">
          分类 {{ categories.length }} 个 · 商品 {{ products.length }} 款 · 团购套餐 {{ groupons.length }} 项（批量上新请使用「Excel 迁店导表」）
        </div>
      </div>
      <div class="flex flex-wrap items-center gap-2">
        <a-select
          v-model:value="selectedCatId"
          allow-clear
          size="small"
          style="width: 150px"
          placeholder="全部分类"
        >
          <a-select-option v-for="c in categories" :key="c.id" :value="c.id">{{ c.name }}</a-select-option>
        </a-select>
        <a-input
          v-model:value="keyword"
          size="small"
          style="width: 180px"
          allow-clear
          placeholder="搜索商品名"
        />
        <a-button size="small" :loading="exporting" @click="onExportMenu">
          <template #icon><DownloadOutlined /></template>
          导出酒单 .xlsx
        </a-button>
        <a-button size="small" :loading="loading" @click="loadAll">
          <template #icon><ReloadOutlined /></template>
          刷新
        </a-button>
      </div>
    </div>

    <div class="kb-card p-4">
      <a-tabs v-model:activeKey="activeTab" size="small">
        <a-tab-pane key="products" :tab="`酒单商品 (${filteredProducts.length})`">
          <vxe-table
            :data="filteredProducts"
            border="inner"
            size="small"
            height="520"
            :scroll-y="{ enabled: true, gt: 40 }"
            :loading="loading"
          >
            <vxe-column title="分类" width="120">
              <template #default="{ row }">{{ catMap.get(row.categoryId) || '未分类' }}</template>
            </vxe-column>
            <vxe-column field="name" title="商品名称" min-width="180" />
            <vxe-column title="类型" width="90">
              <template #default="{ row }">
                <span class="kb-badge">{{ row.productType === 1 ? '店内套餐' : '单品' }}</span>
              </template>
            </vxe-column>
            <vxe-column title="规格 / 换算" min-width="180">
              <template #default="{ row }">
                <span v-if="row.skus?.length" class="text-[12px] text-[var(--kb-text-2)]">
                  {{ row.skus.map((s: any) => `${s.name}(×${s.unitRatio || 1})`).join(' / ') }}
                </span>
                <span v-else>{{ row.unitName || '份' }}</span>
              </template>
            </vxe-column>
            <vxe-column title="售价" width="110" align="right">
              <template #default="{ row }"><MoneyText :fen="row.price" /></template>
            </vxe-column>
            <vxe-column title="进价" width="110" align="right">
              <template #default="{ row }">
                <MoneyText v-if="row.costPrice != null" :fen="row.costPrice" muted />
                <span v-else class="text-[var(--kb-muted)]">—</span>
              </template>
            </vxe-column>
            <vxe-column title="存酒规则" width="130">
              <template #default="{ row }">{{ storageText(row.storagePolicy, row.storageDays) }}</template>
            </vxe-column>
            <vxe-column title="状态" width="84">
              <template #default="{ row }">
                <span class="kb-badge" :class="row.status !== 0 ? 'kb-badge-crimson' : ''">{{ statusText(row.status) }}</span>
              </template>
            </vxe-column>
          </vxe-table>
        </a-tab-pane>

        <a-tab-pane key="groupons" :tab="`美团/抖音团购 (${groupons.length})`">
          <vxe-table
            :data="groupons"
            border="inner"
            size="small"
            height="520"
            :scroll-y="{ enabled: true, gt: 40 }"
            :loading="loading"
          >
            <vxe-column title="平台" width="90">
              <template #default="{ row }"><span class="kb-badge">{{ row.platform === 1 ? '美团' : '抖音' }}</span></template>
            </vxe-column>
            <vxe-column title="类型" width="90">
              <template #default="{ row }">{{ row.type === 1 ? '套餐券' : '代金券' }}</template>
            </vxe-column>
            <vxe-column field="name" title="团购名称" min-width="200" />
            <vxe-column title="团购售价" width="120" align="right">
              <template #default="{ row }"><MoneyText :fen="row.price" /></template>
            </vxe-column>
            <vxe-column title="券面价值" width="120" align="right">
              <template #default="{ row }">
                <MoneyText v-if="row.face != null" :fen="row.face" />
                <span v-else class="text-[var(--kb-muted)]">—</span>
              </template>
            </vxe-column>
            <vxe-column title="状态" width="90">
              <template #default="{ row }">
                <span class="kb-badge" :class="!row.enabled ? 'kb-badge-crimson' : ''">{{ row.enabled ? '启用' : '停用' }}</span>
              </template>
            </vxe-column>
          </vxe-table>
        </a-tab-pane>
      </a-tabs>
    </div>
  </div>
</template>
