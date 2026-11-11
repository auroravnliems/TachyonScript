package dev.tachyonscript.security;

import java.io.IOException;
import java.time.Duration;

/** Safe transport/protocol reasons: never retain remote response bodies, endpoints or credentials. */
final class ReviewFailure extends IOException {
    private final Duration retryAfter;
    private final boolean oversized;
    private final boolean rateLimited;

    ReviewFailure(String reason) { this(reason, Duration.ZERO, false, false); }

    private ReviewFailure(String reason, Duration retryAfter, boolean oversized, boolean rateLimited) {
        super(reason);
        this.retryAfter = retryAfter;
        this.oversized = oversized;
        this.rateLimited = rateLimited;
    }

    /**
     * The request for this one script cannot fit the configured or provider limits. It is not a
     * provider outage: other scripts are still reviewed, and this revision is not sent again.
     */
    static ReviewFailure oversized(String reason) { return new ReviewFailure(reason, Duration.ZERO, true, false); }

    /** How long the provider asked to wait before the next request, or zero. */
    Duration retryAfter() { return retryAfter; }

    boolean oversized() { return oversized; }

    /** The provider's rate limit (HTTP 429): an exhausted quota that waiting restores, unlike a bad key or no credits. */
    boolean rateLimited() { return rateLimited; }

    static ReviewFailure status(int status) { return status(status, Duration.ZERO); }

    static ReviewFailure status(int status, Duration retryAfter) {
        if (status == 413) {
            return oversized("HTTP 413; the request is larger than the provider accepts (some providers count "
                    + "security.ai.max-output-tokens as well); lower security.ai.max-request-bytes or max-output-tokens.");
        }
        String hint = switch (status) {
            case 401, 403 -> "check the API key and provider permissions";
            case 402 -> "check provider credits and the output-token budget";
            case 404 -> "check the configured endpoint and model";
            case 429 -> "provider rate limit reached";
            default -> status >= 500 ? "provider temporarily unavailable" : "provider rejected the request";
        };
        return new ReviewFailure("HTTP " + status + "; " + hint + ".", retryAfter, false, status == 429);
    }
}
