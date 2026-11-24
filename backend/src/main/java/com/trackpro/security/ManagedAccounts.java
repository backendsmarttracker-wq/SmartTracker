package com.trackpro.security;

import com.trackpro.exception.BadRequestException;
import com.trackpro.exception.NotFoundException;
import com.trackpro.repository.OrganisationRepository;
import com.trackpro.service.DefaultTenant;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Resolves the account that fleet records (zones, places, …) are read from or written to.
 * An explicit account must be inside the caller's managed tree. Without one, the caller's own account is used,
 * and platform administrators without an own account work in the platform's default fleet account.
 */
@Component
public class ManagedAccounts {
    private final AccountScopeResolver scopes;
    private final AccountTree tree;
    private final OrganisationRepository accounts;

    public ManagedAccounts(AccountScopeResolver scopes, AccountTree tree, OrganisationRepository accounts) {
        this.scopes = scopes;
        this.tree = tree;
        this.accounts = accounts;
    }

    /** Account to create a record in; validates scope and that the account (and its ancestors) are active. */
    @Transactional(readOnly = true)
    public UUID forWrite(UUID requested) {
        var scope = scopes.resolve(PlatformCapability.DEVICE_MANAGE);
        UUID id = requested != null ? requested : scope.ownAccountId() != null ? scope.ownAccountId() : scope.global() ? DefaultTenant.ID : null;
        if (id == null) throw new BadRequestException("Choose the account this record belongs to");
        requireWritable(scope, id);
        return id;
    }

    /** Throws unless the caller may change records of this account. */
    @Transactional(readOnly = true)
    public void requireWritable(UUID account) {
        requireWritable(scopes.resolve(PlatformCapability.DEVICE_MANAGE), account);
    }

    /** Accounts to list; {@code null} means every account (platform-wide callers without a selection). */
    @Transactional(readOnly = true)
    public Collection<UUID> forRead(UUID requested) {
        var scope = scopes.resolve(PlatformCapability.DEVICE_READ);
        if (requested != null) {
            if (!scope.permits(requested) && !requested.equals(scope.ownAccountId())) throw new AccessDeniedException("Selected account is unavailable");
            return Set.of(requested);
        }
        if (scope.global()) return null;
        var ids = new java.util.LinkedHashSet<UUID>(scope.accountIds());
        if (scope.ownAccountId() != null) ids.add(scope.ownAccountId());
        return ids;
    }

    /** Whether the caller may read records of this account. */
    @Transactional(readOnly = true)
    public boolean canRead(UUID account) {
        if (account == null) return false;
        var scope = scopes.resolve(PlatformCapability.DEVICE_READ);
        return scope.permits(account) || account.equals(scope.ownAccountId());
    }

    private void requireWritable(AccountScopeResolver.Scope scope, UUID id) {
        if (!scope.permits(id)) throw new AccessDeniedException("You cannot manage records for this account");
        var account = accounts.findById(id).orElseThrow(() -> new NotFoundException("Account not found"));
        if (!AccountStatus.operational(account.getStatus()) || !tree.active(id))
            throw new AccessDeniedException("Selected account or an ancestor is not active");
    }
}
