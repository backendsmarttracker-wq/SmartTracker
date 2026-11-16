package com.trackpro.service;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public final class OperationsSchemas {
    private OperationsSchemas() {}
    public record Field(String key, String label, String type, boolean required, List<String> options, Double min, Double max) {}
    public record Column(String key, String label, boolean numeric) {}
    public record Schema(String id, String recordType, String nameLabel, String addLabel, boolean settings, List<Field> fields, List<Column> columns) {}
    private static Field text(String key, String label, boolean required) { return new Field(key,label,"text",required,List.of(),null,null); }
    private static Field type(String key, String label, String type, boolean required) { return new Field(key,label,type,required,List.of(),null,null); }
    private static Field number(String key, String label, double min, double max, boolean required) { return new Field(key,label,"number",required,List.of(),min,max); }
    private static Field select(String key, String label, String... options) { return new Field(key,label,"select",true,List.of(options),null,null); }
    private static Column col(String key,String label) { return new Column(key,label,false); }
    private static Column num(String key,String label) { return new Column(key,label,true); }
    private static Field device() { return type("deviceId","Vehicle / device","device",true); }
    public static final Map<String,Schema> ALL = List.of(
        new Schema("roles","OPS_ROLE_PROFILE","Profile name","Add role profile",false,
            List.of(select("baseRole","Base role","ADMIN","TENANT_ADMIN","FLEET_MANAGER","VIEWER","DRIVER"),select("controlAccess","Control Center","NONE","READ","WRITE"),select("historyAccess","History","NONE","READ","WRITE"),select("fuelAccess","Fuel","NONE","READ","WRITE"),select("videoAccess","Video","NONE","READ","WRITE"),select("maintenanceAccess","Maintenance","NONE","READ","WRITE"),select("reportsAccess","Reports","NONE","READ","WRITE"),select("settingsAccess","Settings","NONE","READ","WRITE")),
            List.of(col("name","Profile"),col("payload.baseRole","Base role"),col("payload.controlAccess","Control"),col("payload.fuelAccess","Fuel"),col("payload.videoAccess","Video"),col("payload.maintenanceAccess","Maintenance"),col("payload.reportsAccess","Reports"))),
        new Schema("modules","OPS_MODULE_POLICY","Policy name","Set account modules",false,
            List.of(type("organisationId","Account","organisation",true),type("controlEnabled","Control Center","checkbox",true),type("historyEnabled","History","checkbox",true),type("fuelEnabled","Fuel","checkbox",true),type("videoEnabled","Video","checkbox",true),type("maintenanceEnabled","Maintenance","checkbox",true),type("reportsEnabled","Reports","checkbox",true),type("settingsEnabled","Settings","checkbox",true)),
            List.of(col("payload.accountName","Account"),col("name","Policy"),col("payload.controlEnabled","Control"),col("payload.fuelEnabled","Fuel"),col("payload.videoEnabled","Video"),col("payload.maintenanceEnabled","Maintenance"),col("payload.reportsEnabled","Reports"))),
        new Schema("fuel-rules","OPS_FUEL_RULE","Rule name","Add fuel rule",false,
            List.of(device(),type("lowEnabled","Enable low-fuel alert","checkbox",true),number("lowPercent","Low-fuel threshold (%)",0.1,100,true),type("drainEnabled","Enable fuel-drop alert","checkbox",true),number("drainPercent","Fuel-drop threshold (%)",0.1,100,true),number("windowMinutes","Drop window (minutes)",1,60,true)),
            List.of(col("vehiclePlate","Vehicle"),col("name","Rule"),col("payload.lowEnabled","Low fuel enabled"),num("payload.lowPercent","Low fuel (%)"),col("payload.drainEnabled","Fuel drop enabled"),num("payload.drainPercent","Drop (%)"),num("payload.windowMinutes","Window (min)"))),
        new Schema("video-rules","OPS_VIDEO_RULE","Rule name","Add video rule",false,
            List.of(device(),type("enabled","Enable camera alerts","checkbox",true),select("minimumSeverity","Minimum severity","LOW","MEDIUM","HIGH","CRITICAL")),
            List.of(col("vehiclePlate","Vehicle"),col("name","Rule"),col("payload.enabled","Enabled"),col("payload.minimumSeverity","Minimum severity"))),
        new Schema("sims","OPS_SIM_CARD","Phone number","Add SIM",false,
            List.of(device(),text("carrier","Carrier",true),text("iccid","ICCID",false),number("planMb","Plan (MB)",0,10000000,false),number("usedMb","Recorded data used (MB)",0,100000000,false),type("expiresAt","Plan expiry","date",false),select("status","Status","ACTIVE","INACTIVE","EXPIRED")),
            List.of(col("vehiclePlate","Vehicle"),col("name","Phone number"),col("payload.carrier","Carrier"),num("payload.usedMb","Data used (MB)"),col("imei","Linked device"),col("payload.status","Status"))),
        new Schema("job-cards","OPS_JOB_CARD","Job card reference","New job card",false,
            List.of(device(),select("jobType","Job type","SERVICE","REPAIR","INSPECTION","BREAKDOWN"),type("complaint","Customer complaint","textarea",true),text("technician","Technician",true),text("workOrder","Work order reference",false),number("odometerKm","Odometer (km)",0,10000000,false),number("engineHours","Engine hours",0,10000000,false),number("labourCost","Labour cost",0,1000000000,false),number("partsCost","Parts cost",0,1000000000,false),select("status","Status","DRAFT","IN_PROGRESS","AWAITING_PARTS","COMPLETED","SIGNED_OFF"),type("completedAt","Completed at","datetime-local",false)),
            List.of(col("vehiclePlate","Vehicle"),col("name","Job card"),col("payload.jobType","Job type"),col("payload.technician","Technician"),num("payload.labourCost","Labour"),num("payload.partsCost","Parts"),col("payload.status","Status"))),
        new Schema("downtime","OPS_DOWNTIME","Reason","Record downtime",false,
            List.of(device(),select("category","Category","BREAKDOWN","SERVICE","ACCIDENT","DOCUMENTS","OTHER"),type("startedAt","Started","datetime-local",true),type("endedAt","Ended","datetime-local",false),type("notes","Notes","textarea",false),select("status","Status","OPEN","CLOSED")),
            List.of(col("vehiclePlate","Vehicle"),col("name","Reason"),col("payload.startedAt","Started"),col("payload.endedAt","Ended"),num("payload.durationHours","Hours"),col("payload.status","Status"))),
        new Schema("faults","OPS_FAULT","Fault","Record fault",false,
            List.of(device(),text("code","Fault code",false),select("severity","Severity","INFO","WARNING","CRITICAL"),text("source","Source",false),type("detectedAt","Detected","datetime-local",true),type("description","Description","textarea",true),select("status","Status","OPEN","DIAGNOSING","REPAIRED","DISMISSED"),type("resolvedAt","Resolved","datetime-local",false)),
            List.of(col("vehiclePlate","Vehicle"),col("payload.code","Code"),col("name","Fault"),col("payload.severity","Severity"),col("payload.detectedAt","Detected"),col("payload.status","Status"))),
        new Schema("parts","OPS_PART","Part name","Add part",false,
            List.of(text("sku","SKU",true),text("category","Category",false),text("unit","Unit",true),number("quantity","Quantity",0,100000000,true),number("reorderLevel","Reorder level",0,100000000,true),number("unitCost","Unit cost",0,1000000000,true),text("supplier","Supplier",false),text("location","Stock location",false)),
            List.of(col("name","Part"),col("payload.sku","SKU"),col("payload.category","Category"),num("payload.quantity","Stock"),num("payload.reorderLevel","Reorder level"),num("payload.unitCost","Unit cost"),col("payload.location","Location"))),
        new Schema("fuel-cards","OPS_FUEL_ENTRY","Station","Add fuel entry",false,
            List.of(device(),type("eventTime","Date and time","datetime-local",true),number("litres","Litres",0.001,100000,true),number("amount","Amount (NGN)",0,1000000000,true),text("cardLast4","Card last four digits",false),number("odometerKm","Odometer (km)",0,10000000,false),text("receipt","Receipt reference",false)),
            List.of(col("vehiclePlate","Vehicle"),col("name","Station"),col("payload.eventTime","Date"),num("payload.litres","Litres"),num("payload.amount","Amount (NGN)"),col("payload.cardLast4","Card ending"))),
        new Schema("calibration","OPS_CALIBRATION","Calibration profile","Add calibration",false,
            List.of(device(),number("tankCapacityLiters","Tank capacity (L)",0.001,100000,true),number("measurementRange","Sensor raw range",2,1000000,true),type("points","Calibration points","calibration",true),type("notes","Notes","textarea",false)),
            List.of(col("vehiclePlate","Vehicle"),col("name","Profile"),num("payload.tankCapacityLiters","Tank (L)"),num("payload.measurementRange","Raw range"),num("payload.pointCount","Points"),col("updatedAt","Updated"))),
        new Schema("camera-data","OPS_CAMERA_DATA","Plan name","Add data plan",false,
            List.of(device(),text("carrier","Carrier",true),text("phoneNumber","SIM phone number",false),number("allowanceMb","Monthly allowance (MB)",0,100000000,true),number("usedMb","Recorded usage (MB)",0,100000000,true),type("billingDate","Billing date","date",false),type("expiresAt","Expiry","date",false),select("status","Status","ACTIVE","PAUSED","EXPIRED")),
            List.of(col("vehiclePlate","Vehicle"),col("name","Plan"),col("payload.carrier","Carrier"),num("payload.allowanceMb","Allowance (MB)"),num("payload.usedMb","Used (MB)"),col("payload.expiresAt","Expiry"),col("payload.status","Status"))),
        new Schema("storage","OPS_STORAGE_POLICY","Policy name","Add storage policy",false,
            List.of(device(),number("retentionDays","Retention target (days)",1,3650,true),number("quotaGb","Capacity target (GB)",0.001,100000,true),type("preserveCritical","Protect critical evidence","checkbox",false),type("notes","Notes","textarea",false)),
            List.of(col("vehiclePlate","Vehicle"),col("name","Policy"),num("payload.retentionDays","Retention (days)"),num("payload.quotaGb","Capacity (GB)"),col("payload.preserveCritical","Protect critical"))),
        new Schema("maintenance-settings","OPS_MAINT_DEFAULTS","Profile name","Save defaults",true,
            List.of(number("intervalKm","Service interval (km)",1,1000000,true),number("intervalDays","Service interval (days)",1,3650,true),number("warningDays","Warning before due (days)",0,365,true),select("currency","Currency","NGN","KES","USD","GBP","EUR"),type("requireSignOff","Require job sign-off","checkbox",false),type("notes","Instructions","textarea",false)),
            List.of(col("name","Profile"),num("payload.intervalKm","Interval (km)"),num("payload.intervalDays","Interval (days)"),num("payload.warningDays","Warning (days)"),col("payload.currency","Currency")))
    ).stream().collect(Collectors.toUnmodifiableMap(Schema::id, value -> value));
}
