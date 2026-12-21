package com.webevaluator.core.storage;

import java.util.List;
import java.util.UUID;

public interface VectorStorageRepository {
    List<VectorRecord> loadAll(UUID userId, String modelSlug);
    void saveAll(UUID userId, String modelSlug, List<VectorRecord> records);
    void deleteAll(UUID userId, String modelSlug);
}