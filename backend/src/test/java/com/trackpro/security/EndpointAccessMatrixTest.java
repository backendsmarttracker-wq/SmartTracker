package com.trackpro.security;

import com.trackpro.service.WorkspaceAccessService;
import java.lang.reflect.Method;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.StaticWebApplicationContext;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import static org.junit.jupiter.api.Assertions.*;

class EndpointAccessMatrixTest {
    static final class Mapping extends RequestMappingHandlerMapping {
        RequestMappingInfo describe(Method method,Class<?> type){return getMappingForMethod(method,type);}
    }
    @Test void everyControllerRouteHasAnExplicitModuleOrPrivilegedBoundary()throws Exception {
        var scanner=new ClassPathScanningCandidateComponentProvider(false);scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        var mapping=new Mapping();mapping.setApplicationContext(new StaticWebApplicationContext());mapping.afterPropertiesSet();
        var rows=new TreeSet<String>();
        for(var bean:scanner.findCandidateComponents("com.trackpro")){
            Class<?> type=Class.forName(bean.getBeanClassName(),false,getClass().getClassLoader());
            for(Method method:type.getDeclaredMethods()){
                var info=mapping.describe(method,type);if(info==null)continue;
                for(String path:info.getPatternValues()){
                    String module=WorkspaceAccessService.moduleFor(path);
                    if(path.startsWith("/api/v1/directory/{module}/"))module="route-selected-module";
                    if(path.startsWith("/api/v1/workspaces/{module}/"))module="route-selected-module";
                    // Public callback/auth routes and always-authenticated support reads are explicit global boundaries.
                    if(path.startsWith("/api/v1/auth/")||path.equals("/api/v1/platform/support-contacts"))module="public-or-authenticated-contract";
                    assertNotEquals("unmapped",module,"Endpoint needs an explicit access boundary: "+path);
                    String policy=path.startsWith("/api/v1/admin/")?"SUPER_ADMIN":path.startsWith("/api/v1/auth/")||path.startsWith("/api/v1/sms/inbound")||path.startsWith("/api/v1/webhooks/")?"public-validated-handler":"authenticated-module-and-object-scope";
                    String verbs=info.getMethodsCondition().getMethods().isEmpty()?"ANY":info.getMethodsCondition().getMethods().toString().replace(",",";");
                    var guard=method.getAnnotation(org.springframework.security.access.prepost.PreAuthorize.class);
                    rows.add(String.join(",",verbs,path,String.valueOf(module),policy,guard==null?"none":guard.value().replace(",",";"),type.getSimpleName()+"#"+method.getName()));
                }
            }
        }
        assertTrue(rows.size()>140,"Unexpectedly incomplete route scan");
        var output=Path.of("target/endpoint-access-matrix.csv");
        Files.writeString(output,"methods,path,module,global_boundary,method_guard,handler\n"+String.join("\n",rows)+"\n");
    }
    @Test void unknownEndpointsDefaultDenyForNonRootUsers(){
        var scope=new WorkspaceAccessService.Snapshot(UUID.randomUUID(),"viewer@example.test",List.of("VIEWER"),0,Map.of("control","READ"));
        assertFalse(scope.permits("/api/v1/new-unreviewed-feature","GET"));
    }
}
