// 【v62 真数据层 · 更多页】交班盲盘、记一笔支出、存酒柜、提成明细。
import * as Api from '@/api/bar'
import { me, sessionGen } from '@/utils/session'
import { ridKeeper } from '@/utils/rid'
import { state, tmp, fmt, showToast, closeOverlay, openOverlay } from '../core'
import { K, fail, fen, hhmm, live, ord, yuan } from './shared'
import { refreshReservations, refreshTables, reshow, saveCustomerNote } from './tables'
import { refreshBoard, refreshBossBooks } from './board'
import { refreshLockers } from './wake'
import { refreshApprovalSummary } from './approval'

// ---------- 更多：交班盲盘、记一笔、存酒柜、提成 ----------
export const SH = { id: 0, pendingId: 0, cashExpense: 0 }
let shiftSeq = 0
let moreSeq = 0
let openingShift = false
export function resetShiftState() {
  shiftSeq++
  moreSeq++
  openingShift = false
  SH.id = 0
  SH.pendingId = 0
  SH.cashExpense = 0
  state.shift.closed = false
  ;(state.shift as any).pendingAccept = false
  ;(state.shift as any).pendingCount = 0
  ;(state.shift as any).actualCash = null
  state.shift.diff = 0
  ;(state.shift as any).closedAt = ''
  ;(state.shift as any).cashExpense = 0
}
export const dayName = (bizDate: string) => { const a = String(bizDate || '').split('-'); return a.length === 3 ? `${Number(a[1])}月${Number(a[2])}日 营业班` : '营业班' }
export async function refreshShift() {
  const seq = ++shiftSeq
  const gen = sessionGen()
  const info = await Api.getBlindInfo()
  if (seq !== shiftSeq || gen !== sessionGen() || !live.on) return
  SH.id = info.shiftId || 0
  SH.pendingId = info.pendingId || 0
  SH.cashExpense = yuan(info.cashExpense)
  ;(state.shift as any).cashExpense = SH.cashExpense
  state.shift.name = dayName(info.bizDate || info.pendingBizDate || me.bizDate)
  state.shift.pettyCash = yuan(info.floatAmount)
  state.shift.cashRefunds = yuan(info.cashRefund)
  // 交了班不卡营业（Gemini 验收第 2 项）：这一班交了就结束，下一班收第一笔钱时自动开。
  // 原型的 shift.closed 是"交了、等验收、全店停着"，真数据下没有这个状态了，一直是假；
  // 等老板验收的交班单另记在 pendingAccept 上（看板上的红点、风控里的验收卡片看它）
  state.shift.closed = false
  ;(state.shift as any).pendingAccept = !!info.pendingId
  ;(state.shift as any).pendingCount = (info as any).pendingCount || (info.pendingId ? 1 : 0)
  // 等验收的那一张（最早的）：有交班权限的人看得到实点和差额
  if ((state.shift as any).pendingAccept && me.perms.canShift) {
    const p = await Api.getPendingAccept().catch(() => null)
    if (seq !== shiftSeq || gen !== sessionGen() || !live.on) return
    if (p) { (state.shift as any).actualCash = yuan(p.cashCounted); state.shift.diff = yuan(p.cashDiff); (state.shift as any).closedAt = (p.bizDate ? dayName(p.bizDate).replace(' 营业班', '') + ' ' : '') + (p.closedAt ? hhmm(p.closedAt) : '') }
  }
}
export async function refreshMore() {
  const seq = ++moreSeq
  const gen = sessionGen()
  const stale = () => seq !== moreSeq || gen !== sessionGen() || !live.on
  await refreshShift()
  if (stale()) return
  const jobs: Promise<any>[] = []
  // 0.9.10 老板有记账账本权限时，state.expenses 由 refreshBossBooks() 独占写入全量账本，禁止本班现金接口竞态覆盖非现金支出
  const bossOwnsLedger = state.role === 'boss' && me.modules.includes('ledger') && me.perms.canSeeBooks
  if (!bossOwnsLedger) {
    jobs.push(Api.getShiftCurrent().then((s: any) => {
      if (stale()) return
      state.expenses = ((s && s.expenses) || []).filter((e: any) => !e.removedAt).map((e: any) => ({
        id: 'c' + e.id, cat: CASH_CAT[e.category] || '其他', amt: yuan(e.amount), note: e.note || '', staff: e.spentByName, time: hhmm(e.spentAt), isCash: true,
      }))
    }).catch(() => { if (!stale()) state.expenses = [] }))
  }
  if (me.modules.includes('wine') || me.modulesOff.includes('wine')) jobs.push(refreshLockers().catch(() => {}))
  if (me.modules.includes('perf')) jobs.push(refreshCommissions().catch(() => {}))
  jobs.push(refreshReservations().catch(() => {}))
  await Promise.all(jobs)
}
export const CASH_CAT: Record<number, string> = { 1: '进货', 2: '冰块水果', 3: '维修', 4: '其他' }

