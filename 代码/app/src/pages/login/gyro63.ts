// 6.3 登录页的「3D 陀螺仪反重力」背景：照母本（界面稿/6.3-全端升级方案/1kb_v63_studio.html）的
// initV63AgParticles()、project3DPoint()、drawGyroOrbitRings()、drawLogin63V2GyroAntigravity() 原样搬的，画法、系数一个没改。
// 这个文件只管"算"和"画"，不碰页面：画在哪块画布上、谁来喊下一帧、倾斜值从哪来（手机的加速度计 / 网页的鼠标），都在 index.vue 里。
// 跟母本不一样的只有三处（都不是画法）：
//   1. 母本在画的函数里直接改页面元素的 style；这里把同样的几条 style 算成字符串交出去（gyroStyles），由页面按每秒二十来次绑到模板上
//   2. 母本的"演练手腕倾斜"按钮（demoUntil）是原型工具栏里的，真页面没有，没搬
//   3. 有真传感器时，母本就不再自己漂了；这里照任务要求叠一层很轻的 8 字微浮（DRIFT_WITH_SENSOR），手机放着不动画面也是活的

// 倾斜的状态：tx / ty 是目标（-1 到 1，左右 / 前后），cx / cy 是弹簧平滑以后现在的值，vx / vy 是速度
export const gyro: any = { tx: 0, ty: 0, cx: 0, cy: 0, vx: 0, vy: 0, hasHardware: false, ptrActive: false, hx: 0, hy: 0 }
// 有真传感器时叠多少自动微浮（母本没有传感器时是 1 倍）
const DRIFT_WITH_SENSOR = 0.2

let particles: any[] = []
export function resetParticles() { particles = [] }

function initV63AgParticles(W: number, H: number) {
  // 两层：A 是绕着标志转的斜星环（116 条），B 是外面一圈球形的失重星场（66 条）
  const list: any[] = []
  const scaleR = Math.min(W * 0.44, 170)

  const ringCount = 116
  for (let i = 0; i < ringCount; i++) {
    const phi = i * 2.39996323
    const band = Math.sqrt((i + 0.5) / ringCount)
    const radius = 84 + band * (scaleR * 0.96)
    const ySpread = (((i * 37) % 100) / 100 - 0.5) * (46 + band * 54)
    const isCrimson = (i % 5 === 0) || (Math.cos(phi) > 0.42 && i % 3 === 0)
    const tiltX = -0.34 + (((i * 17) % 19) / 19 - 0.5) * 0.24
    const tiltZ = 0.16 + (((i * 23) % 13) / 13 - 0.5) * 0.18
    list.push({
      shell: 'ring',
      phi,
      radius,
      yOff: ySpread,
      tiltX,
      tiltZ,
      orbitSpd: (i % 7 === 0 ? -1 : 1) * (0.12 + (i % 9) * 0.016),
      len: 4.0 + (i % 4) * 1.85,
      thick: 1.05 + (i % 2) * 0.52,
      phase: i * 0.71,
      crimson: isCrimson
    })
  }

  const sphereCount = 66
  for (let j = 0; j < sphereCount; j++) {
    const u = ((j + 0.5) / sphereCount) * 2 - 1
    const theta = j * 2.39996323
    const radXY = Math.sqrt(Math.max(0, 1 - u * u))
    const R = scaleR * (0.94 + ((j * 29) % 17) * 0.032)
    const bx = radXY * Math.cos(theta) * R * 1.16
    const by = u * Math.min(H * 0.36, 265) + 38
    const bz = radXY * Math.sin(theta) * R * 0.92
    list.push({
      shell: 'sphere',
      bx, by, bz,
      orbitSpd: 0.055 + (j % 5) * 0.012,
      len: 3.0 + (j % 3) * 1.55,
      thick: 0.9 + (j % 2) * 0.42,
      phase: j * 1.13,
      crimson: j % 5 === 0
    })
  }
  particles = list
}

