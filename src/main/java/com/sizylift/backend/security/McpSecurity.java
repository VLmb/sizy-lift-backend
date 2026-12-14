package com.sizylift.backend.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty("sizylift.mcp.resource")
public class McpSecurity {
    public static final String CLIENT = "sizylift-chatgpt";
    public static final String READ = "sizylift.read";
    public static final String WRITE = "sizylift.write";
    public static final String PATH = "/mcp";
    public static final String METADATA = "/.well-known/oauth-protected-resource";

    @Bean
    @Order(1)
    SecurityFilterChain metadataChain(HttpSecurity http) throws Exception {
        // Отдаём фиксированный публичный URL за прокси, не вычисляем его из Host запроса.
        return http.securityMatcher(METADATA, METADATA + PATH)
                .authorizeHttpRequests(a -> a.anyRequest().permitAll())
                .requestCache(AbstractHttpConfigurer::disable).build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain mcpChain(HttpSecurity http,
            @Value("${sizylift.mcp.resource}") String resource,
            @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer,
            @Value("${spring.security.oauth2.resourceserver.jwt.jwk-set-uri}") String keys) throws Exception {
        var decoder = NimbusJwtDecoder.withJwkSetUri(keys).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(issuer),
                jwt -> jwt.getAudience() != null && jwt.getAudience().contains(resource)
                        && CLIENT.equals(jwt.getClaimAsString("azp")) && jwt.getExpiresAt() != null
                        && jwt.getSubject() != null && "Bearer".equals(jwt.getClaimAsString("typ"))
                        ? OAuth2TokenValidatorResult.success()
                        : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"))));
        String challenge = "Bearer resource_metadata=\"" + resource.substring(0, resource.length() - PATH.length())
                + METADATA + PATH + "\", scope=\"" + READ + "\"";
        return http.securityMatcher(PATH)
                .authorizeHttpRequests(a -> a.anyRequest().hasAuthority("SCOPE_" + READ))
                .oauth2ResourceServer(o -> o.jwt(j -> j.decoder(decoder))
                        .authenticationEntryPoint((req, res, ex) -> {
                            res.setHeader("WWW-Authenticate", challenge);
                            res.setStatus(401);
                        }))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterAfter(new ApiBodyLimitFilter(), AuthorizationFilter.class)
                .requestCache(AbstractHttpConfigurer::disable).csrf(AbstractHttpConfigurer::disable).build();
    }
}
