package ca.joaoborges.finance.discovery;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * Merchant discovery settings. Compose passes unset variables as empty strings,
 * so a blank value means "use the default" rather than "use nothing".
 *
 * @param apiKey           Anthropic API key; blank turns the whole feature off
 * @param model            Claude model id
 * @param maxLookupsPerRun how many API lookups one import may spend
 * @param apiUrl           Messages endpoint, only overridden to point at a stub
 */
@ConfigurationProperties("finance.discovery")
public record DiscoveryProperties(String apiKey, String model, Integer maxLookupsPerRun, String apiUrl) {

    static final String DEFAULT_MODEL = "claude-sonnet-5-5";
    static final int DEFAULT_MAX_LOOKUPS = 100;
    static final String DEFAULT_API_URL = "https://api.anthropic.com/v1/messages";

    public DiscoveryProperties {
        apiKey = StringUtils.hasText(apiKey) ? apiKey.trim() : "";
        model = StringUtils.hasText(model) ? model.trim() : DEFAULT_MODEL;
        maxLookupsPerRun = maxLookupsPerRun == null ? DEFAULT_MAX_LOOKUPS : maxLookupsPerRun;
        apiUrl = StringUtils.hasText(apiUrl) ? apiUrl.trim() : DEFAULT_API_URL;
    }

    public boolean enabled() {
        return !apiKey.isEmpty();
    }

    /** Leaves the key out, so a logged instance can't leak it. */
    @Override
    public String toString() {
        return "DiscoveryProperties[enabled=" + enabled() + ", model=" + model
                + ", maxLookupsPerRun=" + maxLookupsPerRun + "]";
    }

}
