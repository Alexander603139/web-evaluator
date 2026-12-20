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
    private final FileRepository fileRepository;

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
        fileRepository.deleteByUser_IdAndFileTypeAndModelSlug(user.getId(), FILE_TYPE_VECTORS, modelSlug);
        if (records.isEmpty()) return;

        String s3Path = user.getId() + "/vectors/" + modelSlug + "/vectors.json";
        fileRepository.save(FileMeta.builder()
                .user(user)
                .fileType(FILE_TYPE_VECTORS)
                .modelSlug(modelSlug)
                .s3Path(s3Path)
                .sizeBytes(0)
                .build());
    }
}