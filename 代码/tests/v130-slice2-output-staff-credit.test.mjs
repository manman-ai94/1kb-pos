// v1.3.0 Slice 2（出品部门 #11 + 员工商品分类数据范围 #14a + 员工挂账签单额度与并发锁 #14b）全链路自动化测试
// 覆盖：双店隔离 / 出品部门 CRUD 与单品覆盖绑定及删除置空 / 店长分类与挂账防越权 /
//      挂账双开关协同 / 店主免限 / 超额拦截 / 回款释放 / 原位全退释放 / 6 路并发挂账悲观锁防 MVCC 穿透 / 6 路并发回款防重复扣减
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { call, createShops, addPosition, addStaff, setModules, login, activateSession, rid, sql } from './lib.mjs'

const FORBIDDEN = 403
const PERM_DENIED = 1100007000
const PERM_GRANT_SWITCH = 1100007011
const STAFF_ABOVE_ME = 1100007016
const PRODUCT_NOT_EXISTS = 1100001000
const CREDIT_NOT_UNPAID = 1100033005
const CREDIT_SIGN_DISABLED = 1100033007
const CREDIT_SIGN_CAP_EXCEEDED = 1100033008
const OUTPUT_DEPT_NOT_EXISTS = 1100059001
const OUTPUT_DEPT_NAME_DUPLICATE = 1100059002

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, code, what) => {
  if (code != null) assert.equal(r.code, code, `${what}期望错误码 ${code}，实得 ${r.code} ${r.msg}`)
  else assert.notEqual(r.code, 0, `${what}应当失败但返回了成功`)
}
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

let ctx, A, B
let areaA, tablesA = []
let cat1, cat2, cat3, catB
let prod1, prod2, prod3, prodB
let waiterA

const nextTable = () => {
  const t = tablesA.shift()
  assert.ok(t, 'A 店桌台不够用了')
  return t
}

const openAndOrder = async (who, prodId, qty = 1) => {
  const t = nextTable()
  const oid = ok(await post(who, '/bar/order/open', { tableId: t.id, guests: 2 }), '开台 ' + t.no)
  ok(await post(who, '/bar/order/place', { orderId: oid, items: [{ productId: prodId, quantity: qty }], requestId: rid() }), '点单')
  return oid
}

const loginV2 = async (shop, res) => {
  const token = await login(shop.tenantId, res.username, res.initPassword)
  const act = await activateSession({ tenantId: shop.tenantId, userId: res.userId, id: res.userId, token }, res.initPassword)
  return { tenantId: shop.tenantId, userId: res.userId, id: res.userId, token: act.token }
}

before(async () => {
  ctx = await createShops(['A', 'B'], 'v130Slice2测试')
  ;({ A, B } = ctx.shops)
  await setModules(ctx.root, A, ['perf'])
  // 调高 A 店账号配额以覆盖全套店长/下属/并发用例
  ok(await put(ctx.root, '/system/tenant/update', {
    id: A.tenantId, name: A.name, contactName: '自动测试', status: 0,
    packageId: A.packageId, expireTime: Date.now() + 7 * 24 * 3600 * 1000, accountCount: 30,
  }), '调高 A 店账号上限')

  areaA = ok(await post(A, '/bar/area/create', { name: '大厅', sort: 1 }), 'A 建区域')
  ok(await post(A, '/bar/table/batch-create', { areaId: areaA, prefix: 'T', start: 1, count: 24, seats: 4 }), 'A 批量建桌')
  tablesA = ok(await get(A, '/bar/table/list'), 'A 查桌台')

  cat1 = ok(await post(A, '/bar/category/create', { name: '威士忌', sort: 1 }), 'A 建分类1')
  cat2 = ok(await post(A, '/bar/category/create', { name: '特调鸡尾酒', sort: 2 }), 'A 建分类2')
  cat3 = ok(await post(A, '/bar/category/create', { name: '热厨小吃', sort: 3 }), 'A 建分类3')
  prod1 = ok(await post(A, '/bar/product/create', { categoryId: cat1, name: '山崎12年', price: 6000 }), 'A 建酒1(¥60)')
  prod2 = ok(await post(A, '/bar/product/create', { categoryId: cat2, name: '尼格罗尼', price: 4000 }), 'A 建酒2(¥40)')
  prod3 = ok(await post(A, '/bar/product/create', { categoryId: cat3, name: '松露薯条', price: 3000 }), 'A 建酒3(¥30)')

  catB = ok(await post(B, '/bar/category/create', { name: 'B店酒水', sort: 1 }), 'B 建分类')
  prodB = ok(await post(B, '/bar/product/create', { categoryId: catB, name: 'B店金汤力', price: 5000 }), 'B 建商品')

  waiterA = await addStaff(A, '普通服务员', { canShift: false, canAdmin: false })
  ok(await post(A, '/bar/shift/open', { floatAmount: 20000 }), 'A 开班')
})

