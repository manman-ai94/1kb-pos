<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ReloadOutlined, SyncOutlined } from '@ant-design/icons-vue'
import { message, Modal } from 'ant-design-vue'
import {
  getPlatformChannelRatio,
  getPlatformOrphans,
  getPlatformRoutes,
  getPlatformShops,
  refundPlatformOrphan,
  savePlatformRoute,
  triggerPlatformSyncSweep,
  type OrphanTxnVO,
  type PayRouteVO,
  type PlatformShopVO,
  type ShopChannelRatioVO
} from '@/api/platform'
import { createRequestId } from '@/api/http'
import MoneyText from '@/components/MoneyText.vue'
import { formatDateTime } from '@/utils/money'

defineOptions({ name: 'PlatformPay' })

const activeTab = ref('ratio')
const shopList = ref<PlatformShopVO[]>([])

// ---------- Tab 1: 通道实收占比 & 防跳码预警 ----------
const ratioLoading = ref(false)
const ratios = ref<ShopChannelRatioVO[]>([])
const ratioQuery = reactive({ days: 7, warnPct: 30, minLowDays: 3, includeMock: false })
const sweeping = ref(false)

async function loadRatio() {
  ratioLoading.value = true
  try {
    ratios.value = await getPlatformChannelRatio(ratioQuery)
  } finally {
    ratioLoading.value = false
  }
}

async function runSweep(forceAll: boolean) {
  sweeping.value = true
  try {
    const cnt = await triggerPlatformSyncSweep(forceAll)
    message.success(`补偿查单扫描完成，本次处理 ${cnt} 笔流水`)
    await loadOrphans()
  } finally {
    sweeping.value = false
  }
}

// ---------- Tab 2: 一店一特约号通道路由 ----------
const routeTenantId = ref<number | undefined>(undefined)
const routeLoading = ref(false)
const routes = ref<PayRouteVO[]>([])
const routeModal = reactive({
  open: false,
  saving: false,
  form: {
    tenantId: 0,
    routeScene: 0,
    channelCode: 'agg_primary',
    configKey: 'default',
    subMchId: '',
    channelAppId: '',
    status: 1,
    remark: ''
  } as PayRouteVO
})

async function loadRoutes() {
  if (!routeTenantId.value) return
  routeLoading.value = true
  try {
    routes.value = await getPlatformRoutes(routeTenantId.value)
  } finally {
    routeLoading.value = false
  }
}

function openRouteEdit(row?: PayRouteVO) {
  const tid = row?.tenantId || routeTenantId.value
  if (!tid) {
    message.warning('请先选择目标门店')
    return
  }
  routeModal.form = {
    tenantId: tid,
    routeScene: row?.routeScene ?? 0,
    channelCode: row?.channelCode || 'agg_primary',
    configKey: row?.configKey || 'default',
    subMchId: row?.subMchId || '',
    channelAppId: row?.channelAppId || '',
    status: row?.status ?? 1,
    remark: row?.remark || ''
  }
  routeModal.open = true
}

async function saveRoute() {
  routeModal.saving = true
  try {
    await savePlatformRoute(routeModal.form)
    message.success('支付通道路由已保存并生效')
    routeModal.open = false
    await loadRoutes()
  } finally {
    routeModal.saving = false
  }
}

// ---------- Tab 3: 全平台孤儿单告警与原路退回 ----------
const orphanLoading = ref(false)
const orphans = ref<OrphanTxnVO[]>([])
const orphanOnlyPending = ref(true)
const orphanTenantId = ref<number | undefined>(undefined)
const refundingId = ref<number | null>(null)
const orphanRidMap = new Map<number, string>()

async function loadOrphans() {
  orphanLoading.value = true
  try {
    orphans.value = await getPlatformOrphans({
      tenantId: orphanTenantId.value,
      onlyPending: orphanOnlyPending.value
    })
  } finally {
    orphanLoading.value = false
  }
}

