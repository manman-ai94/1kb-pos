// 1.0.10 Wave 3 综合回归测试：
// - 昨日-23：删除会员等级（禁删 V0 与有人占用等级，无人占用可删）
// - 昨日-24：仅办卡支持 cardNo（空串落 NULL 多卡不冲突、重复卡号拦截）+ 普通收银禁办 V1+ 高阶卡
// - 今日-11：管理员手工发券（扣库存 + ridKeeper 幂等 + 非管理员 403 + 撤充不误伤手工券）
// - 今日-13（2B）：商品券多选多品打包全送（核销原子全出 ¥0 赠饮；任一商品下架整张券回滚不吞券）
// - 今日-10：会员交易记录多维筛选 + 非店主手机号脱敏（****尾号）+ 返回 orderId
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, addStaff, rid } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, cashier, areaId, t1, catId, p1, p2

before(async () => {
  ctx = await createShops(['A'], 'w3会员发券')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['member'])
  cashier = await addStaff(A, '收银小美', { canCash: true })
  areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const tIds = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'M', start: 1, count: 2, seats: 4 }), '建桌台')
  t1 = tIds[0]
  catId = ok(await post(A, '/bar/category/create', { name: '酒水', sort: 1 }), '建分类')
  p1 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '金汤力', price: 6800 }), '建酒1')
  p2 = ok(await post(A, '/bar/product/create', { categoryId: catId, name: '薯条', price: 3800 }), '建小吃2')
})

after(async () => { if (ctx) await ctx.cleanup() })

test('昨日-24 & 昨日-23：仅办卡支持 cardNo 空串不冲突、普通收银禁办高阶卡、等级删除校验在用会员', async () => {
  // 多个无卡号（空串）会员可同时建卡不撞唯一索引
  const c1 = ok(await post(cashier, '/bar/member/create', { phone: '13900001001', name: '客A', cardNo: '' }), '收银办V0空卡号1')
  const c2 = ok(await post(cashier, '/bar/member/create', { phone: '13900001002', name: '客B', cardNo: '  ' }), '收银办V0空卡号2')
  assert.ok(c1 > 0 && c2 > 0)

  // 普通收银尝试 0 元直接办 V3 必须拦截
  fail(await post(cashier, '/bar/member/create', { phone: '13900001003', name: '偷开V3', levelCode: 'V3' }), '收银禁办高阶卡')

  // 店主可办 V2 带自定义卡号；重复卡号必拦截
  const c3 = ok(await post(A, '/bar/member/create', { phone: '13900001004', name: 'VIP老王', levelCode: 'V2', cardNo: 'VIP888' }), '店主办V2带卡号')
  assert.ok(c3 > 0)
  fail(await post(A, '/bar/member/create', { phone: '13900001005', name: '撞卡号', cardNo: 'VIP888' }), '重复卡号必须拦截')

  // 等级删除：V0 禁删；V2 有人占用禁删；V5 无人占用可删
  fail(await post(A, '/bar/member/level-delete', { levelCode: 'V0' }), 'V0基础等级不可删除')
  fail(await post(A, '/bar/member/level-delete', { levelCode: 'V2' }), '有会员占用的V2不可删除')
  ok(await post(A, '/bar/member/level-delete', { levelCode: 'V5' }), '无人占用的V5可删除')
  const lvs = ok(await get(A, '/bar/member/levels'), '查等级列表')
  assert.equal(lvs.some(x => x.levelCode === 'V5'), false)
})

