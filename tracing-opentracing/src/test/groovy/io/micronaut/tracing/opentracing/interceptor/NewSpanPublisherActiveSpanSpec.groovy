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
import io.opentracing.util.ThreadLocalScopeManager
import org.reactivestreams.Subscription
import reactor.core.publisher.BaseSubscriber
import reactor.core.publisher.Flux
import spock.lang.Specification

import java.util.concurrent.CopyOnWriteArrayList

/**
 * The span of a reactive {@code @NewSpan} method is active upstream, also for a demand requested after
 * {@code subscribe} returned, while the downstream callbacks see the span of the caller, or no span.
 */
class NewSpanPublisherActiveSpanSpec extends Specification {

    ThreadLocalScopeManager scopes = new ThreadLocalScopeManager()
    Span methodSpan = Stub()
    Tracer tracer = Stub() {
        activeSpan() >> { scopes.activeSpan() }
        activateSpan(_) >> { Span span -> scopes.activate(span) }
        scopeManager() >> scopes
        buildSpan(_) >> Stub(Tracer.SpanBuilder) {
            start() >> methodSpan
        }
    }
    NewSpanTraceInterceptor interceptor = new NewSpanTraceInterceptor(tracer, ConversionService.SHARED)

    List<Span> upstream = new CopyOnWriteArrayList<>()
    List<Span> downstream = new CopyOnWriteArrayList<>()

    void 'a demand requested after subscribe runs in the span of the method, the signals without it'() {
        given:
        def subscriber = delayedSubscriber()

        when: 'the caller has no active span'
        flux().subscribe(subscriber)
        subscriber.request(1)
        subscriber.request(2)

        then:
        upstream == [methodSpan, methodSpan]
        downstream == [null, null, null]
        tracer.activeSpan() == null
    }

    void 'the downstream callbacks see the span the caller activated without propagating it'() {
        given:
        Span callerSpan = Stub()
        def subscriber = delayedSubscriber()

        when:
        Scope scope = scopes.activate(callerSpan)
        try {
            flux().subscribe(subscriber)
            subscriber.request(1)
            subscriber.request(2)
        } finally {
            scope.close()
        }

        then:
        upstream == [methodSpan, methodSpan]
        downstream == [callerSpan, callerSpan, callerSpan]
        tracer.activeSpan() == null
    }

    private Flux<Integer> flux() {
        def source = Flux.range(1, 3).doOnRequest { upstream << tracer.activeSpan() }
        interceptor.intercept(Stub(MethodInvocationContext) {
            getAnnotation(NewSpan) >> AnnotationValue.builder(NewSpan).build()
            getDeclaringType() >> ReactiveService
            getMethodName() >> 'call'
            getReturnType() >> ReturnType.of(Flux)
            getArguments() >> Argument.ZERO_ARGUMENTS
            getParameterValues() >> ([] as Object[])
            proceed() >> source
        }) as Flux<Integer>
    }

    private BaseSubscriber<Integer> delayedSubscriber() {
        new BaseSubscriber<Integer>() {
            @Override
            protected void hookOnSubscribe(Subscription subscription) {
                // no request on subscription: the demand comes after subscribe returned
            }

            @Override
            protected void hookOnNext(Integer value) {
                downstream << tracer.activeSpan()
            }
        }
    }

    static class ReactiveService {
    }
}
