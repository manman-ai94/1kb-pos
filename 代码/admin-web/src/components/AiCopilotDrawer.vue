<script setup lang="ts">
/**
 * 右侧 25% 可折叠「AI 经营副驾」抽屉（预留二期 MCP 插件扩展槽）
 * - 严格只读查账零写库：直连 GET /bar/ai/brief（隐形漏水体检与待办）与 POST /bar/ai/ask（口语问账本）
 * - 顶栏一键收起彻底隐藏并持久化状态，不干扰老派财务看表
 * - 底部预留 McpPluginSlot 扩展架构，二期无缝接入外部插件卡片
 */
import { computed, ref, watch } from 'vue'
import {
  ApiOutlined,
  CloseOutlined,
  ReloadOutlined,
  RobotOutlined,
  SendOutlined
} from '@ant-design/icons-vue'
import { askAiLedgerApi, getAiBriefApi, type AiAskResp, type AiBriefResp } from '@/api/shop'
import { errorText } from '@/api/http'
import { formatYuan } from '@/utils/money'
import { useAuthStore } from '@/stores/auth'

/** 二期 MCP 插件卡片协议（预留槽位接口） */
export interface McpPluginCardSpec {
  id: string
  title: string
  provider: string
  status: 'reserved' | 'connected'
  summary: string
}

const props = defineProps<{
  open: boolean
}>()

const emit = defineEmits<{
  (e: 'close'): void
}>()

const auth = useAuthStore()
const loadingBrief = ref(false)
const briefError = ref('')
const brief = ref<AiBriefResp | null>(null)

const question = ref('')
const asking = ref(false)

interface ChatMsg {
  id: number
  role: 'user' | 'assistant'
  text: string
  meta?: string
  unit?: string | null
  rows?: Array<{ label: string; value: number }>
}

const messages = ref<ChatMsg[]>([])
let msgSeq = 1

const quickQuestions = [
  '今晚实收多少',
  '今晚退单多少',
  '今晚赠酒多少',
  '今天谁业绩第一',
  '还有几桌没结账',
  '签单没回款有多少'
]

/** 二期生态预留槽位清单（当前仅作架构占位，不发起任何外部请求） */
const reservedPlugins = computed<McpPluginCardSpec[]>(() => [
  {
    id: 'mcp-tax-bridge',
    title: '财税票据 MCP 卡片槽',
    provider: 'Phase-2 Extension Slot',
    status: 'reserved',
    summary: '预留对接电子发票、银企直连回单与月度凭证自动比对。'
  },
  {
    id: 'mcp-supply-copilot',
    title: '酒商补货与比价 MCP 槽',
    provider: 'Phase-2 Extension Slot',
    status: 'reserved',
    summary: '预留对接安全库存缺口预测与供应商一键询价单。'
  }
])

async function loadBrief() {
  if (!props.open) return
  loadingBrief.value = true
  briefError.value = ''
  try {
    brief.value = await getAiBriefApi()
  } catch (err) {
    brief.value = null
    briefError.value = errorText(err, '当前门店未开通 AI 副驾模块或无看营业数权限')
  } finally {
    loadingBrief.value = false
  }
}

watch(
  () => auth.me?.shopId,
  () => {
    // P2-1：平台巡检切换门店时立刻清空上一家店的问答与简报，杜绝跨店串话
    messages.value = []
    brief.value = null
    briefError.value = ''
    if (props.open) {
      loadBrief()
    }
  }
)

watch(
  () => props.open,
  (isOpen) => {
    if (isOpen && !brief.value && !loadingBrief.value) {
      loadBrief()
    }
  },
  { immediate: true }
)

function conclusionText(item: { title?: string; text?: string } | string): string {
  if (typeof item === 'string') return item
  return [item.title, item.text].filter(Boolean).join(' · ')
}

async function sendQuestion(raw?: string) {
  const q = (raw ?? question.value).trim()
  if (!q || asking.value) return
  question.value = ''
  messages.value.push({ id: msgSeq++, role: 'user', text: q })
  asking.value = true
  try {
    const res: AiAskResp = await askAiLedgerApi(q)
    const reply = res.answer || '已查询账本，暂无匹配指标。'
    const metaParts: string[] = []
    if (res.range?.label) {
      metaParts.push(res.range.label)
    }
    if (res.amount != null) {
      metaParts.push(`金额：${formatYuan(res.amount)}`)
    }
    if (res.count != null) {
      metaParts.push(`笔/份数：${res.count}`)
    }
    messages.value.push({
      id: msgSeq++,
      role: 'assistant',
      text: reply,
      meta: metaParts.join(' · ') || undefined,
      unit: res.unit,
      rows: Array.isArray(res.rows) ? res.rows.slice(0, 6) : undefined
    })
  } catch (err) {
    messages.value.push({
      id: msgSeq++,
      role: 'assistant',
      text: errorText(err, '查询失败：请确认门店已开通 AI 经营副驾模块')
    })
  } finally {
    asking.value = false
  }
}
</script>

