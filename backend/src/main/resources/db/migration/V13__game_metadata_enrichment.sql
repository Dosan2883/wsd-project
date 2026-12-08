ALTER TABLE games ADD COLUMN metadata_source VARCHAR(20) NOT NULL DEFAULT 'NONE'
    CHECK (metadata_source IN ('NONE', 'IGDB', 'STEAM'));
ALTER TABLE games ADD COLUMN header_image_url VARCHAR(2048);
ALTER TABLE games ADD COLUMN steam_developers_json TEXT;
ALTER TABLE games ADD COLUMN steam_publishers_json TEXT;
ALTER TABLE games ADD COLUMN steam_metadata_synced_at TIMESTAMP WITH TIME ZONE;

UPDATE games
SET metadata_source = 'IGDB'
WHERE igdb_synced_at IS NOT NULL OR igdb_sync_status = 'SYNCED'
   OR (igdb_id IS NOT NULL AND (summary IS NOT NULL OR release_date IS NOT NULL
       OR cover_image_id IS NOT NULL OR genres IS NOT NULL OR platforms IS NOT NULL
       OR official_url IS NOT NULL OR EXISTS (SELECT 1 FROM game_companies WHERE game_id = games.id)));
