package com.webevaluator.orchestrator.service;

import com.webevaluator.ai.gateway.exception.EmbeddingException;
import com.webevaluator.ai.gateway.model.AiModelConfig;
import com.webevaluator.ai.gateway.model.TextKind;
import com.webevaluator.ai.gateway.service.ActiveModelProvider;
import com.webevaluator.ai.gateway.service.EmbeddingService;
import com.webevaluator.auth.repository.UserRepository;
import com.webevaluator.core.domain.*;
import com.webevaluator.core.repository.FileRepository;
import com.webevaluator.core.repository.RagReindexStatusRepository;
import com.webevaluator.core.repository.SavedJobRepository;
import com.webevaluator.core.storage.VectorRecord;
import com.webevaluator.core.storage.VectorStorageRepository;
import com.webevaluator.orchestrator.repository.JobRepository;
import com.webevaluator.reporting.service.ReportService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

@Slf4j
@Service
@RequiredArgsConstructor
public class RagReindexService {

    private static final String FILE_TYPE_VECTORS = "VECTORS_JSON";

    private final SavedJobRepository savedJobRepository;
    private final JobRepository jobRepository;
    private final ReportService reportService;
    private final RagTextBuilder textBuilder;
    private final EmbeddingService embeddingService;
    private final ActiveModelProvider activeModelProvider;
    private final VectorStorageRepository storage;
    private final FileMetaService fileMetaService;
    private final FileRepository fileRepository;
    private final RagReindexStatusRepository statusRepository;
    private final UserRepository userRepository;
    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager em;

    public record StartResult(boolean started, String message) {}

    public RagReindexStatus getStatus(String username) {
        return statusRepository.findByUser_Username(username).orElse(null);
    }

    public StartResult start(String username) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new IllegalArgumentException("User not found"));

        RagReindexStatus existing = statusRepository.findById(user.getId()).orElse(null);
        if (existing != null && "RUNNING".equals(existing.getStatus())) {
            return new StartResult(false, "Переиндексация уже выполняется");
        }

        AiModelConfig cfg;
        try {
            cfg = activeModelProvider.getActiveModelConfig(username);
        } catch (EmbeddingException e) {
            return new StartResult(false, e.getMessage());
        }

        RagReindexStatus target;
        if (existing != null) {
            // Строка уже есть (COMPLETED/FAILED): обновляем её in-place,
            // чтобы Hibernate не пытался вставить вторую сущность с тем же ID
            existing.setStatus("RUNNING");
            existing.setModelSlug(cfg.slug());
            existing.setProcessed(0);
            existing.setTotal(0);
            existing.setError(null);
            existing.setStartedAt(OffsetDateTime.now());
            existing.setFinishedAt(null);
            target = existing;
        } else {
            target = RagReindexStatus.builder()
                    .user(user)          // userId заполнится через @MapsId — НЕ задавайте его вручную
                    .status("RUNNING")
                    .modelSlug(cfg.slug())
                    .processed(0)
                    .total(0)
                    .startedAt(OffsetDateTime.now())
                    .build();
        }
        statusRepository.save(target);

        CompletableFuture.runAsync(() -> doReindex(user, cfg));
        return new StartResult(true, null);
    }

    private void doReindex(User user, AiModelConfig cfg) {
        RagReindexStatus status = statusRepository.findById(user.getId()).orElseThrow();
        try {
            List<SavedJob> saved = savedJobRepository.findByJob_User_Id(user.getId());
            status.setTotal(saved.size());
            statusRepository.save(status);

            List<VectorRecord> records = new ArrayList<>();
            int processed = 0;

            for (SavedJob sj : saved) {
                try {
                    Job job = jobRepository.findById(sj.getJob().getId()).orElse(null);
                    if (job == null) continue;
                    Report report = reportService.getReport(job.getId()).orElse(null);
                    String text = textBuilder.build(job, report);
                    List<float[]> vecs = embeddingService.embedWithConfig(
                            cfg, List.of(text), TextKind.PASSAGE);
                    if (vecs.isEmpty()) continue;
                    records.add(new VectorRecord(job.getId(), vecs.get(0), text, OffsetDateTime.now()));
                    processed++;
                    status.setProcessed(processed);
                    statusRepository.save(status);
                } catch (Exception e) {
                    log.warn("Reindex: skip job {} — {}", sj.getJob().getId(), e.getMessage());
                }
            }

            // Сохраняем под активной моделью
            storage.saveAll(user.getId(), cfg.slug(), records);

            // Удаляем старые файлы и метаданные других моделей (вариант A)
            List<FileMeta> oldFiles = fileRepository.findByUser_IdAndFileType(
                    user.getId(), FILE_TYPE_VECTORS);
            for (FileMeta fm : oldFiles) {
                if (!cfg.slug().equals(fm.getModelSlug())) {
                    storage.deleteAll(user.getId(), fm.getModelSlug());
                }
            }
            fileMetaService.replace(
                    user.getId(), FILE_TYPE_VECTORS, cfg.slug(),
                    user.getId() + "/vectors/" + cfg.slug() + "/vectors.json",
                    0, user);

            status.setStatus("COMPLETED");
            status.setFinishedAt(OffsetDateTime.now());
            statusRepository.save(status);
            log.info("Reindex COMPLETED: user={}, model={}, records={}",
                    user.getUsername(), cfg.slug(), records.size());
        } catch (Exception e) {
            log.error("Reindex FAILED for user {}: {}", user.getUsername(), e.getMessage());
            status.setStatus("FAILED");
            status.setError(e.getMessage());
            status.setFinishedAt(OffsetDateTime.now());
            statusRepository.save(status);
        }
    }
}
