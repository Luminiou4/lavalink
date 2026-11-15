package com.sedmelluq.discord.lavaplayer.tools;

public class FriendlyException extends RuntimeException {
    public enum Severity {
        COMMON,
        SUSPICIOUS,
        FAULT
    }

    public final Severity severity;

    public FriendlyException(String message, Severity severity, Throwable cause) {
        super(message, cause);
        this.severity = severity;
    }
}
