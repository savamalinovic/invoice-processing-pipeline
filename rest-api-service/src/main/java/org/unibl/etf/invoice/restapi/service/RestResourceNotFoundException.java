package org.unibl.etf.invoice.restapi.service;

public final class RestResourceNotFoundException extends RestApiServiceException {
    private static final long serialVersionUID = 1L;

    public RestResourceNotFoundException(String message) {
        super(message);
    }
}
