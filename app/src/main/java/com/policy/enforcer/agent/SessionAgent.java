package com.policy.enforcer.agent;

import com.policy.enforcer.model.PolicyChunk;
import com.policy.enforcer.model.SessionDecision;
import com.policy.enforcer.tools.OnboardingTools;
import com.policy.enforcer.tools.PolicyCheckTool;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.service.AiServices;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/**
 * Factory for per-session {@link SessionOrchestrator} instances.
 *
 * <p>The orchestrator is built via LangChain4j {@link AiServices} with:
 * <ul>
 *   <li>A {@link ChatMemory} that persists the full conversation across tool-result turns.</li>
 *   <li>A system prompt that describes available onboarding tools and policy enforcement rules.</li>
 *   <li>A {@link PolicyCheckTool} registered as a tool so the model can call it before
 *       deciding to execute any onboarding tool.</li>
 * </ul>
 *
 * <p>Thread-safety: {@link SessionAgent} is effectively stateless after construction —
 * the shared {@link OpenAiChatModel} is thread-safe; per-session state lives in the
 * {@link ChatMemory} supplied by the caller.
 */
public class SessionAgent {

    private static final Logger log = LoggerFactory.getLogger(SessionAgent.class);

    // ---------------------------------------------------------------------------
    // Nested service interface used by AiServices
    // ---------------------------------------------------------------------------

    /**
     * LangChain4j AiServices interface that maps a plain-text user input to a
     * structured {@link SessionDecision} using the model's JSON-mode / structured output.
     */
    public interface SessionOrchestrator {

        SessionDecision decide(String input);
    }

    /**
     * Bundles a fully-wired {@link SessionOrchestrator} with the raw system prompt
     * text of its inner {@link PolicyCheckTool} sub-agent so both prompts can be
     * surfaced in the UI without a second API call.
     *
     * @param orchestrator        the ready-to-use orchestrator for this session
     * @param policyCheckerPrompt the raw system prompt sent to the policy-checker LLM
     */
    public record OrchestratorBundle(SessionOrchestrator orchestrator, String policyCheckerPrompt, PolicyCheckTool policyCheckTool) {

    }

    // ---------------------------------------------------------------------------
    // State
    // ---------------------------------------------------------------------------

    // Used by the session orchestrator — has tools, so parallelToolCalls is valid here.
    private final OpenAiChatModel orchestratorModel;

    // Used by the policy checker sub-agent — no tools, so parallelToolCalls must NOT be set.
    private final OpenAiChatModel checkerModel;

    // ---------------------------------------------------------------------------
    // Construction
    // ---------------------------------------------------------------------------

    public SessionAgent() {

        this.orchestratorModel = OpenAiChatModel.builder()
                .apiKey(System.getenv("OPENAI_API_KEY"))
                .modelName("gpt-4o")
                .temperature(0.2)
                .maxTokens(4096)
                .build();

        this.checkerModel = OpenAiChatModel.builder()
                .apiKey(System.getenv("OPENAI_API_KEY"))
                .modelName("gpt-4o")
                .temperature(0.1)
                .build();
    }

    // ---------------------------------------------------------------------------
    // Public API
    // ---------------------------------------------------------------------------

    /**
     * Builds a fully-configured {@link SessionOrchestrator} for a single session and
     * returns it together with the policy-checker sub-agent's raw system prompt so the
     * UI can display both prompts without an extra round-trip.
     *
     * <p>The orchestrator wraps the shared model with the provided {@code memory} so that
     * every call to {@link SessionOrchestrator#decide(String)} continues the same
     * conversation. The {@link PolicyCheckTool} is registered as an AiServices tool so
     * that the model can invoke it during its reasoning chain.
     *
     * @param memory       per-session chat memory (caller controls its capacity)
     * @param policyChunks active policy constraints to enforce in this session
     * @return an {@link OrchestratorBundle} containing the orchestrator and the
     *         policy-checker system prompt text
     */
    public OrchestratorBundle buildOrchestrator(String sessionId, ChatMemory memory, List<PolicyChunk> policyChunks) {

        var policyCheckTool = new PolicyCheckTool(sessionId, policyChunks, checkerModel);
        var orchestrator = AiServices.builder(SessionOrchestrator.class)
                .chatLanguageModel(orchestratorModel)
                .chatMemory(memory)
                .systemMessageProvider(id -> buildSystemPrompt(policyChunks))
                .build();
        return new OrchestratorBundle(orchestrator, policyCheckTool.getCheckerSystemPrompt(), policyCheckTool);
    }

