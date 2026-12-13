package io.micronaut.tracing.opentelemetry

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Factory
import io.micronaut.context.annotation.Requires
import io.micronaut.context.env.Environment
import io.micronaut.runtime.ApplicationConfiguration
import io.micronaut.tracing.annotation.NewSpan
import io.micronaut.tracing.annotation.SpanTag
import io.opentelemetry.api.GlobalOpenTelemetry
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.common.AttributeKey
import io.opentelemetry.api.trace.TracerProvider
import io.opentelemetry.common.ComponentLoader
import io.opentelemetry.sdk.OpenTelemetrySdk
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdkBuilder
import io.opentelemetry.sdk.autoconfigure.spi.ConfigProperties
import io.opentelemetry.sdk.autoconfigure.spi.ConfigurationException
import io.opentelemetry.sdk.autoconfigure.ResourceConfiguration
import io.opentelemetry.sdk.resources.Resource
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import jakarta.inject.Singleton
import spock.lang.Specification

import java.time.Duration
import java.util.concurrent.atomic.AtomicReference
import java.util.function.BiFunction
import java.util.function.Function

class DefaultOpenTelemetryFactorySpec extends Specification {

    private static final AttributeKey<String> VALUE = AttributeKey.stringKey("value")
    private static final AtomicReference<ConfigProperties> CONFIG_PROPERTIES = new AtomicReference<>()
    private static final AtomicReference<String> CUSTOMIZER_SAW = new AtomicReference<>()
    private static final ComponentLoader LOADER = ComponentLoader.forClassLoader(DefaultOpenTelemetryFactorySpec.classLoader)

    ApplicationContext context
    List<ApplicationContext> contexts = []
    OpenTelemetrySdk globalOpenTelemetry

    def cleanup() {
        context?.close()
        contexts.each { it.close() }
        globalOpenTelemetry?.close()
        GlobalOpenTelemetry.resetForTest()
        CONFIG_PROPERTIES.set(null)
        CUSTOMIZER_SAW.set(null)
    }

    void "uses pre-registered GlobalOpenTelemetry for Micronaut spans"() {
        given:
        def exporter = InMemorySpanExporter.create()
        globalOpenTelemetry = OpenTelemetrySdk.builder()
            .setTracerProvider(SdkTracerProvider.builder()
                .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                .build())
            .buildAndRegisterGlobal()

        when:
        context = ApplicationContext.run([
            'micronaut.application.name': 'test-app',
            'otel.register.global'      : 'true',
            'spec.name'                 : 'DefaultOpenTelemetryFactorySpec',
        ], Environment.TEST)

        def result = context.getBean(TestService).invoke('test-value')

        then:
        result == 'test-value'
        context.getBean(OpenTelemetry).is(GlobalOpenTelemetry.get())
        exporter.finishedSpanItems.size() == 1
        exporter.finishedSpanItems[0].name.contains('#invoke')
        exporter.finishedSpanItems[0].attributes.get(VALUE) == 'test-value'
    }

    void "builds local OpenTelemetry when the global is initialized to noop"() {
        given:
        OpenTelemetry noopGlobal = GlobalOpenTelemetry.get()

        when:
        context = ApplicationContext.run([
            'otel.register.global': 'true'
        ], Environment.TEST)

        then:
        context.getBean(OpenTelemetry) != noopGlobal
        context.getBean(OpenTelemetry).tracerProvider != TracerProvider.noop()
    }

    void "nested Micronaut properties are visible as OpenTelemetry map properties"() {
        given:
        ApplicationContext context = ApplicationContext.run([
                'spec.name'                                  : 'DefaultOpenTelemetryFactorySpec',
                'otel.exporter.otlp.headers.Authorization'   : 'Bearer token',
                'otel.exporter.otlp.headers.Content-Type'    : 'application/x-protobuf',
                'otel.resource.attributes.service.name'      : 'explicit-service',
                'otel.resource.attributes.environment'       : 'test'
        ])

        when:
        context.getBean(OpenTelemetry)
        ConfigProperties configProperties = CONFIG_PROPERTIES.get()

        then:
        configProperties.getMap('otel.exporter.otlp.headers') == [
                'Authorization': 'Bearer token',
                'Content-Type' : 'application/x-protobuf'
        ]
        configProperties.getMap('otel.resource.attributes') == [
                'service.name': 'explicit-service',
                'environment' : 'test'
        ]
        configProperties.getString('otel.service.name') == null

        cleanup:
        context.close()
    }

