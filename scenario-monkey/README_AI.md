# Сценарий MONKEY-AI

Документ описывает реализацию сценария MONKEY-AI — расширение классического Monkey-тестирования с подключением пользовательских нейросетей (BYO — Bring Your Own Model). MONKEY-AI настраивает параметры случайных действий по структуре страницы, защищает от опасных кликов, генерирует фаззинг-значения и проверяет визуальные дефекты через Vision-модель.

Классический MONKEY не затронут: вся AI-логика активна только при scenarioType = MONKEY_AI.

## 1. Ключевые компоненты

**Модули:**

- core/ — сущности (RagReindexStatus, FileMeta), интерфейсы (DuringRunHook нет — он в scenario-monkey, VectorStorageRepository), EncryptionService, ScenarioType.MONKEY_AI.
- scenario-monkey/ — MonkeyScenarioEngine (расширен executeWithHook), MonkeyConfig (поля fuzzValues), MonkeyAiScenarioEngine (обёртка над базовым движком, Pre/Post-run), DuringRunHook (интерфейс).
- orchestrator/ — MonkeyAiDuringRunHook (VLM-аудит, Loop Breaker), PostRunService (VLM-валидация, VLM goal-check, LLM-сжатие шагов), RagIndexService, RagReindexService, RagTextBuilder, FileMetaService.
- ai-gateway/ — ChatService (chat, chatJson, chatVision, chatVisionJson), EmbeddingService (embedWithConfig, testConnection), SmartConfigService, ActiveModelProvider.
- reporting/ — S3JsonVectorStorage (JSON в S3), ReportService (перегрузка saveReport с pageSignature).
- api/ — AiModelController, RunController, RagReindexController.

**Поток запуска:**

```text
POST /api/v1/runs (scenarioType=MONKEY_AI)
→ JobService.createJob (SeedRunResolver при seed, comment)
→ JobWorker (username → ScenarioContext)
→ MonkeyAiScenarioEngine.execute:
Pre-run: pageSignature → RAG-поиск → LLM SmartConfig (и при seed тоже)
During-run: MonkeyScenarioEngine.executeWithHook + MonkeyAiDuringRunHook
Post-run: PostRunService (VLM validate/goal, LLM summary)
→ JobWorker → ReportService.saveReport (с pageSignature и aiSummary)
```

## 2. Термины

| Термин | Значение |
|---|---|
| Seed | Число-зерно генератора. Один Seed → одна и та же последовательность действий. |
| PageSignature | Структурный слепок страницы: title, url, counts (inputs/buttons/links/forms), до 40 interactiveTexts, до 20 fields (name/placeholder/type). |
| RAG | Поиск по сохранённым ранее задачам (по звёздочке) с учётом косинусного сходства векторов. |
| Embedding | Числовой вектор текста; получается у Embedding-модели. |
| LLM | Текстовая модель для JSON-ответов (веса, blacklist, fuzzValues, reasoning, aiSummary). |
| VLM | LLM с поддержкой изображений (скриншоты). |
| EffectiveConfig | Итоговый runtime-конфиг после Pre-run (пользовательский + изменения от AI). |
| ConfigSource | Кто отвечает за итоговый конфиг: AI_WITH_RAG / AI_ZERO_SHOT / RAG_DIRECT_MATCH / DEFAULT_SAFE / SEED_RUN. |
| FuzzValues | Пул значений для ввода в поля (граничные + «ядовитые»). |
| Visual Audit | Периодическая VLM-проверка viewport-скриншота во время прогона. |
| Loop Breaker | Выход из зацикливания: 5 неизменных шагов подряд → однократный «пинок» (Esc / close_modal / go_back / reload). |
| GoalCheck | VLM-оценка goalAchieved по финальному скриншоту и comment. |

## 3. Доступ (ai_enabled)

Правило: MONKEY-AI разрешён:

- ADMIN — всегда.
- USER — только при users.ai_enabled = true.

**Где включается:**

- admin-ui/users.html → колонка «AI-доступ» (для USER — чекбокс, для ADMIN — бейдж «Включено по умолчанию»).
- PATCH /api/v1/users/{id}/ai-enabled с телом `{"aiEnabled": true|false}`.

Для ADMIN запрос возвращает 400 (нельзя отключить).

Серверная проверка: RunController.createRun → 403 для USER без ai_enabled.

## 4. Алгоритм работы

### 4.1 Запуск по seed (SEED_RUN)

