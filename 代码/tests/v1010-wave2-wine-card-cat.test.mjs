// 1.0.10 Wave 2 综合回归测试：
// - 今日-8（6A）：同一次批量存酒订单（多款多瓶 + 整/余分离）共用同一个 cardNo 与 takeCode，且按 cardNo+takeCode 可一次查出整单所有瓶
// - 今日-9：stockStats 返回单品所属 categoryId / categoryName 供库存左边竖列按分类筛选
// - 今日-1（1A）：商品 batch-update status=2 真下架持久化 + status=0 恢复上架
// - 昨日-20：无桌直存（orderId=null）零空指针正常入柜
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, setModules, rid } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, catWhisky, catBeer, pMacallan, pBud

before(async () => {
  ctx = await createShops(['A'], 'w2酒卡')
  ;({ A } = ctx.shops)
  await setModules(ctx.root, A, ['wine'])
  catWhisky = ok(await post(A, '/bar/category/create', { name: '洋酒', sort: 1 }), '建洋酒分类')
  catBeer = ok(await post(A, '/bar/category/create', { name: '啤酒', sort: 2 }), '建啤酒分类')
  pMacallan = ok(await post(A, '/bar/product/create', { categoryId: catWhisky, name: '麦卡伦12年', price: 128000, storagePolicy: 2, storageDays: 30 }), '建洋酒')
  pBud = ok(await post(A, '/bar/product/create', { categoryId: catBeer, name: '百威铝瓶', price: 3800, storagePolicy: 2, storageDays: 30 }), '建啤酒')
})

after(async () => { if (ctx) await ctx.cleanup() })

test('今日-8 & 昨日-20：无桌直存多款多瓶共用同一酒卡号与取酒号，且凭卡可查出整单', async () => {
  const ids = ok(await post(A, '/bar/wine/store-batch', {
    customerName: '张总',
    customerPhone: '13800138088',
    items: [
      { productId: pMacallan, productName: '麦卡伦12年', count: 2, remain: 100 },
      { productId: pMacallan, productName: '麦卡伦12年', count: 1, remain: 50 },
      { productId: pBud, productName: '百威铝瓶', count: 3, remain: 100 },
    ],
    requestId: rid('w2-batch'),
  }), '无桌批量存酒')
  assert.equal(ids.length, 6, '应生成 6 条独立瓶记录（2整+1余+3整）')

  const mg = ok(await get(A, '/bar/wine/manage', { phone: '13800138088' }), '查存酒管理')
  assert.equal(mg.list.length, 6)
  const cards = new Set(mg.list.map(w => w.cardNo))
  const codes = new Set(mg.list.map(w => w.takeCode))
  assert.equal(cards.size, 1, '同一次存酒订单所有酒水必须共用 1 个酒卡号')
  assert.equal(codes.size, 1, '同一次存酒订单所有酒水必须共用 1 个取酒号')
  const [sharedCard] = [...cards]
  const [sharedCode] = [...codes]
  assert.ok(sharedCard && sharedCode)

  // 用该酒卡号 + 取酒号一次智能查出整单 6 瓶
  const found = ok(await get(A, '/bar/wine/smart-find', { cardNo: sharedCard, takeCode: sharedCode }), '按统一卡号查酒')
  assert.equal(found.length, 6)
})

test('今日-9：库存统计返回 categoryId 与 categoryName 供左栏分类筛选', async () => {
  const stats = ok(await get(A, '/bar/wine/stock-stats', { range: 'all', bottleType: 'all' }), '查库存统计')
  const mac = stats.items.find(x => x.productName === '麦卡伦12年')
  const bud = stats.items.find(x => x.productName === '百威铝瓶')
  assert.ok(mac && mac.categoryId === catWhisky && mac.categoryName === '洋酒', '麦卡伦应归属洋酒分类')
  assert.ok(bud && bud.categoryId === catBeer && bud.categoryName === '啤酒', '百威应归属啤酒分类')
})

test('今日-1（1A）：商品真下架 status=2 与重新上架 status=0 持久化', async () => {
  ok(await post(A, '/bar/product/batch-update', { productIds: [pBud], status: 2 }), '真下架')
  const offP = ok(await get(A, '/bar/product/get', { id: pBud }), '查下架态')
  assert.equal(offP.status, 2)
  ok(await post(A, '/bar/product/batch-update', { productIds: [pBud], status: 0 }), '恢复上架')
  const onP = ok(await get(A, '/bar/product/get', { id: pBud }), '查上架态')
  assert.equal(onP.status, 0)
})
