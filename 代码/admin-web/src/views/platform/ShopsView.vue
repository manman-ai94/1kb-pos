<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  EyeOutlined,
  LockOutlined,
  ReloadOutlined,
  SearchOutlined,
  SettingOutlined,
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
    if (controlDrawer.open && controlDrawer.shop) {
      const updated = shops.value.find((s) => s.tenantId === controlDrawer.shop?.tenantId)
      if (updated) {
        controlDrawer.shop = updated
        controlDrawer.feeRateBp = updated.feeRateBp ?? 0
      }
    }
  } finally {
    loading.value = false
  }
}

function setFrozenFilter(val: boolean | undefined) {
  query.frozen = val
  query.pageNo = 1
  load()
}

function onSearch() {
  query.pageNo = 1
  load()
}

async function patrolShop(row: PlatformShopVO) {
  try {
    await auth.enterPatrol(row.tenantId, row.shopName)
    tabs.resetTabs()
    controlDrawer.open = false
    await router.replace('/shop/finance')
    message.info(`已进入「${row.shopName}」只读巡检`)
  } catch {
    await auth.exitPatrol()
    message.error('进入门店巡检失败')
  }
}

// ---------- 右侧门店管理抽屉（统一承接：只读巡店、冻结控制、费率设置、模块开关） ----------
const controlDrawer = reactive({
  open: false,
  shop: null as PlatformShopVO | null,
  loadingModules: false,
  enabledModules: [] as string[],
  togglingKey: '',
  feeRateBp: 38,
  savingFee: false
})

async function openControlDrawer(row: PlatformShopVO) {
  controlDrawer.shop = row
  controlDrawer.feeRateBp = row.feeRateBp ?? 0
  controlDrawer.open = true
  controlDrawer.loadingModules = true
  try {
    controlDrawer.enabledModules = await getShopModules(row.tenantId)
  } finally {
    controlDrawer.loadingModules = false
  }
}

async function toggleModule(moduleKey: string, nextVal: boolean) {
  if (!controlDrawer.shop) return
  controlDrawer.togglingKey = moduleKey
  try {
    await setShopModule({ tenantId: controlDrawer.shop.tenantId, module: moduleKey, enabled: nextVal })
    controlDrawer.enabledModules = await getShopModules(controlDrawer.shop.tenantId)
    message.success('模块状态已更新')
    await load()
  } finally {
    controlDrawer.togglingKey = ''
  }
}

async function saveFee() {
  if (!controlDrawer.shop) return
  controlDrawer.savingFee = true
  try {
    await setShopFeeRate({
      tenantId: controlDrawer.shop.tenantId,
      feeRateBp: Number(controlDrawer.feeRateBp) || 0
    })
    message.success('记账手续费率已保存')
    await load()
  } finally {
    controlDrawer.savingFee = false
  }
}

// ---------- 软冻结 / 解除冻结二次确认弹窗 ----------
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
    message.success(freezeModal.targetFrozen ? '已冻结门店营业写入（保留查账与导出）' : '已解除门店冻结')
    freezeModal.open = false
    await load()
  } finally {
    freezeModal.saving = false
  }
}

const MODULE_DESC: Record<string, string> = {
  wine: '客人存酒、取酒与到期唤醒',
  perf: '员工有效业绩统计与提成核算',
  output: '吧台及后厨出品数量统计',
  ledger: '日常开支记账与支付成本核算',
  digest: '每日营业结束后自动生成经营小结',
  promo: '店内折扣、满减与预设优惠活动',
  member: '会员储值卡、本金赠金与等级权益',
  ai: '每日经营简报与快捷查账助手'
}

onMounted(load)
</script>

