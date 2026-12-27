<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import {
  CopyOutlined,
  DownloadOutlined,
  PlusOutlined,
  ReloadOutlined,
  SendOutlined,
  SettingOutlined,
  StopOutlined
} from '@ant-design/icons-vue'
import { message, Modal } from 'ant-design-vue'
import {
  createMcpTokenApi,
  listMcpTokensApi,
  revokeMcpTokenApi,
  testMcpWebhookApi,
  updateMcpWebhookApi,
  type CreateMcpTokenResp,
  type McpRiskCap,
  type McpTokenItemVO
} from '@/api/mcp'
import { useAuthStore } from '@/stores/auth'
import { formatDateTime } from '@/utils/money'

defineOptions({ name: 'McpAccessView' })

const auth = useAuthStore()
const loading = ref(false)
const tokens = ref<McpTokenItemVO[]>([])

const isPlatform = computed(() => auth.activePerspective === 'platform')

const mcpEndpointUrl = computed(() => {
  if (typeof window === 'undefined') return 'https://pos.1kb2027.com/admin-api/bar/mcp'
  return `${window.location.origin}/admin-api/bar/mcp`
})

const bridgeDownloadUrl = computed(() => `${import.meta.env.BASE_URL}mcp-bridge.mjs`)

const RISK_LABEL: Record<string, string> = {
  read: '仅只读查账汇报',
  medium: '含模块与费率调整（需确认）',
  high: '含门店软冻结（需确认）',
  critical: '全能力含孤儿单退款（需确认）'
}

const EVENT_OPTIONS = computed(() => {
  if (isPlatform.value) {
    return [
      { value: 'risk.orphan_payment', label: '通道孤儿单实时告警' },
      { value: 'risk.channel_ratio_low', label: '通道占比偏低防跳码预警' },
      { value: 'kyc.pending_sign', label: '特约商户待法人签约' }
    ]
  }
  return [
    { value: 'daily.close_digest', label: '打烊交班经营日报' },
    { value: 'shift.blind_pending_accept', label: '交班盲盘待老板验收' },
    { value: 'risk.orphan_payment', label: '本店通道孤儿单告警' },
    { value: 'stock.negative_alert', label: '负库存与补货提醒' }
  ]
})

const activeCount = computed(() => tokens.value.filter((t) => t.status === 1).length)
const webhookCount = computed(() => tokens.value.filter((t) => t.status === 1 && !!t.webhookUrl).length)

async function load() {
  loading.value = true
  try {
    tokens.value = (await listMcpTokensApi()) || []
  } finally {
    loading.value = false
  }
}

async function copyText(txt: string, label = '已复制') {
  try {
    await navigator.clipboard.writeText(txt)
    message.success(label)
  } catch {
    message.info(txt)
  }
}

// ---------- 新建接入密钥 ----------
const createModal = reactive({
  open: false,
  saving: false,
  name: 'Muse',
  riskCap: 'read' as McpRiskCap,
  dailyQuota: 500,
  expireDays: 0,
  webhookUrl: '',
  webhookEvents: [] as string[]
})

function openCreate() {
  createModal.name = 'Muse 私人助手'
  createModal.riskCap = isPlatform.value ? 'high' : 'read'
  createModal.dailyQuota = 500
  createModal.expireDays = 0
  createModal.webhookUrl = ''
  createModal.webhookEvents = isPlatform.value
    ? ['risk.orphan_payment']
    : ['daily.close_digest', 'shift.blind_pending_accept']
  createModal.open = true
}

const revealModal = reactive({
  open: false,
  tab: 'http' as 'http' | 'stdio',
  created: null as CreateMcpTokenResp | null
})

const remoteConfigJson = computed(() => {
  const token = revealModal.created?.rawToken || '1kb_mcp_xxx'
  return JSON.stringify(
    {
      mcpServers: {
        '1kb-pos': {
          type: 'streamable-http',
          url: mcpEndpointUrl.value,
          headers: {
            Authorization: `Bearer ${token}`
          }
        }
      }
    },
    null,
    2
  )
})

const stdioConfigJson = computed(() => {
  const token = revealModal.created?.rawToken || '1kb_mcp_xxx'
  return JSON.stringify(
    {
      mcpServers: {
        '1kb-pos': {
          command: 'node',
          args: ['/绝对路径/mcp-bridge.mjs'],
          env: {
            ONEKB_MCP_URL: mcpEndpointUrl.value,
            ONEKB_MCP_TOKEN: token
          }
        }
      }
    },
    null,
    2
  )
})

