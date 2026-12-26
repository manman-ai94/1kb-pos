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
    message.success(`补偿查单/关单扫描完成，本次处理 ${cnt} 笔流水`)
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
    message.success('门店支付通道路由已保存并热生效')
    routeModal.open = false
    await loadRoutes()
  } finally {
    routeModal.saving = false
  }
}

// ---------- Tab 3: 全平台孤儿单告警与二次确认原路退回 ----------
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
    content: `确定将流水 ${row.txnNo}（${row.shopName || '门店 #' + row.tenantId}，金额 ${(row.amount / 100).toFixed(2)} 元）通过原支付通道原路退回给客人吗？固定退款号确保绝不重复退款。`,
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
  <div class="kb-panel p-4">
    <a-tabs v-model:active-key="activeTab">
      <!-- Tab 1: 防跳码通道占比 -->
      <a-tab-pane key="ratio" tab="防跳码通道占比预警">
        <div class="mb-3 flex flex-wrap items-center gap-3">
          <span class="text-xs text-[var(--kb-muted)]">统计近</span>
          <a-input-number v-model:value="ratioQuery.days" :min="1" :max="30" size="small" style="width: 72px" />
          <span class="text-xs text-[var(--kb-muted)]">天，连续偏低阈值 ≤</span>
          <a-input-number v-model:value="ratioQuery.warnPct" :min="5" :max="95" size="small" style="width: 72px" />
          <span class="text-xs text-[var(--kb-muted)]">%，连续天数 ≥</span>
          <a-input-number v-model:value="ratioQuery.minLowDays" :min="1" :max="14" size="small" style="width: 66px" />
          <a-checkbox v-model:checked="ratioQuery.includeMock">含模拟通道</a-checkbox>
          <a-button type="primary" size="small" :loading="ratioLoading" @click="loadRatio">刷新监测</a-button>
          <div class="ml-auto flex items-center gap-2">
            <a-button size="small" :loading="sweeping" @click="runSweep(false)">
              <template #icon><SyncOutlined /></template>
              超时查单补偿扫描
            </a-button>
            <a-button size="small" danger :loading="sweeping" @click="runSweep(true)">全量强扫</a-button>
          </div>
        </div>

        <vxe-table
          :data="ratios"
          :loading="ratioLoading"
          border="inner"
          stripe
          size="small"
          max-height="520"
          :row-class-name="({ row }: any) => (row.warn ? 'kb-row-error' : '')"
        >
          <vxe-column field="tenantId" title="租户ID" width="84" align="right">
            <template #default="{ row }"><span class="kb-num">#{{ row.tenantId }}</span></template>
          </vxe-column>
          <vxe-column field="shopName" title="门店名称" min-width="150" />
          <vxe-column title="营业天数" width="90" align="right">
            <template #default="{ row }"><span class="kb-num">{{ row.operatingDays }} / {{ row.days }}</span></template>
          </vxe-column>
          <vxe-column title="系统已结总额" width="140" align="right">
            <template #default="{ row }"><MoneyText :fen="row.settledTotalFen" /></template>
          </vxe-column>
          <vxe-column title="通道净实收" width="140" align="right">
            <template #default="{ row }"><MoneyText :fen="row.channelNetFen" /></template>
          </vxe-column>
          <vxe-column title="通道实收占比" width="130" align="right">
            <template #default="{ row }">
              <span class="kb-num font-semibold" :class="row.warn ? 'text-[var(--kb-crimson)]' : ''">
                {{ row.ratioPct }}%
              </span>
            </template>
          </vxe-column>
          <vxe-column title="连续偏低天数" width="120" align="right">
            <template #default="{ row }">
              <span class="kb-num" :class="row.warn ? 'font-semibold text-[var(--kb-crimson)]' : ''">
                {{ row.consecutiveLowDays }} 天（峰值 {{ row.maxConsecutiveLowDays }}）
              </span>
            </template>
          </vxe-column>
          <vxe-column title="风险结论" min-width="220">
            <template #default="{ row }">
              <span v-if="row.warn" class="kb-badge is-crimson">{{ row.warnReason || '连续偏低 · 疑似私码跳码' }}</span>
              <span v-else class="kb-badge is-ok">通道占比健康</span>
            </template>
          </vxe-column>
        </vxe-table>
      </a-tab-pane>

      <!-- Tab 2: 门店支付通道路由 -->
      <a-tab-pane key="routes" tab="一店一特约号通道路由">
        <div class="mb-3 flex flex-wrap items-center gap-3">
          <a-select
            v-model:value="routeTenantId"
            show-search
            style="width: 260px"
            placeholder="选择门店查看支付路由"
            :options="shopList.map((s) => ({ value: s.tenantId, label: `#${s.tenantId} ${s.shopName}` }))"
            @change="loadRoutes"
          />
          <a-button @click="loadRoutes">
            <template #icon><ReloadOutlined /></template>
            查询路由
          </a-button>
          <a-button type="primary" class="ml-auto" @click="openRouteEdit()">新增 / 热切换通道路由</a-button>
        </div>

        <vxe-table :data="routes" :loading="routeLoading" border="inner" stripe size="small" max-height="480">
          <vxe-column title="路由场景" width="140">
            <template #default="{ row }">{{ SCENE_NAMES[row.routeScene] || `场景 ${row.routeScene}` }}</template>
          </vxe-column>
          <vxe-column field="channelCode" title="通道标识" width="140" />
          <vxe-column field="configKey" title="服务商配置组" width="120" />
          <vxe-column field="subMchId" title="特约商户号 sub_mch_id" min-width="180">
            <template #default="{ row }"><span class="kb-num">{{ row.subMchId || '—' }}</span></template>
          </vxe-column>
          <vxe-column title="状态" width="90">
            <template #default="{ row }">
              <span class="kb-badge" :class="row.status === 1 ? 'is-ok' : 'is-crimson'">
                {{ row.status === 1 ? '启用' : '停用' }}
              </span>
            </template>
          </vxe-column>
          <vxe-column field="remark" title="备注" min-width="180" />
          <vxe-column title="操作" width="90" fixed="right">
            <template #default="{ row }">
              <a-button size="small" type="link" @click="openRouteEdit(row)">编辑</a-button>
            </template>
          </vxe-column>
        </vxe-table>
      </a-tab-pane>

      <!-- Tab 3: 跨店孤儿单风控台 -->
      <a-tab-pane key="orphans" :tab="`跨店孤儿单风控 (${orphans.filter((o) => o.orphanRefundStatus !== 2).length})`">
        <div class="mb-3 flex flex-wrap items-center gap-3">
          <a-select
            v-model:value="orphanTenantId"
            allow-clear
            show-search
            style="width: 240px"
            placeholder="全部门店"
            :options="shopList.map((s) => ({ value: s.tenantId, label: `#${s.tenantId} ${s.shopName}` }))"
            @change="loadOrphans"
          />
          <a-checkbox v-model:checked="orphanOnlyPending" @change="loadOrphans">仅看未退回的待处理孤儿单</a-checkbox>
          <a-button class="ml-auto" :loading="orphanLoading" @click="loadOrphans">
            <template #icon><ReloadOutlined /></template>
            刷新
          </a-button>
        </div>

        <vxe-table :data="orphans" :loading="orphanLoading" border="inner" stripe size="small" max-height="500">
          <vxe-column field="txnNo" title="通道流水号" width="210">
            <template #default="{ row }"><span class="kb-num text-xs">{{ row.txnNo }}</span></template>
          </vxe-column>
          <vxe-column title="归属门店" width="150">
            <template #default="{ row }">{{ row.shopName || `门店 #${row.tenantId}` }} · {{ row.tableNo || '—' }}</template>
          </vxe-column>
          <vxe-column field="channel" title="通道" width="110" />
          <vxe-column title="实付金额" width="120" align="right">
            <template #default="{ row }"><MoneyText :fen="row.amount" danger /></template>
          </vxe-column>
          <vxe-column title="退款状态" width="115">
            <template #default="{ row }">
              <span v-if="row.orphanRefundStatus === 2" class="kb-badge is-ok">已原路退回</span>
              <span v-else-if="row.orphanRefundStatus === 1" class="kb-badge">退款处理中</span>
              <span v-else class="kb-badge is-crimson">待原路退回</span>
            </template>
          </vxe-column>
          <vxe-column field="note" title="异常原因说明" min-width="220" />
          <vxe-column title="发生时间" width="150">
            <template #default="{ row }"><span class="kb-num text-xs">{{ formatDateTime(row.createTime) }}</span></template>
          </vxe-column>
          <vxe-column title="操作" width="120" fixed="right">
            <template #default="{ row }">
              <a-button
                v-if="row.orphanRefundStatus !== 2"
                size="small"
                type="primary"
                danger
                :loading="refundingId === row.id"
                @click="confirmOrphanRefund(row)"
              >
                原路退回
              </a-button>
              <span v-else class="text-xs text-[var(--kb-muted)]">已结案</span>
            </template>
          </vxe-column>
        </vxe-table>
      </a-tab-pane>
    </a-tabs>

    <!-- 通道路由保存弹窗 -->
    <a-modal
      v-model:open="routeModal.open"
      title="配置 / 热切换门店支付通道路由"
      :confirm-loading="routeModal.saving"
      @ok="saveRoute"
    >
      <div class="space-y-3">
        <div>
          <div class="mb-1 text-xs text-[var(--kb-muted)]">路由场景</div>
          <a-select
            v-model:value="routeModal.form.routeScene"
            style="width: 100%"
            :options="[
              { value: 0, label: '0 · 默认全场景' },
              { value: 1, label: '1 · 店员出码收款' },
              { value: 2, label: '2 · 客人小程序/H5下单' }
            ]"
          />
        </div>
        <div class="grid grid-cols-2 gap-3">
          <div>
            <div class="mb-1 text-xs text-[var(--kb-muted)]">通道代码</div>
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
            <div class="mb-1 text-xs text-[var(--kb-muted)]">配置组 configKey</div>
            <a-input v-model:value="routeModal.form.configKey" placeholder="default" />
          </div>
        </div>
        <div>
          <div class="mb-1 text-xs text-[var(--kb-muted)]">特约商户号 sub_mch_id（真实通道必填，全平台唯一）</div>
          <a-input v-model:value="routeModal.form.subMchId" placeholder="一店一号特约商户号" />
        </div>
        <div class="grid grid-cols-2 gap-3">
          <div>
            <div class="mb-1 text-xs text-[var(--kb-muted)]">通道 AppID（可选）</div>
            <a-input v-model:value="routeModal.form.channelAppId" />
          </div>
          <div>
            <div class="mb-1 text-xs text-[var(--kb-muted)]">状态</div>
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
          <div class="mb-1 text-xs text-[var(--kb-muted)]">备注</div>
          <a-input v-model:value="routeModal.form.remark" maxlength="200" />
        </div>
      </div>
    </a-modal>
  </div>
</template>
