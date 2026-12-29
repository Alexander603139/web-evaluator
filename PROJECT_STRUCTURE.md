# Структура проекта Web Evaluator

```
web_evaluator/
├── admin-ui/                      # Статическая админ-панель (HTML/CSS/JS, вне Gradle, раздаётся Nginx)
│   ├── README.md
│   ├── css/style.css
│   ├── js/                        # api.js, login.js, dashboard.js, run.js, job.js, profile.js, users.js, ai-models.js
│   ├── index.html
│   ├── login.html
│   ├── dashboard.html
│   ├── run.html
│   ├── job.html
│   ├── profile.html
│   ├── privacy.html
│   ├── terms.html
│   └── users.html
│
├── ai-gateway/                    # Интеграция с AI-провайдерами (чат, эмбеддинги, активная модель, smart-config)
│   ├── build.gradle
│   └── src/main/java/com/webevaluator/ai/gateway/
│       ├── AiGatewayConfig.java
│       ├── exception/EmbeddingException.java
│       ├── model/                 # AiModelConfig, EffectiveConfig, NewAiModel, TextKind
│       └── service/               # ActiveModelProvider, AiModelService, ChatService, EmbeddingService, SmartConfigService
│
├── api/                           # REST-контроллеры, DTO и обработка ошибок
│   ├── build.gradle
│   └── src/main/java/com/webevaluator/api/
│       ├── ApiConfig.java
│       ├── controller/            # AiModelController, ArtifactController, RagReindexController, RunController, UserController
│       ├── dto/                   # JobResponse, RunRequest, RunResponse
│       └── handler/GlobalExceptionHandler.java
│
├── app/                           # Точка входа Spring Boot, конфигурация и миграции
│   ├── build.gradle
│   └── src/main/
│       ├── java/com/webevaluator/
│       │   ├── WebEvaluatorApplication.java
│       │   └── app/config/JacksonConfig.java
│       └── resources/
│           ├── application.yml
│           └── db/migration/      # Flyway-миграции V1–V11
│               ├── V1__init.sql
│               ├── V2__domain_tables.sql
│               ├── V3__make_user_id_nullable.sql
│               ├── V4__auth_enhancements.sql
│               ├── V5__add_comments_and_saved_jobs.sql
│               ├── V6__add_seed_column.sql
│               ├── V7__ai_models.sql
│               ├── V8__make_dimension_nullable.sql
│               ├── V9__ai_features_and_active_models.sql
│               ├── V10__rag_foundation.sql
│               └── V11__add_monkey_ai_scenario_type.sql
│
├── auth/                          # JWT + API-ключи, аутентификация
│   ├── README.md
│   ├── build.gradle
│   └── src/main/java/com/webevaluator/auth/
│       ├── AuthConfig.java
│       ├── config/AuthSecurityConfig.java
│       ├── controller/            # ApiKeyController, AuthController
│       ├── dto/                   # ApiKeyResponse, LoginRequest, TokenResponse
│       ├── init/AdminInitializer.java
│       ├── repository/            # ApiKeyRepository, CredentialRepository, RefreshTokenRepository, UserRepository
│       ├── security/              # ApiKeyAuthenticationFilter, JwtAuthenticationFilter, JwtTokenProvider
│       └── service/ApiKeyService.java
│
├── core/                          # Ядро: доменные модели, интерфейсы, репозитории
│   ├── build.gradle
│   └── src/
│       ├── main/java/com/webevaluator/core/
│       │   ├── CoreConfig.java
│       │   ├── domain/            # AiModel, ApiKey, Credential, CredentialType, FileMeta, Job, JobStatus, RagReindexStatus, RefreshToken, Report, Role, SavedJob, Scenario, ScenarioType, User, UserActiveAiModel
│       │   ├── exception/SecurityPolicyViolationException.java
│       │   ├── repository/        # AiModelRepository, FileRepository, RagReindexStatusRepository, SavedJobRepository, ScenarioRepository, UserActiveAiModelRepository
│       │   ├── scenario/          # ScenarioContext, ScenarioEngine, ScenarioResult, ScenarioStep
│       │   ├── security/          # EncryptionService, UrlSecurityPolicy
│       │   └── storage/           # ArtifactUploader, VectorRecord, VectorStorageRepository
│       └── test/java/com/webevaluator/core/domain/
│           ├── JobTest.java
│           └── UserTest.java
│
├── crawler/                       # Заготовка модуля обхода страниц
│   ├── build.gradle
│   └── src/main/java/com/webevaluator/crawler/CrawlerConfig.java
│
├── credentials/                   # DTO эфемерных учётных данных
│   ├── README.md
│   ├── build.gradle
│   └── src/main/java/com/webevaluator/credentials/
│       ├── Credential.java
│       └── CredentialType.java
│
├── gradle/wrapper/                # Gradle wrapper (Gradle 9.7.1)
│   ├── gradle-wrapper.jar
│   └── gradle-wrapper.properties
│
├── landing/                       # Статическая лендинг-страница (нигде в проекте не ссылается)
│   ├── favicon.svg
│   ├── index.html
│   └── robots.txt
│
├── oracle/                        # Заготовка модуля валидации результатов
│   ├── build.gradle
│   └── src/main/java/com/webevaluator/oracle/OracleConfig.java
│
├── orchestrator/                  # Связующий модуль: жизненный цикл задач, планировщик, воркер, RAG-сервисы, адаптеры для ai-pipeline
│   ├── README.md
│   ├── build.gradle
│   └── src/
│       ├── main/java/com/webevaluator/orchestrator/
│       │   ├── OrchestratorConfig.java
│       │   ├── aipipeline/            # RagSearchAdapter, JobDataAdapter (порты ai-pipeline)
│       │   ├── recovery/StaleJobRecovery.java
│       │   ├── repository/JobRepository.java
│       │   ├── scenario/ScenarioRegistry.java
│       │   ├── scheduler/             # JobScheduler, ArtifactCleanupScheduler
│       │   ├── service/               # FileMetaService, JobService, RagIndexService, RagReindexService, RagTextBuilder, SeedRunResolver
│       │   └── worker/JobWorker.java
│       └── test/java/com/webevaluator/orchestrator/
│           ├── recovery/StaleJobRecoveryTest.java
│           ├── service/JobServiceTest.java
│           ├── service/SeedRunResolverTest.java
│           └── worker/JobWorkerTest.java
│
├── reporting/                     # Отчёты, S3-артефакты и векторное хранилище в S3
│   ├── README.md
│   ├── README.old
│   ├── build.gradle
│   └── src/
│       ├── main/java/com/webevaluator/reporting/
│       │   ├── ReportingConfig.java
│       │   ├── config/S3Config.java
│       │   ├── repository/ReportRepository.java
│       │   └── service/           # ArtifactStorageService, ReportService, S3JsonVectorStorage
│       └── test/java/com/webevaluator/reporting/service/ReportServiceTest.java
│
├── scenario-bdd/                  # BDD-сценарии без AI (движок BddScenarioEngine реализован)
│   ├── README.md
│   ├── build.gradle
│   ├── src/main/java/com/webevaluator/scenario/bdd/
│   │   ├── BddParser.java           # разбор plain / Gherkin / JSON
│   │   ├── BddScenarioConfig.java
│   │   ├── BddScenarioEngine.java
│   │   ├── BddScenarioStep.java
│   │   ├── BddStepRegistry.java     # читает bdd-steps.json
│   │   ├── BddStepDefinition.java
│   │   ├── BddValidationResult.java
│   │   └── BddValidationService.java
│   └── src/main/resources/bdd-steps.json
│
├── scenario-exploratory/          # Конфигурация и шаг Exploratory-сценариев (движка нет)
│   ├── build.gradle
│   └── src/main/java/com/webevaluator/scenario/exploratory/
│       ├── ExploratoryScenarioConfig.java
│       └── ExploratoryScenarioStep.java
│
├── scenario-monkey/               # Monkey-тестирование: движки MONKEY и MONKEY_AI
│   ├── README.md
│   ├── README_AI.md                  # Описание сценария MONKEY_AI
│   ├── build.gradle
│   └── src/
│       ├── main/java/com/webevaluator/scenario/monkey/
│       │   ├── DuringRunHook.java
│       │   ├── MonkeyAiBackend.java          # реализация AiScenarioBackend из ai-pipeline
│       │   ├── MonkeyAiDuringRunHook.java
│       │   ├── MonkeyAiScenarioEngine.java   # бин monkey_aiScenarioEngine (ScenarioType.MONKEY_AI)
│       │   ├── MonkeyAiSeedRunPolicy.java    # бин monkey_aiSeedRunPolicy
│       │   ├── MonkeyConfig.java
│       │   ├── MonkeyScenarioConfig.java
│       │   ├── MonkeyScenarioEngine.java
│       │   └── MonkeyScenarioStep.java
│       └── test/java/com/webevaluator/scenario/monkey/MonkeyScenarioEngineTest.java
│
├── ai-pipeline/                      # Общий AI-пайплайн (pre-run, during-run, post-run) без привязки к конкретному сценарию
│   ├── build.gradle
│   └── src/main/java/com/webevaluator/aipipeline/
│       ├── port/                     # AiScenarioBackend, JobDataPort, RagSearchPort, StepDescriber
│       └── service/                  # AiScenarioPipeline, PostRunService
│
├── security/                      # URL-политики безопасности
│   ├── README.md
│   ├── build.gradle
│   └── src/
│       ├── main/java/com/webevaluator/security/DefaultUrlSecurityPolicy.java
│       └── test/java/com/webevaluator/security/DefaultUrlSecurityPolicyTest.java
│
├── ui-actions/                    # Обёртка Playwright, применение учётных данных, dHash
│   ├── README.md
│   ├── build.gradle
│   └── src/
│       ├── main/java/com/webevaluator/
│       │   ├── ui/actions/UiActionsConfig.java
│       │   └── uiactions/         # CredentialApplier, ImageDHash, NetworkError, PageError, PlaywrightActions
│       ├── test/java/com/webevaluator/uiactions/PlaywrightActionsTest.java
│       └── test/resources/test-page.html
│
├── .gigacode/                     # Служебный каталог инструментов: документация и планы
│   ├── docs/check-list-stages.md
│   └── plans/1790856595482-lucky-canyon.plan.md
├── .gigaide/                      # Служебный каталог IDE (сгенерирован, отслеживается git)
│   └── gigaide.properties
├── .github/workflows/ci.yml       # GitHub Actions: деплой на Timeweb
├── .gitattributes
├── .gitignore
├── AGENTS.md                      # Инструкции для агентов
├── build.gradle                   # Корневая сборка (Java 21, -parameters, JUnit Platform)
├── docker-compose.yml             # PostgreSQL + приложение
├── Dockerfile                     # Сборка bootJar и рантайм-образ с Playwright
├── GIGACODE.md                    # Руководство по репозиторию (частично устарело)
├── gradle.properties              # Версии зависимостей
├── gradlew / gradlew.bat          # Скрипты Gradle wrapper
├── HELP.md                        # Шаблонная справка Spring Initializr (игнорируется git)
├── opencode.json                  # Конфигурация OpenCode: провайдер timeweb-cloud и модель
├── PROJECT_STRUCTURE.md           # Этот файл
├── README.md                      # Пустой
├── run.json                       # Пример JSON-запроса
└── settings.gradle                # Подключение 15 модулей; scenario-bdd подключён
```

