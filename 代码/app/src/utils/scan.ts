// 扫码（团购券面板扫券码用）。uni.scanCode 官方写明 App 和微信小程序能用、网页版（H5）不能用
// （https://uniapp.dcloud.net.cn/api/system/barcode.html ，2026-11-30 查），所以用条件编译：一份代码三端都行，网页版不出"扫码"。
// 吧台接扫码枪的话，扫码枪就是一个键盘：光标放在券码框里扫一下就行，网页版也能用（推断，没实测）。
// 这台电脑没装微信开发者工具，小程序、App 上的扫码还没在真机上试过。

let can: boolean = true
// #ifdef H5
can = false
// #endif

/** 这一端能不能调相机扫码：App、小程序能；网页版不能（界面上就不出"扫码"） */
export const canScan = can

/**
 * 打开相机扫一个码，回扫出来的字（原样，没去空白）。
 * 只许用相机、不许从相册选图：截图里的券码可能已经换过。扫码那一屏点了取消回空字；别的失败（没给相机权限之类）报错。
 * 不能扫码的端直接回空字
 */
export function scanCode(): Promise<string> {
  if (!canScan) return Promise.resolve('')
  return new Promise((resolve, reject) => {
    uni.scanCode({
      onlyFromCamera: true,
      scanType: ['qrCode', 'barCode'],
      success: (res) => resolve(res.result || ''),
      fail: (err: { errMsg?: string }) => {
        if (/cancel/i.test(err?.errMsg || '')) resolve('')
        else reject(new Error('扫码没成功'))
      }
    })
  })
}
