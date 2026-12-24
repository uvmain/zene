<script setup lang="ts">
import type { FfVersionsResponse } from '~/types'
import { useDark, useToggle } from '@vueuse/core'
import { deleteAudioCache, downloadNewFfBinaries, fetchFfVersions, openSubsonicFetchRequest } from '~/logic/backendFetch'
import { initializeAccentColour, resetAccentColour } from '~/logic/colours'
import { clearApiKey, toggleWakeLock } from '~/logic/common'
import { toggleDebug } from '~/logic/logger'
import { isAndroid } from '~/logic/nativePlayer'
import { normalizeHttpsServerUrl } from '~/logic/serverUrl'
import * as Store from '~/stores/main'

const isDark = useDark()
const toggleDark = useToggle(isDark)
const router = useRouter()
const forceTags = ref(false)
const forceArt = ref(false)
const showLogoutModal = ref(false)
const ffVersions = ref<FfVersionsResponse | null>(null)
const serverInput = ref(Store.backendUrl.value)
const serverError = ref('')

const streamQualityOptions = computed<(string | number)[]>(() => {
  return Object.values(Store.streamQualities)
})

const transcodeStreamQuality = computed(() => {
  return Store.transcodeStreamQuality.value
})

const directPlayMaxQuality = computed(() => {
  return Store.directPlayMaxQuality.value
})

function colourToHex(colour: string): string {
  const parser = new Option().style
  parser.color = ''
  parser.color = colour

  const rgbMatch = parser.color.match(/^rgb\((\d+),\s*(\d+),\s*(\d+)\)$/)
  if (!rgbMatch) {
    return '#fa742f'
  }

  const [r, g, b] = rgbMatch.slice(1).map(value => Number.parseInt(value, 10))
  const toHex = (value: number) => value.toString(16).padStart(2, '0')
  return `#${toHex(r)}${toHex(g)}${toHex(b)}`
}

const accentColourInputValue = computed({
  get: () => colourToHex(Store.accentColour.value),
  set: (value: string) => {
    Store.accentColour.value = value
    initializeAccentColour()
  },
})

watch(Store.autoSwitchColours, (newValue) => {
  if (!newValue) {
    initializeAccentColour()
  }
})

async function runScan() {
  const formData = new FormData()
  formData.append('force', forceTags.value ? 'true' : 'false')
  formData.append('include-art', forceArt.value ? 'true' : 'false')
  await openSubsonicFetchRequest('startScan.view', {
    body: formData,
  })
}

function setTranscodeStreamQuality(quality: number) {
  if (Store.transcodeStreamQuality.value === quality) {
    return
  }
  Store.transcodeStreamQuality.value = quality
}

function setDirectPlayMaxQuality(quality: string | number) {
  if (Store.directPlayMaxQuality.value === quality) {
    return
  }
  Store.directPlayMaxQuality.value = quality
}

async function getFfVersions() {
  ffVersions.value = await fetchFfVersions()
}

async function logOut() {
  await clearApiKey()
  await router.push('/login')
}

async function changeAndroidServer() {
  try {
    const server = normalizeHttpsServerUrl(serverInput.value)
    if (server !== Store.backendUrl.value) {
      await clearApiKey()
      Store.backendUrl.value = server
      await router.push('/login')
    }
    serverError.value = ''
  }
  catch (error) {
    serverError.value = error instanceof Error
      ? error.message
      : 'Invalid server URL'
  }
}

async function downloadFfBinaries() {
  await downloadNewFfBinaries()
  await getFfVersions()
}

function resetBackendOverrides() {
  Store.backendUrl.value = new URL(window.location.href).origin
}

onMounted(() => {
  getFfVersions()
})
</script>

