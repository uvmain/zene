import type { ButterchurnPreset, FfVersionsResponse, SearchResult } from '~/types'
import type { SubsonicSharesResponse } from '~/types/share'
import type * as Types from '~/types/subsonic'
import type { SubsonicAlbum } from '~/types/subsonicAlbum'
import type { SubsonicArtist, SubsonicArtistInfo } from '~/types/subsonicArtist'
import type { SubsonicGenre } from '~/types/subsonicGenres'
import type { StructuredLyric } from '~/types/subsonicLyrics'
import type { SubsonicPodcastChannel } from '~/types/subsonicPodcasts'
import type { SubsonicSong } from '~/types/subsonicSong'
import type { SubsonicTranscodeDecisionResponse, TranscodeDecision } from '~/types/subsonicTranscode'
import { debugLog } from '~/logic/logger'
import { albumSeed, apiKey, artistSeed, backendUrl } from '~/stores/main'
import { clearApiKey, generateSeed } from './common'
import { getTranscodeClientInfo } from './transcodeDecision'

const concurrencyMap = new Map<string, Promise<any>>()

export interface PostArtOptions {
  musicbrainz_id: string
  image?: Blob
  url?: string
}

export async function createNewApiKeyWithTokenAndSalt(username: string, token: string, salt: string): Promise<string> {
  try {
    const formData = new FormData()
    formData.append('u', username)
    formData.append('t', token)
    formData.append('s', salt)
    formData.append('v', '1.16.1')
    formData.append('c', 'zeneclient')
    formData.append('f', 'json')

    const path = '/rest/createApiKey.view'
    const url = `${backendUrl.value}${path}`

    const response = await fetch(url, {
      method: 'POST',
      body: formData,
    })
    const data = await response.json() as Types.SubsonicResponseWrapper

    if (data['subsonic-response'].status !== 'ok') {
      throw new Error(data['subsonic-response'].error?.message ?? 'Failed to create new API key')
    }
    const apiKeysResponse = data['subsonic-response'] as Types.SubsonicApiKeyResponse
    return apiKeysResponse.apiKeys.apiKey[0].api_key
  }
  catch (error) {
    debugLog(error as string)
    return ''
  }
}

export async function fetchApiKeysWithTokenAndSalt(username: string, token: string, salt: string): Promise<Types.SubsonicApiKeyResponse> {
  try {
    const formData = new FormData()
    formData.append('u', username)
    formData.append('t', token)
    formData.append('s', salt)
    formData.append('v', '1.16.1')
    formData.append('c', 'zeneclient')
    formData.append('f', 'json')

    const path = '/rest/getApiKeys.view'
    const url = `${backendUrl.value}${path}`
    const response = await fetch(url, {
      method: 'POST',
      body: formData,
    })
    const data = await response.json() as Types.SubsonicResponseWrapper

    if (data['subsonic-response'].status !== 'ok') {
      throw new Error(data['subsonic-response'].error?.message ?? 'Failed to fetch existing API keys')
    }
    return data['subsonic-response'] as Types.SubsonicApiKeyResponse
  }
  catch (error) {
    debugLog(error as string)
    return {} as Types.SubsonicApiKeyResponse
  }
}

export async function openSubsonicFetchRequest<T>(path: string, options: RequestInit = {}): Promise<T> {
  if (apiKey.value == null || apiKey.value.length === 0) {
    const router = useRouter()
    await router.push('/login')
  }

  const formDataEntries = [] as [string, string][]
  (options?.body as FormData)?.forEach((value: FormDataEntryValue, key: string) => {
    formDataEntries.push([
      key,
      value.toString(),
    ])
  })

  const concurrencyKey = `${path}|${options.method}|${JSON.stringify(formDataEntries)}|${JSON.stringify(options.body)}`
  if (concurrencyMap.has(concurrencyKey)) {
    return concurrencyMap.get(concurrencyKey) as Promise<T>
  }

  const formData = new FormData()
  formData.append('apiKey', apiKey.value)
  formData.append('f', 'json')
  formData.append('v', '1.16.0')
  formData.append('c', 'zene-frontend')

  // append formdata to existing body
  if (options.body instanceof FormData) {
    formData.forEach((value, key) => {
      (options.body as FormData).append(key, value)
    })
  }
  else {
    options.body = formData
  }

  options.method = options.method ?? 'POST'

  const promise = async <T>(path: string, options: RequestInit): Promise<T> => {
    const restPath = `/rest/${path}`
    const url = `${backendUrl.value}${restPath}`
    const response = await fetch(url, options)

    try {
      const jsonData = await response.json() as Types.SubsonicResponseWrapper
      if (jsonData['subsonic-response']?.status === 'error' && [40, 44].includes(jsonData['subsonic-response']?.error?.code ?? 0)) {
      // user is not authenticated
        await clearApiKey()
        const router = useRouter()
        await router.push('/login')
      }
      else {
        return jsonData['subsonic-response'] as T
      }
    }
    catch (error) {
      console.error('Error fetching data:', error)
    }
    return {} as T
  }

  const promiseInstance = promise(path, options)
  concurrencyMap.set(concurrencyKey, promiseInstance)
  void promiseInstance.finally(() => {
    concurrencyMap.delete(concurrencyKey)
  })

  return promiseInstance as Promise<T>
}