    void "existing and nested Micronaut map properties are visible as OpenTelemetry map properties"() {
        given:
        ApplicationContext context = ApplicationContext.run([
                'spec.name'                                : 'DefaultOpenTelemetryFactorySpec',
                'otel.exporter.otlp.headers'               : 'Existing=present, ',
                'otel.exporter.otlp.headers.Authorization' : 'Bearer token',
                'otel.resource.attributes'                 : 'deployment.environment=prod, ',
                'otel.resource.attributes.service.name'    : 'explicit-service'
        ])

        when:
        context.getBean(OpenTelemetry)
        ConfigProperties configProperties = CONFIG_PROPERTIES.get()

        then:
        configProperties.getMap('otel.exporter.otlp.headers') == [
                'Existing'     : 'present',
                'Authorization': 'Bearer token'
        ]
        configProperties.getMap('otel.resource.attributes') == [
                'deployment.environment': 'prod',
                'service.name'          : 'explicit-service'
        ]

        cleanup:
        context.close()
    }

    void "nested Micronaut map property overrides duplicate existing OpenTelemetry map property key"() {
        given:
        ApplicationContext context = ApplicationContext.run([
                'spec.name'                                : 'DefaultOpenTelemetryFactorySpec',
                'otel.exporter.otlp.headers'               : 'Authorization=old',
                'otel.exporter.otlp.headers.Authorization' : 'new'
        ])

        when:
        context.getBean(OpenTelemetry)
        ConfigProperties configProperties = CONFIG_PROPERTIES.get()

        then:
        configProperties.getMap('otel.exporter.otlp.headers') == [
                'Authorization': 'new'
        ]

        cleanup:
        context.close()
    }

    void "signal specific header maps accept nested configuration"() {
        when:
        ConfigProperties config = configProperties([
                'otel.exporter.otlp.traces.headers.Authorization' : 'Bearer traces-token',
                'otel.exporter.otlp.metrics.headers.Authorization': 'Bearer metrics-token',
                'otel.exporter.otlp.logs.headers.Authorization'   : 'Bearer logs-token'
        ])

        then:
        config.getMap('otel.exporter.otlp.traces.headers') == ['Authorization': 'Bearer traces-token']
        config.getMap('otel.exporter.otlp.metrics.headers') == ['Authorization': 'Bearer metrics-token']
        config.getMap('otel.exporter.otlp.logs.headers') == ['Authorization': 'Bearer logs-token']
        config.getString('otel.traces.exporter') == 'none'
    }

    void "any map property accepts nested configuration and the OpenTelemetry string format"() {
        expect: 'a map property no Micronaut code knows about'
        configProperties(['otel.instrumentation.common.peer-service-mapping.1.2.3.4': 'cats'])
                .getMap('otel.instrumentation.common.peer-service-mapping') == ['1.2.3.4': 'cats']
        configProperties(['otel.instrumentation.common.peer-service-mapping': '1.2.3.4=cats,dogs.example=dogs'])
                .getMap('otel.instrumentation.common.peer-service-mapping') == ['1.2.3.4': 'cats', 'dogs.example': 'dogs']
    }

    void "list properties accept a comma-separated string or a list"() {
        expect:
        configProperties(['otel.propagators': 'tracecontext,baggage']).getList('otel.propagators') == ['tracecontext', 'baggage']
        configProperties(['otel.propagators': ['baggage', 'tracecontext']]).getList('otel.propagators') == ['baggage', 'tracecontext']
        configProperties(['otel.propagators': 'tracecontext, baggage, ']).getList('otel.propagators') == ['tracecontext', 'baggage']
    }

