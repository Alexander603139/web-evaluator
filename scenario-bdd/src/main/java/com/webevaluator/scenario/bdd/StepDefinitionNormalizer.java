package com.webevaluator.scenario.bdd;

import java.util.regex.Pattern;

public final class StepDefinitionNormalizer {

    private static final Pattern QUOTED =
            Pattern.compile("\"[^\"]*\"|\u00AB[^\u00BB]*\u00BB");
    private static final Pattern PARENS =
            Pattern.compile("\\([^)]*\\)");
    private static final Pattern PLACEHOLDER =
            Pattern.compile("<[^<>]+>");
    private static final Pattern NUMBER =
            Pattern.compile("\\b\\d+\\b");
    private static final Pattern WHITESPACE =
            Pattern.compile("\\s+");

    private StepDefinitionNormalizer() {}

    public static String normalize(String phrase) {
        if (phrase == null) return "";
        String s = phrase.trim().toLowerCase();
        s = PLACEHOLDER.matcher(s).replaceAll("<ph>");
        s = QUOTED.matcher(s).replaceAll("<str>");
        s = PARENS.matcher(s).replaceAll("<arg>");
        s = NUMBER.matcher(s).replaceAll("<num>");
        s = WHITESPACE.matcher(s).replaceAll(" ").trim();
        return s;
    }
}