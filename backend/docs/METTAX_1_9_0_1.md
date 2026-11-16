# MettaX DashCam 1.9.0.1 integration

The adapter implements the wire format and command families in the supplied MettaX DashCam Protocol version 1.9.0.1. The vendor PDF is not redistributed in this repository. This is implementation coverage, not a claim that every feature has been verified on physical hardware.

## Deployment and rollout

Existing cameras using Traccar control port 5015 and media port 5263 keep that path. Advanced MettaX controls require the camera's control server to use `api.smarttracker.cloud:5016` over TCP. Registration and authentication continue through the existing Traccar gateway; the adapter only admits a terminal assigned locally as a dashcam. Numeric Camera ID must match the terminal's BCD identifier.

1. Back up the production database and deploy the backend with migration V26. Do not use an older backend database migration directory against this repository's database.
2. Set `TRACKPRO_METTAX_ENABLED=true`, `TRACKPRO_SERVER_HOST=api.smarttracker.cloud`, and `TRACKPRO_METTAX_DEVICE_TIMEZONE` to the camera's configured timezone (default `Africa/Lagos`). Timestamps in this specification are camera-local times, not UTC.
3. Rebuild the backend and recreate its service with the production Compose file. Publish TCP 5016 (control), 5017 (requested attachments), and 5018 (media relay), and 5270-5289 (dedicated voice sessions) through the host firewall. Existing 5015/5263 remain available. The adapter uses TCP; UDP ports in commands default to zero. Do not advertise UDP listeners for this deployment.
4. Configure one test camera to use port 5016, leaving other cameras on their current configuration during verification. Traccar credentials must remain valid and its internal service must be reachable.
5. In the camera popup or CCTV page, open **Camera tools and recordings**. Confirm advanced connection status before sending commands.
6. Check the acceptance tests below before changing other cameras. If needed, return the test camera to port 5015 and set `TRACKPRO_METTAX_ENABLED=false` to disable the adapter.

The new media relay passes video to Traccar's existing HLS conversion. Traccar 6.14.5 discards audio frames, so the adapter handles audio separately. G.711 A-law/mu-law are decoded to PCM for listening; Intercom/broadcast commands allocate a dedicated voice port so a camera that only connects (and sends no initial audio) can receive audio without guessing its identity. Native media connections must originate from the authenticated control connection's public IP; ambiguous duplicate terminal IDs are rejected rather than attributed to a different device. Browser microphone PCM is encoded to G.711 A-law for intercom/broadcast. AAC listening uses the actual ADTS header and WebCodecs where available. Headerless AAC requires a vendor sample/configuration; it is not played using a guessed sample rate.

## API

All operations use the existing user's dashcam access rules. Another user's camera, files, audio, command results, and driver comparison reports cannot be accessed through these routes.

- `GET /api/v1/dashcams/{id}/mettax/capabilities`: command schema, protocol version, connection status, and specification gaps.
- `POST /api/v1/dashcams/{id}/mettax/commands`: `{ "command": "recordings", "arguments": { "channel": 1, "startTime": "2026-11-04T00:00:00", "endTime": "2026-11-04T23:59:59" } }`.
- `GET /api/v1/dashcams/{id}/mettax/commands`: paginated persistent command history.
- `GET /api/v1/dashcams/{id}/events`: existing paginated camera reports and file references.
- `GET /api/v1/dashcams/{id}/mettax/files/{fileId}`: device-scoped attachment or driver comparison image download.
- `GET /api/v1/dashcams/{id}/mettax/files/{fileId}/telemetry?offset=0&limit=100`: checked/paginated 64-byte attachment telemetry records.
- `GET /api/v1/dashcams/{id}/mettax/data/{channel}`: recent live passthrough packets including fragment flags and independent sequence cursors.
- `GET /api/v1/dashcams/{id}/mettax/audio/{channel}?after={sequence}`: bounded audio window with independent listener cursors.
- `POST /api/v1/dashcams/{id}/mettax/audio/{channel}`: PCM16 little-endian, mono, 8 kHz microphone audio. Start an intercom/broadcast session first.

The website proxies these routes under `/api/dashcams/{id}/mettax/`. FTP passwords are sent only to the camera and excluded from command history. Relay commands require a valid GPS fix, zero speed, and both capture and receipt times within two minutes; historical batch uploads cannot satisfy the stationary interlock. `SENT` means delivery was requested; `ACCEPTED` means the camera acknowledged a long-running command; only its result transitions that command to `COMPLETED`. Rejections, delivery failures, and missing replies remain visible.

## Specification coverage

