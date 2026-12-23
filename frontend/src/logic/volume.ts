import { audioElement } from '~/logic/audioElement'
import * as Chromecast from '~/logic/chromecast'
import { isAndroid, nativeCasting, nativeCastVolume, nativePlayer, reportNativeError } from '~/logic/nativePlayer'
import { apiKey, backendUrl, volumeStore } from '~/stores/main'
import { debugLog } from './logger'

export const previousVolume = ref(1)
export const currentVolume = ref(1)

watch(nativeCastVolume, (volume) => {
  if (volume !== undefined)
    currentVolume.value = volume
})

watch(nativeCasting, (casting) => {
  if (!casting)
    currentVolume.value = Number.parseFloat(volumeStore.value)
})

export function toggleMute() {
  if (currentVolume.value > 0) {
    previousVolume.value = currentVolume.value
    changeVolume('0')
  }
  else {
    changeVolume(previousVolume.value.toString())
  }
  if (!isAndroid)
    Chromecast.toggleMute()
}

export function changeVolume(volumeString: string) {
  const volume = Number.parseFloat(volumeString)
  currentVolume.value = volume
  if (isAndroid && apiKey.value && backendUrl.value)
    void nativePlayer.setVolume({ volume }).catch(reportNativeError)
  if (audioElement.value) {
    audioElement.value.volume = volume
  }
  if (Chromecast.connected.value) {
    Chromecast.setVolume(volume)
  }
  if (!audioElement.value && !Chromecast.connected.value) {
    debugLog('No audio element or Chromecast connected, cannot change volume')
  }
  if (!isAndroid || !nativeCasting.value)
    volumeStore.value = volumeString
}
