package com.trackpro.bootstrap;

import java.util.List;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Release-time schema migration: {@code java -jar app.jar migrate}.
 * Runs Flyway with the migration identity only, in a minimal non-web context, then exits.
 * Exit codes: 0 migrated/validated, 1 migration or configuration failure, 2 usage error.
 */
public final class MigrationCommand {
    public static final String NAME="migrate";
    public static final String PROFILE="migrate-command";
    public static final int OK=0,FAILED=1,USAGE=2;
    private MigrationCommand(){}

    public static int run(String[] args){return run(args,null);}

    public static int run(String[] args,ConfigurableEnvironment environment){
        try{validateArguments(args);}
        catch(IllegalArgumentException usage){System.err.println(usage.getMessage());return USAGE;}
        var command=new SpringApplication(MigrationCommandConfiguration.class);
        command.setWebApplicationType(WebApplicationType.NONE);
        // Credentials must never arrive as arguments; the argument list is fixed above and not parsed as properties.
        command.setAddCommandLineProperties(false);
        command.setAdditionalProfiles(PROFILE);
        if(environment!=null)command.setEnvironment(environment);
        try(var context=command.run(args)){
            return OK;
        }catch(RuntimeException failure){
            System.err.println("Migration failed: "+describe(failure));
            return FAILED;
        }
    }

    /** Only the bare command is accepted; anything else could smuggle configuration or credentials. */
    static void validateArguments(String[] args){
        if(args==null||!List.of(args).equals(List.of(NAME)))
            throw new IllegalArgumentException("Usage: migrate (no further arguments; configuration is read from the environment)");
    }

    private static String describe(Throwable failure){
        Throwable root=failure;
        while(root.getCause()!=null&&root.getCause()!=root)root=root.getCause();
        String message=root.getMessage()==null?"":root.getMessage();
        // Keep the message to one bounded line; Flyway/JDBC messages never contain the password.
        message=message.replaceAll("\\s+"," ");
        if(message.length()>400)message=message.substring(0,400)+"...";
        return root.getClass().getSimpleName()+(message.isEmpty()?"":": "+message);
    }
}
