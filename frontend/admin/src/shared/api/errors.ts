export type ApiErrorKind =
  | 'http'
  | 'network'
  | 'timeout'
  | 'invalid-response'
  | 'cancelled'
  | 'session-changed'
  | 'access-changed'
  | 'validation'

export class ApiError extends Error {
  readonly status: number | null
  readonly code: string | null
  readonly kind: ApiErrorKind
  readonly outcomeUnknown: boolean

  constructor(
    message: string,
    options: {
      status?: number | null
      code?: string | null
      kind: ApiErrorKind
      outcomeUnknown?: boolean
      cause?: unknown
    },
  ) {
    super(message, { cause: options.cause })
    this.name = 'ApiError'
    this.status = options.status ?? null
    this.code = options.code ?? null
    this.kind = options.kind
    this.outcomeUnknown = options.outcomeUnknown ?? false
  }
}

const codeMessages: Record<string, string> = {
  VALIDATION_ERROR: 'Проверьте введённые данные и попробуйте ещё раз.',
  AUTHENTICATION_FAILED: 'Не удалось войти. Проверьте логин и пароль.',
  ACCESS_DENIED: 'У вас нет доступа к этим данным.',
  RESOURCE_NOT_FOUND: 'Не удалось найти запрошенные данные.',
  EMPLOYEE_USERNAME_ALREADY_REGISTERED: 'Этот логин уже занят. Выберите другой.',
  EMPLOYEE_SELF_LOCKOUT_NOT_ALLOWED: 'Нельзя отключить себя или понизить собственную роль.',
  ORDER_STATUS_TRANSITION_NOT_ALLOWED:
    'Заказ уже изменился. Обновим его, чтобы показать доступные действия.',
  CANCELLATION_NOT_ALLOWED:
    'Эта причина отмены сейчас недоступна. Проверьте статус заказа и время готовности.',
  PLACE_PAUSE_NOT_ALLOWED: 'Сейчас нельзя приостановить приём заказов. Обновим состояние точки.',
  PLACE_COORDINATES_CONFLICT:
    'Координаты точки уже изменились другим сотрудником. Проверьте актуальные значения.',
  PROMO_CODE_ALREADY_EXISTS: 'Такой промокод уже существует. Придумайте другой код.',
  PHOTO_TOO_LARGE:
    'Фотография слишком большая. Выберите JPEG или PNG до 8 МБ (не более 24 Мп и 12 000 px по длинной стороне).',
  PHOTO_UNSUPPORTED_FORMAT: 'Поддерживаются только изображения JPEG или PNG.',
  PHOTO_STORAGE_UNAVAILABLE: 'Хранилище фотографий временно недоступно. Попробуйте позже.',
  PHOTO_UPLOAD_EXPIRED: 'Время загрузки фотографии истекло. Попробуйте загрузить файл снова.',
  REQUEST_ERROR: 'Не удалось выполнить запрос. Обновите данные и попробуйте ещё раз.',
}

