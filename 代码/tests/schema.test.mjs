// 防串店的第二道：数据库里每一张表都必须带"店铺编号"这一列，除非明确登记为全平台共用。
// 以后新建表忘了带店铺编号，这个测试会直接报出来。名单在 tests/global-tables.txt。
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { loadEnv, here } from './lib.mjs'

const env = loadEnv()
function sql(q) {
  const out = execFileSync('/opt/homebrew/opt/mysql@8.4/bin/mysql', ['-u' + env.BARPOS_DB_USER, '-N', '-B', env.BARPOS_DB_NAME, '-e', q], {
    env: { ...process.env, MYSQL_PWD: env.BARPOS_DB_PASSWORD },
    encoding: 'utf8'
  })
  return out.trim().split('\n').filter(Boolean)
}
const all = sql("select table_name from information_schema.tables where table_schema = database() and table_type = 'BASE TABLE' order by 1")
const withTenant = new Set(sql("select table_name from information_schema.columns where table_schema = database() and column_name = 'tenant_id'"))
const allowed = readFileSync(join(here, 'global-tables.txt'), 'utf8').split('\n').map((s) => s.trim()).filter((s) => s && !s.startsWith('#'))

test('每张表都带店铺编号，除非登记为全平台共用', () => {
  const missing = all.filter((t) => !withTenant.has(t) && !allowed.includes(t))
  assert.deepEqual(missing, [], '这些表没有店铺编号，也没登记为全平台共用：' + missing.join('、'))
})

test('全平台共用的名单里没有过时的表', () => {
  const stale = allowed.filter((t) => !all.includes(t) || withTenant.has(t))
  assert.deepEqual(stale, [], '名单里这些表已经不存在，或者已经带了店铺编号：' + stale.join('、'))
})
