CREATE TABLE ai_models (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    slug VARCHAR(100) NOT NULL,
    name VARCHAR(255) NOT NULL,
    base_url VARCHAR(500) NOT NULL,
    model_name VARCHAR(255) NOT NULL,
    dimension INTEGER NOT NULL,
    requires_prefix BOOLEAN NOT NULL DEFAULT FALSE,
    api_key VARCHAR(500) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_ai_models_owner_slug UNIQUE (owner_id, slug)
);

CREATE TABLE user_active_ai_model (
    user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    model_id UUID REFERENCES ai_models(id) ON DELETE SET NULL
);
