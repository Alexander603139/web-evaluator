package com.webevaluator.orchestrator.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.webevaluator.core.domain.Job;
import com.webevaluator.core.domain.Report;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class RagTextBuilder {

    private final ObjectMapper objectMapper;

    public String build(Job job, Report report) {
        StringBuilder sb = new StringBuilder();
        sb.append("URL: ").append(sanitizeUrl(job.getTargetUrl())).append("\n");

        if (job.getComment() != null && !job.getComment().isBlank()) {
            sb.append("Comment: ").append(job.getComment()).append("\n");
        }

        if (report != null && report.getPageSignature() != null) {
            try {
                appendPageSignature(sb, objectMapper.readTree(report.getPageSignature()));
            } catch (Exception e) {
                log.debug("Failed to parse pageSignature: {}", e.getMessage());
            }
        }

        if (report != null && report.getSteps() != null) {
            try {
                appendSteps(sb, objectMapper.readTree(report.getSteps()));
            } catch (Exception e) {
                log.debug("Failed to parse steps: {}", e.getMessage());
            }
        }

        if (job.getRequestParams() != null && !job.getRequestParams().isBlank()) {
            sb.append("Config: ").append(job.getRequestParams()).append("\n");
        }
        return sb.toString();
    }

    private String sanitizeUrl(String url) {
        try {
            URI u = URI.create(url);
            return u.getScheme() + "://" + u.getHost() + (u.getPath() != null ? u.getPath() : "");
        } catch (Exception e) {
            return url;
        }
    }

    private void appendPageSignature(StringBuilder sb, JsonNode sig) {
        sb.append("Page: ").append(sig.path("title").asText("")).append("\n");
        sb.append(String.format("Structure: inputs=%d buttons=%d links=%d forms=%d\n",
                sig.path("inputs").asInt(), sig.path("buttons").asInt(),
                sig.path("links").asInt(), sig.path("forms").asInt()));
        JsonNode texts = sig.path("interactiveTexts");
        if (texts.isArray() && texts.size() > 0) {
            List<String> list = new ArrayList<>();
            texts.forEach(n -> list.add(n.asText()));
            sb.append("Interactive: ").append(String.join(", ", list)).append("\n");
        }
    }

    private void appendSteps(StringBuilder sb, JsonNode steps) {
        if (!steps.isArray()) return;
        List<String> errors = new ArrayList<>();
        for (JsonNode s : steps) {
            JsonNode errs = s.path("errors");
            if (errs.isArray()) errs.forEach(e -> errors.add(e.asText()));
        }
        if (!errors.isEmpty()) {
            sb.append("Errors: ").append(String.join("; ", errors)).append("\n");
        }
        int size = steps.size();
        int from = Math.max(0, size - 5);
        sb.append("Last steps:\n");
        for (int i = from; i < size; i++) {
            JsonNode s = steps.get(i);
            sb.append("  ").append(s.path("action").asText(""))
                    .append(" → ").append(s.path("target").asText(""))
                    .append(" (").append(s.path("status").asText("")).append(")\n");
        }
    }
}