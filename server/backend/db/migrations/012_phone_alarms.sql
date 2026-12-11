CREATE TABLE IF NOT EXISTS phone_alarms (
    command_id TEXT PRIMARY KEY,
    device_id TEXT NOT NULL REFERENCES devices(device_id),
    actor TEXT NOT NULL,
    request_key TEXT NOT NULL,
    label TEXT NOT NULL,
    alarm_at INTEGER NOT NULL,
    created_at INTEGER NOT NULL,
    deliver_until INTEGER NOT NULL,
    state TEXT NOT NULL CHECK (state IN ('pending', 'scheduled', 'failed', 'cancel_pending', 'cancelled')),
    detail TEXT,
    UNIQUE (device_id, actor, request_key)
);

CREATE INDEX IF NOT EXISTS idx_phone_alarms_device_state
  ON phone_alarms (device_id, state, alarm_at);