<template>
  <div class="p-4 flex flex-col gap-y-6 lg:max-w-7xl">
    <p v-if="isAndroid">
      The visualizer is available in the web player, but not in the Android app.
    </p>
    <div class="flex gap-4">
      <ZButton @click="runScan()">
        <span class="text-nowrap">Run a scan</span>
      </ZButton>
      <label for="force" class="flex gap-x-2 items-center">
        <input id="force" v-model="forceTags" type="checkbox" class="accent-main-400 size-4">
        <span class="text-nowrap">Force</span>
      </label>
      <label v-if="forceTags" for="include-art" class="flex gap-x-2 items-center">
        <input id="include-art" v-model="forceArt" type="checkbox" class="accent-main-400 size-4">
        <span class="text-nowrap">Include Art</span>
      </label>
    </div>
    <ZButton @click="toggleDebug()">
      <span class="text-nowrap">Debug: {{ Store.debugEnabled.value ? 'On' : 'Off' }}</span>
    </ZButton>
    <ZButton @click="toggleDark()">
      <span class="text-nowrap">Dark Mode: {{ isDark ? 'On' : 'Off' }}</span>
    </ZButton>
    <ZButton @click="showLogoutModal = true">
      <span class="text-nowrap">Logout</span>
    </ZButton>
    <ZButton @click="deleteAudioCache()">
      <span class="text-nowrap">Delete Audio Cache</span>
    </ZButton>

    <DropdownMenu
      title="Transcode Stream Quality"
      :options="streamQualityOptions.filter(option => option !== 'Unlimited')"
      align="right"
      :current-option="transcodeStreamQuality"
      @select="setTranscodeStreamQuality"
    />
    <DropdownMenu
      title="Direct Play Max Quality"
      :options="streamQualityOptions"
      align="right"
      :current-option="directPlayMaxQuality"
      @select="setDirectPlayMaxQuality"
    />

    <div class="flex flex-row gap-2 items-center">
      <label for="auto-switch-colours" class="flex gap-x-2 items-center">
        <input id="auto-switch-colours" v-model="Store.autoSwitchColours.value" type="checkbox" class="accent-main-400 size-4">
        <span class="text-nowrap">Auto Switch Colours</span>
      </label>
      <input
        id="accent"
        v-model="accentColourInputValue"
        type="color"
        name="accent"
        colorspace="display-p3"
      />
      <label for="accent">Accent color</label>
      <ZButton @click="resetAccentColour()">
        Reset
      </ZButton>
    </div>

    <div v-if="!isAndroid" class="flex flex-row gap-2 items-center">
      <label for="wake-lock" class="flex gap-x-2 items-center">
        <input id="wake-lock" v-model="Store.wakeLockEnabled.value" type="checkbox" class="accent-main-400 size-4" @change="toggleWakeLock">
        <span class="text-nowrap">Wake Lock - this is required to prevent the screen from turning off while using chromecast</span>
      </label>
    </div>

    <div class="flex flex-row gap-2 items-center">
      <label for="lucky-dip-count" class="flex gap-x-2 items-center">
        <span class="text-nowrap">Lucky Dip Count</span>
        <input id="lucky-dip-count" v-model="Store.luckyDipCount.value" type="range" step="50" min="50" max="1000" class="p-2 w-24 accent-main-400" />
        <span>{{ Store.luckyDipCount.value }}</span>
      </label>
    </div>

    <div v-if="ffVersions" class="mr-auto p-2 border-muted corner-cut flex flex-col gap-y-2">
      <div>
        <span class="text-lg font-semibold">FFmpeg Version: </span>
        <span>{{ ffVersions.ffmpeg_version }}</span>
      </div>
      <div>
        <span class="text-lg font-semibold">FFprobe Version: </span>
        <span>{{ ffVersions.ffprobe_version }}</span>
      </div>
      <ZButton @click="downloadFfBinaries()">
        Update FFmpeg and FFprobe
      </ZButton>
    </div>

    <div v-if="isAndroid" class="mr-auto flex flex-col gap-2">
      <label for="android-server-url">HTTPS server URL</label>
      <input id="android-server-url" v-model="serverInput" type="url" class="p-2 w-64" />
      <ZButton @click="changeAndroidServer">
        Change server and sign out
      </ZButton>
      <span v-if="serverError" class="text-red-500">{{ serverError }}</span>
    </div>
    <div v-else class="mr-auto flex flex-row gap-4 items-center">
      <label for="override-backend-url" class="text-lg font-semibold flex gap-x-2 items-center">
        <span>Override Backend URL: </span>
        <input
          id="override-backend-url"
          v-model="Store.backendUrl.value"
          type="text"
          class="p-2 w-64"
          placeholder="using default backend URL"
        />
      </label>
      <ZButton @click="resetBackendOverrides">
        Reset Backend URL
      </ZButton>
    </div>

    <UserManagement />

    <Shares />

    <!-- Logout Modal -->
    <Modal :show-modal="showLogoutModal" modal-title="Logout" @close="showLogoutModal = false">
      <template #content>
        <div class="p-6">
          <h1 class="text-xl text-primary font-semibold mb-6">
            Confirm Logout
          </h1>
          <div class="flex justify-center space-x-3">
            <ZButton @click="showLogoutModal = false">
              Cancel
            </ZButton>
            <ZButton @click="logOut">
              Logout
            </ZButton>
          </div>
          <div>
          </div>
        </div>
      </template>
    </Modal>
  </div>
</template>
