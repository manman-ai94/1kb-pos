// 1.0.11 Batch 1 后端回归测试：
// - #18（3A 老板拍板）：修改代金券模板每桌限用张数 maxPerTable 后，已发未用的老券核销实时按最新模板限制生效
// - #2：智能取酒按酒卡号单查（不传 takeCode）可预览存酒订单，但绝不向非店主泄露 takeCode，实际取出仍强验取酒码
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, rid, addStaff } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, staff, areaId, tables, catId, prodId

before(async () => {
  ctx = await createShops(['A'], 'v1011Batch1回归')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['wine', 'member', 'promo'])
  staff = await addStaff(A, '吧台小李', { canCash: true, canVoid: false, canAdmin: false })
  areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  tables = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'B', start: 1, count: 2, seats: 4 }), '建桌台')
  catId = ok(await post(A, '/bar/category/create', { name: '洋酒', sort: 1 }), '建分类')
  prodId = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '轩尼诗VSOP', price: 30000, storagePolicy: 2, storageDays: 30 }), '建洋酒')
})

after(async () => { if (ctx) await ctx.cleanup() })

test('#18（3A）：修改代金券模板每桌限用张数 maxPerTable 后，已发未用老券立即按新上限拦截', async () => {
  const phone = '13900138811'
  const cardId = ok(await post(A, '/bar/member/create', { phone, name: '改限客人' }), '建卡')
  // 先建一个每桌限用 5 张的 50 元代金券模板并给客人发 3 张
  const tplId = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '满减50代金券', couponType: 2, totalStock: 100, faceValue: 5000,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    thresholdMode: 0, thresholdAmount: 0, maxPerTable: 5,
    allowScan: true, allowWaiter: true, allowCashier: true, enabled: true,
  }), '建代金券模板(限5张)')
  ok(await post(A, '/bar/member/coupon-issue', {
    cardId, items: [{ templateId: tplId, quantity: 3 }], requestId: rid('b18-iss'),
  }), '发3张代金券')
  const coupons = ok(await get(A, '/bar/member/coupons', { phone }), '查3张券')
  assert.equal(coupons.length, 3)

  // 修改模板将每桌限用张数改为 1 张
  ok(await post(A, '/bar/member/coupon-template-save', {
    id: tplId, name: '满减50代金券', couponType: 2, totalStock: 100, faceValue: 5000,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    thresholdMode: 0, thresholdAmount: 0, maxPerTable: 1,
    allowScan: true, allowWaiter: true, allowCashier: true, enabled: true,
  }), '修改模板每桌限1张')

  const oid = ok(await post(A, '/bar/order/open', { tableId: tables[0], guests: 2 }), '开桌B1')
  ok(await post(A, '/bar/order/place', { orderId: oid, items: [{ productId: prodId, quantity: 1 }], requestId: rid('b18-pl') }), '点1瓶300元')
  // 第 1 张老券允许核销
  ok(await post(A, '/bar/member/coupon-redeem-voucher', { orderId: oid, code: coupons[0].code }), '核销第1张')
  // 第 2 张老券必须被最新模板 maxPerTable=1 立即拦截！
  fail(await post(A, '/bar/member/coupon-redeem-voucher', { orderId: oid, code: coupons[1].code }), '改模板限1张后第2张老券必须被拦截')

  // 1.0.11-rc2 P1-1：同桌换另一个代金券模板 B（maxPerTable=1），绝不可被模板 A 的已用计数误杀！
  const tplB = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '另一张20代金券', couponType: 2, totalStock: 50, faceValue: 2000,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    thresholdMode: 0, thresholdAmount: 0, maxPerTable: 1,
    allowScan: true, allowWaiter: true, allowCashier: true, enabled: true,
  }), '建代金券模板B(限1张)')
  ok(await post(A, '/bar/member/coupon-issue', {
    cardId, items: [{ templateId: tplB, quantity: 2 }], requestId: rid('b18-issB'),
  }), '发2张模板B券')
  const couponsB = ok(await get(A, '/bar/member/coupons', { phone }), '查券').filter(x => x.templateId === tplB && x.status === 0)
  assert.equal(couponsB.length, 2)
  ok(await post(A, '/bar/member/coupon-redeem-voucher', { orderId: oid, code: couponsB[0].code }), '同桌首次核销模板B不应被模板A误杀')
  fail(await post(A, '/bar/member/coupon-redeem-voucher', { orderId: oid, code: couponsB[1].code }), '同桌第2张模板B必须被拦截')
})

