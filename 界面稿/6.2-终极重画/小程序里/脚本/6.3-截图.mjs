// 6.3 第一批（老板看板、桌台页）在模拟器里的实拍：登录临时镜像店，把母本验收清单上点名的那几屏截下来。
// 用法（在 代码/ 里）：先 node <镜像店-建店.mjs> <账号文件>，再 node 本文件 <账号文件> <截图放哪个文件夹>，最后 真数据-删店.mjs 删店。
// 只对临时镜像店用：它会把陆先生那瓶酒的到期日改成两天前（只改这家临时店自己的行），唤醒名单里才有"已过期"的。
import { readFileSync } from 'node:fs'
import { openV62, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpv62.mjs'
import { sql, bizToday, addDays } from '/Users/man/酒吧收银系统/代码/tests/lib.mjs'
const acc = JSON.parse(readFileSync(process.argv[2], 'utf8')); const OUT = process.argv[3]
if (!/^夜航船酒馆A-/.test(acc.name || '') || !OUT) throw new Error('用法：node 6.3-截图.mjs <镜像店的账号文件> <截图放哪个文件夹>')
sql(`update bar_wine set expire_at = '${addDays(bizToday(), -2)}' where tenant_id = ${Number(acc.tenantId)} and customer_name = '陆先生'`)

// ---- 老板（店主）----
let t = await openV62({ username: acc.username, password: acc.password })
const S = async (name) => t.shot(`${OUT}/${name}.png`)
// 上一次要是停在结账页、开着面板（同一个账号再进来，页面还是原来那样）：先退出来
await t.tap('.as-btn-c', '✕').catch(() => {}); await t.tap('.as-btn-c', '‹').catch(() => {}); await sleep(500); await t.tap('.as-btn-c', '✕').catch(() => {}); await sleep(500)
await t.nav('看板'); await sleep(3000); await S('01-看板-今日')
await t.tap('.k63-range-pill', '昨日'); await sleep(2200); await S('02-看板-昨日')
await t.tap('.k63-range-pill', '本周'); await sleep(2200); await S('03-看板-本周')
await t.tap('.k63-range-pill', '今日'); await sleep(1800)
await t.tap('.k63-hero-btn'); await sleep(600); await S('04-营业额与实收对账'); await t.close()
await t.tap('.k63-split-right'); await sleep(900); await S('05-营销业绩'); await t.close()
await t.tap('.k63-split-left'); await sleep(900); await S('06-存酒唤醒-3天内')
await t.tap('.k63-wake-tab', '已过期'); await sleep(500); await S('07-存酒唤醒-已过期')
const rows = await t.all('.k63-wake-row')
if (rows[0]) { await t.mp.send('Element.tap', { elementId: rows[0].e.elementId, pageId: t.page().pageId }); await sleep(900); await S('08-存酒唤醒-单客详情') }
await t.close(); await t.close()
await t.nav('桌台'); await sleep(1500); await S('09-桌台-五态')
await t.tap('.k63-cash-bar'); await sleep(700); await S('10-吧台待收现金'); await t.close()
await t.tap('.k63-tbl-card', 'A1'); await sleep(800); await S('11-老板-点开消费桌')
// 0.6.1 会员扣卡：A1 去结账 → 会员卡 → 按尾号查到林先生的卡
await t.tap('.as-btn', '去结账'); await sleep(1500); await S('15-结账页-有会员卡按钮')
await t.tap('.as-btn', '会员卡'); await sleep(700); await t.type(0, '8842'); await t.tap('.as-btn', '查卡'); await sleep(1200); await S('16-会员扣卡-查到卡')
t.check('会员扣卡面板：按尾号查到了林先生的卡，按钮写着确认扣卡', (await t.all('.as-btn')).some((x) => x.t.includes('确认扣卡')))
await t.close()
await t.tap('.as-btn-c', '‹'); await sleep(700); await t.close()   // 结账页 → 回桌台详情 → 关掉
// 0.6.1 会员充值：更多 → 会员储值 → 填一个新手机号
await t.nav('更多'); await sleep(900); await S('17-更多页-老板经营账本')
await t.tap('.card-metal', '会员储值'); await sleep(700); await t.type(0, '13912340001'); await t.tap('.as-btn', '查卡'); await sleep(1200)
await t.tap('.as-btn', '500'); await sleep(300); await S('18-会员储值-建卡充值')
t.check('会员储值面板：新手机号提示充值即建卡，选了 500 按钮写着确认充值 ¥500', (await t.all('.as-btn')).some((x) => x.t.includes('确认充值') && x.t.includes('500')))
await t.close()
const errs1 = t.errors(); t.mp.close()

// ---- 外场小陈（岗位上关了"经手现金和挂账"）----
t = await openV62({ username: acc.waiUser, password: acc.waiPass })
await sleep(1500); await t.shot(`${OUT}/12-店员-桌台页.png`)
t.check('外场看到的红条写"待吧台收"（不是"去入箱"）', ((await t.all('.k63-cash-bar'))[0] || { t: '' }).t.includes('待吧台收'))
// 外场点开没有团购的消费桌（A1）：只有"加单"和"让客人扫码买单"，没有"去结账"
await t.tap('.k63-tbl-card', 'A1'); await sleep(1000)
{ const b = (await t.all('.as-btn')).map((x) => x.t); t.check('外场点开 A1（没有团购）：没有"去结账"，有"让客人扫码买单"', !b.some((x) => x.includes('去结账')) && b.some((x) => x.includes('让客人扫码买单')), b.join(' | ')) }
await t.close()
// 外场点开已经付清的桌（T1）：底下只有"加单"和"已付清"两个，不多出别的
await t.tap('.k63-tbl-card', 'T1'); await sleep(1000)
{ const b = (await t.all('.as-btn')).map((x) => x.t); t.check('外场点开 T1（已付清）：有"已付清"，没有"去结账"也没有"让客人扫码买单"', b.some((x) => x.includes('已付清')) && !b.some((x) => x.includes('去结账') || x.includes('让客人扫码买单')), b.join(' | ')) }
await t.close()
await t.tap('.k63-tbl-card', 'A3'); await sleep(800); await t.shot(`${OUT}/13-店员-点开消费桌（没有收银）.png`)
const hasCheckout = (await t.all('.as-btn')).some((x) => x.t.includes('去结账'))
t.check('店员点开消费桌：没有"去结账"，有"让客人扫码买单"', !hasCheckout && (await t.all('.as-btn')).some((x) => x.t.includes('让客人扫码买单')))
await t.tap('.as-btn', '让客人扫码买单'); await sleep(800); await t.shot(`${OUT}/14-店员-白底收款码和呼吧台.png`)
t.check('亮码面板上有"客人付现金 · 呼吧台"', (await t.all('.as-btn')).some((x) => x.t.includes('呼吧台')) || (await t.all('.as-btn-c')).some((x) => x.t.includes('呼吧台')))
// 搭台各结各的：给 A3 主单亮的码，模拟到账以后只结主单，搭台那一张（两杯金汤力 ¥156）还在桌上
await t.tap('.as-btn', '模拟客人已扫码付款'); await sleep(3500)
const a3 = ((await t.all('.k63-tbl-card')).map((x) => x.t).find((x) => x.startsWith('A3')) || '')
// 主单上的团购套餐（¥128）要另外核销，扫码只收单点的两杯 ¥196；所以桌上还差 128 + 搭台那张的 156 = ¥284
t.check('A3 主单扫码只收了主单单点的钱：没核销的套餐 ¥128 和搭台那一张 ¥156 都还在桌上（¥284）', !a3.includes('空台') && a3.includes('¥284'), a3)
console.log('老板那一段的报错：', errs1.join('\n') || '没有')
t.done()
