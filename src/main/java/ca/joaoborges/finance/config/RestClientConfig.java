package ca.joaoborges.finance.config;

import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.core5.util.Timeout;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

/**
 * Shared {@link RestTemplate} for outbound API calls, backed by Apache
 * HttpClient 5 with sane connect/response timeouts so a slow upstream can't
 * stall a request thread indefinitely.
 */
@Configuration
public class RestClientConfig {

    /** Qualifier of the bean for APIs that take minutes to answer; for background threads only. */
    public static final String SLOW_RESPONSE = "slowResponseRestTemplate";

    @Bean
    @Primary
    public RestTemplate restTemplate() {
        return build(HttpClients.custom(), Timeout.ofSeconds(60));
    }

    /**
     * A Claude turn with web searches can take minutes before its first byte. No
     * automatic retries, so a rate limit reaches the caller right away.
     */
    @Bean(SLOW_RESPONSE)
    public RestTemplate slowResponseRestTemplate() {
        return build(HttpClients.custom().disableAutomaticRetries(), Timeout.ofMinutes(5));
    }

    private RestTemplate build(final HttpClientBuilder clientBuilder, final Timeout responseTimeout) {
        final RequestConfig requestConfig = RequestConfig.custom()
                .setConnectTimeout(Timeout.ofSeconds(15))
                .setResponseTimeout(responseTimeout)
                .build();
        final CloseableHttpClient httpClient = clientBuilder
                .setDefaultRequestConfig(requestConfig)
                // Don't advertise brotli/gzip: avoids a brotli4j native-lib dependency
                // and keeps responses plain for the small payloads we fetch.
                .disableContentCompression()
                .build();
        final HttpComponentsClientHttpRequestFactory factory =
                new HttpComponentsClientHttpRequestFactory(httpClient);
        return new RestTemplate(factory);
    }

}