    void "list properties with whitespace are accepted by the OpenTelemetry SDK"() {
        when:
        context = ApplicationContext.run(['otel.propagators': 'tracecontext, baggage'])

        then:
        context.getBean(OpenTelemetry).propagators.textMapPropagator.fields().containsAll(['traceparent', 'baggage'])
    }

    void "exporters default to none"() {
        expect:
        configProperties([:]).getString('otel.traces.exporter') == 'none'
        configProperties([:]).getString('otel.metrics.exporter') == 'none'
        configProperties([:]).getString('otel.logs.exporter') == 'none'
    }

    void "application name is used as default service name when service name is not configured"() {
        expect:
        configProperties(['micronaut.application.name': 'default-app']).getString('otel.service.name') == 'default-app'
    }

    void "service name is not configured when application name is absent"() {
        expect:
        configProperties([:]).getString('otel.service.name') == null
    }

    void "application name is used as default service name when resource service name is blank"() {
        when:
        ConfigProperties config = configProperties([
                'micronaut.application.name'      : 'default-app',
                'otel.resource.attributes.service.name': '  ',
                'otel.resource.attributes.environment' : 'test'
        ])

        then:
        config.getString('otel.service.name') == 'default-app'
    }

    void "application name does not override a resource service name"() {
        expect:
        configProperties([
                'micronaut.application.name'           : 'default-app',
                'otel.resource.attributes.service.name': 'explicit-service'
        ]).getString('otel.service.name') == null
    }

    void "application name replaces blank service name property"() {
        expect:
        configProperties([
                'micronaut.application.name': 'default-app',
                'otel.service.name'         : ' '
        ]).getString('otel.service.name') == 'default-app'
    }

    void "existing map properties are normalized before nested map properties are added"() {
        expect:
        configProperties([
                'otel.exporter.otlp.headers'              : ' Existing=present, ',
                'otel.exporter.otlp.headers.Authorization': 'Bearer token'
        ]).getMap('otel.exporter.otlp.headers') == ['Existing': 'present', 'Authorization': 'Bearer token']
    }

    void "properties customizers see the Micronaut otel properties and their overrides win"() {
        when:
        ApplicationContext started = run([
                'spec.customizer'    : 'properties',
                'otel.traces.sampler': 'always_off'
        ])
        OpenTelemetrySdk sdk = started.getBean(OpenTelemetry) as OpenTelemetrySdk

        then: 'the customizer read the application value'
        CUSTOMIZER_SAW.get() == 'always_off'

        and: 'its override reaches the SDK'
        CONFIG_PROPERTIES.get().getString('otel.traces.sampler') == 'always_on'
        sdk.sdkTracerProvider.sampler.description == 'AlwaysOnSampler'
    }

    void "properties customizers see nested map entries and keep them when they add one"() {
        when:
        ConfigProperties config = configProperties([
                'spec.customizer'                   : 'resource-add',
                'otel.resource.attributes.region'   : 'west'
        ])
        Resource resource = ResourceConfiguration.createEnvironmentResource(config)

        then:
        CUSTOMIZER_SAW.get() == 'west'
        resource.getAttribute(AttributeKey.stringKey('region')) == 'west'
        resource.getAttribute(AttributeKey.stringKey('zone')) == 'a'
    }

    void "a map a properties customizer returns replaces the nested entries"() {
        when:
        ConfigProperties config = configProperties([
                'spec.customizer'                   : 'resource-replace',
                'otel.resource.attributes'          : 'region=west',
                'otel.resource.attributes.region'   : 'east'
        ])

        then: 'the customizer saw the effective value and its explicit replacement wins'
        CUSTOMIZER_SAW.get() == 'east'
        ResourceConfiguration.createEnvironmentResource(config).getAttribute(AttributeKey.stringKey('region')) == 'west'
    }

