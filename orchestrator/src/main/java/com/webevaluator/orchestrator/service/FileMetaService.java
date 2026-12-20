package com.webevaluator.orchestrator.service;

import com.webevaluator.core.domain.FileMeta;
import com.webevaluator.core.domain.User;
import com.webevaluator.core.repository.FileRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class FileMetaService {

    private final FileRepository fileRepository;

    @Transactional
    public void replace(UUID userId, String fileType, String modelSlug,
                        String s3Path, long sizeBytes, User user) {
        fileRepository.deleteByUser_IdAndFileTypeAndModelSlug(userId, fileType, modelSlug);
        if (s3Path == null) {
            return;
        }
        fileRepository.save(FileMeta.builder()
                .user(user)
                .fileType(fileType)
                .modelSlug(modelSlug)
                .s3Path(s3Path)
                .sizeBytes(sizeBytes)
                .build());
    }
}