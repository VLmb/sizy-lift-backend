# Нормативы по пауэрлифтингу

Справочник разрядных нормативов ФПР, СПР и ВРПФ для публичной страницы сайта `/standards`. Приложение
(`sizy-lift-app`) встраивает тот же файл и работает без сети; сайт читает его отсюда.

## API

`GET /api/v1/standards/powerlifting` — без входа (`permitAll`), CORS — как у остального `/api/**`.

- `200` — весь справочник, `ETag: "<version>"`, `Cache-Control: max-age=3600, public`.
- `304` — если `If-None-Match` совпадает с ETag.

## Данные

Ресурс `src/main/resources/standards/powerlifting-standards.v1.json`, в базе не хранится. При старте
`PowerliftingStandardsRepository` читает и проверяет его: федерация таблицы известна, ключ таблицы не повторяется,
у таблицы есть разряды и строки, в каждой строке столько значений, сколько разрядов. Ошибка останавливает запуск.

```json
{
  "version": "2026.12.1",
  "collectedAt": "2026-12-03",
  "federations": [
    {
      "id": "fpr",
      "shortName": "ФПР",
      "name": "Федерация пауэрлифтинга России",
      "international": "IPF",
      "edition": "ЕВСК 2026–2029",
      "document": "Приказ Минспорта России № 299 от 09.04.2026",
      "validFrom": "2026-06-09",
      "validTo": "2029-12-31",
      "sourceUrl": "https://fpr.spb.ru/ru/standards"
    }
  ],
  "tables": [
    {
      "federation": "fpr",
      "discipline": "powerlifting",
      "sex": "male",
      "equipment": "raw",
      "doping": "tested",
      "ranks": ["msmk", "ms", "kms", "1", "2", "3", "1j", "2j", "3j"],
      "rows": [{ "category": "53", "values": [null, null, 340, 300, 265, 240, 215, 200, 185] }]
    }
  ]
}
```

- Ключ таблицы — федерация × `discipline` (`powerlifting`, `squat`, `bench`, `deadlift`) × `sex` (`male`,
  `female`) × `equipment` (`raw`, `wraps` — без экипировки в коленных бинтах, `single-ply`, `multi-ply`) ×
  `doping` (`tested`, `untested`). Таблицы есть только там, где их публикует федерация: у ФПР — только троеборье
  и жим, только с допинг-контролем.
- `ranks` — от старшего: `elite`, `pro`, `msmk`, `ms`, `kms`, `1`, `2`, `3`, `1j`, `2j`, `3j`. `null` — норматива
  нет. Значения — килограммы.
- `category` — весовая категория строкой: `"67.5"`, `"120+"`.
- `validTo: null` — срок в документе не указан. Статус редакции (действует, устарела, ещё не действует) клиенты
  считают сами по сегодняшней дате.

## Обновление

Новая редакция федерации — новый файл данных с новым `version` (ETag меняется сам). Менять вместе с копией в
приложении `apps/mobile/src/data/standards/powerlifting-standards.v1.json`: файлы одинаковые. Источники и проверка
собранных данных — `sizy-lift-app/design/prototypes/standards-2026-12/README.md`.
