package com.sizylift.backend.standards.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Разрядные нормативы по пауэрлифтингу (docs/standards.md). Справочник общий для всех и публичный:
 * федерации с редакцией и сроком действия и таблицы «федерация × дисциплина × пол × экипировка × допинг-контроль».
 * Подписи разрядов, дисциплин и экипировки — коды; текст показывают клиенты.
 */
public record PowerliftingStandards(String version, LocalDate collectedAt, List<Federation> federations,
                                    List<Table> tables) {

    public PowerliftingStandards {
        federations = List.copyOf(federations);
        tables = List.copyOf(tables);
    }

    /** {@code validTo == null} — срок в документе не указан, редакция действует до следующей. */
    public record Federation(String id, String shortName, String name, String international, String edition,
                             String document, LocalDate validFrom, LocalDate validTo, String sourceUrl) { }

    /** Разряды — по убыванию; в строке значения в том же порядке, {@code null} — норматива нет. */
    public record Table(String federation, Discipline discipline, Sex sex, Equipment equipment, Doping doping,
                        List<String> ranks, List<Row> rows) {
        public Table {
            ranks = List.copyOf(ranks);
            rows = List.copyOf(rows);
        }
    }

    /**
     * {@code category} — весовая категория как в документе: «74», «67.5», «120+». Значения в килограммах.
     * {@code doubtful} — коды разрядов, чьё значение в этой строке похоже на опечатку в документе федерации
     * (выбивается из соседних категорий): значение оставлено как опубликовано, клиенты показывают его со сноской.
     */
    public record Row(String category, List<BigDecimal> values,
                      @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> doubtful) {
        public Row {
            // List.copyOf не принимает null, а пустая ячейка — законное значение.
            values = values == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(values));
            doubtful = doubtful == null ? List.of() : List.copyOf(doubtful);
        }
    }
}
