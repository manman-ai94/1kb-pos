<!--
  改密码（门禁送来的，不套店铺后台的外框）。
  要求改密码的人（店主或店长给他建了账号、重设了密码）刷新了、关掉再开、换页，都会被门禁送到这里：标题"设置新密码"，改完才能进别的页；
  不想改的点最下面的"退出登录"走人。没被要求、自己打开这一页的（店铺后台左下角的"改密码"，2026-12-01 加）：
  标题"修改密码"，最下面是"返回"，回点"改密码"之前的那一页；改好了按钮上写一下"已修改"，也回那一页（跟商家端一样）。
  刚登录那一下不到这一页：登录页自己当场换成"设置新密码"（那时原密码就是刚填的，不用再填一遍）。
  改好以后（被要求的、自己想改的都一样，2026-12-01 小事 2），这个账号在别的手机、电脑上的登录都作废，
  changePassword 已经换上后端回的新凭证，这台接着取"我是谁"不会掉线。
  版式照登录页：标志、胶囊输入框、一整条银色按钮。样式在这一页里自己写一份，类名带 pw- 前缀，免得跟底座的全局样式撞。
-->
<script setup lang="ts">
import '../shop.scss'
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { changePassword, errorText } from '@/api/bar'
import { loadShopMe, logoutShop, PASSWORD_PATH, shopMe } from '../guard'
import { BRAND } from '../brand'

defineOptions({ name: 'ShopPassword' })

const router = useRouter()
const form = reactive({ old: '', next: '', again: '' })
const saving = ref(false)
/** 自己打开的改好了：按钮上写一下"已修改"，过一下回原来那一页 */
const done = ref(false)
const error = ref('')
const oldInput = ref<HTMLInputElement>()
/** 被要求改密码的：不改进不去 */
const must = computed(() => !!shopMe.value.mustChangePassword)
let timer: ReturnType<typeof setTimeout> | undefined
let leaving = false
onBeforeUnmount(() => timer && clearTimeout(timer))

onMounted(() => {
  if (!document.getElementById('shop-font')) {
    const link = document.createElement('link')
    link.id = 'shop-font'
    link.rel = 'stylesheet'
    link.href = 'https://fonts.googleapis.com/css2?family=Noto+Serif+SC:wght@400;500;600;700&display=swap'
    document.head.appendChild(link)
  }
  document.title = `${BRAND.name} · ${BRAND.slogan}`
  oldInput.value?.focus()
  // 门禁那一下没取到"我是谁"（断网）时再取一次，标题才对得上
  if (!shopMe.value.shopId) loadShopMe().catch(() => undefined)
})

/**
 * 回原来那一页：从店铺后台哪一页点"改密码"来的，就用浏览器的后退回那一页（记录里不多出一条）；
 * 直接打开这一页的（地址栏、书签，没有上一页），回店铺后台，落到哪一页由门禁定。只走一次（点了"返回"又赶上"已修改"到点）
 */
const back = () => {
  if (leaving) return
  leaving = true
  if (timer) clearTimeout(timer)
  const prev = (window.history.state as { back?: unknown } | null)?.back
  if (typeof prev === 'string' && prev.startsWith('/shop/') && !prev.startsWith(PASSWORD_PATH)) return router.back()
  return router.replace('/shop')
}

const submit = async () => {
  if (saving.value || done.value) return
  error.value = ''
  if (!form.old) return (error.value = '请填原密码')
  if (form.next.length < 6 || form.next.length > 16) return (error.value = '密码 6 到 16 位')
  if (form.next !== form.again) return (error.value = '两次密码不一致')
  if (form.next === form.old) return (error.value = '新密码不能跟原来的一样')
  saving.value = true
  try {
    await changePassword(form.old, form.next)
  } catch (e) {
    error.value = errorText(e, '修改失败')
    saving.value = false
    return
  }
  // 改好了：先在本地记上"不用再改"，再重取一次"我是谁"（用的是换上的新凭证）。不清登录状态
  const forced = must.value
  shopMe.value = { ...shopMe.value, mustChangePassword: false }
  await loadShopMe(true).catch(() => undefined)
  saving.value = false
  // 被要求改的：进店铺后台（落到哪一页由门禁定）
  if (forced) return router.replace('/shop')
  // 自己打开的：按钮上写一下"已修改"，再回原来那一页
  done.value = true
  timer = setTimeout(back, 600)
}

const leave = () => (must.value ? logoutShop() : back())
</script>

