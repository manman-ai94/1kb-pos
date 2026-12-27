<script setup lang="ts">
import { computed } from 'vue'
import { formatYuan } from '@/utils/money'

const props = withDefaults(
  defineProps<{
    fen: number | null | undefined
    symbol?: boolean
    trimZero?: boolean
    danger?: boolean
    muted?: boolean
    display?: boolean
  }>(),
  {
    symbol: true,
    trimZero: false,
    danger: false,
    muted: false,
    display: false
  }
)

const text = computed(() => formatYuan(props.fen, { symbol: props.symbol, trimZero: props.trimZero }))
</script>

<template>
  <span
    :class="[
      display ? 'kb-display-num' : 'kb-num',
      {
        'text-[var(--kb-crimson-text)]': danger || (fen != null && fen < 0),
        'text-[var(--kb-muted)]': muted
      }
    ]"
  >
    {{ text }}
  </span>
</template>
