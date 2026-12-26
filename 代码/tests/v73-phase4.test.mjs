// 0.7.3 Phase 4（2026-12-14）：#9 智能取酒（预订手机号透传、预订/充值号默认查询、手机号+短信验证码取酒、酒卡号+取酒号核验取酒）。
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, rid } from './lib.mjs'

let ctx, A, staff, t1, t2, p1
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

before(async () => {
  ctx = await createShops(['A'], 'Phase4智能取酒测试')
  ;({ A } = ctx.shops)
  // 打开存酒模块
  await setModules(ctx.root, A, ['wine'])
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  const ids = ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'W', start: 1, count: 3, seats: 4 }), '建桌台')
  t1 = { id: ids[0], no: 'W1' }
  t2 = { id: ids[1], no: 'W2' }
  const cat = ok(await post(A, '/bar/category/create', { name: '威士忌' }), '建分类')
  p1 = ok(await post(A, '/bar/product/create', { categoryId: cat, name: '麦卡伦12年', price: 98000 }), '建酒款')
  staff = await addStaff(A, '侍酒阿铭', { canCash: true })
})
after(async () => { await ctx.cleanup() })

test('#9-1 预订手机号透传到开台订单 + 存酒自动生成酒卡号与取酒号（未验码前对店员脱敏）', async () => {
  const reservePhone = '13800138842'
  const resId = ok(await post(staff, '/bar/reserve/create', {
    tableId: t1.id, name: '王先生', phone: reservePhone, guests: 4, arriveTime: '21:30', deposit: 0, requestId: rid()
  }), '带手机号创建预订')
  const resList = ok(await get(staff, '/bar/reserve/list'), '查预订列表')
  const row = resList.find((r) => r.id === resId)
  // P0-4 安全红线：普通店员不可直接拿完整手机号，仅拿尾号；店主可见完整号
  assert.equal(row.phone, null, '普通店员查预订列表必须隐藏完整手机号')
  assert.equal(row.phoneTail, '8842', '普通店员可看预订尾号')
  const ownerRow = ok(await get(A, '/bar/reserve/list'), '店主查预订列表').find((r) => r.id === resId)
  assert.equal(ownerRow.phone, reservePhone, '店主可见预订完整手机号')

  const orderId = ok(await post(staff, '/bar/reserve/arrive', { id: resId }), '预订到店开台')
  const openList = ok(await get(staff, '/bar/order/open-list'), '查在座订单')
  const ord = openList.find((o) => o.id === orderId)
  assert.equal(ord.reservePhone, null, '普通店员查桌台列表不得暴露完整 reservePhone')
  assert.equal(ord.hasReservePhone, true, '订单必须标记存在预订手机号')
  assert.equal(ord.reservePhoneTail, '8842', '普通店员可见预订手机尾号')
  assert.equal(ord.customerTail, '8842', '未单独传尾号时自动截取后四位')
  const ownerOrd = ok(await get(A, '/bar/order/open-list'), '店主查在座订单').find((o) => o.id === orderId)
  assert.equal(ownerOrd.reservePhone, reservePhone, '店主可见订单完整 reservePhone')

  // 普通店员通过 table-phones 获取脱敏选项并用 phoneSource=reserve 查存酒
  const tPhones = ok(await get(staff, '/bar/wine/table-phones', { orderId }), '查桌台脱敏手机号源')
  assert.equal(tPhones.length, 1)
  assert.equal(tPhones[0].source, 'reserve')
  assert.equal(tPhones[0].masked, '138****8842')

  // 存两瓶酒给该手机号
  const wineIds = ok(await post(A, '/bar/wine/store', {
    productId: p1, customerName: '王先生', customerPhone: reservePhone,
    remain: 100, count: 2, locker: 'G08', requestId: rid()
  }), '店主存两瓶酒')
  assert.equal(wineIds.length, 2)

  // 店主查看详情可以看到 cardNo + takeCode
  const ownerDet = ok(await get(A, '/bar/wine/get', { id: wineIds[0] }), '店主查酒详情')
  assert.match(ownerDet.cardNo, /^JK\d{6}$/, '自动生成 JK+6位酒卡号')
  assert.match(ownerDet.takeCode, /^\d{6}$/, '自动生成 6 位取酒号')

  // 普通店员按 phoneSource=reserve 查存酒：无需拿明文手机号即可查到 2 瓶，且绝不暴露 takeCode
  const staffFound = ok(await get(staff, '/bar/wine/smart-find', { orderId, phoneSource: 'reserve' }), '店员按预订号源查存酒')
  assert.equal(staffFound.length, 2)
  assert.equal(staffFound[0].takeCode, null, '未验码前按手机号查询不得向店员返回 takeCode')
  assert.equal(staffFound[0].cardNo, ownerDet.cardNo)
})

