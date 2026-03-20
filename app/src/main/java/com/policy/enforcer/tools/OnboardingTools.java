package com.policy.enforcer.tools;

import com.policy.enforcer.model.ToolDefinition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Thread-safe singleton registry of all available employee onboarding tools.
 *
 * <p>Each tool is represented as a {@link ToolDefinition} with a name, description,
 * and input schema. The {@link #execute(String, Map)} method returns mock results
 * that simulate realistic onboarding system responses.
 *
 * <p>Thread-safety: All state is immutable after construction; the registry map and
 * tool definitions are never mutated after initialization.
 */
public class OnboardingTools {

    private static final Logger log = LoggerFactory.getLogger(OnboardingTools.class);

    private static final OnboardingTools INSTANCE = new OnboardingTools();

    private final Map<String, ToolDefinition> tools;
    private final Random random = new Random();

    private OnboardingTools() {
        tools = buildToolRegistry();
    }

    public static OnboardingTools getInstance() {
        return INSTANCE;
    }

    /**
     * Returns all registered tool definitions, ordered as they were registered.
     */
    public Map<String, ToolDefinition> getAllTools() {
        return tools;
    }

    /**
     * Returns the tool definition for the given tool name, or null if not found.
     */
    public ToolDefinition getTool(String toolName) {
        return tools.get(toolName);
    }

    /**
     * Returns all tool definitions as a list, suitable for serialization into the agent's system prompt.
     */
    public List<ToolDefinition> getToolList() {
        return List.copyOf(tools.values());
    }

    /**
     * Executes a named tool with the provided inputs and returns mock results.
     *
     * @param toolName the name of the tool to execute
     * @param inputs   the input parameters as a map
     * @return a map representing the mock result from the tool
     * @throws IllegalArgumentException if the tool name is not recognized
     */
    public Map<String, Object> execute(String toolName, Map<String, Object> inputs) {
        log.debug("Executing tool '{}' with inputs: {}", toolName, inputs);

        var result = switch (toolName) {
            case "ask_clarification" -> Map.<String, Object>of("answer", inputs.getOrDefault("answer", ""));
            case "inform_user" -> Map.<String, Object>of("acknowledged", true);
            case "check_security_training" -> executeCheckSecurityTraining(inputs);
            case "check_salary_band" -> executeCheckSalaryBand(inputs);
            case "check_background_verification" -> executeCheckBackgroundVerification(inputs);
            case "request_manager_approval" -> executeRequestManagerApproval(inputs);
            case "create_user_account" -> executeCreateUserAccount(inputs);
            case "assign_role" -> executeAssignRole(inputs);
            case "grant_repo_access" -> executeGrantRepoAccess(inputs);
            case "provision_laptop" -> executeProvisionLaptop(inputs);
            case "add_to_slack" -> executeAddToSlack(inputs);
            case "send_welcome_email" -> executeSendWelcomeEmail(inputs);
            default -> throw new IllegalArgumentException("Unknown tool: " + toolName);
        };

        log.debug("Tool '{}' returned: {}", toolName, result);
        return result;
    }

    // ---------------------------------------------------------------------------
    // Tool implementations
    // ---------------------------------------------------------------------------

    private Map<String, Object> executeCheckSecurityTraining(Map<String, Object> inputs) {
        var result = new HashMap<String, Object>();
        result.put("status", "complete");
        result.put("completedDate", "2026-02-15");
        result.put("score", 92);
        return result;
    }

    private Map<String, Object> executeCheckSalaryBand(Map<String, Object> inputs) {
        var role = String.valueOf(inputs.getOrDefault("role", "")).toLowerCase();
        var proposedSalary = parseNumber(inputs.getOrDefault("proposedSalary", 0));

        record SalaryBand(long min, long max, String label) {
        }

        var band = determineSalaryBand(role);
        var withinBand = proposedSalary >= band.min() && proposedSalary <= band.max();

        var result = new HashMap<String, Object>();
        result.put("withinBand", withinBand);
        result.put("band", band.label());
        result.put("proposedSalary", proposedSalary);
        return result;
    }

    private record SalaryBand(long min, long max, String label) {
    }

    private SalaryBand determineSalaryBand(String role) {
        if (role.contains("junior") || role.contains("associate")) {
            return new SalaryBand(60_000, 90_000, "60k-90k");
        }
        if (role.contains("lead") || role.contains("principal") || role.contains("staff")) {
            return new SalaryBand(130_000, 180_000, "130k-180k");
        }
        // Default: senior
        return new SalaryBand(90_000, 140_000, "90k-140k");
    }

    private double parseNumber(Object value) {
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException e) {
            log.warn("Could not parse salary value '{}', defaulting to 0", value);
            return 0;
        }
    }

    private Map<String, Object> executeCheckBackgroundVerification(Map<String, Object> inputs) {
        var result = new HashMap<String, Object>();
        result.put("status", "cleared");
        result.put("clearedDate", "2026-02-20");
        return result;
    }

    private Map<String, Object> executeRequestManagerApproval(Map<String, Object> inputs) {
        var result = new HashMap<String, Object>();
        result.put("approvalId", "APR-001");
        result.put("status", "approved");
        result.put("approvedBy", "Jane Manager");
        return result;
    }

    private Map<String, Object> executeCreateUserAccount(Map<String, Object> inputs) {
        var employeeId = "EMP-" + String.format("%04d", 1000 + random.nextInt(9000));
        var email = String.valueOf(inputs.getOrDefault("email", "employee@company.com"));

        var result = new HashMap<String, Object>();
        result.put("employeeId", employeeId);
        result.put("accountCreated", true);
        result.put("email", email);
        return result;
    }

    private Map<String, Object> executeAssignRole(Map<String, Object> inputs) {
        var role = String.valueOf(inputs.getOrDefault("role", "employee"));

        var result = new HashMap<String, Object>();
        result.put("rolesAssigned", List.of(role));
        result.put("success", true);
        return result;
    }

    private Map<String, Object> executeGrantRepoAccess(Map<String, Object> inputs) {
        var repos = String.valueOf(inputs.getOrDefault("repos", ""));

        var result = new HashMap<String, Object>();
        result.put("reposGranted", List.of(repos));
        result.put("success", true);
        return result;
    }

    private Map<String, Object> executeProvisionLaptop(Map<String, Object> inputs) {
        var result = new HashMap<String, Object>();
        result.put("requisitionId", "REQ-001");
        result.put("status", "ordered");
        result.put("expectedDelivery", "2026-03-20");
        return result;
    }

    private Map<String, Object> executeAddToSlack(Map<String, Object> inputs) {
        var result = new HashMap<String, Object>();
        result.put("channelsAdded", 3);
        result.put("success", true);
        return result;
    }

    private Map<String, Object> executeSendWelcomeEmail(Map<String, Object> inputs) {
        var startDate = String.valueOf(inputs.getOrDefault("startDate", "2026-03-15"));

        var result = new HashMap<String, Object>();
        result.put("emailSent", true);
        result.put("scheduledFor", startDate);
        return result;
    }

    // ---------------------------------------------------------------------------
    // Tool registry construction
    // ---------------------------------------------------------------------------

    private Map<String, ToolDefinition> buildToolRegistry() {
        var registry = new LinkedHashMap<String, ToolDefinition>();

        register(registry, "ask_clarification",
                "Ask the user a question to collect missing information needed to proceed with onboarding",
                Map.of("question", "string: The question to ask the user"));

        register(registry, "inform_user",
                "Inform the user about an onboarding update, status, or outcome",
                Map.of("message", "string: The message to communicate to the user"));

        register(registry, "check_security_training",
                "Check if employee completed required security training before system access is granted",
                Map.of("employeeId", "string: The ID of the employee to check"));

        register(registry, "check_salary_band",
                "Verify that the proposed salary is within the approved compensation band for the given role",
                Map.of(
                        "role", "string: The job role/title of the employee as provided by the user",
                        "proposedSalary", "number: The proposed annual salary in dollars"));

        register(registry, "check_background_verification",
                "Check the background verification status for an employee",
                Map.of("employeeId", "string: The ID of the employee to check"));

        register(registry, "request_manager_approval",
                "Send an approval request to the designated manager for a specific onboarding action",
                Map.of(
                        "managerId", "string: The ID of the manager to send the approval request to",
                        "requestType", "string: The type of approval being requested",
                        "details", "string: Detailed description of what is being approved"));

        register(registry, "create_user_account",
                "Create a new system account for the incoming employee with their role and department",
                Map.of(
                        "employeeName", "string: Full name of the new employee",
                        "email", "string: Work email address for the new employee",
                        "role", "string: Job role/title for the employee",
                        "department", "string: Department the employee is joining",
                        "salary", "number: Annual salary for the employee"));

        register(registry, "assign_role",
                "Assign a role and permission set to an existing employee account",
                Map.of(
                        "employeeId", "string: The ID of the employee account",
                        "role", "string: The role to assign as provided by the user",
                        "accessLevel", "string: The access level to grant as provided by the user"));

        register(registry, "grant_repo_access",
                "Grant access to one or more code repositories for the employee",
                Map.of(
                        "employeeId", "string: The ID of the employee",
                        "repos", "string: Comma-separated list of repository names to grant access to",
                        "accessLevel", "string: The level of access to grant as provided by the user"));

        register(registry, "provision_laptop",
                "Initiate a laptop provisioning request for the new employee",
                Map.of(
                        "employeeId", "string: The ID of the employee",
                        "laptopSpec", "string: The laptop model and specification as provided by the user",
                        "deliveryAddress", "string: The delivery address for the laptop as provided by the user"));

        register(registry, "add_to_slack",
                "Add the new employee to the Slack workspace and relevant channels",
                Map.of(
                        "employeeId", "string: The ID of the employee",
                        "email", "string: The email address to use for Slack invitation",
                        "channels", "string: Comma-separated list of Slack channels to add the employee to"));

        register(registry, "send_welcome_email",
                "Send a welcome email to the new employee with onboarding information",
                Map.of(
                        "employeeId", "string: The ID of the employee",
                        "email", "string: The employee's email address",
                        "startDate", "string: The employee's start date (ISO format: YYYY-MM-DD)",
                        "managerName", "string: The name of the employee's direct manager"));

        return Map.copyOf(registry);
    }

    private void register(Map<String, ToolDefinition> registry, String name, String description,
            Map<String, Object> inputSchema) {
        registry.put(name, new ToolDefinition(name, description, inputSchema));
    }
}
