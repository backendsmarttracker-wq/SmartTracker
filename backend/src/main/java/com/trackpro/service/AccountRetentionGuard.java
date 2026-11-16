package com.trackpro.service;

import com.trackpro.exception.BadRequestException;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Reject cascade deletion when any declared foreign-key relation still contains account data. */
@Service
public class AccountRetentionGuard {
    private final JdbcTemplate jdbc;
    public AccountRetentionGuard(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public void requireEmpty(UUID id){
        jdbc.execute((org.springframework.jdbc.core.ConnectionCallback<Void>)connection->{
            String accountTable=null;
            try(var tables=connection.getMetaData().getTables(connection.getCatalog(),connection.getSchema(),null,new String[]{"TABLE"})){while(tables.next())if("organisations".equalsIgnoreCase(tables.getString("TABLE_NAME"))){accountTable=tables.getString("TABLE_NAME");break;}}
            if(accountTable==null)throw new IllegalStateException("Account retention metadata unavailable");
            try(var keys=connection.getMetaData().getExportedKeys(connection.getCatalog(),connection.getSchema(),accountTable)){
                while(keys.next()){
                    String schema=keys.getString("FKTABLE_SCHEM"),table=keys.getString("FKTABLE_NAME"),column=keys.getString("FKCOLUMN_NAME");
                    String target=(schema==null?"":identifier(schema)+".")+identifier(table);
                    try(var statement=connection.prepareStatement("SELECT 1 FROM "+target+" WHERE "+identifier(column)+"=? LIMIT 1")){
                        statement.setObject(1,id);try(var rows=statement.executeQuery()){if(rows.next())throw new BadRequestException("Account contains records or child accounts. Suspend it to retain its data.");}
                    }
                }
            }
            return null;
        });
    }
    private static String identifier(String value){if(value==null||!value.matches("[A-Za-z_][A-Za-z0-9_]*"))throw new IllegalStateException("Unsupported account relation identifier");return "\""+value+"\"";}
}
