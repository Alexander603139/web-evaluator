// admin-ui/js/profile.js
(function () {
    'use strict';

    if (!window.wev.requireAuth()) return;

    const msg = document.getElementById('message');

    // --- Header & Profile Info ---
    const user = window.wev.getCurrentUser();
    if (user) {
        document.getElementById('user-info').innerHTML =
        '<strong>' + window.wev.escapeHtml(user.username) + '</strong> <span class="text-muted">(' + window.wev.escapeHtml(user.role) + ')</span>';

        document.getElementById('profile-username').textContent = user.username;
        const roleBadge = document.getElementById('profile-role');
        roleBadge.textContent = user.role;
        // Выделим ADMIN цветом
        if (user.role === 'ADMIN') {
            roleBadge.className = 'badge badge-success';
        }
    }

    document.getElementById('logout-btn').addEventListener('click', () => {
        if (confirm('Выйти из аккаунта?')) window.wev.logout();
    });

    // --- API Keys: Elements ---
    const tableBody = document.getElementById('keys-body');
    const createForm = document.getElementById('create-key-form');
    const keyNameInput = document.getElementById('key-name');

    const newKeyAlert = document.getElementById('new-key-alert');
    const newKeyValue = document.getElementById('new-key-value');
    const copyBtn = document.getElementById('copy-key-btn');

    // --- API Keys: Load ---
    async function loadKeys() {
        try {
            const keys = await window.wev.api.listApiKeys();
            tableBody.innerHTML = '';

            if (!keys || keys.length === 0) {
                tableBody.innerHTML = '<tr><td colspan="4" class="text-muted">У вас пока нет API-ключей.</td></tr>';
                return;
            }

            keys.forEach(key => {
                const tr = document.createElement('tr');
                const lastUsed = key.lastUsedAt ? window.wev.formatDate(key.lastUsedAt) : 'Никогда';

                tr.innerHTML = `
          <td><strong>${window.wev.escapeHtml(key.name)}</strong></td>
          <td><span class="badge">${window.wev.escapeHtml(key.permissions || '—')}</span></td>
          <td class="text-muted text-sm">${lastUsed}</td>
          <td><input type="text" class="input comment-input" style="padding:4px 8px; font-size:12px; width:180px;" value="${window.wev.escapeHtml(key.comment || '')}" data-id="${key.id}" placeholder="..."></td>
          <td style="text-align: right;"><button class="btn btn-danger btn-sm revoke-btn" data-id="${key.id}" data-name="${window.wev.escapeHtml(key.name)}">Отозвать</button></td>
        `;
                tableBody.appendChild(tr);
            });

            // Bind revoke buttons
            document.querySelectorAll('.revoke-btn').forEach(btn => {
                btn.addEventListener('click', async (e) => {
                    const id = e.target.getAttribute('data-id');
                    const name = e.target.getAttribute('data-name');

                    if (!confirm(`Вы уверены, что хотите отозвать ключ "${name}"?\nПриложения, использующие его, потеряют доступ.`)) {
                        return;
                    }

                    try {
                        await window.wev.api.deleteApiKey(id);
                        window.wev.showMessage(msg, `Ключ "${name}" успешно отозван`, 'success');
                        loadKeys(); // refresh
                    } catch (err) {
                        window.wev.showMessage(msg, err.message || 'Ошибка отзыва ключа', 'error');
                    }
                });
            });

        } catch (err) {
            if (err.status === 401) return; // redirect
            tableBody.innerHTML = '<tr><td colspan="4" class="text-danger">Ошибка загрузки ключей</td></tr>';
            window.wev.showMessage(msg, err.message || 'Не удалось загрузить список ключей', 'error');
        }
    }

    // --- API Keys: Create ---
    createForm.addEventListener('submit', async (e) => {
        e.preventDefault();
        window.wev.hideMessage(msg);
        newKeyAlert.style.display = 'none';

        const name = keyNameInput.value.trim();
        if (!name) return;

        const submitBtn = createForm.querySelector('button[type="submit"]');
        submitBtn.disabled = true;
        submitBtn.innerHTML = '<span class="spinner"></span> Создание…';

        try {
            const res = await window.wev.api.createApiKey(name);

            // Показываем созданный ключ
            newKeyValue.value = res.apiKey;
            newKeyAlert.style.display = 'block';

            // Очищаем форму и перезагружаем таблицу
            keyNameInput.value = '';
            loadKeys();

        } catch (err) {
            window.wev.showMessage(msg, err.message || 'Не удалось создать ключ', 'error');
        } finally {
            submitBtn.disabled = false;
            submitBtn.textContent = 'Создать ключ';
        }
    });

    // --- Copy to clipboard ---
    copyBtn.addEventListener('click', () => {
        newKeyValue.select();
        newKeyValue.setSelectionRange(0, 99999); // For mobile

        try {
            navigator.clipboard.writeText(newKeyValue.value);
            const originalText = copyBtn.textContent;
            copyBtn.textContent = 'Скопировано!';
            copyBtn.classList.remove('btn-primary');
            copyBtn.classList.add('btn-secondary');

            setTimeout(() => {
                copyBtn.textContent = originalText;
                copyBtn.classList.remove('btn-secondary');
                copyBtn.classList.add('btn-primary');
            }, 2000);
        } catch (e) {
            // Fallback
            document.execCommand('copy');
            alert('Скопировано!');
        }
    });

    // Сохранение комментариев
    document.body.addEventListener('change', async (e) => {
        if (e.target.classList.contains('comment-input')) {
            const id = e.target.getAttribute('data-id');
            const val = e.target.value;
            try {
                // В users.js вызываем updateUserComment, в profile.js - updateApiKeyComment
                await window.wev.api.updateUserComment(id, val);
                window.wev.showMessage(msg, 'Комментарий сохранен', 'success');
            } catch (err) {
                window.wev.showMessage(msg, 'Ошибка сохранения', 'error');
            }
        }
    });

    // --- RAG reindex ---
    const reindexBtn = document.getElementById('reindex-rag-btn');
    const reindexStatusEl = document.getElementById('reindex-rag-status');
    let pollRetries = 0;

    async function pollReindex() {
        try {
            const s = await window.wev.api.getRagReindexStatus();
            pollRetries = 0; // успешный ответ — сбрасываем счётчик
            if (s.status === 'RUNNING') {
                reindexStatusEl.textContent = `Индексация: ${s.processed || 0} / ${s.total || '?'}…`;
                reindexBtn.disabled = true;
                setTimeout(pollReindex, 2000);
            } else if (s.status === 'COMPLETED') {
                reindexStatusEl.textContent = `Готово. Обработано: ${s.total || 0}`;
                reindexBtn.disabled = false;
            } else if (s.status === 'FAILED') {
                reindexStatusEl.textContent = `Ошибка: ${s.error || ''}`;
                reindexBtn.disabled = false;
            } else {
                reindexStatusEl.textContent = '';
                reindexBtn.disabled = false;
            }
        } catch (e) {
            pollRetries++;
            if (pollRetries >= 15) {
                reindexStatusEl.textContent = 'Ошибка получения статуса (попробуйте перезагрузить страницу)';
                reindexBtn.disabled = false;
                pollRetries = 0;
                return;
            }
            setTimeout(pollReindex, 2000);
        }
    }

    reindexBtn.addEventListener('click', async () => {
        if (!confirm('Пересчитать векторы RAG для всех сохранённых задач? Это займёт время.')) return;
        reindexBtn.disabled = true;
        reindexStatusEl.textContent = 'Запуск…';
        try {
            await window.wev.api.startRagReindex();
            pollReindex();
        } catch (err) {
            if (err.status === 409) {
                window.wev.showMessage(msg, 'Переиндексация уже идёт', 'warning');
                pollReindex();
            } else {
                reindexStatusEl.textContent = '';
                reindexBtn.disabled = false;
                window.wev.showMessage(msg, err.message || 'Ошибка запуска', 'error');
            }
        }
    });

    // При загрузке страницы — проверить статус (не идёт ли сейчас пересчёт)
    pollReindex();
    // --- Init ---
    loadKeys();
})();