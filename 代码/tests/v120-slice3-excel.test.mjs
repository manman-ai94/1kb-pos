// 1.2.0 Slice 3：Apache Fesod 流式 Excel 迁店导表（酒单多SKU/老店会员MIGRATION_INIT不污染6万免单/存酒0.5支精度）、
// 公式注入防护、四大财务导出、跨店隔离、权限控制与冻结态读写守卫全量自动化测试
import { test, before, after } from 'node:test'
import assert from 'node:assert/strict'
import { deflateRawSync, inflateRawSync } from 'node:zlib'
import { BASE, addStaff, call, createShops, rid, setModules, sql } from './lib.mjs'

let ctx
let waiter
let adminStaff

/** 极简零依赖合规 .xlsx 生成器（单工作表，供测试上传真实 .xlsx 文件给 Apache Fesod 解析） */
function buildXlsx(rows) {
  const esc = (s) => String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;')
  const colName = (idx) => {
    let n = idx + 1, s = ''
    while (n > 0) { s = String.fromCharCode(65 + ((n - 1) % 26)) + s; n = Math.floor((n - 1) / 26) }
    return s
  }
  const sheetRowsXml = rows.map((row, rIdx) => {
    const cells = row.map((val, cIdx) => {
      const ref = `${colName(cIdx)}${rIdx + 1}`
      return `<c r="${ref}" t="inlineStr"><is><t>${esc(val)}</t></is></c>`
    }).join('')
    return `<row r="${rIdx + 1}">${cells}</row>`
  }).join('')

  const files = {
    '[Content_Types].xml':
      '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
      '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">' +
      '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>' +
      '<Default Extension="xml" ContentType="application/xml"/>' +
      '<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>' +
      '<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>' +
      '</Types>',
    '_rels/.rels':
      '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
      '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' +
      '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>' +
      '</Relationships>',
    'xl/workbook.xml':
      '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
      '<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">' +
      '<sheets><sheet name="Sheet1" sheetId="1" r:id="rId1"/></sheets></workbook>',
    'xl/_rels/workbook.xml.rels':
      '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
      '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' +
      '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>' +
      '</Relationships>',
    'xl/worksheets/sheet1.xml':
      '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>' +
      `<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>${sheetRowsXml}</sheetData></worksheet>`
  }
  return buildZip(files)
}

function crc32(buf) {
  let c = 0xffffffff
  for (let i = 0; i < buf.length; i++) {
    c ^= buf[i]
    for (let k = 0; k < 8; k++) c = (c >>> 1) ^ (0xedb88320 & -(c & 1))
  }
  return (c ^ 0xffffffff) >>> 0
}

function buildZip(fileMap) {
  const localParts = []
  const centralParts = []
  let offset = 0
  for (const [name, content] of Object.entries(fileMap)) {
    const nameBuf = Buffer.from(name, 'utf8')
    const dataBuf = Buffer.from(content, 'utf8')
    const compBuf = deflateRawSync(dataBuf)
    const crc = crc32(dataBuf)

    const lh = Buffer.alloc(30)
    lh.writeUInt32LE(0x04034b50, 0)
    lh.writeUInt16LE(20, 4)
    lh.writeUInt16LE(0, 6)
    lh.writeUInt16LE(8, 8)
    lh.writeUInt16LE(0, 10)
    lh.writeUInt16LE(0, 12)
    lh.writeUInt32LE(crc, 14)
    lh.writeUInt32LE(compBuf.length, 18)
    lh.writeUInt32LE(dataBuf.length, 22)
    lh.writeUInt16LE(nameBuf.length, 26)
    lh.writeUInt16LE(0, 28)
    localParts.push(lh, nameBuf, compBuf)

    const ch = Buffer.alloc(46)
    ch.writeUInt32LE(0x02014b50, 0)
    ch.writeUInt16LE(20, 4)
    ch.writeUInt16LE(20, 6)
    ch.writeUInt16LE(0, 8)
    ch.writeUInt16LE(8, 10)
    ch.writeUInt16LE(0, 12)
    ch.writeUInt16LE(0, 14)
    ch.writeUInt32LE(crc, 16)
    ch.writeUInt32LE(compBuf.length, 20)
    ch.writeUInt32LE(dataBuf.length, 24)
    ch.writeUInt16LE(nameBuf.length, 28)
    ch.writeUInt16LE(0, 30)
    ch.writeUInt16LE(0, 32)
    ch.writeUInt16LE(0, 34)
    ch.writeUInt16LE(0, 36)
    ch.writeUInt32LE(0, 38)
    ch.writeUInt32LE(offset, 42)
    centralParts.push(ch, nameBuf)

    offset += lh.length + nameBuf.length + compBuf.length
  }
  const centralSize = centralParts.reduce((s, b) => s + b.length, 0)
  const eocd = Buffer.alloc(22)
  eocd.writeUInt32LE(0x06054b50, 0)
  eocd.writeUInt16LE(0, 4)
  eocd.writeUInt16LE(0, 6)
  eocd.writeUInt16LE(Object.keys(fileMap).length, 8)
  eocd.writeUInt16LE(Object.keys(fileMap).length, 10)
  eocd.writeUInt32LE(centralSize, 12)
  eocd.writeUInt32LE(offset, 16)
  eocd.writeUInt16LE(0, 20)
  return Buffer.concat([...localParts, ...centralParts, eocd])
}