Каталоги `build/`, `.gradle/`, `.idea/` и внешние библиотеки IDE в структуру не включены.

## Краткое описание модулей

| Категория | Модули | Назначение |
|---|---|---|
| **Ядро** | `app`, `core`, `api`, `security` | Точка входа и конфигурация Spring Boot, доменные сущности и интерфейсы, REST-контроллеры/DTO, URL-политики |
| **Аутентификация** | `auth`, `credentials` | JWT, API-ключи, создание администратора; DTO эфемерных учётных данных |
| **Оркестрация** | `orchestrator`, `ai-pipeline`, `reporting` | Жизненный цикл задач, планировщик, воркер, RAG и переиндексация, поиск задач по seed (`orchestrator`); общий AI-пайплайн MONKEY_AI (`ai-pipeline`); отчёты, S3-артефакты и векторное хранилище (`reporting`) |
| **Сценарии** | `scenario-monkey`, `scenario-exploratory`, `scenario-bdd` | Реализованы `MonkeyScenarioEngine` (`MONKEY`), `MonkeyAiScenarioEngine` (`MONKEY_AI`) и `BddScenarioEngine` (`BDD`, без AI); `scenario-exploratory` содержит только конфигурацию/шаги |
| **Инфраструктура** | `ui-actions`, `crawler`, `ai-gateway`, `oracle` | Playwright-обёртка, кредитные данные и dHash; заготовки `crawler`/`oracle`; интеграция с AI-провайдерами |
| **Frontend** | `admin-ui/`, `landing/` | Статическая админ-панель (HTML/CSS/JS, раздаётся Nginx по `/admin/`); статическая лендинг-страница |

