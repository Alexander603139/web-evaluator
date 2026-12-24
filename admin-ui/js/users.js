// admin-ui/js/users.js
(function () {
    'use strict';

    if (!window.wev.requireAuth()) return;

    const user = window.wev.getCurrentUser();

    // Защита: если не админ — выкидываем на дашборд
    if (!user || user.role !== 'ADMIN') {
        window.location.replace('dashboard.html');
        return;
    }

    // Header
    document.getElementById('user-info').innerHTML =
    '<strong>' + window.wev.escapeHtml(user.username) + '</strong> <span class="text-muted">(' + window.wev.escapeHtml(user.role) + ')</span>';

    document.getElementById('logout-btn').addEventListener('click', () => {
        if (confirm('Выйти из аккаунта?')) window.wev.logout();
    });

    const msg = document.getElementById('message');
    const tableBody = document.getElementById('users-body');
    const createForm = document.getElementById('create-user-form');

    async function loadUsers() {
        try {
            const users = await window.wev.api.listUsers();
            tableBody.innerHTML = '';

            users.forEach(u => {
                const tr = document.createElement('tr');
                const isSelf = u.username === user.username; // Нельзя удалить самого себя

                tr.innerHTML = `
          <td><strong>${window.wev.escapeHtml(u.username)}</strong></td>
          <td><span class="badge ${u.role === 'ADMIN' ? 'badge-success' : ''}">${u.role}</span></td>
          <td>
            ${u.role === 'ADMIN'
              ? '<span class="text-muted text-xs">Включено по умолчанию</span>'
              : `<input type="checkbox" class="ai-toggle" data-id="${u.id}" ${u.aiEnabled ? 'checked' : ''}>`
            }
          </td>
          <td class="text-muted text-sm">${window.wev.formatDate(u.createdAt)}</td>
          <td><input type="text" class="input comment-input" style="padding:4px 8px; font-size:12px; width:180px;" value="${window.wev.escapeHtml(u.comment || '')}" data-id="${u.id}" placeholder="..."></td>
          <td style="text-align: right;">
            ${!isSelf ? `<button class="btn btn-danger btn-sm delete-btn" data-id="${u.id}" data-name="${window.wev.escapeHtml(u.username)}">Удалить</button>` : '<span class="text-muted text-xs">Это вы</span>'}
          </td>
        `;
                tableBody.appendChild(tr);
            });

            // Bind delete buttons
            document.querySelectorAll('.delete-btn').forEach(btn => {
                btn.addEventListener('click', async (e) => {
                    const id = e.target.getAttribute('data-id');
                    const name = e.target.getAttribute('data-name');
                    if (!confirm(`Удалить пользователя "${name}"? Все его задачи останутся в БД, но доступ будет закрыт.`)) return;

                    try {
                        await window.wev.api.deleteUser(id);
                        window.wev.showMessage(msg, `Пользователь "${name}" удален`, 'success');
                        loadUsers();
                    } catch (err) {
                        window.wev.showMessage(msg, err.message || 'Ошибка удаления', 'error');
                    }
                });
            });

        } catch (err) {
            tableBody.innerHTML = '<tr><td colspan="6" class="text-danger">Ошибка загрузки пользователей</td></tr>';
            window.wev.showMessage(msg, err.message || 'Доступ запрещен', 'error');
        }
    }

    createForm.addEventListener('submit', async (e) => {
        e.preventDefault();
        window.wev.hideMessage(msg);

        const username = document.getElementById('new-username').value.trim();
        const password = document.getElementById('new-password').value;
        const role = document.getElementById('new-role').value;

        const btn = createForm.querySelector('button[type="submit"]');
        btn.disabled = true;
        btn.innerHTML = '<span class="spinner"></span>...';

        try {
            await window.wev.api.createUser({ username, password, role });
            window.wev.showMessage(msg, `Пользователь ${username} создан`, 'success');
            createForm.reset();
            loadUsers();
        } catch (err) {
            window.wev.showMessage(msg, err.message || 'Ошибка создания', 'error');
        } finally {
            btn.disabled = false;
            btn.textContent = 'Создать';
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
        if (e.target.classList.contains('ai-toggle')) {
            const id = e.target.getAttribute('data-id');
            const val = e.target.checked;
            try {
                await window.wev.api.setUserAiEnabled(id, val);
                window.wev.showMessage(msg, 'AI-доступ обновлён', 'success');
            } catch (err) {
                e.target.checked = !val;
                window.wev.showMessage(msg, err.message || 'Ошибка обновления AI-доступа', 'error');
            }
        }
    });

    loadUsers();
})();