Если в конфиге передан seed (не null), параметры берутся из исходной задачи текущего пользователя (`SeedRunResolver`): URL, `request_params` с `aiOptions`, `errorScreenshots`. В `seed` подставляется запрошенное значение.

- Pre-run (PageSignature, RAG, LLM) выполняется заново, как при обычном запуске. Результат может отличаться от исходной задачи, если LLM вернёт другой конфиг или RAG найдёт другие задачи.
- configSource = SEED_RUN и если LLM ответила, и если не ответила. Ветка RAG_DIRECT_MATCH при seed отключена: конфиг чужой задачи не подставляется, используется конфиг исходной задачи. Найденные RAG-задачи попадают в ragReferenceJobIds.
- Модели из `aiOptions` исходной задачи проверяются (`MonkeyAiSeedRunPolicy`): если модели нет в реестре текущего пользователя (удалена или принадлежит другому пользователю), запуск отклоняется с `SEED_AI_MODEL_UNAVAILABLE`.
- Блок AI на UI при seed заблокирован, подсказка: «Запуск по seed: URL, шаги, скриншоты и AI-настройки берутся из исходной задачи с этим seed. Выберите тот же сценарий и введите креденшелы, если нужны.»

### 4.2 Pre-run

Выполняется всегда (и при обычном запуске, и при запуске по seed). Шаги по порядку:

1. PageSignature — отдельный браузер PlaywrightActions открывает URL, снимает collectPageSignature() (JS через page.evaluate). Браузер закрывается.
2. RAG-поиск (если aiOptions.useRag и указан embeddingModelId):
   - текст запроса = pageSignature + comment;
   - запрос вектора у Embedding-модели;
   - косинусное сходство со всеми векторами в {userId}/vectors/{modelSlug}/vectors.json;
   - фильтр по ragSimilarityThreshold;
   - top-N (3).
   - userId берётся из Job.user.id (не jobId).
3. LLM Pre-run (если smartConfigPreRun или fuzzInputs, и указан llmModelId):
   - промпт на английском, ответ — строгий JSON (response_format: json_object);
   - вход: pageSignature, comment, RAG-примеры (до 3 request_params), опасные селекторы (эвристика по DANGEROUS_KEYWORDS), текущий scenarioConfig;
   - выход: weights (сумма = 100), blacklistSelectors, fuzzValues, reasoning (на русском);
   - stripCodeFences убирает возможные обёртки ```` ```json … ``` ````.

**ConfigSource:**

- LLM ответила + RAG нашёл → AI_WITH_RAG
- LLM ответила без RAG → AI_ZERO_SHOT
- LLM не ответила, RAG нашёл → RAG_DIRECT_MATCH (берётся request_params лучшего примера)
- ничего не сработало → DEFAULT_SAFE (пользовательский scenarioConfig)

EffectiveConfig — слияние пользовательского конфига и изменений AI (с сохранением reasoning).

scenarioConfig в Job не перезаписывается (в БД остаётся пользовательский), в ScenarioResult кладётся effectiveConfig и configSource.

### 4.3 During-run

Базовый MonkeyScenarioEngine.executeWithHook(context, hook):

- цикл случайных действий — как в обычном MONKEY;
- после каждого шага вызывается hook.afterStep(stepNumber, playwright).

MonkeyAiDuringRunHook:

**VLM audit (если vlmDuringRunAudit и указан vlmModelId):**

- раз в vlmAuditStepInterval шагов;
- viewport-скриншот (takeViewportScreenshot);
- дедупликация: dHash (64-bit) + DOM-хэш; при совпадении экран пропускается;
- вызов ChatService.chatVisionJson с промптом «найди визуальные дефекты» → {isBroken, reason};
- если isBroken = true — шаг visual_audit со статусом failed, скриншот загружается в S3 (audit_N_screenshot.png);
- если false — passed; при ошибке VLM — skipped;
- лимит maxVisionAudits (по умолчанию 6).

**Loop Breaker:**

- сравнение DOM-хэш + URL между шагами;
- если 5 шагов подряд состояние не менялось — «пинок»;
- действия по порядку: escape → close_modal → go_back → reload;
- максимум 3 пинка за прогон;
- фиксируется шагом action="loop_breaker", target="escape" и т.п.

onBeforeClose — снимает финальный viewport-скриншот (final_screenshot.png в S3). Байты сохраняются для Post-run goal-check.

