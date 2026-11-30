--liquibase formatted sql

--changeset sizylift:059-exercise-catalog-2026-11-6
INSERT INTO sizylift.exercise (id, name, short_name, movement_category_id, result_type, lift_class, note)
VALUES ('14000000-0000-4000-8000-000000000100', 'Отведение руки в кроссовере на заднюю дельту', 'Задняя дельта в кроссовере',
        '11000000-0000-4000-8000-000000000001', 'weight_reps', 'other', NULL);

INSERT INTO sizylift.exercise_muscle (exercise_id, muscle_group_id, role)
VALUES ('14000000-0000-4000-8000-000000000100', '13000000-0000-4000-8000-000000000022', 'primary');

INSERT INTO sizylift.exercise_equipment (exercise_id, equipment_id)
VALUES ('14000000-0000-4000-8000-000000000100', '12000000-0000-4000-8000-000000000006');

INSERT INTO sizylift.exercise_catalog_version (version) VALUES ('2026.11.6');

--rollback DELETE FROM sizylift.exercise_catalog_version WHERE version = '2026.11.6';
--rollback DELETE FROM sizylift.exercise WHERE id = '14000000-0000-4000-8000-000000000100' AND user_id IS NULL;
