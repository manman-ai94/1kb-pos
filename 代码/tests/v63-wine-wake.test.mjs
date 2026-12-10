// 0.6.0-Batch1 存酒到期唤醒（BarWineWakeService）：
// - 名单：7 天之内到期和已过期的，按手机号一位客人一行；按最急的那一瓶分到 3 天内 / 7 天内 / 已过期；远的不在名单里。
// - 记一次联系（打电话、复制话术），3 天之内归到"已唤醒"；短信没开通时报"短信还没开通"。
// - 批量续期只能 7 / 15 / 30 / 60 天，只有店主；过期的从今天算起；续完就不在名单里了。
// - 要看营业数；别家店看不到。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addStaff, setModules, bizToday, addDays, sql } from './lib.mjs'

let ctx, A, B, jie, boss
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const post = (who, path, body) => call('POST', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })
const store = async (name, phone, wine, days) => ok(await post(A, '/bar/wine/store', { customerName: name, customerPhone: phone, productName: wine, remain: 60, count: 1, days: Math.max(days, 1) }), '存酒')[0]
const expireOn = (id, date) => sql(`update bar_wine set expire_at = '${date}' where tenant_id = ${Number(A.tenantId)} and id = ${Number(id)}`)
const list = async (who = A) => ok(await get(who, '/bar/wine/wake-list'), '唤醒名单')
const ymd = (a) => (Array.isArray(a) ? `${a[0]}-${String(a[1]).padStart(2, '0')}-${String(a[2]).padStart(2, '0')}` : String(a))
const w = {}

before(async () => {
  ctx = await createShops(['A', 'B'], '唤醒测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['wine'])
  await setModules(ctx.root, B, ['wine'])
  jie = await addStaff(A, '阿杰', {})
  boss = await addStaff(A, '合伙人', { canSeeSales: true })
  const today = bizToday()
  w.lin1 = await store('林先生', '13800138842', '麦卡伦 12 年', 2); expireOn(w.lin1, addDays(today, 2))
  w.lin2 = await store('林先生', '13800138842', '山崎 12 年', 6); expireOn(w.lin2, addDays(today, 6))
  w.zhou = await store('周女士', '13911225910', '响 和风醇韵', 5); expireOn(w.zhou, addDays(today, 5))
  w.lu = await store('陆先生', '13688993301', '拉弗格 10 年', 1); expireOn(w.lu, addDays(today, -4))
  w.far = await store('远先生', '13700000000', '白州', 30)
})
after(async () => { await ctx.cleanup() })

test('名单按客人合并、按最急的一瓶分段；远的不在里面', async () => {
  const l = await list()
  assert.deepEqual(l.map((g) => [g.name, g.phone, g.segment, g.daysLeft, g.wines.length]).sort(), [
    ['周女士', '13911225910', 'd7', 5, 1], ['林先生', '13800138842', 'd3', 2, 2], ['陆先生', '13688993301', 'expired', -4, 1],
  ].sort())
  const lin = l.find((g) => g.name === '林先生')
  assert.deepEqual(lin.wines.map((b) => [b.productName, b.daysLeft]), [['麦卡伦 12 年', 2], ['山崎 12 年', 6]], '急的在前')
})

test('记一次联系：3 天之内归到已唤醒；短信没开通', async () => {
  assert.equal(ok(await post(boss, '/bar/wine/wake-mark', { phone: '13911225910', channel: 1 }), '打了电话'), false)
  const zhou = (await list()).find((g) => g.name === '周女士')
  assert.equal(zhou.segment, 'woke')
  assert.ok(zhou.lastRemindAt)
  assert.equal((await post(boss, '/bar/wine/wake-mark', { phone: '13800138842', channel: 2 })).code, 1100042003, '短信还没开通')
  assert.equal((await post(boss, '/bar/wine/wake-mark', { phone: '13700000000', channel: 1 })).code, 1100042002, '不在名单里的记不了')
  assert.equal((await post(boss, '/bar/wine/wake-mark', { phone: '13800138842', channel: 9 })).code, 1100042001)
  // 四天前联系过的不算
  sql(`update bar_wine_remind_log set reminded_at = date_sub(now(), interval 4 day) where tenant_id = ${Number(A.tenantId)}`)
  assert.equal((await list()).find((g) => g.name === '周女士').segment, 'd7', '过了 3 天又回到名单里')
})

test('批量续期：只能 7、15、30、60 天，只有店主；过期的从今天算起；续完不在名单里', async () => {
  assert.equal((await post(A, '/bar/wine/extend-batch', { ids: [w.lu], days: 10 })).code, 1100042005)
  assert.equal((await post(A, '/bar/wine/extend-batch', { ids: [], days: 30 })).code, 1100042006)
  assert.notEqual((await post(boss, '/bar/wine/extend-batch', { ids: [w.lu], days: 30 })).code, 0, '合伙人不是店主，延不了')
  assert.equal(ok(await post(A, '/bar/wine/extend-batch', { ids: [w.lu, w.lin1, w.lin2], days: 30 }), '店主一次续三瓶'), 3)
  const all = ok(await get(A, '/bar/wine/list'), '存酒').list
  const today = bizToday()
  assert.equal(ymd(all.find((x) => x.id === w.lu).expireAt), addDays(today, 30), '过期的从今天算起')
  assert.equal(ymd(all.find((x) => x.id === w.lin1).expireAt), addDays(today, 32), '没过期的接着原来的日子往后延')
  assert.deepEqual((await list()).map((g) => g.name), ['周女士'], '续过的不在名单里了')
  // 有一瓶不成（已经取走的）全都不成
  ok(await post(A, '/bar/wine/take', { id: w.zhou, customerPhone: '13911225910', remainAfter: 0 }), '周女士的取完了')
  const before = ymd(ok(await get(A, '/bar/wine/list'), '存酒').list.find((x) => x.id === w.far).expireAt)
  assert.notEqual((await post(A, '/bar/wine/extend-batch', { ids: [w.far, w.zhou], days: 7 })).code, 0)
  assert.equal(ymd(ok(await get(A, '/bar/wine/list'), '存酒').list.find((x) => x.id === w.far).expireAt), before, '另一瓶也没延')
})

test('要看营业数；别家店看不到', async () => {
  assert.notEqual((await get(jie, '/bar/wine/wake-list')).code, 0, '看不了营业数的人看不到带手机号的名单')
  assert.deepEqual(await list(B), [])
  assert.notEqual((await post(B, '/bar/wine/extend-batch', { ids: [w.far], days: 7 })).code, 0)
})
