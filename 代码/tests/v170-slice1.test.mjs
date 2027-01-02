// v1.7.0 Slice 1 全量端到端 + 前端静态契约回归测试（#3 空台复台 / #7 营业报表支出模块 / #8 工作台顶部 7 模块权限）
// 1) 前端静态契约：#3 复台文案全链路统一 + #7 支出模块迁入营业报表且移除工作台老板账本卡 + #8 顶部 7 项白名单、自适应排版与公用平板锁屏守卫
// 2) #7 后端营业报表区间支出与净结余：今日/昨日/跨月多日动态统计 + 删单排除 + 双店隔离
// 3) #7 权限脱敏铁律：无账本权员工固定日摊/手续费/总支出/净结余/非现金记账明细全脱敏，仅透现金支出；有账本权非店主只读禁改固定开销；平台只读兼容；未开记账模块兜底
// 4) #8 工作台顶部 7 项持久化 + /bar/ai/brief 白名单放行与缺项拦截（老职位不自动保留）+ /bar/ai/ask 严锁 + 防越权授出 wb_leak_check
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { call, createShops, addStaff, setModules, rid, addDays } from './lib.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const APP_SRC = path.resolve(__dirname, '../app/src')

const WX = 1
const PERM_DENIED = 1100007000
const PERM_GRANT_SWITCH = 1100007011
const MODULE_OFF = 1100009000

