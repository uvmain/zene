import type { PlayItem } from '~/types'

export function decodeNativeItem(data: string): PlayItem {
  try {
    const item: unknown = JSON.parse(data)
    if (item != null && typeof item === 'object' && !Array.isArray(item))
      return item
  }
  catch {}
  return {}
}
