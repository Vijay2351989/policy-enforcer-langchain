package com.policy.enforcer.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.policy.enforcer.model.PolicyChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Calls the external Krista RAG API and maps the response to {@link PolicyChunk} objects.
 */
public class RemoteRagService {

    private static final Logger log = LoggerFactory.getLogger(RemoteRagService.class);

    private static final String API_URL      = "https://aiqa51.kristasw.com/aiqa/api";
    private static final String WORKSPACE_ID = "ws_0511825e-ca90-472f-ad01-21916cb5db7f";
    private static final String USER_EMAIL   = "vijay.bhatt@kristasoft.com";
    private static final String DOCUMENT_SET = "Policies";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final HttpClient httpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build();

    public List<PolicyChunk> search(String query, int maxCount, double minScore) {

        var apiKey = System.getenv("OPENAI_API_KEY");
        if (apiKey == null || apiKey.isBlank()) {
            log.warn("OPENAI_API_KEY not set — cannot call remote RAG");
            return List.of();
        }

        try {
            var bodyMap = buildRequestBody(query, maxCount, minScore, apiKey);
            var bodyJson = MAPPER.writeValueAsString(bodyMap);

            var request = HttpRequest.newBuilder()
                .uri(URI.create(API_URL))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .header("krista-api", "searchForTheMostRelevantFilesAndContent")
                .header("krista-ver", "1")
                .POST(HttpRequest.BodyPublishers.ofString(bodyJson))
                .build();

            var response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            log.info("Remote RAG response status: {}", response.statusCode());

            if (response.statusCode() != 200) {
                log.warn("Remote RAG non-200 response: {}", response.body());
                return List.of();
            }

            return parseResponse(response.body());

        } catch (Exception e) {
            log.error("Remote RAG call failed: {}", e.getMessage(), e);
            return List.of();
        }
    }

    public String askQuestion(String question) {

        try {
            // Step 1 — startDiscussion
            var startBody = new HashMap<String, Object>();
            startBody.put("service", "POC");
            startBody.put("apiName", "startDiscussion");
            startBody.put("workspaceId", WORKSPACE_ID);
            startBody.put("documentSet", DOCUMENT_SET);
            startBody.put("allowLLMContent", true);
            startBody.put("allowProfanity", false);
            startBody.put("potentiallySensitiveTopics", false);

            var startRequest = HttpRequest.newBuilder()
                .uri(URI.create(API_URL))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .header("krista-api", "startDiscussion")
                .header("krista-ver", "1")
                .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(startBody)))
                .build();

            var startResponse = httpClient.send(startRequest, HttpResponse.BodyHandlers.ofString());
            if (startResponse.statusCode() != 200) {
                log.warn("startDiscussion non-200: {}", startResponse.statusCode());
                return null;
            }

            var startJson = MAPPER.readTree(startResponse.body());
            var discussionId = startJson.path("discussionId").asText(null);
            if (discussionId == null || discussionId.isBlank()) {
                log.warn("startDiscussion returned no discussionId");
                return null;
            }
            log.info("startDiscussion ok, discussionId={}", discussionId);

            // Step 2 — askAQuestionOfADocumentSet
            var askBody = new HashMap<String, Object>();
            askBody.put("service", "POC");
            askBody.put("apiName", "askAQuestionOfADocumentSet");
            askBody.put("workspaceId", WORKSPACE_ID);
            askBody.put("discussionId", discussionId);
            askBody.put("question", question);

            var askRequest = HttpRequest.newBuilder()
                .uri(URI.create(API_URL))
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json")
                .header("krista-api", "askAQuestionOfADocumentSet")
                .header("krista-ver", "1")
                .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(askBody)))
                .build();

            var askResponse = httpClient.send(askRequest, HttpResponse.BodyHandlers.ofString());
            if (askResponse.statusCode() != 200) {
                log.warn("askAQuestionOfADocumentSet non-200: {}", askResponse.statusCode());
                return null;
            }

            var askJson = MAPPER.readTree(askResponse.body());
            var answer = askJson.path("answer").asText(null);
            log.info("askQuestion answer length={}", answer != null ? answer.length() : 0);
            return answer;

        } catch (Exception e) {
            log.error("askQuestion failed: {}", e.getMessage(), e);
            return null;
        }
    }

    private Map<String, Object> buildRequestBody(String query, int maxCount, double minScore, String apiKey) {

        var body = new HashMap<String, Object>();
        body.put("service", "POC");
        body.put("apiName", "searchForTheMostRelevantFilesAndContent");
        body.put("version", 1);
        body.put("workspaceId", WORKSPACE_ID);
        body.put("langCode", "en");
        body.put("extCallbackUri", "http://localhost:8080/callback");
        body.put("documentSet", DOCUMENT_SET);
        body.put("question", query);
        body.put("minimumRelevanceScore", minScore);
        body.put("maximumDocumentCount", maxCount);
        body.put("userEmail", USER_EMAIL);
        body.put("primaryLlmName", "OPEN_AI");
        body.put("primaryLlmApiKey", apiKey);
        body.put("fallbackLlmName", null);
        body.put("fallbackLlmApiKey", null);
        body.put("llmProperties", Map.of());
        return body;
    }

    private List<PolicyChunk> parseResponse(String json) throws Exception {

        var root = MAPPER.readTree(json);

        if (!root.path("ok").asBoolean(false)) {
            log.warn("Remote RAG returned ok=false: {}", root.path("errorMessage").asText());
            return List.of();
        }

        // Build score lookup: documentName -> score
        var scoreByDoc = new HashMap<String, Double>();
        var docsNode   = root.path("relevantDocuments");
        var scoresNode = root.path("relevantDocumentScores");
        for (int i = 0; i < docsNode.size(); i++) {
            scoreByDoc.put(docsNode.get(i).asText(), scoresNode.get(i).asDouble(0.0));
        }

        var chunks = new ArrayList<PolicyChunk>();
        for (var entry : root.path("sourceContentByRelevance")) {
            var raw    = entry.asText();
            var sepIdx = raw.indexOf(" :: ");
            if (sepIdx < 0) continue;
            var source  = raw.substring(0, sepIdx).trim();
            var content = raw.substring(sepIdx + 4).trim();
            var score   = scoreByDoc.getOrDefault(source, 0.0);
            if (!content.isBlank()) {
                chunks.add(new PolicyChunk(UUID.randomUUID().toString(), content, source, score));
            }
        }

        log.info("Remote RAG parsed {} chunks from {} documents", chunks.size(), scoreByDoc.size());
        return chunks;
    }
}
