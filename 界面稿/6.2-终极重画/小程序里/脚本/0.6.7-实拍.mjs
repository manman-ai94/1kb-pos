// 0.6.7 的实拍和核对：常用签单人、开台例送（配好以后真开一桌看 ¥0 那一行）、单品固定提成编辑、可存酒、档位短标、桌贴码海报。
// 用法（在 代码/ 里，本机后端和开发者工具开着）：node <本文件> <镜像店的账号文件> <截图放哪个文件夹>
import { readFileSync } from 'node:fs'
import { openV62, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpv62.mjs'
const acc = JSON.parse(readFileSync(process.argv[2], 'utf8')); const OUT = process.argv[3]
if (!/^夜航船酒馆A-/.test(acc.name || '') || !OUT) throw new Error('用法：node 0.6.7-实拍.mjs <镜像店的账号文件> <截图放哪个文件夹>')
const t = await openV62({ username: acc.username, password: acc.password })
const S = async (name) => t.shot(`${OUT}/${name}.png`)
const has = async (qa) => (await t.qa(qa)).length > 0
const typeQa = async (qa, v) => { const l = await t.qa(qa); if (!l[0]) throw new Error('找不到输入框 ' + qa); await t.mp.send('Element.callFunction', { elementId: l[0].e.elementId, pageId: t.page().pageId, functionName: 'input.input', args: [String(v)] }); await sleep(350) }
await t.tap('.as-btn-c', '✕').catch(() => {}); await sleep(400)
await t.nav('更多'); await sleep(2000)
t.check('更多页门店管理下面有"常用签单人""开台例送"两行', (await has('more-shop-signers')) && (await has('more-shop-opengift')))
await S('01-更多页-新入口')

// ---- 常用签单人 ----
await t.tapQa('more-shop-signers'); await sleep(1200)
await typeQa('shop-signer-input', '王总'); await t.tapQa('shop-signer-add'); await sleep(1800)
await typeQa('shop-signer-input', '李姐'); await t.tapQa('shop-signer-add'); await sleep(1800)
let sg = await t.api('/bar/credit-signer/list')
t.check('加了两个常用签单人：王总、李姐', sg.length === 2 && sg[0].name === '王总' && sg[1].name === '李姐', JSON.stringify(sg.map((x) => x.name)))
await S('02-常用签单人')
await t.tapQa('shop-signer-del-' + sg[1].id); await sleep(500)
t.check('点一下只是问确认，还没删', (await t.api('/bar/credit-signer/list')).length === 2)
await t.tapQa('shop-signer-del-' + sg[1].id); await sleep(1800)
t.check('再点一下删掉了李姐', (await t.api('/bar/credit-signer/list')).length === 1)
await t.tapQa('shop-signer-close'); await sleep(600)

// ---- 开台例送 ----
await t.tapQa('more-shop-opengift'); await sleep(2200)
const prods = (await t.api('/bar/product/page', { pageNo: 1, pageSize: 100 })).list
const gift = prods.find((x) => x.name.includes('薯条')) || prods[prods.length - 1]
await t.tapQa('shop-opengift-on'); await sleep(300)
await t.tapQa('shop-opengift-product-' + gift.id); await sleep(300)
await t.tapQa('shop-opengift-plus'); await sleep(300)
await S('03-开台例送-配置')
await t.tapQa('shop-opengift-save'); await sleep(2200)
const og = await t.api('/bar/open-gift/get')
t.check(`例送规则存住了：开着、${gift.name} ×2、全店`, og.enabled === true && og.productId === gift.id && og.quantity === 2 && og.areaIds.length === 0, JSON.stringify(og))
if (await has('shop-opengift-close')) { await t.tapQa('shop-opengift-close'); await sleep(500) }
await S('04-更多页-例送已开')

// ---- 提成页：固定提成编辑、档位短标 ----
await t.tapQa('more-shop-rules'); await sleep(2500)
const rule0 = await t.api('/bar/perf/rule')
const cand = prods.find((x) => x.status !== 2 && !rule0.products.some((p) => p.productId === x.id))
await t.tapQa('shop-special-add'); await sleep(1000)
await t.tapQa('shop-special-pick-' + cand.id); await sleep(300)
await typeQa('shop-special-amount', '15'); await S('05-固定提成-新增')
await t.tapQa('shop-special-save'); await sleep(3500)
let rule = await t.api('/bar/perf/rule')
t.check(`新增固定提成：${cand.name} 每份 ¥15；原来的、两个比例、团购都没丢`, rule.products.some((p) => p.productId === cand.id && p.amount === 1500) && rule0.products.every((o) => rule.products.some((p) => p.productId === o.productId && p.amount === o.amount)) && rule.rateBp === rule0.rateBp && rule.topupRateBp === rule0.topupRateBp && rule.groupons.length === rule0.groupons.length, JSON.stringify(rule.products.map((p) => [p.name, p.amount])))
await S('06-提成页-固定提成清单')
await t.tapQa('shop-special-del-' + cand.id); await sleep(500); await t.tapQa('shop-special-del-' + cand.id); await sleep(3500)
rule = await t.api('/bar/perf/rule')
t.check('删掉刚加的那一条（点两下），别的还在', !rule.products.some((p) => p.productId === cand.id) && rule.products.length === rule0.products.length)
await t.tapQa('shop-preset-1000'); await sleep(900)
await typeQa('shop-preset-tag', '最热卖'); await typeQa('shop-preset-gift', '100'); await S('07-档位-短标')
await t.tapQa('shop-preset-save'); await sleep(2500)
const ps = await t.api('/bar/member/presets')
t.check('1000 那一档：送 100、短标"最热卖"', ps.some((x) => x.principal === 100000 && x.gift === 10000 && x.tag === '最热卖'), JSON.stringify(ps))
await S('08-提成页-档位带短标')
await t.tapQa('shop-back'); await sleep(900)

// ---- 酒单：可存酒 ----
await t.tapQa('more-shop-menu'); await sleep(2200)
const whisky = prods.find((x) => x.name.includes('麦卡伦')) || prods[0]
await t.tapQa('shop-menu-edit-' + whisky.id); await sleep(900)
await t.tapQa('shop-drink-store-yes'); await sleep(300); await S('09-酒品-可存酒')
await t.tapQa('shop-menu-save'); await sleep(2500)
const w2 = await t.api('/bar/product/get', { id: whisky.id })
t.check(`${whisky.name} 标成可存酒；售价、状态没被改掉`, w2.canStore === true && w2.price === whisky.price && w2.status === whisky.status)
await S('10-酒单-可存酒标')
await t.tapQa('shop-back'); await sleep(900)

// ---- 桌台：桌贴码 ----
await t.tapQa('more-shop-tables'); await sleep(2200)
await t.tapQa('shop-table-V1'); await sleep(900)
t.check('改低消的弹层里有"生成桌贴码"', await has('shop-table-poster'))
await t.tapQa('shop-table-poster'); await sleep(3500)
t.check('海报层打开了：有画布、有"体验码"的说明、有保存按钮', (await has('shop-poster-canvas')) && (await has('shop-poster-save')) && ((await t.qa('shop-poster-note'))[0] || { t: '' }).t.includes('体验码'))
await S('11-桌贴码海报')
await t.tapQa('shop-poster-close'); await sleep(600)
if (await has('shop-table-close')) { await t.tapQa('shop-table-close'); await sleep(400) }
await t.tapQa('shop-back').catch(() => {}); await sleep(900)

// ---- 真开一桌：例送自动落 ¥0 ----
const tables = await t.api('/bar/table/list')
const open = await t.api('/bar/order/open-list').catch(() => [])
const free = tables.find((x) => x.status === 0 && !open.some((o) => o.tableId === x.id))
const oid = await t.post('/bar/order/open', { tableId: free.id, guests: 2 }).catch(async (e) => { console.log('开台接口：', e.message); return null })
if (oid) {
  const od = await t.api('/bar/order/get', { id: typeof oid === 'object' ? oid.id : oid })
  const items = od.items || (od.batches || []).flatMap((b) => b.items || [])
  const g = items.filter((i) => i.openGift)
  t.check(`新开 ${free.no}：自动落了例送 ${gift.name} ×2，金额 0，单上应收 0`, g.length === 1 && g[0].quantity === 2 && g[0].amount === 0 && (od.totalAmount || 0) === 0, JSON.stringify({ g: g.map((i) => [i.name || i.productName, i.quantity, i.amount]), total: od.totalAmount }))
  await t.nav('桌台'); await sleep(2500)
  await t.tapQa('table-card-' + free.no); await sleep(1800); await S('12-开台后-例送那一行')
  t.check('只有例送的桌：没有"已付清"也没有"去结账"，只提示还没点酒', !(await has('table-detail-finish')) && !(await has('table-detail-checkout')) && (await has('table-detail-gift-only')))
  const r = await t.post('/bar/pay/settle', { orderId: typeof oid === 'object' ? oid.id : oid }).then(() => '放行了').catch((e) => e.message)
  t.check('后端也不让把只有例送的单结成 ¥0 的单', String(r).includes('1100005060') || String(r).includes('还没点酒'), String(r).slice(0, 80))
  await t.tap('.as-btn-c', '✕').catch(() => {}); await sleep(400)
}
process.exit(t.done() ? 0 : 1)
