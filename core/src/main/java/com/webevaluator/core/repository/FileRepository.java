package com.webevaluator.core.repository;

import com.webevaluator.core.domain.FileMeta;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface FileRepository extends JpaRepository<FileMeta, UUID> {
    void deleteByUser_IdAndFileTypeAndModelSlug(UUID userId, String fileType, String modelSlug);
    List<FileMeta> findByUser_IdAndFileType(UUID userId, String fileType);
}