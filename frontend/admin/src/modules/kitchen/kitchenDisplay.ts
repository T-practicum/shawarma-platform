export const CARD_SCALE_MIN = 60
export const CARD_SCALE_MAX = 180
export const CARD_SCALE_STEP = 10

const storageKey = 'shawarma.kitchen.display'

export const defaultKitchenDisplay = { scale: 100, singleColumn: false }
export type KitchenDisplay = typeof defaultKitchenDisplay

export function loadKitchenDisplay(): KitchenDisplay {
  try {
    const saved: Partial<KitchenDisplay> | null = JSON.parse(
      localStorage.getItem(storageKey) ?? 'null',
    )
    const scale = saved?.scale
    return {
      scale:
        typeof scale === 'number' &&
        scale >= CARD_SCALE_MIN &&
        scale <= CARD_SCALE_MAX &&
        (scale - CARD_SCALE_MIN) % CARD_SCALE_STEP === 0
          ? scale
          : defaultKitchenDisplay.scale,
      singleColumn: saved?.singleColumn === true,
    }
  } catch {
    return { ...defaultKitchenDisplay }
  }
}

export function saveKitchenDisplay(display: KitchenDisplay) {
  try {
    localStorage.setItem(storageKey, JSON.stringify(display))
  } catch {
    // Display settings still apply while the page is open.
  }
}
