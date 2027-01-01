package com.webevaluator.reporting.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.webevaluator.core.domain.Job;
import com.webevaluator.core.storage.ArtifactUploader;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.Delete;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class ArtifactStorageService implements ArtifactUploader {
    private final S3Client s3Client;
    private final S3Presigner s3Presigner;
    private final ObjectMapper objectMapper;
    @Value("${s3.bucket}")
    private String bucket;

    @Override
    public String uploadArtifact(String jobId, String filename, byte[] data) {
        String key = jobId + "/" + filename;
        s3Client.putObject(PutObjectRequest.builder().bucket(bucket).key(key).build(), RequestBody.fromBytes(data));
        return getPresignedUrl(jobId, filename);
    }

    @Override
    public String getPresignedUrl(String jobId, String filename) {
        String key = jobId + "/" + filename;
        var req = GetObjectPresignRequest.builder()
                .signatureDuration(Duration.ofHours(1))
                .getObjectRequest(r -> r.bucket(bucket).key(key))
                .build();
        return s3Presigner.presignGetObject(req).url().toString();
    }

    public boolean artifactExists(String jobId, String filename) {
        try {
            s3Client.headObject(HeadObjectRequest.builder().bucket(bucket).key(jobId + "/" + filename).build());
            return true;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) return false;
            throw e;
        }
    }

    public void deleteArtifacts(String jobId) {
        List<ObjectIdentifier> keys = s3Client.listObjectsV2Paginator(
                        ListObjectsV2Request.builder().bucket(bucket).prefix(jobId + "/").build())
                .contents().stream()
                .map(o -> ObjectIdentifier.builder().key(o.key()).build())
                .toList();
        for (int i = 0; i < keys.size(); i += 1000) {
            List<ObjectIdentifier> batch = keys.subList(i, Math.min(i + 1000, keys.size()));
            s3Client.deleteObjects(DeleteObjectsRequest.builder().bucket(bucket)
                    .delete(Delete.builder().objects(batch).build()).build());
        }
        log.info("Deleted {} artifacts for job {}", keys.size(), jobId);
    }

    public String generateHtmlReport(Job job, String summaryJson, String stepsJson) {
        try {
            String prettySummary = prettyJson(summaryJson);
            String prettySteps = prettyJson(stepsJson);

            String scenarioType = job.getScenarioType() != null ? job.getScenarioType().name() : "—";
            String targetUrl = job.getTargetUrl() != null ? job.getTargetUrl() : "—";

            StringBuilder sb = new StringBuilder();
            sb.append("<!DOCTYPE html><html lang='ru'><head><meta charset='UTF-8'>")
                    .append("<title>Report ").append(escapeHtml(job.getId().toString())).append("</title>")
                    .append("<style>")
                    .append("*{box-sizing:border-box;}")
                    .append("body{font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;")
                    .append("background:#f5f5f7;color:#1d1d1f;margin:0;padding:24px;line-height:1.5;}")
                    .append("h1{font-size:22px;font-weight:600;margin:0 0 8px;}")
                    .append("h2{font-size:15px;font-weight:600;color:#6e6e73;margin:24px 0 8px;text-transform:uppercase;letter-spacing:0.03em;}")
                    .append(".meta{color:#6e6e73;font-size:13px;margin-bottom:20px;font-family:ui-monospace,'SF Mono',Menlo,Consolas,monospace;}")
                    .append(".meta span{margin-right:16px;}")
                    .append(".json{background:#ffffff;border:1px solid #d2d2d7;border-radius:8px;")
                    .append("padding:16px;font-family:ui-monospace,'SF Mono',Menlo,Consolas,monospace;")
                    .append("font-size:12.5px;line-height:1.55;overflow-x:auto;white-space:pre-wrap;")
                    .append("word-break:break-word;color:#1d1d1f;}")
                    .append("</style></head><body>")
                    .append("<h1>Report: ").append(escapeHtml(job.getId().toString())).append("</h1>")
                    .append("<div class='meta'>")
                    .append("<span>Scenario: ").append(escapeHtml(scenarioType)).append("</span>")
                    .append("<span>URL: ").append(escapeHtml(targetUrl)).append("</span>")
                    .append("</div>")
                    .append("<h2>Summary</h2>")
                    .append("<div class='json'>").append(escapeHtml(prettySummary)).append("</div>")
                    .append("<h2>Steps</h2>")
                    .append("<div class='json'>").append(escapeHtml(prettySteps)).append("</div>")
                    .append("</body></html>");

            return uploadArtifact(job.getId().toString(), "report.html",
                    sb.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            log.error("HTML generation failed", e);
            return null;
        }
    }

    /** Pretty-print JSON (2-space indent). Fallback — исходная строка при ошибке парсинга. */
    private String prettyJson(String json) {
        if (json == null || json.isBlank()) return "null";
        try {
            Object parsed = objectMapper.readValue(json, Object.class);
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(parsed);
        } catch (Exception e) {
            return json;
        }
    }

    /** Минимальный HTML-escape для вставки в <div class='json'>. */
    private String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}