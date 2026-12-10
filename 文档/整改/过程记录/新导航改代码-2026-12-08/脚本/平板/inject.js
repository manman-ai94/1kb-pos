// 在页面里用的小工具：登录、点字、把这一屏每个看得见的元素记下来发给本机的收集器
window.__pad = {
  sleep: (ms) => new Promise((r) => setTimeout(r, ms)),
  async login(role) {
    const c = await fetch('/tmp-h5-login.json').then((r) => r.json())
    const who = c[role]
    const ins = document.querySelectorAll('.lg-input input')
    const d = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')
    const set = (el, v) => { d.set.call(el, v); el.dispatchEvent(new Event('input', { bubbles: true })) }
    set(ins[0], who.u); set(ins[1], who.p)
    await this.sleep(200)
    document.querySelector('.lg-go').click()
    await this.sleep(2500)
    return location.hash
  },
  // 点第一个字里带 text 的元素（sel 里找）
  tap(sel, text, index = 0) {
    const list = [...document.querySelectorAll(sel)].filter((e) => e.offsetParent !== null && (text == null || e.innerText.replace(/\s+/g, '').includes(text)))
    if (!list[index]) return '找不到 ' + sel + ' ' + (text || '') + '（共 ' + list.length + '）'
    list[index].click(); return 'ok'
  },
  texts(sel) { return [...document.querySelectorAll(sel)].filter((e) => e.offsetParent !== null).map((e) => e.innerText.replace(/\s+/g, ' ').trim()) },
  // 记下这一屏：每个看得见的元素一行（标签、类名、左上宽高、自己的字、颜色字号等）
  snap() {
    const out = []
    const root = document.querySelector('uni-app') || document.body
    const walk = (el) => {
      const cs = getComputedStyle(el)
      if (cs.display === 'none') return
      const r = el.getBoundingClientRect()
      const cls = (typeof el.className === 'string' ? el.className : '').trim().split(/\s+/).filter(Boolean).sort().join('.')
      let own = ''
      for (const n of el.childNodes) if (n.nodeType === 3) own += n.textContent
      const src = el.tagName === 'IMG' ? (el.getAttribute('src') || '').split('/').pop() : ''
      out.push([el.tagName.toLowerCase(), cls, Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height), own.replace(/\s+/g, ' ').trim(), src, cs.color, cs.backgroundColor, cs.fontSize, cs.fontWeight, cs.opacity, cs.visibility, cs.position, cs.zIndex, cs.transform === 'none' ? '' : cs.transform].join('|'))
      for (const c of el.children) walk(c)
    }
    walk(root)
    return out
  },
  async save(name) {
    const lines = this.snap()
    const side = location.port === '5191' ? 'old' : 'new'
    const r = await fetch('http://127.0.0.1:5199/save?name=' + encodeURIComponent(side + '-' + name), { method: 'POST', body: lines.join('\n') }).then((x) => x.text())
    return r + '（' + lines.length + ' 个元素）'
  }
}

