# Сценарий BDD без AI (`scenario-bdd`)

Модуль выполняет тест, описанный текстом: пользователь пишет шаги на русском, по одной команде в строке, а движок переводит их в действия Playwright и проверки. Без LLM, без `featureText`, без `scenarioId`.

Тип задачи: `scenarioType: "BDD"`. Доступен ролям USER и ADMIN.

## 1. Что делает и чего не делает

**Делает:**

- принимает шаги тремя способами: plain-текст (одна строка — один шаг), Gherkin (`Given/When/Then/And/But`, ключевое слово отбрасывается), JSON (массив строк или объектов с `action`);
- распознаёт команды по `bdd-steps.json` (20 действий; ключевые слова сортируются по длине, поэтому более длинные фразы совпадают раньше);
- выполняет действия через методы `PlaywrightActions` (те же, что у MONKEY);
- проверяет утверждения (`assert*`); `assertVisible` ждёт видимость элемента с таймаутом `elementTimeoutMs`;
- снимает скриншот при падении шага; ссылку показывает чекбокс «Скриншоты при ошибках» (`errorScreenshots`);
- ограничивает время выполнения (`maxDurationSeconds`) и задаёт паузу между шагами (`throttleMs`);
- воспроизводит прогон по `seed` (как MONKEY и MONKEY_AI): `seed` сохраняется в `job.seed`, повтор берёт параметры исходной задачи (раздел 4.1).

**Не делает:**

- не использует LLM и не подбирает шаги по смыслу; нераспознанная строка становится шагом `failed` с причиной;
- не читает `.feature`-файлы (загрузка на `run.html` — только `.txt` и `.json`);
- не поддерживает таблицу `scenarios` и `scenarioId`;
- не открывает страницу по шагу: URL берётся из поля «Целевой URL» (`targetUrl`).

## 2. Архитектура

| Класс | Роль |
|---|---|
| `BddStepRegistry` | Читает `bdd-steps.json`, строит список ключевых слов |
| `BddParser` | Разбирает текст (`PLAIN`, `GHERKIN`, `JSON`) в `ParsedStep`: строка, распознан ли, action, args, причина |
| `BddValidationService` | Для `POST /api/v1/bdd/validate`: тот же парсер, без выполнения |
| `BddScenarioEngine` | Исполнение: credentials, навигация, шаги, скриншоты, лимит времени, `seed` |
| `BddScenarioConfig` | Поля конфига (раздел 4) |
| `BddScenarioStep` | Шаг отчёта: `gherkinLine`, `action`, `args`, `expected`, `actual` |
| `BddController` (модуль `api`) | `POST /api/v1/bdd/validate` |

`BddScenarioEngine` зарегистрирован как бин `bddScenarioEngine` и выбирается `ScenarioRegistry` по типу `BDD`. `JobWorker` менять не нужно.

Подтип шага для Jackson регистрируется в `app/src/main/java/com/webevaluator/app/config/JacksonConfig.java`.

## 3. Формат шагов

Одна строка — одна команда. Пустые строки пропускаются. Строки, начинающиеся с `#`, пропускаются только в plain-тексте; в Gherkin `#` не обрабатывается. Ключевые слова сравниваются без учёта регистра.

### 3.1. Список действий

Источник истины — `scenario-bdd/src/main/resources/bdd-steps.json`.

| Действие | Пример строки | Что делает |
|---|---|---|
| `click` | `нажимаю на кнопку (#login)` | клик по элементу |
| `doubleClick` | `дважды кликаю по "Открыть"` | двойной клик |
| `hover` | `навожу курсор на (.menu)` | наведение |
| `fill` | `ввожу текст "admin" в поле (#username)` | ввод текста |
| `pressKey` | `нажимаю клавишу Tab в поле (#username)` | клавиша в поле |
| `pressEnter` | `нажимаю Enter` | Enter на странице |
| `selectOption` | `выбираю Россия в списке (#country)` | выбор в `<select>` |
| `check` | `отмечаю чекбокс (#agree)` | поставить галочку |
| `uncheck` | `снимаю чекбокс (#agree)` | снять галочку |
| `dragAndDrop` | `перетаскиваю (#card) в (#basket)` | перетаскивание |
| `scroll` | `скроллю на 0 800` | прокрутка, `dx dy` в пикселях |
| `goBack` | `возвращаюсь назад` | назад |
| `reload` | `обновляю страницу` | перезагрузка |
| `waitForLoadState` | `жду загрузки networkidle` | ожидание состояния (`load`, `domcontentloaded`, `networkidle`) |
| `wait` | `жду 500 мс` | пауза в миллисекундах |
| `assertTitle` | `заголовок страницы равен Example Domain` | сравнение `<title>` |
| `assertUrl` | `URL страницы равен https://bundlewatch.io/` | сравнение текущего URL |
| `assertText` | `текст элемента (h1) равен Example Domain` | сравнение текста элемента |
| `assertInputValue` | `значение поля (#q) равно test` | сравнение значения поля |
| `assertVisible` | `элемент (#result) виден` | ожидание видимости, таймаут `elementTimeoutMs` |

