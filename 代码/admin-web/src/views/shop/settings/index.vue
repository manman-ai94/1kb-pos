<!--
  门店设置（只有店主能进，导航上也只给店主；平台进店也能进，只能看）。照定稿 V2_AdminSettings 的版式，只放做得出来的两样：
  1. 交班：固定备用金。自动开班直接用它；手动开班时，备用金框里先填好它，可以改。它存在核心的门店设置里，不属于任何增值模块，关掉记账也照样用。
  2. 存酒（整改 E）：默认存放天数，30 天、60 天、90 天、半年四选一，没设过是 90 天；商家端新增存酒时"存多久"默认选它。
     这是存酒模块自己的设置：店里开通着存酒才有这张卡片（模块关掉以后不能新存，设了也用不上，后端也不让取、不让存）。
  页面上只有一个银色"保存"，两张卡片一起存：哪张改了存哪张，两张各存各的，一张没存上不耽误另一张。
  没存上的那张，错写在那张卡片里（不弹模板的提示框：它会盖住右上角的"保存"），保持店主填的、选的样子，再点一次"保存"只存它。
  店名、地址、营业时间、收款、打印机这些，等对应的功能做了再加，不放空架子。
  页面自己的类名都带 st- 前缀，免得跟底座的全局样式撞。
-->
<script setup lang="ts">
import { computed, inject, onBeforeUnmount, ref, watch, type Ref } from 'vue'
import * as BarApi from '@/api/bar'
import { allows, canEdit } from '../guard'

defineOptions({ name: 'ShopSettings' })

/** 固定备用金最多 10 万元，单位：分（跟后端的上限一样） */
const FLOAT_MAX = 10_000_000
/** 默认存放天数只能选这四档：跟商家端新增存酒面板上"存多久"那四个胶囊一样，后端也只收这四个数 */
const WINE_DAYS = [
  { value: 30, name: '30 天' },
  { value: 60, name: '60 天' },
  { value: 90, name: '90 天' },
  { value: 180, name: '半年' }
]

const me = inject<Ref<BarApi.Me>>('shopMe')!
/** 能进这一页：店主；平台进店也能进，只能看 */
const allowed = computed(() => allows(me.value, 'owner'))
/** 能保存：店主，而且不是平台进店 */
const editable = computed(() => canEdit(me.value, 'owner'))
/** 店里开通着存酒。关掉的（以前开过）、从没开过的，都没有存酒那张卡片 */
const wineOn = computed(() => !!me.value.modules?.includes('wine'))
const ready = ref(false)
/** 输入框里的字，单位是元 */
const floatText = ref('')
/** 最近一次从后端取到（或者刚存上）的样子，用来判断改没改 */
const loaded = ref('')
/** 存酒的设置取完了。取不到也算取完：四个都不选，店主选了再保存 */
const wineReady = ref(false)
/** 选中的默认存放天数。取不到时是空，一个都不选 */
const wineDays = ref<number | null>(null)
/** 最近一次从后端取到（或者刚存上）的默认存放天数，用来判断改没改 */
const wineLoaded = ref<number | null>(null)
const saving = ref(false)
/** 交班那张卡片的错：备用金填得不对，或者没存上 */
const error = ref('')
/** 存酒那张卡片的错：没存上 */
const wineError = ref('')
const savedTip = ref(false)
let tipTimer: ReturnType<typeof setTimeout> | undefined

/** 分变成输入框里的元：整数不带小数，有零头的保留两位 */
const plain = (fen: number) => (fen % 100 === 0 ? String(fen / 100) : (fen / 100).toFixed(2))
const floatDirty = computed(() => floatText.value.trim() !== loaded.value)
/** 存酒那张卡片显示着：开通着存酒、存酒的设置取完了，而且交班那张也取完了（免得交班那张后出来、插到存酒那张上面） */
const wineShown = computed(() => ready.value && wineOn.value && wineReady.value)
/** 存酒那张显示着，而且选的跟后端存着的不一样 */
const wineDirty = computed(() => wineShown.value && wineDays.value !== null && wineDays.value !== wineLoaded.value)
const dirty = computed(() => floatDirty.value || wineDirty.value)

const load = async () => {
  const setting = await BarApi.getShopSetting()
  floatText.value = plain(setting?.floatAmount || 0)
  loaded.value = floatText.value
}
const loadWine = async () => {
  const setting = await BarApi.getWineSetting()
  const days = setting?.defaultDays
  // 不是那四档里的（不该有）当没取到：一个都不选，店主选了再保存
  wineDays.value = typeof days === 'number' && WINE_DAYS.some((d) => d.value === days) ? days : null
  wineLoaded.value = wineDays.value
}

// 外框取"我是谁"要一点时间：等它取到、确认能进这一页，再去取设置（只取一次）
let started = false
watch(
  allowed,
  async (ok) => {
    if (!ok || started) return
    started = true
    try {
      await load()
    } catch {
      // 取不到时接口那边已经弹过错了；框留空，店主重新填了再保存
    } finally {
      ready.value = true
    }
  },
  { immediate: true }
)
// 存酒那张卡片：能进这一页、店里开通着存酒，才去取存酒的设置（只取一次）。没开通存酒时后端不让取，所以不去取
let wineStarted = false
watch(
  () => allowed.value && wineOn.value,
  async (ok) => {
    if (!ok || wineStarted) return
    wineStarted = true
    try {
      await loadWine()
    } catch {
      // 取不到时接口那边已经弹过错了；四个都不选，店主选了再保存
    } finally {
      wineReady.value = true
    }
  },
  { immediate: true }
)
onBeforeUnmount(() => clearTimeout(tipTimer))

