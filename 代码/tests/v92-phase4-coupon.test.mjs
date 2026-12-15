// 0.9.2 Phase 4 (#3 & #4)：充值档位配系统商品券 -> 充值自动发券 -> 桌台统一「验券」核销挂单 -> 已核销拦截撤充 -> 退品释放券并解锁撤充 -> 撤充作废未核销券
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid } from './lib.mjs'

const WX = 1
let ctx, A, cashier
let pCraft, pWhisky
const tables = []
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const nextTable = () => { const t = tables.shift(); assert.ok(t, '桌台不够'); return t }

before(async () => {
  ctx = await createShops(['A'], 'v92_phase4')
  ;({ A } = ctx.shops)
  const area = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId: area, prefix: 'C', start: 1, count: 6, seats: 4 }), '建桌')
  ids.forEach((id, i) => tables.push({ id, no: 'C' + (i + 1) }))
  const cat = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  pCraft = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '招牌精酿', price: 6800 }), '建招牌精酿')
  pWhisky = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '威士忌单杯', price: 12800 }), '建威士忌')
  cashier = await addStaff(A, '收银小王', { canCash: true, canVoid: true, canRefund: true })
  await setModules(ctx.root, A, ['member'])
})
after(async () => { await ctx.cleanup() })

test('#3+#4 全闭环：配赠券充值档位 -> 充值自动发券 -> 桌台验券挂入0元赠饮 -> 核销后禁撤充 -> 退品释放券 -> 成功撤充并作废余券', async () => {
  // 1. 老板配置充值档位：充 1000 送 150 + 送 2 张招牌精酿券（30 天有效）
  ok(await post(A, '/bar/member/presets-save', {
    presets: [
      { principal: 50000, gift: 5000, tag: '入门', giftCoupons: [] },
      {
        principal: 100000,
        gift: 15000,
        tag: '热卖送酒',
        giftCoupons: [{ productId: pCraft, quantity: 2, validDays: 30 }],
      },
    ],
  }), '保存带商品券的充值档位')

  const presets = ok(await get(cashier, '/bar/member/presets'), '读取充值档位')
  const p1000 = presets.find((p) => p.principal === 100000)
  assert.ok(p1000 && p1000.giftCoupons.length === 1, '档位必须回传附赠商品券配置')
  assert.equal(p1000.giftCoupons[0].productName, '招牌精酿')
  assert.equal(p1000.giftCoupons[0].quantity, 2)
  assert.equal(p1000.giftCoupons[0].validDays, 30)

  // 2. 会员手机号充值 1000 送 150（命中档位）
  const phone = '13966668899'
  const txnId = ok(await post(cashier, '/bar/member/topup', {
    phone,
    name: '陈总',
    principal: 100000,
    gift: 15000,
    payMethod: WX,
    staffId: cashier.userId,
    tableNo: 'C1',
    requestId: rid(),
  }), '命中赠券档位充值')

  // 查会员名下系统商品券：应正好 2 张未核销的 1K... 券
  const coupons0 = ok(await get(cashier, '/bar/member/coupons', { phone }), '查询会员可用商品券')
  assert.equal(coupons0.length, 2, '充 1000 档应自动发放 2 张系统商品券')
  assert.ok(coupons0[0].code.startsWith('1K'), '系统券码应以 1K 开头')
  assert.equal(coupons0[0].productName, '招牌精酿')
  const code1 = coupons0[0].code
  const code2 = coupons0[1].code

  // 3. 开 C1 桌，通过统一「验券」接口（不传 grouponId）核销第 1 张系统商品券
  const t1 = nextTable()
  const o1 = ok(await post(cashier, '/bar/order/open', { tableId: t1.id, guests: 2, staffId: cashier.userId }), '开C1')
  const scanRes = ok(await post(cashier, '/bar/order/groupon-scan-verify', {
    orderId: o1,
    code: code1,
    requestId: rid(),
  }), '统一验券核销系统商品券')
  assert.equal(scanRes.kind, 'member_coupon', '验券结果应标识为系统商品券')
  assert.equal(scanRes.grouponName, '招牌精酿')
  assert.equal(scanRes.price, 0, '系统商品券挂单价为 0')

  // 查 C1 订单：商品已自动挂上且为 0 元赠饮，应收为 0
  const d1 = ok(await get(cashier, '/bar/order/get', { id: o1 }), '查C1订单')
  const item1 = d1.batches[0].items[0]
  assert.equal(item1.productId, pCraft)
  assert.equal(item1.giftQuantity, 1, '系统商品券应作为 0 元赠饮挂入')
  assert.equal(d1.amount, 0, '系统商品券不应增加桌台应收')

  // 查可用券：仅剩 1 张（code2）
  const coupons1 = ok(await get(cashier, '/bar/member/coupons', { phone }), '核销后查余券')
  assert.equal(coupons1.length, 1)
  assert.equal(coupons1[0].code, code2)

  // 重复核销已用券必须报错
  const dupScan = await post(cashier, '/bar/order/groupon-scan-verify', { orderId: o1, code: code1, requestId: rid() })
  assert.equal(dupScan.code, 1100049031, '已核销的系统商品券严禁重复核销')

  // 4. 尝试撤销该笔充值 -> 必须被拦截（已有券被核销）
  const undoBlocked = await post(cashier, '/bar/member/topup-undo', {
    txnId,
    reason: '测试有核销券拦截撤充',
    requestId: rid(),
  })
  assert.equal(undoBlocked.code, 1100049034, '已有核销商品券时必须禁止撤销该笔充值')

  // 5. 在 C1 桌退掉刚核销挂上去的赠品 -> 系统商品券自动恢复可用！
  ok(await post(cashier, '/bar/order/void-submit', {
    itemId: item1.id,
    quantity: 1,
    part: 'gift',
    reason: '客人不要了退掉赠券酒',
    requestId: rid(),
  }), '退掉核销的商品券赠品')

  const coupons2 = ok(await get(cashier, '/bar/member/coupons', { phone }), '退品后查可用券')
  assert.equal(coupons2.length, 2, '核销商品被退品后，对应系统商品券必须自动恢复可用')
  assert.ok(coupons2.some((c) => c.code === code1), '被退品释放的原券码重新可用')

  // 6. 此时再次撤销该笔充值 -> 必须成功，余额清零，且 2 张系统券全部作废不可再用
  ok(await post(cashier, '/bar/member/topup-undo', {
    txnId,
    reason: '券已退回，撤销误充',
    requestId: rid(),
  }), '退品释放券后撤销充值成功')

  const coupons3 = ok(await get(cashier, '/bar/member/coupons', { phone }), '撤充后查可用券')
  assert.equal(coupons3.length, 0, '撤充后所有未核销赠券必须立即作废')

  // 作废后的券严禁再核销
  const scanVoided = await post(cashier, '/bar/order/groupon-scan-verify', { orderId: o1, code: code1, requestId: rid() })
  assert.equal(scanVoided.code, 1100049033, '已随撤充作废的系统商品券严禁再核销')

  // 验证会员卡余额已归 0
  const cards = ok(await get(cashier, '/bar/member/list', { q: phone }), '查会员卡余额')
  assert.equal(cards[0].principalBalance, 0)
  assert.equal(cards[0].giftBalance, 0)
})
