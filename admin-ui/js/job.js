// admin-ui/js/job.js
(function () {
    'use strict';

    if (!window.wev.requireAuth()) return;

    // Header UI
    const user = window.wev.getCurrentUser();
    if (user) {
        document.getElementById('user-info').innerHTML =
        '<strong>' + user.username + '</strong> <span class="text-muted">(' + user.role + ')</span>';
    }
    document.getElementById('logout-btn').addEventListener('click', () => {
        if (confirm('Выйти из аккаунта?')) window.wev.logout();
    });

    // Get ID from URL
    const urlParams = new URLSearchParams(window.location.search);
    const jobId = urlParams.get('id');
    const msg = document.getElementById('message');
    const content = document.getElementById('content');

    if (!jobId) {
        window.wev.showMessage(msg, 'ID задачи не указан в URL (ожидается ?id=...)', 'error');
        return;
    }

    let refreshTimer = null;

    function statusClass(status) {
        if (!status) return 'badge-pending';
        const s = status.toUpperCase();
        if (s === 'SUCCESS') return 'badge-success';
        if (s === 'FAILED') return 'badge-failed';
        return 'badge-pending';
    }

    function isScreenshotsEnabled(requestParams) {
        try {
            return JSON.parse(requestParams || '{}').errorScreenshots === true;
        } catch (e) {
            return false;
        }
    }

    document.getElementById('steps-body').addEventListener('click', async (e) => {
        const link = e.target.closest('.screenshot-link');
        if (!link) return;
        e.preventDefault();
        try {
            const res = await window.wev.api.getScreenshotUrl(jobId, link.dataset.file);
            window.open(res.url, '_blank');
        } catch (err) {
            if (err.status === 401) return;
            window.wev.showMessage(msg, err.message || 'Не удалось получить скриншот', 'error');
        }
    });

    document.getElementById('final-screenshot-link').addEventListener('click', async (e) => {
        e.preventDefault();
        try {
            const res = await window.wev.api.getScreenshotUrl(jobId, 'final_screenshot.png');
            window.open(res.url, '_blank');
        } catch (err) {
            if (err.status === 401) return;
            window.wev.showMessage(msg, err.message || 'Не удалось получить финальный скриншот', 'error');
        }
    });

    function renderJob(data) {
        content.style.display = 'block';
        window.wev.hideMessage(msg);

        // 1. Метаданные
        document.getElementById('meta-id').textContent = data.jobId;
        document.getElementById('meta-type').textContent = data.scenarioType;
        document.getElementById('meta-url').textContent = data.targetUrl || '—';
        document.getElementById('meta-created').textContent = window.wev.formatDate(data.createdAt);
        document.getElementById('meta-finished').textContent = window.wev.formatDate(data.finishedAt);
        document.getElementById('meta-duration').textContent = window.wev.formatDuration(data.startedAt, data.finishedAt);

        const badge = document.getElementById('job-status');
        badge.className = 'badge ' + statusClass(data.status);
        badge.textContent = data.status;

        // 2. Конфигурация
        if (data.requestParams) {
            document.getElementById('config-block').style.display = 'block';
            try {
                const parsed = JSON.parse(data.requestParams);
                document.getElementById('job-config-pre').textContent = JSON.stringify(parsed, null, 2);
            } catch (e) {
                document.getElementById('job-config-pre').textContent = data.requestParams;
            }
        }

        // 2.1. Артефакты (ссылка на HTML-отчёт + финальный скриншот)
        let anyArtifact = false;
        if (data.report && data.report.artifacts && data.report.artifacts.htmlReport) {
            const link = document.getElementById('html-report-link');
            link.href = data.report.artifacts.htmlReport;
            link.style.display = 'inline-block';
            anyArtifact = true;
        } else {
            document.getElementById('html-report-link').style.display = 'none';
        }
        if (data.report && data.report.summary && data.report.summary.finalScreenshotUrl) {
            document.getElementById('final-screenshot-link').style.display = 'inline-block';
            anyArtifact = true;
        } else {
            document.getElementById('final-screenshot-link').style.display = 'none';
        }
        document.getElementById('artifacts-block').style.display = anyArtifact ? 'block' : 'none';

        // 3. Сводка
        if (data.report && data.report.summary) {
            document.getElementById('summary-block').style.display = 'block';
            document.getElementById('sum-total').textContent = data.report.summary.totalSteps || 0;
            document.getElementById('sum-errors').textContent = data.report.summary.errorCount || 0;
            document.getElementById('sum-goal').textContent = data.report.summary.goalAchieved ? 'Да' : 'Нет';
            document.getElementById('sum-seed').textContent = data.report.summary.seed || '—';
        }

        // 4. Шаги
        const tbody = document.getElementById('steps-body');
        tbody.innerHTML = '';
        const screenshotsEnabled = isScreenshotsEnabled(data.requestParams);

        if (data.report && data.report.steps && data.report.steps.length > 0) {
            renderStepsHierarchy(tbody, data.report.steps, screenshotsEnabled);
        } else {
            tbody.innerHTML = '<tr><td colspan="4" class="text-muted">Нет данных о шагах</td></tr>';
        }

        // 5. AI-конфигурация (если есть configSource)
        const summary = data.report && data.report.summary;
        if (summary && summary.configSource) {
            const aiMetaBlock = document.getElementById('ai-meta-block');
            aiMetaBlock.style.display = 'block';

            const csBadge = document.getElementById('ai-config-source');
            csBadge.textContent = summary.configSource;
            csBadge.className = 'badge';
            if (summary.configSource === 'SEED_RUN') {
                csBadge.classList.add('badge-pending');
            } else if (summary.configSource === 'DEFAULT_SAFE') {
                csBadge.classList.add('badge-pending');
            } else {
                csBadge.classList.add('badge-success');
            }

            if (summary.ragReferenceJobIds && summary.ragReferenceJobIds.length > 0) {
                document.getElementById('ai-rag-refs-block').style.display = 'block';
                const ul = document.getElementById('ai-rag-refs-list');
                ul.innerHTML = '';
                summary.ragReferenceJobIds.forEach(id => {
                    const li = document.createElement('li');
                    li.innerHTML = '<a href="job.html?id=' + encodeURIComponent(id) + '" class="mono">' + id.substring(0, 8) + '</a>';
                    ul.appendChild(li);
                });
            } else {
                document.getElementById('ai-rag-refs-block').style.display = 'none';
            }

            if (summary.effectiveConfig) {
                document.getElementById('ai-effective-block').style.display = 'block';
                const pre = document.getElementById('ai-effective-config');
                try {
                    pre.textContent = JSON.stringify(JSON.parse(summary.effectiveConfig), null, 2);
                } catch (e) {
                    pre.textContent = summary.effectiveConfig;
                }
            } else {
                document.getElementById('ai-effective-block').style.display = 'none';
            }

            if (summary.aiSummary) {
                document.getElementById('ai-summary-block').style.display = 'block';
                document.getElementById('ai-summary-text').textContent = summary.aiSummary;
            } else {
                document.getElementById('ai-summary-block').style.display = 'none';
            }
        }

        // 6. Автообновление, если задача ещё в процессе
        if (data.status === 'PENDING' || data.status === 'RUNNING') {
            refreshTimer = setTimeout(loadData, 3000);
        }
    }

    async function loadData() {
        if (refreshTimer) clearTimeout(refreshTimer);
        try {
            const data = await window.wev.api.getRun(jobId);
            renderJob(data);
        } catch (err) {
            if (err.status === 401) return;
            window.wev.showMessage(msg, err.message || 'Не удалось загрузить данные задачи', 'error');
        }
    }

    function renderStepsHierarchy(tbody, steps, screenshotsEnabled) {
        const hasHierarchy = steps.some(s => s.featureName || s.scenarioName);

        if (!hasHierarchy) {
            steps.forEach(step => renderStepRow(tbody, step, screenshotsEnabled));
            return;
        }

        // Шаги с иерархией (Feature/Scenario) и «служебные» (loop_breaker, visual_audit без featureName/scenarioName)
        const hierarchySteps = steps.filter(s => s.featureName || s.scenarioName);
        const otherSteps = steps.filter(s => !s.featureName && !s.scenarioName);

        // Группировка: Feature → Scenario (name + index) → Steps
        const featureGroups = new Map();
        for (const step of hierarchySteps) {
            const fn = step.featureName || '—';
            const sn = step.scenarioName || '—';
            const si = step.scenarioIndex != null ? step.scenarioIndex : 0;
            if (!featureGroups.has(fn)) featureGroups.set(fn, new Map());
            const scenarioKey = sn + '::' + si;
            if (!featureGroups.get(fn).has(scenarioKey)) {
                featureGroups.get(fn).set(scenarioKey, { name: sn, index: si, steps: [] });
            }
            featureGroups.get(fn).get(scenarioKey).steps.push(step);
        }

        for (const [featureName, scenarioMap] of featureGroups) {
            const featureTr = document.createElement('tr');
            featureTr.innerHTML = `<td colspan="4" style="background: var(--bg-alt); font-weight: 600;">Feature: ${window.wev.escapeHtml(featureName)}</td>`;
            tbody.appendChild(featureTr);

            // Считаем, сколько раз встречается имя Scenario в этом Feature.
            // Если >1 — это Scenario Outline (несколько Examples), добавляем номер.
            // Иначе (обычные Scenario с уникальными именами) — номер не нужен.
            const nameCount = new Map();
            for (const sc of scenarioMap.values()) {
                nameCount.set(sc.name, (nameCount.get(sc.name) || 0) + 1);
            }
            const nameOrdinal = new Map();

            for (const sc of scenarioMap.values()) {
                const total = nameCount.get(sc.name) || 1;
                const ord = (nameOrdinal.get(sc.name) || 0) + 1;
                nameOrdinal.set(sc.name, ord);

                const scenarioTr = document.createElement('tr');
                const indexSuffix = total > 1
                ? ` <span class="text-muted" style="font-weight: 400;">#${ord}</span>`
                : '';
                scenarioTr.innerHTML = `<td colspan="4" style="background: var(--bg-alt); padding-left: 24px; font-style: italic;">Scenario: ${window.wev.escapeHtml(sc.name)}${indexSuffix}</td>`;
                tbody.appendChild(scenarioTr);

                for (const step of sc.steps) {
                    renderStepRow(tbody, step, screenshotsEnabled);
                }
            }
        }

        // Служебные шаги (loop_breaker, visual_audit) — без привязки к Feature/Scenario
        if (otherSteps.length > 0) {
            const sep = document.createElement('tr');
            sep.innerHTML = `<td colspan="4" style="background: var(--bg-alt); font-weight: 600; font-style: italic;">Служебные шаги (VLM-аудит / Loop Breaker)</td>`;
            tbody.appendChild(sep);
            otherSteps.forEach(step => renderStepRow(tbody, step, screenshotsEnabled));
        }
    }

    function renderStepRow(tbody, step, screenshotsEnabled) {
        const tr = document.createElement('tr');

        let actionText = step.action || '';
        if (step.target) actionText += ' → ' + step.target;
        if (step.gherkinLine) actionText = step.gherkinLine;
        if (!actionText && step.errors && step.errors.length > 0) actionText = 'Ошибка';

        let actionBadge = '';
        if (step.action === 'visual_audit') {
            if (step.status === 'failed') {
                actionBadge = ' <span class="badge" style="background: rgba(139,92,246,0.15); color: #8B5CF6; border-color: rgba(139,92,246,0.3);">VLM / UI-баг</span>';
            } else if (step.status === 'passed') {
                actionBadge = ' <span class="badge" style="background: rgba(62,207,142,0.15); color: #3ECF8E; border-color: rgba(62,207,142,0.3);">VLM OK</span>';
            } else {
                actionBadge = ' <span class="badge">VLM skipped</span>';
            }
        } else if (step.action === 'loop_breaker') {
            actionBadge = ' <span class="badge" style="background: rgba(245,158,11,0.15); color: #F59E0B; border-color: rgba(245,158,11,0.3);">Loop Breaker</span>';
        }

        let expectedHtml = '';
        const expectedParts = [];
        if (step.expected != null) expectedParts.push('ожидалось: ' + window.wev.escapeHtml(step.expected));
        if (step.actual != null) expectedParts.push('получено: ' + window.wev.escapeHtml(step.actual));
        if (expectedParts.length > 0) {
            expectedHtml = '<div class="text-muted text-xs mono" style="margin-top: 2px;">' +
            expectedParts.join(' · ') + '</div>';
        }

        let inputValueHtml = '';
        if (step.inputValue) {
            inputValueHtml = '<div class="text-muted text-xs mono" style="margin-top: 2px;">input: ' +
            window.wev.escapeHtml(step.inputValue) + '</div>';
        }

        let errorsHtml = '';
        if (step.errors && step.errors.length > 0) {
            errorsHtml = '<div class="step-errors">' +
            step.errors.map(e => window.wev.escapeHtml(e)).join('<br>') +
            '</div>';
        }
        if (screenshotsEnabled && step.screenshotFile) {
            errorsHtml += '<div style="margin-top: 4px;"><a href="#" class="screenshot-link" data-file="' +
            window.wev.escapeHtml(step.screenshotFile) + '">📷 Скачать скриншот</a></div>';
        }

        tr.innerHTML = `
          <td class="mono">${step.stepNumber}</td>
          <td><div>${window.wev.escapeHtml(actionText)}${actionBadge}</div>${expectedHtml}${inputValueHtml}${errorsHtml}</td>
          <td><span class="badge ${statusClass(step.status)}">${step.status}</span></td>
          <td class="text-muted text-sm">${new Date(step.timestamp).toLocaleTimeString('ru-RU')}</td>
        `;
        tbody.appendChild(tr);
    }

    loadData();
})();