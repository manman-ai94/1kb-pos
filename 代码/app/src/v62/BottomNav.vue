<script setup lang="ts">
// 小程序里组件外面会多一层壳，弹性排法传不进去；virtualHost 让这一层不存在（跟网页版一样）
defineOptions({ options: { virtualHost: true } })
// 6.2 底部导航：照 Gemini 原型 renderBottomNav() 原样搬的。店员三格、老板四格
// dot：哪一格亮一个红点（真数据下有没处理的顶部任务、人又不在桌台页时，是'tables'）。原型没有，不传就不出
defineProps<{ tabs: { id: string; label: string }[]; active: string; dot?: string }>()
const emit = defineEmits<{ (e: 'go', id: string): void }>()
</script>

<template>
  <view class="floating-nav rounded-full p-1.5 flex items-center justify-around">
    <view
      v-for="t in tabs"
      :key="t.id"
      class="flex-1 py-2 rounded-full text-xs transition-all flex items-center justify-center gap-1.5"
      :class="active === t.id ? 'bg-[#E5E8F0] text-[#060609] font-semibold' : 'text-[#8E93A4]'"
      @click="emit('go', t.id)"
    >
      <view v-if="active === t.id" class="w-1.5 h-1.5 rounded-full bg-[#C4253D]"></view>
      <text>{{ t.label }}</text>
      <view v-if="dot === t.id && active !== t.id" class="w-1.5 h-1.5 rounded-full bg-[#C4253D]"></view>
    </view>
  </view>
</template>
