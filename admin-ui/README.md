# Admin UI для web-evaluator

Веб-интерфейс для управления задачами, отчетами и пользователями в системе `web-evaluator`.

## 1. Технологический стек

- **Чистый HTML / CSS / JavaScript (Vanilla JS)**. Никаких сборщиков (Webpack, Vite), npm-зависимостей и фреймворков (React, Vue).
- **Дизайн-система**: Вдохновлена интерфейсом Supabase (светлая тема, акцентный зеленый цвет, шрифты Inter и Source Code Pro).
- **Раздача**: Статические файлы раздаются через Nginx из директории `/opt/web-evaluator/admin-ui/`.

## 2. Структура проекта

Все HTML-файлы лежат в корне папки, а логика и стили вынесены в подпапки:

```text
admin-ui/
├── index.html          # Точка входа (редирект на login или dashboard)
├── login.html          # Страница авторизации
├── dashboard.html      # Список задач (таблица)
├── run.html            # Форма запуска нового теста
├── job.html            # Детальный отчет по задаче (?id=...)
├── profile.html        # Профиль пользователя и API-ключи
├── users.html          # Управление пользователями (только для ADMIN)
├── css/
│   └── style.css       # Единая дизайн-система (переменные, кнопки, таблицы)
└── js/
    ├── api.js          # Ядро (fetch-обертка, JWT, обработка ошибок)
    ├── login.js
    ├── dashboard.js
    ├── run.js
    ├── job.js
    ├── profile.js
    └── users.js
```

## 3. Ключевые страницы и функционал

**Дашборд (dashboard.html):** Отображает список задач. Обычные пользователи (USER) видят только свои задачи, администраторы (ADMIN) — все задачи и дополнительный столбец с именем создателя. Список автоматически обновляется каждые 5 секунд, если есть активные задачи (PENDING, RUNNING).

**Запуск (run.html):** Позволяет выбрать тип сценария (MONKEY / EXPLORATORY), указать URL и JSON-конфиг. Поддерживает опциональную передачу учетных данных (FORM_LOGIN, BASIC_AUTH, BEARER_TOKEN).

**Отчет (job.html):** Показывает метаданные задачи, сводку (summary) и таблицу шагов. Красные комментарии выводятся под шагом; при включённом `errorScreenshots` под ними есть ссылка на скриншот.

**Профиль (profile.html):** Показывает текущего пользователя (данные из JWT) и позволяет создавать/отзывать персональные API-ключи.

**Пользователи (users.html):** Доступна только роли ADMIN. Позволяет просматривать список пользователей, создавать новых и удалять их.

## 4. Архитектура api.js

Файл `api.js` является единой точкой входа для всех запросов к бэкенду. Он подключается на каждой странице до скрипта конкретной страницы.

- **Автоопределение API_BASE:** Если сайт открыт локально (localhost), запросы идут на `http://localhost:8080`. В продакшене — на относительный путь (через Nginx).
- **JWT-токены:** Access и Refresh токены хранятся в `localStorage` (`wev.accessToken`).
- **Обработка 401:** При истечении токена автоматически очищает `localStorage` и редиректит на `login.html`.
- **Утилиты:** Содержит общие функции (например, `formatDate`, `formatDuration`, `escapeHtml`).

## 5. Защита и безопасность

- **Фронтенд:** Проверка авторизации (`requireAuth()`) и ролей выполняется на уровне JS. Кнопки и ссылки, недоступные пользователю, скрываются из DOM.
- **Бэкенд (основная защита):** Все запросы проверяются на стороне Spring Boot (JWT / API Key + `@PreAuthorize`). Попытка обычного пользователя вызвать `GET /api/v1/users` вернет `403 Forbidden`.
- **XSS:** Все данные, выводимые в HTML из ответов API (URL, имена, ошибки), проходят через `escapeHtml()`.

## 6. Локальная разработка

Так как это статический сайт, для разработки не нужен Node.js. Достаточно запустить любой локальный веб-сервер (например, расширение Live Server в VS Code или `python -m http.server 5500 --directory admin-ui`).

Для локальной разработки фронтенд должен знать, куда стучаться, поэтому бэкенд должен быть запущен на `http://localhost:8080` (CORS на бэкенде настроен на разрешение запросов с локальных портов).

## 7. Деплой

Файлы из этой папки отправляются на сервер через GitHub Actions (SCP). Nginx раздает их как статику по пути `/admin/`.

```nginx
location /admin/ {
    alias /opt/web-evaluator/admin-ui/;
    index index.html;
}
```

### Проверка очистки артефактов на VPS

Очистка скриншотов и отчётов в S3 появилась вместе с миграцией V12 (`jobs.artifacts_cleaned_at`). Проверки ниже выполняются на сервере из папки `/opt/web-evaluator` и только читают данные.

1. Контейнеры работают и приложение отвечает:

   ```bash
   docker compose ps
   curl -s http://localhost:8080/actuator/health
   ```

2. Миграция V12 применена (`success = t`):

   ```bash
   docker compose exec db psql -U postgres -d web_evaluator -c "SELECT version, description, success FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 3;"
   ```

   Ожидается строка `12 | add artifacts cleaned at | t`.

3. Колонка `artifacts_cleaned_at` создана с типом `timestamp with time zone`:

   ```bash
   docker compose exec db psql -U postgres -d web_evaluator -c "SELECT column_name, data_type FROM information_schema.columns WHERE table_name='jobs' AND column_name='artifacts_cleaned_at';"
   ```

