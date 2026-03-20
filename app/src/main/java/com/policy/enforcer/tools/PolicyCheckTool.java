package com.policy.enforcer.tools;

import com.policy.enforcer.model.PolicyChunk;
import com.policy.enforcer.store.PolicyCheckHistory;
import com.policy.enforcer.store.ToolExecutionHistory;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.service.AiServices;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;

/**
 * LangChain4j {@code @Tool} that acts as the policy enforcement sub-agent.
 *
 * <p>When registered with {@link AiServices}, the session orchestrator calls
 * {@link #checkPolicy(String, String)} before deciding to execute any onboarding
 * tool. Internally it builds its own {@code AiServices}-backed {@link PolicyChecker}
 * that is prompted with all active policy chunks and asked to render a binary
 * allow/reject verdict.
 *
 * <p>Thread-safety: {@link PolicyChecker} is created once at construction time and
 * is safe for concurrent use — LangChain4j service proxies are stateless by default.
 */
public class PolicyCheckTool {

    private static final Logger log = LoggerFactory.getLogger(PolicyCheckTool.class);

    // ---------------------------------------------------------------------------
    // Inner policy-checker service interface and structured verdict type
    // ---------------------------------------------------------------------------

    interface PolicyChecker {

        PolicyVerdict verify(String query);
    }

    record PolicyVerdict(boolean allowed, String reason) {
    }

    // ---------------------------------------------------------------------------
    // State
    // ---------------------------------------------------------------------------

    private final String sessionId;
    private final PolicyChecker checker;
    private final List<PolicyChunk> policyChunks;

    // ---------------------------------------------------------------------------
    // Construction
    // ---------------------------------------------------------------------------

    /**
     * Builds a {@link PolicyChecker} sub-agent primed with {@code policyChunks}.
     * The sub-agent uses structured output to return a {@link PolicyVerdict} record.
     *
     * @param policyChunks the active policy constraints for this session
     * @param model        the shared {@link OpenAiChatModel} instance
     */
    public PolicyCheckTool(String sessionId, List<PolicyChunk> policyChunks, OpenAiChatModel model) {

        this.sessionId = sessionId;
        this.policyChunks = policyChunks;
        this.checker = AiServices.builder(PolicyChecker.class)
                .chatLanguageModel(model)
                .systemMessageProvider(id -> buildCheckerSystemPrompt(policyChunks))
                .build();
    }

    // ---------------------------------------------------------------------------
    // Public prompt accessor
    // ---------------------------------------------------------------------------

    /**
     * Returns the system prompt text sent to the inner policy-checker sub-agent.
     * Called by {@link com.policy.enforcer.agent.SessionAgent} so the UI can display
     * both system prompts side-by-side when a session starts.
     *
     * @return the policy-checker system prompt string
     */
    public String getCheckerSystemPrompt() {

        return buildCheckerSystemPrompt(this.policyChunks);
    }

    // ---------------------------------------------------------------------------
    // Tool method exposed to the session orchestrator
    // ---------------------------------------------------------------------------

