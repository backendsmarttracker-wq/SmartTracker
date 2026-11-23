package com.trackpro.service;

import com.trackpro.dto.organisation.*;
import com.trackpro.exception.*;
import com.trackpro.model.OrganisationEntity;
import com.trackpro.repository.OrganisationRepository;
import java.util.UUID;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;

/** Compatibility routes share the account hierarchy, limits and retention policy. */
@Service
public class AdminOrganisationService {
    private final OrganisationRepository accounts;
    private final AccountDirectoryService directory;
    public AdminOrganisationService(OrganisationRepository accounts,AccountDirectoryService directory){this.accounts=accounts;this.directory=directory;}
    public Page<OrganisationDto> list(Pageable page){return directory.list(page,"",null,null);}
    public OrganisationDto get(UUID id){return directory.get(id);}
    public OrganisationDto create(OrganisationCreateRequest request){return directory.create(request);}
    public OrganisationDto update(UUID id,OrganisationUpdateRequest request){return directory.update(id,request);}
    public void delete(UUID id){protectDefault(id);directory.delete(id);}
    public OrganisationDto setStatus(UUID id,String status){if(!"Active".equals(status))protectDefault(id);return directory.update(id,new OrganisationUpdateRequest(null,null,status,0));}
    private void protectDefault(UUID id){var row=accounts.findById(id).orElseThrow(()->new NotFoundException("Account not found"));if(row.isPlatformDefault()||DefaultTenant.ID.equals(id))throw new BadRequestException("Default fleet account is protected");}
    static OrganisationDto toDto(OrganisationEntity row){return new OrganisationDto(row.getId(),row.getName(),row.getSlug(),row.getPlan(),row.getStatus(),row.getAdminEmail(),row.getVehicleLimit(),row.getCreatedAt(),row.getUpdatedAt(),row.getParentId(),row.isPlatformDefault(),row.getTrialExpiresAt(),row.getUserLimit());}
}
