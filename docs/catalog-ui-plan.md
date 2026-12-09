# План улучшения клиентского интерфейса

## Что показал разбор каталога

На телефоне иллюстрация стояла слева от всей карточки и отнимала ширину даже у нижнего ряда. Из-за этого цена и «Добавить» переносились при наличии свободного места под иллюстрацией. У изображения было два фона со скруглениями. В списке точек опубликованному снимку отводилось всего 56–64 px. Компоновку сверили с мобильным образцом меню и правилами для опубликованных фотографий. [Дизайн-гайдлайн, разделы 5, 6 и 9](design-guidelines.md)

## Что изменилось

| Экран | Компоновка |
| --- | --- |
| Все точки и избранное | Обложка 2∶1 занимает всю ширину карточки. Сердце находится в правом верхнем углу на собственной подложке. Название, адрес, статус и часы остаются на белом фоне под снимком. |
| Меню на телефоне | Изображение занимает квадрат 88–104 px справа от описания. В отдельном нижнем ряду слева стоит цена, справа — «Добавить». |
| Меню на широком экране | Изображение занимает верх карточки в пропорции 16∶10. На планшете блюда стоят в две колонки. На компьютере количество колонок зависит от места рядом со сводкой корзины. |
| Карточка блюда | На телефоне изображение расположено над названием. В диалоге на компьютере оно стоит рядом с названием, составом и базовой ценой. Ниже начинаются настройки блюда. |

Размер рамки задаёт экран. Опубликованное изображение заполняет её с центральным кадрированием. При пустом поле фотографии или ошибке загрузки в рамке блюда появляется существующая иллюстрация категории. Эти правила уже действуют для изображений, которые команда добавит в каталог.

## План и проверка результата

| Шаг и состояние | Решение | Как принять результат |
| --- | --- | --- |
| 1. Обложки готовы в демо. Следующий шаг — фотографии команды | В моках две разные точки, а также примеры блюд с фото и без него. Для первых опубликованных фотографий сравнить фасад в списке точек и шапке меню, а блюдо — в списке и открытой карточке. | В широкой обложке виден вход или окно выдачи. Основная часть блюда узнаваема в каждом кадре. Если важная деталь срезана, подобрать кадр для этой позиции и повторить проверку. |
| 2. Ошибка добавления — реализовано | Подтверждённый отказ появляется у кнопки выбранного блюда. Для неизвестного результата остаётся общий переход к проверке корзины. | В длинном меню вызвать отказ у последнего блюда. Причину видно на месте, фокус остаётся на кнопке. Повторное нажатие остаётся явным. |
| 3. Место получения в корзине — реализовано | Блок самовывоза с точкой и адресом открывает состав заказа. Промокод, скидка и итог собраны у оформления. | В корзине с пятью позициями место получения видно до прокрутки списка. При применении промокода сумма на кнопке совпадает с подтверждённым итогом. |
| 4. Готовый заказ — реализовано | Над номером для получения появляется «Можно забирать». Адрес расположен сразу под номером. | На ширине 360 px человек видит готовность и номер без прокрутки. Длинный номер переносится целиком, адрес остаётся рядом. |

Для приёмки пройти путь «точка → блюдо с добавкой → корзина → готовый заказ» на телефоне. Отдельно пройти его с клавиатуры и при увеличении текста до 200%. Проверить возврат к выбранной категории и доступность последнего действия над нижней панелью.

<details>
<summary>Исходные запросы ImageGen для демонстрационных снимков</summary>

Каждый запрос состоит из общего описания серии и сюжета соответствующего файла. Изображения сохранены в [public/images/demo](../public/images/demo).

**Точки**

> Photorealistic architectural street photograph, 3:2 landscape, for a fictional demo listing of a shawarma takeaway in Ufa. Centered medium-wide street view, camera at human eye level. Show the entire pickup window and front counter in the center band so a wide 2:1 crop keeps them visible. Natural textures, realistic soft shadows, clean warm inviting colors. No people, no readable lettering or branding, no graphic overlays.

- `campus.webp` — A small brick-and-mortar lunch counter on a university street. Pale warm sandstone brick facade, softly rounded wide mustard yellow retractable awning framing the window, neat brushed stainless counter, lamps inside, a thin tree branch at the far left; clear bright morning in a walkable neighborhood. Tactile architectural editorial photography.
- `park.webp` — A freestanding small forest-green timber pavilion with an open serving window, warm oak slat counter and two pendant lights, trees and paved park path at the edges on a sunny summer afternoon. The building fills most of the photograph, a slightly angled front-on view. Quiet dappled light.

**Меню**

> Photorealistic editorial food photography for the demo catalog of a modern Russian shawarma takeaway. Landscape 3:2 photograph. Warm off-white lightly textured cafe tabletop, directional soft side daylight, realistic textures, natural soft shadows, plain uncluttered background, subtle appetizing warm tones. Slightly overhead three-quarter angle. Center the food so that a square crop as well as a landscape crop makes a good thumbnail, moderate close-up, simple natural composition. No lettering, no logos, no people, no graphics.

- `classic.webp` — Two cut halves of a chicken shawarma in lightly blistered thin lavash on a piece of white deli paper, one cut face angled toward the camera, with clearly visible grilled chicken, cabbage, slivers of tomato and garlic sauce.
- `lemonade.webp` — A single short clear tumbler with pale lemonade, two thin fresh lemon slices, a few ice cubes and tiny beads of condensation. No straw and no extra drinks.

</details>
