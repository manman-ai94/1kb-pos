// v1.5.0 Slice 6 · #14 分类图标图片 + #15 分类商品 4 种布局模式（零改表，复用 SQL 143，L2 UI 与目录体验片）
// 覆盖：
//   1) displayMode 1..4 读写与默认值 1、越界拦截（0/5/-1）、更新省略保留、拖拽 reorder 不冲掉 iconUrl / displayMode
//   2) 复用 POST /bar/product/photo-upload 上传分类图标 + iconPhotoId 事务挂靠 + 未挂靠 404 / 挂靠后免登录 200 + 防重复挂靠 + 更换/清空（clearIcon & 空串）+ 仅 category 白名单权限员工可传图
//   3) iconUrl 协议与域名强白名单（放行本站已挂靠/static/demo/自有 HTTPS，硬拒 javascript:/data:/vbscript:/file:/http://协议相对/非法外链/子域伪造/userinfo/路径穿越/伪造 /bar/photo/ / 串用他类图 / XSS 字符 / 超长 >512）
//   4) 客人扫码端 GET /bar/guest/menu 透传 categories[].iconUrl & displayMode（1..4）+ allowQrOrder=false 隔离 + 客人端免登录拉取图标 200 + 双店隔离
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { BASE, call, createShops, addPosition, addStaff, barLogin, TINY_JPG, viewPhoto } from './lib.mjs'

const ok = (r, what) => { assert.equal(r.code, 0, `${what}失败：${r.code} ${r.msg}`); return r.data }
const fail = (r, what) => { assert.notEqual(r.code, 0, `${what}应当失败但返回了成功：${JSON.stringify(r)}`) }
const post = (who, path, body) => call('POST', path, { ...who, body })
const put = (who, path, body) => call('PUT', path, { ...who, body })
const get = (who, path, query) => call('GET', path, { ...who, query })

async function uploadProductPhoto(who, bytes, name = 'cat-icon.jpg', type = 'image/jpeg') {
  const form = new FormData()
  form.append('file', new Blob([bytes], { type }), name)
  const headers = {}
  if (who && who.token) headers.Authorization = 'Bearer ' + who.token
  if (who && who.tenantId != null) headers['tenant-id'] = String(who.tenantId)
  const res = await fetch(BASE + '/bar/product/photo-upload', { method: 'POST', headers, body: form })
  return res.json().catch(() => ({ code: -1, msg: '非 JSON 响应 HTTP ' + res.status }))
}

let ctx, A, B
let qrA1, qrB1
let catOnlyStaff, goodsOnlyStaff, noPermStaff

before(async () => {
  ctx = await createShops(['A', 'B'], 'v150S6分类')
  ;({ A, B } = ctx.shops)
  A.userId = (await barLogin(A.username, A.password)).userId
  B.userId = (await barLogin(B.username, B.password)).userId

  const areaA = ok(await post(A, '/bar/area/create', { name: '大厅', sort: 10 }), 'A建区')
  const tA1 = ok(await post(A, '/bar/table/create', { areaId: areaA, no: 'S6A1', seats: 4, minSpend: 0 }), 'A建桌')
  qrA1 = ok(await get(A, '/bar/table/list'), 'A查桌').find((t) => t.id === tA1)?.qrToken
  assert.ok(qrA1, 'A桌应有 qrToken')

  const areaB = ok(await post(B, '/bar/area/create', { name: '大厅', sort: 10 }), 'B建区')
  const tB1 = ok(await post(B, '/bar/table/create', { areaId: areaB, no: 'S6B1', seats: 4, minSpend: 0 }), 'B建桌')
  qrB1 = ok(await get(B, '/bar/table/list'), 'B查桌').find((t) => t.id === tB1)?.qrToken
  assert.ok(qrB1, 'B桌应有 qrToken')

  // 仅勾选工作台 category 白名单（不含 goods）的员工、仅 goods 白名单员工 & 无分类权限员工
  const posCatOnly = await addPosition(A, '分类专员', {
    canAdmin: true,
    extPerms: { workbenchModules: ['category'] },
  })
  catOnlyStaff = await addStaff(A, '仅分类员', {}, posCatOnly)

  const posGoodsOnly = await addPosition(A, '商品专员', {
    canAdmin: true,
    extPerms: { workbenchModules: ['goods'] },
  })
  goodsOnlyStaff = await addStaff(A, '仅商品员', {}, posGoodsOnly)

  const posNone = await addPosition(A, '普通服务员', {
    canAdmin: false,
    extPerms: { workbenchModules: ['soldout'] },
  })
  noPermStaff = await addStaff(A, '无权店员', {}, posNone)
})

