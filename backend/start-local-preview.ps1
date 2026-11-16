$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
& '.\mvnw.cmd' -B spring-boot:run '-Dspring-boot.run.profiles=local-preview' '-Dspring-boot.run.arguments=--server.address=127.0.0.1 --server.port=8089 --spring.datasource.url=jdbc:h2:file:./data/signature-preview;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE --spring.datasource.driver-class-name=org.h2.Driver --spring.flyway.enabled=false --spring.jpa.hibernate.ddl-auto=update --spring.data.redis.host=127.0.0.1 --spring.data.redis.port=6380'
