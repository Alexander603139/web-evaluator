# Модуль ai-gateway

Модуль `ai-gateway` — это слой интеграции с AI-провайдерами. Он инкапсулирует работу с чат-моделями (LLM/VLM), эмбеддингами, управление реестром AI-моделей пользователя и выбор активных моделей, а также «умное» планирование конфигурации monkey-тестирования через LLM. Модуль не привязан к конкретному сценарию и используется как `ai-pipeline`, так и `api`/`orchestrator`.

## 📦 Состав модуля

```text
ai-gateway/
├── build.gradle
└── src/main/java/com/webevaluator/ai/gateway/
    ├── AiGatewayConfig.java
    ├── exception/
    │   └── EmbeddingException.java
    ├── model/
    │   ├── AiModelConfig.java
    │   ├── EffectiveConfig.java
    │   ├── NewAiModel.java
    │   └── TextKind.java
    └── service/
        ├── ActiveModelProvider.java
        ├── AiModelService.java
        ├── ChatService.java
        ├── EmbeddingService.java
        └── SmartConfigService.java
```

## ⚙️ Конфигурация и исключения

### `AiGatewayConfig`

`@Configuration` с `@ComponentScan` по пакету `com.webevaluator.ai.gateway`, поднимает все сервисы модуля.

### `EmbeddingException`

`RuntimeException` с двумя конструкторами (сообщение и сообщение + причина), используется как единое исключение для ошибок AI-провайдеров.

## 🧱 Модели (model/)

| Класс | Тип | Назначение |
|---|---|---|
| `AiModelConfig` | `record` | Конфиг модели для вызовов: `slug`, `baseUrl`, `modelName`, `dimension`, `requiresPrefix`, `apiKey` (расшифрованный). |
| `NewAiModel` | `record` | DTO для создания модели: `slug`, `name`, `baseUrl`, `modelName`, `dimension`, `requiresPrefix`, `apiKey` (открытый). |
| `EffectiveConfig` | `record` | Результат LLM-планирования для monkey-теста: `weights` (веса действий), `blacklistSelectors`, `fuzzValues`, `reasoning`; вложенный `Weights` содержит `clickWeight`, `typeWeight`, `scrollWeight`, `keyboardWeight`, `doubleClickWeight`, `navigationWeight`. |
| `TextKind` | `enum` | Тип текста для эмбеддинга: `PASSAGE("passage")` и `QUERY("query")`; метод `prefix()` возвращает префикс для моделей с `requiresPrefix`. |

## 🔌 Сервисы (service/)

### `ActiveModelProvider` — доступ к активной модели пользователя

`@Service`, внедряет `AiModelService` и `EncryptionService`. Метод `getActiveModelConfig(String username)` берёт активную embedding-модель пользователя, расшифровывает `apiKey` и возвращает `AiModelConfig`. Если активная модель не выбрана — бросает `EmbeddingException` с сообщением «Не выбрана активная AI-модель. Выберите её в разделе «Профиль»».

### `AiModelService` — реестр AI-моделей пользователя

`@Service` с `@Transactional`, работает с `AiModelRepository`, `UserActiveAiModelRepository`, `UserRepository` и `EncryptionService`. Основные операции:

- `listModels(username)` — список моделей владельца, сортировка по `createdAt`.
- `addModel(username, NewAiModel)` — проверка уникальности `slug` в рамках владельца, шифрование `apiKey` через `EncryptionService`, сохранение.
- `deleteModel(username, id)` — удаление только своей модели (`findOwnedModel`).
- `getActiveModel(username)` — возвращает `Optional<AiModel>` активной embedding-модели.
- `getDecryptedConfig(username, id)` — `AiModelConfig` с расшифрованным ключом.
- `getUserSelection(username)` / `setUserSelection(username, embeddingId, llmId, vlmId)` — чтение и установка выбранных моделей для embedding, LLM и VLM.
- `setActiveModel(username, id)` — установка активной embedding-модели.

### `ChatService` — вызов чат-моделей (LLM и VLM)

`@Service` на `RestClient`. Методы:

- `chat(config, userPrompt)` — обычный текстовый чат.
- `chatVision(config, userPrompt, imageBytes)` — мультимодальный чат: текст + изображение в `data:image/png;base64,...` (без JSON-режима).
- `chatVisionJson(...)` — то же, но с `response_format: json_object`.
- `chatJson(config, systemPrompt, userPrompt)` — чат с системным промптом и принудительным JSON-ответом; используется в `SmartConfigService`.
- `testChat(config)` / `testVision(config)` — проверки соединения (vision отправляет PNG 1×1).

