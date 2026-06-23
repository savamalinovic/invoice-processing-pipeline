package org.unibl.etf.invoice.restapi.service;

public final class RestServiceUnavailableException extends RestApiServiceException {
    private static final long serialVersionUID = 1L;

    public RestServiceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
