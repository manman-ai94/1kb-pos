// 本机第一次搭好之后跑一次：清掉底座自带的示例店铺、把平台的名字和管理员密码换掉、建"店铺"套餐、用它建两家演示用的店。
// 可以重复跑：做过的步骤会跳过。跑法：后端启动后，在 代码/ 里运行  node scripts/setup-local.mjs
// 注意：第 3 步会删掉名字以"防串店测试"开头的店，自动测试正在跑的时候别跑这个脚本
import { readFileSync, writeFileSync } from 'node:fs'
import { execFileSync } from 'node:child_process'
import { randomBytes } from 'node:crypto'
import { join } from 'node:path'
import { loadEnv, call, login, here } from '../tests/lib.mjs'

const envPath = join(here, '..', '.env.local')
const accountsPath = join(here, '..', '本机测试账号.md')
let env = loadEnv()
const newPassword = () => randomBytes(9).toString('base64url')

function setEnv(key, value) {
  let text = readFileSync(envPath, 'utf8')
  const line = `${key}=${value}`
  text = new RegExp(`^${key}=.*$`, 'm').test(text) ? text.replace(new RegExp(`^${key}=.*$`, 'm'), line) : text.replace(/\n*$/, '\n') + line + '\n'
  writeFileSync(envPath, text, { mode: 0o600 })
  env = loadEnv()
}
function sql(q) {
  return execFileSync('/opt/homebrew/opt/mysql@8.4/bin/mysql', ['-u' + env.BARPOS_DB_USER, '-N', '-B', env.BARPOS_DB_NAME, '-e', q], {
    env: { ...process.env, MYSQL_PWD: env.BARPOS_DB_PASSWORD },
    encoding: 'utf8'
  }).trim()
}
function must(r, what) {
  if (r.code !== 0) throw new Error(`${what}失败：${r.code} ${r.msg}`)
  return r.data
}

// 0. 本机开发时打开"模拟客人已经扫码付了"（启动脚本从 .env.local 读 BAR_FAKE_PAY；自动测试要用到）。
//    只写在本机的 .env.local 里，打包进程序的配置里没有这一项；服务器上不要设
if (!env.BAR_FAKE_PAY) {
  setEnv('BAR_FAKE_PAY', 'true')
  console.log('.env.local 里加上了 BAR_FAKE_PAY=true（本机能模拟扫码到账），重启后端后生效')
}

// 1. 平台的名字：底座里叫"芋道源码"，改成"平台"（平台这一条不许通过接口改，直接改库）
if (env.BARPOS_ADMIN_TENANT !== '平台') {
  sql("update system_tenant set name = '平台' where id = 1")
  setEnv('BARPOS_ADMIN_TENANT', '平台')
  console.log('平台的名字改成了"平台"')
}
// 1b. 平台管理员的昵称：底座里叫"芋道源码"，改成"平台管理员"（2026-11-30 加：平台进店时店铺后台左下角、底座页面右上角都显示这个名字）
if (sql("select count(*) from system_users where id = 1 and nickname = '芋道源码'") !== '0') {
  sql("update system_users set nickname = '平台管理员' where id = 1")
  console.log('平台管理员的昵称改成了"平台管理员"')
}
// 1c. 底座的自助注册开关（全平台共用的系统参数 system.user.register-enabled）：底座出厂是开着的，关掉（2026-12-01 收尾时加）。
//     接口上已经关了（BarBaseApiGuard 拦网址、BarAccountRules 拦建账号），这里让库里的开关也一致，正式环境照这个做
if (sql("select count(*) from infra_config where config_key = 'system.user.register-enabled' and value <> 'false' and deleted = 0") !== '0') {
  sql("update infra_config set value = 'false' where config_key = 'system.user.register-enabled' and deleted = 0")
  console.log('底座的自助注册开关关掉了')
}
const rootId = must(await call('GET', '/system/tenant/get-id-by-name', { query: { name: '平台' } }), '找平台')
let token = await login(rootId, env.BARPOS_ADMIN_USER, env.BARPOS_ADMIN_PASSWORD)
const auth = { token, tenantId: rootId }

// 2. 平台管理员的密码：底座的默认密码是公开的，换成随机的
let passwordChanged = false
if (env.BARPOS_ADMIN_PASSWORD_CHANGED !== '1') {
  const pw = newPassword()
  must(await call('PUT', '/system/user/profile/update-password', { ...auth, body: { oldPassword: env.BARPOS_ADMIN_PASSWORD, newPassword: pw } }), '改平台管理员密码')
  setEnv('BARPOS_ADMIN_PASSWORD', pw)
  setEnv('BARPOS_ADMIN_PASSWORD_CHANGED', '1')
  token = await login(rootId, env.BARPOS_ADMIN_USER, env.BARPOS_ADMIN_PASSWORD)
  auth.token = token
  passwordChanged = true
  console.log('平台管理员的密码已换成随机的，存在 .env.local 里')
}