### 3.2. Селекторы и аргументы

- Цель (`target`, для кликов, наведения, чекбоксов) в круглых скобках — селектор: `(#login)`, `(button[type=submit])`, `(text=Войти)`.
- Цель в кавычках — текст: `"Войти"` превращается в `text=Войти`.
- Селектор поля (`selector`, для ввода и `assert*`) в круглых скобках или в кавычках — без преобразования: `(#u)` и `"#u"` дают один и тот же селектор.
- Значение текста (`text`, `value`) без пробелов можно написать без кавычек (`ввожу текст admin в поле (#u)`). С пробелами — только в кавычках.
- Ожидаемое значение для `assertTitle` и `assertUrl` берётся до конца строки, без кавычек. Для `assertText` и `assertInputValue` — после слова `равен`/`равно`, до конца строки или в кавычках.
- Селектор с `>> nth=N` поддерживается (`PlaywrightActions.parseSelector`).

### 3.3. Gherkin и JSON

```
Given заголовок страницы равен Example Domain
When элемент (h1) виден
Then текст элемента (h1) равен Example Domain
```

```json
{"steps": [
  "нажимаю на кнопку (#login)",
  {"action": "fill", "text": "admin", "selector": "#username"}
]}
```

В JSON-объекте обязательны все аргументы действия (`args` из `bdd-steps.json`), имена полей совпадают с именами аргументов. Массив на верхнем уровне тоже допустим.

### 3.4. Нераспознанная строка

Строка не блокирует запуск. Она попадает в отчёт как шаг со `status: "failed"` и причиной в `errors`: `Команда не распознана` или `Ожидалось 'в поле'`. Остальные шаги выполняются (если не включён `stopOnFailure`).

### 3.5. Примеры для https://bundlewatch.io/

Сведения о странице взяты из HTML главной страницы: `<title>` = `BundleWatch — JavaScript bundle size checks for CI`, один `h1` с текстом `BundleWatch`, ссылки `/guide/what-is-it` (What is BundleWatch?) и `/reference/configuration#files` (Size limits).

**Пример 1 — все шаги успешны (plain-текст):**

```
заголовок страницы равен BundleWatch — JavaScript bundle size checks for CI
элемент (h1) виден
текст элемента (h1) равен BundleWatch
скроллю на 0 800
жду 500 мс
```

**Пример 2 — ожидаемые ошибки, для проверки отчёта:**

```
заголовок страницы равен BundleWatch — неверный заголовок
нажимаю на кнопку (a[href="/guide/what-is-it"])
элемент (#no-such-element) виден
```

Шаг 1 упадёт с `expected`/`actual`, шаг 2 перейдёт на другую страницу (успешно), шаг 3 упадёт по таймауту `elementTimeoutMs`, без `expected`/`actual`.

**Пример 3 — Gherkin:**

```
Feature: BundleWatch
Given заголовок страницы равен BundleWatch — JavaScript bundle size checks for CI
When элемент (h1) виден
Then текст элемента (h1) равен BundleWatch
```

**Пример 4 — JSON:**

```json
{"steps": [
  {"action": "assertTitle", "expected": "BundleWatch — JavaScript bundle size checks for CI"},
  {"action": "assertVisible", "selector": "h1"},
  {"action": "assertText", "selector": "h1", "expected": "BundleWatch"},
  {"action": "scroll", "dx": 0, "dy": 800},
  {"action": "wait", "ms": 500}
]}
```

## 4. Конфигурация (`scenarioConfig`)

Поле «Конфигурация (JSON)» на `run.html` для BDD. Значения по умолчанию — `defaults.BDD` в `admin-ui/js/run.js`.

