<script setup lang="ts">
import type { SubsonicPodcastChannelsResponse } from '~/types/subsonic'
import type { SubsonicPodcastEpisode } from '~/types/subsonicPodcasts'
import { downloadMediaBlob, openSubsonicFetchRequest } from '~/logic/backendFetch'
import { formatTimeFromSeconds, getCoverArtUrl } from '~/logic/common'
import { configureNativePlayer, isAndroid, nativePlayer } from '~/logic/nativePlayer'
import { forgetAndroidEpisode, rememberAndroidEpisode } from '~/stores/androidPodcasts'
import { deleteStoredEpisode, episodeIsStored, setStoredEpisode } from '~/stores/podcastStore'

const props = defineProps({
  episode: { type: Object as PropType<SubsonicPodcastEpisode>, required: true },
  index: { type: Number, required: true },
})

const emits = defineEmits(['updateEpisodeStatus'])

const router = useRouter()

const episodeDownloadedLocal = ref(false)
const localDownloadClicked = ref(false)
const downloadError = ref('')

const newlineRegex1 = /\r\n/g
const newlineRegex2 = /\r/g

const episodeArtUrl = computed(() => {
  return getCoverArtUrl(props.episode.coverArt, 192)
})

const descriptionLinesCleaned = computed<string>(() => {
  return props.episode.description
    .replace(newlineRegex1, '\n')
    .replace(newlineRegex2, '\n')
    .split('\n')
    .filter(line => line.trim() !== '')
    .join('\n')
})

async function downloadEpisode() {
  if (props.episode.status !== 'completed') {
    // download to server
    const formData = new FormData()
    formData.append('id', props.episode.id)
    openSubsonicFetchRequest<SubsonicPodcastChannelsResponse>('downloadPodcastEpisode', {
      body: formData,
    })
    emits('updateEpisodeStatus', props.episode.id, 'downloading')
  }
  else {
    localDownloadClicked.value = true
    downloadError.value = ''
    try {
      if (isAndroid) {
        await configureNativePlayer()
        await nativePlayer.downloadPodcast({ id: props.episode.streamId })
        await rememberAndroidEpisode(props.episode)
      }
      else {
        const blob = await downloadMediaBlob(props.episode.streamId)
        await setStoredEpisode(props.episode.streamId, blob)
      }
      await updateLocalStorageStatus()
    }
    catch (error) {
      downloadError.value = error instanceof Error
        ? error.message
        : 'Download failed'
    }
    finally {
      localDownloadClicked.value = false
    }
  }
}

async function deleteEpisode() {
  if (episodeDownloadedLocal.value) {
    if (isAndroid) {
      await nativePlayer.deletePodcast({ id: props.episode.streamId })
      await forgetAndroidEpisode(props.episode.streamId)
    }
    else {
      await deleteStoredEpisode(props.episode.streamId)
    }
    await updateLocalStorageStatus()
    localDownloadClicked.value = false
  }
  else {
    // delete from server
    const formData = new FormData()
    formData.append('id', props.episode.id)
    openSubsonicFetchRequest<SubsonicPodcastChannelsResponse>('deletePodcastEpisode', {
      body: formData,
    })
    emits('updateEpisodeStatus', props.episode.id, 'new')
  }
}

const episodeStatusButtonText = computed(() => {
  if (props.episode.status === 'completed') {
    return episodeDownloadedLocal.value ? 'Downloaded locally' : 'Downloaded on server'
  }
  else {
    return 'Not downloaded'
  }
})

async function updateLocalStorageStatus() {
  try {
    if (isAndroid) {
      await configureNativePlayer()
      episodeDownloadedLocal.value = (await nativePlayer.hasPodcast({ id: props.episode.streamId })).stored
    }
    else {
      episodeDownloadedLocal.value = await episodeIsStored(props.episode.streamId)
    }
  }
  catch (error) {
    downloadError.value = error instanceof Error
      ? error.message
      : 'Could not check the download'
  }
}

function navigatePodcastEpisode(episodeId: string) {
  router.push(`/podcasts/episodes/${episodeId}`)
}

watch(() => props.episode.status, async () => {
  updateLocalStorageStatus()
})

onBeforeMount(async () => {
  updateLocalStorageStatus()
})
</script>

<template>
  <div class="p-6 border-1 border-muted corner-cut border-solid flex flex-col gap-4 max-w-60dvw hover-background-grad-2">
    <div class="flex flex-row gap-4 justify-between">
      <div class="flex flex-row gap-4 justify-start">
        <img
          :src="episodeArtUrl"
          :alt="`Podcast art for ${props.episode.title}`"
          :loading="index < 20 ? 'eager' : 'lazy'"
          class="my-auto rounded-md col-span-full row-span-full size-34 cursor-pointer z-1 object-cover"
          width="136"
          height="136"
          @click="navigatePodcastEpisode(episode.id)"
        />
        <div class="my-auto ml-1 flex flex-col gap-4">
          <div class="text-lg cursor-pointer" @click="navigatePodcastEpisode(episode.id)">
            {{ episode.title }}
          </div>
          <div>
            {{ new Date(episode.publishDate).toLocaleString() }} - {{ formatTimeFromSeconds(Number(episode.duration)) }}
          </div>
          <div class="flex flex-row gap-2">
            <ZButton
              :size12="true"
              :title="episode.status === 'completed'
                ? episodeDownloadedLocal ? 'Episode downloaded locally' : 'Episode downloaded on server'
                : episode.status === 'downloading' ? 'Downloading...' : 'Download episode on server'"
              @click="downloadEpisode()"
            >
              <Loading
                v-if="episode.status === 'downloading' || localDownloadClicked && !episodeDownloadedLocal"
                class="size-8"
              />
              <icon-nrk-download
                v-else
                class="size-8"
                :class="{
                  'text-main-400': episode.status === 'completed' && !episodeDownloadedLocal,
                  'text-green-500': episode.status === 'completed' && episodeDownloadedLocal,
                }"
              />
            </ZButton>
            <ZButton
              v-if="episode.status === 'completed'"
              :size12="true"
              :title="episodeDownloadedLocal ? 'Delete local download' : 'Delete server download'"
              @click="deleteEpisode()"
            >
              <icon-nrk-trash class="size-8" />
            </ZButton>
            <ZInfo
              v-if="episode.status === 'completed'"
              :text="episodeStatusButtonText"
            >
            </ZInfo>
          </div>
        </div>
      </div>
      <PlayButton :podcast-episode="episode" class="my-auto" />
    </div>
    <div class="whitespace-pre-line text-pretty text-ellipsis overflow-hidden line-clamp-4">
      {{ descriptionLinesCleaned }}
    </div>
    <div v-if="downloadError" role="alert" class="text-red-500">
      {{ downloadError }}
    </div>
  </div>
</template>
