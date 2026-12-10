// 把一个文件夹里的截图每 4 张横着拼成 1 张大图，每张截图上面写着它原来的文件名。原图一个像素不缩。
// 用的是苹果系统自带的画图功能，不用装任何东西。
// 用法：swift 拼图.swift <放截图的文件夹> <拼好的图放哪> [每张拼几个，默认 4] [输出文件名的开头，默认 拼图]
//       第五个参数是每行排几个（默认跟每张拼几个一样，就是一行）：比如每张 9 个、每行 5 个，就排成 5 加 4 两行
import AppKit

let args = CommandLine.arguments
guard args.count >= 3 else { print("用法：swift 拼图.swift <放截图的文件夹> <拼好的图放哪> [每张拼几个] [输出文件名的开头]"); exit(1) }
let src = args[1], out = args[2]
let per = args.count > 3 ? max(1, Int(args[3]) ?? 4) : 4
let prefix = args.count > 4 ? args[4] : "拼图"
let perRow = args.count > 5 ? max(1, Int(args[5]) ?? per) : per

let fm = FileManager.default
// 按文件名排（跟文件夹里看到的顺序一样）
let names = ((try? fm.contentsOfDirectory(atPath: src)) ?? []).filter { $0.lowercased().hasSuffix(".png") || $0.lowercased().hasSuffix(".jpg") }.sorted()
guard !names.isEmpty else { print("文件夹里没有图：\(src)"); exit(1) }
try? fm.createDirectory(atPath: out, withIntermediateDirectories: true)

let pad = 48, gap = 40, labelH = 76          // 四边留白、两张图之间的空、文件名那一行的高
let bg = NSColor(srgbRed: 0.035, green: 0.035, blue: 0.05, alpha: 1)
let font = NSFont(name: "PingFangSC-Medium", size: 30) ?? NSFont.systemFont(ofSize: 30, weight: .medium)
let attrs: [NSAttributedString.Key: Any] = [.font: font, .foregroundColor: NSColor(srgbRed: 0.95, green: 0.96, blue: 0.97, alpha: 1)]

func load(_ name: String) -> CGImage? {
  guard let src = CGImageSourceCreateWithURL(URL(fileURLWithPath: src + "/" + name) as CFURL, nil) else { return nil }
  return CGImageSourceCreateImageAtIndex(src, 0, nil)
}

let groups = stride(from: 0, to: names.count, by: per).map { Array(names[$0..<min($0 + per, names.count)]) }
for (gi, group) in groups.enumerated() {
  let imgs = group.compactMap { n in load(n).map { (n, $0) } }
  guard imgs.count == group.count else { print("有图打不开，这一组没拼：\(group)"); exit(1) }
  // 一行一行排：每行最多 perRow 个；每个格子的宽、高取这一组里最大的那张
  let cellW = imgs.map { $0.1.width }.max()!
  let maxH = imgs.map { $0.1.height }.max()!
  let cols = min(perRow, imgs.count)
  let rows = (imgs.count + perRow - 1) / perRow
  let w = cellW * cols + gap * (cols - 1) + pad * 2
  let rowH = labelH + maxH
  let h = pad + rowH * rows + gap * (rows - 1) + pad
  guard let rep = NSBitmapImageRep(bitmapDataPlanes: nil, pixelsWide: w, pixelsHigh: h, bitsPerSample: 8, samplesPerPixel: 4, hasAlpha: true, isPlanar: false,
                                   colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0), let ctx = NSGraphicsContext(bitmapImageRep: rep) else { print("开不出画布"); exit(1) }
  rep.size = NSSize(width: w, height: h)      // 一个点就是一个像素，不让系统按高清屏放大
  NSGraphicsContext.saveGraphicsState()
  NSGraphicsContext.current = ctx
  bg.setFill(); NSRect(x: 0, y: 0, width: w, height: h).fill()
  ctx.cgContext.interpolationQuality = .none
  for (k, (name, cg)) in imgs.enumerated() {
    let row = k / perRow, col = k % perRow
    let x = pad + col * (cellW + gap)
    // 这一行图的顶边离画布底有多高（坐标从左下角算）：第 0 行在最上面
    let rowTop = h - pad - row * (rowH + gap) - labelH
    ctx.cgContext.draw(cg, in: CGRect(x: x, y: rowTop - cg.height, width: cg.width, height: cg.height))
    // 文件名：写在这张图的正上方，居中；太长就缩一点字号
    var a = attrs
    var s = NSAttributedString(string: name, attributes: a)
    var size = CGFloat(30)
    while s.size().width > CGFloat(cellW) && size > 16 { size -= 1; a[.font] = NSFont(name: "PingFangSC-Medium", size: size) ?? NSFont.systemFont(ofSize: size, weight: .medium); s = NSAttributedString(string: name, attributes: a) }
    let ts = s.size()
    s.draw(at: NSPoint(x: CGFloat(x) + (CGFloat(cg.width) - ts.width) / 2, y: CGFloat(rowTop) + (CGFloat(labelH) - ts.height) / 2))
  }
  NSGraphicsContext.restoreGraphicsState()
  guard let data = rep.representation(using: .png, properties: [:]) else { print("存不成 png"); exit(1) }
  let file = "\(prefix)-第\(gi + 1)张（共\(groups.count)张）.png"
  let path = out + "/" + file
  if fm.fileExists(atPath: path) { print("已经有同名的文件，不覆盖：\(file)"); exit(1) }
  try data.write(to: URL(fileURLWithPath: path))
  print("\(file)  \(w)×\(h)  里面是：\(group.joined(separator: "、"))")
}