<template>
  <div class="kb-page">
    <!-- 无框大字阶页头（手机端顶栏已展示页名，此处去重直接给首屏门店腾出 44px 黄金视野） -->
    <div class="flex items-start justify-between gap-3">
      <div class="min-w-0">
        <h1 class="kb-page-title hidden md:block">门店总控</h1>
        <p class="kb-page-sub !mt-0 md:!mt-1.5">管理门店运营状态、增值模块、手续费率与业务写入冻结。</p>
      </div>
      <a-button class="flex-none" :loading="loading" @click="load">
        <template #icon><ReloadOutlined /></template>
        <span class="hidden sm:inline">刷新</span>
      </a-button>
    </div>

    <!-- 瑞士私行无框横向数字标尺 -->
    <section class="kb-metrics-ruler grid-cols-2 lg:grid-cols-4">
      <div class="kb-metric-item">
        <div class="kb-metric-label">门店总数</div>
        <div class="kb-metric-val">{{ stats.total }}</div>
        <div class="kb-metric-sub">全平台已接入租户</div>
      </div>
      <div class="kb-metric-item">
        <div class="kb-metric-label">已冻结门店</div>
        <div class="kb-metric-val" :class="{ 'is-crimson': stats.frozenCount > 0 }">
          {{ stats.frozenCount }}
        </div>
        <div class="kb-metric-sub">
          {{ stats.frozenCount > 0 ? '暂停业务写入，放行查账' : '当前列表无冻结门店' }}
        </div>
      </div>
      <div class="kb-metric-item">
        <div class="kb-metric-label">通道占比偏低</div>
        <div class="kb-metric-val" :class="{ 'is-crimson': stats.warnCount > 0 }">
          {{ stats.warnCount }}
        </div>
        <div class="kb-metric-sub">近 7 日疑似私码收款预警</div>
      </div>
      <div class="kb-metric-item">
        <div class="kb-metric-label">待退孤儿单</div>
        <div class="kb-metric-val" :class="{ 'is-crimson': stats.orphanTotal > 0 }">
          {{ stats.orphanTotal }}
        </div>
        <div class="kb-metric-sub">需核实并原路退回笔数</div>
      </div>
    </section>

    <!-- 无框一体化筛选工具栏 -->
    <div class="kb-toolbar">
      <div class="flex flex-wrap items-center gap-3">
        <div class="kb-seg-group">
          <button
            type="button"
            class="kb-seg-btn"
            :class="{ 'is-active': query.frozen === undefined }"
            @click="setFrozenFilter(undefined)"
          >
            全部
          </button>
          <button
            type="button"
            class="kb-seg-btn"
            :class="{ 'is-active': query.frozen === false }"
            @click="setFrozenFilter(false)"
          >
            正常营业
          </button>
          <button
            type="button"
            class="kb-seg-btn"
            :class="{ 'is-active': query.frozen === true }"
            @click="setFrozenFilter(true)"
          >
            已冻结
          </button>
        </div>

        <a-checkbox
          v-model:checked="query.includeMock"
          class="text-[14px] text-[var(--kb-muted)]"
          @change="onSearch"
        >
          占比含模拟通道
        </a-checkbox>
      </div>

      <div class="flex w-full items-center gap-2 sm:w-auto">
        <a-input
          v-model:value="query.keyword"
          placeholder="搜索店名、店主账号或编号"
          allow-clear
          class="w-full sm:w-[270px]"
          @press-enter="onSearch"
        >
          <template #prefix><SearchOutlined class="text-[var(--kb-subtle)]" /></template>
        </a-input>
        <button type="button" class="kb-btn-quiet" @click="onSearch">查询</button>
      </div>
    </div>

    <!-- 桌面端：极简 5 列宽行高瑞士台账（无横向挤压、无 4 按钮拥挤列） -->
    <div class="kb-ledger hidden md:block">
      <vxe-table
        :data="shops"
        :loading="loading"
        border="none"
        show-overflow="tooltip"
      >
        <vxe-column title="门店与店主" min-width="230">
          <template #default="{ row }">
            <div class="flex items-center gap-2">
              <span class="truncate text-[15px] font-medium text-[var(--kb-text)]">{{ row.shopName }}</span>
              <span class="kb-num flex-none text-[13px] text-[var(--kb-subtle)]">#{{ row.tenantId }}</span>
            </div>
            <div class="mt-1 flex flex-wrap items-center gap-x-3 gap-y-0.5 text-[13px] text-[var(--kb-muted)]">
              <span>
                店主 {{ row.ownerUsername || '未绑定' }}
                <span v-if="row.contactMobileMask" class="kb-num">（{{ row.contactMobileMask }}）</span>
              </span>
              <span class="kb-num">{{ row.enabledModuleCount }}/{{ BAR_MODULE_LIST.length }} 模块</span>
              <span class="kb-num">费率 {{ formatBp(row.feeRateBp) }}</span>
            </div>
          </template>
        </vxe-column>

        <vxe-column title="商业订阅" width="175">
          <template #default="{ row }">
            <div class="text-[14px]" :class="row.aiActive ? 'text-[var(--kb-text)]' : 'text-[var(--kb-muted)]'">
              {{ row.subLabel }}
            </div>
            <div class="kb-num mt-0.5 text-[13px] text-[var(--kb-muted)]">
              {{ row.subExpireAt ? `至 ${formatDate(row.subExpireAt)}` : '未设置到期日' }}
            </div>
          </template>
        </vxe-column>

        <vxe-column title="近 7 日通道净实收" width="195" align="right">
          <template #default="{ row }">
            <div class="text-[15px] font-medium">
              <MoneyText :fen="row.last7dChannelNetFen" />
            </div>
            <div class="kb-num mt-0.5 text-[13px]" :class="row.channelRatioWarn ? 'text-[var(--kb-crimson-text)] font-medium' : 'text-[var(--kb-muted)]'">
              占比 {{ row.channelRatioPct }}%{{ row.channelRatioWarn ? ' · 偏低' : '' }}
            </div>
          </template>
        </vxe-column>

        <vxe-column title="运营与风控状态" width="165">
          <template #default="{ row }">
            <template v-if="row.frozen">
              <div class="kb-status is-crimson">已冻结</div>
              <div v-if="row.frozenReason" class="mt-0.5 truncate text-[13px] text-[var(--kb-muted)]">
                {{ row.frozenReason }}
              </div>
            </template>
            <template v-else-if="row.pendingOrphanCount > 0">
              <div class="kb-status is-crimson">待退孤儿单 {{ row.pendingOrphanCount }} 笔</div>
            </template>
            <template v-else-if="row.channelRatioWarn">
              <div class="kb-status is-crimson">通道占比预警</div>
            </template>
            <template v-else>
              <div class="kb-status is-muted">正常营业</div>
            </template>
          </template>
        </vxe-column>

        <vxe-column title="操作" width="160" align="right">
          <template #default="{ row }">
            <div class="inline-flex items-center justify-end gap-1">
              <button type="button" class="kb-link-btn" @click="patrolShop(row)">
                <EyeOutlined />
                <span>巡店</span>
              </button>
              <button type="button" class="kb-link-btn is-primary" @click="openControlDrawer(row)">
                <SettingOutlined />
                <span>管理</span>
              </button>
            </div>
          </template>
        </vxe-column>
      </vxe-table>
    </div>

    <!-- 手机端：原生黑曜石台账卡片列表（宽字大按钮，彻底告别横向挤表格） -->
    <a-spin :spinning="loading" class="md:hidden">
      <div v-if="shops.length" class="kb-mobile-list md:hidden">
        <article
          v-for="row in shops"
          :key="row.tenantId"
          class="kb-mobile-card"
          :class="{ 'is-alert': row.frozen || row.channelRatioWarn || row.pendingOrphanCount > 0 }"
        >
          <div class="flex items-start justify-between gap-3">
            <div class="min-w-0">
              <div class="flex items-center gap-2">
                <h3 class="m-0 truncate text-[16.5px] font-semibold text-[var(--kb-text)]">{{ row.shopName }}</h3>
                <span class="kb-num flex-none text-[13px] text-[var(--kb-subtle)]">#{{ row.tenantId }}</span>
              </div>
              <div class="mt-1 text-[13.5px] text-[var(--kb-muted)]">
                店主 {{ row.ownerUsername || '未绑定' }}
                <span v-if="row.contactMobileMask" class="kb-num"> · {{ row.contactMobileMask }}</span>
              </div>
            </div>

            <div class="flex-none pt-0.5">
              <span v-if="row.frozen" class="kb-status is-crimson">已冻结</span>
              <span v-else-if="row.pendingOrphanCount > 0" class="kb-status is-crimson">孤儿单 {{ row.pendingOrphanCount }}</span>
              <span v-else-if="row.channelRatioWarn" class="kb-status is-crimson">占比偏低</span>
              <span v-else class="kb-status is-muted">正常</span>
            </div>
          </div>

          <div v-if="row.frozen && row.frozenReason" class="mt-2.5 text-[13px] text-[var(--kb-crimson-text)]">
            冻结原因：{{ row.frozenReason }}
          </div>

          <div class="my-4 grid grid-cols-3 gap-2 border-y border-[var(--kb-border)] py-3.5">
            <div>
              <div class="text-[13px] text-[var(--kb-muted)]">近 7 日实收</div>
              <div class="mt-1 text-[15.5px] font-medium text-[var(--kb-text)]">
                <MoneyText :fen="row.last7dChannelNetFen" />
              </div>
            </div>
            <div>
              <div class="text-[13px] text-[var(--kb-muted)]">通道占比</div>
              <div
                class="kb-num mt-1 text-[15.5px] font-medium"
                :class="row.channelRatioWarn ? 'text-[var(--kb-crimson-text)]' : 'text-[var(--kb-text)]'"
              >
                {{ row.channelRatioPct }}%
              </div>
            </div>
            <div>
              <div class="text-[13px] text-[var(--kb-muted)]">订阅状态</div>
              <div class="mt-1 truncate text-[14px] text-[var(--kb-text)]">{{ row.subLabel }}</div>
              <div v-if="row.subExpireAt" class="kb-num text-[13px] text-[var(--kb-muted)]">
                {{ formatDate(row.subExpireAt) }}
              </div>
            </div>
          </div>

          <div class="grid grid-cols-2 gap-2.5">
            <a-button block class="!h-[42px]" @click="patrolShop(row)">
              <template #icon><EyeOutlined /></template>
              只读巡店
            </a-button>
            <button type="button" class="kb-btn-quiet !h-[42px] w-full" @click="openControlDrawer(row)">
              <SettingOutlined />
              <span>管理与冻结</span>
            </button>
          </div>
        </article>
      </div>
      <div v-else-if="!loading" class="py-12 text-center text-[14px] text-[var(--kb-muted)] md:hidden">
        暂无符合条件的门店
      </div>
    </a-spin>

    <!-- 底部分页 -->
    <div v-if="total > query.pageSize" class="flex justify-end pt-1">
      <a-pagination
        v-model:current="query.pageNo"
        v-model:page-size="query.pageSize"
        :total="total"
        show-size-changer
        :show-total="(t: number) => `共 ${t} 家门店`"
        @change="load"
      />
    </div>

    <!-- 右侧门店控制抽屉（从容承接：状态摘要 / 冻结与解冻 / 手续费率 / 增值模块开关） -->
    <a-drawer
      v-model:open="controlDrawer.open"
      :title="controlDrawer.shop ? `${controlDrawer.shop.shopName} (#${controlDrawer.shop.tenantId})` : '门店管理'"
      width="min(500px, 100vw)"
    >
      <div v-if="controlDrawer.shop" class="space-y-7">
        <!-- 门店档案摘要 -->
        <section class="space-y-4">
          <div class="grid grid-cols-2 gap-4 border-y border-[var(--kb-border)] py-4">
            <div>
              <div class="text-[13px] text-[var(--kb-muted)]">近 7 日通道净实收</div>
              <div class="mt-1 text-[22px] font-medium">
                <MoneyText :fen="controlDrawer.shop.last7dChannelNetFen" display />
              </div>
            </div>
            <div>
              <div class="text-[13px] text-[var(--kb-muted)]">通道占比 / 孤儿单</div>
              <div class="kb-display-num mt-1 text-[22px] font-medium">
                <span :class="controlDrawer.shop.channelRatioWarn ? 'text-[var(--kb-crimson-text)]' : ''">
                  {{ controlDrawer.shop.channelRatioPct }}%
                </span>
                <span class="mx-1.5 text-[15px] text-[var(--kb-subtle)]">/</span>
                <span :class="controlDrawer.shop.pendingOrphanCount > 0 ? 'text-[var(--kb-crimson-text)]' : ''">
                  {{ controlDrawer.shop.pendingOrphanCount }} 笔
                </span>
              </div>
            </div>
          </div>

          <div class="grid grid-cols-[84px_1fr] gap-y-2.5 text-[14px]">
            <div class="text-[var(--kb-muted)]">店主账号</div>
            <div class="kb-num text-right text-[var(--kb-text)]">{{ controlDrawer.shop.ownerUsername || '未绑定' }}</div>
            <div class="text-[var(--kb-muted)]">订阅方案</div>
            <div class="text-right text-[var(--kb-text)]">
              <span>{{ controlDrawer.shop.subLabel }}</span>
              <span v-if="controlDrawer.shop.subExpireAt" class="kb-num ml-1.5 whitespace-nowrap text-[13px] text-[var(--kb-muted)]">
                至 {{ formatDate(controlDrawer.shop.subExpireAt) }}
              </span>
            </div>
          </div>

          <a-button block class="!h-[42px]" @click="patrolShop(controlDrawer.shop)">
            <template #icon><EyeOutlined /></template>
            以平台只读身份进入该店查账
          </a-button>
        </section>

        <!-- 区块 1：营业写入冻结控制 -->
        <section class="border-t border-[var(--kb-border)] pt-6">
          <div class="flex items-center justify-between">
            <div>
              <div class="kb-section-title">营业写入权限</div>
              <p class="mt-1 text-[13.5px] text-[var(--kb-muted)]">
                {{
                  controlDrawer.shop.frozen
                    ? '当前已冻结：所有开台、结账与修改均被拦截，仅保留历史查账与导出。'
                    : '当前正常营业：门店可正常开台、收银与日常经营。'
                }}
              </p>
            </div>
          </div>
          <div v-if="controlDrawer.shop.frozen && controlDrawer.shop.frozenReason" class="mt-3 rounded-md border border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] px-3.5 py-2.5 text-[13.5px] text-[var(--kb-crimson-text)]">
            冻结备注：{{ controlDrawer.shop.frozenReason }}
          </div>
          <div class="mt-4">
            <a-button
              :type="controlDrawer.shop.frozen ? 'primary' : 'default'"
              :danger="!controlDrawer.shop.frozen"
              block
              class="!h-[42px]"
              @click="openFreeze(controlDrawer.shop)"
            >
              <template #icon>
                <UnlockOutlined v-if="controlDrawer.shop.frozen" />
                <LockOutlined v-else />
              </template>
              {{ controlDrawer.shop.frozen ? '解除该门店冻结' : '软冻结该门店营业写入' }}
            </a-button>
          </div>
        </section>

        <!-- 区块 2：记账支付手续费率 -->
        <section class="border-t border-[var(--kb-border)] pt-6">
          <div class="kb-section-title">记账支付手续费率</div>
          <p class="mt-1 text-[13.5px] text-[var(--kb-muted)]">
            用于经营记账自动估算扫码通道成本，单位为万分比（例如 38 表示 0.38%，0 表示不计提）。
          </p>
          <div class="mt-3.5 flex items-center gap-2.5">
            <a-input-number
              v-model:value="controlDrawer.feeRateBp"
              :min="0"
              :max="1000"
              class="flex-1"
            />
            <span class="kb-num w-16 text-right text-[14px] text-[var(--kb-text-2)]">
              {{ formatBp(controlDrawer.feeRateBp) }}
            </span>
            <a-button type="primary" :loading="controlDrawer.savingFee" @click="saveFee">
              保存费率
            </a-button>
          </div>
        </section>

        <!-- 区块 3：单店增值模块开关 -->
        <section class="border-t border-[var(--kb-border)] pt-6">
          <div class="mb-3 flex items-center justify-between">
            <div class="kb-section-title">增值模块开关</div>
            <span class="kb-num text-[13px] text-[var(--kb-muted)]">
              已开 {{ controlDrawer.enabledModules.length }} / {{ BAR_MODULE_LIST.length }}
            </span>
          </div>
          <a-spin :spinning="controlDrawer.loadingModules">
            <div class="divide-y divide-[var(--kb-border)] border-y border-[var(--kb-border)]">
              <div
                v-for="mod in BAR_MODULE_LIST"
                :key="mod.key"
                class="flex items-center justify-between py-3.5"
              >
                <div>
                  <div class="text-[14.5px] font-medium text-[var(--kb-text)]">{{ mod.name }}</div>
                  <div class="mt-0.5 text-[13px] text-[var(--kb-muted)]">{{ MODULE_DESC[mod.key] || mod.key }}</div>
                </div>
                <a-switch
                  :checked="controlDrawer.enabledModules.includes(mod.key)"
                  :loading="controlDrawer.togglingKey === mod.key"
                  @change="(v: any) => toggleModule(mod.key, Boolean(v))"
                />
              </div>
            </div>
          </a-spin>
        </section>
      </div>
    </a-drawer>

    <!-- 软冻结 / 解冻二次确认弹窗 -->
    <a-modal
      v-model:open="freezeModal.open"
      :title="freezeModal.targetFrozen ? `冻结门店 · ${freezeModal.shopName}` : `解除冻结 · ${freezeModal.shopName}`"
      :confirm-loading="freezeModal.saving"
      :ok-text="freezeModal.targetFrozen ? '确认软冻结' : '确认解除冻结'"
      :ok-button-props="{ danger: freezeModal.targetFrozen }"
      @ok="confirmFreeze"
    >
      <div class="space-y-4 py-1 text-[14px]">
        <p class="m-0 leading-relaxed text-[var(--kb-text-2)]">
          {{
            freezeModal.targetFrozen
              ? '冻结后将立即拦截该门店所有业务写入（开台、点单、结账、改库存、导表入库等），但继续放行老板登录查账与导出报表。'
              : '解除冻结后，该门店将立即恢复全部收银与后台管理写操作。'
          }}
        </p>
        <div v-if="freezeModal.targetFrozen">
          <label class="kb-field-label">冻结原因（将展示给门店老板）</label>
          <a-textarea
            v-model:value="freezeModal.reason"
            :rows="3"
            placeholder="例如：连续私码跳码预警、欠费超期或风控核查中"
            maxlength="200"
          />
        </div>
      </div>
    </a-modal>
  </div>
</template>