// 3. 清掉底座自带的示例店铺和示例套餐
const page = must(await call('GET', '/system/tenant/page', { ...auth, query: { pageNo: 1, pageSize: 100 } }), '取店铺名单')
const demo = (n) => n === '小租户' || n === '测试租户' || n.startsWith('EAM-HTTP-') || n.startsWith('Peter ') || n.startsWith('防串店测试')
for (const t of page.list) {
  if (t.id !== rootId && demo(t.name)) {
    if (t.packageId === 0) {
      // 没挂套餐的店铺被底座当成"系统店铺"，接口不让删，直接在库里标记删除
      sql(`update system_tenant set deleted = 1 where id = ${Number(t.id)}`)
    } else {
      must(await call('DELETE', '/system/tenant/delete', { ...auth, query: { id: t.id } }), `删示例店铺 ${t.name}`)
    }
    console.log('删掉示例店铺：' + t.name)
  }
}
const packages = must(await call('GET', '/system/tenant-package/page', { ...auth, query: { pageNo: 1, pageSize: 100 } }), '取套餐')
for (const p of packages.list) {
  if (p.name.startsWith('测试套餐') || p.name.startsWith('Peter ')) {
    must(await call('DELETE', '/system/tenant-package/delete', { ...auth, query: { id: p.id } }), `删示例套餐 ${p.name}`)
    console.log('删掉示例套餐：' + p.name)
  }
}
// 3b. 建店用的那一套权限（底座叫"租户套餐"）："店铺"，没有就建（2026-12-01 简报小事 8）。
//     底座演示数据带的"普通套餐"里有店铺、套餐、菜单、文件存储配置这些只该平台有的权限，还有底座的用户、角色、部门管理，
//     建店时底座会把套餐里的权限全给店主。我们的店铺后台、商家端只调酒吧自己的接口（/bar/**，按店主角色和岗位查权限），
//     不靠底座的菜单权限，所以"店铺"里一个菜单都不放。以后真要给店里开底座的某个接口，再往这一套里加，加之前想清楚它是不是只碰这家店自己的数据。
//     换掉一家店的套餐要走底座的"修改租户"（平台后台的租户列表 → 编辑 → 套餐，或者 PUT /system/tenant/update），
//     底座会顺带把店主角色的菜单改成新套餐里的；别直接改库。正式环境照这一步建"店铺"、建店时选它
const SHOP_PACKAGE = '店铺'
const found = must(await call('GET', '/system/tenant-package/page', { ...auth, query: { pageNo: 1, pageSize: 100, name: SHOP_PACKAGE } }), '查"店铺"套餐')
  .list.find((p) => p.name === SHOP_PACKAGE)
let packageId
if (found) {
  if (found.status !== 0) throw new Error('"店铺"套餐是停用的：先在平台后台把它启用，再跑这个脚本')
  packageId = found.id
} else {
  packageId = must(await call('POST', '/system/tenant-package/create', {
    ...auth,
    body: { name: SHOP_PACKAGE, status: 0, remark: '1Kb 店铺用。店铺后台、商家端只调酒吧自己的接口，按店主角色和岗位查权限，用不着底座的菜单权限，所以一个都不放', menuIds: [] }
  }), '建"店铺"套餐')
  console.log('建好了"店铺"套餐（建店都用它）')
}

// 4. 两家演示用的店（用"店铺"套餐）
const shops = [
  { name: '二楼酒馆', contactName: '陈老板', username: 'erlou' },
  { name: '夜航船', contactName: '刘老板', username: 'yehang' }
]
const created = []
for (const s of shops) {
  const exists = must(await call('GET', '/system/tenant/get-id-by-name', { query: { name: s.name } }), '查店铺')
  if (exists) continue
  const password = newPassword()
  must(await call('POST', '/system/tenant/create', {
    ...auth,
    body: { name: s.name, contactName: s.contactName, status: 0, packageId, expireTime: Date.now() + 365 * 24 * 3600 * 1000, accountCount: 20, username: s.username, password }
  }), `建店 ${s.name}`)
  created.push({ ...s, password })
  console.log('建好演示店铺：' + s.name)
}

// 5. 把本机的测试账号写进一个文件（不进版本库），方便自己登录验收。
//    只在这一次真建了店、换了平台管理员密码时才重写（2026-12-01 改：原来只要换过密码就每次重写，
//    重跑这个脚本——比如只为了补建"店铺"套餐——会把 seed-demo.mjs 追加的店员账号那几行冲掉）
if (created.length || passwordChanged) {
  let old = ''
  try { old = readFileSync(accountsPath, 'utf8') } catch {}
  const keep = (name) => { const m = old.match(new RegExp(`\\| ${name} \\| (\\S+) \\| (\\S+) \\|`)); return m ? { username: m[1], password: m[2] } : null }
  const rows = shops.map((s) => created.find((c) => c.name === s.name) || { ...s, ...(keep(s.name) || { password: '（之前建的，密码见上一次的记录）' }) })
  const text = `# 本机测试账号

只在这台电脑上的开发环境里有效，都是随机生成的。这个文件不进版本库，不要发给别人。
上线用的账号到时候另建。

登录地址：http://localhost:5180

| 店铺名（登录页第一栏） | 账号 | 密码 | 身份 |
| --- | --- | --- | --- |
| 平台 | ${env.BARPOS_ADMIN_USER} | ${env.BARPOS_ADMIN_PASSWORD} | 平台管理员，能看到所有店 |
${rows.map((r) => `| ${r.name} | ${r.username} | ${r.password} | 这家店的管理员 |`).join('\n')}
`
  writeFileSync(accountsPath, text, { mode: 0o600 })
  console.log('测试账号写进了 代码/本机测试账号.md')
}
console.log('完成')
