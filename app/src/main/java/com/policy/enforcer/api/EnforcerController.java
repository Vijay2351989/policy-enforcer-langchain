package com.policy.enforcer.api;

import com.policy.enforcer.model.EnforcerMessage;
import com.policy.enforcer.model.PolicyBrief;
import com.policy.enforcer.service.EnforcerService;
import com.policy.enforcer.store.SessionStore;
import io.javalin.http.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.UUID;

/**
 * HTTP handler for the Enforcer module.
 *
 * <p>Routes (registered externally by Main.java):
 * <ul>
 *   <li>{@code POST /api/enforcer/start}   — begin a new session with RAG chunk retrieval
 *   <li>{@code POST /api/enforcer/message} — refine the active chunk list via LLM conversation
 *   <li>{@code POST /api/enforcer/confirm} — confirm the final policy context for a session
 * </ul>
 *
 * <p>This controller is stateless; all session state lives in
 * {@link EnforcerService} and {@link SessionStore}.
 */
public class EnforcerController {

    private static final Logger log = LoggerFactory.getLogger(EnforcerController.class);

    // -------------------------------------------------------------------------
    // Request body records
    // -------------------------------------------------------------------------

    private record StartRequest(String prompt) {
    }

    private record MessageRequest(String sessionId, String message) {
    }

    private record ConfirmRequest(String sessionId) {
    }

    // -------------------------------------------------------------------------
    // Endpoints
    // -------------------------------------------------------------------------

    /**
     * POST /api/enforcer/start
     *
     * <p>Validates that the embedding store is ready, runs a semantic search
     * for the user's prompt, initialises an enforcer session, and returns
     * the matching policy chunks with a guiding message.
     */
    public void start(Context ctx) {
        var req = ctx.bodyAsClass(StartRequest.class);

        if (req.prompt() == null || req.prompt().isBlank()) {
            ctx.status(400).json(Map.of("error", "prompt is required"));
            return;
        }

        var sessionId = UUID.randomUUID().toString();
        log.info("Starting enforcer session: sessionId={}, prompt='{}'", sessionId, req.prompt());

        EnforcerService.getInstance().initSession(sessionId);
        var response = EnforcerService.getInstance().processMessage(sessionId, req.prompt(), java.util.List.of());
        ctx.status(200).json(response);
    }

    /**
     * POST /api/enforcer/message
     *
     * <p>Passes the user's refinement instruction through the LLM-powered
     * processing pipeline and returns the updated chunk list.
     */
    public void message(Context ctx) {
        var req = ctx.bodyAsClass(MessageRequest.class);

        if (req.sessionId() == null || req.sessionId().isBlank()) {
            ctx.status(400).json(Map.of("error", "sessionId is required"));
            return;
        }
        if (req.message() == null || req.message().isBlank()) {
            ctx.status(400).json(Map.of("error", "message is required"));
            return;
        }

        var enforcerService = EnforcerService.getInstance();
        var currentBriefs = enforcerService.getBriefs(req.sessionId());
        if (currentBriefs == null) {
            log.warn("Enforcer message for unknown sessionId={}", req.sessionId());
            ctx.status(404).json(Map.of("error", "Session not found. Call /start first."));
            return;
        }

        log.info("Enforcer message: sessionId={}, message='{}'", req.sessionId(), req.message());

        EnforcerMessage response = enforcerService.processMessage(
            req.sessionId(),
            req.message(),
            currentBriefs
        );

        if ("COMPLETE".equals(response.state())) {
            SessionStore.getInstance().storeConfirmedPolicies(req.sessionId(), response.briefs());
            log.info("Policy context auto-confirmed via agent: sessionId={}, confirmedCount={}",
                req.sessionId(), response.briefs().size());
        }

        ctx.status(200).json(response);
    }

    /**
     * POST /api/enforcer/confirm
     *
     * <p>Persists the current chunk list to the shared {@link SessionStore}
     * so that downstream modules (e.g. the Session agent) can consume the
     * confirmed policy context.
     */
    public void confirm(Context ctx) {
        var req = ctx.bodyAsClass(ConfirmRequest.class);

        if (req.sessionId() == null || req.sessionId().isBlank()) {
            ctx.status(400).json(Map.of("error", "sessionId is required"));
            return;
        }

        var enforcerService = EnforcerService.getInstance();
        var briefs = enforcerService.getBriefs(req.sessionId());
        if (briefs == null) {
            log.warn("Enforcer confirm for unknown sessionId={}", req.sessionId());
            ctx.status(404).json(Map.of("error", "Session not found. Call /start first."));
            return;
        }

        SessionStore.getInstance().storeConfirmedPolicies(req.sessionId(), briefs);

        log.info("Policy context confirmed: sessionId={}, confirmedCount={}",
            req.sessionId(), briefs.size());

        ctx.status(200).json(Map.of(
            "sessionId", req.sessionId(),
            "confirmedCount", briefs.size(),
            "message", "Policy context confirmed with %d policies. You can now start your session."
                .formatted(briefs.size())
        ));
    }
}
