// 测试共用的小工具：读本机配置、调后端接口、登录、直接查改本机库。
import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { dirname, join } from 'node:path'
import { execFileSync } from 'node:child_process'
import { randomUUID } from 'node:crypto'

export const here = dirname(fileURLToPath(import.meta.url))

// 读 代码/.env.local（数据库账号、平台管理员账号都在里面，不进版本库）。
// 2026-12-06 加：往体验环境（服务器上给何吉试用的那一套）建店、灌演示数据时，用环境变量 BARPOS_ENV_FILE 换成 代码/.env.tiyan，
// 由 deploy/tiyan/tunnel.sh 统一带上（见 deploy/tiyan/说明.md）。自动测试只对着本机跑，跑测试时不要带这个变量
export function loadEnv() {
  const env = {}
  const text = readFileSync(process.env.BARPOS_ENV_FILE || join(here, '..', '.env.local'), 'utf8')
  for (const line of text.split('\n')) {
    const m = line.match(/^([A-Z0-9_]+)=(.*)$/)
    if (m) env[m[1]] = m[2]
  }
  return env
}

export const BASE = process.env.BARPOS_API || 'http://localhost:48080/admin-api'

// 调一次后端接口。token 是登录凭证，tenantId 是店铺编号，headers 是要多带的请求头（比如平台进店的 visit-tenant-id，见 visit()）。
export async function call(method, path, { token, tenantId, body, query, headers: extra } = {}) {
  const url = new URL(BASE + path)
  for (const [k, v] of Object.entries(query || {})) url.searchParams.set(k, String(v))
  const headers = { 'Content-Type': 'application/json' }
  if (token) headers.Authorization = 'Bearer ' + token
  if (tenantId != null) headers['tenant-id'] = String(tenantId)
  Object.assign(headers, extra || {})
  const res = await fetch(url, { method, headers, body: body ? JSON.stringify(body) : undefined })
  return res.json().catch(() => ({ code: -1, msg: '返回的不是 JSON，HTTP ' + res.status }))
}

export async function login(tenantId, username, password) {
  const r = await call('POST', '/system/auth/login', { tenantId, body: { username, password } })
  if (r.code !== 0) throw new Error(`登录失败（${username}）：${r.code} ${r.msg}`)
  return r.data.accessToken
}

async function loginWithId(tenantId, username, password) {
  const r = await call('POST', '/system/auth/login', { tenantId, body: { username, password } })
  if (r.code !== 0) throw new Error(`登录失败（${username}）：${r.code} ${r.msg}`)
  return { token: r.data.accessToken, userId: r.data.userId }
}

// 建店用哪一套权限（底座叫"租户套餐"）。2026-12-01 简报小事 8：给店主另建了一套只放店里用得着的，名字叫"店铺"，建店一律用它。
// "店铺"里一个底座菜单都没有：店铺后台、商家端只调酒吧自己的接口（/bar/**），那些接口按店主角色（tenant_admin）和岗位查权限，
// 不看底座的菜单权限；所以店主调底座的用户、角色、部门这些管理接口一律报"没有该操作权限"（fix-brief-package 守着）。
// 本机库里的"店铺"是 scripts/setup-local.mjs 建的（没有就建）。找不到就直接报错，不退回别的套餐：别的套餐带着底座的权限，测出来的不是真实的样子。
// list 是 /system/tenant-package/simple-list 回的 [{ id, name }]（只有启用着的）
export const SHOP_PACKAGE = '店铺'
// 底座演示数据带的"普通套餐"：带着底座的用户、角色、部门管理（还有店铺、套餐、菜单这些只该平台有的，接口上已经由 BarPlatformApiGuard 拦了）。
// 店不再用它。只有几条专门测"底座接口上的守门"的测试拿它建店：店铺的套餐要是带着底座的建账号、改账号、启用、分角色这些权限
// （比如以后有人在底座页面上建店时选错了套餐），我们挂在这些底座接口上的规矩照样管得住。
// 用法：createShops(keys, label, { packageName: BASE_DEMO_PACKAGE })
export const BASE_DEMO_PACKAGE = '普通套餐'
export function packageIdByName(list, name) {
  const pick = (list || []).find((p) => p.name === name)
  if (!pick) {
    throw new Error(`本机库里没有启用着的"${name}"套餐` + (name === SHOP_PACKAGE ? '：先跑一遍 node scripts/setup-local.mjs（没有就建）' : ''))
  }
  return pick.id
}
export function shopPackageId(list) {
  return packageIdByName(list, SHOP_PACKAGE)
}

