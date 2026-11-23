package com.trackpro.security;

import com.trackpro.exception.NotFoundException;
import com.trackpro.repository.OrganisationRepository;
import java.util.*;
import org.springframework.core.env.Environment;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Bounded deterministic account traversal; never turns absent/invalid scope into global access. */
@Component
public class AccountTree {
    private final OrganisationRepository accounts;
    private final int maximumDepth,maximumAccounts;
    public AccountTree(OrganisationRepository accounts,Environment environment){
        this.accounts=accounts;
        maximumDepth=environment.getProperty("TRACKPRO_MAX_ACCOUNT_DEPTH",Integer.class,6);
        maximumAccounts=environment.getProperty("TRACKPRO_MAX_MANAGED_ACCOUNTS",Integer.class,1000);
        if(maximumDepth<1||maximumDepth>32||maximumAccounts<1||maximumAccounts>10000)throw new IllegalStateException("Invalid account hierarchy limits");
    }
    @Transactional(readOnly=true)
    public Set<UUID> subtree(UUID root){
        if(root==null)return Set.of();
        if(!accounts.existsById(root))throw new NotFoundException("Account not found");
        var found=new LinkedHashSet<UUID>();found.add(root);List<UUID> frontier=List.of(root);int depth=0;
        while(!frontier.isEmpty()){
            var children=new ArrayList<>(accounts.findChildIds(frontier,PageRequest.of(0,maximumAccounts+1)));
            children.sort(Comparator.naturalOrder());
            if(!children.isEmpty()&&depth>=maximumDepth)throw new IllegalStateException("Account hierarchy exceeds configured depth");
            for(UUID child:children){if(!found.add(child))throw new IllegalStateException("Account hierarchy contains a cycle");if(found.size()>maximumAccounts)throw new IllegalStateException("Account hierarchy exceeds configured size");}
            frontier=children;depth++;
        }
        return Collections.unmodifiableSet(found);
    }
    public Set<UUID> select(Set<UUID> permitted,Collection<UUID> requested){
        if(requested==null)return permitted;
        var selected=new LinkedHashSet<UUID>();
        for(UUID id:requested){if(id==null||!permitted.contains(id))throw new org.springframework.security.access.AccessDeniedException("Selected account is outside the permitted tree");selected.add(id);}
        return Collections.unmodifiableSet(selected);
    }
    /** Suspended ancestors suspend descendants too; missing/cyclic ancestry fails closed. */
    @Transactional(readOnly=true)
    public boolean active(UUID id){
        var visited=new HashSet<UUID>();
        while(id!=null){
            if(!visited.add(id)||visited.size()>maximumDepth+1)return false;
            var row=accounts.findById(id).orElse(null);
            if(row==null||!AccountStatus.operational(row.getStatus()))return false;
            if(row.getTrialExpiresAt()!=null&&!row.getTrialExpiresAt().isAfter(java.time.Instant.now()))return false;
            id=row.getParentId();
        }
        return !visited.isEmpty();
    }
    @Transactional(readOnly=true)
    public UUID validateChild(UUID parent){
        var visited=new HashSet<UUID>();UUID root=parent;
        while(parent!=null){
            if(!visited.add(parent)||visited.size()>maximumDepth)throw new com.trackpro.exception.BadRequestException("Account depth limit reached");
            var row=accounts.findById(parent).orElseThrow(()->new NotFoundException("Parent account not found"));
            if(!AccountStatus.operational(row.getStatus()))throw new com.trackpro.exception.BadRequestException("Parent account is not active");
            if(row.getTrialExpiresAt()!=null)throw new com.trackpro.exception.BadRequestException("Trial accounts cannot create subaccounts");
            root=parent;parent=row.getParentId();
        }
        if(root!=null&&subtree(root).size()>=maximumAccounts)throw new com.trackpro.exception.BadRequestException("Managed account limit reached");
        return root;
    }
    public UUID root(UUID id){
        var visited=new HashSet<UUID>();UUID root=id;
        while(id!=null){if(!visited.add(id)||visited.size()>maximumDepth+1)throw new com.trackpro.exception.BadRequestException("Invalid account hierarchy");var row=accounts.findById(id).orElseThrow(()->new NotFoundException("Account not found"));root=id;id=row.getParentId();}
        return root;
    }
}
