<script setup lang="ts">
import { ref, watch } from 'vue'
import { CloseOutlined, ReloadOutlined, RobotOutlined, SendOutlined } from '@ant-design/icons-vue'
import { askAiLedgerApi, getAiBriefApi, type AiAskResp, type AiBriefResp } from '@/api/shop'
import { errorText } from '@/api/http'
import { formatYuan } from '@/utils/money'
import { useAuthStore } from '@/stores/auth'

export interface McpPluginSlotItem {
  id: string
  title: string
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
const brief = ref<AiBriefResp | null>(null)
const briefError = ref('')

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

const reservedPlugins: McpPluginSlotItem[] = [
  { id: 'mcp-tax-bridge', title: '财税票据回单比对', summary: '预留对接电子发票、银企直连回单与月度凭证核对' },
  { id: 'mcp-supply-copilot', title: '酒商补货与比价建议', summary: '结合近 14 日酒水消耗自动拟定安全库存补采单' }
]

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
  return [item.title, item.text].filter(Boolean).join('：')
}

async function sendQuestion(preset?: string) {
  const q = (preset ?? question.value).trim()
  if (!q || asking.value) return
  if (!preset) question.value = ''
  messages.value.push({ id: msgSeq++, role: 'user', text: q })
  asking.value = true
  try {
    const res: AiAskResp = await askAiLedgerApi(q)
    const metaParts: string[] = []
    if (res.range?.label) metaParts.push(res.range.label)
    if (res.amount != null) metaParts.push(`金额 ${formatYuan(res.amount)}`)
    if (res.count != null) metaParts.push(`笔数 ${res.count}`)
    messages.value.push({
      id: msgSeq++,
      role: 'assistant',
      text: res.answer || '已查询账本，暂无匹配指标。',
      meta: metaParts.join(' · ') || undefined,
      unit: res.unit,
      rows: Array.isArray(res.rows) ? res.rows.slice(0, 6) : undefined
    })
  } catch (err) {
    messages.value.push({
      id: msgSeq++,
      role: 'assistant',
      text: errorText(err, '查询失败，请确认门店已开通 AI 经营副驾模块')
    })
  } finally {
    asking.value = false
  }
}
</script>

