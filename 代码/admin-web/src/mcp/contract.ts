/**
 * 1Kb MCP（Model Context Protocol）双向接入协议契约
 *
 * 设计目标：
 * 1. 主动汇报（Read Tools + Event Topics）：老板微信 / 个人 Agent 可随时查账或订阅经营/风控事件推送。
 * 2. 授权操控（Action Tools）：老板在微信下达指令，Agent 按权限范围与二次确认闸门调用 1Kb 执行，100% 留存操作审计。
 * 3. 零 UI 垃圾：本契约仅做协议层与插件槽位定义，未注册真实插件时界面保持 100% 干净零占位卡片。
 */

export type McpScope = 'platform' | 'shop'
export type McpRiskLevel = 'read' | 'medium' | 'high' | 'critical'

export interface McpToolSpec {
  /** 标准 MCP 工具名，如 1kb.platform.set_shop_freeze */
  name: string
  /** 面向老板/Agent 的中文用途说明 */
  title: string
  description: string
  scope: McpScope
  riskLevel: McpRiskLevel
  /** 对应底层 1Kb REST 接口路径（二期 MCP Server 直接复用 Service，不重复造业务逻辑） */
  backendEndpoint: string
  /** 高危/资金操作必须先走 dryRun 预演并由老板二次确认签发 confirmToken */
  requiresConfirm: boolean
  /** 是否强制要求 requestId 幂等键 */
  idempotent: boolean
}

export interface McpEventTopicSpec {
  /** 事件主题，供微信机器人 / 个人 Agent 订阅主动汇报 */
  topic: string
  title: string
  scope: McpScope
  severity: 'info' | 'warn' | 'critical'
  description: string
}

/** 运行时挂载的外部 MCP 插件卡片（仅在真实连接外部 Agent/MCP 插件后渲染） */
export interface McpLivePluginCard {
  id: string
  title: string
  summary: string
  status: 'connected' | 'paused'
  onAction?: () => void
  actionLabel?: string
}

