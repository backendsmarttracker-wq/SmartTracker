ALTER TABLE organisations ADD COLUMN IF NOT EXISTS trial_expires_at timestamptz;
ALTER TABLE organisations ADD COLUMN IF NOT EXISTS user_limit integer;
