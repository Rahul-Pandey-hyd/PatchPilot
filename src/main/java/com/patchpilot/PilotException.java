package com.patchpilot;

public class PilotException extends RuntimeException {

    private final int status;

    public PilotException(final String message, final int status) {
        super(message);
        this.status = status;
    }

    public int status() {
        return status;
    }
}
