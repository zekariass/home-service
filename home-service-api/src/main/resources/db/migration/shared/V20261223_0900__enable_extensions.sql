-- PostgreSQL extensions the schema relies on (Design §15.4).
-- postgis: geography types and distance, radius and containment queries in metres (SRID 4326).
-- btree_gist: lets GiST exclusion constraints combine equality on ordinary columns with range
-- overlap, for example "no two holds for the same provider overlap in time".
CREATE EXTENSION IF NOT EXISTS postgis;
CREATE EXTENSION IF NOT EXISTS btree_gist;