// 平板横屏走一圈：每到一屏记一次。分四段跑（一段二十来秒），只看不改店里的数（"这台是我自己的"是这台浏览器自己的设置）
// 记之前先把过渡动画关掉：这个浏览器面板不在前台时动画不往前走，记下来的会是动到一半的样子（透明度、位移）
if (!document.getElementById('__pad_noanim')) { const st = document.createElement('style'); st.id = '__pad_noanim'; st.textContent = '*, *::before, *::after { transition: none !important; animation: none !important; }'; document.head.appendChild(st) }
window.__pad.tour = async function (part) {
  const P = window.__pad, log = []
  const S = (ms) => P.sleep(ms)
  const tap = async (sel, text, wait = 900, index = 0) => { const r = P.tap(sel, text, index); if (r !== 'ok') log.push(r); await S(wait); return r === 'ok' }
  const save = async (name) => { log.push(await P.save(name)) }
  const closeSheets = async () => { for (const m of [...document.querySelectorAll('.mask.is-open')].filter((e) => e.offsetParent !== null)) m.click(); await S(500) }
  if (part === 1) {
    // 店员版：工作台、记一笔、提成规则、沽清
    await tap('.rail-item', '工作台', 1500); await save('01-工作台-店员版')
    if (await tap('.wk-quick-btn', '记一笔')) { await save('02-工作台-店员版-记一笔'); await closeSheets() }
    if (await tap('.wk-more', '提成规则')) { await save('03-工作台-店员版-提成规则'); await closeSheets() }
    if (await tap('.wk-quick-btn', '沽清', 1800)) { await save('04-沽清页'); await tap('.so-back', null, 1300) }
    if (await tap('.wk-more', '今日订单', 1800)) { await save('05-今日订单-店员版'); await tap('.od-back', null, 1300) }
    if (await tap('.wk-shift-btn', null, 1800)) { await save('06-交班页'); await tap('.sf-back', null, 1300) }
  }
  if (part === 2) {
    // 桌台：空桌、待出品、已结清、两轮；存酒；我的
    await tap('.rail-item', '桌台', 1500); await save('10-桌台')
    for (const no of ['A1', 'A2', 'A3', 'A5']) { if (await tap('.tile', no, 1200)) await save('11-桌台-' + no) }
    await tap('.rail-item', '存酒', 1800); await save('12-存酒')
    if (await tap('.wn-row', null, 1200)) await save('13-存酒-详情')
    await tap('.rail-item', '我的', 1200); await save('14-我的-店员版')
  }
  if (part === 3) {
    // 切成"这台是我自己的"：老板版工作台、今日订单四栏
    await tap('.rail-item', '我的', 1000)
    if (!document.querySelector('.mine-sw.is-on')) await tap('.mine-row', '这台是我自己的', 1800)
    await save('20-我的-老板版')
    await tap('.rail-item', '工作台', 2200); await save('21-工作台-老板版')
    if (await tap('.wb-period', '本周', 1200)) { await save('22-工作台-老板版-本周'); await tap('.wb-period', '今日', 900) }
    if (await tap('.wk-more', '今日订单', 1800)) {
      await save('23-今日订单')
      for (const k of ['退单', '赠送', '退款']) { if (await tap('.seg-item', k, 1000)) await save('24-今日订单-' + k) }
      await tap('.od-back', null, 1300)
    }
    if (await tap('.wb-loss-cell', '退单', 1800)) { await save('25-从退单那一格进今日订单'); await tap('.od-back', null, 1300) }
  }
  if (part === 4) {
    // 老板版：记账、业绩、出品、交班、待办点到桌台；最后把"这台是我自己的"关回去
    await tap('.rail-item', '记账', 1800); await save('30-记账')
    await tap('.rail-item', '业绩', 1800); await save('31-业绩')
    await tap('.rail-item', '存酒', 1500); await save('32-存酒-老板版')
    await tap('.rail-item', '工作台', 2000)
    if (await tap('.wk-shift', '份', 1800)) { await save('33-出品页'); await tap('.op-back', null, 1300) }
    if (await tap('.wk-todo', '未结', 1500)) await save('34-待办未结点到桌台')
    await tap('.rail-item', '工作台', 1500)
    if (await tap('.wk-todo', '待出品', 1500)) await save('35-待办待出品点到桌台')
    await tap('.rail-item', '我的', 1000)
    if (document.querySelector('.mine-sw.is-on')) await tap('.mine-row', '这台是我自己的', 1500)
    await save('36-我的-关回店员版')
  }
  if (part === 5) {
    // 桌台 A1：换桌并台的选桌面板、点一样酒弹出的面板、点单页、结账页。只打开看，不下单、不收钱、不改单
    await tap('.rail-item', '桌台', 1500)
    if (await tap('.tile', 'A1', 1200)) {
      if (await tap('.td-link', '换桌', 1100)) { await save('40-桌台-A1-换桌并台'); await closeSheets() }
      if (await tap('.td-item', null, 1100)) { await save('41-桌台-A1-点一样酒'); await closeSheets() }
      if (await tap('.td-side-btn', '加单', 2200)) { await save('42-点单页'); await tap('.op-back', null, 1500) }
      if (await tap('.tile', 'A1', 1200) && await tap('.td-main-btn', '结账', 2400)) { await save('43-结账页'); await tap('.pp-back', null, 1500) }
    }
    log.push('最后停在 ' + location.hash)
  }
  return log
}
'ready'