### 4.4 Post-run

Выполняется в MonkeyAiScenarioEngine после baseEngine.executeWithHook(...):

**VLM failure validation (если vlmFailureValidation):**

- проходит по шагам со status = failed, кроме visual_audit;
- скачивает скриншот шага, спрашивает VLM «что не так визуально?»;
- добавляет `[VLM] <reason>` в errors шага.

**VLM goal-check (если vlmGoalCheck и comment не пуст):**

- берёт finalScreenshotBytes из hook;
- VLM-ответ: {goalAchieved, reason};
- goalAchieved из ответа заменяет базовое значение (errorCount == 0).

**LLM aiSummary (если reproducibleReportPostRun):**

- вход: failed-шаги + последние 10 шагов, comment, configSource;
- ответ: JSON `{"summary": "<русский текст>"}` → aiSummary.

Итог собирается в ScenarioResult (с aiSummary, configSource, ragReferenceJobIds, effectiveConfig, pageSignature, steps).

## 5. Конфигурация MONKEY-AI

JSON scenarioConfig содержит все поля обычного MonkeyConfig + блок aiOptions.

### 5.1 Поля aiOptions

| Поле | Тип | По умолчанию | Описание |
|---|---|---|---|
| useRag | boolean | false | Включить RAG-поиск похожих тестов в Pre-run. |
| ragSimilarityThreshold | double 0.0–1.0 | 0.8 | Порог косинусного сходства (выше — строже). |
| smartConfigPreRun | boolean | false | LLM анализирует страницу и меняет weights + blacklistSelectors. |
| fuzzInputs | boolean | false | LLM генерирует fuzzValues для полей ввода. |
| reproducibleReportPostRun | boolean | false | LLM пишет aiSummary после прогона. |
| vlmDuringRunAudit | boolean | false | Периодический VLM-аудит во время прогона. |
| vlmAuditStepInterval | int 5–50 | 15 | Каждые N шагов делать аудит. |
| vlmFailureValidation | boolean | false | VLM объясняет failed шаги по скриншоту. |
| vlmGoalCheck | boolean | false | VLM оценивает goalAchieved по финальному скриншоту + comment. |
| embeddingModelId | UUID | null | Модель для RAG-поиска. |
| llmModelId | UUID | null | Модель для текстовых задач (Pre/Post). |
| vlmModelId | UUID | null | Модель для изображений (During/Post VLM). |

### 5.2 Поля обычного Monkey (в MONKEY-AI — базовые/резервные)

seed, totalActions, maxDurationSeconds, throttleMs, elementTimeoutMs, navigationTimeoutMs, clickWeight, typeWeight, scrollWeight, keyboardWeight, doubleClickWeight, navigationWeight, stayOnDomain, blacklistSelectors, stopOnFailure.

### 5.3 Дополнительные поля (runtime)

| Поле | Появляется | Описание |
|---|---|---|
| fuzzValues | после LLM Pre-run | { "поле": ["значение1", "значение2"] }. При type движок берёт случайное значение из всех пулов. |
| reasoning | после LLM Pre-run | 1–3 предложения на русском — почему LLM выбрала такие веса. |

### 5.4 Моделирование весов

LLM возвращает веса в сумме 100. effectiveConfig может отличаться от пользовательского scenarioConfig — это нормально: scenarioConfig = что ввёл пользователь, effectiveConfig = с чем реально запускался тест.

### 5.5 Валидация на клиенте (UI)

- ragSimilarityThreshold: min=0, max=1, step=0.05 (HTML-атрибуты; JS пока не валидирует строго).
- vlmAuditStepInterval: min=5, max=50.

## 6. База данных и миграции

| Миграция | Что добавляет |
|---|---|
| V5 | saved_jobs (для RAG), comment у jobs/users/api_keys. |
| V6 | jobs.seed (BIGINT). |
| V7 | ai_models (реестр моделей), user_active_ai_model (изначально 1 слот). |
| V8 | ai_models.dimension → nullable. |
| V9 | users.ai_enabled; user_active_ai_model — 3 слота (embedding_model_id, llm_model_id, vlm_model_id). |
| V10 | reports.page_signature (JSONB), files, rag_reindex_status. |
| V11 | Отказ от pgvector (не используется) — не создаётся. |

### Ключевые поля

