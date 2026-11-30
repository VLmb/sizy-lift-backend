--liquibase formatted sql

--changeset sizylift:060-exercise-catalog-2026-11-7
INSERT INTO sizylift.exercise (id, name, short_name, movement_category_id, result_type, lift_class, note)
VALUES ('14000000-0000-4000-8000-000000000101', 'Сгибание рук с гантелями на бицепс на наклонной скамье', 'Бицепс с гантелями на наклонной',
        '11000000-0000-4000-8000-000000000001', 'weight_reps', 'other', NULL);

INSERT INTO sizylift.exercise_muscle (exercise_id, muscle_group_id, role)
VALUES ('14000000-0000-4000-8000-000000000101', '13000000-0000-4000-8000-000000000012', 'primary'),
       ('14000000-0000-4000-8000-000000000101', '13000000-0000-4000-8000-000000000028', 'secondary'),
       ('14000000-0000-4000-8000-000000000101', '13000000-0000-4000-8000-000000000029', 'secondary');

INSERT INTO sizylift.exercise_equipment (exercise_id, equipment_id)
VALUES ('14000000-0000-4000-8000-000000000101', '12000000-0000-4000-8000-000000000003');

INSERT INTO sizylift.exercise_catalog_version (version) VALUES ('2026.11.7');

--rollback DELETE FROM sizylift.exercise_catalog_version WHERE version = '2026.11.7';
--rollback DELETE FROM sizylift.exercise WHERE id = '14000000-0000-4000-8000-000000000101' AND user_id IS NULL;