function confirmOrphanRefund(row: OrphanTxnVO) {
  const rid = orphanRidMap.get(row.id) || createRequestId('porph')
  orphanRidMap.set(row.id, rid)
  Modal.confirm({
    title: '二次确认：原路退回孤儿单',
    content: `确定将流水 ${row.txnNo}（${row.shopName || '门店 #' + row.tenantId}，金额 ${(row.amount / 100).toFixed(2)} 元）原路退回给客人吗？`,
    okText: '确认原路退回',
    okType: 'danger',
    cancelText: '取消',
    async onOk() {
      refundingId.value = row.id
      try {
        const res = await refundPlatformOrphan({
          payTxnId: row.id,
          reason: '平台风控台确认孤儿单原路退回',
          requestId: rid
        })
        orphanRidMap.delete(row.id)
        message.success(`原路退回成功，退款流水号：${res.refundTxnNo}`)
        await loadOrphans()
      } finally {
        refundingId.value = null
      }
    }
  })
}

const SCENE_NAMES: Record<number, string> = {
  0: '默认全场景',
  1: '店员出码收款',
  2: '客人扫码下单'
}

onMounted(async () => {
  try {
    const res = await getPlatformShops({ pageNo: 1, pageSize: 100 })
    shopList.value = res.list || []
    if (shopList.value.length) {
      routeTenantId.value = shopList.value[0].tenantId
      loadRoutes()
    }
  } catch {
    // ignore
  }
  loadRatio()
  loadOrphans()
})
</script>

