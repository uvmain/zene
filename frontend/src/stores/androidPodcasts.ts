import type { SubsonicPodcastEpisode } from '~/types/subsonicPodcasts'
import { Capacitor } from '@capacitor/core'
import { useLocalStorage } from '@vueuse/core'
import { apiKey, backendUrl } from './main'

const episodesByAccount = useLocalStorage<Record<string, SubsonicPodcastEpisode[]>>('androidPodcastAccounts', {})
export const androidDownloadedEpisodes = ref<SubsonicPodcastEpisode[]>([])
let generation = 0

async function accountId(): Promise<string> {
  const identity = `${backendUrl.value}\n${apiKey.value}`
  if (!backendUrl.value || !apiKey.value)
    throw new Error('Sign in before managing downloads')
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(identity))
  if (identity !== `${backendUrl.value}\n${apiKey.value}`)
    throw new Error('The active account changed')
  return Array.from(new Uint8Array(digest), byte => byte.toString(16).padStart(2, '0')).join('')
}

async function refreshEpisodes() {
  const request = ++generation
  androidDownloadedEpisodes.value = []
  if (!apiKey.value || !backendUrl.value)
    return
  try {
    const id = await accountId()
    if (request === generation)
      androidDownloadedEpisodes.value = episodesByAccount.value[id] ?? []
  }
  catch {
    // Account changes invalidate any in-flight refresh.
  }
}

export async function rememberAndroidEpisode(episode: SubsonicPodcastEpisode) {
  const id = await accountId()
  episodesByAccount.value = {
    ...episodesByAccount.value,
    [id]: [
      ...(episodesByAccount.value[id] ?? []).filter(item => item.streamId !== episode.streamId),
      episode,
    ],
  }
  await refreshEpisodes()
}

export async function forgetAndroidEpisode(episodeId: string) {
  const id = await accountId()
  episodesByAccount.value = {
    ...episodesByAccount.value,
    [id]: (episodesByAccount.value[id] ?? []).filter(item => item.streamId !== episodeId),
  }
  await refreshEpisodes()
}

if (Capacitor.getPlatform() === 'android')
  watch([apiKey, backendUrl], () => void refreshEpisodes(), { immediate: true, flush: 'sync' })
