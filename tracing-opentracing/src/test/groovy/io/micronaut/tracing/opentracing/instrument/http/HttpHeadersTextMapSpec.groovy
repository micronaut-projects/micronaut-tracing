package io.micronaut.tracing.opentracing.instrument.http

import io.micronaut.http.HttpHeaders
import spock.lang.Specification

class HttpHeadersTextMapSpec extends Specification {

    void 'headers without a value are skipped'() {
        given:
        Map<String, List<String>> values = new LinkedHashMap<>()
        values.put('empty-first', [])
        values.put('traceid', ['abc', 'def'])
        values.put('empty-middle', [])
        values.put('spanid', ['123'])
        values.put('empty-last', [])
        HttpHeaders headers = Stub(HttpHeaders) {
            iterator() >> values.entrySet().iterator()
        }

        when:
        List<Map.Entry<String, String>> entries = new HttpHeadersTextMap(headers).iterator().toList()

        then:
        entries.collect { [it.key, it.value] } == [['traceid', 'abc'], ['spanid', '123']]
    }

    void 'iterator over only empty headers has no elements'() {
        given:
        HttpHeaders headers = Stub(HttpHeaders) {
            iterator() >> [new AbstractMap.SimpleEntry<String, List<String>>('empty', [])].iterator()
        }

        when:
        Iterator<Map.Entry<String, String>> iterator = new HttpHeadersTextMap(headers).iterator()

        then:
        !iterator.hasNext()

        when:
        iterator.next()

        then:
        thrown(NoSuchElementException)
    }
}
