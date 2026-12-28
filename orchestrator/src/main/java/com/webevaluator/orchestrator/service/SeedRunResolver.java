package com.webevaluator.orchestrator.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.webevaluator.core.domain.Job;
import com.webevaluator.core.domain.ScenarioType;
import com.webevaluator.core.domain.User;
import com.webevaluator.core.exception.SeedRunException;
import com.webevaluator.core.scenario.SeedRunPolicy;
import com.webevaluator.orchestrator.repository.JobRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigInteger;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

@Component
@RequiredArgsConstructor
public class SeedRunResolver {

    private static final Pattern INTEGER = Pattern.compile("^-?\\d+$");
    private static final BigInteger LONG_MIN = BigInteger.valueOf(Long.MIN_VALUE);
    private static final BigInteger LONG_MAX = BigInteger.valueOf(Long.MAX_VALUE);

    private final JobRepository jobRepository;
    private final ObjectMapper objectMapper;
    private final Map<String, SeedRunPolicy> policies;

    public Long parseSeed(JsonNode root) {
        Iterator<String> names = root.fieldNames();
        while (names.hasNext()) {
            if (!"seed".equals(names.next())) {
                throw new SeedRunException(400, "SEED_ONLY_FIELD",
                        "При запуске по seed допускается только поле seed");
            }
        }
        JsonNode seedNode = root.get("seed");
        if (seedNode == null || !seedNode.isIntegralNumber()) {
            throw invalidSeed();
        }
        String text = seedNode.asText();
        if (!INTEGER.matcher(text).matches()) {
            throw invalidSeed();
        }
        BigInteger value = new BigInteger(text);
        if (value.compareTo(LONG_MIN) < 0 || value.compareTo(LONG_MAX) > 0) {
            throw invalidSeed();
        }
        return value.longValueExact();
    }

    public Job resolveSource(long seed, ScenarioType scenarioType, User user) {
        Optional<Job> sameScenario = jobRepository
                .findFirstByUser_IdAndSeedAndScenarioTypeOrderByCreatedAtDesc(user.getId(), seed, scenarioType);
        if (sameScenario.isPresent()) {
            return sameScenario.get();
        }
        Optional<Job> anyScenario = jobRepository
                .findFirstByUser_IdAndSeedOrderByCreatedAtDesc(user.getId(), seed);
        if (anyScenario.isPresent()) {
            ScenarioType actual = anyScenario.get().getScenarioType();
            throw new SeedRunException(400, "SEED_SCENARIO_MISMATCH",
                    "Этот seed относится к сценарию " + actual + ", а выбран " + scenarioType
                            + ". Выберите сценарий " + actual);
        }
        throw new SeedRunException(404, "SEED_NOT_FOUND", "У вас нет задачи с таким seed");
    }

    public String buildConfig(Job source, long seed) {
        try {
            ObjectNode root = (ObjectNode) objectMapper.readTree(source.getRequestParams());
            root.put("seed", seed);
            return objectMapper.writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalStateException("Не удалось разобрать параметры исходной задачи", e);
        }
    }

    public void validateSource(Job source, User user, ScenarioType scenarioType) {
        SeedRunPolicy policy = policies.get(scenarioType.name().toLowerCase() + "SeedRunPolicy");
        if (policy != null) {
            policy.validateSource(source, user);
        }
    }

    private SeedRunException invalidSeed() {
        return new SeedRunException(400, "SEED_INVALID_VALUE", "Некорректное значение seed");
    }
}
