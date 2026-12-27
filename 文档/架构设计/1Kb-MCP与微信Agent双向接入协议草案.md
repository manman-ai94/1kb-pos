# 1Kb · MCP 与微信 / 个人 Agent 双向接入架构协议（二期即插即用基线）

> 状态：协议与前端注册槽已就位（[contract.ts](file:///Users/man/酒吧收银系统/代码/admin-web/src/mcp/contract.ts) / [registry.ts](file:///Users/man/酒吧收银系统/代码/admin-web/src/mcp/registry.ts)）；底层 62 个 REST 接口与 Service 已 100% 实装完毕，二期零重构直连。

---

## 1. 老板愿景的双向闭环

1. **主动汇报 + 随时查账（Read & Push）**
   - 老板无需打开后台，在微信里直接问自己的 Agent（OpenClaw / Claude / Gemini / 企业微信机器人）：“昨晚哪几家店实收最高？有没有跳码预警或孤儿单？”→ Agent 调用 `1kb-mcp-server` 只读工具直取实时账本回答。
   - 系统遇到**打烊结算、通道占比连续偏低、孤儿单扣款未落单、交班盲盘待验收、特约商户待签约、酒水负库存** 6 类事件时，通过签名 Webhook 主动推送到老板微信/Agent。
2. **微信一句话授权操控（Action with Guardrails）**
   - 老板对 Agent 说：“把 #177 门店先软冻结，原因写账期核查”或“帮我把上月免单考核跑一下”→ Agent 调用 `1kb-mcp-server` 写操作工具：
     - **第 1 步（Dry-Run 预演）**：MCP Server 校验权限与租户边界，返回影响摘要与一次性短效 `confirmToken`（5 分钟失效）；
     - **第 2 步（人类确认执行）**：Agent 在微信请老板点确认/回“确认”，带 `confirmToken + requestId` 真正落库，并 **100% 写入 `BarStaffOpLogService` 审计日志（标记 `channel=AGENT_MCP`）**。

---

## 2. 二期最小落地清单（后端无需重写任何业务 Service）

1. **独立 Agent 凭证表（`bar_agent_token`）**
   - 字段：`id, tenant_id, user_id, name, token_hash(SHA-256), scopes(JSON: read/write 白名单), risk_cap(read|medium|high|critical), daily_quota, expires_at, revoked_at`。
   - 铁律：永远复用 `TenantContextHolder` + `BarPermService` + `BarShopFreezeGuard` + `@PreAuthorize("super_admin")`，严禁绕过现有双店隔离与冻结守卫；老板可在后台随时一键吊销某个 Agent 令牌。
2. **标准 MCP Streamable HTTP 入口（`/bar/mcp`）**
   - 协议：Model Context Protocol（JSON-RPC 2.0 over Streamable HTTP / SSE），支持 `initialize`、`tools/list`、`tools/call`、`resources/list`。
   - 直接复用现成 Service 暴露的 14 个核心工具（8 只读 + 6 受控写操作，完整映射见 [contract.ts](file:///Users/man/酒吧收银系统/代码/admin-web/src/mcp/contract.ts)）：
     - 只读：`1kb.platform.list_shops` / `get_channel_risks` / `list_kyc` / `security_check`；`1kb.shop.get_daily_brief` / `ask_ledger` / `get_finance_summary` / `get_inventory_alerts`。
     - 操控：`1kb.platform.set_shop_freeze` / `set_shop_module` / `set_shop_fee_rate` / `refund_orphan` / `run_waiver`；`1kb.agent.settle_day`。
3. **主动汇报事件推送（`BarEventWebhookService`）**
   - 订阅 6 类核心主题（`daily.close_digest`、`risk.channel_ratio_low`、`risk.orphan_payment`、`shift.blind_pending_accept`、`kyc.pending_sign`、`stock.negative_alert`），HMAC-SHA256 签名投递至老板配置的微信/Agent 回调地址，支持失败重试与静默时段免打扰。
4. **安全红线（不可逾越）**
   - 严禁通过 MCP 透传任何明文证件号、银行卡号、证照原图、密码或密钥（KYC 仅返回脱敏摘要）。
   - 涉及资金退回（`refund_orphan`）与门店冻结（`set_shop_freeze`）必须强制 `requiresConfirm: true`，严禁 Agent 静默自动扣款或退款。
