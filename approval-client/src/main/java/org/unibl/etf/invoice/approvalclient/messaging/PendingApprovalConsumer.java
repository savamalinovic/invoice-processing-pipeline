package org.unibl.etf.invoice.approvalclient.messaging;

public interface PendingApprovalConsumer extends AutoCloseable {
    void start() throws PendingApprovalConsumerException;

    @Override
    void close();
}
