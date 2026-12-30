--liquibase formatted sql

--changeset sizylift:067-planned-exercise-slot
-- Место упражнения в тренировочном дне (docs/exercise-slots.md): у упражнений разных недель, которые чередуются на
-- одном месте, slot_id общий, slot_variant — номер упражнения на этом месте. Чередования нет — обе колонки NULL.
ALTER TABLE sizylift.planned_exercise
    ADD COLUMN slot_id uuid,
    ADD COLUMN slot_variant smallint,
    ADD CONSTRAINT planned_exercise_slot_check
        CHECK ((slot_id IS NULL) = (slot_variant IS NULL) AND (slot_variant IS NULL OR slot_variant >= 0));

--rollback ALTER TABLE sizylift.planned_exercise DROP CONSTRAINT planned_exercise_slot_check, DROP COLUMN slot_variant, DROP COLUMN slot_id;