4. Количество задач, которые попадут под очистку при сроке 30 дней (только подсчёт, без изменений):

   ```bash
   docker compose exec db psql -U postgres -d web_evaluator -c "SELECT count(*) FROM jobs j WHERE j.finished_at < now() - interval '30 days' AND j.artifacts_cleaned_at IS NULL AND j.status IN ('SUCCESS','FAILED','CANCELLED') AND NOT EXISTS (SELECT 1 FROM saved_jobs s WHERE s.job_id = j.id);"
   ```

   Пока самые старые завершённые задачи моложе 30 дней, результат равен `0`. Это не ошибка.

5. Логи очистки и ошибок удаления за последние сутки:

   ```bash
   docker compose logs --since 24h 2>&1 | grep -iE "artifact|cleanup"
   ```

   Признаки работы: `Artifact cleanup: N of M jobs cleaned` (запуск в 03:00 по умолчанию, пишется только когда есть кандидаты) и `Deleted N artifacts for job ...` (удаление задачи через UI). Строки `Failed to delete artifacts` или `Artifact cleanup failed` означают, что S3 не отвечает или ключи недоступны.

6. Содержимое бакета S3. Нужен пакет `awscli` (`apt install awscli`). Ключи передаются из `.env` явно:

   ```bash
   set -a; source .env; set +a
   AWS_ACCESS_KEY_ID="$S3_ACCESS_KEY" AWS_SECRET_ACCESS_KEY="$S3_SECRET_KEY" aws --endpoint-url "$S3_ENDPOINT" --region "${S3_REGION:-ru-1}" s3 ls "s3://$S3_BUCKET_NAME/" | head -20
   ```

   Ключи задач выглядят как `{jobId}/step_N_screenshot.png`. Ключи RAG-векторов имеют вид `{userId}/vectors/...`. После удаления задачи её префикса `{jobId}/` в списке быть не должно.

## Механизм красного комментария

Красный комментарий в отчёте задачи (`job.html`) — это содержимое массива `step.errors`. Блок выводится для любого шага, у которого массив не пуст, независимо от статуса шага и типа сценария.

### Откуда берётся `errors`

| Источник | Сценарии | Статус шага | Пример текста |
|---|---|---|---|
| JS-ошибки страницы, которые Playwright записал в буфер `PlaywrightActions` | MONKEY, MONKEY_AI | `failed` | `TypeError: ...` |
| Выход за домен или переход на страницу ошибки | MONKEY, MONKEY_AI | `skipped` | `Out of domain bounds. Redirected back to ...` |
| Исключение движка (шаг `fatal_error`) | MONKEY, MONKEY_AI | `failed` | текст исключения |

Для MONKEY_AI добавляются два источника из VLM:

- **VLM-валидация падений** (`vlmFailureValidation`): к `failed`-шагам дописывается строка `[VLM] <причина>`. Шаги `visual_audit` пропускаются. См. `scenario-monkey/README_AI.md`, разделы 4.4 и 12.
- **VLM-аудит во время прогона** (`vlmDuringRunAudit`): если модель вернула `isBroken = true`, создаётся шаг `visual_audit` со статусом `failed`, а причина попадает в `errors` без префикса. Если аудит не удалось выполнить, создаётся шаг `visual_audit` со статусом `skipped` и текстом `VLM audit failed: ...`. См. `README_AI.md`, раздел 4.3.

Не получают красного комментария: `visual_audit` со статусом `passed`, `loop_breaker` (у них только бейдж), а также действие, которое завершилось исключением. Для последнего статус `skipped`, а причина пишется только в debug-лог, в `errors` её нет.

### Как выводится в отчёте

`admin-ui/js/job.js` (функция `renderJob`) собирает HTML-блок для каждого шага:

```javascript
if (step.errors && step.errors.length > 0) {
    errorsHtml = '<div class="step-errors">' +
        step.errors.map(e => window.wev.escapeHtml(e)).join('<br>') +
        '</div>';
}
```

Блок вставляется в ту же ячейку, что и название действия, под ним (и под `input: ...`, если значение вводилось). Строки разделяются `<br>`, текст экранируется через `escapeHtml`.

Красный цвет задаёт CSS-класс `.step-errors` в `admin-ui/css/style.css` (`color: var(--danger)`). В `job.js` инлайн-стиля для цвета нет.

### Ссылка на скриншот под комментарием

Если в конфиге задачи включён `errorScreenshots: true` (чекбокс «Скриншоты при ошибках» на `run.html`), у шага с `screenshotFile` под красным комментарием выводится ссылка «📷 Скачать скриншот».

Ссылка не содержит presigned URL. По клику `job.js` запрашивает `GET /api/v1/runs/{jobId}/screenshots/{filename}` через `api.getScreenshotUrl` (с JWT), получает свежий URL и открывает его в новой вкладке. Так ссылка не протухает, а доступ проверяется по владельцу задачи.

Скриншот снимается для всех `failed`-шагов, независимо от чекбокса, потому что его использует VLM-валидация. Чекбокс управляет только показом ссылки.

### Итоговая таблица

| Шаг | Статус | Что в `errors` | Префикс `[VLM]` |
|---|---|---|---|
| Действие с JS-ошибкой страницы | `failed` | текст ошибки, затем `[VLM] <причина>` (если включена валидация) | да, для VLM-части |
| `visual_audit`, `isBroken = true` | `failed` | причина аудита | нет |
| `visual_audit`, `isBroken = false` | `passed` | пусто | — |
| `loop_breaker` | `success` | пусто | — |

### По сценариям

| Сценарий | Красный комментарий | `[VLM]` и `visual_audit` |
|---|---|---|
| MONKEY_AI | да | да |
| MONKEY | да, только технические ошибки | нет |
| EXPLORATORY | в текущем коде не подтверждено | нет |

Если в отчёте есть префикс `[VLM]` или шаг `visual_audit`, задача была `MONKEY_AI`. Текст без такого префикса может прийти из любого сценария, который использует общий движок шагов.