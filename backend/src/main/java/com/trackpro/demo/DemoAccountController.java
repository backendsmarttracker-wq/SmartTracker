package com.trackpro.demo;

import com.trackpro.security.AccountStatus;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public sign-in details for the shared view-only demo user, served to the login page's "Try demo" button.
 * It answers only while the configured user is an enabled VIEWER (and nothing else) inside an operational
 * demo account, so a misconfiguration can never publish the credentials of a real or privileged user.
 */
@RestController
public class DemoAccountController {
    private final JdbcTemplate jdbc;private final boolean enabled;private final String email;private final String password;
    public DemoAccountController(JdbcTemplate jdbc,@Value("${trackpro.demo.enabled:false}") boolean enabled,
            @Value("${trackpro.demo.email:}") String email,@Value("${trackpro.demo.password:}") String password){
        this.jdbc=jdbc;this.enabled=enabled;this.email=email==null?"":email.trim();this.password=password==null?"":password;
    }

    @GetMapping("/api/v1/auth/demo-account")
    public ResponseEntity<Map<String,Object>> demoAccount(){
        var body=new LinkedHashMap<String,Object>();
        body.put("available",false);
        if(verified()){body.put("available",true);body.put("email",email);body.put("password",password);}
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    public boolean verified(){
        if(!enabled||email.isEmpty()||password.isEmpty())return false;
        var roles=jdbc.queryForList("""
            SELECT r.name FROM users u JOIN organisations o ON o.id=u.organisation_id
              JOIN user_roles ur ON ur.user_id=u.id JOIN roles r ON r.id=ur.role_id
             WHERE lower(u.email)=lower(?) AND u.enabled=true AND o.demo=true AND lower(o.status) IN """+AccountStatus.OPERATIONAL_SQL,String.class,email);
        return roles.size()==1&&"VIEWER".equals(roles.get(0));
    }
}
