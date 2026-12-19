// 【v62 真数据层 · 存酒到期唤醒】存酒柜取数（refreshLockers）、唤醒名单、续期、记一次联系。
import * as Api from '@/api/bar'
import { state, showToast, openOverlay } from '../core'
import { K, fail, live } from './shared'

// ---------- 6.3 存酒到期唤醒（界面在 logic/board63.ts 和 overlays/Locker*）----------
// 存酒柜：原型是一格一格固定的柜子；后端的存酒是一瓶一条、柜号是随手填的字。存着的每一瓶是一格，最后留一格"新存"
export async function refreshLockers() {
  const [res, notes] = await Promise.all([Api.getWineList(), Api.getCustomerNotes().catch(() => null)])
  // 熟客小抄（口味）：黑卡上带出来。这里自己取一遍，不指望桌台那边先取过
  if (notes) { K.prefByTail = {}; notes.forEach((n: any) => { K.prefByTail[n.tail] = { name: n.name, pref: n.pref } }) }
  const seen: Record<string, number> = {}
  const list = (res.list || []).filter((w: any) => w.status === Api.WINE_STORED).map((w: any, i: number) => {
    let slot = w.locker || '未编号'
    seen[slot] = (seen[slot] || 0) + 1
    if (seen[slot] > 1) slot = `${slot}·${seen[slot]}`
    return {
      slot, occupied: true, inUseTable: w.inUseTableNo || null, _inUseOrderId: w.inUseOrderId || null, _pid: w.productId || 0, guest: w.customerName, phone: w.customerPhone || '', tail: w.phoneTail, wine: w.productName,
      cardNo: w.cardNo || '', takeCode: w.takeCode || '',
      remain: Math.round(w.remain / 10), expireDays: w.daysLeft, code: w.cardNo || ('1KB-' + (w.phoneTail || '')), pref: (K.prefByTail[w.phoneTail] || { pref: '' }).pref, _id: w.id, _remain: w.remain, _expireAt: w.expireAt, _expired: w.expired,
    }
  })
  if (!res.readonly) list.push({ slot: '新存', occupied: false, inUseTable: null } as any)
  state.lockers = list
  ;(state as any)._wineDirtySeq = ((state as any)._wineDirtySeq || 0) + 1
}
// 后端按手机号一位客人一行（/bar/wine/wake-list）；页面要的是一瓶一行、按 tail 合并，这里摊开。
// tail 用的是整个手机号（同一位客人一样、不同客人不一样），动作都拿它找人
export const WAKE: { byTail: Record<string, Api.WakeGuest> } = { byTail: {} }
export async function loadWakeList() {
  if ((state as any).wakeHidden) return
  const list = await Api.getWakeList()
  WAKE.byTail = {}
  const rows: any[] = [], reminded: Record<string, string> = {}
  list.forEach((g) => {
    WAKE.byTail[g.phone] = g
    if (g.segment === 'woke') reminded[g.phone] = 'wx'
    const note = K.prefByTail[g.phone.slice(-4)]
    g.wines.forEach((w) => rows.push({
      slot: w.locker || '未编号', occupied: true, guest: g.name || '客人', phone: g.phone, tail: g.phone, wine: w.productName,
      remain: Math.max(1, Math.round((w.remain || 0) / 10)), expireDays: w.daysLeft, pref: (note && note.pref) || '', staff: '', _id: w.id,
    }))
  })
  ;(state as any).wakeLockers = rows
  ;(state as any).lockerRemindedGuests = reminded
}
export const wakeBusy = async (fn: () => Promise<void>) => { if (live.busy) return; live.busy = true; try { await fn() } catch (e) { fail(e) } finally { live.busy = false } }
// 续期：这位客人过期的那几瓶各延 days 天（后端只许店主延，别人点会照后端的话报错）
export function extendGuestLockers(tail: string, days: number) {
  return wakeBusy(async () => {
    const g = WAKE.byTail[tail]
    // 过了今天才算过期（跟后端一个口径：今天到期的不算）
    const ids = g ? g.wines.filter((w) => w.daysLeft < 0).map((w) => w.id) : []
    if (!ids.length) { showToast('这位客人没有过期的酒了', true); return }
    // 续之前先把这几瓶记下来：续完它们就不在临期名单里了，详情面板要拿着它们写"已续 N 天"的话术
    const bottles = ((state as any).wakeLockers || []).filter((l: any) => l.tail === tail && ids.includes(l._id)).map((l: any) => ({ ...l, expireDays: days }))
    await Api.extendWineBatch(ids, days)
    await loadWakeList()
    const name = (g && g.name) || '客人'
    // 换到这位客人的详情（续期小弹层跟着关掉），话术变成"刚帮你续了 N 天"
    if (bottles.length) openOverlay('LockerGuestDetailSheet', { g: { tail, phone: tail, guest: name, short: String(name).slice(0, 1), staff: '', lastSpend: 0, pref: bottles[0].pref || '', bottles, minDays: days, extended: true, extendedDays: days } })
    showToast(`已为 ${name} 续期 ${days} 天，可顺手复制微信人话通知 TA`)
  })
}
export function batchRenewExpired(days: number) {
  return wakeBusy(async () => {
    const ids = Object.values(WAKE.byTail).flatMap((g) => g.wines.filter((w) => w.daysLeft < 0).map((w) => w.id))
    if (!ids.length) { showToast('没有过期的酒', true); return }
    await Api.extendWineBatch(ids, days)
    await loadWakeList()
    showToast(`过期的 ${ids.length} 瓶都续了 ${days} 天`)
  })
}
// 复制了话术去微信发：记一条，3 天之内这位客人归到"已唤醒"
// how：'wx' 复制了微信话术（后端的渠道 3），'call' 打了电话（渠道 1）
export function markGuestWake(tail: string, how: string) {
  return wakeBusy(async () => {
    await Api.wakeMark(tail, how === 'call' ? 1 : 3)
    ;(state as any).lockerRemindedGuests = { ...(state as any).lockerRemindedGuests, [tail]: how === 'call' ? 'call' : 'wx' }
  })
}
// 发短信：短信通道还没开通（要买通道、要花钱），后端会回"短信还没开通"，照它的话提示，不假装发了
export function sendGuestWakeSms(tail: string) {
  return wakeBusy(async () => { await Api.wakeMark(tail, 2); (state as any).lockerRemindedGuests = { ...(state as any).lockerRemindedGuests, [tail]: 'sms' } })
}
export function batchSmsLockerTab(_tab: string, tails: string[]) {
  return wakeBusy(async () => { for (const t of tails || []) await Api.wakeMark(t, 2); await loadWakeList() })
}
export function setSmsAutoFallback(_on: boolean) {
  (state as any).smsAutoFallback = false
  showToast('短信还没开通，自动短信先开不了', true)
}
