<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import dayjs from 'dayjs'
import { CheckOutlined, LinkOutlined, PlusOutlined, ReloadOutlined } from '@ant-design/icons-vue'
import { message } from 'ant-design-vue'
import {
  bindShopToAgent,
  createPlatformAgent,
  generateAgentPayout,
  getPlatformAgentPayouts,
  getPlatformAgents,
  getPlatformShops,
  markAgentPayoutPaid,
  setPlatformAgentStatus,
  settleAgentDay,
  updatePlatformAgent,
  type AgentPayoutVO,
  type AgentSummaryVO,
  type PlatformShopVO
} from '@/api/platform'
import { createRequestId } from '@/api/http'
import MoneyText from '@/components/MoneyText.vue'
import { formatBp, formatDateTime } from '@/utils/money'

defineOptions({ name: 'PlatformAgents' })

const activeTab = ref('agents')
const loading = ref(false)
const agents = ref<AgentSummaryVO[]>([])
const payouts = ref<AgentPayoutVO[]>([])
const shops = ref<PlatformShopVO[]>([])
const payoutFilterAgentId = ref<number | undefined>(undefined)

async function loadAgents() {
  loading.value = true
  try {
    agents.value = await getPlatformAgents()
  } finally {
    loading.value = false
  }
}

async function loadPayouts() {
  payouts.value = await getPlatformAgentPayouts({
    agentId: payoutFilterAgentId.value,
    pageNo: 1,
    pageSize: 100
  })
}

// ---------- 新增 / 编辑代理 ----------
const agentModal = reactive({
  open: false,
  saving: false,
  editingId: 0,
  name: '',
  phone: '',
  password: '',
  rateBp: 20,
  settleFreezeDays: 7,
  remark: ''
})

function openCreateAgent() {
  agentModal.editingId = 0
  agentModal.name = ''
  agentModal.phone = ''
  agentModal.password = ''
  agentModal.rateBp = 20
  agentModal.settleFreezeDays = 7
  agentModal.remark = ''
  agentModal.open = true
}

function openEditAgent(row: AgentSummaryVO) {
  agentModal.editingId = row.id
  agentModal.name = row.name
  agentModal.phone = row.phone
  agentModal.password = ''
  agentModal.rateBp = row.rateBp
  agentModal.settleFreezeDays = row.settleFreezeDays
  agentModal.remark = row.remark || ''
  agentModal.open = true
}

async function saveAgent() {
  agentModal.saving = true
  try {
    if (agentModal.editingId) {
      await updatePlatformAgent({
        agentId: agentModal.editingId,
        name: agentModal.name.trim(),
        rateBp: agentModal.rateBp,
        settleFreezeDays: agentModal.settleFreezeDays,
        newPassword: agentModal.password.trim() || undefined,
        remark: agentModal.remark.trim() || undefined
      })
      message.success('代理商配置已更新')
    } else {
      await createPlatformAgent({
        name: agentModal.name.trim(),
        phone: agentModal.phone.trim(),
        password: agentModal.password,
        rateBp: agentModal.rateBp,
        settleFreezeDays: agentModal.settleFreezeDays,
        remark: agentModal.remark.trim() || undefined
      })
      message.success('代理商已创建，并生成 8 位专属邀请码')
    }
    agentModal.open = false
    await loadAgents()
  } finally {
    agentModal.saving = false
  }
}

async function toggleAgentStatus(row: AgentSummaryVO) {
  const next = row.status === 1 ? 2 : 1
  await setPlatformAgentStatus(row.id, next)
  message.success(next === 1 ? '已启用该代理' : '已停用该代理并吊销在线令牌')
  await loadAgents()
}

// ---------- 永久绑定门店 ----------
const bindModal = reactive({
  open: false,
  saving: false,
  tenantId: undefined as number | undefined,
  inviteCode: '',
  rateBpOverride: undefined as number | undefined,
  remark: ''
})

function openBind(row?: AgentSummaryVO) {
  bindModal.inviteCode = row?.inviteCode || ''
  bindModal.tenantId = undefined
  bindModal.rateBpOverride = undefined
  bindModal.remark = ''
  bindModal.open = true
}

