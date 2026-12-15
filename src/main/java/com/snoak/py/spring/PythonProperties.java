package com.snoak.py.spring;

import com.snoak.py.Limits;
import com.snoak.py.ResilientPythonExecutor;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Configuration under {@code snoak.python.*}. */
@ConfigurationProperties("snoak.python")
public class PythonProperties {
    private long maxSteps = Limits.defaults().maxSteps();
    private int maxCallDepth = Limits.defaults().maxCallDepth();
    private long maxMillis = Limits.defaults().maxMillis();
    private long maxOutputChars = Limits.defaults().maxOutputChars();
    private int maxSourceChars = 100_000;
    private final Web web = new Web();
    private final Resilience resilience = new Resilience();

    public Limits toLimits() {
        return Limits.defaults().withMaxSteps(maxSteps).withMaxCallDepth(maxCallDepth)
                .withMaxMillis(maxMillis).withMaxOutputChars(maxOutputChars);
    }

    public long getMaxSteps() { return maxSteps; }
    public void setMaxSteps(long v) { this.maxSteps = v; }
    public int getMaxCallDepth() { return maxCallDepth; }
    public void setMaxCallDepth(int v) { this.maxCallDepth = v; }
    public long getMaxMillis() { return maxMillis; }
    public void setMaxMillis(long v) { this.maxMillis = v; }
    public long getMaxOutputChars() { return maxOutputChars; }
    public void setMaxOutputChars(long v) { this.maxOutputChars = v; }
    public int getMaxSourceChars() { return maxSourceChars; }
    public void setMaxSourceChars(int v) { this.maxSourceChars = v; }
    public Web getWeb() { return web; }
    public Resilience getResilience() { return resilience; }

    public static class Web {
        /** Expose the REST endpoint. Off by default: it executes caller-supplied code, so secure it before enabling. */
        private boolean enabled = false;
        private String path = "/python/run";

        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean v) { this.enabled = v; }
        public String getPath() { return path; }
        public void setPath(String v) { this.path = v; }
    }

    /** Bulkhead, circuit breaker and retry settings ({@code snoak.python.resilience.*}). */
    public static class Resilience {
        private int maxConcurrent = 16;
        private long maxWaitMillis = 200;
        private int retryAttempts = 0;
        private long retryBackoffMillis = 100;
        private float failureRateThreshold = 50f;
        private int slidingWindow = 20;
        private long openSeconds = 30;

        public ResilientPythonExecutor.Config toConfig() {
            return new ResilientPythonExecutor.Config(maxConcurrent, Duration.ofMillis(maxWaitMillis), retryAttempts,
                    Duration.ofMillis(retryBackoffMillis), failureRateThreshold, slidingWindow, Duration.ofSeconds(openSeconds));
        }

        public int getMaxConcurrent() { return maxConcurrent; }
        public void setMaxConcurrent(int v) { this.maxConcurrent = v; }
        public long getMaxWaitMillis() { return maxWaitMillis; }
        public void setMaxWaitMillis(long v) { this.maxWaitMillis = v; }
        public int getRetryAttempts() { return retryAttempts; }
        public void setRetryAttempts(int v) { this.retryAttempts = v; }
        public long getRetryBackoffMillis() { return retryBackoffMillis; }
        public void setRetryBackoffMillis(long v) { this.retryBackoffMillis = v; }
        public float getFailureRateThreshold() { return failureRateThreshold; }
        public void setFailureRateThreshold(float v) { this.failureRateThreshold = v; }
        public int getSlidingWindow() { return slidingWindow; }
        public void setSlidingWindow(int v) { this.slidingWindow = v; }
        public long getOpenSeconds() { return openSeconds; }
        public void setOpenSeconds(long v) { this.openSeconds = v; }
    }
}
