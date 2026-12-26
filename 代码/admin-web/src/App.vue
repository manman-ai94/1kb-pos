<script setup lang="ts">
import zhCN from 'ant-design-vue/es/locale/zh_CN'
import dayjs from 'dayjs'
import 'dayjs/locale/zh-cn'
import { useThemeStore } from '@/stores/theme'

dayjs.locale('zh-cn')
const themeStore = useThemeStore()
</script>

<template>
  <a-config-provider :locale="zhCN" :theme="themeStore.antdThemeConfig">
    <router-view />
  </a-config-provider>
</template>
