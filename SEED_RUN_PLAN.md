# План: запуск задачи по seed

Статус: **реализовано, локальный деплой прошёл успешно.** Не закоммичено. Ручные проверки на VPS (раздел 6) ещё не выполнены.

## 1. Цель

Пользователь копирует seed у своей задачи в списке «Задачи», на странице «Запуск теста» выбирает тот же сценарий, вставляет в «Конфигурация (JSON)» `{ "seed": <значение> }`, вводит креденшелы (если нужны) и нажимает «Запустить».

Результат: запускается тот же сценарий с URL и параметрами исходной задачи. В отчёте новой задачи отражаются параметры исходной задачи. В списке две задачи с разными ID и одинаковым seed.

## 2. Решения

| # | Тема | Решение |
|---|---|---|
| 1 | Область поиска | Только задачи текущего пользователя. |
| 2 | URL | В seed-режиме не вводится. Фронтенд отправляет пустой `url`, сервер берёт `targetUrl` исходной задачи. Проверка `securityPolicy.validate` в seed-режиме пропускается, так как URL уже прошёл проверку при создании исходной задачи. |
| 3 | Креденшелы | Вводятся заново. Из исходной задачи не восстанавливаются. |
| 4 | Состав конфига | В seed-режиме конфиг содержит только `seed`. Остальное берётся из `request_params` исходной задачи. Правило «не больше двух полей» удалено. |
| 5 | AI-сценарии | Используются все параметры исходной задачи, включая `aiOptions`. Если модель из `aiOptions` недоступна пользователю, запуск отклоняется с `SEED_AI_MODEL_UNAVAILABLE`. Запуск без AI не делается. |
| 6 | Проверка сценария | На сервере. Сценарий исходной задачи должен совпасть с выбранным, иначе `SEED_SCENARIO_MISMATCH`. |
| 7 | Сценарии без seed | Не допускаются. Все движки (MONKEY, MONKEY_AI, BDD) возвращают `supportsSeed() == true`. При старте `ScenarioRegistry` проверяет это и падает, если движок не поддерживает seed. |
| 8 | MONKEY_AI по seed | Подтверждено: pre-run (LLM, RAG, VLM) выполняется заново, результат может отличаться от исходной задачи. Метка `configSource` — `SEED_RUN`. |
| 9 | RAG в seed-запуске | Вариант А. `RAG_DIRECT_MATCH` не подменяет конфиг чужой задачей. RAG-поиск выполняется, найденные задачи попадают в `ragReferenceJobIds`. Иначе seed и параметры исходной задачи могут быть потеряны. |
| 10 | `AI_DRIVEN` | Не трогаем. Решено: из enum не удаляется. |
| 11 | EXPLORATORY | Не трогаем. Убран только из формы. |
| 12 | Миграции и схема БД | Не делаются. |
| 13 | Код «не найдено» | 404 (`SEED_NOT_FOUND`). Ответ одинаковый, существует ли seed у другого пользователя. |

## 3. Термины

- **Режим seed**: в конфиге есть ключ `seed` и его значение не `null`.
- **Исходная задача**: задача текущего пользователя с тем же `seed` и сценарием, что выбран. Если найдена задача с этим seed, но другим сценарием, возвращается `SEED_SCENARIO_MISMATCH`.
- **`request_params`**: конфиг, с которым создана задача. Там лежат `aiOptions`, `errorScreenshots`, `stepsText` для BDD. Повтор берёт его целиком и подменяет только `seed`.

## 4. Поток запуска

### 4.1 Фронтенд (`admin-ui/js/run.js`)

