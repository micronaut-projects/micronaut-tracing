package io.micronaut.tracing.opentelemetry.instrument.http.server

import io.micronaut.context.ApplicationContext
import io.micronaut.context.annotation.Requires
import io.micronaut.core.order.Ordered
import io.micronaut.core.propagation.MutablePropagatedContext
import io.micronaut.core.propagation.PropagatedContext
import io.micronaut.core.propagation.PropagatedContextElement
import io.micronaut.http.HttpRequest
import io.micronaut.http.HttpResponse
import io.micronaut.http.MutableHttpResponse
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.RequestFilter
import io.micronaut.http.annotation.ResponseFilter
import io.micronaut.http.annotation.ServerFilter
import io.micronaut.http.client.HttpClient
import io.micronaut.http.filter.ServerFilterPhase
import io.micronaut.runtime.server.EmbeddedServer
import io.micronaut.tracing.opentelemetry.OpenTelemetryPropagationContext
import io.opentelemetry.api.trace.Span
import spock.lang.AutoCleanup
import spock.lang.Shared
import spock.lang.Specification

/**
 * The server span is propagated without replacing the context elements added by the filters ordered after
 * the tracing filter.
 */
class OpenTelemetryServerFilterContextSpec extends Specification {

    static final String SPEC_NAME = 'OpenTelemetryServerFilterContextSpec'

    @Shared
    @AutoCleanup
    EmbeddedServer server = ApplicationContext.run(EmbeddedServer, ['spec.name': SPEC_NAME])

    @Shared
    @AutoCleanup
    HttpClient client = server.applicationContext.createBean(HttpClient, server.URL)

    void 'a later request filter adds an element that its response filter reads'() {
        when:
        HttpResponse<String> response = client.toBlocking().exchange(HttpRequest.GET('/context'), String)

        then: 'the route ran in the server span with the element of the later filter'
        response.body() == 'traced:later'

        and: 'the response filter of the later filter still sees its element'
        response.header('X-Later-Element') == 'later'
    }

    record LaterElement(String value) implements PropagatedContextElement {
    }

    @Requires(property = 'spec.name', value = SPEC_NAME)
    @ServerFilter('/context')
    static class LaterFilter implements Ordered {

        @Override
        int getOrder() {
            ServerFilterPhase.TRACING.after()
        }

        @RequestFilter
        void addElement(MutablePropagatedContext propagatedContext) {
            propagatedContext.add(new LaterElement('later'))
        }

        @ResponseFilter
        void readElement(MutablePropagatedContext propagatedContext, MutableHttpResponse<?> response) {
            LaterElement element = propagatedContext.context.findOrNull(LaterElement)
            response.header('X-Later-Element', element == null ? 'missing' : element.value())
        }
    }

    @Requires(property = 'spec.name', value = SPEC_NAME)
    @Controller('/context')
    static class ContextController {

        @Get
        String get() {
            PropagatedContext context = PropagatedContext.getOrEmpty()
            OpenTelemetryPropagationContext span = context.findOrNull(OpenTelemetryPropagationContext)
            LaterElement element = context.findOrNull(LaterElement)
            boolean traced = span != null && Span.fromContext(span.context()).spanContext.valid
            (traced ? 'traced' : 'untraced') + ':' + (element == null ? 'missing' : element.value())
        }
    }
}