    /**
     * Checks whether a proposed onboarding tool execution is permitted by the active
     * policy constraints.
     *
     * <p>Returns {@code "ALLOWED"} when no policy blocks the execution, or
     * {@code "REJECTED: <reason>"} when a policy constraint prohibits it.
     *
     * @param toolName   the name of the onboarding tool to be executed
     * @param toolInputs tool input parameters as a JSON string
     * @return a human-readable verdict string, either {@code "ALLOWED"} or
     *         {@code "REJECTED: <reason>"}
     */
    @Tool("Check whether an onboarding tool execution is permitted by the active policy constraints. " +
          "ALWAYS call this before returning an EXECUTE decision for any onboarding tool.")
    public String checkPolicy(
            @P("name of the onboarding tool to be executed") String toolName,
            @P("description of what this tool does and its purpose in the onboarding workflow") String toolPurpose,
            @P("tool input parameters as a JSON string") String toolInputs) {

        // Helper tools are never subject to policy checks.
        if ("ask_clarification".equals(toolName) || "inform_user".equals(toolName)) {
            log.info("Helper tool — skipping policy check for tool={}", toolName);
            PolicyCheckHistory.getInstance().record(sessionId, toolName, "[helper tool — no policy check]", "ALLOWED");
            return "ALLOWED";
        }

        // No policies active — skip LLM call entirely to avoid the model reasoning
        // from its own built-in knowledge instead of policy constraints.
        if (policyChunks.isEmpty()) {
            log.info("No policies active — auto-allowing tool={}", toolName);
            PolicyCheckHistory.getInstance().record(sessionId, toolName, "[no policies]", "ALLOWED");
            return "ALLOWED";
        }

        var completed = ToolExecutionHistory.getInstance().getCompleted(sessionId);
        var completedContext = buildCompletedContext(completed);

        log.info("Policy check: tool={}, completedTools={}", toolName, completed.keySet());

        var query = "Tool: " + toolName +
                    "\nPurpose: " + toolPurpose +
                    "\nInputs: " + toolInputs +
                    "\nAlready executed tools and their results:\n" + completedContext;
        var verdict = checker.verify(query);
        var result = verdict.allowed() ? "ALLOWED" : "REJECTED: " + verdict.reason();

        PolicyCheckHistory.getInstance().record(sessionId, toolName, query, result);

        log.info("Policy check result for tool={}: {}", toolName, result);
        return result;
    }

    private String buildCompletedContext(Map<String, ToolExecutionHistory.ToolExecution> completed) {
        if (completed.isEmpty()) {
            return "none";
        }
        var sb = new StringBuilder();
        completed.forEach((tool, execution) ->
            sb.append("- ").append(tool)
              .append(": inputs=").append(execution.inputs())
              .append(", result=").append(execution.result())
              .append("\n")
        );
        return sb.toString().stripTrailing();
    }

    // ---------------------------------------------------------------------------
    // System prompt construction for the inner checker sub-agent
    // ---------------------------------------------------------------------------

    private String buildCheckerSystemPrompt(List<PolicyChunk> policyChunks) {

        if (policyChunks.isEmpty()) {
            return "No policy constraints are active. All tool executions are ALLOWED.";
        }

        var sb = new StringBuilder();
        sb.append("You are a policy compliance checker for an employee onboarding system.\n");
        sb.append("Your ONLY job is to determine whether a specific tool execution is allowed ")
          .append("given the active policy constraints.\n\n");
        sb.append("## Active Policy Constraints\n");

        for (int i = 0; i < policyChunks.size(); i++) {
            var chunk = policyChunks.get(i);
            sb.append(i + 1).append(". [").append(chunk.source()).append("]\n");
            sb.append(chunk.content()).append("\n\n");
        }

        sb.append("## Instructions\n");
        sb.append("- Categorise your confidence as one of: CLEAR_ALLOW, CLEAR_REJECT, or UNCERTAIN.\n");
        sb.append("- CLEAR_ALLOW: the tool execution obviously does not violate any constraint → allowed=true.\n");
        sb.append("- CLEAR_REJECT: the tool execution obviously and explicitly violates a constraint → allowed=false.\n");
        sb.append("- UNCERTAIN: the policy constraint is ambiguous, the inputs are insufficient to confirm a violation,\n");
        sb.append("  or the constraint may or may not apply to this specific case → allowed=true (benefit of the doubt).\n");
        sb.append("- Only reject based on explicit policy text above. Do NOT invent restrictions.\n");
        sb.append("- If no constraint mentions this tool, respond allowed=true.\n");
        sb.append("- The query includes a 'Purpose' field describing what the tool actually does. ");
        sb.append("Use this to judge whether a policy constraint genuinely applies to this tool's action. ");
        sb.append("A policy that restricts a downstream outcome (e.g. granting access, provisioning hardware) ");
        sb.append("should NOT be applied to a tool whose purpose is to verify or establish compliance with that same requirement. ");
        sb.append("Match the policy's intent against the tool's actual purpose before rejecting.\n");
        sb.append("- The query includes 'Already executed tools and their results'. ");
        sb.append("Use this to evaluate sequence-based constraints — ");
        sb.append("if required prerequisite tools are listed as completed, treat the sequence requirement as satisfied.\n");
        return sb.toString();
    }
}
