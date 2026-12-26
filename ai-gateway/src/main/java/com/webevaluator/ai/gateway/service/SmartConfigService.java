package com.webevaluator.ai.gateway.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.webevaluator.ai.gateway.exception.EmbeddingException;
import com.webevaluator.ai.gateway.model.AiModelConfig;
import com.webevaluator.ai.gateway.model.EffectiveConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class SmartConfigService {

    private final ChatService chatService;
    private final ObjectMapper objectMapper;

    private static final String SYSTEM_PROMPT = """
        You are a QA configuration assistant for a random "monkey" UI tester.
        You receive a lightweight page signature (counts + interactive texts), a user comment/goal,
        up to 3 previous successful configs (RAG examples) and a list of possibly dangerous button texts.
        Return ONLY a JSON object with this exact schema:
        {
          "weights": {
            "clickWeight": <int 0-100>,
            "typeWeight": <int 0-100>,
            "scrollWeight": <int 0-100>,
            "keyboardWeight": <int 0-100>,
            "doubleClickWeight": <int 0-100>,
            "navigationWeight": <int 0-100>
          },
          "blacklistSelectors": ["<CSS selector>", ...],
          "fuzzValues": { "<fieldNameOrPlaceholder>": ["<value1>", "<value2>"], ... },
          "reasoning": "<short explanation in Russian>"
        }
        Rules:
        - Sum of the six weights MUST be exactly 100.
        - Prefer higher clickWeight on pages with many buttons/links, higher typeWeight if forms/inputs exist.
        - blacklistSelectors: CSS selectors that match dangerous controls (logout, delete, pay, reset, etc.);
          do NOT include generic tags like "a" or "button".
        - fuzzValues: 1-3 values per field. Mix valid edge cases (emojis, RTL, long strings)
          and malicious values (SQLi, XSS, special chars). Keys should be field name/placeholder from the signature.
        - "reasoning" MUST be written in Russian, 1-3 sentences.
        Return ONLY the raw JSON object. Do NOT wrap it in markdown code fences (```json ... ```). No prose, no explanations.
        """;

    public EffectiveConfig plan(
            AiModelConfig llmConfig,
            String pageSignature,
            String comment,
            List<String> ragExamples,
            List<String> dangerousTexts,
            String currentConfig,
            boolean wantWeights,
            boolean wantFuzz
    ) {
        String userPrompt = buildUserPrompt(pageSignature, comment, ragExamples, dangerousTexts, currentConfig,
                wantWeights, wantFuzz);
        String raw = chatService.chatJson(llmConfig, SYSTEM_PROMPT, userPrompt);
        try {
            String cleaned = stripCodeFences(raw);
            EffectiveConfig ec = objectMapper.readValue(cleaned, EffectiveConfig.class);
            log.info("LLM pre-run plan: weights={}, blacklist={}, fuzz fields={}, reasoning={}",
                    ec.weights(), ec.blacklistSelectors() != null ? ec.blacklistSelectors().size() : 0,
                    ec.fuzzValues() != null ? ec.fuzzValues().size() : 0, ec.reasoning());
            return ec;
        } catch (Exception e) {
            throw new EmbeddingException("Не удалось распарсить JSON от LLM: " + e.getMessage(), e);
        }
    }

    private String stripCodeFences(String s) {
        if (s == null) return null;
        String t = s.trim();
        // ```json\n...\n```  или  ```\n...\n```
        if (t.startsWith("```")) {
            int firstNl = t.indexOf('\n');
            if (firstNl > 0) t = t.substring(firstNl + 1);
            if (t.endsWith("```")) t = t.substring(0, t.length() - 3);
        }
        return t.trim();
    }

    private String buildUserPrompt(String pageSignature, String comment, List<String> ragExamples,
                                   List<String> dangerousTexts, String currentConfig,
                                   boolean wantWeights, boolean wantFuzz) {
        StringBuilder sb = new StringBuilder();
        sb.append("Current monkey config:\n").append(currentConfig == null ? "{}" : currentConfig).append("\n\n");
        sb.append("Page signature:\n").append(pageSignature == null ? "{}" : pageSignature).append("\n\n");
        if (comment != null && !comment.isBlank()) {
            sb.append("User comment/goal:\n").append(comment).append("\n\n");
        }
        if (dangerousTexts != null && !dangerousTexts.isEmpty()) {
            sb.append("Potentially dangerous button/link texts (heuristic candidates for blacklistSelectors):\n");
            for (String t : dangerousTexts) sb.append(" - ").append(t).append("\n");
            sb.append("\n");
        }
        if (ragExamples != null && !ragExamples.isEmpty()) {
            sb.append("Previous successful configs (RAG examples), newest first:\n");
            for (int i = 0; i < ragExamples.size(); i++) {
                sb.append("--- example ").append(i + 1).append(" ---\n").append(ragExamples.get(i)).append("\n");
            }
            sb.append("\n");
        }
        if (!wantWeights && !wantFuzz) {
            sb.append("Return an empty JSON with all fields set to null / empty lists.\n");
        } else if (wantWeights && !wantFuzz) {
            sb.append("Only weights and blacklistSelectors matter; fuzzValues can be empty.\n");
        } else if (!wantWeights && wantFuzz) {
            sb.append("Only fuzzValues matter; weights can repeat current values, blacklistSelectors may be empty.\n");
        }
        return sb.toString();
    }
}