| Поле | По умолчанию | Смысл |
|---|---|---|
| `stepsText` | — | текст шагов; на `run.html` подставляется из textarea «Шаги» |
| `seed` | `null` | зерно прогона; `null` — генерируется случайно. В режиме повтора конфиг содержит только `seed` (раздел 4.1) |
| `maxDurationSeconds` | `300` | лимит времени. По истечении добавляется шаг `timeout` со статусом `failed`, выполнение останавливается |
| `throttleMs` | `0` | пауза между шагами (мс), для имитации скорости человека |
| `elementTimeoutMs` | `3000` | таймаут ожидания элемента (мс) |
| `navigationTimeoutMs` | `30000` | таймаут навигации (мс) |
| `stopOnFailure` | `false` | остановить сценарий при первом `failed` |
| `errorScreenshots` | — | задаётся чекбоксом «Скриншоты при ошибках» на `run.html` |

Учётные данные применяются так же, как у MONKEY и MONKEY_AI (`CredentialApplier`): `BASIC_AUTH` и `BEARER_TOKEN` — заголовок до навигации, `FORM_LOGIN` — форма после навигации.

### 4.1. Повтор по seed

Общий алгоритм для всех сценариев (`SeedRunResolver`, `JobService.createJob`):

- `seed` сохраняется в `jobs.seed`;
- `POST /api/v1/runs` с конфигом `{"seed": N}` — единственное поле `seed`, значение — целое в диапазоне `long`;
- задача ищется среди задач текущего пользователя по `seed` и `scenarioType`;
- URL и `request_params` (включая `stepsText` и `errorScreenshots`) берутся из найденной задачи, в них подставляется запрошенный `seed`;
- креденшелы вводятся заново, из исходной задачи не берутся;
- ошибки (`GlobalExceptionHandler`, поля `status`, `error`, `message`, `timestamp`):
  - `SEED_ONLY_FIELD` (400): в конфиге, кроме `seed`, есть другие поля;
  - `SEED_INVALID_VALUE` (400): значение не целое или вне диапазона `long`;
  - `SEED_NOT_FOUND` (404): у пользователя нет задачи с таким seed;
  - `SEED_SCENARIO_MISMATCH` (400): задача с таким seed есть, но для другого сценария; сообщение называет нужный сценарий.

Ошибка `IllegalArgumentException` без seed-контекста по-прежнему отдаётся как `500`: это общее поведение `GlobalExceptionHandler`, не меняется.

## 5. API

### 5.1. Проверка шагов (без запуска)

`POST /api/v1/bdd/validate`, тело `{"stepsText": "..."}`:

```json
{
  "valid": false,
  "format": "PLAIN",
  "steps": [
    { "line": "заголовок страницы равен BundleWatch", "recognized": true, "reason": null },
    { "line": "сделай что-нибудь", "recognized": false, "reason": "Команда не распознана" }
  ],
  "errors": []
}
```

- `valid` — `true`, только если шаги есть и все распознаны;
- `format` — `PLAIN`, `GHERKIN` или `JSON`;
- пустой текст даёт `errors: ["Нет ни одного шага"]`.

### 5.2. Запуск

`POST /api/v1/runs`:

```json
{
  "url": "https://bundlewatch.io/",
  "scenarioType": "BDD",
  "scenarioConfig": "{\"stepsText\":\"заголовок страницы равен BundleWatch — JavaScript bundle size checks for CI\\nэлемент (h1) виден\",\"errorScreenshots\":true}"
}
```

Ответ: `202` с `{"jobId":"…","status":"PENDING"}`.

Если `scenarioConfig` не JSON, `JobService` оборачивает его в `{"stepsText": "..."}` (только для BDD).

### 5.3. Отчёт

`GET /api/v1/runs/{jobId}`: каждый шаг в `report.steps[]` содержит `stepNumber`, `action`, `status`, `errors`, `timestamp`, `gherkinLine`, `expected`, `actual`, `screenshotFile`. Поля `stepType` в ответе API нет: `JobResponse.Step` его не объявляет, а Spring игнорирует неизвестные поля при чтении. Что лежит в колонке `reports.steps`, не проверялось.

`expected` и `actual` заполняются только у проверок (`assert*`). У шагов, упавших до сравнения (элемент не найден, навигация), их нет.

Скриншот: `GET /api/v1/runs/{jobId}/screenshots/step_{N}_screenshot.png` возвращает `{"url": "..."}` (presigned-ссылка S3). Ссылка нужна, потому что `<a href>` не передаёт JWT.

## 6. Отчёт на `job.html`

- колонка «Действие / Селектор» показывает `gherkinLine`;
- под ней приглушённой строкой выводится `ожидалось: … · получено: …` (только если есть `expected` или `actual`);
- ошибки шага — красным (`.step-errors`);
- кнопка «📷 Скачать скриншот» выводится только при включённом `errorScreenshots` и наличии `screenshotFile`;
- блок AI (`ai-meta-block`) скрыт, потому что BDD не пишет `configSource`.

