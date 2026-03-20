package com.policy.enforcer.api;

import com.policy.enforcer.model.PolicyChunk;
import com.policy.enforcer.service.SessionService;
import com.policy.enforcer.store.PolicyCheckHistory;
import com.policy.enforcer.store.SessionStore;
import com.policy.enforcer.tools.OnboardingTools;
import io.javalin.http.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * HTTP controller for the Session module.
 *
 * <p>Exposes three endpoints:
 * <ul>
 *   <li>POST /api/session/start — begins a new onboarding session</li>
 *   <li>POST /api/session/{id}/tool-result — feeds a tool execution result back to the agent</li>
 *   <li>GET  /api/session/{id} — retrieves the current session state</li>
 * </ul>
 *
 * <p>Auto-execute support: when the tool result body contains {@code "auto": true}, the
 * controller uses {@link OnboardingTools} to generate the realistic mock result based on the
 * tool name and input recorded in the last agent response, then passes that to the service.
 */
public class SessionController {

    private static final Logger log = LoggerFactory.getLogger(SessionController.class);

    /**
     * POST /api/session/start
     *
     * <p>Request body: {@code { "goal": "...", "enforcerSessionId": "..." }}
     */
    public void start(Context ctx) {
        var request = ctx.bodyAsClass(StartRequest.class);

        if (request.goal() == null || request.goal().isBlank()) {
            ctx.status(400).json(Map.of("error", "goal is required"));
            return;
        }

        var sessionId = UUID.randomUUID().toString();
        log.info("Starting new session {} for enforcer session {}", sessionId, request.enforcerSessionId());

        List<PolicyChunk> policyChunks = List.of();
        if (request.enforcerSessionId() != null && !request.enforcerSessionId().isBlank()) {
            var briefs = SessionStore.getInstance().getConfirmedPolicies(request.enforcerSessionId());
            policyChunks = briefs.stream()
                .map(b -> new PolicyChunk(b.id(), b.summary() != null ? b.summary() : b.chunk(), b.documentReference(), b.relevanceScore()))
                .toList();
            log.info("Loaded {} policy chunks from enforcer session {}", policyChunks.size(),
                    request.enforcerSessionId());
        }

        try {
            var agentResponse = SessionService.getInstance().startSession(sessionId, request.goal(), policyChunks);
            var responseMap = new java.util.HashMap<String, Object>();
            responseMap.put("state", agentResponse.state().name());
            responseMap.put("tool", agentResponse.tool());         // null stays null
            responseMap.put("toolInput", agentResponse.toolInput());
            responseMap.put("message", agentResponse.message() != null ? agentResponse.message() : "");
            responseMap.put("sessionId", agentResponse.sessionId());
            responseMap.put("policyChunks", policyChunks);

            // Include both system prompts so the frontend can display them immediately
            // without requiring a separate GET /api/session/{id} call.
            var sessionState = SessionService.getInstance().getSessionState(sessionId);
            if (sessionState != null) {
                responseMap.put("systemPrompt", sessionState.systemPromptText());
                responseMap.put("policyCheckerSystemPrompt", sessionState.policyCheckerSystemPrompt());
            }

            ctx.status(200).json(responseMap);
        } catch (Exception e) {
            log.error("Failed to start session {}", sessionId, e);
            ctx.status(500).json(Map.of("error", "Failed to start session: " + e.getMessage()));
        }
    }

