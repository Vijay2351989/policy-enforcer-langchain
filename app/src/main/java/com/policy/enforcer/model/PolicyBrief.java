package com.policy.enforcer.model;

public record PolicyBrief(String id, String documentReference, String chunk, double relevanceScore, String summary) {

}