export async function fetchAlbum(musicbrainz_album_id: string): Promise<SubsonicAlbum> {
  const formData = new FormData()
  formData.append('id', musicbrainz_album_id)
  const response = await openSubsonicFetchRequest<Types.SubsonicAlbumResponse>('getAlbum', {
    body: formData,
  })
  return response.album
}

export async function fetchShares(): Promise<SubsonicSharesResponse> {
  const response = await openSubsonicFetchRequest<SubsonicSharesResponse>('getShares')
  return response
}

export async function fetchAlbums({ type, size, offset, seed }: { type: string, size?: number, offset?: number, seed?: number }): Promise<SubsonicAlbum[] | null> {
  try {
    const formData = new FormData()
    formData.append('type', type)
    if (size !== undefined && size > 0) {
      formData.append('size', size.toString())
    }
    else {
      formData.append('size', '1000000')
    }
    if (offset !== undefined && offset > 0) {
      formData.append('offset', offset.toString())
    }
    if (type === 'random') {
      if (seed === undefined || seed <= 0) {
        albumSeed.value = generateSeed()
      }
      formData.append('seed', albumSeed.value.toString())
    }
    const response = await openSubsonicFetchRequest<Types.SubsonicAlbumListResponse>('getAlbumList', {
      body: formData,
    })
    return response.albumList.album
  }
  catch (error) {
    debugLog(error as string)
    return null
  }
}

export async function fetchRandomTracks({ limit, offset, seed }: { limit?: number, offset?: number, seed?: number }): Promise<SubsonicSong[]> {
  const options: RequestInit = {}

  const formData = new FormData()
  if (offset !== undefined && offset > 0) {
    formData.append('offset', offset.toString())
  }
  if (limit !== undefined && limit > 0) {
    formData.append('size', limit.toString())
  }
  else {
    formData.append('size', '1000000')
  }
  if (seed !== undefined && seed > 0) {
    formData.append('seed', seed.toString())
  }
  options.body = formData

  const response = await openSubsonicFetchRequest<Types.SubsonicRandomSongsResponse>('getRandomSongs', options)
  return response.randomSongs.song
}

export async function fetchArtist(musicbrainz_artist_id: string): Promise<SubsonicArtist> {
  const formData = new FormData()
  formData.append('id', musicbrainz_artist_id)
  const response = await openSubsonicFetchRequest<Types.SubsonicArtistResponse>('getArtist', {
    body: formData,
  })
  return response.artist
}

export async function fetchArtistInfo(musicbrainz_artist_id: string, limit = 20): Promise<SubsonicArtistInfo> {
  const formData = new FormData()
  formData.append('id', musicbrainz_artist_id)
  formData.append('count', limit.toString())
  const response = await openSubsonicFetchRequest<Types.SubsonicArtistInfoResponse>('getArtistInfo', {
    body: formData,
  })
  return response.artistInfo
}

export async function fetchArtistList({ type, limit, offset, seed }: { type: string, limit?: number, offset?: number, seed?: number }): Promise<SubsonicArtist[] | null> {
  try {
    const formData = new FormData()
    formData.append('type', type)
    if (limit !== undefined && limit > 0) {
      formData.append('size', limit.toString())
    }
    if (offset !== undefined && offset > 0) {
      formData.append('offset', offset.toString())
    }
    if (type === 'random') {
      if (seed === undefined || seed <= 0) {
        artistSeed.value = generateSeed()
      }
      formData.append('seed', artistSeed.value.toString())
    }
    const response = await openSubsonicFetchRequest<Types.SubsonicArtistListResponse>('getArtistList', {
      body: formData,
    })
    const artists = response.artistList.artist
    return artists
  }
  catch (error) {
    debugLog(error as string)
    return null
  }
}

