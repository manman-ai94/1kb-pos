import { connect, sleep } from '/Users/man/酒吧收银系统/代码/scripts/mpauto.mjs'
const O = '/Users/man/酒吧收银系统/界面稿/6.2-终极重画/小程序里/'
const mp = await connect(9420)
await mp.go('/pages/demo62/index'); await sleep(2500)
const run = async (name, code) => {
  const r = await mp.evalApp(code)
  await sleep(900); await mp.shot(O + name + '.png'); console.log(name, r)
}
const want = process.argv.slice(2)
const S = {
  '02-桌台详情': function () { var F = getApp().__v62; var state = F.state; try { F.switchRole('staff'); F.openTableDetail('A1'); return 'ok' } catch (e) { return '出错 ' + e.message } },
  '03-空台开台': function () { var F = getApp().__v62; var state = F.state; try { F.switchRole('staff'); F.openEmptyTableSheet('A2'); return 'ok' } catch (e) { return '出错 ' + e.message } },
  '04-点单': function () { var F = getApp().__v62; var state = F.state; try { F.switchRole('staff'); F.openTableDetail('A1'); F.startOrdering(); F.quickAddDraft(state.menu[0].id); return 'ok' } catch (e) { return '出错 ' + e.message } },
  '05-结账': function () { var F = getApp().__v62; var state = F.state; try { F.switchRole('staff'); F.openTableDetail('A1'); F.startCheckout(); return 'ok' } catch (e) { return '出错 ' + e.message } },
  '06-收款码': function () { var F = getApp().__v62; var state = F.state; try { F.switchRole('staff'); F.openTableDetail('A1'); F.startCheckout(); F.openWhiteQrPaymentModal(1328); return 'ok' } catch (e) { return '出错 ' + e.message } },
  '07-分开收': function () { var F = getApp().__v62; var state = F.state; try { F.switchRole('staff'); F.openTableDetail('A1'); F.startCheckout(); F.openSplitTenderModal(1328); return 'ok' } catch (e) { return '出错 ' + e.message } },
  '08-订单': function () { var F = getApp().__v62; var state = F.state; try { F.switchRole('staff'); F.switchTab('orders'); return 'ok' } catch (e) { return '出错 ' + e.message } },
  '09-更多': function () { var F = getApp().__v62; var state = F.state; try { F.switchRole('staff'); F.switchTab('more'); return 'ok' } catch (e) { return '出错 ' + e.message } },
  '10-交班盲盘': function () { var F = getApp().__v62; var state = F.state; try { F.switchRole('staff'); F.switchTab('more'); F.openShiftCloseModal(); return 'ok' } catch (e) { return '出错 ' + e.message } },
  '11-酒柜': function () { var F = getApp().__v62; var state = F.state; try { F.switchRole('staff'); state.subScreen = 'lockers'; return 'ok' } catch (e) { return '出错 ' + e.message } },
  '12-酒柜黑卡': function () { var F = getApp().__v62; var state = F.state; try { F.switchRole('staff'); state.subScreen = 'lockers'; F.openLockerCardModal(state.lockers.find(function(l){return l.occupied}).slot); return 'ok' } catch (e) { return '出错 ' + e.message } },
  '13-老板看板': function () { var F = getApp().__v62; var state = F.state; try { F.switchRole('boss'); return 'ok' } catch (e) { return '出错 ' + e.message } },
  '14-风控审计': function () { var F = getApp().__v62; var state = F.state; try { F.switchRole('boss'); F.openAuditModal(); return 'ok' } catch (e) { return '出错 ' + e.message } },
  '15-客人酒单': function () { var F = getApp().__v62; var state = F.state; try { F.switchRole('guest'); return 'ok' } catch (e) { return '出错 ' + e.message } },
  '16-客人请邻桌': function () { var F = getApp().__v62; var state = F.state; try { F.switchRole('guest'); F.openCrossTableGiftModal(); return 'ok' } catch (e) { return '出错 ' + e.message } },
  '17-客人酒款详情': function () { var F = getApp().__v62; var state = F.state; try { F.switchRole('guest'); F.openGuestDrinkDetailModal(state.menu[0].id); return 'ok' } catch (e) { return '出错 ' + e.message } },
}
for (const [k, v] of Object.entries(S)) { if (want.length && !want.some((w) => k.startsWith(w))) continue; await run(k, v) }
await mp.evalApp(function () { getApp().__v62.switchRole('staff'); return 1 })
mp.close()
