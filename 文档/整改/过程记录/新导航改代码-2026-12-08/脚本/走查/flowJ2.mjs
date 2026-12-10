// 新导航（手机，2026-12-08 新加的一段）：底下的格数定死，不跟着店里开通的功能和岗位的权限变；变的只是"更多"里有哪几行。
// 一、平台把这家临时店的增值功能全关掉：店主还是四格、店员还是三格；"更多"里只剩 交班、沽清，存酒（开过、现在关着）写"已停用"
// 二、功能开回来。只开了"看账和提成"的岗位：三格（没有看板），"更多"里有"经营"那一组、只有记账
// 三、只开了"看营业数"的岗位：四格（有看板），看板上没有今日支出那一行，"更多"里"经营"是 业绩、出品，没有记账
// 最后把功能都开回来。只动这家临时店。
import { randomBytes } from 'node:crypto'
import { start, check, say, sleep, OUT, shop, call, at, navOn, viaMore } from './walk-lib.mjs'
import { loadEnv, login, setModules, addStaff, pwd } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
const { mp, api, A, u, pw, end } = await start('新导航：功能没开通、岗位不一样时，底下的格数不变')
const flat = (a) => a.map((t) => t.replace(/\s+/g, '')).join('|')
const ALL = ['wine', 'perf', 'output', 'ledger', 'promo', 'digest']
const env = loadEnv()
const t = await call('GET', '/system/tenant/get-id-by-name', { query: { name: env.BARPOS_ADMIN_TENANT } })
const root = { tenantId: t.data, token: await login(t.data, env.BARPOS_ADMIN_USER, env.BARPOS_ADMIN_PASSWORD) }
const me = { tenantId: shop.tenantId }
// "更多"上现在是什么样
const more = async () => {
  await mp.tapText('.nav-item', '更多'); await sleep(2000)
  const mo = await mp.inside('MorePanel')
  return { mo, glab: flat(await mo.texts('.mr-glab')), names: flat(await mo.texts('.mr-name')), vals: await mo.texts('.mr-val-text'), stat: await mo.has('.mr-stat') }
}
// 新建一个岗位上只开了某一样的员工：第一次登录要先设新密码，这里用接口设好，回新的密码（不打印）
const newStaff = async (name, perms) => {
  const s = await addStaff(A, name, perms)
  const fresh = 'Zz' + randomBytes(7).toString('base64url') + '9'
  const r = await pwd(s, s.password, fresh)
  if (r.code !== 0) throw new Error('给新员工设密码失败：' + r.code + ' ' + r.msg)
  return { username: s.username, password: fresh }
}
let off = false
try {
  // ---- 一、增值功能全关 ----
  await setModules(root, me, ALL, false); off = true
  say('平台把这家临时店的六个增值功能都关了')
  check('店主登录后进首页', (await mp.loginWith(u, pw)) === 'pages/home/index')
  await sleep(2200)
  let nav = flat(await mp.texts('.nav-item'))
  const wb = await mp.inside('WorkBoss')
  check('功能全关：店主底下还是四格（看板、桌台、订单、更多），进来落在看板', nav === '看板|桌台|订单|更多' && (await navOn(mp)) === '看板', nav + '；亮着 ' + (await navOn(mp)))
  check('功能全关：看板上没有今日支出那一行、没有小结，钱那张卡片和待办还在', (await wb.has('.kb-ledger')) === 0 && (await wb.has('components\\/DigestCard')) === 0 && (await wb.has('.kb-money')) === 1 && (await wb.has('.wk-list')) === 1, '今日支出那一行 ' + (await wb.has('.kb-ledger')) + '；小结 ' + (await wb.has('components\\/DigestCard')))
  await mp.shot(OUT + 'J2-01-功能全关-看板.png')
  let m = await more()
  say('功能全关，店主的"更多"：', m.glab, '｜', m.names, '｜', m.vals.map((v) => v || '（空）').join(' | '))
  check('功能全关：店主的"更多"只剩 当班（交班、沽清）和 客人（存酒，写"已停用"）；没有记一笔、没有"经营"那一组', m.glab === '当班|客人' && m.names === '交班|沽清|存酒' && m.vals[2] === '已停用' && m.stat === 0, m.glab + '；' + m.names + '；存酒那一行写「' + m.vals[2] + '」')
  await mp.shot(OUT + 'J2-02-功能全关-更多.png')
  await m.mo.tap('.mr-row-wine'); await sleep(900)
  check('存酒关着（以前开过）：那一行还点得进存酒页（只读，查、取照常）', (await at(mp, 'pages/wine/index')), (await mp.page()).path)
  await sleep(1200)
  await mp.shot(OUT + 'J2-03-功能全关-存酒页.png')
  await mp.tap('.sub-back'); await sleep(1300)
  // 店员
  check('店员登录后进首页', (await mp.loginWith(shop.staffUser, shop.staffPass2 || shop.staffPass)) === 'pages/home/index')
  await sleep(2200)
  nav = flat(await mp.texts('.nav-item'))
  check('功能全关：店员底下还是三格（桌台、订单、更多），进来落在桌台', nav === '桌台|订单|更多' && (await navOn(mp)) === '桌台', nav + '；亮着 ' + (await navOn(mp)))
  m = await more()
  check('功能全关：店员的"更多"是 交班、沽清、存酒；名片下面没有"本班业绩"那一行（业绩和提成没开通）', m.glab === '当班|客人' && m.names === '交班|沽清|存酒' && m.stat === 0, m.glab + '；' + m.names + '；本班业绩那一行 ' + m.stat + ' 个')
  await mp.shot(OUT + 'J2-04-功能全关-店员-更多.png')

  // ---- 二、开回来；只开了"看账和提成"的岗位 ----
  await setModules(root, me, ALL, true); off = false
  say('平台把六个增值功能都开回来了')
  const books = await newStaff('小账', { canSeeBooks: true })
  check('只开了"看账和提成"的人登录后进首页', (await mp.loginWith(books.username, books.password)) === 'pages/home/index')
  await sleep(2200)
  nav = flat(await mp.texts('.nav-item'))
  check('只开了"看账和提成"：底下三格（没有看板），进来落在桌台', nav === '桌台|订单|更多' && (await navOn(mp)) === '桌台', nav + '；亮着 ' + (await navOn(mp)))
  m = await more()
  say('只开了"看账和提成"的"更多"：', m.glab, '｜', m.names, '｜', m.vals.map((v) => v || '（空）').join(' | '))
  check('只开了"看账和提成"："更多"里有"经营"那一组，只有记账（写着本月结余）；名片下面有"本班业绩"那一行', m.glab === '当班|客人|经营' && m.names === '交班|沽清|记一笔|存酒|记账' && (m.vals[4] || '').includes('本月结余') && m.stat === 1, m.glab + '；' + m.names + '；记账那一行写「' + m.vals[4] + '」；本班业绩那一行 ' + m.stat + ' 个')
  await mp.shot(OUT + 'J2-05-只看账-更多.png')
  await m.mo.tap('.mr-row-ledger'); await sleep(900)
  check('只开了"看账和提成"：点"记账"进记账页', (await at(mp, 'pages/ledger/index')), (await mp.page()).path)
  await sleep(1200)
  await mp.tap('.sub-back'); await sleep(1300)

  // ---- 三、只开了"看营业数"的岗位 ----
  const sales = await newStaff('小营', { canSeeSales: true })
  check('只开了"看营业数"的人登录后进首页', (await mp.loginWith(sales.username, sales.password)) === 'pages/home/index')
  await sleep(2200)
  nav = flat(await mp.texts('.nav-item'))
  const wb2 = await mp.inside('WorkBoss')
  check('只开了"看营业数"：底下四格（有看板），进来落在看板；看板上没有今日支出那一行（看不了账）', nav === '看板|桌台|订单|更多' && (await navOn(mp)) === '看板' && (await wb2.has('.kb-money')) === 1 && (await wb2.has('.kb-ledger')) === 0, nav + '；亮着 ' + (await navOn(mp)) + '；今日支出那一行 ' + (await wb2.has('.kb-ledger')))
  await mp.shot(OUT + 'J2-06-只看营业数-看板.png')
  m = await more()
  say('只开了"看营业数"的"更多"：', m.glab, '｜', m.names, '｜', m.vals.map((v) => v || '（空）').join(' | '))
  check('只开了"看营业数"："更多"里"经营"是 业绩、出品，没有记账；名片下面没有"本班业绩"那一行', m.glab === '当班|客人|经营' && m.names === '交班|沽清|记一笔|存酒|业绩|出品' && m.stat === 0, m.glab + '；' + m.names + '；本班业绩那一行 ' + m.stat + ' 个')
  await mp.shot(OUT + 'J2-07-只看营业数-更多.png')
} catch (e) { check('走完这一段', false, e.message) }
if (off) { try { await setModules(root, me, ALL, true); say('（中途出了岔子：功能已经都开回来）') } catch (e) { say('（功能没开回来：' + e.message + '）') } }
end()
