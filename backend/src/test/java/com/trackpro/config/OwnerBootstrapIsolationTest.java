package com.trackpro.config;

import com.trackpro.repository.*;
import com.trackpro.model.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.security.crypto.password.PasswordEncoder;
import static org.mockito.Mockito.*;

class OwnerBootstrapIsolationTest {
    @Test void normalAndProductionStartupNeverSeedAnOwner(){
        for(String profile:List.of("prod","dev","test")){
            var roles=mock(RoleRepository.class);var users=mock(UserRepository.class);var encoder=mock(PasswordEncoder.class);
            for(var name:RoleName.values()){var role=new RoleEntity();role.setName(name);when(roles.findByName(name)).thenReturn(Optional.of(role));}
            var env=new MockEnvironment();env.setActiveProfiles(profile);
            var props=new BootstrapAdminProperties(true,"unused@example.test","not-read","Unused");
            new DataInitializer(roles,users,encoder,props,env,mock(com.trackpro.service.DefaultTenant.class)).run(new DefaultApplicationArguments());
            verifyNoInteractions(users,encoder);
        }
    }
    @Test void previewSeedRequiresBothH2AndNonProduction(){
        var roles=mock(RoleRepository.class);var users=mock(UserRepository.class);var encoder=mock(PasswordEncoder.class);
        for(var name:RoleName.values()){var role=new RoleEntity();role.setName(name);when(roles.findByName(name)).thenReturn(Optional.of(role));}
        var env=new MockEnvironment().withProperty("spring.datasource.url","jdbc:postgresql://invalid.local/not-used");env.setActiveProfiles("local-preview");
        new DataInitializer(roles,users,encoder,new BootstrapAdminProperties(true,"unused@example.test","not-read","Unused"),env,mock(com.trackpro.service.DefaultTenant.class)).run(new DefaultApplicationArguments());
        verifyNoInteractions(users,encoder);
    }
}
