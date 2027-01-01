package com.webevaluator.aipipeline.port;

import com.fasterxml.jackson.databind.JsonNode;
import com.webevaluator.ai.gateway.model.AiModelConfig;
import com.webevaluator.ai.gateway.model.EffectiveConfig;
import com.webevaluator.aipipeline.service.PostRunService;
import com.webevaluator.core.scenario.ScenarioContext;
import com.webevaluator.core.scenario.ScenarioResult;
import com.webevaluator.core.scenario.ScenarioStep;

import java.util.List;

/** Реализуется конкретным сценарием (например, MONKEY_AI): базовый прогон и сценарно-специфичные части. */
public interface AiScenarioBackend {

    record BaseRun(ScenarioResult result, byte[] finalScreenshot) {}

    StepDescriber stepDescriber();

    /**
     * Базовый прогон сценария. withHook=false — без хука (run без пользователя).
     * duringRunVlm может быть null: тогда VLM-аудит во время прогона выключен.
     */
    BaseRun runBase(ScenarioContext context, JsonNode aiOpts, AiModelConfig duringRunVlm, boolean withHook);

    /** Вписать рекомендации LLM-плана в конфиг сценария. aiOpts — опции AI из конфига задачи. */
    String mergeConfig(JsonNode origCfg, JsonNode aiOpts, EffectiveConfig ec);

    /** Дописать VLM-причины в шаги. Шаги, которые сценарий не умеет менять, возвращаются без изменений. */
    List<ScenarioStep> applyFailureReasons(List<ScenarioStep> steps, List<PostRunService.StepFailureReason> reasons);

    record PreRunInput(
            String scenarioConfig,
            JsonNode aiOpts,
            String pageSignature,
            String comment,
            List<String> ragExamples,
            List<String> dangerousTexts,
            String username
    ) {}

    /**
     * Сценарно-специфичный pre-run (до запуска). Возвращает обновлённый scenarioConfig
     * или null — тогда pipeline идёт старым путём (SmartConfigService.plan для MONKEY_AI).
     */
    default String preRun(PreRunInput input) { return null; }
}