async function submitCreate() {
  if (!createModal.name.trim()) {
    return message.error('请填写接入名称')
  }
  createModal.saving = true
  try {
    const res = await createMcpTokenApi({
      name: createModal.name.trim(),
      riskCap: isPlatform.value ? createModal.riskCap : 'read',
      dailyQuota: createModal.dailyQuota,
      expireDays: createModal.expireDays > 0 ? createModal.expireDays : null,
      webhookUrl: createModal.webhookUrl.trim() || undefined,
      webhookEvents: createModal.webhookUrl.trim() ? createModal.webhookEvents : []
    })
    createModal.open = false
    revealModal.created = res
    revealModal.tab = 'http'
    revealModal.open = true
    await load()
  } finally {
    createModal.saving = false
  }
}

// ---------- 吊销密钥 ----------
function confirmRevoke(row: McpTokenItemVO) {
  Modal.confirm({
    title: `吊销密钥 · ${row.name}`,
    content: '吊销后，使用该密钥连接的 Muse 或外部 Agent 将在下一秒立即失去全部访问权限，且不可恢复。',
    okText: '确认立即吊销',
    okType: 'danger',
    cancelText: '取消',
    async onOk() {
      await revokeMcpTokenApi(row.id)
      message.success('已吊销该接入密钥')
      await load()
    }
  })
}

// ---------- Webhook 主动推送配置 ----------
const webhookModal = reactive({
  open: false,
  saving: false,
  tokenId: 0,
  tokenName: '',
  webhookUrl: '',
  webhookEvents: [] as string[],
  rotateSecret: false,
  newSecret: ''
})

function openWebhook(row: McpTokenItemVO) {
  webhookModal.tokenId = row.id
  webhookModal.tokenName = row.name
  webhookModal.webhookUrl = row.webhookUrl || ''
  webhookModal.webhookEvents = [...(row.webhookEvents || [])]
  webhookModal.rotateSecret = false
  webhookModal.newSecret = ''
  webhookModal.open = true
}

async function submitWebhook() {
  webhookModal.saving = true
  try {
    const res = await updateMcpWebhookApi({
      id: webhookModal.tokenId,
      webhookUrl: webhookModal.webhookUrl.trim(),
      webhookEvents: webhookModal.webhookEvents,
      rotateSecret: webhookModal.rotateSecret
    })
    if (res.webhookSecret) {
      webhookModal.newSecret = res.webhookSecret
      message.success('推送配置已保存，请复制下方新生成的签名密钥')
    } else {
      message.success('推送配置已保存')
      webhookModal.open = false
    }
    await load()
  } finally {
    webhookModal.saving = false
  }
}

const testingId = ref<number | null>(null)
async function sendTestPing(row: McpTokenItemVO) {
  testingId.value = row.id
  try {
    const res = await testMcpWebhookApi(row.id)
    if (res.ok) {
      message.success(`测试推送成功（HTTP ${res.httpStatus}）`)
    } else {
      message.error(`推送未成功：${res.error || `HTTP ${res.httpStatus}`}`)
    }
  } finally {
    testingId.value = null
  }
}

onMounted(load)
</script>

