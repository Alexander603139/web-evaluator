package com.webevaluator.orchestrator.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.webevaluator.core.domain.Job;
import com.webevaluator.core.domain.ScenarioType;
import com.webevaluator.core.domain.User;
import com.webevaluator.core.exception.SeedRunException;
import com.webevaluator.core.scenario.SeedRunPolicy;
import com.webevaluator.orchestrator.repository.JobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SeedRunResolverTest {

    @Mock
    private JobRepository jobRepository;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private SeedRunResolver resolver;

    private final User user = User.builder().id(UUID.randomUUID()).username("u").build();

    @BeforeEach
    void setUp() {
        resolver = new SeedRunResolver(jobRepository, objectMapper, Map.of());
    }

    @Test
    void parseSeed_acceptsBigSeedWithoutRounding() throws Exception {
        var node = objectMapper.readTree("{\"seed\": -3407267633321965995}");
        assertThat(resolver.parseSeed(node)).isEqualTo(-3407267633321965995L);
    }

    @Test
    void parseSeed_rejectsExtraField() throws Exception {
        var node = objectMapper.readTree("{\"seed\": 1, \"maxDurationSeconds\": 10}");
        assertThatThrownBy(() -> resolver.parseSeed(node))
                .isInstanceOfSatisfying(SeedRunException.class,
                        e -> assertThat(e.getCode()).isEqualTo("SEED_ONLY_FIELD"));
    }

    @Test
    void parseSeed_rejectsOutOfRange() throws Exception {
        var node = objectMapper.readTree("{\"seed\": 99999999999999999999}");
        assertThatThrownBy(() -> resolver.parseSeed(node))
                .isInstanceOfSatisfying(SeedRunException.class,
                        e -> assertThat(e.getCode()).isEqualTo("SEED_INVALID_VALUE"));
    }

    @Test
    void parseSeed_rejectsString() throws Exception {
        var node = objectMapper.readTree("{\"seed\": \"abc\"}");
        assertThatThrownBy(() -> resolver.parseSeed(node))
                .isInstanceOfSatisfying(SeedRunException.class,
                        e -> assertThat(e.getCode()).isEqualTo("SEED_INVALID_VALUE"));
    }

    @Test
    void resolveSource_returnsSameScenarioJob() {
        Job job = Job.builder().id(UUID.randomUUID()).scenarioType(ScenarioType.MONKEY).build();
        when(jobRepository.findFirstByUser_IdAndSeedAndScenarioTypeOrderByCreatedAtDesc(
                user.getId(), 5L, ScenarioType.MONKEY)).thenReturn(Optional.of(job));

        assertThat(resolver.resolveSource(5L, ScenarioType.MONKEY, user)).isSameAs(job);
    }

    @Test
    void resolveSource_reportsScenarioMismatch() {
        Job other = Job.builder().id(UUID.randomUUID()).scenarioType(ScenarioType.MONKEY).build();
        when(jobRepository.findFirstByUser_IdAndSeedAndScenarioTypeOrderByCreatedAtDesc(
                user.getId(), 5L, ScenarioType.BDD)).thenReturn(Optional.empty());
        when(jobRepository.findFirstByUser_IdAndSeedOrderByCreatedAtDesc(user.getId(), 5L))
                .thenReturn(Optional.of(other));

        assertThatThrownBy(() -> resolver.resolveSource(5L, ScenarioType.BDD, user))
                .isInstanceOfSatisfying(SeedRunException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("SEED_SCENARIO_MISMATCH");
                    assertThat(e.getStatus()).isEqualTo(400);
                });
    }

    @Test
    void resolveSource_returnsNotFoundWhenNoJob() {
        when(jobRepository.findFirstByUser_IdAndSeedAndScenarioTypeOrderByCreatedAtDesc(
                any(), anyLong(), any())).thenReturn(Optional.empty());
        when(jobRepository.findFirstByUser_IdAndSeedOrderByCreatedAtDesc(any(), anyLong()))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> resolver.resolveSource(5L, ScenarioType.MONKEY, user))
                .isInstanceOfSatisfying(SeedRunException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("SEED_NOT_FOUND");
                    assertThat(e.getStatus()).isEqualTo(404);
                });
    }

    @Test
    void buildConfig_replacesSeedAndKeepsSourceParams() {
        Job source = Job.builder()
                .requestParams("{\"seed\": null, \"maxDurationSeconds\": 60, \"errorScreenshots\": true}")
                .build();

        String config = resolver.buildConfig(source, 42L);

        assertThat(config).contains("\"seed\":42").contains("\"maxDurationSeconds\":60").contains("\"errorScreenshots\":true");
    }

    @Test
    void validateSource_callsPolicyOfScenario() {
        SeedRunPolicy policy = mock(SeedRunPolicy.class);
        resolver = new SeedRunResolver(jobRepository, objectMapper, Map.of("monkeySeedRunPolicy", policy));
        Job source = Job.builder().build();

        resolver.validateSource(source, user, ScenarioType.MONKEY);

        verify(policy).validateSource(source, user);
    }
}