// 建几家测试用的店，每家带一个店主账号。用完调 cleanup() 删掉。
// 默认用"店铺"套餐（跟真店一样）；opts.packageName 换成别的套餐（只有测底座接口守门的那几条用 BASE_DEMO_PACKAGE）
import { randomBytes } from 'node:crypto'
export async function createShops(keys = ['A', 'B'], label = '测试店', opts = {}) {
  const env = loadEnv()
  const stamp = Date.now().toString(36) + randomBytes(2).toString('hex')
  const t = await call('GET', '/system/tenant/get-id-by-name', { query: { name: env.BARPOS_ADMIN_TENANT } })
  if (t.code !== 0 || !t.data) throw new Error('找不到平台：' + t.msg)
  const root = { tenantId: t.data, token: await login(t.data, env.BARPOS_ADMIN_USER, env.BARPOS_ADMIN_PASSWORD) }
  const pk = await call('GET', '/system/tenant-package/simple-list', root)
  if (pk.code !== 0) throw new Error('取不到套餐：' + pk.msg)
  const packageId = packageIdByName(pk.data, opts.packageName || SHOP_PACKAGE)
  const shops = {}
  for (const key of keys) {
    const username = `t${key.toLowerCase()}${stamp}`
    const password = randomBytes(9).toString('base64url')
    const name = `${label}${key}-${stamp}`
    const r = await call('POST', '/system/tenant/create', {
      ...root,
      body: { name, contactName: '自动测试', status: 0, packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 10, username, password }
    })
    if (r.code !== 0) throw new Error(`建店失败：${r.code} ${r.msg}`)
    const lg = await loginWithId(r.data, username, password)
    shops[key] = { tenantId: r.data, name, username, password, packageId, token: lg.token, userId: lg.userId }
  }
  const cleanup = async () => {
    for (const s of Object.values(shops)) await call('DELETE', '/system/tenant/delete', { ...root, query: { id: s.tenantId } })
  }
  return { root, shops, stamp, cleanup }
}

// 调我们自己的登录接口（只填账号和密码，自动认出是哪家店），返回登录凭证
export async function barLogin(username, password) {
  const r = await call('POST', '/bar/auth/login', { body: { username, password } })
  if (r.code !== 0) throw new Error(`登录失败（${username}）：${r.code} ${r.msg}`)
  return { tenantId: r.data.tenantId, token: r.data.accessToken, userId: r.data.userId }
}

// 给一家店建一个岗位。perms 里没写的权限都是关着的、不能优惠；每班赠送不传 giftCap 就是不限，传了数（单位：分）就是限这么多。
// 建岗位的接口是整条覆盖、所有字段必填，测试里建岗位都走这里，不会漏字段
export async function addPosition(shop, name, perms = {}) {
  const body = {
    name,
    canVoid: false, canGift: false, discountFloor: 100, canRefund: false, canShift: false,
    canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    giftLimited: perms.giftCap != null, giftCap: null,
    ...perms
  }
  const r = await call('POST', '/bar/staff/position-create', { ...shop, body })
  if (r.code !== 0) throw new Error(`建岗位失败（${name}）：${r.code} ${r.msg}`)
  return r.data
}

