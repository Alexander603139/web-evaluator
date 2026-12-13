// admin-ui/js/ai-models.js
(function () {
    'use strict';

    if (!window.wev.requireAuth()) return;

    const msg = document.getElementById('message');
    const select = document.getElementById('active-model-select');
    const saveBtn = document.getElementById('save-active-model-btn');
    const statusEl = document.getElementById('active-model-status');
    const tableBody = document.getElementById('ai-models-body');
    const addForm = document.getElementById('add-model-form');
    const testBtn = document.getElementById('test-model-btn');

    async function loadModels() {
        try {
            const [models, active] = await Promise.all([
                window.wev.api.listAiModels(),
                window.wev.api.getActiveAiModel(),
            ]);

            tableBody.innerHTML = '';
            select.innerHTML = '';

            if (models.length === 0) {
                select.innerHTML = '<option value="">Нет моделей</option>';
                tableBody.innerHTML = '<tr><td colspan="6" class="text-muted">В вашем реестре пока нет моделей.</td></tr>';
                return;
            }

            models.forEach(m => {
                const option = document.createElement('option');
                option.value = m.id;
                option.textContent = `${m.name} (${m.slug})`;
                select.appendChild(option);

                const tr = document.createElement('tr');
                tr.innerHTML = `
          <td><code>${window.wev.escapeHtml(m.slug)}</code></td>
          <td>${window.wev.escapeHtml(m.name)}</td>
          <td class="mono text-sm">${window.wev.escapeHtml(m.modelName)}</td>
          <td>${m.dimension}</td>
          <td>${m.hasApiKey ? 'Да' : 'Нет'}</td>
          <td style="text-align: right;"><button type="button" class="btn btn-danger btn-sm delete-model-btn" data-id="${m.id}" data-slug="${window.wev.escapeHtml(m.slug)}">Удалить</button></td>
        `;
                tableBody.appendChild(tr);
            });

            if (active && active.id) select.value = active.id;
        } catch (err) {
            if (err.status === 401) return;
            tableBody.innerHTML = '<tr><td colspan="6" class="text-danger">Ошибка загрузки моделей</td></tr>';
            window.wev.showMessage(msg, err.message || 'Не удалось загрузить список моделей', 'error');
        }
    }

    saveBtn.addEventListener('click', async () => {
        window.wev.hideMessage(msg);
        const id = select.value;
        if (!id) return;

        saveBtn.disabled = true;
        statusEl.textContent = 'Сохранение…';
        try {
            const model = await window.wev.api.setActiveAiModel(id);
            statusEl.textContent = `Сохранено: ${model.slug}`;
            window.wev.showMessage(msg, `Активная модель: ${model.slug}`, 'success');
        } catch (err) {
            statusEl.textContent = '';
            window.wev.showMessage(msg, err.message || 'Не удалось сохранить модель', 'error');
        } finally {
            saveBtn.disabled = false;
        }
    });

    tableBody.addEventListener('click', async (e) => {
        const btn = e.target.closest('.delete-model-btn');
        if (!btn) return;
        const slug = btn.getAttribute('data-slug');
        if (!confirm(`Удалить модель "${slug}"? Если она выбрана активной, выбор будет сброшен.`)) return;

        window.wev.hideMessage(msg);
        try {
            await window.wev.api.deleteAiModel(btn.getAttribute('data-id'));
            window.wev.showMessage(msg, `Модель "${slug}" удалена`, 'success');
            await loadModels();
        } catch (err) {
            window.wev.showMessage(msg, err.message || 'Не удалось удалить модель', 'error');
        }
    });

    addForm.addEventListener('submit', async (e) => {
        e.preventDefault();
        window.wev.hideMessage(msg);

        const submitBtn = addForm.querySelector('button[type="submit"]');
        submitBtn.disabled = true;
        const dimVal = document.getElementById('model-dimension').value

        try {
            await window.wev.api.createAiModel({
                slug: document.getElementById('model-slug').value.trim(),
                name: document.getElementById('model-name').value.trim(),
                modelName: document.getElementById('model-model-name').value.trim(),
                dimension: dimVal ? parseInt(dimVal, 10) : null, // <--- ИСПРАВЛЕНИЕ
                baseUrl: document.getElementById('model-base-url').value.trim(),
                requiresPrefix: document.getElementById('model-requires-prefix').checked,
                apiKey: document.getElementById('model-api-key').value.trim(),
            });
            addForm.reset();
            window.wev.showMessage(msg, 'Модель добавлена в реестр', 'success');
            await loadModels();
        } catch (err) {
            window.wev.showMessage(msg, err.message || 'Не удалось добавить модель', 'error');
        } finally {
            submitBtn.disabled = false;
        }
    });

    // --- Проверка подключения ---
    testBtn.addEventListener('click', async () => {
        window.wev.hideMessage(msg);

        const baseUrl = document.getElementById('model-base-url').value.trim();
        const modelName = document.getElementById('model-model-name').value.trim();
        const apiKey = document.getElementById('model-api-key').value.trim();

        if (!baseUrl || !modelName || !apiKey) {
            return window.wev.showMessage(msg, 'Для проверки заполните Base URL, Model name и API-ключ', 'error');
        }

        const originalText = testBtn.textContent;
        testBtn.disabled = true;
        testBtn.innerHTML = '<span class="spinner"></span> Проверка...';

        try {
            const res = await window.wev.api.testAiModel({ baseUrl, modelName, apiKey });
            document.getElementById('model-dimension').value = res.dimension;
            window.wev.showMessage(msg, `Успешно! Размерность модели: ${res.dimension}`, 'success');
        } catch (err) {
            window.wev.showMessage(msg, err.message || 'Ошибка подключения к модели', 'error');
        } finally {
            testBtn.disabled = false;
            testBtn.textContent = originalText;
        }
    });

    loadModels();
})();
