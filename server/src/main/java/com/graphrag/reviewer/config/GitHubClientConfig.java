package com.graphrag.reviewer.config;

import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClient;

/**
 * Builds the {@link RestClient} used for every GitHub REST call.
 *
 * <p>Redirects are followed because the zipball endpoint answers with a 302 to {@code codeload.github.com}.
 * The token is attached as a default header only when configured, so public repositories still work
 * without one. The User-Agent is a generic client name (GitHub requires one) and carries no personal data.
 */
@Configuration(proxyBeanMethods = false)
public class GitHubClientConfig {

    public static final String API_VERSION = "2022-11-28";

    @Bean
    RestClient gitHubRestClient(RestClient.Builder builder, GitHubProperties properties) {
        ClientHttpRequestFactorySettings settings = ClientHttpRequestFactorySettings.defaults()
                .withConnectTimeout(properties.connectTimeout())
                .withReadTimeout(properties.readTimeout())
                .withRedirects(ClientHttpRequestFactorySettings.Redirects.FOLLOW);
        RestClient.Builder configured = builder.clone()
                .baseUrl(properties.apiUrl())
                .requestFactory(ClientHttpRequestFactoryBuilder.jdk().build(settings))
                .defaultHeader(HttpHeaders.ACCEPT, "application/vnd.github+json")
                .defaultHeader("X-GitHub-Api-Version", API_VERSION)
                .defaultHeader(HttpHeaders.USER_AGENT, "graphrag-pr-reviewer");
        if (properties.hasToken()) {
            configured.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + properties.token());
        }
        return configured.build();
    }
}
