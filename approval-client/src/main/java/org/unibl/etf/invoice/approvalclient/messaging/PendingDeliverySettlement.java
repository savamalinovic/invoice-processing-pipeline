package org.unibl.etf.invoice.approvalclient.messaging;

public interface PendingDeliverySettlement {
    void acknowledge() throws PendingDeliverySettlementException;

    void reject(boolean requeue) throws PendingDeliverySettlementException;
}
