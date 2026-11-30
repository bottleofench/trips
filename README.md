# Т-Путешествия: составное бронирование

> Бэкенд-сервис на **Spring Boot** для оркестрации составного бронирования поездки по паттерну **Saga (orchestration)**.

Сервис поддерживает идемпотентность запросов через `Idempotency-Key`, таймауты вызовов провайдеров, компенсирующие действия и восстановление незавершённых заказов после перезапуска приложения.

---

## Содержание

- [Как работает сага](#как-работает-сага)
- [API](#api)
   - [Заказы поездки](#заказы-поездки-apitrips)
   - [Имитация сбоев](#имитация-сбоев-провайдеров-apiadminsimulate-fail)
- [Сценарии проверки](#сценарии-проверки)

---

## Как работает сага

Составная поездка бронируется последовательно:

```text
Авиабилет (FLIGHT)
    ↓
Гостиница (HOTEL)
    ↓
Страховка (INSURANCE, опционально)
    ↓
Трансфер (TRANSFER, опционально)
```

### Логика выполнения

1. Состояние заказа (`IN_PROGRESS`, `COMPLETED`, `COMPENSATING`, `FAILED`) и каждого шага (`PENDING`, `SUCCESS`, `FAILED`, `CANCELLED`) сохраняется в базе данных.
2. Если не удалось забронировать **авиабилет**, заказ сразу переходит в `FAILED`.
3. Если первая попытка бронирования **гостиницы** завершается ошибкой, оркестратор пробует альтернативный вариант (`:hotel-alt`).
4. Если альтернативная гостиница тоже недоступна, запускается компенсация ранее подтверждённых шагов в обратном порядке:

   ```text
   transfer → insurance → hotel → flight
   ```

5. Если сбой происходит на этапе **страховки** или **трансфера**, ранее выполненные бронирования отменяются в обратном порядке.
6. Заказ переходит в `FAILED` только после успешного выполнения всех необходимых компенсаций. Если хотя бы одна отмена не удалась, заказ остаётся в `COMPENSATING` — для повторной попытки при восстановлении.
7. При старте приложения (`ApplicationReadyEvent`) фоновый процесс находит заказы в статусах `IN_PROGRESS` и `COMPENSATING` и доводит их до целевого состояния.

---

## API

Базовый адрес:

```text
http://localhost:8080
```

### Заказы поездки (`/api/trips`)

| Метод | Путь | Заголовки и параметры | Назначение |
|:---:|---|---|---|
| `POST` | `/api/trips` | Заголовок `Idempotency-Key` (обязателен); JSON-тело `CreateTripRequest` | Создать составной заказ или вернуть существующий при повторном ключе идемпотентности |
| `GET` | `/api/trips/{id}` | `id` — UUID заказа | Получить заказ по внутреннему ID (`200 OK` или `404 Not Found`) |
| `GET` | `/api/trips/by-key/{key}` | `key` — значение `Idempotency-Key` | Найти заказ по ключу идемпотентности (`200 OK` или `404 Not Found`) |
| `GET` | `/api/trips` | — | Получить список всех заказов |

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

| Поле | Описание |
|---|---|
| `origin` | Непустая строка — пункт отправления (например, код города или аэропорта) |
| `destination` | Непустая строка — пункт назначения |
| `departureDate` | Дата отправления в формате `YYYY-MM-DD` |
| `returnDate` | Дата возвращения в формате `YYYY-MM-DD`; не раньше `departureDate` |
| `guests` | Целое число больше `0` |
| `withInsurance` | Подключить страховку (`true` / `false`) |
| `withTransfer` | Подключить трансфер (`true` / `false`) |

**Пример ответа `200 OK`:**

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

### Имитация сбоев провайдеров (`/api/admin/simulate-fail`)

Эндпоинты предназначены для ручного тестирования отказов. Каждый вызов заставляет **следующее бронирование** соответствующего мок-провайдера завершиться ошибкой.

| Метод | Путь | Поведение |
|:---:|---|---|
| `POST` | `/api/admin/simulate-fail/flight` | Ошибка при следующем вызове авиапровайдера |
| `POST` | `/api/admin/simulate-fail/hotel` | Ошибка при следующем вызове отельного провайдера |
| `POST` | `/api/admin/simulate-fail/insurance` | Ошибка при следующем вызове страхового провайдера |
| `POST` | `/api/admin/simulate-fail/transfer` | Ошибка при следующем вызове провайдера трансфера |

---

## Сценарии проверки

Во всех примерах используется базовый адрес `http://localhost:8080`.

### 1. Успешное составное бронирование

```bash
curl -i -X POST http://localhost:8080/api/trips \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: trip-success-1" \
  -d '{
    "origin": "MOW",
    "destination": "LED",
    "departureDate": "2026-06-10",
    "returnDate": "2026-06-15",
    "guests": 2,
    "withInsurance": true,
    "withTransfer": true
  }'
```

**Ожидаемый результат:** `status: "COMPLETED"`, все включённые шаги имеют статус `SUCCESS`.

### 2. Проверка идемпотентности

Повторите тот же запрос с тем же заголовком `Idempotency-Key: trip-success-1`:

```bash
curl -s -X POST http://localhost:8080/api/trips \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: trip-success-1" \
  -d '{
    "origin": "MOW",
    "destination": "LED",
    "departureDate": "2026-06-10",
    "returnDate": "2026-06-15",
    "guests": 2,
    "withInsurance": true,
    "withTransfer": true
  }'
```

**Ожидаемый результат:** возвращается тот же заказ с тем же `id`; новый заказ не создаётся.

### 3. Отказ гостиницы, подбор замены и компенсация билета

**Вариант A — альтернативная гостиница доступна.**

Вызовите эндпоинт имитации сбоя один раз. Основное бронирование гостиницы завершится ошибкой, но альтернативная гостиница (`:hotel-alt`) будет забронирована успешно. В результате заказ завершится со статусом `COMPLETED`.

**Вариант B — обе гостиницы недоступны.**

Вызовите эндпоинт имитации сбоя дважды: ошибка произойдёт и при бронировании основной гостиницы, и при попытке забронировать замену.

```bash
curl -X POST http://localhost:8080/api/admin/simulate-fail/hotel
curl -X POST http://localhost:8080/api/admin/simulate-fail/hotel
```

Затем создайте заказ:

```bash
curl -s -X POST http://localhost:8080/api/trips \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: trip-hotel-fail-1" \
  -d '{
    "origin": "MOW",
    "destination": "LED",
    "departureDate": "2026-06-10",
    "returnDate": "2026-06-15",
    "guests": 2,
    "withInsurance": true,
    "withTransfer": true
  }'
```

**Ожидаемый результат:**

- `status: "FAILED"`
- `flightStatus: "CANCELLED"`
- `hotelStatus: "FAILED"`

### 4. Просмотр заказов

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
