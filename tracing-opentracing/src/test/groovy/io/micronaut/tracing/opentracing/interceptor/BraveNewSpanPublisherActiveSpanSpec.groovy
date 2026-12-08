package io.micronaut.tracing.opentracing.interceptor

import brave.Tracing
import brave.opentracing.BraveTracer
import io.micronaut.aop.MethodInvocationContext
import io.micronaut.core.annotation.AnnotationValue
import io.micronaut.core.convert.ConversionService
import io.micronaut.core.type.Argument
import io.micronaut.core.type.ReturnType
import io.micronaut.tracing.annotation.NewSpan
import io.opentracing.Span
import org.reactivestreams.Subscription
import reactor.core.publisher.BaseSubscriber
import reactor.core.publisher.Flux
import spock.lang.AutoCleanup
import spock.lang.Specification

import java.util.concurrent.CopyOnWriteArrayList

/**
 * With the Brave tracer, whose {@code activateSpan(null)} leaves the active span active, the downstream callbacks
 * of a reactive {@code @NewSpan} method subscribed to without an active span see no span, also for a demand
 * requested after {@code subscribe} returned.
 */
class BraveNewSpanPublisherActiveSpanSpec extends Specification {

    @AutoCleanup
    Tracing tracing = Tracing.newBuilder().build()

    BraveTracer tracer = BraveTracer.create(tracing)
    NewSpanTraceInterceptor interceptor = new NewSpanTraceInterceptor(tracer, ConversionService.SHARED)

    List<Span> upstream = new CopyOnWriteArrayList<>()
    List<Span> downstream = new CopyOnWriteArrayList<>()

    void 'a demand requested after subscribe runs in the span of the method, the signals without a span'() {
        given:
        boolean completed = false
        Throwable failure = null
        def subscriber = new BaseSubscriber<Integer>() {
            @Override
            protected void hookOnSubscribe(Subscription subscription) {
                // no request on subscription: the demand comes after subscribe returned
            }

            @Override
            protected void hookOnNext(Integer value) {
                downstream << tracer.activeSpan()
            }

            @Override
            protected void hookOnComplete() {
                completed = true
            }

            @Override
            protected void hookOnError(Throwable throwable) {
                failure = throwable
            }
        }

        when: 'the caller has no active span'
        flux().subscribe(subscriber)
        subscriber.request(1)
        subscriber.request(3)

        then:
        upstream.size() == 2
        upstream.every { it != null && it.context().toSpanId() == upstream[0].context().toSpanId() }
        downstream == [null, null, null]
        failure == null
        completed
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

    static class ReactiveService {
    }
}
