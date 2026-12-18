# Заказ и доставка продуктов

Практическая работа № 8. Внешний клиент создаёт заказ и наблюдает за доставкой через API Gateway. Для запуска достаточно Docker с Compose v2 и свободного порта 8508.

## Архитектура

```mermaid
flowchart LR
    C[Клиент] -->|HTTP и SSE · 8508| G[API Gateway]
    G -->|/api/suppliers| S[Supplier Service]
    G -->|/api/orders| O[Order Service]
    G -->|/api/deliveries| D[Delivery Service]
    O -->|RestClient · наличие и цена| S
    O -->|OrderCreated| Q[(RabbitMQ)]
    Q -->|order.created| D
    S --> SD[(PostgreSQL supplier)]
    O --> OD[(PostgreSQL orders + outbox)]
    D --> DD[(PostgreSQL delivery + events)]
```

Каждое из четырёх приложений собирается отдельно на Java 17 и Spring Boot. Наружу на 127.0.0.1 опубликован только шлюз. У каждого бизнес-сервиса своя база и отдельный том. Параметры GATEWAY_PORT, SUPPLIER_PASS, ORDERS_PASS, DELIVERY_PASS и BROKER_PASS можно задать в локальном файле `.env` перед первым стартом. Значения по умолчанию предназначены для учебного стенда.

## Запуск

```sh
docker compose up
```

Для фонового запуска и проверки готовности выполните `docker compose up -d --build --wait`, затем `docker compose ps`. При первом запуске Docker скачает образы и зависимости Maven. Для остановки с сохранением данных используйте `docker compose down`.

## Проверка одной командой

В PowerShell из корня проекта запустите `./demo.ps1`. Требуется curl. Скрипт самостоятельно запускает Compose, создаёт заказ, проверяет сумму и доставку, находит запись одного запроса во всех сервисах и выводит состояние очереди. Затем он читает SSE, меняет статусы, временно останавливает supplier, проверяет HTTP 503, восстанавливает сервис и создаёт второй заказ. Повторный запуск добавляет новые заказы. Журналы семи этапов сохраняются в `evidence`. Сделайте снимки вывода каждого этапа для отчёта.

## Проверка вручную

Команды рассчитаны на Bash. При повторном запуске замените 1 в ORDER на фактический id из ответа POST. Доставка создаётся асинхронно, поэтому сразу после заказа возможен кратковременный HTTP 404.

```sh
API=http://127.0.0.1:8508/api
curl -i "$API/suppliers/products"
curl -i -H 'Content-Type: application/json' -H 'X-Request-ID: demo-42' \
  --data-binary @demo-order.json "$API/orders"
ORDER=1
curl -i "$API/orders/$ORDER"
curl -i "$API/deliveries/$ORDER"
docker compose logs gateway orders supplier delivery | grep demo-42
docker compose exec broker rabbitmqctl list_queues name messages consumers
curl -N "$API/deliveries/$ORDER/events"
```

Оставьте подписку открытой. Во втором терминале укажите тот же номер заказа и меняйте состояние с паузой.

```sh
ORDER=1
URL=http://127.0.0.1:8508/api/deliveries/$ORDER
curl -i -X PUT "$URL/status/IN_TRANSIT"
sleep 2
curl -i -X PUT "$URL/status/DELIVERED"
```

Поток WebFlux передаёт DELIVERY_CREATED → IN_TRANSIT → DELIVERED и закрывается. При повторной подписке заголовок Last-Event-ID позволяет пропустить уже полученные события. История читается с интервалом 350 мс, время подписки ограничено двумя минутами. Блокирующий JDBC вынесен на boundedElastic.

## Надёжность

- Order Service проверяет цену и доступный остаток. Заказ двух единиц продукта 1 стоит 251,00. Остаток в этой версии служит для проверки количества, резервирование не моделируется.
- Запись заказа и запись в outbox создаются одной транзакцией. Публикатор дожидается подтверждения RabbitMQ. При сбое запись остаётся для повторной отправки. Сообщение содержит orderId и address. X-Request-ID передаётся в HTTP и в заголовке AMQP.
- Delivery Service вставляет доставку с первичным ключом order_id через ON CONFLICT DO NOTHING. Повторное событие не создаёт ещё одну доставку. Запись статуса и его истории атомарна. Переход сразу к DELIVERED возвращает 409.
- Для GET к Supplier Service таймаут соединения составляет 650 мс, чтения 1200 мс. При сетевой ошибке или 5xx выполняется одна повторная попытка через 150 мс. После трёх неудачных обращений на восемь секунд размыкается цепь. Затем разрешён один пробный запрос. Входящий POST автоматически не повторяется.
- Для ручной проверки выполните `docker compose stop supplier`, повторите POST четыре раза и сравните ответы. Выполните `docker compose start supplier`, дождитесь готовности и истечения восьми секунд, затем повторите POST. Успешный запрос вернёт 201.

## Тесты

Из каталогов gateway, orders и delivery выполните `mvn test`. Тесты проверяют передачу тела и идентификатора через шлюз, поток событий, отказ HTTP-сервиса, число повторных попыток, защиту от дублей и переходы состояний. Для проверки SQL в тесте используется H2 в режиме PostgreSQL. Полный стенд запускается через Compose.
