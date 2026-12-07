package io.micronaut.tracing.opentelemetry.instrument.http.server

import io.micronaut.http.HttpRequest
import io.micronaut.http.uri.RouteTemplate
import io.micronaut.http.uri.UriMatchTemplate
import io.micronaut.http.uri.UriRouteTemplate
import io.micronaut.web.router.RouteAttributes
import io.micronaut.web.router.UriRouteInfo
import spock.lang.Specification

class MicronautHttpServerAttributesGetterSpec extends Specification {

    void 'the route of a URI template is its path, without the query variables'() {
        given:
        HttpRequest<Object> request = HttpRequest.GET('/books/1?q=a')
        UriRouteInfo<?, ?> route = Stub() {
            getRouteTemplate() >> UriRouteTemplate.of(UriMatchTemplate.of('/books/{id}{?q}'))
        }
        RouteAttributes.setRouteInfo(request, route)

        expect:
        MicronautHttpServerAttributesGetter.INSTANCE.getHttpRoute(request) == '/books/{id}'
    }

    void 'the route of a template of another language is its expression'() {
        given:
        HttpRequest<Object> request = HttpRequest.GET('/books/1')
        RouteTemplate template = Stub() {
            expression() >> '/books/:id'
        }
        UriRouteInfo<?, ?> route = Stub() {
            getRouteTemplate() >> template
            getUriMatchTemplate() >> { throw new UnsupportedOperationException('not a URI template') }
        }
        RouteAttributes.setRouteInfo(request, route)

        expect:
        MicronautHttpServerAttributesGetter.INSTANCE.getHttpRoute(request) == '/books/:id'
    }
}
