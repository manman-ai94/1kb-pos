// 操作编号：同一次操作只做一次。
// 收款、退款、退单、赠送、点单、记现金支出这几样，每次"开始一次操作"（打开确认面板、点下单、点出码、点记上）生成一个编号，跟请求一起发。
// 同一次操作重试（网络断了再点一次）用同一个编号：后端认出做过了，原样返回上次的结果，不会收两次、退两次。
// 凭证过期时 request() 自动重发的是同一份数据，编号本来就不变。
// 同一个编号换了参数（退另一笔、换了金额）后端会报"操作编号重复了"：这时刷新页面、换一个新编号。

/** 生成一个操作编号：时间（36 进制）加随机数，30 位上下，不超过 36 位。不用 crypto：小程序里没有 */
export function rid(): string {
  let r = ''
  while (r.length < 20) r += Math.random().toString(36).slice(2)
  return `${Date.now().toString(36)}-${r.slice(0, 20)}`
}

/**
 * 一次操作用一个编号。
 * 开始一次操作时 fresh()（比如打开确认面板）；发请求时 get() 拿编号，没 fresh 过就现生成一个，之后一直是它；
 * 做成了、或者要做的事变了（换了金额、改了点的酒），done() 一下，下一次 get() 换新的。
 * 没做成（网络断了、报错）不要 done()，再点一次还是同一个编号。
 */
export function ridKeeper() {
  let current = ''
  let currentSig = ''
  return {
    get(sig?: string): string {
      const nextSig = sig == null ? '' : String(sig)
      if (!current || (nextSig && currentSig && nextSig !== currentSig)) {
        current = rid()
        currentSig = nextSig
      } else if (nextSig && !currentSig) {
        currentSig = nextSig
      }
      return current
    },
    fresh(sig?: string): string {
      current = rid()
      currentSig = sig == null ? '' : String(sig)
      return current
    },
    done() {
      current = ''
      currentSig = ''
    }
  }
}