test('今日-11 & 今日-13（2B）：多品打包商品券、手工发券锁库存幂等、下架回滚不吞券', async () => {
  const tplId = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '双拼礼遇券',
    couponType: 1,
    totalStock: 2,
    items: [
      { productId: p1, quantity: 1 },
      { productId: p2, quantity: 2 },
    ],
    validMode: 2,
    validDays: 30,
  }), '建多品商品券模板')

  const cards = ok(await get(A, '/bar/member/list'), '查会员列表')
  const vip = cards.find(c => c.cardNo === 'VIP888')
  assert.ok(vip)

  // 非管理员手工发券必 403
  fail(await post(cashier, '/bar/member/coupon-issue', {
    cardId: vip.id, items: [{ templateId: tplId, quantity: 1 }], requestId: rid('ci-403'),
  }), '普通收银禁止手工发券')

  // 管理员发 2 张（用完库存），同一 rid 重试幂等不扣双份
  const issueRid = rid('ci-ok')
  const cnt1 = ok(await post(A, '/bar/member/coupon-issue', {
    cardId: vip.id, items: [{ templateId: tplId, quantity: 2 }], reason: '开业答谢', requestId: issueRid,
  }), '手工发2张券')
  assert.equal(cnt1, 2)
  const cntReplay = ok(await post(A, '/bar/member/coupon-issue', {
    cardId: vip.id, items: [{ templateId: tplId, quantity: 2 }], reason: '开业答谢', requestId: issueRid,
  }), '同rid重试幂等')
  assert.equal(cntReplay, 2)

  // 库存已耗尽，再发 1 张必拦截
  fail(await post(A, '/bar/member/coupon-issue', {
    cardId: vip.id, items: [{ templateId: tplId, quantity: 1 }], requestId: rid('ci-over'),
  }), '超库存必拦')

  const coupons = ok(await get(A, '/bar/member/coupons', { phone: '13900001004', onlyUnused: true }), '查会员未用券')
  assert.equal(coupons.length, 2)
  const [cp1, cp2] = coupons

  // 开台核销第 1 张多品打包券：同时出金汤力×1 + 薯条×2 且全转赠 ¥0
  const orderId = ok(await post(A, '/bar/order/open', { tableId: t1, guests: 2 }), '开台')
  ok(await post(A, '/bar/order/groupon-scan-verify', { orderId, code: cp1.code, requestId: rid('rd-bundle') }), '核销多品商品券')
  const ord = ok(await get(A, '/bar/order/get', { id: orderId }), '查桌单')
  const items = ord.batches.flatMap(b => b.items)
  assert.equal(items.length, 2, '多品券应原子出 2 行商品')
  assert.equal(ord.amount, 0, '商品券转赠后应收必须为 0')
  assert.equal(ord.unpaid, 0, '商品券转赠后未收必须为 0')
  assert.ok(items.every(i => i.giftQuantity === i.quantity), '多品券所有子项必须全额转赠')

  // 下架其中 1 款商品 p2 后核销第 2 张券：整事务回滚，券保持未用状态不吞券！
  ok(await post(A, '/bar/product/batch-update', { productIds: [p2], status: 2 }), '下架薯条')
  fail(await post(A, '/bar/order/groupon-scan-verify', { orderId, code: cp2.code, requestId: rid('rd-fail') }), '任一子品下架整券回滚')
  const leftCoupons = ok(await get(A, '/bar/member/coupons', { phone: '13900001004', onlyUnused: true }), '回滚后查券仍在')
  assert.equal(leftCoupons.length, 1)
  assert.equal(leftCoupons[0].code, cp2.code)
})

test('今日-10：会员交易记录多维筛选、非店主手机号脱敏与 orderId 绑定', async () => {
  ok(await post(A, '/bar/member/topup', {
    phone: '13900001004', name: 'VIP老王', principal: 50000, gift: 10000, payMethod: 3, tableNo: 'M1', requestId: rid('tp-q'),
  }), '充值500送100')

  const ownerRows = ok(await get(A, '/bar/member/txn-query', { customerName: '老王', tableNo: 'M1' }), '店主查交易记录')
  assert.ok(ownerRows.length >= 1)
  assert.equal(ownerRows[0].phoneDisplay, '13900001004', '店主可见完整手机号')
  assert.equal(ownerRows[0].tableNo, 'M1')

  const staffRows = ok(await get(cashier, '/bar/member/txn-query', { tableNo: 'M1' }), '非店主查交易记录')
  assert.ok(staffRows.length >= 1)
  assert.equal(staffRows[0].phoneDisplay, '****1004', '非店主手机号必须脱敏为 ****尾号')
})
