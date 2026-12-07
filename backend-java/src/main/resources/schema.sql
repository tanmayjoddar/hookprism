CREATE TABLE IF NOT EXISTS bins (
  id SERIAL PRIMARY KEY,
  bin_path VARCHAR NOT NULL UNIQUE,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  chaos_config VARCHAR DEFAULT '{"enabled": false, "statusCode": 200, "responseBody": "OK", "delayMs": 0, "failureRate": 0, "failureStatusCode": 500}'
);

CREATE TABLE IF NOT EXISTS requests (
  id SERIAL PRIMARY KEY,
  bin_id INT NOT NULL REFERENCES bins(id) ON DELETE CASCADE,
  received_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  http_method VARCHAR NOT NULL,
  http_path VARCHAR NOT NULL,
  headers VARCHAR NOT NULL DEFAULT '{}',
  query_params VARCHAR NOT NULL DEFAULT '{}',
  raw_body TEXT DEFAULT '',
  body VARCHAR DEFAULT NULL,
  ip VARCHAR,
  mongo_id VARCHAR
);

CREATE TABLE IF NOT EXISTS replays (
  id SERIAL PRIMARY KEY,
  request_id INT NOT NULL REFERENCES requests(id) ON DELETE CASCADE,
  target_url TEXT NOT NULL,
  method VARCHAR NOT NULL,
  headers VARCHAR NOT NULL DEFAULT '{}',
  body TEXT,
  response_status INT,
  response_headers VARCHAR NOT NULL DEFAULT '{}',
  response_body TEXT,
  latency_ms INT,
  error_message TEXT,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
