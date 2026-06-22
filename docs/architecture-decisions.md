# Architecture Decisions

## Current Decisions

- Use Java 21 and a Maven multi-module architecture.
- Do not use Docker.
- Redis will use port `6379`.
- RabbitMQ uses the native Java AMQP 0-9-1 client.
- RabbitMQ AMQP will use port `5672`.
- RabbitMQ management UI will use port `15672`.
- RabbitMQ virtual host will be `/invoice-processing`.
- RabbitMQ topic exchange will be `invoices.events`.
- RabbitMQ routing keys preserve the assignment topic names.
- RabbitMQ credentials are supplied externally.
- RabbitMQ retry will use TTL and dead-letter routing.
- RabbitMQ topology details are documented in [rabbitmq-topology.md](rabbitmq-topology.md).
- Parser TCP service will use port `5000`.
- RMI registry will use port `1099`.
- REST API will use port `8080`.
- UDP multicast will use group `239.0.0.1` and port `4446`.
- TCP frame format:

```text
[filename length: 4-byte big-endian integer]
[filename: UTF-8 bytes]
[XML length: 4-byte big-endian integer]
[XML content: raw bytes]
[SHA-256 of XML content: exactly 32 bytes]
```

- Filename length and XML length are signed Java integers, but negative values are rejected by the codec.
- Zero-length XML is structurally allowed by the frame codec and will later fail XML parsing.
- The shared TCP frame codec enforces configurable maximum filename and XML lengths before allocating arrays.
- SHA-256 verification is the Parser responsibility; the codec only transports the supplied 32 hash bytes.
- SHA-256 remains raw 32-byte data on the wire and is not converted to hexadecimal for transport.
- TCP acknowledgment frame format:

```text
[status: 1 unsigned byte]
[filename length: 4-byte big-endian integer]
[filename: UTF-8 bytes]
[message length: 4-byte big-endian integer]
[message: UTF-8 bytes]
```

- Acknowledgment status value `1` means `ACCEPTED`; status value `0` means `REJECTED`; all other status values are invalid.
- Watcher moves a file only after receiving `ACCEPTED` for the matching filename.
- `REJECTED` keeps the file outside processed storage and logs the reason.
- Watcher creates one TCP connection per invoice.
- One Parser TCP connection transfers one invoice frame and one acknowledgment frame, then the connection is closed.
- `ACCEPTED` and `REJECTED` are valid TCP protocol responses.
- Watcher transport failures are represented separately as `ParserCommunicationException`.
- Watcher verifies that the acknowledgment filename exactly matches the sent filename.
- Automatic retries will be designed later with the Watcher buffering workflow.
- Parser TCP transport uses a bounded fixed worker pool.
- `CallerRunsPolicy` provides backpressure when the Parser TCP task queue is full.
- Malformed TCP frames are isolated to their individual client connections and do not stop the server.
- ACK filename must match the incoming frame filename.
- Configuration values will later be moved to external properties files.
