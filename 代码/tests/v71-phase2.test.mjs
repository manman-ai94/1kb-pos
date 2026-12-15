// 0.7.1 Phase 2（2026-12-14）：桌台当日充值订单回显（#15）+ 会员卡扣款 6 位短信验证码（#14）。
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid } from './lib.mjs'

const WX = 1
let ctx, A, B, waiter, cashier, tableId, prodId
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

before(async () => {
  ctx = await createShops(['A', 'B'], 'Phase2充值与验证码测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['member', 'perf'])
  await setModules(ctx.root, B, ['member'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'M', start: 1, count: 4, seats: 4 }), '建桌台')
  tableId = ids[0]
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  prodId = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '金汤力', price: 10000 }), '建商品')
  waiter = await addStaff(A, '外场阿杰', { canCash: false })
  cashier = await addStaff(A, '吧台林夕', { canCash: true, canRefund: true })
})
after(async () => { await ctx.cleanup() })

test('充值后 today-topups 实时返回当台充值单；撤回后消失；普通外场可读；跨店隔离', async () => {
  const txnId = ok(await post(cashier, '/bar/member/topup', {
    phone: '13900139001', name: '张先生', principal: 50000, gift: 10000,
    payMethod: WX, staffId: waiter.userId, tableNo: 'M1', requestId: rid()
  }), 'M1 桌台充值')

  const listAll = ok(await get(waiter, '/bar/member/today-topups'), '外场查今日充值单')
  const hit = listAll.find((x) => x.id === txnId)
  assert.ok(hit, '应返回刚才的充值单')
  assert.equal(hit.tableNo, 'M1')
  assert.equal(hit.principalDelta, 50000)
  assert.equal(hit.giftDelta, 10000)
  assert.equal(hit.staffName, '外场阿杰')
  // P0-4：普通外场只拿尾号不拿完整 11 位手机号；店主可见完整手机号
  assert.equal(hit.phone, null)
  assert.equal(hit.phoneTail, '9001')
  const ownerHit = ok(await get(A, '/bar/member/today-topups'), '店主查今日充值单').find((x) => x.id === txnId)
  assert.equal(ownerHit.phone, '13900139001')

  const listM1 = ok(await get(waiter, '/bar/member/today-topups', { tableNo: 'M1' }), '按桌号查')
  assert.equal(listM1.length, 1)

  const listB = ok(await get(B, '/bar/member/today-topups'), 'B店查不到A店')
  assert.equal(listB.length, 0)

  // 0.9.0 #1 撤回后在 today-topups 中以 undone=true 保留留痕，供前端充值页签灰化划杠展示
  ok(await post(cashier, '/bar/member/topup-undo', { txnId, reason: '测试撤回', requestId: rid() }), '撤回充值')
  const afterUndo = ok(await get(waiter, '/bar/member/today-topups', { tableNo: 'M1' }), '撤回后再查')
  assert.equal(afterUndo.length, 1, '已撤回的充值单保留留痕返回')
  assert.equal(afterUndo[0].undone, true, '必须标 undone=true 以便前端灰化划杠且不计入充值总额')
})

test('短信验证码发送/校验 + 会员卡扣款带 smsCode 强校验（错码拦、对码过、不可重放）', async () => {
  const phone = '13900139002'
  ok(await post(cashier, '/bar/member/topup', {
    phone, name: '李总', principal: 50000, gift: 0, payMethod: WX, tableNo: 'M1', requestId: rid()
  }), '先充 500 元')
  const card = ok(await get(cashier, '/bar/member/find', { phone }), '查卡')

  const orderId = ok(await post(cashier, '/bar/order/open', { tableId, guests: 2 }), '开台')
  ok(await post(cashier, '/bar/order/place', {
    orderId, items: [{ productId: prodId, quantity: 2 }], requestId: rid()
  }), '点单 200 元')

  // 发送验证码
  const sent = ok(await post(cashier, '/bar/member/sms-send', { phone, scene: 'member_pay' }), '发验证码')
  assert.match(sent.mockCode, /^\d{6}$/, '应返回 6 位测试验证码')

  // 错码扣款必须拦住，余额不变
  const badPay = await post(cashier, '/bar/member/pay', {
    orderId, cardId: card.id, amount: 20000, clearTable: true, smsCode: '000000', requestId: rid()
  })
  assert.notEqual(badPay.code, 0, '错验证码不得扣款')
  const stillCard = ok(await get(cashier, '/bar/member/find', { phone }), '错码后查卡')
  assert.equal(stillCard.balance, 50000, '错码不得扣掉余额')

  // 对码扣款成功
  ok(await post(cashier, '/bar/member/pay', {
    orderId, cardId: card.id, amount: 20000, clearTable: true, smsCode: sent.mockCode, requestId: rid()
  }), '正确验证码扣款')
  const afterCard = ok(await get(cashier, '/bar/member/find', { phone }), '扣款后查卡')
  assert.equal(afterCard.balance, 30000, '应扣掉 200 元剩 300 元')

  // 用过的验证码不可重放
  const replay = await post(cashier, '/bar/member/sms-verify', { phone, scene: 'member_pay', code: sent.mockCode })
  assert.notEqual(replay.code, 0, '用过的验证码不可重复使用')
})
