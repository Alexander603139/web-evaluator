CREATE EXTENSION IF NOT EXISTS vector;

ALTER TABLE reports ADD COLUMN page_signature JSONB;

CREATE TABLE job_embeddings (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    job_id UUID NOT NULL REFERENCES jobs(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    model_slug VARCHAR(100) NOT NULL,
    embedding vector NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_job_embeddings_job_model UNIQUE (job_id, model_slug)
);

CREATE INDEX idx_job_embeddings_user_model ON job_embeddings(user_id, model_slug);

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