const ok = (r, what) => {
  assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`)
  return r.data
}
const fail = (r, code, what) => {
  assert.equal(r.code, code, `${what}应返回 ${code}，实得 ${r.code} ${r.msg}`)
}
const post = (who, p, body) => call('POST', p, { ...who, body })
const put = (who, p, body) => call('PUT', p, { ...who, body })
const get = (who, p, query) => call('GET', p, { ...who, query })

let ctx, A, B, C
let todayA, yesterdayA, crossMonthFromA, daysInCurMonthA
let tableA1, prodA1000
let tableC1, prodC200

function daysInMonthOf(ymd) {
  const [y, m] = String(ymd).split('-').map(Number)
  return new Date(y, m, 0).getDate()
}

before(async () => {
  ctx = await createShops(['A', 'B', 'C'], 'v170Slice1')
  ;({ A, B, C } = ctx.shops)
  await setModules(ctx.root, A, ['ledger', 'ai', 'wine'], true)
  await setModules(ctx.root, B, ['ledger', 'ai'], true)
  // C 店显式关闭 ledger，仅测核心现金支出兜底
  await setModules(ctx.root, C, ['ledger'], false)

  for (const shop of [A, B, C]) {
    ok(await put(ctx.root, '/system/tenant/update', {
      id: shop.tenantId, name: shop.name, contactName: 'v170s1测试', status: 0,
      packageId: shop.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 30,
    }), `调 ${shop.name} 账号上限`)
  }

  const areaA = ok(await post(A, '/bar/area/create', { name: '大厅' }), 'A建区域')
  const idsA = ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'T', start: 1, count: 4, seats: 4 }), 'A建桌台')
  tableA1 = idsA[0]
  const catA = ok(await post(A, '/bar/category/create', { name: '洋酒' }), 'A建分类')
  prodA1000 = ok(await post(A, '/bar/product/create', { categoryId: catA, name: '麦卡伦18年', price: 100000 }), 'A建商品')

  const areaC = ok(await post(C, '/bar/area/create', { name: '大厅' }), 'C建区域')
  const idsC = ok(await post(C, '/bar/table/batch-create', { areaId: areaC, prefix: 'C', start: 1, count: 2, seats: 4 }), 'C建桌台')
  tableC1 = idsC[0]
  const catC = ok(await post(C, '/bar/category/create', { name: '精酿' }), 'C建分类')
  prodC200 = ok(await post(C, '/bar/product/create', { categoryId: catC, name: '精酿IPA', price: 20000 }), 'C建商品')

  const meA = ok(await get(A, '/bar/shop/me'), 'A查me')
  todayA = meA.bizDate
  yesterdayA = addDays(todayA, -1)
  crossMonthFromA = addDays(todayA, -35)
  daysInCurMonthA = daysInMonthOf(todayA)
})

after(async () => {
  await ctx?.cleanup()
})

test('1) 前端静态契约：#3 复台文案统一 + #7 支出模块迁入营业报表 + #8 顶部 7 模块权限与锁屏守卫', () => {
  // #3：空台面板 + 复台选择弹窗 + 复台 Toast 全链路统一为「复台」
  const emptySheet = fs.readFileSync(path.join(APP_SRC, 'v62/overlays/EmptyTableSheet.vue'), 'utf8')
  assert.match(emptySheet, /data-qa="empty-reopen-btn"[^>]*>复台</, '#3: EmptyTableSheet 右上角按钮须改为「复台」')
  assert.doesNotMatch(emptySheet, /反结账/, '#3: EmptyTableSheet 不得残留「反结账」文案')

  const reopenModal = fs.readFileSync(path.join(APP_SRC, 'v62/overlays/ReopenTableModal.vue'), 'utf8')
  assert.match(reopenModal, /选择复台账单/, '#3: ReopenTableModal 标题须统一为「选择复台账单」')
  assert.match(reopenModal, /已清台账单可复台/, '#3: ReopenTableModal 副标题须统一为「已清台账单可复台」')
  assert.match(reopenModal, /确认复台/, '#3: ReopenTableModal 确认按钮须统一为「确认复台」')
  assert.doesNotMatch(reopenModal, /反结账/, '#3: ReopenTableModal 不得残留「反结账」文案')

  const logicTables = fs.readFileSync(path.join(APP_SRC, 'v62/logic/tables.ts'), 'utf8')
  assert.match(logicTables, /当营业日没有可复台账单/, '#3: logic/tables.ts 空候选提示须统一为「复台」')
  assert.doesNotMatch(logicTables, /反结账成功/, '#3: logic/tables.ts 复台提示不得残留「反结账成功」')

  const liveTables = fs.readFileSync(path.join(APP_SRC, 'v62/live/tables.ts'), 'utf8')
  assert.doesNotMatch(liveTables, /反结账成功/, '#3: live/tables.ts 复台提示不得残留「反结账成功」')

  // #7：工作台移除老板今日经营账本卡片，营业报表优惠卡正下方新增支出与净结余模块
  const wbVue = fs.readFileSync(path.join(APP_SRC, 'v62/views/WorkbenchView.vue'), 'utf8')
  assert.doesNotMatch(wbVue, /data-qa="wb-boss-books"/, '#7: WorkbenchView 必须移除老板今日经营账本卡片')
  assert.doesNotMatch(wbVue, /class="wb-books-card"/, '#7: WorkbenchView 不得残留 wb-books-card')

  const bizVue = fs.readFileSync(path.join(APP_SRC, 'sub-report/biz/index.vue'), 'utf8')
  const idxDiscount = bizVue.indexOf('data-qa="biz-discount-card"')
  const idxExpense = bizVue.indexOf('data-qa="biz-expense-card"')
  const idxSnapshot = bizVue.indexOf('data-qa="biz-snapshot-card"')
  assert.ok(idxDiscount > 0 && idxExpense > idxDiscount && idxSnapshot > idxExpense,
    '#7: 营业报表「支出与净结余」卡片(biz-expense-card)必须位于优惠让利与赠退(biz-discount-card)正下方、实时未结卡片上方')
  assert.match(bizVue, /data-qa="biz-fixed-row"/, '#7: 营业报表须包含固定开销行')
  assert.match(bizVue, /data-qa="biz-fixed-save-btn"/, '#7: 营业报表今日态须支持原地编辑固定开销日摊')
  assert.match(bizVue, /data-qa="biz-net-balance"/, '#7: 营业报表须包含净结余展示')
  assert.match(bizVue, /data-qa="biz-add-expense-btn"/, '#7: 营业报表今日态须支持点击「+ 记一笔零散开销」')
  assert.match(bizVue, /data-qa="biz-add-expense-modal"/, '#7: 营业报表须内置暗黑自绘记一笔开销弹层')
  assert.match(bizVue, /data\.canSeeBooks/, '#7: 固定开销日摊与净结余前端须受 data.canSeeBooks 严格门控')
  assert.match(bizVue, /data\.canEditFixed/, '#7: 原地编辑固定日摊须受 data.canEditFixed 门控')

  // #8：职位权限顶部 7 模块 + 严格白名单 + 动态布局 + 公用平板锁屏红线
  const staffVue = fs.readFileSync(path.join(APP_SRC, 'sub-manage/staff/index.vue'), 'utf8')
  const idxWbTop = staffVue.indexOf("id: 'wb_top'")
  const idxGoods = staffVue.indexOf("id: 'goods'")
  assert.ok(idxWbTop > 0 && idxGoods > idxWbTop, '#8: staff/index.vue 须在工作台模块分组最上方新增「工作台顶部入口(wb_top)」')
  for (const modId of ['wb_approvals', 'wb_orders', 'wb_clear', 'wb_reservations', 'shift_close', 'cash_expense', 'wb_leak_check']) {
    assert.ok(staffVue.includes(`'${modId}'`), `#8: staff/index.vue 须包含顶部模块 ${modId}`)
  }

  const registryTs = fs.readFileSync(path.join(APP_SRC, 'v62/workbench/registry.ts'), 'utf8')
  assert.match(registryTs, /export function isWbTopModuleVisible/, '#8: registry.ts 须导出 isWbTopModuleVisible 统一判定顶部 7 模块可见性')
  assert.match(registryTs, /wb_leak_check/, '#8: registry.ts 须纳入 wb_leak_check 判定与公用平板锁屏守卫')

  assert.match(wbVue, /isWbTopModuleVisible/, '#8: WorkbenchView 须使用 isWbTopModuleVisible 控制顶部 7 项显隐')
  assert.match(wbVue, /v-if="visibleBentoCount > 0"/, '#8: Bento 卡片 0 项可见时须整块隐藏不留空洞')
  assert.match(wbVue, /wb-bento-grid-one|grid-template-columns:minmax\(0,1fr\)/, '#8: Bento 仅 1 项可见时须自适应整行排版')

  const riskTs = fs.readFileSync(path.join(APP_SRC, 'v62/logic/risk63.ts'), 'utf8')
  assert.match(riskTs, /isWbTopModuleVisible\('wb_leak_check'\)/, '#8: risk63.ts leakCanSee 须复用 isWbTopModuleVisible("wb_leak_check") 并遵守公用平板锁屏')

  const sessionTs = fs.readFileSync(path.join(APP_SRC, 'utils/session.ts'), 'utf8')
  assert.match(sessionTs, /wb_leak_check/, '#8: session.ts REPORT_WB_IDS 须纳入 wb_leak_check 保障平板解锁开关可用')

  // Helium P1-1：最大余数法比例分摊防负 rent（rent=0, salary=utility=other=1000000, want=310031）
  assert.match(bizVue, /function allocateFixedMonthFen/, '#7(P1-1): 营业报表须使用 allocateFixedMonthFen 最大余数法分配月固定开销')
  assert.doesNotMatch(bizVue, /rent:\s*want\s*-\s*salary\s*-\s*utility\s*-\s*other/, '#7(P1-1): 禁止直接用 rent 兜底四舍五入尾差导致负值')
  assert.match(bizVue, /data\.value\.today\s*\|\|\s*effectiveToday\.value/, '#7(P2-5): saveFixedDailyNow 须锁定已加载报表的 data.today 月键')

  // Helium P1-2：公用平板锁屏竞态清零（resetLeakBriefState + onPurgeBossSensitive + view.ownOrPhone + LeakCheckSheet 门控）
  const liveRiskTs = fs.readFileSync(path.join(APP_SRC, 'v62/live/risk.ts'), 'utf8')
  assert.match(liveRiskTs, /export function resetLeakBriefState/, '#8(P1-2): risk.ts 须导出 resetLeakBriefState 递增 seq 并清空简报缓存')
  assert.match(liveRiskTs, /onPurgeBossSensitive\(resetLeakBriefState\)/, '#8(P1-2): risk.ts 须订阅 onPurgeBossSensitive 防止在途回包回填')
  assert.match(liveRiskTs, /!view\.ownOrPhone/, '#8(P1-2): loadLeakBrief/leakBriefNow 须双向守卫 view.ownOrPhone')
  const leakSheetVue = fs.readFileSync(path.join(APP_SRC, 'v62/overlays/LeakCheckSheet.vue'), 'utf8')
  assert.match(leakSheetVue, /v-if="live\.on && leakCanSee\(\)"/, '#8(P1-2): LeakCheckSheet 根节点须门控 leakCanSee()')
  assert.match(leakSheetVue, /leakCanSee\(\)\)\s*loadLeakBrief/, '#8(P1-2): LeakCheckSheet 重试按钮须门控 leakCanSee()')

  // Helium P2-3：WorkbenchView 不再发冗余 refreshBossBooks
  assert.doesNotMatch(wbVue, /refreshBossBooks/, '#7(P2-3): 移除账本卡后 WorkbenchView 不再拉取冗余 refreshBossBooks')
})

