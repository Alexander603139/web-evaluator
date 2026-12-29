# Модуль ai-pipeline

Модуль `ai-pipeline` — это обобщённый AI-пайплайн для сценариев, который не привязан к конкретному типу сценария (например, `MONKEY_AI`). Он выделен в отдельный модуль в рамках рефакторинга (`refactor: move monkey_ai pipeline to ai-pipeline module`). По сути, это «скелет» AI-прогона, который конкретный сценарий наполняет своей спецификой через порты.

## 📦 Состав модуля

```text
ai-pipeline/
├── build.gradle
└── src/main/java/com/webevaluator/aipipeline/
    ├── port/
    │   ├── AiScenarioBackend.java
    │   ├── JobDataPort.java
    │   ├── RagSearchPort.java
    │   └── StepDescriber.java
    └── service/
        ├── AiScenarioPipeline.java
        └── PostRunService.java
```

## 🔌 Порты (port/) — контракты, которые реализует сценарий

### `AiScenarioBackend`

Главный интерфейс, который должен реализовать конкретный сценарий (например, `MonkeyAiBackend` в `scenario-monkey`). Содержит:

- `record BaseRun(ScenarioResult result, byte[] finalScreenshot)` — результат базового прогона + финальный скриншот.
- `StepDescriber stepDescriber()` — «объяснятель» шагов для данного сценария.
- `BaseRun runBase(ScenarioContext context, JsonNode aiOpts, AiModelConfig duringRunVlm, boolean withHook)` — базовый прогон; `withHook=false` означает прогон без пользователя, а `duringRunVlm=null` отключает VLM-аудит во время прогона.
- `String mergeConfig(JsonNode origCfg, EffectiveConfig ec, boolean smartPre, boolean fuzzInputs)` — вписать рекомендации LLM-плана в конфиг сценария.
- `List applyFailureReasons(List steps, List reasons)` — дописать VLM-причины в шаги; шаги, которые сценарий не умеет менять, возвращаются без изменений.

### `JobDataPort`

Доступ к данным задачи (без привязки к репозиториям):

- `Optional findUserId(UUID jobId)`
- `Optional findComment(UUID jobId)`
- `Optional findRequestParams(UUID jobId)`

### `RagSearchPort`

Поиск похожих задач для RAG:

- `record RagMatch(UUID jobId, double score)`
- `List findSimilarJobs(AiModelConfig embeddingConfig, UUID userId, String modelSlug, String queryText, double threshold, int topN)`

### `StepDescriber`

Извлечение человекочитаемых описаний шага для промптов LLM/VLM:

- `String action(ScenarioStep step)`
- `String target(ScenarioStep step)`

## ⚙️ Сервисы (service/)

### `AiScenarioPipeline` — оркестратор всего AI-прогона

Центральный `@Service`, который выполняет полный цикл: `pre-run` → `during-run` → `post-run`. Внедряет `AiModelService`, `SmartConfigService`, `RagSearchPort`, `JobDataPort`, `PostRunService`, `CredentialApplier`, `ObjectMapper`.

**Ключевые этапы метода `execute(ScenarioContext context, AiScenarioBackend backend)`:**

1. **Парсинг конфига** — из `context.getScenarioConfig()` извлекаются `aiOptions` (`useRag`, `ragSimilarityThreshold`, `smartConfigPreRun`, `fuzzInputs`, ID моделей и флаги VLM-проверок).
2. **Сбор `pageSignature`** — открывается отдельный браузер (`PlaywrightActions`), применяются креды (заголовки + form-login при необходимости), собирается подпись страницы.
3. **RAG-поиск** — если `useRag` и задана embedding-модель, ищутся похожие задачи (top-3, порог по умолчанию 0.8); запрос строится из `pageSignature` + комментария пользователя.
4. **LLM Pre-run** — если `smartPre` или `fuzzInputs`, вызывается `smartConfigService.plan(...)`, который получает подпись страницы, комментарий, RAG-примеры и «опасные тексты» (кнопки с ключевыми словами вроде `logout`, `delete`, `pay`, `отправить`).
5. **Сборка `effectiveConfig` и `configSource`** — возможны варианты: `SEED_RUN`, `AI_WITH_RAG`, `AI_ZERO_SHOT`, `RAG_DIRECT_MATCH`, `DEFAULT_SAFE`. Для seed-запуска чужой конфиг не подменяется.
6. **During-run** — вызывается `backend.runBase(...)` с `duringRunVlm` (если включён `vlmDuringRunAudit`).
7. **Post-run** — опционально:
    - `vlmFailureValidation` — VLM объясняет причины падений шагов (`validateFailedSteps`), затем `backend.applyFailureReasons`.
    - `vlmGoalCheck` — VLM оценивает достижение цели по финальному скриншоту (`checkGoal`).
    - `reproducibleReportPostRun` — LLM сжимает шаги в краткое резюме (`compressToSummary`).
