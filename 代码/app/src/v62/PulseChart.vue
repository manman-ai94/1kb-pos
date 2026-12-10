<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 老板看板的"营收脉搏"走势线。原型是内嵌的 <svg viewBox="0 0 328 84">，小程序不认内嵌 svg，
// 这里不贴图，照原型的坐标一笔笔画出来：线是一段段转过角度的细条（颜色照原型的渐变从左到右过渡），
// 节点是真的圆，时刻是真的字（Outfit，照原型不用等宽数字），点得到、放多大都是清楚的，三个端一样。
// 画法跟原型逐项对应：线粗 2.2、圆头；节点半径 3.5（选中 5.5、白色），外面一圈 1.5 的黑边；时刻 9 号字，字脚在 y=81；
// 进来时从左到右画出来（原型是 0.8 秒 ease-out）。整块按原型 svg 的规矩等比放进 w-full h-20 的框里、居中。
import { computed } from 'vue'

const props = defineProps<{ coords: { x: number; y: number; t: string }[]; selected: number | null; boxWidth?: number }>()
const emit = defineEmits<{ (e: 'pick', idx: number): void }>()

const W = 328, H = 84, BOX_H = 80
// 框的宽：卡片在页面里左右各留 20，卡片自己内边距 14、边线 1（px-5、p-3.5、border），所以是屏宽减 70
const boxW = computed(() => props.boxWidth || uni.getSystemInfoSync().windowWidth - 70)
const k = computed(() => Math.min(boxW.value / W, BOX_H / H))

const A = [0x8a, 0x1a, 0x2d], B = [0xe0, 0x46, 0x60]
const colorAt = (x: number, x0: number, x1: number) => {
  const t = x1 > x0 ? Math.min(1, Math.max(0, (x - x0) / (x1 - x0))) : 0
  return `rgb(${A.map((a, i) => Math.round(a + (B[i] - a) * t)).join(',')})`
}
const SW = 2.2
const segs = computed(() => {
  const c = props.coords
  if (c.length < 2) return []
  const x0 = Math.min(...c.map((p) => p.x)), x1 = Math.max(...c.map((p) => p.x))
  return c.slice(1).map((p, i) => {
    const a = c[i], dx = p.x - a.x, dy = p.y - a.y
    const len = Math.sqrt(dx * dx + dy * dy), deg = (Math.atan2(dy, dx) * 180) / Math.PI
    return `position:absolute;left:${a.x - SW / 2}px;top:${a.y - SW / 2}px;width:${len + SW}px;height:${SW}px;border-radius:${SW / 2}px;transform-origin:${SW / 2}px 50%;transform:rotate(${deg}deg);background:linear-gradient(90deg,${colorAt(a.x, x0, x1)},${colorAt(p.x, x0, x1)})`
  })
})
const dots = computed(() =>
  props.coords.map((c, idx) => {
    const on = props.selected === idx, r = on ? 5.5 : 3.5, R = r + 0.75
    return `position:absolute;left:${c.x - R}px;top:${c.y - R}px;width:${R * 2}px;height:${R * 2}px;border-radius:50%;box-sizing:border-box;border:1.5px solid #060609;background:${on ? '#FFFFFF' : '#C4253D'}`
  })
)
const labels = computed(() => props.coords.map((c) => `position:absolute;left:${c.x}px;top:72px;transform:translateX(-50%);white-space:nowrap;font-family:Outfit;font-variant-numeric:normal;font-size:9px;line-height:normal;color:#6A6E80`))
const hits = computed(() => props.coords.map((c) => `position:absolute;left:${c.x - 16}px;top:0;width:32px;height:${H}px`))
// 换了一组数（今晚、本周、本月）就重新画一遍
const drawKey = computed(() => props.coords.map((c) => `${c.x},${c.y}`).join(' '))
</script>

<template>
  <view class="relative w-full h-20">
    <view :style="`position:absolute;left:50%;top:50%;width:${W}px;height:${H}px;margin-left:${-W / 2}px;margin-top:${-H / 2}px;transform:scale(${k});transform-origin:50% 50%`">
      <view :key="drawKey" class="pulse-reveal" style="position:absolute;left:0;top:0;height:84px;overflow:hidden">
        <view style="position:absolute;left:0;top:0;width:328px;height:84px">
          <view v-for="(s, i) in segs" :key="i" :style="s"></view>
        </view>
      </view>
      <view v-for="(s, i) in dots" :key="'d' + i" :style="s"></view>
      <text v-for="(s, i) in labels" :key="'t' + i" :style="s">{{ coords[i].t }}</text>
      <view v-for="(s, i) in hits" :key="'h' + i" class="cursor-pointer" :style="s" @click="emit('pick', i)"></view>
    </view>
  </view>
</template>
