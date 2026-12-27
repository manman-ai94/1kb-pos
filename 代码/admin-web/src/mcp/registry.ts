import { readonly, ref } from 'vue'
import {
  ONEKB_MCP_EVENT_TOPICS,
  ONEKB_MCP_TOOLS,
  type McpLivePluginCard,
  type McpScope
} from './contract'

/**
 * 1Kb MCP 运行时扩展注册中心
 * - 默认为空，界面不渲染任何“即将上线”占位卡片；
 * - 二期挂载真实 MCP 插件 / 微信 Agent 桥接器时，调用 registerMcpPlugin 即可自动浮现于右侧助手抽屉。
 */
const livePlugins = ref<McpLivePluginCard[]>([])

export function registerMcpPlugin(plugin: McpLivePluginCard) {
  const idx = livePlugins.value.findIndex((p) => p.id === plugin.id)
  if (idx >= 0) {
    livePlugins.value[idx] = plugin
  } else {
    livePlugins.value.push(plugin)
  }
}

export function unregisterMcpPlugin(id: string) {
  livePlugins.value = livePlugins.value.filter((p) => p.id !== id)
}

export function useMcpRegistry() {
  return {
    plugins: readonly(livePlugins),
    tools: ONEKB_MCP_TOOLS,
    eventTopics: ONEKB_MCP_EVENT_TOPICS,
    listToolsByScope: (scope: McpScope) => ONEKB_MCP_TOOLS.filter((t) => t.scope === scope)
  }
}
