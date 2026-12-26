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
      message.success('代理商创建成功，已生成 8 位专属邀请码')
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
  message.success(next === 1 ? '已启用该代理' : '已停用该代理并立即吊销全部代理令牌')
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
    message.success('已标记打款完成并登记银行回单号')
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
  <div class="kb-panel p-4">
    <a-tabs v-model:active-key="activeTab">
      <a-tab-pane key="agents" tab="单级渠道代理管理">
        <div class="mb-3 flex flex-wrap items-center gap-2">
          <a-button type="primary" @click="openCreateAgent">
            <template #icon><PlusOutlined /></template>
            新增代理商
          </a-button>
          <a-button @click="openBind()">
            <template #icon><LinkOutlined /></template>
            永久绑定门店
          </a-button>
          <a-button @click="settleModal.open = true">触发 T+1 日账结算</a-button>
          <a-button @click="genModal.open = true">生成打款结算单</a-button>
          <a-button class="ml-auto" :loading="loading" @click="loadAgents">
            <template #icon><ReloadOutlined /></template>
            刷新
          </a-button>
        </div>

        <vxe-table :data="agents" :loading="loading" border="inner" stripe size="small" max-height="520">
          <vxe-column field="id" title="ID" width="66" align="right" />
          <vxe-column field="name" title="代理姓名" min-width="120" />
          <vxe-column field="phone" title="手机号" width="130">
            <template #default="{ row }"><span class="kb-num">{{ row.phone }}</span></template>
          </vxe-column>
          <vxe-column field="inviteCode" title="专属邀请码" width="120">
            <template #default="{ row }"><span class="kb-badge kb-num">{{ row.inviteCode }}</span></template>
          </vxe-column>
          <vxe-column title="分润比例" width="96" align="right">
            <template #default="{ row }"><span class="kb-num">{{ formatBp(row.rateBp) }}</span></template>
          </vxe-column>
          <vxe-column title="冻结天数" width="84" align="right">
            <template #default="{ row }"><span class="kb-num">{{ row.settleFreezeDays }} 天</span></template>
          </vxe-column>
          <vxe-column title="绑定门店数" width="96" align="right">
            <template #default="{ row }"><span class="kb-num">{{ row.shopCount }}</span></template>
          </vxe-column>
          <vxe-column title="负额滚转余额" width="120" align="right">
            <template #default="{ row }"><MoneyText :fen="row.carryBalanceFen" /></template>
          </vxe-column>
          <vxe-column title="状态" width="84">
            <template #default="{ row }">
              <span class="kb-badge" :class="row.status === 1 ? 'is-ok' : 'is-crimson'">
                {{ row.status === 1 ? '启用' : '停用' }}
              </span>
            </template>
          </vxe-column>
          <vxe-column title="操作" width="210" fixed="right">
            <template #default="{ row }">
              <a-button size="small" type="link" @click="openEditAgent(row)">编辑</a-button>
              <a-button size="small" type="link" @click="openBind(row)">绑店</a-button>
              <a-button size="small" type="link" :danger="row.status === 1" @click="toggleAgentStatus(row)">
                {{ row.status === 1 ? '停用' : '启用' }}
              </a-button>
            </template>
          </vxe-column>
        </vxe-table>
      </a-tab-pane>

      <a-tab-pane key="payouts" tab="分润打款结算台">
        <div class="mb-3 flex flex-wrap items-center gap-2">
          <a-select
            v-model:value="payoutFilterAgentId"
            allow-clear
            style="width: 220px"
            placeholder="按代理商筛选"
            :options="agents.map((a) => ({ value: a.id, label: `${a.name} (${a.inviteCode})` }))"
            @change="loadPayouts"
          />
          <a-button type="primary" @click="genModal.open = true">生成过冻结期打款单</a-button>
          <a-button class="ml-auto" @click="loadPayouts">刷新</a-button>
        </div>

        <vxe-table :data="payouts" border="inner" stripe size="small" max-height="520">
          <vxe-column field="payoutNo" title="打款单号" width="190">
            <template #default="{ row }"><span class="kb-num text-xs">{{ row.payoutNo }}</span></template>
          </vxe-column>
          <vxe-column field="agentId" title="代理ID" width="80" align="right" />
          <vxe-column field="settleMonth" title="结算月" width="90" />
          <vxe-column field="freezeCutoffDate" title="冻结截止日" width="110" />
          <vxe-column title="本期毛分润" width="118" align="right">
            <template #default="{ row }"><MoneyText :fen="row.grossCommissionFen" /></template>
          </vxe-column>
          <vxe-column title="期初滚转" width="110" align="right">
            <template #default="{ row }"><MoneyText :fen="row.carryInFen" /></template>
          </vxe-column>
          <vxe-column title="应付打款额" width="120" align="right">
            <template #default="{ row }"><MoneyText :fen="row.payableFen" /></template>
          </vxe-column>
          <vxe-column title="状态" width="96">
            <template #default="{ row }">
              <span class="kb-badge" :class="row.status === 1 ? 'is-ok' : 'is-crimson'">
                {{ row.status === 1 ? '已打款' : '待打款' }}
              </span>
            </template>
          </vxe-column>
          <vxe-column field="bankVoucher" title="银行回单号" min-width="150" />
          <vxe-column title="打款时间" width="150">
            <template #default="{ row }"><span class="kb-num text-xs">{{ formatDateTime(row.paidAt) }}</span></template>
          </vxe-column>
          <vxe-column title="操作" width="110" fixed="right">
            <template #default="{ row }">
              <a-button v-if="row.status === 0" size="small" type="primary" @click="openMarkPaid(row)">
                <template #icon><CheckOutlined /></template>
                标记打款
              </a-button>
              <span v-else class="text-xs text-[var(--kb-muted)]">已完成</span>
            </template>
          </vxe-column>
        </vxe-table>
      </a-tab-pane>
    </a-tabs>

    <!-- 新增/编辑代理弹窗 -->
    <a-modal
      v-model:open="agentModal.open"
      :title="agentModal.editingId ? '编辑代理商配置' : '新增单级渠道代理商'"
      :confirm-loading="agentModal.saving"
      @ok="saveAgent"
    >
      <div class="space-y-3">
        <div>
          <div class="mb-1 text-xs text-[var(--kb-muted)]">姓名</div>
          <a-input v-model:value="agentModal.name" />
        </div>
        <div v-if="!agentModal.editingId">
          <div class="mb-1 text-xs text-[var(--kb-muted)]">11 位手机号</div>
          <a-input v-model:value="agentModal.phone" maxlength="11" />
        </div>
        <div>
          <div class="mb-1 text-xs text-[var(--kb-muted)]">{{ agentModal.editingId ? '重置登录密码（留空不改，改后立即踢下线）' : '初始密码（6–16 位）' }}</div>
          <a-input-password v-model:value="agentModal.password" />
        </div>
        <div class="grid grid-cols-2 gap-3">
          <div>
            <div class="mb-1 text-xs text-[var(--kb-muted)]">分润比例（bp，1–500，20=0.20%）</div>
            <a-input-number v-model:value="agentModal.rateBp" :min="1" :max="500" style="width: 100%" />
          </div>
          <div>
            <div class="mb-1 text-xs text-[var(--kb-muted)]">分润冻结天数（默认 7 天）</div>
            <a-input-number v-model:value="agentModal.settleFreezeDays" :min="0" :max="60" style="width: 100%" />
          </div>
        </div>
        <div>
          <div class="mb-1 text-xs text-[var(--kb-muted)]">备注</div>
          <a-input v-model:value="agentModal.remark" />
        </div>
      </div>
    </a-modal>

    <!-- 绑定门店弹窗 -->
    <a-modal v-model:open="bindModal.open" title="将门店永久绑定至直推代理" :confirm-loading="bindModal.saving" @ok="submitBind">
      <div class="space-y-3">
        <div>
          <div class="mb-1 text-xs text-[var(--kb-muted)]">选择门店（一店一代理，绑定后不可改绑）</div>
          <a-select
            v-model:value="bindModal.tenantId"
            show-search
            style="width: 100%"
            :options="shops.map((s) => ({ value: s.tenantId, label: `#${s.tenantId} ${s.shopName}` }))"
          />
        </div>
        <div>
          <div class="mb-1 text-xs text-[var(--kb-muted)]">代理 8 位专属邀请码</div>
          <a-input v-model:value="bindModal.inviteCode" />
        </div>
        <div>
          <div class="mb-1 text-xs text-[var(--kb-muted)]">单店比例覆写（bp，可选）</div>
          <a-input-number v-model:value="bindModal.rateBpOverride" :min="1" :max="500" style="width: 100%" />
        </div>
      </div>
    </a-modal>

    <!-- T+1 日账结算弹窗 -->
    <a-modal v-model:open="settleModal.open" title="触发历史营业日 T+1 代理日账结算" :confirm-loading="settleModal.saving" @ok="submitSettleDay">
      <div class="space-y-3">
        <div>
          <div class="mb-1 text-xs text-[var(--kb-muted)]">历史营业日（YYYY-MM-DD，不可选今日或未来）</div>
          <a-input v-model:value="settleModal.bizDate" />
        </div>
        <a-checkbox v-model:checked="settleModal.includeMock">联调模式包含 mock 模拟通道</a-checkbox>
      </div>
    </a-modal>

    <!-- 生成打款结算单弹窗 -->
    <a-modal v-model:open="genModal.open" title="生成过冻结期打款结算单" :confirm-loading="genModal.saving" @ok="submitGenPayout">
      <div class="space-y-3">
        <div>
          <div class="mb-1 text-xs text-[var(--kb-muted)]">选择代理商</div>
          <a-select
            v-model:value="genModal.agentId"
            style="width: 100%"
            :options="agents.map((a) => ({ value: a.id, label: `${a.name} (${a.inviteCode})` }))"
          />
        </div>
        <div class="grid grid-cols-2 gap-3">
          <div>
            <div class="mb-1 text-xs text-[var(--kb-muted)]">结算月份（YYYY-MM）</div>
            <a-input v-model:value="genModal.settleMonth" />
          </div>
          <div>
            <div class="mb-1 text-xs text-[var(--kb-muted)]">冻结截止日（可选）</div>
            <a-input v-model:value="genModal.cutoffDate" placeholder="留空自动按冻结天数" />
          </div>
        </div>
      </div>
    </a-modal>

    <!-- 标记打款弹窗 -->
    <a-modal
      v-model:open="paidModal.open"
      :title="`标记已打款 · ${paidModal.payoutNo}`"
      :confirm-loading="paidModal.saving"
      @ok="submitMarkPaid"
    >
      <div class="space-y-3">
        <div>
          <div class="mb-1 text-xs text-[var(--kb-muted)]">银行打款回单号（必填）</div>
          <a-input v-model:value="paidModal.bankVoucher" placeholder="输入对公网银电子回单号" />
        </div>
        <div>
          <div class="mb-1 text-xs text-[var(--kb-muted)]">备注（可选）</div>
          <a-input v-model:value="paidModal.remark" />
        </div>
      </div>
    </a-modal>
  </div>
</template>
