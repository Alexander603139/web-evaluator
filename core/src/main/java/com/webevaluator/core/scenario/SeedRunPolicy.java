package com.webevaluator.core.scenario;

import com.webevaluator.core.domain.Job;
import com.webevaluator.core.domain.User;

public interface SeedRunPolicy {
    default void validateSource(Job source, User user) {}
}
