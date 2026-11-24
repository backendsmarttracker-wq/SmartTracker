package com.trackpro.telemetry.netty;

import com.trackpro.telemetry.DeviceAlarm;
import com.trackpro.telemetry.DeviceFrame;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.ByteToMessageDecoder;
import io.netty.util.AttributeKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Detects and decodes the GPS tracker protocols supported by the TCP listener.
 */
public class TcpTelemetryDecoder extends ByteToMessageDecoder {

    private static final Logger log = LoggerFactory.getLogger(TcpTelemetryDecoder.class);

    static final AttributeKey<String> IMEI_KEY = AttributeKey.valueOf("tcp.telemetry.imei");
    /** Last ACC state a GT06 unit reported (heartbeat terminal info, alarm status or GPS-LBS-2 ACC byte). */
    static final AttributeKey<Boolean> GT06_ACC_KEY = AttributeKey.valueOf("tcp.telemetry.gt06.acc");

    private static final byte GT06_START1 = 0x78;
    private static final byte GT06_START2 = 0x78;
    private static final byte GT06_END1 = 0x0D;
    private static final byte GT06_END2 = 0x0A;

    @Override
    protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
        if(ProtocolChecks.blocked(ctx)){in.skipBytes(in.readableBytes());return;}
        if(in.readableBytes()>65536)ProtocolChecks.oversized(ctx,in);
        while (in.isReadable()) {
            if(in.readableBytes()<2)return;
            if(in.getUnsignedByte(in.readerIndex())==0&&in.readableBytes()<4)return;
            if (looksLikeGt06(in)) {
                if (!decodeGt06(ctx, in, out)) return;
                continue;
            }
            if (looksLikeTeltonika(in)) {
                if (!decodeTeltonika(ctx, in, out)) return;
                continue;
            }
            if (looksLikeQueclink(in)) {
                if (!decodeQueclink(ctx, in, out)) return;
                continue;
            }

            byte discarded=in.readByte();
            if(discarded!='\r'&&discarded!='\n')ProtocolChecks.bad(ctx);
        }
    }

    private boolean looksLikeGt06(ByteBuf in) {
        return in.readableBytes() >= 2
                && in.getByte(in.readerIndex()) == GT06_START1
                && in.getByte(in.readerIndex() + 1) == GT06_START2;
    }

    private boolean decodeGt06(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
        if (in.readableBytes() < 10) return false;
        int start=in.readerIndex();
        in.markReaderIndex();

        in.skipBytes(2);
        int packetLen = in.readUnsignedByte();
        if(packetLen<5){in.skipBytes(in.readableBytes());ProtocolChecks.bad(ctx);return true;}
        if (in.readableBytes() < packetLen + 2) {
            in.resetReaderIndex();
            return false;
        }
        if(ProtocolChecks.x25(in,start+2,packetLen-1)!=in.getUnsignedShort(start+packetLen+1)){
            in.readerIndex(start+packetLen+5);ProtocolChecks.bad(ctx);return true;
        }

        int protocolNum = in.readUnsignedByte();
        int dataLen = packetLen - 5;
        byte[] data = new byte[Math.max(dataLen, 0)];
        if (dataLen > 0) in.readBytes(data);
        int serialNo = in.readUnsignedShort();
        in.readUnsignedShort();
        byte e1 = in.readByte();
        byte e2 = in.readByte();

        if (e1 != GT06_END1 || e2 != GT06_END2) {
            log.warn("GT06 frame end bytes mismatch, dropping frame");
            ProtocolChecks.bad(ctx);
            return true;
        }

        try{switch (protocolNum) {
            case 0x01 -> handleGt06Login(ctx, data, serialNo);
            case 0x15 -> handleGt06CommandReply(ctx, data, false);
            case 0x21 -> handleGt06CommandReply(ctx, data, true);
            case 0x10, 0x12, 0x22 -> handleGt06Gps(ctx, data, out, false, protocolNum);
            case 0x13 -> handleGt06Heartbeat(ctx, data, serialNo, out);
            // GPS + LBS + status alarm records (0x16 standard, 0x26/0x27 extended variants). Acknowledged after storage.
            case 0x16, 0x26, 0x27 -> {
                var decoded=new java.util.ArrayList<Object>();
                handleGt06Gps(ctx, data, decoded, true, protocolNum);
                if(!decoded.isEmpty()){
                    DeviceFrame frame=(DeviceFrame)decoded.get(0);
                    out.add(new TelemetryPacket(List.of(frame),gt06Response((byte)protocolNum,serialNo)));
                    log.info("GT06 alarm 0x{} from IMEI={} alarm={}", Integer.toHexString(protocolNum), frame.imei(), frame.alarm());
                }
            }
            case 0x19 -> handleGt06LbsAlarm(ctx, data, serialNo, out);
            default -> log.debug("GT06 unknown protocol 0x{} length={}", Integer.toHexString(protocolNum), dataLen);
        }}catch(java.time.DateTimeException|IndexOutOfBoundsException malformed){ProtocolChecks.bad(ctx);}
        return true;
    }

    private void handleGt06Login(ChannelHandlerContext ctx, byte[] data, int serialNo) {
        String imei = Gt06Decoder.decodeImei(data);
        if (imei == null) return;
        ctx.channel().attr(IMEI_KEY).set(imei);
        DeviceSessions.register(imei, ctx.channel(), DeviceSessions.Protocol.GT06);
        log.info("GT06 device login IMEI={}", imei);
        sendGt06Response(ctx, (byte) 0x01, serialNo);
    }

    /**
     * Reply to a command sent with 0x80. 0x15: command length (4 + n) | server flag (4) | ASCII text.
     * 0x21: server flag (4) | encoding (1: ASCII, 2: UTF-16BE) | text.
     */
    private void handleGt06CommandReply(ChannelHandlerContext ctx, byte[] data, boolean extended) {
        String imei = ctx.channel().attr(IMEI_KEY).get();
        if (imei == null || data.length < 5) return;
        int flag = java.nio.ByteBuffer.wrap(data, extended ? 0 : 1, 4).getInt();
        String text;
        if (extended) {
            java.nio.charset.Charset charset = (data[4] & 0xFF) == 2 ? StandardCharsets.UTF_16BE : StandardCharsets.US_ASCII;
            text = new String(data, 5, data.length - 5, charset);
        } else {
            int end = Math.min(data.length, 1 + (data[0] & 0xFF));
            text = new String(data, 5, Math.max(0, end - 5), StandardCharsets.US_ASCII);
        }
        DeviceSessions.reply(imei, flag, text.replace(String.valueOf((char) 0), "").trim());
    }

    private void handleGt06Heartbeat(ChannelHandlerContext ctx, byte[] data, int serialNo, List<Object> out) {
        String imei = ctx.channel().attr(IMEI_KEY).get();
        if (imei == null || data.length == 0) return;

        int terminalInfo = data[0] & 0xFF;
        Boolean ignition = (terminalInfo & 0x02) != 0;
        ctx.channel().attr(GT06_ACC_KEY).set(ignition);
        Integer gsmSignal = data.length > 2 ? data[2] & 0xFF : null;
        Integer voltageLevel = data.length > 1 ? data[1] & 0xFF : null;

        // Heartbeats carry no device clock. Leaving the time unset stamps server receipt time without an ingest
        // identity; being position-less, the frame never makes a later real fix look historical.
        out.add(new TelemetryPacket(List.of(DeviceFrame.builder()
                .imei(imei)
                .ignition(ignition)
                .powerCut(gt06PowerCut(terminalInfo, 0))
                .lowInternalBattery(gt06LowBattery(terminalInfo, voltageLevel, 0))
                .gsmSignal(gsmSignal)
                .rawPayload(HexFormat.of().formatHex(data))
                .build()),gt06Response((byte)0x13,serialNo)));
    }

    private void handleGt06Gps(ChannelHandlerContext ctx, byte[] data, List<Object> out, boolean alarm, int protocol) {
        if (data.length < 18) return;
        String imei = ctx.channel().attr(IMEI_KEY).get();
        if (imei == null) {
            log.warn("GT06 GPS frame received before login");
            return;
        }

        Instant eventTime = ZonedDateTime.of(
                2000 + (data[0] & 0xFF),
                data[1] & 0xFF,
                data[2] & 0xFF,
                data[3] & 0xFF,
                data[4] & 0xFF,
                data[5] & 0xFF,
                0,
                ZoneOffset.UTC
        ).toInstant();

        int satellites = data[6] & 0x0F;
        long latRaw = uint32(data, 7);
        long lonRaw = uint32(data, 11);
        double lat = latRaw / 1800000.0;
        double lon = lonRaw / 1800000.0;
        int speedKph = data[15] & 0xFF;
        int flags = ((data[16] & 0xFF) << 8) | (data[17] & 0xFF);
        double heading = flags & 0x03FF;
        if ((flags & 0x0400) == 0) lat = -lat;
        if ((flags & 0x0800) != 0) lon = -lon;

        Boolean powerCut = null;
        Boolean lowBattery = null;
        DeviceAlarm alarmType = null;
        Integer gsmSignal = null;
        // GPS (0x10) and GPS+LBS (0x12) records carry no ACC field; course word bit 15 is reserved, not ignition.
        // Only GPS+LBS 2 (0x22, ACC byte after the 8-byte cell block) and alarm status bytes report ACC directly;
        // otherwise the unit's last reported ACC state is carried forward.
        Boolean acc = null;
        if (protocol == 0x22 && data.length >= 27) acc = data[26] != 0;
        if (alarm && data.length > 18) {
            // The LBS block starts with its own length (including the length byte); 0 means no cell data.
            int lbsLength = data[18] & 0xFF;
            int statusOffset = lbsLength == 0 ? 19 : 18 + lbsLength;
            if (data.length >= statusOffset + 4) {
                int terminal = data[statusOffset] & 0xFF;
                int voltageLevel = data[statusOffset + 1] & 0xFF;
                gsmSignal = data[statusOffset + 2] & 0xFF;
                int alarmCode = data[statusOffset + 3] & 0xFF;
                alarmType = gt06Alarm(alarmCode);
                powerCut = gt06PowerCut(terminal, alarmCode);
                lowBattery = gt06LowBattery(terminal, voltageLevel, alarmCode);
                acc = (terminal & 0x02) != 0;
            }
        }
        if (acc != null) ctx.channel().attr(GT06_ACC_KEY).set(acc);
        else acc = ctx.channel().attr(GT06_ACC_KEY).get();
        // A carried-forward "off" may predate the ignition turning on; a moving record then has unknown ignition.
        Boolean ignition = Boolean.FALSE.equals(acc) && speedKph > 5 && !(protocol == 0x22 && data.length >= 27) && !alarm ? null : acc;
        out.add(DeviceFrame.builder()
                .imei(imei)
                .powerCut(powerCut)
                .lowInternalBattery(lowBattery)
                .alarm(alarmType)
                .gsmSignal(gsmSignal)
                .gpsFix(gt06Positioned(flags))
                .eventTime(eventTime)
                .latitude(lat)
                .longitude(lon)
                .speedKph((double) speedKph)
                .headingDeg(heading)
                .satellites(satellites)
                .ignition(ignition)
                .rawPayload(HexFormat.of().formatHex(data))
                .build());
    }

    /**
     * LBS alarm (0x19): cell block (MCC 2, MNC 1, LAC 2, cell 3, optionally preceded by a 6-byte date) followed by
     * the 5-byte status block (terminal info, voltage level, GSM signal, alarm, language). No position; stamped at
     * receipt. Acknowledged like the other alarm records.
     */
    private void handleGt06LbsAlarm(ChannelHandlerContext ctx, byte[] data, int serialNo, List<Object> out) {
        String imei = ctx.channel().attr(IMEI_KEY).get();
        if (imei == null || data.length < 13) return;
        int status = data.length - 5;
        int terminal = data[status] & 0xFF;
        int voltageLevel = data[status + 1] & 0xFF;
        int alarmCode = data[status + 3] & 0xFF;
        boolean acc = (terminal & 0x02) != 0;
        ctx.channel().attr(GT06_ACC_KEY).set(acc);
        DeviceFrame frame = DeviceFrame.builder()
                .imei(imei)
                .ignition(acc)
                .powerCut(gt06PowerCut(terminal, alarmCode))
                .lowInternalBattery(gt06LowBattery(terminal, voltageLevel, alarmCode))
                .alarm(gt06Alarm(alarmCode))
                .gsmSignal(data[status + 2] & 0xFF)
                .rawPayload(HexFormat.of().formatHex(data))
                .build();
        out.add(new TelemetryPacket(List.of(frame), gt06Response((byte) 0x19, serialNo)));
        log.info("GT06 LBS alarm from IMEI={} alarm={}", imei, frame.alarm());
    }

    /**
     * GT06 alarm byte (status block byte 4). Model-specific overlays are not applied: 0x09 means towing only on a few
     * models and vibration on the rest, so it is reported as shock; harsh-driving codes differ per model and are
     * ignored.
     */
    static DeviceAlarm gt06Alarm(int code) {
        return switch (code) {
            case 0x01 -> DeviceAlarm.SOS;
            case 0x02 -> DeviceAlarm.POWER_CUT;
            case 0x03, 0x09 -> DeviceAlarm.SHOCK;
            case 0x04 -> DeviceAlarm.GEOFENCE_ENTER;
            case 0x05 -> DeviceAlarm.GEOFENCE_EXIT;
            case 0x06 -> DeviceAlarm.OVERSPEED;
            case 0x0E, 0x0F, 0x19 -> DeviceAlarm.LOW_BATTERY;
            case 0x11 -> DeviceAlarm.POWER_OFF;
            case 0x0C, 0x13, 0x25 -> DeviceAlarm.TAMPER;
            case 0x14 -> DeviceAlarm.DOOR;
            case 0x30 -> DeviceAlarm.JAMMING;
            default -> null;
        };
    }

    /**
     * External power state from terminal info bits 3-5 (0 normal, 1 shock, 2 power cut, 3 low battery, 4 SOS) and
     * the alarm byte. While another alarm occupies those bits the power state is unknown unless the unit is charging.
     */
    static Boolean gt06PowerCut(int terminalInfo, int alarmCode) {
        int status = (terminalInfo >> 3) & 0x07;
        if (alarmCode == 0x02 || status == 2) return true;
        if (status == 0 || (terminalInfo & 0x04) != 0) return false;
        return null;
    }

    /**
     * Internal battery from the voltage level byte (0 no power, 1 extremely low, 2 very low / low-battery alarm,
     * 3 low, 4 medium, 5 high, 6 very high), the low-battery terminal status and low-battery alarm codes.
     * Level 0 is unknown: several firmwares never fill it.
     */
    static Boolean gt06LowBattery(int terminalInfo, Integer voltageLevel, int alarmCode) {
        if (((terminalInfo >> 3) & 0x07) == 3 || alarmCode == 0x0E || alarmCode == 0x0F) return true;
        if (voltageLevel == null || voltageLevel == 0 || voltageLevel > 6) return null;
        return voltageLevel <= 2;
    }

    /** Course/status word bit 12 (0x1000): the receiver had a position fix when the sample was taken. */
    static boolean gt06Positioned(int courseStatus) {
        return (courseStatus & 0x1000) != 0;
    }

    /** No satellites in use (or a 0,0 coordinate) means the record repeats a stale or empty position. */
    static boolean teltonikaFix(int satellites, int latRaw, int lonRaw) {
        return satellites > 0 && !(latRaw == 0 && lonRaw == 0);
    }

    private void sendGt06Response(ChannelHandlerContext ctx, byte protocolNum, int serialNo) {
        ctx.writeAndFlush(io.netty.buffer.Unpooled.wrappedBuffer(gt06Response(protocolNum,serialNo)));
    }
    private byte[] gt06Response(byte protocolNum,int serialNo){
        ByteBuf resp = io.netty.buffer.Unpooled.buffer(10);
        try {
        resp.writeByte(0x78);
        resp.writeByte(0x78);
        resp.writeByte(0x05);
        resp.writeByte(protocolNum);
        resp.writeShort(serialNo);
        resp.writeShort(crc16(new byte[]{0x05, protocolNum, (byte) (serialNo >> 8), (byte) (serialNo & 0xFF)}));
        resp.writeByte(0x0D);
        resp.writeByte(0x0A);
        byte[] bytes=new byte[10];resp.readBytes(bytes);return bytes;
        }finally{resp.release();}
    }

    private boolean looksLikeTeltonika(ByteBuf in) {
        if (in.readableBytes() < 2) return false;
        int idx = in.readerIndex();
        if (in.readableBytes() >= 4 && in.getInt(idx) == 0) return true;
        int len = in.getUnsignedShort(idx);
        return len>=8&&len<=32;
    }

    private boolean decodeTeltonika(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
        int idx = in.readerIndex();
        if (in.readableBytes() >= 4 && in.getInt(idx) == 0) {
            return decodeTeltonikaAvl(ctx, in, out);
        }
        return decodeTeltonikaLogin(ctx, in);
    }

    private boolean decodeTeltonikaLogin(ChannelHandlerContext ctx, ByteBuf in) {
        if (in.readableBytes() < 2) return false;
        in.markReaderIndex();
        int len = in.readUnsignedShort();
        if (len < 8 || len > 32) {
            in.resetReaderIndex();
            in.skipBytes(1);
            return true;
        }
        if (in.readableBytes() < len) {
            in.resetReaderIndex();
            return false;
        }
        byte[] imeiBytes = new byte[len];
        in.readBytes(imeiBytes);
        String imei = new String(imeiBytes, StandardCharsets.US_ASCII);
        if (!imei.chars().allMatch(Character::isDigit)){ProtocolChecks.bad(ctx);return true;}

        ctx.channel().attr(IMEI_KEY).set(imei);
        DeviceSessions.register(imei, ctx.channel(), DeviceSessions.Protocol.TELTONIKA);
        ctx.writeAndFlush(ctx.alloc().buffer(1).writeByte(0x01));
        log.info("Teltonika device login IMEI={}", imei);
        return true;
    }

    private boolean decodeTeltonikaAvl(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
        if (in.readableBytes() < 12) return false;
        in.markReaderIndex();
        in.skipBytes(4);
        int dataLen = in.readInt();
        if (dataLen <= 0 || dataLen > 4096) {
            in.skipBytes(in.readableBytes());ProtocolChecks.bad(ctx);
            return true;
        }
        if (in.readableBytes() < dataLen + 4) {
            in.resetReaderIndex();
            return false;
        }

        int checksum=ProtocolChecks.ibm(in,in.readerIndex(),dataLen);
        ByteBuf payload=in.readSlice(dataLen);
        long supplied=in.readUnsignedInt();
        if(checksum!=supplied||ctx.channel().attr(IMEI_KEY).get()==null){ProtocolChecks.bad(ctx);return true;}
        var decoded=new java.util.ArrayList<DeviceFrame>();
        try {
            int codec=payload.readUnsignedByte(),records=payload.readUnsignedByte();
            if(codec==0x0C){
                // Codec 12 response to a command: type 0x06 | size (4) | text | quantity. It is not acknowledged.
                int type=payload.readUnsignedByte();
                long size=payload.readUnsignedInt();
                if(type!=0x06||size>payload.readableBytes()-1)throw new IllegalArgumentException("Invalid command response");
                byte[] text=new byte[(int)size];
                payload.readBytes(text);
                DeviceSessions.reply(ctx.channel().attr(IMEI_KEY).get(),null,new String(text,StandardCharsets.US_ASCII).trim());
                return true;
            }
            if((codec!=0x08&&codec!=0x8e)||records<1||records>100)throw new IllegalArgumentException("Invalid AVL header");
            for(int i=0;i<records;i++){
                DeviceFrame frame=decodeTeltonikaRecord(ctx,payload,codec,0,dataLen);
                if(frame==null)throw new IllegalArgumentException("Incomplete AVL record");
                decoded.add(frame);
            }
            if(payload.readableBytes()!=1||payload.readUnsignedByte()!=records)throw new IllegalArgumentException("Invalid AVL record count");
            out.add(new TelemetryPacket(decoded,java.nio.ByteBuffer.allocate(4).putInt(records).array()));
        }catch(IndexOutOfBoundsException|IllegalArgumentException|java.time.DateTimeException malformed){ProtocolChecks.bad(ctx);}
        return true;
    }

    private DeviceFrame decodeTeltonikaRecord(ChannelHandlerContext ctx, ByteBuf in, int codec, int dataStart, int dataLen) {
        if (in.readableBytes() < 24) return null;
        String imei = ctx.channel().attr(IMEI_KEY).get();
        if (imei == null) {
            log.warn("Teltonika AVL frame received before login");
            imei = "unknown";
        }

        Instant eventTime = Instant.ofEpochMilli(in.readLong());
        in.readUnsignedByte();
        int lonRaw = in.readInt();
        int latRaw = in.readInt();
        int altitude = in.readShort();
        int heading = in.readUnsignedShort();
        int satellites = in.readUnsignedByte();
        int gpsSpeed = in.readUnsignedShort();

        TeltonikaIo io = readTeltonikaIo(in, codec);
        int consumed = in.readerIndex() - dataStart;
        if (consumed > dataLen) {
            log.warn("Teltonika AVL record over-read by {} bytes", consumed - dataLen);
        }

        return DeviceFrame.builder()
                .imei(imei)
                .eventTime(eventTime)
                .latitude(latRaw / 10000000.0)
                .longitude(lonRaw / 10000000.0)
                .altitudeM((double) altitude)
                .speedKph((double) (gpsSpeed > 0 ? gpsSpeed : io.speedKph() == null ? 0 : io.speedKph()))
                .headingDeg((double) heading)
                .satellites(satellites)
                .gpsFix(teltonikaFix(satellites, latRaw, lonRaw))
                .ignition(io.ignition())
                .voltageMv(io.voltageMv())
                .powerCut(io.unplugged())
                .lowInternalBattery(teltonikaLowBattery(io.internalBatteryMv()))
                .alarm(DeviceAlarm.join(teltonikaAlarms(io)))
                .gsmSignal(io.gsmSignal())
                .odometerM(io.odometerM() != null ? io.odometerM() : io.tripOdometerM())
                .rawPayload(teltonikaRawPayload(codec, io))
                .build();
    }

    private TeltonikaIo readTeltonikaIo(ByteBuf in, int codec) {
        Integer voltageMv = null;
        Integer gsmSignal = null;
        Long odometerM = null;
        Long tripOdometerM = null;
        Boolean ignition = null;
        Boolean movement = null;
        Integer internalBatteryMv = null;
        Integer speedKph = null;
        Boolean unplugged = null;
        Map<Long, Long> values = new LinkedHashMap<>();

        long eventIoId = readUnsignedIoId(in, codec);
        long total = readUnsignedIoCount(in, codec);
        long observed=0;
        int[] widths = {1, 2, 4, 8};
        for (int width : widths) {
            long count = readUnsignedIoCount(in, codec);
            if(count>in.readableBytes()/(width+(codec==0x8e?2:1)))throw new IllegalArgumentException("Invalid AVL IO count");
            observed+=count;
            for (long i = 0; i < count; i++) {
                long id = readUnsignedIoId(in, codec);
                long value = readUnsignedValue(in, width);
                values.put(id, value);
                if (id == 239) ignition = value == 1;
                if (id == 240) movement = value == 1;
                if (id == 66) voltageMv = (int) value;
                if (id == 67) internalBatteryMv = (int) value;
                if (id == 252) unplugged = value == 1 ? Boolean.TRUE : value == 0 ? Boolean.FALSE : null;
                if (id == 21) gsmSignal = (int) value;
                if (id == 16) odometerM = value;
                if (id == 199) tripOdometerM = value;
                if (id == 24) speedKph = (int) value;
            }
        }

        if (codec == 0x8E) {
            long nx = in.readUnsignedShort();
            if(nx>in.readableBytes()/4)throw new IllegalArgumentException("Invalid AVL variable IO count");
            observed+=nx;
            for (long i = 0; i < nx; i++) {
                in.readUnsignedShort();
                int len = in.readUnsignedShort();
                if(len>in.readableBytes())throw new IllegalArgumentException("Invalid AVL IO length");
                in.skipBytes(len);
            }
        }
        if(total!=observed)throw new IllegalArgumentException("AVL IO total mismatch");
        if (total == 0) {
            ignition = ignition == null ? false : ignition;
        }
        return new TeltonikaIo(ignition, movement, voltageMv, internalBatteryMv, gsmSignal,
                odometerM, tripOdometerM, speedKph, unplugged, eventIoId, values);
    }

    private String teltonikaRawPayload(int codec, TeltonikaIo io) {
        return "teltonika-codec=" + Integer.toHexString(codec)
                + ";movement=" + io.movement()
                + ";internalBatteryMv=" + io.internalBatteryMv()
                + ";io=" + io.values();
    }

    private long readUnsignedIoId(ByteBuf in, int codec) {
        return codec == 0x8E ? in.readUnsignedShort() : in.readUnsignedByte();
    }

    private long readUnsignedIoCount(ByteBuf in, int codec) {
        return codec == 0x8E ? in.readUnsignedShort() : in.readUnsignedByte();
    }

    private long readUnsignedValue(ByteBuf in, int width) {
        return switch (width) {
            case 1 -> in.readUnsignedByte();
            case 2 -> in.readUnsignedShort();
            case 4 -> in.readUnsignedInt();
            case 8 -> in.readLong();
            default -> 0;
        };
    }

    private boolean looksLikeQueclink(ByteBuf in) {
        return in.readableBytes() > 0 && in.getByte(in.readerIndex()) == '+';
    }

    private boolean decodeQueclink(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
        int end = indexOf(in, (byte) '$');
        if((end<0&&in.readableBytes()>8192)||(end>=0&&end-in.readerIndex()+1>8192))ProtocolChecks.oversized(ctx,in);
        if (end < 0) return false;
        int len = end - in.readerIndex() + 1;
        byte[] bytes = new byte[len];
        in.readBytes(bytes);
        DeviceFrame frame = parseQueclink(new String(bytes, StandardCharsets.US_ASCII));
        if (frame != null) {
            ctx.channel().attr(IMEI_KEY).set(frame.imei());
            out.add(frame);
        }
        return true;
    }

    static DeviceFrame parseQueclink(String message) {
        if (message == null || message.length()>8192 || !message.endsWith("$") || !(message.startsWith("+RESP:") || message.startsWith("+BUFF:"))) return null;
        String clean = message.substring(0, message.indexOf('$') >= 0 ? message.indexOf('$') : message.length());
        String[] fields = clean.split(",", -1);
        if (fields.length < 14 || fields.length>128 || !fields[0].contains("GTFRI")) {
            log.debug("Queclink non-location message ignored: {}", fields[0]);
            return null;
        }

        String imei = field(fields, 2);
        Double speed = parseDouble(field(fields, 8));
        Double heading = parseDouble(field(fields, 9));
        Double altitude = parseDouble(field(fields, 10));
        Double lon = parseDouble(field(fields, 11));
        Double lat = parseDouble(field(fields, 12));
        Instant eventTime = parseQueclinkTime(field(fields, 13));

        if (imei == null || !imei.matches("[0-9]{10,20}") || lat == null || lon == null || !Double.isFinite(lat)||!Double.isFinite(lon)||Math.abs(lat)>90||Math.abs(lon)>180) return null;
        // A position without its device time cannot be ordered against real fixes; it is not stored as a live fix.
        if (eventTime == null) return null;
        return DeviceFrame.builder()
                .imei(imei)
                .eventTime(eventTime)
                .latitude(lat)
                .longitude(lon)
                .altitudeM(altitude)
                .speedKph(speed)
                .headingDeg(heading)
                .rawPayload(message)
                .build();
    }

    private static String field(String[] fields, int index) {
        if (index < 0 || index >= fields.length || fields[index].isBlank()) return null;
        return fields[index].trim();
    }

    private static Double parseDouble(String value) {
        if (value == null) return null;
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Instant parseQueclinkTime(String value) {
        if (value == null || value.length() != 14) return null;
        try {
            return LocalDateTime.of(
                    Integer.parseInt(value.substring(0, 4)),
                    Integer.parseInt(value.substring(4, 6)),
                    Integer.parseInt(value.substring(6, 8)),
                    Integer.parseInt(value.substring(8, 10)),
                    Integer.parseInt(value.substring(10, 12)),
                    Integer.parseInt(value.substring(12, 14))
            ).toInstant(ZoneOffset.UTC);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static long uint32(byte[] data, int offset) {
        return ((data[offset] & 0xFFL) << 24)
                | ((data[offset + 1] & 0xFFL) << 16)
                | ((data[offset + 2] & 0xFFL) << 8)
                | (data[offset + 3] & 0xFFL);
    }

    private int indexOf(ByteBuf in, byte value) {
        for (int i = in.readerIndex(); i < in.writerIndex(); i++) {
            if (in.getByte(i) == value) return i;
        }
        return -1;
    }

    private static int crc16(byte[] data) {
        int crc = 0xFFFF;
        for (byte b : data) {
            crc ^= b & 0xFF;
            for (int i = 0; i < 8; i++) {
                if ((crc & 0x0001) != 0) crc = (crc >>> 1) ^ 0x8408;
                else crc >>>= 1;
            }
        }
        return (~crc) & 0xFFFF;
    }

    private record TeltonikaIo(
            Boolean ignition,
            Boolean movement,
            Integer voltageMv,
            Integer internalBatteryMv,
            Integer gsmSignal,
            Long odometerM,
            Long tripOdometerM,
            Integer speedKph,
            Boolean unplugged,
            long eventIoId,
            Map<Long, Long> values
    ) {}

    /** Below 3.5 V the backup cell is low; at 3.7 V or more it is healthy; in between the state is left unknown. */
    static Boolean teltonikaLowBattery(Integer internalBatteryMv) {
        if (internalBatteryMv == null || internalBatteryMv <= 0) return null;
        if (internalBatteryMv < 3500) return true;
        return internalBatteryMv >= 3700 ? Boolean.FALSE : null;
    }

    /**
     * Teltonika sends towing (246), crash (247), jamming (249) and alarm (236) elements in every periodic record when
     * enabled, so a value alone is a status. Only the record whose event IO id names the element is the event.
     */
    static java.util.Set<DeviceAlarm> teltonikaAlarms(long eventIoId, Map<Long, Long> values) {
        var alarms = java.util.EnumSet.noneOf(DeviceAlarm.class);
        Long value = values.get(eventIoId);
        if (value == null || value <= 0) return alarms;
        if (eventIoId == 246) alarms.add(DeviceAlarm.TOWING);
        if (eventIoId == 247) alarms.add(DeviceAlarm.CRASH);
        if (eventIoId == 249) alarms.add(DeviceAlarm.JAMMING);
        if (eventIoId == 236) alarms.add(DeviceAlarm.SOS);
        if (eventIoId == 252 && value == 1) alarms.add(DeviceAlarm.POWER_CUT);
        return alarms;
    }

    private static java.util.Set<DeviceAlarm> teltonikaAlarms(TeltonikaIo io) {
        return teltonikaAlarms(io.eventIoId(), io.values());
    }
}
