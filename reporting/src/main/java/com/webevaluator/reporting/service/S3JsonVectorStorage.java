package com.webevaluator.reporting.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.webevaluator.core.storage.VectorRecord;
import com.webevaluator.core.storage.VectorStorageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class S3JsonVectorStorage implements VectorStorageRepository {

    private final S3Client s3Client;
    private final ObjectMapper objectMapper;

    @Value("${s3.bucket}")
    private String bucket;

    @Override
    public List<VectorRecord> loadAll(UUID userId, String modelSlug) {
        String key = buildKey(userId, modelSlug);
        try {
            GetObjectRequest req = GetObjectRequest.builder().bucket(bucket).key(key).build();
            byte[] bytes = s3Client.getObjectAsBytes(req).asByteArray();
            VectorRecord[] arr = objectMapper.readValue(bytes, VectorRecord[].class);
            return Arrays.asList(arr);
        } catch (NoSuchKeyException e) {
            return List.of();
        } catch (Exception e) {
            log.warn("Failed to load vectors from S3 key {}: {}", key, e.getMessage());
            return List.of();
        }
    }

    @Override
    public void saveAll(UUID userId, String modelSlug, List<VectorRecord> records) {
        String key = buildKey(userId, modelSlug);
        try {
            byte[] bytes = objectMapper.writeValueAsBytes(records);
            PutObjectRequest req = PutObjectRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .contentType("application/json")
                    .build();
            s3Client.putObject(req, RequestBody.fromBytes(bytes));
        } catch (Exception e) {
            throw new RuntimeException("Failed to save vectors to S3 key " + key, e);
        }
    }

    @Override
    public void deleteAll(UUID userId, String modelSlug) {
        String key = buildKey(userId, modelSlug);
        try {
            s3Client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build());
        } catch (Exception e) {
            log.warn("Failed to delete vectors at {}: {}", key, e.getMessage());
        }
    }

    private String buildKey(UUID userId, String modelSlug) {
        return userId + "/vectors/" + modelSlug + "/vectors.json";
    }
}