# AGENTS.md

Многомодульный Gradle-проект на Java 21, Spring Boot 3.5.16, группа `com.webevaluator`. Модули объявлены в `settings.gradle`; корневой `build.gradle` только настраивает подпроекты (`-parameters`, JUnit Platform, toolchain Java 21).

Командные документы `GIGACODE.md` и `README.md` на русском языке. `GIGACODE.md` — более подробное руководство, но частично устарело: в нём перечислены миграции только до V4 (сейчас V1–V6), отсутствует модуль `credentials`, и `scenario-bdd` указан как активный. Доверяйте `settings.gradle` и коду больше, чем этим документам.

## Команды

- Полная сборка с тестами: `./gradlew build`
- Один модуль: `./gradlew :orchestrator:test`
- Один тестовый класс: `./gradlew :orchestrator:test --tests com.webevaluator.orchestrator.service.JobServiceTest`
- Локальный запуск: `./gradlew :app:bootRun` (порт 8080; требуется PostgreSQL, см. env ниже)
- Docker: `docker compose up -d --build`, проверка состояния `curl http://localhost:8080/actuator/health`

## Нюансы toolchain

- Gradle требует JDK 21 для toolchain. В `settings.gradle` нет плагина авто-предоставления toolchain, поэтому локально должен быть установлен JDK 21. Стандартный `java` на машине разработчика здесь — 17.
- Wrapper — Gradle 9.7.1, но `Dockerfile` использует `gradle:8.10-jdk21` и запускает `gradle` напрямую, а не `./gradlew`. Docker-сборки используют `gradle clean :app:bootJar -x test`.
- Lombok используется в большинстве модулей. Конструкторное внедрение зависимостей делается через `@RequiredArgsConstructor`.

## Архитектура

- `app` — единственная точка входа Spring Boot (`WebEvaluatorApplication`, `@EnableScheduling`). Зависит от каждого живого модуля, и её `bootJar` создаёт развёртываемый артефакт.
- Поток задач: контроллеры `api` (`/api/v1/runs`, `/users`, `/api-keys`, `/auth`, артефакты) → `JobService` из `orchestrator` создаёт задачу со статусом PENDING → `JobScheduler` опрашивает каждую 1с → `JobWorker.processNextJob()` блокирует ожидающую задачу, запускает engine, сохраняет отчёт и статус.
- `ScenarioRegistry` находит engines по имени бина `<scenarioType lowercased>ScenarioEngine`. **Только `MonkeyScenarioEngine` (`scenario-monkey`) реализует `ScenarioEngine`.** `ScenarioType` также содержит `EXPLORATORY` и `AI_DRIVEN`, но `scenario-exploratory` и `scenario-ai` не содержат engine, поэтому такие задачи выбрасывают `No engine for scenario type`. `BddScenarioEngine` закомментирован, а `scenario-bdd` исключён из `settings.gradle`.
- Подклассы шагов сценария должны быть зарегистрированы вручную как подтипы Jackson в `app/src/main/java/com/webevaluator/app/config/JacksonConfig.java`. Сейчас зарегистрированы `MonkeyScenarioStep` и `ExploratoryScenarioStep`.
- Автоматизация браузера: `PlaywrightActions` из `ui-actions` запускает headless Chromium через Playwright Java (1.49.0).
- `admin-ui/` — статические HTML/JS вне Gradle-сборки. Согласно `admin-ui/README.md`, на сервере их обслуживает Nginx, а не Spring.

## База данных

- Миграции Flyway находятся в `app/src/main/resources/db/migration/` в виде `V{n}__description.sql`. Текущая последняя — `V6__add_seed_column.sql`.
- Hibernate работает с `ddl-auto: validate`. Изменения схемы должны проходить через новую миграцию, никогда через JPA.

## Конфигурация и env

- `app/src/main/resources/application.yml` использует: `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD`, `SERVER_PORT`, `ADMIN_USERNAME`, `ADMIN_PASSWORD`, `S3_ENDPOINT`, `S3_ACCESS_KEY`, `S3_SECRET_KEY`, `S3_BUCKET_NAME`, `S3_REGION` (по умолчанию `ru-1`).
- Технический и временный секрет JWT захардкожен в `application.yml`. Не копируйте его в новую конфигурацию. Он подлежит замене.
- `AdminInitializer` создаёт администратора при старте только тогда, когда таблица users пуста и `ADMIN_PASSWORD` установлен.
- Jackson использует `default-property-inclusion: always`, поэтому `null`-поля появляются в ответах.

## Развёртывание

- Пуш в `main` запускает `.github/workflows/ci.yml`. Он очищает `/opt/web-evaluator` на хосте Timeweb, копирует репо по SCP, записывает `.env` из GitHub secrets, запускает `docker compose up -d --build` и прерывает деплой, если `/actuator/health` не отвечает.
- CI не запускает тесты или `./gradlew build`. Запускайте их локально перед пушем.
- Локальные изменения `.env` перезаписываются при каждом деплое.

## Тестирование

- JUnit 5, Mockito 5, AssertJ. Тесты находятся в `src/test/java`, повторяя структуру пакетов `main`.
- `testcontainersVersion` объявлен в `gradle.properties`, но ни один модуль не использует Testcontainers, поэтому тесты не запускают Docker или PostgreSQL.
- Тесты `ui-actions` запускают локальный `com.sun.net.httpserver`, обслуживающий `src/test/resources/test-page.html`, и управляют настоящим Chromium через Playwright.

## Git

- Сообщения коммитов короткие, повелительного наклонения, часто с префиксом `fix`, `feat`, `refactor` или `stage N:`. В истории перемешаны `fix X` и `fix: X`.
- `.gigaide/` генерируется IDE и отображается как изменённый в `git status`. Не коммитьте изменения в него, если в задаче не указано иное.
