# Т-Путешествия · бэкенд бронирования

Spring Boot сервис оформляет поездку из рейсов, отеля, страховки и трансфера. Фронтенд получает предложения из тестового каталога, отправляет выбранные ID и читает состояние заказа. Оркестратор хранит заказы в PostgreSQL, а моки подтверждают или отменяют брони через Kafka.

[Запуск](#запуск) · [HTTP API](#http-api) · [Сценарии бронирования](#сценарии-бронирования) · [Kafka и PostgreSQL](#kafka-и-postgresql) · [Моки и админские ручки](#моки-и-админские-ручки) · [Проверки](#проверки) · [Структура проекта](#структура-проекта)

## Запуск

Для запуска через Docker нужны работающие Docker Engine или Docker Desktop, Buildx и Docker Compose с флагом `--wait`. Первая сборка скачивает образы и зависимости. Для запуска через Compose Java и Node.js на хосте не требуются.

### Бэкенд отдельно

Команда запуска из папки `trips-backend`.

```sh
docker compose up -d --build --wait
```

| Сервис | Назначение | Адрес по умолчанию |
| --- | --- | --- |
| `trips` | REST API, каталог, оркестратор, публикация команд и обработка ответов | `http://127.0.0.1:8080` |
| `providers` | Четыре мок-провайдера и админские ручки имитации сбоев | `http://127.0.0.1:8081` |
| `postgres` | PostgreSQL 16, общая база `trips` для оркестратора и провайдеров | `postgres:5432` внутри сети Compose |
| `kafka` | Kafka 3.9.0, один узел KRaft | `kafka:9092` внутри сети и `localhost:29092` с хоста |
| `kafka-ui` | Необязательный просмотр топиков и сообщений | `http://127.0.0.1:8090` |

У `trips` и `providers` один образ, по умолчанию `trips-app:local`. [Dockerfile](Dockerfile) собирает `app.jar` на JDK 26 и запускает его на JRE 26. Сначала должны стать готовы PostgreSQL и Kafka, затем оркестратор и провайдеры. `GET /internal/ready` на каждом прикладном сервисе отвечает `200`, когда все его зарегистрированные Kafka-слушатели получили партиции, и `503`, пока это условие не выполнено. Этот маршрут используется в healthcheck и скрыт из Swagger.

```sh
docker compose ps
docker compose logs --tail=100 trips providers
docker compose --profile tools up -d --wait kafka-ui
```

Порты на хосте меняются через `TRIPS_API_PORT`, `TRIPS_PROVIDER_PORT` и `TRIPS_KAFKA_PORT`. Имя образа можно задать через `TRIPS_IMAGE`. Если API-порт `8080` занят, используйте, например, `TRIPS_API_PORT=18080 docker compose up -d --build --wait`. Для следующих запусков и обращений к API используйте те же значения. [Конфигурация Compose](docker-compose.yml)

`docker compose down` останавливает стек и сохраняет тома `postgres-data` и `kafka-data`. `docker compose down -v` удаляет данные PostgreSQL и сообщения Kafka этого проекта. Если включали Kafka UI, добавьте `--profile tools` перед `down`.

### Запуск фронтенда

Из папки фронтенда выполните ту же команду `docker compose up -d --build --wait`. Фронтенд и бэкенд управляются отдельными Compose-проектами. Их можно хранить в любых папках и запускать в любом порядке.

Фронтенд открывается на порту `3000`. Через общую сеть `trips-link` Nginx направляет каталог и заказы на `http://trips-api:8080`, а `/api/admin/simulate-fail/*` на `http://trips-providers:8081`. Адреса задаются на фронтенде через `TRIPS_API_TARGET` и `TRIPS_PROVIDER_TARGET`. Сеть создаёт проект, запущенный первым. При запуске второго Compose может вывести предупреждение о владельце сети. [Открыть фронтенд](http://127.0.0.1:3000/)

### Локальная разработка

- **Фронт через Vite.** Используйте Node.js 22.12 или новее в поддерживаемой LTS-ветке. Поднимите бэкенд через Compose. В папке фронта выполните `npm ci` и `npm run dev`. По умолчанию каталог и заказы идут на `http://127.0.0.1:8080`, симуляции на `http://127.0.0.1:8081`. Для других адресов задайте `TRIPS_API_TARGET` и `TRIPS_PROVIDER_TARGET`. [Vite на 5173](http://127.0.0.1:5173/)
- **Java и моки в одном процессе.** Установите JDK 26. Из папки бэкенда запустите брокер и приложение с профилем `embedded`.

```sh
docker compose up -d --wait kafka
SPRING_PROFILES_ACTIVE=embedded bash gradlew bootRun
```

По умолчанию `application.yml` подключает Kafka на `localhost:29092` и H2 в памяти с `ddl-auto=create-drop`. Если вы поменяли `TRIPS_KAFKA_PORT`, укажите адрес брокера в `SPRING_KAFKA_BOOTSTRAP_SERVERS` при запуске Java. Профиль `embedded` запускает HTTP API, оркестратор и моки в одном процессе на `8080`. Для фронта в этом режиме используйте `TRIPS_PROVIDER_TARGET=http://127.0.0.1:8080 npm run dev`. В Compose сервис `trips` запускает оркестратор, а сервис `providers` запускает моки и симуляции на `8081`. [Настройки Spring](src/main/resources/application.yml)

### Диагностика запуска

- Проверьте `docker compose ps` и `/internal/ready` на портах `8080` и `8081`. Если сервис не готов, посмотрите `docker compose logs --tail=100 trips providers kafka postgres`.
- Готовность фронтенда в Compose проверяет ответ Nginx на `/`. Для проверки обеих связей запросите `/api/catalog/extras` и `/api/admin/simulate-fail/flight?direction=OUTBOUND` через порт `3000`. Сравните с ответами напрямую на `8080` и `8081`. После перезапуска бэкенда повторите запрос, чтобы Nginx заново разрешил адрес. Swagger открывается по прямым адресам сервисов.
- По умолчанию общая сеть `trips-link` использует `192.168.246.0/28`, сеть бэкенда — `192.168.246.16/28`. При конфликте подсетей выберите свободные через `TRIPS_LINK_SUBNET` и `TRIPS_BACKEND_SUBNET`. Для общей сети укажите одинаковые `TRIPS_LINK_NETWORK` и `TRIPS_LINK_SUBNET` в обоих проектах. При смене подсети остановите оба проекта через `docker compose down`, чтобы Compose пересоздал сеть. При занятом порте укажите другой опубликованный порт через соответствующую переменную Compose.

## HTTP API

### Swagger

| Сервис | Swagger UI | OpenAPI JSON | Разделы |
| --- | --- | --- | --- |
| Оркестратор | [Swagger на 8080](http://127.0.0.1:8080/swagger-ui.html) | [JSON на 8080](http://127.0.0.1:8080/v3/api-docs) | `Catalog`, `Trips` |
| Мок-провайдеры | [Swagger на 8081](http://127.0.0.1:8081/swagger-ui.html) | [JSON на 8081](http://127.0.0.1:8081/v3/api-docs) | `Simulation` |
| Профиль `embedded` | [Swagger на 8080](http://127.0.0.1:8080/swagger-ui.html) | [JSON на 8080](http://127.0.0.1:8080/v3/api-docs) | Все три раздела |

Схема генерируется Springdoc из контроллеров и DTO. В ней указаны `Trips Saga API`, версия API `2.0.0` и формат OpenAPI `3.1.0`. [Настройка OpenAPI](src/main/java/com/tbank/trips/config/OpenApiConfig.java)

### Маршруты фронтенда

| Метод и путь | Параметры или тело | Успех |
| --- | --- | --- |
| `GET /api/catalog/flights` | `origin`, `destination`, `date`, `guests=1` | `200`, массив `FlightOffer` |
| `GET /api/catalog/hotels` | `destination`, `checkInDate`, `checkOutDate`, `guests=1` | `200`, массив `HotelOffer` |
| `GET /api/catalog/extras` | Без параметров | `200`, `Extras` |
| `POST /api/trips` | `CreateTrip` | `202`, `TripSnapshot` |
| `GET /api/trips/{id}` | ID заказа | `200`, `TripSnapshot` |
| `GET /api/trips/by-key/{key}` | Ключ создания заказа | `200`, `TripSnapshot` |
| `PUT /api/trips/{id}/flights/{direction}` | `OUTBOUND` или `RETURN`, тело `{"flightId":"…"}` | `202`, `TripSnapshot` |
| `PUT /api/trips/{id}/hotel` | `{"hotelId":"…"}` или `{"hotelId":null}` | `202`, `TripSnapshot` |
| `POST /api/trips/{id}/cancel` | ID заказа, тело отсутствует | `202`, `TripSnapshot` |

`202 Accepted` подтверждает приём команды. Итоговое состояние приходит в следующих `GET /api/trips/{id}`. Поиск по ключу создания позволяет восстановить ID заказа, если ответ на создание потерялся.

### Схемы каталога и создания заказа

| DTO | Поля |
| --- | --- |
| `FlightOffer` | `id`, `origin`, `destination`, `date`, `arrivalDate`, `departureTime`, `arrivalTime`, `departureAirport`, `arrivalAirport`, `airline`, `flightNumber`, `durationMinutes`, `price` |
| `HotelOffer` | `id`, `name`, `destination`, `location`, `distanceMeters`, `rating`, `reviews`, `photoKey`, `price` |
| `Extras` | `insurance`, `transfer`, `currency` |
| `CreateTrip` | `tripType`, `origin`, `destination`, `departureDate`, `returnDate`, `guests`, `outboundFlightId`, `returnFlightId`, `hotel`, `withInsurance`, `withTransfer` |
| `HotelSelection` | `hotelId`, `checkInDate`, `checkOutDate` |

Даты передаются как `YYYY-MM-DD`. Время рейса указано в местном времени его аэропорта в формате `HH:mm`. Цены целочисленные, валюта `RUB`. `photoKey` связывает предложение с картинкой во фронтенде.

- Для создания заказа нужны `tripType`, маршрут, дата вылета, положительное число `guests` и `outboundFlightId`. Рейс должен совпадать с маршрутом, датой и числом гостей в каталоге.
- Для `ROUND_TRIP` нужны `returnDate` и `returnFlightId` с обратным маршрутом. Обратный рейс должен вылетать после прилёта туда. Для `ONE_WAY` оба поля отсутствуют или равны `null`.
- При выборе `hotel` его ID должен совпасть с городом назначения, периодом и числом гостей. Дата заселения должна быть не раньше прилёта, а выезд при обратном рейсе не позже дня обратного вылета. Выезд должен быть строго позже заселения.
- `withInsurance` и `withTransfer` по умолчанию `false`. Для трансфера нужен отель. В `PUT .../hotel` поле `hotelId` обязательно, `null` означает отказ от проживания.

### Схема ответа заказа

| Поля `TripSnapshot` | Что содержат |
| --- | --- |
| `id`, `idempotencyKey` | ID заказа и ключ его создания |
| `tripType`, `origin`, `destination`, `departureDate`, `returnDate`, `guests` | Параметры поездки |
| `status`, `waitingDirection`, `failureReason`, `updatedAt` | Состояние заказа, направление с отказом (`OUTBOUND` при двух отказах), причина сбоя и время обновления UTC |
| `flights` | Данные предложения на каждое выбранное направление плюс `direction`, `status`, `bookingId` |
| `hotel` | Данные выбранного отеля плюс `checkInDate`, `checkOutDate`, `status`, `bookingId`. Без выбранного отеля значение `null` |
| `hotelStay` | Пара `checkInDate` и `checkOutDate`, если даты заданы при создании. Сохраняется после отказа от проживания |
| `insurance`, `transfer` | Объекты с `status`, `bookingId`, `price` |
| `hotelChange` | `id`, `status`, `phase`, `hotelId`, `failureReason` последней операции смены или снятия отеля. До первой операции значение `null` |
| `operationId` | ID операции смены или снятия отеля в ответе на соответствующую команду и её повтор. Поле опускается, когда ID отсутствует |
| `totalPrice`, `currency` | Сумма шагов в состояниях `PENDING` и `SUCCESS`, валюта `RUB` |

Состояния отдельной брони `PENDING`, `SUCCESS`, `FAILED`, `CANCELLED`, `NOT_REQUESTED`. Поле `bookingId` содержит выданный провайдером номер или `null`. Номер может сохраняться после отмены. ID предложения берётся из каталога. [DTO бронирования](src/main/java/com/tbank/trips/dto/booking/)

### Идемпотентность и ошибки

Все четыре операции, меняющие заказ, требуют `Idempotency-Key` длиной от 1 до 200 символов. Пустое значение и значение из одних пробелов отклоняются. Ключ общий для всех заказов и операций. Повтор с тем же ключом, операцией, заказом и содержимым возвращает текущий снимок, а для смены отеля также сохранённый `operationId`. Для другой команды нужен новый ключ. `GET .../by-key/{key}` ищет только ключ создания.

| HTTP | Когда возвращается |
| --- | --- |
| `400 Bad Request` | Отсутствует обязательное поле или заголовок, неверный JSON, дата, код города, направление или ID предложения |
| `404 Not Found` | Заказ отсутствует по ID или по ключу создания |
| `409 Conflict` | Ключ уже привязан к другой команде либо состояние заказа не разрешает операцию |

Прикладные ошибки и отсутствующий `Idempotency-Key` возвращаются как `application/problem+json` с `status`, `title`, `detail`, `instance`. Ошибки разбора JSON и преобразования параметров может формировать сам Spring. Отказ провайдера после принятой команды отражается в статусах и `failureReason`. При смене подтверждённого отеля причина отказа находится в `hotelChange.failureReason`. [Обработчик ошибок](src/main/java/com/tbank/trips/api/GlobalExceptionHandler.java)

### Пример оформления

Для примера нужны `curl` и `jq`. Команды выбирают один рейс из каталога и читают заказ по ключу создания.

```sh
api="${TRIPS_API_TARGET:-http://127.0.0.1:8080}"
day=2030-01-15
key="readme-$(date +%s)-$$"
flight_id=$(curl -fsS --get "$api/api/catalog/flights" \
  --data-urlencode origin=OMS --data-urlencode destination=MOW \
  --data-urlencode "date=$day" --data-urlencode guests=1 | jq -er '.[0].id')

jq -n --arg day "$day" --arg flight "$flight_id" '{
  tripType: "ONE_WAY", origin: "OMS", destination: "MOW",
  departureDate: $day, guests: 1, outboundFlightId: $flight,
  withInsurance: false, withTransfer: false
}' | curl -fsS -X POST "$api/api/trips" \
  -H 'Content-Type: application/json' -H "Idempotency-Key: $key" \
  --data-binary @- | jq '{id, status, totalPrice}'

curl -fsS "$api/api/trips/by-key/$key" | jq '{id, status, flights}'
```

Повторите последний `GET`, чтобы увидеть `COMPLETED` и номер брони. Для отмены используйте ID заказа из ответа и новый ключ.

```sh
order_id=$(curl -fsS "$api/api/trips/by-key/$key" | jq -er '.id')
curl -fsS -X POST "$api/api/trips/$order_id/cancel" \
  -H "Idempotency-Key: ${key}-cancel" | jq '{id, status}'
curl -fsS "$api/api/trips/$order_id" | jq '{id, status, failureReason}'
```

### Поездка туда и обратно с отелем

Пример тела `POST /api/trips` с двумя рейсами и обеими допуслугами. Для своих дат получите ID рейсов и отеля из каталога.

```json
{
  "tripType": "ROUND_TRIP",
  "origin": "OMS",
  "destination": "MOW",
  "departureDate": "2027-01-15",
  "returnDate": "2027-01-18",
  "guests": 1,
  "outboundFlightId": "f-OMS-MOW-2027-01-15-1-0",
  "returnFlightId": "f-MOW-OMS-2027-01-18-1-0",
  "hotel": {
    "hotelId": "h-MOW-2027-01-15-2027-01-18-1-0",
    "checkInDate": "2027-01-15",
    "checkOutDate": "2027-01-18"
  },
  "withInsurance": true,
  "withTransfer": true
}
```

## Сценарии бронирования

Перелёты туда и обратно отправляются на бронирование вместе. Оркестратор ждёт результата обоих направлений, включая отмену попытки после таймаута. После подтверждения рейсов он обрабатывает выбранные услуги по порядку `отель → страховка → трансфер`. Если отказали оба рейса, замену можно начать с любого направления. Обратный рейс должен вылетать после прилёта туда, а новый рейс туда должен подходить к дате заселения. Подтверждённое направление при замене сохраняется. Отказ отеля позволяет выбрать другой отель или продолжить без проживания и трансфера. Отказ страховки запускает компенсацию поездки. При отказе трансфера заказ может перейти в `COMPLETED`, а у трансфера будет `FAILED`. Промежуточный статус может смениться в той же транзакции до следующего чтения заказа.

```mermaid
stateDiagram-v2
    accTitle: Состояния заказа
    [*] --> IN_PROGRESS
    IN_PROGRESS --> WAITING_FOR_FLIGHT: Попытки рейсов завершены, есть отказ
    WAITING_FOR_FLIGHT --> IN_PROGRESS: Выбран другой рейс
    IN_PROGRESS --> WAITING_FOR_HOTEL: Отель не подтверждён
    WAITING_FOR_HOTEL --> IN_PROGRESS: Замена или отказ от отеля
    IN_PROGRESS --> COMPLETED: Бронирование завершено
    IN_PROGRESS --> COMPENSATING: Отказ страховки или отмена
    WAITING_FOR_FLIGHT --> COMPENSATING: Отмена заказа
    WAITING_FOR_HOTEL --> COMPENSATING: Отмена заказа
    COMPLETED --> COMPENSATING: Отмена заказа
    COMPENSATING --> CANCELLED: Отмена пользователем завершена
    COMPENSATING --> FAILED: Компенсация отказа страховки
    COMPENSATING --> COMPENSATION_FAILED: Нужна ручная проверка
    IN_PROGRESS --> COMPENSATION_FAILED: Отмена брони после таймаута не подтверждена
```

При полной отмене оркестратор освобождает подходящие брони в обратном порядке `трансфер → страховка → отель → обратный рейс → рейс туда`. Уже отправленную незавершённую бронь можно отменить по ключу у провайдера. Шаги, которые ещё ожидали отправки, отменяются локально. Если автоматические попытки исчерпаны, статус `COMPENSATION_FAILED` требует ручной проверки. Повторная команда отмены в этом статусе автоматические попытки не возобновляет.

### Смена подтверждённого отеля

Пока операция меняет отель, общий статус заказа остаётся `COMPLETED`. `hotelChange.status` и `hotelChange.phase` показывают отдельно, на каком этапе находится смена. Новый отель подбирается для сохранённых дат `hotelStay`. Если заказ был создан без отеля и дат проживания, добавление отеля вернёт `400`. Если отель сняли после создания, сохранённый период можно использовать снова.

```mermaid
flowchart TD
    accTitle: Смена подтверждённого отеля
    request[Команда смены отеля] --> choice{Передан ID отеля?}
    choice -->|Да| bookHotel[BOOKING_NEW_HOTEL]
    choice -->|Нет| releaseOld[Отмена прежних броней]
    bookHotel -->|Отель подтверждён| transfer{Был подтверждён трансфер?}
    transfer -->|Да| bookTransfer[BOOKING_NEW_TRANSFER]
    transfer -->|Нет| promote[Новый отель появляется в заказе]
    bookTransfer -->|Подтверждён| promote
    promote --> releaseOld
    releaseOld --> oldTransfer[Сначала прежний трансфер при наличии]
    oldTransfer --> oldHotel[Затем прежний отель при наличии]
    oldHotel --> success[SUCCEEDED · DONE]
    bookHotel -->|Отказ| releaseNew[Отмена подтверждённых новых броней]
    bookTransfer -->|Отказ| releaseNew
    bookHotel -->|Таймаут| cancelByKey[Отмена спорной брони по ключу]
    bookTransfer -->|Таймаут| cancelByKey
    cancelByKey -->|Отмена подтверждена| releaseNew
    cancelByKey -->|Попытки исчерпаны| review
    releaseNew --> failed[FAILED · прежние брони сохранены]
    releaseOld -->|Попытки исчерпаны| review[NEEDS_REVIEW]
    releaseNew -->|Попытки исчерпаны| review
```

Фазы освобождения новых броней `CANCELLING_NEW_TRANSFER`, `CANCELLING_NEW_HOTEL`. Фазы освобождения прежних `CANCELLING_OLD_TRANSFER`, `CANCELLING_OLD_HOTEL`. Пустые шаги пропускаются. На время смены и в `NEEDS_REVIEW` следующая смена отеля и полная отмена блокируются с `409`. Команда с уже выбранным отелем или повторный отказ от проживания без отеля принимается без запуска новой смены. [Логика бронирования](src/main/java/com/tbank/trips/saga/booking/BookingWorkflow.java)

## Kafka и PostgreSQL

```mermaid
flowchart TD
    accTitle: Бронирование через Kafka и PostgreSQL
    frontend[Фронтенд] -->|HTTP| controller[CatalogController и BookingController]
    controller --> catalog[BookingCatalog]
    controller --> booking[BookingService и BookingWorkflow]
    booking -->|Проверка выбранных ID| catalog
    booking -->|Состояние и квитанция| db[(PostgreSQL)]
    booking -->|Команда в той же транзакции| outbox[(Outbox в PostgreSQL)]
    outbox --> relay[OutboxRelay]
    relay --> commands[Kafka · команды шагов]
    commands --> worker[ProviderWorker]
    worker --> reservations[ProviderReservations]
    reservations -->|Фиксация итога| db
    reservations --> mocks[Моки провайдеров]
    worker --> replies[Kafka · trip.replies]
    replies --> listener[ReplyListener]
    listener --> booking
    scheduler[BookingScheduler] -->|Выборка по next_deadline| db
    scheduler -->|Истёкшие сроки| booking
```

### Сообщения и доставка

| Топик | Назначение |
| --- | --- |
| `trip.cmd.flight` | `BOOK` или `CANCEL` для рейса |
| `trip.cmd.hotel` | Команды для отеля |
| `trip.cmd.insurance` | Команды для страховки |
| `trip.cmd.transfer` | Команды для трансфера |
| `trip.replies` | Ответы всех провайдеров |
| `trip.dlt` | Сообщения, которые слушатель не смог обработать после повторов |

Ключ сообщения Kafka — `orderId`. Внутри сообщения `bookingKey` формата `v2:<UUID>` относится к одной попытке бронирования услуги. При отмене используется её же ключ. HTTP-заголовок `Idempotency-Key` работает на уровне клиентской команды и хранится отдельно.

- [StepCommand](src/main/java/com/tbank/trips/messaging/StepCommand.java) содержит `orderId`, `step`, `action`, `bookingKey`, `bookingId`, `booking`. Детали `booking` включают `offerId`, `direction`, `hotelId`, `checkInDate`, `checkOutDate`, когда они применимы. В новых сообщениях прежнее поле `trip` отсутствует. Уже записанные команды v2 с этим полем читаются.
- [StepReply](src/main/java/com/tbank/trips/messaging/StepReply.java) содержит `orderId`, `step`, `action`, `bookingKey`, `success`, `bookingId`, `error`. Оркестратор сопоставляет ответ с ожидаемым шагом, операцией и ключом. Дубликаты и ответы на уже завершённую попытку не меняют заказ. Слушатели пропускают сообщения с ключами прежнего формата.
- `OutboxRelay` берёт до 100 команд по возрастанию ID, ждёт подтверждение Kafka до 5 секунд и только затем удаляет запись. При сбое команда остаётся на следующий проход. Возможна повторная доставка.
- Провайдер сохраняет результат по `bookingKey` в PostgreSQL до отправки ответа. Повторный `BOOK` с активным ключом возвращает сохранённый результат, если он уже есть. Имитация зависания может оставить результат пустым. `CANCEL` фиксирует отмену даже до получения номера брони. Последующий `BOOK` с отменённым ключом получает отказ.

Слушатели используют группы `providers` и `trips-orchestrator`. У командных топиков и `trip.replies` по 3 партиции, у `trip.dlt` одна. Коэффициент репликации равен 1. При исключении слушатель делает до 5 повторов с интервалом 500 мс и затем передаёт сообщение в `trip.dlt`. [Топики](src/main/java/com/tbank/trips/messaging/Topics.java) · [Настройки Kafka](src/main/java/com/tbank/trips/config/KafkaConfig.java)

### Сроки и компенсации

| Настройка | По умолчанию | Назначение |
| --- | --- | --- |
| `saga.step-timeout` | `10s` | Срок ответа на `BOOK` с момента записи команды |
| `saga.compensation-retry-after` | `30s` | Интервал до следующей попытки отмены |
| `saga.max-compensation-attempts` | `5` | Лимит попыток отмены, включая первую |
| `saga.scan-ms` | `5000` | Интервал сканирования просроченных заказов, до 100 за проход |
| `saga.outbox-poll-ms` | `300` | Интервал чтения outbox |

При таймауте `BOOK` или успешном ответе без номера брони оркестратор сначала отправляет `CANCEL` по тому же ключу. После подтверждения отмены он обрабатывает попытку как отказ. При исчерпании попыток отмены заказ переходит в `COMPENSATION_FAILED`, а отдельная операция замены отеля — в `NEEDS_REVIEW`. Сроки переходов зависят от интервала сканирования и доставки сообщений.

### Таблицы

| Таблица | Ключи и данные |
| --- | --- |
| `trip_order_v2` | `id` — ID заказа, `idempotency_key` уникален для создания. `state_json` хранит брони, операции и ожидаемые команды, `updated_at` фиксирует обновление, `next_deadline` индексирован для планировщика. Есть `version` |
| `trip_request_v2` | `idempotency_key` — первичный ключ команды клиента. `order_id`, `operation`, `fingerprint` и `operation_id` связывают команду с заказом, SHA-256 запроса и операцией смены отеля. Есть `version` |
| `outbox` | Автогенерируемый `id`, `topic`, `msg_key`, `payload`, `created_at`. Исходящее сообщение записывается вместе с изменением заказа |
| `provider_reservation_v2` | `booking_key` — первичный ключ попытки, `order_id`, `step`, `offer_id`, `hotel_id`, `flight_direction`, `booking_id`, `booked`, `error`, `cancelled`, `version` |

Состояние заказа блокируется при обработке клиентской команды, ответа провайдера и таймера. Уникальный ключ в `trip_request_v2` защищает повтор команды при конкурентных запросах. `fingerprint` вычисляется по сериализованному DTO. В Compose оркестратор создаёт недостающие таблицы через Hibernate `ddl-auto=update`, провайдеры проверяют схему в режиме `validate`. Каталог формируется в Java. SQL-файлов миграций и таблиц каталога в текущем проекте нет.

Схему PostgreSQL можно посмотреть из запущенного Compose.

```sh
docker compose exec -T postgres psql -U trips -d trips -c '\dt'
docker compose exec -T postgres psql -U trips -d trips -c '\d trip_order_v2'
```

## Моки и админские ручки

### Тестовый каталог

`BookingCatalog` строит по четыре рейса и отеля на каждый валидный запрос. Предложения детерминированы параметрами поиска. Поддерживаются `OMS` (Омск), `MOW` (Москва), `LED` (Санкт-Петербург), `KZN` (Казань), `SVX` (Екатеринбург) и `AER` (Сочи). Коды нормализуются по регистру и пробелам, `SPB` приводится к `LED`. Города вылета и прилёта должны различаться, число гостей положительное.

- Цена рейса учитывает маршрут, день недели и число пассажиров. ID складывается из направления, даты, числа пассажиров и номера варианта.
- Цена отеля равна тарифу за ночь, умноженному на число ночей и комнат. В комнате помещаются до двух гостей. ID зависит от города, дат, гостей и номера варианта.
- Допуслуги имеют фиксированные цены из `GET /api/catalog/extras`.

```json
{"insurance": 690, "transfer": 2490, "currency": "RUB"}
```

### Имитация брони и отказов

Реализации в [`provider/mock/`](src/main/java/com/tbank/trips/provider/mock/) выдают тестовые номера броней с префиксами `FL-`, `HO-`, `IN-`, `TR-` и обрабатывают отмены. `ProviderWorker` принимает Kafka-команды, включает заданные симуляции и публикует ответы. `ProviderReservations` хранит результат попытки в PostgreSQL, чтобы повтор команды не создавал вторую бронь.

Действия ниже включаются через `POST` на сервисе `providers`. При успехе ответ `200` с пустым телом. Неверный `step` в шаблонном маршруте, недопустимое направление и неположительное или нецелое значение `count` дают `400`. Команды есть в разделе **Simulation** Swagger на `8081` или на `8080` в профиле `embedded`.

| Путь | Эффект |
| --- | --- |
| `/api/admin/simulate-fail/flight` | Отказать при следующих N бронированиях рейса. `direction=OUTBOUND` или `direction=RETURN` ограничивает отказ направлением |
| `/api/admin/simulate-fail/hotel` | Отказать при следующих N бронированиях отеля |
| `/api/admin/simulate-fail/insurance` | Отказать при следующих N оформлениях страховки |
| `/api/admin/simulate-fail/transfer` | Отказать при следующих N бронированиях трансфера |
| `/api/admin/simulate-fail/{step}/hang?count=N` | Пропустить ответ на следующие `N` новых бронирований услуги |
| `/api/admin/simulate-fail/{step}/cancel?count=N` | Отказать на следующих `N` попытках отмены услуги, для которых есть номер брони |

`DELETE /api/admin/simulate-fail/{step}` возвращает `200` с пустым телом и снимает все оставшиеся сбои выбранной услуги. Для рейса с `direction` сбрасывается только указанное направление. Запрос без `direction` снимает общие сбои рейса.

`GET /api/admin/simulate-fail/{step}` возвращает `{"active":true}`, если для указанной услуги или направления остались запланированные сбои. Для рейса без `direction` проверяется общий счётчик рейса. После отмены или расходования всех попыток возвращается `{"active":false}`.

В шаблонных путях `{step}` принимает `flight`, `hotel`, `insurance`, `transfer` без учёта регистра. Отдельные POST-пути из первых четырёх строк таблицы пишутся строчными буквами. Параметр `direction` доступен для рейса и нечувствителен к регистру. `count` по умолчанию равен `1`. Попытки накапливаются отдельно для каждой услуги, типа сбоя и направления. Для каждого типа сбоя направленный счётчик расходуется раньше общего, а при бронировании пропуск ответа проверяется раньше отказа. Фронтенд всегда передаёт направление рейса. Счётчики общие для заказов, хранятся в памяти провайдера и сбрасываются после его перезапуска.

```sh
providers="${TRIPS_PROVIDER_TARGET:-http://127.0.0.1:8081}"
curl -fsS -X POST "$providers/api/admin/simulate-fail/flight?direction=RETURN&count=2"
curl -fsS -X POST "$providers/api/admin/simulate-fail/hotel/hang?count=1"
curl -fsS -X POST "$providers/api/admin/simulate-fail/transfer/cancel?count=2"
curl -fsS -X DELETE "$providers/api/admin/simulate-fail/flight?direction=RETURN"
```

Вызывайте нужную ручку перед тестовым заказом или отменой. Другой параллельный заказ может первым использовать включённую симуляцию. [Контроллер симуляций](src/main/java/com/tbank/trips/api/SimulationController.java)

## Проверки

### Java

Из папки бэкенда с JDK 26 выполните `bash gradlew test`. Тесты поднимают собственную H2 и Kafka, отдельный Compose для них не нужен.

| Тест | Что покрывает |
| --- | --- |
| [BookingApiIntegrationTest](src/test/java/com/tbank/trips/api/BookingApiIntegrationTest.java) | 25 сценариев HTTP и Swagger через MockMvc, H2 и EmbeddedKafka. Проверяются каталог, идемпотентность, отказы, таймауты, замена рейса и отеля, отмена и повтор компенсации |
| [ProviderWorkerTest](src/test/java/com/tbank/trips/provider/kafka/ProviderWorkerTest.java) | Kafka-команда v2 с прежним JSON-полем `trip` читается, а сообщение с прежним форматом ключа пропускается |

### HTTP на запущенном стеке

Smoke-скрипт запускается на Node.js 22 или новее без `npm install`. По умолчанию он обращается к API на `8080` и к мокам на `8081`. Переменные `TRIPS_API_TARGET` и `TRIPS_PROVIDER_TARGET` принимают базовые URL. Для проверки через Nginx в обеих переменных можно указать порт фронтенда. [Скрипт smoke](scripts/smoke.mjs)

```sh
node scripts/smoke.mjs

TRIPS_API_TARGET=http://127.0.0.1:3000 \
TRIPS_PROVIDER_TARGET=http://127.0.0.1:3000 \
node scripts/smoke.mjs
```

Обычный прогон выполняет 11 сценариев. Среди них двустороннее бронирование, замены рейсов и отелей, отказ нового трансфера, повтор создания и полная отмена. Скрипт создаёт тестовые заказы и переключает сбои. Запускайте его на отдельном стеке либо в момент, когда другие запросы не используют эти моки.

Для проверки сохранения заказов после перезапуска из папки бэкенда выполните следующие команды на одном Compose-проекте. Используйте адрес API оркестратора и те же порты и тома на обоих этапах.

```sh
node scripts/smoke.mjs prepare-restart /tmp/trips-restart.json
docker compose restart trips providers
docker compose up -d --wait
node scripts/smoke.mjs verify-restart /tmp/trips-restart.json
```

Эта проверка сравнивает ожидающий и подтверждённый заказы с сохранёнными снимками, проверяет их ключи и завершает ожидающий заказ заменой рейса.

## Структура проекта

Пути ниже расположены в `src/main/java/com/tbank/trips/`.

| Путь | Ответственность |
| --- | --- |
| [`api/CatalogController.java`](src/main/java/com/tbank/trips/api/CatalogController.java), [`api/BookingController.java`](src/main/java/com/tbank/trips/api/BookingController.java) | Девять маршрутов фронтенда и документация HTTP |
| [`api/SimulationController.java`](src/main/java/com/tbank/trips/api/SimulationController.java), [`api/GlobalExceptionHandler.java`](src/main/java/com/tbank/trips/api/GlobalExceptionHandler.java) | Админские ручки и общая обработка HTTP-ошибок |
| [`dto/booking/`](src/main/java/com/tbank/trips/dto/booking/), [`service/BookingCatalog.java`](src/main/java/com/tbank/trips/service/BookingCatalog.java) | Контракт запросов и ответов, генерация и проверка предложений |
| [`saga/booking/`](src/main/java/com/tbank/trips/saga/booking/), [`saga/ReplyListener.java`](src/main/java/com/tbank/trips/saga/ReplyListener.java) | Сервис заказов, состояние, переходы, дедлайны и ответы Kafka |
| [`domain/booking/`](src/main/java/com/tbank/trips/domain/booking/), [`repository/`](src/main/java/com/tbank/trips/repository/) | JPA-сущности заказов и квитанций, запросы и блокировки строк |
| [`messaging/`](src/main/java/com/tbank/trips/messaging/), [`outbox/`](src/main/java/com/tbank/trips/outbox/) | Формат сообщений, топики и надёжная публикация команд |
| [`provider/kafka/`](src/main/java/com/tbank/trips/provider/kafka/), [`provider/mock/`](src/main/java/com/tbank/trips/provider/mock/) | Потребитель команд, хранение итогов провайдеров, тестовые реализации |
| [`config/`](src/main/java/com/tbank/trips/config/) | Настройка Kafka, Swagger и маршрут готовности |

### Что изменилось в бэкенде

- Контроллеры, DTO, каталог, сущности, репозитории и обработка заказа разнесены по пакетам по их ответственности. Фронт использует девять маршрутов `/api`. Swagger описывает их и админские симуляции. В схеме запроса отмечены обязательные поля, `hotelId` для смены допускает строку или `null`, границы длины `Idempotency-Key` заданы для всех четырёх изменяющих операций.
- Удалены старый REST-контроллер, прежние модели и репозиторий заказов, `TripService`, дублирующие классы саги и её планировщик. Ошибки HTTP обрабатывает один `GlobalExceptionHandler`.
- Из Kafka-воркера убрана прежняя ветка обработки и её временные карты. Все текущие команды обрабатывает `ProviderReservations` с хранением результата в PostgreSQL. Убраны прежний `CreateTripRequest` и лишний параметр из интерфейсов моков. Прежнее поле `trip` по-прежнему допустимо во входящих командах v2.
- Проверки перенесены на действующий HTTP API и симуляции. Добавлена проверка чтения накопленных Kafka-команд. Зависимости Lombok оставлены для основного кода, где используются аннотации.