    void "a map value at the key of a map property is read as a map"() {
        when:
        ConfigProperties config = configProperties([
                'spec.customizer'         : 'resource-add',
                'otel.resource.attributes': [region: 'west']
        ])
        Resource resource = ResourceConfiguration.createEnvironmentResource(config)

        then: 'the customizer reads the entry, and the SDK resource keeps it with the one the customizer adds'
        CUSTOMIZER_SAW.get() == 'west'
        resource.getAttribute(AttributeKey.stringKey('region')) == 'west'
        resource.getAttribute(AttributeKey.stringKey('zone')) == 'a'
    }

    void "properties customizers see the application name as the default service name"() {
        when:
        ConfigProperties config = configProperties([
                'spec.customizer'          : 'service-name-capture',
                'micronaut.application.name': 'default-app'
        ])

        then:
        CUSTOMIZER_SAW.get() == 'default-app'
        config.getString('otel.service.name') == 'default-app'
    }

    void "the application name a properties customizer sees as the service name keeps its precedence over a service.name attribute it adds"() {
        when:
        ConfigProperties config = configProperties([
                'spec.customizer'          : 'service-name-attribute',
                'micronaut.application.name': 'default-app'
        ])

        then: 'otel.service.name takes precedence over the service.name resource attribute, as in OpenTelemetry'
        config.getString('otel.service.name') == 'default-app'
        ResourceConfiguration.createEnvironmentResource(config).getAttribute(AttributeKey.stringKey('service.name')) == 'default-app'
    }

    void "a service name a properties customizer returns keeps its precedence over a service.name attribute"() {
        when:
        ConfigProperties config = configProperties([
                'spec.customizer'          : 'service-name-explicit',
                'micronaut.application.name': 'orders'
        ])

        then:
        config.getString('otel.service.name') == 'orders'
        ResourceConfiguration.createEnvironmentResource(config).getAttribute(AttributeKey.stringKey('service.name')) == 'orders'
    }

    void "a map value the OpenTelemetry format cannot express is not supplied as a fabricated string"() {
        when:
        ConfigProperties config = configProperties([
                'spec.customizer'         : 'resource-capture',
                'otel.resource.attributes': [note: 'a,b=c']
        ])

        then: 'the customizer sees no entry split from the value'
        !CUSTOMIZER_SAW.get().contains('b=')
        ResourceConfiguration.createEnvironmentResource(config).getAttribute(AttributeKey.stringKey('b')) == null
        ResourceConfiguration.createEnvironmentResource(config).getAttribute(AttributeKey.stringKey('note')) == 'a,b=c'
    }

    void "a service.name resource attribute in a map the OpenTelemetry format cannot express keeps precedence over the application name"() {
        when:
        ConfigProperties config = configProperties([
                'micronaut.application.name'           : 'orders',
                'otel.resource.attributes.service.name': 'backend',
                'otel.resource.attributes.note'        : 'a,b'
        ])
        Resource resource = ResourceConfiguration.createEnvironmentResource(config)

        then:
        resource.getAttribute(AttributeKey.stringKey('service.name')) == 'backend'
        resource.getAttribute(AttributeKey.stringKey('note')) == 'a,b'
    }

    void "nested map entries are added to a map set by a system property"() {
        given:
        String previous = System.getProperty('otel.resource.attributes')
        System.setProperty('otel.resource.attributes', 'region=west')

        when:
        ConfigProperties config = configProperties([
                'spec.customizer'              : 'resource-capture',
                'otel.resource.attributes.zone': 'a'
        ])
        Resource resource = ResourceConfiguration.createEnvironmentResource(config)

        then: 'the customizer and the SDK resource see both entries'
        CUSTOMIZER_SAW.get() == 'region=west,zone=a'
        resource.getAttribute(AttributeKey.stringKey('region')) == 'west'
        resource.getAttribute(AttributeKey.stringKey('zone')) == 'a'

        cleanup:
        if (previous == null) {
            System.clearProperty('otel.resource.attributes')
        } else {
            System.setProperty('otel.resource.attributes', previous)
        }
    }

