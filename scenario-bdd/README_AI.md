# Сценарий BDD-AI (`scenario-bdd`, режим `BDD_AI`)

Модуль выполняет Gherkin-сценарий с AI-усилением: парсит Gherkin в AST*, разворачивает
`Background` и `Scenario Outline + Examples`, разрешает шаги через `bdd-steps.json`
(legacy BDD), `step_definitions_registry` (кэш AI-планов) или LLM-генерацию
JSON-плана. Использует общий AI-пайплайн (`ai-pipeline`): RAG, pageSignature,
VLM-аудит во время прогона (через хук), post-run VLM/LLM-проверки.

\* — AST (Abstract Syntax Tree) — это дерево разобранного Gherkin-документа.

Вместо сырой строки текста храним структуру:

```text
Feature: Login
Scenario: Success
Given user is on login page
When user clicks login
```

превращается в объект:

```text
FeatureAst
├── name = "Login"
├── background = []
├── scenarios = [
│     ScenarioAst
│     ├── name = "Success"
│     ├── outline = false
│     ├── steps = [
│     │     StepAst(keyword="Given", text="user is on login page", lineNumber=3),
│     │     StepAst(keyword="When",  text="user clicks login",      lineNumber=4)
│     │   ]
│     └── examples = []
│   ]
└── errors = []
```

Тип задачи: `scenarioType: "BDD_AI"`. Доступен ролям USER и ADMIN.

## 1. Что уже реализовано (Этап 1: 1.1–1.7)

**1.1. Каркас типа сценария**
- `ScenarioType.BDD_AI` в `core.domain.ScenarioType`.
- Миграция `V13__add_bdd_ai_scenario_type.sql` — расширяет `jobs_scenario_type_check`
  значением `BDD_AI`.

**1.2. Gherkin-AST (`scenario-bdd.ast`)**
- `FeatureAst(name, background, scenarios, errors)`
- `ScenarioAst(name, outline, steps, examples)`
- `StepAst(keyword, rawKeyword, text, lineNumber)`
- `ExamplesAst(headers, rows)`
- `BddParser.parseFeature(String)` — разворачивает:
    - несколько `Scenario` в одном `Feature`;
    - `Scenario Outline` + `Examples` (несколько блоков Examples);
    - `Background` — шаги сохраняются отдельно и подмешиваются в каждый Scenario;
    - `And`/`But` наследуют тип предыдущего шага (`Given`/`When`/`Then`);
    - комментарии `#` игнорируются;
    - валидация: `Examples` без заголовков, дубликаты колонок, placeholder'ы,
      не покрытые `Examples`, пустые Examples, `Background` без `Scenario`,
      `And`/`But` без предыдущего шага, шаг вне `Background`/`Scenario`, лишние
      нераспознанные строки после начала сценария.
- Существующий `BddParser.parse(String)` (плоский `ParsedScenario`) не затронут —
  legacy BDD работает как раньше.

**1.3. Step Definitions Registry**
- Миграция `V14__step_definitions_registry.sql`.
- Сущность `core.domain.StepDefinitionRegistryEntry`, enum `StepType` (Given/When/Then),
  enum `DefinitionSource` (MANUAL/AI_GENERATED), репозиторий
  `StepDefinitionRegistryRepository`.
