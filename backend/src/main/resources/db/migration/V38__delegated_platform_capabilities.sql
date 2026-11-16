INSERT INTO roles(id,name) SELECT gen_random_uuid(),'PLATFORM_ADMIN' WHERE NOT EXISTS(SELECT 1 FROM roles WHERE name='PLATFORM_ADMIN');
INSERT INTO roles(id,name) SELECT gen_random_uuid(),'TENANT_ADMIN' WHERE NOT EXISTS(SELECT 1 FROM roles WHERE name='TENANT_ADMIN');
CREATE TABLE platform_admin_grants (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    capability VARCHAR(64) NOT NULL,
    organisation_id UUID REFERENCES organisations(id),
    platform_wide BOOLEAN NOT NULL DEFAULT false,
    granted_by UUID NOT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT platform_grant_explicit_scope CHECK((platform_wide AND organisation_id IS NULL) OR (NOT platform_wide AND organisation_id IS NOT NULL))
);
CREATE UNIQUE INDEX idx_platform_grant_account ON platform_admin_grants(user_id,capability,organisation_id) WHERE NOT platform_wide;
CREATE UNIQUE INDEX idx_platform_grant_global ON platform_admin_grants(user_id,capability) WHERE platform_wide;