function project3DPoint(x: number, y: number, z: number, rotY: number, rotX: number, cx: number, cy: number, fov: number) {
  // 先绕 Y 轴转（手机左右歪），再绕 X 轴转（手机前后仰）
  const cosY = Math.cos(rotY), sinY = Math.sin(rotY)
  const x1 = x * cosY + z * sinY
  const z1 = -x * sinY + z * cosY

  const cosX = Math.cos(rotX), sinX = Math.sin(rotX)
  const y2 = y * cosX - z1 * sinX
  const z2 = y * sinX + z1 * cosX

  const safeZ = Math.min(fov - 90, z2)
  const s = fov / (fov - safeZ)
  return { sx: cx + x1 * s, sy: cy + y2 * s, z: z2, s }
}

function drawGyroOrbitRings(ctx: any, cx: number, cy: number, rotY: number, rotX: number, fov: number, rx: number, ry: number, tiltX: number, tiltZ: number, strokeColor: string, isFront: boolean) {
  const segs = 72
  ctx.save()
  ctx.strokeStyle = strokeColor
  ctx.lineWidth = isFront ? 0.72 : 0.55
  let drawing = false
  for (let i = 0; i <= segs; i++) {
    const a = (i / segs) * Math.PI * 2
    const x = Math.cos(a) * rx
    const y = 0
    const z = Math.sin(a) * ry
    const y1 = y * Math.cos(tiltX) - z * Math.sin(tiltX)
    const z1 = y * Math.sin(tiltX) + z * Math.cos(tiltX)
    const x2 = x * Math.cos(tiltZ) - y1 * Math.sin(tiltZ)
    const y2 = x * Math.sin(tiltZ) + y1 * Math.cos(tiltZ)

    const p = project3DPoint(x2, y2, z1, rotY, rotX, cx, cy, fov)
    const want = isFront ? (p.z >= 0) : (p.z < 0)
    if (want) {
      if (!drawing) { ctx.beginPath(); ctx.moveTo(p.sx, p.sy); drawing = true }
      else ctx.lineTo(p.sx, p.sy)
    } else if (drawing) {
      ctx.stroke()
      drawing = false
    }
  }
  if (drawing) ctx.stroke()
  ctx.restore()
}

// 每一帧先走这一步：定目标、过一遍弹簧，交出这一帧的倾斜值（母本 drawLogin63V2GyroAntigravity 的第 1 段）
export function stepGyro(t: number) {
  const autoX = Math.sin(t * 0.68) * 0.42 + Math.sin(t * 0.31) * 0.14
  const autoY = Math.cos(t * 0.52) * 0.32
  if (gyro.hasHardware && !gyro.ptrActive) {
    // 真传感器：读数（hx / hy）上叠一层很轻的 8 字微浮
    gyro.tx = Math.max(-1, Math.min(1, gyro.hx + autoX * DRIFT_WITH_SENSOR))
    gyro.ty = Math.max(-1, Math.min(1, gyro.hy + autoY * DRIFT_WITH_SENSOR))
  } else if (!gyro.ptrActive && !gyro.hasHardware) {
    gyro.tx = autoX
    gyro.ty = autoY
  }

  // 带阻尼的弹簧：倾斜跟手，但有一点"沉"
  gyro.vx += (gyro.tx - gyro.cx) * 0.11
  gyro.vy += (gyro.ty - gyro.cy) * 0.11
  gyro.vx *= 0.76
  gyro.vy *= 0.76
  gyro.cx += gyro.vx
  gyro.cy += gyro.vy

  const gx = Math.max(-1.15, Math.min(1.15, gyro.cx))
  const gy = Math.max(-1.15, Math.min(1.15, gyro.cy))
  return { gx, gy }
}

// 标志、光晕、口号、地平光丝高光块跟着倾斜动的那几条 style（母本第 2 段，系数原样）
export function gyroStyles(gx: number, gy: number, t: number) {
  const floatY = Math.sin(t * 1.15) * 3.2
  const rotYDeg = gx * 14.5
  const rotXDeg = -gy * 10.5
  const shX = (-gx * 14).toFixed(1)
  const shY = (18 - gy * 10).toFixed(1)
  const bright = (1 + Math.abs(gx) * 0.06 + Math.max(0, -gy) * 0.05).toFixed(3)
  return {
    stage: `transform: translate3d(${(gx * 5.5).toFixed(2)}px, ${(gy * 4.5 + floatY).toFixed(2)}px, 0) rotateX(${rotXDeg.toFixed(2)}deg) rotateY(${rotYDeg.toFixed(2)}deg);`,
    aura: `transform: translate3d(${(-gx * 16).toFixed(2)}px, ${(-gy * 12).toFixed(2)}px, -28px);`,
    logo: `filter: drop-shadow(${shX}px ${shY}px 28px rgba(0, 0, 0, 0.90)) brightness(${bright});`,
    // 口号在更靠前的平面上（Z +22），一歪就跟标志错开，有真的前后感
    slogan: `transform: translate3d(${(gx * 7.5).toFixed(2)}px, ${(gy * 4.2).toFixed(2)}px, 22px);`,
    glint: `transform: translate3d(${(gx * 76).toFixed(1)}px, 0, 0);`
  }
}

