<script setup lang="ts">
import type { Visualizer, VisualizerOptions } from 'butterchurn'
import type { ButterchurnPreset } from '~/types'
import { onKeyStroke } from '@vueuse/core'
import butterchurnModule from 'butterchurn'
import { audioContext, audioNode } from '~/logic/audioElement'
import { getButterchurnPresets } from '~/logic/backendFetch'
import { connected as chromeCastConnected } from '~/logic/chromecast'
import { debugLog } from '~/logic/logger'
import { isAndroid, nativeCasting, nativePlayer, reportNativeError } from '~/logic/nativePlayer'
import { currentlyPlayingItem, isPlaying } from '~/logic/playbackQueue'

const canvas = useTemplateRef('canvas') as Ref<HTMLCanvasElement>
const gridParent = useTemplateRef('grid-parent') as Ref<HTMLDivElement>
const visualizer = ref<Visualizer | null>(null)
const currentVisualizerIndex = ref(0)
const initialFadeIn = ref(true)
const presetNameFadeIn = ref(true)
const isFullScreen = ref(false)
const fetchedPresets = ref<ButterchurnPreset[]>([])
const presetNameFadeTimeout = ref<NodeJS.Timeout | null>(null)

const butterchurn = (butterchurnModule as any).default || butterchurnModule
const casting = computed(() => isAndroid ? nativeCasting.value : chromeCastConnected.value)

let originalWidth = 800
let originalHeight = 600
const meshSize = { x: 48, y: 36 }
let animationFrameId: number | null = null
let presetInterval: NodeJS.Timeout | null = null
let attachedAudioNode: AudioNode | null = null
const intervalSeconds = 25.0
const blendSeconds = 0 // 2.7
const waveformSize = 1024
const waveform = {
  timeByteArray: new Uint8Array(waveformSize).fill(128),
  timeByteArrayL: new Uint8Array(waveformSize).fill(128),
  timeByteArrayR: new Uint8Array(waveformSize).fill(128),
}
let mounted = false
let captureActive = false
let captureGeneration = 0
let captureTimer: ReturnType<typeof setTimeout> | undefined
let captureChange = Promise.resolve()

function clearWaveform() {
  waveform.timeByteArray.fill(128)
  waveform.timeByteArrayL.fill(128)
  waveform.timeByteArrayR.fill(128)
}

async function pollWaveform(generation: number) {
  try {
    const { samples } = await nativePlayer.getVisualizerSamples()
    if (generation !== captureGeneration || !captureActive)
      return
    const bytes = atob(samples)
    if (bytes.length === waveformSize * 2) {
      for (let i = 0; i < waveformSize; i++) {
        const left = bytes.charCodeAt(i)
        const right = bytes.charCodeAt(i + waveformSize)
        waveform.timeByteArrayL[i] = left
        waveform.timeByteArrayR[i] = right
        waveform.timeByteArray[i] = (left + right) >> 1
      }
    }
    captureTimer = setTimeout(() => void pollWaveform(generation), 50)
  }
  catch (error) {
    if (generation === captureGeneration)
      reportNativeError(error)
  }
}

function updateCapture() {
  if (!isAndroid)
    return
  const active = mounted && document.visibilityState === 'visible' && !casting.value && isPlaying.value
  if (active === captureActive)
    return
  captureActive = active
  const generation = ++captureGeneration
  clearTimeout(captureTimer)
  clearWaveform()
  captureChange = captureChange.then(async () => {
    await nativePlayer.setVisualizerEnabled({ enabled: active })
    if (active && generation === captureGeneration)
      void pollWaveform(generation)
  }).catch(reportNativeError)
}

const newTrackTitle = computed(() => {
  if (currentlyPlayingItem.value.track) {
    return `${currentlyPlayingItem.value.track.artist}: ${currentlyPlayingItem.value.track.title}`
  }
  else if (currentlyPlayingItem.value.podcastEpisode) {
    return currentlyPlayingItem.value.podcastEpisode.title
  }
  return 'No track playing'
})

