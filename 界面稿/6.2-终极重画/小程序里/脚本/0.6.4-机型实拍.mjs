// 0.6.4 全机型适配的实拍：在微信开发者工具里把模拟器切到某一档机型以后跑一遍，拍这一档的看板、桌台、销售业绩排行（收起、展开）。
// 用法（在 代码/ 里）：node <本文件> <镜像店的账号文件> <截图放哪个文件夹> <这一档的名字，比如 SE-375x667>
// 机型要人（或者电脑操作）在开发者工具的模拟器上方那个下拉里切，自动化接口切不了。
import { readFileSync } from 'node:fs'
import { openV62, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpv62.mjs'
const acc = JSON.parse(readFileSync(process.argv[2], 'utf8')); const OUT = process.argv[3]; const DEV = process.argv[4]
if (!/^夜航船酒馆A-/.test(acc.name || '') || !OUT || !DEV) throw new Error('用法：node 0.6.4-机型实拍.mjs <镜像店的账号文件> <截图放哪个文件夹> <机型名>')
const t = await openV62({ username: acc.username, password: acc.password })
const S = async (name) => t.shot(`${OUT}/${DEV}-${name}.png`)
// 上一次要是停在别的面板、别的页：先退出来
await t.tap('.as-btn-c', '✕').catch(() => {}); await sleep(400)
// 屏幕和胶囊的位置在小程序里现取（自动化接口直接调 getMenuButtonBoundingClientRect 会一直不回）
const { info, cap } = await t.mp.evalApp(function () { return { info: wx.getSystemInfoSync(), cap: wx.getMenuButtonBoundingClientRect() } })
console.log(DEV, '模拟器报的屏幕：', info.windowWidth + '×' + info.windowHeight, '像素比', info.pixelRatio, '状态栏', info.statusBarHeight, '｜胶囊 左', cap.left, '上', cap.top, '高', cap.height)
await t.nav('看板'); await sleep(3200); await S('01-看板')
// 顶行跟胶囊对齐：时间段那一排的上下中线跟胶囊的中线差不到 1.5，右边不碰胶囊
// 量一个元素的位置：左上角用自动化的 getOffset，宽高读它自己的 offsetWidth / offsetHeight（getSize 这个接口模拟器没实现）
const rect = async (sel) => { const l = await t.all(sel); if (!l[0]) return null; const q = { elementId: l[0].e.elementId, pageId: t.page().pageId }; const r = await t.mp.send('Element.getOffset', q); const z = (await t.mp.send('Element.getDOMProperties', { ...q, names: ['offsetWidth', 'offsetHeight'] })).properties; return { left: r.left, top: r.top, width: Number(z[0]), height: Number(z[1]) } }
const pills = await rect('.k63-range-pills')
if (pills) {
  const mid = pills.top + pills.height / 2, capMid = cap.top + cap.height / 2
  t.check(`${DEV} 看板时间段那一排跟微信胶囊上下对齐（中线差 ${Math.abs(mid - capMid).toFixed(1)}）`, Math.abs(mid - capMid) <= 1.5, JSON.stringify(pills))
  t.check(`${DEV} 时间段那一排右边不碰胶囊（离胶囊左边 ${(cap.left - (pills.left + pills.width)).toFixed(0)}）`, pills.left + pills.width <= cap.left - 4)
}
await t.tap('.k63-split-right'); await sleep(1500); await S('03-业绩排行-收起')
const rows = (await t.all('.k63-tm-row')).length + (await t.all('.k63-tm-champ')).length
t.check(`${DEV} 排行里列了 7 个人`, rows === 7, '列了 ' + rows)
await t.tap('.k63-tm-champ'); await sleep(900)
// 切到 A2 那一桌：七样东西加一笔本桌充卡
await t.tap('.k63-tm-seat-chip', 'A2'); await sleep(700); await S('04-业绩排行-展开一桌明细')
const det = (await t.all('.k63-tm-det-item')).length
t.check(`${DEV} 展开第一名、切到 A2：明细 7 行（6 样酒水小食加 1 笔充卡，其中 1 杯是送的）`, det === 7, '明细 ' + det + ' 行')
await t.close()
await t.nav('桌台'); await sleep(1600); await S('02-桌台')
const area = await rect('.k63-area-top')
if (area) { const mid = area.top + area.height / 2, capMid = cap.top + cap.height / 2; t.check(`${DEV} 桌台区域那一排跟微信胶囊上下对齐（中线差 ${Math.abs(mid - capMid).toFixed(1)}）`, Math.abs(mid - capMid) <= 1.5, JSON.stringify(area)) }
await t.nav('看板'); await sleep(500)
t.done()
