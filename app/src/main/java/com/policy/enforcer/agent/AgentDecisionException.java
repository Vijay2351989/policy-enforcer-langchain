package com.policy.enforcer.agent;

/**
 * Thrown when the language model returns a response that cannot be parsed into
 * a valid {@link com.policy.enforcer.model.AgentResponse}.
 */
public class AgentDecisionException extends RuntimeException {

    public AgentDecisionException(String message, Throwable cause) {
        super(message, cause);
    }

    public AgentDecisionException(String message) {
        super(message);
    }
}