<template>
  <div class="kb-page">
    <div class="kb-page-head">
      <div>
        <h1 class="kb-page-title hidden md:block">Agent / MCP 接入</h1>
        <p class="kb-page-sub !mt-0 md:!mt-1.5">
          为 Muse、微信机器人或桌面 Agent 签发独立可吊销密钥；写操作强制两步确认，全程写入操作审计。
        </p>
      </div>
      <div class="flex flex-wrap items-center gap-2.5">
        <a-button :loading="loading" @click="load">
          <template #icon><ReloadOutlined /></template>
          刷新
        </a-button>
        <a-button type="primary" @click="openCreate">
          <template #icon><PlusOutlined /></template>
          新建接入密钥
        </a-button>
      </div>
    </div>

    <!-- 关键摘要与连接地址 -->
    <section class="kb-metrics-ruler grid-cols-2 lg:grid-cols-4">
      <div class="kb-metric-item">
        <div class="kb-metric-label">有效接入密钥</div>
        <div class="kb-metric-val">{{ activeCount }}</div>
        <div class="kb-metric-sub">独立权限、随时可吊销</div>
      </div>
      <div class="kb-metric-item">
        <div class="kb-metric-label">主动汇报通道</div>
        <div class="kb-metric-val">{{ webhookCount }}</div>
        <div class="kb-metric-sub">已配 HTTPS 签名推送</div>
      </div>
      <div class="kb-metric-item col-span-2">
        <div class="kb-metric-label">MCP 远程网关地址（Streamable HTTP）</div>
        <div class="mt-2 flex flex-wrap items-center gap-2">
          <code class="kb-code-tag max-w-full truncate !py-1 !text-[13.5px]">{{ mcpEndpointUrl }}</code>
          <button type="button" class="kb-link-btn" @click="copyText(mcpEndpointUrl, '已复制 MCP 网关地址')">
            <CopyOutlined />
            <span>复制地址</span>
          </button>
          <a
            :href="bridgeDownloadUrl"
            download="mcp-bridge.mjs"
            class="kb-link-btn no-underline"
          >
            <DownloadOutlined />
            <span>下载本地 stdio 桥</span>
          </a>
        </div>
        <div class="kb-metric-sub">云端 Muse 直连上方 HTTPS 地址；仅支持本地命令的桌面端可下载 50 行零依赖桥接脚本。</div>
      </div>
    </section>

    <!-- 桌面端密钥台账 -->
    <div class="kb-ledger hidden md:block">
      <vxe-table :data="tokens" :loading="loading" border="none" show-overflow="tooltip">
        <vxe-column title="接入名称与密钥前缀" min-width="220">
          <template #default="{ row }">
            <div class="text-[15px] font-medium text-[var(--kb-text)]">{{ row.name }}</div>
            <div class="kb-num mt-0.5 text-[13px] text-[var(--kb-muted)]">{{ row.tokenPrefix }}</div>
          </template>
        </vxe-column>

        <vxe-column title="权限档位" width="215">
          <template #default="{ row }">
            <div class="text-[14px] text-[var(--kb-text-2)]">{{ RISK_LABEL[row.riskCap] || row.riskCap }}</div>
            <div class="kb-num mt-0.5 text-[13px] text-[var(--kb-muted)]">日配额 {{ row.dailyQuota }} 次</div>
          </template>
        </vxe-column>

        <vxe-column title="主动推送 Webhook" min-width="200">
          <template #default="{ row }">
            <div v-if="row.webhookUrl" class="kb-num truncate text-[13.5px] text-[var(--kb-text-2)]">
              {{ row.webhookUrl }}
            </div>
            <div v-else class="text-[13.5px] text-[var(--kb-muted)]">未配置（仅被动查账）</div>
            <div v-if="row.webhookEvents?.length" class="mt-0.5 text-[13px] text-[var(--kb-muted)]">
              已订阅 {{ row.webhookEvents.length }} 类事件
            </div>
          </template>
        </vxe-column>

        <vxe-column title="状态与最近使用" width="175">
          <template #default="{ row }">
            <div class="kb-status" :class="row.status === 1 ? 'is-muted' : 'is-crimson'">
              {{ row.status === 1 ? '启用中' : '已吊销' }}
            </div>
            <div class="kb-num mt-0.5 text-[13px] text-[var(--kb-muted)]">
              {{ row.lastUsedAt ? formatDateTime(row.lastUsedAt) : '尚未调用' }}
            </div>
          </template>
        </vxe-column>

        <vxe-column title="操作" width="255" align="right" :show-overflow="false">
          <template #default="{ row }">
            <div v-if="row.status === 1" class="inline-flex items-center justify-end gap-1">
              <button type="button" class="kb-link-btn" @click="openWebhook(row)">
                <SettingOutlined />
                <span>推送</span>
              </button>
              <button
                v-if="row.webhookUrl"
                type="button"
                class="kb-link-btn"
                :disabled="testingId === row.id"
                @click="sendTestPing(row)"
              >
                <SendOutlined />
                <span>测试</span>
              </button>
              <button type="button" class="kb-link-btn is-danger" @click="confirmRevoke(row)">
                <StopOutlined />
                <span>吊销</span>
              </button>
            </div>
            <span v-else class="text-[13.5px] text-[var(--kb-subtle)]">已失效</span>
          </template>
        </vxe-column>
      </vxe-table>
    </div>

    <!-- 手机端原生卡片 -->
    <a-spin :spinning="loading" class="md:hidden">
      <div v-if="tokens.length" class="kb-mobile-list md:hidden">
        <article v-for="row in tokens" :key="row.id" class="kb-mobile-card" :class="{ 'is-alert': row.status !== 1 }">
          <div class="flex items-start justify-between gap-2">
            <div class="min-w-0">
              <div class="truncate text-[16px] font-semibold">{{ row.name }}</div>
              <div class="kb-num mt-0.5 text-[13px] text-[var(--kb-muted)]">{{ row.tokenPrefix }}</div>
            </div>
            <span class="kb-status flex-none" :class="row.status === 1 ? 'is-muted' : 'is-crimson'">
              {{ row.status === 1 ? '启用' : '已吊销' }}
            </span>
          </div>
          <div class="my-3.5 space-y-1 border-y border-[var(--kb-border)] py-3 text-[13.5px] text-[var(--kb-muted)]">
            <div>权限：{{ RISK_LABEL[row.riskCap] || row.riskCap }}</div>
            <div class="kb-num">最近调用：{{ row.lastUsedAt ? formatDateTime(row.lastUsedAt) : '尚未调用' }}</div>
            <div v-if="row.webhookUrl" class="kb-num truncate">推送：{{ row.webhookUrl }}</div>
          </div>
          <div v-if="row.status === 1" class="flex gap-2">
            <button type="button" class="kb-btn-quiet !h-[40px] flex-1" @click="openWebhook(row)">推送设置</button>
            <a-button danger class="!h-[40px]" @click="confirmRevoke(row)">吊销</a-button>
          </div>
        </article>
      </div>
      <div v-else-if="!loading" class="py-12 text-center text-[14px] text-[var(--kb-muted)] md:hidden">
        还没有签发接入密钥，点右上角「新建接入密钥」给 Muse 生成一把即可连接。
      </div>
    </a-spin>

    <!-- 弹窗 1：新建密钥 -->
    <a-modal
      v-model:open="createModal.open"
      title="新建 Agent / MCP 接入密钥"
      :confirm-loading="createModal.saving"
      ok-text="生成密钥与 Muse 配置"
      @ok="submitCreate"
    >
      <div class="space-y-4 py-1">
        <div>
          <label class="kb-field-label">接入名称（如：Muse 私人助手）</label>
          <a-input v-model:value="createModal.name" maxlength="64" placeholder="便于区分不同 Agent 或设备" />
        </div>

        <div v-if="isPlatform">
          <label class="kb-field-label">允许操作的最高风险档位（所有写操作均强制二步确认）</label>
          <a-select
            v-model:value="createModal.riskCap"
            style="width: 100%"
            :options="[
              { value: 'read', label: '仅只读查账与风控汇报（最保守推荐）' },
              { value: 'medium', label: '允许开关门店模块、调整手续费率（二步确认）' },
              { value: 'high', label: '允许门店软冻结与解冻（二步确认）' },
              { value: 'critical', label: '全能力含孤儿单原路退回（2 分钟二步确认）' }
            ]"
          />
        </div>

        <div class="grid grid-cols-2 gap-3">
          <div>
            <label class="kb-field-label">单日调用限额</label>
            <a-input-number v-model:value="createModal.dailyQuota" :min="10" :max="20000" style="width: 100%" />
          </div>
          <div>
            <label class="kb-field-label">有效天数（0 = 长期）</label>
            <a-input-number v-model:value="createModal.expireDays" :min="0" :max="3650" style="width: 100%" />
          </div>
        </div>

        <div>
          <label class="kb-field-label">主动汇报 HTTPS Webhook 地址（可选，不填也能随时问 Muse 查账）</label>
          <a-input
            v-model:value="createModal.webhookUrl"
            placeholder="https://your-muse-webhook.example.com/1kb"
          />
        </div>

        <div v-if="createModal.webhookUrl.trim()">
          <label class="kb-field-label">订阅主动推送事件</label>
          <a-checkbox-group v-model:value="createModal.webhookEvents" class="flex flex-col gap-2">
            <a-checkbox v-for="opt in EVENT_OPTIONS" :key="opt.value" :value="opt.value">
              {{ opt.label }}
            </a-checkbox>
          </a-checkbox-group>
        </div>
      </div>
    </a-modal>

    <!-- 弹窗 2：一次性密钥展示 + Muse 即粘即用配置 -->
    <a-modal
      v-model:open="revealModal.open"
      title="密钥已生成 · 请立即复制给 Muse"
      width="min(620px, 95vw)"
      :footer="null"
    >
      <div v-if="revealModal.created" class="space-y-5 py-1">
        <div class="rounded-md border border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] px-4 py-3 text-[13.5px] text-[var(--kb-crimson-text)]">
          原始密钥仅展示这一次，关闭后无法再次查看；如遗忘可吊销后重新生成。
        </div>

        <div>
          <label class="kb-field-label">专属接入密钥（Bearer Token）</label>
          <div class="flex items-center gap-2">
            <a-input :value="revealModal.created.rawToken" readonly class="kb-num" />
            <button
              type="button"
              class="kb-btn-quiet"
              @click="copyText(revealModal.created.rawToken, '已复制密钥')"
            >
              <CopyOutlined />
              <span>复制</span>
            </button>
          </div>
        </div>

        <div v-if="revealModal.created.webhookSecret">
          <label class="kb-field-label">Webhook HMAC-SHA256 验签密钥（仅展示一次）</label>
          <div class="flex items-center gap-2">
            <a-input :value="revealModal.created.webhookSecret" readonly class="kb-num" />
            <button
              type="button"
              class="kb-btn-quiet"
              @click="copyText(revealModal.created.webhookSecret!, '已复制签名密钥')"
            >
              <CopyOutlined />
              <span>复制</span>
            </button>
          </div>
        </div>

        <div>
          <div class="mb-2.5 flex items-center justify-between">
            <div class="kb-seg-group">
              <button
                type="button"
                class="kb-seg-btn"
                :class="{ 'is-active': revealModal.tab === 'http' }"
                @click="revealModal.tab = 'http'"
              >
                远程直连（推荐）
              </button>
              <button
                type="button"
                class="kb-seg-btn"
                :class="{ 'is-active': revealModal.tab === 'stdio' }"
                @click="revealModal.tab = 'stdio'"
              >
                本地 stdio 桥接
              </button>
            </div>
            <button
              type="button"
              class="kb-link-btn is-primary"
              @click="copyText(revealModal.tab === 'http' ? remoteConfigJson : stdioConfigJson, '已复制 MCP 配置 JSON')"
            >
              <CopyOutlined />
              <span>复制配置</span>
            </button>
          </div>
          <pre
            class="kb-num m-0 overflow-x-auto rounded-lg border border-[var(--kb-border)] bg-[var(--kb-bg)] p-4 text-[13px] leading-relaxed text-[var(--kb-text-2)]"
          >{{ revealModal.tab === 'http' ? remoteConfigJson : stdioConfigJson }}</pre>
        </div>

        <div class="flex justify-end pt-1">
          <a-button type="primary" @click="revealModal.open = false">我已妥善保存</a-button>
        </div>
      </div>
    </a-modal>

    <!-- 弹窗 3：Webhook 主动推送设置 -->
    <a-modal
      v-model:open="webhookModal.open"
      :title="`主动推送设置 · ${webhookModal.tokenName}`"
      :confirm-loading="webhookModal.saving"
      @ok="submitWebhook"
    >
      <div class="space-y-4 py-1">
        <div>
          <label class="kb-field-label">HTTPS 回调地址（留空则关闭主动推送）</label>
          <a-input v-model:value="webhookModal.webhookUrl" placeholder="https://..." allow-clear />
        </div>
        <div>
          <label class="kb-field-label">推送事件订阅</label>
          <a-checkbox-group v-model:value="webhookModal.webhookEvents" class="flex flex-col gap-2">
            <a-checkbox v-for="opt in EVENT_OPTIONS" :key="opt.value" :value="opt.value">
              {{ opt.label }}
            </a-checkbox>
          </a-checkbox-group>
        </div>
        <a-checkbox v-model:checked="webhookModal.rotateSecret">轮换新的 HMAC 验签密钥</a-checkbox>
        <div
          v-if="webhookModal.newSecret"
          class="rounded-md border border-[var(--kb-border-strong)] bg-[var(--kb-elevated)] p-3 text-[13px]"
        >
          <div class="mb-1.5 text-[var(--kb-muted)]">新签名密钥（仅显示一次）：</div>
          <div class="flex items-center gap-2">
            <code class="kb-num flex-1 break-all text-[var(--kb-text)]">{{ webhookModal.newSecret }}</code>
            <button type="button" class="kb-link-btn" @click="copyText(webhookModal.newSecret, '已复制签名密钥')">复制</button>
          </div>
        </div>
      </div>
    </a-modal>
  </div>
</template>
