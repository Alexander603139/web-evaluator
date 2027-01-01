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

        BDD: JSON.stringify({
            seed: null, maxDurationSeconds: 300, throttleMs: 0,
            elementTimeoutMs: 3000, navigationTimeoutMs: 30000,
            stopOnFailure: false
        }, null, 2),

        BDD_AI: JSON.stringify({
            seed: null, maxDurationSeconds: 60, throttleMs: 200,
            elementTimeoutMs: 3000, navigationTimeoutMs: 30000,
            stopOnFailure: false,
            gherkinText: "",
            mode: "GHERKIN"
        }, null, 2)
    };

    const errorScreenshotsCb = document.getElementById('error-screenshots');
    const errorScreenshotsGroup = document.getElementById('error-screenshots-group');

    function toggleErrorScreenshots() {
        const t = scenarioTypeSelect.value;
        errorScreenshotsGroup.style.display = (t === 'MONKEY' || t === 'MONKEY_AI' || t === 'BDD' || t === 'BDD_AI') ? 'block' : 'none';
    }

    scenarioTypeSelect.addEventListener('change', (e) => {
        const t = e.target.value;
        scenarioConfigTextarea.value = defaults[t] || '{}';
        toggleMonkeyAiBlock();
        toggleErrorScreenshots();
        toggleBddBlock();
        toggleBddAiBlock();
        refreshAiDisabled();
        refreshSeedMode();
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

        // 1. Конфиг: в режиме seed URL не нужен, он берётся из исходной задачи
        const seedCheck = checkSeedConfig(configText);
        if (seedCheck.error) {
            return window.wev.showMessage(msg, seedCheck.error, 'error');
        }
        const seedRun = seedCheck.seedRun;

        if (!seedRun && !url.startsWith('https://')) {
            return window.wev.showMessage(msg, 'URL должен начинаться с https://', 'error');
        }

        // 2. Валидация JSON
        let scenarioConfig = '{}';
        if (seedRun) {
            // Исходный текст, без JSON.parse: иначе большой seed округлится
            scenarioConfig = seedCheck.text;
        } else if (configText) {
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

        if (!seedRun && (scenarioType === 'MONKEY' || scenarioType === 'MONKEY_AI' || scenarioType === 'BDD' || scenarioType === 'BDD_AI') && errorScreenshotsCb.checked) {
            const base = JSON.parse(scenarioConfig);
            base.errorScreenshots = true;
            scenarioConfig = JSON.stringify(base);
        }

        if (!seedRun && scenarioType === 'BDD') {
            const stepsText = bddStepsInput.value.trim();
            if (!stepsText) {
                return window.wev.showMessage(msg, 'Добавьте хотя бы один шаг', 'error');
            }
            const base = JSON.parse(scenarioConfig);
            base.stepsText = stepsText;
            scenarioConfig = JSON.stringify(base);
        }

        if (!seedRun && scenarioType === 'BDD_AI') {
            const gherkinText = bddAiGherkin.value.trim();
            if (!gherkinText) {
                return window.wev.showMessage(msg, 'Введите Gherkin-сценарий', 'error');
            }
            try {
                const base = JSON.parse(scenarioConfig);
                base.gherkinText = gherkinText;
                base.mode = 'GHERKIN';
                scenarioConfig = JSON.stringify(base);
            } catch (e) {
                return window.wev.showMessage(msg, 'Ошибка сборки конфигурации: ' + e.message, 'error');
            }
        }

        // Если AI-сценарий (MONKEY_AI или BDD_AI): дописать aiOptions
        if (!seedRun && (scenarioType === 'MONKEY_AI' || scenarioType === 'BDD_AI')) {
            try {
                const base = JSON.parse(scenarioConfig);
                const _thr = parseFloat(ragThresholdInput.value);
                const _int = parseInt(vlmIntervalInput.value, 10);

                const aiOpts = {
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

                if (scenarioType === 'BDD_AI') {
                    const enableStepGen = document.getElementById('ai-bdd-enable-stepgen');
                    const finalScreenshot = document.getElementById('ai-bdd-final-screenshot');
                    const registryMyOnly = document.getElementById('ai-bdd-registry-my-only');
                    if (enableStepGen) aiOpts.enableAiStepGeneration = enableStepGen.checked;
                    if (finalScreenshot) aiOpts.finalScreenshot = finalScreenshot.checked;
                    if (registryMyOnly) aiOpts.registryMyOnly = registryMyOnly.checked;
                }

                base.aiOptions = aiOpts;
                scenarioConfig = JSON.stringify(base);
            } catch (e) {
                return window.wev.showMessage(msg, 'Ошибка сборки aiOptions: ' + e.message, 'error');
            }
        }

        // 4. Отправка
        const payload = {
            url: seedRun ? '' : url,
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
            if ((scenarioType === 'MONKEY_AI' || scenarioType === 'BDD_AI') && !seedRun) {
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
        const t = scenarioTypeSelect.value;
        const isAi = t === 'MONKEY_AI' || t === 'BDD_AI';
        monkeyAiBlock.style.display = isAi ? 'block' : 'none';
        if (isAi && !aiModelsLoaded) loadAiModelsAndSelection();

        const extraBlock = document.getElementById('bdd-ai-extra-block');
        if (extraBlock) extraBlock.style.display = (t === 'BDD_AI') ? 'block' : 'none';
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

    function refreshAiDisabled() {
        const t = scenarioTypeSelect.value;
        const isAi = t === 'MONKEY_AI' || t === 'BDD_AI';
        if (!isAi) return;

        const seedPresent = checkSeedConfig(scenarioConfigTextarea.value).seedRun;
        const noModels = aiModelsCache.length === 0;
        const commentEmpty = !commentInput.value.trim();

        // Seed = всё disabled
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

        if (t === 'BDD_AI') {
            const enableStepGen = document.getElementById('ai-bdd-enable-stepgen');
            if (enableStepGen) {
                const noLlm = seedPresent || noModels || !llmSelect.value;
                enableStepGen.disabled = noLlm;
            }
            ['ai-bdd-final-screenshot', 'ai-bdd-registry-my-only'].forEach(id => {
                const el = document.getElementById(id);
                if (el) el.disabled = seedPresent;
            });
        }
    }

    // ============ SEED ============
    const seedModeMsg = document.getElementById('seed-mode-msg');
    const urlInput = document.getElementById('url');

    // Возвращает { seedRun, text, error }. text — исходный текст конфига (без JSON.parse).
    function checkSeedConfig(raw) {
        const text = (raw || '').trim();
        if (!text) return { seedRun: false, text: '{}', error: null };
        const cleaned = text.replace(/,\s*}/g, '}');
        let parsed;
        try {
            parsed = JSON.parse(cleaned);
        } catch {
            // Синтаксис проверит обычная ветка отправки
            return { seedRun: false, text: cleaned, error: null };
        }
        if (!parsed || typeof parsed !== 'object' || parsed.seed === undefined || parsed.seed === null) {
            return { seedRun: false, text: cleaned, error: null };
        }
        const keys = Object.keys(parsed);
        if (keys.length !== 1) {
            return { seedRun: true, text: cleaned, error: 'При запуске по seed допускается только поле seed' };
        }
        // Число ищется в исходном тексте: JSON.parse округлит большие значения
        const m = cleaned.match(/"seed"\s*:\s*("[^"]*"|-?[\d.eE+]+)/);
        const literal = m ? m[1] : String(parsed.seed);
        if (!/^-?\d+$/.test(literal)) {
            return { seedRun: true, text: cleaned, error: 'Некорректное значение seed' };
        }
        const big = BigInt(literal);
        const min = -(2n ** 63n), max = 2n ** 63n - 1n;
        if (big < min || big > max) {
            return { seedRun: true, text: cleaned, error: 'Некорректное значение seed' };
        }
        return { seedRun: true, text: `{"seed":${big.toString()}}`, error: null };
    }

    // В seed-режиме поля, которые придут из исходной задачи, заблокированы
    function applySeedMode(seedRun) {
        seedModeMsg.style.display = seedRun ? 'block' : 'none';
        urlInput.disabled = seedRun;
        document.getElementById('error-screenshots').disabled = seedRun;
        bddStepsInput.disabled = seedRun;
        bddFileInput.disabled = seedRun;
        bddUploadBtn.disabled = seedRun;
        bddValidateBtn.disabled = seedRun;

        if (bddAiGherkin) bddAiGherkin.disabled = seedRun;
        if (bddAiFile) bddAiFile.disabled = seedRun;
        if (bddAiUploadBtn) bddAiUploadBtn.disabled = seedRun;
        if (bddAiPreviewBtn) bddAiPreviewBtn.disabled = seedRun;

        monkeyAiBlock.style.opacity = seedRun ? '0.5' : '';
        monkeyAiBlock.style.pointerEvents = seedRun ? 'none' : '';
    }

    function refreshSeedMode() {
        applySeedMode(checkSeedConfig(scenarioConfigTextarea.value).seedRun);
    }

    scenarioConfigTextarea.addEventListener('input', refreshSeedMode);
    scenarioConfigTextarea.addEventListener('blur', refreshSeedMode);

    // Триггеры
    [embSelect, llmSelect, vlmSelect].forEach(el => el.addEventListener('change', refreshAiDisabled));
    [useRagCb, smartPreCb, fuzzInputsCb, reproPostCb, vlmDuringCb, vlmFailvalCb, vlmGoalCb].forEach(el =>
    el.addEventListener('change', refreshAiDisabled));
    ['ai-bdd-enable-stepgen', 'ai-bdd-final-screenshot', 'ai-bdd-registry-my-only'].forEach(id => {
        const el = document.getElementById(id);
        if (el) el.addEventListener('change', refreshAiDisabled);
    });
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
        closeBddSuggest();
        const isBdd = scenarioTypeSelect.value === 'BDD';
        bddBlock.style.display = isBdd ? 'block' : 'none';
        monkeyConfigHints.style.display = isBdd ? 'none' : 'flex';
        bddConfigHints.style.display = isBdd ? 'flex' : 'none';
    }

    // ============ BDD-AI ============
    const bddAiBlock = document.getElementById('bdd-ai-block');
    const bddAiGherkin = document.getElementById('bdd-ai-gherkin');
    const bddAiFile = document.getElementById('bdd-ai-file');
    const bddAiUploadBtn = document.getElementById('bdd-ai-upload-btn');

    function toggleBddAiBlock() {
        const isBddAi = scenarioTypeSelect.value === 'BDD_AI';
        if (bddAiBlock) bddAiBlock.style.display = isBddAi ? 'block' : 'none';
        if (isBddAi) {
            monkeyConfigHints.style.display = 'none';
            bddConfigHints.style.display = 'flex';
        }
    }

    if (bddAiUploadBtn && bddAiFile) {
        bddAiUploadBtn.addEventListener('click', () => bddAiFile.click());
        bddAiFile.addEventListener('change', (e) => {
            const file = e.target.files[0];
            e.target.value = '';
            if (!file) return;
            const name = file.name.toLowerCase();
            if (!name.endsWith('.txt') && !name.endsWith('.json') && !name.endsWith('.feature')) {
                return window.wev.showMessage(msg, 'Поддерживаются только файлы .txt, .json и .feature', 'error');
            }
            const reader = new FileReader();
            reader.onload = () => {
                let content = reader.result;
                if (name.endsWith('.json')) {
                    try {
                        const parsed = JSON.parse(content);
                        if (parsed.gherkinText) content = parsed.gherkinText;
                        else if (parsed.feature) content = parsed.feature;
                    } catch (err) { /* не JSON — кладём как есть */ }
                }
                bddAiGherkin.value = content;
            };
            reader.onerror = () => window.wev.showMessage(msg, 'Не удалось прочитать файл', 'error');
            reader.readAsText(file, 'UTF-8');
        });
    }

    const bddAiPreviewBtn = document.getElementById('bdd-ai-preview-btn');
    const bddAiPreviewWrap = document.getElementById('bdd-ai-preview-wrap');
    const bddAiPreviewBody = document.getElementById('bdd-ai-preview-body');
    const bddAiPreviewSummary = document.getElementById('bdd-ai-preview-summary');

    if (bddAiPreviewBtn) {
        bddAiPreviewBtn.addEventListener('click', async () => {
            window.wev.hideMessage(msg);
            const gherkin = document.getElementById('bdd-ai-gherkin').value.trim();
            if (!gherkin) {
                return window.wev.showMessage(msg, 'Введите Gherkin-сценарий', 'error');
            }

            const orig = bddAiPreviewBtn.textContent;
            bddAiPreviewBtn.disabled = true;
            bddAiPreviewBtn.innerHTML = '<span class="spinner"></span> Проверка…';
            try {
                const res = await window.wev.api.previewBddAi(gherkin);
                renderBddAiPreview(res);
            } catch (err) {
                window.wev.showMessage(msg, 'Ошибка предпросмотра: ' + (err.message || err), 'error');
            } finally {
                bddAiPreviewBtn.textContent = orig;
                bddAiPreviewBtn.disabled = false;
            }
        });
    }

    function renderBddAiPreview(res) {
        bddAiPreviewWrap.style.display = 'block';
        bddAiPreviewSummary.innerHTML = '';
        bddAiPreviewBody.innerHTML = '';

        if (res.errors && res.errors.length > 0) {
            const errDiv = document.createElement('div');
            errDiv.className = 'alert alert-error';
            errDiv.innerHTML = res.errors.map(e => window.wev.escapeHtml(e)).join('<br>');
            bddAiPreviewSummary.appendChild(errDiv);
        } else {
            const okDiv = document.createElement('div');
            okDiv.className = res.valid ? 'alert alert-success' : 'alert alert-error';
            okDiv.textContent = res.valid ? 'Gherkin валиден' : 'Есть ошибки в Gherkin';
            bddAiPreviewSummary.appendChild(okDiv);
        }

        (res.steps || []).forEach(s => {
            const tr = document.createElement('tr');
            const statusClass = s.mappingStatus === 'FOUND' ? 'badge-success'
            : s.mappingStatus === 'NEEDS_AI' ? 'badge-pending'
            : 'badge-failed';
            const statusText = s.mappingStatus === 'FOUND' ? 'Найден Step Definition'
            : s.mappingStatus === 'NEEDS_AI' ? 'Требуется генерация AI'
            : s.mappingStatus || '—';
            tr.innerHTML = `
              <td class="mono text-sm">${window.wev.escapeHtml(s.gherkinLine || '')}</td>
              <td><span class="badge ${statusClass}">${window.wev.escapeHtml(statusText)}</span></td>
              <td class="mono text-sm">${window.wev.escapeHtml(s.plannedLocator || '—')}</td>
            `;
            bddAiPreviewBody.appendChild(tr);
        });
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

    // --- BDD: подсказки команд в начале строки ---
    const bddSuggestBox = document.getElementById('bdd-suggest');
    const bddWrap = bddSuggestBox.parentElement;
    const bddMirror = document.createElement('div');
    bddMirror.className = 'bdd-mirror';
    bddWrap.appendChild(bddMirror);

    const BDD_MIRROR_PROPS = ['boxSizing', 'width', 'fontFamily', 'fontSize', 'fontWeight', 'fontStyle',
        'letterSpacing', 'lineHeight', 'wordSpacing', 'textIndent', 'paddingTop', 'paddingRight',
        'paddingBottom', 'paddingLeft', 'borderTopWidth', 'borderRightWidth', 'borderBottomWidth', 'borderLeftWidth'];
    const BDD_SUGGEST_LIMIT = 12;
    let bddCommands = [];
    let bddMatches = [];
    let bddActive = 0;
    let bddReplaceFrom = 0;

    async function loadBddCommands() {
        try {
            const defs = await window.wev.api.getBddSteps();
            bddCommands = [];
            (defs || []).forEach(def => {
                (def.keywords || []).forEach(keyword => {
                    bddCommands.push({
                        keyword,
                        lower: keyword.toLowerCase(),
                        template: buildBddTemplate(keyword, def)
                    });
                });
            });
        } catch (e) {
            console.warn('Список BDD-команд не загружен:', e);
        }
    }

    function buildBddTemplate(keyword, def) {
        let text = keyword;
        let start = -1;
        let end = -1;
        const sep = () => { if (!text.endsWith(' ')) text += ' '; };
        (def.args || []).forEach(arg => {
            if (arg.prefix) { sep(); text += arg.prefix; }
            sep();
            const pos = text.length;
            let fill = '';
            let inner = 0;
            if (['text', 'value', 'expected'].includes(arg.type)) { fill = '""'; inner = 1; }
            else if (['target', 'selector'].includes(arg.type)) { fill = '()'; inner = 1; }
            else if (arg.type === 'number') { fill = '0'; }
            text += fill;
            if (start < 0) {
                start = pos + inner;
                end = start + (arg.type === 'number' ? 1 : 0);
            }
        });
        if (def.suffix) { sep(); text += def.suffix; }
        if (start < 0) start = end = text.length;
        return { text, start, end };
    }

    function closeBddSuggest() {
        bddSuggestBox.classList.remove('is-open');
        bddMatches = [];
    }

    function updateBddSuggest() {
        if (bddStepsInput.selectionStart !== bddStepsInput.selectionEnd || bddCommands.length === 0) {
            return closeBddSuggest();
        }
        const caret = bddStepsInput.selectionStart;
        const before = bddStepsInput.value.slice(0, caret);
        const lineStart = before.lastIndexOf('\n') + 1;
        const lineBefore = before.slice(lineStart);
        const typed = lineBefore.trimStart();
        const lower = typed.toLowerCase();
        if (!lower) return closeBddSuggest();
        if (lower.endsWith(' ') && bddCommands.some(c => c.lower === lower.trimEnd())) {
            return closeBddSuggest();
        }
        bddMatches = bddCommands.filter(c => c.lower.startsWith(lower)).slice(0, BDD_SUGGEST_LIMIT);
        if (bddMatches.length === 0) return closeBddSuggest();
        bddReplaceFrom = lineStart + (lineBefore.length - typed.length);
        bddActive = 0;
        renderBddSuggest();
    }

    function renderBddSuggest() {
        bddSuggestBox.innerHTML = '';
        bddMatches.forEach((item, i) => {
            const li = document.createElement('li');
            const kw = document.createElement('span');
            kw.className = 'kw';
            kw.textContent = item.keyword;
            const rest = document.createElement('span');
            rest.className = 'args';
            rest.textContent = item.template.text.slice(item.keyword.length);
            li.append(kw, rest);
            li.addEventListener('mousemove', () => setBddActive(i));
            li.addEventListener('mousedown', (e) => {
                e.preventDefault();
                insertBddSuggest(i);
            });
            bddSuggestBox.appendChild(li);
        });
        bddSuggestBox.classList.add('is-open');
        setBddActive(bddActive);
        positionBddSuggest();
    }

    function setBddActive(i) {
        bddActive = i;
        [...bddSuggestBox.children].forEach((li, idx) => {
            li.classList.toggle('is-active', idx === i);
        });
        const active = bddSuggestBox.children[i];
        if (active) active.scrollIntoView({ block: 'nearest' });
    }

    function positionBddSuggest() {
        const cs = getComputedStyle(bddStepsInput);
        BDD_MIRROR_PROPS.forEach(p => { bddMirror.style[p] = cs[p]; });
        bddMirror.textContent = bddStepsInput.value.slice(0, bddStepsInput.selectionStart);
        const marker = document.createElement('span');
        marker.textContent = '\u200b';
        bddMirror.appendChild(marker);

        const lineHeight = parseFloat(cs.lineHeight) || parseFloat(cs.fontSize) * 1.5;
        const top = marker.offsetTop - bddStepsInput.scrollTop + lineHeight + 4;
        const maxLeft = Math.max(0, bddWrap.clientWidth - bddSuggestBox.offsetWidth);
        const left = Math.min(marker.offsetLeft, maxLeft);
        bddSuggestBox.style.top = top + 'px';
        bddSuggestBox.style.left = left + 'px';
    }

    function insertBddSuggest(i) {
        const item = bddMatches[i];
        if (!item) return;
        const v = bddStepsInput.value;
        const caret = bddStepsInput.selectionStart;
        const tpl = item.template;
        bddStepsInput.value = v.slice(0, bddReplaceFrom) + tpl.text + v.slice(caret);
        closeBddSuggest();
        bddValidationBox.innerHTML = '';
        bddStepsInput.focus();
        bddStepsInput.setSelectionRange(bddReplaceFrom + tpl.start, bddReplaceFrom + tpl.end);
    }

    bddStepsInput.addEventListener('keydown', (e) => {
        if (!bddSuggestBox.classList.contains('is-open')) return;
        if (e.key === 'ArrowDown') {
            e.preventDefault();
            setBddActive((bddActive + 1) % bddMatches.length);
        } else if (e.key === 'ArrowUp') {
            e.preventDefault();
            setBddActive((bddActive - 1 + bddMatches.length) % bddMatches.length);
        } else if (e.key === 'Tab' && !e.shiftKey) {
            e.preventDefault();
            insertBddSuggest(bddActive);
        } else if (e.key === 'Escape') {
            closeBddSuggest();
        }
    });
    bddStepsInput.addEventListener('input', updateBddSuggest);
    bddStepsInput.addEventListener('click', updateBddSuggest);
    bddStepsInput.addEventListener('keyup', (e) => {
        if (['ArrowUp', 'ArrowDown', 'Tab', 'Enter', 'Escape'].includes(e.key)) return;
        updateBddSuggest();
    });
    bddStepsInput.addEventListener('blur', closeBddSuggest);

    loadBddCommands();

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