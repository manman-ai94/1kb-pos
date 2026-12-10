// 体验环境的自查：安全开关是不是真关着、演示账号登不登得上、演示数据在不在、两家店是不是互相看不到。
// 只看不改（会留下几条登录记录、几次登录失败的记录）。不打印任何密码。
// 跑法（在 代码/ 里）：bash deploy/tiyan/tunnel.sh node deploy/tiyan/check-tiyan.mjs
import { readFileSync } from 'node:fs'
import { call, barLogin, BASE } from '../../tests/lib.mjs'

if (!process.env.BARPOS_API || /:48080(\/|$)/.test(BASE)) throw new Error('这个脚本只对着体验环境跑：用 bash deploy/tiyan/tunnel.sh node deploy/tiyan/check-tiyan.mjs')
const ROOT = BASE.replace(/\/admin-api$/, '')
let bad = 0
const ok = (pass, what, detail = '') => { if (!pass) bad++; console.log(`${pass ? '  对' : '【不对】'} ${what}${detail ? '：' + detail : ''}`) }
const raw = async (path, opts = {}) => {
  const res = await fetch(ROOT + path, { redirect: 'manual', ...opts })
  const type = res.headers.get('content-type') || ''
  const text = /octet-stream/.test(type) ? '<二进制>' : (await res.text()).slice(0, 4000)
  return { status: res.status, type, text }
}

console.log('一、不该开的东西是不是都关着（直接问后端，没经过转发）')
// 后端对"没有这个地址""没登录"回的是 HTTP 200 加一段 {"code":404|401|403,...}：回这个，或者 HTTP 不是 200，才算进不去
const closed = (r) => {
  if (r.status !== 200) return true
  try { const j = JSON.parse(r.text); return [401, 403, 404].includes(j.code) } catch { return false }
}
for (const [path, name] of [
  ['/v3/api-docs', '接口文档的数据'],
  ['/v3/api-docs/swagger-config', '接口文档的目录'],
  ['/swagger-resources', '接口文档的目录（旧式）'],
  ['/swagger-ui/index.html', '接口文档页（swagger）'],
  ['/druid/index.html', '数据库监控台'],
  ['/druid/login.html', '数据库监控台的登录页'],
  ['/actuator', '监控：端点目录'],
  ['/actuator/env', '监控：环境变量'],
  ['/actuator/beans', '监控：全部零件'],
  ['/actuator/heapdump', '监控：内存快照'],
  ['/actuator/configprops', '监控：配置'],
  ['/actuator/loggers', '监控：日志级别'],
  ['/admin', '底座自带的监控台'],
  ['/admin/applications', '底座自带的监控台里的数据']
]) {
  const r = await raw(path)
  ok(closed(r), `${name}（${path}）进不去`, `HTTP ${r.status} ${r.text.replace(/\s+/g, ' ').slice(0, 60)}`)
}
{
  // /doc.html 是接口文档那个零件自带的一张静态网页，关掉文档以后这张空壳还在，但它要的数据（上面几项）一样都取不到，里面什么都显示不出来。
  // 外面也到不了这里（转发只放 /admin-api/bar/ 这些）。所以只提一句，不算不对
  const r = await raw('/doc.html')
  console.log(`  注 接口文档的空壳网页（/doc.html）${closed(r) ? '进不去' : '还在，但取不到任何接口数据（上面几项都关着），外面也到不了它'}`)
}
{
  const r = await call('GET', '/system/user/profile/get', { token: 'test1', tenantId: 1 })
  ok(r.code === 401, '模拟登录关了（拿底座的万能凭证 test1 冒充 1 号用户，被拒）', `${r.code} ${r.msg}`)
}
{
  const r = await call('POST', '/system/auth/login', { tenantId: 1, body: { username: 'admin', password: 'admin123' } })
  ok(r.code !== 0, '平台管理员的公开默认密码登不上了', `${r.code} ${r.msg}`)
}
for (const [username, password] of [['yudao', '123456'], ['test', 'test123'], ['admin123', 'admin123'], ['goudan', '123456']]) {
  const r = await call('POST', '/bar/auth/login', { body: { username, password } })
  ok(r.code !== 0, `底座的演示账号 ${username} 登不上`, `${r.code} ${r.msg}`)
}
for (const [path, body, name] of [
  ['/system/auth/register', { username: 'zzcheck01', nickname: 'x', password: 'Zz123456x', tenantName: '平台' }, '自助注册'],
  ['/system/auth/sms-login', { mobile: '13800000000', code: '9999' }, '短信登录'],
  ['/system/auth/send-sms-code', { mobile: '13800000000', scene: 1 }, '发短信验证码'],
  ['/system/auth/reset-password', { mobile: '13800000000', code: '9999', password: 'Zz123456x' }, '短信找回密码']
]) {
  const r = await call('POST', path, { tenantId: 1, body })
  ok(r.code !== 0, `${name}关着`, `${r.code} ${r.msg}`)
}

