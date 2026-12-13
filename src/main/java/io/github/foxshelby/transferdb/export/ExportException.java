package io.github.foxshelby.transferdb.export;

/** User-facing export failure with a readable message. */
public class ExportException extends RuntimeException {

    public ExportException(String message) {
        super(message);
    }

    public ExportException(String message, Throwable cause) {
        super(message, cause);
    }
}
