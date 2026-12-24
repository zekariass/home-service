-- Same-market key on coverage zones (P0.13 follow-up; AGENTS.md section 6, migrations).
--
-- Other modules reference a coverage zone together with its market, so that a row can only point
-- at a zone of its own market: FOREIGN KEY (coverage_zone_id, market_id) REFERENCES
-- coverage_zones (id, market_id). The catalogue's service availability by zone (P0.21) is the
-- first; provider service areas and booking by zone will follow. id is already the primary key,
-- so this key constrains nothing new; it only lets composite foreign keys reference the table.
-- The same key was added to cities in V20261224_1200.
ALTER TABLE coverage_zones ADD CONSTRAINT coverage_zones_id_market_id_key UNIQUE (id, market_id);
