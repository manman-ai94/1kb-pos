<!-- 从右边滑出的表单面板：新增、编辑都用它 -->
<script setup lang="ts">
defineProps<{ modelValue: boolean; title: string; sub?: string }>()
const emit = defineEmits<{ (e: 'update:modelValue', v: boolean): void }>()
const close = () => emit('update:modelValue', false)
</script>

<template>
  <Transition name="mask">
    <div v-if="modelValue" class="sheet-mask" @click="close"></div>
  </Transition>
  <Transition name="sheet">
    <section v-if="modelValue" class="sheet card" role="dialog" :aria-label="title">
      <div class="sheet-head">
        <span class="sheet-title">{{ title }}</span>
        <span v-if="sub" class="mute">{{ sub }}</span>
        <button type="button" class="sheet-close tap" aria-label="关闭" @click="close">✕</button>
      </div>
      <div class="sheet-body"><slot></slot></div>
      <div class="sheet-foot"><slot name="foot"></slot></div>
    </section>
  </Transition>
</template>
