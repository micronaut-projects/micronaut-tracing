package io.micronaut.tracing.opentelemetry.instrument.mongodb

import spock.lang.Specification

import java.nio.file.Path

/**
 * Loads the module in a class loader without {@code com.mongodb.client.SynchronousContextProvider},
 * as for an application with the reactive streams driver but without the synchronous driver.
 */
class ReactiveOnlyClassLoadingSpec extends Specification {

    static final String HIDDEN = "com.mongodb.client.SynchronousContextProvider"

    void "the customizer of a reactive only application does not load the synchronous context provider"() {
        given:
        URL[] urls = System.getProperty("java.class.path").split(File.pathSeparator)
                .collect { Path.of(it).toUri().toURL() } as URL[]
        ClassLoader loader = new URLClassLoader(urls, ClassLoader.platformClassLoader) {
            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                if (name == HIDDEN) {
                    throw new ClassNotFoundException(name)
                }
                return super.findClass(name)
            }
        }

        when:
        Class<?> openTelemetry = loader.loadClass("io.opentelemetry.api.OpenTelemetry")
        def configurationConstructor = loader.loadClass(MongoTelemetryConfiguration.name).getDeclaredConstructor(openTelemetry)
        configurationConstructor.accessible = true
        def configuration = configurationConstructor.newInstance(openTelemetry.getMethod("noop").invoke(null))
        Class<?> customizerType = loader.loadClass(MongoTracingClientSettingsBuilderCustomizer.name)
        def customizerConstructor = customizerType.getDeclaredConstructor(configuration.getClass())
        customizerConstructor.accessible = true
        def customizer = customizerConstructor.newInstance(configuration)
        Class<?> settingsType = loader.loadClass("com.mongodb.MongoClientSettings")
        def builder = settingsType.getMethod("builder").invoke(null)
        def customize = customizerType.getMethod("customize",
                loader.loadClass("io.micronaut.configuration.mongo.core.AbstractMongoConfiguration"),
                builder.getClass())
        customize.accessible = true
        customize.invoke(customizer, null, builder)
        def contextProvider = builder.getClass().getMethod("build").invoke(builder).getContextProvider()

        then:
        contextProvider.getClass().name == TracingReactiveContextProvider.name
        loader.loadClass("com.mongodb.reactivestreams.client.ReactiveContextProvider").isInstance(contextProvider)

        when:
        loader.loadClass(HIDDEN)

        then:
        thrown(ClassNotFoundException)

        cleanup:
        (loader as URLClassLoader)?.close()
    }
}
