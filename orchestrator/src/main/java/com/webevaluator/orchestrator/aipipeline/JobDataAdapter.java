package com.webevaluator.orchestrator.aipipeline;

import com.webevaluator.aipipeline.port.JobDataPort;
import com.webevaluator.core.domain.Job;
import com.webevaluator.core.domain.User;
import com.webevaluator.orchestrator.repository.JobRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class JobDataAdapter implements JobDataPort {

    private final JobRepository jobRepository;

    @Override
    public Optional<UUID> findUserId(UUID jobId) {
        return jobRepository.findById(jobId).map(Job::getUser).map(User::getId);
    }

    @Override
    public Optional<String> findComment(UUID jobId) {
        try {
            return jobRepository.findById(jobId).map(Job::getComment);
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<String> findRequestParams(UUID jobId) {
        return jobRepository.findById(jobId).map(Job::getRequestParams);
    }
}