export async function fetchArtistTopSongs(musicbrainz_artist_id: string, limit = 50, offset = 0): Promise<SubsonicSong[]> {
  const formData = new FormData()
  formData.append('id', musicbrainz_artist_id)
  formData.append('count', limit.toString())
  if (offset > 0) {
    formData.append('offset', offset.toString())
  }
  const response = await openSubsonicFetchRequest<Types.SubsonicTopSongsResponse>('getTopSongs', {
    body: formData,
  })
  return response.topSongs.song
}

export async function postScrobble(musicbrainz_track_id: string): Promise<boolean> {
  const formData = new FormData()
  formData.append('id', musicbrainz_track_id)
  const response = await openSubsonicFetchRequest<Types.SubsonicResponse>('scrobble', {
    body: formData,
  })
  return response.status === 'ok'
}

export async function fetchGenres(count?: number) {
  const response = await openSubsonicFetchRequest<Types.SubsonicGenresResponse>('getGenres')
  const allGenres = response.genres.genre.filter(genre => genre.value.trim().length > 0)
  if (allGenres.length === 0) {
    return [] as SubsonicGenre[]
  }
  if (count !== undefined) {
    return allGenres.slice(0, count)
  }
  return allGenres
}

export async function fetchLyrics(musicbrainz_song_id: string): Promise<StructuredLyric | null> {
  const formData = new FormData()
  formData.append('id', musicbrainz_song_id)
  const response = await openSubsonicFetchRequest<Types.SubsonicLyricsListResponse>('getLyricsBySongId', {
    body: formData,
  })
  if (response.lyricsList?.structuredLyrics?.length > 0) {
    return response.lyricsList.structuredLyrics[0]
  }
  else {
    return null
  }
}

export async function fetchSongsByGenre(genre: string, limit?: number, offset?: number): Promise<SubsonicSong[]> {
  const formData = new FormData()
  formData.append('genre', genre)
  if (limit !== undefined) {
    formData.append('count', limit.toString())
  }
  else {
    formData.append('count', '1000000')
  }
  if (offset !== undefined) {
    formData.append('offset', offset.toString())
  }
  const response = await openSubsonicFetchRequest<Types.SubsonicSongsByGenreResponse>('getSongsByGenre', {
    body: formData,
  })
  return response.songsByGenre.song
}

export async function fetchSong(musicbrainz_track_id: string): Promise<SubsonicSong> {
  const formData = new FormData()
  formData.append('id', musicbrainz_track_id)
  const response = await openSubsonicFetchRequest<Types.SubsonicSongResponse>('getSong', {
    body: formData,
  })
  return response.song
}

export async function fetchSearchResults(query: string, limit = 50): Promise<SearchResult> {
  const formData = new FormData()
  formData.append('query', query)
  formData.append('artistcount', limit.toString())
  formData.append('albumcount', limit.toString())
  formData.append('songcount', limit.toString())
  const response = await openSubsonicFetchRequest<Types.SubsonicSearchResponse>('search2', {
    body: formData,
  })
  const artists = response.searchResult2.artist
  const albums = response.searchResult2.album
  const songs = response.searchResult2.song

  const allGenres = await fetchGenres()
  const searchedGenres = allGenres.filter(genre => genre.value.toLowerCase().includes(query.toLowerCase())).splice(0, limit)
  return {
    artists,
    albums,
    songs,
    genres: searchedGenres,
  }
}

export type ArtSseMessage = { source: 'Deezer', data: string }
  | { source: 'CoverArtArchive', data: string }
  | { source: 'LocalArt', data: { folderArt: string, embeddedArt: string } }