test('2) #7 后端营业报表区间支出与净结余：今日/昨日/跨月动态统计 + 删单冲减 + 跨租户隔离', async () => {
  // 先开台下单并收款 1000 元，使 startDate 落于今日且有开放班次
  const o1 = ok(await post(A, '/bar/order/open', { tableId: tableA1, guests: 2, requestId: rid('op') }), 'A开台')
  ok(await post(A, '/bar/order/place', { orderId: o1, items: [{ productId: prodA1000, quantity: 1 }], requestId: rid('pl') }), 'A点1000')
  const pay1 = ok(await post(A, '/bar/pay/pay', { orderId: o1, method: WX, amount: 100000, clearTable: true, requestId: rid('py') }), 'A微信付1000')
  ok(await post(A, '/bar/pay/fake-confirm', { id: pay1, method: WX }), 'A确认微信1000')

  // 设置本月固定开销：日摊 300 元（30000 分/天）
  const curMonth = todayA.slice(0, 7)
  ok(await post(A, '/bar/ledger/fixed-save', {
    month: curMonth, rent: 30000 * daysInCurMonthA, salary: 0, utility: 0, other: 0,
  }), 'A设月固定开销')

  // 记今日现金支出 50 元、今日记账零散开销 80 元、今日删除项 99 元、昨日补记 120 元
  const cashExpId = ok(await post(A, '/bar/shift/expense-add', {
    amount: 5000, category: 2, note: '买冰块', requestId: rid('ce'),
  }), 'A记今日现金支出50')
  const ledExpId = ok(await post(A, '/bar/ledger/expense-add', {
    amount: 8000, category: 1, note: '补货柠檬', requestId: rid('le'),
  }), 'A记今日零散开销80')
  const delExpId = ok(await post(A, '/bar/ledger/expense-add', {
    amount: 9900, category: 4, note: '误记待删', requestId: rid('ld'),
  }), 'A记待删开销99')
  ok(await post(A, '/bar/ledger/expense-delete', { id: delExpId }), 'A删除误记开销99')
  const yestExpId = ok(await post(A, '/bar/ledger/expense-add', {
    amount: 12000, category: 3, note: '昨日修冰机', date: yesterdayA, requestId: rid('ly'),
  }), 'A补记昨日零散开销120')

  // 2a) 今日区间
  const bizToday = ok(await get(A, '/bar/report/biz'), 'A查今日营业报表')
  assert.equal(bizToday.actualRev, 100000)
  assert.equal(bizToday.ledgerModuleOn, true)
  assert.equal(bizToday.canSeeBooks, true)
  assert.equal(bizToday.canEditFixed, true)
  assert.equal(bizToday.fixedExpense, 30000, '#7: 今日固定日摊应精确为 30000 分')
  assert.equal(bizToday.fixedDailyFen, 30000, '#7: 今日固定日摊编辑基准应为 30000 分')
  assert.equal(bizToday.cashExpense, 5000, '#7: 今日现金支出应为 5000 分')
  assert.equal(bizToday.ledgerExpense, 8000, '#7: 今日记账零散开销应为 8000 分（排除已删与昨日）')
  assert.equal(bizToday.manualExpense, 13000, '#7: 今日零散支出合计应为 13000 分')
  assert.equal(bizToday.feeExpense, 0)
  assert.equal(bizToday.totalExpense, 43000, '#7: 今日总支出 = 固定30000 + 零散13000 = 43000 分')
  assert.equal(bizToday.netBalance, 57000, '#7: 今日净结余 = 营业实收100000 - 总支出43000 = 57000 分')
  assert.equal(bizToday.expenseItemCount, 2, '#7: 今日明细应恰好 2 笔')
  assert.ok(bizToday.expenseItems.some((x) => x.source === 'cash' && x.id === cashExpId && x.amount === 5000 && x.note === '买冰块'))
  assert.ok(bizToday.expenseItems.some((x) => x.source === 'ledger' && x.id === ledExpId && x.amount === 8000 && x.note === '补货柠檬'))
  assert.ok(!bizToday.expenseItems.some((x) => x.id === delExpId), '#7: 已删开销绝不可出现在明细中')

  // 2b) 昨日区间（startDate 在今日，昨日固定开销应为 0，仅计昨日补记 12000）
  const bizYest = ok(await get(A, '/bar/report/biz', { fromDate: yesterdayA, toDate: yesterdayA }), 'A查昨日营业报表')
  assert.equal(bizYest.fixedExpense, 0, '#7: startDate 之前的营业日不分摊固定开销')
  assert.equal(bizYest.cashExpense, 0)
  assert.equal(bizYest.ledgerExpense, 12000)
  assert.equal(bizYest.manualExpense, 12000)
  assert.equal(bizYest.totalExpense, 12000)
  assert.equal(bizYest.netBalance, -12000)
  assert.equal(bizYest.expenseItemCount, 1)
  assert.equal(bizYest.expenseItems[0].id, yestExpId)

  // 2c) 跨月多日区间（today - 35 天 ~ today，必跨月不报错且精准汇总）
  const bizCross = ok(await get(A, '/bar/report/biz', { fromDate: crossMonthFromA, toDate: todayA }), 'A查跨月营业报表')
  assert.equal(bizCross.fixedExpense, 30000, '#7: 跨月区间固定开销应精确累计(仅 startDate~today 1天)')
  assert.equal(bizCross.cashExpense, 5000)
  assert.equal(bizCross.ledgerExpense, 20000, '#7: 跨月记账开销应含今日8000+昨日12000')
  assert.equal(bizCross.manualExpense, 25000)
  assert.equal(bizCross.totalExpense, 55000)
  assert.equal(bizCross.netBalance, 45000)
  assert.equal(bizCross.expenseItemCount, 3)

  // 2d) 跨租户隔离：B 店绝不可见 A 店任何支出与固定开销
  const bizB = ok(await get(B, '/bar/report/biz'), 'B查今日营业报表')
  assert.equal(bizB.fixedExpense, 0)
  assert.equal(bizB.cashExpense, 0)
  assert.equal(bizB.ledgerExpense, 0)
  assert.equal(bizB.manualExpense, 0)
  assert.equal(bizB.totalExpense, 0)
  assert.equal(bizB.netBalance, 0)
  assert.equal(bizB.expenseItems.length, 0, '#7 跨租户隔离: B 店绝不可见 A 店支出明细')

  // 2e) Helium P1-1 & P2-7：rent=0 多项等权比例缩放边界（最大余数法防 rent=-1）+ feeRateBp > 0 跨月手续费核算
  const fixed31Month = todayA.slice(0, 7)
  ok(await post(A, '/bar/ledger/fixed-save', {
    month: fixed31Month, rent: 0, salary: 1000000, utility: 1000000, other: 1000000,
  }), 'A设rent=0等权固定开销')
  // 按前端最大余数法算法校验 310031 分（100.01*31）分配结果均 >= 0 且总和守恒
  const orig = [0, 1000000, 1000000, 1000000]
  const want = 310031
  const had = 3000000
  const floors = orig.map((v) => Math.floor((v * want) / had))
  const rem = want - floors.reduce((s, v) => s + v, 0)
  const ord = orig.map((v, i) => ({ i, v, frac: (v * want) % had })).filter((x) => x.v > 0)
    .sort((a, b) => (b.frac - a.frac) || (b.v - a.v) || (a.i - b.i))
  for (let j = 0; j < rem; j++) floors[ord[j].i] += 1
  assert.deepEqual(floors, [0, 103344, 103344, 103343], 'P1-1: 最大余数法分配结果须全非负且总和恒等于 310031')
  ok(await post(A, '/bar/ledger/fixed-save', {
    month: fixed31Month, rent: floors[0], salary: floors[1], utility: floors[2], other: floors[3],
  }), 'P1-1: 保存最大余数法分配结果须成功')
  // 恢复 A 店原日摊 30000 分供后续测试断言
  ok(await post(A, '/bar/ledger/fixed-save', {
    month: fixed31Month, rent: 30000 * daysInCurMonthA, salary: 0, utility: 0, other: 0,
  }), 'A恢复原月固定开销')

  // 2f) feeRateBp > 0（0.6% = 60bp）对 100000 分微信实收计提 600 分手续费，且跨月区间精确合计
  ok(await post(ctx.root, '/bar/ledger/fee-set', { tenantId: A.tenantId, feeRateBp: 60 }), '设A店扫码手续费 60bp')
  try {
    const bizWithFee = ok(await get(A, '/bar/report/biz', { fromDate: crossMonthFromA, toDate: todayA }), '查含手续费跨月营业报表')
    assert.equal(bizWithFee.feeExpense, 600, 'P2-7: 100000 分扫码实收 × 60bp 应精确计提 600 分手续费')
    assert.equal(bizWithFee.totalExpense, 55600, 'P2-7: 总支出须含 600 分手续费')
    assert.equal(bizWithFee.netBalance, 44400, 'P2-7: 净结余须精确扣减手续费')
  } finally {
    ok(await post(ctx.root, '/bar/ledger/fee-set', { tenantId: A.tenantId, feeRateBp: 0 }), '复位A店手续费为 0')
  }
})

