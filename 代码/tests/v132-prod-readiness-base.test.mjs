// v1.3.2 真店记账型试营业就绪底座（Opus 5.5 路线图第 1 步）E2E 测试
// 覆盖：
//   1) 生产上线安全体检（/bar/pay/platform/security-check）新增真实短信通道与云打印真密钥红线检查
//   2) 收银验证码发送审计落库：真实通道标识（channel）+ STATUS_MOCK 状态 + 严禁落库明文 OTP
//   3) 云打印失败任务指数退避自动补打（BarPrinterRetryJob）：
//      - 默认 includeMock=false 不触碰沙盒任务（与生产严格隔离）
//      - 未满 15 秒退避窗严格跳过，不提前乱打
//      - 满退避窗后精确自动补打成功并递增 retry_count（CAS 防双打）
//      - 已停用打印机 / 已达自动重试上限(3次)的任务严格跳过
//      - 平台手工补打接口（/bar/printer/platform/retry-sweep）非超管严禁越权调用
//   4) MCP 资金写操作（1kb_platform_refund_orphan）默认硬关闭：tools/list 不暴露 + tools/call 硬拦截 1100058002
//   5) 财务报表跨度上限守卫（BarReportService）：超上限区间返回 OUTPUT_DATE_INVALID (1100013040)
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { BASE, call, createShops, setModules, sql } from './lib.mjs'

let ctx, A
const createdMcpTokenIds = []

