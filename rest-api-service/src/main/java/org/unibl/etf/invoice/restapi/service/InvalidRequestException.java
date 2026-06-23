package org.unibl.etf.invoice.restapi.service;

public final class InvalidRequestException extends RestApiServiceException {
    private static final long serialVersionUID = 1L;

    public InvalidRequestException(String message) {
        super(message);
    }

    public InvalidRequestException(String message, Throwable cause) {
        super(message, cause);
    }
}