- users.ai_enabled — флаг доступа к MONKEY-AI (ADMIN игнорирует).
- user_active_ai_model — per-user выбор моделей: embedding_model_id, llm_model_id, vlm_model_id.
- ai_models — реестр пользовательских моделей (slug, name, base_url, model_name, dimension, requires_prefix, api_key — шифруется AES-256-GCM через EncryptionService).
- rag_reindex_status — статус фоновой переиндексации (user_id, status, model_slug, processed, total, error, started_at, finished_at).
- files — метаданные файлов в S3: user_id, file_type (VECTORS_JSON), model_slug, s3_path, size_bytes, created_at.

## 7. RAG-хранилище (JSON в S3)

Где лежат векторы: S3-объект {userId}/vectors/{modelSlug}/vectors.json.

**Формат:**

```json
[
  {
    "jobId": "uuid",
    "embedding": [0.123, -0.456, ...],
    "textSummary": "URL: ...\nComment: ...\nPage: ...\n...",
    "createdAt": "2026-12-21T11:00:00Z"
  }
]
```

**Когда создаётся/обновляется:**

- при постановке «звёздочки» → RagIndexService.indexSavedJob → создать вектор → дописать в файл;
- при снятии «звёздочки» → RagIndexService.deleteVector → удалить запись;
- при удалении задачи, которая была в избранном → удалить запись.

**Метаданные в files:**

`file_type = VECTORS_JSON, model_slug = <slug активной Embedding-модели>, s3_path = <userId>/vectors/<slug>/vectors.json`.

Обновляется через FileMetaService.replace(...) (отдельный @Transactional-сервис — derived delete в Spring Data JPA требует транзакции).

**Текст для вектора (RagTextBuilder):**

```text
URL: <scheme>://<host><path без query>
Comment: <jobs.comment>
Page: <pageSignature.title> | inputs=N, buttons=N, links=N, forms=N
Interactive: <до 40 текстов>
Errors: <агрегированные ошибки шагов>
Last steps: <последние 5 шагов>
Config: <request_params>
```

## 8. Переиндексация RAG

Когда нужна: при смене Embedding-модели (старые векторы несовместимы с новой моделью).

Как запустить: Профиль → кнопка «Пересчитать векторы RAG».

**API:**

- POST /api/v1/rag/reindex → 202 (запущено) или 409 (уже RUNNING).
- GET /api/v1/rag/reindex/status → JSON: { status, modelSlug, processed, total, error, startedAt, finishedAt } или {status: "IDLE"}, если ничего не запускалось.

**Логика (async):**

1. RagReindexService.start(username) создаёт/обновляет rag_reindex_status со статусом RUNNING, запускает CompletableFuture.
2. doReindex проходит по всем saved_jobs пользователя:
   - RagTextBuilder.build(job, report) → текст;
   - EmbeddingService.embedWithConfig(cfg, texts, PASSAGE) → вектор;
   - накапливает VectorRecord.
3. Сохраняет все векторы одним storage.saveAll(...).
4. Вариант A: удаляет старые файлы других моделей (storage.deleteAll(userId, oldSlug)), обновляет files на текущую модель.
5. status = COMPLETED.

Блокировка запуска сценария: пока rag_reindex_status.status = RUNNING, POST /api/v1/runs → 409 Conflict («Идёт переиндексация RAG. Запуск теста временно недоступен.»).

Идемпотентность: повторный POST при RUNNING → 409 «Переиндексация уже выполняется».

UI-поллинг: pollReindex() в profile.js дергает /status каждые 2 сек; лимит — 15 неудачных попыток подряд (защита от бесконечного цикла при 500).

## 9. Артефакты

| Артефакт | Где | Когда |
|---|---|---|
| audit_N_screenshot.png | S3 {jobId}/audit_N_screenshot.png | VLM-аудит во время прогона нашёл визуальный дефект |
| final_screenshot.png | S3 {jobId}/final_screenshot.png | onBeforeClose (конец during-run) |
| step_N_screenshot.png | S3 {jobId}/step_N_screenshot.png | failed-шаг с JS-ошибкой |
| report.html | S3 {jobId}/report.html | HTML-отчёт (генерируется в JobWorker) |
| {userId}/vectors/{slug}/vectors.json | S3 | RAG-база пользователя |
| reports.page_signature | Postgres, JSONB | всегда для MONKEY-AI (может быть null, если сбор не удался) |
| reports.steps | Postgres, JSONB | шаги с inputValue, screenshotUrl |
| reports.summary | Postgres, JSONB | configSource, ragReferenceJobIds, effectiveConfig, aiSummary, pageSignature |
| rag_reindex_status | Postgres | статус переиндексации (1 строка на user) |
| files | Postgres | метаданные S3-файлов (VECTORS_JSON) |