    /**
     * Builds the system prompt text for the orchestrator.
     *
     * <p>This method is also called by {@link com.policy.enforcer.service.SessionService}
     * to capture the raw prompt text for the UI's "View Full Prompt" feature.
     *
     * @param policyChunks the active policy constraints
     * @return the fully-formed system prompt string
     */
    public String buildSystemPrompt(List<PolicyChunk> policyChunks) {

        var businessTools = buildBusinessToolsJson();
        var helperTools = buildHelperToolsJson();

        return """
                You are an employee onboarding orchestrator. Complete the onboarding workflow for the given goal.
                You work one tool at a time. If you need information to run a tool, ask the user using ask_clarification. Never give up because of missing information — always ask.

                ---

                ## Business Tools
                These are the onboarding tools you execute to complete the workflow. Each tool has required input parameters that MUST have real values before execution.

                %s

                ---

                ## Helper Tools
                Use these to interact with the user. They are NOT onboarding steps.

                %s

                ---

                ## How Each Turn Works

                Step 1: Pick ONE business tool that is the logical next step toward the goal. Commit to this single tool for this turn.

                Step 2: Look at ONLY the inputParameters of the tool you picked. Ignore every other tool's parameters.
                For each parameter, check: did the user or a previous tool result provide this exact value?
                An empty string, blank, or no value is NOT a valid value.

                Step 3:
                - If any parameter of your chosen tool has no value → use ask_clarification to ask ONLY about those specific parameters. Do NOT mention parameters from other tools.
                - If every parameter has a real non-empty value → execute the business tool.

                ---

                ## Rules
                - ONE business tool per turn.
                - NEVER make up input values. No defaults, no guesses, no placeholders. Every value must come from the goal text, a user answer, or a previous tool result.
                - Missing information is NEVER a reason to return UNABLE. Use ask_clarification instead.
                - Return UNABLE only when no business tool can fulfill the goal.
                - Return COMPLETE only after ALL business tools have been executed and their results confirmed in conversation history. If any business tool was not executed, pick it next.
                - Do not re-ask questions the user already answered.

                ---

                ## Response Format
                Respond with ONLY a raw JSON object. No markdown, no labels.

                Execute a business tool: {"state":"EXECUTE","toolName":"<business_tool>","toolInputJson":"{\"<param>\":\"<value>\"}","message":"<what you are doing>"}
                Ask user for missing info: {"state":"EXECUTE","toolName":"ask_clarification","toolInputJson":"{\"question\":\"<question about missing values>\"}","message":"<why you are asking>"}
                Inform user: {"state":"EXECUTE","toolName":"inform_user","toolInputJson":"{\"message\":\"<message>\"}","message":"<why you are informing>"}
                All done: {"state":"COMPLETE","toolName":null,"toolInputJson":null,"message":"<summary>"}
                Cannot proceed: {"state":"UNABLE","toolName":null,"toolInputJson":null,"message":"Cannot proceed: <reason>"}
                """.formatted(businessTools, helperTools);
    }

    // ---------------------------------------------------------------------------
    // Private helpers
    // ---------------------------------------------------------------------------

    private static final java.util.Set<String> HELPER_TOOLS = java.util.Set.of("ask_clarification", "inform_user");

    private String buildBusinessToolsJson() {

        var tools = OnboardingTools.getInstance().getToolList();
        var sb = new StringBuilder();
        for (var tool : tools) {
            if (HELPER_TOOLS.contains(tool.name())) continue;
            sb.append(formatToolAsJson(tool)).append("\n\n");
        }
        return sb.toString().stripTrailing();
    }

    private String buildHelperToolsJson() {

        var tools = OnboardingTools.getInstance().getToolList();
        var sb = new StringBuilder();
        for (var tool : tools) {
            if (!HELPER_TOOLS.contains(tool.name())) continue;
            sb.append(formatToolAsJson(tool)).append("\n\n");
        }
        return sb.toString().stripTrailing();
    }

    private String formatToolAsJson(com.policy.enforcer.model.ToolDefinition tool) {

        var sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"name\": \"").append(tool.name()).append("\",\n");
        sb.append("  \"purpose\": \"").append(tool.description()).append("\",\n");
        sb.append("  \"inputParameters\": {\n");

        var params = tool.inputSchema().entrySet().iterator();
        while (params.hasNext()) {
            var entry = params.next();
            sb.append("    \"").append(entry.getKey()).append("\": \"").append(entry.getValue()).append("\"");
            if (params.hasNext()) sb.append(",");
            sb.append("\n");
        }

        sb.append("  }\n");
        sb.append("}");
        return sb.toString();
    }
}