export async function useServerSentEventsForAlbumArt(albumId: string, onMessage: (data: ArtSseMessage) => void, onError: (error: any) => void, onComplete: () => void): Promise<EventSource> {
  const params = new URLSearchParams()
  params.append('apiKey', apiKey.value)
  params.append('f', 'json')
  params.append('v', '1.16.0')
  params.append('c', 'zene-frontend')
  params.append('id', albumId)

  const path = `/rest/getalbumartssse?${params.toString()}`
  const url = `${backendUrl.value}${path}`
  const eventSource = new EventSource(url)

  eventSource.addEventListener('message', (event) => {
    const data = JSON.parse(event.data as string) as ArtSseMessage
    onMessage(data)
  })

  eventSource.addEventListener('done', () => {
    debugLog('SSE completed — closing stream')
    onComplete()
    eventSource.close()
  })

  eventSource.onerror = (err) => {
    onError(err)
  }

  return eventSource
}

export async function postNewAlbumArt(options: PostArtOptions): Promise<Types.SubsonicResponse> {
  const formData = new FormData()
  formData.append('id', options.musicbrainz_id)
  if (options.image) {
    formData.append('file', options.image)
  }
  if (options.url != null) {
    formData.append('url', options.url)
  }

  const response = await openSubsonicFetchRequest<Types.SubsonicResponse>('updateAlbumArt', {
    body: formData,
  })
  return response
}

export async function useServerSentEventsForPodcast(podcastId: string, onMessage: (data: SubsonicPodcastChannel) => void, onError: (error: any) => void): Promise<EventSource> {
  const params = new URLSearchParams()
  params.append('apiKey', apiKey.value)
  params.append('f', 'json')
  params.append('v', '1.16.0')
  params.append('c', 'zene-frontend')
  params.append('id', podcastId)

  const path = `/rest/getpodcastssse?${params.toString()}`
  const url = `${backendUrl.value}${path}`
  const eventSource = new EventSource(url)

  eventSource.addEventListener('message', (event) => {
    const data = JSON.parse(event.data as string) as SubsonicPodcastChannel
    onMessage(data)
  })

  eventSource.addEventListener('done', () => {
    debugLog('SSE completed — closing stream')
    eventSource.close()
  })

  eventSource.onerror = (err) => {
    onError(err)
  }

  return eventSource
}

export async function downloadMediaBlob(mediaId: string): Promise<Blob> {
  const formData = new FormData()
  formData.append('apiKey', apiKey.value)
  formData.append('f', 'json')
  formData.append('v', '1.16.0')
  formData.append('c', 'zene-frontend')
  formData.append('id', mediaId)

  const path = '/rest/download.view'
  const url = `${backendUrl.value}${path}`
  const response = await fetch(url, {
    method: 'POST',
    body: formData,
  })

  if (!response.ok) {
    throw new Error(`Failed to download media from ${url}: ${response.statusText}`)
  }
  const blob = await response.blob()
  return blob
}

export async function postStarToggle(musicbrainz_id: string, starred: boolean): Promise<Types.SubsonicResponse> {
  const formData = new FormData()
  formData.append('id', musicbrainz_id)

  if (starred) {
    return openSubsonicFetchRequest<Types.SubsonicResponse>('star', {
      body: formData,
    })
  }
  else {
    return openSubsonicFetchRequest<Types.SubsonicResponse>('unstar', {
      body: formData,
    })
  }
}

export async function setRating(musicbrainz_id: string, rating: number): Promise<Types.SubsonicResponse> {
  const ratingInt = Number.parseInt(rating.toString(), 10)
  if (Number.isNaN(ratingInt) || ratingInt < 0 || ratingInt > 5) {
    throw new Error('Rating must be an integer between 0 and 5')
  }
  const formData = new FormData()
  formData.append('id', musicbrainz_id)
  formData.append('rating', rating.toString())

  return openSubsonicFetchRequest<Types.SubsonicResponse>('setRating', {
    body: formData,
  })
}

export async function fetchPodcastChannel(podcastChannelId: string): Promise<Types.SubsonicPodcastChannelsResponse> {
  const formData = new FormData()
  formData.append('id', podcastChannelId)
  const response = await openSubsonicFetchRequest<Types.SubsonicPodcastChannelsResponse>('getpodcasts', {
    body: formData,
  })
  return response
}

export async function getButterchurnPresets({ random = true, count = 100 }: { random?: boolean, count?: number }): Promise<ButterchurnPreset[]> {
  try {
    const formData = new FormData()
    formData.append('apiKey', apiKey.value)
    formData.append('f', 'json')
    formData.append('v', '1.16.0')
    formData.append('c', 'zene-frontend')
    formData.append('random', random.toString())
    formData.append('count', count.toString())

    const path = '/rest/getbutterchurnpresets'
    const url = `${backendUrl.value}${path}`
    const response = await fetch(url, {
      method: 'POST',
      body: formData,
    })
    const data = await response.json() as ButterchurnPreset[]

    return data
  }
  catch (error) {
    debugLog(error as string)
    return []
  }
}