## 10. Проверки на VPS (Bash)

### 10.1 Старт приложения

```bash
cd /opt/web-evaluator
docker compose logs app --tail=60 | grep -E "Started WebEvaluator|ERROR|ConflictingBean"
```

Ожидается Started WebEvaluatorApplication и никаких ConflictingBean (иначе — два бина monkey_aiScenarioEngine).

### 10.2 Логи выполнения MONKEY-AI

```bash
docker compose logs app --tail=300 | grep -E "MONKEY_AI|VLM audit|Loop breaker|Post-run|goal-check|LLM pre-run|Reindex"
```

**Ожидаемые строки:**

- MONKEY_AI: pageSignature collected (N chars)
- MONKEY_AI: RAG found N matches (threshold=..., userId=...)
- LLM pre-run plan: weights=..., blacklist=..., fuzz fields=..., reasoning=...
- VLM audit at step N: isBroken=..., reason=...
- Loop breaker #N at step M (action=escape)
- Post-run VLM validation step N: ...
- Post-run VLM goal-check: goalAchieved=..., reason=...
- Post-run LLM summary: ...
- Reindex COMPLETED: user=..., model=..., records=N

### 10.3 Проверки БД

```bash
# Доступ к AI (флаг у пользователя)
docker compose exec db psql -U postgres -d web_evaluator -c \
"SELECT username, role, ai_enabled FROM users;"

# Реестр моделей (у каждого пользователя свои)
docker compose exec db psql -U postgres -d web_evaluator -c \
"SELECT owner_id, slug, name, model_name, dimension, base_url FROM ai_models ORDER BY created_at DESC;"

# Выбор моделей per-user
docker compose exec db psql -U postgres -d web_evaluator -c \
"SELECT user_id, embedding_model_id, llm_model_id, vlm_model_id FROM user_active_ai_model;"

# Сохранённые задачи (RAG-примеры)
docker compose exec db psql -U postgres -d web_evaluator -c \
"SELECT id, job_id, saved_at FROM saved_jobs;"

# Векторные файлы (метаданные в Postgres)
docker compose exec db psql -U postgres -d web_evaluator -c \
"SELECT user_id, file_type, model_slug, s3_path FROM files;"

# Статус переиндексации
docker compose exec db psql -U postgres -d web_evaluator -c \
"SELECT user_id, status, model_slug, processed, total, error FROM rag_reindex_status;"

# Ключевые поля отчёта (configSource, aiSummary, pageSignature, effectiveConfig)
docker compose exec db psql -U postgres -d web_evaluator -c \
"SELECT summary::jsonb->>'configSource' AS src,
summary::jsonb->>'aiSummary' AS ai_summary,
summary::jsonb->'ragReferenceJobIds' AS rag_ids,
page_signature IS NOT NULL AS has_sig
FROM reports ORDER BY created_at DESC LIMIT 3;"

# inputValue в шагах
docker compose exec db psql -U postgres -d web_evaluator -c \
"SELECT jsonb_array_elements(steps::jsonb)->>'action' AS act,
jsonb_array_elements(steps::jsonb)->>'inputValue' AS val
FROM reports ORDER BY created_at DESC LIMIT 1;"

# visual_audit шаги
docker compose exec db psql -U postgres -d web_evaluator -c \
"SELECT jsonb_array_elements(steps::jsonb)->>'action' AS act
FROM reports ORDER BY created_at DESC LIMIT 1;" | grep visual_audit

# loop_breaker шаги
docker compose exec db psql -U postgres -d web_evaluator -c \
"SELECT jsonb_array_elements(steps::jsonb)->>'action' AS act
FROM reports ORDER BY created_at DESC LIMIT 1;" | grep loop_breaker
```

### 10.4 Проверка S3-объектов

```bash
# Presigned URL на vectors.json (через API-эндпоинт не предусмотрен; проверьте через консоль бакета)
# Или в логах / файловой структуре:
docker compose exec db psql -U postgres -d web_evaluator -c \
"SELECT s3_path FROM files WHERE file_type = 'VECTORS_JSON';"
```

В S3-консоли откройте {userId}/vectors/{modelSlug}/vectors.json — там JSON-массив с jobId, embedding, textSummary.