**Внутренний `callChat`** формирует тело `{model, messages, response_format?}`, шлёт `POST` на `baseUrl + "/chat/completions"` с `Authorization: Bearer <apiKey>`, разбирает `choices[0].message.content`. Ошибки HTTP оборачиваются в `EmbeddingException` с кодом статуса; сетевые ошибки — в `EmbeddingException` «Сеть недоступна для модели …».

### `EmbeddingService` — получение эмбеддингов

`@Service` с пулом потоков `MAX_CONCURRENCY = 3`, `MAX_RETRIES = 3`, `BASE_DELAY_MS = 1000`. Основные методы:

- `embed(username, texts, kind)` — берёт активную модель через `ActiveModelProvider` и вызывает `embedWithConfig`.
- `embedWithConfig(config, texts, kind)` — проверяет тексты на пустоту, при `requiresPrefix` добавляет `kind.prefix() + ": "` к каждому тексту, параллельно (`CompletableFuture` в фиксированном пуле) запрашивает эмбеддинги с retry.
- `testConnection(baseUrl, modelName, apiKey)` — создаёт временный конфиг с `dimension = null` и возвращает длину полученного вектора.

`requestWithRetry` повторяет запрос при HTTP 429 или 5xx с экспоненциальной задержкой `BASE_DELAY_MS << attempt`; при исчерпании попыток или неретраебельном статусе бросает `EmbeddingException`. `requestOnce` шлёт `POST` на `baseUrl + "/embeddings"`, разбирает `data[0].embedding` и проверяет размерность, если `dimension` задана в реестре. `@PreDestroy` останавливает пул потоков.

### `SmartConfigService` — LLM-планирование конфигурации monkey-теста

`@Service` с `@Slf4j`, внедряет `ChatService` и `ObjectMapper`. Метод `plan(...)` принимает:

- `llmConfig`, `pageSignature`, `comment`, `ragExamples`, `dangerousTexts`, `currentConfig`, `wantWeights`, `wantFuzz`.

Формирует `userPrompt` и вызывает `chatService.chatJson(llmConfig, SYSTEM_PROMPT, userPrompt)`. Системный промпт требует вернуть только JSON со схемой `weights` / `blacklistSelectors` / `fuzzValues` / `reasoning`; сумма шести весов должна быть 100; `blacklistSelectors` — CSS-селекторы опасных контролов (`logout`, `delete`, `pay`, `reset` и т.п., но не общие теги `a`/`button`); `fuzzValues` — 1–3 значения на поле, включая edge-cases и malicious-строки; `reasoning` — 1–3 предложения на русском.

Ответ очищается от markdown-обёрток `stripCodeFences`, парсится в `EffectiveConfig`. При ошибке парсинга бросается `EmbeddingException("Не удалось распарсить JSON от LLM: …")`. В лог пишутся веса, количество blacklist/fuzz-полей и `reasoning`.

## 🧩 Зависимости

Согласно `build.gradle`:

- `api project(':core')` — доменные `AiModel`, `User`, `UserActiveAiModel`, репозитории, `EncryptionService`.
- `implementation project(':auth')` — `UserRepository`.
- `spring-boot-starter-web`, `spring-boot-starter-data-jpa`, `jackson-databind`.
- Lombok (`compileOnly` + `annotationProcessor`).

**Тесты:** JUnit 5, AssertJ (через корневую сборку).

## 🔗 Место в архитектуре

`ai-gateway` — это нижний слой AI-инфраструктуры. На него опираются:

- **`ai-pipeline`** — использует `AiModelService`, `SmartConfigService`, `ChatService` для pre-run планирования, during-run VLM-аудита и post-run проверок.
- **`api`** — контроллер `AiModelController` для управления реестром моделей и выбора активных моделей.
- **`orchestrator`** — через `ai-pipeline` и адаптеры RAG.

Модуль не содержит бизнес-логики сценариев: он отвечает только за унифицированный доступ к AI-провайдерам (чат, vision, эмбеддинги), хранение и шифрование ключей, выбор активных моделей и LLM-планирование конфигурации monkey-теста.
