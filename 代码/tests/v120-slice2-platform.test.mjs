// 1.2.0 Slice 2：平台超管跨租户总览、门店软冻结写保护与放行只读、特约商户 KYC 跨店查询脱敏与短效鉴权看图测试
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { BASE, call, createShops, setModules, sql, visit } from './lib.mjs'

let ctx

before(async () => {
  ctx = await createShops(['A', 'B'], '120S2')
})

after(async () => {
  if (!ctx) return
  await call('POST', '/bar/platform/shop-freeze', {
    ...ctx.root,
    body: { tenantId: ctx.shops.A.tenantId, frozen: false }
  }).catch(() => {})
  sql(`DELETE FROM bar_merchant_apply WHERE tenant_id = ${Number(ctx.shops.A.tenantId)}`)
  sql(`DELETE FROM bar_sensitive_file WHERE tenant_id = ${Number(ctx.shops.A.tenantId)}`)
  await ctx.cleanup()
})

test('1. 越权拦截：非平台 super_admin（门店店主）严禁调 /bar/platform/* 与 /bar/kyc/platform/*', async () => {
  const { A, B } = ctx.shops
  const r1 = await call('GET', '/bar/platform/shops', { ...A })
  assert.notEqual(r1.code, 0, '门店店主应被拦截 /bar/platform/shops')

  const r2 = await call('POST', '/bar/platform/shop-freeze', {
    ...A,
    body: { tenantId: B.tenantId, frozen: true, reason: '越权测试' }
  })
  assert.notEqual(r2.code, 0, '门店店主应被拦截 /bar/platform/shop-freeze')

  const r3 = await call('GET', '/bar/kyc/platform/list', { ...A })
  assert.notEqual(r3.code, 0, '门店店主应被拦截 /bar/kyc/platform/list')

  const r4 = await call('GET', '/bar/kyc/platform/detail', { ...A, query: { applyId: 1 } })
  assert.notEqual(r4.code, 0, '门店店主应被拦截 /bar/kyc/platform/detail')

  // L3 P0-1 回归：带 visit-tenant-id 巡检头访问任何平台跨租户接口，必须被 BarVisitGuard 硬拦（1100007031），严禁绕过 @PreAuthorize
  const patrolCtx = visit(ctx.root, A)
  for (const [p, q] of [
    ['/bar/platform/shops', { pageNo: 1, pageSize: 10 }],
    ['/bar/kyc/platform/list', { pageNo: 1, pageSize: 10 }],
    ['/bar/kyc/platform/detail', { applyId: 1 }],
    ['/bar/pay/platform/routes', undefined],
    ['/bar/sub/platform/global-threshold', undefined],
    ['/bar/agent/platform/list', undefined],
    ['/bar/module/shop-list', { tenantId: A.tenantId }]
  ]) {
    const pv = await call('GET', p, { ...patrolCtx, query: q })
    assert.equal(pv.code, 1100007031, `带巡检头访问平台接口 ${p} 必须被 1100007031 硬拦截，实际：${JSON.stringify(pv)}`)
  }
})

test('2. 跨租户分页总览：GET /bar/platform/shops 准确汇总两家新店且排除平台租户 1', async () => {
  const { A } = ctx.shops
  const res = await call('GET', '/bar/platform/shops', {
    ...ctx.root,
    query: { pageNo: 1, pageSize: 20, keyword: A.name }
  })
  assert.equal(res.code, 0, res.msg)
  assert.ok(res.data.total >= 1)
  const hit = res.data.list.find((x) => x.tenantId === A.tenantId)
  assert.ok(hit, '总览中应查到测试门店 A')
  assert.equal(hit.shopName, A.name)
  assert.equal(hit.ownerUsername, A.username)
  assert.equal(hit.frozen, false)
  assert.equal(typeof hit.channelRatioPct, 'number')
  assert.equal(typeof hit.pendingOrphanCount, 'number')

  const all = await call('GET', '/bar/platform/shops', { ...ctx.root, query: { pageNo: 1, pageSize: 200 } })
  assert.equal(all.code, 0)
  assert.ok(!all.data.list.some((x) => x.tenantId === 1), '总表严禁包含平台租户 1')
})

