package com.hookprism.model;

public class ChaosConfig {

    private boolean enabled = false;
    private int statusCode = 200;
    private String responseBody = "OK";
    private int delayMs = 0;
    private double failureRate = 0.0;
    private int failureStatusCode = 500;
    private String failureResponseBody;

    public static ChaosConfig defaultConfig() {
        return new ChaosConfig();
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getStatusCode() {
        return statusCode;
    }

    public void setStatusCode(int statusCode) {
        this.statusCode = statusCode;
    }

    public String getResponseBody() {
        return responseBody;
    }

    public void setResponseBody(String responseBody) {
        this.responseBody = responseBody;
    }

    public int getDelayMs() {
        return delayMs;
    }

    public void setDelayMs(int delayMs) {
        this.delayMs = delayMs;
    }

    public double getFailureRate() {
        return failureRate;
    }

    public void setFailureRate(double failureRate) {
        this.failureRate = failureRate;
    }

    public int getFailureStatusCode() {
        return failureStatusCode;
    }

    public void setFailureStatusCode(int failureStatusCode) {
        this.failureStatusCode = failureStatusCode;
    }

    public String getFailureResponseBody() {
        return failureResponseBody;
    }

    public void setFailureResponseBody(String failureResponseBody) {
        this.failureResponseBody = failureResponseBody;
    }
}
