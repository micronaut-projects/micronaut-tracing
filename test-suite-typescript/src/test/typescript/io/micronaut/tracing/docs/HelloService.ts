// tag::imports[]
import { ContinueSpan, NewSpan, SpanTag } from "java:io.micronaut.tracing.annotation";
import { Singleton } from "java:jakarta.inject";
// end::imports[]

// tag::clazz[]
@Singleton
export class HelloService {

    @NewSpan("hello-world") // <1>
    hello(@SpanTag("person.name") name: string): string { // <2>
        return this.greet(`Hello ${name}`);
    }

    @ContinueSpan // <3>
    greet(@SpanTag("hello.greeting") greet: string): string {
        return greet;
    }
}
// end::clazz[]
