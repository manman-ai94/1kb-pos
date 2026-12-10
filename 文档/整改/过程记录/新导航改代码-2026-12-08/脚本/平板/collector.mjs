// 收页面发来的"这一屏每个元素在哪、写了什么"，一屏存一个文件（只听本机）
import { createServer } from 'node:http'
import { writeFileSync } from 'node:fs'
const DIR = '/private/tmp/claude-501/s/782216274170/scratchpad/pad/'
createServer((req, res) => {
  res.setHeader('Access-Control-Allow-Origin', '*')
  if (req.method !== 'POST') { res.end('ok'); return }
  const name = (new URL(req.url, 'http://x').searchParams.get('name') || 'x').replace(/[^\w一-龥-]/g, '_')
  let body = ''
  req.on('data', (c) => (body += c))
  req.on('end', () => { writeFileSync(DIR + name + '.txt', body); res.end('saved ' + name + ' ' + body.length) })
}).listen(5199, '127.0.0.1', () => console.log('collector on 5199'))
