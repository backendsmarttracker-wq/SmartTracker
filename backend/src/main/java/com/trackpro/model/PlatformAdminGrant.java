package com.trackpro.model;

import com.trackpro.security.PlatformCapability;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name="platform_admin_grants")
public class PlatformAdminGrant {
    @Id private UUID id;
    @Column(name="user_id",nullable=false) private UUID userId;
    @Enumerated(EnumType.STRING) @Column(nullable=false,length=64) private PlatformCapability capability;
    @Column(name="organisation_id") private UUID organisationId;
    @Column(name="platform_wide",nullable=false) private boolean platformWide;
    @Column(name="granted_by",nullable=false) private UUID grantedBy;
    @Column(name="created_at",nullable=false) private Instant createdAt;
    public UUID getId(){return id;}public void setId(UUID value){id=value;}
    public UUID getUserId(){return userId;}public void setUserId(UUID value){userId=value;}
    public PlatformCapability getCapability(){return capability;}public void setCapability(PlatformCapability value){capability=value;}
    public UUID getOrganisationId(){return organisationId;}public void setOrganisationId(UUID value){organisationId=value;}
    public boolean isPlatformWide(){return platformWide;}public void setPlatformWide(boolean value){platformWide=value;}
    public UUID getGrantedBy(){return grantedBy;}public void setGrantedBy(UUID value){grantedBy=value;}
    public Instant getCreatedAt(){return createdAt;}public void setCreatedAt(Instant value){createdAt=value;}
}
