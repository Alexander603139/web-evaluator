package com.webevaluator.aipipeline.port;

import com.webevaluator.ai.gateway.model.AiModelConfig;

import java.util.List;
import java.util.UUID;

public interface RagSearchPort {

    record RagMatch(UUID jobId, double score) {}

    List<RagMatch> findSimilarJobs(AiModelConfig embeddingConfig, UUID userId, String modelSlug,
                                   String queryText, double threshold, int topN);
}
