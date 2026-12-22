// 1.0.11 Batch 2 后端回归测试：
// - #7（1A 老板拍板）：仅店主/管理员可修改会员姓名与手机号；全店手机号唯一；同事务将未核销礼券 phone 迁至新手机号
// - #15：会员批量发券（cardIds）按统一锁序一次性扣总库存，支持 ridKeeper 幂等重放，库存不足整批原子回滚
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, rid, addStaff } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, staff, c1, c2, tplLimited

before(async () => {
  ctx = await createShops(['A'], 'v1011Batch2回归')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'promo'])
  staff = await addStaff(A, '普通收银小王', { canCash: true, canVoid: false, canAdmin: false })
  c1 = ok(await post(A, '/bar/member/create', { phone: '13900139901', name: '张一' }), '建会员1')
  c2 = ok(await post(A, '/bar/member/create', { phone: '13900139902', name: '李二' }), '建会员2')
  tplLimited = ok(await post(A, '/bar/member/coupon-template-save', {
    name: '限量50元代金券', couponType: 2, totalStock: 5, faceValue: 5000,
    validMode: 2, delayValue: 0, delayUnit: 1, validDays: 30,
    thresholdMode: 0, thresholdAmount: 0, maxPerTable: 2,
    allowScan: true, allowWaiter: true, allowCashier: true, enabled: true,
  }), '建限量5张代金券模板')
})

after(async () => { if (ctx) await ctx.cleanup() })

test('#15：批量给多位会员发券（一次性扣库存 + 同 rid 幂等重放 + 库存不足整批回滚）', async () => {
  const batchRid = rid('b15-batch')
  const issued1 = ok(await post(A, '/bar/member/coupon-issue', {
    cardIds: [c2, c1, c1], // 故意乱序且含重复 ID，验证后端去重排序锁卡
    items: [{ templateId: tplLimited, quantity: 2 }],
    reason: '周年庆批量赠券',
    requestId: batchRid,
  }), '批量发券2人各2张')
  assert.equal(issued1, 4)

  // 同 requestId 重放必须幂等返回 4，不重复发券不重复扣库存
  const replay = ok(await post(A, '/bar/member/coupon-issue', {
    cardIds: [c1, c2],
    items: [{ templateId: tplLimited, quantity: 2 }],
    reason: '周年庆批量赠券',
    requestId: batchRid,
  }), '批量发券幂等重放')
  assert.equal(replay, 4)

  const list1 = ok(await get(A, '/bar/member/coupons', { phone: '13900139901' }), '查会员1券')
  const list2 = ok(await get(A, '/bar/member/coupons', { phone: '13900139902' }), '查会员2券')
  assert.equal(list1.length, 2)
  assert.equal(list2.length, 2)

  // 模板总库存 5 已用 4 仅剩 1；再批量给 2 人各发 1 张（需 2 > 1）必须整批回滚，不得给第 1 人发半批
  fail(await post(A, '/bar/member/coupon-issue', {
    cardIds: [c1, c2],
    items: [{ templateId: tplLimited, quantity: 1 }],
    requestId: rid('b15-over'),
  }), '库存不足整批回滚')

  const list1After = ok(await get(A, '/bar/member/coupons', { phone: '13900139901' }), '回滚后查会员1券')
  assert.equal(list1After.length, 2, '库存不足回滚后不得出现部分发券')
})

test('#7（1A）：仅店主/管理员可改姓名与手机号；全店唯一；未核销礼券同事务迁至新号', async () => {
  // 普通员工无权改会员姓名/手机号
  fail(await post(staff, '/bar/member/card-update', {
    cardId: c1, name: '非法改名', phone: '13900139988',
  }), '普通员工无权改会员手机号')

  // 改手机号为店里已有另一会员的手机号必须拦截
  fail(await post(A, '/bar/member/card-update', {
    cardId: c1, name: '张一新', phone: '13900139902',
  }), '重复手机号必须拦截')

  // 店主正常修改姓名与新手机号 -> 成功且 2 张未核销礼券同步迁到新号
  ok(await post(A, '/bar/member/card-update', {
    cardId: c1, name: '张大明', phone: '13900139988',
  }), '店主改名并改手机号')

  const found = ok(await get(A, '/bar/member/find', { phone: '13900139988' }), '按新手机号查会员')
  assert.ok(found && found.id === c1 && found.name === '张大明' && found.phone === '13900139988')

  const oldCoupons = ok(await get(A, '/bar/member/coupons', { phone: '13900139901' }), '按旧号查券应为0')
  const newCoupons = ok(await get(A, '/bar/member/coupons', { phone: '13900139988' }), '按新号查券应为2')
  assert.equal(oldCoupons.length, 0)
  assert.equal(newCoupons.length, 2)
})