after(async () => {
  if (ctx) await ctx.cleanup()
})

test('1) #11 出品部门 CRUD + 单商品自动覆写旧归属 + 批量绑/解绑 + 删除自动置空 + 双店隔离', async () => {
  // 无后台管理权禁写，可读列表
  fail(await post(waiterA, '/bar/output-dept/create', { name: '私建吧台' }), FORBIDDEN, '普通店员禁建出品部门')
  assert.deepEqual(ok(await get(waiterA, '/bar/output-dept/list'), '普通店员可读出品部门'), [])

  // 新增 + 同名拦截 + 编辑
  const barId = ok(await post(A, '/bar/output-dept/create', { name: '吧台出品', sort: 10 }), '建吧台出品')
  const kitchenId = ok(await post(A, '/bar/output-dept/create', { name: '热厨小吃', sort: 20 }), '建热厨小吃')
  fail(await post(A, '/bar/output-dept/create', { name: ' 吧台出品 ' }), OUTPUT_DEPT_NAME_DUPLICATE, '同名出品部门应拦截')
  ok(await post(A, '/bar/output-dept/update', { id: kitchenId, name: '热厨部', sort: 15, status: 0 }), '编辑热厨名称与排序')
  fail(await post(A, '/bar/output-dept/update', { id: kitchenId, name: '吧台出品' }), OUTPUT_DEPT_NAME_DUPLICATE, '改名撞名应拦截')

  // 批量绑定 [prod1, prod2] 到吧台出品
  assert.equal(ok(await post(A, '/bar/output-dept/bind-products', { id: barId, productIds: [prod1, prod2] }), '绑吧台2品'), 2)
  const p1 = ok(await get(A, '/bar/product/get', { id: prod1 }), '查 prod1')
  assert.equal(p1.outputDeptId, barId)
  assert.equal(p1.outputDeptName, '吧台出品')

  // K8 红线：单商品仅归属 1 个出品部门，将 [prod2, prod3] 绑到热厨部 -> prod2 自动从吧台移到热厨
  assert.equal(ok(await post(A, '/bar/output-dept/bind-products', { id: kitchenId, productIds: [prod2, prod3] }), '绑热厨2品'), 2)
  let list = ok(await get(A, '/bar/output-dept/list'), '查出品部门列表')
  const barRow = list.find((d) => d.id === barId)
  const kitRow = list.find((d) => d.id === kitchenId)
  assert.deepEqual(barRow.productIds, [prod1], 'prod2 已被热厨部接管，吧台仅剩 prod1')
  assert.equal(barRow.productCount, 1)
  assert.deepEqual(kitRow.productIds.slice().sort((a, b) => a - b), [prod2, prod3].sort((a, b) => a - b))
  assert.equal(ok(await get(A, '/bar/product/get', { id: prod2 }), '查 prod2').outputDeptId, kitchenId)

  // replace=true 取消勾选 prod2 -> 自动置空；unbind-products 解绑 prod1；replace=false 增量绑回 prod1
  assert.equal(ok(await post(A, '/bar/output-dept/bind-products', { id: kitchenId, productIds: [prod3], replace: true }), '热厨只留 prod3'), 1)
  assert.equal(ok(await get(A, '/bar/product/get', { id: prod2 }), 'prod2 已解绑').outputDeptId ?? null, null)
  assert.equal(ok(await post(A, '/bar/output-dept/unbind-products', { id: barId, productIds: [prod1] }), '解绑 prod1'), 1)
  assert.equal(ok(await get(A, '/bar/product/get', { id: prod1 }), 'prod1 已解绑').outputDeptId ?? null, null)
  assert.equal(ok(await post(A, '/bar/output-dept/bind-products', { id: barId, productIds: [prod1], replace: false }), '增量绑回 prod1'), 1)

  // 商品创建/编辑透传 outputDeptId 与 clearOutputDeptId
  const p4 = ok(await post(A, '/bar/product/create', { categoryId: cat1, name: '白州12年', price: 7000, outputDeptId: barId }), '带出品部门新建商品')
  assert.equal(ok(await get(A, '/bar/product/get', { id: p4 }), '查 p4').outputDeptId, barId)
  const p4Det = ok(await get(A, '/bar/product/get', { id: p4 }), '查 p4 详情')
  ok(await put(A, '/bar/product/update', { id: p4, categoryId: cat1, name: '白州12年', price: 7000, clearOutputDeptId: true }), '清空 p4 出品部门')
  assert.equal(ok(await get(A, '/bar/product/get', { id: p4 }), 'p4 已清出品部门').outputDeptId ?? null, null)
  assert.ok(p4Det.id === p4)

  // 双店隔离：B 店可建同名出品部门；跨店改/删/绑全拦
  const bBarId = ok(await post(B, '/bar/output-dept/create', { name: '吧台出品' }), 'B 店建同名出品部门应成功')
  const bList = ok(await get(B, '/bar/output-dept/list'), 'B 店列表')
  assert.equal(bList.some((d) => d.id === barId), false, 'B 店看不到 A 店出品部门')
  fail(await post(B, '/bar/output-dept/update', { id: barId, name: '跨店篡改' }), OUTPUT_DEPT_NOT_EXISTS, 'B 店禁改 A 店出品部门')
  fail(await post(B, '/bar/output-dept/delete', { id: barId }), OUTPUT_DEPT_NOT_EXISTS, 'B 店禁删 A 店出品部门')
  fail(await post(B, '/bar/output-dept/bind-products', { id: bBarId, productIds: [prod1] }), PRODUCT_NOT_EXISTS, 'B 店禁绑 A 店商品')
  fail(await post(B, '/bar/output-dept/bind-products', { id: barId, productIds: [prodB] }), OUTPUT_DEPT_NOT_EXISTS, 'B 店禁操作 A 店出品部门')
  fail(await post(B, '/bar/product/create', { categoryId: catB, name: '跨店借壳酒', price: 1000, outputDeptId: barId }), OUTPUT_DEPT_NOT_EXISTS, 'B 店新建商品禁挂 A 店出品部门')

  // 删除热厨部 -> 其名下 prod3 的 outputDeptId 自动置空，且商品完好无损
  ok(await post(A, '/bar/output-dept/delete', { id: kitchenId }), '删除热厨部')
  const p3After = ok(await get(A, '/bar/product/get', { id: prod3 }), '删除部门后查 prod3')
  assert.equal(p3After.name, '松露薯条')
  assert.equal(p3After.outputDeptId ?? null, null, '删除出品部门后关联商品 outputDeptId 必须置空')
  assert.equal(ok(await get(A, '/bar/output-dept/list'), '删除后列表').some((d) => d.id === kitchenId), false)
})

