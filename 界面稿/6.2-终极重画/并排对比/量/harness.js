// 并排核对用：在原型页面和我们的对照页里跑同一份"场景"，每个场景把屏幕上看得见的每个字、每个块量一遍，存成文件，再由 diff.py 逐项比。
// 原型里函数是全局的；我们这边挂在 window.__v62 上，名字一样。用法见同目录 说明.md。
(async function (side) {
  const ours = side === 'ours'
  const F = ours ? window.__v62 : window
  const state = ours ? F.state : (0, eval)('state')  // 原型里 state 是脚本顶层的 const，不在 window 上
  const root = () => document.querySelector(ours ? '.v62 > uni-view' : '.phone-frame')
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
  const kill = document.createElement('style'); kill.textContent = '*,*::before,*::after{animation:none!important;transition:none!important}'; document.head.appendChild(kill)
  if (!ours) { document.querySelector('header').style.display = 'none'; document.body.style.padding = '0'; const f = root(); f.style.height = '100vh'; f.style.maxHeight = 'none'; f.style.borderRadius = '0'; f.style.border = '0'; f.style.width = '100vw' }
  const snap = JSON.stringify(state)
  const reset = () => { const o = JSON.parse(snap); Object.keys(state).forEach((k) => { if (!(k in o)) delete state[k] }); Object.assign(state, o); F.closeOverlay(); if (!ours) F.renderApp() }
  const R = () => { if (!ours) F.renderApp() }
  const item = (tid, i) => state.tables.find((t) => t.id === tid).subBills[0].items[i].uid
  const S = {
    '01-店员-桌台': () => { F.switchRole('staff') },
    '02-空台开台': () => { F.openEmptyTableSheet('A2') },
    '03-锁台': () => { F.openReservedTableSheet('A4') },
    '04-待清台': () => { F.openPendingClearSheet('B2') },
    '05-桌台详情A1': () => { F.openTableDetail('A1') },
    '06-桌台详情A1-点开一行': () => { F.openTableDetail('A1'); state.selectedItemUid = item('A1', 0); F.renderTableDetailSheet() },
    '07-桌台详情A3-搭台': () => { F.openTableDetail('A3') },
    '08-桌台详情B1': () => { F.openTableDetail('B1') },
    '09-台面调度菜单': () => { F.openTableDetail('A1'); F.openTableActionsMenu() },
    '10-选目标桌-转台': () => { F.openTableDetail('A1'); F.openTargetTablePicker('transfer') },
    '11-退品原因': () => { F.openTableDetail('A1'); F.promptVoidOrRefund(item('A1', 0), false) },
    '12-点单': () => { F.openTableDetail('A1'); F.startOrdering() },
    '13-点单-选了两样': () => { F.openTableDetail('A1'); F.startOrdering(); F.quickAddDraft(state.menu[0].id); F.quickAddDraft(state.menu[1].id); R() },
    '14-点单-规格': () => { F.openTableDetail('A1'); F.startOrdering(); F.openOrderSpecModal(state.menu[0].id) },
    '15-结账': () => { F.openTableDetail('A1'); F.startCheckout() },
    '16-结账-分开收': () => { F.openTableDetail('A1'); F.startCheckout(); F.openSplitTenderModal(1328) },
    '17-结账-收款码': () => { F.openTableDetail('A1'); F.startCheckout(); F.openWhiteQrPaymentModal(1328) },
    '18-结账-签单': () => { F.openTableDetail('A1'); F.startCheckout(); F.openCreditSignerModal(1328) },
    '19-订单': () => { F.switchTab('orders') },
    '20-订单详情': () => { F.switchTab('orders'); F.openOrderDetailModal(state.orders[0].id) },
    '21-更多': () => { F.switchTab('more') },
    '22-记一笔': () => { F.switchTab('more'); F.openAddExpenseModal() },
    '23-交班盲盘': () => { F.switchTab('more'); F.openShiftCloseModal() },
    '24-酒柜': () => { state.subScreen = 'lockers'; R() },
    '25-酒柜黑卡': () => { state.subScreen = 'lockers'; R(); F.openLockerCardModal(state.lockers.find((l) => l.occupied).slot) },
    '26-新存酒': () => { state.subScreen = 'lockers'; R(); F.openNewLockerModal(state.lockers.find((l) => !l.occupied).slot) },
    '27-提成': () => { state.subScreen = 'commissions'; R() },
    '28-老板-看板': () => { F.switchRole('boss') },
    '29-老板-看板-本周': () => { F.switchRole('boss'); state.bossRange = 'week'; R() },
    '30-支出构成': () => { F.switchRole('boss'); F.openExpenseDetailModal() },
    '31-签单未回': () => { F.switchRole('boss'); F.openCreditTabsModal() },
    '32-风控审计': () => { F.switchRole('boss'); F.openAuditModal() },
    '33-打烊战报': () => { F.switchRole('boss'); F.openClosingPosterModal() },
    '34-老板-更多': () => { F.switchRole('boss'); F.switchTab('more') },
    '35-客人-酒单': () => { F.switchRole('guest') },
    '36-客人-酒款详情': () => { F.switchRole('guest'); F.openGuestDrinkDetailModal(state.menu[0].id) },
    '37-客人-本桌已点': () => { F.switchRole('guest'); F.openGuestTableBillModal() },
    '38-客人-我的存酒': () => { F.switchRole('guest'); F.openGuestLockerModal() },
    '39-客人-呼叫服务': () => { F.switchRole('guest'); F.openGuestCallModal() },
    '40-客人-选酒雷达': () => { F.switchRole('guest'); F.openFlavorRadarModal() },
    '41-客人-请邻桌': () => { F.switchRole('guest'); F.openCrossTableGiftModal() },
    '42-客人-加了两杯': () => { F.switchRole('guest'); F.guestAddCart(state.menu[0].id); F.guestAddCart(state.menu[1].id); R() },
  }
  const R1 = (n) => Math.round(n * 2) / 2
  const dump = () => {
    const out = [], W = innerWidth, H = innerHeight
    root().querySelectorAll('*').forEach((e) => {
      if (e.closest('#toast-bar')) return  // 提示条不比：两边走的快慢不一样，上一个场景的提示可能还没收
      const r = e.getBoundingClientRect(), c = getComputedStyle(e)
      if (r.width <= 0 || r.height <= 0 || c.visibility === 'hidden' || c.display === 'none' || +c.opacity < 0.02) return
      if (r.bottom <= 0 || r.top >= H || r.right <= 0 || r.left >= W) return
      const own = [...e.childNodes].filter((n) => n.nodeType === 3 && n.textContent.trim()).map((n) => n.textContent.trim().replace(/\s+/g, ' ')).join(' ')
      if (own) {
        // 字：用字自己占的那一块量（标签不一样时外框会不一样）
        const rg = document.createRange(); const tn = [...e.childNodes].find((n) => n.nodeType === 3 && n.textContent.trim()); rg.selectNodeContents(tn); const t = rg.getBoundingClientRect()
        out.push(['字', own.slice(0, 24), R1(t.left), R1(t.top), R1(t.width), R1(t.height), c.fontSize, c.fontWeight, c.color, c.fontFamily.split(',')[0].replace(/"/g, ''), c.letterSpacing].join(' | '))
      }
      const bg = c.backgroundColor !== 'rgba(0, 0, 0, 0)' || c.backgroundImage !== 'none'
      const bd = ['Top', 'Right', 'Bottom', 'Left'].some((s) => parseFloat(c['border' + s + 'Width']) > 0 && c['border' + s + 'Style'] !== 'none')
      if (bg || bd) out.push(['块', R1(r.left), R1(r.top), R1(r.width), R1(r.height), 'r' + c.borderTopLeftRadius, c.backgroundColor, c.backgroundImage.replace(/\s+/g, ' ').slice(0, 90), 'bd ' + ['Top', 'Right', 'Bottom', 'Left'].map((s) => parseFloat(c['border' + s + 'Width']) > 0 && c['border' + s + 'Style'] !== 'none' ? c['border' + s + 'Width'] + ' ' + c['border' + s + 'Style'] + ' ' + c['border' + s + 'Color'] : '-').join(','), c.boxShadow.slice(0, 70), 'o' + c.opacity].join(' | '))
    })
    return out
  }
  const only = window.__only
  const all = {}
  for (const [name, fn] of Object.entries(S)) {
    if (only && !only.some((k) => name.startsWith(k))) continue
    reset(); await sleep(60)
    try { fn() } catch (e) { all[name] = ['出错 ' + e.message]; continue }
    await sleep(ours ? 350 : 900)
    all[name] = dump()
  }
  reset()
  const r = await fetch('http://localhost:8766/save/dump-' + side + '.json', { method: 'POST', body: JSON.stringify(all) })
  return Object.keys(all).length + ' 个场景，存了 ' + (await r.text()) + ' 字节'
})
