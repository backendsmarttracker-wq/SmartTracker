CREATE TABLE licence_operations (
  id uuid PRIMARY KEY,
  actor_id uuid NOT NULL REFERENCES users(id),
  request_key uuid NOT NULL,
  fingerprint varchar(64) NOT NULL,
  response_json text,
  created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT uq_licence_operation_actor_key UNIQUE(actor_id,request_key)
);
CREATE INDEX idx_licence_operations_created ON licence_operations(created_at);
