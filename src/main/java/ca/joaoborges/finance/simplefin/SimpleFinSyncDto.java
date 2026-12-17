package ca.joaoborges.finance.simplefin;

import ca.joaoborges.finance.ingest.ImportRunDto;

import java.util.List;

/**
 * Outcome of one sync request: the recorded run, plus what kept it from being
 * complete. {@code bridgeIssues} are the bridge's own error texts and
 * {@code staleAccounts} the accounts whose data is over 48 hours old, each with
 * how far it reaches; neither is
 * stored, so this response is the only place the UI gets them.
 */
public record SimpleFinSyncDto(ImportRunDto run, List<String> bridgeIssues, List<String> staleAccounts) {
}
