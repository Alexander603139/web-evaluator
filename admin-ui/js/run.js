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
            doubleClickWeight: 5, navigationWeight: 5, stayOnDomain: true,
            blacklistSelectors: ["#logout", ".btn-delete"], stopOnFailure: false
        }, null, 2),

        MONKEY_AI: JSON.stringify({
            seed: null, totalActions: 50, maxDurationSeconds: 60, throttleMs: 200,
            elementTimeoutMs: 3000, navigationTimeoutMs: 30000,
            clickWeight: 40, typeWeight: 15, scrollWeight: 25, keyboardWeight: 10,
            doubleClickWeight: 5, navigationWeight: 5, stayOnDomain: true,
            blacklistSelectors: ["#logout", ".btn-delete"], stopOnFailure: false
        }, null, 2),

        EXPLORATORY: JSON.stringify({
            maxPages: 10, stayOnDomain: true
        }, null, 2),

        BDD: JSON.stringify({
            seed: null, maxDurationSeconds: 300, throttleMs: 0,
            elementTimeoutMs: 3000, navigationTimeoutMs: 30000,
            stopOnFailure: false
        }, null, 2)
    };

    const errorScreenshotsCb = document.getElementById('error-screenshots');
    const errorScreenshotsGroup = document.getElementById('error-screenshots-group');

    function toggleErrorScreenshots() {
        const t = scenarioTypeSelect.value;
        errorScreenshotsGroup.style.display = (t === 'MONKEY' || t === 'MONKEY_AI' || t === 'BDD') ? 'block' : 'none';
    }

    scenarioTypeSelect.addEventListener('change', (e) => {
        const t = e.target.value;
        scenarioConfigTextarea.value = defaults[t] || '{}';
        toggleMonkeyAiBlock();
        toggleErrorScreenshots();
        toggleBddBlock();
        refreshAiDisabled();
    });

    toggleErrorScreenshots();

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

        if ((scenarioType === 'MONKEY' || scenarioType === 'MONKEY_AI' || scenarioType === 'BDD') && errorScreenshotsCb.checked) {
            const base = JSON.parse(scenarioConfig);
            base.errorScreenshots = true;
            scenarioConfig = JSON.stringify(base);
        }

        if (scenarioType === 'BDD') {
            const stepsText = bddStepsInput.value.trim();
            const base = JSON.parse(scenarioConfig);
            const hasSeed = base.seed !== null && base.seed !== undefined;
            if (!stepsText && !hasSeed) {
                return window.wev.showMessage(msg, 'Добавьте хотя бы один шаг', 'error');
            }
            if (stepsText) {
                base.stepsText = stepsText;
                scenarioConfig = JSON.stringify(base);
            } else {
                // Повтор по seed: бэкенд берёт шаги и параметры из исходной задачи, только если конфиг содержит seed и не больше двух полей
                scenarioConfig = JSON.stringify({ seed: base.seed });
            }
        }

        // Если MONKEY-AI: дописать aiOptions
        if (scenarioType === 'MONKEY_AI') {
            try {
                const base = JSON.parse(scenarioConfig);
                const _thr = parseFloat(ragThresholdInput.value);
                const _int = parseInt(vlmIntervalInput.value, 10);

                base.aiOptions = {
                    embeddingModelId: embSelect.value || null,
                    llmModelId: llmSelect.value || null,
                    vlmModelId: vlmSelect.value || null,
                    useRag: useRagCb.checked,
                    ragSimilarityThreshold: Number.isFinite(_thr) ? _thr : 0.8,
                    smartConfigPreRun: smartPreCb.checked,
                    fuzzInputs: fuzzInputsCb.checked,
                    reproducibleReportPostRun: reproPostCb.checked,
                    vlmDuringRunAudit: vlmDuringCb.checked,
                    vlmAuditStepInterval: Number.isFinite(_int) ? _int : 15,
                    vlmFailureValidation: vlmFailvalCb.checked,
                    vlmGoalCheck: vlmGoalCb.checked
                };
                scenarioConfig = JSON.stringify(base);
            } catch (e) {
                return window.wev.showMessage(msg, 'Ошибка сборки aiOptions: ' + e.message, 'error');
            }
        }

        // 4. Отправка
        const payload = {
            url: url,
            scenarioType: scenarioType,
            scenarioConfig: scenarioConfig
        };
        if (credential) payload.credential = credential;

        const commentVal = commentInput.value.trim();
        if (commentVal) payload.comment = commentVal;

        submitBtn.disabled = true;
        const originalText = submitBtn.textContent;
        submitBtn.innerHTML = '<span class="spinner"></span> Запуск…';

        try {
            const res = await window.wev.api.createRun(payload);
            // res = { jobId: "...", status: "PENDING" }
            if (scenarioType === 'MONKEY_AI') {
                try {
                    await window.wev.api.setUserAiSelection({
                        embeddingModelId: embSelect.value || null,
                        llmModelId: llmSelect.value || null,
                        vlmModelId: vlmSelect.value || null
                    });
                } catch (e) { console.warn('save selection failed:', e); }
            }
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

    // ============ MONKEY-AI ============
    const monkeyAiBlock = document.getElementById('monkey-ai-block');
    const seedLockMsg = document.getElementById('seed-lock-msg');
    const modelsStatusMsg = document.getElementById('models-status-msg');
    const embSelect = document.getElementById('ai-embedding-select');
    const llmSelect = document.getElementById('ai-llm-select');
    const vlmSelect = document.getElementById('ai-vlm-select');
    const useRagCb = document.getElementById('ai-use-rag');
    const ragThresholdInput = document.getElementById('ai-rag-threshold');
    const smartPreCb = document.getElementById('ai-smart-prerun');
    const reproPostCb = document.getElementById('ai-repro-postrun');
    const vlmDuringCb = document.getElementById('ai-vlm-during');
    const vlmIntervalGroup = document.getElementById('ai-vlm-interval-group');
    const vlmIntervalInput = document.getElementById('ai-vlm-interval');
    const vlmFailvalCb = document.getElementById('ai-vlm-failval');
    const vlmGoalCb = document.getElementById('ai-vlm-goalcheck');
    const commentInput = document.getElementById('comment');
    const fuzzInputsCb = document.getElementById('ai-fuzz-inputs');

    let aiModelsCache = [];
    let aiModelsLoaded = false;

    function toggleMonkeyAiBlock() {
        const isAi = scenarioTypeSelect.value === 'MONKEY_AI';
        monkeyAiBlock.style.display = isAi ? 'block' : 'none';
        if (isAi && !aiModelsLoaded) loadAiModelsAndSelection();
    }

    async function loadAiModelsAndSelection() {
        try {
            const [models, selection] = await Promise.all([
                window.wev.api.listAiModels(),
                window.wev.api.getUserAiSelection().catch(() => ({}))
            ]);
            aiModelsCache = models || [];
            aiModelsLoaded = true;

            const options = '<option value="">— выберите модель —</option>' +
            aiModelsCache.map(m => `<option value="${m.id}">${window.wev.escapeHtml(m.name)}</option>`).join('');
            embSelect.innerHTML = options;
            llmSelect.innerHTML = options;
            vlmSelect.innerHTML = options;

            if (selection.embeddingModelId) embSelect.value = selection.embeddingModelId;
            if (selection.llmModelId) llmSelect.value = selection.llmModelId;
            if (selection.vlmModelId) vlmSelect.value = selection.vlmModelId;

            modelsStatusMsg.textContent = aiModelsCache.length === 0
            ? 'В реестре нет моделей. Добавьте их в разделе «Профиль».'
            : `Моделей в реестре: ${aiModelsCache.length}`;

            refreshAiDisabled();
        } catch (e) {
            console.error(e);
            modelsStatusMsg.textContent = 'Не удалось загрузить список моделей: ' + (e.message || e);
        }
    }

    function isSeedPresent() {
        try {
            const cfg = JSON.parse(scenarioConfigTextarea.value.replace(/,\s*}/g, '}'));
            return cfg.seed !== null && cfg.seed !== undefined;
        } catch { return false; }
    }

    function refreshAiDisabled() {
        const isAi = scenarioTypeSelect.value === 'MONKEY_AI';
        if (!isAi) return;

        const seedPresent = isSeedPresent();
        const noModels = aiModelsCache.length === 0;
        const commentEmpty = !commentInput.value.trim();

        // Seed = всё disabled
        seedLockMsg.style.display = seedPresent ? 'block' : 'none';
        [embSelect, llmSelect, vlmSelect].forEach(el => {
            el.disabled = seedPresent || noModels;
        });
        document.querySelectorAll('[data-test-role]').forEach(b => {
            b.disabled = seedPresent || noModels;
        });

        const noEmb = seedPresent || noModels || !embSelect.value;
        const noLlm = seedPresent || noModels || !llmSelect.value;
        const noVlm = seedPresent || noModels || !vlmSelect.value;

        useRagCb.disabled = noEmb;
        ragThresholdInput.disabled = noEmb || !useRagCb.checked;

        smartPreCb.disabled = noLlm;
        fuzzInputsCb.disabled = noLlm;
        reproPostCb.disabled = noLlm;

        vlmDuringCb.disabled = noVlm;
        vlmFailvalCb.disabled = noVlm;
        if (commentEmpty) vlmGoalCb.checked = false;
        vlmGoalCb.disabled = noVlm || commentEmpty;
        vlmIntervalGroup.style.display = vlmDuringCb.checked ? 'block' : 'none';
        vlmIntervalInput.disabled = !vlmDuringCb.checked;
    }

    // Триггеры
    [embSelect, llmSelect, vlmSelect].forEach(el => el.addEventListener('change', refreshAiDisabled));
    [useRagCb, smartPreCb, fuzzInputsCb, reproPostCb, vlmDuringCb, vlmFailvalCb, vlmGoalCb].forEach(el =>
    el.addEventListener('change', refreshAiDisabled));
    commentInput.addEventListener('input', refreshAiDisabled);
    scenarioConfigTextarea.addEventListener('input', () => refreshAiDisabled());
    scenarioConfigTextarea.addEventListener('blur', () => refreshAiDisabled());

    // ============ BDD ============
    const bddBlock = document.getElementById('bdd-block');
    const bddStepsInput = document.getElementById('bdd-steps');
    const bddFileInput = document.getElementById('bdd-file');
    const bddUploadBtn = document.getElementById('bdd-upload-btn');
    const bddValidateBtn = document.getElementById('bdd-validate-btn');
    const bddValidationBox = document.getElementById('bdd-validation');
    const monkeyConfigHints = document.getElementById('monkey-config-hints');
    const bddConfigHints = document.getElementById('bdd-config-hints');

    function toggleBddBlock() {
        const isBdd = scenarioTypeSelect.value === 'BDD';
        bddBlock.style.display = isBdd ? 'block' : 'none';
        monkeyConfigHints.style.display = isBdd ? 'none' : 'flex';
        bddConfigHints.style.display = isBdd ? 'flex' : 'none';
    }

    bddUploadBtn.addEventListener('click', () => bddFileInput.click());

    bddFileInput.addEventListener('change', (e) => {
        const file = e.target.files[0];
        e.target.value = '';
        if (!file) return;

        const name = file.name.toLowerCase();
        if (!name.endsWith('.txt') && !name.endsWith('.json')) {
            return window.wev.showMessage(msg, 'Поддерживаются только файлы .txt и .json', 'error');
        }

        const reader = new FileReader();
        reader.onload = () => {
            bddStepsInput.value = reader.result;
            bddValidationBox.innerHTML = '';
        };
        reader.onerror = () => window.wev.showMessage(msg, 'Не удалось прочитать файл', 'error');
        reader.readAsText(file, 'UTF-8');
    });

    bddStepsInput.addEventListener('input', () => {
        bddValidationBox.innerHTML = '';
    });

    bddValidateBtn.addEventListener('click', async () => {
        window.wev.hideMessage(msg);
        const stepsText = bddStepsInput.value.trim();
        if (!stepsText) {
            return window.wev.showMessage(msg, 'Введите шаги для проверки', 'error');
        }

        const orig = bddValidateBtn.textContent;
        bddValidateBtn.disabled = true;
        bddValidateBtn.innerHTML = '<span class="spinner"></span> Проверка…';
        try {
            const res = await window.wev.api.validateBddSteps(stepsText);
            renderBddValidation(res);
        } catch (err) {
            window.wev.showMessage(msg, 'Ошибка проверки шагов: ' + (err.message || err), 'error');
        } finally {
            bddValidateBtn.textContent = orig;
            bddValidateBtn.disabled = false;
        }
    });

    function renderBddValidation(res) {
        bddValidationBox.innerHTML = '';

        const summary = document.createElement('div');
        summary.className = res.valid ? 'alert alert-success' : 'alert alert-error';
        summary.textContent = res.valid
            ? 'Все шаги распознаны'
            : 'Есть нераспознанные шаги или ошибки. Запуск возможен, такие шаги будут отмечены как ошибки.';
        bddValidationBox.appendChild(summary);

        (res.errors || []).forEach(text => {
            const err = document.createElement('div');
            err.className = 'alert alert-error';
            err.textContent = text;
            bddValidationBox.appendChild(err);
        });

        const list = document.createElement('ul');
        list.style.cssText = 'list-style: none; padding: 0; margin: 0;';
        (res.steps || []).forEach(s => {
            const li = document.createElement('li');
            li.style.cssText = 'padding: 4px 0; font-size: 14px; display: flex; gap: 8px;';

            const mark = document.createElement('span');
            mark.textContent = s.recognized ? '✓' : '✗';
            mark.style.color = s.recognized ? 'var(--accent-hover)' : 'var(--danger)';
            mark.style.fontWeight = '600';

            const line = document.createElement('span');
            line.textContent = s.line;
            line.style.fontFamily = 'var(--font-mono)';

            li.append(mark, line);
            if (!s.recognized && s.reason) {
                const reason = document.createElement('span');
                reason.textContent = '— ' + s.reason;
                reason.style.color = 'var(--text-muted)';
                li.appendChild(reason);
            }
            list.appendChild(li);
        });
        bddValidationBox.appendChild(list);
    }

    // Проверка модели по кнопке
    document.querySelectorAll('[data-test-role]').forEach(btn => {
        btn.addEventListener('click', async () => {
            const role = btn.getAttribute('data-test-role');
            const sel = role === 'EMBEDDING' ? embSelect : role === 'CHAT' ? llmSelect : vlmSelect;
            const id = sel.value;
            if (!id) return window.wev.showMessage(msg, 'Выберите модель для проверки', 'error');

            const orig = btn.textContent;
            btn.disabled = true;
            btn.innerHTML = '<span class="spinner"></span>';
            try {
                const res = await window.wev.api.testAiModelById(id, role);
                const txt = res.dimension ? `OK (dim=${res.dimension})` : 'OK';
                window.wev.showMessage(msg, `Проверка ${role}: ${txt}`, 'success');
            } catch (e) {
                window.wev.showMessage(msg, `Ошибка ${role}: ${e.message || e}`, 'error');
            } finally {
                btn.textContent = orig;
                btn.disabled = false;
            }
        });
    });
})();