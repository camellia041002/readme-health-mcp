CREATE TABLE IF NOT EXISTS phone_alarm_receipts (
    command_id TEXT PRIMARY KEY REFERENCES phone_alarms(command_id) ON DELETE CASCADE,
    receipt_at INTEGER NOT NULL
);