/** 极简 ZIP 读取器：将 .xlsx 里所有 XML 文本拼接返回，用于断言导出内容与防公式注入 */
function extractZipXmlText(buf) {
  let out = ''
  let i = 0
  while (i + 30 < buf.length) {
    if (buf.readUInt32LE(i) !== 0x04034b50) {
      i++
      continue
    }
    const method = buf.readUInt16LE(i + 8)
    const flags = buf.readUInt16LE(i + 6)
    const compSize = buf.readUInt32LE(i + 18)
    const nameLen = buf.readUInt16LE(i + 26)
    const extraLen = buf.readUInt16LE(i + 28)
    const name = buf.subarray(i + 30, i + 30 + nameLen).toString('utf8')
    const dataStart = i + 30 + nameLen + extraLen
    let dataEnd = dataStart + compSize
    // 处理 data descriptor（flags & 8）时扫描下一个 PK 签名
    if ((flags & 8) !== 0 && compSize === 0) {
      let next = buf.indexOf(Buffer.from([0x50, 0x4b, 0x07, 0x08]), dataStart)
      if (next > 0) {
        dataEnd = next
      } else {
        const nextLocal = buf.indexOf(Buffer.from([0x50, 0x4b, 0x03, 0x04]), dataStart)
        const nextCentral = buf.indexOf(Buffer.from([0x50, 0x4b, 0x01, 0x02]), dataStart)
        dataEnd = Math.min(nextLocal > 0 ? nextLocal : buf.length, nextCentral > 0 ? nextCentral : buf.length)
      }
    }
    if (name.endsWith('.xml')) {
      const slice = buf.subarray(dataStart, dataEnd)
      try {
        out += method === 8 ? inflateRawSync(slice).toString('utf8') : slice.toString('utf8')
      } catch {
        // ignore streaming descriptor mismatch
      }
    }
    i = Math.max(dataEnd, i + 4)
  }
  return out
}

async function fetchBinary(path, who) {
  const res = await fetch(`${BASE}${path}`, {
    method: 'GET',
    headers: { Authorization: `Bearer ${who.token}`, 'tenant-id': String(who.tenantId) }
  })
  const buf = Buffer.from(await res.arrayBuffer())
  return { status: res.status, ct: res.headers.get('content-type') || '', buf }
}