<template>
  <div class="shop pw">
    <div class="pw-grain"></div>
    <div class="pw-top">
      <img class="pw-logo" src="/brand/logo.svg" alt="1Kb" />
      <div class="pw-title">{{ must ? '设置新密码' : '修改密码' }}</div>
    </div>
    <form class="pw-box" @submit.prevent="submit">
      <label class="pw-cap">
        <img src="/shop-icons/lock.svg" alt="" />
        <input ref="oldInput" v-model="form.old" aria-label="原密码" placeholder="原密码" type="password" autocomplete="current-password" />
      </label>
      <label class="pw-cap">
        <img src="/shop-icons/lock.svg" alt="" />
        <input v-model="form.next" aria-label="新密码" placeholder="新密码" type="password" autocomplete="new-password" />
      </label>
      <label class="pw-cap">
        <img src="/shop-icons/lock.svg" alt="" />
        <input v-model="form.again" aria-label="确认新密码" placeholder="确认新密码" type="password" autocomplete="new-password" />
      </label>
      <div class="pw-err" role="alert">{{ error }}</div>
      <button type="submit" class="btn btn-silver btn-block tap pw-go" :disabled="saving">{{ done ? '已修改' : '确认' }}</button>
    </form>
    <a class="pw-foot tap" @click="leave">{{ must ? '退出登录' : '返回' }}</a>
  </div>
</template>

<style lang="scss" scoped>
// 跟登录页同一个样子（登录页的样式写在登录页里，这里照着抄一份）
.pw {
  // 最外层的 .shop 已经是铺满整屏的固定层，这里不要再改 position，否则铺不满
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 0 28px 15px; // 底下那行字自己带了 13 的上下边，加起来跟登录页一样离底 28
  // 顶上一束很淡的光，照在标志那一带，越往下越暗
  background:
    radial-gradient(60% 46% at 50% 0%, rgba(255, 255, 255, 0.115) 0%, rgba(255, 255, 255, 0.04) 44%, rgba(255, 255, 255, 0) 74%),
    #09090a;
}
// 一层很淡的颗粒，让大片的黑有点材质
.pw-grain {
  position: absolute;
  inset: 0;
  background-image: url('/brand/noise.png');
  background-size: 128px 128px;
  opacity: 0.42;
  pointer-events: none;
}
.pw-top,
.pw-box,
.pw-foot {
  position: relative;
}
.pw-top {
  margin-top: 17vh;
  display: flex;
  flex-direction: column;
  align-items: center;
}
// 标志的长宽比是 216.3 : 116.4，跟登录页一样大
.pw-logo {
  display: block;
  width: 193px;
  height: 104px;
}
// 标题放在登录页口号的位置：标志旁边的字用细的黑体，字拉开一点
.pw-title {
  margin-top: 26px;
  padding-left: 0.3em; // 字距加在每个字后面，往右补回来才居中
  font-size: 17px;
  line-height: 22px;
  font-weight: 300;
  letter-spacing: 0.3em;
  color: var(--txt);
  white-space: nowrap;
}
.pw-box {
  width: 100%;
  max-width: 360px;
  margin-top: 7vh;
}
.pw-cap {
  height: 54px;
  margin-bottom: 12px;
  padding: 0 22px;
  border-radius: 27px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.1);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.035);
  display: flex;
  align-items: center;
  gap: 12px;
  cursor: text;
  transition:
    border-color 0.2s,
    background-color 0.2s,
    box-shadow 0.2s;
  &:focus-within {
    background: rgba(255, 255, 255, 0.075);
    border-color: rgba(255, 255, 255, 0.5);
    box-shadow: 0 0 0 4px rgba(255, 255, 255, 0.055);
  }
  img {
    width: 20px;
    height: 20px;
    flex: none;
    opacity: 0.8;
  }
  input {
    flex: 1;
    min-width: 0;
    height: 52px;
    border: 0;
    outline: none;
    background: transparent;
    font-size: 16px;
    font-family: inherit;
    color: var(--txt);
    &::placeholder {
      color: #6f6f76;
    }
    // 浏览器自动填上密码时，别把底色换成它自己的浅色
    &:-webkit-autofill {
      -webkit-text-fill-color: var(--txt);
      transition: background-color 9999s ease-out;
    }
  }
}
.pw-err {
  min-height: 18px;
  margin: 2px 22px 12px;
  font-size: 13px;
  line-height: 18px;
  color: var(--red);
}
.pw-go {
  height: 56px;
  border-radius: 28px;
  font-size: 17px;
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.9),
    0 10px 28px rgba(0, 0, 0, 0.5),
    0 0 34px rgba(255, 255, 255, 0.07);
}
// 最下面一行小字按钮，点的范围留够 44 高
.pw-foot {
  margin-top: auto;
  padding: 13px 16px;
  font-size: 13px;
  line-height: 18px;
  color: var(--mute);
}
</style>
