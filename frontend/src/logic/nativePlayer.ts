import type { PluginListenerHandle } from '@capacitor/core'
import type { PlayItem } from '~/types'
import type { SubsonicPodcastEpisode } from '~/types/subsonicPodcasts'
import type { SubsonicSong } from '~/types/subsonicSong'
import { Capacitor, registerPlugin } from '@capacitor/core'
import { apiKey, backendUrl, directPlayMaxQuality, luckyDipCount, transcodeStreamQuality } from '~/stores/main'
import { getCoverArtUrl } from './common'

export const isAndroid = Capacitor.getPlatform() === 'android'

export interface NativeItem {
  id: string
  type: 'song' | 'podcast'
  title: string
  artist: string
  album: string
  artwork: string
  duration: number
  data: string
}

export interface NativeState {
  items?: NativeItem[]
  index: number
  position: number
  playing: boolean
  shuffle: boolean
  repeat: 'off' | '1' | 'all'
  casting: boolean
  castVolume?: number
  error?: string
}

interface NativePlayerPlugin {
  configure: (options: { serverUrl: string, apiKey: string, directPlayMaxQuality: string | number, transcodeStreamQuality: string | number, luckyDipCount: number }) => Promise<void>
  setQueue: (options: { items: NativeItem[], index: number, shuffle: boolean, repeat: string, autoPlay: boolean }) => Promise<void>
  play: () => Promise<void>
  pause: () => Promise<void>
  stop: () => Promise<void>
  next: () => Promise<void>
  previous: () => Promise<void>
  seek: (options: { seconds: number }) => Promise<void>
  setRepeat: (options: { repeat: string }) => Promise<void>
  setShuffle: (options: { shuffle: boolean }) => Promise<void>
  setVolume: (options: { volume: number, localOnly?: boolean }) => Promise<void>
  getState: () => Promise<NativeState>
  clearSession: () => Promise<void>
  showCastPicker: () => Promise<void>
  setVisualizerEnabled: (options: { enabled: boolean }) => Promise<void>
  getVisualizerSamples: () => Promise<{ samples: string }>
  downloadPodcast: (options: { id: string }) => Promise<void>
  hasPodcast: (options: { id: string }) => Promise<{ stored: boolean }>
  deletePodcast: (options: { id: string }) => Promise<void>
  addListener: (event: 'state', listener: (state: NativeState) => void) => Promise<PluginListenerHandle>
}

export const nativePlayer = registerPlugin<NativePlayerPlugin>('ZenePlayer')
export const nativePlaybackError = ref('')
export const nativeCasting = ref(false)
export const nativeCastVolume = ref<number | undefined>()

export async function configureNativePlayer() {
  await nativePlayer.configure({
    serverUrl: backendUrl.value,
    apiKey: apiKey.value,
    directPlayMaxQuality: directPlayMaxQuality.value,
    transcodeStreamQuality: transcodeStreamQuality.value,
    luckyDipCount: Number(luckyDipCount.value),
  })
}

export function reportNativeError(error: unknown) {
  nativePlaybackError.value = error instanceof Error
    ? error.message
    : 'Android playback failed'
}

export function nativeTrack(track: SubsonicSong): NativeItem {
  return {
    id: track.musicBrainzId,
    type: 'song',
    title: track.title,
    artist: track.artist,
    album: track.album,
    artwork: getCoverArtUrl(track.musicBrainzId, 512),
    duration: track.duration,
    data: JSON.stringify({ track } satisfies PlayItem),
  }
}

export function nativePodcast(episode: SubsonicPodcastEpisode): NativeItem {
  return {
    id: episode.streamId,
    type: 'podcast',
    title: episode.title,
    artist: episode.parent,
    album: '',
    artwork: getCoverArtUrl(episode.coverArt, 512),
    duration: Number(episode.duration) || 0,
    data: JSON.stringify({ podcastEpisode: episode } satisfies PlayItem),
  }
}
