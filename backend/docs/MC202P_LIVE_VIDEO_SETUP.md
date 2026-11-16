# MettaX MC202P Live Video Setup

## Device identity

- IMEI: `868628072025645`
- Camera ID / serial number: `628072025645`
- Device type: `Dashcam`
- Manufacturer: `METTAX`
- Model: `MC202P`

## Public destinations

Configure these values in the MettaX configuration app:

| Purpose | Protocol | Host | Port | Transport |
| --- | --- | --- | --- | --- |
| Telemetry and camera control | JT/T808-2013 | `api.smarttracker.cloud` | `5015` | TCP |
| Live road/cabin video | JT/T1078-2016 | `api.smarttracker.cloud` | `5263` | TCP |

If the camera only exposes one server field, configure the JT/T808 destination on port `5015`. Smart Tracker sends the video destination to the camera in the JT808 `0x9101` command when a user presses **Start live**.

Save the 12-digit camera ID in Smart Tracker's **Serial number** field. JT/T808 carries this value
in the terminal identity field, while the 15-digit IMEI remains the Smart Tracker asset identity.
The gateway uses the camera ID for telemetry, commands, and video so every function stays attached
to the terminal that actually connected.

## VPS environment

Add these values to `/root/smarttrack-backend/.env`:

```dotenv
TRACKPRO_DASHCAM_STREAMING_ENABLED=true
TRACKPRO_TRACCAR_USER=<set-in-server-env>
TRACKPRO_TRACCAR_PASSWORD=<set-in-server-env>
TRACKPRO_DASHCAM_TELEMETRY_PORT=5015
TRACKPRO_DASHCAM_VIDEO_PORT=5263
```

Deploy and open the required ports:

```bash
sudo /opt/smarttracker/deploy/deploy.sh <git-sha>   # see deploy/RUNBOOKS.md
# 5015/tcp and 5263/tcp are opened by deploy/host/firewall-guard.sh and the provider panel
```

## One-time gateway account

The Traccar administration service only listens on the VPS loopback interface. Open a tunnel from the Mac:

```bash
ssh -p <SSH_PORT> -L 8082:127.0.0.1:8082 <ADMIN_USER>@<host>
```

Open `http://localhost:8082` and create the first administrator using the same email and password configured in `.env`. The administration port remains private because Docker binds it to `127.0.0.1` on the VPS.

## Verification

```bash
sudo /opt/smarttracker/deploy/deploy.sh --status
ss -ltnp | grep -E ':5015|:5263'
docker logs -f trackpro-traccar | grep -i '868628072025645\|jt808\|jt1078'
docker logs -f trackpro-backend | grep -i 'dashcam\|868628072025645'
```

Once JT808 telemetry is arriving, the camera shows online under **CCTV**. Select Road or Cabin and press **Start live**. The backend sends `0x9101`, the MC202P connects to port `5263`, and the browser plays the resulting HLS stream.
