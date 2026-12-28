// v1.3.3 全仓跨租户防串店扩展回归（P1-7 拉网审计 6 大攻击面）+ 停用/过期门店桌码封堵 + 平台拦截器纵深防御
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { BASE, call, createShops, addStaff, setModules, sql, rid } from './lib.mjs'

let ctx, A, B, staffA
let areaA, tableA1, qrA1, catA, prodA
let areaB, tableB1, qrB1, catB, prodB
const createdMcpTokenIds = []
const createdAgentIds = []

const ok = (r, what) => {
  assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`)
  return r.data
}
const post = (who, path, body, query, headers) => call('POST', path, { ...who, body, query, headers })
const get = (who, path, query, headers) => call('GET', path, { ...who, query, headers })

// 最小 1x1 合法 PNG 像素图（通过真实魔数与图片类型校验）
const TINY_PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=',
  'base64'
)

before(async () => {
  ctx = await createShops(['A', 'B'], 'v133隔离回归')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'member', 'ai'], true)
  await setModules(ctx.root, B, ['wine', 'member', 'ai'], true)
  staffA = await addStaff(A, '普通服务员', { canAdmin: false, canCash: true })

  areaA = ok(await post(A, '/bar/area/create', { name: 'A区' }), 'A建区')
  const tIdsA = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'G', start: 1, count: 1, seats: 4 }), 'A建桌')
  tableA1 = tIdsA[0]
  const listA = ok(await get(A, '/bar/table/list'), 'A查桌')
  qrA1 = listA.find((t) => t.id === tableA1)?.qrToken
  assert.ok(qrA1, 'A1应有qrToken')
  catA = ok(await post(A, '/bar/category/create', { name: '鸡尾酒' }), 'A建类')
  prodA = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '金汤力', price: 5800 }), 'A建品')

  areaB = ok(await post(B, '/bar/area/create', { name: 'B区' }), 'B建区')
  const tIdsB = ok(await post(B, '/bar/table/batch-create', { areaId: areaB, prefix: 'H', start: 1, count: 1, seats: 4 }), 'B建桌')
  tableB1 = tIdsB[0]
  const listB = ok(await get(B, '/bar/table/list'), 'B查桌')
  qrB1 = listB.find((t) => t.id === tableB1)?.qrToken
  assert.ok(qrB1, 'B1应有qrToken')
  catB = ok(await post(B, '/bar/category/create', { name: 'B店特调' }), 'B建类')
  prodB = ok(await post(B, '/bar/product/create', { categoryId: catB, name: 'B店莫吉托', price: 4800 }), 'B建品')
})

after(async () => {
  for (const id of createdMcpTokenIds) {
    try { sql(`DELETE FROM bar_mcp_token WHERE id = ${Number(id)}`) } catch {}
  }
  for (const id of createdAgentIds) {
    try { sql(`DELETE FROM bar_agent WHERE id = ${Number(id)}`) } catch {}
  }
  await ctx.cleanup()
})

test('1) 客人桌码跨店隔离 + 停用/过期/软冻结门店严格拦截旧桌码访问与下单', async () => {
  // 正常态可查菜单
  const menuOk = ok(await call('GET', '/bar/guest/menu', { query: { t: qrA1 } }), '正常态客人查菜单')
  assert.ok(menuOk && Array.isArray(menuOk.products), '应返回菜单商品')

  // 在 B 店产生一笔真实收款流水：B1 本桌可查，A1 跨店探测必须拒绝（真实跨租户 IDOR 隔离）
  const bGuestOrder = ok(await call('POST', '/bar/guest/order', {
    body: { t: qrB1, requestId: rid(), items: [{ productId: prodB, quantity: 1 }] },
  }), 'B1客人下单产生真实收款')
  const realPaymentIdB = Number(
    bGuestOrder?.paymentId
    || (sql(`SELECT id FROM bar_payment WHERE tenant_id = ${Number(B.tenantId)} ORDER BY id DESC LIMIT 1`)[0] || '').trim()
  )
  assert.ok(realPaymentIdB > 0, 'B店应生成真实 bar_payment 记录')
  const selfPayStatusB = ok(await call('GET', '/bar/guest/pay-status', { query: { t: qrB1, paymentId: realPaymentIdB } }), 'B1查自己真实流水应成功')
  assert.equal(selfPayStatusB.paid, true, 'B1真实支付流水应返回已付状态')
  const crossPayStatus = await call('GET', '/bar/guest/pay-status', { query: { t: qrA1, paymentId: realPaymentIdB } })
  assert.notEqual(crossPayStatus.code, 0, 'A1桌码跨店探测B店真实 paymentId 必须被拒')

  // 停用门店（system_tenant.status = 1）-> 旧桌码立刻报 GUEST_TABLE_INVALID(1100038001)
  sql(`UPDATE system_tenant SET status = 1 WHERE id = ${Number(A.tenantId)}`)
  try {
    const disabledMenu = await call('GET', '/bar/guest/menu', { query: { t: qrA1 } })
    assert.equal(disabledMenu.code, 1100038001, `已停用门店旧桌码应报 1100038001，实得 ${disabledMenu.code} ${disabledMenu.msg}`)
    const disabledCall = await call('POST', '/bar/guest/call', { body: { t: qrA1, text: '需要冰块' } })
    assert.equal(disabledCall.code, 1100038001, '已停用门店旧桌码呼叫应被拒')
  } finally {
    sql(`UPDATE system_tenant SET status = 0 WHERE id = ${Number(A.tenantId)}`)
  }

  // 过期门店（system_tenant.expire_time < NOW()）-> 旧桌码同样报 1100038001
  const oldExpire = (sql(`SELECT COALESCE(expire_time, '') FROM system_tenant WHERE id = ${Number(A.tenantId)}`)[0] || '').trim()
  sql(`UPDATE system_tenant SET expire_time = DATE_SUB(NOW(), INTERVAL 1 DAY) WHERE id = ${Number(A.tenantId)}`)
  try {
    const expiredMenu = await call('GET', '/bar/guest/menu', { query: { t: qrA1 } })
    assert.equal(expiredMenu.code, 1100038001, `已过期门店旧桌码应报 1100038001，实得 ${expiredMenu.code}`)
  } finally {
    if (oldExpire) sql(`UPDATE system_tenant SET expire_time = '${oldExpire}' WHERE id = ${Number(A.tenantId)}`)
    else sql(`UPDATE system_tenant SET expire_time = NULL WHERE id = ${Number(A.tenantId)}`)
  }

  // 软冻结门店 -> 客人端写操作（call/order）被拦截 SHOP_FROZEN(1100057001)
  ok(await post(ctx.root, '/bar/platform/shop-freeze', { tenantId: A.tenantId, frozen: true, reason: '冻结测客人端' }), '软冻结A店')
  try {
    const frozenOrder = await call('POST', '/bar/guest/order', {
      body: { t: qrA1, requestId: rid(), items: [{ productId: prodA, quantity: 1 }] },
    })
    assert.equal(frozenOrder.code, 1100057001, `软冻结门店客人下单应报 1100057001，实得 ${frozenOrder.code}`)
  } finally {
    ok(await post(ctx.root, '/bar/platform/shop-freeze', { tenantId: A.tenantId, frozen: false, reason: '解冻' }), '解冻A店')
  }
})

test('2) KYC 敏感证照短效签名防篡改、防跨店引用与普通员工硬拦截', async () => {
  // 普通员工无权查看 KYC 申请详情
  const staffKyc = await get(staffA, '/bar/kyc/apply-detail')
  assert.notEqual(staffKyc.code, 0, '普通员工不得访问门店 KYC 进件')

  // A 店上传营业执照拿到 fileId 和 signedViewUrl
  const form = new FormData()
  form.append('file', new Blob([TINY_PNG], { type: 'image/png' }), 'license.png')
  const upResp = await fetch(`${BASE}/bar/kyc/file-upload?bizType=license`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${A.token}`, 'tenant-id': String(A.tenantId) },
    body: form,
  }).then((r) => r.json())
  const uploaded = ok(upResp, 'A店上传营业执照')
  assert.ok(uploaded.fileId > 0 && uploaded.signedViewUrl, '应返回 fileId 与 signedViewUrl')

  // 篡改 signedViewUrl 的 tid 为 B 店 -> 必须 返回 403
  const tamperedTidUrl = uploaded.signedViewUrl.replace(`tid=${A.tenantId}`, `tid=${B.tenantId}`)
  const fullTamperUrl = tamperedTidUrl.startsWith('http')
    ? tamperedTidUrl
    : `${BASE.replace(/\/admin-api$/, '')}${tamperedTidUrl.startsWith('/admin-api') ? '' : '/admin-api'}${tamperedTidUrl}`
  const tamperStatus = (await fetch(fullTamperUrl)).status
  assert.equal(tamperStatus, 403, `篡改 KYC 签名链接 tid 必须返回 403，实得 ${tamperStatus}`)

  // B 店店主企图在 apply-save 引用 A 店的 licenseFileId -> 必须报 SENSITIVE_FILE_DENIED(1100054012)
  const crossRef = await post(B, '/bar/kyc/apply-save', {
    merchantName: '跨店盗用测试酒吧',
    licenseFileId: uploaded.fileId,
  })
  assert.equal(crossRef.code, 1100054012, `B店引用A店证照必须报 1100054012，实得 ${crossRef.code} ${crossRef.msg}`)
})