export function errorMessage(
  error: unknown,
  context?:
    | 'order'
    | 'place'
    | 'employee'
    | 'password'
    | 'login'
    | 'menu'
    | 'stop-list'
    | 'photo'
    | 'promo'
    | 'admin',
): string {
  if (!(error instanceof ApiError)) return 'Что-то пошло не так. Попробуйте обновить данные.'
  if (error.outcomeUnknown) {
    if (context === 'admin')
      return 'Не удалось подтвердить выполнение операции. Проверьте список перед повтором.'
    if (context === 'password')
      return 'Не удалось подтвердить смену пароля. Пароль мог измениться; автоматически повторять запрос нельзя.'
    if (context === 'place')
      return 'Не удалось подтвердить сохранение. Проверим актуальное состояние точки.'
    if (context === 'employee')
      return 'Не удалось подтвердить сохранение. Проверим актуальные данные сотрудника.'
    if (context === 'menu')
      return 'Не удалось подтвердить сохранение. Проверим актуальное меню точки.'
    if (context === 'stop-list')
      return 'Не удалось подтвердить изменение доступности. Проверим стоп-лист.'
    if (context === 'promo')
      return 'Не удалось подтвердить действие с промокодом. Проверим актуальный список промокодов.'
    if (context === 'photo')
      return 'Не удалось подтвердить изменение фотографии. Обновим карточку для проверки.'
    if (context === 'order')
      return 'Ответ не получен. Заказ мог измениться — проверим его состояние перед следующим действием.'
    return 'Не удалось подтвердить сохранение. Проверьте актуальные данные перед следующим действием.'
  }
  if (error.kind === 'validation') return error.message
  if (error.kind === 'invalid-response')
    return 'Сервер вернул некорректные данные. Обновите их перед продолжением.'
  if (error.kind === 'timeout') return 'Сервер не успел ответить. Попробуйте обновить данные.'
  if (error.kind === 'network') return 'Нет связи с сервером. Проверьте подключение к интернету.'
  if (error.kind === 'session-changed') return 'Сессия завершилась. Войдите снова.'
  if (error.kind === 'access-changed')
    return 'Права доступа изменились. Обновите профиль перед продолжением.'
  if (error.kind === 'cancelled') return 'Загрузка прервана.'
  if (context === 'admin') {
    if (error.status === 401 || error.code === 'AUTHENTICATION_FAILED')
      return 'Неверный пароль администратора или доступ отключён на сервере.'
    if (error.status === 403 || error.code === 'ACCESS_DENIED')
      return 'Эта операция пока не разрешена на сервере.'
  }
  if (error.status === 401 && context !== 'login') return 'Сессия завершилась. Войдите снова.'
  if (context === 'stop-list') {
    if (error.status === 403) return 'У вас нет доступа к стоп-листу этой точки.'
    if (error.status === 404) return 'Точка или позиция меню не найдена. Обновите стоп-лист.'
  }
  const knownMessage = error.code ? codeMessages[error.code] : undefined
  if (knownMessage) return knownMessage
  if (error.status === 401) return 'Сессия завершилась. Войдите снова.'
  if (error.status === 403) return 'У вас нет доступа к этим данным.'
  if (error.status === 404) return 'Не удалось найти запрошенные данные.'
  if (error.status === 409) return 'Данные изменились. Обновите их перед следующим действием.'
  if (error.status === 413)
    return 'Файл слишком большой. Выберите изображение до 8 МБ.'
  if (error.status === 415) return 'Поддерживаются только изображения JPEG или PNG.'
  return 'Сервер временно недоступен. Попробуйте обновить данные.'
}

const documentedStatuses: Record<string, readonly number[]> = {
  VALIDATION_ERROR: [400],
  AUTHENTICATION_FAILED: [401],
  ACCESS_DENIED: [403],
  RESOURCE_NOT_FOUND: [404],
  EMPLOYEE_USERNAME_ALREADY_REGISTERED: [409],
  EMPLOYEE_SELF_LOCKOUT_NOT_ALLOWED: [409],
  ORDER_STATUS_TRANSITION_NOT_ALLOWED: [409],
  CANCELLATION_NOT_ALLOWED: [409],
  PLACE_PAUSE_NOT_ALLOWED: [409],
  PLACE_COORDINATES_CONFLICT: [409],
  PROMO_CODE_ALREADY_EXISTS: [409],
  PHOTO_TOO_LARGE: [413],
  PHOTO_UNSUPPORTED_FORMAT: [415],
  PHOTO_STORAGE_UNAVAILABLE: [503],
  PHOTO_UPLOAD_EXPIRED: [409],
  REQUEST_ERROR: [400, 405, 406, 415],
}

export function isDocumentedRefusal(body: unknown, status: number): body is { code: string } {
  if (!body || typeof body !== 'object') return false
  const record = body as Record<string, unknown>
  return (
    typeof record.code === 'string' &&
    typeof record.message === 'string' &&
    record.status === status &&
    typeof record.error === 'string' &&
    typeof record.timestamp === 'string' &&
    typeof record.path === 'string' &&
    documentedStatuses[record.code]?.includes(status) === true
  )
}