<template>
  <div class="kb-page">
    <div class="kb-page-head">
      <div>
        <h1 class="kb-page-title hidden md:block">支付路由与风控</h1>
        <p class="kb-page-sub !mt-0 md:!mt-1.5">监测门店通道实收占比防跳码、维护一店一特约号路由，并处理异常孤儿单退款。</p>
      </div>
      <div class="flex flex-wrap items-center gap-2">
        <a-button :loading="sweeping" @click="runSweep(false)">
          <template #icon><SyncOutlined /></template>
          超时查单补偿
        </a-button>
        <a-button danger :loading="sweeping" @click="runSweep(true)">全量强扫</a-button>
      </div>
    </div>

    <a-tabs v-model:active-key="activeTab">
      <!-- Tab 1: 防跳码通道占比 -->
      <a-tab-pane key="ratio" tab="防跳码通道占比">
        <div class="mb-5 flex flex-wrap items-center gap-3 text-[14px] text-[var(--kb-muted)]">
          <div class="flex items-center gap-2">
            <span>统计近</span>
            <a-input-number v-model:value="ratioQuery.days" :min="1" :max="30" style="width: 72px" />
            <span>天</span>
          </div>
          <div class="flex items-center gap-2">
            <span>偏低阈值 ≤</span>
            <a-input-number v-model:value="ratioQuery.warnPct" :min="5" :max="95" style="width: 74px" />
            <span>%</span>
          </div>
          <div class="flex items-center gap-2">
            <span>连续 ≥</span>
            <a-input-number v-model:value="ratioQuery.minLowDays" :min="1" :max="14" style="width: 68px" />
            <span>天</span>
          </div>
          <a-checkbox v-model:checked="ratioQuery.includeMock">含模拟通道</a-checkbox>
          <button type="button" class="kb-btn-quiet sm:ml-auto" :disabled="ratioLoading" @click="loadRatio">刷新监测</button>
        </div>

        <div class="kb-ledger hidden md:block">
          <vxe-table
            :data="ratios"
            :loading="ratioLoading"
            border="none"
            :row-class-name="({ row }: any) => (row.warn ? 'kb-row-error' : '')"
          >
            <vxe-column title="门店" min-width="190">
              <template #default="{ row }">
                <div class="text-[15px] font-medium text-[var(--kb-text)]">{{ row.shopName }}</div>
                <div class="kb-num mt-0.5 text-[13px] text-[var(--kb-muted)]">
                  #{{ row.tenantId }} · 营业 {{ row.operatingDays }}/{{ row.days }} 天
                </div>
              </template>
            </vxe-column>
            <vxe-column title="系统已结总额" width="160" align="right">
              <template #default="{ row }"><MoneyText :fen="row.settledTotalFen" /></template>
            </vxe-column>
            <vxe-column title="通道净实收" width="160" align="right">
              <template #default="{ row }"><MoneyText :fen="row.channelNetFen" /></template>
            </vxe-column>
            <vxe-column title="通道占比" width="145" align="right">
              <template #default="{ row }">
                <div class="kb-num text-[15px] font-medium" :class="row.warn ? 'text-[var(--kb-crimson-text)]' : ''">
                  {{ row.ratioPct }}%
                </div>
                <div class="kb-num mt-0.5 text-[13px] text-[var(--kb-muted)]">
                  连低 {{ row.consecutiveLowDays }} 天（峰 {{ row.maxConsecutiveLowDays }}）
                </div>
              </template>
            </vxe-column>
            <vxe-column title="风控结论" min-width="210">
              <template #default="{ row }">
                <span v-if="row.warn" class="kb-status is-crimson">{{ row.warnReason || '连续偏低，疑似私码收款' }}</span>
                <span v-else class="kb-status is-muted">占比健康</span>
              </template>
            </vxe-column>
          </vxe-table>
        </div>

        <div class="kb-mobile-list md:hidden">
          <article v-for="row in ratios" :key="row.tenantId" class="kb-mobile-card" :class="{ 'is-alert': row.warn }">
            <div class="flex items-start justify-between gap-2">
              <div>
                <div class="text-[16px] font-semibold">{{ row.shopName }}</div>
                <div class="kb-num mt-0.5 text-[13px] text-[var(--kb-muted)]">#{{ row.tenantId }} · 营业 {{ row.operatingDays }}/{{ row.days }} 天</div>
              </div>
              <span class="kb-status" :class="row.warn ? 'is-crimson' : 'is-muted'">
                {{ row.warn ? '偏低预警' : '健康' }}
              </span>
            </div>
            <div class="mt-3.5 grid grid-cols-3 gap-2 border-t border-[var(--kb-border)] pt-3">
              <div>
                <div class="text-[13px] text-[var(--kb-muted)]">系统已结</div>
                <div class="mt-0.5 text-[14.5px] font-medium"><MoneyText :fen="row.settledTotalFen" /></div>
              </div>
              <div>
                <div class="text-[13px] text-[var(--kb-muted)]">通道净收</div>
                <div class="mt-0.5 text-[14.5px] font-medium"><MoneyText :fen="row.channelNetFen" /></div>
              </div>
              <div>
                <div class="text-[13px] text-[var(--kb-muted)]">通道占比</div>
                <div class="kb-num mt-0.5 text-[14.5px] font-medium" :class="row.warn ? 'text-[var(--kb-crimson-text)]' : ''">
                  {{ row.ratioPct }}%
                </div>
              </div>
            </div>
          </article>
        </div>
      </a-tab-pane>

      <!-- Tab 2: 门店支付通道路由 -->
      <a-tab-pane key="routes" tab="一店一特约号路由">
        <div class="mb-5 flex flex-wrap items-center gap-3">
          <a-select
            v-model:value="routeTenantId"
            show-search
            class="w-full sm:w-[270px]"
            placeholder="选择门店查看支付路由"
            :options="shopList.map((s) => ({ value: s.tenantId, label: `${s.shopName} (#${s.tenantId})` }))"
            @change="loadRoutes"
          />
          <a-button @click="loadRoutes">
            <template #icon><ReloadOutlined /></template>
            查询路由
          </a-button>
          <a-button type="primary" class="sm:ml-auto" @click="openRouteEdit()">新增或热切换路由</a-button>
        </div>

        <div class="kb-ledger">
          <vxe-table :data="routes" :loading="routeLoading" border="none" show-overflow="tooltip">
            <vxe-column title="路由场景" width="160">
              <template #default="{ row }">{{ SCENE_NAMES[row.routeScene] || `场景 ${row.routeScene}` }}</template>
            </vxe-column>
            <vxe-column title="通道与配置组" width="180">
              <template #default="{ row }">
                <div class="kb-num font-medium">{{ row.channelCode }}</div>
                <div class="kb-num text-[13px] text-[var(--kb-muted)]">{{ row.configKey }}</div>
              </template>
            </vxe-column>
            <vxe-column title="特约商户号" min-width="190">
              <template #default="{ row }"><span class="kb-num">{{ row.subMchId || '—' }}</span></template>
            </vxe-column>
            <vxe-column title="状态" width="110">
              <template #default="{ row }">
                <span class="kb-status" :class="row.status === 1 ? 'is-muted' : 'is-crimson'">
                  {{ row.status === 1 ? '启用中' : '已停用' }}
                </span>
              </template>
            </vxe-column>
            <vxe-column field="remark" title="备注" min-width="180" />
            <vxe-column title="操作" width="90" align="right">
              <template #default="{ row }">
                <button type="button" class="kb-link-btn is-primary" @click="openRouteEdit(row)">编辑</button>
              </template>
            </vxe-column>
          </vxe-table>
        </div>
      </a-tab-pane>

      <!-- Tab 3: 跨店孤儿单风控台 -->
      <a-tab-pane key="orphans" :tab="`孤儿单风控 (${orphans.filter((o) => o.orphanRefundStatus !== 2).length})`">
        <div class="mb-5 flex flex-wrap items-center gap-3">
          <a-select
            v-model:value="orphanTenantId"
            allow-clear
            show-search
            class="w-full sm:w-[250px]"
            placeholder="全部门店"
            :options="shopList.map((s) => ({ value: s.tenantId, label: `${s.shopName} (#${s.tenantId})` }))"
            @change="loadOrphans"
          />
          <a-checkbox v-model:checked="orphanOnlyPending" @change="loadOrphans">仅看待退回孤儿单</a-checkbox>
          <a-button class="sm:ml-auto" :loading="orphanLoading" @click="loadOrphans">
            <template #icon><ReloadOutlined /></template>
            刷新
          </a-button>
        </div>

        <div class="kb-ledger hidden md:block">
          <vxe-table :data="orphans" :loading="orphanLoading" border="none" show-overflow="tooltip">
            <vxe-column title="通道流水与门店" min-width="240">
              <template #default="{ row }">
                <div class="kb-num text-[14.5px] font-medium text-[var(--kb-text)]">{{ row.txnNo }}</div>
                <div class="mt-0.5 text-[13px] text-[var(--kb-muted)]">
                  {{ row.shopName || `门店 #${row.tenantId}` }} · {{ row.tableNo || '无桌号' }} · {{ row.channel }}
                </div>
              </template>
            </vxe-column>
            <vxe-column title="实付金额" width="140" align="right">
              <template #default="{ row }"><MoneyText :fen="row.amount" danger /></template>
            </vxe-column>
            <vxe-column title="退款状态" width="135">
              <template #default="{ row }">
                <span v-if="row.orphanRefundStatus === 2" class="kb-status is-muted">已原路退回</span>
                <span v-else-if="row.orphanRefundStatus === 1" class="kb-status">处理中</span>
                <span v-else class="kb-status is-crimson">待原路退回</span>
              </template>
            </vxe-column>
            <vxe-column title="异常原因与时间" min-width="220">
              <template #default="{ row }">
                <div class="truncate text-[14px]">{{ row.note || '超时关单后通道到账' }}</div>
                <div class="kb-num mt-0.5 text-[13px] text-[var(--kb-muted)]">{{ formatDateTime(row.createTime) }}</div>
              </template>
            </vxe-column>
            <vxe-column title="操作" width="120" align="right">
              <template #default="{ row }">
                <a-button
                  v-if="row.orphanRefundStatus !== 2"
                  type="primary"
                  danger
                  :loading="refundingId === row.id"
                  @click="confirmOrphanRefund(row)"
                >
                  原路退回
                </a-button>
                <span v-else class="text-[13.5px] text-[var(--kb-muted)]">已结案</span>
              </template>
            </vxe-column>
          </vxe-table>
        </div>

        <div class="kb-mobile-list md:hidden">
          <article v-for="row in orphans" :key="row.id" class="kb-mobile-card" :class="{ 'is-alert': row.orphanRefundStatus !== 2 }">
            <div class="flex items-start justify-between gap-2">
              <div class="min-w-0">
                <div class="text-[15.5px] font-semibold">{{ row.shopName || `门店 #${row.tenantId}` }}</div>
                <div class="kb-num mt-0.5 truncate text-[13px] text-[var(--kb-muted)]">{{ row.txnNo }}</div>
              </div>
              <div class="text-right text-[16px] font-semibold"><MoneyText :fen="row.amount" danger /></div>
            </div>
            <div class="my-3 border-y border-[var(--kb-border)] py-2.5 text-[13.5px] text-[var(--kb-muted)]">
              <div>{{ row.note || '超时关单后通道到账' }}</div>
              <div class="kb-num mt-1">{{ formatDateTime(row.createTime) }}</div>
            </div>
            <a-button
              v-if="row.orphanRefundStatus !== 2"
              block
              type="primary"
              danger
              class="!h-[42px]"
              :loading="refundingId === row.id"
              @click="confirmOrphanRefund(row)"
            >
              原路退回给客人
            </a-button>
            <div v-else class="text-center text-[13.5px] text-[var(--kb-muted)]">已原路退回结案</div>
          </article>
        </div>
      </a-tab-pane>
    </a-tabs>

    <!-- 通道路由保存弹窗 -->
    <a-modal
      v-model:open="routeModal.open"
      title="配置支付通道路由"
      :confirm-loading="routeModal.saving"
      @ok="saveRoute"
    >
      <div class="space-y-4 py-1">
        <div>
          <label class="kb-field-label">路由场景</label>
          <a-select
            v-model:value="routeModal.form.routeScene"
            style="width: 100%"
            :options="[
              { value: 0, label: '默认全场景' },
              { value: 1, label: '店员出码收款' },
              { value: 2, label: '客人小程序/H5下单' }
            ]"
          />
        </div>
        <div class="grid grid-cols-2 gap-3">
          <div>
            <label class="kb-field-label">通道代码</label>
            <a-select
              v-model:value="routeModal.form.channelCode"
              style="width: 100%"
              :options="[
                { value: 'agg_primary', label: 'agg_primary（主聚合）' },
                { value: 'agg_backup', label: 'agg_backup（备聚合）' },
                { value: 'mock', label: 'mock（模拟通道）' },
                { value: 'mock_backup', label: 'mock_backup（模拟备用）' }
              ]"
            />
          </div>
          <div>
            <label class="kb-field-label">配置组 configKey</label>
            <a-input v-model:value="routeModal.form.configKey" placeholder="default" />
          </div>
        </div>
        <div>
          <label class="kb-field-label">特约商户号 sub_mch_id（真实通道必填，一店一号）</label>
          <a-input v-model:value="routeModal.form.subMchId" placeholder="一店一号特约商户号" />
        </div>
        <div class="grid grid-cols-2 gap-3">
          <div>
            <label class="kb-field-label">通道 AppID（可选）</label>
            <a-input v-model:value="routeModal.form.channelAppId" />
          </div>
          <div>
            <label class="kb-field-label">状态</label>
            <a-select
              v-model:value="routeModal.form.status"
              style="width: 100%"
              :options="[
                { value: 1, label: '启用' },
                { value: 0, label: '停用' }
              ]"
            />
          </div>
        </div>
        <div>
          <label class="kb-field-label">备注</label>
          <a-input v-model:value="routeModal.form.remark" maxlength="200" />
        </div>
      </div>
    </a-modal>
  </div>
</template>
