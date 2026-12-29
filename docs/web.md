# Веб-версия: чтение и вход

Контракт `/api/v2/web` — чтение данных для веб-версии (`VLmb/sizy-lift-frontend`). Пишет веб тем же
`POST /api/v2/sync/push`, что и телефон ([sync.md](sync.md)). Экраны веба —
`sizy-lift-frontend/docs/design/web-screens.md`.

Статус: реализованы чтение программ, календаря, тренировок, профиля, истории упражнений и списка подопечных; архив с восстановлением и получение публичной Google Таблицы.

Класс упражнения, %ПМ в плановом подходе, кандидаты для ПМ, история 1ПМ, «Входящие» и задачи тренера
реализованы — [coach-workspace.md](coach-workspace.md).

## Чьи данные

У каждого запроса необязательный `ownerId`:
- без него — данные вызывающего;
- с id подопечного — данные подопечного, если тренер их видит (`AccessPolicy.canRead`, [coaching.md](coaching.md)).

Без права чтения ответ `404`, как для несуществующих данных: посторонний не узнаёт, есть ли данные.

## API

Все запросы требуют токен.

### `GET /api/v2/web/catalog?ownerId=`

Ответ дополнен `exerciseUsage: [{exerciseId, date, workoutCount, workingSetCount}]` — количеством различных
завершённых тренировок с выполненным непустым подходом по упражнению и дате. Повторы упражнения,
разминка и рабочие подходы в одной тренировке дают один вклад. Плановые/незавершённые подходы
не учитываются. Непустота результата определяется по его типу, как в мобильном приложении.
`workingSetCount` — выполненные непустые подходы этого дня кроме разминочных, у упражнений на повторы
(`weight_reps`, `added_weight_reps`, `reps`) и время (`duration`); из них «Статистика» сайта считает
рабочие подходы в неделю по упражнению и объём на мышечные группы.
Статистика относится к выбранному владельцу, а не к объединению видимых упражнений вызывающего
и подопечного. Доступ проверяется существующей `AccessPolicy`; постороннему — 404.
Миграции не требуются: используются опубликованные факты `workout`, `workout_exercise`, `workout_set`.
Невыгруженная на сервер история телефона в рейтинг сайта не входит.

Клиент вычисляет `Σ workoutCount × 2^(-max(0, daysSince(date))/30)` по календарным датам.
При поиске сначала учитывается совпадение названия, затем рейтинг, последнее выполнение,
название по-русски и id. Добавление поля обратно совместимо: старые клиенты его игнорируют.

Для интеграционных тестов в среде с маленьким диском можно задать
`SIZYLIFT_TEST_POSTGRES_TMPFS=true`: используется тот же настоящий PostgreSQL 18,
только временные данные контейнера размещаются в tmpfs. По умолчанию поведение тестов
не меняется. Это не уменьшает требования отдельного теста обновления стека телеметрии
к диску под два образа Grafana; полный `./gradlew build` требует достаточного места.

Справочники и упражнения для редактора и библиотеки.

```json
{ "categories": [ { "id": "…", "code": "squat", "name": "Присед" } ],
  "equipment": [ … ], "muscles": [ … ],
  "exercises": [ { "id": "…", "ownerId": null, "name": "Присед со штангой", "shortName": "Присед",
                   "movementCategoryId": "…", "resultType": "weight_reps", "isSbd": true, "liftClass": "sbd",
                   "note": null,
                   "muscles": [ { "muscleGroupId": "…", "role": "primary" } ], "equipmentIds": [ "…" ],
                   "revision": null } ] }
```

Упражнения: системные (`ownerId: null`), свои упражнения вызывающего и, при `ownerId`, подопечного. У своих
`revision` — ревизия агрегата `exercise` для `baseRevision` при правке. `liftClass` — класс упражнения
(`sbd`, `basic`, `other`; [coach-workspace.md](coach-workspace.md), раздел 1), `isSbd` — производное
`liftClass == "sbd"`, остаётся до перехода телефона.

### `GET /api/v2/web/programs?ownerId=`

```json
{ "ownerId": "…",
  "programs": [ { "id": "…", "name": "Силовой блок", "description": "SBD, 4 недели", "startDate": "2026-10-12",
                  "endDate": "2026-10-18", "status": "active", "weeks": 1, "workouts": 1,
                  "updatedAt": "…", "revision": 1017, "authorId": null, "changedAt": "…" } ] }
```

