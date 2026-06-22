package org.unibl.etf.invoice.watcher.tcp;

public class ParserCommunicationException extends Exception {
    private boolean logged;

    public ParserCommunicationException(String message) {
        super(message);
    }

    public ParserCommunicationException(String message, Throwable cause) {
        super(message, cause);
    }

    boolean isLogged() {
        return logged;
    }

    void markLogged() {
        this.logged = true;
    }
}
