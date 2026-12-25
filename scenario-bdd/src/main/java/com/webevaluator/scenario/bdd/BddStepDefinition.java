package com.webevaluator.scenario.bdd;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class BddStepDefinition {
    private String action;
    private List<String> keywords = new ArrayList<>();
    private List<ArgDefinition> args = new ArrayList<>();
    private String suffix;

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class ArgDefinition {
        public String name;
        public String type;
        public String prefix;
    }
}