export async function openShiftCloseModal() {
  if (openingShift) return
  openingShift = true
  const gen = sessionGen()
  try {
    const need: Promise<any>[] = [refreshShift().catch(() => {})]
    if (!state.tables.length) need.push(refreshTables().catch(() => {}))
    if (need.length) await Promise.all(need)
    if (gen !== sessionGen() || !live.on) return
    if (!SH.id) return showToast('现在没有开着的班（收下一笔钱时会自动开班）', true)
    const activeCnt = state.tables.filter((t: any) => ['occupied', 'precheck', 'claim'].includes(t.status)).length
    const clearCnt = state.tables.filter((t: any) => t.status === 'pending_clear').length
    ;(tmp as any).blindCashInput = ''
    // 盲盘：应有现金不取、不给（后端也不回给店员）
    openOverlay('ShiftCloseModal', { activeCnt, clearCnt, cashExp: SH.cashExpense, expectedCash: 0 })
  } finally {
    openingShift = false
  }
}
export async function commitBlindShift() {
  const actual = Number((tmp as any).blindCashInput)
  if (isNaN(actual) || (tmp as any).blindCashInput === '' || actual < 0) return showToast('请输入实点现金金额', true)
  if (live.busy) return
  live.busy = true
  try {
    const diff = yuan(await Api.blindCloseShift(SH.id, fen(actual)))
    await refreshShift()
    closeOverlay()
    showToast(`交班完成 · 现金差额 ${fmt(diff)} · 交班单已留给老板验收`, diff !== 0)
  } catch (e) { fail(e); refreshShift().catch(() => {}) } finally { live.busy = false }
}
export async function acceptShiftAndOpenNew(keepOpen = false): Promise<boolean> {
  if (live.busy) return false
  live.busy = true
  const gen = sessionGen()
  try {
    if (!SH.pendingId) await refreshShift().catch(() => {})
    if (gen !== sessionGen() || !live.on || !SH.pendingId) return false
    // 验收只是老板签字留痕、消红点，不开班也不卡开班
    await Api.acceptShift(SH.pendingId)
    await refreshShift()
    if (!keepOpen && !(state.shift as any).pendingAccept) closeOverlay()
    showToast((state.shift as any).pendingAccept ? `已验收 · 还有 ${(state.shift as any).pendingCount} 张交班单待验收` : '已验收交班单')
    return true
  } catch (e) { fail(e); return false } finally { live.busy = false }
}

export const expRid = ridKeeper()
export async function commitAddExpense() {
  const amt = Number((tmp as any).expAmt) || 0
  if (amt <= 0 || live.busy) return
  live.busy = true
  try {
    // 类别：1 进货 2 冰块水果 3 维修 4 其他（面板上选的，默认其他）
    const cat = [1, 2, 3, 4].includes(Number((tmp as any).expCat)) ? Number((tmp as any).expCat) : 4
    await Api.addShiftExpense(fen(amt), cat, String((tmp as any).expNote || '').slice(0, 50) || undefined, expRid.get())
    expRid.done()
    await refreshMore()
    if (state.role === 'boss') refreshBossBooks().catch(() => {}) // 同步刷新今日实收与全量支出账本
    closeOverlay()
    showToast(`已记现金支出 ${fmt(amt)}`)
  } catch (e: any) { if (e && e.code === Api.REQUEST_ID_REUSED) expRid.done(); fail(e) } finally { live.busy = false }
}

