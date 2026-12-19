-- Флаг доступа к AI-функциям (по умолчанию выключен; для ADMIN игнорируется)
ALTER TABLE users ADD COLUMN ai_enabled BOOLEAN NOT NULL DEFAULT FALSE;

-- Три слота выбранных моделей (Embedding / LLM / VLM) на пользователя
ALTER TABLE user_active_ai_model ADD COLUMN embedding_model_id UUID REFERENCES ai_models(id) ON DELETE SET NULL;
ALTER TABLE user_active_ai_model ADD COLUMN llm_model_id       UUID REFERENCES ai_models(id) ON DELETE SET NULL;
ALTER TABLE user_active_ai_model ADD COLUMN vlm_model_id       UUID REFERENCES ai_models(id) ON DELETE SET NULL;

-- Переносим старое значение (одна активная модель) во все три слота
UPDATE user_active_ai_model
SET embedding_model_id = model_id,
    llm_model_id = model_id,
    vlm_model_id = model_id
WHERE model_id IS NOT NULL;

ALTER TABLE user_active_ai_model DROP COLUMN model_id;