test('2) #14a 员工分类数据范围（viewCategoryIds）+ 店长防越权（新建/修改/老接口/高权限同事）+ 双店隔离', async () => {
  const sfx = Date.now().toString().slice(-5)
  const posMgr = await addPosition(A, '受限店长', {
    canVoid: true, canGift: true, canRefund: true, canShift: true,
    canSeeSales: true, canAdmin: true, discountFloor: 80,
  })
  const posSub = await addPosition(A, '吧台领班', {
    canGift: true, canSeeSales: true, canShift: false, canAdmin: false,
  })

  // 跨店分类 ID 必拦
  fail(await post(A, '/bar/staff/create-v2', {
    nickname: '跨店分类号', mobile: '136' + sfx + '001', positionId: posSub, viewCategoryIds: [catB],
  }), null, 'A 店禁授 B 店分类 ID')

  // 店主建受限店长 M：仅可见 [cat1, cat2]，无挂账签单权
  const mRes = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '店长M', mobile: '136' + sfx + '002', positionId: posMgr,
    viewCategoryIds: [cat1, cat2],
  }), '店主建受限店长 M')
  const mgrM = await loginV2(A, mRes)

  // /bar/shop/me 与 /bar/staff/list 精确回显 viewCategoryIds
  const mMe = ok(await get(mgrM, '/bar/shop/me'), '店长 M 查 /me')
  assert.deepEqual(mMe.perms.viewCategoryIds, [cat1, cat2])
  assert.equal(mMe.perms.creditSignEnabled, false)

  // 店长防越权 ①：M 企图建全部分类（[] 或不传）下属 -> 必拦！
  fail(await post(mgrM, '/bar/staff/create-v2', {
    nickname: '越权全分类1', mobile: '136' + sfx + '003', positionId: posSub, viewCategoryIds: [],
  }), PERM_GRANT_SWITCH, '受限店长禁授全部分类([])')
  fail(await post(mgrM, '/bar/staff/create-v2', {
    nickname: '越权全分类2', mobile: '136' + sfx + '004', positionId: posSub,
  }), PERM_GRANT_SWITCH, '受限店长省略 viewCategoryIds 禁授全部分类')

  // 店长防越权 ②：M 企图授超出自身范围的 cat3 -> 必拦！
  fail(await post(mgrM, '/bar/staff/create-v2', {
    nickname: '越权超分类', mobile: '136' + sfx + '005', positionId: posSub, viewCategoryIds: [cat1, cat3],
  }), PERM_GRANT_SWITCH, '受限店长禁授超范围分类 cat3')

  // 合规子集：M 建下属 S1 仅看 [cat1] -> 成功！
  const s1Res = ok(await post(mgrM, '/bar/staff/create-v2', {
    nickname: '下属S1', mobile: '136' + sfx + '006', positionId: posSub, viewCategoryIds: [cat1],
  }), '受限店长建子集分类下属 S1')

  // 店长防越权 ③：M 企图把 S1 扩权为全部分类([])或 [cat1, cat3] -> 必拦；扩到自身范围内的 [cat1, cat2] -> 成功！
  fail(await post(mgrM, '/bar/staff/update-v2', {
    userId: s1Res.userId, nickname: '下属S1', positionId: posSub, viewCategoryIdsProvided: true, viewCategoryIds: [],
  }), PERM_GRANT_SWITCH, '受限店长禁把下属扩为全部分类')
  fail(await post(mgrM, '/bar/staff/update-v2', {
    userId: s1Res.userId, nickname: '下属S1', positionId: posSub, viewCategoryIdsProvided: true, viewCategoryIds: [cat1, cat3],
  }), PERM_GRANT_SWITCH, '受限店长禁把下属扩出自身分类')
  ok(await post(mgrM, '/bar/staff/update-v2', {
    userId: s1Res.userId, nickname: '下属S1', positionId: posSub, viewCategoryIdsProvided: true, viewCategoryIds: [cat1, cat2],
  }), '受限店长可在自身范围内调整下属分类')

  // 店长防越权 ④：店主建全分类员工 S2（viewCategoryIds=null）-> M 看 editable=false 且禁改/禁重设密码！
  const s2Res = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '全分类S2', mobile: '136' + sfx + '007', positionId: posSub,
  }), '店主建全分类员工 S2')
  const mList = ok(await get(mgrM, '/bar/staff/list'), '店长 M 查员工列表')
  assert.equal(mList.find((x) => x.userId === s2Res.userId).editable, false, '全分类员工对受限店长不可编辑')
  fail(await post(mgrM, '/bar/staff/reset-password', { userId: s2Res.userId }), STAFF_ABOVE_ME, '受限店长禁重设更宽分类范围员工密码')
  fail(await post(mgrM, '/bar/staff/update-v2', {
    userId: s2Res.userId, nickname: '篡改S2', positionId: posSub,
  }), STAFF_ABOVE_ME, '受限店长禁编辑更宽分类范围员工')

  // 店长防越权 ⑤：受限店长走老接口 /bar/staff/create 建号 -> 自动继承自身 [cat1, cat2]，绝不提权到全部分类
  const legUid = ok(await post(mgrM, '/bar/staff/create', {
    nickname: '老接口下属', username: 'leg' + sfx + '01', password: 'Pass1234', mobile: '', positionId: posSub,
  }), '受限店长走老接口建号')
  const legRow = ok(await get(A, '/bar/staff/list'), '查老接口下属').find((x) => x.userId === legUid)
  assert.deepEqual(legRow.viewCategoryIds, [cat1, cat2], '老接口建号必须继承受限主管的分类范围')
  assert.equal(legRow.creditSignEnabled, false, '老接口建号默认关闭挂账签单')

  // 挂账防越权：无挂账权的 M 禁给 S1 开挂账；店主给 M 设 200 元挂账上限后，M 禁给 S1 设 300 元，允许设 150 元
  fail(await post(mgrM, '/bar/staff/update-v2', {
    userId: s1Res.userId, nickname: '下属S1', positionId: posSub,
    creditSignProvided: true, creditSignEnabled: true, creditSignCap: 10000,
  }), PERM_GRANT_SWITCH, '无挂账权的店长禁给下属开挂账')

  ok(await post(A, '/bar/staff/update-v2', {
    userId: mgrM.userId, nickname: '店长M', positionId: posMgr,
    creditSignProvided: true, creditSignEnabled: true, creditSignCap: 20000,
  }), '店主给店长 M 开 200 元挂账')
  fail(await post(mgrM, '/bar/staff/update-v2', {
    userId: s1Res.userId, nickname: '下属S1', positionId: posSub,
    creditSignProvided: true, creditSignEnabled: true, creditSignCap: 30000,
  }), PERM_GRANT_SWITCH, '店长禁授超过本人上限的挂账额度')
  ok(await post(mgrM, '/bar/staff/update-v2', {
    userId: s1Res.userId, nickname: '下属S1', positionId: posSub,
    creditSignProvided: true, creditSignEnabled: true, creditSignCap: 15000,
  }), '店长可在本人上限内授挂账额度')

  // 店主给 S3 开 500 元挂账（且分类在 M 范围内）-> M 因自身额度仅 200 元，禁改/禁重设 S3 密码！
  const s3Res = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '高额挂账S3', mobile: '136' + sfx + '008', positionId: posSub,
    viewCategoryIds: [cat1], creditSignEnabled: true, creditSignCap: 50000,
  }), '店主建高额挂账员工 S3')
  fail(await post(mgrM, '/bar/staff/reset-password', { userId: s3Res.userId }), STAFF_ABOVE_ME, '低额店长禁重设高额挂账员工密码')
})