Удалённые программы не попадают. `authorId` — тренер, если программу пишет он. `sourceProgramId` — программа
тренера, из которой сделана копия ([coach-workspace.md](coach-workspace.md), раздел 8), иначе `null`. Порядок — по `updatedAt`, новые сначала.

### `GET /api/v2/web/programs/{id}?ownerId=`

```json
{ "ownerId": "…", "id": "…", "revision": 1017, "authorId": null, "changedAt": "…", "program": { … payload program v1 … } }
```

Программа и ревизия читаются из одного снимка (`REPEATABLE READ`). Клиент правит `program` и отправляет его в
`sync/push` с `baseRevision = revision` (и `ownerId`, если пишет тренер). Плановый подход может нести
`targetPercentOneRmTenths` (% от ПМ в десятых, `1..1500`) вместе с `targetWeightGrams` или вместо него; вес по
проценту пересчитывает веб, сервер хранит оба поля как есть.

### `GET /api/v2/web/one-rep-maxes?ownerId=`

`{ "ownerId": "…", "oneRepMaxes": [ { "exerciseId": "…", "weightGrams": 160000, "achievedOn": "…", "updatedAt": "…", "revision": … } ] }`

### `GET /api/v2/web/one-rep-maxes/{exerciseId}/history?ownerId=`

История фактического 1ПМ упражнения, новые сначала:

```json
{ "entries": [ { "weightGrams": 170000, "achievedOn": "2026-10-10", "recordedAt": "2026-10-20T10:00:01Z" } ] }
```

- Точку добавляет каждая принятая запись агрегата `one_rep_max` (публикация v1 и sync v2), если значение
  (`weightGrams`, `achievedOn`) отличается от последней точки: повтор того же значения точки не даёт.
  Проигравшие и устаревшие записи (`superseded`, `stale`) истории не меняют.
- `recordedAt` — когда сервер принял значение. Значения, сохранённые до changeset `023`, перенесены одной точкой
  со временем последней записи агрегата.
- Удаление агрегата (tombstone) или аккаунта удаляет историю; новая запись после удаления начинает её заново.
- Права — как у `GET /one-rep-maxes`: без права чтения `404`; нет истории — пустой `entries`.
- Таблица `one_rep_max_history` (changeset `023`). Проверки — `OneRepMaxHistoryApiTest`.

### `GET /api/v2/web/body-weights?ownerId=`

Журнал веса тела, от ранних дней к поздним, одна запись на день:

```json
{ "ownerId": "…", "bodyWeights": [ { "id": "…", "measuredOn": "2026-12-03", "weightGrams": 82400, "note": "утром",
  "createdAt": "…", "updatedAt": "…", "revision": 12 } ] }
```

- Права: владелец и его действующий тренер, иначе `404`. Разрешение на травмы не нужно.
- Запись — агрегат `body_weight` через `POST /api/v2/sync/push`, только владелец (docs/sync.md, «Вес тела»).
- Проверки — `BodyWeightApiTest`.

### `GET /api/v2/web/exercises/{exerciseId}/history?ownerId=&limit=5&offset=0`

Последние тренировки с упражнением (новые сначала, `limit` 1–20, `offset` 0–100000) и их выполненные подходы:

```json
{ "ownerId": "…", "exerciseId": "…",
  "entries": [ { "workoutId": "…", "workoutDate": "2026-10-14", "title": "Присед и жим",
                 "sets": [ { "setType": "working", "weightGrams": 120000, "repetitions": 5, "durationMs": null,
                             "distanceM": null, "rpeTenths": 80 } ] } ] }
```

### `GET /api/v2/web/last-sets?ownerId=&before=YYYY-MM-DD&exerciseId=…&exerciseId=…`

Колонка «Прошлый раз» редактора программы (`sizy-lift-app/docs/product/coach-rework-2026-11.md`, CR-07): для
каждого упражнения — последняя завершённая тренировка владельца с ним строго раньше `before` и все подходы
упражнения в ней по порядку (блоки, упражнения, подходы), с `completionStatus`, чтобы клиент показал
«не сделан». Упражнения без такого факта в ответ не попадают.

```json
{ "ownerId": "…", "before": "2026-11-13",
  "entries": [ { "exerciseId": "…", "workoutId": "…", "workoutDate": "2026-11-06",
                 "sets": [ { "setType": "working", "completionStatus": "completed", "weightGrams": 135000,
                             "repetitions": 5, "durationMs": null, "distanceM": null, "rpeTenths": 75 } ] } ] }
```

