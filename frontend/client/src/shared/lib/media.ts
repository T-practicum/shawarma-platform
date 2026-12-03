import { apiBaseUrl } from '../api/client'
import type { Photo } from '../api/schemas'

/** Resolves a backend relative media path against the configured API origin when needed. */
export function resolvePhotoUrl(photo: Photo | null | undefined): string | null {
  if (!photo?.url) return null
  try {
    const apiBase = new URL(apiBaseUrl)
    const url = new URL(photo.url, apiBase.origin)
    return url.origin === apiBase.origin && ['http:', 'https:'].includes(url.protocol) && !url.username && !url.password
      ? url.href
      : null
  } catch {
    return null
  }
}
