package com.webevaluator.aipipeline.port;

import java.util.Optional;
import java.util.UUID;

public interface JobDataPort {

    Optional<UUID> findUserId(UUID jobId);

    Optional<String> findComment(UUID jobId);

    Optional<String> findRequestParams(UUID jobId);
}