test('3) #14b 员工挂账开关校验 + 职位双控 + 店主免限 + 超额拦截 + 回款释放 + 原位全退释放 + 并发回款防重复扣减', async () => {
  const sfx = Date.now().toString().slice(-5)

  // 开启挂账签单但未设额度 -> 必拦
  const posCash = await addPosition(A, '吧台收银员', { canShift: true, canRefund: true, canCash: true })
  fail(await post(A, '/bar/staff/create-v2', {
    nickname: '缺额度号', mobile: '137' + sfx + '101', positionId: posCash,
    creditSignEnabled: true, creditSignCap: null,
  }), null, '开启挂账签单未设额度必拦')

  // 默认关闭挂账签单的员工签单 -> CREDIT_SIGN_DISABLED
  const defRes = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '默认关挂账', mobile: '137' + sfx + '102', positionId: posCash,
  }), '建默认员工')
  const defStaff = await loginV2(A, defRes)
  const o0 = await openAndOrder(defStaff, prod1, 1) // ¥60
  fail(await post(defStaff, '/bar/pay/credit-sign', {
    orderId: o0, creditStaffUserId: defStaff.userId, requestId: rid(),
  }), CREDIT_SIGN_DISABLED, '员工未开启挂账开关必须拦截')

  // 职位 tableCreditSign=false + 员工开启挂账 -> 双开关协同，仍必拦！
  const posNoSign = await addPosition(A, '禁签单岗', {
    canCash: true, extPerms: { tableCreditSign: false },
  })
  const noSignRes = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '职位关员工开', mobile: '137' + sfx + '103', positionId: posNoSign,
    creditSignEnabled: true, creditSignCap: 50000,
  }), '建职位关员工开账号')
  const noSignStaff = await loginV2(A, noSignRes)
  fail(await post(noSignStaff, '/bar/pay/credit-sign', {
    orderId: o0, creditStaffUserId: noSignStaff.userId, requestId: rid(),
  }), PERM_DENIED, '职位关 tableCreditSign 时即使员工开关开也必拦')

  // 店主免限：直接签大额单（¥600）并回款
  const oBoss = await openAndOrder(A, prod1, 10) // ¥600
  const bossTab = ok(await post(A, '/bar/pay/credit-sign', {
    orderId: oBoss, creditStaffUserId: A.userId, clearTable: true, requestId: rid(),
  }), '店主免限签单 ¥600')
  ok(await post(A, '/bar/pay/credit-repay', { id: bossTab, method: 3, requestId: rid() }), '店主签单回款')

  // 员工 C 开通挂账签单，上限 ¥100（10000 分）
  const cRes = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '收银小C', mobile: '137' + sfx + '104', positionId: posCash,
    creditSignEnabled: true, creditSignCap: 10000,
  }), '建 100 元额度员工 C')
  const staffC = await loginV2(A, cRes)

  const checkFlight = async (expectedUsed, expectedLeft) => {
    const row = ok(await get(A, '/bar/staff/list'), '查员工列表').find((x) => x.userId === staffC.userId)
    assert.equal(row.creditInFlight, expectedUsed, `在途已用应为 ${expectedUsed}`)
    assert.equal(row.creditLeft, expectedLeft, `可用剩余应为 ${expectedLeft}`)
  }
  await checkFlight(0, 10000)

  // 第 1 笔签单 ¥60（o0 原单）-> 成功，在途 6000 / 剩 4000
  const tab1 = ok(await post(staffC, '/bar/pay/credit-sign', {
    orderId: o0, creditStaffUserId: staffC.userId, clearTable: true, requestId: rid(),
  }), '员工 C 签第 1 笔 ¥60')
  await checkFlight(6000, 4000)

  // 第 2 笔 ¥60（合计 12000 > 10000）-> 超额拦截 CREDIT_SIGN_CAP_EXCEEDED，在途不变！
  const o2 = await openAndOrder(staffC, prod1, 1) // ¥60
  fail(await post(staffC, '/bar/pay/credit-sign', {
    orderId: o2, creditStaffUserId: staffC.userId, requestId: rid(),
  }), CREDIT_SIGN_CAP_EXCEEDED, '60+60=120 超 100 元上限必须拦截')
  await checkFlight(6000, 4000)

  // 第 3 笔 ¥40（精准压线 6000 + 4000 = 10000）-> 成功，在途 10000 / 剩 0
  const o3 = await openAndOrder(staffC, prod2, 1) // ¥40
  const tab3 = ok(await post(staffC, '/bar/pay/credit-sign', {
    orderId: o3, creditStaffUserId: staffC.userId, clearTable: true, requestId: rid(),
  }), '员工 C 压线签 ¥40')
  await checkFlight(10000, 0)

  // 回款释放：回款 tab1（¥60）-> 在途降为 4000，剩 6000；此时 o2（¥60）立即可以签单成功！
  ok(await post(A, '/bar/pay/credit-repay', { id: tab1, method: 1, requestId: rid() }), '回款 tab1 释放 ¥60')
  await checkFlight(4000, 6000)
  const tab2 = ok(await post(staffC, '/bar/pay/credit-sign', {
    orderId: o2, creditStaffUserId: staffC.userId, clearTable: true, requestId: rid(),
  }), '回款释放后签 o2 ¥60 应成功')
  await checkFlight(10000, 0)

  // 并发回款防重复扣减：6 路并发回款 tab3（¥40）-> 仅 1 路成功，5 路 CREDIT_NOT_UNPAID，在途精准扣 4000 -> 6000
  const repayRs = await Promise.all([1, 2, 3, 4, 5, 6].map(() =>
    post(A, '/bar/pay/credit-repay', { id: tab3, method: 3, requestId: rid() })
  ))
  assert.equal(repayRs.filter((r) => r.code === 0).length, 1, '6 路并发回款仅能成 1 路')
  assert.equal(repayRs.filter((r) => r.code === CREDIT_NOT_UNPAID).length, 5, '其余 5 路报已回款')
  await checkFlight(6000, 4000)

  // 原位全退作废释放额度：全退 o2（¥60）-> 作废 tab2 并精准释放 6000 -> 在途归 0 / 剩 10000
  ok(await post(A, '/bar/pay/refund-all', { orderId: o2, reason: '作废挂账释放额度', requestId: rid() }), '原位全退作废签单')
  await checkFlight(0, 10000)
  // 再次对已作废签单回款 -> CREDIT_NOT_UNPAID 且绝不扣成负数
  fail(await post(A, '/bar/pay/credit-repay', { id: tab2, method: 3, requestId: rid() }), CREDIT_NOT_UNPAID, '作废签单禁回款')
  await checkFlight(0, 10000)

  // 跨店隔离：B 店查不到 A 店员工、回不了 A 店签单
  const bStaffs = ok(await get(B, '/bar/staff/list'), 'B 店员工列表')
  assert.equal(bStaffs.some((x) => x.userId === staffC.userId), false)
  fail(await post(B, '/bar/pay/credit-repay', { id: tab1, method: 3, requestId: rid() }), null, 'B 店禁回款 A 店签单')
})

