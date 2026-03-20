package com.policy.enforcer.model;

import java.util.List;

public record EnforcerMessage(
        String sessionId,
        List<PolicyBrief> briefs,
        String message,
        String state,
        EnforcerAgentResponse agentResponse) {

}