- `StepDefinitionNormalizer` — нормализация фразы (кавычки → `<str>`, скобки → `<arg>`,
  placeholder'ы → `<ph>`, числа → `<num>`, lowercase + collapse spaces).
- `StepDefinitionRegistryService`: `lookup(phrase, stepType, userId, myOnly)`,
  `save(...)` (идемпотентный upsert), `touch(id)`.
- Порядок `lookup`: сначала запись пользователя (`user_id = userId`), потом глобальная
  (`user_id IS NULL`). `myOnly = true` — только запись пользователя, глобальный
  MANUAL не используется.

**1.4a. Движок и бэкенд**
- `BddAiScenarioEngine` — бин `bdd_aiScenarioEngine`, тонкая обёртка над
  `AiScenarioPipeline.execute(context, backend)`.
- `BddAiBackend implements AiScenarioBackend`: `stepDescriber`, `runBase` (с
  pre-processing Gherkin и опциональным during-run хуком), `mergeConfig` (no-op),
  `applyFailureReasons` (`[VLM] reason` к ошибкам `BddScenarioStep`).
- `BddAiSeedRunPolicy` — бин `bdd_aiSeedRunPolicy`, проверяет доступность
  `embeddingModelId`, `llmModelId`, `vlmModelId` из `aiOptions` исходной задачи
  владельцу (по аналогии с `MonkeyAiSeedRunPolicy`).
- `BddAiDuringRunHook implements DuringRunHook`: периодический VLM-аудит вёрстки
  (`vlmDuringRunAudit`, `vlmAuditStepInterval`, `vlmMaxAudits`), loop breaker
  (5 неизменных DOM/URL → escape/close_modal/go_back/reload), финальный скриншот
  (`finalScreenshotBytes`, `finalScreenshotUrl`).
- `DuringRunHook` перенесён в `ai-pipeline/port` (общий для MONKEY_AI и BDD-AI).
- `BddScenarioEngine` расширен:
    - `executeWithHook(context, hook)` — цикл шагов с вызовом хука;
    - читает `context.getEffectiveConfig()` (если задан), иначе `getScenarioConfig()`;
    - если в конфиге есть `resolvedSteps` — исполняет их (BDD-AI); иначе fallback
      на legacy `BddParser.parse(stepsText / gherkinText)`;
    - `mainStepCounter` — стабильная нумерация основных шагов (audit/loop_breaker
      получают номера `main * 100 + 1/2`);
    - `BddScenarioStep` расширен полями `featureName`, `scenarioName`,
      `scenarioIndex` (иерархия для живой документации).
- `JobResponse.Step` расширен этими же полями (`featureName`, `scenarioName`,
  `scenarioIndex`); `JobResponse.seed` теперь заполняется и в `GET /api/v1/runs/{id}`,
  и в `GET /api/v1/runs` (список).

**1.4b. Гибридное разрешение шагов**
- В `BddAiBackend.preProcessGherkin` для каждого Gherkin-шага:
    1. **Legacy `bdd-steps.json`** через `BddParser.parse(phrase)` — если распознан,
       `action` + `args` берутся оттуда.
    2. **Кэш `step_definitions_registry`** (`source = AI_GENERATED`) по
       `(normalizedPhrase, stepType, promptVersion, modelId, definitionVersion)` —
       если есть, `action = "plan"`, `args.plan = definitionRef`, `touch(id)`.
    3. **LLM-генерация плана** (если `enableAiStepGeneration = true` и валидна
       `llmModelId`) — `ChatService.chatJson` возвращает JSON-план; план сохраняется
       в реестр (`source = AI_GENERATED`, `prompt_version = "bdd-ai-plan-v1"`,
       `definition_version = 1`, `confidence = 0.800`); при ошибке LLM/парсинга —
       `unresolved`.
    4. **`unresolved`** — если все варианты не сработали; шаг попадёт в отчёт как
       `failed` с причиной:
       - legacy BDD → `"Шаг не распознан. Проверьте команду в bdd-steps.json."`
       - BDD-AI (в конфиге есть `aiOptions`) → `"Шаг не распознан. Добавьте команду
         в bdd-steps.json или включите AI-генерацию шагов (enableAiStepGeneration)."`
- `StepDefinitionNormalizer` — **нормализует только** trim / lowercase / collapse
  whitespace. Кавычки, скобки, числа, placeholder'ы **не свёртываются** в `<str>` /
  `<arg>` / `<num>` / `<ph>` — разные значения (`"Docs"` vs `"Blog"`) дают разные
  ключи кэша. Это гарантирует, что `Scenario Outline` с разными `Examples`
  получает разные AI-планы (а не один общий).
- **LLM-промпт `tryGeneratePlan`** передаёт `pageSignature` (JSON страницы:
  `title`, `url`, `interactiveTexts`, `fields`, `buttons`, `links`) — LLM выбирает
  реальные селекторы (`text=…`, `[href=…]`, `tag`, `data-testid=…`).
  Инструкции в промпте:
  - каждая `Scenario` / строка `Examples` **независима** — после предыдущей URL
    может быть любой; для шага «открыл страницу X» LLM генерирует
    `{"type":"navigate","url":"X"}`;
  - для «URL содержит Y» → `{"type":"expect","condition":"urlContains","expected":"Y"}`;
  - для «URL равен Y» → `{"type":"expect","condition":"url","expected":"Y"}`.
- `BddPlanExecutor` — исполняет JSON-план: `click`, `doubleClick`, `hover`, `type`,
  `pressKey`, `pressEnter`, **`navigate`**, `selectOption`, `check`, `uncheck`,
  `dragAndDrop`, `scroll`, `goBack`, `reload`, `waitForLoadState`, `wait`, `expect`
  (`visible` / `text` / `url` / `urlContains`). Формат плана:
  `{"version": 1, "actions": [...]}`.
- `BddScenarioEngine.perform` обрабатывает `action = "plan"` через `BddPlanExecutor`.

**1.5. BDD pre-run и BDD-специфичные post-run промпты**
- `AiScenarioBackend` расширен методом `preRun(PreRunInput)` (default → null) и
  record `PreRunInput(scenarioConfig, aiOpts, pageSignature, comment,
  ragExamples, dangerousTexts, username)`.
- `StepDescriber` расширен методом `isBdd()` (default → false; у BDD-AI → true).
- `AiScenarioPipeline`: перед `SmartConfigService.plan` (monkey-версия) вызывает
  `backend.preRun(...)`; если вернул непустую строку — она идёт в
  `effectiveConfig` (configSource `AI_WITH_RAG` / `AI_ZERO_SHOT`, при seed —
  `SEED_RUN`).
- `BddAiBackend.preRun` (при `smartConfigPreRun || fuzzInputs` и валидной
  `llmModelId`): LLM по Gherkin + pageSignature + comment + outline-именам
  генерирует `additionalExamples` для `Scenario Outline` (edge-cases, SQL-инъекции,
  XSS, emoji, длинные строки, unicode, RTL). Результат — `additionalExamples`
  в `effectiveConfig`; `reasoning` фильтруется (только array-значения).
- `BddAiBackend.preProcessGherkin` читает `context.getEffectiveConfig()` (не
  `scenarioConfig`) — поэтому `additionalExamples` из pre-run попадают в
  разворачивание `Scenario Outline`.
- `PostRunService.buildValidationPrompt`: при `describer.isBdd() == true` —
  BDD-промпт с классификацией гипотезы (`UI_CHANGED | WRONG_DATA |
  REAL_REGRESSION`); ответ `{reason, hypothesis}` → в `errors` шага как
  `[VLM] <reason> (гипотеза: <hypothesis>)`.
- `PostRunService.compressToSummary`: при `isBdd() == true` →
  `compressBddSummary` — отдельный промпт, фокус на Gherkin-строке шага
  (не на «случайном monkey-логе»).
- `BddAiBackend.preRun` — no-op (вернёт `null`), если в Gherkin нет ни одного
  `Scenario Outline` (fuzz/smart pre-run без Outline смысла не имеют).

**1.6. Dry-run preview (`POST /api/v1/bdd-ai/preview`)**
- `BddAiPreviewService`: `preview(gherkinText)` → `{valid, errors, steps[]}`;
  шаги — из Gherkin-AST (разворачивает Background / Scenario Outline + Examples);
  для каждого шага — `mappingStatus`:
  - `FOUND` — распознан legacy `bdd-steps.json`; `action` + `plannedLocator`
    (если в args есть `selector`/`target`);
  - `NEEDS_AI` — не распознан; `plannedLocator: "будет сгенерирован"`.
- `BddAiController`: `POST /api/v1/bdd-ai/preview` (`BddAiPreviewRequest` →
  `BddAiPreviewResponse`). Эндпоинт без создания `Job`, без `SecurityPolicy`
  проверки URL (URL не участвует).
  LLM на preview **не вызывается**.

**1.7. Иерархия отчёта и финальный скриншот**
- `ScenarioResult` расширен полем `finalScreenshotUrl`.
- `AiScenarioPipeline` — копирует `finalScreenshotUrl` из `base` в итоговый `ScenarioResult`.
- `BddAiDuringRunHook` — новый параметр `captureFinalScreenshot`; при `false` `onBeforeClose`
  не снимает скриншот (`finalScreenshotBytes`/`finalScreenshotUrl` = null).
- `BddAiBackend.runBase` — читает `aiOptions.finalScreenshot` (boolean), передаёт в хук;
  после `executeWithHook` пишет `result.setFinalScreenshotUrl(hook.getFinalScreenshotUrl())`.
- `JobResponse.Summary` расширен полем `finalScreenshotUrl` (`@JsonInclude(NON_NULL)`).
- `RunController.SCREENSHOT_FILE` — regex `^(step|audit|final)(_\d+)?_screenshot\.png$`
  (пропускает `final_screenshot.png` без номера).
- `admin-ui/job.html` — в блоке «Артефакты» добавлена кнопка
  `<a id="final-screenshot-link">📷 Финальный скриншот</a>` (скрыта по умолчанию).
- `admin-ui/js/job.js` — рендер иерархии Feature → Scenario → Step (`renderStepsHierarchy`):
  если у шагов есть `featureName`/`scenarioName` — группировка; иначе плоский список
  (MONKEY / MONKEY_AI / BDD legacy). Суффикс `#N` у `Scenario: name` — только если имя
  Scenario повторяется (Scenario Outline с несколькими Examples). Служебные шаги
  (`loop_breaker`, `visual_audit` без `featureName`/`scenarioName`) — отдельная группа
  «Служебные шаги» в конце таблицы. Обработчик клика по кнопке финального скриншота:
  `GET /api/v1/runs/{jobId}/screenshots/final_screenshot.png` (через `window.wev.api.getScreenshotUrl`).
- **HTML-отчёт** (`ArtifactStorageService.generateHtmlReport`) — переписан:
  вместо таблицы `# | Action | Status | URL` — две секции `Summary` и `Steps` как
  pretty-printed JSON (`objectMapper.writerWithDefaultPrettyPrinter()`), HTML-escape
  (`<`, `>`, `&`), CSS-стили (белый фон, моноширинный шрифт, бордеры). Работает
  одинаково для всех сценариев (MONKEY / MONKEY_AI / BDD / BDD_AI).

## 2. Что НЕ реализовано (следующие этапы)

- **1.8.** `admin-ui/run-bdd-ai.html` — синхронизация чекбоксов с JSON-конфигом
  и подключение формы к API (`POST /api/v1/runs`).
- **Этап 2.** AI-генерация Gherkin из свободного текста, кэш «freeText → Gherkin»,
  RAG-контекст для генерации.
- **Этап 3.** Self-Healing (отдельный модуль `self-healing`).
- **Этап 4.** Scenario Outline + живая документация Pro (бейдж ⚠️ Healed, детали
  Self-Healing).
- **Отдельная задача.** Screenplay (Actors/Tasks/Questions) — отдельный модуль.
- **Опционально, отложено.** Загрузка тестовых данных из файла.

## 3. Структура

### Модули и классы

| Модуль | Класс | Роль |
|---|---|---|
| `core` | `ScenarioType` (добавлен `BDD_AI`) | enum типов сценариев |
| `core` | `StepType` (enum Given/When/Then) | тип шага для реестра |
| `core` | `DefinitionSource` (enum MANUAL/AI_GENERATED) | источник определения |
| `core` | `StepDefinitionRegistryEntry` | JPA-сущность `step_definitions_registry` |
| `core` | `StepDefinitionRegistryRepository` | Spring Data JPA |
| `ai-pipeline/port` | `DuringRunHook` | перенесён из `scenario-monkey` |
| `scenario-bdd/ast` | `FeatureAst`, `ScenarioAst`, `StepAst`, `ExamplesAst` | AST Gherkin |
| `scenario-bdd` | `BddParser.parseFeature(String)` | парсер Gherkin → AST (новый метод) |
| `scenario-bdd` | `BddParser.parse(String)` | legacy-парсер (не затронут) |
| `scenario-bdd` | `StepDefinitionNormalizer` | нормализация фразы |
| `scenario-bdd` | `StepDefinitionRegistryService` | lookup/save/touch реестра |
| `scenario-bdd` | `BddPlanExecutor` | исполнение JSON-плана |
| `scenario-bdd` | `BddAiScenarioEngine` (бин `bdd_aiScenarioEngine`) | движок BDD-AI |
| `scenario-bdd` | `BddAiBackend implements AiScenarioBackend` | pre-run + during-run + post-run |
| `scenario-bdd` | `BddAiSeedRunPolicy` (бин `bdd_aiSeedRunPolicy`) | seed-политика |
| `scenario-bdd` | `BddAiDuringRunHook implements DuringRunHook` | VLM-аудит + loop breaker |
| `scenario-bdd` | `BddScenarioEngine` (бин `bddScenarioEngine`, расширен) | базовый движок BDD; `executeWithHook`, чтение `effectiveConfig`, `resolvedSteps`, `mainStepCounter` |
| `scenario-bdd` | `BddScenarioStep` (расширен) | `+featureName`, `+scenarioName`, `+scenarioIndex`, `@SuperBuilder(toBuilder = true)` |
| `scenario-bdd` | `BddScenarioConfig` (расширен) | `+gherkinText`, `+featureName`, `+resolvedSteps` (list) |
| `api` | `JobResponse.Step` (расширен) | `+featureName`, `+scenarioName`, `+scenarioIndex` |
| `api` | `RunController.getRun` (правка) | `+seed(job.getSeed())` в `JobResponse.builder()` |
| `ai-pipeline/port` | `AiScenarioBackend`, `StepDescriber`, `RagSearchPort`, `JobDataPort` | без изменений |
| `ai-pipeline/port` | `AiScenarioBackend.PreRunInput` + `default preRun(...)` | сценарно-специфичный pre-run |
| `ai-pipeline/port` | `StepDescriber.isBdd()` (default `false`) | флаг BDD-режима для промптов |
| `ai-pipeline/service` | `AiScenarioPipeline` (правка) | вызов `backend.preRun` до `SmartConfigService.plan`; приоритет `backendPreRunConfig` в выборе `effectiveConfig` |
| `ai-pipeline/service` | `PostRunService` (правка) | BDD-промпт с гипотезой в `buildValidationPrompt`; `compressBddSummary` в `compressToSummary`; `validateFailedSteps` добавляет `(гипотеза: …)` |
| `scenario-bdd` | `BddAiBackend` (правка) | `preRun` (LLM → `additionalExamples`), `buildPreRunPrompt`, `preProcessGherkin` читает `effectiveConfig`, фильтр `reasoning` |
| `scenario-bdd` | `BddAiPreviewService` (новый) | dry-run preview по Gherkin-AST, без LLM |
| `api` | `BddAiController` (новый) | `POST /api/v1/bdd-ai/preview` |
| `api` | `BddAiPreviewRequest`, `BddAiPreviewResponse` (новые DTO) | тела запроса/ответа preview |
| `core` | `ScenarioResult` (правка) | `+finalScreenshotUrl` |
| `ai-pipeline/service` | `AiScenarioPipeline` (правка 1.7) | копирует `finalScreenshotUrl` из `base` в итоговый `ScenarioResult` |
| `scenario-bdd` | `BddAiDuringRunHook` (правка 1.7) | `+captureFinalScreenshot`; при `false` `onBeforeClose` не снимает |
| `scenario-bdd` | `BddAiBackend` (правка 1.7) | `finalScreenshot` из `aiOptions` → хук; `setFinalScreenshotUrl` |
| `api` | `JobResponse.Summary` (правка 1.7) | `+finalScreenshotUrl` (NON_NULL) |
| `api` | `RunController` (правка 1.7) | regex `SCREENSHOT_FILE` включает `final(_\d+)?_screenshot\.png` |
| `admin-ui` | `job.html` (правка 1.7) | `#final-screenshot-link` в блоке «Артефакты» |
| `admin-ui` | `job.js` (правка 1.7) | `renderStepsHierarchy` (Feature/Scenario/Step) + обработчик final-скриншота |
| `scenario-bdd` | `StepDefinitionNormalizer` (правка) | только trim/lowercase/whitespace — без свёртки значений в `<str>`/`<arg>`/`<num>`/`<ph>` |
| `scenario-bdd` | `BddPlanExecutor` (правка) | `+navigate`; `expect` — `+url` / `+urlContains` |
| `scenario-bdd` | `BddAiBackend.tryGeneratePlan` (правка) | передаёт `pageSignature` в LLM; промпт: независимость Examples, `navigate` для open-page, URL-условия |
| `scenario-bdd` | `BddScenarioEngine` (правка) | `+isBddAi(context)` — выбирает текст для `unresolved` (legacy vs BDD-AI) |
| `reporting` | `ArtifactStorageService.generateHtmlReport` (правка) | pretty JSON + HTML-escape + CSS вместо таблицы `# | Action | Status | URL` |

### Миграции

| Версия | Файл | Что делает |
|---|---|---|
| V13 | `V13__add_bdd_ai_scenario_type.sql` | расширяет `jobs_scenario_type_check` значением `BDD_AI` |
| V14 | `V14__step_definitions_registry.sql` | таблица `step_definitions_registry` + partial unique индексы + CHECK |

**V14 структура `step_definitions_registry`:**

```text
id uuid PK (gen_random_uuid / @GeneratedValue UUID)
user_id uuid FK → users(id) ON DELETE CASCADE; NULL = глобальная
normalized_phrase text NOT NULL
step_type varchar(16) NOT NULL, CHECK IN (Given, When, Then)
source varchar(16) NOT NULL, CHECK IN (MANUAL, AI_GENERATED)
definition_ref text NOT NULL — имя action (MANUAL) или JSON-план (AI_GENERATED)
confidence numeric(4,3) NOT NULL DEFAULT 1.000
prompt_version varchar(64) — для AI_GENERATED (сейчас "bdd-ai-plan-v1")
model_id uuid FK → ai_models(id) ON DELETE SET NULL
definition_version int NOT NULL DEFAULT 1
created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
last_used_at timestamptz
```

**Индексы:**
- `idx_step_def_registry_lookup (normalized_phrase, step_type, user_id)`
- `uq_step_def_registry_manual_global (normalized_phrase, step_type) WHERE source='MANUAL' AND user_id IS NULL`
- `uq_step_def_registry_ai_user (user_id, normalized_phrase, step_type, COALESCE(prompt_version, ''), COALESCE(model_id, '00000000-…'), definition_version) WHERE source='AI_GENERATED' AND user_id IS NOT NULL`

## 4. Контракт `scenarioConfig` (JSON)

Поле `request_params` (оно же `scenarioConfig` в `POST /api/v1/runs`).

```json
{
  "seed": null,
  "gherkinText": "Feature: ...\n  Scenario: ...\n    Given ...\n    Then ...",
  "aiOptions": {
    "embeddingModelId": "<uuid|null>",
    "llmModelId": "<uuid|null>",
    "vlmModelId": "<uuid|null>",
    "useRag": false,
    "ragSimilarityThreshold": 0.8,
    "smartConfigPreRun": false,
    "fuzzInputs": false,
    "vlmDuringRunAudit": false,
    "vlmAuditStepInterval": 15,
    "vlmFailureValidation": true,
    "reproducibleReportPostRun": true,
    "vlmGoalCheck": false,
    "generateLivingDocumentation": true,
    "enableSelfHealing": true,
    "maxHealingTier": "CASCADING",
    "finalScreenshot": false,
    "registryMyOnly": false,
    "screenplay": false,
    "enableAiStepGeneration": false
  },
  "additionalExamples": {
    "Title check": [
      {"t": "BundleWatch - JavaScript bundle size checks for CI"},
      {"t": "' OR 1=1 --"},
      {"t": "<script>alert(1)</script>"}
    ]
  }
}
```

Реально читаются сейчас (1.4b):

- `seed` — для seed-перезапуска (см. раздел 6).
- `gherkinText` (fallback: `stepsText`) — источник Gherkin.
- `aiOptions.embeddingModelId / llmModelId / vlmModelId` — резолвятся в `AiScenarioPipeline` и `BddAiSeedRunPolicy`.
- `aiOptions.useRag`, `ragSimilarityThreshold` — RAG-поиск.
- `aiOptions.vlmDuringRunAudit`, `vlmAuditStepInterval` (по умолчанию 15), `vlmMaxAudits` (по умолчанию 6) — during-run хук.
- `aiOptions.vlmFailureValidation`, `reproducibleReportPostRun`, `vlmGoalCheck` —
  BDD-специфичные промпты через `StepDescriber.isBdd() = true` (гипотеза
  причины + BDD-лексика в aiSummary).
- `aiOptions.smartConfigPreRun` и `aiOptions.fuzzInputs` — теперь читаются:
  `AiScenarioPipeline` вызывает `backend.preRun(...)`; у BDD-AI → LLM генерирует
  `additionalExamples` для `Scenario Outline` (см. 1.5).
- `aiOptions.enableAiStepGeneration` — включает LLM-генерацию JSON-плана (1.4b).
- `aiOptions.registryMyOnly` — ограничивает lookup только записью текущего пользователя.
- `aiOptions.finalScreenshot` — флаг финального скриншота (1.7): передаётся в `BddAiDuringRunHook` как `captureFinalScreenshot`; при `true` — скриншот снимается в `onBeforeClose`, URL пишется в `summary.finalScreenshotUrl`.

Принимаются, но пока no-op / для будущих этапов:

- `generateLivingDocumentation`, `enableSelfHealing`, `maxHealingTier`, `screenplay` — UI-согласованные поля, читаются/будут читаться на этапах 1.8 / 3 / отдельной задаче.

5. Как работает прогон (последовательность)

- `POST /api/v1/runs` создаёт Job (`scenario_type = BDD_AI`, `status = PENDING`).
- `JobScheduler` → `JobWorker` → `ScenarioRegistry.get(BDD_AI)` → бин `bdd_aiScenarioEngine`.
- `BddAiScenarioEngine.execute(context)` → `AiScenarioPipeline.execute(context, backend)`.
- **AiScenarioPipeline:**
  - парсит `scenarioConfig`, извлекает `aiOptions`;
  - собирает `pageSignature` в отдельном браузере (`PlaywrightActions` + `CredentialApplier`);
  - RAG-поиск (если `useRag` и валидна `embeddingModelId`);
  - при `smartConfigPreRun || fuzzInputs`: сначала `backend.preRun(PreRunInput)` —
    у BDD-AI LLM генерирует `additionalExamples` (пишется в `effectiveConfig`);
    если `backend.preRun` вернул null — fallback на `SmartConfigService.plan`
    (monkey-версия; результат отбрасывается `BddAiBackend.mergeConfig`);
  - `configSource` при непустом `backend.preRun` → `AI_WITH_RAG` / `AI_ZERO_SHOT`
    (при `seedRun` → `SEED_RUN`);
  - выбирает `configSource` (`DEFAULT_SAFE / RAG_DIRECT_MATCH / AI_WITH_RAG / AI_ZERO_SHOT / SEED_RUN`);
  - вызывает `backend.runBase(context, aiOpts, duringRunVlm, withHook)`.
- **BddAiBackend.runBase:**
  - pre-run: `preProcessGherkin` (читает `effectiveConfig`, если задан; иначе
    `scenarioConfig`) → `BddParser.parseFeature(gherkin)` → разворачивает
    Background / Scenario Outline + Examples + `additionalExamples` (из pre-run) →
    для каждого шага: `legacy bdd-steps.json` → `step_definitions_registry
    (AI_GENERATED)` → LLM-план (`enableAiStepGeneration`) → `unresolved`.
    Результат — в `effectiveConfig` (json с `resolvedSteps`, `featureName`).
  - during-run: `BddScenarioEngine.executeWithHook(context, hook)`, если
    `withHook = true` (то есть `username != null`); хук — `BddAiDuringRunHook`
    (с флагом `captureFinalScreenshot` из `aiOptions.finalScreenshot`);
  - после `executeWithHook` — `result.setFinalScreenshotUrl(hook.getFinalScreenshotUrl())`;
  - возвращает `BaseRun(result, hook.getFinalScreenshotBytes())`.
- **BddScenarioEngine.executeWithHook:**
  - читает `effectiveConfig` (если задан), парсит в `BddScenarioConfig`;
  - `resolvedSteps` есть → исполняет по ним; нет → fallback на legacy `BddParser.parse`;
  - цикл: `runStep(mainStepCounter, rs, …)` → `hook.afterStep(mainStepCounter, pw)` → `stopOnFailure` → `throttle`;
  - `runStep`: `perform(action, args, pw)` — `assert*` возвращают `Check(expected, actual)`;
    `plan` → `BddPlanExecutor.execute(planJson, pw)`; при `failed` — скриншот через
    `context.getArtifactUploader()`; заполняет `featureName`, `scenarioName`, `scenarioIndex`;
  - `timeout/fatal_error` — добавляются при превышении `maxDurationSeconds` / исключении.
- **AiScenarioPipeline — post-run:**
  - `vlmFailureValidation` → `PostRunService.validateFailedSteps` (BDD-промпт
    с гипотезой, если `StepDescriber.isBdd()`); `applyFailureReasons` добавляет
    `[VLM] <reason> (гипотеза: <hypothesis>)`;
  - `vlmGoalCheck` (если `comment` не пуст и есть финальный скриншот) → `PostRunService.checkGoal`;
  - `reproducibleReportPostRun` → `PostRunService.compressToSummary`
    (BDD-специфичный `compressBddSummary`).
  - собирает `ScenarioResult` (`totalSteps`, `errorCount`, `goalAchieved`, `seed`, `steps`,
    `pageSignature`, `configSource`, `ragReferenceJobIds`, `effectiveConfig`, `aiSummary`,
    `finalScreenshotUrl` — копируется из `base`).
- **JobWorker:**
  - сохраняет `ReportService.saveReport(...)`;
  - `job.setSeed(result.getSeed())` — seed сохраняется в `jobs.seed` (важно для seed-перезапуска);
  - `job.setStatus(result.isGoalAchieved() ? SUCCESS : FAILED)`.
- **GET /api/v1/runs/{jobId} → RunController.getRun → JobResponse:**
  - `seed` на верхнем уровне (правка 1.4a);
  - `report.summary` — из `ReportService`;
  - `report.steps[]` — `JobResponse.Step` с `action`, `target`, `status`, `gherkinLine`,
    `expected`, `actual`, `errors`, `inputValue`, `screenshotFile`, `featureName`, `scenarioName`, `scenarioIndex`.

6. Seed-перезапуск

Общий алгоритм для всех сценариев (`SeedRunResolver`, `JobService.createJob`):

- `seed` сохраняется в `jobs.seed` (`JobWorker` → `job.setSeed(result.getSeed())`).
- `POST /api/v1/runs` с `{"scenarioConfig": "{\"seed\": N}", "scenarioType": "BDD_AI", "url": ""}`
  — в `scenarioConfig` только `seed`, целое `long`.
- `SeedRunResolver` ищет задачу пользователя по `seed` и `scenarioType`;
  `URL` и `request_params` (включая `gherkinText`, `aiOptions`) берутся из исходной
  задачи, в них подставляется `seed`.
- `Credentials` вводятся заново — из исходной задачи не берутся.

**Ошибки (через `GlobalExceptionHandler`):**

- `SEED_ONLY_FIELD` (400) — в `scenarioConfig`, кроме `seed`, есть другие поля;
- `SEED_INVALID_VALUE` (400) — не целое или вне `long`;
- `SEED_NOT_FOUND` (404) — у пользователя нет задачи с таким `seed`;
- `SEED_SCENARIO_MISMATCH` (400) — задача с таким `seed` есть, но для другого
  сценария; сообщение называет нужный сценарий.
- `BddAiSeedRunPolicy.validateSource` проверяет владение AI-моделями
  (`embeddingModelId`, `llmModelId`, `vlmModelId`) из `aiOptions` исходной
  задачи — иначе `SEED_AI_MODEL_UNAVAILABLE` (400).

7. JSON-план AI-шага

Формат (сохраняется в `step_definitions_registry.definition_ref` при
`source = AI_GENERATED`):

```json
{
  "version": 1,
  "actions": [
    {"type": "click", "selector": "#login"},
    {"type": "type", "selector": "#username", "text": "admin"},
    {"type": "expect", "selector": "#welcome", "condition": "visible"}
  ]
}
```

**Поддерживаемые `type`:**

- `click`, `doubleClick`, `hover` — `selector`
- `type` — `selector`, `text`
- `pressKey` — `selector`, `key`
- `pressEnter`, `goBack`, `reload` — без полей
- **`navigate`** — `url` (для шагов «открыл страницу X»; каждая `Scenario`/строка
  `Examples` независима — LLM генерирует `navigate`, а не `waitForLoadState`)
- `selectOption` — `selector`, `value`
- `check`, `uncheck` — `selector`
- `dragAndDrop` — `source`, `target`
- `scroll` — `dx`, `dy`
- `waitForLoadState` — `state` (`load` / `domcontentloaded` / `networkidle`)
- `wait` — `ms`
- `expect`:
  - `condition: "visible"` — `selector` (проверка видимости);
  - `condition: "text"` — `selector`, `expected` (сравнение текста элемента);
  - **`condition: "url"`** — `expected` (точное совпадение `page.url()`);
  - **`condition: "urlContains"`** — `expected` (вхождение подстроки в `page.url()`).

`version` используется как `definition_version` в ключе кэша
`step_definitions_registry` (при изменении формата плана старые записи
инвалидируются подъёмом `definition_version`).

`BddPlanExecutor.execute(planJson, pw)` возвращает `ExecResult(expected, actual)`
для `expect`-действий (движок сравнивает значения и решает `failed`/`success`),
либо `null` для действий без проверки.

8. Во что превращаются Gherkin-шаги

`BddAiBackend.preProcessGherkin` разворачивает Gherkin в `resolvedSteps` в
`effectiveConfig`:

```json
"resolvedSteps": [
  {
    "gherkinLine": "Given заголовок страницы равен Hello",
    "scenarioName": "Title check",
    "scenarioIndex": 0,
    "featureName": "BundleWatch",
    "action": "assertTitle",
    "args": {"expected": "Hello"}
  },
  {
    "gherkinLine": "Given пользователь открывает страницу руководства",
    "scenarioName": "Plan",
    "scenarioIndex": 0,
    "featureName": "AI",
    "action": "plan",
    "args": {"plan": "{\"version\":1,\"actions\":[...]}"}
  },
  {
    "gherkinLine": "Given user enters \"admin\" into login field",
    "scenarioName": "Y",
    "scenarioIndex": 0,
    "featureName": "X",
    "action": "unresolved"
  }
]
```

- `Background` подмешивается в каждый `Scenario` перед его шагами.
- `Scenario Outline + Examples` разворачивается: на каждую строку `Examples`
  — свой `scenarioIndex` (`0`, `1`, `2`, …), с подстановкой `<placeholder>` → значение
  из строки.
- **Ключ кэша AI-плана** — нормализованная фраза после подстановки (значения
  **не свёртываются**): `нажимает на ссылку "Docs"` и `нажимает на ссылку "Blog"`
  дают **разные** ключи → разные JSON-планы → разные селекторы. `Scenario Outline`
  с 4 строками `Examples` корректно получает 4 разных плана.
- **`Given открыл страницу X`** — LLM генерирует `navigate` (а не `waitForLoadState`),
  потому что каждая строка `Examples` независима: после предыдущей URL может быть
  уже не на главной.
- `mainStepCounter` в `BddScenarioEngine` — стабильный номер основного шага;
  `audit`/`loop_breaker` получают номера `main * 100 + 1/2`. В `steps[]` отчёта
  шаги `audit`/`loop_breaker` могут идти с такими номерами между основными.

**Pre-run `additionalExamples`.** Если в `aiOptions` включены
`smartConfigPreRun` и/или `fuzzInputs`, pre-run LLM возвращает
`additionalExamples: { "<outline name>": [ { "<col>": "<val>" }, ... ] }`.
Эти строки добавляются к строкам из `Examples` и разворачиваются в
`resolvedSteps` так же, как обычные (свой `scenarioIndex` для каждой строки).
`reasoning` (если LLM его вернул) отфильтровывается — в `effectiveConfig` не
попадает.

9. Отчёт (job.html)

**Поля шага** (`JobResponse.Step`, отдаются в `GET /api/v1/runs/{id}`):
`stepNumber`, `action`, `target`, `status`, `timestamp`, `errors`, `inputValue`,
`screenshotFile`, `gherkinLine`, `expected`, `actual`, `featureName`,
`scenarioName`, `scenarioIndex`.

- `expected`/`actual` заполняются только у `assert*` и `expect` (условие `text`).
  У `expect` (условие `visible`) движок возвращает `Check("виден", "виден")` —
  оба поля совпадают, шаг `success`.
- `gherkinLine` — исходная строка шага после подстановки `<placeholder>`.
- `screenshotFile` — имя файла в S3 (`step_N_screenshot.png` или
  `audit_N_screenshot.png`); ссылка для скачивания запрашивается через
  `GET /api/v1/runs/{jobId}/screenshots/{filename}` (presigned URL).
- Шаг `plan` показывается в отчёте как `action = "plan"`; `args.plan` (сам JSON)
  в `JobResponse.Step` не выводится — только `expected`/`actual` (если `expect`
  внутри плана вернул значения) и `errors` при падении.
- `errors` для `action="unresolved"`:
  - legacy BDD → `["Шаг не распознан. Проверьте команду в bdd-steps.json."]`;
  - BDD-AI → `["Шаг не распознан. Добавьте команду в bdd-steps.json или включите
    AI-генерацию шагов (enableAiStepGeneration)."].

**`summary`** содержит: `totalSteps`, `errorCount`, `goalAchieved`, `seed`,
`pageSignature`, `configSource`, `ragReferenceJobIds`, `effectiveConfig`,
`aiSummary` — BDD-специфичное резюме (при `reproducibleReportPostRun=true`):
LLM описывает падение на русском с фокусом на Gherkin-строке шага,
`finalScreenshotUrl` — presigned URL финального скриншота (при
`aiOptions.finalScreenshot=true`).

При `vlmFailureValidation=true` к `errors` failed-шагов добавляется
`[VLM] <reason> (гипотеза: UI_CHANGED|WRONG_DATA|REAL_REGRESSION)`.

**`report.summary.configSource`** для BDD-AI сейчас `DEFAULT_SAFE` (RAG/Smart-config
не включены в тестах); `SEED_RUN` — при seed-перезапуске.

**HTML-отчёт** (`report.html` в S3) — pretty-printed JSON в двух секциях
`Summary` и `Steps` (CSS: белый фон, моноширинный шрифт, 2-пробельные отступы).
HTML-escape (`<`, `>`, `&`) — безопасно для любых значений (например, `<script>`
в fuzz-данных). Старая таблица `# | Action | Status | URL` удалена — она не
работала для BDD-AI (`action="plan"` неинформативно).

**Иерархия `Feature` → `Scenario` → `Step`** в `job.js` — рендерится через
`renderStepsHierarchy`. Если у шагов есть `featureName` или `scenarioName` —
группировка: строка `Feature: …` → строка `Scenario: …` → вложенные шаги.
Для `Scenario Outline` с несколькими `Examples` (когда имя `Scenario`
повторяется) добавляется суффикс `#N`. Служебные шаги (`loop_breaker`,
`visual_audit` без `featureName`/`scenarioName`) — отдельная группа
«Служебные шаги» в конце таблицы. Для сценариев без иерархии
(MONKEY, MONKEY_AI, BDD legacy) — плоский список как раньше.

**Блок «Артефакты»** (в `job.html`):
- кнопка «📄 Открыть HTML-отчёт» — показывается, если `report.artifacts.htmlReport`
  (presigned URL);
- кнопка «📷 Финальный скриншот» — показывается, если `summary.finalScreenshotUrl`
  (presigned URL финального скриншота; включён флагом `aiOptions.finalScreenshot`);
- если ни одного артефакта нет — блок скрыт.

10. Проверки

## 10.1. Локальные (Windows, `./gradlew`)

```bash
./gradlew :scenario-bdd:compileJava
./gradlew :scenario-bdd:test
```

Ожидаем: зелёное.

**Тесты `scenario-bdd`:**

- `BddParserTest` (legacy parse, без изменений);
- `BddParserAstTest` (новый, 16 тестов: Feature, Scenario, Background, Scenario
  Outline + Examples, And/But, комментарии, Feature description, ошибки
  структуры, `parse()` не сломан);
- `BddValidationServiceTest` (без изменений);
- `StepDefinitionNormalizerTest` (8 тестов: lowercase/whitespace, кавычки,
  guillemets, скобки, placeholder, числа, null/blank, одинаковый ключ для
  разных значений);
- `StepDefinitionRegistryServiceTest` (9 тестов: lookup приоритет user/global,
  `myOnly` не находит global, нормализация перед запросом, save create/update,
  `AI_GENERATED` с полным ключом, `blank phrase` → IAE, touch обновляет
  `last_used_at`);
- `BddPlanExecutorTest` (7 тестов: click/type/expect sequence, expect text
  match/mismatch, пустой план, неизвестный type, неизвестное условие, порядок
  multiple actions);
- `BddAiBackendTest` (5 тестов: legacy step без AI-вызова, unresolved без AI,
  AI-генерация + кэш, кэш hit без LLM, invalid JSON → unresolved).
- `BddAiPreviewServiceTest` (6 тестов: пустой gherkinText → invalid, распознанные
  шаги → `FOUND` + locator, нераспознанный → `NEEDS_AI`, Outline разворачивается
  по Examples, Background подмешивается в каждый Scenario, синтаксическая ошибка
  → invalid с errors).

(Тесты для 1.7 не добавлялись — иерархия и `finalScreenshotUrl` проверены на VPS вручную; см. раздел 10.2.)

**Примечание:** `StepDefinitionRegistryServiceTest` требует Mockito —
`scenario-bdd/build.gradle` содержит
`testImplementation 'org.mockito:mockito-core'` и
`testImplementation 'org.mockito:mockito-junit-jupiter'`.

## 10.2. После деплоя (VPS, `/opt/web-evaluator`)

**Миграции (V13, V14) применены:**

```bash
docker compose exec db psql -U postgres -d web_evaluator -c \
  "SELECT version, description, success FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 3;"
```

Ожидаем: `14 | step definitions registry | t`, `13 | add bdd ai scenario type | t`,
`12 | add artifacts cleaned at | t`.

**Constraint принимает `BDD_AI`:**

```bash
docker compose exec db psql -U postgres -d web_evaluator -c \
  "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'jobs_scenario_type_check';"
```

Ожидаем: в списке `'BDD_AI'`.

**Таблица `step_definitions_registry`:**

```bash
docker compose exec db psql -U postgres -d web_evaluator -c "\d step_definitions_registry"
```

Ожидаем: 2 CHECK-констрейнта (`source`, `step_type`), оба partial unique
(`uq_step_def_registry_manual_global`, `uq_step_def_registry_ai_user`), обычный
`idx_step_def_registry_lookup`.

**Идемпотентность `MANUAL`:**

```bash
docker compose exec db psql -U postgres -d web_evaluator -c "
INSERT INTO step_definitions_registry
  (id, normalized_phrase, step_type, source, definition_ref)
VALUES
  (gen_random_uuid(), 'click <arg>', 'When', 'MANUAL', 'click')
ON CONFLICT DO NOTHING;
SELECT count(*) FROM step_definitions_registry WHERE normalized_phrase='click <arg>';"
```

Ожидаем: `1` (повторный запуск — тоже 1).

**Идемпотентность `AI_GENERATED` per-user:**

```bash
docker compose exec db psql -U postgres -d web_evaluator -c "
INSERT INTO step_definitions_registry
  (id, user_id, normalized_phrase, step_type, source, definition_ref, prompt_version, definition_version)
SELECT gen_random_uuid(), id, 'user enters <str> into login field', 'When', 'AI_GENERATED',
       '{\"version\":1,\"actions\":[]}', 'bdd-ai-plan-v1', 1
FROM users WHERE username = 'admin'
ON CONFLICT DO NOTHING;
SELECT count(*) FROM step_definitions_registry
WHERE normalized_phrase='user enters <str> into login field' AND source='AI_GENERATED';"
```

Ожидаем: `1` (повторный — тоже 1).

**Проверка 1 — распознаваемый Gherkin (успех):**

```bash
JOB_ID=$(curl -s -X POST http://localhost:8080/api/v1/runs \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d '{"url":"https://bundlewatch.io/","scenarioType":"BDD_AI","scenarioConfig":"{\"gherkinText\":\"Feature: BundleWatch\\n  Scenario: Title check\\n    Given заголовок страницы равен BundleWatch — JavaScript bundle size checks for CI\\n    Then элемент (h1) виден\"}"}' \
  | grep -o '"jobId":"[^"]*"' | cut -d'"' -f4)
echo "JOB_ID=$JOB_ID"
for i in $(seq 1 30); do
  S=$(curl -s http://localhost:8080/api/v1/runs/$JOB_ID -H "X-API-Key: $API_KEY")
  ST=$(echo "$S" | grep -o '"status":"[^"]*"' | head -1 | cut -d'"' -f4)
  echo "[$i] $ST"
  case "$ST" in SUCCESS|FAILED|CANCELLED) echo "$S" | python3 -m json.tool; break;; esac
  sleep 2
done
```

Ожидаем: `status: SUCCESS`, `errorCount: 0`, `steps[0].action = "assertTitle"`,
`steps[0].featureName = "BundleWatch"`, `steps[0].scenarioName = "Title check"`,
`steps[0].scenarioIndex = 0`, `steps[1].action = "assertVisible"`,
`steps[0].gherkinLine` содержит `Given заголовок страницы равен…`,
`seed` на верхнем уровне и в `report.summary.seed` — не `null`.

**Проверка 2 — нераспознанный шаг → unresolved:**

```bash
JOB_ID=$(curl -s -X POST http://localhost:8080/api/v1/runs \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d '{"url":"https://bundlewatch.io/","scenarioType":"BDD_AI","scenarioConfig":"{\"gherkinText\":\"Feature: X\\n  Scenario: Y\\n    Given user enters \\\"admin\\\" into login field\"}"}' \
  | grep -o '"jobId":"[^"]*"' | cut -d'"' -f4)
echo "JOB_ID=$JOB_ID"
for i in $(seq 1 30); do
  S=$(curl -s http://localhost:8080/api/v1/runs/$JOB_ID -H "X-API-Key: $API_KEY")
  ST=$(echo "$S" | grep -o '"status":"[^"]*"' | head -1 | cut -d'"' -f4)
  echo "[$i] $ST"
  case "$ST" in SUCCESS|FAILED|CANCELLED) echo "$S" | python3 -m json.tool; break;; esac
  sleep 2
done
```

Ожидаем: `status: FAILED`, `errorCount: 1`, `steps[0].action = "unresolved"`,
`steps[0].errors = ["Команда не распознана"]`, `featureName = "X"`, `scenarioName = "Y"`,
`scenarioIndex = 0`.

**Проверка 3 — Scenario Outline + Examples:**

```bash
JOB_ID=$(curl -s -X POST http://localhost:8080/api/v1/runs \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d '{"url":"https://bundlewatch.io/","scenarioType":"BDD_AI","scenarioConfig":"{\"gherkinText\":\"Feature: Outline\\n  Scenario Outline: T\\n    Given заголовок страницы равен <t>\\n    Examples:\\n      | t |\\n      | A |\\n      | B |\"}"}' \
  | grep -o '"jobId":"[^"]*"' | cut -d'"' -f4)
echo "JOB_ID=$JOB_ID"
for i in $(seq 1 30); do
  S=$(curl -s http://localhost:8080/api/v1/runs/$JOB_ID -H "X-API-Key: $API_KEY")
  ST=$(echo "$S" | grep -o '"status":"[^"]*"' | head -1 | cut -d'"' -f4)
  echo "[$i] $ST"
  case "$ST" in SUCCESS|FAILED|CANCELLED) echo "$S" | python3 -m json.tool; break;; esac
  sleep 2
done
```

Ожидаем: `steps = 2`, `steps[0].scenarioIndex = 0`, `steps[1].scenarioIndex = 1`,
`steps[0].scenarioName = "T"`, `steps[1].scenarioName = "T"`,
`steps[0].featureName = "Outline"`, `steps[1].featureName = "Outline"`,
`steps[0].gherkinLine` содержит `A`, `steps[1].gherkinLine` содержит `B`,
оба `failed` с `expected`/`actual` (если заголовок не совпал) — это нормально,
проверяем именно разворачивание и индексы.

**Проверка 4 — Background:**

```bash
JOB_ID=$(curl -s -X POST http://localhost:8080/api/v1/runs \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d '{"url":"https://bundlewatch.io/","scenarioType":"BDD_AI","scenarioConfig":"{\"gherkinText\":\"Feature: BG\\n  Background:\\n    Given заголовок страницы равен BundleWatch — JavaScript bundle size checks for CI\\n  Scenario: A\\n    Then элемент (h1) виден\\n  Scenario: B\\n    Then элемент (body) виден\"}"}' \
  | grep -o '"jobId":"[^"]*"' | cut -d'"' -f4)
echo "JOB_ID=$JOB_ID"
for i in $(seq 1 30); do
  S=$(curl -s http://localhost:8080/api/v1/runs/$JOB_ID -H "X-API-Key: $API_KEY")
  ST=$(echo "$S" | grep -o '"status":"[^"]*"' | head -1 | cut -d'"' -f4)
  echo "[$i] $ST"
  case "$ST" in SUCCESS|FAILED|CANCELLED) echo "$S" | python3 -m json.tool; break;; esac
  sleep 2
done
```

Ожидаем: `steps = 4`, `steps[0].featureName = "BG"`, `steps[0].scenarioName = "A"`,
`steps[0].scenarioIndex = 0`, `steps[1]` — те же `A`/`0`,
`steps[2].featureName = "BG"`, `steps[2].scenarioName = "B"`,
`steps[2].scenarioIndex = 1`, `steps[3]` — те же `B`/`1`.

**Проверка 5 — seed-перезапуск:**

```bash
JOB_ID=4b925076-7ba8-418a-bfe5-399bf1f7f6f4
SEED=$(curl -s http://localhost:8080/api/v1/runs/$JOB_ID -H "X-API-Key: $API_KEY" \
  | grep -o '"seed":"[^"]*"' | head -1 | cut -d'"' -f4)
echo "SEED=$SEED"

JOB_ID_NEW=$(curl -s -X POST http://localhost:8080/api/v1/runs \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d "{\"url\":\"\",\"scenarioType\":\"BDD_AI\",\"scenarioConfig\":\"{\\\"seed\\\":$SEED}\"}" \
  | grep -o '"jobId":"[^"]*"' | cut -d'"' -f4)
echo "JOB_ID_NEW=$JOB_ID_NEW"
for i in $(seq 1 30); do
  S=$(curl -s http://localhost:8080/api/v1/runs/$JOB_ID_NEW -H "X-API-Key: $API_KEY")
  ST=$(echo "$S" | grep -o '"status":"[^"]*"' | head -1 | cut -d'"' -f4)
  echo "[$i] $ST"
  case "$ST" in SUCCESS|FAILED|CANCELLED) echo "$S" | python3 -m json.tool; break;; esac
  sleep 2
done
```

Ожидаем: `status: SUCCESS`, `errorCount: 0`, `report.summary.seed = $SEED`,
`report.summary.configSource = "SEED_RUN"`, `seed` на верхнем уровне = `$SEED`,
шаги — те же, что в исходной задаче.

**Проверка 6 — seed-ошибки (негативные):**

```bash
# 6.1. Несуществующий seed → 404 SEED_NOT_FOUND
curl -s -X POST http://localhost:8080/api/v1/runs \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d '{"url":"","scenarioType":"BDD_AI","scenarioConfig":"{\"seed\":1}"}'
echo

# 6.2. Seed + лишнее поле → 400 SEED_ONLY_FIELD
SEED=$(curl -s http://localhost:8080/api/v1/runs/4b925076-7ba8-418a-bfe5-399bf1f7f6f4 \
  -H "X-API-Key: $API_KEY" | grep -o '"seed":"[^"]*"' | head -1 | cut -d'"' -f4)
curl -s -X POST http://localhost:8080/api/v1/runs \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d "{\"url\":\"\",\"scenarioType\":\"BDD_AI\",\"scenarioConfig\":\"{\\\"seed\\\":$SEED,\\\"gherkinText\\\":\\\"x\\\"}\"}"
echo

# 6.3. Seed от BDD_AI, но запущен как MONKEY → 400 SEED_SCENARIO_MISMATCH
SEED=$(curl -s http://localhost:8080/api/v1/runs/4b925076-7ba8-418a-bfe5-399bf1f7f6f4 \
  -H "X-API-Key: $API_KEY" | grep -o '"seed":"[^"]*"' | head -1 | cut -d'"' -f4)
curl -s -X POST http://localhost:8080/api/v1/runs \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d "{\"url\":\"\",\"scenarioType\":\"MONKEY\",\"scenarioConfig\":\"{\\\"seed\\\":$SEED}\"}"
echo
```

Ожидаем:

- 6.1 → `{"status":404,"error":"SEED_NOT_FOUND","message":"У вас нет задачи с таким seed",...}`
- 6.2 → `{"status":400,"error":"SEED_ONLY_FIELD",...}`
- 6.3 → `{"status":400,"error":"SEED_SCENARIO_MISMATCH","message":"Этот seed относится к сценарию BDD_AI, а выбран MONKEY. Выберите сценарий BDD_AI",...}`

**Проверка 7 — регрессия BDD (legacy, без AI):**

```bash
curl -s -X POST http://localhost:8080/api/v1/bdd/validate \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d '{"stepsText":"заголовок страницы равен BundleWatch"}'
```

Ожидаем: `{"valid":true,"format":"PLAIN",...}`.

**Проверка 8 — AI-генерация JSON-плана (1.4b):**

```bash
LLM_ID=$(docker compose exec -T db psql -U postgres -d web_evaluator -t -c \
  "SELECT llm_model_id FROM user_active_ai_model WHERE user_id = (SELECT id FROM users WHERE username='admin');" \
  | tr -d '[:space:]')
echo "LLM_ID=$LLM_ID"

JOB_ID=$(curl -s -X POST http://localhost:8080/api/v1/runs \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d "{\"url\":\"https://bundlewatch.io/\",\"scenarioType\":\"BDD_AI\",\"scenarioConfig\":\"{\\\"gherkinText\\\":\\\"Feature: AI\\\\n  Scenario: Plan\\\\n    Given пользователь открывает страницу руководства\\\",\\\"aiOptions\\\":{\\\"llmModelId\\\":\\\"$LLM_ID\\\",\\\"enableAiStepGeneration\\\":true}}\"}" \
  | grep -o '"jobId":"[^"]*"' | cut -d'"' -f4)
echo "JOB_ID=$JOB_ID"
for i in $(seq 1 30); do
  S=$(curl -s http://localhost:8080/api/v1/runs/$JOB_ID -H "X-API-Key: $API_KEY")
  ST=$(echo "$S" | grep -o '"status":"[^"]*"' | head -1 | cut -d'"' -f4)
  echo "[$i] $ST"
  case "$ST" in SUCCESS|FAILED|CANCELLED) echo "$S" | python3 -m json.tool; break;; esac
  sleep 2
done
```

Ожидаем: `steps[0].action = "plan"` (не `unresolved`); шаг `success` или
`failed` — в зависимости от того, что сгенерировал LLM; в логах — один вызов LLM.
`LLM_ID` должен быть задан (модель выбрана в профиле admin); если пусто —
сначала выберите LLM-модель в профиле.

**Проверка 9 — кэш AI-плана (1.4b):**

Повторить запуск с тем же `gherkinText` и `aiOptions` (`LLM_ID` тот же):

```bash
JOB_ID2=$(curl -s -X POST http://localhost:8080/api/v1/runs \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d "{\"url\":\"https://bundlewatch.io/\",\"scenarioType\":\"BDD_AI\",\"scenarioConfig\":\"{\\\"gherkinText\\\":\\\"Feature: AI\\\\n  Scenario: Plan\\\\n    Given пользователь открывает страницу руководства\\\",\\\"aiOptions\\\":{\\\"llmModelId\\\":\\\"$LLM_ID\\\",\\\"enableAiStepGeneration\\\":true}}\"}" \
  | grep -o '"jobId":"[^"]*"' | cut -d'"' -f4)
echo "JOB_ID2=$JOB_ID2"
for i in $(seq 1 30); do
  S=$(curl -s http://localhost:8080/api/v1/runs/$JOB_ID2 -H "X-API-Key: $API_KEY")
  ST=$(echo "$S" | grep -o '"status":"[^"]*"' | head -1 | cut -d'"' -f4)
  echo "[$i] $ST"
  case "$ST" in SUCCESS|FAILED|CANCELLED) echo "$S" | python3 -m json.tool; break;; esac
  sleep 2
done
```

Ожидаем: тот же `action: "plan"`, в логах нет нового вызова LLM (кэш
сработал), `last_used_at` в `step_definitions_registry` обновился.

**Проверка 10 — `step_definitions_registry`:**

```bash
docker compose exec db psql -U postgres -d web_evaluator -c \
  "SELECT id, step_type, source, LEFT(definition_ref, 80) AS def, confidence, prompt_version, definition_version, last_used_at FROM step_definitions_registry WHERE source='AI_GENERATED' ORDER BY created_at DESC LIMIT 5;"
```

Ожидаем: запись с `source = AI_GENERATED`, `prompt_version = bdd-ai-plan-v1`,
`definition_version = 1`, `last_used_at` обновлён после второго запуска.

**Проверка 11 — логи приложения:**

```bash
docker compose logs app 2>&1 | grep -iE "No engine|ERROR|Exception|BDD AI pre-run|LLM plan generation" | tail -40
```

Ожидаем: нет `No engine for scenario type: BDD_AI`, нет необработанных
`Exception`. Строки `BDD AI pre-run: Gherkin parse errors: …` — допустимы
(например, на невалидном Gherkin). Строки `LLM plan generation failed: …` —
допустимы (LLM вернул невалидный JSON → шаг `unresolved`).

**Проверка 12 — preview, распознаваемые шаги:**

```bash
curl -s -X POST http://localhost:8080/api/v1/bdd-ai/preview \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d '{"gherkinText":"Feature: F\n  Scenario: S\n    Given заголовок страницы равен Hello\n    When нажимаю на кнопку (#login)"}' \
  | python3 -m json.tool
```
Ожидаем: valid: true, steps[0].mappingStatus = "FOUND" / action = "assertTitle",
steps[1].mappingStatus = "FOUND" / action = "click" / plannedLocator = "#login".

**Проверка 13 — preview, нераспознанный шаг:**

```bash
curl -s -X POST http://localhost:8080/api/v1/bdd-ai/preview \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d '{"gherkinText":"Feature: F\n  Scenario: S\n    Given unknown phrase here"}' \
  | python3 -m json.tool
```
Ожидаем: mappingStatus = "NEEDS_AI", plannedLocator = "будет сгенерирован",
action = null.

**Проверка 14 — preview, пустой текст:**

```bash
curl -s -X POST http://localhost:8080/api/v1/bdd-ai/preview \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d '{"gherkinText":""}' | python3 -m json.tool
```
Ожидаем: valid: false, errors: ["Пустой gherkinText"].

**Проверка 15 — BDD pre-run (smartConfigPreRun + fuzzInputs), Outline + LLM:**

```bash
LLM_ID=$(docker compose exec -T db psql -U postgres -d web_evaluator -t -c \
  "SELECT llm_model_id FROM user_active_ai_model WHERE user_id = (SELECT id FROM users WHERE username='admin');" \
  | tr -d '[:space:]')
JOB_ID=$(curl -s -X POST http://localhost:8080/api/v1/runs \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d "{\"url\":\"https://bundlewatch.io/\",\"scenarioType\":\"BDD_AI\",\"scenarioConfig\":\"{\\\"gherkinText\\\":\\\"Feature: PreRun\\\\n  Scenario Outline: Title check\\\\n    Given заголовок страницы равен <t>\\\\n    Examples:\\\\n      | t |\\\\n      | BundleWatch — JavaScript bundle size checks for CI |\",\\\"aiOptions\\\":{\\\"llmModelId\\\":\\\"$LLM_ID\\\",\\\"smartConfigPreRun\\\":true,\\\"fuzzInputs\\\":true}}\"}" \
  | grep -o '"jobId":"[^"]*"' | cut -d'"' -f4)
echo "JOB_ID=$JOB_ID"
for i in $(seq 1 30); do
  S=$(curl -s http://localhost:8080/api/v1/runs/$JOB_ID -H "X-API-Key: $API_KEY")
  ST=$(echo "$S" | grep -o '"status":"[^"]*"' | head -1 | cut -d'"' -f4)
  echo "[$i] $ST"
  case "$ST" in SUCCESS|FAILED|CANCELLED) echo "$S" | python3 -m json.tool; break;; esac
  sleep 2
done
```
Ожидаем: totalSteps > 1 (original row + N новых из additionalExamples,
обычно 5–16); configSource: "AI_ZERO_SHOT"; в effectiveConfig есть
additionalExamples с edge-cases/SQL/XSS/emoji/длинной строкой/китайским/RTL;
в логах — BDD pre-run: generated additionalExamples for 1 outline(s).

**Проверка 16 — BDD-промпт с гипотезой (VLM):**

```bash
VLM_ID=$(docker compose exec -T db psql -U postgres -d web_evaluator -t -c \
  "SELECT vlm_model_id FROM user_active_ai_model WHERE user_id = (SELECT id FROM users WHERE username='admin');" \
  | tr -d '[:space:]')
JOB_ID=$(curl -s -X POST http://localhost:8080/api/v1/runs \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d "{\"url\":\"https://bundlewatch.io/\",\"scenarioType\":\"BDD_AI\",\"scenarioConfig\":\"{\\\"gherkinText\\\":\\\"Feature: FailTest\\\\n  Scenario: WillFail\\\\n    Given заголовок страницы равен WRONG_TITLE\",\\\"aiOptions\\\":{\\\"vlmModelId\\\":\\\"$VLM_ID\\\",\\\"vlmFailureValidation\\\":true}}\"}" \
  | grep -o '"jobId":"[^"]*"' | cut -d'"' -f4)
echo "JOB_ID=$JOB_ID"
for i in $(seq 1 30); do
  S=$(curl -s http://localhost:8080/api/v1/runs/$JOB_ID -H "X-API-Key: $API_KEY")
  ST=$(echo "$S" | grep -o '"status":"[^"]*"' | head -1 | cut -d'"' -f4)
  echo "[$i] $ST"
  case "$ST" in SUCCESS|FAILED|CANCELLED) echo "$S" | python3 -m json.tool; break;; esac
  sleep 2
done
```
Ожидаем: status: FAILED; steps[0].errors содержит [VLM] … (гипотеза: WRONG_DATA)
(или другой валидный класс — UI_CHANGED/REAL_REGRESSION).

**Проверка 17 — BDD AI-summary:**

```bash
JOB_ID=$(curl -s -X POST http://localhost:8080/api/v1/runs \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d "{\"url\":\"https://bundlewatch.io/\",\"scenarioType\":\"BDD_AI\",\"scenarioConfig\":\"{\\\"gherkinText\\\":\\\"Feature: Summary\\\\n  Scenario: T\\\\n    Given заголовок страницы равен WRONG_TITLE\",\\\"aiOptions\\\":{\\\"llmModelId\\\":\\\"$LLM_ID\\\",\\\"reproducibleReportPostRun\\\":true}}\"}" \
  | grep -o '"jobId":"[^"]*"' | cut -d'"' -f4)
echo "JOB_ID=$JOB_ID"
for i in $(seq 1 30); do
  S=$(curl -s http://localhost:8080/api/v1/runs/$JOB_ID -H "X-API-Key: $API_KEY")
  ST=$(echo "$S" | grep -o '"status":"[^"]*"' | head -1 | cut -d'"' -f4)
  echo "[$i] $ST"
  case "$ST" in SUCCESS|FAILED|CANCELLED) echo "$S" | python3 -m json.tool; break;; esac
  sleep 2
done
```
Ожидаем: report.summary.aiSummary — непустая строка на русском,
с фокусом на Gherkin-строке упавшего шага.

**Проверка 18 — `finalScreenshot=false` (дефолт), поле отсутствует:**

```bash
JOB_ID=$(curl -s -X POST http://localhost:8080/api/v1/runs \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d '{"url":"https://bundlewatch.io/","scenarioType":"BDD_AI","scenarioConfig":"{"gherkinText":"Feature: F\n  Scenario: S\n    Given заголовок страницы равен BundleWatch — JavaScript bundle size checks for CI"}'}' \
  | grep -o '"jobId":"[^"]*"' | cut -d'"' -f4)
for i in $(seq 1 30); do
  S=$(curl -s http://localhost:8080/api/v1/runs/$JOB_ID -H "X-API-Key: $API_KEY")
  ST=$(echo "$S" | grep -o '"status":"[^"]*"' | head -1 | cut -d'"' -f4)
  case "$ST" in SUCCESS|FAILED|CANCELLED) break;; esac
  sleep 2
done
echo "$S" | python3 -c "
import json,sys
d = json.load(sys.stdin)
fsu = d.get('report',{}).get('summary',{}).get('finalScreenshotUrl')
print('finalScreenshotUrl =', fsu)
"
```
Ожидаем: finalScreenshotUrl = None (поле отсутствует в JSON).

**Проверка 19 — finalScreenshot=true, URL заполнен:**

```bash
JOB_ID2=$(curl -s -X POST http://localhost:8080/api/v1/runs \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d '{"url":"https://bundlewatch.io/","scenarioType":"BDD_AI","scenarioConfig":"{"gherkinText":"Feature: F\n  Scenario: S\n    Given заголовок страницы равен BundleWatch — JavaScript bundle size checks for CI","aiOptions":{"finalScreenshot":true}}'}' \
  | grep -o '"jobId":"[^"]*"' | cut -d'"' -f4)
for i in $(seq 1 30); do
  S=$(curl -s http://localhost:8080/api/v1/runs/$JOB_ID2 -H "X-API-Key: $API_KEY")
  ST=$(echo "$S" | grep -o '"status":"[^"]*"' | head -1 | cut -d'"' -f4)
  case "$ST" in SUCCESS|FAILED|CANCELLED) break;; esac
  sleep 2
done
echo "$S" | python3 -c "
import json,sys
d = json.load(sys.stdin)
fsu = d.get('report',{}).get('summary',{}).get('finalScreenshotUrl')
print('finalScreenshotUrl =', (fsu or '')[:120])
"
```
Ожидаем: presigned URL (начинается с https://, содержит final_screenshot.png).

**Проверка 20 — GET /screenshots/final_screenshot.png:**

```bash
curl -s http://localhost:8080/api/v1/runs/$JOB_ID2/screenshots/final_screenshot.png \
  -H "X-API-Key: $API_KEY"
echo
```
Ожидаем: {"url": "https://..."}.

**Проверка 21 — регрессия step_N_screenshot.png:**

```bash
JOB_ID3=$(curl -s -X POST http://localhost:8080/api/v1/runs \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d '{"url":"https://bundlewatch.io/","scenarioType":"BDD_AI","scenarioConfig":"{"gherkinText":"Feature: F\n  Scenario: S\n    Given заголовок страницы равен WRONG_TITLE"}'}' \
  | grep -o '"jobId":"[^"]*"' | cut -d'"' -f4)
for i in $(seq 1 30); do
  S=$(curl -s http://localhost:8080/api/v1/runs/$JOB_ID3 -H "X-API-Key: $API_KEY")
  ST=$(echo "$S" | grep -o '"status":"[^"]*"' | head -1 | cut -d'"' -f4)
  case "$ST" in SUCCESS|FAILED|CANCELLED) break;; esac
  sleep 2
done
curl -s http://localhost:8080/api/v1/runs/$JOB_ID3/screenshots/step_1_screenshot.png \
  -H "X-API-Key: $API_KEY"
echo
```
Ожидаем: {"url": "https://..."}.

**Проверка 22 — регрессия MONKEY_AI (плоский список):**

```bash
JOB_ID4=$(curl -s -X POST http://localhost:8080/api/v1/runs \
  -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" \
  -d '{"url":"https://bundlewatch.io/","scenarioType":"MONKEY_AI","scenarioConfig":"{"totalActions":3,"maxDurationSeconds":10}'}' \
  | grep -o '"jobId":"[^"]*"' | cut -d'"' -f4)
for i in $(seq 1 30); do
  S=$(curl -s http://localhost:8080/api/v1/runs/$JOB_ID4 -H "X-API-Key: $API_KEY")
  ST=$(echo "$S" | grep -o '"status":"[^"]*"' | head -1 | cut -d'"' -f4)
  case "$ST" in SUCCESS|FAILED|CANCELLED) break;; esac
  sleep 2
done
echo "$S" | python3 -c "
import json,sys
d = json.load(sys.stdin)
steps = d.get('report',{}).get('steps',[])
has_hier = any(s.get('featureName') or s.get('scenarioName') for s in steps)
print('has_hierarchy =', has_hier)
"
```
Ожидаем: has_hierarchy = False (плоский список — обратная совместимость).

**Проверка 23 — иерархия в отчёте BDD-AI (браузер, F12 → Elements):**

Открыть `https://www.testuiapp.ru/admin/job.html?id=$JOB_ID2`:

- таблица шагов: строка Feature: F → строка Scenario: S → вложенный шаг;
- в блоке «Артефакты» — кнопка «📷 Финальный скриншот»; клик открывает presigned URL скриншота;
- для Outline с несколькими Examples — строки Scenario: T и Scenario: T #1, #2… (только если имя повторяется);
- для MONKEY_AI ($JOB_ID4) — плоский список без Feature: / Scenario:

11. Известные особенности и ограничения

- Английский Gherkin сейчас даёт `unresolved`, т.к. `bdd-steps.json` содержит
  русские ключевые слова. Это ожидаемо; AI-генерация плана (`enableAiStepGeneration`)
  решает проблему.
- `additionalExamples` генерируются LLM даже при `smartConfigPreRun=true` без
  `fuzzInputs` — формат тот же (`additionalExamples`). Если `fuzzInputs=true` —
  LLM добавляет edge-cases (SQL/XSS/emoji/длинные/unicode/RTL). Фильтр
  `reasoning` — только array-значения в `additionalExamples`.
- `preRun` не вызывается, если в Gherkin нет `Scenario Outline` — fuzz/smart
  pre-run без Outline возвращает null (pipeline вызовет `SmartConfigService.plan`
  monkey-версия — результат отбрасывается `BddAiBackend.mergeConfig`).
- `preview` эндпоинт не проверяет URL / `UrlSecurityPolicy` — на вход только
  `gherkinText`; LLM не вызывается; для AI-генерации планов — только реальный
  `POST /api/v1/runs` с `aiOptions.enableAiStepGeneration=true`.
- `PostRunService.buildValidationPrompt` выбирает BDD-промпт при
  `StepDescriber.isBdd() == true`; `MonkeyAiBackend.stepDescriber()` возвращает
  `isBdd() = false` (default), поэтому MONKEY_AI-промпты не изменились.
- `finalScreenshot` работает: при `aiOptions.finalScreenshot=true` хук снимает
  скриншот в `onBeforeClose` (`final_screenshot.png`), URL — в
  `summary.finalScreenshotUrl`; при `false` — не снимает (поле в JSON отсутствует).
- Иерархия: `renderStepsHierarchy` группирует Feature → Scenario → Step, только
  если у шагов есть `featureName`/`scenarioName` (BDD-AI). MONKEY / MONKEY_AI /
  BDD legacy — плоский список (обратная совместимость). Суффикс #N у
  Scenario: name — только при повторении имени (Scenario Outline с несколькими
  Examples). Служебные шаги (loop_breaker, visual_audit без
  featureName/scenarioName) — отдельная группа «Служебные шаги» в конце.
- `RunController.SCREENSHOT_FILE` пропускает `final_screenshot.png` без номера
  (`^(step|audit|final)(_\d+)?_screenshot\.png$`); `step_N_screenshot.png` и
  `audit_N_screenshot.png` — как раньше.
- `run-bdd-ai.html` — статическая форма с моками, к API не подключена —
  этап 1.8.
- `ScenarioRegistry` ищет бин по имени `<scenarioType.name().toLowerCase()>ScenarioEngine`
  — для `BDD_AI` это `bdd_aiScenarioEngine`; бин создаётся из `BddAiScenarioEngine`.
  Если бина нет в контексте, задача падает с `No engine for scenario type: BDD_AI`.
- `seed` сохраняется в `jobs.seed` (`JobWorker`), отдаётся в `JobResponse.seed`
  и `report.summary.seed`. Seed-перезапуск берёт `request_params` (включая
  `gherkinText` и `aiOptions`) из исходной задачи.
- `Credentials` в seed-перезапуске вводятся заново — из исходной задачи не
  берутся.
- `DuringRunHook` перенесён в `ai-pipeline/port` — общий для `MONKEY_AI` и
  `BDD-AI`. Если в `scenario-monkey` остался старый `DuringRunHook.java` — удалить;
  иначе дубль класса.
- `JobWorker.processNextJob` вызывает `ScenarioRegistry.get(job.getScenarioType())`
  — исключение `IllegalArgumentException("No engine for scenario type: …")`
  перехватывается в `catch (Exception e)` → job помечается `FAILED` с
  `error = e.getMessage()`. Это ожидаемое поведение для отсутствующего движка.
- `BddScenarioEngine.perform` — `action = "plan"` идёт через
  `BddPlanExecutor`; остальные `action` — legacy-переключатель (не изменён).
  Поддерживаемые `action` в legacy: `click`, `doubleClick`, `hover`, `fill`,
  `pressKey`, `pressEnter`, `selectOption`, `check`, `uncheck`, `dragAndDrop`,
  `scroll`, `goBack`, `reload`, `waitForLoadState`, `wait`, `assertTitle`,
  `assertUrl`, `assertText`, `assertInputValue`, `assertVisible`.
- `BddScenarioStep` — `@SuperBuilder(toBuilder = true)` (как в `ScenarioStep`
  и `MonkeyScenarioStep`); без `toBuilder = true` `bs.toBuilder()` в
  `BddAiBackend.applyFailureReasons` не работает.
- `StepDefinitionNormalizer` больше не свёртывает значения в `<str>`/`<arg>`/`<num>`/`<ph>` — ключ кэша теперь по полной нормализованной фразе. Это гарантирует разные JSON-планы для разных `Examples` (см. 1.4b). Плата — меньше переиспользования кэша между разными значениями (`user enters "admin"` vs `user enters "wrong"` вызывают LLM отдельно).
- **LLM-генерация планов зависит от `pageSignature`.** Если `pageSignature` не собрался (например, ошибка навигации при сборе), LLM угадывает селекторы — таймауты. Это fallback-поведение, не баг.
- **`navigate` в JSON-плане** — LLM генерирует для шагов «открыл страницу X». `BddPlanExecutor` выполняет `page.navigate(url)`. Каждая строка `Examples` переоткрывает страницу заново (пошаговая изоляция), что увеличивает общее время прогона.
- **`BddAiDuringRunHook` loop breaker** — срабатывает после 5 неизменных DOM/URL; создаёт шаг `loop_breaker` с `action="escape"|"close_modal"|"go_back"|"reload"`, `status="success"`, `errors=[<действие>]` (имя действия, не ошибка), `featureName=null`, `scenarioName=null`. В `errorCount` не входит; в `job.js` выводится в отдельной группе «Служебные шаги».
- **HTML-отчёт** единый для всех сценариев — pretty JSON + HTML-escape. Старая таблица `# | Action | Status | URL` удалена.
- **`finalScreenshotUrl`** — presigned URL (TTL 1 час), отдаётся в `report.summary.finalScreenshotUrl`; скачивание — через `GET /api/v1/runs/{jobId}/screenshots/final_screenshot.png` (свежий presigned URL, ссылка не протухает).
- **`JobResponse.ReportData.artifacts`** (правка 1.8a) — `htmlReport` теперь реально прокидывается в API; `job.js` показывает кнопку «📄 Открыть HTML-отчёт» по presigned URL (раньше был унаследованный баг — поле не заполнялось).

12. История коммитов (Этап 1)

| Подэтап | Коммит |
|---|---|
| 1.1 + 1.2 | `feat(bdd-ai): add BDD_AI scenario type and Gherkin AST parser` |
| 1.3 | `feat(bdd-ai): add step definitions registry` |
| 1.4a | `feat(bdd-ai): add BddAiScenarioEngine, BddAiBackend, BddAiSeedRunPolicy and BddAiDuringRunHook` |
| 1.4a fix | `fix(bdd-ai): expose BDD hierarchy fields and seed in job response` |
| 1.4b | `feat(bdd-ai): hybrid step resolution with AI plan generation and registry cache` |
| 1.5 + 1.6 | `feat(bdd-ai): add BDD pre-run, BDD-specific post-run prompts and dry-run preview endpoint` |
| 1.5 fix | `fix(bdd-ai): read effectiveConfig in preProcessGherkin and filter additionalExamples` |
| 1.7 | `feat(bdd-ai): add feature/scenario hierarchy in report and finalScreenshot flag` |
| 1.4b fix 1 | `feat(bdd-ai): pass pageSignature to LLM for AI step plan generation` |
| 1.4b fix 2 | `feat(bdd-ai): add URL assertions to plan executor and improve LLM prompt for open-page and URL checks` |
| 1.4b fix 3 | `fix(bdd-ai): preserve quoted values in StepDefinitionNormalizer cache key` |
| 1.4b fix 4 | `fix(bdd-ai): generate navigate for Given open-page steps in AI plans (multi-Example semantics)` |
| 1.8a | `fix(bdd-ai): expose artifacts in JobResponse and use presigned HTML report URL` |
| 1.8b | `feat(bdd-ai): integrate BDD-AI into run form, preview button and fix HTML report artifacts` |
| 1.7 + 1.8 polish | `feat(bdd-ai): pretty JSON HTML report with HTML-escape and clearer unresolved step message` |
13. Ссылки

- `PROJECT_STRUCTURE.md` — общая карта проекта.
- `scenario-bdd/README.md` — legacy BDD (без AI).
- `scenario-monkey/README_AI.md` — MONKEY-AI (образец AI-сценария, на который
  ориентировался BDD-AI по структуре).
- `ai-pipeline/` — общий AI-пайплайн (AiScenarioPipeline, PostRunService,
  порты `AiScenarioBackend`, `DuringRunHook`, `StepDescriber`, `RagSearchPort`,
  `JobDataPort`).
- `api/.../controller/BddAiController.java` — `POST /api/v1/bdd-ai/preview`.