    void "a properties customizer can replace a map value that is not valid"() {
        when:
        ConfigProperties config = configProperties([
                'spec.customizer'         : 'resource-set',
                'otel.resource.attributes': 'invalid'
        ])

        then:
        ResourceConfiguration.createEnvironmentResource(config).getAttribute(AttributeKey.stringKey('region')) == 'west'
    }

    void "properties outside otel are read from the Micronaut environment"() {
        when:
        ConfigProperties config = configProperties([
                'custom.region' : 'eu-west-1',
                'custom.enabled': 'true',
                'custom.timeout': '5'
        ])

        then:
        config.getString('custom.region') == 'eu-west-1'
        config.getBoolean('custom.enabled')
        config.getDuration('custom.timeout') == Duration.ofMillis(5)
        config.getString('custom.missing') == null
    }

    void "underscore property names keep reaching the OpenTelemetry SDK"() {
        when:
        OpenTelemetrySdk sdk = run(['otel.traces_sampler': 'always_off']).getBean(OpenTelemetry) as OpenTelemetrySdk

        then:
        sdk.sdkTracerProvider.sampler.description == 'AlwaysOffSampler'
    }

    void "malformed numeric properties fail with the OpenTelemetry validation"() {
        when:
        run(['otel.span.attribute.count.limit': 'invalid']).getBean(OpenTelemetry)

        then:
        Exception e = thrown()
        causes(e).any { it instanceof ConfigurationException && it.message.contains('otel.span.attribute.count.limit') }
    }

    void "a blank service name keeps the resource service name"() {
        when:
        ConfigProperties config = configProperties([
                'micronaut.application.name'           : 'default-app',
                'otel.service.name'                    : '  ',
                'otel.resource.attributes.service.name': 'explicit-service'
        ])

        then: 'the SDK resource from these properties keeps the attribute'
        config.getString('otel.service.name') == null
        ResourceConfiguration.createEnvironmentResource(config).getAttribute(AttributeKey.stringKey('service.name')) == 'explicit-service'
    }

    void "the component loader of a builder customizer is kept"() {
        when:
        run(['spec.customizer': 'loader']).getBean(OpenTelemetry)

        then:
        CONFIG_PROPERTIES.get().componentLoader.is(LOADER)
    }

    private ConfigProperties configProperties(Map<String, Object> properties) {
        run(properties).getBean(OpenTelemetry)
        return CONFIG_PROPERTIES.get()
    }

    private ApplicationContext run(Map<String, Object> properties) {
        // a feature can start several contexts: cleanup closes each of them
        ApplicationContext started = ApplicationContext.run(['spec.name': 'DefaultOpenTelemetryFactorySpec'] + properties)
        contexts.add(started)
        return started
    }

    private static List<Throwable> causes(Throwable e) {
        List<Throwable> causes = []
        for (Throwable current = e; current != null && !causes.contains(current); current = current.cause) {
            causes.add(current)
        }
        return causes
    }

    @Factory
    @Requires(property = 'spec.name', value = 'DefaultOpenTelemetryFactorySpec')
    static class ConfigPropertiesCaptureFactory {

        @Singleton
        OpenTelemetryBuilderCustomizer configPropertiesCapture() {
            return { builder ->
                builder.addResourceCustomizer({ resource, configProperties ->
                    CONFIG_PROPERTIES.set(configProperties)
                    return resource
                } as BiFunction)
            } as OpenTelemetryBuilderCustomizer
        }
    }

    @Requires(property = 'spec.customizer', value = 'properties')
    @Singleton
    static class PropertiesCustomizer implements OpenTelemetryBuilderCustomizer {
        @Override
        void configure(AutoConfiguredOpenTelemetrySdkBuilder builder) {
            builder.addPropertiesCustomizer({ ConfigProperties config ->
                CUSTOMIZER_SAW.set(config.getString('otel.traces.sampler'))
                return ['otel.traces.sampler': 'always_on']
            } as Function)
        }
    }

