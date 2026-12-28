CREATE TABLE IF NOT EXISTS settings (
    id smallint PRIMARY KEY CHECK (id = 1),
    vacancy_seconds integer NOT NULL CHECK (vacancy_seconds BETWEEN 0 AND 3600),
    temperature_c integer NOT NULL CHECK (temperature_c BETWEEN 18 AND 30),
    min_lux integer NOT NULL CHECK (min_lux BETWEEN 50 AND 1000),
    peak_w integer NOT NULL CHECK (peak_w BETWEEN 1000 AND 20000)
);
INSERT INTO settings VALUES (1, 60, 25, 300, 8000) ON CONFLICT DO NOTHING;

CREATE TABLE IF NOT EXISTS manual_control (
    room_id smallint PRIMARY KEY CHECK (room_id BETWEEN 1 AND 10),
    light boolean NOT NULL,
    ac boolean NOT NULL
);

CREATE TABLE IF NOT EXISTS measurement (
    measured_at timestamptz NOT NULL,
    room_id smallint NOT NULL CHECK (room_id BETWEEN 1 AND 10),
    occupied boolean NOT NULL,
    temperature double precision NOT NULL,
    lux double precision NOT NULL CHECK (lux >= 0),
    power_w double precision NOT NULL CHECK (power_w >= 0),
    light boolean NOT NULL,
    ac boolean NOT NULL,
    synthetic boolean NOT NULL DEFAULT false,
    PRIMARY KEY (measured_at, room_id)
);
CREATE INDEX IF NOT EXISTS room_time_idx ON measurement(room_id, measured_at);