- `checkSeedConfig(raw)` определяет режим seed. Ошибки: «При запуске по seed допускается только поле seed», «Некорректное значение seed» (проверка формата и диапазона `long` через `BigInt`, число берётся из исходного текста, без округления).
- В режиме seed отправляется `{"seed":N}` исходным текстом. Не дописываются `errorScreenshots`, `stepsText`, `aiOptions`. Поле `url` отправляется пустым.
- `applySeedMode(true)` блокирует: поле URL, чекбокс «Скриншоты», шаги BDD (поле, загрузку, проверку), блок MONKEY-AI. Показывается сообщение `seed-mode-msg`.
- Комментарий и креденшелы остаются доступными.
- Выход из режима: если ключа seed нет, блокировки снимаются.

### 4.2 Контроллер (`RunController.createRun`)

- Если конфиг не в режиме seed, как раньше: проверка URL, пустой URL отклоняется.
- В режиме seed проверка URL пропускается, `url` берётся из исходной задачи.
- Остальное без изменений: RAG-конфликт, проверка `aiEnabled` для MONKEY_AI, вызов `createJob`.

### 4.3 Сервис (`JobService.createJob`)

- Блок `size() <= 2` заменён вызовом `SeedRunResolver`.
- `SeedRunResolver.parseSeed`: только поле `seed`, значение в диапазоне `long`.
- `SeedRunResolver.resolveSource`: поиск по `user + seed + scenarioType`, затем по `user + seed`; иначе 404.
- `SeedRunResolver.validateSource`: хук сценария.
- `SeedRunResolver.buildConfig`: `request_params` исходной задачи, в нём `seed` заменяется на запрошенный.
- `targetUrl` берётся из исходной задачи.

Репозиторий: `findFirstByUser_IdAndSeedAndScenarioTypeOrderByCreatedAtDesc` и `findFirstByUser_IdAndSeedOrderByCreatedAtDesc`. Старый `findFirstBySeedOrderByCreatedAtDesc` (по всем пользователям) удалён.

### 4.4 Хук `SeedRunPolicy`

Интерфейс в `core`. Реализации ищутся в `SeedRunResolver` по имени `<scenarioType в нижнем регистре>SeedRunPolicy`.

- `MonkeyAiSeedRunPolicy` (`monkey_aiSeedRunPolicy`): проверяет, что модели `embeddingModelId`, `llmModelId`, `vlmModelId` из `aiOptions` исходной задачи принадлежат пользователю. Иначе `SEED_AI_MODEL_UNAVAILABLE`.
- MONKEY и BDD хуков не имеют.

### 4.5 Движки

- `ScenarioEngine.supportsSeed()` по умолчанию `false`.
- `MonkeyScenarioEngine`, `BddScenarioEngine`, `MonkeyAiScenarioEngine` возвращают `true`.
- `ScenarioRegistry.checkSeedSupport` (`@PostConstruct`) падает при старте, если какой-то движок не поддерживает seed.

**MONKEY_AI.** Ранний возврат `SEED_REPLAY` удалён. Seed-запуск проходит полный конвейер: pre-run, RAG, LLM, VLM, post-run. Метка `configSource` — `SEED_RUN` (для ветки LLM, и для ветки без LLM/RAG). При `SEED_RUN` ветка `RAG_DIRECT_MATCH` отключена (решение 9).

### 4.6 Ошибки

Исключение `SeedRunException(int status, code, message)` в `core`. Обработчик в `GlobalExceptionHandler` возвращает `status`, `error` (код), `message`, `timestamp`.

| Код | HTTP | Текст |
|---|---|---|
| `SEED_ONLY_FIELD` | 400 | При запуске по seed допускается только поле seed |
| `SEED_INVALID_VALUE` | 400 | Некорректное значение seed |
| `SEED_NOT_FOUND` | 404 | У вас нет задачи с таким seed |
| `SEED_SCENARIO_MISMATCH` | 400 | Этот seed относится к сценарию X, а выбран Y. Выберите сценарий X |
| `SEED_AI_MODEL_UNAVAILABLE` | 400 | Исходная задача использовала модель X, которой нет в вашем реестре. Без неё параметры исходной задачи нельзя выполнить, поэтому запуск по seed невозможен |

