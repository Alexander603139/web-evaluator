# Структура проекта Web Evaluator

```
web_evaluator/
├── admin-ui/                      # Frontend админ-панель (HTML/JS/CSS, вне Gradle)
│   ├── css/style.css
│   ├── js/                        # Модули JS (api, dashboard, job, run, users, login, profile, ai-models)
│   ├── dashboard.html
│   ├── index.html
│   ├── job.html
│   ├── login.html
│   ├── profile.html
│   ├── run.html
│   ├── users.html
│   └── README.md
│
├── ai-gateway/                    # Интеграция с AI-провайдерами (эмбеддинги, модели)
│   ├── build.gradle
│   └── src/
│       ├── main/java/com/webevaluator/ai/gateway/
│       │   ├── AiGatewayConfig.java
│       │   ├── exception/EmbeddingException.java
│       │   ├── model/                # AiModelConfig, NewAiModel, TextKind
│       │   └── service/              # AiModelService, EmbeddingService, ChatService, ActiveModelProvider
│       └── test/java/
│
├── api/                           # REST-контроллеры и DTO
│   ├── build.gradle
│   └── src/
│       ├── main/java/com/webevaluator/api/
│       │   ├── ApiConfig.java
│       │   ├── controller/           # RunController, UserController, AiModelController, ArtifactController
│       │   ├── dto/                  # JobResponse, RunRequest, RunResponse
│       │   └── handler/GlobalExceptionHandler.java
│       └── test/java/
│
├── app/                           # Точка входа Spring Boot (@EnableScheduling, порт 8080)
│   ├── build.gradle
│   └── src/
│       ├── main/
│       │   ├── java/com/webevaluator/app/
│       │   │   ├── WebEvaluatorApplication.java
│       │   │   └── config/JacksonConfig.java
│       │   └── resources/
│       │       ├── application.yml
│       │       └── db/migration/     # Flyway: V1–V11
│       │           ├── V1__init.sql
│       │           ├── V2__domain_tables.sql
│       │           ├── V3__make_user_id_nullable.sql
│       │           ├── V4__auth_enhancements.sql
│       │           ├── V5__add_comments_and_saved_jobs.sql
│       │           ├── V6__add_seed_column.sql
│       │           ├── V7__ai_models.sql
│       │           ├── V8__make_dimension_nullable.sql
│       │           ├── V9__ai_features_and_active_models.sql
│       │           ├── V10__rag_foundation.sql
│       │           └── V11__add_monkey_ai_scenario_type.sql
│       └── test/java/
│
├── auth/                          # JWT + API-ключи, аутентификация
│   ├── build.gradle
│   ├── README.md
│   └── src/
│       ├── main/java/com/webevaluator/auth/
│       │   ├── AuthConfig.java
│       │   ├── config/AuthSecurityConfig.java
│       │   ├── controller/           # AuthController, ApiKeyController
│       │   ├── dto/                  # LoginRequest, TokenResponse, ApiKeyResponse
│       │   ├── init/AdminInitializer.java
│       │   ├── repository/           # UserRepository, ApiKeyRepository, RefreshTokenRepository, CredentialRepository
│       │   ├── security/             # JwtAuthenticationFilter, JwtTokenProvider, ApiKeyAuthenticationFilter
│       │   └── service/ApiKeyService.java
│       └── test/java/
│
├── core/                          # Ядро: доменные модели, интерфейсы, репозитории
│   ├── build.gradle
│   └── src/
│       ├── main/java/com/webevaluator/core/
│       │   ├── CoreConfig.java
│       │   ├── domain/               # User, Job, Report, Scenario, AiModel, ApiKey, Credential, CredentialType, SavedJob, RefreshToken, Role, FileMeta, UserActiveAiModel
│       │   ├── exception/SecurityPolicyViolationException.java
│       │   ├── repository/           # AiModelRepository, SavedJobRepository, ScenarioRepository, UserActiveAiModelRepository, FileRepository
│       │   ├── scenario/             # ScenarioEngine, ScenarioContext, ScenarioResult, ScenarioStep
│       │   ├── security/             # UrlSecurityPolicy, EncryptionService
│       │   └── storage/              # ArtifactUploader, VectorRecord, VectorStorageRepository
│       └── test/java/
│
├── crawler/                       # Обход страниц (web crawling)
│   ├── build.gradle
│   └── src/
│       ├── main/java/com/webevaluator/crawler/CrawlerConfig.java
│       └── test/java/
│
├── credentials/                   # Модуль управления учётными данными
│   ├── build.gradle
│   ├── README.md
│   └── src/main/java/com/webevaluator/credentials/
│       ├── Credential.java
│       └── CredentialType.java
│
├── gradle/wrapper/                # Gradle wrapper
│   ├── gradle-wrapper.jar
│   └── gradle-wrapper.properties
│
├── oracle/                        # Валидация результатов тестирования
│   ├── build.gradle
│   └── src/
│       ├── main/java/com/webevaluator/oracle/OracleConfig.java
│       └── test/java/
│
├── orchestrator/                  # Оркестрация: жизненный цикл задач, планировщик, воркеры
│   ├── build.gradle
│   ├── README.md
│   └── src/
│       ├── main/java/com/webevaluator/orchestrator/
│       │   ├── OrchestratorConfig.java
│       │   ├── recovery/StaleJobRecovery.java
│       │   ├── repository/JobRepository.java
│       │   ├── scenario/ScenarioRegistry.java
│       │   ├── scheduler/JobScheduler.java
│       │   ├── service/              # JobService, FileMetaService, RagIndexService, RagTextBuilder
│       │   └── worker/JobWorker.java
│       └── test/java/
│
├── reporting/                     # Хранение отчётов (S3/MinIO)
│   ├── build.gradle
│   ├── README.md
│   └── src/
│       ├── main/java/com/webevaluator/reporting/
│       │   ├── ReportingConfig.java
│       │   ├── config/S3Config.java
│       │   ├── repository/ReportRepository.java
│       │   └── service/              # ReportService, ArtifactStorageService, S3JsonVectorStorage
│       └── test/java/
│
├── scenario-ai/                   # AI-driven сценарии (конфигурация)
│   ├── build.gradle
│   └── src/
│       ├── main/java/com/webevaluator/scenario/ai/AiScenarioConfig.java
│       └── test/java/
│
├── scenario-bdd/                  # BDD-сценарии (закомментирован в settings.gradle)
│   ├── build.gradle
│   ├── README.md
│   └── src/
│       ├── main/java/com/webevaluator/scenario/bdd/
│       │   ├── BddScenarioConfig.java
│       │   ├── BddScenarioEngine.java
│       │   └── BddScenarioStep.java
│       └── test/java/
│
├── scenario-exploratory/          # Exploratory-сценарии (BFS)
│   ├── build.gradle
│   └── src/
│       ├── main/java/com/webevaluator/scenario/exploratory/
│       │   ├── ExploratoryScenarioConfig.java
│       │   └── ExploratoryScenarioStep.java
│       └── test/java/
│
├── scenario-monkey/               # Monkey-тестирование (хаотичное) — ЕДИНСТВЕННЫЙ реализованный ScenarioEngine
│   ├── build.gradle
│   ├── README.md
│   └── src/
│       ├── main/java/com/webevaluator/scenario/monkey/
│       │   ├── MonkeyConfig.java
│       │   ├── MonkeyScenarioConfig.java
│       │   ├── MonkeyScenarioEngine.java
│       │   ├── MonkeyAiScenarioEngine.java
│       │   └── MonkeyScenarioStep.java
│       └── test/java/
│
├── security/                      # Безопасность: URL-политики
│   ├── build.gradle
│   ├── README.md
│   └── src/
│       ├── main/java/com/webevaluator/security/DefaultUrlSecurityPolicy.java
│       └── test/java/
│
├── ui-actions/                    # Обёртка Playwright для управления браузером
│   ├── build.gradle
│   ├── README.md
│   └── src/
│       ├── main/java/com/webevaluator/
│       │   ├── ui/actions/UiActionsConfig.java
│       │   └── uiactions/            # PlaywrightActions, CredentialApplier, PageError, NetworkError
│       ├── main/resources/
│       └── test/
│           ├── java/
│           └── resources/test-page.html
│
├── .github/workflows/ci.yml       # GitHub Actions CI/CD
├── .gitattributes
├── .gitignore
├── AGENTS.md                      # Правила проекта
├── build.gradle                   # Корневой build (настройка toolchain Java 21, -parameters)
├── docker-compose.yml             # Docker-контейнеры (PostgreSQL, S3)
├── Dockerfile                     # Docker-образ для развёртывания
├── GIGACODE.md                    # Подробное руководство по репозиторию
├── gradle.properties              # Версии зависимостей
├── gradlew / gradlew.bat          # Gradle wrapper
├── HELP.md
├── README.md
├── run.json
└── settings.gradle                # Объявление всех модулей
```

## Краткое описание модулей

| Категория | Модули | Назначение |
|---|---|---|
| **Ядро** | `app`, `core`, `api`, `security` | Точка входа, доменные модели, REST-контроллеры, URL-политики |
| **Аутентификация** | `auth`, `credentials` | JWT, API-ключи, учётные данные |
| **Оркестрация** | `orchestrator`, `reporting` | Управление задачами, планировщик, хранение отчётов (S3) |
| **Сценарии** | `scenario-monkey`, `scenario-bdd`, `scenario-exploratory`, `scenario-ai` | Движки выполнения тестов |
| **Инфраструктура** | `ui-actions`, `crawler`, `ai-gateway`, `oracle` | Playwright, обход страниц, AI-интеграция, валидация |
| **Frontend** | `admin-ui/` | Статическая админ-панель (HTML/JS, Nginx на сервере) |
