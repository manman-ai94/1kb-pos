// 1.2.1 MCP 双向接入网关（Streamable HTTP + stdio 桥 + 独立令牌 + 二步防篡改确认 + SSRF 拦截 + 跨租户隔离）全真集成测试
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { join } from 'node:path'
import { BASE, call, createShops, addStaff, setModules, sql, here } from './lib.mjs'

let ctx, A, B, staffA
const createdTokenIds = []

const ok = (r, what) => {
  assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`)
  return r.data
}
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

/** 直接按外部 Muse 客户端方式调用 POST /admin-api/bar/mcp（刻意不带 tenant-id 头！） */
async function mcpCall(rawToken, rpcBody, extraHeaders = {}) {
  const headers = { 'Content-Type': 'application/json', Accept: 'application/json', ...extraHeaders }
  if (rawToken) headers.Authorization = `Bearer ${rawToken}`
  const res = await fetch(`${BASE}/bar/mcp`, {
    method: 'POST',
    headers,
    body: JSON.stringify(rpcBody)
  })
  const text = await res.text()
  let json = null
  try {
    json = text ? JSON.parse(text) : null
  } catch {
    json = null
  }
  return { status: res.status, json, text }
}

before(async () => {
  ctx = await createShops(['A', 'B'], 'v121-mcp')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['ai', 'ledger', 'wine'])
  staffA = await addStaff(A, '普通店员', { canAdmin: true, canSeeSales: true })
})

after(async () => {
  // 清理测试中在平台租户(1)创建的 MCP 密钥，保持本地库干净
  for (const id of createdTokenIds) {
    try {
      sql(`DELETE FROM bar_mcp_token WHERE id = ${Number(id)}`)
    } catch {
      // ignore
    }
  }
  await ctx.cleanup()
})

test('1. 密钥签发鉴权边界：超管/店主可建，普通员工与跨店租户严禁越权，SSRF 地址强拦截', async () => {
  // 普通管理员店员不可创建或查看 MCP 密钥（仅限店主）
  const staffCreate = await post(staffA, '/bar/mcp/tokens/create', { name: '非法越权' })
  assert.notEqual(staffCreate.code, 0, '普通店员不得创建 MCP 密钥')
  const staffList = await get(staffA, '/bar/mcp/tokens')
  assert.notEqual(staffList.code, 0, '普通店员不得查看 MCP 密钥')

  // 平台超管禁止创建不安全的内网/非 HTTPS Webhook
  for (const badUrl of [
    'http://example.com/hook',
    'https://127.0.0.1/hook',
    'https://localhost/hook',
    'https://169.254.169.254/latest/meta-data/',
    'https://10.0.0.8/hook',
    'https://192.168.1.1/hook',
    'https://198.18.0.1/hook',
    'https://[2002:7f00:1::1]/hook',
    'https://[64:ff9b::7f00:1]/hook',
    'https://example.com:8080/hook',
    'https://user:pwd@example.com/hook'
  ]) {
    const r = await post(ctx.root, '/bar/mcp/tokens/create', { name: 'SSRF检测', webhookUrl: badUrl })
    assert.equal(r.code, 1100058005, `应拦截不安全 Webhook: ${badUrl}，实际 ${r.code} ${r.msg}`)
  }

  // 店主 A 创建本店只读密钥，店主 B 既看不到也不能吊销
  const tokA = ok(await post(A, '/bar/mcp/tokens/create', { name: 'A店Muse', riskCap: 'high' }), 'A店创建密钥')
  createdTokenIds.push(tokA.id)
  assert.ok(tokA.rawToken.startsWith('1kb_mcp_'))
  assert.equal(tokA.scope, 'shop')
  assert.equal(tokA.riskCap, 'read', '门店密钥风险档位必须强制锁定为 read')

  const listB = ok(await get(B, '/bar/mcp/tokens'), 'B店查列表')
  assert.ok(!listB.some((x) => x.id === tokA.id), 'B店严禁看到A店密钥')
  const revokeByB = await post(B, '/bar/mcp/tokens/revoke', { id: tokA.id })
  assert.notEqual(revokeByB.code, 0, 'B店严禁吊销A店密钥')
})

test('2. 原生 MCP Streamable HTTP 握手、工具裁剪、跨租户隔离与 visit-tenant-id 硬拦截', async () => {
  // GET /bar/mcp 发现元数据
  const discRes = await fetch(`${BASE}/bar/mcp`)
  assert.equal(discRes.status, 200)
  const disc = await discRes.json()
  assert.equal(disc.name, '1kb-pos-mcp')

  // 无密钥 / 假密钥返回 401
  const noAuth = await mcpCall(null, { jsonrpc: '2.0', id: 1, method: 'initialize' })
  assert.equal(noAuth.status, 401)
  const badAuth = await mcpCall('1kb_mcp_fake_invalid_key', { jsonrpc: '2.0', id: 1, method: 'initialize' })
  assert.equal(badAuth.status, 401)

  const shopTokA = ok(await post(A, '/bar/mcp/tokens/create', { name: 'ShopA-Muse' }), '签发A店密钥')
  createdTokenIds.push(shopTokA.id)
  const platReadTok = ok(await post(ctx.root, '/bar/mcp/tokens/create', { name: 'PlatRead-Muse', riskCap: 'read' }), '签发平台只读密钥')
  createdTokenIds.push(platReadTok.id)

  // 严禁夹带 visit-tenant-id 头
  const withVisit = await mcpCall(
    platReadTok.rawToken,
    { jsonrpc: '2.0', id: 2, method: 'tools/list' },
    { 'visit-tenant-id': String(A.tenantId) }
  )
  assert.equal(withVisit.status, 401, 'MCP 请求夹带 visit-tenant-id 必须被硬拒绝')

  // initialize + notifications/initialized (202)
  const init = await mcpCall(platReadTok.rawToken, {
    jsonrpc: '2.0',
    id: 3,
    method: 'initialize',
    params: { protocolVersion: '2025-03-26', clientInfo: { name: 'Muse', version: '1.0' } }
  })
  assert.equal(init.status, 200)
  assert.equal(init.json.result.serverInfo.name, '1kb-pos-mcp')

  const notif = await mcpCall(platReadTok.rawToken, { jsonrpc: '2.0', method: 'notifications/initialized' })
  assert.equal(notif.status, 202)

  // tools/list 裁剪：shopA 只看到 4 个单店工具；platRead 只看到 8 个只读工具
  const shopToolsRes = await mcpCall(shopTokA.rawToken, { jsonrpc: '2.0', id: 4, method: 'tools/list' })
  const shopTools = shopToolsRes.json.result.tools
  assert.equal(shopTools.length, 4)
  assert.ok(shopTools.every((t) => t.name.startsWith('1kb_shop_')))

  const platReadToolsRes = await mcpCall(platReadTok.rawToken, { jsonrpc: '2.0', id: 5, method: 'tools/list' })
  assert.equal(platReadToolsRes.json.result.tools.length, 8)

  // 平台只读密钥查全平台门店（验证不带 tenant-id 仍正常查到 A/B 店）
  const shopsCall = await mcpCall(platReadTok.rawToken, {
    jsonrpc: '2.0',
    id: 6,
    method: 'tools/call',
    params: { name: '1kb_platform_list_shops', arguments: { keyword: String(A.tenantId) } }
  })
  assert.equal(shopsCall.json.result.isError, false)
  const shopsData = JSON.parse(shopsCall.json.result.content[0].text)
  assert.ok(shopsData.list.some((s) => Number(s.tenantId) === Number(A.tenantId)), '平台 MCP 应查到真实门店 A')

  // 平台只读密钥指定 tenantId 巡检 A 店财务摘要（验证显式 setIgnore(false) 隔离准确）
  const platShopFin = await mcpCall(platReadTok.rawToken, {
    jsonrpc: '2.0',
    id: 7,
    method: 'tools/call',
    params: { name: '1kb_shop_get_finance_summary', arguments: { tenantId: A.tenantId, range: 'today' } }
  })
  assert.equal(platShopFin.json.result.isError, false, `平台巡检单店失败: ${platShopFin.text}`)
  const finA = JSON.parse(platShopFin.json.result.content[0].text)
  assert.equal(Number(finA.tenantId), Number(A.tenantId))

  // A 店密钥查本店简报正常；跨店查 B 店被硬拒；调平台工具被硬拒
  const shopBriefOk = await mcpCall(shopTokA.rawToken, {
    jsonrpc: '2.0',
    id: 8,
    method: 'tools/call',
    params: { name: '1kb_shop_get_daily_brief', arguments: {} }
  })
  assert.equal(shopBriefOk.json.result.isError, false, `A店查简报失败: ${shopBriefOk.text}`)

  const crossTenantDeny = await mcpCall(shopTokA.rawToken, {
    jsonrpc: '2.0',
    id: 9,
    method: 'tools/call',
    params: { name: '1kb_shop_get_daily_brief', arguments: { tenantId: B.tenantId } }
  })
  assert.equal(crossTenantDeny.json.result.isError, true, 'A店密钥严禁跨店查B店')

  const shopPlatDeny = await mcpCall(shopTokA.rawToken, {
    jsonrpc: '2.0',
    id: 10,
    method: 'tools/call',
    params: { name: '1kb_platform_list_shops', arguments: {} }
  })
  assert.equal(shopPlatDeny.json.result.isError, true, '门店密钥严禁调平台接口')

  // 平台只读密钥调高危软冻结被拒
  const readWriteDeny = await mcpCall(platReadTok.rawToken, {
    jsonrpc: '2.0',
    id: 11,
    method: 'tools/call',
    params: { name: '1kb_platform_set_shop_freeze', arguments: { tenantId: A.tenantId, frozen: true } }
  })
  assert.equal(readWriteDeny.json.result.isError, true, 'read 档位密钥严禁调写操作')
})

test('3. 高危操控二步确认防篡改/防重放 + 真实软冻结生效 + 审计留痕 + 瞬时吊销', async () => {
  const highTok = ok(await post(ctx.root, '/bar/mcp/tokens/create', { name: 'BossMuseHigh', riskCap: 'high' }), '签发高权密钥')
  createdTokenIds.push(highTok.id)

  // Step 1：无 confirmToken 仅返回预演与确认码，不冻结 A 店
  const dry = await mcpCall(highTok.rawToken, {
    jsonrpc: '2.0',
    id: 21,
    method: 'tools/call',
    params: {
      name: '1kb_platform_set_shop_freeze',
      arguments: { tenantId: A.tenantId, frozen: true, reason: 'MCP测试软冻结' }
    }
  })
  assert.equal(dry.json.result.isError, false)
  const dryPayload = JSON.parse(dry.json.result.content[0].text)
  assert.equal(dryPayload.status, 'CONFIRMATION_REQUIRED')
  assert.ok(dryPayload.confirmToken.startsWith('cfm_'))

  // A 店仍未冻结（可正常写入分类）
  ok(await post(A, '/bar/category/create', { name: '预演期仍可建分类' }), '预演期A店不应被冻结')

  // 篡改攻击：拿着冻结 A 的 confirmToken 试图偷偷冻结 B -> 必须失败且销毁该 token
  const tamper = await mcpCall(highTok.rawToken, {
    jsonrpc: '2.0',
    id: 22,
    method: 'tools/call',
    params: {
      name: '1kb_platform_set_shop_freeze',
      arguments: { tenantId: B.tenantId, frozen: true, reason: 'MCP测试软冻结', confirmToken: dryPayload.confirmToken }
    }
  })
  assert.equal(tamper.json.result.isError, true)
  assert.ok(tamper.json.result.content[0].text.includes('1100058004'))

  // 重放已销毁的 confirmToken 冻结 A -> 必须失败
  const replay = await mcpCall(highTok.rawToken, {
    jsonrpc: '2.0',
    id: 23,
    method: 'tools/call',
    params: {
      name: '1kb_platform_set_shop_freeze',
      arguments: { tenantId: A.tenantId, frozen: true, reason: 'MCP测试软冻结', confirmToken: dryPayload.confirmToken }
    }
  })
  assert.equal(replay.json.result.isError, true)

  // 正常两步闭环：重新预演 -> 用原参数+确认码执行冻结
  const dry2 = await mcpCall(highTok.rawToken, {
    jsonrpc: '2.0',
    id: 24,
    method: 'tools/call',
    params: {
      name: '1kb_platform_set_shop_freeze',
      arguments: { tenantId: A.tenantId, frozen: true, reason: 'MCP确认冻结' }
    }
  })
  const cfm2 = JSON.parse(dry2.json.result.content[0].text).confirmToken

  const execFreeze = await mcpCall(highTok.rawToken, {
    jsonrpc: '2.0',
    id: 25,
    method: 'tools/call',
    params: {
      name: '1kb_platform_set_shop_freeze',
      arguments: { tenantId: A.tenantId, frozen: true, reason: 'MCP确认冻结', confirmToken: cfm2 }
    }
  })
  assert.equal(execFreeze.json.result.isError, false, `二步确认冻结失败: ${execFreeze.text}`)
  const frozenResult = JSON.parse(execFreeze.json.result.content[0].text)
  assert.equal(frozenResult.frozen, true)

  // 验证真实软冻结守卫生效（写拦截 1100057001，读放行；且店主仍可应急吊销泄露密钥，不可新签发）
  const blockedWrite = await post(A, '/bar/category/create', { name: '冻结后禁建' })
  assert.equal(blockedWrite.code, 1100057001, '冻结后应拦截门店写操作')
  ok(await get(A, '/bar/category/list'), '冻结后仍放行门店只读查账')
  const frozenCreateTok = await post(A, '/bar/mcp/tokens/create', { name: '冻结期禁签' })
  assert.equal(frozenCreateTok.code, 1100057001, '冻结期不得新签 MCP 密钥')
  const listAForRevoke = ok(await get(A, '/bar/mcp/tokens'), '冻结期查本店密钥')
  const activeATok = listAForRevoke.find((x) => x.status === 1)
  assert.ok(activeATok, 'A店应有可应急吊销的密钥')
  ok(await post(A, '/bar/mcp/tokens/revoke', { id: activeATok.id }), '冻结期必须放行应急吊销泄露密钥')

  // 验证 P1-2：租户在 system_tenant 被禁用后，旧门店 MCP 密钥立即 401 失效
  const shopTokB = ok(await post(B, '/bar/mcp/tokens/create', { name: 'ShopB-DisabledCheck' }), '签发B店密钥')
  createdTokenIds.push(shopTokB.id)
  sql(`UPDATE system_tenant SET status = 1 WHERE id = ${Number(B.tenantId)}`)
  try {
    const disabledCall = await mcpCall(shopTokB.rawToken, { jsonrpc: '2.0', id: 251, method: 'ping' })
    assert.equal(disabledCall.status, 401, '已禁用租户的旧 MCP 密钥必须立即返回 401')
  } finally {
    sql(`UPDATE system_tenant SET status = 0 WHERE id = ${Number(B.tenantId)}`)
  }

  // 验证审计日志已写入 [MCP:BossMuseHigh]
  const logs = sql(`SELECT summary FROM bar_staff_op_log WHERE tenant_id = 1 AND action_type = 'MCP_SHOP_FREEZE' AND target_id = ${Number(A.tenantId)} ORDER BY id DESC LIMIT 1`)
  assert.ok(String(logs).includes('[MCP:BossMuseHigh]'), `审计日志应含 [MCP:BossMuseHigh]，实际: ${logs}`)

  // 二步解冻恢复 A 店
  const dryUn = await mcpCall(highTok.rawToken, {
    jsonrpc: '2.0',
    id: 26,
    method: 'tools/call',
    params: { name: '1kb_platform_set_shop_freeze', arguments: { tenantId: A.tenantId, frozen: false } }
  })
  const cfmUn = JSON.parse(dryUn.json.result.content[0].text).confirmToken
  const execUn = await mcpCall(highTok.rawToken, {
    jsonrpc: '2.0',
    id: 27,
    method: 'tools/call',
    params: { name: '1kb_platform_set_shop_freeze', arguments: { tenantId: A.tenantId, frozen: false, confirmToken: cfmUn } }
  })
  assert.equal(execUn.json.result.isError, false)

  // 一键吊销后瞬时失效
  ok(await post(ctx.root, '/bar/mcp/tokens/revoke', { id: highTok.id }), '吊销密钥')
  const afterRevoke = await mcpCall(highTok.rawToken, { jsonrpc: '2.0', id: 28, method: 'ping' })
  assert.equal(afterRevoke.status, 401, '密钥吊销后应立刻返回 401')
})

test('4. 本地零依赖 stdio 桥接脚本（mcp-bridge.mjs）端到端握手通过', async () => {
  const tok = ok(await post(ctx.root, '/bar/mcp/tokens/create', { name: 'StdioBridgeTest', riskCap: 'read' }), '签发桥接测试密钥')
  createdTokenIds.push(tok.id)

  const bridgePath = join(here, '..', 'admin-web', 'public', 'mcp-bridge.mjs')
  const lines = await new Promise((resolve, reject) => {
    const child = spawn(process.execPath, [bridgePath], {
      env: { ...process.env, ONEKB_MCP_URL: `${BASE}/bar/mcp`, ONEKB_MCP_TOKEN: tok.rawToken },
      stdio: ['pipe', 'pipe', 'pipe']
    })
    let out = ''
    let err = ''
    child.stdout.on('data', (d) => {
      out += d.toString()
      const arr = out.trim().split('\n').filter(Boolean)
      if (arr.length >= 2) {
        child.kill('SIGTERM')
        resolve(arr)
      }
    })
    child.stderr.on('data', (d) => { err += d.toString() })
    child.on('exit', () => {
      const arr = out.trim().split('\n').filter(Boolean)
      if (arr.length >= 2) resolve(arr)
      else reject(new Error(`bridge exited early: stdout=${out} stderr=${err}`))
    })
    child.stdin.write(JSON.stringify({ jsonrpc: '2.0', id: 101, method: 'initialize', params: {} }) + '\n')
    child.stdin.write(JSON.stringify({ jsonrpc: '2.0', id: 102, method: 'tools/list' }) + '\n')
    setTimeout(() => {
      child.kill('SIGTERM')
      reject(new Error(`bridge timeout: stdout=${out} stderr=${err}`))
    }, 8000)
  })

  const r1 = JSON.parse(lines[0])
  const r2 = JSON.parse(lines[1])
  assert.equal(r1.id, 101)
  assert.equal(r1.result.serverInfo.name, '1kb-pos-mcp')
  assert.equal(r2.id, 102)
  assert.equal(r2.result.tools.length, 8)
})
