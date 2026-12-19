// 1.0.0 Batch 3 自动化验收测试（6A 代理裂变单级直推 + T+1 可冲红分润账本 + 独立 Token 越权渗透防护）
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { BASE, call, createShops, rid, sql } from './lib.mjs'

let ctx, platform, A, B
const createdAgentIds = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })

async function agentHttp(method, path, { agentToken, bearerToken, visitTenantId, body } = {}) {
  const headers = { 'Content-Type': 'application/json' }
  if (agentToken) headers['X-Agent-Token'] = agentToken
  if (bearerToken) headers['Authorization'] = `Bearer ${bearerToken}`
  if (visitTenantId) headers['visit-tenant-id'] = String(visitTenantId)
  const res = await fetch(`${BASE}${path}`, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined,
  })
  return await res.json()
}

before(async () => {
  ctx = await createShops(['A', 'B'], 'B3代理裂变')
  ;({ A, B } = ctx.shops)
  platform = ctx.root
})

after(async () => {
  try {
    if (createdAgentIds.length > 0) {
      const inSql = createdAgentIds.join(',')
      sql(`DELETE FROM bar_agent_ledger_daily WHERE agent_id IN (${inSql})`)
      sql(`DELETE FROM bar_agent_payout WHERE agent_id IN (${inSql})`)
      sql(`DELETE FROM bar_agent_bind WHERE agent_id IN (${inSql})`)
      sql(`DELETE FROM bar_agent WHERE id IN (${inSql})`)
    }
    if (A?.tenantId) sql(`DELETE FROM bar_pay_channel_txn WHERE tenant_id = ${A.tenantId}`)
    if (B?.tenantId) sql(`DELETE FROM bar_pay_channel_txn WHERE tenant_id = ${B.tenantId}`)
  } catch (_) {}
  await ctx?.cleanup()
})