const ok = (r, what) => {
  assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`)
  return r.data
}
const post = (who, path, body, query) => call('POST', path, { ...who, body, query })
const get = (who, path, query) => call('GET', path, { ...who, query })

async function mcpCall(rawToken, rpcBody) {
  const res = await fetch(`${BASE}/bar/mcp`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Accept: 'application/json',
      Authorization: `Bearer ${rawToken}`,
    },
    body: JSON.stringify(rpcBody),
  })
  const text = await res.text()
  return { status: res.status, json: text ? JSON.parse(text) : null, text }
}

before(async () => {
  ctx = await createShops(['A'], 'v132试营业底座')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'member'], true)
})

after(async () => {
  for (const id of createdMcpTokenIds) {
    try {
      sql(`DELETE FROM bar_mcp_token WHERE id = ${Number(id)}`)
    } catch {
      // ignore
    }
  }
  await ctx.cleanup()
})

test('1) 安全体检报告校验真实短信通道与已启用云打印机真密钥红线', async () => {
  // 先查基线安全体检报告
  const baseRep = ok(await get(ctx.root, '/bar/pay/platform/security-check'), '查询基线安全体检')
  assert.equal(baseRep.smsProvider, 'mock', '本机默认短信 provider 应为 mock')
  assert.equal(baseRep.smsLiveConfigured, false, '本机未配真实短信商时 smsLiveConfigured 应为 false')
  assert.ok(Array.isArray(baseRep.livePrinterVendors), '应返回 livePrinterVendors 数组')
  assert.ok(Array.isArray(baseRep.unconfiguredPrinterVendors), '应返回 unconfiguredPrinterVendors 数组')
  assert.ok(
    baseRep.failures.some((f) => f.includes('真实验证码短信通道未就绪')),
    `failures 应包含真实短信通道告警，实际：${JSON.stringify(baseRep.failures)}`
  )

  // 新增并启用 1 台本机未配真实密钥的 xpyun 打印机 -> 应被安全体检准确标出
  const pid = ok(await post(A, '/bar/printer/create', {
    name: 'v132红线检测机',
    vendor: 'xpyun',
    sn: 'V132-GUARD-01',
    paperWidth: 80,
    copies: 1,
    enabled: true,
    sceneCashier: true,
  }), '创建启用态云打印机')
  try {
    const withPrinter = ok(await get(ctx.root, '/bar/pay/platform/security-check'), '查启用打印机后的安全体检')
    assert.ok(
      withPrinter.unconfiguredPrinterVendors.includes('xpyun'),
      `启用未配密钥的 xpyun 后应出现在 unconfiguredPrinterVendors，实际：${JSON.stringify(withPrinter.unconfiguredPrinterVendors)}`
    )
    assert.ok(
      Array.isArray(withPrinter.warnings) && withPrinter.warnings.some((w) => w.includes('云厂商密钥') && w.includes('xpyun')),
      `warnings 应包含 xpyun 未配密钥运行时告警（不阻断多租户 JVM 启动），实际：${JSON.stringify(withPrinter.warnings)}`
    )
  } finally {
    ok(await post(A, '/bar/printer/toggle', { id: pid, enabled: false }), '停用检测打印机')
    ok(await post(A, '/bar/printer/delete', { id: pid }), '删除检测打印机')
  }
})

test('2) 验证码短信审计落库记录真实通道标识与状态且严禁存储明文 OTP', async () => {
  const phone = '138' + String(Date.now()).slice(-8)
  const sendRes = ok(await post(A, '/bar/member/sms-send', { phone, scene: 'member_pay' }), '发送会员扣卡验证码')
  assert.ok(sendRes.mockCode && /^\d{6}$/.test(sendRes.mockCode), '本机 local 应返回 6 位 mockCode')

  // 非白名单场景继续严格拦截
  const badScene = await post(A, '/bar/member/sms-send', { phone, scene: 'shop_register' })
  assert.notEqual(badScene.code, 0, '会员短信接口严禁发送非白名单公开场景')

  // 校验 bar_sms_log 异步落库记录（channel=mock, status=1 STATUS_MOCK, 不含明文 OTP）
  let rowText = ''
  for (let i = 0; i < 15; i++) {
    const rows = sql(
      `SELECT CONCAT(status, '|', channel, '|', content) FROM bar_sms_log `
      + `WHERE tenant_id = ${Number(A.tenantId)} AND biz_type = 'member_pay_code' AND phone_tail = '${phone.slice(-4)}' `
      + `ORDER BY id DESC LIMIT 1`
    )
    rowText = (rows[0] || '').trim()
    if (rowText) break
    await new Promise((r) => setTimeout(r, 120))
  }
  assert.ok(rowText, 'bar_sms_log 应写入验证码审计流水')
  const [statusStr, channel, ...contentParts] = rowText.split('|')
  const content = contentParts.join('|')
  assert.equal(statusStr, '1', `本机模拟发送状态应为 STATUS_MOCK(1)，实际：${statusStr}`)
  assert.equal(channel, 'mock', `本机模拟发送 channel 应为 mock，实际：${channel}`)
  assert.ok(content.includes('******'), `内容应含脱敏占位符，实际：${content}`)
  assert.ok(!content.includes(sendRes.mockCode), `bar_sms_log 严禁泄露明文验证码 ${sendRes.mockCode}`)
})

test('3) 云打印失败任务指数退避自动补打（防提前重打/防越权/尊重停用与3次自动上限）', async () => {
  // 3.1 鉴权：普通门店老板无权触发平台级自动补打扫描
  const unauthSweep = await post(A, '/bar/printer/platform/retry-sweep', undefined, { includeMock: true })
  assert.notEqual(unauthSweep.code, 0, '普通店主严禁调用平台自动补打扫描接口')

  // 3.2 创建 3 台沙盒失败打印机：
  //   - pRecover：首打失败、第 2 次重试成功
  //   - pDisabled：首打失败后立刻停用打印机（自动补打必须跳过）
  //   - pCap：恒失败机，手工/SQL 置为 retry_count=3（已达自动上限，自动补打必须跳过）
  const pRecover = ok(await post(A, '/bar/printer/create', {
    name: '自动补打恢复机', vendor: 'xpyun', sn: 'MOCKFAIL_ONCE_AUTO01',
    paperWidth: 80, copies: 1, enabled: true, sceneCashier: true,
  }), '建自动恢复机')
  const pDisabled = ok(await post(A, '/bar/printer/create', {
    name: '停用跳过机', vendor: 'xpyun', sn: 'MOCKFAIL_ONCE_DIS02',
    paperWidth: 80, copies: 1, enabled: true, sceneCashier: true,
  }), '建停用跳过机')
  const pCap = ok(await post(A, '/bar/printer/create', {
    name: '上限跳过机', vendor: 'xpyun', sn: 'MOCKFAIL_CAP03',
    paperWidth: 80, copies: 1, enabled: true, sceneCashier: true,
  }), '建上限跳过机')

  try {
    const jRec = ok(await post(A, '/bar/printer/test-print', { id: pRecover }), '触发可恢复失败任务')
    assert.equal(jRec.ok, false)
    const jDis = ok(await post(A, '/bar/printer/test-print', { id: pDisabled }), '触发停用机失败任务')
    assert.equal(jDis.ok, false)
    const jCap = ok(await post(A, '/bar/printer/test-print', { id: pCap }), '触发上限机失败任务')
    assert.equal(jCap.ok, false)

    // 停用 pDisabled，并将 jCap 标记为已自动重试 3 次
    ok(await post(A, '/bar/printer/toggle', { id: pDisabled, enabled: false }), '停用 pDisabled')
    sql(`UPDATE bar_print_job SET retry_count = 3, update_time = DATE_SUB(NOW(), INTERVAL 300 SECOND) WHERE id = ${Number(jCap.jobId)}`)
    sql(`UPDATE bar_print_job SET update_time = DATE_SUB(NOW(), INTERVAL 60 SECOND) WHERE id = ${Number(jDis.jobId)}`)

    // (a) 默认 includeMock=false 不应碰沙盒失败任务（确保定时任务只扫真机不干扰本机测试）
    const sweepProdMode = ok(await post(ctx.root, '/bar/printer/platform/retry-sweep', undefined, { includeMock: false }), '无 mock 模式扫描')
    assert.equal(sweepProdMode, 0, 'includeMock=false 时不应重试沙盒任务')

    // (b) 刚失败的 jRec 尚未满 15 秒指数退避窗口 -> includeMock=true 也必须跳过
    const sweepTooEarly = ok(await post(ctx.root, '/bar/printer/platform/retry-sweep', undefined, { includeMock: true }), '未满退避窗扫描')
    assert.equal(sweepTooEarly, 0, '未满 15s 退避窗的任务以及停用/达上限任务均应跳过')

    // (c) 将 jRec 的 update_time 回拨 20 秒（超过第 1 次 15 秒退避窗）-> 精确只重试 jRec 1 条并成功恢复
    sql(`UPDATE bar_print_job SET update_time = DATE_SUB(NOW(), INTERVAL 20 SECOND) WHERE id = ${Number(jRec.jobId)}`)
    const sweepDue = ok(await post(ctx.root, '/bar/printer/platform/retry-sweep', undefined, { includeMock: true }), '到期自动补打扫描')
    assert.equal(sweepDue, 1, '应精确只自动补打到期且启用的 jRec 1 条')

    // 核验 3 条任务的最终状态
    const recRow = (sql(`SELECT CONCAT(status, '|', retry_count) FROM bar_print_job WHERE id = ${Number(jRec.jobId)}`)[0] || '').trim()
    const disRow = (sql(`SELECT CONCAT(status, '|', retry_count) FROM bar_print_job WHERE id = ${Number(jDis.jobId)}`)[0] || '').trim()
    const capRow = (sql(`SELECT CONCAT(status, '|', retry_count) FROM bar_print_job WHERE id = ${Number(jCap.jobId)}`)[0] || '').trim()
    assert.equal(recRow, '1|1', `jRec 应自动补打成功且 retry_count=1，实际：${recRow}`)
    assert.equal(disRow, '2|0', `停用打印机的任务绝不可自动补打，实际：${disRow}`)
    assert.equal(capRow, '2|3', `已达自动重试 3 次上限的任务不可继续自动补打，实际：${capRow}`)

    // (d) L3 红队回归（P0-3 / P1-2）：验证 STATUS_PENDING 滞留判定以 update_time 为准，防止在途重试被并发双打
    const jInFlight = ok(await post(A, '/bar/printer/test-print', { id: pRecover }), '触发滞留校验测试任务')
    assert.equal(jInFlight.ok, false)
    // 模拟任务 2 分钟前创建、但 1 秒前刚进入 STATUS_PENDING 正在调用云端 HTTP -> 自动补打与手工重试均必须拒绝抢占！
    sql(`UPDATE bar_print_job SET status = 0, retry_count = 1, create_time = DATE_SUB(NOW(), INTERVAL 120 SECOND), update_time = NOW() WHERE id = ${Number(jInFlight.jobId)}`)
    const sweepInFlight = ok(await post(ctx.root, '/bar/printer/platform/retry-sweep', undefined, { includeMock: true }), '在途重试扫描')
    assert.equal(sweepInFlight, 0, 'update_time 为刚刚的在途 STATUS_PENDING 任务绝不可被误判为滞留并发双打')
    const manualInFlight = await post(A, '/bar/printer/job/retry', { id: jInFlight.jobId })
    assert.equal(manualInFlight.code, 1100059047, `在途重试任务手工重点击必须被 PRINTER_JOB_NOT_RETRYABLE(1100059047) 拦截，实得 ${manualInFlight.code}`)

    // 将 update_time 也回拨 60 秒（真正超时滞留）-> 若门店处于平台软冻结态必须严格跳过（回归 Carbon P1-NEW-1 BIT(1) 过滤）
    sql(`UPDATE bar_print_job SET update_time = DATE_SUB(NOW(), INTERVAL 60 SECOND) WHERE id = ${Number(jInFlight.jobId)}`)
    ok(await post(ctx.root, '/bar/platform/shop-freeze', { tenantId: A.tenantId, frozen: true, reason: 'v132软冻结验证' }), '软冻结A店')
    try {
      const sweepFrozen = ok(await post(ctx.root, '/bar/printer/platform/retry-sweep', undefined, { includeMock: true }), '软冻结态扫描')
      assert.equal(sweepFrozen, 0, '软冻结门店的打印任务严禁在后台自动补打')
      const frozenShops = ok(await get(ctx.root, '/bar/platform/shops', { frozen: true, keyword: String(A.tenantId) }), '按frozen=true筛门店')
      assert.ok((frozenShops.list || []).some((s) => Number(s.tenantId) === Number(A.tenantId)), '平台总控按 frozen=true 应准确筛出软冻结门店')
    } finally {
      ok(await post(ctx.root, '/bar/platform/shop-freeze', { tenantId: A.tenantId, frozen: false, reason: '解除软冻结' }), '解冻A店')
    }

    // 解冻后 -> 自动补打精准接管并恢复成功
    const sweepStale = ok(await post(ctx.root, '/bar/printer/platform/retry-sweep', undefined, { includeMock: true }), '真正超时滞留扫描')
    assert.equal(sweepStale, 1, 'update_time 超过 45s 的真正滞留任务在解冻后应被自动补打接管恢复')
    const staleRow = (sql(`SELECT CONCAT(status, '|', retry_count) FROM bar_print_job WHERE id = ${Number(jInFlight.jobId)}`)[0] || '').trim()
    assert.equal(staleRow, '1|2', `真正滞留任务自动补打后应成功且 retry_count=2，实际：${staleRow}`)
  } finally {
    for (const pid of [pRecover, pDisabled, pCap]) {
      await post(A, '/bar/printer/toggle', { id: pid, enabled: false })
      await post(A, '/bar/printer/delete', { id: pid })
    }
  }
})

test('4) MCP 资金写操作（1kb_platform_refund_orphan）默认硬开关封堵', async () => {
  const critTok = ok(await post(ctx.root, '/bar/mcp/tokens/create', {
    name: 'v132-CriticalGateTest',
    riskCap: 'critical',
  }), '签发 critical 档位平台 MCP 密钥')
  createdMcpTokenIds.push(critTok.id)

  // tools/list 不应暴露已关闭的资金写工具
  const listRes = await mcpCall(critTok.rawToken, { jsonrpc: '2.0', id: 41, method: 'tools/list' })
  assert.equal(listRes.status, 200)
  const names = (listRes.json.result.tools || []).map((t) => t.name)
  assert.ok(!names.includes('1kb_platform_refund_orphan'), `默认关闭时 tools/list 不应暴露 1kb_platform_refund_orphan，实际：${names.join(',')}`)
  assert.ok(names.includes('1kb_platform_set_shop_freeze'), '其他非资金写平台工具应正常可见')

  // 直接强调 tools/call 也必须被 MCP_TOKEN_FORBIDDEN(1100058002) 硬拦截
  const callRes = await mcpCall(critTok.rawToken, {
    jsonrpc: '2.0',
    id: 42,
    method: 'tools/call',
    params: { name: '1kb_platform_refund_orphan', arguments: { payTxnId: 999999 } },
  })
  assert.equal(callRes.status, 200)
  assert.equal(callRes.json.result.isError, true, '强调资金写工具必须返回 isError=true')
  assert.ok(
    callRes.json.result.content[0].text.includes('1100058002'),
    `应返回 MCP_TOKEN_FORBIDDEN(1100058002)，实际：${callRes.json.result.content[0].text}`
  )
})

test('5) 财务报表跨度上限校验：合法单日放行、超上限跨度拦截 OUTPUT_DATE_INVALID', async () => {
  const todayRep = ok(await get(A, '/bar/report/biz'), '查询默认营业日营业报表应成功')
  const bizToday = todayRep.toDate || todayRep.fromDate
  assert.ok(bizToday && /^\d{4}-\d{2}-\d{2}$/.test(bizToday), `应返回合法营业日，实际：${bizToday}`)
  ok(await get(A, '/bar/report/biz', { fromDate: bizToday, toDate: bizToday }), '查询指定单日营业报表应成功')

  // 超过 366 天的大跨度必须被拦截
  const [y, m, day] = bizToday.split('-').map(Number)
  const d = new Date(Date.UTC(y, m - 1, day))
  d.setUTCDate(d.getUTCDate() - 400)
  const from400 = d.toISOString().slice(0, 10)
  const tooWide = await get(A, '/bar/report/biz', { fromDate: from400, toDate: bizToday })
  assert.equal(tooWide.code, 1100013040, `超上限报表区间应返回 OUTPUT_DATE_INVALID(1100013040)，实得 ${tooWide.code} ${tooWide.msg}`)
})