after(async () => {
  if (ctx) await ctx.cleanup()
})

test('1. 分类展示模式 displayMode（1..4）默认值、读写、越界拦截与 reorder 持久化保护', async () => {
  // 默认不传 displayMode → 1（小图），iconUrl → null
  const cDef = ok(await post(A, '/bar/category/create', { name: '默认小图类', sort: 10 }), '建默认分类')
  const cLarge = ok(await post(A, '/bar/category/create', { name: '商品大图类', sort: 20, displayMode: 2 }), '建大图分类')
  const cTwo = ok(await post(A, '/bar/category/create', { name: '两列图类', sort: 30, displayMode: 3 }), '建两列图分类')
  const cNoImg = ok(await post(A, '/bar/category/create', { name: '无图列表类', sort: 40, displayMode: 4 }), '建无图分类')

  // 越界 displayMode 必须拦截
  fail(await post(A, '/bar/category/create', { name: '越界0', displayMode: 0 }), 'create displayMode=0')
  fail(await post(A, '/bar/category/create', { name: '越界5', displayMode: 5 }), 'create displayMode=5')
  fail(await post(A, '/bar/category/create', { name: '越界负', displayMode: -1 }), 'create displayMode=-1')
  fail(await put(A, '/bar/category/update', { id: cDef, name: '默认小图类', displayMode: 0 }), 'update displayMode=0')
  fail(await put(A, '/bar/category/update', { id: cDef, name: '默认小图类', displayMode: 9 }), 'update displayMode=9')

  const list1 = ok(await get(A, '/bar/category/list'), '查分类列表1')
  const byId1 = Object.fromEntries(list1.map((c) => [c.id, c]))
  assert.equal(byId1[cDef].displayMode, 1, '默认应为 1=小图')
  assert.equal(byId1[cDef].iconUrl ?? null, null, '默认 iconUrl 应为空')
  assert.equal(byId1[cLarge].displayMode, 2, '应为 2=商品大图')
  assert.equal(byId1[cTwo].displayMode, 3, '应为 3=两列图')
  assert.equal(byId1[cNoImg].displayMode, 4, '应为 4=无图')

  // 更新只改名称不传 displayMode，保留原值；显式改 displayMode 立即生效
  ok(await put(A, '/bar/category/update', { id: cLarge, name: '商品大图类改名' }), '改名省略displayMode')
  let rowLarge = ok(await get(A, '/bar/category/list'), '查改名后').find((c) => c.id === cLarge)
  assert.equal(rowLarge.displayMode, 2, '省略 displayMode 时必须保留原值 2')

  ok(await put(A, '/bar/category/update', { id: cLarge, name: '商品大图类改名', displayMode: 3, iconUrl: '/static/cat-big.png' }), '切换为模式3并设相对图标')
  rowLarge = ok(await get(A, '/bar/category/list'), '查切换后').find((c) => c.id === cLarge)
  assert.equal(rowLarge.displayMode, 3, '应切换为 3=两列图')
  assert.equal(rowLarge.iconUrl, '/static/cat-big.png', '应保存相对路径图标')

  // 拖拽 reorder 不得冲掉 iconUrl 与 displayMode（防 FieldStrategy.ALWAYS 误伤）
  ok(await post(A, '/bar/category/reorder', [cNoImg, cLarge, cTwo, cDef]), '重排分类')
  const list2 = ok(await get(A, '/bar/category/list'), '查重排后')
  const byId2 = Object.fromEntries(list2.map((c) => [c.id, c]))
  assert.equal(byId2[cLarge].iconUrl, '/static/cat-big.png', 'reorder 后 iconUrl 不得丢失')
  assert.equal(byId2[cLarge].displayMode, 3, 'reorder 后 displayMode 不得丢失')
  assert.equal(byId2[cNoImg].displayMode, 4, 'reorder 后模式 4 不得丢失')
})