    /**
     * POST /api/session/{id}/tool-result
     *
     * <p>Request body: {@code { "toolName": "check_security_training", "result": { ... } }}
     * If result contains {@code "auto": true}, the mock tool executor is invoked with the
     * tool inputs from the last agent response.
     */
    public void submitToolResult(Context ctx) {
        var sessionId = ctx.pathParam("id");
        var request = ctx.bodyAsClass(ToolResultRequest.class);

        if (request.toolName() == null || request.toolName().isBlank()) {
            ctx.status(400).json(Map.of("error", "toolName is required"));
            return;
        }

        log.info("Received tool result for session {} — tool: {}", sessionId, request.toolName());

        // Resolve auto-execution: if client sends { "auto": true } we generate the
        // realistic mock result ourselves using the tool inputs from the last response.
        var effectiveResult = resolveResult(sessionId, request);

        try {
            var response = SessionService.getInstance()
                    .processToolResult(sessionId, request.toolName(), effectiveResult);
            // Include policyCheckCalls so the frontend can update the audit list in real-time.
            var responseMap = new java.util.HashMap<String, Object>();
            responseMap.put("state", response.state().name());
            responseMap.put("tool", response.tool());
            responseMap.put("toolInput", response.toolInput());
            responseMap.put("message", response.message() != null ? response.message() : "");
            responseMap.put("sessionId", response.sessionId());
            responseMap.put("policyCheckCalls", PolicyCheckHistory.getInstance().getCalls(sessionId));
            ctx.status(200).json(responseMap);
        } catch (IllegalArgumentException e) {
            log.warn("Tool result submitted for unknown session: {}", sessionId);
            ctx.status(404).json(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            log.error("Failed to process tool result for session {}", sessionId, e);
            ctx.status(500).json(Map.of("error", "Failed to process tool result: " + e.getMessage()));
        }
    }

    /**
     * GET /api/session/{id}
     *
     * <p>Returns the full session state including goal, history size, and last agent response.
     */
    public void getState(Context ctx) {
        var sessionId = ctx.pathParam("id");

        var state = SessionService.getInstance().getSessionState(sessionId);
        if (state == null) {
            ctx.status(404).json(Map.of("error", "Session not found: " + sessionId));
            return;
        }

        // Build a JSON-friendly view of the session state.
        // We count history messages minus the system message for the "steps" count.
        var historySize = Math.max(0, state.chatHistory().size() - 1);

        var responseBody = new java.util.HashMap<String, Object>();
        responseBody.put("sessionId", state.sessionId());
        responseBody.put("goal", state.goal());
        responseBody.put("state", state.lastResponse() != null ? state.lastResponse().state().name() : "UNKNOWN");
        responseBody.put("historySize", historySize);
        responseBody.put("policyChunks", state.policyChunks());
        responseBody.put("lastResponse", state.lastResponse());
        responseBody.put("systemPrompt", state.systemPromptText());
        responseBody.put("policyCheckerSystemPrompt", state.policyCheckerSystemPrompt());
        responseBody.put("policyCheckCalls", PolicyCheckHistory.getInstance().getCalls(sessionId));

        ctx.status(200).json(responseBody);
    }

    // ---------------------------------------------------------------------------
    // Auto-execute result resolution
    // ---------------------------------------------------------------------------

    private Map<String, Object> resolveResult(String sessionId, ToolResultRequest request) {
        var result = request.result();

        // Check if the client flagged this as an auto-execution request
        if (result != null && Boolean.TRUE.equals(result.get("auto"))) {
            log.debug("Auto-execute requested for session {} tool {}", sessionId, request.toolName());

            var state = SessionService.getInstance().getSessionState(sessionId);
            if (state != null && state.lastResponse() != null) {
                var lastResponse = state.lastResponse();
                var toolInput = lastResponse.toolInput() != null ? lastResponse.toolInput() : Map.<String, Object>of();

                try {
                    return OnboardingTools.getInstance().execute(request.toolName(), toolInput);
                } catch (IllegalArgumentException e) {
                    log.warn("Auto-execute: unknown tool '{}'; returning empty result", request.toolName());
                    return Map.of("status", "executed", "auto", true);
                }
            }

            log.warn("Auto-execute requested but no session state found for {}; returning empty result", sessionId);
            return Map.of("status", "executed", "auto", true);
        }

        return result != null ? result : Map.of();
    }

    // ---------------------------------------------------------------------------
    // Request records
    // ---------------------------------------------------------------------------

    public record StartRequest(String goal, String enforcerSessionId, String mode) {
    }

    public record ToolResultRequest(String toolName, Map<String, Object> result) {
    }
}
