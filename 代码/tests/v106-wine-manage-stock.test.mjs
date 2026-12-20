// 1.0.6 Batch 2（#7/#8）自动化测试：
// 1) 岗位权限 canViewAllWine：关闭后员工不能拉全店存酒列表（list/manage 返回 needPhoneSearch=true），必须按手机号/后4位精确查询；
// 2) 全维筛选 manage（按手机号/酒卡号/姓名/酒名/整瓶/余瓶 + 从最近到过去排序 + 同批存酒 orderKey 归组）；
// 3) 存酒状况合并总存酒库 stock-stats（today/all + whole/partial + 单品 存酒数/取酒数/过期数/净增数）+ stock-detail 存/取明细下钻；
// 4) 权限越权拦截：无 canViewAllWine 且无 canSeeSales 的普通员工不能拉全店 stock-stats。
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, rid } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, staff, posId, p1, p2
const phone1 = '13910607711'
const phone2 = '13910608822'

before(async () => {
  ctx = await createShops(['A'], 'v106B2存取酒与存酒库')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['wine'])
  const catId = ok(await post(A, '/bar/category/create', { name: '洋酒', sort: 1 }), '建分类')
  p1 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '麦卡伦12年V106', price: 98000, status: 0, sort: 1 }), '建酒1')
  p2 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '尊尼获加黑方V106', price: 48000, status: 0, sort: 2 }), '建酒2')

  posId = ok(await post(A, '/bar/staff/position-create', {
    name: '限号查酒岗位',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建岗位')
  staff = await addStaff(A, 'v106w_' + Date.now().toString().slice(-5), '限号店员', posId)
})

after(async () => { if (ctx) await ctx.cleanup() })

test('1.0.6 Batch 2：存酒全维管理 + 限号查酒权限 + 存酒状况合并存酒库与明细下钻', async () => {
  // 1. 存入：客人1 存2瓶整瓶麦卡伦（同一 requestId → 同一个 orderKey），客人2 存1瓶余6成黑方
  const wIds1 = ok(await post(A, '/bar/wine/store', {
    productId: p1, customerName: '张总', customerPhone: phone1, remain: 100, count: 2, locker: 'A01', days: 30, requestId: rid(),
  }), '存整瓶×2')
  assert.equal(wIds1.length, 2)

  const wIds2 = ok(await post(A, '/bar/wine/store', {
    productId: p2, customerName: '李小姐', customerPhone: phone2, remain: 60, count: 1, locker: 'B02', days: 30, requestId: rid(),
  }), '存余瓶×1')
  assert.equal(wIds2.length, 1)

  // 2. 店主查 manage：返回全部 3 支，倒序排列，同批2支共用同一 orderKey
  const mgrAll = ok(await get(A, '/bar/wine/manage'), '店主查manage')
  assert.equal(mgrAll.canViewAll, true)
  assert.equal(mgrAll.needPhoneSearch, false)
  assert.equal(mgrAll.list.length, 3)
  const m1 = mgrAll.list.filter((x) => wIds1.includes(x.id))
  assert.equal(m1.length, 2)
  assert.equal(m1[0].orderKey, m1[1].orderKey, '同批存酒共用 orderKey')

  // 3. 整瓶 / 余瓶筛选（#7a / #8d）
  const onlyWhole = ok(await get(A, '/bar/wine/manage', { bottleType: 'whole' }), '查整瓶')
  assert.equal(onlyWhole.list.length, 2)
  const onlyPartial = ok(await get(A, '/bar/wine/manage', { bottleType: 'partial' }), '查余瓶')
  assert.equal(onlyPartial.list.length, 1)
  assert.equal(onlyPartial.list[0].customerName, '李小姐')

  // 4. 限号查酒员工（canViewAllWine=false）：不带手机号查 list/manage 均被拦回 needPhoneSearch=true
  const sList0 = ok(await get(staff, '/bar/wine/list'), '员工无号查list')
  assert.equal(sList0.canViewAll, false)
  assert.equal(sList0.needPhoneSearch, true)
  assert.equal(sList0.list.length, 0)

  const sMgr0 = ok(await get(staff, '/bar/wine/manage'), '员工无号查manage')
  assert.equal(sMgr0.canViewAll, false)
  assert.equal(sMgr0.needPhoneSearch, true)
  assert.equal(sMgr0.list.length, 0)

  // 带 4 位尾号可查对应客人，且不暴露完整手机号
  const sMgrHit = ok(await get(staff, '/bar/wine/manage', { phone: '7711' }), '员工按尾号查manage')
  assert.equal(sMgrHit.needPhoneSearch, false)
  assert.equal(sMgrHit.list.length, 2)
  assert.equal(sMgrHit.list[0].customerPhone, null, '非店主严禁返回完整手机号')
  assert.equal(sMgrHit.list[0].phoneTail, '7711')

  // 无查看全部存酒且无看营业数权限的员工不能查全店存酒库统计
  fail(await get(staff, '/bar/wine/stock-stats', { range: 'today' }), '无权查存酒库统计')

  // 5. 整支取走客人1的1瓶麦卡伦（#7b：remainAfter=0）
  ok(await post(A, '/bar/wine/take', {
    id: wIds1[0], customerPhone: phone1, remainAfter: 0, requestId: rid(),
  }), '整支取酒')

  // 6. 存酒状况合并总存酒库统计（#8a/b/c/d）
  const statsAll = ok(await get(A, '/bar/wine/stock-stats', { range: 'today', bottleType: 'all' }), '今日全部统计')
  assert.equal(statsAll.totalStock.total, 2, '总存酒库剩余2支')
  assert.equal(statsAll.totalStock.whole, 1, '总存酒库整瓶1支')
  assert.equal(statsAll.totalStock.partial, 1, '总存酒库余瓶1支')
  assert.equal(statsAll.rangeSummary.storedCount, 3)
  assert.equal(statsAll.rangeSummary.takenCount, 1)
  assert.equal(statsAll.rangeSummary.netDelta, 2)

  const rowMac = statsAll.items.find((x) => x.productName === '麦卡伦12年V106')
  assert.ok(rowMac, '找到麦卡伦统计行')
  assert.equal(rowMac.inStockCount, 1)
  assert.equal(rowMac.storedCount, 2)
  assert.equal(rowMac.takenCount, 1)
  assert.equal(rowMac.netDelta, 1)

  const statsPartial = ok(await get(A, '/bar/wine/stock-stats', { range: 'all', bottleType: 'partial' }), '总库余瓶筛选')
  assert.equal(statsPartial.items.length, 1)
  assert.equal(statsPartial.items[0].productName, '尊尼获加黑方V106')
  assert.equal(statsPartial.items[0].inStockCount, 1)

  // 7. 单品存酒/取酒明细下钻（#8e）+ 权限防绕过校验
  const storeDet = ok(await get(A, '/bar/wine/stock-detail', { kind: 'store', productName: '麦卡伦12年V106', range: 'today' }), '麦卡伦存酒明细')
  assert.equal(storeDet.length, 2)
  const takeDet = ok(await get(A, '/bar/wine/stock-detail', { kind: 'take', productName: '麦卡伦12年V106', range: 'today' }), '麦卡伦取酒明细')
  assert.equal(takeDet.length, 1)
  assert.equal(takeDet[0].wineId, wIds1[0])

  // P1-1/P1-2 回归：canSeeSales=true 但 canViewAllWine=false 不能穿透 stock-stats；非店主不能查 kind=take 已取完明细
  const posSalesNoWine = ok(await post(A, '/bar/staff/position-create', {
    name: '看营业但限号查酒',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: false,
    canSeeSales: true, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建看营业限号岗')
  const sNoWine = await addStaff(A, 'v106s_' + Date.now().toString().slice(-5), '销售限号', posSalesNoWine)
  fail(await get(sNoWine, '/bar/wine/stock-stats', { range: 'all' }), 'canSeeSales不可绕过canViewAllWine')

  const posViewWine = ok(await post(A, '/bar/staff/position-create', {
    name: '可看存酒普通岗',
    canVoid: false, canGift: false, giftLimited: false, giftCap: null, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true,
    canStoreWineDirect: true, canAuditWine: false, canViewAllWine: true,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
  }), '建可看存酒岗')
  const sViewWine = await addStaff(A, 'v106v_' + Date.now().toString().slice(-5), '存酒岗员工', posViewWine)
  const sStoreDet = ok(await get(sViewWine, '/bar/wine/stock-detail', { kind: 'store', productName: '麦卡伦12年V106', range: 'today' }), '可看存入明细')
  assert.equal(sStoreDet.length, 2, '1.0.9 P1-6：非店主存入明细含已取完瓶以对齐 stockStats.storedCount，仍严守脱敏不漏完整手机号')
  assert.ok(sStoreDet.every((r) => r.customerPhone === null), '非店主不漏完整手机号')
  fail(await get(sViewWine, '/bar/wine/stock-detail', { kind: 'take', productName: '麦卡伦12年V106', range: 'today' }), '非店主不可看已取完取酒明细')

  // 8. 1.0.7 批量存酒支持合法余量（如 50=余瓶0.5支）+ 严格拒绝非法余量（0/-20/55，严防静默放大成整瓶100）
  const partialBatchIds = ok(await post(A, '/bar/wine/store-batch', {
    customerName: '余瓶测试客', customerPhone: '13800001077', locker: 'P-07',
    items: [{ productId: p1, count: 1, remain: 50 }], requestId: rid(),
  }), '批量入柜余瓶0.5支')
  assert.equal(partialBatchIds.length, 1)
  const partialRes = ok(await get(A, '/bar/wine/manage', { phone: '13800001077' }), '查余瓶入柜记录')
  assert.equal(partialRes.list.length, 1)
  assert.equal(partialRes.list[0].remain, 50, '入柜余量精确落库50（余瓶0.5支）')
  fail(await post(A, '/bar/wine/store-batch', {
    customerName: '非法余量0', customerPhone: '13800001078',
    items: [{ productId: p1, count: 1, remain: 0 }], requestId: rid(),
  }), 'remain=0禁止静默放大成100')
  fail(await post(A, '/bar/wine/store-batch', {
    customerName: '非法余量55', customerPhone: '13800001079',
    items: [{ productId: p1, count: 1, remain: 55 }], requestId: rid(),
  }), 'remain=55非整十必须拦截')
})
