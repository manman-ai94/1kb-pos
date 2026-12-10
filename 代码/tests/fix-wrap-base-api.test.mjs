// 收尾（总核对查出来的）：底座里我们用不到、却能绕开店铺规矩的几个口子，一律关掉。
// ① 全平台共用的底座接口（店铺、套餐、菜单、底座基础设施 /infra/**）只给平台用：原来建店用的"普通套餐"里带着这些权限，
//    任何店主都能列出全平台的店铺和联系人手机号、改别家店、删别家店、给自己加名额和续期、拿到文件存储的密钥。
//    2026-12-01（简报小事 8）起店用"店铺"套餐、没有这些权限了；我们的拦截在底座查权限之前，所以这里测出来报的照样是"只有平台能用"。
//    不用登录也能看的店铺名单（simple-list）：没登录的拒。按店名查店铺编号（登录、测试、脚本都用）照旧不用登录。
// ② 底座的自助注册：不用登录就能往任何一家店里开账号（库里那个开关出厂是开着的），关掉。
// ③ 底座的短信登录、发短信验证码、短信找回密码：验证码曾经写死成 9999，知道手机号就能登成店主、改掉他的密码，关掉。
// ④ 店铺被删以后，平台进店看"我是谁"报"店铺不存在"，不再空指针成"系统异常"。
// 跑法：后端启动后，在 代码/ 里运行  node --test tests/
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'
import { call, createShops, addStaff, visit, sql } from './lib.mjs'

const UNAUTHORIZED = 401
const ACCOUNT_REGISTER_OFF = 1100007032
const SMS_AUTH_OFF = 1100007033
const PLATFORM_API_ONLY = 1100007034
const TENANT_NOT_EXISTS = 1002015000

let ctx, A, B, C
const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const failWith = (r, code, what) => assert.equal(r.code, code, `${what}：应该报 ${code}，实际是 ${r.code} ${r.msg}`)
const tenantRow = (shop) => sql(`select name, contact_name, account_count, deleted + 0 from system_tenant where id = ${Number(shop.tenantId)}`)[0]
// 随机的假手机号（库里没有这个号码，万一没拦住也发不出短信：底座先查"手机号不存在"）
const fakeMobile = () => '199' + String(parseInt(randomBytes(4).toString('hex'), 16) % 100000000).padStart(8, '0')

before(async () => {
  ctx = await createShops(['A', 'B', 'C'], '底座口子测试')
  ;({ A, B, C } = ctx.shops)
})
after(async () => { await ctx.cleanup() })

test('① 店主调全平台共用的底座接口一律被拒，别家店一点没变；平台照常；没登录的看不到店铺名单', async () => {
  const before = tenantRow(B)
  const lead = await addStaff(A, '店长', { canAdmin: true, canSeeSales: true, canSeeBooks: true, canPromo: true })
  for (const who of [A, lead]) {
    failWith(await call('GET', '/system/tenant/page', { ...who, query: { pageNo: 1, pageSize: 10 } }), PLATFORM_API_ONLY, '列全平台的店铺')
    failWith(await call('GET', '/system/tenant/get', { ...who, query: { id: B.tenantId } }), PLATFORM_API_ONLY, '看别家店')
    failWith(await call('GET', '/system/tenant/simple-list', who), PLATFORM_API_ONLY, '店铺名单')
    failWith(await call('PUT', '/system/tenant/update', {
      ...who,
      body: { id: B.tenantId, name: B.name, contactName: '被改了', status: 0, packageId: B.packageId, expireTime: Date.now() + 3650 * 24 * 3600 * 1000, accountCount: 999 }
    }), PLATFORM_API_ONLY, '改别家店')
    failWith(await call('DELETE', '/system/tenant/delete', { ...who, query: { id: B.tenantId } }), PLATFORM_API_ONLY, '删别家店')
    failWith(await call('POST', '/system/tenant/create', {
      ...who,
      body: { name: '店主建的店' + randomBytes(3).toString('hex'), contactName: 'x', status: 0, packageId: A.packageId, expireTime: Date.now() + 86400000, accountCount: 10, username: 'u' + randomBytes(5).toString('hex'), password: randomBytes(9).toString('base64url') }
    }), PLATFORM_API_ONLY, '建新店')
    for (const path of ['/system/tenant-package/page', '/system/menu/list', '/infra/file-config/page', '/infra/config/page', '/infra/data-source-config/list', '/infra/job/page']) {
      const r = await call('GET', path, { ...who, query: { pageNo: 1, pageSize: 10 } })
      failWith(r, PLATFORM_API_ONLY, `店里的人看 ${path}`)
      assert.ok(r.data == null, `${path} 什么都没回`)
    }
    failWith(await call('DELETE', '/system/menu/delete', { ...who, query: { id: 99999999 } }), PLATFORM_API_ONLY, '删全平台的菜单')
  }
  assert.deepEqual(tenantRow(B), before, 'B 店的名字、联系人、名额都没变，也没被删')
  // 店铺后台、商家端用的照常（这几条不在里面）
  ok(await call('GET', '/bar/shop/me', A), '店主看我是谁')
  // 平台照常
  ok(await call('GET', '/system/tenant/page', { ...ctx.root, query: { pageNo: 1, pageSize: 10 } }), '平台列店铺')
  ok(await call('GET', '/system/tenant-package/simple-list', ctx.root), '平台取套餐')
  ok(await call('GET', '/system/tenant/simple-list', ctx.root), '平台切店的下拉')
  ok(await call('GET', '/infra/config/page', { ...ctx.root, query: { pageNo: 1, pageSize: 10 } }), '平台看系统参数')
  // 没登录：店铺名单拒；按店名查编号照旧（登录、测试、脚本都用）
  failWith(await call('GET', '/system/tenant/simple-list', { tenantId: A.tenantId }), UNAUTHORIZED, '没登录看店铺名单')
  assert.equal(ok(await call('GET', '/system/tenant/get-id-by-name', { query: { name: A.name } }), '没登录按店名查编号'), A.tenantId)
})