### 10.5 Проверка healthcheck

```bash
curl -s http://localhost:8080/actuator/health
```

Ожидается {"status":"UP"}.

## 11. Проверки в браузере (F12)

### 11.1 Network — запуск MONKEY-AI

POST /api/v1/runs — payload:

```json
{
  "url": "https://example.com",
  "scenarioType": "MONKEY_AI",
  "scenarioConfig": "{\"seed\":null,\"aiOptions\":{...},\"clickWeight\":40,...}",
  "comment": "текст",
  "credential": null
}
```

Статус 202 + `{"jobId": "...", "status": "PENDING"}`.

Если rag_reindex_status = RUNNING → 409.

### 11.2 Network — модели

- POST /api/v1/ai-models/{id}/test?mode=EMBEDDING → {ok:true, dimension:N}.
- POST /api/v1/ai-models/{id}/test?mode=CHAT → {ok:true}.
- POST /api/v1/ai-models/{id}/test?mode=VISION → {ok:true}.
- GET /api/v1/ai-models/user-selection → {embeddingModelId, llmModelId, vlmModelId}.
- PUT /api/v1/ai-models/user-selection (JSON с тремя id) → 200.

### 11.3 Network — переиндексация RAG

- POST /api/v1/rag/reindex → 202 или 409.
- GET /api/v1/rag/reindex/status → JSON со status/processed/total/error.

### 11.4 Console

```javascript
window.wev.getCurrentUser()
window.wev.api.getUserAiSelection()
window.wev.api.getRagReindexStatus()
window.wev.api.listAiModels()
```

### 11.5 Проверка UI

run.html при выборе MONKEY-AI:

- появляется блок #monkey-ai-block;
- в 3 селектах — все модели пользователя;
- при seed != null все AI/RAG-опции disabled + плашка seed-lock-msg;
- при пустом comment чекбокс vlmGoalCheck disabled;
- при пустом реестре моделей — селекты disabled, плашка «В реестре нет моделей…».

profile.html:

- кнопка «Пересчитать векторы RAG»;
- статус (Индексация: X / Y… → Готово. Обработано: N);
- при RUNNING кнопка disabled.

job.html:

- блок AI-конфигурация: бейдж configSource (зелёный для `AI_*/RAG_*`, жёлтый для SEED_REPLAY/DEFAULT_SAFE), список ragReferenceJobIds (ссылки на задачи), effectiveConfig (JSON в `<pre>`), aiSummary (текст);
- в шагах: visual_audit → VLM OK (зелёный) для passed, VLM / UI-баг (фиолетовый) для failed + причина; loop_breaker → Loop Breaker (жёлтый);
- под type-шагом — `input: <значение>`.

### 11.6 Проверка запуска по Seed

Запустите MONKEY-AI с `"seed": <число>` в конфиге:

- в логах: MONKEY_AI: seed present (N), Pre-run skipped (SEED_REPLAY);
- в отчёте configSource = SEED_REPLAY;
- AI/RAG-поля (ragReferenceJobIds, effectiveConfig) — пустые / соответствуют исходному конфигу.

## 12. Известные нюансы и уроки

