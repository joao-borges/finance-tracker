package ca.joaoborges.finance.discovery;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LookupTranscriptTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode contentOf(final String... blocks) {
        return MAPPER.readTree("[" + String.join(",", blocks) + "]");
    }

    private static String searchUse(final String id) {
        return "{\"type\":\"server_tool_use\",\"id\":\"" + id + "\",\"name\":\"web_search\",\"input\":{\"query\":\"shop\"}}";
    }

    private static String searchResults(final String id, final String resultsArray) {
        return "{\"type\":\"web_search_tool_result\",\"tool_use_id\":\"" + id + "\",\"content\":" + resultsArray + "}";
    }

    private static String searchResult(final String id, final String url) {
        return searchResults(id, "[{\"type\":\"web_search_result\",\"url\":\"" + url + "\",\"title\":\"Shop\"}]");
    }

    private static String searchError(final String id) {
        return "{\"type\":\"web_search_tool_result\",\"tool_use_id\":\"" + id
                + "\",\"content\":{\"type\":\"web_search_tool_result_error\",\"error_code\":\"unavailable\"}}";
    }

    private static String report(final boolean found) {
        return "{\"type\":\"tool_use\",\"id\":\"toolu_1\",\"name\":\"report_merchant\",\"input\":"
                + "{\"found\":" + found + ",\"name\":\"Shop\",\"website\":\"https://shop.com/\",\"reason\":\"official\"}}";
    }

    @Test
    void resultArrivingInALaterResponseCountsForItsSearch() {
        final LookupTranscript transcript = new LookupTranscript();
        transcript.add(contentOf(searchUse("srv1")));
        transcript.add(contentOf(searchResult("srv1", "https://shop.com/"), report(true)));

        final MerchantAnswer answer = transcript.answer();

        assertTrue(answer.found());
        assertEquals(List.of("https://shop.com/"), answer.searchedUrls());
    }

    @Test
    void errorObjectOnlyThrows() {
        final LookupTranscript transcript = new LookupTranscript();
        transcript.add(contentOf(searchUse("srv1"), searchError("srv1")));

        final MerchantLookupException failure = assertThrows(MerchantLookupException.class, transcript::answer);

        assertFalse(failure.isStopsRun());
    }

    @Test
    void errorPlusASuccessfulSearchAnswers() {
        final LookupTranscript transcript = new LookupTranscript();
        transcript.add(contentOf(searchUse("srv1"), searchError("srv1")));
        transcript.add(contentOf(searchUse("srv2"), searchResult("srv2", "https://shop.com/"), report(true)));

        final MerchantAnswer answer = transcript.answer();

        assertTrue(answer.found());
    }

    @Test
    void searchStillWaitingForItsResultThrows() {
        final LookupTranscript transcript = new LookupTranscript();
        transcript.add(contentOf(searchUse("srv1")));

        assertThrows(MerchantLookupException.class, transcript::answer);
    }

    @Test
    void successfulSearchWithEmptyResultListGivesNoUrls() {
        final LookupTranscript transcript = new LookupTranscript();
        transcript.add(contentOf(searchUse("srv1"), searchResults("srv1", "[]"), report(false)));

        final MerchantAnswer answer = transcript.answer();

        assertFalse(answer.found());
        assertEquals(List.of(), answer.searchedUrls());
    }

    @Test
    void noReportIsNotFound() {
        final LookupTranscript transcript = new LookupTranscript();
        transcript.add(contentOf(searchUse("srv1"), searchResult("srv1", "https://shop.com/")));

        final MerchantAnswer answer = transcript.answer();

        assertFalse(answer.found());
        assertEquals("no merchant was reported", answer.reason());
    }

    @Test
    void foundWithoutAnySearchThrows() {
        final LookupTranscript transcript = new LookupTranscript();
        transcript.add(contentOf(report(true)));

        final MerchantLookupException failure = assertThrows(MerchantLookupException.class, transcript::answer);

        assertFalse(failure.isStopsRun());
    }

    @Test
    void notFoundWithoutAnySearchAnswers() {
        final LookupTranscript transcript = new LookupTranscript();
        transcript.add(contentOf(report(false)));

        final MerchantAnswer answer = transcript.answer();

        assertFalse(answer.found());
        assertEquals(List.of(), answer.searchedUrls());
    }
}
