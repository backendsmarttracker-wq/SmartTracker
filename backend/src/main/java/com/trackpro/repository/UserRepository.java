package com.trackpro.repository;

import com.trackpro.model.UserEntity;
import com.trackpro.model.RoleName;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<UserEntity, UUID> {
    long countByOrganisationIdAndEnabledTrue(UUID organisationId);
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths={"organisation"})
    @Query("SELECT u FROM UserEntity u JOIN u.roles r WHERE r.name=:role AND (:globalScope=true OR u.organisation.id IN :accounts) AND (lower(u.displayName) LIKE :search ESCAPE '!' OR lower(u.email) LIKE :search ESCAPE '!')")
    Page<UserEntity> driverDirectory(@Param("role") RoleName role,@Param("globalScope")boolean globalScope,@Param("accounts")java.util.Collection<UUID> accounts,@Param("search")String search,Pageable pageable);
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths={"organisation"})
    @Query("SELECT u FROM UserEntity u WHERE :search='' OR lower(u.email) LIKE :search ESCAPE '!' OR lower(u.displayName) LIKE :search ESCAPE '!'")
    Page<UserEntity> platformDirectory(@Param("search")String search,Pageable page);
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths={"organisation"})
    @Query("SELECT u FROM UserEntity u WHERE u.organisation.id=:account AND NOT EXISTS (SELECT r FROM u.roles r WHERE r.name IN (com.trackpro.model.RoleName.SUPER_ADMIN,com.trackpro.model.RoleName.PLATFORM_SUPER_ADMIN,com.trackpro.model.RoleName.PLATFORM_ADMIN)) AND (:search='' OR lower(u.email) LIKE :search ESCAPE '!' OR lower(u.displayName) LIKE :search ESCAPE '!')")
    Page<UserEntity> accountDirectory(@Param("account") UUID account,@Param("search") String search,Pageable page);
    long countByAccessProfileId(UUID profileId);
    Optional<UserEntity> findByEmailIgnoreCase(String email);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from UserEntity u where u.id = :id")
    Optional<UserEntity> findForAuthenticationUpdate(@Param("id") UUID id);
    boolean existsByEmailIgnoreCase(String email);

    @Query("SELECT u FROM UserEntity u WHERE u.id=:id AND (u.id=:userId OR u.organisation.id=:orgId)")
    Optional<UserEntity> findAccessibleScorecardSubject(@Param("id") UUID id,@Param("userId") UUID userId,@Param("orgId") UUID organisationId);

    @Query("SELECT u FROM UserEntity u JOIN u.roles r WHERE r.name = :role AND u.organisation.id = :orgId AND u.enabled = true")
    Page<UserEntity> findByOrganisationIdAndRoleName(@Param("orgId") UUID orgId, @Param("role") RoleName role, Pageable pageable);

    @Query("SELECT u FROM UserEntity u JOIN u.roles r WHERE r.name = :role AND u.enabled = true")
    Page<UserEntity> findByRoleName(@Param("role") RoleName role, Pageable pageable);
}
