package io.micronaut.tracing.opentracing.interceptor

import io.micronaut.aop.MethodInvocationContext
import io.micronaut.core.annotation.AnnotationValue
import io.micronaut.core.convert.ConversionService
import io.micronaut.core.type.Argument
import io.micronaut.core.type.ReturnType
import io.micronaut.tracing.annotation.NewSpan
import io.opentracing.Scope
import io.opentracing.Span
import io.opentracing.Tracer
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import reactor.core.publisher.Sinks
import spock.lang.Specification

import java.util.concurrent.atomic.AtomicInteger

/**
 * The span of a reactive {@code @NewSpan} method finishes exactly once, on the terminal signal, and a
 * {@code Flux} is not truncated to its first element.
 */
class NewSpanPublisherSpec extends Specification {

    Span span = Mock()
    Tracer tracer = Stub() {
        activeSpan() >> null
        buildSpan(_) >> Stub(Tracer.SpanBuilder) {
            start() >> span
        }
        activateSpan(_) >> Stub(Scope)
    }
    NewSpanTraceInterceptor interceptor = new NewSpanTraceInterceptor(tracer, ConversionService.SHARED)

    void 'a Flux span covers every element and finishes once'() {
        given:
        def emitted = new AtomicInteger()
        def flux = Flux.range(1, 3).doOnNext { emitted.incrementAndGet() }
        int emittedAtFinish = -1

        when:
        def result = (interceptor.intercept(context(Flux, flux)) as Flux).collectList().block()

        then:
        result == [1, 2, 3]
        1 * span.finish() >> { emittedAtFinish = emitted.get() }
        emittedAtFinish == 3
    }

    void 'a cancelled Flux finishes the span once'() {
        when:
        def result = (interceptor.intercept(context(Flux, Flux.range(1, 10))) as Flux).take(2).collectList().block()

        then:
        result == [1, 2]
        1 * span.finish()
    }

    void 'a Mono finishes the span once'() {
        when:
        def result = (interceptor.intercept(context(Mono, Mono.just('hello'))) as Mono).block()

        then:
        result == 'hello'
        1 * span.finish()
    }

    void 'a Mono that completes after its value keeps the span open until it completes'() {
        given:
        Sinks.Empty<Void> gate = Sinks.empty()
        def source = Mono.fromDirect(Flux.just('hello').concatWith(gate.asMono()))
        def values = []

        when:
        def result = interceptor.intercept(context(Mono, source))
        (result as Mono).subscribe { values << it }

        then: 'the value was emitted, and the span stays open while the gate is open'
        result instanceof Mono
        values == ['hello']
        0 * span.finish()

        when:
        gate.tryEmitEmpty()

        then:
        1 * span.finish()
    }

    void 'a cancelled Mono finishes the span once'() {
        given:
        Sinks.Empty<String> sink = Sinks.empty()

        when:
        def disposable = (interceptor.intercept(context(Mono, sink.asMono())) as Mono).subscribe()

        then:
        0 * span.finish()

        when:
        disposable.dispose()

        then:
        1 * span.finish()
    }

    void 'a failed Mono logs the error and finishes the span once'() {
        when:
        (interceptor.intercept(context(Mono, Mono.error(new IllegalStateException('boom')))) as Mono).block()

        then:
        thrown(IllegalStateException)
        1 * span.log({ Map fields -> fields.message == 'boom' })
        1 * span.finish()
    }

    void 'subscribing twice to a Flux finishes the span once'() {
        given:
        def flux = interceptor.intercept(context(Flux, Flux.range(1, 3))) as Flux

        when:
        def first = flux.collectList().block()
        def second = flux.collectList().block()

        then:
        first == [1, 2, 3]
        second == [1, 2, 3]
        1 * span.finish()
    }

    void 'subscribing twice to a failed Mono logs the error and finishes the span once'() {
        given:
        def mono = interceptor.intercept(context(Mono, Mono.error(new IllegalStateException('boom')))) as Mono

        when:
        mono.onErrorResume { Mono.empty() }.block()
        mono.onErrorResume { Mono.empty() }.block()

        then:
        1 * span.log({ Map fields -> fields.message == 'boom' })
        1 * span.finish()
    }

    void 'a failed Mono resubscribed from its own error handler logs the error and finishes the span once'() {
        given:
        def mono = interceptor.intercept(context(Mono, Mono.error(new IllegalStateException('boom')))) as Mono

        when: 'the second subscription starts while the first one handles the error'
        mono.onErrorResume { mono }.onErrorResume { Mono.empty() }.block()

        then:
        1 * span.log({ Map fields -> fields.message == 'boom' })
        1 * span.finish()
    }

    void 'a failing synchronous method logs the error and finishes the span once'() {
        given:
        MethodInvocationContext context = Stub() {
            getAnnotation(NewSpan) >> AnnotationValue.builder(NewSpan).build()
            getDeclaringType() >> ReactiveService
            getMethodName() >> 'fail'
            getReturnType() >> ReturnType.of(String)
            getArguments() >> Argument.ZERO_ARGUMENTS
            getParameterValues() >> ([] as Object[])
            proceed() >> { throw new IllegalStateException('boom') }
        }

        when:
        interceptor.intercept(context)

        then:
        thrown(IllegalStateException)
        1 * span.log(_)
        1 * span.finish()
    }

    void 'a subscription completing before another one fails finishes the span once without the error'() {
        given:
        def subscriptions = new AtomicInteger()
        def source = Flux.defer {
            subscriptions.getAndIncrement() == 0 ? Flux.empty() : Flux.error(new IllegalStateException('second'))
        }

        when: 'the subscriber subscribes again when the first subscription completes'
        Throwable second = null
        Flux<?> result = interceptor.intercept(context(Flux, source)) as Flux
        result.doOnComplete { result.subscribe({ }, { second = it }) }.blockLast()

        then:
        second instanceof IllegalStateException
        1 * span.finish()
        0 * span.log(_ as Map)
    }

    private MethodInvocationContext context(Class<?> returnType, Object result) {
        Stub(MethodInvocationContext) {
            getAnnotation(NewSpan) >> AnnotationValue.builder(NewSpan).build()
            getDeclaringType() >> ReactiveService
            getMethodName() >> 'call'
            getReturnType() >> ReturnType.of(returnType)
            getArguments() >> Argument.ZERO_ARGUMENTS
            getParameterValues() >> ([] as Object[])
            proceed() >> result
        }
    }

    static class ReactiveService {
    }
}