`before` обязателен; `exerciseId` — от 1 до 50 (иначе `400`). Права — как у чтения тренировок, без права `404`.
Проверки — `LastSetsApiTest`.

### `POST /api/v2/web/programs/assign`

Копии-черновики программы нескольким подопечным одной транзакцией (CR-13,
[coach-workspace.md](coach-workspace.md), раздел 8).

### `GET /api/v2/web/program-library`, `PUT /api/v2/web/program-library`

Папки и порядок шаблонов тренера в разделе «Программы» сайта (changeset 045). Только оформление списка своих
программ: сами программы и их синхронизация не меняются. `PUT` заменяет библиотеку целиком и возвращает её.

```json
{ "folders": ["Пауэрлифтинг", "Новички"],
  "entries": [ { "programId": "…", "folder": "Новички" }, { "programId": "…", "folder": null } ] }
```

Проверка формы, иначе `400`: до 50 папок, имя от 1 до 80 символов без повторов (пробелы по краям обрезаются); до
1000 записей, программа — один раз, папка — из списка или `null`. Чьи программы, не проверяется: запись — лишь
подсказка порядка, клиент показывает только свои программы, неизвестные id пропускает. У каждого пользователя
своя библиотека; удаление аккаунта удаляет её каскадом.

### `GET /api/v2/web/max-candidates?ownerId=&from=YYYY-MM-DD`

Выполненные подходы для расчётного ПМ ([coach-workspace.md](coach-workspace.md), раздел 3): упражнения классов
`sbd`/`basic`, тренировки с `workoutDate >= from`, `weightGrams > 0`, `1 ≤ repetitions ≤ 12`, тип результата подхода
`weight_reps`. Порядок — `workoutDate` по убыванию, внутри тренировки — как в ней. `from` обязателен (иначе `400`);
права — как у чтения тренировок, без права `404`. ПМ сервер не считает и не хранит.

```json
{ "from": "2026-09-28",
  "sets": [ { "exerciseId": "…", "workoutId": "…", "workoutDate": "2026-10-20",
              "weightGrams": 140000, "repetitions": 5, "rpeTenths": 85 } ] }
```

## Вход: клиент Keycloak `sizylift-web`

| Параметр | Значение |
| --- | --- |
| Тип | public client, Authorization Code + PKCE `S256` |
| Redirect URI | `${WEB_PUBLIC_URL}/auth/callback`, `${WEB_PUBLIC_URL}/auth/silent` (тихое восстановление сессии) |
| Web origins | `${WEB_PUBLIC_URL}` |
| Audience | `sizylift-api`, как у мобильного клиента |

