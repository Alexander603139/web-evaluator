package com.webevaluator.orchestrator.aipipeline;

import com.webevaluator.ai.gateway.model.AiModelConfig;
import com.webevaluator.aipipeline.port.RagSearchPort;
import com.webevaluator.orchestrator.service.RagIndexService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class RagSearchAdapter implements RagSearchPort {

    private final RagIndexService ragIndexService;

    @Override
    public List<RagMatch> findSimilarJobs(AiModelConfig embeddingConfig, UUID userId, String modelSlug,
                                          String queryText, double threshold, int topN) {
        return ragIndexService.findSimilarJobs(embeddingConfig, userId, modelSlug, queryText, threshold, topN)
                .stream()
                .map(m -> new RagMatch(m.jobId(), m.score()))
                .toList();
    }
}
