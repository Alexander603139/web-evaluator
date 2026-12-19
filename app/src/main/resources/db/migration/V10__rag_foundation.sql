-- RAG: сигнатура страницы (структурный слепок) в отчёте
ALTER TABLE reports ADD COLUMN page_signature JSONB;

-- RAG: метаданные файлов в S3 (векторы — в Parquet, не в БД)
CREATE TABLE files (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    file_type VARCHAR(32) NOT NULL,
    model_slug VARCHAR(100),
    s3_path VARCHAR(500) NOT NULL,
    size_bytes BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_files_user_type ON files(user_id, file_type);

-- RAG: статус синхронной переиндексации (блокировка запуска сценария → 409)
CREATE TABLE rag_reindex_status (
    user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    status VARCHAR(16) NOT NULL,
    model_slug VARCHAR(100),
    processed INT NOT NULL DEFAULT 0,
    total INT NOT NULL DEFAULT 0,
    error TEXT,
    started_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at TIMESTAMP WITH TIME ZONE
);