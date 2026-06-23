package org.unibl.etf.invoice.approvalclient.messaging;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

final class RabbitMqPendingDeliverySettlement implements PendingDeliverySettlement {
    private final PendingSettlementChannel channel;
    private final long deliveryTag;
    private final Object channelLock;
    private final AtomicBoolean settled = new AtomicBoolean(false);

    RabbitMqPendingDeliverySettlement(PendingSettlementChannel channel, long deliveryTag, Object channelLock) {
        this.channel = Objects.requireNonNull(channel, "channel must not be null");
        this.deliveryTag = deliveryTag;
        this.channelLock = Objects.requireNonNull(channelLock, "channelLock must not be null");
    }

    @Override
    public void acknowledge() throws PendingDeliverySettlementException {
        if (!settled.compareAndSet(false, true)) {
            throw new PendingDeliverySettlementException("Pending delivery has already been settled");
        }
        try {
            synchronized (channelLock) {
                channel.basicAck(deliveryTag, false);
            }
        } catch (IOException e) {
            settled.set(false);
            throw new PendingDeliverySettlementException("Could not acknowledge pending delivery", e);
        }
    }

    @Override
    public void reject(boolean requeue) throws PendingDeliverySettlementException {
        if (!settled.compareAndSet(false, true)) {
            throw new PendingDeliverySettlementException("Pending delivery has already been settled");
        }
        try {
            synchronized (channelLock) {
                channel.basicNack(deliveryTag, false, requeue);
            }
        } catch (IOException e) {
            settled.set(false);
            throw new PendingDeliverySettlementException("Could not reject pending delivery", e);
        }
    }

    interface PendingSettlementChannel {
        void basicAck(long deliveryTag, boolean multiple) throws IOException;

        void basicNack(long deliveryTag, boolean multiple, boolean requeue) throws IOException;
    }
}
