package io.micronaut.tracing.opentelemetry.xray

import io.micronaut.context.ApplicationContext
import software.amazon.awssdk.core.interceptor.ExecutionInterceptor
import spock.lang.Specification

/**
 * Runs in the {@code noSqsTest} task, whose runtime classpath has the AWS SDK without SQS: an application
 * instrumenting other AWS services must start, and get its execution interceptor, without the SQS client.
 */
class AwsSdkTelemetryNoSqsClasspathSpec extends Specification {

    void "aws sdk telemetry instruments clients without sqs on the classpath"() {
        when:
        Class.forName('software.amazon.awssdk.services.sqs.SqsClient')

        then: 'the task runs without sqs'
        thrown(ClassNotFoundException)

        when:
        ApplicationContext context = ApplicationContext.run('spec.name': 'AwsSdkTelemetryNoSqsClasspathSpec')
        ExecutionInterceptor interceptor = context.getBean(AwsSdkTelemetryProvider).newExecutionInterceptor()

        then:
        interceptor != null
        context.getBean(SdkClientBuilderListener)

        and: 'the provider can be introspected'
        AwsSdkTelemetryProvider.declaredMethods

        cleanup:
        context?.close()
    }
}