test('#2：仅凭酒卡号查存酒订单预览不泄取酒码，取出仍强验取酒码', async () => {
  const phone = '13900138822'
  const wineIds = ok(await post(A, '/bar/wine/store-batch', {
    customerName: '存酒张总', customerPhone: phone,
    items: [{ productId: prodId, productName: '轩尼诗VSOP', count: 1, remain: 100, expireDays: 30 }],
    requestId: rid('b2-st'),
  }), '存酒')
  assert.ok(Array.isArray(wineIds) && wineIds.length === 1)
  // 店主查出卡号与真实取酒码
  const ownerList = ok(await get(A, '/bar/wine/smart-find', { phone }), '店主按号查')
  assert.equal(ownerList.length, 1)
  const cardNo = ownerList[0].cardNo
  const realCode = ownerList[0].takeCode
  assert.ok(cardNo && realCode)

  // 非店主仅输入酒卡号（不传 takeCode）点查询 -> 可看到酒水预览，但 takeCode 必须为 null 防泄码！
  const preview = ok(await get(staff, '/bar/wine/smart-find', { cardNo }), '非店主仅凭酒卡号查存酒订单')
  assert.equal(preview.length, 1)
  assert.equal(preview[0].productName, '轩尼诗VSOP')
  assert.equal(preview[0].takeCode, null, '仅凭酒卡号预览绝不可向非店主泄露取酒码')

  // 不带正确取酒码调用 smart-take 必须拦截
  fail(await post(staff, '/bar/wine/smart-take', {
    wineIds: [preview[0].id], verifyType: 'card', cardNo, takeCode: '000000', remainAfter: 0, requestId: rid('b2-bad'),
  }), '错取酒码取出必拦')

  // 带正确取酒码取出成功
  ok(await post(staff, '/bar/wine/smart-take', {
    wineIds: [preview[0].id], verifyType: 'card', cardNo, takeCode: realCode, remainAfter: 0, requestId: rid('b2-ok'),
  }), '正确取酒码取出成功')
})

test('rc2 P1-3：同酒卡多瓶共享取酒码，瓶1连错5次立即联动锁死整卡（瓶2不可继续爆破）', async () => {
  const phone = '13900138833'
  const wineIds = ok(await post(A, '/bar/wine/store-batch', {
    customerName: '两瓶李总', customerPhone: phone,
    items: [{ productId: prodId, productName: '轩尼诗VSOP', count: 2, remain: 100, expireDays: 30 }],
    requestId: rid('b2-multi'),
  }), '同单存2瓶')
  assert.equal(wineIds.length, 2)
  const ownerList = ok(await get(A, '/bar/wine/smart-find', { phone }), '店主查2瓶')
  const cardNo = ownerList[0].cardNo
  const realCode = ownerList[0].takeCode
  assert.equal(ownerList[0].cardNo, ownerList[1].cardNo)

  // 非店主对瓶 1 连续输错 5 次取酒码
  for (let i = 0; i < 5; i++) {
    fail(await post(staff, '/bar/wine/smart-take', {
      wineIds: [wineIds[0]], verifyType: 'card', cardNo, takeCode: '999999', remainAfter: 0, requestId: rid('b2-m' + i),
    }), `第${i + 1}次错码`)
  }
  // 此时拿同卡的瓶 2 即使传正确取酒码也必须被锁卡拦截（彻底堵死 5×N 爆破）
  const rLocked = await post(staff, '/bar/wine/smart-take', {
    wineIds: [wineIds[1]], verifyType: 'card', cardNo, takeCode: realCode, remainAfter: 0, requestId: rid('b2-m-lock'),
  })
  assert.notEqual(rLocked.code, 0, '瓶1错满5次后瓶2必须联动锁卡')
})
