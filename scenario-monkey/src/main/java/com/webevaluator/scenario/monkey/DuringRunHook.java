package com.webevaluator.scenario.monkey;

import com.webevaluator.core.scenario.ScenarioStep;
import com.webevaluator.uiactions.PlaywrightActions;

import java.util.List;

/**
 * Хук, вызываемый MonkeyScenarioEngine после каждого основного шага.
 * Может добавлять дополнительные шаги (visual_audit, loop_breaker).
 */
public interface DuringRunHook {
    List<ScenarioStep> afterStep(int stepNumber, PlaywrightActions playwright);

    default void onBeforeClose(PlaywrightActions playwright) {}
    default String getFinalScreenshotUrl() { return null; }
}
