ALTER TABLE public.ai_provider_config
DROP
COLUMN IF EXISTS api_key_nonce;

-- 可选：如果希望无 API Key 的 Provider（如 ollama）直接存 NULL 而不是 ""
ALTER TABLE public.ai_provider_config
    ALTER COLUMN api_key_ciphertext DROP NOT NULL;