Невалидный JSON обрабатывается как раньше. Для BDD без JSON конфиг оборачивается в `stepsText`.

## 5. Файлы

**Бэкенд**
- `core/.../scenario/ScenarioEngine.java`: `supportsSeed()`.
- `core/.../scenario/SeedRunPolicy.java`: новый интерфейс.
- `core/.../exception/SeedRunException.java`: новое исключение.
- `orchestrator/.../service/SeedRunResolver.java`: новый сервис.
- `orchestrator/.../service/JobService.java`: `isSeedRun`, блок seed в `createJob`.
- `orchestrator/.../repository/JobRepository.java`: новые методы поиска.
- `orchestrator/.../scenario/ScenarioRegistry.java`: проверка `supportsSeed()`.
- `orchestrator/.../scenario/MonkeyAiSeedRunPolicy.java`: новый хук.
- `orchestrator/.../scenario/MonkeyAiScenarioEngine.java`: без `SEED_REPLAY`, `supportsSeed()`, `SEED_RUN`, без `RAG_DIRECT_MATCH` при seed.
- `scenario-monkey/.../MonkeyScenarioEngine.java`, `scenario-bdd/.../BddScenarioEngine.java`: `supportsSeed()`.
- `api/.../controller/RunController.java`: пропуск проверки URL в seed-режиме.
- `api/.../dto/RunRequest.java`: убран `@NotBlank` на `url`.
- `api/.../handler/GlobalExceptionHandler.java`: обработчик `SeedRunException`.
- `core/.../scenario/ScenarioResult.java`: комментарий к `configSource` (`SEED_RUN` вместо `SEED_REPLAY`).
- `orchestrator/src/test/.../service/SeedRunResolverTest.java`: новые unit-тесты.

**Фронтенд**
- `admin-ui/js/run.js`: режим seed, `checkSeedConfig`, `applySeedMode`, отправка.
- `admin-ui/run.html`: блок `seed-mode-msg`, убран старый `seed-lock-msg` внутри MONKEY-AI, EXPLORATORY убран из формы.
- `admin-ui/js/job.js`: метка `SEED_RUN` вместо `SEED_REPLAY`.

**Не меняются:** миграции, `ScenarioType`, `admin-ui/README.md` (упоминает EXPLORATORY, по указанию не трогаем).

## 6. Проверки

**Сборка:** локальный деплой выполнен успешно.

**Ручные проверки на VPS после деплоя:**
1. Seed MONKEY-задачи, запуск MONKEY по seed: новая задача с тем же seed, в отчёте параметры исходной задачи.
2. Seed MONKEY, запуск BDD: «Этот seed относится к сценарию MONKEY…».
3. `{"seed": 1, "maxDurationSeconds": 10}`: «При запуске по seed допускается только поле seed».
4. `{"seed": "abc"}` и `{"seed": 99999999999999999999}`: «Некорректное значение seed».
5. Seed чужой задачи: «У вас нет задачи с таким seed».
6. MONKEY_AI по seed задачи с моделями: отчёт с `configSource` = `SEED_RUN`, pre-run данными и `aiOptions` исходной задачи.
7. MONKEY_AI с удалённой моделью: текст про модель.
8. Network: в `POST /api/v1/runs` `scenarioConfig` равен `{"seed":-3407267633321965995}` без округления.

**Unit-тесты** (`SeedRunResolverTest` покрывает первый пункт. Остальные пункты не написаны):
- `SeedRunResolver`: не найдена, найдена с другим сценарием, найдена, чужая задача.
- `MonkeyAiSeedRunPolicy`: модель удалена, чужая, на месте.
- `ScenarioRegistry`: движок без `supportsSeed()` ломает старт.

## 7. Вне scope

- Кнопка «Повторить по seed» в списке задач.
- Повтор по задачам других пользователей, включая админа.
- Восстановление креденшелов из исходной задачи.
- Удаление `EXPLORATORY` и `AI_DRIVEN` из enum.