test('#9-2 手机号 + 6位短信验证码取酒（错码拦住，对码一次取到本桌或全取完）', async () => {
  const reservePhone = '13800138842'
  const openList = ok(await get(staff, '/bar/order/open-list'), '查在座订单')
  const ord = openList.find((o) => o.tableId === t1.id)
  const list = ok(await get(staff, '/bar/wine/smart-find', { phone: reservePhone }), '查待取存酒')
  assert.equal(list.length, 2)
  const [w1, w2] = list

  // 1) 无效验证码必须拒绝
  const badSms = await post(staff, '/bar/wine/smart-take', {
    wineIds: [w1.id], orderId: ord.id, phone: reservePhone, smsCode: '000000'
  })
  assert.equal(badSms.code, 1100048002, '错短信验证码必须拦截')

  // 2) 发真实体验验证码（scene = wine_take），取第 1 瓶到本桌饮用（v1.1.3 #1 1B：取酒即立即核销为已取出，再查存酒不再出现）
  const sent1 = ok(await post(staff, '/bar/member/sms-send', { phone: reservePhone, scene: 'wine_take' }), '发取酒验证码1')
  assert.match(sent1.mockCode, /^\d{6}$/)
  const takenToTable = ok(await post(staff, '/bar/wine/smart-take', {
    wineIds: [w1.id], orderId: ord.id, phone: reservePhone, smsCode: sent1.mockCode, requestId: rid()
  }), '验证码取到本桌')
  assert.equal(takenToTable, 1)

  const afterTable = ok(await get(A, '/bar/wine/get', { id: w1.id }), '查取到本桌后的状态')
  assert.equal(afterTable.status, 1, 'v1.1.3 1B：取到本桌应立即核销为已取完')
  assert.equal(afterTable.inUseOrderId, null)

  // 3) 同一验证码不能二次复用
  const replay = await post(staff, '/bar/wine/smart-take', {
    wineIds: [w2.id], orderId: ord.id, remainAfter: 0, phone: reservePhone, smsCode: sent1.mockCode
  })
  assert.equal(replay.code, 1100048002, '验证码用完即失效')

  // 4) 已取出的酒再次查存酒不再存在，且不能再次操作取出
  const afterFind = ok(await get(staff, '/bar/wine/smart-find', { phone: reservePhone }), '取酒后再查存酒')
  assert.equal(afterFind.length, 1, '已取出的酒不得再出现在存酒列表')
  assert.equal(afterFind[0].id, w2.id)
  const sent2 = ok(await post(staff, '/bar/member/sms-send', { phone: reservePhone, scene: 'wine_take' }), '发取酒验证码2')
  const retake = await post(staff, '/bar/wine/smart-take', {
    wineIds: [w1.id], remainAfter: 0, phone: reservePhone, smsCode: sent2.mockCode, requestId: rid()
  })
  assert.notEqual(retake.code, 0, '已取出的酒不得再次取出')
})

test('#9-3 酒卡号 + 取酒号核验查酒与取酒（错取酒号拦截，支持酒卡号或柜号+取酒号核验）', async () => {
  const reservePhone = '13800138842'
  const remainList = ok(await get(A, '/bar/wine/smart-find', { phone: reservePhone }), '查剩余存酒')
  assert.equal(remainList.length, 1)
  const w = remainList[0]
  assert.ok(w.cardNo && w.takeCode)

  // 1) 错取酒号查询与取酒都必须拦截
  const badFind = await get(staff, '/bar/wine/smart-find', { cardNo: w.cardNo, takeCode: '999999' })
  assert.equal(badFind.code, 1100049007, '错取酒号查卡必须拦截')
  const badTake = await post(staff, '/bar/wine/smart-take', {
    wineId: w.id, remainAfter: 0, cardNo: w.cardNo, takeCode: '999999'
  })
  assert.equal(badTake.code, 1100049007, '错取酒号取酒必须拦截')

  // 2) 对的酒卡号 + 取酒号能精准查出
  const goodFind = ok(await get(staff, '/bar/wine/smart-find', { cardNo: w.cardNo.toLowerCase(), takeCode: w.takeCode }), '酒卡号+取酒号查询')
  assert.equal(goodFind.length, 1)
  assert.equal(goodFind[0].id, w.id)

  // 3) 支持用酒卡号 + 取酒号核验取走一半（remainAfter = 50），再按柜号 + 取酒号全取走（remainAfter = 0）
  ok(await post(staff, '/bar/wine/smart-take', {
    wineId: w.id, remainAfter: 50, cardNo: w.cardNo, takeCode: w.takeCode, requestId: rid()
  }), '酒卡核验取半瓶')
  const mid = ok(await get(A, '/bar/wine/get', { id: w.id }), '查取半瓶后余量')
  assert.equal(mid.remain, 50)
  assert.equal(mid.status, 0)

  ok(await post(staff, '/bar/wine/smart-take', {
    wineId: w.id, remainAfter: 0, cardNo: 'G08', takeCode: w.takeCode, requestId: rid()
  }), '柜号+取酒号全取走')
  const fin = ok(await get(A, '/bar/wine/get', { id: w.id }), '查最终状态')
  assert.equal(fin.status, 1)
})
