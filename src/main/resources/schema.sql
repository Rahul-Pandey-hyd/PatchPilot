CREATE TABLE IF NOT EXISTS documents (
    id VARCHAR(500) PRIMARY KEY,
    kind VARCHAR(30) NOT NULL,
    payload CLOB NOT NULL,
    updated_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS documents_kind_idx ON documents(kind, updated_at);
