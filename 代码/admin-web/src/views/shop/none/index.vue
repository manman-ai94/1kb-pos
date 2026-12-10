<!--
  没有店铺后台权限的人落到这一页（门禁送来的）：不是店主，岗位上"后台管理""建优惠""看账和提成"都没开
  （或者开了"建优惠""看账和提成"，但店里没开通对应的模块）。店主给他开了权限以后，再进来就自动去能进的那一页。
  定稿里没有这一页，照店铺后台现有的版式排：正中一行字，下面一个按钮。类名带 nx- 前缀，免得跟底座的全局样式撞。
-->
<script setup lang="ts">
import { logoutShop } from '../guard'

defineOptions({ name: 'ShopNone' })
</script>

<template>
  <div class="nx">
    <div class="nx-text">没有店铺后台的权限</div>
    <button type="button" class="btn btn-silver tap nx-go" @click="logoutShop">退出</button>
  </div>
</template>

<style lang="scss" scoped>
// 外框的内容区上下各留了边（16 和 24），这里减掉，字和按钮落在整屏正中
.nx {
  height: calc(100vh - 40px);
  min-height: 320px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 32px;
}
.nx-text {
  font-family: var(--serif);
  font-size: 20px;
  line-height: 28px;
  font-weight: 500;
  letter-spacing: 0.06em;
  color: var(--txt);
}
.nx-go {
  min-width: 160px;
  height: 46px;
  border-radius: 23px;
  font-size: 15px;
}
</style>
