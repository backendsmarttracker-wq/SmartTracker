package com.trackpro.bootstrap;

import java.io.*;
import java.util.*;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Minimal CLI context: no component scan, network listeners, schedules or application providers. */
@Configuration(proxyBeanMethods=false)
@Profile("owner-command")
@ImportAutoConfiguration({
    org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration.class,
    org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration.class,
    org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration.class,
    org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration.class
})
public class OwnerCommandConfiguration {
    @Bean ApplicationRunner createOwner(JdbcTemplate jdbc,PlatformTransactionManager manager){
        return args->{
            validateArguments(args);
            // Use one reader: creating a second reader can lose prefetched password bytes.
            Reader input=new InputStreamReader(System.in,java.nio.charset.StandardCharsets.UTF_8);
            String email=args.containsOption("credentials-stdin")?readEmail(input):args.getOptionValues("email").get(0);
            // Seed reference roles only; this never creates or promotes an account automatically.
            for(var role:com.trackpro.model.RoleName.values())jdbc.update("INSERT INTO roles(id,name) SELECT ?,? WHERE NOT EXISTS(SELECT 1 FROM roles WHERE name=?)",UUID.randomUUID(),role.name(),role.name());
            var provisioner=new OwnerProvisioner(jdbc,new TransactionTemplate(manager),new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(12));
            provisioner.create(email,()->readLine(input,73,"Owner password"));
            System.out.println("Owner created; audited successfully. No credentials are printed.");
        };
    }
    static void validateArguments(ApplicationArguments args){
        boolean privateInput=args.getOptionNames().equals(Set.of("credentials-stdin"))
                &&args.getOptionValues("credentials-stdin").isEmpty();
        boolean legacyInput=args.getOptionNames().equals(Set.of("email","password-stdin"))
                &&args.getOptionValues("email").size()==1&&args.getOptionValues("password-stdin").isEmpty();
        if(!args.getNonOptionArgs().equals(List.of("create-owner"))||(!privateInput&&!legacyInput))
            throw new IllegalArgumentException("Usage: create-owner --credentials-stdin, or create-owner --email=<email> --password-stdin; credential arguments are not accepted");
    }
    static String readEmail(Reader input){
        char[] email=readLine(input,320,"Owner email");
        try{return new String(email);}finally{Arrays.fill(email,'\0');}
    }
    static char[] readPassword(InputStream input){
        return readLine(new InputStreamReader(input,java.nio.charset.StandardCharsets.UTF_8),73,"Owner password");
    }
    private static char[] readLine(Reader reader,int limit,String label){
        char[] buffer=new char[limit];int length=0;
        try{
            int value;
            while((value=reader.read())!=-1&&value!='\n'){
                if(value=='\r')continue;
                if(length==buffer.length)throw new IllegalArgumentException(label+" input exceeds the limit");
                buffer[length++]=(char)value;
            }
            return Arrays.copyOf(buffer,length);
        }catch(IOException failure){throw new IllegalStateException("Could not read owner credentials from stdin");}
        finally{Arrays.fill(buffer,'\0');}
    }
}
