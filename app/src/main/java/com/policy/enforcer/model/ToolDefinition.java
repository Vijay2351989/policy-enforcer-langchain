package com.policy.enforcer.model;

import java.util.Map;

public record ToolDefinition(String name, String description, Map<String, Object> inputSchema) {

}
