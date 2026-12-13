package io.micronaut.tracing.opentelemetry.instrument.jdbc

import io.micronaut.context.ApplicationContext
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import spock.lang.AutoCleanup
import spock.lang.Specification

class JdbcSchemaGenerationSpanSpec extends Specification {

    @AutoCleanup
    ApplicationContext context

    void "the SQL Micronaut Data runs while the context starts is traced"() {
        when: 'schema generation runs during ApplicationContext.run'
        context = ApplicationContext.run([
                'datasources.default.dialect'          : 'H2',
                'datasources.default.schema-generate'  : 'CREATE_DROP',
                'micronaut.application.name'           : 'otel-test',
                'datasources.default.url'              : 'jdbc:h2:mem:schemaGenerationDb;LOCK_TIMEOUT=10000;DB_CLOSE_ON_EXIT=FALSE',
                'datasources.default.username'         : 'sa',
                'datasources.default.driver-class-name': 'org.h2.Driver'
        ])
        List<String> statements = context.getBean(InMemorySpanExporter).finishedSpanItems
                .collect { it.attributes.get(AttributeKey.stringKey('db.statement')) }

        then:
        statements.any { it?.contains('DROP TABLE `foo`') }
        statements.any { it?.contains('CREATE TABLE `foo`') }
    }
}
