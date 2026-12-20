package com.webevaluator.core.storage;

import java.time.OffsetDateTime;
import java.util.UUID;

public record VectorRecord(
        UUID jobId,
        float[] embedding,
        String textSummary,
        OffsetDateTime createdAt
) {}