const pickDays = (days: number) => {
  if (editable.value) wineDays.value = days
}

const save = async () => {
  if (!editable.value || saving.value) return
  error.value = ''
  wineError.value = ''
  // 点下去那一刻改了哪张，就存哪张
  const floatChanged = floatDirty.value
  const days = wineDirty.value ? wineDays.value : null
  // 不填就是 0
  const sent = floatText.value.trim()
  const text = sent || '0'
  const fen = /^\d{1,6}(\.\d{1,2})?$/.test(text) ? Math.round(Number(text) * 100) : -1
  if (floatChanged && (fen < 0 || fen > FLOAT_MAX)) return (error.value = '固定备用金填 0 到 10 万元，最多两位小数')
  saving.value = true
  let allSaved = true
  try {
    // 两张各存各的：先存交班、再存存酒，一张没存上不耽误另一张
    if (floatChanged) {
      try {
        await BarApi.saveShopSetting({ floatAmount: fen })
        // 存上了，就当是后端存着的样子（后端照收到的数存，不用再取一次）。存的这一下框里又改了的，留着新改的
        loaded.value = plain(fen)
        if (floatText.value.trim() === sent) floatText.value = loaded.value
      } catch (e) {
        allSaved = false
        error.value = BarApi.errorText(e, '保存失败')
      }
    }
    if (days !== null) {
      try {
        await BarApi.saveWineSetting({ defaultDays: days })
        wineLoaded.value = days
      } catch (e) {
        allSaved = false
        wineError.value = BarApi.errorText(e, '保存失败')
      }
    }
  } finally {
    saving.value = false
  }
  if (!allSaved) return
  savedTip.value = true
  clearTimeout(tipTimer)
  tipTimer = setTimeout(() => (savedTip.value = false), 4000)
}
</script>

<template>
  <template v-if="allowed">
    <div class="head">
      <span class="head-title">门店设置</span>
      <span v-if="editable" class="head-right">
        <span v-if="savedTip" class="st-saved" role="status"><span class="dot green"></span>已保存</span>
        <button type="button" class="btn btn-silver tap" :disabled="saving || !dirty" @click="save">保存</button>
      </span>
    </div>

    <section v-if="ready" class="card st-card">
      <span class="lab">交班</span>
      <div class="st-row">
        <span>固定备用金</span>
        <label class="st-amount" :class="{ 'is-off': !editable }">
          <i>¥</i>
          <input v-model="floatText" inputmode="decimal" maxlength="9" placeholder="0" aria-label="固定备用金" :disabled="!editable" />
        </label>
      </div>
      <div v-if="error" class="err" role="alert">{{ error }}</div>
    </section>

    <!-- 存酒：开通着存酒才有。四个胶囊选一个，跟上面的备用金一起用顶上那个"保存"存；平台进店时灰着、点不动 -->
    <section v-if="wineShown" class="card st-card">
      <span class="lab">存酒</span>
      <div class="st-row">
        <span>默认存放天数</span>
        <span class="st-days" :class="{ 'is-off': !editable }" role="group" aria-label="默认存放天数">
          <button
            v-for="d in WINE_DAYS"
            :key="d.value"
            type="button"
            class="chip"
            :class="{ 'is-on': wineDays === d.value, tap: editable }"
            :aria-pressed="wineDays === d.value"
            :disabled="!editable"
            @click="pickDays(d.value)"
          >
            {{ d.name }}
          </button>
        </span>
      </div>
      <div class="st-note">新增存酒时默认选这一项</div>
      <div v-if="wineError" class="err" role="alert">{{ wineError }}</div>
    </section>
  </template>
  <div v-else-if="me.shopId" class="empty" style="padding-top: 120px">只有店主能改门店设置</div>
</template>

<style lang="scss" scoped>
// 照定稿右边那一列的小卡片：上面一个小标签，下面一行一行，左边是名字、右边是值
.st-card {
  margin-top: 16px;
  width: 600px;
  padding: 22px 24px;
}
.st-row {
  margin-top: 6px;
  height: 46px;
  display: flex;
  align-items: center;
  font-size: 14px;
  color: var(--txt2);
}
.st-amount {
  margin-left: auto;
  display: inline-flex;
  align-items: center;
  width: 128px;
  height: 34px;
  padding: 0 12px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.05);
  border: 0.5px solid rgba(255, 255, 255, 0.14);
  font-size: 14px;
  color: var(--txt);
  cursor: text;
  &:focus-within {
    border-color: rgba(255, 255, 255, 0.5);
  }
  i {
    font-style: normal;
    margin-right: 6px;
    color: var(--txt2);
  }
  input {
    flex: 1;
    min-width: 0;
    border: 0;
    outline: none;
    background: transparent;
    color: inherit;
    font: inherit;
    font-variant-numeric: tabular-nums;
    &::placeholder {
      color: var(--mute);
    }
  }
  // 平台进店只能看：框灰着，点不进去
  &.is-off {
    cursor: default;
    opacity: 0.6;
  }
}
// 默认存放天数那四个胶囊（胶囊本身用店铺后台共用的 chip，选中的是银色）
.st-days {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 8px;
  .chip {
    margin: 0;
  }
  // 平台进店只能看：胶囊灰着，点不动（跟备用金的框一样）
  &.is-off {
    opacity: 0.6;
    .chip {
      cursor: default;
    }
  }
}
.st-note {
  margin-top: 2px;
  font-size: 13px;
  color: var(--mute);
}
.st-saved {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--txt2);
}
</style>