test('4) #14b 挂账并发悲观锁（6 路不同订单并发撞击 ¥100 上限）：仅 1 笔成功，0 超额穿透，0 死锁，DB 与账本逐分一致', async () => {
  const sfx = Date.now().toString().slice(-5)
  const posCash = await addPosition(A, '并发签单岗', { canShift: true, canCash: true })
  const rRes = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '并发小飞', mobile: '139' + sfx + '201', positionId: posCash,
    creditSignEnabled: true, creditSignCap: 10000, // 上限 ¥100
  }), '建并发签单测试员')
  const racer = await loginV2(A, rRes)

  // 同时开 6 张独立订单，每张点 1 杯 ¥60（6000 分）；任意 2 张合计 12000 > 10000
  const oids = []
  for (let i = 0; i < 6; i++) {
    oids.push(await openAndOrder(racer, prod1, 1))
  }

  // 6 路并发同时发起不同订单的签单挂账请求
  const rs = await Promise.all(oids.map((oid) =>
    post(racer, '/bar/pay/credit-sign', {
      orderId: oid, creditStaffUserId: racer.userId, clearTable: true, requestId: rid(),
    })
  ))
  const okCount = rs.filter((r) => r.code === 0).length
  const capCount = rs.filter((r) => r.code === CREDIT_SIGN_CAP_EXCEEDED).length
  assert.equal(okCount, 1, `6 路并发签 ¥60 撞 ¥100 上限只允许成功 1 笔，实得 ${okCount}，返回码：${rs.map((r) => r.code).join(',')}`)
  assert.equal(capCount, 5, `其余 5 路必须报超额拦截(${CREDIT_SIGN_CAP_EXCEEDED})，实得 ${capCount}，返回码：${rs.map((r) => r.code).join(',')}`)

  // 核对数据库原子计数 credit_in_flight 与 bar_credit_tab 未回款总额 100% 逐分一致
  const dbInFlight = Number(sql(`select credit_in_flight from bar_staff where tenant_id = ${A.tenantId} and user_id = ${racer.userId} and deleted = 0`)[0])
  const dbUnpaidSum = Number(sql(`select coalesce(sum(amount), 0) from bar_credit_tab where tenant_id = ${A.tenantId} and signed_by = ${racer.userId} and status = 0 and deleted = 0`)[0])
  assert.equal(dbInFlight, 6000, 'bar_staff.credit_in_flight 必须严格等于 6000')
  assert.equal(dbUnpaidSum, 6000, 'bar_credit_tab 未回款总额必须严格等于 6000')
})

