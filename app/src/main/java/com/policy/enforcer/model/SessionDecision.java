package com.policy.enforcer.model;

/**
 * Structured output record returned by the {@code SessionOrchestrator} AiServices interface.
 *
 * <p>LangChain4j's structured-output mechanism serializes the language model's JSON response
 * directly into this record. {@code toolInputJson} carries tool parameters as a raw JSON
 * string rather than a {@code Map<String, Object>} because generic map types are not reliably
 * supported by all structured-output backends. Callers that need the map representation parse
 * it with Jackson.
 *
 * @param state        one of EXECUTE, CLARIFICATION, COMPLETE, or UNABLE
 * @param toolName     name of the onboarding tool to execute (non-null only for EXECUTE)
 * @param toolInputJson tool parameters serialized as a JSON object string (may be null or "{}}")
 * @param message      human-readable explanation of the decision
 */
public record SessionDecision(
        String state,
        String toolName,
        String toolInputJson,
        String message) {
}
