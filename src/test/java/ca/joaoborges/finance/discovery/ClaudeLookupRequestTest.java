package ca.joaoborges.finance.discovery;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClaudeLookupRequestTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static ObjectNode firstTurn(final StatementDescriptor descriptor) {
        return ClaudeLookupRequest.firstTurn("claude-test", descriptor);
    }

    @Test
    void carriesModelAndMediumEffort() {
        final ObjectNode request = firstTurn(new StatementDescriptor("TIM HORTONS 4521", null));

        assertEquals("claude-test", request.path("model").asString());
        assertEquals("medium", request.path("output_config").path("effort").asString());
    }

    @Test
    void declaresStrictReportToolAndDirectWebSearchWithThreeUses() {
        final JsonNode tools = firstTurn(new StatementDescriptor("TIM HORTONS 4521", null)).path("tools");

        assertEquals(2, tools.size());
        final JsonNode search = tools.get(0);
        assertEquals("web_search_20260318", search.path("type").asString());
        assertEquals("web_search", search.path("name").asString());
        assertEquals(3, search.path("max_uses").asInt());
        assertEquals("direct", search.path("allowed_callers").get(0).asString());
        final JsonNode report = tools.get(1);
        assertEquals("report_merchant", report.path("name").asString());
        assertTrue(report.path("strict").asBoolean());
        assertFalse(report.path("input_schema").path("additionalProperties").asBoolean(true));
        assertEquals(4, report.path("input_schema").path("required").size());
    }

    @Test
    void toolChoiceIsAuto() {
        final ObjectNode request = firstTurn(new StatementDescriptor("TIM HORTONS 4521", null));

        assertEquals("auto", request.path("tool_choice").path("type").asString());
    }

    @Test
    void omitsThinkingAndTemperatureFields() {
        final ObjectNode request = firstTurn(new StatementDescriptor("TIM HORTONS 4521", null));

        assertFalse(request.has("thinking"));
        assertFalse(request.has("temperature"));
    }

    @Test
    void sendsPayeeOnlyWhenPresent() {
        final String withoutPayee = firstTurn(new StatementDescriptor("TIM HORTONS", null))
                .path("messages").get(0).path("content").asString();
        final String withPayee = firstTurn(new StatementDescriptor("TIM HORTONS", "Tim Hortons"))
                .path("messages").get(0).path("content").asString();

        assertEquals("<statement_text>TIM HORTONS</statement_text>", withoutPayee);
        assertEquals("<statement_text>TIM HORTONS</statement_text>\n<payee>Tim Hortons</payee>", withPayee);
    }

    @Test
    void resumeAppendsPausedContentUnchanged() {
        final ObjectNode request = firstTurn(new StatementDescriptor("TIM HORTONS", null));
        final JsonNode paused = MAPPER.readTree("[{\"type\":\"server_tool_use\",\"id\":\"srv1\",\"name\":\"web_search\"}]");

        ClaudeLookupRequest.resume(request, paused);

        final JsonNode messages = request.path("messages");
        assertEquals(2, messages.size());
        assertEquals("assistant", messages.get(1).path("role").asString());
        assertEquals(paused, messages.get(1).path("content"));
    }
}