test('6A 商业核心：创建代理 + 单级永久锁绑 + T+1 可冲红日账 + 负余额结转打款 + 3日活跃标签与脱敏', async () => {
  const phone1 = '138' + String(Date.now()).slice(-8)
  const phone2 = '137' + String(Date.now() + 1).slice(-8)
  const ag1 = ok(await post(platform, '/bar/agent/platform/create', {
    name: '华南渠道老王', phone: phone1, password: 'AgentPass123', rateBp: 150, settleFreezeDays: 15, remark: '直推测试',
  }), '创建代理1')
  createdAgentIds.push(ag1.id)
  assert.equal(ag1.inviteCode.length, 8)
  assert.ok(!/[0O1IL]/.test(ag1.inviteCode), '邀请码严禁包含 0/O/1/I/L 易混字符')

  const ag2 = ok(await post(platform, '/bar/agent/platform/create', {
    name: '华东渠道小李', phone: phone2, password: 'AgentPass456', rateBp: 100, settleFreezeDays: 15,
  }), '创建代理2')
  createdAgentIds.push(ag2.id)

  // A、B 绑定至代理 1；把 bound_at 设为 2026-09-15，并植入 2026-09-10 的绑前历史交易验证绝不吃绑前营收（Helium P1-1）
  ok(await post(platform, '/bar/agent/platform/bind-shop', { tenantId: A.tenantId, inviteCode: ag1.inviteCode }), 'A绑定代理1')
  ok(await post(platform, '/bar/agent/platform/bind-shop', { tenantId: B.tenantId, inviteCode: ag1.inviteCode }), 'B绑定代理1')
  sql(`UPDATE bar_agent_bind SET bound_at = '2026-09-15 00:00:00' WHERE tenant_id IN (${A.tenantId}, ${B.tenantId})`)
  const rebind = await post(platform, '/bar/agent/platform/bind-shop', { tenantId: A.tenantId, inviteCode: ag2.inviteCode })
  assert.equal(rebind.code, 1100053006, '已绑定门店严禁改绑其他代理')

  // 植入绑前历史交易 2026-09-10（必须被 bound_at 严密排除）+ 2026-10-01/02/20 正常交易
  const rPre = 'P_AG_PRE_' + randomBytes(5).toString('hex')
  sql(`INSERT INTO bar_pay_channel_txn (kind, txn_no, channel, config_key, sub_mch_id, biz_scene, order_id, payment_id, amount, status, done_at, tenant_id)
       VALUES (1, '${rPre}', 'agg_primary', 'default', 'SUB_AG_A', 1, 0, 0, 999900, 1, '2026-09-10 21:00:00', ${A.tenantId})`)
  const sPre = ok(await post(platform, '/bar/agent/platform/settle-day', { bizDate: '2026-09-10' }), '结算绑前历史日')
  assert.equal(sPre.createdRows, 0, '严禁给代理结算绑定时间 bound_at 之前的历史流水')

  // 植入 A 店 3 笔真实通道流水 + 1 笔 SaaS 订阅（biz_scene=3 严禁入代理分润）+ 1 笔 mock（严禁入真实分润）：
  // - 2026-10-01：真实订单 20,000 元 + 真实扫码储值 10,000 元 = 30,000 元 → 1.5% 分润 = 450 元 (45000 分)
  // - 2026-10-02：跨日大额原路退款 50,000 元（净额 -50,000 元）→ 1.5% 负分润 = -750 元 (-75000 分)
  // - 2026-10-20：真实订单 40,000 元 → 1.5% 分润 = 600 元 (60000 分)
  // - 当日（近 3 日内）：仅 A 店有 1 笔真实通道收款（A=活跃，B=近3日无通道流水！）
  const r1 = 'P_AG_1_' + randomBytes(5).toString('hex')
  const r2 = 'P_AG_2_' + randomBytes(5).toString('hex')
  const rSaas = 'P_AG_SAAS_' + randomBytes(5).toString('hex')
  const rMock = 'P_AG_MOCK_' + randomBytes(5).toString('hex')
  const rRef = 'R_AG_REF_' + randomBytes(5).toString('hex')
  const r3 = 'P_AG_3_' + randomBytes(5).toString('hex')
  const rNow = 'P_AG_NOW_' + randomBytes(5).toString('hex')

  sql(`INSERT INTO bar_pay_channel_txn (kind, txn_no, pay_txn_no, channel, config_key, sub_mch_id, biz_scene, order_id, payment_id, amount, status, done_at, tenant_id) VALUES
    (1, '${r1}', NULL, 'agg_primary', 'default', 'SUB_AG_A', 1, 0, 0, 2000000, 1, '2026-10-01 21:00:00', ${A.tenantId}),
    (1, '${r2}', NULL, 'agg_primary', 'default', 'SUB_AG_A', 2, 0, 0, 1000000, 1, '2026-10-01 22:00:00', ${A.tenantId}),
    (1, '${rSaas}', NULL, 'agg_primary', 'platform', 'PLAT_MCH', 3, 0, 0, 990000, 1, '2026-10-01 23:00:00', ${A.tenantId}),
    (1, '${rMock}', NULL, 'mock', 'default', NULL, 1, 0, 0, 500000, 1, '2026-10-01 23:30:00', ${A.tenantId}),
    (2, '${rRef}', '${r1}', 'agg_primary', 'default', 'SUB_AG_A', 1, 0, 0, 5000000, 12, '2026-10-02 20:00:00', ${A.tenantId}),
    (1, '${r3}', NULL, 'agg_primary', 'default', 'SUB_AG_A', 1, 0, 0, 4000000, 1, '2026-10-20 21:00:00', ${A.tenantId}),
    (1, '${rNow}', NULL, 'agg_primary', 'default', 'SUB_AG_A', 1, 0, 0, 100000, 1, NOW(), ${A.tenantId})`)

  // 禁止提前结算当日/未来日
  const futureSettle = await post(platform, '/bar/agent/platform/settle-day', { bizDate: '2099-01-01' })
  assert.equal(futureSettle.code, 1100053008, '严禁结算当日或未来日')

  // 结算 2026-10-01（验证 SaaS 与 mock 已被彻底剔除，精准为 45000 分，且重跑幂等）
  const s1 = ok(await post(platform, '/bar/agent/platform/settle-day', { bizDate: '2026-10-01' }), '结算10-01')
  assert.equal(s1.createdRows, 1)
  assert.equal(s1.totalCommissionFen, 45000, '30,000 元 × 1.5% = 450 元，剔除 SaaS 订阅与 mock')
  const s1Dup = ok(await post(platform, '/bar/agent/platform/settle-day', { bizDate: '2026-10-01' }), '幂等重跑10-01')
  assert.equal(s1Dup.createdRows, 0)
  assert.equal(s1Dup.skippedRows, 1)

  // 结算 2026-10-02（大额退款负日账 -75000 分）
  const s2 = ok(await post(platform, '/bar/agent/platform/settle-day', { bizDate: '2026-10-02' }), '结算10-02负日账')
  assert.equal(s2.totalCommissionFen, -75000)

  // 第 1 期打款（截至 2026-10-05）：45000 + (-75000) = -30000 → 应打款 0，负余额 -30000 自动滚转下期冲红！
  const p1Rid = rid()
  const p1 = ok(await post(platform, '/bar/agent/platform/payout-generate', {
    agentId: ag1.id, settleMonth: '2026-10', cutoffDate: '2026-10-05', requestId: p1Rid,
  }), '第1期负余额冲红结转')
  assert.equal(p1.grossCommissionFen, -30000)
  assert.equal(p1.payableFen, 0)
  assert.equal(p1.carryOutFen, -30000)
  assert.equal(p1.status, 1, '0 元负结转单自动标已结转')
  // 同 rid 幂等重放
  const p1Again = ok(await post(platform, '/bar/agent/platform/payout-generate', {
    agentId: ag1.id, settleMonth: '2026-10', cutoffDate: '2026-10-05', requestId: p1Rid,
  }), '打款单同rid幂等')
  assert.equal(p1Again.id, p1.id)

  // 结算 2026-10-20（+60000 分），生成第 2 期打款：carryIn=-30000 + gross=60000 = 应打款 30000 分，carryOut=0！
  const s3 = ok(await post(platform, '/bar/agent/platform/settle-day', { bizDate: '2026-10-20' }), '结算10-20')
  assert.equal(s3.totalCommissionFen, 60000)
  const p2 = ok(await post(platform, '/bar/agent/platform/payout-generate', {
    agentId: ag1.id, settleMonth: '2026-11', cutoffDate: '2026-10-25', requestId: rid(),
  }), '第2期冲红后正额打款')
  assert.equal(p2.carryInFen, -30000)
  assert.equal(p2.grossCommissionFen, 60000)
  assert.equal(p2.payableFen, 30000)
  assert.equal(p2.carryOutFen, 0)
  assert.equal(p2.status, 0)
  ok(await post(platform, '/bar/agent/platform/payout-paid', {
    payoutId: p2.id, bankVoucher: 'BANK_20261115_001', remark: '招行对公已打款',
  }), '标记已打款')

  // 代理独立登录 → 检查手机只读看板 + 脱敏店名 + “活跃 / 近3日无通道流水”状态标签
  const loginRes = ok(await agentHttp('POST', '/bar/agent/login', {
    body: { phone: phone1, password: 'AgentPass123' },
  }), '代理1独立登录')
  const tk = loginRes.agentToken
  assert.ok(tk && tk.startsWith('AG_'))

  const dash = ok(await agentHttp('GET', '/bar/agent/dashboard', { agentToken: tk }), '代理实时看板')
  assert.equal(dash.shopCount, 2)
  assert.equal(dash.activeShopCount, 1)
  assert.equal(dash.inactive3dShopCount, 1)
  assert.equal(dash.paidCommissionFen, 30000)
  assert.equal(dash.todayEstimateNetFen, 100000)
  assert.equal(dash.todayEstimateCommissionFen, 1500)

  const shopRows = ok(await agentHttp('GET', '/bar/agent/shops', { agentToken: tk }), '代理脱敏门店列表')
  assert.equal(shopRows.length, 2)
  const activeShop = shopRows.find((s) => s.active3d === true)
  const idleShop = shopRows.find((s) => s.active3d === false)
  assert.ok(activeShop && activeShop.activityTag === '活跃', '近3日有真实通道流水的店标“活跃”')
  assert.ok(idleShop && idleShop.activityTag === '近3日无通道流水', '近3日无通道流水的店标“近3日无通道流水”')
  // 严格脱敏核查：绝不泄露完整店名、tenantId、店主手机号、订单笔数或客单价
  for (const s of shopRows) {
    assert.ok(s.shopMaskName.includes('*'), '店名必须脱敏')
    assert.equal(s.tenantId, undefined, '严禁透出原始 tenantId')
    assert.equal(s.contactMobile, undefined, '严禁透出店主手机号')
    assert.equal(s.phone, undefined, '严禁透出任何手机号')
    assert.equal(s.orderCount, undefined, '严禁透出订单笔数')
  }

  // 短信验证码登录链路验证
  const sms = ok(await agentHttp('POST', '/bar/agent/sms-send', { body: { phone: phone1 } }), '发代理登录短信')
  assert.ok(sms.mockCode)
  const smsLogin = ok(await agentHttp('POST', '/bar/agent/login', {
    body: { phone: phone1, smsCode: sms.mockCode },
  }), '短信登录成功')
  assert.ok(smsLogin.agentToken.startsWith('AG_'))
})

