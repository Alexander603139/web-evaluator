CREATE TABLE step_definitions_registry (
    id UUID PRIMARY KEY,
    user_id UUID REFERENCES users(id) ON DELETE CASCADE,
    normalized_phrase TEXT NOT NULL,
    step_type VARCHAR(16) NOT NULL,
    source VARCHAR(16) NOT NULL,
    definition_ref TEXT NOT NULL,
    confidence NUMERIC(4,3) NOT NULL DEFAULT 1.000,
    prompt_version VARCHAR(64),
    model_id UUID REFERENCES ai_models(id) ON DELETE SET NULL,
    definition_version INT NOT NULL DEFAULT 1,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_used_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT step_definitions_registry_source_chk
        CHECK (source IN ('MANUAL','AI_GENERATED')),
    CONSTRAINT step_definitions_registry_step_type_chk
        CHECK (step_type IN ('Given','When','Then'))
);

CREATE INDEX idx_step_def_registry_lookup
    ON step_definitions_registry (normalized_phrase, step_type, user_id);

-- MANUAL — глобальная запись (user_id IS NULL), уникальна по (phrase, type)
CREATE UNIQUE INDEX uq_step_def_registry_manual_global
    ON step_definitions_registry (normalized_phrase, step_type)
    WHERE source = 'MANUAL' AND user_id IS NULL;

-- AI_GENERATED — per-user, уникальна по полному ключу кэша.
-- COALESCE в индексе — потому что Postgres считает NULL != NULL в UNIQUE.
CREATE UNIQUE INDEX uq_step_def_registry_ai_user
    ON step_definitions_registry (
        user_id,
        normalized_phrase,
        step_type,
        COALESCE(prompt_version, ''),
        COALESCE(model_id, '00000000-0000-0000-0000-000000000000'::uuid),
        definition_version
    )
    WHERE source = 'AI_GENERATED' AND user_id IS NOT NULL;