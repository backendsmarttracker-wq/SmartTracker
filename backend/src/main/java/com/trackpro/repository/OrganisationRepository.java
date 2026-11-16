package com.trackpro.repository;

import com.trackpro.model.OrganisationEntity;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrganisationRepository extends JpaRepository<OrganisationEntity, UUID> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("SELECT o FROM OrganisationEntity o WHERE o.id=:id")
    Optional<OrganisationEntity> lockById(@org.springframework.data.repository.query.Param("id") UUID id);
    @org.springframework.data.jpa.repository.Query("""
      SELECT o FROM OrganisationEntity o WHERE (:globalScope=true OR o.id IN :ids)
      AND (:search='' OR lower(o.name) LIKE :search ESCAPE '!' OR lower(o.slug) LIKE :search ESCAPE '!' OR lower(o.adminEmail) LIKE :search ESCAPE '!')
      AND (:plan='' OR o.plan=:plan) AND (:status='' OR o.status=:status)
      """)
    Page<OrganisationEntity> directory(boolean globalScope,java.util.Collection<UUID> ids,String search,String plan,String status,Pageable pageable);
    boolean existsBySlug(String slug);
    Optional<OrganisationEntity> findBySlug(String slug);
    Page<OrganisationEntity> findByStatus(String status, Pageable pageable);
    @org.springframework.data.jpa.repository.Query("SELECT o.id FROM OrganisationEntity o WHERE o.parentId IN :parents ORDER BY o.id")
    java.util.List<UUID> findChildIds(@org.springframework.data.repository.query.Param("parents") java.util.Collection<UUID> parents,Pageable limit);
}