/** 1Kb 已具备底层接口支撑、二期 MCP Server 直接暴露的标准工具清单 */
export const ONEKB_MCP_TOOLS: readonly McpToolSpec[] = [
  // ---------- 一、只读汇报类（供微信 / 个人 Agent 随时查账与汇总） ----------
  {
    name: '1kb.platform.list_shops',
    title: '查全平台门店总览',
    description: '按关键词/冻结状态分页查各店近 7 日通道实收、防跳码占比、订阅到期与孤儿单数',
    scope: 'platform',
    riskLevel: 'read',
    backendEndpoint: 'GET /bar/platform/shops',
    requiresConfirm: false,
    idempotent: true
  },
  {
    name: '1kb.platform.get_channel_risks',
    title: '查跳码预警与待退孤儿单',
    description: '拉取通道占比连续偏低门店及全平台未退回孤儿单，用于主动风控汇报',
    scope: 'platform',
    riskLevel: 'read',
    backendEndpoint: 'GET /bar/pay/platform/channel-ratio & GET /bar/pay/platform/orphans',
    requiresConfirm: false,
    idempotent: true
  },
  {
    name: '1kb.platform.list_kyc',
    title: '查特约商户进件审批进度',
    description: '查询待审、待法人扫码签约及已驳回进件单（仅返回脱敏摘要，绝不透传敏感原图与明文证件）',
    scope: 'platform',
    riskLevel: 'read',
    backendEndpoint: 'GET /bar/kyc/platform/list',
    requiresConfirm: false,
    idempotent: true
  },
  {
    name: '1kb.platform.security_check',
    title: '运行生产安全体检',
    description: '检查模拟到账开关、默认演示账号与弱口令风险，输出待加固清单',
    scope: 'platform',
    riskLevel: 'read',
    backendEndpoint: 'GET /bar/pay/platform/security-check',
    requiresConfirm: false,
    idempotent: true
  },
  {
    name: '1kb.shop.get_daily_brief',
    title: '查单店经营简报与漏水体检',
    description: '获取本店今日退单、赠酒、未结桌台、待验收盲盘、签单待回及结构化结论',
    scope: 'shop',
    riskLevel: 'read',
    backendEndpoint: 'GET /bar/ai/brief',
    requiresConfirm: false,
    idempotent: true
  },
  {
    name: '1kb.shop.ask_ledger',
    title: '自然语言查本店实时账本',
    description: '支持问实收、各渠道占比、员工排名、退单赠酒、库存预警等实时营业数',
    scope: 'shop',
    riskLevel: 'read',
    backendEndpoint: 'POST /bar/ai/ask',
    requiresConfirm: false,
    idempotent: true
  },
  {
    name: '1kb.shop.get_finance_summary',
    title: '查门店营业实收与交班盲盘',
    description: '汇总今日/本周/按月实收、渠道拆解、交班现金差额与月度开支结余',
    scope: 'shop',
    riskLevel: 'read',
    backendEndpoint: 'GET /bar/work/pulse & GET /bar/shift/list & GET /bar/ledger/summary',
    requiresConfirm: false,
    idempotent: true
  },
  {
    name: '1kb.shop.get_inventory_alerts',
    title: '查负库存与预警缺口',
    description: '列出本店当前负库存及低于预警阈值的酒水清单，便于提醒老板补货',
    scope: 'shop',
    riskLevel: 'read',
    backendEndpoint: 'GET /bar/stock/overview',
    requiresConfirm: false,
    idempotent: true
  },

  // ---------- 二、授权操控类（老板在微信指挥 Agent 执行，强制鉴权 + 审计 + 确认闸门） ----------
  {
    name: '1kb.platform.set_shop_freeze',
    title: '软冻结或解冻门店业务写入',
    description: '暂停或恢复指定门店的开台、结账与修改操作（始终保留查账与导出），全程写入审计日志',
    scope: 'platform',
    riskLevel: 'high',
    backendEndpoint: 'POST /bar/platform/shop-freeze',
    requiresConfirm: true,
    idempotent: false
  },
  {
    name: '1kb.platform.set_shop_module',
    title: '开关门店增值模块',
    description: '为指定门店开通或关闭存酒、业绩、会员、记账、经营助手等模块',
    scope: 'platform',
    riskLevel: 'medium',
    backendEndpoint: 'POST /bar/module/set',
    requiresConfirm: true,
    idempotent: true
  },
  {
    name: '1kb.platform.set_shop_fee_rate',
    title: '调整门店记账支付手续费率',
    description: '设置指定门店经营记账自动估算的扫码手续费万分比',
    scope: 'platform',
    riskLevel: 'medium',
    backendEndpoint: 'POST /bar/ledger/fee-set',
    requiresConfirm: true,
    idempotent: true
  },
  {
    name: '1kb.platform.refund_orphan',
    title: '通道孤儿单原路退回',
    description: '将客人已扣款但未落单的异常通道流水原路退回（资金高危，强制二次确认 + requestId 防重）',
    scope: 'platform',
    riskLevel: 'critical',
    backendEndpoint: 'POST /bar/pay/platform/orphan-refund',
    requiresConfirm: true,
    idempotent: true
  },
  {
    name: '1kb.platform.run_waiver',
    title: '执行月度满额免单考核',
    description: '按月份核算真实通道净实收达标门店并自动延期增值服务（天然幂等）',
    scope: 'platform',
    riskLevel: 'medium',
    backendEndpoint: 'POST /bar/sub/platform/run-waiver',
    requiresConfirm: true,
    idempotent: true
  },
  {
    name: '1kb.agent.settle_day',
    title: '触发渠道代理 T+1 日账结算',
    description: '按历史营业日汇总直推门店净流水并生成代理分润日账',
    scope: 'platform',
    riskLevel: 'medium',
    backendEndpoint: 'POST /bar/agent/platform/settle-day',
    requiresConfirm: true,
    idempotent: true
  }
] as const

/** 1Kb 预留给微信 / 个人 Agent 订阅的主动推送事件主题 */
export const ONEKB_MCP_EVENT_TOPICS: readonly McpEventTopicSpec[] = [
  {
    topic: 'daily.close_digest',
    title: '打烊经营日报',
    scope: 'shop',
    severity: 'info',
    description: '营业日结清或交班完成后，自动向老板微信推送实收、渠道拆解、退单赠酒与现金差额'
  },
  {
    topic: 'risk.channel_ratio_low',
    title: '通道占比连续偏低预警',
    scope: 'platform',
    severity: 'warn',
    description: '门店连续多日线上通道占比低于阈值，第一时间推送给平台负责人核查私码跳码'
  },
  {
    topic: 'risk.orphan_payment',
    title: '支付通道孤儿单实时告警',
    scope: 'platform',
    severity: 'critical',
    description: '出现客人已扣款但未落单的通道流水时立即推送，支持老板确认后一键原路退回'
  },
  {
    topic: 'shift.blind_pending_accept',
    title: '交班盲盘待验收提醒',
    scope: 'shop',
    severity: 'warn',
    description: '收银员提交盲盘交班后通知店主核对实点现金与系统账面差异'
  },
  {
    topic: 'kyc.pending_sign',
    title: '特约商户待法人扫码签约',
    scope: 'platform',
    severity: 'info',
    description: '进件通道初审通过生成签约链接后，主动通知跟进法人微信扫码确认'
  },
  {
    topic: 'stock.negative_alert',
    title: '负库存与缺货补采提醒',
    scope: 'shop',
    severity: 'warn',
    description: '核心酒水跌破安全库存或出现负库存时推送补货清单'
  }
] as const
