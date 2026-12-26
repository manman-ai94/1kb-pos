<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  AppstoreOutlined,
  EyeOutlined,
  LockOutlined,
  PercentageOutlined,
  ReloadOutlined,
  SearchOutlined,
  UnlockOutlined
} from '@ant-design/icons-vue'
import { message } from 'ant-design-vue'
import {
  BAR_MODULE_LIST,
  getPlatformShops,
  getShopModules,
  setPlatformShopFreeze,
  setShopFeeRate,
  setShopModule,
  type PlatformShopVO
} from '@/api/platform'
import { useAuthStore } from '@/stores/auth'
import { useTabsStore } from '@/stores/tabs'
import MoneyText from '@/components/MoneyText.vue'
import { formatBp, formatDate } from '@/utils/money'

defineOptions({ name: 'PlatformShops' })

const router = useRouter()
const auth = useAuthStore()
const tabs = useTabsStore()

const loading = ref(false)
const shops = ref<PlatformShopVO[]>([])
const total = ref(0)
const query = reactive({
  pageNo: 1,
  pageSize: 20,
  keyword: '',
  frozen: undefined as boolean | undefined,
  includeMock: false
})

const stats = computed(() => {
  const list = shops.value
  return {
    total: total.value,
    frozenCount: list.filter((s) => s.frozen).length,
    warnCount: list.filter((s) => s.channelRatioWarn).length,
    orphanTotal: list.reduce((acc, s) => acc + (s.pendingOrphanCount || 0), 0)
  }
})

async function load() {
  loading.value = true
  try {
    const res = await getPlatformShops({
      pageNo: query.pageNo,
      pageSize: query.pageSize,
      keyword: query.keyword.trim() || undefined,
      frozen: query.frozen,
      includeMock: query.includeMock
    })
    shops.value = res.list || []
    total.value = res.total || 0
  } finally {
    loading.value = false
  }
}

async function patrolShop(row: PlatformShopVO) {
  try {
    await auth.enterPatrol(row.tenantId, row.shopName)
    tabs.resetTabs()
    await router.replace('/shop/finance')
    message.info(`已进入「${row.shopName}」只读巡检视角`)
  } catch {
    await auth.exitPatrol()
    message.error('切入门店巡检失败')
  }
}

// ---------- 软冻结 / 解冻 ----------
const freezeModal = reactive({
  open: false,
  saving: false,
  tenantId: 0,
  shopName: '',
  targetFrozen: true,
  reason: ''
})

function openFreeze(row: PlatformShopVO) {
  freezeModal.tenantId = row.tenantId
  freezeModal.shopName = row.shopName
  freezeModal.targetFrozen = !row.frozen
  freezeModal.reason = row.frozen ? '' : row.frozenReason || ''
  freezeModal.open = true
}

async function confirmFreeze() {
  freezeModal.saving = true
  try {
    await setPlatformShopFreeze({
      tenantId: freezeModal.tenantId,
      frozen: freezeModal.targetFrozen,
      reason: freezeModal.targetFrozen ? freezeModal.reason.trim() || '平台风控软冻结' : undefined
    })
    message.success(freezeModal.targetFrozen ? '已软冻结该门店（写操作已拦截，查账与导出放行）' : '已解除门店软冻结')
    freezeModal.open = false
    await load()
  } finally {
    freezeModal.saving = false
  }
}

// ---------- 单店增值模块开关 ----------
const modDrawer = reactive({
  open: false,
  loading: false,
  tenantId: 0,
  shopName: '',
  enabled: [] as string[],
  togglingKey: ''
})

async function openModules(row: PlatformShopVO) {
  modDrawer.tenantId = row.tenantId
  modDrawer.shopName = row.shopName
  modDrawer.open = true
  modDrawer.loading = true
  try {
    modDrawer.enabled = await getShopModules(row.tenantId)
  } finally {
    modDrawer.loading = false
  }
}

