// 0.6.5 会员储值收尾的实拍和核对：更多页充值选关联桌号、充值流水、撤回（点两下）；结账页查不到卡当场建卡并充值（桌号自动带上）。
// 用法（在 代码/ 里，本机后端和开发者工具开着）：node <本文件> <镜像店的账号文件> <截图放哪个文件夹>
import { readFileSync } from 'node:fs'
import { openV62, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpv62.mjs'
const acc = JSON.parse(readFileSync(process.argv[2], 'utf8')); const OUT = process.argv[3]
if (!/^夜航船酒馆A-/.test(acc.name || '') || !OUT) throw new Error('用法：node 0.6.5-会员实拍.mjs <镜像店的账号文件> <截图放哪个文件夹>')
const t = await openV62({ username: acc.username, password: acc.password })
const S = async (name) => t.shot(`${OUT}/${name}.png`)
const has = async (qa) => (await t.qa(qa)).length > 0
// 填会员面板的手机号：刚打开面板、还没查卡的时候，面板里只有手机号这一个输入框，它是页面上最后一个
const typeQa = async (_qa, v) => {
  const l = await t.all('input'); const hit = l[l.length - 1]
  if (!hit) throw new Error('页面上没有输入框')
  await t.mp.send('Element.callFunction', { elementId: hit.e.elementId, pageId: t.page().pageId, functionName: 'input.input', args: [String(v)] }); await sleep(350)
}
// 现在选中（银色）的小按钮上的字
const silver = async () => (await t.all('.btn-silver')).map((x) => x.t)
const cardOf = async (phone) => (await t.api('/bar/member/list', { q: phone }))[0]
if (await has('member-close')) { await t.tapQa('member-close'); await sleep(400) }
await t.tap('.as-btn-c', '✕').catch(() => {}); await sleep(400)
const P1 = '139' + String(Date.now()).slice(-8), P2 = '138' + String(Date.now()).slice(-8)

// ---- 一、更多页：充值选关联桌号 → 流水 → 撤回 ----
await t.nav('更多'); await sleep(1500)
await t.tapQa('more-member'); await sleep(900)
await typeQa('member-phone', P1); await t.tapQa('member-search'); await sleep(1200)
t.check('更多页充值：有"关联桌号"一行，默认选的是"吧台（无桌）"', (await has('member-table-row')) && (await silver()).includes('吧台（无桌）'))
t.check('关联桌号里列了在座的 A1 桌', await has('member-table-A1'))
await t.tapQa('member-table-A1'); await sleep(300)
await t.tapQa('member-amt-500'); await sleep(300)
await S('01-更多页充值-选关联桌号')
await t.tapQa('member-topup'); await sleep(2200)
let c = await cardOf(P1)
t.check('充了 ¥500：卡里余额 50000 分', c && c.balance === 50000, JSON.stringify(c && c.balance))
let tx = await t.api('/bar/member/txns', { cardId: c.id })
t.check('这笔充值记在 A1 桌名下', tx.length === 1 && tx[0].tableNo === 'A1', JSON.stringify(tx.map((x) => x.tableNo)))
await t.tapQa('member-tx-toggle'); await sleep(1200)
t.check('点开充值流水：有这一笔，带"撤回"', (await has('member-tx-' + tx[0].id)) && (await has('member-undo')))
await S('02-充值流水')
await t.tapQa('member-undo'); await sleep(500)
t.check('点"撤回"先出"确认撤回 / 不撤"，这时候还没撤', (await has('member-undo-yes')) && (await has('member-undo-no')) && (await cardOf(P1)).balance === 50000)
await S('03-撤回-再点一下确认')
await t.tapQa('member-undo-no'); await sleep(400)
t.check('点"不撤"回到原样', (await has('member-undo')) && !(await has('member-undo-yes')))
await t.tapQa('member-undo'); await sleep(400); await t.tapQa('member-undo-yes'); await sleep(2500)
c = await cardOf(P1); tx = await t.api('/bar/member/txns', { cardId: c.id })
t.check('确认撤回以后：卡里余额回到 0', c.balance === 0, String(c.balance))
t.check('流水里原来那笔标了已撤回、多了一条撤回，界面上不再有"撤回"按钮', tx.length === 2 && tx.some((x) => x.type === 1 && x.undone) && tx.some((x) => x.type === 4) && !(await has('member-undo')), JSON.stringify(tx.map((x) => [x.type, x.undone])))
await S('04-撤回以后的流水')
await t.tapQa('member-close'); await sleep(600)

// ---- 二、结账页：查不到卡 → 建卡并充值 → 桌号自动带上 → 回到扣卡 ----
await t.nav('桌台'); await sleep(1500)
await t.tapQa('table-card-A1'); await sleep(1500)
await t.tapQa('table-detail-checkout'); await sleep(2200)
await t.tapQa('checkout-member'); await sleep(900)
await typeQa('member-phone', P2); await t.tapQa('member-search'); await sleep(1200)
t.check('结账页查不到卡：出"建卡并充值 ›"', await has('member-create'))
await S('05-结账页-查不到卡')
await t.tapQa('member-create'); await sleep(600)
t.check('切到充值：关联桌号默认选中当前这一桌 A1', (await silver()).includes('A1') && !(await silver()).includes('吧台（无桌）'), JSON.stringify(await silver()))
await t.tapQa('member-amt-1000'); await sleep(300)
await S('06-结账页-建卡并充值-桌号带着')
await t.tapQa('member-topup'); await sleep(2500)
c = await cardOf(P2); tx = c ? await t.api('/bar/member/txns', { cardId: c.id }) : []
t.check('建了卡、充了 ¥1,000，记在 A1 桌名下', c && c.balance === 100000 && tx[0] && tx[0].tableNo === 'A1', JSON.stringify([c && c.balance, tx.map((x) => x.tableNo)]))
t.check('充完自动回到扣卡', await has('member-pay'))
await S('07-充完回到扣卡')
await t.tapQa('member-close'); await sleep(500)
const good = t.done()
process.exit(good ? 0 : 1)