<template>
  <aside
    v-show="open"
    class="kb-no-print fixed inset-y-0 right-0 z-40 flex h-full w-[90vw] max-w-[400px] flex-none flex-col border-l border-[var(--kb-border)] bg-[var(--kb-surface)] shadow-2xl md:static md:w-[390px] md:max-w-[28vw] md:min-w-[330px] md:shadow-none"
  >
    <!-- 顶栏 -->
    <div class="flex h-14 flex-none items-center justify-between border-b border-[var(--kb-border)] px-5">
      <div class="flex items-center gap-2.5 text-[15px] font-semibold text-[var(--kb-text)]">
        <RobotOutlined class="text-[var(--kb-crimson-text)]" />
        <span>AI 经营副驾</span>
        <span class="text-[13px] font-normal text-[var(--kb-muted)]">只读查账</span>
      </div>
      <div class="flex items-center gap-1">
        <button
          type="button"
          class="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-md border-0 bg-transparent text-[var(--kb-muted)] transition hover:bg-[var(--kb-elevated)] hover:text-[var(--kb-text)]"
          title="刷新经营简报"
          @click="loadBrief"
        >
          <ReloadOutlined :spin="loadingBrief" />
        </button>
        <button
          type="button"
          aria-label="收起 AI 副驾"
          class="inline-flex h-8 w-8 cursor-pointer items-center justify-center rounded-md border-0 bg-transparent text-[var(--kb-muted)] transition hover:bg-[var(--kb-elevated)] hover:text-[var(--kb-text)]"
          @click="emit('close')"
        >
          <CloseOutlined />
        </button>
      </div>
    </div>

    <!-- 主内容滚动区 -->
    <div class="flex-1 space-y-6 overflow-y-auto px-5 py-5 text-[14px]">
      <!-- 漏水体检简报 -->
      <section>
        <div class="mb-3 flex items-center justify-between">
          <div class="text-[15px] font-semibold text-[var(--kb-text)]">
            今日经营简报
            <span v-if="brief?.bizDate" class="kb-num ml-1.5 text-[13px] font-normal text-[var(--kb-muted)]">{{ brief.bizDate }}</span>
          </div>
          <span v-if="brief" class="text-[13px]" :class="brief.shiftOpen ? 'text-[var(--kb-text-2)]' : 'text-[var(--kb-muted)]'">
            {{ brief.shiftOpen ? '营业中' : '未开班' }}
          </span>
        </div>

        <div v-if="loadingBrief" class="py-5 text-center text-[13.5px] text-[var(--kb-muted)]">正在汇总本店实时账本…</div>
        <div v-else-if="briefError" class="rounded-md border border-[var(--kb-border)] bg-[var(--kb-bg)] p-3.5 text-[13.5px] text-[var(--kb-muted)]">
          {{ briefError }}
        </div>
        <template v-else-if="brief">
          <div class="grid grid-cols-2 border-y border-[var(--kb-border)]">
            <div class="py-3.5 pr-3">
              <div class="text-[13px] text-[var(--kb-muted)]">今日退单</div>
              <div
                class="kb-display-num mt-1 text-[20px] font-medium"
                :class="(brief.leaks?.voids?.amount || 0) > 0 ? 'text-[var(--kb-crimson-text)]' : 'text-[var(--kb-text)]'"
              >
                {{ formatYuan(brief.leaks?.voids?.amount || 0) }}
              </div>
              <div class="kb-num mt-1 text-[13px] text-[var(--kb-muted)]">
                {{ brief.leaks?.voids?.count || 0 }} 笔 / 作废 {{ brief.leaks?.voids?.canceledOrders || 0 }}
              </div>
            </div>
            <div class="border-l border-[var(--kb-border)] py-3.5 pl-3.5">
              <div class="text-[13px] text-[var(--kb-muted)]">今日手动赠酒</div>
              <div class="kb-display-num mt-1 text-[20px] font-medium text-[var(--kb-text)]">
                {{ formatYuan(brief.leaks?.gifts?.usedAmount || 0) }}
              </div>
              <div class="kb-num mt-1 text-[13px] text-[var(--kb-muted)]">
                免低消 {{ brief.leaks?.waivedMinSpend?.count || 0 }} 桌
              </div>
            </div>
            <div class="border-t border-[var(--kb-border)] py-3.5 pr-3">
              <div class="text-[13px] text-[var(--kb-muted)]">在座未结 / 待验盲盘</div>
              <div class="kb-display-num mt-1 text-[20px] font-medium text-[var(--kb-text)]">
                {{ brief.todos?.unpaidTables?.count || 0 }} /
                <span :class="(brief.todos?.shiftsToVerify?.count || 0) > 0 ? 'text-[var(--kb-crimson-text)]' : ''">
                  {{ brief.todos?.shiftsToVerify?.count || 0 }}
                </span>
              </div>
              <div class="kb-num mt-1 text-[13px] text-[var(--kb-muted)]">
                挂起超时 {{ brief.leaks?.heldOver20m?.count || 0 }} 桌
              </div>
            </div>
            <div class="border-t border-l border-[var(--kb-border)] py-3.5 pl-3.5">
              <div class="text-[13px] text-[var(--kb-muted)]">签单待回 / 存酒唤醒</div>
              <div class="kb-display-num mt-1 text-[20px] font-medium text-[var(--kb-text)]">
                {{ brief.todos?.creditUnpaid?.count || 0 }} / {{ brief.todos?.wineWake?.count || 0 }}
              </div>
              <div class="mt-1 text-[13px] text-[var(--kb-muted)]">实时账本口径</div>
            </div>
          </div>

          <div v-if="brief.conclusions?.length" class="mt-3.5 space-y-1.5">
            <div
              v-for="(c, idx) in brief.conclusions.slice(0, 4)"
              :key="idx"
              class="text-[13.5px] leading-relaxed text-[var(--kb-text-2)]"
            >
              — {{ conclusionText(c) }}
            </div>
          </div>
        </template>
      </section>

      <!-- 口语问账本 -->
      <section class="border-t border-[var(--kb-border)] pt-5">
        <div class="mb-3 text-[15px] font-semibold text-[var(--kb-text)]">口语问账本</div>
        <div class="mb-3.5 flex flex-wrap gap-2">
          <button
            v-for="q in quickQuestions"
            :key="q"
            type="button"
            class="cursor-pointer rounded-md border border-[var(--kb-border)] bg-[var(--kb-bg)] px-3 py-1.5 text-[13px] text-[var(--kb-text-2)] transition hover:border-[var(--kb-border-strong)] hover:text-[var(--kb-text)]"
            @click="sendQuestion(q)"
          >
            {{ q }}
          </button>
        </div>

        <div v-if="messages.length" class="mb-3.5 max-h-[260px] space-y-2.5 overflow-y-auto pr-1">
          <div
            v-for="m in messages"
            :key="m.id"
            class="rounded-lg px-3.5 py-2.5 text-[14px] leading-relaxed"
            :class="
              m.role === 'user'
                ? 'ml-6 border border-[var(--kb-crimson-border)] bg-[var(--kb-crimson-soft)] text-[var(--kb-text)]'
                : 'mr-2 border border-[var(--kb-border)] bg-[var(--kb-bg)] text-[var(--kb-text-2)]'
            "
          >
            <div>{{ m.text }}</div>
            <div v-if="m.meta" class="kb-num mt-1.5 text-[13px] text-[var(--kb-muted)]">{{ m.meta }}</div>
            <div v-if="m.rows?.length" class="mt-2 space-y-1 border-t border-[var(--kb-border)] pt-2 text-[13px]">
              <div v-for="(row, rIdx) in m.rows" :key="rIdx" class="flex items-center justify-between gap-2 text-[var(--kb-muted)]">
                <span class="truncate">{{ row.label }}</span>
                <span class="kb-num flex-none text-[var(--kb-text)]">
                  {{ m.unit === 'fen' ? formatYuan(row.value) : row.value }}
                </span>
              </div>
            </div>
          </div>
        </div>
        <div v-else class="mb-3.5 text-[13.5px] text-[var(--kb-muted)]">
          直接点上方常用问题，或输入如「今天谁卖得最多」「本周实收多少」。
        </div>

        <div class="flex gap-2">
          <a-input
            v-model:value="question"
            :maxlength="100"
            placeholder="例如：今晚微信收了多少？"
            @press-enter="sendQuestion()"
          />
          <a-button type="primary" :loading="asking" @click="sendQuestion()">
            <template #icon><SendOutlined /></template>
          </a-button>
        </div>
      </section>

      <!-- 二期插件扩展槽位（保留 slot 扩展架构，去 AI 模板文案） -->
      <section class="border-t border-[var(--kb-border)] pt-5">
        <div class="mb-3 flex items-center justify-between">
          <span class="text-[14px] font-medium text-[var(--kb-text-2)]">后续扩展能力</span>
          <span class="text-[13px] text-[var(--kb-muted)]">即将上线</span>
        </div>
        <slot name="mcp-plugins" :plugins="reservedPlugins">
          <div class="divide-y divide-[var(--kb-border)]">
            <div v-for="pl in reservedPlugins" :key="pl.id" class="py-2.5 first:pt-0 last:pb-0">
              <div class="text-[14px] font-medium text-[var(--kb-text)]">{{ pl.title }}</div>
              <div class="mt-0.5 text-[13px] text-[var(--kb-muted)]">{{ pl.summary }}</div>
            </div>
          </div>
        </slot>
      </section>
    </div>
  </aside>
</template>
