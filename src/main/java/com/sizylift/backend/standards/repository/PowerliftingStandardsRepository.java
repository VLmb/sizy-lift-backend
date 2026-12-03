package com.sizylift.backend.standards.repository;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

import com.sizylift.backend.standards.dto.PowerliftingStandards;
import com.sizylift.backend.standards.dto.PowerliftingStandards.Table;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

/**
 * Нормативы лежат в ресурсе приложения, а не в базе: это справочник, который меняется редакциями федераций
 * вместе с выпуском сервера. Файл читается и проверяется один раз при старте — битые данные не дадут подняться.
 */
@Repository
public class PowerliftingStandardsRepository {
    static final String RESOURCE = "standards/powerlifting-standards.v1.json";

    private final PowerliftingStandards standards;

    public PowerliftingStandardsRepository(ObjectMapper json) {
        this.standards = validated(read(json, RESOURCE));
    }

    public PowerliftingStandards standards() {
        return standards;
    }

    static PowerliftingStandards read(ObjectMapper json, String resource) {
        try (InputStream in = new ClassPathResource(resource).getInputStream()) {
            return json.readValue(in, PowerliftingStandards.class);
        } catch (IOException e) {
            throw new UncheckedIOException("Не прочитать нормативы " + resource, e);
        }
    }

    /**
     * Каждая таблица ссылается на известную федерацию, не повторяется, в каждой строке столько значений, сколько
     * разрядов, а под вопросом — только разряды этой таблицы.
     */
    static PowerliftingStandards validated(PowerliftingStandards data) {
        Set<String> federations = data.federations().stream()
                .map(PowerliftingStandards.Federation::id).collect(Collectors.toUnmodifiableSet());
        Set<String> keys = new HashSet<>();
        for (Table table : data.tables()) {
            String key = key(table);
            require(federations.contains(table.federation()), "неизвестная федерация: " + key);
            require(keys.add(key), "таблица повторяется: " + key);
            require(!table.ranks().isEmpty() && !table.rows().isEmpty(), "пустая таблица: " + key);
            table.rows().forEach(row -> {
                require(row.values().size() == table.ranks().size(),
                        "в строке " + row.category() + " не столько значений, сколько разрядов: " + key);
                require(table.ranks().containsAll(row.doubtful()),
                        "в строке " + row.category() + " под вопросом разряд, которого нет в таблице: " + key);
            });
        }
        return data;
    }

    private static String key(Table table) {
        return String.join("/", table.federation(), table.discipline().code(), table.sex().code(),
                table.equipment().code(), table.doping().code());
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException("Нормативы: " + message);
        }
    }
}