// 给一家店加一个员工并分好岗位，返回他的登录凭证。perms 是这个岗位的权限；传 positionId 就用现成的岗位。
// 1.3.1 P1-1：后端强制改密守卫常驻生效，默认按真实流程先完成首次改密（传入 { keepMustChange: true } 时保留待改密态供首登改密用例测试）
export async function addStaff(shop, nickname, perms = {}, positionId, opts = {}) {
  const tag = randomBytes(3).toString('hex')
  const pid = positionId || (await addPosition(shop, '岗位' + tag, perms))
  // 账号名全平台不能重复（整改 B 起），本机库里已经攒了几千个 staff 开头的测试账号：后面跟 10 位十六进制，
  // 免得偶尔撞上以前留下的、整个文件准备阶段就红。岗位名最多 10 个字，还是用上面那 6 位
  const username = 'staff' + randomBytes(5).toString('hex')
  const initPassword = randomBytes(9).toString('base64url')
  const r = await call('POST', '/bar/staff/create', { ...shop, body: { nickname, username, password: initPassword, mobile: '', positionId: pid } })
  if (r.code !== 0) throw new Error(`加员工失败（${nickname}）：${r.code} ${r.msg}`)
  const session = await barLogin(username, initPassword)
  if (opts.keepMustChange) {
    return { ...session, id: r.data, nickname, username, password: initPassword, positionId: pid }
  }
  const password = randomBytes(9).toString('base64url')
  const changed = await pwd(session, initPassword, password)
  if (changed.code !== 0) throw new Error(`测试员工首登改密失败（${nickname}）：${changed.code} ${changed.msg}`)
  return { tenantId: session.tenantId, token: changed.data.accessToken, userId: session.userId, id: r.data, nickname, username, password, positionId: pid }
}

// 1.3.1：供直接调 /bar/staff/create 或 /bar/staff/create-v2 的测试完成首次改密并换取正式会话
export async function activateSession(session, oldPassword, newPassword = randomBytes(9).toString('base64url')) {
  const r = await pwd(session, oldPassword, newPassword)
  if (r.code !== 0) throw new Error(`首次登录改密失败：${r.code} ${r.msg}`)
  return { ...session, token: r.data.accessToken, refreshToken: r.data.refreshToken, password: newPassword }
}

// 1.3.0 Slice 2 (#14b)：非店主员工默认关闭挂账签单；旧用例中需由店员签单时显式为其开通并设额度
export async function enableCreditSign(shop, staff, creditSignCap = 1000000) {
  const r = await call('POST', '/bar/staff/update-v2', {
    ...shop,
    body: {
      userId: staff.id,
      nickname: staff.nickname || '员工',
      positionId: staff.positionId,
      creditSignProvided: true,
      creditSignEnabled: true,
      creditSignCap,
    }
  })
  if (r.code !== 0) throw new Error(`开通挂账签单失败：${r.code} ${r.msg}`)
}

// 把店里一个员工的岗位清成空，变成"没分岗位"的人（这时什么都不能做，见 BarPermService）。
// 员工页建的人都有岗位；以前店主用底座的接口直接建的账号才没有。"店铺"套餐里没有底座的建账号权限以后（小事 8），
// 店里造不出这种账号了，测"没分岗位"就先用 addStaff 建一个人，再在库里把他的岗位改成空。userId 是 addStaff 回的 id。只改测试自己建的店
export function clearPosition(shop, userId) {
  const rows = sql(`update bar_staff set position_id = NULL where tenant_id = ${Number(shop.tenantId)} and user_id = ${Number(userId)} and deleted = 0; select row_count();`)
  if (rows[0] !== '1') throw new Error(`bar_staff 里没有这个人：店 ${shop.tenantId}，账号 ${userId}`)
}

// 平台给一家店开（或关）几个增值模块。root 是 createShops 返回的平台管理员
export async function setModules(root, shop, modules, enabled = true) {
  for (const module of modules) {
    const r = await call('POST', '/bar/module/set', { ...root, body: { tenantId: shop.tenantId, module, enabled } })
    if (r.code !== 0) throw new Error(`开关模块失败（${module}）：${r.code} ${r.msg}`)
  }
}

// 平台带 visit-tenant-id 进一家店（只能看）。用法：call('GET', '/bar/shop/me', visit(ctx.root, A))
export function visit(root, shop) {
  return { token: root.token, tenantId: root.tenantId, headers: { 'visit-tenant-id': String(shop.tenantId) } }
}

// 自己改密码（/bar/auth/password）。原样回接口的结果（code、msg、data），错误码要测试自己看。
// who 是店主（createShops 回的）或员工（barLogin、addStaff 回的）
export function pwd(who, oldPassword, newPassword) {
  return call('POST', '/bar/auth/password', { ...who, body: { oldPassword, newPassword } })
}

