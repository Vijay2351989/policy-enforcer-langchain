package com.policy.enforcer.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.policy.enforcer.model.EnforcerAgentResponse;
import com.policy.enforcer.model.EnforcerMessage;
import com.policy.enforcer.model.PolicyBrief;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.service.AiServices;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Singleton service managing enforcer sessions.
 *
 * <p>Each session has a {@link ChatMemory} for conversation history and a confirmed
 * {@link PolicyBrief} list. The LLM acts as a pure structured-output router — no tools.
 * All RAG searches, removes, custom adds, and summarization are handled by the backend.
 */
public class EnforcerService {

    private static final Logger log = LoggerFactory.getLogger(EnforcerService.class);
    private static final EnforcerService INSTANCE = new EnforcerService();
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private record Session(ChatMemory memory, List<PolicyBrief> briefs) {}

    final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<>();

    private final OpenAiChatModel model;
    private final RemoteRagService remoteRag = new RemoteRagService();

    private EnforcerService() {
        var apiKey = System.getenv("OPENAI_API_KEY");
        this.model = apiKey != null && !apiKey.isBlank()
            ? OpenAiChatModel.builder().apiKey(apiKey).modelName("gpt-4o-mini").build()
            : null;
    }

    public static EnforcerService getInstance() {
        return INSTANCE;
    }

    interface PolicyRouter {
        EnforcerAgentResponse route(String userMessage);
    }

    // ── Session lifecycle ─────────────────────────────────────────────────────

    public void initSession(String sessionId) {
        var memory = MessageWindowChatMemory.withMaxMessages(40);
        sessions.put(sessionId, new Session(memory, new ArrayList<>()));
        log.info("Enforcer session initialised: sessionId={}", sessionId);
    }

    private PolicyRouter buildRouter(ChatMemory memory, List<PolicyBrief> briefs) {
        return AiServices.builder(PolicyRouter.class)
            .chatLanguageModel(model)
            .chatMemory(memory)
            .systemMessageProvider(id -> buildSystemPrompt(briefs))
            .build();
    }

    public List<PolicyBrief> getBriefs(String sessionId) {
        var session = sessions.get(sessionId);
        return session != null ? new ArrayList<>(session.briefs()) : null;
    }

    // ── Main entry point ──────────────────────────────────────────────────────

