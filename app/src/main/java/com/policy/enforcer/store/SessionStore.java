package com.policy.enforcer.store;

import com.policy.enforcer.model.PolicyBrief;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe singleton store for confirmed policy briefs per session.
 * Used by the Enforcer module to share confirmed context with the Session module.
 */
public class SessionStore {

    private static final SessionStore INSTANCE = new SessionStore();
    private final Map<String, List<PolicyBrief>> confirmedPolicies = new ConcurrentHashMap<>();

    private SessionStore() {
    }

    public static SessionStore getInstance() {
        return INSTANCE;
    }

    public void storeConfirmedPolicies(String sessionId, List<PolicyBrief> briefs) {
        confirmedPolicies.put(sessionId, briefs);
    }

    public List<PolicyBrief> getConfirmedPolicies(String sessionId) {
        return confirmedPolicies.getOrDefault(sessionId, List.of());
    }
}
