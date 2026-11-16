# Telemetry decoder security checks

GT06 input requires CRC-16/X25 before identity changes, acknowledgements or telemetry output. Both GT06 implementations use that algorithm, including replies; the older standalone decoder previously used a different reply CRC. Tests include an independent known CRC check vector and a captured login frame.

Teltonika Codec 8 and 8E require CRC-16/IBM over the complete data field, matching the [manufacturer's codec specification](https://wiki.teltonika-gps.com/view/Codec). The parser uses a bounded slice and validates record counts, total IO counts and variable IO lengths before emitting any records. Invalid packets cannot partially emit accepted records. The maximum AVL data field is 4 KiB.

Partial login and packet prefixes are retained across TCP reads. The telemetry decoder caps pending buffers at 64 KiB and Queclink ASCII frames at 8 KiB. Eight malformed frames close a connection; rejected buffers are discarded before asynchronous close so shutdown cannot recursively parse hostile input. Native telemetry connections also have a 10-second identity-handshake deadline, a 256 KiB/second per-connection byte budget, a five-minute read timeout and a 15-second write timeout.

Queclink location parsing requires a supported prefix, terminal delimiter, bounded field count, valid identity and finite geographic coordinates. A checksum extension for every Queclink firmware variant has not been established; do not claim universal checksum support. The installed model/protocol manuals and captured fixtures remain required.

The existing MettaX/JT808 codec already validates escaping, XOR checksum, declared body size and multipart indices. Its wire decoder now also discards rejected input before closing, avoiding repeated parse errors during disconnect. Attachment blocks retain the existing 64 KiB bound. These changes do not add authentication to unsupported native hardware.

## Evidence and limits

34 embedded-channel tests passed across the GT06, multi-protocol, hardening and existing MettaX protocol suites. Seven hardening tests cover independent CRC vectors, every split of a captured GT06 login, checksum/count rejection in both Teltonika codecs, malformed floods, connection deadlines/byte limits, and 500 deterministic random inputs across three wire decoders plus Queclink/MettaX parsing. Fuzz cases finish within a bounded test timeout. This is regression fuzzing, not an exhaustive security proof.

Acknowledgements still mean successful decoding, rather than durable database acceptance. Moving acknowledgement after durable acceptance belongs to the ingestion work and is not claimed fixed here. GT06 ignition semantics by device model and actual TD-150/FMB125/camera commissioning remain to confirm with hardware. The new bounds must be checked against captured model traffic before rollout.

No new environment variable is added. A reviewed rollback may restore application behavior while retaining network isolation and quarantine; do not bypass checksum validation or restore unbounded reads as a compatibility workaround.