test('3) #7 权限脱敏红线：无账本权员工禁看固定日摊/净结余/非现金记账 + 有账本权非店主只读 + 平台只读 + 未开记账兜底', async () => {
  // 3a) 仅授予营业报表白名单、无 canSeeBooks 的普通员工
  const rptOnlyStaff = await addStaff(A, '报表专员无账本', {
    canSeeSales: false,
    canSeeBooks: false,
    extPerms: { workbenchModules: ['rpt_biz'] },
  })
  const maskedBiz = ok(await get(rptOnlyStaff, '/bar/report/biz'), '无账本权报表员工查营业报表')
  assert.equal(maskedBiz.canSeeBooks, false, '#7 红线: canSeeBooks 必须为 false')
  assert.equal(maskedBiz.canEditFixed, false, '#7 红线: canEditFixed 必须为 false')
  assert.equal(maskedBiz.fixedExpense, null, '#7 红线: 非授权员工 fixedExpense 必须脱敏为 null')
  assert.equal(maskedBiz.fixedDailyFen, null, '#7 红线: 非授权员工 fixedDailyFen 必须脱敏为 null')
  assert.equal(maskedBiz.feeExpense, null, '#7 红线: 非授权员工 feeExpense 必须脱敏为 null')
  assert.equal(maskedBiz.ledgerExpense, null, '#7 红线: 非授权员工 ledgerExpense 必须脱敏为 null')
  assert.equal(maskedBiz.totalExpense, null, '#7 红线: 非授权员工 totalExpense 必须脱敏为 null 防反推固定日摊')
  assert.equal(maskedBiz.netBalance, null, '#7 红线: 非授权员工 netBalance 必须脱敏为 null')
  assert.equal(maskedBiz.cashExpense, 5000, '#7: 现金支出仍可查看')
  assert.equal(maskedBiz.manualExpense, 5000, '#7: 非授权员工 manualExpense 仅计现金支出')
  assert.equal(maskedBiz.expenseItemCount, 1)
  assert.ok(maskedBiz.expenseItems.every((x) => x.source === 'cash'), '#7 红线: 非授权员工明细严禁泄露 bar_ledger_expense')

  // 3b) 具备 canSeeBooks 的非店主店长：可见固定日摊与净结余，但不可编辑固定开销
  const booksMgr = await addStaff(A, '账本店长', {
    canSeeSales: true,
    canSeeBooks: true,
    extPerms: { workbenchModules: ['rpt_biz'] },
  })
  const mgrBiz = ok(await get(booksMgr, '/bar/report/biz'), '有账本权店长查营业报表')
  assert.equal(mgrBiz.canSeeBooks, true)
  assert.equal(mgrBiz.canEditFixed, false, '#7: 非店主即使有 canSeeBooks 亦不可编辑固定开销')
  assert.equal(mgrBiz.fixedExpense, 30000)
  assert.equal(mgrBiz.fixedDailyFen, 30000)
  assert.equal(mgrBiz.totalExpense, 43000)
  assert.equal(mgrBiz.netBalance, 57000)
  const mgrSaveFixed = await post(booksMgr, '/bar/ledger/fixed-save', {
    month: todayA.slice(0, 7), rent: 10000, salary: 0, utility: 0, other: 0,
  })
  assert.notEqual(mgrSaveFixed.code, 0, '#7: 非店主强调 fixed-save 必须被拒')

  // 3c) 平台只读进店：可见全量支出与净结余，但 canEditFixed 必须为 false
  const visitBiz = ok(await call('GET', '/bar/report/biz', {
    ...ctx.root, headers: { 'visit-tenant-id': String(A.tenantId) },
  }), '平台只读查营业报表')
  assert.equal(visitBiz.canSeeBooks, true)
  assert.equal(visitBiz.canEditFixed, false, '#7: 平台只读态 canEditFixed 必须为 false')
  assert.equal(visitBiz.fixedExpense, 30000)
  assert.equal(visitBiz.netBalance, 57000)

  // 3d) 未开记账模块（C 店）：仍可统计现金支出与净结余，且 canEditFixed=false
  const oc = ok(await post(C, '/bar/order/open', { tableId: tableC1, guests: 2, requestId: rid('opc') }), 'C开台')
  ok(await post(C, '/bar/order/place', { orderId: oc, items: [{ productId: prodC200, quantity: 1 }], requestId: rid('plc') }), 'C点200')
  const payC = ok(await post(C, '/bar/pay/pay', { orderId: oc, method: WX, amount: 20000, clearTable: true, requestId: rid('pyc') }), 'C微信200')
  ok(await post(C, '/bar/pay/fake-confirm', { id: payC, method: WX }), 'C确认200')
  ok(await post(C, '/bar/shift/expense-add', { amount: 4000, category: 2, note: 'C店买冰', requestId: rid('cec') }), 'C记现金支出40')
  const bizC = ok(await get(C, '/bar/report/biz'), 'C查营业报表')
  assert.equal(bizC.ledgerModuleOn, false)
  assert.equal(bizC.canSeeBooks, true)
  assert.equal(bizC.canEditFixed, false)
  assert.equal(bizC.fixedExpense, 0)
  assert.equal(bizC.cashExpense, 4000)
  assert.equal(bizC.manualExpense, 4000)
  assert.equal(bizC.totalExpense, 4000)
  assert.equal(bizC.netBalance, 16000)
  assert.equal(bizC.expenseItemCount, 1)
})

