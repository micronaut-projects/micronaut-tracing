package io.micronaut.tracing.util

import kotlin.jvm.internal.markers.KMappedMarker
import spock.lang.Specification

class MethodNameFormatterSpec extends Specification {

    void 'formats Kotlin mangled method names'() {
        expect:
        MethodNameFormatter.format(methodName) == formattedName

        where:
        methodName                         | formattedName
        'defaultSpan-Aa0_--Z'              | 'defaultSpan'
        'defaultSpan-d1pmJ48'              | 'defaultSpan'
        'defaultSpan-d1pmJ48$default'      | 'defaultSpan'
        'defaultSpan-abcdefg'              | 'defaultSpan'
        'defaultSpan-abc-efg$default'      | 'defaultSpan'
        'defaultSpan-longerHash'           | 'defaultSpan-longerHash'
        'defaultSpan-short'                | 'defaultSpan-short'
        'defaultSpan-hash$other'           | 'defaultSpan-hash$other'
        'defaultSpan-hash.wit'             | 'defaultSpan-hash.wit'
        'defaultSpan-hash{in'              | 'defaultSpan-hash{in'
        'defaultSpan-hash:in'              | 'defaultSpan-hash:in'
        'defaultSpan-'                     | 'defaultSpan-'
        'defaultSpan-$default'             | 'defaultSpan-$default'
        '-leadingSeparator'                | '-leadingSeparator'
        '-abcdefg'                         | '-abcdefg'
        'hyphen-name'                      | 'hyphen-name'
        'long-hyphenated-backtick-name'    | 'long-hyphenated-backtick-name'
        'plainMethod'                      | 'plainMethod'
    }

    void 'keeps the literal names of methods declared outside Kotlin'() {
        expect:
        MethodNameFormatter.format(Object, 'defaultSpan-d1pmJ48') == 'defaultSpan-d1pmJ48'
        MethodNameFormatter.format(MethodNameFormatterSpec, 'refresh-billing') == 'refresh-billing'
        MethodNameFormatter.format(MethodNameFormatterSpec, 'plainMethod') == 'plainMethod'
    }

    void 'a Groovy method named like a mangled one keeps its own span name'() {
        given:
        Class<?> type = GroovyBillingService
        List<String> names = type.declaredMethods*.name.findAll { it.startsWith('refresh') }.sort()

        expect:
        names == ['refresh', 'refresh-billing']
        names.collect { MethodNameFormatter.format(type, it) } == ['refresh', 'refresh-billing']
    }

    void 'a Groovy method named like a mangled one keeps its own span name when the class implements a Kotlin interface'() {
        given:
        Class<?> type = GroovyKotlinMarkedBillingService
        List<String> names = type.declaredMethods*.name.findAll { it.startsWith('refresh') }.sort()

        expect: 'the interface is a Kotlin one'
        KMappedMarker.declaredAnnotations*.annotationType()*.name.contains('kotlin.Metadata')
        names == ['refresh', 'refresh-billing']
        names.collect { MethodNameFormatter.format(type, it) } == ['refresh', 'refresh-billing']
    }

    static class GroovyBillingService {
        String refresh() { 'refresh' }

        String "refresh-billing"() { 'refresh-billing' }
    }

    static class GroovyKotlinMarkedBillingService implements KMappedMarker {
        String refresh() { 'refresh' }

        String "refresh-billing"() { 'refresh-billing' }
    }
}