async function submitBind() {
  if (!bindModal.tenantId || !bindModal.inviteCode.trim()) return message.error('请选择门店并填写邀请码')
  bindModal.saving = true
  try {
    await bindShopToAgent({
      tenantId: bindModal.tenantId,
      inviteCode: bindModal.inviteCode.trim(),
      rateBpOverride: bindModal.rateBpOverride ?? null,
      remark: bindModal.remark.trim() || undefined
    })
    message.success('门店已永久锁绑归属代理')
    bindModal.open = false
    await loadAgents()
  } finally {
    bindModal.saving = false
  }
}

// ---------- T+1 日账结算 ----------
const settleModal = reactive({
  open: false,
  saving: false,
  bizDate: dayjs().subtract(1, 'day').format('YYYY-MM-DD'),
  includeMock: false
})

async function submitSettleDay() {
  settleModal.saving = true
  try {
    const r = await settleAgentDay({ bizDate: settleModal.bizDate, includeMock: settleModal.includeMock })
    message.success(`日账结算完成：新增 ${r.createdRows} 条，更新 ${r.updatedRows} 条，跳过 ${r.skippedRows} 条`)
    settleModal.open = false
  } finally {
    settleModal.saving = false
  }
}

// ---------- 生成打款单 ----------
const genModal = reactive({
  open: false,
  saving: false,
  agentId: undefined as number | undefined,
  settleMonth: dayjs().format('YYYY-MM'),
  cutoffDate: ''
})

async function submitGenPayout() {
  if (!genModal.agentId) return message.error('请选择代理商')
  genModal.saving = true
  try {
    const p = await generateAgentPayout({
      agentId: genModal.agentId,
      settleMonth: genModal.settleMonth.trim(),
      cutoffDate: genModal.cutoffDate.trim() || undefined,
      requestId: createRequestId('apay')
    })
    message.success(`打款结算单 ${p.payoutNo} 已生成`)
    genModal.open = false
    activeTab.value = 'payouts'
    await loadPayouts()
  } finally {
    genModal.saving = false
  }
}

// ---------- 标记已打款 ----------
const paidModal = reactive({
  open: false,
  saving: false,
  payoutId: 0,
  payoutNo: '',
  bankVoucher: '',
  remark: ''
})

function openMarkPaid(row: AgentPayoutVO) {
  paidModal.payoutId = row.id
  paidModal.payoutNo = row.payoutNo
  paidModal.bankVoucher = ''
  paidModal.remark = ''
  paidModal.open = true
}

async function submitMarkPaid() {
  if (!paidModal.bankVoucher.trim()) return message.error('请填写银行打款回单号')
  paidModal.saving = true
  try {
    await markAgentPayoutPaid({
      payoutId: paidModal.payoutId,
      bankVoucher: paidModal.bankVoucher.trim(),
      remark: paidModal.remark.trim() || undefined
    })
    message.success('已登记银行打款回单号')
    paidModal.open = false
    await loadPayouts()
  } finally {
    paidModal.saving = false
  }
}

onMounted(async () => {
  await Promise.all([
    loadAgents(),
    loadPayouts(),
    getPlatformShops({ pageNo: 1, pageSize: 100 }).then((r) => {
      shops.value = r.list || []
    })
  ])
})
</script>