test('3. 软冻结闭环：禁冻租户1；冻结门店A拦写放读、不波及门店B、巡检可读不可写、解冻恢复写入', async () => {
  const { A, B } = ctx.shops
  const selfFreeze = await call('POST', '/bar/platform/shop-freeze', {
    ...ctx.root,
    body: { tenantId: 1, frozen: true, reason: '非法自冻' }
  })
  assert.equal(selfFreeze.code, 1100057002, '应禁止冻结平台租户 1')

  const fr = await call('POST', '/bar/platform/shop-freeze', {
    ...ctx.root,
    body: { tenantId: A.tenantId, frozen: true, reason: '测试风控冻结' }
  })
  assert.equal(fr.code, 0, fr.msg)
  assert.equal(fr.data.frozen, true)

  const meA = await call('GET', '/bar/shop/me', { ...A })
  assert.equal(meA.code, 0)
  assert.equal(meA.data.frozen, true)
  assert.equal(meA.data.frozenReason, '测试风控冻结')

  const readCat = await call('GET', '/bar/category/list', { ...A })
  assert.equal(readCat.code, 0, '冻结态应放行只读接口')

  const patrolMe = await call('GET', '/bar/shop/me', visit(ctx.root, A))
  assert.equal(patrolMe.code, 0, '平台只读巡检冻结门店应放行只读')
  const patrolWrite = await call('POST', '/bar/category/create', {
    ...visit(ctx.root, A),
    body: { name: '巡检写入拦截', sort: 1 }
  })
  assert.notEqual(patrolWrite.code, 0, '平台巡检必须拦写')

  // Carbon P1-3 回归：平台只读巡检下，严格只读的 AI 口语问数（POST /bar/ai/ask）应放行（不被 1100007026 误拦）
  await setModules(ctx.root, A, ['ai'])
  const patrolAiAsk = await call('POST', '/bar/ai/ask', {
    ...visit(ctx.root, A),
    body: { q: '今晚实收多少' }
  })
  assert.equal(patrolAiAsk.code, 0, '平台只读巡检调用只读 POST /bar/ai/ask 应放行，实际：' + JSON.stringify(patrolAiAsk))

  const writeBlocked = await call('POST', '/bar/category/create', {
    ...A,
    body: { name: '冻结写入拦截测试', sort: 1 }
  })
  assert.equal(writeBlocked.code, 1100057001, '冻结态必须拦截业务写操作，实际：' + JSON.stringify(writeBlocked))

  const writeB = await call('POST', '/bar/category/create', {
    ...B,
    body: { name: '乙店正常写入', sort: 1 }
  })
  assert.equal(writeB.code, 0, '未冻结门店 B 不应受门店 A 冻结影响：' + writeB.msg)

  const filtered = await call('GET', '/bar/platform/shops', {
    ...ctx.root,
    query: { frozen: true, keyword: A.name }
  })
  assert.equal(filtered.code, 0)
  assert.ok(filtered.data.list.some((x) => x.tenantId === A.tenantId && x.frozen === true))

  const unfr = await call('POST', '/bar/platform/shop-freeze', {
    ...ctx.root,
    body: { tenantId: A.tenantId, frozen: false }
  })
  assert.equal(unfr.code, 0)
  const writeAfter = await call('POST', '/bar/category/create', {
    ...A,
    body: { name: '解冻后恢复写入', sort: 1 }
  })
  assert.equal(writeAfter.code, 0, '解冻后应恢复正常写入：' + writeAfter.msg)
})

test('4. 平台 KYC 跨租户列表与详情脱敏 + 120s 短效加密证照鉴权看图', async () => {
  const { A } = ctx.shops
  const tinyPng = Buffer.from(
    '89504e470d0a1a0a0000000d49484452000000010000000108060000001f15c4890000000d49444154789c6360000000020001e221bc330000000049454e44ae426082',
    'hex'
  )
  const fd = new FormData()
  fd.append('bizType', 'license')
  fd.append('file', new Blob([tinyPng], { type: 'image/png' }), 'license.png')
  const upRes = await fetch(`${BASE}/bar/kyc/file-upload`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${A.token}`, 'tenant-id': String(A.tenantId) },
    body: fd
  }).then((r) => r.json())
  assert.equal(upRes.code, 0, '店主上传证照应成功：' + upRes.msg)
  const fileId = upRes.data.fileId

  const saveRes = await call('POST', '/bar/kyc/apply-save', {
    ...A,
    body: {
      merchantName: '1Kb测试酒馆有限公司',
      creditCode: '91310000MA1FL8XQ30',
      legalName: '张三丰',
      legalIdNo: '11010519491231002X',
      bankNo: '6222021001123456789',
      bankName: '中国工商银行',
      licenseFileId: fileId
    }
  })
  assert.equal(saveRes.code, 0, saveRes.msg)
  const applyId = saveRes.data.id

  const listRes = await call('GET', '/bar/kyc/platform/list', {
    ...ctx.root,
    query: { keyword: A.name }
  })
  assert.equal(listRes.code, 0, listRes.msg)
  const row = listRes.data.list.find((x) => x.id === applyId)
  assert.ok(row, '平台列表应查到刚提交的草稿')
  assert.ok(!JSON.stringify(row).includes('11010519491231002X'), '列表严禁泄露明文身份证')
  assert.ok(!JSON.stringify(row).includes('6222021001123456789'), '列表严禁泄露明文银行卡')
  assert.ok(row.legalIdMask.includes('****'))

  const detailRes = await call('GET', '/bar/kyc/platform/detail', {
    ...ctx.root,
    query: { applyId }
  })
  assert.equal(detailRes.code, 0, detailRes.msg)
  assert.ok(detailRes.data.licenseViewUrl && detailRes.data.licenseViewUrl.startsWith('/bar/kyc/file-view?'))
  assert.ok(!JSON.stringify(detailRes.data).includes('11010519491231002X'), '详情严禁泄露明文身份证')

  const imgResp = await fetch(`${BASE}${detailRes.data.licenseViewUrl}`)
  assert.equal(imgResp.status, 200, '合法短效签名看图应返回 200')
  const imgBuf = Buffer.from(await imgResp.arrayBuffer())
  assert.deepEqual(imgBuf, tinyPng, '解密后证照字节应与上传完全一致')

  const tamperedResp = await fetch(`${BASE}${detailRes.data.licenseViewUrl}tamper`)
  assert.equal(tamperedResp.status, 403, '篡改签名必须返回 403')
})