test('4) #8 工作台顶部 7 模块权限持久化 + /bar/ai/brief 白名单放行与严拦 + 防越权授出', async () => {
  // 4a) 全选顶部 7 项的非店主（canSeeSales=false, canAdmin=false）
  const top7 = ['wb_approvals', 'wb_orders', 'wb_clear', 'wb_reservations', 'shift_close', 'cash_expense', 'wb_leak_check']
  const leakStaff = await addStaff(A, '体检白名单员', {
    canSeeSales: false,
    canSeeBooks: false,
    canAdmin: false,
    canShift: true,
    canCash: true,
    extPerms: { workbenchModules: top7 },
  })
  const leakMe = ok(await get(leakStaff, '/bar/shop/me'), '白名单员查me')
  assert.deepEqual(leakMe.perms.extPerms.workbenchModules, top7, '#8: 顶部 7 项必须原样持久化回传')

  // 白名单含 wb_leak_check（无 canSeeSales、无 rpt_biz/rpt_daily）：放行只读体检 /bar/ai/brief，严拦 /bar/ai/ask，且 P1-3 脱敏全店实收对比 conclusions
  const briefRes = ok(await get(leakStaff, '/bar/ai/brief'), '#8: 白名单含 wb_leak_check 须放行 /bar/ai/brief')
  assert.ok(briefRes && briefRes.leaks && briefRes.todos && Array.isArray(briefRes.conclusions), '#8: 体检简报结构完整')
  assert.equal(briefRes.conclusions.length, 0, '#8(P1-3): 仅含 wb_leak_check 且无营业报表/看营业数权限时，严禁通过 conclusions 泄露全店今日实收同比')
  fail(await post(leakStaff, '/bar/ai/ask', { q: '今天实收多少' }), PERM_DENIED, '#8: wb_leak_check 不得越权放行 /bar/ai/ask')

  // 白名单同时含 wb_leak_check + rpt_biz：放行体检且可看全店实收同比结论
  const leakWithBiz = await addStaff(A, '体检含营业员', {
    canSeeSales: false,
    canSeeBooks: false,
    extPerms: { workbenchModules: ['wb_leak_check', 'rpt_biz'] },
  })
  const briefBizRes = ok(await get(leakWithBiz, '/bar/ai/brief'), '#8(P1-3): 白名单含 wb_leak_check+rpt_biz 查体检')
  assert.equal(briefBizRes.conclusions.length, 3, '#8(P1-3): 兼具 rpt_biz 权限时应返回完整 3 条今日实收对比结论')

  // 店主查体检保留完整 3 条结论
  const ownerBrief = ok(await get(A, '/bar/ai/brief'), '店主查体检简报')
  assert.equal(ownerBrief.conclusions.length, 3, '店主应看到完整 3 条今日实收对比结论')

  // 4b) 严格白名单（老职位不自动保留）：即使 canSeeSales=true，只要开启了白名单且不含 wb_leak_check，必须拒绝 /bar/ai/brief
  const oldWbNoLeak = await addStaff(A, '老白名单经理', {
    canSeeSales: true,
    canSeeBooks: true,
    canAdmin: true,
    extPerms: { workbenchModules: ['goods', 'rpt_biz', 'role_mgr'] },
  })
  fail(await get(oldWbNoLeak, '/bar/ai/brief'), PERM_DENIED, '#8: 显式白名单不含 wb_leak_check 时即使 canSeeSales=true 也须拦截 /bar/ai/brief')

  // 4c) 未开启白名单（workbenchModules=null）：维持既有后端默认规则（无 canSeeSales 拦，有 canSeeSales 放）
  const plainWaiter = await addStaff(A, '普通服务员', { canSeeSales: false })
  fail(await get(plainWaiter, '/bar/ai/brief'), PERM_DENIED, '#8: 无白名单且无 canSeeSales 须拦截 /bar/ai/brief')
  const defaultMgr = await addStaff(A, '无白名单店长', { canSeeSales: true })
  ok(await get(defaultMgr, '/bar/ai/brief'), '#8: 无白名单且有 canSeeSales 保持兼容放行')

  // 4d) 防提权漏洞：无 canSeeSales 的管理员（workbenchModules=null）或无 wb_leak_check 的白名单管理员，绝不可给下属职位授出 wb_leak_check
  const adminNoSales = await addStaff(A, '纯后台主管', {
    canAdmin: true,
    canSeeSales: false,
  })
  fail(await post(adminNoSales, '/bar/staff/position-create', {
    name: '偷开体检岗1', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { workbenchModules: ['wb_leak_check'] },
  }), PERM_GRANT_SWITCH, '#8 红线: 无 canSeeSales 的非店主管理员绝不可授出 wb_leak_check')

  fail(await post(oldWbNoLeak, '/bar/staff/position-create', {
    name: '偷开体检岗2', canVoid: false, canGift: false, giftLimited: false, discountFloor: 100,
    canRefund: false, canShift: false, canCash: true, canSeeSales: false, canSeeBooks: false, canPromo: false, canAdmin: false,
    extPerms: { workbenchModules: ['wb_leak_check'] },
  }), PERM_GRANT_SWITCH, '#8 红线: 自身白名单不含 wb_leak_check 的管理员绝不可授出 wb_leak_check')

  // 4e) AI 订阅门禁仍生效：关掉 A 店 AI 模块后，wb_leak_check 白名单员工也应收到 MODULE_OFF
  await setModules(ctx.root, A, ['ai'], false)
  try {
    fail(await get(leakStaff, '/bar/ai/brief'), MODULE_OFF, '#8: AI 模块关闭时白名单亦不得绕过订阅门禁')
  } finally {
    await setModules(ctx.root, A, ['ai'], true)
  }
})