console.log('二、演示账号都登得上，各自的身份和权限')
const rows = readFileSync(process.env.BARPOS_ACCOUNTS, 'utf8').split('\n').filter((l) => /^\| (二楼酒馆|夜航船) \|/.test(l)).map((l) => l.split('|').map((s) => s.trim()))
const who = {}
for (const [, shop, username, password] of rows) {
  try {
    const me = await barLogin(username, password)
    who[username] = me
    const info = (await call('GET', '/bar/shop/me', me)).data || {}
    const perms = info.perms || {}
    const on = Object.entries(perms).filter(([, v]) => v === true).map(([k]) => k)
    ok(info.shopName === shop && !info.mustChangePassword, `${shop} ${username} 登得上，进的是自己的店，不用先改密码`, `${info.nickname}${info.owner ? '（店主）' : ''}；开着的权限 ${on.length ? on.join(',') : '无'}${perms.discountFloor != null ? '；最多优惠到 ' + perms.discountFloor : ''}；模块 ${(info.modules || []).join(',') || '无'}`)
  } catch (e) { ok(false, `${shop} ${username} 登得上`, e.message) }
}

console.log('三、二楼酒馆的演示数据')
// 2026-12-08 改：这一节原来把刚灌好时的数写死了（分类 7 个、员工 4 人、没有开着的桌……）。现在有人拿着权限全开的账号在里面体验，
// 开台、加酒、存取酒、交班、加账号都会让这些数变。所以改成：取得到、演示的底子还在就算对；现在是多少照实写出来，
// 跟刚灌好时不一样的写明"之后有人动过"，不算不对
const was = (now, seeded, unit) => `${now} ${unit}` + (now === seeded ? '' : `（刚灌好时 ${seeded} ${unit}，之后有人动过）`)
const DEMO_STAFF = ['erlou', 'xiaozhou', 'ajie', 'laowang']
const A = who.erlou
const get = async (path, query) => { const r = await call('GET', path, { ...A, query }); if (r.code !== 0) throw new Error(`${path} ${r.code} ${r.msg}`); return r.data }
try {
  const cats = await get('/bar/category/list'); ok(cats.length >= 1, '分类还在', was(cats.length, 7, '个'))
  const prod = await get('/bar/product/page', { pageNo: 1, pageSize: 200 }); ok(prod.total >= 1, '酒单还在', was(prod.total, 11, '款'))
  const tables = await get('/bar/table/list'); ok(tables.length >= 1, '桌台还在', `${was(tables.length, 16, '张')}，停用 ${tables.filter((t) => t.status !== 0).map((t) => t.no).join(',')}`)
  const open = await get('/bar/order/open-list'); ok(Array.isArray(open), '开着的桌取得到', was(open.length, 0, '张'))
  const staff = await get('/bar/staff/list'); ok(DEMO_STAFF.every((n) => staff.some((u) => u.username === n)), '演示的四个账号都在（店主、小周、阿杰、老王）', `${was(staff.length, 4, '人')}：` + staff.map((u) => `${u.username}/${u.owner ? '店主' : u.positionName}`).join('、'))
  const wine = await get('/bar/wine/list'); ok(typeof wine.storedCount === 'number', '存酒取得到', was(wine.storedCount, 7, '瓶'))
  const promo = await get('/bar/promo/list'); ok(Array.isArray(promo), '预设优惠取得到', `${was(promo.length, 5, '条')}：` + promo.map((p) => p.name).join('、'))
  const grp = await get('/bar/groupon/list'); ok(Array.isArray(grp), '团购项目取得到', `${was(grp.length, 3, '个')}：` + grp.map((g) => g.name).join('、'))
  const shift = await get('/bar/shift/current'); console.log(`  注 ${shift ? `有一班开着：营业日 ${shift.bizDate || ''} 开班 ${shift.openedAt || shift.openTime || ''}` : '现在没有开着的班（有人交过班了；下一次开台、收款会自动开一班）'}`)
  const boss = await get('/bar/work/boss'); ok(boss != null, '老板工作台取得到数', JSON.stringify(boss).slice(0, 160))
  const led = await get('/bar/ledger/summary'); ok(typeof led.fixedFilled === 'boolean', '记账取得到', `月份 ${led.month}，这个月的固定开销${led.fixedFilled ? '填了' : '还没填（换了月份要重新填）'}`)
  const rule = await get('/bar/perf/rule'); ok(typeof rule?.rateBp === 'number', '提成规则取得到', `${rule?.rateBp === 500 ? '全店 5%' : `rateBp=${rule?.rateBp}（刚灌好时是全店 5%，之后有人改过）`}，按瓶提的 ${(rule?.products || []).length} 款`)
  const perf = await get('/bar/perf/board'); ok(perf != null, '业绩页取得到数', JSON.stringify(perf).slice(0, 160))
  const dig = await get('/bar/digest/get'); ok(dig != null, '每日小结取得到', JSON.stringify(dig).slice(0, 160))
  const done = await get('/bar/order/closed-list')
  // 不写死张数：这里只列今天这个营业日的单，谁来体验一下、过了一天，都会变（刚装好那天是种子的 4 张现金单）
  ok(Array.isArray(done), '今日订单取得到', `${done.length} 张结清的` + (done.length ? '：' + done.map((o) => `${o.tableNo} ¥${(o.payAmount / 100).toFixed(2)}`).join('、') : ''))
  // 第四节要拿一张单去看结账页：今天结清的没有，就拿一张开着的
  globalThis.sampleOrderId = done[0]?.id ?? (await get('/bar/order/open-list'))[0]?.id
} catch (e) { ok(false, '取二楼酒馆的数据', e.message) }

