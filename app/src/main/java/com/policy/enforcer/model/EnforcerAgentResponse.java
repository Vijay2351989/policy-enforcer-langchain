package com.policy.enforcer.model;

import java.util.List;

public record EnforcerAgentResponse(
        List<String> searchQueries,
        boolean addResults,
        List<String> remove,
        List<String> customAdd,
        String state,
        String message) {

}