function renderLoop() {
  if (visualizer.value != null) {
    visualizer.value.render(isAndroid
      ? { audioLevels: waveform }
      : undefined)
    animationFrameId = requestAnimationFrame(renderLoop)
  }
}

function stopRenderLoop() {
  if (animationFrameId !== null) {
    cancelAnimationFrame(animationFrameId)
    animationFrameId = null
  }
}

function destroyVisualizer() {
  stopRenderLoop()
  if (visualizer.value && attachedAudioNode)
    visualizer.value.disconnectAudio(attachedAudioNode)
  attachedAudioNode = null
  visualizer.value = null
  if (presetInterval) {
    clearInterval(presetInterval)
    presetInterval = null
  }
}

watch([audioContext, audioNode, casting], async () => {
  destroyVisualizer()
  await nextTick()
  if (mounted && !casting.value)
    createVisualizer()
})

watch([casting, isPlaying], updateCapture)

function toggleFullscreen() {
  if (!canvas.value || !visualizer.value) {
    return
  }

  if (document.fullscreenElement === gridParent.value) {
    document.exitFullscreen()
  }
  else {
    gridParent.value.requestFullscreen()
  }
}

function setWindowed() {
  if (!canvas.value || !visualizer.value) {
    return
  }
  canvas.value.width = originalWidth
  canvas.value.height = originalHeight
  visualizer.value.setRendererSize(originalWidth, originalHeight)
  isFullScreen.value = false
}

function setFullscreen() {
  if (!canvas.value || !visualizer.value) {
    return
  }
  canvas.value.width = screen.width
  canvas.value.height = screen.height
  visualizer.value.setRendererSize(screen.width, screen.height)
  isFullScreen.value = true
}

function createVisualizer() {
  if (visualizer.value || !canvas.value || (!isAndroid && (!audioContext.value || !audioNode.value)) || fetchedPresets.value.length === 0) {
    const errorObject = {
      canvas: !!canvas.value,
      audioContext: !!audioContext.value,
      audioNode: !!audioNode.value,
      fetchedPresets: !!fetchedPresets.value && fetchedPresets.value.length > 0,
    }
    debugLog(`Cannot create visualizer, missing dependencies: ${JSON.stringify(errorObject)}`)
    return
  }

  let width = 800
  let height = 600
  const parent = canvas.value.parentElement
  if (parent) {
    width = parent.clientWidth
    height = parent.clientHeight
  }
  else {
    width = window.innerWidth
    height = window.innerHeight
  }
  originalWidth = width
  originalHeight = height
  canvas.value.width = width
  canvas.value.height = height

  const options: VisualizerOptions = {
    width,
    height,
    pixelRatio: window.devicePixelRatio || 1,
    meshWidth: meshSize.x,
    meshHeight: meshSize.y,
  }

  visualizer.value = butterchurn.createVisualizer(isAndroid ? null : audioContext.value!, canvas.value, options) as Visualizer

  if (!isAndroid && audioNode.value) {
    visualizer.value.connectAudio(audioNode.value)
    attachedAudioNode = audioNode.value
  }

  loadRandomPreset()

  visualizer.value.setRendererSize(width, height)

  presetInterval = setInterval(loadRandomPreset, intervalSeconds * 1000)

  renderLoop()
}

async function loadRandomPreset(blendTimeSeconds = blendSeconds) {
  if (presetNameFadeTimeout.value) {
    clearTimeout(presetNameFadeTimeout.value)
  }
  presetNameFadeIn.value = true
  if (!visualizer.value || !fetchedPresets.value || fetchedPresets.value.length === 0) {
    return
  }
  currentVisualizerIndex.value = Math.floor(Math.random() * fetchedPresets.value.length)
  const preset = fetchedPresets.value[currentVisualizerIndex.value]
  await visualizer.value.loadPreset(preset.preset, blendTimeSeconds)
  presetNameFadeTimeout.value = setTimeout(() => {
    presetNameFadeIn.value = false
  }, 1000)
}

function onFullScreenChangeListener() {
  if (document.fullscreenElement === gridParent.value) {
    setFullscreen()
  }
  else {
    setWindowed()
  }
}