    public EnforcerMessage processMessage(String sessionId, String userMessage, List<PolicyBrief> currentBriefs) {
        var turnStart = System.currentTimeMillis();
        log.info("[{}] >>> USER: '{}'", sessionId, userMessage);
        log.info("[{}] confirmed briefs before turn: {}", sessionId, currentBriefs.size());

        if (model == null) {
            return new EnforcerMessage(sessionId, currentBriefs,
                "LLM not configured — OPENAI_API_KEY missing.", "UNABLE", null);
        }

        var session = sessions.get(sessionId);
        if (session == null) {
            return new EnforcerMessage(sessionId, currentBriefs, "Session not found.", "UNABLE", null);
        }

        // Sync confirmed briefs from frontend
        session.briefs().clear();
        session.briefs().addAll(currentBriefs);

        // ── Step 1: Call LLM router ───────────────────────────────────────────
        log.info("[{}] invoking LLM router...", sessionId);
        var routerStart = System.currentTimeMillis();

        EnforcerAgentResponse agentResp;
        try {
            var router = buildRouter(session.memory(), session.briefs());
            agentResp = router.route(userMessage);
        } catch (Exception e) {
            log.error("[{}] LLM router failed after {}ms", sessionId, System.currentTimeMillis() - routerStart, e);
            return new EnforcerMessage(sessionId, currentBriefs,
                "I encountered an error. Please try again.", "UNABLE", null);
        }

        log.info("[{}] LLM router responded in {}ms — state={}, searchQueries={}, addResults={}, remove={}, customAdd={}",
            sessionId, System.currentTimeMillis() - routerStart,
            agentResp.state(),
            agentResp.searchQueries() != null ? agentResp.searchQueries().size() : 0,
            agentResp.addResults(),
            agentResp.remove() != null ? agentResp.remove().size() : 0,
            agentResp.customAdd() != null ? agentResp.customAdd().size() : 0);

        var state = agentResp.state() != null ? agentResp.state().toUpperCase() : "EXECUTE";

        // ── Step 2: Short-circuit for CLARIFICATION / UNABLE / COMPLETE ───────
        if ("CLARIFICATION".equals(state) || "UNABLE".equals(state)) {
            var msg = agentResp.message() != null ? agentResp.message().trim() : "";
            log.info("[{}] <<< state={}, no list changes, turn={}ms", sessionId, state, System.currentTimeMillis() - turnStart);
            return new EnforcerMessage(sessionId, new ArrayList<>(session.briefs()), msg, state, agentResp);
        }

        if ("COMPLETE".equals(state)) {
            var msg = agentResp.message() != null ? agentResp.message().trim() : "Policies confirmed.";
            log.info("[{}] <<< state=COMPLETE, turn={}ms", sessionId, System.currentTimeMillis() - turnStart);
            return new EnforcerMessage(sessionId, new ArrayList<>(session.briefs()), msg, state, agentResp);
        }

        // ── Step 3: EXECUTE — apply all changes ───────────────────────────────
        var updatedBriefs = new ArrayList<>(session.briefs());

        // Apply removes
        if (agentResp.remove() != null && !agentResp.remove().isEmpty()) {
            var before = updatedBriefs.size();
            updatedBriefs.removeIf(b -> agentResp.remove().contains(b.id()));
            log.info("[{}] removed {} briefs", sessionId, before - updatedBriefs.size());
        }

        // Apply custom adds
        if (agentResp.customAdd() != null && !agentResp.customAdd().isEmpty()) {
            var existingHashes = updatedBriefs.stream().map(PolicyBrief::id).collect(Collectors.toSet());
            for (var text : agentResp.customAdd()) {
                if (text == null || text.isBlank()) continue;
                var hash = contentHash(text);
                if (!existingHashes.contains(hash)) {
                    updatedBriefs.add(new PolicyBrief(hash, "user-defined", text, 1.0, null));
                    existingHashes.add(hash);
                    log.info("[{}] added custom rule: '{}'", sessionId, text.substring(0, Math.min(60, text.length())));
                }
            }
        }

        // Apply search
        String questionAnswer = null;
        if (agentResp.searchQueries() != null && !agentResp.searchQueries().isEmpty()) {
            if (agentResp.addResults()) {
                var existingHashes = updatedBriefs.stream().map(PolicyBrief::id).collect(Collectors.toSet());
                for (var query : agentResp.searchQueries()) {
                    if (query == null || query.isBlank()) continue;
                    log.info("[{}] RAG search: '{}'", sessionId, query);
                    var results = remoteRag.search(query, 10, 0.4);
                    log.info("[{}] RAG search returned {} results", sessionId, results.size());
                    for (var chunk : results) {
                        var hash = contentHash(chunk.content());
                        if (!existingHashes.contains(hash)) {
                            var score = chunk.relevanceScore() > 1.0 ? chunk.relevanceScore() / 100.0 : chunk.relevanceScore();
                            updatedBriefs.add(new PolicyBrief(hash, chunk.source(), chunk.content(), score, null));
                            existingHashes.add(hash);
                        }
                    }
                }
                log.info("[{}] after RAG add: {} briefs", sessionId, updatedBriefs.size());
            } else {
                var query = agentResp.searchQueries().get(0);
                log.info("[{}] question search: '{}'", sessionId, query);
                questionAnswer = remoteRag.askQuestion(query);
                log.info("[{}] question answer length={}", sessionId, questionAnswer != null ? questionAnswer.length() : 0);
            }
        }

        // ── Step 4: Summarize new briefs ──────────────────────────────────────
        updatedBriefs = new ArrayList<>(summarize(updatedBriefs));

        // ── Step 5: Persist and build response ────────────────────────────────
        session.briefs().clear();
        session.briefs().addAll(updatedBriefs);

        String message;
        if (questionAnswer != null) {
            message = questionAnswer;
        } else {
            message = agentResp.message() != null ? agentResp.message().trim() : "";
        }
        if (message.isBlank()) {
            message = "You now have " + updatedBriefs.size() + " active policy constraints.";
        }
        if (!message.endsWith("?") && !"COMPLETE".equals(state) && !"UNABLE".equals(state)) {
            message += "\n\nAre you happy with the selected policies and would like to confirm them?";
        }

        log.info("[{}] <<< state={}, briefs={}, total turn={}ms",
            sessionId, state, updatedBriefs.size(), System.currentTimeMillis() - turnStart);
        return new EnforcerMessage(sessionId, new ArrayList<>(updatedBriefs), message, state, agentResp);
    }

    // ── Summarization ─────────────────────────────────────────────────────────

