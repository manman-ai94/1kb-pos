// 把一屏上看得见的东西逐个量出来：字（位置、字号、字重、颜色、字体）和有底色/边框/圆角的块
(function (rootSel) {
  const root = document.querySelector(rootSel) || document.body
  const out = []
  const vis = (e) => { const r = e.getBoundingClientRect(); const c = getComputedStyle(e); return r.width > 0 && r.height > 0 && c.visibility !== 'hidden' && c.display !== 'none' && +c.opacity > 0.05 && r.bottom > 0 && r.top < innerHeight }
  const R = (n) => Math.round(n * 10) / 10
  root.querySelectorAll('*').forEach((e) => {
    if (!vis(e)) return
    const c = getComputedStyle(e), r = e.getBoundingClientRect()
    const own = [...e.childNodes].filter((n) => n.nodeType === 3 && n.textContent.trim()).map((n) => n.textContent.trim()).join(' ')
    if (own) out.push(['字', own.slice(0, 16), R(r.left), R(r.top), R(r.width), R(r.height), c.fontSize, c.fontWeight, c.color, c.fontFamily.split(',')[0].replace(/"/g, ''), c.lineHeight, c.letterSpacing].join(' | '))
    const bg = c.backgroundColor !== 'rgba(0, 0, 0, 0)' || c.backgroundImage !== 'none', bd = parseFloat(c.borderTopWidth) > 0 || parseFloat(c.borderBottomWidth) > 0
    if (bg || bd) out.push(['块', (e.className + '').slice(0, 22), R(r.left), R(r.top), R(r.width), R(r.height), 'r' + c.borderTopLeftRadius, c.backgroundColor, c.backgroundImage.slice(0, 60), 'bd ' + c.borderTopWidth + ' ' + c.borderTopStyle + ' ' + c.borderTopColor, c.boxShadow.slice(0, 50)].join(' | '))
  })
  return out.join('\n')
})
