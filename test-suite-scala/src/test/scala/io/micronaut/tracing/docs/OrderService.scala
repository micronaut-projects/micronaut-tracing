package io.micronaut.tracing.docs

// tag::imports[]
import io.opentelemetry.instrumentation.annotations.{AddingSpanAttributes, SpanAttribute}
import jakarta.inject.Singleton
// end::imports[]

// tag::clazz[]
@Singleton
class OrderService:

  @AddingSpanAttributes // <1>
  def process(@SpanAttribute("order.id") orderId: String): String = // <2>
    s"processed $orderId"
// end::clazz[]
