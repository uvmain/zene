import type { NativeState } from '~/logic/nativePlayer'
import type { PlayItem } from '~/types'
import type { SubsonicAlbum } from '~/types/subsonicAlbum'
import type { SubsonicIndexArtist } from '~/types/subsonicArtist'
import type { SubsonicPodcastEpisode } from '~/types/subsonicPodcasts'
import type { SubsonicSong } from '~/types/subsonicSong'
import { audioElement, clearActiveAudio, seek as elementSeek, playWhenReady } from '~/logic/audioElement'
import { fetchAlbum, fetchArtistTopSongs, fetchRandomTracks } from '~/logic/backendFetch'
import { getAuthenticatedTrackUrl, getCoverArtUrl } from '~/logic/common'
import { configureNativePlayer, isAndroid, nativeCasting, nativeCastVolume, nativePlaybackError, nativePlayer, nativePodcast, nativeTrack, reportNativeError } from '~/logic/nativePlayer'
import { decodeNativeItem } from '~/logic/nativeQueue'
import { postPlaycount } from '~/logic/playerUtils'
import { routeTracks } from '~/logic/routeTracks'
import { apiKey, backendUrl, directPlayMaxQuality, luckyDipCount, repeatStatus, shuffleEnabled, transcodeStreamQuality, volumeStore } from '~/stores/main'
import { episodeIsStored, getStoredEpisode } from '~/stores/podcastStore'
import * as Chromecast from './chromecast'
import { debugLog } from './logger'

export const currentlyPlayingItem = ref<PlayItem>({})
export const currentQueue = ref<SubsonicSong[]>([])
export const currentQueuePosition = ref<number>(0)
export const isPlaying = ref(false)
export const playcountPosted = ref(false)
export const currentTime = ref(0)
export const previousIndexes = ref<number[]>([])
export const nowPlayingRoute = ref<string>('')

interface QueueTransition {
  track: SubsonicSong
  queuePosition: number
  previousIndexes: number[]
  restartCurrentTrack?: boolean
}

interface PlaybackOptions {
  autoPlay?: boolean
  queuePosition?: number
  previousIndexes?: number[]
  restartCurrentTrack?: boolean
}

let currentHalfwayPoint = 0
let nativeQueueRequest = 0
let nativeItemData: string[] = []
let nativeItems: PlayItem[] = []
let syncingNativeState = false

function updateNativeState(state: NativeState) {
  const items = state.items
  if (items && (items.length !== nativeItemData.length || items.some((item, index) => item.data !== nativeItemData[index]))) {
    nativeItemData = items.map(item => item.data)
    nativeItems = nativeItemData.map(decodeNativeItem)
    currentQueue.value = nativeItems.flatMap(item => item.track
      ? [item.track]
      : [])
  }
  currentQueuePosition.value = state.index
  currentlyPlayingItem.value = nativeItems[state.index] ?? {}
  currentTime.value = state.position
  isPlaying.value = state.playing
  nativeCasting.value = state.casting
  nativeCastVolume.value = state.castVolume
  if (nativeItems.length > 0) {
    syncingNativeState = true
    repeatStatus.value = state.repeat
    shuffleEnabled.value = state.shuffle
    syncingNativeState = false
  }
  if (state.error != null && state.error !== '')
    nativePlaybackError.value = state.error
}

export async function initializeNativePlayback() {
  if (!isAndroid)
    return

  try {
    await nativePlayer.addListener('state', updateNativeState)
    if (apiKey.value && backendUrl.value) {
      await configureNativePlayer()
      const state = await nativePlayer.getState()
      updateNativeState(state)
      if (!state.casting) {
        await nativePlayer.setVolume({
          volume: Number.parseFloat(volumeStore.value),
          localOnly: true,
        })
      }
    }
  }
  catch (error) {
    reportNativeError(error)
  }
}

