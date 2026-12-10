package io.micronaut.tracing.opentelemetry.instrument.mongodb

import com.mongodb.ConnectionString
import com.mongodb.MongoClientSettings
import com.mongodb.RequestContext
import com.mongodb.ServerAddress
import com.mongodb.spi.dns.DnsClient
import io.opentelemetry.context.Context
import io.opentelemetry.context.ContextKey
import spock.lang.Specification

import java.util.stream.Stream

class TracingRequestContextSpec extends Specification {

    void "get throws NoSuchElementException for an absent key"() {
        given:
        Context context = Context.root().with(ContextKey.named("test"), "value")
        TracingRequestContext requestContext = new TracingRequestContext(context)

        expect:
        requestContext.get(Context) == context
        !requestContext.hasKey("missing")
        requestContext.getOrDefault("missing", "default") == "default"
        !requestContext.getOrEmpty("missing").isPresent()

        when:
        requestContext.get("missing")

        then:
        thrown(NoSuchElementException)

        when:
        requestContext.put("other", "value")
        requestContext.delete("other")
        requestContext.get("other")

        then:
        thrown(NoSuchElementException)
    }

    void "the OpenTelemetry context of a request context without it is null"() {
        expect:
        TracingRequestContext.otelContext(new StrictRequestContext()) == null
        TracingRequestContext.otelContext(null) == null
    }

    void "a mongodb+srv connection has no seeds"() {
        given:
        MongoClientSettings.Builder builder = MongoClientSettings.builder()
                // a stub resolver with no TXT record: parsing the SRV connection string does no DNS lookup
                .applyConnectionString(new ConnectionString("mongodb+srv://cluster0.example.com/test", { String name, String type -> [] } as DnsClient))

        expect: 'the driver keeps the DNS name in the SRV host and the hosts at their localhost default'
        builder.build().clusterSettings.srvHost == "cluster0.example.com"
        builder.build().clusterSettings.hosts == [new ServerAddress()]
        MongoTracingClientSettingsBuilderCustomizer.seeds(builder) == null
    }

    void "the seeds of a connection are its hosts"() {
        given:
        MongoClientSettings.Builder builder = MongoClientSettings.builder()
                .applyConnectionString(new ConnectionString("mongodb://db1.example.com:27018,db2.example.com/test"))

        expect:
        MongoTracingClientSettingsBuilderCustomizer.seeds(builder) ==
                [new ServerAddress("db1.example.com", 27018), new ServerAddress("db2.example.com", 27017)]
    }

    /**
     * A request context following the contract of {@link RequestContext#get(Object)}.
     */
    static class StrictRequestContext implements RequestContext {

        private final Map<Object, Object> values = [:]

        @Override
        <T> T get(Object key) {
            if (!values.containsKey(key)) {
                throw new NoSuchElementException(String.valueOf(key))
            }
            (T) values.get(key)
        }

        @Override
        boolean hasKey(Object key) {
            values.containsKey(key)
        }

        @Override
        boolean isEmpty() {
            values.isEmpty()
        }

        @Override
        void put(Object key, Object value) {
            values.put(key, value)
        }

        @Override
        void delete(Object key) {
            values.remove(key)
        }

        @Override
        int size() {
            values.size()
        }

        @Override
        Stream<Map.Entry<Object, Object>> stream() {
            values.entrySet().stream()
        }
    }
}
