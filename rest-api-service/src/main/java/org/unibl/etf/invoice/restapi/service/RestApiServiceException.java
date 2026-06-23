package org.unibl.etf.invoice.restapi.service;

public abstract class RestApiServiceException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    protected RestApiServiceException(String message) {
        super(message);
    }

    protected RestApiServiceException(String message, Throwable cause) {
        super(message, cause);
    }
}