## 7. Тесты

```bash
./gradlew :scenario-bdd:test
```

- `BddParserTest` — разбор plain-текста, Gherkin, JSON, кавычек, селекторов, нераспознанных строк;
- `BddValidationServiceTest` — формат ответа валидации.

Тестов с Playwright и Spring-контекстом в модуле нет: исполнение проверяется на реальном сайте (раздел 8).

## 8. Проверки на VPS и во вкладке браузера (F12)

Команды выполняются на сервере в `/opt/web-evaluator`. Ключ передаётся переменной `API_KEY` (создаётся в профиле; после проверок удалить).

Пометки: **ожидаем** — по коду; **возможно** — зависит от окружения или сайта.

### 8.1. Контейнеры

```bash
docker ps --filter name=web-evaluator
```

**Ожидаем:** `web-evaluator-app` и `web-evaluator-db` со статусом `Up`. У `db` — `(healthy)`.

### 8.2. Миграции

```bash
docker exec web-evaluator-db psql -U postgres -d web_evaluator -c "SELECT version, description FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 3;"
```

**Ожидаем:** последняя версия `12`, описание `add artifacts cleaned at`.

**Возможно:** если таблицы `flyway_schema_history` нет, миграции не применялись через Flyway; тогда смотреть `\dt`.

```bash
docker exec web-evaluator-db psql -U postgres -d web_evaluator -c "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'jobs_scenario_type_check';"
```

**Ожидаем:** в списке есть `'BDD'` и `'MONKEY_AI'` (миграция V11).

### 8.3. Валидация

Файл `/tmp/bdd.json` (одна строка):

```json
{"stepsText":"заголовок страницы равен BundleWatch\nэлемент (h1) виден\nсделай что-нибудь"}
```

```bash
curl -s -X POST http://localhost:8080/api/v1/bdd/validate -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" --data-binary @/tmp/bdd.json
```

**Ожидаем:** `"valid":false`; первые два шага `"recognized":true`, третий — `"recognized":false` с `"reason":"Команда не распознана"`.

**Возможно:** `401` с `Invalid or revoked API Key` — ключ неверный или удалён.

### 8.4. Запуск: пример 1 (ожидаем SUCCESS)

Файл `/tmp/bdd_run.json` (одна строка):

```json
{"url":"https://bundlewatch.io/","scenarioType":"BDD","scenarioConfig":"{\"stepsText\":\"заголовок страницы равен BundleWatch — JavaScript bundle size checks for CI\\nэлемент (h1) виден\\nтекст элемента (h1) равен BundleWatch\\nскроллю на 0 800\\nжду 500 мс\",\"errorScreenshots\":true}"}
```

```bash
curl -s -X POST http://localhost:8080/api/v1/runs -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" --data-binary @/tmp/bdd_run.json
```

**Ожидаем:** `202`, `{"jobId":"…","status":"PENDING"}`.

```bash
export JOB_ID="подставьте_jobId"
curl -s http://localhost:8080/api/v1/runs/$JOB_ID -H "X-API-Key: $API_KEY"
```

**Ожидаем:** через 10–30 с `"status":"SUCCESS"`, `goalAchieved: true`, пять шагов со `status: "success"`.

**Возможно:** `RUNNING` — подождать и повторить.

### 8.5. Поля шагов (пример 1)

В ответе 8.4:

**Ожидаем:** `report.steps[0]` — `"gherkinLine":"заголовок страницы равен BundleWatch — JavaScript bundle size checks for CI"`, `"expected"` и `"actual"` равны заголовку страницы. `report.steps[2]` (`текст элемента (h1)`) — `"expected":"BundleWatch"`, `"actual":"BundleWatch"`.

**Возможно:** если на сайте изменился заголовок или текст `h1`, шаг станет `failed` с той же структурой полей.

### 8.6. Пример 2: ожидаемые ошибки

Файл `/tmp/bdd_fail.json`:

```json
{"url":"https://bundlewatch.io/","scenarioType":"BDD","scenarioConfig":"{\"stepsText\":\"заголовок страницы равен BundleWatch — неверный заголовок\\nнажимаю на кнопку (a[href=\\\"/guide/what-is-it\\\"])\\nэлемент (#no-such-element) виден\",\"errorScreenshots\":true,\"elementTimeoutMs\":3000}"}
```

