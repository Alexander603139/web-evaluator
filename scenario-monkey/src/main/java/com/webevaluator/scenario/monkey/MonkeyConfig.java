package com.webevaluator.scenario.monkey;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class MonkeyConfig {

    // 1. Параметры воспроизводимости
    private Long seed = null; // Если null, будет сгенерирован автоматически

    // 2. Количественные и временные настройки
    private int totalActions = 50;
    private int maxDurationSeconds = 60;
    private int throttleMs = 200; // Пауза между действиями

    // 3. Весовые коэффициенты (в сумме 100)
    private int clickWeight = 40;
    private int typeWeight = 15;
    private int scrollWeight = 25; // Пока оставляем, в Фазе 3 переименуем в motion
    private int keyboardWeight = 10;
    private int navigationWeight = 10;
    private int doubleClickWeight = 0;

    // 4. Границы области тестирования
    private boolean stayOnDomain = true;
    private List<String> blacklistSelectors = new ArrayList<>();

    // 5. Правила реакции на сбои
    private boolean stopOnFailure = false;

    // 6. Ожидание элементов и навигации
    private int elementTimeoutMs = 3000;   // Ждать максимум 3 сек для поиска кнопок
    private int navigationTimeoutMs = 30000;  // Ждать до 30 сек для загрузки страницы

    // 7. Контекстный фаззинг
    private Map<String, List<String>> fuzzValues;
}