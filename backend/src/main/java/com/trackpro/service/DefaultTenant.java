package com.trackpro.service;

import com.trackpro.model.OrganisationEntity;
import com.trackpro.model.UserEntity;
import com.trackpro.repository.OrganisationRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Fleet ownership is separate from the protected root user's platform privileges. */
@Service
public class DefaultTenant {
    public static final UUID ID=UUID.fromString("a7d98b3c-5204-439f-91ce-134f7a42b801");
    private final OrganisationRepository organisations;
    public DefaultTenant(OrganisationRepository organisations){this.organisations=organisations;}
    public OrganisationEntity get(){return organisations.findById(ID).orElseThrow(()->new IllegalStateException("Default fleet account has not been provisioned"));}
    public OrganisationEntity forOwner(UserEntity owner){return owner!=null&&owner.getOrganisation()!=null?owner.getOrganisation():get();}
    @Transactional
    public void ensure(){
        if(organisations.existsById(ID))return;
        if(organisations.existsBySlug("smarttracker"))throw new IllegalStateException("Reserved default fleet account slug is already in use; operator review required");
        var account=new OrganisationEntity();account.setId(ID);account.setName("SmartTracker");account.setSlug("smarttracker");
        account.setAdminEmail("");account.setPlan("Basic + AI");account.setPlatformDefault(true);
        organisations.saveAndFlush(account);
        if(alertRules!=null)alertRules.seedDefaults(account);
    }
    @org.springframework.beans.factory.annotation.Autowired(required=false) private AlertRuleService alertRules;
}