async function setNativeQueue(items: ReturnType<typeof nativeTrack>[], index: number, autoPlay = true) {
  const request = ++nativeQueueRequest
  try {
    nativePlaybackError.value = ''
    await configureNativePlayer()
    if (request !== nativeQueueRequest)
      return
    await nativePlayer.setQueue({
      items,
      index,
      shuffle: shuffleEnabled.value,
      repeat: repeatStatus.value,
      autoPlay,
    })
    if (!nativeCasting.value) {
      await nativePlayer.setVolume({
        volume: Number.parseFloat(volumeStore.value),
        localOnly: true,
      })
    }
  }
  catch (error) {
    reportNativeError(error)
  }
}

watch(apiKey, (key, previousKey) => {
  if (isAndroid && previousKey && key !== previousKey) {
    nativeQueueRequest++
    nativeItemData = []
    nativeItems = []
    currentQueue.value = []
    currentlyPlayingItem.value = {}
    currentTime.value = 0
    isPlaying.value = false
    nativeCasting.value = false
    nativeCastVolume.value = undefined
  }
})

watch(repeatStatus, (repeat) => {
  if (isAndroid && !syncingNativeState)
    void nativePlayer.setRepeat({ repeat }).catch(reportNativeError)
}, { flush: 'sync' })

watch(shuffleEnabled, (shuffle) => {
  if (isAndroid && !syncingNativeState)
    void nativePlayer.setShuffle({ shuffle }).catch(reportNativeError)
}, { flush: 'sync' })

watch([directPlayMaxQuality, transcodeStreamQuality, luckyDipCount], () => {
  if (isAndroid && apiKey.value && backendUrl.value)
    void configureNativePlayer().catch(reportNativeError)
})

function setHalfwayPoint(playItem: PlayItem) {
  if (playItem.track) {
    currentHalfwayPoint = playItem.track.duration / 2
    return
  }

  if (playItem.podcastEpisode) {
    currentHalfwayPoint = Number.parseInt(playItem.podcastEpisode.duration, 10) / 2
    return
  }

  currentHalfwayPoint = 0
}

async function startPlayback(playItem: PlayItem, src: string, options: PlaybackOptions = {}) {
  const { autoPlay = true, restartCurrentTrack = false } = options

  currentlyPlayingItem.value = playItem
  playcountPosted.value = false
  setHalfwayPoint(playItem)

  if (options.queuePosition !== undefined) {
    currentQueuePosition.value = options.queuePosition
  }

  if (options.previousIndexes) {
    previousIndexes.value = [...options.previousIndexes]
  }

  if (!autoPlay) {
    return
  }

  if (restartCurrentTrack && audioElement.value) {
    audioElement.value.currentTime = 0
  }

  let started = false

  if (!started) {
    started = await playWhenReady(playItem, src)
  }

  isPlaying.value = started
}

async function playTrack(track: SubsonicSong, options: PlaybackOptions = {}): Promise<void> {
  const src = await getAuthenticatedTrackUrl(track.musicBrainzId, 'song')
  await startPlayback({ track }, src, options)
}

async function playQueueTransition(transition: QueueTransition, options: PlaybackOptions = {}) {
  await playTrack(transition.track, {
    ...options,
    queuePosition: transition.queuePosition,
    previousIndexes: transition.previousIndexes,
    restartCurrentTrack: transition.restartCurrentTrack,
  })
}

function findRandomQueueIndex(queueLength: number, priorIndexes: number[]): number {
  let randomIndex = Math.floor(Math.random() * queueLength)
  let whileCounter = 0

  while (priorIndexes.includes(randomIndex) && whileCounter < 50) {
    randomIndex = Math.floor(Math.random() * queueLength)
    whileCounter++
  }

  return randomIndex
}

