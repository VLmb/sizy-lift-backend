package com.sizylift.backend.standards.repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

import com.sizylift.backend.standards.dto.Discipline;
import com.sizylift.backend.standards.dto.Doping;
import com.sizylift.backend.standards.dto.Equipment;
import com.sizylift.backend.standards.dto.PowerliftingStandards;
import com.sizylift.backend.standards.dto.PowerliftingStandards.Row;
import com.sizylift.backend.standards.dto.PowerliftingStandards.Table;
import com.sizylift.backend.standards.dto.Sex;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PowerliftingStandardsRepositoryTest {
    private final PowerliftingStandardsRepository repository = new PowerliftingStandardsRepository(JsonMapper.builder().build());
    private final PowerliftingStandards data = repository.standards();

    @Test
    void readsAllFederationsAndTables() {
        assertThat(data.federations()).extracting(PowerliftingStandards.Federation::id).containsExactly("fpr", "spr", "vrpf");
        assertThat(data.tables()).hasSize(92);
    }

    @Test
    void fprClassicMenMatchesEvsk2026() {
        var table = table("fpr", Discipline.POWERLIFTING, Sex.MALE, Equipment.RAW, Doping.TESTED);
        assertThat(table.ranks()).containsExactly("msmk", "ms", "kms", "1", "2", "3", "1j", "2j", "3j");
        assertThat(row(table, "83").values()).containsExactly(kg("770"), kg("665"), kg("515"), kg("465"), kg("400"),
                kg("350"), kg("320"), kg("290"), kg("255"));
        // Юношеская категория: МСМК и МС в ней нет.
        assertThat(row(table, "53").values()).startsWith(null, null, kg("340"));
    }

    @Test
    void vrpfUntestedHasProRank() {
        var table = table("vrpf", Discipline.BENCH, Sex.FEMALE, Equipment.RAW, Doping.UNTESTED);
        assertThat(table.ranks()).first().isEqualTo("pro");
        assertThat(row(table, "44").values()).first().isEqualTo(kg("77.5"));
    }

    /** Нормативы в строке не растут к младшим разрядам. */
    @Test
    void valuesDoNotGrowTowardsLowerRanks() {
        for (Table table : data.tables()) {
            for (Row row : table.rows()) {
                List<BigDecimal> values = row.values().stream().filter(Objects::nonNull).toList();
                for (int i = 1; i < values.size(); i++) {
                    assertThat(values.get(i)).as("%s/%s %s", table.federation(), table.discipline(), row.category())
                            .isLessThanOrEqualTo(values.get(i - 1));
                }
            }
        }
    }

    @Test
    void rejectsRowWithWrongNumberOfValues() {
        var federation = data.federations().getFirst();
        var broken = new PowerliftingStandards(data.version(), data.collectedAt(), List.of(federation), List.of(
                new Table(federation.id(), Discipline.BENCH, Sex.MALE, Equipment.RAW, Doping.TESTED, List.of("ms", "kms"),
                        List.of(new Row("74", List.of(kg("170")), List.of())))));
        assertThatThrownBy(() -> PowerliftingStandardsRepository.validated(broken))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("строке 74");
    }

    @Test
    void marksOnlyTheSourceTyposFoundOn20261203() {
        // Женщины без ДК, троеборье в экипировке, 75 кг: МС не выше или почти равен 67,5 кг в документах СПР и WEPF.
        var marked = data.tables().stream().flatMap(t -> t.rows().stream().filter(r -> !r.doubtful().isEmpty())
                .map(r -> String.join("/", t.federation(), t.equipment().code(), t.sex().code(), t.doping().code(),
                        r.category(), String.join(",", r.doubtful())))).toList();
        assertThat(marked).containsExactly(
                "spr/single-ply/female/untested/75/ms", "spr/multi-ply/female/untested/75/ms",
                "vrpf/single-ply/female/untested/75/ms", "vrpf/multi-ply/female/untested/75/ms");
        var row = row(table("vrpf", Discipline.POWERLIFTING, Sex.FEMALE, Equipment.SINGLE_PLY, Doping.UNTESTED), "75");
        assertThat(row.values().get(2)).isEqualByComparingTo("422.5");
    }

    @Test
    void rejectsDoubtfulRankOutsideTheTable() {
        var federation = data.federations().getFirst();
        var broken = new PowerliftingStandards(data.version(), data.collectedAt(), List.of(federation), List.of(
                new Table(federation.id(), Discipline.BENCH, Sex.MALE, Equipment.RAW, Doping.TESTED, List.of("ms", "kms"),
                        List.of(new Row("74", List.of(kg("170"), kg("150")), List.of("pro"))))));
        assertThatThrownBy(() -> PowerliftingStandardsRepository.validated(broken))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("под вопросом");
    }

    @Test
    void rejectsUnknownFederation() {
        var broken = new PowerliftingStandards(data.version(), data.collectedAt(), List.of(), List.of(data.tables().getFirst()));
        assertThatThrownBy(() -> PowerliftingStandardsRepository.validated(broken))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("неизвестная федерация");
    }

    private Table table(String federation, Discipline discipline, Sex sex, Equipment equipment, Doping doping) {
        return data.tables().stream().filter(t -> t.federation().equals(federation) && t.discipline() == discipline
                && t.sex() == sex && t.equipment() == equipment && t.doping() == doping).findFirst().orElseThrow();
    }

    private static Row row(Table table, String category) {
        return table.rows().stream().filter(r -> r.category().equals(category)).findFirst().orElseThrow();
    }

    private static BigDecimal kg(String value) {
        return new BigDecimal(value);
    }
}