onKeyStroke(['F', 'f'], (e) => {
  e.preventDefault()
  toggleFullscreen()
})

watch(currentlyPlayingItem, (newTrack, oldTrack) => {
  if (newTrack !== oldTrack) {
    loadRandomPreset()
    visualizer.value?.launchSongTitleAnim(newTrackTitle.value)
  }
})

onMounted(async () => {
  mounted = true
  document.addEventListener('fullscreenchange', onFullScreenChangeListener)
  document.addEventListener('visibilitychange', updateCapture)
  updateCapture()

  const presets = await getButterchurnPresets({ random: true, count: 200 })
  if (!mounted)
    return
  fetchedPresets.value = presets

  if (!casting.value)
    createVisualizer()

  setTimeout(() => {
    initialFadeIn.value = false
  }, 1000)
})

onUnmounted(() => {
  mounted = false
  updateCapture()
  document.removeEventListener('fullscreenchange', onFullScreenChangeListener)
  document.removeEventListener('visibilitychange', updateCapture)
  destroyVisualizer()
  if (presetNameFadeTimeout.value)
    clearTimeout(presetNameFadeTimeout.value)
})
</script>

<template>
  <div v-if="casting" class="text-sm px-4 py-2 corner-cut bg-background-300/60 flex col-span-full row-span-full items-center justify-center z-2 backdrop-blur-xl dark:bg-background-900/60">
    The visualizer is not available whilst Chromecast is connected.
  </div>
  <div v-else ref="grid-parent" class="group grid h-full w-full">
    <div v-if="!isAndroid && !audioContext" class="text-sm px-4 py-2 corner-cut bg-background-300/60 flex col-span-full row-span-full items-center justify-center z-2 backdrop-blur-xl dark:bg-background-900/60">
      No audio context available yet. Play a track to see the visualizer.
    </div>
    <canvas ref="canvas" class="col-span-full row-span-full h-full w-full z-1" @dblclick="toggleFullscreen" />
    <div
      class="text-primary corner-cut col-span-full row-span-full w-80 transition-opacity duration-1000 transition-ease-out z-2 bg-cover bg-center group-hover:opacity-100"
      :class="{
        'opacity-100': initialFadeIn,
        'opacity-0': !initialFadeIn,
        'm-auto lg:(fixed bottom-4 right-4)': isFullScreen,
        'mb-2 ml-auto mr-2 mt-auto': !isFullScreen,
      }"
    >
      <!-- info panel -->
      <div class="px-4 py-2 corner-cut bg-background-300/60 flex flex-col z-3 backdrop-blur-xl dark:bg-background-900/60">
        <div v-if="isFullScreen" class="flex flex-col gap-2">
          <NavArt :large="true" />
          <PlayerProgressBar />
          <PlayerMediaControls :compact="true" />
        </div>
        <div class="group/next flex flex-row gap-2 h-10 cursor-pointer items-center justify-between">
          <div class="text-sm flex text-wrap items-center" @click="loadRandomPreset(0)">
            <p class="opacity-100 transition-opacity duration-500 fixed group-hover/next:opacity-0">
              Press F or double-click to toggle fullscreen.
            </p>
          </div>
          <icon-nrk-media-ffw class="text-muted size-10 min-w-10 group-hover/next:text-main-500" />
        </div>
      </div>
    </div>
    <!-- preset name -->
    <div
      v-if="fetchedPresets && fetchedPresets.length > 0 && visualizer"
      class="text-sm mx-auto mb-auto mt-2 px-4 py-2 corner-cut corner-cut bg-background-300/60 col-span-full row-span-full whitespace-nowrap text-ellipsis transition-opacity duration-500 z-2 z-4 overflow-hidden backdrop-blur-xl dark:bg-background-900/60"
      :class="{
        'opacity-100': presetNameFadeIn,
        'opacity-0': !presetNameFadeIn,
      }"
    >
      preset: {{ fetchedPresets[currentVisualizerIndex].name }}
    </div>
  </div>
</template>
