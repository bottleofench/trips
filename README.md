# Т-Путешествия: составное бронирование

> Бэкенд-сервис на **Spring Boot** для оркестрации составного бронирования поездки по паттерну **Saga (orchestration)** поверх **Apache Kafka**.

Оркестратор общается с провайдерами командами и ответами через Kafka, а состояние заказов хранит в PostgreSQL. Сервис поддерживает идемпотентность запросов через `Idempotency-Key`, таймауты шагов, компенсирующие действия, отмену подтверждённых заказов, автоматические повторы неудачных компенсаций, надёжную доставку сообщений (transactional outbox) и интерактивную документацию API (Swagger UI).

---

## Содержание

- [Быстрый старт](#быстрый-старт)
- [Архитектура](#архитектура)
- [Как работает сага](#как-работает-сага)
- [Статусы](#статусы)
- [Надёжность и конкурентность](#надёжность-и-конкурентность)
- [Kafka: топики и сообщения](#kafka-топики-и-сообщения)
- [Конфигурация](#конфигурация)
- [API](#api)
  - [Swagger UI и OpenAPI](#swagger-ui-и-openapi)
  - [Заказы поездки](#заказы-поездки-apitrips)
  - [Отмена заказа](#отмена-заказа)
  - [Формат ошибок](#формат-ошибок)
  - [Имитация сбоев провайдеров](#имитация-сбоев-провайдеров-apiadminsimulate-fail)
- [Сценарии проверки](#сценарии-проверки)
- [Тесты](#тесты)
- [Структура проекта](#структура-проекта)

---

## Быстрый старт

Требуются Docker и Docker Compose.

```bash
docker compose up -d --build --wait
```

Compose ждёт, пока оркестратор и провайдеры получат свои разделы Kafka.

| Контейнер   | Назначение                                                   | Адрес                   |
| ----------- | ------------------------------------------------------------ | ----------------------- |
| `trips`     | Оркестратор саги и REST API                                  | `http://localhost:8080` |
| `providers` | Мок-провайдеры (Kafka-воркер) и ручки имитации сбоев         | `http://localhost:8081` |
| `kafka`     | Брокер (KRaft, один узел)                                    | `localhost:29092`       |
| `postgres`  | База заказов и outbox                                        | внутри сети compose     |
| `kafka-ui`  | Просмотр топиков и сообщений (необязательно)                 | `http://localhost:8090` |

Оба прикладных контейнера собираются из одного образа. Роль выбирается профилем Spring: по умолчанию запускается оркестратор, при `SPRING_PROFILES_ACTIVE=providers` только провайдеры.

Проверить, что всё работает:

```bash
curl -s -X POST http://localhost:8080/api/trips \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: quickstart-1" \
  -d '{"origin":"MOW","destination":"LED","departureDate":"2026-06-10","returnDate":"2026-06-15","guests":2,"withInsurance":true,"withTransfer":true}'

sleep 3
curl -s http://localhost:8080/api/trips/by-key/quickstart-1
```

Первый ответ приходит сразу со статусом `IN_PROGRESS`, второй (через пару секунд) уже `COMPLETED`.

### Фронтенд и API v2

Фронтенд находится в соседней папке `trips-frontend`. Из каталога бэкенда запустите Compose.

```sh
docker compose up -d --build --wait trips providers
```

В папке фронтенда запустите `npm ci` и `npm run dev`. Vite проксирует `/api` на `http://127.0.0.1:8080`. API описан в [Swagger UI](http://127.0.0.1:8080/swagger-ui.html). Данные заказов и Kafka хранятся в именованных томах Compose.

| Метод и путь | Назначение |
| --- | --- |
| `GET /api/v2/catalog/flights`, `GET /api/v2/catalog/hotels`, `GET /api/v2/catalog/extras` | Получить тестовый каталог и цены |
| `POST /api/v2/trips` | Создать заказ на один рейс или перелёт туда и обратно |
| `GET /api/v2/trips/{id}`, `GET /api/v2/trips/by-key/{key}` | Получить состояние заказа |
| `PUT /api/v2/trips/{id}/flights/{direction}` | Выбрать другой рейс в направлении, где произошёл отказ |
| `PUT /api/v2/trips/{id}/hotel` | Выбрать другой отель по `hotelId` или отказаться от проживания, передав `null` |
| `POST /api/v2/trips/{id}/cancel` | Отменить поездку целиком |

Все изменения v2 принимают заголовок `Idempotency-Key`. Состояние заказа обновляется через GET. При отказе рейса или отеля API возвращает `WAITING_FOR_FLIGHT` или `WAITING_FOR_HOTEL`. Смена подтверждённого отеля обновляет поле `hotelChange`. Сервис бронирует новый отель и перебронирует ранее подтверждённый трансфер. После подтверждения новых броней сервис отменяет старые. Сценарий без отеля возможен на этапе оформления и после бронирования.

Проверить v2 можно командой `node scripts/smoke-v2.mjs`. Она создаёт тестовые заказы и использует имитацию отказов в мок-провайдерах. Для запуска на отдельном стеке передайте `TRIPS_API_TARGET` и `TRIPS_PROVIDER_TARGET`. Опциональная Kafka UI запускается командой `docker compose --profile tools up -d kafka-ui`.

---

## Архитектура

```
                     ┌──────────────────────── trips (оркестратор) ────────────────────────┐
 POST /api/trips ──► │ TripService ─► SagaService ─► [tx: заказ + outbox] ─► OutboxRelay   │
                     │                     ▲                                    │          │
                     │              ReplyListener                               ▼          │
                     │                     ▲                       trip.cmd.<шаг> (Kafka)   │
                     │              SagaScheduler (таймауты, ретраи компенсаций)           │
                     └─────────────────────┼───────────────────────────────────┼───────────┘
                                           │                                   │
                                  trip.replies (Kafka)                         ▼
                                           ▲                       ┌── providers ──────────┐
                                           └───────────────────────│ ProviderWorker        │
                                                                   │  ├ MockFlightProvider │
                                                                   │  ├ MockHotelProvider  │
                                                                   │  ├ MockInsurance...   │
                                                                   │  └ MockTransfer...    │
                                                                   └───────────────────────┘
```

Ключевые решения:

- **Сага событийная.** Оркестратор не блокируется на вызовах провайдеров: он отправляет команду и обрабатывает ответ, когда тот придёт.
- **Transactional outbox.** Команда пишется в таблицу `outbox` в той же транзакции, что и изменение заказа. `OutboxRelay` затем отправляет её в Kafka. Так заказ и сообщение не могут разойтись при сбое между БД и брокером.
- **Порядок.** Ключ всех сообщений равен `orderId`, поэтому команды и ответы одного заказа идут в одной партиции в порядке отправки.
- **Идемпотентные получатели.** Доставка at-least-once, поэтому дубликаты безопасны: провайдер идемпотентен по ключу брони, оркестратор игнорирует ответы, которые не соответствуют текущему состоянию шага.

---

## Как работает сага

Составная поездка бронируется последовательно:

```
Авиабилет (FLIGHT)
    ↓
Гостиница (HOTEL)
    ↓
Страховка (INSURANCE, опционально)
    ↓
Трансфер (TRANSFER, опционально)
```

### Логика выполнения

1. `POST /api/trips` в одной транзакции сохраняет заказ и первую команду (`BOOK` для авиабилета) в `outbox`, после чего сразу возвращает `202 Accepted` со статусом `IN_PROGRESS`. Результат нужно получать через `GET /api/trips/{id}` или `GET /api/trips/by-key/{key}`. Шаги, которые не были запрошены (`withInsurance` / `withTransfer` равны `false`), изначально получают статус `CANCELLED`.

2. `OutboxRelay` отправляет команду в топик шага. `ProviderWorker` обрабатывает её и присылает ответ в `trip.replies`. По ответу `ReplyListener` вызывает `SagaService`, который переводит шаг в `SUCCESS` и отправляет команду на следующий шаг.

3. Если не удалось забронировать **авиабилет**, заказ сразу переходит в `FAILED`: компенсировать пока нечего.

4. Если первая попытка бронирования **гостиницы** завершилась ошибкой или таймаутом, оркестратор пробует альтернативный вариант (ключ брони `:hotel-alt`).

5. Если альтернативная гостиница тоже недоступна, запускается компенсация ранее подтверждённых шагов в обратном порядке:

   ```
   transfer → insurance → hotel → flight
   ```

   Откаты идут **последовательно**: оркестратор отправляет `CANCEL` для последнего подтверждённого шага, дожидается ответа и только потом переходит к предыдущему.

6. Если сбой происходит на этапе **страховки** или **трансфера**, ранее выполненные бронирования отменяются так же, в обратном порядке.

7. Заказ переходит в `FAILED` только после успешной отмены **всех** подтверждённых шагов.

8. Если отмена какого-то шага не удалась, заказ остаётся в `COMPENSATING`, а неотменённые шаги сохраняют статус `SUCCESS` и `bookingId`. Повторы выполняет фоновый планировщик. После исчерпания лимита попыток заказ переходит в `COMPENSATION_FAILED` и требует ручного разбора.

9. Если провайдер не отвечает дольше `saga.step-timeout`, планировщик считает шаг упавшим и действует так же, как при ошибке (для гостиницы сначала пробуется замена).

10. Подтверждённый заказ (`COMPLETED`) можно отменить вручную: `POST /api/trips/{id}/cancel`. Выполняется та же обратная компенсация.

11. Отдельного восстановления при старте нет. Ответы провайдеров хранятся в Kafka и обрабатываются после перезапуска, а неотправленные команды лежат в `outbox`. Зависшие заказы подбирает `SagaScheduler`.

---

## Статусы

### Статус заказа (`TripStatus`)

| Статус                | Значение                                                                         |
| --------------------- | -------------------------------------------------------------------------------- |
| `IN_PROGRESS`         | Сага выполняется                                                                 |
| `COMPLETED`           | Все шаги подтверждены                                                            |
| `COMPENSATING`        | Что-то упало (или заказ отменяют), откатываются ранее выполненные шаги           |
| `FAILED`              | Заказ не оформлен или отменён, все компенсации выполнены                         |
| `COMPENSATION_FAILED` | Автоматические попытки откатить шаги исчерпаны, **нужно вмешательство человека** |

### Статус шага (`StepStatus`)

| Статус      | Значение                                                          |
| ----------- | ----------------------------------------------------------------- |
| `PENDING`   | Шаг ещё не выполнялся или ждёт ответа провайдера                  |
| `SUCCESS`   | Бронирование подтверждено                                         |
| `FAILED`    | Провайдер вернул ошибку или не ответил за `saga.step-timeout`     |
| `CANCELLED` | Бронирование отменено (компенсация) либо шаг не запрашивался      |

### Переходы статуса заказа

```
IN_PROGRESS ──► COMPLETED ──(cancel)──► COMPENSATING ──► FAILED
     │                                       ▲   │
     ├──(сбой на 1-м шаге)──────────────► FAILED │ (повторы, до N попыток)
     │                                       │   ▼
     └──(сбой на 2–4 шаге)───────────────────┘  COMPENSATION_FAILED
```

---

## Надёжность и конкурентность

| Механизм                                                                                                    | Что защищает                                                                                              |
| ----------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------- |
| Уникальный констрейнт на `idempotency_key`                                                                  | Два одновременных `POST` с одним ключом создают один заказ; проигравший запрос получает заказ-победитель  |
| Transactional outbox                                                                                        | Изменение заказа и отправка команды не расходятся при падении между БД и Kafka                            |
| Детерминированные ключи брони (`{orderId}:flight`, `:hotel`, `:hotel-alt`, `:insurance`, `:transfer`)       | Повторная команда `BOOK` после сбоя или дубликата сообщения не создаёт вторую бронь                       |
| Проверка ключа и статуса в ответе                                                                           | Дубликаты и запоздавшие ответы (например, от основного отеля после перехода на `:hotel-alt`) игнорируются |
| «Надгробие» ключа брони                                                                                     | При любой неудаче шага уходит `CANCEL` по его ключу: если провайдер забронирует с опозданием, он сразу отменит бронь и не создаст дубль |
| Ключ сообщения = `orderId`                                                                                  | Команды и ответы одного заказа обрабатываются в порядке отправки                                          |
| Оптимистичная блокировка (`@Version` в `TripOrder`)                                                         | Ответ провайдера, таймаут и ретрай компенсации не затрут изменения друг друга                             |
| Атомарный переход статуса (`UPDATE ... WHERE status = :from`)                                               | При двух одновременных `cancel` компенсацию запускает только один запрос                                  |
| Таймаут шага (`saga.step-timeout`)                                                                          | Молчащий провайдер не оставляет заказ в `IN_PROGRESS` навсегда                                            |
| Dead letter topic `trip.dlt`                                                                                | Сообщение, которое не удалось обработать после повторов, не блокирует партицию                            |
| Хранение `requestJson`                                                                                      | Каждая команда формируется из исходных параметров заказа, в том числе после рестарта                      |

### Повтор неудачных компенсаций

- Планировщик запускается каждые `saga.scan-ms` (по умолчанию 5 секунд) и берёт заказы в статусе `COMPENSATING`, которые не обновлялись дольше `saga.compensation-retry-after` (30 секунд). Так он не пересекается с компенсацией, идущей прямо сейчас.
- Повторно отправляется `CANCEL` только для последнего шага в `SUCCESS`; остальные откатываются по цепочке после его подтверждения.
- Каждая такая итерация увеличивает счётчик `compensationAttempts`.
- После `saga.max-compensation-attempts` (по умолчанию **5**) заказ получает статус `COMPENSATION_FAILED`, а в лог пишется сообщение `MANUAL REVIEW REQUIRED: order <id>` (на него стоит повесить алерт).

---

## Kafka: топики и сообщения

| Топик                  | Партиции | Назначение                                          |
| ---------------------- | -------- | --------------------------------------------------- |
| `trip.cmd.flight`      | 3        | Команды провайдеру авиабилетов                      |
| `trip.cmd.hotel`       | 3        | Команды провайдеру гостиниц                         |
| `trip.cmd.insurance`   | 3        | Команды страховому провайдеру                       |
| `trip.cmd.transfer`    | 3        | Команды провайдеру трансферов                       |
| `trip.replies`         | 3        | Ответы всех провайдеров оркестратору                |
| `trip.dlt`             | 1        | Сообщения, которые не удалось обработать            |

Топики создаются автоматически при старте приложения.

**Команда** (`StepCommand`):

```json
{
  "orderId": "b6c7a8d0-1234-4567-89ab-cdef01234567",
  "step": "HOTEL",
  "action": "BOOK",
  "bookingKey": "b6c7a8d0-...:hotel",
  "bookingId": null,
  "trip": { "origin": "MOW", "destination": "LED", "...": "..." }
}
```

- `action`: `BOOK` или `CANCEL`.
- `bookingId` заполнен только у `CANCEL` подтверждённого шага (компенсация). У «надгробия» он пуст.

**Ответ** (`StepReply`):

```json
{
  "orderId": "b6c7a8d0-...",
  "step": "HOTEL",
  "action": "BOOK",
  "bookingKey": "b6c7a8d0-...:hotel",
  "success": true,
  "bookingId": "HO-...",
  "error": null
}
```

---

## Конфигурация

| Свойство                         | По умолчанию | Описание                                                        |
| -------------------------------- | ------------ | --------------------------------------------------------------- |
| `saga.step-timeout`              | `10s`        | Сколько ждать ответ провайдера, прежде чем считать шаг упавшим  |
| `saga.compensation-retry-after`  | `30s`        | Через сколько повторять незавершённую компенсацию               |
| `saga.max-compensation-attempts` | `5`          | Лимит попыток компенсации до `COMPENSATION_FAILED`              |
| `saga.scan-ms`                   | `5000`       | Период работы `SagaScheduler`, мс                               |
| `saga.outbox-poll-ms`            | `300`        | Период опроса outbox, мс                                        |
| `spring.kafka.bootstrap-servers` | `localhost:29092` | Адрес брокера (в compose: `kafka:9092`)                    |
| `spring.datasource.url`          | H2 in-memory | В compose переопределяется на PostgreSQL                        |

Профили Spring:

| Профиль     | Что запускает                                                                     |
| ----------- | --------------------------------------------------------------------------------- |
| (по умолчанию) | Оркестратор: REST API, сага, outbox, планировщик                               |
| `providers` | Только мок-провайдеры и ручки имитации сбоев                                      |
| `embedded`  | Оркестратор **и** провайдеры в одном процессе (используется в тестах)             |

---

## API

Базовый адрес:

```
http://localhost:8080
```

### Swagger UI и OpenAPI

Документация API генерируется автоматически (`springdoc-openapi`):

| Ресурс         | Адрес                                   |
| -------------- | --------------------------------------- |
| Swagger UI     | `http://localhost:8080/swagger-ui.html` |
| OpenAPI (JSON) | `http://localhost:8080/v3/api-docs`     |

В Swagger UI можно выполнять запросы прямо из браузера, включая заголовок `Idempotency-Key`. Эндпоинты разделены на группы **Trips** и **Simulation**.

### Заказы поездки (`/api/trips`)

| Метод  | Путь                      | Заголовки и параметры                                                   | Назначение                                                                                |
| ------ | ------------------------- | ----------------------------------------------------------------------- | ----------------------------------------------------------------------------------------- |
| `POST` | `/api/trips`              | Заголовок `Idempotency-Key` (обязателен); JSON-тело `CreateTripRequest` | Создать составной заказ или вернуть существующий при повторном ключе (`202 Accepted`)     |
| `POST` | `/api/trips/{id}/cancel`  | `id` — UUID заказа                                                      | Отменить подтверждённый заказ (`202 Accepted`, `404 Not Found`, `409 Conflict`)           |
| `GET`  | `/api/trips/{id}`         | `id` — UUID заказа                                                      | Получить заказ по внутреннему ID (`200 OK` или `404 Not Found`)                           |
| `GET`  | `/api/trips/by-key/{key}` | `key` — значение `Idempotency-Key`                                      | Найти заказ по ключу идемпотентности (`200 OK` или `404 Not Found`)                       |
| `GET`  | `/api/trips`              | —                                                                       | Получить список всех заказов                                                              |

> Сага выполняется асинхронно. Ответ на `POST` содержит заказ в момент создания (`IN_PROGRESS`); итоговый статус нужно запрашивать через `GET`.

#### Создание заказа

`POST /api/trips`

**Пример тела запроса:**

```json
{
  "origin": "MOW",
  "destination": "LED",
  "departureDate": "2026-06-10",
  "returnDate": "2026-06-15",
  "guests": 2,
  "withInsurance": true,
  "withTransfer": true
}
```

**Параметры запроса:**

| Поле            | Описание                                                                 |
| --------------- | ------------------------------------------------------------------------ |
| `origin`        | Непустая строка — пункт отправления (например, код города или аэропорта) |
| `destination`   | Непустая строка — пункт назначения                                       |
| `departureDate` | Дата отправления в формате `YYYY-MM-DD`                                  |
| `returnDate`    | Дата возвращения в формате `YYYY-MM-DD`; не раньше `departureDate`       |
| `guests`        | Целое число больше `0`                                                   |
| `withInsurance` | Подключить страховку (`true` / `false`)                                  |
| `withTransfer`  | Подключить трансфер (`true` / `false`)                                   |

**Пример ответа `202 Accepted` (сразу после создания):**

```json
{
  "id": "b6c7a8d0-1234-4567-89ab-cdef01234567",
  "idempotencyKey": "demo-1",
  "status": "IN_PROGRESS",
  "flightBookingId": null,
  "flightStatus": "PENDING",
  "hotelBookingId": null,
  "hotelStatus": "PENDING",
  "insuranceBookingId": null,
  "insuranceStatus": "PENDING",
  "transferBookingId": null,
  "transferStatus": "PENDING",
  "failureReason": null,
  "createdAt": "2026-06-01T10:00:00Z",
  "updatedAt": "2026-06-01T10:00:00Z"
}
```

**Тот же заказ через `GET` после завершения саги:**

```json
{
  "id": "b6c7a8d0-1234-4567-89ab-cdef01234567",
  "idempotencyKey": "demo-1",
  "status": "COMPLETED",
  "flightBookingId": "FL-...",
  "flightStatus": "SUCCESS",
  "hotelBookingId": "HO-...",
  "hotelStatus": "SUCCESS",
  "insuranceBookingId": "IN-...",
  "insuranceStatus": "SUCCESS",
  "transferBookingId": "TR-...",
  "transferStatus": "SUCCESS",
  "failureReason": null,
  "createdAt": "2026-06-01T10:00:00Z",
  "updatedAt": "2026-06-01T10:00:01Z"
}
```

При ошибках валидации или отсутствии обязательного заголовка `Idempotency-Key` возвращается `400 Bad Request` в формате `ProblemDetail`.

### Отмена заказа

`POST /api/trips/{id}/cancel`

Запускает компенсацию подтверждённого заказа в обратном порядке (`transfer → insurance → hotel → flight`). Операция **идемпотентна**: повторный вызов для заказа, который уже отменяется или отменён, возвращает его текущее состояние. При двух одновременных запросах компенсацию запустит только один.

| Статус заказа            | Результат                                                                               |
| ------------------------ | --------------------------------------------------------------------------------------- |
| `COMPLETED`              | Запускается компенсация, ответ `202 Accepted` со статусом `COMPENSATING`                |
| `COMPENSATING`, `FAILED` | Ответ с текущим состоянием заказа                                                       |
| `IN_PROGRESS`            | `409 Conflict`: сага ещё выполняется                                                    |
| `COMPENSATION_FAILED`    | `409 Conflict`                                                                          |
| заказ не найден          | `404 Not Found`                                                                         |

Компенсация выполняется асинхронно. Итог (`FAILED`, все шаги `CANCELLED`) нужно запрашивать через `GET`. Если часть отмен не удалась, заказ остаётся в `COMPENSATING`, а остаток довыполнит планировщик.

### Формат ошибок

Ошибки возвращаются в формате `ProblemDetail` (RFC 7807):

| Код               | Когда                                                                              |
| ----------------- | ---------------------------------------------------------------------------------- |
| `400 Bad Request` | Не прошла валидация тела запроса, отсутствует или пуст заголовок `Idempotency-Key` |
| `404 Not Found`   | Заказ для отмены не найден                                                         |
| `409 Conflict`    | Заказ нельзя отменить из текущего статуса                                          |

**Пример:**

```json
{
  "type": "about:blank",
  "title": "Conflict",
  "status": 409,
  "detail": "Order b6c7a8d0-... cannot be cancelled in status IN_PROGRESS",
  "instance": "/api/trips/b6c7a8d0-.../cancel"
}
```

### Имитация сбоев провайдеров (`/api/admin/simulate-fail`)

Эндпоинты предназначены для ручного тестирования отказов и доступны в контейнере **`providers`** на порту **8081**.

| Метод  | Путь                                              | Поведение                                                                               |
| ------ | ------------------------------------------------- | --------------------------------------------------------------------------------------- |
| `POST` | `/api/admin/simulate-fail/flight`                 | Следующее бронирование авиабилета завершится ошибкой                                    |
| `POST` | `/api/admin/simulate-fail/hotel`                  | Следующее бронирование гостиницы завершится ошибкой                                     |
| `POST` | `/api/admin/simulate-fail/insurance`              | Следующее оформление страховки завершится ошибкой                                       |
| `POST` | `/api/admin/simulate-fail/transfer`               | Следующее бронирование трансфера завершится ошибкой                                     |
| `POST` | `/api/admin/simulate-fail/{step}/cancel?count=N`  | Следующие `N` отмен (компенсаций) шага завершатся ошибкой (`step`: `flight`, `hotel`, `insurance`, `transfer`) |
| `POST` | `/api/admin/simulate-fail/{step}/hang?count=N`    | Следующие `N` бронирований шага «зависнут»: ответа не будет, сработает таймаут          |

> Эти эндпоинты нужны только для разработки и тестирования; в production их не следует включать (профиль `providers` в production не используется).

---

## Сценарии проверки

Заказы создаются в оркестраторе (`:8080`), сбои имитируются в провайдерах (`:8081`). Сага асинхронна, поэтому после каждого `POST /api/trips` нужно подождать и запросить заказ:

```bash
curl -s http://localhost:8080/api/trips/by-key/<KEY>
```

Во всех примерах ниже используется тело запроса:

```bash
BODY='{"origin":"MOW","destination":"LED","departureDate":"2026-06-10","returnDate":"2026-06-15","guests":2,"withInsurance":true,"withTransfer":true}'
```

### 1. Успешное составное бронирование

```bash
curl -i -X POST http://localhost:8080/api/trips \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: trip-success-1" \
  -d "$BODY"

sleep 3
curl -s http://localhost:8080/api/trips/by-key/trip-success-1
```

**Ожидаемый результат:** сразу `202` и `status: "IN_PROGRESS"`, через пару секунд `status: "COMPLETED"`, все включённые шаги имеют статус `SUCCESS`.

### 2. Проверка идемпотентности

Повторите тот же запрос с тем же заголовком `Idempotency-Key: trip-success-1`:

```bash
curl -s -X POST http://localhost:8080/api/trips \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: trip-success-1" \
  -d "$BODY"
```

**Ожидаемый результат:** возвращается тот же заказ с тем же `id`; новый заказ не создаётся и новых команд в Kafka нет.

### 3. Отказ гостиницы, подбор замены и компенсация билета

**Вариант A: альтернативная гостиница доступна.**

```bash
curl -X POST http://localhost:8081/api/admin/simulate-fail/hotel

curl -s -X POST http://localhost:8080/api/trips \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: trip-hotel-alt-1" \
  -d "$BODY"

sleep 3
curl -s http://localhost:8080/api/trips/by-key/trip-hotel-alt-1
```

**Ожидаемый результат:** основное бронирование отеля упало, замена (`:hotel-alt`) подтверждена, `status: "COMPLETED"`.

**Вариант B: обе гостиницы недоступны.**

```bash
curl -X POST http://localhost:8081/api/admin/simulate-fail/hotel
curl -X POST http://localhost:8081/api/admin/simulate-fail/hotel

curl -s -X POST http://localhost:8080/api/trips \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: trip-hotel-fail-1" \
  -d "$BODY"

sleep 3
curl -s http://localhost:8080/api/trips/by-key/trip-hotel-fail-1
```

**Ожидаемый результат:**

- `status: "FAILED"`
- `flightStatus: "CANCELLED"`
- `hotelStatus: "FAILED"`

### 4. Зависший провайдер (таймаут шага)

```bash
curl -X POST http://localhost:8081/api/admin/simulate-fail/hotel/hang

curl -s -X POST http://localhost:8080/api/trips \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: trip-hang-1" \
  -d "$BODY"

sleep 20
curl -s http://localhost:8080/api/trips/by-key/trip-hang-1
```

**Ожидаемый результат:** провайдер гостиниц не ответил за `saga.step-timeout` (10 с), оркестратор перешёл на `:hotel-alt`, заказ в итоге `COMPLETED`. Если «подвесить» две попытки (`?count=2`), заказ закончится `FAILED` с отменённым билетом и причиной `HOTEL provider timed out`.

### 5. Отмена подтверждённого заказа

Создайте заказ (сценарий 1) и возьмите его `id`, затем отмените:

```bash
curl -s -X POST http://localhost:8080/api/trips/<ORDER_ID>/cancel
sleep 3
curl -s http://localhost:8080/api/trips/<ORDER_ID>
```

**Ожидаемый результат:** сразу `202` и `status: "COMPENSATING"`, через пару секунд `status: "FAILED"`, у всех шагов статус `CANCELLED`.

**Повторная отмена (идемпотентность):**

```bash
curl -s -X POST http://localhost:8080/api/trips/<ORDER_ID>/cancel
```

**Ожидаемый результат:** текущее состояние заказа, повторных вызовов провайдеров нет.

**Отмена несуществующего заказа:**

```bash
curl -i -X POST http://localhost:8080/api/trips/no-such-id/cancel
```

**Ожидаемый результат:** `404 Not Found` в формате `ProblemDetail`.

### 6. Упавшая компенсация и повторы

```bash
# первые две отмены страховки завершатся ошибкой
curl -X POST 'http://localhost:8081/api/admin/simulate-fail/insurance/cancel?count=2'

curl -s -X POST http://localhost:8080/api/trips/<ORDER_ID>/cancel
curl -s http://localhost:8080/api/trips/<ORDER_ID>      # COMPENSATING

sleep 75
curl -s http://localhost:8080/api/trips/<ORDER_ID>      # FAILED, все шаги CANCELLED
```

**Ожидаемый результат:** сначала отменяется трансфер, затем отмена страховки падает и заказ остаётся в `COMPENSATING` (страховка, отель и билет всё ещё `SUCCESS`). Планировщик повторяет отмену каждые ~30 секунд, и после успешной попытки заказ становится `FAILED`.

**Исчерпание попыток:** с `count=6` вместо `2` примерно через 2,5 минуты заказ перейдёт в `COMPENSATION_FAILED`, а в логе оркестратора появится `MANUAL REVIEW REQUIRED`.

### 7. Ошибка валидации

```bash
curl -i -X POST http://localhost:8080/api/trips \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: trip-invalid-1" \
  -d '{
    "origin": "MOW",
    "destination": "LED",
    "departureDate": "2026-06-10",
    "returnDate": "2026-06-05",
    "guests": 0,
    "withInsurance": false,
    "withTransfer": false
  }'
```

**Ожидаемый результат:** `400 Bad Request` в формате `ProblemDetail`, заказ не создаётся.

### 8. Просмотр заказов

**Получить все заказы:**

```bash
curl -s http://localhost:8080/api/trips
```

**Найти заказ по ключу идемпотентности:**

```bash
curl -s http://localhost:8080/api/trips/by-key/trip-success-1
```

**Получить заказ по ID:**

```bash
curl -s http://localhost:8080/api/trips/<ORDER_ID>
```

### 9. Устойчивость к рестарту

Запустите сценарий 4 (зависший провайдер) и во время ожидания перезапустите оркестратор:

```bash
docker compose restart trips
```

**Ожидаемый результат:** заказ не теряется (он в PostgreSQL), после старта планировщик доводит его до `COMPLETED`.

### 10. Просмотр сообщений в Kafka

Откройте `http://localhost:8090` (Kafka UI), топики `trip.cmd.*` и `trip.replies`. Там видны команды и ответы по каждому заказу, ключ сообщения равен `orderId`.

### 11. Swagger UI

Откройте `http://localhost:8080/swagger-ui.html` и выполните любой из сценариев выше через интерфейс: нажмите **Try it out**, заполните `Idempotency-Key` и тело запроса.

---

## Тесты

```bash
./gradlew test
```

`TripOrchestrationTest` — интеграционный тест всей саги. Он использует встроенный Kafka (`@EmbeddedKafka`, Docker не нужен) и профиль `embedded`, в котором оркестратор и провайдеры работают в одном контексте. Таймауты в тесте сжаты (`saga.step-timeout=4s`, `saga.compensation-retry-after=2s`), поэтому сценарии с таймаутами и ретраями выполняются за секунды.

Покрытие:

- успешное бронирование и пропуск необязательных шагов;
- сбой на каждом из четырёх шагов и обратная компенсация;
- подбор альтернативной гостиницы (ошибка и таймаут);
- идемпотентность по `Idempotency-Key`;
- зависшие заказы: `IN_PROGRESS` без ответа и `COMPENSATING` без прогресса подбираются планировщиком;
- ручная отмена: успех, повтор, `404`, `409`;
- повтор упавшей компенсации и переход в `COMPENSATION_FAILED`.

---

## Структура проекта

```
src/main/java/com/tbank/trips
├── api            REST: TripController, SimulationController, GlobalExceptionHandler
├── service        TripService: валидация, идемпотентность, отмена
├── saga           SagaService (состояния и переходы), SagaScheduler, ReplyListener, SagaProperties
├── outbox         Outbox, OutboxRelay, OutboxMessage: надёжная отправка команд
├── messaging      Topics, StepCommand, StepReply, CommandAction
├── domain         TripOrder, TripStatus, StepStatus, StepType
├── repository     TripOrderRepository, OutboxRepository
├── provider       Интерфейсы провайдеров (Flight/Hotel/Insurance/Transfer)
│   ├── mock       Мок-реализации с имитацией сбоев
│   └── kafka      ProviderWorker: Kafka-адаптер поверх провайдеров
├── config         KafkaConfig: топики, обработка ошибок и dead letter
├── dto            CreateTripRequest, BookingResult, TripOrderResponse
└── exception      OrderNotFoundException, InvalidOrderStateException
```
