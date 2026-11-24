package com.trackpro.repository;
import com.trackpro.model.PlaceEntity;
import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;
public interface PlaceRepository extends JpaRepository<PlaceEntity, UUID> {
    List<PlaceEntity> findByOrganisationIdOrderByNameAsc(UUID organisationId);
    List<PlaceEntity> findTop1000ByOrderByNameAsc();
    Optional<PlaceEntity> findByIdAndOrganisationId(UUID id, UUID organisationId);
    List<PlaceEntity> findByOrganisationIdAndActiveTrue(UUID organisationId, org.springframework.data.domain.Pageable page);
}
