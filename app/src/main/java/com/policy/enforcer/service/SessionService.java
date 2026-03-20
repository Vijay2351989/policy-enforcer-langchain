package com.policy.enforcer.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.policy.enforcer.agent.SessionAgent;
import com.policy.enforcer.agent.SessionAgent.OrchestratorBundle;
import com.policy.enforcer.agent.SessionAgent.SessionOrchestrator;
import com.policy.enforcer.model.AgentResponse;
import com.policy.enforcer.model.AgentStateType;
import com.policy.enforcer.model.PolicyChunk;
import com.policy.enforcer.model.SessionDecision;
import com.policy.enforcer.store.ToolExecutionHistory;
import com.policy.enforcer.tools.OnboardingTools;
import com.policy.enforcer.tools.PolicyCheckTool;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Singleton service managing the lifecycle of onboarding sessions.
 *
 * <p>Each session owns a {@link ChatMemory} that LangChain4j manages internally —
 * the {@link SessionOrchestrator} appends user and assistant turns automatically
 * on every {@code decide()} call. Sessions are stored in-memory and never evicted
 * in this implementation.
 *
 * <p>Thread-safety: the sessions map is a {@link ConcurrentHashMap}. Individual
 * {@link SessionState} records are immutable — updates replace the entire record.
 * {@link ChatMemory} implementations from LangChain4j are not thread-safe; callers
 * must ensure at most one concurrent call per session (which the single-threaded
 * Javalin handler dispatch guarantees).
 */
public class SessionService {

    private static final Logger log = LoggerFactory.getLogger(SessionService.class);

    private static final SessionService INSTANCE = new SessionService();
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final Map<String, SessionState> sessions = new ConcurrentHashMap<>();
    private final SessionAgent agent = new SessionAgent();
    private final ObjectMapper objectMapper = new ObjectMapper();

    private SessionService() {
    }

    public static SessionService getInstance() {
        return INSTANCE;
    }

    // ---------------------------------------------------------------------------
    // Public API
    // ---------------------------------------------------------------------------

    /**
     * Starts a new onboarding session for the given goal under the confirmed policy constraints.
     *
     * <p>Builds a {@link MessageWindowChatMemory}, constructs a policy-aware
     * {@link SessionOrchestrator}, and issues the first {@code decide()} call with the
     * user's goal. All subsequent turns share the same memory and orchestrator.
     *
     * @param sessionId    unique identifier for this session
     * @param goal         the onboarding goal (e.g. "Onboard John Doe as Senior Engineer")
     * @param policyChunks confirmed policy constraints from the Enforcer step
     * @return the agent's first decision as an {@link AgentResponse}
     */
    public AgentResponse startSession(String sessionId, String goal, List<PolicyChunk> policyChunks) {

        log.info("Starting session {} with goal: {}", sessionId, goal);

        var memory = MessageWindowChatMemory.withMaxMessages(60);
        var bundle = agent.buildOrchestrator(sessionId, memory, policyChunks);
        var orchestrator = bundle.orchestrator();
        var policyCheckTool = bundle.policyCheckTool();
        var systemPromptText = agent.buildSystemPrompt(policyChunks);
        var policyCheckerPrompt = bundle.policyCheckerPrompt();

        var response = decideWithRetry(orchestrator, "Goal: " + goal, sessionId);
        response = enforcePolicyCheck(response, orchestrator, policyCheckTool, policyChunks, sessionId);

        sessions.put(sessionId, new SessionState(
                sessionId, goal, policyChunks, orchestrator, memory, response,
                systemPromptText, policyCheckerPrompt, policyCheckTool));

        log.info("Session {} initialized. Agent decided: {}", sessionId, response.state());
        return response;
    }

