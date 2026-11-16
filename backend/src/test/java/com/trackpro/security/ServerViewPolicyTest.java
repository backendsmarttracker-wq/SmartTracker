package com.trackpro.security;

import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import static org.junit.jupiter.api.Assertions.*;

/** Applicability evidence only: the affected framework package still needs a supported upstream fix. */
class ServerViewPolicyTest {
    @Test void applicationControllersCannotEnableServerViewRendering()throws Exception {
        var scanner=new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(org.springframework.stereotype.Controller.class));
        var controllers=scanner.findCandidateComponents("com.trackpro");assertFalse(controllers.isEmpty());
        for(var candidate:controllers){
            var type=Class.forName(candidate.getBeanClassName(),false,getClass().getClassLoader());
            assertNotNull(type.getAnnotation(org.springframework.web.bind.annotation.RestController.class),"App controller requires explicit API response-body semantics");
        }
    }
    @Test void unsafeViewFeaturesAreNotReferencedByApplicationSource()throws Exception {
        try(var files=Files.walk(Path.of("src/main/java"))){
            for(var file:files.filter(p->p.toString().endsWith(".java")).toList()){
                String source=Files.readString(file);
                assertFalse(source.contains("XsltView")||source.contains("FragmentsRendering")||source.contains("FragmentsRenderer"),"Affected server-view feature requires a framework upgrade before use");
            }
        }
    }
}