test('② 底座的自助注册关掉：不登录往一家店里开账号被拒，什么都没建', async () => {
  const username = 'reg' + randomBytes(5).toString('hex')
  const r = await call('POST', '/system/auth/register', { tenantId: A.tenantId, body: { username, nickname: '路人甲', password: randomBytes(9).toString('base64url') } })
  failWith(r, ACCOUNT_REGISTER_OFF, '自助注册')
  assert.ok(r.data == null, '没回登录凭证')
  assert.equal(sql(`select count(*) from system_users where username = '${username}'`)[0], '0', '库里没有这个账号')
  // 带着登录凭证调也一样
  failWith(await call('POST', '/system/auth/register', { ...A, body: { username, nickname: '路人甲', password: randomBytes(9).toString('base64url') } }), ACCOUNT_REGISTER_OFF, '登录了再注册')
})

test('③ 短信登录、发短信验证码、短信找回密码关掉：不发码、不存码，拿 9999 登不上、改不了密码', async () => {
  const mobile = fakeMobile()
  failWith(await call('POST', '/system/auth/send-sms-code', { tenantId: A.tenantId, body: { mobile, scene: 21 } }), SMS_AUTH_OFF, '发登录验证码')
  failWith(await call('POST', '/system/auth/send-sms-code', { tenantId: A.tenantId, body: { mobile, scene: 23 } }), SMS_AUTH_OFF, '发找回密码验证码')
  failWith(await call('POST', '/system/auth/sms-login', { tenantId: A.tenantId, body: { mobile, code: '9999' } }), SMS_AUTH_OFF, '拿 9999 短信登录')
  failWith(await call('POST', '/system/auth/reset-password', { tenantId: A.tenantId, body: { mobile, code: '9999', password: randomBytes(9).toString('base64url') } }), SMS_AUTH_OFF, '拿 9999 找回密码')
  assert.equal(sql(`select count(*) from system_sms_code where mobile = '${mobile}'`)[0], '0', '库里没存验证码')
  // 账号密码登录照常
  ok(await call('POST', '/bar/auth/login', { body: { username: A.username, password: A.password } }), '账号密码登录')
})

test('④ 店铺被删以后，平台进店看"我是谁"报"店铺不存在"，不是"系统异常"', async () => {
  ok(await call('GET', '/bar/shop/me', visit(ctx.root, C)), '删之前平台进店看我是谁')
  ok(await call('DELETE', '/system/tenant/delete', { ...ctx.root, query: { id: C.tenantId } }), '平台删掉 C 店')
  const r = await call('GET', '/bar/shop/me', visit(ctx.root, C))
  failWith(r, TENANT_NOT_EXISTS, '删掉以后平台进店看我是谁')
})
