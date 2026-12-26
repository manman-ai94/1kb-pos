<script setup lang="ts">
/**
 * 右侧 25% 可折叠「AI 经营副驾」抽屉（预留二期 MCP 插件扩展槽）
 * 严格只读查账，零写库；Slice 3 将完整打通 /bar/ai/brief 与 /bar/ai/ask。
 */
import { CloseOutlined, RobotOutlined } from '@ant-design/icons-vue'

defineProps<{
  open: boolean
}>()

const emit = defineEmits<{
  (e: 'close'): void
}>()
</script>

<template>
  <aside
    v-show="open"
    class="kb-no-print flex h-full w-[360px] max-w-[28vw] min-w-[300px] flex-none flex-col border-l border-[var(--kb-border)] bg-[var(--kb-surface)]"
  >
    <div class="flex h-12 items-center justify-between border-b border-[var(--kb-border)] px-4">
      <div class="flex items-center gap-2 font-medium text-[var(--kb-text)]">
        <RobotOutlined class="text-[var(--kb-crimson)]" />
        <span>AI 经营副驾</span>
        <span class="kb-badge text-[11px]">只读查账</span>
      </div>
      <a-button type="text" size="small" aria-label="收起 AI 副驾" @click="emit('close')">
        <template #icon><CloseOutlined /></template>
      </a-button>
    </div>
    <div class="flex-1 overflow-auto p-4 text-[var(--kb-muted)]">
      AI 经营简报与口语问数模块就绪中。
    </div>
  </aside>
</template>
