// admin-ui/js/run.js
(function () {
    'use strict';

    if (!window.wev.requireAuth()) return;

    // --- Header ---
    const user = window.wev.getCurrentUser();
    if (user) {
        document.getElementById('user-info').innerHTML =
        '<strong>' + user.username + '</strong> <span class="text-muted">(' + user.role + ')</span>';
    }
    document.getElementById('logout-btn').addEventListener('click', () => {
        if (confirm('Выйти из аккаунта?')) window.wev.logout();
    });

    // --- UI Logic: Credentials Toggle ---
    const useCredCheckbox = document.getElementById('use-cred');
    const credFields = document.getElementById('cred-fields');
    const credTypeSelect = document.getElementById('cred-type');
    const credLoginFields = document.getElementById('cred-login-fields');
    const credTokenFields = document.getElementById('cred-token-fields');

    useCredCheckbox.addEventListener('change', (e) => {
        credFields.style.display = e.target.checked ? 'block' : 'none';
    });

    credTypeSelect.addEventListener('change', (e) => {
        const type = e.target.value;
        if (type === 'FORM_LOGIN' || type === 'BASIC_AUTH') {
            credLoginFields.style.display = 'flex';
            credTokenFields.style.display = 'none';
        } else {
            credLoginFields.style.display = 'none';
            credTokenFields.style.display = 'block';
        }
    });

    // --- Form Submit ---
    const form = document.getElementById('run-form');

    // --- UI Logic: Scenario Type Defaults ---
    const scenarioTypeSelect = document.getElementById('scenarioType');
    const scenarioConfigTextarea = document.getElementById('scenarioConfig');

    const defaults = {
        MONKEY: JSON.stringify({
            seed: null, totalActions: 50, maxDurationSeconds: 60, throttleMs: 200,
            elementTimeoutMs: 3000, navigationTimeoutMs: 30000,
            clickWeight: 40, typeWeight: 15, scrollWeight: 25, keyboardWeight: 10,
            navigationWeight: 10, stayOnDomain: true,
            blacklistSelectors: ["#logout", ".btn-delete"], stopOnFailure: false
        }, null, 2),
        EXPLORATORY: JSON.stringify({
            maxPages: 10, stayOnDomain: true
        }, null, 2)
    };

    scenarioTypeSelect.addEventListener('change', (e) => {
        scenarioConfigTextarea.value = defaults[e.target.value] || '{}';
    });

    const submitBtn = document.getElementById('submit-btn');
    const msg = document.getElementById('message');

    form.addEventListener('submit', async (e) => {
        e.preventDefault();
        window.wev.hideMessage(msg);

        const url = document.getElementById('url').value.trim();
        const scenarioType = document.getElementById('scenarioType').value;
        const configText = document.getElementById('scenarioConfig').value.trim();

        // 1. Валидация URL
        if (!url.startsWith('https://')) {
            return window.wev.showMessage(msg, 'URL должен начинаться с https://', 'error');
        }

        // 2. Валидация JSON
        let scenarioConfig = '{}';
        if (configText) {
            try {
                // Убираем запятые перед закрывающей скобкой
                let cleanConfig = configText.replace(/,\s*}/g, '}');
                JSON.parse(cleanConfig);
                scenarioConfig = cleanConfig; // Бэкенд ждет строку с JSON
            } catch (err) {
                return window.wev.showMessage(msg, 'Некорректный JSON в конфигурации: ' + err.message, 'error');
            }
        }

        // 3. Сборка Credentials
        let credential = null;
        if (useCredCheckbox.checked) {
            const type = credTypeSelect.value;
            if (type === 'FORM_LOGIN' || type === 'BASIC_AUTH') {
                const u = document.getElementById('cred-user').value;
                const p = document.getElementById('cred-pass').value;
                if (!u || !p) return window.wev.showMessage(msg, 'Заполните логин и пароль', 'error');
                credential = { type, username: u, password: p };
            } else {
                const t = document.getElementById('cred-token').value;
                if (!t) return window.wev.showMessage(msg, 'Заполните токен', 'error');
                credential = { type, token: t };
            }
        }

        // 4. Отправка
        const payload = {
            url: url,
            scenarioType: scenarioType,
            scenarioConfig: scenarioConfig
        };
        if (credential) payload.credential = credential;

        submitBtn.disabled = true;
        const originalText = submitBtn.textContent;
        submitBtn.innerHTML = '<span class="spinner"></span> Запуск…';

        try {
            const res = await window.wev.api.createRun(payload);
            // res = { jobId: "...", status: "PENDING" }
            window.location.href = 'job.html?id=' + encodeURIComponent(res.jobId);
        } catch (err) {
            if (err.status === 400) {
                // Ошибка валидации (например, от SecurityPolicy)
                window.wev.showMessage(msg, err.message || 'Ошибка валидации данных', 'error');
            } else if (err.status === 401) {
                // api.js сам сделает редирект
            } else {
                window.wev.showMessage(msg, err.message || 'Ошибка при создании задачи', 'error');
            }
            submitBtn.disabled = false;
            submitBtn.textContent = originalText;
        }
    });
})();