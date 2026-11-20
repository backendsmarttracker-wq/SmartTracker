-- Unprotected super-administrator tier: full platform authority, but cannot manage the protected root owner.
INSERT INTO roles(id,name) SELECT gen_random_uuid(),'PLATFORM_SUPER_ADMIN' WHERE NOT EXISTS(SELECT 1 FROM roles WHERE name='PLATFORM_SUPER_ADMIN');
