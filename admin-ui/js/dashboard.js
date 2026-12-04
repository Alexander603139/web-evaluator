// admin-ui/js/dashboard.js
(function () {
    'use strict';

    if (!window.wev.requireAuth()) return;

    const REFRESH_MS = 5000;
    let refreshTimer = null;
    let isLoading = false;
    let currentRuns = []; // Храним текущий список для кнопки "Удалить все"

    // ---------- Helpers ----------
    function escapeHtml(s) {
        if (s == null) return '';
        return String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    function isActive(run) {
        return run && (run.status === 'PENDING' || run.status === 'RUNNING');
    }

    function statusClass(status) {
        if (status === 'SUCCESS') return 'badge-success';
        if (status === 'FAILED')  return 'badge-failed';
        return 'badge-pending';
    }

    // ---------- Header ----------
    function renderHeader() {
        const user = window.wev.getCurrentUser();
        const info = document.getElementById('user-info');
        const isAdmin = user && user.role === 'ADMIN';

        if (user && info) {
            info.innerHTML = '<strong>' + escapeHtml(user.username) + '</strong> <span class="text-muted">(' + escapeHtml(user.role) + ')</span>';
        }

        if (isAdmin) {
            document.getElementById('btn-delete-all').style.display = 'inline-flex';
        }

        document.getElementById('logout-btn').addEventListener('click', function () {
            if (confirm('Выйти из аккаунта?')) window.wev.logout();
        });
    }

    function updateRefreshStatus(hasActive) {
        const el = document.getElementById('refresh-status');
        if (!el) return;
        const t = new Date().toLocaleTimeString('ru-RU');
        if (hasActive) {
            el.innerHTML = '<span style="display:inline-block;width:6px;height:6px;border-radius:50%;background:#F59E0B;vertical-align:middle;margin-right:6px;"></span>Автообновление · ' + t;
        } else {
            el.textContent = 'Обновлено: ' + t;
        }
    }

    // ---------- Rendering ----------
    function renderRuns(runs) {
        const wrap = document.getElementById('runs-wrap');
        if (!wrap) return;
        currentRuns = runs || [];

        if (!runs || runs.length === 0) {
            wrap.innerHTML = '<div class="card"><p class="text-muted" style="margin:0">Задач пока нет. Нажмите «Запустить тест», чтобы создать первую.</p></div>';
            document.getElementById('btn-delete-selected').style.display = 'none';
            return;
        }

        const currentUser = window.wev.getCurrentUser();
        const isAdmin = currentUser && currentUser.role === 'ADMIN';

        const rows = runs.map(function (run) {
            const jobId = run.jobId || run.id || '';
            const shortId = jobId ? jobId.substring(0, 8) : '—';
            const status = run.status || 'UNKNOWN';
            const createdAt = window.wev.formatDate(run.createdAt);
            const duration = window.wev.formatDuration(run.startedAt, run.finishedAt);
            const isSaved = run.isSaved ? true : false;

            // Подсветка сохраненных строк
            const rowStyle = isSaved ? 'background-color: rgba(62, 207, 142, 0.08);' : '';

            return (
            '<tr style="' + rowStyle + '">' +
            '<td><input type="checkbox" class="job-checkbox" value="' + jobId + '"></td>' +
            '<td class="mono"><a href="job.html?id=' + encodeURIComponent(jobId) + '">' + escapeHtml(shortId) + '</a></td>' +
            '<td class="mono text-muted">' + escapeHtml(run.seed || '—') + '</td>' +
            '<td><span class="badge ' + statusClass(status) + '">' + escapeHtml(status) + '</span></td>' +
            '<td>' + escapeHtml(run.scenarioType || '—') + '</td>' +
            (isAdmin ? '<td>' + escapeHtml(run.username || '—') + '</td>' : '') +
            '<td class="mono" style="max-width:200px; overflow:hidden; text-overflow:ellipsis; white-space:nowrap;" title="' + escapeHtml(run.targetUrl || '') + '">' + escapeHtml(run.targetUrl || '—') + '</td>' +
            '<td><input type="text" class="input comment-input" style="padding: 4px 8px; font-size: 12px; width: 100%; min-width: 150px;" value="' + escapeHtml(run.comment || '') + '" data-id="' + jobId + '" placeholder="..."></td>' +
            '<td class="text-muted text-sm">' + escapeHtml(createdAt) + '</td>' +
            '<td class="text-muted text-sm">' + escapeHtml(duration) + '</td>' +
            '<td style="text-align: center;">' +
            '<button class="btn btn-sm save-btn ' + (isSaved ? 'btn-primary' : 'btn-secondary') + '" data-id="' + jobId + '" title="Сохранить для RAG">' + (isSaved ? '★' : '☆') + '</button>' +
            '</td>' +
            '</tr>'
            );
        }).join('');

        wrap.innerHTML =
        '<div class="table-wrap"><table class="table">' +
        '<thead><tr>' +
        '<th style="width: 40px;"></th>' +
        '<th>ID</th>' +
        '<th>SEED</th>' +
        '<th>Статус</th>' +
        '<th>Сценарий</th>' +
        (isAdmin ? '<th>Пользователь</th>' : '') +
        '<th>URL</th>' +
        '<th>КОММЕНТАРИИ</th>' +
        '<th>Создана</th>' +
        '<th>Длительность</th>' +
        '<th style="text-align: center;">★</th>' +
        '</tr></thead>' +
        '<tbody>' + rows + '</tbody>' +
        '</table></div>';

        bindTableEvents(wrap);
    }

    // ---------- Table Event Binding ----------
    function bindTableEvents(wrap) {
        // Чекбоксы и комментарии
        wrap.addEventListener('change', async (e) => {
            if (e.target.classList.contains('job-checkbox')) {
                const checked = document.querySelectorAll('.job-checkbox:checked').length;
                document.getElementById('btn-delete-selected').style.display = checked > 0 ? 'inline-flex' : 'none';
            }

            // Сохранение комментария по потере фокуса (клик вне поля)
            if (e.target.classList.contains('comment-input')) {
                const id = e.target.getAttribute('data-id');
                const val = e.target.value;
                try {
                    await window.wev.api.updateJobComment(id, val);
                    window.wev.showMessage('#message', 'Комментарий сохранен', 'success');
                } catch (err) {
                    window.wev.showMessage('#message', 'Ошибка сохранения комментария: ' + err.message, 'error');
                }
            }
        });

        // Кнопка "Сохранить" (звездочка)
        wrap.addEventListener('click', async (e) => {
            const btn = e.target.closest('.save-btn');
            if (!btn) return;

            const id = btn.getAttribute('data-id');
            btn.disabled = true;
            btn.style.opacity = '0.5'; // Визуальный отклик, что идет запрос

            try {
                await window.wev.api.toggleJobSave(id);
                loadRuns(); // Перезагружаем список, чтобы обновить цвет и подсветку
            } catch (err) {
                window.wev.showMessage('#message', err.message || 'Ошибка сохранения', 'error');
            } finally {
                // Если таблица не перерисовалась (ошибка), возвращаем кнопку в строй
                if (document.body.contains(btn)) {
                    btn.disabled = false;
                    btn.style.opacity = '1';
                }
            }
        });
    }

    // ---------- Data loading / auto-refresh ----------
    function scheduleRefresh(shouldRefresh) {
        if (refreshTimer) {
            clearTimeout(refreshTimer);
            refreshTimer = null;
        }
        if (shouldRefresh) {
            refreshTimer = setTimeout(loadRuns, REFRESH_MS);
        }
    }

    async function loadRuns() {
        if (isLoading) return;

        // Если пользователь сейчас вводит комментарий, не перерисовываем таблицу!
        if (document.activeElement && document.activeElement.tagName === 'INPUT') {
            scheduleRefresh(true);
            return;
        }

        isLoading = true;
        try {
            const runs = await window.wev.api.listRuns();
            renderRuns(runs);
            window.wev.hideMessage('#message');
            const hasActive = (runs || []).some(isActive);
            updateRefreshStatus(hasActive);
            scheduleRefresh(hasActive);
        } catch (err) {
            if (err && err.status === 401) return;
            window.wev.showMessage('#message', err.message || 'Не удалось загрузить задачи', 'error');
            updateRefreshStatus(false);
            scheduleRefresh(true);
        } finally {
            isLoading = false;
        }
    }

    // ---------- Bulk Actions ----------
    document.getElementById('btn-delete-selected').addEventListener('click', async () => {
        const checked = Array.from(document.querySelectorAll('.job-checkbox:checked')).map(cb => cb.value);
        if (!checked.length) return;
        if (!confirm(`Удалить выбранные задачи (${checked.length} шт)?`)) return;

        try {
            await Promise.all(checked.map(id => window.wev.api.deleteRun(id)));
            window.wev.showMessage('#message', 'Выбранные задачи удалены', 'success');
            document.getElementById('btn-delete-selected').style.display = 'none';
            loadRuns();
        } catch (err) {
            window.wev.showMessage('#message', err.message, 'error');
        }
    });

    document.getElementById('btn-delete-all').addEventListener('click', async () => {
        if (!confirm('Вы уверены, что хотите удалить ВСЕ задачи? Это действие необратимо.')) return;

        try {
            // Используем Promise.all для параллельного удаления
            await Promise.all(currentRuns.map(run => window.wev.api.deleteRun(run.jobId)));
            window.wev.showMessage('#message', 'Все задачи удалены', 'success');
            loadRuns();
        } catch (err) {
            window.wev.showMessage('#message', err.message, 'error');
        }
    });

    // ---------- Init ----------
    renderHeader();
    loadRuns();

    window.addEventListener('visibilitychange', function () {
        if (document.visibilityState === 'visible') loadRuns();
    });
})();