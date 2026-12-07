/*
 * Copyright 2017-2026 original authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.micronaut.tracing.opentelemetry.interceptor;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.type.Argument;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;

import java.lang.reflect.Array;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Sets {@code @SpanAttribute} parameters of {@code @AddingSpanAttributes} methods as span attributes the way
 * the OpenTelemetry instrumentation does: the attribute type comes from the declared type of the parameter,
 * not from the value passed, so that an attribute keeps one type across calls.
 *
 * <ul>
 *     <li>{@code String} as a string, {@code long}, {@code int} and their wrappers as a {@code long},
 *     {@code double}, {@code float} and their wrappers as a {@code double}, {@code boolean} and
 *     {@code Boolean} as a {@code boolean}</li>
 *     <li>arrays and {@link List}s of those types as arrays of the matching type, other arrays and lists as
 *     string arrays. The element type of a list is taken from the type argument of a JDK list type such as
 *     {@code List<Long>}; the elements of any other list type, whose type arguments need not be its element
 *     type, and of a list holding elements of another type (e.g. through a raw type) are recorded as strings</li>
 *     <li>any other declared type, {@code Object} included, as the string of the value</li>
 * </ul>
 *
 * @since 8.4.0
 */
@Internal
final class SpanAttributeBinding {

    private SpanAttributeBinding() {
    }

    /**
     * Sets the value as an attribute with the OpenTelemetry type of the declared parameter.
     *
     * @param span     the span
     * @param name     the attribute name
     * @param argument the declared parameter
     * @param value    the value, not null
     */
    static void setAttribute(Span span, String name, Argument<?> argument, Object value) {
        Class<?> type = argument.getType();
        if (type == String.class) {
            span.setAttribute(name, (String) value);
        } else if (type == long.class || type == Long.class) {
            span.setAttribute(name, (Long) value);
        } else if (type == int.class || type == Integer.class) {
            span.setAttribute(name, ((Integer) value).longValue());
        } else if (type == double.class || type == Double.class) {
            span.setAttribute(name, (Double) value);
        } else if (type == float.class || type == Float.class) {
            span.setAttribute(name, ((Float) value).doubleValue());
        } else if (type == boolean.class || type == Boolean.class) {
            span.setAttribute(name, (Boolean) value);
        } else if (type.isArray()) {
            setArrayAttribute(span, name, type.getComponentType(), value);
        } else if (List.class.isAssignableFrom(type)) {
            setListAttribute(span, name, listElementType(argument), (List<?>) value);
        } else {
            span.setAttribute(name, value.toString());
        }
    }

    /**
     * The declared element type of a list parameter. Only the type argument of a JDK list type is known to be the
     * element type: for a custom type such as {@code Labels<K> extends ArrayList<String>} it is not, so the
     * elements are then recorded as strings.
     */
    private static Class<?> listElementType(Argument<?> argument) {
        if (!argument.getType().getName().startsWith("java.")) {
            return Object.class;
        }
        return argument.getFirstTypeVariable().<Class<?>>map(Argument::getType).orElse(Object.class);
    }

    private static void setArrayAttribute(Span span, String name, Class<?> componentType, Object array) {
        int length = Array.getLength(array);
        // a view of the array, so that the elements are copied once, into the attribute value
        List<Object> elements = new AbstractList<>() {
            @Override
            public Object get(int index) {
                return Array.get(array, index);
            }

            @Override
            public int size() {
                return length;
            }
        };
        setListAttribute(span, name, componentType, elements);
    }

    private static void setListAttribute(Span span, String name, Class<?> elementType, List<?> elements) {
        if (elementType != Object.class && !allInstances(elements, elementType)) {
            // e.g. a raw list: tracing must not fail the call, so the elements are recorded as strings
            elementType = Object.class;
        }
        if (elementType == String.class) {
            span.setAttribute(AttributeKey.stringArrayKey(name), map(elements, String.class::cast));
        } else if (elementType == long.class || elementType == Long.class) {
            span.setAttribute(AttributeKey.longArrayKey(name), map(elements, Long.class::cast));
        } else if (elementType == int.class || elementType == Integer.class) {
            span.setAttribute(AttributeKey.longArrayKey(name), map(elements, e -> ((Integer) e).longValue()));
        } else if (elementType == double.class || elementType == Double.class) {
            span.setAttribute(AttributeKey.doubleArrayKey(name), map(elements, Double.class::cast));
        } else if (elementType == float.class || elementType == Float.class) {
            span.setAttribute(AttributeKey.doubleArrayKey(name), map(elements, e -> ((Float) e).doubleValue()));
        } else if (elementType == boolean.class || elementType == Boolean.class) {
            span.setAttribute(AttributeKey.booleanArrayKey(name), map(elements, Boolean.class::cast));
        } else {
            span.setAttribute(AttributeKey.stringArrayKey(name), map(elements, Object::toString));
        }
    }

    private static boolean allInstances(List<?> elements, Class<?> elementType) {
        Class<?> boxed = elementType.isPrimitive() ? Argument.of(elementType).getWrapperType() : elementType;
        for (Object element : elements) {
            if (element != null && !boxed.isInstance(element)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Copies the elements with the mapping; null elements stay null, as in the OpenTelemetry instrumentation.
     */
    private static <T> List<T> map(List<?> elements, Function<Object, T> mapping) {
        List<T> result = new ArrayList<>(elements.size());
        for (Object element : elements) {
            result.add(element == null ? null : mapping.apply(element));
        }
        return result;
    }
}