test('2. 复用 /bar/product/photo-upload 上传挂靠、更换、清空及分类白名单权限校验', async () => {
  // 无权店员不可上传商品/分类图；仅 goods 权限员工可传图但不能改分类
  fail(await uploadProductPhoto(noPermStaff, TINY_JPG), '无权店员传图应被拒')
  const upGoodsOnly = ok(await uploadProductPhoto(goodsOnlyStaff, TINY_JPG, 'goods-only.jpg'), '仅 goods 员工允许上传商品图')
  assert.ok(upGoodsOnly.id > 0)

  // 仅 category 白名单员工（无 goods）可以上传图标并新建分类
  const upCatStaff = ok(await uploadProductPhoto(catOnlyStaff, TINY_JPG, 'icon-staff.jpg'), '仅分类权限员工上传图标')
  assert.ok(upCatStaff.id > 0 && upCatStaff.url.startsWith('/bar/photo/view?id='), '上传应返回 id 与相对 url')
  // 未挂靠前免登录访问必须 404（防图床滥用）
  assert.equal((await viewPhoto(upCatStaff.url)).status, 404, '未挂靠前看图必须 404')

  // 同店不同员工不可抢挂他人未挂靠的 iconPhotoId（防 uploaded_by 劫持）
  fail(await post(A, '/bar/category/create', {
    name: '劫持他人未挂靠图',
    iconPhotoId: upCatStaff.id,
  }), '店主不可抢挂他人员工未挂靠的 photoId')

  const cUp = ok(await post(catOnlyStaff, '/bar/category/create', {
    name: '上传图标类',
    displayMode: 2,
    iconPhotoId: upCatStaff.id,
  }), '用 iconPhotoId 创建分类')

  // 仅 goods 权限员工不可修改分类（BarCategoryController.update 仅放行 category）
  fail(await put(goodsOnlyStaff, '/bar/category/update', { id: cUp, name: '商品员越权改分类' }), '仅 goods 员工修改分类应被拒')

  const row1 = ok(await get(A, '/bar/category/list'), '查上传后分类').find((c) => c.id === cUp)
  assert.equal(row1.iconUrl, upCatStaff.url, '创建后 iconUrl 应为已挂靠的 /bar/photo/view 地址')
  assert.equal(row1.displayMode, 2)

  // 挂靠后免登录拉图必须 HTTP 200 且字节完全一致
  const viewed1 = await viewPhoto(row1.iconUrl)
  assert.equal(viewed1.status, 200, '挂靠后免登录拉图应 200')
  assert.deepEqual(viewed1.bytes, TINY_JPG, '拉回的图片字节应与上传一致')

  // 弱网重试幂等：同分类用已挂靠到自身的 iconPhotoId 再次 update 放行
  ok(await put(catOnlyStaff, '/bar/category/update', { id: cUp, name: '上传图标类', displayMode: 2, iconPhotoId: upCatStaff.id }), '同分类弱网重试已挂靠 iconPhotoId 应幂等放行')

  // 同一 photoId 不允许二次挂靠到其他分类
  fail(await post(catOnlyStaff, '/bar/category/create', {
    name: '重复挂靠类',
    iconPhotoId: upCatStaff.id,
  }), '同一 photoId 二次挂靠应被拒')

  // iconPhotoId 与非法 iconUrl 同传时不得静默忽略恶意入参
  const upComboBad = ok(await uploadProductPhoto(A, TINY_JPG, 'combo-bad.jpg'), '上传待测图')
  fail(await post(A, '/bar/category/create', {
    name: '同传非法url建类',
    iconPhotoId: upComboBad.id,
    iconUrl: 'javascript:alert(1)',
  }), 'create 同传 iconPhotoId 与非法 iconUrl 应被拒')
  fail(await put(A, '/bar/category/update', {
    id: cUp,
    name: '上传图标类',
    iconPhotoId: upComboBad.id,
    iconUrl: 'https://evil.example.com/x.png',
  }), 'update 同传 iconPhotoId 与非法 iconUrl 应被拒')

  // 编辑分类时省略 iconUrl 保留原图；原样回传本分类已有 /bar/photo/view 放行
  ok(await put(catOnlyStaff, '/bar/category/update', { id: cUp, name: '上传图标类2', displayMode: 1 }), '省略 iconUrl 保留原图')
  let row2 = ok(await get(A, '/bar/category/list'), '查保留原图').find((c) => c.id === cUp)
  assert.equal(row2.iconUrl, upCatStaff.url, '省略 iconUrl 不得清掉原图')
  assert.equal(row2.displayMode, 1)

  ok(await put(catOnlyStaff, '/bar/category/update', { id: cUp, name: '上传图标类2', iconUrl: upCatStaff.url, displayMode: 3 }), '原样回传本分类已挂靠图')
  row2 = ok(await get(A, '/bar/category/list'), '查原样回传').find((c) => c.id === cUp)
  assert.equal(row2.iconUrl, upCatStaff.url)
  assert.equal(row2.displayMode, 3)

  // 更换新图标
  const up2 = ok(await uploadProductPhoto(A, TINY_JPG, 'icon-new.jpg'), '店主上传新图标')
  // 同时传 iconPhotoId 与 clearIcon=true 必须拒绝
  fail(await put(A, '/bar/category/update', { id: cUp, name: '上传图标类2', iconPhotoId: up2.id, clearIcon: true }), '同时上传与清空应被拒')
  ok(await put(A, '/bar/category/update', { id: cUp, name: '上传图标类2', iconPhotoId: up2.id }), '更换新图标')
  const row3 = ok(await get(A, '/bar/category/list'), '查更换后').find((c) => c.id === cUp)
  assert.equal(row3.iconUrl, up2.url, '更换后应切换为新图标地址')
  assert.equal((await viewPhoto(row3.iconUrl)).status, 200, '新图标免登录访问应 200')

  // 方式 A：clearIcon=true 清空图标
  ok(await put(A, '/bar/category/update', { id: cUp, name: '上传图标类2', clearIcon: true }), 'clearIcon 清空图标')
  const row4 = ok(await get(A, '/bar/category/list'), '查 clearIcon 后').find((c) => c.id === cUp)
  assert.equal(row4.iconUrl ?? null, null, 'clearIcon 后库中 iconUrl 必须置空')

  // 方式 B：传空串 iconUrl='' 清空图标
  ok(await put(A, '/bar/category/update', { id: cUp, name: '上传图标类2', iconUrl: 'https://pos.1kb2027.com/assets/cat-a.png' }), '先设自有 HTTPS')
  assert.equal(ok(await get(A, '/bar/category/list'), '查 HTTPS').find((c) => c.id === cUp).iconUrl, 'https://pos.1kb2027.com/assets/cat-a.png')
  ok(await put(A, '/bar/category/update', { id: cUp, name: '上传图标类2', iconUrl: '' }), '空串清空图标')
  assert.equal(ok(await get(A, '/bar/category/list'), '查空串清空后').find((c) => c.id === cUp).iconUrl ?? null, null, '传空串 iconUrl 后必须置空')
})

