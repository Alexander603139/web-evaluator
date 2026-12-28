package com.webevaluator.core.exception;

public class SeedRunException extends RuntimeException {
    private final int status;
    private final String code;

    public SeedRunException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public int getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
