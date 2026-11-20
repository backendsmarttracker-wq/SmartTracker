-- Demo accounts are view-only showcase tenants: every write from their users is refused by the API.
ALTER TABLE organisations ADD COLUMN IF NOT EXISTS demo boolean NOT NULL DEFAULT false;
