package com.policy.enforcer.model;

import java.util.Map;

public record AgentResponse(
    AgentStateType state,
    ToolDefinition tool,
    Map<String, Object> toolInput,
    String message,
    String sessionId
) {

}