test('3. iconUrl 协议与自有域名强白名单校验（防 XSS / 非法外链 / 伪造 / 穿越 / 跨店串图）', async () => {
  // 合法相对路径与自有 HTTPS 放行
  const cOk1 = ok(await post(A, '/bar/category/create', { name: '白名单静态', iconUrl: '/static/icons/gin.png', displayMode: 1 }), '放行 /static/')
  const cOk2 = ok(await post(A, '/bar/category/create', { name: '白名单演示', iconUrl: '/demo/cocktail.jpg', displayMode: 2 }), '放行 /demo/')
  const cOk3 = ok(await post(A, '/bar/category/create', { name: '白名单自有域名', iconUrl: 'https://pos.1kb2027.com/img/cat-1.webp', displayMode: 3 }), '放行 pos.1kb2027.com')
  const cOk4 = ok(await post(A, '/bar/category/create', { name: '白名单根域', iconUrl: 'https://1kb2027.com/icon.png', displayMode: 4 }), '放行 1kb2027.com')

  const okMap = Object.fromEntries(ok(await get(A, '/bar/category/list'), '查合法白名单').map((c) => [c.id, c]))
  assert.equal(okMap[cOk1].iconUrl, '/static/icons/gin.png')
  assert.equal(okMap[cOk2].iconUrl, '/demo/cocktail.jpg')
  assert.equal(okMap[cOk3].iconUrl, 'https://pos.1kb2027.com/img/cat-1.webp')
  assert.equal(okMap[cOk4].iconUrl, 'https://1kb2027.com/icon.png')

  // 各类非法/危险 URL 必须全部拦截
  const badUrls = [
    'javascript:alert(1)',
    'JaVaScRiPt:alert(document.cookie)',
    'data:image/svg+xml,<svg onload=alert(1)>',
    'data:image/png;base64,AAAA',
    'vbscript:msgbox(1)',
    'file:///etc/passwd',
    'http://pos.1kb2027.com/a.png',
    '//pos.1kb2027.com/a.png',
    'https://evil.example.com/tracker.png',
    'https://1kb2027.com.evil.com/spoof.png',
    'https://pos.1kb2027.com@evil.com/spoof.png',
    'https://pos.1kb2027.com/a/../secret.png',
    'https://pos.1kb2027.com:8443/a.png',
    'https://pos.1kb2027.com/admin-api/bar/photo/view?id=1&k=00000000000000000000000000000000',
    'https://1kb2027.com/bar/photo/view?id=1&k=00000000000000000000000000000000',
    'https://pos.1kb2027.com/a%2fb.png',
    'https://pos.1kb2027.com/%252e%252e/secret.png',
    'https://pos.1kb2027.com/a\\b.png',
    'https://pos.1kb2027.com/a`b.png',
    'https://pos.1kb2027.com/a\nb.png',
    '/static/a//b.png',
    '/static/../etc/passwd',
    '/demo/%2e%2e/secret.png',
    '/admin-api/bar/order/list',
    '/bar/photo/view?id=999999&k=00000000000000000000000000000000',
    'https://pos.1kb2027.com/a.png" onclick="alert(1)',
    'https://pos.1kb2027.com/a.png<script>',
    'https://pos.1kb2027.com/' + 'a'.repeat(500) + '.png',
  ]
  for (let i = 0; i < badUrls.length; i++) {
    const u = badUrls[i]
    fail(await post(A, '/bar/category/create', { name: `非法create_${i}`, iconUrl: u }), `create 应拦截 ${u}`)
    fail(await put(A, '/bar/category/update', { id: cOk1, name: '白名单静态', iconUrl: u }), `update 应拦截 ${u}`)
  }

  // 跨分类借用其他分类已挂靠 /bar/photo/view 地址被拒（create + update）
  const upA = ok(await uploadProductPhoto(A, TINY_JPG, 'cat-own.jpg'), 'A传图')
  const cOwn = ok(await post(A, '/bar/category/create', { name: '自有挂靠类', iconPhotoId: upA.id }), 'A建挂靠类')
  const ownUrl = ok(await get(A, '/bar/category/list'), '查自有挂靠类').find((c) => c.id === cOwn).iconUrl
  fail(await post(A, '/bar/category/create', { name: '借用他类图建类', iconUrl: ownUrl }), 'create 禁止借用他类 /bar/photo/')
  fail(await put(A, '/bar/category/update', { id: cOk1, name: '白名单静态', iconUrl: ownUrl }), 'update 禁止借用他类 /bar/photo/')
  fail(await put(A, '/bar/category/update', { id: cOk1, name: '白名单静态', iconUrl: 'https://pos.1kb2027.com' + ownUrl }), '禁止用自有 HTTPS 绝对路径绕过 /bar/photo/ 借图检查')

  // 双店隔离：B 店上传的 photoId 不能挂靠到 A 店分类（create + update）；B 店分类图标不能串用进 A 店
  const upB = ok(await uploadProductPhoto(B, TINY_JPG, 'b-icon.jpg'), 'B传图')
  fail(await post(A, '/bar/category/create', { name: '跨店窃图类', iconPhotoId: upB.id }), 'A店 create 不能挂靠B店的 photoId')
  fail(await put(A, '/bar/category/update', { id: cOk1, name: '白名单静态', iconPhotoId: upB.id }), 'A店 update 不能挂靠B店的 photoId')
  const cB = ok(await post(B, '/bar/category/create', { name: 'B店专属类', iconPhotoId: upB.id, displayMode: 2 }), 'B店自建带图分类')
  const bRow = ok(await get(B, '/bar/category/list'), 'B查分类').find((c) => c.id === cB)
  assert.ok(bRow && bRow.iconUrl === upB.url && bRow.displayMode === 2, 'B店分类应正常保存')
  fail(await post(A, '/bar/category/create', { name: '跨店窃图URL建类', iconUrl: bRow.iconUrl }), 'A店 create 不能手工引用B店的 /bar/photo/ 地址')
  fail(await put(A, '/bar/category/update', { id: cOk1, name: '白名单静态', iconUrl: bRow.iconUrl }), 'A店 update 不能手工引用B店的 /bar/photo/ 地址')
})