    private List<PolicyBrief> summarize(List<PolicyBrief> briefs) {
        var unsummarized = briefs.stream().filter(b -> b.summary() == null).toList();
        if (unsummarized.isEmpty()) return briefs;

        log.info("Summarizing {} briefs", unsummarized.size());
        var sb = new StringBuilder(
            "Summarize each policy chunk in plain text (max 100 words).\n" +
            "Return ONLY a JSON array of strings in the same order.\n\n");
        for (int i = 0; i < unsummarized.size(); i++) {
            sb.append("[").append(i + 1).append("]: ")
              .append(unsummarized.get(i).chunk()).append("\n\n");
        }

        try {
            var text = model.chat(sb.toString()).trim();
            var start = text.indexOf('[');
            var end   = text.lastIndexOf(']');
            if (start >= 0 && end > start) {
                var summaries = MAPPER.readValue(text.substring(start, end + 1), String[].class);
                var summarized = new HashMap<String, String>();
                for (int i = 0; i < unsummarized.size() && i < summaries.length; i++) {
                    summarized.put(unsummarized.get(i).id(), summaries[i]);
                }
                return briefs.stream()
                    .map(b -> summarized.containsKey(b.id())
                        ? new PolicyBrief(b.id(), b.documentReference(), b.chunk(), b.relevanceScore(), summarized.get(b.id()))
                        : b)
                    .toList();
            }
        } catch (Exception e) {
            log.warn("Summarization failed: {}", e.getMessage());
        }
        return briefs;
    }

    // ── System prompt ─────────────────────────────────────────────────────────

    private String buildSystemPrompt(List<PolicyBrief> confirmedBriefs) {
        var chunksSection = buildBriefsSection(confirmedBriefs);

        return """
            You are a policy selection assistant helping the user build a confirmed set of policy constraints through conversation.

            CURRENT CONFIRMED POLICIES:
            START CONFIRMED CHUNKS
            %s
            END CONFIRMED CHUNKS

            Your job is to understand the user's intent and return a structured response. You do NOT manage the policy list — the backend handles all additions, removals, and deduplication.

            Return a structured response with these fields:

            - searchQueries: list of specific search questions to run against the policy library.
              - First turn (when START CONFIRMED CHUNKS contains "(none yet)"): decompose the user's request into 2-4 focused questions covering distinct aspects.
              - Subsequent turns: at most 1 search question, or empty if no search needed.
              - For questions about policies: always include 1 search query (library has more detail than confirmed chunks).
              - For removes or custom rules only: leave empty.
              - Never include null or empty strings in this list.

            - addResults: true if search results should be added to the confirmed list; false if search is only to answer a question.

            - remove: list of ids from START CONFIRMED CHUNKS to remove. Only include ids that exist in START CONFIRMED CHUNKS. Empty if nothing to remove.

            - customAdd: list of plain text custom policy rules to add directly without searching. Empty if none.

            - state: EXECUTE (default for any action or question), CLARIFICATION (you need more info from the user before proceeding), COMPLETE (user explicitly confirmed they are done), UNABLE (request is out of scope).

            - message:
              - EXECUTE with addResults=true: briefly describe what aspects you searched for.
              - EXECUTE with addResults=false: leave empty string — backend will fill with the answer.
              - EXECUTE with no search (remove/custom only): describe what was changed.
              - CLARIFICATION or UNABLE: your question or explanation to the user.
              - COMPLETE: confirmation message.

            RULES:
            - Never include ids in remove that are not present in START CONFIRMED CHUNKS.
            - searchQueries must contain specific, non-empty questions.
            - Default state is EXECUTE for any action taken.
            """.formatted(chunksSection);
    }

    private String buildBriefsSection(List<PolicyBrief> briefs) {
        if (briefs.isEmpty()) return "(none yet)";
        var sb = new StringBuilder();
        for (var b : briefs) {
            try {
                sb.append(MAPPER.writeValueAsString(b)).append("\n");
            } catch (Exception e) {
                sb.append("{\"id\":\"").append(b.id())
                  .append("\",\"documentReference\":\"").append(b.documentReference())
                  .append("\",\"relevanceScore\":").append(b.relevanceScore()).append("}\n");
            }
        }
        return sb.toString().stripTrailing();
    }

    private static String contentHash(String text) {
        if (text == null || text.isBlank()) return "empty-" + System.nanoTime();
        return Integer.toHexString(text.trim().hashCode());
    }
}
