package com.webevaluator.ai.gateway.model;

public enum TextKind {
    PASSAGE("passage"),
    QUERY("query");

    private final String prefix;

    TextKind(String prefix) {
        this.prefix = prefix;
    }

    public String prefix() {
        return prefix;
    }
}