function getNextQueueTransition(): QueueTransition | undefined {
  if (currentQueue.value.length === 0) {
    debugLog('No queue or empty queue when trying to get next track')
    return undefined
  }

  const queue = currentQueue.value
  const currentIndex = currentQueuePosition.value

  if (shuffleEnabled.value) {
    const nextPreviousIndexes = [...previousIndexes.value, currentIndex]
    if (nextPreviousIndexes.length >= 50) {
      nextPreviousIndexes.shift()
    }

    const randomIndex = findRandomQueueIndex(queue.length, nextPreviousIndexes)
    return {
      track: queue[randomIndex],
      queuePosition: randomIndex,
      previousIndexes: nextPreviousIndexes,
    }
  }

  if (repeatStatus.value === 'all' && currentIndex === queue.length - 1) {
    return {
      track: queue[0],
      queuePosition: 0,
      previousIndexes: [...previousIndexes.value],
    }
  }

  if (repeatStatus.value === '1') {
    return {
      track: queue[currentIndex],
      queuePosition: currentIndex,
      previousIndexes: [...previousIndexes.value],
      restartCurrentTrack: true,
    }
  }

  if (currentIndex < queue.length - 1) {
    return {
      track: queue[currentIndex + 1],
      queuePosition: currentIndex + 1,
      previousIndexes: [...previousIndexes.value],
    }
  }

  debugLog('Reached end of queue with no repeat when trying to get next track')

  return undefined
}

function getPreviousQueueTransition(): QueueTransition | undefined {
  if (currentQueue.value.length === 0) {
    return undefined
  }

  const queue = currentQueue.value
  const currentIndex = currentQueuePosition.value

  if (shuffleEnabled.value && previousIndexes.value.length > 0) {
    const nextPreviousIndexes = [...previousIndexes.value]
    const previousIndex = nextPreviousIndexes.pop() as number
    return {
      track: queue[previousIndex],
      queuePosition: previousIndex,
      previousIndexes: nextPreviousIndexes,
    }
  }

  if (repeatStatus.value === '1') {
    return {
      track: queue[currentIndex],
      queuePosition: currentIndex,
      previousIndexes: [...previousIndexes.value],
      restartCurrentTrack: true,
    }
  }

  if (currentIndex > 0) {
    return {
      track: queue[currentIndex - 1],
      queuePosition: currentIndex - 1,
      previousIndexes: [...previousIndexes.value],
    }
  }

  if (repeatStatus.value === 'all' || currentIndex === 0) {
    return {
      track: queue.at(-1) as SubsonicSong,
      queuePosition: queue.length - 1,
      previousIndexes: [...previousIndexes.value],
    }
  }

  return undefined
}

export function handlePlay(track: SubsonicSong, route = '') {
  if (isAndroid) {
    if (!currentQueue.value.some(item => item.id === track.id)) {
      currentQueue.value = routeTracks.value?.some(item => item.musicBrainzId === track.musicBrainzId)
        ? [...routeTracks.value]
        : [track]
    }
    if (route)
      nowPlayingRoute.value = route
    void setCurrentlyPlayingTrack(track)
    return
  }

  if (currentQueue.value?.some(queueTrack => queueTrack.id === track.id)) {
    void setCurrentlyPlayingTrack(track)
  }
  else if (routeTracks.value?.some(queueTrack => queueTrack.musicBrainzId === track.musicBrainzId)) {
    setCurrentQueue(routeTracks.value)
    void setCurrentlyPlayingTrack(track)
  }
  else {
    void play({ track, route })
  }
}

export async function setCurrentlyPlayingTrack(track: SubsonicSong, autoPlay = true) {
  if (isAndroid) {
    let index = currentQueue.value.findIndex(item => item.id === track.id)
    if (index < 0) {
      currentQueue.value = [track]
      index = 0
    }
    await setNativeQueue(currentQueue.value.map(nativeTrack), index, autoPlay)
    return
  }

  const queuePosition = currentQueue.value?.indexOf(track)
  await playTrack(track, {
    autoPlay,
    queuePosition: queuePosition !== undefined && queuePosition >= 0
      ? queuePosition
      : undefined,
  })
}

export async function setCurrentlyPlayingPodcast(episode: SubsonicPodcastEpisode) {
  if (isAndroid) {
    await setNativeQueue([
      nativePodcast(episode),
    ], 0)
    return
  }

  const stored = await episodeIsStored(episode.streamId)
  if (!stored) {
    const src = await getAuthenticatedTrackUrl(episode.streamId, 'podcast')
    clearQueue()
    await startPlayback({ podcastEpisode: episode }, src)
    return
  }

  const blob = await getStoredEpisode(episode.streamId)
  const src = URL.createObjectURL(blob)

  clearQueue()
  await startPlayback({ podcastEpisode: episode }, src)
}

