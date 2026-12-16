package com.sizylift.backend.historyimport.config;

import java.net.http.HttpClient;
import java.time.Duration;

import com.sizylift.backend.historyimport.model.DeepSeekHistoryModel;
import com.sizylift.backend.historyimport.model.HistoryImportModel;
import com.sizylift.backend.historyimport.service.HistoryImportFailure;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

/** Модель импорта истории — тот же DeepSeek, что у AI-импорта программ, и тот же выключатель. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(HistoryImportProperties.class)
public class HistoryImportConfiguration {
    @Bean
    HistoryImportModel historyImportModel(HistoryImportProperties properties, ObjectMapper json,
            @Value("${sizylift.imports.enabled:false}") boolean enabled,
            @Value("${sizylift.imports.deepseek.api-key:}") String key,
            @Value("${sizylift.imports.deepseek.url:https://api.deepseek.com}") String url,
            @Value("${sizylift.imports.deepseek.model:deepseek-flash}") String model) {
        if (!enabled || key.isBlank()) return new HistoryImportModel() {
            @Override public Reply complete(String instructions, String message) {
                throw HistoryImportFailure.disabled();
            }
            @Override public boolean available() { return false; }
        };
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(properties.timeout());
        return new DeepSeekHistoryModel(RestClient.builder().requestFactory(factory), json, key, url, model,
                properties.maxOutputTokens());
    }
}
