-- Compact, transactionally consistent filter data. Never carries access or publication decisions.
CREATE TABLE skill_card_filter (
    version_id bigint PRIMARY KEY REFERENCES skill_version(id) ON DELETE CASCADE,
    ootb text,
    os_group text,
    systems text[],
    capabilities jsonb NOT NULL,
    domain_score text,
    orientation_score text,
    grade_safety text,
    grade_completeness text,
    grade_actionability text,
    grade_maintainability text,
    grade_cost_awareness text
);

CREATE FUNCTION project_skill_card_filter(vid bigint, card jsonb)
RETURNS SETOF skill_card_filter LANGUAGE sql IMMUTABLE PARALLEL SAFE AS $$
    WITH fields AS (
        SELECT card #> '{platform,os}' AS os,
               card #> '{capability,special_capability}' AS caps,
               ARRAY['win','linux','macos','Android','ios','HarmonyOS'] AS required
    )
    SELECT vid, CASE WHEN card #>> '{dependency,is_ootb}' IN ('yes','no') THEN card #>> '{dependency,is_ootb}' END,
           CASE WHEN jsonb_typeof(os) = 'array' AND os <@ to_jsonb(required) AND jsonb_exists_any(os, required)
                THEN CASE WHEN jsonb_exists_all(os, required) THEN 'universal' ELSE 'nonUniversal' END
           END,
           ARRAY(SELECT jsonb_array_elements_text(CASE WHEN jsonb_typeof(os) = 'array' THEN os ELSE '[]' END)),
           CASE WHEN jsonb_typeof(caps) = 'array' THEN caps ELSE '[]' END,
           card #>> '{capability,methodology,domain_specificity,score}',
           card #>> '{capability,methodology,procedural_orientation,score}',
           card #>> '{quality,safety,level}', card #>> '{quality,completeness,level}',
           card #>> '{quality,actionability,level}', card #>> '{quality,maintainability,level}',
           card #>> '{quality,cost_awareness,level}'
    FROM fields WHERE jsonb_typeof(card) = 'object'
$$;

CREATE FUNCTION sync_skill_card_filter() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF OLD.parsed_metadata_json -> 'skillCard' IS NOT DISTINCT FROM NEW.parsed_metadata_json -> 'skillCard' THEN
            RETURN NEW;
        END IF;
        DELETE FROM skill_card_filter WHERE version_id = NEW.id;
    END IF;
    INSERT INTO skill_card_filter SELECT * FROM project_skill_card_filter(NEW.id, NEW.parsed_metadata_json -> 'skillCard');
    RETURN NEW;
END;
$$;

-- The trigger installation locks concurrent writers until the backfill commits.
CREATE TRIGGER skill_card_filter_change AFTER INSERT OR UPDATE OF parsed_metadata_json ON skill_version
    FOR EACH ROW EXECUTE FUNCTION sync_skill_card_filter();

INSERT INTO skill_card_filter
SELECT p.* FROM skill_version v
CROSS JOIN LATERAL project_skill_card_filter(v.id, v.parsed_metadata_json -> 'skillCard') p;

CREATE INDEX idx_card_filter_os ON skill_card_filter(os_group);
CREATE INDEX idx_card_filter_ootb ON skill_card_filter(ootb);
CREATE INDEX idx_card_filter_systems ON skill_card_filter USING gin (systems) WHERE os_group = 'nonUniversal';
CREATE INDEX idx_card_filter_capability ON skill_card_filter USING gin (capabilities jsonb_path_ops);
ANALYZE skill_card_filter;