- Jackson + Hibernate proxy. RagReindexStatus.user (LAZY) нельзя отдавать в JSON как есть — InvalidDefinitionException: No serializer found for ByteBuddyInterceptor. Решение: @JsonIgnore на поле user (в entity) или возвращать DTO.
- @MapsId. При создании RagReindexStatus не задавайте userId в builder'е (иначе Hibernate пытается merge и падает). Если строка уже есть — обновляйте поля in-place, не создавайте новый объект.
- Транзакции и derived delete. fileRepository.deleteByUser_IdAndFileTypeAndModelSlug требует @Transactional. Поэтому работа с files вынесена в FileMetaService (а RagIndexService вызывает его уже без транзакции).
- userId, не jobId. В findSimilarJobs нужно передавать именно userId (получается из Job.user.id), иначе S3-load идёт по несуществующему пути.
- Циклическая зависимость. PostRunService лежит в orchestrator (не в ai-gateway), потому что ai-gateway не зависит от scenario-monkey (там MonkeyScenarioStep).
- stripCodeFences. Claude возвращает JSON в markdown-обёртке ```` ```json … ``` ````. Без очистки objectMapper.readTree падает. Чистим в SmartConfigService и PostRunService.
- Не валидировать типы моделей. Пользователь сам выбирает, какая модель Embedding/LLM/VLM. Валидность — его ответственность.
- vlmFailureValidation пропускает visual_audit-шаги (они и так проверены VLM, дублировать не нужно).
- fuzzInputs без smartConfigPreRun. LLM вернёт пустые weights/blacklist (промпт это учитывает), но fuzzValues всё равно будут.
- aiOptions в request_params. Он сохраняется в Job.requestParams, но effectiveConfig (с весами, blacklist и fuzzValues) — только в Summary. scenarioConfig не перезаписывается.
- seed как строка. В JSON-ответах API seed приходит строкой, чтобы избежать потери точности в JS (64-битные long'и).
- vlmAuditStepInterval и maxVisionAudits. В aiOptions есть vlmAuditStepInterval (5–50), а maxVisionAudits зашит как дефолт 6 в MonkeyAiDuringRunHook (в UI поля пока нет).
- audit_N_screenshot.png — только для failed-аудита (passed скриншот не загружается в S3, экономия).

## 13. Бэклог (что можно улучшить)

Обязательные доработки по итогам тестирования:

- Проверка vlmFailureValidation на реальной JS-ошибке (в последних прогонах failed-шагов обычного Monkey не было — не тестировалась).
- Проверка SEED_REPLAY (AI/RAG должны отключаться — не тестировалось в явном виде).
- Клиентская валидация: ragSimilarityThreshold (0.0–1.0, шаг 0.05) и vlmAuditStepInterval (5–50) — сейчас только HTML-атрибуты, JS не проверяет. Можно ввести 999 и отправить.
- maxVisionAudits в UI — параметр в коде есть, поля на форме нет (всегда 6). Вынести в aiOptions и в UI.

Тесты и документация:

- Юнит/интеграционные тесты для RagIndexService, RagReindexService, SmartConfigService, PostRunService, MonkeyAiScenarioEngine, MonkeyAiDuringRunHook, RagTextBuilder — сейчас их нет.
- Обновить MONKEY-AI Руководство пользователя: убрать упоминание «типизации моделей» (EMBEDDING / LLM / VLM как отдельные «типы», с «галочкой Поддерживает изображения»). По факту типов нет — есть 3 селекта с полным списком моделей.
- Обновить ТЗ (раздел 3.1 про типизацию — отменить).

Удобство и масштабирование:

- loop_breaker / visual_audit stepNumber (step*100+1/2) — выглядят странно в таблице шагов; можно дать им отрицательные номера или отдельную колонку «признак».
- inputValue в S3-отчёте (HTML) — в JSON-шагах отчёта в БД есть и показывается в job.html; в S3-отчёте (report.html) его нет.
- Parquet вместо JSON — при росте объёма векторов (тысячи задач) JSON-файл на пользователя станет тяжёлым для чтения/записи. Миграция на Parquet/Arrow — когда files будет >1000 записей.
- Гибридный RAG-поиск: сейчас при RAG_DIRECT_MATCH берётся только лучший пример; при AI_WITH_RAG — до 3 примеров. Можно добавить early-exit при высоком score (>0.95) — не вызывать LLM лишний раз.
- Повторное использование reasoning — сейчас показывается в effectiveConfig, но не отображается в job.html отдельным блоком (только внутри JSON effectiveConfig).
- vlmGoalCheck — при каждом прогоне с comment тратятся токены VLM; можно кэшировать по (jobId, comment)? Не критично, оставить как есть.
- Ограничение размера pageSignature.interactiveTexts (40) — можно увеличить до 80–100 без сильного роста промпта.
- Отдельный loop_breaker в отчёт — сейчас шаги с action loop_breaker показываются в общей таблице; можно сворачивать или выносить в отдельный блок.
- Перезапуск задач, сбойнувших при AI — сейчас при ошибке LLM/RAG configSource откатывается к DEFAULT_SAFE; полезно показывать в отчёте плашку «AI не сработала: <причина>».
- Кэширование pageSignature между прогонами одного URL (если страница не меняется) — экономит время Pre-run (~1–2 сек).

## 14. Сборка

```bash
./gradlew :scenario-monkey:test
./gradlew clean build
```

Имя файла: MONKEY-AI_README.md (или README-MONKEY-AI.md в scenario-monkey/). Если предпочитаете — вставьте содержимое в scenario-monkey/README.md вместе с обычным MONKEY, но лучше отдельным файлом рядом (чтобы не раздувать основной документ).
