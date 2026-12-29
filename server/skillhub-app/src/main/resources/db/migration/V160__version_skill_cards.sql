-- Card payloads live in the version snapshot, outside of the downloadable
-- package. Only the current published version contributes inferred labels.
ALTER TABLE skill_label ADD COLUMN from_card boolean NOT NULL DEFAULT false;

INSERT INTO label_definition(slug, type, visible_in_filter, sort_order)
SELECT slug, 'RECOMMENDED', true, pos FROM (VALUES
 ('system-control',1), ('knowledge-work',2), ('frontend',3), ('code',4),
 ('professional',5), ('multimodal-understanding',6), ('multimodal-generation',7), ('other',8)
) t(slug,pos) ON CONFLICT (slug) DO NOTHING;

INSERT INTO label_translation(label_id, locale, display_name)
SELECT d.id, lang.locale, CASE lang.locale WHEN 'zh' THEN t.zh ELSE t.en END
FROM label_definition d JOIN (VALUES
 ('system-control','系统操控','System control'),
 ('knowledge-work','知识工作','Knowledge work'),
 ('frontend','前端产物','Frontend'),
 ('code','代码','Code'),
 ('professional','专业工作','Professional work'),
 ('multimodal-understanding','多模态理解','Multimodal understanding'),
 ('multimodal-generation','多模态生成编辑','Multimodal creation'),
 ('other','其他','Other')
) t(slug,zh,en) ON d.slug=t.slug CROSS JOIN (VALUES ('zh'),('en')) lang(locale)
ON CONFLICT (label_id,locale) DO NOTHING;

CREATE TABLE skill_capability (
    name text PRIMARY KEY,
    category varchar(64) NOT NULL REFERENCES label_definition(slug)
);
INSERT INTO skill_capability(name,category) VALUES
('CUA','system-control'),('软件操控','system-control'),
('知识获取','knowledge-work'),('通用办公','knowledge-work'),('数据分析','knowledge-work'),
('方案策划','knowledge-work'),('科研研究','knowledge-work'),
('网页设计','frontend'),('PPT','frontend'),('互动教育','frontend'),
('开发和运维工具','code'),('软件工程','code'),('人工智能与机器学习','code'),
('数据系统','code'),('安全','code'),
('医疗健康','professional'),('法律政策','professional'),('金融','professional'),
('音频理解','multimodal-understanding'),('图片理解','multimodal-understanding'),
('视频理解','multimodal-understanding'),
('图片生成编辑','multimodal-generation'),('音频生成编辑','multimodal-generation'),
('视频生成编辑','multimodal-generation'),('3D建模','multimodal-generation'),('其他','other');

-- Retire only the original seed labels from filters. Retain custom assignments.
UPDATE label_definition SET visible_in_filter=false
WHERE slug IN ('productivity','development','learning','writing','research','security')
  AND type='RECOMMENDED' AND created_by IS NULL;
INSERT INTO skill_label(skill_id,label_id,created_by)
SELECT s.id,new.id,sl.created_by FROM skill_label sl
 JOIN skill s ON s.id=sl.skill_id JOIN label_definition old ON old.id=sl.label_id
 JOIN label_definition new ON new.slug=CASE
  WHEN s.slug IN ('frontend-design','diagram-maker') THEN 'frontend'
  WHEN old.slug IN ('development','security') THEN 'code' ELSE 'knowledge-work' END
WHERE s.owner_id='builtin-skill-publisher' AND old.slug IN
 ('productivity','development','learning','writing','research','security')
AND sl.created_by='builtin-skill-publisher' ON CONFLICT DO NOTHING;
DELETE FROM skill_label sl USING label_definition d
 WHERE d.id=sl.label_id AND sl.created_by='builtin-skill-publisher'
 AND d.slug IN ('productivity','development','learning','writing','research','security');

CREATE FUNCTION refresh_card_labels(sid bigint) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM skill_label WHERE skill_id=sid AND from_card;
    INSERT INTO skill_label(skill_id,label_id,from_card)
    SELECT DISTINCT sid, d.id, true
    FROM skill s JOIN skill_version v ON v.id=s.latest_version_id AND v.skill_id=s.id
    CROSS JOIN LATERAL jsonb_array_elements_text(
        v.parsed_metadata_json #> '{skillCard,capability,special_capability}') item(name)
    JOIN skill_capability c ON c.name=item.name
    JOIN label_definition d ON d.slug=c.category
    WHERE s.id=sid AND v.status='PUBLISHED'
    ON CONFLICT (skill_id,label_id) DO NOTHING;
END $$;

CREATE FUNCTION refresh_card_on_latest() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM refresh_card_labels(NEW.id);
    RETURN NEW;
END $$;
CREATE TRIGGER skill_card_latest AFTER UPDATE OF latest_version_id ON skill
    FOR EACH ROW WHEN (OLD.latest_version_id IS DISTINCT FROM NEW.latest_version_id)
    EXECUTE FUNCTION refresh_card_on_latest();

CREATE FUNCTION refresh_card_on_version() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM skill WHERE id=NEW.skill_id AND latest_version_id=NEW.id) THEN
        PERFORM refresh_card_labels(NEW.skill_id);
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER skill_card_change AFTER UPDATE OF parsed_metadata_json, status ON skill_version
    FOR EACH ROW WHEN ((OLD.parsed_metadata_json->'skillCard') IS DISTINCT FROM (NEW.parsed_metadata_json->'skillCard')
                    OR OLD.status IS DISTINCT FROM NEW.status)
    EXECUTE FUNCTION refresh_card_on_version();
