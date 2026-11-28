package com.trackpro;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class TrackProApplication {
    /** All instants are UTC: pinned before any context, driver or Hibernate setting reads the default zone. */
    static void pinUtc(){
        System.setProperty("user.timezone","UTC");
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(java.time.ZoneOffset.UTC));
    }
    public static void main(String[] args) {
        pinUtc();
        if(args.length>0&&com.trackpro.bootstrap.VideoMediaCommand.NAMES.contains(args[0]))
            System.exit(com.trackpro.bootstrap.VideoMediaCommand.run(args));
        if(args.length>0&&args[0].equals(com.trackpro.bootstrap.MigrationCommand.NAME))
            System.exit(com.trackpro.bootstrap.MigrationCommand.run(args));
        if(args.length>0&&args[0].equals("create-owner")){
            var command=new SpringApplication(com.trackpro.bootstrap.OwnerCommandConfiguration.class);
            command.setWebApplicationType(org.springframework.boot.WebApplicationType.NONE);
            command.setAdditionalProfiles("owner-command");
            try(var context=command.run(args)){ /* Closing the command context ends all resources. */ }
            return;
        }
        SpringApplication.run(TrackProApplication.class, args);
    }
}
