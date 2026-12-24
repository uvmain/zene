<script setup lang="ts">
import { onKeyStroke } from '@vueuse/core'
import { getRandomTracks, handleNextTrack, handlePreviousTrack, isPlaying, nowPlayingRoute, stopPlayback, togglePlayback } from '~/logic/playbackQueue'
import { toggleRepeat, toggleShuffle } from '~/logic/playerUtils'
import { luckyDipCount, repeatStatus, shuffleEnabled } from '~/stores/main'

defineProps({
  compact: { type: Boolean, default: false },
})

const router = useRouter()
const route = useRoute()

async function handleGetRandomTracks() {
  await getRandomTracks(luckyDipCount.value)

  nowPlayingRoute.value = '/random-tracks'
  if (route.path !== '/random-tracks' && route.path !== '/visualizer') {
    router.push('/random-tracks')
  }
}

const repeatAbbreviation = computed(() => {
  switch (repeatStatus.value) {
    case 'off':
      return 'repeat 1'
    case '1':
      return 'repeat all'
    case 'all':
      return 'repeat off'
    default:
      return 'repeat off'
  }
})

const repeatStatusComputed = computed(() => {
  return repeatStatus.value
})

onKeyStroke('MediaPlay', (e) => {
  e.preventDefault()
  if (!isPlaying.value) {
    togglePlayback()
  }
})
onKeyStroke('MediaPause', (e) => {
  e.preventDefault()
  if (isPlaying.value) {
    togglePlayback()
  }
})

onKeyStroke('MediaPlayPause', (e) => {
  e.preventDefault()
  togglePlayback()
})

onKeyStroke('MediaTrackPrevious', (e) => {
  e.preventDefault()
  handlePreviousTrack()
})

onKeyStroke('MediaSkipBackward', (e) => {
  e.preventDefault()
  handlePreviousTrack()
})

onKeyStroke('MediaTrackNext', (e) => {
  e.preventDefault()
  handleNextTrack()
})

onKeyStroke('MediaSkipForward', (e) => {
  e.preventDefault()
  handleNextTrack()
})

onKeyStroke('MediaStop', (e) => {
  e.preventDefault()
  stopPlayback()
})

onKeyStroke('RandomToggle', (e) => {
  e.preventDefault()
  toggleShuffle()
})
</script>

<template>
  <div
    class="flex flex-row items-center justify-center"
    :class="{
      'gap-x-2 lg:gap-x-4': !compact,
      'gap-x-1': compact,
    }"
  >
    <button id="repeat" title="Stop playback" class="media-control-button" @click="stopPlayback()">
      <icon-nrk-media-stop class="footer-icon" />
    </button>
    <button id="shuffle" title="Shuffle" class="media-control-button" @click="toggleShuffle()">
      <icon-ion-shuffle-sharp
        :class="{
          'footer-icon': !shuffleEnabled,
          'footer-icon-on': shuffleEnabled,
        }"
      />
    </button>
    <button id="back" title="Previous track" class="media-control-button" @click="handlePreviousTrack()">
      <icon-nrk-media-previous class="footer-icon" />
    </button>
    <ZButton
      v-if="!compact"
      id="play-pause"
      class="group/button"
      :primary="true"
      :size12="true"
      :title="isPlaying ? 'Pause' : 'Play'"
      @click="togglePlayback()"
    >
      <icon-nrk-media-play v-if="!isPlaying" class="footer-icon" />
      <icon-nrk-media-pause v-else class="footer-icon" />
    </ZButton>
    <button v-else id="play-pause-compact" :title="isPlaying ? 'Pause' : 'Play'" class="media-control-button" @click="togglePlayback()">
      <icon-nrk-media-play v-if="!isPlaying" class="footer-icon" />
      <icon-nrk-media-pause v-else class="footer-icon" />
    </button>
    <button id="forward" title="Next track" class="media-control-button" @click="handleNextTrack()">
      <icon-nrk-media-next class="footer-icon" />
    </button>
    <button id="repeat" :title="repeatAbbreviation" class="media-control-button relative" @click="toggleRepeat">
      <icon-nrk-media-jumpto
        :class="{
          'footer-icon': repeatStatusComputed === 'off',
          'footer-icon-on': repeatStatusComputed !== 'off',
        }"
      />
      <span
        v-if="repeatStatusComputed !== 'off'"
        class="text-xs text-main-400 text-left w-4 top-0 absolute -right-1"
      >
        {{ repeatStatusComputed }}
      </span>
    </button>
    <button
      id="lucky-dip"
      title="Play random tracks"
      class="media-control-button"
      @click="handleGetRandomTracks()"
    >
      <icon-nrk-dice-3-active class="footer-icon" />
    </button>
  </div>
</template>
