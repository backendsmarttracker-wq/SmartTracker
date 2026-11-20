package com.trackpro.demo;

import com.trackpro.model.DeviceEntity;
import com.trackpro.model.OrganisationEntity;
import com.trackpro.model.RoleName;
import com.trackpro.model.UserEntity;
import com.trackpro.repository.DeviceRepository;
import com.trackpro.repository.OrganisationRepository;
import com.trackpro.repository.RoleRepository;
import com.trackpro.repository.UserRepository;
import java.util.LinkedHashSet;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Keeps the showcase demo account in shape on every start: one demo-flagged account, one VIEWER user whose
 * password follows configuration, and the simulated vehicles. It never adopts an existing non-demo user or
 * device, so a clashing email or IMEI leaves real data untouched and only logs a warning.
 */
@Component
@ConditionalOnProperty(prefix="trackpro.demo",name="enabled",havingValue="true")
public class DemoAccountProvisioner implements ApplicationRunner {
    private static final Logger log=LoggerFactory.getLogger(DemoAccountProvisioner.class);
    static final String SLUG="smart-tracker-demo";
    record Vehicle(String imei,String name,String plate){}
    static final List<Vehicle> VEHICLES=List.of(
            new Vehicle("999001000000001","Delivery Van 01","KDM 101D"),
            new Vehicle("999001000000002","Delivery Van 02","KDM 202D"),
            new Vehicle("999001000000003","Service Pickup 03","KDM 303D"),
            new Vehicle("999001000000004","Sales Car 04","KDM 404D"),
            new Vehicle("999001000000005","Long-haul Truck 05","KDM 505D"));

    private final OrganisationRepository organisations;private final UserRepository users;private final RoleRepository roles;
    private final DeviceRepository devices;private final PasswordEncoder encoder;private final TransactionTemplate transaction;
    private final String email;private final String password;

    public DemoAccountProvisioner(OrganisationRepository organisations,UserRepository users,RoleRepository roles,DeviceRepository devices,
            PasswordEncoder encoder,TransactionTemplate transaction,@Value("${trackpro.demo.email:}") String email,@Value("${trackpro.demo.password:}") String password){
        this.organisations=organisations;this.users=users;this.roles=roles;this.devices=devices;this.encoder=encoder;this.transaction=transaction;
        this.email=email==null?"":email.trim().toLowerCase(java.util.Locale.ROOT);this.password=password==null?"":password;
    }

    @Override public void run(ApplicationArguments args){
        if(email.isEmpty()||password.length()<15){log.warn("Demo account not provisioned: TRACKPRO_DEMO_EMAIL and a TRACKPRO_DEMO_PASSWORD of at least 15 characters are required");return;}
        transaction.executeWithoutResult(status->provision());
    }

    void provision(){
        var account=organisations.findBySlug(SLUG).orElseGet(()->{
            var created=new OrganisationEntity();created.setName("Smart Tracker Demo");created.setSlug(SLUG);created.setPlan("Advanced + AI");
            created.setStatus("Active");created.setAdminEmail(email);created.setVehicleLimit(VEHICLES.size());created.setDefaultSpeedLimitKmh(80);
            return created;
        });
        account.setDemo(true);
        account=organisations.saveAndFlush(account);

        var existing=users.findByEmailIgnoreCase(email);
        if(existing.isPresent()&&(existing.get().getOrganisation()==null||!existing.get().getOrganisation().getId().equals(account.getId()))){
            log.warn("Demo account not provisioned: {} already belongs to a non-demo user",email);return;
        }
        var user=existing.orElseGet(UserEntity::new);
        user.setEmail(email);user.setDisplayName("Demo User");user.setEnabled(true);user.setOrganisation(account);
        user.setRoles(new LinkedHashSet<>(List.of(roles.findByName(RoleName.VIEWER).orElseThrow())));
        if(user.getPasswordHash()==null||!encoder.matches(password,user.getPasswordHash()))user.setPasswordHash(encoder.encode(password));
        user=users.saveAndFlush(user);

        for(var vehicle:VEHICLES){
            var device=devices.findByImei(vehicle.imei()).orElse(null);
            if(device!=null&&(device.getOrganisation()==null||!device.getOrganisation().getId().equals(account.getId()))){
                log.warn("Demo vehicle {} skipped: its IMEI belongs to a non-demo device",vehicle.name());continue;
            }
            if(device==null){
                device=new DeviceEntity();device.setImei(vehicle.imei());device.setOrganisation(account);device.setOwner(user);
                device.setDeviceType("GPS Tracker");device.setManufacturer("Smart Tracker");device.setModel("Demo simulator");device.setStatus("Offline");
            }
            device.setName(vehicle.name());device.setVehiclePlate(vehicle.plate());
            device.setSimNumber("Demo SIM");device.setMobileCarrier("Simulated");
            devices.save(device);
        }
        log.info("Demo account ready with {} simulated vehicles",VEHICLES.size());
    }
}