function setCurrentQueue(tracks: SubsonicSong[]) {
  clearQueue()
  if (tracks.length === 0) {
    return
  }

  let index = 0
  if (shuffleEnabled.value) {
    index = Math.floor(Math.random() * tracks.length)
  }

  currentQueue.value = tracks
  currentQueuePosition.value = index

  void setCurrentlyPlayingTrack(tracks[index])
}

export function clearQueue() {
  previousIndexes.value = []
  currentQueue.value = []
}

interface PlayOptions {
  artist?: SubsonicIndexArtist
  album?: SubsonicAlbum
  track?: SubsonicSong
  podcastEpisode?: SubsonicPodcastEpisode
  route?: string
}

export async function play(playOptions: PlayOptions) {
  if (playOptions.route !== undefined && playOptions.route !== nowPlayingRoute.value && playOptions.route !== '') {
    nowPlayingRoute.value = playOptions.route
  }
  if (playOptions.track) {
    await setCurrentlyPlayingTrack(playOptions.track)
  }
  else if (playOptions.album) {
    const tracks = await fetchAlbum(playOptions.album.id).then(fetchedAlbum => fetchedAlbum.song)
    setCurrentQueue(tracks)
  }
  else if (playOptions.artist) {
    const tracks = await fetchArtistTopSongs(playOptions.artist.id, 100)
    setCurrentQueue(tracks)
  }
  else if (playOptions.podcastEpisode) {
    await setCurrentlyPlayingPodcast(playOptions.podcastEpisode)
  }
  else {
    setCurrentQueue(routeTracks.value ?? [])
  }
}

export async function getRandomTracks(size: number = 10): Promise<SubsonicSong[]> {
  const randomTracks = await fetchRandomTracks({ limit: size })
  setCurrentQueue(randomTracks)
  return randomTracks
}

export async function handleNextTrack(): Promise<SubsonicSong | undefined> {
  if (isAndroid) {
    await nativePlayer.next().catch(reportNativeError)
    return undefined
  }

  const transition = getNextQueueTransition()

  if (transition) {
    await playQueueTransition(transition)
    return transition.track
  }
  else {
    return undefined
  }
}

export async function handlePreviousTrack(): Promise<SubsonicSong | undefined> {
  if (isAndroid) {
    await nativePlayer.previous().catch(reportNativeError)
    return undefined
  }

  const transition = getPreviousQueueTransition()
  if (!transition) {
    return undefined
  }

  await playQueueTransition(transition)
  return transition.track
}

export function togglePlayback() {
  if (isAndroid) {
    void (isPlaying.value
      ? nativePlayer.pause()
      : nativePlayer.play()).catch(reportNativeError)
    return
  }

  if (!audioElement.value && !Chromecast.connected.value) {
    debugLog('No audio element or Chromecast connected, cannot toggle playback')
    return
  }

  if (isPlaying.value) {
    if (Chromecast.connected.value) {
      void Chromecast.pause()
    }
    if (audioElement.value) {
      audioElement.value.pause()
    }
    isPlaying.value = false
    return
  }

  if (currentlyPlayingItem.value.track || currentlyPlayingItem.value.podcastEpisode) {
    if (Chromecast.connected.value) {
      void Chromecast.play()
    }
    if (audioElement.value) {
      void audioElement.value.play()
    }
    isPlaying.value = true
  }
}

export function stopPlayback() {
  if (isAndroid) {
    void nativePlayer.stop().catch(reportNativeError)
    return
  }

  if (Chromecast.connected.value) {
    void Chromecast.stop()
  }
  if (audioElement.value) {
    if (!isPlaying.value || audioElement.value.currentTime === 0) {
      currentlyPlayingItem.value = {}
      clearQueue()
      clearActiveAudio()
    }
    else {
      audioElement.value.pause()
      audioElement.value.load()
    }
  }

  isPlaying.value = false
}

