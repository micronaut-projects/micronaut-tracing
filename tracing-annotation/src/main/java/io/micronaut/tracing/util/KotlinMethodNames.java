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
package io.micronaut.tracing.util;

import io.micronaut.core.annotation.Internal;
import io.micronaut.core.annotation.Nullable;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads the source names of the functions of a Kotlin class from its {@code kotlin.Metadata} annotation, so that a
 * JVM method name the compiler mangled (for example {@code refresh-d1pmJ48}) can be told apart from a function
 * declared with that literal name in backticks.
 *
 * <p>Only the parts of the metadata needed for this are decoded: the function list of the class and, for each
 * function, its name and the JVM method name the compiler recorded when it differs from the source name; and the
 * property list of the class and, for each property, its name and the JVM names of its accessors. An accessor name is
 * only treated as mangled when removing the hash leaves the default accessor name of the property, so the getter of a
 * property declared in backticks (for example {@code getTotal-billing}) keeps its name.</p>
 */
@Internal
final class KotlinMethodNames {

    private static final char UTF8_MODE_MARKER = '\u0000';
    private static final int CLASS_KIND = 1;
    private static final int CLASS_FUNCTION_FIELD = 9;
    private static final int CLASS_PROPERTY_FIELD = 10;
    private static final int FUNCTION_NAME_FIELD = 2;
    private static final int FUNCTION_METHOD_SIGNATURE_FIELD = 100;
    private static final int METHOD_SIGNATURE_NAME_FIELD = 1;
    private static final int PROPERTY_NAME_FIELD = 2;
    private static final int PROPERTY_SIGNATURE_FIELD = 100;
    private static final int PROPERTY_SIGNATURE_GETTER_FIELD = 3;
    private static final int PROPERTY_SIGNATURE_SETTER_FIELD = 4;
    private static final String IS_PREFIX = "is";
    private static final int WIRE_VARINT = 0;
    private static final int WIRE_FIXED64 = 1;
    private static final int WIRE_LENGTH_DELIMITED = 2;
    private static final int WIRE_FIXED32 = 5;

    /**
     * Source names by JVM method name for each class; {@code null} when the class has no Kotlin class metadata
     * that could be read.
     */
    private static final ClassValue<Map<String, String>> SOURCE_NAMES = new ClassValue<>() {
        @Override
        protected Map<String, String> computeValue(Class<?> type) {
            return readSourceNames(type);
        }
    };

    /**
     * The type, its superclasses, then their interfaces, breadth first, computed once per type.
     */
    private static final ClassValue<List<Class<?>>> HIERARCHY = new ClassValue<>() {
        @Override
        protected List<Class<?>> computeValue(Class<?> type) {
            return List.copyOf(hierarchy(type));
        }
    };

    private KotlinMethodNames() {
    }

    /**
     * Finds the Kotlin source name of a method declared by the given type, one of its superclasses or one of their
     * interfaces, such as a function with a body in a Kotlin interface.
     *
     * @param type The type
     * @param jvmName The JVM method name
     * @return The source name, or {@code null} when no Kotlin class metadata of the hierarchy declares the method
     */
    @Nullable
    static String sourceName(Class<?> type, String jvmName) {
        // the declaring type first, which declares most methods, without the hierarchy
        Map<String, String> declared = SOURCE_NAMES.get(type);
        if (declared != null) {
            String sourceName = declared.get(jvmName);
            if (sourceName != null) {
                return sourceName;
            }
        }
        for (Class<?> current : HIERARCHY.get(type)) {
            Map<String, String> names = SOURCE_NAMES.get(current);
            if (names != null) {
                String sourceName = names.get(jvmName);
                if (sourceName != null) {
                    return sourceName;
                }
            }
        }
        return null;
    }

