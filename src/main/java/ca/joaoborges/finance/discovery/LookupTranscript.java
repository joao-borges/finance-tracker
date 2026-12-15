package ca.joaoborges.finance.discovery;

import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Collects what one lookup's responses contained, across every resume of a paused
 * turn: the pages the searches returned, whether any search worked, and the
 * reported merchant.
 */
final class LookupTranscript {

    private final List<String> searchedUrls = new ArrayList<>();
    private final Set<String> waitingSearches = new HashSet<>();
    private boolean searchSucceeded;
    private boolean searchFailed;
    private JsonNode report;

    void add(final JsonNode content) {
        for (final JsonNode block : content) {
            switch (block.path("type").asString("")) {
                case "server_tool_use" -> waitingSearches.add(block.path("id").asString(""));
                case "web_search_tool_result" -> addSearchResult(block);
                case "tool_use" -> {
                    if (report == null && ClaudeLookupRequest.REPORT_TOOL.equals(block.path("name").asString(""))) {
                        report = block.path("input");
                    }
                }
                default -> {
                    // Text and thinking carry nothing the lookup needs.
                }
            }
        }
    }

    /**
     * The final answer; no report means not found. Throws when a search broke or
     * never finished, and when the report claims a merchant although no search
     * succeeded: such a claim can't pass the gate, and remembering either outcome
     * for that text would be wrong. A not-found report without a search is returned.
     */
    MerchantAnswer answer() {
        if (!searchSucceeded && (searchFailed || !waitingSearches.isEmpty())) {
            throw new MerchantLookupException("no web search completed", false);
        }
        if (report == null) {
            return new MerchantAnswer(false, "", "", "no merchant was reported", List.copyOf(searchedUrls));
        }
        final boolean found = report.path("found").asBoolean(false);
        if (found && !searchSucceeded) {
            throw new MerchantLookupException("merchant reported as found without a successful web search", false);
        }
        return new MerchantAnswer(
                found,
                report.path("name").asString(""),
                report.path("website").asString(""),
                report.path("reason").asString(""),
                List.copyOf(searchedUrls));
    }

    /** A search that worked has a list of results, possibly empty; one that failed has an error object. */
    private void addSearchResult(final JsonNode block) {
        waitingSearches.remove(block.path("tool_use_id").asString(""));
        final JsonNode results = block.path("content");
        if (!results.isArray()) {
            searchFailed = true;
            return;
        }
        searchSucceeded = true;
        for (final JsonNode result : results) {
            searchedUrls.add(result.path("url").asString(""));
        }
    }

}
