package io.micronaut.tracing.docs

// tag::imports[]
import io.micronaut.tracing.annotation.{ContinueSpan, NewSpan, SpanTag}
import jakarta.inject.Singleton
// end::imports[]

// tag::clazz[]
@Singleton
class HelloService:

  @NewSpan("hello-world") // <1>
  def hello(@SpanTag("person.name") name: String): String = // <2>
    greet(s"Hello $name")

  @ContinueSpan // <3>
  def greet(@SpanTag("hello.greeting") greet: String): String =
    greet
// end::clazz[]
