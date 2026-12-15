package ca.joaoborges.finance.discovery;

import ca.joaoborges.finance.config.RestClientConfig;
import org.apache.hc.client5.http.ConnectTimeoutException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.SocketTimeoutException;
import java.util.List;

/**
 * Asks Claude, with web search, which merchant a statement descriptor belongs to.
 * Exceptions never carry the request or the response body.
 */
@Component
public class ClaudeMerchantClient {

    private static final String API_VERSION = "2026-10-21";
    private static final int MAX_RESUMES = 3;
    private static final int OVERLOADED = 529;

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final DiscoveryProperties properties;

    // Explicit constructor: Lombok doesn't copy the @Qualifier to the parameter.
    public ClaudeMerchantClient(@Qualifier(RestClientConfig.SLOW_RESPONSE) final RestTemplate restTemplate,
                                final ObjectMapper objectMapper,
                                final DiscoveryProperties properties) {
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    /** @throws MerchantLookupException when there is no answer to act on or remember */
    public MerchantAnswer lookUp(final StatementDescriptor descriptor) {
        final ObjectNode request = ClaudeLookupRequest.firstTurn(properties.model(), descriptor);
        final LookupTranscript transcript = new LookupTranscript();
        for (int resumes = 0; resumes <= MAX_RESUMES; resumes++) {
            final JsonNode response = post(request);
            final JsonNode content = response.path("content");
            final String stopReason = response.path("stop_reason").asString("");
            switch (stopReason) {
                case "tool_use", "end_turn" -> {
                    transcript.add(content);
                    return transcript.answer();
                }
                case "pause_turn" -> {
                    transcript.add(content);
                    ClaudeLookupRequest.resume(request, content);
                }
                default -> throw new MerchantLookupException("Claude stopped with " + stopReason, false);
            }
        }
        throw new MerchantLookupException("Claude was still paused after " + MAX_RESUMES + " resumes", false);
    }

    private JsonNode post(final ObjectNode request) {
        final HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
        headers.set("x-api-key", properties.apiKey());
        headers.set("anthropic-version", API_VERSION);
        try {
            final byte[] body = restTemplate.postForObject(properties.apiUrl(),
                    new HttpEntity<>(objectMapper.writeValueAsBytes(request), headers), byte[].class);
            return parse(body);
        } catch (final RestClientResponseException rejected) {
            // Not passed on as the cause: its message quotes the response body.
            throw rejection(rejected);
        } catch (final ResourceAccessException unreachable) {
            throw new MerchantLookupException("Claude API did not answer", !isSlowAnswer(unreachable), unreachable);
        } catch (final RestClientException wrapped) {
            throw new MerchantLookupException("Claude API call failed", false, wrapped);
        }
    }

    private JsonNode parse(final byte[] body) {
        if (body == null) {
            throw new MerchantLookupException("Claude API sent an empty response", false);
        }
        try {
            return objectMapper.readTree(body);
        } catch (final JacksonException ignored) {
            // Not passed on as the cause: its message can quote the response body.
            throw new MerchantLookupException("Claude API sent something other than JSON", false);
        }
    }

    /**
     * Every lookup sends the same request around a different text, so a 4xx (key,
     * credit, permission, model, web search turned off, rate limit) would repeat
     * for all of them. The API asks clients not to tell causes apart by message.
     */
    private MerchantLookupException rejection(final RestClientResponseException rejected) {
        final int status = rejected.getStatusCode().value();
        final boolean stopsRun = rejected.getStatusCode().is4xxClientError() || status == OVERLOADED;
        return new MerchantLookupException("Claude API answered HTTP " + status + errorType(rejected), stopsRun);
    }

    private String errorType(final RestClientResponseException rejected) {
        try {
            final JsonNode error = objectMapper.readTree(rejected.getResponseBodyAsByteArray()).path("error");
            final String code = error.path("details").path("error_code").asString("");
            return " " + error.path("type").asString("") + (code.isEmpty() ? "" : " (" + code + ")");
        } catch (final JacksonException ignored) {
            return "";
        }
    }

    /** Connected but too slow: that says nothing about the next lookup. */
    private boolean isSlowAnswer(final ResourceAccessException unreachable) {
        return unreachable.getCause() instanceof SocketTimeoutException
                && !(unreachable.getCause() instanceof ConnectTimeoutException);
    }

}