test('3) 平台接口三道拦截器 + visit-tenant-id 防越权 + MCP 跨店硬隔离', async () => {
  // 平台超管携带 visit-tenant-id 禁止访问全平台敏感接口（含新增 /bar/printer/platform/**）
  for (const [method, path] of [
    ['GET', '/bar/platform/shops'],
    ['GET', '/bar/kyc/platform/list'],
    ['GET', '/bar/agent/platform/list'],
    ['POST', '/bar/printer/platform/retry-sweep'],
  ]) {
    const r = await call(method, path, {
      ...ctx.root,
      headers: { 'visit-tenant-id': String(A.tenantId) },
    })
    assert.notEqual(r.code, 0, `携带 visit-tenant-id 访问 ${method} ${path} 必须被 BarVisitGuard 硬拦截`)
  }

  // 普通店主 A 试图直接调平台打印机补打接口 -> 必须被 BarPlatformApiGuard 拦截
  const shopCallPlat = await post(A, '/bar/printer/platform/retry-sweep')
  assert.notEqual(shopCallPlat.code, 0, '门店店主严禁调用 /bar/printer/platform/retry-sweep')

  // MCP 密钥跨店吊销拦截 + 夹带 visit-tenant-id 401
  const tokA = ok(await post(A, '/bar/mcp/tokens/create', { name: 'v133-ShopA' }), 'A店创建MCP密钥')
  createdMcpTokenIds.push(tokA.id)
  const revokeByB = await post(B, '/bar/mcp/tokens/revoke', { id: tokA.id })
  assert.notEqual(revokeByB.code, 0, 'B店严禁吊销A店MCP密钥')

  const visitMcp = await fetch(`${BASE}/bar/mcp`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${tokA.rawToken}`,
      'visit-tenant-id': String(B.tenantId),
    },
    body: JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'ping' }),
  })
  assert.equal(visitMcp.status, 401, 'MCP 请求夹带 visit-tenant-id 必须返回 401')
})

test('4) 代理商独立 X-Agent-Token 与门店 OAuth2 物理隔离 + 停用瞬时失效', async () => {
  const agentPhone = '136' + String(Date.now()).slice(-8)
  const agentPwd = 'Ag#133' + String(Date.now()).slice(-4)
  const ag = ok(await post(ctx.root, '/bar/agent/platform/create', {
    name: 'v133隔离代理',
    phone: agentPhone,
    password: agentPwd,
    rateBp: 15,
  }), '创建测试代理商')
  createdAgentIds.push(ag.id)

  const loginRes = ok(await call('POST', '/bar/agent/login', {
    body: { phone: agentPhone, password: agentPwd },
  }), '代理商登录')
  const agentToken = loginRes.agentToken || loginRes.token
  assert.ok(agentToken, '代理商登录应返回独立令牌')

  // 代理商 Token 调后台门店接口或平台接口均必须被拒
  const agToShop = await fetch(`${BASE}/bar/shop/me`, {
    headers: { Authorization: `Bearer ${agentToken}`, 'tenant-id': String(A.tenantId) },
  }).then((r) => r.json())
  assert.notEqual(agToShop.code, 0, '代理商 Token 不得访问门店后台接口')

  const agToPlat = await fetch(`${BASE}/bar/agent/platform/list`, {
    headers: { 'X-Agent-Token': agentToken },
  }).then((r) => r.json())
  assert.notEqual(agToPlat.code, 0, '代理商 Token 不得访问平台代理管理接口')

  // 门店店主 OAuth2 Token 调代理商看板必须被拒
  const shopToAg = await get(A, '/bar/agent/dashboard')
  assert.notEqual(shopToAg.code, 0, '门店店主 Token 不得访问代理商看板')

  // 平台停用代理商（status=2）后旧 X-Agent-Token 必须立即失效
  ok(await post(ctx.root, '/bar/agent/platform/status', { agentId: ag.id, status: 2 }), '停用测试代理商')
  const afterDisable = await fetch(`${BASE}/bar/agent/dashboard`, {
    headers: { 'X-Agent-Token': agentToken },
  })
  const afterBody = await afterDisable.json().catch(() => ({ code: afterDisable.status }))
  assert.ok(afterDisable.status === 401 || afterBody.code !== 0, '代理停用后旧 X-Agent-Token 必须立即失效')
})

test('5) 订阅账单跨店 IDOR 拦截 + unlock-by-sms 严禁指定或解锁平台租户 1', async () => {
  // 平台为 A 店初始化试用并创建 1 张人工续费/线上账单（或直接测跨店查任意他店 billId）
  ok(await post(ctx.root, '/bar/sub/platform/init-trial', { tenantId: A.tenantId }), '初始化A店试用订阅')
  const bill = ok(await post(ctx.root, '/bar/sub/platform/manual-renew', {
    tenantId: A.tenantId,
    kind: 1,
    periods: 1,
    amountFen: 200000,
    remark: 'v133跨店IDOR测试',
    requestId: rid(),
  }), '为A店建订阅账单')

  // B 店企图查询 A 店订阅账单状态 -> 必须报 SUB_BILL_NOT_EXISTS(1100052005)
  const crossBill = await get(B, '/bar/sub/bill-status', { billId: bill.id })
  assert.equal(crossBill.code, 1100052005, `B店查A店订阅账单必须报 1100052005，实得 ${crossBill.code} ${crossBill.msg}`)

  // 公开 unlock-by-sms 严禁指定 tenantId=1 试图解锁平台超管
  const testPhone = '135' + String(Date.now()).slice(-8)
  const sms = ok(await call('POST', '/bar/auth/unlock-sms-send', { body: { phone: testPhone } }), '发解锁验证码')
  const unlockPlat = await call('POST', '/bar/auth/unlock-by-sms', {
    body: { username: 'admin', phone: testPhone, code: sms.mockCode, tenantId: 1 },
  })
  assert.equal(unlockPlat.code, 1100048002, `指定 tenantId=1 解锁平台超管必须被拒(SMS_CODE_INVALID 1100048002)，实得 ${unlockPlat.code} ${unlockPlat.msg}`)
})

test('6) BarAuthController.clientIp 优先解析 X-Forwarded-For 右侧真实跳，伪造 X-Real-IP 与左侧 XFF 无法绕过限流', async () => {
  const realClientIp = `2001:db8:133::${(Date.now() & 0xffffff).toString(16)}`
  const otherClientIp = `2001:db8:133::${((Date.now() + 1) & 0xffffff).toString(16)}`
  let lockedCode = 0
  for (let i = 1; i <= 12; i++) {
    const spoofIp = `198.51.100.${i}`
    const r = await call('GET', '/bar/auth/shop-lookup', {
      query: { shopCode: `ZZ99${String(i).padStart(4, '0')}` },
      headers: {
        'X-Real-IP': spoofIp,
        'X-Forwarded-For': `${spoofIp}, ${realClientIp}`,
      },
    })
    if (r.code === 1100059061) {
      lockedCode = r.code
      break
    }
  }
  assert.equal(lockedCode, 1100059061,
    '连续 10 次无效企业号探测即便每次轮换伪造 X-Real-IP 与左侧 XFF，仍必须命中 realClientIp 限流(1100059061)')

  // 另一真实客户端 IP 不受影响，证明限流桶精准落在 realClientIp 而非误伤 127.0.0.1
  const otherRes = await call('GET', '/bar/auth/shop-lookup', {
    query: { shopCode: 'ZZ990099' },
    headers: { 'X-Forwarded-For': otherClientIp },
  })
  assert.notEqual(otherRes.code, 1100059061, '其他真实客户端 IP 不应被误锁')
})
