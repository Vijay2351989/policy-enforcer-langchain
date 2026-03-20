package com.policy.enforcer.store;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Singleton in-memory store tracking every policy check call made per session.
 *
 * <p>Each entry records the full prompt sent to the policy-checker sub-agent and
 * the verdict returned, giving the frontend full visibility into each check.
 */
public class PolicyCheckHistory {

    private static final Logger log = LoggerFactory.getLogger(PolicyCheckHistory.class);

    private static final PolicyCheckHistory INSTANCE = new PolicyCheckHistory();

    private final ConcurrentHashMap<String, List<PolicyCheckCall>> history = new ConcurrentHashMap<>();

    private PolicyCheckHistory() {
    }

    public static PolicyCheckHistory getInstance() {
        return INSTANCE;
    }

    /**
     * Records a completed policy check call for the given session.
     */
    public void record(String sessionId, String toolName, String prompt, String verdict) {
        history.computeIfAbsent(sessionId, k -> Collections.synchronizedList(new ArrayList<>()))
               .add(new PolicyCheckCall(toolName, prompt, verdict, Instant.now().toString()));
        log.debug("Recorded policy check call for tool '{}' in session {}", toolName, sessionId);
    }

    /**
     * Returns an immutable snapshot of all policy check calls for the given session.
     */
    public List<PolicyCheckCall> getCalls(String sessionId) {
        var list = history.get(sessionId);
        if (list == null) {
            return List.of();
        }
        synchronized (list) {
            return List.copyOf(list);
        }
    }

    /**
     * Clears policy check history for the given session.
     */
    public void clear(String sessionId) {
        history.remove(sessionId);
        log.debug("Cleared policy check history for session {}", sessionId);
    }

    /**
     * A single policy check invocation.
     *
     * @param toolName  the onboarding tool being checked
     * @param prompt    the full query sent to the policy-checker sub-agent
     * @param verdict   the result: "ALLOWED" or "REJECTED: reason"
     * @param timestamp ISO-8601 timestamp of the call
     */
    public record PolicyCheckCall(String toolName, String prompt, String verdict, String timestamp) {
    }
}
