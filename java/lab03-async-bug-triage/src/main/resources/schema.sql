CREATE TABLE IF NOT EXISTS dispatch_tasks (
    task_id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64),
    payload VARCHAR(255),
    enriched_result VARCHAR(255),
    status VARCHAR(32) NOT NULL
);
