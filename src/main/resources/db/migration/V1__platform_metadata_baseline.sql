-- Domain-neutral baseline only. Employee, attendance and biometric tables are out of scope.
CREATE TABLE platform_metadata (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    metadata_key VARCHAR(100) NOT NULL,
    metadata_value TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_platform_metadata_key UNIQUE (metadata_key),
    CONSTRAINT ck_platform_metadata_key_not_blank CHECK (length(trim(metadata_key)) > 0)
);

COMMENT ON TABLE platform_metadata IS
    'Domain-neutral platform metadata; contains no employee, attendance or biometric records.';