export function openNewLockerModal(slot: string, fromTable?: string, presetWines?: any) {
  const canStoreOther = live.on
    ? !!(me.owner || (me.perms && me.perms.extPerms && me.perms.extPerms.tableWineStore !== false && me.perms.extPerms.tableWineStoreOther === true))
    : state.role === 'boss'
  if (!fromTable && !canStoreOther) {
    return showToast('无「其他存酒」权限，请从已开台桌台操作存酒', true)
  }
  ;(tmp as any).nlGuest = ''; (tmp as any).nlPhone = ''; (tmp as any).nlPref = ''; (tmp as any).nlOrderId = 0
  const initItems: { productId?: number; name: string; qty: number; maxQty?: number; specText?: string; fromOrder?: boolean; fromTake?: boolean; lockerId?: number; remain?: number; origRemain?: number; origSlot?: string; storagePolicy?: number }[] = []
  if (Array.isArray(presetWines) && presetWines.length) {
    presetWines.forEach((w: any) => {
      if (!w || !w.name) return
      const addQty = Math.max(1, Number(w.qty) || 1)
      const addMax = w.maxQty != null ? Math.max(1, Number(w.maxQty) || 1) : undefined
      const lockerId = Number(w.lockerId || w._lockerId) || 0
      // 取酒回存按原瓶 lockerId 独立成项，绝不与本桌新点同名酒合并；同款酒水须严格按 specText 隔离防多规格错并（L3 Helium P1-4）
      const exist = lockerId > 0
        ? initItems.find((x) => x.lockerId === lockerId)
        : initItems.find((x) => !x.lockerId
            && (x.specText || '') === (w.specText || '')
            && !!x.fromOrder === !!w.fromOrder
            && ((w.productId && x.productId === w.productId) || (!w.productId && x.name === w.name)))
      if (exist) {
        if (!lockerId) {
          if (exist.maxQty != null && addMax != null) exist.maxQty = Math.min(99, exist.maxQty + addMax)
          else if (addMax == null) exist.maxQty = undefined
          exist.qty = Math.min(exist.maxQty || 99, exist.qty + addQty)
        }
      } else {
        const rawPct = w._remain != null ? Number(w._remain)
          : (w.remain != null ? (Number(w.remain) > 0 && Number(w.remain) <= 10 ? Number(w.remain) * 10 : Number(w.remain)) : 100)
        const safePct = Number.isFinite(rawPct) && rawPct >= 10 && rawPct <= 100 ? Math.round(rawPct / 10) * 10 : 100
        initItems.push({
          productId: w.productId || undefined,
          name: String(w.name),
          qty: lockerId > 0 ? 1 : Math.min(99, addMax != null ? Math.min(addMax, addQty) : addQty),
          maxQty: lockerId > 0 ? 1 : addMax,
          specText: w.specText || undefined,
          fromOrder: lockerId > 0 ? false : !!w.fromOrder,
          fromTake: !!w.fromTake || lockerId > 0,
          lockerId: lockerId > 0 ? lockerId : undefined,
          remain: safePct,
          origRemain: safePct,
          origSlot: w.origSlot || w._lockerSlot || undefined,
          storagePolicy: w.storagePolicy != null ? Number(w.storagePolicy) : undefined,
        })
      }
    })
  } else if (typeof presetWines === 'string' && presetWines.trim()) {
    initItems.push({ name: presetWines.trim(), qty: 1 })
  }
  if (fromTable) {
    const t: any = state.tables.find((x: any) => x.id === fromTable)
    const sb = t && (t.subBills[state.activeSubBillIdx] || t.subBills[0])
    if (sb && sb._orderId) (tmp as any).nlOrderId = Number(sb._orderId) || 0
    if (!initItems.length && t) {
      const bottle = (t.subBills || []).flatMap((s: any) => s.items).find((i: any) => i.isBottle && !i._wine && !i.voided)
      if (bottle) initItems.push({ productId: bottle._pid || undefined, name: bottle.name, qty: Math.min(99, Math.max(1, Number(bottle.qty) || 1) * Math.max(1, Number(bottle._unitRatio) || 1)), specText: bottle._specText || undefined, fromOrder: true })
    }
    if (t && t._cname) (tmp as any).nlGuest = t._cname
    if (t && t.reservePhone && /^1\d{10}$/.test(String(t.reservePhone))) (tmp as any).nlPhone = String(t.reservePhone)
  }
  // 1.0.1 PM-Bug#1：取酒回存优先带入原存酒卡上的客人称呼与完整手机号（如有）
  const firstTake = initItems.find((x) => x.lockerId && x.lockerId > 0)
  if (firstTake) {
    const lk: any = (state.lockers || []).find((l: any) => l && l._id === firstTake.lockerId)
    if (lk) {
      if (!(tmp as any).nlGuest && lk.guest) (tmp as any).nlGuest = lk.guest
      if (!(tmp as any).nlPhone && lk.phone && /^1\d{10}$/.test(String(lk.phone))) (tmp as any).nlPhone = String(lk.phone)
    }
  }
  ;(tmp as any).nlItems = initItems
  ;(tmp as any).nlWine = initItems.map((x) => x.name).join('、')
  openOverlay('NewLockerModal', { slot, fromTable })
}
export const storeRid = ridKeeper()
export async function commitNewLocker(slot: string) {
  if (live.busy) return
  const items: any[] = Array.isArray((tmp as any).nlItems) ? (tmp as any).nlItems.filter((x: any) => x && x.name && (Number(x.qty) || 0) > 0) : []
  const rawGuest = String((tmp as any).nlGuest || '').trim(), phone = String((tmp as any).nlPhone || '').trim()
  if (!items.length) return showToast('请先从酒水单选择要存的酒水', true)
  const invalidTake = items.find((x: any) => x.fromTake && !(Number(x.lockerId) > 0))
  if (invalidTake) return showToast(`「${invalidTake.name}」原存酒编号异常，请刷新桌台后重试`, true)
  const takeReturnItems = items.filter((x: any) => x.fromTake && Number(x.lockerId) > 0)
  const newStoreItems = items.filter((x: any) => !(x.fromTake && Number(x.lockerId) > 0))
  // 1.0.1 PM-Bug#1 + Helium P1-#1：仅当存在新存酒项时校验 11 位手机号；纯取酒回存沿用原瓶客信息直接归柜（非店主看不到完整手机号也能回存）
  if (newStoreItems.length && !/^1\d{10}$/.test(phone)) return showToast('请先填 11 位手机号（必填）', true)
  const resolvedNew: { productId: number; productName?: string; specText?: string; fromOrder?: boolean; count: number; remain?: number }[] = []
  for (const x of newStoreItems) {
    let pid = Number(x.productId) || 0
    if (!pid) {
      const hit: any = (state.menu || []).find((m: any) => !m.isGroupPkg && m.name === x.name && m._id)
      pid = hit ? Number(hit._id) || 0 : 0
    }
    if (!pid) return showToast(`「${x.name}」未匹配到酒水单商品，请从酒水单重新选择`, true)
    const rv = x.remain == null ? 100 : Number(x.remain)
    if (!Number.isInteger(rv) || rv < 10 || rv > 100 || rv % 10 !== 0) {
      return showToast(`「${x.name}」余量参数无效，请重新选择`, true)
    }
    resolvedNew.push({
      productId: pid,
      productName: x.name,
      specText: x.specText || undefined,
      fromOrder: !!x.fromOrder,
      count: Math.min(99, Math.max(1, Number(x.qty) || 1)),
      remain: rv,
    })
  }
  const guest = rawGuest || (phone.length >= 4 ? '尾号' + phone.slice(-4) : '客人')
  const orderId = Number((tmp as any).nlOrderId) || 0
  const lockerArg = slot === '新存' || slot === '未编号' ? undefined : slot
  live.busy = true
  let returnedCnt = 0
  try {
    const baseRid = storeRid.get()
    // 1) 取酒回存项：逐瓶原瓶归位（幂等键绑定稳定 lockerId 防删项错位；清空 inUseOrderId、保留原余量不虚增为整支）
    for (let idx = 0; idx < takeReturnItems.length; idx++) {
      const tk = takeReturnItems[idx]
      const lid = Number(tk.lockerId)
      const rId = baseRid ? `${baseRid.slice(0, 20)}:w${lid}`.slice(0, 36) : undefined
      await Api.returnWineToLocker({
        id: lid,
        orderId: orderId > 0 ? orderId : undefined,
        remain: tk.remain != null ? Number(tk.remain) : undefined,
        locker: lockerArg,
        requestId: rId,
      })
      returnedCnt++
    }
    // 2) 新存酒项：走原有批量入柜接口
    if (resolvedNew.length) {
      await Api.storeWineBatch({
        orderId: orderId > 0 ? orderId : undefined,
        customerName: guest,
        customerPhone: phone,
        items: resolvedNew,
        locker: lockerArg,
        requestId: baseRid,
      })
    }
    storeRid.done()
    const pref = String((tmp as any).nlPref || '').trim().slice(0, 60)
    if (pref && /^1\d{10}$/.test(phone)) {
      await Api.saveCustomerNote({ tail: phone.slice(-4), name: guest, pref }).catch(() => {})
      K.prefByTail[phone.slice(-4)] = { name: guest, pref }
    }
    await Promise.all([refreshLockers(), refreshTables(), resolvedNew.length ? refreshApprovalSummary() : Promise.resolve()])
    closeOverlay()
    const apprSum: any = (state as any).approvalSummary
    const needWineAudit = !!(resolvedNew.length && apprSum && apprSum.wineAuditRequired && !apprSum.canAuditWine)
    if (takeReturnItems.length && !resolvedNew.length) {
      showToast(`已将 ${takeReturnItems.length} 瓶取用存酒原瓶归柜`)
    } else if (takeReturnItems.length && resolvedNew.length) {
      const newQty = resolvedNew.reduce((s, x) => s + x.count, 0)
      showToast(needWineAudit ? `已原瓶归柜 ${takeReturnItems.length} 瓶，另 ${newQty} 支已提交入库审核` : `已原瓶归柜 ${takeReturnItems.length} 瓶，并新存 ${newQty} 支`)
    } else {
      const totalQty = resolvedNew.reduce((s, x) => s + x.count, 0)
      showToast(needWineAudit ? `已提交存酒入库审核（共 ${totalQty} 支），通过后入柜` : `已登记存酒 ${resolvedNew.length} 款（共 ${totalQty} 支）`)
    }
  } catch (e: any) {
    if (e && e.code === Api.REQUEST_ID_REUSED) storeRid.done()
    if (returnedCnt > 0) Promise.all([refreshLockers(), refreshTables()]).catch(() => {})
    fail(e)
  } finally { live.busy = false }
}
export function openLockerCardModal(slot: string) {
  const l: any = state.lockers.find((x: any) => x.slot === slot)
  if (!l || !l.occupied) return
  ;(tmp as any).verifyPhone = '' // 手机号要客人现报，不预填（后端核对）
  ;(tmp as any).keepRemain = Math.max(1, l.remain - 2) // 取完还剩几成：先选上"少 2 成"（原型的做法），店员可以改
  openOverlay('LockerCardModal', { slot })
}
export const takeRid = ridKeeper()
export async function pickUpLocker(slot: string, full: boolean) {
  const act: any = (tmp as any).activeLockerCard
  const l: any = (act && act.slot === slot) ? act : state.lockers.find((x: any) => x.slot === slot)
  if (!l || live.busy) return
  const phone = String((tmp as any).verifyPhone || '').trim()
  if (!/^1\d{10}$/.test(phone)) return showToast('请输入客人报的 11 位手机号', true)
  // 取酒留余量：取完以后还剩几成，店员在黑卡上点选（1 成到比现在少 1 成）；没选的照原型少 2 成、最少留 1 成
  const keep = Number((tmp as any).keepRemain)
  const after = full ? 0 : (keep >= 1 && keep < l.remain ? keep : Math.max(1, l.remain - 2)) * 10
  if (!full && after >= l._remain) return showToast('只剩 0.1 支了，请点"全部取完"', true)
  live.busy = true
  try {
    await Api.takeWine(l._id, after, phone, undefined, takeRid.get())
    takeRid.done()
    ;(tmp as any).activeLockerCard = null
    ;(state as any)._wineDirtySeq = ((state as any)._wineDirtySeq || 0) + 1
    await refreshLockers()
    closeOverlay()
    showToast(full ? `${slot} 已核验全部取完` : `${slot} 已取酒 · 余瓶 0.${Math.max(1, Math.min(9, Math.round(after / 10)))} 支继续存柜`)
  } catch (e: any) { if (e && e.code === Api.REQUEST_ID_REUSED) takeRid.done(); fail(e) } finally { live.busy = false }
}
export async function l_extend(slot: string) {
  const act: any = (tmp as any).activeLockerCard
  const l: any = (act && act.slot === slot) ? act : state.lockers.find((x: any) => x.slot === slot)
  if (!l || live.busy) return
  live.busy = true
  try {
    await Api.extendWine(l._id, 30, l._expireAt)
    ;(tmp as any).activeLockerCard = null
    ;(state as any)._wineDirtySeq = ((state as any)._wineDirtySeq || 0) + 1
    await refreshLockers()
    showToast(`${slot} 已延期 30 天`)
  } catch (e) { fail(e) } finally { live.busy = false }
}
export function quickBottleCheckInFromTable(tid: string, presetWines?: any) {
  if (!me.modules.includes('wine')) return showToast('这家店没开通存酒', true)
  openNewLockerModal('新存', tid, presetWines)
}