    /**
     * Feeds a tool execution result back into the session, advancing the agent's reasoning loop.
     *
     * <p>The tool result is passed as a user message in the format:
     * {@code "Tool {toolName} executed. Result: {result}"}. The {@link ChatMemory}
     * retains the full history; the orchestrator picks up exactly where it left off.
     *
     * @param sessionId the session to update
     * @param toolName  the name of the tool that was executed
     * @param result    the result returned by the tool execution
     * @return the agent's next decision as an {@link AgentResponse}
     * @throws IllegalArgumentException if the session does not exist
     */
    public AgentResponse processToolResult(String sessionId, String toolName, Map<String, Object> result) {

        var existing = sessions.get(sessionId);
        if (existing == null) {
            throw new IllegalArgumentException("Session not found: " + sessionId);
        }

        log.info("Processing tool result for session {} — tool: {}", sessionId, toolName);

        // Record BEFORE decide() so PolicyCheckTool sees this tool as completed
        // when the LLM calls checkPolicy() during the orchestrator's reasoning loop.
        // Include the inputs from the previous response so the policy checker has full context.
        var toolInputs = existing.lastResponse() != null && existing.lastResponse().toolInput() != null
                ? existing.lastResponse().toolInput()
                : Map.<String, Object>of();
        ToolExecutionHistory.getInstance().recordSuccess(sessionId, toolName, toolInputs, result);

        var toolResultMessage = "Tool %s executed. Result: %s".formatted(toolName, result.toString());
        var response = decideWithRetry(existing.orchestrator(), toolResultMessage, sessionId);
        response = enforcePolicyCheck(response, existing.orchestrator(), existing.policyCheckTool(), existing.policyChunks(), sessionId);

        sessions.put(sessionId, new SessionState(
                sessionId,
                existing.goal(),
                existing.policyChunks(),
                existing.orchestrator(),
                existing.memory(),
                response,
                existing.systemPromptText(),
                existing.policyCheckerSystemPrompt(),
                existing.policyCheckTool()));

        log.info("Session {} advanced. Agent decided: {}", sessionId, response.state());
        return response;
    }

    /**
     * Returns the current state of a session, or {@code null} if the session does not exist.
     */
    public SessionState getSessionState(String sessionId) {
        return sessions.get(sessionId);
    }

    // ---------------------------------------------------------------------------
    // Decision mapping
    // ---------------------------------------------------------------------------

    private static final int MAX_DECIDE_ATTEMPTS = 3;

    /**
     * Calls {@link SessionOrchestrator#decide(String)} with up to {@value MAX_DECIDE_ATTEMPTS}
     * attempts. Retries on any exception (typically malformed JSON from the LLM).
     * Falls back to UNABLE only if all attempts fail.
     */
    private AgentResponse decideWithRetry(SessionOrchestrator orchestrator, String input, String sessionId) {
        Exception lastException = null;
        for (int attempt = 1; attempt <= MAX_DECIDE_ATTEMPTS; attempt++) {
            try {
                var decision = orchestrator.decide(input);
                return toAgentResponse(decision, sessionId);
            } catch (Exception e) {
                lastException = e;
                log.warn("Agent decide attempt {}/{} failed for session {}: {}",
                        attempt, MAX_DECIDE_ATTEMPTS, sessionId, e.getMessage());
            }
        }
        log.error("All {} decide attempts failed for session {}", MAX_DECIDE_ATTEMPTS, sessionId, lastException);
        return new AgentResponse(AgentStateType.UNABLE, null, null,
                "Agent failed to produce a valid response after retries. Please try again.", sessionId);
    }

    private AgentResponse toAgentResponse(SessionDecision decision, String sessionId) {

        var stateStr = decision.state() != null ? decision.state().toUpperCase() : "UNABLE";
        AgentStateType state;
        try {
            state = AgentStateType.valueOf(stateStr);
        } catch (IllegalArgumentException e) {
            log.warn("Unrecognized state '{}', defaulting to UNABLE", stateStr);
            state = AgentStateType.UNABLE;
        }

        if (state == AgentStateType.EXECUTE) {
            if (decision.toolName() == null || decision.toolName().isBlank()) {
                log.warn("EXECUTE with no tool for session {}", sessionId);
                return new AgentResponse(AgentStateType.UNABLE, null, null,
                        "Agent returned EXECUTE but no tool was specified.", sessionId);
            }

            var tool = OnboardingTools.getInstance().getTool(decision.toolName());
            if (tool == null) {
                log.warn("Agent referenced unknown tool '{}' for session {}", decision.toolName(), sessionId);
                return new AgentResponse(AgentStateType.UNABLE, null, null,
                        "Agent referenced unknown tool: " + decision.toolName(), sessionId);
            }

            var toolInput = parseToolInputJson(decision.toolInputJson(), sessionId);
            return new AgentResponse(state, tool, toolInput, decision.message(), sessionId);
        }

        return new AgentResponse(state, null, null, decision.message(), sessionId);
    }

