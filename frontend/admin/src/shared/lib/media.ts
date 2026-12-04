import { apiBaseUrl } from '../api/client'
import type { Photo } from '../api/models'

export const MAX_PHOTO_BYTES = 8 * 1024 * 1024

export function validatePhotoFile(file: File): string | null {
  if (!file.size) {
    return 'Выбран пустой файл. Выберите изображение JPEG или PNG.'
  }
  if (file.size > MAX_PHOTO_BYTES) {
    return 'Файл больше 8 МБ. Уменьшите изображение и попробуйте снова.'
  }
  const type = file.type.toLowerCase()
  const ext = file.name.toLowerCase().split('.').pop() ?? ''
  const validType =
    type === 'image/jpeg' ||
    type === 'image/png' ||
    (!type && ['jpg', 'jpeg', 'png'].includes(ext))
  if (!validType) {
    return 'Поддерживаются только изображения JPEG или PNG.'
  }
  return null
}

export function resolvePhotoUrl(photo: Photo | null | undefined): string | null {
  if (!photo?.url) return null
  if (/^https?:\/\//i.test(photo.url)) return photo.url
  const origin = new URL(apiBaseUrl).origin
  return new URL(photo.url, origin).toString()
}

export function photoDimensionsLabel(photo: Photo | null | undefined): string {
  if (!photo) return ''
  return `${photo.width} × ${photo.height} px`
}
