import { describe, expect, it } from 'vitest'
import {
  MAX_PHOTO_BYTES,
  photoDimensionsLabel,
  resolvePhotoUrl,
  validatePhotoFile,
} from './media'

describe('media helpers', () => {
  it('validates JPEG and PNG files up to 8 MiB', () => {
    const empty = new File([], 'empty.jpg', { type: 'image/jpeg' })
    expect(validatePhotoFile(empty)).toContain('пустой')

    const gif = new File([new Uint8Array([1, 2, 3])], 'anim.gif', { type: 'image/gif' })
    expect(validatePhotoFile(gif)).toContain('JPEG или PNG')

    const tooLarge = new File([new Uint8Array(MAX_PHOTO_BYTES + 1)], 'big.jpg', {
      type: 'image/jpeg',
    })
    expect(validatePhotoFile(tooLarge)).toContain('8 МБ')

    const validJpeg = new File([new Uint8Array([0xff, 0xd8, 0xff])], 'ok.jpg', {
      type: 'image/jpeg',
    })
    expect(validatePhotoFile(validJpeg)).toBeNull()

    const validByExt = new File([new Uint8Array([0x89, 0x50, 0x4e, 0x47])], 'ok.png', {
      type: '',
    })
    expect(validatePhotoFile(validByExt)).toBeNull()
  })

  it('resolves photo URLs and formats dimensions', () => {
    expect(resolvePhotoUrl(null)).toBeNull()
    expect(
      resolvePhotoUrl({
        url: '/api/v1/media/58c656af-778f-4c21-940b-fc5645f18e98',
        width: 1200,
        height: 800,
      }),
    ).toMatch(/\/api\/v1\/media\/58c656af-778f-4c21-940b-fc5645f18e98$/)

    expect(
      photoDimensionsLabel({
        url: '/api/v1/media/58c656af-778f-4c21-940b-fc5645f18e98',
        width: 1200,
        height: 800,
      }),
    ).toBe('1200 × 800 px')
  })
})
