package com.snoak.py;

import java.util.Set;

/**
 * Opt-in networking for scripts. Disabled by default; when enabled scripts get a {@code net} object with
 * in-process channels and, for allow-listed hosts only, HTTP requests.
 *
 * @param enabled               expose {@code net} to scripts
 * @param allowedHosts          exact hosts or {@code *.suffix} patterns reachable over HTTP (empty = no HTTP)
 * @param allowHttp             permit plain http:// in addition to https://
 * @param allowPrivateAddresses permit hosts resolving to loopback/private/link-local addresses
 * @param maxRequests           HTTP requests per script run
 * @param maxResponseBytes      response body cap
 * @param timeoutMillis         per-request timeout (also bounded by the run's remaining time)
 * @param maxChannels           channels per script run
 * @param maxChannelSize        queued items per channel
 */
public record NetPolicy(boolean enabled, Set<String> allowedHosts, boolean allowHttp, boolean allowPrivateAddresses,
                        int maxRequests, long maxResponseBytes, long timeoutMillis, int maxChannels, int maxChannelSize) {
    public NetPolicy {
        allowedHosts = Set.copyOf(allowedHosts);
    }

    public static NetPolicy disabled() {
        return new NetPolicy(false, Set.of(), false, false, 10, 1_048_576L, 5_000L, 64, 10_000);
    }

    /** Channels only; no network I/O. */
    public static NetPolicy channelsOnly() { return disabled().withEnabled(true); }

    /** Channels plus HTTPS to the given hosts. */
    public static NetPolicy allow(String... hosts) { return channelsOnly().withAllowedHosts(Set.of(hosts)); }

    public NetPolicy withEnabled(boolean v) {
        return new NetPolicy(v, allowedHosts, allowHttp, allowPrivateAddresses, maxRequests, maxResponseBytes, timeoutMillis, maxChannels, maxChannelSize);
    }

    public NetPolicy withAllowedHosts(Set<String> v) {
        return new NetPolicy(enabled, v, allowHttp, allowPrivateAddresses, maxRequests, maxResponseBytes, timeoutMillis, maxChannels, maxChannelSize);
    }

    public NetPolicy withAllowHttp(boolean v) {
        return new NetPolicy(enabled, allowedHosts, v, allowPrivateAddresses, maxRequests, maxResponseBytes, timeoutMillis, maxChannels, maxChannelSize);
    }

    public NetPolicy withAllowPrivateAddresses(boolean v) {
        return new NetPolicy(enabled, allowedHosts, allowHttp, v, maxRequests, maxResponseBytes, timeoutMillis, maxChannels, maxChannelSize);
    }

    public NetPolicy withMaxRequests(int v) {
        return new NetPolicy(enabled, allowedHosts, allowHttp, allowPrivateAddresses, v, maxResponseBytes, timeoutMillis, maxChannels, maxChannelSize);
    }

    public NetPolicy withMaxResponseBytes(long v) {
        return new NetPolicy(enabled, allowedHosts, allowHttp, allowPrivateAddresses, maxRequests, v, timeoutMillis, maxChannels, maxChannelSize);
    }

    public NetPolicy withTimeoutMillis(long v) {
        return new NetPolicy(enabled, allowedHosts, allowHttp, allowPrivateAddresses, maxRequests, maxResponseBytes, v, maxChannels, maxChannelSize);
    }
}
