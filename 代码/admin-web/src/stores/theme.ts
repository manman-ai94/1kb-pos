import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { theme as antdTheme } from 'ant-design-vue'
import { getStoredAiDrawer, getStoredTheme, setStoredAiDrawer, setStoredTheme } from '@/utils/storage'

export const useThemeStore = defineStore('theme', () => {
  const mode = ref<'dark' | 'light'>(getStoredTheme())
  const aiDrawerOpen = ref<boolean>(getStoredAiDrawer())
  const sidebarCollapsed = ref<boolean>(false)

  function applyDomClass(next: 'dark' | 'light') {
    const el = document.documentElement
    el.classList.remove('dark', 'light')
    el.classList.add(next)
  }

  applyDomClass(mode.value)

  function toggleTheme() {
    mode.value = mode.value === 'dark' ? 'light' : 'dark'
    setStoredTheme(mode.value)
    applyDomClass(mode.value)
  }

  function setAiDrawer(open: boolean) {
    aiDrawerOpen.value = open
    setStoredAiDrawer(open)
  }

  function toggleAiDrawer() {
    setAiDrawer(!aiDrawerOpen.value)
  }

  function toggleSidebar() {
    sidebarCollapsed.value = !sidebarCollapsed.value
  }

  /** Ant Design Vue 全局主题：严格 6.3 90/8/2 黑曜石与绯烟红，全站禁用任何琥珀黄 */
  const antdThemeConfig = computed(() => {
    const isDark = mode.value === 'dark'
    return {
      algorithm: isDark ? antdTheme.darkAlgorithm : antdTheme.defaultAlgorithm,
      token: {
        colorPrimary: '#C4253D',
        colorInfo: '#CFD6E6',
        colorSuccess: isDark ? '#2FA86E' : '#1F8A58',
        colorWarning: '#C4253D',
        colorError: '#C4253D',
        colorBgBase: isDark ? '#060609' : '#F4F5F8',
        colorBgContainer: isDark ? '#0F0F14' : '#FFFFFF',
        colorBgElevated: isDark ? '#17171F' : '#FFFFFF',
        colorBorder: isDark ? 'rgba(207, 214, 230, 0.12)' : 'rgba(17, 19, 26, 0.12)',
        colorBorderSecondary: isDark ? 'rgba(207, 214, 230, 0.08)' : 'rgba(17, 19, 26, 0.08)',
        colorText: isDark ? '#E5E8F0' : '#11131A',
        colorTextSecondary: isDark ? '#CFD6E6' : '#303545',
        colorTextTertiary: isDark ? '#8890A4' : '#687086',
        borderRadius: 6,
        fontSize: 13,
        fontFamily: "-apple-system, BlinkMacSystemFont, 'PingFang SC', 'Hiragino Sans GB', 'Microsoft YaHei', sans-serif"
      }
    }
  })

  return {
    mode,
    isDark: computed(() => mode.value === 'dark'),
    aiDrawerOpen,
    sidebarCollapsed,
    antdThemeConfig,
    toggleTheme,
    setAiDrawer,
    toggleAiDrawer,
    toggleSidebar
  }
})
