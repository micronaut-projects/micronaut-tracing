package io.micronaut.tracing.opentelemetry.instrument.redis

import io.lettuce.core.cluster.RedisClusterClient
import io.lettuce.core.resource.ClientResources
import io.lettuce.core.resource.DefaultClientResources
import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Bean
import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Requires
import io.micronaut.tracing.util.Redis
import jakarta.inject.Singleton
import spock.lang.AutoCleanup
import spock.lang.Specification

/**
 * The cluster client factory of Micronaut Redis applies the client resources mutators on its own, also to the
 * client resources supplied by the application.
 */
class LettuceClusterTracingSpec extends Specification {

    @AutoCleanup
    ApplicationContext context = ApplicationContext.run([
            'spec.name'           : 'LettuceClusterTracingSpec',
            'redis.uris'          : [Redis.uri],
            'otel.register.global': 'false',
            'otel.traces.exporter': 'none',
    ])

    void "tracing is enabled on the client resources of a cluster client built from supplied client resources"() {
        when:
        RedisClusterClient client = context.getBean(RedisClusterClient)
        ClientResources supplied = context.getBean(ClientResources)

        then: 'the cluster client uses resources derived from the supplied ones, with the tracing registered'
        !supplied.tracing().enabled
        client.resources.tracing().enabled
        client.resources.tracing().is(context.getBean(LettuceTracingClientResourcesMutator).tracing)
    }

    @Factory
    @Requires(property = "spec.name", value = "LettuceClusterTracingSpec")
    static class ClientResourcesFactory {

        @Singleton
        @Bean(preDestroy = "shutdown")
        ClientResources clientResources() {
            DefaultClientResources.create()
        }
    }
}
