package com.trackpro.repository;

import com.trackpro.model.DeviceEntity;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DeviceRepository extends JpaRepository<DeviceEntity, UUID> {
    @Query("SELECT d FROM DeviceEntity d WHERE d.id>:after AND lower(coalesce(d.deviceType,''))<>'fuel sensor' ORDER BY d.id")
    List<DeviceEntity> connectivityBatch(@Param("after") UUID after,Pageable page);
    /** Live devices only: routed through a query so the archived-device filter applies (V58). */
    @Override
    @Query("SELECT d FROM DeviceEntity d WHERE d.id=:id")
    Optional<DeviceEntity> findById(@Param("id") UUID id);
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM DeviceEntity d WHERE d.imei=:imei")
    Optional<DeviceEntity> findActivationDevice(@Param("imei") String imei);
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.transaction.annotation.Transactional
    @Query("UPDATE DeviceEntity d SET d.activationStatus='PENDING',d.activationAttemptedAt=:started,d.serverConfigured=:server,d.apnConfigured=:apn WHERE d.id=:id AND d.simNumber=:sim AND ((:account IS NULL AND d.organisation IS NULL) OR d.organisation.id=:account) AND (d.activationConfirmedAt IS NULL OR d.activationConfirmedAt<:started)")
    int recordActivationPending(@Param("id") UUID id,@Param("account") UUID account,@Param("sim") String sim,@Param("started") Instant started,@Param("server") boolean server,@Param("apn") boolean apn);
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths={"organisation","owner","gatewayDevice"})
    @Query("SELECT d FROM DeviceEntity d WHERE d.id IN :ids")
    List<DeviceEntity> findDirectoryRows(@Param("ids") java.util.Collection<UUID> ids);
    @org.springframework.data.jpa.repository.EntityGraph(attributePaths={"organisation","owner","gatewayDevice"})
    @Query("SELECT DISTINCT d FROM DeviceEntity d LEFT JOIN d.owner owner LEFT JOIN d.assignedUsers assigned LEFT JOIN d.organisation account LEFT JOIN d.linkedAccounts linked " +
            "WHERE d.id IN :ids AND (:globalScope=true OR account.id IN :accountIds OR linked.id IN :accountIds OR (:personalScope=true AND (owner.id=:actor OR assigned.id=:actor)))")
    List<DeviceEntity> findScopedDirectoryRows(@Param("ids") java.util.Collection<UUID> ids,@Param("globalScope") boolean global,
            @Param("personalScope") boolean personal,@Param("actor") UUID actor,@Param("accountIds")java.util.Collection<UUID> accountIds);
    List<DeviceEntity> findByGatewayDeviceId(UUID id,Pageable pageable);
    List<DeviceEntity> findByGatewayDeviceIdAndDeviceTypeIgnoreCase(UUID id,String type,Pageable pageable);
    /** Admin device register: server-side search (name, IMEI, plate, account), status and plated-only filters. */
    @Query(value = "SELECT d FROM DeviceEntity d LEFT JOIN d.organisation org " +
            "WHERE (:search = '' OR lower(d.name) LIKE concat('%', :search, '%') OR lower(d.imei) LIKE concat('%', :search, '%') " +
            "OR lower(d.vehiclePlate) LIKE concat('%', :search, '%') OR lower(org.name) LIKE concat('%', :search, '%')) " +
            "AND (:anyStatus = true OR d.status IN :statuses) " +
            "AND (:anyAccount = true OR org.id = :accountId) " +
            "AND (:plated = false OR (d.vehiclePlate IS NOT NULL AND d.vehiclePlate <> '' AND d.vehiclePlate <> d.imei))",
            countQuery = "SELECT count(d) FROM DeviceEntity d LEFT JOIN d.organisation org " +
            "WHERE (:search = '' OR lower(d.name) LIKE concat('%', :search, '%') OR lower(d.imei) LIKE concat('%', :search, '%') " +
            "OR lower(d.vehiclePlate) LIKE concat('%', :search, '%') OR lower(org.name) LIKE concat('%', :search, '%')) " +
            "AND (:anyStatus = true OR d.status IN :statuses) " +
            "AND (:anyAccount = true OR org.id = :accountId) " +
            "AND (:plated = false OR (d.vehiclePlate IS NOT NULL AND d.vehiclePlate <> '' AND d.vehiclePlate <> d.imei))")
    Page<DeviceEntity> adminSearch(@Param("search") String search, @Param("anyStatus") boolean anyStatus,
            @Param("statuses") java.util.Collection<String> statuses, @Param("plated") boolean plated,
            @Param("anyAccount") boolean anyAccount, @Param("accountId") UUID accountId, Pageable pageable);
    @Query("SELECT d FROM DeviceEntity d LEFT JOIN d.organisation org LEFT JOIN d.gatewayDevice g LEFT JOIN g.organisation gorg " +
            "WHERE (:search = '' OR lower(d.name) LIKE concat('%', lower(:search), '%') OR lower(d.imei) LIKE concat('%', lower(:search), '%') OR lower(d.vehiclePlate) LIKE concat('%', lower(:search), '%')) " +
            "AND (:filterOrgs = false OR org.id IN :organisationIds OR gorg.id IN :organisationIds)")
    Page<DeviceEntity> searchAll(@Param("search") String search,@Param("filterOrgs") boolean filterOrgs,@Param("organisationIds") List<UUID> organisationIds,Pageable pageable);
    @Query("SELECT DISTINCT d FROM DeviceEntity d LEFT JOIN d.owner o LEFT JOIN d.assignedUsers au LEFT JOIN d.organisation org LEFT JOIN d.gatewayDevice g LEFT JOIN g.owner go LEFT JOIN g.assignedUsers gau LEFT JOIN g.organisation gorg " +
            "WHERE (o.id = :userId OR au.id = :userId OR org.id = :orgId OR go.id = :userId OR gau.id = :userId OR gorg.id = :orgId) " +
            "AND (:search = '' OR lower(d.name) LIKE concat('%', lower(:search), '%') OR lower(d.imei) LIKE concat('%', lower(:search), '%') OR lower(d.vehiclePlate) LIKE concat('%', lower(:search), '%')) " +
            "AND (:filterOrgs = false OR org.id IN :organisationIds OR gorg.id IN :organisationIds)")
    Page<DeviceEntity> searchAccessible(@Param("userId") UUID userId, @Param("orgId") UUID orgId,
            @Param("search") String search, @Param("filterOrgs") boolean filterOrgs,
            @Param("organisationIds") List<UUID> organisationIds, Pageable pageable);
    boolean existsByImei(String imei);
    Optional<DeviceEntity> findByImei(String imei);
    Optional<DeviceEntity> findByBleMacAddressIgnoreCase(String bleMacAddress);
    @Query("SELECT DISTINCT d FROM DeviceEntity d LEFT JOIN d.owner o LEFT JOIN d.assignedUsers au LEFT JOIN d.gatewayDevice g LEFT JOIN g.owner go LEFT JOIN g.assignedUsers gau WHERE o.id = :ownerId OR au.id = :ownerId OR go.id = :ownerId OR gau.id = :ownerId")
    Page<DeviceEntity> findByOwnerId(@Param("ownerId") UUID ownerId, Pageable pageable);
    @Query("SELECT DISTINCT d FROM DeviceEntity d LEFT JOIN d.owner o LEFT JOIN d.assignedUsers au LEFT JOIN d.organisation org LEFT JOIN d.gatewayDevice g LEFT JOIN g.owner go LEFT JOIN g.assignedUsers gau LEFT JOIN g.organisation gorg WHERE o.id = :ownerId OR au.id = :ownerId OR org.id = :orgId OR go.id = :ownerId OR gau.id = :ownerId OR gorg.id = :orgId")
    Page<DeviceEntity> findByOwnerIdOrOrganisationId(@Param("ownerId") UUID ownerId, @Param("orgId") UUID orgId, Pageable pageable);
    @Query("SELECT DISTINCT d FROM DeviceEntity d LEFT JOIN d.owner o LEFT JOIN d.assignedUsers au LEFT JOIN d.gatewayDevice g LEFT JOIN g.owner go LEFT JOIN g.assignedUsers gau WHERE d.id = :id AND (o.id = :ownerId OR au.id = :ownerId OR go.id = :ownerId OR gau.id = :ownerId)")
    Optional<DeviceEntity> findByIdAndOwnerId(@Param("id") UUID id, @Param("ownerId") UUID ownerId);
    @Query("SELECT DISTINCT d FROM DeviceEntity d LEFT JOIN d.owner o LEFT JOIN d.assignedUsers au LEFT JOIN d.organisation org LEFT JOIN d.gatewayDevice g LEFT JOIN g.owner go LEFT JOIN g.assignedUsers gau LEFT JOIN g.organisation gorg WHERE d.id = :id AND (o.id = :userId OR au.id = :userId OR org.id = :orgId OR go.id = :userId OR gau.id = :userId OR gorg.id = :orgId)")
    Optional<DeviceEntity> findByIdAndOwnerOrOrganisation(@Param("id") UUID id, @Param("userId") UUID userId, @Param("orgId") UUID orgId);
    Page<DeviceEntity> findByOrganisationId(UUID organisationId, Pageable pageable);
    List<DeviceEntity> findByStatusNot(String status);
    long countByStatus(String status);
    /** Conditional claim: exactly one scheduler instance wins a timed-out PENDING attempt; the new attempt time keeps it out of the next sweep while in flight. */
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.transaction.annotation.Transactional
    @Query("UPDATE DeviceEntity d SET d.activationAttempts=d.activationAttempts+1,d.activationAttemptedAt=:now WHERE d.id=:id AND d.activationStatus='PENDING' AND d.activationAttempts=:attempts AND d.activationAttemptedAt<:cutoff")
    int claimActivationRetry(@Param("id") UUID id,@Param("attempts") int attempts,@Param("cutoff") Instant cutoff,@Param("now") Instant now);
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.transaction.annotation.Transactional
    @Query("UPDATE DeviceEntity d SET d.activationStatus='UNREACHABLE' WHERE d.id=:id AND d.activationStatus='PENDING' AND d.activationAttempts=:attempts AND d.activationAttemptedAt<:cutoff")
    int markActivationUnreachable(@Param("id") UUID id,@Param("attempts") int attempts,@Param("cutoff") Instant cutoff);
    List<DeviceEntity> findByActivationStatusAndActivationAttemptedAtBefore(String activationStatus, Instant before,Pageable pageable);
    Optional<DeviceEntity> findBySimNumber(String simNumber);
    List<DeviceEntity> findByDeviceTypeIgnoreCase(String deviceType);
    List<DeviceEntity> findByGatewayDeviceIdInAndDeviceTypeIgnoreCase(List<UUID> gatewayDeviceIds, String deviceType);
    @Query("SELECT DISTINCT d FROM DeviceEntity d LEFT JOIN d.owner o LEFT JOIN d.assignedUsers au LEFT JOIN d.organisation org " +
            "WHERE lower(d.deviceType) = 'dashcam' AND (o.id = :userId OR au.id = :userId OR org.id = :orgId) ORDER BY d.name")
    List<DeviceEntity> findAccessibleDashcams(@Param("userId") UUID userId, @Param("orgId") UUID orgId);
    /** Live (non-archived) devices per account, largest first: [accountId, accountName, count]. */
    @Query("SELECT a.id, a.name, count(d) FROM DeviceEntity d JOIN d.organisation a GROUP BY a.id, a.name ORDER BY count(d) DESC")
    java.util.List<Object[]> countPerOrganisation();
}
