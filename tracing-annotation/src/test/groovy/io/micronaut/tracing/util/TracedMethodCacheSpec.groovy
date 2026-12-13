package io.micronaut.tracing.util

import io.micronaut.aop.MethodInvocationContext
import io.micronaut.core.annotation.AnnotationMetadata
import io.micronaut.inject.ExecutableMethod
import spock.lang.Specification

import java.util.concurrent.atomic.AtomicInteger

class TracedMethodCacheSpec extends Specification {

    void 'the value of a method is computed once'() {
        given:
        def resolutions = new AtomicInteger()
        def cache = new TracedMethodCache<String>({ resolutions.incrementAndGet(); 'value' })
        def context = context(executableMethod())

        expect:
        cache.get(context) == 'value'
        cache.get(context) == 'value'
        resolutions.get() == 1
        cache.size() == 1
    }

    void 'the cache stops growing when every proxy instance creates its own executable methods'() {
        given: 'proxies compiled with older Micronaut versions create an ExecutableMethod per instance'
        def resolutions = new AtomicInteger()
        def cache = new TracedMethodCache<String>({ resolutions.incrementAndGet(); 'value' })
        int instances = TracedMethodCache.MAX_SIZE + 100

        when:
        def values = (1..instances).collect { cache.get(context(executableMethod())) }

        then:
        values.every { it == 'value' }
        resolutions.get() == instances
        cache.size() == TracedMethodCache.MAX_SIZE

        when: 'a method that is not cached is invoked again'
        def uncached = context(executableMethod())
        cache.get(uncached)
        cache.get(uncached)

        then: 'its value is computed for every invocation'
        resolutions.get() == instances + 2
        cache.size() == TracedMethodCache.MAX_SIZE
    }

    private ExecutableMethod<?, ?> executableMethod() {
        AnnotationMetadata metadata = Stub() {
            hasEvaluatedExpressions() >> false
        }
        Stub(ExecutableMethod) {
            getAnnotationMetadata() >> metadata
        }
    }

    private MethodInvocationContext<?, ?> context(ExecutableMethod<?, ?> method) {
        Stub(MethodInvocationContext) {
            getExecutableMethod() >> method
        }
    }
}