`WEB_PUBLIC_URL` по умолчанию `http://localhost:5173` (Vite dev server), в production — `https://<домен>`
из `deploy/compose.prod.yaml`. Refresh token веб держит только
в памяти, после перезагрузки страницы сессия восстанавливается через cookie Keycloak (`prompt=none`).
Сколько живёт эта cookie, зависит от галочки «Запомнить меня» на странице входа: с ней — до 14 дней простоя
(максимум 30), без неё — 30 минут простоя и до закрытия браузера
([authentication.md](authentication.md#запомнить-меня)).

Realm импортируется только при первом старте Keycloak: локально — `docker compose down --volumes`, в production
клиент добавляется через админку с адресом веба.

## CORS

`sizylift.web.allowed-origins` — адреса веба (Origin), с которых браузер вызывает API. В `dev` —
`http://localhost:5173`, в `application.yaml` — пусто (CORS выключен), в production — `WEB_ALLOWED_ORIGINS`
без значения по умолчанию: веб живёт на `<домен>`, API — на `api.<домен>`. Публикация веба —
[deployment.md](deployment.md).

## Проверки

`WebApiTest`: свои программы и ревизия, запись через `sync/push` с этой ревизией, удалённые программы,
каталог (системные + свои, чужие не видны), тренер читает подопечного до разрыва связи, посторонний получает
`404`, 1ПМ и история упражнения, CORS для разрешённого и чужого origin. `OneRepMaxPlanningApiTest`: класс в каталоге,
%ПМ в программе и отдельном плане, отбор, порядок и права `max-candidates`.

## Дневник и профиль

- `GET /api/v2/web/timeline?from=YYYY-MM-DD&to=YYYY-MM-DD&ownerId=` — период включительно,
  до 366 дней разницы между границами. `planned`: id тренировки, programId, title, originalDate,
  scheduledDate, rescheduledAt, workoutId и linkedWorkoutDate выполненной тренировки. Дата связанного
  факта доступна и за пределами запрошенного периода. Только активные программы;
  перенос заменяет исходную дату. `workouts`: id, workoutDate, title, startedAt, completedAt,
  quality, plannedWorkoutId, recordCount (число событий рекорда). Порядок факта — новые сначала.
- `GET /api/v2/web/workouts/{id}?ownerId=` — ownerId, id, revision, workout (полный payload v1),
  comments. Комментарий: id, revision, authorId и payload. Снимки плана не берутся из текущей программы:
  они сохранены в тренировке. Запись комментария — обычный sync/push с типом workout_comment.
  Комментарий к упражнению несёт в payload workoutExerciseId, setNumber, videoId и videoDurationMs
  ([coaching.md](coaching.md#комментарии)); ролик открывается через GET /api/v2/videos/{id}
  ([video.md](video.md)). Загрузки видео с сайта нет.
- `GET /api/v2/web/profile?ownerId=` — ownerId, profile (id, revision, authorId, payload либо null),
  healthAccess, injuries и contraindications (такие же конверты). Без разрешения на здоровье сервер
  возвращает пустые массивы, не имена и не идентификаторы. Профиль и комментарии читаются с ревизиями
  в одном снимке REPEATABLE READ. Если старые клиенты создали несколько идентификаторов синглтона,
  для редактирования возвращается наиболее поздняя ревизия.
- `GET /api/v2/web/athletes` — только активные подопечные вызывающего тренера: linkId, athleteId,
  name, workoutId, workoutDate, workoutTitle, workoutFacts и planUntil
  ([coach-workspace.md](coach-workspace.md), раздел 7), activityAt, unseen (счётчики непросмотренных событий
  «Входящих» по типам), oldestUnseenAt, openTasks, overdueTasks. Порядок: сначала подопечные
  с непросмотренными событиями по oldestUnseenAt по возрастанию, затем остальные по activityAt по убыванию.
  Прежние `hasNew` и `POST /api/v2/web/athletes/{linkId}/seen` удалены 29.10.2026 (changeset `024`): их заменили
  `unseen` и «Входящие» ([coach-workspace.md](coach-workspace.md), раздел 4).
  Локальные неотправленные программы серверу неизвестны.

Каждый запрос с ownerId проверяет AccessPolicy; после разрыва связи — 404. Профиль, упражнения,
1ПМ и тренировки подопечного тренер не записывает. Запись остаётся в sync/push с теми же проверками.

## «Входящие» и задачи тренера

Контракт — [coach-workspace.md](coach-workspace.md), разделы 4–5. «Сегодня» считается в зоне
`sizylift.coach-workspace.zone` (`application.yaml`).

- `GET /api/v2/web/inbox?athleteId=&unseenOnly=false&limit=50&before=&beforeId=` — `{unseenCount, events}`,
  новые сначала (`occurredAt`, затем `id` по убыванию). `limit` 1–200. `before` — `occurredAt` последнего
  события страницы; необязательный `beforeId` (его `id`) не теряет события с тем же временем.
  `unseenCount` учитывает `athleteId`, но не `before` и `unseenOnly`.
- `POST /api/v2/web/inbox/seen` → 204. Тело: `eventIds`, `athleteId`, `subjectId`, `all` — заданные условия
  сужают выборку вместе; без условий (`{}`, пустой `eventIds`, `all: false`, нет тела) → 400. Чужие и
  неизвестные id молча пропускаются.
- `GET /api/v2/web/tasks?athleteId=&status=open|done|all`, `POST /api/v2/web/tasks` → 201,
  `PATCH /api/v2/web/tasks/{id}` (`dueOn: null` снимает срок, `done: true` повторно время не двигает),
  `DELETE /api/v2/web/tasks/{id}` → 204. Текст обрезается по краям, 1–500 символов, иначе 400.
  Чужая задача или подопечный без активной связи → 404. CORS разрешает `PATCH`.

Проверки — `CoachInboxApiTest`, `CoachTaskApiTest`.

## Архив программ

- `GET /api/v2/web/programs/archive?ownerId=` — массив `{id, authorId, program, deletedRevision}`.
- `POST /api/v2/web/programs/{id}/archive?ownerId=`, тело `{revision}` → 204.
- `POST /api/v2/web/programs/{id}/restore?ownerId=` → 204.

Архивация требует точного совпадения прочитанной ревизии (иначе 409) и права записи (иначе 403).
В одной транзакции сохраняется снимок и записывается tombstone через sync/push. Активный план и переносы
убираются, выполненные тренировки не меняются. Восстановление использует тот же id и новую ревизию,
поэтому доходит и до телефона. После более позднего изменения/удаления старый снимок не восстанавливается
(409). Архивированная программа тренера тоже передаётся спортсмену при разрыве связи.

Архив содержит программы, архивированные этим API. Прежние удаления и tombstone с телефона без снимка
не превращаются в восстановимый архив: контракт удаления телефона не менялся.

## Источник импорта

`POST /api/v2/web/import/sheet`, тело `{url}` → `{text}` с CSV публичного листа Google Таблицы.
Поддерживается gid из ссылки, иначе первый лист. При закрытой таблице/ошибке Google — 502,
некорректной ссылке — 400. Только HTTPS docs.google.com и проверенные адреса экспорта
`doc-…-sheets.googleusercontent.com`, максимум три перенаправления, 1 МБ ответа, 15 секунд на запрос.
URL с userinfo, портом и произвольным адресом запрещены. Ссылки и содержимое не сохраняются.
Разбор, вопросы и проверка — в веб-клиенте; сохранение программы и новых упражнений — sync/push.
Это структурированный импорт, без вызова внешней языковой модели и выдуманного дневного лимита.

## Проверки новых сценариев

WebApiTest дополнительно проверяет период и переносы, неизменяемые снимки плана, комментарии,
скрытые травмы и отзыв разрешения, чужие данные, права архива и восстановления, передачу архивов при
разрыве, более позднее удаление, отзыв приглашения, атомарную смену тренера, список подопечных,
SSRF-ограничения и удаление аккаунта. Все интеграционные тесты используют PostgreSQL.

Календарь веба создаёт и правит план через обычный `sync/push` программы, со всеми подходами и её
серверными проверками авторства. Перед явной записью форма сверяет прочитанную ревизию.
Перенос спортсмена — `workout_reschedule` (id плановой тренировки, programId, scheduledDate, updatedAt).
Перенос на исходную дату программы сервер сохраняет как снятие переноса (tombstone, `delete` в ленты,
`payloadRewritten: true`; [coaching.md](coaching.md#переносы-тренировок)).
Тренеру этот тип недоступен для записи; он может изменить дату в созданной им программе.
Завершённый факт и его снимки плана от этих действий не меняются.


## Отдельные планы тренировок без программы

Ответ GET/PUT дополнительно содержит `authorId`: id тренера-автора или `null`, если пишет владелец.
В `timeline.planned` у разовых (`programId: null`) возвращается тот же `authorId`; у тренировок программы
поле `null` (автора программы клиент читает в программе). Тренер показывает правку, перенос и удаление
разовой только при `authorId`, равном id его аккаунта; сервер по-прежнему проверяет права каждой записи.

Разовая тренировка — агрегат sync v2 `standalone_workout` (ADR-0011, [sync.md](sync.md)). Этот ресурс — веб-обёртка
над той же записью: те же права, ревизии, ленты и уведомления, что у телефона. Веб может писать и сразу через
`POST /api/v2/sync/push`.

`GET /api/v2/web/standalone-workouts/{id}?ownerId=…` возвращает `{ownerId, id, revision, authorId, workout}`; `revision` —
серверная ревизия агрегата. `workout` — `ProgramPayloadV1.PlannedWorkout` со всеми блоками, упражнениями и
подходами (включая `targetPercentOneRmTenths` и `targetRpeAuto`). В `timeline.planned` у такого плана
`programId: null`, дата — с учётом переноса подопечного, `rescheduledAt` — у переноса подопечного или когда
владелец сдвинул дату. Связанный факт определяется по `workout.plannedWorkoutId` у того же владельца.

`PUT` того же ресурса принимает `{revision, workout}`. При создании `revision: 0`, далее — текущая ревизия из GET.
ID в URL и payload должны совпадать. Запись не от текущей ревизии — 409; точный повтор уже сохранённого
возвращает сохранённое. Удалённый план нельзя воскресить старой записью.

`DELETE /api/v2/web/standalone-workouts/{id}?revision=N` удаляет план с текущей ревизией, ответ 204;
при конфликте 409, при отсутствии 404.

Права — как у программы: владелец пишет свои; активный тренер создаёт разовые подопечному (`ownerId`) и правит
или удаляет только свои, чужие читает. Чужим и бывшему тренеру чтение — 404; запрещённая запись — 403.
