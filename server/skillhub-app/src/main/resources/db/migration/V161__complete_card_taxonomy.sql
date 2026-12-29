-- Seven domains, 32 specific capabilities and the explicit fallback.
UPDATE skill_capability SET category='knowledge-work'
WHERE name IN ('PPT','互动教育','金融','人工智能与机器学习');
UPDATE skill_capability SET category='frontend' WHERE name='3D建模';
INSERT INTO skill_capability(name, category) VALUES
  ('鸿蒙设备操控','system-control'), ('数学解题与计算','knowledge-work'),
  ('轻应用生成','frontend'), ('游戏生成','frontend'), ('昇腾算子生成','code'),
  ('AI4Chip Design','professional'), ('工程设计与制造','professional');
SELECT refresh_card_labels(s.id)
FROM skill s JOIN skill_version v ON v.id=s.latest_version_id
WHERE v.parsed_metadata_json->'skillCard' IS NOT NULL;
