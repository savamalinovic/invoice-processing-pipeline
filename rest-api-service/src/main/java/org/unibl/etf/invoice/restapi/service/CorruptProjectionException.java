package org.unibl.etf.invoice.restapi.service;

public final class CorruptProjectionException extends RestApiServiceException {
    private static final long serialVersionUID = 1L;

    public CorruptProjectionException(String message) {
        super(message);
    }

    public CorruptProjectionException(String message, Throwable cause) {
        super(message, cause);
    }
}
