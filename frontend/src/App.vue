<script setup lang="ts">
import { initWakeLock } from '~/logic/common'
import { isAndroid, nativePlaybackError } from '~/logic/nativePlayer'
import { initializeNativePlayback, setMediaSessionHandlers } from '~/logic/playbackQueue'
import { apiKey } from './stores/main'

onMounted(() => {
  setMediaSessionHandlers()
  if (isAndroid)
    void initializeNativePlayback()
  else
    initWakeLock()
})
</script>

<template>
  <main class="text-muted background-1 flex flex-row h-100svh overflow-x-hidden">
    <Navbar v-if="apiKey.length > 0" />
    <PlayerAudio />
    <div class="flex flex-1 flex-col h-100svh min-h-0 overflow-x-hidden">
      <div v-if="nativePlaybackError" role="alert" class="text-red-500 p-2">
        {{ nativePlaybackError }}
        <button @click="nativePlaybackError = ''">
          Dismiss
        </button>
      </div>
      <div class="p-2 flex flex-1 min-h-0 overflow-x-hidden overflow-y-auto lg:p-6 md:p-4">
        <RouterView id="router" class="flex-1 min-h-0 min-w-0" />
      </div>
      <Footer v-if="!isAndroid || apiKey.length > 0" class="flex-shrink-0" />
    </div>
  </main>
</template>
