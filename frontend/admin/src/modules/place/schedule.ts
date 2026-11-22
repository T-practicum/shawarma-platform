import type { ManagedPlace, PlaceScheduleUpdate } from '../../shared/api/models'

export type Schedule = Pick<ManagedPlace, 'opening_time' | 'closing_time'>
const clockPattern = /^([01]\d|2[0-3]):[0-5]\d$/

export function scheduleErrors(schedule: Schedule): Partial<Record<keyof Schedule, string>> {
  const errors: Partial<Record<keyof Schedule, string>> = {}
  if (!clockPattern.test(schedule.opening_time))
    errors.opening_time = 'Укажите открытие в формате ЧЧ:ММ.'
  if (!clockPattern.test(schedule.closing_time))
    errors.closing_time = 'Укажите закрытие в формате ЧЧ:ММ.'
  if (
    !errors.opening_time &&
    !errors.closing_time &&
    schedule.opening_time >= schedule.closing_time
  )
    errors.closing_time = 'Закрытие должно быть позже открытия в тот же день.'
  return errors
}

export function schedulePatch(baseline: Schedule, draft: Schedule): PlaceScheduleUpdate {
  return {
    ...(draft.opening_time !== baseline.opening_time ? { opening_time: draft.opening_time } : {}),
    ...(draft.closing_time !== baseline.closing_time ? { closing_time: draft.closing_time } : {}),
  }
}

export function scheduleConflict(
  baseline: Schedule,
  current: Schedule,
  patch: PlaceScheduleUpdate,
) {
  return (
    (patch.opening_time !== undefined && baseline.opening_time !== current.opening_time) ||
    (patch.closing_time !== undefined && baseline.closing_time !== current.closing_time)
  )
}
