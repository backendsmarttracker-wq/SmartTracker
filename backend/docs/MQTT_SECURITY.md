# Broker identity and transport

Configuration only until it has been tested against a disposable Mosquitto instance. No broker or server has been contacted.

The broker refuses anonymous connections on both listeners. Port 1883 is accessible only within the compose network and is not published to the host. External clients use 8883 with TLS 1.2 or newer. Missing password/certificate files prevent startup rather than opening an anonymous fallback. Configure the firewall to expose 8883 only when MQTT devices need it.

The API account is named `smarttracker-api` and must have a fresh random password. `TRACKPRO_MQTT_USER` must match this ACL entry; `TRACKPRO_MQTT_PASS` comes from the protected server environment. If changing that name or the existing topic prefix, review and update the ACL at the same time.

Each approved device uses its own IMEI as its username and a separate random password. Its only permissions are publishing to `trackpro/ingress/<its-username>/gps`, `/fuel` and `/dashcam`. Devices cannot subscribe to fleet data or impersonate another username. Never reuse the API account on hardware. Do not provision a broker account until the device has been approved in the application.

Ingress and normalised output use separate namespaces. The API subscribes to `trackpro/ingress/+/...` and publishes UUID-keyed output under `trackpro/devices/`. This also prevents the API from ingesting its own normalised fuel notifications. Existing MQTT devices must be reconfigured before rollout. Raw TCP protocols do not gain authentication merely from an IMEI; quarantine remains a separate required change.

## Operator preparation, not executed here

On the new server only, prepare `/etc/smarttracker/mqtt/passwd` using the image's `mosquitto_passwd` interactive prompt. Do not put a password in a command argument, shell history or this repository. Add the API account and individual approved device accounts. Mount the file read-only. Store TLS certificate and private key at `/etc/smarttracker/mqtt/tls/fullchain.pem` and `privkey.pem`. Protect the parent directory and grant only the broker container identity sufficient read access; never make the key world-readable. Verify the selected image's UID before setting ownership.

The configuration follows the official [Mosquitto configuration manual](https://mosquitto.org/man/mosquitto-conf-5.html). Certificate renewal must reload or restart the broker under operator control. Packet and queue caps bound individual payload and queued-message growth; they do not replace connection rate limits and device quarantine.

## Acceptance and rollback

Required disposable-broker checks: anonymous connect rejected, valid device publish accepted only in its own ingress topics, another username's topics denied, every device subscription denied, API ingress subscription and normalised publication accepted, output publication cannot loop back into ingress, TLS certificate validation succeeds and a plaintext external connection fails. Actual broker/TLS checks remain pending because no local container engine is available. Static configuration tests alone do not prove broker enforcement.

No anonymous/plaintext public fallback is a supported rollback. Pause MQTT and use the reviewed prior application artifact with the restricted broker configuration if necessary. Do not copy passwords or keys from the current host.