async function uploadPreview(type, xlsxBuf, who, filename = 'test.xlsx') {
  const fd = new FormData()
  fd.append('file', new Blob([xlsxBuf], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }), filename)
  const res = await fetch(`${BASE}/bar/excel/${type}/preview`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${who.token}`, 'tenant-id': String(who.tenantId) },
    body: fd
  })
  return res.json()
}

before(async () => {
  ctx = await createShops(['A', 'B'], '120S3')
  await setModules(ctx.root, ctx.shops.A, ['member', 'perf', 'wine'])
  waiter = await addStaff(ctx.shops.A, '普通服务员', {})
  adminStaff = await addStaff(ctx.shops.A, '店长助理', { canAdmin: true, canSeeSales: true })
  // 给门店 A 初始化订阅并关闭新店观察期（graceUntilMonth=2020-01），确保实测 6 万免单门槛
  await call('POST', '/bar/sub/platform/init-trial', { ...ctx.root, body: { tenantId: ctx.shops.A.tenantId } })
  await call('POST', '/bar/sub/platform/save', {
    ...ctx.root,
    body: { tenantId: ctx.shops.A.tenantId, graceUntilMonth: '2020-01' }
  })
})

after(async () => {
  if (!ctx) return
  await call('POST', '/bar/platform/shop-freeze', {
    ...ctx.root,
    body: { tenantId: ctx.shops.A.tenantId, frozen: false }
  }).catch(() => {})
  await ctx.cleanup()
})

test('1. 模板下载 + 异常/错误置顶预览 + 多SKU(1打=12支)原子入库 + 公式注入安全转义 + 幂等与同名跳过', async () => {
  const { A } = ctx.shops
  for (const t of ['menu', 'member', 'wine']) {
    const tpl = await fetchBinary(`/bar/excel/${t}/template`, A)
    assert.equal(tpl.status, 200, `${t} 模板应返回 200`)
    assert.equal(tpl.buf[0], 0x50)
    assert.equal(tpl.buf[1], 0x4b)
    assert.ok(tpl.buf.length > 500)
  }

  const xlsx = buildXlsx([
    ['分类名*', '商品名*', '规格名', '换算比例', '售价(元)*', '进价(元)', '会员价(元)', '存酒类型', '存酒天数', '状态'],
    ['精酿啤酒', '科罗娜特酿', '支', '1', '38.00', '12.00', '32.00', '仅整支', '90', '在售'],
    ['精酿啤酒', '科罗娜特酿', '打', '12', '420.00', '12.00', '360.00', '仅整支', '90', '在售'],
    ['烈酒', "=CMD|' /C calc'!A0", '瓶', '1', '680.00', '300.00', '600.00', '全部', '180', '在售'],
    ['典藏', '路易十三典藏版', '瓶', '1', '68000.00', '32000.00', '65000.00', '全部', '365', '在售'],
    ['错行', '非法三位小数', '份', '1', '12.345', '', '', '不可存', '', '在售'],
    ['错行', '负数价格酒', '份', '1', '-10', '', '', '不可存', '', '在售']
  ])

  const prev = await uploadPreview('menu', xlsx, A)
  assert.equal(prev.code, 0, prev.msg)
  assert.equal(prev.data.totalRows, 6)
  assert.equal(prev.data.errorCount, 2)
  assert.equal(prev.data.warnCount, 1)
  assert.equal(prev.data.validCount, 3)

  // 验证错误行 & 异常超高价行必须排在最前面
  assert.equal(prev.data.rows[0].status, 'ERROR')
  assert.equal(prev.data.rows[1].status, 'ERROR')
  assert.equal(prev.data.rows[2].status, 'WARN')
  assert.equal(prev.data.rows[3].status, 'VALID')

  // 验证公式注入行已在解析阶段安全转义
  const formulaRow = prev.data.rows.find((r) => String(r.data.productName).includes('CMD'))
  assert.ok(formulaRow.data.productName.startsWith("'="), '公式注入文本须前置单引号转义：' + formulaRow.data.productName)

  // 带错误行 commit 必须被拒绝
  const badCommit = await call('POST', '/bar/excel/menu/commit', {
    ...A,
    body: { requestId: rid(), allowWarnings: true, rows: prev.data.rows.map((r) => r.data) }
  })
  assert.equal(badCommit.code, 1100057013, '存在错误行时必须拒绝提交')

  // 去掉 2 条错误行，但未勾选 allowWarnings 时必须拦截异常高价预警
  const cleanRows = prev.data.rows.filter((r) => r.status !== 'ERROR').map((r) => r.data)
  const warnBlocked = await call('POST', '/bar/excel/menu/commit', {
    ...A,
    body: { requestId: rid(), allowWarnings: false, rows: cleanRows }
  })
  assert.notEqual(warnBlocked.code, 0, '未确认高价预警时应拦截提交')

  // 勾选 allowWarnings 正式原子提交
  const commitRid = rid()
  const okCommit = await call('POST', '/bar/excel/menu/commit', {
    ...A,
    body: { requestId: commitRid, allowWarnings: true, rows: cleanRows }
  })
  assert.equal(okCommit.code, 0, okCommit.msg)
  assert.equal(okCommit.data.importedCount, 3) // 科罗娜特酿(含2规格) + '=CMD + 路易十三典藏版
  assert.equal(okCommit.data.idempotentReplay, false)

  // 校验库中 科罗娜特酿 确有 2 条 SKU：支(unit_ratio=1) 和 打(unit_ratio=12)
  const skuRows = sql(
    `SELECT s.name, s.unit_ratio, s.price, s.is_default FROM bar_product_sku s JOIN bar_product p ON p.id=s.product_id ` +
    `WHERE p.tenant_id=${A.tenantId} AND p.name='科罗娜特酿' ORDER BY s.unit_ratio ASC`
  )
  assert.equal(skuRows.length, 2, '多规格酒应生成 2 条 SKU')
  assert.ok(skuRows[0].startsWith('支\t1\t3800\t1'))
  assert.ok(skuRows[1].startsWith('打\t12\t42000\t0'))

  // 同 requestId 相同载荷重放 → 幂等返回且不多写库
  const replay = await call('POST', '/bar/excel/menu/commit', {
    ...A,
    body: { requestId: commitRid, allowWarnings: true, rows: cleanRows }
  })
  assert.equal(replay.code, 0)
  assert.equal(replay.data.idempotentReplay, true)
  assert.equal(replay.data.importedCount, 3)

  // 同 requestId 换载荷 → 拒绝 REQUEST_ID_REUSED
  const tamperReplay = await call('POST', '/bar/excel/menu/commit', {
    ...A,
    body: { requestId: commitRid, allowWarnings: true, rows: [cleanRows[0]] }
  })
  assert.notEqual(tamperReplay.code, 0, '同 requestId 换载荷应拒绝')

  // 新 requestId 重导同名商品 → 默认跳过不覆盖
  const dupCommit = await call('POST', '/bar/excel/menu/commit', {
    ...A,
    body: { requestId: rid(), allowWarnings: true, rows: cleanRows }
  })
  assert.equal(dupCommit.code, 0)
  assert.equal(dupCommit.data.importedCount, 0)
  assert.equal(dupCommit.data.skippedCount, 4)

  // 校验操作审计日志落库（AFTER_COMMIT 异步稍等 200ms）
  await new Promise((r) => setTimeout(r, 250))
  const opLogs = sql(`SELECT action_type FROM bar_staff_op_log WHERE tenant_id=${A.tenantId} AND action_type='EXCEL_IMPORT_MENU'`)
  assert.ok(opLogs.length >= 1, '导入成功必须写入 BarStaffOpLogService 审计日志')
})

test('2. 【资金铁律】老店会员储值迁入(MIGRATION_INIT)：双桶余额可用，且 0 污染交班/看板/提成/每月6万免单口径', async () => {
  const { A } = ctx.shops
  // 先开一班，确保如果代码错误写入交班现金会立刻暴露
  const openShift = await call('POST', '/bar/shift/open', { ...A, body: { floatAmount: 50000 } })
  assert.equal(openShift.code, 0, openShift.msg)

  const memberXlsx = buildXlsx([
    ['手机号(11位)*', '会员姓名*', '会员等级(V0-V9)', '实充本金余额(元)*', '赠送金余额(元)', '积分', '自定义卡号', '备注'],
    ['13811112222', '王大款', 'V3', '80000.00', '20000.00', '888', 'OLD8801', '老店黑钻余额迁入'],
    ['13911113333', '李女士', 'V1', '500.50', '100.00', '50', '', '普通迁入'],
    ['13811112222', '重复手机号行', 'V0', '100.00', '0', '0', '', '文件内重复应跳过']
  ])
  const prev = await uploadPreview('member', memberXlsx, A)
  assert.equal(prev.code, 0, prev.msg)
  assert.equal(prev.data.errorCount, 0)
  assert.equal(prev.data.validCount, 2)
  assert.equal(prev.data.skipCount, 1)

  const commit = await call('POST', '/bar/excel/member/commit', {
    ...A,
    body: { requestId: rid(), allowWarnings: true, rows: prev.data.rows.map((r) => r.data) }
  })
  assert.equal(commit.code, 0, commit.msg)
  assert.equal(commit.data.importedCount, 2)
  assert.equal(commit.data.skippedCount, 1)

  // 校验会员卡双桶余额精确到分且 total_topup=0
  const cardRows = sql(
    `SELECT phone, level_code, principal_balance, gift_balance, total_topup, points FROM bar_member_card ` +
    `WHERE tenant_id=${A.tenantId} AND phone='13811112222'`
  )
  assert.equal(cardRows.length, 1)
  assert.equal(cardRows[0], '13811112222\tV3\t8000000\t2000000\t0\t888')

  // 校验流水严格为 TYPE_MIGRATION_INIT(6) + MIGRATION_INIT 标记，无 pay_method/shift_id/channel_txn_no
  const txnRows = sql(
    `SELECT type, principal_delta, gift_delta, IFNULL(pay_method,'NULL'), IFNULL(shift_id,'NULL'), IFNULL(channel_txn_no,'NULL'), note ` +
    `FROM bar_member_txn WHERE tenant_id=${A.tenantId} ORDER BY id ASC`
  )
  assert.equal(txnRows.length, 2)
  assert.ok(txnRows[0].startsWith('6\t8000000\t2000000\tNULL\tNULL\tNULL\tMIGRATION_INIT'))

  // ① 校验交班单 0 污染：现金充卡=0，应有现金=50000(备用金)，实收=0
  const curShift = await call('GET', '/bar/shift/current', { ...A })
  assert.equal(curShift.code, 0)
  assert.equal(curShift.data.report.cashTopup, 0, '迁移储值严禁计入交班现金充值')
  assert.equal(curShift.data.report.cashExpected, 50000, '迁移储值严禁改变交班应有现金')
  assert.equal(curShift.data.report.received, 0, '迁移储值严禁计入交班实收')

  // ② 校验老板看板今日/本月营业实收 0 污染
  const pulseToday = await call('GET', '/bar/work/pulse', { ...A, query: { range: 'today' } })
  assert.equal(pulseToday.code, 0)
  assert.equal(pulseToday.data.rev, 0, '迁移储值严禁计入今日营业实收')
  assert.equal(pulseToday.data.memberTopup || 0, 0, '迁移储值严禁计入今日会员实充')

  // ③ 校验月度业绩提成 0 污染
  const perfMonth = await call('GET', '/bar/perf/month', { ...A })
  assert.equal(perfMonth.code, 0)
  assert.equal(perfMonth.data.total.topupAmount, 0, '迁移储值严禁计入员工充值业绩')
  assert.equal(perfMonth.data.total.amount, 0, '迁移储值严禁计入员工净业绩')
  assert.equal(perfMonth.data.total.commission, 0, '迁移储值严禁计入员工提成')

  // ④ 校验 BarMonthlyWaiverJob 每月 ¥60,000 真实通道净实收免订阅费口径 0 污染（迁入 ¥80,000 本金也绝不触发免单！）
  const subStatus = await call('GET', '/bar/sub/platform/shop-status', {
    ...ctx.root,
    query: { tenantId: A.tenantId }
  })
  assert.equal(subStatus.code, 0, subStatus.msg)
  assert.equal(subStatus.data.currentOrderNetFen, 0, '迁入储值绝不可计入订单通道净实收')
  assert.equal(subStatus.data.currentMemberTopupNetFen, 0, '迁入 ¥80,000 储值绝不可计入会员通道净实收')
  assert.equal(subStatus.data.currentEffectiveNetFen, 0, '迁入 ¥80,000 储值绝不可计入每月 6 万有效净实收')
  assert.equal(subStatus.data.waiverReached, false, '仅靠老店迁入余额绝不可触发免订阅费！')

  // 同时将迁入流水拨至上个月并真正跑一遍 BarMonthlyWaiverJob（run-waiver），实测 0 免单！
  const nowDt = new Date()
  const prevDate = new Date(nowDt.getFullYear(), nowDt.getMonth() - 1, 15)
  const prevYm = `${prevDate.getFullYear()}-${String(prevDate.getMonth() + 1).padStart(2, '0')}`
  const prevDay = `${prevYm}-15`
  sql(`UPDATE bar_member_txn SET biz_date='${prevDay}', operated_at='${prevDay} 21:00:00' WHERE tenant_id=${A.tenantId} AND type=6`)
  const waiver = await call('POST', '/bar/sub/platform/run-waiver', {
    ...ctx.root,
    body: { billingMonth: prevYm, tenantId: A.tenantId, includeMock: true }
  })
  assert.equal(waiver.code, 0, waiver.msg)
  assert.ok(waiver.data, '考核应返回当月考核账单快照')
  assert.equal(waiver.data.channelOrderNetFen, 0, '考核账单：订单通道净实收须为 0')
  assert.equal(waiver.data.memberTopupNetFen, 0, '考核账单：会员通道净实收须为 0（严禁计入 MIGRATION_INIT）')
  assert.equal(waiver.data.effectiveNetFen, 0, '考核账单：有效净实收须为 0')
  assert.equal(waiver.data.payStatus, 0, '仅有 ¥80,000 MIGRATION_INIT 迁入流水的上月须出待缴月费单（PAY_PENDING=0），绝不可免单！')
  assert.equal(waiver.data.kind, 1, '仅有迁入流水的上月须为 KIND_AI_MONTHLY(1)，绝不可免单！')
  assert.equal(waiver.data.amountFen, 9900, '未达 6 万真实通道净实收须正常计收 ¥99.00 月费')
  const subAfter = await call('GET', '/bar/sub/platform/shop-status', {
    ...ctx.root,
    query: { tenantId: A.tenantId }
  })
  assert.equal(subAfter.code, 0)
  assert.equal(subAfter.data.waiverReached, false)
})

test('3. 老店在存酒台账迁入：支持 0.5 支余瓶精度拆瓶与到期日校验', async () => {
  const { A } = ctx.shops
  const expireDate = '2027-08-31'
  const wineXlsx = buildXlsx([
    ['客人姓名*', '手机号(11位)*', '酒水名称*', '在存数量(支持0.5支)*', '规格/说明', '酒柜格号', '到期日期(YYYY-MM-DD)*'],
    ['陈先生', '13700001111', '麦卡伦12年双桶', '2.5', '700ml', 'A-01', expireDate],
    ['周女士', '13600002222', '轩尼诗VSOP', '0.5', '700ml', 'B-09', expireDate],
    ['非法小数', '13500003333', '坏数量测试', '1.3', '700ml', 'C-01', expireDate]
  ])
  const prev = await uploadPreview('wine', wineXlsx, A)
  assert.equal(prev.code, 0, prev.msg)
  assert.equal(prev.data.errorCount, 1)
  assert.equal(prev.data.validCount, 2)
  assert.equal(prev.data.rows[0].status, 'ERROR')

  const validRows = prev.data.rows.filter((r) => r.status !== 'ERROR').map((r) => r.data)
  const commit = await call('POST', '/bar/excel/wine/commit', {
    ...A,
    body: { requestId: rid(), allowWarnings: true, rows: validRows }
  })
  assert.equal(commit.code, 0, commit.msg)
  assert.equal(commit.data.importedCount, 4, '2.5 支 + 0.5 支 应准确拆成 4 瓶（2整 + 2半）')

  const bottles = sql(
    `SELECT product_name, remain, expire_at, auto_stock_in, card_no, take_code FROM bar_wine ` +
    `WHERE tenant_id=${A.tenantId} ORDER BY id ASC`
  )
  assert.equal(bottles.length, 4)
  assert.ok(bottles[0].startsWith(`麦卡伦12年双桶\t100\t${expireDate}\t0\tJK`))
  assert.ok(bottles[1].startsWith(`麦卡伦12年双桶\t100\t${expireDate}\t0\tJK`))
  assert.ok(bottles[2].startsWith(`麦卡伦12年双桶\t50\t${expireDate}\t0\tJK`))
  assert.ok(bottles[3].startsWith(`轩尼诗VSOP\t50\t${expireDate}\t0\tJK`))
})

test('4. 四大财务导出 + 三大台账导出 + 公式转义核验 + 跨店隔离 + 权限拦截 + 冻结态拦写放导出', async () => {
  const { A, B } = ctx.shops
  const curYm = new Date().toISOString().slice(0, 7)

  // 店主导出全部 7 个 .xlsx 均须成功且为合法 ZIP
  const paths = [
    '/bar/excel/menu/export',
    '/bar/excel/member/export',
    '/bar/excel/wine/export',
    `/bar/excel/export/monthly-revenue?month=${curYm}`,
    `/bar/excel/export/shift-blind?month=${curYm}`,
    '/bar/excel/export/inventory',
    `/bar/excel/export/commission?month=${curYm}`
  ]
  for (const p of paths) {
    const r = await fetchBinary(p, A)
    assert.equal(r.status, 200, `店主导出 ${p} 应返回 200`)
    assert.equal(r.buf[0], 0x50)
    assert.equal(r.buf[1], 0x4b)
  }

  // 检查酒单导出 XML：包含 科罗娜特酿，且公式注入名称带单引号转义
  const menuExport = await fetchBinary('/bar/excel/menu/export', A)
  const menuXml = extractZipXmlText(menuExport.buf)
  assert.ok(menuXml.includes('科罗娜特酿'), '门店 A 酒单导出应含已迁入酒品')
  assert.ok(menuXml.includes("'=CMD"), '公式注入单元格导出须保留单引号安全转义')

  // 跨店隔离 + L3 P1-4 回归：未开通 member / wine / perf 的门店 B 必须被拒绝导表与导出提成
  const bNoMemberCommit = await call('POST', '/bar/excel/member/commit', {
    ...B,
    body: { requestId: rid(), rows: [{ phone: '13200001111', name: '无模块测试', levelCode: 'V0', principalYuan: '10', giftYuan: '0' }] }
  })
  assert.notEqual(bNoMemberCommit.code, 0, '未开通 member 模块严禁会员迁入')
  const bNoPerfExport = await fetchBinary(`/bar/excel/export/commission?month=${curYm}`, B)
  assert.ok(bNoPerfExport.ct.includes('application/json') || bNoPerfExport.status !== 200, '未开通 perf 模块严禁导出提成表')

  // 给门店 B 开通 member 后，验证跨店导出绝不含门店 A 的任何数据
  await setModules(ctx.root, B, ['member'])
  const menuB = await fetchBinary('/bar/excel/menu/export', B)
  const menuBXml = extractZipXmlText(menuB.buf)
  assert.ok(!menuBXml.includes('科罗娜特酿'), '跨店隔离：门店 B 严禁导出门店 A 酒单')
  const memberB = await fetchBinary('/bar/excel/member/export', B)
  assert.equal(memberB.status, 200)
  const memberBXml = extractZipXmlText(memberB.buf)
  assert.ok(!memberBXml.includes('13811112222'), '跨店隔离：门店 B 严禁导出门店 A 会员')

  // L3 P1-5 & Carbon P1-1 回归：① preview -> commit 往返非法原始值（换算/存酒类型/状态/存酒天数/积分）必须原样拦停，不得静默改默认值
  const badPreviewXlsx = buildXlsx([
    ['分类名*', '商品名*', '规格名', '换算比例', '售价(元)*', '进价(元)', '会员价(元)', '存酒类型', '存酒天数', '状态'],
    ['往返测试', '非法往返酒', '支', 'abc', '50.00', '', '', '随便填', 'xyz', '停售']
  ])
  const badPrev = await uploadPreview('menu', badPreviewXlsx, A)
  assert.equal(badPrev.code, 0)
  assert.equal(badPrev.data.errorCount, 1, '非法枚举与数值在 preview 须标 ERROR')
  const roundtripCommit = await call('POST', '/bar/excel/menu/commit', {
    ...A,
    body: { requestId: rid(), allowWarnings: true, rows: badPrev.data.rows.map((r) => r.data) }
  })
  assert.equal(roundtripCommit.code, 1100057013, 'preview -> commit 往返不得静默覆写非法原始值绕过校验！')

  // ② 非法直传 storagePolicy=99 / productStatus=99 同样必须被拒
  const badEnum = await call('POST', '/bar/excel/menu/commit', {
    ...A,
    body: {
      requestId: rid(),
      rows: [{ categoryName: '枚举测试', productName: '非法枚举酒', skuName: '支', unitRatio: 1, priceYuan: '50', storagePolicy: 99, productStatus: 99 }]
    }
  })
  assert.equal(badEnum.code, 1100057013, '非法 storagePolicy/productStatus=99 必须校验拦停，不得静默篡改')

  const dupRowNoRes = await call('POST', '/bar/excel/member/commit', {
    ...A,
    body: {
      requestId: rid(),
      rows: [
        { _rowNo: 2, phone: '13855550001', name: '同行号甲', levelCode: 'V0', principalYuan: '10', giftYuan: '0' },
        { _rowNo: 2, phone: '13855550002', name: '同行号乙', levelCode: 'V0', principalYuan: '20', giftYuan: '0' }
      ]
    }
  })
  assert.equal(dupRowNoRes.code, 0, '重复 _rowNo 两条不同会员应由服务端自增序号安全落库，不得抛 500：' + dupRowNoRes.msg)
  assert.equal(dupRowNoRes.data.importedCount, 2)

  // L3 P1-3 回归：盲盘待验收班次，非店主导出 shift-blind 必须同步隐藏 cashIn/cashTopup/cashExpected/cashDiff，防反算
  sql(`UPDATE bar_shift SET status=1, open_key=NULL, blind=1, accept_pending=1, cash_counted=45000, cash_diff=-3888, received_amount=12345, report='{"cashIn":8888,"cashTopup":0,"cashRefund":0,"cashExpense":0,"cashExpected":48888,"received":12345}' WHERE tenant_id=${A.tenantId}`)
  const blindExport = await fetchBinary(`/bar/excel/export/shift-blind?month=${curYm}`, adminStaff)
  assert.equal(blindExport.status, 200)
  const blindXml = extractZipXmlText(blindExport.buf)
  assert.ok(blindXml.includes('盲盘待验收'), '非店主导出待验收盲盘必须标明盲盘待验收')
  assert.ok(!blindXml.includes('88.88'), '非店主导出待验收盲盘严禁泄露现金实收(88.88)供反算应有现金')
  assert.ok(!blindXml.includes('488.88'), '非店主导出待验收盲盘严禁泄露应有现金(488.88)')
  assert.ok(!blindXml.includes('123.45'), '非店主导出待验收盲盘严禁泄露本班净实收(123.45)')

  // Carbon P1-2 回归：非店主调 GET /bar/shift/list 查看待验收盲盘时，API 也必须遮罩 cashDiff 与 receivedAmount
  const shiftListRes = await call('GET', '/bar/shift/list', { ...adminStaff })
  assert.equal(shiftListRes.code, 0)
  const pendingRow = shiftListRes.data.find((x) => x.acceptPending === true)
  assert.ok(pendingRow, '应查到待验收盲盘记录')
  assert.equal(pendingRow.cashDiff, null, '非店主调 /bar/shift/list 严禁返回待验收盲盘现金差额')
  assert.equal(pendingRow.receivedAmount, null, '非店主调 /bar/shift/list 严禁返回待验收盲盘净实收')

  // 权限拦截：普通服务员被拦，非店主 ADMIN 禁止导入会员期初余额且导出会员手机号脱敏
  const waiterRes = await call('POST', '/bar/excel/menu/commit', {
    ...waiter,
    body: { requestId: rid(), rows: [] }
  })
  assert.notEqual(waiterRes.code, 0, '普通服务员应被拒绝导表提交')

  const adminMemberCommit = await call('POST', '/bar/excel/member/commit', {
    ...adminStaff,
    body: {
      requestId: rid(),
      rows: [{ phone: '13100009999', name: '越权测试', levelCode: 'V0', principalYuan: '100', giftYuan: '0' }]
    }
  })
  assert.notEqual(adminMemberCommit.code, 0, '非店主 ADMIN 不可执行老店会员储值余额迁入')

  const adminMemberExport = await fetchBinary('/bar/excel/member/export', adminStaff)
  assert.equal(adminMemberExport.status, 200)
  const adminMemberXml = extractZipXmlText(adminMemberExport.buf)
  assert.ok(!adminMemberXml.includes('13811112222'), '非店主导出会员表严禁泄露 11 位完整手机号')
  assert.ok(adminMemberXml.includes('138****2222'), '非店主导出会员表应脱敏为 138****2222')

  // 冻结态守卫：冻结门店 A 后，导入写提交被 1100057001 拦截，但财务导出依然放行 200
  const fr = await call('POST', '/bar/platform/shop-freeze', {
    ...ctx.root,
    body: { tenantId: A.tenantId, frozen: true, reason: '导表冻结联调测试' }
  })
  assert.equal(fr.code, 0)

  const frozenCommit = await call('POST', '/bar/excel/menu/commit', {
    ...A,
    body: { requestId: rid(), rows: [{ categoryName: '冰冻测试', productName: '冻结拦截酒', skuName: '支', unitRatio: 1, priceYuan: '50' }] }
  })
  assert.equal(frozenCommit.code, 1100057001, '冻结态必须拦截 Excel 导入写入')

  const frozenExport = await fetchBinary(`/bar/excel/export/monthly-revenue?month=${curYm}`, A)
  assert.equal(frozenExport.status, 200, '冻结态必须放行财务 Excel 导出')
})