8. **Возврат `ScenarioResult`** — с полями `totalSteps`, `errorCount`, `goalAchieved`, `seed`, `steps`, `pageSignature`, `configSource`, `ragReferenceJobIds`, `effectiveConfig`, `aiSummary`.

**Вспомогательные методы:** `resolveDuringRunVlm` (проверяет флаг `vlmDuringRunAudit` и наличие `vlmModelId`), `buildQueryText`, `extractDangerousTexts` (по `interactiveTexts` из `pageSignature`), `loadRagExamples` (достаёт `requestParams` из найденных задач), `loadBestMatchConfig`.

### `PostRunService` — VLM/LLM-проверки после прогона

`@Service`, работающий с `ChatService` (из `ai-gateway`) и `ObjectMapper`. Содержит:

- `record GoalCheckResult(boolean goalAchieved, String reason)` и `record StepFailureReason(int index, String reason)`.

**Методы:**

- `validateFailedSteps(vlmConfig, steps, describer)` — для каждого `failed`-шага (кроме `visual_audit`) скачивает скриншот и просит VLM объяснить визуальную проблему; возвращает список причин, не меняя сами шаги.
- `checkGoal(vlmConfig, finalScreenshot, comment)` — по финальному скриншоту и комментарию-цели спрашивает VLM, достигнута ли цель; возвращает JSON `{goalAchieved, reason}`.
- `compressToSummary(llmConfig, steps, comment, configSource, describer)` — формирует промпт с `failed`-шагами и последними 10 шагами, просит LLM вернуть краткое резюме (1–3 предложения на русском) в JSON `{summary}`.

**Вспомогательные:** `formatStep`, `buildValidationPrompt`, `download` (HTTP-загрузка скриншота), `stripFences` (удаление markdown-обёрток).

## 🧩 Зависимости

Согласно `build.gradle`, модуль использует:

- `api project(':core')` — доменные `ScenarioContext`, `ScenarioResult`, `ScenarioStep`.
- `api project(':ai-gateway')` — `AiModelConfig`, `EffectiveConfig`, `AiModelService`, `SmartConfigService`, `ChatService`.
- `api project(':ui-actions')` — `PlaywrightActions`, `CredentialApplier`.
- `implementation project(':credentials')` — `CredentialType`.
- Spring Boot starter, Jackson, Lombok (`compile-only` + annotation processor).

**Тесты:** JUnit 5, AssertJ, Mockito.

## 🔗 Место в архитектуре

`ai-pipeline` — это общий слой AI-логики, который переиспользуется сценариями. Согласно `PROJECT_STRUCTURE.md`, конкретная реализация находится в `scenario-monkey`: `MonkeyAiBackend` реализует `AiScenarioBackend`, а `MonkeyAiScenarioEngine` (бин `monkey_aiScenarioEngine` для `ScenarioType.MONKEY_AI`) инициирует вызов `AiScenarioPipeline.execute(...)`. Также в `orchestrator` есть адаптеры `RagSearchAdapter` и `JobDataAdapter`, реализующие порты `RagSearchPort` и `JobDataPort`.

Таким образом, модуль отделяет инвариантный AI-процесс (RAG, pre-run планирование, during-run аудит, post-run VLM/LLM-проверки) от специфики конкретного сценария, которая подключается через порты.
