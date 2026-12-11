// 0.6.6 的实拍和核对：6.3 新登录页、更多页"门店管理"入口、员工 / 酒单 / 桌台 / 提成充卡四个二级页。
// 用法（在 代码/ 里，本机后端和开发者工具开着）：node <本文件> <镜像店的账号文件> <截图放哪个文件夹> <机型名> [only-login]
//   机型在开发者工具模拟器的下拉里切；带 only-login 只拍登录页（别的机型只补登录页时用）。
import { readFileSync } from 'node:fs'
import { openV62, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpv62.mjs'
const acc = JSON.parse(readFileSync(process.argv[2], 'utf8')); const OUT = process.argv[3]; const DEV = process.argv[4]; const ONLY = process.argv[5] === 'only-login'
if (!/^夜航船酒馆A-/.test(acc.name || '') || !OUT || !DEV) throw new Error('用法：node 0.6.6-实拍.mjs <镜像店的账号文件> <截图放哪个文件夹> <机型名> [only-login]')
// 先不登录：清掉登录态，停在登录页拍
let t = await openV62({ username: acc.username, password: acc.password, login: false, home: '/pages/login/index' })
await t.mp.wx('clearStorageSync'); await t.goPage('/pages/login/index'); await sleep(2500)
const S = async (name) => t.shot(`${OUT}/${DEV}-${name}.png`)
// 登录页是页面本身（不是组件），直接在页面上找
const pg = async (sel) => (await t.mp.send('Page.getElements', { selector: sel, pageId: (await t.mp.page()).pageId })).elements
const has = async (qa) => (await pg(`[data-qa="${qa}"]`)).length > 0
const txt = async (qa) => (await t.mp.texts(`[data-qa="${qa}"]`))[0] || ''
const tapP = async (qa) => { await t.mp.tap(`[data-qa="${qa}"]`); await sleep(600) }
const info = await t.mp.evalApp(function () { return wx.getSystemInfoSync() })
console.log(DEV, '屏幕', info.windowWidth + '×' + info.windowHeight)
await S('01-登录页-空')
t.check(`${DEV} 登录页：有账号、密码、进入门店，没有"微信 · 扫码入职"`, (await has('login-user')) && (await has('login-pass')) && (await has('login-submit')) && !(await pg('.k63-lg-wx-btn')).length && !(await t.mp.texts('.k63-lg-wrap')).join('').includes('微信'))
t.check(`${DEV} 登录页：两层星环画布都在`, (await has('login-canvas')) && (await has('login-canvas-back')))
await t.mp.input('.k63-lg-input', acc.username, 0); await t.mp.input('.k63-lg-input', acc.password, 1); await sleep(500)
await S('02-登录页-填好')
await tapP('login-eye')
t.check(`${DEV} 点"显示"变成"隐藏"`, (await txt('login-eye')) === '隐藏')
await tapP('login-eye')
// 假密码：留在登录页、提示账号或密码不正确
await t.mp.input('.k63-lg-input', 'bu-dui-de-mima', 1); await tapP('login-submit'); await sleep(2500)
t.check(`${DEV} 密码不对：提示"账号或密码不正确"，还在登录页`, (await txt('login-tip')) === '账号或密码不正确' && (await t.mp.page()).path === 'pages/login/index')
await t.mp.input('.k63-lg-input', acc.password, 1); await tapP('login-submit'); await sleep(4500)
t.check(`${DEV} 真登录进得去`, (await t.mp.page()).path === 'pages/live62/index', (await t.mp.page()).path)
if (ONLY) { process.exit(t.done() ? 0 : 1) }
t.mp.close()

// ---- 门店管理 ----
t = await openV62({ username: acc.username, password: acc.password, login: false })
const S2 = async (name) => t.shot(`${OUT}/${DEV}-${name}.png`)
const h2 = async (qa) => (await t.qa(qa)).length > 0
const typeLast = async (v, back = 0) => { const l = await t.all('input'); const hit = l[l.length - 1 - back]; if (!hit) throw new Error('没有输入框'); await t.mp.send('Element.callFunction', { elementId: hit.e.elementId, pageId: t.page().pageId, functionName: 'input.input', args: [String(v)] }); await sleep(350) }
await t.nav('更多'); await sleep(1800)
t.check('更多页：店主看得到"门店管理"四格', (await h2('more-shop-staff')) && (await h2('more-shop-menu')) && (await h2('more-shop-tables')) && (await h2('more-shop-rules')))
await S2('03-更多页-门店管理入口')

// 员工
await t.tapQa('more-shop-staff'); await sleep(2000); await S2('04-员工与岗位')
const staff = await t.api('/bar/staff/list')
const owner = staff.find((x) => x.owner), other = staff.find((x) => !x.owner && x.status === 0)
t.check('员工页：店主那一行没有停用、重置按钮；没有"入职码"', !(await h2('shop-staff-toggle-' + owner.userId)) && !(await h2('shop-staff-reset-' + owner.userId)) && !(await t.all('.as-btn')).some((x) => x.t.includes('出码')))
await t.tapQa('shop-staff-add'); await sleep(900)
const ACC = 'xin' + String(Date.now()).slice(-7)
const pos = (await t.api('/bar/staff/position-list')).filter((p) => p.assignable !== false)
await (async () => { const l = await t.qa('shop-staff-name'); await t.mp.send('Element.callFunction', { elementId: l[0].e.elementId, pageId: t.page().pageId, functionName: 'input.input', args: ['新来的'] }) })().catch(async () => {})
await (async () => { const l = await t.qa('shop-staff-account'); await t.mp.send('Element.callFunction', { elementId: l[0].e.elementId, pageId: t.page().pageId, functionName: 'input.input', args: [ACC] }) })().catch(async () => {})
await sleep(400); await t.tapQa('shop-staff-role-' + pos[pos.length - 1].id); await sleep(300)
await S2('05-招员工-填好')
await t.tapQa('shop-staff-create'); await sleep(3500)
const made = (await t.api('/bar/staff/list')).find((x) => x.username === ACC)
const pwdShown = ((await t.qa('shop-staff-pwd'))[0] || {}).t || ''
t.check('招员工：账号建出来了，弹层里显示了 8 位临时密码', !!made && pwdShown.length === 8, made ? '密码位数 ' + pwdShown.length : '没建出来')
await S2('06-招员工-临时密码')
await t.tapQa('shop-staff-close'); await sleep(600)
// 停用：点两下
if (made) {
  await t.tapQa('shop-staff-toggle-' + made.userId); await sleep(500)
  t.check('点"停用"先出确认，这时候还没停', (await t.api('/bar/staff/list')).find((x) => x.userId === made.userId).status === 0)
  await S2('07-停用-再点一下确认')
  await t.tapQa('shop-staff-toggle-' + made.userId); await sleep(2200)
  t.check('确认以后停用了', (await t.api('/bar/staff/list')).find((x) => x.userId === made.userId).status === 1)
}
await t.tapQa('shop-back'); await sleep(900)

// 酒单
await t.tapQa('more-shop-menu'); await sleep(2200); await S2('08-酒单与沽清')
const prods = (await t.api('/bar/product/page', { pageNo: 1, pageSize: 100 })).list
const p0 = prods.find((x) => x.status === 0)
await t.tapQa('shop-menu-soldout-' + p0.id); await sleep(2200)
t.check(`一键沽清：${p0.name} 变成沽清`, (await t.api('/bar/product/get', { id: p0.id })).status === 1)
await S2('09-沽清以后')
await t.tapQa('shop-menu-soldout-' + p0.id); await sleep(2200)
t.check('恢复上架：回到在售', (await t.api('/bar/product/get', { id: p0.id })).status === 0)
await t.tapQa('shop-menu-edit-' + p0.id); await sleep(900); await S2('10-编辑酒品')
await t.tapQa('shop-drink-close'); await sleep(500)
await t.tapQa('shop-back'); await sleep(900)

// 桌台
await t.tapQa('more-shop-tables'); await sleep(2200); await S2('11-桌台与低消')
const tb = (await t.api('/bar/table/list')).find((x) => x.no === 'A3')
await t.tapQa('shop-table-A3'); await sleep(900)
await t.tapQa('shop-table-min-800'); await sleep(300); await S2('12-改低消')
await t.tapQa('shop-table-min-save'); await sleep(2200)
t.check('A3 低消存成 ¥800（80000 分），别的栏没被改掉', (() => 0)() === 0 && (await (async () => { const n = (await t.api('/bar/table/list')).find((x) => x.id === tb.id); return n.minSpend === 80000 && n.seats === tb.seats && n.areaId === tb.areaId && n.status === tb.status })()))
await t.tapQa('shop-back'); await sleep(900)

// 提成和充卡档
await t.tapQa('more-shop-rules'); await sleep(2500); await S2('13-提成与充卡档')
t.check('提成页：有酒水提成、充卡提成和充卡档位', (await h2('shop-rules-drink')) && (await h2('shop-rules-topup')) && (await h2('shop-rules-presets')))
await t.tapQa('shop-preset-1000'); await sleep(900)
await (async () => { const l = await t.qa('shop-preset-gift'); await t.mp.send('Element.callFunction', { elementId: l[0].e.elementId, pageId: t.page().pageId, functionName: 'input.input', args: ['100'] }) })()
await sleep(400); await S2('14-改充卡档位')
await t.tapQa('shop-preset-save'); await sleep(2500)
const ps = await t.api('/bar/member/presets')
t.check('充卡档位存住了：1000 那一档送 100', ps.some((x) => x.principal === 100000 && x.gift === 10000), JSON.stringify(ps))
await t.tapQa('shop-back'); await sleep(900)
// 充值面板马上用新档位：点 1000 那一档，赠送自动填 100
await t.tapQa('more-member'); await sleep(1200)
await typeLast('137' + String(Date.now()).slice(-8)); await t.tapQa('member-search'); await sleep(1500)
await t.tapQa('member-amt-1000'); await sleep(500)
const btn = ((await t.qa('member-topup'))[0] || {}).t || ''
t.check('充值面板：点 1000 那一档，赠送自动带上 100', btn.includes('1,000') && btn.includes('送') && btn.includes('100'), btn)
await S2('15-充值面板-新档位')
await t.tapQa('member-close'); await sleep(500)
process.exit(t.done() ? 0 : 1)
