package com.sizylift.backend.coaching.service;

import java.util.regex.Pattern;

/**
 * Контакты тренера. Клиенты строят из них ссылки {@code t.me}, {@code tel:} и {@code mailto:}, поэтому сервер
 * принимает только имя Telegram, телефон и почту, а не произвольный текст.
 */
final class CoachContacts {

    private static final Pattern TELEGRAM =
            Pattern.compile("(?:@|(?:https?://)?(?:t\\.me|telegram\\.me)/)?([A-Za-z][A-Za-z0-9_]{3,31})/?");
    private static final Pattern PHONE = Pattern.compile("\\+?[0-9 ()\\-]{10,31}");
    private static final Pattern NOT_DIGIT = Pattern.compile("\\D");
    private static final int PHONE_DIGITS_MIN = 10;
    private static final int PHONE_DIGITS_MAX = 15;
    private static final Pattern EMAIL =
            Pattern.compile("[^\\s@<>\"?&#%]+@[^\\s@<>\"?&#%/:]+\\.[^\\s@<>\"?&#%/:.]+");
    private static final int EMAIL_MAX = 254;

    private CoachContacts() {
    }

    /** Имя без {@code @}: из {@code @name}, {@code name} или ссылки {@code t.me/name}. */
    static String telegram(String text) {
        var value = blank(text);
        if (value == null) {
            return null;
        }
        var match = TELEGRAM.matcher(value);
        if (!match.matches()) {
            throw new CoachingExceptions.InvalidRequest();
        }
        return match.group(1);
    }

    /** Телефон остаётся таким, как его написал тренер. */
    static String phone(String text) {
        var value = blank(text);
        if (value == null) {
            return null;
        }
        var digits = NOT_DIGIT.matcher(value).replaceAll("").length();
        if (!PHONE.matcher(value).matches() || digits < PHONE_DIGITS_MIN || digits > PHONE_DIGITS_MAX) {
            throw new CoachingExceptions.InvalidRequest();
        }
        return value;
    }

    static String email(String text) {
        var value = blank(text);
        if (value != null && (value.length() > EMAIL_MAX || !EMAIL.matcher(value).matches())) {
            throw new CoachingExceptions.InvalidRequest();
        }
        return value;
    }

    static String blank(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }
}