    /**
     * Whether a method that no Kotlin metadata of the hierarchy of the type declares is still taken as declared by
     * Kotlin: when the type itself is a Kotlin class, or when the Kotlin metadata of a type of its hierarchy could not
     * be read. A Groovy or Java type that only extends or implements Kotlin types declares the method itself, since
     * the metadata of a Kotlin type lists all of its functions.
     *
     * <p>Only the {@code kotlin.Metadata} annotations are read, not the methods of the types, which a native image
     * may not register for reflection.</p>
     *
     * @param type The type
     * @return whether the method is declared by Kotlin
     */
    static boolean isKotlin(Class<?> type) {
        if (metadata(type) != null) {
            return true;
        }
        for (Class<?> current : HIERARCHY.get(type)) {
            if (metadata(current) != null && SOURCE_NAMES.get(current) == null) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return the type, its superclasses, then their interfaces, breadth first
     */
    private static Set<Class<?>> hierarchy(Class<?> type) {
        Set<Class<?>> types = new LinkedHashSet<>();
        Deque<Class<?>> interfaces = new ArrayDeque<>();
        for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
            types.add(current);
            interfaces.addAll(Arrays.asList(current.getInterfaces()));
        }
        while (!interfaces.isEmpty()) {
            Class<?> anInterface = interfaces.removeFirst();
            if (types.add(anInterface)) {
                interfaces.addAll(Arrays.asList(anInterface.getInterfaces()));
            }
        }
        return types;
    }

    @Nullable
    private static Map<String, String> readSourceNames(Class<?> type) {
        try {
            Annotation metadata = metadata(type);
            if (metadata == null || ((Integer) attribute(metadata, "k")) != CLASS_KIND) {
                return null;
            }
            String[] d1 = (String[]) attribute(metadata, "d1");
            String[] d2 = (String[]) attribute(metadata, "d2");
            if (d1.length == 0 || d1[0].isEmpty() || d1[0].charAt(0) != UTF8_MODE_MARKER) {
                // metadata written by compilers older than Kotlin 1.4 uses another encoding
                return null;
            }
            Reader reader = new Reader(toBytes(d1));
            // the string table types come first, as a length-delimited message
            reader.skip(reader.readVarint());
            Map<String, String> names = new HashMap<>();
            while (!reader.isAtEnd()) {
                int tag = reader.readVarint();
                if (tag >>> 3 == CLASS_FUNCTION_FIELD && (tag & 7) == WIRE_LENGTH_DELIMITED) {
                    readFunction(new Reader(reader.readBytes()), d2, names);
                } else if (tag >>> 3 == CLASS_PROPERTY_FIELD && (tag & 7) == WIRE_LENGTH_DELIMITED) {
                    readProperty(new Reader(reader.readBytes()), d2, names);
                } else {
                    reader.skipField(tag);
                }
            }
            return names;
        } catch (RuntimeException | ReflectiveOperationException | LinkageError e) {
            return null;
        }
    }

    private static void readFunction(Reader function, String[] d2, Map<String, String> names) {
        int name = -1;
        int jvmName = -1;
        while (!function.isAtEnd()) {
            int tag = function.readVarint();
            int field = tag >>> 3;
            if (field == FUNCTION_NAME_FIELD && (tag & 7) == WIRE_VARINT) {
                name = function.readVarint();
            } else if (field == FUNCTION_METHOD_SIGNATURE_FIELD && (tag & 7) == WIRE_LENGTH_DELIMITED) {
                Reader signature = new Reader(function.readBytes());
                while (!signature.isAtEnd()) {
                    int signatureTag = signature.readVarint();
                    if (signatureTag >>> 3 == METHOD_SIGNATURE_NAME_FIELD && (signatureTag & 7) == WIRE_VARINT) {
                        jvmName = signature.readVarint();
                    } else {
                        signature.skipField(signatureTag);
                    }
                }
            } else {
                function.skipField(tag);
            }
        }
        String sourceName = string(d2, name);
        if (sourceName != null) {
            String methodName = jvmName == -1 ? sourceName : string(d2, jvmName);
            if (methodName != null) {
                names.putIfAbsent(methodName, sourceName);
            }
        }
    }

    private static void readProperty(Reader property, String[] d2, Map<String, String> names) {
        int name = -1;
        int getter = -1;
        int setter = -1;
        while (!property.isAtEnd()) {
            int tag = property.readVarint();
            int field = tag >>> 3;
            if (field == PROPERTY_NAME_FIELD && (tag & 7) == WIRE_VARINT) {
                name = property.readVarint();
            } else if (field == PROPERTY_SIGNATURE_FIELD && (tag & 7) == WIRE_LENGTH_DELIMITED) {
                Reader signature = new Reader(property.readBytes());
                while (!signature.isAtEnd()) {
                    int signatureTag = signature.readVarint();
                    int signatureField = signatureTag >>> 3;
                    if (signatureField == PROPERTY_SIGNATURE_GETTER_FIELD && (signatureTag & 7) == WIRE_LENGTH_DELIMITED) {
                        getter = methodName(new Reader(signature.readBytes()));
                    } else if (signatureField == PROPERTY_SIGNATURE_SETTER_FIELD && (signatureTag & 7) == WIRE_LENGTH_DELIMITED) {
                        setter = methodName(new Reader(signature.readBytes()));
                    } else {
                        signature.skipField(signatureTag);
                    }
                }
            } else {
                property.skipField(tag);
            }
        }
        String propertyName = string(d2, name);
        if (propertyName != null) {
            addAccessor(names, string(d2, getter), getterName(propertyName));
            addAccessor(names, string(d2, setter), setterName(propertyName));
        }
    }

    private static int methodName(Reader signature) {
        int name = -1;
        while (!signature.isAtEnd()) {
            int tag = signature.readVarint();
            if (tag >>> 3 == METHOD_SIGNATURE_NAME_FIELD && (tag & 7) == WIRE_VARINT) {
                name = signature.readVarint();
            } else {
                signature.skipField(tag);
            }
        }
        return name;
    }

    private static void addAccessor(Map<String, String> names, @Nullable String jvmName, String defaultName) {
        if (jvmName != null) {
            String formatted = MethodNameFormatter.format(jvmName);
            names.putIfAbsent(jvmName, formatted.equals(defaultName) ? defaultName : jvmName);
        }
    }

    private static String getterName(String propertyName) {
        return startsWithIsPrefix(propertyName) ? propertyName : "get" + capitalize(propertyName);
    }

    private static String setterName(String propertyName) {
        return "set" + (startsWithIsPrefix(propertyName) ? propertyName.substring(IS_PREFIX.length()) : capitalize(propertyName));
    }

    private static boolean startsWithIsPrefix(String name) {
        if (!name.startsWith(IS_PREFIX) || name.length() == IS_PREFIX.length()) {
            return false;
        }
        char c = name.charAt(IS_PREFIX.length());
        return c < 'a' || c > 'z';
    }

    private static String capitalize(String name) {
        char c = name.charAt(0);
        return c >= 'a' && c <= 'z' ? (char) (c - ('a' - 'A')) + name.substring(1) : name;
    }

    @Nullable
    private static String string(String[] d2, int index) {
        return index >= 0 && index < d2.length && !d2[index].isEmpty() ? d2[index] : null;
    }

    @Nullable
    private static Annotation metadata(Class<?> type) {
        for (Annotation annotation : type.getDeclaredAnnotations()) {
            if ("kotlin.Metadata".equals(annotation.annotationType().getName())) {
                return annotation;
            }
        }
        return null;
    }

    private static Object attribute(Annotation annotation, String name) throws ReflectiveOperationException {
        Method method = annotation.annotationType().getMethod(name);
        return method.invoke(annotation);
    }

    private static byte[] toBytes(String[] d1) {
        int length = -1;
        for (String s : d1) {
            length += s.length();
        }
        byte[] bytes = new byte[length];
        int position = 0;
        for (int i = 0; i < d1.length; i++) {
            String s = d1[i];
            for (int j = i == 0 ? 1 : 0; j < s.length(); j++) {
                bytes[position++] = (byte) s.charAt(j);
            }
        }
        return bytes;
    }

    /**
     * A minimal protocol buffers reader.
     */
    private static final class Reader {

        private final byte[] bytes;
        private int position;

        private Reader(byte[] bytes) {
            this.bytes = bytes;
        }

        boolean isAtEnd() {
            return position >= bytes.length;
        }

        int readVarint() {
            int result = 0;
            for (int shift = 0; shift < 64; shift += 7) {
                byte b = bytes[position++];
                if (shift < 32) {
                    result |= (b & 0x7F) << shift;
                }
                if ((b & 0x80) == 0) {
                    return result;
                }
            }
            throw new IllegalStateException("Malformed varint");
        }

        byte[] readBytes() {
            int length = readVarint();
            if (length < 0 || position + length > bytes.length) {
                throw new IllegalStateException("Malformed length");
            }
            byte[] result = new byte[length];
            System.arraycopy(bytes, position, result, 0, length);
            position += length;
            return result;
        }

        void skip(int length) {
            if (length < 0 || position + length > bytes.length) {
                throw new IllegalStateException("Malformed length");
            }
            position += length;
        }

        void skipField(int tag) {
            switch (tag & 7) {
                case WIRE_VARINT -> readVarint();
                case WIRE_FIXED64 -> skip(8);
                case WIRE_LENGTH_DELIMITED -> skip(readVarint());
                case WIRE_FIXED32 -> skip(4);
                default -> throw new IllegalStateException("Unsupported wire type " + (tag & 7));
            }
        }
    }
}
