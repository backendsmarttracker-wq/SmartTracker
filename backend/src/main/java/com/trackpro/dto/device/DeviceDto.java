package com.trackpro.dto.device;

import java.time.Instant;
import java.util.UUID;

public record DeviceDto(
        UUID id,
        String imei,
        String name,
        String deviceType,
        String firmware,
        String vehiclePlate,
        String status,
        Instant createdAt,
        UUID organisationId,
        String organisationName,
        String ownerName,
        String objectIcon,
        String bleMacAddress,
        UUID gatewayDeviceId,
        String gatewayDeviceName,
        Integer fuelMeasurementRange,
        Double tankCapacityLiters,
        Integer sensorBatteryLowMv,
        String simNumber,
        String mobileCarrier,
        String notes,
        String protocol,
        DeviceRegistrationDetails registrationDetails,
        String model
) {
    public DeviceDto(UUID id,String imei,String name,String deviceType,String firmware,String vehiclePlate,String status,Instant createdAt,UUID organisationId,String organisationName,String ownerName,String objectIcon,String bleMacAddress,UUID gatewayDeviceId,String gatewayDeviceName,Integer fuelMeasurementRange,Double tankCapacityLiters,Integer sensorBatteryLowMv,String simNumber,String mobileCarrier,String notes,String protocol,DeviceRegistrationDetails details){this(id,imei,name,deviceType,firmware,vehiclePlate,status,createdAt,organisationId,organisationName,ownerName,objectIcon,bleMacAddress,gatewayDeviceId,gatewayDeviceName,fuelMeasurementRange,tankCapacityLiters,sensorBatteryLowMv,simNumber,mobileCarrier,notes,protocol,details,null);}
    public DeviceDto(UUID id,String imei,String name,String deviceType,String firmware,String vehiclePlate,String status,Instant createdAt,UUID organisationId,String organisationName,String ownerName,String objectIcon,String bleMacAddress,UUID gatewayDeviceId,String gatewayDeviceName,Integer fuelMeasurementRange,Double tankCapacityLiters,Integer sensorBatteryLowMv,String simNumber,String mobileCarrier,String notes){this(id,imei,name,deviceType,firmware,vehiclePlate,status,createdAt,organisationId,organisationName,ownerName,objectIcon,bleMacAddress,gatewayDeviceId,gatewayDeviceName,fuelMeasurementRange,tankCapacityLiters,sensorBatteryLowMv,simNumber,mobileCarrier,notes,null,null);}
}