## Важные особенности структуры

- `ScenarioRegistry` ищет движок по имени бина `<scenarioType.name().toLowerCase()>ScenarioEngine`. Сейчас движки есть для `MONKEY` (`MonkeyScenarioEngine` в `scenario-monkey`), `MONKEY_AI` (`MonkeyAiScenarioEngine` в `scenario-monkey`, AI-пайплайн в `ai-pipeline`) и `BDD` (`BddScenarioEngine` в `scenario-bdd`).
- Для `EXPLORATORY` и `AI_DRIVEN` реализаций `ScenarioEngine` нет — соответствующие задачи завершаются ошибкой `No engine for scenario type`.
- В `core` есть JPA-сущность `com.webevaluator.core.domain.Credential` (таблица `credentials`, используется `CredentialRepository` в `auth`), а модуль `credentials` содержит одноимённый DTO `com.webevaluator.credentials.Credential` для эфемерных учётных данных в `Job.credential_data`.
- Подклассы шагов сценариев должны быть вручную зарегистрированы как Jackson-подтипы в `app/src/main/java/com/webevaluator/app/config/JacksonConfig.java` (сейчас `MonkeyScenarioStep`, `ExploratoryScenarioStep` и `BddScenarioStep`).
- `PlaywrightActionsTest` в `ui-actions` исключён из Gradle-задачи `test` в `ui-actions/build.gradle`, поэтому `./gradlew build` его не запускает.