export function updateProgress() {
  if (!audioElement.value) {
    return
  }

  currentTime.value = audioElement.value.currentTime

  if (!playcountPosted.value && currentTime.value >= currentHalfwayPoint) {
    void postPlaycount(currentlyPlayingItem.value.track?.musicBrainzId ?? currentlyPlayingItem.value.podcastEpisode?.streamId ?? '')
    playcountPosted.value = true
  }
}

export function seek(seekSeconds: number) {
  if (isAndroid) {
    void nativePlayer.seek({ seconds: seekSeconds }).catch(reportNativeError)
    return
  }

  if (Chromecast.connected.value) {
    Chromecast.seekTo(seekSeconds)
  }
  elementSeek(seekSeconds)
}

export function setMediaSessionMetadata(playItem: PlayItem) {
  if (!('mediaSession' in navigator) || (!playItem.track && !playItem.podcastEpisode)) {
    return
  }

  const metadata = new MediaMetadata({
    title: playItem.track?.title ?? playItem.podcastEpisode?.title ?? '',
    artist: playItem.track?.artist ?? playItem.podcastEpisode?.parent ?? '',
    album: playItem.track?.album ?? '',
    artwork: [
      {
        src: playItem.track
          ? getCoverArtUrl(playItem.track.musicBrainzId, 96)
          : getCoverArtUrl(playItem.podcastEpisode!.coverArt, 96),
        sizes: '96x96',
        type: 'image/jpeg',
      },
      {
        src: playItem.track
          ? getCoverArtUrl(playItem.track.musicBrainzId, 192)
          : getCoverArtUrl(playItem.podcastEpisode!.coverArt, 192),
        sizes: '192x192',
        type: 'image/jpeg',
      },
      {
        src: playItem.track
          ? getCoverArtUrl(playItem.track.musicBrainzId, 256)
          : getCoverArtUrl(playItem.podcastEpisode!.coverArt, 256),
        sizes: '256x256',
        type: 'image/jpeg',
      },
      {
        src: playItem.track
          ? getCoverArtUrl(playItem.track.musicBrainzId, 384)
          : getCoverArtUrl(playItem.podcastEpisode!.coverArt, 384),
        sizes: '384x384',
        type: 'image/jpeg',
      },
      {
        src: playItem.track
          ? getCoverArtUrl(playItem.track.musicBrainzId, 512)
          : getCoverArtUrl(playItem.podcastEpisode!.coverArt, 512),
        sizes: '512x512',
        type: 'image/jpeg',
      },
    ],
  })
  if ('mediaSession' in navigator) {
    navigator.mediaSession.metadata = metadata
  }
}

export function setMediaSessionHandlers() {
  if (isAndroid)
    return

  if ('mediaSession' in navigator) {
    navigator.mediaSession.setActionHandler('play', () => {
      void togglePlayback()
    })
    navigator.mediaSession.setActionHandler('pause', () => {
      void togglePlayback()
    })
    navigator.mediaSession.setActionHandler('stop', () => {
      void stopPlayback()
    })
    navigator.mediaSession.setActionHandler('previoustrack', () => {
      void handlePreviousTrack()
    })
    navigator.mediaSession.setActionHandler('nexttrack', () => {
      void handleNextTrack()
    })
    navigator.mediaSession.setActionHandler('seekto', ({ seekTime }) => {
      void seek(seekTime ?? 0)
    })
  }
}

watch(isPlaying, (newIsPlaying) => {
  if (isAndroid)
    return
  if ('mediaSession' in navigator) {
    if (newIsPlaying) {
      navigator.mediaSession.playbackState = 'playing'
    }
    else if (!currentlyPlayingItem.value.track || currentlyPlayingItem.value.podcastEpisode) {
      navigator.mediaSession.playbackState = 'paused'
    }
    else {
      navigator.mediaSession.playbackState = 'none'
    }
  }
})
