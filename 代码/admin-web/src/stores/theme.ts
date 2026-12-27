import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { theme as antdTheme } from 'ant-design-vue'
import type { ThemeConfig } from 'ant-design-vue/es/config-provider/context'
import { getStoredAiDrawer, getStoredTheme, setStoredAiDrawer, setStoredTheme } from '@/utils/storage'

const SIDEBAR_KEY = 'onekb_admin_sidebar_collapsed'

export const useThemeStore = defineStore('theme', () => {
  const mode = ref<'dark' | 'light'>(getStoredTheme())
  const sidebarCollapsed = ref<boolean>(localStorage.getItem(SIDEBAR_KEY) === '1')
  const aiDrawerOpen = ref<boolean>(getStoredAiDrawer())

  function applyDomClass(m: 'dark' | 'light') {
    const html = document.documentElement
    html.classList.remove('dark', 'light')
    html.classList.add(m)
  }

  applyDomClass(mode.value)

  function toggleTheme() {
    mode.value = mode.value === 'dark' ? 'light' : 'dark'
    setStoredTheme(mode.value)
    applyDomClass(mode.value)
  }

  function setMode(m: 'dark' | 'light') {
    mode.value = m
    setStoredTheme(m)
    applyDomClass(m)
  }

  function toggleSidebar() {
    sidebarCollapsed.value = !sidebarCollapsed.value
    localStorage.setItem(SIDEBAR_KEY, sidebarCollapsed.value ? '1' : '0')
  }

  function setAiDrawer(open: boolean) {
    aiDrawerOpen.value = open
    setStoredAiDrawer(open)
  }

  function toggleAiDrawer() {
    setAiDrawer(!aiDrawerOpen.value)
  }

  const antdThemeConfig = computed<ThemeConfig>(() => {
    const isDark = mode.value === 'dark'
    return {
      algorithm: isDark ? antdTheme.darkAlgorithm : antdTheme.defaultAlgorithm,
      token: {
        // 6.3 终定 90 / 8 / 2：绯烟红为唯一强调色，全站零琥珀黄
        colorPrimary: isDark ? '#C4253D' : '#B82036',
        colorInfo: isDark ? '#C4253D' : '#B82036',
        colorError: isDark ? '#E5485E' : '#B82036',
        colorWarning: isDark ? '#E5485E' : '#B82036',
        colorSuccess: isDark ? '#38B87C' : '#1F8A58',
        colorBgBase: isDark ? '#060609' : '#F7F8FA',
        colorBgContainer: isDark ? '#0B0C11' : '#FFFFFF',
        colorBgElevated: isDark ? '#12141C' : '#FFFFFF',
        colorTextBase: isDark ? '#EDF0F7' : '#10131A',
        colorTextSecondary: isDark ? '#939EB4' : '#5C677D',
        colorBorder: isDark ? 'rgba(216, 224, 240, 0.14)' : '#D5DCE6',
        colorBorderSecondary: isDark ? 'rgba(216, 224, 240, 0.085)' : '#E5E8EF',
        borderRadius: 6,
        fontSize: 14,
        controlHeight: 38,
        fontFamily:
          "'Inter Variable', -apple-system, BlinkMacSystemFont, 'PingFang SC', 'HarmonyOS Sans SC', 'MiSans', 'Noto Sans SC', 'Microsoft YaHei', sans-serif"
      },
      components: {
        Button: {
          controlHeight: 38,
          controlHeightSM: 34,
          paddingInline: 16
        },
        Input: {
          controlHeight: 38,
          paddingInline: 12
        },
        Select: {
          controlHeight: 38
        },
        Modal: {
          contentBg: isDark ? '#0E1016' : '#FFFFFF',
          headerBg: isDark ? '#0E1016' : '#FFFFFF'
        },
        Drawer: {
          colorBgElevated: isDark ? '#0B0C11' : '#FFFFFF'
        }
      }
    }
  })

  return {
    mode,
    sidebarCollapsed,
    aiDrawerOpen,
    toggleTheme,
    setMode,
    toggleSidebar,
    toggleAiDrawer,
    setAiDrawer,
    antdThemeConfig
  }
})
