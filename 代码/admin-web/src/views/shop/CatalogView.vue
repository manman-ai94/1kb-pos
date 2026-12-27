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
  <div class="kb-page">
    <div class="kb-page-head">
      <div>
        <h1 class="kb-page-title hidden md:block">商品与团购档案</h1>
        <p class="kb-page-sub !mt-0 md:!mt-1.5">
          <span class="kb-num">分类 {{ categories.length }} 个 · 商品 {{ products.length }} 款 · 团购 {{ groupons.length }} 项</span>（批量上新请使用迁店导表）
        </p>
      </div>
      <div class="flex flex-wrap items-center gap-2.5">
        <a-button :loading="exporting" @click="onExportMenu">
          <template #icon><DownloadOutlined /></template>
          导出酒单 .xlsx
        </a-button>
        <a-button :loading="loading" @click="loadAll">
          <template #icon><ReloadOutlined /></template>
          刷新
        </a-button>
      </div>
    </div>

    <div class="kb-toolbar">
      <div class="flex w-full flex-wrap items-center gap-2.5 sm:w-auto">
        <a-select
          v-model:value="selectedCatId"
          allow-clear
          class="w-full sm:w-[170px]"
          placeholder="全部分类"
        >
          <a-select-option v-for="c in categories" :key="c.id" :value="c.id">{{ c.name }}</a-select-option>
        </a-select>
        <a-input
          v-model:value="keyword"
          class="w-full sm:w-[230px]"
          allow-clear
          placeholder="搜索商品名"
        />
      </div>
    </div>

    <a-tabs v-model:activeKey="activeTab">
      <a-tab-pane key="products" :tab="`酒单商品 (${filteredProducts.length})`">
        <div class="kb-ledger">
          <vxe-table
            :data="filteredProducts"
            border="none"
            height="540"
            :scroll-y="{ enabled: true, gt: 40 }"
            :loading="loading"
          >
            <vxe-column title="商品与分类" min-width="210">
              <template #default="{ row }">
                <div class="text-[15px] font-medium text-[var(--kb-text)]">{{ row.name }}</div>
                <div class="mt-0.5 text-[13px] text-[var(--kb-muted)]">
                  {{ catMap.get(row.categoryId) || '未分类' }} · {{ row.productType === 1 ? '店内套餐' : '单品' }}
                </div>
              </template>
            </vxe-column>
            <vxe-column title="规格 / 换算" min-width="190">
              <template #default="{ row }">
                <span v-if="row.skus?.length" class="kb-num text-[14px] text-[var(--kb-text-2)]">
                  {{ row.skus.map((s: any) => `${s.name}(×${s.unitRatio || 1})`).join(' / ') }}
                </span>
                <span v-else>{{ row.unitName || '份' }}</span>
              </template>
            </vxe-column>
            <vxe-column title="售价" width="120" align="right">
              <template #default="{ row }"><span class="font-medium"><MoneyText :fen="row.price" /></span></template>
            </vxe-column>
            <vxe-column title="进价" width="115" align="right">
              <template #default="{ row }">
                <MoneyText v-if="row.costPrice != null" :fen="row.costPrice" muted />
                <span v-else class="text-[var(--kb-muted)]">—</span>
              </template>
            </vxe-column>
            <vxe-column title="存酒规则" width="145">
              <template #default="{ row }"><span class="text-[var(--kb-text-2)]">{{ storageText(row.storagePolicy, row.storageDays) }}</span></template>
            </vxe-column>
            <vxe-column title="状态" width="95">
              <template #default="{ row }">
                <span class="kb-status" :class="row.status !== 0 ? 'is-crimson' : 'is-muted'">{{ statusText(row.status) }}</span>
              </template>
            </vxe-column>
          </vxe-table>
        </div>
      </a-tab-pane>

      <a-tab-pane key="groupons" :tab="`美团/抖音团购 (${groupons.length})`">
        <div class="kb-ledger">
          <vxe-table
            :data="groupons"
            border="none"
            height="540"
            :scroll-y="{ enabled: true, gt: 40 }"
            :loading="loading"
          >
            <vxe-column title="团购名称" min-width="220">
              <template #default="{ row }">
                <div class="text-[15px] font-medium">{{ row.name }}</div>
                <div class="mt-0.5 text-[13px] text-[var(--kb-muted)]">
                  {{ row.platform === 1 ? '美团' : '抖音' }} · {{ row.type === 1 ? '套餐券' : '代金券' }}
                </div>
              </template>
            </vxe-column>
            <vxe-column title="团购售价" width="130" align="right">
              <template #default="{ row }"><span class="font-medium"><MoneyText :fen="row.price" /></span></template>
            </vxe-column>
            <vxe-column title="券面价值" width="130" align="right">
              <template #default="{ row }">
                <MoneyText v-if="row.face != null" :fen="row.face" muted />
                <span v-else class="text-[var(--kb-muted)]">—</span>
              </template>
            </vxe-column>
            <vxe-column title="状态" width="100">
              <template #default="{ row }">
                <span class="kb-status" :class="!row.enabled ? 'is-crimson' : 'is-muted'">{{ row.enabled ? '启用' : '停用' }}</span>
              </template>
            </vxe-column>
          </vxe-table>
        </div>
      </a-tab-pane>
    </a-tabs>
  </div>
</template>