async function toggleModule(moduleKey: string, nextVal: boolean) {
  modDrawer.togglingKey = moduleKey
  try {
    await setShopModule({ tenantId: modDrawer.tenantId, module: moduleKey, enabled: nextVal })
    modDrawer.enabled = await getShopModules(modDrawer.tenantId)
    message.success('模块开关已更新')
    await load()
  } finally {
    modDrawer.togglingKey = ''
  }
}

// ---------- 扫码记账手续费率 ----------
const feeModal = reactive({
  open: false,
  saving: false,
  tenantId: 0,
  shopName: '',
  feeRateBp: 38
})

function openFee(row: PlatformShopVO) {
  feeModal.tenantId = row.tenantId
  feeModal.shopName = row.shopName
  feeModal.feeRateBp = row.feeRateBp ?? 0
  feeModal.open = true
}

async function saveFee() {
  feeModal.saving = true
  try {
    await setShopFeeRate({ tenantId: feeModal.tenantId, feeRateBp: Number(feeModal.feeRateBp) || 0 })
    message.success('记账手续费率已保存')
    feeModal.open = false
    await load()
  } finally {
    feeModal.saving = false
  }
}

onMounted(load)
</script>

<template>
  <div class="space-y-4">
    <!-- 顶部指标条 -->
    <div class="kb-card-strip grid-cols-2 lg:grid-cols-4">
      <div class="kb-kpi-cell">
        <div class="kb-kpi-label">全平台门店总数</div>
        <div class="kb-kpi-val kb-num">{{ stats.total }}</div>
      </div>
      <div class="kb-kpi-cell">
        <div class="kb-kpi-label">当前页已软冻结</div>
        <div class="kb-kpi-val kb-num" :class="{ 'is-crimson': stats.frozenCount > 0 }">{{ stats.frozenCount }}</div>
      </div>
      <div class="kb-kpi-cell">
        <div class="kb-kpi-label">跳码占比偏低预警</div>
        <div class="kb-kpi-val kb-num" :class="{ 'is-crimson': stats.warnCount > 0 }">{{ stats.warnCount }}</div>
      </div>
      <div class="kb-kpi-cell">
        <div class="kb-kpi-label">待原路退孤儿单</div>
        <div class="kb-kpi-val kb-num" :class="{ 'is-crimson': stats.orphanTotal > 0 }">{{ stats.orphanTotal }}</div>
      </div>
    </div>

    <!-- 筛选与操作工具栏 -->
    <div class="kb-panel flex flex-wrap items-center gap-3 p-3.5">
      <a-input
        v-model:value="query.keyword"
        placeholder="搜索店名 / 租户编号 / 店主账号"
        allow-clear
        style="width: 260px"
        @press-enter="
          () => {
            query.pageNo = 1
            load()
          }
        "
      >
        <template #prefix><SearchOutlined class="text-[var(--kb-muted)]" /></template>
      </a-input>
      <a-select
        v-model:value="query.frozen"
        placeholder="冻结状态"
        allow-clear
        style="width: 140px"
        :options="[
          { value: false, label: '正常营业' },
          { value: true, label: '已软冻结' }
        ]"
        @change="
          () => {
            query.pageNo = 1
            load()
          }
        "
      />
      <a-checkbox
        v-model:checked="query.includeMock"
        @change="
          () => {
            query.pageNo = 1
            load()
          }
        "
      >
        近7日占比含模拟通道
      </a-checkbox>
      <div class="ml-auto flex items-center gap-2">
        <a-button
          type="primary"
          @click="
            () => {
              query.pageNo = 1
              load()
            }
          "
        >
          查询
        </a-button>
        <a-button :loading="loading" @click="load">
          <template #icon><ReloadOutlined /></template>
          刷新
        </a-button>
      </div>
    </div>

    <!-- VxeTable 门店总表 -->
    <div class="kb-panel p-3">
      <vxe-table
        :data="shops"
        :loading="loading"
        border="inner"
        stripe
        round
        show-overflow
        max-height="580"
        size="small"
      >
        <vxe-column field="tenantId" title="租户ID" width="84" align="right">
          <template #default="{ row }"><span class="kb-num">#{{ row.tenantId }}</span></template>
        </vxe-column>
        <vxe-column field="shopName" title="门店名称" min-width="150">
          <template #default="{ row }">
            <div class="font-medium text-[var(--kb-text)]">{{ row.shopName }}</div>
            <div class="text-[11px] text-[var(--kb-muted)]">
              店主：{{ row.ownerUsername || '—' }}
              <span v-if="row.contactMobileMask">（{{ row.contactMobileMask }}）</span>
            </div>
          </template>
        </vxe-column>
        <vxe-column title="冻结状态" width="110">
          <template #default="{ row }">
            <span v-if="row.frozen" class="kb-badge is-crimson" :title="row.frozenReason || ''">
              <span class="kb-dot is-crimson" />已冻结
            </span>
            <span v-else class="kb-badge is-ok">
              <span class="kb-dot is-ok" />正常
            </span>
          </template>
        </vxe-column>
        <vxe-column title="开通模块" width="100" align="right">
          <template #default="{ row }">
            <span class="kb-num">{{ row.enabledModuleCount }} / {{ BAR_MODULE_LIST.length }}</span>
          </template>
        </vxe-column>
        <vxe-column title="扫码费率" width="90" align="right">
          <template #default="{ row }">
            <span class="kb-num">{{ formatBp(row.feeRateBp) }}</span>
          </template>
        </vxe-column>
        <vxe-column title="商业订阅与到期" width="160">
          <template #default="{ row }">
            <span class="kb-badge" :class="row.aiActive ? 'is-ok' : ''">
              {{ row.subLabel }}
            </span>
            <div v-if="row.subExpireAt" class="kb-num mt-0.5 text-[11px] text-[var(--kb-muted)]">
              至 {{ formatDate(row.subExpireAt) }}
            </div>
          </template>
        </vxe-column>
        <vxe-column title="近7日通道净实收" width="138" align="right">
          <template #default="{ row }">
            <MoneyText :fen="row.last7dChannelNetFen" />
          </template>
        </vxe-column>
        <vxe-column title="通道占比（防跳码）" width="146" align="right">
          <template #default="{ row }">
            <span
              class="kb-num font-medium"
              :class="row.channelRatioWarn ? 'text-[var(--kb-crimson)]' : 'text-[var(--kb-text)]'"
              :title="row.channelRatioWarnReason || ''"
            >
              {{ row.channelRatioPct }}%
            </span>
            <span v-if="row.channelRatioWarn" class="kb-badge is-crimson ml-1.5 text-[11px]">跳码预警</span>
          </template>
        </vxe-column>
        <vxe-column title="待退孤儿单" width="96" align="right">
          <template #default="{ row }">
            <span class="kb-num font-medium" :class="row.pendingOrphanCount > 0 ? 'text-[var(--kb-crimson)]' : 'text-[var(--kb-muted)]'">
              {{ row.pendingOrphanCount }}
            </span>
          </template>
        </vxe-column>
        <vxe-column title="操作" width="275" fixed="right">
          <template #default="{ row }">
            <div class="flex flex-wrap items-center gap-1.5">
              <a-button size="small" type="link" @click="patrolShop(row)">
                <template #icon><EyeOutlined /></template>
                只读巡店
              </a-button>
              <a-button size="small" type="link" @click="openModules(row)">
                <template #icon><AppstoreOutlined /></template>
                模块
              </a-button>
              <a-button size="small" type="link" @click="openFee(row)">
                <template #icon><PercentageOutlined /></template>
                费率
              </a-button>
              <a-button size="small" type="link" :danger="!row.frozen" @click="openFreeze(row)">
                <template #icon>
                  <UnlockOutlined v-if="row.frozen" />
                  <LockOutlined v-else />
                </template>
                {{ row.frozen ? '解冻' : '软冻结' }}
              </a-button>
            </div>
          </template>
        </vxe-column>
      </vxe-table>

      <div class="mt-3 flex justify-end">
        <a-pagination
          v-model:current="query.pageNo"
          v-model:page-size="query.pageSize"
          :total="total"
          show-size-changer
          :show-total="(t: number) => `共 ${t} 家门店`"
          @change="load"
        />
      </div>
    </div>

    <!-- 软冻结 / 解冻弹窗 -->
    <a-modal
      v-model:open="freezeModal.open"
      :title="freezeModal.targetFrozen ? `软冻结门店 · ${freezeModal.shopName}` : `解除冻结 · ${freezeModal.shopName}`"
      :confirm-loading="freezeModal.saving"
      :ok-text="freezeModal.targetFrozen ? '确认软冻结' : '确认解除冻结'"
      :ok-button-props="{ danger: freezeModal.targetFrozen }"
      @ok="confirmFreeze"
    >
      <div v-if="freezeModal.targetFrozen" class="space-y-3">
        <div class="rounded border border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] p-3 text-xs text-[var(--kb-text)]">
          软冻结后将立即拦截该门店的全部业务写操作（开台、点单、收款、导表写入、员工编辑），但完整保留店主登录、财务只读查账与 Excel 数据导出能力。
        </div>
        <div>
          <div class="mb-1 text-xs text-[var(--kb-muted)]">冻结原因（向门店端展示）</div>
          <a-textarea v-model:value="freezeModal.reason" :rows="3" maxlength="200" placeholder="例如：连续跳码风控核查中 / 欠费待核实" />
        </div>
      </div>
      <div v-else class="text-sm text-[var(--kb-text-2)]">
        确认恢复「{{ freezeModal.shopName }}」（#{{ freezeModal.tenantId }}）的正常业务写入权限吗？
      </div>
    </a-modal>

    <!-- 增值模块开关抽屉 -->
    <a-drawer
      v-model:open="modDrawer.open"
      :title="`增值模块开关 · ${modDrawer.shopName} (#${modDrawer.tenantId})`"
      width="420"
    >
      <a-spin :spinning="modDrawer.loading">
        <div class="space-y-2.5">
          <div
            v-for="m in BAR_MODULE_LIST"
            :key="m.key"
            class="flex items-center justify-between rounded-lg border border-[var(--kb-border)] bg-[var(--kb-elevated)] px-3.5 py-2.5"
          >
            <div>
              <div class="text-sm font-medium text-[var(--kb-text)]">{{ m.name }}</div>
              <div class="text-[11px] text-[var(--kb-muted)]">模块标识：{{ m.key }}</div>
            </div>
            <a-switch
              :checked="modDrawer.enabled.includes(m.key)"
              :loading="modDrawer.togglingKey === m.key"
              @change="(checked: unknown) => toggleModule(m.key, Boolean(checked))"
            />
          </div>
        </div>
      </a-spin>
    </a-drawer>

    <!-- 扫码记账手续费率弹窗 -->
    <a-modal
      v-model:open="feeModal.open"
      :title="`设置扫码手续费率 · ${feeModal.shopName}`"
      :confirm-loading="feeModal.saving"
      @ok="saveFee"
    >
      <div class="space-y-3">
        <div class="text-xs text-[var(--kb-muted)]">
          单位为万分比（bp），范围 0–1000（0%–10%）。例如微信/支付宝聚合标准费率 0.38% 填 <strong class="kb-num text-[var(--kb-text)]">38</strong>。
        </div>
        <a-input-number v-model:value="feeModal.feeRateBp" :min="0" :max="1000" :step="1" style="width: 100%" addon-after="bp" />
        <div class="kb-num text-xs text-[var(--kb-text-2)]">当前折合费率：{{ formatBp(feeModal.feeRateBp) }}</div>
      </div>
    </a-modal>
  </div>
</template>
