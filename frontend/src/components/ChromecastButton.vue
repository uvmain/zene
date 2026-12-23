<script setup lang="ts">
import * as ChromeCast from '~/logic/chromecast'
import { debugLog } from '~/logic/logger'
import { isAndroid, nativeCasting, nativePlayer, reportNativeError } from '~/logic/nativePlayer'

const isChrome = ref(false)

const chromecastConnected = computed(() => {
  return isAndroid ? nativeCasting.value : ChromeCast.connected.value
})

const buttonTitle = computed(() => {
  return chromecastConnected.value ? 'Chromecast connected' : 'Connect to Chromecast'
})

onMounted(() => {
  if (isAndroid) {
    isChrome.value = true
    return
  }
  isChrome.value = ChromeCast.isBrowserChrome()
  if (isChrome.value) {
    debugLog('[ChromecastButton] Browser is Chrome, initialising Chromecast')
    ChromeCast.initialiseChromecast()
  }
  else {
    debugLog('[ChromecastButton] Browser is not Chrome, Chromecast will not be available')
  }
})

function connect() {
  if (isAndroid)
    void nativePlayer.showCastPicker().catch(reportNativeError)
  else
    void ChromeCast.connect()
}
</script>

<template>
  <div v-if="isChrome" class="flex items-center justify-center">
    <button v-if="chromecastConnected" :title="buttonTitle" :aria-label="buttonTitle" class="footer-icon-on" @click="connect">
      <icon-nrk-media-chromecast-active />
    </button>
    <button v-else :title="buttonTitle" :aria-label="buttonTitle" class="footer-icon" @click="connect">
      <icon-nrk-media-chromecast />
    </button>
  </div>
</template>
