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
  }>(),
  {
    symbol: true,
    trimZero: false,
    danger: false,
    muted: false
  }
)

const text = computed(() => formatYuan(props.fen, { symbol: props.symbol, trimZero: props.trimZero }))
</script>

<template>
  <span
    class="kb-num"
    :class="{
      'text-[var(--kb-crimson)]': danger || (fen != null && fen < 0),
      'text-[var(--kb-muted)]': muted
    }"
  >
    {{ text }}
  </span>
</template>