// 画一帧（母本第 3 到 6 段）。ctxBack 是标志后面那层画布，ctxFront 是标志前面那层；只有一块画布时两个传同一个
export function drawLogin63V2GyroAntigravity(ctxBack: any, ctxFront: any, W: number, H: number, cx: number, cy: number, rubyX: number, rubyY: number, t: number, gx: number, gy: number) {
  if (!particles.length) initV63AgParticles(W, H)

  // 3. 镜头角度、开场从外往里收拢
  const rotY = gx * 0.34
  const rotX = -gy * 0.26
  const fov = 460
  const openEase = Math.min(1, t / 0.95)
  const expand = 1 + Math.pow(1 - openEase, 2.6) * 0.48
  const breath = 1 + Math.sin(t * 0.85) * 0.025

  // 4. 后层：标志后面的绯红光核 + 星环的后半圈
  const rbX = rubyX - gx * 10
  const rbY = rubyY - gy * 7
  ctxBack.save()
  const rg = ctxBack.createRadialGradient(rbX, rbY, 3, rbX, rbY, 68)
  rg.addColorStop(0, 'rgba(229, 57, 85, 0.26)')
  rg.addColorStop(0.48, 'rgba(196, 37, 61, 0.08)')
  rg.addColorStop(1, 'rgba(196, 37, 61, 0)')
  ctxBack.fillStyle = rg
  ctxBack.beginPath(); ctxBack.arc(rbX, rbY, 68, 0, Math.PI * 2); ctxBack.fill()
  ctxBack.restore()

  const rMain = Math.min(W * 0.42, 162) * breath
  drawGyroOrbitRings(ctxBack, cx, cy, rotY, rotX, fov, rMain, rMain * 0.78, -0.34, 0.16, 'rgba(218, 225, 240, 0.08)', false)
  drawGyroOrbitRings(ctxBack, cx, cy, rotY, rotX, fov, rMain * 0.78, rMain * 0.62, 0.28, -0.22, 'rgba(229, 57, 85, 0.08)', false)

  // 5. 所有微短线：算出 3D 位置、投到屏幕上，按前后分到两层画布
  ctxBack.save()
  ctxFront.save()
  ctxBack.lineCap = 'round'
  ctxFront.lineCap = 'round'

  for (let i = 0; i < particles.length; i++) {
    const p = particles[i]
    let x, y, z, tx, ty, tz

    if (p.shell === 'ring') {
      const ang = p.phi + t * p.orbitSpd
      const r = p.radius * expand * breath
      const x0 = Math.cos(ang) * r
      const y0 = p.yOff + Math.sin(t * 0.95 + p.phase) * 4.5
      const z0 = Math.sin(ang) * r * 0.78
      const dx0 = -Math.sin(ang) * 14
      const dy0 = 0
      const dz0 = Math.cos(ang) * 14 * 0.78

      const cX = Math.cos(p.tiltX), sX = Math.sin(p.tiltX)
      const cZ = Math.cos(p.tiltZ), sZ = Math.sin(p.tiltZ)
      const y1 = y0 * cX - z0 * sX
      const z1 = y0 * sX + z0 * cX
      x = x0 * cZ - y1 * sZ
      y = x0 * sZ + y1 * cZ
      z = z1

      const dy1 = dy0 * cX - dz0 * sX
      const dz1 = dy0 * sX + dz0 * cX
      tx = x + (dx0 * cZ - dy1 * sZ)
      ty = y + (dx0 * sZ + dy1 * cZ)
      tz = z + dz1
    } else {
      const ang = t * p.orbitSpd
      const cA = Math.cos(ang), sA = Math.sin(ang)
      x = (p.bx * cA + p.bz * sA) * expand
      y = (p.by + Math.sin(t * 0.8 + p.phase) * 5.0) * expand
      z = (-p.bx * sA + p.bz * cA) * expand
      tx = x + (-p.bx * sA + p.bz * cA) * 0.08
      ty = y + Math.cos(t * 0.8 + p.phase) * 2.5
      tz = z + (-p.bx * cA - p.bz * sA) * 0.08
    }

    const pr = project3DPoint(x, y, z, rotY, rotX, cx, cy, fov)
    const prNext = project3DPoint(tx, ty, tz, rotY, rotX, cx, cy, fov)

    const isFront = pr.z >= 14 && pr.sy < H * 0.57
    // 远的暗、细，近的亮、清楚
    const depthNorm = Math.max(0.18, Math.min(1.25, (pr.z + 170) / 310))
    // 下面登录区：星光慢慢淡下去，不是一刀切
    const bottomMask = pr.sy > H * 0.62 ? Math.max(0.18, 1 - (pr.sy - H * 0.62) / (H * 0.34)) : 1

    // 标志和口号中间的护眼静区：后层的线到这里变暗，前层的线只在外圈出现，不挡字
    const dLogo = Math.hypot((pr.sx - cx) / 118, (pr.sy - (cy - 4)) / 54)
    const dSlogan = Math.hypot((pr.sx - cx) / 86, (pr.sy - (cy + 62)) / 20)
    const nearCore = Math.min(dLogo, dSlogan * 1.12)
    const coreMask = isFront
      ? Math.min(1, Math.max(0.0, (nearCore - 0.72) / 0.42))
      : Math.min(1, Math.max(0.14, (nearCore - 0.48) / 0.55))

    const twinkle = 0.86 + 0.14 * Math.sin(t * 1.7 + p.phase)
    const alpha = Math.min(0.92, (0.16 + 0.56 * depthNorm) * twinkle * bottomMask * coreMask)
    if (alpha < 0.025) continue

    const ang2d = Math.atan2(prNext.sy - pr.sy, prNext.sx - pr.sx)
    const half = p.len * 0.5 * pr.s
    const lw = Math.max(0.75, p.thick * pr.s)

    const targetCtx = isFront ? ctxFront : ctxBack
    targetCtx.strokeStyle = p.crimson
      ? `rgba(238, 66, 96, ${alpha.toFixed(3)})`
      : `rgba(218, 226, 242, ${(alpha * (isFront ? 0.94 : 0.78)).toFixed(3)})`
    targetCtx.lineWidth = lw
    targetCtx.beginPath()
    targetCtx.moveTo(pr.sx - Math.cos(ang2d) * half, pr.sy - Math.sin(ang2d) * half)
    targetCtx.lineTo(pr.sx + Math.cos(ang2d) * half, pr.sy + Math.sin(ang2d) * half)
    targetCtx.stroke()
  }

  ctxBack.restore()
  ctxFront.restore()

  // 6. 前层：星环的前半圈 + 两颗沿着轨道滑的微星（一颗铂金、一颗绯红）
  drawGyroOrbitRings(ctxFront, cx, cy, rotY, rotX, fov, rMain, rMain * 0.78, -0.34, 0.16, 'rgba(232, 238, 248, 0.12)', true)
  drawGyroOrbitRings(ctxFront, cx, cy, rotY, rotX, fov, rMain * 0.78, rMain * 0.62, 0.28, -0.22, 'rgba(236, 68, 96, 0.13)', true)

  const beads = [
    { a: t * 0.58, rx: rMain, ry: rMain * 0.78, tx: -0.34, tz: 0.16, col: [236, 242, 255], glow: 'rgba(229, 232, 240, 0.42)' },
    { a: -t * 0.74 + 2.2, rx: rMain * 0.78, ry: rMain * 0.62, tx: 0.28, tz: -0.22, col: [255, 86, 114], glow: 'rgba(229, 57, 85, 0.52)' }
  ]
  for (let b = 0; b < beads.length; b++) {
    const bd = beads[b]
    const x0 = Math.cos(bd.a) * bd.rx
    const z0 = Math.sin(bd.a) * bd.ry
    const y1 = -z0 * Math.sin(bd.tx)
    const z1 = z0 * Math.cos(bd.tx)
    const x2 = x0 * Math.cos(bd.tz) - y1 * Math.sin(bd.tz)
    const y2 = x0 * Math.sin(bd.tz) + y1 * Math.cos(bd.tz)
    const bp = project3DPoint(x2, y2, z1, rotY, rotX, cx, cy, fov)
    const isF = bp.z >= 0
    const bCtx = isF ? ctxFront : ctxBack
    const bAlpha = isF ? 0.92 : 0.34
    const br = (isF ? 2.1 : 1.35) * bp.s
    bCtx.save()
    const bg = bCtx.createRadialGradient(bp.sx, bp.sy, 0.5, bp.sx, bp.sy, br * 4.5)
    bg.addColorStop(0, bd.glow)
    bg.addColorStop(1, 'rgba(0,0,0,0)')
    bCtx.fillStyle = bg
    bCtx.beginPath(); bCtx.arc(bp.sx, bp.sy, br * 4.5, 0, Math.PI * 2); bCtx.fill()
    bCtx.fillStyle = `rgba(${bd.col[0]}, ${bd.col[1]}, ${bd.col[2]}, ${bAlpha})`
    bCtx.beginPath(); bCtx.arc(bp.sx, bp.sy, br, 0, Math.PI * 2); bCtx.fill()
    bCtx.restore()
  }

  // 贴着标志中心的一小片极淡的高光，跟着倾斜滑（不往黑的地方漫）
  const glintX = cx + gx * 58
  const glintY = cy - 10 + gy * 14
  const glintStrength = Math.min(0.11, 0.035 + Math.hypot(gx, gy) * 0.06)
  ctxFront.save()
  ctxFront.translate(glintX, glintY)
  ctxFront.rotate(-0.26)
  ctxFront.scale(0.36, 0.72)
  const gSpec = ctxFront.createRadialGradient(0, 0, 1, 0, 0, 50)
  gSpec.addColorStop(0, `rgba(255, 255, 255, ${glintStrength.toFixed(3)})`)
  gSpec.addColorStop(0.5, `rgba(229, 232, 240, ${(glintStrength * 0.28).toFixed(3)})`)
  gSpec.addColorStop(1, 'rgba(255, 255, 255, 0)')
  ctxFront.fillStyle = gSpec
  ctxFront.beginPath(); ctxFront.arc(0, 0, 50, 0, Math.PI * 2); ctxFront.fill()
  ctxFront.restore()
}