export async function fetchFfVersions(): Promise<FfVersionsResponse> {
  const formData = new FormData()
  formData.append('apiKey', apiKey.value)
  formData.append('f', 'json')
  formData.append('v', '1.16.0')
  formData.append('c', 'zene-frontend')
  const path = '/rest/getffversions.view'
  const url = `${backendUrl.value}${path}`
  const response = await fetch(url, {
    method: 'POST',
    body: formData,
  })
  const data = await response.json() as { ffmpeg_version: string, ffprobe_version: string }
  return data
}

export async function downloadNewFfBinaries(): Promise<Types.SubsonicResponse> {
  return openSubsonicFetchRequest<Types.SubsonicResponse>('downloadffbinaries')
}

export async function useServerSentEventsForArtistArt(artistId: string, onMessage: (data: ArtSseMessage) => void, onError: (error: any) => void, onComplete: () => void): Promise<EventSource> {
  const params = new URLSearchParams()
  params.append('apiKey', apiKey.value)
  params.append('f', 'json')
  params.append('v', '1.16.0')
  params.append('c', 'zene-frontend')
  params.append('id', artistId)

  const path = `/rest/getartistartssse?${params.toString()}`
  const url = `${backendUrl.value}${path}`
  const eventSource = new EventSource(url)

  eventSource.addEventListener('message', (event) => {
    const data = JSON.parse(event.data as string) as ArtSseMessage
    onMessage(data)
  })

  eventSource.addEventListener('done', () => {
    debugLog('SSE completed — closing stream')
    eventSource.close()
    onComplete()
  })

  eventSource.onerror = (err) => {
    onError(err)
  }

  return eventSource
}

export async function postNewArtistArt(options: PostArtOptions): Promise<Types.SubsonicResponse> {
  const formData = new FormData()
  formData.append('id', options.musicbrainz_id)
  if (options.image) {
    formData.append('file', options.image)
  }
  if (options.url != null) {
    formData.append('url', options.url)
  }

  const response = await openSubsonicFetchRequest<Types.SubsonicResponse>('updateArtistArt', {
    body: formData,
  })
  return response
}

export async function deleteAudioCache(): Promise<Types.SubsonicResponse> {
  return openSubsonicFetchRequest<Types.SubsonicResponse>('deleteaudiocache')
}

export function getAuthenticatedAvatarUrl(userId: number): string {
  const queryParams = new URLSearchParams({
    apiKey: apiKey.value,
    c: 'zene-frontend',
    v: '1.6.0',
    f: 'json',
    id: userId.toString(),
  })
  const path = `/rest/getAvatar?${queryParams.toString()}`
  const url = `${backendUrl.value}${path}`
  return url
}

export async function postAvatarImage(options: { userId: number, file: Blob }): Promise<Types.SubsonicResponse> {
  const formData = new FormData()
  formData.append('id', options.userId.toString())
  formData.append('avatar', options.file)

  return openSubsonicFetchRequest<Types.SubsonicResponse>('updateAvatar', {
    body: formData,
  })
}

export async function getTranscodeDecision(mediaId: string, mediaType: 'song' | 'podcast'): Promise<TranscodeDecision> {
  const queryParams = new URLSearchParams({
    apiKey: apiKey.value,
    c: 'zene-frontend',
    v: '1.6.0',
    f: 'json',
    mediaId: mediaId.toString(),
    mediaType,
  })
  const clientInfo = await getTranscodeClientInfo()

  const path = `/rest/getTranscodeDecision?${queryParams.toString()}`
  const url = `${backendUrl.value}${path}`
  const response = await fetch(url, {
    method: 'POST',
    body: JSON.stringify(clientInfo),
    headers: {
      'Content-Type': 'application/json',
    },
  })
  if (!response.ok) {
    throw new Error(`Failed to get transcode decision from ${url}: ${response.statusText}`)
  }
  const data = await response.json() as SubsonicTranscodeDecisionResponse
  return data['subsonic-response'].transcodeDecision
}