    @Requires(property = 'spec.customizer', value = 'resource-add')
    @Singleton
    static class ResourceAddCustomizer implements OpenTelemetryBuilderCustomizer {
        @Override
        void configure(AutoConfiguredOpenTelemetrySdkBuilder builder) {
            builder.addPropertiesCustomizer({ ConfigProperties config ->
                Map<String, String> attributes = new LinkedHashMap<>(config.getMap('otel.resource.attributes'))
                CUSTOMIZER_SAW.set(attributes.get('region'))
                attributes.put('zone', 'a')
                return ['otel.resource.attributes': attributes.collect { k, v -> "$k=$v" }.join(',')]
            } as Function)
        }
    }

    @Requires(property = 'spec.customizer', value = 'resource-capture')
    @Singleton
    static class ResourceCaptureCustomizer implements OpenTelemetryBuilderCustomizer {
        @Override
        void configure(AutoConfiguredOpenTelemetrySdkBuilder builder) {
            builder.addPropertiesCustomizer({ ConfigProperties config ->
                CUSTOMIZER_SAW.set(config.getMap('otel.resource.attributes').collect { k, v -> "$k=$v" }.sort().join(','))
                return [:]
            } as Function)
        }
    }

    @Requires(property = 'spec.customizer', value = 'service-name-capture')
    @Singleton
    static class ServiceNameCaptureCustomizer implements OpenTelemetryBuilderCustomizer {
        @Override
        void configure(AutoConfiguredOpenTelemetrySdkBuilder builder) {
            builder.addPropertiesCustomizer({ ConfigProperties config ->
                CUSTOMIZER_SAW.set(config.getString('otel.service.name'))
                return [:]
            } as Function)
        }
    }

    @Requires(property = 'spec.customizer', value = 'service-name-explicit')
    @Singleton
    static class ServiceNameExplicitCustomizer implements OpenTelemetryBuilderCustomizer {
        @Override
        void configure(AutoConfiguredOpenTelemetrySdkBuilder builder) {
            builder.addPropertiesCustomizer({ ConfigProperties config ->
                // the service name it read: the application name
                ['otel.service.name': config.getString('otel.service.name'), 'otel.resource.attributes': 'service.name=backend']
            } as Function)
        }
    }

    @Requires(property = 'spec.customizer', value = 'service-name-attribute')
    @Singleton
    static class ServiceNameAttributeCustomizer implements OpenTelemetryBuilderCustomizer {
        @Override
        void configure(AutoConfiguredOpenTelemetrySdkBuilder builder) {
            builder.addPropertiesCustomizer({ ConfigProperties config ->
                ['otel.resource.attributes': 'service.name=from-attribute']
            } as Function)
        }
    }

    @Requires(property = 'spec.customizer', value = 'resource-set')
    @Singleton
    static class ResourceSetCustomizer implements OpenTelemetryBuilderCustomizer {
        @Override
        void configure(AutoConfiguredOpenTelemetrySdkBuilder builder) {
            builder.addPropertiesCustomizer({ ConfigProperties config -> ['otel.resource.attributes': 'region=west'] } as Function)
        }
    }

    @Requires(property = 'spec.customizer', value = 'resource-replace')
    @Singleton
    static class ResourceReplaceCustomizer implements OpenTelemetryBuilderCustomizer {
        @Override
        void configure(AutoConfiguredOpenTelemetrySdkBuilder builder) {
            builder.addPropertiesCustomizer({ ConfigProperties config ->
                CUSTOMIZER_SAW.set(config.getMap('otel.resource.attributes').get('region'))
                return ['otel.resource.attributes': 'region=west']
            } as Function)
        }
    }

    @Requires(property = 'spec.customizer', value = 'loader')
    @Singleton
    static class LoaderCustomizer implements OpenTelemetryBuilderCustomizer {
        @Override
        void configure(AutoConfiguredOpenTelemetrySdkBuilder builder) {
            builder.setComponentLoader(LOADER)
        }
    }

    @Requires(property = 'spec.name', value = 'DefaultOpenTelemetryFactorySpec')
    @Singleton
    static class TestService {

        @NewSpan('invoke')
        String invoke(@SpanTag('value') String value) {
            return value
        }
    }
}
