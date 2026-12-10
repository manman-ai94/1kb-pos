// 给"平板横屏有没有被动到"这一项用的临时测试店（跟走查那家分开，名字同样以"小程序走查店"开头，比完就删）。
// 用法：node h5-shop.mjs setup   建店、灌几张单；账号写进本文件夹的 shop-h5.json 和两份网页版根目录下的 tmp-h5-login.json（页面自己读，不经过对话）
//       node h5-shop.mjs del     删店（先核对名字），删掉那几份带账号的临时文件
import { readFileSync, writeFileSync, rmSync, existsSync } from 'node:fs'
import { randomBytes } from 'node:crypto'
import { loadEnv, call, login, createShops, setModules, addStaff, barLogin, pwd } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
const HERE = new URL('./shop-h5.json', import.meta.url)
const LOGINS = ['/Users/man/酒吧收银系统/代码/app/tmp-h5-login.json', '/private/tmp/claude-501/s/782216274170/scratchpad/app-old/tmp-h5-login.json']
const ok = (r, what) => { if (r.code !== 0) throw new Error(what + '失败：' + r.code + ' ' + r.msg); return r.data }
const what = process.argv[2]
if (what === 'setup') {
  const ctx = await createShops(['A'], '小程序走查店')
  const A = ctx.shops.A
  await setModules(ctx.root, A, ['wine', 'perf', 'output', 'ledger', 'promo', 'digest'])
  const post = (who, path, body) => call('POST', path, { ...who, body })
  const get = (who, path, query) => call('GET', path, { ...who, query })
  const areaId = ok(await post(A, '/bar/area/create', { name: '大厅' }), '建区域')
  ok(await post(A, '/bar/table/batch-create', { areaId, prefix: 'A', start: 1, count: 6, seats: 4 }), '建桌台')
  const cat1 = ok(await post(A, '/bar/category/create', { name: '招牌' }), '建分类')
  const cat2 = ok(await post(A, '/bar/category/create', { name: '威士忌' }), '建分类')
  const mk = async (body) => ok(await post(A, '/bar/product/create', body), '建酒款')
  const ids = {}
  ids.gt = await mk({ categoryId: cat1, name: '金汤力', price: 6800, picUrl: '/demo/gt.jpg' })
  ids.old = await mk({ categoryId: cat1, name: '古典', price: 7800 })
  ids.nut = await mk({ categoryId: cat1, name: '盐烤坚果', price: 2800 })
  ids.mac = await mk({ categoryId: cat2, name: '麦卡伦 12 年', price: 128000 })
  const st = await addStaff(A, '阿杰', { canVoid: true, canGift: true })
  const fresh = 'Zz' + randomBytes(7).toString('base64url') + '9'
  ok(await pwd(st, st.password, fresh), '店员设新密码')
  const O = await barLogin(A.username, A.password)
  const S = await barLogin(st.username, fresh)
  const tables = ok(await get(O, '/bar/table/list'), '桌台')
  const T = (no) => tables.find((t) => t.no === no).id
  // A1：一轮没出品
  const a1 = ok(await post(O, '/bar/order/open', { tableId: T('A1'), guests: 2 }), '开台 A1')
  ok(await post(O, '/bar/order/place', { orderId: a1, items: [{ productId: ids.gt, quantity: 1 }, { productId: ids.old, quantity: 1 }] }), '点单')
  // A2：整瓶，出了品，现金收齐（结清没清台）
  const a2 = ok(await post(O, '/bar/order/open', { tableId: T('A2'), guests: 4 }), '开台 A2')
  ok(await post(O, '/bar/order/place', { orderId: a2, items: [{ productId: ids.mac, quantity: 1 }] }), '点单')
  let d = ok(await get(O, '/bar/order/get', { id: a2 }), '取单')
  ok(await post(O, '/bar/order/batch-made', { id: d.batches[0].id }), '出品')
  ok(await post(O, '/bar/pay/pay', { orderId: a2, method: 3, amount: 128000 }), '收现金')
  // A3：店员点的两轮，都没出品
  const a3 = ok(await post(S, '/bar/order/open', { tableId: T('A3'), guests: 3 }), '开台 A3')
  ok(await post(S, '/bar/order/place', { orderId: a3, items: [{ productId: ids.gt, quantity: 2 }] }), '点单')
  ok(await post(S, '/bar/order/place', { orderId: a3, items: [{ productId: ids.nut, quantity: 1 }] }), '加单')
  // A4：店员点两杯古典一份坚果，出品，送一杯古典、出品后退一份坚果，现金收齐，清台
  const a4 = ok(await post(S, '/bar/order/open', { tableId: T('A4'), guests: 2 }), '开台 A4')
  ok(await post(S, '/bar/order/place', { orderId: a4, items: [{ productId: ids.old, quantity: 2 }, { productId: ids.nut, quantity: 1 }] }), '点单')
  d = ok(await get(O, '/bar/order/get', { id: a4 }), '取单')
  ok(await post(S, '/bar/order/batch-made', { id: d.batches[0].id }), '出品')
  const it = (name) => d.batches[0].items.find((i) => i.productName === name).id
  ok(await post(S, '/bar/order/gift-item', { itemId: it('古典'), quantity: 1, reason: '老客' }), '赠送')
  ok(await post(S, '/bar/order/void-item', { itemId: it('盐烤坚果'), quantity: 1, reason: '上错了' }), '退单')
  const info = ok(await get(O, '/bar/pay/info', { orderId: a4 }), '账')
  ok(await post(O, '/bar/pay/pay', { orderId: a4, method: 3, amount: info.unpaid ?? info.payable }), '收现金')
  ok(await post(O, '/bar/order/clear', { orderId: a4 }), '清台')
  // 存酒三瓶、记一笔开销
  ok(await post(O, '/bar/wine/store', { customerName: '王先生', customerPhone: '13800006621', productName: '麦卡伦 12 年', remain: 50, count: 1, days: 30 }), '存酒')
  ok(await post(O, '/bar/wine/store', { customerName: '赵女士', customerPhone: '13900007788', productName: '山崎 12 年', remain: 100, count: 2, days: 3 }), '存酒')
  ok(await post(O, '/bar/ledger/expense-add', { amount: 8600, category: 2, note: '冰块' }), '记一笔')
  writeFileSync(HERE, JSON.stringify({ tenantId: A.tenantId, name: A.name, username: A.username, password: A.password, staffUser: st.username, staffPass: fresh, ids }))
  for (const f of LOGINS) writeFileSync(f, JSON.stringify({ owner: { u: A.username, p: A.password }, staff: { u: st.username, p: fresh } }))
  console.log('建好了：', A.name, '编号', A.tenantId, '；A1 一轮待出品，A2 已结清没清台，A3 两轮待出品，A4 结清清台（送一杯、出品后退一份），存酒 3 瓶，支出一笔')
} else if (what === 'del') {
  const shop = JSON.parse(readFileSync(HERE, 'utf8'))
  const env = loadEnv()
  const t = await call('GET', '/system/tenant/get-id-by-name', { query: { name: env.BARPOS_ADMIN_TENANT } })
  const root = { tenantId: t.data, token: await login(t.data, env.BARPOS_ADMIN_USER, env.BARPOS_ADMIN_PASSWORD) }
  const g = await call('GET', '/system/tenant/get', { ...root, query: { id: shop.tenantId } })
  const name = g.data && g.data.name
  if (!name || !name.startsWith('小程序走查店')) { console.log('名字对不上，不删：', name) } else {
    const r = await call('DELETE', '/system/tenant/delete', { ...root, query: { id: shop.tenantId } })
    console.log('删除', name, '→', r.code, r.msg || '')
  }
  for (const f of [...LOGINS, HERE]) if (existsSync(f)) rmSync(f)
  console.log('带账号的临时文件删了')
} else console.log('用法：node h5-shop.mjs setup | del')
