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
          <td style="text-align: right;">
            <button class="btn btn-danger btn-sm revoke-btn" data-id="${key.id}" data-name="${window.wev.escapeHtml(key.name)}">
              Отозвать
            </button>
          </td>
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

    // --- Init ---
    loadKeys();
})();