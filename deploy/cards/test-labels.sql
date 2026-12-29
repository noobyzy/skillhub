-- Run with psql -X -v ON_ERROR_STOP=1 -f deploy/cards/test-labels.sql on a test database.
-- Every object is scoped to a new schema and the transaction is rolled back.
BEGIN;
CREATE SCHEMA skillhub_label_test;
SET LOCAL search_path = skillhub_label_test;
CREATE TABLE skill (id bigint primary key, latest_version_id bigint, slug text, owner_id text);
CREATE TABLE skill_version (id bigint primary key, skill_id bigint, parsed_metadata_json jsonb, status text);
CREATE TABLE user_account (id varchar(128) primary key);
\ir ../../server/skillhub-app/src/main/resources/db/migration/V34__skill_label_system.sql
\ir ../../server/skillhub-app/src/main/resources/db/migration/V160__version_skill_cards.sql

INSERT INTO skill VALUES (1, NULL, 'demo', 'owner');
INSERT INTO skill_version VALUES
  (1, 1, '{"skillCard":{"capability":{"special_capability":["软件工程","安全","通用办公"]}}}', 'PUBLISHED'),
  (2, 1, '{"skillCard":{"capability":{"special_capability":["CUA"]}}}', 'PUBLISHED');
UPDATE skill SET latest_version_id=1;
INSERT INTO skill_label(skill_id,label_id) SELECT 1,id FROM label_definition WHERE slug='frontend';

\ir ../../server/skillhub-app/src/main/resources/db/migration/V161__complete_card_taxonomy.sql
CREATE FUNCTION expect_labels(expected text[]) RETURNS void LANGUAGE plpgsql AS $$
DECLARE actual text[];
BEGIN
    SELECT array_agg(slug ORDER BY slug) INTO actual
      FROM skill_label l JOIN label_definition d ON d.id=l.label_id WHERE l.skill_id=1;
    IF actual IS DISTINCT FROM expected THEN
        RAISE EXCEPTION 'Expected %, found %', expected, actual;
    END IF;
    IF EXISTS (SELECT 1 FROM skill_label l JOIN label_definition d ON d.id=l.label_id
               WHERE slug='frontend' AND from_card) THEN
        RAISE EXCEPTION 'manual label overwritten';
    END IF;
END $$;
SELECT expect_labels(ARRAY['code','frontend','knowledge-work']);
UPDATE skill SET latest_version_id=2;
SELECT expect_labels(ARRAY['frontend','system-control']);
UPDATE skill_version SET parsed_metadata_json='{"skillCard":{"capability":{"special_capability":["其他"]}}}' WHERE id=1;
SELECT expect_labels(ARRAY['frontend','system-control']);
UPDATE skill_version SET parsed_metadata_json='{"skillCard":{"capability":{"special_capability":["3D建模","金融"]}}}' WHERE id=2;
SELECT expect_labels(ARRAY['frontend','knowledge-work']);
UPDATE skill_version SET status='YANKED' WHERE id=2;
SELECT expect_labels(ARRAY['frontend']);
ROLLBACK;
