package io.micronaut.tracing.docs

// tag::imports[]
import io.micronaut.core.order.Ordered
import io.micronaut.http.{HttpRequest, MutableHttpResponse}
import io.micronaut.http.annotation.{RequestFilter, ResponseFilter, ServerFilter}
import io.micronaut.http.filter.ServerFilterPhase.TRACING
import io.opentelemetry.api.trace.Span
// end::imports[]

// tag::filter[]
@ServerFilter(Array("/api/**"))
class OrderedTracingServerFilter extends Ordered:

  @RequestFilter
  def traceRequest(request: HttpRequest[?]): Unit =
    Span.current().setAttribute("example.attribute", "value") // <1>

  @ResponseFilter
  def traceResponse(request: HttpRequest[?], response: MutableHttpResponse[?]): Unit =
    Span.current().setAttribute("example.response.attribute", "value") // <2>

  override def getOrder: Int =
    TRACING.after() // <3>
// end::filter[]
