<script setup lang="ts">
import { isAndroid, nativePlayer, reportNativeError } from '~/logic/nativePlayer'
import { androidDownloadedEpisodes, forgetAndroidEpisode } from '~/stores/androidPodcasts'

async function removeEpisode(id: string) {
  try {
    await nativePlayer.deletePodcast({ id })
    await forgetAndroidEpisode(id)
  }
  catch (error) {
    reportNativeError(error)
  }
}
</script>

<template>
  <div class="p-4 flex flex-col gap-4">
    <h1 class="text-2xl font-bold">
      Downloaded podcasts
    </h1>
    <p v-if="!isAndroid || androidDownloadedEpisodes.length === 0">
      No downloaded podcasts.
    </p>
    <div v-for="episode in androidDownloadedEpisodes" :key="episode.streamId" class="p-4 background-2 flex gap-4 items-center">
      <div class="flex-1">
        <div>{{ episode.title }}</div>
        <div>{{ episode.parent }}</div>
      </div>
      <PlayButton :podcast-episode="episode" />
      <ZButton @click="removeEpisode(episode.streamId)">
        Delete
      </ZButton>
    </div>
  </div>
</template>
