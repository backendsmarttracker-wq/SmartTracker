package com.trackpro.security;

import com.trackpro.scorecard.controller.ScorecardController;
import com.trackpro.scorecard.DriverScoreService;
import com.trackpro.scorecard.calculator.ScoreBandResolver;
import com.trackpro.scorecard.config.ScorecardConfig;
import com.trackpro.repository.*;
import com.trackpro.exception.NotFoundException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ScorecardScopeTest {
    @Test void everyScorecardEndpointChecksScopeBeforeReadingOrChangingScores(){
        var scope=mock(TenantAccess.class);var service=mock(DriverScoreService.class);var scores=mock(DriverScoreRepository.class);var users=mock(UserRepository.class);
        var controller=new ScorecardController(service,scores,users,mock(ScoreBandResolver.class),new ScorecardConfig(100,null,null,null,null,null),new ObjectMapper(),scope);
        UUID id=UUID.randomUUID();when(scope.driver(id)).thenThrow(new NotFoundException("Driver not found"));doThrow(new NotFoundException("Organisation not found")).when(scope).organisation(id);
        assertThrows(NotFoundException.class,()->controller.getScorecard(id));
        assertThrows(NotFoundException.class,()->controller.getTripScore(id,id));
        assertThrows(NotFoundException.class,()->controller.leaderboard(id,PageRequest.of(0,10)));
        assertThrows(NotFoundException.class,()->controller.orgSummary(id));
        assertThrows(NotFoundException.class,()->controller.overrideScore(id,id,Map.of("adjustedScore",80,"reason","review")));
        verifyNoInteractions(service,scores,users);
    }
    @Test void scoreOverrideDeclaresAnExplicitWriterRoleGuard()throws Exception{
        var method=ScorecardController.class.getMethod("overrideScore",UUID.class,UUID.class,Map.class);
        var guard=method.getAnnotation(org.springframework.security.access.prepost.PreAuthorize.class);
        assertNotNull(guard);assertFalse(guard.value().contains("VIEWER"));assertTrue(guard.value().contains("FLEET_MANAGER"));
    }
}
