# AGENTS.md

Многомодульный Gradle-проект на Java 21, Spring Boot 3.5.16, группа `com.webevaluator`. Модули объявлены в `settings.gradle` (15 включённых; `scenario-bdd` закомментирован); корневой `build.gradle` только настраивает подпроекты (`-parameters`, JUnit Platform, toolchain Java 21).

`GIGACODE.md` и `PROJECT_STRUCTURE.md` на русском частично устарели: в `GIGACODE.md` нет модуля `credentials` и `MONKEY_AI`, упомянуты миграции только до V4 и активный `scenario-bdd`; `PROJECT_STRUCTURE.md` считает `MonkeyScenarioEngine` единственным движком. `README.md` пуст. Доверяйте `settings.gradle` и коду.

## Команды

- Полная сборка с тестами: `./gradlew build`
- Один модуль: `./gradlew :orchestrator:test`
- Один тестовый класс: `./gradlew :orchestrator:test --tests com.webevaluator.orchestrator.service.JobServiceTest`
- Локальный запуск: `./gradlew :app:bootRun` (порт 8080; требуется PostgreSQL, см. env ниже)
- Docker: `docker compose up -d --build`, проверка состояния `curl http://localhost:8080/actuator/health`

## Нюансы toolchain

- Toolchain Java 21; автоскачивания toolchain в `settings.gradle` нет, поэтому JDK 21 должен быть установлен локально (системный `java` на этой машине — 17).
- Wrapper — Gradle 9.7.1; `Dockerfile` собирает на `gradle:8.10-jdk21` командой `gradle clean :app:bootJar -x test --no-daemon`, рантайм — образ `mcr.microsoft.com/playwright/java:v1.49.0-noble`.
- Lombok используется в большинстве модулей; конструкторное внедрение зависимостей — через `@RequiredArgsConstructor`.

## Архитектура

- `app` — единственная точка входа Spring Boot (`WebEvaluatorApplication`, `@EnableScheduling`), собирает `bootJar` со всеми рантайм-модулями.
- Поток задач: контроллеры `api` (`/api/v1/runs`, `/api/v1/users`, `/api/v1/ai-models`, `/api/v1/rag/...`, артефакты `/api/v1/runs/{jobId}/...`) и `auth` (`/api/v1/auth`, `/api/v1/api-keys`) → `JobService` создаёт задачу `PENDING` → `JobScheduler` раз в 1 с вызывает `JobWorker.processNextJob()` → `findFirstPendingWithLock()`, статус `RUNNING` → `ScenarioRegistry` → engine → `ReportService` + `ArtifactStorageService` (S3, HTML-отчёт) → `SUCCESS`/`FAILED` (по `goalAchieved`; исключение → `FAILED` + `error`).
- `ScenarioRegistry` ищет бин `<scenarioType.name().toLowerCase()>ScenarioEngine`. Реальные движки:
  - `MonkeyScenarioEngine` (`scenario-monkey`, бин `monkeyScenarioEngine`) — `MONKEY`;
  - `MonkeyAiScenarioEngine` (`@Component("monkey_aiScenarioEngine")`, лежит в модуле `orchestrator`) — `MONKEY_AI`: оборачивает Monkey-движок, добавляет RAG/LLM/VLM pre/post-run; при заданном `seed` — `SEED_RUN`: pre-run с AI выполняется заново, параметры берутся из исходной задачи;
  - для `EXPLORATORY` и `AI_DRIVEN` движков нет (в их модулях только конфиги/шаги), `BDD` отключён — такие задачи падают с `No engine for scenario type`.
- Подклассы шагов сценария регистрируются вручную как Jackson-подтипы в `app/src/main/java/com/webevaluator/app/config/JacksonConfig.java`; сейчас там `MonkeyScenarioStep` и `ExploratoryScenarioStep`.
- Модуль `credentials` содержит только DTO `com.webevaluator.credentials.Credential`/`CredentialType` (эфемерные креды в `Job.credential_data`); не путать с JPA-сущностью `com.webevaluator.core.domain.Credential` (таблица `credentials`, `CredentialRepository` в `auth`). `CredentialApplier` в `ui-actions` применяет креды: `BASIC_AUTH`/`BEARER_TOKEN` — заголовок до навигации, `FORM_LOGIN` — после.
- `PlaywrightActions` из `ui-actions` запускает headless Chromium через Playwright Java 1.49.0.
- `admin-ui/` — статические HTML/JS/CSS вне Gradle; на сервере раздаются Nginx по `/admin/`, не Spring.

## База данных

- Flyway-миграции: `app/src/main/resources/db/migration/V{n}__description.sql`; актуальная последняя — `V11__add_monkey_ai_scenario_type.sql` (V1–V11).
- Hibernate `ddl-auto: validate`: изменения схемы — только новой миграцией, не через JPA.

## Конфигурация и env

- `app/src/main/resources/application.yml` использует: `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD`, `SERVER_PORT`, `ADMIN_USERNAME`, `ADMIN_PASSWORD`, `ENCRYPTION_MASTER_KEY`, `S3_ENDPOINT`, `S3_ACCESS_KEY`, `S3_SECRET_KEY`, `S3_BUCKET_NAME`, `S3_REGION` (по умолчанию `ru-1`).
- JWT-секрет и fallback `ENCRYPTION_MASTER_KEY` захардкожены в `application.yml` — технические, подлежат замене; не копируйте их в новую конфигурацию.
- `AdminInitializer` создаёт администратора при старте, только если таблица users пуста и `ADMIN_PASSWORD` не пуст.
- Jackson: `default-property-inclusion: always`, поэтому `null`-поля присутствуют в JSON-ответах.

## Развёртывание

- Пуш в `main` запускает `.github/workflows/ci.yml`: очищает `/opt/web-evaluator`, копирует репозиторий по SCP, пишет `.env` из GitHub secrets (включая `ENCRYPTION_MASTER_KEY`), выполняет `docker compose pull --ignore-pull-failures || true`, `docker compose build`, `docker compose up -d --remove-orphans`, ждёт 20 с и проверяет `/actuator/health`; при неудаче выводит логи и падает.
- CI не запускает тесты или `./gradlew build` — запускайте их локально перед пушем.
- Локальные изменения `.env` перезаписываются при каждом деплое.
- `docker-compose.yml`: PostgreSQL 15 (`db`, healthcheck) и приложение на `127.0.0.1:8080`, `shm_size: '2gb'`.

## Тестирование

- JUnit 5 + AssertJ; Mockito 5 подключён в `orchestrator`, `reporting`, `scenario-monkey`. Тесты в `src/test/java`, повторяют структуру пакетов `main`.
- `testcontainersVersion` объявлен в `gradle.properties`, но Testcontainers нигде не используется; тесты не требуют Docker, PostgreSQL или Spring-контекста.
- `PlaywrightActionsTest` в `ui-actions` поднимает локальный `com.sun.net.httpserver` с `src/test/resources/test-page.html` и управляет настоящим Chromium, но **исключён** из Gradle-задачи `test` в `ui-actions/build.gradle`, поэтому `./gradlew build` его не запускает.

## Git

- Сообщения коммитов короткие, повелительного наклонения: `fix: ...`, `feat: ...`, встречаются `fix X` и `stage N:`.
- `.gigaide/` — сгенерированный IDE каталог, отслеживается git; не коммитьте его изменения, если это не часть задачи.
