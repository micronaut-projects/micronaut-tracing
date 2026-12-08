package io.micronaut.tracing.opentelemetry.startup

import io.micronaut.context.ApplicationContext
import io.micronaut.context.ApplicationContextConfigurer
import io.micronaut.context.event.ApplicationEventListener

/**
 * Looks the event listeners up before the first bean is created, when {@value #PROPERTY} is set.
 */
class ListenerLookupConfigurer implements ApplicationContextConfigurer {

    static final String PROPERTY = 'spec.lookup-listeners'

    static volatile int lookups

    @Override
    void configure(ApplicationContext applicationContext) {
        if (applicationContext.getProperty(PROPERTY, Boolean).orElse(false)) {
            applicationContext.getBeanDefinitions(ApplicationEventListener)
            lookups++
        }
    }
}