| Document section | Implementation |
| --- | --- |
| 2 framing and general messages | Big-endian values, GBK text, BCD identifiers, XOR checksum, escaping, body length, fragmentation, bounded reassembly, 0x0001 and vendor 0x1001 acknowledgements. Extended JT808 headers are accepted; this does not claim every 2019 feature. Encrypted frames are rejected because key provisioning/negotiation is absent from this document. |
| 3 registration/authentication/heartbeat | Forwarded to the existing gateway. Advanced commands are enabled only after a successful authentication response for a locally assigned camera. |
| 4 location and batch reporting | Position, signed hemisphere, altitude, speed, heading, camera-local time, hardware flags, mileage, fuel litres, recorder speed, satellite and network strength, and custom fields. Native reports flow through telemetry persistence and WebSocket updates. Gateway polling skips a camera while its native connection is active, avoiding stale duplicate ingestion. |
| 5 alerts and confirmation | Standard alert/status bitfields, video/storage/IO events, ADAS, DMS, BSM, TPMS, aggressive driving, manual confirmation 0x8203, attachment request 0x9208 (automatically issued when a new extended alert announces attachments). Extended alerts retain identifiers, state, severity level, and raw custom data. |
| 5 attachment transfer | 0x1210 announcement, 0x1211 file metadata, 30316364 chunk framing, offsets, 0x1212 completion, and 0x9212 missing-range requests. Files become downloadable only after every byte is present. Uploads must match a previously requested camera/alert identifier. File names cannot select filesystem paths. Incomplete disconnected transfers are discarded and can be restarted. |
| 5 attachment telemetry | Decoder for 64-byte telemetry records, including checksum, position, acceleration, angular velocity, pulse/OBD speed, gear, pedals, brake, RPM, steering and turn signals. Binary source files remain downloadable. |
| 6 device control | 0x8105 relay on/off, GBK text/TTS 0x8300, peripheral/serial passthrough 0x8900 and 0x0900 responses, including status/information queries. Reserved passthrough values are rejected. |
| 7 capture | 0x8801 photos/video start/stop, channel, interval, local/upload flag, resolution, quality and image controls; 0x0805 results and multimedia identifiers are retained. The document does not define a separate multimedia image-data upload payload for those identifiers. |
| 8 live media | 0x9101 video/audio/intercom/listen/broadcast/passthrough modes; 0x9102 stop/switch/pause/resume/audio closure; JT1078 video and audio framing. Live popup uses the adapter automatically for connected cameras. |
| 9 recordings | 0x9205 search and fragmented 0x1205 results, filters, 0x9201 playback, 0x9202 pause/seek/speed/end, 0x9206 FTP transfer, 0x1206 completion, and 0x9207 transfer pause/resume/cancel. Web recording selection fills the playback form and opens the HLS playback viewer. Leaving playback sends an end command. |
| 10 driver comparison | 0x0e10 results, thresholds, similarity, trigger type, driver ID, position and image; 0x8e10 completion/missing-fragment responses. Images use authenticated downloads. |
| Appendix | Standard alarm/status bits and location TLVs; known extended alert tables decoded, unknown/custom/reserved payloads preserved as hex. No unsupported field scaling is invented. |

## Vendor clarification required

- Passenger-flow reporting and driver-ID detection are explicitly marked TODO in the supplied specification.
- TPMS identifiers, wheel count, and wheel entry offsets overlap or leave undefined bytes in the printed tables. The decoder retains the raw field and accepts wheel layouts only when count and remaining length agree exactly. Confirm the intended layout with real fixture packets.
- Temperature/humidity fields 0x21/0xE4 are named without a usable scaling/layout definition. Their bytes remain available.
- The appendix's two-byte vehicle-status field references a larger real-time-data structure. Keep the raw two-byte value until MettaX clarifies that reference.
- The location time offset and several batch/capture list offsets conflict with their preceding field widths. Parsing follows declared widths; tests cover complete byte layouts and published vectors.
- RSA key distribution and encrypted-body negotiation, UDP deployment, headerless AAC decoder configuration, and any multimedia upload messages omitted from the document are not claimed as supported by this rollout.

## Bounds and operational behavior

A control frame body is at most 1023 bytes. A reassembled message is bounded by 4096 fragments; each connection permits at most eight incomplete assemblies, which expire after 60 seconds. Attachment blocks are at most 64 KiB, files at most 100 MiB, and active uploads are bounded globally and per device. Partial uploads and transfer grants expire. Downloads are attached files with `nosniff`, not executable inline HTML. Persistent files need an operator retention/backup policy appropriate for fleet evidence; no automatic deletion of completed evidence is performed.

## Acceptance checks

Automated tests cover packet examples, escaping/checksums, invalid/truncated frames, fragmentation, command layouts and validation, recording response sizes, coordinates/units, extended alerts, G.711 silence, attachment gaps/limits/path isolation, authenticated TCP forwarding, actual command/response transport, attachment transfer over TCP, Spring startup, user isolation, disconnected commands, acknowledgement-to-result transitions, AAC metadata, and existing live-stream cleanup.

Hardware verification remains required: enroll a camera on 5016, confirm GPS/timezone, road/cabin video and audio, intercom/broadcast, recorded clip search/seek/download, capture results, real ADAS/DMS/TPMS events, attachment retry, reconnect, and relay behavior with the vehicle safely stationary. Automated tests do not establish firmware support or production firewall reachability.
