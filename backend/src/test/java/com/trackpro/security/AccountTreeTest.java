package com.trackpro.security;

import com.trackpro.repository.OrganisationRepository;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AccountTreeTest {
    com.trackpro.model.OrganisationEntity account(UUID id,UUID parent,String status){var row=new com.trackpro.model.OrganisationEntity();row.setId(id);row.setParentId(parent);row.setStatus(status);when(accounts.findById(id)).thenReturn(Optional.of(row));return row;}
    @Test void inactiveOrMissingAncestorsCloseDescendantAccess(){
        var tree=tree(new MockEnvironment());var parent=account(root,null,"Active");account(child,root,"Active");assertTrue(tree.active(child));parent.setStatus("Suspended");assertFalse(tree.active(child));parent.setStatus("Churned");assertFalse(tree.active(child));parent.setStatus("Active");when(accounts.findById(root)).thenReturn(Optional.empty());assertFalse(tree.active(child));
    }
    @Test void childCreationChecksAncestorsDepthAndCapacity(){
        var tree=tree(new MockEnvironment().withProperty("TRACKPRO_MAX_ACCOUNT_DEPTH","1"));account(root,null,"Active");account(child,root,"Active");assertEquals(root,tree.validateChild(root));assertThrows(com.trackpro.exception.BadRequestException.class,()->tree.validateChild(child));
        account(root,null,"Suspended");assertThrows(com.trackpro.exception.BadRequestException.class,()->tree.validateChild(root));
    }
    final OrganisationRepository accounts=mock(OrganisationRepository.class);
    final UUID root=UUID.randomUUID(),child=UUID.randomUUID(),grandchild=UUID.randomUUID();
    AccountTree tree(MockEnvironment environment){when(accounts.existsById(root)).thenReturn(true);return new AccountTree(accounts,environment);}
    @Test void includesOwnAccountAndAllDescendantsWithStableOrder(){
        UUID other=UUID.randomUUID();var tree=tree(new MockEnvironment());
        when(accounts.findChildIds(eq(List.of(root)),any())).thenReturn(List.of(other,child));
        when(accounts.findChildIds(eq(new ArrayList<>(new TreeSet<>(List.of(child,other)))),any())).thenReturn(List.of(grandchild));
        var expected=new ArrayList<UUID>();expected.add(root);expected.addAll(new TreeSet<>(List.of(child,other)));expected.add(grandchild);
        assertEquals(expected,new ArrayList<>(tree.subtree(root)));assertThrows(UnsupportedOperationException.class,()->tree.subtree(root).clear());
    }
    @Test void missingAccountNeverBecomesAnUnscopedTree(){var tree=tree(new MockEnvironment());assertTrue(tree.subtree(null).isEmpty());assertThrows(com.trackpro.exception.NotFoundException.class,()->tree.subtree(UUID.randomUUID()));}
    @Test void cyclesAndExcessDepthFailInsteadOfReturningAPartialScope(){
        var tree=tree(new MockEnvironment().withProperty("TRACKPRO_MAX_ACCOUNT_DEPTH","1"));
        when(accounts.findChildIds(eq(List.of(root)),any())).thenReturn(List.of(child));when(accounts.findChildIds(eq(List.of(child)),any())).thenReturn(List.of(grandchild));
        assertThrows(IllegalStateException.class,()->tree.subtree(root));
        when(accounts.findChildIds(eq(List.of(child)),any())).thenReturn(List.of(root));
        assertThrows(IllegalStateException.class,()->tree(new MockEnvironment()).subtree(root));
    }
    @Test void sizeAndQueryResultsAreBounded(){var tree=tree(new MockEnvironment().withProperty("TRACKPRO_MAX_MANAGED_ACCOUNTS","1"));when(accounts.findChildIds(eq(List.of(root)),any())).thenReturn(List.of(child));assertThrows(IllegalStateException.class,()->tree.subtree(root));}
    @Test void explicitForeignSelectionCannotSilentlyFallBackToAllManaged(){var tree=tree(new MockEnvironment());var permitted=Set.of(root,child);assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tree.select(permitted,List.of(UUID.randomUUID())));assertThrows(org.springframework.security.access.AccessDeniedException.class,()->tree.select(permitted,List.of(root,UUID.randomUUID())));assertEquals(Set.of(child),tree.select(permitted,List.of(child)));assertTrue(tree.select(permitted,List.of()).isEmpty());assertEquals(permitted,tree.select(permitted,null));}
}