<template>
  <aside
    v-show="open"
    class="kb-no-print fixed inset-y-0 right-0 z-40 flex h-full w-[88vw] max-w-[380px] flex-none flex-col border-l border-[var(--kb-border)] bg-[var(--kb-surface)] shadow-2xl md:static md:w-[380px] md:max-w-[26vw] md:min-w-[310px] md:shadow-none"
  >
    <!-- 顶栏 -->
    <div class="flex h-12 flex-none items-center justify-between border-b border-[var(--kb-border)] px-4">
      <div class="flex items-center gap-2 font-medium text-[var(--kb-text)]">
        <RobotOutlined class="text-[var(--kb-crimson)]" />
        <span>AI 经营副驾</span>
        <span class="kb-badge text-[11px]">只读 · 零写库</span>
      </div>
      <div class="flex items-center gap-1">
        <a-button type="text" size="small" :loading="loadingBrief" title="刷新经营简报" @click="loadBrief">
          <template #icon><ReloadOutlined /></template>
        </a-button>
        <a-button type="text" size="small" aria-label="收起 AI 副驾" @click="emit('close')">
          <template #icon><CloseOutlined /></template>
        </a-button>
      </div>
    </div>

    <!-- 主内容滚动区 -->
    <div class="flex-1 space-y-4 overflow-y-auto p-3.5 text-[12px]">
      <!-- 漏水体检与待办简报 -->
      <section class="rounded-lg border border-[var(--kb-border)] bg-[var(--kb-elevated)] p-3">
        <div class="mb-2 flex items-center justify-between">
          <span class="font-semibold text-[var(--kb-text)]">
            今日漏水体检
            <span v-if="brief?.bizDate" class="kb-num ml-1 font-normal text-[var(--kb-muted)]">{{ brief.bizDate }}</span>
          </span>
          <span v-if="brief" class="kb-badge" :class="brief.shiftOpen ? '' : 'text-[var(--kb-muted)]'">
            {{ brief.shiftOpen ? '营业班次进行中' : '当前未开班' }}
          </span>
        </div>

        <div v-if="loadingBrief" class="py-4 text-center text-[var(--kb-muted)]">正在实时汇总本店账本…</div>
        <div v-else-if="briefError" class="rounded border border-[var(--kb-border)] bg-[var(--kb-surface)] p-2.5 text-[var(--kb-muted)]">
          {{ briefError }}
        </div>
        <template v-else-if="brief">
          <div class="grid grid-cols-2 gap-2">
            <div class="rounded border border-[var(--kb-border)] bg-[var(--kb-surface)] p-2">
              <div class="text-[11px] text-[var(--kb-muted)]">今日退单</div>
              <div class="kb-num mt-0.5 text-[14px] font-semibold" :class="(brief.leaks?.voids?.amount || 0) > 0 ? 'text-[var(--kb-crimson)]' : ''">
                {{ formatYuan(brief.leaks?.voids?.amount || 0) }}
              </div>
              <div class="text-[11px] text-[var(--kb-muted)]">
                {{ brief.leaks?.voids?.count || 0 }} 笔 / 整单作废 {{ brief.leaks?.voids?.canceledOrders || 0 }}
              </div>
            </div>
            <div class="rounded border border-[var(--kb-border)] bg-[var(--kb-surface)] p-2">
              <div class="text-[11px] text-[var(--kb-muted)]">今日手动赠酒</div>
              <div class="kb-num mt-0.5 text-[14px] font-semibold">
                {{ formatYuan(brief.leaks?.gifts?.usedAmount || 0) }}
              </div>
              <div class="text-[11px] text-[var(--kb-muted)]">
                免低消 {{ brief.leaks?.waivedMinSpend?.count || 0 }} 桌 · 改方式 {{ brief.leaks?.payMethodChanges?.count || 0 }} 次
              </div>
            </div>
            <div class="rounded border border-[var(--kb-border)] bg-[var(--kb-surface)] p-2">
              <div class="text-[11px] text-[var(--kb-muted)]">在座未结 / 待验收盲盘</div>
              <div class="kb-num mt-0.5 text-[14px] font-semibold">
                {{ brief.todos?.unpaidTables?.count || 0 }} 桌 /
                <span :class="(brief.todos?.shiftsToVerify?.count || 0) > 0 ? 'text-[var(--kb-crimson)]' : ''">
                  {{ brief.todos?.shiftsToVerify?.count || 0 }} 班
                </span>
              </div>
              <div class="text-[11px] text-[var(--kb-muted)]">
                挂起超时 {{ brief.leaks?.heldOver20m?.count || 0 }} · 空坐 {{ brief.leaks?.idleTables?.count || 0 }}
              </div>
            </div>
            <div class="rounded border border-[var(--kb-border)] bg-[var(--kb-surface)] p-2">
              <div class="text-[11px] text-[var(--kb-muted)]">签单待回 / 存酒唤醒</div>
              <div class="kb-num mt-0.5 text-[14px] font-semibold">
                {{ brief.todos?.creditUnpaid?.count || 0 }} 笔 / {{ brief.todos?.wineWake?.count || 0 }} 客
              </div>
              <div class="text-[11px] text-[var(--kb-muted)]">全部取自本店实时账本</div>
            </div>
          </div>

          <div v-if="brief.conclusions?.length" class="mt-2.5 space-y-1 border-t border-[var(--kb-border)] pt-2">
            <div
              v-for="(c, idx) in brief.conclusions.slice(0, 4)"
              :key="idx"
              class="text-[11px] leading-relaxed text-[var(--kb-text-2)]"
            >
              • {{ conclusionText(c) }}
            </div>
          </div>
        </template>
      </section>

      <!-- 口语问账本 -->
      <section class="rounded-lg border border-[var(--kb-border)] bg-[var(--kb-elevated)] p-3">
        <div class="mb-2 font-semibold text-[var(--kb-text)]">口语问账本（严格只读）</div>
        <div class="mb-2.5 flex flex-wrap gap-1.5">
          <button
            v-for="q in quickQuestions"
            :key="q"
            type="button"
            class="cursor-pointer rounded border border-[var(--kb-border)] bg-[var(--kb-surface)] px-2 py-1 text-[11px] text-[var(--kb-text-2)] transition hover:border-[var(--kb-crimson-border)] hover:text-[var(--kb-text)]"
            @click="sendQuestion(q)"
          >
            {{ q }}
          </button>
        </div>

        <div v-if="messages.length" class="mb-2.5 max-h-[220px] space-y-2 overflow-y-auto pr-1">
          <div
            v-for="m in messages"
            :key="m.id"
            class="rounded-md px-2.5 py-2 text-[12px] leading-relaxed"
            :class="
              m.role === 'user'
                ? 'ml-6 border border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] text-[var(--kb-text)]'
                : 'mr-3 border border-[var(--kb-border)] bg-[var(--kb-surface)] text-[var(--kb-text-2)]'
            "
          >
            <div>{{ m.text }}</div>
            <div v-if="m.meta" class="kb-num mt-1 text-[11px] text-[var(--kb-muted)]">{{ m.meta }}</div>
            <div v-if="m.rows?.length" class="mt-1.5 space-y-1 border-t border-[var(--kb-border)] pt-1.5 text-[11px]">
              <div v-for="(row, rIdx) in m.rows" :key="rIdx" class="flex items-center justify-between gap-2 text-[var(--kb-muted)]">
                <span class="truncate">{{ row.label }}</span>
                <span class="kb-num flex-none text-[var(--kb-text-2)]">
                  {{ m.unit === 'fen' ? formatYuan(row.value) : row.value }}
                </span>
              </div>
            </div>
          </div>
        </div>
        <div v-else class="mb-2.5 text-[11px] text-[var(--kb-muted)]">
          直接点上方常用问题，或输入如「今天谁卖得最多」「本周实收多少」。
        </div>

        <div class="flex gap-1.5">
          <a-input
            v-model:value="question"
            size="small"
            :maxlength="100"
            placeholder="口语问账本，例如：今晚微信收了多少？"
            @press-enter="sendQuestion()"
          />
          <a-button type="primary" size="small" :loading="asking" @click="sendQuestion()">
            <template #icon><SendOutlined /></template>
          </a-button>
        </div>
      </section>

      <!-- 二期 MCP 插件卡片扩展槽位（20% 疯狂生态预留） -->
      <section class="rounded-lg border border-dashed border-[var(--kb-border-strong)] bg-[var(--kb-bg)] p-3">
        <div class="mb-2 flex items-center justify-between">
          <span class="flex items-center gap-1.5 text-[11px] font-semibold uppercase tracking-wider text-[var(--kb-muted)]">
            <ApiOutlined />
            <span>MCP 插件生态扩展槽</span>
          </span>
          <span class="kb-badge text-[10px]">Slot Ready</span>
        </div>
        <slot name="mcp-plugins" :plugins="reservedPlugins">
          <div class="space-y-2">
            <div
              v-for="pl in reservedPlugins"
              :key="pl.id"
              class="rounded border border-[var(--kb-border)] bg-[var(--kb-surface)] p-2.5"
            >
              <div class="flex items-center justify-between text-[12px] font-medium text-[var(--kb-text)]">
                <span>{{ pl.title }}</span>
                <span class="text-[10px] text-[var(--kb-muted)]">二期挂载</span>
              </div>
              <div class="mt-1 text-[11px] text-[var(--kb-muted)]">{{ pl.summary }}</div>
            </div>
          </div>
        </slot>
      </section>
    </div>
  </aside>
</template>
