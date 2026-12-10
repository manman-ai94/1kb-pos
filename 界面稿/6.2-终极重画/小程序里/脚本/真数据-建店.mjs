// 建一家临时测试店给 6.2 真数据页用（本机后端）：两个区域 6 张桌、三个分类 6 款酒。账号存在参数给的临时文件里（不进项目），验完用 真数据-删店.mjs 删。
// 用法（在 代码/ 里）：node <本文件> <放账号的临时文件>
import { writeFileSync } from 'node:fs'
import { call, createShops, setModules, addStaff, addGroupon } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
const out = process.argv[2]; if (!out) throw new Error('要给一个放账号的临时文件')
const ok = (r, what) => { if (r.code !== 0) throw new Error(what + '失败：' + r.code + ' ' + r.msg); return r.data }
const ctx = await createShops(['A'], '小程序走查店')
const A = ctx.shops.A
await setModules(ctx.root, A, ['wine', 'perf', 'output', 'ledger', 'promo', 'digest'])
const hall = ok(await call('POST', '/bar/area/create', { ...A, body: { name: '大厅' } }), '建区域')
const bar = ok(await call('POST', '/bar/area/create', { ...A, body: { name: '吧台' } }), '建区域')
ok(await call('POST', '/bar/table/batch-create', { ...A, body: { areaId: hall, prefix: 'A', start: 1, count: 4, seats: 4 } }), '建桌台')
ok(await call('POST', '/bar/table/batch-create', { ...A, body: { areaId: bar, prefix: 'B', start: 1, count: 2, seats: 2 } }), '建桌台')
const c1 = ok(await call('POST', '/bar/category/create', { ...A, body: { name: '特调' } }), '建分类')
const c2 = ok(await call('POST', '/bar/category/create', { ...A, body: { name: '整瓶' } }), '建分类')
const c3 = ok(await call('POST', '/bar/category/create', { ...A, body: { name: '小食' } }), '建分类')
const mk = async (body) => ok(await call('POST', '/bar/product/create', { ...A, body }), '建酒款')
const neg = await mk({ categoryId: c1, name: '桂花尼格罗尼', enName: 'Osmanthus Negroni', price: 8800, specs: [{ name: '冰', options: [{ name: '老冰球' }, { name: '少冰' }] }, { name: '基酒', options: [{ name: '标准' }, { name: '加重基酒', priceDelta: 2000 }] }] })
const gt = await mk({ categoryId: c1, name: '迷迭香金汤力', enName: 'Rosemary G&T', price: 7800 })
await mk({ categoryId: c1, name: '烟熏教父', price: 9800 })
await mk({ categoryId: c2, name: '麦卡伦 12 年双桶', price: 128000 })
await mk({ categoryId: c3, name: '黑松露薯条', price: 4800 })
await mk({ categoryId: c3, name: '盐烤坚果', price: 3850 })
// 团购套餐：美团的双人微醺特调套餐 ¥128，两杯都是迷迭香金汤力（固定的，不用挑）
await addGroupon(A, { platform: 1, type: 1, name: '双人微醺特调套餐', price: 12800, contents: [{ qty: 2, productIds: [gt] }] })
// 店员阿杰：能退单、能赠送（每班不限额）
const jie = await addStaff(A, '阿杰', { canVoid: true, canGift: true })
writeFileSync(out, JSON.stringify({ tenantId: A.tenantId, name: A.name, username: A.username, password: A.password, staffUser: jie.username, staffPass: jie.password }))
console.log('临时测试店建好了：', A.name, '编号', A.tenantId)
