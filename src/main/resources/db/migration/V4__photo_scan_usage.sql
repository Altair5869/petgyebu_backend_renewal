CREATE TABLE photo_scan_usage (
  user_id BIGINT NOT NULL REFERENCES users(id),
  scan_date DATE NOT NULL,
  count INT NOT NULL,
  PRIMARY KEY (user_id, scan_date)
);