```bash
curl -s -X POST http://localhost:8080/api/v1/runs -H "Content-Type: application/json" -H "X-API-Key: $API_KEY" --data-binary @/tmp/bdd_fail.json
```

Затем повторить `GET` с новым `JOB_ID`.

**Ожидаем:**

- общий `"status":"FAILED"`, `goalAchieved: false`, `errorCount: 2`;
- шаг 1: `"status":"failed"`, `"expected":"BundleWatch — неверный заголовок"`, `"actual":"BundleWatch — JavaScript bundle size checks for CI"`, `errors` содержит `ожидалось «…», получено «…»`;
- шаг 2: `"status":"success"` (переход на `/guide/what-is-it`);
- шаг 3: `"status":"failed"`, `errors` непустой, без `expected`/`actual`, есть `screenshotFile: "step_3_screenshot.png"`.

**Возможно:** шаг 3 может упасть не по таймауту, а по другой причине. Текст ошибки в `errors` это покажет.

### 8.7. Скриншоты

```bash
curl -s http://localhost:8080/api/v1/runs/$JOB_ID/screenshots/step_3_screenshot.png -H "X-API-Key: $API_KEY"
```

**Ожидаем:** `{"url":"https://…"}` — presigned-ссылка S3.

**Возможно:** `404`, если скриншот не сохранился (например, сбой загрузки в S3; в логах будет `Screenshot upload failed`). Номер берите из `screenshotFile` упавшего шага. Чекбокс `errorScreenshots` влияет только на показ ссылки в `job.html`, эндпоинт работает независимо от него.

### 8.8. Лимит времени

Файл `/tmp/bdd_timeout.json`:

```json
{"url":"https://bundlewatch.io/","scenarioType":"BDD","scenarioConfig":"{\"stepsText\":\"жду 2000 мс\\nжду 2000 мс\\nжду 2000 мс\",\"maxDurationSeconds\":1}"}
```

**Ожидаем:** шаг 1 `success`. Перед шагом 2 прошло больше 1 с, поэтому шаг 2 — `action: "timeout"`, `status: "failed"`, `errors: ["Превышено максимальное время выполнения: 1 с"]`. Шаг 3 в отчёт не попадает. Общий статус `FAILED`.

**Возможно:** время отсчитывается с момента после навигации и учётных данных, поэтому загрузка страницы в лимит не входит.

### 8.9. Удаление

```bash
curl -s -o /dev/null -w "%{http_code}\n" -X DELETE http://localhost:8080/api/v1/runs/$JOB_ID -H "X-API-Key: $API_KEY"
```

**Ожидаем:** `204`.

**Возможно:** `404`, если задача чужая (не ADMIN).

### 8.10. F12 на `run.html`

| Проверка | Где | Ожидаем |
|---|---|---|
| Выбор BDD | `run.html`, Elements | виден `bdd-block` и `bdd-config-hints`, `monkey-config-hints` скрыт |
| Загрузка `.txt`/`.json` | кнопка «Загрузить файл» | текст появляется в textarea |
| Загрузка другого типа | выбор `.docx` | сообщение «Поддерживаются только файлы .txt и .json» |
| «Проверить» | Network → `bdd/validate` | `200`; в UI список ✓/✗ с причиной |
| Запуск BDD | Network → `runs` | `202`; переход на `job.html?id=…` |
| Консоль отчёта | `job.html`, Console | нет `TypeError`/`ReferenceError` |
| `expected`/`actual` | DOM строки таблицы | под `gherkinLine` строка `ожидалось: … · получено: …` |
| Скриншот | кнопка «📷 Скачать скриншот» | клик → Network `…/screenshots/…` → `200`, открывается новая вкладка |
| Повтор по seed | `run.html`, конфиг `{"seed":N}` | поля URL, шагов, скриншотов заблокированы, подсказка «Запуск по seed»; уходит `{"seed":N}` с пустым `url` |

**Возможно:** в Console могут быть `Failed to load resource` для favicon или сторонних скриптов — это не ошибка сценария.

## 9. Ограничения

- Селекторы — Playwright-селекторы. Если на сайте нет нужного элемента, шаг упадёт: это ожидаемое поведение, а не ошибка движка.
- `throttleMs` и `maxDurationSeconds` работают между шагами, а не внутри шага: один долгий `wait` или `waitForVisible` может превысить лимит.
- `dragAndDrop`, `scroll` и `assertVisible` проверены на уровне кода, а не на всех сайтах.
- `BDD-AI` (LLM-генерация шагов) не реализован.
