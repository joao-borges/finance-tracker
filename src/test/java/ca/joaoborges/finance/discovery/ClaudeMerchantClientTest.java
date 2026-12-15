package ca.joaoborges.finance.discovery;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestTemplate;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.http.HttpMethod.POST;

class ClaudeMerchantClientTest {

    private static final String ENDPOINT = "https://api.test/v1/messages";
    private static final String SHOP_URL = "https://shop.com/";
    private static final StatementDescriptor DESCRIPTOR = new StatementDescriptor("TIM HORTONS 4521", null);

    private RestTemplate restTemplate;
    private MockRestServiceServer server;
    private ClaudeMerchantClient client;

    @BeforeEach
    void setUp() {
        restTemplate = new RestTemplate();
        server = MockRestServiceServer.bindTo(restTemplate).build();
        client = new ClaudeMerchantClient(restTemplate, new ObjectMapper(),
                new DiscoveryProperties("test-key", "claude-test", 10, ENDPOINT));
    }

    private static String response(final String stopReason, final String... blocks) {
        return "{\"stop_reason\":\"" + stopReason + "\",\"content\":[" + String.join(",", blocks) + "]}";
    }

    private static String searchUse(final String id) {
        return "{\"type\":\"server_tool_use\",\"id\":\"" + id + "\",\"name\":\"web_search\",\"input\":{\"query\":\"shop\"}}";
    }

    private static String searchResult(final String id, final String url) {
        return "{\"type\":\"web_search_tool_result\",\"tool_use_id\":\"" + id + "\",\"content\":"
                + "[{\"type\":\"web_search_result\",\"url\":\"" + url + "\",\"title\":\"Shop\"}]}";
    }

    private static String text() {
        return "{\"type\":\"text\",\"text\":\"Searching.\"}";
    }

    private static String report(final boolean found) {
        return "{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"report_merchant\",\"input\":"
                + "{\"found\":" + found + ",\"name\":\"Shop\",\"website\":\"" + SHOP_URL + "\",\"reason\":\"official\"}}";
    }

    private void respondWith(final String body) {
        server.expect(requestTo(ENDPOINT))
                .andExpect(method(POST))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
    }

    @Test
    void toolUseAnswerIsReturned() {
        respondWith(response("tool_use", searchUse("srv1"), searchResult("srv1", SHOP_URL), report(true)));

        final MerchantAnswer answer = client.lookUp(DESCRIPTOR);

        assertTrue(answer.found());
        assertEquals("Shop", answer.name());
        assertEquals(SHOP_URL, answer.website());
        assertEquals("official", answer.reason());
        assertEquals(List.of(SHOP_URL), answer.searchedUrls());
        server.verify();
    }

    @Test
    void endTurnAnswerIsReturned() {
        respondWith(response("end_turn", searchUse("srv1"), searchResult("srv1", SHOP_URL), report(false)));

        final MerchantAnswer answer = client.lookUp(DESCRIPTOR);

        assertFalse(answer.found());
        server.verify();
    }

    @Test
    void pauseTurnIsResumedThenAnswered() {
        respondWith(response("pause_turn", searchUse("srv1"), searchResult("srv1", SHOP_URL), text()));
        server.expect(requestTo(ENDPOINT))
                .andExpect(method(POST))
                .andExpect(content().string(containsString("\"srv1\"")))
                .andRespond(withSuccess(response("end_turn", report(true)), MediaType.APPLICATION_JSON));

        final MerchantAnswer answer = client.lookUp(DESCRIPTOR);

        assertTrue(answer.found());
        assertEquals(List.of(SHOP_URL), answer.searchedUrls());
        server.verify();
    }

    @Test
    void pauseTurnThatNeverEndsStopsAfterTheResumeCap() {
        server.expect(ExpectedCount.times(4), requestTo(ENDPOINT))
                .andExpect(method(POST))
                .andRespond(withSuccess(response("pause_turn", text()), MediaType.APPLICATION_JSON));

        final MerchantLookupException failure = assertThrows(MerchantLookupException.class,
                () -> client.lookUp(DESCRIPTOR));

        assertTrue(failure.getMessage().contains("still paused"));
        assertFalse(failure.isStopsRun());
        server.verify();
    }

    @Test
    void refusalThrows() {
        respondWith(response("refusal", text()));

        final MerchantLookupException failure = assertThrows(MerchantLookupException.class,
                () -> client.lookUp(DESCRIPTOR));

        assertEquals("Claude stopped with refusal", failure.getMessage());
        assertFalse(failure.isStopsRun());
    }

    @Test
    void maxTokensThrows() {
        respondWith(response("max_tokens", text()));

        final MerchantLookupException failure = assertThrows(MerchantLookupException.class,
                () -> client.lookUp(DESCRIPTOR));

        assertEquals("Claude stopped with max_tokens", failure.getMessage());
        assertFalse(failure.isStopsRun());
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 429, 529})
    void clientRejectionsAndOverloadStopTheRun(final int status) {
        server.expect(requestTo(ENDPOINT))
                .andRespond(withStatus(HttpStatusCode.valueOf(status))
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"type\":\"error\",\"error\":{\"type\":\"some_error\",\"message\":\"nope\"}}"));

        final MerchantLookupException failure = assertThrows(MerchantLookupException.class,
                () -> client.lookUp(DESCRIPTOR));

        assertTrue(failure.isStopsRun());
    }

    @Test
    void serverErrorDoesNotStopTheRun() {
        server.expect(requestTo(ENDPOINT))
                .andRespond(withStatus(HttpStatusCode.valueOf(500))
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"type\":\"error\",\"error\":{\"type\":\"api_error\",\"message\":\"oops\"}}"));

        final MerchantLookupException failure = assertThrows(MerchantLookupException.class,
                () -> client.lookUp(DESCRIPTOR));

        assertFalse(failure.isStopsRun());
    }

    @Test
    void errorMessageHoldsNeitherTheKeyNorTheResponseBody() {
        server.expect(requestTo(ENDPOINT))
                .andRespond(withStatus(HttpStatusCode.valueOf(401))
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\","
                                + "\"message\":\"invalid key sk-leak-me\"}}"));

        final MerchantLookupException failure = assertThrows(MerchantLookupException.class,
                () -> client.lookUp(DESCRIPTOR));

        assertEquals("Claude API answered HTTP 401 authentication_error", failure.getMessage());
        assertFalse(failure.getMessage().contains("test-key"));
        assertFalse(failure.getMessage().contains("sk-leak-me"));
        assertNull(failure.getCause());
    }

    @Test
    void requestCarriesApiKeyAndApiVersionHeaders() {
        server.expect(requestTo(ENDPOINT))
                .andExpect(header("x-api-key", "test-key"))
                .andExpect(header("anthropic-version", "2026-10-21"))
                .andRespond(withSuccess(response("end_turn", report(false)), MediaType.APPLICATION_JSON));

        client.lookUp(DESCRIPTOR);

        server.verify();
    }
}
