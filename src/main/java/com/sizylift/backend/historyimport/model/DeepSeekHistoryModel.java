package com.sizylift.backend.historyimport.model;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * DeepSeek (формат OpenAI chat completions) одним ответом, без потока: инструкция — system, данные — user.
 * Рассуждения выключены, {@code temperature 0}: на один и тот же файл — одна и та же карта колонок. Тело ошибки
 * провайдера не читается и в логи не попадает.
 */
public class DeepSeekHistoryModel implements HistoryImportModel {
    private static final String COMPLETIONS = "/chat/completions";

    private final RestClient http;
    private final ObjectMapper json;
    private final String model;
    private final int maxOutputTokens;

    public DeepSeekHistoryModel(RestClient.Builder http, ObjectMapper json, String key, String url, String model,
                                int maxOutputTokens) {
        this.http = http.baseUrl(url).defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + key).build();
        this.json = json;
        this.model = model;
        this.maxOutputTokens = maxOutputTokens;
    }

    @Override
    public Reply complete(String instructions, String message) {
        var body = Map.of("model", model, "stream", false, "temperature", 0, "max_tokens", maxOutputTokens,
                "thinking", Map.of("type", "disabled"),
                "messages", List.of(Map.of("role", "system", "content", instructions),
                        Map.of("role", "user", "content", message)));
        try {
            var response = json.readTree(http.post().uri(COMPLETIONS).contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(body)).retrieve().body(String.class));
            var choice = response.path("choices").path(0);
            var text = choice.path("message").path("content").asString("");
            var finish = choice.path("finish_reason").asString("");
            if (text.isBlank() || !("stop".equals(finish) || "length".equals(finish))) throw new Unavailable();
            var usage = response.path("usage");
            return new Reply(text, "length".equals(finish), usage.path("prompt_tokens").asInt(),
                    usage.path("completion_tokens").asInt());
        } catch (RestClientException | JacksonException e) {
            throw new Unavailable();
        }
    }
}
