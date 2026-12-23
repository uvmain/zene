import type { ReleaseDate } from '~/types/subsonicAlbum'
import { isAndroid, nativePlayer } from './nativePlayer'
import { useWakeLock } from '@vueuse/core'
import { apiKey, backendUrl, wakeLockEnabled } from '~/stores/main'
import { getTranscodeDecision } from './backendFetch'
import { debugLog } from './logger'

const { isSupported, request, release } = useWakeLock()

export function initWakeLock() {
  if (isSupported.value) {
    if (wakeLockEnabled.value) {
      enableWakeLock()
    }
  }
}

function enableWakeLock() {
  if (isSupported.value) {
    request('screen')
      .then(() => {
        debugLog('Wake lock requested')
      })
      .catch((err) => {
        debugLog(`Failed to request wake lock: ${err}`)
      })
  }
}

function disableWakeLock() {
  if (isSupported.value) {
    release()
      .then(() => {
        debugLog('Wake lock released')
      })
      .catch((err) => {
        debugLog(`Failed to release wake lock: ${err}`)
      })
  }
}

export function toggleWakeLock() {
  if (isSupported.value) {
    if (wakeLockEnabled.value) {
      disableWakeLock()
    }
    else {
      enableWakeLock()
    }
  }
  else {
    debugLog('Wake lock is not supported on this device')
  }
}

export function formatTimeFromSeconds(time: number): string {
  const minutes = Math.floor(time / 60)
  const seconds = Math.floor(time % 60).toString().padStart(2, '0')
  return `${minutes}:${seconds}`
}

export async function clearApiKey() {
  if (isAndroid) {
    await nativePlayer.clearSession()
  }
  apiKey.value = ''
}

export async function getAuthenticatedTrackUrl(mediaId: string, mediaType: 'song' | 'podcast' = 'song'): Promise<string> {
  let path: string
  const transcodeDecision = await getTranscodeDecision(mediaId, mediaType)
  const queryParams = new URLSearchParams({
    apiKey: apiKey.value,
    c: 'zene-frontend',
    v: '1.6.0',
  })

  if (transcodeDecision.canDirectPlay) {
    queryParams.append('format', 'raw')
    queryParams.append('id', mediaId)
    path = '/rest/stream.view'
  }
  else {
    queryParams.append('mediaId', mediaId)
    queryParams.append('mediaType', mediaType)
    queryParams.append('transcodeParams', transcodeDecision.transcodeParams ?? '')
    path = '/rest/getTranscodeStream.view'
  }

  const url = `${backendUrl.value}${path}?${queryParams.toString()}`
  return url
}

export function onImageError(event: Event) {
  const target = event.target as HTMLImageElement
  target.onerror = null
  target.src = '/default-square.png'
}

export function parseReleaseDate(releaseDate: ReleaseDate): string {
  return `${(releaseDate.year ?? 1).toString().padStart(4, '0')}`
}

export function generateSeed() {
  return Math.floor(Math.random() * 1000000)
}

export enum artSizes {
  size60 = 60,
  size120 = 120,
  size150 = 150,
  size200 = 200,
  size400 = 400,
}

export function getCoverArtUrl(musicbrainzId: string, size: number = artSizes.size400, timeUpdated?: string): string {
  const url = new URL(`${backendUrl.value}/share/${musicbrainzId}/img`)

  const params = new URLSearchParams()
  if (timeUpdated != null) {
    params.append('time', timeUpdated)
  }
  if (size !== 0) {
    params.append('size', size.toString())
  }
  url.search = params.toString()
  return url.toString()
}

export async function cacheBustArt(musicbrainz_id: string) {
  const promises = []
  promises.push(fetch(getCoverArtUrl(musicbrainz_id, 0), { method: 'POST' }))
  for (const size of Object.values(artSizes).filter(value => typeof value === 'number')) {
    promises.push(fetch(getCoverArtUrl(musicbrainz_id, size), { method: 'POST' }))
  }
  await Promise.all(promises)
}
