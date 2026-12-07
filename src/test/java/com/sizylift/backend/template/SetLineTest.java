package com.sizylift.backend.template;

import java.util.ArrayList;

import com.sizylift.backend.template.TemplateVocabulary.Scope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SetLineTest {
    @Test
    void readsAddedWeightWrittenWithPlusAsInTables() {
        var skipped = new ArrayList<String>();
        var issues = new ArrayList<String>();
        var values = SetLine.parse("кол=4 | повт=6 | доп_вес=+38 кг | RPE=8", "added_weight_reps", Scope.IMPORT,
                "Подтягивания с весом", skipped, issues);

        assertThat(values.weightKg()).isEqualTo(38.0);
        assertThat(values.count()).isEqualTo(4);
        assertThat(skipped).isEmpty();
        assertThat(issues).isEmpty();
    }

    @Test
    void stillRejectsNegativeWeight() {
        var skipped = new ArrayList<String>();
        var values = SetLine.parse("кол=3 | повт=5 | вес=-10 кг", "weight_reps", Scope.IMPORT, "Жим лёжа", skipped,
                new ArrayList<>());

        assertThat(values.weightKg()).isNull();
        assertThat(skipped).isNotEmpty();
    }
}
