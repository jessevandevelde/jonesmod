package dev.jesse.jonesmod.api;

public final class ApiFailure extends RuntimeException {
    private final int status;
    private final int retryAfter;

    public ApiFailure(int status, int retryAfter) {
        super("jonesmod API returned HTTP " + status);
        this.status = status;
        this.retryAfter = retryAfter;
    }

    public int status() {
        return status;
    }

    public int retryAfter() {
        return retryAfter;
    }
}
