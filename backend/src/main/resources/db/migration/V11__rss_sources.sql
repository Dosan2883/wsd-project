ALTER TABLE articles ADD COLUMN canonical_url_hash VARCHAR(64);
CREATE UNIQUE INDEX ux_articles_source_canonical ON articles (source_id, canonical_url_hash);

INSERT INTO sources (code, name, type, base_url, active)
SELECT 'rss-pcgamer', 'PC Gamer RSS', 'RSS', 'https://www.pcgamer.com/rss/', FALSE
WHERE NOT EXISTS (SELECT 1 FROM sources WHERE code = 'rss-pcgamer');
