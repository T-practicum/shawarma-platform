import { computed, onMounted, ref, watch } from 'vue'
import { storeToRefs } from 'pinia'
import { useQueryClient } from '@tanstack/vue-query'
import { ApiError, errorMessage } from '../../shared/api/errors'
import {
  getManagedPlace,
  pausePlace,
  removePlacePhoto,
  resumePlace,
  updatePlaceCoordinates,
  updatePlaceSchedule,
  uploadPlacePhoto,
} from '../../shared/api/operations'
import type { ManagedPlace, PlaceCoordinates } from '../../shared/api/models'
import { useSessionStore } from '../auth/session'
import { usePlaceCommandState, type PlaceCommand } from './commandState'
import { coordinatesEqual } from './coordinates'
import { scheduleConflict, scheduleErrors, schedulePatch, type Schedule } from './schedule'

export function usePlaceActions() {
  const session = useSessionStore()
  const cache = useQueryClient()
  const state = usePlaceCommandState()
  const {
    pending,
    busy,
    checking,
    message,
    failure,
    conflict,
    coordinatesConflict,
    lastVerified,
    verificationCount,
  } = storeToRefs(state)
  const key = () => [
    'session',
    session.generation,
    'management',
    session.accessGeneration,
    session.employee?.place_id,
    'place',
  ]
  const sameScope = (generation: number, access: number) =>
    session.generation === generation && session.accessGeneration === access && session.canManage

  function apply(place: ManagedPlace) {
    cache.setQueryData(key(), place)
    void cache.invalidateQueries({
      queryKey: ['session', session.generation, 'place', place.place_id],
    })
  }

  async function verify(attempts = 1) {
    const command = pending.value
    if (!command || checking.value || !session.canManage || !navigator.onLine) return
    const generation = session.generation
    const access = session.accessGeneration
    const placeId = session.employee!.place_id
    checking.value = true
    try {
      await cache.cancelQueries({ queryKey: key() })
      for (let index = 0; index < attempts; index++) {
        if (index) await new Promise((resolve) => setTimeout(resolve, 1500 * index))
        if (!sameScope(generation, access)) return
        try {
          const current = await getManagedPlace(placeId)
          if (!sameScope(generation, access)) return
          apply(current)
          lastVerified.value = Date.now()
          verificationCount.value++
          const reached =
            command.kind === 'schedule'
              ? Object.entries(command.patch).every(
                  ([field, value]) => current[field as keyof Schedule] === value,
                )
              : command.kind === 'coordinates'
                ? coordinatesEqual(current.coordinates, command.coordinates)
                : command.kind === 'pause'
                  ? current.status === 'PAUSED'
                  : current.status !== 'PAUSED'
          if (reached) {
            state.clearPending()
            failure.value = ''
            message.value = 'Текущее состояние точки проверено. Данные обновлены.'
            return
          }
        } catch (error) {
          if (!sameScope(generation, access)) return
          failure.value = errorMessage(error, 'place')
        }
      }
    } finally {
      if (sameScope(generation, access)) checking.value = false
    }
  }

  async function execute(command: PlaceCommand, baseline?: Schedule): Promise<ManagedPlace | null> {
    if (busy.value || pending.value || !session.canManage) return null
    const generation = session.generation
    const access = session.accessGeneration
    const placeId = session.employee!.place_id
    busy.value = true
    failure.value = ''
    message.value = ''
    conflict.value = null
    coordinatesConflict.value = null
    let sent = false
    try {
      if (!navigator.onLine)
        throw new ApiError('Нет связи. Обновите состояние точки перед действием.', {
          kind: 'validation',
        })
      await cache.cancelQueries({ queryKey: key() })
      const current = await getManagedPlace(placeId)
      if (!sameScope(generation, access)) return null
      apply(current)
      if (command.kind === 'schedule') {
        if (!baseline || scheduleConflict(baseline, current, command.patch)) {
          conflict.value = current
          throw new ApiError(
            'График изменён другим сотрудником. Сравните часы перед сохранением.',
            { kind: 'validation' },
          )
        }
        const errors = scheduleErrors({ ...current, ...command.patch })
        if (Object.keys(errors).length) {
          conflict.value = current
          throw new ApiError(
            'С учётом текущих часов закрытие должно быть позже открытия. Проверьте график.',
            { kind: 'validation' },
          )
        }
      } else if (command.kind === 'coordinates') {
        if (coordinatesEqual(current.coordinates, command.coordinates)) {
          message.value =
            command.coordinates === null
              ? 'Координаты точки уже сброшены.'
              : 'Координаты точки актуальны.'
          return current
        }
        if (!coordinatesEqual(current.coordinates, command.expected)) {
          coordinatesConflict.value = current
          throw new ApiError(
            'Координаты точки изменены другим сотрудником. Сравните значения перед сохранением.',
            { kind: 'validation' },
          )
        }
      } else if (command.kind === 'pause' && current.status !== 'OPEN') {
        throw new ApiError('Сейчас приём нельзя приостановить. Состояние точки обновлено.', {
          kind: 'validation',
        })
      } else if (command.kind === 'resume' && current.status !== 'PAUSED') {
        message.value = 'Пауза уже завершилась. Состояние точки обновлено.'
        return current
      }
      state.remember(command)
      sent = true
      if (command.kind === 'schedule') {
        const updated = await updatePlaceSchedule(placeId, command.patch)
        if (!sameScope(generation, access)) return null
        await cache.cancelQueries({ queryKey: key() })
        if (!sameScope(generation, access)) return null
        state.clearPending()
        apply(updated)
        message.value = 'График сохранён. Изменения уже действуют.'
        return updated
      }
      if (command.kind === 'coordinates') {
        const updated = await updatePlaceCoordinates(placeId, {
          coordinates: command.coordinates,
          expected_coordinates: command.expected,
        })
        if (!sameScope(generation, access)) return null
        await cache.cancelQueries({ queryKey: key() })
        if (!sameScope(generation, access)) return null
        state.clearPending()
        apply(updated)
        message.value =
          command.coordinates === null
            ? 'Координаты точки сброшены.'
            : 'Координаты точки сохранены.'
        return updated
      }
      const updated =
        command.kind === 'pause'
          ? await pausePlace(placeId, { pause_minutes: command.minutes })
          : await resumePlace(placeId)
      if (!sameScope(generation, access)) return null
      await cache.cancelQueries({ queryKey: key() })
      if (!sameScope(generation, access)) return null
      state.clearPending()
      cache.setQueryData<ManagedPlace>(key(), (data) => (data ? { ...data, ...updated } : data))
      message.value =
        command.kind === 'pause'
          ? 'Приём заказов приостановлен.'
          : 'Пауза снята. Статус определяется графиком.'
      void cache.invalidateQueries({ queryKey: key() })
      void cache.invalidateQueries({ queryKey: ['session', session.generation, 'place', placeId] })
      return null
    } catch (error) {
      if (!sameScope(generation, access)) return null
      if (sent && error instanceof ApiError && error.outcomeUnknown) {
        failure.value =
          'Не удалось подтвердить изменение точки. Проверяем текущее состояние без повторной команды.'
        await verify(3)
      } else {
        state.clearPending()
        failure.value = errorMessage(error, 'place')
        if (error instanceof ApiError && error.status === 409) {
          if (error.code === 'PLACE_COORDINATES_CONFLICT') {
            try {
              const latest = await getManagedPlace(placeId)
              if (sameScope(generation, access)) {
                apply(latest)
                coordinatesConflict.value = latest
              }
            } catch {
              void cache.invalidateQueries({ queryKey: key() })
            }
          } else {
            void cache.invalidateQueries({ queryKey: key() })
          }
        }
      }
      return null
    } finally {
      if (sameScope(generation, access)) busy.value = false
    }
  }

  function saveSchedule(baseline: Schedule, draft: Schedule) {
    const patch = schedulePatch(baseline, draft)
    if (Object.keys(scheduleErrors(draft)).length || !Object.keys(patch).length)
      return Promise.resolve(null)
    return execute({ kind: 'schedule', patch }, baseline)
  }

  function saveCoordinates(expected: PlaceCoordinates, coordinates: PlaceCoordinates) {
    if (coordinatesEqual(expected, coordinates)) return Promise.resolve(null)
    return execute({ kind: 'coordinates', coordinates, expected })
  }

  function acknowledge() {
    if (
      !navigator.onLine ||
      checking.value ||
      verificationCount.value < 3 ||
      Date.now() - lastVerified.value > 30_000
    )
      return
    state.clearPending()
    failure.value = ''
    message.value = 'Актуальное состояние проверено. При необходимости выполните новое действие.'
  }
  const recover = () => {
    if (pending.value && !busy.value && session.canManage) void verify(3)
  }
  onMounted(recover)
  watch(() => session.canManage, recover)

  const photoBusy = ref(false)
  const photoError = ref('')
  const photoNotice = ref('')

  watch(
    () => [session.generation, session.accessGeneration] as const,
    () => {
      photoBusy.value = false
      photoError.value = ''
      photoNotice.value = ''
    },
  )

  async function refreshPlacePhotoState(generation: number, access: number, placeId: number) {
    try {
      const current = await getManagedPlace(placeId)
      if (!sameScope(generation, access)) return
      apply(current)
    } catch {
      void cache.invalidateQueries({ queryKey: key() })
      void cache.invalidateQueries({ queryKey: ['session', generation, 'place', placeId] })
    }
  }

  async function uploadPhoto(file: File): Promise<boolean> {
    if (photoBusy.value || !session.canManage || !navigator.onLine) return false
    const generation = session.generation
    const access = session.accessGeneration
    const placeId = session.employee!.place_id
    photoBusy.value = true
    photoError.value = ''
    photoNotice.value = ''
    try {
      const uploaded = await uploadPlacePhoto(placeId, file)
      if (!sameScope(generation, access)) return false
      const photo = {
        url: `/api/v1/media/${uploaded.photo_id}`,
        width: uploaded.width,
        height: uploaded.height,
      }
      cache.setQueryData<ManagedPlace>(key(), (data) => (data ? { ...data, photo } : data))
      void refreshPlacePhotoState(generation, access, placeId)
      photoNotice.value = 'Фотография точки обновлена.'
      return true
    } catch (error) {
      if (!sameScope(generation, access)) return false
      photoError.value = errorMessage(error, 'photo')
      if (error instanceof ApiError && error.outcomeUnknown) {
        void refreshPlacePhotoState(generation, access, placeId)
      }
      return false
    } finally {
      if (sameScope(generation, access)) photoBusy.value = false
    }
  }

  async function removePhoto(): Promise<boolean> {
    if (photoBusy.value || !session.canManage || !navigator.onLine) return false
    const generation = session.generation
    const access = session.accessGeneration
    const placeId = session.employee!.place_id
    photoBusy.value = true
    photoError.value = ''
    photoNotice.value = ''
    try {
      await removePlacePhoto(placeId)
      if (!sameScope(generation, access)) return false
      cache.setQueryData<ManagedPlace>(key(), (data) => (data ? { ...data, photo: null } : data))
      void refreshPlacePhotoState(generation, access, placeId)
      photoNotice.value = 'Фотография точки удалена.'
      return true
    } catch (error) {
      if (!sameScope(generation, access)) return false
      photoError.value = errorMessage(error, 'photo')
      if (error instanceof ApiError && error.outcomeUnknown) {
        void refreshPlacePhotoState(generation, access, placeId)
      }
      return false
    } finally {
      if (sameScope(generation, access)) photoBusy.value = false
    }
  }

  return {
    pending,
    busy,
    checking,
    message,
    failure,
    conflict,
    coordinatesConflict,
    lastVerified,
    verificationCount,
    blocked: computed(() => busy.value || pending.value !== null),
    photoBusy,
    photoError,
    photoNotice,
    verify,
    acknowledge,
    saveSchedule,
    saveCoordinates,
    pause: (minutes: number | null) => execute({ kind: 'pause', minutes }),
    resume: () => execute({ kind: 'resume' }),
    uploadPhoto,
    removePhoto,
  }
}