test('6A 专项越权渗透测试：代理 Token 严禁碰触任何门店、平台或切店接口 + 停用即刻吊销', async () => {
  const phone = '136' + String(Date.now()).slice(-8)
  const ag = ok(await post(platform, '/bar/agent/platform/create', {
    name: '渗透测试代理', phone, password: 'PenTestPassword1', rateBp: 100,
  }), '创建渗透测试代理')
  createdAgentIds.push(ag.id)

  const login = ok(await agentHttp('POST', '/bar/agent/login', {
    body: { phone, password: 'PenTestPassword1' },
  }), '代理登录')
  const tk = login.agentToken

  // 1. 拿 X-Agent-Token（或冒充 Bearer）攻击门店订单、门店身份、老板看板、平台租户列表、代理平台管理接口：必须 100% 返回 401！
  const targets = [
    '/bar/order/open-list',
    '/bar/shop/me',
    '/bar/work/boss',
    '/system/tenant/simple-list',
    '/bar/agent/platform/list',
  ]
  for (const path of targets) {
    const r1 = await agentHttp('GET', path, { agentToken: tk })
    assert.equal(r1.code, 401, `X-Agent-Token 访问 ${path} 必须被硬拒 401`)
    const r2 = await agentHttp('GET', path, { bearerToken: tk })
    assert.equal(r2.code, 401, `将代理Token塞进 Bearer 访问 ${path} 必须被硬拒 401`)
    const r3 = await agentHttp('GET', path, { agentToken: tk, bearerToken: tk, visitTenantId: A.tenantId })
    assert.equal(r3.code, 401, `代理Token + visit-tenant-id 访问 ${path} 必须被硬拒 401`)
  }

  // 2. 改密递增 token_version 后，旧 Token 必须立即失效；随后停用代理，重登新密码报错 AGENT_DISABLED
  ok(await post(platform, '/bar/agent/platform/update', { agentId: ag.id, newPassword: 'PenTestPassword2' }), '重置代理密码踢下线')
  const afterPwdReset = await agentHttp('GET', '/bar/agent/dashboard', { agentToken: tk })
  assert.equal(afterPwdReset.code, 401, '重置密码后原 X-Agent-Token 必须凭 token_version 立即失效')

  const login2 = ok(await agentHttp('POST', '/bar/agent/login', {
    body: { phone, password: 'PenTestPassword2' },
  }), '新密码重登')
  ok(await post(platform, '/bar/agent/platform/status', { agentId: ag.id, status: 2 }), '平台停用代理')
  const afterDisable = await agentHttp('GET', '/bar/agent/dashboard', { agentToken: login2.agentToken })
  assert.equal(afterDisable.code, 401, '代理停用后原有 X-Agent-Token 必须立即失效')
  // 错密码不暴露是否停用（防枚举），正确密码才报停用
  const wrongPwdDisabled = await agentHttp('POST', '/bar/agent/login', { body: { phone, password: 'WrongPassword' } })
  assert.equal(wrongPwdDisabled.code, 1100053001, '停用账号输错密码返回统一凭证错防枚举')
  const relogin = await agentHttp('POST', '/bar/agent/login', { body: { phone, password: 'PenTestPassword2' } })
  assert.equal(relogin.code, 1100053002, '停用代理输入正确密码后报已停用')
})