test('5) Helium 红队回归：全入口防越权（status/老update/batch-gift-cap/op-log）、非法负 ID 与边界、repay vs refundAll 竞态、并发改提成+绑出品部门零死锁、fail-closed 损坏 JSON', async () => {
  const sfx = Date.now().toString().slice(-5)

  // 1) 非法参数与边界拦截（P2-1 & P2-5）：负/零 productId 绝不静默清空出品部门，负/零 categoryId 绝不静默变全部分类
  const deptKeep = ok(await post(A, '/bar/output-dept/create', { name: '校验部门' + sfx }), '建校验出品部门')
  assert.equal(ok(await post(A, '/bar/output-dept/bind-products', { id: deptKeep, productIds: [prod1] }), '先绑 prod1'), 1)
  fail(await post(A, '/bar/output-dept/bind-products', { id: deptKeep, productIds: [-1], replace: true }), null, '负商品 ID 必拦且不得清空已绑商品')
  fail(await post(A, '/bar/output-dept/bind-products', { id: deptKeep, productIds: [0], replace: true }), null, '零商品 ID 必拦')
  assert.equal(ok(await get(A, '/bar/product/get', { id: prod1 }), 'prod1 归属未被误清').outputDeptId, deptKeep)
  // /bar/product/page 回传 outputDeptId 与 outputDeptName
  const pageRow = ok(await get(A, '/bar/product/page', { pageNo: 1, pageSize: 50 }), '分页查商品').list.find((x) => x.id === prod1)
  assert.equal(pageRow.outputDeptId, deptKeep)
  assert.equal(pageRow.outputDeptName, '校验部门' + sfx)

  const posMgr2 = await addPosition(A, '校验店长' + sfx.slice(-2), {
    canVoid: true, canGift: true, canRefund: true, canShift: true, canSeeSales: true, canAdmin: true,
  })
  const posSub2 = await addPosition(A, '校验店员' + sfx.slice(-2), { canGift: true, canSeeSales: true })

  // creditSignCap 边界（0、-1、超过 100 万）与非法 categoryId（-1、0）必拦
  for (const badCap of [0, -100, 100000001]) {
    fail(await post(A, '/bar/staff/create-v2', {
      nickname: '边界额', mobile: '135' + sfx + '001', positionId: posSub2,
      creditSignEnabled: true, creditSignCap: badCap,
    }), null, `非法挂账额度 ${badCap} 必拦`)
  }
  fail(await post(A, '/bar/staff/create-v2', {
    nickname: '负分类', mobile: '135' + sfx + '002', positionId: posSub2, viewCategoryIds: [-1],
  }), null, '负分类 ID 必拦')
  fail(await post(A, '/bar/staff/create-v2', {
    nickname: '零分类', mobile: '135' + sfx + '003', positionId: posSub2, viewCategoryIds: [0],
  }), null, '零分类 ID 必拦')

  // 2) 受限店长调 status / 老 update / batch-gift-cap / op-log 操作越权同事全拦
  const m2Res = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '受限主管2', mobile: '135' + sfx + '010', positionId: posMgr2,
    viewCategoryIds: [cat1], creditSignEnabled: true, creditSignCap: 10000,
  }), '建受限主管2')
  const mgr2 = await loginV2(A, m2Res)
  const hiRes = ok(await post(A, '/bar/staff/create-v2', {
    nickname: '宽权同事', mobile: '135' + sfx + '011', positionId: posSub2,
    viewCategoryIds: [cat1, cat2], creditSignEnabled: true, creditSignCap: 50000,
  }), '建宽权同事')
  fail(await post(mgr2, '/bar/staff/status', { userId: hiRes.userId, status: 1 }), STAFF_ABOVE_ME, '受限主管禁停用宽权同事')
  fail(await post(mgr2, '/bar/staff/update', {
    userId: hiRes.userId, nickname: '偷改', mobile: '', positionId: posSub2,
  }), STAFF_ABOVE_ME, '受限主管禁走老 update 改宽权同事')
  fail(await post(mgr2, '/bar/staff/batch-gift-cap', {
    userIds: [hiRes.userId], monthlyGiftCap: 1000, followPosition: false,
  }), STAFF_ABOVE_ME, '受限主管禁批量改宽权同事月赠额')
  fail(await get(mgr2, '/bar/staff/op-log', { operatorId: hiRes.userId }), STAFF_ABOVE_ME, '受限主管禁查宽权同事操作日志')

  // 3) repayCredit vs refundAll 同单并发竞态：双方必有一方成、另一方失败，credit_in_flight 精准释放 1 次且不为负
  const oidRace = await openAndOrder(mgr2, prod1, 1) // ¥60
  const tabRace = ok(await post(mgr2, '/bar/pay/credit-sign', {
    orderId: oidRace, creditStaffUserId: mgr2.userId, clearTable: true, requestId: rid(),
  }), '签竞态单 ¥60')
  assert.equal(ok(await get(A, '/bar/staff/list'), '查在途').find((x) => x.userId === mgr2.userId).creditInFlight, 6000)
  const [rRepay, rRefund] = await Promise.all([
    post(A, '/bar/pay/credit-repay', { id: tabRace, method: 3, requestId: rid() }),
    post(A, '/bar/pay/refund-all', { orderId: oidRace, reason: '并发全退', requestId: rid() }),
  ])
  // 可能两种合法串行结果：
  // A) refundAll 先执行（退 0 元并作废签单，释放 6000），随后 repay 报 CREDIT_NOT_UNPAID
  // B) repay 先执行（回款 6000 并释放 6000），随后 refundAll 退回 6000 现金（creditAmount 已为 0，不再重复释放）
  assert.ok(rRefund.code === 0 || rRepay.code === 0, 'repay 与 refundAll 竞态至少一方成功')
  const afterRaceFlight = Number(sql(`select credit_in_flight from bar_staff where tenant_id = ${A.tenantId} and user_id = ${mgr2.userId} and deleted = 0`)[0])
  assert.equal(afterRaceFlight, 0, 'repay vs refundAll 并发竞态后在途必须精准归 0，绝不重复扣减')

  // 4) Helium P1-1 回归：updateProduct(commissionMode) + batchUpdateProducts + output-dept/bind-products 并发零死锁
  ok(await post(A, '/bar/perf/rule-save', { rateBp: 500, products: [] }), '初始化提成规则以测并发改单品提成')
  const deptOther = ok(await post(A, '/bar/output-dept/create', { name: '并发压测部门' + sfx }), '建并发压测部门')
  const prodRaceRs = await Promise.all([
    put(A, '/bar/product/update', { id: prod1, categoryId: cat1, name: '山崎12年', price: 6000, commissionMode: 1, commissionAmount: 300 }),
    post(A, '/bar/output-dept/bind-products', { id: deptOther, productIds: [prod1, prod2] }),
    post(A, '/bar/product/batch-update', { productIds: [prod1, prod2], commissionMode: 1, commissionAmount: 400 }),
    post(A, '/bar/output-dept/bind-products', { id: deptKeep, productIds: [prod1] }),
  ])
  for (const pr of prodRaceRs) {
    assert.equal(pr.code, 0, `锁序统一后并发改提成与绑出品部门不应失败：${pr.code} ${pr.msg}`)
  }

  // 5) Helium P2-5 fail-closed 验证：人工损坏 view_category_ids JSON 时绝不降级成 null（全放行）
  sql(`update bar_staff set view_category_ids = '[broken-json' where tenant_id = ${A.tenantId} and user_id = ${mgr2.userId} and deleted = 0`)
  const brokenMe = ok(await get(mgr2, '/bar/shop/me'), '损坏 JSON 后查 /me')
  assert.deepEqual(brokenMe.perms.viewCategoryIds, [-1], '损坏 JSON 必须 fail-closed 返回哨兵 [-1]，绝不放行全部分类')
  fail(await post(mgr2, '/bar/staff/create-v2', {
    nickname: '损坏期间建号', mobile: '135' + sfx + '099', positionId: posSub2, viewCategoryIds: [cat1],
  }), PERM_GRANT_SWITCH, '损坏 JSON fail-closed 期间严禁授予任何分类权限')
})
