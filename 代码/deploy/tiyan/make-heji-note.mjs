// 把 文档/给何吉-体验版怎么试.md 里那一块留言做成能直接发给何吉的成品：代码/给何吉的留言.txt。
// 留言里的 {{密码}} 换成 代码/体验环境账号.md 里夜航船酒馆 heji2 那一行的密码（2026-12-10 以前是二楼酒馆的 heji）。不打印密码。成品不进版本库。
// 2026-12-08 写的。用法（在 代码/ 里）：node deploy/tiyan/make-heji-note.mjs
import { readFileSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const here = dirname(fileURLToPath(import.meta.url))
const ROOT = join(here, '..', '..', '..')
const DOC = join(ROOT, '文档', '给何吉-体验版怎么试.md')
const ACCOUNTS = join(here, '..', '..', '体验环境账号.md')
const OUT = join(here, '..', '..', '给何吉的留言.txt')
// 2026-12-10 起留言里给的是镜像店（夜航船酒馆）的账号 heji2；原来二楼酒馆的 heji 还在，留言里只提一句
const SHOP = '夜航船酒馆'
const ACCOUNT = 'heji2'
const MARK = '{{密码}}'

const stop = (msg) => { console.log(msg); process.exit(1) }
const fence = readFileSync(DOC, 'utf8').match(/```text\n([\s\S]*?)\n```/)
if (!fence) stop('文档里没找到留言那一块（```text 开头的那一块）。没写成品')
const body = fence[1]
if (body.split(MARK).length !== 2) stop(`留言里要正好有一处 ${MARK}。没写成品`)
if (!body.includes(`账号 ${ACCOUNT}`)) stop(`留言里没写"账号 ${ACCOUNT}"。没写成品`)
const row = readFileSync(ACCOUNTS, 'utf8').split('\n').filter((l) => l.startsWith('| '))
  .map((l) => l.split('|').map((s) => s.trim())).filter((c) => c[1] === SHOP && c[2] === ACCOUNT)
if (row.length !== 1 || !row[0][3]) stop(`账号文件里${SHOP}的 ${ACCOUNT} 要正好一行。没写成品`)
writeFileSync(OUT, body.replace(MARK, row[0][3]) + '\n', { mode: 0o600 })
console.log(`写好了 代码/给何吉的留言.txt：${body.split('\n').length} 行，${body.length} 个字（密码已经填进去，这里不显示）`)
