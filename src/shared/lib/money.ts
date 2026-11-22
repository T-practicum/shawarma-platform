export function toCents(value: number): number {
  const result = Math.round(value * 100)
  if (!Number.isFinite(value) || value < 0 || !Number.isSafeInteger(result) || Math.abs(value * 100 - result) >= 0.0001) throw new RangeError('Некорректная сумма')
  return result
}
export function formatMoney(value: number | null | undefined): string {
  if (value == null) return 'Стоимость уточняется'
  return new Intl.NumberFormat('ru-RU', { style: 'currency', currency: 'RUB', minimumFractionDigits: Number.isInteger(value) ? 0 : 2, maximumFractionDigits: 2 }).format(value)
}
export function selectionTotal(basePrice: number, modifierPrices: number[], quantity: number): number {
  if (!Number.isSafeInteger(quantity) || quantity < 1) throw new RangeError('Некорректное количество')
  const unit = BigInt(toCents(basePrice)) + modifierPrices.reduce((sum, price) => sum + BigInt(toCents(price)), 0n)
  const total = unit * BigInt(quantity)
  if (total > 9999999999n) throw new RangeError('Сумма превышает допустимый лимит')
  return Number(total) / 100
}