// 提成：一行一行（每次结清里记在我名下的每一样酒），退款扣回、反结账冲回各是一行负数
export async function refreshCommissions() {
  const lines = await Api.getPerfMineLines()
  state.commissions = lines.map((l) => ({
    item: l.kind === 'sale'
      ? `${l.name}${l.quantity > 1 ? ' ×' + l.quantity : ''}`
      : l.kind === 'promo_sale'
        ? `促销 · ${l.name}${l.quantity > 1 ? ' ×' + l.quantity : ''}`
        : l.kind === 'topup'
          ? (l.name || '会员充值')
          : l.kind === 'topup_undo'
            ? `撤回充值 · ${l.name || '会员充值'}`
            : l.kind === 'refund'
              ? `退款扣回 · ${l.name || ''}`
              : '反结账冲回',
    table: l.tableNo, staff: me.nickname, time: l.at ? hhmm(l.at) : '',
    rule: l.kind === 'topup'
      ? `${l.rateBp / 100}% · 充值入账`
      : l.kind === 'promo_sale'
        ? (l.promoMode === 3 ? `促销固定+${l.rateBp / 100}% · 已入账` : l.fixed ? '促销固定 · 已入账' : l.rateBp > 0 ? `促销 ${l.rateBp / 100}% · 已入账` : '促销提成 · 已入账')
        : l.kind !== 'sale'
          ? '扣回'
          : l.fixed
            ? '按份固定 · 已入账'
            : `${l.rateBp / 100}% · 已入账`,
    earn: yuan(l.commission),
    _kind: l.kind,
  }))
}

export async function unlinkActiveTable() {
  const o = ord(state.activeTableId as any)
  if (!o || live.busy) return
  live.busy = true
  try { await Api.unlinkOrder(o.id); await refreshTables(); reshow(); showToast('已解除联台') } catch (e) { fail(e) } finally { live.busy = false }
}