<template>
  <div class="kb-page">
    <div class="kb-page-head">
      <div>
        <h1 class="kb-page-title hidden md:block">渠道代理与分润</h1>
        <p class="kb-page-sub !mt-0 md:!mt-1.5">管理单级直推代理商、永久绑店归属、T+1 分润结算及对公打款回单。</p>
      </div>
      <div class="flex flex-wrap items-center gap-2">
        <a-button type="primary" @click="openCreateAgent">
          <template #icon><PlusOutlined /></template>
          新增代理商
        </a-button>
        <a-button @click="openBind()">
          <template #icon><LinkOutlined /></template>
          绑定门店
        </a-button>
        <a-button @click="settleModal.open = true">T+1 结算</a-button>
        <a-button @click="genModal.open = true">生成打款单</a-button>
      </div>
    </div>

    <a-tabs v-model:active-key="activeTab">
      <a-tab-pane key="agents" :tab="`渠道代理商 (${agents.length})`">
        <div class="kb-ledger hidden md:block">
          <vxe-table :data="agents" :loading="loading" border="none" show-overflow="tooltip">
            <vxe-column title="代理商与账号" min-width="200">
              <template #default="{ row }">
                <div class="flex items-center gap-2">
                  <span class="text-[15px] font-medium text-[var(--kb-text)]">{{ row.name }}</span>
                  <span class="kb-num text-[13px] text-[var(--kb-subtle)]">#{{ row.id }}</span>
                </div>
                <div class="kb-num mt-0.5 text-[13px] text-[var(--kb-muted)]">{{ row.phone }}</div>
              </template>
            </vxe-column>
            <vxe-column title="专属邀请码" width="140">
              <template #default="{ row }">
                <span class="kb-code-tag">{{ row.inviteCode }}</span>
              </template>
            </vxe-column>
            <vxe-column title="分润比例与冻结期" width="165" align="right">
              <template #default="{ row }">
                <div class="kb-num text-[15px] font-medium">{{ formatBp(row.rateBp) }}</div>
                <div class="kb-num mt-0.5 text-[13px] text-[var(--kb-muted)]">冻结 {{ row.settleFreezeDays }} 天</div>
              </template>
            </vxe-column>
            <vxe-column title="名下门店 / 滚转负额" width="175" align="right">
              <template #default="{ row }">
                <div class="kb-num text-[14.5px]">{{ row.shopCount }} 家门店</div>
                <div class="mt-0.5 text-[13px] text-[var(--kb-muted)]">
                  滚转 <MoneyText :fen="row.carryBalanceFen" />
                </div>
              </template>
            </vxe-column>
            <vxe-column title="状态" width="110">
              <template #default="{ row }">
                <span class="kb-status" :class="row.status === 1 ? 'is-muted' : 'is-crimson'">
                  {{ row.status === 1 ? '正常启用' : '已停用' }}
                </span>
              </template>
            </vxe-column>
            <vxe-column title="操作" width="210" align="right">
              <template #default="{ row }">
                <div class="inline-flex items-center justify-end gap-1">
                  <button type="button" class="kb-link-btn" @click="openEditAgent(row)">编辑</button>
                  <button type="button" class="kb-link-btn" @click="openBind(row)">绑店</button>
                  <button
                    type="button"
                    class="kb-link-btn"
                    :class="row.status === 1 ? 'is-danger' : 'is-primary'"
                    @click="toggleAgentStatus(row)"
                  >
                    {{ row.status === 1 ? '停用' : '启用' }}
                  </button>
                </div>
              </template>
            </vxe-column>
          </vxe-table>
        </div>

        <div class="kb-mobile-list md:hidden">
          <article v-for="row in agents" :key="row.id" class="kb-mobile-card" :class="{ 'is-alert': row.status !== 1 }">
            <div class="flex items-start justify-between gap-2">
              <div>
                <div class="flex items-center gap-2">
                  <span class="text-[16px] font-semibold">{{ row.name }}</span>
                  <span class="kb-code-tag">{{ row.inviteCode }}</span>
                </div>
                <div class="kb-num mt-1 text-[13.5px] text-[var(--kb-muted)]">{{ row.phone }}</div>
              </div>
              <span class="kb-status" :class="row.status === 1 ? 'is-muted' : 'is-crimson'">
                {{ row.status === 1 ? '启用' : '停用' }}
              </span>
            </div>
            <div class="my-3.5 grid grid-cols-3 gap-2 border-y border-[var(--kb-border)] py-3">
              <div>
                <div class="text-[13px] text-[var(--kb-muted)]">分润比例</div>
                <div class="kb-num mt-0.5 text-[15px] font-medium">{{ formatBp(row.rateBp) }}</div>
              </div>
              <div>
                <div class="text-[13px] text-[var(--kb-muted)]">冻结期</div>
                <div class="kb-num mt-0.5 text-[15px] font-medium">{{ row.settleFreezeDays }} 天</div>
              </div>
              <div>
                <div class="text-[13px] text-[var(--kb-muted)]">绑定门店</div>
                <div class="kb-num mt-0.5 text-[15px] font-medium">{{ row.shopCount }} 家</div>
              </div>
            </div>
            <div class="grid grid-cols-3 gap-2">
              <a-button block @click="openEditAgent(row)">编辑</a-button>
              <a-button block @click="openBind(row)">绑店</a-button>
              <a-button block :danger="row.status === 1" @click="toggleAgentStatus(row)">
                {{ row.status === 1 ? '停用' : '启用' }}
              </a-button>
            </div>
          </article>
        </div>
      </a-tab-pane>

      <a-tab-pane key="payouts" :tab="`分润打款单 (${payouts.length})`">
        <div class="mb-5 flex flex-wrap items-center gap-3">
          <a-select
            v-model:value="payoutFilterAgentId"
            allow-clear
            class="w-full sm:w-[240px]"
            placeholder="按代理商筛选"
            :options="agents.map((a) => ({ value: a.id, label: `${a.name} (${a.inviteCode})` }))"
            @change="loadPayouts"
          />
          <a-button class="sm:ml-auto" @click="loadPayouts">
            <template #icon><ReloadOutlined /></template>
            刷新
          </a-button>
        </div>

        <div class="kb-ledger hidden md:block">
          <vxe-table :data="payouts" border="none" show-overflow="tooltip">
            <vxe-column title="打款单与月份" min-width="210">
              <template #default="{ row }">
                <div class="kb-num text-[14.5px] font-medium">{{ row.payoutNo }}</div>
                <div class="kb-num mt-0.5 text-[13px] text-[var(--kb-muted)]">
                  代理 #{{ row.agentId }} · {{ row.settleMonth }} · 截止 {{ row.freezeCutoffDate }}
                </div>
              </template>
            </vxe-column>
            <vxe-column title="毛分润 / 期初滚转" width="175" align="right">
              <template #default="{ row }">
                <div><MoneyText :fen="row.grossCommissionFen" /></div>
                <div class="mt-0.5 text-[13px] text-[var(--kb-muted)]">滚转 <MoneyText :fen="row.carryInFen" muted /></div>
              </template>
            </vxe-column>
            <vxe-column title="应付打款额" width="145" align="right">
              <template #default="{ row }"><span class="text-[15px] font-medium"><MoneyText :fen="row.payableFen" /></span></template>
            </vxe-column>
            <vxe-column title="状态与回单" min-width="190">
              <template #default="{ row }">
                <div class="kb-status" :class="row.status === 1 ? 'is-muted' : 'is-crimson'">
                  {{ row.status === 1 ? '已打款' : '待打款' }}
                </div>
                <div v-if="row.bankVoucher" class="kb-num mt-0.5 truncate text-[13px] text-[var(--kb-muted)]">
                  回单 {{ row.bankVoucher }} · {{ formatDateTime(row.paidAt) }}
                </div>
              </template>
            </vxe-column>
            <vxe-column title="操作" width="120" align="right">
              <template #default="{ row }">
                <a-button v-if="row.status === 0" type="primary" @click="openMarkPaid(row)">
                  <template #icon><CheckOutlined /></template>
                  标记打款
                </a-button>
                <span v-else class="text-[13.5px] text-[var(--kb-muted)]">已完成</span>
              </template>
            </vxe-column>
          </vxe-table>
        </div>

        <div class="kb-mobile-list md:hidden">
          <article v-for="row in payouts" :key="row.id" class="kb-mobile-card" :class="{ 'is-alert': row.status === 0 }">
            <div class="flex items-start justify-between gap-2">
              <div class="min-w-0">
                <div class="kb-num truncate text-[15px] font-semibold">{{ row.payoutNo }}</div>
                <div class="kb-num mt-0.5 text-[13px] text-[var(--kb-muted)]">{{ row.settleMonth }} · 代理 #{{ row.agentId }}</div>
              </div>
              <div class="text-right text-[16px] font-semibold"><MoneyText :fen="row.payableFen" /></div>
            </div>
            <div class="my-3 flex items-center justify-between border-y border-[var(--kb-border)] py-2.5 text-[13.5px]">
              <span class="text-[var(--kb-muted)]">打款状态</span>
              <span class="kb-status" :class="row.status === 1 ? 'is-muted' : 'is-crimson'">
                {{ row.status === 1 ? '已打款' : '待打款' }}
              </span>
            </div>
            <a-button v-if="row.status === 0" type="primary" block class="!h-[42px]" @click="openMarkPaid(row)">
              标记已打款并填回单号
            </a-button>
            <div v-else class="kb-num text-[13px] text-[var(--kb-muted)]">回单号：{{ row.bankVoucher || '—' }}</div>
          </article>
        </div>
      </a-tab-pane>
    </a-tabs>

    <!-- 弹窗组 -->
    <a-modal
      v-model:open="agentModal.open"
      :title="agentModal.editingId ? '编辑代理商配置' : '新增单级渠道代理商'"
      :confirm-loading="agentModal.saving"
      @ok="saveAgent"
    >
      <div class="space-y-4 py-1">
        <div>
          <label class="kb-field-label">姓名</label>
          <a-input v-model:value="agentModal.name" />
        </div>
        <div v-if="!agentModal.editingId">
          <label class="kb-field-label">11 位手机号</label>
          <a-input v-model:value="agentModal.phone" maxlength="11" />
        </div>
        <div>
          <label class="kb-field-label">{{ agentModal.editingId ? '重置登录密码（留空不改，改后立即踢下线）' : '初始密码（6–16 位）' }}</label>
          <a-input-password v-model:value="agentModal.password" />
        </div>
        <div class="grid grid-cols-2 gap-3">
          <div>
            <label class="kb-field-label">分润比例（bp，20=0.20%）</label>
            <a-input-number v-model:value="agentModal.rateBp" :min="1" :max="500" style="width: 100%" />
          </div>
          <div>
            <label class="kb-field-label">分润冻结天数（默认 7 天）</label>
            <a-input-number v-model:value="agentModal.settleFreezeDays" :min="0" :max="60" style="width: 100%" />
          </div>
        </div>
        <div>
          <label class="kb-field-label">备注</label>
          <a-input v-model:value="agentModal.remark" />
        </div>
      </div>
    </a-modal>

    <a-modal v-model:open="bindModal.open" title="将门店永久绑定至直推代理" :confirm-loading="bindModal.saving" @ok="submitBind">
      <div class="space-y-4 py-1">
        <div>
          <label class="kb-field-label">选择门店（一店一代理，绑定后不可改绑）</label>
          <a-select
            v-model:value="bindModal.tenantId"
            show-search
            style="width: 100%"
            :options="shops.map((s) => ({ value: s.tenantId, label: `${s.shopName} (#${s.tenantId})` }))"
          />
        </div>
        <div>
          <label class="kb-field-label">代理 8 位专属邀请码</label>
          <a-input v-model:value="bindModal.inviteCode" />
        </div>
        <div>
          <label class="kb-field-label">单店比例覆写（bp，可选）</label>
          <a-input-number v-model:value="bindModal.rateBpOverride" :min="1" :max="500" style="width: 100%" />
        </div>
      </div>
    </a-modal>

    <a-modal v-model:open="settleModal.open" title="触发历史营业日 T+1 结算" :confirm-loading="settleModal.saving" @ok="submitSettleDay">
      <div class="space-y-4 py-1">
        <div>
          <label class="kb-field-label">历史营业日（YYYY-MM-DD）</label>
          <a-input v-model:value="settleModal.bizDate" />
        </div>
        <a-checkbox v-model:checked="settleModal.includeMock">联调模式包含 mock 模拟通道</a-checkbox>
      </div>
    </a-modal>

    <a-modal v-model:open="genModal.open" title="生成过冻结期打款结算单" :confirm-loading="genModal.saving" @ok="submitGenPayout">
      <div class="space-y-4 py-1">
        <div>
          <label class="kb-field-label">选择代理商</label>
          <a-select
            v-model:value="genModal.agentId"
            style="width: 100%"
            :options="agents.map((a) => ({ value: a.id, label: `${a.name} (${a.inviteCode})` }))"
          />
        </div>
        <div class="grid grid-cols-2 gap-3">
          <div>
            <label class="kb-field-label">结算月份（YYYY-MM）</label>
            <a-input v-model:value="genModal.settleMonth" />
          </div>
          <div>
            <label class="kb-field-label">冻结截止日（可选）</label>
            <a-input v-model:value="genModal.cutoffDate" placeholder="留空按冻结天数" />
          </div>
        </div>
      </div>
    </a-modal>

    <a-modal
      v-model:open="paidModal.open"
      :title="`标记已打款 · ${paidModal.payoutNo}`"
      :confirm-loading="paidModal.saving"
      @ok="submitMarkPaid"
    >
      <div class="space-y-4 py-1">
        <div>
          <label class="kb-field-label">银行打款回单号（必填）</label>
          <a-input v-model:value="paidModal.bankVoucher" placeholder="输入对公网银电子回单号" />
        </div>
        <div>
          <label class="kb-field-label">备注（可选）</label>
          <a-input v-model:value="paidModal.remark" />
        </div>
      </div>
    </a-modal>
  </div>
</template>