    /**
     * Parses a JSON object string into a {@code Map<String, Object>}.
     * Falls back to an empty map if the string is null, blank, or malformed.
     */
    private Map<String, Object> parseToolInputJson(String toolInputJson, String sessionId) {

        if (toolInputJson == null || toolInputJson.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(toolInputJson, MAP_TYPE);
            return Map.copyOf(parsed);
        } catch (Exception e) {
            log.warn("Failed to parse toolInputJson for session {}: '{}'. Defaulting to empty map.",
                    sessionId, toolInputJson, e);
            return Map.of();
        }
    }

    // ---------------------------------------------------------------------------
    // Service-layer policy enforcement
    // ---------------------------------------------------------------------------

    /**
     * Structural policy enforcement gate — called after every agent decision.
     *
     * <p>If the agent returns EXECUTE for a non-helper onboarding tool and policies are active,
     * this method calls {@link PolicyCheckTool#checkPolicy} directly in Java to guarantee the
     * policy is always evaluated — independent of the LLM's reasoning.
     *
     * <p>If the policy checker rejects the tool, the rejection is fed back into the agent's
     * conversation so it can adjust (e.g., execute a prerequisite tool first).
     */
    private static final int MAX_POLICY_RETRIES = 5;

    private AgentResponse enforcePolicyCheck(
            AgentResponse response,
            SessionOrchestrator orchestrator,
            PolicyCheckTool policyCheckTool,
            List<PolicyChunk> policyChunks,
            String sessionId) {

        if (policyChunks.isEmpty()) {
            return response;
        }

        for (int attempt = 0; attempt < MAX_POLICY_RETRIES; attempt++) {

            if (response.state() != AgentStateType.EXECUTE) {
                return response;
            }

            var toolName = response.tool() != null ? response.tool().name() : null;
            if (toolName == null) {
                return response;
            }

            if ("ask_clarification".equals(toolName) || "inform_user".equals(toolName)) {
                return response;
            }

            var tool = OnboardingTools.getInstance().getTool(toolName);
            var toolPurpose = tool != null ? tool.description() : toolName;
            var toolInputsJson = "{}";
            try {
                toolInputsJson = objectMapper.writeValueAsString(response.toolInput());
            } catch (Exception e) {
                log.warn("Could not serialize tool inputs for policy check: {}", e.getMessage());
            }

            log.info("Policy gate: checking tool={} for session={} (attempt {})", toolName, sessionId, attempt + 1);
            var verdict = policyCheckTool.checkPolicy(toolName, toolPurpose, toolInputsJson);

            if (!verdict.startsWith("REJECTED")) {
                log.info("Policy gate ALLOWED tool={} for session={}", toolName, sessionId);
                return response;
            }

            log.info("Policy gate REJECTED tool={} for session={}: {}", toolName, sessionId, verdict);

            var reason = verdict.startsWith("REJECTED: ") ? verdict.substring(10) : verdict;
            var rejectionMessage = "Tool %s was blocked by policy: %s. Pick a different tool that addresses this requirement first, or return UNABLE if no alternative exists."
                    .formatted(toolName, reason);
            response = decideWithRetry(orchestrator, rejectionMessage, sessionId);
        }

        log.warn("Policy gate exhausted {} retries for session={}", MAX_POLICY_RETRIES, sessionId);
        return response;
    }

    // ---------------------------------------------------------------------------
    // Session state record
    // ---------------------------------------------------------------------------

    public record SessionState(
            String sessionId,
            String goal,
            List<PolicyChunk> policyChunks,
            SessionOrchestrator orchestrator,
            ChatMemory memory,
            AgentResponse lastResponse,
            String systemPromptText,
            String policyCheckerSystemPrompt,
            PolicyCheckTool policyCheckTool) {

        /**
         * Returns the full chat history from the underlying {@link ChatMemory}.
         * The first message is always the system message; callers subtract 1 to get
         * the number of user/assistant turns.
         */
        public List<ChatMessage> chatHistory() {
            return memory.messages();
        }
    }
}