test('4. 客人扫码端 GET /bar/guest/menu 透传分类图标与 4 种布局模式 + 双店与扫码开关隔离', async () => {
  const upG1 = ok(await uploadProductPhoto(A, TINY_JPG, 'guest-cat-1.jpg'), '上传客人端测试分类图')
  const cG1 = ok(await post(A, '/bar/category/create', {
    name: '客端小图',
    sort: 1,
    displayMode: 1,
    iconPhotoId: upG1.id,
    allowSale: true,
    allowQrOrder: true,
  }), '建客端小图分类')
  const cG2 = ok(await post(A, '/bar/category/create', {
    name: '客端大图',
    sort: 2,
    displayMode: 2,
    iconUrl: 'https://pos.1kb2027.com/assets/big.png',
    allowSale: true,
    allowQrOrder: true,
  }), '建客端大图分类')
  const cG3 = ok(await post(A, '/bar/category/create', {
    name: '客端两列',
    sort: 3,
    displayMode: 3,
    iconUrl: '/static/cat-grid.png',
    allowSale: true,
    allowQrOrder: true,
  }), '建客端两列分类')
  const cG4 = ok(await post(A, '/bar/category/create', {
    name: '客端无图',
    sort: 4,
    displayMode: 4,
    allowSale: true,
    allowQrOrder: true,
  }), '建客端无图分类')
  const cHidden = ok(await post(A, '/bar/category/create', {
    name: '客端隐藏类',
    sort: 5,
    displayMode: 2,
    iconUrl: '/static/hidden.png',
    allowSale: true,
    allowQrOrder: false,
  }), '建客端隐藏分类')
  const cNoSale = ok(await post(A, '/bar/category/create', {
    name: '禁售分类',
    sort: 6,
    displayMode: 3,
    iconUrl: '/static/nosale.png',
    allowSale: false,
    allowQrOrder: true,
  }), '建禁售分类')

  // 各可见分类与隐藏分类分别挂载商品，验证商品图透传及隐藏/禁售分类下的商品一并剔除
  const upProd = ok(await uploadProductPhoto(A, TINY_JPG, 'prod-1.jpg'), '上传商品图')
  const pId = ok(await post(A, '/bar/product/create', {
    categoryId: cG1,
    name: '桂花金汤力',
    price: 7800,
    photoIds: [upProd.id],
  }), '建模式1商品')
  const pId2 = ok(await post(A, '/bar/product/create', { categoryId: cG2, name: '麦卡伦18年', price: 188000 }), '建模式2商品')
  const pId3 = ok(await post(A, '/bar/product/create', { categoryId: cG3, name: '精酿IPA', price: 5800 }), '建模式3商品')
  const pId4 = ok(await post(A, '/bar/product/create', { categoryId: cG4, name: '黑松露薯条', price: 4800 }), '建模式4商品')
  const pHidden = ok(await post(A, '/bar/product/create', { categoryId: cHidden, name: '隐藏类商品', price: 9900 }), '建隐藏类商品')
  const pNoSale = ok(await post(A, '/bar/product/create', { categoryId: cNoSale, name: '禁售类商品', price: 9900 }), '建禁售类商品')

  const gMenuA = ok(await get({}, '/bar/guest/menu', { t: qrA1 }), 'A店客人查菜单')
  const gCatsById = Object.fromEntries((gMenuA.categories || []).map((c) => [c.id, c]))
  const gProdIds = new Set((gMenuA.products || []).map((p) => p.id))

  assert.equal(gCatsById[cG1]?.displayMode, 1, '客人端应透传 displayMode=1')
  assert.equal(gCatsById[cG1]?.iconUrl, upG1.url, '客人端应透传上传的分类 iconUrl')
  assert.equal((await viewPhoto(gCatsById[cG1].iconUrl)).status, 200, '客人端拿到的分类图标应可直接免登录加载')

  assert.equal(gCatsById[cG2]?.displayMode, 2, '客人端应透传 displayMode=2')
  assert.equal(gCatsById[cG2]?.iconUrl, 'https://pos.1kb2027.com/assets/big.png')

  assert.equal(gCatsById[cG3]?.displayMode, 3, '客人端应透传 displayMode=3')
  assert.equal(gCatsById[cG3]?.iconUrl, '/static/cat-grid.png')

  assert.equal(gCatsById[cG4]?.displayMode, 4, '客人端应透传 displayMode=4')
  assert.equal(gCatsById[cG4]?.iconUrl ?? null, null)

  assert.equal(gCatsById[cHidden], undefined, 'allowQrOrder=false 的分类不得出现在客人端菜单中')
  assert.equal(gCatsById[cNoSale], undefined, 'allowSale=false 的分类不得出现在客人端菜单中')
  assert.ok(!gProdIds.has(pHidden), 'allowQrOrder=false 分类下的商品不得泄露给客人端')
  assert.ok(!gProdIds.has(pNoSale), 'allowSale=false 分类下的商品不得泄露给客人端')
  assert.ok(gProdIds.has(pId) && gProdIds.has(pId2) && gProdIds.has(pId3) && gProdIds.has(pId4), '4 个可见分类商品均应正常透传')

  const gProd = (gMenuA.products || []).find((p) => p.id === pId)
  assert.ok(gProd && gProd.picUrl && gProd.picUrl.startsWith('/bar/photo/view?id='), '客人端商品应透传 picUrl')

  // 双店隔离：B 店客人端绝不能看到 A 店分类
  const gMenuB = ok(await get({}, '/bar/guest/menu', { t: qrB1 }), 'B店客人查菜单')
  const bCatIds = new Set((gMenuB.categories || []).map((c) => c.id))
  assert.ok(!bCatIds.has(cG1) && !bCatIds.has(cG2) && !bCatIds.has(cG3) && !bCatIds.has(cG4), 'B店客人端绝不可泄露A店分类')
})