// 这个人这一班还能送多少（/bar/order/gift-quota），回 { cap, used, left, bizDate, overdue }。取不到直接报错
export async function quota(who) {
  const r = await call('GET', '/bar/order/gift-quota', { ...who })
  if (r.code !== 0) throw new Error(`取赠送额度失败：${r.code} ${r.msg}`)
  return r.data
}

// ========== 团购（整改 C） ==========

// 建一个团购项目（/bar/groupon/create），返回编号；建不成直接报错。shop 是店主或开了后台管理的人。
// body 照接口：{ platform（1 美团 2 抖音）, type（1 套餐 2 代金券）, name, price（团购价或售价，分）, face?（代金券的券面，分）,
//   contents?（套餐：[{ qty, productIds: [..], specs?: [{ group, option }] }]）, enabled?, sort? }
export async function addGroupon(shop, body) {
  const r = await call('POST', '/bar/groupon/create', { ...shop, body })
  if (r.code !== 0) throw new Error(`建团购项目失败（${body && body.name}）：${r.code} ${r.msg}`)
  return r.data
}

// ========== 单上的优惠（整改 D） ==========

// 抹零或者取消抹零（/bar/pay/wipe）。谁都能点、不看折扣权限。原样回接口的结果（code、msg、data），错误码要测试自己看。
// who 是店主（createShops 回的）或员工（barLogin、addStaff 回的）
export function wipe(who, orderId, wipeZero) {
  return call('POST', '/bar/pay/wipe', { ...who, body: { orderId, wipeZero } })
}

// 收团购券（/bar/pay/groupon），自动带一个操作编号（body 里给了 requestId 就用给的，测防重复时用）。
// 原样回接口的结果（code、msg、data：第一张那一笔收款的编号），错误码要测试自己看。
// body：{ orderId, type（1 套餐 2 代金券 3 手填）, itemId?（套餐：单上那一行）, grouponId?（代金券）, platform?（手填）,
//   count?（张数，默认 1）, amount?（手填：一共多少，分）, codes?（券码数组）, clearTable? }
export function payGroupon(who, body) {
  return call('POST', '/bar/pay/groupon', { ...who, body: { requestId: rid(), ...body } })
}

// 删掉底座缓存的"这个账号有哪些角色"（Redis 里的 user_role_ids:{账号编号}）。只给平台进店那条守门的测试用
export function clearRoleCache(userId) {
  execFileSync('/opt/homebrew/bin/redis-cli', ['DEL', `user_role_ids:${Number(userId)}`], { encoding: 'utf8' })
}

// ========== 直接查改本机库（营业日、跨月这些不能真等时间过去的测试用） ==========

// 用本机库的账号跑一句（或几句）SQL，返回每一行（一行是一个字符串，几栏之间用 tab 隔开）。
// 规矩：只在测试自己建的店里改数（条件里一定带 tenant_id）
export function sql(q) {
  const env = loadEnv()
  const out = execFileSync('/opt/homebrew/opt/mysql@8.4/bin/mysql', ['-u' + env.BARPOS_DB_USER, '--default-character-set=utf8mb4', '-N', '-B', env.BARPOS_DB_NAME, '-e', q], {
    env: { ...process.env, MYSQL_PWD: env.BARPOS_DB_PASSWORD },
    encoding: 'utf8'
  })
  return out.trim().split('\n').filter(Boolean)
}

// 生成一个操作编号（防重复用，36 位）。同一次操作重试用同一个
export function rid() {
  return randomUUID()
}

