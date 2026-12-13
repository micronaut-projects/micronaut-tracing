package io.micronaut.tracing.opentelemetry.interceptor

import io.micronaut.aop.MethodInvocationContext
import io.micronaut.core.annotation.AnnotationValue
import io.micronaut.core.convert.ConversionService
import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.core.propagation.PropagatedContextConfiguration
import io.micronaut.core.type.Argument
import io.micronaut.core.type.ReturnType
import io.micronaut.tracing.annotation.NewSpan
import io.micronaut.tracing.opentelemetry.OpenTelemetryPropagationContext
import io.opentelemetry.context.Context
import io.opentelemetry.context.ContextKey
import io.opentelemetry.instrumentation.api.incubator.semconv.util.ClassAndMethod
import io.opentelemetry.instrumentation.api.instrumenter.Instrumenter
import org.reactivestreams.Publisher
import reactor.core.publisher.Mono
import spock.lang.Specification
import spock.lang.Unroll

class NewSpanOpenTelemetryTraceInterceptorSpec extends Specification {

    void 'span name uses source method name for Kotlin Result return type'() {
        given:
        ClassAndMethod classAndMethod = null
        Instrumenter<ClassAndMethod, Object> instrumenter = Stub() {
            shouldStart(_, _) >> { Context context, ClassAndMethod method ->
                classAndMethod = method
                true
            }
            start(_, _) >> { Context context, ClassAndMethod method -> context }
        }
        def interceptor = new NewSpanOpenTelemetryTraceInterceptor(instrumenter, ConversionService.SHARED)
        def context = Stub(MethodInvocationContext) {
            getAnnotation(NewSpan) >> AnnotationValue.builder(NewSpan).build()
            getDeclaringType() >> KOTLIN_TYPE
            getMethodName() >> 'hello-d1pmJ48'
            getReturnType() >> ReturnType.of(String)
            getArguments() >> Argument.ZERO_ARGUMENTS
            getParameterValues() >> ([] as Object[])
            proceed() >> 'hello'
        }

        expect:
        interceptor.intercept(context) == 'hello'
        classAndMethod.methodName() == 'hello'
    }

    void 'custom span name does not include Kotlin mangled method name for Result return type'() {
        given:
        ClassAndMethod classAndMethod = null
        Instrumenter<ClassAndMethod, Object> instrumenter = Stub() {
            shouldStart(_, _) >> { Context context, ClassAndMethod method ->
                classAndMethod = method
                true
            }
            start(_, _) >> { Context context, ClassAndMethod method -> context }
        }
        def interceptor = new NewSpanOpenTelemetryTraceInterceptor(instrumenter, ConversionService.SHARED)
        def context = Stub(MethodInvocationContext) {
            getAnnotation(NewSpan) >> AnnotationValue.builder(NewSpan).value('helloworld').build()
            getDeclaringType() >> KOTLIN_TYPE
            getMethodName() >> 'hello-d1pmJ48'
            getReturnType() >> ReturnType.of(String)
            getArguments() >> Argument.ZERO_ARGUMENTS
            getParameterValues() >> ([] as Object[])
            proceed() >> 'hello'
        }

        expect:
        interceptor.intercept(context) == 'hello'
        classAndMethod.methodName() == 'hello#helloworld'
    }

    @Unroll
    void 'the span of a synchronous method is the current context while it ends (#mode, failing: #failing)'() {
        given:
        PropagatedContextConfiguration.set(mode)
        ContextKey<String> key = ContextKey.named('span')
        List<String> currentAtEnd = []
        Instrumenter<ClassAndMethod, Object> instrumenter = Stub() {
            shouldStart(_, _) >> true
            start(_, _) >> { Context parent, ClassAndMethod method -> parent.with(key, 'child') }
            end(_, _, _, _) >> { Context ended, ClassAndMethod method, Object response, Throwable error ->
                currentAtEnd << currentValue(key)
            }
        }
        def interceptor = new NewSpanOpenTelemetryTraceInterceptor(instrumenter, ConversionService.SHARED)
        def context = Stub(MethodInvocationContext) {
            getAnnotation(NewSpan) >> AnnotationValue.builder(NewSpan).build()
            getDeclaringType() >> KotlinResultService
            getMethodName() >> 'hello'
            getReturnType() >> ReturnType.of(String)
            getArguments() >> Argument.ZERO_ARGUMENTS
            getParameterValues() >> ([] as Object[])
            proceed() >> { failing ? { throw new IllegalStateException('boom') }() : 'hello' }
        }

        when:
        def result = null
        Throwable thrown = null
        PropagatedContext.getOrEmpty()
            .plus(new OpenTelemetryPropagationContext(Context.root().with(key, 'parent')))
            .propagate {
                try {
                    result = interceptor.intercept(context)
                } catch (IllegalStateException e) {
                    thrown = e
                }
                assert currentValue(key) == 'parent'
                null
            }

        then:
        currentAtEnd == ['child']
        failing ? thrown != null : result == 'hello'
        currentValue(key) == null

        cleanup:
        PropagatedContextConfiguration.reset()

        where:
        [mode, failing] << [[PropagatedContextConfiguration.Mode.SCOPED_VALUE, PropagatedContextConfiguration.Mode.THREAD_LOCAL], [false, true]].combinations()
    }

    @Unroll
    void 'a reactive method runs in its span (#mode)'() {
        given:
        PropagatedContextConfiguration.set(mode)
        ContextKey<String> key = ContextKey.named('span')
        List<String> currentInMethod = []
        Instrumenter<ClassAndMethod, Object> instrumenter = Mock()
        def interceptor = new NewSpanOpenTelemetryTraceInterceptor(instrumenter, ConversionService.SHARED)
        def context = Stub(MethodInvocationContext) {
            getAnnotation(NewSpan) >> AnnotationValue.builder(NewSpan).build()
            getDeclaringType() >> KotlinResultService
            getMethodName() >> 'reactive'
            getReturnType() >> ReturnType.of(Mono, Argument.of(String))
            getArguments() >> Argument.ZERO_ARGUMENTS
            getParameterValues() >> ([] as Object[])
            proceed() >> {
                currentInMethod << currentValue(key)
                Mono.just('hello')
            }
        }

        when:
        def result = Mono.from(interceptor.intercept(context) as Publisher).block()

        then:
        result == 'hello'
        currentInMethod == ['child']
        1 * instrumenter.shouldStart(_, _) >> true
        1 * instrumenter.start(_, _) >> { Context parent, ClassAndMethod method -> parent.with(key, 'child') }
        1 * instrumenter.end(_, _, 'hello', null)

        cleanup:
        PropagatedContextConfiguration.reset()

        where:
        mode << [PropagatedContextConfiguration.Mode.SCOPED_VALUE, PropagatedContextConfiguration.Mode.THREAD_LOCAL]
    }

    private static String currentValue(ContextKey<String> key) {
        PropagatedContext.find()
            .flatMap { it.find(OpenTelemetryPropagationContext) }
            .map { it.context().get(key) }
            .orElse(null)
    }

    static class KotlinResultService {
    }

    /**
     * A Kotlin class, whose metadata does not declare the mangled method of the tests; kotlin-stdlib is on the test
     * runtime classpath only.
     */
    static final Class<?> KOTLIN_TYPE = Class.forName('kotlin.Result')
}
