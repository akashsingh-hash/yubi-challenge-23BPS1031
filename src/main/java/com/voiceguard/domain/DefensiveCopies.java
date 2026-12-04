package com.voiceguard.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Utility helpers for defensive copying of collections inside immutable domain records.
 */
public final class DefensiveCopies {

    private DefensiveCopies() {
    }

    /**
     * Returns an unmodifiable shallow copy of a non-null list with non-null elements.
     */
    public static <T> List<T> copyList(List<T> source, String fieldName) {
        Objects.requireNonNull(source, fieldName + " must not be null");
        return List.copyOf(source);
    }

    /**
     * Returns a deeply unmodifiable copy of a JSON-object map, preserving insertion order and null values.
     */
    public static Map<String, Object> deepCopyMap(Map<String, Object> source, String fieldName) {
        Objects.requireNonNull(source, fieldName + " must not be null");
        Map<String, Object> copy = new LinkedHashMap<>(source.size());
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            String key = Objects.requireNonNull(entry.getKey(), fieldName + " keys must not be null");
            copy.put(key, deepCopyJsonValue(entry.getValue()));
        }
        return Collections.unmodifiableMap(copy);
    }

    @SuppressWarnings("unchecked")
    private static Object deepCopyJsonValue(Object value) {
        if (value instanceof Map<?, ?> rawMap) {
            Map<String, Object> copy = new LinkedHashMap<>(rawMap.size());
            for (Map.Entry<?, ?> entry : rawMap.entrySet()) {
                Object rawKey = Objects.requireNonNull(entry.getKey(), "nested map keys must not be null");
                copy.put(String.valueOf(rawKey), deepCopyJsonValue(entry.getValue()));
            }
            return Collections.unmodifiableMap(copy);
        }
        if (value instanceof List<?> rawList) {
            List<Object> copy = new ArrayList<>(rawList.size());
            for (Object item : rawList) {
                copy.add(deepCopyJsonValue(item));
            }
            return Collections.unmodifiableList(copy);
        }
        return value;
    }
}
