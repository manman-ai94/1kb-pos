// 传照片（存酒时拍一张留底；以后小票留底也走这里）：选一张（choosePhoto）→ 能压就压 → 传到后端（uploadPhoto）→ 回 { id, url }。
// 三个端一份代码，只用 uni 自带的接口（chooseImage、getImageInfo、compressImage、uploadFile），不为哪一个端另写一套：
// - 小程序、App：uni.compressImage 压，质量 70，长边超过 1280 的缩到 1280；压不了、等太久就用原图
// - 网页版（H5，本机测试用）：uni 在网页版上没有 compressImage（本机装的 uni-app 3.0.0-5030420261029002 网页版的运行库里没有这个接口），
//   传原图；大于 4 MB 后端报"照片太大了，最多 4 MB"
// 后端一张最多 4 MB、只收 JPG、PNG、WEBP，不对时报"照片太大了，最多 4 MB""照片只能是 JPG、PNG 或 WEBP"，照原样抛出来。
// 上传带跟别的请求一样的登录凭证和店铺编号；凭证过期换一次再传，换不了退回登录页；后端回的包跟别的接口一样（{ code, data, msg }），
// 报错一样抛 ApiError，一样让"我是谁"过一会儿重取（用的是 utils/request.ts 导出的 authHeader、refresh、unwrap）。
// 质量、长边这两个数还没在真机上试过，以真机为准再调。小程序上线时，后端的域名要配进"uploadFile 合法域名"
import { API_BASE } from './config'
import { ApiError, authHeader, refresh, tokenNow, unwrap } from './request'
import { sessionGen } from './session'

/**
 * 后端存下的一张照片：编号（存酒、取酒、编辑时带上 photoId）和看图的地址（相对地址 /bar/photo/view?id=..&k=..）。
 * 地址要等照片挂到记录上（存了、取了、编辑了）才打得开，拍完的缩略图用本机那一张
 */
export interface PhotoSaved {
  id: number
  url: string
}

/** 压的时候 JPG 的质量（0 到 100） */
const QUALITY = 70
/** 压的时候长边最多多少像素 */
const LONG_SIDE = 1280
/** 压一张最多等多久（毫秒），等不到就传原图 */
const SHRINK_WAIT = 10000

/**
 * 拍一张，或者从相册选一张。回这张照片在本机的临时地址：可以直接当缩略图显示，再交给 uploadPhoto 传。
 * 点了取消回空；打不开（没给相机、相册权限之类）抛 ApiError。
 * 网页版靠浏览器告诉"取消了"，老一点的浏览器不告诉，这时一直不回：选照片之前别把面板锁住（"上传中"等选好了再显示）
 */
export function choosePhoto(): Promise<string | null> {
  return choosePhotos(1).then((list) => list[0] || null)
}

/** 1.0.9 #6：一次可选多张图片（最多 maxCount 张，默认 6 张），按选择顺序返回本机临时地址数组；点取消返回空数组 */
export function choosePhotos(maxCount = 6): Promise<string[]> {
  const count = Math.max(1, Math.min(9, Math.floor(Number(maxCount) || 1)))
  return new Promise((resolve, reject) => {
    uni.chooseImage({
      count,
      sizeType: ['compressed'],
      sourceType: ['camera', 'album'],
      success: (res) => {
        const paths = res.tempFilePaths
        if (Array.isArray(paths)) resolve(paths.filter(Boolean))
        else if (typeof paths === 'string' && paths) resolve([paths])
        else resolve([])
      },
      fail: (err: { errMsg?: string }) => {
        if (/cancel/i.test(err?.errMsg || '')) resolve([])
        else reject(new ApiError(-1, '打不开相机或相册'))
      }
    })
  })
}

/**
 * 传一张照片。path：上传的接口（比如存酒的 /bar/wine/photo-upload，见 api/bar.ts 的 uploadWinePhoto）；filePath：本机的临时地址（choosePhoto 回的）。
 * 先压（压不了用原图），再传；回后端存下的编号和看图地址。没传上抛 ApiError（话是后端的，或者"连不上服务器""照片没传上，请重拍"）
 */
export async function uploadPhoto(path: string, filePath: string): Promise<PhotoSaved> {
  const gen = sessionGen()
  const src = await shrink(filePath)
  const used = tokenNow()
  let json = await post(path, src)
  // 跟 request.ts 一个样：传的这一会儿别的请求已经把凭证换成新的了，就不再换，直接重传
  if (json?.code === 401 && ((gen === sessionGen() && !!tokenNow() && tokenNow() !== used) || (await refresh(gen)))) json = await post(path, src)
  return unwrap<PhotoSaved>(json, path, gen)
}

function post(path: string, filePath: string): Promise<any> {
  return new Promise((resolve, reject) => {
    uni.uploadFile({
      url: API_BASE + path,
      filePath,
      name: 'file',
      fileType: 'image',
      header: authHeader(),
      success: (res) => {
        try {
          resolve(typeof res.data === 'string' ? JSON.parse(res.data) : res.data)
        } catch {
          // 回的不是后端那种包（被网关、代理拦了）：413 是太大，别的就说没传上
          reject(new ApiError(-1, res.statusCode === 413 ? '照片太大了，最多 4 MB' : '照片没传上，请重拍'))
        }
      },
      fail: () => reject(new ApiError(-1, '连不上服务器'))
    })
  })
}

// ---------- 压 ----------

/** 压一张：回压好的那张的地址；没有压的接口（网页版）、压不了、等太久回原来的地址 */
function shrink(src: string): Promise<string> {
  return new Promise((resolve) => {
    let settled = false
    const finish = (out: string) => {
      if (settled) return
      settled = true
      clearTimeout(timer)
      resolve(out || src)
    }
    const timer = setTimeout(() => finish(src), SHRINK_WAIT)
    compress(src).then(finish, () => finish(src))
  })
}

/** 先量一下多大（长边超过 1280 才缩），再 uni.compressImage。没有这个接口（网页版）直接回原图 */
async function compress(src: string): Promise<string> {
  if (typeof (uni as any).compressImage !== 'function') return src
  const opts: UniNamespace.CompressImageOptions = { src, quality: QUALITY }
  const size = await imageSize(src).catch(() => null)
  if (size && Math.max(size.width, size.height) > LONG_SIDE) {
    // 只给长的那一边，另一边按比例
    if (size.width >= size.height) opts.compressedWidth = LONG_SIDE
    else opts.compressedHeight = LONG_SIDE
  }
  return new Promise((resolve, reject) => {
    uni.compressImage({
      ...opts,
      success: (res) => resolve(res.tempFilePath || src),
      fail: () => reject(new Error('compress'))
    })
  })
}

/** 照片看起来的宽和高：拍的时候手机横竖拿（orientation 是 left、right 开头的转了 90 度）的，宽高对调 */
function imageSize(src: string): Promise<{ width: number; height: number }> {
  return new Promise((resolve, reject) => {
    uni.getImageInfo({
      src,
      success: (res) => {
        const turned = /^(left|right)/.test(res.orientation || '')
        resolve(turned ? { width: res.height, height: res.width } : { width: res.width, height: res.height })
      },
      fail: () => reject(new Error('size'))
    })
  })
}
