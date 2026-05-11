package com.pdfsub;

/** Base exception for PDFSub SDK errors. */
public class PDFSubException extends RuntimeException {
    public PDFSubException(String message) {
        super(message);
    }
    public PDFSubException(String message, Throwable cause) {
        super(message, cause);
    }
}
