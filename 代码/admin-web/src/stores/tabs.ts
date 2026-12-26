import { computed, ref } from 'vue'
import { defineStore } from 'pinia'

export interface TabItem {
  path: string
  name: string
  title: string
}

export const useTabsStore = defineStore('tabs', () => {
  const tabs = ref<TabItem[]>([])

  const cachedNames = computed(() => tabs.value.map((t) => t.name).filter(Boolean))

  function openTab(item: TabItem) {
    if (!item.path || !item.title) return
    const exists = tabs.value.find((t) => t.path === item.path)
    if (!exists) {
      tabs.value.push({ ...item })
    }
  }

  function closeTab(path: string): string | null {
    const idx = tabs.value.findIndex((t) => t.path === path)
    if (idx === -1) return null
    tabs.value.splice(idx, 1)
    if (!tabs.value.length) return null
    const next = tabs.value[Math.min(idx, tabs.value.length - 1)]
    return next.path
  }

  function closeOthers(keepPath: string) {
    tabs.value = tabs.value.filter((t) => t.path === keepPath)
  }

  function resetTabs() {
    tabs.value = []
  }

  return {
    tabs,
    cachedNames,
    openTab,
    closeTab,
    closeOthers,
    resetTabs
  }
})
