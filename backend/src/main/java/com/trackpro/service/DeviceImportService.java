package com.trackpro.service;

import com.trackpro.dto.device.DeviceCreateRequest;
import com.trackpro.dto.device.DeviceUpdateRequest;
import com.trackpro.exception.BadRequestException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * CSV import of vehicles/devices into the caller's account. Every row uses the same rules as adding one device
 * (IMEI format and uniqueness, account capacity, device-management rights); rows are independent, so one bad row
 * never blocks the rest, and each rejection is reported with its reason.
 */
@Service
public class DeviceImportService {
    static final int MAX_ROWS = 500;
    private static final Pattern IMEI = Pattern.compile("^[0-9]{10,20}$");

    public record Row(String imei, String name, String vehiclePlate, String deviceType, String simNumber, String mobileCarrier, java.util.UUID licencePackId, java.util.UUID organisationId) {
        public Row(String imei, String name, String vehiclePlate, String deviceType, String simNumber, String mobileCarrier) {
            this(imei,name,vehiclePlate,deviceType,simNumber,mobileCarrier,null,null);
        }
    }
    public record Failure(int row, String imei, String message) {}
    public record Result(int created, List<Failure> failed) {}

    private final DeviceService devices;

    public DeviceImportService(DeviceService devices) { this.devices = devices; }

    public Result importRows(List<Row> rows) {
        if (rows == null || rows.isEmpty()) throw new BadRequestException("The file has no rows to import");
        if (rows.size() > MAX_ROWS) throw new BadRequestException("Import at most " + MAX_ROWS + " rows at a time");
        int created = 0;
        List<Failure> failed = new ArrayList<>();
        for (int index = 0; index < rows.size(); index++) {
            Row row = rows.get(index);
            String imei = row.imei() == null ? "" : row.imei().trim();
            try {
                if (!IMEI.matcher(imei).matches()) throw new BadRequestException("IMEI must be 10 to 20 digits");
                String name = row.name() == null || row.name().isBlank()
                        ? (row.vehiclePlate() == null || row.vehiclePlate().isBlank() ? imei : row.vehiclePlate().trim())
                        : row.name().trim();
                var device = devices.createMine(new DeviceCreateRequest(imei, name,
                        blank(row.deviceType()) ? "GPS Tracker" : row.deviceType().trim(), null, null, null,
                        blank(row.vehiclePlate()) ? null : row.vehiclePlate().trim(), null, null, null, row.organisationId(), null, null, null, null, null, null, row.licencePackId()));
                if (!blank(row.simNumber()) || !blank(row.mobileCarrier())) {
                    devices.updateMine(device.id(), new DeviceUpdateRequest(name, null,
                            blank(row.simNumber()) ? null : row.simNumber().trim(),
                            blank(row.mobileCarrier()) ? null : row.mobileCarrier().trim(), null, null));
                }
                created++;
            } catch (RuntimeException rejected) {
                String message = rejected.getMessage() == null ? "Row could not be imported" : rejected.getMessage();
                failed.add(new Failure(index + 2, imei, message.length() > 200 ? message.substring(0, 200) : message));
            }
        }
        return new Result(created, failed);
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }
}