const pad = (n) => String(n).padStart(2, '0')
const ymd = (d) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`

// 跟后端同一个规则算"现在往前推 6 小时的日期"（没有班的时候"今天"算哪天），形如 2026-11-29。
// 按本机的钟点算：早上 6 点前算前一天（跟后端 BarBizDayService.naturalDate 一样，用的是同一台电脑的时区）
export function bizToday(now = new Date()) {
  const d = new Date(now.getTime())
  if (d.getHours() < 6) d.setDate(d.getDate() - 1)
  return ymd(d)
}

// 某个日期往前或往后挪几天，形如 2026-11-29
export function addDays(date, days) {
  const [y, m, d] = checkDate(date).split('-').map(Number)
  return ymd(new Date(y, m - 1, d + days))
}

function checkDate(date) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(String(date))) throw new Error('日期要写成 2026-11-29 这样：' + date)
  return String(date)
}

// 改一行，先确认这一家店真有这一行（编号写错、店铺不对会直接报错，免得测试悄悄测了个寂寞）
function updateOne(table, shop, id, set) {
  const where = `id = ${Number(id)} and tenant_id = ${Number(shop.tenantId)}`
  const rows = sql(`select count(*) from ${table} where ${where}; update ${table} set ${set} where ${where};`)
  if (rows[0] !== '1') throw new Error(`${table} 里没有这一行：店 ${shop.tenantId}，编号 ${id}`)
}

// 把某一班的营业日改成某一天（营业日的测试用，不用等到第二天）
export function setShiftBizDate(shop, shiftId, date) {
  updateOne('bar_shift', shop, shiftId, `biz_date = '${checkDate(date)}'`)
}

// 把某一条结清记录的营业日改成某一天（跨月反结账的测试用）
export function setSettleBizDate(shop, settleId, date) {
  updateOne('bar_order_settle', shop, settleId, `biz_date = '${checkDate(date)}'`)
}

// 把某一轮下单的下单时间、营业日改成指定的（整改 D：欢乐时光、按天翻出品的测试用，不用等到那个钟点）。
// orderedAt 写成 '2026-11-29 19:30' 或 '2026-11-29 19:30:00'；bizDate 写成 '2026-11-29'，不传就按下单时间往前推 6 小时的日期
// （跟后端没有班时的算法一样）。只改测试自己建的店
export function setBatchTime(shop, batchId, orderedAt, bizDate) {
  const m = String(orderedAt).match(/^(\d{4}-\d{2}-\d{2}) (\d{2}):(\d{2})(?::(\d{2}))?$/)
  if (!m) throw new Error('下单时间要写成 2026-11-29 19:30 这样：' + orderedAt)
  const at = `${m[1]} ${m[2]}:${m[3]}:${m[4] || '00'}`
  const day = bizDate == null ? (Number(m[2]) < 6 ? addDays(m[1], -1) : m[1]) : checkDate(bizDate)
  updateOne('bar_order_batch', shop, batchId, `ordered_at = '${at}', biz_date = '${day}'`)
}

// 把某一轮改回"没出品"：2026-12-09 取消"待出品"以后，下单就记成已出品；12-09 以前下的、没点过"出品"的轮次还在库里，
// 后端照旧认它们（待出品接口还回、退掉不算出品后退、清台从待办里拿掉）。测这些老数据用。只改测试自己建的店
export function setBatchUnmade(shop, batchId) {
  updateOne('bar_order_batch', shop, batchId, "made = b'0', made_by = NULL, made_at = NULL")
}

// 把一样酒的点单人改成空（整改 D：客人自己扫码点的，算"客人自助"；第 2 批才有扫码点单，测试先这样造）。只改测试自己建的店
export function setOrderedByNull(shop, itemId) {
  updateOne('bar_order_item', shop, itemId, 'ordered_by = NULL')
  sql(`update bar_order_batch b join bar_order_item i on i.batch_id = b.id and i.tenant_id = b.tenant_id set b.self_order = b'1' where b.tenant_id = ${Number(shop.tenantId)} and i.id = ${Number(itemId)}`)
}

// 取进行中那一班的编号（交班、改备用金要带）。没有进行中的班是 null。who 是店主或员工的登录凭证
export async function currentShiftId(who) {
  const r = await call('GET', '/bar/shift/current', { token: who.token, tenantId: who.tenantId })
  if (r.code !== 0) throw new Error(`取当前的班失败：${r.code} ${r.msg}`)
  return r.data ? r.data.id : null
}

// ========== 存酒照片、记账的第一个月（整改 E） ==========

// 一张 8×8 的小 JPG（640 字节，琥珀色，去掉了 Exif），传照片的测试用。后端按内容认出来是 image/jpeg
export const TINY_JPG = Buffer.from(
  '/9j/4AAQSkZJRgABAQAASABIAAD/wAARCAAIAAgDASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QA' +
  'tRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6' +
  'Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJ' +
  'ytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQD' +
  'BAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElK' +
  'U1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX' +
  '2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9sAQwACAgICAgIEAgIEBgQEBAYIBgYGBggKCAgICAgKDAoKCgoKCgwMDAwMDAwMDg4ODg4O' +
  'EBAQEBASEhISEhISEhIS/9sAQwEDAwMFBAUIBAQIEw0LDRMTExMTExMTExMTExMTExMTExMTExMTExMTExMTExMTExMTExMTExMT' +
  'ExMTExMTExMT/90ABAAB/9oADAMBAAIRAxEAPwD6Iooor+ZD9oP/2Q==',
  'base64'
)

// 一张"大 JPG"：上面那张小 JPG 后面接 n 个字节的 0（接在 JPG 结尾后面，不影响按内容认类型）。
// 总长 = TINY_JPG.length + n，所以 bigJpg(4 * 1024 * 1024) 就比 4 MB 多，测"超过 4 MB 被拒"用
export function bigJpg(n) {
  return Buffer.concat([TINY_JPG, Buffer.alloc(n)])
}

// 传一张照片（/bar/wine/photo-upload，multipart 表单的 file 一栏），用 Node 自带的 FormData、Blob。
// who 是店主、员工（createShops、addStaff、barLogin 回的），或者 visit() 回的平台进店；不传 who 就是不登录。
// bytes 是 Buffer（或字符串，比如测 SVG、HTML 被拒时直接传文字），name、type 是文件名和"前端说的类型"（后端不信，按内容认）。
// 原样回接口的结果（code、msg、data：{ id, url }），错误码要测试自己看
export async function uploadPhoto(who, bytes, name = 'photo.jpg', type = 'image/jpeg') {
  const form = new FormData()
  form.append('file', new Blob([bytes], { type }), name)
  const headers = {}
  if (who && who.token) headers.Authorization = 'Bearer ' + who.token
  if (who && who.tenantId != null) headers['tenant-id'] = String(who.tenantId)
  Object.assign(headers, (who && who.headers) || {})
  const res = await fetch(BASE + '/bar/wine/photo-upload', { method: 'POST', headers, body: form })
  return res.json().catch(() => ({ code: -1, msg: '返回的不是 JSON，HTTP ' + res.status }))
}

// 不带登录、不带店铺编号打开一张照片（像小程序的图片组件那样）。url 是接口回的相对地址 /bar/photo/view?id=..&k=..
// 回 { status, type, cache, bytes }：HTTP 状态（对不上是 404）、Content-Type、Cache-Control、照片内容（Buffer）
export async function viewPhoto(url) {
  const res = await fetch(BASE + url)
  return {
    status: res.status,
    type: res.headers.get('content-type'),
    cache: res.headers.get('cache-control'),
    bytes: Buffer.from(await res.arrayBuffer())
  }
}

// 把这家测试店"第一笔收款"的营业日改成某一天（记账"第一个月从第一笔收款那天摊"的测试用，不用真等到那天）。
// "第一笔"跟后端 BarLedgerService 同一个查法：已到账的收款里营业日最早的那一笔（同一天的取编号小的）。
// 只改那一笔收款的营业日（不动到账时间、班次、结清记录）；改成比别的收款还晚的日子，"第一笔"就换成别的那一笔了。
// 这家店还没有到账的收款会直接报错。回改的那一笔收款的编号。只改测试自己建的店
export function setFirstPayDate(shop, date) {
  const day = checkDate(date)
  const rows = sql(`select id from bar_payment where tenant_id = ${Number(shop.tenantId)} and status = 1 and biz_date is not null and deleted = 0 order by biz_date, id limit 1`)
  if (!rows.length) throw new Error(`这家店还没有到账的收款：店 ${shop.tenantId}`)
  updateOne('bar_payment', shop, rows[0], `biz_date = '${day}'`)
  return Number(rows[0])
}
