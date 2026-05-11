package com.pdfsub;

import com.fasterxml.jackson.databind.JsonNode;

/** Thrown for non-2xx responses from the PDFSub API. */
public class PDFSubHttpException extends PDFSubException {
    private final int status;
    private final String code;
    private final String requestId;
    private final Integer retryAfterSeconds;
    private final JsonNode body;

    public PDFSubHttpException(String message, int status, String code, String requestId,
                                Integer retryAfterSeconds, JsonNode body) {
        super(message);
        this.status = status;
        this.code = code;
        this.requestId = requestId;
        this.retryAfterSeconds = retryAfterSeconds;
        this.body = body;
    }

    public int status() { return status; }
    public String code() { return code; }
    public String requestId() { return requestId; }
    public Integer retryAfterSeconds() { return retryAfterSeconds; }
    public JsonNode body() { return body; }
}
