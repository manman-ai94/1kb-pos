#!/usr/bin/env node
/**
 * 1Kb POS MCP 零依赖本地 stdio <-> Streamable HTTP 桥接脚本（Node 18+）
 * 用法：
 *   ONEKB_MCP_URL="https://pos.1kb2027.com/admin-api/bar/mcp" \
 *   ONEKB_MCP_TOKEN="1kb_mcp_你的专属密钥" \
 *   node mcp-bridge.mjs
 */
import readline from 'node:readline'

const MCP_URL = (process.env.ONEKB_MCP_URL || 'https://pos.1kb2027.com/admin-api/bar/mcp').trim()
const MCP_TOKEN = (process.env.ONEKB_MCP_TOKEN || '').trim()

if (!MCP_TOKEN) {
  process.stderr.write('[1kb-mcp-bridge] 缺少环境变量 ONEKB_MCP_TOKEN\n')
  process.exit(1)
}

const rl = readline.createInterface({ input: process.stdin, crlfDelay: Infinity })
let chain = Promise.resolve()

async function handleLine(line) {
  const trimmed = line.trim()
  if (!trimmed) return
  let parsed
  try {
    parsed = JSON.parse(trimmed)
  } catch {
    return
  }

  try {
    const res = await fetch(MCP_URL, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Accept: 'application/json',
        Authorization: `Bearer ${MCP_TOKEN}`
      },
      body: JSON.stringify(parsed)
    })

    if (res.status === 202) {
      return
    }
    const text = await res.text()
    if (text && text.trim()) {
      process.stdout.write(text.trim() + '\n')
    }
  } catch (err) {
    if (parsed && parsed.id !== undefined && parsed.id !== null) {
      const errResp = {
        jsonrpc: '2.0',
        id: parsed.id,
        error: { code: -32000, message: `Bridge network error: ${err?.message || err}` }
      }
      process.stdout.write(JSON.stringify(errResp) + '\n')
    }
  }
}

rl.on('line', (line) => {
  chain = chain.then(() => handleLine(line))
})
