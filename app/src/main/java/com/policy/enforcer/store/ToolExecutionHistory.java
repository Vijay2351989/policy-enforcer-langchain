package com.policy.enforcer.store;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Singleton in-memory store tracking successfully executed onboarding tools,
 * their inputs, and their results per session.
 *
 * <p>Used by {@link com.policy.enforcer.tools.PolicyCheckTool} to provide the
 * policy-checker sub-agent with context about which tools have already run and
 * what they returned, enabling correct evaluation of sequence-based and
 * result-dependent policy constraints.
 */
public class ToolExecutionHistory {

    private static final Logger log = LoggerFactory.getLogger(ToolExecutionHistory.class);

    private static final ToolExecutionHistory INSTANCE = new ToolExecutionHistory();

    /**
     * Captures both the inputs passed to a tool and the result it returned.
     */
    public record ToolExecution(Map<String, Object> inputs, Map<String, Object> result) {

    }

    // sessionId → (toolName → execution), insertion-ordered
    private final ConcurrentHashMap<String, LinkedHashMap<String, ToolExecution>> history =
            new ConcurrentHashMap<>();

    private ToolExecutionHistory() {
    }

    public static ToolExecutionHistory getInstance() {
        return INSTANCE;
    }

    /**
     * Records a successfully executed tool with its inputs and result for the given session.
     */
    public void recordSuccess(String sessionId, String toolName,
                              Map<String, Object> inputs, Map<String, Object> result) {
        history.computeIfAbsent(sessionId, k -> new LinkedHashMap<>())
               .put(toolName, new ToolExecution(inputs, result));
        log.debug("Recorded tool '{}' with inputs and result for session {}", toolName, sessionId);
    }

    /**
     * Returns an immutable ordered snapshot of completed tools with their inputs and results.
     */
    public Map<String, ToolExecution> getCompleted(String sessionId) {
        var map = history.get(sessionId);
        if (map == null) {
            return Map.of();
        }
        synchronized (map) {
            return new LinkedHashMap<>(map);
        }
    }

    /**
     * Clears the execution history for the given session.
     */
    public void clear(String sessionId) {
        history.remove(sessionId);
        log.debug("Cleared tool execution history for session {}", sessionId);
    }
}
