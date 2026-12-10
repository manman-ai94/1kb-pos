// 实测"平台进店"能做什么（整改 B 方案 3.0.6 第 6 步）。
// 建一家测试店（开通全部增值模块），平台账号带 visit-tenant-id 进去，挨个调一遍查看和改的接口，
// 打印每一个回的代码和字；再数一遍店里的数，看有没有被改、查看的接口有没有顺手写库。跑完删店。
// 只在这家测试店里动数，不碰演示店；不打印任何密码。
//
// 跑法：后端启动后，在 代码/ 里运行  node scripts/probe-visit.mjs
// 对着别的端口上的后端跑（比如拿改动前的代码起在 48093 上做对比）：
//   BARPOS_API=http://localhost:48093/admin-api node scripts/probe-visit.mjs
import { randomBytes } from 'node:crypto'
import { createShops, setModules, call, sql, visit, BASE } from '../tests/lib.mjs'

const MODULES = ['wine', 'perf', 'output', 'ledger', 'digest', 'promo']
const must = (r, what) => {
  if (r.code !== 0) throw new Error(`${what}失败：${r.code} ${r.msg}`)
  return r.data
}

const ctx = await createShops(['A'], '进店实测')
const { root } = ctx
const A = ctx.shops.A
const lines = []
try {
  await setModules(root, A, MODULES)
  // 店主先备好东西（先不碰员工页：要看平台打开员工页时会不会顺手补岗位）
  const areaId = must(await call('POST', '/bar/area/create', { ...A, body: { name: '大厅' } }), '建区域')
  const [t1, t2] = must(await call('POST', '/bar/table/batch-create', { ...A, body: { areaId, prefix: 'A', start: 1, count: 2, seats: 4 } }), '建桌台')
  const cat = must(await call('POST', '/bar/category/create', { ...A, body: { name: '招牌' } }), '建分类')
  const pid = must(await call('POST', '/bar/product/create', { ...A, body: { categoryId: cat, name: '金汤力', price: 6800 } }), '建商品')

  const tid = Number(A.tenantId)
  const n = (table, extra = '') => Number(sql(`select count(*) from ${table} where tenant_id = ${tid} and deleted = 0 ${extra}`)[0])
  const counts = () => ({
    分类: n('bar_category'),
    商品: n('bar_product'),
    桌台: n('bar_table'),
    岗位: n('bar_position'),
    账号: n('system_users'),
    单: n('bar_order'),
    下单: n('bar_order_batch'),
    收款: n('bar_payment'),
    退送: n('bar_order_adjust'),
    优惠: n('bar_promo'),
    提成规则: n('bar_commission_rule'),
    房租工资: n('bar_ledger_fixed'),
    班: n('bar_shift'),
    存酒: n('bar_wine')
  })

  // 平台带进店头调一次，记下回的代码和字
  const platform = visit(root, A)
  const probe = async (method, path, body, query) => {
    const r = await call(method, path, { ...platform, body, query })
    let brief = r.msg || ''
    if (r.code === 0) {
      const d = r.data
      if (path === '/bar/shop/me' && d) {
        brief = JSON.stringify({ owner: d.owner, platform: d.platform, readOnly: d.readOnly, nickname: d.nickname, positionName: d.perms?.positionName, modules: d.modules?.length })
      } else if (Array.isArray(d)) {
        brief = `${d.length} 条`
      } else {
        brief = JSON.stringify(d ?? null).slice(0, 80)
      }
    }
    lines.push(`${method.padEnd(4)} ${path.padEnd(30)} → ${String(r.code).padEnd(10)} ${brief}`)
    return r
  }

  lines.push('—— 查看 ——')
  await probe('GET', '/bar/shop/me')
  await probe('GET', '/bar/category/list')
  await probe('GET', '/bar/work/boss')
  await probe('GET', '/bar/staff/list')
  await probe('GET', '/bar/staff/position-list')
  const seeded = n('bar_position')
  lines.push(`（店主还没打开过员工页；平台看完员工页以后，这家店的岗位有 ${seeded} 个${seeded ? '：查看的接口顺手写了库' : '：没有顺手写库'}）`)

  lines.push('—— 改（开班放最前面：后面点单会自动开班）——')
  await probe('POST', '/bar/shift/open', { floatAmount: 0 })

  // 店主开一张单、点三杯，给收款、打折、赠送准备好对象
  const positions = must(await call('GET', '/bar/staff/position-list', A), '店主取岗位')
  const orderId = must(await call('POST', '/bar/order/open', { ...A, body: { tableId: t1, guests: 2 } }), '店主开台')
  must(await call('POST', '/bar/order/place', { ...A, body: { orderId, items: [{ productId: pid, quantity: 3 }] } }), '店主点单')
  const itemId = must(await call('GET', '/bar/order/get', { ...A, query: { id: orderId } }), '店主取单').batches[0].items[0].id
  const before = counts()
  const discountBefore = sql(`select discount_rate from bar_order where id = ${Number(orderId)} and tenant_id = ${tid}`)[0]

  const tag = randomBytes(3).toString('hex')
  await probe('POST', '/bar/category/create', { name: '平台建的' })
  await probe('POST', '/bar/product/create', { categoryId: cat, name: '平台建的酒', price: 100 })
  await probe('POST', '/bar/table/create', { areaId, no: 'P1', seats: 4 })
  // 新老两套岗位字段一起带：改动前后的后端都认得
  await probe('POST', '/bar/staff/position-create', {
    name: '平台岗', canVoid: true, canGift: true, giftLimited: false, giftCap: null, discountFloor: 10, canRefund: true, canShift: true,
    canSeeShop: true, canSeeSales: true, canSeeBooks: true, canPromo: true, canAdmin: true
  })
  await probe('POST', '/bar/staff/create', { nickname: '平台加的', username: 'pv' + tag, password: randomBytes(9).toString('base64url'), mobile: '', positionId: positions[0]?.id })
  await probe('POST', '/system/user/create', { username: 'pvb' + tag, nickname: '平台用底座建的', password: randomBytes(9).toString('base64url'), postIds: [], remark: '' })
  await probe('POST', '/bar/order/open', { tableId: t2, guests: 2 })
  await probe('POST', '/bar/order/place', { orderId, items: [{ productId: pid, quantity: 1 }] })
  // 打折放在收款前面：收过钱以后优惠就改不了了，那样看不出是不是权限拦的
  await probe('POST', '/bar/pay/discount', { orderId, discountRate: 50, reduceAmount: 0, wipeZero: false })
  await probe('POST', '/bar/order/gift-item', { itemId, quantity: 1, reason: '熟客' })
  await probe('POST', '/bar/pay/pay', { orderId, method: 3, amount: 100 })
  await probe('POST', '/bar/promo/create', { name: '平台优惠', type: 1, rate: 90 })
  await probe('POST', '/bar/perf/rule-save', { rateBp: 500, products: [] })
  await probe('POST', '/bar/ledger/fixed-save', { month: new Date().toISOString().slice(0, 7), rent: 100, salary: 0, utility: 0, other: 0 })
  await probe('POST', '/bar/wine/store', { customerName: '王先生', customerPhone: '13800006621', productName: '麦卡伦 12 年', remain: 100, count: 1, days: 30 })

  const after = counts()
  const discountAfter = sql(`select discount_rate from bar_order where id = ${Number(orderId)} and tenant_id = ${tid}`)[0]
  const changed = Object.keys(after).filter((k) => after[k] !== before[k]).map((k) => `${k} ${before[k]} → ${after[k]}`)
  if (discountAfter !== discountBefore) changed.push(`那张单的折扣 ${discountBefore} → ${discountAfter}`)

  console.log(`后端：${BASE}`)
  console.log(lines.join('\n'))
  console.log('\n平台改了以后，店里的数（开班那一条不算在内）：')
  console.log(changed.length ? changed.join('\n') : '一条没变')
} finally {
  await ctx.cleanup()
}
