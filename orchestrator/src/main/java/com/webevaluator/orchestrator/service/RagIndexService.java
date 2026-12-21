package com.webevaluator.orchestrator.service;

import com.webevaluator.ai.gateway.exception.EmbeddingException;
import com.webevaluator.ai.gateway.model.AiModelConfig;
import com.webevaluator.ai.gateway.model.TextKind;
import com.webevaluator.ai.gateway.service.ActiveModelProvider;
import com.webevaluator.ai.gateway.service.EmbeddingService;
import com.webevaluator.core.domain.FileMeta;
import com.webevaluator.core.domain.Job;
import com.webevaluator.core.domain.Report;
import com.webevaluator.core.domain.User;
import com.webevaluator.core.repository.FileRepository;
import com.webevaluator.core.storage.VectorRecord;
import com.webevaluator.core.storage.VectorStorageRepository;
import com.webevaluator.reporting.service.ReportService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class RagIndexService {

    private static final String FILE_TYPE_VECTORS = "VECTORS_JSON";

    private final VectorStorageRepository storage;
    private final EmbeddingService embeddingService;
    private final ActiveModelProvider activeModelProvider;
    private final ReportService reportService;
    private final RagTextBuilder textBuilder;
    private final FileMetaService fileMetaService;

    public void indexSavedJob(Job job) {
        User user = job.getUser();
        if (user == null) return;

        AiModelConfig cfg;
        try {
            cfg = activeModelProvider.getActiveModelConfig(user.getUsername());
        } catch (EmbeddingException e) {
            log.warn("Vectorization skipped for job {}: {}", job.getId(), e.getMessage());
            return;
        }

        try {
            Report report = reportService.getReport(job.getId()).orElse(null);
            String text = textBuilder.build(job, report);

            List<float[]> vectors = embeddingService.embed(
                    user.getUsername(), List.of(text), TextKind.PASSAGE);
            if (vectors.isEmpty()) return;

            List<VectorRecord> records = new ArrayList<>(storage.loadAll(user.getId(), cfg.slug()));
            records.removeIf(r -> r.jobId().equals(job.getId()));
            records.add(new VectorRecord(job.getId(), vectors.get(0), text, OffsetDateTime.now()));
            storage.saveAll(user.getId(), cfg.slug(), records);

            updateFileMeta(user, cfg.slug(), records);
            log.info("Vectorized job {} for user {} (records: {})",
                    job.getId(), user.getUsername(), records.size());
        } catch (Exception e) {
            log.warn("Failed to vectorize job {}: {}", job.getId(), e.getMessage());
        }
    }

    public void deleteVector(Job job) {
        User user = job.getUser();
        if (user == null) return;

        AiModelConfig cfg;
        try {
            cfg = activeModelProvider.getActiveModelConfig(user.getUsername());
        } catch (EmbeddingException e) {
            return;
        }

        try {
            List<VectorRecord> records = new ArrayList<>(storage.loadAll(user.getId(), cfg.slug()));
            boolean removed = records.removeIf(r -> r.jobId().equals(job.getId()));
            if (removed) {
                storage.saveAll(user.getId(), cfg.slug(), records);
                updateFileMeta(user, cfg.slug(), records);
                log.info("Removed vector for job {} (records left: {})", job.getId(), records.size());
            }
        } catch (Exception e) {
            log.warn("Failed to delete vector for job {}: {}", job.getId(), e.getMessage());
        }
    }

    private void updateFileMeta(User user, String modelSlug, List<VectorRecord> records) {
        String s3Path = records.isEmpty()
                ? null
                : user.getId() + "/vectors/" + modelSlug + "/vectors.json";
        fileMetaService.replace(user.getId(), FILE_TYPE_VECTORS, modelSlug, s3Path, 0, user);
    }

    public List<RagMatch> findSimilarJobs(AiModelConfig embeddingConfig, String queryText,
                                          double threshold, int topN) {
        List<float[]> vecs = embeddingService.embedWithConfig(embeddingConfig, List.of(queryText), TextKind.QUERY);
        if (vecs.isEmpty()) return List.of();
        float[] query = vecs.get(0);
        // Важно: findSimilarJobs не знает userId/modelSlug — они передаются через config.slug,
        // но userId не приходит. Значит, добавляем overload с userId.

        // Заглушка — реальная логика ниже в перегрузке.
        return List.of();
    }

    /**
     * @param embeddingConfig — конфиг Embedding-модели (для запроса вектора queryText)
     * @param userId — id пользователя (для чтения S3 по его пути)
     * @param modelSlug — slug модели (для пути S3) — должен совпадать с embeddingConfig.slug()
     */
    public List<RagMatch> findSimilarJobs(AiModelConfig embeddingConfig, UUID userId, String modelSlug,
                                          String queryText, double threshold, int topN) {
        List<VectorRecord> all = storage.loadAll(userId, modelSlug);
        if (all.isEmpty()) return List.of();

        List<float[]> vecs = embeddingService.embedWithConfig(embeddingConfig, List.of(queryText), TextKind.QUERY);
        if (vecs.isEmpty()) return List.of();
        float[] query = vecs.get(0);

        List<RagMatch> scored = new ArrayList<>();
        for (VectorRecord rec : all) {
            if (rec.embedding() == null || rec.embedding().length != query.length) continue;
            double score = cosine(query, rec.embedding());
            if (score >= threshold) scored.add(new RagMatch(rec.jobId(), score));
        }
        scored.sort((a, b) -> Double.compare(b.score(), a.score()));
        return scored.size() > topN ? scored.subList(0, topN) : scored;
    }

    private double cosine(float[] a, float[] b) {
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        if (na == 0 || nb == 0) return 0;
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    public record RagMatch(UUID jobId, double score) {}
}