// 手机加速度计的读数（x / y / z，单位是 g）换成母本用的倾斜值。
// 母本用的是网页的 deviceorientation：左右 gamma / 26 度、前后 (beta − 42) / 28 度（手里自然端着大概 42 度算"正"）。
// 加速度计换角度：左右 = asin(x)，前后 = atan2(|y|, |z|)。
// 苹果和安卓上 x / y / z 的正负号可能是反的（苹果平放屏朝上 z 是 −1）。这里不看机型，看读数自己：
// 人看着屏幕时屏总是朝上、朝自己的，照苹果的规矩 y + z 是负的；是正的就说明这台机子符号反着，x 翻过来。
export function feedAccel(x: number, y: number, z: number) {
  if (typeof x !== 'number' || typeof y !== 'number' || typeof z !== 'number') return
  const sign = y + z <= 0 ? 1 : -1
  const gamma = Math.asin(Math.max(-1, Math.min(1, x * sign))) * 180 / Math.PI
  const beta = Math.atan2(Math.abs(y), Math.abs(z)) * 180 / Math.PI
  gyro.hasHardware = true
  gyro.hx = Math.max(-1, Math.min(1, gamma / 26))
  gyro.hy = Math.max(-1, Math.min(1, (beta - 42) / 28))
}

// 网页版：浏览器的 deviceorientation（母本原样的换法）
export function feedOrientation(gamma: any, beta: any) {
  if (typeof gamma !== 'number' || typeof beta !== 'number') return
  gyro.hasHardware = true
  gyro.hx = Math.max(-1, Math.min(1, gamma / 26))
  gyro.hy = Math.max(-1, Math.min(1, (beta - 42) / 28))
}