console.log('四、模拟顾客已付开着（用户 2026-12-06 定的：体验环境也开）')
{
  // 拿一个不存在的收款编号去调：开关关着回"这里不能模拟支付"（1100005008），开着才会往下走到"找不到这笔收款"。什么都不会改
  const r = await call('POST', '/bar/pay/fake-confirm', { ...A, body: { id: 999999999, method: 1 } })
  ok(r.code !== 0 && r.code !== 1100005008, '"模拟顾客已付"开着（拿不存在的收款编号去调，回的是找不到这笔收款，不是"这里不能模拟支付"）', `${r.code} ${r.msg}`)
  if (globalThis.sampleOrderId) {
    const info = await call('GET', '/bar/pay/info', { ...A, query: { orderId: globalThis.sampleOrderId } })
    ok(info.code === 0 && info.data.fakePay === true, '结账页拿到的开关是开（小程序据此显示"模拟顾客已付"按钮）', `fakePay=${info.data?.fakePay}`)
  } else {
    console.log('  注 今天还没有单，没法从结账页再核对一遍开关（上一条已经核对过）')
  }
}

console.log('五、两家店互相看不到')
const B = who.yehang
{
  const c = await call('GET', '/bar/category/list', B); ok(c.code === 0 && c.data.length === 0, '夜航船看不到二楼酒馆的分类（自己是空的）', String(c.data?.length))
  const t = await call('GET', '/bar/table/list', B); ok(t.code === 0 && t.data.length === 0, '夜航船看不到二楼酒馆的桌台', String(t.data?.length))
  const w = await call('GET', '/bar/wine/list', B); ok(w.code !== 0 || (w.data.storedCount || 0) === 0, '夜航船看不到二楼酒馆的存酒（它没开通存酒）', `${w.code} ${w.msg || ''}`)
  if (globalThis.sampleOrderId) {
    const o = await call('GET', '/bar/order/get', { ...B, query: { id: globalThis.sampleOrderId } }); ok(o.code !== 0 || !o.data, '夜航船拿二楼酒馆的单号取不到单', `${o.code} ${o.msg || ''}`)
    const p = await call('GET', '/bar/pay/info', { ...B, query: { orderId: globalThis.sampleOrderId } }); ok(p.code !== 0, '夜航船拿二楼酒馆的单号取不到账', `${p.code} ${p.msg || ''}`)
  }
  // 店主调底座的管理接口：一律没权限
  const u = await call('GET', '/system/user/page', { ...A, query: { pageNo: 1, pageSize: 10 } }); ok(u.code === 403, '店主调底座的用户管理接口：没权限', `${u.code} ${u.msg}`)
  const tn = await call('GET', '/system/tenant/page', { ...A, query: { pageNo: 1, pageSize: 10 } }); ok(tn.code !== 0, '店主调底座的店铺管理接口：没权限', `${tn.code} ${tn.msg}`)
}
console.log(bad ? `\n有 ${bad} 项不对` : '\n全部都对')
process.exitCode = bad ? 1 : 0
