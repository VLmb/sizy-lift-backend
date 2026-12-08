package com.sizylift.backend.imports.template;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.sizylift.backend.imports.template.DayPlacement.Placed;
import com.sizylift.backend.imports.template.DayPlacement.WeekDays;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DayPlacementTest {
    private static final LocalDate MONDAY = LocalDate.of(2026, 12, 7);
    private static final LocalDate WEDNESDAY = LocalDate.of(2026, 12, 9);

    /** План на декабрь: A, B, отдых, C, D, отдых — 4 цикла по датам; пользователь выбрал старт позже первой даты. */
    @Test
    void datesBindWorkoutsAndTheFirstDateStartsTheProgram() {
        var weeks = new ArrayList<WeekDays>();
        int[][] days = {{7, 8, 10, 11}, {13, 14, 16, 17}, {19, 20, 22, 23}, {25, 26, 28, 29}};
        for (int w = 0; w < days.length; w++) {
            weeks.add(new WeekDays(w + 1, Arrays.stream(days[w]).mapToObj(d -> "2026-12-%02d".formatted(d)).toList()));
        }
        var layout = DayPlacement.place(weeks, Schedule.parse("даты"), LocalDate.of(2026, 12, 14));
        assertThat(layout.sourceStart()).contains(MONDAY);
        assertThat(layout.weeks().get(1)).isEqualTo(new Placed(0, 5, List.of(0, 1, 3, 4)));
        assertThat(layout.weeks().get(2)).isEqualTo(new Placed(6, 11, List.of(6, 7, 9, 10)));
        assertThat(layout.weeks().get(4)).isEqualTo(new Placed(18, 23, List.of(18, 19, 21, 22)));
    }

    @Test
    void datesInTheRussianFormatWithoutYearFollowTheCalendarAcrossNewYear() {
        var weeks = List.of(new WeekDays(1, List.of("28.12", "30.12")), new WeekDays(2, List.of("04.01", "06.01")));
        var layout = DayPlacement.place(weeks, Schedule.parse("даты"), LocalDate.of(2026, 12, 1));
        assertThat(layout.origin()).isEqualTo(LocalDate.of(2026, 12, 28));
        assertThat(layout.weeks().get(2)).isEqualTo(new Placed(7, 13, List.of(7, 9)));
    }

    @Test
    void numbersWithADotAreNotDatesWithoutTheDatesTemplate() {
        var layout = DayPlacement.place(List.of(new WeekDays(1, List.of("1.1", "1.2"))), Schedule.AUTO, MONDAY);
        assertThat(layout.sourceStart()).isEmpty();
        assertThat(layout.weeks().get(1).offsets()).containsExactly(0, 2);
    }

    @Test
    void monthNamesAndWeekdayWithDateAreDates() {
        assertThat(Schedule.date("7 декабря", WEDNESDAY, false)).contains(MONDAY);
        assertThat(Schedule.date("Dec 7, 2026", WEDNESDAY, false)).contains(MONDAY);
        assertThat(Schedule.date("Пн 07.12.2026", WEDNESDAY, false)).contains(MONDAY);
        assertThat(Schedule.date("07.12.26", WEDNESDAY, false)).contains(MONDAY);
        assertThat(Schedule.date("1 марафон", WEDNESDAY, false)).isEmpty();
        assertThat(Schedule.date("A", WEDNESDAY, true)).isEmpty();
    }

    @Test
    void twoOnOneOffRunsContinuouslyAndAWeekIsOnePassOfTheCycle() {
        var weeks = List.of(new WeekDays(1, List.of("A", "B", "C", "D")), new WeekDays(2, List.of("A", "B", "C", "D")));
        var layout = DayPlacement.place(weeks, Schedule.parse("2 через 1"), MONDAY);
        assertThat(layout.weeks().get(1)).isEqualTo(new Placed(0, 5, List.of(0, 1, 3, 4)));
        assertThat(layout.weeks().get(2)).isEqualTo(new Placed(6, 11, List.of(6, 7, 9, 10)));
        assertThat(layout.sourceStart()).isEmpty();
    }

    @Test
    void everyOtherDayDriftsAcrossWeekdays() {
        var weeks = List.of(new WeekDays(1, List.of("1", "2", "3")), new WeekDays(2, List.of("1", "2", "3")));
        var layout = DayPlacement.place(weeks, Schedule.parse("через день"), MONDAY);
        assertThat(layout.weeks().get(1)).isEqualTo(new Placed(0, 5, List.of(0, 2, 4)));
        assertThat(layout.weeks().get(2)).isEqualTo(new Placed(6, 11, List.of(6, 8, 10)));
    }

    @Test
    void twoOnTwoOffAndThreeOnOneOff() {
        var twoTwo = DayPlacement.place(List.of(new WeekDays(1, List.of("A", "B", "C", "D")),
                new WeekDays(2, List.of("A", "B"))), Schedule.parse("2 через 2"), MONDAY);
        assertThat(twoTwo.weeks().get(1)).isEqualTo(new Placed(0, 7, List.of(0, 1, 4, 5)));
        assertThat(twoTwo.weeks().get(2)).isEqualTo(new Placed(8, 11, List.of(8, 9)));

        var threeOne = DayPlacement.place(List.of(new WeekDays(1, List.of("1", "2", "3")),
                new WeekDays(2, List.of("1", "2", "3"))), Schedule.parse("3 через 1"), MONDAY);
        assertThat(threeOne.weeks().get(1)).isEqualTo(new Placed(0, 3, List.of(0, 1, 2)));
        assertThat(threeOne.weeks().get(2)).isEqualTo(new Placed(4, 7, List.of(4, 5, 6)));
    }

    /** Три тренировки при «2 через 1»: недели — отрезки одного непрерывного цикла. */
    @Test
    void rotationContinuesWhenAWeekDoesNotEndTheCycle() {
        var weeks = List.of(new WeekDays(1, List.of("A", "B", "C")), new WeekDays(2, List.of("A", "B", "C")));
        var layout = DayPlacement.place(weeks, Schedule.parse("2 через 1"), MONDAY);
        assertThat(layout.weeks().get(1)).isEqualTo(new Placed(0, 3, List.of(0, 1, 3)));
        assertThat(layout.weeks().get(2)).isEqualTo(new Placed(4, 8, List.of(4, 6, 7)));
    }

    @Test
    void weekdaysAndNumbersKeepSevenDayWeeks() {
        var weekdays = DayPlacement.place(List.of(new WeekDays(1, List.of("Пн", "Ср", "Пт")),
                new WeekDays(2, List.of("Пн", "Ср", "Пт"))), Schedule.parse("дни недели"), WEDNESDAY);
        assertThat(weekdays.weeks().get(1)).isEqualTo(new Placed(0, 6, List.of(5, 0, 2)));
        assertThat(weekdays.weeks().get(2)).isEqualTo(new Placed(7, 13, List.of(12, 7, 9)));

        var numbered = DayPlacement.place(List.of(new WeekDays(1, List.of("1", "2", "3")),
                new WeekDays(2, List.of("1", "2", "3", "4", "5"))), Schedule.parse("3 в неделю"), MONDAY);
        assertThat(numbered.weeks().get(1)).isEqualTo(new Placed(0, 6, List.of(0, 2, 4)));
        assertThat(numbered.weeks().get(2)).isEqualTo(new Placed(7, 13, List.of(7, 8, 9, 10, 11)));
    }

    @Test
    void theSourceStartMovesTheProgramToIt() {
        var layout = DayPlacement.place(List.of(new WeekDays(1, List.of("Пн", "Ср"))),
                Schedule.parse("дни недели | старт=09.12.2026"), LocalDate.of(2027, 1, 4));
        assertThat(layout.sourceStart()).contains(WEDNESDAY);
        assertThat(layout.weeks().get(1)).isEqualTo(new Placed(0, 6, List.of(5, 0)));
    }

    @Test
    void aRepeatOfADatedWeekKeepsItsRhythmAfterThePreviousWeek() {
        var weeks = List.of(new WeekDays(1, List.of("07.12.2026", "09.12.2026")),
                new WeekDays(2, List.of("07.12.2026", "09.12.2026"), null, null, 1));
        var layout = DayPlacement.place(weeks, Schedule.parse("даты"), MONDAY);
        assertThat(layout.weeks().get(2)).isEqualTo(new Placed(7, 13, List.of(7, 9)));
    }

    @Test
    void aBreakBetweenDatedWeeksIsNotPartOfTheWeek() {
        var weeks = List.of(new WeekDays(1, List.of("07.12.2026", "09.12.2026")), new WeekDays(2, List.of("28.12.2026")));
        var layout = DayPlacement.place(weeks, Schedule.parse("даты"), MONDAY);
        assertThat(layout.weeks().get(1)).isEqualTo(new Placed(0, 6, List.of(0, 2)));
        assertThat(layout.weeks().get(2)).isEqualTo(new Placed(21, 27, List.of(21)));
    }

    /** Черновик до меток дней: дни и начало недели сохраняются как были. */
    @Test
    void savedOffsetsWithoutLabelsStay() {
        var weeks = List.of(new WeekDays(1, List.of("", ""), List.of(0, 2), 0, null),
                new WeekDays(2, List.of("", ""), List.of(8, 10), 7, null), new WeekDays(3, List.of("Пн")));
        var layout = DayPlacement.place(weeks, Schedule.AUTO, MONDAY);
        assertThat(layout.weeks().get(2)).isEqualTo(new Placed(7, 13, List.of(8, 10)));
        assertThat(layout.weeks().get(3)).isEqualTo(new Placed(14, 20, List.of(14)));
        assertThat(layout.sourceStart()).isEmpty();
    }

    @Test
    void templatesAreRecognised() {
        assertThat(Schedule.parse("2 через 1, 1 через 2")).isEqualTo(new Schedule(Schedule.Kind.ROTATION, List.of(0, 1, 3), 6, ""));
        assertThat(Schedule.parse("раз в 3 дня")).isEqualTo(new Schedule(Schedule.Kind.ROTATION, List.of(0), 3, ""));
        assertThat(Schedule.parse("Каждый день")).isEqualTo(new Schedule(Schedule.Kind.ROTATION, List.of(0), 1, ""));
        assertThat(Schedule.parse("через день").slots()).containsExactly(0);
        assertThat(Schedule.parse("3 дня в неделю").kind()).isEqualTo(Schedule.Kind.WEEKLY);
        assertThat(Schedule.parse("дни недели").kind()).isEqualTo(Schedule.Kind.WEEKDAYS);
        assertThat(Schedule.parse("по датам | старт=07.12.2026").start()).isEqualTo("07.12.2026");
        assertThat(Schedule.parse("по датам").kind()).isEqualTo(Schedule.Kind.DATES);
        assertThat(Schedule.parse("как получится")).isEqualTo(Schedule.AUTO);
        assertThat(Schedule.parse("20 через 20").kind()).isEqualTo(Schedule.Kind.AUTO);
    }
}
